import AVFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import Vision

/// Portrait mode rendering: depth-of-field from the depth map (dual camera, LiDAR or
/// TrueDepth) refined with a Vision person matte, plus Portrait Lighting looks.
/// All inputs are upright (already oriented) images.
enum PortraitRenderer {
    enum Quality { case preview, final }

    struct DepthInfo {
        /// Normalized disparity (1 = subject plane, < 1 = behind the subject).
        let relative: CIImage
        let focusDisparity: Float
    }

    // MARK: Depth

    /// Builds a relative disparity image (raw sensor orientation) normalised to the subject
    /// found in the central region of the frame.
    static func relativeDisparity(from depth: AVDepthData, focusPoint: CGPoint = CGPoint(x: 0.5, y: 0.5)) -> DepthInfo? {
        let disparity = depth.depthDataType == kCVPixelFormatType_DisparityFloat32 ? depth : depth.converting(toDepthDataType: kCVPixelFormatType_DisparityFloat32)
        let map = disparity.depthDataMap
        CVPixelBufferLockBaseAddress(map, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(map, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddress(map) else { return nil }
        let w = CVPixelBufferGetWidth(map), h = CVPixelBufferGetHeight(map)
        let stride = CVPixelBufferGetBytesPerRow(map) / MemoryLayout<Float32>.size
        let ptr = base.assumingMemoryBound(to: Float32.self)

        // Sample a window around the focus point and take the 80th percentile (nearest subject).
        let cx = Int(focusPoint.x * CGFloat(w)), cy = Int(focusPoint.y * CGFloat(h))
        let rx = max(2, w / 8), ry = max(2, h / 8)
        var values: [Float32] = []
        values.reserveCapacity((2 * rx) * (2 * ry))
        for y in max(0, cy - ry)..<min(h, cy + ry) {
            for x in max(0, cx - rx)..<min(w, cx + rx) {
                let v = ptr[y * stride + x]
                if v.isFinite && v > 0 { values.append(v) }
            }
        }
        guard !values.isEmpty else { return nil }
        values.sort()
        let focus = values[min(values.count - 1, Int(Double(values.count) * 0.8))]
        guard focus > 0 else { return nil }
        let raw = CIImage(cvPixelBuffer: map)
        let scale = CGFloat(1 / focus)
        let relative = raw.applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": CIVector(x: scale, y: 0, z: 0, w: 0),
            "inputGVector": CIVector(x: scale, y: 0, z: 0, w: 0),
            "inputBVector": CIVector(x: scale, y: 0, z: 0, w: 0),
            "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 0),
            "inputBiasVector": CIVector(x: 0, y: 0, z: 0, w: 1),
        ])
        return DepthInfo(relative: relative, focusDisparity: focus)
    }

    // MARK: Person matte

    static func personMatte(for upright: CIImage, quality: Quality) -> CIImage? {
        let request = VNGeneratePersonSegmentationRequest()
        request.qualityLevel = quality == .final ? .accurate : .balanced
        request.outputPixelFormat = kCVPixelFormatType_OneComponent8
        let handler = VNImageRequestHandler(ciImage: upright, options: [:])
        do {
            try handler.perform([request])
            guard let pb = request.results?.first?.pixelBuffer else { return nil }
            return StillProcessor.scaled(CIImage(cvPixelBuffer: pb), to: upright.extent)
        } catch {
            return nil
        }
    }

    // MARK: Render

    /// - Parameters:
    ///   - relativeDisparity: upright relative disparity, any size (scaled to the image).
    ///   - matte: upright person matte (1 = person), any size.
    static func render(image: CIImage, relativeDisparity: CIImage?, matte: CIImage?,
                       parameters: PortraitParameters, quality: Quality) -> CIImage {
        let extent = image.extent
        let disparity = relativeDisparity.map { StillProcessor.scaled($0, to: extent) }
        let personMask = matte.map { StillProcessor.scaled($0, to: extent) }

        // Subject mask: person matte where available, otherwise "near the focus plane".
        let subjectMask: CIImage = {
            if let personMask { return personMask }
            if let disparity { return ramp(disparity, from: 0.78, to: 0.92) }
            return CIImage(color: .white).cropped(to: extent)
        }()

        // Background blur amount: grows with distance behind the subject.
        var blurMask: CIImage
        if let disparity {
            blurMask = ramp(disparity, from: 0.95, to: 0.45)  // 1 far behind, 0 at subject
            if let personMask {
                blurMask = blurMask.applyingFilter("CIMultiplyCompositing", parameters: [
                    kCIInputBackgroundImageKey: invert(personMask)])
            }
        } else {
            blurMask = invert(subjectMask)
        }
        blurMask = blurMask.applyingGaussianBlur(sigma: quality == .final ? 6 : 3).cropped(to: extent)

        // f/1.4 -> strongest blur, f/16 -> almost none (relative to image size).
        let strength = CGFloat(max(0, min(1, (16 - parameters.aperture) / 14.6)))
        let maxRadius = extent.width * 0.022 * strength * strength + extent.width * 0.004 * strength
        var out = image
        if maxRadius > 0.5 {
            let f = CIFilter.maskedVariableBlur()
            f.inputImage = image.clampedToExtent()
            f.mask = blurMask
            f.radius = Float(maxRadius)
            out = f.outputImage?.cropped(to: extent) ?? image
        }
        return applyLighting(parameters.lighting, image: out, subjectMask: subjectMask.cropped(to: extent))
    }

    static func applyLighting(_ lighting: PortraitLighting, image: CIImage, subjectMask: CIImage) -> CIImage {
        let extent = image.extent
        switch lighting {
        case .natural:
            return image
        case .studio:
            let lit = image
                .applyingFilter("CIExposureAdjust", parameters: [kCIInputEVKey: 0.35])
                .applyingFilter("CIHighlightShadowAdjust", parameters: ["inputShadowAmount": 0.5, "inputHighlightAmount": 0.9])
            return blend(lit, over: image, mask: subjectMask, extent: extent)
        case .contour:
            let sculpted = image
                .applyingFilter("CIColorControls", parameters: [kCIInputContrastKey: 1.18, kCIInputSaturationKey: 0.95])
                .applyingFilter("CIHighlightShadowAdjust", parameters: ["inputShadowAmount": -0.35, "inputHighlightAmount": 1.0])
            let vignette = image.applyingFilter("CIVignette", parameters: [kCIInputIntensityKey: 0.9, kCIInputRadiusKey: 1.6])
            return blend(sculpted, over: vignette, mask: subjectMask, extent: extent)
        case .stage, .stageMono:
            var subject = image.applyingFilter("CIExposureAdjust", parameters: [kCIInputEVKey: 0.2])
            if lighting == .stageMono { subject = subject.applyingFilter("CIPhotoEffectNoir") }
            let black = CIImage(color: .black).cropped(to: extent)
            let soft = subjectMask.applyingGaussianBlur(sigma: 2).cropped(to: extent)
            return blend(subject, over: black, mask: soft, extent: extent)
        case .highKeyMono:
            let subject = image
                .applyingFilter("CIPhotoEffectMono")
                .applyingFilter("CIExposureAdjust", parameters: [kCIInputEVKey: 0.45])
                .applyingFilter("CIColorControls", parameters: [kCIInputContrastKey: 1.1])
            let white = CIImage(color: .white).cropped(to: extent)
            let soft = subjectMask.applyingGaussianBlur(sigma: 2).cropped(to: extent)
            return blend(subject, over: white, mask: soft, extent: extent)
        }
    }

    // MARK: helpers

    private static func blend(_ top: CIImage, over bottom: CIImage, mask: CIImage, extent: CGRect) -> CIImage {
        top.applyingFilter("CIBlendWithMask", parameters: [
            kCIInputBackgroundImageKey: bottom,
            kCIInputMaskImageKey: mask,
        ]).cropped(to: extent)
    }

    private static func invert(_ image: CIImage) -> CIImage {
        image.applyingFilter("CIColorInvert")
    }

    /// Linear ramp: output 0 at `from`, 1 at `to` (works in either direction), clamped.
    static func ramp(_ image: CIImage, from: CGFloat, to: CGFloat) -> CIImage {
        let a = 1 / (to - from)
        let b = -from * a
        return image.applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": CIVector(x: a, y: 0, z: 0, w: 0),
            "inputGVector": CIVector(x: a, y: 0, z: 0, w: 0),
            "inputBVector": CIVector(x: a, y: 0, z: 0, w: 0),
            "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 0),
            "inputBiasVector": CIVector(x: b, y: b, z: b, w: 1),
        ]).applyingFilter("CIColorClamp")
    }
}

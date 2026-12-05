import CoreImage
import CoreImage.CIFilterBuiltins
import Vision

/// Multi-frame noise reduction for the silent engine: frames are registered with Vision
/// and averaged in a 16-bit float accumulator, with a per-pixel motion mask so moving
/// subjects don't ghost. Used for normal low-light shots and for Night mode.
final class FrameMerger {
    private let reference: CIImage
    private let referenceSmall: CIImage
    private let registrationScale: CGFloat
    private let accumulator: CIImageAccumulator
    private let ghostThreshold: CGFloat
    private(set) var count = 1

    /// - Parameter ghostThreshold: luminance difference above which a pixel is treated as motion.
    init?(reference: CIImage, ghostThreshold: CGFloat = 0.08) {
        let extent = reference.extent
        guard let acc = CIImageAccumulator(extent: extent, format: .RGBAh) else { return nil }
        self.reference = reference
        self.registrationScale = min(1, 720 / max(extent.width, extent.height))
        self.referenceSmall = reference.transformed(by: CGAffineTransform(scaleX: registrationScale, y: registrationScale))
        self.accumulator = acc
        self.ghostThreshold = ghostThreshold
        acc.setImage(reference)
    }

    var result: CIImage { accumulator.image() }

    func add(_ frame: CIImage) {
        let aligned = align(frame).composited(over: reference).cropped(to: reference.extent)
        let safe = rejectMotion(aligned)
        count += 1
        let mix = CIFilter.dissolveTransition()
        mix.inputImage = accumulator.image()
        mix.targetImage = safe
        mix.time = Float(1.0 / Double(count))
        if let out = mix.outputImage?.cropped(to: reference.extent) {
            accumulator.setImage(out)
        }
    }

    /// Translational registration (hand shake over a few frames is mostly translation).
    private func align(_ frame: CIImage) -> CIImage {
        let small = frame.transformed(by: CGAffineTransform(scaleX: registrationScale, y: registrationScale))
        let request = VNTranslationalImageRegistrationRequest(targetedCIImage: small, options: [:])
        let handler = VNImageRequestHandler(ciImage: referenceSmall, options: [:])
        do {
            try handler.perform([request])
            guard let obs = request.results?.first as? VNImageTranslationAlignmentObservation else { return frame }
            let t = obs.alignmentTransform
            let dx = t.tx / registrationScale, dy = t.ty / registrationScale
            // Ignore implausible jumps (registration failure).
            if abs(dx) > reference.extent.width * 0.08 || abs(dy) > reference.extent.height * 0.08 { return frame }
            return frame.transformed(by: CGAffineTransform(translationX: dx, y: dy))
        } catch {
            return frame
        }
    }

    /// Replaces pixels that differ strongly from the reference (motion) with the reference.
    private func rejectMotion(_ frame: CIImage) -> CIImage {
        let diff = frame.applyingFilter("CIDifferenceBlendMode", parameters: [kCIInputBackgroundImageKey: reference])
        let third = CIVector(x: 1.0 / 3, y: 1.0 / 3, z: 1.0 / 3, w: 0)
        let gray = diff.applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": third, "inputGVector": third, "inputBVector": third,
            "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 0),
            "inputBiasVector": CIVector(x: 0, y: 0, z: 0, w: 1),
        ])
        // mask = 1 where similar (keep frame), 0 where moving (use reference).
        let lo = ghostThreshold * 0.5, hi = ghostThreshold
        let a = -1 / (hi - lo), b = 1 + lo / (hi - lo)
        let mask = gray.applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": CIVector(x: a, y: 0, z: 0, w: 0),
            "inputGVector": CIVector(x: 0, y: a, z: 0, w: 0),
            "inputBVector": CIVector(x: 0, y: 0, z: a, w: 0),
            "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
            "inputBiasVector": CIVector(x: b, y: b, z: b, w: 0),
        ])
        .applyingFilter("CIColorClamp")
        .applyingGaussianBlur(sigma: 3)
        .cropped(to: reference.extent)
        return frame.applyingFilter("CIBlendWithMask", parameters: [
            kCIInputBackgroundImageKey: reference,
            kCIInputMaskImageKey: mask,
        ])
    }

    // MARK: Finishing

    /// Restores micro-contrast after averaging (averaging softens slightly).
    static func sharpen(_ image: CIImage, amount: Float) -> CIImage {
        let f = CIFilter.unsharpMask()
        f.inputImage = image
        f.radius = 1.6
        f.intensity = amount
        return f.outputImage?.cropped(to: image.extent) ?? image
    }

    /// Night-mode tone mapping: lift shadows, keep highlights, gentle denoise.
    static func nightToneMap(_ image: CIImage, gain: Float) -> CIImage {
        var out = image
        if gain > 0.01 {
            let e = CIFilter.exposureAdjust()
            e.inputImage = out
            e.ev = gain
            out = e.outputImage ?? out
        }
        let hs = CIFilter.highlightShadowAdjust()
        hs.inputImage = out
        hs.shadowAmount = 0.45
        hs.highlightAmount = 0.82
        out = hs.outputImage ?? out
        let nr = CIFilter.noiseReduction()
        nr.inputImage = out
        nr.noiseLevel = 0.012
        nr.sharpness = 0.5
        out = nr.outputImage ?? out
        let v = CIFilter.vibrance()
        v.inputImage = out
        v.amount = 0.15
        out = v.outputImage ?? out
        return out.cropped(to: image.extent)
    }
}

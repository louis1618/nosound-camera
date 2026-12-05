import CoreImage
import CoreLocation
import UIKit
import Vision

/// Sweep panorama built from full-resolution video frames (silent by construction).
///
/// Every incoming frame is registered against the last accepted frame with Vision's
/// translational registration on a small copy; when the camera has advanced far enough,
/// the frame's central slit is feather-blended into a large canvas. Cross-axis drift is
/// reported so the UI can show the "keep the arrow on the line" guide, and the canvas is
/// cropped to the area every strip covered at the end.
final class PanoramaEngine {
    struct Progress {
        /// 0...1 of the maximum sweep.
        var fraction: Double
        /// Cross-axis drift relative to frame height (−1...1); 0 = on the line.
        var drift: Double
        /// True when the sweep is too fast for good overlap.
        var tooFast: Bool
        /// Small preview of the panorama so far.
        var preview: UIImage?
    }

    enum Direction { case forward, backward }

    var onProgress: ((Progress) -> Void)?
    var onAutoFinish: (() -> Void)?

    private let hub: FrameHub
    private let queue = DispatchQueue(label: "pano.stitch", qos: .userInitiated)
    private var tap: UUID?
    private var busy = false
    private let busyLock = NSLock()

    // Session state (stitch queue)
    private var orientation: PhysicalOrientation = .portrait
    private var direction: Direction = .forward
    private var location: CLLocation?
    private var style = StyleParameters()
    private var canvas: CGContext?
    private var previewCanvas: CGContext?
    private var scale: CGFloat = 1           // canvas pixels per frame pixel
    private var previewScale: CGFloat = 1
    private var frameSize: CGSize = .zero    // in sweep space (x = sweep axis)
    private var canvasSize: CGSize = .zero
    private var reference: CGImage?          // small grayscale of last accepted frame
    private var registrationScale: CGFloat = 0.125
    private var origin: CGPoint = .zero      // last accepted frame origin (sweep space, frame px)
    private var pendingOffset: CGPoint = .zero
    private var lastCenter: CGFloat = 0
    private var minY: CGFloat = 0
    private var maxY: CGFloat = 0
    private var startX: CGFloat = 0
    private var acceptedFrames = 0
    private var lastPreviewTime = CFAbsoluteTimeGetCurrent()
    private var lastFrame: CIImage?
    private var finished = false

    private static let context = CIContext(options: [.workingFormat: CIFormat.RGBAh,
                                                     .workingColorSpace: CGColorSpace(name: CGColorSpace.displayP3)!])

    init(hub: FrameHub) {
        self.hub = hub
    }

    var isRunning: Bool { tap != nil }

    func start(orientation: PhysicalOrientation, direction: Direction, style: StyleParameters, location: CLLocation?) {
        queue.async { [self] in
            reset()
            self.orientation = orientation
            self.direction = direction
            self.style = style
            self.location = location
        }
        tap = hub.addVideoTap { [weak self] sb in self?.receive(sb) }
    }

    func cancel() {
        hub.removeTap(tap); tap = nil
        queue.async { [self] in reset() }
    }

    func finish(_ completion: @escaping (Result<String?, Error>) -> Void) {
        hub.removeTap(tap); tap = nil
        queue.async { [self] in
            guard !finished else { return }
            finished = true
            // Draw the remainder of the last accepted frame so the end isn't cut at the slit.
            if let last = lastFrame { draw(last, from: lastCenter, to: origin.x + frameSize.width) }
            guard let url = renderFinal() else {
                reset()
                DispatchQueue.main.async { completion(.failure(CaptureError.writerFailed(String(localized: "Move the camera slowly to take a panorama.")))) }
                return
            }
            reset()
            MediaLibrary.save(.init(photo: url, location: location), completion: completion)
        }
    }

    private func reset() {
        canvas = nil
        previewCanvas = nil
        reference = nil
        lastFrame = nil
        acceptedFrames = 0
        origin = .zero
        pendingOffset = .zero
        finished = false
    }

    // MARK: frames

    private func receive(_ sb: CMSampleBuffer) {
        busyLock.lock()
        if busy { busyLock.unlock(); return }
        busy = true
        busyLock.unlock()
        guard let pb = CMSampleBufferGetImageBuffer(sb) else { setIdle(); return }
        let image = CIImage(cvPixelBuffer: pb)
        queue.async { [self] in
            process(image)
            setIdle()
        }
    }

    private func setIdle() {
        busyLock.lock(); busy = false; busyLock.unlock()
    }

    /// Rotates the raw sensor frame so the sweep runs along +x.
    private func sweepSpace(_ raw: CIImage) -> CIImage {
        var image = raw.oriented(orientation.imageOrientation(for: .back))
        if orientation.isLandscape {
            // Landscape panoramas sweep vertically: rotate so that "up" becomes +x.
            image = image.oriented(.left)
        }
        return image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))
    }

    private func process(_ raw: CIImage) {
        guard !finished else { return }
        let frame = sweepSpace(raw)
        if canvas == nil {
            guard setUp(with: frame) else { return }
            accept(frame, offset: .zero, first: true)
            return
        }
        guard let reference else { return }
        let small = makeSmall(frame)
        let request = VNTranslationalImageRegistrationRequest(targetedCGImage: small, options: [:])
        let handler = VNImageRequestHandler(cgImage: reference, options: [:])
        guard (try? handler.perform([request])) != nil,
              let obs = request.results?.first as? VNImageTranslationAlignmentObservation else { return }
        let dx = obs.alignmentTransform.tx / registrationScale
        let dy = obs.alignmentTransform.ty / registrationScale
        let advance = direction == .forward ? dx : -dx
        let w = frameSize.width
        if advance < -w * 0.02 || abs(dx) > w * 0.45 { return }      // backwards or lost track
        let step = w * 0.035
        let tooFast = advance > w * 0.25
        if advance >= step {
            accept(frame, offset: CGPoint(x: dx, y: dy), first: false)
        }
        report(tooFast: tooFast)
    }

    private func setUp(with frame: CIImage) -> Bool {
        frameSize = frame.extent.size
        let cross = frameSize.height
        scale = min(1, 3600 / cross)
        let maxSweep = min(frameSize.width * 6, 13_000 / scale)
        canvasSize = CGSize(width: (maxSweep * scale).rounded(), height: (cross * 1.24 * scale).rounded())
        guard let cs = CGColorSpace(name: CGColorSpace.displayP3),
              let ctx = CGContext(data: nil, width: Int(canvasSize.width), height: Int(canvasSize.height), bitsPerComponent: 8,
                                  bytesPerRow: 0, space: cs, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
        canvas = ctx
        previewScale = 120 / canvasSize.height
        previewCanvas = CGContext(data: nil, width: Int(canvasSize.width * previewScale), height: 120, bitsPerComponent: 8,
                                  bytesPerRow: 0, space: cs, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        registrationScale = min(1, 480 / max(frameSize.width, frameSize.height))
        // The first frame sits at the leading end of the canvas, vertically centred.
        startX = direction == .forward ? 0 : maxSweep - frameSize.width
        origin = CGPoint(x: startX, y: (canvasSize.height / scale - cross) / 2)
        minY = origin.y
        maxY = origin.y
        return true
    }

    private func makeSmall(_ frame: CIImage) -> CGImage? {
        let small = frame
            .transformed(by: CGAffineTransform(scaleX: registrationScale, y: registrationScale))
            .applyingFilter("CIPhotoEffectMono")
        return Self.context.createCGImage(small, from: small.extent)
    }

    private func accept(_ frame: CIImage, offset: CGPoint, first: Bool) {
        let newOrigin = CGPoint(x: origin.x + offset.x, y: origin.y + offset.y)
        let center = newOrigin.x + frameSize.width / 2
        let maxX = canvasSize.width / scale
        if newOrigin.x < 0 || newOrigin.x + frameSize.width > maxX {
            finishAutomatically(); return
        }
        origin = newOrigin
        minY = min(minY, origin.y)
        maxY = max(maxY, origin.y)
        if first {
            let from = direction == .forward ? origin.x : center
            let to = direction == .forward ? center + frameSize.width * 0.12 : origin.x + frameSize.width
            drawStrip(frame, from: from, to: to, feather: false)
        } else {
            let boundary = (lastCenter + center) / 2
            if direction == .forward {
                drawStrip(frame, from: boundary, to: center + frameSize.width * 0.12, feather: true)
            } else {
                drawStrip(frame, from: center - frameSize.width * 0.12, to: boundary, feather: true)
            }
        }
        lastCenter = center
        lastFrame = frame
        reference = makeSmall(frame)
        acceptedFrames += 1
    }

    private func draw(_ frame: CIImage, from: CGFloat, to: CGFloat) {
        if direction == .forward {
            drawStrip(frame, from: from, to: to, feather: true)
        } else {
            drawStrip(frame, from: origin.x, to: from, feather: true)
        }
    }

    /// Draws the part of `frame` (at `origin`) that covers canvas x ∈ [from, to] (frame px).
    private func drawStrip(_ frame: CIImage, from: CGFloat, to: CGFloat, feather: Bool) {
        guard let canvas, to > from else { return }
        let localFrom = max(0, from - origin.x)
        let localTo = min(frameSize.width, to - origin.x)
        guard localTo > localFrom else { return }
        let featherWidth = feather ? min(frameSize.width * 0.04, (localTo - localFrom) / 2) : 0
        let pad = featherWidth
        let leading = direction == .forward
        let x0 = leading ? max(0, localFrom - pad) : localFrom
        let x1 = leading ? localTo : min(frameSize.width, localTo + pad)
        var strip = frame.cropped(to: CGRect(x: x0, y: 0, width: x1 - x0, height: frameSize.height))
        if featherWidth > 0 {
            // Alpha ramp across the seam so the new strip fades into what is already there.
            let p0 = leading ? CIVector(x: x0, y: 0) : CIVector(x: x1, y: 0)
            let p1 = leading ? CIVector(x: x0 + 2 * featherWidth, y: 0) : CIVector(x: x1 - 2 * featherWidth, y: 0)
            let ramp = CIFilter(name: "CILinearGradient", parameters: [
                "inputPoint0": p0, "inputPoint1": p1,
                "inputColor0": CIColor(red: 0, green: 0, blue: 0, alpha: 0),
                "inputColor1": CIColor(red: 1, green: 1, blue: 1, alpha: 1),
            ])?.outputImage?.cropped(to: strip.extent)
            if let ramp {
                strip = strip.applyingFilter("CIBlendWithAlphaMask", parameters: [
                    kCIInputBackgroundImageKey: CIImage.clear.cropped(to: strip.extent),
                    kCIInputMaskImageKey: ramp,
                ])
            }
        }
        strip = strip.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cg = Self.context.createCGImage(strip, from: strip.extent, format: .RGBA8,
                                                  colorSpace: CGColorSpace(name: CGColorSpace.displayP3)) else { return }
        let rect = CGRect(x: (origin.x + x0) * scale, y: origin.y * scale, width: strip.extent.width, height: strip.extent.height)
        canvas.draw(cg, in: rect)
        if let previewCanvas {
            previewCanvas.interpolationQuality = .low
            previewCanvas.draw(cg, in: rect.applying(CGAffineTransform(scaleX: previewScale, y: previewScale)))
        }
    }

    private func finishAutomatically() {
        guard !finished else { return }
        DispatchQueue.main.async { self.onAutoFinish?() }
    }

    private func report(tooFast: Bool) {
        let span = canvasSize.width / scale - frameSize.width
        let travelled = abs(origin.x - startX)
        var preview: UIImage?
        let now = CFAbsoluteTimeGetCurrent()
        if now - lastPreviewTime > 0.15, let img = previewCanvas?.makeImage() {
            lastPreviewTime = now
            preview = UIImage(cgImage: img)
        }
        let centeredDrift = (origin.y - (canvasSize.height / scale - frameSize.height) / 2) / frameSize.height
        let progress = Progress(fraction: Double(travelled / max(1, span)), drift: Double(centeredDrift), tooFast: tooFast, preview: preview)
        DispatchQueue.main.async { self.onProgress?(progress) }
    }

    // MARK: output

    private func renderFinal() -> URL? {
        guard let canvas, acceptedFrames >= 4, let full = canvas.makeImage() else { return nil }
        // Horizontal extent actually covered, and the vertical band every strip covered.
        let covered: CGRect = {
            let lo = direction == .forward ? startX : origin.x
            let hi = direction == .forward ? origin.x + frameSize.width : startX + frameSize.width
            let y0 = maxY, y1 = minY + frameSize.height
            return CGRect(x: lo * scale, y: y0 * scale, width: (hi - lo) * scale, height: max(1, (y1 - y0) * scale)).integral
        }()
        // CGImage cropping uses a top-left origin.
        let flipped = CGRect(x: covered.minX, y: CGFloat(full.height) - covered.maxY, width: covered.width, height: covered.height)
        guard let cropped = full.cropping(to: flipped) else { return nil }
        var image = CIImage(cgImage: cropped)
        if orientation.isLandscape {
            image = image.oriented(.right)
            image = image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))
        }
        image = StyleRenderer.apply(style, to: image)
        let meta = ImageEncoder.metadata(exif: [:], location: location, lensModel: nil, livePhotoIdentifier: nil)
        return try? ImageEncoder.encode(image, format: .heif, metadata: meta).url
    }
}

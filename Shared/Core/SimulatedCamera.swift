import CoreImage
import CoreImage.CIFilterBuiltins
import CoreMedia
import UIKit

/// Synthetic frame source used when no camera hardware exists (iOS Simulator, previews).
/// It feeds the same FrameHub as the real camera, so every pipeline can run end to end.
final class SimulatedCamera {
    private let hub: FrameHub
    private let onFrame: () -> Void
    private let queue = DispatchQueue(label: "camera.simulated", qos: .userInteractive)
    private let context = CIContext(options: [.cacheIntermediates: false])
    private var timer: DispatchSourceTimer?
    private var pool: CVPixelBufferPool?
    private var size = CGSize(width: 1440, height: 1080)
    private var frameIndex: Int64 = 0
    private var position: CameraPosition = .back
    var zoom: CGFloat = 1

    init(hub: FrameHub, onFrame: @escaping () -> Void) {
        self.hub = hub
        self.onFrame = onFrame
    }

    func configure(mode: CaptureMode, position: CameraPosition) {
        queue.sync {
            self.position = position
            size = mode.isMovie ? CGSize(width: 1920, height: 1080) : CGSize(width: 1440, height: 1080)
            pool = PixelBufferUtils.makePool(width: Int(size.width), height: Int(size.height),
                                             format: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange)
        }
    }

    func start() {
        queue.async { [self] in
            guard timer == nil else { return }
            let t = DispatchSource.makeTimerSource(queue: queue)
            t.schedule(deadline: .now(), repeating: .milliseconds(33))
            t.setEventHandler { [weak self] in self?.tick() }
            t.resume()
            timer = t
        }
    }

    func stop() {
        queue.async { [self] in
            timer?.cancel()
            timer = nil
        }
    }

    private func tick() {
        guard let pool else { return }
        var pbOut: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pbOut)
        guard let pb = pbOut else { return }
        let t = Double(frameIndex) / 30
        frameIndex += 1
        // The scene is drawn upright for a portrait phone, then rotated into sensor orientation.
        let portraitSize = CGSize(width: size.height, height: size.width)
        var scene = makeScene(size: portraitSize, time: t)
        let z = max(1, zoom)
        if z > 1 {
            let crop = CGRect(x: portraitSize.width * (1 - 1 / z) / 2, y: portraitSize.height * (1 - 1 / z) / 2,
                              width: portraitSize.width / z, height: portraitSize.height / z)
            scene = scene.cropped(to: crop)
                .transformed(by: CGAffineTransform(translationX: -crop.minX, y: -crop.minY))
                .transformed(by: CGAffineTransform(scaleX: z, y: z))
        }
        // Inverse of `.right` (90° clockwise): rotate counter-clockwise into landscape sensor space.
        let sensor = scene.oriented(.left)
        let normalized = sensor.transformed(by: CGAffineTransform(translationX: -sensor.extent.minX, y: -sensor.extent.minY))
        context.render(normalized, to: pb, bounds: CGRect(origin: .zero, size: size), colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        let time = CMTime(value: frameIndex, timescale: 30)
        if let sb = PixelBufferUtils.makeSampleBuffer(pixelBuffer: pb, time: time, duration: CMTime(value: 1, timescale: 30)) {
            hub.publishVideo(sb)
            onFrame()
        }
    }

    private func makeScene(size: CGSize, time: Double) -> CIImage {
        let rect = CGRect(origin: .zero, size: size)
        let sky = CIFilter.linearGradient()
        sky.point0 = CGPoint(x: 0, y: size.height)
        sky.point1 = CGPoint(x: 0, y: size.height * 0.35)
        if position == .back {
            sky.color0 = CIColor(red: 0.18, green: 0.36, blue: 0.72)
            sky.color1 = CIColor(red: 0.98, green: 0.72, blue: 0.48)
        } else {
            sky.color0 = CIColor(red: 0.35, green: 0.32, blue: 0.30)
            sky.color1 = CIColor(red: 0.62, green: 0.55, blue: 0.50)
        }
        var image = sky.outputImage!.cropped(to: rect)

        let sun = CIFilter.radialGradient()
        sun.center = CGPoint(x: size.width * (0.65 + 0.03 * sin(time * 0.4)), y: size.height * 0.62)
        sun.radius0 = Float(size.width * 0.05)
        sun.radius1 = Float(size.width * 0.28)
        sun.color0 = CIColor(red: 1, green: 0.95, blue: 0.8, alpha: 1)
        sun.color1 = CIColor(red: 1, green: 0.8, blue: 0.5, alpha: 0)
        image = sun.outputImage!.cropped(to: rect).composited(over: image)

        // Layered hills.
        let hills: [(CGFloat, CGFloat, CIColor)] = [
            (0.42, 0.9, CIColor(red: 0.25, green: 0.33, blue: 0.42)),
            (0.33, 1.3, CIColor(red: 0.16, green: 0.26, blue: 0.22)),
            (0.22, 1.8, CIColor(red: 0.08, green: 0.16, blue: 0.12)),
        ]
        for (i, hill) in hills.enumerated() {
            let g = CIFilter.radialGradient()
            g.center = CGPoint(x: size.width * (0.3 + 0.35 * CGFloat(i)), y: -size.height * hill.1 * 0.55 + size.height * hill.0)
            g.radius0 = Float(size.height * hill.1 * 0.55)
            g.radius1 = Float(size.height * hill.1 * 0.55 + 2)
            g.color0 = hill.2
            g.color1 = CIColor(red: 0, green: 0, blue: 0, alpha: 0)
            image = g.outputImage!.cropped(to: rect).composited(over: image)
        }

        if position == .front {
            // A soft "subject" silhouette for portrait / selfie previews.
            let head = CIFilter.radialGradient()
            head.center = CGPoint(x: size.width / 2, y: size.height * 0.55)
            head.radius0 = Float(size.width * 0.17)
            head.radius1 = Float(size.width * 0.175)
            head.color0 = CIColor(red: 0.86, green: 0.68, blue: 0.56)
            head.color1 = CIColor(red: 0, green: 0, blue: 0, alpha: 0)
            image = head.outputImage!.cropped(to: rect).composited(over: image)
        }

        // Fine noise so that the merge/denoise paths have something to work with.
        let noise = CIFilter.randomGenerator().outputImage!
            .transformed(by: CGAffineTransform(translationX: CGFloat(frameIndex % 97), y: 0))
            .cropped(to: rect)
            .applyingFilter("CIColorMatrix", parameters: [
                "inputRVector": CIVector(x: 0.02, y: 0, z: 0, w: 0),
                "inputGVector": CIVector(x: 0, y: 0.02, z: 0, w: 0),
                "inputBVector": CIVector(x: 0, y: 0, z: 0.02, w: 0),
                "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
                "inputBiasVector": CIVector(x: -0.01, y: -0.01, z: -0.01, w: 0),
            ])
        image = noise.applyingFilter("CIAdditionCompositing", parameters: [kCIInputBackgroundImageKey: image])
        return image.cropped(to: rect)
    }
}

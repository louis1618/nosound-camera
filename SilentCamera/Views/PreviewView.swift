import AVFoundation
import CoreImage
import MetalKit
import SwiftUI

/// The live viewfinder.
///
/// The native `AVCaptureVideoPreviewLayer` is always used for the lowest latency and HDR
/// display. When a Photographic Style, Portrait effect or the simulator feed is active, a
/// Metal view renders processed frames from the FrameHub on top of it — using the same
/// renderers as the final photo, so what you see is what you get.
struct PreviewView: UIViewRepresentable {
    let model: CameraModel
    var showsEffects: Bool
    var proxy: PreviewProxy

    func makeUIView(context: Context) -> PreviewContainerView {
        let view = PreviewContainerView(session: model.controller.session, hub: model.controller.hub)
        proxy.container = view
        return view
    }

    func updateUIView(_ view: PreviewContainerView, context: Context) {
        view.effect.style = model.style
        view.effect.portrait = model.mode == .portrait && !model.isSwitching
            ? PortraitParameters(aperture: model.portraitAperture, lighting: model.portraitLighting) : nil
        view.effect.mirror = model.position == .front
        view.effect.isActive = showsEffects || model.info.isSimulated
    }
}

final class PreviewContainerView: UIView {
    let previewLayer: AVCaptureVideoPreviewLayer
    let effect: EffectRenderView

    init(session: AVCaptureSession, hub: FrameHub) {
        previewLayer = AVCaptureVideoPreviewLayer(session: session)
        effect = EffectRenderView(hub: hub)
        super.init(frame: .zero)
        backgroundColor = .black
        clipsToBounds = true
        previewLayer.videoGravity = .resizeAspectFill
        layer.addSublayer(previewLayer)
        addSubview(effect)
        // The UI is portrait-only, so the preview is always rotated for a portrait screen.
        if let c = previewLayer.connection, c.isVideoRotationAngleSupported(90) {
            c.videoRotationAngle = 90
        }
    }

    required init?(coder: NSCoder) { fatalError() }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        previewLayer.frame = bounds
        if let c = previewLayer.connection, c.videoRotationAngle != 90, c.isVideoRotationAngleSupported(90) {
            c.videoRotationAngle = 90
        }
        CATransaction.commit()
        effect.frame = bounds
    }

    /// View point → capture-device point of interest.
    func devicePoint(for point: CGPoint) -> CGPoint {
        if previewLayer.connection != nil {
            return previewLayer.captureDevicePointConverted(fromLayerPoint: point)
        }
        return CGPoint(x: point.y / max(1, bounds.height), y: 1 - point.x / max(1, bounds.width))
    }
}

/// Renders processed camera frames with Core Image into a Metal drawable.
final class EffectRenderView: MTKView, MTKViewDelegate {
    var style = StyleParameters()
    var portrait: PortraitParameters?
    var mirror = false
    var isActive = false {
        didSet {
            guard isActive != oldValue else { return }
            isHidden = !isActive
            isPaused = !isActive
            if isActive { attach() } else { detach() }
        }
    }

    private let hub: FrameHub
    private var tap: UUID?
    private let ciContext: CIContext
    private let commandQueue: MTLCommandQueue?
    private let lock = NSLock()
    private var latest: CVPixelBuffer?
    private var matte: CIImage?
    private var matteBusy = false
    private var frameCounter = 0
    private let matteQueue = DispatchQueue(label: "preview.matte", qos: .userInitiated)

    init(hub: FrameHub) {
        self.hub = hub
        let device = MTLCreateSystemDefaultDevice()
        commandQueue = device?.makeCommandQueue()
        ciContext = device.map { CIContext(mtlDevice: $0, options: [.cacheIntermediates: false, .name: "SilentCamera.preview"]) }
            ?? CIContext()
        super.init(frame: .zero, device: device)
        framebufferOnly = false
        colorPixelFormat = .bgra8Unorm
        preferredFramesPerSecond = 30
        isOpaque = true
        contentMode = .scaleAspectFill
        delegate = self
        isHidden = true
        isPaused = true
        enableSetNeedsDisplay = false
        backgroundColor = .black
    }

    required init(coder: NSCoder) { fatalError() }

    private func attach() {
        guard tap == nil else { return }
        tap = hub.addVideoTap { [weak self] sb in
            guard let self, let pb = CMSampleBufferGetImageBuffer(sb) else { return }
            self.lock.lock(); self.latest = pb; self.lock.unlock()
        }
    }

    private func detach() {
        hub.removeTap(tap)
        tap = nil
        lock.lock(); latest = nil; lock.unlock()
    }

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {}

    func draw(in view: MTKView) {
        lock.lock()
        let pb = latest
        lock.unlock()
        guard let pb, let drawable = currentDrawable, let commandQueue,
              let buffer = commandQueue.makeCommandBuffer() else { return }

        var image = CIImage(cvPixelBuffer: pb)
        // Downscale early: the drawable is ~1.2k px wide.
        let target = drawableSize
        let upright = image.oriented(.right)
        let fill = max(target.width / upright.extent.width, target.height / upright.extent.height)
        image = upright.transformed(by: CGAffineTransform(scaleX: fill, y: fill))
        if mirror { image = image.transformed(by: CGAffineTransform(scaleX: -1, y: 1)) }
        image = image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))

        if let portrait {
            updateMatte(for: image)
            var relative: CIImage?
            if let (depth, _) = hub.newestDepth, let info = PortraitRenderer.relativeDisparity(from: depth) {
                relative = info.relative.oriented(.right)
                if mirror { relative = relative?.transformed(by: CGAffineTransform(scaleX: -1, y: 1)) }
            }
            lock.lock(); let m = matte; lock.unlock()
            image = PortraitRenderer.render(image: image, relativeDisparity: relative, matte: m, parameters: portrait, quality: .preview)
        }
        image = StyleRenderer.apply(style, to: image)

        // Centre crop into the drawable (aspect fill).
        let dx = (image.extent.width - target.width) / 2
        let dy = (image.extent.height - target.height) / 2
        image = image.transformed(by: CGAffineTransform(translationX: -dx - image.extent.minX, y: -dy - image.extent.minY))

        let destination = CIRenderDestination(width: Int(target.width), height: Int(target.height),
                                              pixelFormat: colorPixelFormat, commandBuffer: buffer,
                                              mtlTextureProvider: { drawable.texture })
        destination.colorSpace = CGColorSpace(name: CGColorSpace.displayP3)
        _ = try? ciContext.startTask(toRender: image.cropped(to: CGRect(origin: .zero, size: target)), to: destination)
        buffer.present(drawable)
        buffer.commit()
    }

    /// Person segmentation is expensive: refresh it asynchronously every few frames.
    private func updateMatte(for image: CIImage) {
        frameCounter += 1
        lock.lock()
        let busy = matteBusy
        if !busy && frameCounter % 3 == 0 { matteBusy = true }
        lock.unlock()
        guard !busy, frameCounter % 3 == 0 else { return }
        let small = image.transformed(by: CGAffineTransform(scaleX: 0.5, y: 0.5))
        matteQueue.async { [weak self] in
            let m = PortraitRenderer.personMatte(for: small, quality: .preview)
            guard let self else { return }
            self.lock.lock()
            self.matte = m.map { StillProcessor.scaled($0, to: image.extent) }
            self.matteBusy = false
            self.lock.unlock()
        }
    }
}

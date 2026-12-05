import AVFoundation
import CoreImage
import UIKit

/// Uses Apple's full photo pipeline (Deep Fusion / Smart HDR / 24–48 MP / ProRAW / native
/// Live Photos and depth) **only** where `AVCapturePhotoOutput.isShutterSoundSuppressionSupported`
/// is true, with `isShutterSoundSuppressionEnabled` set on every capture. Where the region
/// requires the sound (e.g. Korea, Japan) the app never instantiates this engine.
final class SystemPhotoEngine: StillCaptureEngine {
    let kind: StillEngineKind = .systemSuppressed
    weak var observer: StillCaptureObserver?

    private let controller: CameraController
    private var processors: [Int64: PhotoProcessor] = [:]
    private let lock = NSLock()

    init(controller: CameraController) {
        self.controller = controller
    }

    static var isAvailable: Bool {
        AVCapturePhotoOutput().isShutterSoundSuppressionSupported
    }

    func capture(_ request: StillCaptureRequest) {
        let output = controller.photoOutput
        controller.sessionQueue.async { [self] in
            // Hard guarantee: never call capturePhoto unless the sound can be suppressed.
            guard output.isShutterSoundSuppressionSupported, controller.session.outputs.contains(output) else {
                DispatchQueue.main.async {
                    self.observer?.stillCapture(request.id, didFinishWith: .failure(CaptureError.busy))
                }
                return
            }
            let settings = makeSettings(for: request, output: output)
            settings.isShutterSoundSuppressionEnabled = true

            if let connection = output.connection(with: .video) {
                let angle = request.orientation.videoRotationAngle(for: request.position)
                if connection.isVideoRotationAngleSupported(angle) { connection.videoRotationAngle = angle }
                if connection.isVideoMirroringSupported { connection.isVideoMirrored = request.mirror }
            }

            let processor = PhotoProcessor(request: request, observer: observer) { [weak self] id in
                self?.lock.lock(); self?.processors[id] = nil; self?.lock.unlock()
            }
            lock.lock(); processors[settings.uniqueID] = processor; lock.unlock()
            output.capturePhoto(with: settings, delegate: processor)
        }
    }

    private func makeSettings(for request: StillCaptureRequest, output: AVCapturePhotoOutput) -> AVCapturePhotoSettings {
        let settings: AVCapturePhotoSettings
        if request.resolution == .proRAW, output.isAppleProRAWEnabled,
           let raw = output.availableRawPhotoPixelFormatTypes.first(where: { AVCapturePhotoOutput.isAppleProRAWPixelFormat($0) }) {
            let processed: [String: Any]? = output.availablePhotoCodecTypes.contains(.hevc) ? [AVVideoCodecKey: AVVideoCodecType.hevc] : nil
            settings = AVCapturePhotoSettings(rawPixelFormatType: raw, processedFormat: processed)
        } else if request.fileFormat == .heif, output.availablePhotoCodecTypes.contains(.hevc) {
            settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.hevc])
        } else {
            settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
        }
        settings.maxPhotoDimensions = output.maxPhotoDimensions
        settings.photoQualityPrioritization = request.isBurst ? .speed : .quality
        if output.supportedFlashModes.contains(request.flash ? .on : .off) {
            settings.flashMode = request.flash ? .on : .off
        }
        if request.livePhoto, output.isLivePhotoCaptureEnabled {
            settings.livePhotoMovieFileURL = ImageEncoder.temporaryURL(ext: "mov")
        }
        if request.portrait != nil {
            if output.isDepthDataDeliveryEnabled {
                settings.isDepthDataDeliveryEnabled = true
                settings.embedsDepthDataInPhoto = true
            }
            if output.isPortraitEffectsMatteDeliveryEnabled {
                settings.isPortraitEffectsMatteDeliveryEnabled = true
                settings.embedsPortraitEffectsMatteInPhoto = true
            }
        }
        if let location = request.location {
            settings.metadata = [kCGImagePropertyGPSDictionary as String: ImageEncoder.gps(location)]
        }
        if let first = settings.availablePreviewPhotoPixelFormatTypes.first {
            settings.previewPhotoFormat = [kCVPixelBufferPixelFormatTypeKey as String: first,
                                           kCVPixelBufferWidthKey as String: 240,
                                           kCVPixelBufferHeightKey as String: 240]
        }
        return settings
    }
}

private final class PhotoProcessor: NSObject, AVCapturePhotoCaptureDelegate {
    let request: StillCaptureRequest
    weak var observer: StillCaptureObserver?
    let done: (Int64) -> Void
    private var photoData: Data?
    private var photo: AVCapturePhoto?
    private var rawData: Data?
    private var liveURL: URL?

    init(request: StillCaptureRequest, observer: StillCaptureObserver?, done: @escaping (Int64) -> Void) {
        self.request = request
        self.observer = observer
        self.done = done
    }

    func photoOutput(_ output: AVCapturePhotoOutput, willBeginCaptureFor resolvedSettings: AVCaptureResolvedPhotoSettings) {
        DispatchQueue.main.async { self.observer?.stillCaptureDidStart(self.request.id) }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, willCapturePhotoFor resolvedSettings: AVCaptureResolvedPhotoSettings) {
        DispatchQueue.main.async { self.observer?.stillCaptureDidExpose(self.request.id) }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        guard error == nil else { return }
        if photo.isRawPhoto {
            rawData = photo.fileDataRepresentation()
            return
        }
        self.photo = photo
        photoData = photo.fileDataRepresentation()
        if let preview = photo.previewCGImageRepresentation() {
            let o = request.orientation.imageOrientation(for: request.position)
            var image = CIImage(cgImage: preview).oriented(o)
            image = StillProcessor.crop(image, to: request.aspect, landscape: request.orientation.isLandscape)
            image = StyleRenderer.apply(request.style, to: image)
            if let thumb = ImageEncoder.thumbnail(image) {
                DispatchQueue.main.async { self.observer?.stillCapture(self.request.id, thumbnail: thumb) }
            }
        }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingLivePhotoToMovieFileAt outputFileURL: URL,
                     duration: CMTime, photoDisplayTime: CMTime, resolvedSettings: AVCaptureResolvedPhotoSettings, error: Error?) {
        if error == nil { liveURL = outputFileURL }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishCaptureFor resolvedSettings: AVCaptureResolvedPhotoSettings, error: Error?) {
        defer { done(resolvedSettings.uniqueID) }
        if let error {
            report(.failure(error)); return
        }
        DispatchQueue.global(qos: .userInitiated).async { [self] in
            do {
                let url = try finalPhotoURL()
                MediaLibrary.save(.init(photo: url, pairedVideo: liveURL, location: request.location)) { result in
                    self.report(result)
                }
            } catch {
                report(.failure(error))
            }
        }
    }

    /// Writes the photo. Untouched captures are saved byte-for-byte (keeping HDR gain maps,
    /// depth and Apple maker notes); crops, styles and portrait renders are re-encoded.
    private func finalPhotoURL() throws -> URL {
        if let rawData {
            let url = ImageEncoder.temporaryURL(ext: "dng")
            try rawData.write(to: url)
            return url
        }
        guard let data = photoData else { throw CaptureError.renderFailed }
        let needsProcessing = request.aspect != .fourThree || !request.style.isIdentity || request.portrait != nil
        if !needsProcessing {
            let url = ImageEncoder.temporaryURL(ext: request.fileFormat == .heif ? "heic" : "jpg")
            try data.write(to: url)
            return url
        }
        guard var image = CIImage(data: data, options: [.applyOrientationProperty: true]) else { throw CaptureError.renderFailed }
        if let portrait = request.portrait, let photo {
            let exif = CGImagePropertyOrientation(rawValue: (photo.metadata[kCGImagePropertyOrientation as String] as? UInt32) ?? 1) ?? .up
            var relative: CIImage?
            if let depth = photo.depthData?.applyingExifOrientation(exif),
               let info = PortraitRenderer.relativeDisparity(from: depth) {
                relative = info.relative
            }
            var matte: CIImage?
            if let m = photo.portraitEffectsMatte?.applyingExifOrientation(exif) {
                matte = CIImage(cvPixelBuffer: m.mattingImage)
            }
            image = PortraitRenderer.render(image: image, relativeDisparity: relative,
                                            matte: matte ?? PortraitRenderer.personMatte(for: image, quality: .final),
                                            parameters: portrait, quality: .final)
        }
        image = StillProcessor.crop(image, to: request.aspect, landscape: request.orientation.isLandscape)
        image = StyleRenderer.apply(request.style, to: image)
        var meta = photo?.metadata ?? [:]
        meta[kCGImagePropertyOrientation as String] = 1
        if var tiff = meta[kCGImagePropertyTIFFDictionary as String] as? [String: Any] {
            tiff[kCGImagePropertyTIFFOrientation as String] = 1
            meta[kCGImagePropertyTIFFDictionary as String] = tiff
        }
        return try ImageEncoder.encode(image, format: request.fileFormat, metadata: meta).url
    }

    private func report(_ result: Result<String?, Error>) {
        DispatchQueue.main.async { self.observer?.stillCapture(self.request.id, didFinishWith: result) }
    }
}

import AVFoundation
import CoreImage
import CoreLocation
import UIKit

/// Everything needed to take and finish one still photo.
struct StillCaptureRequest {
    let id = UUID()
    var mode: CaptureMode = .photo
    var position: CameraPosition = .back
    var orientation: PhysicalOrientation = .portrait
    var aspect: CaptureAspect = .fourThree
    var style = StyleParameters()
    var flash = false
    var livePhoto = false
    var night: NightPlan? = nil
    var portrait: PortraitParameters? = nil
    var mirror = false
    var fileFormat: PhotoFileFormat = .heif
    var resolution: PhotoResolution = .standard
    var location: CLLocation? = nil
    var isBurst = false
    var pressTime: CMTime = .invalid
    var lensModel: String? = nil
    /// Multi-frame noise reduction is used unless shooting a burst.
    var allowMultiFrame = true

    struct NightPlan {
        var seconds: Double
        var tripod: Bool
    }
}

struct PortraitParameters: Equatable {
    var aperture: Float = 2.8
    var lighting: PortraitLighting = .natural
}

/// Callbacks a still capture reports to the UI (always on the main thread).
protocol StillCaptureObserver: AnyObject {
    func stillCaptureDidStart(_ id: UUID)
    func stillCaptureDidExpose(_ id: UUID)
    func stillCapture(_ id: UUID, thumbnail: UIImage)
    func stillCapture(_ id: UUID, nightProgress: Double)
    func stillCapture(_ id: UUID, didFinishWith result: Result<String?, Error>)
}

protocol StillCaptureEngine: AnyObject {
    var kind: StillEngineKind { get }
    func capture(_ request: StillCaptureRequest)
}

/// Geometry + look applied identically to previews, thumbnails and final photos.
enum StillProcessor {
    /// Turns a raw sensor-orientation image into the final upright, cropped, styled photo.
    static func finish(_ raw: CIImage,
                       request: StillCaptureRequest,
                       depth: AVDepthData? = nil,
                       uprightMatte: CIImage? = nil) -> CIImage {
        var image = orient(raw, orientation: request.orientation, position: request.position, mirror: request.mirror)
        if let portrait = request.portrait {
            var relative: CIImage?
            if let depth, let info = PortraitRenderer.relativeDisparity(from: depth) {
                relative = orient(info.relative, orientation: request.orientation, position: request.position, mirror: request.mirror)
            }
            let matte = uprightMatte ?? PortraitRenderer.personMatte(for: image, quality: .final)
            image = PortraitRenderer.render(image: image, relativeDisparity: relative, matte: matte, parameters: portrait, quality: .final)
        }
        image = crop(image, to: request.aspect, landscape: request.orientation.isLandscape)
        image = StyleRenderer.apply(request.style, to: image)
        return image.settingAlphaOne(in: image.extent)
    }

    static func orient(_ image: CIImage, orientation: PhysicalOrientation, position: CameraPosition, mirror: Bool) -> CIImage {
        var out = image.oriented(orientation.imageOrientation(for: position))
        if mirror {
            out = out.transformed(by: CGAffineTransform(scaleX: -1, y: 1))
        }
        return out.transformed(by: CGAffineTransform(translationX: -out.extent.minX, y: -out.extent.minY))
    }

    /// Center-crops an upright image to the requested aspect ratio.
    static func crop(_ image: CIImage, to aspect: CaptureAspect, landscape: Bool) -> CIImage {
        let e = image.extent
        let ratio = aspect.portraitRatio   // long / short
        var w = e.width, h = e.height
        let isPortraitImage = h >= w
        if isPortraitImage {
            if h / w > ratio { h = w * ratio } else { w = h / ratio }
        } else {
            if w / h > ratio { w = h * ratio } else { h = w / ratio }
        }
        let rect = CGRect(x: e.midX - w / 2, y: e.midY - h / 2, width: w, height: h).integral
        let cropped = image.cropped(to: rect)
        return cropped.transformed(by: CGAffineTransform(translationX: -rect.minX, y: -rect.minY))
    }

    /// Converts a matte or disparity pixel buffer to a CIImage scaled to `extent`.
    static func scaled(_ image: CIImage, to extent: CGRect) -> CIImage {
        let sx = extent.width / image.extent.width
        let sy = extent.height / image.extent.height
        return image.transformed(by: CGAffineTransform(scaleX: sx, y: sy))
            .transformed(by: CGAffineTransform(translationX: extent.minX - image.extent.minX * sx, y: extent.minY - image.extent.minY * sy))
    }
}

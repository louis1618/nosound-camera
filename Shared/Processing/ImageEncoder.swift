import AVFoundation
import CoreImage
import CoreLocation
import ImageIO
import UIKit
import UniformTypeIdentifiers

/// Renders processed CIImages to HEIF/JPEG files with full EXIF/TIFF/GPS metadata,
/// optional depth / portrait matte auxiliary images and the Live Photo asset identifier.
enum ImageEncoder {
    static let displayP3 = CGColorSpace(name: CGColorSpace.displayP3)!

    /// Shared high-quality context (16-bit float working format on the GPU).
    static let context = CIContext(options: [
        .workingFormat: CIFormat.RGBAh,
        .cacheIntermediates: false,
        .name: "SilentCamera.encode",
    ])

    struct Output {
        let url: URL
        let pixelWidth: Int
        let pixelHeight: Int
    }

    static func temporaryURL(ext: String) -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("capture-\(UUID().uuidString)")
            .appendingPathExtension(ext)
    }

    static func encode(_ image: CIImage,
                       format: PhotoFileFormat,
                       metadata: [String: Any],
                       depth: AVDepthData? = nil,
                       matte: AVPortraitEffectsMatte? = nil) throws -> Output {
        let extent = image.extent.integral
        guard let cg = context.createCGImage(image, from: extent, format: .RGBA8, colorSpace: displayP3) else {
            throw CaptureError.renderFailed
        }
        let type = format == .heif ? UTType.heic : UTType.jpeg
        let url = temporaryURL(ext: format == .heif ? "heic" : "jpg")
        guard let dest = CGImageDestinationCreateWithURL(url as CFURL, type.identifier as CFString, 1, nil) else {
            throw CaptureError.renderFailed
        }
        var props = metadata
        props[kCGImagePropertyOrientation as String] = 1
        props[kCGImageDestinationLossyCompressionQuality as String] = format == .heif ? 0.88 : 0.93
        props[kCGImagePropertyPixelWidth as String] = cg.width
        props[kCGImagePropertyPixelHeight as String] = cg.height
        if var exif = props[kCGImagePropertyExifDictionary as String] as? [String: Any] {
            exif[kCGImagePropertyExifPixelXDimension as String] = cg.width
            exif[kCGImagePropertyExifPixelYDimension as String] = cg.height
            props[kCGImagePropertyExifDictionary as String] = exif
        }
        CGImageDestinationAddImage(dest, cg, props as CFDictionary)

        if let depth {
            var type: NSString?
            if let dict = depth.dictionaryRepresentation(forAuxiliaryDataType: &type), let type {
                CGImageDestinationAddAuxiliaryDataInfo(dest, type as CFString, dict as CFDictionary)
            }
        }
        if let matte {
            var type: NSString?
            if let dict = matte.dictionaryRepresentation(forAuxiliaryDataType: &type), let type {
                CGImageDestinationAddAuxiliaryDataInfo(dest, type as CFString, dict as CFDictionary)
            }
        }
        guard CGImageDestinationFinalize(dest) else { throw CaptureError.renderFailed }
        return Output(url: url, pixelWidth: cg.width, pixelHeight: cg.height)
    }

    static func thumbnail(_ image: CIImage, maxPixel: CGFloat = 240) -> UIImage? {
        let scale = maxPixel / max(image.extent.width, image.extent.height)
        let small = image.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cg = context.createCGImage(small, from: small.extent.integral, format: .RGBA8, colorSpace: displayP3) else { return nil }
        return UIImage(cgImage: cg)
    }

    // MARK: Metadata

    static func metadata(exif source: [String: Any],
                         location: CLLocation?,
                         lensModel: String?,
                         livePhotoIdentifier: String?,
                         extraExif: [String: Any] = [:]) -> [String: Any] {
        var exif = source
        let now = Date()
        let dateFormatter = DateFormatter()
        dateFormatter.locale = Locale(identifier: "en_US_POSIX")
        dateFormatter.dateFormat = "yyyy:MM:dd HH:mm:ss"
        let stamp = dateFormatter.string(from: now)
        let offset: String = {
            let seconds = TimeZone.current.secondsFromGMT(for: now)
            return String(format: "%@%02d:%02d", seconds >= 0 ? "+" : "-", abs(seconds) / 3600, abs(seconds) % 3600 / 60)
        }()
        exif[kCGImagePropertyExifDateTimeOriginal as String] = stamp
        exif[kCGImagePropertyExifDateTimeDigitized as String] = stamp
        exif[kCGImagePropertyExifOffsetTime as String] = offset
        exif[kCGImagePropertyExifOffsetTimeOriginal as String] = offset
        exif[kCGImagePropertyExifOffsetTimeDigitized as String] = offset
        exif[kCGImagePropertyExifSubsecTimeOriginal as String] = String(format: "%03d", Int(now.timeIntervalSince1970 * 1000) % 1000)
        exif[kCGImagePropertyExifLensMake as String] = "Apple"
        if let lensModel { exif[kCGImagePropertyExifLensModel as String] = lensModel }
        for (k, v) in extraExif { exif[k] = v }

        var tiff: [String: Any] = [
            kCGImagePropertyTIFFMake as String: "Apple",
            kCGImagePropertyTIFFModel as String: DeviceModel.name,
            kCGImagePropertyTIFFSoftware as String: "Silent Camera",
            kCGImagePropertyTIFFDateTime as String: stamp,
        ]
        tiff[kCGImagePropertyTIFFOrientation as String] = 1

        var result: [String: Any] = [
            kCGImagePropertyExifDictionary as String: exif,
            kCGImagePropertyTIFFDictionary as String: tiff,
        ]
        if let location { result[kCGImagePropertyGPSDictionary as String] = gps(location) }
        if let livePhotoIdentifier {
            // Key "17" of the Apple maker note pairs the still with its Live Photo movie.
            result[kCGImagePropertyMakerAppleDictionary as String] = ["17": livePhotoIdentifier]
        }
        return result
    }

    static func gps(_ location: CLLocation) -> [String: Any] {
        let c = location.coordinate
        let utc = DateFormatter()
        utc.timeZone = TimeZone(identifier: "UTC")
        utc.locale = Locale(identifier: "en_US_POSIX")
        utc.dateFormat = "HH:mm:ss.SS"
        let date = DateFormatter()
        date.timeZone = TimeZone(identifier: "UTC")
        date.locale = Locale(identifier: "en_US_POSIX")
        date.dateFormat = "yyyy:MM:dd"
        var gps: [String: Any] = [
            kCGImagePropertyGPSLatitude as String: abs(c.latitude),
            kCGImagePropertyGPSLatitudeRef as String: c.latitude >= 0 ? "N" : "S",
            kCGImagePropertyGPSLongitude as String: abs(c.longitude),
            kCGImagePropertyGPSLongitudeRef as String: c.longitude >= 0 ? "E" : "W",
            kCGImagePropertyGPSAltitude as String: abs(location.altitude),
            kCGImagePropertyGPSAltitudeRef as String: location.altitude >= 0 ? 0 : 1,
            kCGImagePropertyGPSTimeStamp as String: utc.string(from: location.timestamp),
            kCGImagePropertyGPSDateStamp as String: date.string(from: location.timestamp),
            kCGImagePropertyGPSHPositioningError as String: location.horizontalAccuracy,
        ]
        if location.speed >= 0 {
            gps[kCGImagePropertyGPSSpeed as String] = location.speed * 3.6
            gps[kCGImagePropertyGPSSpeedRef as String] = "K"
        }
        if location.course >= 0 {
            gps[kCGImagePropertyGPSImgDirection as String] = location.course
            gps[kCGImagePropertyGPSImgDirectionRef as String] = "T"
        }
        return gps
    }
}

enum CaptureError: LocalizedError {
    case renderFailed
    case noFrame
    case writerFailed(String)
    case notAuthorized
    case busy

    var errorDescription: String? {
        switch self {
        case .renderFailed: return String(localized: "Couldn't process the photo.")
        case .noFrame: return String(localized: "The camera isn't ready yet.")
        case .writerFailed(let s): return s
        case .notAuthorized: return String(localized: "Allow access to Photos to save your captures.")
        case .busy: return String(localized: "Still saving the previous capture.")
        }
    }
}

enum DeviceModel {
    static let identifier: String = {
        var info = utsname()
        uname(&info)
        let mirror = Mirror(reflecting: info.machine)
        return mirror.children.reduce(into: "") { acc, el in
            if let v = el.value as? Int8, v != 0 { acc.append(Character(UnicodeScalar(UInt8(v)))) }
        }
    }()

    static var name: String { "iPhone (\(identifier))" }
}

import AVFoundation
import CoreGraphics
import Foundation
import SwiftUI

// MARK: - Capture modes

/// Capture modes in the same left-to-right order as the system Camera mode picker.
enum CaptureMode: String, CaseIterable, Identifiable, Codable, Hashable {
    case timelapse
    case slomo
    case cinematic
    case video
    case photo
    case portrait
    case pano

    var id: String { rawValue }

    var title: String {
        switch self {
        case .timelapse: return String(localized: "Time-lapse")
        case .slomo: return String(localized: "Slo-mo")
        case .cinematic: return String(localized: "Cinematic")
        case .video: return String(localized: "Video")
        case .photo: return String(localized: "Photo")
        case .portrait: return String(localized: "Portrait")
        case .pano: return String(localized: "Pano")
        }
    }

    /// Modes that record a movie file.
    var isMovie: Bool {
        switch self {
        case .timelapse, .slomo, .cinematic, .video: return true
        default: return false
        }
    }

    /// Modes that produce still photos.
    var isStill: Bool { self == .photo || self == .portrait }

    var shutterTint: Color {
        isMovie ? Color(red: 1.0, green: 0.23, blue: 0.19) : .white
    }
}

// MARK: - Simple settings enums

enum FlashMode: String, CaseIterable, Codable, Identifiable {
    case auto, on, off
    var id: String { rawValue }
    var symbol: String {
        switch self {
        case .auto: return "bolt.badge.automatic.fill"
        case .on: return "bolt.fill"
        case .off: return "bolt.slash.fill"
        }
    }
    var title: String {
        switch self {
        case .auto: return String(localized: "Auto")
        case .on: return String(localized: "On")
        case .off: return String(localized: "Off")
        }
    }
}

enum LivePhotoMode: String, CaseIterable, Codable, Identifiable {
    case auto, on, off
    var id: String { rawValue }
    var title: String {
        switch self {
        case .auto: return String(localized: "Auto")
        case .on: return String(localized: "On")
        case .off: return String(localized: "Off")
        }
    }
}

enum NightModeSetting: String, CaseIterable, Codable, Identifiable {
    case auto, off, max
    var id: String { rawValue }
    var title: String {
        switch self {
        case .auto: return String(localized: "Auto")
        case .off: return String(localized: "Off")
        case .max: return String(localized: "Max")
        }
    }
}

enum CaptureAspect: String, CaseIterable, Codable, Identifiable {
    case fourThree, sixteenNine, square
    var id: String { rawValue }
    var title: String {
        switch self {
        case .fourThree: return "4:3"
        case .sixteenNine: return "16:9"
        case .square: return String(localized: "Square")
        }
    }
    /// Height divided by width when the phone is held in portrait.
    var portraitRatio: CGFloat {
        switch self {
        case .fourThree: return 4.0 / 3.0
        case .sixteenNine: return 16.0 / 9.0
        case .square: return 1.0
        }
    }
    /// Width divided by height in sensor (landscape) orientation.
    var sensorRatio: CGFloat { portraitRatio }
}

enum TimerSetting: Int, CaseIterable, Codable, Identifiable {
    case off = 0, three = 3, five = 5, ten = 10
    var id: Int { rawValue }
    var title: String { self == .off ? String(localized: "Off") : "\(rawValue)s" }
}

enum CameraPosition: String, Codable {
    case back, front
    var flipped: CameraPosition { self == .back ? .front : .back }
    var avPosition: AVCaptureDevice.Position { self == .back ? .back : .front }
}

enum PhotoFileFormat: String, CaseIterable, Codable, Identifiable {
    case heif, jpeg
    var id: String { rawValue }
    var title: String { self == .heif ? "HEIF" : "JPEG" }
}

/// The still-image resolution the user picked in the top-bar format control.
enum PhotoResolution: String, CaseIterable, Codable, Identifiable {
    case standard  // 12 MP
    case high      // 24 MP (system engine only)
    case max       // 48 MP (system engine only)
    case proRAW    // ProRAW (system engine only)
    var id: String { rawValue }

    var badge: String {
        switch self {
        case .standard: return "12MP"
        case .high: return "24MP"
        case .max: return "HEIF MAX"
        case .proRAW: return "RAW MAX"
        }
    }
}

enum VideoResolution: String, CaseIterable, Codable, Identifiable {
    case hd720, hd1080, uhd4K
    var id: String { rawValue }
    var title: String {
        switch self {
        case .hd720: return "720p"
        case .hd1080: return "HD"
        case .uhd4K: return "4K"
        }
    }
    var width: Int32 {
        switch self {
        case .hd720: return 1280
        case .hd1080: return 1920
        case .uhd4K: return 3840
        }
    }
    var height: Int32 {
        switch self {
        case .hd720: return 720
        case .hd1080: return 1080
        case .uhd4K: return 2160
        }
    }
}

enum VideoCodecChoice: String, CaseIterable, Codable, Identifiable {
    case hevc, h264
    var id: String { rawValue }
    var codec: AVVideoCodecType { self == .hevc ? .hevc : .h264 }
    var title: String { self == .hevc ? String(localized: "High Efficiency") : String(localized: "Most Compatible") }
}

/// Which still-capture engine is active. The system engine is used only where
/// AVCapturePhotoOutput reports that its shutter sound can be suppressed.
enum StillEngineKind: String, Codable {
    case systemSuppressed
    case silentFrame

    var title: String {
        switch self {
        case .systemSuppressed: return String(localized: "System pipeline (sound suppressed)")
        case .silentFrame: return String(localized: "Silent frame engine")
        }
    }
}

enum StillEnginePreference: String, CaseIterable, Codable, Identifiable {
    case automatic, alwaysSilentFrame
    var id: String { rawValue }
    var title: String {
        switch self {
        case .automatic: return String(localized: "Automatic")
        case .alwaysSilentFrame: return String(localized: "Always Silent Frame Engine")
        }
    }
}

enum PortraitLighting: String, CaseIterable, Codable, Identifiable {
    case natural, studio, contour, stage, stageMono, highKeyMono
    var id: String { rawValue }
    var title: String {
        switch self {
        case .natural: return String(localized: "Natural Light")
        case .studio: return String(localized: "Studio Light")
        case .contour: return String(localized: "Contour Light")
        case .stage: return String(localized: "Stage Light")
        case .stageMono: return String(localized: "Stage Light Mono")
        case .highKeyMono: return String(localized: "High-Key Light Mono")
        }
    }
    var symbol: String {
        switch self {
        case .natural: return "cube"
        case .studio: return "cube.fill"
        case .contour: return "circle.lefthalf.filled"
        case .stage: return "person.fill"
        case .stageMono: return "person"
        case .highKeyMono: return "person.crop.square"
        }
    }
}

// MARK: - Device orientation used for capture rotation and UI counter-rotation

enum PhysicalOrientation: Equatable {
    case portrait, landscapeLeft, landscapeRight, portraitUpsideDown

    /// Rotation, in degrees clockwise, that keeps UI glyphs upright for the viewer.
    var uiRotationDegrees: Double {
        switch self {
        case .portrait: return 0
        case .landscapeLeft: return 90
        case .landscapeRight: return -90
        case .portraitUpsideDown: return 180
        }
    }

    var isLandscape: Bool { self == .landscapeLeft || self == .landscapeRight }

    /// Orientation that turns a raw (sensor-native, unmirrored) buffer upright.
    func imageOrientation(for position: CameraPosition) -> CGImagePropertyOrientation {
        switch (self, position) {
        case (.portrait, _): return .right
        case (.portraitUpsideDown, _): return .left
        case (.landscapeLeft, .back): return .up
        case (.landscapeRight, .back): return .down
        case (.landscapeLeft, .front): return .down
        case (.landscapeRight, .front): return .up
        }
    }

    /// Angle (degrees) a movie track must be rotated for horizon-level playback.
    func videoRotationAngle(for position: CameraPosition) -> CGFloat {
        switch (self, position) {
        case (.portrait, _): return 90
        case (.portraitUpsideDown, _): return 270
        case (.landscapeLeft, .back): return 0
        case (.landscapeRight, .back): return 180
        case (.landscapeLeft, .front): return 180
        case (.landscapeRight, .front): return 0
        }
    }
}

// MARK: - Lens / zoom stops

struct ZoomStop: Hashable, Identifiable {
    /// Zoom as shown to the user (0.5, 1, 2, 4, 8 ...).
    let displayFactor: CGFloat
    /// `videoZoomFactor` to apply to the active device.
    let deviceFactor: CGFloat
    /// True when the stop is a sensor crop of a high resolution sensor (still "optical quality").
    let isSensorCrop: Bool

    var id: CGFloat { displayFactor }

    var label: String { ZoomStop.format(displayFactor) }

    static func format(_ value: CGFloat, compact: Bool = true) -> String {
        if value < 1 {
            let s = String(format: "%.1f", value)
            return compact ? String(s.dropFirst()) : s   // ".5"
        }
        if abs(value - value.rounded()) < 0.05 { return "\(Int(value.rounded()))" }
        return String(format: "%.1f", value)
    }
}

// MARK: - Toasts

struct CameraToast: Identifiable, Equatable {
    let id = UUID()
    let text: String
    var symbol: String? = nil
    var isWarning: Bool = false
}

// MARK: - Capture results passed back to UI

struct CaptureThumbnail: Equatable {
    let id = UUID()
    let image: UIImage
    let isVideo: Bool
    static func == (lhs: CaptureThumbnail, rhs: CaptureThumbnail) -> Bool { lhs.id == rhs.id }
}

extension CMTime {
    var secondsValue: Double { CMTimeGetSeconds(self) }
}

extension Comparable {
    func clamped(_ lo: Self, _ hi: Self) -> Self { min(max(self, lo), hi) }
}

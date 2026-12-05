import Foundation
import Observation

/// User preferences. Mirrors Settings > Camera plus the in-viewfinder toggles that
/// the system Camera remembers when "Preserve Settings" is on.
@Observable
final class CameraSettings {
    @ObservationIgnored private let defaults: UserDefaults

    // Formats
    var photoFormat: PhotoFileFormat { didSet { save(photoFormat.rawValue, "photoFormat") } }
    var videoCodec: VideoCodecChoice { didSet { save(videoCodec.rawValue, "videoCodec") } }
    var preferredPhotoResolution: PhotoResolution { didSet { save(preferredPhotoResolution.rawValue, "photoResolution") } }
    var photoResolutionControl: Bool { didSet { save(photoResolutionControl, "photoResolutionControl") } }

    // Record video
    var videoResolution: VideoResolution { didSet { save(videoResolution.rawValue, "videoResolution") } }
    var videoFrameRate: Int { didSet { save(videoFrameRate, "videoFrameRate") } }
    var hdrVideo: Bool { didSet { save(hdrVideo, "hdrVideo") } }
    var actionMode: Bool { didSet { save(actionMode, "actionMode") } }
    var enhancedStabilization: Bool { didSet { save(enhancedStabilization, "enhancedStabilization") } }
    var lockCameraWhileRecording: Bool { didSet { save(lockCameraWhileRecording, "lockCamera") } }
    var stereoAudio: Bool { didSet { save(stereoAudio, "stereoAudio") } }
    var windNoiseReduction: Bool { didSet { save(windNoiseReduction, "windNoise") } }

    // Slo-mo / cinematic
    var slomoResolution: VideoResolution { didSet { save(slomoResolution.rawValue, "slomoResolution") } }
    var slomoFrameRate: Int { didSet { save(slomoFrameRate, "slomoFrameRate") } }
    var cinematicResolution: VideoResolution { didSet { save(cinematicResolution.rawValue, "cinematicResolution") } }

    // Composition
    var showGrid: Bool { didSet { save(showGrid, "grid") } }
    var showLevel: Bool { didSet { save(showLevel, "level") } }
    var mirrorFrontCamera: Bool { didSet { save(mirrorFrontCamera, "mirrorFront") } }
    var lensCorrection: Bool { didSet { save(lensCorrection, "lensCorrection") } }
    var macroControl: Bool { didSet { save(macroControl, "macroControl") } }

    // Capture behaviour
    var prioritizeFasterShooting: Bool { didSet { save(prioritizeFasterShooting, "fasterShooting") } }
    var volumeUpForBurst: Bool { didSet { save(volumeUpForBurst, "volumeBurst") } }
    var locationTags: Bool { didSet { save(locationTags, "location") } }
    var captureHaptics: Bool { didSet { save(captureHaptics, "captureHaptics") } }
    var stillEnginePreference: StillEnginePreference { didSet { save(stillEnginePreference.rawValue, "stillEngine") } }
    var lensSmudgeHints: Bool { didSet { save(lensSmudgeHints, "smudge") } }

    // Preserve settings
    var preserveMode: Bool { didSet { save(preserveMode, "preserveMode") } }
    var preserveCreativeControls: Bool { didSet { save(preserveCreativeControls, "preserveCreative") } }
    var preserveExposure: Bool { didSet { save(preserveExposure, "preserveExposure") } }
    var preserveLivePhoto: Bool { didSet { save(preserveLivePhoto, "preserveLive") } }

    // Remembered viewfinder state
    var lastMode: CaptureMode { didSet { save(lastMode.rawValue, "lastMode") } }
    var lastStyle: String { didSet { save(lastStyle, "lastStyle") } }
    var lastStyleTone: Double { didSet { save(lastStyleTone, "lastStyleTone") } }
    var lastStyleColor: Double { didSet { save(lastStyleColor, "lastStyleColor") } }
    var lastStyleIntensity: Double { didSet { save(lastStyleIntensity, "lastStyleIntensity") } }
    var lastExposureBias: Double { didSet { save(lastExposureBias, "lastExposureBias") } }
    var lastLiveMode: LivePhotoMode { didSet { save(lastLiveMode.rawValue, "lastLive") } }
    var lastFlash: FlashMode { didSet { save(lastFlash.rawValue, "lastFlash") } }
    var lastAspect: CaptureAspect { didSet { save(lastAspect.rawValue, "lastAspect") } }
    var lastPortraitLighting: PortraitLighting { didSet { save(lastPortraitLighting.rawValue, "lastLighting") } }
    var lastPortraitAperture: Double { didSet { save(lastPortraitAperture, "lastAperture") } }

    /// Controls the user pinned to the top bar (iOS 27 "Edit" in the controls panel).
    var pinnedControls: [String] { didSet { defaults.set(pinnedControls, forKey: "pinnedControls") } }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        func str<T: RawRepresentable>(_ key: String, _ fallback: T) -> T where T.RawValue == String {
            defaults.string(forKey: key).flatMap(T.init(rawValue:)) ?? fallback
        }
        func bool(_ key: String, _ fallback: Bool) -> Bool {
            defaults.object(forKey: key) == nil ? fallback : defaults.bool(forKey: key)
        }
        func int(_ key: String, _ fallback: Int) -> Int {
            defaults.object(forKey: key) == nil ? fallback : defaults.integer(forKey: key)
        }
        func dbl(_ key: String, _ fallback: Double) -> Double {
            defaults.object(forKey: key) == nil ? fallback : defaults.double(forKey: key)
        }

        photoFormat = str("photoFormat", PhotoFileFormat.heif)
        videoCodec = str("videoCodec", VideoCodecChoice.hevc)
        preferredPhotoResolution = str("photoResolution", PhotoResolution.standard)
        photoResolutionControl = bool("photoResolutionControl", true)

        videoResolution = str("videoResolution", VideoResolution.uhd4K)
        videoFrameRate = int("videoFrameRate", 30)
        hdrVideo = bool("hdrVideo", true)
        actionMode = bool("actionMode", false)
        enhancedStabilization = bool("enhancedStabilization", false)
        lockCameraWhileRecording = bool("lockCamera", false)
        stereoAudio = bool("stereoAudio", true)
        windNoiseReduction = bool("windNoise", true)

        slomoResolution = str("slomoResolution", VideoResolution.hd1080)
        slomoFrameRate = int("slomoFrameRate", 240)
        cinematicResolution = str("cinematicResolution", VideoResolution.hd1080)

        showGrid = bool("grid", false)
        showLevel = bool("level", true)
        mirrorFrontCamera = bool("mirrorFront", true)
        lensCorrection = bool("lensCorrection", true)
        macroControl = bool("macroControl", true)

        prioritizeFasterShooting = bool("fasterShooting", true)
        volumeUpForBurst = bool("volumeBurst", false)
        locationTags = bool("location", true)
        captureHaptics = bool("captureHaptics", true)
        stillEnginePreference = str("stillEngine", StillEnginePreference.automatic)
        lensSmudgeHints = bool("smudge", true)

        preserveMode = bool("preserveMode", false)
        preserveCreativeControls = bool("preserveCreative", true)
        preserveExposure = bool("preserveExposure", false)
        preserveLivePhoto = bool("preserveLive", true)

        lastMode = str("lastMode", CaptureMode.photo)
        lastStyle = defaults.string(forKey: "lastStyle") ?? PhotoStyle.standard.rawValue
        lastStyleTone = dbl("lastStyleTone", 0)
        lastStyleColor = dbl("lastStyleColor", 0)
        lastStyleIntensity = dbl("lastStyleIntensity", 1)
        lastExposureBias = dbl("lastExposureBias", 0)
        lastLiveMode = str("lastLive", LivePhotoMode.auto)
        lastFlash = str("lastFlash", FlashMode.off)
        lastAspect = str("lastAspect", CaptureAspect.fourThree)
        lastPortraitLighting = str("lastLighting", PortraitLighting.natural)
        lastPortraitAperture = dbl("lastAperture", 2.8)
        pinnedControls = (defaults.array(forKey: "pinnedControls") as? [String]) ?? ["format", "flash", "live"]
    }

    private func save(_ value: Any, _ key: String) {
        defaults.set(value, forKey: key)
    }
}

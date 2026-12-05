import AppIntents
import Foundation

/// Opens Silent Camera for capture — from the Lock Screen, Control Center, the Action
/// button or the Camera Control. When the device is locked, iOS runs the capture
/// extension instead of the app.
struct SilentCameraCaptureIntent: CameraCaptureIntent {
    typealias AppContext = SilentCameraLaunchContext

    static let title: LocalizedStringResource = "Silent Camera"
    static let description = IntentDescription("Take photos and videos without a shutter sound.")
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult {
        .result()
    }
}

/// State shared between the app and the Lock Screen capture extension.
struct SilentCameraLaunchContext: Codable, Sendable {
    var mode: String = "photo"
}

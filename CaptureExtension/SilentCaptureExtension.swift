import Foundation
import LockedCameraCapture
import SwiftUI

/// Lock Screen camera: the full silent camera UI, running in the locked capture
/// extension. Captures are written into the session's content directory and imported
/// into the photo library by the app the next time it runs.
@main
struct SilentCaptureExtension: LockedCameraCaptureExtension {
    var body: some LockedCameraCaptureExtensionScene {
        LockedCameraCaptureUIScene { session in
            LockedCaptureRootView(session: session)
        }
    }
}

struct LockedCaptureRootView: View {
    let session: LockedCameraCaptureSession

    init(session: LockedCameraCaptureSession) {
        self.session = session
        MediaLibrary.contentDirectory = session.sessionContentURL
    }

    var body: some View {
        CameraScreen()
            .environment(\.captureContext, CaptureContext(isLocked: true, openApp: {
                Task {
                    let activity = NSUserActivity(activityType: NSUserActivityTypeLockedCameraCapture)
                    try? await session.openApplication(for: activity)
                }
            }))
    }
}

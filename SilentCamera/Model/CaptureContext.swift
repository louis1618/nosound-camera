import SwiftUI
import UIKit

/// Where the camera UI is running: the app, or the Lock Screen capture extension.
struct CaptureContext {
    var isLocked = false
    /// Asks the user to unlock and continue in the app (locked extension only).
    var openApp: (() -> Void)? = nil
}

extension EnvironmentValues {
    @Entry var captureContext = CaptureContext()
}

/// UIApplication isn't available to app extensions; these no-op there.
enum SystemActions {
    static func open(_ url: URL) {
        #if !LOCKED_CAPTURE
        UIApplication.shared.open(url)
        #endif
    }

    static func setIdleTimerDisabled(_ disabled: Bool) {
        #if !LOCKED_CAPTURE
        UIApplication.shared.isIdleTimerDisabled = disabled
        #endif
    }
}

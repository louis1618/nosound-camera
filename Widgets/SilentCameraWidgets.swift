import AppIntents
import SwiftUI
import WidgetKit

@main
struct SilentCameraWidgets: WidgetBundle {
    var body: some Widget {
        SilentCameraControl()
    }
}

/// Control Center / Lock Screen / Action button control that opens Silent Camera
/// (the locked capture extension when the phone is locked).
struct SilentCameraControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "io.github.louis1618.nosoundcamera.capture") {
            ControlWidgetButton(action: SilentCameraCaptureIntent()) {
                Label("Silent Camera", systemImage: "camera.fill")
            }
        }
        .displayName("Silent Camera")
        .description("Open Silent Camera to take photos and videos without a shutter sound.")
    }
}

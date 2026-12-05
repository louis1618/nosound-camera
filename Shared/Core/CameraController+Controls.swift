import AVFoundation

/// Camera Control (the hardware button on iPhone 16 and later) integration, mirroring
/// the system Camera's Exposure / Depth / Zoom / Cameras / Styles / Tone overlays.
extension CameraController: AVCaptureSessionControlsDelegate {

    func rebuildCaptureControls(device: AVCaptureDevice, config: SessionConfiguration) {
        guard session.supportsControls else { return }
        if session.controlsDelegate == nil {
            session.setControlsDelegate(self, queue: sessionQueue)
        }
        for control in session.controls { session.removeControl(control) }

        var controls: [AVCaptureControl] = []

        if device.minExposureTargetBias < device.maxExposureTargetBias {
            controls.append(AVCaptureSystemExposureBiasSlider(device: device))
        }

        if config.mode == .portrait {
            let stops: [Float] = [1.4, 1.8, 2.0, 2.8, 4.0, 5.6, 8.0, 11, 16]
            let depth = AVCaptureSlider(String(localized: "Depth"), symbolName: "f.cursive", values: stops)
            depth.value = 2.8
            depth.setActionQueue(sessionQueue) { [weak self] value in
                self?.emitControl(.controlPortraitAperture(value))
            }
            controls.append(depth)
        }

        controls.append(AVCaptureSystemZoomSlider(device: device))

        let stops = DeviceCatalog.zoomStops(for: device, mode: config.mode)
        if stops.count > 1 {
            let picker = AVCaptureIndexPicker(String(localized: "Cameras"), symbolName: "camera.aperture",
                                              localizedIndexTitles: stops.map { $0.label + "×" })
            picker.setActionQueue(sessionQueue) { [weak self] index in
                guard let self, index < stops.count else { return }
                self.lock(device) { $0.ramp(toVideoZoomFactor: stops[index].deviceFactor, withRate: 12) }
                self.emitControl(.controlPickedLens(index))
            }
            controls.append(picker)
        }

        if config.mode.isStill {
            let styles = AVCaptureIndexPicker(String(localized: "Styles"), symbolName: "camera.filters",
                                              localizedIndexTitles: PhotoStyle.allCases.map(\.title))
            styles.setActionQueue(sessionQueue) { [weak self] index in
                self?.emitControl(.controlPickedStyle(index))
            }
            controls.append(styles)

            let tone = AVCaptureSlider(String(localized: "Tone"), symbolName: "circle.lefthalf.filled", in: -1...1)
            tone.value = 0
            tone.setActionQueue(sessionQueue) { [weak self] value in
                self?.emitControl(.controlTone(value))
            }
            controls.append(tone)
        }

        for control in controls where session.canAddControl(control) {
            session.addControl(control)
        }
    }

    private func emitControl(_ event: CameraEvent) {
        DispatchQueue.main.async { [weak self] in self?.onEvent?(event) }
    }

    func sessionControlsDidBecomeActive(_ session: AVCaptureSession) {}

    func sessionControlsWillEnterFullscreenAppearance(_ session: AVCaptureSession) {
        emitControl(.controlsFullscreen(true))
    }

    func sessionControlsWillExitFullscreenAppearance(_ session: AVCaptureSession) {
        emitControl(.controlsFullscreen(false))
    }

    func sessionControlsDidBecomeInactive(_ session: AVCaptureSession) {
        emitControl(.controlsFullscreen(false))
    }
}

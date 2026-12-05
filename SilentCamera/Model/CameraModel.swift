import AVFoundation
import AVKit
import Observation
import Photos
import SwiftUI

/// Orchestrates the camera session, capture engines, sensors and all viewfinder state.
/// Everything here runs on the main thread.
@Observable
final class CameraModel {
    enum Phase: Equatable { case starting, ready, denied }
    enum QuickTakeState: Equatable { case idle, holding, locked }

    struct FocusIndicator: Equatable {
        let id = UUID()
        var point: CGPoint          // normalized preview coordinates (0...1, top-left origin)
        var locked: Bool
        var isFace = false
    }

    struct ManualControls: Equatable {
        var iso: Float? = nil
        var shutter: Double? = nil
        var temperature: Float? = nil
        var lensPosition: Float? = nil
        var isActive: Bool { iso != nil || shutter != nil || temperature != nil || lensPosition != nil }
    }

    // MARK: Dependencies

    @ObservationIgnored let settings: CameraSettings
    @ObservationIgnored let controller: CameraController
    @ObservationIgnored let motion = MotionMonitor()
    @ObservationIgnored let location = LocationProvider()
    @ObservationIgnored private let live: LivePhotoRecorder
    @ObservationIgnored private let silentEngine: SilentFrameEngine
    @ObservationIgnored private let systemEngine: SystemPhotoEngine
    @ObservationIgnored private let recorder: MovieRecorder
    @ObservationIgnored private let panorama: PanoramaEngine
    @ObservationIgnored let systemEngineAvailable: Bool

    // MARK: Session state

    var phase: Phase = .starting
    var mode: CaptureMode = .photo
    var position: CameraPosition = .back
    var info = CameraInfo()
    /// True while the session reconfigures (the preview blurs like the system Camera).
    var isSwitching = true
    var interrupted = false

    // MARK: Viewfinder controls

    var zoom: CGFloat = 1
    var flash: FlashMode = .off
    var livePhoto: LivePhotoMode = .auto
    var nightSetting: NightModeSetting = .auto
    var aspect: CaptureAspect = .fourThree
    var timer: TimerSetting = .off
    var exposureBias: Float = 0
    var style = StyleParameters()
    var portraitLighting: PortraitLighting = .natural
    var portraitAperture: Float = 2.8
    var cinematicAperture: Float = 4
    var macroEnabled = true
    var manual = ManualControls()
    var photoResolution: PhotoResolution = .standard
    var panoDirection: PanoramaEngine.Direction = .forward

    // MARK: Live feedback

    var orientation: PhysicalOrientation = .portrait
    var motionSample = MotionSample()
    var lowLightLevel: Double = 0           // 0 = bright, 1 = very dark
    var nightSecondsAvailable = 0           // > 0 when Night mode is available
    var nightSecondsSelected: Int? = nil    // user-dialled exposure (nil = auto)
    var flashWouldFire = false
    var macroActive = false
    var smudged = false
    var faces: [CGRect] = []
    var cinematicSubjects: [CinematicSubject] = []
    var focusIndicator: FocusIndicator?
    var toast: CameraToast?
    var controlsFullscreen = false

    // MARK: Capture state

    var countdown: Int?
    var isRecording = false
    var isRecordingPaused = false
    var recordingSeconds: Double = 0
    var quickTake: QuickTakeState = .idle
    var burstCount = 0
    var blinkTick = 0
    var screenFlash = false
    var nightProgress: Double?
    var pendingCaptures = 0
    var panoRunning = false
    var panoProgress: PanoramaEngine.Progress?
    var thumbnail: UIImage?
    var thumbnailIsVideo = false
    var lastAssetID: String?

    // MARK: Private

    @ObservationIgnored private var configToken = 0
    @ObservationIgnored private var lightTimer: Timer?
    @ObservationIgnored private var recordingTimer: Timer?
    @ObservationIgnored private var burstTimer: Timer?
    @ObservationIgnored private var countdownTask: Task<Void, Never>?
    @ObservationIgnored private var focusFadeTask: Task<Void, Never>?
    @ObservationIgnored private var toastTask: Task<Void, Never>?
    @ObservationIgnored private var hardwareHold: Task<Void, Never>?
    @ObservationIgnored private var hardwareHoldFired = false
    @ObservationIgnored private var pinchBase: CGFloat = 1
    @ObservationIgnored private var lowLightState = false
    @ObservationIgnored private var started = false

    init(settings: CameraSettings = CameraSettings()) {
        self.settings = settings
        let controller = CameraController()
        self.controller = controller
        let live = LivePhotoRecorder(hub: controller.hub)
        self.live = live
        self.silentEngine = SilentFrameEngine(controller: controller, live: live)
        self.systemEngine = SystemPhotoEngine(controller: controller)
        self.recorder = MovieRecorder(hub: controller.hub,
                                      videoSettings: { [weak controller] codec in controller?.recommendedVideoSettings(codec: codec) },
                                      audioSettings: { [weak controller] in controller?.recommendedAudioSettings() })
        self.panorama = PanoramaEngine(hub: controller.hub)
        self.systemEngineAvailable = SystemPhotoEngine.isAvailable

        restoreState()
        silentEngine.observer = self
        systemEngine.observer = self
        silentEngine.screenFlash = { [weak self] on in
            DispatchQueue.main.async { self?.screenFlash = on }
        }
        controller.onEvent = { [weak self] event in self?.handle(event) }
        motion.onUpdate = { [weak self] sample in
            DispatchQueue.main.async { self?.apply(sample) }
        }
        applyLaunchArguments()
    }

    private func restoreState() {
        if settings.preserveMode { mode = settings.lastMode }
        if settings.preserveCreativeControls {
            style = StyleParameters(style: PhotoStyle(rawValue: settings.lastStyle) ?? .standard,
                                    tone: settings.lastStyleTone, color: settings.lastStyleColor,
                                    intensity: settings.lastStyleIntensity)
            aspect = settings.lastAspect
            flash = settings.lastFlash
            portraitLighting = settings.lastPortraitLighting
            portraitAperture = Float(settings.lastPortraitAperture)
        }
        if settings.preserveExposure { exposureBias = Float(settings.lastExposureBias) }
        livePhoto = settings.preserveLivePhoto ? settings.lastLiveMode : .auto
        photoResolution = settings.preferredPhotoResolution
    }

    /// `-mode video`, `-ui styles` … used by the simulator screenshot script.
    private func applyLaunchArguments() {
        let args = ProcessInfo.processInfo.arguments
        if let i = args.firstIndex(of: "-mode"), i + 1 < args.count, let m = CaptureMode(rawValue: args[i + 1]) {
            mode = m
        }
        if args.contains("-recording") {
            isRecording = true
            recordingSeconds = 12
        }
    }

    // MARK: Derived

    var stillEngineKind: StillEngineKind {
        settings.stillEnginePreference == .automatic && systemEngineAvailable ? .systemSuppressed : .silentFrame
    }

    var nightActive: Bool {
        guard mode == .photo || mode == .portrait, nightSecondsAvailable > 0, flash != .on else { return false }
        return nightSetting != .off
    }

    var liveActive: Bool {
        guard mode == .photo, !nightActive else { return false }
        switch livePhoto {
        case .on: return true
        case .off: return false
        case .auto: return !(flash == .on || flashWouldFire)
        }
    }

    var effectiveNightSeconds: Int {
        if let s = nightSecondsSelected { return s }
        if nightSetting == .max { return motion.isSteady ? 10 : 3 }
        return nightSecondsAvailable
    }

    /// Yellow label shown at the top of the Portrait viewfinder.
    var portraitHint: String? {
        guard mode == .portrait, !isSwitching else { return nil }
        return portraitLighting.title.uppercased()
    }

    var isBusyCapturing: Bool { nightProgress != nil || countdown != nil }

    var showsZoomStops: Bool { mode != .pano && !info.zoomStops.isEmpty }

    var flashAvailable: Bool { info.hasFlash && (mode.isStill || mode.isMovie) && mode != .timelapse && mode != .slomo }

    // MARK: Lifecycle

    func start() {
        guard !started else {
            controller.start()
            return
        }
        started = true
        #if targetEnvironment(simulator)
        begin()
        #else
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            begin()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { granted in
                DispatchQueue.main.async {
                    if granted { self.begin() } else { self.phase = .denied }
                }
            }
        default:
            phase = .denied
        }
        #endif
    }

    private func begin() {
        phase = .ready
        motion.start()
        if settings.locationTags { location.start() }
        Haptics.prepare()
        reconfigure()
        requestMicrophoneIfNeeded()
        MediaLibrary.requestAccess { [weak self] granted in
            guard granted else { return }
            self?.loadLatestThumbnail()
            LockedCaptureImporter.importPending { count in
                if count > 0 { self?.loadLatestThumbnail(force: true) }
            }
        }
        lightTimer = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: true) { [weak self] _ in self?.updateLightLevel() }
    }

    func sceneDidEnterBackground() {
        if isRecording { stopRecording() }
        if panoRunning { finishPanorama() }
        cancelCountdown()
        stopBurst()
        controller.stop()
        live.stop()
    }

    func sceneDidBecomeActive() {
        guard phase == .ready else { return }
        controller.start()
        updateLiveRecorder()
        LockedCaptureImporter.importPending { [weak self] count in
            if count > 0 { self?.loadLatestThumbnail(force: true) }
        }
    }

    private func requestMicrophoneIfNeeded() {
        if AVCaptureDevice.authorizationStatus(for: .audio) == .notDetermined {
            AVCaptureDevice.requestAccess(for: .audio) { granted in
                if granted { DispatchQueue.main.async { self.reconfigure(blur: false) } }
            }
        }
    }

    // MARK: Configuration

    private func sessionConfiguration() -> SessionConfiguration {
        var c = SessionConfiguration()
        c.mode = mode
        c.position = position
        c.stillEngine = stillEngineKind
        c.photoResolution = photoResolution
        c.wantsAudio = (mode.isMovie && mode != .timelapse) || (mode == .photo && liveActive)
        switch mode {
        case .slomo:
            c.videoResolution = settings.slomoResolution
            c.frameRate = settings.slomoFrameRate
        case .cinematic:
            c.videoResolution = settings.cinematicResolution
            c.frameRate = 30
        default:
            c.videoResolution = settings.videoResolution
            c.frameRate = settings.videoFrameRate
        }
        c.hdrVideo = settings.hdrVideo && mode != .slomo && mode != .timelapse
        if mode == .video && settings.actionMode {
            c.stabilization = .action
        } else if mode == .video && settings.enhancedStabilization {
            c.stabilization = .enhanced
        } else {
            c.stabilization = .standard
        }
        c.lensCorrection = settings.lensCorrection
        c.autoMacro = settings.macroControl ? macroEnabled : true
        c.stereoAudio = settings.stereoAudio
        c.windNoiseReduction = settings.windNoiseReduction
        c.livePhotoSystem = stillEngineKind == .systemSuppressed && livePhoto != .off
        c.lensSmudgeDetection = settings.lensSmudgeHints
        return c
    }

    func reconfigure(blur: Bool = true) {
        configToken += 1
        let token = configToken
        if blur { withAnimation(.easeOut(duration: 0.18)) { isSwitching = true } }
        live.stop()
        controller.configure(sessionConfiguration()) { [weak self] info in
            guard let self, token == self.configToken else { return }
            let positionOrModeChanged = info.mode != self.info.mode || info.position != self.info.position || self.info.zoomStops.count <= 1
            self.info = info
            if positionOrModeChanged { self.zoom = info.defaultDisplayZoom }
            if self.exposureBias != 0 { self.controller.setExposureBias(self.exposureBias) }
            self.updateLiveRecorder()
            // Unblur on the first frame, or after a short timeout.
            Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(900))
                if token == self.configToken, self.isSwitching {
                    withAnimation(.smooth(duration: 0.3)) { self.isSwitching = false }
                }
            }
        }
    }

    private func updateLiveRecorder() {
        let wants = stillEngineKind == .silentFrame && mode == .photo && liveActive && !isRecording
        if wants && !live.running { live.start() }
        if !wants && live.running { live.stop() }
    }

    // MARK: Events

    private func handle(_ event: CameraEvent) {
        switch event {
        case .configured(let i):
            info = i
        case .zoomChanged(let z):
            if abs(z - zoom) > 0.005 { zoom = z }
        case .macroActive(let active):
            withAnimation(.snappy) { macroActive = active }
        case .faces(let rects):
            faces = rects
        case .cinematicSubjects(let subjects):
            cinematicSubjects = subjects
        case .smudged(let s):
            if s && !smudged && settings.lensSmudgeHints {
                showToast(String(localized: "Clean the camera lens for sharper photos"), symbol: "hand.raised.fingers.spread")
            }
            smudged = s
        case .interrupted(let i):
            interrupted = i
            if i && isRecording { stopRecording() }
        case .runtimeError(let message):
            showToast(message, symbol: "exclamationmark.triangle.fill", warning: true)
        case .subjectAreaChanged:
            if let f = focusIndicator, !f.locked {
                controller.focus(at: CGPoint(x: 0.5, y: 0.5), action: .reset)
                withAnimation(.easeOut(duration: 0.25)) { focusIndicator = nil }
            }
        case .exposureBiasChanged(let bias):
            if abs(bias - exposureBias) > 0.01 { exposureBias = bias }
        case .controlsFullscreen(let full):
            withAnimation(.smooth(duration: 0.3)) { controlsFullscreen = full }
        case .controlPickedLens(let index):
            if index < info.zoomStops.count { zoom = info.zoomStops[index].displayFactor }
        case .controlPickedStyle(let index):
            let all = PhotoStyle.allCases
            if index < all.count { setStyle(all[index]) }
        case .controlTone(let t):
            style.tone = Double(t)
            persistStyle()
        case .controlPortraitAperture(let f):
            portraitAperture = f
        case .firstFrame:
            if isSwitching { withAnimation(.smooth(duration: 0.3)) { isSwitching = false } }
        }
    }

    private func apply(_ sample: MotionSample) {
        if sample.orientation != orientation {
            withAnimation(.spring(response: 0.45, dampingFraction: 0.82)) { orientation = sample.orientation }
        }
        motionSample = sample
    }

    private func updateLightLevel() {
        let brightness = controller.hub.lastBrightness
        // APEX brightness: ~-1 dim room, ~-3 very dark. Hysteresis avoids flicker.
        let dark = lowLightState ? brightness < 0.2 : brightness < -0.8
        lowLightState = dark
        lowLightLevel = ((0.2 - brightness) / 4).clamped(0, 1)
        let seconds: Int = {
            guard dark else { return 0 }
            if motion.isSteady { return brightness < -3 ? 10 : brightness < -2 ? 5 : 3 }
            return brightness < -3 ? 3 : brightness < -1.8 ? 2 : 1
        }()
        if seconds != nightSecondsAvailable {
            withAnimation(.snappy) { nightSecondsAvailable = seconds }
        }
        let fire = flash == .auto && brightness < -1.2 && !nightActive
        if fire != flashWouldFire { flashWouldFire = fire }
    }

    // MARK: Mode, lens, zoom

    func select(mode newMode: CaptureMode) {
        guard newMode != mode, !isRecording, !panoRunning, countdown == nil else { return }
        Haptics.tick()
        withAnimation(.smooth(duration: 0.32)) { mode = newMode }
        settings.lastMode = newMode
        focusIndicator = nil
        nightSecondsSelected = nil
        if newMode.isMovie { requestMicrophoneIfNeeded() }
        reconfigure()
    }

    func flipCamera() {
        guard !isRecording || mode == .video, !panoRunning, mode != .pano else { return }
        Haptics.tap()
        position = position.flipped
        focusIndicator = nil
        reconfigure()
    }

    func setZoom(_ value: CGFloat, animated: Bool, rate: Float = 6) {
        let z = value.clamped(info.minDisplayZoom, info.maxDisplayZoom)
        let crossedStop = info.zoomStops.contains { stop in
            (zoom < stop.displayFactor) != (z < stop.displayFactor)
        }
        if crossedStop { Haptics.tick() }
        zoom = z
        controller.setZoom(display: z, animated: animated, rate: rate)
    }

    func select(stop: ZoomStop) {
        Haptics.tick()
        withAnimation(.snappy(duration: 0.25)) { zoom = stop.displayFactor }
        controller.setZoom(display: stop.displayFactor, animated: true, rate: 12)
    }

    func pinchBegan() { pinchBase = zoom }

    func pinchChanged(_ scale: CGFloat) {
        setZoom(pinchBase * scale, animated: false)
    }

    // MARK: Focus & exposure

    /// - Parameters:
    ///   - devicePoint: capture-device coordinates.
    ///   - viewPoint: normalized preview coordinates (top-left origin).
    func focus(devicePoint: CGPoint, viewPoint: CGPoint) {
        guard !panoRunning else { return }
        controller.focus(at: devicePoint, action: .tap)
        if mode == .cinematic { Haptics.tap() }
        if !settings.preserveExposure && exposureBias != 0 { setExposureBias(0) }
        withAnimation(.snappy(duration: 0.2)) { focusIndicator = FocusIndicator(point: viewPoint, locked: false) }
        scheduleFocusFade()
    }

    func lockFocus(devicePoint: CGPoint, viewPoint: CGPoint) {
        controller.focus(at: devicePoint, action: .lock)
        Haptics.tap()
        withAnimation(.snappy(duration: 0.2)) { focusIndicator = FocusIndicator(point: viewPoint, locked: true) }
        focusFadeTask?.cancel()
    }

    func unlockFocus() {
        controller.focus(at: CGPoint(x: 0.5, y: 0.5), action: .reset)
        withAnimation(.easeOut(duration: 0.2)) { focusIndicator = nil }
    }

    func setExposureBias(_ bias: Float) {
        let b = bias.clamped(info.exposureBiasRange.lowerBound, info.exposureBiasRange.upperBound)
        exposureBias = b
        controller.setExposureBias(b)
        if settings.preserveExposure { settings.lastExposureBias = Double(b) }
        scheduleFocusFade()
    }

    private func scheduleFocusFade() {
        focusFadeTask?.cancel()
        guard focusIndicator?.locked == false else { return }
        focusFadeTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(2.2))
            guard !Task.isCancelled else { return }
            withAnimation(.easeOut(duration: 0.4)) { self.focusIndicator = nil }
        }
    }

    func cinematicFocus(on subject: CinematicSubject) {
        controller.cinematicFocus(subjectID: subject.id, strong: subject.isFocused)
        Haptics.tap()
    }

    func setCinematicAperture(_ f: Float) {
        cinematicAperture = f
        controller.setCinematicAperture(f)
    }

    // MARK: Creative controls

    func setStyle(_ s: PhotoStyle) {
        style.style = s
        persistStyle()
    }

    func persistStyle() {
        guard settings.preserveCreativeControls else { return }
        settings.lastStyle = style.style.rawValue
        settings.lastStyleTone = style.tone
        settings.lastStyleColor = style.color
        settings.lastStyleIntensity = style.intensity
    }

    func cycleFlash() {
        let order: [FlashMode] = [.auto, .on, .off]
        let next = order[((order.firstIndex(of: flash) ?? 0) + 1) % order.count]
        setFlash(next)
    }

    func setFlash(_ f: FlashMode) {
        Haptics.tick()
        flash = f
        if f == .on { nightSecondsSelected = nil }
        if settings.preserveCreativeControls { settings.lastFlash = f }
        if mode.isMovie { controller.setTorch(f == .on) }
        updateLiveRecorder()
    }

    func setLive(_ l: LivePhotoMode) {
        Haptics.tick()
        livePhoto = l
        if settings.preserveLivePhoto { settings.lastLiveMode = l }
        showToast(l == .off ? String(localized: "Live Off") : l == .on ? String(localized: "Live") : String(localized: "Live Auto"))
        reconfigure(blur: false)
    }

    func setAspect(_ a: CaptureAspect) {
        Haptics.tick()
        withAnimation(.smooth(duration: 0.35)) { aspect = a }
        if settings.preserveCreativeControls { settings.lastAspect = a }
    }

    func setTimer(_ t: TimerSetting) {
        Haptics.tick()
        timer = t
    }

    func setNight(_ n: NightModeSetting) {
        Haptics.tick()
        nightSetting = n
        nightSecondsSelected = nil
    }

    func setPortraitLighting(_ l: PortraitLighting) {
        Haptics.tick()
        portraitLighting = l
        if settings.preserveCreativeControls { settings.lastPortraitLighting = l }
    }

    func setPortraitAperture(_ f: Float) {
        portraitAperture = f
        if settings.preserveCreativeControls { settings.lastPortraitAperture = Double(f) }
    }

    func setMacro(_ enabled: Bool) {
        macroEnabled = enabled
        reconfigure(blur: false)
    }

    func setPhotoResolution(_ r: PhotoResolution) {
        Haptics.tick()
        photoResolution = r
        reconfigure(blur: false)
    }

    func cycleVideoResolution() {
        let options = info.videoResolutions.isEmpty ? [VideoResolution.hd1080] : info.videoResolutions
        guard let i = options.firstIndex(of: settings.videoResolution) else { settings.videoResolution = options[0]; reconfigure(); return }
        settings.videoResolution = options[(i + 1) % options.count]
        Haptics.tick()
        reconfigure(blur: false)
    }

    func cycleFrameRate() {
        let options = info.frameRates.isEmpty ? [30] : info.frameRates
        let i = options.firstIndex(of: settings.videoFrameRate) ?? 0
        settings.videoFrameRate = options[(i + 1) % options.count]
        Haptics.tick()
        reconfigure(blur: false)
    }

    func toggleActionMode() {
        settings.actionMode.toggle()
        Haptics.tick()
        showToast(settings.actionMode ? String(localized: "Action Mode On") : String(localized: "Action Mode Off"),
                  symbol: "figure.run")
        reconfigure(blur: false)
    }

    func toggleHDRVideo() {
        settings.hdrVideo.toggle()
        Haptics.tick()
        reconfigure(blur: false)
    }

    func cycleSlomoRate() {
        let options = info.slomoOptions
        guard !options.isEmpty else { return }
        let current = options.firstIndex { $0.resolution == settings.slomoResolution && $0.fps == settings.slomoFrameRate } ?? -1
        let next = options[(current + 1) % options.count]
        settings.slomoResolution = next.resolution
        settings.slomoFrameRate = next.fps
        Haptics.tick()
        reconfigure(blur: false)
    }

    // MARK: Manual (pro) controls

    func setManualISO(_ iso: Float?) {
        manual.iso = iso
        controller.setManualExposure(iso: manual.iso, duration: manual.shutter)
    }

    func setManualShutter(_ seconds: Double?) {
        manual.shutter = seconds
        controller.setManualExposure(iso: manual.iso, duration: manual.shutter)
    }

    func setManualTemperature(_ kelvin: Float?) {
        manual.temperature = kelvin
        controller.setWhiteBalance(temperature: kelvin)
    }

    func setManualFocus(_ lens: Float?) {
        manual.lensPosition = lens
        controller.setLensPosition(lens)
    }

    func resetManual() {
        manual = ManualControls()
        controller.resetManualControls()
    }

    // MARK: Shutter

    func shutterTapped() {
        guard phase == .ready, !isSwitching || mode.isMovie else { return }
        if countdown != nil { cancelCountdown(); return }
        switch mode {
        case .photo, .portrait:
            if quickTake == .locked { stopRecording(); return }
            withTimer { self.takePhoto() }
        case .video, .slomo, .timelapse, .cinematic:
            if isRecording { stopRecording() } else { withTimer { self.startRecording() } }
        case .pano:
            if panoRunning { finishPanorama() } else { startPanorama() }
        }
    }

    private func withTimer(_ action: @escaping () -> Void) {
        guard timer != .off else { action(); return }
        countdownTask?.cancel()
        countdownTask = Task { @MainActor in
            for remaining in stride(from: timer.rawValue, to: 0, by: -1) {
                withAnimation(.snappy) { self.countdown = remaining }
                Haptics.soft(0.5)
                try? await Task.sleep(for: .seconds(1))
                if Task.isCancelled { return }
            }
            self.countdown = nil
            action()
        }
    }

    func cancelCountdown() {
        countdownTask?.cancel()
        countdownTask = nil
        withAnimation(.snappy) { countdown = nil }
    }

    /// Captures a still. During recording (or QuickTake) the silent engine grabs a frame
    /// from the movie stream.
    func takePhoto(burst: Bool = false) {
        let recordingStill = isRecording
        let useSystem = stillEngineKind == .systemSuppressed && mode.isStill && !recordingStill
        if !useSystem && silentEngine.isBusy {
            if !burst { showToast(CaptureError.busy.localizedDescription) }
            return
        }
        var r = StillCaptureRequest()
        r.mode = recordingStill ? .photo : mode
        r.position = position
        r.orientation = orientation
        r.aspect = recordingStill ? .sixteenNine : aspect
        r.style = style
        r.flash = !recordingStill && flashAvailable && !nightActive && (flash == .on || flashWouldFire)
        r.livePhoto = !burst && !recordingStill && liveActive
        if !recordingStill && !burst && nightActive && effectiveNightSeconds > 0 {
            r.night = .init(seconds: Double(effectiveNightSeconds), tripod: motion.isSteady)
        }
        r.portrait = mode == .portrait && !recordingStill ? PortraitParameters(aperture: portraitAperture, lighting: portraitLighting) : nil
        r.mirror = position == .front && settings.mirrorFrontCamera
        r.fileFormat = settings.photoFormat
        r.resolution = photoResolution
        r.location = settings.locationTags ? location.location : nil
        r.isBurst = burst
        r.pressTime = controller.captureClockNow
        r.lensModel = lensDescription
        r.allowMultiFrame = !burst && !(settings.prioritizeFasterShooting && pendingCaptures > 1)

        pendingCaptures += 1
        if useSystem { systemEngine.capture(r) } else { silentEngine.capture(r) }
        if !burst || burstCount % 3 == 0 { Haptics.shutter() }
    }

    private var lensDescription: String {
        let pos = position == .front ? "front" : "back"
        return "\(DeviceModel.name) \(pos) camera \(ZoomStop.format(zoom, compact: false))x"
    }

    // MARK: Burst

    func startBurst() {
        guard mode == .photo, !isRecording, burstTimer == nil else { return }
        burstCount = 0
        burstTimer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in
            guard let self else { return }
            self.burstCount += 1
            self.takePhoto(burst: true)
        }
        burstTimer?.fire()
    }

    func stopBurst() {
        burstTimer?.invalidate()
        burstTimer = nil
        if burstCount > 0 {
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(0.8))
                withAnimation { self.burstCount = 0 }
            }
        }
    }

    // MARK: Recording

    func startRecording(quick: Bool = false) {
        guard !isRecording else { return }
        var c = MovieRecorder.Configuration()
        switch mode {
        case .slomo: c.kind = .slomo
        case .timelapse: c.kind = .timelapse
        case .cinematic: c.kind = .cinematic
        default: c.kind = quick ? .quickTake : .video
        }
        let hdr = settings.hdrVideo && (mode == .video || mode == .cinematic)
        c.codec = hdr ? .hevc : settings.videoCodec.codec
        c.orientation = orientation
        c.position = position
        c.mirror = position == .front && settings.mirrorFrontCamera
        c.includeAudio = mode != .timelapse
        c.location = settings.locationTags ? location.location : nil
        switch mode {
        case .slomo: c.frameRate = settings.slomoFrameRate
        case .timelapse, .cinematic: c.frameRate = 30
        case .photo, .portrait: c.frameRate = 30
        default: c.frameRate = settings.videoFrameRate
        }
        if quick {
            c.outputSize = CGSize(width: 1920, height: 1080)
            controller.setAudioCapture(true)
        }
        if live.running { live.stop() }
        controller.setRecordingActive(true, lockLens: settings.lockCameraWhileRecording)
        if flash == .on && flashAvailable { controller.setTorch(true) }
        recorder.start(c)
        Haptics.soft(0.8)
        withAnimation(.smooth(duration: 0.3)) {
            isRecording = true
            isRecordingPaused = false
            recordingSeconds = 0
        }
        recordingTimer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in
            guard let self else { return }
            self.recordingSeconds = self.recorder.duration
        }
        SystemActions.setIdleTimerDisabled(true)
    }

    func togglePause() {
        guard isRecording, mode == .video || mode == .cinematic else { return }
        Haptics.tap()
        if isRecordingPaused { recorder.resume() } else { recorder.pause() }
        withAnimation(.snappy) { isRecordingPaused.toggle() }
    }

    func stopRecording() {
        guard isRecording else { return }
        recordingTimer?.invalidate()
        recordingTimer = nil
        let wasQuick = quickTake != .idle
        withAnimation(.smooth(duration: 0.3)) {
            isRecording = false
            isRecordingPaused = false
            quickTake = .idle
        }
        Haptics.soft(0.8)
        controller.setRecordingActive(false, lockLens: false)
        if flash == .on { controller.setTorch(false) }
        SystemActions.setIdleTimerDisabled(false)
        let location = settings.locationTags ? self.location.location : nil
        pendingCaptures += 1
        recorder.stop { [weak self] result in
            guard let self else { return }
            if wasQuick && !self.liveActive { self.controller.setAudioCapture(false) }
            self.updateLiveRecorder()
            switch result {
            case .success(let url):
                Task { @MainActor in
                    if let thumb = await VideoThumbnail.make(url) {
                        withAnimation(.spring(response: 0.35, dampingFraction: 0.8)) {
                            self.thumbnail = thumb
                            self.thumbnailIsVideo = true
                        }
                    }
                    MediaLibrary.save(.init(video: url, location: location)) { result in
                        self.pendingCaptures = max(0, self.pendingCaptures - 1)
                        if case .success(let id) = result { self.lastAssetID = id }
                        if case .failure(let e) = result { self.showToast(e.localizedDescription, warning: true) }
                    }
                }
            case .failure(let error):
                self.pendingCaptures = max(0, self.pendingCaptures - 1)
                self.showToast(error.localizedDescription, warning: true)
            }
        }
    }

    // MARK: QuickTake (hold the shutter in Photo mode)

    func beginQuickTake() {
        guard mode == .photo, !isRecording, countdown == nil else { return }
        Haptics.tap()
        quickTake = .holding
        startRecording(quick: true)
    }

    func endQuickTake() {
        guard quickTake == .holding else { return }
        stopRecording()
    }

    func lockQuickTake() {
        guard quickTake == .holding else { return }
        Haptics.tap()
        withAnimation(.snappy) { quickTake = .locked }
    }

    // MARK: Panorama

    func startPanorama() {
        Haptics.tap()
        controller.setExposureAndWhiteBalanceLocked(true)
        panorama.onProgress = { [weak self] p in self?.panoProgress = p }
        panorama.onAutoFinish = { [weak self] in self?.finishPanorama() }
        panorama.start(orientation: orientation, direction: panoDirection, style: style,
                       location: settings.locationTags ? location.location : nil)
        withAnimation(.smooth) {
            panoRunning = true
            panoProgress = PanoramaEngine.Progress(fraction: 0, drift: 0, tooFast: false, preview: nil)
        }
    }

    func finishPanorama() {
        guard panoRunning else { return }
        Haptics.soft(0.8)
        let preview = panoProgress?.preview
        withAnimation(.smooth) {
            panoRunning = false
        }
        controller.setExposureAndWhiteBalanceLocked(false)
        pendingCaptures += 1
        panorama.finish { [weak self] result in
            guard let self else { return }
            self.pendingCaptures = max(0, self.pendingCaptures - 1)
            withAnimation(.smooth) { self.panoProgress = nil }
            switch result {
            case .success(let id):
                self.lastAssetID = id
                if let preview { self.setThumbnail(preview, video: false) }
            case .failure(let e):
                self.showToast(e.localizedDescription, warning: true)
            }
        }
    }

    func togglePanoDirection() {
        guard !panoRunning else { return }
        Haptics.tick()
        withAnimation(.snappy) { panoDirection = panoDirection == .forward ? .backward : .forward }
    }

    // MARK: Hardware buttons, Camera Control, AirPods

    func handleCaptureEvent(_ event: AVCaptureEvent, secondary: Bool) {
        switch event.phase {
        case .began:
            hardwareHoldFired = false
            hardwareHold?.cancel()
            hardwareHold = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(450))
                guard !Task.isCancelled else { return }
                self.hardwareHoldFired = true
                if self.mode == .photo {
                    if secondary && self.settings.volumeUpForBurst { self.startBurst() } else { self.beginQuickTake() }
                }
            }
        case .ended:
            hardwareHold?.cancel()
            if hardwareHoldFired {
                if burstTimer != nil { stopBurst() } else { endQuickTake() }
            } else {
                shutterTapped()
            }
            hardwareHoldFired = false
        case .cancelled:
            hardwareHold?.cancel()
            if hardwareHoldFired {
                stopBurst()
                endQuickTake()
            }
            hardwareHoldFired = false
        @unknown default:
            break
        }
    }

    // MARK: Library

    func loadLatestThumbnail(force: Bool = false) {
        guard MediaLibrary.contentDirectory == nil else { return }
        let assets = MediaLibrary.recentAssets(limit: 1)
        guard let asset = assets.firstObject else { return }
        let options = PHImageRequestOptions()
        options.deliveryMode = .opportunistic
        options.isNetworkAccessAllowed = true
        PHImageManager.default().requestImage(for: asset, targetSize: CGSize(width: 180, height: 180),
                                              contentMode: .aspectFill, options: options) { [weak self] image, _ in
            guard let self, let image, force || self.thumbnail == nil || self.lastAssetID == nil else { return }
            self.thumbnail = image
            self.thumbnailIsVideo = asset.mediaType == .video
        }
    }

    fileprivate func setThumbnail(_ image: UIImage, video: Bool) {
        withAnimation(.spring(response: 0.35, dampingFraction: 0.8)) {
            thumbnail = image
            thumbnailIsVideo = video
        }
    }

    // MARK: Toasts

    func showToast(_ text: String, symbol: String? = nil, warning: Bool = false) {
        toastTask?.cancel()
        withAnimation(.smooth(duration: 0.25)) { toast = CameraToast(text: text, symbol: symbol, isWarning: warning) }
        toastTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(2))
            guard !Task.isCancelled else { return }
            withAnimation(.smooth(duration: 0.3)) { self.toast = nil }
        }
    }
}

// MARK: - Still capture callbacks

extension CameraModel: StillCaptureObserver {
    func stillCaptureDidStart(_ id: UUID) {}

    func stillCaptureDidExpose(_ id: UUID) {
        // The viewfinder "blink" that marks the moment of capture.
        blinkTick += 1
    }

    func stillCapture(_ id: UUID, thumbnail: UIImage) {
        setThumbnail(thumbnail, video: false)
    }

    func stillCapture(_ id: UUID, nightProgress: Double) {
        self.nightProgress = nightProgress >= 1 ? nil : nightProgress
    }

    func stillCapture(_ id: UUID, didFinishWith result: Result<String?, Error>) {
        pendingCaptures = max(0, pendingCaptures - 1)
        nightProgress = nil
        switch result {
        case .success(let assetID):
            lastAssetID = assetID
        case .failure(let error):
            showToast(error.localizedDescription, symbol: "exclamationmark.triangle.fill", warning: true)
        }
    }
}

enum VideoThumbnail {
    static func make(_ url: URL) async -> UIImage? {
        let generator = AVAssetImageGenerator(asset: AVURLAsset(url: url))
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: 240, height: 240)
        guard let result = try? await generator.image(at: .zero) else { return nil }
        return UIImage(cgImage: result.image)
    }
}

import AVFoundation
import CoreImage
import UIKit

/// Everything the session needs to know to configure itself for a mode.
struct SessionConfiguration: Equatable {
    var mode: CaptureMode = .photo
    var position: CameraPosition = .back
    var stillEngine: StillEngineKind = .silentFrame
    var photoResolution: PhotoResolution = .standard
    var wantsAudio = false
    var videoResolution: VideoResolution = .uhd4K
    var frameRate = 30
    var hdrVideo = true
    var stabilization: Stabilization = .standard
    var lensCorrection = true
    var autoMacro = true
    var stereoAudio = true
    var windNoiseReduction = true
    var livePhotoSystem = false
    var lensSmudgeDetection = true

    enum Stabilization: Equatable { case off, standard, enhanced, action }
}

/// Facts about the configured camera that the UI needs.
struct CameraInfo: Equatable {
    var mode: CaptureMode = .photo
    var position: CameraPosition = .back
    var zoomStops: [ZoomStop] = [ZoomStop(displayFactor: 1, deviceFactor: 1, isSensorCrop: false)]
    var displayMultiplier: CGFloat = 1
    var minDisplayZoom: CGFloat = 1
    var maxDisplayZoom: CGFloat = 10
    var defaultDisplayZoom: CGFloat = 1
    var hasTorch = false
    var hasFlash = false
    var stillEngine: StillEngineKind = .silentFrame
    var supportsDepth = false
    var supportsMacroControl = false
    var photoResolutions: [PhotoResolution] = [.standard]
    var videoResolutions: [VideoResolution] = [.hd1080]
    var frameRates: [Int] = [30]
    var supportsHDRVideo = false
    var supportsActionMode = false
    var supportsEnhancedStabilization = false
    var slomoOptions: [SlomoOption] = []
    var cinematicApertureRange: ClosedRange<Float>? = nil
    var exposureBiasRange: ClosedRange<Float> = -2...2
    var isoRange: ClosedRange<Float> = 50...3200
    var exposureDurationRange: ClosedRange<Double> = (1.0 / 8000)...(1.0 / 3)
    var supportsManualFocus = false
    var frameWidth: Int32 = 0
    var frameHeight: Int32 = 0
    var isSimulated = false

    struct SlomoOption: Hashable { let resolution: VideoResolution; let fps: Int }
}

enum CameraEvent {
    case configured(CameraInfo)
    case zoomChanged(display: CGFloat)
    case macroActive(Bool)
    case faces([CGRect])
    case cinematicSubjects([CinematicSubject])
    case smudged(Bool)
    case interrupted(Bool)
    case runtimeError(String)
    case subjectAreaChanged
    case exposureBiasChanged(Float)
    case controlsFullscreen(Bool)
    case controlPickedLens(Int)
    case controlPickedStyle(Int)
    case controlTone(Float)
    case controlPortraitAperture(Float)
    case firstFrame
}

struct CinematicSubject: Equatable, Identifiable {
    let id: Int
    let bounds: CGRect   // metadata-output normalized coordinates
    let isFocused: Bool
    let isStrong: Bool
}

final class CameraController: NSObject {
    let session = AVCaptureSession()
    let hub = FrameHub()

    let sessionQueue = DispatchQueue(label: "camera.session", qos: .userInitiated)
    let videoQueue = DispatchQueue(label: "camera.video", qos: .userInteractive)
    private let audioQueue = DispatchQueue(label: "camera.audio", qos: .userInitiated)
    private let metadataQueue = DispatchQueue(label: "camera.metadata", qos: .utility)

    let videoDataOutput = AVCaptureVideoDataOutput()
    let audioDataOutput = AVCaptureAudioDataOutput()
    let photoOutput = AVCapturePhotoOutput()
    let depthOutput = AVCaptureDepthDataOutput()
    let metadataOutput = AVCaptureMetadataOutput()
    private var synchronizer: AVCaptureDataOutputSynchronizer?

    private(set) var videoInput: AVCaptureDeviceInput?
    private(set) var audioInput: AVCaptureDeviceInput?
    private(set) var configuration = SessionConfiguration()
    private(set) var info = CameraInfo()
    private var observations: [NSKeyValueObservation] = []
    private var notificationTokens: [NSObjectProtocol] = []
    private var simulated: SimulatedCamera?
    private var sentFirstFrame = false
    private var aeAfLocked = false

    /// Main-thread event callback.
    var onEvent: ((CameraEvent) -> Void)?

    var device: AVCaptureDevice? { videoInput?.device }
    var isSimulated: Bool { simulated != nil }

    override init() {
        super.init()
        session.automaticallyConfiguresCaptureDeviceForWideColor = false
        observeSessionNotifications()
    }

    deinit {
        notificationTokens.forEach(NotificationCenter.default.removeObserver)
    }

    private func emit(_ event: CameraEvent) {
        if case .runtimeError(let message) = event { NSLog("SilentCamera runtime error: %@", message) }
        DispatchQueue.main.async { [weak self] in self?.onEvent?(event) }
    }

    // MARK: - Lifecycle

    func start() {
        sessionQueue.async { [self] in
            if let simulated { simulated.start(); return }
            // Nothing to run before the first configuration has added a camera input
            // (and never on hardware without cameras, where the session only reports errors).
            if !session.isRunning, !session.inputs.isEmpty { session.startRunning() }
        }
    }

    func stop() {
        sessionQueue.async { [self] in
            simulated?.stop()
            if session.isRunning { session.stopRunning() }
        }
    }

    // MARK: - Configuration

    func configure(_ config: SessionConfiguration, completion: ((CameraInfo) -> Void)? = nil) {
        sessionQueue.async { [self] in
            let info = applyConfiguration(config)
            DispatchQueue.main.async {
                completion?(info)
                self.onEvent?(.configured(info))
            }
        }
    }

    private func applyConfiguration(_ config: SessionConfiguration) -> CameraInfo {
        let previous = configuration
        configuration = config
        sentFirstFrame = false

        guard let newDevice = DeviceCatalog.device(for: config.mode, position: config.position) else {
            return startSimulation(config)
        }

        session.beginConfiguration()
        defer {
            session.commitConfiguration()
            if !session.isRunning { session.startRunning() }
        }

        // Inputs
        if videoInput?.device != newDevice {
            if let input = videoInput { session.removeInput(input) }
            observations.removeAll()
            if let input = try? AVCaptureDeviceInput(device: newDevice), session.canAddInput(input) {
                session.addInput(input)
                videoInput = input
            } else {
                videoInput = nil
            }
            hub.reset()
        }
        guard let device = videoInput?.device else { return info }

        let usesPhotoOutput = config.stillEngine == .systemSuppressed && config.mode.isStill
        session.sessionPreset = usesPhotoOutput ? .photo : .inputPriority

        configureOutputs(config, device: device, usesPhotoOutput: usesPhotoOutput)
        configureAudio(config)

        if !usesPhotoOutput {
            if let format = chooseFormat(for: config, device: device) {
                lock(device) { $0.activeFormat = format }
            }
        }
        configureDevice(device, config: config)
        configureVideoConnection(config)
        if config.mode == .portrait { configureDepth(device) } else { teardownDepth() }
        if usesPhotoOutput { configurePhotoOutput(config, device: device) }
        configureCinematic(config)
        configureMetadata(config)
        installObservers(device)
        rebuildCaptureControls(device: device, config: config)

        info = makeInfo(device: device, config: config)
        if previous.position != config.position || previous.mode != config.mode {
            setZoom(display: info.defaultDisplayZoom, animated: false)
        }
        return info
    }

    private func configureOutputs(_ config: SessionConfiguration, device: AVCaptureDevice, usesPhotoOutput: Bool) {
        if !session.outputs.contains(videoDataOutput), session.canAddOutput(videoDataOutput) {
            videoDataOutput.alwaysDiscardsLateVideoFrames = true
            videoDataOutput.setSampleBufferDelegate(self, queue: videoQueue)
            session.addOutput(videoDataOutput)
        }
        videoDataOutput.isDeferredStartEnabled = false

        if usesPhotoOutput {
            if !session.outputs.contains(photoOutput), session.canAddOutput(photoOutput) {
                session.addOutput(photoOutput)
            }
        } else if session.outputs.contains(photoOutput) {
            session.removeOutput(photoOutput)
        }

        if !session.outputs.contains(metadataOutput), session.canAddOutput(metadataOutput) {
            session.addOutput(metadataOutput)
            metadataOutput.setMetadataObjectsDelegate(self, queue: metadataQueue)
        }
    }

    private func configureAudio(_ config: SessionConfiguration) {
        if config.wantsAudio {
            if audioInput == nil, AVCaptureDevice.authorizationStatus(for: .audio) == .authorized,
               let mic = AVCaptureDevice.default(for: .audio),
               let input = try? AVCaptureDeviceInput(device: mic), session.canAddInput(input) {
                session.addInput(input)
                audioInput = input
            }
            if let input = audioInput {
                if config.stereoAudio, input.isMultichannelAudioModeSupported(.stereo) {
                    input.multichannelAudioMode = .stereo
                } else {
                    input.multichannelAudioMode = .none
                }
                if input.isWindNoiseRemovalSupported, input.multichannelAudioMode != .none {
                    input.isWindNoiseRemovalEnabled = config.windNoiseReduction
                }
            }
            if !session.outputs.contains(audioDataOutput), session.canAddOutput(audioDataOutput) {
                audioDataOutput.setSampleBufferDelegate(self, queue: audioQueue)
                session.addOutput(audioDataOutput)
            }
            // Keep haptics working while the microphone is live.
            try? AVAudioSession.sharedInstance().setAllowHapticsAndSystemSoundsDuringRecording(true)
        } else {
            if let input = audioInput { session.removeInput(input); audioInput = nil }
            if session.outputs.contains(audioDataOutput) { session.removeOutput(audioDataOutput) }
        }
    }

    private func chooseFormat(for config: SessionConfiguration, device: AVCaptureDevice) -> AVCaptureDevice.Format? {
        typealias R = DeviceCatalog.FormatRequest
        var r = R()
        switch config.mode {
        case .photo:
            r = R(fourThreeMax: true, minFrameRate: 30, pixelFormat: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange, colorSpace: .P3_D65)
        case .portrait:
            r = R(fourThreeMax: true, minFrameRate: 30, pixelFormat: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
                  colorSpace: .P3_D65, needsDepth: !device.formats.allSatisfy { $0.supportedDepthDataFormats.isEmpty })
        case .pano:
            r = R(fourThreeMax: true, minFrameRate: 30, pixelFormat: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange, colorSpace: .P3_D65)
        case .video, .timelapse:
            let res = config.mode == .timelapse ? (config.videoResolution == .uhd4K ? VideoResolution.uhd4K : .hd1080) : config.videoResolution
            let fps = config.mode == .timelapse ? 30 : config.frameRate
            r = R(width: res.width, height: res.height, minFrameRate: Double(fps),
                  pixelFormat: config.hdrVideo ? kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange : kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                  colorSpace: config.hdrVideo ? .HLG_BT2020 : .P3_D65)
            if config.stabilization == .action { r.stabilization = .cinematicExtendedEnhanced }
            if config.stabilization == .enhanced { r.stabilization = .cinematicExtended }
        case .slomo:
            r = R(width: config.videoResolution.width, height: config.videoResolution.height,
                  minFrameRate: Double(config.frameRate), pixelFormat: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange)
        case .cinematic:
            r = R(width: config.videoResolution.width, height: config.videoResolution.height, minFrameRate: 30,
                  pixelFormat: config.hdrVideo ? kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange : kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                  colorSpace: config.hdrVideo ? .HLG_BT2020 : nil, needsCinematic: true)
        }
        if let f = DeviceCatalog.bestFormat(for: device, r) { return f }
        // Relax: drop stabilization / colour space / exact size requirements progressively.
        r.stabilization = nil
        if let f = DeviceCatalog.bestFormat(for: device, r) { return f }
        r.colorSpace = nil
        r.width = nil; r.height = nil
        r.fourThreeMax = config.mode.isStill || config.mode == .pano
        return DeviceCatalog.bestFormat(for: device, r)
    }

    private func configureDevice(_ device: AVCaptureDevice, config: SessionConfiguration) {
        lock(device) { d in
            // Colour space
            let wanted: AVCaptureColorSpace = (config.mode.isMovie && config.hdrVideo) ? .HLG_BT2020 : .P3_D65
            if d.activeFormat.supportedColorSpaces.contains(wanted) {
                d.activeColorSpace = wanted
            } else if d.activeFormat.supportedColorSpaces.contains(.sRGB) {
                d.activeColorSpace = .sRGB
            }

            // Frame rate
            if config.mode.isMovie {
                let fps = config.mode == .timelapse ? 30 : config.frameRate
                if DeviceCatalog.supportsFrameRate(d.activeFormat, Double(fps)) {
                    let dur = CMTime(value: 1, timescale: CMTimeScale(fps))
                    d.activeVideoMinFrameDuration = dur
                    d.activeVideoMaxFrameDuration = dur
                }
            } else {
                d.activeVideoMinFrameDuration = CMTime(value: 1, timescale: 30)
                // Let the preview slow to 15 fps in the dark for cleaner frames, as the system camera does.
                let minRate = d.activeFormat.videoSupportedFrameRateRanges.map(\.minFrameRate).min() ?? 30
                d.activeVideoMaxFrameDuration = CMTime(value: 1, timescale: CMTimeScale(max(15, minRate)))
            }

            if d.isFocusModeSupported(.continuousAutoFocus) { d.focusMode = .continuousAutoFocus }
            if d.isExposureModeSupported(.continuousAutoExposure) { d.exposureMode = .continuousAutoExposure }
            if d.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) { d.whiteBalanceMode = .continuousAutoWhiteBalance }
            d.isSubjectAreaChangeMonitoringEnabled = true
            if d.isSmoothAutoFocusSupported { d.isSmoothAutoFocusEnabled = config.mode.isMovie }
            if d.isLowLightBoostSupported { d.automaticallyEnablesLowLightBoostWhenAvailable = true }
            if d.isGeometricDistortionCorrectionSupported { d.isGeometricDistortionCorrectionEnabled = config.lensCorrection }
            d.automaticallyAdjustsVideoHDREnabled = true

            if d.isVirtualDevice, d.activePrimaryConstituentDeviceSwitchingBehavior != .unsupported {
                if config.autoMacro || config.mode.isMovie {
                    d.setPrimaryConstituentDeviceSwitchingBehavior(.auto, restrictedSwitchingBehaviorConditions: [])
                } else {
                    d.setPrimaryConstituentDeviceSwitchingBehavior(.restricted, restrictedSwitchingBehaviorConditions: [.videoZoomChanged])
                }
            }

            if d.activeFormat.isCameraLensSmudgeDetectionSupported {
                d.setCameraLensSmudgeDetectionEnabled(config.lensSmudgeDetection, detectionInterval: CMTime(seconds: 60, preferredTimescale: 600))
            }
            d.setExposureTargetBias(0, completionHandler: nil)
        }
        aeAfLocked = false
    }

    private func configureVideoConnection(_ config: SessionConfiguration) {
        let pixelFormat: OSType = {
            guard let d = device else { return kCVPixelFormatType_420YpCbCr8BiPlanarFullRange }
            let native = DeviceCatalog.subtype(d.activeFormat)
            if videoDataOutput.availableVideoPixelFormatTypes.contains(native) { return native }
            return kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
        }()
        videoDataOutput.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: pixelFormat]
        // The silent still engine needs full-resolution frames; the system engine only needs preview-sized ones.
        videoDataOutput.automaticallyConfiguresOutputBufferDimensions = false
        videoDataOutput.deliversPreviewSizedOutputBuffers = config.stillEngine == .systemSuppressed && config.mode.isStill
        guard let connection = videoDataOutput.connection(with: .video) else { return }
        if connection.isVideoRotationAngleSupported(0) { connection.videoRotationAngle = 0 }
        if connection.isVideoMirroringSupported {
            connection.automaticallyAdjustsVideoMirroring = false
            connection.isVideoMirrored = false
        }
        if connection.isVideoStabilizationSupported {
            let mode: AVCaptureVideoStabilizationMode
            switch (config.mode, config.stabilization) {
            case (.photo, _), (.portrait, _), (.pano, _): mode = .off
            case (_, .off): mode = .off
            case (_, .action): mode = .cinematicExtendedEnhanced
            case (_, .enhanced): mode = .cinematicExtended
            case (.cinematic, _): mode = .cinematicExtendedEnhanced
            default: mode = .cinematic
            }
            if let d = device, d.activeFormat.isVideoStabilizationModeSupported(mode) {
                connection.preferredVideoStabilizationMode = mode
            } else {
                connection.preferredVideoStabilizationMode = .auto
            }
        }
    }

    private func configureDepth(_ device: AVCaptureDevice) {
        guard let depthFormat = DeviceCatalog.depthFormat(for: device.activeFormat) else { teardownDepth(); return }
        if !session.outputs.contains(depthOutput), session.canAddOutput(depthOutput) {
            session.addOutput(depthOutput)
        }
        guard session.outputs.contains(depthOutput) else { return }
        depthOutput.isFilteringEnabled = true
        depthOutput.alwaysDiscardsLateDepthData = true
        lock(device) { $0.activeDepthDataFormat = depthFormat }
        if let c = depthOutput.connection(with: .depthData) { c.isEnabled = true }
        synchronizer = AVCaptureDataOutputSynchronizer(dataOutputs: [videoDataOutput, depthOutput])
        synchronizer?.setDelegate(self, queue: videoQueue)
    }

    private func teardownDepth() {
        synchronizer = nil
        if session.outputs.contains(depthOutput) { session.removeOutput(depthOutput) }
        videoDataOutput.setSampleBufferDelegate(self, queue: videoQueue)
    }

    private func configurePhotoOutput(_ config: SessionConfiguration, device: AVCaptureDevice) {
        photoOutput.maxPhotoQualityPrioritization = .quality
        let dims = device.activeFormat.supportedMaxPhotoDimensions
        let wantWidth: Int32 = {
            switch config.photoResolution {
            case .standard: return 4032
            case .high: return 5712
            case .max, .proRAW: return 8064
            }
        }()
        if let best = dims.filter({ $0.width <= wantWidth }).max(by: { $0.width < $1.width }) ?? dims.min(by: { $0.width < $1.width }) {
            photoOutput.maxPhotoDimensions = best
        }
        if photoOutput.isLivePhotoCaptureSupported {
            photoOutput.isLivePhotoCaptureEnabled = config.livePhotoSystem && config.mode == .photo
        }
        if photoOutput.isDepthDataDeliverySupported {
            photoOutput.isDepthDataDeliveryEnabled = config.mode == .portrait
        }
        if photoOutput.isPortraitEffectsMatteDeliverySupported {
            photoOutput.isPortraitEffectsMatteDeliveryEnabled = config.mode == .portrait
        }
        if photoOutput.isAppleProRAWSupported {
            photoOutput.isAppleProRAWEnabled = config.photoResolution == .proRAW
        }
        if photoOutput.isResponsiveCaptureSupported { photoOutput.isResponsiveCaptureEnabled = true }
        if photoOutput.isZeroShutterLagSupported { photoOutput.isZeroShutterLagEnabled = true }
        if photoOutput.isFastCapturePrioritizationSupported { photoOutput.isFastCapturePrioritizationEnabled = true }
        if let c = photoOutput.connection(with: .video) {
            if c.isVideoMirroringSupported {
                c.automaticallyAdjustsVideoMirroring = false
                c.isVideoMirrored = false
            }
        }
    }

    private func configureCinematic(_ config: SessionConfiguration) {
        guard let input = videoInput else { return }
        let enable = config.mode == .cinematic && input.isCinematicVideoCaptureSupported
        if input.isCinematicVideoCaptureEnabled != enable, input.isCinematicVideoCaptureSupported || !enable {
            input.isCinematicVideoCaptureEnabled = enable
        }
    }

    private func configureMetadata(_ config: SessionConfiguration) {
        guard session.outputs.contains(metadataOutput) else { return }
        if videoInput?.isCinematicVideoCaptureEnabled == true {
            metadataOutput.metadataObjectTypes = metadataOutput.requiredMetadataObjectTypesForCinematicVideoCapture
        } else if metadataOutput.availableMetadataObjectTypes.contains(.face) {
            metadataOutput.metadataObjectTypes = [.face]
        } else {
            metadataOutput.metadataObjectTypes = []
        }
    }

    private func makeInfo(device: AVCaptureDevice, config: SessionConfiguration) -> CameraInfo {
        var i = CameraInfo()
        i.mode = config.mode
        i.position = config.position
        i.stillEngine = config.stillEngine
        let stops = DeviceCatalog.zoomStops(for: device, mode: config.mode)
        i.zoomStops = stops
        i.displayMultiplier = DeviceCatalog.displayMultiplier(for: device)
        i.minDisplayZoom = max(device.minAvailableVideoZoomFactor * i.displayMultiplier, stops.first?.displayFactor ?? 1)
        i.maxDisplayZoom = DeviceCatalog.maxDisplayZoom(for: device, stops: stops, mode: config.mode)
        i.defaultDisplayZoom = stops.first(where: { abs($0.displayFactor - 1) < 0.01 })?.displayFactor ?? stops.first?.displayFactor ?? 1
        i.hasTorch = device.hasTorch
        i.hasFlash = device.hasFlash || device.hasTorch || config.position == .front
        i.supportsDepth = !device.activeFormat.supportedDepthDataFormats.isEmpty
        i.supportsMacroControl = device.isVirtualDevice && device.constituentDevices.contains { $0.deviceType == .builtInUltraWideCamera } && config.position == .back
        var resolutions: [PhotoResolution] = [.standard]
        if config.stillEngine == .systemSuppressed {
            let widths = device.activeFormat.supportedMaxPhotoDimensions.map(\.width)
            if widths.contains(where: { $0 >= 5700 && $0 < 8000 }) { resolutions.append(.high) }
            if widths.contains(where: { $0 >= 8000 }) { resolutions.append(.max) }
            if photoOutput.isAppleProRAWSupported { resolutions.append(.proRAW) }
        }
        i.photoResolutions = resolutions
        i.videoResolutions = VideoResolution.allCases.filter { DeviceCatalog.supportsResolution(device, $0, fps: 30) }
        i.frameRates = DeviceCatalog.availableVideoFrameRates(for: device, resolution: config.videoResolution)
        i.supportsHDRVideo = device.formats.contains { $0.supportedColorSpaces.contains(.HLG_BT2020) }
        i.supportsActionMode = device.formats.contains { $0.isVideoStabilizationModeSupported(.cinematicExtendedEnhanced) }
        i.supportsEnhancedStabilization = device.formats.contains { $0.isVideoStabilizationModeSupported(.cinematicExtended) }
        i.slomoOptions = DeviceCatalog.slomoRates(for: device).map { CameraInfo.SlomoOption(resolution: $0.0, fps: $0.1) }
        if config.mode == .cinematic, videoInput?.isCinematicVideoCaptureEnabled == true {
            let f = device.activeFormat
            i.cinematicApertureRange = f.minSimulatedAperture...max(f.minSimulatedAperture, f.maxSimulatedAperture)
        }
        i.exposureBiasRange = device.minExposureTargetBias...device.maxExposureTargetBias
        i.isoRange = device.activeFormat.minISO...device.activeFormat.maxISO
        i.exposureDurationRange = device.activeFormat.minExposureDuration.secondsValue...max(device.activeFormat.minExposureDuration.secondsValue, device.activeFormat.maxExposureDuration.secondsValue)
        i.supportsManualFocus = device.isLockingFocusWithCustomLensPositionSupported
        let d = DeviceCatalog.dims(device.activeFormat)
        i.frameWidth = d.width
        i.frameHeight = d.height
        return i
    }

    // MARK: - Simulation (no camera hardware, e.g. Simulator)

    private func startSimulation(_ config: SessionConfiguration) -> CameraInfo {
        if simulated == nil {
            simulated = SimulatedCamera(hub: hub) { [weak self] in self?.handleFirstFrameIfNeeded() }
        }
        simulated?.configure(mode: config.mode, position: config.position)
        simulated?.start()
        var i = CameraInfo()
        i.mode = config.mode
        i.position = config.position
        i.isSimulated = true
        i.displayMultiplier = 0.5
        if config.position == .back {
            i.zoomStops = [0.5, 1, 2, 4, 8].map { ZoomStop(displayFactor: $0, deviceFactor: $0 * 2, isSensorCrop: $0 == 2 || $0 == 8) }
            if config.mode == .portrait { i.zoomStops = [1, 2, 4].map { ZoomStop(displayFactor: $0, deviceFactor: $0 * 2, isSensorCrop: false) } }
        } else {
            i.zoomStops = [ZoomStop(displayFactor: 1, deviceFactor: 1, isSensorCrop: false)]
            i.displayMultiplier = 1
        }
        i.minDisplayZoom = i.zoomStops.first?.displayFactor ?? 1
        i.maxDisplayZoom = config.position == .back ? 40 : 3
        i.defaultDisplayZoom = 1
        i.hasFlash = true
        i.hasTorch = config.position == .back
        i.supportsDepth = true
        i.supportsMacroControl = config.position == .back
        i.photoResolutions = [.standard]
        i.videoResolutions = [.hd720, .hd1080, .uhd4K]
        i.frameRates = [24, 25, 30, 60, 120]
        i.supportsHDRVideo = true
        i.supportsActionMode = true
        i.supportsEnhancedStabilization = true
        i.slomoOptions = [.init(resolution: .hd1080, fps: 120), .init(resolution: .hd1080, fps: 240), .init(resolution: .uhd4K, fps: 120)]
        i.cinematicApertureRange = config.mode == .cinematic ? 2...16 : nil
        i.frameWidth = config.mode.isMovie ? 1920 : 1440
        i.frameHeight = config.mode.isMovie ? 1080 : 1080
        i.supportsManualFocus = true
        info = i
        return i
    }

    // MARK: - Zoom

    func setZoom(display: CGFloat, animated: Bool, rate: Float = 6) {
        sessionQueue.async { [self] in
            guard let device else {
                emit(.zoomChanged(display: display))
                simulated?.zoom = display
                return
            }
            let factor = (display / info.displayMultiplier).clamped(device.minAvailableVideoZoomFactor, device.maxAvailableVideoZoomFactor)
            lock(device) { d in
                if animated {
                    d.ramp(toVideoZoomFactor: factor, withRate: rate)
                } else {
                    d.cancelVideoZoomRamp()
                    d.videoZoomFactor = factor
                }
            }
        }
    }

    // MARK: - Focus & exposure

    enum FocusAction { case tap, lock, reset }

    /// `point` is in capture-device coordinates (0...1, landscape-right sensor orientation).
    func focus(at point: CGPoint, action: FocusAction) {
        sessionQueue.async { [self] in
            guard let device else { return }
            if videoInput?.isCinematicVideoCaptureEnabled == true {
                lock(device) { d in
                    switch action {
                    case .lock: d.setCinematicVideoFixedFocus(at: point, focusMode: .strong)
                    default: d.setCinematicVideoTrackingFocus(at: point, focusMode: .weak)
                    }
                }
                return
            }
            lock(device) { d in
                let p = action == .reset ? CGPoint(x: 0.5, y: 0.5) : point
                if d.isFocusPointOfInterestSupported { d.focusPointOfInterest = p }
                if d.isExposurePointOfInterestSupported { d.exposurePointOfInterest = p }
                switch action {
                case .tap:
                    if d.isFocusModeSupported(.autoFocus) { d.focusMode = .autoFocus }
                    if d.isExposureModeSupported(.autoExpose) { d.exposureMode = .autoExpose }
                    d.isSubjectAreaChangeMonitoringEnabled = true
                    aeAfLocked = false
                case .lock:
                    if d.isFocusModeSupported(.autoFocus) { d.focusMode = .autoFocus }
                    if d.isExposureModeSupported(.autoExpose) { d.exposureMode = .autoExpose }
                    d.isSubjectAreaChangeMonitoringEnabled = false
                    aeAfLocked = true
                    // Freeze exposure/white balance once the metering settles.
                    sessionQueue.asyncAfter(deadline: .now() + 0.6) { [weak self] in
                        guard let self, self.aeAfLocked, let dd = self.device else { return }
                        self.lock(dd) { x in
                            if x.isExposureModeSupported(.locked) { x.exposureMode = .locked }
                            if x.isFocusModeSupported(.locked) { x.focusMode = .locked }
                            if x.isWhiteBalanceModeSupported(.locked) { x.whiteBalanceMode = .locked }
                        }
                    }
                case .reset:
                    if d.isFocusModeSupported(.continuousAutoFocus) { d.focusMode = .continuousAutoFocus }
                    if d.isExposureModeSupported(.continuousAutoExposure) { d.exposureMode = .continuousAutoExposure }
                    if d.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) { d.whiteBalanceMode = .continuousAutoWhiteBalance }
                    d.isSubjectAreaChangeMonitoringEnabled = true
                    aeAfLocked = false
                }
            }
        }
    }

    func cinematicFocus(subjectID: Int, strong: Bool) {
        sessionQueue.async { [self] in
            guard let device, videoInput?.isCinematicVideoCaptureEnabled == true else { return }
            lock(device) { $0.setCinematicVideoTrackingFocus(detectedObjectID: subjectID, focusMode: strong ? .strong : .weak) }
        }
    }

    func setCinematicAperture(_ f: Float) {
        sessionQueue.async { [self] in
            guard let input = videoInput, input.isCinematicVideoCaptureEnabled, let d = device else { return }
            let clamped = f.clamped(d.activeFormat.minSimulatedAperture, max(d.activeFormat.minSimulatedAperture, d.activeFormat.maxSimulatedAperture))
            input.simulatedAperture = clamped
        }
    }

    var isAEAFLocked: Bool { aeAfLocked }

    func setExposureBias(_ bias: Float) {
        sessionQueue.async { [self] in
            guard let device else { return }
            let b = bias.clamped(device.minExposureTargetBias, device.maxExposureTargetBias)
            lock(device) { $0.setExposureTargetBias(b, completionHandler: nil) }
        }
    }

    // MARK: Pro (manual) controls

    func setManualExposure(iso: Float?, duration seconds: Double?) {
        sessionQueue.async { [self] in
            guard let device, device.isExposureModeSupported(.custom) else { return }
            let f = device.activeFormat
            let isoValue = iso.map { $0.clamped(f.minISO, f.maxISO) } ?? AVCaptureDevice.currentISO
            let dur = seconds.map { CMTime(seconds: $0.clamped(f.minExposureDuration.secondsValue, f.maxExposureDuration.secondsValue), preferredTimescale: 1_000_000) } ?? AVCaptureDevice.currentExposureDuration
            lock(device) { d in
                if let s = seconds, s > d.activeVideoMaxFrameDuration.secondsValue {
                    let frame = CMTime(seconds: s, preferredTimescale: 1_000_000)
                    if DeviceCatalog.supportsFrameRate(d.activeFormat, max(1, 1 / s)) { d.activeVideoMaxFrameDuration = frame }
                }
                d.setExposureModeCustom(duration: dur, iso: isoValue, completionHandler: nil)
            }
        }
    }

    func setWhiteBalance(temperature: Float?, tint: Float = 0) {
        sessionQueue.async { [self] in
            guard let device else { return }
            lock(device) { d in
                guard let temperature else {
                    if d.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) { d.whiteBalanceMode = .continuousAutoWhiteBalance }
                    return
                }
                guard d.isLockingWhiteBalanceWithCustomDeviceGainsSupported else { return }
                var gains = d.deviceWhiteBalanceGains(for: .init(temperature: temperature, tint: tint))
                let maxGain = d.maxWhiteBalanceGain
                gains.redGain = gains.redGain.clamped(1, maxGain)
                gains.greenGain = gains.greenGain.clamped(1, maxGain)
                gains.blueGain = gains.blueGain.clamped(1, maxGain)
                d.setWhiteBalanceModeLocked(with: gains, completionHandler: nil)
            }
        }
    }

    func setLensPosition(_ position: Float?) {
        sessionQueue.async { [self] in
            guard let device else { return }
            lock(device) { d in
                if let position, d.isLockingFocusWithCustomLensPositionSupported {
                    d.setFocusModeLocked(lensPosition: position.clamped(0, 1), completionHandler: nil)
                } else if d.isFocusModeSupported(.continuousAutoFocus) {
                    d.focusMode = .continuousAutoFocus
                }
            }
        }
    }

    func resetManualControls() {
        sessionQueue.async { [self] in
            guard let device else { return }
            lock(device) { d in
                if d.isExposureModeSupported(.continuousAutoExposure) { d.exposureMode = .continuousAutoExposure }
                if d.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) { d.whiteBalanceMode = .continuousAutoWhiteBalance }
                if d.isFocusModeSupported(.continuousAutoFocus) { d.focusMode = .continuousAutoFocus }
            }
        }
    }

    // MARK: Torch (silent flash) and long exposures used by the still engine

    func setTorch(_ on: Bool, level: Float = 1.0) {
        sessionQueue.async { [self] in
            guard let device, device.hasTorch else { return }
            lock(device) { d in
                if on, d.isTorchModeSupported(.on) {
                    try? d.setTorchModeOn(level: min(level, AVCaptureDevice.maxAvailableTorchLevel))
                } else {
                    d.torchMode = .off
                }
            }
        }
    }

    /// Sets a long custom exposure for night capture. Returns the actual frame duration (seconds).
    func beginLongExposure(targetSeconds: Double, completion: @escaping (Double) -> Void) {
        sessionQueue.async { [self] in
            guard let device, device.isExposureModeSupported(.custom) else { completion(0); return }
            let f = device.activeFormat
            let currentISO = device.iso
            let currentDuration = device.exposureDuration.secondsValue
            let duration = min(targetSeconds, f.maxExposureDuration.secondsValue)
            // Keep total exposure (ISO x time) a bit brighter than auto, but trade ISO for time.
            let iso = Float(Double(currentISO) * currentDuration / max(duration, 0.0001) * 1.4).clamped(f.minISO, f.maxISO)
            let frame = CMTime(seconds: duration, preferredTimescale: 1_000_000)
            lock(device) { d in
                let minRate = d.activeFormat.videoSupportedFrameRateRanges.map(\.minFrameRate).min() ?? 1
                if 1 / duration >= minRate - 0.01 {
                    d.activeVideoMaxFrameDuration = frame
                    d.activeVideoMinFrameDuration = frame
                }
                d.setExposureModeCustom(duration: frame, iso: iso, completionHandler: nil)
            }
            completion(duration)
        }
    }

    func endLongExposure() {
        sessionQueue.async { [self] in
            guard let device else { return }
            configureDevice(device, config: configuration)
        }
    }

    // MARK: - Recording support

    /// While recording, late frames must be queued rather than dropped, and (optionally)
    /// the virtual camera must not hop between lenses.
    func setRecordingActive(_ active: Bool, lockLens: Bool) {
        sessionQueue.async { [self] in
            videoDataOutput.alwaysDiscardsLateVideoFrames = !active
            guard let device, device.isVirtualDevice else { return }
            lock(device) { d in
                if active && lockLens {
                    d.setPrimaryConstituentDeviceSwitchingBehavior(.locked, restrictedSwitchingBehaviorConditions: [])
                } else if configuration.autoMacro || d.activePrimaryConstituentDeviceSwitchingBehavior == .locked {
                    d.setPrimaryConstituentDeviceSwitchingBehavior(.auto, restrictedSwitchingBehaviorConditions: [])
                }
            }
        }
    }

    /// Adds or removes the microphone without touching the video pipeline
    /// (QuickTake from Photo mode starts recording sound on demand).
    func setAudioCapture(_ enabled: Bool) {
        sessionQueue.async { [self] in
            guard !isSimulated, configuration.wantsAudio != enabled else { return }
            configuration.wantsAudio = enabled
            session.beginConfiguration()
            configureAudio(configuration)
            session.commitConfiguration()
        }
    }

    /// Host-clock time comparable with video frame timestamps (zero-shutter-lag lookups).
    var captureClockNow: CMTime {
        CMClockGetTime(session.synchronizationClock ?? CMClockGetHostTimeClock())
    }

    /// Panorama: freeze exposure and white balance so the strips match.
    func setExposureAndWhiteBalanceLocked(_ locked: Bool) {
        sessionQueue.async { [self] in
            guard let device else { return }
            lock(device) { d in
                if locked {
                    if d.isExposureModeSupported(.locked) { d.exposureMode = .locked }
                    if d.isWhiteBalanceModeSupported(.locked) { d.whiteBalanceMode = .locked }
                } else {
                    if d.isExposureModeSupported(.continuousAutoExposure) { d.exposureMode = .continuousAutoExposure }
                    if d.isWhiteBalanceModeSupported(.continuousAutoWhiteBalance) { d.whiteBalanceMode = .continuousAutoWhiteBalance }
                }
            }
        }
    }

    func recommendedVideoSettings(codec: AVVideoCodecType) -> [String: Any]? {
        guard !isSimulated, session.outputs.contains(videoDataOutput) else { return nil }
        let codecs = videoDataOutput.availableVideoCodecTypesForAssetWriter(writingTo: .mov)
        let chosen = codecs.contains(codec) ? codec : (codecs.first ?? .h264)
        return videoDataOutput.recommendedVideoSettings(forVideoCodecType: chosen, assetWriterOutputFileType: .mov)
    }

    func recommendedAudioSettings() -> [String: Any]? {
        guard session.outputs.contains(audioDataOutput) else { return nil }
        return audioDataOutput.recommendedAudioSettingsForAssetWriter(writingTo: .mov) as? [String: Any]
    }

    // MARK: - Utilities

    func lock(_ device: AVCaptureDevice, _ body: (AVCaptureDevice) -> Void) {
        do {
            try device.lockForConfiguration()
            body(device)
            device.unlockForConfiguration()
        } catch {
            emit(.runtimeError(error.localizedDescription))
        }
    }

    func handleFirstFrameIfNeeded() {
        guard !sentFirstFrame else { return }
        sentFirstFrame = true
        emit(.firstFrame)
    }

    // MARK: - Observers

    private func installObservers(_ device: AVCaptureDevice) {
        guard observations.isEmpty else { return }
        let m = info.displayMultiplier
        observations.append(device.observe(\.videoZoomFactor, options: [.new]) { [weak self] d, _ in
            let mult = self?.info.displayMultiplier ?? m
            self?.emit(.zoomChanged(display: d.videoZoomFactor * mult))
        })
        observations.append(device.observe(\.activePrimaryConstituent, options: [.new]) { [weak self] d, _ in
            guard let active = d.activePrimaryConstituent else { return }
            let mult = self?.info.displayMultiplier ?? m
            let macro = active.deviceType == .builtInUltraWideCamera && d.videoZoomFactor * mult >= 0.95
            self?.emit(.macroActive(macro))
        })
        observations.append(device.observe(\.cameraLensSmudgeDetectionStatus, options: [.new]) { [weak self] d, _ in
            self?.emit(.smudged(d.cameraLensSmudgeDetectionStatus == .smudged))
        })
        observations.append(device.observe(\.exposureTargetBias, options: [.new]) { [weak self] d, _ in
            self?.emit(.exposureBiasChanged(d.exposureTargetBias))
        })
        observations.append(device.observe(\.systemPressureState, options: [.new]) { [weak self] d, _ in
            guard let self else { return }
            let level = d.systemPressureState.level
            if level == .serious || level == .critical, !self.configuration.mode.isMovie {
                self.sessionQueue.async {
                    self.lock(d) { $0.activeVideoMinFrameDuration = CMTime(value: 1, timescale: 20) }
                }
            }
        })
    }

    private func observeSessionNotifications() {
        let nc = NotificationCenter.default
        notificationTokens.append(nc.addObserver(forName: AVCaptureSession.wasInterruptedNotification, object: session, queue: .main) { [weak self] _ in
            self?.onEvent?(.interrupted(true))
        })
        notificationTokens.append(nc.addObserver(forName: AVCaptureSession.interruptionEndedNotification, object: session, queue: .main) { [weak self] _ in
            self?.onEvent?(.interrupted(false))
        })
        notificationTokens.append(nc.addObserver(forName: AVCaptureSession.runtimeErrorNotification, object: session, queue: nil) { [weak self] note in
            guard let self, !self.isSimulated, !self.session.inputs.isEmpty else { return }
            let error = note.userInfo?[AVCaptureSessionErrorKey] as? AVError
            if error?.code == .mediaServicesWereReset {
                self.sessionQueue.async { if !self.session.isRunning { self.session.startRunning() } }
            } else {
                self.emit(.runtimeError(error?.localizedDescription ?? "Camera error"))
            }
        })
        notificationTokens.append(nc.addObserver(forName: AVCaptureDevice.subjectAreaDidChangeNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self, !self.aeAfLocked else { return }
            self.focus(at: CGPoint(x: 0.5, y: 0.5), action: .reset)
            self.onEvent?(.subjectAreaChanged)
        })
    }
}

// MARK: - Sample buffer delegates

extension CameraController: AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate {
    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        if output === audioDataOutput {
            hub.publishAudio(sampleBuffer)
        } else {
            hub.publishVideo(sampleBuffer)
            handleFirstFrameIfNeeded()
        }
    }
}

extension CameraController: AVCaptureDataOutputSynchronizerDelegate {
    func dataOutputSynchronizer(_ synchronizer: AVCaptureDataOutputSynchronizer, didOutput collection: AVCaptureSynchronizedDataCollection) {
        if let depth = collection.synchronizedData(for: depthOutput) as? AVCaptureSynchronizedDepthData, !depth.depthDataWasDropped {
            hub.publishDepth(depth.depthData, time: depth.timestamp)
        }
        if let video = collection.synchronizedData(for: videoDataOutput) as? AVCaptureSynchronizedSampleBufferData, !video.sampleBufferWasDropped {
            hub.publishVideo(video.sampleBuffer)
            handleFirstFrameIfNeeded()
        }
    }
}

extension CameraController: AVCaptureMetadataOutputObjectsDelegate {
    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        if videoInput?.isCinematicVideoCaptureEnabled == true {
            let subjects = metadataObjects.map {
                CinematicSubject(id: $0.objectID, bounds: $0.bounds,
                                 isFocused: $0.cinematicVideoFocusMode != .none,
                                 isStrong: $0.cinematicVideoFocusMode == .strong)
            }
            emit(.cinematicSubjects(subjects))
        } else {
            let faces = metadataObjects.compactMap { ($0 as? AVMetadataFaceObject)?.bounds }
            emit(.faces(faces))
        }
    }
}

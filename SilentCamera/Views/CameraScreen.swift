import AVKit
import SwiftUI

/// The camera: viewfinder plus Liquid Glass chrome, laid out like the iOS 26/27 Camera.
struct CameraScreen: View {
    @State private var model = CameraModel()
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.captureContext) private var captureContext

    @State private var dial: ActiveDial = .none
    @State private var showControls = false
    @State private var showStyles = false
    @State private var showPro = false
    @State private var showSettings = false
    @State private var showViewer = false
    @State private var proxy = PreviewProxy()
    @State private var blinkOpacity: Double = 0
    @Namespace private var ns

    // Viewfinder gesture state
    @State private var touchStart: Date?
    @State private var longPressTask: Task<Void, Never>?
    @State private var longPressFired = false
    @State private var exposureDragBase: Float?
    @State private var pinching = false

    var body: some View {
        GeometryReader { geo in
            let safe = geo.safeAreaInsets
            let full = CGSize(width: geo.size.width + safe.leading + safe.trailing,
                              height: geo.size.height + safe.top + safe.bottom)
            let vf = viewfinderRect(screen: full, safeTop: safe.top)
            ZStack(alignment: .topLeading) {
                Color.black

                viewfinder(size: vf.size)
                    .frame(width: vf.width, height: vf.height)
                    .offset(x: vf.minX, y: vf.minY)
                    .animation(.spring(response: 0.45, dampingFraction: 0.86), value: vf)

                chrome(safeTop: safe.top, safeBottom: safe.bottom)
                    .frame(width: full.width, height: full.height)

                if model.screenFlash {
                    Color(white: 1).opacity(0.96)
                        .transition(.opacity)
                        .allowsHitTesting(false)
                }
                if model.phase == .denied {
                    PermissionView()
                }
            }
            .frame(width: full.width, height: full.height)
            .ignoresSafeArea()
        }
        .background(.black)
        .preferredColorScheme(.dark)
        .statusBarHidden()
        .persistentSystemOverlays(.hidden)
        .onAppear { model.start() }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active: model.sceneDidBecomeActive()
            case .background: model.sceneDidEnterBackground()
            default: break
            }
        }
        .onChange(of: model.blinkTick) { _, _ in
            blinkOpacity = 1
            withAnimation(.easeOut(duration: 0.18)) { blinkOpacity = 0 }
        }
        .onChange(of: model.mode) { _, _ in
            dial = .none
            showStyles = false
        }
        // Volume buttons, Camera Control click, AirPods stem: capture without the default sound.
        .onCameraCaptureEvent(defaultSoundDisabled: true,
                              primaryAction: { event in model.handleCaptureEvent(event, secondary: false) },
                              secondaryAction: { event in model.handleCaptureEvent(event, secondary: true) })
        .sheet(isPresented: $showSettings) {
            SettingsView(model: model)
                .presentationDetents([.large])
        }
        .fullScreenCover(isPresented: $showViewer) {
            MediaViewer(focusAssetID: model.lastAssetID) { showViewer = false }
        }
        .onAppear { applyLaunchUI() }
    }

    // MARK: Layout

    private func viewfinderRect(screen: CGSize, safeTop: CGFloat) -> CGRect {
        let w = screen.width
        let ratio: CGFloat
        if model.mode.isMovie || model.quickTake != .idle {
            ratio = 16.0 / 9.0
        } else if model.mode == .pano {
            ratio = 4.0 / 3.0
        } else {
            ratio = model.aspect.portraitRatio
        }
        let h = min(screen.height, w * ratio)
        let top: CGFloat
        if ratio > 1.5 {
            top = safeTop
        } else {
            let fourThreeTop = safeTop + 52
            top = fourThreeTop + (w * 4 / 3 - h) / 2
        }
        return CGRect(x: 0, y: top, width: w, height: h)
    }

    // MARK: Viewfinder

    private func viewfinder(size: CGSize) -> some View {
        PreviewView(model: model, showsEffects: !model.style.isIdentity || model.mode == .portrait, proxy: proxy)
            .overlay { overlays(size: size) }
            .overlay { Color.black.opacity(blinkOpacity).allowsHitTesting(false) }
            .blur(radius: model.isSwitching ? 22 : 0)
            .overlay {
                if model.isSwitching { Color.black.opacity(0.25).allowsHitTesting(false) }
            }
            .contentShape(Rectangle())
            .gesture(viewfinderGesture(size: size))
            .simultaneousGesture(
                MagnifyGesture()
                    .onChanged { v in
                        if !pinching { pinching = true; model.pinchBegan() }
                        model.pinchChanged(v.magnification)
                    }
                    .onEnded { _ in pinching = false }
            )
    }

    @ViewBuilder
    private func overlays(size: CGSize) -> some View {
        ZStack {
            if model.settings.showGrid && model.mode != .pano { GridOverlay() }
            if model.settings.showLevel && model.mode != .pano && !model.isRecording {
                LevelOverlay(sample: model.motionSample, orientation: model.orientation)
            }
            if model.mode == .portrait {
                FaceBoxes(rects: model.faces.map { proxy.viewRect(forMetadata: $0, in: size) })
            }
            if model.mode == .cinematic {
                CinematicBrackets(subjects: model.cinematicSubjects.map {
                    PlacedSubject(subject: $0, rect: proxy.viewRect(forMetadata: $0.bounds, in: size))
                }) { model.cinematicFocus(on: $0) }
            }
            if let f = model.focusIndicator {
                FocusSquare(indicator: f, bias: model.exposureBias, range: model.info.exposureBiasRange, orientation: model.orientation)
                    .position(x: f.point.x * size.width + 14, y: f.point.y * size.height)
                    .id(f.id)
                    .transition(.opacity)
                if f.locked {
                    LockBadge().position(x: size.width / 2, y: 22)
                }
            }
            if model.mode == .pano {
                PanoramaGuide(running: model.panoRunning, progress: model.panoProgress, direction: model.panoDirection,
                              orientation: model.orientation) { model.togglePanoDirection() }
            }
            if let c = model.countdown {
                CountdownOverlay(value: c, orientation: model.orientation)
            }
            if let p = model.nightProgress {
                NightHoldOverlay(progress: p, seconds: model.effectiveNightSeconds)
            }
            if model.portraitHint != nil, model.mode == .portrait {
                Text(model.portraitHint ?? "")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(.black)
                    .padding(.horizontal, 10).padding(.vertical, 4)
                    .background(RoundedRectangle(cornerRadius: 4).fill(Color.cameraYellow))
                    .position(x: size.width / 2, y: 24)
                    .allowsHitTesting(false)
            }
        }
        .frame(width: size.width, height: size.height)
    }

    private func viewfinderGesture(size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { g in
                guard !pinching else { return }
                if touchStart == nil {
                    touchStart = Date()
                    longPressFired = false
                    exposureDragBase = nil
                    let location = g.startLocation
                    longPressTask = Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(600))
                        guard !Task.isCancelled, !pinching, model.mode != .pano else { return }
                        longPressFired = true
                        model.lockFocus(devicePoint: proxy.devicePoint(for: location),
                                        viewPoint: CGPoint(x: location.x / size.width, y: location.y / size.height))
                    }
                }
                let dx = g.translation.width, dy = g.translation.height
                if hypot(dx, dy) > 10 { longPressTask?.cancel() }
                // Vertical drag with the focus square visible adjusts exposure.
                if model.focusIndicator != nil, abs(dy) > abs(dx), abs(dy) > 6 {
                    if exposureDragBase == nil { exposureDragBase = model.exposureBias }
                    model.setExposureBias((exposureDragBase ?? 0) - Float(dy) / 90)
                }
            }
            .onEnded { g in
                longPressTask?.cancel()
                defer { touchStart = nil }
                guard !pinching else { return }
                let dx = g.translation.width, dy = g.translation.height
                if exposureDragBase != nil { exposureDragBase = nil; return }
                if longPressFired { return }
                if abs(dx) > 50 && abs(dx) > abs(dy) * 1.5 {
                    model.stepMode(dx < 0 ? 1 : -1)
                } else if dy < -60 && abs(dy) > abs(dx) {
                    withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) { showControls = true }
                } else if dy > 60 && abs(dy) > abs(dx) {
                    withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) {
                        showControls = false; showStyles = false; showPro = false; dial = .none
                    }
                } else if hypot(dx, dy) < 10 {
                    if showControls || showStyles || showPro || dial != .none {
                        withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) {
                            showControls = false; showStyles = false; showPro = false; dial = .none
                        }
                        return
                    }
                    let p = g.location
                    if model.focusIndicator?.locked == true { model.unlockFocus() }
                    model.focus(devicePoint: proxy.devicePoint(for: p),
                                viewPoint: CGPoint(x: p.x / size.width, y: p.y / size.height))
                }
            }
    }

    // MARK: Chrome

    private func chrome(safeTop: CGFloat, safeBottom: CGFloat) -> some View {
        VStack(spacing: 0) {
            TopBar(model: model, dial: $dial, showControls: $showControls)
                .padding(.top, max(safeTop - 6, 8))
            if let toast = model.toast {
                ToastView(toast: toast).padding(.top, 8)
            }
            Spacer(minLength: 0)
            bottom
                .padding(.bottom, max(safeBottom, 16))
        }
        .opacity(model.controlsFullscreen ? 0 : 1)
        .animation(.smooth(duration: 0.3), value: model.toast)
    }

    private var bottom: some View {
        VStack(spacing: 14) {
            GlassEffectContainer(spacing: 14) {
                ZStack(alignment: .bottom) {
                    if showControls {
                        ControlsPanel(model: model, isOpen: $showControls, dial: $dial, showStyles: $showStyles,
                                      showPro: $showPro, namespace: ns, openSettings: { showSettings = true })
                            .padding(.horizontal, 12)
                    } else if showStyles {
                        StylesPanel(model: model, isOpen: $showStyles)
                            .padding(.horizontal, 12)
                            .transition(.move(edge: .bottom).combined(with: .opacity))
                    } else if showPro {
                        ProPanel(model: model, isOpen: $showPro)
                            .padding(.horizontal, 12)
                            .transition(.move(edge: .bottom).combined(with: .opacity))
                    } else if dial != .none {
                        dialView
                            .padding(.horizontal, 12)
                            .transition(.opacity.combined(with: .scale(scale: 0.95)))
                    } else if model.showsZoomStops && !model.panoRunning {
                        ZoomControl(model: model)
                            .transition(.opacity)
                    }
                }
                .animation(.spring(response: 0.42, dampingFraction: 0.86), value: showControls)
                .animation(.spring(response: 0.42, dampingFraction: 0.86), value: showStyles)
                .animation(.spring(response: 0.42, dampingFraction: 0.86), value: showPro)
                .animation(.spring(response: 0.38, dampingFraction: 0.86), value: dial)
            }

            GlassEffectContainer(spacing: 10) {
                HStack(spacing: 10) {
                    ModeSwitcher(model: model)
                    if !showControls && !model.isRecording && !model.panoRunning {
                        Button {
                            Haptics.tap()
                            withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) {
                                showStyles = false; showPro = false; dial = .none
                                showControls = true
                            }
                        } label: {
                            Image(systemName: "circle.grid.3x3.fill")
                                .font(.system(size: 15, weight: .bold))
                                .foregroundStyle(.white)
                                .upright(model.orientation)
                                .frame(width: 44, height: 44)
                        }
                        .buttonStyle(.plain)
                        .glassEffect(.regular.interactive(), in: Circle())
                        .glassEffectID("controls", in: ns)
                        .accessibilityLabel(String(localized: "Camera Controls"))
                    }
                }
                .padding(.horizontal, 16)
            }

            shutterRow
        }
    }

    private var shutterRow: some View {
        HStack {
            leftOfShutter.frame(width: 64, height: 64)
            Spacer()
            ShutterButton(model: model)
            Spacer()
            rightOfShutter.frame(width: 64, height: 64)
        }
        .padding(.horizontal, 28)
        .animation(.spring(response: 0.35, dampingFraction: 0.82), value: model.isRecording)
    }

    @ViewBuilder
    private var leftOfShutter: some View {
        if model.isRecording && (model.mode == .video || model.mode == .cinematic) {
            GlassIconButton(symbol: model.isRecordingPaused ? "record.circle" : "pause.fill", size: 52,
                            orientation: model.orientation, label: String(localized: "Pause")) {
                model.togglePause()
            }
            .transition(.scale.combined(with: .opacity))
        } else if !model.isRecording {
            ThumbnailButton(image: model.thumbnail, isVideo: model.thumbnailIsVideo, busy: model.pendingCaptures > 0,
                            orientation: model.orientation) {
                if captureContext.isLocked { captureContext.openApp?() } else { showViewer = true }
            }
            .transition(.scale.combined(with: .opacity))
        }
    }

    @ViewBuilder
    private var rightOfShutter: some View {
        if model.isRecording && model.mode != .timelapse && model.mode != .slomo {
            Button { model.takePhoto() } label: {
                Circle().fill(.white).frame(width: 30, height: 30)
                    .glassCircle(size: 52)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(String(localized: "Take Picture"))
            .transition(.scale.combined(with: .opacity))
        } else if !model.isRecording && model.mode != .pano {
            GlassIconButton(symbol: "arrow.triangle.2.circlepath", size: 52, orientation: model.orientation,
                            label: String(localized: "Switch Camera")) {
                withAnimation(.spring(response: 0.5, dampingFraction: 0.8)) { model.flipCamera() }
            }
            .rotation3DEffect(.degrees(model.position == .front ? 180 : 0), axis: (x: 0, y: 1, z: 0))
            .transition(.scale.combined(with: .opacity))
        }
    }

    // MARK: Dials

    @ViewBuilder
    private var dialView: some View {
        Group {
            switch dial {
            case .exposure: exposureDial
            case .night: nightDial
            case .portraitAperture: portraitApertureDial
            case .cinematicAperture: cinematicApertureDial
            case .none: EmptyView()
            }
        }
        .frame(height: 84)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
    }

    private var exposureDial: some View {
        let r = model.info.exposureBiasRange
        let range: ClosedRange<Double> = Double(r.lowerBound)...Double(max(r.upperBound, r.lowerBound + 0.1))
        let binding = Binding<Double>(get: { Double(model.exposureBias) },
                                      set: { (v: Double) in model.setExposureBias(Float(v)) })
        let marks: [Double] = [-2, -1, 0, 1, 2]
        return RulerDial(value: binding, range: range, sensitivity: 0.012, majorMarks: marks, minorStep: 1.0 / 3,
                         label: { (v: Double) -> String in abs(v) < 0.05 ? "0.0" : String(format: "%+.1f", v) },
                         markLabel: { (v: Double) -> String? in String(format: "%.0f", abs(v) < 0.05 ? 0 : v) })
    }

    private var nightDial: some View {
        let maxSeconds: Double = Double(model.motion.isSteady ? 10 : max(3, model.nightSecondsAvailable))
        let current: Double = model.nightSetting == .off ? 0 : Double(model.effectiveNightSeconds)
        let binding = Binding<Double>(get: { current }, set: { (v: Double) in setNightSeconds(v, max: maxSeconds) })
        let marks: [Double] = Array(stride(from: 0.0, through: maxSeconds, by: 1))
        return RulerDial(value: binding, range: 0...maxSeconds, sensitivity: 0.03, majorMarks: marks, minorStep: 1,
                         label: { (v: Double) -> String in v < 0.5 ? String(localized: "Off") : "\(Int(v.rounded()))s" },
                         markLabel: { (v: Double) -> String? in
                             if v < 0.5 { return String(localized: "Off") }
                             if v >= maxSeconds - 0.01 { return String(localized: "Max") }
                             return "\(Int(v))"
                         })
    }

    private func setNightSeconds(_ v: Double, max maxSeconds: Double) {
        let s = Int(v.rounded())
        if s == 0 {
            model.nightSetting = .off
            model.nightSecondsSelected = nil
        } else {
            model.nightSetting = s >= Int(maxSeconds) ? .max : .auto
            model.nightSecondsSelected = s
        }
    }

    private var portraitApertureDial: some View {
        let binding = Binding<Double>(get: { Double(model.portraitAperture) },
                                      set: { (v: Double) in model.setPortraitAperture(Float(v)) })
        let marks: [Double] = [1.4, 2.8, 4, 5.6, 8, 11, 16]
        return RulerDial(value: binding, range: 1.4...16, sensitivity: 0.03, majorMarks: marks, minorStep: 0.2,
                         label: { (v: Double) -> String in "ƒ " + String(format: "%.1f", v) },
                         markLabel: { (v: Double) -> String? in String(format: v < 10 ? "%.1f" : "%.0f", v) })
    }

    private var cinematicApertureDial: some View {
        let r: ClosedRange<Float> = model.info.cinematicApertureRange ?? 2...16
        let range: ClosedRange<Double> = Double(r.lowerBound)...Double(max(r.upperBound, r.lowerBound + 0.1))
        let binding = Binding<Double>(get: { Double(model.cinematicAperture) },
                                      set: { (v: Double) in model.setCinematicAperture(Float(v)) })
        let marks: [Double] = [2, 2.8, 4, 5.6, 8, 11, 16].filter { range.contains($0) }
        return RulerDial(value: binding, range: range, sensitivity: 0.03, majorMarks: marks, minorStep: 0.2,
                         label: { (v: Double) -> String in "ƒ " + String(format: "%.1f", v) },
                         markLabel: { (v: Double) -> String? in String(format: v < 10 ? "%.1f" : "%.0f", v) })
    }

    /// `-ui controls|styles|pro|exposure|settings` for simulator screenshots.
    private func applyLaunchUI() {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-ui"), i + 1 < args.count else { return }
        switch args[i + 1] {
        case "controls": showControls = true
        case "styles": showStyles = true; model.setStyle(.amber)
        case "pro": showPro = true
        case "exposure": dial = .exposure
        case "settings": showSettings = true
        case "focus": model.focus(devicePoint: CGPoint(x: 0.5, y: 0.5), viewPoint: CGPoint(x: 0.45, y: 0.4))
        default: break
        }
    }
}

/// Last-capture thumbnail; it pops when a new capture lands and shows a spinner ring while
/// captures are still processing.
struct ThumbnailButton: View {
    let image: UIImage?
    let isVideo: Bool
    let busy: Bool
    let orientation: PhysicalOrientation
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ZStack {
                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 50, height: 50)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .id(image)
                        .transition(.scale(scale: 0.6).combined(with: .opacity))
                } else {
                    RoundedRectangle(cornerRadius: 10, style: .continuous).fill(.white.opacity(0.08))
                        .frame(width: 50, height: 50)
                }
                if busy {
                    ProgressView().tint(.white).controlSize(.small)
                }
            }
            .upright(orientation)
            .padding(4)
            .glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(String(localized: "Photos"))
    }
}

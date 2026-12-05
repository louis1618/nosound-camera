import SwiftUI

/// Dials that can temporarily replace the zoom control above the shutter.
enum ActiveDial: Equatable {
    case none, exposure, night, portraitAperture, cinematicAperture
}

/// Top of the viewfinder: flash, pinned controls, mode-specific badges, Live, and the
/// red recording timer while recording.
struct TopBar: View {
    let model: CameraModel
    @Binding var dial: ActiveDial
    @Binding var showControls: Bool
    @Namespace private var ns

    var body: some View {
        ZStack {
            if model.isRecording {
                RecordingTimer(seconds: model.recordingSeconds, paused: model.isRecordingPaused,
                               timeLapse: model.mode == .timelapse)
                    .transition(.move(edge: .top).combined(with: .opacity))
            } else if !model.controlsFullscreen {
                GlassEffectContainer(spacing: 10) {
                    HStack(spacing: 10) {
                        leading
                        Spacer(minLength: 0)
                        center
                        Spacer(minLength: 0)
                        trailing
                    }
                }
                .transition(.opacity)
            }
        }
        .padding(.horizontal, 16)
        .frame(height: 52)
        .animation(.spring(response: 0.4, dampingFraction: 0.85), value: model.isRecording)
        .animation(.spring(response: 0.35, dampingFraction: 0.85), value: model.mode)
        .animation(.spring(response: 0.35, dampingFraction: 0.85), value: model.nightSecondsAvailable)
    }

    // MARK: leading

    @ViewBuilder
    private var leading: some View {
        if model.flashAvailable && model.mode != .pano {
            GlassIconButton(symbol: flashSymbol, active: flashActive, size: 40, orientation: model.orientation,
                            label: String(localized: "Flash")) {
                model.cycleFlash()
            }
            .glassEffectID("flash", in: ns)
        } else {
            Color.clear.frame(width: 40, height: 40)
        }
    }

    private var flashSymbol: String {
        switch model.flash {
        case .off: return "bolt.slash.fill"
        case .on: return "bolt.fill"
        case .auto: return model.flashWouldFire ? "bolt.fill" : "bolt.badge.automatic.fill"
        }
    }

    private var flashActive: Bool {
        model.flash == .on || (model.flash == .auto && model.flashWouldFire)
    }

    // MARK: center

    @ViewBuilder
    private var center: some View {
        HStack(spacing: 8) {
            switch model.mode {
            case .photo:
                if model.nightSecondsAvailable > 0 { nightBadge }
                if model.settings.photoResolutionControl && model.info.photoResolutions.count > 1 {
                    GlassBadge(text: model.photoResolution.badge, active: model.photoResolution != .standard) {
                        let options = model.info.photoResolutions
                        let i = options.firstIndex(of: model.photoResolution) ?? 0
                        model.setPhotoResolution(options[(i + 1) % options.count])
                    }
                }
                pinned
            case .portrait:
                if model.nightSecondsAvailable > 0 { nightBadge }
                GlassBadge(text: "ƒ \(String(format: "%.1f", model.portraitAperture))", active: dial == .portraitAperture) {
                    toggle(.portraitAperture)
                }
            case .video:
                GlassBadge(text: model.settings.videoResolution.title) { model.cycleVideoResolution() }
                GlassBadge(text: "\(model.settings.videoFrameRate)") { model.cycleFrameRate() }
                if model.info.supportsHDRVideo {
                    GlassBadge(text: "HDR", active: false, strikethrough: !model.settings.hdrVideo) { model.toggleHDRVideo() }
                }
            case .cinematic:
                GlassBadge(text: "ƒ \(String(format: "%.1f", model.cinematicAperture))", active: dial == .cinematicAperture) {
                    toggle(.cinematicAperture)
                }
                GlassBadge(text: model.settings.cinematicResolution.title) {
                    model.settings.cinematicResolution = model.settings.cinematicResolution == .uhd4K ? .hd1080 : .uhd4K
                    model.reconfigure(blur: false)
                }
            case .slomo:
                GlassBadge(text: "\(model.settings.slomoResolution.title) · \(model.settings.slomoFrameRate)") { model.cycleSlomoRate() }
            case .timelapse, .pano:
                EmptyView()
            }
        }
    }

    private var nightBadge: some View {
        Button { toggle(.night) } label: {
            HStack(spacing: 4) {
                Image(systemName: model.nightSetting == .off ? "moon.zzz" : "moon.fill")
                    .upright(model.orientation)
                if model.nightActive { Text("\(model.effectiveNightSeconds)s").monospacedDigit() }
            }
            .font(.system(size: 13, weight: .bold))
            .foregroundStyle(model.nightActive ? Color.black : .white)
            .padding(.horizontal, 10)
            .frame(height: 32)
            .glassCapsule(tint: model.nightActive ? .cameraYellow : nil)
        }
        .buttonStyle(.plain)
        .glassEffectID("night", in: ns)
        .transition(.scale.combined(with: .opacity))
    }

    @ViewBuilder
    private var pinned: some View {
        let pins = model.settings.pinnedControls
        if pins.contains("timer") && model.timer != .off {
            GlassBadge(text: model.timer.title, active: true) { model.setTimer(.off) }
        }
        if pins.contains("aspect") {
            GlassBadge(text: model.aspect.title) {
                let all = CaptureAspect.allCases
                model.setAspect(all[((all.firstIndex(of: model.aspect) ?? 0) + 1) % all.count])
            }
        }
        if pins.contains("format") {
            GlassBadge(text: model.settings.photoFormat.title) {
                model.settings.photoFormat = model.settings.photoFormat == .heif ? .jpeg : .heif
            }
        }
    }

    // MARK: trailing

    @ViewBuilder
    private var trailing: some View {
        switch model.mode {
        case .photo:
            GlassIconButton(symbol: model.liveActive ? "livephoto" : "livephoto.slash", active: model.liveActive, size: 40,
                            orientation: model.orientation, label: String(localized: "Live Photo")) {
                model.setLive(model.livePhoto == .off ? .auto : .off)
            }
            .glassEffectID("live", in: ns)
        case .video where model.info.supportsActionMode && model.position == .back:
            GlassIconButton(symbol: "figure.run", active: model.settings.actionMode, size: 40,
                            orientation: model.orientation, label: String(localized: "Action Mode")) {
                model.toggleActionMode()
            }
        case .portrait:
            GlassIconButton(symbol: model.portraitLighting.symbol, active: model.portraitLighting != .natural, size: 40,
                            orientation: model.orientation, label: String(localized: "Portrait Lighting")) {
                showControls = true
            }
        default:
            Color.clear.frame(width: 40, height: 40)
        }
    }

    private func toggle(_ d: ActiveDial) {
        Haptics.tick()
        withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { dial = dial == d ? .none : d }
    }
}

struct RecordingTimer: View {
    let seconds: Double
    let paused: Bool
    var timeLapse = false

    var body: some View {
        HStack(spacing: 6) {
            if !paused {
                Circle().fill(Color.recordRed).frame(width: 7, height: 7)
                    .phaseAnimator([1.0, 0.25]) { v, p in v.opacity(p) } animation: { _ in .easeInOut(duration: 0.6) }
            } else {
                Image(systemName: "pause.fill").font(.system(size: 10, weight: .bold))
            }
            Text(format(seconds))
                .font(.system(size: 17, weight: .medium, design: .rounded))
                .monospacedDigit()
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 14)
        .frame(height: 32)
        .background(Capsule().fill(Color.recordRed.opacity(paused ? 0.35 : 0.85)))
        .glassCapsule(interactive: false)
    }

    private func format(_ s: Double) -> String {
        let total = Int(s)
        let h = total / 3600, m = (total % 3600) / 60, sec = total % 60
        return h > 0 ? String(format: "%02d:%02d:%02d", h, m, sec) : String(format: "%02d:%02d", m, sec)
    }
}

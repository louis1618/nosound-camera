import SwiftUI

/// The camera controls tray (six-dot button / swipe up on the viewfinder). The glass
/// button morphs into the panel; each control expands into its options in place, and
/// "Edit" pins controls to the top bar.
struct ControlsPanel: View {
    let model: CameraModel
    @Binding var isOpen: Bool
    @Binding var dial: ActiveDial
    @Binding var showStyles: Bool
    @Binding var showPro: Bool
    var namespace: Namespace.ID
    var openSettings: () -> Void

    @State private var expanded: ControlKind?
    @State private var editing = false

    enum ControlKind: String, CaseIterable, Identifiable {
        case flash, live, night, timer, aspect, exposure, styles, format, resolution, lighting, macro, pro, panoDirection
        var id: String { rawValue }
        var pinnable: Bool { [.timer, .aspect, .format].contains(self) }
    }

    private var available: [ControlKind] {
        var list: [ControlKind] = []
        switch model.mode {
        case .photo:
            list = [.flash, .live, .night, .timer, .aspect, .exposure, .styles, .format]
            if model.info.photoResolutions.count > 1 { list.append(.resolution) }
            if model.info.supportsMacroControl { list.append(.macro) }
            list.append(.pro)
        case .portrait:
            list = [.flash, .night, .timer, .aspect, .exposure, .lighting, .styles, .pro]
        case .video, .cinematic, .slomo, .timelapse:
            list = [.timer, .exposure]
            if model.flashAvailable { list.insert(.flash, at: 0) }
            if model.mode == .video && model.info.supportsMacroControl { list.append(.macro) }
            list.append(.pro)
        case .pano:
            list = [.panoDirection, .exposure]
        }
        if model.nightSecondsAvailable == 0 { list.removeAll { $0 == .night } }
        return list
    }

    var body: some View {
        VStack(spacing: 12) {
            if let expanded {
                detail(for: expanded)
                    .transition(.asymmetric(insertion: .scale(scale: 0.9).combined(with: .opacity), removal: .opacity))
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 4), spacing: 14) {
                ForEach(available) { kind in
                    tile(kind)
                }
            }
            HStack {
                Button(editing ? String(localized: "Done") : String(localized: "Edit")) {
                    withAnimation(.snappy) { editing.toggle() }
                }
                .font(.system(size: 15, weight: .semibold))
                .buttonStyle(.glass)
                Spacer()
                Button {
                    close()
                    openSettings()
                } label: {
                    Image(systemName: "gearshape.fill").font(.system(size: 15, weight: .bold))
                }
                .buttonStyle(.glass)
                .accessibilityLabel(String(localized: "Settings"))
                Button {
                    close()
                } label: {
                    Image(systemName: "xmark").font(.system(size: 15, weight: .bold))
                }
                .buttonStyle(.glass)
                .accessibilityLabel(String(localized: "Close"))
            }
        }
        .padding(16)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 32, style: .continuous))
        .glassEffectID("controls", in: namespace)
        .animation(.spring(response: 0.38, dampingFraction: 0.85), value: expanded)
    }

    private func close() {
        withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) {
            isOpen = false
            expanded = nil
            editing = false
        }
    }

    // MARK: tiles

    private func tile(_ kind: ControlKind) -> some View {
        let state = tileState(kind)
        let pinned = model.settings.pinnedControls.contains(kind.rawValue)
        return Button {
            if editing {
                guard kind.pinnable else { return }
                if pinned { model.settings.pinnedControls.removeAll { $0 == kind.rawValue } }
                else { model.settings.pinnedControls.append(kind.rawValue) }
                Haptics.tick()
                return
            }
            act(kind)
        } label: {
            VStack(spacing: 6) {
                Image(systemName: state.symbol)
                    .font(.system(size: 19, weight: .semibold))
                    .symbolRenderingMode(.hierarchical)
                    .foregroundStyle(state.active ? Color.black : .white)
                    .frame(width: 52, height: 52)
                    .glassEffect(glass(tint: state.active ? .cameraYellow : nil), in: Circle())
                    .overlay(alignment: .topTrailing) {
                        if editing && kind.pinnable {
                            Image(systemName: pinned ? "minus.circle.fill" : "plus.circle.fill")
                                .font(.system(size: 17))
                                .foregroundStyle(.white, pinned ? Color.red : Color.green)
                                .offset(x: 4, y: -4)
                        }
                    }
                    .upright(model.orientation)
                Text(state.caption)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(.white.opacity(0.9))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
        }
        .buttonStyle(.plain)
        .opacity(editing && !kind.pinnable ? 0.4 : 1)
    }

    private func tileState(_ kind: ControlKind) -> (symbol: String, caption: String, active: Bool) {
        switch kind {
        case .flash: return (model.flash.symbol, String(localized: "Flash") + " · " + model.flash.title, model.flash == .on)
        case .live: return (model.livePhoto == .off ? "livephoto.slash" : "livephoto", String(localized: "Live") + " · " + model.livePhoto.title, model.livePhoto == .on)
        case .night: return ("moon.fill", String(localized: "Night") + " · " + model.nightSetting.title, model.nightActive)
        case .timer: return ("timer", model.timer == .off ? String(localized: "Timer") : model.timer.title, model.timer != .off)
        case .aspect: return ("aspectratio", model.aspect.title, model.aspect != .fourThree)
        case .exposure: return ("plusminus.circle", model.exposureBias == 0 ? String(localized: "Exposure") : String(format: "%+.1f", model.exposureBias), model.exposureBias != 0)
        case .styles: return ("camera.filters", model.style.style.title, !model.style.isIdentity)
        case .format: return ("photo.badge.checkmark", model.settings.photoFormat.title, false)
        case .resolution: return ("square.resize", model.photoResolution.badge, model.photoResolution != .standard)
        case .lighting: return (model.portraitLighting.symbol, model.portraitLighting.title, model.portraitLighting != .natural)
        case .macro: return ("camera.macro", String(localized: "Macro"), model.macroEnabled && model.settings.macroControl)
        case .pro: return ("slider.horizontal.3", String(localized: "Pro"), model.manual.isActive)
        case .panoDirection: return (model.panoDirection == .forward ? "arrow.right" : "arrow.left", String(localized: "Direction"), false)
        }
    }

    private func act(_ kind: ControlKind) {
        Haptics.tick()
        switch kind {
        case .flash, .live, .night, .timer, .aspect, .resolution, .lighting:
            expanded = expanded == kind ? nil : kind
        case .exposure:
            close()
            dial = .exposure
        case .styles:
            close()
            showStyles = true
        case .format:
            model.settings.photoFormat = model.settings.photoFormat == .heif ? .jpeg : .heif
        case .macro:
            model.settings.macroControl = true
            model.setMacro(!model.macroEnabled)
        case .pro:
            close()
            showPro = true
        case .panoDirection:
            model.togglePanoDirection()
        }
    }

    // MARK: details

    @ViewBuilder
    private func detail(for kind: ControlKind) -> some View {
        switch kind {
        case .flash:
            OptionRow(options: FlashMode.allCases, selected: model.flash, title: \.title) { model.setFlash($0) }
        case .live:
            OptionRow(options: LivePhotoMode.allCases, selected: model.livePhoto, title: \.title) { model.setLive($0) }
        case .night:
            OptionRow(options: NightModeSetting.allCases, selected: model.nightSetting, title: \.title) { model.setNight($0) }
        case .timer:
            OptionRow(options: TimerSetting.allCases, selected: model.timer, title: \.title) { model.setTimer($0) }
        case .aspect:
            OptionRow(options: CaptureAspect.allCases, selected: model.aspect, title: \.title) { model.setAspect($0) }
        case .resolution:
            OptionRow(options: model.info.photoResolutions, selected: model.photoResolution, title: \.badge) { model.setPhotoResolution($0) }
        case .lighting:
            ScrollView(.horizontal, showsIndicators: false) {
                OptionRow(options: PortraitLighting.allCases, selected: model.portraitLighting, title: \.title) { model.setPortraitLighting($0) }
            }
        default:
            EmptyView()
        }
    }
}

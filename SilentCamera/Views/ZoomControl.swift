import SwiftUI

/// Lens buttons (.5 · 1× · 2 · 4 …) that turn into the zoom dial when touched and held or
/// dragged, and the macro toggle that appears when the close-focus camera takes over.
struct ZoomControl: View {
    let model: CameraModel
    @State private var dialVisible = false
    @State private var dialValue: Double = 0
    @State private var hideTask: Task<Void, Never>?
    @Namespace private var ns

    var body: some View {
        GlassEffectContainer(spacing: 12) {
            ZStack {
                if dialVisible {
                    dial
                        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
                        .glassEffectID("zoom", in: ns)
                        .transition(.opacity)
                } else {
                    HStack(spacing: 10) {
                        if model.macroActive && model.settings.macroControl && model.mode != .cinematic {
                            GlassIconButton(symbol: "camera.macro", active: model.macroEnabled, size: 36,
                                            orientation: model.orientation, label: String(localized: "Macro")) {
                                model.setMacro(!model.macroEnabled)
                            }
                            .glassEffectID("macro", in: ns)
                            .transition(.scale.combined(with: .opacity))
                        }
                        stops
                            .glassEffectID("zoom", in: ns)
                    }
                }
            }
        }
        .animation(.spring(response: 0.38, dampingFraction: 0.86), value: dialVisible)
        .animation(.spring(response: 0.35, dampingFraction: 0.8), value: model.macroActive)
    }

    // MARK: stops

    private var activeStop: ZoomStop? {
        model.info.zoomStops.last { $0.displayFactor <= model.zoom + 0.01 }
    }

    private var stops: some View {
        HStack(spacing: 2) {
            ForEach(model.info.zoomStops) { stop in
                let isActive = activeStop == stop
                Button {
                    model.select(stop: stop)
                } label: {
                    Text(isActive ? activeLabel(stop) : stop.label)
                        .font(.system(size: isActive ? 13 : 12, weight: .bold, design: .rounded))
                        .monospacedDigit()
                        .foregroundStyle(isActive ? Color.cameraYellow : .white)
                        .frame(width: isActive ? 40 : 34, height: isActive ? 40 : 34)
                        .background(Circle().fill(.black.opacity(isActive ? 0.35 : 0.2)))
                        .upright(model.orientation)
                        .contentTransition(.numericText())
                }
                .buttonStyle(.plain)
                .simultaneousGesture(LongPressGesture(minimumDuration: 0.3).onEnded { _ in showDial() })
            }
        }
        .padding(4)
        .glassCapsule()
        .simultaneousGesture(
            DragGesture(minimumDistance: 12)
                .onChanged { g in
                    if !dialVisible { showDial() }
                    dialDrag(g.translation.width)
                }
                .onEnded { _ in scheduleHide() }
        )
        .animation(.snappy(duration: 0.22), value: activeStop)
    }

    private func activeLabel(_ stop: ZoomStop) -> String {
        let z = model.zoom
        if abs(z - stop.displayFactor) < 0.05 { return stop.label + "×" }
        return ZoomStop.format(z, compact: true) + "×"
    }

    // MARK: dial

    @State private var dragBase: Double?

    private var logRange: ClosedRange<Double> {
        let lo: Double = log2(Double(max(0.1, model.info.minDisplayZoom)))
        let hi: Double = log2(Double(max(model.info.minDisplayZoom + 0.1, model.info.maxDisplayZoom)))
        return lo...max(lo + 0.1, hi)
    }

    private var dial: some View {
        let binding = Binding<Double>(get: { log2(Double(max(0.1, model.zoom))) }, set: { (_: Double) in })
        let marks: [Double] = model.info.zoomStops.map { log2(Double($0.displayFactor)) }
        return RulerDial(
            value: binding,
            range: logRange,
            sensitivity: 0.008,
            majorMarks: marks,
            minorStep: 0.1,
            label: { (v: Double) -> String in ZoomStop.format(CGFloat(pow(2.0, v)), compact: false) + "×" },
            markLabel: { (v: Double) -> String? in ZoomStop.format(CGFloat(pow(2.0, v))) },
            onChanged: { (v: Double) in
                hideTask?.cancel()
                model.setZoom(CGFloat(pow(2.0, v)), animated: false)
            },
            onEnded: { scheduleHide() }
        )
        .padding(.horizontal, 8)
        .frame(height: 84)
    }

    private func dialDrag(_ dx: CGFloat) {
        if dragBase == nil { dragBase = log2(Double(model.zoom)) }
        let v = ((dragBase ?? 0) - Double(dx) * 0.008).clamped(logRange.lowerBound, logRange.upperBound)
        model.setZoom(CGFloat(pow(2, v)), animated: false)
    }

    private func showDial() {
        Haptics.tap()
        hideTask?.cancel()
        dialVisible = true
    }

    private func scheduleHide() {
        dragBase = nil
        hideTask?.cancel()
        hideTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.6))
            guard !Task.isCancelled else { return }
            dialVisible = false
        }
    }
}

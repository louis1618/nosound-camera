import SwiftUI

/// Photographic Styles: swipe through styles, fine-tune Tone/Colour on the pad and the
/// Palette slider. The viewfinder previews the style live (same renderer as the photo).
struct StylesPanel: View {
    let model: CameraModel
    @Binding var isOpen: Bool

    var body: some View {
        VStack(spacing: 14) {
            ScrollViewReader { proxy in
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(PhotoStyle.allCases) { style in
                            let selected = style == model.style.style
                            Button {
                                withAnimation(.snappy) { model.setStyle(style) }
                                Haptics.tick()
                            } label: {
                                VStack(spacing: 6) {
                                    Circle()
                                        .fill(LinearGradient(colors: style.swatch, startPoint: .topLeading, endPoint: .bottomTrailing))
                                        .frame(width: 38, height: 38)
                                        .overlay(Circle().strokeBorder(selected ? Color.cameraYellow : .white.opacity(0.3), lineWidth: selected ? 2.5 : 1))
                                    Text(style.title)
                                        .font(.system(size: 11, weight: selected ? .bold : .medium))
                                        .foregroundStyle(selected ? Color.cameraYellow : .white)
                                        .lineLimit(1)
                                }
                                .frame(width: 68)
                            }
                            .buttonStyle(.plain)
                            .id(style)
                        }
                    }
                    .padding(.horizontal, 12)
                    .scrollTargetLayout()
                }
                .scrollTargetBehavior(.viewAligned)
                .onAppear { proxy.scrollTo(model.style.style, anchor: .center) }
            }

            HStack(alignment: .center, spacing: 16) {
                StylePad(tone: Binding(get: { model.style.tone }, set: { model.style.tone = $0 }),
                         color: Binding(get: { model.style.color }, set: { model.style.color = $0 }))
                    .frame(width: 112, height: 112)
                VStack(alignment: .leading, spacing: 8) {
                    Text(String(localized: "Palette"))
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.8))
                    Slider(value: Binding(get: { model.style.intensity }, set: { model.style.intensity = $0 }), in: 0...1)
                        .tint(.cameraYellow)
                    HStack {
                        Button(String(localized: "Reset")) {
                            withAnimation(.snappy) {
                                model.style.tone = 0
                                model.style.color = 0
                                model.style.intensity = 1
                            }
                            Haptics.tap()
                        }
                        .buttonStyle(.glass)
                        Spacer()
                        Button(String(localized: "Done")) {
                            model.persistStyle()
                            withAnimation(.spring(response: 0.4, dampingFraction: 0.86)) { isOpen = false }
                        }
                        .buttonStyle(.glassProminent)
                        .tint(.cameraYellow)
                    }
                }
            }
            .padding(.horizontal, 12)
        }
        .padding(.vertical, 14)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 30, style: .continuous))
        .onDisappear { model.persistStyle() }
    }
}

/// Two-axis pad: vertical = Tone, horizontal = Colour, like the Camera styles pad.
struct StylePad: View {
    @Binding var tone: Double
    @Binding var color: Double

    var body: some View {
        GeometryReader { geo in
            let size = geo.size
            ZStack {
                Canvas { ctx, s in
                    for i in 0..<7 {
                        for j in 0..<7 {
                            let p = CGPoint(x: s.width * (CGFloat(i) + 0.5) / 7, y: s.height * (CGFloat(j) + 0.5) / 7)
                            ctx.fill(Path(ellipseIn: CGRect(x: p.x - 1.5, y: p.y - 1.5, width: 3, height: 3)),
                                     with: .color(.white.opacity(0.35)))
                        }
                    }
                }
                Circle()
                    .fill(Color.cameraYellow)
                    .frame(width: 18, height: 18)
                    .shadow(color: .black.opacity(0.3), radius: 3)
                    .position(x: (color + 1) / 2 * size.width, y: (1 - (tone + 1) / 2) * size.height)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { g in
                let x = (g.location.x / size.width).clamped(0, 1)
                let y = (g.location.y / size.height).clamped(0, 1)
                color = Double(x * 2 - 1)
                tone = Double((1 - y) * 2 - 1)
            })
        }
        .padding(6)
        .glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

/// Manual ("pro") controls: ISO, shutter speed, white balance and focus, each Auto or set.
struct ProPanel: View {
    let model: CameraModel
    @Binding var isOpen: Bool
    @State private var selected: Item = .iso

    enum Item: String, CaseIterable, Identifiable {
        case iso, shutter, wb, focus
        var id: String { rawValue }
        var title: String {
            switch self {
            case .iso: return "ISO"
            case .shutter: return String(localized: "Shutter")
            case .wb: return "WB"
            case .focus: return String(localized: "Focus")
            }
        }
    }

    var body: some View {
        VStack(spacing: 10) {
            HStack(spacing: 6) {
                ForEach(Item.allCases) { item in
                    Button {
                        Haptics.tick()
                        selected = item
                    } label: {
                        VStack(spacing: 2) {
                            Text(item.title).font(.system(size: 11, weight: .semibold))
                            Text(valueText(item)).font(.system(size: 13, weight: .bold, design: .rounded)).monospacedDigit()
                        }
                        .foregroundStyle(selected == item ? Color.black : (isManual(item) ? Color.cameraYellow : .white))
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                        .background {
                            if selected == item { RoundedRectangle(cornerRadius: 14).fill(Color.cameraYellow) }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            dial
            HStack {
                Button(String(localized: "Auto")) { setAuto(selected) }.buttonStyle(.glass)
                Button(String(localized: "Reset All")) { model.resetManual() }.buttonStyle(.glass)
                Spacer()
                Button(String(localized: "Done")) {
                    withAnimation(.spring(response: 0.4, dampingFraction: 0.86)) { isOpen = false }
                }
                .buttonStyle(.glassProminent)
                .tint(.cameraYellow)
            }
        }
        .padding(14)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 30, style: .continuous))
    }

    @ViewBuilder
    private var dial: some View {
        switch selected {
        case .iso: isoDial
        case .shutter: shutterDial
        case .wb: whiteBalanceDial
        case .focus: focusDial
        }
    }

    private var isoDial: some View {
        let r = model.info.isoRange
        let lo: Double = log2(Double(max(1, r.lowerBound)))
        let hi: Double = max(lo + 0.1, log2(Double(max(1, r.upperBound))))
        let auto: Float = model.controller.hub.lastISO.clamped(r.lowerBound, r.upperBound)
        let current: Double = Double(model.manual.iso ?? auto)
        let marks: [Double] = [50.0, 100, 200, 400, 800, 1600, 3200, 6400].map { log2($0) }
        let binding = Binding<Double>(get: { log2(max(1, current)) },
                                      set: { (v: Double) in model.setManualISO(Float(pow(2.0, v))) })
        return RulerDial(value: binding, range: lo...hi, sensitivity: 0.01, majorMarks: marks, minorStep: 1.0 / 3,
                         label: { (v: Double) -> String in String(format: "ISO %.0f", pow(2.0, v)) },
                         markLabel: { (v: Double) -> String? in String(format: "%.0f", pow(2.0, v)) })
    }

    private var shutterDial: some View {
        let r = model.info.exposureDurationRange
        let lo: Double = log2(max(1e-6, r.lowerBound))
        let hi: Double = max(lo + 0.1, log2(max(1e-6, r.upperBound)))
        let current: Double = model.manual.shutter ?? max(r.lowerBound, model.controller.hub.lastExposureSeconds)
        let stops: [Double] = [1.0 / 4000, 1.0 / 1000, 1.0 / 250, 1.0 / 60, 1.0 / 15, 1.0 / 4]
        let marks: [Double] = stops.map { log2($0) }
        let binding = Binding<Double>(get: { log2(max(1e-6, current)) },
                                      set: { (v: Double) in model.setManualShutter(pow(2.0, v)) })
        return RulerDial(value: binding, range: lo...hi, sensitivity: 0.012, majorMarks: marks, minorStep: 1.0 / 3,
                         label: { (v: Double) -> String in Self.shutterText(pow(2.0, v)) },
                         markLabel: { (v: Double) -> String? in Self.shutterText(pow(2.0, v)) })
    }

    private var whiteBalanceDial: some View {
        let current: Double = Double(model.manual.temperature ?? 5500)
        let binding = Binding<Double>(get: { current }, set: { (v: Double) in model.setManualTemperature(Float(v)) })
        let marks: [Double] = [3000, 4000, 5000, 6000, 7000]
        return RulerDial(value: binding, range: 2500...8000, sensitivity: 12, majorMarks: marks, minorStep: 250,
                         label: { (v: Double) -> String in String(format: "%.0fK", v) },
                         markLabel: { (v: Double) -> String? in String(format: "%.0f", v) })
    }

    private var focusDial: some View {
        let current: Double = Double(model.manual.lensPosition ?? 0.5)
        let binding = Binding<Double>(get: { current }, set: { (v: Double) in model.setManualFocus(Float(v)) })
        let marks: [Double] = [0, 0.25, 0.5, 0.75, 1]
        return RulerDial(value: binding, range: 0...1, sensitivity: 0.003, majorMarks: marks, minorStep: 0.05,
                         label: { (v: Double) -> String in v < 0.05 ? "∞" : String(format: "%.2f", v) },
                         markLabel: { (v: Double) -> String? in
                             if v == 0 { return "∞" }
                             if v == 1 { return String(localized: "Near") }
                             return nil
                         })
    }

    static func shutterText(_ s: Double) -> String {
        s >= 0.5 ? String(format: "%.1f\"", s) : "1/\(Int((1 / s).rounded()))"
    }

    private func isManual(_ item: Item) -> Bool {
        switch item {
        case .iso: return model.manual.iso != nil
        case .shutter: return model.manual.shutter != nil
        case .wb: return model.manual.temperature != nil
        case .focus: return model.manual.lensPosition != nil
        }
    }

    private func valueText(_ item: Item) -> String {
        switch item {
        case .iso: return model.manual.iso.map { String(format: "%.0f", $0) } ?? "A"
        case .shutter: return model.manual.shutter.map { Self.shutterText($0) } ?? "A"
        case .wb: return model.manual.temperature.map { String(format: "%.0fK", $0) } ?? "A"
        case .focus: return model.manual.lensPosition.map { String(format: "%.2f", $0) } ?? "A"
        }
    }

    private func setAuto(_ item: Item) {
        Haptics.tap()
        switch item {
        case .iso: model.setManualISO(nil)
        case .shutter: model.setManualShutter(nil)
        case .wb: model.setManualTemperature(nil)
        case .focus: model.setManualFocus(nil)
        }
    }
}

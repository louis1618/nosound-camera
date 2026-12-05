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
        case .iso:
            let r = model.info.isoRange
            RulerDial(value: Binding(get: { log2(Double(model.manual.iso ?? model.controller.hub.lastISO.clamped(r.lowerBound, r.upperBound))) },
                                     set: { model.setManualISO(Float(pow(2, $0))) }),
                      range: log2(Double(r.lowerBound))...log2(Double(r.upperBound)), sensitivity: 0.01,
                      majorMarks: [50, 100, 200, 400, 800, 1600, 3200, 6400].map { log2(Double($0)) }, minorStep: 1.0 / 3,
                      label: { String(format: "ISO %.0f", pow(2, $0)) }, markLabel: { String(format: "%.0f", pow(2, $0)) })
        case .shutter:
            let r = model.info.exposureDurationRange
            RulerDial(value: Binding(get: { log2(model.manual.shutter ?? max(r.lowerBound, model.controller.hub.lastExposureSeconds)) },
                                     set: { model.setManualShutter(pow(2, $0)) }),
                      range: log2(r.lowerBound)...log2(r.upperBound), sensitivity: 0.012,
                      majorMarks: [1.0 / 4000, 1.0 / 1000, 1.0 / 250, 1.0 / 60, 1.0 / 15, 1.0 / 4].map { log2($0) }, minorStep: 1.0 / 3,
                      label: { Self.shutterText(pow(2, $0)) }, markLabel: { Self.shutterText(pow(2, $0)) })
        case .wb:
            RulerDial(value: Binding(get: { Double(model.manual.temperature ?? 5500) }, set: { model.setManualTemperature(Float($0)) }),
                      range: 2500...8000, sensitivity: 12, majorMarks: [3000, 4000, 5000, 6000, 7000], minorStep: 250,
                      label: { String(format: "%.0fK", $0) }, markLabel: { String(format: "%.0f", $0) })
        case .focus:
            RulerDial(value: Binding(get: { Double(model.manual.lensPosition ?? 0.5) }, set: { model.setManualFocus(Float($0)) }),
                      range: 0...1, sensitivity: 0.003, majorMarks: [0, 0.25, 0.5, 0.75, 1], minorStep: 0.05,
                      label: { $0 < 0.05 ? "∞" : String(format: "%.2f", $0) },
                      markLabel: { $0 == 0 ? "∞" : $0 == 1 ? String(localized: "Near") : nil })
        }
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

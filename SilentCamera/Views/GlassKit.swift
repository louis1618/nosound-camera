import SwiftUI

// MARK: - Counter-rotation

/// Keeps glyphs upright when the phone is turned, like the system Camera (the interface
/// itself stays in portrait).
struct UprightModifier: ViewModifier {
    let orientation: PhysicalOrientation
    func body(content: Content) -> some View {
        content.rotationEffect(.degrees(orientation.uiRotationDegrees))
    }
}

extension View {
    func upright(_ orientation: PhysicalOrientation) -> some View {
        modifier(UprightModifier(orientation: orientation))
    }

    /// Standard circular Liquid Glass control used across the viewfinder.
    func glassCircle(size: CGFloat = 44, tint: Color? = nil, interactive: Bool = true) -> some View {
        frame(width: size, height: size)
            .contentShape(Circle())
            .glassEffect(glass(tint: tint, interactive: interactive), in: Circle())
    }

    func glassCapsule(tint: Color? = nil, interactive: Bool = true) -> some View {
        glassEffect(glass(tint: tint, interactive: interactive), in: Capsule())
    }
}

func glass(tint: Color? = nil, interactive: Bool = true, clear: Bool = false) -> Glass {
    var g: Glass = clear ? .clear : .regular
    if let tint { g = g.tint(tint) }
    return g.interactive(interactive)
}

// MARK: - Buttons

/// Icon button with a glass circle background, yellow when active.
struct GlassIconButton: View {
    let symbol: String
    var active = false
    var size: CGFloat = 44
    var orientation: PhysicalOrientation = .portrait
    var label: String? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: size * 0.4, weight: .semibold))
                .symbolRenderingMode(.hierarchical)
                .foregroundStyle(active ? Color.cameraYellow : .white)
                .contentTransition(.symbolEffect(.replace))
                .upright(orientation)
                .glassCircle(size: size)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label ?? symbol)
    }
}

/// Text badge in a capsule (e.g. "HEIF MAX", "4K · 30").
struct GlassBadge: View {
    let text: String
    var active = false
    var strikethrough = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(text)
                .font(.system(size: 13, weight: .semibold, design: .rounded))
                .strikethrough(strikethrough, color: .white)
                .foregroundStyle(active ? Color.cameraYellow : .white)
                .monospacedDigit()
                .padding(.horizontal, 12)
                .frame(height: 32)
                .contentTransition(.numericText())
                .glassCapsule()
        }
        .buttonStyle(.plain)
    }
}

extension Color {
    /// The system Camera's accent yellow.
    static let cameraYellow = Color(red: 1.0, green: 0.8, blue: 0.04)
    static let recordRed = Color(red: 1.0, green: 0.23, blue: 0.19)
}

// MARK: - Ruler dial

/// Arc-shaped ruler used for zoom, exposure, aperture, Night duration and pro controls,
/// modelled on the Camera app's dials: drag horizontally, ticks scroll under a fixed marker,
/// a haptic tick at every major mark.
struct RulerDial: View {
    @Binding var value: Double
    let range: ClosedRange<Double>
    /// Value units per point of drag.
    var sensitivity: Double = 0.01
    var majorMarks: [Double] = []
    var minorStep: Double = 0.1
    var label: (Double) -> String = { String(format: "%.1f", $0) }
    var markLabel: (Double) -> String? = { _ in nil }
    var tint: Color = .cameraYellow
    var onChanged: (Double) -> Void = { _ in }
    var onEnded: () -> Void = {}

    @State private var dragStart: Double?

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            ZStack(alignment: .top) {
                Canvas { ctx, size in
                    let center = CGPoint(x: size.width / 2, y: size.height * 2.2)
                    let radius = size.height * 2.2 - 14
                    let pointsPerUnit = 1 / sensitivity
                    var v = (range.lowerBound / minorStep).rounded(.down) * minorStep
                    while v <= range.upperBound + minorStep / 2 {
                        let dx = (v - value) * pointsPerUnit
                        if abs(dx) < Double(w) * 0.6 {
                            let angle = dx / Double(radius)
                            let isMajor = majorMarks.contains { abs($0 - v) < minorStep / 2 }
                            let len: CGFloat = isMajor ? 12 : 6
                            let p0 = CGPoint(x: center.x + CGFloat(sin(angle)) * radius, y: center.y - CGFloat(cos(angle)) * radius)
                            let p1 = CGPoint(x: center.x + CGFloat(sin(angle)) * (radius - len), y: center.y - CGFloat(cos(angle)) * (radius - len))
                            var path = Path()
                            path.move(to: p0)
                            path.addLine(to: p1)
                            let fade = max(0.15, 1 - abs(dx) / (Double(w) * 0.55))
                            ctx.stroke(path, with: .color(.white.opacity((isMajor ? 0.95 : 0.55) * fade)), lineWidth: isMajor ? 1.6 : 1)
                            if isMajor, let text = markLabel(v) {
                                let resolved = ctx.resolve(Text(text).font(.system(size: 11, weight: .semibold)).foregroundStyle(.white.opacity(fade)))
                                let lp = CGPoint(x: center.x + CGFloat(sin(angle)) * (radius - 24), y: center.y - CGFloat(cos(angle)) * (radius - 24))
                                ctx.draw(resolved, at: lp)
                            }
                        }
                        v += minorStep
                    }
                }
                // Fixed marker
                Capsule().fill(tint).frame(width: 2.5, height: 18).offset(y: 6)
                Text(label(value))
                    .font(.system(size: 13, weight: .bold, design: .rounded))
                    .monospacedDigit()
                    .foregroundStyle(tint)
                    .contentTransition(.numericText(value: value))
                    .offset(y: -18)
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { g in
                        if dragStart == nil { dragStart = value }
                        let new = ((dragStart ?? value) - Double(g.translation.width) * sensitivity).clamped(range.lowerBound, range.upperBound)
                        let crossed = majorMarks.contains { (value < $0) != (new < $0) }
                        if crossed { Haptics.tick() }
                        value = new
                        onChanged(new)
                    }
                    .onEnded { _ in
                        dragStart = nil
                        onEnded()
                    }
            )
        }
        .frame(height: 64)
    }
}

// MARK: - Glass panel row

/// Option row shown inside the controls panel (e.g. Timer: Off 3s 5s 10s).
struct OptionRow<T: Hashable>: View {
    let options: [T]
    let selected: T
    let title: (T) -> String
    let select: (T) -> Void

    var body: some View {
        HStack(spacing: 6) {
            ForEach(options, id: \.self) { option in
                Button {
                    select(option)
                } label: {
                    Text(title(option))
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(option == selected ? Color.black : .white)
                        .padding(.horizontal, 14)
                        .frame(height: 34)
                        .background {
                            if option == selected { Capsule().fill(Color.cameraYellow) }
                        }
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .glassCapsule()
    }
}

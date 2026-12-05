import SwiftUI

/// Lets SwiftUI overlays convert between view, device and metadata coordinates.
final class PreviewProxy {
    weak var container: PreviewContainerView?

    func devicePoint(for point: CGPoint) -> CGPoint {
        container?.devicePoint(for: point) ?? CGPoint(x: 0.5, y: 0.5)
    }

    func viewRect(forMetadata rect: CGRect, in size: CGSize) -> CGRect {
        if let layer = container?.previewLayer, layer.connection != nil {
            return layer.layerRectConverted(fromMetadataOutputRect: rect)
        }
        // Simulator / fallback: metadata space is landscape-right sensor space.
        return CGRect(x: (1 - rect.maxY) * size.width, y: rect.minX * size.height,
                      width: rect.height * size.width, height: rect.width * size.height)
    }
}

// MARK: - Grid & level

struct GridOverlay: View {
    var body: some View {
        Canvas { ctx, size in
            var p = Path()
            for i in 1...2 {
                let x = size.width * CGFloat(i) / 3
                let y = size.height * CGFloat(i) / 3
                p.move(to: CGPoint(x: x, y: 0)); p.addLine(to: CGPoint(x: x, y: size.height))
                p.move(to: CGPoint(x: 0, y: y)); p.addLine(to: CGPoint(x: size.width, y: y))
            }
            ctx.stroke(p, with: .color(.white.opacity(0.35)), lineWidth: 0.6)
        }
        .allowsHitTesting(false)
    }
}

/// The Camera "Level": a split line that snaps yellow when the horizon is level, and a
/// crosshair when shooting straight down.
struct LevelOverlay: View {
    let sample: MotionSample
    let orientation: PhysicalOrientation

    var body: some View {
        GeometryReader { geo in
            let c = CGPoint(x: geo.size.width / 2, y: geo.size.height / 2)
            if sample.isFlat {
                let off = CGPoint(x: sample.flatOffset.x * 160, y: -sample.flatOffset.y * 160)
                let level = abs(off.x) < 4 && abs(off.y) < 4
                ZStack {
                    crosshair(color: .white.opacity(0.7)).position(c)
                    crosshair(color: level ? .cameraYellow : .white).position(x: c.x + off.x, y: c.y + off.y)
                }
                .animation(.interactiveSpring, value: off)
                .sensoryFeedback(.impact(weight: .light), trigger: level) { _, new in new }
            } else if abs(sample.horizonDegrees) < 12 {
                let level = abs(sample.horizonDegrees) < 1
                let angle = Angle(degrees: -sample.horizonDegrees + orientation.uiRotationDegrees)
                HStack(spacing: level ? 0 : 10) {
                    Rectangle().frame(width: 36, height: 1.2)
                    Rectangle().frame(width: level ? 72 : 60, height: 1.2)
                        .rotationEffect(level ? .zero : .degrees(-sample.horizonDegrees))
                    Rectangle().frame(width: 36, height: 1.2)
                }
                .foregroundStyle(level ? Color.cameraYellow : .white)
                .rotationEffect(level ? .degrees(orientation.uiRotationDegrees) : angle + .degrees(sample.horizonDegrees))
                .position(c)
                .animation(.interactiveSpring, value: sample.horizonDegrees)
                .sensoryFeedback(.impact(weight: .light), trigger: level) { _, new in new }
            }
        }
        .allowsHitTesting(false)
    }

    private func crosshair(color: Color) -> some View {
        ZStack {
            Rectangle().frame(width: 22, height: 1.4)
            Rectangle().frame(width: 1.4, height: 22)
        }
        .foregroundStyle(color)
    }
}

// MARK: - Focus

/// Yellow focus square with the sun exposure slider (drag up/down to adjust).
struct FocusSquare: View {
    let indicator: CameraModel.FocusIndicator
    let bias: Float
    let range: ClosedRange<Float>
    let orientation: PhysicalOrientation

    @State private var appear = false

    var body: some View {
        HStack(alignment: .center, spacing: 6) {
            RoundedRectangle(cornerRadius: 2)
                .strokeBorder(Color.cameraYellow, lineWidth: 1.2)
                .overlay {
                    // Tick marks in the middle of each side.
                    ZStack {
                        Rectangle().frame(width: 1.2, height: 6).offset(y: -34)
                        Rectangle().frame(width: 1.2, height: 6).offset(y: 34)
                        Rectangle().frame(width: 6, height: 1.2).offset(x: -34)
                        Rectangle().frame(width: 6, height: 1.2).offset(x: 34)
                    }
                    .foregroundStyle(Color.cameraYellow)
                }
                .frame(width: 76, height: 76)
                .scaleEffect(appear ? 1 : 1.35)
            exposureSlider
        }
        .onAppear { withAnimation(.spring(response: 0.3, dampingFraction: 0.65)) { appear = true } }
        .allowsHitTesting(false)
    }

    private var exposureSlider: some View {
        let span = CGFloat(range.upperBound - range.lowerBound)
        let fraction = span > 0 ? CGFloat(bias - range.lowerBound) / span : 0.5
        return ZStack {
            Rectangle().fill(Color.cameraYellow.opacity(0.7)).frame(width: 1, height: 110)
            Image(systemName: "sun.max.fill")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(Color.cameraYellow)
                .background(Circle().fill(.black.opacity(0.001)).frame(width: 22, height: 22))
                .offset(y: (0.5 - fraction) * 100)
                .upright(orientation)
        }
        .frame(width: 22, height: 110)
    }
}

struct LockBadge: View {
    var body: some View {
        Text("AE/AF LOCK")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(.black)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(RoundedRectangle(cornerRadius: 4).fill(Color.cameraYellow))
            .transition(.scale.combined(with: .opacity))
    }
}

// MARK: - Faces & cinematic subjects

struct FaceBoxes: View {
    let rects: [CGRect]
    var body: some View {
        ForEach(Array(rects.enumerated()), id: \.offset) { _, r in
            RoundedRectangle(cornerRadius: 4)
                .strokeBorder(Color.cameraYellow.opacity(0.85), lineWidth: 1.2)
                .frame(width: r.width, height: r.height)
                .position(x: r.midX, y: r.midY)
                .animation(.interactiveSpring, value: r)
        }
        .allowsHitTesting(false)
    }
}

struct PlacedSubject: Identifiable {
    let subject: CinematicSubject
    let rect: CGRect
    var id: Int { subject.id }
}

struct CinematicBrackets: View {
    let subjects: [PlacedSubject]
    let onTap: (CinematicSubject) -> Void

    var body: some View {
        ForEach(subjects) { placed in
            let subject = placed.subject, rect = placed.rect
            let color: Color = subject.isFocused ? .cameraYellow : .white
            BracketShape()
                .stroke(color, style: StrokeStyle(lineWidth: subject.isStrong ? 2.4 : 1.4, lineCap: .round))
                .frame(width: rect.width, height: rect.height)
                .contentShape(Rectangle())
                .position(x: rect.midX, y: rect.midY)
                .onTapGesture { onTap(subject) }
                .animation(.interactiveSpring, value: rect)
        }
    }
}

struct BracketShape: Shape {
    func path(in r: CGRect) -> Path {
        var p = Path()
        let l = min(r.width, r.height) * 0.22
        for (corner, dx, dy) in [(CGPoint(x: r.minX, y: r.minY), 1.0, 1.0), (CGPoint(x: r.maxX, y: r.minY), -1.0, 1.0),
                                 (CGPoint(x: r.minX, y: r.maxY), 1.0, -1.0), (CGPoint(x: r.maxX, y: r.maxY), -1.0, -1.0)] {
            p.move(to: CGPoint(x: corner.x + l * dx, y: corner.y))
            p.addLine(to: corner)
            p.addLine(to: CGPoint(x: corner.x, y: corner.y + l * dy))
        }
        return p
    }
}

// MARK: - Panorama guide

struct PanoramaGuide: View {
    let running: Bool
    let progress: PanoramaEngine.Progress?
    let direction: PanoramaEngine.Direction
    let orientation: PhysicalOrientation
    let onToggleDirection: () -> Void

    var body: some View {
        GeometryReader { geo in
            let bandHeight: CGFloat = 120
            let width = geo.size.width - 32
            let fraction = CGFloat(progress?.fraction ?? 0)
            let arrowX = direction == .forward ? 16 + width * fraction : 16 + width * (1 - fraction)
            ZStack {
                // Track
                RoundedRectangle(cornerRadius: 8)
                    .fill(.black.opacity(0.35))
                    .frame(width: width, height: bandHeight)
                    .overlay(alignment: direction == .forward ? .leading : .trailing) {
                        if let preview = progress?.preview {
                            Image(uiImage: preview)
                                .resizable()
                                .scaledToFill()
                                .frame(width: max(1, width * fraction), height: bandHeight)
                                .clipped()
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                Rectangle().fill(Color.cameraYellow).frame(width: width, height: 1)
                // Arrow
                Button(action: onToggleDirection) {
                    Image(systemName: direction == .forward ? "arrow.right" : "arrow.left")
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(.black)
                        .frame(width: 44, height: 44)
                        .glassEffect(glass(tint: .white), in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(running)
                .position(x: arrowX, y: geo.size.height / 2 + CGFloat(progress?.drift ?? 0) * bandHeight)
                .animation(.interactiveSpring, value: arrowX)
                // Instructions
                Text(instruction)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .glassCapsule(interactive: false)
                    .position(x: geo.size.width / 2, y: geo.size.height / 2 + bandHeight / 2 + 34)
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
    }

    private var instruction: String {
        if !running { return String(localized: "Tap the arrow to change direction.") }
        if progress?.tooFast == true { return String(localized: "Slow down") }
        if abs(progress?.drift ?? 0) > 0.08 { return String(localized: "Keep the arrow on the center line.") }
        return String(localized: "Move continuously when taking a panorama.")
    }
}

// MARK: - Misc

struct CountdownOverlay: View {
    let value: Int
    let orientation: PhysicalOrientation
    var body: some View {
        Text("\(value)")
            .font(.system(size: 120, weight: .thin, design: .rounded))
            .foregroundStyle(.white)
            .shadow(color: .black.opacity(0.4), radius: 10)
            .contentTransition(.numericText(countsDown: true))
            .upright(orientation)
            .allowsHitTesting(false)
    }
}

struct NightHoldOverlay: View {
    let progress: Double
    let seconds: Int
    var body: some View {
        VStack(spacing: 8) {
            Text(String(localized: "Hold still"))
                .font(.system(size: 17, weight: .semibold))
            Text("\(max(0, Int((1 - progress) * Double(seconds) + 0.99)))")
                .font(.system(size: 34, weight: .medium, design: .rounded))
                .monospacedDigit()
                .contentTransition(.numericText(countsDown: true))
        }
        .foregroundStyle(Color.cameraYellow)
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .allowsHitTesting(false)
    }
}

struct ToastView: View {
    let toast: CameraToast
    var body: some View {
        HStack(spacing: 8) {
            if let symbol = toast.symbol { Image(systemName: symbol) }
            Text(toast.text).lineLimit(2)
        }
        .font(.system(size: 14, weight: .semibold))
        .foregroundStyle(toast.isWarning ? Color.cameraYellow : .white)
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .glassCapsule(interactive: false)
        .transition(.move(edge: .top).combined(with: .opacity))
    }
}

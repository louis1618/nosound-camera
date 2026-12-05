import SwiftUI

/// The shutter. Tap to capture; in Photo mode hold for QuickTake video (slide right to
/// lock it) or slide left for a burst — the same gestures as the system Camera.
struct ShutterButton: View {
    let model: CameraModel

    @State private var pressed = false
    @State private var holdTask: Task<Void, Never>?
    @State private var holdFired = false
    @State private var bursting = false
    @State private var dragX: CGFloat = 0

    private let size: CGFloat = 80

    var body: some View {
        ZStack {
            // Lock target for QuickTake.
            if model.quickTake == .holding {
                Circle()
                    .strokeBorder(.white.opacity(0.7), lineWidth: 2)
                    .frame(width: 44, height: 44)
                    .overlay(Image(systemName: "lock.fill").font(.system(size: 16, weight: .semibold)).foregroundStyle(.white))
                    .offset(x: 110)
                    .transition(.scale.combined(with: .opacity))
                Capsule()
                    .fill(.white.opacity(0.25))
                    .frame(width: 110, height: 4)
                    .offset(x: 55)
                    .transition(.opacity)
            }
            if model.burstCount > 0 {
                Text("\(model.burstCount)")
                    .font(.system(size: 22, weight: .semibold, design: .rounded))
                    .monospacedDigit()
                    .foregroundStyle(.white)
                    .frame(width: size, height: size)
                    .background(Circle().fill(.white.opacity(0.25)))
                    .offset(x: min(0, dragX))
                    .transition(.scale)
            }
            shutterBody
                .offset(x: model.quickTake == .holding ? max(0, min(dragX, 110)) : 0)
        }
        .frame(width: size, height: size)
        .sensoryFeedback(.impact(weight: .light), trigger: model.quickTake == .locked)
        .accessibilityLabel(accessibilityTitle)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { model.shutterTapped() }
    }

    private var accessibilityTitle: String {
        if model.isRecording { return String(localized: "Stop Recording") }
        return model.mode.isMovie ? String(localized: "Record") : String(localized: "Take Picture")
    }

    private var shutterBody: some View {
        ZStack {
            Circle()
                .fill(.clear)
                .glassEffect(.clear.interactive(), in: Circle())
            Circle()
                .strokeBorder(.white, lineWidth: 4.5)
            inner
        }
        .frame(width: size, height: size)
        .contentShape(Circle())
        .gesture(gesture)
    }

    @ViewBuilder
    private var inner: some View {
        let recording = model.isRecording || model.panoRunning || model.countdown != nil
        let red = model.mode.isMovie || model.quickTake != .idle || model.panoRunning
        ZStack {
            if let progress = model.nightProgress {
                Circle()
                    .trim(from: 0, to: progress)
                    .stroke(Color.cameraYellow, style: StrokeStyle(lineWidth: 4, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                    .frame(width: size - 18, height: size - 18)
                RoundedRectangle(cornerRadius: 5).fill(.white).frame(width: 24, height: 24)
            } else {
                RoundedRectangle(cornerRadius: recording ? 7 : (size - 14) / 2, style: .continuous)
                    .fill(red ? Color.recordRed : .white)
                    .frame(width: recording ? 32 : size - 14, height: recording ? 32 : size - 14)
                    .scaleEffect(pressed && !recording ? 0.88 : 1)
                if model.nightActive && !recording && model.mode.isStill {
                    Image(systemName: "moon.fill")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(.black.opacity(0.75))
                        .upright(model.orientation)
                }
            }
        }
        .animation(.spring(response: 0.3, dampingFraction: 0.75), value: recording)
        .animation(.spring(response: 0.2, dampingFraction: 0.7), value: pressed)
    }

    private var gesture: some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { g in
                if !pressed {
                    pressed = true
                    holdFired = false
                    dragX = 0
                    if model.mode == .photo && !model.isRecording {
                        holdTask = Task { @MainActor in
                            try? await Task.sleep(for: .milliseconds(380))
                            guard !Task.isCancelled, pressed, !bursting else { return }
                            holdFired = true
                            withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { model.beginQuickTake() }
                        }
                    }
                }
                dragX = g.translation.width
                if model.mode == .photo && !holdFired && !bursting && g.translation.width < -36 && !model.isRecording {
                    holdTask?.cancel()
                    bursting = true
                    holdFired = true
                    model.startBurst()
                }
                if model.quickTake == .holding && g.translation.width > 100 {
                    model.lockQuickTake()
                }
            }
            .onEnded { _ in
                holdTask?.cancel()
                pressed = false
                withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { dragX = 0 }
                if bursting {
                    bursting = false
                    model.stopBurst()
                } else if holdFired {
                    if model.quickTake == .holding { model.endQuickTake() }
                } else {
                    model.shutterTapped()
                }
                holdFired = false
            }
    }
}

import SwiftUI

/// iOS 26-style mode picker: a compact "Video · Photo" glass capsule that expands to every
/// mode while you swipe through it, then settles back.
struct ModeSwitcher: View {
    let model: CameraModel
    @State private var expanded = false
    @State private var collapseTask: Task<Void, Never>?
    @Namespace private var ns

    private var visibleModes: [CaptureMode] {
        if expanded { return CaptureMode.allCases }
        switch model.mode {
        case .video, .photo: return [.video, .photo]
        case .timelapse, .slomo, .cinematic: return [model.mode, .photo]
        case .portrait, .pano: return [.video, model.mode]
        }
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 2) {
                    ForEach(visibleModes) { mode in
                        let selected = mode == model.mode
                        Button {
                            model.select(mode: mode)
                            keepExpandedBriefly()
                        } label: {
                            Text(mode.title)
                                .font(.system(size: 14, weight: selected ? .bold : .semibold))
                                .foregroundStyle(selected ? Color.cameraYellow : .white.opacity(0.92))
                                .padding(.horizontal, 14)
                                .frame(height: 36)
                                .background {
                                    if selected {
                                        Capsule().fill(.white.opacity(0.16))
                                            .matchedGeometryEffect(id: "selection", in: ns)
                                    }
                                }
                        }
                        .buttonStyle(.plain)
                        .id(mode)
                    }
                }
                .padding(4)
            }
            .scrollDisabled(!expanded)
            .fixedSize(horizontal: !expanded, vertical: false)
            .frame(maxWidth: expanded ? .infinity : nil)
            .glassCapsule()
            .onChange(of: model.mode) { _, m in
                withAnimation(.smooth) { proxy.scrollTo(m, anchor: .center) }
            }
            .onChange(of: expanded) { _, _ in
                proxy.scrollTo(model.mode, anchor: .center)
            }
        }
        .simultaneousGesture(
            DragGesture(minimumDistance: 14)
                .onEnded { g in
                    keepExpandedBriefly()
                    step(g.translation.width < 0 ? 1 : -1)
                }
        )
        .animation(.spring(response: 0.4, dampingFraction: 0.85), value: expanded)
        .animation(.spring(response: 0.35, dampingFraction: 0.8), value: model.mode)
        .disabled(model.isRecording || model.panoRunning)
        .opacity(model.isRecording ? 0 : 1)
    }

    private func step(_ delta: Int) {
        let all = CaptureMode.allCases
        guard let i = all.firstIndex(of: model.mode) else { return }
        let j = (i + delta).clamped(0, all.count - 1)
        model.select(mode: all[j])
    }

    private func keepExpandedBriefly() {
        expanded = true
        collapseTask?.cancel()
        collapseTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.8))
            guard !Task.isCancelled else { return }
            expanded = false
        }
    }
}

extension CameraModel {
    /// Swipe on the viewfinder: next/previous mode.
    func stepMode(_ delta: Int) {
        let all = CaptureMode.allCases
        guard let i = all.firstIndex(of: mode) else { return }
        let j = (i + delta).clamped(0, all.count - 1)
        select(mode: all[j])
    }
}

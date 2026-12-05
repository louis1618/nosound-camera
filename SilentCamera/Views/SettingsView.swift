import AVFoundation
import SwiftUI

/// The app's equivalent of Settings › Camera, plus the silent-capture engine status.
struct SettingsView: View {
    let model: CameraModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        @Bindable var s = model.settings
        NavigationStack {
            Form {
                Section {
                    LabeledContent(String(localized: "Shutter Sound"), value: String(localized: "Off — always"))
                    LabeledContent(String(localized: "Still Engine"), value: model.stillEngineKind.title)
                    Picker(String(localized: "Engine"), selection: $s.stillEnginePreference) {
                        ForEach(StillEnginePreference.allCases) { Text($0.title).tag($0) }
                    }
                } header: {
                    Text(String(localized: "Silent Capture"))
                } footer: {
                    Text(model.systemEngineAvailable
                         ? String(localized: "In this region iOS lets apps suppress the shutter sound, so the full system photo pipeline (Deep Fusion, Smart HDR, 24/48 MP, ProRAW) is used with the sound muted.")
                         : String(localized: "In this region (for example Korea or Japan) iOS does not allow apps to mute the system shutter, so photos are made by the Silent Frame Engine from full-resolution sensor frames with multi-frame noise reduction. Videos never make a sound in any region."))
                }

                Section(String(localized: "Formats")) {
                    Picker(String(localized: "Photo Format"), selection: $s.photoFormat) {
                        Text(String(localized: "High Efficiency (HEIF)")).tag(PhotoFileFormat.heif)
                        Text(String(localized: "Most Compatible (JPEG)")).tag(PhotoFileFormat.jpeg)
                    }
                    Picker(String(localized: "Video Format"), selection: $s.videoCodec) {
                        ForEach(VideoCodecChoice.allCases) { Text($0.title).tag($0) }
                    }
                    if model.info.photoResolutions.count > 1 {
                        Toggle(String(localized: "Resolution Control"), isOn: $s.photoResolutionControl)
                        Picker(String(localized: "Default Resolution"), selection: $s.preferredPhotoResolution) {
                            ForEach(model.info.photoResolutions) { Text($0.badge).tag($0) }
                        }
                    }
                }

                Section(String(localized: "Record Video")) {
                    Picker(String(localized: "Resolution"), selection: $s.videoResolution) {
                        ForEach(model.info.videoResolutions.isEmpty ? VideoResolution.allCases : model.info.videoResolutions) {
                            Text($0.title).tag($0)
                        }
                    }
                    Picker(String(localized: "Frame Rate"), selection: $s.videoFrameRate) {
                        ForEach(model.info.frameRates.isEmpty ? [24, 25, 30, 60] : model.info.frameRates, id: \.self) {
                            Text("\($0) fps").tag($0)
                        }
                    }
                    Toggle(String(localized: "HDR Video"), isOn: $s.hdrVideo)
                    Toggle(String(localized: "Enhanced Stabilization"), isOn: $s.enhancedStabilization)
                    Toggle(String(localized: "Action Mode"), isOn: $s.actionMode)
                    Toggle(String(localized: "Lock Camera"), isOn: $s.lockCameraWhileRecording)
                    Toggle(String(localized: "Stereo Audio"), isOn: $s.stereoAudio)
                    Toggle(String(localized: "Wind Noise Reduction"), isOn: $s.windNoiseReduction)
                }

                Section(String(localized: "Record Slo-mo")) {
                    Picker(String(localized: "Slo-mo"), selection: Binding(
                        get: { "\(s.slomoResolution.rawValue)-\(s.slomoFrameRate)" },
                        set: { v in
                            let parts = v.split(separator: "-")
                            if parts.count == 2, let r = VideoResolution(rawValue: String(parts[0])), let f = Int(parts[1]) {
                                s.slomoResolution = r; s.slomoFrameRate = f
                            }
                        })) {
                        ForEach(model.info.slomoOptions, id: \.self) { o in
                            Text("\(o.resolution.title) · \(o.fps) fps").tag("\(o.resolution.rawValue)-\(o.fps)")
                        }
                    }
                }

                Section(String(localized: "Record Cinematic")) {
                    Picker(String(localized: "Resolution"), selection: $s.cinematicResolution) {
                        Text("1080p").tag(VideoResolution.hd1080)
                        Text("4K").tag(VideoResolution.uhd4K)
                    }
                }

                Section(String(localized: "Composition")) {
                    Toggle(String(localized: "Grid"), isOn: $s.showGrid)
                    Toggle(String(localized: "Level"), isOn: $s.showLevel)
                    Toggle(String(localized: "Mirror Front Camera"), isOn: $s.mirrorFrontCamera)
                    Toggle(String(localized: "Lens Correction"), isOn: $s.lensCorrection)
                    Toggle(String(localized: "Macro Control"), isOn: $s.macroControl)
                }

                Section(String(localized: "Photo Capture")) {
                    Toggle(String(localized: "Prioritize Faster Shooting"), isOn: $s.prioritizeFasterShooting)
                    Toggle(String(localized: "Use Volume Up for Burst"), isOn: $s.volumeUpForBurst)
                    Toggle(String(localized: "Lens Cleaning Hints"), isOn: $s.lensSmudgeHints)
                    Toggle(String(localized: "Location"), isOn: $s.locationTags)
                    Toggle(String(localized: "Haptics"), isOn: $s.captureHaptics)
                }

                Section(String(localized: "Preserve Settings")) {
                    Toggle(String(localized: "Camera Mode"), isOn: $s.preserveMode)
                    Toggle(String(localized: "Creative Controls"), isOn: $s.preserveCreativeControls)
                    Toggle(String(localized: "Exposure Adjustment"), isOn: $s.preserveExposure)
                    Toggle(String(localized: "Live Photo"), isOn: $s.preserveLivePhoto)
                }

                Section {
                    LabeledContent(String(localized: "Device"), value: DeviceModel.identifier)
                    LabeledContent(String(localized: "Version"),
                                   value: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0")
                }
            }
            .navigationTitle(String(localized: "Camera Settings"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "Done")) { dismiss() }
                }
            }
        }
        .onChange(of: s.captureHaptics) { _, v in Haptics.captureEnabled = v }
        .onChange(of: s.locationTags) { _, v in v ? model.location.start() : model.location.stop() }
        .onDisappear { model.reconfigure(blur: false) }
    }
}

struct PermissionView: View {
    var body: some View {
        VStack(spacing: 18) {
            Image(systemName: "camera.fill")
                .font(.system(size: 44))
                .foregroundStyle(.white)
                .frame(width: 96, height: 96)
                .glassEffect(.regular, in: Circle())
            Text(String(localized: "Camera Access Needed"))
                .font(.title2.bold())
            Text(String(localized: "Allow camera access in Settings to take silent photos and videos."))
                .multilineTextAlignment(.center)
                .foregroundStyle(.secondary)
                .padding(.horizontal, 32)
            Button(String(localized: "Open Settings")) {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            }
            .buttonStyle(.glassProminent)
            .tint(.cameraYellow)
            .controlSize(.large)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(.black)
    }
}

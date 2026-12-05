import AVFoundation
import CoreImage
import CoreLocation
import UIKit

/// Records every kind of movie (video, slo-mo, time-lapse, cinematic, QuickTake) with
/// `AVAssetWriter` from the video/audio data outputs. `AVCaptureMovieFileOutput` is never
/// used, so iOS has no recording start/stop sound to play — in any region, with the
/// ring/silent switch in any position.
final class MovieRecorder {
    enum Kind { case video, slomo, timelapse, cinematic, quickTake }

    struct Configuration {
        var kind: Kind = .video
        var codec: AVVideoCodecType = .hevc
        var orientation: PhysicalOrientation = .portrait
        var position: CameraPosition = .back
        var mirror = false
        var includeAudio = true
        var location: CLLocation?
        var frameRate = 30
        /// Pixel size the movie is written at; nil keeps the camera's frame size.
        var outputSize: CGSize?
    }

    enum State { case idle, starting, recording, paused, finishing }

    private let hub: FrameHub
    private let videoSettingsProvider: (AVVideoCodecType) -> [String: Any]?
    private let audioSettingsProvider: () -> [String: Any]?
    private let queue = DispatchQueue(label: "movie.writer", qos: .userInitiated)

    private var config = Configuration()
    private var writer: AVAssetWriter?
    private var videoInput: AVAssetWriterInput?
    private var audioInput: AVAssetWriterInput?
    private var adaptor: AVAssetWriterInputPixelBufferAdaptor?
    private var url: URL?
    private var videoTap: UUID?
    private var audioTap: UUID?

    private(set) var state: State = .idle
    private var sessionStart: CMTime = .invalid
    private var lastVideoPTS: CMTime = .invalid
    private var lastWrittenPTS: CMTime = .zero
    /// Accumulated duration removed by pauses.
    private var pauseOffset: CMTime = .zero
    private var resumePending = false
    private var frameDuration = CMTime(value: 1, timescale: 30)

    // Time-lapse
    private var lapseInterval: Double = 0.5
    private var lapseNextCapture: CMTime = .invalid
    private var lapseFrames: Int64 = 0
    private var lapseThreshold: Int64 = 600

    // QuickTake scaling
    private var scalePool: CVPixelBufferPool?
    private static let ciContext = CIContext(options: [.cacheIntermediates: false])

    private var completion: ((Result<URL, Error>) -> Void)?
    private let stateLock = NSLock()
    private var _duration: Double = 0

    /// Seconds of *recorded* time (time-lapse: real elapsed time).
    var duration: Double {
        stateLock.lock(); defer { stateLock.unlock() }
        return _duration
    }

    init(hub: FrameHub,
         videoSettings: @escaping (AVVideoCodecType) -> [String: Any]?,
         audioSettings: @escaping () -> [String: Any]?) {
        self.hub = hub
        self.videoSettingsProvider = videoSettings
        self.audioSettingsProvider = audioSettings
    }

    // MARK: control

    func start(_ configuration: Configuration) {
        queue.async { [self] in
            guard state == .idle else { return }
            config = configuration
            state = .starting
            sessionStart = .invalid
            lastVideoPTS = .invalid
            pauseOffset = .zero
            resumePending = false
            frameDuration = CMTime(value: 1, timescale: CMTimeScale(max(1, configuration.frameRate)))
            lapseInterval = 0.5
            lapseNextCapture = .invalid
            lapseFrames = 0
            lapseThreshold = 600
            scalePool = nil
            setDuration(0)
            url = ImageEncoder.temporaryURL(ext: "mov")
            videoTap = hub.addVideoTap { [weak self] sb in self?.receiveVideo(sb) }
            if configuration.includeAudio && configuration.kind != .timelapse {
                audioTap = hub.addAudioTap { [weak self] sb in self?.receiveAudio(sb) }
            }
        }
    }

    func pause() {
        queue.async { [self] in
            guard state == .recording else { return }
            state = .paused
        }
    }

    func resume() {
        queue.async { [self] in
            guard state == .paused else { return }
            resumePending = true
            state = .recording
        }
    }

    func stop(_ completion: @escaping (Result<URL, Error>) -> Void) {
        queue.async { [self] in
            hub.removeTap(videoTap); videoTap = nil
            hub.removeTap(audioTap); audioTap = nil
            guard let writer, writer.status == .writing, sessionStart.isValid else {
                cleanup()
                DispatchQueue.main.async { completion(.failure(CaptureError.writerFailed(String(localized: "The recording was too short.")))) }
                return
            }
            state = .finishing
            videoInput?.markAsFinished()
            audioInput?.markAsFinished()
            writer.endSession(atSourceTime: lastWrittenPTS)
            let url = self.url
            let kind = config.kind
            writer.finishWriting { [weak self] in
                guard let self else { return }
                self.queue.async {
                    let status = writer.status
                    let error = writer.error
                    self.cleanup()
                    guard status == .completed, let url else {
                        DispatchQueue.main.async { completion(.failure(error ?? CaptureError.writerFailed("Writer failed"))) }
                        return
                    }
                    if kind == .timelapse {
                        TimeLapseCompressor.fit(url) { result in DispatchQueue.main.async { completion(result) } }
                    } else {
                        DispatchQueue.main.async { completion(.success(url)) }
                    }
                }
            }
        }
    }

    private func cleanup() {
        writer = nil
        videoInput = nil
        audioInput = nil
        adaptor = nil
        scalePool = nil
        state = .idle
    }

    private func setDuration(_ d: Double) {
        stateLock.lock(); _duration = d; stateLock.unlock()
    }

    // MARK: samples (called on capture queues)

    private func receiveVideo(_ sb: CMSampleBuffer) {
        queue.async { [self] in handleVideo(sb) }
    }

    private func receiveAudio(_ sb: CMSampleBuffer) {
        queue.async { [self] in handleAudio(sb) }
    }

    private func handleVideo(_ sb: CMSampleBuffer) {
        let pts = CMSampleBufferGetPresentationTimeStamp(sb)
        switch state {
        case .starting:
            guard setUpWriter(firstFrame: sb) else { return }
            state = .recording
            sessionStart = pts
            if config.kind == .timelapse {
                writer?.startSession(atSourceTime: .zero)
            } else {
                writer?.startSession(atSourceTime: pts)
            }
            appendVideo(sb, pts: pts)
        case .recording:
            if resumePending {
                resumePending = false
                if lastVideoPTS.isValid {
                    let gap = CMTimeSubtract(CMTimeSubtract(pts, lastVideoPTS), frameDuration)
                    if gap > .zero { pauseOffset = CMTimeAdd(pauseOffset, gap) }
                }
            }
            appendVideo(sb, pts: pts)
        case .paused, .idle, .finishing:
            return
        }
    }

    private func appendVideo(_ sb: CMSampleBuffer, pts: CMTime) {
        guard let videoInput, videoInput.isReadyForMoreMediaData, let pixelBuffer = CMSampleBufferGetImageBuffer(sb) else {
            lastVideoPTS = pts
            return
        }
        if config.kind == .timelapse {
            // Keep one frame every `lapseInterval` seconds, write them back-to-back at 30 fps.
            if lapseNextCapture.isValid && pts < lapseNextCapture { return }
            lapseNextCapture = CMTimeAdd(pts, CMTime(seconds: lapseInterval, preferredTimescale: 600))
            let outPTS = CMTime(value: lapseFrames, timescale: 30)
            if adaptor?.append(pixelBuffer, withPresentationTime: outPTS) == true {
                lapseFrames += 1
                lastWrittenPTS = CMTime(value: lapseFrames, timescale: 30)
                if lapseFrames >= lapseThreshold {
                    // Halve the capture rate as the recording grows to keep files bounded.
                    lapseInterval *= 2
                    lapseThreshold += 600
                }
            }
            setDuration(CMTimeSubtract(pts, sessionStart).secondsValue)
            lastVideoPTS = pts
            return
        }

        let adjusted = CMTimeSubtract(pts, pauseOffset)
        var ok = false
        if let size = config.outputSize, let scaled = scale(pixelBuffer, to: size) {
            ok = adaptor?.append(scaled, withPresentationTime: adjusted) ?? false
        } else if pauseOffset == .zero {
            ok = videoInput.append(sb)
        } else {
            ok = adaptor?.append(pixelBuffer, withPresentationTime: adjusted) ?? false
        }
        if ok {
            lastWrittenPTS = CMTimeAdd(adjusted, frameDuration)
            setDuration(CMTimeSubtract(adjusted, sessionStart).secondsValue)
        }
        lastVideoPTS = pts
    }

    private func handleAudio(_ sb: CMSampleBuffer) {
        guard state == .recording, sessionStart.isValid, let audioInput, audioInput.isReadyForMoreMediaData else { return }
        let pts = CMSampleBufferGetPresentationTimeStamp(sb)
        guard pts >= sessionStart else { return }
        if resumePending { return }
        if pauseOffset == .zero {
            audioInput.append(sb)
        } else if let retimed = PixelBufferUtils.retimed(sb, offset: CMTimeMultiply(pauseOffset, multiplier: -1)) {
            if CMSampleBufferGetPresentationTimeStamp(retimed) >= sessionStart { audioInput.append(retimed) }
        }
    }

    // MARK: writer

    private func setUpWriter(firstFrame sb: CMSampleBuffer) -> Bool {
        guard let url, let format = CMSampleBufferGetFormatDescription(sb) else { return false }
        let dims = CMVideoFormatDescriptionGetDimensions(format)
        do {
            let writer = try AVAssetWriter(outputURL: url, fileType: .mov)
            writer.shouldOptimizeForNetworkUse = false
            writer.metadata = Self.metadata(location: config.location)
            if config.kind == .slomo || config.frameRate > 60 {
                writer.movieTimeScale = 600 * 4
            }

            let width = config.outputSize.map { Int($0.width) } ?? Int(dims.width)
            let height = config.outputSize.map { Int($0.height) } ?? Int(dims.height)
            var settings: [String: Any]
            if config.outputSize == nil, config.kind != .timelapse, let recommended = videoSettingsProvider(config.codec) {
                settings = recommended
            } else {
                settings = Self.manualVideoSettings(codec: config.codec, width: width, height: height,
                                                    frameRate: config.kind == .timelapse ? 30 : config.frameRate)
            }
            if settings[AVVideoWidthKey] == nil {
                settings[AVVideoWidthKey] = width
                settings[AVVideoHeightKey] = height
            }
            let video = AVAssetWriterInput(mediaType: .video, outputSettings: settings, sourceFormatHint: config.outputSize == nil ? format : nil)
            video.expectsMediaDataInRealTime = true
            video.transform = MovieGeometry.transform(angle: config.orientation.videoRotationAngle(for: config.position),
                                                      mirror: config.mirror)
            if config.kind == .slomo || config.frameRate > 60 {
                video.mediaTimeScale = CMTimeScale(config.frameRate * 100)
            }
            guard writer.canAdd(video) else { return false }
            writer.add(video)
            let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: video, sourcePixelBufferAttributes: nil)

            var audio: AVAssetWriterInput?
            if audioTap != nil {
                let a = AVAssetWriterInput(mediaType: .audio, outputSettings: audioSettingsProvider() ?? Self.defaultAudioSettings)
                a.expectsMediaDataInRealTime = true
                if writer.canAdd(a) { writer.add(a); audio = a }
            }
            guard writer.startWriting() else { return false }
            self.writer = writer
            self.videoInput = video
            self.audioInput = audio
            self.adaptor = adaptor
            return true
        } catch {
            return false
        }
    }

    private func scale(_ source: CVPixelBuffer, to size: CGSize) -> CVPixelBuffer? {
        let w = Int(size.width), h = Int(size.height)
        if scalePool == nil {
            scalePool = PixelBufferUtils.makePool(width: w, height: h, format: CVPixelBufferGetPixelFormatType(source), minimumCount: 4)
        }
        guard let pool = scalePool else { return nil }
        var out: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(nil, pool, &out)
        guard let out else { return nil }
        // Aspect-fill: centre-crop the sensor frame to the target ratio, then scale.
        let image = CIImage(cvPixelBuffer: source)
        let sw = image.extent.width, sh = image.extent.height
        let target = CGFloat(w) / CGFloat(h)
        var crop = image.extent
        if sw / sh > target { crop.size.width = sh * target } else { crop.size.height = sw / target }
        crop.origin = CGPoint(x: (sw - crop.width) / 2, y: (sh - crop.height) / 2)
        let s = CGFloat(w) / crop.width
        let scaled = image.cropped(to: crop)
            .transformed(by: CGAffineTransform(translationX: -crop.minX, y: -crop.minY))
            .transformed(by: CGAffineTransform(scaleX: s, y: s))
        CVBufferPropagateAttachments(source, out)
        Self.ciContext.render(scaled, to: out)
        return out
    }

    private static func manualVideoSettings(codec: AVVideoCodecType, width: Int, height: Int, frameRate: Int) -> [String: Any] {
        let pixels = Double(width * height)
        let bitsPerPixel: Double = codec == .hevc ? 0.12 : 0.2
        let bitrate = pixels * Double(min(frameRate, 60)) * bitsPerPixel
        return [
            AVVideoCodecKey: codec,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: Int(bitrate),
                AVVideoExpectedSourceFrameRateKey: frameRate,
                AVVideoMaxKeyFrameIntervalKey: frameRate,
            ] as [String: Any],
        ]
    }

    private static let defaultAudioSettings: [String: Any] = [
        AVFormatIDKey: kAudioFormatMPEG4AAC,
        AVSampleRateKey: 48_000,
        AVNumberOfChannelsKey: 2,
        AVEncoderBitRateKey: 192_000,
    ]

    static func metadata(location: CLLocation?) -> [AVMetadataItem] {
        var items: [AVMetadataItem] = []
        func item(_ id: AVMetadataIdentifier, _ value: NSCopying & NSObjectProtocol) -> AVMetadataItem {
            let m = AVMutableMetadataItem()
            m.identifier = id
            m.value = value
            return m
        }
        items.append(item(.quickTimeMetadataMake, "Apple" as NSString))
        items.append(item(.quickTimeMetadataModel, DeviceModel.name as NSString))
        items.append(item(.quickTimeMetadataSoftware, "Silent Camera" as NSString))
        items.append(item(.quickTimeMetadataCreationDate, ISO8601DateFormatter().string(from: Date()) as NSString))
        if let location {
            let iso = String(format: "%+09.5f%+010.5f%+.0fCRSWGS_84/", location.coordinate.latitude,
                             location.coordinate.longitude, location.altitude)
            items.append(item(.quickTimeMetadataLocationISO6709, iso as NSString))
        }
        return items
    }
}

/// Time-lapse: Camera keeps its results around 20–40 seconds no matter how long you
/// record. Frames are captured at an adaptive interval while recording; anything longer
/// than 40 s is uniformly retimed (and re-encoded) to 40 s here.
enum TimeLapseCompressor {
    static let maximumSeconds: Double = 40

    static func fit(_ url: URL, completion: @escaping (Result<URL, Error>) -> Void) {
        let asset = AVURLAsset(url: url)
        Task {
            do {
                let duration = try await asset.load(.duration)
                guard duration.secondsValue > maximumSeconds + 0.5,
                      let track = try await asset.loadTracks(withMediaType: .video).first else {
                    completion(.success(url)); return
                }
                let transform = try await track.load(.preferredTransform)
                let composition = AVMutableComposition()
                guard let ct = composition.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid) else {
                    completion(.success(url)); return
                }
                let full = CMTimeRange(start: .zero, duration: duration)
                try ct.insertTimeRange(full, of: track, at: .zero)
                ct.preferredTransform = transform
                composition.scaleTimeRange(full, toDuration: CMTime(seconds: maximumSeconds, preferredTimescale: 600))

                let videoComposition = try await AVMutableVideoComposition.videoComposition(withPropertiesOf: composition)
                videoComposition.frameDuration = CMTime(value: 1, timescale: 30)

                guard let export = AVAssetExportSession(asset: composition, presetName: AVAssetExportPresetHEVCHighestQuality) else {
                    completion(.success(url)); return
                }
                export.videoComposition = videoComposition
                let out = ImageEncoder.temporaryURL(ext: "mov")
                try await export.export(to: out, as: .mov)
                try? FileManager.default.removeItem(at: url)
                completion(.success(out))
            } catch {
                // Fall back to the un-retimed (longer) movie rather than losing it.
                completion(.success(url))
            }
        }
    }
}

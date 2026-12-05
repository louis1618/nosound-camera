import AVFoundation
import VideoToolbox

/// Builds Live Photos without AVCapturePhotoOutput (which plays the shutter sound in
/// some regions). Frames are continuously downscaled and HEVC-encoded into a ~3 s ring
/// buffer; when a still is taken, the 1.5 s before and after it are written to a
/// QuickTime movie carrying the metadata Photos uses to pair it with the still.
final class LivePhotoRecorder {
    private let hub: FrameHub
    private let queue = DispatchQueue(label: "live.encode", qos: .userInitiated)
    private let writeQueue = DispatchQueue(label: "live.write", qos: .utility)
    private let lock = NSLock()

    private var videoTap: UUID?
    private var audioTap: UUID?
    private var compression: VTCompressionSession?
    private var transfer: VTPixelTransferSession?
    private var pool: CVPixelBufferPool?
    private var encodedSize: (Int, Int) = (0, 0)

    private var videoRing: [CMSampleBuffer] = []
    private var audioRing: [CMSampleBuffer] = []
    private var latestEncodedTime: CMTime = .invalid
    private var pending: [PendingMovie] = []
    private var isRunning = false
    private var droppedSinceStart = 0

    private let preRoll = 1.5
    private let postRoll = 1.5
    private let ringSeconds = 3.5

    struct PendingMovie {
        let stillTime: CMTime
        let identifier: String
        let transform: CGAffineTransform
        let deadline: Date
        let completion: (URL?) -> Void
    }

    init(hub: FrameHub) {
        self.hub = hub
    }

    var running: Bool {
        lock.lock(); defer { lock.unlock() }
        return isRunning
    }

    func start() {
        lock.lock()
        guard !isRunning else { lock.unlock(); return }
        isRunning = true
        lock.unlock()
        videoTap = hub.addVideoTap { [weak self] sb in self?.enqueue(sb) }
        audioTap = hub.addAudioTap { [weak self] sb in self?.appendAudio(sb) }
    }

    func stop() {
        hub.removeTap(videoTap)
        hub.removeTap(audioTap)
        videoTap = nil
        audioTap = nil
        queue.async { [self] in
            if let c = compression {
                VTCompressionSessionCompleteFrames(c, untilPresentationTimeStamp: .invalid)
                VTCompressionSessionInvalidate(c)
            }
            compression = nil
            lock.lock()
            videoRing.removeAll()
            audioRing.removeAll()
            isRunning = false
            let leftovers = pending
            pending.removeAll()
            lock.unlock()
            leftovers.forEach { $0.completion(nil) }
        }
    }

    /// Requests the movie around `stillTime`. The completion runs once enough frames after
    /// the still have been recorded (about 1.5 s later), or with nil on failure.
    func makeMovie(stillTime: CMTime, identifier: String, transform: CGAffineTransform, completion: @escaping (URL?) -> Void) {
        lock.lock()
        guard isRunning else { lock.unlock(); completion(nil); return }
        pending.append(PendingMovie(stillTime: stillTime, identifier: identifier, transform: transform,
                                    deadline: Date().addingTimeInterval(postRoll + 1.5), completion: completion))
        lock.unlock()
    }

    // MARK: Encoding

    private func enqueue(_ sb: CMSampleBuffer) {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sb) else { return }
        let pts = CMSampleBufferGetPresentationTimeStamp(sb)
        // Downscale synchronously (hardware) so the capture buffer is released right away.
        guard let scaled = scale(pixelBuffer) else { return }
        queue.async { [weak self] in self?.encode(scaled, pts: pts) }
    }

    private func scale(_ source: CVPixelBuffer) -> CVPixelBuffer? {
        let sw = CVPixelBufferGetWidth(source), sh = CVPixelBufferGetHeight(source)
        // 1440x1080 for 4:3, 1920x1080 for 16:9 (as the system camera does).
        let targetH = 1080
        var targetW = Int((Double(sw) / Double(sh) * Double(targetH)).rounded())
        targetW -= targetW % 2
        if pool == nil || encodedSize != (targetW, targetH) {
            pool = PixelBufferUtils.makePool(width: targetW, height: targetH, format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange, minimumCount: 6)
            encodedSize = (targetW, targetH)
            queue.async { [weak self] in self?.resetCompression() }
        }
        if transfer == nil {
            var t: VTPixelTransferSession?
            VTPixelTransferSessionCreate(allocator: kCFAllocatorDefault, pixelTransferSessionOut: &t)
            transfer = t
        }
        guard let pool, let transfer else { return nil }
        var out: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &out)
        guard let dst = out else { return nil }
        guard VTPixelTransferSessionTransferImage(transfer, from: source, to: dst) == noErr else { return nil }
        return dst
    }

    private func resetCompression() {
        if let c = compression { VTCompressionSessionInvalidate(c) }
        compression = nil
        lock.lock(); videoRing.removeAll(); lock.unlock()
    }

    private func makeCompression() -> VTCompressionSession? {
        var session: VTCompressionSession?
        let status = VTCompressionSessionCreate(allocator: kCFAllocatorDefault,
                                                width: Int32(encodedSize.0), height: Int32(encodedSize.1),
                                                codecType: kCMVideoCodecType_HEVC, encoderSpecification: nil,
                                                imageBufferAttributes: nil, compressedDataAllocator: nil,
                                                outputCallback: nil, refcon: nil, compressionSessionOut: &session)
        guard status == noErr, let session else { return nil }
        VTSessionSetProperty(session, key: kVTCompressionPropertyKey_RealTime, value: kCFBooleanTrue)
        VTSessionSetProperty(session, key: kVTCompressionPropertyKey_AllowFrameReordering, value: kCFBooleanFalse)
        VTSessionSetProperty(session, key: kVTCompressionPropertyKey_ProfileLevel, value: kVTProfileLevel_HEVC_Main_AutoLevel)
        VTSessionSetProperty(session, key: kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration, value: 0.5 as CFNumber)
        VTSessionSetProperty(session, key: kVTCompressionPropertyKey_ExpectedFrameRate, value: 30 as CFNumber)
        VTSessionSetProperty(session, key: kVTCompressionPropertyKey_AverageBitRate, value: 9_000_000 as CFNumber)
        VTCompressionSessionPrepareToEncodeFrames(session)
        return session
    }

    private func encode(_ pixelBuffer: CVPixelBuffer, pts: CMTime) {
        if compression == nil { compression = makeCompression() }
        guard let compression else { return }
        VTCompressionSessionEncodeFrame(compression, imageBuffer: pixelBuffer, presentationTimeStamp: pts,
                                        duration: .invalid, frameProperties: nil, infoFlagsOut: nil) { [weak self] status, _, sample in
            guard status == noErr, let sample, let self else { return }
            self.store(sample)
        }
    }

    private func store(_ sample: CMSampleBuffer) {
        let pts = CMSampleBufferGetPresentationTimeStamp(sample)
        lock.lock()
        videoRing.append(sample)
        latestEncodedTime = pts
        // Trim, but always keep the ring starting on a key frame.
        let cutoff = pts.secondsValue - ringSeconds
        while videoRing.count > 1, CMSampleBufferGetPresentationTimeStamp(videoRing[0]).secondsValue < cutoff {
            videoRing.removeFirst()
            while let first = videoRing.first, !Self.isSync(first) { videoRing.removeFirst() }
        }
        let ready = pending.filter { pts.secondsValue >= $0.stillTime.secondsValue + postRoll || Date() > $0.deadline }
        pending.removeAll { p in ready.contains { $0.identifier == p.identifier } }
        lock.unlock()
        for job in ready { write(job) }
    }

    private func appendAudio(_ sb: CMSampleBuffer) {
        let pts = CMSampleBufferGetPresentationTimeStamp(sb)
        lock.lock()
        audioRing.append(sb)
        let cutoff = pts.secondsValue - ringSeconds
        while let first = audioRing.first, CMSampleBufferGetPresentationTimeStamp(first).secondsValue < cutoff {
            audioRing.removeFirst()
        }
        lock.unlock()
    }

    static func isSync(_ sb: CMSampleBuffer) -> Bool {
        guard let attachments = CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: false) as? [[CFString: Any]],
              let first = attachments.first else { return true }
        return !((first[kCMSampleAttachmentKey_NotSync] as? Bool) ?? false)
    }

    // MARK: Writing

    private func write(_ job: PendingMovie) {
        lock.lock()
        let still = job.stillTime.secondsValue
        // Start at the last key frame at or before (still - preRoll).
        var startIndex = 0
        for (i, s) in videoRing.enumerated() where Self.isSync(s) {
            if CMSampleBufferGetPresentationTimeStamp(s).secondsValue <= still - preRoll { startIndex = i }
        }
        let video = videoRing[startIndex...].filter { CMSampleBufferGetPresentationTimeStamp($0).secondsValue <= still + postRoll }
        let start = video.first.map(CMSampleBufferGetPresentationTimeStamp) ?? job.stillTime
        let end = video.last.map(CMSampleBufferGetPresentationTimeStamp) ?? job.stillTime
        let audio = audioRing.filter {
            let t = CMSampleBufferGetPresentationTimeStamp($0)
            return t >= start && t <= end
        }
        lock.unlock()

        guard video.count > 5 else { job.completion(nil); return }
        writeQueue.async {
            let url = ImageEncoder.temporaryURL(ext: "mov")
            let ok = Self.writeMovie(url: url, video: Array(video), audio: audio, start: start, end: end,
                                     stillTime: job.stillTime, identifier: job.identifier, transform: job.transform)
            job.completion(ok ? url : nil)
        }
    }

    private static func writeMovie(url: URL, video: [CMSampleBuffer], audio: [CMSampleBuffer], start: CMTime, end: CMTime,
                                   stillTime: CMTime, identifier: String, transform: CGAffineTransform) -> Bool {
        guard let writer = try? AVAssetWriter(outputURL: url, fileType: .mov),
              let videoFormat = CMSampleBufferGetFormatDescription(video[0]) else { return false }

        let identifierItem = AVMutableMetadataItem()
        identifierItem.keySpace = .quickTimeMetadata
        identifierItem.key = "com.apple.quicktime.content.identifier" as NSString
        identifierItem.value = identifier as NSString
        identifierItem.dataType = "com.apple.metadata.datatype.UTF-8"
        writer.metadata = [identifierItem]

        let videoInput = AVAssetWriterInput(mediaType: .video, outputSettings: nil, sourceFormatHint: videoFormat)
        videoInput.transform = transform
        videoInput.expectsMediaDataInRealTime = false
        guard writer.canAdd(videoInput) else { return false }
        writer.add(videoInput)

        var audioInput: AVAssetWriterInput?
        if let first = audio.first, let fd = CMSampleBufferGetFormatDescription(first),
           let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(fd)?.pointee {
            let channels = min(2, Int(asbd.mChannelsPerFrame))
            let settings: [String: Any] = [
                AVFormatIDKey: kAudioFormatMPEG4AAC,
                AVSampleRateKey: asbd.mSampleRate,
                AVNumberOfChannelsKey: channels,
                AVEncoderBitRateKey: channels == 2 ? 128_000 : 96_000,
            ]
            let input = AVAssetWriterInput(mediaType: .audio, outputSettings: settings)
            input.expectsMediaDataInRealTime = false
            if writer.canAdd(input) { writer.add(input); audioInput = input }
        }

        // Timed metadata marking the still frame.
        let spec: [String: Any] = [
            kCMMetadataFormatDescriptionMetadataSpecificationKey_Identifier as String: "mdta/com.apple.quicktime.still-image-time",
            kCMMetadataFormatDescriptionMetadataSpecificationKey_DataType as String: "com.apple.metadata.datatype.int8",
        ]
        var metaFormat: CMFormatDescription?
        CMMetadataFormatDescriptionCreateWithMetadataSpecifications(allocator: kCFAllocatorDefault,
                                                                    metadataType: kCMMetadataFormatType_Boxed,
                                                                    metadataSpecifications: [spec] as CFArray,
                                                                    formatDescriptionOut: &metaFormat)
        var adaptor: AVAssetWriterInputMetadataAdaptor?
        if let metaFormat {
            let metaInput = AVAssetWriterInput(mediaType: .metadata, outputSettings: nil, sourceFormatHint: metaFormat)
            if writer.canAdd(metaInput) {
                writer.add(metaInput)
                adaptor = AVAssetWriterInputMetadataAdaptor(assetWriterInput: metaInput)
            }
        }

        guard writer.startWriting() else { return false }
        writer.startSession(atSourceTime: start)

        if let adaptor {
            let item = AVMutableMetadataItem()
            item.keySpace = .quickTimeMetadata
            item.key = "com.apple.quicktime.still-image-time" as NSString
            item.value = 0 as NSNumber
            item.dataType = "com.apple.metadata.datatype.int8"
            let t = CMTimeMaximum(start, CMTimeMinimum(stillTime, end))
            let group = AVTimedMetadataGroup(items: [item], timeRange: CMTimeRange(start: t, duration: CMTime(value: 1, timescale: 600)))
            waitReady(adaptor.assetWriterInput)
            adaptor.append(group)
            adaptor.assetWriterInput.markAsFinished()
        }

        for s in video {
            waitReady(videoInput)
            if !videoInput.append(s) { break }
        }
        videoInput.markAsFinished()
        if let audioInput {
            for s in audio {
                waitReady(audioInput)
                if !audioInput.append(s) { break }
            }
            audioInput.markAsFinished()
        }
        writer.endSession(atSourceTime: end)
        let done = DispatchSemaphore(value: 0)
        writer.finishWriting { done.signal() }
        done.wait()
        return writer.status == .completed
    }

    private static func waitReady(_ input: AVAssetWriterInput) {
        var spins = 0
        while !input.isReadyForMoreMediaData && spins < 500 {
            usleep(2000)
            spins += 1
        }
    }
}

enum MovieGeometry {
    static func transform(angle: CGFloat, mirror: Bool) -> CGAffineTransform {
        var t = CGAffineTransform(rotationAngle: angle * .pi / 180)
        if mirror { t = t.concatenating(CGAffineTransform(scaleX: -1, y: 1)) }
        return t
    }
}

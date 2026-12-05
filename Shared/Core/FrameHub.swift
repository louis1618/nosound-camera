import AVFoundation
import CoreMedia
import Foundation

/// Fans out camera sample buffers to the parts of the app that need them (silent still
/// capture, movie writers, Live Photo ring buffer, panorama, effect preview...).
///
/// Taps are invoked synchronously on the capture callback queue, so they must return
/// quickly; anything heavy is dispatched elsewhere by the consumer.
final class FrameHub {
    typealias SampleTap = (CMSampleBuffer) -> Void
    typealias DepthTap = (AVDepthData, CMTime) -> Void

    private let lock = NSLock()
    private var videoTaps: [UUID: SampleTap] = [:]
    private var audioTaps: [UUID: SampleTap] = [:]
    private var depthTaps: [UUID: DepthTap] = [:]

    /// The most recent video frames (newest last). Kept tiny so the capture pool never starves.
    private var recent: [CMSampleBuffer] = []
    private let recentCapacity = 2
    private var latestDepth: (AVDepthData, CMTime)?

    /// Rolling statistics used for night/flash decisions without touching the device.
    private(set) var lastISO: Float = 0
    private(set) var lastExposureSeconds: Double = 0
    private(set) var lastBrightness: Double = 5
    private(set) var frameDimensions: CMVideoDimensions = CMVideoDimensions(width: 0, height: 0)

    // MARK: taps

    @discardableResult
    func addVideoTap(_ tap: @escaping SampleTap) -> UUID {
        let id = UUID()
        lock.lock(); videoTaps[id] = tap; lock.unlock()
        return id
    }

    @discardableResult
    func addAudioTap(_ tap: @escaping SampleTap) -> UUID {
        let id = UUID()
        lock.lock(); audioTaps[id] = tap; lock.unlock()
        return id
    }

    @discardableResult
    func addDepthTap(_ tap: @escaping DepthTap) -> UUID {
        let id = UUID()
        lock.lock(); depthTaps[id] = tap; lock.unlock()
        return id
    }

    func removeTap(_ id: UUID?) {
        guard let id else { return }
        lock.lock()
        videoTaps[id] = nil
        audioTaps[id] = nil
        depthTaps[id] = nil
        lock.unlock()
    }

    /// Calls `handler` with the next `count` video frames, then removes itself.
    func collectNextFrames(_ count: Int, handler: @escaping ([CMSampleBuffer]) -> Void, transform: @escaping (CMSampleBuffer) -> CMSampleBuffer? = { $0 }) {
        guard count > 0 else { handler([]); return }
        var collected: [CMSampleBuffer] = []
        var tapID: UUID?
        let idLock = NSLock()
        idLock.lock()
        defer { idLock.unlock() }
        tapID = addVideoTap { [weak self] sb in
            idLock.lock()
            defer { idLock.unlock() }
            guard collected.count < count else { return }
            if let copy = transform(sb) { collected.append(copy) }
            if collected.count == count {
                self?.removeTap(tapID)
                let result = collected
                DispatchQueue.global(qos: .userInitiated).async { handler(result) }
            }
        }
    }

    // MARK: publishing (capture queues)

    func publishVideo(_ sampleBuffer: CMSampleBuffer) {
        updateStatistics(sampleBuffer)
        lock.lock()
        recent.append(sampleBuffer)
        if recent.count > recentCapacity { recent.removeFirst(recent.count - recentCapacity) }
        let taps = Array(videoTaps.values)
        lock.unlock()
        for tap in taps { tap(sampleBuffer) }
    }

    func publishAudio(_ sampleBuffer: CMSampleBuffer) {
        lock.lock()
        let taps = Array(audioTaps.values)
        lock.unlock()
        for tap in taps { tap(sampleBuffer) }
    }

    func publishDepth(_ depth: AVDepthData, time: CMTime) {
        lock.lock()
        latestDepth = (depth, time)
        let taps = Array(depthTaps.values)
        lock.unlock()
        for tap in taps { tap(depth, time) }
    }

    // MARK: queries

    /// The retained frame whose presentation time is closest to `time` (or the newest).
    func frame(closestTo time: CMTime?) -> CMSampleBuffer? {
        lock.lock(); defer { lock.unlock() }
        guard let time, time.isValid else { return recent.last }
        return recent.min(by: {
            abs(CMSampleBufferGetPresentationTimeStamp($0).secondsValue - time.secondsValue) <
            abs(CMSampleBufferGetPresentationTimeStamp($1).secondsValue - time.secondsValue)
        })
    }

    var newestFrame: CMSampleBuffer? {
        lock.lock(); defer { lock.unlock() }
        return recent.last
    }

    var newestDepth: (AVDepthData, CMTime)? {
        lock.lock(); defer { lock.unlock() }
        return latestDepth
    }

    func reset() {
        lock.lock()
        recent.removeAll()
        latestDepth = nil
        lock.unlock()
    }

    private func updateStatistics(_ sb: CMSampleBuffer) {
        if let fd = CMSampleBufferGetFormatDescription(sb) {
            frameDimensions = CMVideoFormatDescriptionGetDimensions(fd)
        }
        guard let exif = SampleMetadata.exif(of: sb) else { return }
        if let iso = (exif[kCGImagePropertyExifISOSpeedRatings as String] as? [NSNumber])?.first {
            lastISO = iso.floatValue
        }
        if let t = exif[kCGImagePropertyExifExposureTime as String] as? NSNumber {
            lastExposureSeconds = t.doubleValue
        }
        if let b = exif[kCGImagePropertyExifBrightnessValue as String] as? NSNumber {
            lastBrightness = b.doubleValue
        }
    }
}

enum SampleMetadata {
    static func attachments(of sb: CMSampleBuffer) -> [String: Any] {
        guard let dict = CMCopyDictionaryOfAttachments(allocator: kCFAllocatorDefault, target: sb, attachmentMode: kCMAttachmentMode_ShouldPropagate) as? [String: Any] else {
            return [:]
        }
        return dict
    }

    static func exif(of sb: CMSampleBuffer) -> [String: Any]? {
        guard let value = CMGetAttachment(sb, key: kCGImagePropertyExifDictionary, attachmentModeOut: nil) else { return nil }
        return value as? [String: Any]
    }
}

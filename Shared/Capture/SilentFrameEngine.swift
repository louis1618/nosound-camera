import AVFoundation
import CoreImage
import UIKit

/// The silent still engine. It never touches AVCapturePhotoOutput, so no shutter sound
/// can be produced regardless of region or the ring/silent switch. Photos are built
/// from full-resolution video frames:
///   • zero shutter lag: the frame closest to the moment the shutter was pressed,
///   • multi-frame noise reduction in low light (Vision registration + robust average),
///   • Night mode: long custom exposures stacked for 1–10 s,
///   • flash: torch (rear) or a screen flash (front),
///   • Live Photos via `LivePhotoRecorder`.
final class SilentFrameEngine: StillCaptureEngine {
    let kind: StillEngineKind = .silentFrame
    weak var observer: StillCaptureObserver?
    /// Front "Retina"-style flash; the UI shows a bright overlay while `true`.
    var screenFlash: ((Bool) -> Void)?

    private let controller: CameraController
    private let hub: FrameHub
    private let live: LivePhotoRecorder
    private let processing = DispatchQueue(label: "still.silent.processing", qos: .userInitiated)
    private let nightQueue = DispatchQueue(label: "still.silent.night", qos: .userInitiated)
    private let lock = NSLock()
    private var inFlight = 0

    init(controller: CameraController, live: LivePhotoRecorder) {
        self.controller = controller
        self.hub = controller.hub
        self.live = live
    }

    var isBusy: Bool {
        lock.lock(); defer { lock.unlock() }
        return inFlight >= 4
    }

    func capture(_ request: StillCaptureRequest) {
        main { self.observer?.stillCaptureDidStart(request.id) }
        if let night = request.night {
            captureNight(request, plan: night)
        } else if request.flash {
            captureWithFlash(request)
        } else {
            captureStandard(request)
        }
    }

    // MARK: Standard

    private func frameCount(for request: StillCaptureRequest) -> Int {
        guard request.allowMultiFrame, !request.isBurst, request.mode.isStill else { return 1 }
        let iso = hub.lastISO
        switch iso {
        case 1600...: return 6
        case 640...: return 4
        case 250...: return 3
        default: return 1
        }
    }

    private func captureStandard(_ request: StillCaptureRequest, extraFrames: Int? = nil, completion: (() -> Void)? = nil) {
        guard let reference = hub.frame(closestTo: request.pressTime) else {
            completion?()
            main { self.observer?.stillCapture(request.id, didFinishWith: .failure(CaptureError.noFrame)) }
            return
        }
        main { self.observer?.stillCaptureDidExpose(request.id) }
        let depth = request.portrait != nil ? hub.newestDepth?.0 : nil
        let refTime = CMSampleBufferGetPresentationTimeStamp(reference)
        let count = extraFrames ?? (frameCount(for: request) - 1)

        lock.lock(); inFlight += 1; lock.unlock()

        // Live Photo movie (runs in parallel; ~1.5 s after the still).
        let liveID = request.livePhoto && live.running ? UUID().uuidString : nil
        let movieResult = MovieWaiter()
        if let liveID {
            let angle = request.orientation.videoRotationAngle(for: request.position)
            live.makeMovie(stillTime: refTime, identifier: liveID,
                           transform: MovieGeometry.transform(angle: angle, mirror: request.mirror)) { url in
                movieResult.fulfil(url)
            }
        }

        // Detach the reference immediately so the capture pool buffer is released.
        processing.async { [self] in
            guard let ref = PixelBufferUtils.detach(reference) else {
                finish(request, .failure(CaptureError.noFrame)); completion?(); return
            }
            if let thumb = makeThumbnail(ref.image, request: request) {
                main { self.observer?.stillCapture(request.id, thumbnail: thumb) }
            }
            collect(count) { [self] extras in
                completion?()
                processing.async { [self] in
                    autoreleasepool {
                        var image = ref.image
                        if !extras.isEmpty, let merger = FrameMerger(reference: image) {
                            for f in extras { merger.add(f.image) }
                            image = FrameMerger.sharpen(merger.result, amount: 0.35)
                        } else {
                            image = FrameMerger.sharpen(image, amount: 0.12)
                        }
                        let final = StillProcessor.finish(image, request: request, depth: depth)
                        encodeAndSave(final, request: request, exif: ref.exif, liveID: liveID, movie: movieResult,
                                      extraExif: extras.isEmpty ? [:] : ["CompositeImage": 2, "SourceImageNumberOfCompositeImage": extras.count + 1])
                    }
                }
            }
        }
    }

    /// Collects the next `count` frames, detached from the capture pool.
    private func collect(_ count: Int, handler: @escaping ([PixelBufferUtils.DetachedFrame]) -> Void) {
        guard count > 0 else { handler([]); return }
        let gather = FrameGatherer(count: count, handler: handler)
        gather.tapID = hub.addVideoTap { [weak self, gather] sb in
            if gather.add(sb) { self?.hub.removeTap(gather.tapID) }
        }
    }

    // MARK: Flash (silent)

    private func captureWithFlash(_ request: StillCaptureRequest) {
        if request.position == .front {
            main {
                self.screenFlash?(true)
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                    self.captureStandard(request, extraFrames: 1) {
                        self.main { self.screenFlash?(false) }
                    }
                }
            }
        } else {
            controller.setTorch(true)
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                var r = request
                r.pressTime = .invalid  // use the newest (lit) frame
                self.captureStandard(r, extraFrames: 1) {
                    self.controller.setTorch(false)
                }
            }
        }
    }

    // MARK: Night mode

    private func captureNight(_ request: StillCaptureRequest, plan: StillCaptureRequest.NightPlan) {
        lock.lock(); inFlight += 1; lock.unlock()
        let perFrame = plan.tripod ? 1.0 : 0.25
        controller.beginLongExposure(targetSeconds: perFrame) { [self] actual in
            let frameSeconds = actual > 0 ? actual : 1.0 / 15
            let total = max(1, Int((plan.seconds / frameSeconds).rounded()))
            // Let the new exposure settle (two frames) before stacking.
            DispatchQueue.main.asyncAfter(deadline: .now() + frameSeconds * 2 + 0.05) { [self] in
                main { self.observer?.stillCaptureDidExpose(request.id) }
                let stacker = NightStacker(total: total)
                stacker.tapID = hub.addVideoTap { [weak self, stacker] sb in
                    guard let self else { return }
                    guard let frame = stacker.accept(sb) else { return }
                    self.nightQueue.async {
                        autoreleasepool { stacker.add(frame) }
                        let progress = Double(stacker.added) / Double(total)
                        self.main { self.observer?.stillCapture(request.id, nightProgress: progress) }
                        if stacker.added >= total { self.finishNight(request, stacker: stacker) }
                    }
                    if stacker.receivedAll { self.hub.removeTap(stacker.tapID) }
                }
            }
        }
    }

    private func finishNight(_ request: StillCaptureRequest, stacker: NightStacker) {
        controller.endLongExposure()
        guard let merged = stacker.result, let first = stacker.firstFrame else {
            finish(request, .failure(CaptureError.noFrame)); return
        }
        let brightness = hub.lastBrightness
        let gain = Float(max(0, min(0.8, (-1 - brightness) * 0.15)))
        processing.async { [self] in
            autoreleasepool {
                let toned = FrameMerger.nightToneMap(FrameMerger.sharpen(merged, amount: 0.3), gain: gain)
                var r = request
                r.livePhoto = false
                if let thumb = makeThumbnail(toned, request: r) {
                    main { self.observer?.stillCapture(request.id, thumbnail: thumb) }
                }
                let final = StillProcessor.finish(toned, request: r)
                encodeAndSave(final, request: r, exif: first.exif, liveID: nil, movie: MovieWaiter(),
                              extraExif: ["CompositeImage": 2, "SourceImageNumberOfCompositeImage": stacker.added])
            }
        }
    }

    // MARK: Encode + save

    private func encodeAndSave(_ image: CIImage, request: StillCaptureRequest, exif: [String: Any], liveID: String?,
                               movie: MovieWaiter, extraExif: [String: Any]) {
        do {
            let meta = ImageEncoder.metadata(exif: exif, location: request.location, lensModel: request.lensModel,
                                             livePhotoIdentifier: liveID, extraExif: extraExif)
            let output = try ImageEncoder.encode(image, format: request.fileFormat, metadata: meta)
            let save: (URL?) -> Void = { [weak self] movieURL in
                MediaLibrary.save(.init(photo: output.url, pairedVideo: movieURL, location: request.location)) { result in
                    self?.finish(request, result)
                }
            }
            if liveID != nil {
                movie.wait(timeout: 4, save)
            } else {
                save(nil)
            }
        } catch {
            finish(request, .failure(error))
        }
    }

    private func makeThumbnail(_ raw: CIImage, request: StillCaptureRequest) -> UIImage? {
        let scale = 360 / max(raw.extent.width, raw.extent.height)
        let small = raw.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        var r = request
        if r.portrait != nil { r.portrait = nil }  // thumbnails skip the (slow) depth render
        let finished = StillProcessor.finish(small, request: r)
        return ImageEncoder.thumbnail(finished, maxPixel: 240)
    }

    private func finish(_ request: StillCaptureRequest, _ result: Result<String?, Error>) {
        lock.lock(); inFlight = max(0, inFlight - 1); lock.unlock()
        main { self.observer?.stillCapture(request.id, didFinishWith: result) }
    }

    private func main(_ block: @escaping () -> Void) {
        if Thread.isMainThread { block() } else { DispatchQueue.main.async(execute: block) }
    }
}

// MARK: - Helpers

/// Collects N detached frames from a video tap.
private final class FrameGatherer {
    let count: Int
    let handler: ([PixelBufferUtils.DetachedFrame]) -> Void
    var tapID: UUID?
    private var frames: [PixelBufferUtils.DetachedFrame] = []
    private let lock = NSLock()
    private var done = false

    init(count: Int, handler: @escaping ([PixelBufferUtils.DetachedFrame]) -> Void) {
        self.count = count
        self.handler = handler
    }

    /// Returns true when finished (caller removes the tap).
    func add(_ sb: CMSampleBuffer) -> Bool {
        lock.lock()
        guard !done else { lock.unlock(); return true }
        lock.unlock()
        guard let f = PixelBufferUtils.detach(sb) else { return false }
        lock.lock()
        frames.append(f)
        let finished = frames.count >= count
        if finished { done = true }
        let result = frames
        lock.unlock()
        if finished { DispatchQueue.global(qos: .userInitiated).async { self.handler(result) } }
        return finished
    }
}

/// Accumulates Night mode frames incrementally (only the running average is kept).
private final class NightStacker {
    let total: Int
    var tapID: UUID?
    private let lock = NSLock()
    private var received = 0
    private(set) var added = 0
    private var merger: FrameMerger?
    private(set) var firstFrame: PixelBufferUtils.DetachedFrame?

    init(total: Int) { self.total = total }

    var receivedAll: Bool {
        lock.lock(); defer { lock.unlock() }
        return received >= total
    }

    func accept(_ sb: CMSampleBuffer) -> PixelBufferUtils.DetachedFrame? {
        lock.lock()
        guard received < total else { lock.unlock(); return nil }
        received += 1
        lock.unlock()
        return PixelBufferUtils.detach(sb)
    }

    func add(_ frame: PixelBufferUtils.DetachedFrame) {
        if merger == nil {
            firstFrame = frame
            merger = FrameMerger(reference: frame.image, ghostThreshold: 0.12)
        } else {
            merger?.add(frame.image)
        }
        added += 1
    }

    var result: CIImage? { merger?.result }
}

/// One-shot hand-off for the Live Photo movie URL.
final class MovieWaiter {
    private let lock = NSLock()
    private var url: URL??
    private var waiter: ((URL?) -> Void)?

    func fulfil(_ value: URL?) {
        lock.lock()
        if let w = waiter { waiter = nil; lock.unlock(); w(value); return }
        url = .some(value)
        lock.unlock()
    }

    func wait(timeout: TimeInterval, _ body: @escaping (URL?) -> Void) {
        lock.lock()
        if let u = url { lock.unlock(); body(u); return }
        waiter = body
        lock.unlock()
        DispatchQueue.global().asyncAfter(deadline: .now() + timeout) { [weak self] in
            guard let self else { return }
            self.lock.lock()
            guard let w = self.waiter else { self.lock.unlock(); return }
            self.waiter = nil
            self.lock.unlock()
            w(nil)
        }
    }
}

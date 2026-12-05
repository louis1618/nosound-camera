import CoreImage
import CoreMedia
import CoreVideo
import Foundation
import ImageIO

enum PixelBufferUtils {
    /// Deep-copies a (planar or packed) pixel buffer into a new IOSurface-backed buffer so
    /// the capture pool buffer can be returned immediately.
    static func deepCopy(_ source: CVPixelBuffer) -> CVPixelBuffer? {
        let width = CVPixelBufferGetWidth(source)
        let height = CVPixelBufferGetHeight(source)
        let format = CVPixelBufferGetPixelFormatType(source)
        let attrs: [String: Any] = [
            kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any],
            kCVPixelBufferMetalCompatibilityKey as String: true,
        ]
        var copyOut: CVPixelBuffer?
        guard CVPixelBufferCreate(kCFAllocatorDefault, width, height, format, attrs as CFDictionary, &copyOut) == kCVReturnSuccess,
              let copy = copyOut else { return nil }

        CVPixelBufferLockBaseAddress(source, .readOnly)
        CVPixelBufferLockBaseAddress(copy, [])
        defer {
            CVPixelBufferUnlockBaseAddress(copy, [])
            CVPixelBufferUnlockBaseAddress(source, .readOnly)
        }

        if CVPixelBufferIsPlanar(source) {
            for plane in 0..<CVPixelBufferGetPlaneCount(source) {
                guard let src = CVPixelBufferGetBaseAddressOfPlane(source, plane),
                      let dst = CVPixelBufferGetBaseAddressOfPlane(copy, plane) else { continue }
                let rows = CVPixelBufferGetHeightOfPlane(source, plane)
                let srcStride = CVPixelBufferGetBytesPerRowOfPlane(source, plane)
                let dstStride = CVPixelBufferGetBytesPerRowOfPlane(copy, plane)
                copyRows(src: src, srcStride: srcStride, dst: dst, dstStride: dstStride, rows: rows)
            }
        } else if let src = CVPixelBufferGetBaseAddress(source), let dst = CVPixelBufferGetBaseAddress(copy) {
            copyRows(src: src, srcStride: CVPixelBufferGetBytesPerRow(source),
                     dst: dst, dstStride: CVPixelBufferGetBytesPerRow(copy), rows: height)
        }
        CVBufferPropagateAttachments(source, copy)
        return copy
    }

    private static func copyRows(src: UnsafeMutableRawPointer, srcStride: Int, dst: UnsafeMutableRawPointer, dstStride: Int, rows: Int) {
        if srcStride == dstStride {
            memcpy(dst, src, srcStride * rows)
        } else {
            let n = min(srcStride, dstStride)
            for r in 0..<rows {
                memcpy(dst + r * dstStride, src + r * srcStride, n)
            }
        }
    }

    /// A frame detached from the capture pool, with the metadata we need later.
    struct DetachedFrame {
        let pixelBuffer: CVPixelBuffer
        let time: CMTime
        let attachments: [String: Any]

        var image: CIImage {
            CIImage(cvPixelBuffer: pixelBuffer)
        }

        var exif: [String: Any] {
            attachments[kCGImagePropertyExifDictionary as String] as? [String: Any] ?? [:]
        }

        var iso: Float {
            ((exif[kCGImagePropertyExifISOSpeedRatings as String] as? [NSNumber])?.first?.floatValue) ?? 0
        }
    }

    static func detach(_ sb: CMSampleBuffer) -> DetachedFrame? {
        guard let pb = CMSampleBufferGetImageBuffer(sb), let copy = deepCopy(pb) else { return nil }
        return DetachedFrame(pixelBuffer: copy,
                             time: CMSampleBufferGetPresentationTimeStamp(sb),
                             attachments: SampleMetadata.attachments(of: sb))
    }

    static func makePool(width: Int, height: Int, format: OSType, minimumCount: Int = 3) -> CVPixelBufferPool? {
        let attrs: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: format,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
            kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any],
            kCVPixelBufferMetalCompatibilityKey as String: true,
        ]
        let poolAttrs: [String: Any] = [kCVPixelBufferPoolMinimumBufferCountKey as String: minimumCount]
        var pool: CVPixelBufferPool?
        CVPixelBufferPoolCreate(kCFAllocatorDefault, poolAttrs as CFDictionary, attrs as CFDictionary, &pool)
        return pool
    }

    static func makeSampleBuffer(pixelBuffer: CVPixelBuffer, time: CMTime, duration: CMTime) -> CMSampleBuffer? {
        var format: CMVideoFormatDescription?
        CMVideoFormatDescriptionCreateForImageBuffer(allocator: kCFAllocatorDefault, imageBuffer: pixelBuffer, formatDescriptionOut: &format)
        guard let format else { return nil }
        var timing = CMSampleTimingInfo(duration: duration, presentationTimeStamp: time, decodeTimeStamp: .invalid)
        var sb: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(allocator: kCFAllocatorDefault, imageBuffer: pixelBuffer,
                                                 formatDescription: format, sampleTiming: &timing, sampleBufferOut: &sb)
        return sb
    }

    /// Returns a copy of `sb` with every sample's timing shifted by `offset`.
    static func retimed(_ sb: CMSampleBuffer, offset: CMTime) -> CMSampleBuffer? {
        var count: CMItemCount = 0
        CMSampleBufferGetSampleTimingInfoArray(sb, entryCount: 0, arrayToFill: nil, entriesNeededOut: &count)
        var infos = [CMSampleTimingInfo](repeating: CMSampleTimingInfo(), count: max(count, 1))
        CMSampleBufferGetSampleTimingInfoArray(sb, entryCount: count, arrayToFill: &infos, entriesNeededOut: &count)
        for i in 0..<infos.count {
            if infos[i].presentationTimeStamp.isValid { infos[i].presentationTimeStamp = infos[i].presentationTimeStamp - offset }
            if infos[i].decodeTimeStamp.isValid { infos[i].decodeTimeStamp = infos[i].decodeTimeStamp - offset }
        }
        var out: CMSampleBuffer?
        CMSampleBufferCreateCopyWithNewTiming(allocator: kCFAllocatorDefault, sampleBuffer: sb,
                                              sampleTimingEntryCount: infos.count, sampleTimingArray: &infos,
                                              sampleBufferOut: &out)
        return out
    }

    /// Returns a copy of `sb` placed at an absolute presentation time (single-sample buffers).
    static func retimed(_ sb: CMSampleBuffer, to time: CMTime, duration: CMTime) -> CMSampleBuffer? {
        var info = CMSampleTimingInfo(duration: duration, presentationTimeStamp: time, decodeTimeStamp: .invalid)
        var out: CMSampleBuffer?
        CMSampleBufferCreateCopyWithNewTiming(allocator: kCFAllocatorDefault, sampleBuffer: sb,
                                              sampleTimingEntryCount: 1, sampleTimingArray: &info, sampleBufferOut: &out)
        return out
    }
}

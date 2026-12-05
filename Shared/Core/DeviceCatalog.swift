import AVFoundation
import CoreMedia

/// Finds the right camera for each mode, computes the lens buttons shown above the
/// shutter (.5 / 1 / 2 / 4 / 8 ...), and picks capture formats.
enum DeviceCatalog {

    // MARK: Devices

    static func device(for mode: CaptureMode, position: CameraPosition) -> AVCaptureDevice? {
        let types: [AVCaptureDevice.DeviceType]
        switch (position, mode) {
        case (.back, .cinematic):
            types = [.builtInDualWideCamera, .builtInDualCamera, .builtInTripleCamera, .builtInWideAngleCamera]
        case (.back, .portrait):
            types = [.builtInDualWideCamera, .builtInDualCamera, .builtInTripleCamera, .builtInWideAngleCamera]
        case (.back, _):
            types = [.builtInTripleCamera, .builtInDualWideCamera, .builtInDualCamera, .builtInWideAngleCamera]
        case (.front, _):
            types = [.builtInTrueDepthCamera, .builtInWideAngleCamera, .builtInUltraWideCamera]
        }
        let discovery = AVCaptureDevice.DiscoverySession(deviceTypes: types, mediaType: .video, position: position.avPosition)
        for type in types {
            if let d = discovery.devices.first(where: { $0.deviceType == type }) { return d }
        }
        return discovery.devices.first
    }

    static var hasFrontCamera: Bool {
        !AVCaptureDevice.DiscoverySession(deviceTypes: [.builtInTrueDepthCamera, .builtInWideAngleCamera, .builtInUltraWideCamera],
                                          mediaType: .video, position: .front).devices.isEmpty
    }

    // MARK: Zoom stops

    /// Multiplier between `videoZoomFactor` and the zoom value users see.
    static func displayMultiplier(for device: AVCaptureDevice) -> CGFloat {
        let m = device.displayVideoZoomFactorMultiplier
        return m > 0 ? m : 1
    }

    static func hasHighResolutionSensor(_ device: AVCaptureDevice) -> Bool {
        device.formats.contains { f in f.supportedMaxPhotoDimensions.contains { $0.width >= 8000 } }
    }

    static func zoomStops(for device: AVCaptureDevice, mode: CaptureMode) -> [ZoomStop] {
        let m = displayMultiplier(for: device)
        var stops: [ZoomStop] = []
        let constituents = device.isVirtualDevice ? device.constituentDevices : [device]
        let switchOvers = device.virtualDeviceSwitchOverVideoZoomFactors.map { CGFloat(truncating: $0) }
        let deviceFactors: [CGFloat] = [1] + switchOvers

        for (index, constituent) in constituents.enumerated() where index < deviceFactors.count {
            let deviceFactor = deviceFactors[index]
            let display = (deviceFactor * m * 10).rounded() / 10
            stops.append(ZoomStop(displayFactor: display, deviceFactor: deviceFactor, isSensorCrop: false))
            // 48 MP sensors offer a 2x "optical quality" crop (main 1x -> 2x, 4x tele -> 8x).
            if constituent.deviceType != .builtInUltraWideCamera, hasHighResolutionSensor(constituent) {
                let cropFactor = deviceFactor * 2
                let nextOptical = index + 1 < deviceFactors.count ? deviceFactors[index + 1] : .greatestFiniteMagnitude
                if cropFactor < nextOptical - 0.01, cropFactor <= device.maxAvailableVideoZoomFactor {
                    stops.append(ZoomStop(displayFactor: (cropFactor * m * 10).rounded() / 10, deviceFactor: cropFactor, isSensorCrop: true))
                }
            }
        }

        switch mode {
        case .portrait:
            // Portrait offers the main lens and its 2x crop / telephoto.
            stops = stops.filter { $0.displayFactor >= 1 }
            if stops.count == 1, let one = stops.first, one.deviceFactor * 2 <= device.maxAvailableVideoZoomFactor {
                stops.append(ZoomStop(displayFactor: one.displayFactor * 2, deviceFactor: one.deviceFactor * 2, isSensorCrop: true))
            }
            stops = Array(stops.prefix(3))
        case .cinematic:
            stops = stops.filter { $0.displayFactor >= 1 }.prefix(2).map { $0 }
        default:
            break
        }
        if stops.isEmpty { stops = [ZoomStop(displayFactor: m, deviceFactor: 1, isSensorCrop: false)] }
        return stops
    }

    static func maxDisplayZoom(for device: AVCaptureDevice, stops: [ZoomStop], mode: CaptureMode) -> CGFloat {
        let m = displayMultiplier(for: device)
        let longest = stops.map(\.displayFactor).max() ?? 1
        let cap: CGFloat
        switch mode {
        case .portrait, .cinematic: cap = longest
        case .video, .slomo, .timelapse: cap = max(longest * 3, 6)
        default: cap = max(longest * 5, 10)
        }
        return min(device.maxAvailableVideoZoomFactor * m, cap)
    }

    // MARK: Formats

    struct FormatRequest {
        var width: Int32? = nil
        var height: Int32? = nil
        var fourThreeMax: Bool = false
        var minFrameRate: Double = 30
        var pixelFormat: OSType? = nil
        var colorSpace: AVCaptureColorSpace? = nil
        var needsDepth = false
        var needsCinematic = false
        var stabilization: AVCaptureVideoStabilizationMode? = nil
        var maxWidth: Int32 = 4032
    }

    static func subtype(_ format: AVCaptureDevice.Format) -> OSType {
        CMFormatDescriptionGetMediaSubType(format.formatDescription)
    }

    static func dims(_ format: AVCaptureDevice.Format) -> CMVideoDimensions {
        CMVideoFormatDescriptionGetDimensions(format.formatDescription)
    }

    static func supportsFrameRate(_ format: AVCaptureDevice.Format, _ fps: Double) -> Bool {
        format.videoSupportedFrameRateRanges.contains { $0.maxFrameRate >= fps - 0.01 && $0.minFrameRate <= fps + 0.01 }
    }

    static func bestFormat(for device: AVCaptureDevice, _ r: FormatRequest) -> AVCaptureDevice.Format? {
        let candidates = device.formats.filter { f in
            guard supportsFrameRate(f, r.minFrameRate) else { return false }
            if r.needsDepth && f.supportedDepthDataFormats.isEmpty { return false }
            if r.needsCinematic && !f.isCinematicVideoCaptureSupported { return false }
            if let s = r.stabilization, !f.isVideoStabilizationModeSupported(s) { return false }
            let d = dims(f)
            if d.width > r.maxWidth { return false }
            if let w = r.width, let h = r.height { return d.width == w && d.height == h }
            if r.fourThreeMax { return d.width * 3 == d.height * 4 }
            return true
        }

        func score(_ f: AVCaptureDevice.Format) -> Double {
            var s = 0.0
            let d = dims(f)
            if r.fourThreeMax { s += Double(d.width) * Double(d.height) / 1_000_000 * 10 }
            if let pf = r.pixelFormat, subtype(f) == pf { s += 50 }
            if let cs = r.colorSpace, f.supportedColorSpaces.contains(cs) { s += 30 }
            if !f.isVideoBinned { s += 15 }
            if f.isHighestPhotoQualitySupported { s += 5 }
            if r.needsDepth {
                let best = f.supportedDepthDataFormats.map { dims($0).width }.max() ?? 0
                s += Double(best) / 100
            }
            // Prefer formats whose max frame rate is close to what we need (less sensor cropping/binning).
            let maxRate = f.videoSupportedFrameRateRanges.map(\.maxFrameRate).max() ?? r.minFrameRate
            s -= max(0, maxRate - r.minFrameRate) / 30
            return s
        }
        return candidates.max { score($0) < score($1) }
    }

    static func depthFormat(for format: AVCaptureDevice.Format) -> AVCaptureDevice.Format? {
        format.supportedDepthDataFormats
            .filter { subtype($0) == kCVPixelFormatType_DisparityFloat16 }
            .max { dims($0).width < dims($1).width }
    }

    static func availableVideoFrameRates(for device: AVCaptureDevice, resolution: VideoResolution) -> [Int] {
        let wanted = [24, 25, 30, 60, 100, 120]
        return wanted.filter { fps in
            device.formats.contains { f in
                let d = dims(f)
                return d.width == resolution.width && d.height == resolution.height && supportsFrameRate(f, Double(fps))
            }
        }
    }

    static func supportsResolution(_ device: AVCaptureDevice, _ res: VideoResolution, fps: Int) -> Bool {
        device.formats.contains { f in
            let d = dims(f)
            return d.width == res.width && d.height == res.height && supportsFrameRate(f, Double(fps))
        }
    }

    static func slomoRates(for device: AVCaptureDevice) -> [(VideoResolution, Int)] {
        var result: [(VideoResolution, Int)] = []
        for res in [VideoResolution.hd1080, .uhd4K] {
            for fps in [120, 240] where supportsResolution(device, res, fps: fps) {
                result.append((res, fps))
            }
        }
        return result
    }
}

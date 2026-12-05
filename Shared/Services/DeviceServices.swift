import CoreLocation
import CoreMotion
import UIKit

// MARK: - Location

final class LocationProvider: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let lock = NSLock()
    private var _location: CLLocation?

    var location: CLLocation? {
        lock.lock(); defer { lock.unlock() }
        guard let l = _location, abs(l.timestamp.timeIntervalSinceNow) < 120 else { return nil }
        return l
    }

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 10
    }

    func start() {
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse: manager.startUpdatingLocation()
        default: break
        }
    }

    func stop() { manager.stopUpdatingLocation() }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways {
            manager.startUpdatingLocation()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let last = locations.last else { return }
        lock.lock(); _location = last; lock.unlock()
    }
}

// MARK: - Motion: physical orientation, level and steadiness

struct MotionSample: Equatable {
    var orientation: PhysicalOrientation = .portrait
    /// Roll of the horizon relative to the current orientation, in degrees (0 = level).
    var horizonDegrees: Double = 0
    /// Whether the phone is pointing straight down/up (flat), with the tilt offsets.
    var isFlat = false
    var flatOffset = CGPoint.zero
    /// Rotation rate magnitude (rad/s), low values mean steady / tripod.
    var rotationRate: Double = 0
    /// Yaw (rad), used to guide panoramas.
    var yaw: Double = 0
    var pitch: Double = 0
}

final class MotionMonitor {
    private let manager = CMMotionManager()
    private let queue = OperationQueue()
    private let lock = NSLock()
    private var _sample = MotionSample()
    private var steadySince: Date?
    var onUpdate: ((MotionSample) -> Void)?

    var sample: MotionSample {
        lock.lock(); defer { lock.unlock() }
        return _sample
    }

    /// True after the device has been nearly motionless for a second (tripod / resting).
    var isSteady: Bool {
        lock.lock(); defer { lock.unlock() }
        guard let s = steadySince else { return false }
        return Date().timeIntervalSince(s) > 1
    }

    init() {
        queue.maxConcurrentOperationCount = 1
        queue.qualityOfService = .userInteractive
    }

    func start() {
        guard manager.isDeviceMotionAvailable, !manager.isDeviceMotionActive else { return }
        manager.deviceMotionUpdateInterval = 1.0 / 30
        manager.startDeviceMotionUpdates(using: .xArbitraryZVertical, to: queue) { [weak self] motion, _ in
            guard let self, let motion else { return }
            self.process(motion)
        }
    }

    func stop() { manager.stopDeviceMotionUpdates() }

    private func process(_ m: CMDeviceMotion) {
        let g = m.gravity
        var s = sample
        // Orientation with hysteresis, independent of the system rotation lock.
        let flat = abs(g.z) > 0.85
        if !flat {
            let angle = atan2(g.x, -g.y) * 180 / .pi  // 0 = portrait, 90 = landscape (top to the left)...
            let candidate: PhysicalOrientation
            switch angle {
            case -50...50: candidate = .portrait
            case 50...130: candidate = .landscapeRight
            case -130 ..< -50: candidate = .landscapeLeft
            default: candidate = .portraitUpsideDown
            }
            // Require a clear margin before switching away from the current orientation.
            let margin: Double
            switch s.orientation {
            case .portrait: margin = abs(angle)
            case .landscapeRight: margin = abs(angle - 90)
            case .landscapeLeft: margin = abs(angle + 90)
            case .portraitUpsideDown: margin = 180 - abs(angle)
            }
            if candidate != s.orientation && margin > 55 { s.orientation = candidate }

            switch s.orientation {
            case .portrait: s.horizonDegrees = angle
            case .landscapeRight: s.horizonDegrees = angle - 90
            case .landscapeLeft: s.horizonDegrees = angle + 90
            case .portraitUpsideDown: s.horizonDegrees = angle > 0 ? angle - 180 : angle + 180
            }
        }
        s.isFlat = flat
        s.flatOffset = CGPoint(x: g.x, y: g.y)
        let r = m.rotationRate
        s.rotationRate = sqrt(r.x * r.x + r.y * r.y + r.z * r.z)
        s.yaw = m.attitude.yaw
        s.pitch = m.attitude.pitch

        lock.lock()
        _sample = s
        if s.rotationRate < 0.03 {
            if steadySince == nil { steadySince = Date() }
        } else {
            steadySince = nil
        }
        lock.unlock()
        onUpdate?(s)
    }
}

// MARK: - Haptics

enum Haptics {
    private static let light = UIImpactFeedbackGenerator(style: .light)
    private static let rigid = UIImpactFeedbackGenerator(style: .rigid)
    private static let soft = UIImpactFeedbackGenerator(style: .soft)
    private static let selection = UISelectionFeedbackGenerator()
    private static let notification = UINotificationFeedbackGenerator()
    static var captureEnabled = true

    static func prepare() {
        light.prepare(); rigid.prepare(); selection.prepare()
    }

    static func shutter() {
        guard captureEnabled else { return }
        rigid.impactOccurred(intensity: 0.7)
        rigid.prepare()
    }

    static func tick() {
        selection.selectionChanged()
        selection.prepare()
    }

    static func tap() {
        light.impactOccurred(intensity: 0.8)
        light.prepare()
    }

    static func soft(_ intensity: CGFloat = 0.6) {
        soft.impactOccurred(intensity: intensity)
    }

    static func success() { notification.notificationOccurred(.success) }
    static func warning() { notification.notificationOccurred(.warning) }
}

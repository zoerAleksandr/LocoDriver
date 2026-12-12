import Combine
import CoreLocation
import Foundation

/// Speed is a GPS estimate independent of path matching; a stale/invalid fix is never zero.
enum ProfileGPSSpeed {
    static func kmh(metersPerSecond: Double, accuracy: Double, fixAge: TimeInterval) -> Int? {
        guard metersPerSecond.isFinite, (0...170).contains(metersPerSecond), accuracy.isFinite,
              (0...2.5).contains(accuracy), (-2...5).contains(fixAge) else { return nil }
        return Int((metersPerSecond * 3.6).rounded())
    }
}

@MainActor
final class ProfileGPSMonitor: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    enum Status: Equatable {
        case idle, searching, disabled, unavailable, weak, good, unbound, noAxis

        var warning: String? {
            switch self {
            case .idle, .good: return nil
            case .searching: return "Поиск GPS"
            case .disabled: return "Геопозиция выключена"
            case .unavailable: return "Нет сигнала GPS"
            case .weak: return "Слабый GPS"
            case .unbound: return "Нет привязки к участку"
            case .noAxis: return "Нет оси для GPS"
            }
        }
    }

    struct Match: Equatable {
        let axisKm: Double
        let timestamp: Date
    }

    struct VoiceFix: Equatable {
        let axisKm: Double
        let timestamp: Date
        let receivedMs: Int64
        let speedKmh: Double
        let latitude: Double
        let longitude: Double
        let accuracy: Double
    }

    struct State: Equatable {
        let status: Status
        var position: Double? = nil
        var positionTimestamp: Date? = nil

        var matchedPosition: Match? {
            guard status == .good, let position, let positionTimestamp else { return nil }
            return Match(axisKm: position, timestamp: positionTimestamp)
        }
        var lastKnownPosition: Double? = nil
        var speedKmh: Int? = nil
        var voiceFix: VoiceFix? = nil
    }

    @Published private(set) var state = State(status: .idle)
    private var lastOnAxisPosition: Double?
    private var service: CLLocationManager?
    private var axis: ProfileGPSAxis?
    private var last: CLLocation?
    private var lastReceivedMs: Int64 = 0
    private var lastSpeedFix: CLLocation?
    private var started = Date()
    private var timer: Task<Void, Never>?

    func start(axis: ProfileGPSAxis?) {
        guard service == nil else { return }
        self.axis = axis
        started = Date()
        let manager = CLLocationManager()
        service = manager
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = kCLDistanceFilterNone
        manager.activityType = .otherNavigation
        manager.pausesLocationUpdatesAutomatically = false
        manager.delegate = self
        authorize(manager)
        timer = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled, let self else { return }
                self.resolve()
            }
        }
    }

    func stop(clearPosition: Bool = false) {
        timer?.cancel()
        timer = nil
        service?.stopUpdatingLocation()
        service?.delegate = nil
        service = nil
        last = nil
        lastReceivedMs = 0
        lastSpeedFix = nil
        axis = nil
        if clearPosition { lastOnAxisPosition = nil }
        update(.init(status: .idle))
    }

    private func authorize(_ manager: CLLocationManager) {
        guard service === manager else { return }
        #if DEBUG && targetEnvironment(simulator)
        if ProcessInfo.processInfo.arguments.contains("-qaWeakProfileGPS") { resolve(); return }
        #endif
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse: manager.startUpdatingLocation()
        default: manager.stopUpdatingLocation(); last = nil; lastSpeedFix = nil
        }
        resolve()
    }

    private func update(_ newState: State) {
        var next = newState
        switch next.status {
        case .good:
            lastOnAxisPosition = next.position
        case .searching, .weak, .unavailable:
            next.lastKnownPosition = lastOnAxisPosition
        case .disabled, .unbound, .noAxis:
            lastOnAxisPosition = nil
        case .idle:
            break
        }
        if next != state { state = next }
    }

    private func resolve() {
        guard let service else { return }
        #if DEBUG && targetEnvironment(simulator)
        if ProcessInfo.processInfo.arguments.contains("-qaWeakProfileGPS") {
            update(.init(status: .weak))
            return
        }
        #endif
        if service.authorizationStatus == .denied || service.authorizationStatus == .restricted {
            update(.init(status: .disabled))
            return
        }
        let now = Date()
        guard let last, (-2...12).contains(now.timeIntervalSince(last.timestamp)) else {
            update(.init(status: now.timeIntervalSince(started) < 10 ? .searching : .unavailable))
            return
        }
        guard service.accuracyAuthorization == .fullAccuracy else {
            lastSpeedFix = nil
            update(.init(status: .weak))
            return
        }
        // A position fix can be useful on the chart even when that sample has no speed.
        // Keep only a real, still-fresh speed measurement, independently of axis matching.
        let speed = lastSpeedFix.flatMap { measuredSpeed(from: $0, now: now) }
        guard (0...25).contains(last.horizontalAccuracy) else {
            update(.init(status: .weak, speedKmh: speed))
            return
        }
        guard let axis else { update(.init(status: .noAxis, speedKmh: speed)); return }
        guard let km = axis.position(latitude: last.coordinate.latitude, longitude: last.coordinate.longitude,
                                     accuracy: last.horizontalAccuracy) else {
            update(.init(status: .unbound, speedKmh: speed))
            return
        }
        let voice = (lastReceivedMs > 0 && measuredSpeed(from: last, now: now) != nil)
            ? VoiceFix(axisKm: km, timestamp: last.timestamp, receivedMs: lastReceivedMs, speedKmh: last.speed * 3.6,
                       latitude: last.coordinate.latitude, longitude: last.coordinate.longitude, accuracy: last.horizontalAccuracy)
            : nil
        update(.init(status: .good, position: km, positionTimestamp: last.timestamp, speedKmh: speed, voiceFix: voice))
    }

    private func measuredSpeed(from fix: CLLocation, now: Date) -> Int? {
        ProfileGPSSpeed.kmh(metersPerSecond: fix.speed, accuracy: fix.speedAccuracy,
                            fixAge: now.timeIntervalSince(fix.timestamp))
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        authorize(manager)
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard service === manager else { return }
        let now = Date()
        for fix in locations where CLLocationCoordinate2DIsValid(fix.coordinate)
            && fix.horizontalAccuracy.isFinite && fix.horizontalAccuracy >= 0
            && (-2...12).contains(now.timeIntervalSince(fix.timestamp)) {
            if last.map({ $0.timestamp < fix.timestamp }) ?? true {
                last = fix
                lastReceivedMs = Int64(ProcessInfo.processInfo.systemUptime * 1000)
            }
            if manager.accuracyAuthorization == .fullAccuracy, measuredSpeed(from: fix, now: now) != nil,
               lastSpeedFix.map({ $0.timestamp <= fix.timestamp }) ?? true {
                lastSpeedFix = fix
            }
        }
        resolve()
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        guard service === manager else { return }
        if (error as? CLError)?.code == .denied { last = nil; lastSpeedFix = nil; resolve() }
    }
}

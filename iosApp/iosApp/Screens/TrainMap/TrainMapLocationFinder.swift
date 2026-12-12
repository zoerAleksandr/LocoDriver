import Combine
import CoreLocation
import Foundation

struct TrainMapLocationFix: Equatable {
    let id = UUID()
    let latitude: Double
    let longitude: Double
    let accuracy: Double
    var speedKmh: Double? = nil
    var timestamp: Date = .now

    var coordinate: CLLocationCoordinate2D { .init(latitude: latitude, longitude: longitude) }
    var zoom: Double {
        switch accuracy {
        case ...100: return 15
        case ...500: return 14
        case ...1_500: return 13
        default: return 11
        }
    }
}

/// Explicit map location request or foreground-only updates for ETA.
@MainActor
final class TrainMapLocationFinder: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    enum Issue: String, Identifiable {
        case denied, restricted, unavailable
        var id: String { rawValue }
        var message: String {
            switch self {
            case .denied: return "Разрешите «Машинисту» доступ к геопозиции в настройках iPhone."
            case .restricted: return "Доступ к геопозиции ограничен настройками iPhone."
            case .unavailable: return "Не удалось определить местоположение. Проверьте службы геолокации и попробуйте снова."
            }
        }
    }

    @Published private(set) var busy = false
    @Published private(set) var live = false
    @Published private(set) var fix: TrainMapLocationFix?
    @Published var issue: Issue?
    private var manager: CLLocationManager?
    private var requestedAuthorization = false
    private var requestedFix = false
    private var timeout: Task<Void, Never>?

    func locate(continuously: Bool = false) {
        guard !busy, !live else { return }
        issue = nil
        #if DEBUG
        let arguments = ProcessInfo.processInfo.arguments
        if arguments.contains("-trainMapLocationDeniedUITest") { issue = .denied; return }
        if arguments.contains("-trainMapLocationUITest") {
            fix = .init(latitude: 55.7651, longitude: 37.6044, accuracy: 10)
            return
        }
        #endif
        busy = true
        live = continuously
        let service = CLLocationManager()
        manager = service
        service.desiredAccuracy = kCLLocationAccuracyBest
        service.distanceFilter = continuously ? 5 : kCLDistanceFilterNone
        service.delegate = self
        checkAuthorization(service)
    }

    func cancel() {
        timeout?.cancel()
        timeout = nil
        manager?.delegate = nil
        manager?.stopUpdatingLocation()
        manager = nil
        busy = false
        live = false
        requestedAuthorization = false
        requestedFix = false
    }

    private func checkAuthorization(_ service: CLLocationManager) {
        guard manager === service else { return }
        switch service.authorizationStatus {
        case .notDetermined:
            guard !requestedAuthorization else { return }
            requestedAuthorization = true
            service.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            guard !requestedFix else { return }
            requestedFix = true
            timeout = Task { [weak self, weak service] in
                try? await Task.sleep(nanoseconds: 15_000_000_000)
                guard !Task.isCancelled, let self, let service, self.manager === service else { return }
                self.finish(.unavailable)
            }
            if live { service.startUpdatingLocation() }
            else { service.requestLocation() }
        case .denied: finish(.denied)
        case .restricted: finish(.restricted)
        @unknown default: finish(.unavailable)
        }
    }

    private func finish(_ issue: Issue) {
        cancel()
        self.issue = issue
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        checkAuthorization(manager)
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard self.manager === manager else { return }
        guard let location = locations.reversed().first(where: {
            CLLocationCoordinate2DIsValid($0.coordinate) && $0.horizontalAccuracy >= 0 &&
                abs($0.timestamp.timeIntervalSinceNow) <= 30
        }) else { if !live { finish(.unavailable) }; return }
        if live { timeout?.cancel(); timeout = nil; busy = false }
        else { cancel() }
        fix = .init(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude,
                    accuracy: location.horizontalAccuracy,
                    speedKmh: location.speed >= 0 && location.speedAccuracy >= 0 && location.speedAccuracy <= 2.5 ? location.speed * 3.6 : nil, timestamp: location.timestamp)
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        guard self.manager === manager else { return }
        if (error as? CLError)?.code == .denied {
            finish(manager.authorizationStatus == .restricted ? .restricted : .denied)
        } else if !live || (error as? CLError)?.code != .locationUnknown {
            finish(.unavailable)
        }
    }
}

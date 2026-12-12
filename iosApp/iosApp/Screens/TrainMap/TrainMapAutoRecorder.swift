import Combine
import ComposeApp
import CoreLocation
import SwiftUI

/// One user-started session per device. The map can close without stopping Core Location.
@MainActor
final class TrainMapAutoRecorder: NSObject, ObservableObject, @preconcurrency CLLocationManagerDelegate {
    static let shared = TrainMapAutoRecorder()

    @Published private(set) var recordingTrainID: String?
    @Published private(set) var latestFix: TrainMapLocationFix?
    @Published private(set) var speedKmh: Double?
    @Published private(set) var running = false
    @Published private(set) var starting = false
    @Published private(set) var interrupted = false
    @Published private(set) var trackRevision = 0
    @Published private(set) var savesTrack = false
    @Published private(set) var savedOptions: TrainAutoRecordOptions?
    @Published private(set) var recordsStations = false
    @Published private(set) var signalWeak = false
    @Published var message: String?
    private let source = IosViewModelHelper.shared.getTrainAutoRecordSource()
    private var service: CLLocationManager?
    private var authRequest = false
    private var sourceTask: Task<Void, Never>?
    private var watchdog: Task<Void, Never>?
    private var stream: AsyncStream<CLLocation>.Continuation?
    private var requestedTrainID: String?
    private var requestedOptions = TrainAutoRecordOptions.standard(savingTrack: false)
    private var activeID: String?
    private var targetDeadline: Int64 = 0
    private var lastAccepted: Date?
    private var lastRefresh = Date.distantPast
    private var previousAuthorization: Bool?
    private let preferences = UserDefaults.standard
    private static let deadlineKey = "trainAutoRecord.activeDeadline"
    private static let targetKey = "trainAutoRecord.activeTrain"
    private static let optionsKey = "trainAutoRecord.activeOptions"
    private static let savedOptionsKey = "trainAutoRecord.defaultOptions"

    private override init() {
        super.init()
        savedOptions = .init(savedValue: preferences.object(forKey: Self.savedOptionsKey) as? Int)
        interrupted = preferences.double(forKey: Self.deadlineKey) > Date().timeIntervalSince1970 * 1000
        if interrupted { recordingTrainID = preferences.string(forKey: Self.targetKey) }
    }

    func authenticationChanged(_ authorized: Bool) {
        defer { previousAuthorization = authorized }
        if let previousAuthorization, previousAuthorization != authorized,
           running || starting || interrupted {
            stop("Автозапись остановлена: изменился вход в аккаунт.")
        }
    }

    var hasTrackConsent: Bool { source.savesTracks() }

    // Called only by the explicit “Разрешить” button in the separate consent confirmation.
    func grantTrackConsentAfterConfirmation() { source.setTrackConsent(enabled: true) }

    func saveOptions(_ options: TrainAutoRecordOptions) {
        guard options.canStart, !options.track || hasTrackConsent else { return }
        savedOptions = options
        preferences.set(options.rawValue, forKey: Self.savedOptionsKey)
    }

    func quickAction(trainID: String?) -> TrainAutoRecordOptions.QuickAction {
        TrainAutoRecordOptions.quickAction(saved: savedOptions, consent: hasTrackConsent, starting: starting,
                    running: running, otherTrain: conflicts(with: trainID))
    }


    func canResume(trainID: String?) -> Bool {
        interrupted && (trainID == nil || trainID == recordingTrainID)
    }

    func conflicts(with trainID: String?) -> Bool {
        running && trainID != nil && trainID != recordingTrainID
    }

    func initialOptions(trainID: String?) -> TrainAutoRecordOptions {
        if canResume(trainID: trainID) {
            let saved = preferences.object(forKey: Self.optionsKey) as? Int
            return .restored(saved, consent: hasTrackConsent, hasTrain: recordingTrainID != nil)
        }
        if conflicts(with: trainID) { return .init(track: savesTrack, stations: recordsStations || !savesTrack) }
        return savedOptions ?? .firstRun
    }

    func start(trainID: String?, options: TrainAutoRecordOptions, replacing: Bool = false) {
        guard options.canStart, !starting else { return }
        guard !options.track || hasTrackConsent else {
            message = "Сначала разрешите сохранение треков в настройках автозаписи."
            return
        }
        let switching = conflicts(with: trainID)
        guard !running || (switching && replacing) else { return }
        let resume = canResume(trainID: trainID)
        let deadline = switching ? targetDeadline : resume
            ? Int64(preferences.double(forKey: Self.deadlineKey))
            : Self.milliseconds(Date()) + 43_200_000
        let target = resume ? (recordingTrainID ?? "") : trainID
        if switching { stop() }
        requestedTrainID = target
        requestedOptions = options
        targetDeadline = deadline
        interrupted = false
        starting = true
        message = nil
        let manager = CLLocationManager()
        service = manager
        authRequest = false
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = kCLDistanceFilterNone
        manager.activityType = .otherNavigation
        manager.pausesLocationUpdatesAutomatically = false
        authorize(manager)
    }

    private func authorize(_ manager: CLLocationManager) {
        guard service === manager else { return }
        switch manager.authorizationStatus {
        case .notDetermined:
            guard !authRequest else { return }
            authRequest = true
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            guard manager.accuracyAuthorization == .fullAccuracy else {
                stop("Для автозаписи нужна точная геопозиция. Включите её для «Машиниста» в Настройках.")
                return
            }
            guard starting, sourceTask == nil else { return }
            begin(manager)
        case .denied, .restricted:
            stop("Автозапись остановлена: нет доступа к геопозиции. Проверьте настройки iPhone.")
        @unknown default:
            stop("Автозапись недоступна: неизвестное состояние геопозиции.")
        }
    }

    private func begin(_ manager: CLLocationManager) {
        let id = UUID().uuidString
        activeID = id
        let target = requestedTrainID
        let deadline = targetDeadline
        let options = requestedOptions
        let fixes = AsyncStream<CLLocation>(bufferingPolicy: .bufferingNewest(32)) { self.stream = $0 }
        sourceTask = Task { [weak self, weak manager] in
            guard let self, let manager else { return }
            do {
                guard !options.track || hasTrackConsent else {
                    if activeID == id { stop("Сохранение треков не разрешено.") }
                    return
                }
                guard let state = try await source.begin(token: id, requestedTrain: target,
                    now: Self.milliseconds(Date()), expiresAt: deadline,
                    saveTrack: options.track, recordStations: options.stations) else {
                    if activeID == id {
                        stop(target == nil && !options.track
                             ? "Нет текущего поезда или маршрута для записи прибытий и отправлений."
                             : "Не удалось начать запись: поезд недоступен или время сеанса истекло.")
                    }
                    return
                }
                guard !Task.isCancelled, service === manager, activeID == id else {
                    try? await source.end(token: id)
                    return
                }
                starting = false
                running = true
                savesTrack = state.savesTrack
                recordsStations = state.recordsStations
                updateTarget(state.trainId, deadline: deadline)
                signalWeak = false
                lastAccepted = nil
                lastRefresh = .distantPast
                manager.allowsBackgroundLocationUpdates = true
                manager.showsBackgroundLocationIndicator = true
                manager.startUpdatingLocation()
                monitor(id)
                if options.stations && !state.recordsStations {
                    message = "Поезда нет. Записывается только трек."
                }
                for await fix in fixes {
                    guard !Task.isCancelled, activeID == id else { break }
                    let speed = Self.usableSpeed(fix)
                    let result = try await source.ingest(token: id, time: Self.milliseconds(fix.timestamp),
                        now: Self.milliseconds(Date()), latitude: fix.coordinate.latitude, longitude: fix.coordinate.longitude,
                        accuracy: Float(fix.horizontalAccuracy), speedKmh: speed ?? -1,
                        bearing: fix.courseAccuracy >= 0 && fix.courseAccuracy <= 45 ? Float(fix.course) : -1,
                        altitudeM: fix.verticalAccuracy >= 0 && fix.verticalAccuracy <= 50 ? fix.altitude : .nan)
                    guard !Task.isCancelled, activeID == id else { break }
                    if result.accepted {
                        latestFix = .init(latitude: result.latitude, longitude: result.longitude, accuracy: fix.horizontalAccuracy,
                                          speedKmh: speed, timestamp: fix.timestamp)
                        speedKmh = speed
                        signalWeak = false
                        lastAccepted = Date()
                    }
                    if result.stationChanged || (result.trackChanged && Date().timeIntervalSince(lastRefresh) >= 20) {
                        lastRefresh = Date()
                        trackRevision &+= 1
                    }
                    if let reason = result.finishReason {
                        switch reason {
                        case "arrived": stop("Автозапись закончена: записано прибытие на конечную станцию.")
                        case "removed": stop("Автозапись остановлена: поезд удалён.")
                        default: stop("Автозапись закончена: прошло 12 часов.")
                        }
                        return
                    }
                }
            } catch {
                if activeID == id, !Task.isCancelled {
                    stop("Не удалось сохранить данные автозаписи. Ранее сохранённые точки не удалены.")
                }
            }
        }
    }

    private func monitor(_ id: String) {
        watchdog = Task { [weak self] in
            let started = Date()
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                guard !Task.isCancelled, let self, activeID == id else { break }
                let now = Date()
                if Self.milliseconds(now) >= targetDeadline {
                    stop("Автозапись закончена: прошло 12 часов.")
                    break
                }
                savesTrack = requestedOptions.track && hasTrackConsent
                if !savesTrack && !recordsStations {
                    stop("Автозапись остановлена: согласие на сохранение трека отозвано.")
                    break
                }
                signalWeak = now.timeIntervalSince(lastAccepted ?? started) > 15
                if signalWeak { speedKmh = nil }
            }
        }
    }

    func stop(_ explanation: String? = nil) {
        let hadSession = running || starting || interrupted
        let id = activeID
        activeID = nil
        watchdog?.cancel()
        watchdog = nil
        stream?.finish()
        stream = nil
        sourceTask?.cancel()
        sourceTask = nil
        service?.stopUpdatingLocation()
        service?.delegate = nil
        service = nil
        running = false
        starting = false
        interrupted = false
        signalWeak = false
        savesTrack = false
        recordsStations = false
        speedKmh = nil
        latestFix = nil
        recordingTrainID = nil
        preferences.removeObject(forKey: Self.deadlineKey)
        preferences.removeObject(forKey: Self.targetKey)
        preferences.removeObject(forKey: Self.optionsKey)
        if hadSession { trackRevision &+= 1 }
        if let explanation { message = explanation }
        if let id { Task { try? await source.end(token: id) } }
    }

    private func updateTarget(_ train: String?, deadline: Int64) {
        recordingTrainID = train
        preferences.set(Double(deadline), forKey: Self.deadlineKey)
        preferences.set(train, forKey: Self.targetKey)
        preferences.set(TrainAutoRecordOptions(track: savesTrack, stations: recordsStations).rawValue, forKey: Self.optionsKey)
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) { authorize(manager) }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard service === manager, running else { return }
        for fix in locations { stream?.yield(fix) }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard service === manager else { return }
        if (error as? CLError)?.code == .locationUnknown {
            signalWeak = true
            speedKmh = nil
        } else {
            stop("Автозапись остановлена: iPhone не получает геопозицию.")
        }
    }

    private static func milliseconds(_ date: Date) -> Int64 { Int64(date.timeIntervalSince1970 * 1000) }

    private static func usableSpeed(_ location: CLLocation) -> Double? {
        guard location.speed.isFinite, location.speed >= 0,
              location.speedAccuracy.isFinite, (0...3).contains(location.speedAccuracy) else { return nil }
        return location.speed * 3.6
    }
}

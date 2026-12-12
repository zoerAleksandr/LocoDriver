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
    @Published private(set) var signalWeak = false
    @Published var message: String?
    private let source = IosViewModelHelper.shared.getTrainAutoRecordSource()
    private var service: CLLocationManager?
    private var authRequest = false
    private var sourceTask: Task<Void, Never>?
    private var watchdog: Task<Void, Never>?
    private var stream: AsyncStream<CLLocation>.Continuation?
    private var requestedTrainID: String?
    private var activeID: String?
    private var targetDeadline: Int64 = 0
    private var lastAccepted: Date?
    private var lastRefresh = Date.distantPast
    private var previousAuthorization: Bool?
    private let preferences = UserDefaults.standard
    private static let deadlineKey = "trainAutoRecord.activeDeadline"
    private static let targetKey = "trainAutoRecord.activeTrain"

    private override init() {
        super.init()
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

    var needsConsent: Bool { !source.consentDecided() }
    func decideTrackConsent(_ enable: Bool) { source.setTrackConsent(enabled: enable) }

    func toggle(trainID: String?) {
        guard !starting else { stop(); return }
        guard !running else {
            if let trainID, trainID != recordingTrainID {
                message = "Автозапись уже идёт для другого поезда. Остановите её, чтобы сменить поезд."
            } else {
                stop()
            }
            return
        }
        let resume = interrupted && (trainID == nil || trainID == recordingTrainID)
        requestedTrainID = resume ? recordingTrainID : trainID
        targetDeadline = resume ? Int64(preferences.double(forKey: Self.deadlineKey)) : Self.milliseconds(Date()) + 43_200_000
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

    func switchTarget(to trainID: String) {
        guard running, trainID != recordingTrainID else { return }
        let deadline = targetDeadline
        stop()
        interrupted = true
        updateTarget(trainID, deadline: deadline)
        toggle(trainID: trainID)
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
        let fixes = AsyncStream<CLLocation>(bufferingPolicy: .bufferingNewest(32)) { self.stream = $0 }
        sourceTask = Task { [weak self, weak manager] in
            guard let self, let manager else { return }
            do {
                guard let state = try await source.begin(token: id, requestedTrain: target,
                    now: Self.milliseconds(Date()), expiresAt: deadline) else {
                    if activeID == id { stop("Не удалось начать запись: поезд недоступен или время сеанса истекло.") }
                    return
                }
                guard !Task.isCancelled, service === manager, activeID == id else {
                    try? await source.end(token: id)
                    return
                }
                starting = false
                running = true
                savesTrack = state.savesTrack
                updateTarget(state.trainId, deadline: deadline)
                signalWeak = false
                lastAccepted = nil
                lastRefresh = .distantPast
                manager.allowsBackgroundLocationUpdates = true
                manager.showsBackgroundLocationIndicator = true
                manager.startUpdatingLocation()
                monitor(id)
                if !state.savesTrack {
                    message = state.trainId == nil
                        ? "Без поезда можно сохранить только путь. Для этого нужно согласие в настройках конфиденциальности."
                        : "Путь не сохранится без согласия. Стоянки и отправления выбранного поезда будут записываться."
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
                        if recordingTrainID != result.trainId { updateTarget(result.trainId, deadline: deadline) }
                        savesTrack = source.savesTracks()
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
        speedKmh = nil
        latestFix = nil
        recordingTrainID = nil
        preferences.removeObject(forKey: Self.deadlineKey)
        preferences.removeObject(forKey: Self.targetKey)
        if hadSession { trackRevision &+= 1 }
        if let explanation { message = explanation }
        if let id { Task { try? await source.end(token: id) } }
    }

    private func updateTarget(_ train: String?, deadline: Int64) {
        recordingTrainID = train
        preferences.set(Double(deadline), forKey: Self.deadlineKey)
        preferences.set(train, forKey: Self.targetKey)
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

struct TrainMapAutoRecordControl: View {
    let trainID: String?
    @ObservedObject private var recorder = TrainMapAutoRecorder.shared
    @State private var showConsent = false
    @State private var confirmChangeTarget = false

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 8) {
                Button {
                    if !recorder.running && !recorder.starting && recorder.needsConsent {
                        showConsent = true
                    } else if recorder.running, let trainID, recorder.recordingTrainID != trainID {
                        confirmChangeTarget = true
                    } else {
                        recorder.toggle(trainID: trainID)
                    }
                } label: {
                    Label(title, systemImage: recorder.running ? "stop.circle.fill" : "record.circle")
                }
                .buttonStyle(.bordered)
                .tint(recorder.running ? .red : .accentColor)
                .accessibilityIdentifier("trainMap.autoRecord")
                if recorder.running, recorder.signalWeak {
                    Label("Слабый GPS", systemImage: "location.slash")
                        .foregroundStyle(.orange).font(.caption)
                }
                Spacer(minLength: 0)
                if recorder.running, let speed = recorder.speedKmh {
                    Text("\(speed.formatted(.number.precision(.fractionLength(0)))) км/ч").font(.caption.monospacedDigit())
                }
            }
            if let message = recorder.message {
                Text(message).font(.caption).foregroundStyle(.secondary)
            }
        }
        .confirmationDialog("Переключить автозапись на этот поезд?", isPresented: $confirmChangeTarget, titleVisibility: .visible) {
            if let trainID { Button("Переключить") { recorder.switchTarget(to: trainID) } }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("Данные прежнего поезда сохранятся. Новые точки и времена станций будут относиться к выбранному поезду.")
        }
        .confirmationDialog("Сохранять путь поездки?", isPresented: $showConsent, titleVisibility: .visible) {
            Button("Сохранять путь") { start(savesTrack: true) }
            Button("Только прибытия и отправления") { start(savesTrack: false) }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("При включённой автозаписи iPhone получает геопозицию, в том числе при заблокированном экране. Если сохранять путь, он появится в «Моих треках». Для авторизованного аккаунта действуют настройки синхронизации: треки могут храниться на сервере в зашифрованном виде. Согласие можно отозвать в настройках конфиденциальности.")
        }
    }

    private var title: String {
        if recorder.starting { return "Автозапись запускается…" }
        if recorder.interrupted { return "Возобновить автозапись" }
        if recorder.running, let trainID, trainID != recorder.recordingTrainID { return "Пишется другой поезд" }
        return recorder.running ? "Остановить автозапись" : "Автозапись"
    }

    private func start(savesTrack: Bool) {
        recorder.decideTrackConsent(savesTrack)
        recorder.toggle(trainID: trainID)
    }
}

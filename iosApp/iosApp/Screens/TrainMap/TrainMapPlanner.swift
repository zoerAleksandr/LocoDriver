import ComposeApp
import CryptoKit
import SwiftUI

struct TrainMapGoal: Codable {
    let latitude: Double
    let longitude: Double
    let name: String?
    var planned: Date
    var stop: Bool
    var stopMinutes: Int
    var show: Bool

    init(target: PlanTarget) {
        latitude = target.latitude
        longitude = target.longitude
        name = target.name
        planned = Date().addingTimeInterval(30 * 60)
        stop = false
        stopMinutes = 3
        show = true
    }

    var target: PlanTarget { .init(latitude: latitude, longitude: longitude, name: name) }
}

private struct CachedMapRailVariant: Codable {
    struct Point: Codable {
        let latitude: Double
        let longitude: Double
    }
    let id: String
    let km: Double
    let points: [Point]
    let via: [String]

    init(_ value: IosMapRailVariant) {
        id = value.id; km = value.lengthKm; via = value.via
        points = value.points.map { .init(latitude: $0.latitude, longitude: $0.longitude) }
    }

    var variant: IosMapRailVariant? {
        guard points.count >= 2, km.isFinite, km > 0 else { return nil }
        return .init(id: id, lengthKm: km, points: points.map { .init(latitude: $0.latitude, longitude: $0.longitude) }, via: via)
    }
}

private enum MapRailPlanCache {
    private static let maxBytes = 16_000_000

    private static func file(_ key: String) throws -> URL {
        let manager = FileManager.default
        let root = try manager.url(for: .cachesDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            .appendingPathComponent("RailPlan", isDirectory: true)
        try manager.createDirectory(at: root, withIntermediateDirectories: true)
        return root.appendingPathComponent(key + ".json", isDirectory: false)
    }

    static func load(_ key: String) -> [IosMapRailVariant] {
        do {
            let path = try file(key)
            guard let size = try path.resourceValues(forKeys: [.fileSizeKey]).fileSize,
                  size <= maxBytes else { return [] }
            return try JSONDecoder().decode([CachedMapRailVariant].self, from: Data(contentsOf: path)).compactMap(\.variant)
        } catch { return [] }
    }

    static func save(_ values: [IosMapRailVariant], key: String) {
        guard let data = try? JSONEncoder().encode(values.map(CachedMapRailVariant.init)), data.count <= maxBytes,
              let path = try? file(key) else { return }
        try? data.write(to: path, options: [.atomic, .completeFileProtection])
        let root = path.deletingLastPathComponent()
        let files = (try? FileManager.default.contentsOfDirectory(at: root,
            includingPropertiesForKeys: [.contentModificationDateKey], options: [.skipsHiddenFiles])) ?? []
        let ordered = files.filter { $0.pathExtension == "json" }.sorted {
            ((try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) >
                ((try? $1.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast)
        }
        for item in ordered.dropFirst(10) where item != path { try? FileManager.default.removeItem(at: item) }
    }
}

@MainActor
final class TrainMapPlanner: ObservableObject {
    @Published private(set) var usingCachedRoute = false
    @Published private(set) var variants: [IosMapRailVariant] = []
    @Published private(set) var selectedVariant: IosMapRailVariant?
    @Published private(set) var loading = false
    @Published private(set) var issue: String?
    @Published private(set) var goal: TrainMapGoal?
    @Published private(set) var eta: IosMapEta?
    @Published private(set) var evaluation: IosMapGoalResult?
    private var scope: String?
    private var request = UUID()
    private lazy var source = IosMapPlanningSource(authSession: IosViewModelHelper.shared.getAuthSessionHolder())

    static func signature(_ leg: TrainLeg) -> String {
        ([leg.key] + leg.stops.map { "\($0.name)/\($0.latitude)/\($0.longitude)" }).joined(separator: "|")
    }

    private func key(_ kind: String) -> String? {
        guard let scope else { return nil }
        return "trainMap.plan." + kind + "." + SHA256.hash(data: Data(scope.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    func reset(leg: TrainLeg?, trainID: String?) async {
        let nonce = UUID()
        request = nonce
        variants = []
        usingCachedRoute = false
        selectedVariant = nil
        issue = nil
        goal = nil
        eta = nil
        evaluation = nil
        loading = false
        scope = nil
        guard let leg, let trainID else { return }
        loading = true
        defer { if request == nonce { loading = false } }
        let holder = IosViewModelHelper.shared.getAuthSessionHolder()
        let token = try? await holder.currentToken()
        guard request == nonce, !Task.isCancelled else { return }
        if #available(iOS 17.0, *), let token, let account = IOSProtectedProfileClient.Identity(accessToken: token)?.userID {
            scope = "\(account)|\(trainID)|\(Self.signature(leg))"
            if let key = key("goal"), let data = UserDefaults.standard.data(forKey: key),
               let saved = try? JSONDecoder().decode(TrainMapGoal.self, from: data),
               Date().timeIntervalSince(saved.planned) <= 12 * 3600 { goal = saved }
        }
        let stops = leg.stops
        guard stops.count >= 2,
              let first = stops.first, let last = stops.last,
              first.kind == nil, last.kind == nil else {
            issue = "Укажите координаты крайних станций плеча."
            return
        }
        do {
            let loaded = try await source.routes(stops: stops)
            guard request == nonce, !Task.isCancelled else { return }
            apply(loaded)
            if let cacheKey = key("route"), !loaded.isEmpty { MapRailPlanCache.save(loaded, key: cacheKey) }
        } catch {
            guard request == nonce, !Task.isCancelled else { return }
            if let cacheKey = key("route") {
                let saved = MapRailPlanCache.load(cacheKey)
                if !saved.isEmpty {
                    usingCachedRoute = true
                    apply(saved)
                    return
                }
            }
            issue = "Не удалось проложить плечо. Проверьте соединение и повторите."
        }
    }

    private func apply(_ loaded: [IosMapRailVariant]) {
        variants = loaded
        if let key = key("variant"), let preferred = UserDefaults.standard.string(forKey: key) {
            selectedVariant = loaded.first { $0.id == preferred }
        } else if loaded.count == 1 { selectedVariant = loaded.first }
        if loaded.isEmpty { issue = "Путь по рельсам не найден." }
        else if selectedVariant == nil { issue = "Выберите вариант пути." }
    }

    func choose(_ variant: IosMapRailVariant) {
        guard variants.contains(where: { $0.id == variant.id }) else { return }
        selectedVariant = variant
        issue = nil
        if let key = key("variant") { UserDefaults.standard.set(variant.id, forKey: key) }
    }

    func save(_ goal: TrainMapGoal?) {
        self.goal = goal
        evaluation = nil
        guard let key = key("goal") else { return }
        if let goal, let data = try? JSONEncoder().encode(goal) { UserDefaults.standard.set(data, forKey: key) }
        else { UserDefaults.standard.removeObject(forKey: key) }
    }

    private func geo(_ fix: TrainMapLocationFix?) -> GeoFix? {
        guard let fix, fix.accuracy >= 0, fix.accuracy <= 50,
              abs(fix.timestamp.timeIntervalSinceNow) <= 20 else { return nil }
        return .init(latitude: fix.latitude, longitude: fix.longitude, accuracyMeters: KotlinFloat(value: Float(fix.accuracy)))
    }

    func targets(stops: [TrainMapStop], fix: TrainMapLocationFix?) -> [ArrivalPlan.TargetStop] {
        source.targetStops(stops: stops, points: selectedVariant?.points ?? [], fix: geo(fix))
    }

    func target(latitude: Double, longitude: Double, stops: [TrainMapStop], fix: TrainMapLocationFix?) -> PlanTarget? {
        source.targetAt(stops: stops, points: selectedVariant?.points ?? [], fix: geo(fix), latitude: latitude, longitude: longitude)
    }

    func refresh(stops: [TrainMapStop], fix: TrainMapLocationFix?, speed: Double?, time: Date) {
        let fresh = geo(fix)
        let points = selectedVariant?.points ?? []
        let ms = Int64(time.timeIntervalSince1970 * 1000)
        let speed = speed.map { KotlinDouble(value: $0) }
        eta = source.eta(stops: stops, points: points, fix: fresh, speedKmh: speed, nowMs: ms)
        guard let goal else { evaluation = nil; return }
        let result = source.goal(points: points, fix: fresh, target: goal.target, nowMs: ms,
                                 plannedMs: Int64(goal.planned.timeIntervalSince1970 * 1000),
                                 speedKmh: speed, stopMin: Int32(goal.stop ? goal.stopMinutes : 0))
        if ["arrived", "stale", "wrongLine"].contains(result.status) { save(nil) }
        else { evaluation = result }
    }
}

struct TrainMapGoalEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State var goal: TrainMapGoal
    let save: (TrainMapGoal) -> Void

    var body: some View {
        NavigationStack {
            Form {
                Section("Точка прибытия") { Label(goal.name ?? "Точка на пути", systemImage: "scope") }
                Section("Время прибытия") {
                    DatePicker("Прибыть к", selection: $goal.planned, displayedComponents: [.date, .hourAndMinute])
                    Toggle("С остановкой", isOn: $goal.stop)
                    if goal.stop { Stepper("На торможение: \(goal.stopMinutes) мин", value: $goal.stopMinutes, in: 1...30) }
                    Toggle("Показывать на карте", isOn: $goal.show)
                }
            }
            .navigationTitle("Цель прибытия").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Готово") { save(goal); dismiss() }.disabled(goal.planned.timeIntervalSinceNow <= 0)
                }
            }
        }
    }
}

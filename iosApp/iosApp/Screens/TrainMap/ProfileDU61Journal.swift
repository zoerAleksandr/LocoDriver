import CryptoKit
import Foundation

/// Read-only bridge to the existing signed-in train journal. This is a manual
/// profile reference, not a live train-position or operational speed source.
@available(iOS 17.0, *)
actor ProfileDU61Journal {
    static let shared = ProfileDU61Journal()

    enum Failure: Error {
        case invalidScope, signIn, unavailable, incomplete
    }

    // Only decode the fields required to place a speed zone. Discard times
    // except the passage-complete bit; never retain names, notes or GPS data.
    struct Wire: Decodable {
        let routeId: UUID
        let trainId: String
        let sectionId: String
        let warningId: String
        let kind: String
        let trackLabel: String?
        let limitKmh: Int?
        let startAbsKm: Double?
        let endAbsKm: Double?
        let startRelKm: Double
        let endRelKm: Double
        let exitAt: Int64?
        let isDeleted: Bool
    }

    struct Page: Decodable {
        let passes: [Wire]
        let nextCursor: String?

        private enum CodingKeys: String, CodingKey { case passes, nextCursor }

        init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            passes = try container.decode([Wire].self, forKey: .passes)
            nextCursor = try container.decode(String?.self, forKey: .nextCursor)
        }
    }

    private struct Scope {
        let routeID: UUID
        let trainID: String
        let owners: [UUID: TrainTrackProfile]

        init(routeID: String, trainID: String, profile: TrainTrackProfile) throws {
            guard let route = UUID(uuidString: routeID), !trainID.isEmpty, trainID.utf8.count <= 100 else {
                throw Failure.invalidScope
            }
            let candidates = profile.compositeSegments.isEmpty ? [profile] : profile.compositeSegments.map(\.owner)
            guard (1...192).contains(candidates.count) else { throw Failure.invalidScope }
            var owners: [UUID: TrainTrackProfile] = [:]
            for owner in candidates {
                guard let id = UUID(uuidString: owner.id), let metadata = owner.server, metadata.version >= 0 else {
                    throw Failure.invalidScope
                }
                if let prior = owners[id]?.server, prior.version != metadata.version || prior.axisHash != metadata.axisHash {
                    throw Failure.invalidScope
                }
                owners[id] = owner
            }
            guard owners.count <= 8 else { throw Failure.invalidScope }
            self.routeID = route
            self.trainID = trainID
            self.owners = owners
        }
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask,
                        willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest,
                        completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    private let session: URLSession
    private let endpoint: URL
    private static let limit = 100
    private static let maxPages = 4
    private static let maxPageBytes = 512 * 1_024

    private init(endpoint: URL = URL(string: "https://api.locodriver.ru/v1/restriction_passes/")!) {
        self.endpoint = endpoint
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpShouldSetCookies = false
        config.httpCookieAcceptPolicy = .never
        config.timeoutIntervalForRequest = 10
        config.timeoutIntervalForResource = 15
        session = URLSession(configuration: config, delegate: NoRedirects(), delegateQueue: nil)
    }

    #if ADVISOR_QA_LOOPBACK
    static func loopbackForTests(_ port: UInt16) -> ProfileDU61Journal {
        ProfileDU61Journal(endpoint: URL(string: "http://127.0.0.1:\(port)/v1/restriction_passes/")!)
    }
    #endif

    func load(routeID: String, trainID: String, profile: TrainTrackProfile,
              token: @Sendable () async throws -> String?) async throws -> [TrainTrackProfile.TemporarySpeedLimit] {
        let scope = try Scope(routeID: routeID, trainID: trainID, profile: profile)
        let rows = try await trainRows(routeID: routeID, trainID: trainID, token: token)
        var warningIDs = Set<String>()
        var results: [TrainTrackProfile.TemporarySpeedLimit] = []
        for row in rows {
            guard let sectionID = UUID(uuidString: row.sectionId), let owner = scope.owners[sectionID] else { continue }
            guard warningIDs.insert(row.warningId).inserted else { throw Failure.incomplete }
            if let limit = Self.project(row, profile: owner) {
                if profile.compositeSegments.isEmpty {
                    results.append(limit)
                } else {
                    results.append(contentsOf: ProfileCompositeWarningProjection.projectCompositeLimit(limit, profile: profile))
                }
            }
        }
        try Task.checkCancellation()
        return results
    }

    /// The form shows only this train's journal rows, without treating them as live limits.
    func trainRows(routeID: String, trainID: String,
                   token: @Sendable () async throws -> String?) async throws -> [Wire] {
        guard let route = UUID(uuidString: routeID), !trainID.isEmpty, trainID.utf8.count <= 100 else {
            throw Failure.invalidScope
        }
        guard let start = try await token(),
              IOSProtectedProfileClient.Identity(accessToken: start) != nil else { throw Failure.signIn }

        var cursor: String?
        var cursors = Set<String>()
        var results: [Wire] = []
        for _ in 0..<Self.maxPages {
            try await ensure(start, token: token)
            let page = try await fetch(route: route, cursor: cursor, token: start)
            try await ensure(start, token: token)
            guard page.passes.count <= Self.limit else { throw Failure.incomplete }
            for row in page.passes {
                // Refuse to use data from an API that ignored the route filter.
                guard row.routeId == route else { throw Failure.incomplete }
                if row.trainId == trainID { results.append(row) }
            }
            guard let next = page.nextCursor else { return results }
            guard !page.passes.isEmpty, (1...300).contains(next.utf8.count),
                  cursors.insert(next).inserted else { throw Failure.incomplete }
            cursor = next
        }
        throw Failure.incomplete
    }

    private func ensure(_ established: String, token: @Sendable () async throws -> String?) async throws {
        try Task.checkCancellation()
        guard try await token() == established else { throw Failure.signIn }
        try Task.checkCancellation()
    }

    private func fetch(route: UUID, cursor: String?, token: String) async throws -> Page {
        var url = URLComponents(url: endpoint, resolvingAgainstBaseURL: false)
        url?.queryItems = [URLQueryItem(name: "routeId", value: route.uuidString.lowercased()),
                           URLQueryItem(name: "trackAware", value: "true"),
                           URLQueryItem(name: "limit", value: String(Self.limit))]
        if let cursor { url?.queryItems?.append(URLQueryItem(name: "cursor", value: cursor)) }
        guard let destination = url?.url else { throw Failure.invalidScope }

        var request = URLRequest(url: destination, cachePolicy: .reloadIgnoringLocalCacheData)
        request.httpMethod = "GET"
        request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let (bytes, raw) = try await session.bytes(for: request)
        guard let response = raw as? HTTPURLResponse else { throw Failure.unavailable }
        if response.statusCode == 401 { throw Failure.signIn }
        guard response.statusCode == 200,
              response.mimeType?.lowercased() == "application/json" else { throw Failure.unavailable }
        guard response.expectedContentLength < 0 || response.expectedContentLength <= Self.maxPageBytes else {
            throw Failure.incomplete
        }
        var data = Data()
        for try await byte in bytes {
            guard data.count < Self.maxPageBytes else { throw Failure.incomplete }
            data.append(byte)
        }
        return try JSONDecoder().decode(Page.self, from: data)
    }

    private static func project(_ row: Wire, profile: TrainTrackProfile) -> TrainTrackProfile.TemporarySpeedLimit? {
        guard row.kind == "speed", !row.isDeleted, row.exitAt == nil,
              let track = row.trackLabel, (1...64).contains(track.utf8.count),
              let speed = row.limitKmh, (1...200).contains(speed),
              let metadata = profile.server else { return nil }

        // A track-specific Android entry carries the base-axis endpoints in
        // addition to railway km. The journal has no axis revision, so require
        // both systems to agree against this exact current profile. No nearest-
        // point guesses, especially where railway numbering repeats or jumps.
        let mileage = ProfileMileageInput(profile: profile)
        guard mileage.usesRailwayMileage,
              let absStart = row.startAbsKm, let absEnd = row.endAbsKm else { return nil }
        let starts = mileage.axisCandidates(for: absStart)
        let ends = mileage.axisCandidates(for: absEnd)
        guard starts.count == 1, ends.count == 1, let a = starts.first, let b = ends.first else { return nil }
        let lower = min(a, b), upper = max(a, b)
        guard upper > lower, lower >= 0, upper <= profile.lengthKm,
              abs(lower - min(row.startRelKm, row.endRelKm)) <= 0.001,
              abs(upper - max(row.startRelKm, row.endRelKm)) <= 0.001,
              ProfileCompositeWarningProjection.hasConfirmedTrack(track, from: lower, to: upper, profile: profile)
        else { return nil }

        // Journal "dir" means direction of recorded passage, not a speed-zone
        // applicability flag. A scoped Android warning applies on this track in
        // either manual browsing direction. Completed passes are excluded above.
        return .init(sectionID: profile.id, sectionVersion: metadata.version,
                     track: track, fromKm: lower, toKm: upper, speedKmh: speed, direction: .both)
    }
}


/// Locally entered reference warnings. They are not passage records or issued operating instructions.
struct ProfileDU61Draft {
    enum Kind: String, Codable, CaseIterable, Identifiable {
        case speed, pantograph, powerOff, other
        var id: String { rawValue }
        var title: String {
            switch self {
            case .speed: return "Ограничение скорости"
            case .pantograph: return "Опустить токоприёмники"
            case .powerOff: return "Выключить ток"
            case .other: return "Прочее предупреждение"
            }
        }
    }

    struct Place: Identifiable, Hashable {
        let id: String
        let name: String
        let span: ClosedRange<Double>
        let stationAxis: Double?

        static func options(profile: TrainTrackProfile, reversed: Bool) -> [Self] {
            let ordered = profile.stations.sorted { $0.km < $1.km }
            let stations = reversed ? Array(ordered.reversed()) : ordered
            var result: [Self] = []
            for (index, station) in stations.enumerated() {
                let left = index > 0 ? (station.km + stations[index - 1].km) / 2
                    : (reversed ? profile.lengthKm : 0)
                let right = index + 1 < stations.count ? (station.km + stations[index + 1].km) / 2
                    : (reversed ? 0 : profile.lengthKm)
                result.append(.init(id: "station:\(index)", name: station.name,
                                    span: min(left, right)...max(left, right), stationAxis: station.km))
                if index + 1 < stations.count, station.km != stations[index + 1].km {
                    let next = stations[index + 1]
                    result.append(.init(id: "leg:\(index)", name: "\(station.name) — \(next.name)",
                                        span: min(station.km, next.km)...max(station.km, next.km), stationAxis: nil))
                }
            }
            return result
        }
    }

    struct Placement {
        let from: Double
        let to: Double
        let paths: [String]
    }

    static func mileage(km: String, picket: String) -> Double? {
        let picket = picket.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let km = Int(km.trimmingCharacters(in: .whitespacesAndNewlines)), (0...1_000_000).contains(km),
              let pk = Int(picket.isEmpty ? "1" : picket), (1...10).contains(pk) else { return nil }
        return Double(km * 10 + pk - 1) / 10
    }

    /// Keep Android's one-picket default, but reject ambiguous, unpublished and split-axis placement.
    static func place(profile: TrainTrackProfile, at place: Place, begin: Double, end: Double?) -> Placement? {
        let input = ProfileMileageInput(profile: profile)
        guard input.usesRailwayMileage else { return nil }
        let onePicket = end == nil || end == begin
        let finish = onePicket ? begin + 0.1 : (end ?? begin)
        let starts = input.axisCandidates(for: begin).filter(place.span.contains)
        let ends = input.axisCandidates(for: finish).filter(place.span.contains)
        guard starts.count == 1, ends.count == 1, let a = starts.first, let b = ends.first,
              !onePicket || abs(abs(b - a) - 0.1) <= 0.001 else { return nil }
        let lo = min(a, b), hi = max(a, b)
        guard hi - lo > 0.000001,
              !profile.gaps.contains(where: { $0.lowerBound < hi && $0.upperBound > lo }) else { return nil }
        let metadata = profile.server
        let boundaries = metadata?.mileage ?? []
        for (index, mark) in boundaries.enumerated() where index > 0 && lo < mark.axisKm && mark.axisKm <= hi {
            let previous = boundaries[index - 1]
            let expected = previous.absoluteKm + (mark.axisKm - previous.axisKm) * Double(previous.direction)
            guard abs(expected - mark.absoluteKm) <= 0.001, previous.direction == mark.direction else { return nil }
        }
        let paths = pathsOnBase(profile: profile, from: lo, to: hi)
        // If the server publishes track inventory, don't silently create an unscoped warning.
        if !(metadata?.permanentSpeedTrackRanges.isEmpty ?? true), paths.isEmpty { return nil }
        return .init(from: lo, to: hi, paths: paths)
    }

    static func canAnnounce(profile: TrainTrackProfile, from: Double, to: Double,
                            warningTrack: String?, resolvedTrack: String?) -> Bool {
        guard let metadata = profile.server,
              from.isFinite, to.isFinite, 0 <= from, from < to, to <= profile.lengthKm,
              !profile.gaps.contains(where: { $0.lowerBound < to && from < $0.upperBound }),
              !metadata.permanentSpeedUnavailableRanges.contains(where: { $0.fromKm < to && from < $0.toKm })
        else { return false }
        if let warningTrack {
            return warningTrack == resolvedTrack &&
                pathsOnBase(profile: profile, from: from, to: to).contains(warningTrack)
        }
        // Only the account-scoped, locally entered warning can be trackless.
        // Accept it on the base axis only when the profile publishes no track inventory.
        return resolvedTrack == nil && metadata.permanentSpeedTrackRanges.isEmpty
    }

    static func pathsOnBase(profile: TrainTrackProfile, from lo: Double, to hi: Double) -> [String] {
        guard lo < hi, let metadata = profile.server,
              !metadata.permanentSpeedUnavailableRanges.contains(where: { $0.fromKm < hi && $0.toKm > lo }) else { return [] }
        let breaks = Set([lo, hi] + metadata.permanentSpeedTrackRanges.flatMap {
            [$0.fromKm, $0.toKm].filter { lo < $0 && $0 < hi }
        }).sorted()
        let spans = zip(breaks, breaks.dropFirst()).map { Set(profile.manualSpeedTracks(at: ($0 + $1) / 2)) }
        guard let first = spans.first else { return [] }
        return spans.dropFirst().reduce(first) { $0.intersection($1) }.sorted {
            $0.localizedStandardCompare($1) == .orderedAscending
        }
    }
}

struct ProfileLocalDU61Store {
    struct Scope: Equatable {
        let account: UUID
        let section: UUID
        let context: String

        init?(scope: ProfileNoteStore.Scope, routeID: String?, trainID: String?, reversed: Bool) {
            account = scope.account
            section = scope.section
            if let trainID {
                guard !trainID.isEmpty, let routeID, let route = UUID(uuidString: routeID) else { return nil }
                context = "train:\(route.uuidString):\(trainID)"
            } else {
                context = reversed ? "map:reverse" : "map:forward"
            }
        }
    }

    struct Entry: Identifiable, Codable {
        var id = UUID()
        let kind: ProfileDU61Draft.Kind
        let place: String
        let note: String
        let speed: Int?
        let track: String?
        let begin: Double
        let end: Double
        let fromAxis: Double
        let toAxis: Double
        let version: Int
        let axisHash: String?

        var title: String {
            speed.map { "Ограничение \($0) км/ч" } ?? kind.title
        }

        func isCurrent(for profile: TrainTrackProfile) -> Bool {
            version == profile.server?.version && axisHash == profile.server?.axisHash
        }
    }

    var directory: URL? = nil

    func read(_ scope: Scope) throws -> [Entry] {
        do { return try JSONDecoder().decode([Entry].self, from: Data(contentsOf: url(scope))) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return [] }
    }

    func add(_ entry: Entry, to scope: Scope) throws -> [Entry] {
        let old = try read(scope)
        guard old.count < 500 else { throw CocoaError(.fileWriteOutOfSpace) }
        let updated = [entry] + old
        try write(updated, scope: scope)
        return updated
    }

    func replace(_ entry: Entry, in scope: Scope) throws -> [Entry] {
        var entries = try read(scope)
        guard let index = entries.firstIndex(where: { $0.id == entry.id }) else {
            throw CocoaError(.fileReadNoSuchFile)
        }
        entries[index] = entry
        try write(entries, scope: scope)
        return entries
    }

    func remove(_ id: UUID, from scope: Scope) throws -> [Entry] {
        let updated = try read(scope).filter { $0.id != id }
        try write(updated, scope: scope)
        return updated
    }

    private func write(_ entries: [Entry], scope: Scope) throws {
        let target = try url(scope)
        try FileManager.default.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(entries).write(to: target, options: [.atomic, .completeFileProtection])
    }

    private func url(_ scope: Scope) throws -> URL {
        let base = try directory ?? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                           appropriateFor: nil, create: false)
        let key = SHA256.hash(data: Data("\(scope.account.uuidString):\(scope.section.uuidString):\(scope.context)".utf8))
            .map { String(format: "%02x", $0) }.joined()
        return base.appendingPathComponent("ProfileDU61", isDirectory: true).appendingPathComponent(key + ".json")
    }
}

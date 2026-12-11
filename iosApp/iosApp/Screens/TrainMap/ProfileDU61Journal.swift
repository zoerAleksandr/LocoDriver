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
        let sectionID: UUID
        let sectionVersion: Int

        init(routeID: String, trainID: String, profile: TrainTrackProfile) throws {
            guard let route = UUID(uuidString: routeID), let section = UUID(uuidString: profile.id),
                  !trainID.isEmpty, trainID.utf8.count <= 100,
                  let version = profile.server?.version, version >= 0 else { throw Failure.invalidScope }
            self.routeID = route
            self.trainID = trainID
            self.sectionID = section
            self.sectionVersion = version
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
        guard let start = try await token(),
              IOSProtectedProfileClient.Identity(accessToken: start) != nil else { throw Failure.signIn }

        var cursor: String?
        var cursors = Set<String>()
        var warningIDs = Set<String>()
        var results: [TrainTrackProfile.TemporarySpeedLimit] = []
        for _ in 0..<Self.maxPages {
            try await ensure(start, token: token)
            let page = try await fetch(route: scope.routeID, cursor: cursor, token: start)
            try await ensure(start, token: token)
            guard page.passes.count <= Self.limit else { throw Failure.incomplete }
            for row in page.passes {
                // Refuse to use data from an API that ignored the route filter.
                guard row.routeId == scope.routeID else { throw Failure.incomplete }
                guard row.trainId == scope.trainID, UUID(uuidString: row.sectionId) == scope.sectionID else { continue }
                guard warningIDs.insert(row.warningId).inserted else { throw Failure.incomplete }
                if let limit = Self.project(row, scope: scope, profile: profile) {
                    results.append(limit)
                }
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

    private static func project(_ row: Wire, scope: Scope, profile: TrainTrackProfile) -> TrainTrackProfile.TemporarySpeedLimit? {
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
              !metadata.permanentSpeedUnavailableRanges.contains(where: {
                  $0.fromKm <= upper && lower <= $0.toKm
              }) else { return nil }
        let boundaries = Array(Set([lower, upper] + metadata.permanentSpeedTrackRanges.flatMap {
            [$0.fromKm, $0.toKm].filter { lower < $0 && $0 < upper }
        })).sorted()
        guard zip(boundaries, boundaries.dropFirst()).allSatisfy({
            profile.manualSpeedTracks(at: ($0 + $1) / 2).contains(track)
        }) else { return nil }

        // Journal "dir" means direction of recorded passage, not a speed-zone
        // applicability flag. A scoped Android warning applies on this track in
        // either manual browsing direction. Completed passes are excluded above.
        return .init(sectionID: profile.id, sectionVersion: scope.sectionVersion,
                     track: track, fromKm: lower, toKm: upper, speedKmh: speed, direction: .both)
    }
}

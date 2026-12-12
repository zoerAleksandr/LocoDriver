import Foundation

extension TrainTrackProfile {
    enum SpeedDirection: Sendable {
        case increasingAxis, decreasingAxis, both

        func applies(reversed: Bool) -> Bool {
            switch self {
            case .increasingAxis: return !reversed
            case .decreasingAxis: return reversed
            case .both: return true
            }
        }
    }

    /// The journal source must supply a confirmed active, speed-type DU-61 entry
    /// resolved on the same section revision and the same physical track.
    struct TemporarySpeedLimit: Sendable {
        let sectionID: String
        let sectionVersion: Int
        let track: String
        let fromKm: Double
        let toKm: Double
        let speedKmh: Int
        let direction: SpeedDirection
        let activeFrom: Date?
        let activeUntil: Date?
        // The entire visible extent can inform the journal, but a slice edge
        // inside a larger zone is not a real entrance to announce ahead.
        let hasLowerEntry: Bool
        let hasUpperEntry: Bool

        init(sectionID: String, sectionVersion: Int, track: String, fromKm: Double, toKm: Double,
             speedKmh: Int, direction: SpeedDirection, activeFrom: Date? = nil, activeUntil: Date? = nil,
             hasLowerEntry: Bool = true, hasUpperEntry: Bool = true) {
            self.sectionID = sectionID
            self.sectionVersion = sectionVersion
            self.track = track
            self.fromKm = fromKm
            self.toKm = toKm
            self.speedKmh = speedKmh
            self.direction = direction
            self.activeFrom = activeFrom
            self.activeUntil = activeUntil
            self.hasLowerEntry = hasLowerEntry
            self.hasUpperEntry = hasUpperEntry
        }
    }

    struct UpcomingSpeed: Equatable, Sendable {
        let axisKm: Double
        let distanceKm: Double
        let speedKmh: Int?
        let isTemporary: Bool

        /// Uniform kilometre display, without implying metre-level accuracy.
        var remainingDistanceLabel: String {
            guard distanceKm.isFinite, (0...2_000).contains(distanceKm) else { return "—" }
            if distanceKm < 0.05 { return "< 0,1 км" }
            return distanceKm.formatted(
                .number.grouping(.never).precision(.fractionLength(1)).locale(Locale(identifier: "ru_RU"))
            ) + " км"
        }

        var distanceLabel: String {
            guard distanceKm.isFinite, (0...2_000).contains(distanceKm) else { return "—" }
            let metres = Int((distanceKm * 1000).rounded())
            guard metres >= 1000 else { return "\(metres) м" }
            let tenths = Int((distanceKm * 10).rounded())
            return "\(tenths / 10),\(tenths % 10) км"
        }
    }

    struct SpeedPreview: Equatable, Sendable {
        let currentKmh: Int?
        let upcoming: UpcomingSpeed?
        var nextPermanentChange: UpcomingSpeed? = nil
        var nearestChange: UpcomingSpeed? = nil
    }

    /// Manual what-if at an explicit rail-axis point. Neither this temporary
    /// warning preview nor the permanent sign asserts permission to drive.
    /// A valid extent covers the entire entered length; an unknown interval
    /// never reads as unrestricted. The second sign is limited to the viewport.
    func manualSpeedPreview(at axisKm: Double, track: String, category: PermanentSpeedCategory,
                            reversed: Bool, visibleAxisRange: ClosedRange<Double>,
                            temporaryLimits: [TemporarySpeedLimit] = [],
                            trainLengthMeters: Int? = nil, certifiedSpeedKmh: Int? = nil,
                            at date: Date = .now) -> SpeedPreview {
        let unknown = SpeedPreview(currentKmh: nil, upcoming: nil)
        guard lengthKm.isFinite, lengthKm > 0, axisKm.isFinite, (0...lengthKm).contains(axisKm),
              let server, !track.isEmpty,
              !server.permanentSpeedUnavailableRanges.contains(where: {
                  $0.fromKm <= axisKm && axisKm <= $0.toKm
              }),
              certifiedSpeedKmh.map({ (1...250).contains($0) }) ?? true,
              trainLengthMeters.map({ (1...50_000).contains($0) }) ?? true else { return unknown }
        let length = Double(trainLengthMeters ?? 0) / 1000
        let direction = reversed ? -1.0 : 1.0
        let spans = makeSpeedSpans(track: track, category: category, limit: certifiedSpeedKmh)
        let index = SpeedSpanIndex(spans: spans)
        let beyond = axisKm + direction * SpeedSpanIndex.epsilon
        guard index.hasTrack(from: beyond, through: beyond) else { return unknown }

        func occupiedSpeed(head: Double) -> Int? {
            let tail = head - direction * length
            return index.permanentSpeed(from: min(head, tail), through: max(head, tail))
        }
        let current = occupiedSpeed(head: beyond)

        let upcomingPermanent: UpcomingSpeed?
        if current == nil {
            upcomingPermanent = nil
        } else {
            let boundaries = Set(spans.flatMap { [$0.fromKm, $0.toKm] })
            var possibleChanges = boundaries
            if length > 0 {
                possibleChanges.formUnion(boundaries.map { $0 + direction * length })
            }
            let next = possibleChanges
                .filter { $0 > 0 && $0 < lengthKm && ($0 - axisKm) * direction > SpeedSpanIndex.epsilon }
                .sorted { $0 * direction < $1 * direction }
            upcomingPermanent = next.lazy.compactMap { km -> UpcomingSpeed? in
                let speed = occupiedSpeed(head: km + direction * SpeedSpanIndex.epsilon)
                guard speed != current else { return nil }
                return .init(axisKm: km, distanceKm: (km - axisKm) * direction,
                             speedKmh: speed, isTemporary: false)
            }.first
        }

        let upcomingTemporary = temporaryLimits.lazy.compactMap { limit -> UpcomingSpeed? in
            guard limit.sectionID.caseInsensitiveCompare(id) == .orderedSame,
                  limit.sectionVersion == server.version, limit.track == track,
                  limit.direction.applies(reversed: reversed),
                  (reversed ? limit.hasUpperEntry : limit.hasLowerEntry),
                  (1...250).contains(limit.speedKmh),
                  certifiedSpeedKmh.map({ limit.speedKmh < $0 }) ?? true,
                  limit.fromKm.isFinite, limit.toKm.isFinite,
                  limit.fromKm >= 0, limit.toKm <= lengthKm, limit.fromKm < limit.toKm,
                  limit.activeFrom.map({ $0 <= date }) ?? true,
                  limit.activeUntil.map({ date < $0 }) ?? true,
                  !gaps.contains(where: { $0.lowerBound < limit.toKm && limit.fromKm < $0.upperBound }),
                  !server.permanentSpeedUnavailableRanges.contains(where: {
                      $0.fromKm <= limit.toKm && limit.fromKm <= $0.toKm
                  }),
                  index.hasTrack(from: limit.fromKm, through: limit.toKm.nextDown)
            else { return nil }
            let km = reversed ? limit.toKm : limit.fromKm
            let distance = (km - axisKm) * direction
            guard distance > 0.000001,
                  index.hasTrack(from: min(axisKm, km).nextUp, through: max(axisKm, km).nextDown)
            else { return nil }
            return .init(axisKm: km, distanceKm: distance, speedKmh: limit.speedKmh, isTemporary: true)
        }.min(by: Self.upcomingPrecedes)

        let permanentChange = upcomingPermanent.flatMap { $0.speedKmh == nil ? nil : $0 }
        let next = [upcomingTemporary, permanentChange].compactMap { $0 }.min(by: Self.upcomingPrecedes)
        return .init(currentKmh: current,
                     upcoming: next.flatMap { visibleAxisRange.contains($0.axisKm) ? $0 : nil },
                     nextPermanentChange: permanentChange, nearestChange: next)
    }

    private static func upcomingPrecedes(_ a: UpcomingSpeed, _ b: UpcomingSpeed) -> Bool {
        if a.distanceKm != b.distanceKm { return a.distanceKm < b.distanceKm }
        let aValue = a.speedKmh ?? Int.max
        let bValue = b.speedKmh ?? Int.max
        if aValue != bValue { return aValue < bValue }
        return a.isTemporary && !b.isTemporary
    }

    private struct SpeedSpan {
        let fromKm: Double
        var toKm: Double
        let hasTrack: Bool
        let speed: Int?
    }

    private enum SpeedEventKind {
        case inventory(selected: Bool)
        case permanent(speed: Int)
        case excluded
    }

    private struct SpeedEvent {
        let km: Double
        let kind: SpeedEventKind
        let delta: Int
    }

    private func makeSpeedSpans(track: String, category: PermanentSpeedCategory, limit: Int?) -> [SpeedSpan] {
        guard let server else { return [] }
        var events: [SpeedEvent] = []
        func add(_ start: Double, _ end: Double, kind: SpeedEventKind) {
            guard start.isFinite, end.isFinite, start >= 0, end > start, end <= lengthKm + 0.000001 else { return }
            events.append(.init(km: start, kind: kind, delta: 1))
            events.append(.init(km: min(end, lengthKm), kind: kind, delta: -1))
        }
        for scope in server.permanentSpeedTrackRanges {
            add(scope.fromKm, scope.toKm, kind: .inventory(selected: scope.labels.contains(track)))
        }
        for row in server.permanentSpeeds where row.track == track {
            let speed = row.speed(for: category).map { min($0, limit ?? $0) } ?? 0
            add(row.fromKm, row.toKm, kind: .permanent(speed: speed))
        }
        for branch in server.permanentSpeedUnavailableRanges {
            add(branch.fromKm, branch.toKm, kind: .excluded)
        }
        // Sentinel end includes the trailing unknown interval if inventory stops early.
        events.append(.init(km: lengthKm, kind: .excluded, delta: 0))
        events.sort { $0.km < $1.km }
        var spans: [SpeedSpan] = []
        var from = 0.0, inventory = 0, selected = 0, excluded = 0, speedCount = 0, speedTotal = 0
        for event in events {
            if from < event.km {
                let known = inventory == 1 && selected == 1 && excluded == 0
                let speed = known && speedCount == 1 && speedTotal > 0 ? speedTotal : nil
                if let last = spans.last, last.hasTrack == known && last.speed == speed {
                    spans[spans.count - 1].toKm = event.km
                } else {
                    spans.append(.init(fromKm: from, toKm: event.km, hasTrack: known, speed: speed))
                }
                from = event.km
            }
            switch event.kind {
            case .inventory(let match):
                inventory += event.delta
                if match { selected += event.delta }
            case .permanent(let value):
                speedCount += event.delta
                speedTotal += value * event.delta
            case .excluded: excluded += event.delta
            }
        }
        return spans
    }

    private struct SpeedSpanIndex {
        static let epsilon = 1e-9
        private let spans: [SpeedSpan]
        private let unavailablePrefix: [Int]
        private let minima: [Int]
        private let leaf: Int

        init(spans: [SpeedSpan]) {
            self.spans = spans
            var prefix = [0], missing = 0
            for span in spans {
                if !span.hasTrack { missing += 1 }
                prefix.append(missing)
            }
            unavailablePrefix = prefix
            var leaf = 1
            while leaf < spans.count { leaf *= 2 }
            self.leaf = leaf
            var values = Array(repeating: Int.max, count: leaf * 2)
            for (i, span) in spans.enumerated() { values[leaf + i] = span.speed ?? 0 }
            if leaf > 1 {
                for i in stride(from: leaf - 1, through: 1, by: -1) {
                    values[i] = min(values[i * 2], values[i * 2 + 1])
                }
            }
            minima = values
        }

        func hasTrack(from start: Double, through end: Double) -> Bool {
            guard start <= end, let a = spanIndex(at: start), let b = spanIndex(at: end) else { return false }
            return unavailablePrefix[b + 1] == unavailablePrefix[a]
        }

        func permanentSpeed(from start: Double, through end: Double) -> Int? {
            guard start <= end, let a = spanIndex(at: start), let b = spanIndex(at: end) else { return nil }
            var left = leaf + a, right = leaf + b + 1, result = Int.max
            while left < right {
                if left % 2 == 1 { result = min(result, minima[left]); left += 1 }
                if right % 2 == 1 { right -= 1; result = min(result, minima[right]) }
                left /= 2
                right /= 2
            }
            return result > 0 && result != Int.max ? result : nil
        }

        private func spanIndex(at km: Double) -> Int? {
            var low = 0, high = spans.count
            while low < high {
                let mid = low + (high - low) / 2
                if spans[mid].toKm <= km { low = mid + 1 } else { high = mid }
            }
            return low < spans.count && spans[low].fromKm <= km && km < spans[low].toKm ? low : nil
        }
    }
}

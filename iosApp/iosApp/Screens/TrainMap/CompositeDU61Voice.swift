import Foundation

/// Voice is stricter than chart preview: only uninterrupted surveyed spans with
/// one published physical track. A manual selection is never evidence for voice.
struct CompositeDU61Voice {
    private struct Span {
        let km: ClosedRange<Double>
        let track: String
        let component: Int
    }
    private let spans: [Span]

    init(profile: TrainTrackProfile) {
        var spans: [Span] = []
        var component = 0
        var previous: TrainTrackProfile.CompositeSegment?
        var surveyByOwner: [String: [ClosedRange<Double>]] = [:]
        for segment in profile.compositeSegments {
            defer { previous = segment }
            guard let metadata = segment.owner.server, let axis = metadata.gpsAxis else { continue }
            if surveyByOwner[segment.owner.id] == nil { surveyByOwner[segment.owner.id] = axis.surveyedRanges() }
            let survey = surveyByOwner[segment.owner.id] ?? []
            let excluded = segment.owner.gaps + metadata.permanentSpeedUnavailableRanges.map { $0.fromKm...$0.toKm }
            var chunks: [(range: ClosedRange<Double>, track: String)] = []
            let rows = metadata.permanentSpeedTrackRanges.sorted { $0.fromKm < $1.fromKm }
            // Contradictory/overlapping inventory is not evidence that there is only one track.
            guard zip(rows, rows.dropFirst()).allSatisfy({ $0.0.toKm <= $0.1.fromKm }) else { continue }
            for row in rows {
                guard row.labels.count == 1, let track = row.labels.first else { continue }
                let lower = max(row.fromKm, segment.ownerRange.lowerBound)
                let upper = min(row.toKm, segment.ownerRange.upperBound)
                guard lower < upper else { continue }
                // Independent published track selection must not contradict the inventory.
                let conflicting = metadata.trackSelectionRanges.filter {
                    $0.labels != [track] || ($0.baseTrack != nil && $0.baseTrack != track)
                }.map { $0.fromKm...$0.toKm }
                for range in survey where range.lowerBound < upper && lower < range.upperBound {
                    var pieces = [max(lower, range.lowerBound)...min(upper, range.upperBound)]
                    for gap in (excluded + conflicting) where gap.lowerBound < upper && lower < gap.upperBound {
                        pieces = pieces.flatMap { short -> [ClosedRange<Double>] in
                            guard gap.lowerBound < short.upperBound && short.lowerBound < gap.upperBound else { return [short] }
                            var kept: [ClosedRange<Double>] = []
                            if short.lowerBound < gap.lowerBound { kept.append(short.lowerBound...gap.lowerBound) }
                            if gap.upperBound < short.upperBound { kept.append(gap.upperBound...short.upperBound) }
                            return kept
                        }
                    }
                    for piece in pieces {
                        let a = segment.shoulderKm(at: piece.lowerBound)
                        let b = segment.shoulderKm(at: piece.upperBound)
                        chunks.append((min(a,b)...max(a,b), track))
                    }
                }
            }
            // A station name or common graph node alone does not close a physical gap.
            let seamOK: Bool
            if let previous,
               let a = previous.owner.server?.gpsAxis?.coordinate(at: previous.ownerEndKm),
               let b = axis.coordinate(at: segment.ownerStartKm) {
                seamOK = abs(previous.endKm - segment.startKm) < 1e-8 && ProfileGPSAxis.distanceM(a, b) <= 5
            } else { seamOK = false }
            for (index, chunk) in chunks.sorted(by: { $0.range.lowerBound < $1.range.lowerBound }).enumerated() {
                let contiguous = spans.last.map { abs($0.km.upperBound - chunk.range.lowerBound) < 1e-8 } ?? false
                if !contiguous || (index == 0 && !seamOK) { component += 1 }
                spans.append(.init(km: chunk.range, track: chunk.track, component: component))
            }
        }
        self.spans = spans
    }

    private func span(at km: Double, reversed: Bool) -> Span? {
        let point = reversed && km > 0 ? km.nextDown : km
        return spans.first { $0.km.lowerBound <= point && point < $0.km.upperBound }
    }

    func hasTrack(at km: Double, reversed: Bool) -> Bool { span(at: km, reversed: reversed) != nil }

    func continuous(from: Double, to: Double, reversed: Bool) -> Bool {
        guard let a = span(at: from, reversed: reversed), let b = span(at: to, reversed: reversed) else { return false }
        return a.component == b.component
    }

    func warnings(_ limits: [TrainTrackProfile.TemporarySpeedLimit], at km: Double, reversed: Bool,
                  leadMeters: Int, now: Date) -> [TrainTrackProfile.TemporarySpeedLimit] {
        guard let here = span(at: km, reversed: reversed) else { return [] }
        return limits.filter { limit in
            guard limit.hasLowerEntry, limit.hasUpperEntry, !limit.track.isEmpty,
                  limit.direction.applies(reversed: reversed),
                  limit.activeFrom.map({ $0 <= now }) ?? true, limit.activeUntil.map({ now < $0 }) ?? true,
                  limit.fromKm < limit.toKm else { return false }
            let remaining = (reversed ? km - limit.toKm : limit.fromKm - km) * 1000
            let notPassed = reversed ? km >= limit.fromKm : km <= limit.toKm
            guard notPassed, remaining <= Double(leadMeters) * 1.15,
                  let start = span(at: limit.fromKm, reversed: false),
                  let end = span(at: limit.toKm, reversed: true),
                  start.component == here.component, end.component == here.component else { return false }
            return spans.allSatisfy {
                !($0.km.lowerBound < limit.toKm && limit.fromKm < $0.km.upperBound) || $0.track == limit.track
            }
        }
    }
}

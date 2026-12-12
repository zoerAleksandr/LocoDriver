import Foundation

/// Projects a validated owner warning into the traversed slice(s). A clipped
/// edge is only a visible extent, never an upcoming DU-61 entry position.
enum ProfileCompositeWarningProjection {
    static func projectCompositeLimit(_ limit: TrainTrackProfile.TemporarySpeedLimit,
                                      profile: TrainTrackProfile,
                                      allowUnnumberedLocal: Bool = false) -> [TrainTrackProfile.TemporarySpeedLimit] {
        let epsilon = 1e-8
        guard limit.fromKm.isFinite, limit.toKm.isFinite, limit.fromKm >= 0,
              limit.fromKm < limit.toKm, !limit.track.isEmpty || allowUnnumberedLocal,
              (1...250).contains(limit.speedKmh),
              let ownerID = UUID(uuidString: limit.sectionID),
              profile.lengthKm.isFinite, profile.lengthKm > 0 else { return [] }
        let version = profile.server?.version ?? 0

        // Adjacent edges of the same owner may split a single real warning.
        // Join only monotonically contiguous edges, never separate visits or a reversal.
        var traversals: [TrainTrackProfile.CompositeSegment] = []
        for segment in profile.compositeSegments {
            if let prior = traversals.last, prior.owner.id == segment.owner.id,
               prior.owner.server?.version == segment.owner.server?.version,
               prior.owner.server?.axisHash == segment.owner.server?.axisHash,
               prior.ownerReversed == segment.ownerReversed,
               prior.ownerEndKm == segment.ownerStartKm, abs(prior.endKm - segment.startKm) < epsilon {
                traversals[traversals.count - 1] = .init(owner: prior.owner, ownerStartKm: prior.ownerStartKm,
                    ownerEndKm: segment.ownerEndKm, startKm: prior.startKm)
            } else {
                traversals.append(segment)
            }
        }

        return traversals.compactMap { segment in
            guard UUID(uuidString: segment.owner.id) == ownerID,
                  segment.owner.server?.version == limit.sectionVersion,
                  segment.startKm.isFinite, segment.startKm >= 0,
                  segment.ownerStartKm.isFinite, segment.ownerEndKm.isFinite else { return nil }

            let ownerLower = min(segment.ownerStartKm, segment.ownerEndKm)
            let ownerUpper = max(segment.ownerStartKm, segment.ownerEndKm)
            guard ownerLower >= 0, ownerUpper <= segment.owner.lengthKm,
                  limit.toKm <= segment.owner.lengthKm,
                  segment.startKm + ownerUpper - ownerLower <= profile.lengthKm + epsilon,
                  hasConfirmedTrack(limit.track, from: limit.fromKm, to: limit.toKm, profile: segment.owner,
                                    allowUnnumberedLocal: allowUnnumberedLocal)
            else { return nil }
            let lower = max(ownerLower, limit.fromKm)
            let upper = min(ownerUpper, limit.toKm)
            guard upper - lower > epsilon else { return nil }

            let reversed = segment.ownerStartKm > segment.ownerEndKm
            let direction: TrainTrackProfile.SpeedDirection
            switch (limit.direction, reversed) {
            case (.increasingAxis, true): direction = .decreasingAxis
            case (.decreasingAxis, true): direction = .increasingAxis
            default: direction = limit.direction
            }

            let entryAtOwnerLower = limit.hasLowerEntry && lower == limit.fromKm
            let entryAtOwnerUpper = limit.hasUpperEntry && upper == limit.toKm
            let a = segment.startKm + abs(lower - segment.ownerStartKm)
            let b = segment.startKm + abs(upper - segment.ownerStartKm)
            return .init(sectionID: profile.id, sectionVersion: version,
                         track: limit.track, fromKm: min(a, b), toKm: min(profile.lengthKm, max(a, b)),
                         speedKmh: limit.speedKmh, direction: direction,
                         activeFrom: limit.activeFrom, activeUntil: limit.activeUntil,
                         hasLowerEntry: reversed ? entryAtOwnerUpper : entryAtOwnerLower,
                         hasUpperEntry: reversed ? entryAtOwnerLower : entryAtOwnerUpper)
        }.sorted { $0.fromKm < $1.fromKm }
    }

    static func hasConfirmedTrack(_ track: String, from lower: Double, to upper: Double,
                                  profile: TrainTrackProfile, allowUnnumberedLocal: Bool = false) -> Bool {
        guard let metadata = profile.server, lower.isFinite, upper.isFinite,
              0 <= lower, lower < upper, upper <= profile.lengthKm,
              !profile.gaps.contains(where: { $0.lowerBound < upper && lower < $0.upperBound }),
              !metadata.permanentSpeedUnavailableRanges.contains(where: {
                  $0.fromKm <= upper && lower <= $0.toKm
              }) else { return false }
        // This is a local, manually entered reminder only. Empty labels from
        // the server journal are never accepted as an unnumbered warning.
        if track.isEmpty {
            return allowUnnumberedLocal && metadata.permanentSpeedTrackRanges.isEmpty
                && metadata.trackSelectionRanges.isEmpty && metadata.trackDirectionRules.isEmpty
        }
        let boundaries = Array(Set([lower, upper] + metadata.permanentSpeedTrackRanges.flatMap {
            [$0.fromKm, $0.toKm].filter { lower < $0 && $0 < upper }
        })).sorted()
        return zip(boundaries, boundaries.dropFirst()).allSatisfy {
            profile.manualSpeedTracks(at: ($0 + $1) / 2).contains(track)
        }
    }
}

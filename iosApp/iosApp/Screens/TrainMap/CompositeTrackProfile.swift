import Foundation
import ComposeApp

/// Converts only verified versions of published base-axis owners to the common Android composer.
enum CompositeTrackProfile {
    static func make(edges: [EdgeTraversal], profiles: [TrainTrackProfile], leg: TrainLeg) -> TrainTrackProfile? {
        let adapter = IosCompositeLeg.shared
        let owners = profiles.compactMap { profile -> SectionProfile? in
            guard let geometry = profile.server?.gpsAxis?.points else { return nil }
            let grades = profile.runs.flatMap { run in
                zip(run.points, run.points.dropFirst()).map { first, last in
                    ProfileElement(startKm: first.km, endKm: last.km,
                                   gradePermille: (last.relativeHeightM - first.relativeHeightM) / (last.km - first.km),
                                   curveRadiusM: 0, speedLimitKmh: 0, noData: false)
                }
            }
            return adapter.owner(
                id: profile.id, name: profile.section, lengthKm: profile.lengthKm,
                geometry: geometry.map { AxisPoint(km: $0.km, lat: $0.lat, lon: $0.lon) },
                elements: grades + profile.gaps.map {
                    ProfileElement(startKm: $0.lowerBound, endKm: $0.upperBound,
                                   gradePermille: 0, curveRadiusM: 0, speedLimitKmh: 0, noData: true)
                },
                stations: profile.stations.map { SectionStation(km: $0.km, name: $0.name, lat: nil, lon: nil) },
                signals: profile.objects.filter { $0.kind == .signal }.compactMap {
                    adapter.signal(km: $0.km, label: $0.name, track: $0.track,
                                   facing: Int32(clamping: $0.direction ?? 0))
                },
                crossings: profile.objects.filter { $0.kind == .crossing }.map {
                    adapter.crossing(km: $0.km, label: $0.name, track: $0.track)
                },
                brakeTests: profile.objects.filter { $0.kind == .brakeTest }.map {
                    adapter.brakeTest(km: $0.km, label: $0.name, direction: Int32(clamping: $0.direction ?? 0))
                }
            )
        }
        guard owners.count == profiles.count,
              let composite = try? adapter.compose(traversals: edges, owners: owners, leg: leg) else { return nil }
        guard var result = try? ServerTrackProfile.compositePreview(composite) else { return nil }
        let byID = Dictionary(uniqueKeysWithValues: profiles.map { ($0.id, $0) })
        var offset = 0.0
        for edge in edges {
            guard let owner = byID[edge.edge.sectionId] else { return nil }
            let segment = TrainTrackProfile.CompositeSegment(owner: owner, ownerStartKm: edge.startKm,
                                                             ownerEndKm: edge.endKm, startKm: offset)
            result.compositeSegments.append(segment)
            offset = segment.endKm
        }
        guard abs(offset - result.lengthKm) < 0.000001 else { return nil }
        result.compositeGPSAxis = ProfileGPSAxis(composite: result.compositeSegments)
        return result
    }
}

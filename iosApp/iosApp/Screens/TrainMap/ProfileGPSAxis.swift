import Foundation

/// A display-only match to a section's survey axis, not a track or speed lock.
struct ProfileGPSAxis: Sendable {
    struct Point: Decodable, Sendable {
        let km: Double
        let lat: Double
        let lon: Double
    }

    /// Survey edges clipped to actual traversals. Never draw a GPS bridge between owner endpoints.
    private struct Edge: Sendable {
        let a: Point
        let b: Point
        let validKm: ClosedRange<Double>
        let originKm: Double
        let destinationKm: Double
        let orientation: Double
        let interiorStart: Bool
        let interiorEnd: Bool

        func map(_ km: Double) -> Double { destinationKm + (km - originKm) * orientation }
    }

    let points: [Point]
    private let edges: [Edge]

    init?(points: [Point], length: Double) {
        guard (2...20_000).contains(points.count),
              points.allSatisfy({
                  $0.km.isFinite && (0...length).contains($0.km) &&
                  $0.lat.isFinite && (-85...85).contains($0.lat) &&
                  $0.lon.isFinite && (-180...180).contains($0.lon)
              }),
              zip(points, points.dropFirst()).allSatisfy({ $0.km < $1.km })
        else { return nil }
        self.points = points
        self.edges = Self.surveyEdges(points)
    }

    init?(composite: [TrainTrackProfile.CompositeSegment]) {
        var mapped: [Edge] = []
        for segment in composite {
            guard let axis = segment.owner.server?.gpsAxis else { return nil }
            let range = segment.ownerRange
            for edge in axis.edges where edge.b.km > range.lowerBound && edge.a.km < range.upperBound {
                mapped.append(Edge(a: edge.a, b: edge.b,
                    validKm: max(range.lowerBound, edge.a.km)...min(range.upperBound, edge.b.km),
                    originKm: segment.ownerStartKm, destinationKm: segment.startKm,
                    orientation: segment.ownerReversed ? -1 : 1,
                    interiorStart: edge.interiorStart && edge.a.km > range.lowerBound,
                    interiorEnd: edge.interiorEnd && edge.b.km < range.upperBound))
            }
        }
        guard !mapped.isEmpty, mapped.count <= 100_000 else { return nil }
        points = [] // A flattened polyline would falsely connect independent survey owners.
        edges = mapped
    }

    private static func surveyEdges(_ points: [Point]) -> [Edge] {
        zip(points, points.dropFirst()).enumerated().map { index, pair in
            Edge(a: pair.0, b: pair.1, validKm: pair.0.km...pair.1.km,
                 originKm: 0, destinationKm: 0, orientation: 1,
                 interiorStart: index > 0, interiorEnd: index + 2 < points.count)
        }
    }

    /// Subranges with enough original survey detail for voice, not inferred from chart heights.
    func surveyedRanges() -> [ClosedRange<Double>] {
        var ranges: [ClosedRange<Double>] = []
        for edge in edges {
            let metres = (edge.b.km - edge.a.km) * 1000
            let chord = Self.distanceM(edge.a, edge.b)
            guard (0.2...250).contains(metres), chord >= 0.2, (0.50...1.50).contains(chord / metres) else { continue }
            if let previous = ranges.last, edge.validKm.lowerBound == previous.upperBound {
                ranges[ranges.count - 1] = previous.lowerBound...edge.validKm.upperBound
            } else {
                ranges.append(edge.validKm)
            }
        }
        return ranges
    }

    func coordinate(at km: Double) -> Point? {
        guard let first = points.first, let last = points.last, first.km <= km, km <= last.km else { return nil }
        var lo = 0, hi = points.count - 1
        while hi - lo > 1 {
            let mid = (lo + hi) / 2
            if km < points[mid].km { hi = mid } else { lo = mid }
        }
        let a = points[lo], b = points[hi]
        let t = (km - a.km) / (b.km - a.km)
        return Point(km: km, lat: a.lat + (b.lat - a.lat) * t, lon: a.lon + (b.lon - a.lon) * t)
    }

    static func distanceM(_ a: Point, _ b: Point) -> Double {
        let scale = cos((a.lat + b.lat) * .pi / 360)
        return 111_195 * hypot((a.lon - b.lon) * scale, a.lat - b.lat)
    }

    func position(latitude: Double, longitude: Double, accuracy: Double) -> Double? {
        guard (-85...85).contains(latitude), (-180...180).contains(longitude),
              accuracy.isFinite, (0...25).contains(accuracy) else { return nil }
        let mPerDegree = 111_195.0
        let xScale = mPerDegree * cos(latitude * .pi / 180)
        let radius = max(12, min(30, accuracy + 8))
        var candidates: [(km: Double, offset: Double)] = []
        for edge in edges {
            let a = edge.a, b = edge.b
            let axisDistance = (b.km - a.km) * 1000
            guard axisDistance <= 250 else { continue } // Never join across a survey gap.
            let ax = (a.lon - longitude) * xScale, ay = (a.lat - latitude) * mPerDegree
            let bx = (b.lon - longitude) * xScale, by = (b.lat - latitude) * mPerDegree
            guard min(ax,bx) <= radius, max(ax,bx) >= -radius,
                  min(ay,by) <= radius, max(ay,by) >= -radius else { continue }
            let dx = bx - ax, dy = by - ay
            let chord = hypot(dx, dy)
            guard chord >= 0.2, (0.50...1.50).contains(chord / axisDistance) else { continue }
            let t = -(ax * dx + ay * dy) / (chord * chord)
            // In a bend, small coordinate offsets can project just beyond an internal vertex.
            // Never extrapolate past either end of the published axis.
            let before = edge.interiorStart ? 2 / chord : 0.000001
            let after = edge.interiorEnd ? 2 / chord : 0.000001
            guard (-before...(1 + after)).contains(t) else { continue }
            let bounded = min(1, max(0, t))
            let offset = hypot(ax + bounded * dx, ay + bounded * dy)
            let km = a.km + bounded * (b.km - a.km)
            if offset <= radius, edge.validKm.contains(km) { candidates.append((edge.map(km), offset)) }
        }
        guard let best = candidates.min(by: { $0.offset < $1.offset }),
              !candidates.contains(where: {
                  abs($0.km - best.km) > max(0.06, 0.004 * accuracy) &&
                  $0.offset - best.offset <= max(8, accuracy)
              }) else { return nil }
        return best.km
    }
}

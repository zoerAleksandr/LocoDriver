import Foundation

struct ProfileKilometerGrid {
    struct Tick {
        let axis: Double
        let kilometer: Int
    }

    /// Intersect the actual mileage segments with the viewport, then invert each
    /// integer kilometer onto the display axis. Never round a chart coordinate.
    static func ticks(profile: TrainTrackProfile, viewport: ProfileViewport,
                      usesRailMileage: Bool, targetIntervals: Double = 8) -> [Tick] {
        let visible = viewport.axisRange
        let a = viewport.km(at: visible.lowerBound), b = viewport.km(at: visible.upperBound)
        let low = min(a, b), high = max(a, b)
        let span = max(0, high - low)
        let requested = max(1, span / max(1, targetIntervals))
        let base = pow(10, floor(log10(requested)))
        let step = ([(1.0), 2, 5, 10].first { $0 * base >= requested } ?? 10) * base
        let marks: [TrainTrackProfile.MileageMark] = usesRailMileage
            ? profile.server?.mileage ?? []
            : [.init(axisKm: 0, absoluteKm: 0, direction: 1)]
        let epsilon = 1e-8
        var output: [Tick] = []
        for (index, mark) in marks.enumerated() {
            let start = max(low, mark.axisKm)
            let end = min(high, index + 1 < marks.count ? marks[index + 1].axisKm : profile.lengthKm)
            guard start <= end else { continue }
            let direction = Double(mark.direction)
            let atStart = mark.absoluteKm + (start - mark.axisKm) * direction
            let atEnd = mark.absoluteKm + (end - mark.axisKm) * direction
            let first = ceil(max(0, min(atStart, atEnd) - epsilon) / step) * step
            let last = max(atStart, atEnd) + epsilon
            guard first.isFinite, last.isFinite, first <= last, last <= 1_000_000_000 else { continue }
            for km in stride(from: first, through: last, by: step) {
                let position = min(end, max(start, mark.axisKm + (km - mark.absoluteKm) / direction))
                if usesRailMileage {
                    guard let resolved = profile.absoluteMileage(at: position), abs(resolved - km) <= epsilon else { continue }
                }
                let axis = min(visible.upperBound, max(visible.lowerBound, viewport.axis(at: position)))
                output.append(.init(axis: axis, kilometer: Int(km)))
            }
        }
        // At mileage resets adjacent labels can be much closer than an ordinary
        // grid step. Keep the true coordinates and skip only the overlapping tick.
        let minSpacing = span / 20
        return output.sorted { $0.axis < $1.axis }.reduce(into: [Tick]()) { result, tick in
            if result.last.map({ tick.axis - $0.axis > max(epsilon, minSpacing) }) ?? true {
                result.append(tick)
            }
        }
    }

    static func slopeDomain(floor: Double, peak: Double) -> ClosedRange<Double> {
        let span = max(1, peak - floor)
        return (floor - span / 2)...(floor + span * 1.5)
    }
}

extension ProfileViewport {
    func zoomed(by factor: Double, anchor: Double) -> Self {
        guard factor.isFinite, factor > 0 else { return self }
        var result = self
        let fraction = min(1, max(0, anchor.isFinite ? anchor : 0.5))
        let fixed = from + span * fraction
        result.zoom(by: factor)
        result.pan(to: fixed - result.span * fraction)
        return result
    }
}

/// A discrete survey element as drawn in the grade strip, on the same display axis as the chart.
struct ProfileGradeCell {
    let full: ClosedRange<Double>
    let visible: ClosedRange<Double>
    let grade: Double
    let lengthM: Int

    var gradeLabel: String {
        abs(grade) < 0.05 ? "0" : abs(grade).formatted(.number
            .precision(.fractionLength(1)).locale(Locale(identifier: "ru_RU")))
    }

    /// Y fractions of the diagonal inside its strip, clipped at both viewport edges.
    func level(at axis: Double) -> Double {
        guard abs(grade) >= 0.05 else { return 0.5 }
        let fraction = (axis - full.lowerBound) / (full.upperBound - full.lowerBound)
        return grade > 0 ? 1 - fraction : fraction
    }

    static func visibleCells(profile: TrainTrackProfile, viewport: ProfileViewport) -> [Self] {
        let window = viewport.axisRange
        return profile.runs.flatMap { run in
            zip(run.points, run.points.dropFirst()).compactMap { a, b -> Self? in
                let length = b.km - a.km
                guard length > 0 else { return nil }
                let full = viewport.axis(for: a.km...b.km)
                let lo = max(full.lowerBound, window.lowerBound)
                let hi = min(full.upperBound, window.upperBound)
                guard lo < hi else { return nil }
                let grade = (b.relativeHeightM - a.relativeHeightM) / length
                guard grade.isFinite else { return nil }
                return .init(full: full, visible: lo...hi, grade: viewport.reversed ? -grade : grade,
                             lengthM: Int((length * 1000).rounded()))
            }
        }.sorted { $0.visible.lowerBound < $1.visible.lowerBound }
    }
}

/// Geometry only: a train on a known section axis, with the head at the forward end.
struct ProfileTrainFootprint {
    let headKm: Double
    let lengthM: Int

    func displayRange(in viewport: ProfileViewport) -> ClosedRange<Double> {
        let head = viewport.axis(at: headKm)
        return max(0, head - Double(lengthM) / 1000)...head
    }

    func visibleRuns(profile: TrainTrackProfile, viewport: ProfileViewport) -> [[TrainTrackProfile.Point]] {
        let train = displayRange(in: viewport)
        return profile.runs.compactMap { run in
            let points = viewport.visibleRun(run)
            var result: [TrainTrackProfile.Point] = []
            for (a, b) in zip(points, points.dropFirst()) where b.km > a.km {
                let lo = max(a.km, train.lowerBound)
                let hi = min(b.km, train.upperBound)
                guard lo < hi else { continue }
                for x in [lo, hi] where result.last?.km != x {
                    let slope = (b.relativeHeightM - a.relativeHeightM) / (b.km - a.km)
                    result.append(.init(km: x, relativeHeightM: a.relativeHeightM + slope * (x - a.km)))
                }
            }
            return result.count > 1 ? result : nil
        }
    }
}

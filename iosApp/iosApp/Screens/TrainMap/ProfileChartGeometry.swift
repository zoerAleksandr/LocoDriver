import SwiftUI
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

    struct RulerCell {
        let span: ClosedRange<Double>
        let number: Int
    }

    struct RulerTick {
        let axis: Double
        let post: Bool
    }

    struct Ruler {
        var kilometers: [RulerCell] = []
        var pickets: [RulerCell] = []
        var ticks: [RulerTick] = []
    }

    /// Keep each published mileage segment independent: a jump or a reversal is not a continuous cell.
    static func ruler(profile: TrainTrackProfile, viewport: ProfileViewport, usesRailMileage: Bool,
                      width: CGFloat) -> Ruler {
        let window = viewport.axisRange
        guard width.isFinite, width > 0 else { return Ruler() }
        let visible = viewport.axis(for: window)
        let pointsPerKm = Double(width) / viewport.span
        let epsilon = 1e-8
        let desired = max(1, 25 / pointsPerKm)
        let base = pow(10, floor(log10(desired)))
        let labelStep = ([1.0, 2, 5, 10].first(where: { $0 * base >= desired }) ?? 10) * base
        // At wide zoom, don't draw a dense band of overlapping 100 m ticks.
        let tickUnit = pointsPerKm >= 30 ? 1 : pointsPerKm >= 8 ? 5 : 10
        let showPicketNumbers = pointsPerKm >= 150
        let marks: [TrainTrackProfile.MileageMark] = usesRailMileage
            ? profile.server?.mileage ?? []
            : [.init(axisKm: 0, absoluteKm: 0, direction: 1)]
        var result = Ruler()
        for (index, mark) in marks.enumerated() {
            let from = mark.axisKm
            let hasNext = index + 1 < marks.count
            let to = hasNext ? marks[index + 1].axisKm : profile.lengthKm
            let start = max(from, visible.lowerBound), end = min(to, visible.upperBound)
            guard start <= end else { continue }
            let direction = Double(mark.direction)
            func mileage(_ position: Double) -> Double { mark.absoluteKm + (position - from) * direction }
            func position(_ km: Double) -> Double { from + (km - mark.absoluteKm) / direction }
            let lo = max(0, min(mileage(start), mileage(end)))
            let hi = max(mileage(start), mileage(end))
            guard lo.isFinite, hi.isFinite, lo <= hi, hi <= 1_000_000_000 else { continue }

            func cell(_ lower: Double, _ upper: Double, number: Int) -> RulerCell? {
                let a = position(lower), b = position(upper)
                let left = max(from, min(a, b)), right = min(to, max(a, b))
                guard right - left > epsilon else { return nil }
                let span = viewport.axis(for: left...right)
                guard window.contains((span.lowerBound + span.upperBound) / 2) else { return nil }
                return .init(span: span, number: number)
            }
            let firstLabel = ceil((floor(lo + epsilon)) / labelStep) * labelStep
            for km in stride(from: firstLabel, through: hi + epsilon, by: labelStep) {
                if let label = cell(km, km + 1, number: Int(km)) { result.kilometers.append(label) }
            }
            let firstTick = Int(ceil((lo - epsilon) * 10 / Double(tickUnit))) * tickUnit
            let lastTick = Int(floor((hi + epsilon) * 10))
            if firstTick <= lastTick {
                for n in stride(from: firstTick, through: lastTick, by: tickUnit) {
                    let km = Double(n) / 10
                    let x = position(km)
                    // The new reference owns the seam even if the old reference landed on a post.
                    if hasNext && x >= to - epsilon { continue }
                    let axis = viewport.axis(at: max(start, min(end, x)))
                    result.ticks.append(.init(axis: axis, post: n.isMultiple(of: 10)))
                }
            }
            let firstCell = Int(floor((lo + epsilon) * 10))
            if showPicketNumbers, firstCell <= lastTick {
                for n in firstCell...lastTick {
                    if let label = cell(Double(n) / 10, Double(n + 1) / 10, number: n % 10 + 1) {
                        result.pickets.append(label)
                    }
                }
            }
        }
        // Keep numbering ordered on screen, even for the reverse direction.
        result.kilometers.sort { $0.span.lowerBound < $1.span.lowerBound }
        result.pickets.sort { $0.span.lowerBound < $1.span.lowerBound }
        return result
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

/// A fixed label band: guide lines retain the true coordinates even when labels collide.
struct ProfileStationLayer: View {
    let stations: [(x: CGFloat, name: String)]
    let plot: CGRect
    let bandHeight: CGFloat
    let lowerInset: CGFloat

    var body: some View {
        Canvas { context, _ in
            guard plot.width > 0, plot.height > bandHeight + lowerInset else { return }
            var lastEnd = plot.minX
            for station in stations {
                let guide = Path { p in
                    p.move(to: CGPoint(x: station.x, y: plot.minY + bandHeight))
                    p.addLine(to: CGPoint(x: station.x, y: plot.maxY - lowerInset))
                }
                context.stroke(guide, with: .color(DSColor.text.opacity(0.28)),
                               style: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                let label = context.resolve(Text(station.name).font(.caption2.weight(.semibold))
                    .foregroundColor(DSColor.text))
                let width = label.measure(in: CGSize(width: 10_000, height: bandHeight)).width
                let rightOfGuide = station.x + 3
                let x = rightOfGuide + width <= plot.maxX ? rightOfGuide : station.x - width - 3
                guard x >= lastEnd else { continue }
                context.draw(label, at: CGPoint(x: x, y: plot.minY + bandHeight / 2), anchor: .leading)
                lastEnd = x + width + 5
            }
        }
        .allowsHitTesting(false).accessibilityHidden(true)
    }
}


/// Separate ruler below the grades. A kilometer label describes a cell, not a grid line.
struct ProfileMileageRuler: View {
    static let height: CGFloat = 34
    let profile: TrainTrackProfile
    let viewport: ProfileViewport
    let usesRailMileage: Bool

    var body: some View {
        Canvas { context, size in
            let ruler = ProfileKilometerGrid.ruler(profile: profile, viewport: viewport,
                                                   usesRailMileage: usesRailMileage, width: size.width)
            func x(_ axis: Double) -> CGFloat { size.width * (axis - viewport.from) / viewport.span }
            context.stroke(Path { p in
                p.move(to: .zero)
                p.addLine(to: CGPoint(x: size.width, y: 0))
            }, with: .color(DSColor.borderStrong), lineWidth: 1)
            for tick in ruler.ticks {
                let px = x(tick.axis)
                context.stroke(Path { p in
                    p.move(to: CGPoint(x: px, y: 16))
                    p.addLine(to: CGPoint(x: px, y: tick.post ? size.height - 1 : 22))
                }, with: .color(tick.post ? DSColor.textMuted : DSColor.textFaint),
                   lineWidth: tick.post ? 1.15 : 0.7)
            }
            func drawLabels(_ cells: [ProfileKilometerGrid.RulerCell], font: Font, color: Color, row: CGFloat) {
                var lastRight: CGFloat = 0
                for cell in cells {
                    let left = x(cell.span.lowerBound), right = x(cell.span.upperBound)
                    let label = context.resolve(Text(cell.number.formatted(.number.grouping(.never)))
                        .font(font).foregroundColor(color))
                    let width = label.measure(in: size).width
                    let center = (left + right) / 2
                    guard right - left >= width + 3, center - width / 2 >= lastRight,
                          center + width / 2 <= size.width else { continue }
                    context.draw(label, at: CGPoint(x: center, y: row))
                    lastRight = center + width / 2 + 3
                }
            }
            drawLabels(ruler.kilometers, font: .caption2.monospacedDigit().weight(.semibold), color: DSColor.text, row: 8)
            drawLabels(ruler.pickets, font: .system(size: 9).monospacedDigit(), color: DSColor.textMuted, row: 28)
        }
        .frame(height: Self.height)
        .background(DSColor.surface)
        .clipped()
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}


struct ProfileWarningZone {
    let fromKm: Double
    let toKm: Double
    let speed: Int

    func visibleSpan(in viewport: ProfileViewport) -> ClosedRange<Double>? {
        guard fromKm.isFinite, toKm.isFinite, 0 <= fromKm, fromKm < toKm,
              toKm <= viewport.length, (1...200).contains(speed) else { return nil }
        let extent = viewport.axis(for: fromKm...toKm)
        let lo = max(extent.lowerBound, viewport.axisRange.lowerBound)
        let hi = min(extent.upperBound, viewport.axisRange.upperBound)
        return lo < hi ? lo...hi : nil
    }
}

/// A reference warning spans its real rail coordinates; only the label is allowed to be wider.
struct ProfileWarningZonesLayer: View {
    static let labelBandHeight: CGFloat = 20
    let zones: [ProfileWarningZone]
    let viewport: ProfileViewport
    let plot: CGRect
    let labelTop: CGFloat
    let lowerInset: CGFloat

    var body: some View {
        Canvas { context, _ in
            let bottom = plot.maxY - lowerInset
            let top = plot.minY + labelTop
            guard plot.width > 0, bottom >= top + Self.labelBandHeight else { return }
            let yellow = Color(red: 1, green: 0.79, blue: 0.24)
            let visible = zones.compactMap { zone in zone.visibleSpan(in: viewport).map { (span: $0, speed: zone.speed) } }
                .sorted { $0.span.lowerBound < $1.span.lowerBound }
            func x(_ axis: Double) -> CGFloat { plot.minX + plot.width * (axis - viewport.from) / viewport.span }
            var lastLabelEdge = plot.minX - 3
            for zone in visible {
                let left = x(zone.span.lowerBound), right = x(zone.span.upperBound)
                let band = CGRect(x: left, y: top, width: max(1, right - left), height: bottom - top)
                context.fill(Path(band), with: .color(yellow.opacity(0.26)))
                let edges = Path { p in
                    p.move(to: CGPoint(x: left, y: top))
                    p.addLine(to: CGPoint(x: left, y: bottom))
                    p.move(to: CGPoint(x: right, y: top))
                    p.addLine(to: CGPoint(x: right, y: bottom))
                }
                context.stroke(edges, with: .color(yellow.opacity(0.9)), lineWidth: 0.8)
                let label = context.resolve(Text("\(zone.speed)").font(.caption2.weight(.bold).monospacedDigit())
                    .foregroundColor(.black))
                let width = label.measure(in: CGSize(width: 100, height: 14)).width + 8
                guard plot.width >= width else { continue }
                let center = min(plot.maxX - width / 2, max(plot.minX + width / 2, (left + right) / 2))
                guard center - width / 2 >= lastLabelEdge + 3 else { continue }
                let badge = CGRect(x: center - width / 2, y: top + 2, width: width, height: 15)
                context.fill(Path(roundedRect: badge, cornerRadius: 4), with: .color(yellow))
                context.draw(label, at: CGPoint(x: badge.midX, y: badge.midY))
                lastLabelEdge = badge.maxX
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

import Foundation

/// Survey data only. Track GPS altitude must never be treated as a railway profile.
struct TrainTrackProfile: Identifiable, Sendable {
    struct Point: Identifiable, Sendable {
        let km: Double
        let relativeHeightM: Double
        var id: Double { km }
    }

    struct Run: Identifiable, Sendable {
        let id: Int
        /// Sorted geometry from the section source; gaps split runs.
        let points: [Point]
    }

    struct Station: Identifiable, Sendable {
        let name: String
        let km: Double
        var id: Double { km }
    }

    struct Reading {
        let heightM: Double
        let signedGrade: Double?
    }

    struct TrackObject: Identifiable, Sendable {
        enum Kind: String, Sendable {
            case signal, crossing, brakeTest, ktsm, neutralSection
            var title: String {
                switch self {
                case .signal: return "Светофор"
                case .crossing: return "Переезд"
                case .brakeTest: return "Проба тормозов"
                case .ktsm: return "КТСМ"
                case .neutralSection: return "Нейтральная вставка"
                }
            }
            var icon: String {
                switch self {
                case .signal: return "light.beacon.max"
                case .crossing: return "exclamationmark.triangle"
                case .brakeTest: return "gauge.with.dots.needle.50percent"
                case .ktsm: return "sensor"
                case .neutralSection: return "bolt.slash"
                }
            }
        }
        let id: Int
        let kind: Kind
        let km: Double
        let name: String
        let track: String?
        var direction: Int? = nil
        var trackLabel: String? = nil
        var railKm: Int? = nil
        var picket: Int? = nil

        func nextObjectTitle(reversed: Bool) -> String {
            guard kind == .signal else { return kind.title }
            let designation = name.trimmingCharacters(in: .whitespacesAndNewlines)
            let title = designation.isEmpty || designation == kind.title ? kind.title : "\(kind.title) \(designation)"
            return title + (direction == (reversed ? 1 : -1) ? " (спиной)" : "")
        }

        fileprivate var parityLabel: String? {
            switch track?.uppercased() {
            case "E", "EVEN", "Ч": return "E"
            case "O", "ODD", "Н": return "O"
            default: return nil
            }
        }

        var isReference: Bool { kind == .ktsm || kind == .neutralSection }

        /// Facing and brake-test direction are relative to the source axis, not the mileage labels.
        func isVisible(reversed: Bool) -> Bool {
            switch kind {
            case .crossing: return true
            case .ktsm, .neutralSection: return direction == nil || direction == (reversed ? -1 : 1)
            case .signal, .brakeTest: return direction == (reversed ? -1 : 1)
            }
        }
    }

    /// Display only: a scoped mark is never presented as universal if no path is known.
    func showsReference(_ object: TrackObject, reversed: Bool, manualTrack: String?) -> Bool {
        guard object.isReference, object.isVisible(reversed: reversed) else { return false }
        guard let label = object.trackLabel else { return true }
        let km = reversed && object.km > 0 ? object.km.nextDown : object.km
        guard let server, !server.permanentSpeedUnavailableRanges.contains(where: { $0.fromKm <= km && km < $0.toKm }) else { return false }
        let ranges = server.trackSelectionRanges.filter { $0.fromKm <= km && (km < $0.toKm || km == lengthKm && km == $0.toKm) }
        if ranges.count == 1, let range = ranges.first {
            if let manualTrack { return manualTrack == label && range.labels.contains(label) }
            return range.labels == [label]
        }
        // Older payloads lack full published inventory. Honor explicit user choice only.
        return ranges.isEmpty && manualTrack == label && manualSpeedTracks(at: km).contains(label)
    }

    func nextStation(from km: Double, reversed: Bool) -> (station: Station, distanceKm: Double)? {
        stations.compactMap { station -> (station: Station, distanceKm: Double)? in
            let distance = (station.km - km) * (reversed ? -1 : 1)
            return distance > 0.05 ? (station, distance) : nil
        }.min(by: { $0.distanceKm < $1.distanceKm })
    }

    func nextObject(from km: Double, reversed: Bool, track: String?, manualTrack: Bool = false)
        -> (object: TrackObject, distanceKm: Double)? {
        let travelDirection = reversed ? -1 : 1
        let trackRow = track == "1" ? "O" : track == "2" ? "E" : nil
        let rules = server?.trackDirectionRules ?? []
        func configuredRow(at axisKm: Double) -> String? {
            guard let rule = rules.first(where: { $0.fromKm <= axisKm && axisKm < $0.toKm }) else { return nil }
            return rule.evenAxisDir == travelDirection ? "E" : "O"
        }
        let hasSignals = objects.contains { $0.kind == .signal }
        let facingRow = objects.lazy.filter {
            $0.kind == .signal && $0.direction == travelDirection && $0.parityLabel != nil && abs($0.km - km) <= 15
        }.min(by: { abs($0.km - km) < abs($1.km - km) })?.parityLabel
        let crossingRow = manualTrack ? trackRow ?? configuredRow(at: km) ?? facingRow
            : configuredRow(at: km) ?? trackRow ?? facingRow
        return objects.compactMap { object -> (object: TrackObject, distanceKm: Double)? in
            let distance = (object.km - km) * Double(travelDirection)
            guard distance > 0.02, !object.isReference, object.kind != .brakeTest else { return nil }
            let label = object.trackLabel ?? object.track
            if let label, Int(label) != nil, label != track { return nil }
            if object.kind == .signal {
                let onExplicitTrack = track != nil && label == track
                let selectedRow = manualTrack ? trackRow : configuredRow(at: object.km) ?? trackRow
                let matchesRow = selectedRow.flatMap { row in object.parityLabel.map { $0 == row } }
                guard onExplicitTrack || (matchesRow ?? object.isVisible(reversed: reversed)) else { return nil }
            } else if hasSignals, let row = object.parityLabel, row != crossingRow {
                return nil
            }
            return (object, distance)
        }.min(by: {
            if $0.distanceKm != $1.distanceKm { return $0.distanceKm < $1.distanceKm }
            if $0.object.kind != $1.object.kind { return $0.object.kind == .signal }
            return $0.object.id < $1.object.id
        })
    }

    struct HeightSeries: Sendable {
        let runs: [Run]
        let gaps: [ClosedRange<Double>]
    }

    struct MileageMark: Sendable {
        let axisKm: Double
        let absoluteKm: Double
        let direction: Int
    }

    enum PermanentSpeedCategory: String, CaseIterable, Identifiable, Sendable {
        case freight, freightEmpty, passenger

        var id: String { rawValue }
        var title: String {
            switch self {
            case .freight: return "Грузовой груженый"
            case .freightEmpty: return "Грузовой порожний 18-100"
            case .passenger: return "Пассажирский"
            }
        }
    }

    struct PermanentSpeedRange: Decodable, Sendable {
        let track: String
        let fromKm: Double
        let toKm: Double
        let freight: Int?
        let freightEmpty: Int?
        let passenger: Int?

        func speed(for category: PermanentSpeedCategory) -> Int? {
            let value: Int?
            switch category {
            case .freight: value = freight
            case .freightEmpty: value = freightEmpty
            case .passenger: value = passenger
            }
            return value.flatMap { (1...250).contains($0) ? $0 : nil }
        }
    }

    struct PermanentSpeedTrackRange: Decodable, Sendable {
        let fromKm: Double
        let toKm: Double
        let labels: [String]
    }

    struct TrackDirectionRule: Decodable, Sendable {
        let fromKm: Double
        let toKm: Double
        let evenAxisDir: Int
    }

    struct TrackSelectionRange: Decodable, Sendable {
        let fromKm: Double
        let toKm: Double
        let labels: [String]
        let baseTrack: String?
        let forwardDefaults: [String: String]?
        let reverseDefaults: [String: String]?
    }

    struct PermanentSpeedUnavailableRange: Decodable, Sendable {
        let fromKm: Double
        let toKm: Double
    }

    struct ServerMetadata: Sendable {
        let version: Int
        let axisHash: String?
        let profileSource: String?
        let sourceAlternatives: [String: HeightSeries]
        let mileage: [MileageMark]
        var gpsAxis: ProfileGPSAxis? = nil
        var permanentSpeeds: [PermanentSpeedRange] = []
        var permanentSpeedTrackRanges: [PermanentSpeedTrackRange] = []
        var permanentSpeedUnavailableRanges: [PermanentSpeedUnavailableRange] = []
        var trackSelectionRanges: [TrackSelectionRange] = []
        var trackDirectionRules: [TrackDirectionRule] = []
    }

    /// One actual graph traversal; positions always remain tied to the published owner.
    struct CompositeSegment: Sendable {
        let owner: TrainTrackProfile
        let ownerStartKm: Double
        let ownerEndKm: Double
        let startKm: Double

        var ownerReversed: Bool { ownerEndKm < ownerStartKm }
        var ownerRange: ClosedRange<Double> { min(ownerStartKm, ownerEndKm)...max(ownerStartKm, ownerEndKm) }
        var endKm: Double { startKm + abs(ownerEndKm - ownerStartKm) }

        func shoulderKm(at ownerKm: Double) -> Double {
            startKm + (ownerReversed ? ownerStartKm - ownerKm : ownerKm - ownerStartKm)
        }

        func ownerKm(at shoulderKm: Double) -> Double {
            ownerStartKm + (ownerReversed ? startKm - shoulderKm : shoulderKm - startKm)
        }
    }

    let id: String
    let section: String
    let lengthKm: Double
    let runs: [Run]
    let gaps: [ClosedRange<Double>]
    let stations: [Station]
    var objects: [TrackObject] = []
    var isPreview = false
    var isLocalImport = false
    var server: ServerMetadata? = nil
    var isCompositePreview = false
    var compositeSegments: [CompositeSegment] = []
    var compositeGPSAxis: ProfileGPSAxis? = nil

    func sectionTitle(reversed: Bool) -> String {
        guard reversed else { return section }
        // A route qualifier belongs to the whole shoulder, not to the last station.
        let via = section.hasSuffix(")") ? section.range(of: " (через ", options: [.backwards, .caseInsensitive]) : nil
        let route = via.map { String(section[..<$0.lowerBound]) } ?? section
        let suffix = via.map { String(section[$0.lowerBound...]) } ?? ""
        return route.components(separatedBy: " — ").reversed().joined(separator: " — ") + suffix
    }

    /// Lists only unambiguous track labels on the base rail axis at an explicitly selected point.
    func manualSpeedTracks(at axisKm: Double) -> [String] {
        guard axisKm.isFinite, axisKm >= 0, axisKm < lengthKm, let server,
              !server.permanentSpeedUnavailableRanges.contains(where: {
                  $0.fromKm <= axisKm && axisKm <= $0.toKm
              }) else { return [] }
        let matches = server.permanentSpeedTrackRanges.filter { $0.fromKm <= axisKm && axisKm < $0.toKm }
        guard matches.count == 1 else { return [] }
        return matches[0].labels
    }

    /// Published permanent speed at a manual reading; not a speed for the moving train.
    /// Keep Android's half-open boundary and refuse to infer track or category.
    func manualPermanentSpeed(at axisKm: Double, track: String, category: PermanentSpeedCategory) -> Int? {
        guard let server, manualSpeedTracks(at: axisKm).contains(track) else { return nil }
        let matches = server.permanentSpeeds.filter { $0.track == track && $0.fromKm <= axisKm && axisKm < $0.toKm }
        return matches.count == 1 ? matches[0].speed(for: category) : nil
    }

    func absoluteMileage(at axisKm: Double) -> Double? {
        guard axisKm.isFinite, (0...lengthKm).contains(axisKm),
              let mark = server?.mileage.last(where: { $0.axisKm <= axisKm }) else { return nil }
        let result = mark.absoluteKm + (axisKm - mark.axisKm) * Double(mark.direction)
        return result.isFinite && result >= 0 ? result : nil
    }

    func reading(at km: Double, reversed: Bool) -> Reading? {
        guard km.isFinite, (0...lengthKm).contains(km),
              !gaps.contains(where: { km > $0.lowerBound && km < $0.upperBound }) else { return nil }
        for run in runs {
            if run.points.count == 1, let p = run.points.first, p.km == km {
                return Reading(heightM: p.relativeHeightM, signedGrade: nil)
            }
            for (a, b) in zip(run.points, run.points.dropFirst()) where b.km > a.km && km >= a.km && km <= b.km {
                let grade = (b.relativeHeightM - a.relativeHeightM) / (b.km - a.km)
                return Reading(heightM: a.relativeHeightM + grade * (km - a.km), signedGrade: reversed ? -grade : grade)
            }
        }
        return nil
    }
}

struct ProfileViewport {
    let length: Double
    private(set) var from = 0.0
    private(set) var span: Double
    private(set) var reversed = false

    private let physicalBounds: ClosedRange<Double>

    init(length: Double, bounds: ClosedRange<Double>? = nil, reversed: Bool = false) {
        let length = length.isFinite && length > 0 ? length : 1
        self.length = length
        let full = 0...length
        let clipped = bounds.map { $0.clamped(to: full) } ?? full
        physicalBounds = clipped.lowerBound < clipped.upperBound ? clipped : full
        self.reversed = reversed
        span = physicalBounds.upperBound - physicalBounds.lowerBound
        from = reversed ? length - physicalBounds.upperBound : physicalBounds.lowerBound
    }

    var axisRange: ClosedRange<Double> { from...(from + span) }
    var minFrom: Double { reversed ? length - physicalBounds.upperBound : physicalBounds.lowerBound }
    var maxFrom: Double { max(minFrom, (reversed ? length - physicalBounds.lowerBound : physicalBounds.upperBound) - span) }
    private var extent: Double { physicalBounds.upperBound - physicalBounds.lowerBound }
    func km(at axis: Double) -> Double { reversed ? length - axis : axis }
    func axis(at km: Double) -> Double { reversed ? length - km : km }
    func axis(for gap: ClosedRange<Double>) -> ClosedRange<Double> {
        let a = axis(at: gap.lowerBound), b = axis(at: gap.upperBound)
        return min(a, b)...max(a, b)
    }

    mutating func reverse() {
        let mirroredFrom = length - (from + span)
        reversed.toggle()
        pan(to: mirroredFrom)
    }

    mutating func pan(to start: Double) {
        guard start.isFinite else { return }
        from = min(max(minFrom, start), maxFrom)
    }

    private var minimumSpan: Double { min(0.5, extent) }
    var canZoomIn: Bool { span > minimumSpan + 1e-8 }
    var canZoomOut: Bool { span < extent - 1e-8 }

    mutating func center(on axis: Double) {
        pan(to: axis - span / 2)
    }

    /// The full train normally fits from the left with clearance behind its tail.
    /// Keep at least half the view ahead at tight zooms and clamp at section ends.
    mutating func follow(headKm: Double, trainLengthMeters: Int?) {
        guard headKm.isFinite, (0...length).contains(headKm) else { return }
        let lengthKm = Double(max(0, trainLengthMeters ?? 0)) / 1000
        let headOffset = min(span / 2, max(0.30, lengthKm + 0.15))
        pan(to: axis(at: headKm) - headOffset)
    }

    /// Drag translation is cumulative, so evaluate it once against the original viewport.
    func dragged(by translation: CGFloat, plotWidth: CGFloat) -> Self {
        guard translation.isFinite, plotWidth.isFinite, plotWidth > 0 else { return self }
        var result = self
        result.pan(to: from - Double(translation / plotWidth) * span)
        return result
    }

    mutating func zoom(by factor: Double) {
        guard factor.isFinite && factor > 0 else { return }
        let center = from + span / 2
        span = min(extent, max(minimumSpan, span / factor))
        self.center(on: center)
    }

    /// Keep adjacent survey runs independent, clipping at the viewport's borders.
    func visibleRun(_ run: TrainTrackProfile.Run) -> [TrainTrackProfile.Point] {
        let values = run.points.map { TrainTrackProfile.Point(km: axis(at: $0.km), relativeHeightM: $0.relativeHeightM) }
        let points = reversed ? Array(values.reversed()) : values
        var output: [TrainTrackProfile.Point] = []
        func append(_ p: TrainTrackProfile.Point) {
            if output.last?.km != p.km { output.append(p) }
        }
        if points.count == 1, let point = points.first, axisRange.contains(point.km) { return [point] }
        for (a, b) in zip(points, points.dropFirst()) where a.km < b.km {
            let lo = max(a.km, axisRange.lowerBound)
            let hi = min(b.km, axisRange.upperBound)
            guard lo <= hi else { continue }
            for x in [lo, hi] {
                let y = a.relativeHeightM + (b.relativeHeightM - a.relativeHeightM) * (x - a.km) / (b.km - a.km)
                append(.init(km: x, relativeHeightM: y))
            }
        }
        return output
    }
}

struct ProfileMeasurement {
    private(set) var start: Double?
    private(set) var end: Double?
    var length: Double? { if let start, let end { return abs(end - start) }; return nil }

    mutating func add(_ km: Double) {
        if start == nil || end != nil { start = km; end = nil }
        else { end = km }
    }
}

#if DEBUG
extension TrainTrackProfile {
    static let mapUITest: [TrainTrackProfile] = [
        .init(
            id: "fixture-wood",
            section: "Сосновая — Лесная",
            lengthKm: 16,
            runs: [
                Run(id: 0, points: [(0.0, 0.0), (2, 8), (3.5, 5), (5, 17), (7, 23)].map {
                    Point(km: $0.0, relativeHeightM: $0.1)
                }),
                Run(id: 1, points: [(9.0, 19.0), (10.5, 14), (13, 30), (16, 24)].map {
                    Point(km: $0.0, relativeHeightM: $0.1)
                })
            ],
            gaps: [7...9],
            stations: [.init(name: "Сосновая", km: 0), .init(name: "Берёзки", km: 5), .init(name: "Лесная", km: 16)],
            isPreview: true
        ),
        .init(
            id: "fixture-river",
            section: "Речная — Полевая",
            lengthKm: 22,
            runs: [
                Run(id: 0, points: [(0.0, 12.0), (4, 4), (7, 9), (12, 24), (16, 15), (22, 21)].map {
                    Point(km: $0.0, relativeHeightM: $0.1)
                })
            ],
            gaps: [],
            stations: [.init(name: "Речная", km: 0), .init(name: "Полевая", km: 22)],
            isPreview: true
        )
    ]
}
#endif

import Foundation
import ComposeApp

/// Converts the verified, decrypted SectionResponse from the Android-compatible catalog API.
/// Keep the transport separate: possession of a catalog entry does not authorize details.
enum ServerTrackProfile {
    enum Failure: Error { case invalidPayload, unexpectedSection }
    private struct Wire: Decodable {
        let id: String
        let name: String
        let lengthKm: Double
        let version: Int
        let axisHash: String?
        let profileSource: String?
        let kmOrigin: Double?
        let kmMarks: [Mark]?
        let elements: [Element]
        let profileVariants: [String: Variant]?
        let stations: [Station]
        let signals: [Located]?
        let crossings: [Located]?
        let brakeTests: [Located]?
    }
    private struct ReferenceWire: Decodable {
        let referenceObjects: [ReferenceRow]
    }
    private struct ReferenceRow: Decodable {
        struct Point: Decodable {
            let km: Double
            let kind: String
            let label: String?
            let direction: String?
            let trackLabel: String?
        }
        let point: Point?
        init(from decoder: Decoder) throws { point = try? Point(from: decoder) }
    }
    private struct AxisWire: Decodable {
        let geometry: [ProfileGPSAxis.Point]
    }
    private struct SpeedWire: Decodable {
        let permanentSpeeds: [TrainTrackProfile.PermanentSpeedRange]
        let permanentSpeedTrackRanges: [TrainTrackProfile.PermanentSpeedTrackRange]
        let permanentSpeedUnavailableRanges: [TrainTrackProfile.PermanentSpeedUnavailableRange]
    }
    // Optional display-only input. Older servers continue to return just the track labels.
    private struct TrackSelectionWire: Decodable {
        let trackSelectionRanges: [TrainTrackProfile.TrackSelectionRange]
        let trackDirectionRules: [TrainTrackProfile.TrackDirectionRule]?
    }
    private struct Mark: Decodable { let km: Double; let kmAbs: Double; let dir: Int? }
    private struct Element: Decodable {
        let startKm: Double
        let endKm: Double
        let gradePermille: Double?
        let noData: Bool?
    }
    private struct Variant: Decodable { let elements: [Element] }
    private struct Station: Decodable { let km: Double; let name: String }
    private struct Located: Decodable {
        let km: Double
        let label: String?
        let kind: String?
        let track: String?
        let trackLabel: String?
        let facing: Int?
        let direction: String?
        let railKm: Int?
        let picket: Int?
    }

    static func decode(_ data: Data, expectedID: String, expectedVersion: Int? = nil) throws -> TrainTrackProfile {
        guard !data.isEmpty, data.count <= 12 * 1024 * 1024 else { throw Failure.invalidPayload }
        let wire = try JSONDecoder().decode(Wire.self, from: data)
        guard let id = UUID(uuidString: wire.id), id == UUID(uuidString: expectedID),
              expectedVersion == nil || expectedVersion == wire.version else { throw Failure.unexpectedSection }
        let length = wire.lengthKm
        let name = wire.name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard length.isFinite, (0.001...2_000).contains(length), !name.isEmpty else { throw Failure.invalidPayload }
        let base = try heightSeries(wire.elements, length: length)
        var variants: [String: TrainTrackProfile.HeightSeries] = [:]
        // Old optional variants can extend past a newer published base axis.
        // Never clip or reuse their grades on an incompatible axis. A valid
        // base profile must remain available when just an alternative is bad.
        for (key, value) in (wire.profileVariants ?? [:]).sorted(by: { $0.key < $1.key }).prefix(64) {
            if let series = try? heightSeries(value.elements, length: length) {
                variants[key] = series
            }
        }
        let stations = wire.stations.prefix(5_000)
            .filter { $0.km.isFinite && (0...length).contains($0.km) && !$0.name.isEmpty }
            .sorted { $0.km < $1.km }.map { TrainTrackProfile.Station(name: String($0.name.prefix(160)), km: $0.km) }
        var objects: [TrainTrackProfile.TrackObject] = []
        func add(_ input: [Located]?, kind: TrainTrackProfile.TrackObject.Kind) {
            for object in (input ?? []).prefix(20_000) where object.km.isFinite && (0...length).contains(object.km) {
                let name = object.label?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let direction = kind == .signal ? object.facing : (object.direction == "forward" ? 1 : object.direction == "reverse" ? -1 : nil)
                objects.append(.init(id: objects.count, kind: kind, km: object.km,
                                     name: name.isEmpty ? kind.title : String(name.prefix(160)),
                                     track: object.track, direction: direction, trackLabel: object.trackLabel,
                                     railKm: object.railKm, picket: object.picket))
            }
        }
        add(wire.signals, kind: .signal)
        add(wire.crossings, kind: .crossing)
        add(wire.brakeTests, kind: .brakeTest)
        // Optional additive data. Older profiles and invalid/unrecognized rows keep loading.
        if let references = try? JSONDecoder().decode(ReferenceWire.self, from: data) {
            for row in references.referenceObjects.prefix(2_000) {
                guard let point = row.point, point.km.isFinite, (0...length).contains(point.km) else { continue }
                let kind: TrainTrackProfile.TrackObject.Kind
                switch point.kind {
                case "ktsm": kind = .ktsm
                case "neutral_section": kind = .neutralSection
                default: continue
                }
                let direction: Int?
                switch point.direction {
                case nil, "both": direction = nil
                case "forward": direction = 1
                case "reverse": direction = -1
                default: continue
                }
                let label = point.label?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let track = point.trackLabel?.trimmingCharacters(in: .whitespacesAndNewlines)
                if let track, (track.isEmpty || track.count > 100 || track.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains)) { continue }
                objects.append(.init(id: objects.count, kind: kind, km: point.km,
                                     name: label.isEmpty ? kind.title : String(label.prefix(60)), track: nil,
                                     direction: direction, trackLabel: track))
            }
        }
        objects.sort { $0.km == $1.km ? $0.id < $1.id : $0.km < $1.km }
        var marks = (wire.kmMarks ?? []).prefix(20_000)
            .filter { $0.km.isFinite && $0.kmAbs.isFinite && (0...length).contains($0.km) && $0.kmAbs >= 0 }
            .map { TrainTrackProfile.MileageMark(axisKm: $0.km, absoluteKm: $0.kmAbs, direction: $0.dir == -1 ? -1 : 1) }
        if marks.isEmpty, let origin = wire.kmOrigin, origin.isFinite, origin >= 0 {
            marks = [.init(axisKm: 0, absoluteKm: origin, direction: 1)]
        }
        marks.sort { $0.axisKm < $1.axisKm }
        guard zip(marks, marks.dropFirst()).allSatisfy({ $0.0.axisKm < $0.1.axisKm }) else {
            throw Failure.invalidPayload
        }
        var server = TrainTrackProfile.ServerMetadata(version: wire.version, axisHash: wire.axisHash,
                                                       profileSource: wire.profileSource,
                                                       sourceAlternatives: variants, mileage: marks)
        // Older protected payloads intentionally have no axis. Never guess one from stations.
        if let axis = try? JSONDecoder().decode(AxisWire.self, from: data) {
            server.gpsAxis = ProfileGPSAxis(points: axis.geometry, length: length)
        }
        // Old payloads and malformed optional speed data must not prevent the chart from loading.
        if let speed = try? JSONDecoder().decode(SpeedWire.self, from: data),
           speedMetadataIsValid(speed, length: length) {
            server.permanentSpeeds = speed.permanentSpeeds
            server.permanentSpeedTrackRanges = speed.permanentSpeedTrackRanges
            server.permanentSpeedUnavailableRanges = speed.permanentSpeedUnavailableRanges
        }
        if let routing = try? JSONDecoder().decode(TrackSelectionWire.self, from: data),
           trackSelectionIsValid(routing, length: length) {
            server.trackSelectionRanges = routing.trackSelectionRanges
            server.trackDirectionRules = routing.trackDirectionRules ?? []
        }
        return .init(id: id.uuidString.lowercased(), section: String(name.prefix(256)), lengthKm: length,
                     runs: base.runs, gaps: base.gaps, stations: stations, objects: objects, server: server)
    }

    static func compositePreview(_ source: SectionProfile) throws -> TrainTrackProfile {
        let length = source.lengthKm
        let series = try heightSeries(source.elements.map {
            .init(startKm: $0.startKm, endKm: $0.endKm, gradePermille: $0.gradePermille, noData: $0.noData)
        }, length: length)
        var objects: [TrainTrackProfile.TrackObject] = []
        func add(_ km: Double, _ name: String, _ kind: TrainTrackProfile.TrackObject.Kind, _ track: String?, _ direction: Int?) {
            guard (0...length).contains(km) else { return }
            objects.append(.init(id: objects.count, kind: kind, km: km,
                                 name: name.isEmpty ? kind.title : name, track: track, direction: direction))
        }
        for item in source.signals {
            add(item.km, item.label, .signal, item.track == .even ? "E" : "O", Int(item.facing))
        }
        for item in source.crossings {
            add(item.km, item.label, .crossing, item.track == .even ? "E" : item.track == .odd ? "O" : nil, nil)
        }
        for item in source.brakeTests {
            add(item.km, item.label, .brakeTest, nil,
                item.direction == .forward ? 1 : item.direction == .reverse ? -1 : nil)
        }
        // Station at a surveyed seam may be within tolerance on both owners. Prefer a single label at each point.
        var seenStationPositions = Set<Double>()
        let stations = source.stations.compactMap { item -> TrainTrackProfile.Station? in
            guard (0...length).contains(item.km), seenStationPositions.insert(item.km).inserted else { return nil }
            return .init(name: item.name, km: item.km)
        }
        return .init(id: source.id, section: source.name, lengthKm: length, runs: series.runs, gaps: series.gaps,
                     stations: stations, objects: objects.sorted { $0.km < $1.km }, isCompositePreview: true)
    }

    private static func trackSelectionIsValid(_ data: TrackSelectionWire, length: Double) -> Bool {
        func validInterval(_ from: Double, _ to: Double) -> Bool {
            from.isFinite && to.isFinite && 0 <= from && from < to && to <= length + 0.000001
        }
        let directions = data.trackDirectionRules ?? []
        guard data.trackSelectionRanges.count <= 10_000 && directions.count <= 10_000 else { return false }
        let sorted = data.trackSelectionRanges.sorted { $0.fromKm < $1.fromKm }
        let sortedDirections = directions.sorted { $0.fromKm < $1.fromKm }
        return zip(sorted, sorted.dropFirst()).allSatisfy { $0.toKm <= $1.fromKm } &&
            zip(sortedDirections, sortedDirections.dropFirst()).allSatisfy { $0.toKm <= $1.fromKm } &&
            sorted.allSatisfy { row in
                let labels = Set(row.labels)
                let defaults = (row.forwardDefaults ?? [:]).merging(row.reverseDefaults ?? [:]) { first, _ in first }
                return validInterval(row.fromKm, row.toKm) && (1...32).contains(labels.count) &&
                    labels.count == row.labels.count && labels.allSatisfy { !$0.isEmpty && $0.count <= 100 } &&
                    (row.baseTrack.map { labels.contains($0) } ?? true) &&
                    defaults.keys.allSatisfy { $0 == "even" || $0 == "odd" } &&
                    (row.forwardDefaults ?? [:]).values.allSatisfy { labels.contains($0) } &&
                    (row.reverseDefaults ?? [:]).values.allSatisfy { labels.contains($0) }
            } && directions.allSatisfy { validInterval($0.fromKm, $0.toKm) && [-1, 1].contains($0.evenAxisDir) }
    }

    private static func speedMetadataIsValid(_ data: SpeedWire, length: Double) -> Bool {
        func interval(_ start: Double, _ end: Double) -> Bool {
            start.isFinite && end.isFinite && start >= 0 && start < end && end <= length + 0.000001
        }
        func label(_ value: String) -> Bool {
            !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && value.count <= 100
        }
        return data.permanentSpeeds.count <= 20_000 && data.permanentSpeedTrackRanges.count <= 10_000 &&
            data.permanentSpeedUnavailableRanges.count <= 10_000 &&
            data.permanentSpeeds.allSatisfy {
                interval($0.fromKm, $0.toKm) && label($0.track) &&
                    [$0.freight, $0.freightEmpty, $0.passenger].compactMap { $0 }.allSatisfy { (1...250).contains($0) }
            } && data.permanentSpeedTrackRanges.allSatisfy {
                interval($0.fromKm, $0.toKm) && $0.labels.count <= 32 &&
                    Set($0.labels).count == $0.labels.count && $0.labels.allSatisfy(label)
            } && data.permanentSpeedUnavailableRanges.allSatisfy { interval($0.fromKm, $0.toKm) }
    }

    private static func heightSeries(_ input: [Element], length: Double) throws -> TrainTrackProfile.HeightSeries {
        guard input.count <= 20_000 else { throw Failure.invalidPayload }
        let epsilon = 0.000001
        var gaps: [ClosedRange<Double>] = []
        var runs: [TrainTrackProfile.Run] = []
        var points: [TrainTrackProfile.Point] = []
        var cursor = 0.0
        var height = 0.0
        func closeRun() {
            if !points.isEmpty { runs.append(.init(id: runs.count, points: points)); points.removeAll() }
        }
        func addGap(_ start: Double, _ end: Double) {
            closeRun()
            if let last = gaps.last, start <= last.upperBound + epsilon {
                gaps[gaps.count - 1] = last.lowerBound...max(last.upperBound, end)
            } else {
                gaps.append(start...end)
            }
        }
        for element in input.sorted(by: { $0.startKm < $1.startKm }) {
            let grade = element.gradePermille ?? 0
            guard element.startKm.isFinite, element.endKm.isFinite, grade.isFinite,
                  element.startKm >= 0, element.startKm >= cursor - epsilon,
                  element.endKm > max(element.startKm, cursor), element.endKm <= length + epsilon else {
                throw Failure.invalidPayload
            }
            let start = abs(element.startKm - cursor) < epsilon ? cursor : element.startKm
            let end = min(element.endKm, length)
            guard end > start else { throw Failure.invalidPayload }
            if start > cursor { addGap(cursor, start) }
            if element.noData == true {
                addGap(start, end)
            } else {
                if points.isEmpty { points.append(.init(km: start, relativeHeightM: height)) }
                height += (end - start) * grade
                points.append(.init(km: end, relativeHeightM: height))
            }
            cursor = end
        }
        if cursor < length { addGap(cursor, length) }
        closeRun()
        return .init(runs: runs, gaps: gaps)
    }
}

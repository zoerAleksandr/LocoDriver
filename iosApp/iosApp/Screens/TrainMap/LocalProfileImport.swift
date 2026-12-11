import Foundation

struct LocalProfileImport {
    struct Result: Sendable {
        let profiles: [TrainTrackProfile]
        let skipped: Int
    }

    private struct Section: Decodable {
        let name: String
        let elements: [Element]
        let stations: [Station]
    }
    private struct Element: Decodable {
        let startKm: Double
        let endKm: Double
        let gradePermille: Double
    }
    private struct Station: Decodable {
        let name: String
        let km: Double
    }
    private struct Extra: Decodable {
        let signals: [LocatedObject]?
        let crossings: [LocatedObject]?
        let brakeTests: [LocatedObject]?
        let brake_tests: [LocatedObject]?
    }
    private struct LocatedObject: Decodable {
        let km: Double
        let label: String?
        let text: String?
        let track: String?
        let facing: Int?
        let direction: String?
        let trackLabel: String?
    }
    private enum InputError: Error { case invalid, oversized }
    private static let maxBytes = 12 * 1024 * 1024

    /// A user-selected folder, or paired section/extra files from the same directory.
    static func load(_ selected: [URL]) -> Result {
        var roots: [URL] = []
        defer { roots.forEach { $0.stopAccessingSecurityScopedResource() } }
        var files: [URL] = []
        var skipped = 0
        for url in selected.prefix(64) {
            if url.startAccessingSecurityScopedResource() { roots.append(url) }
            let values = try? url.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey])
            if values?.isSymbolicLink == true { continue }
            if values?.isDirectory == true {
                guard let entries = try? FileManager.default.contentsOfDirectory(at: url,
                    includingPropertiesForKeys: [.isRegularFileKey, .isSymbolicLinkKey], options: [.skipsHiddenFiles]) else {
                    skipped += 1
                    continue
                }
                files += entries.filter {
                    let info = try? $0.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
                    return info?.isRegularFile == true && info?.isSymbolicLink != true
                }
            } else {
                files.append(url)
            }
        }
        let unique = Set(files.map(\.standardizedFileURL))
        let sections = unique.filter { $0.lastPathComponent.hasSuffix(".section.json") }
            .sorted { $0.path < $1.path }
        let decoder = JSONDecoder()
        var profiles: [TrainTrackProfile] = []
        for url in sections.prefix(32) {
            do {
                let section = try decoder.decode(Section.self, from: read(url))
                let stem = String(url.lastPathComponent.dropLast(".section.json".count))
                let extraURL = url.deletingLastPathComponent().appendingPathComponent(stem + ".extra.json")
                var extra: Extra?
                if unique.contains(extraURL) {
                    do { extra = try decoder.decode(Extra.self, from: read(extraURL)) }
                    catch { skipped += 1 }
                }
                profiles.append(try makeProfile(id: "local:\(url.path)", section: section, extra: extra))
            } catch {
                skipped += 1
            }
        }
        return .init(profiles: profiles.sorted { $0.section.localizedStandardCompare($1.section) == .orderedAscending },
                     skipped: skipped + max(0, sections.count - 32))
    }

    private static func read(_ url: URL) throws -> Data {
        let values = try url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey, .isSymbolicLinkKey])
        guard values.isRegularFile == true, values.isSymbolicLink != true else { throw InputError.invalid }
        guard let size = values.fileSize, (1...maxBytes).contains(size) else { throw InputError.oversized }
        let file = try FileHandle(forReadingFrom: url)
        defer { try? file.close() }
        guard let data = try file.read(upToCount: maxBytes + 1), data.count <= maxBytes else { throw InputError.oversized }
        return data
    }

    private static func makeProfile(id: String, section: Section, extra: Extra?) throws -> TrainTrackProfile {
        let name = section.name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, (1...20_000).contains(section.elements.count) else { throw InputError.invalid }
        let elements = section.elements.sorted { $0.startKm < $1.startKm }
        guard let length = elements.last?.endKm, length.isFinite, (0.001...2_000).contains(length) else {
            throw InputError.invalid
        }
        let tolerance = 0.000001
        var gaps: [ClosedRange<Double>] = []
        var runs: [TrainTrackProfile.Run] = []
        var points: [TrainTrackProfile.Point] = []
        var previous = 0.0
        var height = 0.0
        for element in elements {
            guard element.startKm.isFinite, element.endKm.isFinite, element.gradePermille.isFinite,
                  abs(element.gradePermille) <= 150, element.startKm >= 0,
                  element.startKm + tolerance >= previous,
                  element.endKm > max(element.startKm, previous), element.endKm <= length else {
                throw InputError.invalid
            }
            if element.startKm > previous + tolerance {
                if !points.isEmpty {
                    runs.append(.init(id: runs.count, points: points))
                    points = []
                }
                gaps.append(previous...element.startKm)
            }
            if points.isEmpty { points.append(.init(km: element.startKm, relativeHeightM: height)) }
            height += (element.endKm - element.startKm) * element.gradePermille
            points.append(.init(km: element.endKm, relativeHeightM: height))
            previous = element.endKm
        }
        if !points.isEmpty { runs.append(.init(id: runs.count, points: points)) }

        let stations = section.stations.filter { !$0.name.isEmpty && $0.km.isFinite && (0...length).contains($0.km) }
            .sorted { $0.km < $1.km }.map { TrainTrackProfile.Station(name: $0.name, km: $0.km) }
        var objects: [TrainTrackProfile.TrackObject] = []
        func add(_ input: [LocatedObject]?, kind: TrainTrackProfile.TrackObject.Kind) {
            for object in (input ?? []).prefix(4_000) where object.km.isFinite && (0...length).contains(object.km) {
                let title = [object.label, object.text].compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .first { !$0.isEmpty } ?? kind.title
                objects.append(.init(id: objects.count, kind: kind, km: object.km,
                                     name: String(title.prefix(160)), track: object.track,
                                     direction: kind == .signal ? object.facing : (object.direction == "forward" ? 1 : object.direction == "reverse" ? -1 : nil),
                                     trackLabel: object.trackLabel))
            }
        }
        add(extra?.signals, kind: .signal)
        add(extra?.crossings, kind: .crossing)
        add(extra?.brakeTests ?? extra?.brake_tests, kind: .brakeTest)
        objects.sort { $0.km < $1.km }
        return .init(id: id, section: name, lengthKm: length, runs: runs, gaps: gaps,
                     stations: stations, objects: objects, isLocalImport: true)
    }
}

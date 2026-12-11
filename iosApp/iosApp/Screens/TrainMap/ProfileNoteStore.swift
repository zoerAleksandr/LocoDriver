import CryptoKit
import Foundation

/// Local, private to the signed-in account and published section, like Android.
struct ProfileNoteStore {
    struct Scope: Equatable {
        let account: UUID
        let section: UUID
    }

    struct Entry: Codable {
        var id = UUID()
        let text: String
        let axisKm: Double
        let railKm: Double?
        let axisHash: String?
        let sectionVersion: Int
        let segmentName: String?

        init(text: String, axisKm: Double, segmentName: String?, profile: TrainTrackProfile) {
            self.text = text
            self.axisKm = axisKm
            self.segmentName = segmentName
            railKm = profile.absoluteMileage(at: axisKm)
            axisHash = profile.server?.axisHash.flatMap { $0.isEmpty ? nil : $0 }
            sectionVersion = profile.server?.version ?? 0
        }

        init(id: UUID, body: ProfileNoteSync.Body) {
            self.id = id
            text = body.text
            axisKm = body.axisKm
            railKm = body.railKm
            axisHash = body.axisHash
            sectionVersion = body.sectionVersion ?? 0
            segmentName = body.segmentName
        }

        var operation: ProfileNoteSync.Operation {
            .init(id: id, note: .init(text: text, axisKm: axisKm, railKm: railKm, axisHash: axisHash,
                                      sectionVersion: sectionVersion, segmentName: segmentName))
        }

        func axisKm(on profile: TrainTrackProfile) -> Double? {
            guard let server = profile.server else { return nil }
            let sameAxis = axisHash.map { $0 == server.axisHash }
                ?? ((server.axisHash?.isEmpty ?? true) && sectionVersion == server.version)
            if sameAxis { return (0...profile.lengthKm).contains(axisKm) ? axisKm : nil }
            guard let railKm else { return nil }
            let mileage = ProfileMileageInput(profile: profile)
            guard mileage.usesRailwayMileage else { return nil }
            var candidates = mileage.axisCandidates(for: railKm)
            if let segmentName {
                let segments = mileage.segments.filter { $0.name == segmentName }
                guard segments.count == 1, let segment = segments.first else { return nil }
                candidates = candidates.filter(segment.contains)
            }
            return candidates.count == 1 ? candidates.first : nil
        }
    }

    private struct State: Codable {
        var entries: [Entry] = []
        var pending: [ProfileNoteSync.Operation] = []
        var revision: Int64 = 0
    }

    var directory: URL? = nil

    func read(_ scope: Scope) throws -> [Entry] { try state(scope).entries }

    func pending(_ scope: Scope) throws -> [ProfileNoteSync.Operation] {
        Array(try state(scope).pending.filter { ($0.note?.text.unicodeScalars.count ?? 0) <= 4000 }.prefix(8))
    }

    private func state(_ scope: Scope) throws -> State {
        do {
            let data = try Data(contentsOf: file(for: scope))
            let decoder = JSONDecoder()
            if let state = try? decoder.decode(State.self, from: data) { return state }
            let prior = try decoder.decode([Entry].self, from: data)
            return .init(entries: prior, pending: prior.map(\.operation))
        } catch let error as NSError where error.domain == NSCocoaErrorDomain
            && error.code == NSFileReadNoSuchFileError {
            return .init()
        }
    }

    @discardableResult
    func add(_ entry: Entry, to scope: Scope) throws -> [Entry] {
        var state = try state(scope)
        state.entries.removeAll { $0.id == entry.id }
        state.entries.append(entry)
        state.pending.removeAll { $0.id == entry.id }
        state.pending.append(entry.operation)
        try write(state, scope: scope)
        return state.entries
    }

    @discardableResult
    func remove(_ id: UUID, from scope: Scope) throws -> [Entry] {
        var state = try state(scope)
        state.entries.removeAll { $0.id == id }
        state.pending.removeAll { $0.id == id }
        state.pending.append(.init(id: id, note: nil))
        try write(state, scope: scope)
        return state.entries
    }

    func merge(_ snapshot: ProfileNoteSync.Snapshot, sent: [ProfileNoteSync.Operation], in scope: Scope) throws -> [Entry] {
        var state = try state(scope)
        guard snapshot.revision >= state.revision,
              snapshot.revision != state.revision || !sent.isEmpty else { return state.entries }
        let server = Dictionary(uniqueKeysWithValues: snapshot.operations.map { ($0.id, $0) })
        state.pending.removeAll { pending in
            sent.contains(pending) && server[pending.id].map { pending.note != nil || $0.note == nil } == true
        }
        let waiting = Dictionary(uniqueKeysWithValues: state.pending.map { ($0.id, $0) })
        state.entries = snapshot.operations.compactMap { operation in
            guard waiting[operation.id] == nil, let body = operation.note else { return nil }
            return Entry(id: operation.id, body: body)
        } + state.pending.compactMap { operation in
            // A remote tombstone always wins over a local unsent add.
            if let version = server[operation.id], version.note == nil { return nil }
            return operation.note.map { Entry(id: operation.id, body: $0) }
        }
        state.revision = snapshot.revision
        try write(state, scope: scope)
        return state.entries
    }

    private func write(_ state: State, scope: Scope) throws {
        let url = try file(for: scope)
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        #if os(iOS)
        try JSONEncoder().encode(state).write(to: url, options: [.atomic, .completeFileProtection])
        #else
        try JSONEncoder().encode(state).write(to: url, options: .atomic)
        #endif
    }

    private func file(for scope: Scope) throws -> URL {
        let base = try directory ?? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                             appropriateFor: nil, create: true)
        let identity = scope.account.uuidString.lowercased() + "/" + scope.section.uuidString.lowercased()
        let digest = SHA256.hash(data: Data(identity.utf8)).map { String(format: "%02x", $0) }.joined()
        return base.appendingPathComponent("ProfileNotes-v1", isDirectory: true)
            .appendingPathComponent(digest).appendingPathExtension("json")
    }
}

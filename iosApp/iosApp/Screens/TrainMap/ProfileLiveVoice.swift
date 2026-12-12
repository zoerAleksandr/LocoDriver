import AVFoundation
import Combine
import ComposeApp
import Foundation

/// Local, bounded debug journal. Do not pass GPS coordinates, dates from the
/// route, account/train identifiers, warning notes or text to this journal.
@MainActor
enum ProfileVoiceDiagnostics {
    static func record(_ channel: String, _ detail: String) {
        #if DEBUG
        let now = Date()
        if let previous = last[channel], previous.detail == detail {
            guard channel == "GPS", now.timeIntervalSince(previous.time) > 15 else { return }
        }
        let line = "\(now.formatted(.iso8601))  \(channel)  \(detail)"
        last[channel] = (detail, now)
        entries.append(line)
        if entries.count > 180 { entries.removeFirst(entries.count - 180) }
        guard let output else { return }
        try? FileManager.default.createDirectory(at: output.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? entries.joined(separator: "\n").write(to: output, atomically: true, encoding: .utf8)
        #endif
    }

    #if DEBUG
    static var output: URL? {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first?
            .appendingPathComponent("du61-diagnostics.txt")
    }

    private static var last: [String: (detail: String, time: Date)] = [:]
    private static var entries: [String] = {
        guard let output, let data = try? String(contentsOf: output, encoding: .utf8) else { return [] }
        return data.split(separator: "\n").suffix(180).map(String.init)
    }()
    #endif
}

/// Scoped to the visible profile. Never uses the viewport, cursor, or a remembered GPS point.
@MainActor
final class ProfileLiveVoice: NSObject, ObservableObject, @preconcurrency AVSpeechSynthesizerDelegate {
    private let rules = ComposeApp.ProfileVoiceRuntime()
    private let engine = AVAudioEngine()
    private let node = AVAudioPlayerNode()
    private let tts = AVSpeechSynthesizer()
    private var file: AVAudioFile?
    private var clips: [String: [Int64]] = [:]
    private var scope: Scope?
    private var lastInput: ProfileGPSMonitor.VoiceFix?
    private var watchdog: Task<Void, Never>?
    private var generation = 0
    private var currentUtterance: AVSpeechUtterance?
    private var validatedDirection = false
    private var directionAnchor: Double?

    struct Scope: Equatable {
        let section: String
        let version: Int
        let axisHash: String?
        let account: UUID
        let route: String?
        let train: String?
        let track: String?
        let direction: Int
        let category: TrainTrackProfile.PermanentSpeedCategory
        let length: Int?
        let preferences: ProfileVoicePreferences
        let certifiedSpeed: Int?
    }

    override init() {
        super.init()
        engine.attach(node)
        tts.delegate = self
    }

    func reset() {
        if scope == nil, lastInput == nil { return }
        watchdog?.cancel()
        watchdog = nil
        stopPlayback()
        rules.reset()
        scope = nil
        lastInput = nil
        validatedDirection = false
        directionAnchor = nil
    }

    func loseFix() {
        watchdog?.cancel()
        watchdog = nil
        stopPlayback()
        rules.suspendFix(allowFinish: false)
        lastInput = nil
        validatedDirection = false
        directionAnchor = nil
    }

    func accept(_ fix: ProfileGPSMonitor.VoiceFix, scope next: Scope, profile: TrainTrackProfile,
                localWarnings: [ProfileLocalDU61Store.Entry], journal: [TrainTrackProfile.TemporarySpeedLimit]?,
                work: ProfileVoiceTrainContext?,
                composite: (coverage: CompositeDU61Voice, warnings: [TrainTrackProfile.TemporarySpeedLimit])? = nil) {
        if scope != next {
            reset()
            scope = next
        }
        let now = Self.clockMs()
        guard fix.receivedMs <= now, now - fix.receivedMs < rules.fixTimeoutMs() else {
            ProfileVoiceDiagnostics.record("GPS", "fix_expired_before_voice")
            loseFix()
            return
        }
        if let prior = lastInput {
            guard fix.timestamp > prior.timestamp else { return }
            if let composite {
                let elapsed = fix.timestamp.timeIntervalSince(prior.timestamp)
                let plausible = max(prior.speedKmh, fix.speedKmh) / 3.6 * elapsed + 20
                if elapsed > Double(rules.fixTimeoutMs()) / 1000 ||
                    abs(fix.axisKm - prior.axisKm) * 1000 > plausible ||
                    !composite.coverage.continuous(from: prior.axisKm, to: fix.axisKm, reversed: next.direction < 0) {
                    loseFix()
                }
            }
        }
        let signedAxis = fix.axisKm * Double(next.direction)
        if let anchor = directionAnchor, fix.speedKmh >= 5 {
            // At 5–10 km/h, fixes one second apart may each advance less than
            // three metres. Confirm cumulative motion, not one large GPS step.
            if signedAxis < anchor - 0.015 { loseFix() }
            else if signedAxis > anchor + 0.003 {
                validatedDirection = true
                directionAnchor = signedAxis
            }
        } else {
            directionAnchor = signedAxis
            validatedDirection = false
        }
        if directionAnchor == nil { directionAnchor = signedAxis }
        lastInput = fix
        watchdog?.cancel()
        let timeout = max(0, rules.fixTimeoutMs() - (now - fix.receivedMs))
        watchdog = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(timeout) * 1_000_000)
            guard !Task.isCancelled, let self else { return }
            let allowFinish = composite == nil && self.rules.finishAcrossGap(speedKmh: fix.speedKmh)
            ProfileVoiceDiagnostics.record("GPS", "fix_timeout; finish_playing=\(allowFinish)")
            self.rules.suspendFix(allowFinish: allowFinish)
            self.lastInput = nil
            self.validatedDirection = false
            self.directionAnchor = nil
            if !allowFinish { self.stopPlayback() }
        }

        // A selected direction is not GPS evidence of motion in that direction.
        // Confirm forward progression before arming speech, never treat a pan as movement.
        let speed = validatedDirection ? fix.speedKmh : min(fix.speedKmh, 0)
        let wall = Int64(Date().timeIntervalSince1970 * 1000)
        let direction = Int32(next.direction)
        let category: ComposeApp.PermanentSpeedCategory = switch next.category {
        case .passenger: .passenger
        case .freight: .freight
        case .freightEmpty: .freightEmpty
        }
        let warnings: [ComposeApp.ResolvedWarning]
        if let composite {
            warnings = composite.warnings.compactMap { item in
                rules.warning(key: "compound|\(item.track)|\(item.fromKm)|\(item.toKm)|\(item.speedKmh)",
                              section: next.section, fromKm: item.fromKm, toKm: item.toKm, kind: "speed",
                              speed: Int32(clamping: item.speedKmh), note: "")
            }
        } else {
            warnings = compileWarnings(profile: profile, scope: next, local: localWarnings, journal: journal, now: Date())
        }
        #if DEBUG
        let lead = Double(next.preferences[.du61].leadMeters)
        let aheadDistances = warnings.map {
            (next.direction > 0 ? $0.fromKm - fix.axisKm : fix.axisKm - $0.toKm) * 1000
        }.filter { $0 >= 0 }
        let inside = warnings.contains { $0.fromKm <= fix.axisKm && fix.axisKm <= $0.toKm }
        let zone = inside ? "inside" : aheadDistances.contains(where: { $0 <= lead }) ? "approach" :
            !aheadDistances.isEmpty ? "beyond_notice_distance" : !warnings.isEmpty ? "passed" : "none"
        let motion = fix.speedKmh < 5 ? "below_movement_threshold" : validatedDirection ? "confirmed" : "awaiting_selected_direction"
        ProfileVoiceDiagnostics.record("GPS", "matched_fix; movement=\(motion)")
        ProfileVoiceDiagnostics.record("DU61", "enabled=\(next.preferences[.du61].enabled); track_resolved=\(next.track != nil); local_total=\(localWarnings.count); local_current=\(localWarnings.filter { $0.isCurrent(for: profile) }.count); journal_ready=\(journal != nil); journal_total=\(journal?.count ?? 0); eligible=\(warnings.count); zone=\(zone)")
        #endif
        // A local preview number is not adequate for saying a higher limit in a real train.
        let certified = next.certifiedSpeed
        let speedRows: [ComposeApp.PermanentSpeedRange] =
            if next.train != nil, journal != nil, next.length != nil, let track = next.track, let certified {
                certifiedRanges(profile, track: track, category: next.category, ceiling: certified)
            } else { [] }
        let stations = profile.stations.map { ComposeApp.SectionStation(km: $0.km, name: $0.name, lat: nil, lon: nil) }
        let marks = (profile.server?.mileage ?? []).map {
            ComposeApp.KmMark(km: $0.axisKm, kmAbs: $0.absoluteKm, dir: Int32($0.direction), note: "", strict: false)
        }
        let brakes: [ComposeApp.SectionBrakeTest] = profile.objects.compactMap { object in
            guard object.kind == .brakeTest, object.direction == next.direction,
                  onTrack(object, selected: next.track) else { return nil }
            return ComposeApp.SectionBrakeTest(km: object.km, label: object.name, kind: "brake_test",
                direction: direction > 0 ? .forward : .reverse, railKm: object.railKm.map { KotlinInt(value: Int32(clamping: $0)) },
                picket: object.picket.map { KotlinInt(value: Int32(clamping: $0)) }, stoppingDistances: [], sourceLocation: nil)
        }
        var preferences = next.preferences
        if composite != nil {
            preferences[.crossings].enabled = false
            preferences[.brakeTests].enabled = false
            preferences[.permanentSpeed].enabled = false
        }
        let moving = rules.fix(
            section: next.section, axisKm: fix.axisKm, sectionLength: profile.lengthKm, direction: direction,
            speedKmh: speed, receivedMs: fix.receivedMs, nowMs: now,
            trainLengthMeters: composite == nil ? Int32(clamping: next.length ?? 0) : 0,
            du61: configuration(preferences[.du61]), crossings: configuration(preferences[.crossings]),
            brake: configuration(preferences[.brakeTests]), permanent: configuration(preferences[.permanentSpeed]),
            warningZones: warnings, crossingPositions: composite == nil ? crossingPositions(profile, scope: next, at: fix.axisKm) : [],
            speedRanges: speedRows, track: next.track ?? "", category: category, stations: stations, marks: marks,
            brakeTests: brakes, recordedStations: work?.stations ?? [],
            workStartedMs: work?.workStartedMs ?? 0, wallClockMs: wall,
            latitude: fix.latitude, longitude: fix.longitude, accuracyM: Float(fix.accuracy)
        )
        if moving { playNext() } else { stopPlayback() }
    }

    private func configuration(_ s: ProfileVoicePreferences.Settings) -> ComposeApp.VoiceCategorySettings {
        let seconds = if case let .time(seconds) = s.repetition { seconds } else { 0 }
        return rules.settings(enabled: s.enabled, leadMeters: Int32(s.leadMeters), repeatSeconds: Int32(seconds),
                              repeatSteps: s.distanceSteps.map { KotlinInt(value: Int32($0)) })
    }

    private func compileWarnings(profile: TrainTrackProfile, scope: Scope, local: [ProfileLocalDU61Store.Entry],
                                 journal: [TrainTrackProfile.TemporarySpeedLimit]?, now: Date) -> [ComposeApp.ResolvedWarning] {
        let selected = scope.track
        let journalZones = (journal ?? []).compactMap { item -> ComposeApp.ResolvedWarning? in
            guard item.track == selected, item.direction.applies(reversed: scope.direction < 0),
                  item.activeFrom.map({ $0 <= now }) ?? true, item.activeUntil.map({ now < $0 }) ?? true,
                  !profile.gaps.contains(where: { $0.lowerBound < item.toKm && item.fromKm < $0.upperBound }) else { return nil }
            return rules.warning(key: "journal|\(item.track)|\(item.fromKm)|\(item.toKm)|\(item.speedKmh)",
                section: scope.section, fromKm: item.fromKm, toKm: item.toKm, kind: "speed",
                speed: Int32(clamping: item.speedKmh), note: "")
        }
        return journalZones + local.compactMap { entry in
            guard entry.isCurrent(for: profile),
                  ProfileDU61Draft.canAnnounce(profile: profile, from: entry.fromAxis, to: entry.toAxis,
                                               warningTrack: entry.track, resolvedTrack: selected) else { return nil }
            return rules.warning(key: entry.id.uuidString, section: scope.section, fromKm: entry.fromAxis,
                toKm: entry.toAxis, kind: entry.kind.rawValue, speed: Int32(clamping: entry.speed ?? 0), note: entry.note)
        }
    }

    private func onTrack(_ object: TrainTrackProfile.TrackObject, selected: String?) -> Bool {
        guard let label = object.trackLabel ?? object.track, Int(label) != nil else { return true }
        return label == selected
    }

    private func crossingPositions(_ profile: TrainTrackProfile, scope: Scope, at km: Double) -> [KotlinDouble] {
        let hasSignals = profile.objects.contains { $0.kind == .signal }
        let rule = profile.server?.trackDirectionRules.first { $0.fromKm <= km && km < $0.toKm }
        let selectedRow: ComposeApp.SignalTrack? = scope.track == "1" ? .odd : scope.track == "2" ? .even
            : rule.map { $0.evenAxisDir == scope.direction ? .even : .odd }
        return profile.objects.compactMap { object in
            guard object.kind == .crossing, onTrack(object, selected: scope.track) else { return nil }
            let track: ComposeApp.CrossingTrack = switch object.track?.uppercased() {
            case "E", "EVEN", "Ч": .even
            case "O", "ODD", "Н": .odd
            default: .all
            }
            let crossing = ComposeApp.SectionCrossing(km: object.km, label: object.name, kind: "crossing", track: track)
            return crossing.visibleFor(signalTrack: selectedRow, sectionHasSignals: hasSignals) ? KotlinDouble(value: object.km) : nil
        }
    }

    private func certifiedRanges(_ profile: TrainTrackProfile, track: String,
                                 category: TrainTrackProfile.PermanentSpeedCategory, ceiling: Int) -> [ComposeApp.PermanentSpeedRange] {
        guard let data = profile.server else { return [] }
        let blockers = profile.gaps + data.permanentSpeedUnavailableRanges.compactMap { gap in
            gap.fromKm <= gap.toKm ? gap.fromKm...gap.toKm : nil
        }
        return data.permanentSpeeds.filter { $0.track == track }.flatMap { row -> [ComposeApp.PermanentSpeedRange] in
            guard let speed = row.speed(for: category), row.fromKm < row.toKm else { return [] }
            let spans = data.permanentSpeedTrackRanges.filter { $0.labels.contains(track) }
            return spans.compactMap { span in
                let low = max(span.fromKm, row.fromKm), high = min(span.toKm, row.toKm)
                guard high > low, !blockers.contains(where: { $0.lowerBound < high && low < $0.upperBound }) else { return nil }
                let kmh = KotlinInt(value: Int32(min(speed, ceiling)))
                return ComposeApp.PermanentSpeedRange(track: track, fromKm: low, toKm: high, freight: kmh, freightEmpty: kmh, passenger: kmh)
            }
        }
    }

    private static func clockMs() -> Int64 { Int64(ProcessInfo.processInfo.systemUptime * 1000) }

    private func prepareAudio() throws -> AVAudioFile {
        if let file { return file }
        guard let bundle = Bundle.main.url(forResource: "ProfileVoiceVera", withExtension: "bundle") else { throw CocoaError(.fileNoSuchFile) }
        let source = try AVAudioFile(forReading: bundle.appendingPathComponent("Vera.caf"))
        let map = try JSONDecoder().decode([String: [Int64]].self, from: Data(contentsOf: bundle.appendingPathComponent("Vera.json")))
        clips = map
        engine.connect(node, to: engine.mainMixerNode, format: source.processingFormat)
        file = source
        return source
    }

    private func playNext() {
        guard let phrase = rules.poll(nowMs: Self.clockMs()) else { return }
        let kind = phrase.keys.contains(where: { $0.hasPrefix("du_") }) ? "du61" : phrase.keys.isEmpty ? "tts" : "other"
        ProfileVoiceDiagnostics.record("QUEUE", "dequeued; kind=\(kind); fragments=\(phrase.keys.count)")
        if phrase.keys.isEmpty { speakText(phrase.text); return }
        do {
            let source = try prepareAudio()
            let ranges = try phrase.keys.map { key -> (Int64, AVAudioFrameCount) in
                guard let range = clips[key], range.count == 2, range[0] >= 0, range[1] > 0,
                      range[1] <= 480_000, range[0] + range[1] <= source.length else { throw CocoaError(.fileReadCorruptFile) }
                return (range[0], AVAudioFrameCount(range[1]))
            }
            // Read first, then schedule all buffers together for seamless playback.
            let buffers = try ranges.map { first, count -> AVAudioPCMBuffer in
                guard let buffer = AVAudioPCMBuffer(pcmFormat: source.processingFormat, frameCapacity: count)
                else { throw CocoaError(.fileReadCorruptFile) }
                source.framePosition = first
                try source.read(into: buffer, frameCount: count)
                guard buffer.frameLength == count else { throw CocoaError(.fileReadCorruptFile) }
                return buffer
            }
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
            try session.setActive(true)
            if !engine.isRunning { try engine.start() }
            let token = generation
            let speechTail = phrase.tail
            for (index, buffer) in buffers.enumerated() {
                if index == buffers.count - 1 {
                    node.scheduleBuffer(buffer, completionCallbackType: .dataPlayedBack) { [weak self] _ in
                        Task { @MainActor in
                            guard let self, self.generation == token else { return }
                            if let tail = speechTail, !tail.isEmpty { self.speakText(tail) }
                            else { self.complete(performed: true) }
                        }
                    }
                } else { node.scheduleBuffer(buffer) }
            }
            node.play()
            #if DEBUG
            let outputs = session.currentRoute.outputs.map { $0.portType.rawValue }.joined(separator: ",")
            ProfileVoiceDiagnostics.record("AUDIO", "started; kind=\(kind); route=\(outputs); volume_zero=\(session.outputVolume == 0)")
            #endif
        } catch {
            ProfileVoiceDiagnostics.record("AUDIO", "recording_failed; code=\((error as NSError).code); using_tts")
            // Same fallback boundary as Android: arbitrary text, or recordings unavailable.
            speakText(phrase.text)
        }
    }

    private func speakText(_ text: String) {
        guard !text.isEmpty, let voice = AVSpeechSynthesisVoice(language: "ru-RU") else {
            complete(performed: false)
            return
        }
        let message = AVSpeechUtterance(string: text)
        message.voice = voice
        ProfileVoiceDiagnostics.record("AUDIO", "tts_started")
        currentUtterance = message
        tts.speak(message)
    }

    private func complete(performed: Bool) {
        ProfileVoiceDiagnostics.record("AUDIO", performed ? "completed" : "not_played")
        node.stop()
        engine.pause()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        rules.playbackFinished(performed: performed)
        playNext()
    }

    private func stopPlayback() {
        generation += 1
        let playing = node.isPlaying || tts.isSpeaking || engine.isRunning
        node.stop()
        engine.pause()
        currentUtterance = nil
        tts.stopSpeaking(at: .immediate)
        if playing {
            ProfileVoiceDiagnostics.record("AUDIO", "stopped_before_completion")
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        guard currentUtterance === utterance else { return }
        currentUtterance = nil
        complete(performed: true)
    }
}

import Foundation
import SwiftUI

@MainActor
final class ProfileInstruments: ObservableObject {
    enum Phase { case idle, running, stopped }

    struct RailScope: Equatable {
        let sectionID: String
        let trackLabel: String?
        let axisRevision: Int?
        let trainID: String?
    }

    struct RailPosition {
        let scope: RailScope
        let axisKm: Double
        let timestamp: Date
    }

    struct Note: Identifiable {
        var id = UUID()
        let km: Double
        let text: String
        let segment: String?
    }

    @Published private(set) var stopwatch = Phase.idle
    @Published private(set) var distancePhase = Phase.idle
    @Published private var railPosition: RailPosition?
    @Published private var lastMeasuredMeters: Double?
    @Published var lengthOverrides: [String: Int] = [:]

    private let clock = ContinuousClock()
    private var started: ContinuousClock.Instant?
    private var stoppedSeconds: Int64 = 0
    private var railScope: RailScope?
    private var origin: RailPosition?
    #if DEBUG
    private var demoTask: Task<Void, Never>?
    private var useDemoAxis = false
    #endif

    var elapsedSeconds: Int64 {
        started.map { max(0, $0.duration(to: clock.now).components.seconds) } ?? stoppedSeconds
    }

    func stopwatchAction() {
        switch stopwatch {
        case .idle:
            started = clock.now
            stopwatch = .running
        case .running:
            stoppedSeconds = elapsedSeconds
            started = nil
            stopwatch = .stopped
        case .stopped:
            stoppedSeconds = 0
            stopwatch = .idle
        }
    }

    func selectRailScope(_ scope: RailScope?, isPreview: Bool) {
        guard scope != railScope else { return }
        railScope = scope
        railPosition = nil
        resetDistance()
        #if DEBUG
        useDemoAxis = isPreview && ProcessInfo.processInfo.arguments.contains("-trainMapUITest")
        if useDemoAxis, let scope {
            acceptMatchedPosition(.init(scope: scope, axisKm: 2, timestamp: .now))
        }
        #endif
    }

    /// The caller must pass a matched stationing point along the selected track, never a raw GPS fix or cursor.
    func acceptMatchedPosition(_ position: RailPosition) {
        guard position.scope == railScope, position.axisKm.isFinite, position.axisKm >= 0,
              isFresh(position, at: .now), railPosition.map({ $0.timestamp <= position.timestamp }) ?? true else { return }
        railPosition = position
        if let origin, distancePhase == .running {
            lastMeasuredMeters = abs(position.axisKm - origin.axisKm) * 1000
        }
    }

    func loseRailMatch(for scope: RailScope) {
        if scope == railScope { railPosition = nil }
    }

    private func isFresh(_ position: RailPosition, at now: Date) -> Bool {
        let age = now.timeIntervalSince(position.timestamp)
        return (-2...12).contains(age)
    }

    private func currentPosition(at now: Date) -> RailPosition? {
        guard let railPosition, isFresh(railPosition, at: now) else { return nil }
        return railPosition
    }

    func canStart(at now: Date) -> Bool {
        #if DEBUG
        if useDemoAxis && railScope != nil { return true }
        #endif
        return currentPosition(at: now) != nil
    }

    var distanceStartKm: Double? { origin?.axisKm }

    func measuredMeters(at now: Date) -> Double? {
        switch distancePhase {
        case .idle: return canStart(at: now) ? 0 : nil
        case .stopped, .running: return lastMeasuredMeters
        }
    }

    func isWaitingForPosition(at now: Date) -> Bool {
        distancePhase != .stopped && !canStart(at: now)
    }

    func distanceAction() {
        switch distancePhase {
        case .idle:
            #if DEBUG
            if useDemoAxis, let scope = railScope {
                let km = railPosition?.axisKm ?? 2
                acceptMatchedPosition(.init(scope: scope, axisKm: km, timestamp: .now))
                demoTask?.cancel()
                demoTask = Task { [weak self] in
                    try? await Task.sleep(nanoseconds: 650_000_000)
                    guard !Task.isCancelled else { return }
                    self?.acceptMatchedPosition(.init(scope: scope, axisKm: km + 0.18, timestamp: .now))
                }
            }
            #endif
            guard let position = currentPosition(at: .now) else { return }
            origin = position
            lastMeasuredMeters = 0
            distancePhase = .running
        case .running:
            #if DEBUG
            demoTask?.cancel()
            #endif
            distancePhase = .stopped
        case .stopped:
            resetDistance()
        }
    }

    private func resetDistance() {
        #if DEBUG
        demoTask?.cancel()
        demoTask = nil
        #endif
        origin = nil
        lastMeasuredMeters = nil
        distancePhase = .idle
    }

    static func timeLabel(_ seconds: Int64) -> String {
        String(format: "%02lld:%02lld:%02lld", seconds / 3600, (seconds / 60) % 60, seconds % 60)
    }

    static func actionLabel(_ state: Phase) -> String {
        switch state {
        case .idle: return "Старт"
        case .running: return "Стоп"
        case .stopped: return "Сброс"
        }
    }
}

/// Floats over the graph rather than participating in its layout.
struct ProfileInstrumentOverlay: View {
    @ObservedObject var instruments: ProfileInstruments
    let trainLength: Int?
    let showDistance: Bool
    let showClock: Bool

    var body: some View {
        GeometryReader { geometry in
            let gap: CGFloat = 8
            let inset: CGFloat = 8
            // Leave an exposed strip at the trailing edge on narrow screens.
            let available = max(0, geometry.size.width - 2 * inset - 18)
            let clockWidth = min(162, max(116, available * 0.4))
            let distanceWidth = min(242, max(0, available - (showClock ? clockWidth + gap : 0)))
            HStack(alignment: .bottom, spacing: gap) {
                if showDistance {
                    ProfileDistanceCard(instruments: instruments, trainLength: trainLength)
                        .frame(width: distanceWidth)
                }
                if showClock {
                    ProfileClockCard(instruments: instruments)
                        .frame(width: clockWidth)
                }
            }
            .padding(inset)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
        }
    }
}

struct ProfileClockCard: View {
    @ObservedObject var instruments: ProfileInstruments
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Секундомер").font(.subheadline.weight(.semibold))
            TimelineView(.periodic(from: .now, by: 0.25)) { _ in
                Text(ProfileInstruments.timeLabel(instruments.elapsedSeconds))
                    .font(.headline.monospacedDigit())
                    .lineLimit(1).minimumScaleFactor(0.75)
                    .accessibilityIdentifier("profile.clock.value")
            }
            Button(ProfileInstruments.actionLabel(instruments.stopwatch), action: instruments.stopwatchAction)
                .buttonStyle(.bordered).tint(DSColor.accent)
                .accessibilityIdentifier("profile.clock.action")
        }
        .profileToolCard()
    }
}

struct ProfileDistanceCard: View {
    @ObservedObject var instruments: ProfileInstruments
    let trainLength: Int?

    private func value(_ meters: Double?) -> String {
        guard let meters else { return "—" }
        if meters < 1000 { return "\(Int(meters.rounded())) м" }
        return (meters / 1000).formatted(.number.precision(.fractionLength(1)).locale(Locale(identifier: "ru_RU"))) + " км"
    }

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { _ in
            let now = Date.now
            let meters = instruments.measuredMeters(at: now)
            let trainMeters = trainLength.flatMap { $0 > 0 ? $0 : nil }
            let maxMeters = trainMeters.map(Double.init) ?? max(1000, ceil((meters ?? 0) / 1000) * 1000)
            let cleared = trainMeters.map { (meters ?? 0) >= Double($0) } ?? false
            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 4) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Расстояние").font(.subheadline.weight(.semibold))
                        Text(value(meters)).font(.headline.monospacedDigit())
                            .foregroundStyle(cleared ? DSColor.accent : DSColor.text)
                            .lineLimit(1).minimumScaleFactor(0.75)
                            .accessibilityLabel(meters == nil ? "Нет привязки к пути" : value(meters))
                            .accessibilityIdentifier("profile.distance.value")
                    }
                    Spacer(minLength: 0)
                    Button(ProfileInstruments.actionLabel(instruments.distancePhase), action: instruments.distanceAction)
                        .buttonStyle(.bordered).tint(DSColor.accent)
                        .disabled(instruments.distancePhase == .idle && !instruments.canStart(at: now))
                        .accessibilityIdentifier("profile.distance.action")
                }
                Canvas { context, size in
                    let y = size.height - 2
                    let width = max(0, size.width - 2)
                    var ticks = Path()
                    for index in 0...4 {
                        let x = 1 + width * CGFloat(index) / 4
                        ticks.move(to: CGPoint(x: x, y: y))
                        ticks.addLine(to: CGPoint(x: x, y: index.isMultiple(of: 2) ? 1 : y / 2))
                    }
                    context.stroke(ticks, with: .color(DSColor.borderStrong), lineWidth: 1)
                    let end = max(0, min(1, (meters ?? 0) / maxMeters))
                    let line = Path { p in
                        p.move(to: CGPoint(x: 1, y: y))
                        p.addLine(to: CGPoint(x: 1 + width, y: y))
                    }
                    context.stroke(line, with: .color(DSColor.borderStrong), lineWidth: 2)
                    if end > 0 {
                        let fill = Path { p in
                            p.move(to: CGPoint(x: 1, y: y))
                            p.addLine(to: CGPoint(x: 1 + width * CGFloat(end), y: y))
                        }
                        context.stroke(fill, with: .color(DSColor.accent), lineWidth: 3)
                    }
                }
                .frame(height: 12)
                .accessibilityHidden(true)
                HStack {
                    Text("0 м")
                    Spacer()
                    Text(trainMeters.map { "Поезд \($0) м" } ?? value(maxMeters))
                }
                .font(.caption2.monospacedDigit()).foregroundStyle(.secondary)
                if instruments.isWaitingForPosition(at: now) {
                    Text("Ожидание привязки GPS к пути")
                        .font(.caption2).foregroundStyle(.secondary)
                }
            }
            .profileToolCard()
        }
    }
}

private extension View {
    func profileToolCard() -> some View {
        self.frame(maxWidth: .infinity, minHeight: 80, alignment: .topLeading)
            .padding(8)
            .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(DSColor.borderStrong.opacity(0.65), lineWidth: 0.7))
            .shadow(color: .black.opacity(0.14), radius: 5, x: 0, y: 2)
    }
}

import SwiftUI
import ComposeApp

/// Блок «ОТРАБОТАНО» и карусель метрик (§4.4 п.3–4). Макет: `HeroCard`, `HeroStatRow`.
struct HomeHeroSection: View {
    let ui: HomeIosScreenUi
    let motion: HomeWorkedMotion?
    let meterMotion: HomeIndicatorMotion?
    let heldMeters: [[Double]]?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Binding var page: Int
    let onOpenStatistics: () -> Void

    @State private var tip: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            header
            carousel
                .padding(.top, DSSpacing.lg)
            pageIndicator
                .padding(.top, DSSpacing.md)
        }
        .padding(.top, DSSpacing.lg)
    }

    // MARK: - «ОТРАБОТАНО»

    private var header: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(alignment: .firstTextBaseline) {
                Text("Отработано").dsTextStyle(.group)
                Spacer(minLength: DSSpacing.sm)
                Text(motion == nil ? ui.moneyText : "считаем деньги")
                    .contentTransition(.opacity)
                    .font(DSFont.mono(17, .semibold))
                    .foregroundColor(motion == nil && ui.moneyState == 1 ? DSColor.text : DSColor.textMuted)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            // Адаптивная раскладка: если не помещается — чип строкой выше, разбивка под числом.
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .lastTextBaseline, spacing: DSSpacing.sm) {
                    totalText
                    breakdown
                    Spacer(minLength: DSSpacing.sm)
                    chip
                }
                VStack(alignment: .leading, spacing: 6) {
                    HStack { Spacer(minLength: 0); chip }
                    totalText
                    breakdown
                }
            }
            if let tip = tip {
                Text(tip)
                    .dsTextStyle(.captionMuted)
                    .transition(.opacity)
            }
        }
        .padding(.horizontal, 6)
    }

    @ViewBuilder
    private var totalText: some View {
        let display = motion?.result ?? motion?.previous ?? ui.totalTimeText
        if let display {
            let landing = reduceMotion ? nil : motion?.landing
            let rollingFrom = landing == nil ? nil : motion?.previous
            let waiting = motion != nil && landing == nil
            HomeWorkedReadout(display: display, previous: rollingFrom, landing: landing)
                .opacity(waiting ? 0.55 : 1)
                // The readout drives its own motion. The month animation must not fade it again.
                .transaction { $0.animation = nil }
                .accessibilityRepresentation {
                    Text(display)
                        .accessibilityLabel(waiting ? "Расчёт отработанного времени" : display)
                        .accessibilityIdentifier(waiting ? "home.month.waiting" :
                            (landing == nil ? "home.month.worked" : "home.month.drum"))
                }
                .onTapGesture { if motion == nil { showTip("Общее отработанное время") } }
        } else if ui.isTotalTimeError {
            Text("Ошибка").font(DSFont.sans(17, .semibold)).foregroundColor(DSColor.danger)
        } else {
            ProgressView().tint(DSColor.textMuted).frame(height: 46)
        }
    }

    @ViewBuilder
    private var breakdown: some View {
        if let text = ui.breakdownText {
            Text(text)
                .contentTransition(.opacity)
                .font(DSFont.mono(14, .medium))
                .foregroundColor(DSColor.textMuted)
                .lineLimit(1)
                .fixedSize()
                .opacity(motion == nil ? 1 : 0)
                .accessibilityHidden(motion != nil)
                .onTapGesture { if motion == nil { showTip("Рабочие + праздничные часы") } }
        }
    }

    @ViewBuilder
    private var chip: some View {
        if let text = ui.normaChipText {
            DSPill(text: text, tone: text.hasPrefix("сверх") ? .accent : .muted)
                .contentTransition(.opacity)
                .fixedSize()
                .opacity(motion == nil ? 1 : 0)
                .accessibilityHidden(motion != nil)
        }
    }

    private func showTip(_ text: String) {
        withAnimation { tip = text }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
            withAnimation { if tip == text { tip = nil } }
        }
    }

    // MARK: - Карусель

    private var carousel: some View {
        TabView(selection: $page) {
            ForEach(Array(ui.metricPages.enumerated()), id: \.offset) { index, rows in
                VStack(alignment: .leading, spacing: 14) {
                    ForEach(Array(rows.enumerated()), id: \.offset) { rowIndex, row in
                        HomeMetricRowView(
                            row: row,
                            progress: HomeIndicatorMotion.meter(in: heldMeters ?? [], page: index, row: rowIndex)
                                ?? Double(row.progress),
                            movement: reduceMotion ? nil : meterMotion?.movement(page: index, row: rowIndex)
                        )
                    }
                    Spacer(minLength: 0)
                }
                .padding(22)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .background(DSColor.surface)
                .clipShape(RoundedRectangle(cornerRadius: DSRadius.xl, style: .continuous))
                .dsShadow(.md)
                .padding(.horizontal, 2)
                .padding(.bottom, 10)
                .tag(index)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        // Все страницы по три строки — высота карусели постоянна.
        .frame(height: 178)
        .contentShape(Rectangle())
        .onTapGesture { onOpenStatistics() }
    }

    private var pageIndicator: some View {
        HStack(spacing: 6) {
            ForEach(0..<max(ui.metricPages.count, 1), id: \.self) { index in
                Capsule()
                    .fill(index == page ? DSColor.textMuted : DSColor.borderStrong)
                    .frame(width: index == page ? 18 : 6, height: 6)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: page)
        .frame(maxWidth: .infinity)
    }
}

struct HomeWorkedMotion {
    static let landingDuration: Foundation.TimeInterval = 0.21
    let previous: String?
    let landing: Date?
    let result: String?

    struct Columns {
        let start: [Character]
        let end: [Character]
        let startCount: Int
        let endCount: Int

        func visibleCount(at progress: Double) -> Double {
            Double(startCount) + Double(endCount - startCount) * min(max(progress, 0), 1)
        }

        func leadingOffsetInColumns(at progress: Double) -> Double {
            visibleCount(at: progress) - Double(end.count)
        }
    }

    /// Align old and new glyphs at their separator only for the duration of a roll.
    /// The idle readout keeps its real width, with no reserved leading space.
    static func columns(from old: String, to new: String) -> Columns? {
        guard old != new else { return nil }
        let startCount = old.count
        let endCount = new.count
        let count = max(startCount, endCount)
        let start = Array(String(repeating: " ", count: count - startCount) + old)
        let end = Array(String(repeating: " ", count: count - endCount) + new)
        for (from, to) in zip(start, end) where from != to {
            let fromIsSlot = from == " " || from.wholeNumberValue != nil
            let toIsSlot = to == " " || to.wholeNumberValue != nil
            if !fromIsSlot || !toIsSlot { return nil }
        }
        return Columns(start: start, end: end, startCount: startCount, endCount: endCount)
    }

    static func canRoll(from old: String, to new: String) -> Bool {
        columns(from: old, to: new) != nil
    }
}

/// Sizes the readout from the same font before and after the roll, and interpolates its real width.
private struct HomeWorkedReadoutLayout: Layout {
    let progress: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let before = subviews[0].sizeThatFits(.unspecified)
        let after = subviews[1].sizeThatFits(.unspecified)
        return CGSize(width: before.width + (after.width - before.width) * progress,
                      height: max(before.height, after.height))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews[0].place(at: bounds.origin, proposal: .unspecified)
        subviews[1].place(at: bounds.origin, proposal: .unspecified)
        subviews[2].place(at: bounds.origin, anchor: .topLeading, proposal: ProposedViewSize(bounds.size))
    }

    func explicitAlignment(of guide: VerticalAlignment, in bounds: CGRect, proposal: ProposedViewSize,
                           subviews: Subviews, cache: inout ()) -> CGFloat? {
        guard guide == .firstTextBaseline || guide == .lastTextBaseline else { return nil }
        return subviews[0].dimensions(in: .unspecified)[guide]
    }
}

private struct HomeWorkedReadout: View {
    let display: String
    let previous: String?
    let landing: Date?

    var body: some View {
        Group {
            if let landing, let previous, let columns = HomeWorkedMotion.columns(from: previous, to: display) {
                TimelineView(.animation) { clock in
                    let t = min(max(clock.date.timeIntervalSince(landing) / HomeWorkedMotion.landingDuration, 0), 1)
                    readout(progress: 1 - pow(1 - t, 3), columns: columns)
                }
            } else {
                readout(progress: 1, columns: nil)
            }
        }
        .clipped()
        .transition(.identity)
    }

    private func readout(progress: Double, columns: HomeWorkedMotion.Columns?) -> some View {
        let glyphs = columns?.end ?? Array(display)
        let old = columns?.start ?? glyphs
        let startCount = columns?.startCount ?? glyphs.count
        let endCount = columns?.endCount ?? glyphs.count
        let visibleCount = columns?.visibleCount(at: progress) ?? Double(endCount)
        let shift = columns?.leadingOffsetInColumns(at: progress) ?? 0

        return HomeWorkedReadoutLayout(progress: CGFloat(progress)) {
            measurement(startCount)
            measurement(endCount)
            Canvas { context, size in
                guard visibleCount > 0, size.width > 0 else { return }
                let slotWidth = size.width / CGFloat(visibleCount)
                let center = size.height / 2
                for (index, current) in glyphs.enumerated() {
                    let x = (CGFloat(Double(index) + shift) + 0.5) * slotWidth
                    if old[index] != current, progress < 1 {
                        context.draw(glyph(old[index]), at: CGPoint(x: x, y: center - CGFloat(progress) * size.height))
                        context.draw(glyph(current), at: CGPoint(x: x, y: center + CGFloat(1 - progress) * size.height))
                    } else {
                        context.draw(glyph(current), at: CGPoint(x: x, y: center))
                    }
                }
            }
        }
    }

    private func measurement(_ count: Int) -> some View {
        Text(String(repeating: "0", count: count))
            .font(DSFont.mono(46, .heavy))
            .tracking(-1.5)
            .lineLimit(1)
            .fixedSize()
            .hidden()
    }

    private func glyph(_ value: Character) -> Text {
        Text(String(value)).font(DSFont.mono(46, .heavy)).foregroundColor(DSColor.text)
    }
}

/// Sample progress independently of the TabView host's animation transaction.
struct HomeIndicatorMotion {
    static let duration: Foundation.TimeInterval = 0.38
    let from: [[Double]]
    let to: [[Double]]
    let began: Date

    struct Movement {
        let from: Double
        let to: Double
        let began: Date

        func value(at date: Date) -> Double {
            let t = min(max(date.timeIntervalSince(began) / HomeIndicatorMotion.duration, 0), 1)
            return from + (to - from) * (t * t * (3 - 2 * t))
        }
    }

    static func meter(in rows: [[Double]], page: Int, row: Int) -> Double? {
        guard rows.indices.contains(page), rows[page].indices.contains(row) else { return nil }
        return rows[page][row]
    }

    func movement(page: Int, row: Int) -> Movement? {
        guard let start = Self.meter(in: from, page: page, row: row),
              let target = Self.meter(in: to, page: page, row: row), start != target else { return nil }
        return Movement(from: start, to: target, began: began)
    }

    func sample(at date: Date) -> [[Double]] {
        to.enumerated().map { page, rows in
            rows.enumerated().map { row, target in
                movement(page: page, row: row)?.value(at: date) ?? target
            }
        }
    }
}

/// Строка метрики: подпись … mono-значение + тонкая полоса (макет `HeroStatRow`).
struct HomeMetricRowView: View {
    let row: HomeIosMetricRow
    let progress: Double
    let movement: HomeIndicatorMotion.Movement?

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack(alignment: .firstTextBaseline) {
                Text(row.label)
                    .contentTransition(.opacity)
                    .font(DSFont.sans(14))
                    .foregroundColor(DSColor.textMuted)
                    .lineLimit(1)
                Spacer(minLength: DSSpacing.sm)
                value
            }
            if let movement {
                TimelineView(.animation) { clock in
                    meter(movement.value(at: clock.date))
                }
            } else {
                meter(progress)
            }
        }
    }

    private func meter(_ progress: Double) -> some View {
        HomeProgressBar(
            progress: progress,
            height: 4,
            fill: row.label == "Сверх нормы" ? DSColor.warning : DSColor.accent,
            track: DSColor.bgSubtle
        )
        .transaction { $0.animation = nil }
    }

    @ViewBuilder
    private var value: some View {
        if row.isError {
            Text("Ошибка").font(DSFont.sans(14, .medium)).foregroundColor(DSColor.danger)
        } else if let value = row.value {
            Text(value)
                .contentTransition(.opacity)
                .font(DSFont.mono(14, .semibold))
                .foregroundColor(row.progress > 0 ? DSColor.text : DSColor.textFaint)
        } else {
            ProgressView().scaleEffect(0.6).frame(width: 16, height: 16)
        }
    }
}

/// Тонкая полоса прогресса с дорожкой.
struct HomeProgressBar: View {
    let progress: Double
    var height: CGFloat = 3
    var fill: Color = DSColor.accent
    var track: Color = DSColor.accentSoft

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(track)
                Capsule()
                    .fill(fill)
                    .frame(width: geo.size.width * CGFloat(min(max(progress, 0), 1)))
            }
        }
        .frame(height: height)
    }
}

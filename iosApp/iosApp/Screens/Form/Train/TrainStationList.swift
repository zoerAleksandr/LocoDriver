import SwiftUI
import ComposeApp

// Список станций следования (§6.2 п.5): строки станций, карточки перегонов, пилюли сводки,
// секундомер. Макет: design/src/ios-add-train.jsx → RouteStationRow.

struct TrainStationListView: View {
    let state: TrainScreenState
    let editingOrder: Bool
    let onStation: (Int) -> Void
    let onSegment: (Int) -> Void
    let onMove: (Int, Int) -> Void
    let onDelete: (Int) -> Void

    private var rows: [TrainRowUi] { (state.rows as? [TrainRowUi]) ?? [] }
    private var stations: [TrainStationUi] { (state.stations as? [TrainStationUi]) ?? [] }
    private var offset: Int { 3 * 3600 } // BUG-22 (паритет с Android): список всегда в GMT+3, шторка — в поясе пользователя.

    private let timelineInset: CGFloat = 12
    private let timelineColumn: CGFloat = 14
    private let timelineSpacing: CGFloat = 6

    var body: some View {
        DSCard {
            VStack(spacing: 0) {
                ForEach(visibleRows, id: \.key) { row in
                    let index = Int(row.stationIndex)
                    if row.isSegment {
                        segmentView(row)
                    } else if stations.indices.contains(index) {
                        stationRow(stations[index], index: index)
                    }
                }
            }
            .padding(.vertical, 6)
            .backgroundPreferenceValue(TrainTimelineCenters.self) { centers in
                GeometryReader { proxy in
                    let points = centers.map { proxy[$0] }
                    if let top = points.min(by: { $0.y < $1.y }),
                       let bottom = points.max(by: { $0.y < $1.y }), top.y < bottom.y {
                        // One stroke, anchored to the station markers rather than individual row heights.
                        Path { path in
                            path.move(to: top)
                            path.addLine(to: CGPoint(x: top.x, y: bottom.y))
                        }
                        .stroke(DSColor.borderStrong, lineWidth: 1.5)
                    }
                }
                .allowsHitTesting(false)
                .accessibilityHidden(true)
            }
        }
    }

    private var visibleRows: [TrainRowUi] {
        rows.filter { !$0.isSegment || (state.showSegments || $0.travelText != nil) }
    }

    // MARK: Станция

    private func stationMarker(filled: Bool) -> some View {
        Circle()
            .fill(filled ? DSColor.accent : DSColor.surface)
            .frame(width: 9, height: 9)
            .overlay(Circle().stroke(filled ? DSColor.accent : DSColor.textMuted, lineWidth: 1.5))
            .frame(width: timelineColumn)
            .anchorPreference(key: TrainTimelineCenters.self, value: .center) { [$0] }
            .accessibilityHidden(true)
    }

    private func stationRow(_ s: TrainStationUi, index: Int) -> some View {
        let isTarget = s.id == state.timeActionStationId
        return HStack(spacing: timelineSpacing) {
            stationMarker(filled: isTarget)
            Button { onStation(index) } label: {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(s.name.isEmpty ? "Станция без названия" : s.name)
                            .font(.headline)
                            .foregroundStyle(s.isPassing ? DSColor.textMuted : DSColor.text)
                        if let sub = subtitle(s) {
                            Text(sub).font(.caption).foregroundStyle(.secondary)
                        }
                        if s.isPassing {
                            timeLabel("Прослед.", s.arrival?.int64Value)
                        } else {
                            ViewThatFits(in: .horizontal) {
                                HStack(spacing: 12) {
                                    if index != 0 || s.arrival != nil { timeLabel("Приб.", s.arrival?.int64Value) }
                                    if !s.isFinal || s.departure != nil { timeLabel("Отпр.", s.departure?.int64Value) }
                                }
                                VStack(alignment: .leading, spacing: 3) {
                                    if index != 0 || s.arrival != nil { timeLabel("Приб.", s.arrival?.int64Value) }
                                    if !s.isFinal || s.departure != nil { timeLabel("Отпр.", s.departure?.int64Value) }
                                }
                            }
                            if s.dwellText != nil { dwell(s) }
                        }
                        if isTarget {
                            Text(state.goIsDeparture ? "Ожидается отправление" : "Ожидается прибытие")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(DSColor.accent)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    if !editingOrder {
                        Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .frame(minHeight: 48)
                .background(isTarget ? DSColor.accentSoft : Color.clear, in: RoundedRectangle(cornerRadius: 12))
                .contentShape(Rectangle())
            }
            .buttonStyle(DSRowPressStyle())
            .accessibilityIdentifier("train.station.\(s.id)")
            .contextMenu {
                Button { moveUp(index) } label: { Label("Выше", systemImage: "arrow.up") }.disabled(!canMoveUp(index))
                Button { moveDown(index) } label: { Label("Ниже", systemImage: "arrow.down") }.disabled(!canMoveDown(index))
                Button(role: .destructive) { onDelete(index) } label: { Label("Удалить станцию", systemImage: "trash") }
            }
            if editingOrder {
                VStack(spacing: 0) {
                    orderButton("arrow.up", "Переместить выше", canMoveUp(index)) { moveUp(index) }
                    orderButton("arrow.down", "Переместить ниже", canMoveDown(index)) { moveDown(index) }
                }
            }
        }
        .padding(.horizontal, timelineInset)
        .fixedSize(horizontal: false, vertical: true)
    }

    private func timeLabel(_ title: String, _ date: Int64?) -> some View {
        Text("\(title) \(TrainTime.hm(date, offset: offset))")
            .font(.subheadline.monospacedDigit())
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: true, vertical: false)
    }

    private func orderButton(_ icon: String, _ label: String, _ enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).frame(width: 44, height: 44)
        }
        .tint(DSColor.accent)
        .disabled(!enabled)
        .accessibilityLabel(label)
    }

    private func canMoveUp(_ index: Int) -> Bool { canMove(from: index, to: state.isReversed ? index + 1 : index - 1) }
    private func canMoveDown(_ index: Int) -> Bool { canMove(from: index, to: state.isReversed ? index - 1 : index + 1) }
    private func canMove(from: Int, to: Int) -> Bool {
        guard stations.indices.contains(to) else { return false }
        let allowed = state.hasPhase ? 1..<(max(stations.count - 1, 1)) : 0..<stations.count
        return allowed.contains(from) && allowed.contains(to)
    }

    private func moveUp(_ index: Int) { onMove(index, state.isReversed ? index + 1 : index - 1) }
    private func moveDown(_ index: Int) { onMove(index, state.isReversed ? index - 1 : index + 1) }

    private func subtitle(_ s: TrainStationUi) -> String? {
        let hasTrack = !s.trackNumber.isEmpty
        switch (s.isPassing, hasTrack) {
        case (true, true): return "проходная · путь \(s.trackNumber)"
        case (true, false): return "проходная"
        case (false, true): return "путь \(s.trackNumber)"
        default: return nil
        }
    }

    @ViewBuilder
    private func dwell(_ s: TrainStationUi) -> some View {
        if let text = s.dwellText {
            let level = Int(s.dwellLevel)
            Text(text)
                .font(DSFont.mono(11, .bold))
                .foregroundColor(level == 0 ? DSColor.textMuted : (level == 2 ? Color.white : DSColor.ink))
                .padding(.horizontal, 5).padding(.vertical, 2)
                .background(level == 2 ? DSColor.danger : (level == 1 ? DSColor.warning : Color.clear))
                .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
        } else {
            Color.clear
        }
    }

    // MARK: Перегон

    @ViewBuilder
    private func segmentView(_ row: TrainRowUi) -> some View {
        let after = Int(row.stationIndex)
        HStack(spacing: timelineSpacing) {
            Color.clear.frame(width: timelineColumn, height: 0).accessibilityHidden(true)
            Group {
                if state.showSegments {
                    segmentCard(row)
                } else {
                    // Перегоны скрыты: время в пути остаётся компактной пилюлей на линии таймлайна.
                    HStack {
                        Text(row.travelText ?? "").font(DSFont.mono(12, .medium)).foregroundColor(DSColor.textMuted)
                            .padding(.horizontal, 10).padding(.vertical, 3)
                            .background(DSColor.bgSubtle).clipShape(Capsule())
                        Spacer()
                    }
                }
            }
            .onTapGesture { onSegment(after) }
        }
        .padding(.horizontal, timelineInset)
        .padding(.vertical, 4)
        .fixedSize(horizontal: false, vertical: true)
    }

    private func segmentCard(_ row: TrainRowUi) -> some View {
        let hasTrack = !row.segmentTrack.isEmpty
        let hasNotes = !row.segmentNotes.isEmpty
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                (row.isFuture ? DSIcon.locomotive : DSIcon.sort).image
                    .font(.system(size: 12, weight: .semibold)).foregroundColor(DSColor.textMuted)
                    .opacity(row.isFuture ? 1 : 0)
                    .frame(width: row.isFuture ? 14 : 0)
                Text("ПЕРЕГОН").dsTextStyle(.group)
                Spacer()
                if let t = row.travelText {
                    Text(t).font(DSFont.mono(13, .medium)).foregroundColor(DSColor.text)
                }
                if !row.isFuture {
                    Image(systemName: "pencil").font(.system(size: 11)).foregroundColor(DSColor.textFaint)
                    DSIcon.chevronRight.image.font(.system(size: 11, weight: .semibold)).foregroundColor(DSColor.textFaint)
                }
            }
            if hasTrack {
                Text("\(row.segmentTrack) путь")
                    .font(DSFont.mono(12, .semibold)).foregroundColor(DSColor.accent)
                    .padding(.horizontal, 8).padding(.vertical, 3)
                    .background(DSColor.accentSoft).clipShape(Capsule())
            }
            if hasNotes {
                Text(row.segmentNotes).font(DSFont.sans(14)).foregroundColor(DSColor.text)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(row.isFuture ? Color.clear : DSColor.bg)
        .clipShape(shape)
        .overlay(
            shape.strokeBorder(DSColor.borderStrong, style: StrokeStyle(lineWidth: 1, dash: row.isFuture ? [5, 4] : []))
                .opacity(row.isFuture ? 1 : 0)
        )
    }
}

private struct TrainTimelineCenters: PreferenceKey {
    static let defaultValue: [Anchor<CGPoint>] = []
    static func reduce(value: inout [Anchor<CGPoint>], nextValue: () -> [Anchor<CGPoint>]) {
        value.append(contentsOf: nextValue())
    }
}

// MARK: - Сводка (пилюли)

struct TrainSummaryPills: View {
    let state: TrainScreenState

    var body: some View {
        if let total = state.summaryTotalTime {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 4) { summary(total) }
                VStack(alignment: .leading, spacing: 4) { summary(total) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder private func summary(_ total: String) -> some View {
        pill("В пути", total, mono: false)
        if let v = state.summarySectionSpeed { pill("Уч", "\(v) км/ч", mono: true) }
        if let v = state.summaryTechSpeed { pill("Техн", "\(v) км/ч", mono: true) }
    }

    private func pill(_ label: String, _ value: String, mono: Bool) -> some View {
        HStack(spacing: 4) {
            Text(label).foregroundColor(DSColor.textMuted)
            Text(value).foregroundColor(DSColor.text)
        }
        .font(mono ? DSFont.mono(12, .semibold) : DSFont.sans(12, .semibold))
        .padding(.horizontal, 10).padding(.vertical, 5)
        .background(DSColor.bgSubtle)
        .clipShape(Capsule())
    }
}

// MARK: - Секундомер и GO

struct TrainStopwatchChip: View {
    @ObservedObject var vm: TrainScreenViewModelWrapper

    var body: some View {
        TimelineView(.periodic(from: Date(), by: 1)) { context in
            let sw = vm.stopwatch(now: context.date)
            if sw.kind != 0 {
                let level = Int(sw.level)
                VStack(spacing: 2) {
                    Text(sw.kind == 1 ? "Стоянка" : "В пути")
                        .font(.caption2.weight(.medium))
                    Text(sw.text).font(.caption.monospacedDigit().weight(.semibold))
                }
                .foregroundStyle(level == 2 ? Color.white : (level == 1 ? DSColor.ink : DSColor.text))
                .padding(.horizontal, 6)
                .padding(.vertical, 4)
                .background(level == 2 ? DSColor.danger : (level == 1 ? DSColor.warning : Color.clear),
                            in: RoundedRectangle(cornerRadius: 8))
                .fixedSize(horizontal: true, vertical: false)
                .accessibilityElement(children: .combine)
            }
        }
    }
}

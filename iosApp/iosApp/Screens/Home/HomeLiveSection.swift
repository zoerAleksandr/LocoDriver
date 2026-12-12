import SwiftUI
import UIKit
import ComposeApp

/// Живые блоки Главной (§4.3): «Текущий маршрут» (плитки), «Следующий маршрут»,
/// «Отдых в пункте оборота», «Домашний отдых». Все счётчики и подписи считает Kotlin
/// (`HomeIosLive`), тикер — в ViewModel (граница минуты / секунда для отдыха).
struct HomeLiveSection: View {
    let live: HomeIosLive
    @Binding var isReorderMode: Bool
    let onOpenRoute: (String) -> Void
    let onTile: (HomeIosUnitTile) -> Void
    let onShowUnits: (HomeIosUnitTile) -> Void
    let onAddUnit: (String) -> Void

    var body: some View {
        switch live.kind {
        case "current":
            VStack(alignment: .leading, spacing: 0) {
                HomeCurrentRouteHeader(isReorderMode: isReorderMode) { onOpenRoute(live.basicId) }
                if !isReorderMode {
                    TrainMapAutoRecordStatus()
                        .padding(.horizontal, 4)
                }
                HomeCurrentTiles(
                    live: live,
                    isReorderMode: $isReorderMode,
                    onOpenRoute: { onOpenRoute(live.basicId) },
                    onTile: onTile,
                    onShowUnits: onShowUnits,
                    onAddUnit: onAddUnit
                )
            }
        case "next":
            VStack(alignment: .leading, spacing: 0) {
                sectionHeader("Следующий маршрут")
                    .allowsHitTesting(!isReorderMode)
                HomeUpcomingCard(live: live) { onOpenRoute(live.basicId) }
            }
        case "restTurnover", "restHome":
            if let rest = live.rest {
                VStack(alignment: .leading, spacing: 0) {
                    DSSectionHeader(live.kind == "restTurnover" ? "Отдых в пункте оборота" : "Домашний отдых")
                        .padding(.top, DSSpacing.sm)
                    HomeRestCard(rest: rest)
                }
            }
        default:
            EmptyView()
        }
    }

    /// Заголовок секции; тап → форма маршрута.
    private func sectionHeader(_ title: String) -> some View {
        Button { if !isReorderMode { onOpenRoute(live.basicId) } } label: {
            DSSectionHeader(title: title) {
                DSIcon.chevronRight.image
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(DSColor.textFaint)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.top, DSSpacing.sm)
    }
}

/// The route title and recording button are separate touch targets.
struct HomeCurrentRouteHeader: View {
    let isReorderMode: Bool
    let openRoute: () -> Void
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
            : AnyLayout(HStackLayout(alignment: .center, spacing: 8))
        layout {
            Button(action: openRoute) {
                Text("Текущий маршрут")
                    .dsTextStyle(.sectionH2)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(isReorderMode)
            .accessibilityAddTraits(.isHeader)
            if !isReorderMode {
                TrainMapAutoRecordControl(trainID: nil, showsDetails: false)
            }
        }
        .padding(.top, 22 + DSSpacing.sm)
        .padding(.horizontal, 4)
        .padding(.bottom, 12)
    }
}

// MARK: - Плитки текущего маршрута

private enum HomeTileMetrics {
    static let size: CGFloat = 150
    static let spacing: CGFloat = 12
    /// Сдвиг, после которого плитка меняется местами с соседней (§4.3: ≥ 81dp).
    static let swapThreshold: CGFloat = 81
}

/// Ряд плиток «На работе / Локомотив / Поезд / Пассажиром» с перестановкой долгим нажатием.
struct HomeCurrentTiles: View {
    let live: HomeIosLive
    @Binding var isReorderMode: Bool
    let onOpenRoute: () -> Void
    let onTile: (HomeIosUnitTile) -> Void
    let onShowUnits: (HomeIosUnitTile) -> Void
    let onAddUnit: (String) -> Void

    /// Порядок хранится локально (не синхронизируется), восстанавливается после перезапуска.
    @AppStorage("home.currentRouteBlockOrder") private var storedOrder: String = ""
    @State private var dragged: String? = nil
    @State private var dragOffset: CGFloat = 0
    @State private var dragShift: CGFloat = 0
    @State private var wiggle = false

    private static let allKeys: Set<String> = ["work", "loco", "train", "passenger"]

    private var order: [String] {
        let saved = storedOrder.split(separator: ",").map(String.init)
        if saved.count == 4, Set(saved) == Self.allKeys { return saved }
        let fallback = live.defaultOrder
        return fallback.count == 4 ? fallback : ["work", "loco", "train", "passenger"]
    }

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: HomeTileMetrics.spacing) {
                ForEach(order, id: \.self) { key in
                    tile(for: key)
                        .rotationEffect(.degrees(isReorderMode ? (wiggle ? 1.2 : -1.2) : 0))
                        .scaleEffect(dragged == key ? 1.04 : 1)
                        .offset(x: dragged == key ? dragOffset - dragShift : 0)
                        .zIndex(dragged == key ? 1 : 0)
                        // A quick swipe must reach the native scroll view, including over a tile.
                        .simultaneousGesture(
                            LongPressGesture(minimumDuration: 0.45, maximumDistance: 10)
                                .onEnded { _ in
                                    guard !isReorderMode else { return }
                                    isReorderMode = true
                                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                },
                            including: isReorderMode ? .subviews : .all
                        )
                        .highPriorityGesture(
                            reorderDrag(for: key),
                            including: isReorderMode ? .all : .subviews
                        )
                }
            }
            .padding(.horizontal, DSMetrics.screenPadX)
            .padding(.top, 9)
            .padding(.bottom, 8)
        }
        .scrollDisabled(isReorderMode)
        .padding(.horizontal, -DSMetrics.screenPadX)
        .onChange(of: isReorderMode) { active in
            if active {
                withAnimation(.easeInOut(duration: 0.11).repeatForever(autoreverses: true)) { wiggle = true }
            } else {
                withAnimation(.easeOut(duration: 0.1)) { wiggle = false }
                dragged = nil
            }
        }
    }

    @ViewBuilder
    private func tile(for key: String) -> some View {
        switch key {
        case "work":
            HomeWorkTile(live: live, isEnabled: !isReorderMode, onTap: onOpenRoute)
        case "loco":
            unitTile(live.loco, type: "loco")
        case "train":
            unitTile(live.train, type: "train")
        default:
            unitTile(live.passenger, type: "passenger")
        }
    }

    @ViewBuilder
    private func unitTile(_ tile: HomeIosUnitTile?, type: String) -> some View {
        if let tile = tile {
            HomeUnitTileView(
                tile: tile,
                isEnabled: !isReorderMode,
                onTap: { onTile(tile) },
                onShowUnits: { onShowUnits(tile) },
                onAdd: { onAddUnit(type) }
            )
        }
    }

    // MARK: Перестановка

    private func reorderDrag(for key: String) -> some Gesture {
        DragGesture(minimumDistance: 4, coordinateSpace: .global)
            .onChanged { value in
                guard isReorderMode else { return }
                updateDrag(key, value.translation.width)
            }
            .onEnded { _ in endDrag() }
    }

    private func updateDrag(_ key: String, _ translation: CGFloat) {
        if dragged != key {
            dragged = key
            dragShift = 0
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        }
        dragOffset = translation
        var current = order
        guard let index = current.firstIndex(of: key) else { return }
        let step = HomeTileMetrics.size + HomeTileMetrics.spacing
        let visual = translation - dragShift
        if visual >= HomeTileMetrics.swapThreshold, index < current.count - 1 {
            current.swapAt(index, index + 1)
            dragShift += step
            storedOrder = current.joined(separator: ",")
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        } else if visual <= -HomeTileMetrics.swapThreshold, index > 0 {
            current.swapAt(index, index - 1)
            dragShift -= step
            storedOrder = current.joined(separator: ",")
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
    }

    private func endDrag() {
        withAnimation(.spring(response: 0.25, dampingFraction: 0.8)) {
            dragged = nil
            dragOffset = 0
            dragShift = 0
        }
    }
}

/// Плитка «НА РАБОТЕ»: секундомер ЧЧ:ММ и полоса `часы/12` (красная после 12 ч).
struct HomeWorkTile: View {
    let live: HomeIosLive
    let isEnabled: Bool
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("На работе").dsTextStyle(.group)
            Spacer(minLength: 0)
            Text(live.workText)
                .font(DSFont.mono(28, .heavy))
                .tracking(-1)
                .foregroundColor(DSColor.text)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            HomeProgressBar(
                progress: Double(live.workProgress),
                height: 3,
                fill: live.isOver12 ? DSColor.danger : DSColor.accent,
                track: DSColor.accentSoft
            )
            .padding(.top, DSSpacing.sm)
        }
        .padding(18)
        .frame(width: HomeTileMetrics.size, height: HomeTileMetrics.size, alignment: .leading)
        .background(DSColor.surface)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .dsShadow(.sm)
        .contentShape(Rectangle())
        .onTapGesture { if isEnabled { onTap() } }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

/// Векторные значки плиток перенесены из Android; оттенок задаёт iOS-тема.
enum HomeRouteIcon: String {
    case loco, train, passenger

    init(unit: String) { self = Self(rawValue: unit) ?? .passenger }

    var image: Image {
        switch self {
        case .loco: return Image("HomeRouteLocomotive")
        case .train: return Image("HomeRouteTrain")
        case .passenger: return Image("HomeRoutePassenger")
        }
    }

    func glyph(size: CGFloat) -> some View {
        image.renderingMode(.template)
            .resizable()
            .scaledToFit()
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

/// Плитка единицы (макет `FilledTile` / `AddTile`): иконка, подпись, имя, станции,
/// бейдж-счётчик и «стопка» при нескольких единицах, круглая «+».
struct HomeUnitTileView: View {
    let tile: HomeIosUnitTile
    let isEnabled: Bool
    let onTap: () -> Void
    let onShowUnits: () -> Void
    let onAdd: () -> Void

    private var count: Int { Int(tile.count) }
    private var isEmpty: Bool { count == 0 }

    private var label: String {
        switch tile.type {
        case "loco": return "Локомотив"
        case "train": return "Поезд"
        default: return "Пассажиром"
        }
    }

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            if count > 1 {
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(DSColor.surface)
                    .dsShadow(.sm)
                    .frame(width: HomeTileMetrics.size, height: HomeTileMetrics.size)
                    .offset(x: 7, y: -7)
            }
            card
            if count > 1 {
                VStack {
                    HStack {
                        Spacer()
                        Button(action: onShowUnits) {
                            Text("\(count)")
                                .font(DSFont.mono(11, .bold))
                                .foregroundColor(DSColor.accentInk)
                                .padding(.horizontal, 6)
                                .frame(minWidth: 22, minHeight: 22)
                                .background(DSColor.accent)
                                .clipShape(Capsule())
                                .frame(width: 44, height: 44)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(DSPressableStyle())
                        .disabled(!isEnabled)
                        .accessibilityLabel("Показать список: \(label), \(count)")
                        .accessibilityIdentifier("home.units.list.\(tile.type)")
                    }
                    Spacer(minLength: 0)
                }
                .padding(.trailing, DSSpacing.sm)
                .padding(.top, DSSpacing.sm)
            }
            Button(action: { if isEnabled { onAdd() } }) {
                DSIcon.plus.image
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(DSColor.accent)
                    .frame(width: 32, height: 32)
                    .background(DSColor.accentSoft)
                    .clipShape(Circle())
            }
            .buttonStyle(DSPressableStyle())
            .padding(14)
            .accessibilityLabel(Text(isEmpty ? "Добавить: \(label)" : "Добавить ещё: \(label)"))
        }
        .frame(width: HomeTileMetrics.size, height: HomeTileMetrics.size)
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top) {
                HomeRouteIcon(unit: tile.type).glyph(size: 30)
                    .foregroundColor(isEmpty ? DSColor.textFaint : DSColor.accent)
                    .frame(height: 30)
                Spacer(minLength: 0)
            }
            .padding(.bottom, 6)
            Text(label).dsTextStyle(.group).padding(.bottom, 3)
            if let title = tile.title {
                Text(title)
                    .font(DSFont.mono(17, .bold))
                    .foregroundColor(DSColor.text)
                    .lineLimit(1)
                    .minimumScaleFactor(11.0 / 17.0)
            }
            if let subtitle = tile.subtitle {
                Text(subtitle)
                    .font(DSFont.sans(13))
                    .foregroundColor(DSColor.textMuted)
                    .lineLimit(2)
                    .padding(.top, 3)
                    .padding(.trailing, 36)
            }
            Spacer(minLength: 0)
        }
        .padding(18)
        .frame(width: HomeTileMetrics.size, height: HomeTileMetrics.size, alignment: .topLeading)
        .background(isEmpty ? Color.clear : DSColor.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .strokeBorder(
                    isEmpty ? DSColor.borderStrong : (count > 1 ? DSColor.border : Color.clear),
                    style: StrokeStyle(lineWidth: isEmpty ? 1.5 : 1, dash: isEmpty ? [6, 4] : [])
                )
        )
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .modifier(HomeTileShadow(isVisible: !isEmpty))
        .contentShape(Rectangle())
        .onTapGesture { if isEnabled { onTap() } }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("home.units.tile.\(tile.type)")
    }
}

private struct HomeTileShadow: ViewModifier {
    let isVisible: Bool

    @ViewBuilder
    func body(content: Content) -> some View {
        if isVisible { content.dsShadow(.sm) } else { content }
    }
}

// MARK: - Следующий маршрут

/// Карточка «ДО ЯВКИ ОСТАЛОСЬ» (макет `UpcomingRoute`): обратный отсчёт и строка «Явка».
struct HomeUpcomingCard: View {
    let live: HomeIosLive
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 0) {
                Text("До явки осталось").dsTextStyle(.group).padding(.bottom, 4)
                Text(live.countdownText)
                    .font(DSFont.mono(28, .heavy))
                    .tracking(-1)
                    .foregroundColor(DSColor.text)
                DSDivider(inset: 0).padding(.top, 20)
                HStack(spacing: 14) {
                    DSIconAvatar(icon: .calendar, size: .lg, tone: .neutral, shape: .square)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Явка").font(DSFont.sans(12)).foregroundColor(DSColor.textMuted)
                        Text(live.appearanceText)
                            .font(DSFont.mono(16, .bold))
                            .foregroundColor(DSColor.text)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.top, 18)
            }
            .padding(22)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(DSColor.surface)
            .clipShape(RoundedRectangle(cornerRadius: DSRadius.xl, style: .continuous))
            .dsShadow(.md)
        }
        .buttonStyle(DSPressableStyle())
    }
}

// MARK: - Отдых

/// Карточка отдыха (макет `RestAtTurnaround`): «ОТДЫХАЕТЕ», счётчик, шкала, строки окончаний.
struct HomeRestCard: View {
    let rest: HomeIosRest

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Отдыхаете").dsTextStyle(.group)
            Text(rest.elapsedText)
                .font(DSFont.mono(28, .heavy))
                .tracking(-1)
                .foregroundColor(DSColor.text)
                .padding(.top, 7)
            Text(rest.startedText)
                .dsTextStyle(.captionMuted)
                .padding(.top, 8)
            scale.padding(.top, 20)
            labels.padding(.top, 7)
            DSDivider(inset: 0).padding(.top, 14)
            ForEach(Array(rest.rows.enumerated()), id: \.offset) { index, row in
                HStack(alignment: .center, spacing: 14) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(row.title)
                            .font(DSFont.sans(15, .bold))
                            .foregroundColor(DSColor.text)
                        Text(row.untilText)
                            .font(DSFont.mono(12))
                            .foregroundColor(DSColor.textMuted)
                    }
                    Spacer(minLength: DSSpacing.sm)
                    HStack(spacing: 4) {
                        Text("осталось").font(DSFont.sans(13)).foregroundColor(DSColor.textMuted)
                        Text(row.leftText).font(DSFont.mono(13, .bold)).foregroundColor(DSColor.text)
                    }
                    .fixedSize()
                }
                .padding(.vertical, 15)
                .padding(.horizontal, 2)
                if index < rest.rows.count - 1 { DSDivider(inset: 0) }
            }
        }
        .padding(22)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(DSColor.surface)
        .clipShape(RoundedRectangle(cornerRadius: DSRadius.xl, style: .continuous))
        .dsShadow(.md)
    }

    private var scale: some View {
        GeometryReader { geo in
            let width = geo.size.width
            ZStack(alignment: .leading) {
                Capsule().fill(DSColor.accentSoft).frame(height: 3)
                Capsule()
                    .fill(DSColor.accent)
                    .frame(width: width * CGFloat(rest.progress), height: 3)
                if rest.markerFraction >= 0 {
                    Circle()
                        .fill(rest.markerIsSuccess ? DSColor.success : DSColor.warning)
                        .frame(width: 9, height: 9)
                        .offset(x: width * CGFloat(rest.markerFraction) - 4.5)
                }
                Circle()
                    .fill(DSColor.warning)
                    .frame(width: 9, height: 9)
                    .offset(x: width - 4.5)
            }
            .frame(height: 9)
        }
        .frame(height: 9)
    }

    private var labels: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Text(rest.startLabel)
                    .font(DSFont.mono(11))
                    .foregroundColor(DSColor.textFaint)
                if rest.markerFraction >= 0, !rest.markerLabel.isEmpty {
                    Text(rest.markerLabel)
                        .font(DSFont.mono(11, .bold))
                        .foregroundColor(DSColor.textFaint)
                        .fixedSize()
                        .position(x: geo.size.width * CGFloat(rest.markerFraction), y: 7)
                }
                Text(rest.endLabel)
                    .font(DSFont.mono(11))
                    .foregroundColor(DSColor.textFaint)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
        .frame(height: 14)
    }
}

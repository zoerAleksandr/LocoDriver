import SwiftUI
import ComposeApp

let homeMonthNames = [
    "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
    "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь",
]

// MARK: - Шторка месяца (§4.4 п.2)

/// Два системных колеса. При смене года доступны только существующие месяцы.
struct HomeMonthSheet: View {
    private let monthsByYear: [Int: [Int]]
    let onApply: (_ year: Int, _ month: Int) -> Void
    let onClose: () -> Void

    @State private var month: Int
    @State private var year: Int

    init(
        options: [HomeIosMonthOption],
        selectedMonth: Int,
        selectedYear: Int,
        onApply: @escaping (_ year: Int, _ month: Int) -> Void,
        onClose: @escaping () -> Void
    ) {
        let available = Dictionary(grouping: options, by: { Int($0.year) })
            .mapValues { Set($0.map { Int($0.month) }.filter { homeMonthNames.indices.contains($0) }).sorted() }
            .filter { !$0.value.isEmpty }
        let initialYear = available[selectedYear] != nil ? selectedYear : (available.keys.max() ?? selectedYear)
        let initialMonths = available[initialYear] ?? []
        monthsByYear = available
        self.onApply = onApply
        self.onClose = onClose
        _month = State(initialValue: initialMonths.contains(selectedMonth) ? selectedMonth : (initialMonths.first ?? 0))
        _year = State(initialValue: initialYear)
    }

    private var months: [Int] { monthsByYear[year] ?? [] }
    private var yearSelection: Binding<Int> {
        Binding(get: { year }, set: { newYear in
            guard let allowed = monthsByYear[newYear], let first = allowed.first else { return }
            // Сохраняем выбранный месяц, если он ещё доступен в новом году.
            if !allowed.contains(month) { month = first }
            year = newYear
        })
    }

    var body: some View {
        DSBottomSheet(
            header: .titleClose(title: "Выберите месяц и год", subtitle: nil),
            onClose: onClose,
            scrollsContent: false,
            footer: AnyView(DSCTAButton(title: "Применить", isEnabled: months.contains(month)) {
                guard months.contains(month) else { return }
                onApply(year, month)
            }.accessibilityIdentifier("home.month.apply"))
        ) {
            if monthsByYear.isEmpty {
                Text("Нет доступных месяцев")
                    .foregroundColor(DSColor.textMuted)
                    .frame(maxWidth: .infinity, minHeight: 124)
            } else {
                GeometryReader { proxy in
                    let gap: CGFloat = DSSpacing.sm
                    let monthWidth = (proxy.size.width - gap) * 0.58
                    HStack(spacing: gap) {
                        wheelColumn("Месяц") {
                            Picker("Месяц", selection: $month) {
                                ForEach(months, id: \.self) { Text(homeMonthNames[$0]).tag($0) }
                            }
                            .accessibilityIdentifier("home.month.picker")
                        }
                        .frame(width: monthWidth)
                        .clipped()
                        wheelColumn("Год") {
                            Picker("Год", selection: yearSelection) {
                                ForEach(monthsByYear.keys.sorted(), id: \.self) { Text(String($0)).tag($0) }
                            }
                            .accessibilityIdentifier("home.year.picker")
                        }
                        .frame(width: proxy.size.width - gap - monthWidth)
                        .clipped()
                    }
                }
                .frame(height: 154)
            }
        }
    }

    private func wheelColumn<Wheel: View>(_ title: String, @ViewBuilder wheel: () -> Wheel) -> some View {
        VStack(spacing: 0) {
            Text(title)
                .font(.footnote.weight(.semibold))
                .foregroundColor(DSColor.textMuted)
                .accessibilityHidden(true)
            wheel()
                .labelsHidden()
                .pickerStyle(.wheel)
                .frame(height: 132)
        }
    }
}

// MARK: - «Перейти на сайт?» (§4.4 п.1)

struct HomeSiteSheet: View {
    let onGo: () -> Void
    let onClose: () -> Void

    var body: some View {
        DSBottomSheet(header: .titleClose(title: "Перейти на сайт?", subtitle: nil), onClose: onClose) {
            Text("Будет выполнен переход на официальный сайт приложения locodriver.ru")
                .font(DSFont.sans(15))
                .foregroundColor(DSColor.textMuted)
                .fixedSize(horizontal: false, vertical: true)
            DSCTAButton(title: "Перейти", action: onGo)
                .padding(.top, DSSpacing.xl)
        }
    }
}

// MARK: - Удаление маршрута (§4.5)

struct HomeDeleteRouteSheet: View {
    let subtitle: String
    let onConfirm: () -> Void
    let onClose: () -> Void

    var body: some View {
        DSBottomSheet(
            header: .titleClose(title: "Удалить маршрут?", subtitle: subtitle.isEmpty ? nil : subtitle),
            onClose: onClose
        ) {
            DSDangerButton(title: "Да, удалить", action: onConfirm)
                .padding(.top, DSSpacing.lg)
        }
    }
}

// MARK: - Список единиц текущего маршрута (§4.3)

/// Компактный список единиц с закреплёнными действиями под ним.
struct HomeUnitsSheet: View {
    let tile: HomeIosUnitTile
    @Binding var opensLast: Bool
    let onSelect: (String) -> Void
    let onAdd: () -> Void
    let onClose: () -> Void

    private var title: String {
        switch tile.type {
        case "loco": return "Локомотивы · \(tile.count)"
        case "train": return "Поезда · \(tile.count)"
        default: return "Пассажиром · \(tile.count)"
        }
    }

    private var addTitle: String {
        switch tile.type {
        case "loco": return "Добавить локомотив"
        case "train": return "Добавить поезд"
        default: return "Добавить пассажиром"
        }
    }

    static func detents(for tile: HomeIosUnitTile) -> Set<PresentationDetent> {
        // Один и тот же каркас: высота растёт по числу строк, длинный список прокручивается.
        [.height(216 + CGFloat(min(tile.items.count, 4)) * 61), .large]
    }

    var body: some View {
        DSBottomSheet(
            header: .titleClose(title: title, subtitle: nil),
            onClose: onClose,
            footer: AnyView(actions)
        ) {
            DSCard {
                ForEach(Array(tile.items.enumerated()), id: \.element.id) { index, item in
                    Button { onSelect(item.id) } label: {
                        HStack(spacing: 14) {
                            HomeRouteIcon(unit: tile.type).glyph(size: 24)
                                .foregroundColor(DSColor.accent)
                                .frame(width: 44, height: 44)
                                .background(DSColor.bgSubtle)
                                .clipShape(RoundedRectangle(cornerRadius: DSRadius.md, style: .continuous))
                            Text(item.name)
                                .font(DSFont.mono(16, .bold))
                                .foregroundColor(DSColor.text)
                                .lineLimit(2)
                            Spacer(minLength: DSSpacing.sm)
                            DSIcon.chevronRight.image
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(DSColor.textFaint)
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, DSSpacing.sm)
                        .frame(minHeight: 60)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(DSRowPressStyle())
                    if index < tile.items.count - 1 { DSDivider(inset: 74) }
                }
            }
        }
    }

    private var actions: some View {
        VStack(spacing: DSSpacing.md) {
            HStack(spacing: DSSpacing.sm) {
                Button { opensLast.toggle() } label: {
                    Text("Всегда открывать последний")
                        .font(.subheadline.weight(.medium))
                        .foregroundColor(DSColor.text)
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHidden(true)

                Toggle("Всегда открывать последний", isOn: $opensLast)
                    .labelsHidden()
                    .fixedSize()
                    .tint(DSColor.accent)
                    .accessibilityIdentifier("home.units.openLast")
            }
            .padding(.horizontal, DSSpacing.md)
            .frame(minHeight: 48)
            .background(DSColor.surface, in: RoundedRectangle(cornerRadius: DSRadius.md))

            DSCTAButton(title: addTitle, icon: .plus, action: onAdd)
                .accessibilityIdentifier("home.units.add")
        }
    }
}

enum HomeRouteUnitKind: String, CaseIterable, Identifiable {
    case loco, train, passenger

    var id: String { rawValue }
    var name: String {
        switch self {
        case .loco: return "Локомотив"
        case .train: return "Поезд"
        case .passenger: return "Пассажиром"
        }
    }
}

struct HomeRouteOpeningPreferences: DynamicProperty {
    @AppStorage("home.alwaysOpenLast.loco") private var loco = false
    @AppStorage("home.alwaysOpenLast.train") private var train = false
    @AppStorage("home.alwaysOpenLast.passenger") private var passenger = false

    func binding(for kind: HomeRouteUnitKind) -> Binding<Bool> {
        switch kind {
        case .loco: return $loco
        case .train: return $train
        case .passenger: return $passenger
        }
    }
}

// MARK: - Выгрузка данных (§4.6, `SyncProgressDialog` в режиме процентов)

struct HomeSyncProgressSheet: View {
    let dialog: HomeIosSyncDialog
    let onSendReport: () -> Void
    let onClose: () -> Void

    var body: some View {
        DSBottomSheet(header: .none, showsGrabber: true, onClose: onClose) {
            if dialog.isNetworkError {
                stateView(
                    systemImage: "wifi.slash",
                    title: "Нет интернета",
                    message: nil
                )
            } else if dialog.isSessionExpired {
                stateView(
                    systemImage: "person.crop.circle.badge.exclamationmark",
                    title: "Сессия истекла",
                    message: "Войдите в аккаунт заново в разделе «Профиль». Данные на устройстве сохранены и будут синхронизированы после входа."
                )
            } else {
                progressView
            }
        }
    }

    private var progressView: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Выгрузка данных")
                .font(DSFont.sans(20, .bold))
                .foregroundColor(DSColor.text)
                .frame(maxWidth: .infinity)
                .padding(.top, DSSpacing.md)
            Text(dialog.stepTitle)
                .font(DSFont.sans(15))
                .foregroundColor(DSColor.textMuted)
                .padding(.top, DSSpacing.lg)
            HomeProgressBar(progress: Double(dialog.progress), height: 4, fill: DSColor.accent, track: DSColor.bgSubtle)
                .padding(.top, 10)
            Text(dialog.percentText)
                .font(DSFont.mono(14, .semibold))
                .foregroundColor(DSColor.text)
                .padding(.top, DSSpacing.sm)
            if let error = dialog.errorText {
                Text(error)
                    .font(DSFont.sans(14))
                    .foregroundColor(DSColor.danger)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, DSSpacing.sm)
            }
            if dialog.isComplete {
                if dialog.canSendReport {
                    DSTonalButton(title: "Отправить отчет об ошибке", tone: .accent, action: onSendReport)
                        .padding(.top, DSSpacing.xl)
                }
                DSCTAButton(title: "Понятно", action: onClose)
                    .padding(.top, dialog.canSendReport ? DSSpacing.md : DSSpacing.xl)
            }
        }
    }

    private func stateView(systemImage: String, title: String, message: String?) -> some View {
        VStack(spacing: DSSpacing.md) {
            Image(systemName: systemImage)
                .font(.system(size: 40, weight: .regular))
                .foregroundColor(DSColor.textMuted)
                .padding(.top, DSSpacing.lg)
            Text(title)
                .font(DSFont.sans(19, .bold))
                .foregroundColor(DSColor.text)
            if let message = message {
                Text(message)
                    .font(DSFont.sans(14))
                    .foregroundColor(DSColor.textMuted)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            DSCTAButton(title: "Понятно", action: onClose)
                .padding(.top, DSSpacing.md)
        }
        .frame(maxWidth: .infinity)
    }
}

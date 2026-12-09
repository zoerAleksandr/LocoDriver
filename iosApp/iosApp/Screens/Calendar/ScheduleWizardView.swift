import SwiftUI
import ComposeApp

// Мастер «Заполнить месяц» (SCREEN_SPECS §15). Макет: schedule-wizard.jsx
// (ScheduleWizardScreen platform=ios), schedule-wizard-step1/step2.jsx.
// Логика — ScheduleWizardIosViewModel (Kotlin).

struct ScheduleWizardView: View {
    @StateObject private var vm = ScheduleWizardViewModelWrapper()
    @ObservedObject private var router = AppRouter.shared

    @State private var snackQueue: [DSSnackbarItem] = []
    @State private var deletePatternRequest: DSDeleteRequest? = nil
    @State private var timePickerTarget: TimeTarget? = nil

    enum TimeTarget: String, Identifiable {
        case dayStart, dayEnd, nightStart, nightEnd
        var id: String { rawValue }
    }

    private struct CycleDayPicker: Identifiable {
        let index: Int
        let canRemove: Bool
        var id: Int { index }
    }

    var body: some View {
        let ui = vm.ui
        ScrollView {
            VStack(alignment: .leading, spacing: DSSpacing.md) {
                stepIndicator(ui)
                if (ui?.step ?? 1) == 1 {
                    step1(ui)
                } else {
                    step2(ui)
                }
            }
            .padding(.horizontal, DSMetrics.screenPadX)
            .padding(.bottom, 120)
        }
        .background(DSColor.bg.ignoresSafeArea())
        .safeAreaInset(edge: .bottom) { bottomBar(ui) }
        .navigationBarBackButtonHidden(true)
        .safeAreaInset(edge: .top, spacing: 0) {
            DSNavBar(title: "Заполнить месяц", style: .text(backLabel: backLabel(ui)), onBack: {
                if ui?.step == 2 { vm.goToStep(1) } else { router.back() }
            })
        }
        .onAppear { vm.prepareScreen() }
        .onChange(of: ui?.applyMessage) { text in
            guard let text = text, !text.isEmpty else { return }
            snackQueue.append(DSSnackbarItem(text: text))
            vm.consumeApplyMessage()
        }
        .dsSnackbarQueue(snackQueue, bottomPadding: 16) {
            if !snackQueue.isEmpty { snackQueue.removeFirst() }
        }
        .dsDeleteAlert($deletePatternRequest)
        .alert("Продолжить график прошлого месяца?", isPresented: Binding(
            get: { vm.ui?.showContinuePreviousSheet == true },
            set: { if !$0 { vm.declineContinuePrevious() } }
        )) {
            Button("Продолжить") { vm.continuePreviousSchedule() }
            Button("Выбрать заново") { vm.declineContinuePrevious() }
        } message: {
            Text("Цикл продолжится с той же фазы, с 1 числа.")
        }
        .alert("Не хватает бесплатных маршрутов", isPresented: Binding(
            get: { vm.ui?.showLimitDialog == true },
            set: { if !$0 { vm.dismissSubscriptionLimit() } }
        )) {
            Button("Оформить подписку") {
                vm.dismissSubscriptionLimit()
                router.showPurchases(isAuthorized: true)
            }
            Button("Отмена", role: .cancel) { vm.dismissSubscriptionLimit() }
        } message: {
            Text(ui?.limitMessage ?? "")
        }
        .dsSheet(item: cycleDayPicker, detents: [.height(350), .large]) { day in
            cycleDaySheet(day)
        }
        .dsSheet(item: $timePickerTarget, detents: [.height(320)]) { target in
            PlanCustomTimeSheet { hour, minute in
                switch target {
                case .dayStart: vm.setDayStart(hour: hour, minute: minute)
                case .dayEnd: vm.setDayEnd(hour: hour, minute: minute)
                case .nightStart: vm.setNightStart(hour: hour, minute: minute)
                case .nightEnd: vm.setNightEnd(hour: hour, minute: minute)
                }
            }
        }
        .overlay {
            if ui?.isSaving == true {
                BlockingProgressView(message: "Создаём маршруты\nЭто может занять несколько секунд")
            }
        }
    }

    private func backLabel(_ ui: WizardIosUi?) -> String {
        let month = ui?.monthName ?? ""
        return month.isEmpty ? "Назад" : month
    }

    private func stepIndicator(_ ui: WizardIosUi?) -> some View {
        let step = Int(ui?.step ?? 1)
        return VStack(alignment: .leading, spacing: DSSpacing.md) {
            Text("ШАГ \(step) ИЗ 2")
                .font(DSFont.mono(10, .semibold))
                .tracking(1.2)
                .foregroundColor(DSColor.textMuted)
            HStack(alignment: .top, spacing: DSSpacing.md) {
                stepBadge(index: 1, title: "График", currentStep: step)
                stepBadge(index: 2, title: "Старт и предпросмотр", currentStep: step)
            }
        }
        .padding(DSSpacing.md)
        .background(DSColor.surface, in: RoundedRectangle(cornerRadius: DSRadius.md, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: DSRadius.md, style: .continuous)
                .strokeBorder(DSColor.border, lineWidth: 1)
        }
        .padding(.top, DSSpacing.md)
    }

    private func stepBadge(index: Int, title: String, currentStep: Int) -> some View {
        let done = index < currentStep
        let active = index == currentStep
        return VStack(alignment: .leading, spacing: DSSpacing.sm) {
            Capsule()
                .fill(active ? DSColor.accent : (done ? DSColor.accent.opacity(0.55) : DSColor.borderStrong))
                .frame(height: 3)
                .accessibilityHidden(true)
            HStack(spacing: DSSpacing.sm) {
                Group {
                    if done {
                        Image(systemName: "checkmark")
                            .font(.system(size: 11, weight: .bold))
                    } else {
                        Text("\(index)")
                            .font(DSFont.mono(12, .bold))
                    }
                }
                .foregroundColor(active ? DSColor.ctaInk : (done ? DSColor.accent : DSColor.textMuted))
                .frame(width: 26, height: 26)
                .background(active ? DSColor.cta : (done ? DSColor.accentSoft : DSColor.chipBg), in: Circle())
                .accessibilityHidden(true)
                Text(title)
                    .font(DSFont.sans(12, active ? .semibold : .medium))
                    .foregroundColor(active || done ? DSColor.text : DSColor.textMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, minHeight: 28, alignment: .leading)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Шаг \(index): \(title)")
        .accessibilityValue(active ? "Текущий" : (done ? "Завершён" : "Предстоит"))
    }

    // MARK: - Шаг 1

    @ViewBuilder
    private func step1(_ ui: WizardIosUi?) -> some View {
        if ui?.canContinuePrevious == true {
            VStack(alignment: .leading, spacing: 4) {
                DSTonalButton(title: "Продолжить график прошлого месяца", tone: .accent) {
                    vm.continuePreviousSchedule()
                }
                Text("Цикл продолжится с той же фазы, с 1 числа")
                    .font(DSFont.sans(12))
                    .foregroundColor(DSColor.textMuted)
            }
        }

        DSGroupHeader("ВАРИАНТЫ ГРАФИКА")
        patternGrid(ui)
        Text("Удерживайте график, чтобы удалить его.")
            .font(DSFont.sans(12))
            .foregroundColor(DSColor.textMuted)

        if ui?.isCustom == true {
            DSGroupHeader("ЦИКЛ СМЕН")
            customCycle(ui)
        }

        DSGroupHeader("ВРЕМЯ СМЕНЫ")
        shiftTimeCards(ui)
        Text("Смены разложатся по всем рабочим дням паттерна.")
            .font(DSFont.sans(12))
            .foregroundColor(DSColor.textMuted)
    }

    private func patternGrid(_ ui: WizardIosUi?) -> some View {
        let patterns = (ui?.patterns as? [WizardIosPattern]) ?? []
        return LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
            ForEach(patterns, id: \.id) { pattern in
                patternTile(
                    id: pattern.id,
                    title: pattern.title,
                    subtitle: pattern.subtitle,
                    isSelected: ui?.selectedId == pattern.id
                )
            }
            patternTile(
                id: "custom",
                title: "Свой",
                subtitle: "Настроить вручную",
                isSelected: ui?.isCustom == true
            )
        }
    }

    private func patternTile(id: String, title: String, subtitle: String, isSelected: Bool) -> some View {
        Button {
            vm.selectPattern(id)
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Text(title)
                    .font(DSFont.sans(17, .bold))
                    .foregroundColor(isSelected ? DSColor.accent : DSColor.text)
                Text(subtitle)
                    .font(DSFont.sans(11))
                    .foregroundColor(DSColor.textMuted)
                    .lineLimit(2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(isSelected ? DSColor.accentSoft : DSColor.surface)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(isSelected ? DSColor.accent : DSColor.border, lineWidth: 1)
            )
        }
        .buttonStyle(DSPressableStyle())
        .onLongPressGesture {
            guard id != "custom" else { return }
            deletePatternRequest = DSDeleteRequest(title: "Удалить график «\(title)»?") {
                vm.deletePattern(id)
            }
        }
    }

    private func customCycle(_ ui: WizardIosUi?) -> some View {
        let cycle = ui?.customCycle as? [String] ?? []
        return VStack(alignment: .leading, spacing: 10) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(cycle.enumerated()), id: \.offset) { index, kind in
                        let shift = CycleShift(kind)
                        Button {
                            vm.openTypePicker(index)
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: shift.icon).font(.system(size: 12, weight: .semibold))
                                Text(shift.title).font(DSFont.sans(12, .semibold))
                            }
                            .foregroundColor(shift.ink)
                            .padding(.horizontal, 10)
                            .frame(height: 36)
                            .background(shift.background, in: Capsule())
                            .overlay {
                                Capsule().strokeBorder(
                                    shift.border,
                                    lineWidth: ui?.pickerIndex == Int32(index) ? 2 : 1
                                )
                            }
                        }
                        .buttonStyle(DSPressableStyle())
                        .accessibilityLabel("День \(index + 1), \(shift.title)")
                        .accessibilityIdentifier("wizard.cycle.day.\(index + 1)")
                    }
                    Button {
                        vm.addCycleDay()
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(DSColor.accent)
                            .frame(width: 36, height: 36)
                            .background(DSColor.accentSoft)
                            .clipShape(Circle())
                    }
                    .buttonStyle(DSPressableStyle())
                    .accessibilityLabel("Добавить день в цикл")
                }
            }
            Text(ui?.cycleCaption ?? "")
                .font(DSFont.sans(12))
                .foregroundColor(DSColor.textMuted)
        }
    }

    private var cycleDayPicker: Binding<CycleDayPicker?> {
        Binding(
            get: {
                guard let ui = vm.ui else { return nil }
                let cycle = ui.customCycle as? [String] ?? []
                let index = Int(ui.pickerIndex)
                guard ui.step == 1, ui.isCustom, cycle.indices.contains(index) else { return nil }
                return CycleDayPicker(index: index, canRemove: cycle.count > 1)
            },
            set: { if $0 == nil { vm.closeTypePicker() } }
        )
    }

    private func cycleDaySheet(_ day: CycleDayPicker) -> some View {
        var actions = CycleShift.allCases.map { shift in
            DSActionSheetAction(title: shift.title) { vm.setCycleDayType(day.index, kind: shift.rawValue) }
        }
        if day.canRemove {
            actions.append(DSActionSheetAction(title: "Удалить день из цикла", role: .destructive) {
                vm.removeCycleDay(day.index)
            })
        }
        return DSActionSheet(
            title: "День \(day.index + 1)",
            message: "Выберите тип смены",
            actions: actions,
            onDismiss: { vm.closeTypePicker() }
        )
    }

    private func shiftTimeCards(_ ui: WizardIosUi?) -> some View {
        VStack(spacing: 10) {
            if ui?.hasDayShift == true {
                timeCard(
                    title: ui?.hasNightShift == true ? "Дневная" : "",
                    start: ui?.dayStartText ?? "08:00",
                    end: ui?.dayEndText ?? "20:00",
                    startTarget: .dayStart,
                    endTarget: .dayEnd
                )
            }
            if ui?.hasNightShift == true {
                timeCard(
                    title: "Ночная",
                    start: ui?.nightStartText ?? "20:00",
                    end: ui?.nightEndText ?? "08:00",
                    startTarget: .nightStart,
                    endTarget: .nightEnd
                )
            }
        }
    }

    private func timeCard(title: String, start: String, end: String, startTarget: TimeTarget, endTarget: TimeTarget) -> some View {
        DSCard {
            VStack(alignment: .leading, spacing: 8) {
                if !title.isEmpty {
                    Text(title)
                        .font(DSFont.sans(13, .semibold))
                        .foregroundColor(DSColor.textMuted)
                }
                HStack(spacing: 12) {
                    timeField(label: "Начало", value: start) { timePickerTarget = startTarget }
                    timeField(label: "Конец", value: end) { timePickerTarget = endTarget }
                }
            }
            .padding(12)
        }
    }

    private func timeField(label: String, value: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 2) {
                Text(label)
                    .font(DSFont.sans(11))
                    .foregroundColor(DSColor.textMuted)
                Text(value)
                    .dsTextStyle(.valueMono)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
            .background(DSColor.surfaceAlt)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(DSPressableStyle())
    }

    // MARK: - Шаг 2

    @ViewBuilder
    private func step2(_ ui: WizardIosUi?) -> some View {
        DSGroupHeader("ПЕРВЫЙ ДЕНЬ ЦИКЛА")
        let monthTitle = ui.flatMap { $0.year > 0 ? "\($0.monthName) \($0.year)" : nil }
        DSMonthStepper(
            title: monthTitle ?? "",
            isEnabled: monthTitle != nil,
            onShift: { vm.shiftMonth($0) }
        )
        Text("Число месяца, с которого начинается ваш цикл смен.")
            .font(DSFont.sans(12))
            .foregroundColor(DSColor.textMuted)

        firstDayGrid(ui)

        Button {
            vm.setExtendToNextMonth(!(ui?.extendToNextMonth ?? false))
        } label: {
            HStack(spacing: 10) {
                Image(systemName: (ui?.extendToNextMonth ?? false) ? "checkmark.square.fill" : "square")
                    .font(.system(size: 18))
                    .foregroundColor((ui?.extendToNextMonth ?? false) ? DSColor.accent : DSColor.textFaint)
                Text("Продлить на следующий месяц")
                    .font(DSFont.sans(14))
                    .foregroundColor(DSColor.text)
                Spacer()
            }
        }
        .buttonStyle(DSPressableStyle())

        DSGroupHeader("ПРЕДПРОСМОТР · \((ui?.monthName ?? "").uppercased())")
        previewGrid(ui)
        Text("\(ui?.previewShiftCount ?? 0) смен")
            .font(DSFont.sans(13, .semibold))
            .foregroundColor(DSColor.textMuted)
    }

    private static let weekdayLabels = ["ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС"]
    private static let gridSpacing: CGFloat = 6

    private func firstDayGrid(_ ui: WizardIosUi?) -> some View {
        let days = Int(ui?.daysInMonth ?? 0)
        return monthGrid(ui, count: days) { day in
            let isSelected = ui?.firstDay == Int32(day)
            Button {
                vm.setFirstDay(day)
            } label: {
                calendarSquare(
                    background: isSelected ? DSColor.accent : DSColor.surface,
                    border: isSelected ? DSColor.accent : DSColor.border
                ) {
                    Text("\(day)")
                        .font(DSFont.mono(13, .semibold))
                        .foregroundColor(isSelected ? DSColor.accentInk : DSColor.text)
                }
            }
            .buttonStyle(DSPressableStyle())
            .accessibilityAddTraits(isSelected ? .isSelected : [])
            .accessibilityIdentifier("wizard.start.day.\(day)")
        }
    }

    private func previewGrid(_ ui: WizardIosUi?) -> some View {
        let preview = ui?.preview as? [String] ?? []
        return monthGrid(ui, count: preview.count) { day in
            let shift = CycleShift(preview[day - 1])
            calendarSquare(background: shift.background, border: shift.border) {
                VStack(spacing: 2) {
                    Text("\(day)")
                        .font(DSFont.mono(13, .semibold))
                        .foregroundColor(DSColor.text)
                    Text(shift.shortTitle)
                        .font(DSFont.mono(9, .bold))
                        .foregroundColor(shift.ink)
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(day), \(shift.title)")
            .accessibilityIdentifier("wizard.preview.day.\(day)")
        }
    }

    @ViewBuilder
    private func monthGrid<Cell: View>(
        _ ui: WizardIosUi?, count: Int, @ViewBuilder cell: @escaping (Int) -> Cell
    ) -> some View {
        if count > 0 {
            let offset = firstWeekdayOffset(ui)
            VStack(spacing: Self.gridSpacing) {
                HStack(spacing: Self.gridSpacing) {
                    ForEach(Self.weekdayLabels.indices, id: \.self) { index in
                        Text(Self.weekdayLabels[index])
                            .font(DSFont.mono(10, .semibold))
                            .foregroundColor(index >= 5 ? DSColor.accent : DSColor.textMuted)
                            .frame(maxWidth: .infinity)
                    }
                }
                .accessibilityHidden(true)

                LazyVGrid(
                    columns: Array(repeating: GridItem(.flexible(), spacing: Self.gridSpacing), count: 7),
                    spacing: Self.gridSpacing
                ) {
                    ForEach(0..<(offset + count), id: \.self) { slot in
                        if slot < offset {
                            Color.clear
                                .aspectRatio(1, contentMode: .fit)
                                .accessibilityHidden(true)
                        } else {
                            cell(slot - offset + 1)
                        }
                    }
                }
            }
        }
    }

    /// В модели месяц начинается с нуля; сетка всегда начинается с понедельника.
    private func firstWeekdayOffset(_ ui: WizardIosUi?) -> Int {
        guard let ui, ui.year > 0 else { return 0 }
        let calendar = Calendar(identifier: .gregorian)
        let components = DateComponents(year: Int(ui.year), month: Int(ui.month) + 1, day: 1)
        guard let date = calendar.date(from: components) else { return 0 }
        return (calendar.component(.weekday, from: date) + 5) % 7
    }

    private func calendarSquare<Cell: View>(
        background: Color, border: Color, @ViewBuilder cell: () -> Cell
    ) -> some View {
        let shape = RoundedRectangle(cornerRadius: 8, style: .continuous)
        return Color.clear
            .aspectRatio(1, contentMode: .fit)
            .background(background, in: shape)
            .overlay { shape.strokeBorder(border, lineWidth: 1) }
            .overlay { cell() }
            .contentShape(shape)
    }

    private enum CycleShift: String, CaseIterable {
        case day, night, off

        init(_ value: String) { self = Self(rawValue: value) ?? .off }

        var title: String {
            switch self {
            case .day: return "День"
            case .night: return "Ночь"
            case .off: return "Выходной"
            }
        }
        var shortTitle: String {
            switch self {
            case .day: return "Дн"
            case .night: return "Ноч"
            case .off: return "Вых"
            }
        }
        var icon: String {
            switch self {
            case .day: return "sun.max"
            case .night: return "moon.stars"
            case .off: return "bed.double"
            }
        }
        var background: Color {
            switch self {
            case .day: return DSColor.warning.opacity(0.17)
            case .night: return DSColor.accentSoft
            case .off: return DSColor.chipBg
            }
        }
        var border: Color {
            switch self {
            case .day: return DSColor.warning.opacity(0.48)
            case .night: return DSColor.accent.opacity(0.42)
            case .off: return DSColor.borderStrong
            }
        }
        var ink: Color { self == .off ? DSColor.textMuted : DSColor.text }
    }

    // MARK: - Нижняя панель

    private func bottomBar(_ ui: WizardIosUi?) -> some View {
        HStack(spacing: 10) {
            if ui?.step == 2 {
                DSTonalButton(title: "‹ Назад", tone: .neutral) {
                    vm.goToStep(1)
                }
                .frame(width: 120)
            }
            if ui?.step == 1 {
                DSCTAButton(title: "Далее →") {
                    vm.goToStep(2)
                }
            } else {
                DSCTAButton(title: "Применить", isLoading: ui?.isSaving == true) {
                    vm.apply()
                }
            }
        }
        .padding(.horizontal, DSMetrics.screenPadX)
        .padding(.top, 10)
        .padding(.bottom, 8)
        .background(DSColor.bg)
    }
}

import SwiftUI
import ComposeApp

// Экран «Календарь» (SCREEN_SPECS §14). Макет: design/src/calendar-variants-de.jsx
// (CalendarVariantE platform=ios, AddEventSheetE). Логика — CalendarIosViewModel (Kotlin).

struct CalendarView: View {
    @StateObject private var vm = CalendarViewModelWrapper()
    @ObservedObject private var router = AppRouter.shared

    @State private var selectedDay: Int? = nil
    @State private var isWeekCollapsed = false
    /// Сегмент-фильтр: "all" | "trips" | "absences" (§14.2 п.3).
    @State private var filter: String = "all"
    @State private var showAddEvent = false
    @State private var showTechStudy = false
    @State private var showDurationSheet = false
    @State private var showCustomTimePicker = false
    @State private var snackQueue: [DSSnackbarItem] = []
    @State private var deleteRequest: DSDeleteRequest? = nil
    @State private var absenceDelete: AbsenceDeleteChoice? = nil
    @State private var openSwipeId: String? = nil
    @State private var shareText: String? = nil

    var body: some View {
        let ui = vm.ui
        ScrollView {
            VStack(alignment: .leading, spacing: DSSpacing.md) {
                header(ui)
                    .padding(.top, DSSpacing.md)
                if planActive {
                    planHint
                    planTimeChips
                } else if !isWeekCollapsed {
                    filterBar
                }
                weekdayRow
                grid(ui)
                collapseButton
                if planActive {
                    planBottomBar
                } else {
                    actionButtons
                    dayDetails(ui)
                }
            }
            .padding(.horizontal, DSMetrics.screenPadX)
            .padding(.bottom, 96)
        }
        .background(DSColor.bg.ignoresSafeArea())
        .navigationBarBackButtonHidden(true)
        .safeAreaInset(edge: .top, spacing: 0) { calendarNavBar }
        .onAppear {
            vm.prepareScreen()
            if selectedDay == nil, let current = vm.ui, !current.days.isEmpty {
                selectedDay = current.today?.intValue ?? 1
            }
        }
        .onChange(of: ui.flatMap { $0.days.isEmpty ? nil : Int($0.year) * 12 + Int($0.month) }) { _ in
            openSwipeId = nil
            if let current = vm.ui, !current.days.isEmpty {
                selectedDay = current.today?.intValue ?? 1
            }
        }
        .onChange(of: selectedDay) { _ in openSwipeId = nil }
        .onChange(of: filter) { _ in openSwipeId = nil }
        .onDisappear { openSwipeId = nil }
        .onChange(of: vm.message) { text in
            guard let text = text, !text.isEmpty else { return }
            snackQueue.append(DSSnackbarItem(text: text))
            vm.consumeMessage()
        }
        .onChange(of: vm.shareLink) { url in
            guard let url = url else { return }
            shareText = url
            vm.consumeShareLink()
        }
        .onChange(of: vm.openRouteFormId) { basicId in
            guard let basicId = basicId else { return }
            vm.consumeOpenRouteForm()
            router.show(.routeFormCopy(basicId: basicId))
        }
        .dsSnackbarQueue(snackQueue, bottomPadding: 24) {
            if !snackQueue.isEmpty { snackQueue.removeFirst() }
        }
        .dsDeleteAlert($deleteRequest)
        .dsSheet(isPresented: $showAddEvent, detents: [.medium]) {
            AddEventSheetView(
                day: selectedDay ?? 1,
                monthLabel: ui?.monthLabelGenitive ?? "",
                onRoute: {
                    vm.enterRoutePlan(initialDay: selectedDay ?? 1)
                },
                onAbsence: {
                    router.showAbsence()
                },
                onDayOff: {
                    if let d = selectedDay { vm.addDayOff(d) }
                },
                onTechStudy: {
                    showTechStudy = true
                }
            )
        }
        .dsSheet(isPresented: $showTechStudy, detents: [.height(340)]) {
            TechnicalStudyDialog(
                day: selectedDay ?? 1,
                monthLabel: ui?.monthLabelGenitive ?? "",
                averagePayText: { hours in vm.techStudyPayText(hours: hours) },
                onSave: { hours in
                    if let d = selectedDay { vm.addTechnicalStudy(d, hours: hours) }
                }
            )
        }
        .dsSheet(isPresented: $showDurationSheet, detents: [.height(380)]) {
            PlanDurationSheet(
                suggestedMillis: vm.plan?.suggestedWorkDuration ?? 43_200_000,
                onConfirm: { millis in
                    vm.createPlannedRoutes(durationMillis: millis)
                },
                onWithoutEnd: {
                    vm.createPlannedRoutes(durationMillis: nil)
                }
            )
        }
        .dsSheet(isPresented: $showCustomTimePicker, detents: [.height(320)]) {
            PlanCustomTimeSheet { hour, minute in
                vm.addCustomPlanTime(hour: hour, minute: minute)
            }
        }
        .sheet(item: $absenceDelete) { request in
            AbsenceDeleteSheet(request: request) { mode in
                if mode == "day" {
                    vm.deleteAbsenceDay(request.day)
                } else {
                    vm.deleteAbsencePeriod(start: request.periodStart, end: request.periodEnd)
                }
            }
            .presentationDetents([.height(280)])
        }
        .alert("Маршрут с такой явкой уже сохранён.", isPresented: Binding(
            get: { vm.duplicate != nil },
            set: { if !$0 { vm.dismissDuplicate() } }
        )) {
            Button("Заменить") { vm.replaceDuplicateAndCreate() }
            Button("Оставить оба") { vm.keepDuplicateAndCreate() }
        } message: {
            Text(vm.duplicate?.existingLabel ?? "")
        }
        .alert("Не хватает бесплатных маршрутов", isPresented: Binding(
            get: { vm.limit != nil },
            set: { if !$0 { vm.dismissLimit() } }
        )) {
            Button("Оформить подписку") {
                vm.dismissLimit()
                router.showPurchases(isAuthorized: true)
            }
            Button("Отмена", role: .cancel) { vm.dismissLimit() }
        } message: {
            Text(vm.limit?.message ?? "")
        }
        .overlay {
            if let op = vm.ui?.operationMessage {
                BlockingProgressView(message: op)
            }
        }
    }

    private var planActive: Bool { vm.plan?.active == true }

    // MARK: - Шапка (§14.2 п.2)

    private func header(_ ui: CalendarIosUi?) -> some View {
        VStack(alignment: .leading, spacing: DSSpacing.sm) {
            if planActive {
                HStack(spacing: DSSpacing.sm) {
                    Text(ui?.monthLabelNormal ?? "")
                        .font(.headline)
                        .foregroundColor(DSColor.text)
                    Spacer()
                    Button("Отмена") { vm.exitRoutePlan() }
                        .font(.body)
                        .foregroundColor(DSColor.accent)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                }
            } else {
                DSMonthStepper(
                    title: ui?.monthLabelNormal ?? "",
                    isEnabled: ui?.isLoading == false,
                    onShift: { vm.shiftMonth($0) }
                )
            }
            let worked = ui?.totalWorkedText ?? "00:00"
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(worked)
                    .dsTextStyle(.metricLg)
                    .accessibilityLabel(Text("Отработанное время: \(worked)"))
                    .accessibilityIdentifier("calendar.worked")
                if let ui, ui.year > 0 {
                    Text("из \(ui.monthNormHours)")
                        .font(DSFont.sans(15, .medium))
                        .foregroundColor(DSColor.textMuted)
                        .accessibilityLabel(Text("Норма на месяц: \(ui.monthNormHours) часов"))
                        .accessibilityIdentifier("calendar.norm")
                }
            }
        }
    }

    private var filterBar: some View {
        Picker("События календаря", selection: $filter) {
            Text("Всё").tag("all")
            Text("Поездки").tag("trips")
            Text("Отвлечения").tag("absences")
        }
        .pickerStyle(.segmented)
        .frame(maxWidth: .infinity)
        .accessibilityIdentifier("calendar.eventFilter")
    }

    private var weekdayRow: some View {
        HStack(spacing: 6) {
            ForEach(0..<7, id: \.self) { i in
                let labels = ["ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС"]
                Text(labels[i])
                    .font(DSFont.mono(11, .semibold))
                    .foregroundColor(i >= 5 ? DSColor.accent : DSColor.textMuted)
                    .frame(maxWidth: .infinity)
            }
        }
    }

    // MARK: - Сетка месяца (§14.2 п.5)

    private func grid(_ ui: CalendarIosUi?) -> some View {
        let days = (ui?.days as? [CalendarIosDay]) ?? []
        let shown = visibleDays(days)
        let leading = leadingBlanks(shown)
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 7), spacing: 6) {
            ForEach(0..<leading, id: \.self) { _ in Color.clear.frame(height: DayCellView.height) }
            ForEach(shown, id: \.day) { day in
                DayCellView(
                    day: day,
                    isSelected: selectedDay == Int(day.day),
                    isPlanActive: planActive,
                    planTimeText: planTime(for: Int(day.day)),
                    isPlanMarked: isPlanMarked(Int(day.day)),
                    isPlanDisabled: isPlanDisabled(day),
                    filter: filter
                ) {
                    if planActive {
                        vm.toggleDayPlan(Int(day.day))
                    } else {
                        selectedDay = Int(day.day)
                    }
                }
            }
        }
    }

    private func visibleDays(_ days: [CalendarIosDay]) -> [CalendarIosDay] {
        guard isWeekCollapsed, let sel = selectedDay, let first = days.first else { return days }
        // Одна неделя выбранного дня (неделя с понедельника).
        let selDay = days.first { Int($0.day) == sel } ?? first
        let weekStart = Int(selDay.day) - Int(selDay.weekdayIndex)
        return days.filter { weekStart <= Int($0.day) && Int($0.day) < weekStart + 7 }
    }

    private func leadingBlanks(_ shown: [CalendarIosDay]) -> Int {
        // Начало месяца и неполная неделя используют один и тот же индекс ПН…ВС.
        shown.first.map { Int($0.weekdayIndex) } ?? 0
    }

    private func planTime(for day: Int) -> String? {
        guard let days = vm.plan?.plannedDays else { return nil }
        return days.first { Int($0.day) == day }?.timeText
    }

    private func isPlanMarked(_ day: Int) -> Bool {
        guard let days = vm.plan?.plannedDays else { return false }
        return days.contains { Int($0.day) == day }
    }

    private func isPlanDisabled(_ day: CalendarIosDay) -> Bool {
        guard let absence = day.absence else { return false }
        return !absence.isDayOff
    }

    private var collapseButton: some View {
        Button {
            withAnimation(.easeOut(duration: 0.2)) { isWeekCollapsed.toggle() }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: isWeekCollapsed ? "chevron.down" : "chevron.up")
                    .font(.system(size: 12, weight: .bold))
                Text(isWeekCollapsed ? "Развернуть в месяц" : "Свернуть в неделю")
                    .font(DSFont.sans(13, .semibold))
            }
            .foregroundColor(DSColor.accent)
            .frame(maxWidth: .infinity)
        }
    }

    // MARK: - Действия (§14.2 п.7–8)

    private var actionButtons: some View {
        VStack(spacing: 10) {
            DSCTAButton(title: addEventTitle, icon: .plus) {
                showAddEvent = true
            }
            DSTonalButton(title: "Заполнить месяц по графику", icon: .calendar, tone: .neutral) {
                router.showScheduleWizard()
            }
        }
    }

    private var addEventTitle: String {
        let day = selectedDay ?? 1
        let monthLabel = vm.ui?.monthLabelGenitive ?? ""
        return "Добавить событие на \(day) \(monthLabel)"
    }

    // MARK: - Режим планирования (§14.4)

    private var planHint: some View {
        let step = vm.plan?.hintStep ?? 0
        return VStack(alignment: .leading, spacing: 4) {
            Text(step == 0 ? "ШАГ 1 · ВРЕМЯ ЯВКИ" : (step == 1 ? "ШАГ 2 · ДАТЫ" : "✓ Готово — можно создавать маршруты"))
                .dsTextStyle(.group)
            if step < 2 {
                Text(step == 0 ? "Выберите время явки из списка ниже" : "Отметьте дни в календаре")
                    .font(DSFont.sans(13))
                    .foregroundColor(DSColor.textMuted)
            }
        }
    }

    private var planTimeChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(vm.plan?.timeOptions as? [CalendarIosTimeOption] ?? [], id: \.millis) { option in
                    DSChip(title: option.label, style: .choice(isSelected: vm.plan?.activeTimeText == option.label)) {
                        vm.pickPlanTime(millis: option.millis)
                    }
                }
                DSChip(title: "+ Своё время", style: .assist) {
                    showCustomTimePicker = true
                }
            }
        }
    }

    private var planBottomBar: some View {
        VStack(spacing: 12) {
            Text(vm.plan?.bottomText ?? "")
                .font(DSFont.sans(13, .medium))
                .foregroundColor(DSColor.textMuted)
                .frame(maxWidth: .infinity)
            DSCTAButton(
                title: "Создать маршруты",
                isEnabled: (vm.plan?.plannedDays.count ?? 0) > 0
            ) {
                showDurationSheet = true
            }
        }
    }

    // MARK: - Детали выбранного дня (§14.2 п.9)

    @ViewBuilder
    private func dayDetails(_ ui: CalendarIosUi?) -> some View {
        let day = (ui?.days as? [CalendarIosDay])?.first { selectedDay == nil || Int($0.day) == selectedDay }
        VStack(alignment: .leading, spacing: DSSpacing.sm) {
            if let day = day {
                Text(dayTitle(day))
                    .dsTextStyle(.sectionH2)
                if day.isHoliday {
                    holidayPlate(day)
                }
                if let absence = day.absence {
                    AbsenceCardView(absence: absence, openSwipeId: $openSwipeId) {
                        if absence.periodDays > 1 {
                            absenceDelete = AbsenceDeleteChoice(
                                day: Int(day.day),
                                periodStart: Int(absence.periodStart),
                                periodEnd: Int(absence.periodEnd),
                                title: "Удалить «\(absence.label)»?",
                                subtitle: "Занимает \(absence.periodStart)–\(absence.periodEnd) · \(absence.periodDays) дней"
                            )
                        } else {
                            deleteRequest = DSDeleteRequest(
                                title: "Удалить «\(absence.label)»?",
                                message: "Это действие нельзя отменить."
                            ) {
                                vm.deleteAbsenceDay(Int(day.day))
                            }
                        }
                    }
                }
                let trips = filteredTrips(day)
                if trips.isEmpty && day.absence == nil {
                    Text("Нет событий в этот день.")
                        .font(DSFont.sans(14))
                        .foregroundColor(DSColor.textMuted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.vertical, 12)
                }
                ForEach(trips, id: \.basicId) { trip in
                    HomeRouteCardRow(
                        card: trip.card,
                        openSwipeId: $openSwipeId,
                        onTap: { router.show(.routeForm(basicId: trip.basicId)) },
                        onLongPress: { router.present(.routeQuickView(basicId: trip.basicId)) },
                        onLegend: { router.present(.routeLegend) },
                        onDelete: {
                            deleteRequest = DSDeleteRequest(
                                title: "Удалить маршрут?",
                                message: tripLabel(trip)
                            ) {
                                vm.deleteRoute(trip.basicId)
                            }
                        }
                    )
                }
            }
        }
    }

    private func filteredTrips(_ day: CalendarIosDay) -> [CalendarIosTrip] {
        let trips = (day.trips as? [CalendarIosTrip]) ?? []
        if filter == "absences" { return [] }
        return trips
    }

    private func dayTitle(_ day: CalendarIosDay) -> String {
        let monthLabel = vm.ui?.monthLabelGenitive ?? ""
        let weekdays = ["понедельник", "вторник", "среда", "четверг", "пятница", "суббота", "воскресенье"]
        let wd = weekdays[Int(day.weekdayIndex) % 7]
        return "\(day.day) \(monthLabel) · \(wd)"
    }

    private func tripLabel(_ trip: CalendarIosTrip) -> String {
        "\(trip.timeText) · \(trip.numberText)"
    }

    private func holidayPlate(_ day: CalendarIosDay) -> some View {
        HStack(spacing: 8) {
            Image(systemName: "star.fill")
                .font(.system(size: 12))
                .foregroundColor(DSColor.danger)
            Text(day.holidayName ?? "Праздничный день")
                .font(DSFont.sans(13, .semibold))
                .foregroundColor(DSColor.danger)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(DSColor.danger.opacity(0.10))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private var calendarNavBar: some View {
        DSNavBar(title: "Календарь", style: .text(backLabel: "Назад"), onBack: { router.back() })
    }
}

// MARK: - Ячейка дня

private struct DayCellView: View {
    static let height: CGFloat = 68

    let day: CalendarIosDay
    let isSelected: Bool
    let isPlanActive: Bool
    let planTimeText: String?
    let isPlanMarked: Bool
    let isPlanDisabled: Bool
    let filter: String
    let onTap: () -> Void

    private var visibleAbsence: CalendarIosAbsence? { filter == "trips" ? nil : day.absence }
    private var visibleTrips: [CalendarIosTrip] {
        filter == "absences" ? [] : (day.trips as? [CalendarIosTrip] ?? [])
    }
    private var absenceTint: Color? { visibleAbsence.map { DSAbsenceColor(kind: $0.kind).tint } }
    private var isPlanned: Bool { isPlanActive && isPlanMarked }

    private var cellFill: Color {
        if isPlanned { return DSColor.accent }
        if let absenceTint { return absenceTint.opacity(0.16) }
        if !visibleTrips.isEmpty { return DSColor.accent.opacity(0.05) }
        return DSColor.surface
    }

    private var cellBorder: Color {
        if isSelected || isPlanned { return DSColor.accent }
        if let absenceTint { return absenceTint.opacity(0.27) }
        if !visibleTrips.isEmpty { return DSColor.accent.opacity(0.13) }
        return DSColor.border
    }

    var body: some View {
        Button(action: onTap) {
            VStack(spacing: 2) {
                ZStack {
                    if day.isToday && !isPlanned {
                        Circle()
                            .fill(DSColor.accent)
                            .frame(width: 22, height: 22)
                    }
                    Text("\(day.day)")
                        .font(DSFont.mono(14, .semibold))
                        .foregroundColor(numberColor)
                }
                if isPlanned {
                    Text(planTimeText ?? "")
                        .font(DSFont.mono(9, .semibold))
                        .foregroundColor(DSColor.ink)
                } else {
                    tripTimes
                    if let absence = visibleAbsence {
                        absenceBadge(absence)
                    }
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: Self.height)
            .background(cellFill)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(cellBorder, lineWidth: isSelected || isPlanned ? 2 : 1)
            )
            .opacity(isPlanActive && isPlanDisabled && !isPlanned ? 0.45 : 1)
        }
        .buttonStyle(DSPressableStyle())
        .accessibilityIdentifier("calendar.day.\(day.day)")
    }

    private var numberColor: Color {
        if isPlanned { return DSColor.ink }
        if day.isToday { return DSColor.accentInk }
        if day.isHoliday { return DSColor.danger }
        if day.isWeekend { return DSColor.textFaint }
        return DSColor.text
    }

    @ViewBuilder
    private var tripTimes: some View {
        let trips = visibleTrips
        if !trips.isEmpty {
            Text(trips[0].timeText)
                .font(DSFont.mono(9, .medium))
                .foregroundColor(DSColor.textMuted)
            if trips.count > 1 {
                Text(trips.count == 2 ? trips[1].timeText : "+\(trips.count - 1)")
                    .font(DSFont.mono(9, .medium))
                    .foregroundColor(DSColor.textFaint)
            }
        }
    }

    private func absenceBadge(_ absence: CalendarIosAbsence) -> some View {
        Text(absence.badge)
            .font(DSFont.mono(11, .bold))
            .foregroundColor(DSColor.text)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .padding(.horizontal, 4)
            .padding(.vertical, 1)
            .background(DSAbsenceColor(kind: absence.kind).tint.opacity(0.20), in: Capsule())
            .padding(.horizontal, 2)
            .accessibilityLabel(Text(absence.label))
    }
}

// MARK: - Карточка отвлечения (§14.2)

private struct AbsenceCardView: View {
    let absence: CalendarIosAbsence
    @Binding var openSwipeId: String?
    let onDelete: () -> Void

    private var tint: Color { DSAbsenceColor(kind: absence.kind).tint }

    var body: some View {
        HStack(spacing: 12) {
            RoundedRectangle(cornerRadius: 2)
                .fill(tint)
                .frame(width: 4, height: 36)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(absence.label)
                    .font(DSFont.sans(15, .semibold))
                    .foregroundColor(DSColor.text)
                Text(subtitle)
                    .font(DSFont.sans(12))
                    .foregroundColor(DSColor.textMuted)
            }
            Spacer()
            VStack(alignment: .trailing, spacing: 2) {
                Text(absence.hoursValueText)
                    .dsTextStyle(.valueMono)
                Text(absence.hoursCaptionText)
                    .font(DSFont.sans(10))
                    .foregroundColor(DSColor.textMuted)
            }
        }
        .padding(.horizontal, DSMetrics.rowPadX)
        .padding(.vertical, DSMetrics.rowPadY)
        .background(tint.opacity(0.16))
        .background(DSColor.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .dsSwipeToDelete(
            id: "absence", openId: $openSwipeId, width: 80, cornerRadius: 14,
            label: "Удалить отвлечение", action: onDelete
        )
    }

    private var subtitle: String {
        if absence.isTechnicalStudy {
            return "Оплата по среднему часу"
        }
        if absence.periodDays > 1 {
            return "\(absence.periodStart)–\(absence.periodEnd) · \(absence.periodDays) дней"
        }
        return "Весь день"
    }
}

// MARK: - Диалоги и шторки

struct AbsenceDeleteChoice: Identifiable {
    let id = UUID()
    let day: Int
    let periodStart: Int
    let periodEnd: Int
    let title: String
    let subtitle: String
}

private struct AbsenceDeleteSheet: View {
    let request: AbsenceDeleteChoice
    let onChoose: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        DSBottomSheet(header: .titleClose(title: request.title, subtitle: request.subtitle), onClose: { dismiss() }) {
            VStack(spacing: 10) {
                DSTonalButton(title: "Только этот день", tone: .neutral) {
                    dismiss()
                    onChoose("day")
                }
                DSDangerButton(title: "Весь период · \(request.periodEnd - request.periodStart + 1) дней") {
                    dismiss()
                    onChoose("period")
                }
            }
            .padding(.top, 8)
        }
    }
}

struct BlockingProgressView: View {
    let message: String

    var body: some View {
        ZStack {
            DSColor.scrim.ignoresSafeArea()
            VStack(spacing: 14) {
                ProgressView()
                    .tint(DSColor.accent)
                Text(message)
                    .font(DSFont.sans(14, .medium))
                    .foregroundColor(DSColor.text)
                    .multilineTextAlignment(.center)
            }
            .padding(24)
            .background(DSColor.surface)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
    }
}

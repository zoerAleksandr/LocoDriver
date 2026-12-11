import SwiftUI
import ComposeApp

// MARK: - HomeView

/// Главный экран — SCREEN_SPECS §4. Макет: design/src/ios-screens.jsx → IOSScreenTrips
/// (HeroCard, HeroStatRow, CurrentTile, UpcomingRoute, RestAtTurnaround, TripRow).
///
/// Данные и расчёты — `HomeScreenIosViewModel` (Kotlin); экран только раскладывает
/// готовые строки. Системный навбар скрыт: верхняя строка и строка месяца — часть
/// экрана (заголовок месяца показывается один раз).
struct HomeView: View {
    @StateObject private var vm = HomeScreenViewModelWrapper()
    @ObservedObject private var router = AppRouter.shared
    /// §21 PDF: ошибка генерации приходит snackbar'ом на Главный.
    @ObservedObject private var pdfExport = PdfExportViewModelWrapper.shared
    @Environment(\.openURL) private var openURL
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var metricsPage = 0
    @State private var monthChange: HomeMonthChange? = nil
    @State private var meterMotion: HomeIndicatorMotion? = nil
    @State private var isMonthSheetShown = false
    @State private var isSiteSheetShown = false
    @State private var unitsSheet: HomeUnitsSheetItem? = nil
    private var unitPreferences = HomeRouteOpeningPreferences()
    @State private var openSwipeId: String? = nil
    @State private var routeToDelete: HomeDeleteRequest? = nil
    @State private var pendingTool: HomeTool? = nil
    @State private var isReorderMode = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                topBar
                if vm.ui?.isBackgroundSyncing == true {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .tint(DSColor.accent)
                        .frame(maxWidth: .infinity)
                }
                content
            }
            .padding(.horizontal, DSMetrics.screenPadX)
            .padding(.bottom, 50)
            .background(
                // Касание вне секции «Текущий маршрут» завершает режим перестановки (§4.3).
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture { if isReorderMode { isReorderMode = false } }
            )
        }
        .task(id: readyMonthChange) {
            if let readyMonthChange {
                await revealMonth(readyMonthChange)
            }
        }
        .task(id: meterMotion?.began) {
            guard let began = meterMotion?.began else { return }
            try? await Task.sleep(nanoseconds: UInt64(HomeIndicatorMotion.duration * 1_000_000_000))
            if !Task.isCancelled, meterMotion?.began == began { meterMotion = nil }
        }
        .task(id: monthChange?.id) {
            guard let changeID = monthChange?.id else { return }
            // Ошибка сохранения не должна оставлять барабан крутиться бесконечно.
            try? await Task.sleep(nanoseconds: 8_000_000_000)
            if !Task.isCancelled, monthChange?.id == changeID { monthChange = nil }
        }
        .onDisappear {
            openSwipeId = nil
            monthChange = nil
            meterMotion = nil
        }
        .refreshable { await vm.pullToSync() }
        .background(DSColor.bg.ignoresSafeArea())
        .dsHideSystemNavBar()
        .dsSnackbarQueue(vm.messages) { vm.popMessage() }
        // §21 п.5: ошибка формирования PDF — snackbar на Главном.
        .onReceive(pdfExport.$errorMessage) { message in
            if let message {
                vm.messages.append(DSSnackbarItem(text: message))
                pdfExport.errorMessage = nil
            }
        }
        .onAppear { vm.onAppear() }
        .onDisappear {
            vm.onDisappear()
            isReorderMode = false
        }
        .dsSheet(isPresented: $isMonthSheetShown, detents: [.height(315), .large]) {
            HomeMonthSheet(
                options: vm.ui?.monthOptions ?? [],
                selectedMonth: monthChange?.month ?? Int(vm.ui?.selectedMonth ?? 0),
                selectedYear: monthChange?.year ?? Int(vm.ui?.selectedYear ?? 0),
                onApply: { year, month in
                    requestMonth(year: year, month: month)
                    isMonthSheetShown = false
                },
                onClose: { isMonthSheetShown = false }
            )
        }
        .dsSheet(isPresented: $isSiteSheetShown, detents: [.height(260)]) {
            HomeSiteSheet(
                onGo: {
                    isSiteSheetShown = false
                    if let url = URL(string: "https://locodriver.ru") { openURL(url) }
                },
                onClose: { isSiteSheetShown = false }
            )
        }
        .dsSheet(item: $unitsSheet, detentsForItem: { HomeUnitsSheet.detents(for: $0.tile) }) { item in
            HomeUnitsSheet(
                tile: item.tile,
                opensLast: unitPreferences.binding(for: HomeRouteUnitKind(rawValue: item.tile.type) ?? .passenger),
                onSelect: { unitId in
                    unitsSheet = nil
                    // Выбор закрывает шторку, затем навигация (§4.3).
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                        openUnit(type: item.tile.type, basicId: item.basicId, unitId: unitId)
                    }
                },
                onAdd: {
                    unitsSheet = nil
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                        openUnit(type: item.tile.type, basicId: item.basicId, unitId: nil)
                    }
                },
                onClose: { unitsSheet = nil }
            )
        }
        .dsSheet(item: $routeToDelete, detents: [.height(250)]) { request in
            HomeDeleteRouteSheet(
                subtitle: request.subtitle,
                onConfirm: {
                    routeToDelete = nil
                    vm.removeRoute(basicId: request.basicId)
                },
                onClose: { routeToDelete = nil }
            )
        }
        .dsSheet(isPresented: syncProgressBinding, detents: [.medium]) {
            if let dialog = vm.syncDialog {
                HomeSyncProgressSheet(
                    dialog: dialog,
                    onSendReport: { sendReport(dialog.reportText) },
                    onClose: { vm.resetSyncState() }
                )
            }
        }
        .alert("Выгрузка завершена!", isPresented: syncSuccessBinding) {
            Button("Отлично!") { vm.resetSyncState() }
        } message: {
            Text("Данные успешно синхронизированы.")
        }
        .alert(item: $pendingTool) { tool in
            Alert(
                title: Text(tool.title),
                message: Text("Этот инструмент пока не подключён в версии для iPhone."),
                dismissButton: .default(Text("Понятно"))
            )
        }
    }

    // MARK: - Состояния

    @ViewBuilder
    private var content: some View {
        if let ui = vm.ui, ui.isReady {
            if ui.isError {
                DSEmptyState(icon: .warning, title: "Что-то пошло не так…")
                    .padding(.top, 80)
            } else {
                loaded(ui)
            }
        } else {
            HomeSkeleton()
        }
    }

    @ViewBuilder
    private func loaded(_ ui: HomeIosScreenUi) -> some View {
        monthRow(ui)
            .allowsHitTesting(!isReorderMode)

        let visible = monthChange?.previous ?? ui
        let monthKey = Int(visible.selectedYear) * 12 + Int(visible.selectedMonth)
        let drum = monthChange.map { change in
            HomeWorkedMotion(
                previous: change.previous.totalTimeText,
                landing: change.landing,
                result: change.landing != nil ? ui.totalTimeText : nil
            )
        }
        HomeHeroSection(
            ui: visible, motion: drum, meterMotion: meterMotion,
            heldMeters: monthChange?.meterOrigin, page: $metricsPage
        ) {
            router.showStatistics()
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.32), value: monthKey)
        .allowsHitTesting(!isReorderMode)

        if !ui.notices.isEmpty {
            HomeNoticeCarousel(
                notices: ui.notices,
                onDismiss: { vm.dismissNotice($0) },
                onAction: { notice in
                    if notice.action == "sync" {
                        vm.manualSync()
                    } else {
                        router.showPurchases(isAuthorized: ui.isAuthorized)
                    }
                }
            )
            .padding(.top, DSSpacing.xxl)
            .allowsHitTesting(!isReorderMode)
        }

        if let live = vm.live {
            HomeLiveSection(
                live: live,
                isReorderMode: $isReorderMode,
                onOpenRoute: { router.showRouteForm(basicId: $0) },
                onTile: { tile in handleTileTap(tile, basicId: live.basicId) },
                onShowUnits: { tile in unitsSheet = HomeUnitsSheetItem(tile: tile, basicId: live.basicId) },
                onAddUnit: { type in openUnit(type: type, basicId: live.basicId, unitId: nil) }
            )
        }

        ZStack(alignment: .topLeading) {
            lastRoutesSection(visible)
                .id(monthKey)
                .transition(reduceMotion ? .identity : .asymmetric(
                    insertion: .opacity.combined(with: .offset(y: 8)),
                    removal: .opacity
                ))
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.32), value: monthKey)
        .allowsHitTesting(!isReorderMode && monthChange == nil)
        .onChange(of: monthKey) { _ in openSwipeId = nil }

        toolsSection
            .allowsHitTesting(!isReorderMode)
    }

    // MARK: - Верхняя строка (§4.4 п.1)

    private var topBar: some View {
        HStack(spacing: DSSpacing.sm) {
            Button { isSiteSheetShown = true } label: {
                HStack(alignment: .firstTextBaseline, spacing: DSSpacing.sm) {
                    Text("М")
                        .font(DSFont.sans(28, .heavy))
                        .accessibilityHidden(true)
                    Text("Машинист")
                        .font(DSFont.sans(15, .semibold))
                }
                .foregroundColor(DSColor.text)
                .padding(.vertical, 4)
                .contentShape(Rectangle())
            }
            .buttonStyle(DSPressableStyle())
            Spacer()
            DSIconButton(icon: .search, variant: .ghost, accessibilityLabel: "Поиск") {
                router.showSearch()
            }
        }
        .padding(.top, DSSpacing.sm)
        .allowsHitTesting(!isReorderMode)
    }

    // MARK: - Строка месяца (§4.4 п.2)

    private func monthRow(_ ui: HomeIosScreenUi) -> some View {
        DSMonthStepper(
            title: monthChange?.title ?? "\(ui.monthTitle) \(ui.yearTitle)",
            canGoPrevious: monthChange == nil && ui.hasPrevMonth,
            canGoNext: monthChange == nil && ui.hasNextMonth,
            onSelectMonth: {
                if monthChange == nil { isMonthSheetShown = true }
            },
            onShift: { step in shiftMonth(step, from: ui) }
        )
        .padding(.top, DSSpacing.md)
    }

    private func shiftMonth(_ step: Int, from ui: HomeIosScreenUi) {
        guard let index = ui.monthOptions.firstIndex(where: {
            $0.year == ui.selectedYear && $0.month == ui.selectedMonth
        }), ui.monthOptions.indices.contains(index + step) else { return }
        let target = ui.monthOptions[index + step]
        requestMonth(year: Int(target.year), month: Int(target.month))
    }

    private func requestMonth(year: Int, month: Int) {
        guard monthChange == nil, let ui = vm.ui, ui.isReady,
              homeMonthNames.indices.contains(month),
              year != Int(ui.selectedYear) || month != Int(ui.selectedMonth) else { return }
        let meterOrigin = meterMotion?.sample(at: Date()) ?? ui.metricPages.map { $0.map { Double($0.progress) } }
        monthChange = HomeMonthChange(year: year, month: month, previous: ui, meterOrigin: meterOrigin)
        meterMotion = nil
        vm.setMonth(year: year, month: month)
    }

    private var readyMonthChange: UUID? {
        guard let change = monthChange, let ui = vm.ui, ui.isReady,
              change.year == Int(ui.selectedYear), change.month == Int(ui.selectedMonth) else { return nil }
        return change.id
    }

    @MainActor
    private func revealMonth(_ id: UUID) async {
        guard let change = monthChange, change.id == id else { return }
        if !reduceMotion, let previous = change.previous.totalTimeText,
           let result = vm.ui?.totalTimeText, HomeWorkedMotion.canRoll(from: previous, to: result) {
            monthChange?.landing = Date()
            try? await Task.sleep(nanoseconds: UInt64(HomeWorkedMotion.landingDuration * 1_000_000_000))
        }
        // Only now do the metric bars and the list receive the new month.
        guard !Task.isCancelled, readyMonthChange == id, let ui = vm.ui else { return }
        let targetMeters = ui.metricPages.map { $0.map { Double($0.progress) } }
        if !reduceMotion, change.meterOrigin != targetMeters {
            meterMotion = HomeIndicatorMotion(from: change.meterOrigin, to: targetMeters, began: Date())
        }
        monthChange = nil
    }

    // MARK: - «Последние маршруты» (§4.4 п.7)

    private func lastRoutesSection(_ ui: HomeIosScreenUi) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if ui.lastRoutes.isEmpty {
                DSCard {
                    VStack(spacing: DSSpacing.md) {
                        Text("В этом месяце нет маршрутов")
                            .font(.headline)
                            .foregroundColor(DSColor.text)
                            .multilineTextAlignment(.center)
                        Button { router.startNewRoute() } label: {
                            Label("Добавить маршрут", systemImage: "plus")
                                .font(.subheadline.weight(.semibold))
                                .foregroundColor(DSColor.text)
                                .padding(.horizontal, DSSpacing.lg)
                                .padding(.vertical, DSSpacing.sm)
                                .frame(minHeight: 44)
                                .background(DSColor.accentSoft, in: RoundedRectangle(
                                    cornerRadius: DSRadius.md, style: .continuous
                                ))
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(DSPressableStyle())
                        .accessibilityIdentifier("home.routes.add")
                    }
                    .frame(maxWidth: .infinity)
                    .padding(DSSpacing.xl)
                }
                .padding(.top, DSSpacing.section)
            } else {
                DSSectionHeader(title: "Последние маршруты") {
                    DSTextAction(title: "Все (\(ui.monthRoutesCount))", trailingIcon: .chevronRight) {
                        router.showAllRoute()
                    }
                }
                .padding(.top, DSSpacing.sm)
                DSCard {
                    ForEach(Array(ui.lastRoutes.enumerated()), id: \.element.basicId) { index, card in
                        HomeRouteCardRow(
                            card: card,
                            openSwipeId: $openSwipeId,
                            onTap: { router.showRouteForm(basicId: card.basicId) },
                            onLongPress: { router.present(.routeQuickView(basicId: card.basicId)) },
                            onLegend: { router.present(.routeLegend) },
                            onDelete: {
                                routeToDelete = HomeDeleteRequest(
                                    basicId: card.basicId,
                                    subtitle: vm.removeRouteSubtitle(basicId: card.basicId)
                                )
                            }
                        )
                        if index < ui.lastRoutes.count - 1 { DSDivider() }
                    }
                }
            }
        }
    }

    // MARK: - «Инструменты» (§4.4 п.8)

    private var toolsSection: some View {
        VStack(alignment: .leading, spacing: 0) {
            DSSectionHeader("Инструменты")
            VStack(spacing: DSSpacing.sm) {
                ForEach(HomeTool.allCases) { tool in
                    HomeToolRow(tool: tool, isEnabled: tool != .pdf || !pdfExport.isGenerating) {
                        openTool(tool)
                    }
                }
            }
        }
        .padding(.top, DSSpacing.sm)
    }

    private func openTool(_ tool: HomeTool) {
        switch tool {
        case .calendar: router.showCalendar()
        case .statistics: router.showStatistics()
        case .pdf: router.present(.pdfContent)
        case .search: router.showSearch()
        case .map: router.showTrainMap()
        case .brakeCertificate, .brakeHolding: pendingTool = tool
        }
    }

    // MARK: - Действия

    private func handleTileTap(_ tile: HomeIosUnitTile, basicId: String) {
        let count = Int(tile.count)
        if count > 1 {
            let kind = HomeRouteUnitKind(rawValue: tile.type) ?? .passenger
            if unitPreferences.binding(for: kind).wrappedValue, let last = tile.items.last {
                openUnit(type: tile.type, basicId: basicId, unitId: last.id)
            } else {
                unitsSheet = HomeUnitsSheetItem(tile: tile, basicId: basicId)
            }
        } else if count == 1 {
            openUnit(type: tile.type, basicId: basicId, unitId: tile.items.first?.id)
        } else {
            openUnit(type: tile.type, basicId: basicId, unitId: nil)
        }
    }

    private func openUnit(type: String, basicId: String, unitId: String?) {
        switch type {
        case "loco": router.showLocoForm(basicId: basicId, locoId: unitId)
        case "train": router.showTrainForm(basicId: basicId, trainId: unitId)
        default: router.showPassengerForm(basicId: basicId, passengerId: unitId)
        }
    }

    private var syncProgressBinding: Binding<Bool> {
        Binding(
            get: {
                guard let dialog = vm.syncDialog else { return false }
                return dialog.isVisible && !dialog.isSuccess
            },
            set: { shown in
                // Закрытие шторки = resetSyncState (§18.5); сама операция продолжается.
                if !shown, vm.syncDialog?.isVisible == true, vm.syncDialog?.isSuccess == false {
                    vm.resetSyncState()
                }
            }
        )
    }

    private var syncSuccessBinding: Binding<Bool> {
        Binding(
            get: { vm.syncDialog?.isSuccess == true },
            set: { shown in if !shown, vm.syncDialog?.isSuccess == true { vm.resetSyncState() } }
        )
    }

    /// «Отправить отчет об ошибке»: письмо на locodriver.app@yandex.ru с текстом отчёта.
    private func sendReport(_ report: String) {
        var components = URLComponents()
        components.scheme = "mailto"
        components.path = "locodriver.app@yandex.ru"
        components.queryItems = [
            URLQueryItem(name: "subject", value: "Отчет об ошибках синхронизации"),
            URLQueryItem(name: "body", value: report),
        ]
        if let url = components.url { openURL(url) }
    }
}

// MARK: - Вспомогательные типы

private struct HomeMonthChange {
    let id = UUID()
    let year: Int
    let month: Int
    let previous: HomeIosScreenUi
    let meterOrigin: [[Double]]
    var landing: Date? = nil

    var title: String { "\(homeMonthNames[month]) \(year)" }
}

struct HomeUnitsSheetItem: Identifiable {
    let tile: HomeIosUnitTile
    let basicId: String
    var id: String { "\(basicId)-\(tile.type)" }
}

struct HomeDeleteRequest: Identifiable {
    let basicId: String
    let subtitle: String
    var id: String { basicId }
}

/// Порядок инструментов соответствует Главному на Android (§4.4).
private enum HomeTool: String, CaseIterable, Identifiable {
    case calendar, map, brakeCertificate, brakeHolding, statistics, pdf, search

    var id: String { rawValue }

    var title: String {
        switch self {
        case .calendar: return "Календарь"
        case .map: return "Карта"
        case .brakeCertificate: return "ВУ-45"
        case .brakeHolding: return "Закрепление"
        case .statistics: return "Статистика"
        case .pdf: return "PDF"
        case .search: return "Поиск"
        }
    }

    var systemImage: String? {
        switch self {
        case .calendar: return "calendar"
        case .map: return "map"
        case .brakeCertificate: return "doc.text"
        case .brakeHolding: return nil
        case .statistics: return "chart.bar"
        case .pdf: return "doc.richtext"
        case .search: return "magnifyingglass"
        }
    }

    var isPlaceholder: Bool {
        self == .brakeCertificate || self == .brakeHolding
    }
}

private struct HomeToolRow: View {
    let tool: HomeTool
    let isEnabled: Bool
    let action: () -> Void

    @ViewBuilder
    private var glyph: some View {
        if let systemImage = tool.systemImage {
            Image(systemName: systemImage)
                .font(.system(size: 21, weight: .medium))
        } else {
            Image("HomeToolBrakeShoe")
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .frame(width: 26, height: 26)
        }
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: DSSpacing.md) {
                glyph
                    .foregroundColor(DSColor.accent)
                    .frame(width: 40, height: 40)
                    .background(DSColor.accentSoft, in: RoundedRectangle(
                        cornerRadius: DSRadius.md, style: .continuous
                    ))
                    .accessibilityHidden(true)
                Text(tool.title)
                    .font(.body.weight(.medium))
                    .foregroundColor(DSColor.text)
                Spacer(minLength: DSSpacing.sm)
                if tool.isPlaceholder {
                    Text("Скоро")
                        .font(.caption.weight(.medium))
                        .foregroundColor(DSColor.textMuted)
                        .accessibilityHidden(true)
                }
                Image(systemName: "chevron.forward")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(DSColor.textFaint)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, DSSpacing.lg)
            .padding(.vertical, DSSpacing.sm)
            .frame(maxWidth: .infinity, minHeight: 65)
            .background(DSColor.surface, in: RoundedRectangle(
                cornerRadius: DSRadius.card, style: .continuous
            ))
            .overlay {
                RoundedRectangle(cornerRadius: DSRadius.card, style: .continuous)
                    .strokeBorder(DSColor.border, lineWidth: 1)
            }
            .contentShape(Rectangle())
            .opacity(isEnabled ? 1 : 0.4)
        }
        .buttonStyle(DSPressableStyle())
        .disabled(!isEnabled)
        .accessibilityLabel(Text(tool.title))
        .accessibilityHint(Text(tool.isPlaceholder ? "Инструмент пока не подключён" : ""))
        .accessibilityIdentifier("home.tool.\(tool.id)")
    }
}

/// Скелетон первой загрузки (§4.1): плашка вместо карусели, 3 точки и 4 карточки.
struct HomeSkeleton: View {
    var body: some View {
        VStack(alignment: .leading, spacing: DSSpacing.lg) {
            DSSkeletonBlock(width: 180, height: 30, cornerRadius: DSRadius.sm)
                .padding(.top, DSSpacing.md)
            DSSkeletonBlock(height: 140, cornerRadius: DSRadius.xl)
            HStack(spacing: 6) {
                ForEach(0..<3, id: \.self) { _ in
                    DSSkeletonBlock(width: 6, height: 6, cornerRadius: 3)
                }
            }
            .frame(maxWidth: .infinity)
            DSSkeletonList(rows: 4)
        }
    }
}

#Preview("Главная — light") {
    NavigationStack { HomeSkeleton().padding().background(DSColor.bg) }
        .preferredColorScheme(.light)
}

#Preview("Главная — dark") {
    NavigationStack { HomeSkeleton().padding().background(DSColor.bg) }
        .preferredColorScheme(.dark)
}

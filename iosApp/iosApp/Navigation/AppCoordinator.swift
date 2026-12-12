import SwiftUI

/// Корень навигации (SCREEN_SPECS §3.1): 4 корневые вкладки, у каждой свой
/// `NavigationStack` со стеком из `AppRouter.paths`, плавающий `DSTabBar` с
/// отдельной кнопкой «+» (новый маршрут, §3.4).
///
/// Почему не системный `TabView`: нижнее меню показывается ТОЛЬКО на корневых
/// экранах. Системный таб-бар на iOS 16 нельзя надёжно скрыть на экранах,
/// открытых через `NavigationLink(destination:)` из существующих View.
/// Поэтому вкладки — это стопка `NavigationStack` (неактивные скрыты, но
/// сохраняют состояние — аналог `saveState/restoreState`), а `DSTabBar`
/// прикреплён к корневому экрану каждой вкладки через `safeAreaInset` и
/// автоматически пропадает на вложенных экранах.
struct AppCoordinator: View {
    @ObservedObject private var router = AppRouter.shared
    @StateObject private var sharedRouteImport = SharedRoutesImportViewModelWrapper.shared
    /// Покупки §19: глобальные диалоги «Платёж принят!»/«Бонус начислен!»/«Подписка продлена».
    @ObservedObject private var purchases = PurchasesViewModelWrapper.shared
    /// Вкладка создаётся при первом открытии (не грузим VM всех вкладок на старте).
    @State private var loadedTabs: Set<AppTab> = []
    @State private var visibleTabBarHeight: CGFloat = 70

    private var bottomFeedbackPadding: CGFloat {
        guard router.paths[router.selectedTab]?.isEmpty != false else { return 96 }
        return visibleTabBarHeight + DSBottomFeedbackPlacement.gapAboveBar
    }

    var body: some View {
        ZStack {
            ForEach(AppTab.allCases, id: \.self) { tab in
                if loadedTabs.contains(tab) || router.selectedTab == tab {
                    let isSelected = router.selectedTab == tab
                    tabStack(tab)
                        .opacity(isSelected ? 1 : 0)
                        .allowsHitTesting(isSelected)
                        .accessibilityHidden(!isSelected)
                }
            }
        }
        .onAppear { loadedTabs.insert(router.selectedTab) }
        .onAppear { LaunchOverlays.shared.start() }
        .onChange(of: router.selectedTab) { tab in loadedTabs.insert(tab) }
        .onChange(of: sharedRouteImport.isPresented) { isPresented in
            if isPresented {
                router.present(.sharedRoutesImport)
            } else if router.sheet == .sharedRoutesImport {
                router.dismissSheet()
            }
        }
        .sheet(item: $router.sheet) { sheet in
            AppSheetView(sheet: sheet, onClose: { router.dismissSheet() })
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.hidden)
        }
        .fullScreenCover(item: $router.fullScreen) { sheet in
            AppSheetView(sheet: sheet, onClose: { router.dismissFullScreen() })
        }
        // §21 PDF: просматривать/шарить файл после закрытия шторки «PDF сформирован» (§24.1).
        .fullScreenCover(item: $router.pdfPreview) { item in
            PdfPreviewView(url: item.url) { router.pdfPreview = nil }
        }
        .sheet(item: $router.pdfShare) { item in
            PdfShareView(url: item.url) { router.pdfShare = nil }
        }
        .alert("Нужен вход в аккаунт", isPresented: $router.isSignInRequiredAlertShown) {
            Button("Войти") { router.showProfile() }
            Button("Отмена", role: .cancel) {}
        }
        .onPreferenceChange(VisibleTabBarHeight.self) { height in
            if height > 0 { visibleTabBarHeight = height }
        }
        .dsToastHost(bottomPadding: bottomFeedbackPadding)
        // Гейт «+» (§3.4). Отдельный фоновый носитель — чтобы не делить view с алертом выше.
        .background(newRouteGateAlertHost)
        // §19.5–19.6: глобальные диалоги на любом экране; §19.1a — лимит пачки.
        .overlay(globalPurchasesOverlay)
        // Возврат в приложение → проверка ожидаемой оплаты (§19.6).
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
            purchases.onAppResumed()
        }
        .onAppear { purchases.onAppResumed() }
    }

    @ViewBuilder
    private var globalPurchasesOverlay: some View {
        ZStack {
            if let notice = purchases.globalNotice {
                PurchasesGlobalNoticeDialog(notice: notice) {
                    purchases.dismissGlobalNotice()
                }
            }
            if let limit = router.subscriptionLimit {
                SubscriptionLimitDialog(
                    requested: limit.requested,
                    remaining: limit.remaining,
                    isAuthorized: limit.isAuthorized
                ) {
                    router.subscriptionLimit = nil
                    router.showPurchasesFromNewRouteGate(isAuthorized: limit.isAuthorized)
                } onCancel: {
                    router.subscriptionLimit = nil
                }
            }
            if let text = router.snackbarMessage {
                VStack {
                    Spacer()
                    DSSnackbar(text: text)
                        .padding(.horizontal, DSMetrics.screenPadX)
                        .padding(.bottom, bottomFeedbackPadding)
                }
            }
        }
    }

    private var newRouteGateAlertHost: some View {
        Color.clear
            .alert(
                router.newRouteGate?.title ?? "",
                isPresented: Binding(
                    get: { router.newRouteGate != nil },
                    set: { if !$0 { router.newRouteGate = nil } }
                ),
                presenting: router.newRouteGate
            ) { gate in
                switch gate {
                case .limitReached:
                    Button("Оформить подписку") {
                        router.showPurchasesFromNewRouteGate(isAuthorized: gate.isAuthorized)
                    }
                    Button("Отмена", role: .cancel) {}
                case .trial:
                    Button("Продолжить бесплатно") { router.openNewRouteForm() }
                    Button("Оформить подписку") {
                        router.showPurchasesFromNewRouteGate(isAuthorized: gate.isAuthorized)
                    }
                }
            } message: { gate in
                Text(gate.message)
            }
    }

    private func tabStack(_ tab: AppTab) -> some View {
        NavigationStack(path: router.pathBinding(for: tab)) {
            rootView(for: tab)
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    DSTabBar(
                        selection: Binding(
                            get: { router.selectedTab },
                            set: { router.selectTab($0) }
                        ),
                        onAdd: { router.startNewRoute() }
                    )
                    .padding(.bottom, 4)
                    .background {
                        GeometryReader { proxy in
                            Color.clear.preference(
                                key: VisibleTabBarHeight.self,
                                value: router.selectedTab == tab ? proxy.size.height : 0
                            )
                        }
                    }
                }
                // Root tabs have no inline keyboard. Sheet and pushed forms manage their own.
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .ignoresSafeArea(.keyboard, edges: .bottom)
                .navigationDestination(for: AppRoute.self) { route in
                    AppDestinationView(route: route)
                }
        }
    }

    @ViewBuilder
    private func rootView(for tab: AppTab) -> some View {
        switch tab {
        case .home: HomeView()
        case .salary: SalaryCalculationView()
        case .settings: SettingsView()
        case .profile: ProfileView()
        }
    }
}


private struct VisibleTabBarHeight: PreferenceKey {
    static let defaultValue: CGFloat = 0

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = max(value, nextValue())
    }
}

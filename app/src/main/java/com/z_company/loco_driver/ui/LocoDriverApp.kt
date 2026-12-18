package com.z_company.loco_driver.ui

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import io.sentry.kotlin.multiplatform.Sentry
import io.sentry.kotlin.multiplatform.protocol.Breadcrumb
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.z_company.route.ui.SubscriptionPeriodChangedDialog
import com.z_company.route.viewmodel.RouteActionsHelper
import com.z_company.route.viewmodel.SubscriptionNoticesViewModel
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.z_company.route.subscription.PaymentReturnChecker
import com.z_company.route.ui.PaymentAcceptedDialog
import com.z_company.core.ui.theme.Shapes
import com.z_company.core.ui.theme.custom.AppTypography
import com.z_company.domain.entities.route.Route
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance // Изменено: Добавлен импорт для luminance() — это метод Color, чтобы вычислить яркость цвета (0..1).
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.z_company.core.theme.ThemeManager
import com.z_company.core.theme.ThemeMode
import com.z_company.loco_driver.ui.navigation.RouterImpl
import com.z_company.loco_driver.ui.theme.LocoDriverTheme
import com.z_company.loco_driver.viewmodel.SharedRouteImportState
import com.z_company.route.R
import com.z_company.route.component.AppAlertDialog
import com.z_company.route.component.BottomNavigationBar
import com.z_company.route.navigation.FormRoute
import com.z_company.route.navigation.FormTrain
import com.z_company.route.navigation.HomeFeature
import com.z_company.route.navigation.HomeRoute
import com.z_company.route.navigation.ProfileRoute
import com.z_company.route.navigation.SalaryCalculationRoute
import com.z_company.route.navigation.SettingsScreenRoute
import com.z_company.route.navigation.UpdatePresentationBlockDestination
import com.z_company.route.navigation.homeGraph
import com.z_company.route.navigation.rememberShowPurchasesScreen
import com.z_company.route.ui.PaymentDialog
import androidx.activity.ComponentActivity // Изменено: Уже был, но подтверждено — нужен для доступа к window.
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun LocoDriverApp(
    appState: LocoDriverAppState,
    isShowUpdatePresentation: Boolean,
    pendingImportRoute: Route? = null,
    onConfirmImport: () -> Unit = {},
    onDismissImport: () -> Unit = {},
    pendingDu61Link: String? = null,
    onDismissDu61Link: () -> Unit = {},
    pendingSharedRouteImport: SharedRouteImportState? = null,
    onSaveSharedRouteImport: () -> Unit = {},
    onCancelSharedRouteImport: () -> Unit = {},
    pendingFormOpen: Boolean = false,
    onFormOpened: () -> Unit = {},
    pendingNavigateHome: Boolean = false,
    onNavigatedHome: () -> Unit = {},
    pendingNavigateProfile: Boolean = false,
    onNavigatedProfile: () -> Unit = {},
    pendingOpenFormWithId: String? = null,
    onFormOpenedWithId: () -> Unit = {},
    pendingOpenTrainWithId: Pair<String, String>? = null,
    onTrainOpenedWithId: () -> Unit = {}
) {
    var showDu61Archive by rememberSaveable { mutableStateOf(false) }
    var knownDu61Legs by remember { mutableStateOf(emptyList<com.z_company.domain.entities.setting.ServicePhase>()) }

    // Activity-scoped (вне NavHost) — один экземпляр на сессию приложения,
    // поэтому «Бонус начислен!» и «Подписка продлена» всплывают на любом
    // экране, а не только на экране Подписки.
    val subscriptionNoticesViewModel: SubscriptionNoticesViewModel = viewModel()
    val bonusAwardedDays by subscriptionNoticesViewModel.bonusAwardedDays.collectAsState()
    val subscriptionPeriodChange by subscriptionNoticesViewModel.periodChange.collectAsState()

    // «Платёж принят!» — при любом возврате из оплаты (кнопка «Назад»,
    // недавние, иконка, холодный старт после выгрузки), на любом экране.
    // ON_RESUME активности ловит и возврат из Robokassa SDK, и из браузера.
    val paymentReturnChecker: PaymentReturnChecker = koinInject()
    val paidUntil by paymentReturnChecker.paidUntil.collectAsState()
    val activityLifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(activityLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) paymentReturnChecker.onAppResumed()
        }
        activityLifecycle.addObserver(observer)
        onDispose { activityLifecycle.removeObserver(observer) }
    }

    val themeManager: ThemeManager = koinInject()
    val themeMode by themeManager.themeMode.collectAsState()
    val darkTheme = when (themeMode) {
        ThemeMode.MODE_SYSTEM -> isSystemInDarkTheme()
        ThemeMode.MODE_DARK -> true
        ThemeMode.MODE_LIGHT -> false
    }
    LocoDriverTheme(darkTheme = darkTheme) {
        val navController = rememberNavController()
        val scope = rememberCoroutineScope()
        val routeHelper: RouteActionsHelper = koinInject()

        // Переход на покупки — только для авторизованных (иначе в Профиль).
        val showPurchasesScreen = rememberShowPurchasesScreen(appState.router)

        // Диалоги проверки подписки (показываются до навигации на FormScreen)
        var showNeedSubscribeDialog by remember { mutableStateOf(false) }
        var showAlertSubscribeDialog by remember { mutableStateOf(false) }
        // Сколько маршрутов ещё можно создать бесплатно — для диалога пробного периода.
        var freeRoutesLeft by remember { mutableStateOf(0) }

        val onAddRouteClick = remember<() -> Unit>(navController, scope, routeHelper) {
            {
                scope.launch {
                    when (val decision = routeHelper.newRouteClick()) {
                        is RouteActionsHelper.NewRouteResult.NeedSubscribeDialog -> {
                            showNeedSubscribeDialog = true
                        }
                        is RouteActionsHelper.NewRouteResult.AlertSubscribeDialog -> {
                            freeRoutesLeft = decision.freeRoutesLeft
                            showAlertSubscribeDialog = true
                        }
                        is RouteActionsHelper.NewRouteResult.ShowNewRouteScreen -> {
                            // Сохраняет состояние вкладки для последующего возврата через нижнюю панель.
                            val startDest = navController.graph.findStartDestination()
                            navController.navigate(FormRoute.buildDetailsRoute(null, false)) {
                                popUpTo(startDest.id) { saveState = true }
                                launchSingleTop = true
                            }
                        }
                        is RouteActionsHelper.NewRouteResult.Error -> Unit
                    }
                }
            }
        }

        if (showNeedSubscribeDialog) {
            AppAlertDialog(
                onDismissRequest = { showNeedSubscribeDialog = false },
                title = "Бесплатный лимит исчерпан",
                text = "Для добавления новых маршрутов оформите подписку.",
                confirmText = "Оформить подписку",
                onConfirm = {
                    showNeedSubscribeDialog = false
                    showPurchasesScreen()
                },
                dismissText = "Отмена",
                onDismiss = { showNeedSubscribeDialog = false }
            )
        }

        if (showAlertSubscribeDialog) {
            AppAlertDialog(
                onDismissRequest = { showAlertSubscribeDialog = false },
                title = "Пробный период",
                text = "Осталось бесплатных маршрутов: $freeRoutesLeft из " +
                        "${RouteActionsHelper.FREE_ROUTES_LIMIT}. Оформите подписку для " +
                        "неограниченного использования или продолжите бесплатно.",
                confirmText = "Продолжить бесплатно",
                onConfirm = {
                    showAlertSubscribeDialog = false
                    navController.navigate(FormRoute.buildDetailsRoute(null, false)) {
                        launchSingleTop = true
                    }
                },
                dismissText = "Оформить подписку",
                onDismiss = {
                    showAlertSubscribeDialog = false
                    showPurchasesScreen()
                }
            )
        }

        LaunchedEffect(navController) {
            (appState.router as? RouterImpl)?.updateNavController(navController)
        }

        // Навигация из виджета → FormScreen (добавить маршрут)
        LaunchedEffect(pendingFormOpen) {
            if (pendingFormOpen) {
                navController.navigate(FormRoute.buildDetailsRoute(null, false)) {
                    launchSingleTop = true
                }
                onFormOpened()
            }
        }

        // Навигация из виджета → HomeScreen (по тапу на тело виджета)
        LaunchedEffect(pendingNavigateHome) {
            if (pendingNavigateHome) {
                navController.popBackStack(HomeRoute.route, inclusive = false)
                onNavigatedHome()
            }
        }

        // Deep link locodriver://profile → экран Профиль.
        // Тот же паттерн, что и клик по вкладке нижнего меню (BottomNavigationBar).
        LaunchedEffect(pendingNavigateProfile) {
            if (pendingNavigateProfile) {
                if (navController.currentDestination?.route != ProfileRoute.route) {
                    val startDest = navController.graph.findStartDestination()
                    navController.navigate(ProfileRoute.route) {
                        popUpTo(startDest.id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
                onNavigatedProfile()
            }
        }

        // Открытие FormRoute по публичной ссылке locodriver://share/{id},
        // либо переход из малого виджета на текущий маршрут
        LaunchedEffect(pendingOpenFormWithId) {
            val id = pendingOpenFormWithId
            if (!id.isNullOrBlank()) {
                navController.navigate(FormRoute.buildDetailsRoute(id, false)) {
                    launchSingleTop = true
                }
                onFormOpenedWithId()
            }
        }

        // Навигация из малого виджета (растянут по ширине) → раздел поезда
        LaunchedEffect(pendingOpenTrainWithId) {
            val pair = pendingOpenTrainWithId
            if (pair != null) {
                val (trainId, basicId) = pair
                navController.navigate(FormTrain.buildDetailsRoute(trainId, basicId)) {
                    launchSingleTop = true
                }
                onTrainOpenedWithId()
            }
        }

        val backgroundColor = MaterialTheme.colorScheme.background
        val surfaceColor = MaterialTheme.colorScheme.surface

        // Определяем, нужно ли показывать нижнее меню
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route
        LaunchedEffect(currentRoute) {
            // destination.route is the registered template. Keep only the screen name.
            val screen = currentRoute?.substringBefore('/')?.substringBefore('?')
            if (!screen.isNullOrBlank()) {
                Sentry.addBreadcrumb(Breadcrumb.info("navigation screen=$screen"))
            }
        }
        val localContext = LocalContext.current
        // Глобальную нижнюю навигацию показываем только на корневых вкладках.
        // На FormRoute её скрываем — там своя контекстная нижняя панель маршрута,
        // чтобы не было двух меню одновременно.
        val bottomBarRoutes = setOf(
            HomeRoute.route,
            SalaryCalculationRoute.route,
            SettingsScreenRoute.route,
            ProfileRoute.route
        )

        val showBottomBar = currentRoute in bottomBarRoutes &&
            !com.z_company.route.navigation.NestedScreenBarState.hideBottomMenu

        // Системную нав-полосу оставляем в цвете surface и на FormRoute —
        // под белой контекстной панелью маршрута.
        val surfaceNavBarRoutes = bottomBarRoutes + FormRoute.route + FormTrain.route

        val navBarColor = if (currentRoute in surfaceNavBarRoutes) {
            surfaceColor
        } else {
            backgroundColor
        }

        SideEffect {
            val window = (localContext as? ComponentActivity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val isLightBackground = backgroundColor.luminance() > 0.5f
            val isLightNavBar = navBarColor.luminance() > 0.5f
            insetsController.isAppearanceLightStatusBars = isLightBackground
            insetsController.isAppearanceLightNavigationBars = isLightNavBar
        }

        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backgroundColor)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    })
                }
        ) {
            val density = LocalDensity.current
            val navInsets = WindowInsets.navigationBars.asPaddingValues()
            val navHeight = navInsets.calculateBottomPadding()
            if (navHeight > 0.dp) {
                Box(
                    modifier = Modifier
                        .background(navBarColor)
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(navHeight)
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.background.copy(alpha = 0f), // Transparent, чтобы не перекрывать root-фон.
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.systemBars) // Изменено: Используем systemBars вместо отдельных paddings — охватывает все бары и cutouts для лучшей совместимости.
            ) {
                Scaffold(
                    bottomBar = {
                        if (showBottomBar) {
                            BottomNavigationBar(
                                navController = navController,
                                onAddClick = onAddRouteClick,
                            )
                        }
                    },
                ) { paddingValues ->
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.z_company.route.navigation.LocalOpenAccountProfile provides appState.router::showProfile,
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = HomeFeature.route,
                            modifier = Modifier.padding(paddingValues),
                            enterTransition = { fadeIn() },
                            exitTransition = { fadeOut() },
                        ) {
                            homeGraph(router = appState.router, onAddRouteClick = onAddRouteClick, onOpenDu61Archive = { legs ->
                                knownDu61Legs = legs
                                showDu61Archive = true
                            })
                        }
                    }
                }
            }

            // Презентация обновления — поверх всего
            if (isShowUpdatePresentation) {
                UpdatePresentationBlockDestination(router = appState.router)
            }

            // Диалог импорта маршрута из .zroute файла
            if (pendingImportRoute != null) {
                AppAlertDialog(
                    onDismissRequest = onDismissImport,
                    title = "Импорт маршрута",
                    text = "Импортировать маршрут от ${pendingImportRoute.basicData.timeStartWork?.let {
                        java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault()).format(java.util.Date(it))
                    } ?: "неизвестной даты"}?",
                    confirmText = "Импортировать",
                    onConfirm = onConfirmImport,
                    dismissText = "Отмена",
                    onDismiss = onDismissImport
                )
            }

            if (showDu61Archive || pendingDu61Link != null) {
                com.z_company.route.component.servicephase.Du61ArchiveScreen(
                    knownLegs = knownDu61Legs,
                    onDismiss = {
                        if (pendingDu61Link == null) showDu61Archive = false
                    },
                    incomingLink = pendingDu61Link,
                    onImportDismiss = {
                        showDu61Archive = true
                        onDismissDu61Link()
                    },
                )
            }

            pendingSharedRouteImport?.let { state ->
                SharedRoutesImportBottomSheet(
                    state = state,
                    onSave = onSaveSharedRouteImport,
                    onCancel = onCancelSharedRouteImport,
                )
            }

            // Диалог «Бонус начислен!» по реферальной программе — глобальный,
            // всплывает поверх любого экрана (тот же тёплый «подарочный» тон,
            // что и в PWA: #8a6200 на #ffedb2 — момент халявы, а не системное
            // уведомление).
            val bonusDays = bonusAwardedDays
            val periodChange = subscriptionPeriodChange
            val paidUntilValue = paidUntil
            if (paidUntilValue != null) {
                PaymentAcceptedDialog(
                    paidUntil = paidUntilValue,
                    onDismiss = { paymentReturnChecker.dismissPaidDialog() },
                )
            } else if (bonusDays != null) {
                PaymentDialog(
                    iconRes = R.drawable.card_giftcard_24px,
                    iconTone = Color(0xFF8A6200),
                    title = "Бонус начислен! 🎉",
                    body = "Вам добавлено $bonusDays дн. подписки по реферальной программе.",
                    onDismiss = { subscriptionNoticesViewModel.dismissBonusAwardedDialog() },
                    primaryLabel = "Ура!",
                    onPrimary = { subscriptionNoticesViewModel.dismissBonusAwardedDialog() },
                )
            } else if (periodChange != null) {
                // Срок вырос не за счёт бонуса и без «Платёж принят!» на
                // экране Подписки (автопродление, оплата на другой платформе).
                // Если пришло и то и другое — показываем по очереди.
                SubscriptionPeriodChangedDialog(
                    change = periodChange,
                    onDismiss = { subscriptionNoticesViewModel.dismissPeriodChangeDialog() },
                )
            }

        }
    }
}

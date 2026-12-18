package com.z_company.route.ui

import com.z_company.core.ui.snackbar.showAppNotice
import com.z_company.route.component.coachAnchor
import androidx.compose.ui.zIndex
import com.z_company.route.component.reorderStep
import com.z_company.route.component.detectReorderDrag
import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BasicTooltipBox
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.Badge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberBasicTooltipState
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.z_company.route.util.HomeUnitPrefs
import com.z_company.route.util.locomotivesInOrder
import com.z_company.route.util.trainsInOrder
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.z_company.core.ResultState
import com.z_company.core.ui.component.AsyncData
import com.z_company.core.ui.component.AsyncDataValue
import com.z_company.core.ui.component.toDp
import com.z_company.core.ui.snackbar.ISnackbarManager
import com.z_company.core.ui.theme.Shapes
import com.z_company.core.util.ConverterLongToTime
import com.z_company.core.util.DateAndTimeConverter
import com.z_company.core.util.MonthFullText.getMonthFullText
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.WorkScheduleProfile
import com.z_company.domain.entities.UtilForMonthOfYear.getNormaHoursInDate
import com.z_company.domain.entities.UtilForMonthOfYear.getPersonalNormaHours
import com.z_company.domain.entities.route.UtilsForEntities.getWorkTime
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.route.Passenger
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.Train
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.util.TimeCalculationContext
import com.z_company.domain.util.minus
import com.z_company.domain.util.toMoneyString
import com.z_company.loco_driver.ui.theme.LocalMashinistColors
import com.z_company.loco_driver.ui.theme.MashinistRadius
import com.z_company.route.R
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.z_company.route.component.servicephase.TrainMapScreen
import kotlin.math.abs
import kotlin.math.ceil
import android.net.Uri
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import com.z_company.route.component.AnimatedCounter
import com.z_company.route.component.AppBottomSheet
import com.z_company.route.component.BottomSheetAction
import com.z_company.route.component.ChipApp
import com.z_company.route.component.ItemHomeScreen
import com.z_company.route.component.LinearPagerIndicator
import com.z_company.route.component.PdfActionSheet
import com.z_company.route.component.PdfContentDialog
import com.z_company.route.component.RouteQuickViewSheet
import com.z_company.route.component.PullToSyncContainer
import com.z_company.route.viewmodel.PdfViewModel
import com.z_company.route.viewmodel.RouteActionsHelper
import com.z_company.route.viewmodel.home_view_model.HomeViewModel
import com.z_company.route.viewmodel.home_view_model.ItemState
import com.z_company.route.viewmodel.home_view_model.RestBlockType
import com.z_company.route.viewmodel.home_view_model.UpdateEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import java.util.Calendar

@SuppressLint(
    "CoroutineCreationDuringComposition",
    "FlowOperatorInvokedInComposition",
    "SuspiciousIndentation", "ConfigurationScreenWidthHeight"
)
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, ExperimentalMaterialApi::class
)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    uiState: ResultState<Unit>,
    listRouteState: List<ItemState>,
    onRouteClick: (String) -> Unit,
    makeCopyRoute: (String) -> Unit,
    onDeleteRoute: (Route) -> Unit,
    onSearchClick: () -> Unit,
    totalTime: Long,
    todayWorkTime: Long = 0L,
    isConsiderFutureRoute: Boolean = false,
    currentMonthOfYear: MonthOfYear?,
    monthList: List<Int>,
    yearList: List<Int>,
    selectYearAndMonth: (Pair<Int, Int>) -> Unit,
    minTimeRest: Long?,
    nightTimeState: ResultState<Long>?,
    singleLocomotiveTimeState: ResultState<Long>?,
    passengerTimeState: ResultState<Long>?,
    totalTimeWithHoliday: ResultState<Long>?,
    toBeCredited: ResultState<Double>? = null,
    currency: String = "₽",
    onSalaryClick: () -> Unit = {},
    calculationHomeRest: (Route?) -> Unit,
    homeRestValue: Long?,
    minHomeRestValue: Long? = null,
    calculationActualRest: (Route?) -> Unit = {},
    actualRestDuration: Long? = null,
    actualRestUntil: Long? = null,
    computeRoutePayment: (Route?) -> Unit = {},
    previewPaymentText: String? = null,
    offsetInMoscow: Long,
    timeCalculationContext: TimeCalculationContext? = null,
    syncRoute: (Route) -> Unit,
    shareRoute: (Route) -> Unit,
    updateEvent: SharedFlow<UpdateEvent>,
    completeUpdateRequested: () -> Unit,
    setFavoriteState: (Route) -> Unit,
    dateAndTimeConverter: DateAndTimeConverter?,
    extendedServicePhaseTime: ResultState<Long>?,
    longDistanceTrainsTime: ResultState<Long>?,
    heavyTrainsTime: ResultState<Long>?,
    onePersonOperationTime: ResultState<Long>?,
    currentRoute: Route?,
    currentRouteTimeWork: SharedFlow<Long>,
    nextFutureRoute: Route?,
    countdownToNextRoute: SharedFlow<Long>,
    onNewLocoClick: (basicId: String) -> Unit,
    onChangedLocoClick: (loco: Locomotive) -> Unit,
    onNewTrainClick: (basicId: String) -> Unit,
    onChangedTrainClick: (train: Train) -> Unit,
    onNewPassengerClick: (basicId: String) -> Unit,
    onChangedPassengerClick: (passenger: Passenger) -> Unit,
    onGoClicked: () -> Unit,
    onAllRouteClick: () -> Unit,
    onAddRouteClick: () -> Unit,
    isNextDeparture: () -> Boolean,
    saveTimeEvent: SharedFlow<String>,
    onCalendar: () -> Unit,
    /** Из карты поезда (открыта прямо с Главного): открыть настройки согласия на сохранение треков. */
    onConsentSettings: () -> Unit = {},
    onStatistics: () -> Unit = {},
    onBrakeCertificate: (com.z_company.domain.brake.BrakePrefill?) -> Unit = {},
    onBrakeHolding: (com.z_company.domain.brake.BrakePrefill?) -> Unit = {},
    normaHours: Int? = null,
    workScheduleProfile: WorkScheduleProfile = WorkScheduleProfile.standard(),
    unsyncedRoutesCount: Int = 0,
    hasActiveSubscription: Boolean = false,
    subscriptionEndTime: Long = 0L,
    freeRoutesUsedCount: Int = 0,
    onPurchasesClick: () -> Unit = {},
    isBackgroundSyncing: Boolean = false,
    isOffline: Boolean = false,
    onSyncClick: () -> Unit = {},
    showSyncDialog: Boolean = false,
    isSyncSuccess: Boolean = false,
    isSyncComplete: Boolean = false,
    syncType: com.z_company.route.viewmodel.SyncType? = null,
    syncUploadProgress: Map<String, com.z_company.route.viewmodel.SyncStepState> = emptyMap(),
    syncRouteErrors: List<String> = emptyList(),
    syncRoutesTotalAttempted: Int = 0,
    syncRoutesSavedCount: Int = 0,
    syncReportUserId: String? = null,
    isNetworkError: Boolean = false,
    isSessionExpired: Boolean = false,
    onResetSyncState: () -> Unit = {},
    onCancelSync: () -> Unit = {},
    isPullRefreshing: Boolean = false,
    onPullRefresh: () -> Unit = {},
    pullSyncMessage: String? = null,
    onPullSyncMessageShown: () -> Unit = {},
    onOpenDu61Archive: (List<com.z_company.domain.entities.setting.ServicePhase>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // Подсказки на месте включаются только после того, как пользователь увидел «Главную» (ONBOARDING_MATERIALS §2).
    val onboardingHints = com.z_company.route.component.rememberOnboardingHints()
    // Подсказка про плитку «Карта» - только тем, кто уже видел «Главную» раньше (новичка первым запуском не перегружаем).
    val homeSeenBefore = remember { onboardingHints.homeReached }
    val mapTileAnchor = com.z_company.route.component.rememberCoachAnchor()
    LaunchedEffect(Unit) { onboardingHints.markHomeReached() }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )

    val interactionSource = remember { MutableInteractionSource() }

    val snackbarHostState = remember { SnackbarHostState() }

    // Ручное скрытие карточки «Не синхронизировано маршрутов». Привязано к
    // текущему числу — если появятся новые несинхронизированные маршруты,
    // карточка покажется снова.
    var syncCardDismissed by remember(unsyncedRoutesCount) { mutableStateOf(false) }

    // Карточка «Подписка скоро закончится / закончилась». Логика состояний та же,
    // что на экране покупок (PurchasesScreen: PurchaseUi.Active/Expired).
    val subscriptionNotice = remember(subscriptionEndTime) {
        val now = System.currentTimeMillis()
        when {
            subscriptionEndTime == 0L -> null
            subscriptionEndTime > now -> {
                val daysLeft =
                    ceil((subscriptionEndTime - now).toDouble() / SUBSCRIPTION_DAY_MS).toLong()
                if (daysLeft <= SUBSCRIPTION_EXPIRING_SOON_DAYS) {
                    SubscriptionNotice.ExpiringSoon(daysLeft)
                } else null
            }

            else -> SubscriptionNotice.Expired
        }
    }
    // Ручное скрытие — до следующей смены состояния подписки (как у карточки синхронизации).
    var subscriptionCardDismissed by remember(subscriptionNotice) { mutableStateOf(false) }

    // Карточка «Бесплатный период» — подписки никогда не было, показываем индикатор
    // использования лимита в RouteActionsHelper.FREE_ROUTES_LIMIT бесплатных маршрутов.
    val freeRoutesLimit = RouteActionsHelper.FREE_ROUTES_LIMIT
    val showFreeTrialNotice = subscriptionEndTime == 0L
    // Ручное скрытие сбрасывается при новом маршруте (как у карточки синхронизации) —
    // счётчик поменялся, стоит показать актуальный индикатор ещё раз.
    var freeTrialCardDismissed by remember(freeRoutesUsedCount) { mutableStateOf(false) }

    val snackbarManager: ISnackbarManager = koinInject()
    val pdfViewModel: PdfViewModel = koinInject()
    val sharedPreferences: SharedPreferencesRepositories = koinInject()

    val savedCurrentRouteBlockOrder = remember {
        sharedPreferences.getCurrentRouteBlockOrder()
            ?.takeIf(::isValidCurrentRouteBlockOrder)
    }
    val currentRouteBlockOrder = remember {
        mutableStateListOf<String>().apply {
            addAll(savedCurrentRouteBlockOrder ?: defaultCurrentRouteBlockOrder(currentRoute))
        }
    }
    var hasCustomCurrentRouteBlockOrder by remember {
        mutableStateOf(savedCurrentRouteBlockOrder != null)
    }
    var isCurrentRouteReorderMode by remember { mutableStateOf(false) }
    var draggedCurrentRouteBlock by remember { mutableStateOf<String?>(null) }
    // Смещение перетаскиваемой плитки и ширины плиток — для перестановки без прыжков.
    var currentRouteDragOffset by remember { mutableStateOf(0f) }
    val currentRouteTileWidths = remember { mutableMapOf<String, Int>() }
    var currentRouteBoundsInWindow by remember {
        mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    }
    var homeContentPositionInWindow by remember { mutableStateOf(Offset.Zero) }
    val currentRouteListState = rememberLazyListState()
    val reorderWiggleAngle = remember { Animatable(0f) }

    LaunchedEffect(isCurrentRouteReorderMode) {
        if (!isCurrentRouteReorderMode) {
            reorderWiggleAngle.snapTo(0f)
        } else {
            while (true) {
                reorderWiggleAngle.animateTo(1.2f, tween(durationMillis = 110))
                reorderWiggleAngle.animateTo(-1.2f, tween(durationMillis = 110))
            }
        }
    }

    LaunchedEffect(
        currentRoute?.basicData?.id,
        currentRoute?.locomotives?.size,
        currentRoute?.trains?.size,
        currentRoute?.passengers?.size,
    ) {
        if (!hasCustomCurrentRouteBlockOrder) {
            currentRouteBlockOrder.clear()
            currentRouteBlockOrder.addAll(defaultCurrentRouteBlockOrder(currentRoute))
        }
    }

    var showPdfDialog by remember { mutableStateOf(false) }
    var pdfUri by remember { mutableStateOf<Uri?>(null) }
    val isPdfGenerating by pdfViewModel.isGenerating.collectAsState()
    val pdfError by pdfViewModel.errorMessage.collectAsState()

    LaunchedEffect(Unit) {
        pdfViewModel.pdfReady.collect { uri ->
            pdfUri = uri
        }
    }

    LaunchedEffect(pdfError) {
        pdfError?.let { snackbarHostState.showAppNotice(it) }
    }

    LaunchedEffect(Unit) {
        snackbarManager.events
            .flowWithLifecycle(lifecycle)
            .collect { event ->
                // Сохраняем последовательность для сообщений с пользовательскими действиями.
                val result = snackbarHostState.showAppNotice(
                    message = event.message,
                    actionLabel = event.actionLabel,
                    duration = event.duration
                )
                if (result == SnackbarResult.ActionPerformed) {
                    event.onAction?.let { onAction ->
                        launch {
                            try {
                                onAction()
                            } catch (_: Exception) { /* optional logging */
                            }
                        }
                    }
                }
            }
    }

    val widthScreen = LocalConfiguration.current.screenWidthDp

    LaunchedEffect(Unit) {
        scope.launch {
            updateEvent.flowWithLifecycle(lifecycle).collect { event ->
                when (event) {
                    UpdateEvent.UpdateCompleted -> {
                        val result = snackbarHostState
                            .showAppNotice(
                                message = "Обновление загружено",
                                actionLabel = "Установить"
                            )
                        if (result == SnackbarResult.ActionPerformed) {
                            completeUpdateRequested()
                        }
                    }
                }
            }
        }
    }

    var isShowDialogConfirmRemoveRoute by remember { mutableStateOf(false) }
    // Плитка «Карта» без поезда: карта с текущим положением (TrainMapScreen, состояние 1) и выбором плеча прямо на карте, без записи данных.
    val autoRecordForMap: com.z_company.route.autorecord.AutoRecordManager = koinInject()
    val trackRepoForMap: com.z_company.domain.track.TrackRepository = koinInject()
    var showBareMap by rememberSaveable { mutableStateOf(false) }
    var profileOnly by rememberSaveable { mutableStateOf(false) }
    // Плитка «Карта» с поездом: карта поезда открывается сразу поверх Главного (без формы «Поезд»).
    var mapTrainId by rememberSaveable { mutableStateOf<String?>(null) }
    var mapBasicId by rememberSaveable { mutableStateOf("") }
    mapTrainId?.let { id ->
        HomeTrainMap(
            trainId = id, basicId = mapBasicId,
            routeTrains = currentRoute?.trains.orEmpty(),
            profileWorkPeriod = currentRoute?.basicData?.let { com.z_company.route.component.servicephase.ProfileWorkPeriod(it.id, it.timeEndWork) },
            onSelectTrain = { t -> mapBasicId = t.basicId; mapTrainId = t.trainId },
            onConsentSettings = onConsentSettings,
            onDismiss = { mapTrainId = null },
            profileOnly = profileOnly,
        )
    }
    if (showBareMap) {
        val mapContext = LocalContext.current
        // Кнопка записи на карте без поезда: цель определяется при включении (текущий/последний поезд, иначе создаётся).
        val bareAutoManager: com.z_company.route.autorecord.AutoRecordManager = org.koin.compose.koinInject()
        val bareAutoState by bareAutoManager.state.collectAsState()
        val bareToggle = com.z_company.route.autorecord.rememberAutoRecordToggle(
            bareAutoManager,
            resolveTarget = { bareAutoManager.resolveRecordTarget(null) },
        )
        // Плечо на карте без поезда: выбирается прямо на карте (TrainMapLeg.kt), хранится среди общих плеч; сам выбор
        // относится только к карте (поезду его приписать нечего) и запоминается между её открытиями — с 11.12.2026 карта
        // открывается с запомненным плечом, только пока поезд в его пределах, иначе предлагает выбрать участок перегона
        // (§6.9, «Выбор участка на карте»).
        val legVm: com.z_company.route.viewmodel.TrainMapLegViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
        val legPhase by legVm.selected.collectAsState()
        val legPhases by legVm.phases.collectAsState()
        val legStationNames by legVm.stationNames.collectAsState()
        val legCountry by legVm.country.collectAsState()
        val legSection by legVm.openSection.collectAsState()
        val legFactPreferred by legVm.factPreferred.collectAsState()
        val railVm: com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
        val sectionRepo: com.z_company.repository.remote_rest.tracks.SectionProfileRepository = org.koin.compose.koinInject()
        TrainMapScreen(
            missingStation = { null },
            legStops = remember(legPhase) { legPhase?.let(com.z_company.domain.util.TrainMapRoute::stops).orEmpty() },
            loadRailLine = { railVm.railLine(it) },
            loadPlannedRailLine = { points ->
                val phase = legPhase
                if (phase == null) railVm.railLine(points)
                else railVm.plannedRailLine(sectionRepo, phase.departureStation, phase.arrivalStation, points)
            },
            // Промежуточные станции вдоль построенной линии маршрута - и на карте без поезда (§6.9, как в HomeTrainMap).
            fillLegStations = { departure, arrival, country, points -> railVm.stationsAlong(departure, arrival, country, points) },
            currentFix = { com.z_company.route.util.DeviceLocation.currentFix(mapContext.applicationContext) },
            autoRecording = bareAutoState.enabled,
            onToggleRecording = bareToggle,
            // showBareMap сохраняется: после «Готово» в настройках согласия возвращаемся на карту.
            onOpenConsentSettings = { onConsentSettings() },
            onDismiss = { showBareMap = false },
            profileOnly = profileOnly,
            title = "Карта",
            profileWorkPeriod = currentRoute?.basicData?.let {
                com.z_company.route.component.servicephase.ProfileWorkPeriod(it.id, it.timeEndWork)
            },
            leg = com.z_company.route.component.servicephase.mapLegContext(
                title = legPhase?.let { "${it.departureStation} — ${it.arrivalStation}" },
                phase = legPhase,
                country = legCountry,
                // Крайние станции — и у плеча без геоданных: профиль знает, что плечо выбрано, пока определяются его станции.
                endNames = legPhase?.let { it.departureStation to it.arrivalStation },
                picker = com.z_company.route.component.servicephase.LegPicker(
                    phases = { legPhases },
                    stationList = { legStationNames },
                    pick = { legVm.select(it) },
                    save = { p, createReverse -> legVm.save(p, createReverse) },
                    addStationNames = { legVm.addStationNames(it) },
                    pickerTitle = "Плечо на карте",
                    pickSection = { id, leg -> legVm.showSection(id, leg) },
                    // «По факту» в шторке: выбор участка и плеча снят, вопросы о участке подавлены (17.12.2026).
                    clearSection = { legVm.useFact() },
                ),
            ),
            // Участок, выбранный на этом перегоне раньше (восстановлен, только пока поезд в его пределах), держит и плечо карты.
            chosenSectionId = legSection,
            chosenSectionHoldsLeg = legSection != null,
            factPreferred = legFactPreferred,
        )
    }
    var copyRouteId by remember { mutableStateOf<String?>(null) }
    // Шторка подтверждения перехода на официальный сайт (клик по логотипу «Машинист»)
    var showSiteConfirmSheet by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    // Тип шторки со списком единиц текущего маршрута (loco/train/passenger), null — скрыта
    var unitsSheetType by remember { mutableStateOf<String?>(null) }
    val unitsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // «Всегда открывать последний» по типу плитки (loco/train/passenger): тап по плитке сразу
    // открывает последний элемент, список — по бейджу-счётчику.
    val unitsContext = LocalContext.current
    val alwaysOpenLastUnit = remember {
        mutableStateMapOf<String, Boolean>().apply {
            HomeUnitPrefs.types.forEach { put(it, HomeUnitPrefs.get(unitsContext, it)) }
        }
    }

    // ItemState (а не только Route) — чтобы в быстром просмотре показать доплатные
    // признаки, вычисленные на уровне списка.
    var itemForPreview by remember {
        mutableStateOf<ItemState?>(null)
    }

    var routeForRemove by remember {
        mutableStateOf<Route?>(null)
    }

    var showContextDialog by remember {
        mutableStateOf(false)
    }

    val currentRouteWorkTime by remember(lifecycle) {
        currentRouteTimeWork
            .flowWithLifecycle(lifecycle)
            .map { ConverterLongToTime.getTimeInStringFormat(it) }
    }.collectAsState(initial = "")

    val countdownText by remember(lifecycle) {
        countdownToNextRoute
            .flowWithLifecycle(lifecycle)
            .map { ConverterLongToTime.getTimeInStringFormat(it) }
    }.collectAsState(initial = "")

    LaunchedEffect(saveTimeEvent) {
        saveTimeEvent.collectLatest {
            scope.launch {
                snackbarHostState.showAppNotice(it)
            }
        }
    }

    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.refreshTimer()
        }
    }

    if (showPdfDialog) {
        val routes = listRouteState.map { it.route }
        val monthLabel = currentMonthOfYear?.let { "${getMonthFullText(it.month)} ${it.year}" } ?: ""
        PdfContentDialog(
            onDismiss = { showPdfDialog = false },
            onGenerate = { sections ->
                showPdfDialog = false
                pdfViewModel.generateAndShare(sections, routes, monthLabel, currentMonthOfYear?.days ?: emptyList())
            }
        )
    }

    pdfUri?.let { uri ->
        PdfActionSheet(
            uri = uri,
            onDismiss = { pdfUri = null }
        )
    }

    // Диалог синхронизации
    SyncProgressDialog(
        showDialog = showSyncDialog,
        isSyncSuccess = isSyncSuccess,
        isSyncComplete = isSyncComplete,
        syncType = syncType,
        progressMap = syncUploadProgress,
        syncRouteErrors = syncRouteErrors,
        syncRoutesTotalAttempted = syncRoutesTotalAttempted,
        syncRoutesSavedCount = syncRoutesSavedCount,
        userId = syncReportUserId,
        isNetworkError = isNetworkError,
        isSessionExpired = isSessionExpired,
        showPercentageProgress = true,
        onCancel = onCancelSync,
        onDismiss = onResetSyncState
    )

    // Быстрый просмотр маршрута при LongClick (Android ModalBottomSheet).
    // Спецификация: route-quick-view-android.md + SCREEN_SPECS.md.
    if (showContextDialog) {
        itemForPreview?.let { item ->
            val route = item.route
            LaunchedEffect(route.basicData.id) {
                calculationHomeRest(route)
                calculationActualRest(route)
                computeRoutePayment(route)
            }
            RouteQuickViewSheet(
                route = route,
                shiftPaymentText = previewPaymentText,
                isHeavyTrains = item.isHeavyTrains,
                isLongCompositionTrain = item.isLongCompositionTrain,
                isExtendedServicePhaseTrains = item.isExtendedServicePhaseTrains,
                dateAndTimeConverter = dateAndTimeConverter,
                minTimeRest = minTimeRest,
                homeRest = homeRestValue,
                minHomeRest = minHomeRestValue,
                actualRestDuration = actualRestDuration,
                actualRestUntil = actualRestUntil,
                onDismiss = { showContextDialog = false },
                onOpen = { id ->
                    showContextDialog = false
                    onRouteClick(id)
                },
                onToggleFavorite = { setFavoriteState(it) },
                onShare = {
                    // Закрываем шторку, чтобы snackbar с результатом/ошибкой
                    // не оказался под ней.
                    showContextDialog = false
                    shareRoute(it)
                },
                onCopy = { id ->
                    showContextDialog = false
                    copyRouteId = id
                },
                onSync = {
                    // Закрываем шторку, чтобы snackbar (успех/ошибка/подписка/
                    // авторизация) не оказался под ней.
                    showContextDialog = false
                    syncRoute(it)
                },
                onRequestDelete = { r ->
                    showContextDialog = false
                    routeForRemove = r
                    isShowDialogConfirmRemoveRoute = true
                },
            )
        }
    }

    var showMonthSheetVisible by remember {
        mutableStateOf(false)
    }

    val monthSheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true
    )

    if (showMonthSheetVisible) {
        currentMonthOfYear?.let { current ->
            ModalBottomSheet(
                onDismissRequest = { showMonthSheetVisible = false },
                sheetState = monthSheetState,
                containerColor = MaterialTheme.colorScheme.surface,
                // tonalElevation=0, иначе Material накладывает surfaceTint (=Success, зелёный)
                // и белая шторка становится мятной.
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Text(
                        text = "Выберите месяц и год",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 24.dp)
                    )

                    var selectedMonth by remember { mutableIntStateOf(current.month) }

                    var selectedYear by remember { mutableIntStateOf(current.year) }

                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        monthList.forEach { m ->
                            val selected = selectedMonth == m
                            ChipApp(
                                selected = selected,
                                onClick = { selectedMonth = m },
                                label = getMonthFullText(m)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        yearList.forEach { y ->
                            val selected = selectedYear == y
                            ChipApp(
                                selected = selected,
                                onClick = { selectedYear = y },
                                label = "$y"
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = {
                            selectYearAndMonth(selectedYear to selectedMonth)
                            showMonthSheetVisible = false

                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = Shapes.medium,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        )
                    ) {
                        Text(
                            text = "Применить",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )

                    }
                    Spacer(modifier = Modifier.height(24.dp))

                }

            }
        }
    }

    // Шторка со списком единиц текущего маршрута (несколько локо/поездов/пассажиров)
    if (unitsSheetType != null) {
        currentRoute?.let { route ->
            ModalBottomSheet(
                onDismissRequest = { unitsSheetType = null },
                sheetState = unitsSheetState,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val titleText = when (unitsSheetType) {
                        "loco" -> "Локомотивы · ${route.locomotives.size}"
                        "train" -> "Поезда · ${route.trains.size}"
                        else -> "Пассажиром · ${route.passengers.size}"
                    }
                    val addText = when (unitsSheetType) {
                        "loco" -> "Добавить локомотив"
                        "train" -> "Добавить поезд"
                        else -> "Добавить пассажиром"
                    }
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                    )
                    when (unitsSheetType) {
                        "loco" -> route.locomotivesInOrder().forEachIndexed { index, loco ->
                            UnitSheetRow(R.drawable.ic_card_locomotive_ref, locomotiveName(loco, index + 1)) {
                                unitsSheetType = null; onChangedLocoClick(loco)
                            }
                        }
                        "train" -> route.trainsInOrder().forEach { train ->
                            val first = train.stations.firstOrNull()?.stationName
                            val last = if (train.stations.size > 1) train.stations.last().stationName else null
                            UnitSheetRow(R.drawable.ic_card_train_ref, routeUnitFullName(train.number, train.servicePhase, first, last)) {
                                unitsSheetType = null; onChangedTrainClick(train)
                            }
                        }
                        else -> route.passengers.forEach { p ->
                            UnitSheetRow(R.drawable.ic_card_passenger_ref, routeUnitFullName(p.trainNumber, null, p.stationDeparture, p.stationArrival)) {
                                unitsSheetType = null; onChangedPassengerClick(p)
                            }
                        }
                    }
                    UnitSheetAddButton(addText) {
                        val type = unitsSheetType
                        unitsSheetType = null
                        when (type) {
                            "loco" -> onNewLocoClick(route.basicData.id)
                            "train" -> onNewTrainClick(route.basicData.id)
                            else -> onNewPassengerClick(route.basicData.id)
                        }
                    }
                    unitsSheetType?.let { sheetType ->
                        val checked = alwaysOpenLastUnit[sheetType] == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                                .clickable {
                                    alwaysOpenLastUnit[sheetType] = !checked
                                    HomeUnitPrefs.set(unitsContext, sheetType, !checked)
                                }
                                .padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                            Column {
                                Text(
                                    text = "Всегда открывать последний",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (isShowDialogConfirmRemoveRoute) {
        AppBottomSheet(
            onDismissRequest = { isShowDialogConfirmRemoveRoute = false },
            sheetState = sheetState,
            headerContent = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Удалить маршрут?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "от ${dateAndTimeConverter?.getDateMiniAndTime(value = routeForRemove?.basicData?.timeStartWork) ?: ""}",
                        fontFamily = com.z_company.core.ui.theme.MonoFont,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            },
            contentAfterHeader = com.z_company.route.component.rememberTrackDeleteNote(
                routeForRemove?.trains?.map { it.trainId }.orEmpty()
            ),
            actions = listOf(
                BottomSheetAction(text = "Да, удалить") {
                    routeForRemove?.let {
                        onDeleteRoute(it)
                    }
                }
            )
        )
    }

    // Шторка подтверждения создания копии маршрута
    copyRouteId?.let { id ->
        AppBottomSheet(
            onDismissRequest = { copyRouteId = null },
            sheetState = sheetState,
            headerContent = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Создать копию маршрута?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "\nОткроется редактирование копии — исходный маршрут не изменится.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            },
            actions = listOf(
                BottomSheetAction(text = "Создать копию") { makeCopyRoute(id) }
            )
        )
    }

    // Шторка подтверждения перехода на официальный сайт приложения
    if (showSiteConfirmSheet) {
        AppBottomSheet(
            onDismissRequest = { showSiteConfirmSheet = false },
            sheetState = sheetState,
            headerContent = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Перейти на сайт?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Будет выполнен переход на официальный сайт приложения locodriver.ru",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp, start = 8.dp, end = 8.dp)
                    )
                }
            },
            actions = listOf(
                BottomSheetAction(text = "Перейти") {
                    uriHandler.openUri("https://locodriver.ru")
                }
            )
        )
    }

    val lightBrushMain = Brush.linearGradient(
        1f to MaterialTheme.colorScheme.surface,
        1f to MaterialTheme.colorScheme.surface,
        start = Offset.Zero,
        end = Offset.Infinite
    )

    val darkBrushMain = Brush.linearGradient(
        1f to MaterialTheme.colorScheme.surface,
        1f to MaterialTheme.colorScheme.surface,
        start = Offset.Zero,
        end = Offset.Infinite
    )

    val brushMain = if (isSystemInDarkTheme()) darkBrushMain else lightBrushMain

    Scaffold(
        modifier = Modifier
            .onGloballyPositioned { homeContentPositionInWindow = it.positionInWindow() }
            .pointerInput(isCurrentRouteReorderMode, currentRouteBoundsInWindow) {
                if (isCurrentRouteReorderMode) {
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        val positionInWindow = homeContentPositionInWindow + down.position
                        if (currentRouteBoundsInWindow?.contains(positionInWindow) != true) {
                            down.consume()
                            draggedCurrentRouteBlock = null
                            isCurrentRouteReorderMode = false
                        }
                    }
                }
            },
        topBar = {
            val textMonth = currentMonthOfYear?.month?.let {
                getMonthFullText(it)
            } ?: "загрузка"
            val yearText = currentMonthOfYear?.year?.toString() ?: ""

            Column(modifier = Modifier.background(MaterialTheme.colorScheme.background)) {
                // Верхняя строка: «М» логотип + «Машинист» + иконки
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent
                    ),
                    title = {
                        Row(
                            modifier = Modifier
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                                .clickable { showSiteConfirmSheet = true }
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "М",
                                style = MaterialTheme.typography.headlineLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                modifier = Modifier.padding(start = 8.dp),
                                text = "Машинист",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    actions = {
                        // Красный индикатор: фоновая синхронизация не достучалась до сервера.
                        if (isOffline) {
                            IconButton(onClick = {
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showAppNotice("Нет связи с сервером")
                                }
                            }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_offline_24px),
                                    contentDescription = "Нет связи с сервером",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        IconButton(onClick = onSearchClick) {
                            Icon(
                                painter = painterResource(R.drawable.search_24px),
                                contentDescription = "Поиск",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                )
                // Заголовок месяца выровнен по общему внешнему полю контента +
                // стрелки переключения месяца.
                val monthYearListState by viewModel.monthYearList.collectAsState()
                val currentIndex = currentMonthOfYear?.let { cur ->
                    monthYearListState.indexOfFirst { it.first == cur.year && it.second == cur.month }
                } ?: -1
                val hasPrevMonth = currentIndex > 0
                val hasNextMonth = currentIndex in 0 until monthYearListState.lastIndex

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .clickable { showMonthSheetVisible = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text(
                            text = textMonth,
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (yearText.isNotEmpty()) {
                            Text(
                                modifier = Modifier.padding(start = 6.dp),
                                text = yearText,
                                style = MaterialTheme.typography.headlineLarge.copy(
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            monthYearListState.getOrNull(currentIndex - 1)?.let { selectYearAndMonth(it) }
                        },
                        enabled = hasPrevMonth,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.keyboard_arrow_left_24px),
                            contentDescription = "Предыдущий месяц",
                            tint = if (hasPrevMonth) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                        )
                    }
                    IconButton(
                        onClick = {
                            monthYearListState.getOrNull(currentIndex + 1)?.let { selectYearAndMonth(it) }
                        },
                        enabled = hasNextMonth,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.keyboard_arrow_right_24px),
                            contentDescription = "Следующий месяц",
                            tint = if (hasNextMonth) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        val pagerState = rememberPagerState(pageCount = { 3 })
        PullToSyncContainer(
            isRefreshing = isPullRefreshing,
            onRefresh = onPullRefresh,
            message = pullSyncMessage,
            onMessageShown = onPullSyncMessageShown,
            modifier = Modifier.padding(padding),
        ) {
            AsyncData(resultState = uiState) {
                LazyColumn(
                Modifier
                    .fillMaxSize()
                    .testTag("home_lazy_column"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(32.dp)
            ) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Top
                    ) {
                        // Hero «ОТРАБОТАНО» + число + чип — фиксирован НАД свайп-карточкой
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "ОТРАБОТАНО",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                when (val paymentState = toBeCredited) {
                                    is ResultState.Success -> Text(
                                        text = paymentState.data.toMoneyString(currency),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    is ResultState.Error -> Text(
                                        text = "—",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    else -> Text(
                                        text = "считаем деньги",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            AsyncDataValue(resultState = totalTimeWithHoliday) { time ->
                                val chipText: String? = currentMonthOfYear?.let { month ->
                        val normaHoursInMonth = normaHours ?: month.getPersonalNormaHours(workScheduleProfile)
                                    if (normaHoursInMonth > 0) {
                                        val normaMillis = normaHoursInMonth.toLong() * 3_600_000L
                                        val diff = totalTime - normaMillis
                                        val isOvertime = diff >= 0
                                        val remainingMillis = if (isOvertime) diff else -diff
                                        val timeStr = viewModel.convertTimeToStringFormat(remainingMillis)
                                        if (isOvertime) "сверх $timeStr" else "еще $timeStr"
                                    } else null
                                }
                                val breakdown = if (totalTime != time) {
                                    val diffMs = time.minus(totalTime)
                                    " (${viewModel.convertTimeToStringFormat(totalTime)} + ${viewModel.convertTimeToStringFormat(diffMs)})"
                                } else null
                                com.z_company.route.component.WorkedTimeHeader(
                                    time = viewModel.convertTimeToStringFormat(time),
                                    breakdownText = breakdown,
                                    chipText = chipText,
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                        HorizontalPager(
                            // Тап по верхней плашке с прогресс-барами → экран «Статистика»
                            modifier = Modifier
                                .animateItem()
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    onClick = onStatistics,
                                ),
                            state = pagerState,
                            // Все страницы содержат по три строки, поэтому
                            // высота пейджера остаётся постоянной при свайпе.
                            verticalAlignment = Alignment.Top
                        ) { page ->
                            when (page) {
                                0 -> {
                                    MainInfo(
                                        totalTime = totalTime,
                                        todayWorkTime = todayWorkTime,
                                        isConsiderFutureRoute = isConsiderFutureRoute,
                                        convertTimeToString = viewModel::convertTimeToStringFormat,
                                        totalTimeWithHoliday = totalTimeWithHoliday,
                                        currentMonthOfYear = currentMonthOfYear,
                                        dateAndTimeConverter = dateAndTimeConverter,
                                        brush = brushMain,
                                        normaHours = normaHours,
                                        workScheduleProfile = workScheduleProfile,
                                    )
                                }

                                1 -> {
                                    DetailWorkTimeCard(
                                        totalTime = totalTime,
                                        convertTimeToString = viewModel::convertTimeToStringFormat,
                                        brush = brushMain,
                                        totalTimeWithHoliday = totalTimeWithHoliday,
                                        passengerTimeState = passengerTimeState,
                                        singleLocomotiveTimeState = singleLocomotiveTimeState,
                                        nightTimeState = nightTimeState
                                    )
                                }

                                2 -> {
                                    DetailTrainCard(
                                        totalTime = totalTime,
                                        convertTimeToString = viewModel::convertTimeToStringFormat,
                                        brush = brushMain,
                                        totalTimeWithHoliday = totalTimeWithHoliday,
                                        extendedServicePhaseTime = extendedServicePhaseTime,
                                        longDistanceTrainsTime = longDistanceTrainsTime,
                                        heavyTrainsTime = heavyTrainsTime,
                                        onePersonOperationTime = onePersonOperationTime
                                    )
                                }
                            }
                        }
                        LinearPagerIndicator(
                            modifier = Modifier
                                .animateItem(),
                            state = pagerState
                        )
                        // Информационные карточки («Подписка заканчивается»,
                        // «Не синхронизировано маршрутов»). Если актуальна больше
                        // одной — показываем каруселью, чтобы не растягивать экран.
                        val notices = buildList {
                            if (subscriptionNotice != null && !subscriptionCardDismissed) {
                                add(HomeNoticeType.Subscription)
                            }
                            if (showFreeTrialNotice && !freeTrialCardDismissed) {
                                add(HomeNoticeType.FreeTrial)
                            }
                            if (hasActiveSubscription && unsyncedRoutesCount > 2 && !syncCardDismissed) {
                                add(HomeNoticeType.UnsyncedRoutes)
                            }
                        }
                        AnimatedVisibility(visible = notices.isNotEmpty()) {
                            HomeNoticeCarousel(
                                notices = notices,
                                subscriptionNotice = subscriptionNotice,
                                subscriptionEndTime = subscriptionEndTime,
                                dateAndTimeConverter = dateAndTimeConverter,
                                unsyncedRoutesCount = unsyncedRoutesCount,
                                freeRoutesUsedCount = freeRoutesUsedCount,
                                freeRoutesLimit = freeRoutesLimit,
                                onSubscriptionDismiss = { subscriptionCardDismissed = true },
                                onPurchasesClick = onPurchasesClick,
                                onSyncDismiss = { syncCardDismissed = true },
                                onSyncClick = onSyncClick,
                                onFreeTrialDismiss = { freeTrialCardDismissed = true },
                            )
                        }
                    }
                }

                currentRoute?.let { route ->
                    item {
                        var maxHeightBox by remember { mutableIntStateOf(widthScreen / 3) }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem()
                                .onGloballyPositioned {
                                    currentRouteBoundsInWindow = it.boundsInWindow()
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable(enabled = !isCurrentRouteReorderMode) {
                                            onRouteClick(route.basicData.id)
                                        },
                                    text = "ТЕКУЩИЙ МАРШРУТ",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                // Кнопка «АВТО» (SCREEN_SPECS §6.2 п.6а): индикатор + переключатель
                                val autoManager: com.z_company.route.autorecord.AutoRecordManager =
                                    org.koin.compose.koinInject()
                                val autoState by autoManager.state.collectAsState()
                                com.z_company.route.autorecord.AutoRecordChip(
                                    state = autoState,
                                    onToggle = com.z_company.route.autorecord.rememberAutoRecordToggle(autoManager),
                                )
                            }
                            val noticeManager: com.z_company.route.autorecord.AutoRecordManager =
                                org.koin.compose.koinInject()
                            val noticeState by noticeManager.state.collectAsState()
                            val autoGnss by noticeManager.gnssQuality.collectAsState()
                            com.z_company.route.autorecord.AutoGnssNotice(
                                autoEnabled = noticeState.enabled,
                                quality = autoGnss,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                            LazyRow(
                                modifier = Modifier.padding(top = 12.dp),
                                state = currentRouteListState,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                currentRouteBlockOrder.forEachIndexed { idx, type ->
                                    item(key = type) {
                                        val haptics = LocalHapticFeedback.current
                                        val density = LocalDensity.current
                                        val autoScrollEdgePx = with(density) { 36.dp.toPx() }
                                        val autoScrollStepPx = with(density) { 18.dp.toPx() }
                                        val tileGapPx = with(density) { 12.dp.toPx() }
                                        val bringIntoViewRequester = remember { BringIntoViewRequester() }
                                        val edgePadding = when (idx) {
                                            0 -> Modifier.padding(start = 8.dp)
                                            currentRouteBlockOrder.lastIndex -> Modifier.padding(end = 12.dp)
                                            else -> Modifier
                                        }
                                        val isDraggedTile = draggedCurrentRouteBlock == type
                                        // Плитка едет за пальцем; соседи меняются местами, когда она заходит на
                                        // половину соседа, смещение компенсируется на его ширину — без «прыжков».
                                        // Ключ pointerInput — только type: смена режима посреди жеста не рвёт его.
                                        val reorderModifier = edgePadding
                                            .then(if (isDraggedTile) Modifier.zIndex(1f) else Modifier.animateItem())
                                            .bringIntoViewRequester(bringIntoViewRequester)
                                            .onSizeChanged { currentRouteTileWidths[type] = it.width }
                                            .graphicsLayer {
                                                rotationZ = if (isCurrentRouteReorderMode && !isDraggedTile) {
                                                    reorderWiggleAngle.value * if (idx % 2 == 0) 1f else -1f
                                                } else 0f
                                                if (isDraggedTile) {
                                                    scaleX = 1.04f
                                                    scaleY = 1.04f
                                                    translationX = currentRouteDragOffset
                                                }
                                            }
                                            .pointerInput(type) {
                                                detectReorderDrag(
                                                    immediate = { isCurrentRouteReorderMode },
                                                    onStart = {
                                                        isCurrentRouteReorderMode = true
                                                        draggedCurrentRouteBlock = type
                                                        currentRouteDragOffset = 0f
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    },
                                                    onDrag = { change, delta ->
                                                        val before = currentRouteBlockOrder.indexOf(type)
                                                        val order = currentRouteBlockOrder.toMutableList()
                                                        currentRouteDragOffset = reorderStep(
                                                            order, type, currentRouteDragOffset + delta.x,
                                                            currentRouteTileWidths, gap = tileGapPx,
                                                        )
                                                        if (order.indexOf(type) != before) {
                                                            currentRouteBlockOrder.clear()
                                                            currentRouteBlockOrder.addAll(order)
                                                            hasCustomCurrentRouteBlockOrder = true
                                                            sharedPreferences.setCurrentRouteBlockOrder(order)
                                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        }
                                                        when {
                                                            change.position.x < autoScrollEdgePx -> scope.launch {
                                                                currentRouteListState.scrollBy(-autoScrollStepPx)
                                                            }
                                                            change.position.x > size.width - autoScrollEdgePx -> scope.launch {
                                                                currentRouteListState.scrollBy(autoScrollStepPx)
                                                            }
                                                        }
                                                    },
                                                    onEnd = {
                                                        draggedCurrentRouteBlock = null
                                                        currentRouteDragOffset = 0f
                                                        scope.launch { bringIntoViewRequester.bringIntoView() }
                                                    },
                                                )
                                            }

                                        if (type == CURRENT_ROUTE_WORK_BLOCK) {
                                            CurrentWorkTile(
                                                route = route,
                                                currentRouteWorkTime = currentRouteWorkTime,
                                                brush = brushMain,
                                                modifier = reorderModifier,
                                                enabled = !isCurrentRouteReorderMode,
                                                onClick = { onRouteClick(route.basicData.id) },
                                            )
                                        } else {
                                            RouteUnitTile(
                                                type = type,
                                                route = route,
                                                modifier = reorderModifier,
                                                enabled = !isCurrentRouteReorderMode,
                                                onOpenSheet = { unitsSheetType = it },
                                                onChangedLoco = onChangedLocoClick,
                                                onNewLoco = onNewLocoClick,
                                                onChangedTrain = onChangedTrainClick,
                                                onNewTrain = onNewTrainClick,
                                                onChangedPassenger = onChangedPassengerClick,
                                                onNewPassenger = onNewPassengerClick,
                                                alwaysOpenLast = alwaysOpenLastUnit[type] == true,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Приоритет блоков состояния (когда нет текущего маршрута):
                //  Отдых в ПО  >  Следующий маршрут  >  Домашний отдых.
                val restCandidate = viewModel.restBlockState
                val showRestPO = currentRoute == null &&
                    restCandidate?.type == RestBlockType.POINT_OF_TURNOVER
                val showNextRoute = currentRoute == null && !showRestPO && nextFutureRoute != null
                val showRestHome = currentRoute == null && !showRestPO && !showNextRoute &&
                    restCandidate?.type == RestBlockType.HOME

                if (showRestPO && restCandidate != null) {
                    item {
                        RestPointOfTurnoverBlock(
                            state = restCandidate,
                            dateAndTimeConverter = dateAndTimeConverter,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }

                if (showNextRoute && nextFutureRoute != null) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem()
                        ) {
                            Text(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .pointerInput(Unit) {
                                        detectTapGestures(
                                            onPress = {
                                                onRouteClick(nextFutureRoute.basicData.id)
                                            }
                                        )
                                    },
                                text = "СЛЕДУЮЩИЙ МАРШРУТ",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            // Единая карточка по референсу: «ДО ЯВКИ ОСТАЛОСЬ» + счётчик + явка
                            Card(
                                modifier = Modifier
                                    .padding(start = 8.dp, end = 8.dp, top = 12.dp)
                                    .fillMaxWidth()
                                    .clickable { onRouteClick(nextFutureRoute.basicData.id) },
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
                            ) {
                                Column(modifier = Modifier.padding(20.dp)) {
                                    Text(
                                        text = "ДО ЯВКИ ОСТАЛОСЬ",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    AnimatedCounter(
                                        count = countdownText,
                                        style = MaterialTheme.typography.headlineLarge.copy(
                                            fontFamily = com.z_company.core.ui.theme.MonoFont,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
                                            letterSpacing = (-1).sp,
                                        ),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                    androidx.compose.material3.HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(11.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.schedule_24px),
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp),
                                                tint = MaterialTheme.colorScheme.tertiary,
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Явка",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Text(
                                                text = dateAndTimeConverter?.getDateMiniAndTime(
                                                    nextFutureRoute.basicData.timeStartWork
                                                ) ?: "",
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontFamily = com.z_company.core.ui.theme.MonoFont,
                                                ),
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showRestHome && restCandidate != null) {
                    item {
                        HomeRestBlock(
                            state = restCandidate,
                            dateAndTimeConverter = dateAndTimeConverter,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }

                item {
                    if (listRouteState.isEmpty()) {
                        EmptyRecentRoutesCard(
                            onAddRouteClick = onAddRouteClick,
                            modifier = Modifier
                                .animateItem()
                                .padding(horizontal = 8.dp),
                        )
                        return@item
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ПОСЛЕДНИЕ МАРШРУТЫ",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                modifier = Modifier.testTag("home_all_routes_button"),
                                onClick = {
                                    onAllRouteClick()
                                }
                            ) {
                                Text(
                                    color = MaterialTheme.colorScheme.tertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                    text = "Все (${listRouteState.size})"
                                )
                            }
                        }
                        Column(
                            // Та же ширина карточек, что на AllRouteScreen.
                            modifier = Modifier.padding(horizontal = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            dateAndTimeConverter?.let {
                                val firstItem = listRouteState.first()
                                val firstRoute = firstItem.route
                                val firstBackground = when {
                                    firstItem.isFuture -> MaterialTheme.colorScheme.surfaceBright
                                    firstItem.isTransition -> MaterialTheme.colorScheme.surfaceDim
                                    else -> MaterialTheme.colorScheme.secondary
                                }

                                ItemHomeScreen(
                                    modifier = Modifier
                                        .animateItem()
                                        .testTag("home_first_route_card"),
                                    convertTimeToString = viewModel::convertTimeToStringFormat,
                                    route = firstRoute,
                                    onRequestDelete = {
                                        routeForRemove = firstRoute
                                        isShowDialogConfirmRemoveRoute = true
                                    },
                                    onLongClick = {
                                        showContextDialog = true
                                        itemForPreview = firstItem
                                    },
                                    containerColor = firstBackground,
                                    onClick = { onRouteClick(firstRoute.basicData.id) },
                                    dateAndTimeConverter = dateAndTimeConverter,
                                    isHeavyTrains = firstItem.isHeavyTrains,
                                    isLongCompositionTrain = firstItem.isLongCompositionTrain,
                                    isExtendedServicePhaseTrains = firstItem.isExtendedServicePhaseTrains,
                                    isHolidayTimeInRoute = firstItem.isHoliday,
                                    number = listRouteState.size,
                                    monthOfYear = currentMonthOfYear,
                                    offsetInMoscow = offsetInMoscow,
                                    timeCalculationContext = timeCalculationContext,
                                )
                                if (listRouteState.size > 1) {
                                    val secondItem = listRouteState[1]
                                    val route = secondItem.route
                                    val background = when {
                                        secondItem.isFuture -> MaterialTheme.colorScheme.surfaceBright
                                        secondItem.isTransition -> MaterialTheme.colorScheme.surfaceDim
                                        else -> MaterialTheme.colorScheme.secondary
                                    }

                                    ItemHomeScreen(
                                        modifier = Modifier.animateItem(),
                                        route = route,
                                        convertTimeToString = viewModel::convertTimeToStringFormat,
                                        onRequestDelete = {
                                            routeForRemove = route
                                            isShowDialogConfirmRemoveRoute = true
                                        },
                                        onLongClick = {
                                            showContextDialog = true
                                            itemForPreview = secondItem
                                        },
                                        containerColor = background,
                                        onClick = { onRouteClick(route.basicData.id) },
                                        dateAndTimeConverter = dateAndTimeConverter,
                                        isHeavyTrains = listRouteState[1].isHeavyTrains,
                                        isLongCompositionTrain = listRouteState[1].isLongCompositionTrain,
                                        isExtendedServicePhaseTrains = listRouteState[1].isExtendedServicePhaseTrains,
                                        isHolidayTimeInRoute = listRouteState[1].isHoliday,
                                        number = listRouteState.size - 1,
                                        monthOfYear = currentMonthOfYear,
                                        offsetInMoscow = offsetInMoscow,
                                        timeCalculationContext = timeCalculationContext,
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    var maxHeightBox by remember { mutableIntStateOf(widthScreen / 3) }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                    ) {
                        Text(
                            modifier = Modifier
                                .padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            text = "ИНСТРУМЕНТЫ",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 8.dp, end = 8.dp, top = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Все карточки используют единый компонент ActionCard
                            // для консистентного стиля (layout, шрифт, цвета).
                            // Единая плашка «Календарь» — заменяет прежние
                            // «График» и «Отвлечения» (теперь один экран).
                            ActionCard(
                                    title = "Календарь",
                                    iconRes = R.drawable.ic_tool_calendar,
                                    interactionSource = interactionSource,
                                    onClick = { onCalendar() }
                            )
                            // Плитка «Карта» (после «Календаря», §4): поезд текущего маршрута -> экран «Поезд» с картой;
                            // иначе только карта с текущим положением (без записи данных).
                            if (homeSeenBefore && !showBareMap) {
                                    com.z_company.route.component.OnceCoachMark(
                                        id = com.z_company.domain.onboarding.HintId.HOME_MAP_TILE,
                                        anchor = mapTileAnchor,
                                        title = com.z_company.domain.onboarding.OnboardingHints.TITLE_HOME_MAP_TILE,
                                        text = com.z_company.domain.onboarding.OnboardingHints.TEXT_HOME_MAP_TILE,
                                        store = onboardingHints,
                                    )
                                }
                            val openMapTool: (Boolean) -> Unit = { openProfile ->
                                if (!openProfile) onboardingHints.markShown(com.z_company.domain.onboarding.HintId.HOME_MAP_TILE)
                                val routeTrains = currentRoute?.trains
                                scope.launch {
                                    val recordingId = if (autoRecordForMap.state.value.enabled) autoRecordForMap.targetTrainId() else null
                                    val lastEnds = withContext(Dispatchers.Default) {
                                        routeTrains.orEmpty().mapNotNull { t ->
                                            trackRepoForMap.tracksForTrain(t.trainId).maxOfOrNull { it.endedAt }?.let { t.trainId to it }
                                        }.toMap()
                                    }
                                    val target = com.z_company.domain.autorecord.TrainOrdering
                                        .pickHomeMapTargetByActivity(routeTrains, recordingId, lastEnds)
                                    profileOnly = openProfile
                                    if (target != null) {
                                        mapBasicId = target.basicId
                                        mapTrainId = target.trainId
                                    } else showBareMap = true
                                }
                            }
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionCard(
                                    modifier = Modifier.weight(1f).fillMaxHeight().coachAnchor(mapTileAnchor),
                                    title = "Карта", iconRes = R.drawable.ic_tool_map,
                                    interactionSource = remember { MutableInteractionSource() }, compact = true,
                                    onClick = { openMapTool(false) },
                                )
                                ActionCard(
                                    modifier = Modifier.weight(1f).fillMaxHeight(), title = "Профиль", iconRes = R.drawable.ic_tool_map,
                                    interactionSource = remember { MutableInteractionSource() }, compact = true,
                                    iconContent = { tint ->
                                        com.z_company.route.component.servicephase.PstIcon(
                                            com.z_company.route.component.servicephase.PstIcons.SpeedChart, 36.dp, tint,
                                        )
                                    },
                                    onClick = { openMapTool(true) },
                                )
                            }
                            ActionCard(
                                title = "Мои ДУ-61",
                                iconRes = R.drawable.ic_tool_map,
                                interactionSource = interactionSource,
                                onClick = { onOpenDu61Archive(currentRoute?.trains.orEmpty().mapNotNull { it.servicePhase }) },
                                iconContent = { tint ->
                                    com.z_company.route.component.servicephase.PstIcon(
                                        com.z_company.route.component.servicephase.PstIcons.Warning, 24.dp, tint,
                                    )
                                },
                            )
                            // Карточка «ВУ-45» — расчёт справки о тормозах (SCREEN_SPECS §26); данные берутся
                            // из поезда текущего маршрута (правило «АВТО»), если он есть.
                            ActionCard(
                                    title = "ВУ-45",
                                    iconRes = R.drawable.ic_tool_vu45,
                                    interactionSource = interactionSource,
                                    onClick = {
                                        // справка из «Инструментов» открывается пустой; данные подставляет «Заполнить из маршрута»
                                        onBrakeCertificate(null)
                                    }
                            )
                            // Карточка «Закрепление» - башмаки и ручные тормоза при вынужденной остановке (SCREEN_SPECS §27)
                            ActionCard(
                                    title = "Закрепление",
                                    iconRes = R.drawable.ic_tool_holding,
                                    interactionSource = interactionSource,
                                    onClick = { onBrakeHolding(null) }
                            )
                            // Плашка «Статистика» — экран сводной статистики
                            ActionCard(
                                    title = "Статистика",
                                    iconRes = R.drawable.ic_tool_stats,
                                    interactionSource = interactionSource,
                                    onClick = { onStatistics() }
                            )
                            // Карточка "PDF" — открывает диалог формирования PDF
                            // (логика перенесена из иконки в TopAppBar)
                            ActionCard(
                                    title = "PDF",
                                    iconRes = R.drawable.ic_tool_pdf,
                                    interactionSource = interactionSource,
                                    enabled = !isPdfGenerating,
                                    onClick = { showPdfDialog = true }
                            )
                            // Карточка "Поиск" — открывает экран поиска маршрутов
                            // (логика перенесена из иконки в TopAppBar)
                            ActionCard(
                                    title = "Поиск",
                                    iconRes = R.drawable.ic_tool_search,
                                    interactionSource = interactionSource,
                                    onClick = { onSearchClick() }
                            )
                        }
                    }
                }
                item {
                    Spacer(
                        modifier = Modifier
                            .height(50.dp)
                            .animateItem()
                    )
                }
                }
            }
        }
    }
}

@Composable
private fun EmptyRecentRoutesCard(
    onAddRouteClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalMashinistColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MashinistRadius.card),
        color = colors.surface,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.home_recent_routes_empty_title),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    letterSpacing = (-0.3).sp,
                ),
            )
            Button(
                onClick = onAddRouteClick,
                shape = Shapes.medium,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentSoft,
                    contentColor = colors.text,
                ),
                contentPadding = PaddingValues(
                    horizontal = 14.dp,
                    vertical = 6.dp,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add_plain_24),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = colors.accent,
                )
                Text(
                    modifier = Modifier.padding(start = 6.dp),
                    text = stringResource(R.string.home_recent_routes_add_action),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private const val CURRENT_ROUTE_WORK_BLOCK = "work"
private val CURRENT_ROUTE_BLOCKS = setOf("work", "loco", "train", "passenger")

private fun isValidCurrentRouteBlockOrder(order: List<String>): Boolean =
    order.size == CURRENT_ROUTE_BLOCKS.size && order.toSet() == CURRENT_ROUTE_BLOCKS

private fun defaultCurrentRouteBlockOrder(route: Route?): List<String> {
    if (route == null) return listOf("work", "loco", "train", "passenger")
    val units = listOf("loco", "train", "passenger").sortedBy { type ->
        val isEmpty = when (type) {
            "loco" -> route.locomotives.isEmpty()
            "train" -> route.trains.isEmpty()
            else -> route.passengers.isEmpty()
        }
        if (isEmpty) 1 else 0
    }
    return listOf(CURRENT_ROUTE_WORK_BLOCK) + units
}

@Composable
private fun CurrentWorkTile(
    route: Route,
    currentRouteWorkTime: String,
    brush: Brush,
    modifier: Modifier = Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(modifier = modifier.size(156.dp)) {
        Card(
            modifier = Modifier
                .size(150.dp)
                .align(Alignment.BottomStart)
                .clickable(enabled = enabled, onClick = onClick),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        ) {
            Box(modifier = Modifier.fillMaxSize().background(brush)) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "НА РАБОТЕ",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Column {
                        AnimatedCounter(
                            count = currentRouteWorkTime,
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontFamily = com.z_company.core.ui.theme.MonoFont,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-1).sp,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val workMillis = route.basicData.timeStartWork?.let {
                            System.currentTimeMillis() - it
                        } ?: 0L
                        val workHours = workMillis / 3_600_000f
                        val maxHours = 12f
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(3.dp),
                            trackColor = MaterialTheme.colorScheme.outlineVariant,
                            color = if (workHours > maxHours) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.tertiary,
                            drawStopIndicator = {},
                            progress = { (workHours / maxHours).coerceIn(0f, 1f) },
                        )
                    }
                }
            }
        }
    }
}

/** Плитка единицы текущего маршрута (локомотив/поезд/пассажир) — единый рендер
 * для всех трёх типов, чтобы рендерить их в произвольном порядке. */
@Composable
private fun RouteUnitTile(
    type: String,
    route: Route,
    modifier: Modifier,
    enabled: Boolean,
    onOpenSheet: (String) -> Unit,
    onChangedLoco: (Locomotive) -> Unit,
    onNewLoco: (String) -> Unit,
    onChangedTrain: (Train) -> Unit,
    onNewTrain: (String) -> Unit,
    onChangedPassenger: (Passenger) -> Unit,
    onNewPassenger: (String) -> Unit,
    alwaysOpenLast: Boolean = false,
) {
    when (type) {
        "loco" -> StackedTile(
            modifier = modifier,
            enabled = enabled,
            count = route.locomotives.size,
            iconRes = R.drawable.ic_card_locomotive_ref,
            label = "ЛОКОМОТИВ",
            title = route.locomotivesInOrder().lastOrNull()?.let { locomotiveName(it, route.locomotives.size) },
            onClick = {
                when {
                    route.locomotives.size > 1 && alwaysOpenLast -> onChangedLoco(route.locomotivesInOrder().last())
                    route.locomotives.size > 1 -> onOpenSheet("loco")
                    route.locomotives.size == 1 -> onChangedLoco(route.locomotives.first())
                    else -> onNewLoco(route.basicData.id)
                }
            },
            onAddClick = { onNewLoco(route.basicData.id) },
            onStackClick = if (alwaysOpenLast) ({ onOpenSheet("loco") }) else null,
        )
        "train" -> {
            val train = route.trainsInOrder().lastOrNull()
            val first = train?.stations?.firstOrNull()?.stationName
            val last = if ((train?.stations?.size ?: 0) > 1) train?.stations?.last()?.stationName else null
            StackedTile(
                modifier = modifier,
                enabled = enabled,
                count = route.trains.size,
                iconRes = R.drawable.ic_card_train_ref,
                label = "ПОЕЗД",
                title = train?.let { routeUnitTitle(it.number, it.servicePhase, first, last) },
                subtitle = train?.let { routeUnitSubtitle(it.number, it.servicePhase, first, last) },
                onClick = {
                    when {
                        route.trains.size > 1 && alwaysOpenLast -> onChangedTrain(route.trainsInOrder().last())
                        route.trains.size > 1 -> onOpenSheet("train")
                        route.trains.size == 1 -> onChangedTrain(route.trains.first())
                        else -> onNewTrain(route.basicData.id)
                    }
                },
                onAddClick = { onNewTrain(route.basicData.id) },
                onStackClick = if (alwaysOpenLast) ({ onOpenSheet("train") }) else null,
            )
        }
        else -> {
            val p = route.passengers.lastOrNull()
            StackedTile(
                modifier = modifier,
                enabled = enabled,
                count = route.passengers.size,
                iconRes = R.drawable.ic_card_passenger_ref,
                label = "ПАССАЖИРОМ",
                title = p?.let { routeUnitTitle(it.trainNumber, null, it.stationDeparture, it.stationArrival) },
                subtitle = p?.let { routeUnitSubtitle(it.trainNumber, null, it.stationDeparture, it.stationArrival) },
                onClick = {
                    when {
                        route.passengers.size > 1 && alwaysOpenLast -> onChangedPassenger(route.passengers.last())
                        route.passengers.size > 1 -> onOpenSheet("passenger")
                        route.passengers.size == 1 -> onChangedPassenger(route.passengers.first())
                        else -> onNewPassenger(route.basicData.id)
                    }
                },
                onAddClick = { onNewPassenger(route.basicData.id) },
                onStackClick = if (alwaysOpenLast) ({ onOpenSheet("passenger") }) else null,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────
// Имена единиц маршрута (с фолбэками для пустых полей)
// ─────────────────────────────────────────────────────────────

/** Локомотив: серия+номер; только серия → «серия б/н»; только номер →
 * «{тип тяги} {номер}»; пусто → «{тип тяги} {порядковый}». */
internal fun locomotiveName(loco: Locomotive, ordinal: Int): String {
    val s = loco.series?.takeIf { it.isNotBlank() }
    val n = loco.number?.takeIf { it.isNotBlank() }
    return when {
        s != null && n != null -> "$s-$n"
        s != null -> "$s б/н"
        n != null -> "${loco.type.text} $n"
        else -> "${loco.type.text} $ordinal"
    }
}

/** Строка станций: «A — B» / «A — » / « — B» / null. */
private fun stationsLine(first: String?, last: String?): String? {
    val f = first?.takeIf { it.isNotBlank() }
    val l = last?.takeIf { it.isNotBlank() }
    return when {
        f != null && l != null -> "$f — $l"
        f != null -> "$f — "
        l != null -> " — $l"
        else -> null
    }
}

/** Заголовок поезда/пассажира: номер → «№N»; иначе плечо → станции плеча;
 * иначе станции маршрута; иначе «б/н». */
private fun routeUnitTitle(number: String?, shoulder: ServicePhase?, first: String?, last: String?): String {
    val num = number?.takeIf { it.isNotBlank() }
    return when {
        num != null -> "№$num"
        shoulder != null -> "${shoulder.departureStation} — ${shoulder.arrivalStation}"
        else -> stationsLine(first, last) ?: "б/н"
    }
}

/** Подзаголовок (станции), показывается только когда заголовок — это номер. */
private fun routeUnitSubtitle(number: String?, shoulder: ServicePhase?, first: String?, last: String?): String? {
    if (number.isNullOrBlank()) return null
    return shoulder?.let { "${it.departureStation} — ${it.arrivalStation}" } ?: stationsLine(first, last)
}

/** Полное имя для строки шторки (заголовок + станции). */
internal fun routeUnitFullName(number: String?, shoulder: ServicePhase?, first: String?, last: String?): String {
    val title = routeUnitTitle(number, shoulder, first, last)
    val sub = routeUnitSubtitle(number, shoulder, first, last)
    return if (sub != null) "$title $sub" else title
}

/** Строка единицы в шторке «Список»: аватар-иконка + название + шеврон. */
@Composable
internal fun UnitSheetRow(iconRes: Int, name: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(c.surface)
            .border(1.dp, c.outlineVariant, androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                .background(c.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = c.tertiary,
            )
        }
        Text(
            modifier = Modifier.weight(1f),
            text = name,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = c.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            painter = painterResource(com.z_company.core.R.drawable.keyboard_arrow_right_24px),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = c.onSurfaceVariant,
        )
    }
}

/** Кнопка «+ Добавить …» в шторке списка — пунктирная рамка. */
@Composable
private fun UnitSheetAddButton(text: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val border = c.outline
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(c.surface)
            .drawBehind {
                drawRoundRect(
                    color = border,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    ),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()),
                )
            }
            .clickable { onClick() }
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                painter = painterResource(com.z_company.core.R.drawable.ic_add),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = c.tertiary,
            )
            Text(text, style = MaterialTheme.typography.bodyMedium, color = c.tertiary)
        }
    }
}

@Composable
private fun StackedTile(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    count: Int,
    iconRes: Int,
    useImage: Boolean = false,
    label: String,
    title: String?,
    subtitle: String? = null,
    onClick: () -> Unit,
    onAddClick: () -> Unit,
    // Клик по бейджу-счётчику стопки (когда основной клик открывает последний элемент напрямую —
    // бейдж остаётся способом открыть список).
    onStackClick: (() -> Unit)? = null,
) {
    val tileSize = 150.dp
    val stackOffset = 6.dp
    val hasStack = count > 1
    val isEmpty = title == null
    val c = MaterialTheme.colorScheme
    val borderStrongColor = c.outline

    // Общее содержимое плитки (иконка+бейдж / label+данные / кнопка +)
    val tileContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        // Верхний блок: иконка + подзаголовок + данные — прижаты друг к другу
        // и к верху плитки, чтобы подзаголовок всегда был под иконкой независимо
        // от наличия данных.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(modifier = Modifier.fillMaxWidth()) {
                val iconTint = if (isEmpty) c.onSurfaceVariant.copy(alpha = 0.45f) else c.tertiary
                if (useImage) {
                    Image(painter = painterResource(iconRes), contentDescription = null, modifier = Modifier.size(32.dp))
                } else {
                    Icon(painter = painterResource(iconRes), contentDescription = null, modifier = Modifier.size(32.dp), tint = iconTint)
                }
                if (hasStack) {
                    Badge(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .then(
                                if (onStackClick != null) Modifier.clickable(enabled = enabled) { onStackClick() }
                                else Modifier
                            ),
                        containerColor = c.tertiary,
                        contentColor = c.surface,
                    ) { Text("$count") }
                }
            }
            // Подзаголовок (ЛОКОМОТИВ/ПОЕЗД/ПАССАЖИРОМ) — строго 1 строка без переноса,
            // при крупном системном шрифте обрезается многоточием, а не переносится.
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = c.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (title != null) {
                // AutoSizeText: ужимает длинные имена («Электротяга 1») под ширину плитки.
                // Технический (моноширинный) шрифт — как в цифрах.
                com.z_company.core.ui.component.AutoSizeText(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = c.primary,
                    fontFamily = com.z_company.core.ui.theme.MonoFont,
                    maxLines = 1,
                    maxTextSize = 17.sp,
                    minTextSize = 11.sp,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.onSurfaceVariant,
                        fontFamily = com.z_company.core.ui.theme.MonoFont,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // Кнопка «+» — круг с accentSoft фоном
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomEnd) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(c.primaryContainer)
                    .clickable(enabled = enabled) { onAddClick() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(com.z_company.core.R.drawable.ic_add),
                    contentDescription = "Добавить",
                    modifier = Modifier.size(18.dp),
                    tint = c.tertiary,
                )
            }
        }
    }

    Box(
        modifier = modifier.size(tileSize + stackOffset),
    ) {
        // Нижняя (фоновая) карточка — выглядывает справа-СВЕРХУ на stackOffset.
        // Обводка + более тёмный фон, чтобы выглядывающий край читался как
        // отдельная карточка, а не как продолжение верхней.
        if (hasStack) {
            Card(
                modifier = Modifier
                    .size(tileSize)
                    .align(Alignment.TopEnd)
                    .border(
                        width = 1.dp,
                        color = c.outline,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    ),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 0.dp),
                colors = CardDefaults.cardColors(containerColor = c.surfaceVariant),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            ) {}
        }
        if (isEmpty) {
            // Пустая плитка — пунктирная рамка, прозрачный фон
            Box(
                modifier = Modifier
                    .size(tileSize)
                    .align(Alignment.BottomStart)
                    .drawBehind {
                        drawRoundRect(
                            color = borderStrongColor,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 1.5.dp.toPx(),
                                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                            ),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()),
                        )
                    },
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(14.dp)
                        .clickable(enabled = enabled) { onClick() },
                    verticalArrangement = Arrangement.SpaceBetween,
                    content = tileContent,
                )
            }
        } else {
            // Заполненная плитка — surface-карточка. При стопке добавляем обводку,
            // чтобы верхний-правый край чётко отделял её от карточки под ней.
            Card(
                modifier = Modifier
                    .size(tileSize)
                    .align(Alignment.BottomStart)
                    .then(
                        if (hasStack) Modifier.border(
                            width = 1.dp,
                            color = c.outline,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                        ) else Modifier
                    ),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
                colors = CardDefaults.cardColors(containerColor = c.surface),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(14.dp)
                        .clickable(enabled = enabled) { onClick() },
                    verticalArrangement = Arrangement.SpaceBetween,
                    content = tileContent,
                )
            }
        }
    }
}

/**
 * Строка инструмента на HomeScreen (PDF, Поиск и т.д.).
 * По размеру и скруглению совпадает со свёрнутой карточкой маршрута.
 */
@Composable
private fun ActionCard(
    modifier: Modifier = Modifier,
    title: String,
    iconRes: Int,
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    compact: Boolean = false,
    // вместо иконки-ресурса: произвольное содержимое (например, текстовая иконка «ВУ-45»)
    iconContent: (@Composable (Color) -> Unit)? = null,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 65.dp)
            .indication(
                interactionSource = interactionSource,
                indication = ripple(
                    color = MaterialTheme.colorScheme.background,
                    bounded = true
                )
            )
            .clickable(enabled = enabled, onClick = onClick),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = 1.dp,
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.primary
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (compact) Modifier.fillMaxHeight() else Modifier)
                .padding(horizontal = if (compact) 10.dp else 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                com.z_company.route.component.RecessedToolIcon(
                    iconRes = if (iconContent == null) iconRes else null,
                    glyph = iconContent,
                    showBackground = false,
                    tint = com.z_company.loco_driver.ui.theme.LocalMashinistColors.current.accent,
                )
            }
            Text(
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.primary,
                maxLines = if (compact) 2 else 1,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = com.z_company.core.ui.theme.MonoFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = if (compact) 16.sp else 18.sp,
                ),
                overflow = TextOverflow.Ellipsis,
                text = title,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MainInfo(
    totalTime: Long,
    todayWorkTime: Long = 0L,
    isConsiderFutureRoute: Boolean = false,
    convertTimeToString: (Long?) -> String,
    totalTimeWithHoliday: ResultState<Long>?,
    currentMonthOfYear: MonthOfYear?,
    dateAndTimeConverter: DateAndTimeConverter?,
    brush: Brush,
    normaHours: Int? = null,
    workScheduleProfile: WorkScheduleProfile = WorkScheduleProfile.standard(),
) {
    Column(
        modifier = Modifier
            .padding(12.dp)
            .wrapContentHeight(Alignment.Top)
            .fillMaxWidth(),
    ) {
            // Свайп-карточка с прогресс-барами (внутри Card)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                currentMonthOfYear?.let { month ->
                    val normaHoursInMonth =
                        normaHours ?: month.getPersonalNormaHours(workScheduleProfile)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val percent =
                            ((totalTime * 100).toFloat() / (normaHoursInMonth * 3_600_000L).toFloat()) / 100f

                        val percentNormaInMonth =
                            (totalTime.toFloat() / (normaHoursInMonth * 3_600_000L).coerceAtLeast(1)
                                .toFloat()).coerceIn(0f, 1f)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Норма на месяц",
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "$normaHoursInMonth ч.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            trackColor = MaterialTheme.colorScheme.outlineVariant,
                            color = MaterialTheme.colorScheme.tertiary,
                            gapSize = 4.dp,
                            drawStopIndicator = {},
                            progress = { percentNormaInMonth },
                        )
                    }
                    Spacer(modifier = Modifier.height(7.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val currentTime = Calendar.getInstance()
                        val normaHoursToday =
                            month.getNormaHoursInDate(currentTime.timeInMillis, workScheduleProfile)
                        val percent =
                            ((totalTime * 100).toFloat() / (normaHoursToday * 3_600_000L).toFloat()) / 100f

                        val percentNormaInDay =
                            (totalTime.toFloat() / (normaHoursToday * 3_600_000L).coerceAtLeast(1)
                                .toFloat()).coerceIn(0f, 1f)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Норма на ${
                                    dateAndTimeConverter?.getDate(
                                        currentTime.timeInMillis
                                    ) ?: ""
                                }",
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "$normaHoursToday ч.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            trackColor = MaterialTheme.colorScheme.outlineVariant,
                            color = MaterialTheme.colorScheme.tertiary,
                            gapSize = 4.dp,
                            drawStopIndicator = {},
                            progress = { percentNormaInDay },
                        )
                    }
                    Spacer(modifier = Modifier.height(7.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (isConsiderFutureRoute) {
                            val currentTime = Calendar.getInstance()
                            val normaHoursToday = month.getNormaHoursInDate(currentTime.timeInMillis, workScheduleProfile)
                            val percentTodayWorked = (todayWorkTime.toFloat() / (normaHoursToday * 3_600_000L).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Отработано на ${dateAndTimeConverter?.getDate(currentTime.timeInMillis) ?: ""}",
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = convertTimeToString(todayWorkTime),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                                trackColor = MaterialTheme.colorScheme.outlineVariant,
                                color = MaterialTheme.colorScheme.tertiary,
                                gapSize = 4.dp,
                                drawStopIndicator = {},
                                progress = { percentTodayWorked },
                            )
                        } else {
                            val normaMillis = normaHoursInMonth.toLong() * 3_600_000L
                            val isOverNorm = totalTime > normaMillis
                            val progressColor = if (isOverNorm) {
                                LocalMashinistColors.current.warning
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            }
                            val difference = kotlin.math.abs(normaMillis - totalTime)
                            val balanceProgress =
                                (difference.toFloat() / normaMillis.coerceAtLeast(1L).toFloat())
                                    .coerceIn(0f, 1f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isOverNorm) "Сверх нормы" else "Осталось до нормы",
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = convertTimeToString(difference),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                                trackColor = MaterialTheme.colorScheme.outlineVariant,
                                color = progressColor,
                                gapSize = 4.dp,
                                drawStopIndicator = {},
                                progress = { balanceProgress },
                            )
                        }
                    }

//                    Spacer(modifier = Modifier.height(7.dp))
//                    Column(
//                        modifier = Modifier
//                            .fillMaxWidth(),
//                        verticalArrangement = Arrangement.spacedBy(4.dp),
//                    ) {
//                        val currentTime = Calendar.getInstance()
//                        val normaHoursToday =
//                            month.getNormaHoursInDate(currentTime.timeInMillis)
//                        val percent =
//                            ((totalTime * 100).toFloat() / (normaHoursToday * 3_600_000L).toFloat()) / 100f
//                        Row(
//                            modifier = Modifier.fillMaxWidth(),
//                            horizontalArrangement = Arrangement.SpaceBetween,
//                            verticalAlignment = Alignment.CenterVertically
//                        ) {
//                            Text(
//                                text = "Норма на ${
//                                    dateAndTimeConverter?.getDate(
//                                        currentTime.timeInMillis
//                                    ) ?: ""
//                                }",
//                                maxLines = 1,
//                                modifier = Modifier.weight(1f),
//                                overflow = TextOverflow.Ellipsis,
//                                style = MaterialTheme.typography.bodyMedium,
//                                color = MaterialTheme.colorScheme.onSurfaceVariant
//                            )
//                            Text(
//                                text = "$normaHoursToday ч.",
//                                style = MaterialTheme.typography.bodyMedium,
//                                color = MaterialTheme.colorScheme.onSurfaceVariant
//                            )
//                        }
//                        LinearProgressIndicator(
//                            modifier = Modifier
//                                .fillMaxWidth()
//                                .height(4.dp),
//                            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
//                            color = MaterialTheme.colorScheme.onSurfaceVariant,
//                            strokeCap = StrokeCap.Round,
//                            progress = { percent.coerceIn(0f, 1f) },
//                        )
//                    }
                }
            }
            }
        }
    }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DetailWorkTimeCard(
    brush: Brush,
    totalTime: Long,
    convertTimeToString: (Long?) -> String,
    totalTimeWithHoliday: ResultState<Long>?,
    passengerTimeState: ResultState<Long>?,
    singleLocomotiveTimeState: ResultState<Long>?,
    nightTimeState: ResultState<Long>?
) {
    Card(
        modifier = Modifier
            .padding(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = 1.dp,
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .background(brush)
        ) {
            AsyncDataValue(resultState = totalTimeWithHoliday) { totalTimeWithHoliday ->
                totalTimeWithHoliday?.let {
                    val safeTotal = totalTimeWithHoliday.coerceAtLeast(1)  // никогда не будет 0
                        Column(
                            modifier = Modifier
                                .padding(20.dp)
                                .fillMaxWidth(),
                        ) {
                            AsyncDataValue(nightTimeState) { nightTime ->
                                nightTime?.let {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        val nightTimeText = convertTimeToString(nightTime)
                                        val percent = if (totalTimeWithHoliday > 0) {
                                            (nightTime.toFloat() / totalTimeWithHoliday.toFloat()).coerceIn(
                                                0f,
                                                1f
                                            )
                                        } else {
                                            0f
                                        }

                                        val percentNight =
                                            (nightTime.toFloat() / safeTotal.toFloat()).coerceIn(
                                                0f,
                                                1f
                                            )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Ночные",
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f),
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = nightTimeText,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp),
                                            trackColor = MaterialTheme.colorScheme.outlineVariant,
                                            color = MaterialTheme.colorScheme.tertiary,
//                                            strokeCap = StrokeCap.Round,
                                            gapSize = 4.dp,
                                            drawStopIndicator = {},
                                            progress = { percentNight },
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(7.dp))
                                AsyncDataValue(passengerTimeState) { passengerTime ->
                                    passengerTime?.let {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            val passengerTimeText =
                                                convertTimeToString(passengerTime)
                                            val percent =
                                                ((passengerTime * 100).toFloat() / (totalTimeWithHoliday).toFloat()) / 100f

                                            val percentPassenger =
                                                (passengerTime.toFloat() / safeTotal.toFloat()).coerceIn(
                                                    0f,
                                                    1f
                                                )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Пассажиром",
                                                    maxLines = 1,
                                                    modifier = Modifier.weight(1f),
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = passengerTimeText,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp),
                                                trackColor = MaterialTheme.colorScheme.outlineVariant,
                                            color = MaterialTheme.colorScheme.tertiary,
                                                gapSize = 4.dp,
                                                drawStopIndicator = {},
                                                progress = { percentPassenger },
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(7.dp))
                                AsyncDataValue(singleLocomotiveTimeState) { singleLocomotiveTime ->
                                    singleLocomotiveTime?.let {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            val passengerTimeText =
                                                convertTimeToString(singleLocomotiveTime)
                                            val percent =
                                                ((singleLocomotiveTime * 100).toFloat() / (totalTimeWithHoliday).toFloat()) / 100f

                                            val percentSingleLocomotive =
                                                (singleLocomotiveTime.toFloat() / safeTotal.toFloat()).coerceIn(
                                                    0f,
                                                    1f
                                                )

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Резервом",
                                                    maxLines = 1,
                                                    modifier = Modifier.weight(1f),
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = passengerTimeText,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp),
                                                trackColor = MaterialTheme.colorScheme.outlineVariant,
                                            color = MaterialTheme.colorScheme.tertiary,
                                                gapSize = 4.dp,
                                                drawStopIndicator = {},
                                                progress = { percentSingleLocomotive },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DetailTrainCard(
    brush: Brush,
    totalTime: Long,
    convertTimeToString: (Long?) -> String,
    totalTimeWithHoliday: ResultState<Long>?,
    extendedServicePhaseTime: ResultState<Long>?,
    longDistanceTrainsTime: ResultState<Long>?,
    heavyTrainsTime: ResultState<Long>?,
    onePersonOperationTime: ResultState<Long>?,
) {
    Card(
        modifier = Modifier
            .padding(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = 3.dp,
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .background(brush)
        ) {

            AsyncDataValue(resultState = totalTimeWithHoliday) { totalTimeWithHoliday ->
                totalTimeWithHoliday?.let {
                    val safeTotal = totalTimeWithHoliday.coerceAtLeast(1)  // никогда не будет 0

                    val tooltipPosition = TooltipDefaults.rememberPlainTooltipPositionProvider()
                    val state = rememberBasicTooltipState(isPersistent = false)
                    val scope = rememberCoroutineScope()
                    var tooltipText by remember {
                        mutableStateOf("")
                    }
                    BasicTooltipBox(
                        modifier = Modifier
                            .fillMaxWidth(),
                        positionProvider = tooltipPosition,
                        tooltip = {
                            Box(
                                modifier = Modifier
                                    .background(
                                        shape = Shapes.medium,
                                        color = MaterialTheme.colorScheme.surface
                                    )
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = tooltipText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        },
                        state = state
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(20.dp)
                                .fillMaxWidth(),
                        ) {
                            AsyncDataValue(extendedServicePhaseTime) { extendedServicePhaseTime ->
                                extendedServicePhaseTime?.let {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        val extendedServicePhaseTimeText =
                                            convertTimeToString(extendedServicePhaseTime)
                                        val percent =
                                            ((extendedServicePhaseTime * 100).toFloat() / (totalTimeWithHoliday).toFloat()) / 100f

                                        val percentExtendedServicePhase =
                                            (extendedServicePhaseTime.toFloat() / safeTotal.toFloat()).coerceIn(
                                                0f,
                                                1f
                                            )


                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Удл. плечи обслуживания",
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = extendedServicePhaseTimeText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Visible,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp),
                                            trackColor = MaterialTheme.colorScheme.outlineVariant,
                                            color = MaterialTheme.colorScheme.tertiary,
                                            gapSize = 4.dp,
                                            drawStopIndicator = {},
                                            progress = { percentExtendedServicePhase },
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(7.dp))
                            AsyncDataValue(longDistanceTrainsTime) { longDistanceTrainsTime ->
                                longDistanceTrainsTime?.let {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        val longDistanceTrainsTimeText =
                                            convertTimeToString(longDistanceTrainsTime)

                                        val percentLong =
                                            (longDistanceTrainsTime.toFloat() / safeTotal.toFloat()).coerceIn(
                                                0f,
                                                1f
                                            )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Длинносоставные",
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = longDistanceTrainsTimeText,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp),
                                            trackColor = MaterialTheme.colorScheme.outlineVariant,
                                            color = MaterialTheme.colorScheme.tertiary,
                                            gapSize = 4.dp,
                                            drawStopIndicator = {},
                                            progress = { percentLong },
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(7.dp))
                            AsyncDataValue(heavyTrainsTime) { heavyTrainsTime ->
                                heavyTrainsTime?.let {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        val heavyTrainsTimeText =
                                            convertTimeToString(heavyTrainsTime)
                                        val percent =
                                            ((heavyTrainsTime * 100).toFloat() / (totalTimeWithHoliday).toFloat()) / 100f
                                        val percentHeavy =
                                            (heavyTrainsTime.toFloat() / safeTotal.toFloat()).coerceIn(
                                                0f,
                                                1f
                                            )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Тяжелые",
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f),
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = heavyTrainsTimeText,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp),
                                            trackColor = MaterialTheme.colorScheme.outlineVariant,
                                            color = MaterialTheme.colorScheme.tertiary,
                                            gapSize = 4.dp,
                                            drawStopIndicator = {},
                                            progress = { percentHeavy },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


// ── Информационные карточки главного экрана ─────────────────────────────────
// Живут одним слотом под сводкой месяца. Если актуальны обе — листаются
// каруселью (с индикатором), чтобы не растягивать экран двумя баннерами.

private enum class HomeNoticeType { Subscription, FreeTrial, UnsyncedRoutes }

@Composable
private fun HomeNoticeCarousel(
    notices: List<HomeNoticeType>,
    subscriptionNotice: SubscriptionNotice?,
    subscriptionEndTime: Long,
    dateAndTimeConverter: DateAndTimeConverter?,
    unsyncedRoutesCount: Int,
    freeRoutesUsedCount: Int,
    freeRoutesLimit: Int,
    onSubscriptionDismiss: () -> Unit,
    onPurchasesClick: () -> Unit,
    onSyncDismiss: () -> Unit,
    onSyncClick: () -> Unit,
    onFreeTrialDismiss: () -> Unit,
) {
    if (notices.isEmpty()) return
    val pagerState = rememberPagerState(pageCount = { notices.size })

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            verticalAlignment = Alignment.Top,
        ) { page ->
            when (notices[page]) {
                HomeNoticeType.Subscription -> SubscriptionNoticeCard(
                    notice = subscriptionNotice,
                    endTime = subscriptionEndTime,
                    dateAndTimeConverter = dateAndTimeConverter,
                    onDismiss = onSubscriptionDismiss,
                    onPurchasesClick = onPurchasesClick,
                )

                HomeNoticeType.FreeTrial -> FreeTrialNoticeCard(
                    usedCount = freeRoutesUsedCount,
                    limit = freeRoutesLimit,
                    onDismiss = onFreeTrialDismiss,
                    onPurchasesClick = onPurchasesClick,
                )

                HomeNoticeType.UnsyncedRoutes -> UnsyncedRoutesCard(
                    unsyncedRoutesCount = unsyncedRoutesCount,
                    onDismiss = onSyncDismiss,
                    onSyncClick = onSyncClick,
                )
            }
        }
        if (notices.size > 1) {
            LinearPagerIndicator(
                modifier = Modifier.align(Alignment.CenterHorizontally),
                state = pagerState
            )
        }
    }
}

@Composable
private fun HomeNoticeCard(
    title: String,
    message: String,
    hint: String,
    buttonText: String,
    iconRes: Int?,
    /** Акцентный цвет баннера (оранжевый/красный, как на экране покупок). null — нейтральная карточка. */
    tone: Color?,
    buttonContentColor: Color?,
    onDismiss: () -> Unit,
    onButtonClick: () -> Unit,
    /** Доп. содержимое между подсказкой и кнопкой — например индикатор прогресса. */
    extraContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val content: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (iconRes != null) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(11.dp))
                        .background((tone ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        modifier = Modifier.size(21.dp),
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = tone ?: MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                modifier = Modifier.weight(1f),
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close_24px),
                    contentDescription = "Закрыть",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )
        extraContent?.invoke(this)
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onButtonClick,
            shape = Shapes.medium,
            colors = ButtonDefaults.buttonColors(
                containerColor = tone ?: MaterialTheme.colorScheme.surfaceContainerLow
            )
        ) {
            Text(
                text = buttonText,
                color = buttonContentColor ?: MaterialTheme.colorScheme.secondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (tone == null) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondary
            ),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .clip(Shapes.medium)
                .background(tone.copy(alpha = 0.12f))
                .border(1.dp, tone.copy(alpha = 0.32f), Shapes.medium)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

@Composable
private fun UnsyncedRoutesCard(
    unsyncedRoutesCount: Int,
    onDismiss: () -> Unit,
    onSyncClick: () -> Unit,
) {
    HomeNoticeCard(
        title = "Внимание!",
        message = "Не синхронизировано маршрутов: $unsyncedRoutesCount",
        hint = "Проверьте подключение к интернету и выполните синхронизацию.",
        buttonText = "Синхронизировать",
        iconRes = null,
        tone = null,
        buttonContentColor = null,
        onDismiss = onDismiss,
        onButtonClick = onSyncClick,
    )
}

// ── Карточка «Бесплатный период» ─────────────────────────────────────────────
// Показывается, пока подписки никогда не было (subscriptionEndTime == 0L).
// Индикатор использования лимита RouteActionsHelper.FREE_ROUTES_LIMIT бесплатных
// маршрутов — та же логика лимита, что в RouteActionsHelper.newRouteClick.

/** Порог «скоро закончится лимит» — последние N маршрутов из бесплатных. */
private const val FREE_TRIAL_RUNNING_LOW = 5

@Composable
private fun FreeTrialNoticeCard(
    usedCount: Int,
    limit: Int,
    onDismiss: () -> Unit,
    onPurchasesClick: () -> Unit,
) {
    val used = usedCount.coerceIn(0, limit)
    val remaining = (limit - used).coerceAtLeast(0)
    val progress = if (limit > 0) used.toFloat() / limit.toFloat() else 0f

    val title: String
    val message: String
    val hint: String
    val iconRes: Int
    val tone: Color?
    val buttonContentColor: Color?
    when {
        used >= limit -> {
            title = "Бесплатный лимит исчерпан"
            message = "Использовано $limit из $limit бесплатных маршрутов"
            hint = "Маршруты и история сохранены. Чтобы добавлять новые и пользоваться синхронизацией — оформите подписку."
            iconRes = R.drawable.ic_pro_alert
            tone = MaterialTheme.colorScheme.error
            buttonContentColor = MaterialTheme.colorScheme.onError
        }

        remaining <= FREE_TRIAL_RUNNING_LOW -> {
            title = "Бесплатный период"
            message = "Осталось $remaining из $limit бесплатных маршрутов"
            hint = "Оформите подписку заранее, чтобы не потерять возможность добавлять маршруты."
            iconRes = R.drawable.ic_pro_schedule
            tone = MaterialTheme.colorScheme.surfaceContainerHigh
            buttonContentColor = Color(0xFF1B1300)
        }

        else -> {
            title = "Бесплатный период"
            message = "Использовано $used из $limit бесплатных маршрутов"
            hint = "Оформите подписку в любой момент — снимет лимит и откроет синхронизацию."
            iconRes = R.drawable.ic_pro_crown
            tone = null
            buttonContentColor = null
        }
    }

    HomeNoticeCard(
        title = title,
        message = message,
        hint = hint,
        buttonText = "Оформить подписку",
        iconRes = iconRes,
        tone = tone,
        buttonContentColor = buttonContentColor,
        onDismiss = onDismiss,
        onButtonClick = onPurchasesClick,
        extraContent = {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                trackColor = (tone ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.16f),
                color = tone ?: MaterialTheme.colorScheme.primary,
                gapSize = 4.dp,
                drawStopIndicator = {},
                progress = { progress },
            )
        },
    )
}

// ── Карточка «Подписка скоро закончится / закончилась» ──────────────────────
// Живёт в том же месте главного экрана, что и карточка «Не синхронизировано
// маршрутов». Состояния повторяют экран покупок (PurchasesScreen: PurchaseUi).

/** Порог «скоро закончится» — как EXPIRING_SOON_DAYS на экране покупок. */
private const val SUBSCRIPTION_EXPIRING_SOON_DAYS = 7L
private const val SUBSCRIPTION_DAY_MS = 24L * 60 * 60 * 1000

private sealed interface SubscriptionNotice {
    /** Подписка ещё активна, но осталось не больше SUBSCRIPTION_EXPIRING_SOON_DAYS дней. */
    data class ExpiringSoon(val daysLeft: Long) : SubscriptionNotice

    /** Подписка была, но закончилась. */
    data object Expired : SubscriptionNotice
}

private fun subscriptionDaysWord(n: Long): String {
    val nn = n % 100
    val n1 = n % 10
    return when {
        nn in 11..14 -> "дней"
        n1 == 1L -> "день"
        n1 in 2..4 -> "дня"
        else -> "дней"
    }
}

@Composable
private fun SubscriptionNoticeCard(
    notice: SubscriptionNotice?,
    endTime: Long,
    dateAndTimeConverter: DateAndTimeConverter?,
    onDismiss: () -> Unit,
    onPurchasesClick: () -> Unit,
) {
    if (notice == null) return
    val dateText = dateAndTimeConverter?.getDate(endTime) ?: ""

    val title: String
    val message: String
    val hint: String
    val buttonText: String
    val iconRes: Int
    val tone: Color
    val buttonContentColor: Color
    when (notice) {
        is SubscriptionNotice.ExpiringSoon -> {
            title = "Подписка заканчивается"
            message = if (notice.daysLeft <= 0L) {
                "Заканчивается сегодня, $dateText"
            } else {
                "Осталось ${notice.daysLeft} ${subscriptionDaysWord(notice.daysLeft)} — до $dateText"
            }
            hint = "Продлите заранее — новый срок прибавится к текущему, дни не сгорят."
            buttonText = "Продлить"
            iconRes = R.drawable.ic_pro_schedule
            // Тот же «предупреждающий» оранжевый, что у WarningBanner на экране покупок.
            tone = MaterialTheme.colorScheme.surfaceContainerHigh
            buttonContentColor = Color(0xFF1B1300)
        }

        SubscriptionNotice.Expired -> {
            title = "Подписка закончилась"
            message = "Закончилась $dateText"
            hint = "Маршруты и история сохранены. Но добавлять новые и пользоваться синхронизацией нельзя, пока подписка не возобновлена."
            buttonText = "Возобновить"
            iconRes = R.drawable.ic_pro_alert
            // Тот же красный, что у StatusBanner «Подписка истекла» на экране покупок.
            tone = MaterialTheme.colorScheme.error
            buttonContentColor = MaterialTheme.colorScheme.onError
        }
    }

    HomeNoticeCard(
        title = title,
        message = message,
        hint = hint,
        buttonText = buttonText,
        iconRes = iconRes,
        tone = tone,
        buttonContentColor = buttonContentColor,
        onDismiss = onDismiss,
        onButtonClick = onPurchasesClick,
    )
}

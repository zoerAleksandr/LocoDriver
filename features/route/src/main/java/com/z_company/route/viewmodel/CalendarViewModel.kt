package com.z_company.route.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.core.ResultState
import com.z_company.core.sendToSentry
import com.z_company.core.ui.snackbar.ISnackbarManager
import com.z_company.core.util.ConverterLongToTime
import com.z_company.core.util.DateAndTimeConverter
import com.z_company.core.util.friendlyNetworkErrorMessage
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.ReleaseDay
import com.z_company.domain.entities.ReleasePeriod
import com.z_company.domain.entities.ReleaseType
import com.z_company.domain.entities.TagForDay
import com.z_company.domain.entities.route.BasicData
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.UtilsForEntities.calculateWorkTimeWithSettings
import com.z_company.domain.entities.route.UtilsForEntities.getWorkTime
import com.z_company.domain.entities.route.UtilsForEntities.isExtendedServicePhaseTrains
import com.z_company.domain.entities.route.UtilsForEntities.isHeavyTrains
import com.z_company.domain.entities.route.UtilsForEntities.isLongCompositionTrain
import com.z_company.domain.entities.setting.SalarySetting
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.use_cases.CalendarUseCase
import com.z_company.domain.use_cases.ReleaseDayUseCase
import com.z_company.domain.use_cases.PartnerUseCase
import com.z_company.domain.use_cases.PermanentLocoUseCase
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SalarySettingUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.util.currencySymbol
import com.z_company.domain.util.toMoneyString
import com.z_company.repository.SecureTokenStorage
import com.z_company.repository.remote_rest.RoutesManager
import com.z_company.repository.remote_rest.ShareRouteManager
import com.z_company.repository.remote_rest.SyncManager
import com.z_company.route.util.ShareLinkData
import com.z_company.route.viewmodel.home_view_model.OpenRouteFormEvent
import kotlinx.datetime.LocalDate
import com.z_company.domain.util.TimeCalculationContext
import com.z_company.domain.util.displayTimeZone
import kotlinx.datetime.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.coroutines.cancellation.CancellationException

/**
 * ViewModel экрана «Календарь» — объединяет поездки (маршруты) и отвлечения
 * (личные дни: отпуск/больничный/…) в одном месяце.
 *
 * Данные грузятся так же, как в старом «Графике» (WorkScheduleViewModel):
 *   • маршруты месяца → [CalendarUiState.tripsByDay] (по дню явки)
 *   • дни-отвлечения из [MonthOfYear.days] → [CalendarUiState.absenceByDay]
 *   • суммарное отработанное время → [CalendarUiState.totalWorkedText]
 */
class CalendarViewModel : ViewModel(), KoinComponent {
    private val settingsUseCase: SettingsUseCase by inject()
    private val salarySettingUseCase: SalarySettingUseCase by inject()
    private val calendarUseCase: CalendarUseCase by inject()
    private val routeUseCase: RouteUseCase by inject()
    private val partnerUseCase: PartnerUseCase by inject()
    private val permanentLocoUseCase: PermanentLocoUseCase by inject()
    private val releaseDayUseCase: ReleaseDayUseCase by inject()
    private val routeHelper: RouteActionsHelper by inject()
    private val reviewPromptHelper: ReviewPromptHelper by inject()
    private val snackbarManager: ISnackbarManager by inject()
    private val secureTokenStorage: SecureTokenStorage by inject()
    private val routesManager: RoutesManager by inject()
    private val shareRouteManager: ShareRouteManager by inject()
    private val sharedPrefs: SharedPreferencesRepositories by inject()
    private val syncManager: SyncManager by inject()

    private val _uiState = MutableStateFlow(CalendarUiState())
    val uiState: StateFlow<CalendarUiState> = _uiState.asStateFlow()

    // Режим планирования маршрутов: выбор времени явки + мультивыбор дней.
    private val _routePlan = MutableStateFlow(RoutePlanState())
    val routePlan: StateFlow<RoutePlanState> = _routePlan.asStateFlow()

    // Быстрый просмотр маршрута (LongClick) — расчётный отдых, как на Главном/Все маршруты.
    private val _previewRouteUiState = MutableStateFlow(PreviewRouteUiState())
    val previewRouteUiState: StateFlow<PreviewRouteUiState> = _previewRouteUiState.asStateFlow()

    // Эмитит ShareLinkData — UI строит Intent и запускает share-sheet (как в AllRouteScreen).
    private val _shareRouteEvent = MutableSharedFlow<ShareLinkData>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val shareRouteEvent: SharedFlow<ShareLinkData> = _shareRouteEvent.asSharedFlow()

    // Открыть форму маршрута (копия) после проверки подписки.
    private val _openRouteFormEvent = MutableSharedFlow<OpenRouteFormEvent>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val openRouteFormEvent: SharedFlow<OpenRouteFormEvent> = _openRouteFormEvent.asSharedFlow()

    private val _duplicatePlannedRoute = MutableStateFlow<DuplicatePlannedRouteState?>(null)
    val duplicatePlannedRoute: StateFlow<DuplicatePlannedRouteState?> = _duplicatePlannedRoute.asStateFlow()

    fun dismissDuplicatePlannedRoute() { _duplicatePlannedRoute.value = null }

    // Пачка маршрутов не помещается в бесплатный лимит — показываем диалог
    // прямо на Календаре. Раньше тут был только snackbar, а на этом экране нет
    // SnackbarHost, поэтому сообщение всплывало лишь при возврате на Главный,
    // и маршруты «просто не создавались» без объяснений.
    private val _subscriptionLimit = MutableStateFlow<SubscriptionLimitState?>(null)
    val subscriptionLimit: StateFlow<SubscriptionLimitState?> = _subscriptionLimit.asStateFlow()

    fun dismissSubscriptionLimit() { _subscriptionLimit.value = null }

    private var userSettings: UserSettings? = null
    private var salarySetting: SalarySetting? = null
    private var converter: DateAndTimeConverter? = null
    private var currentMonth: MonthOfYear? = null

    fun formatWorkTime(millis: Long?): String =
        if (userSettings?.isDecimalTime == true) ConverterLongToTime.getTimeInStringDecimalFormat(millis)
        else ConverterLongToTime.getTimeInStringFormat(millis)

    /** Удалить маршрут (soft-delete + синхронизация), затем обновить месяц. */
    fun deleteRoute(route: Route) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationMessage = "Удаляем маршрут…") }
            try {
                routeUseCase.markAsRemoved(route)
                    .first { it is ResultState.Success || it is ResultState.Error }
                loadMonth()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "deleteRoute")
                snackbarManager.show("Не удалось удалить маршрут")
            } finally {
                _uiState.update { it.copy(operationMessage = null) }
            }
        }
    }

    /** Перечитать текущий месяц (маршруты + отвлечения). Вызывается при возврате
     *  с дочерних экранов, чтобы новые события отобразились. */
    fun reload() {
        if (currentMonth == null) return
        viewModelScope.launch { runCatching { loadMonth() } }
    }

    fun prepareScreen() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val setting = settingsUseCase.getUserSettingFlow().first()
                userSettings = setting
                salarySetting = runCatching { salarySettingUseCase.salarySettingFlow().first() }.getOrNull()
                converter = DateAndTimeConverter(setting)
                currentMonth = setting.selectMonthOfYear
                loadMonth()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "prepareScreen")
                snackbarManager.show("Ошибка загрузки: ${t.message ?: t::class.simpleName}")
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    /** Переключить месяц на соседний (delta = -1 / +1), если он есть в производственном календаре. */
    fun shiftMonth(delta: Int) {
        val month = currentMonth ?: return
        var y = month.year
        var m = month.month + delta
        if (m < 0) { m = 11; y -= 1 }
        if (m > 11) { m = 0; y += 1 }
        setMonth(y, m)
    }

    private fun setMonth(year: Int, monthIndex: Int) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val list = calendarUseCase.loadFlowMonthOfYearListState().first()
                val found = list.find { it.year == year && it.month == monthIndex }
                if (found == null) {
                    snackbarManager.show("Нет данных календаря за этот месяц")
                    _uiState.update { it.copy(isLoading = false) }
                    return@launch
                }
                settingsUseCase.setCurrentMonthOfYear(found).first { it !is ResultState.Loading }
                currentMonth = found
                loadMonth()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "setMonth")
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    // ── Планирование маршрутов ───────────────────────────────────
    /** Войти в режим планирования и сразу сохранить выбранный в календаре день. */
    fun enterRoutePlan(initialDay: Int) {
        val times = userSettings?.standardTimesStartWork.orEmpty()
        _routePlan.value = RoutePlanState(
            active = true,
            timeOptions = times.map { TimeOption(it, ConverterLongToTime.getTimeInStringFormat(it).trim()) },
            activeTime = null,
            plannedDays = emptyMap(),
            initialDay = initialDay,
            suggestedWorkDuration = userSettings?.defaultWorkTime ?: 43_200_000L,
        )
    }

    fun exitRoutePlan() {
        _routePlan.value = RoutePlanState()
    }

    // Смена активного времени — влияет только на дни, которые будут отмечены
    // ПОСЛЕ этого. Уже отмеченные дни хранят своё время в plannedDays и не трогаются.
    fun pickPlanTime(millis: Long) = _routePlan.update { state ->
        state.copy(
            activeTime = millis,
            plannedDays = if (state.plannedDays.isEmpty() && state.initialDay != null) {
                mapOf(state.initialDay to millis)
            } else state.plannedDays,
        )
    }

    /** Добавить своё время явки в список чипов, выбрать его и сохранить в настройки. */
    fun addCustomPlanTime(hour: Int, minute: Int) {
        val millis = hour * 3_600_000L + minute * 60_000L
        _routePlan.update { s ->
            val opts = if (s.timeOptions.any { it.millis == millis }) s.timeOptions
            else (s.timeOptions + TimeOption(millis, ConverterLongToTime.getTimeInStringFormat(millis).trim()))
                .sortedBy { it.millis }
            s.copy(
                timeOptions = opts,
                activeTime = millis,
                plannedDays = if (s.plannedDays.isEmpty() && s.initialDay != null) {
                    mapOf(s.initialDay to millis)
                } else s.plannedDays,
            )
        }
        viewModelScope.launch {
            runCatching {
                val current = settingsUseCase.getUserSettingFlow().first()
                if (!current.standardTimesStartWork.contains(millis)) {
                    val updated = current.copy(
                        standardTimesStartWork = (current.standardTimesStartWork + millis).sorted()
                    )
                    settingsUseCase.saveLocalEdit(updated).first { it !is ResultState.Loading }
                    userSettings = updated
                }
            }
        }
    }

    /** Тап по дню в режиме планирования: отметить/снять день. */
    fun toggleDayPlan(day: Int) {
        val s = _routePlan.value
        if (s.activeTime == null) return
        // На отвлечение (отпуск/больничный/…) маршрут ставить нельзя. Но «Выходной» —
        // это перенос выходного дня, работа в него допустима (оплата ×2), поэтому явку
        // в такой день разрешаем.
        val absence = _uiState.value.absenceByDay[day]
        if (absence != null && absence.type != ReleaseType.DayOff) return
        val time = s.activeTime ?: return
        val days = s.plannedDays.toMutableMap()
        // Повторный тап по уже отмеченному дню — снять отметку. Иначе — отметить
        // днём текущим активным временем (зафиксировать его за этим днём).
        if (days.remove(day) == null) days[day] = time
        _routePlan.value = s.copy(plannedDays = days)
    }

    /** Создать черновики маршрутов по запланированным дням и остаться на календаре. */
    fun createPlannedRoutes(workDuration: Long?) {
        val plan = _routePlan.value
        val m = currentMonth ?: return
        val conv = converter ?: return
        if (plan.plannedDays.isEmpty()) {
            exitRoutePlan()
            return
        }
        viewModelScope.launch {
            try {
                // Гейт на всю пачку: newRouteClick() отвечает только за «ещё один
                // маршрут», и без подписки цикл ниже создал бы сколько угодно.
                when (val gate = routeHelper.canCreateRoutes(plan.plannedDays.size)) {
                    is RouteActionsHelper.BatchRoutesResult.LimitExceeded -> {
                        _subscriptionLimit.value = SubscriptionLimitState(
                            requested = gate.requested,
                            remaining = gate.remaining,
                        )
                        return@launch
                    }
                    is RouteActionsHelper.BatchRoutesResult.Error -> {
                        snackbarManager.show("Не удалось проверить подписку")
                        return@launch
                    }
                    is RouteActionsHelper.BatchRoutesResult.Allowed -> { /* можно создавать */ }
                }
                val routes = plan.plannedDays.toSortedMap().map { (day, time) ->
                    val hour = ConverterLongToTime.getHour(time)
                    val minute = ConverterLongToTime.getRemainingMinuteFromHour(time)
                    val start = conv.toEpochMillis(m.year, m.month, day, hour, minute)
                    Route(basicData = BasicData(timeStartWork = start, timeEndWork = workDuration?.let(start::plus)))
                }
                val existing = routeUseCase.getListRoutes().firstOrNull { old ->
                    routes.any { candidate ->
                        old.basicData.timeStartWork != null &&
                            candidate.basicData.timeStartWork != null &&
                            normalizeToMinute(old.basicData.timeStartWork!!) == normalizeToMinute(candidate.basicData.timeStartWork!!)
                    }
                }
                if (existing != null) {
                    _duplicatePlannedRoute.value = DuplicatePlannedRouteState(existing, routes)
                    return@launch
                }
                savePlannedRoutes(routes)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "createPlannedRoutes")
                snackbarManager.show("Ошибка создания маршрутов")
            }
        }
    }

    fun replaceDuplicateAndCreate(state: DuplicatePlannedRouteState) {
        _duplicatePlannedRoute.value = null
        viewModelScope.launch {
            routeUseCase.removeRoute(state.existingRoute).first { it is ResultState.Success || it is ResultState.Error }
            savePlannedRoutes(state.routes)
        }
    }

    fun keepDuplicateAndCreate(state: DuplicatePlannedRouteState) {
        _duplicatePlannedRoute.value = null
        viewModelScope.launch { savePlannedRoutes(state.routes) }
    }

    private suspend fun savePlannedRoutes(routes: List<Route>) {
        _uiState.update { it.copy(operationMessage = "Создаём маршруты…\nЭто может занять несколько секунд") }
        try {
            var created = 0
            // Постоянный напарник и постоянный локомотив добавляются в каждый
            // создаваемый маршрут.
            val permanentPartner = partnerUseCase.getPermanent()
            for (route in routes) {
                val res = routeUseCase.saveRoute(
                    permanentLocoUseCase.withPermanentLoco(
                        PartnerUseCase.withPermanentPartner(route, permanentPartner)
                    )
                )
                    .first { it is ResultState.Success || it is ResultState.Error }
                if (res is ResultState.Success) created++
            }
            val left = routeHelper.freeRoutesLeft()
            snackbarManager.show(
                if (left == null) "Создано черновиков маршрутов: $created"
                else "Создано черновиков маршрутов: $created. " +
                    "Осталось бесплатных: $left из ${RouteActionsHelper.FREE_ROUTES_LIMIT}"
            )
            exitRoutePlan()
            loadMonth()
            if (created > 0) reviewPromptHelper.onRouteSaved()
        } finally {
            _uiState.update { it.copy(operationMessage = null) }
        }
    }

    private fun normalizeToMinute(timeMs: Long): Long = (timeMs / 60_000L) * 60_000L

    /** Удалить отвлечение только за один день. */
    fun deleteAbsenceDay(day: Int) = deleteAbsenceDates(listOf(day))

    /** Удалить весь период отвлечения (диапазон дней одного типа). */
    fun deleteAbsencePeriod(startDay: Int, endDay: Int) =
        deleteAbsenceDates((minOf(startDay, endDay)..maxOf(startDay, endDay)).toList())

    private fun deleteAbsenceDates(days: List<Int>) {
        val m = currentMonth ?: return
        if (days.isEmpty()) return
        viewModelScope.launch {
            try {
                val dates = days.map { LocalDate(m.year, m.month + 1, it) }
                val deleteResult = releaseDayUseCase
                    .deletePeriod(ReleasePeriod(days = dates, type = null))
                    .first { it is ResultState.Success || it is ResultState.Error }
                if (deleteResult is ResultState.Success) autoPushSettings()
                // Синхронизируем месяц в настройки, чтобы зарплата/норма увидели удаление.
                runCatching {
                    calendarUseCase.loadFlowMonthOfYearListState().first()
                        .find { it.year == m.year && it.month == m.month }
                }.getOrNull()?.let { merged ->
                    settingsUseCase.setCurrentMonthOfYear(merged).first { it !is ResultState.Loading }
                }
                loadMonth()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "deleteAbsenceDates")
                snackbarManager.show("Не удалось удалить отвлечение")
            }
        }
    }

    /** Добавить «Выходной» на выбранный день (личный день отдыха, ×2 тариф). */
    fun addDayOff(day: Int) {
        val m = currentMonth ?: return
        viewModelScope.launch {
            try {
                val date = LocalDate(m.year, m.month + 1, day)
                val saveResult = releaseDayUseCase.savePeriod(
                    ReleasePeriod(days = listOf(date), type = ReleaseType.DayOff)
                ).first { it is ResultState.Success || it is ResultState.Error }
                if (saveResult is ResultState.Success) autoPushSettings()
                // Синхронизируем объединённый месяц (с отвлечениями) в settings.selectMonthOfYear —
                // именно оттуда расчёт зарплаты/нормы читает дни, поэтому без этого ×2 за DayOff
                // не применится.
                runCatching {
                    calendarUseCase.loadFlowMonthOfYearListState().first()
                        .find { it.year == m.year && it.month == m.month }
                }.getOrNull()?.let { merged ->
                    settingsUseCase.setCurrentMonthOfYear(merged).first { it !is ResultState.Loading }
                }
                loadMonth()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "addDayOff")
                snackbarManager.show("Не удалось добавить выходной")
            }
        }
    }

    /**
     * Добавить «Технические занятия» на выбранный день с указанным числом часов.
     * Часы оплачиваются по среднему часу отдельной строкой в расчётном листе,
     * на норму не влияют. Заменяет любое существующее отвлечение на этот день.
     */
    fun addTechnicalStudy(day: Int, hours: Double) {
        val m = currentMonth ?: return
        if (hours <= 0.0) return
        viewModelScope.launch {
            try {
                val date = LocalDate(m.year, m.month + 1, day)
                // Убираем любое отвлечение, ранее стоявшее на этот день.
                releaseDayUseCase.deletePeriod(ReleasePeriod(days = listOf(date), type = null))
                    .first { it is ResultState.Success || it is ResultState.Error }
                val releaseDay = ReleaseDay(
                    year = m.year,
                    month = m.month,
                    dayOfMonth = day,
                    releaseType = ReleaseType.TechnicalStudy,
                    hours = hours,
                )
                val saveResult = releaseDayUseCase.saveAll(listOf(releaseDay))
                    .first { it is ResultState.Success || it is ResultState.Error }
                if (saveResult is ResultState.Success) autoPushSettings()
                // Синхронизируем объединённый месяц в settings.selectMonthOfYear —
                // оттуда расчёт зарплаты читает часы техзанятий (Day.hours).
                runCatching {
                    calendarUseCase.loadFlowMonthOfYearListState().first()
                        .find { it.year == m.year && it.month == m.month }
                }.getOrNull()?.let { merged ->
                    settingsUseCase.setCurrentMonthOfYear(merged).first { it !is ResultState.Loading }
                }
                loadMonth()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "addTechnicalStudy")
                snackbarManager.show("Не удалось добавить технические занятия")
            }
        }
    }

    private fun autoPushSettings() {
        sharedPrefs.setSettingsSyncPending(true)
        viewModelScope.launch(Dispatchers.IO) {
            val token = secureTokenStorage.getAuthBearerTokenFlow().first() ?: return@launch
            syncManager.autoPushSettings("Bearer $token").collect {}
        }
    }

    // ── Быстрый просмотр маршрута (LongClick) ────────────────────
    /** Домашний отдых (расчётный) для быстрого просмотра. */
    fun calculationHomeRest(route: Route?) {
        viewModelScope.launch {
            routeHelper.calculationHomeRest(route).collect { result ->
                if (result is ResultState.Success) {
                    _previewRouteUiState.update { it.copy(homeRest = result.data?.endTime, minHomeRest = result.data?.minEndTime) }
                }
            }
        }
    }

    /** Фактический отдых до следующей явки — для быстрого просмотра. */
    fun calculationActualRest(route: Route?) {
        _previewRouteUiState.update { it.copy(actualRestDuration = null, actualRestUntil = null) }
        viewModelScope.launch {
            routeHelper.calculationActualRest(route).collect { result ->
                if (result is ResultState.Success) {
                    _previewRouteUiState.update {
                        it.copy(
                            actualRestDuration = result.data?.first,
                            actualRestUntil = result.data?.second,
                        )
                    }
                }
            }
        }
    }

    fun setFavoriteRoute(route: Route) {
        viewModelScope.launch {
            routeHelper.setFavoriteRoute(route).collect { result ->
                when (result) {
                    is ResultState.Success -> {
                        val text = if (result.data) "Маршрут добавлен в избранное"
                        else "Маршрут удален из избранного"
                        snackbarManager.show(text)
                        loadMonth()
                    }
                    is ResultState.Error -> {
                        snackbarManager.show(
                            friendlyNetworkErrorMessage(result.entity.message ?: result.entity.throwable?.message, "Ошибка")
                        )
                    }
                    is ResultState.Loading -> Unit
                }
            }
        }
    }

    /** Публичная ссылка на маршрут → эмит [shareRouteEvent] (UI строит Intent). */
    fun shareRoute(route: Route) {
        viewModelScope.launch {
            try {
                val rawToken = secureTokenStorage.getAuthBearerTokenFlow().first()
                if (rawToken.isNullOrBlank()) {
                    snackbarManager.show("Неавторизованный пользователь")
                    return@launch
                }
                shareRouteManager.createShareLink(route, "Bearer $rawToken").collect { result ->
                    when (result) {
                        is ResultState.Success -> {
                            _shareRouteEvent.emit(ShareLinkData.fromRoute(route, result.data))
                        }
                        is ResultState.Error -> {
                            val raw = result.entity.message ?: result.entity.throwable?.message
                            snackbarManager.show(
                                friendlyNetworkErrorMessage(raw, "Не удалось создать ссылку")
                            )
                        }
                        is ResultState.Loading -> Unit
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                t.sendToSentry("CalendarViewModel", "shareRoute")
                snackbarManager.show(
                    friendlyNetworkErrorMessage(t.message, "Не удалось создать ссылку")
                )
            }
        }
    }

    fun syncRoute(route: Route) {
        viewModelScope.launch {
            // Сначала авторизация: без токена сразу подсказываем войти в аккаунт
            // и не идём в сеть.
            val token = secureTokenStorage.getAuthBearerTokenFlow().first()
            if (token.isNullOrBlank()) {
                snackbarManager.show("Войдите в аккаунт, чтобы синхронизировать маршрут")
                return@launch
            }
            // Синхронизация — платная функция. Без активной подписки ручной
            // upload в облако запрещён (см. RouteActionsHelper.hasActiveSubscription).
            if (!routeHelper.hasActiveSubscription()) {
                snackbarManager.show("Синхронизация доступна по подписке")
                return@launch
            }
            val label = SyncManager.routeLabel(route)
            routesManager.saveRouteInRemote(route, "Bearer $token").collect { resultState ->
                when (resultState) {
                    is ResultState.Success -> {
                        routeUseCase.setSynchronizedRoute(route.basicData.id).first()
                        val warnings = resultState.data.warnings
                        if (warnings.isNotEmpty()) {
                            snackbarManager.show(
                                message = "$label сохранен с предупреждениями:\n${warnings.joinToString("\n")}",
                                duration = androidx.compose.material3.SnackbarDuration.Long,
                            )
                        } else {
                            snackbarManager.show("Маршрут сохранен в облаке")
                        }
                        loadMonth()
                    }
                    is ResultState.Error -> {
                        val errorMsg = friendlyNetworkErrorMessage(resultState.entity.message ?: resultState.entity.throwable?.message, "Ошибка синхронизации")
                        snackbarManager.show(
                            message = "$label: $errorMsg",
                            duration = androidx.compose.material3.SnackbarDuration.Long,
                        )
                    }
                    is ResultState.Loading -> Unit
                }
            }
        }
    }

    /** Создать копию маршрута (с проверкой подписки) → эмит [openRouteFormEvent]. */
    fun makeCopyRoute(basicId: String) {
        viewModelScope.launch {
            when (val decision = routeHelper.newRouteClick(basicId = basicId, isMakeCopy = true)) {
                is RouteActionsHelper.NewRouteResult.ShowNewRouteScreen -> {
                    _openRouteFormEvent.emit(OpenRouteFormEvent(decision.basicId, decision.isMakeCopy))
                }
                is RouteActionsHelper.NewRouteResult.NeedSubscribeDialog,
                is RouteActionsHelper.NewRouteResult.AlertSubscribeDialog -> {
                    snackbarManager.show("Создание маршрутов доступно по подписке")
                }
                is RouteActionsHelper.NewRouteResult.Error -> {
                    snackbarManager.show("Не удалось проверить подписку")
                }
            }
        }
    }

    private suspend fun loadMonth() {
        val baseMonth = currentMonth ?: return
        val setting = userSettings ?: return
        val conv = converter ?: return
        val context = TimeCalculationContext.from(setting)

        // Обновляем настройки зарплаты — средний час мог измениться (например,
        // пользователь вернулся с экрана настроек ЗП). Нужен для показа
        // начисления за техзанятия в пикере.
        salarySetting = runCatching { salarySettingUseCase.salarySettingFlow().first() }
            .getOrNull() ?: salarySetting

        // Берём месяц из реактивного календаря (там объединены производственный
        // календарь + личные отвлечения из ReleaseDay), чтобы отвлечения
        // отображались и обновлялись после добавления.
        val month = runCatching {
            calendarUseCase.loadFlowMonthOfYearListState().first()
                .find { it.year == baseMonth.year && it.month == baseMonth.month }
        }.getOrNull() ?: baseMonth

        withContext(Dispatchers.IO) {
            // Календарная дата должна совпадать с вводом и отображением явки.
            // Для РФ это МСК даже если настройки расчётов переходящих маршрутов
            // используют локальный часовой пояс (например, Красноярск).
            val calendarContext = context.copy(
                crossMonthTZ = TimeZone.of(setting.displayTimeZone())
            )
            val result = routeUseCase.listRoutesByMonth(month, calendarContext)
                .first { it is ResultState.Success || it is ResultState.Error }

            val routes: List<Route> = when (result) {
                is ResultState.Success -> result.data
                else -> emptyList()
            }

            // Поездки по дню явки (только в текущем месяце по TZ пользователя).
            val tripsByDay = mutableMapOf<Int, MutableList<TripInfo>>()
            val routesByDay = mutableMapOf<Int, MutableList<Route>>()
            routes.forEach { route ->
                val start = route.basicData.timeStartWork ?: return@forEach
                if (conv.getMonthIndex(start) != month.month) return@forEach
                val day = conv.getDayOfMonth(start)
                routesByDay.getOrPut(day) { mutableListOf() }.add(route)
                val hours = route.getWorkTime()
                tripsByDay.getOrPut(day) { mutableListOf() }.add(
                    TripInfo(
                        routeId = route.basicData.id,
                        startTime = start,
                        timeText = conv.getTime(start),
                        dateText = "${two(day)}.${two(month.month + 1)}",
                        number = route.basicData.number?.let { "Поездка №$it" } ?: "Поездка",
                        hoursText = ConverterLongToTime.getTimeInStringFormat(hours).trim(),
                        isFavorite = route.basicData.isFavorite,
                        isSynchronized = route.basicData.isSynchronized,
                    )
                )
            }
            tripsByDay.values.forEach { list -> list.sortBy { it.startTime } }
            routesByDay.values.forEach { list -> list.sortBy { it.basicData.timeStartWork } }

            // Отвлечения по дню — с группировкой в периоды (подряд идущие дни
            // одного типа). Для каждого дня храним и его период (диапазон, всего
            // дней/часов), чтобы показать «всё отвлечение» и удалить целиком.
            val absenceByDay = mutableMapOf<Int, AbsenceInfo>()
            val tagByDay = month.days.associate { it.dayOfMonth to it.tag }
            val relByDay = month.days
                .filter { it.isReleaseDay && it.releaseType != null }
                .associate { it.dayOfMonth to (it.releaseType ?: ReleaseType.Other) }
            // Явно заданные часы техзанятий по дням (для отображения в карточке).
            val techHoursByDay = month.days
                .filter { it.isReleaseDay && it.releaseType == ReleaseType.TechnicalStudy }
                .associate { it.dayOfMonth to (it.hours ?: 0.0) }
            val sortedRel = relByDay.keys.sorted()
            var ri = 0
            while (ri < sortedRel.size) {
                val startDay = sortedRel[ri]
                val type = relByDay.getValue(startDay)
                var rj = ri
                while (rj + 1 < sortedRel.size &&
                    sortedRel[rj + 1] == sortedRel[rj] + 1 &&
                    relByDay[sortedRel[rj + 1]] == type
                ) rj++
                val endDay = sortedRel[rj]
                val periodHours = (startDay..endDay).sumOf { d ->
                    releaseHoursForDay(
                        type,
                        kotlinx.datetime.LocalDate(month.year, month.month + 1, d),
                        tagByDay[d] ?: TagForDay.WORKING_DAY,
                    )
                }
                // Для техзанятий — часы задаёт пользователь (Day.hours), а не тег дня.
                val isTech = type == ReleaseType.TechnicalStudy
                val customPeriodHours = if (isTech)
                    (startDay..endDay).sumOf { d -> techHoursByDay[d] ?: 0.0 } else null
                for (d in startDay..endDay) {
                    absenceByDay[d] = AbsenceInfo(
                        type = type,
                        label = type.text,
                        hoursPerDay = releaseHoursForDay(
                            type,
                            kotlinx.datetime.LocalDate(month.year, month.month + 1, d),
                            tagByDay[d] ?: TagForDay.WORKING_DAY,
                        ),
                        periodStart = startDay,
                        periodEnd = endDay,
                        periodDays = endDay - startDay + 1,
                        periodHours = periodHours,
                        customHoursPerDay = if (isTech) techHoursByDay[d] ?: 0.0 else null,
                        customPeriodHours = customPeriodHours,
                    )
                }
                ri = rj + 1
            }

            // ВАЖНО: считаем за отображаемый месяц (month), а не за settings.selectMonthOfYear —
            // иначе при листании месяцев часы берутся за исходный месяц и дают 00:00.
            val totalWorked = routes.calculateWorkTimeWithSettings(
                monthOfYear = month,
                userSettings = setting,
                currentTimeInMillis = System.currentTimeMillis(),
            )

            // Праздничные дни (тег HOLIDAY производственного календаря) — для выделения
            // и подписи. Названия — из региональных праздников (если задан регион).
            val holidayDays = month.days
                .filter { it.tag == TagForDay.HOLIDAY }
                .map { it.dayOfMonth }
                .toSet()
            // Названия: сначала региональные (из БД, специфичны для региона),
            // затем федеральные фиксированные (ст.112 ТК РФ) — зашиты на клиенте,
            // т.к. на сервере у производственного календаря имён нет, только теги.
            // Названия региональных праздников — из ЛОКАЛЬНОЙ БД (заполняется при
            // выборе региона в настройках). Без сети → без задержки загрузки месяца.
            val regionalNames: Map<Int, String> = setting.region?.let { region ->
                runCatching {
                    calendarUseCase.getRegionalHolidays(region, month.year)
                        .filter { it.month == month.month }
                        .associate { it.dayOfMonth to it.name }
                }.getOrDefault(emptyMap())
            } ?: emptyMap()
            val country = setting.region?.substringBefore("-")?.uppercase() ?: "RU"
            val holidayNames: Map<Int, String> = buildMap {
                holidayDays.forEach { day ->
                    val name = regionalNames[day]
                        ?: if (country == "RU") RU_FEDERAL_HOLIDAY_NAMES[month.month to day] else null
                    if (name != null) put(day, name)
                }
            }

            val today = todayIfCurrentMonth(month, conv)
            val tripCount = tripsByDay.values.sumOf { it.size }

            // Данные для быстрого просмотра (LongClick по маршруту): признаки
            // тяжеловесности/удлинения/расширенного плеча + оплата за смену.
            // Считаем только если есть salarySetting (иначе шторка покажет базовые данные).
            val salary = salarySetting
            val routeFlags: Map<String, RouteQuickFlags> = if (salary != null) {
                routes.associate { route ->
                    route.basicData.id to RouteQuickFlags(
                        isHeavyTrains = isHeavyTrains(salary, route, userSettings?.servicePhases.orEmpty()),
                        isLongCompositionTrain = isLongCompositionTrain(salary, route, userSettings?.servicePhases.orEmpty()),
                        isExtendedServicePhaseTrains = isExtendedServicePhaseTrains(salary, route),
                    )
                }
            } else emptyMap()

            val routePayments: Map<String, String> = if (salary != null) {
                // Для переотдыха первому маршруту месяца нужен последний
                // маршрут предыдущего (отдых в ПО на стыке месяцев).
                val candidates = routes + routeUseCase.adjacentRoutesOfMonthFlow(month, calendarContext).first()
                val currency = currencySymbol(setting.country)
                buildMap {
                    routes.forEach { route ->
                        val total = runCatching {
                            computeRouteTotalPayment(route, setting, salary, candidates)
                        }.onFailure { it.sendToSentry("CalendarViewModel", "routePayments") }
                            .getOrNull()
                        if (total != null) put(route.basicData.id, total.toMoneyString(currency))
                    }
                }
            } else emptyMap()

            _uiState.update {
                it.copy(
                    isLoading = false,
                    year = month.year,
                    month = month.month,
                    monthLabelUpper = monthLabel(month.month, month.year).uppercase(),
                    monthLabelNormal = monthLabel(month.month, month.year),
                    totalWorkedText = ConverterLongToTime.getTimeInStringFormat(totalWorked).trim(),
                    summaryText = buildSummary(tripCount, absenceByDay),
                    tripsByDay = tripsByDay,
                    routesByDay = routesByDay,
                    absenceByDay = absenceByDay,
                    holidayDays = holidayDays,
                    holidayNames = holidayNames,
                    monthData = month,
                    offsetInMoscow = setting.timeZone,
                    minTimeRest = setting.minTimeRestPointOfTurnover,
                    routeFlags = routeFlags,
                    routePayments = routePayments,
                    dateAndTimeConverter = conv,
                    timeContext = context,
                    today = today,
                    averagePaymentHour = salarySetting?.averagePaymentHour ?: 0.0,
                    currencySymbol = currencySymbol(setting.country),
                )
            }
        }
    }

    // ── helpers ──────────────────────────────────────────────────
    private fun two(v: Int): String = if (v < 10) "0$v" else v.toString()

    private fun releaseHoursForDay(
        type: ReleaseType,
        date: kotlinx.datetime.LocalDate,
        tag: TagForDay,
    ): Int =
        // «Выходной» — не норма-часы, а ×2 тариф при работе; часы не показываем.
        // Для командировки показываем справочные часы по рабочим дням,
        // хотя оплачиваются маршруты отдельно по среднему часу.
        if (type == ReleaseType.DayOff || type == ReleaseType.TechnicalStudy) {
            // Техзанятия — часы задаёт пользователь (Day.hours), норма-часы не считаем.
            0
        } else sharedPrefs.getWorkScheduleProfile().effectiveHours(date, tag)

    private fun todayIfCurrentMonth(month: MonthOfYear, conv: DateAndTimeConverter): Int? {
        val now = System.currentTimeMillis()
        return if (conv.getMonthIndex(now) == month.month) conv.getDayOfMonth(now) else null
    }

    private fun monthLabel(monthIndex: Int, year: Int): String {
        val names = listOf(
            "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
            "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь"
        )
        val name = names.getOrElse(monthIndex) { "" }
        return "$name $year"
    }

    private fun buildSummary(tripCount: Int, absence: Map<Int, AbsenceInfo>): String {
        val parts = mutableListOf<String>()
        parts.add("$tripCount ${plural(tripCount, "поездка", "поездки", "поездок")}")
        val vacation = absence.values.count { it.type == ReleaseType.Vacation }
        val sick = absence.values.count { it.type == ReleaseType.SickLeave }
        if (vacation > 0) parts.add("$vacation ${plural(vacation, "день", "дня", "дней")} отпуска")
        if (sick > 0) parts.add("$sick ${plural(sick, "больничный", "больничных", "больничных")}")
        return parts.joinToString(" · ")
    }

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val m10 = n % 10
        val m100 = n % 100
        return when {
            m100 in 11..14 -> many
            m10 == 1 -> one
            m10 in 2..4 -> few
            else -> many
        }
    }
}

/** Полное состояние экрана «Календарь». */
data class CalendarUiState(
    val isLoading: Boolean = true,
    /** Блокирующая операция над маршрутами, для которой нужен явный прогресс. */
    val operationMessage: String? = null,
    val year: Int = 0,
    val month: Int = 0,                 // 0-based
    val monthLabelUpper: String = "",   // "МАЙ 2026"
    val monthLabelNormal: String = "",  // "Май 2026"
    val totalWorkedText: String = "00:00",
    val summaryText: String = "",
    val tripsByDay: Map<Int, List<TripInfo>> = emptyMap(),
    val routesByDay: Map<Int, List<Route>> = emptyMap(), // полные маршруты (для item как на главном)
    val absenceByDay: Map<Int, AbsenceInfo> = emptyMap(),
    val holidayDays: Set<Int> = emptySet(),        // дни с тегом HOLIDAY
    val holidayNames: Map<Int, String> = emptyMap(), // день → название праздника (если есть)
    val monthData: MonthOfYear? = null,
    val offsetInMoscow: Long = 0L,
    val minTimeRest: Long = 0L,                       // норма отдыха в ПО (для быстрого просмотра)
    val routeFlags: Map<String, RouteQuickFlags> = emptyMap(), // id → признаки (для быстрого просмотра)
    val routePayments: Map<String, String> = emptyMap(),       // id → оплата за смену (форматированная)
    val dateAndTimeConverter: DateAndTimeConverter? = null,
    val timeContext: TimeCalculationContext? = null,
    val today: Int? = null,
    val averagePaymentHour: Double = 0.0,   // средний час из настроек ЗП (для техзанятий)
    val currencySymbol: String = "₽",
)

/** Признаки маршрута для быстрого просмотра (LongClick): чипы в шапке шторки. */
data class RouteQuickFlags(
    val isHeavyTrains: Boolean = false,
    val isLongCompositionTrain: Boolean = false,
    val isExtendedServicePhaseTrains: Boolean = false,
)

/** Поездка (маршрут) для ячейки/детализации дня. */
data class TripInfo(
    val routeId: String,
    val startTime: Long,
    val timeText: String,   // "07:45"
    val dateText: String,   // "15.05"
    val number: String?,    // "Поездка №115"
    val hoursText: String,  // "04:35"
    val isFavorite: Boolean,
    val isSynchronized: Boolean,
)

/** Отвлечение (личный день) для ячейки/детализации дня. */
data class AbsenceInfo(
    val type: ReleaseType,
    val label: String,       // "Отпуск"
    val hoursPerDay: Int,    // норма-часы за этот день (0 в выходной/праздник)
    val periodStart: Int,    // начало непрерывного периода этого типа
    val periodEnd: Int,      // конец периода
    val periodDays: Int,     // всего дней в периоде
    val periodHours: Int,    // всего норма-часов за период
    // Для «Технических занятий» — введённые пользователем часы (Double), которые
    // отображаются вместо норма-часов дня. Для остальных типов null.
    val customHoursPerDay: Double? = null,
    val customPeriodHours: Double? = null,
)

/**
 * Названия федеральных праздников РФ (ст.112 ТК РФ) по фиксированным датам.
 * Ключ — (месяц 0-based, число). Переносы выходных сюда не входят — у них
 * нет собственного названия (покажется «Праздничный день»).
 */
internal val RU_FEDERAL_HOLIDAY_NAMES: Map<Pair<Int, Int>, String> = buildMap {
    // Январь: новогодние каникулы 1–8, Рождество 7-го
    for (d in 1..8) put(0 to d, "Новогодние каникулы")
    put(0 to 7, "Рождество Христово")
    put(1 to 23, "День защитника Отечества")
    put(2 to 8, "Международный женский день")
    put(4 to 1, "Праздник Весны и Труда")
    put(4 to 9, "День Победы")
    put(5 to 12, "День России")
    put(10 to 4, "День народного единства")
}

/** Вариант времени явки в режиме планирования (чип). */
data class TimeOption(val millis: Long, val label: String)

/** Состояние режима планирования маршрутов. */
data class RoutePlanState(
    val active: Boolean = false,
    val timeOptions: List<TimeOption> = emptyList(),
    // Время, выбранное в чипах прямо сейчас — применяется к следующему
    // отмечаемому дню. Смена этого чипа НЕ трогает уже отмеченные дни:
    // у каждого своё время зафиксировано в [plannedDays].
    val activeTime: Long? = null,
    // Отмеченные дни → время явки на этот день (зафиксировано в момент
    // отметки). Разные дни могут иметь разное время.
    val plannedDays: Map<Int, Long> = emptyMap(),
    /** День, выбранный до входа в режим планирования; отмечается после выбора времени. */
    val initialDay: Int? = null,
    // Начальное значение диалога продолжительности перед созданием маршрутов.
    val suggestedWorkDuration: Long = 43_200_000L,
)

/** Пачка маршрутов не помещается в бесплатный лимит: запрошено [requested],
 *  свободно [remaining] из [RouteActionsHelper.FREE_ROUTES_LIMIT]. */
data class SubscriptionLimitState(
    val requested: Int,
    val remaining: Int,
)

data class DuplicatePlannedRouteState(
    val existingRoute: Route,
    val routes: List<Route>,
)

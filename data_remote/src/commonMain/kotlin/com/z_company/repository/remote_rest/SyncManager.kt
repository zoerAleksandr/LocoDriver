@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.z_company.repository.remote_rest

import com.z_company.core.ErrorEntity
import com.z_company.core.ResultState
import com.z_company.core.sendMessageToSentry
import com.z_company.core.sendToSentry
import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.repositories.PartnerRepository
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.repositories.StationNormRepository
import com.z_company.domain.util.LocomotiveSeriesMerge
import com.z_company.domain.util.StationNormMerge
import com.z_company.domain.use_cases.CalendarUseCase
import com.z_company.domain.use_cases.ProductionCalendarUseCase
import com.z_company.domain.use_cases.ReleaseDayUseCase
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SalarySettingUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.entities.route.actualWorkStart
import com.z_company.domain.entities.route.turnaroundWorkStart
import com.z_company.domain.entities.route.Route
import com.z_company.repository.remote_rest.request.ClientInfoRequest
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.sync.Mutex
import kotlin.time.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

// Data class для результата сохранения на сервер (upload).
data class SyncUploadResult(
    var userSettingsSaved: Boolean = false,
    var salarySettingsSaved: Boolean = false,
    var releaseDaysSaved: Boolean = false,
    var routesSavedCount: Int = -1,
    var timestamp: Long? = null,
    var routeWarnings: List<String> = emptyList(),
    var routeErrors: List<String> = emptyList()
)

// Data class для результата загрузки с сервера (download).
data class SyncDownloadResult(
    var userSettingsLoaded: Boolean = false,
    var salarySettingsLoaded: Boolean = false,
    var releaseDaysLoaded: Boolean = false,
    var routesLoadedCount: Int = -1
)

private data class SyncDiagnosticFailure(
    val stage: String,
    val causeType: String,
    val httpStatus: Int? = null,
    val remoteServicePhaseCount: Int? = null,
    val localServicePhaseCount: Int? = null,
)

private fun syncDiagnosticFailure(stage: String, throwable: Throwable?): SyncDiagnosticFailure =
    SyncDiagnosticFailure(
        stage = stage,
        causeType = throwable?.let { it::class.simpleName } ?: "Unknown",
        httpStatus = (throwable as? ResponseException)?.response?.status?.value,
    )

private fun reportPartialSync(
    result: SyncDownloadResult,
    failures: List<SyncDiagnosticFailure>,
) {
    val loadedCount = listOf(
        result.releaseDaysLoaded,
        result.salarySettingsLoaded,
        result.userSettingsLoaded,
        result.routesLoadedCount >= 0,
    ).count { it }
    if (loadedCount == 0) return

    val failedSummary = failures.distinctBy { Triple(it.stage, it.causeType, it.httpStatus) }
        .joinToString("|") { failure ->
            buildString {
                append(failure.stage)
                append(':')
                append(failure.causeType)
                failure.httpStatus?.let { append("/http=").append(it) }
                if (failure.remoteServicePhaseCount != null || failure.localServicePhaseCount != null) {
                    append("/servicePhases=")
                        .append(failure.remoteServicePhaseCount ?: "?")
                        .append("->")
                        .append(failure.localServicePhaseCount ?: "?")
                }
            }
        }.ifEmpty { "unreported" }

    sendMessageToSentry(
        "PartialSync.syncFromRemote failed=$failedSummary " +
            "loaded=releaseDays:${result.releaseDaysLoaded}," +
            "salarySettings:${result.salarySettingsLoaded}," +
            "userSettings:${result.userSettingsLoaded}," +
            "routes:${result.routesLoadedCount >= 0}"
    )
}

// Data class для результата ДВУСТОРОННЕЙ синхронизации (одна кнопка «Синхронизация»).
// Настройки/отвлечения синхронизируются в обе стороны; для маршрутов ведём отдельные
// счётчики выгруженных/загруженных/удалённых, чтобы показать пользователю сводку.
data class SyncBidirectionalResult(
    var userSettingsSynced: Boolean = false,
    var salarySettingsSynced: Boolean = false,
    var releaseDaysSynced: Boolean = false,
    var routesUploaded: Int = 0,       // отправлено на сервер (новые/изменённые локально)
    var routesDownloaded: Int = 0,     // получено с сервера (новые/изменённые на другом устройстве)
    var routesDeletedRemote: Int = 0,  // удалено на сервере (были удалены локально)
    var routesDeletedLocal: Int = 0,   // удалено локально (были удалены на другом устройстве)
    var routesDone: Boolean = false,   // этап маршрутов завершён (для прогресса в UI)
    var timestamp: Long? = null,
    var routeWarnings: List<String> = emptyList(),
    var routeErrors: List<String> = emptyList(),
    // Маршруты, которые пропали с сервера, но НЕ удалены локально автоматически,
    // т.к. их доля/количество сочли значительным (см. SyncManager.isSignificantRouteDeletion).
    // UI должен спросить подтверждение и вызвать applyPendingRouteDeletions(pendingDeletionRouteIds).
    var pendingDeletionRouteIds: List<String> = emptyList(),
    var pendingDeletionLabels: List<String> = emptyList()
)

/**
 * Менеджер синхронизации данных.
 * Шаг 10 KMP-миграции: KoinComponent → конструкторная инжекция, Android API → KMP API.
 */
class SyncManager(
    private val settingsUseCase: SettingsUseCase,
    private val salarySettingUseCase: SalarySettingUseCase,
    private val calendarUseCase: CalendarUseCase,
    private val productionCalendarUseCase: ProductionCalendarUseCase,
    private val releaseDayUseCase: ReleaseDayUseCase,
    private val routeUseCase: RouteUseCase,
    private val routesManager: RoutesManager,
    private val settingManager: SettingManager,
    private val sharedPrefs: SharedPreferencesRepositories,
    private val locomotiveSeriesRepository: LocomotiveSeriesRepository,
    private val stationNormRepository: StationNormRepository,
    private val partnerRepository: PartnerRepository,
    private val remoteRestApi: RemoteRestApi,
    private val clientPlatform: String? = null,
    private val clientVersion: String? = null,
    /** Справки ВУ-45: слияние (LWW) справок, пришедших вместе с рейсом. */
    private val brakeCertificates: com.z_company.domain.brake.storage.BrakeCertificateUseCase? = null,
    /** Обновление скачанных участков при общей синхронизации Android. */
    private val refreshOfflineSections: () -> Unit = {},
) {

    private val syncMutex = Mutex()

    /**
     * Принять профиль с сервера. Сервер не хранит [WorkScheduleProfile.customDays] —
     * локальную норму по датам сохраняем, иначе любая синхронизация стирала бы календарь нормы.
     */
    private fun adoptRemoteWorkSchedule(profile: com.z_company.domain.entities.WorkScheduleProfile) {
        val current = sharedPrefs.getWorkScheduleProfile()
        sharedPrefs.setWorkScheduleProfile(
            profile.copy(customDays = current.customDays, customMonthStamps = current.customMonthStamps)
        )
    }

    /**
     * Норма по датам: LWW по месяцам через `/v1/work_schedule/days/`. Ошибка не валит общую синхронизацию
     * (старый сервер без ресурса, сеть): сверка идемпотентна и повторится при следующей.
     */
    private suspend fun syncCustomDays(bearerToken: String) {
        try {
            val remote = (settingManager.getWorkScheduleMonthsFromRemote(bearerToken)
                .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)
                ?.data ?: return
            val plan = com.z_company.domain.entities.planCustomDaysSync(sharedPrefs.getWorkScheduleProfile(), remote)
            if (plan.toAdopt.isNotEmpty()) {
                // Читаем профиль заново: пользователь мог править норму, пока шёл запрос.
                sharedPrefs.setWorkScheduleProfile(sharedPrefs.getWorkScheduleProfile().adoptMonths(plan.toAdopt))
            }
            if (plan.toPush.isNotEmpty()) {
                val saved = (settingManager.saveWorkScheduleMonthsInRemote(plan.toPush, bearerToken)
                    .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)
                    ?.data ?: return
                // Сервер мог оставить более свежую версию другого устройства.
                val pushed = plan.toPush.associateBy { it.monthKey }
                val newer = saved.filter { (pushed[it.monthKey]?.updatedAt ?: Long.MAX_VALUE) < it.updatedAt }
                if (newer.isNotEmpty()) {
                    sharedPrefs.setWorkScheduleProfile(sharedPrefs.getWorkScheduleProfile().adoptMonths(newer))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** LWW-синхронизация отдельного персонального профиля рабочей недели. */
    private suspend fun syncWorkScheduleProfile(bearerToken: String): Boolean {
        val remote = (settingManager.getWorkScheduleProfileFromRemote(bearerToken)
            .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)
            ?.data ?: return false
        val local = sharedPrefs.getWorkScheduleProfile()

        if (local.updatedAt > remote.updatedAt ||
            (local.updatedAt == remote.updatedAt && local.withoutCustomDays() != remote && local.mode != com.z_company.domain.entities.WorkScheduleMode.STANDARD)
        ) {
            val saved = (settingManager.saveWorkScheduleProfileInRemote(local, bearerToken)
                .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)
                ?.data ?: return false
            // Сервер может сохранить более свежую версию другого устройства.
            if (saved.updatedAt >= local.updatedAt) adoptRemoteWorkSchedule(saved)
        } else if (remote.updatedAt >= local.updatedAt) {
            adoptRemoteWorkSchedule(remote)
        }
        syncCustomDays(bearerToken)
        return true
    }

    private fun <T> Flow<ResultState<T>>.withSyncDeadline(): Flow<ResultState<T>> = channelFlow {
        try {
            withTimeout(SYNC_OPERATION_TIMEOUT_MILLIS) {
                collect { send(it) }
            }
        } catch (e: TimeoutCancellationException) {
            send(
                ResultState.Error(
                    ErrorEntity(
                        message = NetworkErrorMapper.SYNC_TIMEOUT_MESSAGE,
                        throwable = e,
                    )
                )
            )
        }
    }

    /**
     * Автоматические, ручные и фоновые запуски используют один экземпляр SyncManager.
     * Пока mutex занят, новый автоматический запуск не нужен: текущая операция уже
     * отправит pending-изменения либо оставит флаг для следующей попытки.
     */
    fun isSyncInProgress(): Boolean = syncMutex.isLocked

    /** Не опрашивать сервер при каждом возврате на экран. Pending-правки не подавляются. */
    fun shouldRunAutomaticSync(
        now: Long = Clock.System.now().toEpochMilliseconds(),
        cooldownMillis: Long = AUTOMATIC_SYNC_COOLDOWN_MILLIS
    ): Boolean = sharedPrefs.getSettingsSyncPending() ||
        now - sharedPrefs.getLastSyncTimestamp() >= cooldownMillis

    private suspend fun beginSync() {
        syncMutex.lock()
    }

    private fun endSync() {
        syncMutex.unlock()
    }

    fun syncToRemote(
        bearerToken: String,
        pendingSettingsOnly: Boolean = false,
    ): Flow<ResultState<SyncUploadResult>> = flow {
        beginSync()
        try {
            emit(ResultState.Loading())

        val result = SyncUploadResult()
        refreshOfflineSections()
        val shouldUploadSettings = !pendingSettingsOnly || sharedPrefs.getSettingsSyncPending()
        if (!shouldUploadSettings) {
            result.userSettingsSaved = true
            result.salarySettingsSaved = true
            result.releaseDaysSaved = true
        }

        if (shouldUploadSettings) {
        // 1. Сохранение UserSettings
        val localUserSettingsState = settingsUseCase.getFlowCurrentSettingsState()
            .first { it is ResultState.Success || it is ResultState.Error }
        if (localUserSettingsState is ResultState.Success) {
            val localUserSettings = localUserSettingsState.data
            val localSubscriptionPeriod = localUserSettings.subscriptionPeriod
            // Защита подписки при выгрузке: запрашиваем серверное значение и берём максимум,
            // чтобы не перезаписать более длинную подписку, оформленную на другом устройстве.
            val remoteSubscriptionPeriod = try {
                val remoteState = settingManager.getUserSettingFromRemote(bearerToken)
                    .first { it is ResultState.Success || it is ResultState.Error }
                (remoteState as? ResultState.Success)?.data?.subscriptionPeriod ?: 0L
            } catch (e: Exception) {
                0L
            }
            val mergedSubscriptionPeriod = maxOf(localSubscriptionPeriod, remoteSubscriptionPeriod)
            if (mergedSubscriptionPeriod > Clock.System.now().toEpochMilliseconds()) {
                val settingsToUpload = localUserSettings.copy(subscriptionPeriod = mergedSubscriptionPeriod)
                settingManager.saveUserSettingInRemote(settingsToUpload, bearerToken)
                    .catch { e ->
                        emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения UserSettings: ${NetworkErrorMapper.humanMessage(e)}")))
                        return@catch
                    }
                    .collect { saveState ->
                        if (saveState is ResultState.Success) {
                            result.userSettingsSaved = true
                            emit(ResultState.Success(result.copy()))
                        } else if (saveState is ResultState.Error) {
                            emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения UserSettings: ${saveState.entity.message ?: NetworkErrorMapper.humanMessage(saveState.entity.throwable)}")))
                            return@collect
                        }
                    }
            } else {
                result.userSettingsSaved = false
                emit(ResultState.Success(result.copy()))
            }
        } else {
            result.userSettingsSaved = false
            emit(ResultState.Success(result.copy()))
        }

        // 2. Сохранение SalarySetting
        val localSalarySetting = salarySettingUseCase.salarySettingFlow().first()
        settingManager.saveSalarySettingInRemote(localSalarySetting, bearerToken)
            .catch { e ->
                emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения SalarySetting: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { saveState ->
                if (saveState is ResultState.Success) {
                    result.salarySettingsSaved = true
                    emit(ResultState.Success(result.copy()))
                } else if (saveState is ResultState.Error) {
                    emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения SalarySetting: ${saveState.entity.message ?: NetworkErrorMapper.humanMessage(saveState.entity.throwable)}")))
                    return@collect
                }
            }

        // 2.5. Сохранение тарифных ставок в Calendar (эндпоинт /v1/year/).
        // В Calendar хранятся ТОЛЬКО tariffRate и dateSetTariffRate для каждого месяца.
        // Производственный календарь (days) хранится отдельно в ProductionCalendarDay
        // и в /year/ не попадает — поэтому зануляем days перед отправкой.
        val localMonthOfYearList = calendarUseCase.loadFlowMonthOfYearListState().first()
        if (localMonthOfYearList.isNotEmpty()) {
            val tariffOnlyList = localMonthOfYearList.map { it.copy(days = emptyList()) }
            settingManager.saveMonthOfYearListInRemote(tariffOnlyList, bearerToken)
                .catch { /* Не прерываем синхронизацию */ }
                .collect {}
        }

        // 3. Сохранение дней отвлечений (ReleaseDay)
        val localReleaseDays = releaseDayUseCase.getAll()
        settingManager.saveReleaseDaysInRemote(localReleaseDays, bearerToken)
            .catch { e ->
                emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения дней отвлечений: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { saveState ->
                if (saveState is ResultState.Success) {
                    result.releaseDaysSaved = true
                    emit(ResultState.Success(result.copy()))
                } else if (saveState is ResultState.Error) {
                    emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения дней отвлечений: ${saveState.entity.message ?: NetworkErrorMapper.humanMessage(saveState.entity.throwable)}")))
                    return@collect
                }
            }

        // 3.1. Индивидуальный график — отдельный LWW-ресурс, не часть UserSettings.
        syncWorkScheduleProfile(bearerToken)

        // 3.5. Синхронизация норм времени (серии локомотивов и станции): слияние с сервером.
        syncLocomotiveSeries(bearerToken)
        // Станции — слияние с сервером (LWW по станции + надгробия удалённых), не full-replace.
        syncStationNorms(bearerToken)

        // 3.6. Синхронизация справочника напарников (full replace).
        val localPartners = partnerRepository.getAll()
        if (localPartners.isNotEmpty()) {
            settingManager.savePartnersInRemote(localPartners, bearerToken)
                .catch { /* Не прерываем основную синхронизацию */ }
                .collect {}
        }
        }

        val allWarnings = mutableListOf<String>()
        val allErrors = mutableListOf<String>()

        // 4. Удаление маршрутов, помеченных isDeleted = true
        val allRoutesWithDeleted = routeUseCase.listRouteWithDeleting()
        val deletedRoutes = allRoutesWithDeleted.filter {
            it.basicData.isDeleted && !it.basicData.remoteDeletionPending
        }
        for (route in deletedRoutes) {
            val routeId = route.basicData.id
            val label = routeLabel(route)
            // Если маршрут никогда не был загружен на сервер (remoteRouteId is null/blank) —
            // не трогаем его: сервер о нём ничего не знает, а локально он уже помечен
            // isDeleted=true и скрыт из списков. Это защищает shared-preview маршруты
            // (импортированные по публичной ссылке и ожидающие решения пользователя)
            // от случайного удаления во время sync-а.
            if (route.basicData.remoteRouteId.isNullOrBlank()) {
                continue
            }
            try {
                routesManager.deleteRouteInRemote(routeId, bearerToken)
                    .collect { deleteResult ->
                        if (deleteResult is ResultState.Success) {
                            // Серверная копия удалена, но локальная запись должна
                            // оставаться в корзине до истечения retention-периода.
                            routeUseCase.acknowledgeRemoteDeletion(
                                routeId,
                                Clock.System.now().toEpochMilliseconds()
                            ).collect {}
                        } else if (deleteResult is ResultState.Error) {
                            val msg = deleteResult.entity.message
                                ?: deleteResult.entity.throwable?.message ?: "Ошибка"
                            allErrors.add("[$routeId] Удаление $label: $msg")
                            deleteResult.entity.throwable?.sendToSentry(
                                "SyncManager", "deleteDeletedRoutes"
                            )
                        }
                    }
            } catch (e: Exception) {
                allErrors.add("[$routeId] Удаление $label: ${NetworkErrorMapper.humanMessage(e)}")
                e.sendToSentry("SyncManager", "deleteDeletedRoutes")
            }
        }

        // 5. Сохранение всех маршрутов
        val routes = routeUseCase.getListRoutesAsFlow().first()
        var savedCount = 0
        for (route in routes) {
            if (!route.basicData.isSynchronized) {
                val routeId = route.basicData.id
                val label = routeLabel(route)
                routesManager.saveRouteInRemote(route, bearerToken)
                    .catch { e ->
                        allErrors.add("[$routeId] $label: ${NetworkErrorMapper.humanMessage(e)}")
                        return@catch
                    }
                    .collect { saveResult ->
                        if (saveResult is ResultState.Success) {
                            val data = saveResult.data
                            if (data.warnings.isNotEmpty()) {
                                data.warnings.forEach { w -> allWarnings.add("[$routeId] $label: $w") }
                            }
                            routeUseCase.setSynchronizedRoute(routeId).collect {}
                            routeUseCase.setRemoteRouteIdRoute(routeId, routeId).collect {}
                            savedCount++
                        } else if (saveResult is ResultState.Error) {
                            allErrors.add("[$routeId] $label: ${saveResult.entity.message ?: saveResult.entity.throwable?.message ?: "Ошибка"}")
                        }
                    }
                // Ошибки маршрутов копятся до конца этапа, поэтому истёкшую
                // сессию здесь надо выносить наверх явно — иначе цикл дойдёт
                // до последнего маршрута, получая 401 на каждом.
                if (NetworkErrorMapper.isSessionExpiredMessage(allErrors.lastOrNull())) {
                    emit(ResultState.Error(ErrorEntity(message = NetworkErrorMapper.SESSION_EXPIRED_MESSAGE)))
                    return@flow
                }
            }
        }
        result.routesSavedCount = savedCount
        result.routeWarnings = allWarnings
        result.routeErrors = allErrors
        emit(ResultState.Success(result.copy()))

        if (result.userSettingsSaved && result.salarySettingsSaved && result.releaseDaysSaved &&
            result.routesSavedCount >= 0 && allErrors.isEmpty()
        ) {
            if (shouldUploadSettings) sharedPrefs.setSettingsSyncPending(false)
            val timestamp = Clock.System.now().toEpochMilliseconds()
            sharedPrefs.setLastSyncTimestamp(timestamp)
            emit(ResultState.Success(result.copy(timestamp = timestamp)))
        } else if (allErrors.isNotEmpty()) {
            emit(ResultState.Error(ErrorEntity(message = allErrors.joinToString("\n"))))
        } else {
            emit(ResultState.Error(ErrorEntity(message = "Не все данные сохранены успешно")))
        }
        } finally {
            endSync()
        }
    }.flowOn(Dispatchers.Default).abortOnSessionExpired().withSyncDeadline()

    /**
     * Синхронизирует один маршрут на сервер.
     * Вызывается после явного нажатия «Сохранить» на FormScreen.
     * Если маршрут уже синхронизирован — возвращает Success без лишних запросов.
     */
    fun syncRoute(routeId: String, bearerToken: String): Flow<ResultState<Unit>> = flow {
        beginSync()
        try {
            emit(ResultState.Loading())
        val route = routeUseCase.getListRoutes().find { it.basicData.id == routeId }
        if (route == null) {
            emit(ResultState.Error(ErrorEntity(message = "Маршрут $routeId не найден")))
            return@flow
        }
        if (route.basicData.isSynchronized) {
            emit(ResultState.Success(Unit))
            return@flow
        }
        routesManager.saveRouteInRemote(route, bearerToken)
            .catch { e ->
                emit(ResultState.Error(ErrorEntity(message = e.message ?: e.cause?.message ?: "Ошибка синхронизации")))
            }
            .collect { saveResult ->
                when (saveResult) {
                    is ResultState.Success -> {
                        routeUseCase.setSynchronizedRoute(routeId).collect {}
                        routeUseCase.setRemoteRouteIdRoute(routeId, routeId).collect {}
                        emit(ResultState.Success(Unit))
                    }
                    is ResultState.Error -> emit(ResultState.Error(saveResult.entity))
                    else -> {}
                }
            }
        } finally {
            endSync()
        }
    }.flowOn(Dispatchers.Default).abortOnSessionExpired().withSyncDeadline()

    fun syncFromRemote(bearerToken: String): Flow<ResultState<SyncDownloadResult>> = flow {
        beginSync()
        try {
            emit(ResultState.Loading())

        val result = SyncDownloadResult()
        refreshOfflineSections()
        val failedStages = mutableListOf<SyncDiagnosticFailure>()

        // 1. Загрузка дней отвлечений (ReleaseDay)
        settingManager.getReleaseDaysFromRemote(bearerToken)
            .catch { e ->
                val failure = syncDiagnosticFailure("release_days_download", e)
                failedStages += failure
                if (NetworkErrorMapper.isSessionExpiredMessage(NetworkErrorMapper.humanMessage(e))) {
                    reportPartialSync(result, failedStages)
                }
                emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки дней отвлечений: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { loadState ->
                when (loadState) {
                    is ResultState.Success -> {
                        releaseDayUseCase.replaceAllFromRemote(loadState.data)
                            .collect { saveResult ->
                                when (saveResult) {
                                    is ResultState.Success -> {
                                        result.releaseDaysLoaded = true
                                        emit(ResultState.Success(result.copy()))
                                    }
                                    is ResultState.Error -> {
                                        failedStages += syncDiagnosticFailure("release_days_local_save", saveResult.entity.throwable)
                                        emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения дней отвлечений локально: ${saveResult.entity.message ?: NetworkErrorMapper.humanMessage(saveResult.entity.throwable)}")))
                                        return@collect
                                    }
                                    else -> {}
                                }
                            }
                    }
                    is ResultState.Error -> {
                        val failure = syncDiagnosticFailure("release_days_download", loadState.entity.throwable)
                        failedStages += failure
                        if (NetworkErrorMapper.isSessionExpiredMessage(loadState.entity.message)) {
                            reportPartialSync(result, failedStages)
                        }
                        emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки дней отвлечений: ${loadState.entity.message ?: NetworkErrorMapper.humanMessage(loadState.entity.throwable)}")))
                        return@collect
                    }
                    else -> {}
                }
            }

        // 1.5. Нормы времени: слияние с сервером (серии и станции).
        syncLocomotiveSeries(bearerToken)
        syncStationNorms(bearerToken)
        // Справочник напарников: если локально пусто — GET с сервера и сохранить.
        val localPartnersForDownload = partnerRepository.getAll()
        if (localPartnersForDownload.isEmpty()) {
            settingManager.getPartnersFromRemote(bearerToken)
                .catch { /* Не прерываем основную синхронизацию */ }
                .collect { loadState ->
                    if (loadState is ResultState.Success && loadState.data.isNotEmpty()) {
                        partnerRepository.replaceAll(loadState.data).collect {}
                    }
                }
        }

        // 2. Загрузка SalarySetting
        settingManager.getSalarySettingFromRemote(bearerToken)
            .catch { e ->
                val failure = syncDiagnosticFailure("salary_settings_download", e)
                failedStages += failure
                if (NetworkErrorMapper.isSessionExpiredMessage(NetworkErrorMapper.humanMessage(e))) {
                    reportPartialSync(result, failedStages)
                }
                emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки SalarySetting: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { loadState ->
                when (loadState) {
                    is ResultState.Success -> {
                        salarySettingUseCase.saveSalarySetting(loadState.data)
                            .collect { saveResult ->
                                when (saveResult) {
                                    is ResultState.Success -> {
                                        result.salarySettingsLoaded = true
                                        emit(ResultState.Success(result.copy()))
                                    }
                                    is ResultState.Error -> {
                                        failedStages += syncDiagnosticFailure("salary_settings_local_save", saveResult.entity.throwable)
                                        emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения SalarySetting локально: ${saveResult.entity.message ?: NetworkErrorMapper.humanMessage(saveResult.entity.throwable)}")))
                                        return@collect
                                    }
                                    else -> {}
                                }
                            }
                    }
                    is ResultState.Error -> {
                        val failure = syncDiagnosticFailure("salary_settings_download", loadState.entity.throwable)
                        failedStages += failure
                        if (NetworkErrorMapper.isSessionExpiredMessage(loadState.entity.message)) {
                            reportPartialSync(result, failedStages)
                        }
                        emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки SalarySetting: ${loadState.entity.message ?: NetworkErrorMapper.humanMessage(loadState.entity.throwable)}")))
                        return@collect
                    }
                    else -> {}
                }
            }

        // 2.5. Загрузка тарифных ставок из Calendar (эндпоинт /v1/year/) — ПЕРЕД UserSettings!
        // В Calendar хранятся ТОЛЬКО tariffRate и dateSetTariffRate — из серверных данных
        // берём только эти два поля, остальное (days и т.д.) берётся из локальной БД.
        // Порядок важен: UserSettings ищет selectMonthOfYear по году+месяцу в локальной
        // таблице MonthOfYear — загружаем сначала, чтобы selectMonthOfYear нашёл актуальный tariffRate.
        settingManager.getMonthOfYearListFromRemote(bearerToken)
            .catch { /* Не прерываем синхронизацию */ }
            .collect { loadState ->
                if (loadState is ResultState.Success && loadState.data.isNotEmpty()) {
                    val serverMonths = loadState.data
                    val localMonths = calendarUseCase.loadFlowMonthOfYearListState().first()
                    val toSave = if (localMonths.isEmpty()) {
                        serverMonths
                    } else {
                        val serverByYearMonth = serverMonths.associateBy { it.year to it.month }
                        localMonths.map { local ->
                            val server = serverByYearMonth[local.year to local.month]
                            if (server != null) local.copy(
                                tariffRate = server.tariffRate,
                                dateSetTariffRate = server.dateSetTariffRate
                            ) else local
                        }
                    }
                    calendarUseCase.saveCalendar(toSave).collect {}
                }
            }

        // 3. Загрузка UserSettings — ПОСЛЕ MonthOfYear, чтобы selectMonthOfYear был актуальным
        settingManager.getUserSettingFromRemote(bearerToken)
            .catch { e ->
                val failure = syncDiagnosticFailure("user_settings_download", e)
                failedStages += failure
                if (NetworkErrorMapper.isSessionExpiredMessage(NetworkErrorMapper.humanMessage(e))) {
                    reportPartialSync(result, failedStages)
                }
                emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки UserSettings: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { loadState ->
                when (loadState) {
                    is ResultState.Success -> {
                        val listMonthOfYear = calendarUseCase.loadFlowMonthOfYearListState().first()
                        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
                        // Calendar.MONTH — 0-based, kotlinx-datetime monthNumber — 1-based
                        val currentMonthOfYear = listMonthOfYear.find {
                            it.month == now.monthNumber - 1 && it.year == now.year
                        }
                        // Защита подписки: берём максимум из локального и серверного значения,
                        // чтобы не затереть локально сохранённую подписку.
                        val localSettings = settingsUseCase.getFlowCurrentSettingsState()
                            .first { it is ResultState.Success || it is ResultState.Error }
                        val localSubscriptionPeriod = (localSettings as? ResultState.Success)
                            ?.data?.subscriptionPeriod ?: 0L
                        val remoteSubscriptionPeriod = loadState.data.subscriptionPeriod
                        val mergedSubscriptionPeriod = maxOf(localSubscriptionPeriod, remoteSubscriptionPeriod)
                        val userSettings = loadState.data.copy(
                            selectMonthOfYear = currentMonthOfYear ?: listMonthOfYear.firstOrNull() ?: com.z_company.domain.entities.MonthOfYear(),
                            subscriptionPeriod = mergedSubscriptionPeriod,
                        )
                        settingsUseCase.saveSetting(userSettings)
                            .collect { saveResult ->
                                when (saveResult) {
                                    is ResultState.Success -> {
                                        val localAfterSave = settingsUseCase.getUserSettingFlow().first()
                                        if (localAfterSave.updateAt == userSettings.updateAt &&
                                            localAfterSave.servicePhases != userSettings.servicePhases
                                        ) {
                                            failedStages += SyncDiagnosticFailure(
                                                stage = "user_settings_local_round_trip",
                                                causeType = "ServicePhaseRoundTripMismatch",
                                                remoteServicePhaseCount = userSettings.servicePhases.size,
                                                localServicePhaseCount = localAfterSave.servicePhases.size,
                                            )
                                            emit(ResultState.Error(ErrorEntity(message = "Плечи обслуживания не прошли проверку локального сохранения")))
                                        } else {
                                            result.userSettingsLoaded = true
                                            emit(ResultState.Success(result.copy()))
                                        }
                                    }
                                    is ResultState.Error -> {
                                        failedStages += syncDiagnosticFailure("user_settings_local_save", saveResult.entity.throwable)
                                        emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения UserSettings локально: ${saveResult.entity.message ?: NetworkErrorMapper.humanMessage(saveResult.entity.throwable)}")))
                                        return@collect
                                    }
                                    else -> {}
                                }
                            }
                        // ВАЖНО: перед applyRegionalHolidays перезагружаем production-календарь
                        // с сервера. Это перезаписывает HOLIDAY-теги, которые могли остаться от
                        // ранее выбранного региона. Без этого при смене региона на null или другой
                        // регион устройство-приёмник сохраняет старые HOLIDAY-теги в норме.
                        // Логика повторяет SettingsViewModel.fetchAndApplyCalendar() для согласованности.
                        try {
                            settingManager.getProductionCalendarFromRemote(userSettings.country, now.year)
                                .collect { calState ->
                                    if (calState is ResultState.Success) {
                                        productionCalendarUseCase.saveCalendar(calState.data).collect {}
                                        calendarUseCase.applyProductionCalendar(calState.data).collect {}
                                    }
                                }
                            if (now.monthNumber == 12) {
                                settingManager.getProductionCalendarFromRemote(userSettings.country, now.year + 1)
                                    .collect { calState ->
                                        if (calState is ResultState.Success) {
                                            productionCalendarUseCase.saveCalendar(calState.data).collect {}
                                            calendarUseCase.applyProductionCalendar(calState.data).collect {}
                                        }
                                    }
                            }
                            userSettings.region?.let { region ->
                                calendarUseCase.applyRegionalHolidays(region, now.year).collect {}
                                if (now.monthNumber == 12) {
                                    calendarUseCase.applyRegionalHolidays(region, now.year + 1).collect {}
                                }
                            }
                        } catch (e: Exception) {
                            e.sendToSentry("SyncManager", "syncFromRemote_calendar_refresh")
                        }
                    }
                    is ResultState.Error -> {
                        val failure = syncDiagnosticFailure("user_settings_download", loadState.entity.throwable)
                        failedStages += failure
                        if (NetworkErrorMapper.isSessionExpiredMessage(loadState.entity.message)) {
                            reportPartialSync(result, failedStages)
                        }
                        emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки UserSettings: ${loadState.entity.message ?: NetworkErrorMapper.humanMessage(loadState.entity.throwable)}")))
                        return@collect
                    }
                    else -> {}
                }
            }

        // 4. Загрузка всех маршрутов
        routesManager.getRoutesFromRemote(bearerToken)
            .catch { e ->
                val failure = syncDiagnosticFailure("routes_download", e)
                failedStages += failure
                if (NetworkErrorMapper.isSessionExpiredMessage(NetworkErrorMapper.humanMessage(e))) {
                    reportPartialSync(result, failedStages)
                }
                emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки маршрутов: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { loadState ->
                when (loadState) {
                    is ResultState.Success -> {
                        val routes = loadState.data
                        val localRoutesById = routeUseCase.listRouteWithDeleting()
                            .associateBy { it.basicData.id }
                        // Маршруты, помеченные локально как удалённые (isDeleted = true),
                        // не перезаписываем данными с сервера — сервер мог ещё не получить
                        // команду DELETE (сеть, тайм-аут). Следующий syncToRemote
                        // повторит удаление.
                        val localDeletedIds = localRoutesById.values
                            .filter { it.basicData.isDeleted }
                            .map { it.basicData.id }
                            .toSet()
                        var savedCount = 0
                        for (route in routes) {
                            if (route.basicData.id in localDeletedIds) continue
                            val local = localRoutesById[route.basicData.id]
                            val orderedRoute = route.preserveSectionOrderFrom(local)
                            val r = orderedRoute.copy(
                                basicData = route.basicData.copy(
                                    isSynchronized = true,
                                    timeStartWorkBeforeArrival = route.downloadedActualStart(local),
                                )
                            )
                            routeUseCase.saveRouteAfterLoading(r)
                                .collect { saveResult ->
                                    when (saveResult) {
                                        is ResultState.Success -> {
                                            savedCount++
                                            pruneRemoteDeletedCertificates(route, localRoutesById[route.basicData.id])
                                            runCatching { brakeCertificates?.mergeRemote(route.basicData.id, route.brakeCertificates) }
                                        }
                                        is ResultState.Error -> {
                                            failedStages += syncDiagnosticFailure("routes_local_save", saveResult.entity.throwable)
                                            emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения маршрута локально: ${saveResult.entity.message ?: NetworkErrorMapper.humanMessage(saveResult.entity.throwable)}")))
                                            return@collect
                                        }
                                        else -> {}
                                    }
                                }
                        }
                        result.routesLoadedCount = savedCount
                        emit(ResultState.Success(result.copy()))
                    }
                    is ResultState.Error -> {
                        val failure = syncDiagnosticFailure("routes_download", loadState.entity.throwable)
                        failedStages += failure
                        if (NetworkErrorMapper.isSessionExpiredMessage(loadState.entity.message)) {
                            reportPartialSync(result, failedStages)
                        }
                        emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки маршрутов: ${loadState.entity.message ?: NetworkErrorMapper.humanMessage(loadState.entity.throwable)}")))
                        return@collect
                    }
                    else -> {}
                }
            }

        val allDataLoaded = result.userSettingsLoaded && result.salarySettingsLoaded &&
            result.releaseDaysLoaded && result.routesLoadedCount >= 0
        if (!allDataLoaded) {
            if (!result.releaseDaysLoaded && failedStages.none { it.stage.startsWith("release_days_") }) {
                failedStages += syncDiagnosticFailure("release_days_download", null).copy(causeType = "NoSuccessResult")
            }
            if (!result.salarySettingsLoaded && failedStages.none { it.stage.startsWith("salary_settings_") }) {
                failedStages += syncDiagnosticFailure("salary_settings_download", null).copy(causeType = "NoSuccessResult")
            }
            if (!result.userSettingsLoaded && failedStages.none { it.stage.startsWith("user_settings_") }) {
                failedStages += syncDiagnosticFailure("user_settings_download", null).copy(causeType = "NoSuccessResult")
            }
            if (result.routesLoadedCount < 0 && failedStages.none { it.stage.startsWith("routes_") }) {
                failedStages += syncDiagnosticFailure("routes_download", null).copy(causeType = "NoSuccessResult")
            }
        }
        if (!allDataLoaded) reportPartialSync(result, failedStages)

        if (allDataLoaded) {
            emit(ResultState.Success(result))
        } else {
            emit(ResultState.Error(ErrorEntity(message = "Не все данные загружены успешно")))
        }
        } finally {
            endSync()
        }
    }.flowOn(Dispatchers.Default).abortOnSessionExpired().withSyncDeadline()

    /**
     * ДВУСТОРОННЯЯ синхронизация — за одной кнопкой «Синхронизация».
     *
     * Модель (как в современных приложениях: почта, заметки):
     *  - **UserSettings и SalarySetting**: LWW только по дате (`updateAt` /
     *    серверное `updated_at`): локальная новее → push, серверная новее → pull,
     *    равны → ничего. Для UserSettings — плюс защита подписки (max). Флаг
     *    [SharedPreferencesRepositories.getSettingsSyncPending] — только триггер
     *    «есть что пушить» для коллекций без дат (тарифы, отвлечения, нормы, напарники).
     *    Локальные правки настроек выгружаются сразу при сохранении (см. [autoPushSettings]).
     *  - Без активной подписки синхронизация не запускается вовсе.
     *  - **Маршруты**: fetch список с сервера → merge по `id` с LWW по `updatedAt` →
     *    apply. Удаления распространяются в ОБЕ стороны:
     *      • удалённый локально (isDeleted) → DELETE на сервере + жёсткое удаление локально;
     *      • удалённый на другом устройстве (был синхронизирован, пропал с сервера) →
     *        жёсткое удаление локально.
     *
     * Никаких изменений контракта: те же эндпоинты и JSON, только правильная
     * оркестрация на клиенте.
     */
    fun syncBidirectional(bearerToken: String): Flow<ResultState<SyncBidirectionalResult>> = flow {
        beginSync()
        try {
            emit(ResultState.Loading())
        if (!clientPlatform.isNullOrBlank() && !clientVersion.isNullOrBlank()) {
            try {
                remoteRestApi.saveClientInfo(
                    bearerToken,
                    ClientInfoRequest(platform = clientPlatform, version = clientVersion),
                )
            } catch (e: Exception) {
                // Метаданные клиента не должны блокировать основную синхронизацию,
                // в том числе во время поэтапного выката нового эндпоинта сервера.
                // В Sentry — только неожиданное. Нет сети и протухшая сессия —
                // штатные случаи: дальше их обработает основной sync
                // (abortOnSessionExpired / «Нет соединения»), а здесь они давали
                // треть всех событий проекта (UnknownHost, Connect, 401).
                if (!isExpectedClientInfoFailure(e)) {
                    e.sendToSentry("SyncManager", "reportClientInfo")
                }
            }
        }
        val result = SyncBidirectionalResult()
        val nowMillis = Clock.System.now().toEpochMilliseconds()

        // Без активной подписки синхронизация недоступна: ничего не тянем и не
        // шлём (UI-входы гейтятся так же, это страховка для всех остальных).
        val localUserSettingsState = settingsUseCase.getFlowCurrentSettingsState()
            .first { it is ResultState.Success || it is ResultState.Error }
        val localSubscription = (localUserSettingsState as? ResultState.Success)?.data?.subscriptionPeriod ?: 0L
        if (localSubscription <= nowMillis) {
            emit(ResultState.Error(ErrorEntity(message = SUBSCRIPTION_REQUIRED_MESSAGE)))
            return@flow
        }
        refreshOfflineSections()

        val settingsPending = sharedPrefs.getSettingsSyncPending()
        var settingsUploadSucceeded = true

        // ============ ЧАСТЬ 1. НАСТРОЙКИ ============

        // 1.1 UserSettings — LWW только по updateAt (как маршруты в 2.3) + защита
        // подписки (max). settingsPending на решение НЕ влияет: флаг общий для
        // всех настроек и снимается после каждого успешного синка, даже если push
        // не состоялся, — раньше следующий синк затирал локальные станции/серии
        // серверной строкой (в т.ч. дефолтами, созданными сервером при оплате с
        // updateAt = 0). После push перенимаем серверный updateAt: сервер ставит
        // свой, иначе следующий синк увидел бы remote > local и сделал лишний pull.
        val remoteUserSettings = try {
            (settingManager.getUserSettingFromRemote(bearerToken)
                .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)?.data
        } catch (e: Exception) { null }

        if (localUserSettingsState is ResultState.Success) {
            val local = localUserSettingsState.data
            if (remoteUserSettings != null) {
                val remote = remoteUserSettings
                val mergedSub = maxOf(local.subscriptionPeriod, remote.subscriptionPeriod)
                when (SettingsLww.decide(local.updateAt, remote.updateAt)) {
                    SettingsSyncAction.PUSH -> {
                        // Push гейтится подпиской; если не прошёл — noop, локальное не трогаем.
                        if (mergedSub > nowMillis) {
                            var ok = false
                            settingManager.saveUserSettingInRemote(local.copy(subscriptionPeriod = mergedSub), bearerToken)
                                .catch { e ->
                                    settingsUploadSucceeded = false
                                    emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения UserSettings: ${NetworkErrorMapper.humanMessage(e)}")))
                                }
                                .collect { s ->
                                    if (s is ResultState.Success) ok = true
                                    if (s is ResultState.Error) settingsUploadSucceeded = false
                                }
                            if (ok) {
                                if (mergedSub > local.subscriptionPeriod) {
                                    settingsUseCase.updateSubscriptionPeriod(mergedSub).collect {}
                                }
                                adoptRemoteUserSettingsUpdateAt(bearerToken, pushedUpdateAt = local.updateAt)
                            }
                        }
                    }
                    SettingsSyncAction.PULL -> {
                        // Pull: настройки изменены на другом устройстве.
                        val listMonthOfYear = calendarUseCase.loadFlowMonthOfYearListState().first()
                        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
                        val currentMonthOfYear = listMonthOfYear.find { it.month == now.monthNumber - 1 && it.year == now.year }
                        val userSettings = remote.copy(
                            selectMonthOfYear = currentMonthOfYear ?: listMonthOfYear.firstOrNull() ?: com.z_company.domain.entities.MonthOfYear(),
                            subscriptionPeriod = mergedSub,
                        )
                        settingsUseCase.saveSetting(userSettings).collect {}
                        try {
                            settingManager.getProductionCalendarFromRemote(userSettings.country, now.year).collect { calState ->
                                if (calState is ResultState.Success) {
                                    productionCalendarUseCase.saveCalendar(calState.data).collect {}
                                    calendarUseCase.applyProductionCalendar(calState.data).collect {}
                                }
                            }
                            userSettings.region?.let { region -> calendarUseCase.applyRegionalHolidays(region, now.year).collect {} }
                        } catch (e: Exception) { e.sendToSentry("SyncManager", "syncBidirectional_calendar") }
                    }
                    SettingsSyncAction.NOOP -> {
                        // Метки равны — ничего не переносим; подписку (например,
                        // продлённую вебхуком без изменения updateAt) подтягиваем.
                        if (mergedSub > local.subscriptionPeriod) {
                            settingsUseCase.updateSubscriptionPeriod(mergedSub).collect {}
                        }
                    }
                }
            }
            // Сервер не отдал настройки (первый вход / нет строки) — локальные остаются.
            result.userSettingsSynced = true
            emit(ResultState.Success(result.copy()))
        }

        // 1.1.1 Отдельный профиль рабочей недели — LWW по client updatedAt.
        if (!syncWorkScheduleProfile(bearerToken)) settingsUploadSucceeded = false

        // 1.2 SalarySetting — та же схема LWW: локальный updatedAt против серверного
        // `updated_at` (SalarySettingResponse). Нет строки на сервере или сеть —
        // выгружаем только если есть что пушить (settingsPending).
        val localSalary = salarySettingUseCase.salarySettingFlow().first()
        val remoteSalary = try {
            (settingManager.getSalarySettingFromRemote(bearerToken)
                .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)?.data
        } catch (e: Exception) { null }
        val salaryAction = if (remoteSalary == null) {
            if (settingsPending) SettingsSyncAction.PUSH else SettingsSyncAction.NOOP
        } else {
            SettingsLww.decide(localSalary.updatedAt, remoteSalary.updatedAt)
        }
        if (salaryAction == SettingsSyncAction.PUSH) {
            var ok = false
            settingManager.saveSalarySettingInRemote(localSalary, bearerToken)
                .catch { e ->
                    settingsUploadSucceeded = false
                    emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения SalarySetting: ${NetworkErrorMapper.humanMessage(e)}")))
                }
                .collect { s ->
                    if (s is ResultState.Success) ok = true
                    if (s is ResultState.Error) settingsUploadSucceeded = false
                }
            if (ok) {
                adoptRemoteSalaryUpdatedAt(bearerToken, pushedUpdatedAt = localSalary.updatedAt)
                result.salarySettingsSynced = true
                emit(ResultState.Success(result.copy()))
            }
        } else if (remoteSalary != null) {
            if (salaryAction == SettingsSyncAction.PULL) {
                salarySettingUseCase.saveSalarySetting(remoteSalary).collect {}
            }
            result.salarySettingsSynced = true
            emit(ResultState.Success(result.copy()))
        }

        // 1.3 Тарифные ставки (monthOfYear / /year/) — push если менялось, pull-merge.
        val localMonths = calendarUseCase.loadFlowMonthOfYearListState().first()
        if (settingsPending && localMonths.isNotEmpty()) {
            settingManager.saveMonthOfYearListInRemote(localMonths.map { it.copy(days = emptyList()) }, bearerToken)
                .catch { settingsUploadSucceeded = false }
                .collect { if (it is ResultState.Error) settingsUploadSucceeded = false }
        }
        settingManager.getMonthOfYearListFromRemote(bearerToken)
            .catch { }
            .collect { loadState ->
                if (loadState is ResultState.Success && loadState.data.isNotEmpty()) {
                    val serverMonths = loadState.data
                    val local = calendarUseCase.loadFlowMonthOfYearListState().first()
                    val toSave = if (local.isEmpty()) serverMonths else {
                        val byKey = serverMonths.associateBy { it.year to it.month }
                        local.map { l ->
                            val s = byKey[l.year to l.month]
                            if (s != null) l.copy(tariffRate = s.tariffRate, dateSetTariffRate = s.dateSetTariffRate) else l
                        }
                    }
                    calendarUseCase.saveCalendar(toSave).collect {}
                }
            }

        // 1.4 Дни отвлечений (ReleaseDay) — push если менялось, затем pull (full-replace).
        if (settingsPending) {
            val localReleaseDays = releaseDayUseCase.getAll()
            settingManager.saveReleaseDaysInRemote(localReleaseDays, bearerToken)
                .catch { settingsUploadSucceeded = false }
                .collect { if (it is ResultState.Error) settingsUploadSucceeded = false }
        }
        settingManager.getReleaseDaysFromRemote(bearerToken)
            .catch { e -> emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки дней отвлечений: ${NetworkErrorMapper.humanMessage(e)}"))) }
            .collect { loadState ->
                if (loadState is ResultState.Success) {
                    releaseDayUseCase.replaceAllFromRemote(loadState.data).collect {}
                    result.releaseDaysSynced = true
                    emit(ResultState.Success(result.copy()))
                }
            }

        // 1.5 Серии и станции — слияние с сервером при каждой синхронизации (не только при
        // pending). Напарники: при локальном изменении сервер получает полный список (включая
        // пустой — это удаление всех записей). На остальных устройствах серверный
        // список всегда заменяет локальный, даже если локальный справочник не пуст.
        if (!syncLocomotiveSeries(bearerToken)) settingsUploadSucceeded = false
        // Станции сливаются с сервером при каждой синхронизации (не только при pending).
        if (!syncStationNorms(bearerToken)) settingsUploadSucceeded = false
        val localPartners = partnerRepository.getAll()
        if (settingsPending) {
            settingManager.savePartnersInRemote(localPartners, bearerToken)
                .catch { settingsUploadSucceeded = false }
                .collect { if (it is ResultState.Error) settingsUploadSucceeded = false }
        } else {
            settingManager.getPartnersFromRemote(bearerToken).catch { }.collect { s ->
                if (s is ResultState.Success) partnerRepository.replaceAll(s.data).collect {}
            }
        }

        // Настройки выгружены — снимаем флаг «есть несинхронизированные настройки».
        if (settingsPending && settingsUploadSucceeded) {
            sharedPrefs.setSettingsSyncPending(false)
        }

        // ============ ЧАСТЬ 2. МАРШРУТЫ (fetch → merge → apply) ============
        val allErrors = mutableListOf<String>()
        val allWarnings = mutableListOf<String>()

        val localAll = routeUseCase.listRouteWithDeleting()
        val localById = localAll.associateBy { it.basicData.id }

        // 2.1 Тянем изменения с сервера: только то, что поменялось с прошлой
        // синхронизации. Обход страниц идёт целиком до применения — оборванный
        // обход не должен ни менять локальные данные, ни двигать курсор.
        //
        // full_resync означает, что сервер не стал обслуживать курсор (нет,
        // просрочен, чужой, битый) и отдал данные с нуля. Даже такой ответ не
        // используется как отрицательное доказательство: удаление принимается
        // только по явному tombstone.
        val delta: RouteDeltaSnapshot = try {
            routesManager.loadRouteDelta(
                cursor = cursorForRequest(
                    // Pending означает, что предыдущему ответу нельзя доверять.
                    // Обычная дельта не повторит давно существующие на сервере
                    // маршруты, поэтому начинаем обход с нуля и даём серверным
                    // записям автоматически отменить ошибочную пометку корзины.
                    stored = sharedPrefs.getRouteSyncCursor().takeUnless {
                        localAll.any { route -> route.basicData.remoteDeletionPending }
                    },
                    hasLocalRoutes = localAll.isNotEmpty(),
                ),
                bearerToken = bearerToken,
            )
        } catch (e: Exception) {
            emit(ResultState.Error(ErrorEntity(message = "Ошибка загрузки маршрутов: ${NetworkErrorMapper.humanMessage(e)}")))
            return@flow
        }
        val serverRoutes: List<Route> = delta.routes
        val serverById = serverRoutes.associateBy { it.basicData.id }

        // Сбой применения скачанного запрещает двигать курсор: иначе изменение
        // числилось бы полученным, а на устройстве его нет.
        var downloadFailures = 0

        // 2.2 Удаления, сделанные локально → удалить на сервере, затем жёстко локально.
        // (Раньше блок был мёртв из-за guard'а remoteRouteId, который нигде не заполнялся,
        //  поэтому удаления не доходили до сервера.)
        for (route in localAll.filter {
            it.basicData.isDeleted &&
                !it.basicData.remoteDeletionPending &&
                it.basicData.deletionReason != "REMOTE_SYNC_DELETE"
        }) {
            val routeId = route.basicData.id
            val label = routeLabel(route)
            // Раньше здесь была срезка «маршрута нет в выгрузке — значит сервер
            // о нём уже не знает, DELETE не нужен». При дельте выгрузка неполна
            // по определению, и такая срезка означала бы, что удаление не
            // доедет до сервера, тумбстон не появится и на других устройствах
            // маршрут воскреснет. DELETE идемпотентен (на неизвестный id сервер
            // отвечает 200), поэтому зовём его всегда.
            try {
                var handled = false
                routesManager.deleteRouteInRemote(routeId, bearerToken).collect { del ->
                    when (del) {
                        is ResultState.Success -> {
                            routeUseCase.acknowledgeRemoteDeletion(
                                routeId,
                                Clock.System.now().toEpochMilliseconds()
                            ).collect {}
                            result.routesDeletedRemote++
                            handled = true
                        }
                        is ResultState.Error -> {
                            val msg = del.entity.message ?: del.entity.throwable?.message ?: "Ошибка"
                            // 404 — на сервере уже нет: считаем удаление успешным.
                            if (msg.contains("404") || msg.contains("not found", ignoreCase = true)) {
                                routeUseCase.acknowledgeRemoteDeletion(
                                    routeId,
                                    Clock.System.now().toEpochMilliseconds()
                                ).collect {}
                                result.routesDeletedRemote++
                            } else {
                                allErrors.add("[$routeId] Удаление $label: $msg")
                            }
                            handled = true
                        }
                        else -> {}
                    }
                }
                if (!handled) { /* Loading only */ }
            } catch (e: Exception) {
                allErrors.add("[$routeId] Удаление $label: ${NetworkErrorMapper.humanMessage(e)}")
                e.sendToSentry("SyncManager", "syncBidirectional_delete")
            }
        }

        // Только локальное пользовательское удаление имеет приоритет над
        // серверной записью. Серверное pending-удаление обязано самоисцелиться,
        // если сервер снова (или всё ещё) возвращает полный маршрут.
        val locallyDeletedIds = localAll.filter {
            it.basicData.isDeleted && it.basicData.deletionReason != "REMOTE_SYNC_DELETE"
        }.map { it.basicData.id }.toSet()

        // 2.3 Серверные маршруты → merge в локальную БД (LWW по updatedAt).
        val handledIds = mutableSetOf<String>()
        for (server in serverRoutes) {
            handledIds.add(server.basicData.id)
            val id = server.basicData.id
            if (id in locallyDeletedIds) continue // локальное удаление в приоритете
            val local = localById[id]
            if (local != null && serverRouteCancelsPendingDeletion(local)) {
                if (saveDownloadedRoute(server, local)) result.routesDownloaded++ else downloadFailures++
                continue
            }
            // Миграция старых установок: раньше remoteRouteId не заполнялся.
            // Сам факт наличия id на сервере надёжно доказывает, что маршрут уже
            // был облачным; сохраняем локальный маркер до дальнейших правок.
            if (local != null && local.basicData.remoteRouteId.isNullOrBlank()) {
                routeUseCase.setRemoteRouteIdRoute(id, id).collect {}
            }
            when {
                local == null -> {
                    // Новый маршрут с другого устройства.
                    if (saveDownloadedRoute(server, local)) result.routesDownloaded++ else downloadFailures++
                }
                local.basicData.isSynchronized -> {
                    // Локально не менялся: берём серверный, если он свежее.
                    if (server.basicData.updatedAt > local.basicData.updatedAt) {
                        if (saveDownloadedRoute(server, local)) result.routesDownloaded++ else downloadFailures++
                    }
                }
                else -> {
                    // Локально есть несохранённые правки → LWW.
                    if (local.basicData.updatedAt >= server.basicData.updatedAt) {
                        pushRoute(local, bearerToken, allWarnings, allErrors)?.let { if (it) result.routesUploaded++ }
                    } else {
                        if (saveDownloadedRoute(server)) result.routesDownloaded++ else downloadFailures++
                    }
                }
            }
        }

        // 2.4 Удаления, сделанные на другом устройстве.
        //
        // Единственный допустимый триггер — явный tombstone в deletedIds.
        // Отсутствие в ответе, включая full_resync, ничего не удаляет.
        val deletionCandidates = mutableListOf<Route>()
        for (local in deletionSuspects(localAll, delta)) {
            if (local.basicData.isDeleted) {
                // Старый pending больше не требует отдельного решения: явный
                // tombstone сервера является достаточным подтверждением.
                if (local.basicData.remoteDeletionPending) {
                    routeUseCase.acknowledgeRemoteDeletion(
                        local.basicData.id,
                        Clock.System.now().toEpochMilliseconds(),
                    ).collect { if (it is ResultState.Error) downloadFailures++ }
                }
                continue
            }
            if (canDeleteLocalRouteMissingFromServer(local)) {
                // Только подтверждённо синхронизированный маршрут можно считать
                // удалённым на другом устройстве. Наличие remoteRouteId недостаточно:
                // маршрут мог быть изменён локально после последней синхронизации.
                deletionCandidates.add(local)
            } else {
                // Маршрут с локальными правками не удаляем никогда — ни по
                // отсутствию в выгрузке, ни по тумбстону. Правка новее удаления,
                // поэтому выгружаем её обратно на сервер.
                handledIds.add(local.basicData.id)
                pushRoute(local, bearerToken, allWarnings, allErrors)?.let { if (it) result.routesUploaded++ }
            }
        }

        // 2.5 Локальные правки, о которых сервер ещё не знает.
        //
        // Раньше их выгружал шаг 2.4: маршрут, которого нет в полном списке,
        // выгружался повторно. При дельте сервер присылает только изменения, такой
        // маршрут в ответе не появится вовсе — и правка не уехала бы никогда.
        // Поэтому «грязные» маршруты выгружаются явным шагом.
        for (local in localAll) {
            if (local.basicData.isDeleted) continue
            if (local.basicData.isSynchronized) continue
            if (local.basicData.id in handledIds) continue
            pushRoute(local, bearerToken, allWarnings, allErrors)?.let { if (it) result.routesUploaded++ }
        }

        for (local in deletionCandidates) {
            // Явный tombstone достаточен: маршрут хранится в корзине 30 дней,
            // отдельного пользовательского подтверждения не требуется.
            var removed = true
            routeUseCase.markAsPendingRemoteDeletion(local).collect {
                if (it is ResultState.Error) removed = false
            }
            if (removed) {
                routeUseCase.acknowledgeRemoteDeletion(
                    local.basicData.id,
                    Clock.System.now().toEpochMilliseconds(),
                ).collect { if (it is ResultState.Error) removed = false }
            }
            if (removed) result.routesDeletedLocal++ else downloadFailures++
        }

        // Retention-очистка запускается после каждой синхронизации. Удаляются
        // только подтверждённые записи старше 30 дней; pending и активные
        // маршруты защищены политикой репозитория.
        val trashRetentionMs = 30L * 24L * 60L * 60L * 1000L
        val trashCutoff = Clock.System.now().toEpochMilliseconds() - trashRetentionMs
        for (route in routeUseCase.listTrash().filter {
            val deletedAt = it.basicData.deletedAt
            deletedAt != null && deletedAt <= trashCutoff &&
                com.z_company.domain.entities.route.TrashPurgePolicy.canPurgeManually(it)
        }) {
            routeUseCase.purgeRoute(
                route,
                com.z_company.domain.entities.route.PhysicalDeletionReason.TRASH_RETENTION_EXPIRED,
            ).collect { if (it is ResultState.Error) downloadFailures++ }
        }

        // Курсор сохраняем последним и только когда всё скачанное применено.
        //
        // Отложенные на подтверждение пользователем удаления тоже держат курсор:
        // тумбстон уже не повторится, а решение ещё не принято. Пусть лучше
        // следующая синхронизация принесёт его заново.
        val deltaCursor = delta.cursor
        if (downloadFailures == 0 && result.pendingDeletionRouteIds.isEmpty() && !deltaCursor.isNullOrBlank()) {
            sharedPrefs.setRouteSyncCursor(deltaCursor)
        }

        result.routesDone = true
        result.routeWarnings = allWarnings
        result.routeErrors = allErrors
        emit(ResultState.Success(result.copy()))

        // ============ ФИНАЛ ============
        if (allErrors.isEmpty()) {
            val timestamp = Clock.System.now().toEpochMilliseconds()
            sharedPrefs.setLastSyncTimestamp(timestamp)
            emit(ResultState.Success(result.copy(timestamp = timestamp)))
        } else {
            emit(ResultState.Error(ErrorEntity(message = allErrors.joinToString("\n"))))
        }
        } finally {
            endSync()
        }
    }.flowOn(Dispatchers.Default).abortOnSessionExpired().withSyncDeadline()

    /**
     * «Значительное» удаление — либо абсолютно большое количество маршрутов, либо
     * заметная доля от всех ранее синхронизированных локальных маршрутов. Порог
     * специально не реагирует на удаление 1 маршрута с другого устройства — это
     * нормальный частый сценарий, спрашивать подтверждение на него было бы шумно.
     */
    /**
     * Справочник станций: слияние с сервером. Скачивает станции и надгробия, сливает с
     * локальными по каждой станции (кто новее — тот и прав, удаление — тоже запись), пишет
     * результат локально и отправляет, если сервер отстаёт. Пустой список не отправляется
     * (сервер принял бы его за full-replace старого клиента). Возвращает false, если сеть
     * не отдала справочник или отправка не удалась; тогда локальное не меняем.
     */
    private suspend fun syncStationNorms(bearerToken: String): Boolean = try {
        syncStationNormsUnsafe(bearerToken)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Локальная схема справочника станций может быть повреждена («no such table/column»):
        // это не должно ломать всю синхронизацию и показываться пользователю. Только тип ошибки.
        println("SyncManager: syncStationNorms skipped: ${e::class.simpleName}")
        false
    }

    private suspend fun syncStationNormsUnsafe(bearerToken: String): Boolean {
        var remote: StationSnapshot? = null
        settingManager.getNormaTimeStationsFromRemote(bearerToken)
            .catch { }
            .collect { if (it is ResultState.Success) remote = it.data }
        val server = remote ?: return false

        val localStations = stationNormRepository.getAll()
        val staleBefore = Clock.System.now().toEpochMilliseconds() - STATION_TOMBSTONE_TTL_MS
        val localTombstones = stationNormRepository.getTombstones().filter { it.deletedAt >= staleBefore }
        val merged = StationNormMerge.merge(localStations, localTombstones, server.stations, server.tombstones)

        if (merged.stations.toSet() != localStations.toSet() ||
            merged.tombstones.toSet() != stationNormRepository.getTombstones().toSet()
        ) {
            stationNormRepository.applySync(merged.stations, merged.tombstones).collect {}
        }
        redirectStationReferences(StationNormMerge.redirects(merged.stations, merged.tombstones))

        val serverBehind = merged.stations.toSet() != server.stations.toSet() ||
            merged.tombstones.toSet() != server.tombstones.toSet()
        if (!serverBehind || (merged.stations.isEmpty() && merged.tombstones.isEmpty())) return true

        var ok = true
        settingManager.saveNormaTimeStationsInRemote(merged.stations, merged.tombstones, bearerToken)
            .catch { ok = false }
            .collect { if (it is ResultState.Error) ok = false }
        return ok
    }

    /**
     * После схлопывания дублей станций (см. [StationNormMerge]) маршруты могут ссылаться на
     * удалённый дубль — перенаправляем ссылки приёмки/сдачи на оставшуюся станцию с тем же
     * названием. Сохранение помечает маршрут несинхронизированным, и правка уходит на сервер.
     */
    private suspend fun redirectStationReferences(redirects: Map<String, String>) {
        if (redirects.isEmpty()) return
        routeUseCase.getListRoutes().forEach { route ->
            val touched = route.locomotives.any {
                it.acceptanceStationId in redirects || it.deliveryStationId in redirects
            }
            if (!touched) return@forEach
            val updated = route.copy(
                locomotives = route.locomotives.map {
                    it.copy(
                        acceptanceStationId = it.acceptanceStationId?.let { id -> redirects[id] ?: id },
                        deliveryStationId = it.deliveryStationId?.let { id -> redirects[id] ?: id },
                    )
                }.toMutableList()
            )
            routeUseCase.saveRoute(updated).collect {}
        }
    }

    /** Справочник серий локомотивов: слияние с сервером, как у станций ([syncStationNorms]). */
    private suspend fun syncLocomotiveSeries(bearerToken: String): Boolean = try {
        syncLocomotiveSeriesUnsafe(bearerToken)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Локальная схема справочника серий может быть повреждена («no such table/column»):
        // это не должно ломать всю синхронизацию и показываться пользователю. Только тип ошибки.
        println("SyncManager: syncLocomotiveSeries skipped: ${e::class.simpleName}")
        false
    }

    private suspend fun syncLocomotiveSeriesUnsafe(bearerToken: String): Boolean {
        var remote: SeriesSnapshot? = null
        settingManager.getNormaTimeLocomotivesFromRemote(bearerToken)
            .catch { }
            .collect { if (it is ResultState.Success) remote = it.data }
        val server = remote ?: return false

        // Паспортные поля (объём ГР, оси, нажатие, вес, секции): серии после миграции БД и серии от старых клиентов
        // заполняются значениями по умолчанию до слияния, чтобы значения ушли на сервер с новым updatedAt.
        locomotiveSeriesRepository.prefillBrakeDefaults()
        val localSeries = locomotiveSeriesRepository.getAll()
        val staleBefore = Clock.System.now().toEpochMilliseconds() - STATION_TOMBSTONE_TTL_MS
        val allLocalTombstones = locomotiveSeriesRepository.getTombstones()
        val mergedRaw = LocomotiveSeriesMerge.merge(
            localSeries,
            allLocalTombstones.filter { it.deletedAt >= staleBefore },
            server.series,
            server.tombstones,
        )
        // Серии от старых клиентов, которых у нас ещё не было, тоже получают значения по умолчанию;
        // у заполненных (миграция локальная 28) досыпается длина серии, если её нет - разово на
        // устройство: после него пустая длина - очистка пользователем и не восстанавливается.
        val nowMs = Clock.System.now().toEpochMilliseconds()
        val prefillLength = !sharedPrefs.isLocoLengthPrefilled()
        val merged = mergedRaw.copy(
            series = mergedRaw.series.map {
                when {
                    LocoSeriesDefaults.needsDefaults(it) -> with(LocoSeriesDefaults) { it.withDefaults() }.copy(updatedAt = nowMs)
                    prefillLength && LocoSeriesDefaults.needsLength(it) -> it.copy(lengthM = LocoSeriesDefaults.forSeries(it.name).lengthM, updatedAt = nowMs)
                    else -> it
                }
            }
        )
        if (prefillLength) sharedPrefs.setLocoLengthPrefilled(true)

        if (merged.series.toSet() != localSeries.toSet() || merged.tombstones.toSet() != allLocalTombstones.toSet()) {
            locomotiveSeriesRepository.applySync(merged.series, merged.tombstones).collect {}
        }

        val serverBehind = merged.series.toSet() != server.series.toSet() ||
            merged.tombstones.toSet() != server.tombstones.toSet()
        if (!serverBehind || (merged.series.isEmpty() && merged.tombstones.isEmpty())) return true

        var ok = true
        settingManager.saveNormaTimeLocomotivesInRemote(merged.series, merged.tombstones, bearerToken)
            .catch { ok = false }
            .collect { if (it is ResultState.Error) ok = false }
        return ok
    }

    private fun isSignificantRouteDeletion(deletionCount: Int, totalSyncedLocal: Int): Boolean {
        if (deletionCount >= SIGNIFICANT_DELETION_MIN_COUNT) return true
        if (deletionCount < 2) return false
        val ratio = deletionCount.toDouble() / totalSyncedLocal.coerceAtLeast(1)
        return ratio >= SIGNIFICANT_DELETION_MIN_RATIO
    }

    /**
     * Применяет удаление маршрутов, отложенное в syncBidirectional из-за того, что оно
     * было признано значительным (см. [SyncBidirectionalResult.pendingDeletionRouteIds]).
     * Вызывается ТОЛЬКО после явного подтверждения пользователем в UI. Ничего не шлёт
     * на сервер — маршруты там уже отсутствуют, только чистит локальную БД.
     */
    fun applyPendingRouteDeletions(routeIds: List<String>): Flow<ResultState<Int>> = flow {
        emit(ResultState.Loading())
        val localById = routeUseCase.listRouteWithDeleting().associateBy { it.basicData.id }
        var deletedCount = 0
        for (id in routeIds) {
            val local = localById[id] ?: continue
            // Защита от устаревшего/неполного списка pending-удалений и от гонки
            // с локальным редактированием: несинхронизированные маршруты нельзя
            // удалять автоматически ни при каких обстоятельствах.
            if (!canDeleteLocalRouteMissingFromServer(local)) continue
            routeUseCase.markAsRemoved(local).collect {}
            deletedCount++
        }
        emit(ResultState.Success(deletedCount))
    }.flowOn(Dispatchers.Default)

    /**
     * Справки ВУ-45, удалённые на другом устройстве: сервер прислал их список без локальной справки. Применяется только к рейсу,
     * чистому локально (иначе справка могла быть создана здесь и ещё не отправлена), и только к справкам не новее копии рейса.
     */
    private fun pruneRemoteDeletedCertificates(server: Route, local: Route?) {
        if (!RemoteFeatureFlags.remoteCertificatesEnabled || local == null || !local.basicData.isSynchronized) return
        runCatching { brakeCertificates?.pruneDeletedRemotely(server.basicData.id, server.brakeCertificates, local.basicData.updatedAt) }
    }

    /**
     * Сохранить маршрут, пришедший с сервера (пометив синхронизированным).
     * @return true — сохранён. Неудача запрещает двигать курсор дельты: иначе
     *   изменение числилось бы полученным, а на устройстве его нет.
     */
    private suspend fun saveDownloadedRoute(server: Route, local: Route? = null): Boolean {
        val orderedServer = server.preserveSectionOrderFrom(local)
        val r = orderedServer.copy(
            basicData = server.basicData.copy(
                timeStartWorkBeforeArrival = server.downloadedActualStart(local),
                isSynchronized = true,
                // Локальный маркер того, что маршрут уже существовал в облаке.
                // Нужен, чтобы отличить его от нового локального маршрута, если
                // серверный список больше не содержит этот id.
                remoteRouteId = server.basicData.remoteRouteId ?: server.basicData.id
            )
        )
        var saved = true
        routeUseCase.saveRouteAfterLoading(r).collect { if (it is ResultState.Error) saved = false }
        if (saved) {
            pruneRemoteDeletedCertificates(server, local)
            runCatching { brakeCertificates?.mergeRemote(server.basicData.id, server.brakeCertificates) }
        }
        return saved
    }

    private fun Route.downloadedActualStart(local: Route?): Long? {
        if (turnaroundWorkStart == null) return null
        val sourceId = passengers.firstOrNull { it.isWorkStartByArrival && it.timeArrival != null }?.passengerId
        val localSourceId = local?.passengers?.firstOrNull { it.isWorkStartByArrival }?.passengerId
        return basicData.timeStartWorkBeforeArrival
            ?: local?.basicData?.timeStartWorkBeforeArrival?.takeIf { sourceId == localSourceId }
            ?: actualWorkStart
    }

    /**
     * Выгрузить один локальный маршрут на сервер и пометить синхронизированным.
     * @return true — успех, false — ошибка (добавлена в [errors]), null — не выполнялось.
     */
    private suspend fun pushRoute(
        route: Route,
        bearerToken: String,
        warnings: MutableList<String>,
        errors: MutableList<String>
    ): Boolean? {
        val routeId = route.basicData.id
        val label = routeLabel(route)
        var ok: Boolean? = null
        routesManager.saveRouteInRemote(route, bearerToken)
            .catch { e -> errors.add("[$routeId] $label: ${NetworkErrorMapper.humanMessage(e)}"); ok = false }
            .collect { saveResult ->
                when (saveResult) {
                    is ResultState.Success -> {
                        saveResult.data.warnings.forEach { w -> warnings.add("[$routeId] $label: $w") }
                        routeUseCase.setSynchronizedRoute(routeId).collect {}
                        routeUseCase.setRemoteRouteIdRoute(routeId, routeId).collect {}
                        ok = true
                    }
                    is ResultState.Error -> {
                        errors.add("[$routeId] $label: ${saveResult.entity.message ?: saveResult.entity.throwable?.message ?: "Ошибка"}")
                        ok = false
                    }
                    else -> {}
                }
            }
        return ok
    }

    /**
     * Выгрузить настройки на сервер сразу после локального сохранения
     * (маршруты уже так делают через syncRoute). Fire-and-forget: тихо взводит флаг
     * [SharedPreferencesRepositories.setSettingsSyncPending] и снимает его при успехе,
     * чтобы двусторонняя синхронизация знала, нужно ли пушить настройки.
     * Гейт по подписке — как у остальной синхронизации.
     */
    /**
     * После успешного push сервер ставит СВОЙ updateAt (клиентский игнорирует).
     * Перенимаем его локально, чтобы следующий синк не делал лишний pull/push.
     * Только если за время push локальная запись не менялась (иначе новая
     * правка стала бы «равной» серверной и потерялась бы).
     */
    private suspend fun adoptRemoteUserSettingsUpdateAt(bearerToken: String, pushedUpdateAt: Long) {
        val remote = try {
            (settingManager.getUserSettingFromRemote(bearerToken)
                .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)?.data
        } catch (e: Exception) { null } ?: return
        val localNow = settingsUseCase.getUserSetting()
        if (localNow.updateAt == pushedUpdateAt && remote.updateAt != localNow.updateAt) {
            settingsUseCase.setUpdateAt(remote.updateAt).collect {}
        }
    }

    /** То же для SalarySetting (серверное `updated_at`); см. [adoptRemoteUserSettingsUpdateAt]. */
    private suspend fun adoptRemoteSalaryUpdatedAt(bearerToken: String, pushedUpdatedAt: Long) {
        val remote = try {
            (settingManager.getSalarySettingFromRemote(bearerToken)
                .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)?.data
        } catch (e: Exception) { null } ?: return
        val localNow = salarySettingUseCase.getSalarySetting()
        if (localNow.updatedAt == pushedUpdatedAt && remote.updatedAt != localNow.updatedAt) {
            salarySettingUseCase.setUpdatedAt(remote.updatedAt).collect {}
        }
    }

    fun autoPushSettings(bearerToken: String): Flow<ResultState<Unit>> = flow {
        beginSync()
        try {
            emit(ResultState.Loading())
        sharedPrefs.setSettingsSyncPending(true)

        val localUserSettingsState = settingsUseCase.getFlowCurrentSettingsState()
            .first { it is ResultState.Success || it is ResultState.Error }
        if (localUserSettingsState !is ResultState.Success) { emit(ResultState.Success(Unit)); return@flow }
        val local = localUserSettingsState.data
        if (local.subscriptionPeriod <= Clock.System.now().toEpochMilliseconds()) {
            // Без подписки синхронизация недоступна — просто выходим (флаг останется взведён).
            emit(ResultState.Success(Unit)); return@flow
        }

        var allOk = true
        val remoteSub = try {
            (settingManager.getUserSettingFromRemote(bearerToken)
                .first { it is ResultState.Success || it is ResultState.Error } as? ResultState.Success)?.data?.subscriptionPeriod ?: 0L
        } catch (e: Exception) { 0L }
        val mergedSub = maxOf(local.subscriptionPeriod, remoteSub)
        var userOk = false
        settingManager.saveUserSettingInRemote(local.copy(subscriptionPeriod = mergedSub), bearerToken)
            .catch { allOk = false }
            .collect {
                if (it is ResultState.Success) userOk = true
                if (it is ResultState.Error) allOk = false
            }
        if (userOk) adoptRemoteUserSettingsUpdateAt(bearerToken, pushedUpdateAt = local.updateAt)

        var salaryOk = false
        val localSalary = salarySettingUseCase.salarySettingFlow().first()
        settingManager.saveSalarySettingInRemote(localSalary, bearerToken)
            .catch { allOk = false }
            .collect {
                if (it is ResultState.Success) salaryOk = true
                if (it is ResultState.Error) allOk = false
            }
        if (salaryOk) adoptRemoteSalaryUpdatedAt(bearerToken, pushedUpdatedAt = localSalary.updatedAt)

        val localMonths = calendarUseCase.loadFlowMonthOfYearListState().first()
        if (localMonths.isNotEmpty()) {
            settingManager.saveMonthOfYearListInRemote(localMonths.map { it.copy(days = emptyList()) }, bearerToken)
                .catch { allOk = false }.collect {}
        }
        val localReleaseDays = releaseDayUseCase.getAll()
        settingManager.saveReleaseDaysInRemote(localReleaseDays, bearerToken)
            .catch { allOk = false }.collect { if (it is ResultState.Error) allOk = false }

        val localWorkSchedule = sharedPrefs.getWorkScheduleProfile()
        settingManager.saveWorkScheduleProfileInRemote(localWorkSchedule, bearerToken)
            .catch { allOk = false }
            .collect { state ->
                if (state is ResultState.Success && state.data.updatedAt >= localWorkSchedule.updatedAt) {
                    adoptRemoteWorkSchedule(state.data)
                }
                if (state is ResultState.Error) allOk = false
            }
        syncCustomDays(bearerToken)

        if (!syncLocomotiveSeries(bearerToken)) allOk = false
        if (!syncStationNorms(bearerToken)) allOk = false
        val localPartners = partnerRepository.getAll()
        if (localPartners.isNotEmpty()) {
            settingManager.savePartnersInRemote(localPartners, bearerToken)
                .catch { allOk = false }
                .collect { if (it is ResultState.Error) allOk = false }
        }

        if (allOk) {
            sharedPrefs.setSettingsSyncPending(false)
            sharedPrefs.setLastSyncTimestamp(Clock.System.now().toEpochMilliseconds())
        }
        emit(ResultState.Success(Unit))
        } finally {
            endSync()
        }
    }.flowOn(Dispatchers.Default).abortOnSessionExpired().withSyncDeadline()

    fun firstSyncAfterRegistration(bearerToken: String): Flow<ResultState<SyncUploadResult>> = flow {
        beginSync()
        try {
            emit(ResultState.Loading())

        val result = SyncUploadResult()

        // 1. Сохранение UserSettings
        val localUserSettingsState = settingsUseCase.getFlowCurrentSettingsState()
            .first { it is ResultState.Success || it is ResultState.Error }
        if (localUserSettingsState is ResultState.Success) {
            val localUserSettings = localUserSettingsState.data
            val endTimeSubscription = sharedPrefs.getSubscriptionExpiration()
            // Защита подписки при первой выгрузке: берём максимум из SharedPrefs и сервера,
            // чтобы не перезаписать более длинную подписку, ранее сохранённую на сервере.
            val remoteSubscriptionPeriodFirst = try {
                val remoteState = settingManager.getUserSettingFromRemote(bearerToken)
                    .first { it is ResultState.Success || it is ResultState.Error }
                (remoteState as? ResultState.Success)?.data?.subscriptionPeriod ?: 0L
            } catch (e: Exception) {
                0L
            }
            val mergedSubscriptionPeriodFirst = maxOf(endTimeSubscription, remoteSubscriptionPeriodFirst)
            val l = localUserSettings.copy(subscriptionPeriod = mergedSubscriptionPeriodFirst)
            settingManager.saveUserSettingInRemote(l, bearerToken)
                .catch { e ->
                    emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения UserSettings: ${NetworkErrorMapper.humanMessage(e)}")))
                    return@catch
                }
                .collect { saveState ->
                    if (saveState is ResultState.Success) {
                        result.userSettingsSaved = true
                        emit(ResultState.Success(result.copy()))
                    } else if (saveState is ResultState.Error) {
                        emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения UserSettings: ${saveState.entity.message ?: NetworkErrorMapper.humanMessage(saveState.entity.throwable)}")))
                        return@collect
                    }
                }
        } else {
            result.userSettingsSaved = false
            emit(ResultState.Success(result.copy()))
        }

        // 2. Сохранение SalarySetting
        val localSalarySetting = salarySettingUseCase.salarySettingFlow().first()
        settingManager.saveSalarySettingInRemote(localSalarySetting, bearerToken)
            .catch { e ->
                emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения SalarySetting: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { saveState ->
                if (saveState is ResultState.Success) {
                    result.salarySettingsSaved = true
                    emit(ResultState.Success(result.copy()))
                } else if (saveState is ResultState.Error) {
                    emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения SalarySetting: ${saveState.entity.message ?: NetworkErrorMapper.humanMessage(saveState.entity.throwable)}")))
                    return@collect
                }
            }

        // 2.5. Сохранение тарифных ставок в Calendar (эндпоинт /v1/year/).
        // В Calendar хранятся ТОЛЬКО tariffRate и dateSetTariffRate для каждого месяца.
        // Производственный календарь (days) хранится отдельно в ProductionCalendarDay
        // и в /year/ не попадает — поэтому зануляем days перед отправкой.
        val localMonthOfYearListFirst = calendarUseCase.loadFlowMonthOfYearListState().first()
        if (localMonthOfYearListFirst.isNotEmpty()) {
            val tariffOnlyListFirst = localMonthOfYearListFirst.map { it.copy(days = emptyList()) }
            settingManager.saveMonthOfYearListInRemote(tariffOnlyListFirst, bearerToken)
                .catch { /* Не прерываем синхронизацию */ }
                .collect {}
        }

        // 3. Сохранение дней отвлечений (ReleaseDay)
        val localReleaseDaysFirst = releaseDayUseCase.getAll()
        settingManager.saveReleaseDaysInRemote(localReleaseDaysFirst, bearerToken)
            .catch { e ->
                emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения дней отвлечений: ${NetworkErrorMapper.humanMessage(e)}")))
                return@catch
            }
            .collect { saveState ->
                if (saveState is ResultState.Success) {
                    result.releaseDaysSaved = true
                    emit(ResultState.Success(result.copy()))
                } else if (saveState is ResultState.Error) {
                    emit(ResultState.Error(ErrorEntity(message = "Ошибка сохранения дней отвлечений: ${saveState.entity.message ?: NetworkErrorMapper.humanMessage(saveState.entity.throwable)}")))
                    return@collect
                }
            }

        syncWorkScheduleProfile(bearerToken)

        // 3.5. Синхронизация норм времени (серии локомотивов и станции).
        syncLocomotiveSeries(bearerToken)
        syncStationNorms(bearerToken)
        val localPartnersFirst = partnerRepository.getAll()
        if (localPartnersFirst.isNotEmpty()) {
            settingManager.savePartnersInRemote(localPartnersFirst, bearerToken)
                .catch { /* Не прерываем основную синхронизацию */ }
                .collect {}
        }

        // 4. Сохранение всех маршрутов
        val routes = routeUseCase.getListRoutesAsFlow().first()
        var savedCount = 0
        val allWarnings2 = mutableListOf<String>()
        val allErrors2 = mutableListOf<String>()
        for (route in routes) {
            if (!route.basicData.isSynchronized) {
                val label = routeLabel(route)
                routesManager.saveRouteInRemote(route, bearerToken)
                    .catch { e ->
                        allErrors2.add("$label: ${e.message}")
                        return@catch
                    }
                    .collect { saveResult ->
                        if (saveResult is ResultState.Success) {
                            val data = saveResult.data
                            if (data.warnings.isNotEmpty()) {
                                data.warnings.forEach { w -> allWarnings2.add("$label: $w") }
                            }
                            routeUseCase.setSynchronizedRoute(route.basicData.id).collect {}
                            routeUseCase.setRemoteRouteIdRoute(
                                route.basicData.id,
                                route.basicData.id
                            ).collect {}
                            savedCount++
                        } else if (saveResult is ResultState.Error) {
                            allErrors2.add("$label: ${saveResult.entity.message ?: saveResult.entity.throwable?.message ?: "Ошибка"}")
                        }
                    }
            }
        }
        result.routesSavedCount = savedCount
        result.routeWarnings = allWarnings2
        result.routeErrors = allErrors2
        emit(ResultState.Success(result.copy()))

        if (result.userSettingsSaved && result.salarySettingsSaved && result.releaseDaysSaved && result.routesSavedCount >= 0) {
            val timestamp = Clock.System.now().toEpochMilliseconds()
            sharedPrefs.setLastSyncTimestamp(timestamp)
            emit(ResultState.Success(result.copy(timestamp = timestamp)))
        } else if (allErrors2.isNotEmpty()) {
            emit(ResultState.Error(ErrorEntity(message = allErrors2.joinToString("\n"))))
        } else {
            emit(ResultState.Error(ErrorEntity(message = "Не все данные сохранены успешно")))
        }
        } finally {
            endSync()
        }
    }.flowOn(Dispatchers.Default).abortOnSessionExpired().withSyncDeadline()

    companion object {
        /** Как на сервере: надгробия старше полугода вычищаются. */
        private const val STATION_TOMBSTONE_TTL_MS = 180L * 24 * 3600 * 1000

        /** Даём экрану завершить первый кадр и локальные расчёты до тихой синхронизации. */
        const val SUBSCRIPTION_REQUIRED_MESSAGE = "Синхронизация доступна по подписке"
        const val BACKGROUND_SYNC_START_DELAY_MILLIS: Long = 1_500L
        const val AUTOMATIC_SYNC_COOLDOWN_MILLIS: Long = 5 * 60 * 1000L
        /**
         * Страховка от зависшей синхронизации, а не лимит на один запрос:
         * [withSyncDeadline] накрывает весь многошаговый флоу целиком — настройки,
         * календарь, график, маршруты.
         *
         * Прежние 25 с были меньше бюджета одного тяжёлого шага, поэтому обрывали
         * синхронизацию раньше, чем срабатывал HTTP-таймаут, и пользователь видел
         * ошибку вместо результата. Считаем по худшему случаю одного шага:
         * запрос 60 с + пауза 2 с + повтор 60 с = 122 с, плюс запас на остальные
         * шаги.
         */
        const val SYNC_OPERATION_TIMEOUT_MILLIS: Long = 180_000L

        // Пороги "значительного" удаления маршрутов при синхронизации — см. isSignificantRouteDeletion.
        private const val SIGNIFICANT_DELETION_MIN_COUNT = 3
        private const val SIGNIFICANT_DELETION_MIN_RATIO = 0.5

        /**
         * Формирует человекочитаемую метку маршрута: "Маршрут dd.MM.yy" + optional " №123"
         */
        fun routeLabel(route: Route): String {
            val date = route.basicData.timeStartWork?.let {
                val dt = Instant.fromEpochMilliseconds(it)
                    .toLocalDateTime(TimeZone.currentSystemDefault())
                "${dt.dayOfMonth.toString().padStart(2, '0')}.${
                    dt.monthNumber.toString().padStart(2, '0')
                }.${(dt.year % 100).toString().padStart(2, '0')}"
            } ?: "?"
            val number = route.basicData.number?.takeIf { it.isNotBlank() }?.let { " №$it" } ?: ""
            return "Маршрут $date$number"
        }
    }
}

/**
 * Сессия истекла — каждый следующий запрос с тем же токеном получит 401.
 * Первая такая ошибка завершает поток: не гоняем сервер по каждому из
 * десятков маршрутов и не показываем пользователю столбик одинаковых
 * строк, а разлогин уже запустил [SessionExpiredNotifier] из Ktor-клиента.
 * Отмена upstream проходит через `finally { endSync() }` — мьютекс отпускается.
 */
/** Сбой транспорта или 401 по bearer-токену — не повод для события в Sentry. */
internal fun isExpectedClientInfoFailure(e: Throwable): Boolean =
    NetworkErrorMapper.isConnectivityError(e) ||
        (e is ClientRequestException &&
            NetworkErrorMapper.isSessionExpiredResponse(
                statusCode = e.response.status.value,
                detailOrBody = e.message,
                hadAuthorization = true,
            ))

internal fun <T> Flow<ResultState<T>>.abortOnSessionExpired(): Flow<ResultState<T>> =
    transformWhile { state ->
        emit(state)
        !(state is ResultState.Error && NetworkErrorMapper.isSessionExpiredMessage(state.entity.message))
    }

/** Явный серверный tombstone может применяться только к clean-маршруту. */
internal fun canDeleteLocalRouteMissingFromServer(local: Route): Boolean =
    !local.basicData.isDeleted && local.basicData.isSynchronized

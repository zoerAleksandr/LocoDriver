package com.z_company.route.component.servicephase

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.z_company.domain.autorecord.MotionSample
import com.z_company.domain.brake.BrakeCertificateData
import com.z_company.domain.brake.BrakeCertificateEngine
import com.z_company.domain.brake.storage.BrakeCertificateUseCase
import com.z_company.domain.entities.route.Train
import com.z_company.domain.track.BrakeTestAnnouncements
import com.z_company.domain.track.Calibration
import com.z_company.domain.track.ActiveTrackChoice
import com.z_company.domain.track.AlternativeRouteComposer
import com.z_company.domain.track.TrackChoice
import com.z_company.domain.track.TrackChoiceCoordinator
import com.z_company.domain.track.TrackChoiceDecision
import com.z_company.domain.track.SectionTrackDivergence
import com.z_company.domain.track.inventoryFor
import com.z_company.domain.track.directionPreferredRoute
import com.z_company.domain.track.trackChoiceRules
import com.z_company.domain.track.resolveTrackInventory
import com.z_company.domain.track.profileAvailable
import com.z_company.domain.track.withTrainSpeedLimit
import com.z_company.domain.track.TrainParity
import com.z_company.domain.track.EdgeTraversal
import com.z_company.domain.track.Branches
import com.z_company.domain.track.FactRoute
import com.z_company.domain.track.GraphLeg
import com.z_company.domain.track.LegFit
import com.z_company.domain.track.LegMatch
import com.z_company.domain.track.LegSection
import com.z_company.domain.track.LivePosition
import com.z_company.domain.track.LiveProfile
import com.z_company.domain.track.PermanentSpeedAnnouncement
import com.z_company.domain.track.PermanentSpeedChange
import com.z_company.domain.track.permanentSpeedChangeAheadKm
import com.z_company.domain.track.permanentSpeedChangeTakenEffect
import com.z_company.domain.track.nearestPermanentSpeedChange
import com.z_company.domain.track.permanentSpeedChangesForTrain
import com.z_company.domain.track.permanentSpeedUnderTrain
import com.z_company.domain.track.ProfileWindow
import com.z_company.domain.track.SectionMatch
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionPicker
import com.z_company.domain.track.SectionSummary
import com.z_company.domain.track.ResolvedWarning
import com.z_company.domain.track.RestrictionJournalStore
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import com.z_company.domain.track.VirtualSection
import com.z_company.domain.track.VoiceCategory
import com.z_company.domain.track.VoiceCategorySettings
import com.z_company.domain.track.VoiceRepeatState
import com.z_company.domain.track.VoiceTriggers
import com.z_company.domain.track.latLonAt
import com.z_company.domain.track.TrackWarnings
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.RestrictionTrackOptions
import com.z_company.domain.track.RestrictionTrackSelection
import com.z_company.domain.track.RestrictionTrackZone
import com.z_company.domain.track.RestrictionTracks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SectionTrackInventoryRange
import com.z_company.domain.track.SignalAhead
import com.z_company.domain.track.SignalRules
import com.z_company.domain.track.SignalTrack
import com.z_company.domain.track.SpeedScale
import com.z_company.domain.track.TrackSignal
import com.z_company.domain.track.TravelParity
import com.z_company.domain.track.TrainLeg
import com.z_company.domain.track.WarningTransfer
import com.z_company.domain.util.GeoFix
import com.z_company.domain.util.TrainMapStop
import com.z_company.domain.track.LegWarnings
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.repository.remote_rest.tracks.AdvisorCoveredSpan
import com.z_company.route.autorecord.RestrictionTrackConfirmation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import kotlin.math.abs

internal data class ProfileWorkPeriod(val routeId: String, val endAtMs: Long?)

internal data class StandaloneTrainLength(val meters: Int, val workRouteId: String?)

/** Ручная длина на устройстве: отдельно для поездов и для профиля без привязанного поезда. */
internal class TrainLengthStore(context: android.content.Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("profile_train_length", android.content.Context.MODE_PRIVATE)
    private val standalone = app.getSharedPreferences("profile_standalone_length", android.content.Context.MODE_PRIVATE)

    fun all(): Map<String, Int> = prefs.all.mapNotNull { (id, value) ->
        (value as? Int)?.takeIf { it > 0 }?.let { id to it }
    }.toMap()

    fun set(trainId: String, meters: Int?) {
        prefs.edit().apply { if (meters == null) remove(trainId) else putInt(trainId, meters) }.apply()
    }

    suspend fun standaloneLength(): StandaloneTrainLength? = standaloneMutex.withLock {
        withContext(Dispatchers.IO) {
            standalone.getInt("meters", 0).takeIf { it > 0 }?.let { meters ->
                StandaloneTrainLength(meters, standalone.getString("workRouteId", null))
            }
        }
    }

    suspend fun setStandalone(length: StandaloneTrainLength?) = standaloneMutex.withLock {
        withContext(Dispatchers.IO) {
            val edit = standalone.edit()
            if (length == null) edit.remove("meters").remove("workRouteId")
            else edit.putInt("meters", length.meters).putString("workRouteId", length.workRouteId)
            edit.apply()
        }
    }

    private companion object {
        val standaloneMutex = Mutex()
    }
}

/** Отказ от предложения прошлых ДУ-61 (SharedPreferences `profile_offer_declined`, ключ «поезд|участок»): пока поезд тот же, не спрашиваем снова. */
internal class OfferDeclineStore(context: android.content.Context) {
    private val prefs = context.applicationContext.getSharedPreferences("profile_offer_declined", android.content.Context.MODE_PRIVATE)
    fun all(): Set<String> = prefs.all.keys.toSet()
    fun add(key: String) { prefs.edit().putBoolean(key, true).apply() }
}

/** Инструменты профиля переживают закрытие карты только внутри текущего рабочего маршрута. */
internal class ProfileSessionStore(context: android.content.Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("profile_session", android.content.Context.MODE_PRIVATE)

    fun restore(routeId: String): ProfileSessionSnapshot? {
        if (prefs.getString("route_id", null) != routeId) return null
        val started = prefs.getLong("measure_time", 0L)
        val sameBoot = prefs.getInt("stopwatch_boot", bootCount()) == bootCount()
        val stopwatchStart = prefs.getLong("stopwatch_start", 0L).takeIf { sameBoot && it > 0L }
        val stoppedElapsed = prefs.getLong("stopwatch_stopped", -1L).takeIf { sameBoot && it >= 0L }
        if (started <= 0L && stopwatchStart == null && stoppedElapsed == null) return null
        return ProfileSessionSnapshot(
            measure = if (started > 0L) {
                val sectionId = prefs.getString("measure_section", null)
                val axis = prefs.getLong("measure_axis", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(java.lang.Double::longBitsToDouble)
                val fix = GeoFix(
                    java.lang.Double.longBitsToDouble(prefs.getLong("measure_lat", 0L)),
                    java.lang.Double.longBitsToDouble(prefs.getLong("measure_lon", 0L)),
                    prefs.getFloat("measure_accuracy", -1f).takeIf { it >= 0f },
                )
                PersistedMeasure(sectionId, axis, fix, prefs.getDoubleCompat("measure_m", 0.0), prefs.getBoolean("measure_approx", true), prefs.getBoolean("measure_stopped", false))
            } else null,
            stopwatchStartMs = stopwatchStart,
            stopwatchStoppedMs = stoppedElapsed,
        )
    }

    fun saveMeasure(routeId: String, measure: PersistedMeasure?) {
        val e = prefs.edit().putString("route_id", routeId)
        if (measure == null) {
            listOf("measure_time", "measure_section", "measure_axis", "measure_lat", "measure_lon", "measure_accuracy", "measure_m", "measure_approx", "measure_stopped").forEach(e::remove)
        } else {
            e.putLong("measure_time", System.currentTimeMillis())
                .putString("measure_section", measure.sectionId)
                .putLong("measure_axis", measure.axisKm?.let(java.lang.Double::doubleToRawLongBits) ?: Long.MIN_VALUE)
                .putLong("measure_lat", java.lang.Double.doubleToRawLongBits(measure.fix.latitude))
                .putLong("measure_lon", java.lang.Double.doubleToRawLongBits(measure.fix.longitude))
                .putFloat("measure_accuracy", measure.fix.accuracyMeters ?: -1f)
                .putLong("measure_m", java.lang.Double.doubleToRawLongBits(measure.meters))
                .putBoolean("measure_approx", measure.approximate)
                .putBoolean("measure_stopped", measure.stopped)
        }
        e.apply()
    }

    fun saveStopwatch(routeId: String, startedAtMs: Long?, stoppedMs: Long?) {
        prefs.edit().putString("route_id", routeId)
            .putLong("stopwatch_start", startedAtMs ?: 0L)
            .putLong("stopwatch_stopped", stoppedMs ?: -1L)
            .putInt("stopwatch_boot", bootCount())
            .apply()
    }

    fun clear(routeId: String) {
        if (prefs.getString("route_id", null) == routeId) prefs.edit().clear().apply()
    }

    private fun android.content.SharedPreferences.getDoubleCompat(name: String, default: Double) =
        java.lang.Double.longBitsToDouble(getLong(name, java.lang.Double.doubleToRawLongBits(default)))

    private fun bootCount(): Int = runCatching {
        android.provider.Settings.Global.getInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT)
    }.getOrDefault(-1)
}

internal data class PersistedMeasure(
    val sectionId: String?, val axisKm: Double?, val fix: GeoFix, val meters: Double, val approximate: Boolean, val stopped: Boolean,
)
internal data class ProfileSessionSnapshot(
    val measure: PersistedMeasure?, val stopwatchStartMs: Long?, val stopwatchStoppedMs: Long?,
)

/** Строка списка выбора участка. */
internal class SectionRow(val summary: SectionSummary, val distanceM: Double?, val fitsLeg: Boolean?)

internal data class ProfileLocoMember(
    val locomotive: com.z_company.domain.entities.route.Locomotive,
    val series: com.z_company.domain.entities.norma_time.LocomotiveSeries?,
) {
    val name: String? get() = locomotive.series?.trim()?.takeIf(String::isNotEmpty)
}
internal data class ProfileTrainLoco(val members: List<ProfileLocoMember>)

/** Станция поезда с временами (для проб тормозов при отправлении): прибытие/отправление записаны в «Поезде». */
internal data class ProfileTrainStation(
    val name: String,
    val timeArrival: Long?,
    val timeDeparture: Long?,
    val orderIndex: Int,
    val id: String = "",
    val isFinal: Boolean = false,
)

/** Поезд маршрута для линии на профиле; [lengthM] null - длина не указана (линия не рисуется, остаётся точка). */
internal data class ProfileTrain(
    val id: String,
    val number: String?,
    val lengthM: Int?,
    val routeId: String = "",
    val loco: ProfileTrainLoco? = null,
    /** Станции поезда по порядку (список «Поезда») с записанными временами. */
    val stations: List<ProfileTrainStation> = emptyList(),
) {
    val certificateKey: Pair<String, String>?
        get() = (routeId to id).takeIf { routeId.isNotBlank() && routeId != com.z_company.route.Const.NULLABLE_ID && id.isNotBlank() }
}

internal fun profileTrainForMap(trains: List<ProfileTrain>, trainId: String?): ProfileTrain? =
    if (trainId == null) trains.lastOrNull() else trains.singleOrNull { it.id == trainId }

/** Только записи без номера пути общие. Привязанную запись нельзя показать на другом пути. */
internal fun du61AppliesToMapPath(warningPath: String?, selectedPath: String?): Boolean =
    warningPath == null || warningPath == selectedPath

/** Что показывать вместо графика, когда рисовать нечего. */
internal enum class ProfileEmpty {
    LOADING, LOAD_FAILED, NO_LOCATION, NO_SECTIONS, OFF_RAILS, NO_NEARBY, NO_DATA, NEED_LOGIN, TRACK_CHOICE, TRACK_UNAVAILABLE,
    /** На перегоне несколько участков, плеча нет, и ни один не выбран заранее - участок предлагает выбрать карта. */
    CHOOSE_SECTION,
}

/**
 * Состояние «Профиля пути» на карте: загруженные участки, выбранный участок (по положению либо вручную), направление и
 * живая позиция на профиле. Координаты нигде не логируются, на сервер ничего не уходит.
 */
@Stable
internal class ProfileModel(
    private val repo: SectionProfileRepository,
    private val calibrations: ProfileCalibrationStore,
    private val scope: CoroutineScope,
    private val railLookup: com.z_company.domain.util.RailStationLookup? = null,
    private val warningStore: TrackWarningStore? = null,
    private val voice: WarningVoice? = null,
    val voiceSettings: WarningVoiceSettings? = null,
    /** Журнал проследования: «действующие» предупреждения привязаны к поезду и переживают закрытие карты. */
    private val journal: com.z_company.domain.track.RestrictionJournalStore? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val lengthStore: TrainLengthStore? = null,
    private val declineStore: OfferDeclineStore? = null,
    /** Справочник серий: для сохранения длины локомотива из диалога профиля; null - сохранение недоступно. */
    private val locoSeries: com.z_company.domain.repositories.LocomotiveSeriesRepository? = null,
    private val onMeasureTrainLengthPassed: () -> Unit = {},
    private val sessionStore: ProfileSessionStore? = null,
    /** Участок плеча поезда: один и тот же участок для профиля плеча и всех экранов ДУ-61 ([ensureLegSection]). */
    private val legSections: LegSectionResolver? = null,
    private val certificates: BrakeCertificateUseCase? = null,
    private val recordedTrain: (routeId: String, trainId: String) -> Train? = { _, _ -> null },
    private val currentWorkStart: (routeId: String, nowMs: Long) -> Long? = { _, _ -> null },
    private val brakeProgressStore: BrakeTestProgressStore? = null,
) {
    /** Не вошёл в аккаунт: участки отдаются только вошедшему (25.10.2026), кэш прежнего аккаунта не показываем. */
    var needLogin by mutableStateOf(false)
        private set

    /** Список всех участков (название, длина, габарит) - без осей; по нему выбор вручную и поиск. */
    var summaries by mutableStateOf<List<SectionSummary>>(emptyList())
        private set

    /** Участки с загруженной осью и профилем: ближние к положению и выбранные вручную. */
    var sections by mutableStateOf<List<SectionProfile>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    private var loadingNear by mutableStateOf(false)
    private var nearCenter: GeoFix? = null

    /** Не удалось загрузить выбранный вручную участок (нет сети и нет в кэше). */
    var chooseError by mutableStateOf<String?>(null)
        private set
    private var choosingSection by mutableStateOf(false)
    private var chooseJob: Job? = null

    /**
     * Счётчик смен участка/плеча ([choose], [chooseSection], [followPickedLeg]): карта держит полноэкранный
     * лоадинг минимум SECTION_LOADING_MIN_MS после каждого тика — даже когда участок уже в кэше и загрузка
     * мгновенная (16.12.2026, по слову владельца: «сделай минимальное время отображения лоадинга где-то 1,5 сек»).
     */
    var sectionSwitchTick by mutableIntStateOf(0)
        private set

    /** Предпросмотр участка по старой точке (правило 11.12: вопрос задаёт только живой фикс): живой фикс пересмотрит его. */
    private var oldFixPreviewId: String? = null

    private var selectedTrain by mutableStateOf<ProfileTrain?>(null)
    /** Поезд, с которым открыта карта. */
    val train: ProfileTrain? get() = selectedTrain
    val isPassengerTrain by androidx.compose.runtime.derivedStateOf { SpeedScale.isPassengerTrainNumber(train?.number) }
    fun applicableBrakeTests(section: SectionProfile) = section.brakeTests.filter { it.appliesToTrain(isPassengerTrain) }

    val trainLengthKm: Double? get() = trainLengthM(train)?.let { it / 1000.0 }
    private var workPeriod by mutableStateOf<ProfileWorkPeriod?>(null)
    private var standaloneLength by mutableStateOf<StandaloneTrainLength?>(null)
    private var standaloneLengthEdited = false
    val activeWorkRouteId: String?
        get() = workPeriod?.takeIf { it.endAtMs == null || nowMs() < it.endAtMs }?.routeId

    suspend fun followWorkPeriod(period: ProfileWorkPeriod?) {
        val oldPeriod = workPeriod
        workPeriod = period
        if (period?.routeId != oldPeriod?.routeId) {
            oldPeriod?.routeId?.let { sessionStore?.clear(it) }
            measureFrom = null
            measuredM = null
            measureStopped = false
            stopwatchStartedAtMs = null
            stopwatchStoppedMs = null
            period?.routeId?.let { routeId -> sessionStore?.restore(routeId)?.let(::restoreSession) }
        }
        val endAt = period?.endAtMs ?: return
        while (nowMs() < endAt) {
            delay((endAt - nowMs()).coerceIn(1L, 60_000L))
        }
        workPeriod = null
        sessionStore?.clear(period.routeId)
        measureFrom = null
        measuredM = null
        measureStopped = false
        stopwatchStartedAtMs = null
        stopwatchStoppedMs = null
        if (standaloneLength?.workRouteId == period.routeId) saveStandaloneLength(null)
    }

    private fun restoreSession(snapshot: ProfileSessionSnapshot) {
        snapshot.measure?.let { measure ->
            measureFrom = MeasureStart(measure.sectionId, measure.axisKm, measure.fix)
            measuredM = measure.meters
            measureApprox = measure.approximate
            measureStopped = measure.stopped
        }
        stopwatchStartedAtMs = snapshot.stopwatchStartMs
        stopwatchStoppedMs = snapshot.stopwatchStoppedMs
    }

    private fun persistMeasure() {
        val routeId = activeWorkRouteId ?: return
        val from = measureFrom
        sessionStore?.saveMeasure(routeId, from?.let { PersistedMeasure(it.sectionId, it.axisKm, it.fix, measuredM ?: 0.0, measureApprox, measureStopped) })
    }

    private fun persistStopwatch() {
        val routeId = activeWorkRouteId ?: return
        sessionStore?.saveStopwatch(routeId, stopwatchStartedAtMs, stopwatchStoppedMs)
    }

    internal fun shutdownVoice() { voice?.shutdown() }

    private var manualSpeedCategory by mutableStateOf<Pair<String, com.z_company.domain.track.PermanentSpeedCategory>?>(null)
    private data class TrainCertificate(val key: Pair<String, String>, val data: BrakeCertificateData?, val speedKmh: Int?)
    private var speedCertificate by mutableStateOf<TrainCertificate?>(null)
    private val currentSpeedCertificate: TrainCertificate? get() = speedCertificate?.takeIf { it.key == train?.certificateKey }
    val awaitingSpeedCertificate: Boolean get() = certificates != null && train?.certificateKey != null && currentSpeedCertificate == null
    val certifiedSpeedKmh: Int? get() = currentSpeedCertificate?.speedKmh
    // Без поезда категория хранится под отдельным ключом (просмотр профиля); дефолт - грузовой.
    private val categoryKey: String get() = train?.let { "${it.routeId}|${it.id}" }.orEmpty()

    val permanentSpeedCategory: com.z_company.domain.track.PermanentSpeedCategory
        get() = manualSpeedCategory?.takeIf { it.first == categoryKey }?.second
            ?: com.z_company.domain.track.defaultPermanentSpeedCategory(train?.number, currentSpeedCertificate?.data)

    fun choosePermanentSpeedCategory(category: com.z_company.domain.track.PermanentSpeedCategory) {
        manualSpeedCategory = categoryKey to category
    }
    init {
        if (certificates != null) scope.launch {
            snapshotFlow { train?.certificateKey }.collectLatest { key ->
                if (key == null) return@collectLatest
                val (routeId, trainId) = key
                certificates.observeForTrain(routeId, trainId)
                    .retryWhen { _, _ ->
                        if (train?.certificateKey == key) speedCertificate = null
                        delay(2_000)
                        true
                    }
                    .collect { data ->
                        val speed = data?.let(BrakeCertificateEngine::blankSpeedKmh)
                        if (train?.certificateKey == key) speedCertificate = TrainCertificate(key, data, speed)
                    }
            }
        }
    }

    val permanentSpeedSeries by androidx.compose.runtime.derivedStateOf {
        if (awaitingSpeedCertificate) return@derivedStateOf emptyList()
        val section = live?.section ?: return@derivedStateOf emptyList()
        val track = inventoryView?.selected ?: return@derivedStateOf emptyList()
        com.z_company.domain.track.permanentSpeedsAlongTrack(section.permanentSpeeds, section.trackRanges, track)
            .withTrainSpeedLimit(certifiedSpeedKmh)
    }

    private val permanentSpeedDirection: Int
        get() {
            val base = trackBase() ?: return 0
            val reverse = knownDirection(base) ?: return 0
            return if (reverse) -1 else 1
        }

    /**
     * Доступные варианты для участка: все категории всегда (пользователь видит, что ему доступно); значение - постоянная
     * скорость под поездом для выбранного пути, null - данных нет. Считается по всему занятому поездом отрезку: снижение
     * вступает в силу под головой, повышение - когда хвост вышел из старой зоны.
     */
    val permanentSpeedChoices: Map<com.z_company.domain.track.PermanentSpeedCategory, Int?>
        get() {
            val profile = live ?: return emptyMap()
            if (profile.section.permanentSpeeds.isEmpty()) return emptyMap()
            val track = inventoryView?.selected
            val headKm = position?.takeIf { it.locked && !it.offRoute }?.kmAxis
            val direction = permanentSpeedDirection
            val length = trainLengthKm
            return com.z_company.domain.track.PermanentSpeedCategory.entries.associateWith { category ->
                headKm?.let { permanentSpeedUnderTrain(permanentSpeedSeries, track, category, it, direction, length) }
            }
        }

    /**
     * Ближайшая смена постоянной скорости впереди по ходу, видимая в окне [window] (для пары знаков): расстояние - до
     * смены знака на панели (снижение - граница под головой, повышение - выход хвоста из старой зоны).
     */
    fun nextSpeedChangeIn(window: ProfileWindow): Pair<PermanentSpeedChange, Double>? {
        val profile = live ?: return null
        return nextPermanentSpeedChange?.takeIf { (change, _) -> profile.toView(change.axisKm) in window.fromX..window.toX }
    }

    val permanentSpeedKmh: Int?
        get() = permanentSpeedChoices[permanentSpeedCategory]

    private val effectivePermanentSpeedChanges by androidx.compose.runtime.derivedStateOf {
        val profile = live ?: return@derivedStateOf emptyList()
        permanentSpeedChangesForTrain(
            permanentSpeedSeries, inventoryView?.selected, permanentSpeedCategory,
            profile.section.lengthKm, permanentSpeedDirection, trainLengthKm,
        )
    }

    val nextPermanentSpeedChange: Pair<PermanentSpeedChange, Double>?
        get() {
            val profile = live ?: return null
            val position = position?.takeIf { it.locked && !it.offRoute } ?: return null
            if (permanentSpeedKmh == null) return null
            val direction = permanentSpeedDirection
            return effectivePermanentSpeedChanges.asSequence().mapNotNull { change ->
                permanentSpeedChangeAheadKm(change, position.kmAxis, direction)?.let { change to it }
            }.firstOrNull { it.second > 1e-9 && profile.toView(it.first.axisKm) <= profile.viewTo }
        }

    private val lengthStorageMutex = Mutex()
    private var manualLengths by mutableStateOf<Map<String, Int>>(emptyMap())
    private var manualLengthEdits = lengthStore?.let { HashSet<String>() }

    init {
        if (lengthStore != null) scope.launch {
            val (stored, storedStandalone) = withContext(Dispatchers.IO) { lengthStore.all() to lengthStore.standaloneLength() }
            manualLengths = stored.filterKeys { it !in manualLengthEdits.orEmpty() } + manualLengths
            manualLengthEdits = null
            if (!standaloneLengthEdited) standaloneLength = storedStandalone
        }
    }

    /** Правки длины серии из диалога профиля (серия -> метры): перекрывают данные поезда до пересборки списка. */
    private val savedLocoLengths = mutableMapOf<String, Int>()
    private var locoTick by mutableStateOf(0)

    /** Сумма длин всех членов выбранной сплотки, если известна каждая длина. */
    fun locoLengthM(t: ProfileTrain): Int? = com.z_company.domain.loco.LocoConsist.combinedLengthM(
        t.loco?.members.orEmpty().map(::profileLocoMemberLength),
    )

    private fun profileLocoMemberLength(member: ProfileLocoMember): Int? {
        locoTick
        val override = member.name?.lowercase()?.let(savedLocoLengths::get)
        val series = if (override == null) member.series else member.series?.copy(lengthM = override)
            ?: com.z_company.domain.entities.norma_time.LocomotiveSeries(
                name = member.name.orEmpty(), type = member.locomotive.type, lengthM = override,
            )
        return com.z_company.domain.loco.LocoSeriesLength.lengthM(member.locomotive, series)
    }

    /** Для исправления длины выбирается первая серия без данных, не обязательно ведущая. */
    fun locoSeriesName(t: ProfileTrain): String? {
        val members = t.loco?.members.orEmpty()
        return members.firstNotNullOfOrNull { member -> member.name.takeIf { profileLocoMemberLength(member) == null } }
            ?: members.singleOrNull()?.name
    }

    fun locoInRoute(t: ProfileTrain): Boolean = locoCount(t) > 0
    fun locoCount(t: ProfileTrain): Int = t.loco?.members.orEmpty().size

    /** Длина из данных поезда или ручного ввода. Без поезда значение относится к текущей явке. */
    fun trainLengthM(t: ProfileTrain?): Int? {
        if (t == null) return standaloneLength?.takeIf { it.workRouteId == activeWorkRouteId }?.meters
        val data = t.lengthM?.takeIf { it > 0 } ?: return manualLengths[t.id]
        val loco = locoLengthM(t)
        if (loco == null && locoCount(t) > 1) return null
        return data + (loco ?: 0)
    }

    /** Ручная длина сохраняется по id поезда или отдельно для профиля без поезда. */
    fun setManualLength(trainId: String?, meters: Int?) {
        if (trainId == null) {
            saveStandaloneLength(meters?.let { StandaloneTrainLength(it, activeWorkRouteId) })
            return
        }
        val store = lengthStore ?: return
        manualLengthEdits?.add(trainId)
        manualLengths = if (meters == null) manualLengths - trainId else manualLengths + (trainId to meters)
        scope.launch {
            lengthStorageMutex.withLock { withContext(Dispatchers.IO) { store.set(trainId, meters) } }
        }
    }

    private fun saveStandaloneLength(length: StandaloneTrainLength?) {
        standaloneLengthEdited = true
        standaloneLength = length
        val store = lengthStore ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { store.setStandalone(length) }
        }
    }

    /**
     * Сохранить длину локомотива серии в справочник (в фоне, с слиянием как при правке справочника);
     * локально длина применяется сразу ([savedLocoLengths]), до пересборки списка поездов.
     */
    fun saveLocoSeriesLength(seriesName: String, meters: Int) {
        val name = seriesName.trim()
        if (name.isEmpty()) return
        savedLocoLengths[name.lowercase()] = meters
        locoTick++
        val repo = locoSeries ?: return
        scope.launch {
            runCatching {
                val now = nowMs()
                // Чтение и запись справочника - вне главного потока.
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val all = repo.getAll()
                    val existing = all.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
                    val base = existing ?: with(com.z_company.domain.brake.LocoSeriesDefaults) {
                        com.z_company.domain.entities.norma_time.LocomotiveSeries(
                            name = name,
                            type = com.z_company.domain.brake.LocoSeriesDefaults.guessType(name),
                            updatedAt = now,
                        ).withDefaults()
                    }
                    val updated = base.copy(lengthM = meters, updatedAt = now)
                    val next = if (existing == null) all + updated else all.map { if (it.seriesId == existing.seriesId) updated else it }
                    repo.replaceAll(next).collect { }
                }
            }
        }
    }
    fun updateTrain(selected: ProfileTrain?) {
        val refresh = synchronized(brakeTests) {
            val before = train
            val changedTrain = before?.id != selected?.id || before?.routeId != selected?.routeId
            if (changedTrain) {
                brakeTests.reset(nowMs())
                brakeProgressKey = null
                brakeApproachKeys.forEach { voiceStates.remove(it) }
                brakeApproachKeys = emptySet()
            }
            selectedTrain = selected
            changedTrain || before?.number != selected?.number
        }
        if (refresh) refreshTrackChoice()
    }

    private fun refreshTrackChoice() {
        if (inventoryView?.selected != null) voice?.stop(replayCutKeyed = true)
        activeTrackChoice = null
        trackChoiceView = null
        inventoryManual = null
        inventoryView = null
        inventoryUnavailable = false
        unresolvedTrackInside = false
        trackPositionSection = null
        val fix = lastFix
        val base = trackBase()
        if (fix == null || base == null) rebuild()
        else {
            if (manualId != null) ensureLive()
            scope.launch { if (updateTrackChoice(base, fix)) rebuild() }
        }
    }

    /** Участок, выбранный пользователем; null - подбирается автоматически по положению и плечу. */
    var manualId by mutableStateOf<String?>(null)
        private set
    private var autoId by mutableStateOf<String?>(null)

    /**
     * Участок плеча поезда: единственный участок, на котором построен профиль плеча и на который кладутся предупреждения ДУ-61
     * ([LegSectionResolver]). Одно и то же плечо может лежать в нескольких участках с общей осью (Веймарн — Лужская есть
     * в Лужская — Луга и в Лужская — Будогощь): без единого участка профиль показывал один, а ДУ-61 ложились на другой.
     * null - плеча нет или участок ещё не определён.
     */
    var legSectionId by mutableStateOf<String?>(null)
        private set
    private var legSectionKey: String? = null
    private var legSectionFailed = false
    private var legSectionRetryAtMs = 0L
    /** Список участков, по которому участок плеча определён (пересчитывается, когда список обновляется). */
    private var legSectionSummaries: List<SectionSummary>? = null
    /** Номер попытки определения участка плеча: результат попытки, которую успели сменить более новой, не применяется. */
    private var legSectionAttempt = 0
    /** Идущее определение участка плеча: авто-подбор участка ненадолго ждёт его, чтобы не показать под плечом первый попавшийся. */
    private var legSectionJob: Job? = null

    /**
     * Участок, выбранный на перегоне, где таких несколько (без плеча поезда, SCREEN_SPECS §6.9 «Выбор участка на карте»):
     * открывается снова, пока поезд в его пределах. Ставит экран - на карте без поезда выбранный вместе с плечом, на остальных
     * картах - запомненный на устройстве. Выбранный участок показывается целиком, под своим именем.
     */
    var preferredSectionId: String? = null

    /**
     * Карта без поезда: показанное плечо открыто вместе с выбранным участком, и участок держится, пока поезд на нём
     * ([preferredSectionId] важнее правила о самом свежем участке плеча). На картах поезда плечо определяет участок по общему правилу.
     */
    var chosenSectionHoldsLeg: Boolean = false

    /** На перегоне несколько участков, плеча нет, и ни один не выбран заранее: предложить выбрать; null - выбирать не о чём. */
    var sectionChoice by mutableStateOf<List<SectionChoice>?>(null)
        private set
    /** Последний фикс ([lastFix]) поступил только что; false - точка восстановлена из прошлой сессии (SCREEN_SPECS §6.9, «Выбор участка на карте»). */
    private var lastFixLive = false

    /** Просмотр трека: участок «по факту» подбирается сам, как раньше, - выбрать на этом экране нечем. */
    var askSectionChoice: Boolean = true
    /**
     * «По факту» выбрано владельцем (17.12.2026, кнопка в шторке выбора): вопросы о участке подавлены - блок «Выберите
     * участок» и автопоказ шторки не появляются, ближайший участок показывается «по факту» молча, пока не выберут.
     */
    var factPreferred: Boolean = false

    /** Виртуальный участок из графа стыков (плечо через несколько участков); показывается как обычный. */
    private var virtualSection: SectionProfile? = null
    private data class VirtualLeg(val profile: SectionProfile, val ownerVersions: Map<String, Long>)

    private var virtualLeg by mutableStateOf<VirtualLeg?>(null)
    private var virtualLegKey: String? = null
    private var legPreviewJob: Job? = null
    private var legPreviewAttempt: List<String> = emptyList()
    private var legPreviewRetryAtMs = 0L
    private var partialLegPreview by mutableStateOf<Pair<List<String>, List<AdvisorCoveredSpan>>?>(null)
    val partialLegCoverage: List<AdvisorCoveredSpan>
        get() = partialLegPreview?.takeIf { it.first == legStopNames() && !needLogin && manualId == null && live == null }
            ?.second.orEmpty()

    /** Граф стыков для «профиля по факту» (до ближайшей развилки); подгружается в фоне. */
    private var graphCache: com.z_company.domain.track.SectionGraph? = null
    private var graphLoading = false
    private var graphRetryAtMs = 0L

    private fun ensureGraph() {
        if (graphCache != null || graphLoading || nowMs() < graphRetryAtMs) return
        graphLoading = true
        scope.launch {
            try {
                graphCache = runCatching { withContext(Dispatchers.Default) { repo.graph() } }.getOrNull()
                if (graphCache != null) refreshAxisRange()
            } finally {
                graphRetryAtMs = nowMs() + NEAR_RETRY_MS
                graphLoading = false
            }
        }
    }

    /** Направление, выбранное пользователем; null - по плечу, а без плеча - по движению. */
    private var manualReversed by mutableStateOf<Boolean?>(null)
    private var motionReversed by mutableStateOf<Boolean?>(null)

    /** Поезд после ручного разворота: хвост по другую сторону от головы на виде (и на карте). */
    var trainFlipped by mutableStateOf(false)
        private set

    var live by mutableStateOf<LiveProfile?>(null)
        private set
    var position by mutableStateOf<LivePosition?>(null)
        private set

    data class TrackChoiceView(val divergenceId: String, val distanceKm: Double, val choices: List<TrackChoice>, val selectedId: String?, val available: Boolean)
    var trackChoiceView by mutableStateOf<TrackChoiceView?>(null)
        private set
    private var activeTrackChoice: ActiveTrackChoice? = null
    private var composedTrackKey: String? = null
    private var composedTrack: SectionProfile? = null
    val usesAlternativeTrack: Boolean get() = activeTrackChoice != null && composedTrack != null
    /** Visual reference scoping accepts a user's choice, not a parity-based preference. */
    val manualReferenceTrack: String?
        get() = inventoryManual?.takeIf { it.first == trackBase()?.id }?.second
    private var unresolvedTrackInside by mutableStateOf(false)
    data class InventoryView(val labels: List<String>, val selected: String?, val baseTrack: String?, val sharedProfile: Boolean, val range: SectionTrackInventoryRange)
    var inventoryView by mutableStateOf<InventoryView?>(null)
        private set
    private var inventoryManual: Pair<String, String>? = null
    private var inventoryUnavailable by mutableStateOf(false)
    private var trackPositionSection: SectionProfile? = null

    private fun isTrackPreview(base: SectionProfile): Boolean =
        lastFix == null || (manualId == base.id && trackPositionSection !== base &&
            (base.trackRanges.isNotEmpty() || base.trackDivergences.isNotEmpty()))

    private fun trackBase(): SectionProfile? {
        val id = currentId() ?: return null
        return sections.firstOrNull { it.id == id } ?: virtualSection?.takeIf { it.id == id }
    }

    private data class TrackChoiceInput(
        val base: SectionProfile, val fix: GeoFix, val reversed: Boolean, val directionKnown: Boolean,
        val parity: TrainParity?, val trainId: String?, val trainNumber: String?, val previous: ActiveTrackChoice?,
    )

    private data class TrackChoiceGeometry(
        val decision: TrackChoiceDecision, val positionKm: Double?, val alternativeInside: SectionTrackDivergence?,
    )

    private fun trackChoiceInput(base: SectionProfile, fix: GeoFix): TrackChoiceInput {
        val t = train
        val direction = knownDirection(base)
        return TrackChoiceInput(base, fix, direction ?: false, direction != null,
            restrictionTrainParity(t?.number), t?.id, t?.number, activeTrackChoice)
    }

    private fun TrackChoiceInput.calculateGeometry(): TrackChoiceGeometry {
        val result = TrackChoiceCoordinator.update(base, fix.latitude, fix.longitude, fix.accuracyMeters?.toDouble(),
            reversed, directionKnown, parity, trainId, trainNumber, previous)
        val projection = if (base.trackRanges.isEmpty() && base.trackDivergences.isEmpty()) null
            else base.axis.locator.project(fix.latitude, fix.longitude)
        val positionKm = projection?.takeIf { it.offsetM <= 100.0 }?.kmM?.div(1000)
        val alternativeInside = base.trackDivergences.firstOrNull { divergence ->
            base.trackChoiceRules(divergence, reversed).available(parity).any { choice ->
                val route = divergence.tracks[choice.id] ?: return@any false
                val hit = route.profile.axis.locator.project(fix.latitude, fix.longitude)
                hit != null && hit.offsetM <= 30.0 && hit.kmM > 100 && hit.kmM < route.profile.lengthKm * 1000 - 100
            }
        }
        return TrackChoiceGeometry(result, positionKm, alternativeInside)
    }

    private suspend fun updateTrackChoice(base: SectionProfile, fix: GeoFix): Boolean {
        val input = trackChoiceInput(base, fix)
        val inventory = inventoryManual
        val geometry = withContext(Dispatchers.Default) { input.calculateGeometry() }
        if (trackBase() !== base || lastFix !== fix || input != trackChoiceInput(base, fix) || inventory != inventoryManual) return false
        applyTrackChoice(input, geometry)
        return true
    }

    private fun applyTrackChoice(input: TrackChoiceInput, geometry: TrackChoiceGeometry) {
        val (base, _, reversed, directionKnown, parity) = input
        val (result, positionKm, alternativeInside) = geometry
        val hadPosition = trackPositionSection === base
        trackPositionSection = base.takeIf { positionKm != null || alternativeInside != null }
        if (isTrackPreview(base)) {
            if (hadPosition) activeTrackChoice = null
            return
        }
        activeTrackChoice = result.active
        unresolvedTrackInside = result.unresolvedInside
        val range = base.trackRanges.firstOrNull { r ->
            if (positionKm != null) positionKm >= r.fromKm && (positionKm < r.toKm || positionKm == base.lengthKm && positionKm == r.toKm)
            else alternativeInside != null && r.fromKm <= alternativeInside.fromKm && r.toKm >= alternativeInside.toKm
        } ?: base.trackRanges.firstOrNull() // Позиция не определена - показываем первый отрезок (базовый путь), экран не пустой
        inventoryUnavailable = base.trackRanges.isNotEmpty() && positionKm == null && alternativeInside == null
        // На размеченном пути выбор геометрии не зависит от того, сохранил ли
        // координатор предыдущую ветку или разрешает ли качество GPS автовыбор.
        val currentDivergence = if (range == null) null else base.trackDivergences.singleOrNull { d ->
            positionKm?.let { it >= d.fromKm && it < d.toKm } ?: (alternativeInside?.id == d.id)
        }
        val divergence = currentDivergence ?: result.divergence
        val choices = if (divergence != null && currentDivergence != null)
            base.trackChoiceRules(divergence, reversed).available(parity)
        else result.choices
        val previousTrack = inventoryView?.selected
        inventoryView = range?.let { r ->
            val manual = inventoryManual?.takeIf { it.first == base.id }?.second?.takeIf { it in r.labels }
            val selectionInZone = divergence != null && base.inventoryFor(divergence) == r
            val configured = if (directionKnown) divergence?.directionPreferredRoute(reversed) else null
            val activeLabel = result.choices.firstOrNull { it.id == result.active?.trackId }?.label ?: configured?.label
            val directionParity = if (directionKnown && currentDivergence == null && positionKm != null)
                restrictionDirectionParity(base, positionKm, reversed) else null
            val selection = resolveTrackInventory(r, reversed, if (directionKnown) directionParity ?: parity else null,
                manual ?: activeLabel?.takeIf { selectionInZone && it in r.labels }, directionKnown = directionKnown)
            val dedicatedId = divergence?.tracks?.entries?.singleOrNull {
                it.value.label.isNotBlank() && it.value.label == selection.selected
            }?.key
            val matchedId = configured?.id?.takeIf { manual == null && result.active == null && currentDivergence != null }
                ?: dedicatedId ?: choices.firstOrNull {
                it.label == selection.selected &&
                    (selectionInZone || divergence?.tracks?.containsKey(it.id) == true)
            }?.id
            val insideBranch = currentDivergence?.id == divergence?.id &&
                matchedId != null && divergence?.tracks?.containsKey(matchedId) == true
            activeTrackChoice = if (matchedId != null && divergence != null &&
                (currentDivergence?.id == divergence.id || selectionInZone)
            ) {
                ActiveTrackChoice(base.id, divergence.id, matchedId, reversed, train?.id, train?.number)
            } else null
            val hasDedicatedProfile = divergence?.tracks?.values?.any {
                it.label.isNotBlank() && it.label == selection.selected
            } == true
            inventoryUnavailable = !selection.profileAvailable(insideBranch) ||
                (currentDivergence != null && hasDedicatedProfile && !insideBranch)
            if (!inventoryUnavailable) unresolvedTrackInside = false
            val onRange = positionKm?.let { it in r.fromKm..r.toKm } == true || insideBranch
            train?.id?.let { trainId ->
                val confirmed = selection.selected?.takeIf { onRange && (manual == it || r.labels.size == 1) }
                    ?.let { RestrictionTrackSelection(it, r.fromKm, r.toKm) }
                RestrictionTrackConfirmation.update(trainId, base.id, confirmed, nowMs())
            }
            InventoryView(selection.labels, selection.selected, r.baseTrack, r.sharedProfile, r)
        }
        if (previousTrack != null && previousTrack != inventoryView?.selected) voice?.stop(replayCutKeyed = true)
        if (range == null) train?.id?.let { RestrictionTrackConfirmation.update(it, base.id, null, nowMs()) }
        if (divergence == null) {
            trackChoiceView = null
            return
        }
        trackChoiceView = TrackChoiceView(divergence.id, if (currentDivergence != null) 0.0 else result.distanceKm,
            choices, activeTrackChoice?.trackId, directionKnown)

    }

    suspend fun chooseInventoryTrack(label: String) {
        val base = trackBase() ?: return
        if (inventoryView?.labels?.contains(label) != true) return
        inventoryManual = base.id to label
        val fix = lastFix
        if (isTrackPreview(base) || fix == null || updateTrackChoice(base, fix)) rebuild()
    }

    fun chooseAlternativeTrack(id: String) {
        val base = trackBase() ?: return
        val view = trackChoiceView ?: return
        if (view.choices.none { it.id == id }) return
        view.choices.firstOrNull { it.id == id }?.label?.let { label ->
            if (inventoryView?.labels?.contains(label) == true) inventoryManual = base.id to label
        }
        activeTrackChoice = ActiveTrackChoice(base.id, view.divergenceId, id, reversedNow(base), train?.id, train?.number)
        unresolvedTrackInside = false
        trackChoiceView = view.copy(selectedId = id, available = true)
        rebuild()
    }

    /** Названия станций плеча поезда по порядку (отправление ... прибытие); меньше двух - плеча нет. */
    var stopNames: List<String> = emptyList()

    /** Станции плеча с координатами (карта поезда); по ним подбирается участок плеча без GPS-положения. */
    var stopPoints: List<com.z_company.domain.util.TrainMapStop> = emptyList()

    /** Крайние станции плеча по названиям: не зависят от того, есть ли у станции координаты ([stopNames] строится по станциям с координатами). */
    var legEnds: Pair<String, String>? = null

    /** Станции плеча для сверки с участками: [stopNames] (с координатами), иначе просто концы [legEnds] — плечо без геоданных тоже работает. */
    fun legStopNames(): List<String> =
        if (stopNames.size >= 2) stopNames else legEnds?.toList() ?: emptyList()

    /** ДУ-61 привязывается к явно выбранному плечу, а не к техническим GPS-остановкам карты. */
    private fun restrictionLegNames(): List<String> =
        legEnds?.toList()?.takeIf { it.size == 2 && it.all(String::isNotBlank) }
            ?: stopNames

    /** Координаты станции [name] среди станций плеча; null - у станции плеча нет координат. */
    private fun legEndPoint(name: String?): Pair<Double, Double>? =
        name?.let { n -> stopPoints.firstOrNull { SectionPicker.sameStation(it.name, n) }?.let { it.latitude to it.longitude } }

    /**
     * Крайние станции плеча узнаются на оси участка по названию, а если станции нет в списке станций участка - по её координатам
     * из станций плеча ([LegMatch.endKm]): «Волосово» нет в списке станций участка «Лужская — Луга», хотя ось через него проходит.
     */
    private fun legReversed(s: SectionProfile, names: List<String>): Boolean? =
        if (names.size < 2) null
        else LegMatch.reversed(s, names, legEndPoint(names.first()), legEndPoint(names.last()))

    /** Профиль плеча внутри участка: диапазон оси от первой до последней станции плеча; null - плеча нет, оно не на оси или занимает весь участок. */
    private fun legAxisRange(s: SectionProfile): ClosedFloatingPointRange<Double>? {
        val names = legStopNames()
        if (names.size < 2) return null
        return LegMatch.axisRange(s, names, legEndPoint(names.first()), legEndPoint(names.last()))
    }

    /** Обе крайние станции плеча ([names]) лежат на оси участка - по названию или по координатам. */
    private fun legLiesOnSection(s: SectionProfile, names: List<String>): Boolean =
        names.size >= 2 &&
            LegMatch.fits(s, names.first(), names.last(), legEndPoint(names.first()), legEndPoint(names.last()))

    /** Плечо поезда для выбора участка и переноса ДУ-61: крайние станции по названиям, станции с координатами и линия маршрута; null - плеча нет. */
    private fun trainLeg(): TrainLeg? {
        val names = restrictionLegNames()
        if (names.size < 2 || names.first().isBlank() || names.last().isBlank()) return null
        return TrainLeg(names.first(), names.last(), stopPoints, routeLinePoints)
    }

    /** Станции плеча с карты: смена набора станций сбрасывает линию маршрута - она принадлежала прежнему плечу. */
    fun updateLegStops(value: List<com.z_company.domain.util.TrainMapStop>) {
        if (stopPoints == value) return
        stopPoints = value
        routeLinePoints = emptyList()
    }

    /** Линия маршрута плеча по рельсам (построена картой): ещё одна степень проверки участка плеча - по оси, не только по станциям. */
    private var routeLinePoints: List<Pair<Double, Double>> = emptyList()

    /**
     * Линия маршрута плеча построена: ресолвер сравнивает её с осями участков - если до линии он не нашёл участка,
     * пробуем снова сразу (не ждём повтора по таймеру).
     */
    fun routeLineBuilt(line: List<Pair<Double, Double>>) {
        if (routeLinePoints == line) return
        routeLinePoints = line
        if (line.size >= 2 && legSectionFailed) {
            legSectionRetryAtMs = 0
            ensureLegSection()
        }
    }
    private var lastFix: GeoFix? = null
    var hasFix by mutableStateOf(false)
        private set

    /** Точка положения не на железнодорожных путях (по серверу: дальше ~60 м от рельсов); null - неизвестно (нет сети, лимит). */
    var offRails by mutableStateOf<Boolean?>(null)
        private set
    private var railCheckedAtMs = 0L
    private var railCheckedFix: GeoFix? = null
    private var motionLastKm: Double? = null
    private var motionSum = 0.0

    // --- Предупреждения (ДУ-61) ---
    //
    // ДЕЙСТВУЮЩИЕ ограничения - один источник: журнал поезда ([journal]). Его же читают «Ограничения поезда», профиль, карта, озвучка и
    // фоновая запись «АВТО»; добавлять, править и убирать можно откуда угодно, везде видно одно и то же. ПРОШЛЫЕ ограничения участка -
    // отдельная история ([TrackWarningStore], по участку): из неё ограничение снова делают действующим, а снятие с поезда её не стирает.

    /** Записи журнала выбранного поезда (не удалённые): обновляются опросом [refreshJournal] и сразу после правок отсюда. */
    private var journalEntries by mutableStateOf<List<RestrictionPass>>(emptyList())

    /** История участка (все ключи плечо/направление): прошлые и действующие; для показа вычитаются действующие ([pastWarnings]).
     *  Записи соседних участков плеча (другой участок с той же линией) лежат здесь как хранятся - на своём участке. */
    private var history by mutableStateOf<List<TrackWarning>>(emptyList())
    /** Та же история на показываемом участке: записи соседних участков плеча перенесены в то же место пути ([onShownSection]). */
    private var shownHistory by mutableStateOf<List<TrackWarning>>(emptyList())
    /** Соседние участки плеча, где лежит история этого плеча и которых не было в кэше, когда история читалась. */
    private var historyMissing: Set<String> = emptySet()
    /** Кэш переносов на показываемый участок (тяжёлая геометрия - не на каждом фиксе): ключ -> результат. Читается из фонового потока фиксов. */
    private val transfers = java.util.concurrent.ConcurrentHashMap<String, Transfer>()
    private var historyStamp = 0
    private var mapActiveByKey by mutableStateOf(emptyMap<String, Set<String>>())
    private var historySectionId: String? = null
    private var offeredSections by mutableStateOf<Set<String>>(emptySet())

    /** Участки, от предложения на которых отказались для конкретного поезда («поезд|участок»): переживает перезапуск и повторную прокладку маршрута. */
    private var declinedOffers by mutableStateOf(emptySet<String>())

    init {
        if (declineStore != null) scope.launch {
            declinedOffers = withContext(Dispatchers.IO) { declineStore.all() } + declinedOffers
        }
    }

    private val warningStorageMutex = Mutex()

    private suspend fun <T> warningStorage(block: () -> T): T =
        warningStorageMutex.withLock { withContext(Dispatchers.IO) { block() } }
    private fun declineKey(): String? {
        val t = train?.id ?: return null
        val s = section ?: return null
        return "$t|${s.id}"
    }
    private val passes = com.z_company.domain.track.WarningPassTracker()
    private var passDir = 0
    private var passTrainId: String? = null

    private val voiceStates = HashMap<String, Pair<VoiceCategorySettings, VoiceRepeatState>>()

    private fun voiceState(key: String, settings: VoiceCategorySettings): VoiceRepeatState {
        val existing = voiceStates[key]
        if (existing?.first == settings) return existing.second
        val state = VoiceRepeatState(settings)
        voiceStates[key] = settings to state
        return state
    }

    private fun voiceCategory(category: VoiceCategory): VoiceCategorySettings? =
        voiceSettings?.category(category)?.takeIf { it.enabled }

    /** Оповещения о пробах тормозов: цепочка после отправления, для которого проба нужна ([com.z_company.domain.track.BrakeTestAnnouncements]). */
    private val brakeTests = BrakeTestAnnouncements()
    private var brakeProgressKey: String? = null
    private var brakeDirection = 0
    private var brakeSectionId: String? = null
    private var brakeApproachKeys = emptySet<String>()

    // Ось головы и направление для обнаружения фактического пересечения линии станции.
    private var previousSpeedHeadKm: Double? = null
    private var speedPassageKey = ""
    private var constSpokenKey = ""
    /** Постоянная скорость перегона после станции: ждёт выхода всем составом, если станцию прошла только голова на ограничении. */
    private val stationSpeed = com.z_company.domain.track.StationSpeedAnnouncement()
    private val permanentSpeedAnnouncement = PermanentSpeedAnnouncement()
    /** Время первого фикса непрерывного движения (для повтора оборванных фраз); null - поезд не в движении. */
    private var movingSinceMs: Long? = null
    private val dwellAnnouncements = com.z_company.domain.track.DwellAnnouncements()
    private val wholeSectionSpeedAnnouncements = com.z_company.domain.track.WholeSectionSpeedAnnouncementGate()

    /** Ключ записи истории: участок + направление + плечо (первая и последняя станции плеча); читается история всех ключей участка. */
    private val warningsKey: String?
        get() = section?.let(::warningsKeyFor)

    private fun warningsKeyFor(s: SectionProfile): String {
        fun norm(n: String) = n.lowercase().filter { it.isLetterOrDigit() }
        val names = restrictionLegNames()
        val leg = if (names.size >= 2) "${norm(names.first())}>${norm(names.last())}" else ""
        val dir = legReversed(s, names) ?: reversed
        return "${s.id}|${if (dir) "-" else "+"}|$leg"
    }

    private fun warningOf(e: RestrictionPass) = e.toWarning()

    private fun warningSections(): List<SectionProfile> = listOfNotNull(section, trackBase()).distinctBy { it.id }

    fun warningSection(id: String): SectionProfile? = warningSections().firstOrNull { it.id == id }
        ?: sections.firstOrNull { it.id == id }

    private fun currentWarningAlternative(): com.z_company.domain.track.AlternativeRoute? {
        if (!usesAlternativeTrack) return null
        val choice = activeTrackChoice ?: return null
        return trackBase()?.trackDivergences?.firstOrNull { it.id == choice.divergenceId }?.tracks?.get(choice.trackId)
    }

    fun warningTrackPlacement(visible: SectionProfile, fromKm: Double, toKm: Double): Pair<SectionProfile, Pair<Double, Double>> {
        val base = trackBase()?.takeIf { section?.id == visible.id } ?: visible
        val alt = currentWarningAlternative().takeIf { base.id != visible.id }
        val from = if (alt == null) fromKm else RestrictionTracks.fromComposedKm(alt, fromKm)
        val to = if (alt == null) toKm else RestrictionTracks.fromComposedKm(alt, toKm)
        return base to (from to to)
    }

    fun warningTrackOptions(s: SectionProfile, fromKm: Double, toKm: Double): RestrictionTrackOptions? {
        val direction = warningDirection(s)
        val parity = direction?.let { restrictionDirectionParity(s, (fromKm + toKm) / 2, it) }
            ?: restrictionTrainParity(train?.number)
        return RestrictionTracks.options(s.trackRanges, fromKm, toKm, direction ?: reversed,
            parity, directionKnown = direction != null)
    }

    private fun warningDirection(s: SectionProfile): Boolean? = if (warningSections().any { it.id == s.id }) {
        manualReversed ?: legReversed(s, legStopNames()) ?: motionReversed
    } else legReversed(s, legStopNames())

    private fun visibleTrackWarning(s: SectionProfile, w: TrackWarning): RestrictionTrackZone? {
        val zone = RestrictionTracks.resolve(s, w, stopPoints) ?: return null
        val label = w.trackLabel
        if (!du61AppliesToMapPath(label, inventoryView?.selected)) return null
        if (label == null) return zone
        if (trackBase()?.id != s.id || inventoryUnavailable) return null
        val direction = warningDirection(s)
        val manual = inventoryManual?.takeIf { it.first == s.id }?.second
        val view = inventoryView
        val ranges = RestrictionTracks.rangesAt(s.trackRanges, zone.baseFromKm, zone.baseToKm, direction ?: false)
        if (ranges.isEmpty() || ranges.any { range ->
                val selected = when {
                    view?.range == range -> view.selected
                    manual != null && manual in range.labels -> manual
                    direction != null -> {
                        val km = maxOf(range.fromKm, zone.baseFromKm)
                        val parity = restrictionDirectionParity(s, km, direction) ?: restrictionTrainParity(train?.number)
                        resolveTrackInventory(range, direction, parity, directionKnown = true).selected
                    }
                    range.labels.size == 1 -> range.labels.single()
                    else -> null
                }
                selected != label
            }) return null
        return zone
    }

    /** Все действующие ограничения поезда (на любых участках плеча и без участка): тот же список, что в «Ограничениях поезда». */
    val trainRestrictions: List<RestrictionPass> get() = journalEntries

    val displayedRestrictions: List<RestrictionPass>
        get() = if (train != null) trainRestrictions else activeList.map { RestrictionPass.planned("", "", it, 0L) }

    /** Для ссылок берём записи на исходной оси, а не перенесённые для показа на текущем профиле. */
    val shareableWarnings: List<TrackWarning>
        get() {
            val ids = (pastWarnings.map { it.id } + displayedRestrictions.map { it.warningId }).toSet()
            return (journalEntries.map(::warningOf) + history).filter { it.id in ids }.distinctBy { it.sectionId to it.id }
        }

    suspend fun refreshImportedWarnings() { reloadWarningHistory() }

    /** Правка ограничения, лежащего не на выбранном участке (или без участка): так же, как в «Ограничениях поезда». */
    suspend fun saveJournalEdit(e: RestrictionPass, w: TrackWarning): String? {
        val j = journal ?: return "Не удалось сохранить предупреждение."
        val store = warningStore ?: return "Не удалось сохранить предупреждение."
        val owner = warningSection(e.sectionId)
        val stops = stopPoints
        val placed = withContext(Dispatchers.Default) { prepareRestrictionEdit(e, w, owner, stops) }
            ?: return "Проверьте километры выбранного пути или откройте участок на карте."
        if (!updateJournal(e.trainId, j) { applyRestrictionEdit(j, store, e, placed, nowMs()) }) {
            return "Не удалось сохранить предупреждение."
        }
        scope.launch { refreshJournal() }
        return null
    }

    /**
     * Действующие ограничения на выбранном участке: записи поезда с этим участком, а также записи поезда на соседних участках
     * плеча (то же плечо в другом участке) - в том же месте пути показываемого участка, чтобы они не пропадали с профиля и из озвучки.
     */
    val activeList: List<TrackWarning>
        get() {
            val shown = section
            val ids = warningSections().map { it.id }.toSet()
            if (train == null) return shownHistory.filter { isWarningActive(it.id) }
            val leg = trainLeg()
            return journalEntries.mapNotNull { e ->
                if (e.sectionId in ids) warningOf(e)
                else if (shown == null) null
                else onShownSection(warningOf(e), e.updatedAt.toString(), leg)
            }
        }

    private class Transfer(val warning: TrackWarning?)

    /**
     * Предупреждение соседнего участка плеча на показываемом участке: то же место пути ([WarningTransfer]); null - предупреждение
     * не на участке плеча, с номером пути или его место на эту ось не ложится. [stamp] - версия записи (ключ кэша).
     */
    private fun onShownSection(w: TrackWarning, stamp: String, leg: TrainLeg?): TrackWarning? {
        val shown = section ?: return null
        if (warningSections().any { it.id == w.sectionId }) return w
        if (leg == null || w.trackLabel != null) return null
        val owner = sections.firstOrNull { it.id == w.sectionId } ?: return null
        val key = "${w.id}|$stamp|${shown.id}|${shown.axisHash}|${owner.axisHash}|${leg.key}|${stopPoints.hashCode()}"
        return transfers.getOrPut(key) {
            val sibling = owner.takeIf { LegSection.fit(it, leg).ends != LegFit.EndFit.NONE }
            Transfer(sibling?.let { WarningTransfer.toSection(it, w, shown, stopPoints) })
        }.warning
    }

    /** Действующие ограничения, разложенные по оси выбранного участка (профиль, карта, озвучка). */
    val activeWarnings: List<ResolvedWarning>
        get() {
            val s = section ?: return emptyList()
            val currentAlt = currentWarningAlternative()
            return activeList.mapNotNull { w ->
                val owner = warningSection(w.sectionId) ?: return@mapNotNull null
                val zone = visibleTrackWarning(owner, w) ?: return@mapNotNull null
                when {
                    owner.id == s.id && zone.alternative == null -> zone.warning
                    currentAlt == null -> null
                    zone.alternative?.id == currentAlt.id -> zone.warning.copy(
                        fromKm = currentAlt.fromKm + zone.warning.fromKm, toKm = currentAlt.fromKm + zone.warning.toKm,
                    )
                    w.trackLabel == null || zone.alternative == null -> {
                        if (w.trackLabel != null && zone.baseFromKm < currentAlt.toKm && zone.baseToKm > currentAlt.fromKm) return@mapNotNull null
                        resolveWarning(s, w.copy(
                            sectionId = s.id,
                            startRelKm = RestrictionTracks.toComposedKm(currentAlt, w.startRelKm),
                            endRelKm = RestrictionTracks.toComposedKm(currentAlt, w.endRelKm),
                        ))?.copy(warning = w)
                    }
                    else -> null
                }
            }
        }

    /** Active DU-61 warnings whose entry point is still ahead of the train. */
    val warningsAheadCount: Int
        get() {
            val warnings = activeWarnings.distinctBy { it.warning.id }
            val p = position?.takeIf { hasFix && it.locked && !it.offRoute } ?: return warnings.size
            val direction = if (reversed) -1 else 1
            return warnings.count { com.z_company.domain.track.TrackWarnings.distanceAheadM(it, p.kmAxis, direction) != null }
        }

    private fun resolveWarning(s: SectionProfile, w: TrackWarning): ResolvedWarning? =
        TrackWarnings.resolve(s, w, stopPoints)?.takeIf { TrackWarnings.placementIssue(s, it) == null }

    /**
     * Действующие ограничения поезда на осях СВОИХ участков (карта рисует все, а не только выбранный участок: плечо состоит из нескольких
     * участков). Участок ограничения должен быть загружен - [refreshJournal] подгружает недостающие.
     */
    val mapWarnings: List<Pair<SectionProfile, ResolvedWarning>>
        get() {
            val warnings = if (train == null) activeList else journalEntries.filter { it.tracked }.map(::warningOf)
            return warnings.mapNotNull { w ->
                val s = warningSection(w.sectionId) ?: return@mapNotNull null
                val zone = visibleTrackWarning(s, w) ?: return@mapNotNull null
                zone.profile to zone.warning
            }
        }

    /** Прошлые ограничения участка: были добавлены раньше, сейчас на поезде не действуют. Включает записи этого плеча из соседних участков. */
    val pastWarnings: List<TrackWarning>
        get() {
            return shownHistory.filterNot { isWarningActive(it.id) }
        }

    fun isWarningActive(id: String): Boolean = if (train != null) {
        journalEntries.any { it.warningId == id }
    } else {
        warningSections().any { id in mapActiveByKey[warningsKeyFor(it)].orEmpty() }
    }

    /** Участок выбран и поддерживает предупреждения. */
    val canEditWarnings: Boolean get() = live != null && warningStore != null

    /**
     * Прошлые ограничения участка, которые ещё не применили и не отклонили в этом проезде (предложение при открытии участка).
     * Предлагаем только когда плечо указано в разделе «Поезд» (есть минимум две станции): при автоопределении участка
     * по положению направление ещё может быть неверным, и предложение подставило бы чужие ограничения. Из прошлых берём только
     * лежащие на станциях и перегонах плеча и в том же направлении ([LegWarnings]).
     */
    val warningOffer: List<TrackWarning>
        get() {
            if (stopNames.size < 2) return emptyList()
            if (declineKey() in declinedOffers) return emptyList()
            val k = warningsKey ?: return emptyList()
            if (k in offeredSections || activeList.isNotEmpty()) return emptyList()
            return pastWarnings.filter { w ->
                LegWarnings.matches(w.place, stopNames) &&
                    (w.trackLabel == null || warningSection(w.sectionId)?.let { visibleTrackWarning(it, w) } != null)
            }
        }

    fun testVoice() {
        voice?.playPreview()
    }

    /** Синхронизация с хранилищами: история участка и журнал поезда; зовётся при смене участка и опросом (журнал меняют и другие экраны). */
    private fun syncWarnings() {
        val s = section ?: return
        if (historySectionId != s.id) {
            historySectionId = s.id
            passes.reset()
            voiceStates.clear()
            constSpokenKey = ""
            wholeSectionSpeedAnnouncements.reset()
            previousSpeedHeadKm = null
            speedPassageKey = ""
            scope.launch { reloadWarningHistory() }
        }
        if (train != null) {
            scope.launch { refreshJournal() }
        } else {
            val keys = warningSections().map(::warningsKeyFor).toSet()
            if (mapActiveByKey.keys != keys) {
                scope.launch { loadMapActive(keys) }
            }
        }
    }

    private suspend fun loadMapActive(keys: Set<String>) {
        val stored = warningStorage { keys.associateWith { warningStore?.mapActiveIds(it).orEmpty() } }
        if (train == null && warningSections().map(::warningsKeyFor).toSet() == keys) mapActiveByKey = stored
    }

    private suspend fun reloadWarningHistory() {
        val ids = warningSections().map { it.id }
        val leg = trainLeg()
        var siblings = emptySet<String>()
        if (leg != null) {
            val storedIds = siblingHistorySections(leg, ids)
            val fitting = storedIds.mapNotNull { id -> runCatching { repo.cached(id) }.getOrNull() }
                .filter { LegSection.fit(it, leg).ends != LegFit.EndFit.NONE }
                .also(::merge)
            siblings = fitting.map { it.id }.toSet()
            historyMissing = storedIds - siblings
        } else historyMissing = emptySet()
        val from = leg?.from
        val to = leg?.to
        val stored = warningStorage {
            val own = ids.flatMap { warningStore?.loadAll(it).orEmpty() }
            val foreign = if (siblings.isEmpty() || from == null || to == null) emptyList()
            else warningStore?.loadEvery(from, to).orEmpty().filter { it.sectionId in siblings }
            own + foreign
        }
        if (warningSections().map { it.id } != ids) return
        history = stored.distinctBy { it.id }
        val stamp = (++historyStamp).toString()
        shownHistory = history.mapNotNull { onShownSection(it, stamp, leg) }.distinctBy { it.id }
    }

    /** Участки (кроме показанных [shownIds]), где лежит история плеча [leg] в направлении следования. */
    private suspend fun siblingHistorySections(leg: TrainLeg, shownIds: List<String>): Set<String> = warningStorage {
        warningStore?.loadEvery(leg.from, leg.to).orEmpty()
            .filter { it.sectionId !in shownIds && it.trackLabel == null }.map { it.sectionId }.toSet()
    }.orEmpty()

    private var refreshing = false

    /**
     * Перечитать журнал поезда и свести его с выбранным участком: ограничения без участка (добавлены из «Поезда») с известными км
     * подцепляются к участку, подходящему плечу, и попадают в историю участка; ограничение, которое на участке не помещается
     * (серая зона, за краем оси), снимается с участка и остаётся в журнале без участка. Зовётся опросом раз в пару секунд.
     */
    suspend fun refreshJournal() {
        val t = train ?: return
        val j = journal ?: return
        if (refreshing) return
        refreshing = true
        try {
            // GPS выбирает профиль для живого положения, но ДУ-61 всегда относится к выбранному плечу.
            // Поэтому при положении вне плеча берём уже загруженный профиль самого плеча, а не профиль у GPS.
            val s = restrictionSection()
            val key = s?.let(::warningsKeyFor)
            // Без плеча перегоны ДУ-61 — станции показанного участка («участок = плечо»).
            val stops = stopPoints.takeIf { it.size >= 2 } ?: s?.let(com.z_company.domain.track.SectionStops::from).orEmpty()
            val result = warningStorage { reconcile(s, key, stops, t, j) }
            if (train?.id != t.id) return
            if (result.entries != journalEntries) journalEntries = result.entries
            loadWarningSections(result.entries)
            if (result.history != null && warningSections().any { it.id == s?.id }) reloadWarningHistory()
            // Соседний участок плеча с историей этого плеча появился на телефоне - история читается заново.
            if (historyMissing.isNotEmpty() && sections.any { it.id in historyMissing }) reloadWarningHistory()
            if (result.rejected.isNotEmpty()) notice = RejectNotice(result.rejected)
        } finally {
            refreshing = false
        }
    }

    private val requestedSections = HashSet<String>()

    /**
     * Участок, к которому относятся ДУ-61 поезда: участок плеча; без плеча — показанный участок («участок = плечо»,
     * 14.12.2026: ДУ-61 живут на участке, как переезды и скорости); пока участок плеча определяется — никакого
     * (не первый попавшийся).
     */
    private fun restrictionSection(): SectionProfile? {
        val names = restrictionLegNames()
        if (names.size < 2) return section
        legSectionId?.let { id -> warningSection(id)?.let { return it } }
        if (legSectionPending()) return null
        val from = stopPoints.firstOrNull { com.z_company.domain.track.SectionPicker.sameStation(it.name, names.first()) }
        val to = stopPoints.firstOrNull { com.z_company.domain.track.SectionPicker.sameStation(it.name, names.last()) }
        val available = sections + listOfNotNull(virtualSection)
        return LegMatch.candidates(
            available, names.first(), names.last(),
            from?.let { it.latitude to it.longitude }, to?.let { it.latitude to it.longitude },
        ).firstOrNull()
    }

    /** Участки ограничений поезда, которых ещё нет среди загруженных (другие участки плеча): подгружаются, чтобы карта показала все ограничения. */
    private fun loadWarningSections(entries: List<RestrictionPass>) {
        val need = entries.filter { it.tracked }.map { it.sectionId }.distinct()
            .filter { id -> !id.startsWith("virtual:") && sections.none { it.id == id } && requestedSections.add(id) }
        if (need.isEmpty()) return
        scope.launch {
            val found = need.mapNotNull { id ->
                runCatching { withContext(Dispatchers.Default) { repo.section(id, refresh = false) } }.getOrNull()
                    .also { if (it == null) requestedSections.remove(id) }
            }
            merge(found)
        }
    }

    private class Reconciled(val entries: List<RestrictionPass>, val history: List<TrackWarning>?, val rejected: List<String>)

    private fun reconcile(
        s: SectionProfile?, key: String?, stops: List<TrainMapStop>, t: ProfileTrain,
        j: com.z_company.domain.track.RestrictionJournalStore,
    ): Reconciled {
        var entries = runCatching { j.forTrain(t.id) }.getOrDefault(emptyList())
        if (s == null) return Reconciled(entries, null, emptyList())
        val rejected = mutableListOf<String>()
        val onSection = mutableListOf<TrackWarning>()
        var changed = false
        val leg = trainLeg()
        for (e in entries) {
            if (e.tracked && e.sectionId != s.id) {
                // Запись поезда на соседнем участке плеча (то же плечо в другом участке), ещё не проследованная, - на участок плеча:
                // все предупреждения поезда лежат на одном участке и не зависят от того, какой участок показан.
                moveFromSiblingSection(e, s, leg, j)?.let { moved ->
                    onSection += moved
                    changed = true
                }
                continue
            }
            if (!e.tracked && (s.kmMarks.isEmpty() || e.startAbsKm == null || e.endAbsKm == null)) continue
            val w = warningOf(e).copy(sectionId = s.id)
            if (w.trackLabel != null) {
                onSection += w
                continue
            }
            val r = TrackWarnings.resolve(s, w, stops)
            // Серая зона/за краем оси: километраж неизвестен - на профиль не ставим, остаётся в журнале без участка.
            if (r == null || TrackWarnings.placementIssue(s, r) != null) {
                if (e.tracked) {
                    runCatching { j.upsert(e.copy(sectionId = RestrictionPass.NO_SECTION, startRelKm = 0.0, endRelKm = 0.0, updatedAt = maxOf(nowMs(), e.updatedAt + 1))) }
                    changed = true
                }
                if (noticedRejections.add(e.warningId)) rejected += e.place.ifBlank { "ограничение" }
                continue
            }
            if (!e.tracked) {
                runCatching { j.upsert(e.copy(sectionId = s.id, startRelKm = r.fromKm, endRelKm = r.toKm, updatedAt = maxOf(nowMs(), e.updatedAt + 1))) }
                changed = true
            }
            onSection += w
        }
        if (changed) entries = runCatching { j.forTrain(t.id) }.getOrDefault(entries)
        // Действующие на участке всегда есть в истории участка: правка/снятие с поезда не должны их терять.
        val store = warningStore
        var hist: List<TrackWarning>? = null
        if (store != null && key != null) {
            val known = store.loadAll(s.id)
            val missing = onSection.filter { w -> known.none { it.id == w.id } }
            if (missing.isNotEmpty()) store.save(key, store.load(key, s.id) + missing)
            hist = if (missing.isEmpty()) known else store.loadAll(s.id)
        }
        return Reconciled(entries, hist, rejected)
    }

    /**
     * Запись поезда [e] лежит на другом участке, проходящем через то же плечо. Если она ещё не проследована (голова не заходила)
     * и без номера пути, она переносится на участок плеча [target] в то же место пути с теми же километрами
     * ([WarningTransfer]; при расхождении нумерации километров остаётся где была). Возвращает предупреждение на новом участке.
     */
    private fun moveFromSiblingSection(e: RestrictionPass, target: SectionProfile, leg: TrainLeg?, j: RestrictionJournalStore): TrackWarning? {
        // По виртуальному участку (плечо из нескольких) фоновая запись не считает проследование - на него не переносим.
        if (leg == null || e.trackLabel != null || e.enterAt != null || target.id.startsWith("virtual:")) return null
        val owner = sections.firstOrNull { it.id == e.sectionId } ?: return null
        if (LegSection.fit(owner, leg).ends == LegFit.EndFit.NONE) return null
        val moved = WarningTransfer.toSection(owner, warningOf(e), target, stopPoints, allowGeometryFallback = false) ?: return null
        return runCatching {
            j.upsert(e.copy(
                sectionId = target.id, startRelKm = moved.startRelKm, endRelKm = moved.endRelKm,
                updatedAt = maxOf(nowMs(), e.updatedAt + 1),
            ))
            moved
        }.getOrNull()
    }

    /** Предупреждение уже проследовано этим поездом (есть записанные время и скорость): при снятии их надо предупредить об удалении. */
    fun hasPassData(id: String): Boolean = journalEntries.firstOrNull { it.warningId == id }?.hasData == true

    private suspend fun updateJournal(
        trainId: String, store: com.z_company.domain.track.RestrictionJournalStore, change: () -> Unit,
    ): Boolean {
        val (saved, entries) = warningStorage {
            val saved = runCatching(change).isSuccess
            saved to runCatching { store.forTrain(trainId) }.getOrNull()
        }
        if (entries != null && train?.id == trainId) journalEntries = entries
        return saved
    }

    private suspend fun attachToTrain(t: ProfileTrain, w: TrackWarning, saveHistory: () -> Unit = {}): Boolean {
        val j = journal ?: return false
        return updateJournal(t.id, j) {
            val old = j.peek(t.id, w.id)
            val now = maxOf(nowMs(), (old?.updatedAt ?: 0L) + 1)
            if (old == null || old.isDeleted) j.upsert(RestrictionPass.planned(t.id, t.routeId, w, now, t.lengthM))
            saveHistory()
        }
    }

    private suspend fun setMapWarningActive(key: String, warningId: String, active: Boolean) {
        val store = warningStore ?: return
        val ids = warningStorage { store.setMapActive(key, warningId, active) }
        mapActiveByKey = mapActiveByKey + (key to ids)
    }

    private suspend fun detachFromTrain(t: ProfileTrain, id: String) {
        val j = journal ?: return
        updateJournal(t.id, j) {
            val cur = j.peek(t.id, id) ?: return@updateJournal
            j.remove(t.id, id, maxOf(nowMs(), cur.updatedAt + 1))
        }
    }

    private suspend fun refreshSnapshot(t: ProfileTrain, w: TrackWarning) {
        val j = journal ?: return
        updateJournal(t.id, j) {
            val cur = j.get(t.id, w.id) ?: return@updateJournal
            val fresh = RestrictionPass.planned(t.id, cur.routeId, w, maxOf(nowMs(), cur.updatedAt + 1), cur.trainLengthM)
            // Данные проследования сохраняются, обновляется только снимок самого предупреждения.
            j.upsert(
                cur.copy(
                    kind = fresh.kind, title = fresh.title, place = fresh.place, note = fresh.note, limitKmh = fresh.limitKmh,
                    startAbsKm = fresh.startAbsKm, endAbsKm = fresh.endAbsKm, startRelKm = fresh.startRelKm, endRelKm = fresh.endRelKm,
                    trackLabel = fresh.trackLabel,
                    updatedAt = fresh.updatedAt,
                ),
            )
        }
    }

    /** Предупреждение, открытое для редактирования (нажатие на карточку на карте или на зону на профиле). */
    var editingWarning by mutableStateOf<TrackWarning?>(null)
        private set
    /** Ограничение на другом участке плеча (или без участка), открытое для правки: форма та же, что в «Ограничениях поезда». */
    var editingEntry by mutableStateOf<RestrictionPass?>(null)
        private set

    fun editWarning(id: String) {
        val ids = warningSections().map { it.id }.toSet()
        val entry = journalEntries.firstOrNull { it.warningId == id }
        // Всё правится там, где хранится: действующие на соседнем участке плеча и прошлые - на своём участке, остальные - как показаны.
        val own = when {
            entry == null -> history.firstOrNull { it.id == id }
            entry.sectionId in ids -> activeList.firstOrNull { it.id == id }
            else -> history.firstOrNull { it.id == id && it.sectionId == entry.sectionId } ?: entry.toWarning()
        }
        if (own != null) { editingWarning = own; return }
        editingEntry = entry
    }

    fun closeWarningEdit() { editingWarning = null; editingEntry = null }

    /** Убрать из «Ограничений поезда»-образного списка запись, открытую в [editingEntry]. */
    fun removeEntry(e: RestrictionPass) { if (editingEntry?.warningId == e.warningId) editingEntry = null; deleteWarning(e.warningId) }

    /** Правка: история участка обновляется во всех ключах, снимок в журнале поезда (если ограничение действует) - тоже. */
    private suspend fun updateWarning(w: TrackWarning) {
        val t = train
        warningStorage { warningStore?.updateEverywhere(w) }
        reloadWarningHistory()
        voiceStates.remove(warningVoiceKey(w.id))
        passes.forget(w.id)
        if (t != null) refreshSnapshot(t, w)
    }

    suspend fun saveProfileWarning(owner: SectionProfile, warning: TrackWarning, editing: Boolean): String? {
        if (!editing && warningSections().none { it.id == owner.id && it.axisHash == owner.axisHash }) {
            return "Участок изменился. Выберите место заново."
        }
        if (warning.trackLabel != null && train != null && owner.id.startsWith("virtual:")) {
            return "Откройте конкретный участок пути, чтобы сохранить предупреждение с номером пути."
        }
        val stops = stopPoints
        val zone = withContext(Dispatchers.Default) { RestrictionTracks.resolve(owner, warning, stops) }
        if (zone == null) {
            if (warning.trackLabel != null) return "Укажите километры в пределах доступного профиля выбранного пути."
            return withContext(Dispatchers.Default) {
                TrackWarnings.resolve(owner, warning, stops)?.let { TrackWarnings.UNKNOWN_KM_MESSAGE }
                    ?: "Такого километра нет на этом участке."
            }
        }
        val saved = if (warning.trackLabel == null) warning else warning.copy(
            startRelKm = zone.baseFromKm, endRelKm = zone.baseToKm,
        )
        if (editing) {
            updateWarning(saved)
            return null
        }
        val visible = section ?: return "Участок изменился. Выберите место заново."
        val alt = currentWarningAlternative().takeIf { owner.id != visible.id }
        fun toVisible(km: Double) = if (alt == null) km else RestrictionTracks.toComposedKm(alt, km)
        return addWarning(ResolvedWarning(saved, toVisible(zone.baseFromKm), toVisible(zone.baseToKm)))
    }

    /** Новое ограничение: попадает в историю участка и сразу действует на поезде. */
    private suspend fun addWarning(resolved: ResolvedWarning): String? {
        val w = resolved.warning
        val visible = section ?: return "Участок изменился. Выберите место заново."
        val s = warningSections().firstOrNull { it.id == w.sectionId } ?: return "Участок изменился. Выберите место заново."
        val store = warningStore ?: return "Не удалось сохранить предупреждение."
        val k = warningsKeyFor(s)
        val t = train
        val saveHistory = { store.save(k, (store.load(k, s.id) + w).distinctBy { it.id }) }
        if (t != null) {
            if (!attachToTrain(t, w, saveHistory)) return "Не удалось сохранить предупреждение."
        } else {
            val ids = warningStorage {
                saveHistory()
                store.setMapActive(k, w.id, true)
            }
            mapActiveByKey = mapActiveByKey + (k to ids)
        }
        offeredSections = offeredSections + k
        reloadWarningHistory()
        return null
    }

    /** Убрать ограничение с поезда (из «Ограничений поезда» его тоже не будет, записанные время и скорость - тоже); в истории участка оно остаётся. */
    fun deleteWarning(id: String) {
        if (editingWarning?.id == id) editingWarning = null
        passes.forget(id)
        val t = train
        // На карте без поезда действующие помечены в ключе показываемого участка (запись с соседнего участка плеча - тоже).
        val key = warningsKey ?: history.firstOrNull { it.id == id }?.let { warningSection(it.sectionId) }?.let(::warningsKeyFor)
        scope.launch {
            if (t != null) detachFromTrain(t, id)
            else if (key != null) setMapWarningActive(key, id, false)
        }
    }

    /** Источник прошлой записи, до её переноса на ось показываемого участка. */
    fun pastWarningForEdit(id: String): TrackWarning? =
        history.firstOrNull { it.id == id }?.takeUnless { isWarningActive(id) }

    suspend fun pastWarningSection(id: String): SectionProfile? =
        trackBase()?.takeIf { it.id == id } ?: warningSection(id) ?: repo.cached(id)

    suspend fun savePastWarning(original: TrackWarning, updated: TrackWarning): String? {
        val store = warningStore ?: return "История предупреждений недоступна."
        if (isWarningActive(original.id)) return "Предупреждение уже действует. Откройте его в списке действующих."
        if (!warningStorage { store.replacePast(original, updated) }) return "Запись изменилась или недоступна. Откройте её заново."
        reloadWarningHistory()
        return null
    }

    /** Стереть прошлое ограничение из истории - везде, где оно хранится (на показываемом участке и на соседних участках плеча). */
    fun forgetPast(id: String) {
        val stored = history.filter { it.id == id }.map { it.sectionId }.distinct()
        if (stored.isEmpty()) return
        scope.launch {
            warningStorage { stored.forEach { warningStore?.removeEverywhere(it, id) } }
            reloadWarningHistory()
        }
    }

    /** Сделать прошлое ограничение действующим на этом поезде; запись соседнего участка плеча - на показываемом участке, в том же месте пути. */
    fun activatePast(id: String) {
        val stored = history.firstOrNull { it.id == id } ?: return
        passes.forget(id)
        val t = train
        val target = shownHistory.firstOrNull { it.id == id } ?: return
        val key = warningsKey ?: warningSection(stored.sectionId)?.let(::warningsKeyFor)
        warningsKey?.let { offeredSections = offeredSections + it }
        scope.launch {
            if (t != null) attachToTrain(t, target)
            else if (key != null) setMapWarningActive(key, id, true)
        }
    }

    /** Применить выбранные из прошлых предупреждений (пустой набор - не нужны). */
    fun answerOffer(ids: Set<String>) {
        val k = warningsKey ?: return
        offeredSections = offeredSections + k
        declineKey()?.let { key ->
            declinedOffers = declinedOffers + key
            scope.launch { warningStorage { declineStore?.add(key) } }
        }
        ids.forEach { activatePast(it) }
    }

    private fun warningVoiceKey(id: String) = "du61|$id"

    /** Озвучка ДУ-61 на подходе, при заходе и выходе. */
    private fun announceWarnings(v: WarningVoice, p: LivePosition, dir: Int, nowMs: Long) {
        val settings = voiceCategory(VoiceCategory.DU61) ?: return
        if (dir != passDir || passTrainId != train?.id) {
            if (passDir != 0) v.stop(replayCutKeyed = true)
            passDir = dir
            passTrainId = train?.id
            passes.reset()
        }
        val warnings = activeWarnings
        val events = passes.updateAll(warnings, p.kmAxis, dir, trainLengthKm)
        events.passages.forEach { (warning, event) ->
            val key = warningVoiceKey(warning.id)
            when (event) {
                com.z_company.domain.track.WarningEvent.ENTER -> v.speak(warning.spokenEnterPhrase(), com.z_company.domain.track.WarningSpeechPriority.ENTER, key)
                com.z_company.domain.track.WarningEvent.EXIT -> warning.spokenExitPhrase()
                    ?.let { v.speak(it, com.z_company.domain.track.WarningSpeechPriority.EXIT, key) }
            }
        }
        warnings.forEach { r ->
            val key = warningVoiceKey(r.warning.id)
            val distanceM = TrackWarnings.distanceAheadM(r, p.kmAxis, dir)
            if (distanceM == null) {
                voiceStates.remove(key)
            } else if (voiceState(key, settings).shouldSpeak(nowMs, distanceM)) {
                v.speak(r.warning.spokenPhrase(TrackWarnings.roundedMeters(distanceM)), com.z_company.domain.track.WarningSpeechPriority.AHEAD, key)
            }
        }
        // Последнее предупреждение проследовано (в этом такте что-то закончилось и больше впереди ничего нет): один раз сообщаем.
        if (events.noMore) {
            v.speak(com.z_company.domain.track.WarnPhrases.duNoMore(), com.z_company.domain.track.WarningSpeechPriority.NO_MORE)
        }
    }

    /**
     * «Через N метров переезд»: по дистанции и повторам категории, ближе 150 м - «Впереди переезд». Дистанция действует та,
     * что выбрана в настройках: раньше она молча обрезалась до 1 км, и выбранное объявление за 2 км не звучало.
     */
    private fun announceCrossings(v: WarningVoice, s: SectionProfile, p: LivePosition, dir: Int, nowMs: Long) {
        val settings = voiceCategory(VoiceCategory.CROSSINGS) ?: return
        val track = signalTrack
        val hasSignals = s.signals.isNotEmpty()
        s.crossings.filter { it.visibleFor(track, hasSignals) }.forEach { c ->
            val id = "${s.id}|${c.km}"
            val dM = (c.km - p.kmAxis) * dir * 1000.0
            val key = "cross|$id"
            if (dM < -50.0) {
                voiceStates.remove(key)
            } else if (voiceState(key, settings).shouldSpeak(nowMs, dM)) {
                val phrase = if (dM < 150.0) com.z_company.domain.track.WarnPhrases.crossing(0)
                else com.z_company.domain.track.WarnPhrases.crossing(TrackWarnings.roundedMeters(dM))
                v.speak(phrase, com.z_company.domain.track.WarningSpeechPriority.AHEAD, key)
            }
        }
    }

    /**
     * Фразы, оборванные на середине (стоянка, потеря скорости или фикса), повторяются с возобновлением движения: подход к объекту -
     * с актуальным расстоянием (сброс состояния повторов, дальше говорит обычная логика), заход на ограничение - пока голова ещё в
     * зоне, однократные - как были.
     */
    private fun replayInterrupted(v: WarningVoice, p: LivePosition) {
        v.drainInterrupted().forEach { s ->
            val key = s.key
            when {
                s.priority == com.z_company.domain.track.WarningSpeechPriority.AHEAD && key?.startsWith("spd|") == true ->
                    voiceStates[key]?.second?.reset()
                s.shouldPlay != null -> v.speak(s)
                s.priority == com.z_company.domain.track.WarningSpeechPriority.AHEAD && key != null -> voiceStates[key]?.second?.reset()
                s.priority == com.z_company.domain.track.WarningSpeechPriority.ENTER && key != null ->
                    activeWarnings.firstOrNull { warningVoiceKey(it.warning.id) == key }
                        ?.takeIf { TrackWarnings.headInsideZone(it, p.kmAxis) }
                        ?.let { v.speak(it.warning.spokenEnterPhrase(), s.priority, key) }
                else -> v.speak(s)
            }
        }
    }

    /** Один такт озвучки; на стоянке тоже - так замечаем отправление и завершаем выход всем составом. */
    private fun announceVoiceAlerts(p: LivePosition?, moving: Boolean, nowMs: Long) {
        val v = voice ?: return
        val s = section ?: return
        if (voiceSettings?.enabled != true) {
            v.drainInterrupted() // озвучка выключена - ждать повтора нечего
            return
        }
        if (p == null || p.offRoute || !p.locked) return
        val dir = if (reversed) -1 else 1
        if (moving) {
            if (VoiceTriggers.readyToReplay(movingSinceMs, nowMs)) replayInterrupted(v, p)
            announceWarnings(v, p, dir, nowMs)
            if (voiceCategory(VoiceCategory.DU61) != null) v.resume()
            announceCrossings(v, s, p, dir, nowMs)
        }
        announceBrakeTests(v, s, p, dir, moving, nowMs)
        announcePermanentSpeed(v, s, p, dir, moving, nowMs)
    }

    /** Обычная цепочка после отправления и напоминания на подходе к явно отмеченным местам. */
    private fun announceBrakeTests(
        v: WarningVoice, s: SectionProfile, p: LivePosition, dir: Int, moving: Boolean, nowMs: Long,
    ) = synchronized(brakeTests) {
        val settings = voiceSettings ?: return
        val category = settings.category(VoiceCategory.BRAKE_TESTS)
        val applicableTests = applicableBrakeTests(s)
        val direction = if (manualReversed != null || motionReversed != null || legReversed(s, stopNames) != null) dir else 0
        if (brakeSectionId != s.id || (direction != 0 && brakeDirection != direction)) {
            brakeSectionId = s.id
            brakeDirection = direction
            brakeTests.resetStretch()
        }
        val departure = brakeTests.departure
        val currentTrain = train
        val workStartedMs = currentTrain?.let { currentWorkStart(it.routeId, this.nowMs()) }
        val key = if (departure != null && currentTrain != null && workStartedMs != null && departure.timeMs >= workStartedMs) {
            brakeDepartureKey(currentTrain, departure.key)
        } else null
        if (brakeProgressKey != key) {
            brakeProgressKey = key
            brakeTests.restoreProgress(key?.let { brakeProgressStore?.load(it)?.progress })
        }
        val events = if (key != null && departure != null && brakeTests.isArmed && direction != 0) {
            val before = brakeTests.progress
            val originKm = if (before == null) BrakeTestAnnouncements.departureKm(s, departure, direction, stopPoints) else null
            brakeTests.updatePosition(p.kmAxis, direction, moving, stationsOnProfile(s), applicableTests, s.id, originKm).also {
                brakeTests.progress?.takeIf { it != before }?.let { brakeProgressStore?.save(key, departure.timeMs, it) }
            }
        } else emptyList()
        events.takeIf { category.enabled }.orEmpty().forEach { event ->
            when (event) {
                is BrakeTestAnnouncements.Event.Stretch -> {
                    if (key != null && departure != null) speakBrakeIntro(v, s, event, key, departure.timeMs)
                }
                is BrakeTestAnnouncements.Event.AtPlace ->
                    v.speak(
                        com.z_company.domain.track.WarnPhrases.brakeAtPlace(), com.z_company.domain.track.WarningSpeechPriority.ENTER,
                        shouldPlay = { event.test.appliesToTrain(isPassengerTrain) },
                    )
            }
        }
        // Постоянные места (отмечены «напоминать всегда»): фраза при выходе на перегон с местом и «сейчас» в самом месте.
        if (category.enabled && direction != 0) {
            brakeTests.updateMarkedPlaces(p.kmAxis, direction, moving, stationsOnProfile(s), applicableTests, s.id) {
                settings.remindsBeforeBrakeTest(it.locationOn(s.id))
            }.forEach { event ->
                when (event) {
                    is BrakeTestAnnouncements.Event.Stretch -> {
                        val phrase = VoiceTriggers.brakeStretchPhrase(event.reason, event.test, s.kmMarks) ?: return@forEach
                        v.speak(
                            phrase, com.z_company.domain.track.WarningSpeechPriority.ENTER,
                            key = "brake-place|${s.id}|${event.test.km}|$direction",
                            shouldPlay = {
                                voiceCategory(VoiceCategory.BRAKE_TESTS) != null && section?.id == s.id &&
                                    event.test.appliesToTrain(isPassengerTrain)
                            },
                        )
                    }
                    is BrakeTestAnnouncements.Event.AtPlace ->
                        v.speak(
                            com.z_company.domain.track.WarnPhrases.brakeAtPlace(), com.z_company.domain.track.WarningSpeechPriority.ENTER,
                            shouldPlay = { event.test.appliesToTrain(isPassengerTrain) },
                        )
                }
            }
        }
        val approaches = brakeTests.approachTargets(p.kmAxis, direction, category.enabled && key != null, applicableTests) {
            settings.remindsBeforeBrakeTest(it.locationOn(s.id))
        }.associateBy { "brake|${s.id}|${it.km}|$dir" }
        (brakeApproachKeys - approaches.keys).forEach { voiceStates.remove(it) }
        brakeApproachKeys = approaches.keys
        if (!moving) return
        val approachSettings = category.copy(enabled = true)
        approaches.forEach { (key, place) ->
            val distanceM = VoiceTriggers.brakeTestDistanceM(place, p.kmAxis, direction)
            if (voiceState(key, approachSettings).shouldSpeak(nowMs, distanceM)) {
                v.speak(
                    VoiceTriggers.brakeApproachPhrase(TrackWarnings.roundedMeters(distanceM)),
                    com.z_company.domain.track.WarningSpeechPriority.AHEAD, key,
                    shouldPlay = { place.appliesToTrain(isPassengerTrain) },
                )
            }
        }
    }

    private fun brakeDepartureKey(train: ProfileTrain, departureKey: String) = "${train.routeId}|${train.id}|$departureKey"

    private fun speakBrakeIntro(
        v: WarningVoice, s: SectionProfile, event: BrakeTestAnnouncements.Event.Stretch, key: String, departedAtMs: Long,
    ) {
        val selected = brakeTests.progress ?: return
        val phrase = VoiceTriggers.brakeStretchPhrase(event.reason, event.test, s.kmMarks) ?: return
        v.speak(
            phrase, com.z_company.domain.track.WarningSpeechPriority.ENTER,
            key = "brake-intro|$key|${s.id}",
            shouldPlay = {
                synchronized(brakeTests) {
                    brakeProgressKey == key && brakeTests.progress == selected && section?.id == s.id &&
                        event.test.appliesToTrain(isPassengerTrain) &&
                        voiceCategory(VoiceCategory.BRAKE_TESTS) != null &&
                        position?.let {
                            it.locked && !it.offRoute && VoiceTriggers.brakeTestDistanceM(event.test, it.kmAxis, brakeDirection) > 0
                        } == true
                }
            },
            onPlayed = {
                synchronized(brakeTests) {
                    brakeProgressStore?.save(key, departedAtMs, selected.copy(phase = BrakeTestAnnouncements.Phase.ANNOUNCED))
                    if (brakeProgressKey == key) brakeTests.markAnnounced(selected.location)
                }
            },
        )
    }

    private fun permanentSpeedPassageKey(section: SectionProfile, dir: Int): String =
        "${section.id}|${section.axisHash}|$dir|$categoryKey|${inventoryView?.selected}|$permanentSpeedCategory|$trainLengthKm|$certifiedSpeedKmh"

    /** Оповещения после станции, на подходе к смене и при вступлении новой скорости в силу. */
    private fun announcePermanentSpeed(v: WarningVoice, s: SectionProfile, p: LivePosition, dir: Int, moving: Boolean, nowMs: Long) {
        val settings = voiceCategory(VoiceCategory.PERMANENT_SPEED)?.takeIf { permanentSpeedDirection == dir }
        val passageKey = permanentSpeedPassageKey(s, dir)
        val passageChanged = speedPassageKey != passageKey
        val previous = previousSpeedHeadKm.takeIf { speedPassageKey == passageKey }
        val reset = passageChanged || settings == null
        speedPassageKey = passageKey
        previousSpeedHeadKm = p.kmAxis.takeIf { settings != null }
        if (passageChanged) voiceStates.keys.removeAll { it.startsWith("spd|") }
        val movedForward = previous != null && (p.kmAxis - previous) * dir > 1e-9
        val onRestriction = TrackWarnings.trainOnSpeedRestriction(activeWarnings, p.kmAxis, dir, trainLengthKm)
        val changes = effectivePermanentSpeedChanges
        val change = previous?.takeUnless { reset }?.let { permanentSpeedChangeTakenEffect(it, p.kmAxis, dir, changes) }
        fun samePassage(): Boolean = section === s && dir == permanentSpeedDirection &&
            permanentSpeedPassageKey(s, dir) == passageKey && voiceCategory(VoiceCategory.PERMANENT_SPEED) != null

        when (val decision = permanentSpeedAnnouncement.update(change, permanentSpeedKmh, moving, onRestriction, reset)) {
            is PermanentSpeedAnnouncement.Decision.Speak ->
                v.speak(com.z_company.domain.track.WarnPhrases.constNewSpeed(decision.speed),
                    when {
                        !decision.increase -> com.z_company.domain.track.WarningSpeechPriority.ENTER
                        decision.afterExit -> com.z_company.domain.track.WarningSpeechPriority.AFTER_EXIT
                        else -> com.z_company.domain.track.WarningSpeechPriority.AHEAD
                    },
                    shouldPlay = {
                        samePassage() && permanentSpeedKmh == decision.speed &&
                            (!decision.increase || position?.let {
                                !TrackWarnings.trainOnSpeedRestriction(activeWarnings, it.kmAxis, dir, trainLengthKm)
                            } == true)
                    },
                )
            PermanentSpeedAnnouncement.Decision.Nothing -> Unit
        }
        if (reset) stationSpeed.update(null, onRestriction = false, reset = true)
        if (settings == null || !moving) return
        val passedStation = previous?.let { com.z_company.domain.track.stationsCrossed(it, p.kmAxis, dir, stationsOnProfile(s)).lastOrNull() }
        when (val decision = stationSpeed.update(passedStation, onRestriction)) {
            is com.z_company.domain.track.StationSpeedAnnouncement.Decision.Speak -> announceConstSpeedIntro(
                v, s, decision.station, p.kmAxis, dir,
                if (decision.afterExit) com.z_company.domain.track.WarningSpeechPriority.AFTER_EXIT
                else com.z_company.domain.track.WarningSpeechPriority.AHEAD,
            )
            com.z_company.domain.track.StationSpeedAnnouncement.Decision.Nothing -> Unit
        }
        if (!movedForward || permanentSpeedKmh == null) return
        // Предупреждение - только о ближайшей смене впереди (правило владельца: 80 → 60 на двести метров → 80 -
        // о втором 80 не говорить, пока не началось 60). Расстояние - от локомотива до границы, число точное
        // (1,5 км - «тысячу пятьсот метров»).
        val nearest = nearestPermanentSpeedChange(changes, p.kmAxis, dir)
        changes.forEach { ch ->
            val key = "spd|$passageKey|${ch.axisKm}"
            if (ch !== nearest) {
                // Не ближайшая (например, за короткой промежуточной зоной): состояние не копится - став ближайшей,
                // фраза прозвучит с чистыми повторами.
                voiceStates.remove(key)
                return@forEach
            }
            val after = ch.after ?: return@forEach
            val boundary = if (ch.waitsForTail) ch.copy(axisKm = ch.axisKm - dir * (trainLengthKm ?: 0.0)) else ch
            val distanceKm = permanentSpeedChangeAheadKm(boundary, p.kmAxis, dir) ?: return@forEach
            val dM = distanceKm * 1000.0
            if (dM <= 0.0) {
                voiceStates.remove(key)
                return@forEach
            }
            val st = voiceState(key, settings)
            if (st.shouldSpeak(nowMs, dM)) {
                val phrase = com.z_company.domain.track.WarnPhrases.constChangeExact(TrackWarnings.roundedMeters(dM), after)
                v.speak(phrase, com.z_company.domain.track.WarningSpeechPriority.AHEAD, key, shouldPlay = {
                    samePassage() && permanentSpeedKmh != null && position?.let {
                        (boundary.axisKm - it.kmAxis) * dir > 0.0
                    } == true
                })
            }
        }
    }

    /** Вставка постоянной скорости перегона, начавшегося после [passedStation]; [priority] - место фразы в очереди. */
    private fun announceConstSpeedIntro(
        v: WarningVoice,
        s: SectionProfile,
        passedStation: com.z_company.domain.track.SectionStation,
        headKm: Double,
        dir: Int,
        priority: com.z_company.domain.track.WarningSpeechPriority,
    ) {
        val (phrase, wholeSection) = constSpeedIntroPhrase(s, passedStation, headKm) ?: return
        if (wholeSection) {
            if (wholeSectionSpeedAnnouncements.shouldAnnounce(s.id, dir)) v.speak(phrase, priority)
        } else {
            val key = "${s.id}|${passedStation.km}|$dir"
            if (key != constSpokenKey) {
                constSpokenKey = key
                v.speak(phrase, priority)
            }
        }
    }

    /**
     * Вставка константной скорости для перегона, на который только что отправились; null - данных нет. На перегоне с
     * временными ограничениями ДУ-61 скорость дополняется сводкой: «…, ещё будет 3 ограничения скорости, первое на 96
     * километре, 1 пикете, ограничение скорости на 40 километров в час».
     */
    private fun constSpeedIntroPhrase(
        s: SectionProfile,
        passedStation: com.z_company.domain.track.SectionStation,
        headKm: Double,
    ): Pair<com.z_company.domain.track.WarnPhrase, Boolean>? {
        val selectedTrack = inventoryView?.selected ?: return null
        val dir = if (reversed) -1 else 1
        val stations = stationsOnProfile(s)
        val future = com.z_company.domain.track.futureSegmentSpeed(
            permanentSpeedSeries, selectedTrack, permanentSpeedCategory, stations,
            passedStation.km, dir, s.lengthKm,
        )
        // Перегон - от оси пройденной станции до оси следующей (нет - до конца участка); ограничения, начинающиеся
        // на нём впереди головы, идут в сводке вместе со скоростью первого отрезка.
        val stretchEnd = stations.map { it.km }.filter { it.isFinite() && (it - passedStation.km) * dir > 1e-9 }
            .minByOrNull { (it - passedStation.km) * dir }
            ?: if (dir > 0) s.lengthKm else 0.0
        val limits = TrackWarnings.speedRestrictionsAheadOnStretch(activeWarnings, headKm, dir, stretchEnd)
        if (limits.isNotEmpty()) {
            return VoiceTriggers.duSummaryPhrase(future?.speed, limits, dir, s.kmMarks)?.let { it to false }
        }
        if (future == null) return null
        val phrase = if (future.allFutureSegmentsSame)
            com.z_company.domain.track.WarnPhrases.constSpeedWholeSection(future.speed)
        else com.z_company.domain.track.WarnPhrases.constSpeed(future.speed)
        return phrase to future.allFutureSegmentsSame
    }

    /** Начало замера пройденного расстояния: точка, где нажали «Старт». При наличии привязки запоминается положение на оси. */
    private class MeasureStart(val sectionId: String?, val axisKm: Double?, val fix: GeoFix)
    private var measureFrom by mutableStateOf<MeasureStart?>(null)
    private var measureCompletionHapticSent = false

    /** Замер остановлен кнопкой «Стоп»: число заморожено до «Сброс». */
    var measureStopped by mutableStateOf(false)
        private set

    /** Замер идёт (считает). */
    val measuring: Boolean get() = measureFrom != null && !measureStopped

    /** Есть замер - идёт или остановлен, число показывается. */
    val hasMeasure: Boolean get() = measureFrom != null

    /** Пройдено от точки начала замера, м; null - замера нет или нет положения. */
    var measuredM by mutableStateOf<Double?>(null)
        private set

    /** Расстояние считается по прямой от точки начала (участок сменился или привязки к оси нет), а не вдоль пути. */
    var measureApprox by mutableStateOf(false)
        private set

    /** Точка начала замера на оси выбранного участка, км; null - замера нет или он начат на другом участке. */
    val measureStartAxisKm: Double?
        get() = measureFrom?.takeIf { it.sectionId != null && it.sectionId == section?.id }?.axisKm

    /** Начать замер от текущего положения; без фикса GPS ничего не делает. */
    fun startMeasure() {
        val fix = lastFix ?: return
        val p = position?.takeIf { !it.offRoute && it.locked }
        measureFrom = MeasureStart(if (p != null) section?.id else null, p?.kmAxis, fix)
        measuredM = 0.0
        measureApprox = p == null
        measureStopped = false
        measureCompletionHapticSent = false
        persistMeasure()
    }

    /** «Стоп»: перестать считать, число остаётся на экране. */
    fun stopMeasure() {
        if (measureFrom != null) { measureStopped = true; persistMeasure() }
    }

    /** «Сброс»: убрать замер; следующий - «Старт». */
    fun resetMeasure() {
        measureFrom = null
        measuredM = null
        measureApprox = false
        measureStopped = false
        measureCompletionHapticSent = false
        persistMeasure()
    }

    private suspend fun updateMeasure(fix: GeoFix, p: LivePosition?) {
        val from = measureFrom ?: return
        if (measureStopped) return
        val startKm = from.axisKm
        val currentKm = p?.takeIf { !it.offRoute && it.locked && from.sectionId == section?.id }?.kmAxis
        val distance = withContext(Dispatchers.Default) {
            if (startKm != null && currentKm != null) abs(currentKm - startKm) * 1000.0
            else {
                val dLat = (fix.latitude - from.fix.latitude) * com.z_company.domain.track.FlatMetric.M_PER_DEG_LAT
                val dLon = (fix.longitude - from.fix.longitude) * com.z_company.domain.track.FlatMetric.kx(fix.latitude)
                kotlin.math.sqrt(dLat * dLat + dLon * dLon)
            }
        }
        if (measureFrom === from && !measureStopped) {
            measuredM = distance
            measureApprox = startKm == null || currentKm == null
            if (SystemClock.elapsedRealtime() % 5_000L < 1_100L) persistMeasure()
            val trainLength = trainLengthM(train)?.toDouble()
            if (!measureCompletionHapticSent && trainLength != null && distance >= trainLength) {
                measureCompletionHapticSent = true
                onMeasureTrainLengthPassed()
            }
        }
    }

    private var stopwatchStartedAtMs by mutableStateOf<Long?>(null)
    private var stopwatchStoppedMs by mutableStateOf<Long?>(null)

    val stopwatchRunning: Boolean get() = stopwatchStartedAtMs != null
    val stopwatchStopped: Boolean get() = stopwatchStoppedMs != null

    fun stopwatchElapsedSeconds(): Long = (stopwatchStartedAtMs?.let { SystemClock.elapsedRealtime() - it }
        ?: stopwatchStoppedMs ?: 0L) / 1000

    fun stopwatchTicks(startedAt: Long) = flow {
        while (true) {
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            emit(elapsed / 1000)
            delay(1000 - elapsed % 1000)
        }
    }.flowOn(Dispatchers.Default)

    val stopwatchStartMs: Long? get() = stopwatchStartedAtMs

    fun startStopwatch() {
        stopwatchStoppedMs = null
        stopwatchStartedAtMs = SystemClock.elapsedRealtime()
        persistStopwatch()
    }

    fun stopStopwatch() {
        val startedAt = stopwatchStartedAtMs ?: return
        stopwatchStoppedMs = SystemClock.elapsedRealtime() - startedAt
        stopwatchStartedAtMs = null
        persistStopwatch()
    }

    fun resetStopwatch() {
        stopwatchStartedAtMs = null
        stopwatchStoppedMs = null
        persistStopwatch()
    }

    val section: SectionProfile? get() = live?.section
    val reversed: Boolean get() = live?.reversed ?: false

    /** Есть ли у участка светофоры (иначе блок чётности и слой светофоров не показываются). */
    val hasSignals: Boolean get() = section?.signals?.isNotEmpty() == true

    /** Направление выбрано пользователем (иначе по плечу или по движению). */
    val directionIsManual: Boolean get() = manualReversed != null

    /** Сторона оси, в которую идёт поезд сейчас: +1 к росту км оси, −1 к убыли. */
    val travelAxisDir: Int get() = if (reversed) -1 else 1

    private val signalsKm: Double get() = position?.takeIf { !it.offRoute }?.kmAxis ?: 0.0

    /** Чётность направления движения по настройке ленты или по светофорам участка. */
    val parity: TravelParity? get() = section?.let { SignalRules.parity(it.signals, signalsKm, travelAxisDir, it.signalDirections) }

    /** На автомате выбираем светофоры по их ориентации на каждом отрезке. */
    val shownSignals: List<TrackSignal>
        get() {
            val s = section ?: return emptyList()
            val selectedTrack = signalTrackForSelectedPath()
            if (selectedTrack != null && (usesManualSignalTrack || s.signalDirections.isEmpty())) {
                return s.signals.filter { it.track == selectedTrack }
            }
            return SignalRules.visibleForTravel(s.signals, travelAxisDir, defaultSignalTrack, s.signalDirections, selectedTrack)
        }

    /** Ближайшие светофоры впереди по ходу (для строки «Сейчас»). */
    fun signalsAhead(limit: Int = 2): List<SignalAhead> {
        val pos = position?.takeIf { !it.offRoute } ?: return emptyList()
        return SignalRules.aheadOnAxis(shownSignals, pos.kmAxis, travelAxisDir, limit)
    }

    /** Плечо поезда заполнено (есть отправление и прибытие). */
    val hasLeg: Boolean get() = legStopNames().size >= 2

    /** Подходит ли выбранный участок плечу; null - плеча нет. */
    val fitsLeg: Boolean? get() = section?.let { s -> legStopNames().takeIf { it.size >= 2 }?.let { legLiesOnSection(s, it) } }

    /**
     * Название для карточки профиля: показ не всегда совпадает с именем участка. Плечо собрано из графа -
     * своё имя; у поезда задано плечо и показанный участок ему соответствует (обе крайние станции плеча лежат на оси - по
     * названию или по координатам) - «Плечо: От — До» (независимо от того,
     * внутри какого участка лежит плечо и занимает ли оно весь участок: машинисту важен участок плеча, а не участок,
     * из которого взяты данные); обрезан «по факту» (без плеча, до развилки) - «Маршрут по факту»; участок выбран вручную
     * («Сменить») - null, его имя: он показан целиком, без обрезки по плечу (27.11.2026); иначе null - оставить имя участка (как было).
     * Плечо и «по факту» - только при автоматическом определении участка.
     */
    val profileTitle: String?
        get() {
            val l = live ?: return null
            val names = legStopNames()
            // Условия считаются заново (дёшево): чтение legAxisRange отставало на пересчёт - заголовок врал один выбор.
            return when {
                l.section.id.startsWith("virtual:") && l.section !== composedTrack -> l.section.name
                manualId != null -> null
                names.size >= 2 && legLiesOnSection(l.section, names) -> "Плечо: ${names.first()} — ${names.last()}"
                // Без плеча имя автоматически найденного участка не должно выглядеть как
                // сохранённое плечо (например, «СПб через Верево»). Чипы ниже отдельно
                // показывают направления после ближайшей развилки. Выбранный на перегоне участок - исключение:
                // его выбрали по названию, и он показывается под своим именем.
                names.size < 2 -> if (chosenSectionShown(l)) null else "Маршрут по факту"
                else -> null
            }
        }

    /** Показан участок, выбранный на перегоне, где таких несколько, и плеча нет: выбранный показывается целиком, под своим именем. */
    private fun chosenSectionShown(l: LiveProfile): Boolean =
        manualId == null && legStopNames().size < 2 && preferredSectionId != null && l.section.id == preferredSectionId

    val emptyReason: ProfileEmpty?
        get() = when {
            needLogin -> ProfileEmpty.NEED_LOGIN
            choosingSection -> ProfileEmpty.LOADING
            chooseError != null -> ProfileEmpty.LOAD_FAILED
            !loaded -> ProfileEmpty.LOADING
            summaries.isEmpty() && sections.isEmpty() -> ProfileEmpty.NO_SECTIONS
            section == null && !hasFix -> ProfileEmpty.NO_LOCATION
            // Предложение выбора не прячет мини-профиль: на перегоне с несколькими участками ближайший показан
            // как предпросмотр, шторка выбора открывается сама. Пусто — только когда показать нечего.
            section == null && sectionChoice != null -> ProfileEmpty.CHOOSE_SECTION
            section == null && loadingNear -> ProfileEmpty.LOADING
            section == null && offRails == true -> ProfileEmpty.OFF_RAILS
            section == null -> ProfileEmpty.NO_NEARBY
            inventoryUnavailable && !viewingBaseWhileChoosingTrack -> ProfileEmpty.TRACK_UNAVAILABLE
            // Путь уже выбран (по умолчанию за базовым или вручную) — полосу не прячем: чипы 1/2 остаются для смены,
            // «выберите путь» просят, только когда пути действительно нет.
            (unresolvedTrackInside || trackChoiceView?.available == false) && inventoryView?.selected == null &&
                !viewingBaseWhileChoosingTrack -> ProfileEmpty.TRACK_CHOICE
            section?.hasProfile != true -> ProfileEmpty.NO_DATA
            else -> null
        }

    /**
     * Участка на карте нет и по положению он не появится (вне рельсов, положения нет, участков рядом нет или справочник
     * пуст): карта предлагает выбрать участок вручную — шторкой («участок = плечо», §6.9).
     */
    val noSectionShown: Boolean
        get() = emptyReason == ProfileEmpty.NO_LOCATION || emptyReason == ProfileEmpty.OFF_RAILS ||
            emptyReason == ProfileEmpty.NO_NEARBY || emptyReason == ProfileEmpty.NO_SECTIONS

    /** Список участков: сначала с диска (мгновенно, без сети), затем обновление. Оси подгружаются по положению ([ensureNear]). */
    suspend fun load() {
        needLogin = withContext(Dispatchers.IO) {
            calibrations.prepare()
            com.z_company.repository.remote_rest.RemoteRestClient.advisorBearerToken().isNullOrBlank()
        }
        if (needLogin) {
            summaries = emptyList()
            sections = emptyList()
            loaded = true
            return
        }
        summaries = withContext(Dispatchers.Default) { repo.summaries(refresh = false) }
        if (summaries.isNotEmpty()) loaded = true
        refreshSectionVersions()
        loaded = true
        lastFix?.let { ensureNear(it) }
    }

    /** Оси ближних участков (по габариту из списка; старый сервер без габарита - все). Не чаще, чем при сдвиге на 2 км. */
    private fun ensureNear(fix: GeoFix) {
        if (!loaded || loadingNear || needLogin) return
        nearCenter?.let { c ->
            val dLat = (fix.latitude - c.latitude) * com.z_company.domain.track.FlatMetric.M_PER_DEG_LAT
            val dLon = (fix.longitude - c.longitude) * com.z_company.domain.track.FlatMetric.kx(fix.latitude)
            if (dLat * dLat + dLon * dLon < NEAR_RELOAD_M * NEAR_RELOAD_M) return
        }
        if (System.currentTimeMillis() < nearRetryAtMs) return
        loadingNear = true
        // Сбой внутри загрузки (данные, разбор) не оставляет полосу в «Загружаем профили участков…» навсегда - флаг гасится всегда.
        scope.launch {
            try {
                // Сначала то, что уже сохранено на устройстве (мгновенно, без сети), потом - докачка/обновление: при слабой сети профиль
                // появляется сразу из кэша, а не после таймаута запроса.
                val cachedNear = runCatching { withContext(Dispatchers.Default) { repo.sectionsNear(fix.latitude, fix.longitude, cacheOnly = true) } }
                    .getOrDefault(emptyList())
                if (cachedNear.isNotEmpty()) {
                    merge(cachedNear)
                    rebuildAfterNearLoad()
                }
                val found = runCatching { withContext(Dispatchers.Default) {
                    repo.sectionsNear(fix.latitude, fix.longitude, refresh = true)
                } }.getOrDefault(emptyList())
                runCatching { merge(found) }
                // Пусто (сбой сети/сервера или правда нет участков рядом): центр не запоминаем - через 30 с попробуем снова, а не ждём
                // сдвига на 2 км (раньше сбой оставлял профиль пустым до повторного входа в карту).
                if (found.isNotEmpty() || cachedNear.isNotEmpty()) { nearCenter = fix; nearRetryAtMs = 0L }
                else nearRetryAtMs = System.currentTimeMillis() + NEAR_RETRY_MS
            } finally {
                loadingNear = false
                runCatching { rebuildAfterNearLoad() }
            }
        }
    }

    private suspend fun rebuildAfterNearLoad() {
        val fix = lastFix
        if (fix != null && manualId == null && activeTrackChoice == null) {
            val previous = autoId
            autoPick(fix)
            if (autoId != previous) {
                refreshTrackChoice()
                return
            }
        }
        rebuild()
    }

    private var nearRetryAtMs = 0L

    private var projectedStations by mutableStateOf<Pair<SectionProfile, List<com.z_company.domain.track.SectionStation>>?>(null)

    fun stationsOnProfile(section: SectionProfile): List<com.z_company.domain.track.SectionStation> =
        projectedStations?.takeIf { it.first === section }?.second ?: section.stations

    /** Дополняет станции участка станциями плеча, проецируя их на ось вне UI-потока. */
    suspend fun projectLegStations() {
        val section = section ?: return
        val stops = stopPoints
        val stations = withContext(Dispatchers.Default) {
            val extra = stops.mapNotNull { stop ->
                if (section.stations.any { SectionPicker.sameStation(it.name, stop.name) }) return@mapNotNull null
                val hit = section.axis.locator.project(stop.latitude, stop.longitude) ?: return@mapNotNull null
                if (hit.offsetM > LEG_STATION_MAX_OFFSET_M) null
                else com.z_company.domain.track.SectionStation(hit.kmM / 1000.0, stop.name, stop.latitude, stop.longitude)
            }
            (section.stations + extra).sortedBy { it.km }
        }
        projectedStations = section to stations
    }

    /** Сообщение пользователю (например, ограничение не поставлено: километраж неизвестен); показывается диалогом и сбрасывается. */
    var notice by mutableStateOf<RejectNotice?>(null)

    /** Сервер отклонил загрузку профиля по лимиту (429): сообщения «проверьте интернет» были бы неверными. */
    val rateLimited: Boolean get() = repo.rateLimited

    /** Сервер отказал в регистрации ключа (403): профили не придут, «проверьте интернет» было бы неверным. */
    val deviceRejected: Boolean get() = repo.deviceRejected

    private fun merge(list: List<SectionProfile>) {
        if (list.isEmpty()) return
        val ids = list.map { it.id }.toSet()
        sections = sections.filter { it.id !in ids } + list
    }

    private var voiceFixTimeout: Job? = null

    /**
     * Поезд идёт по свежему фиксу; попутно запоминает, с какого времени движение непрерывно (для повтора оборванных фраз).
     * Свежесть - по времени поступления фикса ([receivedAtMs]) и часам телефона, а не по времени самого фикса: его ставит
     * GNSS, это другие часы ([VoiceTriggers.fixIsFresh]).
     */
    private fun trackMovement(fix: GeoFix?, speedKmh: Double?, timeMs: Long, receivedAtMs: Long): Boolean {
        val moving = VoiceTriggers.isMoving(fix != null, speedKmh, receivedAtMs, System.currentTimeMillis())
        movingSinceMs = if (moving) movingSinceMs ?: timeMs else null
        return moving
    }

    /**
     * «Мы стоим уже N минут» по выбранным в «Настройке голоса» порогам (5/20/30): счётчик идёт по свежим фиксам
     * «поезд стоит», движение сбрасывает. Фраза не прерывается следующим фиксом стоянки ([WarningSpeech.acrossStop]).
     */
    private fun announceDwell(fix: GeoFix?, receivedAtMs: Long, moving: Boolean) {
        val v = voice ?: return
        val thresholds = voiceSettings?.dwellMinutes().orEmpty()
        if (thresholds.isEmpty()) {
            dwellAnnouncements.update(com.z_company.domain.track.DwellFix.UNKNOWN, 0L, emptyList())
            return
        }
        val now = System.currentTimeMillis()
        val state = when {
            fix == null || receivedAtMs == 0L || !VoiceTriggers.fixIsFresh(receivedAtMs, now) ->
                com.z_company.domain.track.DwellFix.UNKNOWN
            moving -> com.z_company.domain.track.DwellFix.MOVING
            else -> com.z_company.domain.track.DwellFix.STANDING
        }
        dwellAnnouncements.update(state, receivedAtMs, thresholds).forEach { minutes ->
            v.speak(
                com.z_company.domain.track.WarningSpeech(
                    com.z_company.domain.track.WarnPhrases.dwell(minutes),
                    com.z_company.domain.track.WarningSpeechPriority.ENTER,
                    acrossStop = true,
                )
            )
        }
    }

    /**
     * [timeMs] - время фикса от GNSS (расчёты по оси), [receivedAtMs] - когда фикс поступил по часам телефона (свежесть
     * для озвучки): это разные часы, сравнивать их нельзя ([VoiceTriggers.fixIsFresh]). 0 - фикса восстановлен из кэша.
     */
    suspend fun onFix(fix: GeoFix?, speedKmh: Double?, timeMs: Long, receivedAtMs: Long = System.currentTimeMillis()) {
        voiceFixTimeout?.cancel()
        val moving = trackMovement(fix, speedKmh, timeMs, receivedAtMs)
        announceDwell(fix, receivedAtMs, moving)
        synchronized(brakeTests) {
            train?.let { currentTrain ->
                val now = nowMs()
                val workStartedMs = currentWorkStart(currentTrain.routeId, now) ?: return@let
                if (fix != null && receivedAtMs != 0L && VoiceTriggers.fixIsFresh(receivedAtMs, now)) {
                    brakeTests.observeMotion(MotionSample(timeMs, fix.latitude, fix.longitude, speedKmh, fix.accuracyMeters))
                }
                val records = recordedTrain(currentTrain.routeId, currentTrain.id)?.stations?.map {
                    BrakeTestAnnouncements.StationTimes(
                        it.orderIndex, it.timeArrival, it.timeDeparture, it.stationId, it.stationName.orEmpty(), it.isFinalStation,
                    )
                } ?: currentTrain.stations.map {
                    BrakeTestAnnouncements.StationTimes(it.orderIndex, it.timeArrival, it.timeDeparture, it.id, it.name, it.isFinal)
                }
                brakeTests.observeStationTimes(
                    records, now,
                    passenger = permanentSpeedCategory == com.z_company.domain.track.PermanentSpeedCategory.PASSENGER,
                    workStartedMs = workStartedMs,
                    savedGpsDeparture = { station ->
                        station.arrivalMs?.let {
                            val key = station.departureKey(BrakeTestAnnouncements.Reason.AFTER_DWELL, it)
                            brakeProgressStore?.load(brakeDepartureKey(currentTrain, key))?.departedAtMs
                        }
                    },
                )
            }
        }
        voiceFixTimeout = voice?.let { speaker ->
            if (!moving) {
                // Стоянка, неизвестная скорость или нет свежего фикса.
                speaker.stop(preserveCompletion = true)
                null
            } else if (VoiceTriggers.keepsSpeakingAcrossFixGap(speedKmh)) {
                // На ходу поезд не остановится за время паузы фиксов: начатая фраза договаривается, новые не начинаются.
                null
            } else {
                scope.launch {
                    delay(VoiceTriggers.FIX_TIMEOUT_MS - (System.currentTimeMillis() - receivedAtMs))
                    speaker.stop(preserveCompletion = true)
                }
            }
        }
        lastFix = fix
        // Живой фикс (поступил только что) или точка, восстановленная из прошлой сессии: по прошлой участок на перегоне не выбирается.
        lastFixLive = fix != null && receivedAtMs != 0L
        hasFix = fix != null
        if (fix == null) {
            if (trackPositionSection != null || position != null) {
                trackPositionSection = null
                activeTrackChoice = null
                position = null
                ensureLive()
            }
            return
        }
        ensureNear(fix)
        if (section == null || position?.offRoute == true) checkRails(fix, timeMs) else offRails = false
        if (sections.isEmpty()) return
        ensureGraph()
        if (manualId == null && activeTrackChoice == null) {
            ensureLegSection()
            autoPick(fix)
        }
        val base = trackBase()
        if (base != null && !updateTrackChoice(base, fix)) return
        ensureLive()
        val l = live ?: return
        val p = l.onFixInBackground(timeMs, fix.latitude, fix.longitude, speedKmh, fix.accuracyMeters)
        if (live !== l || lastFix !== fix) return
        position = p.takeUnless { viewingBaseWhileChoosingTrack }
        detectMotionDirection(p)
        if (inventoryUnavailable || viewingBaseWhileChoosingTrack || (base != null && isTrackPreview(base))) return
        refreshAxisRange()
        syncWarnings()
        announceVoiceAlerts(p, trackMovement(fix, speedKmh, timeMs, receivedAtMs), timeMs)
        // Участок выбран автоматически, а мы вне его оси - возможно, поезд уехал на другой участок: подберём заново.
        // Показ выбранного плеча (legHold) этим не подменяется: «вне оси» - норма для плеча вдали от положения.
        if (manualId == null && activeTrackChoice == null && !legHold && p?.offRoute == true) autoPick(fix, force = true)
        updateMeasure(fix, p)
    }

    /**
     * Проверка «на путях ли я» (когда участка рядом нет или мы ушли с его оси): запрос к серверу не чаще раза в 60 с и при сдвиге
     * не меньше 100 м; результат - [offRails]. Положение уходит только в этом запросе и не логируется.
     */
    private fun checkRails(fix: GeoFix, nowMs: Long) {
        val lookup = railLookup ?: return
        val prev = railCheckedFix
        if (prev != null) {
            val dLat = (fix.latitude - prev.latitude) * com.z_company.domain.track.FlatMetric.M_PER_DEG_LAT
            val dLon = (fix.longitude - prev.longitude) * com.z_company.domain.track.FlatMetric.kx(fix.latitude)
            val moved = dLat * dLat + dLon * dLon >= RAIL_RECHECK_M * RAIL_RECHECK_M
            if (!moved && nowMs - railCheckedAtMs < RAIL_RECHECK_MS) return
            if (nowMs - railCheckedAtMs < RAIL_RECHECK_MS) return
        }
        railCheckedAtMs = nowMs
        railCheckedFix = fix
        scope.launch {
            val r = withContext(Dispatchers.Default) {
                runCatching { lookup.nearestAlongRail(fix.latitude, fix.longitude, 500.0, emptyList()) }.getOrNull()
            }
            offRails = when (r) {
                is com.z_company.domain.util.RailLookupResult.NoStation -> if (r.reason == "off_rails") true else false
                is com.z_company.domain.util.RailLookupResult.Found -> false
                else -> null
            }
        }
    }

    /**
     * Пользователь выбрал участок («Сменить» или шторкой на карте) - посмотреть другой: автоподбор отключается,
     * пока не вызван [useAuto]. Это только просмотр: участок показывается целиком - без обрезки по плечу и под своим
     * именем; участок плеча ([legSectionId]) и ДУ-61 поезда остаются на своём участке. Ось незагруженного участка
     * подгружается. Выбранный вручную участок GPS больше не подменяет (14.12.2026) - ни предпросмотром перегона,
     * ни вопросом «несколько участков».
     *
     * [fromPicker] - выбор из шторки: маршрут карты переключается на этот участок даже при показанном плече;
     * внутренние показы (участок выбранного плеча, [followPickedLeg]) маршрут за собой не ведут.
     */
    private var sectionPreferenceKey: String? = null
    private var saveSectionPreference: ((String?) -> Unit)? = null

    fun bindSectionPreference(key: String?, savedId: String?, save: (String?) -> Unit) {
        if (key == sectionPreferenceKey) return
        val hadKey = sectionPreferenceKey != null
        if (hadKey && (manualId != null || choosingSection)) useAuto(rememberChoice = false)
        sectionPreferenceKey = key
        saveSectionPreference = save.takeIf { key != null }
        if (savedId != null) choose(savedId, rememberChoice = false)
    }

    fun choose(id: String, fromPicker: Boolean = true, rememberChoice: Boolean = fromPicker) {
        val saveChoice = saveSectionPreference.takeIf { rememberChoice }
        chooseJob?.cancel()
        chooseError = null
        oldFixPreviewId = null
        sectionChoice = null
        sectionRoutePicked = fromPicker
        sectionSwitchTick++
        val shown = sections.firstOrNull { it.id == id }
        choosingSection = shown == null
        chooseJob = scope.launch(Dispatchers.Main.immediate) {
            val loadedSection = withContext(Dispatchers.Default) {
                if (shown != null) runCatching { repo.cached(id) }.getOrNull() ?: shown
                else runCatching { repo.section(id, refresh = false) }.getOrNull()
            }
            choosingSection = false
            if (loadedSection == null) {
                chooseError = if (repo.deviceRejected) "Не удалось зарегистрировать защищённый ключ устройства: загрузка новых профилей недоступна."
                else if (repo.rateLimited) "Сервер временно ограничил загрузку профилей путей. Повторите через несколько минут."
                else "Не удалось загрузить участок. Проверьте интернет."
            } else {
                replaceProfile(loadedSection)
                applyChoice(id)
                saveChoice?.invoke(id)
            }
        }
    }

    /**
     * Показано плечо — все данные переключаются на него (16.12.2026, по слову владельца: «разницы между участком
     * и плечом быть не должно»): показывается участок плеча, даже дальний от положения (грузится с полноэкранным
     * лоадингом). Опубликованного участка нет — ближний по положению не подставляется: полоса остаётся на профиле
     * по станциям плеча (виртуальный, если соберётся), иначе честно пустая.
     */
    fun followPickedLeg() {
        sectionRoutePicked = false
        val known = legSectionId
        if (known != null) {
            if (manualId != null) useAuto(rememberChoice = false)
            choose(known, fromPicker = false) // тик лоадинга переключения ставит choose()
            return
        }
        // Опубликованного участка нет: сами снимаем ручной показ (без автоподбора - он вернул бы ближний участок)
        // и держим показ за плечом: полоса - профиль по станциям плеча или пустая, положение её не подменяет.
        chooseJob?.cancel()
        choosingSection = false
        chooseError = null
        oldFixPreviewId = null
        sectionSwitchTick++
        manualId = null
        manualReversed = null
        trainFlipped = false
        legHold = true
        scope.launch {
            legSectionJob?.join()
            if (manualId != null || sectionRoutePicked) return@launch
            val resolved = legSectionId
            if (resolved != null) {
                choose(resolved, fromPicker = false)
            } else {
                autoId = null
                live = null
                position = null
                motionReversed = null
                virtualLegKey = null
                rebuild()
                pickLeg()
            }
        }
    }

    /** Показ держится плечом без опубликованного участка: автоподбор по положению не подменяет, пока не выберут участок. */
    internal val legHoldView: Boolean get() = legHold

    private var legHold by mutableStateOf(false)

    val refreshableSectionId: String?
        get() = currentId()?.takeUnless { it.startsWith("virtual:") || needLogin || choosingSection }

    val refreshableProfileId: String?
        get() {
            if (needLogin || choosingSection) return null
            return refreshableSectionId
                ?: virtualLeg?.takeIf { it.profile === trackBase() }?.profile?.id
                ?: partialLegCoverage.takeIf { it.isNotEmpty() }?.let { legStopNames().joinToString("|", prefix = "partial:") }
        }

    val sectionsWithUpdate: Map<String, Long>
        get() {
            val id = refreshableProfileId ?: return emptyMap()
            val versions = when (id) {
                refreshableSectionId -> mapOf(id to (trackBase()?.updatedAt ?: return emptyMap()))
                virtualLeg?.profile?.id -> virtualLeg?.ownerVersions.orEmpty()
                else -> partialLegCoverage.flatMap { it.ownerVersions.entries }.associate { it.toPair() }
            }
            return summaries.mapNotNull { summary ->
                val loaded = versions[summary.id] ?: return@mapNotNull null
                (summary.id to summary.updatedAt).takeIf { summary.updatedAt > loaded }
            }.toMap()
        }

    suspend fun reloadOpenProfile(id: String, updates: Map<String, Long>): Boolean {
        if (refreshableProfileId != id) return true
        if (id == refreshableSectionId) {
            reloadCachedSection(id)
            return true
        }

        val names = legStopNames()
        val previousCoverage = partialLegCoverage
        val displayedLeg = virtualLeg?.takeIf { it.profile === trackBase() }
        val owners = withContext(Dispatchers.Default) { updates.keys.mapNotNull { repo.cached(it) } }
        if (updates.any { (id, version) -> owners.none { it.id == id && (it.updatedAt ?: 0L) >= version } }) return false
        if (refreshableProfileId != id || legStopNames() != names || manualId != null) return true
        merge(owners)
        val built = buildVirtualLeg(names, forceGraphRefresh = true)
        val coverage = if (built == null && displayedLeg == null) {
            withContext(Dispatchers.Default) { repo.routeCoverage(names.map(String::trim)) }
        } else null
        if (refreshableProfileId != id || legStopNames() != names || manualId != null) return true
        if (built != null) {
            if (updates.any { (id, version) -> built.ownerVersions[id]?.let { it < version } == true }) return false
            legPreviewJob?.cancel()
            showVirtualLeg(names.joinToString("|"), built)
            return true
        }
        if (coverage == null || previousCoverage.zip(coverage).any { (old, new) ->
                old.profile != null && new.hasPublishedPath && new.profile == null
            } || coverage.any { span ->
                updates.any { (id, version) -> span.ownerVersions[id]?.let { it < version } == true }
            }) return false

        legPreviewJob?.cancel()
        partialLegPreview = names to coverage
        return true
    }

    suspend fun refreshSectionVersions(force: Boolean = false) {
        if (needLogin) return
        val fresh = withContext(Dispatchers.Default) { repo.summaries(refresh = true, forceRefresh = force) }
        if (fresh.isNotEmpty() || summaries.isEmpty()) summaries = fresh
    }

    suspend fun reloadCachedSection(id: String) {
        val profile = withContext(Dispatchers.Default) { repo.cached(id) } ?: return
        if (!replaceProfile(profile)) return
        val fix = lastFix
        if (fix != null) updateTrackChoice(profile, fix)
        rebuild()
        syncWarnings()
    }

    private fun replaceProfile(profile: SectionProfile): Boolean {
        val previous = trackBase()
        merge(listOf(profile))
        if (previous?.id != profile.id || previous === profile) return false
        composedTrackKey = null
        if (previous.axisHash != profile.axisHash) {
            live = null
            position = null
            motionReversed = null
            resetMotion()
        }
        return true
    }

    private fun applyChoice(id: String) {
        val sameAxis = trackBase()?.id == id
        legHold = false
        manualId = id
        manualReversed = null
        trainFlipped = false
        if (!sameAxis) {
            motionReversed = null
            resetMotion()
        }
        refreshTrackChoice()
    }

    /** Показывается участок, выбранный вручную для просмотра — автоподбор выключен до [useAuto] или выбора плеча. */
    val manualView: Boolean get() = manualId != null

    /**
     * В шторке выбран участок (не плечо, 16.12.2026): маршрут карты строится по этому участку, даже когда показано
     * плечо поезда. Выбор плеча и возврат к автоподбору снимают.
     */
    var sectionRoutePicked by mutableStateOf(false)


    /** Дальний участок подгружается после выбора в шторке: карта показывает блок определения с меняющимися подписями. */
    val loadingSection: Boolean get() = choosingSection

    /**
     * Ручной просмотр участка ВНЕ локации (положение вне его оси, 15.12.2026): участок показан целиком - карта на нём,
     * профиль (полоса и полный экран) - от начала участка, положение поезда не участвует. Живой фикс или возврат
     * к автоподбору вернут обычное поведение.
     */
    val farSectionView: Boolean get() = manualId != null && position?.offRoute == true

    fun useAuto(rememberChoice: Boolean = true) {
        if (rememberChoice) saveSectionPreference?.invoke(null)
        chooseJob?.cancel()
        choosingSection = false
        chooseError = null
        oldFixPreviewId = null
        sectionRoutePicked = false
        legHold = false
        manualId = null
        manualReversed = null
        motionReversed = null
        trainFlipped = false
        resetMotion()
        val fix = lastFix
        if (fix == null) { followLegSection(); refreshTrackChoice(); return }
        scope.launch {
            autoPick(fix, force = true)
            if (manualId == null) refreshTrackChoice()
        }
    }

    /**
     * Расстояние до точки [target] вдоль режимной карты (оси выбранного участка), м: положение на участке определено, а точка лежит
     * на оси (до 500 м) впереди по ходу. Запасной путь, когда линия плеча с сервера не даёт расстояния (положение дальше 50 м от неё, линии нет):
     * по режимной карте станции и положение известны. null - посчитать нельзя или точка позади.
     */
    fun axisDistanceTo(target: com.z_company.domain.util.PlanTarget): Double? {
        val l = live ?: return null
        val p = position?.takeIf { !it.offRoute && it.locked } ?: return null
        val hit = l.section.axis.locator.project(target.latitude, target.longitude) ?: return null
        if (hit.offsetM > com.z_company.domain.track.TrackWarnings.STATION_MAX_OFFSET_M) return null
        // Положение показывается с ручной поправкой по оси, точка - по самой оси.
        val targetKm = (hit.kmM / 1000.0 + l.calibrationKm).coerceIn(0.0, l.lengthKm)
        val d = (l.toView(targetKm) - l.toView(p.kmAxis)) * 1000.0
        return d.takeIf { it > com.z_company.domain.util.ArrivalPlan.ARRIVED_M }
    }

    /**
     * Ограничения скорости впереди по ходу для расчёта прибытия: расстояние от головы поезда, конец зоны продлён на длину поезда
     * (ограничение действует, пока не проследует хвост). Зона позади (хвост прошёл) не попадает в список.
     *
     * Если положение [fix] на линии плеча [line], берутся ограничения ВСЕХ загруженных участков: границы зоны переводятся с оси своего
     * участка в координаты и проецируются на линию плеча, как и станции цели. Иначе (линии нет, вне путей) - запасной путь по оси
     * выбранного участка: только ограничения этого участка.
     */
    fun speedZonesAhead(
        line: List<Pair<Double, Double>>?,
        fix: com.z_company.domain.util.GeoFix?,
    ): SpeedZonesResult {
        val lenM = (trainLengthKm ?: 0.0) * 1000.0
        var reason: String? = when {
            line == null || line.size < 2 -> "линия пути плеча не загружена"
            fix == null -> "положение не определено"
            else -> null
        }
        if (line != null && line.size >= 2 && fix != null) {
            val cum = com.z_company.domain.util.TrainMapRoute.cumulativeM(line)
            val me = com.z_company.domain.util.TrainMapRoute.project(line, cum, fix.latitude, fix.longitude)
            if (me == null || me.offsetM > com.z_company.domain.util.TrainMapRoute.SNAP_TOLERANCE_M) {
                reason = "положение дальше 50 м от рельсового пути"
            } else {
                return SpeedZonesResult(mapWarnings.mapNotNull { (sec, r) ->
                    val v = r.warning.speedKmh?.takeIf { r.warning.type == WarningType.SPEED && it > 0 } ?: return@mapNotNull null
                    val pa = sec.axis.latLonAt(r.fromKm) ?: return@mapNotNull null
                    val pb = sec.axis.latLonAt(r.toKm) ?: return@mapNotNull null
                    val a = com.z_company.domain.util.TrainMapRoute.project(line, cum, pa.first, pa.second) ?: return@mapNotNull null
                    val b = com.z_company.domain.util.TrainMapRoute.project(line, cum, pb.first, pb.second) ?: return@mapNotNull null
                    // Ось участка редкая и местами уходит с путей; зона не на линии плеча - не наша.
                    if (a.offsetM > ZONE_ON_LINE_M || b.offsetM > ZONE_ON_LINE_M) return@mapNotNull null
                    val start = minOf(a.alongM, b.alongM) - me.alongM
                    val end = maxOf(a.alongM, b.alongM) - me.alongM + lenM
                    if (end <= 0) null else com.z_company.domain.util.ArrivalPlan.SpeedZone(start, end, v.toDouble())
                })
            }
        }
        // Запасной путь: ось выбранного участка. Предупреждаем, только если скоростные ограничения вообще есть.
        val hasSpeed = journalEntries.any { it.tracked && warningOf(it).let { w -> w.type == WarningType.SPEED && (w.speedKmh ?: 0) > 0 } }
        val caveat = if (hasSpeed) reason else null
        val l = live ?: return SpeedZonesResult(emptyList(), caveat?.let { noteFor(it, partial = false) })
        val p = position?.takeIf { !it.offRoute && it.locked } ?: return SpeedZonesResult(emptyList(), caveat?.let { noteFor(it, partial = false) })
        val head = l.toView(p.kmAxis)
        return SpeedZonesResult(activeWarnings.mapNotNull { r ->
            val v = r.warning.speedKmh?.takeIf { r.warning.type == WarningType.SPEED && it > 0 } ?: return@mapNotNull null
            val a = l.toView(r.fromKm)
            val b = l.toView(r.toKm)
            val start = (minOf(a, b) - head) * 1000.0
            val end = (maxOf(a, b) - head) * 1000.0 + lenM
            if (end <= 0) null else com.z_company.domain.util.ArrivalPlan.SpeedZone(start, end, v.toDouble())
        }, caveat?.let { noteFor(it, partial = true) })
    }

    private fun noteFor(reason: String, partial: Boolean): String =
        if (partial) "Ограничения учтены не полностью: $reason. Учтены только ограничения выбранного участка профиля, расчёт может быть неточным."
        else "Ограничения скорости не учтены: $reason. Расчёт может быть неточным."

    /** Станции плеча впереди по режимной карте ([axisDistanceTo]) с расстоянием по оси участка. */
    fun axisStopsAhead(stops: List<TrainMapStop>): List<com.z_company.domain.util.ArrivalPlan.StopAhead> =
        stops.mapNotNull { st ->
            val t = com.z_company.domain.util.PlanTarget(st.latitude, st.longitude, st.name.takeIf { it.isNotBlank() })
            axisDistanceTo(t)?.let { com.z_company.domain.util.ArrivalPlan.StopAhead(st, t, it) }
        }

    /** Окно ленты: сзади/спереди по умолчанию, но с запасом на длину поезда со стороны хвоста. */
    fun followWindow(live: LiveProfile, behindKm: Double, aheadKm: Double): ProfileWindow {
        val room = (trainLengthKm ?: 0.0) + 0.15
        return if (trainFlipped) live.window(behindKm, maxOf(aheadKm, room)) else live.window(maxOf(behindKm, room), aheadKm)
    }

    /**
     * Мини-профиль: поезд целиком у ближнего к хвосту края ленты, остальная ширина - профиль впереди по ходу
     * (при развороте хвост справа от головы - запас справа, впереди слева).
     */
    fun stripWindow(live: LiveProfile, widthKm: Double): ProfileWindow {
        // Просмотр участка вне локации: данные с начала участка, окно не привязано к положению.
        if (farSectionView) return live.windowFrom(widthKm)
        val tailSide = ((trainLengthKm ?: 0.0) + 0.15).coerceIn(0.3, widthKm / 2)
        return if (trainFlipped) live.window(widthKm - tailSide, tailSide) else live.window(tailSide, widthKm - tailSide)
    }

    fun toggleDirection() {
        // Вид зеркалится сам (reversed): поезд идёт к +x вида, хвост слева - переворачивать хвост ещё раз нельзя (он вернётся на прежнюю сторону оси).
        val target = !(manualReversed ?: reversed)
        val base = trackBase()
        val fix = lastFix
        if (base != null && isTrackPreview(base)) {
            manualReversed = target
            activeTrackChoice = activeTrackChoice?.copy(reversed = target)
            rebuild()
            return
        }
        if (base != null && fix != null && inventoryView?.sharedProfile == true && activeTrackChoice == null) {
            manualReversed = target
            scope.launch { if (updateTrackChoice(base, fix)) rebuild() }
            return
        }
        val selected = inventoryView?.selected
        if (base != null && selected != null) inventoryManual = base.id to selected
        manualReversed = target
        activeTrackChoice = activeTrackChoice?.copy(reversed = target)
        rebuild()
    }

    /** Направление по чётности: выбор пользователя («Чётное»/«Нечётное»), поверх плеча и движения. */
    fun chooseParity(target: TravelParity) {
        val s = section ?: return
        val dir = SignalRules.axisDir(s.signals, signalsKm, target, s.signalDirections) ?: return
        val wantReversed = dir < 0
        manualReversed = wantReversed
        refreshTrackChoice()
    }

    /** Вернуть автоматическое направление (по плечу поезда, а без плеча - по движению). */
    fun useAutoDirection() {
        if (manualReversed == null) return
        manualReversed = null
        motionReversed = null
        resetMotion()
        refreshTrackChoice()
    }

    /** Начальное положение 1П/2П: местная чётность движения, затем чётность номера поезда. */
    val defaultSignalTrack: SignalTrack
        get() = parity?.track ?: SignalRules.parityOfTrainNumber(train?.number)?.track ?: SignalTrack.ODD

    /** На обычной двухпутной линии 1-й путь несёт нечётные (Н), 2-й — чётные (Ч) светофоры. */
    private fun signalTrackForSelectedPath(): SignalTrack? = when (inventoryView?.selected?.trim()) {
        "1" -> SignalTrack.ODD
        "2" -> SignalTrack.EVEN
        else -> null
    }

    private val usesManualSignalTrack: Boolean
        get() = inventoryManual?.let { (sectionId, track) ->
            sectionId == trackBase()?.id && track == inventoryView?.selected
        } == true

    /** Литер по ручному выбору пути, настройке ленты или автоматическому определению. */
    val signalTrack: SignalTrack
        get() {
            val selected = signalTrackForSelectedPath()
            val configured = section?.let { SignalRules.configuredDirection(it.signalDirections, signalsKm) }
            return if (configured != null && !usesManualSignalTrack) defaultSignalTrack else selected ?: defaultSignalTrack
        }

    /**
     * Список для выбора: сверху участки плеча поезда, затем по расстоянию до положения (до оси - если ось загружена, иначе до
     * габарита), без положения - по названию; [query] - по названию и станциям (станции - у загруженных).
     */
    suspend fun rows(query: String): List<SectionRow> {
        val fix = lastFix
        val summaries = summaries
        val sections = sections
        val stops = stopNames
        return withContext(Dispatchers.Default) {
            val q = query.trim().lowercase().replace('ё', 'е')
            val loadedById = sections.associateBy { it.id }
            fun n(t: String) = t.lowercase().replace('ё', 'е')
            summaries
                .filter { sum ->
                    q.isEmpty() || n(sum.name).contains(q) || n(sum.fromStation).contains(q) || n(sum.toStation).contains(q) ||
                        loadedById[sum.id]?.stations?.any { n(it.name).contains(q) } == true
                }
                .map { sum ->
                    val loadedSection = loadedById[sum.id]
                    val dist = when {
                        fix == null -> null
                        loadedSection != null -> SectionPicker.nearest(listOf(loadedSection.axis), fix.latitude, fix.longitude, maxDistanceM = Double.MAX_VALUE / 4, limit = 1).firstOrNull()?.distanceM
                        else -> sum.box?.distanceM(fix.latitude, fix.longitude)
                    }
                    val fits = loadedSection?.let { if (stops.size < 2) null else legLiesOnSection(it, stops) } ?: legGuess(sum, stops)
                    SectionRow(sum, dist, fits)
                }
                .sortedWith(
                    compareBy<SectionRow> { if (it.fitsLeg == true) 0 else 1 }
                        .thenBy { it.distanceM ?: Double.MAX_VALUE }
                        .thenBy { it.summary.name },
                )
        }
    }

    /** Участок ещё не загружен: плечо угадываем по названию (в нём обе крайние станции плеча); null - плеча нет или не видно. */
    private fun legGuess(sum: SectionSummary, stopNames: List<String>): Boolean? {
        if (stopNames.size < 2) return null
        val text = "${sum.name} ${sum.fromStation} ${sum.toStation}"
        return if (SectionPicker.mentions(text, stopNames.first()) && SectionPicker.mentions(text, stopNames.last())) true else null
    }

    private var legLoadKey: String? = null

    /** Первый подходящий плечу участок из уже загруженных (запасной путь, когда участок плеча определить не удалось). */
    private fun firstLoadedLegSection(): String? {
        val names = legStopNames()
        return if (names.size < 2) null else LegMatch.sections(sections, names).firstOrNull()?.id
    }

    /** Участок плеча ещё определяется (или уже определён, но не загружен): первым подходящим из загруженных его не подменяем. */
    private fun legSectionPending(): Boolean =
        trainLeg()?.let { legSectionKey == it.key && !legSectionFailed } == true

    /**
     * Участок плеча: один и тот же для профиля, всех экранов ДУ-61 и озвучки ([LegSectionResolver]). Считается на плечо
     * и заново, когда обновился список участков, - самым свежим мог стать другой участок; дёшево, всё уже на телефоне.
     * После неудачи (нет сети и ничего не сохранено) - повтор не раньше чем через 30 с.
     */
    fun ensureLegSection() {
        if (!loaded || needLogin) return
        val leg = trainLeg()
        if (leg == null) {
            legSectionId = null
            legSectionKey = null
            legSectionSummaries = null
            return
        }
        val sameLeg = legSectionKey == leg.key
        if (sameLeg && legSectionSummaries === summaries && (!legSectionFailed || nowMs() < legSectionRetryAtMs)) return
        if (!sameLeg) legSectionId = null
        legSectionKey = leg.key
        legSectionSummaries = summaries
        legSectionFailed = false
        val attempt = ++legSectionAttempt
        legSectionJob = scope.launch {
            val found = legSections?.let { runCatching { it.section(leg) }.getOrNull() }
            // Пока считали, плечо сменилось или началась более новая попытка - результат неактуален.
            if (legSectionKey != leg.key || attempt != legSectionAttempt) return@launch
            legSectionFailed = found == null
            legSectionRetryAtMs = nowMs() + NEAR_RETRY_MS
            // Пересчёт по новому списку ничего не дал - прежний участок плеча остаётся, пока не найдётся другой.
            val next = found?.id ?: legSectionId.takeIf { sameLeg }
            val changed = next != legSectionId
            if (found != null) merge(listOf(found))
            legSectionId = next
            if (changed) followLegSection()
        }
    }

    /** Участок плеча определился (или не определился): профиль следует ему, пока участок не выбран вручную. */
    private fun followLegSection() {
        if (manualId != null) return
        val id = legSectionId
        // Показ держится выбранным плечом (legHold): участок плеча подставляем сами - автоподбор по положению
        // вернул бы ближний участок и погасил показ плеча.
        if (legHold) {
            if (id != null && autoId != id && sections.any { it.id == id }) {
                autoId = id
                motionReversed = null
                resetMotion()
                rebuild()
            }
            return
        }
        val fix = lastFix
        if (fix == null) {
            // Положения нет: профиль плеча - профиль участка плеча, обрезанный показом по плечу.
            if (id != null && autoId != id && sections.any { it.id == id }) {
                autoId = id
                motionReversed = null
                resetMotion()
            } else pickLeg()
            rebuild()
            return
        }
        scope.launch {
            autoPick(fix, force = true)
            if (manualId == null) refreshTrackChoice()
        }
    }

    /**
     * Плечо известно, а положения на участке нет (вне путей, GPS ещё не поймал): участки подгружаются у станций плеча и берётся тот,
     * что подходит плечу, - профиль показывается сразу. Один раз на набор станций плеча.
     */
    fun ensureLeg() {
        if (!loaded || needLogin || manualId != null) return
        val names = legStopNames()
        if (names.size < 2) return
        // Участок плеча нужен и когда положение уже выбрало участок: на него кладутся ДУ-61 (restrictionSection).
        ensureLegSection()
        // Положение уже выбрало участок (поезд на ходу) - локация главнее плеча: оставляем её выбор,
        // даже если участок не по плечу (плашка «не совпадает с плечом», ручное «Сменить»). Плечо
        // (в т.ч. виртуальное через граф) нужно, когда положения на участке нет или GPS ещё не поймал.
        if (live != null) return
        ensureGraph()
        val key = names.joinToString(",")
        if (key == legLoadKey) { pickLeg(); return }
        legLoadKey = key
        scope.launch {
            // Сначала участки у начала плеча; у конца - только если подходящего плечу участка так и не нашлось.
            // Плечо без геоданных (нет координат станций) собирается по именам через граф без этих загрузок.
            for (p in listOfNotNull(stopPoints.firstOrNull(), stopPoints.lastOrNull())) {
                val found = runCatching { withContext(Dispatchers.Default) { repo.sectionsNear(p.latitude, p.longitude) } }.getOrDefault(emptyList())
                merge(found)
                pickLeg()
                if (live != null) break
            }
            if (live == null) pickLeg()
        }
    }

    private fun pickLeg() {
        val names = legStopNames()
        if (manualId != null || live != null || names.size < 2) return
        // Участок плеча - когда определён; пока определяется, первый подходящий из загруженных не подставляем
        // (иначе профиль и ДУ-61 расходятся по участкам).
        legSectionId?.let { id ->
            if (sections.any { it.id == id }) {
                autoId = id
                rebuild()
                return
            }
        }
        if (legSectionPending()) return
        val id = firstLoadedLegSection()
        if (id != null) {
            autoId = id
            rebuild()
            return
        }
        // Плечо не помещается в один участок - собрать виртуальный из графа стыков (развилки, «профиль по факту»).
        val key = names.joinToString("|")
        if (key == virtualLegKey) return
        if (legPreviewAttempt == names && (legPreviewJob?.isActive == true || nowMs() < legPreviewRetryAtMs)) return
        legPreviewJob?.cancel()
        legPreviewAttempt = names.toList()
        legPreviewRetryAtMs = nowMs() + NEAR_RETRY_MS
        legPreviewJob = scope.launch {
            val v = try {
                buildVirtualLeg(names)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (manualId != null || live != null || names != legStopNames()) return@launch
            if (v == null) {
                // Частичный профиль: весь путь по графу не нашёлся, но непрерывная часть линии плеча лежит на оси
                // одного участка (первая часть «красноярск — дивногорск» - голова «Красноярск — Уяр — Иланская») -
                // из этого диапазона собирается виртуальный профиль (16.12.2026, по слову владельца).
                val partial = try {
                    buildPartialVirtualLeg(names, stopPoints)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (partial != null) {
                    if (manualId == null && live == null && names == legStopNames()) showVirtualLeg(key, partial)
                    return@launch
                }
                val coverage = withContext(Dispatchers.Default) { repo.routeCoverage(names.map(String::trim)) }
                if (coverage != null && manualId == null && live == null && names == legStopNames()) {
                    partialLegPreview = names to coverage
                }
                return@launch
            }
            showVirtualLeg(key, v)
        }
    }

    /** Сколько участков можно скачать для частичного профиля плеча за прогон. */
    private val PARTIAL_LEG_MAX_LOADS = 4

    /**
     * Частичный виртуальный профиль плеча: на весь путь графа не нашлось, но части линии плеча лежат на осях участков
     * справочника - [PartialLegProfile] собирает профиль на всю длину плеча: покрытое - данные участков, остальное -
     * серые зоны. Кандидаты - участки с профилем, чей габарит накрывает хотя бы одну станцию плеча. null - покрытой
     * части нет (меньше двух станций плеча подряд нигде).
     */
    private suspend fun buildPartialVirtualLeg(
        names: List<String>,
        stops: List<com.z_company.domain.util.TrainMapStop>,
    ): VirtualLeg? {
        if (stops.size < 2 || repo.deviceRejected || repo.rateLimited) return null
        val summaries = runCatching { repo.summaries(refresh = false) }.getOrNull().orEmpty()
            .ifEmpty { runCatching { repo.summaries() }.getOrNull().orEmpty() }
            .filter { it.hasProfile }
        val byBox = summaries.filter { s ->
            s.box?.let { b -> stops.any { b.distanceM(it.latitude, it.longitude) <= com.z_company.domain.track.LegSection.BOX_MARGIN_M } } == true
        }
        if (byBox.isEmpty()) return null
        val leg = com.z_company.domain.track.TrainLeg(
            names.firstOrNull().orEmpty(), names.lastOrNull().orEmpty(),
            stops.map { com.z_company.domain.util.TrainMapStop(it.name, it.latitude, it.longitude) },
        )
        return withContext(Dispatchers.Default) {
            val owners = ArrayList<com.z_company.domain.track.SectionProfile>()
            var loads = 0
            for (s in com.z_company.domain.track.LegSection.freshestFirst(byBox)) {
                if (repo.deviceRejected || repo.rateLimited) break
                val section = runCatching { repo.cached(s.id) }.getOrNull()
                    ?: (if (loads < PARTIAL_LEG_MAX_LOADS) {
                        loads++
                        runCatching { repo.section(s.id, refresh = false) }.getOrNull()
                    } else null)
                    ?: continue
                if (com.z_company.domain.track.LegSection.coverageRuns(section, leg).isNotEmpty()) {
                    owners += section
                }
            }
            if (owners.isEmpty()) return@withContext null
            val profile = com.z_company.domain.track.PartialLegProfile.compose(
                leg, owners, name = "Плечо: ${names.firstOrNull()} — ${names.lastOrNull()}",
            ) ?: return@withContext null
            VirtualLeg(profile, owners.associate { it.id to (it.updatedAt ?: 0L) })
        }
    }

    /** Владельцев рёбер докачиваем по одному, пока плечо не находится: не больше [VIRTUAL_LEG_MAX_LOADS] за прогон. */
    private val VIRTUAL_LEG_MAX_LOADS = 8

    private fun showVirtualLeg(key: String, leg: VirtualLeg) {
        val previous = trackBase()
        partialLegPreview = null
        virtualLegKey = key
        virtualLeg = leg
        virtualSection = leg.profile
        autoId = leg.profile.id
        composedTrackKey = null
        if (previous?.id == leg.profile.id && previous.axis.points != leg.profile.axis.points) {
            live = null
            position = null
            motionReversed = null
            resetMotion()
        }
        rebuild()
        syncWarnings()
    }

    private suspend fun buildVirtualLeg(names: List<String>, forceGraphRefresh: Boolean = false): VirtualLeg? {
        // Capture Compose-backed state on the caller (UI) dispatcher; graph search and
        // station-name matching can scan many edges and must not block the main thread.
        val loadedSections = sections
        return withContext(Dispatchers.Default) {
            buildVirtualLegOnBackground(names, loadedSections, forceGraphRefresh)
        }
    }

    private suspend fun buildVirtualLegOnBackground(
        names: List<String>,
        loadedSections: List<SectionProfile>,
        forceGraphRefresh: Boolean,
    ): VirtualLeg? {
        if (names.size < 2) return null
        val graph = repo.graph(forceRefresh = forceGraphRefresh) ?: return null
        val byId = HashMap<String, SectionProfile>(loadedSections.associateBy { it.id })
        fun path(): List<EdgeTraversal>? = GraphLeg.pathForStops(graph, byId, names.first(), names.last())
        var found = path()
        if (found == null) {
            // Станции плеча - на осях незагруженных владельцев: серверный поиск пути по всем участкам.
            found = runCatching { repo.graphPath(names.first(), names.last()) }.getOrNull()
        }
        if (found == null) {
            // Офлайн или станции на незагруженных владельцах: сначала всё, что уже лежит на диске
            // (без сети и без лимитов), путь ищем по ним, и только потом докачиваем по одному.
            for (sid in graph.edges.map { it.sectionId }.distinct()) {
                val s = runCatching { repo.cached(sid) }.getOrNull() ?: continue
                byId[s.id] = s
            }
            found = path()
        }
        if (found == null) {
            // Старый сервер или частичный кэш: докачиваем владельцев рёбер по одному, пока путь не находится.
            var loads = 0
            for (e in graph.edges) {
                if (byId.containsKey(e.sectionId) || loads >= VIRTUAL_LEG_MAX_LOADS) continue
                val s = runCatching { repo.section(e.sectionId, refresh = false) }.getOrNull() ?: continue
                byId[s.id] = s
                loads++
                found = path()
                if (found != null) break
            }
        }
        val p = found ?: return null
        for (t in p) {
            if (!byId.containsKey(t.edge.sectionId)) {
                val owner = runCatching { repo.section(t.edge.sectionId, refresh = false) }.getOrNull() ?: return null
                byId[owner.id] = owner
            }
        }
        val profile = VirtualSection.compose(p, byId, name = "Плечо: ${names.first()} — ${names.last()}") ?: return null
        val versions = p.associate { it.edge.sectionId to (byId.getValue(it.edge.sectionId).updatedAt ?: 0L) }
        return VirtualLeg(profile, versions)
    }

    private var legPrefetchKey: String? = null
    private var restrictionLoadKey: String? = null
    private val LEG_PREFETCH_MAX_POINTS = 16

    /** Загружает профиль выбранного плеча независимо от того, какой участок GPS показывает на карте. */
    fun ensureRestrictionLeg() {
        if (!loaded || needLogin) return
        ensureLegSection()
        if (restrictionSection() != null) return
        // Пока участок плеча определяется, ограничения не подцепляются к первому попавшемуся участку.
        if (legSectionPending()) return
        val names = restrictionLegNames()
        if (names.size < 2) return
        val from = stopPoints.firstOrNull { com.z_company.domain.track.SectionPicker.sameStation(it.name, names.first()) }
        val to = stopPoints.firstOrNull { com.z_company.domain.track.SectionPicker.sameStation(it.name, names.last()) }
        if (from == null || to == null) return
        val key = "${names.first()}|${names.last()}|${from.latitude},${from.longitude}|${to.latitude},${to.longitude}"
        if (key == restrictionLoadKey) return
        restrictionLoadKey = key
        scope.launch {
            for (p in listOf(from, to)) {
                if (repo.deviceRejected || repo.rateLimited) break
                val cached = runCatching { withContext(Dispatchers.Default) {
                    repo.sectionsNear(p.latitude, p.longitude, cacheOnly = true)
                } }.getOrDefault(emptyList())
                merge(cached)
                val found = runCatching { withContext(Dispatchers.Default) {
                    repo.sectionsNear(p.latitude, p.longitude)
                } }.getOrDefault(emptyList())
                merge(found)
                if (restrictionSection() != null) break
            }
            refreshJournal()
        }
    }

    /**
     * Заранее кэширует участки вдоль плеча (точки по ходу каждые 25 км): пока интернет есть, профили ложатся на диск,
     * и в мёртвой зоне карта показывает профиль из кэша. Один прогон на плечо, фоном.
     */
    fun prefetchLeg() {
        if (!loaded || needLogin || stopPoints.size < 2) return
        val key = stopPoints.joinToString(",") { it.name }
        if (key == legPrefetchKey) return
        legPrefetchKey = key
        scope.launch {
            val stops = stopPoints
            val corridor = withContext(Dispatchers.Default) { legCorridor(stops).take(LEG_PREFETCH_MAX_POINTS) }
            for (p in corridor) {
                // Отказ устройства/лимит сервера - дальше качать бессмысленно: остановка, а не серия заведомо неудачных запросов.
                if (repo.deviceRejected || repo.rateLimited) break
                val found = runCatching {
                    withContext(Dispatchers.Default) { repo.sectionsNear(p.latitude, p.longitude) }
                }.getOrDefault(emptyList())
                if (found.isNotEmpty()) {
                    merge(found)
                    rebuild()
                }
            }
        }
    }

    private var lastAutoPickSections: List<SectionProfile>? = null

    /** Участки рядом с точкой (по возрастанию расстояния до оси) и те из них, где обе крайние станции [names] плеча есть по названию. */
    private fun nearSections(fix: GeoFix, available: List<SectionProfile>, names: List<String>): Pair<List<LocatedSection>, Set<String>> {
        val ownedAxes = available.flatMap { section ->
            (listOf(section.axis) + section.trackDivergences.flatMap { d -> d.tracks.values.map { it.profile.axis } })
                .map { it to section }
        }
        val byAxisId = ownedAxes.associateBy { it.first.sectionId }
        val nearest = SectionPicker.nearest(ownedAxes.map { it.first }, fix.latitude, fix.longitude,
            limit = ownedAxes.size.coerceAtLeast(1))
            .mapNotNull { match ->
                val (axis, owner) = byAxisId[match.sectionId] ?: return@mapNotNull null
                LocatedSection(match.copy(sectionId = owner.id), axis, owner.updatedAt, owner.hasProfile)
            }.distinctBy { it.match.sectionId }
        val nearestIds = nearest.mapTo(hashSetOf()) { it.match.sectionId }
        val ids = LegMatch.sections(available.filter { it.id in nearestIds }, names).map { it.id }.toSet()
        return nearest to ids
    }

    private suspend fun autoPick(fix: GeoFix, force: Boolean = false) {
        // Превью выбранной ветки держим до входа на неё - GPS-подбор его не подменяет.
        if (branchPreview != null) return
        // Показ держится плечом без участка ([followPickedLeg]): автоподбор не подменяет; найденный участок плеча
        // применяет [followLegSection] с force.
        if (legHold && !force) return
        // Предпросмотр по старой точке - не решение: первый живой фикс пересматривает подбор (и может спросить шторкой).
        if (!force && autoId != null && autoId != oldFixPreviewId && live?.position?.offRoute != true && sections === lastAutoPickSections) return
        // Участок плеча ещё определяется (по кэшу - миллисекунды): подождём его недолго, иначе под плечо попадает
        // первый попавшийся участок с общей осью - без путей и разметки участка плеча.
        legSectionJob?.takeIf { it.isActive && legSectionPending() }?.let { withTimeoutOrNull(LEG_SECTION_WAIT_MS) { it.join() } }
        val names = legStopNames()
        val available = sections
        val (near, legIds) = withContext(Dispatchers.Default) { nearSections(fix, available, names) }
        if (manualId != null || branchPreview != null || lastFix !== fix || sections !== available) return
        lastAutoPickSections = available
        // Вне оси держимся за плечо или виртуальный участок.
        if (near.isEmpty()) { sectionChoice = null; oldFixPreviewId = null; autoId = legSectionId ?: firstLoadedLegSection() ?: virtualSection?.id ?: autoId; return }
        // Карта без поезда: участок, выбранный вместе с показанным плечом, важнее правила о самом свежем участке плеча.
        val legSection = if (chosenSectionHoldsLeg && preferredSectionId in legIds) preferredSectionId else legSectionId
        var asked: List<LocatedSection>? = null
        // Без плеча (нет ни поезда с плечом, ни самого поезда) участок на перегоне с разными участками карта не выбирает сама.
        // «По факту» выбрано владельцем (17.12.2026): вопросов нет — ближайший участок подставляется молча.
        val asking = askSectionChoice && !factPreferred && names.size < 2
        // По точке из прошлой сессии выбранный участок не подставляется и выбор не предлагается - решит первый живой фикс.
        val byOldFix = asking && !lastFixLive
        if (byOldFix && factChoiceForFix(near, preferredSectionId, autoId, oldFix = true) == null) {
            // …но полоса не ждёт живого фикса в «Загружаем профили участков…» (карта поезда из раздела «Поезд», 15.12.2026):
            // сразу показываем предпросмотр - выбранный раньше на этом перегоне участок, иначе ближайший. Живой фикс
            // пересмотрит ([oldFixPreviewId] не даёт предпросмотру считаться решением) и при необходимости спросит шторкой.
            val preview = oldFixPreviewSection(near, preferredSectionId)
            if (preview != null && autoId != preview) { autoId = preview; motionReversed = null; resetMotion() }
            oldFixPreviewId = preview
            return
        }
        val chosen = pickNearSection(near, legIds, legSection, autoId, selectedBranchSectionId,
            keepCurrentTrack = inventoryManual?.let { it.first == autoId } == true,
            preferredId = preferredSectionId.takeUnless { byOldFix }, ask = asking, onAsk = { asked = it })
        if (asked != null) {
            sectionChoice = asked.map { a ->
                val s = available.firstOrNull { it.id == a.match.sectionId }
                SectionChoice(a.match.sectionId, s?.name.orEmpty(), s?.lengthKm)
            }
            // Мини-профиль не прячем (14.12.2026): ближайший участок перегона показывается как предпросмотр,
            // а выбор предлагается шторкой — она открывается сама; сообщение вместо профиля больше не появляется.
            val preview = asked.first().match.sectionId
            oldFixPreviewId = null
            if (autoId != preview) { autoId = preview; motionReversed = null; resetMotion() }
            return
        }
        sectionChoice = null
        if (chosen == null) return
        oldFixPreviewId = null
        if (chosen.sectionId != autoId) { autoId = chosen.sectionId; motionReversed = null; resetMotion() }
    }

    /**
     * Пользователь выбрал участок на перегоне, где таких несколько (без плеча): показать и запомнить ([preferredSectionId]).
     * Когда поезд с него уедет, подбор «по факту» продолжается сам. Дальний участок справочника (ось не загружена,
     * выбрали вручную из шторки) подгружается и показывается так же.
     */
    fun chooseSection(id: String) {
        preferredSectionId = id
        sectionChoice = null
        sectionSwitchTick++
        if (sections.none { it.id == id }) {
            choosingSection = true
            chooseJob = scope.launch {
                val loaded = withContext(Dispatchers.Default) {
                    runCatching { repo.section(id, refresh = false) }.getOrNull()
                }
                choosingSection = false
                if (loaded == null) {
                    chooseError = if (repo.rateLimited) "Сервер временно ограничил загрузку профилей путей. Повторите через несколько минут."
                    else "Не удалось загрузить участок. Проверьте интернет."
                } else if (preferredSectionId == id) {
                    merge(listOf(loaded))
                    autoId = id
                    motionReversed = null
                    resetMotion()
                    refreshTrackChoice()
                }
            }
            return
        }
        autoId = id
        motionReversed = null
        resetMotion()
        refreshTrackChoice()
    }

    /** Участки перегона, где находится поезд (с общей осью под ним), для списка выбора на карте. */
    suspend fun sectionsAtPosition(): List<Pair<SectionChoice, SectionProfile>> {
        val fix = lastFix ?: return emptyList()
        val available = sections
        val (near, _) = withContext(Dispatchers.Default) { nearSections(fix, available, emptyList()) }
        val atStretch = sectionsAtStretch(near).mapNotNull { located ->
            available.firstOrNull { it.id == located.match.sectionId }
                ?.let { SectionChoice(it.id, it.name, it.lengthKm) to it }
        }
        // По названию: у участков перегона общая ось, и «ближайший» меняется от фикса к фиксу на сантиметры.
        return sectionsByName(atStretch) { it.first.name }
    }

    private fun currentId(): String? = manualId ?: autoId

    private fun knownDirection(section: SectionProfile): Boolean? =
        manualReversed ?: legReversed(section, legStopNames()) ?: directionByStops(section)
            ?: directionByGoal(section) ?: motionReversed ?: sectionAsRouteDirection()

    /**
     * Без своего участка (плеча) показанный участок сам — маршрут карты («участок = плечо», §6.9): станции и ETA
     * показываются в порядке оси, и путь выбирается по этому же направлению — чёт/нечёт по росту километража
     * ([parityByKmMarks]): «в Будогощь — чётное» даёт путь 2 без ожидания движения. Движение, когда появится,
     * скорректирует ([motionReversed] стоит раньше в цепочке). С плечом направление не угадываем — его дают плечо
     * или движение.
     */
    private fun sectionAsRouteDirection(): Boolean? = if (legStopNames().size < 2) false else null

    /**
     * Направление по станциям плеча на оси показанного участка ([LegMatch.reversedByStops]): крайние станции плеча могут
     * быть вне участка (плечо через несколько участков — тогда [legReversed] null), а промежуточные на нём: их порядок
     * и задаёт направление.
     */
    private fun directionByStops(section: SectionProfile): Boolean? {
        if (stopPoints.size < 2) return null
        return LegMatch.reversedByStops(section, stopPoints.map { it.name to (it.latitude to it.longitude) })
    }

    /**
     * Направление по цели ([LegMatch.directionByGoal]): станция прибытия плеча против касательной оси в текущей позиции —
     * работает и когда плечо идёт через несколько участков и его концы не оба на оси показанного (тогда [legReversed] — null),
     * и когда поезд стоит (движение направления ещё не дало).
     */
    private fun directionByGoal(section: SectionProfile): Boolean? {
        val names = legStopNames()
        if (names.size < 2) return null
        return LegMatch.directionByGoal(section, live?.position?.kmAxis, legEndPoint(names.last()))
    }

    private fun reversedNow(section: SectionProfile): Boolean = knownDirection(section) ?: false

    /** При ручном просмотре основная ось остаётся доступной до выбора пути. */
    val viewingBaseWhileChoosingTrack: Boolean
        get() = manualId != null && (unresolvedTrackInside ||
            (inventoryUnavailable && inventoryView?.selected == null) ||
            (trackChoiceView?.available == false && trackChoiceView?.selectedId == null))

    private fun previewParity(base: SectionProfile, km: Double, reversed: Boolean): TrainParity? =
        restrictionDirectionParity(base, km, reversed) ?: restrictionTrainParity(train?.number)

    private fun updateTrackPreview(base: SectionProfile, reversed: Boolean) {
        unresolvedTrackInside = false
        val ranges = if (reversed) base.trackRanges.asReversed() else base.trackRanges
        val range = ranges.firstOrNull { it.labels.size > 1 } ?: ranges.firstOrNull()
        val divergences = if (reversed) base.trackDivergences.asReversed() else base.trackDivergences
        val divergence = divergences.firstOrNull { base.inventoryFor(it) == range }
        val manual = inventoryManual?.takeIf { it.first == base.id }?.second
        inventoryUnavailable = false
        inventoryView = range?.let {
            val parity = previewParity(base, if (reversed) it.toKm else it.fromKm, reversed)
            val configured = divergence?.let { d -> defaultPreviewChoice(base, d, reversed)?.label }
            val manualInRange = manual?.takeIf { label -> label in it.labels }
            val selected = resolveTrackInventory(it, reversed, parity,
                manualInRange ?: configured?.takeIf { label -> label in it.labels },
                directionKnown = true)
            val hasRoute = divergence?.tracks?.values?.any { route -> route.label == selected.selected } == true
            val available = selected.profileAvailable(hasRoute)
            inventoryUnavailable = manualInRange != null && !available
            val label = if (available || inventoryUnavailable) selected.selected else it.baseTrack
            InventoryView(it.labels, label, it.baseTrack, it.sharedProfile, it)
        }
        trackChoiceView = divergence?.let {
            val parity = previewParity(base, (it.fromKm + it.toKm) / 2, reversed)
            val rules = base.trackChoiceRules(it, reversed)
            val selected = activeTrackChoice?.takeIf { choice -> choice.divergenceId == it.id }?.trackId
                ?: rules.select(parity)?.id
            TrackChoiceView(it.id, 0.0, rules.available(parity), selected, true)
        }
    }

    private fun defaultPreviewChoice(base: SectionProfile, divergence: SectionTrackDivergence, reversed: Boolean): TrackChoice? {
        val parity = previewParity(base, (divergence.fromKm + divergence.toKm) / 2, reversed)
        val rules = base.trackChoiceRules(divergence, reversed)
        return rules.select(parity) ?: base.inventoryFor(divergence)?.let { range ->
            val label = resolveTrackInventory(range, reversed, parity, directionKnown = true).selected
            rules.available(parity).firstOrNull { it.label == label }
        }
    }

    private fun ensureLive() {
        val id = currentId() ?: run { live = null; position = null; return }
        val base = sections.firstOrNull { it.id == id }
            ?: virtualSection?.takeIf { it.id == id }
            ?: run { live = null; position = null; return }
        val rev = reversedNow(base)
        val preview = isTrackPreview(base)
        if (preview) updateTrackPreview(base, rev)
        val viewingBase = viewingBaseWhileChoosingTrack
        if (viewingBase) position = null
        val choice = activeTrackChoice?.takeIf { it.sectionId == id && it.reversed == rev }
        val route = choice?.let { c -> base.trackDivergences.firstOrNull { it.id == c.divergenceId }?.tracks?.get(c.trackId) }
        val selected = inventoryView?.selected
        val directionKnown = knownDirection(base) != null
        val manualLabel = inventoryManual?.takeIf { it.first == base.id }?.second
        val selectedRoutes = base.trackDivergences.takeUnless { viewingBase }.orEmpty().mapNotNull { divergence ->
            val manualInZone = manualLabel?.takeIf { label ->
                label in base.inventoryFor(divergence)?.labels.orEmpty() ||
                    divergence.tracks.values.any { it.label == label }
            }
            val preferred = if (directionKnown) divergence.directionPreferredRoute(rev) else null
            when {
                choice?.divergenceId == divergence.id && route != null -> route
                manualInZone != null -> divergence.tracks.values.singleOrNull { it.label == manualInZone }
                preview -> defaultPreviewChoice(base, divergence, rev)?.let { divergence.tracks[it.id] }
                preferred != null -> preferred
                selected != null -> divergence.tracks.values.singleOrNull { it.label == selected }
                else -> null
            }
        }
        val key = selectedRoutes.takeIf { it.isNotEmpty() }?.joinToString(
            separator = "|", prefix = "$id|${base.axisHash}|",
        ) { "${it.id}:${it.profile.axisHash}" }
        if (key != composedTrackKey) {
            composedTrack = if (key == null) null else AlternativeRouteComposer.compose(base, selectedRoutes, false)
                ?: route?.let { AlternativeRouteComposer.compose(base, it, false) }
            composedTrackKey = key
        }
        val s = composedTrack?.takeIf { key != null } ?: base
        if (route != null && composedTrack == null) {
            trackChoiceView = trackChoiceView?.copy(available = false)
            if (inventoryView != null) inventoryUnavailable = true
        }
        val cur = live
        if (cur == null || cur.section !== s || cur.reversed != rev || (lastFix == null && cur.position != null)) {
            val keep = cur?.takeIf { !viewingBase && lastFix != null && it.section.id == s.id }?.position
            live = LiveProfile(s, rev).also { it.applyCalibration(calibrations.get(s.id, s.axisHash)) }
            position = keep ?: live?.position
            calibrationKm = live?.calibrationKm ?: 0.0
            syncWarnings()
        }
        // Плечо внутри участка - профиль плеча, а не всего участка (участок без плеча или не по плечу показывается целиком).
        // Станции плеча могут появиться позже самого участка, поэтому диапазон обновляется при каждом вызове.
        // Без плеча - «по факту»: профиль от поезда до ближайшей развилки пути.
        refreshAxisRange()
    }

    /**
     * Диапазон показа: при автоматическом определении - плечо внутри участка, а без плеча - до ближайшей развилки («по факту»).
     * Участок, выбранный вручную («Сменить»), показывается целиком: обрезка по плечу - только у автоматически определённого
     * участка (решение пользователя 27.11.2026 - плечо то же, а посмотреть нужно другой участок от начала до конца).
     */
    private fun refreshAxisRange() {
        val l = live ?: return
        l.legAxisRange = shownAxisRange(l)
        val view = trackChoiceView
        val base = trackBase()
        val pending = view?.takeIf {
            base != null && !isTrackPreview(base) && !viewingBaseWhileChoosingTrack && (it.selectedId == null || !it.available)
        }
            ?.let { v -> base?.trackDivergences?.firstOrNull { it.id == v.divergenceId } }
        if (pending != null && base != null && l.section.id == base.id) {
            val range = l.legAxisRange ?: (0.0..base.lengthKm)
            val low = if (l.reversed) maxOf(range.start, pending.toKm) else range.start
            val high = if (l.reversed) range.endInclusive else minOf(range.endInclusive, pending.fromKm)
            if (high > low) l.legAxisRange = low..high
        }
        // Чипы веток и превью - по реальному участку «по факту» (не по превью/плечу).
        if (!l.section.id.startsWith("virtual:")) factBaseId = l.section.id
        scope.launch { refreshGraphAhead() }
    }

    /** Что показывать из профиля [l]: у выбранного вручную участка и у выбранного на перегоне - весь (null); иначе плечо, а без плеча - до ближайшей развилки. */
    private fun shownAxisRange(l: LiveProfile): ClosedFloatingPointRange<Double>? =
        if (manualId != null || chosenSectionShown(l)) null else legAxisRange(l.section) ?: factAxisRange(l.section, l.reversed)

    val usesFactWarningPlaces: Boolean get() = manualId == null && legStopNames().size < 2 && !branchPreviewActive

    private val factPositionKm: Double?
        get() = position?.takeIf { hasFix && it.locked && !it.offRoute }?.kmAxis

    private fun junctionKey(s: SectionProfile, rev: Boolean, pos: Double): String =
        "${s.id}|${s.axisHash}|${(pos / 2).toInt()}|$rev"

    private fun hasJunctionResult(s: SectionProfile, rev: Boolean, pos: Double): Boolean =
        junctionCacheKey == junctionKey(s, rev, pos) &&
            junctionCache?.let { FactRoute.isAhead(it.km, pos, rev) } != false

    fun junctionAhead(section: SectionProfile, reversed: Boolean): FactRoute.Ahead? =
        factPositionKm?.takeIf { usesFactWarningPlaces && hasJunctionResult(section, reversed, it) }?.let { junctionCache }

    fun factWarningRange(s: SectionProfile, rev: Boolean): ClosedFloatingPointRange<Double>? {
        val pos = factPositionKm ?: return null
        if (!usesFactWarningPlaces || !hasJunctionResult(s, rev, pos)) return null
        return FactRoute.forwardRange(s.axis.locator.lengthKm, pos, rev, junctionCache?.km)
    }

    private var junctionCache by mutableStateOf<FactRoute.Ahead?>(null)
    private var junctionCacheKey by mutableStateOf<String?>(null)

    /** Чип ветки за развилкой: «→ Колпино · 12 км». */
    data class BranchChip(val edgeId: String, val title: String, val distanceKm: Double, val sectionId: String)

    /** Ветки за ближайшей развилкой (режим «по факту»); пусто - развилки впереди нет или режим плеча. */
    var branchChips by mutableStateOf<List<BranchChip>>(emptyList())
        private set

    /**
     * Выбранная ветка за развилкой (тапом по чипу). null - не выбрана: профиль обрезан до развилки.
     * С выбором показывается профиль выбранной ветки за развилкой и открываются ограничения на ней.
     */
    var selectedBranchId by mutableStateOf<String?>(null)

    /** Участок выбранной ветки (для предпочтения при GPS-подборе после развилки). */
    var selectedBranchSectionId: String? = null
        private set

    /** Превью «подъезд + выбранная ветка»; null - обычный участок с кропом до развилки. */
    private var branchPreview: SectionProfile? = null

    /** Показывается ли профиль выбранной ветки за развилкой (ограничения на ней доступны). */
    val branchPreviewActive: Boolean get() = branchPreview != null
    private var branchPreviewKey: String? = null
    /** Км развилки в координатах превью (по нему ловим её проход). */
    private var previewJunctionKm: Double? = null

    /** Расстояние до развилки в КООРДИНАТАХ ТЕКУЩЕГО показа; null - подписи нет. */
    fun junctionDistanceKm(posKm: Double, reversed: Boolean): Double? {
        val j = previewJunctionKm ?: junctionCache?.km ?: return null
        return (j - posKm).let { if (reversed) -it else it }
    }

    /** Реальный участок, по которому едем (по нему считаем развилки и чипы). */
    private var factBaseId: String? = null

    fun selectBranch(edgeId: String) {
        if (edgeId == selectedBranchId) {
            // Повторный тап снимает выбор: снова обрезка до развилки.
            selectedBranchId = null
            selectedBranchSectionId = null
            clearBranchPreview()
            scope.launch { refreshGraphAhead() }
            return
        }
        selectedBranchId = edgeId
        selectedBranchSectionId = branchChips.firstOrNull { it.edgeId == edgeId }?.sectionId
        branchPreview = null  // пересобрать превью под новую ветку
        scope.launch { refreshGraphAhead() }
    }

    /** Снять превью ветки: показать обычный участок (кроп до развилки). */
    private fun clearBranchPreview() {
        if (branchPreview == null) return
        branchPreview = null
        branchPreviewKey = null
        previewJunctionKm = null
        if (virtualSection?.id == autoId) {
            virtualSection = null
            autoId = factBaseId
            rebuild()
        }
    }

    /**
     * Развилка/чипы/превью ветки в фоне (тяжёлая геометрия графа - не на UI-потоке, иначе ANR при зуме).
     * Плечо не трогаем: его маршрут задан виртуальным участком. Пока поезд не дошёл до развилки -
     * показываем превью «подъезд + ветка»; после прохода развилки превью снимается, дальше ведёт GPS.
     */
    /**
     * Развилка и чипы веток в фоне (тяжёлая геометрия графа - не на UI-потоке). Режим «по факту»:
     * профиль всегда обрезан до ближайшей развилки (как плечо меньше участка), чипы показывают
     * ветки впереди; после прохода развилки дальше поезда ведёт GPS-подбор.
     */
    private suspend fun refreshGraphAhead() {
        val names = legStopNames()
        val profile = live ?: return
        val rev = profile.reversed
        val pos = factPositionKm
        val g = graphCache
        val base = profile.section
        val directionKnown = manualReversed != null || motionReversed != null
        // Режим превью выбранной ветки: pos живёт в координатах превью - пересчёты графа выключены,
        // ловим только проход развилки (она в [previewJunctionKm] от начала превью).
        if (branchPreview != null) {
            // Превью - только ветка от развилки вперёд (откуда едет поезд в режиме «по факту» - неизвестно).
            // Позиция вне превью (поезд ещё до развилки) - ничего не меняем; вошёл на ветку - дальше ведёт GPS.
            if (pos != null) {
                val ownerId = selectedBranchSectionId
                clearBranchPreview()
                if (ownerId != null) {
                    factBaseId = ownerId
                    autoId = ownerId
                    rebuild()
                }
            }
            return
        }
        if (!usesFactWarningPlaces || !directionKnown || pos == null || g == null) {
            junctionCache = null
            junctionCacheKey = null
            branchChips = emptyList()
            return
        }
        // Ключ с шагом 2 км: тяжёлая геометрия графа - только при реальном сдвиге, не на каждом фиксе.
        val key = junctionKey(base, rev, pos)
        if (!hasJunctionResult(base, rev, pos)) {
            val ahead = withContext(Dispatchers.Default) { FactRoute.nextJunction(g, base, pos, rev) }
            val currentPos = factPositionKm ?: return
            if (live !== profile || !usesFactWarningPlaces || junctionKey(base, rev, currentPos) != key ||
                (ahead != null && !FactRoute.isAhead(ahead.km, currentPos, rev))) return
            junctionCache = ahead
            junctionCacheKey = key
            profile.legAxisRange = factAxisRange(base, rev)
            val branches = withContext(Dispatchers.Default) {
                val sectionById = HashMap(sections.associateBy { it.id })
                // Подпись ветки должна строиться по станциям самого ребра после развилки.
                // В [sections] обычно есть только текущий участок, поэтому без дозагрузки
                // владельцев рёбер Branches.ahead вынужден использовать имя дальнейшего узла
                // и несколько веток получают одинаковое «через» название развилки.
                if (ahead != null) {
                    val edgeSectionIds = g.edges
                        .filter { it.fromNode == ahead.nodeId || it.toNode == ahead.nodeId }
                        .map { it.sectionId }
                        .distinct()
                    for (sectionId in edgeSectionIds) {
                        if (sectionById.containsKey(sectionId)) continue
                        val owner = runCatching { repo.section(sectionId, refresh = false) }.getOrNull()
                        if (owner != null) sectionById[owner.id] = owner
                    }
                }
                if (ahead == null) emptyList()
                else Branches.ahead(g, base, pos, rev, sectionById)
            }
            if (live !== profile || !usesFactWarningPlaces || junctionCacheKey != key || junctionCache != ahead) return
            branchChips = branches.map { BranchChip(it.edgeId, it.title, it.distanceKm, it.edge.sectionId) }
        }
        val ahead = junctionCache
        val sel = selectedBranchId
        // Превью собираем только при явно выбранном чипе; без выбора профиль обрезан до развилки.
        if (ahead == null || sel == null || branchChips.none { it.edgeId == sel }) {
            if (sel != null && branchChips.none { it.edgeId == sel }) {
                selectedBranchId = null
                selectedBranchSectionId = null
            }
            live?.let { it.legAxisRange = shownAxisRange(it) }
            return
        }
        val passed = if (!rev) pos > ahead.km + 0.1 else pos < ahead.km - 0.1
        if (passed) {
            clearBranchPreview()
            live?.let { it.legAxisRange = shownAxisRange(it) }
            return
        }
        val previewKey = "${base.id}|${ahead.nodeId}|$sel"
        if (previewKey == branchPreviewKey && branchPreview != null) return
        val branch = withContext(Dispatchers.Default) {
            Branches.ahead(g, base, pos, rev, sections.associateBy { it.id }).firstOrNull { it.edgeId == sel }
        } ?: return
        // Владелец ветки нужен целиком (станции/уклоны срезаются по км ребра).
        val owner = sections.firstOrNull { it.id == branch.edge.sectionId }
            ?: withContext(Dispatchers.Default) { runCatching { repo.section(branch.edge.sectionId, refresh = false) }.getOrNull() }
            ?: return
        val preview = withContext(Dispatchers.Default) {
            VirtualSection.compose(
                listOf(
                    // Только ветка от развилки вперёд: предыдущий путь в режиме «по факту» неизвестен.
                    EdgeTraversal(
                        branch.edge,
                        if (branch.edge.fromNode == ahead.nodeId) branch.edge.fromKm else branch.edge.toKm,
                        if (branch.edge.fromNode == ahead.nodeId) branch.edge.toKm else branch.edge.fromKm,
                    ),
                ),
                mapOf(owner.id to owner),
            )
        } ?: return
        branchPreview = preview
        branchPreviewKey = previewKey
        previewJunctionKm = 0.0  // развилка - начало превью
        virtualSection = preview
        autoId = preview.id
        rebuild()
    }

    private fun factAxisRange(s: SectionProfile, rev: Boolean): ClosedFloatingPointRange<Double>? {
        val junction = junctionAhead(s, rev) ?: return null
        val pos = factPositionKm ?: return null
        return FactRoute.axisRangeAt(s, pos, rev, junction.km)
    }

    /** Поправка по оси для выбранного участка, км (0 - нет); для показа «поправка +120 м». */
    var calibrationKm by mutableStateOf(0.0)
        private set

    /** Подбор поправки по введённому «я на [absKm]»; ничего не применяет. */
    fun calibrationFor(absKm: Double): Calibration = live?.calibrationFor(absKm) ?: Calibration.NoPosition

    /** Применить и запомнить поправку для этого участка. */
    fun applyCalibration(shiftKm: Double) {
        val l = live ?: return
        l.applyCalibration(shiftKm)
        calibrations.set(l.section.id, l.section.axisHash, shiftKm)
        calibrationKm = shiftKm
        position = l.position
    }

    fun resetCalibration() = applyCalibration(0.0)

    private fun rebuild() {
        ensureLive()
        val fix = lastFix ?: return
        val profile = live ?: return
        scope.launch {
            if (live !== profile || lastFix !== fix) return@launch
            val point = profile.onFixInBackground(System.currentTimeMillis(), fix.latitude, fix.longitude, null, fix.accuracyMeters)
            if (live === profile && lastFix === fix) position = point.takeUnless { viewingBaseWhileChoosingTrack }
        }
    }

    /**
     * Без плеча и без ручного выбора направление берём из движения: суммируем знаковые шаги между соседними фиксами,
     * набрали 300 м - определилось. Шаги больше [MAX_STEP_KM] (скачок позиции, потеря GPS, смена участка) не считаются
     * и обнуляют накопленное, чтобы направление не определялось по скачку.
     */
    private fun detectMotionDirection(p: LivePosition?) {
        if (p == null || !p.locked || p.offRoute || manualReversed != null || motionReversed != null) return
        val s = section ?: return
        if (legReversed(s, legStopNames()) != null) return
        val prev = motionLastKm
        motionLastKm = p.kmAxis
        if (prev == null) return
        val step = p.kmAxis - prev
        if (abs(step) > MAX_STEP_KM) { motionSum = 0.0; return }
        motionSum += step
        if (abs(motionSum) >= MOTION_KM) {
            motionReversed = motionSum < 0
            ensureLive()
        }
    }

    private fun resetMotion() { motionLastKm = null; motionSum = 0.0 }

    private companion object {
        /** Ограничения, о которых уже сообщили «километраж неизвестен» (раз за запуск приложения, чтобы не повторять при каждом открытии). */
        val noticedRejections = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        /** Станция плеча попадает на профиль, если её координаты не дальше этого от оси участка. */
        const val LEG_STATION_MAX_OFFSET_M = 500.0

        /** Граница зоны ограничения дальше этого от линии плеча на ней «не лежит» (м): ось участка редкая, допуск шире, чем у цели. */
        const val ZONE_ON_LINE_M = 400.0
        const val MOTION_KM = 0.3
        const val MAX_STEP_KM = 1.0
        const val NEAR_RELOAD_M = 2_000.0
        const val NEAR_RETRY_MS = 30_000L
        /** Сколько авто-подбор участка ждёт определения участка плеча, прежде чем показать ближайший (мс). */
        const val LEG_SECTION_WAIT_MS = 1_500L
        const val RAIL_RECHECK_M = 100.0
        const val RAIL_RECHECK_MS = 60_000L
    }
}

/**
 * Модель профиля на жизнь карты; живой фикс подаётся с каждым обновлением геолокации. [train] - поезд выбранной карты.
 * [fixAtMs] - время фикса;
 * [fixReceivedAtMs] - когда он поступил по часам телефона (null - позиция восстановлена из кэша, для озвучки не свежая).
 */
@Composable
internal fun rememberProfileModel(
    fix: GeoFix?,
    speedKmh: Double?,
    fixAtMs: Long,
    stops: List<TrainMapStop>,
    train: ProfileTrain? = null,
    legEnds: Pair<String, String>? = null,
    workPeriod: ProfileWorkPeriod? = null,
    fixReceivedAtMs: Long? = null,
    /** Карта без поезда: участок, выбранный на перегоне раньше и восстановленный по памяти (экран, открывший карту, проверил, что поезд в его пределах). */
    chosenSectionId: String? = null,
    /** Карта без поезда: выбранный участок держит и показанное плечо (см. [ProfileModel.chosenSectionHoldsLeg]). */
    chosenSectionHoldsLeg: Boolean = false,
    /** Предлагать выбрать участок, когда на перегоне их несколько и плеча нет (в просмотре трека выбрать нечем). */
    askSectionChoice: Boolean = true,
    /** «По факту» выбрано владельцем (кнопка в шторке): вопросы о участке подавлены, ближайший участок показывается молча. */
    factPreferred: Boolean = false,
    rememberTrainSection: Boolean = false,
): ProfileModel {
    val repo: SectionProfileRepository = koinInject()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val autoRecordManager: com.z_company.route.autorecord.AutoRecordManager = koinInject()
    val railLookup: com.z_company.domain.util.RailStationLookup = koinInject()
    val journal: com.z_company.domain.track.RestrictionJournalStore = koinInject()
    val certificates: BrakeCertificateUseCase = koinInject()
    val locoSeries: com.z_company.domain.repositories.LocomotiveSeriesRepository = koinInject()
    val legSections: LegSectionResolver = koinInject()
    val model = remember(workPeriod?.routeId) {
        autoRecordManager.obtainProfileModel(workPeriod?.routeId, scope) { modelScope ->
            val voiceSettings = WarningVoiceSettings(context)
            val voice = WarningVoice(context, voiceSettings)
            ProfileModel(
                repo, ProfileCalibrationStore(context), modelScope, railLookup, TrackWarningStore(context), voice, voiceSettings, journal,
                lengthStore = TrainLengthStore(context), declineStore = OfferDeclineStore(context), locoSeries = locoSeries,
                sessionStore = ProfileSessionStore(context), legSections = legSections, certificates = certificates,
                recordedTrain = autoRecordManager::recordedProfileTrain,
                currentWorkStart = autoRecordManager::currentProfileWorkStart,
                brakeProgressStore = BrakeTestProgressStore(context),
                onMeasureTrainLengthPassed = {
                    val vibrator = context.getSystemService(android.os.Vibrator::class.java)
                    if (vibrator != null) {
                        if (android.os.Build.VERSION.SDK_INT >= 26) vibrator.vibrate(
                            android.os.VibrationEffect.createOneShot(70, android.os.VibrationEffect.DEFAULT_AMPLITUDE),
                        ) else @Suppress("DEPRECATION") vibrator.vibrate(70)
                    }
                },
            )
        }
    }
    androidx.compose.runtime.DisposableEffect(model, workPeriod?.routeId) {
        onDispose {
            if (workPeriod == null) model.shutdownVoice()
            else autoRecordManager.detachProfileVoiceSession(workPeriod.routeId, model)
        }
    }
    model.stopNames = remember(stops) { stops.map { it.name }.filter { it.isNotBlank() } }
    model.updateLegStops(stops)
    // Концы плеча по названиям есть даже у плеча без геоданных (координат станций нет - stopNames пуст).
    model.legEnds = remember(legEnds) { legEnds?.takeIf { it.first.isNotBlank() && it.second.isNotBlank() } }
    // Участок, выбранный на перегоне с несколькими участками (без плеча): на карте без поезда его передаёт открывший карту экран,
    // на остальных картах он запомнен на устройстве (TrainMapPrefs.chosenSectionId - его же пишет карта при выборе).
    val rememberedSection by TrainMapPrefs.chosenSectionId(context).collectAsState()
    model.preferredSectionId = chosenSectionId ?: rememberedSection
    model.chosenSectionHoldsLeg = chosenSectionHoldsLeg
    model.askSectionChoice = askSectionChoice
    model.factPreferred = factPreferred
    LaunchedEffect(model, workPeriod) {
        if (workPeriod == null) model.followWorkPeriod(null)
    }
    val choiceKey = profileTrainSectionKey(train?.id.takeIf { rememberTrainSection }, legEnds)
    val choicePrefs = remember(context) { context.applicationContext.getSharedPreferences("profile_train_sections", 0) }
    LaunchedEffect(model, choiceKey, model.loaded) {
        if (model.loaded) model.bindSectionPreference(choiceKey, choiceKey?.let { choicePrefs.getString(it, null) }) { id ->
            if (choiceKey != null) choicePrefs.edit().apply {
                if (id == null) remove(choiceKey) else putString(choiceKey, id)
            }.apply()
        }
    }
    LaunchedEffect(model, train) { model.updateTrain(train) }
    LaunchedEffect(model) {
        if (workPeriod == null) model.load()
        model.refreshableSectionId?.let { model.reloadCachedSection(it) }
    }
    // Журнал поезда меняют и другие экраны (раздел «Поезд», фоновая запись): профиль и карта читают его заново.
    LaunchedEffect(model, model.train?.id) {
        if (workPeriod != null) return@LaunchedEffect
        while (true) {
            model.refreshJournal()
            kotlinx.coroutines.delay(2_000)
        }
    }
    LaunchedEffect(model.loaded, model.stopNames, model.legEnds) { model.ensureLeg() }
    // Участок плеча нужен и когда участок уже выбран вручную или по положению: на него кладутся ДУ-61.
    LaunchedEffect(model.loaded, model.stopNames, model.stopPoints, model.legEnds) { model.ensureLegSection() }
    LaunchedEffect(model.loaded, model.stopPoints, model.legEnds) { model.ensureRestrictionLeg() }
    LaunchedEffect(model.loaded, model.stopNames) { model.prefetchLeg() }
    LaunchedEffect(model.section, model.stopPoints) { model.projectLegStations() }
    LaunchedEffect(fix, speedKmh, fixAtMs, model.loaded) {
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            // Восстановленный из кэша фикс поступил неизвестно когда - для озвучки он не свежий (0).
            model.onFix(fix, speedKmh, if (fixAtMs > 0) fixAtMs else System.currentTimeMillis(), fixReceivedAtMs ?: 0L)
        }
    }
    return model
}

/** Точки вдоль плеча (станции плюс промежутки по 25 км) — отбор участков вокруг для предзагрузки в кэш. */
private fun legCorridor(stops: List<com.z_company.domain.util.TrainMapStop>, stepKm: Double = 25.0): List<com.z_company.domain.util.TrainMapStop> {
    if (stops.size < 2) return stops
    val out = mutableListOf<com.z_company.domain.util.TrainMapStop>()
    for (i in 0 until stops.size - 1) {
        val a = stops[i]
        val b = stops[i + 1]
        out += a
        val distKm = com.z_company.domain.track.TrackAnalysis.distanceM(a.latitude, a.longitude, b.latitude, b.longitude) / 1000.0
        val n = (distKm / stepKm).toInt().coerceIn(0, 40)
        for (k in 1..n) {
            val t = k.toDouble() / (n + 1)
            out += com.z_company.domain.util.TrainMapStop(
                name = "",
                latitude = a.latitude + (b.latitude - a.latitude) * t,
                longitude = a.longitude + (b.longitude - a.longitude) * t,
            )
        }
    }
    out += stops.last()
    return out
}

/** Насколько участок плеча может быть дальше от поезда, чем лучший из подходящих плечу, чтобы всё равно быть выбранным (м). */
internal const val LEG_SECTION_SLACK_M = 100.0

/**
 * Какой из участков рядом с поездом ([near], по возрастанию расстояния до оси) показать. [legIds] - участки, где обе крайние
 * станции плеча есть по названию; [legSectionId] - участок плеча; [autoId] - участок, который показан сейчас; [branchSectionId] -
 * участок выбранной ветки за развилкой. null - рядом ничего нет.
 *
 * Приоритет: участок плеча, когда он не дальше лучшего из подходящих больше чем на [LEG_SECTION_SLACK_M] (точность положения
 * важнее: его записи всё равно показываются переносом места); другой участок по названным станциям плеча; текущий, если он
 * всё ещё рядом (GPS «Слабый GPS» дёргается между коллинеарными участками - одно место, разные км; прыжки давали мигание
 * профиля); участок выбранной ветки. Без плеча дальше решает [factSectionChoice] ([ask]): текущий, выбранный раньше
 * ([preferredId]) или единственный участок перегона, а несколько разных - не выбираются сами (список уходит в [onAsk]).
 * С плечом и там, где выбрать нельзя (просмотр трека), - как раньше: самый свежий из участков, совпадающих с выбранной осью
 * в окрестности поезда.
 *
 * Участок плеча - на первом месте и тогда, когда плечо узнаётся на нём только по координатам станций ([legIds] пуст):
 * иначе под таким плечом оставался первый попавшийся участок с общей осью - без путей и разметки участка плеча.
 */
internal fun pickNearSection(
    near: List<LocatedSection>,
    legIds: Set<String>,
    legSectionId: String?,
    autoId: String?,
    branchSectionId: String?,
    keepCurrentTrack: Boolean = false,
    /** Участок, выбранный раньше на этом месте (плеча нет): показывается, пока поезд в его пределах. */
    preferredId: String? = null,
    /** Без плеча несколько разных участков на перегоне - не выбирать, а сообщить список в [onAsk] (правило 11.12.2026). */
    ask: Boolean = true,
    onAsk: ((List<LocatedSection>) -> Unit)? = null,
): SectionMatch? {
    val fitting = near.map { it.match }.filter { it.sectionId in legIds || it.sectionId == legSectionId }
    val bestFit = fitting.firstOrNull()
    val leg = fitting.firstOrNull { it.sectionId == legSectionId }
        // Запас считается от лучшего из остальных подходящих: точность положения важнее единого участка.
        ?.takeIf { bestFit == null || it === bestFit || it.distanceM <= bestFit.distanceM + LEG_SECTION_SLACK_M }
        ?: bestFit
    // Участок плеча общий для профиля и ДУ-61.
    if (leg != null) return leg
    val current = near.firstOrNull { it.match.sectionId == autoId }
    val reference = current ?: near.firstOrNull { it.match.sectionId == branchSectionId }
        ?: near.firstOrNull() ?: return null
    if (branchSectionId != null || (current != null && keepCurrentTrack)) return reference.match
    if (!ask) {
        // Плечо есть или выбрать нельзя (просмотр трека): самый свежий из участков с общей осью под поездом.
        return near.asSequence()
            .filter { it.updatedAt != null && it.updatedAt > (reference.updatedAt ?: Long.MIN_VALUE) }
            .filter { reference.hasCommonAxisNearTrain(it) }
            .maxByOrNull { it.updatedAt ?: Long.MIN_VALUE }?.match ?: reference.match
    }
    return when (val choice = factSectionChoice(near, preferredId, autoId)) {
        is FactChoice.Show -> choice.section.match
        // До 11.12.2026 без плеча брался самый свежий из них - молча.
        is FactChoice.Ask -> { onAsk?.invoke(choice.candidates); null }
        FactChoice.None -> null
    }
}

internal data class LocatedSection(val match: SectionMatch, val axis: SectionAxis, val updatedAt: Long?, val hasProfile: Boolean = true)

private const val COMMON_AXIS_TOLERANCE_M = 8.0
private const val COMMON_AXIS_WINDOW_KM = 0.06

/** Проверяем ось вокруг точки привязки, чтобы пересечение в одной точке не считалось общим участком. */
internal fun LocatedSection.hasCommonAxisNearTrain(other: LocatedSection): Boolean {
    if (abs(match.distanceM - other.match.distanceM) > COMMON_AXIS_TOLERANCE_M) return false
    val from = maxOf(0.0, match.kmOnAxis - COMMON_AXIS_WINDOW_KM)
    val to = minOf(axis.locator.lengthKm, match.kmOnAxis + COMMON_AXIS_WINDOW_KM)
    if (to - from < COMMON_AXIS_WINDOW_KM / 2) return false
    return listOf(from, match.kmOnAxis, to).all { km ->
        val (lat, lon) = axis.latLonAt(km) ?: return@all false
        val hit = other.axis.locator.project(lat, lon) ?: return@all false
        hit.offsetM <= COMMON_AXIS_TOLERANCE_M
    }
}

/** Ограничения, не поставленные на профиль из-за неизвестного километража: места для заголовка и текста диалога. */
internal class RejectNotice(val places: List<String>) {
    val title: String get() = if (places.size == 1) "Не поставлено: ${places.first()}" else "Не поставлено ограничений: ${places.size}"
    val text: String
        get() = TrackWarnings.UNKNOWN_KM_MESSAGE + if (places.size > 1) "\n\n" + places.joinToString("\n") { "• $it" } else ""
}

/** Зоны ограничений для расчёта прибытия; [note] - предупреждение пользователю, когда расчёт неполный (null - всё учтено). */
internal class SpeedZonesResult(val zones: List<com.z_company.domain.util.ArrivalPlan.SpeedZone>, val note: String? = null)

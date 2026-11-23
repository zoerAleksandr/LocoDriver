package com.z_company.route.component.servicephase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.z_company.domain.track.Calibration
import com.z_company.domain.track.ActiveTrackChoice
import com.z_company.domain.track.AlternativeRouteComposer
import com.z_company.domain.track.TrackChoice
import com.z_company.domain.track.TrackChoiceCoordinator
import com.z_company.domain.track.inventoryFor
import com.z_company.domain.track.trackChoiceRules
import com.z_company.domain.track.resolveTrackInventory
import com.z_company.domain.track.profileAvailable
import com.z_company.domain.track.TrainParity
import com.z_company.domain.track.ElevationLine
import com.z_company.domain.track.EdgeTraversal
import com.z_company.domain.track.Branches
import com.z_company.domain.track.FactRoute
import com.z_company.domain.track.GraphLeg
import com.z_company.domain.track.LegMatch
import com.z_company.domain.track.LivePosition
import com.z_company.domain.track.LiveProfile
import com.z_company.domain.track.ProfileWindow
import com.z_company.domain.track.SectionPicker
import com.z_company.domain.track.SectionSummary
import com.z_company.domain.track.ResolvedWarning
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import com.z_company.domain.track.VirtualSection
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
import com.z_company.domain.track.TrackSignal
import com.z_company.domain.track.TravelParity
import com.z_company.domain.util.GeoFix
import com.z_company.domain.util.TrainMapStop
import com.z_company.domain.track.LegWarnings
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.route.autorecord.RestrictionTrackConfirmation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import kotlin.math.abs

/** Длина поезда, введённая вручную на профиле (SharedPreferences `profile_train_length`, ключ - id поезда); на сервер не уходит. */
internal class TrainLengthStore(context: android.content.Context) {
    private val prefs = context.applicationContext.getSharedPreferences("profile_train_length", android.content.Context.MODE_PRIVATE)
    fun get(trainId: String): Int? = prefs.getInt(trainId, 0).takeIf { it > 0 }
    fun set(trainId: String, meters: Int?) {
        prefs.edit().apply { if (meters == null) remove(trainId) else putInt(trainId, meters) }.apply()
    }
}

/** Отказ от предложения прошлых ДУ-61 (SharedPreferences `profile_offer_declined`, ключ «поезд|участок»): пока поезд тот же, не спрашиваем снова. */
internal class OfferDeclineStore(context: android.content.Context) {
    private val prefs = context.applicationContext.getSharedPreferences("profile_offer_declined", android.content.Context.MODE_PRIVATE)
    fun all(): Set<String> = prefs.all.keys.toSet()
    fun add(key: String) { prefs.edit().putBoolean(key, true).apply() }
}

/** Строка списка выбора участка. */
internal class SectionRow(val summary: SectionSummary, val distanceM: Double?, val fitsLeg: Boolean?)

/** Локомотив маршрута для длины поезда: [seriesName] - серия основного локомотива (для правки длины в диалоге),
 *  [lengthM] - учтённая длина всех локомотивов маршрута, м (null - данных о длине нет), [inRoute] - локомотив в маршруте есть. */
internal data class ProfileTrainLoco(val seriesName: String?, val lengthM: Int?, val inRoute: Boolean)

/** Станция поезда с временами (для проб тормозов при отправлении): прибытие/отправление записаны в «Поезде». */
internal data class ProfileTrainStation(
    val name: String,
    val timeArrival: Long?,
    val timeDeparture: Long?,
    val orderIndex: Int,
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
)

/** Что показывать вместо графика, когда рисовать нечего. */
internal enum class ProfileEmpty { LOADING, NO_LOCATION, NO_SECTIONS, OFF_RAILS, NO_NEARBY, NO_DATA, NEED_LOGIN, TRACK_CHOICE, TRACK_UNAVAILABLE }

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

    /** Поезда маршрута и выбранный из них: по длине рисуется линия поезда на профиле. */
    var trains by mutableStateOf<List<ProfileTrain>>(emptyList())
    var selectedTrainId by mutableStateOf<String?>(null)
        private set
    val train: ProfileTrain? get() = trains.firstOrNull { it.id == selectedTrainId } ?: trains.firstOrNull()
    val trainLengthKm: Double? get() = train?.let { trainLengthM(it) }?.let { it / 1000.0 }

    private var manualSpeedCategory by mutableStateOf<Pair<String, com.z_company.domain.track.PermanentSpeedCategory>?>(null)
    private var speedCertificate by mutableStateOf<Pair<String, com.z_company.domain.brake.BrakeCertificateData?>?>(null)
    // Без поезда категория хранится под пустым ключом (просмотр профиля); дефолт - грузовой.
    private val categoryKey: String get() = train?.id ?: ""

    val permanentSpeedCategory: com.z_company.domain.track.PermanentSpeedCategory
        get() = manualSpeedCategory?.takeIf { it.first == categoryKey }?.second
            ?: com.z_company.domain.track.defaultPermanentSpeedCategory(train?.number, speedCertificate?.takeIf { it.first == train?.id }?.second)

    fun choosePermanentSpeedCategory(category: com.z_company.domain.track.PermanentSpeedCategory) {
        manualSpeedCategory = categoryKey to category
    }
    fun setSpeedCertificate(trainId: String, certificate: com.z_company.domain.brake.BrakeCertificateData?) {
        if (train?.id == trainId) speedCertificate = trainId to certificate
    }

    /** Доступные варианты для участка: все категории всегда (пользователь видит, что ему доступно);
     *  значение - постоянная скорость в текущей точке для выбранного пути, null - данных нет. */
    val permanentSpeedChoices: Map<com.z_company.domain.track.PermanentSpeedCategory, Int?>
        get() {
            val profile = live ?: return emptyMap()
            if (profile.section.permanentSpeeds.isEmpty()) return emptyMap()
            val track = inventoryView?.selected
            val km = position?.takeIf { !it.offRoute }?.kmAxis
            return com.z_company.domain.track.PermanentSpeedCategory.entries.associateWith { category ->
                if (track == null || km == null) null
                else com.z_company.domain.track.permanentSpeedForOccupiedRange(
                    profile.section.permanentSpeeds, track, category, km, km)
            }
        }

    /** Постоянные скорости выбранного пути для дорожки-индикатора (кусочно-постоянная линия). */
    val trackSpeedRanges: List<com.z_company.domain.track.PermanentSpeedRange>
        get() {
            val profile = live ?: return emptyList()
            val track = inventoryView?.selected ?: return emptyList()
            return profile.section.permanentSpeeds
                .filter { it.track == track && it.fromKm.isFinite() && it.toKm.isFinite() && it.fromKm < it.toKm }
                .sortedBy { it.fromKm }
        }

    /** Ближайшая смена постоянной скорости впереди по ходу, видимая в окне [window] (для пары знаков). */
    fun nextSpeedChangeIn(window: com.z_company.domain.track.ProfileWindow): Pair<com.z_company.domain.track.PermanentSpeedChange, Double>? {
        val profile = live ?: return null
        val position = position?.takeIf { !it.offRoute } ?: return null
        if (permanentSpeedKmh == null) return null
        val here = profile.toView(position.kmAxis)
        return permanentSpeedChanges
            .map { it to (profile.toView(it.axisKm) - here) }
            .firstOrNull { (change, distance) ->
                distance > 1e-6 && profile.toView(change.axisKm) >= window.fromX && profile.toView(change.axisKm) <= window.toX
            }
    }

    val permanentSpeedKmh: Int?
        get() = permanentSpeedChoices[permanentSpeedCategory]

    /** Changes are available only while the chosen track and current speed are reliable. */
    val permanentSpeedChanges: List<com.z_company.domain.track.PermanentSpeedChange>
        get() {
            val profile = live ?: return emptyList()
            val track = inventoryView?.selected ?: return emptyList()
            if (permanentSpeedKmh == null) return emptyList()
            return com.z_company.domain.track.permanentSpeedChanges(
                profile.section.permanentSpeeds, track, permanentSpeedCategory, profile.section.lengthKm, profile.reversed)
        }

    val nextPermanentSpeedChange: Pair<com.z_company.domain.track.PermanentSpeedChange, Double>?
        get() {
            val profile = live ?: return null
            val position = position?.takeIf { !it.offRoute } ?: return null
            val here = profile.toView(position.kmAxis)
            return permanentSpeedChanges.map { it to (profile.toView(it.axisKm) - here) }
                .firstOrNull { it.second > 0.000001 && profile.toView(it.first.axisKm) <= profile.viewTo }
        }

    private var lengthTick by mutableStateOf(0)

    /** Правки длины серии из диалога профиля (серия -> метры): перекрывают данные поезда до пересборки списка. */
    private val savedLocoLengths = mutableMapOf<String, Int>()
    private var locoTick by mutableStateOf(0)

    /** Длина локомотива маршрута, учтённая сейчас, м; null - локомотива нет или длины нет. */
    fun locoLengthM(t: ProfileTrain): Int? {
        locoTick
        val loco = t.loco ?: return null
        val saved = loco.seriesName?.trim()?.let { savedLocoLengths[it] }
        return saved ?: loco.lengthM
    }

    /** Серия основного локомотива маршрута (для правки длины в диалоге); null - серии нет. */
    fun locoSeriesName(t: ProfileTrain): String? =
        t.loco?.seriesName?.trim()?.takeIf { it.isNotEmpty() }

    /** Локомотив в маршруте есть (даже если длина его серии неизвестна). */
    fun locoInRoute(t: ProfileTrain): Boolean = t.loco?.inRoute == true

    /** Длина поезда, м: из данных поезда (приоритетна; с локомотивом - состав плюс длина локомотива маршрута), иначе введённая вручную на профиле; null - не указана. */
    fun trainLengthM(t: ProfileTrain): Int? {
        val data = t.lengthM?.takeIf { it > 0 } ?: run {
            lengthTick
            return lengthStore?.get(t.id)
        }
        return data + (locoLengthM(t) ?: 0)
    }

    /** Ввести длину поезда вручную (null - сбросить). Действует, пока длины нет в данных поезда. */
    fun setManualLength(trainId: String, meters: Int?) {
        lengthStore?.set(trainId, meters)
        lengthTick++
    }

    /**
     * Сохранить длину локомотива серии в справочник (в фоне, с слиянием как при правке справочника);
     * локально длина применяется сразу ([savedLocoLengths]), до пересборки списка поездов.
     */
    fun saveLocoSeriesLength(seriesName: String, meters: Int) {
        val name = seriesName.trim()
        if (name.isEmpty()) return
        savedLocoLengths[name] = meters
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
    fun chooseTrain(id: String) {
        val before = train?.let { it.id to it.number }
        selectedTrainId = id
        if (before != train?.let { it.id to it.number }) refreshTrackChoice()
    }
    fun initTrains(list: List<ProfileTrain>, initialId: String?) {
        val before = train?.let { it.id to it.number }
        trains = list
        if (selectedTrainId == null || list.none { it.id == selectedTrainId }) {
            selectedTrainId = initialId?.takeIf { id -> list.any { it.id == id } } ?: list.lastOrNull()?.id
        }
        if (before != train?.let { it.id to it.number }) refreshTrackChoice()
    }

    private fun refreshTrackChoice() {
        activeTrackChoice = null
        trackChoiceView = null
        inventoryManual = null
        inventoryView = null
        inventoryUnavailable = false
        unresolvedTrackInside = false
        val fix = lastFix
        if (fix != null) trackBase()?.let { updateTrackChoice(it, fix) }
        rebuild()
    }

    /** Участок, выбранный пользователем; null - подбирается автоматически по положению и плечу. */
    var manualId by mutableStateOf<String?>(null)
        private set
    private var autoId by mutableStateOf<String?>(null)

    /** Виртуальный участок из графа стыков (плечо через несколько участков); показывается как обычный. */
    private var virtualSection: SectionProfile? = null
    private var virtualLegKey: String? = null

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

    /**
     * Литер светофоров, выбранный переключателем 1П/2П (1П - нечётные, 2П - чётные); null - по умолчанию. Нужен для проезда
     * по неправильному пути (чётное направление по нечётному пути и наоборот): светофоры того пути стоят к поезду спиной.
     */
    var manualSignalTrack by mutableStateOf<SignalTrack?>(null)
        private set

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
    private var unresolvedTrackInside by mutableStateOf(false)
    data class InventoryView(val labels: List<String>, val selected: String?, val baseTrack: String?, val sharedProfile: Boolean, val approximatePosition: Boolean, val range: SectionTrackInventoryRange)
    var inventoryView by mutableStateOf<InventoryView?>(null)
        private set
    private var inventoryManual: Pair<String, String>? = null
    private var inventoryUnavailable by mutableStateOf(false)

    private fun trackBase(): SectionProfile? {
        val id = currentId() ?: return null
        return sections.firstOrNull { it.id == id } ?: virtualSection?.takeIf { it.id == id }
    }

    private fun updateTrackChoice(base: SectionProfile, fix: GeoFix) {
        val reversed = reversedNow(base)
        com.z_company.domain.trip.TripJournal.recordDirection(reversed)
        val choiceBefore = activeTrackChoice
        val directionKnown = manualReversed != null || motionReversed != null || LegMatch.reversed(base, stopNames) != null
        val parity = when (SignalRules.parityOfTrainNumber(train?.number)?.track) {
            SignalTrack.EVEN -> TrainParity.EVEN
            SignalTrack.ODD -> TrainParity.ODD
            else -> null
        }
        val result = TrackChoiceCoordinator.update(base, fix.latitude, fix.longitude, fix.accuracyMeters?.toDouble(),
            reversed, directionKnown, parity, train?.id, train?.number, activeTrackChoice)
        activeTrackChoice = result.active
        unresolvedTrackInside = result.unresolvedInside
        val projection = base.axis.locator.project(fix.latitude, fix.longitude)
        val positionKm = projection?.takeIf { it.offsetM <= 100.0 }?.kmM?.div(1000)
        val alternativeInside = base.trackDivergences.firstOrNull { d ->
            base.trackChoiceRules(d, reversed).available(parity).any { choice ->
                val route = d.tracks[choice.id] ?: return@any false
                val hit = route.profile.axis.locator.project(fix.latitude, fix.longitude)
                hit != null && hit.offsetM <= 30.0 && hit.kmM > 100 && hit.kmM < route.profile.lengthKm * 1000 - 100
            }
        }
        val range = base.trackRanges.firstOrNull { r ->
            if (positionKm != null) positionKm >= r.fromKm && (positionKm < r.toKm || positionKm == base.lengthKm && positionKm == r.toKm)
            else alternativeInside != null && r.fromKm <= alternativeInside.fromKm && r.toKm >= alternativeInside.toKm
        } ?: base.trackRanges.firstOrNull() // Позиция не определена - показываем первый отрезок (базовый путь), экран не пустой
        inventoryUnavailable = base.trackRanges.isNotEmpty() && positionKm == null && alternativeInside == null
        val divergence = result.divergence
        inventoryView = range?.let { r ->
            val manual = inventoryManual?.takeIf { it.first == base.id }?.second?.takeIf { it in r.labels }
            val selectionInZone = divergence != null && base.inventoryFor(divergence) == r
            val activeLabel = result.choices.firstOrNull { it.id == result.active?.trackId }?.label
            val selection = resolveTrackInventory(r, reversed, if (directionKnown) parity else null,
                manual ?: activeLabel?.takeIf { selectionInZone && it in r.labels }, directionKnown = directionKnown)
            val match = result.choices.firstOrNull {
                it.label == selection.selected && (selectionInZone || it.id in divergence?.tracks.orEmpty())
            }
            if (match != null && divergence != null) {
                activeTrackChoice = ActiveTrackChoice(base.id, divergence.id, match.id, reversed, train?.id, train?.number)
                unresolvedTrackInside = false
            }
            val insideBranch = divergence != null && match != null && match.id in divergence.tracks &&
                (positionKm != null && positionKm >= divergence.fromKm && positionKm <= divergence.toKm || alternativeInside?.id == divergence.id)
            inventoryUnavailable = !selection.profileAvailable(insideBranch)
            val onRange = positionKm?.let { it in r.fromKm..r.toKm } == true || insideBranch
            train?.id?.let { trainId ->
                val confirmed = selection.selected?.takeIf { onRange && (manual == it || r.labels.size == 1) }
                    ?.let { RestrictionTrackSelection(it, r.fromKm, r.toKm) }
                RestrictionTrackConfirmation.update(trainId, base.id, confirmed, nowMs())
            }
            InventoryView(selection.labels, selection.selected, r.baseTrack, r.sharedProfile,
                r.sharedProfile && selection.selected != null && selection.selected != r.baseTrack && !insideBranch, r)
        }
        if (range == null) train?.id?.let { RestrictionTrackConfirmation.update(it, base.id, null, nowMs()) }
        if (divergence == null) {
            trackChoiceView = null
            return
        }
        trackChoiceView = TrackChoiceView(divergence.id, result.distanceKm, result.choices, activeTrackChoice?.trackId, result.directionKnown)
        // Поездка: смена выбранного пути в расхождении (авто-подбор или ручной выбор из инвентаря).
        val after = activeTrackChoice
        if (after != null && after != choiceBefore) {
            com.z_company.domain.trip.TripJournal.recordChoice(
                after.divergenceId, after.trackId,
                result.choices.firstOrNull { it.id == after.trackId }?.label,
                nowMs(), if (pendingManualChoice) "manual" else "auto",
            )
        }
    }

    fun chooseInventoryTrack(label: String) {
        val base = trackBase() ?: return
        if (inventoryView?.labels?.contains(label) != true) return
        inventoryManual = base.id to label
        pendingManualChoice = true
        try {
            lastFix?.let { updateTrackChoice(base, it) }
        } finally {
            pendingManualChoice = false
        }
        rebuild()
    }

    fun chooseAlternativeTrack(id: String) {
        val base = trackBase() ?: return
        val view = trackChoiceView ?: return
        if (view.choices.none { it.id == id }) return
        view.choices.firstOrNull { it.id == id }?.label?.let { label ->
            if (inventoryView?.labels?.contains(label) == true) inventoryManual = base.id to label
        }
        activeTrackChoice = ActiveTrackChoice(base.id, view.divergenceId, id, reversedNow(base), train?.id, train?.number)
        com.z_company.domain.trip.TripJournal.recordChoice(
            view.divergenceId, id, view.choices.firstOrNull { it.id == id }?.label, nowMs(), "manual",
        )
        unresolvedTrackInside = false
        trackChoiceView = view.copy(selectedId = id, available = true)
        rebuild()
    }

    /** Следующий выбор пути в [updateTrackChoice] инициирован пользователем (не автовыбором). */
    private var pendingManualChoice = false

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

    /** История участка (все ключи плечо/направление): прошлые и действующие; для показа вычитаются действующие ([pastWarnings]). */
    private var history by mutableStateOf<List<TrackWarning>>(emptyList())
    private var mapActiveByKey by mutableStateOf(emptyMap<String, Set<String>>())
    private var historySectionId: String? = null
    private var offeredSections by mutableStateOf<Set<String>>(emptySet())

    /** Участки, от предложения на которых отказались для конкретного поезда («поезд|участок»): переживает перезапуск и повторную прокладку маршрута. */
    private var declinedOffers by mutableStateOf(declineStore?.all().orEmpty())
    private fun declineKey(): String? {
        val t = train?.id ?: return null
        val s = section ?: return null
        return "$t|${s.id}"
    }
    private val spokenAt = HashMap<String, Long>()

    /** Переезды, о которых уже сказано на этом подходе (ключ - участок и км). */
    private val crossingSpoken = HashSet<String>()
    private val passes = com.z_company.domain.track.WarningPassTracker()
    private var passDir = 0

    // --- Голосовые оповещения по категориям (переезды/пробы/константы): состояние повторов по объекту ---
    private val voiceStates = HashMap<String, com.z_company.domain.track.VoiceRepeatState>()

    private fun voiceState(key: String, c: com.z_company.domain.track.VoiceCategory): com.z_company.domain.track.VoiceRepeatState {
        val s = voiceSettings ?: return com.z_company.domain.track.VoiceRepeatState(
            com.z_company.domain.track.VoiceCategorySettings(false, 1500, com.z_company.domain.track.VoiceRepeat.Once))
        return voiceStates.getOrPut(key) { com.z_company.domain.track.VoiceRepeatState(s.category(c)) }
    }

    /** Озвучка глушится общим переключателем или выключенной категорией. */
    private fun categoryOff(c: com.z_company.domain.track.VoiceCategory): Boolean {
        val s = voiceSettings ?: return true
        return !s.enabled || !s.category(c).enabled
    }

    // Стоянка (для пробы тормозов при отправлении): с какого фикса стоим и у какой станции (км оси); ключ уже сказанной пробы.
    private var dwellStartMs = 0L
    private var dwellStationKm = Double.NaN
    private var brakeDepartKey = ""

    // Проследование станции (для константной скорости): были на станции, ключ уже сказанной вставки.
    private var wasAtStation = false
    private var constSpokenKey = ""

    /** Ключ записи истории: участок + направление + плечо (первая и последняя станции плеча); читается история всех ключей участка. */
    private val warningsKey: String?
        get() = section?.let(::warningsKeyFor)

    private fun warningsKeyFor(s: SectionProfile): String {
        fun norm(n: String) = n.lowercase().filter { it.isLetterOrDigit() }
        val names = restrictionLegNames()
        val leg = if (names.size >= 2) "${norm(names.first())}>${norm(names.last())}" else ""
        val dir = LegMatch.reversed(s, names) ?: reversed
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
        return RestrictionTracks.options(s.trackRanges, fromKm, toKm, direction ?: reversed,
            restrictionTrainParity(train?.number), directionKnown = direction != null)
    }

    private fun warningDirection(s: SectionProfile): Boolean? = if (warningSections().any { it.id == s.id }) {
        manualReversed ?: LegMatch.reversed(s, legStopNames()) ?: motionReversed
    } else LegMatch.reversed(s, legStopNames())

    private fun visibleTrackWarning(s: SectionProfile, w: TrackWarning): RestrictionTrackZone? {
        val zone = RestrictionTracks.resolve(s, w, stopPoints) ?: return null
        val label = w.trackLabel ?: return zone
        val current = trackBase()?.id == s.id
        val direction = warningDirection(s)
        val manual = inventoryManual?.takeIf { current && it.first == s.id }?.second
        val view = inventoryView.takeIf { current }
        val ranges = RestrictionTracks.rangesAt(s.trackRanges, zone.baseFromKm, zone.baseToKm, direction ?: false)
        if (ranges.isEmpty() || ranges.any { range ->
                val selected = when {
                    view?.range == range -> view.selected
                    manual != null && manual in range.labels -> manual
                    direction != null -> resolveTrackInventory(range, direction, restrictionTrainParity(train?.number), directionKnown = true).selected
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

    /** Правка ограничения, лежащего не на выбранном участке (или без участка): так же, как в «Ограничениях поезда». */
    fun saveJournalEdit(e: RestrictionPass, w: TrackWarning): String? {
        val j = journal ?: return "Не удалось сохранить предупреждение."
        val store = warningStore ?: return "Не удалось сохранить предупреждение."
        val placed = prepareRestrictionEdit(e, w, warningSection(e.sectionId), stopPoints)
            ?: return "Проверьте километры выбранного пути или откройте участок на карте."
        if (runCatching { applyRestrictionEdit(j, store, e, placed, nowMs()) }.isFailure) return "Не удалось сохранить предупреждение."
        reloadJournal()
        scope.launch { refreshJournal() }
        return null
    }

    /** Действующие ограничения этого поезда на выбранном участке (то, что в журнале поезда с этим участком). */
    val activeList: List<TrackWarning>
        get() {
            val ids = warningSections().map { it.id }.toSet()
            if (train == null) return history.filter { it.sectionId in ids && isWarningActive(it.id) }
            return journalEntries.filter { it.sectionId in ids }.map(::warningOf)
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

    /** Прошлые ограничения участка: были добавлены раньше, сейчас на поезде не действуют. */
    val pastWarnings: List<TrackWarning>
        get() {
            return history.filterNot { isWarningActive(it.id) }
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

    fun voices(): List<android.speech.tts.Voice> = voice?.voices().orEmpty()
    fun applyVoice() { voice?.apply() }
    fun testVoice() {
        voice?.apply()
        voice?.speak(com.z_company.domain.track.WarnPhrases.speedLimit(45, 5, 40))
    }

    /** Синхронизация с хранилищами: история участка и журнал поезда; зовётся при смене участка и опросом (журнал меняют и другие экраны). */
    private fun syncWarnings() {
        val s = section ?: return
        if (historySectionId != s.id) {
            historySectionId = s.id
            spokenAt.clear()
            crossingSpoken.clear()
            passes.reset()
            voiceStates.clear()
            brakeDepartKey = ""
            constSpokenKey = ""
            dwellStartMs = 0L
            dwellStationKm = Double.NaN
            wasAtStation = false
            reloadWarningHistory()
        }
        if (train != null) {
            scope.launch { refreshJournal() }
        } else {
            val keys = warningSections().map(::warningsKeyFor).toSet()
            if (mapActiveByKey.keys != keys) {
                mapActiveByKey = keys.associateWith { warningStore?.mapActiveIds(it).orEmpty() }
            }
        }
    }

    private fun reloadWarningHistory() {
        history = warningSections().flatMap { warningStore?.loadAll(it.id).orEmpty() }.distinctBy { it.id }
    }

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
            val result = withContext(Dispatchers.Default) { reconcile(s, t, j) }
            if (result.entries != journalEntries) journalEntries = result.entries
            loadWarningSections(result.entries)
            if (result.history != null && warningSections().any { it.id == s?.id }) reloadWarningHistory()
            if (result.rejected.isNotEmpty()) notice = RejectNotice(result.rejected)
        } finally {
            refreshing = false
        }
    }

    private val requestedSections = HashSet<String>()

    private fun restrictionSection(): SectionProfile? {
        val names = restrictionLegNames()
        if (names.size < 2) return null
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

    private fun reconcile(s: SectionProfile?, t: ProfileTrain, j: com.z_company.domain.track.RestrictionJournalStore): Reconciled {
        var entries = runCatching { j.forTrain(t.id) }.getOrDefault(emptyList())
        if (s == null) return Reconciled(entries, null, emptyList())
        val rejected = mutableListOf<String>()
        val onSection = mutableListOf<TrackWarning>()
        var changed = false
        for (e in entries) {
            if (e.tracked && e.sectionId != s.id) continue
            if (!e.tracked && (s.kmMarks.isEmpty() || e.startAbsKm == null || e.endAbsKm == null)) continue
            val w = warningOf(e).copy(sectionId = s.id)
            if (w.trackLabel != null) {
                onSection += w
                continue
            }
            val r = TrackWarnings.resolve(s, w, stopPoints)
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
        val key = warningsKeyFor(s)
        var hist: List<TrackWarning>? = null
        if (store != null) {
            val known = store.loadAll(s.id)
            val missing = onSection.filter { w -> known.none { it.id == w.id } }
            if (missing.isNotEmpty()) store.save(key, store.load(key, s.id) + missing)
            hist = if (missing.isEmpty()) known else store.loadAll(s.id)
        }
        return Reconciled(entries, hist, rejected)
    }

    /** Предупреждение уже проследовано этим поездом (есть записанные время и скорость): при снятии их надо предупредить об удалении. */
    fun hasPassData(id: String): Boolean = journalEntries.firstOrNull { it.warningId == id }?.hasData == true

    private fun reloadJournal() {
        val t = train ?: return
        val j = journal ?: return
        journalEntries = runCatching { j.forTrain(t.id) }.getOrDefault(journalEntries)
    }

    private fun attachToTrain(w: TrackWarning): Boolean {
        val t = train ?: return false
        val j = journal ?: return false
        val saved = runCatching {
            val old = j.peek(t.id, w.id)
            val now = maxOf(nowMs(), (old?.updatedAt ?: 0L) + 1)
            if (old != null && !old.isDeleted) return@runCatching
            j.upsert(RestrictionPass.planned(t.id, t.routeId, w, now, t.lengthM))
        }.isSuccess
        reloadJournal()
        return saved
    }

    private fun setMapWarningActive(w: TrackWarning, active: Boolean) {
        val s = warningSection(w.sectionId) ?: return
        val key = warningsKeyFor(s)
        val store = warningStore ?: return
        mapActiveByKey = mapActiveByKey + (key to store.setMapActive(key, w.id, active))
    }

    private fun detachFromTrain(id: String) {
        val t = train ?: return
        val j = journal ?: return
        runCatching {
            val cur = j.peek(t.id, id) ?: return@runCatching
            j.remove(t.id, id, maxOf(nowMs(), cur.updatedAt + 1))
        }
        reloadJournal()
    }

    private fun refreshSnapshot(w: TrackWarning) {
        val t = train ?: return
        val j = journal ?: return
        runCatching {
            val cur = j.get(t.id, w.id) ?: return@runCatching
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
        reloadJournal()
    }

    /** Предупреждение, открытое для редактирования (нажатие на карточку на карте или на зону на профиле). */
    var editingWarning by mutableStateOf<TrackWarning?>(null)
        private set
    /** Ограничение на другом участке плеча (или без участка), открытое для правки: форма та же, что в «Ограничениях поезда». */
    var editingEntry by mutableStateOf<RestrictionPass?>(null)
        private set

    fun editWarning(id: String) {
        val own = (activeList + pastWarnings).firstOrNull { it.id == id }
        if (own != null) { editingWarning = own; return }
        editingEntry = journalEntries.firstOrNull { it.warningId == id }
    }

    fun closeWarningEdit() { editingWarning = null; editingEntry = null }

    /** Убрать из «Ограничений поезда»-образного списка запись, открытую в [editingEntry]. */
    fun removeEntry(e: RestrictionPass) { if (editingEntry?.warningId == e.warningId) editingEntry = null; deleteWarning(e.warningId) }

    /** Правка: история участка обновляется во всех ключах, снимок в журнале поезда (если ограничение действует) - тоже. */
    fun updateWarning(w: TrackWarning) {
        warningStore?.updateEverywhere(w)
        reloadWarningHistory()
        spokenAt.remove(w.id)
        passes.forget(w.id)
        refreshSnapshot(w)
    }

    fun saveProfileWarning(owner: SectionProfile, warning: TrackWarning, editing: Boolean): String? {
        if (!editing && warningSections().none { it.id == owner.id && it.axisHash == owner.axisHash }) {
            return "Участок изменился. Выберите место заново."
        }
        if (warning.trackLabel != null && train != null && owner.id.startsWith("virtual:")) {
            return "Откройте конкретный участок пути, чтобы сохранить предупреждение с номером пути."
        }
        val zone = RestrictionTracks.resolve(owner, warning, stopPoints)
        if (zone == null) return if (warning.trackLabel != null)
            "Укажите километры в пределах доступного профиля выбранного пути."
        else TrackWarnings.resolve(owner, warning, stopPoints)?.let { TrackWarnings.UNKNOWN_KM_MESSAGE }
            ?: "Такого километра нет на этом участке."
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
    private fun addWarning(resolved: ResolvedWarning): String? {
        val w = resolved.warning
        val visible = section ?: return "Участок изменился. Выберите место заново."
        val s = warningSections().firstOrNull { it.id == w.sectionId } ?: return "Участок изменился. Выберите место заново."
        if (usesFactWarningPlaces) {
            val range = factWarningRange(visible, reversed) ?: return "Границы участка по факту пока не определены."
            if (!FactRoute.containsAheadEnd(range, resolved.fromKm, resolved.toKm, reversed)) {
                return "Предупреждение выходит за пределы отрезка впереди поезда."
            }
        }
        val store = warningStore ?: return "Не удалось сохранить предупреждение."
        val k = warningsKeyFor(s)
        if (train != null && !attachToTrain(w)) return "Не удалось сохранить предупреждение."
        store.save(k, (store.load(k, s.id) + w).distinctBy { it.id })
        reloadWarningHistory()
        offeredSections = offeredSections + k
        if (train == null) setMapWarningActive(w, true)
        return null
    }

    /** Убрать ограничение с поезда (из «Ограничений поезда» его тоже не будет, записанные время и скорость - тоже); в истории участка оно остаётся. */
    fun deleteWarning(id: String) {
        if (editingWarning?.id == id) editingWarning = null
        passes.forget(id)
        if (train != null) detachFromTrain(id)
        else history.firstOrNull { it.id == id }?.let { setMapWarningActive(it, false) }
    }

    /** Стереть прошлое ограничение из истории участка. */
    fun forgetPast(id: String) {
        val w = history.firstOrNull { it.id == id } ?: return
        warningStore?.removeEverywhere(w.sectionId, id)
        reloadWarningHistory()
    }

    /** Сделать прошлое ограничение действующим на этом поезде. */
    fun activatePast(id: String) {
        val w = history.firstOrNull { it.id == id } ?: return
        passes.forget(id)
        if (train != null) attachToTrain(w)
        else setMapWarningActive(w, true)
        warningsKey?.let { offeredSections = offeredSections + it }
    }

    /** Применить выбранные из прошлых предупреждений (пустой набор - не нужны). */
    fun answerOffer(ids: Set<String>) {
        val k = warningsKey ?: return
        offeredSections = offeredSections + k
        declineKey()?.let { declineStore?.add(it); declinedOffers = declinedOffers + it }
        ids.forEach { activatePast(it) }
    }

    /** Озвучка на подходе: один раз за [WarningVoiceSettings.distanceM] до зоны, затем с периодом повтора, пока зона впереди. */
    private fun announceWarnings(p: LivePosition?, nowMs: Long) {
        val settings = voiceSettings ?: return
        val v = voice ?: return
        if (!settings.enabled || categoryOff(com.z_company.domain.track.VoiceCategory.DU61) || p == null || p.offRoute || !p.locked) return
        val dir = if (reversed) -1 else 1
        if (dir != passDir) { passDir = dir; passes.reset() }
        var progressed = false
        activeWarnings.forEach { r ->
            // Заход головы и (у ограничения скорости) выход всей длиной поезда; вход в зону озвучивается один раз.
            // Порядок речи задаёт очередь голоса: заход, затем впереди лежащее, затем выход, затем «больше предупреждений нет».
            passes.update(r, p.kmAxis, dir, trainLengthKm).forEach { e ->
                progressed = true
                when (e) {
                    com.z_company.domain.track.WarningEvent.ENTER -> v.speak(r.warning.spokenEnterPhrase(), com.z_company.domain.track.WarningSpeechPriority.ENTER)
                    com.z_company.domain.track.WarningEvent.EXIT -> r.warning.spokenExitPhrase()?.let { v.speak(it, com.z_company.domain.track.WarningSpeechPriority.EXIT) }
                }
            }
            val d = TrackWarnings.distanceAheadM(r, p.kmAxis, dir)
            val id = r.warning.id
            if (d == null || d > settings.distanceM * 1.15) { spokenAt.remove(id); return@forEach }
            if (d > settings.distanceM) return@forEach
            val last = spokenAt[id]
            val due = last == null || (settings.repeatSec > 0 && nowMs - last >= settings.repeatSec * 1000L)
            if (due) {
                spokenAt[id] = nowMs
                v.speak(r.warning.spokenPhrase(TrackWarnings.roundedMeters(d)), com.z_company.domain.track.WarningSpeechPriority.AHEAD)
            }
        }
        // Последнее предупреждение проследовано (в этом такте что-то закончилось и больше впереди ничего нет): один раз сообщаем.
        if (progressed && activeWarnings.isNotEmpty() && activeWarnings.all { passes.isDone(it.warning.id) }) {
            v.speak(com.z_company.domain.track.WarnPhrases.duNoMore(), com.z_company.domain.track.WarningSpeechPriority.NO_MORE)
        }
    }

    /**
     * «Впереди переезд»: один раз на подходе (за [WarningVoiceSettings.distanceM], но не дальше 1000 м); снова - только после того,
     * как переезд остался позади или поезд ушёл от него дальше запаса. Голос и его настройки те же, что у предупреждений.
     */
    private fun announceCrossings(p: LivePosition?, nowMs: Long) {
        val settings = voiceSettings ?: return
        val v = voice ?: return
        val s = section ?: return
        if (!settings.enabled || categoryOff(com.z_company.domain.track.VoiceCategory.CROSSINGS) || p == null || p.offRoute || !p.locked || s.crossings.isEmpty()) return
        val dir = if (reversed) -1 else 1
        val limitM = settings.category(com.z_company.domain.track.VoiceCategory.CROSSINGS).distanceM.coerceAtMost(1000).toDouble()
        val track = signalTrack
        val hasSignals = s.signals.isNotEmpty()
        s.crossings.filter { it.visibleFor(track, hasSignals) }.forEach { c ->
            val id = "${s.id}|${c.km}"
            val dM = (c.km - p.kmAxis) * dir * 1000.0
            val st = voiceState("cross|$id", com.z_company.domain.track.VoiceCategory.CROSSINGS)
            if (dM < -50.0 || dM > limitM * 1.15) { crossingSpoken.remove(id); st.reset(); return@forEach }
            if (dM in 0.0..limitM && st.shouldSpeak(nowMs, dM)) {
                val phrase = if (dM < 150.0) com.z_company.domain.track.WarnPhrases.crossing(0)
                else com.z_company.domain.track.WarnPhrases.crossing(TrackWarnings.roundedMeters(dM))
                v.speak(phrase, com.z_company.domain.track.WarningSpeechPriority.AHEAD)
            }
        }
    }

    /**
     * Все новые оповещения (пробы тормозов, константные скорости) из одного такта: [announceBrakeTests] - подход к месту
     * опробования; [announceBrakeDeparture] - проба при отправлении со стоянкой сверх порога; [announcePermanentSpeed] -
     * константная скорость после проследования станции и предупреждение о смене.
     */
    private fun announceVoiceAlerts(p: LivePosition?, speedKmh: Double?, nowMs: Long) {
        val v = voice ?: return
        val s = section ?: return
        if (voiceSettings?.enabled != true || p == null || p.offRoute || !p.locked) return
        val dir = if (reversed) -1 else 1
        announceBrakeTests(v, s, p, dir, nowMs)
        announceBrakeDeparture(v, s, p, dir, speedKmh, nowMs)
        announcePermanentSpeed(v, s, p, dir, nowMs)
    }

    /** «Через N метров место опробования тормозов» — по настройкам категории «Места опробования тормозов». */
    private fun announceBrakeTests(v: WarningVoice, s: SectionProfile, p: LivePosition, dir: Int, nowMs: Long) {
        if (categoryOff(com.z_company.domain.track.VoiceCategory.BRAKE_TESTS) || s.brakeTests.isEmpty()) return
        val cat = voiceSettings!!.category(com.z_company.domain.track.VoiceCategory.BRAKE_TESTS)
        val test = com.z_company.domain.track.VoiceTriggers.brakeTestAhead(s.brakeTests, p.kmAxis, dir) ?: return
        val dM = com.z_company.domain.track.VoiceTriggers.brakeTestDistanceM(test, p.kmAxis, dir)
        val st = voiceState("brake|${s.id}|${test.km}|$dir", com.z_company.domain.track.VoiceCategory.BRAKE_TESTS)
        if (st.shouldSpeak(nowMs, dM)) {
            v.speak(com.z_company.domain.track.VoiceTriggers.brakeApproachPhrase(TrackWarnings.roundedMeters(dM)),
                com.z_company.domain.track.WarningSpeechPriority.AHEAD)
        }
    }

    /**
     * Проба при отправлении. Стоянка — только записанные времена станции из «Поезда» (авто за 1–2 минуты или вручную);
     * GPS-замер стоянки НИКОГДА не подставляется в решение (решение владельца: ошибочный фолбэк опаснее тишины).
     * Правила: **начальная станция плеча** (первая в списке «Поезда») — проба объявляется всегда при отправлении;
     * **промежуточные** — только если стоянка (отправление − прибытие) превысила лимит (20 мин пассажирский / 30 мин
     * остальные). Место ищется **на перегоне, в который выехали**: нет пробы на этом перегоне — молчим, но цепочка
     * отправления живёт, и когда поезд войдёт в следующий перегон с местом опробования — там объявим.
     */
    private fun announceBrakeDeparture(v: WarningVoice, s: SectionProfile, p: LivePosition, dir: Int, speedKmh: Double?, nowMs: Long) {
        if (categoryOff(com.z_company.domain.track.VoiceCategory.BRAKE_TESTS) || s.brakeTests.isEmpty()) {
            dwellStartMs = 0L
            return
        }
        val moving = (speedKmh ?: 0.0)
        if (moving < 5.0) {
            // Новая стоянка: сбрасываем и старую цепочку отправления (у новой стоянки свои правила).
            if (dwellStartMs == 0L) {
                dwellStartMs = nowMs
                dwellStationKm = s.stations.minByOrNull { kotlin.math.abs(it.km - p.kmAxis) }?.km ?: Double.NaN
                pendingDepartStation = null
                brakeDepartKey = ""
            }
            return
        }
        // Момент отправления: скорость вошла в 10–20 км/ч после стоянки — начинаем цепочку (место ищем по мере хода).
        if (dwellStartMs != 0L) {
            val stationKm = dwellStationKm
            dwellStartMs = 0L
            dwellStationKm = Double.NaN
            if (moving in 10.0..20.0) {
                val stationName = s.stations.firstOrNull { it.km == stationKm }?.name
                if (stationName != null) {
                    pendingDepartStation = stationName
                    pendingDepartAtMs = nowMs
                    pendingEligible = null
                }
            }
            return
        }
        // Цепочка отправления активна: ждём записанных времён (или убеждаемся в начальной станции), ищем перегон с пробой.
        val pending = pendingDepartStation ?: return
        if (pendingEligible == null) {
            if (nowMs - pendingDepartAtMs > 10 * 60_000L) { pendingDepartStation = null; return } // времена так и не записались
            val trainStations = train?.stations.orEmpty()
            val recorded = trainStations.firstOrNull { com.z_company.domain.track.SectionPicker.sameStation(it.name, pending) }
            if (recorded == null) return // станции нет в «Поезде» (плечо не выбрано?) — ждём, вдруг подтянется
            val firstStation = trainStations.minByOrNull { it.orderIndex }
                ?.let { com.z_company.domain.track.SectionPicker.sameStation(it.name, recorded.name) } == true
            pendingEligible = if (firstStation) true else {
                val a = recorded.timeArrival
                val d = recorded.timeDeparture
                if (a == null || d == null) return // ждём записи времён (автофиксация с опозданием)
                val passenger = com.z_company.domain.track.PermanentSpeedCategory.PASSENGER == permanentSpeedCategory
                d - a >= com.z_company.domain.track.VoiceTriggers.dwellThresholdMs(passenger)
            }
            if (pendingEligible == false) { pendingDepartStation = null; return } // стоянка не превысила лимит — тишина
        }
        // Перегон, в котором поезд находится сейчас: станции оси позади и впереди по ходу; проба должна лежать на нём.
        val stKm = s.stations.map { it.km }.sorted()
        val behind = stKm.filter { if (dir >= 0) it <= p.kmAxis + 1e-9 else it >= p.kmAxis - 1e-9 }
            .let { if (dir >= 0) it.maxOrNull() else it.minOrNull() }
        val ahead = stKm.filter { if (dir >= 0) it > p.kmAxis - 1e-9 else it < p.kmAxis + 1e-9 }
            .let { if (dir >= 0) it.minOrNull() else it.maxOrNull() }
        val test = com.z_company.domain.track.VoiceTriggers.brakeTestAhead(s.brakeTests, p.kmAxis, dir, ahead)
            ?.takeIf { t -> behind == null || (t.km - behind) * dir > 1e-9 } ?: return // на этом перегоне пробы нет — ждём следующего
        val key = "${s.id}|${test.km}|$dir"
        if (key == brakeDepartKey) return
        brakeDepartKey = key
        pendingDepartStation = null
        pendingEligible = null
        val abs = com.z_company.domain.track.KmMarks.toAbs(s.kmMarks, test.km) ?: return
        val (km, pk) = TrackWarnings.split(abs)
        val phrase = com.z_company.domain.track.WarnPhrases.brakeDeparture(test.railKm ?: km, test.picket ?: pk)
        v.speak(phrase, com.z_company.domain.track.WarningSpeechPriority.ENTER)
    }

    /** Цепочка отправления: станция, с которой ушли; момент; решение «объявлять» (null — ещё не решено: ждём времена). */
    private var pendingDepartStation: String? = null
    private var pendingDepartAtMs = 0L
    private var pendingEligible: Boolean? = null

    /**
     * Константная скорость: после проследования станции — «На этом перегоне постоянная скорость…» (одинаковая на весь перегон)
     * или «…до N километра, M пикета, далее S2» (первая смена); далее по настройкам — предупреждение о приближении к смене.
     */
    private fun announcePermanentSpeed(v: WarningVoice, s: SectionProfile, p: LivePosition, dir: Int, nowMs: Long) {
        if (categoryOff(com.z_company.domain.track.VoiceCategory.PERMANENT_SPEED)) { wasAtStation = false; return }
        // Проследование станции: были «на станции» (в 300 м от точки станции) и ушли.
        val near = s.stations.minByOrNull { kotlin.math.abs(it.km - p.kmAxis) }
        val atStation = near != null && kotlin.math.abs(near.km - p.kmAxis) < 0.3
        val departed = wasAtStation && !atStation
        wasAtStation = atStation
        if (departed) {
            val key = "${s.id}|${near?.km}|$dir"
            if (key != constSpokenKey) {
                val phrase = constSpeedIntroPhrase(s)
                if (phrase != null) {
                    constSpokenKey = key
                    v.speak(phrase, com.z_company.domain.track.WarningSpeechPriority.AHEAD)
                }
            }
        }
        // Предупреждение о смене скорости впереди.
        permanentSpeedChanges.forEach { ch ->
            val before = ch.before ?: return@forEach
            val after = ch.after ?: return@forEach
            val dM = (ch.axisKm - p.kmAxis) * dir * 1000.0
            val st = voiceState("spd|${s.id}|${ch.axisKm}|$dir", com.z_company.domain.track.VoiceCategory.PERMANENT_SPEED)
            if (st.shouldSpeak(nowMs, dM)) {
                val phrase = if (dM < 1000.0) com.z_company.domain.track.WarnPhrases.constChangeM(TrackWarnings.roundedMeters(dM), before, after)
                else com.z_company.domain.track.WarnPhrases.constChange((dM / 1000.0).toInt().coerceAtLeast(1), before, after)
                v.speak(phrase, com.z_company.domain.track.WarningSpeechPriority.AHEAD)
            }
        }
    }

    /** Вставка константной скорости для перегона, на который только что отправились; null - данных нет. */
    private fun constSpeedIntroPhrase(s: SectionProfile): com.z_company.domain.track.WarnPhrase? {
        val speed = permanentSpeedKmh ?: return null
        val changes = permanentSpeedChanges
        if (changes.isEmpty()) return com.z_company.domain.track.WarnPhrases.constSpeed(speed)
        val ch = changes.first()
        val before = ch.before ?: return com.z_company.domain.track.WarnPhrases.constSpeed(speed)
        val after = ch.after ?: return null // после границы данных нет — подходящей фразы нет
        val abs = com.z_company.domain.track.KmMarks.toAbs(s.kmMarks, ch.axisKm) ?: return null
        val (km, pk) = TrackWarnings.split(abs)
        return com.z_company.domain.track.WarnPhrases.constZone(km, pk, before, after)
    }

    /** Начало замера пройденного расстояния: точка, где нажали «Линейку». Положение на оси участка запоминается, если привязка была. */
    private class MeasureStart(val sectionId: String?, val axisKm: Double?, val fix: GeoFix)
    private var measureFrom by mutableStateOf<MeasureStart?>(null)

    /** Панель замера показана (кнопка-линейка в шапке); сам замер запускает «Старт» на панели. */
    var measureShown by mutableStateOf(false)
        private set

    fun toggleMeasurePanel() {
        if (measureShown) { resetMeasure(); measureShown = false } else measureShown = true
    }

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
    }

    /** «Стоп»: перестать считать, число остаётся на экране. */
    fun stopMeasure() {
        if (measureFrom != null) measureStopped = true
    }

    /** «Сброс»: убрать замер; следующий - «Старт». */
    fun resetMeasure() {
        measureFrom = null
        measuredM = null
        measureApprox = false
        measureStopped = false
    }

    private fun updateMeasure(fix: GeoFix, p: LivePosition?) {
        val from = measureFrom ?: return
        if (measureStopped) return
        val onAxis = from.axisKm != null && from.sectionId == section?.id && p != null && !p.offRoute && p.locked
        if (onAxis) {
            measuredM = abs(p!!.kmAxis - from.axisKm!!) * 1000.0
            measureApprox = false
        } else {
            val dLat = (fix.latitude - from.fix.latitude) * com.z_company.domain.track.FlatMetric.M_PER_DEG_LAT
            val dLon = (fix.longitude - from.fix.longitude) * com.z_company.domain.track.FlatMetric.kx(fix.latitude)
            measuredM = kotlin.math.sqrt(dLat * dLat + dLon * dLon)
            measureApprox = true
        }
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

    /** Чётность направления движения по светофорам участка; null - светофоров нет. */
    val parity: TravelParity? get() = section?.let { SignalRules.parity(it.signals, signalsKm, travelAxisDir) }

    /** На автомате выбираем светофоры по их ориентации на каждом отрезке. */
    val shownSignals: List<TrackSignal>
        get() {
            val s = section ?: return emptyList()
            val manualTrack = manualSignalTrack
            return if (manualTrack != null) s.signals.filter { it.track == manualTrack }
            else SignalRules.visibleForTravel(s.signals, travelAxisDir, defaultSignalTrack)
        }

    /** Ближайшие светофоры впереди по ходу (для строки «Сейчас»). */
    fun signalsAhead(limit: Int = 2): List<SignalAhead> {
        val pos = position?.takeIf { !it.offRoute } ?: return emptyList()
        return SignalRules.aheadOnAxis(shownSignals, pos.kmAxis, travelAxisDir, limit)
    }

    /** Плечо поезда заполнено (есть отправление и прибытие). */
    val hasLeg: Boolean get() = legStopNames().size >= 2

    /** Подходит ли выбранный участок плечу; null - плеча нет. */
    val fitsLeg: Boolean? get() = section?.let { LegMatch.fits(it, legStopNames()) }

    /**
     * Название для карточки профиля: показ не всегда совпадает с именем участка. Плечо собрано из графа -
     * своё имя; профиль обрезан по плечу - «Плечо: От — До»; обрезан «по факту» (без плеча, до развилки) -
     * «Маршрут по факту»; иначе null - оставить имя участка (как было).
     */
    val profileTitle: String?
        get() {
            val l = live ?: return null
            val names = legStopNames()
            // Условия считаются заново (дёшево): чтение legAxisRange отставало на пересчёт - заголовок врал один выбор.
            return when {
                l.section.id.startsWith("virtual:") -> l.section.name
                names.size >= 2 && LegMatch.axisRange(l.section, names) != null -> "Плечо: ${names.first()} — ${names.last()}"
                // Без плеча имя автоматически найденного участка не должно выглядеть как
                // сохранённое плечо (например, «СПб через Верево»). Чипы ниже отдельно
                // показывают направления после ближайшей развилки.
                names.size < 2 && manualId == null -> "Маршрут по факту"
                else -> null
            }
        }

    val emptyReason: ProfileEmpty?
        get() = when {
            needLogin -> ProfileEmpty.NEED_LOGIN
            !loaded -> ProfileEmpty.LOADING
            summaries.isEmpty() && sections.isEmpty() -> ProfileEmpty.NO_SECTIONS
            section == null && !hasFix -> ProfileEmpty.NO_LOCATION
            section == null && loadingNear -> ProfileEmpty.LOADING
            section == null && offRails == true -> ProfileEmpty.OFF_RAILS
            section == null -> ProfileEmpty.NO_NEARBY
            inventoryUnavailable -> ProfileEmpty.TRACK_UNAVAILABLE
            !hasFix && (trackBase()?.trackDivergences?.isNotEmpty() == true || trackBase()?.trackRanges?.isNotEmpty() == true) -> ProfileEmpty.NO_LOCATION
            unresolvedTrackInside || trackChoiceView?.available == false -> ProfileEmpty.TRACK_CHOICE
            section?.hasProfile != true -> ProfileEmpty.NO_DATA
            else -> null
        }

    private var elevationCache: Pair<String, ElevationLine>? = null

    /** Линия высот выбранного участка (кэшируется по id и версии элементов). */
    fun elevation(): ElevationLine? {
        val s = section ?: return null
        val key = s.id + s.axisHash + s.elements.size
        elevationCache?.takeIf { it.first == key }?.let { return it.second }
        return ElevationLine.fromElements(s.elements).also { elevationCache = key to it }
    }

    /** Список участков: сначала с диска (мгновенно, без сети), затем обновление. Оси подгружаются по положению ([ensureNear]). */
    suspend fun load() {
        needLogin = com.z_company.repository.remote_rest.RemoteRestClient.advisorBearerToken().isNullOrBlank()
        if (needLogin) {
            summaries = emptyList()
            sections = emptyList()
            loaded = true
            return
        }
        summaries = withContext(Dispatchers.Default) { repo.summaries(refresh = false) }
        if (summaries.isNotEmpty()) loaded = true
        val fresh = withContext(Dispatchers.Default) { repo.summaries(refresh = true) }
        if (fresh.isNotEmpty() || summaries.isEmpty()) summaries = fresh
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
        scope.launch {
            // Сначала то, что уже сохранено на устройстве (мгновенно, без сети), потом - докачка/обновление: при слабой сети профиль
            // появляется сразу из кэша, а не после таймаута запроса.
            val cachedNear = runCatching { withContext(Dispatchers.Default) { repo.sectionsNear(fix.latitude, fix.longitude, cacheOnly = true) } }
                .getOrDefault(emptyList())
            if (cachedNear.isNotEmpty()) { merge(cachedNear); rebuild() }
            val found = runCatching { withContext(Dispatchers.Default) { repo.sectionsNear(fix.latitude, fix.longitude) } }.getOrDefault(emptyList())
            merge(found)
            // Пусто (сбой сети/сервера или правда нет участков рядом): центр не запоминаем - через 30 с попробуем снова, а не ждём
            // сдвига на 2 км (раньше сбой оставлял профиль пустым до повторного входа в карту).
            if (found.isNotEmpty() || cachedNear.isNotEmpty()) { nearCenter = fix; nearRetryAtMs = 0L }
            else nearRetryAtMs = System.currentTimeMillis() + NEAR_RETRY_MS
            loadingNear = false
            rebuild()
        }
    }

    private var nearRetryAtMs = 0L

    private var legStationsKey: String? = null
    private var legStationsCache: List<com.z_company.domain.track.SectionStation> = emptyList()

    /**
     * Станции для подписей профиля: станции участка плюс станции плеча поезда (в том числе промежуточные, загруженные в справочник),
     * которых на участке ещё нет: их координаты проецируются на ось (не дальше [LEG_STATION_MAX_OFFSET_M] от неё).
     */
    fun stationsOnProfile(section: SectionProfile): List<com.z_company.domain.track.SectionStation> {
        val pts = stopPoints
        if (pts.isEmpty()) return section.stations
        val key = "${section.id}|${section.axisHash}|${pts.joinToString(",") { it.name }}"
        if (key != legStationsKey) {
            val extra = pts.filter { p -> section.stations.none { SectionPicker.sameStation(it.name, p.name) } }.mapNotNull { p ->
                val hit = section.axis.locator.project(p.latitude, p.longitude) ?: return@mapNotNull null
                if (hit.offsetM > LEG_STATION_MAX_OFFSET_M) null
                else com.z_company.domain.track.SectionStation(hit.kmM / 1000.0, p.name, p.latitude, p.longitude)
            }
            legStationsCache = (section.stations + extra).sortedBy { it.km }
            legStationsKey = key
        }
        return legStationsCache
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

    fun onFix(fix: GeoFix?, speedKmh: Double?, timeMs: Long) {
        lastFix = fix
        hasFix = fix != null
        if (fix == null) return
        ensureNear(fix)
        if (section == null || position?.offRoute == true) checkRails(fix, timeMs) else offRails = false
        if (sections.isEmpty()) return
        ensureGraph()
        if (manualId == null && activeTrackChoice == null) autoPick(fix)
        trackBase()?.let { updateTrackChoice(it, fix) }
        ensureLive()
        val l = live ?: return
        val p = l.onFix(timeMs, fix.latitude, fix.longitude, speedKmh, fix.accuracyMeters)
        position = p
        detectMotionDirection(p)
        if (inventoryUnavailable) return
        refreshAxisRange()
        updateMeasure(fix, p)
        syncWarnings()
        announceWarnings(p, timeMs)
        announceCrossings(p, timeMs)
        announceVoiceAlerts(p, speedKmh, timeMs)
        // Участок выбран автоматически, а мы вне его оси - возможно, поезд уехал на другой участок: подберём заново.
        if (manualId == null && activeTrackChoice == null && p?.offRoute == true) autoPick(fix, force = true)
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
            val r = runCatching { lookup.nearestAlongRail(fix.latitude, fix.longitude, 500.0, emptyList()) }.getOrNull()
            offRails = when (r) {
                is com.z_company.domain.util.RailLookupResult.NoStation -> if (r.reason == "off_rails") true else false
                is com.z_company.domain.util.RailLookupResult.Found -> false
                else -> null
            }
        }
    }

    /** Пользователь выбрал участок: автоподбор отключается, пока не вызван [useAuto]. Ось незагруженного участка подгружается. */
    fun choose(id: String) {
        chooseError = null
        if (sections.any { it.id == id }) { applyChoice(id); return }
        scope.launch {
            val loadedSection = runCatching { withContext(Dispatchers.Default) { repo.section(id, refresh = false) } }.getOrNull()
            if (loadedSection == null) {
                chooseError = if (repo.deviceRejected) "Не удалось зарегистрировать защищённый ключ устройства: загрузка новых профилей недоступна."
                else if (repo.rateLimited) "Сервер временно ограничил загрузку профилей путей. Повторите через несколько минут."
                else "Не удалось загрузить участок. Проверьте интернет."
            } else {
                merge(listOf(loadedSection))
                applyChoice(id)
            }
        }
    }

    private fun applyChoice(id: String) {
        manualId = id
        manualSignalTrack = null
        manualReversed = null
        motionReversed = null
        trainFlipped = false
        resetMotion()
        refreshTrackChoice()
    }

    fun useAuto() {
        chooseError = null
        manualSignalTrack = null
        manualId = null
        manualReversed = null
        motionReversed = null
        trainFlipped = false
        resetMotion()
        lastFix?.let { autoPick(it, force = true) }
        refreshTrackChoice()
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
        val tailSide = ((trainLengthKm ?: 0.0) + 0.15).coerceIn(0.3, widthKm / 2)
        return if (trainFlipped) live.window(widthKm - tailSide, tailSide) else live.window(tailSide, widthKm - tailSide)
    }

    fun toggleDirection() {
        // Вид зеркалится сам (reversed): поезд идёт к +x вида, хвост слева - переворачивать хвост ещё раз нельзя (он вернётся на прежнюю сторону оси).
        manualReversed = !reversed
        // Поворот карты - новое направление: кнопка 1П/2П принимает стандартное для него состояние.
        manualSignalTrack = null
        refreshTrackChoice()
    }

    /** Направление по чётности: выбор пользователя («Чётное»/«Нечётное»), поверх плеча и движения. */
    fun chooseParity(target: TravelParity) {
        val s = section ?: return
        val dir = SignalRules.axisDir(s.signals, signalsKm, target) ?: return
        val wantReversed = dir < 0
        manualReversed = wantReversed
        manualSignalTrack = null
        refreshTrackChoice()
    }

    /** Вернуть автоматическое направление (по плечу поезда, а без плеча - по движению). */
    fun useAutoDirection() {
        manualSignalTrack = null
        if (manualReversed == null) return
        manualReversed = null
        motionReversed = null
        resetMotion()
        refreshTrackChoice()
    }

    /** Начальное положение 1П/2П: местная чётность движения, затем чётность номера поезда. */
    val defaultSignalTrack: SignalTrack
        get() = parity?.track ?: SignalRules.parityOfTrainNumber(train?.number)?.track ?: SignalTrack.ODD

    /** Какие светофоры показаны: выбранные вручную или по умолчанию. */
    val signalTrack: SignalTrack get() = manualSignalTrack ?: defaultSignalTrack

    fun chooseSignalTrack(track: SignalTrack) { manualSignalTrack = track }

    /**
     * Список для выбора: сверху участки плеча поезда, затем по расстоянию до положения (до оси - если ось загружена, иначе до
     * габарита), без положения - по названию; [query] - по названию и станциям (станции - у загруженных).
     */
    fun rows(query: String): List<SectionRow> {
        val fix = lastFix
        val q = query.trim().lowercase().replace('ё', 'е')
        val loadedById = sections.associateBy { it.id }
        fun n(t: String) = t.lowercase().replace('ё', 'е')
        return summaries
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
                val fits = loadedSection?.let { LegMatch.fits(it, stopNames) } ?: legGuess(sum)
                SectionRow(sum, dist, fits)
            }
            .sortedWith(
                compareBy<SectionRow> { if (it.fitsLeg == true) 0 else 1 }
                    .thenBy { it.distanceM ?: Double.MAX_VALUE }
                    .thenBy { it.summary.name },
            )
    }

    /** Участок ещё не загружен: плечо угадываем по названию (в нём обе крайние станции плеча); null - плеча нет или не видно. */
    private fun legGuess(sum: SectionSummary): Boolean? {
        if (stopNames.size < 2) return null
        val text = "${sum.name} ${sum.fromStation} ${sum.toStation}"
        return if (SectionPicker.mentions(text, stopNames.first()) && SectionPicker.mentions(text, stopNames.last())) true else null
    }

    private var legLoadKey: String? = null

    /** Участок плеча поезда среди загруженных; null - плеча нет или подходящего участка пока нет. */
    private fun legSectionId(): String? {
        val names = legStopNames()
        return if (names.size < 2) null else LegMatch.sections(sections, names).firstOrNull()?.id
    }

    /**
     * Плечо известно, а положения на участке нет (вне путей, GPS ещё не поймал): участки подгружаются у станций плеча и берётся тот,
     * что подходит плечу, - профиль показывается сразу. Один раз на набор станций плеча.
     */
    fun ensureLeg() {
        if (!loaded || needLogin || manualId != null) return
        val names = legStopNames()
        if (names.size < 2) return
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
        val id = legSectionId()
        if (id != null) {
            autoId = id
            rebuild()
            return
        }
        // Плечо не помещается в один участок - собрать виртуальный из графа стыков (развилки, «профиль по факту»).
        val key = names.joinToString("|")
        if (key == virtualLegKey) return
        scope.launch {
            val v = runCatching { buildVirtualLeg() }.getOrNull() ?: return@launch
            if (manualId != null || live != null) return@launch
            virtualLegKey = key
            virtualSection = v
            autoId = v.id
            rebuild()
        }
    }

    /** Владельцев рёбер докачиваем по одному, пока плечо не находится: не больше [VIRTUAL_LEG_MAX_LOADS] за прогон. */
    private val VIRTUAL_LEG_MAX_LOADS = 8

    private suspend fun buildVirtualLeg(): SectionProfile? {
        // Capture Compose-backed state on the caller (UI) dispatcher; graph search and
        // station-name matching can scan many edges and must not block the main thread.
        val names = legStopNames()
        val loadedSections = sections
        return withContext(Dispatchers.Default) {
            buildVirtualLegOnBackground(names, loadedSections)
        }
    }

    private suspend fun buildVirtualLegOnBackground(
        names: List<String>,
        loadedSections: List<SectionProfile>,
    ): SectionProfile? {
        if (names.size < 2) return null
        val g0 = runCatching { repo.graph() }.getOrNull()
        val graph = g0 ?: return null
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
        return VirtualSection.compose(p, byId, name = "Плечо: ${names.first()} — ${names.last()}")
    }

    private var legPrefetchKey: String? = null
    private var restrictionLoadKey: String? = null
    private val LEG_PREFETCH_MAX_POINTS = 16

    /** Загружает профиль выбранного плеча независимо от того, какой участок GPS показывает на карте. */
    fun ensureRestrictionLeg() {
        if (!loaded || needLogin || restrictionSection() != null) return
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
            for (p in legCorridor(stopPoints).take(LEG_PREFETCH_MAX_POINTS)) {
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

    private fun autoPick(fix: GeoFix, force: Boolean = false) {
        // Превью выбранной ветки держим до входа на неё - GPS-подбор его не подменяет.
        if (branchPreview != null) return
        if (!force && autoId != null && live?.position?.offRoute != true) return
        val names = legStopNames()
        val axes = sections.flatMap { section -> listOf(section.axis) + section.trackDivergences.flatMap { d -> d.tracks.values.map { it.profile.axis } } }
        val owners = sections.flatMap { section -> (listOf(section.axis) + section.trackDivergences.flatMap { d -> d.tracks.values.map { it.profile.axis } }).map { it.sectionId to section.id } }.toMap()
        val near = SectionPicker.nearest(axes, fix.latitude, fix.longitude, limit = axes.size.coerceAtLeast(1))
            .map { it.copy(sectionId = owners[it.sectionId] ?: it.sectionId) }.distinctBy { it.sectionId }.take(10)
        // Ни одного участка рядом с положением (GPS вне путей или локации нет): держимся за плечо/виртуальный участок.
        if (near.isEmpty()) { autoId = legSectionId() ?: virtualSection?.id ?: autoId; return }
        // Среди близких предпочитаем участок, на котором есть станции плеча.
        val legIds = LegMatch.sections(near.mapNotNull { m -> sections.firstOrNull { it.id == m.sectionId } }, names).map { it.id }.toSet()
        val pick = near.firstOrNull { it.sectionId in legIds } ?: near.first()
        // Текущий участок всё ещё рядом и плечу не уступает - держимся его: GPS «Слабый GPS» дёргается между
        // коллинеарными участками (одно место - разные км), прыжки давали мигание профиля.
        val chosen = when {
            pick.sectionId in legIds -> pick
            // Текущий участок ещё рядом - держимся его (см. выше).
            autoId != null && near.any { it.sectionId == autoId } -> near.first { it.sectionId == autoId }
            // Ушли с прежнего участка (прошли развилку): предпочитаем участок выбранной ветки.
            else -> near.firstOrNull { it.sectionId == selectedBranchSectionId } ?: pick
        }
        if (chosen.sectionId != autoId) { autoId = chosen.sectionId; motionReversed = null; resetMotion() }
    }

    private fun currentId(): String? = manualId ?: autoId

    private fun reversedNow(section: SectionProfile): Boolean =
        manualReversed ?: LegMatch.reversed(section, stopNames) ?: motionReversed ?: false

    private fun ensureLive() {
        val id = currentId() ?: run { live = null; position = null; return }
        val base = sections.firstOrNull { it.id == id }
            ?: virtualSection?.takeIf { it.id == id }
            ?: run { live = null; position = null; return }
        val rev = reversedNow(base)
        val choice = activeTrackChoice?.takeIf { it.sectionId == id && it.reversed == rev }
        val route = choice?.let { c -> base.trackDivergences.firstOrNull { it.id == c.divergenceId }?.tracks?.get(c.trackId) }
        val key = route?.let { "$id|${base.axisHash}|${it.id}|${it.profile.axisHash}" }
        if (key != composedTrackKey) {
            composedTrack = route?.let { AlternativeRouteComposer.compose(base, it, false) }
            composedTrackKey = key
        }
        val s = composedTrack?.takeIf { key != null } ?: base
        if (route != null && composedTrack == null) trackChoiceView = trackChoiceView?.copy(available = false)
        val cur = live
        if (cur == null || cur.section.id != s.id || cur.reversed != rev || cur.section !== s) {
            // Поворот карты или смена участка: кнопки (путь светофоров, чётность) принимают стандартное для
            // нового направления состояние - путь по умолчанию (поезда/направления), чётность самого направления.
            if (cur?.section?.id != s.id || cur?.reversed != rev) manualSignalTrack = null
            val keep = cur?.takeIf { it.section.id == s.id }?.position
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

    /** Диапазон показа: плечо внутри участка, иначе без плеча - до ближайшей развилки («по факту»). */
    private fun refreshAxisRange() {
        val l = live ?: return
        l.legAxisRange = LegMatch.axisRange(l.section, legStopNames()) ?: factAxisRange(l.section, l.reversed)
        val view = trackChoiceView
        val base = trackBase()
        val selectedLabel = inventoryView?.selected
        val chosen = activeTrackChoice
        if (base != null && chosen != null && inventoryView?.sharedProfile == false && selectedLabel != null && selectedLabel != inventoryView?.baseTrack) {
            val divergence = base.trackDivergences.firstOrNull { it.id == chosen.divergenceId }
            val route = divergence?.tracks?.get(chosen.trackId)
            if (divergence != null && route != null && composedTrack != null) {
                // До и после подтверждённой линии координаты другого пути неизвестны.
                l.legAxisRange = divergence.fromKm..(divergence.fromKm + route.profile.lengthKm)
            }
        }
        val pending = view?.takeIf { it.selectedId == null || !it.available }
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
            live?.let { it.legAxisRange = LegMatch.axisRange(it.section, names) ?: factAxisRange(it.section, it.reversed) }
            return
        }
        val passed = if (!rev) pos > ahead.km + 0.1 else pos < ahead.km - 0.1
        if (passed) {
            clearBranchPreview()
            live?.let { it.legAxisRange = LegMatch.axisRange(it.section, names) ?: factAxisRange(it.section, it.reversed) }
            return
        }
        val previewKey = "${base.id}|${ahead.nodeId}|$sel"
        if (previewKey == branchPreviewKey && branchPreview != null) return
        val branch = withContext(Dispatchers.Default) {
            Branches.ahead(g, base, pos, rev, sections.associateBy { it.id }).firstOrNull { it.edgeId == sel }
        } ?: return
        // Владелец ветки нужен целиком (станции/уклоны срезаются по км ребра).
        val owner = sections.firstOrNull { it.id == branch.edge.sectionId }
            ?: runCatching { repo.section(branch.edge.sectionId, refresh = false) }.getOrNull()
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
        lastFix?.let { f -> live?.let { position = it.onFix(System.currentTimeMillis(), f.latitude, f.longitude, null, f.accuracyMeters) } }
    }

    /**
     * Без плеча и без ручного выбора направление берём из движения: суммируем знаковые шаги между соседними фиксами,
     * набрали 300 м - определилось. Шаги больше [MAX_STEP_KM] (скачок позиции, потеря GPS, смена участка) не считаются
     * и обнуляют накопленное, чтобы направление не определялось по скачку.
     */
    private fun detectMotionDirection(p: LivePosition?) {
        if (p == null || !p.locked || p.offRoute || manualReversed != null || motionReversed != null) return
        val s = section ?: return
        if (LegMatch.reversed(s, stopNames) != null) return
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
        val noticedRejections = HashSet<String>()

        /** Станция плеча попадает на профиль, если её координаты не дальше этого от оси участка. */
        const val LEG_STATION_MAX_OFFSET_M = 500.0

        /** Граница зоны ограничения дальше этого от линии плеча на ней «не лежит» (м): ось участка редкая, допуск шире, чем у цели. */
        const val ZONE_ON_LINE_M = 400.0
        const val MOTION_KM = 0.3
        const val MAX_STEP_KM = 1.0
        const val NEAR_RELOAD_M = 2_000.0
        const val NEAR_RETRY_MS = 30_000L
        const val RAIL_RECHECK_M = 100.0
        const val RAIL_RECHECK_MS = 60_000L
    }
}

/**
 * Модель профиля на жизнь карты; живой фикс подаётся с каждым обновлением геолокации. [trains] - поезда маршрута (линия
 * поезда на профиле), [trainId] - с каким поездом открыта карта (иначе последний в списке).
 */
@Composable
internal fun rememberProfileModel(
    fix: GeoFix?,
    speedKmh: Double?,
    fixAtMs: Long,
    stops: List<TrainMapStop>,
    trains: List<ProfileTrain> = emptyList(),
    trainId: String? = null,
    legEnds: Pair<String, String>? = null,
): ProfileModel {
    val repo: SectionProfileRepository = koinInject()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val railLookup: com.z_company.domain.util.RailStationLookup = koinInject()
    val voiceSettings = remember { WarningVoiceSettings(context) }
    val voice = remember { WarningVoice(context, voiceSettings) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { voice.shutdown() } }
    val journal: com.z_company.domain.track.RestrictionJournalStore = koinInject()
    val certificates: com.z_company.domain.brake.storage.BrakeCertificateUseCase = koinInject()
    val locoSeries: com.z_company.domain.repositories.LocomotiveSeriesRepository = koinInject()
    val model = remember {
        ProfileModel(repo, ProfileCalibrationStore(context), scope, railLookup, TrackWarningStore(context), voice, voiceSettings, journal, lengthStore = TrainLengthStore(context), declineStore = OfferDeclineStore(context), locoSeries = locoSeries)
    }
    model.stopNames = remember(stops) { stops.map { it.name }.filter { it.isNotBlank() } }
    model.stopPoints = stops
    // Концы плеча по названиям есть даже у плеча без геоданных (координат станций нет - stopNames пуст).
    model.legEnds = remember(legEnds) { legEnds?.takeIf { it.first.isNotBlank() && it.second.isNotBlank() } }
    LaunchedEffect(trains, trainId) { model.initTrains(trains, trainId) }
    LaunchedEffect(Unit) { model.load() }
    LaunchedEffect(model.train?.id) {
        val id = model.train?.id ?: return@LaunchedEffect
        while (true) {
            val certificate = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { certificates.loadForTrain(id) }
            }
            certificate.onSuccess { model.setSpeedCertificate(id, it) }
            kotlinx.coroutines.delay(2_000)
        }
    }
    // Журнал поезда меняют и другие экраны (раздел «Поезд», фоновая запись): профиль и карта читают его заново.
    LaunchedEffect(model, model.train?.id) {
        while (true) {
            model.refreshJournal()
            kotlinx.coroutines.delay(2_000)
        }
    }
    LaunchedEffect(model.loaded, model.stopNames, model.legEnds) { model.ensureLeg() }
    LaunchedEffect(model.loaded, model.stopPoints, model.legEnds) { model.ensureRestrictionLeg() }
    LaunchedEffect(model.loaded, model.stopNames) { model.prefetchLeg() }
    LaunchedEffect(fix, fixAtMs, model.loaded) { model.onFix(fix, speedKmh, if (fixAtMs > 0) fixAtMs else System.currentTimeMillis()) }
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

/** Ограничения, не поставленные на профиль из-за неизвестного километража: места для заголовка и текста диалога. */
internal class RejectNotice(val places: List<String>) {
    val title: String get() = if (places.size == 1) "Не поставлено: ${places.first()}" else "Не поставлено ограничений: ${places.size}"
    val text: String
        get() = TrackWarnings.UNKNOWN_KM_MESSAGE + if (places.size > 1) "\n\n" + places.joinToString("\n") { "• $it" } else ""
}

/** Зоны ограничений для расчёта прибытия; [note] - предупреждение пользователю, когда расчёт неполный (null - всё учтено). */
internal class SpeedZonesResult(val zones: List<com.z_company.domain.util.ArrivalPlan.SpeedZone>, val note: String? = null)

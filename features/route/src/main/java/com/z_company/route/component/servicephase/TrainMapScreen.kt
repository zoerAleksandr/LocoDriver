package com.z_company.route.component.servicephase

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.z_company.core.ui.component.LoadingSphere
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.activity.compose.BackHandler
import kotlin.math.abs
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.z_company.domain.util.LocationSensitivity
import com.z_company.domain.util.ActualRails
import com.z_company.domain.util.ArrivalPlan
import com.z_company.domain.util.ArrivalPlanData
import com.z_company.domain.util.PlanTarget
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import android.graphics.Color
import android.graphics.RectF
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.z_company.core.gps.GpsRecorder
import com.z_company.route.component.NetworkRequired
import com.z_company.route.component.coachAnchor
import com.z_company.route.component.rememberIsOnline
import com.z_company.route.component.rememberNetworkGate
import com.z_company.domain.track.HeadingEstimator
import androidx.compose.runtime.collectAsState
import com.z_company.domain.entities.setting.ServicePhaseStationKind
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.RestrictionJournalStore
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.SectionBox
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SpeedBand
import com.z_company.domain.track.SpeedChart
import com.z_company.domain.track.SpeedProfile
import com.z_company.domain.track.TrackEmptyReasons
import com.z_company.domain.track.SpeedScale
import com.z_company.domain.track.TrackAnalysis
import com.z_company.route.util.GnssQualityMonitor
import com.z_company.domain.track.TrackPoint
import com.z_company.domain.track.TrainStopMark
import com.z_company.domain.util.AppMapLabel
import com.z_company.domain.util.BaseMapLabel
import com.z_company.domain.util.FollowReturn
import com.z_company.domain.util.LabelDedup
import com.z_company.domain.util.LabelPlacer
import com.z_company.domain.util.PathCleaner
import com.z_company.domain.util.PathCleanCache
import com.z_company.domain.util.PathKeeper
import com.z_company.domain.util.RailRefetch
import com.z_company.domain.util.MapLabelItem
import com.z_company.route.viewmodel.TrainFormViewModel
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import org.koin.compose.koinInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import com.z_company.domain.util.GeoFix
import com.z_company.domain.util.TrainMapRoute
import com.z_company.domain.util.TrainMapStop
import com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel
import com.z_company.route.viewmodel.message
import com.z_company.route.util.DeviceLocation
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

private const val TRAIN_ME_SOURCE = "train-map-me"
private const val TRAIN_ROUTE_SOURCE = "train-map-route"
private const val TRAIN_STOPS_SOURCE = "train-map-stops"
private const val TRAIN_TRACK_SOURCE = "train-map-track"
private const val TRAIN_MARKS_SOURCE = "train-map-marks"
private const val TRAIN_SEL_SOURCE = "train-map-sel"
private const val TRAIN_PROPOSAL_SOURCE = "train-map-proposal"
private const val TRAIN_TAIL_SOURCE = "train-map-tail"
private const val TRAIN_BODY_SOURCE = "train-map-body"
private const val TRAIN_WARN_SOURCE = "train-map-warnings"
private const val TRAIN_WARN_LABEL_SOURCE = "train-map-warnings-label"
private const val TRAIN_OFF_SOURCE = "train-map-off"
private const val TRAIN_NODATA_SOURCE = "train-map-nodata"
private const val TRAIN_PLAN_SOURCE = "train-map-plan"
private const val TRAIN_ENDS_SOURCE = "train-map-ends"
private const val END_START_IMAGE = "train-end-start"
private const val END_FINISH_IMAGE = "train-end-finish"
private const val ME_ICON_IMAGE = "train-me-icon"
private const val PLAN_FLAG_IMAGE = "train-plan-flag"

/** Выбранное тапом на карте: точка пройденного пути или остановка. */
private sealed interface TrainMapSelection {
    data class PathPoint(val point: TrackPoint) : TrainMapSelection
    data class Stop(val mark: TrainStopMark) : TrainMapSelection
    /** Начало ([isStart]) или окончание пройденного пути. */
    data class Endpoint(val point: TrackPoint, val isStart: Boolean) : TrainMapSelection
    /** Зона без GPS по локальным трекам (§6.9, «Зоны без GPS»). */
    data class GnssZoneSel(val zone: com.z_company.domain.gnss.GnssMapZone) : TrainMapSelection
}

/**
 * Цвет линии пути по свойству `speed` (км/ч, < 0 - неизвестна): общая шкала [SpeedScale] (в одном месте с графиком),
 * диапазоны с границами включительно сверху. Карта всегда светлая, поэтому оттенки для светлого фона.
 */
private fun speedColorExpression(profile: SpeedProfile): Expression {
    val (g, y, o) = SpeedScale.limits(profile)
    fun c(b: SpeedBand) = Expression.color(Color.parseColor(String.format("#%06X", SpeedScale.rgb(b))))
    val eps = 0.0001
    return Expression.switchCase(
        Expression.lt(Expression.get("speed"), Expression.literal(0)),
        c(SpeedBand.UNKNOWN),
        Expression.step(
            Expression.get("speed"), c(SpeedBand.GREEN),
            Expression.stop(g + eps, c(SpeedBand.YELLOW)),
            Expression.stop(y + eps, c(SpeedBand.ORANGE)),
            Expression.stop(o + eps, c(SpeedBand.RED)),
        ),
    )
}

/** [receivedAtMs] - когда фикс поступил по часам телефона; null - позиция восстановлена из прошлой сессии и для озвучки не свежая. */
private data class ProfileGpsFix(
    val location: GeoFix,
    val speedKmh: Double?,
    val timeMs: Long,
    val receivedAtMs: Long? = null,
)

/**
 * Карта поезда (SCREEN_SPECS §6.9): полноэкранная карта на общей подложке карты плеч (цепочка тайлов, ж/д слои).
 * Состояние 1 — пустая карта с текущим местоположением; состояние 3 — если у станции поезда/плеча нет координат,
 * внизу предложение «Найти станцию на карте» ([findStation]) или «Указать на карте» вручную; результат - с подтверждением ([onSetCoordinates] пишет в справочник станций; существующие
 * координаты не перезаписываются). Состояние 2 — если у плеча есть ≥ 2 станции с координатами ([stops]), маршрут
 * по рельсам ([loadRailLine], тот же запрос, что у карты плеч) рисуется тонким пунктиром, станции — точками,
 * ближайшая впереди выделена, камера охватывает маршрут и текущее место. Запросов к отрисовке нет (см. PhaseMapPicker про падение).
 */
@Composable
internal fun TrainMapScreen(
    missingStation: () -> String?,
    /** Станции своего участка (плеча) с координатами; без плеча маршрут карты строит показанный участок ([SectionStops]). */
    legStops: List<TrainMapStop>,
    loadRailLine: suspend (List<Pair<Double, Double>>) -> ServicePhaseAutoFillViewModel.RailLineResult,
    currentFix: suspend () -> GeoFix?,
    loadPlannedRailLine: suspend (List<Pair<Double, Double>>) -> ServicePhaseAutoFillViewModel.RailLineResult = loadRailLine,
    loadTrack: suspend () -> TrainFormViewModel.TrainMapTrack? = { null },
    /** Состояние записи «АВТО» для точного пустого экрана графика (§6.9); null - неизвестно. */
    loadRecordingState: suspend () -> com.z_company.domain.track.TrackRecordingState? = { null },
    /** Сделать этот поезд целью записи «АВТО»; true - цель назначена. */
    makeTarget: () -> Boolean = { false },
    /** Текст предупреждения «Запись уже идёт» для кнопки «Сделать целью»; null - пишется не другой поезд. */
    loadConflictText: suspend () -> String? = { null },
    /** Поиск станции по названию на карте (сервер) рядом с точками плеча; null в ответе - ошибка сети/сервиса; null-параметр - поиска нет. */
    findStation: (suspend (String, List<Pair<Double, Double>>) -> List<com.z_company.repository.remote_rest.response.OsmStationCandidate>?)? = null,
    /** Тихий поиск промежуточных станций вдоль построенного пути (точки по порядку: крайние + путь): заполняет
     *  плечо без станций при построении линии маршрута (17.12.2026); null в ответе - не вышло; null-параметр - функции нет. */
    fillLegStations: (suspend (departure: String, arrival: String, country: String, points: List<Pair<Double, Double>>) -> List<com.z_company.domain.entities.setting.ServicePhaseStation>?)? = null,
    /** Записать в справочник координаты, указанные пользователем на карте вручную (станция, широта, долгота); null - ручного выбора нет. */
    onSetCoordinates: (suspend (String, Double, Double) -> Boolean)? = null,
    /** Пояс отображения времени (displayTimeZone), нужен для ввода планового времени, когда трека нет. */
    loadZone: suspend () -> String = { "GMT+3" },
    /** Ключ хранения плана прибытия (id поезда); null - план не сохраняется между открытиями карты. */
    planKey: String? = null,
    onOpenConsentSettings: () -> Unit = {},
    /** Включить «АВТО» для этого поезда (кнопка пустого графика); null - кнопки нет (просмотр трека из «Истории»). */
    onEnableAuto: (() -> Unit)? = null,
    /** Режим «АВТО» включён (запись трека идёт): состояние кнопки записи в колонке кнопок карты. */
    autoRecording: Boolean = false,
    /** Нажатие кнопки «Начать/Остановить запись» (то же переключение, что чип «АВТО»); null - кнопки нет. */
    onToggleRecording: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    /** Заголовок плашки; для просмотра трека из «Истории» — название поездки. */
    title: String = "Карта поезда",
    /** Только просмотр записанного трека (§17.8): без геолокации, живой скорости и обновления по таймеру. */
    viewOnly: Boolean = false,
    /** Поезд локального трека из истории, если известен. Используется для чтения журнала ДУ-61. */
    historyTrainId: String? = null,
    /** Поезда маршрута для линии поезда на профиле (длина - по условной длине); пусто - линии нет, только точка. */
    profileTrains: List<ProfileTrain> = emptyList(),
    /** С каким поездом открыта карта (из «Поезда» или с Главного - поезд текущего маршрута); null - последний из списка. */
    profileTrainId: String? = null,
    /** При смене поезда с Главного прежняя карта остаётся видимой до загрузки нового поезда. */
    profileTrainReady: Boolean = true,
    /** Текущая явка для ручной длины состава на карте с Главного без поезда. */
    profileWorkPeriod: ProfileWorkPeriod? = null,
    /** Чипы поездов маршрута (карта с Главного); меньше двух - ряда нет. */
    trainChips: List<MapTrainChip> = emptyList(),
    onSelectTrain: (String) -> Unit = {},
    /** Выбор плеча поезда прямо из экрана «Предупреждения» (существующий выбор плеча хозяина карты); null - кнопки нет. */
    leg: LegContext? = null,
    /** Карта без поезда: участок, выбранный на перегоне раньше и восстановленный по памяти (экран, открывший карту, проверил, что поезд в его пределах). */
    chosenSectionId: String? = null,
    /** Карта без поезда: выбранный участок держит и показанное плечо - важнее правила о самом свежем участке плеча. */
    chosenSectionHoldsLeg: Boolean = false,
    /** «По факту» выбрано владельцем (кнопка в шторке): участок подбирается по положению молча, без вопросов о выборе. */
    factPreferred: Boolean = false,
    profileOnly: Boolean = false,
) {
    if (profileOnly) {
        androidx.compose.runtime.key(profileTrainId) {
            val selected = profileTrainForMap(profileTrains, profileTrainId)
            DirectTrainProfile(legStops, selected, profileTrainReady && (profileTrainId == null || selected != null),
                profileWorkPeriod, leg, chosenSectionId, chosenSectionHoldsLeg, factPreferred,
                planKey, loadZone, onDismiss)
        }
        return
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Смена поезда на Главном (чипы) пересоздаёт содержимое, а само окно карты остаётся: без закрытия и мигания Главного.
        androidx.compose.runtime.key(profileTrainId) {
        val context = LocalContext.current
        remember { MapLibre.getInstance(context); true }
        var map by remember { mutableStateOf<MapLibreMap?>(null) }
        var styleReady by remember { mutableStateOf(false) }
        // Поколение стиля: растёт каждый раз, когда слои приложения добавлены в (новый) стиль - данные перерисовываются.
        var styleGen by remember { mutableStateOf(0) }
        var locationDenied by remember { mutableStateOf(false) }
        var missing by remember { mutableStateOf(missingStation()) }
        var determining by remember { mutableStateOf(false) }
        // Плечо определено (координаты легли в справочник) - недостающая станция пересчитывается, шторка уходит.
        LaunchedEffect(leg?.phase) { missing = missingStation() }
        var determineMessage by remember { mutableStateOf<String?>(null) }
        // Предложенные координаты станции (найденные поиском или точка, куда нажал пользователь) - сохраняются только после подтверждения.
        var proposal by remember { mutableStateOf<StationProposal?>(null) }
        var choosing by remember { mutableStateOf<List<com.z_company.repository.remote_rest.response.OsmStationCandidate>?>(null) }
        var savedName by remember { mutableStateOf<String?>(null) }
        // Сообщение «Координаты сохранены» гаснет само.
        LaunchedEffect(savedName) {
            if (savedName != null) { delay(4000); savedName = null }
        }
        // Шторку «нет координат» можно закрыть; ручной выбор точки - тап по карте вместо определения по GPS.
        var missingDismissed by remember { mutableStateOf(false) }
        var pickingStation by remember { mutableStateOf(false) }
        val cachedGps by GpsRecorder.latestPoint.collectAsState()
        var myFix by remember { mutableStateOf(cachedGps?.let { GeoFix(it.latitude, it.longitude, it.accuracyM) }) }
        // Последняя принятая позиция сразу восстанавливается из GPS-сессии; старый фикс не озвучивает предупреждения:
        // время его поступления неизвестно (receivedAtMs = null), ProfileModel считает его не свежим. Новый фикс
        // поступает из фоновой службы.
        var profileFix by remember { mutableStateOf(cachedGps?.let { ProfileGpsFix(GeoFix(it.latitude, it.longitude, it.accuracyM), it.speedKmh, it.timeMs) }) }
        var railState by remember { mutableStateOf<ServicePhaseAutoFillViewModel.RailLineResult?>(null) }
        var loadAttempt by remember { mutableStateOf(0) }
        // «Линии по факту» (ActualRails): пути, по которым поезд реально ехал вне линии плеча (соседний/параллельный путь).
        var factLines by remember { mutableStateOf(emptyList<List<Pair<Double, Double>>>()) }
        // Пунктир впереди, перестроенный по факту (см. «Пунктир впереди по факту»); null - показывается линия плеча.
        var aheadReroute by remember { mutableStateOf<List<Pair<Double, Double>>?>(null) }
        val triedFactRuns = remember { mutableSetOf<String>() }
        var fittedKey by remember { mutableStateOf<String?>(null) }
        // Камера «встала» на текущий показ (17.12.2026): каждый охват/ведомое следование поднимают счётчик - лоадинг
        // ждёт его движения, чтобы за сферой карта уже стояла на нужном месте.
        var arrangedSerial by remember { mutableIntStateOf(0) }
        var track by remember { mutableStateOf<TrainFormViewModel.TrainMapTrack?>(null) }
        var liveSpeed by remember { mutableStateOf<Double?>(null) }
        var liveAtMs by remember { mutableStateOf(0L) }
        var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
        // Следование камеры за положением (§6.9): включено по умолчанию; жест пользователя выключает, «Моё местоположение» возвращает.
        var follow by remember { mutableStateOf(true) }
        var permGranted by remember { mutableStateOf(DeviceLocation.hasPermission(context)) }
        var selection by remember { mutableStateOf<TrainMapSelection?>(null) }
        // Точка выбрана касанием графика скорости: через RETURN_DELAY_MS без новых касаний выбор снимается,
        // и большой/мини-график возвращаются к текущему времени и месту.
        var chartPick by remember { mutableStateOf<Pair<Int, TrackPoint>?>(null) }
        LaunchedEffect(chartPick) {
            val pick = chartPick ?: return@LaunchedEffect
            delay(FollowReturn.RETURN_DELAY_MS)
            if ((selection as? TrainMapSelection.PathPoint)?.point == pick.second) selection = null
            chartPick = null
        }
        // Профиль пути: живое положение на профиле участка (выбор по местоположению и плечу, SCREEN_SPECS §6.9).
        val selectedProfileTrain = profileTrainForMap(profileTrains, profileTrainId)
        val profileModel = rememberProfileModel(
            profileFix?.location, profileFix?.speedKmh, profileFix?.timeMs ?: 0L,
            legStops, selectedProfileTrain, fixReceivedAtMs = profileFix?.receivedAtMs,
            legEnds = leg?.endNames,
            workPeriod = profileWorkPeriod,
            // Без плеча участок на перегоне с несколькими участками карта предлагает выбрать; в просмотре трека выбрать нечем.
            chosenSectionId = chosenSectionId,
            chosenSectionHoldsLeg = chosenSectionHoldsLeg,
            askSectionChoice = !viewOnly,
            factPreferred = factPreferred,
            rememberTrainSection = !viewOnly,
        )
        // «Участок = плечо» (§6.9): свой участок (плечо) не выбран, а участок справочника показан — его станции становятся
        // маршрутом карты на весь участок: линия по оси (без сети), маркеры станций, «Цель» и ETA. Профиль модели при этом
        // остаётся на плечевых данных (плеча нет — участок показывает сам себя, ДУ-61 тоже по участку).
        // Участок = маршрут и без данных профиля (15.12.2026): у дальнего участка без профиля (черновик) ось и станции
        // есть - карту показываем целиком на нём, а не центрируем на текущей локации («выбираю участок вне локации»).
        val sectionStops = profileModel.section?.let(com.z_company.domain.track.SectionStops::from).orEmpty()
        // Участок из шторки ведёт маршрут и при показанном плече (16.12.2026): «все данные переключаются
        // на выбранный участок/плечо» — последним выбранным.
        val sectionAsRoute = (legStops.size < 2 || profileModel.sectionRoutePicked) && sectionStops.size >= 2
        val stops: List<TrainMapStop> = if (sectionAsRoute) sectionStops else legStops
        val hasRoute = TrainMapRoute.hasRoute(stops)
        val sectionAxisLine = remember(profileModel.section) {
            profileModel.section?.axis?.points?.map { it.lat to it.lon }.orEmpty()
        }
        // Линия под ТЕКУЩИЕ станции маршрута: при смене участка/плеча в railState ещё лежит линия прежнего маршрута
        // (её не сбрасываем, чтобы карта не мигала) — для камеры и «вне пути» она не подходит: габариты линии и станций
        // не пересекаются (запас 0,5°). У линии нужного маршрута концы совпадают с крайними станциями.
        fun lineForCurrentStops(line: List<Pair<Double, Double>>?): List<Pair<Double, Double>>? {
            if (line == null || stops.size < 2) return line
            val sLatMin = stops.minOf { it.latitude }; val sLatMax = stops.maxOf { it.latitude }
            val sLonMin = stops.minOf { it.longitude }; val sLonMax = stops.maxOf { it.longitude }
            val lLatMin = line.minOf { it.first }; val lLatMax = line.maxOf { it.first }
            val lLonMin = line.minOf { it.second }; val lLonMax = line.maxOf { it.second }
            val ok = sLatMax >= lLatMin - 0.5 && sLatMin <= lLatMax + 0.5 &&
                sLonMax >= lLonMin - 0.5 && sLonMin <= lLonMax + 0.5
            return if (ok) line else null
        }
        // Лоадинг смены участка/плеча (15–17.12.2026): полноэкранный оверлей при КАЖДОЙ смене — счётчик
        // [ProfileModel.sectionSwitchTick] тикает и на закэшированный участок (мгновенный), и на загрузку по сети
        // ([loadingSection]). Держим минимум [SECTION_LOADING_MIN_MS], пока идёт загрузка и пока показ НЕ СОБРАН
        // ([mapReady]: участок найден, станции определены, камера встала — за сферой всё готово, 17.12.2026),
        // но не дольше [SECTION_SWITCH_MAX_MS].
        var sectionLoadStep by remember { mutableIntStateOf(0) }
        var sectionLoadShownSinceMs by remember { mutableStateOf<Long?>(null) }
        val mapReady = remember { mutableStateOf(false) }
        LaunchedEffect(profileModel.sectionSwitchTick) {
            if (profileModel.sectionSwitchTick == 0) return@LaunchedEffect
            sectionLoadStep = 0
            val startSerial = arrangedSerial
            val sinceMs = System.currentTimeMillis()
            sectionLoadShownSinceMs = sinceMs
            while (true) {
                delay(250)
                val elapsed = System.currentTimeMillis() - sinceMs
                if (elapsed >= SECTION_SWITCH_MAX_MS) break
                if (elapsed >= SECTION_LOADING_MIN_MS && !profileModel.loadingSection &&
                    arrangedSerial > startSerial && mapReady.value
                ) break
            }
            sectionLoadShownSinceMs = null
        }
        val sectionLoading = sectionLoadShownSinceMs != null
        // Лоадинг открытия карты (§6.9, 14.12.2026): пока показ не собран (положение, участок, станции, камера),
        // экран закрывает сфера — минимум [LOCATING_MIN_MS] (не мигает), не дольше [LOCATING_MAX_MS]; блок
        // «Выберите участок» появляется только когда участка действительно нет, а не на миг загрузки.
        val openedAtMs = remember { System.currentTimeMillis() }
        var locating by remember { mutableStateOf(!viewOnly) }
        LaunchedEffect(viewOnly, mapReady.value) {
            if (!locating) return@LaunchedEffect
            if (!viewOnly && !mapReady.value) return@LaunchedEffect
            val elapsed = System.currentTimeMillis() - openedAtMs
            if (elapsed < LOCATING_MIN_MS) delay(LOCATING_MIN_MS - elapsed)
            locating = false
        }
        LaunchedEffect(Unit) {
            delay(LOCATING_MAX_MS)
            locating = false
        }
        // Ротация подписей под сферой — и при открытии, и при смене участка (17.12.2026): один таймер на весь оверлей.
        LaunchedEffect(locating, sectionLoadShownSinceMs != null) {
            if (!locating && sectionLoadShownSinceMs == null) return@LaunchedEffect
            val sinceMs = System.currentTimeMillis()
            while (locating || sectionLoadShownSinceMs != null) {
                delay(250)
                val elapsed = System.currentTimeMillis() - sinceMs
                if (elapsed / 2_500 > sectionLoadStep) sectionLoadStep = (elapsed / 2_500).toInt()
            }
        }
        val profileSpeedReady = profileTrainReady && (profileTrainId == null || selectedProfileTrain != null) &&
            profileModel.train == selectedProfileTrain && !profileModel.awaitingSpeedCertificate
        val profileSessionManager: com.z_company.route.autorecord.AutoRecordManager = koinInject()
        LaunchedEffect(profileModel, profileWorkPeriod, viewOnly) {
            if (!viewOnly && profileWorkPeriod != null) {
                profileSessionManager.activateProfileVoiceSession(profileWorkPeriod, profileModel)
            }
        }
        profileModel.notice?.let { notice ->
            com.z_company.route.component.AppAlertDialog(
                onDismissRequest = { profileModel.notice = null },
                title = notice.title,
                text = notice.text,
                confirmText = "Понятно",
                onConfirm = { profileModel.notice = null },
            )
        }
        var showChart by rememberSaveable { mutableStateOf(false) }
        // Метки первого открытия карты + кнопка «?» для повтора (ONBOARDING_MATERIALS §2): один раз, не во время записи.
        val onboardingHints = com.z_company.route.component.rememberOnboardingHints()
        // Решение об экскурсии принимается в первом кадре: шторки внизу ждут её конца, а не мелькают вместе с ней.
        val tourOnOpen = remember {
            !viewOnly && com.z_company.domain.onboarding.OnboardingHints.canShow(
                id = com.z_company.domain.onboarding.HintId.MAP_FIRST_OPEN,
                shown = onboardingHints.shown,
                homeReached = onboardingHints.homeReached,
                recording = autoRecording,
            )
        }
        var mapHintsOpen by rememberSaveable { mutableStateOf(tourOnOpen) }
        val tourAnchors = com.z_company.domain.onboarding.MapTourStep.entries.associateWith { com.z_company.route.component.rememberCoachAnchor() }
        LaunchedEffect(Unit) {
            if (tourOnOpen) {
                // Помечаем сразу при показе: вышли с карты, не дойдя до конца, - второй раз экскурсия уже не навязывается («?» открывает снова).
                onboardingHints.markShown(com.z_company.domain.onboarding.HintId.MAP_FIRST_OPEN)
            }
        }
        // Плечо на карте (§6.9, «Выбор плеча на карте»): выбор прямо на карте, редактор поверх карты и автоматическое
        // определение станций. Пока идёт экскурсия по экрану, определение не начинаем. legCtx — то же плечо для экранов
        // под картой: у него выбор плеча и редактор возвращают на эту карту.
        var phasePickTick by remember { mutableIntStateOf(0) }
        val mapLeg = rememberMapLeg(
            leg, enabled = !viewOnly, blocked = mapHintsOpen,
            // Выбор участка на перегоне, где таких несколько, а плеча нет (§6.9, «Выбор участка на карте»): список дают
            // участки перегона по положению, выбранный показывается и запоминается на устройстве.
            sectionChoice = profileModel.sectionChoice,
            sectionsAtPosition = { profileModel.sectionsAtPosition() },
            chooseSection = { id ->
                TrainMapPrefs.setChosenSectionId(context, id)
                // Выбранный вручную участок — просмотр: GPS его не подменяет (ни предпросмотром, ни вопросом
                // «несколько участков»), держится, пока не выберут другой участок или своё плечо.
                profileModel.choose(id)
            },
            // Своё плечо выбрано в шторке (и повторно то же) — все данные переключаются на него.
            onPhasePicked = { phasePickTick++ },
            shownSectionId = profileModel.section?.id,
            // «По факту» в шторке: выбор участка и показ плеча сняты, участок подбирается по положению молча;
            // на голой карте это ещё и подавление вопросов «Выберите участок» (флаг на устройстве).
            useFact = { profileModel.useAuto() },
            factActive = factPreferred,
        )
        // Тик срабатывает после пересборки маршрута на плече: ручной просмотр участка заканчивается, профиль
        // переключается на участок плеча (дальний грузится с полноэкранным лоадингом), без опубликованного
        // участка — профиль по станциям плеча или честно пустой, не ближний по положению (16.12.2026).
        LaunchedEffect(phasePickTick) {
            if (phasePickTick == 0) return@LaunchedEffect
            profileModel.followPickedLeg()
        }
        val legCtx: LegContext? = mapLeg?.context ?: leg
        val shownRouteTitle = du61MapOfferLocation(
            explicitSection = profileModel.section?.name?.takeIf { profileModel.sectionRoutePicked },
            leg = legCtx?.title,
            profile = profileModel.section?.name,
        )
        // Выбран свой участок (плечо) — ручной просмотр другого участка заканчивается: карта следует плечу;
        // плечо снято — удержание показа за ним тоже.
        val pickedLegId = legCtx?.phase?.id
        LaunchedEffect(pickedLegId) {
            if (profileTrainId == null && pickedLegId != null && profileModel.manualView) profileModel.useAuto()
            if (pickedLegId == null && profileModel.legHoldView) profileModel.useAuto(rememberChoice = false)
        }
        // На перегоне несколько участков, а своего участка (плеча) нет: мини-профиль остаётся (предпросмотр ближайшего),
        // выбор предлагается сразу шторкой — той же, что по чипу и блоку; открывается один раз на предложение
        // (пока выбор не сделают, состояние не меняется и эффект не повторяется). Поверх лоадинга не открывается
        // (16.12.2026): при чистом открытии карты экран держит сфера.
        val sectionAsk = profileModel.sectionChoice
        LaunchedEffect(sectionAsk, mapHintsOpen, locating, sectionLoading) {
            if (!sectionAsk.isNullOrEmpty() && !viewOnly && !mapHintsOpen && !locating && !sectionLoading) legCtx?.onSelect()
        }
        // У плеча нет координат крайних станций (так у всех, кто обновился с версии без геоданных плеч): определяем плечо целиком.
        val geoPhase = legCtx?.takeIf { it.title != null }?.phase?.takeIf { it.departurePoint == null || it.arrivalPoint == null }
        // Экскурсия идёт первой: шторка «нет координат» появляется после неё. Пока плечо определяется само, шторки нет:
        // ход работы показывает блок с сферой наверху карты. Поверх полноэкранного лоадинга (открытие/смена участка)
        // шторка тоже не появляется (16.12.2026) — экран держит сфера.
        val name = missing.takeUnless { missingDismissed || pickingStation || mapHintsOpen || mapLeg?.running == true || locating || sectionLoading }
        // Причину «плечо не определено» объясняет нижняя панель, пока её не закрыли (экскурсия, ручной выбор точки и
        // идущее определение только прячут её на время); иначе — блок плеча наверху (закрытый — тоже не мешает).
        val geoPanelOwns = geoPhase != null && missing != null && !missingDismissed
        // Пока наверху блок «Станции плеча не определены», панель внизу не повторяет ту же ошибку линии плеча
        // («Путь по рельсам не построен…», «Не удалось проложить путь…»): «Повторить» и «В редактор» уже на месте.
        val legCardShown = mapLeg?.block(covered = geoPanelOwns, sectionMissing = profileModel.noSectionShown && !locating) is MapLegBlock.Unresolved
        // «Зоны без GPS» (§6.9): личный переключатель, зоны считаются по локальным трекам.
        val trackRepo: com.z_company.domain.track.TrackRepository = org.koin.compose.koinInject()
        var gnssOn by remember { mutableStateOf(GnssDeadZonePrefs.enabled(context)) }
        // Подсказка «зон нет» - только когда пользователь сам включил слой в настройках, не при открытии карты с уже включённым.
        var gnssJustEnabled by remember { mutableStateOf(false) }
        var gnssZones by remember { mutableStateOf(emptyList<com.z_company.domain.gnss.GnssZone>()) }
        // Общая карта (серверные ячейки): только при включённой кнопке и входе; кэш и обновление - GnssZonesRepository.
        val gnssRepo: com.z_company.repository.remote_rest.tracks.GnssZonesRepository = org.koin.compose.koinInject()
        var gnssServer by remember { mutableStateOf(emptyList<com.z_company.domain.gnss.GnssServerCell>()) }
        var gnssView by remember { mutableStateOf<com.z_company.repository.remote_rest.tracks.GnssBbox?>(null) }
        // Один слой: локальные и серверные ячейки вместе (читается из обработчика тапа - поэтому через State).
        val gnssShown by remember {
            derivedStateOf {
                if (gnssOn) com.z_company.domain.gnss.GnssZoneMerge.merge(gnssZones, gnssServer) else emptyList()
            }
        }
        // Кнопка записи: подтверждаем смену состояния короткой подсказкой (включение может идти через разрешения/согласие).
        var prevRecording by remember { mutableStateOf(autoRecording) }
        LaunchedEffect(autoRecording) {
            if (autoRecording != prevRecording) {
                prevRecording = autoRecording
                if (onToggleRecording != null && !viewOnly) {
                    android.widget.Toast.makeText(
                        context, if (autoRecording) "Запись трека включена" else "Запись трека остановлена",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        // Курс маркера (Location.bearing, иначе по двум точкам; на стоянке сохраняется), значок положения, режим «еду по карте».
        val heading = remember { HeadingEstimator() }
        var headingDeg by remember { mutableStateOf<Double?>(null) }
        val positionIcon by PositionIconStore.selected(context).collectAsState()
        // «Еду по карте»: при слежении карта поворачивается по курсу (маркер «вверх»); компас и жест карты выключают, кнопка локации включает.
        var ride by rememberSaveable { mutableStateOf(true) }
        var rideBeforeGesture by remember { mutableStateOf(false) }
        var showSettings by rememberSaveable { mutableStateOf(false) }
        var showVoiceSettings by rememberSaveable { mutableStateOf(false) }
        var showProfileFull by rememberSaveable { mutableStateOf(false) }
        val sensitivity by TrainMapPrefs.sensitivity(context).collectAsState()
        val profileVisible by TrainMapPrefs.profileVisible(context).collectAsState()
        RecordFeatureUsage(com.z_company.work_manager.FeatureUsage.Kind.MAP, map != null && !showProfileFull)
        val trainAsLine by TrainMapPrefs.trainAsLine(context).collectAsState()
        val keepScreenOn by TrainMapPrefs.keepScreenOn(context).collectAsState()
        val mapTheme by TrainMapPrefs.mapTheme(context).collectAsState()
        val darkMap = rememberMapThemeIsDark()
        val morePathsAtLowZoom = rememberMorePathsAtLowZoom()
        val legFillShowHalts by TrainMapPrefs.legFillShowHalts(context).collectAsState()
        val latestDarkMap = rememberUpdatedState(darkMap)
        var appliedDarkMap by remember { mutableStateOf<Boolean?>(null) }
        var appliedMorePaths by remember { mutableStateOf<Boolean?>(null) }
        var installMapStyle by remember { mutableStateOf<((org.maplibre.android.maps.Style) -> Unit)?>(null) }
        // Порог «едем» (км/ч) зависит от чувствительности локации: выше чувствительность - раньше считаем ход.
        val moveThresholdKmh = LocationSensitivity.stillSpeedKmh(sensitivity)
        // Поворот карты (градусы, 0 = север сверху): для кнопки-компаса.
        // Хранится как State-объект и читается только внутри CompassSlot: поворот карты пальцем меняет значение каждый кадр,
        // и чтение в теле TrainMapScreen перекомпоновывало бы весь экран на каждом кадре жеста.
        val mapBearingState = remember { mutableStateOf(0.0) }
        // Масштаб, выбранный пользователем кнопками «+»/«−»: сохраняется при следовании (иначе слежение возвращало 14).
        var userZoom by remember { mutableStateOf<Double?>(null) }
        var snappedLast by remember { mutableStateOf<TrackPoint?>(null) }
        // Живые точки записи (запасной источник пройденного пути, не зависит от БД и сети).
        var livePoints by remember { mutableStateOf(emptyList<TrackPoint>()) }
        // Возврат в слежение через FollowReturn.RETURN_DELAY_MS без касаний (SCREEN_SPECS §6.9).
        var lastInteractionMs by remember { mutableStateOf(System.currentTimeMillis()) }
        var fingerDown by remember { mutableStateOf(false) }
        var zoomBeforeGesture by remember { mutableStateOf<Double?>(null) }
        val autoRunning by GpsRecorder.isRunning.collectAsState()
        // Функции, которым нужен интернет (перестроение линии), без сети показывают диалог «Нет интернета».
        val networkGate = rememberNetworkGate()
        // Планирование прибытия (этап 5, §6.9 п.7): сохранённый план, экран «Цель» и пояснение «недоступно».
        // Ключ — поезд, а без поезда показанный участок: цель живёт per-участок и переживает переоткрытия карты.
        val arrivalKey = arrivalPlanKey(planKey, profileModel.section?.id)
        var plan by remember(arrivalKey) {
            mutableStateOf(TrainMapPlanStore.load(context, arrivalKey)?.takeIf { !ArrivalPlan.isStale(it, System.currentTimeMillis()) })
        }
        // Экран «Цель»: открыт ли и точка, выбранная тапом на карте (сразу шаг 2).
        var showTarget by remember { mutableStateOf(false) }
        var showSpeedEta by remember { mutableStateOf(false) }
        var targetPreselect by remember { mutableStateOf<PlanTarget?>(null) }
        var planNote by remember { mutableStateOf<String?>(null) }
        var planOpen by remember { mutableStateOf(true) }
        var displayZone by remember { mutableStateOf("GMT+3") }
        val online = rememberIsOnline()
        val density = context.resources.displayMetrics.density
        // Шкала цвета скорости: пассажирский/пригородный поезд - свои пороги (§6.9); неизвестная категория - грузовая.
        val speedProfile = if (track?.passenger == true) SpeedProfile.PASSENGER else SpeedProfile.FREIGHT
        // Индикатор GPS на карте считается по тем же живым обновлениям, что маркер, и не зависит от записи «АВТО».
        val gnssMonitor = remember { GnssQualityMonitor(context) }
        DisposableEffect(permGranted, viewOnly) {
            if (!viewOnly && permGranted) gnssMonitor.start()
            onDispose { gnssMonitor.stop() }
        }
        val gnssNow by gnssMonitor.quality.collectAsState()
        val alive = remember { AtomicBoolean(true) }
        // Экран виден (между onStart и onStop). В фоне поверхность карты уничтожается, а координаты продолжают приходить
        // (запись поездки идёт в сервисе) - запрос к отрисовщику (queryRenderedFeatures) в этот момент роняет приложение нативно
        // (SIGSEGV в MapRenderer::actor, Sentry ANDROID-5W). Поэтому запросы к отрисовке выполняются только пока экран виден.
        val lifecycleOwner = LocalLifecycleOwner.current
        val visible = remember { AtomicBoolean(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> visible.set(true)
                    Lifecycle.Event.ON_STOP -> visible.set(false)
                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        val scope = rememberCoroutineScope()

        // Маркер положения: выбранный значок всегда; повёрнут по курсу (на стоянке - последний известный, пока курса нет - «вверх»).
        // Значок притягивается к рельсам, как трек: на стоянке сырой GPS «гуляет» и маркер отваливается от путей при живом
        // индикаторе GPS. Дальше допуска значок остаётся на сыром фиксе - на съезде/в депо рельсов рядом может не быть.
        // Привязка с гистерезисом: уже «на рельсе» - отпускаем только дальше допуска + запас, иначе на границе значок прыгает.
        val meSnapped = remember { booleanArrayOf(false) }
        // Возвращает точку, где нарисован значок (проекция на рельс или сырой фикс): по ней же ведём камеру.
        fun setMe(m: MapLibreMap, lat: Double, lon: Double, bearing: Double?): Pair<Double, Double> {
            val routeLine = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line
            val pr = ActualRails.project(listOfNotNull(routeLine) + factLines, lat, lon)?.projection
            val limit = TrainMapRoute.SNAP_TOLERANCE_M + if (meSnapped[0]) 10.0 else 0.0
            val snap = if (pr != null && pr.offsetM <= limit) pr else null
            meSnapped[0] = snap != null
            val shownLat = snap?.latitude ?: lat
            val shownLon = snap?.longitude ?: lon
            m.style?.getSourceAs<GeoJsonSource>(TRAIN_ME_SOURCE)?.setGeoJson(
                Feature.fromGeometry(Point.fromLngLat(shownLon, shownLat)).apply {
                    addNumberProperty("bearing", bearing ?: 0.0)
                }
            )
            return shownLat to shownLon
        }

        fun showMyLocation(center: Boolean = true) {
            scope.launch {
                val fix = currentFix() ?: run {
                    locationDenied = true
                    return@launch
                }
                locationDenied = false
                val m = map ?: return@launch
                if (!alive.get()) return@launch
                setMe(m, fix.latitude, fix.longitude, heading.heading)
                myFix = fix
                if (center) {
                    userZoom = 14.0
                    m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(fix.latitude, fix.longitude), 14.0))
                }
            }
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.values.any { it }) {
                permGranted = true
                showMyLocation(!hasRoute)
            } else locationDenied = true
        }
        // center = false: при маршруте камеру ведёт охват маршрута, кнопка «Моё местоположение» центрирует на себе.
        fun requestOrShowLocation(center: Boolean = true) {
            if (DeviceLocation.hasPermission(context)) showMyLocation(center)
            else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }

        // «+»/«−»: масштаб запоминается как выбор пользователя и сохраняется при следовании за положением.
        fun zoomBy(delta: Double) {
            val m = map ?: return
            val z = ((userZoom ?: m.cameraPosition.zoom) + delta).coerceIn(m.minZoomLevel, m.maxZoomLevel)
            lastInteractionMs = System.currentTimeMillis()
            userZoom = z
            m.animateCamera(CameraUpdateFactory.zoomTo(z))
        }

        val mapBackground = PstMapColors.forMap(darkMap).bg.toArgb()
        val mapView = remember {
            newMapView(context, mapBackground).also { mv ->
                mv.getMapAsync { m ->
                    map = m
                    m.uiSettings.isRotateGesturesEnabled = true
                    m.uiSettings.isTiltGesturesEnabled = false
                    // Компас один - кнопка в колонке справа; системный компас MapLibre (вверху, под названием) отключён.
                    m.uiSettings.isCompassEnabled = false
                    m.uiSettings.isLogoEnabled = false
                    m.uiSettings.isAttributionEnabled = true
                    m.cameraPosition = CameraPosition.Builder().target(LatLng(55.75, 37.62)).zoom(5.0).build()
                    // Слои приложения добавляются в КАЖДЫЙ загруженный стиль (смена стиля при плохой сети: прокси ->
                    // OpenFreeMap -> растр, перезагрузка стиля): иначе пройденный путь и точки пропадали.
                    fun install(style: org.maplibre.android.maps.Style) {
                        if (style.getSource(TRAIN_ME_SOURCE) != null) return
                        val darkStyle = latestDarkMap.value
                        val stopText = if (darkStyle) "#E0E5E8" else "#263238"
                        val stopHalo = if (darkStyle) "#252A2E" else "#FFFFFF"
                        val stopBase = if (darkStyle) "#B9C5CB" else "#FFFFFF"
                        val stopBorder = if (darkStyle) "#344047" else "#0A0E14"
                        val routeAccent = if (darkStyle) "#59B5D8" else "#00A0F5"
                        val routeCasing = if (darkStyle) "#4D585E" else "#FFFFFF"
                        addRailwayLayers(style, darkStyle)
                        style.addSource(GeoJsonSource(TRAIN_ME_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addImage(ME_ICON_IMAGE, renderPositionIcon(context, positionIcon, (positionIcon.mapHeightDp * density).toInt()))
                        style.addLayer(
                            SymbolLayer("train-map-me-arrow", TRAIN_ME_SOURCE).withProperties(
                                PropertyFactory.iconImage(ME_ICON_IMAGE),
                                PropertyFactory.iconRotate(Expression.get("bearing")),
                                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                                PropertyFactory.iconAllowOverlap(true),
                                PropertyFactory.iconIgnorePlacement(true),
                            )
                        )
                        // Будущий маршрут (§6.9, состояние 2): пунктир под точками станций; данные — по готовности.
                        style.addSource(GeoJsonSource(TRAIN_ROUTE_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addSource(GeoJsonSource(TRAIN_STOPS_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayerBelow(
                            LineLayer("train-map-route-layer", TRAIN_ROUTE_SOURCE).withProperties(
                                PropertyFactory.lineColor(routeAccent),
                                PropertyFactory.lineWidth(2.5f),
                                PropertyFactory.lineDasharray(arrayOf(2f, 2f)),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-me-arrow",
                        )
                        // «Зоны без GPS»: шестиугольная сетка под всеми слоями приложения и под подписями базовой карты.
                        style.addSource(GeoJsonSource(GNSS_ZONES_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        val gnssBelow = style.layers.firstOrNull { it is SymbolLayer }?.id ?: "train-map-route-layer"
                        style.addLayerBelow(
                            FillLayer(GNSS_ZONES_LAYER, GNSS_ZONES_SOURCE).withProperties(
                                PropertyFactory.fillColor("#E53935"),
                                PropertyFactory.fillOpacity(
                                    Expression.interpolate(
                                        Expression.linear(), Expression.get("w"),
                                        Expression.stop(0.0, 0.28f), Expression.stop(1.0, 0.55f),
                                    )
                                ),
                            ),
                            gnssBelow,
                        )
                        style.addLayerBelow(
                            LineLayer(GNSS_ZONES_OUTLINE_LAYER, GNSS_ZONES_SOURCE).withProperties(
                                PropertyFactory.lineColor("#C62828"),
                                PropertyFactory.lineWidth(1.2f),
                                PropertyFactory.lineOpacity(0.85f),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            gnssBelow,
                        )
                        val role = Expression.get("role")
                        style.addLayerBelow(
                            CircleLayer("train-map-stops-layer", TRAIN_STOPS_SOURCE).withProperties(
                                PropertyFactory.circleRadius(
                                    Expression.match(role, Expression.literal(5f),
                                        Expression.stop("ahead", 9f), Expression.stop("terminal", 7f), Expression.stop("halt", 3.5f))
                                ),
                                PropertyFactory.circleColor(
                                    Expression.match(role, Expression.literal(stopBase),
                                        Expression.stop("ahead", routeAccent), Expression.stop("terminal", if (darkStyle) "#D5BC86" else "#0A0E14"))
                                ),
                                PropertyFactory.circleStrokeColor(
                                    Expression.match(role, Expression.literal(stopBorder), Expression.stop("ahead", if (darkStyle) "#D9E5EA" else "#FFFFFF"))
                                ),
                                PropertyFactory.circleStrokeWidth(
                                    Expression.match(role, Expression.literal(2f), Expression.stop("halt", 1.5f), Expression.stop("ahead", 3f))
                                ),
                            ),
                            "train-map-me-arrow",
                        )
                        style.addLayerBelow(
                            SymbolLayer("train-map-stops-label", TRAIN_STOPS_SOURCE).withProperties(
                                PropertyFactory.textField(Expression.get("name")),
                                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                                PropertyFactory.textSize(
                                    Expression.match(role, Expression.literal(11f),
                                        Expression.stop("ahead", 13f), Expression.stop("terminal", 13f))
                                ),
                                PropertyFactory.symbolSortKey(Expression.get("sort")),
                                PropertyFactory.textOffset(arrayOf(0f, 1.2f)),
                                PropertyFactory.textAnchor("top"),
                                PropertyFactory.textColor(stopText),
                                PropertyFactory.textHaloColor(stopHalo),
                                PropertyFactory.textHaloWidth(if (darkStyle) 1.8f else 1.5f),
                                // Какие подписи помещаются — решает LabelPlacer (свойство show), см. refreshStopSources.
                                PropertyFactory.textAllowOverlap(true),
                                PropertyFactory.textIgnorePlacement(true),
                            ).also { it.setFilter(Expression.eq(Expression.get("show"), 1)) },
                            "train-map-me-arrow",
                        )
                        // Предупреждения на участке: жёлтая широкая линия под путём и подпись вдоль неё.
                        style.addSource(GeoJsonSource(TRAIN_WARN_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayerBelow(
                            LineLayer("train-map-warn-layer", TRAIN_WARN_SOURCE).withProperties(
                                PropertyFactory.lineColor("#FFD60A"),
                                PropertyFactory.lineWidth(9f),
                                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-stops-layer",
                        )
                        style.addSource(GeoJsonSource(TRAIN_WARN_LABEL_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayer(
                            SymbolLayer("train-map-warn-label", TRAIN_WARN_LABEL_SOURCE).withProperties(
                                PropertyFactory.iconImage(Expression.get("icon")),
                                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                                PropertyFactory.iconAllowOverlap(true),
                                PropertyFactory.iconIgnorePlacement(true),
                            )
                        )
                        // Пройденный путь (§6.9, состояние 4): белая подложка + жирная линия цвета скорости, под точками станций.
                        style.addSource(GeoJsonSource(TRAIN_TRACK_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        val lineWidth = Expression.interpolate(
                            Expression.linear(), Expression.zoom(),
                            Expression.stop(6, 3f), Expression.stop(12, 5.5f), Expression.stop(16, 8f),
                        )
                        val casingWidth = Expression.interpolate(
                            Expression.linear(), Expression.zoom(),
                            Expression.stop(6, 5.5f), Expression.stop(12, 8.5f), Expression.stop(16, 11f),
                        )
                        val speedColor = speedColorExpression(SpeedProfile.FREIGHT)
                        style.addLayerBelow(
                            LineLayer("train-map-track-casing", TRAIN_TRACK_SOURCE).withProperties(
                                PropertyFactory.lineColor(routeCasing),
                                PropertyFactory.lineOpacity(if (darkStyle) 0.72f else 0.9f),
                                PropertyFactory.lineWidth(casingWidth),
                                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-stops-layer",
                        )
                        style.addLayerBelow(
                            LineLayer("train-map-track-layer", TRAIN_TRACK_SOURCE).withProperties(
                                PropertyFactory.lineColor(speedColor),
                                PropertyFactory.lineWidth(lineWidth),
                                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-stops-layer",
                        )
                        // «Хвост» от последней точки трека до текущего положения (жирная линия не отстаёт от маркера) и
                        // пунктир поверх участков вне путей (отклонение от рельсов > 50 м).
                        style.addSource(GeoJsonSource(TRAIN_TAIL_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addSource(GeoJsonSource(TRAIN_OFF_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayerBelow(
                            LineLayer("train-map-tail-casing", TRAIN_TAIL_SOURCE).withProperties(
                                PropertyFactory.lineColor("#FFFFFF"),
                                PropertyFactory.lineOpacity(0.9f),
                                PropertyFactory.lineWidth(casingWidth),
                                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-stops-layer",
                        )
                        style.addLayerBelow(
                            LineLayer("train-map-tail-layer", TRAIN_TAIL_SOURCE).withProperties(
                                PropertyFactory.lineColor(speedColor),
                                PropertyFactory.lineWidth(lineWidth),
                                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-stops-layer",
                        )
                        style.addLayerBelow(
                            LineLayer("train-map-off-layer", TRAIN_OFF_SOURCE).withProperties(
                                PropertyFactory.lineColor(if (darkStyle) "#A3AFB5" else "#0A0E14"),
                                PropertyFactory.lineWidth(1.6f),
                                PropertyFactory.lineDasharray(arrayOf(1.5f, 2f)),
                            ),
                            "train-map-stops-layer",
                        )
                        // Состав: линия длиной с поезд от положения назад вдоль оси участка профиля (приглушённая окантовка + линия цвета темы).
                        style.addSource(GeoJsonSource(TRAIN_BODY_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayerBelow(
                            LineLayer("train-map-body-casing", TRAIN_BODY_SOURCE).withProperties(
                                PropertyFactory.lineColor(routeCasing),
                                PropertyFactory.lineOpacity(if (darkStyle) 0.78f else 0.95f),
                                PropertyFactory.lineWidth(casingWidth),
                                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-stops-layer",
                        )
                        style.addLayerBelow(
                            LineLayer("train-map-body-layer", TRAIN_BODY_SOURCE).withProperties(
                                PropertyFactory.lineColor(if (darkStyle) "#5AB7D9" else "#0A84FF"),
                                PropertyFactory.lineWidth(lineWidth),
                                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                            ),
                            "train-map-stops-layer",
                        )
                        // Участки «нет данных» (потеря сигнала, разрыв записи > 90 с): серый пунктир, не стоянка и не скорость.
                        style.addSource(GeoJsonSource(TRAIN_NODATA_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayerBelow(
                            LineLayer("train-map-nodata-layer", TRAIN_NODATA_SOURCE).withProperties(
                                PropertyFactory.lineColor("#546E7A"),
                                PropertyFactory.lineWidth(4f),
                                PropertyFactory.lineDasharray(arrayOf(1.2f, 1.6f)),
                            ),
                            "train-map-stops-layer",
                        )
                        // Остановки (станции поезда и стоянки по треку) и выбранная тапом точка — поверх всего, кроме «я».
                        style.addSource(GeoJsonSource(TRAIN_MARKS_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addSource(GeoJsonSource(TRAIN_SEL_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayerBelow(
                            CircleLayer("train-map-marks-layer", TRAIN_MARKS_SOURCE).withProperties(
                                PropertyFactory.circleRadius(7f),
                                PropertyFactory.circleColor(if (darkStyle) "#C98D5B" else "#D96024"),
                                PropertyFactory.circleStrokeColor(if (darkStyle) "#303A40" else "#FFFFFF"),
                                PropertyFactory.circleStrokeWidth(2.5f),
                            ),
                            "train-map-me-arrow",
                        )
                        style.addLayerBelow(
                            SymbolLayer("train-map-marks-label", TRAIN_MARKS_SOURCE).withProperties(
                                PropertyFactory.textField(Expression.get("name")),
                                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                                PropertyFactory.textSize(11f),
                                PropertyFactory.textOffset(arrayOf(0f, 1.3f)),
                                PropertyFactory.textAnchor("top"),
                                PropertyFactory.textColor(stopText),
                                PropertyFactory.textHaloColor(stopHalo),
                                PropertyFactory.textHaloWidth(if (darkStyle) 1.8f else 1.5f),
                                PropertyFactory.textAllowOverlap(true),
                                PropertyFactory.textIgnorePlacement(true),
                            ).also { it.setFilter(Expression.eq(Expression.get("show"), 1)) },
                            "train-map-me-arrow",
                        )
                        style.addLayerBelow(
                            CircleLayer("train-map-sel-layer", TRAIN_SEL_SOURCE).withProperties(
                                PropertyFactory.circleRadius(9f),
                                PropertyFactory.circleColor(if (darkStyle) "#B8C5CB" else "#FFFFFF"),
                                PropertyFactory.circleStrokeColor(if (darkStyle) "#303A40" else "#0A0E14"),
                                PropertyFactory.circleStrokeWidth(3.5f),
                            ),
                            "train-map-me-arrow",
                        )
                        // Предложенное место станции (поиск или тап пользователя): синяя точка с белой каймой, ждёт подтверждения.
                        style.addSource(GeoJsonSource(TRAIN_PROPOSAL_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addLayerBelow(
                            CircleLayer("train-map-proposal-layer", TRAIN_PROPOSAL_SOURCE).withProperties(
                                PropertyFactory.circleRadius(11f),
                                PropertyFactory.circleColor(if (darkStyle) "#58B8DF" else "#0A84FF"),
                                PropertyFactory.circleStrokeColor(if (darkStyle) "#D6E3E8" else "#FFFFFF"),
                                PropertyFactory.circleStrokeWidth(4f),
                            ),
                            "train-map-me-arrow",
                        )
                        // Флажок точки плана прибытия (этап 5).
                        style.addSource(GeoJsonSource(TRAIN_PLAN_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addImage(PLAN_FLAG_IMAGE, renderPlanFlag(density))
                        style.addLayerBelow(
                            SymbolLayer("train-map-plan-layer", TRAIN_PLAN_SOURCE).withProperties(
                                PropertyFactory.iconImage(PLAN_FLAG_IMAGE),
                                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM_LEFT),
                                PropertyFactory.iconAllowOverlap(true),
                                PropertyFactory.iconIgnorePlacement(true),
                            ),
                            "train-map-me-arrow",
                        )
                        // Начало и окончание пройденного пути (§6.9): значки поверх линии, под маркером «я».
                        style.addSource(GeoJsonSource(TRAIN_ENDS_SOURCE, FeatureCollection.fromFeatures(emptyList())))
                        style.addImage(END_START_IMAGE, renderTrackEndIcon(density, true))
                        style.addImage(END_FINISH_IMAGE, renderTrackEndIcon(density, false))
                        style.addLayerBelow(
                            SymbolLayer("train-map-ends-layer", TRAIN_ENDS_SOURCE).withProperties(
                                PropertyFactory.iconImage(Expression.get("icon")),
                                PropertyFactory.iconAllowOverlap(true),
                                PropertyFactory.iconIgnorePlacement(true),
                            ),
                            "train-map-me-arrow",
                        )
                        styleReady = true
                        styleGen++
                    }
                    installMapStyle = ::install
                    mv.addOnDidFinishLoadingStyleListener {
                        m.style?.let { st -> if (st.isFullyLoaded) runCatching { install(st) } }
                    }
                    appliedDarkMap = darkMap
                    appliedMorePaths = morePathsAtLowZoom
                    loadMapStyle(mv, m, darkMap, morePathsAtLowZoom) { style -> install(style) }
                }
                // Касания карты: палец на карте и момент последнего касания (возврат в слежение через 10 с без касаний).
                mv.setOnTouchListener { _, ev ->
                    when (ev.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                            fingerDown = true
                            lastInteractionMs = System.currentTimeMillis()
                        }
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                            fingerDown = false
                            lastInteractionMs = System.currentTimeMillis()
                        }
                    }
                    false
                }
            }
        }
        // Текущее место — как только карта и стиль готовы (разрешение — при необходимости).
        LaunchedEffect(styleReady) { if (styleReady && !viewOnly) requestOrShowLocation(center = !hasRoute) }
        // Линия по рельсам с сервера (всегда запрос; сохранённая — запас без сети), как на карте плеч.
        // Ключ - и сам маршрут: при входе из Главного поезд/плечо подгружаются уже после открытия карты (stops пусты ->
        // появляются), без этого запрос не повторялся и «Строим путь…» висело бесконечно.
        val routePointsKey = remember(stops) { stops.map { it.latitude to it.longitude } }
        LaunchedEffect(loadAttempt, routePointsKey, sectionAsRoute, sectionAxisLine) {
            if (sectionAsRoute) {
                // Линия маршрута — сама ось участка, без сети и запроса («участок = плечо»).
                railState = if (sectionAxisLine.size >= 2) {
                    ServicePhaseAutoFillViewModel.RailLineResult.Ok(sectionAxisLine, fromCache = true, fromOfflineSection = true)
                } else null
            } else if (hasRoute) {
                // Уже показанную линию (из кэша) не убираем на время перезапроса - карта не мигает.
                if (railState !is ServicePhaseAutoFillViewModel.RailLineResult.Ok) railState = null
                railState = loadPlannedRailLine(routePointsKey)
            }
        }
        // Станции плеча и остановки по треку точками; подписи — только те, что помещаются на текущем зуме
        // (LabelPlacer: не перекрывают точки и друг друга, в приоритете крайние и «впереди»).
        // Линия маршрута плеча ушла в модель: ресолвер участка плеча сверяет её с осями участков справочника
        // («смотреть не только на станции, но и на ось», 16.12.2026) - точек-станций бывает мало или они в других местах.
        LaunchedEffect(railState) {
            val line = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line ?: return@LaunchedEffect
            val forStops = lineForCurrentStops(line) ?: return@LaunchedEffect
            if (!sectionAsRoute) profileModel.routeLineBuilt(forStops)
        }
        // Промежуточные станции плеча при построении маршрута (17.12.2026, по слову владельца: «поиск выполнялся
        // всегда»): линия построена, а станций у плеча нет - ищем вдоль ЭТОЙ же линии (путь строго через её точки,
        // «молчаливых кратчайших путей» нет) и записываем в плечо. Один раз на плечо за запуск; концы и расстояние
        // плеча не трогаем. Не вышло (сеть, лимит) - молча, повторится при следующем построении.
        val legStationsFilledFor = remember { mutableStateOf(setOf<String>()) }
        LaunchedEffect(railState, legCtx?.phase?.id, sectionAsRoute) {
            // Только линия ЭТОГО плеча: railState до перестройки держит прежнюю (маршрут «не мигает»), её via-точки
            // чужие - фильтр по остановкам, как у подсылки routeLineBuilt.
            val line = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line?.let { lineForCurrentStops(it) }
            if (line == null) return@LaunchedEffect
            if (sectionAsRoute || viewOnly) return@LaunchedEffect
            val ctx = legCtx ?: return@LaunchedEffect
            val phase = ctx.phase ?: return@LaunchedEffect
            val fill = fillLegStations ?: return@LaunchedEffect
            if (phase.intermediateStations.isNotEmpty()) return@LaunchedEffect
            if (phase.id in legStationsFilledFor.value) return@LaunchedEffect
            val dep = phase.departurePoint?.let { it.latitude to it.longitude } ?: line.first()
            val arr = phase.arrivalPoint?.let { it.latitude to it.longitude } ?: line.last()
            // Путь задаём точками построенной линии (до 12 равномерно между концами) - поиск строго по этому маршруту.
            val inner = if (line.size <= 2) emptyList() else {
                val n = minOf(12, line.size - 2)
                (1..n).map { i -> line[((i.toDouble() / (n + 1)) * (line.size - 1)).toInt().coerceIn(1, line.size - 2)] }
            }
            // Отметку ставим ПОСЛЕ вызова: перестройка линии меняет ключ эффекта и отменяет корутину посреди
            // запроса - отменённая попытка не должна навсегда закрыть плечо.
            val found = fill(phase.departureStation, phase.arrivalStation, ctx.country, listOf(dep) + inner + listOf(arr))
            legStationsFilledFor.value = legStationsFilledFor.value + phase.id
            val current = legCtx?.phase
            if (!found.isNullOrEmpty() && current?.id == phase.id && current.intermediateStations.isEmpty()) {
                // Станции найдены по построенной линии — плечо «измерено по карте»: карточка «Плечо не проверено…
                // Определить» в ДУ-61 не появляется (17.12.2026, по слову владельца: «он же уже определён при выборе»).
                ctx.picker?.save(LegDetermination.withSignature(phase.copy(intermediateStations = found)), false)
            }
        }
        // Подпись «измерено по карте», устаревшая от автозаполнения станций (филл до 17.12.2026 подпись не пересчитывал):
        // в сохранённой подписи те же расстояние и крайние станции — промежуточные дописаны поверх измеренного плеча.
        // Пересчитываем подпись на месте, без сети и без линии маршрута (работает и когда показан участок, держащий
        // плечо): карточка «Плечо не проверено… Определить» в ДУ-61 не появляется.
        LaunchedEffect(legCtx?.phase) {
            val ctx = legCtx ?: return@LaunchedEffect
            val phase = ctx.phase ?: return@LaunchedEffect
            if (viewOnly || phase.intermediateStations.isEmpty() || phase.isMapVerified || !phase.isStationsDetermined) return@LaunchedEffect
            val old = phase.measuredSignature ?: return@LaunchedEffect
            if (old != phase.copy(intermediateStations = emptyList()).measuredSignatureFor(phase.distance)) return@LaunchedEffect
            ctx.picker?.save(LegDetermination.withSignature(phase), false)
        }
        // Готовность показа для лоадинга (17.12.2026, по слову владельца: «когда он скроется - всё готово»):
        // участок найден (или его точно нет / показываем плечо), станции определены (не идёт ни определение крайних,
        // ни автозаполнение промежуточных), линия маршрута собрана под текущие остановки, камера встала
        // ([arrangedSerial] двигнулся). Считаем заново на каждое изменение входов.
        LaunchedEffect(
            viewOnly, sectionAsRoute, hasRoute, stops, railState, arrangedSerial,
            profileModel.section, profileModel.noSectionShown, profileModel.loadingSection, profileModel.legHoldView,
            mapLeg?.running, legCtx?.phase?.id, legCtx?.phase?.intermediateStations, legStationsFilledFor.value,
        ) {
            val phase = legCtx?.phase
            val rail = railState
            mapReady.value = viewOnly ||
                (
                    // Участок: найден, показываем плечо или его точно нет (не в процессе поиска — иначе «нет рядом»
                    // мелькает, пока участок грузится).
                    profileModel.section != null || profileModel.legHoldView ||
                        (!profileModel.loadingSection && profileModel.noSectionShown)
                    ) &&
                (
                    // Станции: определение крайних не идёт; промежуточные либо есть, либо автозаполнение уже отработало.
                    mapLeg?.running != true && (!hasRoute || sectionAsRoute || phase == null ||
                        phase.intermediateStations.isNotEmpty() || phase.id in legStationsFilledFor.value)
                    ) &&
                (
                    // Линия маршрута построена под текущие остановки (или её не нужно строить / не вышло).
                    !hasRoute || sectionAsRoute || sectionAxisLine.isNotEmpty() ||
                        lineForCurrentStops((rail as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line) != null ||
                        rail is ServicePhaseAutoFillViewModel.RailLineResult.NoPath ||
                        rail is ServicePhaseAutoFillViewModel.RailLineResult.Failed
                    ) &&
                arrangedSerial > 0
        }
        val stopsState = remember { StopRefreshState() }
        fun refreshStopSources(cause: Int = REFRESH_DATA) {
            val m = map ?: return
            val style = m.style ?: return
            if (!alive.get() || !visible.get()) return
            // «Впереди» — вдоль рельсовой линии с сервера (не по прямым между станциями); без линии не выделяется.
            val railLine = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line
            val ahead = if (hasRoute) TrainMapRoute.nextAhead(stops, railLine, ActualRails.alongRouteFix(railLine, factLines, myFix))?.index else null
            val marks = track?.stops.orEmpty()
            data class Row(val lat: Double, val lon: Double, val name: String, val role: String, val sizeSp: Float, val dotR: Float, val prio: Int)
            val routeRows = if (!hasRoute) emptyList() else stops.mapIndexed { i, st ->
                val role = when {
                    i == ahead -> "ahead"
                    st.kind == null -> "terminal"
                    st.kind == ServicePhaseStationKind.HALT -> "halt"
                    else -> "station"
                }
                Row(
                    st.latitude, st.longitude, st.name, role,
                    if (role == "ahead" || role == "terminal") 13f else 11f,
                    when (role) { "ahead" -> 10.5f; "terminal" -> 8f; "halt" -> 4.25f; else -> 6f },
                    if (role == "ahead" || role == "terminal") 0 else 1,
                )
            }
            val markRows = marks.map { Row(it.latitude, it.longitude, stopTitle(it, stops), "mark", 11f, 8.5f, 1) }
            val rows = routeRows + markRows
            // Дешёвые признаки: состав подписей и «грубое» положение камеры. При обычных обновлениях GPS переиспользуем
            // подписи базовой карты из кэша; queryRenderedFeatures вызывается только для области вокруг подписей приложения.
            val rowsSig = "$styleGen|${rows.joinToString("|") { it.name + it.role + it.lat + it.lon }}"
            val cam = m.cameraPosition
            val camKey = "${Math.round(cam.zoom * 10)}|${Math.round(cam.bearing / 2)}|${mapView.width}x${mapView.height}"
            val camCenter = cam.target
            val nowUp = android.os.SystemClock.uptimeMillis()
            val shifted = camCenter == null || stopsState.centerLat.isNaN() || run {
                val a = m.projection.toScreenLocation(LatLng(stopsState.centerLat, stopsState.centerLon))
                val b = m.projection.toScreenLocation(camCenter)
                Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) > 0.15 * minOf(mapView.width, mapView.height)
            }
            val unchanged = camKey == stopsState.camKey && rowsSig == stopsState.rowsSig && !shifted
            if (unchanged) {
                // «Покой» карты после подгрузки тайлов: подписи базовой карты могли появиться - один повтор в окне
                // после последнего изменения камеры, не чаще раза в секунду (хвостовой запуск догоняет). Остальное - пропуск.
                if (cause != REFRESH_MAP_IDLE || nowUp - stopsState.camChangedAt > TILE_SETTLE_WINDOW_MS) return
                val wait = MIN_REFRESH_GAP_MS - (nowUp - stopsState.runAt)
                if (wait > 0) {
                    stopsState.pending?.let { mapView.removeCallbacks(it) }
                    val r = Runnable { refreshStopSources(REFRESH_MAP_IDLE) }
                    stopsState.pending = r
                    mapView.postDelayed(r, wait)
                    return
                }
            } else {
                stopsState.camChangedAt = nowUp
            }
            stopsState.pending?.let { mapView.removeCallbacks(it) }
            stopsState.pending = null
            stopsState.runAt = nowUp
            stopsState.camKey = camKey
            stopsState.rowsSig = rowsSig
            if (camCenter != null) {
                stopsState.centerLat = camCenter.latitude
                stopsState.centerLon = camCenter.longitude
            }
            val labelsCameraKey = "$styleGen|${cam.target}|${cam.zoom}|${cam.bearing}|${cam.tilt}|${mapView.width}x${mapView.height}"
            val baseLabelsViewportChanged = stopsState.baseLabelsStyleGen != styleGen ||
                stopsState.baseLabelsCamKey != labelsCameraKey || stopsState.baseLabelsRowsSig != rowsSig || stopsState.baseLabels == null
            if (baseLabelsViewportChanged) {
                stopsState.baseLabelsStyleGen = styleGen
                stopsState.baseLabelsCamKey = labelsCameraKey
                stopsState.baseLabelsRowsSig = rowsSig
                stopsState.baseLabelsCameraChangedAt = nowUp
                stopsState.baseLabels = null
            }
            val t0 = MapPerf.begin("refreshStopSources")
            val screenPts = com.z_company.core.ui.perf.ScreenPerf.section("map.project") { rows.map { r -> m.projection.toScreenLocation(LatLng(r.lat, r.lon)) } }
            // Подписи базовой карты (станции/места стиля): своя подпись с тем же названием рядом (<= 40 dp) не рисуется -
            // иначе два одинаковых названия накладываются друг на друга (SCREEN_SPECS §6.9). Повторный запрос нужен только
            // после смены охвата карты и во время короткого ожидания подписей тайлов, а не на каждом обновлении GPS.
            val labelsQueryAt = stopsState.baseLabelsQueryAt
            val settlingTiles = cause == REFRESH_MAP_IDLE &&
                nowUp - stopsState.baseLabelsCameraChangedAt <= TILE_SETTLE_WINDOW_MS &&
                nowUp - labelsQueryAt >= MIN_REFRESH_GAP_MS
            if (stopsState.baseLabels == null || (settlingTiles && stopsState.rendererReady)) {
                val queryMargin = LabelDedup.RADIUS_DP * density
                val queryBounds = mapQueryBoundsAround(
                    points = screenPts.map { MapScreenPoint(it.x, it.y) },
                    paddingPx = queryMargin.toFloat(),
                    viewportWidth = mapView.width.toFloat(),
                    viewportHeight = mapView.height.toFloat(),
                )
                if (stopsState.rendererReady) {
                    stopsState.baseLabels = if (queryBounds == null) {
                        emptyList()
                    } else {
                        com.z_company.core.ui.perf.ScreenPerf.section("map.baseLabels") {
                            baseMapLabels(
                                m,
                                RectF(queryBounds.left, queryBounds.top, queryBounds.right, queryBounds.bottom),
                                stopsState,
                                styleGen,
                            )
                        }
                    }
                    stopsState.baseLabelsQueryAt = nowUp
                }
            }
            val dups = if (rows.isEmpty()) emptySet() else LabelDedup.duplicates(
                rows.mapIndexed { i, r -> AppMapLabel(screenPts[i].x.toDouble(), screenPts[i].y.toDouble(), r.name) },
                stopsState.baseLabels.orEmpty(),
                LabelDedup.RADIUS_DP * density,
            )
            // Дубли подписей одного названия рядом (<= 300 м; остановки в парке станции): остаётся одна, ближайшая к центру карты.
            val center = m.cameraPosition.target
            val sameNameDups = if (center == null) emptySet() else LabelDedup.sameNameDuplicates(
                rows.map { LabelDedup.GeoLabel(it.lat, it.lon, it.name, it.prio) },
                center.latitude, center.longitude,
            )
            val items = rows.mapIndexed { i, r ->
                val pt = screenPts[i]
                val fs = r.sizeSp * density
                MapLabelItem(
                    pt.x.toDouble(), pt.y.toDouble(),
                    labelW = if (r.name.isBlank() || i in dups || i in sameNameDups) 0.0 else r.name.length * fs * 0.55,
                    labelH = fs * 1.3,
                    dotRadius = r.dotR.toDouble() * density,
                    priority = r.prio,
                )
            }
            val shown = com.z_company.core.ui.perf.ScreenPerf.section("map.placer") { LabelPlacer.visible(items) }
            MapPerf.end(context, "refreshStopSources", t0)
            fun feature(i: Int, r: Row) = Feature.fromGeometry(Point.fromLngLat(r.lon, r.lat)).apply {
                addStringProperty("name", r.name)
                addStringProperty("role", r.role)
                addNumberProperty("sort", r.prio)
                addNumberProperty("show", if (i in shown) 1 else 0)
            }
            // Перерисовка по событию «карта в покое» не должна зацикливаться: пишем источники, только если результат изменился.
            val sig = "$rowsSig|${shown.sorted()}"
            if (sig == stopsState.value) return
            stopsState.value = sig
            style.getSourceAs<GeoJsonSource>(TRAIN_STOPS_SOURCE)?.setGeoJson(
                FeatureCollection.fromFeatures(routeRows.mapIndexed { i, r -> feature(i, r) })
            )
            style.getSourceAs<GeoJsonSource>(TRAIN_MARKS_SOURCE)?.setGeoJson(
                FeatureCollection.fromFeatures(markRows.mapIndexed { i, r -> feature(routeRows.size + i, r) })
            )
        }
        LaunchedEffect(styleGen, styleReady, myFix, track, map, railState) { if (styleReady) refreshStopSources() }
        // Слушатели карты живут с момента загрузки стиля - дольше, чем актуальны локальные переменные (stops и пр.):
        // замыкание из старой композиции писало пустой источник станций, и точки пропадали после первого «карта в покое»
        // (15.12.2026). Через свежую ссылку слушатель всегда вызывает рефреш текущей композиции.
        val refreshStopsLatest by rememberUpdatedState<(Int) -> Unit> { cause -> refreshStopSources(cause) }
        DisposableEffect(map) {
            val m = map
            val listener = MapLibreMap.OnCameraIdleListener { refreshStopsLatest(REFRESH_CAMERA_IDLE) }
            // Подписи базовой карты подгружаются после остановки камеры (тайлы) - пересчитываем и по «карта в покое».
            val idle = MapView.OnDidBecomeIdleListener { refreshStopsLatest(REFRESH_MAP_IDLE) }
            // style-loaded приходит раньше первого кадра. Вызов queryRenderedFeatures до первого завершённого кадра
            // может упасть внутри MapLibre (MapRenderer::actor == null) при первом открытии карты.
            val firstFrame = MapView.OnDidFinishRenderingFrameListener { _, _, _ ->
                if (!stopsState.rendererReady && map != null) {
                    stopsState.rendererReady = true
                    mapView.post {
                        if (alive.get() && visible.get()) {
                            refreshStopsLatest(REFRESH_MAP_IDLE)
                        }
                    }
                }
            }
            m?.addOnCameraIdleListener(listener)
            mapView.addOnDidBecomeIdleListener(idle)
            mapView.addOnDidFinishRenderingFrameListener(firstFrame)
            onDispose {
                m?.removeOnCameraIdleListener(listener)
                mapView.removeOnDidBecomeIdleListener(idle)
                mapView.removeOnDidFinishRenderingFrameListener(firstFrame)
                stopsState.pending?.let { mapView.removeCallbacks(it) }
                stopsState.pending = null
            }
        }
        LaunchedEffect(Unit) {
            while (isActive) {
                nowMs = System.currentTimeMillis()
                delay(5_000)
            }
        }
        // Ручной жест (перетаскивание/зум) выключает следование; программные движения камеры — нет.
        DisposableEffect(map) {
            val m = map
            val l = MapLibreMap.OnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    lastInteractionMs = System.currentTimeMillis()
                    if (follow) {
                        // Запоминаем, что было до жеста: через FollowReturn.RETURN_DELAY_MS вернём слежение, масштаб и «еду по карте».
                        rideBeforeGesture = ride
                        zoomBeforeGesture = userZoom ?: m?.cameraPosition?.zoom
                    }
                    follow = false
                    userZoom = null
                    // Ручной жест выключает «еду по карте»; север возвращает кнопка-компас.
                    if (ride) ride = false
                }
            }
            val bearingListener = MapLibreMap.OnCameraMoveListener {
                // Шаг 0,5 градуса: компасу этого достаточно, лишние записи состояния не нужны.
                val b = m?.cameraPosition?.bearing ?: 0.0
                if (abs(b - mapBearingState.value) >= 0.5) mapBearingState.value = b
            }
            m?.addOnCameraMoveStartedListener(l)
            m?.addOnCameraMoveListener(bearingListener)
            onDispose {
                m?.removeOnCameraMoveStartedListener(l)
                m?.removeOnCameraMoveListener(bearingListener)
            }
        }
        // Выбранное на карте плечо без участка (legHold), а положение — вне его маршрута («Вне путей», 16.12.2026):
        // камера держится на маршруте плеча, как на дальнем участке; живые фиксы и возврат слежения её не уводят.
        // Линия — под текущие станции (lineForCurrentStops): старая линия прежнего маршрута «на путях» не считается.
        val legHoldRouteLine = lineForCurrentStops((railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line)
        val legHoldOffRoute = profileModel.legHoldView && !sectionAsRoute && run {
            val f = myFix
            f == null || legHoldRouteLine == null ||
                ((ActualRails.offsetFromAny(listOf(legHoldRouteLine) + factLines, f.latitude, f.longitude) ?: 0.0) > TrainMapRoute.SNAP_TOLERANCE_M)
        }
        // Коллектор фиктов ниже живёт с открытия карты: локальный Boolean он бы захватил замыканием на момент старта
        // (устаревал бы при смене плеча) - читаем актуальное значение через rememberUpdatedState (рецепт раунда 11).
        val legHoldOffRouteLatest by androidx.compose.runtime.rememberUpdatedState(legHoldOffRoute)
        // Живая геолокация: подписка только пока карта открыта (раньше было разовое «последнее известное» — позиция не
        // обновлялась). Обновляет маркер, скорость и, в режиме «следовать» при движении, плавно ведёт камеру.
        LaunchedEffect(styleReady, permGranted, sensitivity, autoRunning) {
            if (!styleReady || !permGranted || viewOnly) return@LaunchedEffect
            DeviceLocation.updates(context, sensitivity = sensitivity, onRejected = { gnssMonitor.onRejected() }).collect { f ->
                val m = map ?: return@collect
                if (!alive.get()) return@collect
                val moving = (f.speedKmh ?: 0.0) >= moveThresholdKmh
                locationDenied = false
                val fix = GeoFix(f.latitude, f.longitude, f.accuracyM)
                val fixAtMs = System.currentTimeMillis()
                myFix = fix
                // During a lock-screen recording, the foreground GPS service is the reliable source for profile voice alerts.
                if (!autoRunning) profileFix = ProfileGpsFix(fix, f.speedKmh, fixAtMs, fixAtMs)
                gnssMonitor.onFix(f.accuracyM)
                liveSpeed = f.speedKmh
                liveAtMs = fixAtMs
                val h = heading.update(f.latitude, f.longitude, f.speedKmh, f.bearing)
                headingDeg = h
                val shown = setMe(m, f.latitude, f.longitude, h)
                // Дальний участок или выбранное плечо без участка: камера стоит на них, живые фикты её не уводят к локации.
                if (follow && !profileModel.farSectionView && !legHoldOffRouteLatest && (moving || (ride && h != null))) {
                    // Масштаб — выбранный пользователем (кнопки «+»/«−»), иначе не меньше 14; в режиме «еду по карте»
                    // карта поворачивается по ходу движения.
                    val zoom = userZoom ?: maxOf(m.cameraPosition.zoom, 14.0)
                    val cam = CameraPosition.Builder().target(LatLng(shown.first, shown.second)).zoom(zoom)
                        .bearing(if (ride && h != null) h else m.cameraPosition.bearing).tilt(0.0).build()
                    m.easeCamera(CameraUpdateFactory.newCameraPosition(cam), 900)
                }
            }
        }
        // Загрузка записанного трека поезда — асинхронно; пока «АВТО» пишет, обновляется раз в 10 с.
        // Ошибка, пустой или «усохший» результат загрузки прежний путь не затирают (PathKeeper); пока пути нет - повторяем.
        suspend fun reloadTrack() {
            val loaded = try {
                loadTrack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            track = PathKeeper.keep(track, loaded) { it.points.size }
        }
        LaunchedEffect(Unit) {
            reloadTrack()
            while (isActive) {
                delay(10_000)
                if (!viewOnly && (GpsRecorder.isRunning.value || track == null)) reloadTrack()
            }
        }
        // Текущая скорость — живые точки записи, пока карта открыта.
        LaunchedEffect(Unit) {
            if (viewOnly) return@LaunchedEffect
            GpsRecorder.points.collect { p ->
                livePoints = PathKeeper.appendLive(
                    livePoints,
                    TrackPoint(p.timeMs, p.latitude, p.longitude, p.speedKmh, p.accuracyM, p.altitudeM, p.baroAltitudeM),
                )
                gnssMonitor.onFix(p.accuracyM)
                liveSpeed = p.speedKmh
                liveAtMs = p.timeMs
                // DeviceLocation updates may be throttled with the display off; use the existing foreground recorder
                // as the profile's live feed so alerts keep following accepted fixes while the phone is locked.
                // Время фикса ставит GNSS - свежесть для озвучки считает модель по времени поступления (часы телефона).
                if (!viewOnly) profileModel.onFix(
                    GeoFix(p.latitude, p.longitude, p.accuracyM), p.speedKmh, p.timeMs, System.currentTimeMillis(),
                )
            }
        }
        // Зоны без GPS: считаем при включении; пока идёт запись - обновляем раз в минуту.
        LaunchedEffect(gnssOn, autoRunning) {
            if (!gnssOn) {
                gnssZones = emptyList()
                return@LaunchedEffect
            }
            var first = true
            while (isActive) {
                val loaded = try {
                    GnssDeadZoneLocal.load(trackRepo)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (loaded != null) gnssZones = loaded
                if (first && gnssJustEnabled && loaded != null && loaded.isEmpty()) {
                    android.widget.Toast.makeText(context, com.z_company.domain.gnss.GnssDeadZoneText.EMPTY, android.widget.Toast.LENGTH_SHORT).show()
                }
                first = false
                if (!autoRunning) break
                delay(60_000)
            }
        }
        // Видимая область для запроса серверных ячеек: обновляется, когда камера остановилась.
        DisposableEffect(map, gnssOn) {
            val m = map
            fun update() {
                val b = runCatching { m?.projection?.visibleRegion?.latLngBounds }.getOrNull() ?: return
                gnssView = com.z_company.repository.remote_rest.tracks.GnssBbox(
                    b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast,
                )
            }
            val idle = MapLibreMap.OnCameraIdleListener { update() }
            if (gnssOn && m != null) {
                update()
                m.addOnCameraIdleListener(idle)
            } else {
                gnssView = null
            }
            onDispose { m?.removeOnCameraIdleListener(idle) }
        }
        LaunchedEffect(gnssOn, gnssView) {
            val view = gnssView
            if (!gnssOn || view == null) {
                gnssServer = emptyList()
                return@LaunchedEffect
            }
            // Не бросает: 404/429/503/сеть - тихо, остаётся кэш (или пусто).
            gnssServer = gnssRepo.load(view)
        }
        LaunchedEffect(styleGen, styleReady, gnssOn, gnssShown) {
            if (!styleReady) return@LaunchedEffect
            val style = map?.style ?: return@LaunchedEffect
            val shown = gnssShown
            style.getSourceAs<GeoJsonSource>(GNSS_ZONES_SOURCE)?.setGeoJson(gnssZoneFeatures(shown))
            if (!gnssOn && selection is TrainMapSelection.GnssZoneSel) selection = null
        }
        val drawnCount = remember { object { var value = 0 } }
        // Очистка пути одна на оба расчёта (отрисовка и поиск съезда на соседний путь) + «не чаще раза в N мс».
        val cleanCache = remember { PathCleanCache() }
        val throttle = remember { object { var trackAt = 0L; var devAt = 0L } }
        // Пройденный путь жирной линией: сегменты со скоростью, разрыв по времени линию прерывает.
        // Путь рисуется из ЛОКАЛЬНЫХ данных (Track.db + живые точки записи) и не зависит от интернета и рельсовой линии:
        // привязка к рельсам - улучшение; сбой привязки -> сырые точки. Слои переживают смену стиля (styleGen).
        LaunchedEffect(styleGen, styleReady, track, railState, factLines, livePoints.lastOrNull()?.timeMs) {
            if (!styleReady) return@LaunchedEffect
            // Живые точки приходят каждую секунду-несколько, а очистка + привязка + сборка GeoJSON всего пути стоят
            // десятки-сотни мс на слабом процессоре: перерисовываем не чаще TRACK_REDRAW_MIN_MS (новое событие
            // отменяет ожидание и пересчитывает ожидание заново, так что последнее состояние всегда будет нарисовано).
            val waitMs = TRACK_REDRAW_MIN_MS - (android.os.SystemClock.elapsedRealtime() - throttle.trackAt)
            if (waitMs > 0) delay(waitMs)
            throttle.trackAt = android.os.SystemClock.elapsedRealtime()
            // Привязка к ближайшему из путей (линия плеча + линии по факту) там, где отклонение ≤ 50 м; иначе сырые точки
            // («вне путей» - только если дальше 50 м от ЛЮБОГО известного пути; пунктир сверху).
            val railLine = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line
            val railLines = listOfNotNull(railLine) + factLines
            val raw = PathKeeper.withLive(track?.drawPoints.orEmpty(), livePoints)
            // Настоящие разрывы записи берём из ПОЛНЫХ точек: на упрощённой линии соседние вершины далеки по времени и без разрыва.
            val realGaps = com.z_company.domain.util.PathGaps.of(PathKeeper.withLive(track?.points.orEmpty(), livePoints))
            if (raw.isEmpty() && drawnCount.value > 0) return@LaunchedEffect
            val geo = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    MapPerf.measure(context, "trackBuild") {
                        // Стоянка -> один центроид, шипы убраны, упрощение 4 м (PathCleaner); привязка с гистерезисом по путям.
                        // GeoJSON собирается и сериализуется здесь же, вне главного потока.
                        buildTrackGeo(ActualRails.snapMarked(cleanCache.clean(raw), railLines), realGaps)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                buildTrackGeo(raw.map { TrainMapRoute.SnappedPoint(it, true) }, realGaps)
            }
            drawnCount.value = geo.segments
            snappedLast = geo.last
            val st = map?.style
            st?.getSourceAs<GeoJsonSource>(TRAIN_TRACK_SOURCE)?.setGeoJson(geo.trackJson)
            st?.getSourceAs<GeoJsonSource>(TRAIN_OFF_SOURCE)?.setGeoJson(geo.offJson)
            st?.getSourceAs<GeoJsonSource>(TRAIN_NODATA_SOURCE)?.setGeoJson(geo.noDataJson)
        }
        // Линия по факту: трек устойчиво ушёл (>15 м) от всех известных путей (соседний путь многопутного участка) ->
        // сервер строит линию по рельсам через via-точки трека (route/length, без изменения контракта); принимается,
        // только если проходит по точкам трека и не делает крупного объезда. Не удалось - остаётся прежнее поведение.
        LaunchedEffect(track, railState, livePoints.lastOrNull()?.timeMs) {
            val routeLine = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line ?: return@LaunchedEffect
            if (viewOnly || !hasRoute) return@LaunchedEffect
            // Поиск съезда тяжёлый (каждая точка против всех линий) и нужен лишь для редкого запроса линии - не чаще раза в 5 с.
            val waitMs = DEVIATION_CHECK_MIN_MS - (android.os.SystemClock.elapsedRealtime() - throttle.devAt)
            if (waitMs > 0) delay(waitMs)
            throttle.devAt = android.os.SystemClock.elapsedRealtime()
            val raw = PathKeeper.withLive(track?.drawPoints.orEmpty(), livePoints)
            val run = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                MapPerf.measure(context, "deviationRun") {
                    ActualRails.deviationRun(cleanCache.clean(raw), listOf(routeLine) + factLines)
                }
            } ?: return@LaunchedEffect
            val key = ActualRails.runKey(run)
            if (!triedFactRuns.add(key)) return@LaunchedEffect
            val res = loadRailLine(ActualRails.viaPoints(run))
            val line = (res as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line
            if (line != null && ActualRails.accept(run, line)) {
                factLines = ActualRails.withFactLine(factLines, line)
            }
            // Сбой/отказ: тот же участок не запрашиваем повторно; растущий участок (другой ключ) попробует снова.
        }
        // Пунктир впереди по факту: поезд ушёл с проложенного пути на другой (выход со станции с многими путями) -
        // линия от текущего положения до ближайшей станции впереди и далее строится заново по рельсам (тот же route/length).
        // Позади съезда остаётся прежняя линия; вернулись на прежний путь - показывается прежняя.
        val rerouteState = remember {
            object {
                var offCount = 0; var onCount = 0; var busy = false
                var lastOnLine: Pair<Double, Double>? = null
                var lastReqAt = 0L; var lastReqFix: Pair<Double, Double>? = null
            }
        }
        LaunchedEffect(myFix, railState) {
            val routeLine = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line ?: return@LaunchedEffect
            if (viewOnly || !hasRoute) return@LaunchedEffect
            val fix = myFix ?: return@LaunchedEffect
            val rs = rerouteState
            val offset = ActualRails.project(listOf(routeLine), fix.latitude, fix.longitude)?.projection?.offsetM ?: return@LaunchedEffect
            if (offset <= ActualRails.DEVIATION_M) {
                rs.lastOnLine = fix.latitude to fix.longitude
                rs.offCount = 0
                if (aheadReroute != null && ++rs.onCount >= 5) { aheadReroute = null; rs.onCount = 0; rs.lastReqFix = null }
                return@LaunchedEffect
            }
            rs.onCount = 0
            if ((liveSpeed ?: 0.0) < moveThresholdKmh || ++rs.offCount < 5 || rs.busy) return@LaunchedEffect
            val nowReal = android.os.SystemClock.elapsedRealtime()
            val last = rs.lastReqFix
            if (nowReal - rs.lastReqAt < REROUTE_MIN_MS ||
                (last != null && TrackAnalysis.distanceM(last.first, last.second, fix.latitude, fix.longitude) < REROUTE_MIN_MOVE_M)
            ) return@LaunchedEffect
            val ahead = TrainMapRoute.nextAhead(stops, routeLine, ActualRails.alongRouteFix(routeLine, factLines, fix))?.index
                ?: return@LaunchedEffect
            val points = listOf(fix.latitude to fix.longitude) + stops.drop(ahead).map { it.latitude to it.longitude }
            if (points.size < 2) return@LaunchedEffect
            rs.busy = true
            rs.lastReqAt = nowReal
            rs.lastReqFix = fix.latitude to fix.longitude
            val divergedAt = rs.lastOnLine
            // Запрос не привязан к ключам эффекта (новый фикс каждую секунду его перезапускал бы).
            scope.launch {
                try {
                    val res = loadRailLine(points) as? ServicePhaseAutoFillViewModel.RailLineResult.Ok
                    val line = res?.line?.takeIf { !res.fromCache && it.size >= 2 } ?: return@launch
                    val startOk = TrackAnalysis.distanceM(line.first().first, line.first().second, fix.latitude, fix.longitude) <= REROUTE_START_M
                    val chord = points.zipWithNext().sumOf { (a, b) -> TrackAnalysis.distanceM(a.first, a.second, b.first, b.second) }
                    val lenOk = TrainMapRoute.cumulativeM(line).last() <= chord * ActualRails.MAX_DETOUR_RATIO + ActualRails.DETOUR_SLACK_M
                    if (!startOk || !lenOk) return@launch
                    // Прежняя линия - до места съезда, дальше новая.
                    val cut = divergedAt?.let { d -> routeLine.indices.minByOrNull { TrackAnalysis.distanceM(routeLine[it].first, routeLine[it].second, d.first, d.second) } }
                    aheadReroute = (cut?.let { routeLine.take(it + 1) }.orEmpty()) + line
                } finally {
                    rs.busy = false
                }
            }
        }
        // «Хвост»: пока «АВТО» пишет, жирная линия дорисовывается от последней точки трека до текущего положения
        // (трек прорежен и подгружается раз в 10 с, из-за чего линия отставала от маркера на 60-100 м).
        val railLineNow = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line
        LaunchedEffect(styleGen, styleReady, myFix, snappedLast, autoRunning, liveSpeed, factLines) {
            if (!styleReady || viewOnly) return@LaunchedEffect
            val src = map?.style?.getSourceAs<GeoJsonSource>(TRAIN_TAIL_SOURCE) ?: return@LaunchedEffect
            val last = snappedLast
            val fix = myFix
            val now = System.currentTimeMillis()
            if (!autoRunning || last == null || fix == null || now - last.timeMs > TrackAnalysis.GAP_MS ||
                TrackAnalysis.distanceM(last.latitude, last.longitude, fix.latitude, fix.longitude) < 3.0 ||
                // Стоянка: GPS «гуляет» - хвост не рисуем (иначе зигзаг от последней точки к дрейфующему маркеру).
                ((liveSpeed ?: Double.MAX_VALUE) < PathCleaner.STILL_KMH &&
                    TrackAnalysis.distanceM(last.latitude, last.longitude, fix.latitude, fix.longitude) < PathCleaner.STILL_RADIUS_M)
            ) {
                src.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
                return@LaunchedEffect
            }
            var endLat = fix.latitude
            var endLon = fix.longitude
            val pr = ActualRails.project(listOfNotNull(railLineNow) + factLines, endLat, endLon)?.projection
            if (pr != null && pr.offsetM <= TrainMapRoute.SNAP_TOLERANCE_M) {
                endLat = pr.latitude
                endLon = pr.longitude
            }
            src.setGeoJson(
                Feature.fromGeometry(
                    LineString.fromLngLats(listOf(Point.fromLngLat(last.longitude, last.latitude), Point.fromLngLat(endLon, endLat)))
                ).apply { addNumberProperty("speed", liveSpeed ?: last.speedKmh ?: -1.0) }
            )
        }
        // Поезд на плане: либо линия длиной с поезд вдоль оси участка профиля (от положения назад), либо значок навигации - не оба
        // сразу. Линия не строится (нет длины поезда, положения на оси или участка) - показывается значок.
        val bodyLive = profileModel.live
        val bodyPos = profileModel.position
        val bodyLengthKm = profileModel.trainLengthKm
        val bodyPath = remember(trainAsLine, bodyLive, bodyPos, bodyLengthKm) {
            if (trainAsLine && bodyLive != null && bodyLengthKm != null) bodyLive.trainPath(bodyLengthKm, profileModel.trainFlipped) else emptyList()
        }
        val bodyShown = bodyPath.size >= 2
        LaunchedEffect(styleGen, styleReady, bodyPath) {
            if (!styleReady) return@LaunchedEffect
            val st = map?.style ?: return@LaunchedEffect
            val src = st.getSourceAs<GeoJsonSource>(TRAIN_BODY_SOURCE) ?: return@LaunchedEffect
            if (bodyShown) {
                src.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(bodyPath.map { (lat, lon) -> Point.fromLngLat(lon, lat) })))
            } else {
                src.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            }
            st.getLayerAs<SymbolLayer>("train-map-me-arrow")
                ?.setProperties(PropertyFactory.visibility(if (bodyShown) Property.NONE else Property.VISIBLE))
        }
        // Предупреждения на участке: жёлтая линия по рельсам подложки (ось участка редкая и уходит с путей) и карточка-подпись.
        val warnings = profileModel.mapWarnings
        val warnKey = warnings.map { (sec, r) -> Triple(sec.id to sec.axisHash, r.warning, r.fromKm to r.toKm) }
        val calibrationStore = remember { ProfileCalibrationStore(context) }
        val calibrationNow = profileModel.calibrationKm
        val warningPaths = remember(warnKey, calibrationNow) {
            warnings.mapNotNull { (sec, r) ->
                val shiftKm = calibrationStore.get(sec.id, sec.axisHash)
                val axisLenKm = sec.axis.locator.lengthKm.takeIf { it > 0 } ?: sec.lengthKm
                val fromKm = (r.fromKm - shiftKm).coerceIn(0.0, axisLenKm)
                val toKm = (r.toKm - shiftKm).coerceIn(0.0, axisLenKm)
                val lenKm = (toKm - fromKm).coerceAtLeast(0.0)
                val step = (lenKm / 40).coerceIn(0.005, 0.02)
                val path = com.z_company.domain.track.AxisSlice.smooth(sec.axis.points, fromKm, toKm, step)
                path.takeIf { it.size >= 2 }?.let { r.warning.id to WarningPathGeometry(it, step * 1000) }
            }.toMap()
        }
        var warnRails by remember { mutableStateOf<List<List<Pair<Double, Double>>>>(emptyList()) }
        DisposableEffect(map, warnings.isNotEmpty(), styleReady, styleGen, warningPaths) {
            val on = warnings.isNotEmpty() && styleReady && warningPaths.isNotEmpty()
            var previousCameraKey = ""
            var cameraChangedAt = android.os.SystemClock.uptimeMillis()
            var lastQueryAt = 0L
            var pendingQuery: Runnable? = null
            var firstFrameSeen = false
            fun refresh(allowLateTileRefresh: Boolean = false) {
                val m = map ?: return
                if (!alive.get() || !visible.get()) return
                // Запрос слоёв до первого кадра или при скрытой карте может обратиться к уничтожаемому рендереру.
                if (!stopsState.rendererReady || m.style?.isFullyLoaded != true || mapView.width == 0 || mapView.height == 0) return
                val camera = m.cameraPosition
                val cameraKey = "$styleGen|${Math.round(camera.zoom * 10)}|${Math.round(camera.bearing / 2)}|${camera.target}|${mapView.width}x${mapView.height}"
                val now = android.os.SystemClock.uptimeMillis()
                if (cameraKey != previousCameraKey) {
                    previousCameraKey = cameraKey
                    cameraChangedAt = now
                }
                // Camera-idle and map-idle can arrive back-to-back. Query at most once a second and
                // retry briefly while tiles settle; later map-idle events still refresh at a lower rate.
                val withinTileSettleWindow = now - cameraChangedAt <= TILE_SETTLE_WINDOW_MS
                if (!withinTileSettleWindow && !allowLateTileRefresh) return
                val minQueryGap = if (withinTileSettleWindow) MIN_REFRESH_GAP_MS else LATE_TILE_REFRESH_GAP_MS
                val waitForThrottle = minQueryGap - (now - lastQueryAt)
                if (lastQueryAt != 0L && waitForThrottle > 0L) {
                    pendingQuery?.let { mapView.removeCallbacks(it) }
                    val pending = Runnable { pendingQuery = null; refresh(allowLateTileRefresh) }
                    pendingQuery = pending
                    mapView.postDelayed(pending, waitForThrottle)
                    return
                }
                val warningPoints = warningPaths.values.flatMap { it.points }
                if (warningPoints.isEmpty()) return
                val screenPoints = warningPoints.map { (lat, lon) ->
                    val point = m.projection.toScreenLocation(LatLng(lat, lon))
                    MapScreenPoint(point.x, point.y)
                }
                val paddingPx = warningPoints.maxOf { (lat, _) ->
                    (250.0 / m.projection.getMetersPerPixelAtLatitude(lat).coerceAtLeast(0.01)).toFloat()
                } + 12f * density
                val bounds = mapQueryBoundsAround(
                    points = screenPoints,
                    paddingPx = paddingPx,
                    viewportWidth = mapView.width.toFloat(),
                    viewportHeight = mapView.height.toFloat(),
                ) ?: return
                warnRails = RailSnap.railLines(m, RectF(bounds.left, bounds.top, bounds.right, bounds.bottom))
                lastQueryAt = now
            }
            val idle = MapLibreMap.OnCameraIdleListener { refresh() }
            val mapIdle = MapView.OnDidBecomeIdleListener { refresh(allowLateTileRefresh = true) }
            val firstFrame = MapView.OnDidFinishRenderingFrameListener { _, _, _ ->
                if (!firstFrameSeen && stopsState.rendererReady) {
                    firstFrameSeen = true
                    refresh()
                }
            }
            if (on && map != null) {
                refresh()
                map?.addOnCameraIdleListener(idle)
                mapView.addOnDidBecomeIdleListener(mapIdle)
                mapView.addOnDidFinishRenderingFrameListener(firstFrame)
            }
            onDispose {
                pendingQuery?.let { mapView.removeCallbacks(it) }
                pendingQuery = null
                map?.removeOnCameraIdleListener(idle)
                mapView.removeOnDidBecomeIdleListener(mapIdle)
                mapView.removeOnDidFinishRenderingFrameListener(firstFrame)
            }
        }
        // Ручная привязка профиля сдвигает положение поезда по км, а не зону: на плане зона рисуется там, где поезд входит в неё по
        // профилю (и по записи журнала) - границы на оси смещаются на -поправку своего участка.
        LaunchedEffect(styleGen, styleReady, warnKey, warnRails, calibrationNow) {
            if (!styleReady) return@LaunchedEffect
            val st = map?.style ?: return@LaunchedEffect
            val lines = st.getSourceAs<GeoJsonSource>(TRAIN_WARN_SOURCE) ?: return@LaunchedEffect
            val labels = st.getSourceAs<GeoJsonSource>(TRAIN_WARN_LABEL_SOURCE) ?: return@LaunchedEffect
            val lineFeatures = ArrayList<Feature>()
            val labelFeatures = ArrayList<Feature>()
            warnings.forEach { (sec, r) ->
                val warningPath = warningPaths[r.warning.id] ?: return@forEach
                val path = warningPath.points
                val snapped = if (r.warning.trackLabel == null) RailSnap.snap(path, warnRails, warningPath.stepM) else emptyList()
                val segments = snapped.ifEmpty { listOf(path) }
                segments.forEach { seg ->
                    lineFeatures += Feature.fromGeometry(LineString.fromLngLats(seg.map { (lat, lon) -> Point.fromLngLat(lon, lat) }))
                }
                val anchor = RailSnap.midpoint(segments.maxByOrNull { RailSnap.lengthM(it) } ?: path)
                val w = r.warning
                val iconId = "warn-${w.id}"
                val range = if (w.startAbsKm != null && w.endAbsKm != null)
                    com.z_company.domain.track.KmMarks.position(w.startAbsKm!!).textToPicket() + " — " + com.z_company.domain.track.KmMarks.position(w.endAbsKm!!).textToPicket()
                else ""
                val subtitle = com.z_company.domain.track.restrictionPlaceWithTrack(range, w.trackLabel)
                st.addImage(iconId, renderWarningCallout(context, w.title, subtitle, density))
                labelFeatures += Feature.fromGeometry(Point.fromLngLat(anchor.second, anchor.first))
                    .apply { addStringProperty("icon", iconId); addStringProperty("wid", w.id) }
            }
            lines.setGeoJson(FeatureCollection.fromFeatures(lineFeatures))
            labels.setGeoJson(FeatureCollection.fromFeatures(labelFeatures))
        }
        // Масштаб при открытии: видна вся длина поезда. Один раз; если камера и так охватывает маршрут или трек - их охват шире.
        var trainFitted by remember { mutableStateOf(false) }
        LaunchedEffect(styleGen, styleReady, bodyShown) {
            if (!styleReady || !bodyShown || trainFitted || hasRoute || track != null) return@LaunchedEffect
            val m = map ?: return@LaunchedEffect
            trainFitted = true
            val pad = (48 * density).toInt()
            fitCameraTo(m, bodyPath, pad, pad * 2, pad * 2, pad * 3, animate = true)
            // Дальше слежение держит этот масштаб (не меньше 14), а не прежний шаг «+»/«−».
            userZoom = null
        }
        LaunchedEffect(Unit) { displayZone = runCatching { loadZone() }.getOrDefault(displayZone) }
        // Флажок на карте: цель, если включено «Показывать цель на экране Карты».
        val activeTarget = plan?.takeIf { it.showOnMap }?.target
        LaunchedEffect(styleGen, styleReady, activeTarget) {
            if (!styleReady) return@LaunchedEffect
            val src = map?.style?.getSourceAs<GeoJsonSource>(TRAIN_PLAN_SOURCE) ?: return@LaunchedEffect
            val t = activeTarget
            if (t == null) src.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            else src.setGeoJson(Point.fromLngLat(t.longitude, t.latitude))
        }
        // Смена значка положения (настройки или быстрый выбор) - заново регистрируем картинку слоя.
        LaunchedEffect(styleGen, styleReady, positionIcon) {
            if (!styleReady) return@LaunchedEffect
            map?.style?.addImage(ME_ICON_IMAGE, renderPositionIcon(context, positionIcon, (positionIcon.mapHeightDp * density).toInt()))
        }
        // Смена шкалы (пассажирский поезд) - перекрасить линию пути и «хвост».
        LaunchedEffect(styleGen, styleReady, speedProfile) {
            if (!styleReady) return@LaunchedEffect
            val expr = speedColorExpression(speedProfile)
            map?.style?.getLayerAs<LineLayer>("train-map-track-layer")?.setProperties(PropertyFactory.lineColor(expr))
            map?.style?.getLayerAs<LineLayer>("train-map-tail-layer")?.setProperties(PropertyFactory.lineColor(expr))
        }
        // Начало и окончание пути (§6.9). Окончание - только когда запись не идёт (иначе конец - это текущее положение).
        LaunchedEffect(styleGen, styleReady, track, autoRunning) {
            if (!styleReady) return@LaunchedEffect
            val src = map?.style?.getSourceAs<GeoJsonSource>(TRAIN_ENDS_SOURCE) ?: return@LaunchedEffect
            val pts = track?.points.orEmpty()
            val feats = ArrayList<Feature>(2)
            pts.firstOrNull()?.let {
                feats += Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply { addStringProperty("icon", END_START_IMAGE) }
            }
            if (pts.size >= 2 && (viewOnly || !autoRunning)) {
                pts.last().let {
                    feats += Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply { addStringProperty("icon", END_FINISH_IMAGE) }
                }
            }
            src.setGeoJson(FeatureCollection.fromFeatures(feats))
        }
        LaunchedEffect(styleGen, styleReady, proposal) {
            if (!styleReady) return@LaunchedEffect
            val src = map?.style?.getSourceAs<GeoJsonSource>(TRAIN_PROPOSAL_SOURCE) ?: return@LaunchedEffect
            val pr = proposal
            if (pr == null) src.setGeoJson(FeatureCollection.fromFeatures(emptyList())) else src.setGeoJson(Point.fromLngLat(pr.longitude, pr.latitude))
        }
        // Маркер выбранной точки/остановки.
        LaunchedEffect(styleGen, styleReady, selection) {
            if (!styleReady) return@LaunchedEffect
            val src = map?.style?.getSourceAs<GeoJsonSource>(TRAIN_SEL_SOURCE) ?: return@LaunchedEffect
            when (val sel = selection) {
                is TrainMapSelection.PathPoint -> src.setGeoJson(Point.fromLngLat(sel.point.longitude, sel.point.latitude))
                is TrainMapSelection.Stop -> src.setGeoJson(Point.fromLngLat(sel.mark.longitude, sel.mark.latitude))
                is TrainMapSelection.Endpoint -> src.setGeoJson(Point.fromLngLat(sel.point.longitude, sel.point.latitude))
                is TrainMapSelection.GnssZoneSel -> src.setGeoJson(Point.fromLngLat(sel.zone.longitude, sel.zone.latitude))
                null -> src.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            }
        }
        // Тап: точка маршрута впереди (план прибытия, этап 5) → остановка (до 24 dp) → ближайшая точка пройденного пути (до 30 dp)
        // → иначе снять выбор. Точки позади - время и скорость пройденного, без плана.
        DisposableEffect(map) {
            val m = map
            val click = MapLibreMap.OnMapClickListener { latLng ->
                val pickName = missing
                if (pickingStation && pickName != null && onSetCoordinates != null) {
                    // Только отмечаем точку: сохранение - после подтверждения.
                    proposal = StationProposal(pickName, latLng.latitude, latLng.longitude, "Станция «$pickName» здесь?", "Точка отмечена на карте. Проверьте место и подтвердите.")
                    return@OnMapClickListener true
                }
                val tap = m!!.projection.toScreenLocation(latLng)
                val mpp = m.projection.getMetersPerPixelAtLatitude(latLng.latitude) * density
                val railLine = (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line
                // Тап по карточке предупреждения - редактирование.
                m.queryRenderedFeatures(android.graphics.PointF(tap.x, tap.y), "train-map-warn-label").firstOrNull()
                    ?.takeIf { it.hasProperty("wid") }?.getStringProperty("wid")?.let { id ->
                        profileModel.editWarning(id)
                        return@OnMapClickListener true
                    }
                // Тап по флажку сохранённого плана - снова открыть карточку.
                plan?.let { pl ->
                    val fp = m.projection.toScreenLocation(LatLng(pl.target.latitude, pl.target.longitude))
                    if (Math.hypot((fp.x - tap.x).toDouble(), (fp.y - tap.y).toDouble()) <= 28 * density) {
                        planOpen = true
                        return@OnMapClickListener true
                    }
                }
                val planTap = if (viewOnly || !hasRoute) null
                else ArrivalPlan.resolveTap(stops, railLine, ActualRails.alongRouteFix(railLine, factLines, myFix), latLng.latitude, latLng.longitude, mpp * 30.0, mpp * 24.0)
                if (planTap is ArrivalPlan.TapResult.Ahead) {
                    selection = null
                    planNote = null
                    targetPreselect = planTap.target
                    showTarget = true
                    return@OnMapClickListener true
                }
                val t = track
                // Начало/окончание пути (значки 28 dp) - раньше остановок: значок лежит сверху.
                fun nearPx(lat: Double, lon: Double): Double {
                    val p = m.projection.toScreenLocation(LatLng(lat, lon))
                    return Math.hypot((p.x - tap.x).toDouble(), (p.y - tap.y).toDouble())
                }
                val endPts = t?.points.orEmpty()
                val finishShown = endPts.size >= 2 && (viewOnly || !autoRunning)
                val endHit = listOfNotNull(
                    endPts.firstOrNull()?.let { TrainMapSelection.Endpoint(it, true) },
                    if (finishShown) TrainMapSelection.Endpoint(endPts.last(), false) else null,
                ).minByOrNull { nearPx(it.point.latitude, it.point.longitude) }
                    ?.takeIf { nearPx(it.point.latitude, it.point.longitude) <= 24 * density }
                if (endHit != null) {
                    selection = endHit
                    return@OnMapClickListener true
                }
                val stopHit = t?.stops?.minByOrNull { st ->
                    val p = m.projection.toScreenLocation(LatLng(st.latitude, st.longitude))
                    Math.hypot((p.x - tap.x).toDouble(), (p.y - tap.y).toDouble())
                }?.takeIf { st ->
                    val p = m.projection.toScreenLocation(LatLng(st.latitude, st.longitude))
                    Math.hypot((p.x - tap.x).toDouble(), (p.y - tap.y).toDouble()) <= 24 * density
                }
                if (stopHit != null) {
                    selection = TrainMapSelection.Stop(stopHit)
                    return@OnMapClickListener true
                }
                // Точки пишутся раз в 5 с: у линии (до 48 dp) берём ближайшую из двух соседних точек, иначе - ближайшую точку (30 dp).
                val hit = t?.let {
                    TrackAnalysis.nearestOnTrack(it.points, latLng.latitude, latLng.longitude, mpp * 30.0, mpp * 48.0)
                }
                if (hit != null) {
                    selection = TrainMapSelection.PathPoint(hit); chartPick = null
                    return@OnMapClickListener true
                }
                // Зона без GPS (пятно под линией): после пути и остановок, чтобы не мешать им.
                if (gnssOn) {
                    val zoneHit = gnssZoneAt(gnssShown, latLng.latitude, latLng.longitude, mpp * 24.0)
                    if (zoneHit != null) {
                        planNote = null
                        selection = TrainMapSelection.GnssZoneSel(zoneHit)
                        return@OnMapClickListener true
                    }
                }
                // Положение вне путей / не определено: карточка планирования недоступна, с пояснением.
                if (planTap == ArrivalPlan.TapResult.OffRail || planTap == ArrivalPlan.TapResult.NoFix) {
                    selection = null
                    planNote = if (planTap == ArrivalPlan.TapResult.OffRail) TrainMapPlanTexts.OFF_RAIL else TrainMapPlanTexts.NO_FIX
                    return@OnMapClickListener true
                }
                // Линии нет (не построилась): тап по станции плеча требует интернета - повторить построение или «Нет интернета».
                if (!viewOnly && hasRoute && railLine == null && railState is ServicePhaseAutoFillViewModel.RailLineResult.Failed &&
                    stops.any { TrackAnalysis.distanceM(latLng.latitude, latLng.longitude, it.latitude, it.longitude) <= mpp * 24.0 }
                ) {
                    networkGate.run { loadAttempt++ }
                    return@OnMapClickListener true
                }
                selection = null
                planNote = null
                false
            }
            m?.addOnMapClickListener(click)
            onDispose { m?.removeOnMapClickListener(click) }
        }
        // Пунктир, когда линия получена.
        LaunchedEffect(styleGen, styleReady, railState, aheadReroute) {
            if (!styleReady) return@LaunchedEffect
            val line = aheadReroute ?: (railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line ?: return@LaunchedEffect
            map?.style?.getSourceAs<GeoJsonSource>(TRAIN_ROUTE_SOURCE)?.setGeoJson(
                Feature.fromGeometry(LineString.fromLngLats(line.map { (lat, lon) -> Point.fromLngLat(lon, lat) }))
            )
        }
        // Камера охватывает маршрут (линию или станции), пройденный путь и текущее место; повторно — когда пришла линия,
        // трек или первая точка.
        LaunchedEffect(styleGen, styleReady, railState, myFix != null, track != null, profileModel.farSectionView) {
            val hasTrack = track != null
            if (!styleReady || (!hasRoute && !hasTrack)) {
                // Стиль готов, охватывать нечего - камера уже на месте; лоадинг этого ждёт (arrangedSerial).
                if (styleReady) arrangedSerial++
                return@LaunchedEffect
            }
            // В движении при включённом следовании камеру ведёт положение, а не охват маршрута.
            if (follow && (ride || liveSpeed?.let { it >= moveThresholdKmh } == true) && nowMs - liveAtMs < 15_000) {
                arrangedSerial++
                return@LaunchedEffect
            }
            val m = map ?: return@LaunchedEffect
            val line = lineForCurrentStops((railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line)
            val key = "${line?.size}|${myFix != null}|$hasTrack"
            if (fittedKey == key) {
                arrangedSerial++
                return@LaunchedEffect
            }
            fittedKey = key
            // Дальний участок или выбранное плечо без участка: охват - только маршрут, без текущей локации и трека.
            val farView = profileModel.farSectionView || legHoldOffRoute
            val pts = TrainMapRoute.cameraPoints(if (hasRoute) stops else emptyList(), line, if (sectionAsRoute || farView) null else myFix) +
                (if (farView) emptyList() else track?.drawPoints.orEmpty().map { it.latitude to it.longitude })
            val pad = (48 * density).toInt()
            // Сверху плашка, справа кнопки, снизу панели.
            fitCameraTo(m, pts, pad, pad * 2, pad * 2, pad * 3, animate = true, userZoom = userZoom)
            arrangedSerial++
        }
        // Дальний участок (15.12.2026, по слову владельца): карта показывают его целиком - охват по станциям и оси,
        // без перемещения к текущей локации. Общий охват выше исключает локацию и трек, но мог уже «уместиться» раньше -
        // здесь летим к участку при каждом его выборе.
        val farSectionId = profileModel.section?.id?.takeIf { profileModel.farSectionView }
        LaunchedEffect(farSectionId, styleReady) {
            if (farSectionId == null || !styleReady) return@LaunchedEffect
            val m = map ?: return@LaunchedEffect
            val pts = stops.map { it.latitude to it.longitude } + sectionAxisLine
            if (pts.size >= 2) {
                val pad = (48 * density).toInt()
                fitCameraTo(m, pts, pad, pad * 2, pad * 2, pad * 3, animate = true)
            }
            arrangedSerial++
        }
        // Выбранное плечо без участка (16.12.2026, по слову владельца: «маршрут нужно строить в любом случае»):
        // линия по рельсам строится по станциям плеча — при каждом выборе плеча камера летит к его маршруту
        // (как к дальнему участку), не остаётся у текущей локации. Ждём линию: она приходит от сервера после выбора.
        val legHoldId = pickedLegId?.takeIf { profileModel.legHoldView && !sectionAsRoute }
        LaunchedEffect(legHoldId, phasePickTick, railState) {
            if (legHoldId == null || !styleReady) return@LaunchedEffect
            val m = map ?: return@LaunchedEffect
            // Ждём линию ИМЕННО этого плеча: прежняя линия другого маршрута (пока грузится новая) габаритами
            // не пересекается со станциями плеча и охват не растягивает.
            val line = lineForCurrentStops((railState as? ServicePhaseAutoFillViewModel.RailLineResult.Ok)?.line) ?: return@LaunchedEffect
            val pts = stops.map { it.latitude to it.longitude } + line
            if (pts.size >= 2) {
                val pad = (48 * density).toInt()
                fitCameraTo(m, pts, pad, pad * 2, pad * 2, pad * 3, animate = true)
            }
            arrangedSerial++
        }
        DisposableEffect(Unit) {
            mapView.onStart()
            mapView.onResume()
            onDispose {
                alive.set(false)
                map = null
                mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            }
        }

        // Движение по маршруту: расстояние и время до ближайшей станции и до конечной (по рельсовой линии), обновляется с каждой точкой.
        // Положение для расчётов вдоль линии плеча: на «линии по факту» берётся проекция на линию плеча (не «вне путей»).
        val alongFix = remember(myFix, railLineNow, factLines) { ActualRails.alongRouteFix(railLineNow, factLines, myFix) }
        val liveFreshTop = liveSpeed != null && nowMs - liveAtMs < 15_000
        val progress = remember(stops, railLineNow, alongFix) {
            if (viewOnly || !hasRoute) null else TrainMapRoute.progress(stops, railLineNow, alongFix)
        }
        val etaSpeed = remember(progress, liveSpeed, liveFreshTop, track) {
            TrainMapRoute.etaSpeedKmh(if (liveFreshTop) liveSpeed else null, track?.points.orEmpty(), System.currentTimeMillis())
        }
        // Вне путей: текущее положение дальше 50 м от рельсовой линии маршрута.
        val offNow = remember(myFix, railLineNow, factLines) {
            val f = myFix
            if (viewOnly || f == null || railLineNow == null) false
            else (ActualRails.offsetFromAny(listOf(railLineNow) + factLines, f.latitude, f.longitude) ?: 0.0) > TrainMapRoute.SNAP_TOLERANCE_M
        }

        // Планирование прибытия: расстояние до точки плана по линии пересчитывается раз в ~5 с (тик nowMs) и с первым положением.
        val planTarget = plan?.target
        val planDistance = remember(planTarget, railLineNow, nowMs, alongFix != null) {
            planTarget?.let { t ->
                val byLine = ArrivalPlan.distance(railLineNow, alongFix, t)
                // Линия плеча не дала расстояния - по режимной карте (станции и положение на ней известны).
                if (byLine is ArrivalPlan.PlanDistance.OffRail || byLine is ArrivalPlan.PlanDistance.NoLine || byLine is ArrivalPlan.PlanDistance.NoFix) {
                    profileModel.axisDistanceTo(t)?.let { ArrivalPlan.PlanDistance.Ahead(it) } ?: byLine
                } else byLine
            }
        }
        val speedZonesRes = remember(nowMs, planDistance, profileModel.position) { if (plan != null) profileModel.speedZonesAhead(railLineNow, alongFix) else SpeedZonesResult(emptyList()) }
        val speedZones = speedZonesRes.zones
        // Точка достигнута/пройдена, не лежит на линии (сменили плечо) или план устарел - снять.
        LaunchedEffect(planDistance, plan, nowMs) {
            val d = planDistance
            val p = plan
            if (p != null && (ArrivalPlan.isStale(p, System.currentTimeMillis()) ||
                    d == ArrivalPlan.PlanDistance.Arrived || d == ArrivalPlan.PlanDistance.TargetNotOnLine)
            ) {
                plan = null
                TrainMapPlanStore.clear(context, arrivalKey)
            }
        }

        // Сеть вернулась, а линия из кэша / не построена / ещё строится - перезапрашиваем автоматически (плашка исчезнет сама).
        var wasOnline by remember { mutableStateOf(online) }
        LaunchedEffect(online) {
            val rs = railState
            val cachedOrFailed = rs == null || (rs is ServicePhaseAutoFillViewModel.RailLineResult.Ok && rs.fromCache && !rs.fromOfflineSection) ||
                rs is ServicePhaseAutoFillViewModel.RailLineResult.Failed
            if (hasRoute && RailRefetch.shouldRefetch(wasOnline, online, cachedOrFailed)) loadAttempt++
            wasOnline = online
        }

        // Слабый интернет: связь «есть», перехода офлайн->онлайн нет, поэтому линия из кэша / не построенная сама не обновлялась
        // до повторного входа. Пока так - повторяем запрос раз в RAIL_RETRY_MS (при успехе плашка исчезает сама).
        LaunchedEffect(railState, loadAttempt, hasRoute, online) {
            if (!hasRoute || !online || viewOnly) return@LaunchedEffect
            val rs = railState
            val stale = (rs is ServicePhaseAutoFillViewModel.RailLineResult.Ok && rs.fromCache && !rs.fromOfflineSection) ||
                rs is ServicePhaseAutoFillViewModel.RailLineResult.Failed
            if (!stale) return@LaunchedEffect
            delay(RAIL_RETRY_MS)
            loadAttempt++
        }

        // Возврат в слежение: через FollowReturn.RETURN_DELAY_MS без касаний камера снова ведётся за положением
        // (и «еду по карте», если было включено). Не возвращаем: открыта карточка планирования/выбранной точки/график/панель
        // значка, палец на карте, просмотр записанного трека.
        val followBlocked = selection != null || showChart || showSettings || showProfileFull || showTarget || planNote != null ||
            (plan?.showOnMap == true && planOpen)
        LaunchedEffect(followBlocked) { lastInteractionMs = System.currentTimeMillis() }
        LaunchedEffect(follow, followBlocked, fingerDown, lastInteractionMs, viewOnly, profileModel.farSectionView) {
            // Просмотр участка вне локации: камера остаётся на участке, к текущему положению не возвращается.
            if (follow || viewOnly || followBlocked || fingerDown || profileModel.farSectionView) return@LaunchedEffect
            delay(FollowReturn.remainingMs(System.currentTimeMillis(), lastInteractionMs))
            if (!FollowReturn.shouldReturn(follow, viewOnly, followBlocked, fingerDown, System.currentTimeMillis(), lastInteractionMs)) {
                return@LaunchedEffect
            }
            follow = true
            ride = rideBeforeGesture
            rideBeforeGesture = false
            val m = map
            val f = myFix
            if (m != null && f != null && alive.get()) {
                val zoom = zoomBeforeGesture?.coerceAtLeast(12.0) ?: maxOf(m.cameraPosition.zoom, 14.0)
                val h = headingDeg
                val cam = CameraPosition.Builder().target(LatLng(f.latitude, f.longitude)).zoom(zoom)
                    .bearing(if (ride && h != null) h else m.cameraPosition.bearing).tilt(0.0).build()
                m.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 600)
            }
        }

        CompositionLocalProvider(LocalPstMapColors provides PstMapColors.forMap(darkMap)) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Pst.bg)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { mapView.also { it.keepScreenOn = keepScreenOn } },
                update = { mv ->
                    mv.keepScreenOn = keepScreenOn
                    if (appliedDarkMap != null && (appliedDarkMap != darkMap || appliedMorePaths != morePathsAtLowZoom)) {
                        val currentMap = map
                        val installer = installMapStyle
                        if (currentMap != null && installer != null) {
                            appliedDarkMap = darkMap
                            appliedMorePaths = morePathsAtLowZoom
                            styleReady = false
                            loadMapStyle(mv, currentMap, darkMap, morePathsAtLowZoom) { style -> installer(style) }
                        }
                    }
                },
            )

            // Текущая скорость (живая точка записи, иначе последняя точка трека).
            val lastPoint = track?.points?.lastOrNull()
            val liveFresh = liveSpeed != null && nowMs - liveAtMs < 15_000
            val speedNow: Double? = if (viewOnly) null else if (liveFresh) liveSpeed else lastPoint?.speedKmh
            val zone = track?.zone ?: displayZone

            MapHudTypography {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapButton(onClick = onDismiss, description = "Назад") { PstIcon(PstIcons.ChevronLeft, 22.dp, Pst.text) }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .shadow(4.dp, RoundedCornerShape(16.dp))
                        .background(Pst.surface, RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = title,
                        style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                        color = Pst.text,
                        maxLines = 1,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    if (locationDenied) {
                        Text(
                            text = "Нет доступа к GPS",
                            style = Pst.sans.copy(fontSize = 12.sp),
                            color = Pst.textMuted,
                            maxLines = 1,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
                if (!viewOnly) {
                    Box(Modifier.coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.HELP))) {
                        MapButton(onClick = { mapHintsOpen = true }, description = "Подсказки") {
                            Text("?", style = Pst.sans.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                        }
                    }
                }
                Box(Modifier.coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.SETTINGS))) {
                    MapButton(onClick = { showSettings = true }, description = "Настройки карты") {
                        PstIcon(PstIcons.Settings, 22.dp, Pst.text)
                    }
                }
            }


            val chipsShown = trainChips.size >= 2 && !viewOnly
            if (chipsShown) {
                MapTrainChips(
                    chips = trainChips,
                    selectedId = profileTrainId,
                    onSelect = onSelectTrain,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(start = 12.dp, end = 12.dp, top = 64.dp),
                )
            }

            // Правый верхний угол (16.12.2026, по слову владельца): компактный блок скорости из профиля пути -
            // фактическая, допустимая, категория и смена впереди, на высоте индикатора GPS левой колонки, - а под ним
            // в той же колонке кнопки карты (компас, «+», «−», «Моё местоположение»): всегда ниже блока, не закрывают его.
            // Рисуется ДО левой колонки: блок «Станции плеча не определены» (и определение) поверх блока скорости,
            // его кнопки не перекрываются (16.12.2026, по слову владельца: «поверх блока скорости — только диалог»).
            val selectedSpeedNow = (selection as? TrainMapSelection.PathPoint)?.point?.speedKmh
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(end = 12.dp, top = if (chipsShown) 64.dp + MapTrainChipsHeight + 108.dp else 172.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProfileSpeedPanel(
                    model = profileModel,
                    speedKmh = if (viewOnly) selectedSpeedNow else speedNow,
                    window = profileModel.live?.let { profileModel.stripWindow(it, STRIP_BEHIND_KM + STRIP_AHEAD_KM) },
                    speedReady = profileSpeedReady,
                    onSpeedHint = null,
                    compact = true,
                )
                CompassSlot(
                    bearing = mapBearingState,
                    onClick = {
                        ride = false
                        map?.let { mm ->
                            mm.animateCamera(
                                CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(mm.cameraPosition).bearing(0.0).tilt(0.0).build()),
                                400,
                            )
                        }
                    },
                )
                MapButton(onClick = { zoomBy(+1.0) }, description = "Приблизить") {
                    Text("+", style = Pst.sans.copy(fontSize = 22.sp), color = Pst.text)
                }
                MapButton(onClick = { zoomBy(-1.0) }, description = "Отдалить") {
                    Text("−", style = Pst.sans.copy(fontSize = 22.sp), color = Pst.text)
                }
                if (!viewOnly) {
                    // «Моё местоположение» = слежение и «еду по карте» (карта по курсу): синяя иконка-стрелка - карта ведётся за положением; серая - пользователь
                    // сдвинул карту, через FollowReturn.RETURN_DELAY_MS без касаний слежение включится само. Нажатие включает сразу.
                    Box(Modifier.coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.LOCATION))) {
                    MapButton(
                        onClick = {
                            follow = true
                            ride = true
                            requestOrShowLocation(center = true)
                            val m = map
                            val h = headingDeg
                            if (m != null && h != null) {
                                m.easeCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).bearing(h).build()), 400)
                            }
                        },
                        description = "Моё местоположение",
                    ) {
                        PstIcon(PstIcons.Navigate, 24.dp, if (follow) Pst.accent else Pst.textFaint)
                    }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, top = if (chipsShown) 64.dp + MapTrainChipsHeight else 64.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Селектор того, что показывает карта (15.12.2026): полноширинная строка под шапкой с «Сменить»,
                // как заголовок участка в профиле пути. Своё плечо или участок справочника; нажатие — та же шторка выбора.
                if (!viewOnly) {
                    MapSectionHeaderRow(
                        title = shownRouteTitle ?: "Выбрать участок",
                        onChange = { legCtx?.onSelect() },
                    )
                }
                // Выбранный участок подгружается (дальний из справочника): определение с меняющимися подписями —
                // маршрут, станции и расстояния появятся сразу после загрузки (15.12.2026).
                if (sectionLoading) {
                    MapDeterminationLoading(
                        title = "Собираем участок",
                        captions = SectionLoadingCaptions,
                        step = sectionLoadStep,
                    )
                }
                // Блок плеча — на месте блока станций, когда плечо не выбрано, определяется или не определилось
                // (§6.9, «Выбор плеча на карте»), а также когда на перегоне несколько участков, а плеча нет — «Выберите участок»
                // (§6.9, «Выбор участка на карте»). Иначе — ряд: блок «Следующая / Конечная» (только когда позиция на пути
                // следования, не дальше 50 м от линии) и кнопка «Цель».
                val legBlock = if (sectionLoading) null else mapLeg?.block(covered = geoPanelOwns, sectionMissing = profileModel.noSectionShown && !locating)
                if (legBlock != null) {
                    MapLegBlockView(
                        block = legBlock,
                        onPick = { legCtx?.onSelect() },
                        onCancel = { mapLeg?.cancel() },
                        onDismiss = { mapLeg?.dismiss() },
                    )
                } else if ((progress != null && !offNow) || (!viewOnly && hasRoute)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                        // Блок станций виден при любом маршруте, даже когда положение ещё не определилось (15.12.2026,
                        // по слову владельца): нажатие — список станций со временем прибытия на каждую; без позиции
                        // лента показывает маршрут (крайние станции), времена появятся с положением.
                        if (hasRoute && stops.size >= 2 && !viewOnly) {
                            val nowEta = System.currentTimeMillis()
                            val next = progress?.takeIf { !offNow }
                            Box(Modifier.weight(1f).coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.NEXT_STATION))) {
                                if (next != null) {
                                    EtaRibbon(
                                        nextName = stops[next.nextIndex].name,
                                        nextDistanceM = next.nextDistanceM,
                                        nextEtaMs = TrainMapRoute.Eta.arrivalMs(nowEta, next.nextDistanceM, etaSpeed),
                                        terminalName = stops.last().name.takeIf { next.nextIndex != stops.lastIndex },
                                        terminalDistanceM = next.terminalDistanceM,
                                        terminalEtaMs = TrainMapRoute.Eta.arrivalMs(nowEta, next.terminalDistanceM, etaSpeed),
                                        zone = zone,
                                        onClick = { showSpeedEta = true },
                                    )
                                } else {
                                    // Положение не определено: блок станций всё равно виден — нажатие открывает список
                                    // со временем прибытия на каждую (времена появятся, когда положение определится).
                                    StationsRibbon(count = stops.size, fromName = stops.first().name, toName = stops.last().name) { showSpeedEta = true }
                                }
                            }
                        }
                        if (!viewOnly && hasRoute) {
                            TargetButton(
                                active = plan != null,
                                onClick = { targetPreselect = null; showTarget = true },
                                modifier = Modifier.coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.TARGET)),
                            )
                        }
                    }
                }
                // Индикатор GPS и остальное — во всю ширину (раньше справа резервировалось место под чип участка).
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (offNow) {
                    Text(
                        text = "Вне путей",
                        style = Pst.sans.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = Pst.text,
                        maxLines = 1,
                        modifier = Modifier
                            .shadow(4.dp, RoundedCornerShape(12.dp))
                            .background(Pst.warning, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                if (!viewOnly) {
                    // Связь со спутниками (§6.9): единственное место индикатора; считается по живым обновлениям карты.
                    val gnss by gnssMonitor.quality.collectAsState()
                    Box(
                        modifier = Modifier
                            .coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.GPS))
                            .shadow(4.dp, RoundedCornerShape(16.dp))
                            .background(Pst.surface, RoundedCornerShape(16.dp)),
                    ) { com.z_company.route.autorecord.GnssSignalIndicator(quality = gnss, labelColor = Pst.textMuted) }
                }
                selection?.let { sel ->
                    Column(
                        modifier = Modifier
                            .widthIn(max = 320.dp)
                            .shadow(6.dp, RoundedCornerShape(16.dp))
                            .background(Pst.surface, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        when (sel) {
                            is TrainMapSelection.PathPoint -> {
                                Text(
                                    text = TrackAnalysis.clock(sel.point.timeMs, zone, seconds = true),
                                    style = Pst.mono.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                                    color = Pst.text,
                                )
                                Text(
                                    text = (sel.point.speedKmh?.let { "${it.toInt()} км/ч" } ?: "скорость неизвестна"),
                                    style = Pst.mono.copy(fontSize = 14.sp),
                                    color = Pst.textMuted,
                                )
                            }
                            is TrainMapSelection.Endpoint -> {
                                Text(
                                    text = (if (sel.isStart) "Старт " else "Финиш ") + TrackAnalysis.clock(sel.point.timeMs, zone, seconds = true),
                                    style = Pst.mono.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                                    color = Pst.text,
                                )
                                Text(
                                    text = (sel.point.speedKmh?.let { "${it.toInt()} км/ч" } ?: "скорость неизвестна"),
                                    style = Pst.mono.copy(fontSize = 14.sp),
                                    color = Pst.textMuted,
                                )
                            }
                            is TrainMapSelection.GnssZoneSel -> {
                                val mz = sel.zone
                                val z = mz.local
                                val t = com.z_company.domain.gnss.GnssDeadZoneText
                                val shared = com.z_company.domain.gnss.GnssSharedZoneText
                                Text(
                                    text = if (mz.isShared) shared.TITLE else t.TITLE,
                                    style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                    color = Pst.text,
                                    maxLines = 2,
                                )
                                Text(
                                    text = buildList {
                                        // Общая зона: уровень словами и виды сбоев (без точного числа машинистов).
                                        if (mz.isShared) {
                                            add(shared.levelLine(mz.serverLevel))
                                            if (mz.serverKinds.isNotEmpty()) add(t.kinds(mz.serverKinds))
                                        }
                                        // Свои поездки (локальные данные) - по-прежнему со сроком и датой.
                                        if (z != null) {
                                            add((if (mz.isShared) "Ваши поездки: ${z.tracks}" else t.trips(z.tracks)))
                                            add(t.kinds(z.kinds) + " (" + t.duration(z.maxDurationMs) + ")")
                                            add("Последний раз " + t.date(z.lastMs, zone))
                                        }
                                    }.joinToString("\n"),
                                    style = Pst.mono.copy(fontSize = 13.sp, lineHeight = 18.sp),
                                    color = Pst.textMuted,
                                )
                                Text(
                                    text = if (mz.isShared) shared.NOTE else t.NOTE,
                                    style = Pst.sans.copy(fontSize = 11.sp, lineHeight = 14.sp),
                                    color = Pst.textMuted,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            is TrainMapSelection.Stop -> {
                                val mk = sel.mark
                                Text(
                                    text = stopTitle(mk, stops),
                                    style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                    color = Pst.text,
                                    maxLines = 2,
                                )
                                val parts = buildList {
                                    mk.arrivalMs?.let { add("Прибытие " + TrackAnalysis.clock(it, zone)) }
                                    mk.departureMs?.let { add("Отправление " + TrackAnalysis.clock(it, zone)) }
                                    val a = mk.arrivalMs
                                    val d = mk.departureMs
                                    if (a != null && d != null && d > a) add("стоянка ${TrackAnalysis.dwellMinutes(a, d)} мин")
                                }
                                Text(
                                    text = parts.joinToString(" · "),
                                    style = Pst.mono.copy(fontSize = 13.sp, lineHeight = 18.sp),
                                    color = Pst.textMuted,
                                )
                            }
                        }
                    }
                }
                }
            }

            }
            // Нижняя область: блок «История поездки» и полоса профиля пути (полоса скорости убрана 16.12.2026:
            // текущая и допустимая скорость - компактный блок в правом верхнем углу, график - кнопкой «Просмотр»).
            val stripH = mapStripHeight(maxHeight)
            val trackHasPoints = track?.points.orEmpty().isNotEmpty()
            var historyPasses by remember(historyTrainId) { mutableStateOf(emptyList<RestrictionPass>()) }
            var historySections by remember { mutableStateOf(emptyList<SectionProfile>()) }
            if (viewOnly) {
                val journal: RestrictionJournalStore = org.koin.compose.koinInject()
                val profileRepository: SectionProfileRepository = org.koin.compose.koinInject()
                LaunchedEffect(historyTrainId) {
                    val id = historyTrainId ?: return@LaunchedEffect
                    historyPasses = withContext(Dispatchers.Default) { runCatching { journal.forTrain(id) }.getOrDefault(emptyList()) }
                }
                val canReadProfiles = profileModel.loaded && !profileModel.needLogin
                LaunchedEffect(canReadProfiles, showChart || historyPasses.isNotEmpty()) {
                    if (!canReadProfiles) historySections = emptyList()
                    else if (showChart || historyPasses.isNotEmpty()) {
                        historySections = withContext(Dispatchers.Default) { profileRepository.cachedSections() }
                    }
                }
            }
            val chartPasses = if (viewOnly) historyPasses else profileModel.trainRestrictions
            val chartSections = if (viewOnly) historySections else profileModel.sections
            val sectionsById = remember(chartSections) { chartSections.associateBy { it.id } }
            // Согласие на запись трека нужно полноэкранному графику (кнопка «Настройки согласия» в пустом состоянии).
            val consentStore: com.z_company.route.autorecord.TrackConsentStore = org.koin.compose.koinInject()
            val saveTracks by consentStore.saveTracks.collectAsState()
            val showRecordRow = !viewOnly && onToggleRecording != null
            // Блок «История поездки»: запись доступна или график можно открыть (карта или записанный трек).
            val showHistoryBlock = showRecordRow || !viewOnly || trackHasPoints
            val chipSlotH = 48.dp + 16.dp
            // Полоса профиля пути - самый нижний блок карты; над ней «История поездки» (высоты считает чип «План прибытия»).
            val bottomStackH = (if (profileVisible) stripH else chipSlotH) +
                (if (showHistoryBlock) 48.dp + 8.dp else 0.dp)
            MapHudTypography {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                if (showHistoryBlock) {
                    TripHistoryBlock(
                        recording = autoRecording,
                        onToggleRecord = { onToggleRecording?.invoke() },
                        onView = { showChart = true },
                        showRecord = showRecordRow,
                        showView = !viewOnly || trackHasPoints,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        modifierRecord = Modifier.coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.RECORD)),
                        modifierView = Modifier.coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.SPEED)),
                    )
                }
                if (profileVisible) {
                    RecordFeatureUsage(com.z_company.work_manager.FeatureUsage.Kind.PROFILE, !showProfileFull && profileModel.section != null)
                    ProfileStrip(
                        model = profileModel,
                        height = stripH,
                        onHide = { TrainMapPrefs.setProfileVisible(context, false) },
                        onExpand = { showProfileFull = true },
                        speedReady = profileSpeedReady,
                        // «Выберите участок» на полосе - то же окно выбора, что блок и чип наверху (кроме просмотра трека).
                        onChooseSection = mapLeg?.let { m -> { m.context.onSelect() } },
                        modifier = Modifier.coachAnchor(tourAnchors.getValue(com.z_company.domain.onboarding.MapTourStep.PROFILE)),
                    )
                    Box(Modifier.fillMaxWidth().background(Pst.surface).navigationBarsPadding())
                } else {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) {
                        StripShowChip("Профиль", "Показать профиль пути", { TrainMapPrefs.setProfileVisible(context, true) }, Modifier.weight(1f))
                    }
                }
            }

            }
            if (mapHintsOpen && !viewOnly) {
                BackHandler { mapHintsOpen = false; onboardingHints.markShown(com.z_company.domain.onboarding.HintId.MAP_FIRST_OPEN) }
                MapHintsOverlay(
                    anchors = tourAnchors,
                    onDismiss = {
                        mapHintsOpen = false
                        onboardingHints.markShown(com.z_company.domain.onboarding.HintId.MAP_FIRST_OPEN)
                    },
                )
            }

            if (showSettings) {
                MapSettingsScreen(
                    viewOnly = viewOnly,
                    gnssOn = gnssOn,
                    onGnssChange = { gnssJustEnabled = it; gnssOn = it; GnssDeadZonePrefs.set(context, it) },
                    trainAsLine = trainAsLine,
                    onTrainAsLine = { TrainMapPrefs.setTrainAsLine(context, it) },
                    positionIcon = positionIcon,
                    onPositionIcon = { PositionIconStore.set(context, it) },
                    sensitivity = sensitivity,
                    onSensitivity = { TrainMapPrefs.setSensitivity(context, it) },
                    keepScreenOn = keepScreenOn,
                    onKeepScreenOn = { TrainMapPrefs.setKeepScreenOn(context, it) },
                    mapTheme = mapTheme,
                    onMapTheme = { TrainMapPrefs.setMapTheme(context, it) },
                    morePathsAtLowZoom = morePathsAtLowZoom,
                    onMorePathsAtLowZoomChange = { TrainMapPrefs.setMorePaths(context, it) },
                    legFillShowHalts = legFillShowHalts,
                    onLegFillShowHaltsChange = { TrainMapPrefs.setLegFillShowHalts(context, it) },
                    onOpenVoice = { showSettings = false; showVoiceSettings = true },
                    onDismiss = { showSettings = false },
                )
            }
            if (showVoiceSettings) VoiceAlertsScreen(onDismiss = { showVoiceSettings = false })
            if (showProfileFull) ProfileFullScreen(
                profileModel, onDismiss = { showProfileFull = false }, leg = legCtx, gnss = gnssNow,
                mapRouteStops = stops,
                onPickShoulder = mapLeg?.let { picker -> { phase ->
                    if (phase.id == legCtx?.phase?.id && profileModel.manualView) profileModel.useAuto()
                    picker.pickPhase(phase)
                } },
                speedKmh = if (!viewOnly && liveFreshTop) liveSpeed else null,
                speedReady = profileSpeedReady,
                // Цель в профиле пути (15.12.2026): те же данные, что на карте, — просмотр и правка в двух местах.
                plan = plan,
                planDistanceM = (planDistance as? ArrivalPlan.PlanDistance.Ahead)?.meters,
                planNote = when (planDistance) {
                    ArrivalPlan.PlanDistance.OffRail -> TrainMapPlanTexts.OFF_RAIL
                    ArrivalPlan.PlanDistance.NoFix -> TrainMapPlanTexts.NO_FIX
                    ArrivalPlan.PlanDistance.NoLine -> TrainMapPlanTexts.NO_LINE
                    else -> null
                },
                planAhead = {
                    val byLine = ArrivalPlan.targetStops(stops, railLineNow, alongFix)
                    if (byLine.any { it.distanceM != null }) byLine
                    else profileModel.axisStopsAhead(stops).map { ArrivalPlan.TargetStop(it.target, it.distanceM) }.ifEmpty { byLine }
                },
                planEtaSpeedKmh = etaSpeed,
                planShownSpeedKmh = speedNow,
                planZones = speedZones,
                planZonesNote = speedZonesRes.note,
                planZone = zone,
                onSavePlan = { np ->
                    plan = np
                    TrainMapPlanStore.save(context, arrivalKey, np)
                    planOpen = np.showOnMap
                },
                onCancelPlan = {
                    plan = null
                    TrainMapPlanStore.clear(context, arrivalKey)
                },
            )
            WarningOfferSheet(profileModel, shownRouteTitle)
            if (!showProfileFull) WarningEditDialog(profileModel)

            if (showChart) {
                val liveProfile = profileModel.live
                val railKmAt = remember(liveProfile, calibrationNow, chartSections, calibrationStore) {
                    val sections = chartSections.filter { it.kmMarks.isNotEmpty() }.map { section ->
                        val axis = section.axis
                        Triple(section, SectionBox(axis.minLat, axis.minLon, axis.maxLat, axis.maxLon), calibrationStore.get(section.id, section.axisHash))
                    }
                    val lookup: (Double, Double) -> Double? = { lat, lon ->
                        liveProfile?.absKmAt(lat, lon) ?: sections.mapNotNull { (section, box, shiftKm) ->
                            if (box.distanceM(lat, lon) > 300.0) return@mapNotNull null
                            val locator = section.axis.locator
                            val hit = locator.project(lat, lon)?.takeIf { it.offsetM <= 300.0 } ?: return@mapNotNull null
                            val km = (hit.kmM / 1000.0 + shiftKm).coerceIn(0.0, locator.lengthKm)
                            KmMarks.toAbs(section.kmMarks, km)?.let { it to hit.offsetM }
                        }.minByOrNull { it.second }?.first
                    }
                    lookup
                }
                SpeedChartScreen(
                    track = track,
                    passes = chartPasses,
                    sections = sectionsById,
                    railKmAt = railKmAt,
                    profile = speedProfile,
                    loadRecordingState = loadRecordingState,
                    makeTarget = makeTarget,
                    loadConflictText = loadConflictText,
                    onEnableAuto = onEnableAuto,
                    selectedTimeMs = (selection as? TrainMapSelection.PathPoint)?.point?.timeMs,
                    onSelect = { p ->
                        selection = p?.let { TrainMapSelection.PathPoint(it) }
                        chartPick = p?.let { (chartPick?.first ?: 0) + 1 to it }
                    },
                    onOpenConsent = { showChart = false; onOpenConsentSettings() },
                    consentGranted = if (viewOnly) null else saveTracks,
                    recordingOn = autoRecording,
                    onStartRecording = if (!viewOnly && onToggleRecording != null) ({ showChart = false; onToggleRecording() }) else null,
                    onDismiss = {
                        showChart = false
                        // Точка, выбранная на графике, подсвечивается на карте — камера переходит к ней (зум сохраняется).
                        (selection as? TrainMapSelection.PathPoint)?.point?.let { pt ->
                            follow = false
                            map?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(pt.latitude, pt.longitude)))
                        }
                    },
                )
            }

            // Карточка планирования прибытия (этап 5): ввод времени / результат расчёта / «недоступно» с пояснением.
            val planShown = plan?.takeIf { it.showOnMap }
            val planCardVisible = !viewOnly && ((planShown != null && planOpen) || planNote != null)
            val planChipVisible = !viewOnly && planShown != null && !planOpen && planNote == null
            if (planCardVisible) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = bottomStackH)
                        .imePadding()
                        .navigationBarsPadding()
                        .padding(16.dp)
                        .shadow(8.dp, RoundedCornerShape(20.dp))
                        .background(Pst.surface, RoundedCornerShape(20.dp))
                        .heightIn(max = maxHeight * 0.7f)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    val d = planDistance
                    if (planShown != null && planNote == null) {
                        ArrivalPlanCard(
                            plan = planShown,
                            distanceM = (d as? ArrivalPlan.PlanDistance.Ahead)?.meters,
                            note = when (d) {
                                ArrivalPlan.PlanDistance.OffRail -> TrainMapPlanTexts.OFF_RAIL
                                ArrivalPlan.PlanDistance.NoFix -> TrainMapPlanTexts.NO_FIX
                                ArrivalPlan.PlanDistance.NoLine -> TrainMapPlanTexts.NO_LINE
                                else -> null
                            },
                            nowMs = nowMs,
                            zone = zone,
                            speedKmh = etaSpeed,
                            shownSpeedKmh = speedNow,
                    zones = speedZones,
                    zonesNote = speedZonesRes.note,
                            onHide = { planOpen = false },
                        )
                    } else {
                        Text(planNote.orEmpty(), style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Pst.text)
                        PstButton(
                            TrainMapPlanTexts.CLOSE, onClick = { planNote = null },
                            kind = PstButtonKind.TEXT, height = 40.dp, fontSize = 14,
                        )
                    }
                }
            } else if (planChipVisible) {
                val pl = plan
                if (pl != null) {
                    // Чип той же высоты, что строка выбора участка наверху (40 dp, 16.12.2026, по слову владельца).
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(bottom = bottomStackH)
                            .navigationBarsPadding()
                            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                            .fillMaxWidth(0.86f)
                            .shadow(4.dp, RoundedCornerShape(16.dp))
                            .background(Pst.surface, RoundedCornerShape(16.dp))
                            .clickable { planOpen = true }
                            .height(40.dp)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = "План прибытия: " + (pl.target.name?.let { "$it · " } ?: "") + TrackAnalysis.clock(pl.plannedMs, zone),
                            style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                            color = Pst.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (showSpeedEta && !viewOnly) {
                val etaAhead = remember(stops, railLineNow, nowMs, alongFix) {
                    // Линия плеча не дала расстояний (положение дальше 50 м от неё, линии нет) - считаем по режимной карте;
                    // без положения вовсе (просмотр участка) - от начала маршрута: список со временем прибытия доступен всегда.
                    ArrivalPlan.stopsAhead(stops, railLineNow, alongFix)
                        .ifEmpty { profileModel.axisStopsAhead(stops) }
                        .ifEmpty { ArrivalPlan.stopsFromRouteStart(stops, railLineNow) }
                }
                val openSpeed = remember { if (liveFresh) liveSpeed else null }
                TrainMapSpeedEtaScreen(
                    ahead = etaAhead,
                    initialSpeedKmh = openSpeed,
                    nowMs = nowMs,
                    zone = zone,
                    onDismiss = { showSpeedEta = false },
                )
            }
            if (showTarget && !viewOnly) {
                val targetAhead = remember(stops, railLineNow, nowMs, alongFix) {
                    val byLine = ArrivalPlan.targetStops(stops, railLineNow, alongFix)
                    if (byLine.any { it.distanceM != null }) byLine
                    else profileModel.axisStopsAhead(stops).map { ArrivalPlan.TargetStop(it.target, it.distanceM) }.ifEmpty { byLine }
                }
                TrainMapTargetScreen(
                    ahead = targetAhead,
                    plan = plan,
                    preselect = targetPreselect,
                    distanceM = (planDistance as? ArrivalPlan.PlanDistance.Ahead)?.meters,
                    note = when (planDistance) {
                        ArrivalPlan.PlanDistance.OffRail -> TrainMapPlanTexts.OFF_RAIL
                        ArrivalPlan.PlanDistance.NoFix -> TrainMapPlanTexts.NO_FIX
                        ArrivalPlan.PlanDistance.NoLine -> TrainMapPlanTexts.NO_LINE
                        else -> null
                    },
                    nowMs = nowMs,
                    zone = zone,
                    speedKmh = etaSpeed,
                    shownSpeedKmh = speedNow,
                    zones = speedZones,
                    zonesNote = speedZonesRes.note,
                    onSave = { np ->
                        plan = np
                        TrainMapPlanStore.save(context, arrivalKey, np)
                        planOpen = np.showOnMap
                    },
                    leg = legCtx,
                    onCancelTarget = {
                        plan = null
                        TrainMapPlanStore.clear(context, arrivalKey)
                    },
                    onDismiss = { showTarget = false; targetPreselect = null },
                )
            }

            // Лоадинг открытия и смены участка: сфера на весь экран, фон НЕПРОЗРАЧНЫЙ (17.12.2026, по слову владельца);
            // нажатия под ней не проходят. Подпись под сферой ротируется по таймеру и при открытии, и при смене
            // участка (17.12.2026); оверлей держится, пока показ не собран (участок, станции, камера) — когда
            // скроется, всё готово.
            if ((locating || sectionLoading) && !mapHintsOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Pst.bg)
                        .pointerInput(Unit) { detectTapGestures { } },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        LoadingSphere(diameter = 96.dp)
                        Crossfade(
                            targetState = SectionLoadingCaptions[sectionLoadStep.coerceIn(0, SectionLoadingCaptions.lastIndex)],
                            label = "map-section-loading-caption",
                        ) { c ->
                            Text(c, style = Pst.sans.copy(fontSize = 15.sp), color = Pst.textMuted)
                        }
                    }
                }
            }

            // (Шторка «нет координат» и плечо без геоданных — geoPhase и name — объявлены наверху, у блока плеча.)
            val rail = railState
            val railFailed = rail is ServicePhaseAutoFillViewModel.RailLineResult.NoPath ||
                rail is ServicePhaseAutoFillViewModel.RailLineResult.Failed
            // Поверх полноэкранного лоадинга (сфера открытия/смены участка) плашек нет (16.12.2026):
            // «Строим путь по рельсам…» — информация прошлого состояния, экран в это время закрывает сфера.
            if (hasRoute && !sectionAsRoute && !(planCardVisible || planChipVisible) && !(legCardShown && railFailed) &&
                !locating && !sectionLoading &&
                (rail !is ServicePhaseAutoFillViewModel.RailLineResult.Ok || (rail.fromCache && name == null && savedName == null))
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = bottomStackH)
                        .navigationBarsPadding()
                        .padding(16.dp)
                        .shadow(4.dp, RoundedCornerShape(16.dp))
                        .background(
                            if (rail is ServicePhaseAutoFillViewModel.RailLineResult.Ok) Pst.warning else Pst.surface,
                            RoundedCornerShape(16.dp),
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (rail) {
                        null -> {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Pst.accent,
                            )
                            Text(text = "Строим путь по рельсам…", style = Pst.sans.copy(fontSize = 14.sp), color = Pst.text)
                        }
                        is ServicePhaseAutoFillViewModel.RailLineResult.Ok ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Маршрут показан из сохранённых данных",
                                    style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                                    color = Pst.text,
                                )
                                if (RailRefetch.showOfflineCaption(online)) {
                                    Text(
                                        text = NetworkRequired.TITLE,
                                        style = Pst.sans.copy(fontSize = 12.sp),
                                        color = Pst.textMuted,
                                    )
                                }
                            }
                        else -> {
                            Text(
                                text = when (rail) {
                                    ServicePhaseAutoFillViewModel.RailLineResult.NoPath ->
                                        "Не удалось проложить путь по рельсам между станциями плеча. Проверьте координаты станций — " +
                                            "точка могла оказаться в стороне от железной дороги."
                                    is ServicePhaseAutoFillViewModel.RailLineResult.Failed ->
                                        "Путь по рельсам не построен. " + rail.failure.message() + "."
                                    else -> ""
                                }.replace("..", "."),
                                style = Pst.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
                                color = Pst.text,
                                modifier = Modifier.weight(1f),
                            )
                            if (rail is ServicePhaseAutoFillViewModel.RailLineResult.Failed) {
                                PstButton(
                                    text = "Повторить",
                                    onClick = { networkGate.run { loadAttempt++ } },
                                    kind = PstButtonKind.TEXT,
                                    height = 36.dp,
                                    fontSize = 14,
                                )
                            }
                            // Путь не найден: поправить плечо - сразу в редактор этого плеча (карта закрывается).
                            val editLeg = legCtx?.takeIf { it.editorAvailable }?.onEditLeg
                            if (rail == ServicePhaseAutoFillViewModel.RailLineResult.NoPath && editLeg != null) {
                                PstButton(
                                    text = "Уточнить",
                                    onClick = { if (legCtx?.editOverMap != true) onDismiss(); editLeg() },
                                    kind = PstButtonKind.TEXT,
                                    height = 36.dp,
                                    fontSize = 14,
                                )
                            }
                        }
                    }
                }
            }
            if (pickingStation && proposal == null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp)
                        .shadow(4.dp, RoundedCornerShape(16.dp))
                        .background(Pst.surface, RoundedCornerShape(16.dp))
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Нажмите на карте место станции «${missing.orEmpty()}»",
                        style = Pst.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
                        color = Pst.text,
                        modifier = Modifier.weight(1f),
                    )
                    PstButton(text = "Отмена", onClick = { pickingStation = false }, kind = PstButtonKind.TEXT, height = 36.dp, fontSize = 14)
                }
            }
            // Подтверждение места: точка видна на карте; «Сохранить» пишет в справочник, иначе ничего не меняется.
            proposal?.let { pr ->
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .shadow(12.dp, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .background(Pst.bg, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(36.dp).background(Pst.accentSoft, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center,
                        ) { PstIcon(PstIcons.MapPin, 18.dp, Pst.accent) }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pr.title, style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                            Text(pr.subtitle, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted)
                        }
                    }
                    PstButton(
                        text = if (determining) "Сохраняем…" else "Сохранить координаты",
                        kind = PstButtonKind.CTA,
                        enabled = !determining && onSetCoordinates != null,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val save = onSetCoordinates ?: return@PstButton
                            determining = true
                            scope.launch {
                                val ok = save(pr.name, pr.latitude, pr.longitude)
                                determining = false
                                if (ok) {
                                    savedName = pr.name
                                    missing = missingStation()
                                    missingDismissed = false
                                    proposal = null
                                    pickingStation = false
                                } else {
                                    determineMessage = "Не удалось сохранить координаты."
                                }
                            }
                        },
                    )
                    PstButton(
                        text = if (pr.manual) "Выбрать другое место" else "Не та станция",
                        kind = PstButtonKind.OUTLINED,
                        enabled = !determining,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            proposal = null
                            if (!pr.manual) pickingStation = false
                        },
                    )
                }
            }
            if (!pickingStation && proposal == null && !mapHintsOpen && (name != null || savedName != null)) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .shadow(12.dp, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .background(Pst.bg, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    savedName?.let {
                        Text(
                            text = "Координаты станции «$it» сохранены",
                            style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = Pst.textMuted,
                        )
                    }
                    if (name != null && !determining) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            PstButton(
                                text = "Закрыть",
                                // Закрытая панель не возвращается на место блока станций: блок плеча наверху закрывается тоже.
                                onClick = { missingDismissed = true; determineMessage = null; savedName = null; mapLeg?.dismiss() },
                                kind = PstButtonKind.TEXT, height = 32.dp, fontSize = 13,
                            )
                        }
                    }
                    if (name != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(36.dp).background(Pst.accentSoft, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) { PstIcon(PstIcons.MapPin, 18.dp, Pst.accent) }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (geoPhase != null) "У плеча нет геоданных" else "У станции «$name» нет координат",
                                    style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                    color = Pst.text,
                                )
                                Text(
                                    text = determineMessage ?: if (geoPhase != null) {
                                        "Определите плечо ${geoPhase.departureStation} — ${geoPhase.arrivalStation}: координаты станций, расстояние и промежуточные станции — тогда на карте появится маршрут."
                                    } else {
                                        "Найдём станцию на карте по названию — вы подтвердите место перед сохранением в справочник."
                                    },
                                    style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp),
                                    color = if (determineMessage != null) Pst.danger else Pst.textMuted,
                                )
                            }
                        }
                        if (geoPhase != null && legCtx != null) {
                            val flow = mapLeg
                            if (flow != null) {
                                // Тот же автоподбор, что «Определить» в блоке плеча: пока идёт — сфера в блоке плеча наверху
                                // и этой шторки нет; не получилось — причина под кнопкой. Станциями надо заняться в редакторе —
                                // кнопка ведёт туда.
                                val toEditor = flow.openEditor
                                if (toEditor != null) {
                                    PstButton("Уточнить в редакторе", toEditor, kind = PstButtonKind.FILLED, height = 48.dp, fontSize = 15, modifier = Modifier.fillMaxWidth())
                                } else {
                                    PstButton("Найти автоматически", flow.start, kind = PstButtonKind.FILLED, height = 48.dp, fontSize = 15, modifier = Modifier.fillMaxWidth())
                                }
                                flow.failure?.let { Text(it, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.danger) }
                            } else {
                                LegDetermineRow(legCtx, geoPhase, wideButtonText = "Найти автоматически")
                            }
                            val editLeg = legCtx.takeIf { it.editorAvailable }?.onEditLeg
                            if (editLeg != null) {
                                PstButton(
                                    text = "Открыть редактор плеча",
                                    kind = PstButtonKind.OUTLINED,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { if (legCtx?.editOverMap != true) onDismiss(); editLeg() },
                                )
                            }
                        }
                        if (findStation != null && geoPhase == null) {
                            PstButton(
                                text = if (determining) "Ищем…" else "Найти станцию на карте",
                                kind = PstButtonKind.CTA,
                                enabled = !determining,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    determineMessage = null
                                    networkGate.run {
                                        determining = true
                                        scope.launch {
                                            val found = findStation(name, stops.map { it.latitude to it.longitude })
                                            determining = false
                                            when {
                                                found == null -> determineMessage = "Не удалось выполнить поиск. Проверьте интернет и повторите."
                                                found.isEmpty() -> determineMessage = "Станция не найдена на карте. Укажите место вручную."
                                                found.any { it.approximate } || found.size > 1 -> choosing = found
                                                else -> proposal = proposalOf(name, found.first(), map)
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        if (onSetCoordinates != null) {
                            PstButton(
                                text = "Указать на карте",
                                kind = PstButtonKind.OUTLINED,
                                enabled = !determining,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { determineMessage = null; pickingStation = true },
                            )
                        }
                    }
                }
            }
            choosing?.let { list ->
                val stationName = missing.orEmpty()
                StationChoiceSheet(
                    query = stationName,
                    candidates = list,
                    current = null,
                    onChoose = { proposal = proposalOf(stationName, it, map); choosing = null },
                    onDismiss = { choosing = null },
                    onPickOnMap = { choosing = null; pickingStation = true },
                )
            }
        }
        }
    }
    }
}

/** Кнопка «Цель» в верхнем ряду карты; [active] - цель задана (акцентный фон). */
/**
 * Строка селектора участка/плеча под шапкой карты (15.12.2026): во всю ширину, с «Сменить» — как заголовок участка
 * в профиле пути. Показывает своё плечо или участок справочника; нажатие — шторка выбора.
 */
@Composable
private fun MapSectionHeaderRow(title: String, onChange: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Сменить участок", onClick = onChange)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PstIcon(PstIcons.Shoulder, 16.dp, Pst.accent)
        Text(
            text = title,
            style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            color = Pst.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "Сменить",
            style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = Pst.accent,
            maxLines = 1,
        )
    }
}

@Composable
private fun TargetButton(active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxHeight()
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(if (active) Pst.accent else Pst.surface, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Мишень - та же иконка цели, что в нижнем ряду профиля пути (16.12.2026, по слову владельца).
        PstIcon(PstIcons.Target, 16.dp, if (active) Pst.onAccent else Pst.accent)
        Text(
            text = TrainMapPlanTexts.TARGET_TITLE,
            style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = if (active) Pst.onAccent else Pst.text,
            maxLines = 1,
        )
    }
}

/**
 * Блок станций маршрута без определённого положения (15.12.2026): «От — До · N станций», нажатие — список станций
 * со временем прибытия на каждую. Стиль — как лента ETA, место в ряду — то же.
 */
@Composable
private fun StationsRibbon(count: Int, fromName: String, toName: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "$fromName — $toName",
                style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = Pst.text,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                "$count станций · время прибытия",
                style = Pst.sans.copy(fontSize = 12.sp),
                color = Pst.textMuted,
                maxLines = 1,
            )
        }
        PstIcon(PstIcons.ChevronRight, 18.dp, Pst.textFaint)
    }
}

/** Лента «до ближайшей станции / до конечной»: расстояние по рельсовой линии и ожидаемое время прибытия (SCREEN_SPECS §6.9). */
@Composable
private fun EtaRibbon(
    nextName: String,
    nextDistanceM: Double,
    nextEtaMs: Long?,
    terminalName: String?,
    terminalDistanceM: Double,
    terminalEtaMs: Long?,
    zone: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        EtaLine(nextName, nextDistanceM, nextEtaMs, zone, strong = true)
        if (terminalName != null) EtaLine(terminalName, terminalDistanceM, terminalEtaMs, zone, strong = false)
    }
}

@Composable
private fun EtaLine(name: String, distanceM: Double, etaMs: Long?, zone: String, strong: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = name,
            style = Pst.sans.copy(fontSize = if (strong) 13.sp else 12.sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal),
            color = if (strong) Pst.text else Pst.textMuted,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = TrainMapEta.distance(distanceM) + " · " + (etaMs?.let { TrackAnalysis.clock(it, zone) } ?: "-"),
            style = Pst.mono.copy(fontSize = if (strong) 13.sp else 12.sp),
            color = if (strong) Pst.text else Pst.textMuted,
            maxLines = 1,
        )
    }
}

/** Форматирование расстояния ленты: метры до километра, далее километры с запятой. */
internal object TrainMapEta {
    fun distance(m: Double): String =
        if (m < 1000.0) "${(Math.round(m / 10.0) * 10)} м" else String.format(java.util.Locale.US, "%.1f", m / 1000.0).replace('.', ',') + " км"
}

/** Кнопка-компас: появляется при повороте карты; значение поворота читается здесь, а не в теле экрана. */
@Composable
private fun CompassSlot(bearing: androidx.compose.runtime.State<Double>, onClick: () -> Unit) {
    val bearingNorm = ((bearing.value % 360.0) + 540.0) % 360.0 - 180.0
    if (abs(bearingNorm) > 0.5) {
        MapButton(onClick = onClick, description = "Север сверху") { CompassNeedle(bearingNorm.toFloat()) }
    }
}

/** Иконка компаса: красная стрелка указывает на север карты (поворачивается против поворота карты). */
@Composable
private fun CompassNeedle(bearingDeg: Float) {
    val north = androidx.compose.ui.graphics.Color(0xFFE53935)
    val south = Pst.textMuted
    androidx.compose.foundation.Canvas(Modifier.size(26.dp).rotate(-bearingDeg)) {
        val c = center
        val h = size.height / 2f
        val w = size.width * 0.2f
        val up = androidx.compose.ui.graphics.Path().apply {
            moveTo(c.x, c.y - h); lineTo(c.x + w, c.y); lineTo(c.x - w, c.y); close()
        }
        val down = androidx.compose.ui.graphics.Path().apply {
            moveTo(c.x, c.y + h); lineTo(c.x + w, c.y); lineTo(c.x - w, c.y); close()
        }
        drawPath(down, south)
        drawPath(up, north)
    }
}

/**
 * Подпись остановки: название станции поезда; иначе станция плеча в пределах 1 км (если плечо есть);
 * иначе «Стоянка N мин» (по времени прибытия/отправления из трека), иначе «Остановка».
 */
private fun stopTitle(mk: com.z_company.domain.track.TrainStopMark, routeStops: List<com.z_company.domain.util.TrainMapStop>): String {
    mk.name?.takeIf { it.isNotBlank() }?.let { return it }
    routeStops
        .minByOrNull { TrackAnalysis.distanceM(mk.latitude, mk.longitude, it.latitude, it.longitude) }
        ?.takeIf { TrackAnalysis.distanceM(mk.latitude, mk.longitude, it.latitude, it.longitude) <= com.z_company.domain.autorecord.StopDetectionConfig.STATION_RADIUS_M && it.name.isNotBlank() }
        ?.let { return it.name }
    val a = mk.arrivalMs
    val d = mk.departureMs
    return if (a != null && d != null && d > a) "Стоянка ${TrackAnalysis.dwellMinutes(a, d)} мин" else "Остановка"
}

/** Иконка кнопки записи: зелёный «пуск» (треугольник) / красный «стоп» (квадрат); [tint] перекрашивает (кнопка «Запись» идёт). */
@Composable
internal fun RecordIcon(recording: Boolean, tint: androidx.compose.ui.graphics.Color? = null, iconSize: androidx.compose.ui.unit.Dp = 24.dp) {
    // Запись идёт - красный «стоп» (квадрат); не идёт - зелёный «пуск» (треугольник).
    val color = tint ?: if (recording) androidx.compose.ui.graphics.Color(0xFFE53935) else androidx.compose.ui.graphics.Color(0xFF2E9E5B)
    androidx.compose.foundation.Canvas(Modifier.size(iconSize)) {
        if (recording) {
            val side = size.minDimension * 0.62f
            drawRoundRect(
                color,
                topLeft = androidx.compose.ui.geometry.Offset((size.width - side) / 2f, (size.height - side) / 2f),
                size = androidx.compose.ui.geometry.Size(side, side),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(side * 0.18f),
            )
        } else {
            val w = size.width
            val h = size.height
            val tri = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.28f, h * 0.18f); lineTo(w * 0.84f, h * 0.5f); lineTo(w * 0.28f, h * 0.82f); close()
            }
            drawPath(tri, color)
        }
    }
}

/** Пройденный путь перерисовывается не чаще, мс. */
private const val TRACK_REDRAW_MIN_MS = 2_000L

/** Поиск участка съезда на соседний путь выполняется не чаще, мс. */
private const val DEVIATION_CHECK_MIN_MS = 5_000L
/** Перестроение пунктира впереди: не чаще, не ближе по пути и допуск начала новой линии от положения. */
private const val RAIL_RETRY_MS = 30_000L
private const val REROUTE_MIN_MS = 15_000L
private const val REROUTE_MIN_MOVE_M = 150.0
private const val REROUTE_START_M = 80.0

/** Готовые к записи в источники карты данные пройденного пути (JSON собран вне главного потока). */
private class TrackGeo(
    val trackJson: String,
    val offJson: String,
    val noDataJson: String,
    val segments: Int,
    val last: TrackPoint?,
)

/** Сегменты пути со скоростью, участки «вне путей» и «нет данных» (разрыв записи > DATA_GAP_MS) - в виде GeoJSON-строк. */
private fun buildTrackGeo(pts: List<TrainMapRoute.SnappedPoint>, realGaps: List<Pair<Long, Long>> = emptyList()): TrackGeo {
    val feats = ArrayList<Feature>(pts.size)
    val offFeats = ArrayList<Feature>()
    val noDataFeats = ArrayList<Feature>()
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        val dt = b.point.timeMs - a.point.timeMs
        if (dt > TrackAnalysis.GAP_MS) continue
        val seg = LineString.fromLngLats(
            listOf(
                Point.fromLngLat(a.point.longitude, a.point.latitude),
                Point.fromLngLat(b.point.longitude, b.point.latitude),
            )
        )
        if (dt > TrackAnalysis.DATA_GAP_MS && com.z_company.domain.util.PathGaps.spans(realGaps, a.point.timeMs, b.point.timeMs)) {
            // Через дыру линия соединяется «нет данных» (пунктир), только если смещение согласуется со скоростью.
            val dKm = com.z_company.domain.util.GnssPlausibility.distanceM(
                a.point.latitude, a.point.longitude, b.point.latitude, b.point.longitude,
            ) / 1000.0
            if (dKm / (dt / 3_600_000.0) > 200.0) continue
            noDataFeats += Feature.fromGeometry(seg)
            continue
        }
        val v = b.point.speedKmh ?: a.point.speedKmh
        feats += Feature.fromGeometry(seg).apply { addNumberProperty("speed", v ?: -1.0) }
        if (!a.onRail || !b.onRail) offFeats += Feature.fromGeometry(seg)
    }
    return TrackGeo(
        FeatureCollection.fromFeatures(feats).toJson(),
        FeatureCollection.fromFeatures(offFeats).toJson(),
        FeatureCollection.fromFeatures(noDataFeats).toJson(),
        feats.size,
        pts.lastOrNull()?.point,
    )
}

private data class WarningPathGeometry(
    val points: List<Pair<Double, Double>>,
    val stepM: Double,
)

private const val REFRESH_DATA = 0
private const val REFRESH_CAMERA_IDLE = 1
private const val REFRESH_MAP_IDLE = 2

/** Окно после последнего изменения камеры, в котором «покой» карты ещё может принести новые подписи тайлов, мс. */
private const val TILE_SETTLE_WINDOW_MS = 4_000L

/** Не чаще раза в это время пересчитываем подписи по «покою» карты при неподвижной камере, мс. */
private const val MIN_REFRESH_GAP_MS = 1_000L

/** Поздняя дозагрузка тайлов: повторяем запрос реже, чтобы не терять привязку предупреждений после долгой сети. */
private const val LATE_TILE_REFRESH_GAP_MS = 5_000L

/** Минимальное время показа лоадинга открытия карты (сфера на весь экран), мс: не мигает на быстрых данных. */
private const val LOCATING_MIN_MS = 800L

/** Максимум лоадинга открытия карты, мс: дольше ждём молча — экран не должен висеть вечно без участка. */
private const val LOCATING_MAX_MS = 6_000L

/** Минимум показа лоадинга смены участка/плеча, мс: закэшированный участок переключается не мгновенно —
 *  смена всегда видна (16.12.2026, по слову владельца: «сделай минимальное время отображения лоадинга где-то 1,5 сек»). */
private const val SECTION_LOADING_MIN_MS = 1_500L

/** Максимум лоадинга смены участка/плеча, мс: как у открытия — не висим вечно на медленной сети. */
private const val SECTION_SWITCH_MAX_MS = 6_000L

/** Состояние пересчёта подписей станций: прошлая подпись источника, признаки камеры и отложенный запуск. */
private class StopRefreshState {
    var value = ""
    var rendererReady = false
    var rowsSig = ""
    var camKey = ""
    var centerLat = Double.NaN
    var centerLon = Double.NaN
    var runAt = 0L
    var camChangedAt = 0L
    var pending: Runnable? = null
    var baseLabels: List<BaseMapLabel>? = null
    var baseLabelsStyleGen = -1
    var baseLabelsCamKey = ""
    var baseLabelsRowsSig = ""
    var baseLabelsCameraChangedAt = 0L
    var baseLabelsQueryAt = 0L
    var baseLayerIds: Array<String>? = null
    var baseLayerIdsGen = -1
}

/**
 * Подписи базовой карты (symbol-слои стиля: станции, населённые пункты) на экране - для отсева дублей своих подписей.
 * Слои приложения (`train-map-*`) не учитываются. Только точечные объекты с названием.
 */
private fun baseMapLabels(m: MapLibreMap, queryBounds: RectF, cache: StopRefreshState, styleGen: Int): List<BaseMapLabel> {
    if (!cache.rendererReady) return emptyList()
    val style = m.style ?: return emptyList()
    return try {
        // Список id symbol-слоёв подложки стабилен в пределах поколения стиля - не запрашиваем все слои из нативного кода каждый раз.
        val ids = cache.baseLayerIds?.takeIf { cache.baseLayerIdsGen == styleGen }
            ?: style.layers.filter { it is SymbolLayer && !it.id.startsWith("train-map-") }.map { it.id }.toTypedArray()
                .also { cache.baseLayerIds = it; cache.baseLayerIdsGen = styleGen }
        if (ids.isEmpty()) return emptyList()
        m.queryRenderedFeatures(queryBounds, *ids).mapNotNull { f ->
            val pt = f.geometry() as? Point ?: return@mapNotNull null
            val name = listOf("name:ru", "name").firstNotNullOfOrNull { k ->
                if (f.hasProperty(k)) f.getStringProperty(k)?.takeIf { it.isNotBlank() } else null
            } ?: return@mapNotNull null
            val sp = m.projection.toScreenLocation(LatLng(pt.latitude(), pt.longitude()))
            BaseMapLabel(sp.x.toDouble(), sp.y.toDouble(), name)
        }
    } catch (e: Exception) {
        emptyList()
    }
}


/** Предложенное место станции [name]: что показать в подтверждении и где поставить точку. */
private data class StationProposal(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val title: String,
    val subtitle: String,
    val manual: Boolean = true,
)

/** Предложение по найденной станции: камера переходит к ней, чтобы пользователь увидел место. */
private fun proposalOf(
    name: String,
    c: com.z_company.repository.remote_rest.response.OsmStationCandidate,
    map: MapLibreMap?,
): StationProposal {
    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(c.latitude, c.longitude), 13.0), 600)
    val kind = if (c.kind == "halt") "О.П." else "станция"
    return StationProposal(
        name = name,
        latitude = c.latitude,
        longitude = c.longitude,
        title = "Нашлось: ${c.name}, $kind",
        subtitle = listOfNotNull(c.railwayLabel() ?: c.operator ?: c.region, "Проверьте место на карте и подтвердите.").joinToString(" · "),
        manual = false,
    )
}

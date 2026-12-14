package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.widget.Toast
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.z_company.core.ui.component.LoadingSphere
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.track.OfflineLeg
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.use_cases.StationDirectoryUseCase
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.route.component.AppAlertDialog
import com.z_company.route.component.ShoulderEditBottomSheet
import com.z_company.route.component.STATION_SEARCH_LIMIT
import com.z_company.route.viewmodel.AutoFillFailure
import com.z_company.route.viewmodel.AutoFillState
import com.z_company.route.viewmodel.PhaseEnd
import com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel
import com.z_company.route.viewmodel.message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * Плечи для выбора прямо на карте поезда (блок «Выберите плечо», когда плечо не выбрано): список, выбор и редактор,
 * который карта открывает поверх себя. Сохранение — дело экрана, с которого открыта карта.
 */
internal class LegPicker(
    /** Доступные плечи (полные, с координатами из справочника), в порядке выбора. */
    val phases: () -> List<ServicePhase>,
    /** Подсказки станций для редактора плеча (названия из справочника станций). */
    val stationList: () -> List<String>,
    /** Выбрать плечо для этой карты (в «Поезде» и на карте поезда с Главного — плечо этого поезда). */
    val pick: (ServicePhase) -> Unit,
    /** Сохранить плечо из редактора: новое добавляется, существующее обновляется; [createReverse] — создать и обратное. */
    val save: (phase: ServicePhase, createReverse: Boolean) -> Unit,
    /** Новые названия станций (из определения плеча) — в справочник станций. */
    val addStationNames: (List<String>) -> Unit,
    /** Удалить плечо (кнопка в редакторе существующего плеча); null — удалять нельзя. */
    val delete: ((ServicePhase) -> Unit)? = null,
    val deleteStationName: (String) -> Unit = {},
    /** Заголовок окна выбора («Плечо поезда» — когда плечо выбирается поезду, «Плечо на карте» — карте без поезда). */
    val pickerTitle: String = "Плечо поезда",
    /**
     * Показать выбранный на перегоне участок (карта без поезда): [id] участка и плечо, если выбран вариант с плечом (иначе null) -
     * экран сам запоминает выбор и связывает участок с плечом. null — участок показывает сама карта ([rememberMapLeg]):
     * она запоминает его и выбирает плечо (вариант без плеча на карте поезда выбранное плечо не меняет).
     */
    val pickSection: ((id: String, leg: ServicePhase?) -> Unit)? = null,
)

/**
 * Плечо для карты, где выбор плеча и редактор открывает сама карта ([picker]): сохранение определения и названия станций
 * идут через [LegPicker]. Выбор поезда, которому принадлежит плечо, делает экран, открывший карту.
 */
internal fun mapLegContext(
    title: String?,
    phase: ServicePhase?,
    country: String,
    picker: LegPicker,
    endNames: Pair<String, String>? = null,
): LegContext = LegContext(
    title = title,
    phase = phase,
    country = country,
    endNames = endNames,
    onSelect = {},
    onUpdate = { picker.save(it, false) },
    onAddNames = picker.addStationNames,
    onOpenEditor = {},
    picker = picker,
)

/** Блок плеча наверху карты — вместо блока станций. */
internal sealed interface MapLegBlock {
    /**
     * Участка нет и по положению он не определится (вне рельсов, положения нет, участков рядом нет): предложить выбрать
     * вручную — шторкой, из участков рядом и всего справочника. Выбранный участок сам станет маршрутом карты
     * («участок = плечо», §6.9).
     */
    data object InviteSection : MapLegBlock

    /** Станции плеча определяются на карте. */
    data object Loading : MapLegBlock

    /**
     * Плечо выбрано, но его станции на карте не определились; [message] — почему (null — попытки не было или её отменили).
     * Дальше — повторить ([onRetry]) или открыть редактор плеча ([onEditor], когда станциями нужно заняться в нём);
     * [onDismiss] — закрыть блок, чтобы наверху снова был блок станций.
     */
    class Unresolved(val message: String?, val onRetry: () -> Unit, val onEditor: (() -> Unit)?, val onDismiss: () -> Unit) : MapLegBlock

    /**
     * На перегоне несколько участков, а плеча нет (нет ни поезда с плечом, ни самого поезда): приложение само не выбирает,
     * какой показать, — [candidates] предлагают выбрать. Нажатие на блок открывает окно выбора (SCREEN_SPECS §6.9,
     * «Выбор участка на карте»).
     */
    class ChooseSection(val candidates: List<SectionChoice>) : MapLegBlock
}

/** Плечо выбранной карты: блок наверху и действия с ним (см. [rememberMapLeg]). */
internal class MapLeg internal constructor(
    /** Плечо для экранов под картой: выбор и редактор открывает сама карта. */
    val context: LegContext,
    private val unresolved: Boolean,
    val running: Boolean,
    /** Почему последняя попытка не получилась (null — попытку отменили или попытки не было). */
    val failure: String?,
    /** Начать (повторить) определение станций выбранного плеча. */
    val start: () -> Unit,
    /** Открыть редактор плеча, когда станциями нужно заняться в нём (последняя попытка на этом закончилась); null — не нужно. */
    val openEditor: (() -> Unit)?,
    val cancel: () -> Unit,
    /** Закрыть блок с причиной: наверху снова блок станций, до новой попытки или выбора плеча. */
    val dismiss: () -> Unit,
    /** На перегоне несколько участков, а плеча нет: предложить выбрать (null — участок известен или выбирается сам). */
    val sectionChoice: List<SectionChoice>? = null,
) {
    /**
     * [covered] — причину уже объясняет нижняя панель «У плеча нет геоданных» (тогда наверху обычный блок);
     * [sectionMissing] — карта без своего участка (плеча) и без участка вообще: предложить выбрать вручную.
     */
    fun block(covered: Boolean, sectionMissing: Boolean = false): MapLegBlock? = when {
        running -> MapLegBlock.Loading
        unresolved && !covered -> MapLegBlock.Unresolved(failure, start, openEditor, dismiss)
        // Без участка на этом перегоне профиль не показать: выбор участка важнее.
        sectionChoice != null -> MapLegBlock.ChooseSection(sectionChoice)
        context.title == null && sectionMissing -> MapLegBlock.InviteSection
        else -> null
    }
}

/**
 * Память автоматического определения станций за запуск приложения: по плечу (id) — чем закончилась его последняя
 * попытка, по состоянию плеча — что решение для него уже принималось. Явный выбор плеча стирает её — тогда
 * определение начинается заново; правка плеча даёт новое состояние — оно проверяется само.
 */
internal object MapLegAutoAttempts {
    /** Чем закончилась последняя попытка: [APPLIED] — результат записан в плечо; [NO_RESULT] — не вышло или отменили. */
    enum class Outcome { APPLIED, NO_RESULT }

    /** Решение карты по плечу, станции которого не определены, без действий пользователя. */
    enum class Auto { START, WAIT }

    private val decided = mutableSetOf<ServicePhase>()
    private val outcomes = mutableMapOf<String, Outcome>()

    /** Плечо, результат которого только что записан: его следующее состояние — сам этот результат, а не новая попытка. */
    private var awaitingResult: String? = null

    fun auto(phase: ServicePhase): Auto {
        if (phase in decided) return Auto.WAIT
        decided += phase
        // Состояние плеча сразу после записанного результата — не новая попытка.
        if (awaitingResult == phase.id) {
            awaitingResult = null
            return Auto.WAIT
        }
        return Auto.START
    }

    fun outcome(id: String): Outcome? = outcomes[id]

    fun mark(id: String, outcome: Outcome) {
        outcomes[id] = outcome
        if (outcome == Outcome.APPLIED) awaitingResult = id
        else if (awaitingResult == id) awaitingResult = null
    }

    /** Явный выбор плеча: прошлое решение и результат не учитываются — определение начинается заново. */
    fun forget(id: String) {
        decided.removeAll { it.id == id }
        outcomes -= id
        if (awaitingResult == id) awaitingResult = null
    }
}

/** Редактор плеча, открытый поверх карты: [phase] null — новое плечо; [autoFill] — сразу продолжить автоподбор в нём. */
internal data class MapLegEditor(val phase: ServicePhase?, val autoFill: Boolean)

/** Этап смены маршрута определённого плеча на карте: маршруты между крайними станциями (экран выбора) → станции вдоль выбранного. */
private enum class RouteChange { Variants, Along }

/**
 * Плечо на карте поезда (SCREEN_SPECS §6.9, «Выбор плеча на карте»): когда плечо не выбрано — выбор прямо на карте
 * (список плеч, новое плечо — редактором поверх карты); когда выбрано, а станций по маршруту нет — автоматическое
 * определение (сфера-загрузка; варианты маршрута и неоднозначные станции — как в справочнике плеча, остальное —
 * редактором поверх карты); определённому плечу — смена маршрута («Сменить маршрут» в окне выбора: экран вариантов,
 * затем станции нового пути). null — плеча на карте нет (просмотр трека) или экрану не передан [LegPicker].
 *
 * [blocked] — поверх карты открыта экскурсия: определение ждёт её закрытия.
 *
 * Выбор участка на перегоне, где таких несколько, а плеча нет (11.12.2026): [sectionChoice] — участки, которые карта должна
 * предложить (модель профиля); окно выбора открывается тем же блоком и чипом, участки перегона в нём — первая группа
 * ([sectionsAtPosition] считается при открытии окна), показ выбранного — [chooseSection].
 */
@Composable
internal fun rememberMapLeg(
    leg: LegContext?,
    enabled: Boolean,
    blocked: Boolean,
    sectionChoice: List<SectionChoice>? = null,
    sectionsAtPosition: suspend () -> List<Pair<SectionChoice, SectionProfile>> = { emptyList() },
    chooseSection: (String) -> Unit = {},
    /** Участок, который карта показывает сейчас (для отметки в окне выбора); null — участок ещё не показан. */
    shownSectionId: String? = null,
): MapLeg? {
    val ctx = leg ?: return null
    val picker = ctx.picker ?: return null
    if (!enabled) return null
    // Хост пересоздаёт LegContext при каждой recomposition: в колбэках и эффектах нужно последнее.
    val latest by rememberUpdatedState(ctx)
    val currentPicker by rememberUpdatedState(picker)
    val vm: ServicePhaseAutoFillViewModel = viewModel(key = "map-leg-determine")
    val repo: SectionProfileRepository = koinInject()
    val directory: StationDirectoryUseCase = koinInject()
    val appContext = LocalContext.current
    val scope = rememberCoroutineScope()

    var pickerOpen by remember { mutableStateOf(false) }
    /** Участки перегона в шторке выбора: считаются по положению на момент её открытия; null — считаются. */
    var sectionOptions by remember { mutableStateOf<List<SectionOption>?>(null) }
    /** Справочник всех участков для шторки («Все участки»): грузится при первом открытии; null — не загружен. */
    var summaries by remember { mutableStateOf<List<com.z_company.domain.track.SectionSummary>?>(null) }
    var summariesFailed by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<MapLegEditor?>(null) }
    // Сохранённое в редакторе новое плечо: выбирается для карты, когда редактор закрывается.
    var created by remember { mutableStateOf<ServicePhase?>(null) }
    var runId by remember { mutableIntStateOf(0) }
    var runningPhase by remember { mutableStateOf<ServicePhase?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    /** Станциями нужно заняться в редакторе (пользователь отложил «В редактор»): кнопка блока ведёт туда. */
    var pendingEditor by remember { mutableStateOf<MapLegEditor?>(null) }
    /** Блок с причиной закрыли («Закрыть» в нём или в панели «У плеча нет геоданных»): наверху обычный блок станций. */
    var dismissed by remember { mutableStateOf(false) }
    val legId = ctx.phase?.id
    // Последняя попытка для этого плеча осталась без результата (сбой, отмена; переживает закрытие карты) — блок с
    // причиной. Успешно записанный результат блоком не считают, даже если какая-то станция так и не нашлась.
    var noResult by remember(legId) {
        mutableStateOf(legId != null && MapLegAutoAttempts.outcome(legId) == MapLegAutoAttempts.Outcome.NO_RESULT)
    }
    var chooseRoute by remember { mutableStateOf<AutoFillState.ChooseRoute?>(null) }
    var clarify by remember { mutableStateOf<AutoFillState.Choose?>(null) }
    /** Станция, чьё место уточняют на карте в ходе определения ([PhaseEnd] конца); null — уточнения нет. */
    var clarifyMapPick by remember { mutableStateOf<PhaseEnd?>(null) }
    /** «Плечо требует уточнений»: в редактор — только с согласия (как у кнопки «Определить» в блоке плеча). */
    var refine by remember { mutableStateOf<LegDetermineAction.FixInEditor?>(null) }
    var pickTick by remember { mutableIntStateOf(0) }
    /**
     * Идёт смена маршрута определённого плеча («Сменить маршрут» в окне выбора): [RouteChange.Variants] — ищутся маршруты
     * между крайними станциями и открывается экран выбора, [RouteChange.Along] — станции собираются вдоль выбранного.
     * Прежний маршрут остаётся в плече, пока новый не готов; запас по скачанному участку и карточка «не определены» здесь не нужны.
     */
    var change by remember { mutableStateOf<RouteChange?>(null) }

    fun stop() {
        vm.cancel()
        runId = 0
        chooseRoute = null
        clarify = null
        change = null
    }

    /** Пользователь остановил определение («Отмена», закрытая шторка уточнения станции или маршрута): попытка без результата. */
    fun cancelRun() {
        val id = runningPhase?.id
        // Отменённая смена маршрута — не «плечо не определено»: прежний маршрут на месте.
        val routeChange = change != null
        stop()
        failure = null
        if (id != null && !routeChange) {
            noResult = true
            MapLegAutoAttempts.mark(id, MapLegAutoAttempts.Outcome.NO_RESULT)
        }
    }

    fun start(p: ServicePhase, route: List<Pair<Double, Double>>? = null) {
        failure = null
        refine = null
        pendingEditor = null
        dismissed = false
        noResult = false
        // Выбран вариант (или построен свой маршрут) — станции собираются вдоль него.
        if (change != null) change = RouteChange.Along
        runningPhase = p
        runId++
        LegDetermination.start(vm, p, latest?.country ?: "RU", route)
    }

    /** «Сменить маршрут» определённого плеча: сначала варианты между крайними станциями — экран выбора, затем [start] по выбранному. */
    fun startChange(p: ServicePhase) {
        vm.cancel()
        failure = null
        refine = null
        pendingEditor = null
        dismissed = false
        noResult = false
        change = RouteChange.Variants
        runningPhase = p
        runId++
    }

    /** Смена маршрута не удалась (или своего пути на карте нет): прежний маршрут остаётся, причина — сообщением. */
    fun changeFailed(reason: String) {
        Toast.makeText(appContext, "Не удалось сменить маршрут. $reason", Toast.LENGTH_LONG).show()
        stop()
    }

    fun openEditor(e: MapLegEditor) {
        created = null
        stop()
        refine = null
        editor = e
    }

    /** Явный выбор плеча: прошлое решение и результат не учитываются — определение начинается заново. */
    fun resetForPick(id: String) {
        MapLegAutoAttempts.forget(id)
        failure = null
        pendingEditor = null
        dismissed = false
        noResult = false
        pickTick++
    }

    fun pick(p: ServicePhase) {
        resetForPick(p.id)
        currentPicker.pick(p)
    }

    /** Шторка выбора: открывается сразу, участки перегона и справочник считаются в фоне. */
    fun openPicker() {
        pickerOpen = true
        val legs = currentPicker.phases()
        scope.launch {
            val sections = try {
                sectionsAtPosition()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val options = withContext(Dispatchers.Default) { sectionOptions(sections, legs) }
            if (pickerOpen) sectionOptions = options
        }
        if (summaries == null && !summariesFailed) {
            scope.launch {
                // Сначала кэш (мгновенно), при пустом — сеть: сценарий первого запуска.
                val cached = runCatching { repo.summaries(refresh = false) }.getOrNull()
                val fresh = if (!cached.isNullOrEmpty()) cached
                else runCatching { repo.summaries(refresh = true) }.getOrNull()
                if (fresh != null) summaries = fresh else summariesFailed = true
            }
        }
    }

    /**
     * Выбран участок (соседний или из справочника): показать его — он сам станет маршрутом карты («участок = плечо»).
     * Экран без поезда запоминает выбор ([LegPicker.pickSection]); на карте поезда участок показывается для просмотра.
     */
    fun pickSectionId(id: String) {
        chooseSection(id)
        currentPicker.pickSection?.invoke(id, null)
        pickerOpen = false
    }

    val phase = ctx.phase
    val needs = phase != null && !phase.isStationsDetermined

    // Плечо выбрано (только что или ещё до открытия карты), а станций по маршруту нет — определяем сами, один раз
    // на каждое состояние плеча. Открытый редактор ждём: в нём плечо правится, после закрытия всё пересчитается.
    LaunchedEffect(phase, needs, blocked, editor, pickTick) {
        val p = phase ?: return@LaunchedEffect
        if (!needs || blocked || editor != null) return@LaunchedEffect
        if (MapLegAutoAttempts.auto(p) == MapLegAutoAttempts.Auto.START) start(p)
    }
    LaunchedEffect(runId) {
        if (runId == 0) return@LaunchedEffect
        if (change == RouteChange.Variants) {
            // Маршруты между крайними станциями определённого плеча — как «Измерить по карте» в справочнике: открывается
            // экран выбора. Молча кратчайший не берётся: путь меняет только выбор пользователя.
            val changing = runningPhase ?: return@LaunchedEffect
            val dep = changing.departurePoint
            val arr = changing.arrivalPoint
            val variants = try {
                when (val res = if (dep == null || arr == null) ServicePhaseAutoFillViewModel.MeasureResult.NoPath else vm.measure(
                    listOf(dep.latitude to dep.longitude, arr.latitude to arr.longitude), withVariants = true,
                )) {
                    is ServicePhaseAutoFillViewModel.MeasureResult.Ok -> res.variants
                    ServicePhaseAutoFillViewModel.MeasureResult.NoPath -> emptyList()
                    is ServicePhaseAutoFillViewModel.MeasureResult.Failed -> {
                        changeFailed(res.failure.message())
                        return@LaunchedEffect
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                changeFailed(AutoFillFailure.SERVICE.message())
                return@LaunchedEffect
            }
            if (variants.isEmpty()) {
                changeFailed("На карте не нашлось маршрутов между станциями плеча.")
                return@LaunchedEffect
            }
            chooseRoute = AutoFillState.ChooseRoute(variants)
        }
        vm.state.collect { raw ->
            val p = runningPhase ?: return@collect
            val st = raw
            val routeChange = change
            val fixable = st is AutoFillState.Failed &&
                st.failure != AutoFillFailure.STATION_NOT_FOUND && st.failure != AutoFillFailure.NO_PATH
            // Сеть, лимит, занятость сервера: плечо по скачанным участкам, как у кнопки «Определить» в блоке плеча.
            // При смене маршрута — нет: выбранный путь участком не подменяется.
            val offline = if (fixable && routeChange == null) {
                try {
                    withContext(Dispatchers.Default) { OfflineLeg.determine(repo.cachedSections(), p.departureStation, p.arrivalStation) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else null
            val l = latest
            // Определение начинается без действия пользователя: станции и координаты — с карты, а введённое вручную
            // расстояние плеча остаётся (как у «Найти автоматически» в редакторе плеча).
            when (val action = legDetermineAction(st, p, offline, keepDistance = true, changeRoute = routeChange != null)) {
                LegDetermineAction.Wait -> Unit
                is LegDetermineAction.Apply -> {
                    l?.onAddNames(action.stationNames)
                    // Координаты станций — из справочника (единый источник): подпись «измерено по карте» считается
                    // по плечу уже в таком виде, иначе при следующем показе она не совпадёт.
                    val resolved = directory.resolve(action.phase)
                    l?.onUpdate(if (action.measured) LegDetermination.withSignature(resolved) else resolved)
                    // Без сети говорим, по каким данным определилось; сменился маршрут — подтверждаем: лента станций наверху уже другая.
                    if (routeChange != null) {
                        Toast.makeText(appContext, "Маршрут плеча изменён.", Toast.LENGTH_SHORT).show()
                    } else {
                        action.note?.let { Toast.makeText(appContext, it, Toast.LENGTH_LONG).show() }
                    }
                    MapLegAutoAttempts.mark(p.id, MapLegAutoAttempts.Outcome.APPLIED)
                    noResult = false
                    stop()
                }
                is LegDetermineAction.ChooseRoute -> chooseRoute = st as? AutoFillState.ChooseRoute
                is LegDetermineAction.ClarifyStation -> clarify = action.state
                is LegDetermineAction.FixInEditor, is LegDetermineAction.Failed -> if (routeChange != null) {
                    // Сменить маршрут не вышло — плечо остаётся с прежним, редактор для этого не нужен.
                    changeFailed(
                        if (action is LegDetermineAction.FixInEditor) action.reason else (action as LegDetermineAction.Failed).message,
                    )
                } else when (action) {
                    is LegDetermineAction.FixInEditor -> {
                        failure = action.reason
                        pendingEditor = MapLegEditor(p, action.autoFill)
                        refine = action
                        noResult = true
                        MapLegAutoAttempts.mark(p.id, MapLegAutoAttempts.Outcome.NO_RESULT)
                        stop()
                    }
                    is LegDetermineAction.Failed -> {
                        failure = action.message
                        noResult = true
                        MapLegAutoAttempts.mark(p.id, MapLegAutoAttempts.Outcome.NO_RESULT)
                        stop()
                    }
                    else -> Unit
                }
            }
        }
    }

    val context = remember(ctx) {
        LegContext(
            title = ctx.title,
            phase = ctx.phase,
            country = ctx.country,
            endNames = ctx.endNames,
            onSelect = { openPicker() },
            onUpdate = ctx.onUpdate,
            onAddNames = ctx.onAddNames,
            onOpenEditor = { openEditor(MapLegEditor(latest?.phase, autoFill = true)) },
            editorAvailable = true,
            onEditLeg = { openEditor(MapLegEditor(latest?.phase, autoFill = false)) },
            editOverMap = true,
            picker = ctx.picker,
        )
    }

    if (pickerOpen) {
        MapSectionPickerSheet(
            near = sectionOptions,
            summaries = summaries,
            summariesFailed = summariesFailed,
            phases = picker.phases(),
            selectedId = phase?.id,
            selectedSectionId = shownSectionId,
            onPickSection = { pickSectionId(it) },
            onSelectPhase = { pickerOpen = false; pick(it) },
            onCreate = { pickerOpen = false; openEditor(MapLegEditor(null, autoFill = false)) },
            // «Сменить маршрут» — определённому своему участку: обе крайние станции на карте известны, между ними ищутся другие пути.
            onChangeRoute = phase?.takeIf(LegDetermination::canChangeRoute)?.let { p -> { pickerOpen = false; startChange(p) } },
            onDismiss = { pickerOpen = false },
        )
    }

    // Несколько путей между крайними станциями — экран вариантов, тот же, что в справочнике плеча.
    val choose = chooseRoute
    val determining = runningPhase
    if (choose != null && determining != null) {
        val near = listOfNotNull(
            determining.departurePoint?.let { it.latitude to it.longitude },
            determining.arrivalPoint?.let { it.latitude to it.longitude },
        )
        val country = latest?.country ?: "RU"
        // «Сменить маршрут»: вариант, по которому плечо идёт сейчас, отмечен и выбран по умолчанию.
        val current = if (change != null) LegDetermination.currentRoute(choose.variants, determining) else null
        PhaseRouteVariantsMap(
            from = determining.departureStation,
            to = determining.arrivalStation,
            variants = choose.variants,
            onSelect = { v ->
                chooseRoute = null
                val points = LegDetermination.routePoints(v, choose.variants)
                when {
                    // Снова выбран текущий маршрут — плечо остаётся как есть.
                    current != null && choose.variants.indexOf(v) == current -> {
                        Toast.makeText(appContext, "Это текущий маршрут — плечо не менялось.", Toast.LENGTH_SHORT).show()
                        stop()
                    }
                    change != null -> start(determining, points)
                    else -> vm.chooseRoute(points)
                }
            },
            onDismiss = { cancelRun() },
            currentRoute = current,
            findCustomRouteStations = { query -> vm.lookup(query, country, near, limit = STATION_SEARCH_LIMIT) },
            onBuildCustomRoute = { chosen ->
                chooseRoute = null
                val points = chosen.map { it.latitude to it.longitude }
                if (change != null) start(determining, points) else vm.chooseRoute(points)
            },
        )
    }

    // Название крайней станции подходит нескольким станциям — какая именно, как в автоподборе справочника.
    clarify?.let { c ->
        StationChoiceSheet(
            query = c.query,
            candidates = c.candidates,
            current = null,
            onChoose = {
                clarify = null
                vm.choose(c.end, it)
            },
            onDismiss = {
                clarify = null
                cancelRun()
            },
            // Ни один вариант не подходит (или стоит не там) — место станции уточняют на карте.
            onPickOnMap = {
                clarify = null
                clarifyMapPick = c.end
            },
        )
    }
    // Уточнение места станции на карте (в ходе определения): точка сохраняется в карточку станции —
    // справочник остаётся единым источником координат — и определение продолжается от неё.
    val clarifyEnd = clarifyMapPick
    val clarifyPhase = runningPhase
    if (clarifyEnd != null && clarifyPhase != null) {
        val clarifyName = if (clarifyEnd == PhaseEnd.DEPARTURE) clarifyPhase.departureStation else clarifyPhase.arrivalStation
        PhaseMapPicker(
            stationName = clarifyName,
            kindLabel = "станция",
            start = null,
            neighbours = emptyList(),
            onPick = { p ->
                clarifyMapPick = null
                scope.launch { runCatching { directory.updateCoordinates(clarifyName, p.latitude, p.longitude) } }
                vm.start(
                    departure = clarifyPhase.departureStation,
                    arrival = clarifyPhase.arrivalStation,
                    country = latest?.country ?: "RU",
                    // Уточнённый конец идёт точкой пользователя (osmId нет), другой — как был.
                    departureOsmId = if (clarifyEnd == PhaseEnd.DEPARTURE) null else clarifyPhase.departurePoint?.osmId,
                    arrivalOsmId = if (clarifyEnd == PhaseEnd.ARRIVAL) null else clarifyPhase.arrivalPoint?.osmId,
                    departurePoint = if (clarifyEnd == PhaseEnd.DEPARTURE) p.latitude to p.longitude
                    else clarifyPhase.departurePoint?.let { it.latitude to it.longitude },
                    arrivalPoint = if (clarifyEnd == PhaseEnd.ARRIVAL) p.latitude to p.longitude
                    else clarifyPhase.arrivalPoint?.let { it.latitude to it.longitude },
                    viaPoints = clarifyPhase.intermediateStations.filter { it.hasCoordinates }.map { it.latitude!! to it.longitude!! },
                    pickRoute = clarifyPhase.intermediateStations.none { it.hasCoordinates },
                )
            },
            onDismiss = { clarifyMapPick = null },
        )
    }
    refine?.let { r ->
        val e = pendingEditor
        AppAlertDialog(
            onDismissRequest = { refine = null },
            title = "Плечо требует уточнений",
            text = r.reason + "\n\nОткройте редактор плеча, чтобы уточнить.",
            confirmText = "В редактор",
            dismissText = "Не сейчас",
            onConfirm = { refine = null; e?.let { openEditor(it) } },
        )
    }
    editor?.let { e ->
        ShoulderEditBottomSheet(
            phase = e.phase,
            stationList = picker.stationList(),
            onSave = { p, reverse ->
                picker.save(p, reverse)
                if (e.phase == null) created = p
            },
            onDelete = e.phase?.let { ph -> picker.delete?.let { d -> { d(ph) } } },
            onDeleteStationName = picker.deleteStationName,
            onDismiss = {
                editor = null
                created?.let { pick(it) }
                created = null
            },
            country = latest?.country ?: "RU",
            onAddStationNames = picker.addStationNames,
            autoStartAutoFill = e.autoFill,
            // С карты плечо создаётся как «свой участок» (§6.9, «участок = плечо»).
            titleOverride = "Свой участок",
        )
    }

    val pending = pendingEditor
    return MapLeg(
        context = context,
        unresolved = needs && noResult && !dismissed,
        running = runId > 0,
        failure = failure,
        start = { phase?.let { start(it) } },
        openEditor = pending?.let { e -> { openEditor(e) } },
        cancel = { cancelRun() },
        dismiss = { dismissed = true },
        sectionChoice = sectionChoice,
    )
}

/** Блок плеча наверху карты — на месте блока станций («Следующая / Конечная» и «Цель»). */
@Composable
internal fun MapLegBlockView(
    block: MapLegBlock,
    onPick: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (block) {
        MapLegBlock.InviteSection -> Row(
            modifier = modifier
                .fillMaxWidth()
                .shadow(4.dp, RoundedCornerShape(16.dp))
                .background(Pst.surface, RoundedCornerShape(16.dp))
                .clickable(onClickLabel = "Выбрать участок", onClick = onPick)
                .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(32.dp).background(Pst.accentSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                PstIcon(PstIcons.MapPin, 18.dp, Pst.accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("Выберите участок", style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                Text(
                    "По положению участок не определился — выберите вручную. На карте появятся маршрут, станции и профиль",
                    style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            PstIcon(PstIcons.ChevronRight, 18.dp, Pst.textFaint)
        }

        MapLegBlock.Loading -> Row(
            modifier = modifier
                .fillMaxWidth()
                .shadow(4.dp, RoundedCornerShape(16.dp))
                .background(Pst.surface, RoundedCornerShape(16.dp))
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Новый индикатор загрузки (сфера): карта остаётся видимой и рабочей, пока станции определяются.
            LoadingSphere(diameter = 64.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("Определяем плечо", style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                Text(
                    "Ищем станции по маршруту на карте…",
                    style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
                )
            }
            PstButton("Отмена", onCancel, kind = PstButtonKind.TEXT, height = 36.dp, fontSize = 13)
        }

        // На перегоне разные участки, а плеча нет: карта не выбирает сама - пользователь выбирает из списка.
        is MapLegBlock.ChooseSection -> Row(
            modifier = modifier
                .fillMaxWidth()
                .shadow(4.dp, RoundedCornerShape(16.dp))
                .background(Pst.surface, RoundedCornerShape(16.dp))
                .clickable(onClickLabel = "Выбрать участок", onClick = onPick)
                .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(32.dp).background(Pst.accentSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                PstIcon(PstIcons.SpeedChart, 18.dp, Pst.accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("Выберите участок", style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                Text(
                    "На этом перегоне ${sectionsCount(block.candidates.size)} — какой показать?",
                    style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            PstIcon(PstIcons.ChevronRight, 18.dp, Pst.textFaint)
        }

        // Две строки: заголовок с «Закрыть» (как у панели «У плеча нет геоданных»), под ним — причина и действие.
        is MapLegBlock.Unresolved -> Column(
            modifier = modifier
                .fillMaxWidth()
                .shadow(4.dp, RoundedCornerShape(16.dp))
                .background(Pst.surface, RoundedCornerShape(16.dp))
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).background(Pst.warning, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    PstIcon(PstIcons.Warning, 18.dp, Pst.warningIcon)
                }
                Text(
                    "Станции плеча не определены",
                    style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = Pst.text,
                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                )
                PstButton("Закрыть", onDismiss, kind = PstButtonKind.TEXT, height = 32.dp, fontSize = 13)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 42.dp, end = 4.dp, top = 2.dp),
            ) {
                Text(
                    block.message ?: "Нажмите «Повторить», чтобы найти их по карте.",
                    style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
                    // Четыре строки: причина сбоя сети с подсказкой про скачанные участки не влезает в три.
                    maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val openEditor = block.onEditor
                if (openEditor != null) PstButton("В редактор", openEditor, kind = PstButtonKind.FILLED, height = 36.dp, fontSize = 13)
                else PstButton("Повторить", block.onRetry, kind = PstButtonKind.FILLED, height = 36.dp, fontSize = 13)
            }
        }
    }
}

/** «1 участок», «2 участка», «5 участков». */
internal fun sectionsCount(n: Int): String = "$n " + when {
    n % 10 == 1 && n % 100 != 11 -> "участок"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "участка"
    else -> "участков"
}

/** «1 плечо», «2 плеча», «5 плеч». */
internal fun legsCount(n: Int): String = "$n " + when {
    n % 10 == 1 && n % 100 != 11 -> "плечо"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "плеча"
    else -> "плеч"
}

/**
 * Чип того, что показывает карта, — справа под кнопкой «Цель»: название своего участка (плеча) или участка справочника.
 * По размеру и стилю — как кнопка «Цель» (одна строка кнопок наверху), без стрелки: чип показывает выбор, а не раскрывает
 * список. Нажатие — шторка выбора участка, то же, что открывает блок «Выберите участок».
 */
@Composable
internal fun MapLegChip(title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .height(40.dp)
            // Длинное название («Лужская — Гатчина Товарная Балтийская») помещается целиком; длиннее — обрезается.
            .widthIn(max = 340.dp)
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClickLabel = "Сменить участок", onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PstIcon(PstIcons.Shoulder, 16.dp, Pst.accent)
        Text(
            title,
            style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = Pst.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

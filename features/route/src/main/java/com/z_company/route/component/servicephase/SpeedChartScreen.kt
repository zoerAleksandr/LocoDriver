package com.z_company.route.component.servicephase

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import android.content.pm.ActivityInfo
import kotlin.math.abs
import kotlin.math.hypot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.z_company.domain.track.ChartAxis
import com.z_company.domain.track.ChartSpeedLimit
import com.z_company.domain.track.ChartWindow
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SpeedChart
import com.z_company.domain.track.SpeedProfile
import com.z_company.domain.track.SpeedSample
import com.z_company.domain.track.SpeedScale
import com.z_company.domain.track.TrackEmptyAction
import com.z_company.domain.track.TrackAnalysis
import com.z_company.domain.track.TrackEmptyReasons
import com.z_company.domain.track.TrackRecordingState
import com.z_company.domain.track.TrackPoint
import com.z_company.domain.util.LabelPlacer
import com.z_company.domain.util.MapLabelItem
import com.z_company.route.viewmodel.TrainFormViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Всё, что нужно обработчикам жестов (актуальное значение на момент жеста). */
private class ChartGeometry(
    val total: Double,
    val window: ChartWindow,
    val axis: ChartAxis,
    val plotLeft: Float,
    val plotWidth: Float,
    val minSpan: Double,
)

/**
 * Экран «График скорости» (SCREEN_SPECS §6.9, этап 4b): скорость (км/ч) по пути или времени из записанного трека,
 * станции/остановки метками, зум (щипок и «+»/«−») и прокрутка по оси X, курсор по касанию. [selectedTimeMs] —
 * общий с картой выбор точки: касание графика вызывает [onSelect] (карта подсветит ту же точку при возврате),
 * выбранная на карте точка показывается курсором; курсор можно тянуть пальцем (значения обновляются без отпускания).
 * Экран показывается только в горизонтальной ориентации (на время показа активность переводится в landscape). Без трека — пустое состояние с переходом к настройкам согласия.
 */
@Composable
internal fun SpeedChartScreen(
    track: TrainFormViewModel.TrainMapTrack?,
    passes: List<RestrictionPass>,
    sections: Map<String, SectionProfile>,
    profile: SpeedProfile = SpeedProfile.FREIGHT,
    loadRecordingState: suspend () -> TrackRecordingState? = { null },
    makeTarget: () -> Boolean = { false },
    /** Текст предупреждения «Запись уже идёт», если сейчас пишется ДРУГОЙ поезд; null - конфликта нет. */
    loadConflictText: suspend () -> String? = { null },
    onEnableAuto: (() -> Unit)? = null,
    selectedTimeMs: Long?,
    onSelect: (TrackPoint?) -> Unit,
    onOpenConsent: () -> Unit,
    /** Живая карта: дано ли согласие на сохранение треков (null - режим просмотра трека, причина по состоянию записи). */
    consentGranted: Boolean? = null,
    /** Живая карта: запись трека идёт. */
    recordingOn: Boolean = false,
    /** Живая карта: кнопка «Начать запись» в пустом графике; null - кнопки нет. */
    onStartRecording: (() -> Unit)? = null,
    /**
     * Железнодорожный километр в точке (широта, долгота) по картам участка с поправкой пользователя; null - не определён.
     * Если задан и определён во всех подписях оси «Путь», вместо километров от начала записи подписываются жд-километры.
     */
    railKmAt: ((Double, Double) -> Double?)? = null,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Только горизонтально: график длинный. На время показа - landscape, по выходу возвращаем прежнюю ориентацию.
        // Пересоздания активности нет (configChanges в манифесте), состояние карты и графика сохраняется.
        val activity = LocalContext.current.findActivity()
        DisposableEffect(activity) {
            val previous = activity?.requestedOrientation
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { previous?.let { activity.requestedOrientation = it } }
        }
        val dark = Pst.surface.luminance() < 0.5f
        val points = track?.points.orEmpty()
        val samples = remember(track) { SpeedChart.buildSeries(points) }
        val limits = remember(samples, passes, sections) { SpeedChart.passedLimits(samples, passes, sections) }
        // Жд-километр по расстоянию от начала записи: точка трека -> проекция на ось участка -> км с поправкой пользователя.
        val railAtDist: ((Double) -> Double?)? = railKmAt?.let { f ->
            { x: Double ->
                val si = samples.indexOfLast { it.distM <= x }.coerceAtLeast(0)
                val p = points.getOrNull(samples.getOrNull(si)?.index ?: -1)
                p?.let { f(it.latitude, it.longitude) }
            }
        }
        val zone = track?.zone ?: "GMT+3"
        var axisName by rememberSaveable { mutableStateOf(ChartAxis.PATH.name) }
        val axis = ChartAxis.valueOf(axisName)
        var windowState by remember { mutableStateOf<ChartWindow?>(null) }
        val total = SpeedChart.total(samples, axis)
        val minSpan = SpeedChart.minSpan(axis, total)
        val window = windowState?.let { SpeedChart.clamp(it, total) } ?: SpeedChart.fullWindow(total)
        val stops = remember(samples, track, axis) { SpeedChart.stopsOnAxis(samples, track?.stops.orEmpty(), axis) }
        // Голубая полоса на оси «Время» - стоянка станции (прибытие-отправление): объясняется в легенде.
        val hasStopBands = axis == ChartAxis.TIME && stops.any { it.xEnd > it.x }
        val hasLimits = limits.any { it.onAxis(axis) != null }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        // «Сделать целью» при записи другого поезда: то же предупреждение, что и у «АВТО» на экране поезда (§6.2 п.6а).
        var refresh by remember { mutableStateOf(0) }
        var conflictText by remember { mutableStateOf<String?>(null) }
        conflictText?.let { text ->
            com.z_company.route.component.AppAlertDialog(
                onDismissRequest = { conflictText = null },
                title = com.z_company.domain.autorecord.AutoTargetRules.CONFLICT_TITLE,
                text = text,
                confirmText = com.z_company.domain.autorecord.AutoTargetRules.CONFLICT_CONFIRM,
                onConfirm = {
                    conflictText = null
                    if (makeTarget()) refresh++
                },
                dismissText = com.z_company.domain.autorecord.AutoTargetRules.CONFLICT_DISMISS,
                onDismiss = { conflictText = null },
            )
        }
        var scrollJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        var plotLeft by remember { mutableStateOf(0f) }
        var plotWidth by remember { mutableStateOf(1f) }
        val geo = rememberUpdatedState(ChartGeometry(total, window, axis, plotLeft, plotWidth, minSpan))
        val samplesState = rememberUpdatedState(samples)
        val pointsState = rememberUpdatedState(points)
        val onSelectState = rememberUpdatedState(onSelect)

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().background(Pst.bg).statusBarsPadding().navigationBarsPadding(),
        ) {
            val wide = maxWidth >= (if (hasLimits) 680.dp else 600.dp)
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
                @Composable
                fun backButton() = ChartButton("Назад", onDismiss) { PstIcon(PstIcons.ChevronLeft, 22.dp, Pst.text) }

                @Composable
                fun axisToggle() = AxisToggle(axis) { newAxis ->
                    if (newAxis != axis) {
                        scrollJob?.cancel()
                        // Окно просмотра не меняется: те же точки трека по краям, пересчитанные в новую ось (полное окно остаётся полным).
                        windowState = windowState?.let { SpeedChart.convertWindow(samples, axis, newAxis, window) }
                        axisName = newAxis.name
                    }
                }

                @Composable
                fun zoomButtons() = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val enabled = samples.size >= 2
                    ChartButton("Отдалить", onClick = {
                        if (enabled) windowState = SpeedChart.zoom(window, total, 0.5, (window.start + window.end) / 2, minSpan)
                    }) { Text("−", style = Pst.sans.copy(fontSize = 22.sp), color = if (enabled) Pst.text else Pst.textFaint) }
                    ChartButton("Приблизить", onClick = {
                        if (enabled) windowState = SpeedChart.zoom(window, total, 2.0, (window.start + window.end) / 2, minSpan)
                    }) { Text("+", style = Pst.sans.copy(fontSize = 22.sp), color = if (enabled) Pst.text else Pst.textFaint) }
                    ChartButton("Показать весь путь", onClick = { scrollJob?.cancel(); windowState = null }) {
                        Text("Всё", style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = if (enabled) Pst.text else Pst.textFaint)
                    }
                    // Края ряда за окном: прокрутка к началу/концу с анимацией (кнопка скрыта, когда этот край уже виден).
                    fun scrollToEdge(toEnd: Boolean) {
                        scrollJob?.cancel()
                        val from = window
                        val to = SpeedChart.edgeWindow(from, total, toEnd)
                        scrollJob = scope.launch {
                            androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(350)) { f, _ ->
                                val st = from.start + (to.start - from.start) * f
                                windowState = SpeedChart.clamp(ChartWindow(st, st + from.span), total)
                            }
                        }
                    }
                    if (SpeedChart.canScrollToStart(window, total)) {
                        ChartButton("В начало", onClick = { scrollToEdge(false) }) { EdgeIcon(toEnd = false) }
                    }
                    if (SpeedChart.canScrollToEnd(window, total)) {
                        ChartButton("В конец", onClick = { scrollToEdge(true) }) { EdgeIcon(toEnd = true) }
                    }
                }

                val title: @Composable (Modifier) -> Unit = { m ->
                    Text(
                        text = "График скорости",
                        style = Pst.sans.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                        color = Pst.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = m,
                    )
                }
                if (wide) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        backButton()
                        title(Modifier.weight(1f))
                        if (samples.size >= 2) SpeedLegend(profile, dark, hasStopBands, hasLimits)
                        axisToggle()
                        zoomButtons()
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        backButton()
                        title(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        axisToggle()
                        zoomButtons()
                    }
                    if (samples.size >= 2) {
                        Spacer(Modifier.height(6.dp))
                        SpeedLegend(profile, dark, hasStopBands, hasLimits)
                    }
                }
                Spacer(Modifier.height(8.dp))

                val pointsWithSpeed = points.count { it.speedKmh != null }
                if (samples.size < 2 || pointsWithSpeed == 0) {
                    // Пустое состояние с реальной причиной: состояние записи опрашивается, пока экран пуст.
                    var recording by remember { mutableStateOf<TrackRecordingState?>(null) }
                    LaunchedEffect(refresh) {
                        while (true) {
                            recording = runCatching { loadRecordingState() }.getOrNull()
                            delay(3_000)
                        }
                    }
                    val reason = TrackEmptyReasons.determine(recording, points.size, pointsWithSpeed)
                    val action = TrackEmptyReasons.action(reason, canEnableAuto = onEnableAuto != null)
                    // Живая карта знает состояние сама: согласие есть - о нём не напоминаем; осталось нажать «Начать запись» -
                    // кнопка здесь; всё готово, но точек нет - реальная причина (нужно начать движение).
                    val liveMode = consentGranted != null && pointsWithSpeed == 0 && points.size < 2
                    val emptyMessage: String
                    val emptyActionLabel: String?
                    val emptyAction: (() -> Unit)?
                    when {
                        !liveMode -> {
                            emptyMessage = TrackEmptyReasons.message(reason, recording?.otherTrainNumber)
                            emptyActionLabel = if (action != TrackEmptyAction.NONE) TrackEmptyReasons.actionLabel(action, reason) else null
                            emptyAction = if (action != TrackEmptyAction.NONE) ({
                                when (action) {
                                    TrackEmptyAction.ENABLE_AUTO -> { onEnableAuto?.invoke(); refresh++ }
                                    TrackEmptyAction.OPEN_CONSENT -> onOpenConsent()
                                    TrackEmptyAction.MAKE_TARGET -> scope.launch {
                                        val conflict = runCatching { loadConflictText() }.getOrNull()
                                        if (conflict != null) conflictText = conflict else if (makeTarget()) refresh++
                                    }
                                    TrackEmptyAction.NONE -> Unit
                                }
                            }) else null
                        }
                        consentGranted != true -> {
                            emptyMessage = "Для записи скорости нужно ваше согласие на обработку геоданных"
                            emptyActionLabel = "Настройки согласия"
                            emptyAction = onOpenConsent
                        }
                        !recordingOn -> {
                            emptyMessage = "Для сохранения трека нажмите «Начать запись»"
                            emptyActionLabel = if (onStartRecording != null) "Начать запись" else null
                            emptyAction = onStartRecording
                        }
                        else -> {
                            emptyMessage = "Запись идёт. Для построения графика скорости нужно начать движение"
                            emptyActionLabel = null
                            emptyAction = null
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = emptyMessage,
                            style = Pst.sans.copy(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
                            color = Pst.text,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 16.dp),
                        )
                        if (emptyActionLabel != null && emptyAction != null) {
                            PstButton(text = emptyActionLabel, onClick = emptyAction, kind = PstButtonKind.CTA)
                        }
                        Spacer(Modifier.weight(1f))
                        if (!liveMode) {
                            Text(
                                text = TrackEmptyReasons.debugLine(recording, points.size),
                                style = Pst.mono.copy(fontSize = 10.sp),
                                color = Pst.textFaint,
                            )
                        }
                    }
                    return@Column
                }

                val selectedIdx = selectedTimeMs?.let { SpeedChart.indexAtTime(samples, it) }
                    ?.takeIf { it >= 0 && kotlin.math.abs(samples[it].timeMs - selectedTimeMs) <= 60_000L }
                val selectedPoint = selectedIdx?.let { points.getOrNull(samples[it].index) }
                val selectedKm = remember(selectedPoint, railKmAt) {
                    selectedPoint?.let { railKmAt?.invoke(it.latitude, it.longitude) }
                }

                SpeedPlot(
                    samples = samples,
                    stops = stops,
                    limits = limits,
                    axis = axis,
                    window = window,
                    zone = zone,
                    selectedIdx = selectedIdx,
                    profile = profile,
                    dark = dark,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    railKmAtDist = railAtDist,
                    onLayout = { l, w -> plotLeft = l; plotWidth = w },
                    onTransform = { centroidX, panX, zoom ->
                        val g = geo.value
                        if (g.total > 0 && g.plotWidth > 0f) {
                            val anchor = g.window.start + ((centroidX - g.plotLeft) / g.plotWidth).coerceIn(0f, 1f) * g.window.span
                            val zoomed = SpeedChart.zoom(g.window, g.total, zoom.toDouble(), anchor, g.minSpan)
                            windowState = SpeedChart.pan(zoomed, g.total, -(panX / g.plotWidth) * zoomed.span)
                        }
                    },
                    // Тап и перетаскивание курсора: ближайшая к пальцу точка ряда (значения обновляются без отпускания).
                    onTap = { tapX ->
                        val g = geo.value
                        val x = g.window.start + ((tapX - g.plotLeft) / g.plotWidth).coerceIn(0f, 1f) * g.window.span
                        val i = SpeedChart.nearest(samplesState.value, g.axis, x)
                        if (i >= 0) onSelectState.value(pointsState.value.getOrNull(samplesState.value[i].index))
                    },
                )
                Spacer(Modifier.height(8.dp))
                CursorCard(samples, selectedIdx, selectedKm, zone)
            }
        }
    }
}

@Composable
private fun SpeedPlot(
    samples: List<SpeedSample>,
    stops: List<com.z_company.domain.track.ChartStop>,
    limits: List<ChartSpeedLimit>,
    axis: ChartAxis,
    window: ChartWindow,
    zone: String,
    selectedIdx: Int?,
    profile: SpeedProfile,
    dark: Boolean,
    modifier: Modifier,
    /** Жд-километр на расстоянии x (м) от начала записи; null - не определён (подписи оси «Путь» тогда в км от начала). */
    railKmAtDist: ((Double) -> Double?)? = null,
    onLayout: (left: Float, width: Float) -> Unit,
    onTransform: (centroidX: Float, panX: Float, zoom: Float) -> Unit,
    onTap: (x: Float) -> Unit,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val axisStyle = Pst.mono.copy(fontSize = 10.sp, color = Pst.textMuted)
    val stationStyle = Pst.sans.copy(fontSize = 11.sp, color = Pst.text)
    val textColor = Pst.text
    val gridColor = Pst.border
    val surface = Pst.surface
    val accent = Pst.accent
    val onTransformState = rememberUpdatedState(onTransform)
    val onTapState = rememberUpdatedState(onTap)
    val selectedState = rememberUpdatedState(selectedIdx)
    val axisNow = rememberUpdatedState(axis)
    val windowState = rememberUpdatedState(window)
    val samplesNow = rememberUpdatedState(samples)
    val t0 = samples.first().timeMs
    val zoneOffset = remember(zone, t0) { SpeedChart.zoneOffsetMs(zone, t0) }
    val yMax = remember(samples, limits) { SpeedChart.speedCeiling(samples, limits) }
    // Подписи станций (ellipsis до 110 dp) измеряем один раз на набор остановок.
    val labelLayouts: List<TextLayoutResult?> = remember(stops, density) {
        val maxW = with(density) { 110.dp.roundToPx() }
        stops.map { st ->
            st.name?.takeIf { it.isNotBlank() }?.let {
                measurer.measure(it, stationStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = maxW))
            }
        }
    }
    val desc = "График скорости"
    Canvas(
        modifier = modifier
            .clipToBounds()
            .background(surface, RoundedCornerShape(16.dp))
            .semantics { contentDescription = desc }
            .pointerInput(Unit) {
                // Один жест на всё: касание у курсора (≤ 48 dp) - тянуть курсор вдоль графика; касание в другом месте -
                // тап выбирает точку, сдвиг листает окно; два пальца - масштаб и сдвиг окна.
                val dens = density.density
                val leftPx = 40f * dens
                val rightPx = 14f * dens
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    val plotW = size.width - leftPx - rightPx
                    val sel = selectedState.value
                    val cursorPx = if (sel != null && plotW > 0f) {
                        val s0 = samplesNow.value
                        val w = windowState.value
                        s0.getOrNull(sel)?.let { smp ->
                            val xv = SpeedChart.xOf(smp, axisNow.value, s0.first().timeMs)
                            leftPx + ((xv - w.start) / w.span.coerceAtLeast(1e-6) * plotW).toFloat()
                        }
                    } else null
                    var mode = if (cursorPx != null && abs(down.position.x - cursorPx) <= 48f * dens) 1 else 0 // 1 - курсор, 2 - окно
                    var moved = false
                    var lastCount = 1
                    var prevCentroid = down.position
                    var prevSpan = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            if (!moved) onTapState.value(down.position.x)
                            break
                        }
                        val centroid = androidx.compose.ui.geometry.Offset(
                            pressed.map { it.position.x }.average().toFloat(),
                            pressed.map { it.position.y }.average().toFloat(),
                        )
                        val span = if (pressed.size >= 2) {
                            hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y)
                        } else 0f
                        if (pressed.size != lastCount) {
                            // Число пальцев изменилось: без скачка окна.
                            lastCount = pressed.size
                            prevCentroid = centroid
                            prevSpan = span
                            continue
                        }
                        if (pressed.size >= 2) {
                            mode = 2
                            moved = true
                            val zoom = if (prevSpan > 0f && span > 0f) span / prevSpan else 1f
                            onTransformState.value(centroid.x, centroid.x - prevCentroid.x, zoom)
                            prevCentroid = centroid
                            prevSpan = span
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                            continue
                        }
                        val c = pressed[0]
                        if (mode == 1) {
                            if (!c.positionChanged()) continue
                            moved = true
                            onTapState.value(c.position.x)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                            continue
                        }
                        if (mode == 0 && (abs(c.position.x - down.position.x) > slop || abs(c.position.y - down.position.y) > slop)) {
                            mode = 2
                            moved = true
                            prevCentroid = c.position
                        }
                        if (mode == 2) {
                            onTransformState.value(c.position.x, c.position.x - prevCentroid.x, 1f)
                            prevCentroid = c.position
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                }
            },
    ) {
        val d = density.density
        val left = 40f * d
        val right = 14f * d
        val top = 34f * d
        val bottom = 22f * d
        val plotW = size.width - left - right
        val plotH = size.height - top - bottom
        if (plotW <= 10f || plotH <= 10f) return@Canvas
        onLayout(left, plotW)
        val span = window.span.coerceAtLeast(1e-6)
        fun px(x: Double) = left + ((x - window.start) / span * plotW).toFloat()
        fun py(v: Double) = top + plotH - (v / yMax * plotH).toFloat()

        // Сетка и подписи скорости.
        val yStep = if (yMax <= 120) 20.0 else 40.0
        var v = 0.0
        while (v <= yMax + 1e-6) {
            val y = py(v)
            drawLine(gridColor, Offset(left, y), Offset(left + plotW, y), strokeWidth = 1f)
            val tl = measurer.measure(v.toInt().toString(), axisStyle)
            drawText(tl, topLeft = Offset(left - 6f * d - tl.size.width, y - tl.size.height / 2f))
            v += yStep
        }
        val ul = measurer.measure("км/ч", axisStyle)
        drawText(ul, topLeft = Offset(2f * d, top - ul.size.height - 6f * d))

        // Подписи оси X.
        val maxTicks = (plotW / (64f * d)).toInt().coerceAtLeast(2)
        val ticks: List<Pair<Double, String>> = if (axis == ChartAxis.PATH) {
            val fromStart = SpeedChart.niceTicks(window.start / 1000.0, window.end / 1000.0, maxTicks).map { km ->
                (km * 1000.0) to (if (km == km.toLong().toDouble()) km.toLong().toString() else "%.1f".format(java.util.Locale("ru"), km))
            }
            // Жд-километры по карте участка (если определены во всех подписях), иначе км от начала записи.
            val rail = railKmAtDist?.let { f ->
                fromStart.map { (x, _) -> f(x)?.let { x to "%.1f".format(java.util.Locale("ru"), it) } }
            }
            if (rail != null && rail.isNotEmpty() && rail.all { it != null }) rail.filterNotNull() else fromStart
        } else {
            SpeedChart.timeTicks(t0, window.start, window.end, maxTicks, zoneOffset).map { ms ->
                ms to TrackAnalysis.clock(t0 + ms.toLong(), zone)
            }
        }
        ticks.forEach { (x, label) ->
            val xx = px(x)
            drawLine(gridColor, Offset(xx, top), Offset(xx, top + plotH), strokeWidth = 1f)
            val tl = measurer.measure(label, axisStyle)
            val tx = (xx - tl.size.width / 2f).coerceIn(left - 8f * d, size.width - tl.size.width.toFloat())
            drawText(tl, topLeft = Offset(tx, top + plotH + 4f * d))
        }
        val unit = measurer.measure(if (axis == ChartAxis.PATH) "км" else "", axisStyle)
        if (axis == ChartAxis.PATH) drawText(unit, topLeft = Offset(2f * d, top + plotH + 4f * d))

        // Остановки: на оси времени — полоса стоянки, на обеих — вертикальная линия.
        val inView = stops.indices.filter { stops[it].xEnd >= window.start && stops[it].x <= window.end }
        inView.forEach { i ->
            val st = stops[i]
            if (st.xEnd > st.x) {
                val a = px(st.x).coerceIn(left, left + plotW)
                val b = px(st.xEnd).coerceIn(left, left + plotW)
                drawRect(accent.copy(alpha = 0.18f), Offset(a, top), androidx.compose.ui.geometry.Size((b - a).coerceAtLeast(2f * d), plotH))
            }
            val xx = px(st.x)
            if (xx in left..(left + plotW)) {
                drawLine(
                    accent.copy(alpha = 0.7f), Offset(xx, top - 6f * d), Offset(xx, top + plotH),
                    strokeWidth = 1.5f * d, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * d, 4f * d)),
                )
            }
        }

        // Линия скорости: цвет сегмента по шкале карты; светлая/тёмная «обводка» цвета текста даёт контраст в обеих темах.
        val cols = plotW.toInt().coerceAtLeast(2)
        val vis = SpeedChart.visible(samples, axis, window, cols)
        // «Нет данных» (потеря сигнала/записи, разрыв > 90 с, SCREEN_SPECS §6.9): штриховая полоса, линия скорости рвётся.
        val noData = (1 until samples.size).filter { samples[it].timeMs - samples[it - 1].timeMs > TrackAnalysis.DATA_GAP_MS }
        clipRect(left, top - 1f, left + plotW, top + plotH + 1f) {
            for (k in noData) {
                val x1 = px(SpeedChart.xOf(samples[k - 1], axis, t0))
                val x2 = px(SpeedChart.xOf(samples[k], axis, t0))
                val w = (x2 - x1).coerceAtLeast(3f * d)
                drawRect(textColor.copy(alpha = 0.08f), Offset(x1, top), androidx.compose.ui.geometry.Size(w, plotH))
                drawLine(
                    textColor.copy(alpha = 0.45f), Offset(x1, top + plotH / 2f), Offset(x1 + w, top + plotH / 2f),
                    strokeWidth = 1.5f * d, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * d, 4f * d)),
                )
            }
        }
        clipRect(left, top - 1.5f * d, left + plotW, top + plotH + 1.5f * d) {
            for (pass in 0..1) {
                for (i in 1 until vis.size) {
                    val a = vis[i - 1]
                    val b = vis[i]
                    if (b.timeMs - a.timeMs > TrackAnalysis.GAP_MS) continue
                    if (noData.any { samples[it].timeMs > a.timeMs && samples[it - 1].timeMs < b.timeMs }) continue
                    val sa = a.speedKmh ?: continue
                    val sb = b.speedKmh ?: continue
                    val p1 = Offset(px(SpeedChart.xOf(a, axis, t0)), py(sa))
                    val p2 = Offset(px(SpeedChart.xOf(b, axis, t0)), py(sb))
                    if (pass == 0) {
                        drawLine(textColor.copy(alpha = 0.35f), p1, p2, strokeWidth = 3f * d, cap = StrokeCap.Round)
                    } else {
                        drawLine(Color(0xFF000000 or SpeedScale.rgb((sa + sb) / 2, profile, dark).toLong()), p1, p2, strokeWidth = 1.75f * d, cap = StrokeCap.Round)
                    }
                }
            }
            drawChartSpeedLimits(limits, axis, window, dark, ::px, ::py)
        }

        // Подписи станций в верхней полосе: показываются только те, что помещаются (LabelPlacer).
        val dotR = 3f * d
        val dotY = top - 24f * d
        val items = inView.map { i ->
            val lay = labelLayouts.getOrNull(i)
            MapLabelItem(
                px(stops[i].x).toDouble(), dotY.toDouble(),
                labelW = lay?.size?.width?.toDouble() ?: 0.0, labelH = lay?.size?.height?.toDouble() ?: 0.0,
                dotRadius = dotR.toDouble(), priority = if (lay != null) 0 else 1,
            )
        }
        val shown = LabelPlacer.visible(items)
        inView.forEachIndexed { k, i ->
            val xx = px(stops[i].x)
            drawCircle(accent, dotR, Offset(xx, dotY))
            if (k in shown) {
                val lay = labelLayouts[i] ?: return@forEachIndexed
                val tx = (xx - lay.size.width / 2f).coerceIn(2f * d, size.width - lay.size.width - 2f * d)
                drawText(lay, topLeft = Offset(tx, dotY + dotR + 3f * d))
            }
        }

        // Курсор выбранной точки.
        if (selectedIdx != null) {
            val s = samples[selectedIdx]
            val xx = px(SpeedChart.xOf(s, axis, t0))
            if (xx in left..(left + plotW)) {
                drawLine(textColor, Offset(xx, top), Offset(xx, top + plotH), strokeWidth = 1.5f * d)
                s.speedKmh?.let { sp ->
                    val c = Offset(xx, py(sp))
                    drawCircle(surface, 6.5f * d, c)
                    drawCircle(Color(0xFF000000 or SpeedScale.rgb(sp, profile, dark).toLong()), 4.5f * d, c)
                    drawCircle(textColor, 6.5f * d, c, style = Stroke(width = 1.5f * d))
                }
            }
        }
    }
}

private fun chartSpeedLimitColor(dark: Boolean): Color = if (dark) Color(0xFFC4B5FD) else Color(0xFF6D28D9)

internal fun DrawScope.drawChartSpeedLimits(
    limits: List<ChartSpeedLimit>,
    axis: ChartAxis,
    window: ChartWindow,
    dark: Boolean,
    px: (Double) -> Float,
    py: (Double) -> Float,
) {
    val color = chartSpeedLimitColor(dark)
    for (limit in limits) {
        val range = limit.onAxis(axis) ?: continue
        val start = maxOf(range.start, window.start)
        val end = minOf(range.end, window.end)
        if (start >= end) continue
        val y = py(limit.speedKmh.toDouble())
        drawLine(color, Offset(px(start), y), Offset(px(end), y), strokeWidth = 1.5.dp.toPx())
    }
}

/** Легенда цвета скорости: маленькие цветные метки с порогами (км/ч) по той же шкале, что линия графика и карта. */
@Composable
private fun SpeedLegend(profile: SpeedProfile, dark: Boolean, showStopBand: Boolean, showLimits: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SpeedScale.legend(profile).forEach { (band, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .size(width = 14.dp, height = 8.dp)
                        .background(Color(0xFF000000 or SpeedScale.rgb(band, dark).toLong()), RoundedCornerShape(3.dp)),
                )
                Text(label, style = Pst.mono.copy(fontSize = 10.sp), color = Pst.textMuted, maxLines = 1)
            }
        }
        Text("км/ч", style = Pst.mono.copy(fontSize = 10.sp), color = Pst.textFaint, maxLines = 1)
        if (showStopBand) {
            // Голубая полоса на оси «Время»: стоянка станции от прибытия до отправления.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(width = 14.dp, height = 8.dp).background(Pst.accent.copy(alpha = 0.18f), RoundedCornerShape(3.dp)))
                Text("стоянка", style = Pst.mono.copy(fontSize = 10.sp), color = Pst.textMuted, maxLines = 1)
            }
        }
        if (showLimits) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(width = 14.dp, height = 1.5.dp).background(chartSpeedLimitColor(dark)))
                Text("ДУ-61", style = Pst.mono.copy(fontSize = 10.sp), color = Pst.textMuted, maxLines = 1)
            }
        }
    }
}

internal fun android.content.Context.findActivity(): Activity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
private fun CursorCard(
    samples: List<SpeedSample>,
    idx: Int?,
    railKm: Double?,
    zone: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (idx != null) {
            val s = samples[idx]
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                Text(
                    TrackAnalysis.clock(s.timeMs, zone, seconds = true),
                    style = Pst.mono.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = Pst.text,
                )
                Text(
                    s.speedKmh?.let { "${it.toInt()} км/ч" } ?: "скорость неизвестна",
                    style = Pst.mono.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Pst.text,
                )
                Text(
                    railKm?.takeIf { it.isFinite() }?.let { KmMarks.position(it).textToPicket() } ?: "Километраж неизвестен",
                    style = Pst.mono.copy(fontSize = 14.sp), color = Pst.textMuted,
                )
            }
        } else {
            val last = samples.last()
            val maxV = samples.maxOfOrNull { it.speedKmh ?: 0.0 } ?: 0.0
            Text(
                "Коснитесь графика, чтобы увидеть значения",
                style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted,
            )
            Text(
                "Путь ${pstKm(last.distM / 1000.0)} · ${durationText(last.timeMs - samples.first().timeMs)} · макс. ${maxV.toInt()} км/ч",
                style = Pst.mono.copy(fontSize = 13.sp), color = Pst.text,
            )
        }
    }
}

private fun durationText(ms: Long): String {
    val m = (ms / 60_000L).toInt()
    return if (m >= 60) "${m / 60} ч ${m % 60} м" else "$m м"
}

@Composable
private fun ChartButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = if (description == "Показать весь путь") 52.dp else 44.dp, height = 44.dp)
            .shadow(3.dp, RoundedCornerShape(14.dp))
            .background(Pst.surface, RoundedCornerShape(14.dp))
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Иконка «к краю»: вертикальная черта и шеврон (влево - «В начало», вправо - «В конец»). */
@Composable
private fun EdgeIcon(toEnd: Boolean) {
    val c = Pst.text
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val sw = 2.2f * density
        val dir = if (toEnd) 1f else -1f
        val barX = w / 2 + dir * w * 0.3f
        drawLine(c, Offset(barX, h * 0.2f), Offset(barX, h * 0.8f), strokeWidth = sw, cap = StrokeCap.Round)
        val tipX = w / 2 + dir * w * 0.15f
        val backX = tipX - dir * w * 0.3f
        drawLine(c, Offset(backX, h * 0.25f), Offset(tipX, h / 2), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(c, Offset(backX, h * 0.75f), Offset(tipX, h / 2), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
private fun AxisToggle(axis: ChartAxis, onChange: (ChartAxis) -> Unit) {
    Row(
        modifier = Modifier
            .height(44.dp)
            .background(Pst.bgSubtle, RoundedCornerShape(14.dp))
            .padding(3.dp),
    ) {
        listOf(ChartAxis.PATH to "Путь", ChartAxis.TIME to "Время").forEach { (a, label) ->
            val sel = a == axis
            Box(
                modifier = Modifier
                    .width(76.dp)
                    .height(38.dp)
                    .background(if (sel) Pst.accent else Color.Transparent, RoundedCornerShape(11.dp))
                    .clickable(onClickLabel = "Ось X: $label") { onChange(a) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    color = if (sel) Pst.onAccent else Pst.text,
                )
            }
        }
    }
}

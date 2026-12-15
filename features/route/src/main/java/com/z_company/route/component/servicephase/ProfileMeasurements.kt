package com.z_company.route.component.servicephase

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
internal fun ProfileMeasurementButtons(
    model: ProfileModel,
    showDistance: Boolean,
    showStopwatch: Boolean,
    onToggleDistance: () -> Unit,
    onToggleStopwatch: () -> Unit,
    showTarget: Boolean = false,
    targetActive: Boolean = false,
    targetSet: Boolean = false,
    onToggleTarget: () -> Unit = {},
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MeasurementToggle(PstIcons.Ruler, "Замер расстояния", showDistance, model.measuring, onToggleDistance)
        MeasurementToggle(PstIcons.Clock, "Секундомер", showStopwatch, model.stopwatchRunning, onToggleStopwatch)
        // Цель прибытия (15.12.2026): мишень - чтобы не пересекаться с уточнением локации; точка - цель задана.
        if (showTarget) {
            MeasurementToggle(PstIcons.Target, "Цель", targetActive, targetSet, onToggleTarget)
        }
    }
}

@Composable
private fun MeasurementToggle(
    icon: ImageVector,
    description: String,
    shown: Boolean,
    running: Boolean,
    onClick: () -> Unit,
) {
    ProfileFooterButton(
        active = shown,
        onClickLabel = if (shown) "Скрыть панель" else "Показать панель",
        onClick = onClick,
        modifier = Modifier.semantics {
            stateDescription = if (running) "Замер идёт" else if (shown) "Панель открыта" else "Панель скрыта"
        },
    ) { ink ->
        PstIcon(icon, 22.dp, ink, description = description)
        if (running) {
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(6.dp)
                .background(if (shown) Pst.onAccent else Pst.accent, CircleShape))
        }
    }
}

@Composable
internal fun ProfileFooterButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClickLabel: String? = null,
    content: @Composable BoxScope.(Color) -> Unit,
) {
    Box(
        modifier = modifier.size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) Pst.accent else Pst.bgSubtle)
            .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content(if (active) Pst.onAccent else Pst.text)
    }
}

/** Геометрия ряда панелей инструментов профиля: панель цели встаёт в тот же ряд, числа знает и профиль. */
internal val MEASUREMENT_ROW_MAX_WIDTH = 480.dp
internal val MEASUREMENT_DISTANCE_WIDTH = 260.dp
internal val MEASUREMENT_STOPWATCH_WIDTH = 172.dp
internal val MEASUREMENT_GAP = 8.dp

/** Ширина ряда внутри горизонтальных отступов контейнера (12 + 12). */
internal val MEASUREMENT_ROW_WIDTH = MEASUREMENT_ROW_MAX_WIDTH - 24.dp

/** Минимальная ширина панели цели в общем ряду: теснее - панель уходит к правому краю экрана. */
internal val TARGET_MIN_ROW_WIDTH = 176.dp

@Composable
internal fun ProfileMeasurementPanels(
    model: ProfileModel,
    showDistance: Boolean,
    showStopwatch: Boolean,
    modifier: Modifier = Modifier,
) {
    val durationMs = 160
    val easing = LinearOutSlowInEasing
    val enter = slideInVertically(tween(durationMs, easing = easing)) { it } + fadeIn(tween(durationMs))
    val exit = slideOutVertically(tween(durationMs, easing = easing)) { it } + fadeOut(tween(durationMs))
    BoxWithConstraints(
        modifier.widthIn(max = MEASUREMENT_ROW_MAX_WIDTH).fillMaxWidth().clipToBounds()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
    ) {
        val gap = MEASUREMENT_GAP.coerceAtMost(maxWidth)
        val panelSpace = maxWidth - gap
        val distanceWidth = minOf(MEASUREMENT_DISTANCE_WIDTH, panelSpace * 0.6f)
        val stopwatchWidth = minOf(MEASUREMENT_STOPWATCH_WIDTH, panelSpace - distanceWidth)
        val stopwatchOffset by animateDpAsState(
            targetValue = if (showDistance) distanceWidth + gap else 0.dp,
            animationSpec = tween(durationMs, easing = easing),
            label = "stopwatch-offset",
        )
        AnimatedVisibility(
            showStopwatch,
            Modifier.align(Alignment.BottomStart)
                .offset { IntOffset(stopwatchOffset.roundToPx(), 0) }
                .width(stopwatchWidth),
            enter = enter, exit = exit,
        ) {
            StopwatchCard(model)
        }
        AnimatedVisibility(
            showDistance, Modifier.align(Alignment.BottomStart).width(distanceWidth),
            enter = enter, exit = exit,
        ) {
            DistanceMeasureCard(model)
        }
    }
}

/**
 * Всплывающая панель «Цель» нижнего ряда профиля пути (15.12.2026): без цели - «цели нет» и «Добавить цель»;
 * с целью - расчёт как на карте (те же данные) и «Сменить цель». Правка - общий экран «Цель» с картой.
 */
@Composable
internal fun ProfileTargetPanel(
    plan: com.z_company.domain.util.ArrivalPlanData?,
    distanceM: Double?,
    note: String?,
    nowMs: Long,
    zone: String,
    speedKmh: Double?,
    shownSpeedKmh: Double?,
    zones: List<com.z_company.domain.util.ArrivalPlan.SpeedZone>,
    zonesNote: String?,
    onAdd: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(max = 300.dp)
            .shadow(4.dp, RoundedCornerShape(14.dp))
            .background(Pst.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (plan == null) {
            Text("Цель не задана", style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
            Text(
                "Выберите станцию и время прибытия — расчёт появится здесь и на карте.",
                style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
            )
            PstButton("Добавить цель", onAdd, kind = PstButtonKind.FILLED, height = 38.dp, fontSize = 13)
        } else {
            ArrivalPlanBody(plan, distanceM, note, nowMs, zone, speedKmh, shownSpeedKmh, zones, zonesNote)
            PstButton("Сменить цель", onEdit, kind = PstButtonKind.TONAL, height = 38.dp, fontSize = 13)
        }
    }
}

@Composable
private fun MeasurementCard(content: @Composable ColumnScope.() -> Unit) {
    val height = 48.dp + with(LocalDensity.current) { 64.sp.toDp() }
    Surface(
        modifier = Modifier.fillMaxWidth().height(height),
        shape = RoundedCornerShape(14.dp),
        color = Pst.surface,
        border = BorderStroke(1.dp, Pst.border),
        shadowElevation = 2.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), content = content)
    }
}

@Composable
private fun DistanceMeasureCard(model: ProfileModel) {
    val metres = model.measuredM ?: 0.0
    val trainMetres = model.trainLengthKm?.times(1000)?.takeIf { it > 0 }
    val scaleMetres = trainMetres ?: maxOf(1000.0, ceil(metres / 1000) * 1000)
    val hintStyle = Pst.sans.copy(fontSize = 12.sp, lineHeight = 15.sp)
    val cleared = trainMetres != null && metres >= trainMetres
    MeasurementCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Расстояние", style = hintStyle, color = Pst.textMuted)
                Text(measureText(metres),
                    style = Pst.mono.copy(fontSize = 23.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold),
                    color = if (cleared) Pst.accent else Pst.text, maxLines = 1)
            }
            MeasurementAction(
                running = model.measuring,
                stopped = model.measureStopped && model.hasMeasure,
                onStart = model::startMeasure,
                onStop = model::stopMeasure,
                onReset = model::resetMeasure,
            )
        }
        DistanceScale((metres / scaleMetres).coerceIn(0.0, 1.0).toFloat(), if (cleared) Pst.success else Pst.accent)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0 м", style = hintStyle, color = Pst.textMuted)
            Text(if (trainMetres != null) "Поезд ${trainMetres.roundToInt()} м" else measureText(scaleMetres),
                style = hintStyle, color = Pst.textMuted)
        }
        if (model.measureApprox) Text("По прямой", style = hintStyle, color = Pst.textMuted)
    }
}

@Composable
private fun DistanceScale(progress: Float, fill: Color) {
    val track = Pst.border
    val tick = Pst.borderStrong
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val start = 1.dp.toPx()
        val end = size.width - start
        val y = size.height * 0.7f
        for (step in 0..4) {
            val x = start + (end - start) * step / 4
            drawLine(tick, Offset(x, if (step % 2 == 0) y * 0.4f else y * 0.7f), Offset(x, y), 1.dp.toPx())
        }
        drawLine(track, Offset(start, y), Offset(end, y), 2.dp.toPx())
        if (progress > 0f) drawLine(fill, Offset(start, y), Offset(start + (end - start) * progress, y), 3.dp.toPx())
    }
}

@Composable
private fun StopwatchCard(model: ProfileModel) {
    val startedAt = model.stopwatchStartMs
    val running = startedAt != null
    val stopped = model.stopwatchStopped
    var seconds by remember(model, startedAt, stopped) { mutableLongStateOf(model.stopwatchElapsedSeconds()) }
    LaunchedEffect(model, startedAt) {
        if (startedAt != null) model.stopwatchTicks(startedAt).collect { seconds = it }
    }
    MeasurementCard {
        Text("Секундомер", style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 15.sp), color = Pst.textMuted)
        Text(
            text = String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60),
            style = Pst.mono.copy(fontSize = 23.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold),
            color = Pst.text,
            maxLines = 1,
        )
        MeasurementAction(running, stopped, model::startStopwatch, model::stopStopwatch, model::resetStopwatch,
            modifier = Modifier.align(Alignment.End))
    }
}

@Composable
private fun MeasurementAction(
    running: Boolean,
    stopped: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PstButton(
        text = when {
            running -> "Стоп"
            stopped -> "Сброс"
            else -> "Старт"
        },
        onClick = when {
            running -> onStop
            stopped -> onReset
            else -> onStart
        },
        kind = if (running) PstButtonKind.FILLED else PstButtonKind.TONAL,
        height = 38.dp,
        fontSize = 13,
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = modifier,
    )
}

private fun measureText(metres: Double): String {
    if (metres < 1000) return "${metres.roundToInt()} м"
    val km = (metres / 1000 * 10).roundToInt() / 10.0
    return "${km.toString().replace('.', ',')} км"
}

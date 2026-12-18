package com.z_company.route.component.servicephase

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import android.content.pm.ActivityInfo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.z_company.domain.track.BrakeTestDirection
import com.z_company.domain.track.ElevationLine
import com.z_company.domain.track.KmGrid
import com.z_company.domain.track.ProfileWindow
import com.z_company.domain.track.SectionBrakeTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.LivePosition
import com.z_company.domain.track.LiveProfile
import com.z_company.domain.track.PermanentSpeedChange
import com.z_company.domain.track.PermanentSpeedCategory
import com.z_company.domain.track.PermanentSpeedRange
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.ResolvedWarning
import com.z_company.domain.track.RestrictionStatus
import com.z_company.domain.track.SignalTrack
import com.z_company.domain.track.TrackWarnings
import com.z_company.domain.track.WarningType
import com.z_company.domain.track.restrictionPlaceWithTrack
import com.z_company.route.component.AppAlertDialog
import com.z_company.route.ui.OfflineSectionDownloadDialogs
import com.z_company.route.viewmodel.OfflineSectionsViewModel
import com.z_company.route.viewmodel.OfflineStatus
import org.koin.androidx.compose.koinViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Профиль пути на карте поезда: полоса внизу карты и полноэкранный экран (SCREEN_SPECS §6.9, «Профиль пути»).
 * График — продольный профиль выбранного участка в направлении движения, маркер — живое положение поезда.
 */

/** Окно мини-профиля в полосе: позади 1 км, впереди 5 км. */
/** Окно полосы профиля: километров позади и впереди - его же берёт блок скорости на карте. */
internal const val STRIP_BEHIND_KM = 1.0
internal const val STRIP_AHEAD_KM = 5.0

/** Запас позади хвоста поезда: окно профиля всегда включает поезд целиком. */
private const val TRAIN_MARGIN_KM = 0.15

private fun fmt1(v: Double): String = ((v * 10).roundToInt() / 10.0).toString().replace('.', ',')

/** «↑ 4,0 ‰» (подъём в направлении движения), «↓ 2,5 ‰», «площадка». */
internal fun gradeText(live: LiveProfile, e: ProfileElement?): String? {
    e ?: return null
    if (e.noData) return "нет данных"
    val g = live.gradeInView(e)
    return when {
        abs(g) < 0.05 -> "площадка"
        g > 0 -> "↑ ${fmt1(g)} ‰"
        else -> "↓ ${fmt1(-g)} ‰"
    }
}

private const val DEVICE_REJECTED_TEXT = "Не удалось зарегистрировать защищённый ключ устройства, поэтому новые профили путей не загружаются. Ранее сохранённые участки доступны."
private const val RATE_LIMITED_TEXT = "Сервер временно ограничил загрузку профилей путей. Повторите через несколько минут."

private fun emptyText(model: ProfileModel): String = emptyBase(model)

@Composable
private fun ProfileLoginButton(onClick: () -> Unit) {
    PstButton(
        text = "Войти в аккаунт",
        onClick = onClick,
        kind = PstButtonKind.TONAL,
        height = 48.dp,
        fontSize = 14,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
    )
}


private fun emptyBase(model: ProfileModel): String = when (model.emptyReason) {
    ProfileEmpty.LOADING -> "Загружаем профили участков…"
    ProfileEmpty.LOAD_FAILED -> model.chooseError.orEmpty()
    ProfileEmpty.NO_LOCATION -> "Поиск спутников… Определяем местоположение."
    ProfileEmpty.NO_SECTIONS, ProfileEmpty.NO_NEARBY ->
        if (model.deviceRejected) DEVICE_REJECTED_TEXT
        else if (model.rateLimited) RATE_LIMITED_TEXT
        else if (model.emptyReason == ProfileEmpty.NO_SECTIONS) "Профили участков не загружены. Проверьте интернет — после загрузки профиль появится."
        else "Для этого места профиль пока не собран. Данные профиля собираются — скоро он появится."
    ProfileEmpty.NEED_LOGIN -> "Войдите, чтобы загрузить профиль пути."
    ProfileEmpty.OFF_RAILS -> "Вы находитесь вне путей."
    ProfileEmpty.CHOOSE_SECTION -> "На этом перегоне несколько участков. Выберите, какой показать."
    ProfileEmpty.NO_DATA -> "Для участка «${model.section?.name.orEmpty()}» данные профиля собираются. Скоро профиль появится."
    ProfileEmpty.TRACK_CHOICE -> when {
        model.trackChoiceView == null -> "Не удалось определить путь по местоположению."
        model.trackChoiceView?.choices?.isEmpty() == true -> "Укажите направление или выберите другой участок."
        else -> "Выберите путь, чтобы увидеть его профиль."
    }
    ProfileEmpty.TRACK_UNAVAILABLE -> if (model.inventoryView?.selected == null) "Выберите путь, чтобы увидеть его профиль." else "Профиль выбранного пути пока не собран. Выберите другой путь или дождитесь данных."
    null -> ""
}

/** Чипы веток за ближайшей развилкой («→ Колпино · 12 км») над лентой профиля; нажатие выбирает ветку. */
@Composable
internal fun BranchChipsRow(model: ProfileModel, modifier: Modifier = Modifier) {
    val chips = model.branchChips
    if (chips.isEmpty()) return
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEach { c ->
            val on = c.edgeId == model.selectedBranchId
            Text(
                "далее на ${c.title}",
                style = Pst.sans.copy(fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal),
                color = if (on) Pst.onAccent else Pst.text,
                modifier = Modifier
                    .background(if (on) Pst.accent else Pst.bgSubtle, RoundedCornerShape(12.dp))
                    .clickable { model.selectBranch(c.edgeId) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun AlternativeTrackChoices(model: ProfileModel, modifier: Modifier = Modifier, inPanel: Boolean = false) {
    val inventory = model.inventoryView
    if (inventory != null) {
        if (!inPanel && inventory.labels.size == 1 && inventory.selected != null) return
        val scope = rememberCoroutineScope()
        Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!inPanel) Text("Путь:", style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
            inventory.labels.forEach { label ->
                ProfileTrackChoiceChip(label, selected = label == inventory.selected, compact = !inPanel) {
                    scope.launch { model.chooseInventoryTrack(label) }
                }
            }
        }
        return
    }
    val view = model.trackChoiceView ?: return
    if (!inPanel && view.choices.size == 1 && view.selectedId != null && view.available) return
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val caption = when {
            !view.available && view.choices.isEmpty() -> "Укажите направление"
            !view.available -> "Профиль пути недоступен"
            view.choices.isEmpty() -> "Нет доступного пути"
            inPanel -> null
            else -> "Путь:"
        }
        caption?.let { Text(it, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted) }
        view.choices.forEach { choice ->
            ProfileTrackChoiceChip(choice.label, selected = choice.id == view.selectedId, compact = !inPanel) {
                model.chooseAlternativeTrack(choice.id)
            }
        }
    }
}

@Composable
private fun ProfileTrackChoiceChip(
    label: String,
    selected: Boolean,
    compact: Boolean = false,
    onClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val width = if (compact) Modifier.width(32.dp) else Modifier.widthIn(min = 36.dp)
    Box(
        modifier = width.height(32.dp).clip(RoundedCornerShape(9.dp))
            .background(if (selected) Pst.accent else Pst.bgSubtle)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = if (compact) 0.dp else 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Pst.sans.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = if (selected) Pst.onAccent else Pst.text)
    }
}

private fun PermanentSpeedCategory.displayLabel(): String = when (this) {
    PermanentSpeedCategory.FREIGHT -> "Грузовой груженый"
    PermanentSpeedCategory.FREIGHT_EMPTY -> "Грузовой порожний 18-100"
    PermanentSpeedCategory.PASSENGER -> "Пассажирский"
}

/** Скорость выбранного пути и категории с учётом ВУ-45. */
@Composable
private fun PermanentSpeedSign(model: ProfileModel, size: Dp, noDataTextWidth: Dp?) {
    val choices = model.permanentSpeedChoices
    if (choices.isEmpty() && noDataTextWidth == null) return
    var expanded by remember { mutableStateOf(false) }
    val speed = choices[model.permanentSpeedCategory]
    Box {
        val chooseCategory = if (choices.isEmpty()) Modifier else Modifier.clickable(
            onClickLabel = "Выбрать тип поезда",
        ) { expanded = true }
        if (speed == null && noDataTextWidth != null) {
            Box(Modifier.widthIn(max = noDataTextWidth).heightIn(min = 44.dp)
                .clip(RoundedCornerShape(8.dp)).then(chooseCategory).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center) {
                Text("нет данных", style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textFaint, textAlign = TextAlign.Center)
            }
        } else {
            Box(Modifier.size(size).clip(CircleShape).background(Color.White).border(3.dp, Color(0xFFD62828), CircleShape)
                .then(chooseCategory), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = speed?.toString() ?: "—",
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(220)) + slideInVertically(animationSpec = tween(220)) { it / 3 }) togetherWith
                            (fadeOut(animationSpec = tween(180)) + slideOutVertically(animationSpec = tween(180)) { -it / 3 })
                    },
                    label = "permanent-speed-value",
                ) { displayedSpeed ->
                    Text(displayedSpeed, color = Color.Black,
                        style = Pst.sans.copy(fontSize = if (size <= 34.dp) 11.sp else 16.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                }
            }
        }
        PstSelectionMenu("Тип поезда", expanded && choices.isNotEmpty(), onDismissRequest = { expanded = false }) {
            choices.forEach { (category, value) ->
                PstSelectionMenuItem(
                    label = category.displayLabel(),
                    detail = value?.let { "$it км/ч" } ?: "—",
                    selected = category == model.permanentSpeedCategory,
                    onClick = { model.choosePermanentSpeedCategory(category); expanded = false },
                )
            }
        }
    }
}

private data class UpcomingProfileSpeed(val axisKm: Double, val distanceKm: Double, val speedKmh: Int?, val temporary: Boolean = false)

private fun Pair<PermanentSpeedChange, Double>.toUpcomingSpeed() = UpcomingProfileSpeed(first.axisKm, second, first.after)

/** Когда впереди видна граница, текущий знак уменьшается и рядом появляется знак предстоящей скорости. */
@Composable
private fun SpeedSignsRow(model: ProfileModel, normalSize: Dp, shrunkSize: Dp, futureSignSize: Dp, showInlineDistance: Boolean,
                          upcoming: UpcomingProfileSpeed?, showNoDataText: Boolean = false) {
    if (!showNoDataText && model.live?.section?.permanentSpeeds.isNullOrEmpty()) return
    key(model.train?.certificateKey, model.certifiedSpeedKmh) {
        val mainSize by animateDpAsState(
            targetValue = if (upcoming != null) shrunkSize else normalSize,
            animationSpec = tween(220), label = "speed-sign-size",
        )
        val noDataTextWidth = if (showNoDataText) if (upcoming == null) 120.dp else 56.dp else null
        PermanentSpeedSign(model, mainSize, noDataTextWidth)
        androidx.compose.animation.AnimatedVisibility(
            visible = upcoming != null,
            enter = fadeIn(animationSpec = tween(220)) + scaleIn(initialScale = 0.5f, animationSpec = tween(220)),
            exit = fadeOut(animationSpec = tween(180)) + scaleOut(targetScale = 0.5f, animationSpec = tween(180)),
        ) {
            if (upcoming != null) {
                NextProfileSpeedSign(upcoming, showInlineDistance, futureSignSize)
            }
        }
    }
}

@Composable
private fun NextProfileSpeedSign(upcoming: UpcomingProfileSpeed, showInlineDistance: Boolean, signSize: Dp) {
    // Знак будущей скорости слегка мигает (два пульса), чтобы привлечь внимание к предстоящей смене.
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(upcoming.axisKm, upcoming.speedKmh, upcoming.temporary) {
        repeat(2) {
            pulse.snapTo(1f)
            pulse.animateTo(1.35f, tween(240))
            pulse.animateTo(1f, tween(240))
        }
    }
    val speed = upcoming.speedKmh
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (showInlineDistance) 4.dp else 8.dp)) {
        Text("→", style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted)
        Box(Modifier.size(signSize).graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }
            .background(if (upcoming.temporary) WarningYellow else Color.White, CircleShape)
            .border(3.dp, if (speed == null) Color.Gray else Color(0xFFD62828), CircleShape), contentAlignment = Alignment.Center) {
            Text(speed?.toString() ?: "—", color = if (speed == null) Color.Gray else Color.Black,
                style = Pst.sans.copy(fontSize = if (showInlineDistance) 10.sp else 16.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        if (showInlineDistance) {
            val distanceText = speedChangeDistance(upcoming.distanceKm)
            Text(if (speed == null) "нет данных через $distanceText" else "через $distanceText",
                style = Pst.sans.copy(fontSize = 10.sp), color = Pst.textMuted, maxLines = 1)
        }
    }
}

private fun speedChangeDistance(km: Double): String {
    val metres = (km * 1000).roundToInt()
    return if (metres < 1000) "$metres м" else "${fmt1(km)} км"
}

private fun nextSpeedOnProfile(model: ProfileModel, live: LiveProfile, window: ProfileWindow): UpcomingProfileSpeed? {
    val permanent = model.nextPermanentSpeedChange?.toUpcomingSpeed()
    val nearest = compareBy<UpcomingProfileSpeed> { it.distanceKm }.thenBy { it.speedKmh ?: Int.MAX_VALUE }
    val certificateLimit = model.certifiedSpeedKmh
    val temporary = model.position?.takeIf { it.locked && !it.offRoute }?.let { position ->
        val here = live.toView(position.kmAxis)
        model.activeWarnings.asSequence().mapNotNull { zone ->
            val speed = zone.warning.speedKmh?.takeIf { zone.warning.type == WarningType.SPEED && it > 0 } ?: return@mapNotNull null
            if (certificateLimit != null && speed >= certificateLimit) return@mapNotNull null
            val axisKm = if (live.reversed) zone.toKm else zone.fromKm
            val distance = live.toView(axisKm) - here
            if (distance > 1e-6 && zone.toKm > zone.fromKm) UpcomingProfileSpeed(axisKm, distance, speed, temporary = true)
            else null
        }.minWithOrNull(nearest)
    }
    return listOfNotNull(temporary, permanent).minWithOrNull(nearest)
        ?.takeIf { live.toView(it.axisKm) in window.fromX..window.toX }
}

@Composable
internal fun ProfileSpeedPanel(
    model: ProfileModel,
    speedKmh: Double?,
    window: ProfileWindow?,
    speedReady: Boolean,
    onSpeedHint: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Компактная копия блока для карты (16.12.2026): меньше масштаб, тень вместо рамки, без скролла и хинта. */
    compact: Boolean = false,
) {
    val live = model.live
    val upcoming = if (speedReady && window != null && live != null) nextSpeedOnProfile(model, live, window) else null
    val shape = RoundedCornerShape(16.dp)
    val labelStyle = Pst.sans.copy(fontSize = if (compact) 11.sp else 13.sp, lineHeight = if (compact) 13.sp else 16.sp)
    Column(
        modifier = modifier.width(if (compact) 118.dp else 156.dp)
            .then(
                if (compact) {
                    Modifier.shadow(4.dp, shape)
                } else {
                    Modifier.border(1.dp, Pst.border, shape)
                }
            )
            .background(Pst.surface, shape)
            .then(if (compact) Modifier else Modifier.verticalScroll(rememberScrollState()))
            .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .clickable(enabled = onSpeedHint != null && speedKmh != null, onClickLabel = "О скорости GPS", onClick = { onSpeedHint?.invoke() }),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Фактическая", style = labelStyle, color = Pst.textMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(speedKmh?.toInt()?.toString() ?: "—",
                    style = Pst.mono.copy(
                        fontSize = if (compact) 24.sp else 36.sp,
                        lineHeight = if (compact) 28.sp else 40.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = if (speedKmh == null) Pst.textMuted else Pst.text, maxLines = 1)
                Text("км/ч", style = labelStyle, color = Pst.textMuted, maxLines = 1)
            }
        }
        HorizontalDivider(color = Pst.border)
        Text("Допустимая", style = labelStyle, color = Pst.textMuted)
        if (!speedReady) {
            Text("Проверяем ВУ-45", style = labelStyle, color = Pst.textMuted)
            return@Column
        }
        Row(
            modifier = Modifier.heightIn(min = if (compact) 32.dp else 44.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpeedSignsRow(model,
                normalSize = if (compact) 32.dp else 44.dp,
                shrunkSize = if (compact) 26.dp else 36.dp,
                futureSignSize = if (compact) 32.dp else 44.dp,
                showInlineDistance = false, upcoming = upcoming, showNoDataText = true)
        }
        if (model.permanentSpeedKmh != null) {
            Text(
                model.permanentSpeedCategory.displayLabel(),
                style = Pst.sans.copy(fontSize = if (compact) 10.sp else 11.sp, lineHeight = 13.sp),
                color = Pst.textMuted,
                textAlign = TextAlign.Center,
            )
        }
        model.certifiedSpeedKmh?.let { limit ->
            Text("ВУ-45 · до $limit км/ч", style = labelStyle, color = Pst.textMuted, textAlign = TextAlign.Center)
        }
        if (upcoming != null) {
            HorizontalDivider(color = Pst.border)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("через", style = labelStyle, color = Pst.textMuted)
                Text(speedChangeDistance(upcoming.distanceKm),
                    style = Pst.mono.copy(
                        fontSize = if (compact) 13.sp else 18.sp,
                        lineHeight = if (compact) 16.sp else 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Pst.text, maxLines = 1)
            }
        }
    }
}

private val profileFadeWidth = 48.dp

private fun Modifier.fadeProfileEdges() = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val fade = profileFadeWidth.toPx().coerceAtMost(size.width / 3f)
    if (fade <= 0f) {
        onDrawWithContent { drawContent() }
    } else {
        val fadeFraction = fade / size.width
        val mask = Brush.horizontalGradient(
            0f to Color.Transparent, fadeFraction to Color.Black,
            1f - fadeFraction to Color.Black, 1f to Color.Transparent,
            startX = 0f, endX = size.width,
        )
        onDrawWithContent {
            drawContent()
            drawRect(mask, blendMode = BlendMode.DstIn)
        }
    }
}

internal data class ProfileSpeedSpan(val fromKm: Double, val toKm: Double, val speed: Int?)

/** На дорожке смежные интервалы одной скорости для выбранной категории образуют один отрезок. */
internal fun profileSpeedSpans(ranges: List<PermanentSpeedRange>, category: PermanentSpeedCategory): List<ProfileSpeedSpan> =
    buildList {
        for (range in ranges) {
            val speed = range.speed(category)
            val previous = lastOrNull()
            if (previous != null && previous.speed == speed && abs(previous.toKm - range.fromKm) <= 1e-9) {
                this[lastIndex] = previous.copy(toKm = range.toKm)
            } else {
                add(ProfileSpeedSpan(range.fromKm, range.toKm, speed))
            }
        }
    }

/** Отдельная дорожка-индикатор смены скорости над графиком. */
@Composable
private fun PermanentSpeedChangeStrip(model: ProfileModel, window: ProfileWindow, live: LiveProfile) {
    val ranges = model.permanentSpeedSeries
    if (ranges.isEmpty()) return
    val category = model.permanentSpeedCategory
    var spans by remember(ranges, category) { mutableStateOf<List<ProfileSpeedSpan>?>(null) }
    LaunchedEffect(ranges, category) {
        spans = withContext(Dispatchers.Default) {
            val onTrack = ranges.filter { it.fromKm.isFinite() && it.toKm.isFinite() && it.fromKm < it.toKm }
                .sortedBy { it.fromKm }
            profileSpeedSpans(onTrack, category)
        }
    }
    val shown = spans ?: emptyList()
    if (spans?.isEmpty() == true) return
    val current = model.permanentSpeedKmh
    val measurer = rememberTextMeasurer()
    val lineColor = Color(0xFFBEDDEB)
    val labelStyle = Pst.sans.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Pst.text.copy(alpha = 0.62f))
    Canvas(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp).fadeProfileEdges()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val span = (window.toX - window.fromX).coerceAtLeast(1e-6)
        fun px(km: Double) = ((live.toView(km) - window.fromX) / span * w).toFloat()
        val middle = h / 2f
        val drop = h * 0.3f
        fun level(value: Int?): Float = when {
            value == null || current == null || value == current -> middle
            value > current -> middle - drop
            else -> middle + drop
        }
        val stroke = 2.dp.toPx()
        val labelInset = 6.dp.toPx()
        val labelGap = 5.dp.toPx()
        val fade = profileFadeWidth.toPx().coerceAtMost(w / 3f)
        shown.forEach { range ->
            val from = px(range.fromKm)
            val to = px(range.toKm)
            val left = minOf(from, to)
            val right = maxOf(from, to)
            if (right <= 0f || left >= w || right - left < 1f) return@forEach
            val y = level(range.speed)
            drawLine(lineColor, Offset(left.coerceAtLeast(0f), y), Offset(right.coerceAtMost(w), y),
                strokeWidth = stroke, cap = StrokeCap.Round)
            // Подпись следует за началом отрезка и исчезает, когда оно уходит за левый край.
            if (left <= 0f) return@forEach
            val label = measurer.measure(range.speed?.toString() ?: "—", labelStyle, maxLines = 1)
            val textX = left + labelInset
            if (textX >= w || textX + label.size.width > right) return@forEach
            val textY = if (y < middle - 1f) y + labelGap else y - label.size.height - labelGap
            drawText(label, topLeft = Offset(textX, textY.coerceIn(0f, (h - label.size.height).coerceAtLeast(0f))),
                alpha = (left / fade).coerceAtMost(1f))
        }
        for (i in 1 until shown.size) {
            val a = shown[i - 1]
            val b = shown[i]
            if (a.speed == null || b.speed == null || abs(a.toKm - b.fromKm) > 1e-9) continue
            val fromY = level(a.speed)
            val toY = level(b.speed)
            val x = px(b.fromKm)
            if (fromY != toY && x in 0f..w) {
                drawLine(lineColor, Offset(x, fromY), Offset(x, toY), strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}

/**
 * Полоса «Профиль пути»: слева над графиком километр и уклон, мини-профиль впереди по ходу; справа кнопки по вертикали:
 * «Развернуть на весь экран» вверху, «Скрыть» внизу. Нет данных - пояснение вместо графика.
 */
@Composable
internal fun ProfileStrip(
    model: ProfileModel,
    height: Dp,
    onHide: () -> Unit,
    onExpand: () -> Unit,
    speedReady: Boolean,
    modifier: Modifier = Modifier,
    /** На перегоне несколько участков, а плеча нет: нажатие на полосу открывает выбор участка; null - выбрать на этом экране нечем. */
    onChooseSection: (() -> Unit)? = null,
) {
    val openAccount = com.z_company.route.navigation.LocalOpenAccountProfile.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(Pst.surface)
            // Профиль открывает любое место блока (15.12.2026, по слову владельца), не только значок «развернуть»:
            // клики по местам без своих обработчиков (знаки скорости, поля, сообщения пустых состояний) падают сюда.
            .clickable(onClickLabel = "Профиль пути на весь экран") { onExpand() }
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val live = model.live
        val reason = model.emptyReason
        val stripWindow = live?.let { model.stripWindow(it, STRIP_BEHIND_KM + STRIP_AHEAD_KM) }
        val chooseSection = reason == ProfileEmpty.CHOOSE_SECTION && onChooseSection != null
        Column(
            Modifier.weight(1f).fillMaxHeight().padding(vertical = 6.dp)
                .clickable(
                    enabled = chooseSection || (reason == null && live != null) || model.partialLegCoverage.isNotEmpty(),
                    onClickLabel = if (chooseSection) "Выбрать участок" else "Профиль пути на весь экран",
                    onClick = { if (chooseSection) onChooseSection?.invoke() else onExpand() },
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            AlternativeTrackChoices(model)
            if (reason == null && live != null) {
                // Дальний участок: положение («вне путей») не показываем - смотрим данные участка с начала.
                val pos = if (model.farSectionView) null else model.position
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (pos?.offRoute == true) (if (model.offRails == true) "вне путей" else "вне участка") else pos?.kmText ?: "ПРОФИЛЬ ПУТИ",
                        style = Pst.mono.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = if (pos?.offRoute == true) Pst.danger else Pst.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    gradeText(live, pos?.element)?.let {
                        Text(it, style = Pst.mono.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = Pst.text, maxLines = 1)
                    }
                }
                ProfileChart(model, stripWindow ?: model.stripWindow(live, STRIP_BEHIND_KM + STRIP_AHEAD_KM), detailed = false, modifier = Modifier.weight(1f).fillMaxWidth())
            } else {
                Text("ПРОФИЛЬ ПУТИ", style = Pst.mono.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = Pst.textMuted)
                val message = when {
                    // Выбранное на карте плечо без участка в справочнике: профиль показать нечем,
                    // «Покрытие плеча по перегонам» тут ни о чём (16.12.2026, по фидбеку владельца).
                    model.legHoldView -> "У выбранного плеча нет участка в справочнике — профиль недоступен"
                    model.partialLegCoverage.isNotEmpty() -> "Покрытие плеча по перегонам"
                    chooseSection -> "На этом перегоне несколько участков. Нажмите, чтобы выбрать, какой показать."
                    else -> emptyText(model)
                }
                if (reason == ProfileEmpty.NEED_LOGIN && openAccount != null) {
                    ProfileLoginButton(openAccount)
                } else Text(message, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 15.sp), color = Pst.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = if (reason == ProfileEmpty.TRACK_UNAVAILABLE) Modifier.fillMaxWidth().background(Pst.bgSubtle, RoundedCornerShape(6.dp)).padding(4.dp) else Modifier)
            }
        }
        // Знаки допустимой скорости переехали с полосы в компактный блок скорости в правом верхнем углу карты (16.12.2026).
        StripButtons("Профиль пути на весь экран", onExpand, "Скрыть профиль пути", onHide, height)
    }
}

@Composable
private fun PartialLegCoverage(spans: List<com.z_company.repository.remote_rest.tracks.AdvisorCoveredSpan>) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (span in spans) {
            val profile = span.profile
            Column(
                Modifier.fillMaxWidth().background(Pst.bgSubtle, RoundedCornerShape(8.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("${span.fromStation} — ${span.toStation}", style = Pst.sans.copy(fontSize = 15.sp), color = Pst.text)
                if (profile == null || !profile.hasProfile || profile.lengthKm <= 0.0) {
                    val message = if (span.hasPublishedPath && profile == null) "Не удалось загрузить профиль"
                        else "Нет данных для этого места"
                    Text(message, style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted)
                } else {
                    val elevation = remember(profile) { ElevationLine.fromElements(profile.elements) }
                    val color = Pst.accent
                    Canvas(Modifier.fillMaxWidth().height(64.dp)) {
                        val heightRange = (elevation.maxHeight - elevation.minHeight).coerceAtLeast(1.0)
                        fun at(km: Double) = Offset(
                            (km / profile.lengthKm * size.width).toFloat(),
                            (size.height * (1.0 - (elevation.heightAt(km) - elevation.minHeight) / heightRange)).toFloat(),
                        )
                        for (element in profile.elements) {
                            if (!element.noData) drawLine(color, at(element.startKm), at(element.endKm), strokeWidth = 2.dp.toPx())
                        }
                    }
                }
            }
        }
    }
}

/** Минимальный и максимальный размер окна профиля при зуме, км. */
private const val MIN_SPAN_KM = 0.3

/** Жест на графике: [zoom] - множитель за шаг, [panFrac] - сдвиг пальцев в долях ширины, [centerFrac] - положение центра жеста. */
internal typealias ProfileTransform = (zoom: Float, panFrac: Float, centerFrac: Float) -> Unit

/**
 * График профиля в окне [window] (координаты вида, км). При [detailed] под ним — как на режимной карте: ряд уклонов
 * (клетка на элемент: диагональ вверх/вниз, уклон ‰ сверху, длина в метрах снизу, площадка — «0»), ряд кривых (только
 * если в данных есть радиусы) и линейка км и пикетов; пунктиром — столбы км. [onTransform] != null — щипок и сдвиг.
 */
@Composable
internal fun ProfileChart(
    model: ProfileModel,
    window: ProfileWindow,
    detailed: Boolean,
    modifier: Modifier = Modifier,
    onTransform: ProfileTransform? = null,
    onAddNote: ((Double) -> Unit)? = null,
    noteMarkers: List<ProfileNoteMarker> = emptyList(),
    onOpenNote: ((List<ProfileNote>) -> Unit)? = null,
) {
    val live = model.live ?: return
    val elements = live.section.elements
    var elevation by remember(elements) { mutableStateOf<ElevationLine?>(null) }
    LaunchedEffect(elements) {
        elevation = withContext(Dispatchers.Default) { ElevationLine.fromElements(elements) }
    }
    val line = elevation?.takeIf { it.points.size >= 2 } ?: return
    val pos = model.position
    val density = LocalDensity.current.density
    val ink = Pst.text
    val muted = Pst.textMuted
    val grid = Pst.border
    val accent = Pst.accent
    val labelStyle: TextStyle = Pst.mono.copy(fontSize = 10.sp, color = muted)
    val cellStyle: TextStyle = Pst.mono.copy(fontSize = 10.sp, color = ink)
    val kmStyle: TextStyle = Pst.mono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ink)
    val warningStyle: TextStyle = Pst.sans.copy(fontSize = if (detailed) 11.sp else 9.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1B1400))
    val stationStyle: TextStyle = Pst.sans.copy(fontSize = 10.sp, color = muted)
    val noDataStyle: TextStyle = Pst.sans.copy(fontSize = if (detailed) 12.sp else 10.sp, color = ink.copy(alpha = 0.7f))
    val referenceBackground = Pst.surface
    val section = live.section
    val marks = section.kmMarks
    // В авто показываем лицевые светофоры по ходу, при ручном выборе — выбранный литер.
    val signals = model.shownSignals
    val travelDir = model.travelAxisDir
    // Переезды с привязкой к пути показываются на своём литере (как светофоры), «все пути» - всегда;
    // направление движения не важно. Без светофоров на участке привязка не применяется.
    val visibleCrossings = remember(section.crossings, section.signals, model.signalTrack) {
        section.crossings.filter { it.visibleFor(model.signalTrack, section.signals.isNotEmpty()) }
    }
    val passengerTrain = model.isPassengerTrain
    val visibleBrakeTests = remember(section.brakeTests, travelDir, passengerTrain) {
        model.applicableBrakeTests(section).filter { b ->
            (travelDir > 0 && b.direction == BrakeTestDirection.FORWARD) ||
                (travelDir < 0 && b.direction == BrakeTestDirection.REVERSE)
        }
    }
    val manualReferenceTrack = model.manualReferenceTrack
    val visibleReferences = remember(section, travelDir, manualReferenceTrack) {
        section.referenceObjects.filter { it.isVisibleOn(section, travelDir, manualReferenceTrack) }
            .map { it to it.hasSurveyedGrade(section.elements, travelDir) }
    }
    var selectedBrakeTest by remember(section.id, section.axisHash, travelDir, passengerTrain) {
        mutableStateOf<SectionBrakeTest?>(null)
    }
    val currentBrakeTests by rememberUpdatedState(visibleBrakeTests)
    val currentLive by rememberUpdatedState(live)
    val currentBrakeTestClick by rememberUpdatedState<(SectionBrakeTest) -> Unit>({ selectedBrakeTest = it })
    val evenColor = accent
    val oddColor = Pst.cta
    val onEven = Pst.onAccent
    val onOdd = Pst.ctaInk
    val crossingSign = androidx.compose.ui.graphics.ImageBitmap.imageResource(com.z_company.route.R.drawable.level_crossing_sign)
    val signalStyle: TextStyle = Pst.mono.copy(fontSize = if (detailed) 10.sp else 8.sp, fontWeight = FontWeight.Bold)
    val brakeRed = Color(0xFFFF0000)
    val brakeSignTextStyle = Pst.sans.copy(fontSize = if (detailed) 10.sp else 7.sp, fontWeight = FontWeight.Bold, color = brakeRed)
    // Приписка под знаком места пробы («ПДМ и СДВ» — для путевых машин/СПС, по документу Горьк/75).
    val brakeCaptionStyle = Pst.sans.copy(fontSize = if (detailed) 8.sp else 7.sp, fontWeight = FontWeight.Medium, color = brakeRed)
    val hasCurves = remember(section) { section.elements.any { it.curveRadiusM > 0 } }
    // Лямбда меняется при каждой перерисовке: ключом жеста берём только «жесты включены», иначе жест рвётся посреди движения.
    val transform by rememberUpdatedState(onTransform)
    val gesture = if (onTransform != null) {
        Modifier.pointerInput(Unit) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                transform?.invoke(zoom, pan.x / size.width, centroid.x / size.width)
            }
        }
    } else Modifier
    // Обычное нажатие открывает знак или предупреждение, долгое ставит заметку на оси.
    val currentWindow by rememberUpdatedState(window)
    val addNote by rememberUpdatedState(onAddNote)
    val noteEnabled = onAddNote != null
    val tapZones = Modifier.pointerInput(noteEnabled) {
        var pressedWindow = currentWindow
        var pressedLive = currentLive
        detectTapGestures(
            onPress = {
                pressedWindow = currentWindow
                pressedLive = currentLive
            },
            onLongPress = if (noteEnabled) { point ->
                if (size.width > 0 && pressedLive.section === currentLive.section) {
                    val fraction = (point.x / size.width).coerceIn(0f, 1f)
                    val inView = pressedWindow.fromX + fraction * (pressedWindow.toX - pressedWindow.fromX)
                    addNote?.invoke(pressedLive.toAxis(inView).coerceIn(0.0, pressedLive.lengthKm))
                }
            } else null,
            onTap = tap@ { o ->
                if (size.width <= 0) return@tap
                val w = currentWindow
                val activeLive = currentLive
                val hitBrakeTest = currentBrakeTests.minByOrNull { b ->
                    val markerX = (activeLive.toView(b.km) - w.fromX) / (w.toX - w.fromX).coerceAtLeast(1e-6) * size.width
                    abs(markerX - o.x)
                }
                if (hitBrakeTest != null) {
                    val markerX = (activeLive.toView(hitBrakeTest.km) - w.fromX) / (w.toX - w.fromX).coerceAtLeast(1e-6) * size.width
                    if (abs(markerX - o.x) <= 28f * density) {
                        currentBrakeTestClick(hitBrakeTest)
                        return@tap
                    }
                }
                val x = w.fromX + o.x / size.width * (w.toX - w.fromX)
                model.activeWarnings.firstOrNull { r ->
                    val a = minOf(activeLive.toView(r.fromKm), activeLive.toView(r.toKm))
                    val b = max(activeLive.toView(r.fromKm), activeLive.toView(r.toKm))
                    x in a..max(b, a + 0.03)
                }?.let { model.editWarning(it.warning.id) }
            },
        )
    }
    val edgeFade = if (detailed) Modifier.fadeProfileEdges() else Modifier
    MapHudTypography {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val dp = density
        val topPad = if (detailed) 14f * dp else 4f * dp
        val gradeH = if (detailed) 44f * dp else 0f
        val curveH = if (detailed && hasCurves) 24f * dp else 0f
        val rulerH = if (detailed && marks.isNotEmpty()) 34f * dp else if (detailed) 16f * dp else 0f
        val plotH = h - topPad - gradeH - curveH - rulerH - 2f * dp
        if (w <= 20f || plotH <= 10f) return@BoxWithConstraints
        val span = (window.toX - window.fromX).coerceAtLeast(1e-6)
        fun px(x: Double) = ((x - window.fromX) / span * w).toFloat()
        val plotBottom = topPad + plotH
        val n = (w / (3f * dp)).toInt().coerceIn(20, 500)
        val xs = remember(window, n) { DoubleArray(n + 1) { window.fromX + span * it / n } }
        val hs = remember(xs, line, live) { DoubleArray(n + 1) { line.heightAt(live.toAxis(xs[it])) } }
        val lo = hs.min()
        val hi = hs.max()
        val range = max(hi - lo, 20.0)
        val mid = (hi + lo) / 2
        val yMin = mid - range * 0.6
        val yMax = mid + range * 0.6
        fun py(v: Double) = topPad + plotH - ((v - yMin) / (yMax - yMin) * plotH).toFloat()

        Canvas(Modifier.matchParentSize().then(gesture).then(tapZones).then(edgeFade)) {
            // Видимая часть оси (для сетки км в осевых координатах).
            val axA = minOf(live.toAxis(window.fromX), live.toAxis(window.toX))
            val axB = maxOf(live.toAxis(window.fromX), live.toAxis(window.toX))
            val cells = if (detailed && marks.isNotEmpty()) KmGrid.cells(marks, axA, axB) else emptyList()
            val ticks = if (detailed && marks.isNotEmpty()) KmGrid.ticks(marks, axA - 0.1, axB + 0.1) else emptyList()
            val pxPerPicket = w / span.toFloat() * 0.1f

            drawLine(grid, Offset(0f, topPad), Offset(w, topPad), strokeWidth = 1f)
            drawLine(grid, Offset(0f, plotBottom), Offset(w, plotBottom), strokeWidth = 1f)

            val dash = PathEffect.dashPathEffect(floatArrayOf(5f * dp, 5f * dp))
            val bottomOfRows = plotBottom + gradeH + curveH

            val fill = Path().apply {
                moveTo(px(xs[0]), plotBottom)
                for (i in 0..n) lineTo(px(xs[i]), py(hs[i]))
                lineTo(px(xs[n]), plotBottom)
                close()
            }
            drawPath(fill, accent.copy(alpha = 0.16f))
            val stroke = Path().apply {
                moveTo(px(xs[0]), py(hs[0]))
                for (i in 1..n) lineTo(px(xs[i]), py(hs[i]))
            }
            drawPath(stroke, ink, style = Stroke(width = 2f * dp, cap = StrokeCap.Round))

            // Зоны «нет данных»: серая полоса во всю высоту графика и подпись (профиль на этом месте неизвестен, данные собираются).
            val noDataColor = muted.copy(alpha = 0.22f)
            section.elements.filter { it.noData }.forEach { e ->
                val v0 = live.toView(if (live.reversed) e.endKm else e.startKm)
                val v1 = live.toView(if (live.reversed) e.startKm else e.endKm)
                if (v1 < window.fromX || v0 > window.toX) return@forEach
                val x0 = px(v0).coerceIn(0f, w)
                val x1 = px(v1).coerceIn(0f, w)
                if (x1 - x0 < 1f) return@forEach
                drawRect(noDataColor, Offset(x0, topPad), androidx.compose.ui.geometry.Size(x1 - x0, plotH))
                val caption = measurer.measure(
                    if (detailed) "Данные профиля собираются, скоро он появится" else "Данные собираются",
                    noDataStyle,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = (x1 - x0 - 8f * dp).toInt().coerceAtLeast(0)),
                )
                if (x1 - x0 > 60f * dp) drawText(caption, topLeft = Offset(x0 + 4f * dp, topPad + 4f * dp + (if (detailed) 14f * dp else 0f)))
            }

            // Границы км: от линейки вверх до линии профиля (поверх заливки, чтобы были видны).
            if (detailed) {
                ticks.filter { it.isPost }.forEach { t ->
                    val xx = px(live.toView(t.axisKm))
                    if (xx in 0f..w) {
                        val yTop = py(line.heightAt(t.axisKm))
                        drawLine(muted.copy(alpha = 0.7f), Offset(xx, yTop), Offset(xx, bottomOfRows), strokeWidth = 1f * dp, pathEffect = dash)
                    }
                }
            }

            if (detailed) {
                // Станции: подпись сверху, без наложений.
                var lastEnd = -1f
                model.stationsOnProfile(section).map { live.toView(it.km) to it.name }
                    .filter { it.first in window.fromX..window.toX }
                    .sortedBy { it.first }
                    .forEach { (x, name) ->
                        val xx = px(x)
                        drawLine(muted.copy(alpha = 0.5f), Offset(xx, topPad), Offset(xx, plotBottom), strokeWidth = 1f, pathEffect = dash)
                        val t = measurer.measure(name, stationStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val tx = (xx + 3f * dp).coerceAtMost(w - t.size.width).coerceAtLeast(0f)
                        if (tx > lastEnd) {
                            drawText(t, topLeft = Offset(tx, 0f))
                            lastEnd = tx + t.size.width + 4f * dp
                        }
                    }

                // Ряд уклонов: клетка на элемент; диагональ - подъём/спуск, сверху ‰, снизу длина в метрах.
                val rowTop = plotBottom
                val rowBottom = plotBottom + gradeH
                drawLine(grid, Offset(0f, rowBottom), Offset(w, rowBottom), strokeWidth = 1f)
                val curPos = pos?.takeIf { !it.offRoute }?.kmAxis
                // Линия ряда тоньше и светлее линии профиля; между соседними элементами - вертикальные соединения.
                val rowInk = ink.copy(alpha = 0.55f)
                val lineW = 1f * dp
                val y0 = rowTop + 15f * dp
                val y1 = rowBottom - 13f * dp
                val yMid = (y0 + y1) / 2
                data class Cell(val e: ProfileElement, val v0: Double, val v1: Double, val g: Double, val yStart: Float, val yEnd: Float)
                val visible = section.elements.mapNotNull { e ->
                    val v0 = live.toView(if (live.reversed) e.endKm else e.startKm)
                    val v1 = live.toView(if (live.reversed) e.startKm else e.endKm)
                    if (v1 < window.fromX || v0 > window.toX) return@mapNotNull null
                    val g = live.gradeInView(e)
                    val (ys, ye) = when {
                        g > 0.05 -> y1 to y0
                        g < -0.05 -> y0 to y1
                        else -> yMid to yMid
                    }
                    Cell(e, v0, v1, g, ys, ye)
                }.sortedBy { it.v0 }
                var prev: Cell? = null
                visible.forEach { c ->
                    val x0 = px(c.v0).coerceIn(-1f, w + 1f)
                    val x1 = px(c.v1).coerceIn(-1f, w + 1f)
                    val cw = x1 - x0
                    if (cw < 1.5f * dp) return@forEach
                    if (curPos != null && curPos >= c.e.startKm && curPos < c.e.endKm) {
                        drawRect(accent.copy(alpha = 0.14f), Offset(x0, rowTop), androidx.compose.ui.geometry.Size(cw, gradeH))
                    }
                    drawLine(grid, Offset(x0, rowTop), Offset(x0, rowBottom), strokeWidth = 1f)
                    if (c.e.noData) {
                        drawRect(noDataColor, Offset(x0, rowTop), androidx.compose.ui.geometry.Size(cw, gradeH))
                        prev = c
                        return@forEach
                    }
                    drawLine(rowInk, Offset(x0, c.yStart), Offset(x1, c.yEnd), strokeWidth = lineW)
                    prev?.let { p ->
                        // соединение с предыдущим элементом, если они стыкуются и уровни различаются
                        if (abs(p.v1 - c.v0) < 1e-6 && abs(p.yEnd - c.yStart) > 0.5f && x0 in 0f..w) {
                            drawLine(rowInk, Offset(x0, p.yEnd), Offset(x0, c.yStart), strokeWidth = lineW)
                        }
                    }
                    prev = c
                    val gv = abs(c.g)
                    val gText = if (gv < 0.05) "0" else fmt1(gv)
                    val tg = measurer.measure(gText, cellStyle)
                    if (cw >= tg.size.width + 4f * dp) {
                        drawText(tg, topLeft = Offset(((x0 + x1) / 2 - tg.size.width / 2f).coerceIn(x0 + 1f, max(x0 + 1f, x1 - tg.size.width - 1f)), rowTop + 1f * dp))
                    }
                    val lenM = ((c.e.endKm - c.e.startKm) * 1000).roundToInt()
                    val tl = measurer.measure(lenM.toString(), labelStyle)
                    if (cw >= tl.size.width + 4f * dp) {
                        drawText(tl, topLeft = Offset((x0 + x1) / 2 - tl.size.width / 2f, rowBottom - tl.size.height - 1f * dp))
                    }
                }

                // Ряд кривых: только если радиусы есть в данных.
                if (hasCurves) {
                    val cTop = rowBottom
                    val cMid = cTop + curveH * 0.7f
                    val cHigh = cTop + curveH * 0.25f
                    drawLine(grid, Offset(0f, cMid), Offset(w, cMid), strokeWidth = 1f)
                    section.elements.filter { it.curveRadiusM > 0 }.forEach { e ->
                        val v0 = live.toView(if (live.reversed) e.endKm else e.startKm)
                        val v1 = live.toView(if (live.reversed) e.startKm else e.endKm)
                        if (v1 < window.fromX || v0 > window.toX) return@forEach
                        val x0 = px(v0).coerceIn(0f, w)
                        val x1 = px(v1).coerceIn(0f, w)
                        drawLine(ink, Offset(x0, cMid), Offset(x0, cHigh), strokeWidth = 1.4f * dp)
                        drawLine(ink, Offset(x0, cHigh), Offset(x1, cHigh), strokeWidth = 1.4f * dp)
                        drawLine(ink, Offset(x1, cHigh), Offset(x1, cMid), strokeWidth = 1.4f * dp)
                        val tr = measurer.measure("R" + e.curveRadiusM.roundToInt(), labelStyle)
                        if (x1 - x0 >= tr.size.width + 2f * dp) drawText(tr, topLeft = Offset((x0 + x1) / 2 - tr.size.width / 2f, cMid + 1f * dp))
                    }
                }

                // Линейка: номер км по ячейкам и пикеты 1..10 с границами.
                val ry = bottomOfRows
                drawLine(grid, Offset(0f, ry), Offset(w, ry), strokeWidth = 1f)
                if (marks.isNotEmpty()) {
                    var runStart = 0
                    while (runStart < cells.size) {
                        var runEnd = runStart
                        while (runEnd + 1 < cells.size && cells[runEnd + 1].km == cells[runStart].km) runEnd++
                        val vA = live.toView(cells[runStart].fromAxisKm)
                        val vB = live.toView(cells[runEnd].toAxisKm)
                        val xA = px(minOf(vA, vB)).coerceIn(0f, w)
                        val xB = px(maxOf(vA, vB)).coerceIn(0f, w)
                        val tk = measurer.measure(cells[runStart].km.toString(), kmStyle)
                        if (xB - xA >= tk.size.width + 4f * dp) drawText(tk, topLeft = Offset((xA + xB) / 2 - tk.size.width / 2f, ry + 1f * dp))
                        runStart = runEnd + 1
                    }
                    val pkY = ry + 17f * dp
                    ticks.forEach { t ->
                        val xx = px(live.toView(t.axisKm))
                        if (xx in 0f..w) drawLine(muted, Offset(xx, pkY), Offset(xx, if (t.isPost) ry + rulerH else pkY + 6f * dp), strokeWidth = if (t.isPost) 1.5f else 1f)
                    }
                    if (pxPerPicket >= 15f * dp) {
                        cells.forEach { c ->
                            val vA = live.toView(c.fromAxisKm)
                            val vB = live.toView(c.toAxisKm)
                            val cx = (px(vA) + px(vB)) / 2
                            val t = measurer.measure(c.picket.toString(), labelStyle)
                            if (cx - t.size.width / 2f >= 0f && cx + t.size.width / 2f <= w) drawText(t, topLeft = Offset(cx - t.size.width / 2f, pkY + 5f * dp))
                        }
                    }
                }
            }

            // Значки на ножках вверху графика: светофоры (кружок с табличкой), переезды (дорожный знак «Железнодорожный
            // переезд без шлагбаума», section.crossings) и места торможения («НТ», section.brakeTests) - каждый на
            // тонком стебле вниз до линии профиля, как светофор. Литер Ч - акцентный, Н - тёмный; светофор, стоящий
            // к поезду спиной (неправильный путь), - контуром без заливки. Яруса два, тесные значки пропускаются.
            val chipH = (if (detailed) 15f else 12f) * dp
            val rad = (if (detailed) 8f else 5.5f) * dp
            val signH = (if (detailed) 26f else 18f) * dp
            val signW = signH * crossingSign.width / crossingSign.height
            val brakeSignSize = (if (detailed) 24f else 18f) * dp
            val levelH = maxOf(rad * 2f + 2f * dp + chipH, signH, brakeSignSize) + 4f * dp
            // Значки: (x, ширина, рисунок от верха своего яруса).
            val marks = ArrayList<Triple<Float, Float, (Float) -> Unit>>()
            signals.map { it to px(live.toView(it.km)) }
                .filter { it.second in (-20f * dp)..(w + 20f * dp) }
                .forEach { (sg, xx) ->
                    val back = sg.facing != 0 && sg.facing != travelDir
                    val even = sg.track == SignalTrack.EVEN
                    val color = if (even) evenColor else oddColor
                    val tl = measurer.measure(sg.title, signalStyle.copy(color = if (back) color else if (even) onEven else onOdd), maxLines = 1)
                    val cw = tl.size.width + 6f * dp
                    marks += Triple(xx, cw, { top ->
                        val plateTop = top + rad * 2f + 2f * dp
                        val lineY = py(line.heightAt(sg.km))
                        if (lineY > plateTop + chipH) drawLine(color.copy(alpha = 0.8f), Offset(xx, plateTop + chipH), Offset(xx, lineY), strokeWidth = 1f * dp)
                        val radius = androidx.compose.ui.geometry.CornerRadius(3f * dp, 3f * dp)
                        val chipSize = androidx.compose.ui.geometry.Size(cw, chipH)
                        val center = Offset(xx, top + rad)
                        if (back) {
                            drawCircle(color.copy(alpha = 0.12f), rad, center)
                            drawCircle(color, rad, center, style = Stroke(width = 1.2f * dp))
                            drawRoundRect(color.copy(alpha = 0.12f), Offset(xx - cw / 2, plateTop), chipSize, radius)
                            drawRoundRect(color, Offset(xx - cw / 2, plateTop), chipSize, radius, style = Stroke(width = 1.2f * dp))
                        } else {
                            drawCircle(color, rad, center)
                            drawRoundRect(color, Offset(xx - cw / 2, plateTop), chipSize, radius)
                        }
                        drawText(tl, topLeft = Offset(xx - cw / 2 + 3f * dp, plateTop + (chipH - tl.size.height) / 2f))
                    })
                }
            visibleCrossings.forEach { c ->
                val vx = live.toView(c.km)
                if (vx < window.fromX || vx > window.toX) return@forEach
                val xx = px(vx)
                marks += Triple(xx, signW, { top ->
                    val lineY = py(line.heightAt(c.km))
                    if (lineY > top + signH) drawLine(ink.copy(alpha = 0.6f), Offset(xx, top + signH), Offset(xx, lineY), strokeWidth = 1f * dp)
                    drawImage(
                        crossingSign,
                        dstOffset = androidx.compose.ui.unit.IntOffset((xx - signW / 2).roundToInt(), top.roundToInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(signW.roundToInt(), signH.roundToInt()),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                    )
                })
            }
            visibleBrakeTests.forEach { b ->
                val vx = live.toView(b.km)
                if (vx < window.fromX || vx > window.toX) return@forEach
                val xx = px(vx)
                marks += Triple(xx, brakeSignSize, { top ->
                    val lineY = py(line.heightAt(b.km))
                    val caption = b.label.trim()
                    val captionTl = if (caption.isEmpty()) null else measurer.measure(
                        caption, brakeCaptionStyle,
                        overflow = TextOverflow.Ellipsis, maxLines = 1,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = (brakeSignSize * 2.6f).roundToInt()),
                    )
                    val lineFrom = top + brakeSignSize + (captionTl?.size?.height?.toFloat() ?: 0f)
                    if (lineY > lineFrom) drawLine(brakeRed.copy(alpha = 0.8f), Offset(xx, lineFrom), Offset(xx, lineY), strokeWidth = 1f * dp)
                    val badge = androidx.compose.ui.geometry.Size(brakeSignSize, brakeSignSize)
                    val badgeTopLeft = Offset(xx - brakeSignSize / 2f, top)
                    drawRect(Color.White, badgeTopLeft, badge)
                    drawRect(brakeRed, badgeTopLeft, badge, style = Stroke(width = (if (detailed) 1.6f else 1.2f) * dp))
                    val tl = measurer.measure("НТ", brakeSignTextStyle, maxLines = 1)
                    drawText(tl, topLeft = Offset(xx - tl.size.width / 2f, top + (brakeSignSize - tl.size.height) / 2f))
                    captionTl?.let { drawText(it, topLeft = Offset(xx - it.size.width / 2f, top + brakeSignSize)) }
                })
            }
            val lastEnd = floatArrayOf(-1e9f, -1e9f)
            val occupied = List(2) { mutableListOf<ClosedFloatingPointRange<Float>>() }
            marks.sortedBy { it.first }.forEach { (xx, mw, drawMark) ->
                val left = xx - mw / 2
                val level = (0..1).firstOrNull { left > lastEnd[it] + 2f * dp } ?: return@forEach
                lastEnd[level] = left + mw
                occupied[level] += left..(left + mw)
                drawMark(topPad + 2f * dp + level * levelH)
            }

            // Справочные метки не вытесняют занятые места светофоров, переездов и НТ.
            visibleReferences.forEach { (reference, hasSurveyedGrade) ->
                val vx = live.toView(reference.km)
                if (vx !in window.fromX..window.toX) return@forEach
                val x = px(vx)
                val neutral = reference.kind == com.z_company.domain.track.SectionReferenceKind.NEUTRAL_SECTION
                val designation = reference.label?.takeUnless {
                    it.equals(reference.kind.title, ignoreCase = true) ||
                        neutral && (it.equals("НВ", ignoreCase = true) || it.equals("Нейтральная вставка", ignoreCase = true))
                }
                val title = if (neutral) designation else reference.kind.title + (designation?.let { " · $it" } ?: "")
                val label = title?.let {
                    measurer.measure(
                        it, signalStyle.copy(color = ink), overflow = TextOverflow.Ellipsis, maxLines = 1,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = (if (detailed) 112f else 84f).times(dp).roundToInt()),
                    )
                }
                val glyphSize = if (neutral) 17f * dp else 0f
                val labelLeftPad = if (neutral) glyphSize + 4f * dp else 5f * dp
                val width = if (neutral && label == null) glyphSize else labelLeftPad + (label?.size?.width ?: 0) + 5f * dp
                if (width > w) return@forEach
                // Keep the label visible at either edge without moving the rail-axis stem.
                val left = (x - (if (neutral) glyphSize else width) / 2f).coerceIn(0f, w - width)
                val right = left + width
                val level = occupied.indexOfFirst { row ->
                    row.none { left <= it.endInclusive + 3f * dp && it.start <= right + 3f * dp }
                }
                if (level < 0) return@forEach
                occupied[level] += left..right
                val top = topPad + 2f * dp + level * levelH
                val height = maxOf(chipH, (label?.size?.height ?: 0) + 4f * dp, glyphSize)
                if (neutral) {
                    // Same neutral-section glyph as in the regime-chart legend and iOS.
                    val signInk = Color(0xFF0084C4)
                    val iconTop = top + (height - glyphSize) / 2f
                    val u = glyphSize / 18f
                    fun point(gx: Float, gy: Float) = Offset(left + gx * u, iconTop + gy * u)
                    val diamond = Path().apply {
                        moveTo(point(9f, .9f).x, point(9f, .9f).y)
                        lineTo(point(17.1f, 9f).x, point(17.1f, 9f).y)
                        lineTo(point(9f, 17.1f).x, point(9f, 17.1f).y)
                        lineTo(point(.9f, 9f).x, point(.9f, 9f).y)
                        close()
                    }
                    drawPath(diamond, signInk)
                    drawPath(diamond, signInk, style = Stroke(width = 1.15f * u, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                    drawRect(Color.White, topLeft = point(5.5f, 6f), size = androidx.compose.ui.geometry.Size(2f * u, 2f * u))
                    drawRect(Color.White, topLeft = point(10.5f, 6f), size = androidx.compose.ui.geometry.Size(2f * u, 2f * u))
                    drawRect(Color.White, topLeft = point(5.4f, 10.1f), size = androidx.compose.ui.geometry.Size(7.2f * u, 2.2f * u))
                } else {
                    val corner = androidx.compose.ui.geometry.CornerRadius(4f * dp)
                    val chip = androidx.compose.ui.geometry.Size(width, height)
                    drawRoundRect(referenceBackground, Offset(left, top), chip, corner)
                    drawRoundRect(muted, Offset(left, top), chip, corner, style = Stroke(width = 1f * dp))
                }
                label?.let { drawText(it, topLeft = Offset(left + labelLeftPad, top + (height - it.size.height) / 2f)) }
                if (hasSurveyedGrade) {
                    val lineY = py(line.heightAt(reference.km))
                    if (lineY > top + height) drawLine(muted, Offset(x, top + height), Offset(x, lineY), strokeWidth = 1f * dp)
                }
            }

            // Предупреждения ДУ-61 — стиль iOS (17.12.2026, по слову владельца: «высокую, выше элементов и в таком
            // же стиле — границы обе тёмно-жёлтым цветом»): жёлтая колонка на всю высоту графика рисуется ПОВЕРХ
            // элементов (светофоры, знаки, подписи станций видны сквозь полупрозрачную заливку), обе границы -
            // тёмно-жёлтые. Подпись - карточка по центру видимой части зоны, может быть шире самой зоны.
            model.activeWarnings.forEach { r ->
                val a = max(minOf(live.toView(r.fromKm), live.toView(r.toKm)), window.fromX)
                val b = minOf(max(live.toView(r.fromKm), live.toView(r.toKm)), window.toX)
                if (b <= a) return@forEach
                val x1 = px(a)
                val x2 = max(px(b), x1 + 3f * dp)
                drawRect(WarningYellow.copy(alpha = 0.26f), Offset(x1, topPad), androidx.compose.ui.geometry.Size(x2 - x1, bottomOfRows - topPad))
                drawLine(WarningYellowDark, Offset(x1, topPad), Offset(x1, bottomOfRows), strokeWidth = 1.2f * dp)
                drawLine(WarningYellowDark, Offset(x2, topPad), Offset(x2, bottomOfRows), strokeWidth = 1.2f * dp)
                val tl = measurer.measure(
                    r.warning.chartLabel, warningStyle, overflow = TextOverflow.Ellipsis, maxLines = 1,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = (140f * dp).toInt()),
                )
                val padX = 5f * dp
                val padY = 2f * dp
                val pointer = 4f * dp
                val cw = tl.size.width + padX * 2
                val ch = tl.size.height + padY * 2
                val plotL = px(window.fromX)
                val plotR = px(window.toX)
                val cl = ((x1 + x2) / 2f - cw / 2f).coerceIn(plotL, max(plotL, plotR - cw))
                val ct = topPad + 2f * dp
                val card = Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(cl, ct, cl + cw, ct + ch, androidx.compose.ui.geometry.CornerRadius(5f * dp)))
                    val mid = ((x1 + x2) / 2f).coerceIn(cl + 6f * dp, cl + cw - 6f * dp)
                    moveTo(mid - pointer, ct + ch - 0.5f)
                    lineTo(mid, ct + ch + pointer)
                    lineTo(mid + pointer, ct + ch - 0.5f)
                    close()
                }
                drawPath(card, Color.White)
                drawPath(card, WarningYellowDark, style = Stroke(width = 1.5f * dp))
                drawText(tl, topLeft = Offset(cl + padX, ct + padY))
            }

            // Линия поезда: от головы (положение) назад по ходу на длину поезда, вдоль линии профиля.
            val trainKm = model.trainLengthKm
            if (pos != null && trainKm != null && !pos.offRoute) {
                val head = live.toView(pos.kmAxis)
                val flip = model.trainFlipped
                val tail = if (flip) (head + trainKm).coerceAtMost(live.lengthKm) else (head - trainKm).coerceAtLeast(0.0)
                val a = max(minOf(tail, head), window.fromX)
                val b = minOf(max(tail, head), window.toX)
                if (b > a) {
                    val steps = max(2, ((b - a) / span * w / (2f * dp)).toInt())
                    val trainPath = Path().apply {
                        for (i in 0..steps) {
                            val x = a + (b - a) * i / steps
                            val xx = px(x)
                            val yy = py(line.heightAt(live.toAxis(x)))
                            if (i == 0) moveTo(xx, yy) else lineTo(xx, yy)
                        }
                    }
                    val trainColor = if (pos.locked) accent else muted
                    drawPath(trainPath, trainColor, style = Stroke(width = (if (detailed) 6f else 5f) * dp, cap = StrokeCap.Round))
                    // Хвост: вертикаль от линии профиля вниз до километровой разметки (вверх линию не продолжаем).
                    if (tail >= window.fromX && tail <= window.toX) {
                        val tx = px(tail)
                        drawLine(trainColor, Offset(tx, py(line.heightAt(live.toAxis(tail)))), Offset(tx, bottomOfRows), strokeWidth = 2f * dp)
                    }
                }
            }

            // Начало замера расстояния: пунктирная вертикаль на всю высоту графика.
            model.measureStartAxisKm?.let { ax ->
                val mx = live.toView(ax)
                if (mx in window.fromX..window.toX) {
                    val xx = px(mx)
                    drawLine(ink, Offset(xx, topPad), Offset(xx, bottomOfRows), strokeWidth = 1.5f * dp, pathEffect = dash)
                }
            }

            // Живой маркер.
            if (pos != null) {
                val vx = live.toView(pos.kmAxis)
                if (vx in window.fromX..window.toX) {
                    val xx = px(vx)
                    val yy = py(line.heightAt(pos.kmAxis))
                    val c = if (pos.offRoute || !pos.locked) muted else accent
                    drawLine(c, Offset(xx, yy), Offset(xx, bottomOfRows), strokeWidth = 2f * dp)
                    drawCircle(c, radius = 5f * dp, center = Offset(xx, yy))
                    // Голова поезда: стрелка по ходу (вид всегда повёрнут так, что поезд идёт вправо).
                    val arrow = Path().apply {
                        moveTo(xx + 7f * dp, yy - 4f * dp)
                        lineTo(xx + 13f * dp, yy)
                        lineTo(xx + 7f * dp, yy + 4f * dp)
                        close()
                    }
                    drawPath(arrow, c)
                }
            }
        }
        if (onOpenNote != null && noteMarkers.isNotEmpty()) {
            val anchors = noteMarkers.mapNotNull { marker ->
                val viewKm = live.toView(marker.axisKm).takeIf { it in window.fromX..window.toX } ?: return@mapNotNull null
                val sample = ((viewKm - window.fromX) / span * n).coerceIn(0.0, n.toDouble())
                val index = sample.toInt().coerceAtMost(n - 1)
                val height = hs[index] + (hs[index + 1] - hs[index]) * (sample - index)
                ProfileNoteAnchor(Offset(px(viewKm), py(height)), marker.note)
            }
            ProfileNoteMarkers(anchors, w, h, onOpenNote, Modifier.matchParentSize())
        }
    }
    }
    selectedBrakeTest?.let { brakeTest ->
        val distances = brakeTest.stoppingDistances
            .filter { it.speedKmh > 0 && it.distanceM > 0 }
            .sortedBy { it.speedKmh }
        val kmPosition = if (brakeTest.railKm != null && brakeTest.picket != null) {
            "${brakeTest.railKm} км ${brakeTest.picket} пк\n\n"
        } else ""
        val labelText = if (brakeTest.label.isBlank()) "" else "${brakeTest.label}\n\n"
        val distanceText = if (distances.isEmpty()) {
            "Для этого места тормозной путь не задан."
        } else {
            "Тормозной путь:\n" + distances.joinToString("\n") { "${it.speedKmh} км/ч — ${it.distanceM} м" }
        }
        AppAlertDialog(
            onDismissRequest = { selectedBrakeTest = null },
            title = "Проба тормозов",
            confirmText = "Понятно",
            onConfirm = { selectedBrakeTest = null },
        ) {
            model.voiceSettings?.let { settings ->
                val location = brakeTest.locationOn(section.id)
                var alwaysRemind by remember(settings, location) { mutableStateOf(settings.remindsBeforeBrakeTest(location)) }
                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(
                        value = alwaysRemind,
                        role = Role.Switch,
                        onValueChange = { enabled ->
                            settings.setBrakeTestReminder(location, enabled)
                            alwaysRemind = enabled
                        },
                    ).padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Напоминать об этой пробе всегда", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Switch(checked = alwaysRemind, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = Pst.accent))
                }
            }
            Text(labelText + kmPosition + distanceText, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}

/** Жёлтый фон зоны предупреждения (профиль и карта). */
internal val WarningYellow = Color(0xFFFFD60A)

/** Тёмно-жёлтый границы зоны предупреждения на графике профиля (стиль iOS, 17.12.2026): обе стороны колонки и рамка подписи. */
internal val WarningYellowDark = Color(0xFFC79100)

/** Пресеты масштаба полноэкранного профиля в км. */
internal enum class ProfileScale(val label: String, val spanKm: Double) {
    S6("6 км", 6.0),
    S12("12 км", 12.0),
}

private enum class ProfileUtilityPanel { TRACKS, WARNINGS, TRAIN_LENGTH, CALIBRATION }

/**
 * Экран «Профиль пути» на весь экран. Только горизонтально, как график скорости: на время показа активность переводится
 * в landscape, по выходу возвращается прежняя ориентация (пересоздания нет, configChanges в манифесте).
 * Сверху одна строка: назад, участок (нажатие - список), смена направления, масштаб, «К поезду» (после сдвига).
 * График масштабируется щипком и сдвигается пальцем; пока окно двигали вручную, оно не следует за поездом.
 */
@Composable
internal fun ProfileFullScreen(
    model: ProfileModel,
    onDismiss: () -> Unit,
    speedReady: Boolean,
    leg: LegContext? = null,
    gnss: com.z_company.domain.gnss.GnssQuality? = null,
    speedKmh: Double? = null,
    // Цель прибытия (15.12.2026): те же данные, что на карте, — просмотр и правка в двух местах, хранение одно.
    plan: com.z_company.domain.util.ArrivalPlanData? = null,
    planDistanceM: Double? = null,
    planNote: String? = null,
    planAhead: () -> List<com.z_company.domain.util.ArrivalPlan.TargetStop> = { emptyList() },
    planEtaSpeedKmh: Double? = null,
    planShownSpeedKmh: Double? = null,
    planZones: List<com.z_company.domain.util.ArrivalPlan.SpeedZone> = emptyList(),
    planZonesNote: String? = null,
    planZone: String = "GMT+3",
    onSavePlan: ((com.z_company.domain.util.ArrivalPlanData) -> Unit)? = null,
    onCancelPlan: (() -> Unit)? = null,
    onPickShoulder: ((com.z_company.domain.entities.setting.ServicePhase) -> Unit)? = null,
    mapRouteStops: List<com.z_company.domain.util.TrainMapStop> = emptyList(),
) {
    val openAccount = com.z_company.route.navigation.LocalOpenAccountProfile.current
    val onLogin = openAccount?.let { open -> { onDismiss(); open() } }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val downloadViewModel: OfflineSectionsViewModel = koinViewModel()
    val downloadState by downloadViewModel.state.collectAsState()
    val context = LocalContext.current
    RecordFeatureUsage(com.z_company.work_manager.FeatureUsage.Kind.PROFILE, model.section != null)
    val refreshableProfileId = model.refreshableProfileId
    LaunchedEffect(model, refreshableProfileId) {
        if (refreshableProfileId == null) return@LaunchedEffect
        // Открытие профиля пути — сразу спросить сервер, мимо пятиминутного гейта списка участков: «Обновить
        // участок» появляется и для закэшированного показанного участка, не только для скачанных (17.12.2026,
        // по слову владельца). Дальше — обычный опрос раз в минуту.
        model.refreshSectionVersions(force = true)
        while (true) {
            kotlinx.coroutines.delay(60_000)
            model.refreshSectionVersions()
        }
    }
    LaunchedEffect(downloadState.message) {
        downloadState.message?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            downloadViewModel.messageShown()
        }
    }
    var spanKm by rememberSaveable { mutableStateOf(6f) }
    var follow by rememberSaveable { mutableStateOf(true) }
    var manualFrom by rememberSaveable { mutableStateOf(0f) }
    var pendingDirectionAnchor by remember { mutableStateOf<Pair<Boolean, Float>?>(null) }
    var showWarnings by rememberSaveable { mutableStateOf(false) }
    var showVoice by rememberSaveable { mutableStateOf(false) }
    var showVoiceAlerts by rememberSaveable { mutableStateOf(false) }
    var showSpeedHint by remember { mutableStateOf(false) }
    var showLegMismatch by rememberSaveable { mutableStateOf(false) }
    var showDistance by rememberSaveable { mutableStateOf(false) }
    var showStopwatch by rememberSaveable { mutableStateOf(false) }
    val section = model.live?.section
    val profileNotes = rememberProfileNotes(section)
    val train = model.train
    var utilityPanel by rememberSaveable(section?.id, section?.axisHash, train?.id) { mutableStateOf<ProfileUtilityPanel?>(null) }
    fun togglePanel(panel: ProfileUtilityPanel) {
        if (profileNotes?.busy == true) return
        profileNotes?.closePanel()
        utilityPanel = if (utilityPanel == panel) null else panel
    }
    val showTrackPanel = utilityPanel == ProfileUtilityPanel.TRACKS
    // Цель в профиле: всплывающая панель нижнего ряда (как замер расстояния/секундомер); экран правки — тот же, что на карте.
    var showPlanPanel by rememberSaveable { mutableStateOf(false) }
    var showPlanEditor by rememberSaveable { mutableStateOf(false) }
    val showWarningsPanel = utilityPanel == ProfileUtilityPanel.WARNINGS
    val showTrainLength = utilityPanel == ProfileUtilityPanel.TRAIN_LENGTH
    val showCalibrate = utilityPanel == ProfileUtilityPanel.CALIBRATION
    Dialog(
        onDismissRequest = {
            when {
                profileNotes?.panelOpen == true -> profileNotes.closePanel()
                utilityPanel != null -> utilityPanel = null
                else -> onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val activity = LocalContext.current.findActivity()
        DisposableEffect(activity) {
            val previous = activity?.requestedOrientation
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { previous?.let { activity.requestedOrientation = it } }
        }
        val live = model.live
        val reason = model.emptyReason
        val inventory = model.inventoryView
        val trackChoice = model.trackChoiceView
        val hasTracks = inventory != null || trackChoice != null
        val canChooseTrack = hasTracks
        val trackLabel = if (inventory != null) inventory.selected
        else trackChoice?.let { view -> view.choices.firstOrNull { it.id == view.selectedId }?.label }
        val chartWindow = live?.let { live ->
            val length = live.viewSpanKm
            val vFrom = live.viewFrom
            val span = spanKm.toDouble().coerceIn(MIN_SPAN_KM.coerceAtMost(length), length)
            val anchor = pendingDirectionAnchor?.takeIf { it.first == live.reversed }
            val trainX = model.position?.takeIf { !it.offRoute }?.let { live.toView(it.kmAxis) }
            // Слежение держит общую для всех геометрий позицию головы. Прижим
            // окна к краю ветки переносил голову вправо и скрывал путь впереди.
            val room = ((model.trainLengthKm ?: 0.0) + TRAIN_MARGIN_KM).coerceAtMost(span * 0.8)
            val behind = max(span / 6, room)
            val followBehind = if (model.trainFlipped) span - behind else behind
            val fraction = if (follow && span > 0) followBehind / span else anchor?.second?.toDouble()
            val anchoredFrom = if (fraction != null && trainX != null) {
                trainX - fraction * span
            } else null
            when {
                anchoredFrom != null -> ProfileWindow(anchoredFrom, anchoredFrom + span)
                follow -> ProfileWindow(vFrom, vFrom + span)
                else -> {
                    val from = manualFrom.toDouble()
                    ProfileWindow(from, from + span)
                }
            }
        }
        LaunchedEffect(live?.reversed, model.position, pendingDirectionAnchor, spanKm) {
            val (expectedReversed, screenFraction) = pendingDirectionAnchor ?: return@LaunchedEffect
            val currentLive = model.live ?: return@LaunchedEffect
            if (currentLive.reversed != expectedReversed) return@LaunchedEffect
            val position = model.position?.takeIf { !it.offRoute } ?: return@LaunchedEffect
            val length = currentLive.viewSpanKm
            val span = spanKm.toDouble().coerceIn(MIN_SPAN_KM.coerceAtMost(length), length)
            val trainX = currentLive.toView(position.kmAxis)
            if (!follow) manualFrom = (trainX - screenFraction * span).toFloat()
            pendingDirectionAnchor = null
        }
        fun toggleDirectionKeepingTrain() {
            val currentLive = model.live
            val position = model.position?.takeIf { !it.offRoute }
            val window = chartWindow
            val span = window?.let { it.toX - it.fromX }
            val trainX = if (currentLive != null && position != null) currentLive.toView(position.kmAxis) else null
            val fraction = if (!follow && window != null && span != null && span > 0 && trainX != null && trainX in window.fromX..window.toX) {
                ((trainX - window.fromX) / span).toFloat()
            } else null
            if (!follow && fraction == null) follow = true
            pendingDirectionAnchor = if (fraction != null && currentLive != null) !currentLive.reversed to fraction else null
            model.toggleDirection()
        }
        Column(modifier = Modifier.fillMaxSize().background(Pst.bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
            MapHudTypography {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapButton(onClick = onDismiss, description = "Назад", size = 38.dp) { PstIcon(PstIcons.ChevronLeft, 22.dp, Pst.text) }
                SectionHeader(model, Modifier.weight(1f)) { showPicker = true }
                if (live != null && (reason == null || reason == ProfileEmpty.TRACK_CHOICE || reason == ProfileEmpty.TRACK_UNAVAILABLE)) {
                    StripButton("Сменить направление", { toggleDirectionKeepingTrain() }) { PstIcon(PstIcons.Swap, 20.dp, Pst.text) }
                }
                if (reason == null && live != null) {
                    ProfileScale.values().forEach { sc ->
                        val target = sc.spanKm.toFloat()
                        val on = abs(spanKm - target) < 0.05f * target.coerceAtLeast(1f)
                        Box(
                            modifier = Modifier
                                .height(38.dp)
                                .background(if (on) Pst.accent else Pst.bgSubtle, RoundedCornerShape(12.dp))
                                .clickable { spanKm = target; follow = true }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = sc.label,
                                style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                color = if (on) Pst.onAccent else Pst.text,
                                maxLines = 1,
                            )
                        }
                    }
                    if (!follow) {
                        PstButton(
                            text = "К поезду", onClick = { follow = true },
                            kind = PstButtonKind.TONAL, height = 38.dp, fontSize = 13,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                        )
                    }
                }
                if (canChooseTrack) {
                    ProfileTrackButton(profileTrackButtonLabel(trackLabel), showTrackPanel) { togglePanel(ProfileUtilityPanel.TRACKS) }
                }
                val warningsAheadCount = model.warningsAheadCount
                val warningsButtonBackground = when {
                    warningsAheadCount > 0 -> WarningYellow
                    showWarningsPanel -> Pst.accent
                    else -> Pst.bgSubtle
                }
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(warningsButtonBackground)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = if (showWarningsPanel) "Скрыть предупреждения впереди" else "Показать предупреждения впереди",
                        ) { togglePanel(ProfileUtilityPanel.WARNINGS) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("ДУ-61", style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                            color = if (warningsButtonBackground == WarningYellow) Color(0xFF1B1400) else if (showWarningsPanel) Pst.onAccent else Pst.text,
                            maxLines = 1)
                        if (warningsAheadCount > 0) {
                            Box(
                                Modifier.clip(CircleShape).background(Color(0x331B1400)).padding(horizontal = 5.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(warningsAheadCount.toString(),
                                    style = Pst.sans.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                    color = Color(0xFF1B1400), maxLines = 1)
                            }
                        }
                    }
                }
                // «Настройка голоса»: тот же экран, что из настроек карты.
                val voiceSettings = model.voiceSettings
                val voiceEnabled = voiceSettings?.enabled == true &&
                    (voiceSettings.hasBrakeTestReminders ||
                        com.z_company.domain.track.VoiceCategory.entries.any { voiceSettings.category(it).enabled })
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(Pst.bgSubtle, RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = "Настройка голоса") { showVoiceAlerts = true }
                        .semantics { contentDescription = if (voiceEnabled) "Звук оповещений включён" else "Звук оповещений выключен" },
                    contentAlignment = Alignment.Center,
                ) {
                    PstIcon(if (voiceEnabled) PstIcons.Speaker else PstIcons.SpeakerOff, 20.dp, Pst.text,
                        description = if (voiceEnabled) "Звук включён" else "Звук выключен")
                }
            }
            val updates = model.sectionsWithUpdate
            val refreshing = refreshableProfileId != null && downloadState.refreshingProfileId == refreshableProfileId
            if (model.fitsLeg == false || gnss != null || updates.isNotEmpty() || refreshing || model.viewingBaseWhileChoosingTrack) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    gnss?.let { com.z_company.route.autorecord.GnssBadChip(it) }
                    if (model.fitsLeg == false) {
                        Text(
                            text = "Не по плечу · Подробнее",
                            style = Pst.sans.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = Pst.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Pst.warning)
                                .clickable(role = Role.Button, onClickLabel = "Почему участок не совпадает с плечом") { showLegMismatch = true }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    if (updates.isNotEmpty() || refreshing) {
                        PstButton(
                            text = if (model.refreshableSectionId != null) "Обновить участок" else "Обновить профиль",
                            onClick = {
                                if (refreshableProfileId != null) {
                                    downloadViewModel.refreshOpenProfile(refreshableProfileId, updates, model::reloadOpenProfile)
                                }
                            },
                            enabled = updates.isNotEmpty() && downloadState.refreshingProfileId == null,
                            kind = PstButtonKind.TONAL,
                            height = 32.dp,
                            fontSize = 13,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                        )
                    }
                    if (refreshing) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Pst.accent, strokeWidth = 2.dp)
                    }
                    if (model.viewingBaseWhileChoosingTrack) {
                        Text("Основная ось", style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted)
                    }
                }
            }
            }
            Row(modifier = Modifier.weight(1f).fillMaxWidth().padding(end = 12.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (reason == null && live != null && chartWindow != null) {
                        val length = live.viewSpanKm
                        val vFrom = live.viewFrom
                        val span = spanKm.toDouble().coerceIn(MIN_SPAN_KM.coerceAtMost(length), length)
                        val window = chartWindow
                        // Жест: масштаб вокруг точки между пальцами, сдвиг пальцем. Чистый зум не отключает слежение за поездом.
                        val onTransform: ProfileTransform = { zoom, panFrac, cFrac ->
                            val newSpan = (span / zoom).coerceIn(MIN_SPAN_KM.coerceAtMost(length), length)
                            val movedPan = abs(panFrac) > 0.002f
                            if (movedPan || !follow) {
                                val anchor = window.fromX + cFrac * span
                                val from = anchor - cFrac * newSpan - panFrac * newSpan
                                manualFrom = from.coerceIn(vFrom, vFrom + (length - newSpan).coerceAtLeast(0.0)).toFloat()
                                follow = false
                            }
                            spanKm = newSpan.toFloat()
                        }
                        Column(Modifier.fillMaxSize()) {
                            if (speedReady) MapHudTypography { PermanentSpeedChangeStrip(model, window, live) }
                            ProfileChart(
                                model, window, detailed = true,
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                                onTransform = onTransform,
                                onAddNote = profileNotes?.let { notes -> { axisKm ->
                                    utilityPanel = null
                                    notes.openEditor(axisKm)
                                } },
                                noteMarkers = profileNotes?.markers.orEmpty(),
                                onOpenNote = profileNotes?.let { notes -> { opened ->
                                    utilityPanel = null
                                    if (!notes.busy) {
                                        notes.closePanel()
                                        notes.shown = opened
                                    }
                                } },
                            )
                        }
                    } else if (model.partialLegCoverage.isNotEmpty() && live == null) {
                        PartialLegCoverage(model.partialLegCoverage)
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp)
                                .background(if (reason == ProfileEmpty.TRACK_UNAVAILABLE) Pst.bgSubtle else Color.Transparent, RoundedCornerShape(12.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = emptyText(model),
                                style = Pst.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                                color = Pst.textMuted,
                                textAlign = TextAlign.Center,
                            )
                            if (reason == ProfileEmpty.NEED_LOGIN && onLogin != null) {
                                ProfileLoginButton(onLogin)
                            } else if (hasTracks && (reason == ProfileEmpty.TRACK_CHOICE || reason == ProfileEmpty.TRACK_UNAVAILABLE)) {
                                PstButton(text = "Выбрать путь", onClick = { togglePanel(ProfileUtilityPanel.TRACKS) }, kind = PstButtonKind.TONAL)
                            } else if (model.summaries.isNotEmpty()) {
                                PstButton(text = "Выбрать участок", onClick = { showPicker = true }, kind = PstButtonKind.TONAL)
                            }
                        }
                    }
                    ProfileMeasurementPanels(model, showDistance, showStopwatch, Modifier.align(Alignment.BottomStart))
                    if (showPlanPanel && onSavePlan != null) {
                        // Панель цели - в одном ряду с замером и секундомером: одна открыта - слева, открытые
                        // соседи смещают её правее (как секундомер смещается от замера); тесно в ряду - к правому краю.
                        val targetShift by animateDpAsState(
                            targetValue = (if (showDistance) MEASUREMENT_DISTANCE_WIDTH + MEASUREMENT_GAP else 0.dp) +
                                (if (showStopwatch) MEASUREMENT_STOPWATCH_WIDTH + MEASUREMENT_GAP else 0.dp),
                            animationSpec = tween(160, easing = LinearOutSlowInEasing),
                            label = "target-panel-shift",
                        )
                        val fitsRow = MEASUREMENT_ROW_WIDTH - targetShift >= TARGET_MIN_ROW_WIDTH
                        ProfileTargetPanel(
                            plan = plan,
                            distanceM = planDistanceM,
                            note = planNote,
                            nowMs = System.currentTimeMillis(),
                            zone = planZone,
                            speedKmh = planEtaSpeedKmh,
                            shownSpeedKmh = planShownSpeedKmh,
                            zones = planZones,
                            zonesNote = planZonesNote,
                            onAdd = { showPlanPanel = false; showPlanEditor = true },
                            onEdit = { showPlanPanel = false; showPlanEditor = true },
                            modifier = if (fitsRow) {
                                // База та же, что у карточек ряда: левый край контейнера + его отступы.
                                Modifier.align(Alignment.BottomStart)
                                    .padding(start = 12.dp, bottom = 4.dp)
                                    .offset { IntOffset(targetShift.roundToPx(), 0) }
                            } else {
                                Modifier.align(Alignment.BottomEnd)
                            },
                        )
                    }
                    profileNotes?.let {
                        ProfileNotePanel(it, model.reversed, Modifier.align(Alignment.BottomEnd).clipToBounds())
                    }
                    ProfileTrackPanel(model, showTrackPanel && canChooseTrack, hasTracks, Modifier.align(Alignment.TopEnd))
                    ProfileWarningsPanel(
                        model, showWarningsPanel, onEdit = { showWarnings = true },
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                    if (live != null && live.section.kmMarks.isNotEmpty()) {
                        ProfileCalibrationPanel(
                            model, live, showCalibrate && reason == null,
                            onDismiss = { utilityPanel = null },
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                    ProfileTrainLengthPanel(
                        model, train, showTrainLength,
                        onDismiss = { utilityPanel = null },
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
                MapHudTypography {
                    ProfileSpeedPanel(model, speedKmh, chartWindow.takeIf { reason == null }, speedReady, onSpeedHint = { showSpeedHint = true })
                }
            }
            MapHudTypography {
            NowRow(
                model, live.takeIf { reason == null && chartWindow != null },
                showCalibrate = showCalibrate, onToggleCalibrate = { togglePanel(ProfileUtilityPanel.CALIBRATION) },
                showTrainLength = showTrainLength, onToggleTrainLength = { togglePanel(ProfileUtilityPanel.TRAIN_LENGTH) },
                onAddNote = profileNotes?.let { notes -> {
                    utilityPanel = null
                    if (notes.editor != null) notes.closePanel() else notes.openEditor()
                } },
            ) {
                ProfileMeasurementButtons(
                    model, showDistance, showStopwatch,
                    onToggleDistance = { showDistance = !showDistance },
                    onToggleStopwatch = { showStopwatch = !showStopwatch },
                    showTarget = onSavePlan != null,
                    targetActive = showPlanPanel,
                    targetSet = plan != null,
                    onToggleTarget = { showPlanPanel = !showPlanPanel },
                )
            }
            }
        }
    }
    if (showLegMismatch && model.fitsLeg == false) {
        AppAlertDialog(
            onDismissRequest = { showLegMismatch = false },
            title = "Участок не совпадает с плечом",
            text = "Выберите другой участок или оставьте текущий, если едете не по плечу.",
            confirmText = "Понятно",
            onConfirm = { showLegMismatch = false },
        )
    }
    if (showSpeedHint) {
        Dialog(onDismissRequest = { showSpeedHint = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().background(Pst.bg, RoundedCornerShape(20.dp)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Скорость", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold), color = Pst.text)
                Text("Данные скорости получены от спутников и зависят от качества сигнала. Они могут отличаться от показаний на приборах безопасности.", style = Pst.sans.copy(fontSize = 15.sp, lineHeight = 21.sp), color = Pst.text)
                PstButton(text = "Понятно", onClick = { showSpeedHint = false }, kind = PstButtonKind.TONAL, height = 42.dp)
            }
        }
    }
    // Экран правки цели — тот же, что на карте (TrainMapTargetScreen): данные одни, два места изменения.
    if (showPlanEditor && onSavePlan != null) {
        TrainMapTargetScreen(
            ahead = planAhead(),
            plan = plan,
            preselect = null,
            distanceM = planDistanceM,
            note = planNote,
            nowMs = System.currentTimeMillis(),
            zone = planZone,
            speedKmh = planEtaSpeedKmh,
            shownSpeedKmh = planShownSpeedKmh,
            zones = planZones,
            zonesNote = planZonesNote,
            onSave = { np -> onSavePlan(np); showPlanPanel = true },
            onCancelTarget = { onCancelPlan?.invoke() },
            onDismiss = { showPlanEditor = false },
            leg = leg,
        )
    }
    if (showPicker) SectionPickerDialog(model, onDismiss = { showPicker = false }, onLogin = onLogin,
        shoulders = if (onPickShoulder != null) leg?.picker?.phases?.invoke().orEmpty() else emptyList(),
        currentShoulderId = leg?.phase?.id, onPickShoulder = onPickShoulder)
    else OfflineSectionDownloadDialogs(downloadViewModel)
    if (showWarnings) WarningsDialog(
        model, onVoice = { showVoice = true }, onDismiss = { showWarnings = false },
        leg = leg, mapRouteStops = mapRouteStops,
    )
    if (showVoice) WarningVoiceDialog(model, onDismiss = { showVoice = false })
    if (showVoiceAlerts) VoiceAlertsScreen(onDismiss = { showVoiceAlerts = false })
    WarningEditDialog(model)
}

@Composable
private fun ProfileWarningsPanel(
    model: ProfileModel,
    visible: Boolean,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.clipToBounds()) {
        AnimatedVisibility(
            visible,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, end = 12.dp, bottom = 4.dp),
            enter = slideInHorizontally(tween(160, easing = LinearOutSlowInEasing)) { it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(160, easing = LinearOutSlowInEasing)) { it } + fadeOut(tween(160)),
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Pst.surface,
                border = BorderStroke(1.dp, Pst.border),
                shadowElevation = 2.dp,
            ) {
                val position = model.position?.takeIf { it.locked && !it.offRoute }
                // «Через сколько» известно только с положением; без него — весь список ограничений без дальности
                // (17.12.2026, по слову владельца: «раз не знаем, где находимся»), сообщение о определении — над списком.
                val rows: List<Pair<ResolvedWarning, Double?>> = if (position == null) {
                    model.activeWarnings.map { it to null }
                } else {
                    val dir = model.travelAxisDir
                    val completed = model.trainRestrictions.asSequence()
                        .filter { it.status == RestrictionStatus.DONE }.map { it.warningId }.toSet()
                    model.activeWarnings.mapNotNull { item ->
                        if (item.warning.id in completed) return@mapNotNull null
                        val distance = TrackWarnings.distanceAheadM(item, position.kmAxis, dir)
                        distance?.takeIf { it > 0 }?.let { item to it }
                    }.sortedBy { it.second }
                }
                // Километр и пикет границы ограничения (17.12.2026, по слову владельца: «в списке нет километра
                // и пикета»): ось показанного участка -> отметки участка -> «N км M пк».
                val warnMarks = model.section?.kmMarks.orEmpty()
                fun warningKmRange(item: ResolvedWarning): String {
                    val from = KmMarks.textToPicket(warnMarks, item.fromKm)
                    val to = KmMarks.textToPicket(warnMarks, item.toKm)
                    return listOfNotNull(from, to).distinct().joinToString(" — ")
                }
                val detailStyle = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp)
                Column(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Предупреждения впереди", modifier = Modifier.weight(1f),
                            style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                        PstButton(
                            "Изменить", onEdit, kind = PstButtonKind.TONAL, enabled = model.canEditWarnings,
                            height = 36.dp, fontSize = 13,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                        )
                    }
                    if (rows.isEmpty()) {
                        val message = when {
                            model.section == null -> "Чтобы добавить ДУ-61, выберите участок."
                            position == null -> "Положение на участке определяется…"
                            else -> "Впереди предупреждений нет."
                        }
                        Text(message, style = detailStyle, color = Pst.textMuted)
                    } else {
                        if (position == null) {
                            Text("Положение на участке определяется…", style = detailStyle, color = Pst.textMuted)
                        }
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(rows, key = { it.first.warning.id }) { (item, distance) ->
                                val warning = item.warning
                                Column(
                                    // Нажатие открывает правку предупреждения той же шторкой, что тап по зоне на графике
                                    // (17.12.2026, по слову владельца).
                                    modifier = Modifier.fillMaxWidth()
                                        .background(Pst.bgSubtle, RoundedCornerShape(10.dp))
                                        .clickable(onClickLabel = warning.title) { model.editWarning(warning.id) }
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(warning.title, modifier = Modifier.weight(1f),
                                            style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                                        if (distance != null) {
                                            Text("через ${speedChangeDistance(distance / 1000)}",
                                                style = detailStyle, color = Pst.textMuted, maxLines = 1)
                                        }
                                    }
                                    val place = restrictionPlaceWithTrack(warning.place, warning.trackLabel)
                                    val location = listOfNotNull(warningKmRange(item).takeIf(String::isNotBlank), place.takeIf(String::isNotBlank))
                                        .joinToString(" · ")
                                    if (location.isNotBlank()) Text(location, style = detailStyle, color = Pst.textMuted)
                                    if (warning.type != WarningType.OTHER && warning.note.isNotBlank()) {
                                        Text(warning.note, style = detailStyle, color = Pst.textMuted)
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

@Composable
private fun ProfileTrackButton(label: String, expanded: Boolean, onClick: () -> Unit) {
    val ink = if (expanded) Pst.onAccent else Pst.text
    Row(
        modifier = Modifier.height(38.dp).clip(RoundedCornerShape(12.dp))
            .background(if (expanded) Pst.accent else Pst.bgSubtle)
            .clickable(
        onClickLabel = if (expanded) "Скрыть выбор пути" else "Открыть выбор пути",
                role = Role.Button, onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 104.dp))
        PstIcon(if (expanded) PstIcons.ChevronUp else PstIcons.ChevronDown, 16.dp, ink)
    }
}

private fun profileTrackButtonLabel(trackLabel: String?): String =
    trackLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it путь" } ?: "Выбрать путь"

@Composable
private fun ProfileTrackPanel(
    model: ProfileModel,
    expanded: Boolean,
    hasTracks: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier.clipToBounds()) {
        AnimatedVisibility(
            visible = expanded,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, end = 12.dp, bottom = 4.dp),
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 384.dp),
                shape = RoundedCornerShape(14.dp),
                color = Pst.surface,
                border = BorderStroke(1.dp, Pst.border),
                shadowElevation = 2.dp,
            ) {
                val labelStyle = Pst.sans.copy(fontSize = 12.sp, lineHeight = 15.sp)
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (hasTracks) {
                        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Путь", style = labelStyle, color = Pst.textMuted)
                            AlternativeTrackChoices(model, inPanel = true)
                        }
                    }
                }
            }
        }
    }
}

/** «А — Б — В» в обратном направлении: «В — Б — А» (участок хранит ось в одну сторону, график разворачивается). */
private fun sectionTitle(name: String, reversed: Boolean): String =
    if (!reversed) name else name.split(" — ").asReversed().joinToString(" — ")

/** Участок и направление одной карточкой (нажатие - список участков): название, «от А к Б», способ выбора. */
@Composable
private fun SectionHeader(model: ProfileModel, modifier: Modifier = Modifier, onPick: () -> Unit) {
    val live = model.live
    val s = live?.section
    Row(
        // Высота и форма как у «Назад» и кнопок справа (38 dp, скругление 12 dp).
        modifier = modifier
            .height(38.dp)
            .shadow(4.dp, RoundedCornerShape(12.dp))
            .background(Pst.surface, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Выбрать участок", onClick = onPick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = model.profileTitle
                    ?: (s?.let { sectionTitle(it.name, live.reversed) } ?: "Выбрать участок"),
                style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = Pst.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text("Сменить", style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.accent, maxLines = 1)
    }
}

/** Строка «Сейчас»: километр, пикет, уклон и переключаемое расстояние до ближайшего объекта впереди. */
@Composable
private fun NowRow(
    model: ProfileModel,
    live: LiveProfile?,
    showCalibrate: Boolean,
    onToggleCalibrate: () -> Unit,
    showTrainLength: Boolean,
    onToggleTrainLength: () -> Unit,
    onAddNote: (() -> Unit)?,
    measurements: @Composable () -> Unit,
) {
    val pos = model.position
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .background(Pst.surface, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        measurements()
        if (live != null) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when {
                    pos == null -> Text("Положение на участке определяется…", style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted)
                    pos.offRoute -> Text(
                        if (model.offRails == true) "Вы находитесь вне путей." else "Вы вне этого участка. Выберите другой или дождитесь автоподбора.",
                        style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.danger, maxLines = 2,
                    )
                    else -> {
                        Text(
                            text = pos.kmText ?: "${fmt1(live.toView(pos.kmAxis))} км от начала",
                            style = Pst.mono.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text, maxLines = 1,
                        )
                        gradeText(live, pos.element)?.let {
                            Text(it, style = Pst.mono.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text, maxLines = 1)
                        }
                        ProfileDistanceHint(model, live, pos, Modifier.weight(1f))
                    }
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        val train = model.train
        val dataLength = train?.lengthM?.takeIf { it > 0 }
        val length = model.trainLengthM(train)
        val locoUnknown = train != null && dataLength != null && (!model.locoInRoute(train) || model.locoLengthM(train) == null)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column {
                val style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold)
                if (train != null) {
                    Text(train.number?.takeIf { it.isNotBlank() }?.let { "№$it" } ?: "Поезд без номера",
                        style = style, color = Pst.text, maxLines = 1)
                }
                Text(length?.let { "$it м" } ?: "Длина не указана",
                    style = style, color = if (dataLength == null) Pst.accent else Pst.textMuted, maxLines = 1)
            }
            ProfileFooterButton(onClick = onToggleTrainLength, active = showTrainLength) { ink ->
                PstIcon(PstIcons.Train, 22.dp, ink, description = "Длина поезда")
                if (locoUnknown) {
                    PstIcon(PstIcons.Warning, 12.dp, Pst.warningIcon,
                        modifier = Modifier.align(Alignment.TopEnd).padding(3.dp),
                        description = if (train != null && model.locoCount(train) > 1) "Длина сплотки не учтена" else "Длина локомотива не учтена")
                }
            }
        }
        if (live?.section?.kmMarks?.isNotEmpty() == true) {
            ProfileFooterButton(onClick = onToggleCalibrate, active = showCalibrate,
                onClickLabel = if (showCalibrate) "Скрыть уточнение километража" else "Открыть уточнение километража") { ink ->
                PstIcon(PstIcons.MapPin, 22.dp, ink, description = "Уточнить км")
            }
        }
        if (onAddNote != null) {
            ProfileFooterButton(onClick = onAddNote, onClickLabel = "Добавить заметку") { ink ->
                PstIcon(PstIcons.Note, 22.dp, ink, description = "Заметки")
            }
        }
    }
}

@Composable
private fun ProfileDistanceHint(model: ProfileModel, live: LiveProfile, position: LivePosition, modifier: Modifier) {
    var showTrackObject by rememberSaveable { mutableStateOf(false) }
    Box(
        modifier.heightIn(min = 44.dp)
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClickLabel = if (showTrackObject) "Показать расстояние до станции" else "Показать расстояние до светофора или переезда",
            ) { showTrackObject = !showTrackObject },
        contentAlignment = Alignment.CenterStart,
    ) {
        Crossfade(
            targetState = showTrackObject,
            animationSpec = tween(160),
            label = "profile-distance-hint",
        ) { trackObject ->
            Text(
                text = if (trackObject) nearestTrackObjectText(model, live, position) else nearestStationText(model, live, position),
                style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
                color = Pst.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun nearestStationText(model: ProfileModel, live: LiveProfile, position: LivePosition): String {
    val here = live.toView(position.kmAxis)
    val station = model.stationsOnProfile(live.section).asSequence()
        .map { it.name to (live.toView(it.km) - here) }
        .filter { (_, distance) -> distance > 0.05 }
        .minByOrNull { it.second }
    val junction = model.junctionAhead(live.section, live.reversed)?.name?.takeIf { it.isNotEmpty() }?.let { name ->
        model.junctionDistanceKm(position.kmAxis, live.reversed)?.takeIf { it >= 0 }?.let { name to it }
    }
    return listOfNotNull(station, junction).minByOrNull { it.second }?.let { (name, distance) ->
        "до ст. $name — ${pstKm(distance)}"
    } ?: if (position.kmText == null) {
        "Нет километровой привязки — показано расстояние от начала."
    } else {
        "Нет данных о станции впереди"
    }
}

private fun nearestTrackObjectText(model: ProfileModel, live: LiveProfile, position: LivePosition): String {
    val signal = model.signalsAhead(1).firstOrNull()
    val track = model.signalTrack
    val travelDir = model.travelAxisDir
    val hasSignals = live.section.signals.isNotEmpty()
    val crossingDistance = live.section.crossings.asSequence()
        .filter { it.visibleFor(track, hasSignals) }
        .map { (it.km - position.kmAxis) * travelDir }
        .filter { it > 0.02 }
        .minOrNull()
    return when {
        crossingDistance != null && (signal == null || crossingDistance < signal.distanceKm) ->
            "Переезд — ${pstKm(crossingDistance)}"
        signal != null -> "Светофор ${signal.signal.title} — ${pstKm(signal.distanceKm)}" +
            if (signal.backToTrain) " (спиной)" else ""
        else -> "Нет данных о светофорах и переездах впереди"
    }
}

/** Список участков: ближайшие по положению сверху (плечо поезда — выше всех), поиск по названию и станциям. */
@Composable
internal fun SectionPickerDialog(
    model: ProfileModel,
    onDismiss: () -> Unit,
    onLogin: (() -> Unit)? = null,
    shoulders: List<com.z_company.domain.entities.setting.ServicePhase> = emptyList(),
    currentShoulderId: String? = null,
    onPickShoulder: ((com.z_company.domain.entities.setting.ServicePhase) -> Unit)? = null,
) {
    val downloadViewModel: OfflineSectionsViewModel = koinViewModel()
    val downloadState by downloadViewModel.state.collectAsState()
    OfflineSectionDownloadDialogs(downloadViewModel)
    var query by remember { mutableStateOf(TextFieldValue("")) }
    var calculatedRows by remember(query.text) { mutableStateOf<List<SectionRow>?>(null) }
    LaunchedEffect(query.text, model.summaries, model.sections, model.manualId, model.hasFix, model.stopNames) {
        calculatedRows = model.rows(query.text)
    }
    val rows = calculatedRows.orEmpty()
    // Сначала ждём положение (до 1 с) и показываем уже отсортированный список; пока ждём - индикатор загрузки. Положения нет -
    // показываем как есть (по названию), список не «прыгает» после появления.
    var waitedForFix by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(1_000); waitedForFix = true }
    val sorting = calculatedRows == null || (!model.hasFix && !waitedForFix && model.summaries.isNotEmpty())
    // Порядок фиксируем в момент первого показа (на запрос поиска): дальше список не переставляется и не дёргается, даже
    // если положение уточнилось; расстояния в строках обновляются, новые строки идут в конец.
    var frozen by remember(query.text) { mutableStateOf<Map<String, Int>?>(null) }
    LaunchedEffect(sorting, rows) {
        if (!sorting && frozen == null && rows.isNotEmpty()) frozen = rows.mapIndexed { i, r -> r.summary.id to i }.toMap()
    }
    val shown = frozen?.let { f -> rows.sortedBy { f[it.summary.id] ?: Int.MAX_VALUE } } ?: rows
    val (near, otherSections) = shown.partition { (it.distanceM ?: Double.MAX_VALUE) < 300 }
    fun normalized(text: String) = com.z_company.domain.util.ServicePhaseStationsMerge
        .normalizeName(text.replace('—', ' ').replace('–', ' '))
    val terms = normalized(query.text).split(' ').filter(String::isNotEmpty)
    val shownShoulders = shoulders.distinctBy { it.id }.filter { phase ->
        val text = normalized("${phase.departureStation} ${phase.arrivalStation}")
        terms.all(text::contains)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(modifier = Modifier.fillMaxSize().background(Pst.bg).statusBarsPadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapButton(onClick = onDismiss, description = "Назад") { PstIcon(PstIcons.ChevronLeft, 22.dp, Pst.text) }
                Text("Участок профиля", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
            }
            PstTextField(
                value = query,
                onValueChange = { query = it },
                label = "Поиск",
                placeholder = "Название или станция",
                leadingIcon = PstIcons.Search,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            if (model.manualId != null) {
                Text(
                    text = "Подбирать по плечу",
                    style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    color = Pst.accent,
                    modifier = Modifier.fillMaxWidth().clickable { model.useAuto(); onDismiss() }.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            if (sorting) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(color = Pst.accent, modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                }
            } else if (model.needLogin && onLogin != null && shownShoulders.isEmpty()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(emptyText(model), color = Pst.textMuted, textAlign = TextAlign.Center)
                    ProfileLoginButton { onDismiss(); onLogin() }
                }
            } else if (rows.isEmpty() && shownShoulders.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (model.needLogin) "Профиль пути доступен после входа в аккаунт." else if (model.deviceRejected) DEVICE_REJECTED_TEXT else if (model.rateLimited) RATE_LIMITED_TEXT else if (model.summaries.isEmpty()) "Участки не загружены. Проверьте интернет." else "Ничего не найдено. Данные профилей собираются — список пополняется.",
                        style = Pst.sans.copy(fontSize = 14.sp),
                        color = Pst.textMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    fun sectionItems(group: List<SectionRow>) {
                    items(group, key = { "section:${it.summary.id}" }) { row ->
                        val s = row.summary
                        val chosen = s.id == model.section?.id
                        val offlineStatus = downloadState.items.firstOrNull { it.id == s.id }?.status ?: OfflineStatus.NOT_DOWNLOADED
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { model.choose(s.id); onDismiss() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name, style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val tags = buildList {
                                    add(pstKm(s.lengthKm))
                                    row.distanceM?.let { add(if (it < 300) "рядом с вами" else "в ${pstKm(it / 1000.0)} от вас") }
                                    if (row.fitsLeg == true) add("совпадает с плечом")
                                    if (!s.hasProfile) add("профиль собирается")
                                }
                                Text(tags.joinToString(" · "), style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted, maxLines = 2)
                            }
                            if (s.hasProfile || offlineStatus == OfflineStatus.READY || offlineStatus == OfflineStatus.OUTDATED) {
                                when (offlineStatus) {
                                    OfflineStatus.DOWNLOADING -> CircularProgressIndicator(Modifier.size(22.dp), color = Pst.accent, strokeWidth = 2.dp)
                                    OfflineStatus.READY -> PstIcon(PstIcons.Check, 20.dp, Pst.accent)
                                    OfflineStatus.NOT_DOWNLOADED, OfflineStatus.OUTDATED -> IconButton(
                                        onClick = { downloadViewModel.download(s.id, model::reloadCachedSection) },
                                        enabled = !downloadState.busy,
                                    ) {
                                        PstIcon(
                                            PstIcons.Download,
                                            20.dp,
                                            if (offlineStatus == OfflineStatus.OUTDATED) Pst.success else Pst.accent,
                                            description = if (offlineStatus == OfflineStatus.OUTDATED) "Обновить участок" else "Скачать участок",
                                        )
                                    }
                                }
                            }
                            if (chosen && offlineStatus != OfflineStatus.READY) PstIcon(PstIcons.Check, 20.dp, Pst.accent)
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Pst.border))
                    }
                    }
                    if (near.isNotEmpty()) {
                        item(key = "near-label") { PickerGroupTitle("Рядом с вами") }
                        sectionItems(near)
                    }
                    if (onPickShoulder != null && shownShoulders.isNotEmpty()) {
                        item(key = "shoulder-label") { PickerGroupTitle("Мои плечи") }
                        items(shownShoulders, key = { "shoulder:${it.id}" }) { phase ->
                            Box(Modifier.padding(horizontal = 12.dp, vertical = 3.dp)) {
                                SectionPickerRow(
                                    name = "${phase.departureStation} — ${phase.arrivalStation}",
                                    subtitle = null, trailing = "${phase.distance} км", icon = PstIcons.Shoulder,
                                    selected = phase.id == currentShoulderId && !model.manualView,
                                ) { onPickShoulder(phase); onDismiss() }
                            }
                        }
                    }
                    if (otherSections.isNotEmpty()) {
                        item(key = "all-label") { PickerGroupTitle("Все участки") }
                        sectionItems(otherSections)
                    }
                }
            }
        }
    }
}

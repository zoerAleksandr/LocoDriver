package com.z_company.route.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.window.PopupProperties
import com.z_company.domain.brake.BrakeStations
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextStyle
import com.z_company.domain.brake.TimeOfDayInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.z_company.core.ui.theme.MonoFont
import com.z_company.domain.brake.InstructionRef
import com.z_company.domain.util.sanitizeDecimalInput
import com.z_company.domain.util.sanitizeIntegerInput
import com.z_company.route.component.separateSheetFromScroll

/**
 * Примитивы экрана «Справка ВУ-45» по дизайну (префикс Vu): цвета - из токенов приложения
 * (primary = текст, tertiary = акцент, secondary = поверхность карточки, surfaceBright = bgSubtle,
 * surfaceTint = success, error = danger, onPrimary = accentInk, primaryContainer = accentSoft).
 */
internal class VuColors(
    val text: Color,
    val muted: Color,
    val faint: Color,
    val border: Color,
    val borderStrong: Color,
    val accent: Color,
    val accentInk: Color,
    val accentSoft: Color,
    val bg: Color,
    val surface: Color,
    val bgSubtle: Color,
    val success: Color,
    val danger: Color,
    val warning: Color,
)

@Composable
internal fun vuColors(): VuColors {
    val c = MaterialTheme.colorScheme
    return VuColors(
        text = c.primary, muted = c.onSurfaceVariant, faint = c.primary.copy(alpha = 0.38f),
        border = c.outlineVariant, borderStrong = c.outline,
        accent = c.tertiary, accentInk = c.onPrimary, accentSoft = c.primaryContainer,
        bg = c.background, surface = c.secondary, bgSubtle = c.surfaceBright,
        success = c.surfaceTint, danger = c.error, warning = c.surfaceContainerHigh,
    )
}

internal val VuMono = MonoFont

// Число с единицей в строках нормы (см. VuNormLine): компилируется один раз, вызывается на каждую рекомпозицию.
private val NORM_VALUE_REGEX = Regex("""\d+(?:,\d+)?(?:\s*[–-]\s*\d+(?:,\d+)?)?\s*(?:сек|тс|с)\b""")

/** Сегментный переключатель (вкладки): контейнер bgSubtle r16, активный - accent/accentInk. */
@Composable
internal fun VuTabs(items: List<String>, active: Int, onSelect: (Int) -> Unit, h: Dp = 48.dp, mono: Boolean = false, modifier: Modifier = Modifier) {
    val t = vuColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(t.bgSubtle, RoundedCornerShape(16.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEachIndexed { i, x ->
            val on = i == active
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(h - 8.dp)
                    .background(if (on) t.accent else Color.Transparent, RoundedCornerShape(12.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(i) }
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    x, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                    fontFamily = if (mono) VuMono else null,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) t.accentInk else t.text,
                )
            }
        }
    }
}

/** «?» - видимый круг 24dp, зона нажатия 48dp. */
@Composable
internal fun VuHelp(onClick: () -> Unit, modifier: Modifier = Modifier, touch: Dp = 48.dp) {
    val t = vuColors()
    Box(
        modifier = modifier
            .size(touch)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(24.dp).border(1.5.dp, t.borderStrong, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("?", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = t.muted) }
    }
}

/**
 * Поле ввода: подпись 13 + «?», бокс h56 r12 (surface; sunk - bgSubtle), значение mono 20/500, суффикс 13.
 * [onClick] != null - поле-пикер (значение не редактируется, справа шеврон).
 */
@Composable
internal fun VuInput(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onChange: ((String) -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    unit: String? = null,
    placeholder: String = "",
    onHelp: (() -> Unit)? = null,
    sunk: Boolean = false,
    error: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Decimal,
    maxLen: Int = 10,
    text: Boolean = false,
) {
    val t = vuColors()
    var focused by remember { mutableStateOf(false) }
    val select = onClick != null
    Column(modifier.widthIn(min = 0.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (focused) t.accent else t.muted,
            )
            if (onHelp != null) VuHelp(onHelp, touch = 32.dp)
        }
        val shape = RoundedCornerShape(12.dp)
        val borderColor = when {
            error -> t.danger
            focused -> t.accent
            else -> Color.Transparent
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .then(if (!sunk && !focused && !error) Modifier.shadow(1.dp, shape) else Modifier)
                .background(if (sunk) t.bgSubtle else t.surface, shape)
                .border(2.dp, borderColor, shape)
                .then(if (select) Modifier.clip(shape).clickable { onClick?.invoke() } else Modifier)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (select) {
                Text(
                    value.ifEmpty { placeholder }, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (value.isEmpty()) t.faint else t.text,
                )
                Text("▾", fontSize = 12.sp, color = t.muted)
            } else {
                BasicTextField(
                    value = value,
                    onValueChange = { raw ->
                        val allowed = when {
                            text -> raw.take(40)
                            keyboard == KeyboardType.Number -> raw.sanitizeIntegerInput(maxLen)
                            else -> raw.sanitizeDecimalInput(maxLen)
                        }
                        onChange?.invoke(allowed)
                    },
                    modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = if (text) null else VuMono, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = t.text),
                    cursorBrush = SolidColor(t.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = if (text) KeyboardType.Text else keyboard),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (value.isEmpty() && placeholder.isNotEmpty()) {
                                Text(placeholder, fontFamily = VuMono, fontSize = 20.sp, color = t.faint)
                            }
                            inner()
                        }
                    },
                )
                if (unit != null) Text(unit, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = t.muted, maxLines = 1)
            }
        }
    }
}

/** Чип: h48 r12, mono 15; активный - accent/accentInk. [small] - h40. */
@Composable
internal fun VuChip(text: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, small: Boolean = false) {
    val t = vuColors()
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .height(if (small) 40.dp else 48.dp)
            .background(if (on) t.accent else t.bgSubtle, shape)
            .then(if (!on) Modifier.border(1.dp, t.borderStrong, shape) else Modifier)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (small) 12.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, maxLines = 1, fontFamily = VuMono, fontSize = if (small) 14.sp else 15.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) t.accentInk else t.text,
        )
    }
}

internal enum class VuBtnKind { Filled, Tonal, Text, Danger, Cta }

@Composable
internal fun VuBtn(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: VuBtnKind = VuBtnKind.Filled,
    h: Dp = 48.dp,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(h / 2),
) {
    val t = vuColors()
    val (bg, fg) = when (kind) {
        VuBtnKind.Filled -> t.accent to t.accentInk
        VuBtnKind.Tonal -> t.accentSoft to t.accent
        VuBtnKind.Text -> Color.Transparent to t.accent
        VuBtnKind.Danger -> t.danger to Color.White
        VuBtnKind.Cta -> t.text to t.bg
    }
    Box(
        modifier = modifier
            .height(h)
            .background(if (enabled) bg else bg.copy(alpha = bg.alpha * 0.4f), shape)
            .clip(shape)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = if (kind == VuBtnKind.Text) 12.dp else 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, maxLines = 1, fontSize = if (h >= 60.dp) 20.sp else 15.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) fg else fg.copy(alpha = 0.5f))
    }
}

/** Вердикт: success (норма) / danger (нехватка, превышение). */
@Composable
internal fun VuVerdict(ok: Boolean, text: String, size: Int = 15) {
    val t = vuColors()
    val c = if (ok) t.success else t.danger
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(20.dp).background(c, CircleShape), contentAlignment = Alignment.Center) {
            Text(if (ok) "✓" else "!", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = t.bg)
        }
        Text(InstructionRef.annotate(text), fontSize = size.sp, fontWeight = FontWeight.SemiBold, color = c, lineHeight = (size * 1.35f).sp)
    }
}

/** Предупреждение (жёлтое): нажатия не хватает, но скорость не снижена. Текст в цвете основного текста (читаем в обеих темах), значок - warning. */
@Composable
internal fun VuWarnVerdict(text: String, size: Int = 15) {
    val t = vuColors()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(20.dp).background(t.warning, CircleShape), contentAlignment = Alignment.Center) {
            Text("!", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
        }
        Text(InstructionRef.annotate(text), fontSize = size.sp, fontWeight = FontWeight.SemiBold, color = t.text, lineHeight = (size * 1.35f).sp)
    }
}

/** Карточка: surface, r16, тень sm. */
@Composable
internal fun VuCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = vuColors()
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.fillMaxWidth().shadow(1.dp, shape).background(t.surface, shape)) { content() }
}

/** Подпись «тег» (ЗАГЛАВНЫЕ, mono, muted). */
@Composable
internal fun VuTag(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    val t = vuColors()
    Text(text.uppercase(), modifier = modifier, fontFamily = VuMono, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Medium, color = color ?: t.muted)
}

/** Подсказка-абзац (13, muted). */
@Composable
internal fun VuHint(text: String, modifier: Modifier = Modifier, color: Color? = null, align: androidx.compose.ui.text.style.TextAlign? = null) {
    val t = vuColors()
    Text(InstructionRef.annotate(text), modifier = modifier, fontSize = 13.sp, lineHeight = 18.sp, color = color ?: t.muted, textAlign = align)
}

/**
 * Строка нормы/результата («Норма плотности во II-м: не менее 68 сек»): пояснительный текст, не поле ввода - 12 sp, приглушённый цвет,
 * число с «сек» моно-шрифтом акцентным цветом, слева тонкий значок «i» в кружке; без «?», рамки и карточки.
 */
@Composable
internal fun VuNormLine(text: String, modifier: Modifier = Modifier) {
    val t = vuColors()
    // число (или диапазон «a–b») с единицей - целиком одним акцентным цветом; регулярка компилируется один раз
    val m = NORM_VALUE_REGEX.find(text)
    val annotated = androidx.compose.ui.text.buildAnnotatedString {
        if (m == null) append(text) else {
            append(text.substring(0, m.range.first))
            pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily = VuMono, fontWeight = FontWeight.SemiBold, color = t.accent))
            append(text.substring(m.range.first, m.range.last + 1))
            pop()
            append(text.substring(m.range.last + 1))
        }
    }
    Row(modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(top = 2.dp).size(14.dp).border(1.dp, t.faint, CircleShape), contentAlignment = Alignment.Center) {
            Text("i", fontFamily = VuMono, fontSize = 9.sp, fontWeight = FontWeight.Medium, color = t.faint)
        }
        Text(annotated, fontSize = 12.sp, lineHeight = 17.sp, color = t.muted)
    }
}

/** Нижняя шторка M3 (r28, грэббер, заголовок 22/500, подзаголовок, кнопка «закрыть», опциональный footer). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VuSheet(
    title: String,
    onDismiss: () -> Unit,
    sub: String? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val t = vuColors()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = t.bg,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = 4.dp)) {
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Medium, color = t.text, lineHeight = 26.sp)
                    if (sub != null) Text(sub, fontSize = 13.sp, color = t.muted, modifier = Modifier.padding(top = 4.dp))
                }
                Box(Modifier.size(48.dp).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Text("✕", fontSize = 18.sp, color = t.muted)
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .separateSheetFromScroll()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
            ) { content() }
            if (footer != null) Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)) { footer() }
        }
    }
}

// ───────────────────────── Лист-бланк ─────────────────────────

/** Лист: surface, рамка 1 borderStrong, r6, тень md. */
@Composable
internal fun VuPaper(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = vuColors()
    val shape = RoundedCornerShape(6.dp)
    Column(modifier.fillMaxWidth().shadow(3.dp, shape).background(t.surface, shape).border(1.dp, t.borderStrong, shape)) { content() }
}

/** Печатный текст бланка (sans 14). */
@Composable
internal fun VuPrint(text: String, size: Int = 14, bold: Boolean = false, muted: Boolean = false, modifier: Modifier = Modifier) {
    val t = vuColors()
    Text(text, modifier = modifier, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, color = if (muted) t.muted else t.text)
}

/**
 * Линейка «____» со вписанным значением: «чернила» - mono 17/600 accent (вписанное), mono 17/700 text (расчётное).
 * [onChange] == null - только показ. Цель нажатия - вся строка (min h30; строка бланка h48).
 */
@Composable
internal fun VuInk(
    value: String,
    modifier: Modifier = Modifier,
    onChange: ((String) -> Unit)? = null,
    calc: Boolean = false,
    placeholder: String = "",
    align: TextAlign = TextAlign.Start,
    keyboard: KeyboardType = KeyboardType.Text,
    maxLen: Int = 40,
) {
    val t = vuColors()
    var focused by remember { mutableStateOf(false) }
    val ink = TextStyle(fontFamily = VuMono, fontSize = 17.sp, fontWeight = if (calc) FontWeight.Bold else FontWeight.SemiBold, color = if (calc) t.text else t.accent, textAlign = align)
    Box(
        modifier = modifier
            .heightIn(min = 30.dp)
            .background(if (focused) t.accentSoft else Color.Transparent)
            .drawBehind {
                val w = 1.5.dp.toPx()
                drawLine(if (focused) t.accent else t.faint, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
            }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        if (onChange == null) {
            Text(value.ifEmpty { placeholder }, style = ink.copy(color = if (value.isEmpty()) t.faint else ink.color, fontSize = if (value.isEmpty()) 13.sp else 17.sp, fontWeight = if (value.isEmpty()) FontWeight.Normal else ink.fontWeight), modifier = Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            BasicTextField(
                value = value,
                onValueChange = { raw ->
                    val v = if (keyboard == KeyboardType.Number) raw.sanitizeIntegerInput(maxLen)
                    else if (keyboard == KeyboardType.Decimal) raw.sanitizeDecimalInput(maxLen) else raw.take(maxLen)
                    onChange(v)
                },
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                singleLine = true,
                textStyle = ink,
                cursorBrush = SolidColor(t.accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.BottomStart) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, fontSize = 13.sp, color = t.faint, maxLines = 1)
                        inner()
                    }
                },
            )
        }
    }
}

/** Строка бланка: min h48, отступы 14, элементы по нижней линии. */
@Composable
internal fun VuFillRow(modifier: Modifier = Modifier, end: Boolean = false, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = if (end) Arrangement.spacedBy(6.dp, Alignment.End) else Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
internal fun VuMiniHelp(onClick: () -> Unit) {
    val t = vuColors()
    Box(Modifier.padding(bottom = 4.dp).size(26.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(18.dp).border(1.dp, t.borderStrong, CircleShape), contentAlignment = Alignment.Center) {
            Text("?", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = t.muted)
        }
    }
}

/** Стиль «обведено» (выбор из напечатанных вариантов): кольцо 2dp accent у выбранного. */
@Composable
internal fun VuCircled(items: List<String>, on: Set<String>, onToggle: (String) -> Unit) {
    val t = vuColors()
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { x ->
            val s = x in on
            Box(
                modifier = Modifier
                    .widthIn(min = 48.dp)
                    .height(48.dp)
                    .border(BorderStroke(2.dp, if (s) t.accent else t.border), RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp))
                    .clickable { onToggle(x) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(x, fontFamily = VuMono, fontSize = 15.sp, fontWeight = if (s) FontWeight.Bold else FontWeight.Medium, color = if (s) t.accent else t.text)
            }
        }
    }
}

/** Вертикальная/горизонтальная линия ячейки таблицы: правая и нижняя границы. */
internal fun Modifier.vuCellBorders(color: Color, right: Boolean = true, bottom: Boolean = true): Modifier = drawBehind {
    val w = 1.dp.toPx()
    if (right) drawLine(color, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, size.height), w)
    if (bottom) drawLine(color, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
}

@Composable
internal fun VuSpacer(h: Dp) = Spacer(Modifier.height(h))

@Composable
internal fun VuRowDivider() {
    val t = vuColors()
    Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))
}

@Suppress("unused")
private val keepWidth = Modifier.width(0.dp)

/**
 * Единое поле времени «ЧЧ:ММ» для всего ВУ-45 (оборот и лицевая): цифровая клавиатура, жёсткая маска ([TimeOfDayInput.mask]),
 * курсор всегда в конце, в запись уходит только пустое или полное корректное значение ([onCommit]).
 * [ink] - стиль «от руки» на бланке; иначе поле шторки с подписью [label].
 */
@Composable
internal fun VuTimeField(
    stored: String,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    ink: Boolean = false,
) {
    val t = vuColors()
    var text by remember(stored) { mutableStateOf(TimeOfDayInput.mask("", TimeOfDayInput.display(stored))) }
    var focused by remember { mutableStateOf(false) }
    val partial = text.isNotEmpty() && text.length < 5
    val style = if (ink) TextStyle(fontFamily = VuMono, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = t.accent, textAlign = TextAlign.Center)
    else TextStyle(fontFamily = VuMono, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = t.text)
    val field = @Composable { mod: Modifier ->
        BasicTextField(
            value = TextFieldValue(text, TextRange(text.length)),
            onValueChange = { tv ->
                val m = TimeOfDayInput.mask(text, tv.text)
                text = m
                TimeOfDayInput.committable(m)?.let { if (it != stored) onCommit(it) }
            },
            modifier = mod.onFocusChanged { focused = it.isFocused },
            singleLine = true,
            textStyle = style,
            cursorBrush = SolidColor(t.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            decorationBox = { inner ->
                Box(contentAlignment = if (ink) Alignment.Center else Alignment.CenterStart) {
                    if (text.isEmpty()) Text("ЧЧ:ММ", style = style.copy(color = t.faint, fontSize = if (ink) 13.sp else 20.sp, fontWeight = FontWeight.Normal))
                    inner()
                }
            },
        )
    }
    if (ink) {
        Box(
            modifier = modifier
                .heightIn(min = 30.dp)
                .background(if (focused) t.accentSoft else Color.Transparent)
                .drawBehind {
                    val w = 1.5.dp.toPx()
                    drawLine(if (partial && !focused) t.danger else if (focused) t.accent else t.faint, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
                }
                .padding(horizontal = 4.dp, vertical = 2.dp),
            contentAlignment = Alignment.BottomCenter,
        ) { field(Modifier.fillMaxWidth()) }
    } else {
        Column(modifier.widthIn(min = 0.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, Modifier.heightIn(min = 24.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (focused) t.accent else t.muted)
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().height(56.dp).background(t.bgSubtle, shape)
                    .border(2.dp, if (partial && !focused) t.danger else if (focused) t.accent else Color.Transparent, shape)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { field(Modifier.weight(1f)) }
        }
    }
}

/**
 * Подсказки станций под полем: список фильтруется по набранному (без учёта регистра), показывается, пока поле в фокусе
 * и набранное не совпало с вариантом целиком. [content] - само поле; выбор из списка или своё значение.
 */
@Composable
internal fun VuStationSuggest(
    value: String,
    suggestions: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    showOnFocus: Boolean = false,
    content: @Composable () -> Unit,
) {
    val t = vuColors()
    var focused by remember { mutableStateOf(false) }
    var dismissed by remember(value) { mutableStateOf(false) }
    // значение на момент получения фокуса: список показывается, когда ввод начался (значение изменилось), а не сразу по фокусу
    var valueAtFocus by remember { mutableStateOf<String?>(null) }
    val showInitialList = showOnFocus && value == valueAtFocus
    val items = remember(value, suggestions, showInitialList) {
        if (showInitialList) suggestions else BrakeStations.filter(suggestions, value)
    }
    val isExact = remember(value, suggestions) { BrakeStations.isExact(suggestions, value) }
    Box(modifier.onFocusChanged { focused = it.hasFocus; if (focused) { dismissed = false; valueAtFocus = value } else valueAtFocus = null }) {
        content()
        if (focused && !dismissed && items.isNotEmpty() &&
            (showInitialList || (value != valueAtFocus && !isExact))) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = { dismissed = true },
                properties = PopupProperties(focusable = false),
                modifier = Modifier.heightIn(max = 240.dp),
                containerColor = t.surface,
            ) {
                items.forEach { n ->
                    DropdownMenuItem(
                        text = { Text(n, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = t.accent, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = { dismissed = true; onPick(n) },
                    )
                }
            }
        }
    }
}

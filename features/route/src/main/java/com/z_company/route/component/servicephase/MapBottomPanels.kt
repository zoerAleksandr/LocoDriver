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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Доля высоты экрана, занимаемая нижней полосой профиля пути. */
internal const val MAP_STRIP_HEIGHT_FRACTION = 0.12f

/** Высота нижней полосы: ~12% экрана, но не меньше 88 dp: в полосе две кнопки по вертикали. */
internal fun mapStripHeight(screenHeight: Dp): Dp = maxOf(88.dp, screenHeight * MAP_STRIP_HEIGHT_FRACTION)

/** Квадратная кнопка внутри полосы: на фоне полосы, без тени. */
@Composable
internal fun StripButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .background(Pst.bgSubtle, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Кнопки полосы по вертикали у правого края: «Развернуть» - вверху, «Скрыть» - внизу. */
@Composable
internal fun StripButtons(expandDescription: String, onExpand: (() -> Unit)?, hideDescription: String, onHide: () -> Unit, height: Dp) {
    Column(
        modifier = Modifier.height(height).padding(vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (onExpand != null) {
            StripButton(expandDescription, onExpand) { PstIcon(PstIcons.Expand, 20.dp, Pst.text) }
        } else {
            Box(Modifier.size(38.dp))
        }
        StripButton(hideDescription, onHide) { PstIcon(PstIcons.ChevronDown, 20.dp, Pst.text) }
    }
}

/**
 * Блок «История поездки» внизу карты (16.12.2026, по слову владельца): заголовок и две кнопки - «Просмотр»
 * (экран графика скорости) и «Запись» (автозапись). Нижняя полоса скорости с карты убрана: текущая и допустимая
 * скорость - компактный блок в правом верхнем углу, история - здесь. [showRecord]/[showView] прячут кнопку,
 * когда она не нужна (просмотр трека без записи, карта без графика); блок без кнопок не показывается вовсе.
 */
@Composable
internal fun TripHistoryBlock(
    recording: Boolean,
    onToggleRecord: () -> Unit,
    onView: () -> Unit,
    modifier: Modifier = Modifier,
    showRecord: Boolean = true,
    showView: Boolean = true,
    modifierRecord: Modifier = Modifier,
    modifierView: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PstIcon(PstIcons.SpeedChart, 18.dp, Pst.accent)
        Text(
            text = "История поездки",
            style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            color = Pst.text,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (showView) {
            PstButton(
                text = "Просмотр",
                onClick = onView,
                kind = PstButtonKind.TONAL,
                height = 36.dp,
                fontSize = 13,
                modifier = modifierView,
            )
        }
        if (showRecord) {
            Row(
                modifier = modifierRecord
                    .height(36.dp)
                    .background(if (recording) Pst.danger else Pst.bgSubtle, RoundedCornerShape(12.dp))
                    .clickable(onClickLabel = if (recording) "Остановить запись" else "Начать запись", onClick = onToggleRecord)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RecordIcon(recording, tint = if (recording) Pst.onAccent else null, iconSize = 20.dp)
                Text(
                    text = if (recording) "Остановить" else "Запись",
                    style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = if (recording) Pst.onAccent else Pst.text,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Кнопка внизу экрана вместо скрытой полосы ([label]: «Профиль»); нажатие возвращает полосу. */
@Composable
internal fun StripShowChip(label: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .height(48.dp)
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .background(Pst.surface, RoundedCornerShape(16.dp))
            .clickable(onClickLabel = description, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        PstIcon(PstIcons.ChevronUp, 20.dp, Pst.text)
        Text(text = label, style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = Pst.text, maxLines = 1)
    }
}

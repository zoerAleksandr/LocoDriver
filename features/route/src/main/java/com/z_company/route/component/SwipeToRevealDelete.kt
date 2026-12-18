package com.z_company.route.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.z_company.core.ui.theme.Shapes
import com.z_company.route.R
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Свайп секции влево раскрывает красный фон с иконкой корзины (по центру) и
 * фиксирует карточку в сдвинутом положении. Карточка не удаляется автоматически:
 * ждём нажатия на фон (тогда вызывается [onDeleteClick] — показывается подтверждение).
 * Тап по самой карточке в раскрытом состоянии возвращает её на место.
 */
@Composable
fun SwipeToRevealDelete(
    modifier: Modifier = Modifier,
    onDeleteClick: () -> Unit,
    closeSignal: Int = 0,
    // compact — для невысоких строк (таймлайн станций): уже кнопка и меньше иконка,
    // чтобы контент не обрезался по высоте.
    compact: Boolean = false,
    // Клик / долгое нажатие по контенту. Если заданы — обрабатываются здесь же,
    // в одном pointerInput со свайпом, чтобы не конфликтовать с горизонтальным
    // драгом (иначе внешний clickable «съедает» жест и свайп не срабатывает).
    // Контент в этом случае НЕ должен иметь собственный clickable.
    onContentClick: (() -> Unit)? = null,
    onContentLongClick: (() -> Unit)? = null,
    // Вертикальный отступ красного фона от краёв карточки. По умолчанию 6dp
    // (карточки секций имеют свой внешний отступ). Для карточек без отступа —
    // передать 0.dp, чтобы фон «Удалить» был ровно высотой карточки.
    backgroundVerticalPadding: androidx.compose.ui.unit.Dp = 6.dp,
    // Идентификатор элемента (например, id маршрута). Состояние свайпа привязано
    // к нему: когда в тот же слот композиции попадает ДРУГОЙ элемент (после удаления
    // соседнего в списке/на главном), offsetX/revealed сбрасываются — иначе новый
    // элемент отрисовывался бы уже в раскрытом («свайпнутом») положении.
    itemKey: Any? = Unit,
    // Свайп ВПРАВО (необязательный): слева проявляется фон с иконкой [rightIconRes]; при протяжке дальше половины
    // кнопки вызывается [onSwipeRight] и карточка сама возвращается на место (действие мгновенное, без подтверждения).
    onSwipeRight: (() -> Unit)? = null,
    rightIconRes: Int = 0,
    rightIconTint: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    rightBackground: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    rightContentDescription: String? = null,
    // true — свайп вправо РАСКРЫВАЕТ кнопку слева и фиксирует карточку открытой (как влево-удалить);
    // действие [onSwipeRight] выполняется нажатием на кнопку, после чего карточка закрывается.
    rightReveal: Boolean = false,
    swipeEnabled: Boolean = true,
    // content получает флаг revealed — на случай если контенту нужно знать состояние.
    content: @Composable (revealed: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val buttonWidth = if (compact) 72.dp else 96.dp
    val buttonWidthPx = with(density) { buttonWidth.toPx() }
    val offsetX = remember(itemKey) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var revealed by remember(itemKey) { mutableStateOf(false) }
    var rightRevealed by remember(itemKey) { mutableStateOf(false) }
    val rightAction by androidx.compose.runtime.rememberUpdatedState(onSwipeRight)

    fun close() {
        revealed = false
        rightRevealed = false
        scope.launch { offsetX.animateTo(0f) }
    }

    // Внешний сигнал (например, отмена в шторке подтверждения) — вернуть карточку на место
    androidx.compose.runtime.LaunchedEffect(closeSignal, swipeEnabled) {
        if (offsetX.value != 0f) close()
    }

    fun open() {
        revealed = true
        scope.launch { offsetX.animateTo(-buttonWidthPx) }
    }

    fun openRight() {
        rightRevealed = true
        scope.launch { offsetX.animateTo(buttonWidthPx) }
    }

    Box(modifier = modifier) {
        // Фон свайпа вправо: показывается только пока карточка сдвинута вправо.
        if (onSwipeRight != null && offsetX.value > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(horizontal = if (compact) 0.dp else 6.dp, vertical = if (compact) 0.dp else backgroundVerticalPadding)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                    .background(
                        if (rightBackground != androidx.compose.ui.graphics.Color.Unspecified) rightBackground
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    )
                    .then(
                        if (rightReveal) Modifier.clickable(enabled = rightRevealed) {
                            rightAction?.invoke()
                            close()
                        } else Modifier,
                    )
                    .padding(start = if (rightReveal) 0.dp else 28.dp),
                contentAlignment = if (rightReveal) Alignment.CenterStart else Alignment.CenterStart,
            ) {
                // в режиме раскрытия иконка по центру кнопки шириной buttonWidth
                if (rightReveal) Box(Modifier.width(buttonWidth).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(rightIconRes),
                        contentDescription = rightContentDescription,
                        tint = if (rightIconTint != androidx.compose.ui.graphics.Color.Unspecified) rightIconTint else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                } else
                Icon(
                    painter = painterResource(rightIconRes),
                    contentDescription = rightContentDescription,
                    tint = if (rightIconTint != androidx.compose.ui.graphics.Color.Unspecified) rightIconTint else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        // Фон: красная кнопка «Удалить» справа.
        // compact — фон занимает всю высоту карточки (без вертикальных отступов).
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(
                    horizontal = if (compact) 0.dp else 6.dp,
                    vertical = if (compact) 0.dp else backgroundVerticalPadding,
                ),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                modifier = Modifier
                    .width(buttonWidth)
                    .fillMaxHeight()
                    // Скругляем только со стороны края экрана (правую), к карточке — встык
                    .clip(
                        androidx.compose.foundation.shape.RoundedCornerShape(
                            topStart = 0.dp, bottomStart = 0.dp,
                            topEnd = 16.dp, bottomEnd = 16.dp
                        )
                    )
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                    .clickable(enabled = revealed && swipeEnabled) {
                        onDeleteClick()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.delete_24px),
                    contentDescription = "Удалить",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(if (compact) 20.dp else 24.dp)
                )
            }
        }

        // Передний план: карточка секции, сдвигается по offsetX
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                // Ключ pointerInput = itemKey: при смене элемента в этом слоте
                // (после удаления соседа в списке) remember(itemKey) создаёт НОВЫЙ
                // offsetX, и детектор жеста обязан перезапуститься, иначе его
                // замыкание продолжит двигать старый Animatable, а .offset{} читает
                // новый — карточка визуально не сдвигается («свайп перестаёт работать»).
                .pointerInput(itemKey, onSwipeRight != null, swipeEnabled) {
                    if (!swipeEnabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val newX = (offsetX.value + dragAmount).coerceIn(-buttonWidthPx, if (onSwipeRight != null) buttonWidthPx else 0f)
                            scope.launch { offsetX.snapTo(newX) }
                        },
                        onDragEnd = {
                            val rightNow = rightAction
                            if (rightNow != null && rightReveal && offsetX.value > buttonWidthPx / 2f) {
                                openRight()
                            } else if (rightNow != null && offsetX.value > buttonWidthPx / 2f) {
                                close()
                                rightNow()
                            } else if (offsetX.value < -buttonWidthPx / 2f) open() else close()
                        }
                    )
                }
                .pointerInput(itemKey, revealed, rightRevealed, onContentClick, onContentLongClick) {
                    detectTapGestures(
                        onTap = {
                            // В раскрытом состоянии тап по контенту — закрыть; иначе — клик
                            if (revealed || rightRevealed) close() else onContentClick?.invoke()
                        },
                        onLongPress = {
                            if (!revealed && !rightRevealed) onContentLongClick?.invoke()
                        }
                    )
                }
        ) {
            content(revealed)
        }
    }
}

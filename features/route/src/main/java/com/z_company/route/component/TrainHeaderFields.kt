package com.z_company.route.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.z_company.core.ui.theme.MonoFont
import com.z_company.core.ui.theme.Shapes
import com.z_company.route.R

@Composable
internal fun TrainHeaderFields(
    distance: String,
    number: String,
    onDistanceChange: (String) -> Unit,
    onNumberChange: (String) -> Unit,
    onChangeNumber: () -> Unit,
    onToggleCategory: () -> Unit,
    onMeasure: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val labelStyle = typography.bodySmall.copy(fontSize = 12.sp)
    val valueStyle = typography.bodyLarge.copy(fontFamily = MonoFont, fontWeight = FontWeight.SemiBold)
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next)
    val focusManager = LocalFocusManager.current
    val keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Right) })
    var numberField by remember { mutableStateOf(TextFieldValue(number, TextRange(number.length))) }

    LaunchedEffect(number) {
        if (numberField.text != number) numberField = TextFieldValue(number, TextRange(number.length))
    }

    val overlap = 10.dp
    val columnGap = 1.dp
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(-overlap)) {
        Row(
            modifier = Modifier
                .zIndex(1f)
                .fillMaxWidth()
                .shadow(2.dp, Shapes.medium)
                .background(colors.secondary, Shapes.medium)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Box(
                    modifier = Modifier.heightIn(min = 28.dp).padding(start = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text("Расстояние", style = labelStyle, color = colors.onSurfaceVariant)
                }
                OutlinedTextFieldApp(
                    modifier = Modifier.fillMaxWidth(),
                    value = distance,
                    onValueChange = onDistanceChange,
                    suffix = {
                        if (distance.isNotBlank()) Text("км", style = typography.bodyMedium, color = colors.onSurfaceVariant)
                    },
                    keyboardOptions = keyboard,
                    keyboardActions = keyboardActions,
                    textStyle = valueStyle,
                    singleLine = true,
                    fieldElevation = 0.dp,
                    colorBackgroundEmptyField = Color.Transparent,
                    colorBackgroundNotEmptyField = Color.Transparent,
                )
            }
            Spacer(Modifier.width(columnGap).height(44.dp).background(colors.outlineVariant))
            Column(Modifier.weight(1f)) {
                Box(
                    modifier = Modifier.heightIn(min = 28.dp).padding(start = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text("Номер", style = labelStyle, color = colors.onSurfaceVariant)
                }
                OutlinedTextFieldApp(
                    modifier = Modifier.fillMaxWidth().onFocusChanged { focus ->
                        numberField = numberField.copy(selection = TextRange(if (focus.isFocused) numberField.text.length else 0))
                    },
                    value = numberField,
                    onValueChange = {
                        numberField = it
                        onNumberChange(it.text)
                    },
                    prefix = {
                        if (number.isNotBlank()) Text("№ ", style = typography.bodyMedium, color = colors.onSurfaceVariant)
                    },
                    suffix = {
                        if (number.isNotBlank()) {
                            Icon(
                                painter = painterResource(R.drawable.info_24px),
                                contentDescription = "Категория поезда",
                                tint = colors.tertiary,
                                modifier = Modifier.clickable(role = Role.Button) {
                                    focusManager.clearFocus()
                                    onToggleCategory()
                                },
                            )
                        }
                    },
                    keyboardOptions = keyboard,
                    keyboardActions = keyboardActions,
                    textStyle = valueStyle,
                    singleLine = true,
                    fieldElevation = 0.dp,
                    colorBackgroundEmptyField = Color.Transparent,
                    colorBackgroundNotEmptyField = Color.Transparent,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(columnGap),
        ) {
            TrainHeaderAction("Измерять", overlap, onMeasure, Modifier.weight(1f))
            TrainHeaderAction(
                label = "Сменить номер",
                overlap = overlap,
                onClick = onChangeNumber,
                modifier = Modifier.weight(1f),
                enabled = numberField.text.isNotBlank(),
            )
        }
    }
}

@Composable
private fun TrainHeaderAction(
    label: String,
    overlap: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val contentColor = if (enabled) colors.primary else colors.onSurfaceVariant
    val shape = Shapes.medium.copy(topStart = CornerSize(0.dp), topEnd = CornerSize(0.dp))
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (enabled) colors.primaryContainer else colors.surfaceBright)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(top = overlap)
            .heightIn(min = 38.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            textAlign = TextAlign.Center,
        )
    }
}

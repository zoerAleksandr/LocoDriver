package com.z_company.route.component.servicephase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Панель длины состава и локомотива с теми же правилами ручного ввода, что на профиле. */
@Composable
internal fun ProfileTrainLengthPanel(
    model: ProfileModel,
    train: ProfileTrain?,
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ProfileBottomPanel(visible, modifier) {
        val focus = LocalFocusManager.current
        key(train?.id ?: model.activeWorkRouteId) {
            TrainLengthContent(model, train) {
                focus.clearFocus()
                onDismiss()
            }
        }
    }
}

@Composable
private fun TrainLengthContent(model: ProfileModel, train: ProfileTrain?, onDismiss: () -> Unit) {
    val data = train?.lengthM?.takeIf { it > 0 }
    if (train == null || data == null) {
        val manualLength = model.trainLengthM(train)
        TrainLengthForm(
            description = when {
                train != null -> "В данных поезда длина не указана. Введите её, чтобы на профиле рисовался весь состав. Если длина появится в данных поезда, будет использоваться она."
                model.activeWorkRouteId != null -> "Длина сохранится до окончания работы по текущей явке."
                else -> "Текущая явка не указана. Длина сохранится до ручного сброса и используется при просмотре карты без явки."
            },
            initialLength = manualLength,
            allowedLength = 10..3000,
            invalidLengthMessage = "Длина — число метров от 10 до 3000.",
            onSave = { model.setManualLength(train?.id, it) },
            onReset = manualLength?.let { { model.setManualLength(train?.id, null) } },
            onDismiss = onDismiss,
        )
        return
    }
    val loco = model.locoLengthM(train)
    val series = model.locoSeriesName(train)
    val inRoute = model.locoInRoute(train)
    val locoCount = model.locoCount(train)
    val unit = if (locoCount > 1) "сплотки" else "локомотива"
    when {
        loco == null && inRoute && series != null -> {
            TrainLengthForm(
                description = "$data м — только состав, без $unit. В справочнике нет длины локомотива серии $series. Введите её (все секции, по осям автосцепок).",
                initialLength = null,
                allowedLength = 5..100,
                invalidLengthMessage = "Длина локомотива — число метров от 5 до 100.",
                onSave = { model.saveLocoSeriesLength(series, it) },
                onDismiss = onDismiss,
            )
        }
        else -> {
            TrainLengthLayout(actions = {
                PstButton("Понятно", onDismiss, height = 40.dp, fontSize = 14)
            }) {
                if (loco != null) {
                    val total = model.trainLengthM(train) ?: data
                    Text(
                        "$total м с учётом $unit.",
                        style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text,
                    )
                }
                val description = when {
                    loco != null && locoCount > 1 -> "Состав — $data м, сплотка ($locoCount лок.) — $loco м."
                    loco != null -> "Состав — $data м, локомотив${series?.let { " $it" } ?: ""} — $loco м."
                    !inRoute -> "$data м — только состав. Локомотива в маршруте нет, его длина не учтена. Добавьте локомотив в маршрут — она учтётся автоматически."
                    locoCount > 1 -> "$data м — только состав. Длина сплотки неизвестна: проверьте серии всех локомотивов сплотки в маршруте."
                    else -> "$data м — только состав. У локомотива в маршруте не указана серия — нельзя определить его длину. Укажите серию в маршруте, и длина подставится из справочника или спросится здесь."
                }
                TrainLengthDescription(description)
            }
        }
    }
}

@Composable
private fun TrainLengthForm(
    description: String,
    initialLength: Int?,
    allowedLength: IntRange,
    invalidLengthMessage: String,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
    onReset: (() -> Unit)? = null,
) {
    var text by remember { mutableStateOf(TextFieldValue(initialLength?.toString().orEmpty())) }
    var error by remember { mutableStateOf(false) }
    TrainLengthLayout(actions = {
        val padding = PaddingValues(horizontal = 12.dp)
        if (onReset != null) {
            PstButton("Сбросить", { onReset(); onDismiss() }, kind = PstButtonKind.TEXT,
                height = 40.dp, contentPadding = padding, fontSize = 14)
        }
        PstButton("Отмена", onDismiss, kind = PstButtonKind.TEXT,
            height = 40.dp, contentPadding = padding, fontSize = 14)
        PstButton(
            "Сохранить",
            {
                val length = text.text.trim().toIntOrNull()
                if (length == null || length !in allowedLength) {
                    error = true
                } else {
                    onSave(length)
                    onDismiss()
                }
            },
            height = 40.dp, contentPadding = padding, fontSize = 14,
        )
    }) {
        PstTextField(
            text, { text = it; error = false }, "Длина, м", Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), mono = true,
            containerColor = Pst.bgSubtle,
        )
        if (error) Text(invalidLengthMessage, style = Pst.sans.copy(fontSize = 13.sp), color = Pst.danger)
        TrainLengthDescription(description)
    }
}

@Composable
private fun TrainLengthLayout(
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Длина поезда", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = actions)
    }
}

@Composable
private fun TrainLengthDescription(text: String) {
    Text(text, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted)
}

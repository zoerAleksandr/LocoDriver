package com.z_company.route.component.servicephase

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.z_company.domain.track.Calibration
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.LiveProfile
import kotlin.math.abs

@Composable
internal fun ProfileCalibrationPanel(
    model: ProfileModel,
    live: LiveProfile,
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ProfileBottomPanel(visible, modifier) {
        CalibrationFields(model, live, onDismiss)
    }
}

@Composable
internal fun ProfileBottomPanel(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.clipToBounds()) {
        AnimatedVisibility(
            visible,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            enter = slideInVertically(tween(160, easing = LinearOutSlowInEasing)) { it } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(160, easing = LinearOutSlowInEasing)) { it } + fadeOut(tween(160)),
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 356.dp).fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Pst.surface,
                border = BorderStroke(1.dp, Pst.border),
                shadowElevation = 2.dp,
                content = content,
            )
        }
    }
}

@Composable
private fun CalibrationFields(model: ProfileModel, live: LiveProfile, onDismiss: () -> Unit) {
    val initial = remember(live.section.id, live.section.axisHash) {
        model.position?.let { KmMarks.toAbs(live.section.kmMarks, it.kmAxis) }?.let(KmMarks::position)
    }
    var km by remember(initial) { mutableStateOf(TextFieldValue(initial?.km?.toString().orEmpty())) }
    var picket by remember(initial) { mutableStateOf(TextFieldValue(initial?.picket?.toString() ?: "1")) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmFar by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    fun clearError() {
        error = null
        confirmFar = false
    }

    fun dismiss() {
        focus.clearFocus()
        onDismiss()
    }

    fun adjustKm(delta: Int) {
        val current = km.text.trim().toIntOrNull()?.takeIf { it >= 0 } ?: initial?.km ?: 0
        val adjusted = (current.toLong() + delta).coerceIn(0, Int.MAX_VALUE.toLong())
        km = TextFieldValue(adjusted.toString())
        clearError()
    }

    fun adjustPicket(delta: Int) {
        val currentKm = km.text.trim().toIntOrNull()?.takeIf { it >= 0 } ?: initial?.km ?: 0
        val currentPicket = picket.text.trim().toIntOrNull()?.takeIf { it in 1..10 } ?: 1
        val index = (currentKm * 10L + currentPicket - 1 + delta).coerceIn(0, Int.MAX_VALUE * 10L + 9)
        km = TextFieldValue((index / 10).toString())
        picket = TextFieldValue((index % 10 + 1).toString())
        clearError()
    }

    fun submit() {
        val kmValue = km.text.trim().toIntOrNull()
        val picketValue = picket.text.trim().ifEmpty { "1" }.toIntOrNull()
        if (kmValue == null || kmValue < 0) {
            error = "Введите номер километра."
            return
        }
        if (picketValue == null || picketValue !in 1..10) {
            error = "Пикет — число от 1 до 10."
            return
        }
        when (val calibration = model.calibrationFor(kmValue + (picketValue - 1) / 10.0)) {
            Calibration.NoPosition -> error = "Положение по GPS пока не определено."
            Calibration.NotOnSection -> error = "Такого километра нет на этом участке."
            is Calibration.Ok -> {
                if (calibration.diffKm > 2.0 && !confirmFar) {
                    error = "Это в ${pstKm(calibration.diffKm)} от места, которое показывает GPS. Нажмите «Привязать» ещё раз, если уверены."
                    confirmFar = true
                } else {
                    model.applyCalibration(calibration.shiftKm)
                    dismiss()
                }
            }
        }
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Уточнить километр", style = Pst.sans.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CalibrationNumberField("Км", "километр", km, { km = it; clearError() }, ::adjustKm, Modifier.weight(1f))
            CalibrationNumberField("Пикет", "пикет", picket, { picket = it; clearError() }, ::adjustPicket, Modifier.weight(1f))
        }
        error?.let {
            Text(it, style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = if (confirmFar) Pst.text else Pst.danger)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            val padding = PaddingValues(horizontal = 8.dp)
            if (abs(model.calibrationKm) > 1e-6) {
                PstButton("Сбросить поправку", {
                    model.resetCalibration()
                    dismiss()
                }, kind = PstButtonKind.TEXT, height = 38.dp, contentPadding = padding, fontSize = 12)
            }
            PstButton("Отмена", ::dismiss, kind = PstButtonKind.TEXT, height = 38.dp, contentPadding = padding, fontSize = 12)
            PstButton("Привязать", ::submit, height = 38.dp, contentPadding = padding, fontSize = 13)
        }
    }
}

@Composable
private fun CalibrationNumberField(
    label: String,
    noun: String,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    adjust: (Int) -> Unit,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PstTextField(
            value, onValueChange, label, Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), mono = true,
            containerColor = Pst.bgSubtle,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PstButton("−", { adjust(-1) },
                modifier = Modifier.weight(1f).semantics { contentDescription = "Уменьшить $noun" },
                kind = PstButtonKind.TONAL, height = 34.dp, contentPadding = PaddingValues(0.dp), fontSize = 16)
            PstButton("+", { adjust(1) },
                modifier = Modifier.weight(1f).semantics { contentDescription = "Увеличить $noun" },
                kind = PstButtonKind.TONAL, height = 34.dp, contentPadding = PaddingValues(0.dp), fontSize = 16)
        }
    }
}

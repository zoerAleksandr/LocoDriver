package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.RestrictionTrackOptions
import com.z_company.domain.track.TrackWarnings
import com.z_company.domain.track.WarningType
import com.z_company.domain.util.generateId
import com.z_company.route.component.HeaderBackTile
import com.z_company.route.component.HeaderTile
import kotlinx.coroutines.launch

/**
 * Единая полноэкранная форма ДУ-61 из поезда, карты и профиля. Место, вид и скорость, путь и границы
 * расположены как отдельные блоки; прокручиваются поля, а основные действия остаются внизу.
 *
 * [kmRequired] - километр начала обязателен (у участка без километровых отметок км не вводится: берётся место целиком).
 * [placeBounds] - границы выбранного места на оси участка (профиль), null - место задано только названием (журнал без участка).
 * [onSave] получает готовое предупреждение; возвращает текст ошибки (форма остаётся открытой) или null.
 */
@Composable
internal fun RestrictionFormSheet(
    sectionId: String,
    place: String,
    existing: TrackWarning? = null,
    kmRequired: Boolean = true,
    placeBounds: Pair<Double, Double>? = null,
    prefillStart: Pair<String, String>? = null,
    hint: String? = null,
    trackOptions: RestrictionTrackOptions? = null,
    checkingTracks: Boolean = false,
    titleOverride: String? = null,
    preserveExistingKmWhenUntouched: Boolean = false,
    placeChoices: List<WarningPlace> = emptyList(),
    onSave: suspend (TrackWarning) -> String?,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    fun fromAbs(abs: Double?): Pair<String, String>? = abs?.let { TrackWarnings.split(it) }?.let { (k, p) -> k.toString() to p.toString() }
    val oneSection = existing?.let { it.startAbsKm != null && it.endAbsKm != null && kotlin.math.abs(it.endAbsKm!! - it.startAbsKm!! - 0.1) < 1e-6 } == true
    val (sk, sp) = remember(existing?.id) { existing?.let { fromAbs(it.startAbsKm) } ?: prefillStart ?: ("" to "") }
    val (ek, ep) = remember(existing?.id) { if (existing != null && !oneSection) fromAbs(existing.endAbsKm) ?: ("" to "") else ("" to "") }
    var type by remember { mutableStateOf(existing?.type ?: WarningType.SPEED) }
    var newPlace by remember(existing?.id, place) { mutableStateOf<WarningPlace?>(null) }
    var showPlaceChoices by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(TextFieldValue(existing?.speedKmh?.toString() ?: "")) }
    var startKm by remember { mutableStateOf(TextFieldValue(sk)) }
    var startPk by remember { mutableStateOf(TextFieldValue(sp)) }
    var endKm by remember { mutableStateOf(TextFieldValue(ek)) }
    var endPk by remember { mutableStateOf(TextFieldValue(ep)) }
    var note by remember { mutableStateOf(TextFieldValue(existing?.note ?: "")) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var trackLabel by remember(existing?.id, place, trackOptions) {
        mutableStateOf(if (existing != null) existing.trackLabel else trackOptions?.defaultLabel)
    }
    val numeric = KeyboardOptions(keyboardType = KeyboardType.Number)
    val noEnd = endKm.text.isBlank()

    fun save() {
        if (checkingTracks || saving) return
        if (existing == null && trackOptions != null && trackLabel !in trackOptions.labels) {
            error = "Выберите путь."
            return
        }
        var aAbs: Double? = null
        var bAbs: Double? = null
        if (kmRequired) {
            val k1 = startKm.text.trim().toIntOrNull()
            val p1 = startPk.text.trim().ifEmpty { "1" }.toIntOrNull()
            val k2 = if (noEnd) k1 else endKm.text.trim().toIntOrNull()
            val p2 = if (noEnd) p1 else endPk.text.trim().ifEmpty { "1" }.toIntOrNull()
            if (k1 == null || k1 < 0) { error = "Введите километр начала."; return }
            if (k2 == null || k2 < 0) { error = "Конец: введите километр или оставьте поля пустыми."; return }
            if (p1 == null || p2 == null || p1 !in 1..10 || p2 !in 1..10) { error = "Пикет — число от 1 до 10."; return }
            aAbs = TrackWarnings.absKm(k1, p1)
            // конец не указан или совпал с началом - предупреждение действует на одном пикете (100 м)
            bAbs = TrackWarnings.absKm(k2, p2).let { if (noEnd || it == aAbs) aAbs + 0.1 else it }
        }
        if (preserveExistingKmWhenUntouched && existing != null && newPlace == null &&
            startKm.text == sk && startPk.text == sp && endKm.text == ek && endPk.text == ep
        ) {
            aAbs = existing.startAbsKm
            bAbs = existing.endAbsKm
        }
        val speedV = speed.text.trim().toIntOrNull()
        if (type == WarningType.SPEED && (speedV == null || speedV !in 1..200)) { error = "Введите ограничение скорости, км/ч."; return }
        if (type == WarningType.OTHER && note.text.isBlank()) { error = "Напишите примечание."; return }
        val bounds = newPlace?.let { it.startKm to it.endKm } ?: placeBounds
        val startRel = bounds?.first ?: existing?.startRelKm ?: 0.0
        val endRel = bounds?.let { if (it.second - it.first < 0.0999) it.first + 0.1 else it.second } ?: existing?.endRelKm ?: 0.0
        val w = TrackWarning(
            id = existing?.id ?: generateId(), sectionId = existing?.sectionId ?: sectionId,
            startAbsKm = aAbs, endAbsKm = bAbs, startRelKm = startRel, endRelKm = endRel,
            type = type, speedKmh = if (type == WarningType.SPEED) speedV else null,
            note = note.text.trim(), place = newPlace?.title ?: existing?.place ?: place, trackLabel = trackLabel,
        )
        saving = true
        scope.launch {
            try {
                error = onSave(w)
            } finally {
                saving = false
            }
        }
    }

    val scroll = rememberScrollState()
    val screenTitle = titleOverride ?: if (existing != null) "Редактировать предупреждение" else "Новое предупреждение"
    FollowDeviceOrientation()
    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !saving,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            Modifier.fillMaxSize().background(Pst.bg)
                .statusBarsPadding().navigationBarsPadding().imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeaderBackTile(onClick = { if (!saving) onDismiss() })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (existing == null) {
                        Text("ДУ-61", color = Pst.accent, style = Pst.mono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
                    }
                    Text(screenTitle, style = Pst.sans.copy(fontSize = 21.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                }
            }

            Column(
                Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(scroll)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.weight(1f).heightIn(min = 52.dp)
                            .background(Pst.surface, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text((newPlace?.title ?: existing?.place ?: place).ifBlank { "Не указано" },
                            style = Pst.sans.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                    }
                    if (placeChoices.isNotEmpty()) {
                        HeaderTile(
                            onClick = { showPlaceChoices = true }, description = "Изменить место",
                            size = 52.dp, enabled = !saving,
                        ) {
                            PstIcon(PstIcons.Edit, 20.dp, Pst.accent, description = "Изменить место")
                        }
                    }
                }

                RestrictionFormSection("Предупреждение") {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val compact = maxWidth < 320.dp || LocalDensity.current.fontScale > 1.3f
                        val kindField: @Composable (Modifier) -> Unit = { modifier ->
                            RestrictionKindPicker(type, modifier) { type = it; error = null }
                        }
                        val speedField: @Composable (Modifier) -> Unit = { modifier ->
                            PstTextField(speed, { speed = it; error = null }, "Скорость, км/ч",
                                modifier, keyboardOptions = numeric, mono = true, containerColor = Pst.bgSubtle)
                        }
                        if (type != WarningType.SPEED) kindField(Modifier.fillMaxWidth())
                        else if (compact) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                kindField(Modifier.fillMaxWidth())
                                speedField(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                kindField(Modifier.weight(1.45f))
                                speedField(Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (trackOptions != null || checkingTracks || trackLabel != null) {
                    RestrictionFormSection("Путь") {
                        if (trackOptions != null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                trackOptions.labels.forEach { label ->
                                    PstButton(label, { trackLabel = label; error = null },
                                        kind = if (trackLabel == label) PstButtonKind.FILLED else PstButtonKind.TONAL,
                                        height = 48.dp)
                                }
                            }
                        } else {
                            val text = if (checkingTracks) "Проверяем пути для этого места…" else trackLabel.orEmpty()
                            Text(text, style = Pst.sans.copy(fontSize = 14.sp), color = Pst.textMuted)
                        }
                    }
                }

                RestrictionFormSection("Границы") {
                    if (kmRequired) {
                        hint?.let { Text(it, style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted) }
                        RestrictionBoundaryFields(
                            title = "Начало", km = startKm, picket = startPk,
                            onKm = { startKm = it; error = null }, onPicket = { startPk = it; error = null },
                        )
                        RestrictionBoundaryFields(
                            title = "Конец · необязательно", km = endKm, picket = endPk,
                            onKm = { endKm = it; error = null }, onPicket = { endPk = it; error = null },
                        )
                        if (noEnd) Text("Без конца действует один пикет (100 м).",
                            style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted)
                    } else {
                        Text("У участка нет километровой привязки — предупреждение займёт весь выбранный отрезок.",
                            style = Pst.sans.copy(fontSize = 14.sp), color = Pst.textMuted)
                    }
                }

                RestrictionFormSection("Примечание") {
                    PstTextField(note, { note = it; error = null },
                        if (type == WarningType.OTHER) "Описание предупреждения" else "Необязательно",
                        modifier = Modifier.fillMaxWidth(), singleLine = false, containerColor = Pst.bgSubtle)
                }
                if (existing != null && onDelete != null) {
                    PstButton("Удалить предупреждение", onDelete, kind = PstButtonKind.DANGER,
                        enabled = !saving, height = 48.dp, modifier = Modifier.fillMaxWidth())
                }
            }

            if (showPlaceChoices) {
                WhereSheet(
                    leg = null, places = placeChoices.map { WhereItem(it.title, it.isStation) },
                    hint = "Выберите станцию или перегон.", onOther = null,
                    onPick = { index ->
                        val chosen = placeChoices[index]
                        if (chosen.title != (newPlace?.title ?: existing?.place ?: place)) {
                            newPlace = chosen
                            if (kmRequired) {
                                startKm = TextFieldValue(""); startPk = TextFieldValue("")
                                endKm = TextFieldValue(""); endPk = TextFieldValue("")
                            }
                            error = null
                        }
                        showPlaceChoices = false
                    },
                    onClose = { showPlaceChoices = false },
                )
            }

            Du61BottomActions(
                message = error?.let { msg ->
                    { Text(msg, style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 17.sp), color = Pst.danger) }
                },
            ) {
                PstButton("Отмена", onDismiss, kind = PstButtonKind.TONAL, enabled = !saving,
                    height = 52.dp, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp))
                PstButton(if (saving) "Сохраняем…" else "Сохранить", ::save, kind = PstButtonKind.CTA,
                    enabled = !checkingTracks && !saving, height = 52.dp, modifier = Modifier.weight(1.4f),
                    contentPadding = PaddingValues(horizontal = 8.dp))
            }
        }
    }
}

@Composable
private fun RestrictionFormSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
        content()
    }
}

@Composable
private fun RestrictionKindPicker(type: WarningType, modifier: Modifier, onPick: (WarningType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        PstButton(type.title + " ▾", { open = true }, modifier = Modifier.fillMaxWidth(),
            kind = PstButtonKind.TONAL, height = 56.dp, maxLines = 2,
            contentPadding = PaddingValues(horizontal = 10.dp))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Pst.surface) {
            WarningType.entries.forEach { kind ->
                DropdownMenuItem(
                    text = { Text(kind.title, style = Pst.sans.copy(fontSize = 15.sp), color = if (kind == type) Pst.accent else Pst.text) },
                    onClick = { onPick(kind); open = false },
                )
            }
        }
    }
}

@Composable
private fun RestrictionBoundaryFields(
    title: String, km: TextFieldValue, picket: TextFieldValue,
    onKm: (TextFieldValue) -> Unit, onPicket: (TextFieldValue) -> Unit,
) {
    val numeric = KeyboardOptions(keyboardType = KeyboardType.Number)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = Pst.textMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PstTextField(km, onKm, "Км", Modifier.weight(1f), keyboardOptions = numeric, mono = true, containerColor = Pst.bgSubtle)
            PstTextField(picket, onPicket, "Пикет", Modifier.weight(1f), keyboardOptions = numeric, mono = true, containerColor = Pst.bgSubtle)
        }
    }
}

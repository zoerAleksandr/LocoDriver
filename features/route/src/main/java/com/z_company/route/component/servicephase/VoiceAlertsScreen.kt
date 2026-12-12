package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.z_company.domain.track.VoiceCategory
import com.z_company.domain.track.VoiceCategorySettings
import com.z_company.domain.track.VoiceRepeat
import com.z_company.domain.track.VoiceTriggers

/**
 * «Настройка голоса»: отдельный экран (вертикальное и горизонтальное положение) с настройками по категориям ([VoiceCategory]):
 * включение, «за сколько предупреждать», «с повторами» (переключатель) и шаги повторов — мультивыбор из доступных для
 * выбранного главного расстояния ([VoiceTriggers.repeatOptions]). Общий переключатель «Озвучка» включает/выключает все
 * категории сразу (с сохранением). Настройки хранятся в [WarningVoiceSettings]; «Проверить» играет собственный [WarningVoice].
 */
@Composable
internal fun VoiceAlertsScreen(onDismiss: () -> Unit) {
    FollowDeviceOrientation()
    val context = LocalContext.current
    val settings = remember { WarningVoiceSettings(context) }
    val testVoice = remember { WarningVoice(context, settings) }
    DisposableEffect(Unit) { onDispose { testVoice.shutdown() } }
    var master by remember { mutableStateOf(settings.enabled) }
    var tick by remember { mutableStateOf(0) } // перечитать карточки категорий после смены мастера
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().background(Pst.bg).statusBarsPadding().navigationBarsPadding(),
        ) {
            com.z_company.route.component.ScreenHeader(
                title = "Настройка голоса",
                navigation = { com.z_company.route.component.HeaderBackTile(onDismiss) },
            )
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Озвучка", style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                            Text(
                                "Голосовые оповещения в поездке: предупреждения, переезды, пробы тормозов, постоянные скорости, стоянка.",
                                style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
                            )
                        }
                        Switch(checked = master, onCheckedChange = { on ->
                            master = on
                            settings.enabled = on
                            // Мастер включает/выключает все категории сразу (с сохранением).
                            VoiceCategory.entries.forEach { c ->
                                settings.setCategory(c, settings.category(c).copy(enabled = on))
                            }
                            tick++
                        }, colors = SwitchDefaults.colors(checkedTrackColor = Pst.accent))
                    }
                }
                if (!master) {
                    Text(
                        "Озвучка выключена — оповещений не будет.",
                        style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted,
                    )
                }
                VoiceCategory.entries.forEach { c -> CategoryCard(settings, c, tick) }
                DwellCard(settings, tick)
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PstButton("Проверить", testVoice::playPreview,
                    kind = PstButtonKind.TONAL, modifier = Modifier.fillMaxWidth())
                PstButton("Готово", onDismiss, kind = PstButtonKind.CTA, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** «Стоянка»: выбор порогов «Мы стоим уже N минут» (мультивыбор; пусто - выключено). */
@Composable
private fun DwellCard(settings: WarningVoiceSettings, tick: Int) {
    var selected by remember(tick) { mutableStateOf(settings.dwellMinutes().toSet()) }
    Column(
        modifier = Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Стоянка",
            style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            color = if (selected.isEmpty()) Pst.textMuted else Pst.text,
        )
        Text(
            if (selected.isEmpty()) "Выключено — выберите, о какой стоянке сообщать."
            else "«Мы стоим уже N минут» — один раз за стоянку, по каждому выбранному порогу.",
            style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            com.z_company.domain.track.WarnPhrases.DWELL_MINUTES.forEach { m ->
                val on = m in selected
                Text(
                    "$m мин",
                    style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = if (on) Pst.onAccent else Pst.text,
                    modifier = Modifier
                        .background(if (on) Pst.accent else Pst.bgSubtle, RoundedCornerShape(12.dp))
                        .clickable {
                            selected = if (m in selected) selected - m else selected + m
                            settings.setDwellMinutes(selected.toList())
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CategoryCard(settings: WarningVoiceSettings, c: VoiceCategory, tick: Int) {
    var cs by remember(c, tick) { mutableStateOf(settings.category(c)) }
    fun save() { settings.setCategory(c, cs) }
    Column(
        modifier = Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(c.title, style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                color = if (cs.enabled) Pst.text else Pst.textMuted, modifier = Modifier.weight(1f))
            Switch(checked = cs.enabled, onCheckedChange = { cs = cs.copy(enabled = it); save() },
                colors = SwitchDefaults.colors(checkedTrackColor = Pst.accent))
        }
        if (!cs.enabled) {
            val hint = if (c == VoiceCategory.BRAKE_TESTS && settings.enabled) {
                "Звучат только напоминания о пробах, для которых включено «Напоминать всегда»."
            } else "Выключено — оповещений этой категории не будет."
            Text(hint, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
            return@Column
        }
        if (c == VoiceCategory.BRAKE_TESTS) {
            Text("Дистанция и повторы - для сообщения о приближении к месту пробы; о перегоне и на месте звучит по одному разу.",
                style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
        }
        SmallCaps2("ЗА СКОЛЬКО ПРЕДУПРЕЖДАТЬ")
        ChipRow(listOf(500, 1000, 1500, 2000, 3000), selected = cs.distanceM, label = ::distanceLabel) { d ->
            // Смена главного расстояния сбрасывает выбранные шаги (недоступные для нового главного не показываются).
            cs = cs.copy(distanceM = d, repeat = VoiceRepeat.Distance(listOf(VoiceTriggers.repeatOptions(d).first())))
            save()
        }
        // «С повторами / Без повторов» — сегментный переключатель с текстом внутри; без повторов чипы неактивны.
        val withRepeats = cs.repeat !is VoiceRepeat.Once
        androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
        SegToggle("Без повторов", "С повторами", withRepeats) { on ->
            cs = cs.copy(repeat = if (on) VoiceRepeat.Distance(listOf(VoiceTriggers.repeatOptions(cs.distanceM).first()))
                else VoiceRepeat.Once)
            save()
        }
        if (withRepeats) {
            Text("Повторы звучат только в движении.", style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
        }
        // Повторы взаимоисключающие: выбор по времени сбрасывает расстояние и наоборот (repeat заменяется целиком).
        SmallCaps2(if (withRepeats) "ПОВТОРИТЬ ПО ВРЕМЕНИ" else "ПО ВРЕМЕНИ (ВЫКЛЮЧЕНО)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(30, 60).forEach { sec ->
                val on = cs.repeat is VoiceRepeat.Time && (cs.repeat as VoiceRepeat.Time).intervalSec == sec
                ChipDisabled(!withRepeats, on, "$sec с") { cs = cs.copy(repeat = VoiceRepeat.Time(sec)); save() }
            }
        }
        val options = VoiceTriggers.repeatOptions(cs.distanceM)
        val selected = (cs.repeat as? VoiceRepeat.Distance)?.steps?.toSet() ?: emptySet()
        SmallCaps2(if (withRepeats) "ПОВТОРИТЬ ПО РАССТОЯНИЮ" else "ПО РАССТОЯНИЮ (ВЫКЛЮЧЕНО)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { step ->
                val on = step in selected
                ChipDisabled(!withRepeats, on, distanceLabel(step)) { toggleStep(cs, step) { cs = it; save() } }
            }
        }
    }
}

/** Сегментный переключатель «Без повторов | С повторами» с текстом внутри. */
@Composable
private fun SegToggle(offLabel: String, onLabel: String, on: Boolean, onPick: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Pst.bgSubtle, RoundedCornerShape(12.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        listOf(offLabel to false, onLabel to true).forEach { (label, value) ->
            val selected = value == on
            Text(
                label,
                style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = if (selected) Pst.onAccent else Pst.textMuted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .background(if (selected) Pst.accent else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
                    .clickable { onPick(value) }
                    .padding(vertical = 8.dp),
            )
        }
    }
}

/** Чип, деактивируемый общим переключателем повторов. */
@Composable
private fun ChipDisabled(disabled: Boolean, on: Boolean, label: String, onPick: () -> Unit) {
    Text(
        label,
        style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        color = if (disabled) Pst.textMuted else if (on) Pst.onAccent else Pst.text,
        modifier = Modifier
            .background(if (on && !disabled) Pst.accent else Pst.bgSubtle.copy(alpha = if (disabled) 0.55f else 1f), RoundedCornerShape(12.dp))
            .then(if (disabled) Modifier else Modifier.clickable(onClick = onPick))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        maxLines = 1,
    )
}

/** Мультивыбор шагов повторов — любое количество из доступных для главного расстояния. */
private fun toggleStep(cs: VoiceCategorySettings, step: Int, set: (VoiceCategorySettings) -> Unit) {
    val current = (cs.repeat as? VoiceRepeat.Distance)?.steps?.toMutableList() ?: mutableListOf()
    if (step in current) {
        current.remove(step)
        // Сняли последний шаг — повторы нечему играть: остаёмся «с повторами» без шагов равнозначно «один раз».
        set(cs.copy(repeat = if (current.isEmpty()) VoiceRepeat.Once else VoiceRepeat.Distance(current)))
    } else {
        current += step
        set(cs.copy(repeat = VoiceRepeat.Distance(current.sortedDescending())))
    }
}

private fun distanceLabel(d: Int): String =
    if (d >= 1000) "${d / 1000.0}".replace('.', ',').removeSuffix(",0") + " км" else "$d м"

@Composable
private fun ChipRow(values: List<Int>, selected: Int, label: (Int) -> String, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        values.forEach { v ->
            val on = v == selected
            Text(
                label(v),
                style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = if (on) Pst.onAccent else Pst.text,
                modifier = Modifier
                    .background(if (on) Pst.accent else Pst.bgSubtle, RoundedCornerShape(12.dp))
                    .clickable { onPick(v) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SmallCaps2(text: String) {
    Text(text, style = Pst.mono.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = Pst.textMuted)
}

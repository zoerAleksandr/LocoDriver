package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.z_company.domain.track.WarnPhrases

/**
 * «Настройка голоса»: отдельный экран (вертикальное и горизонтальное положение) с настройками по категориям ([VoiceCategory]):
 * включение, за сколько предупреждать, повтор (один раз / по времени / по расстоянию). Открывается из настроек карты и с профиля
 * (кнопка с иконкой звука). Настройки хранятся в [WarningVoiceSettings]; «Проверить» играет собственный [WarningVoice].
 */
@Composable
internal fun VoiceAlertsScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { WarningVoiceSettings(context) }
    val testVoice = remember { WarningVoice(context, settings) }
    DisposableEffect(Unit) { onDispose { testVoice.shutdown() } }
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
                // Общий переключатель: глушит все категории разом (как «Озвучка включена» в шторке ДУ-61).
                Column(
                    modifier = Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Озвучка", style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                            Text(
                                "Голосовые оповещения в поездке: предупреждения, переезды, пробы тормозов, постоянные скорости.",
                                style = Pst.sans.copy(fontSize = 12.sp, lineHeight = 16.sp), color = Pst.textMuted,
                            )
                        }
                        Switch(checked = settings.enabled, onCheckedChange = { settings.enabled = it },
                            colors = SwitchDefaults.colors(checkedTrackColor = Pst.accent))
                    }
                }
                VoiceCategory.entries.forEach { c -> CategoryCard(settings, c) }
                Text(
                    "Предзаписанный голос работает на любом телефоне, без интернета. Настройки скорости речи и голоса TTS влияют только на свободный текст.",
                    style = Pst.sans.copy(fontSize = 11.sp, lineHeight = 15.sp), color = Pst.textMuted,
                )
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PstButton("Проверить", { testVoice.apply(); testVoice.speak(WarnPhrases.speedLimit(45, 5, 40)) },
                    kind = PstButtonKind.TONAL, modifier = Modifier.fillMaxWidth())
                PstButton("Готово", onDismiss, kind = PstButtonKind.CTA, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CategoryCard(settings: WarningVoiceSettings, c: VoiceCategory) {
    var cs by remember(c) { mutableStateOf(settings.category(c)) }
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
            Text("Выключено — оповещений этой категории не будет.", style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
            return@Column
        }
        SmallCaps2("ЗА СКОЛЬКО ПРЕДУПРЕЖДАТЬ")
        ChipRow(listOf(500, 1000, 1500, 2000, 3000), selected = cs.distanceM, label = ::distanceLabel) { d ->
            cs = cs.copy(distanceM = d); save()
        }
        SmallCaps2("ПОВТОР")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RepeatChip(cs, once = true, label = "Один раз") { cs = cs.copy(repeat = VoiceRepeat.Once); save() }
            listOf(15, 30, 60).forEach { sec ->
                RepeatChip(cs, timeSec = sec, label = "$sec с") { cs = cs.copy(repeat = VoiceRepeat.Time(sec)); save() }
            }
            RepeatChip(cs, dist = 500 to 200, label = "0,5 км + 200 м") {
                cs = cs.copy(repeat = VoiceRepeat.Distance(500, 200)); save()
            }
            RepeatChip(cs, dist = 1000 to 500, label = "1 км + 0,5 км") {
                cs = cs.copy(repeat = VoiceRepeat.Distance(1000, 500)); save()
            }
            RepeatChip(cs, dist = 300 to 100, label = "300 м + 100 м") {
                cs = cs.copy(repeat = VoiceRepeat.Distance(300, 100)); save()
            }
        }
    }
}

private fun distanceLabel(d: Int): String =
    if (d >= 1000) "${d / 1000.0}".replace('.', ',').removeSuffix(",0") + " км" else "$d м"

/** Чип выбора: выбран, если совпадает политика повтора (любой из заданных вариантов). */
@Composable
private fun RepeatChip(
    cs: VoiceCategorySettings,
    once: Boolean = false,
    timeSec: Int = 0,
    dist: Pair<Int, Int>? = null,
    label: String,
    onPick: () -> Unit,
) {
    val on = when {
        once -> cs.repeat is VoiceRepeat.Once
        timeSec > 0 -> cs.repeat is VoiceRepeat.Time && (cs.repeat as VoiceRepeat.Time).intervalSec == timeSec
        dist != null -> cs.repeat is VoiceRepeat.Distance &&
            (cs.repeat as VoiceRepeat.Distance).step1M == dist.first &&
            (cs.repeat as VoiceRepeat.Distance).step2M == dist.second
        else -> false
    }
    Text(
        label,
        style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        color = if (on) Pst.onAccent else Pst.text,
        modifier = Modifier
            .background(if (on) Pst.accent else Pst.bgSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onPick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        maxLines = 1,
    )
}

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

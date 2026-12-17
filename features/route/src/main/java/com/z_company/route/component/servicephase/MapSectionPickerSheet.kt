package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.track.SectionSummary

/**
 * Шторка выбора участка на карте (SCREEN_SPECS §6.9, «Выбор участка на карте») — один экран, только участки:
 * «Рядом с вами» — участки перегона по положению; «Мои участки» — созданные пользователем (плечи обслуживания:
 * станции определяются, маршрут и профиль собираются из участков справочника); «Все участки» — справочник с поиском.
 * Выбранный участок сам становится маршрутом карты — станции, перегоны, профиль и «Цель» («участок = плечо»).
 * Не нашёлся нужный — «Создать свой участок» внизу: редактор поверх карты. Созданное сохраняется в «Моих участках».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapSectionPickerSheet(
    /** Участки перегона по положению; null — ещё считаются. */
    near: List<SectionOption>?,
    /** Справочник всех участков; null — загружается (или не загрузился — тогда [summariesFailed]). */
    summaries: List<SectionSummary>?,
    summariesFailed: Boolean,
    /** Созданные пользователем участки (плечи). */
    phases: List<ServicePhase>,
    selectedId: String?,
    selectedSectionId: String?,
    onPickSection: (id: String) -> Unit,
    onSelectPhase: (ServicePhase) -> Unit,
    onCreate: (() -> Unit)?,
    /** Сменить маршрут показанного своего участка (определённого плеча); null — нельзя. */
    onChangeRoute: (() -> Unit)? = null,
    /** «По факту» (17.12.2026): снять выбор участка/плеча — участок подбирается по положению молча; null — нельзя. */
    onUseFact: (() -> Unit)? = null,
    /** «По факту» активно (выбор снят кнопкой): строка подсвечена. */
    factActive: Boolean = false,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Pst.bg,
        scrimColor = BottomSheetDefaults.ScrimColor,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { PstGrabber() },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            PstSheetHeader(title = "Участок на карте", onClose = onDismiss, subtitle = "Маршрут, станции и профиль — по выбранному участку")
            LazyColumn(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = 560.dp)
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (onChangeRoute != null) {
                    item(key = "change-route") { ChangeRouteRow(onClick = onChangeRoute) }
                }
                if (onUseFact != null) {
                    item(key = "use-fact") {
                        SectionPickerRow(
                            name = "По факту · участок по положению",
                            subtitle = "Без выбранного участка — берётся тот, что у текущего места",
                            selected = factActive || (selectedId == null && selectedSectionId == null),
                        ) { onUseFact() }
                    }
                }
                if (near != null && near.isNotEmpty()) {
                    item(key = "near-title") { PickerGroupTitle("Рядом с вами") }
                    val bySection = near.groupBy { it.section.id }
                    items(bySection.entries.toList(), key = { "near:${it.key}" }) { (_, options) ->
                        val first = options.first()
                        val mine = options.count { it.leg != null }
                    SectionPickerRow(
                        name = first.section.name,
                        subtitle = sectionRowSubtitle(first.section.lengthKm, mine),
                        // При активном «По факту» участок не «выбран» - он просто показан по положению: подсветки нет.
                        selected = !factActive && first.section.id == selectedSectionId,
                    ) { onPickSection(first.section.id) }
                    }
                }
                if (phases.isNotEmpty()) {
                    item(key = "mine-title") { PickerGroupTitle("Мои участки") }
                    items(phases, key = { "mine:${it.id}" }) { p ->
                        SectionPickerRow(
                            name = "${p.departureStation} — ${p.arrivalStation}",
                            subtitle = null,
                            trailing = "${p.distance} км",
                            selected = p.id == selectedId,
                            icon = PstIcons.Shoulder,
                        ) { onSelectPhase(p) }
                    }
                }
                item(key = "all-title") { PickerGroupTitle("Все участки") }
                if (summaries == null && !summariesFailed) {
                    item(key = "all-loading") { PickerHintRow("Загружаем справочник участков…", spinner = true) }
                } else if (summariesFailed) {
                    item(key = "all-failed") { PickerHintRow("Справочник не загрузился — проверьте интернет и откройте шторку снова.") }
                } else {
                    val nearIds = near.orEmpty().mapTo(hashSetOf()) { it.section.id }
                    val listed = summaries.orEmpty().filter { it.id !in nearIds }
                    if (listed.isEmpty()) {
                        item(key = "all-empty") {
                            PickerHintRow(if (nearIds.isEmpty()) "Участков пока нет." else "Других участков в справочнике нет.")
                        }
                    } else {
                        items(listed, key = { "all:${it.id}" }) { s ->
                            SectionPickerRow(
                                name = s.name,
                                subtitle = sectionRowSubtitle(s.lengthKm, 0),
                                selected = !factActive && s.id == selectedSectionId,
                            ) { onPickSection(s.id) }
                        }
                    }
                }
                if (phases.isEmpty() && near.orEmpty().isEmpty() && summaries.orEmpty().isEmpty() && !summariesFailed) {
                    item(key = "empty-hint") {
                        PickerHintRow("Создайте свой участок: напишите станции — приложение определит их на карте и проложит маршрут.")
                    }
                }
            }
            if (onCreate != null) {
                PstSheetFooter {
                    PstButton("Создать свой участок", onCreate, kind = PstButtonKind.CTA, height = 48.dp, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** «N км» и — если по участку идут свои — сколько их; без ног расстояние и так говорит всё. */
private fun sectionRowSubtitle(lengthKm: Double?, mine: Int): String? = when {
    mine > 0 && lengthKm != null -> "${formatKm(lengthKm)} · ${legsCount(mine)}"
    mine > 0 -> legsCount(mine)
    lengthKm != null && lengthKm > 0.0 -> formatKm(lengthKm)
    else -> null
}

private fun formatKm(km: Double): String =
    (kotlin.math.round(km * 10) / 10).toString().replace('.', ',') + " км"

/** Строка «Сменить маршрут» — к показанному своему участку (определённому плечу). */
@Composable
private fun ChangeRouteRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(12.dp))
            .background(Pst.surface, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Сменить маршрут", onClick = onClick)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PstIcon(PstIcons.Swap, 18.dp, Pst.accent)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("Сменить маршрут", style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.accent)
            Text("Те же станции, другой путь", style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
        }
        PstIcon(PstIcons.ChevronRight, 18.dp, Pst.textFaint)
    }
}

/** Строка участка: имя, подпись (расстояние · свои участки по нему) или расстояние справа. */
@Composable
private fun SectionPickerRow(
    name: String,
    subtitle: String?,
    selected: Boolean,
    trailing: String? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector = PstIcons.SpeedChart,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(if (selected) Pst.accentSoft else Pst.surface, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PstIcon(icon, 18.dp, Pst.accent)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                name,
                style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(subtitle, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) Text(trailing, style = Pst.mono.copy(fontSize = 12.sp), color = Pst.textMuted)
    }
}

/** Служебная строка списка: подсказка, при [spinner] — с индикатором загрузки. */
@Composable
private fun PickerHintRow(text: String, spinner: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (spinner) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Pst.accent)
        Text(text, style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Pst.textMuted)
    }
}

@Composable
private fun PickerGroupTitle(text: String) {
    Text(
        text, style = Pst.sans.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Pst.textMuted,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

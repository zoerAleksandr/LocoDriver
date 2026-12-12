package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.FactRoute
import com.z_company.domain.track.restrictionPlaceWithTrack
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.TrackWarnings
import com.z_company.domain.track.WarningType
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.RestrictionReport
import java.util.UUID

/** Станция или перегон участка, из которого создаётся предупреждение; [startKm]/[endKm] - км оси (у станции равны). */
private class WarningPlace(val title: String, val startKm: Double, val endKm: Double, val isStation: Boolean)

private class WarningDraft(val section: SectionProfile, val reversed: Boolean, val place: WarningPlace)

/**
 * Места ДУ-61 для участка: станции плеча поезда (полный список с координатами; на участке часть станций может отсутствовать) и перегоны
 * между соседними, в порядке движения; берутся те, что лежат на оси участка ([TrackWarnings.stationKm]). Плеча нет или на оси нет ни одной
 * его станции - станции самого участка по ходу движения.
 */
private fun warningPlaces(section: SectionProfile, reversed: Boolean, legStops: List<com.z_company.domain.util.TrainMapStop>): List<WarningPlace> {
    val out = ArrayList<WarningPlace>()
    val onAxis = legStops.mapNotNull { st -> TrackWarnings.stationKm(section, st.name, legStops)?.let { st.name to it } }
    if (onAxis.isNotEmpty()) {
        onAxis.forEachIndexed { i, (name, km) ->
            out += WarningPlace(name, km, km, true)
            onAxis.getOrNull(i + 1)?.let { (n2, km2) -> out += WarningPlace("$name — $n2", minOf(km, km2), maxOf(km, km2), false) }
        }
        return out
    }
    val st = section.stations.sortedBy { it.km }.let { if (reversed) it.asReversed() else it }
    st.forEachIndexed { i, s ->
        out += WarningPlace(s.name, s.km, s.km, true)
        st.getOrNull(i + 1)?.let { n -> out += WarningPlace("${s.name} — ${n.name}", minOf(s.km, n.km), maxOf(s.km, n.km), false) }
    }
    return out
}

private fun kmText(section: SectionProfile, w: TrackWarning): String {
    val a = w.startAbsKm
    val b = w.endAbsKm
    if (a != null && b != null) return KmMarks.position(a).textToPicket() + " — " + KmMarks.position(b).textToPicket()
    return "${fmt1(w.startRelKm)} — ${fmt1(w.endRelKm)} км от начала"
}

private fun fmt1(v: Double): String = ((v * 10).toInt() / 10.0).toString().replace('.', ',')

@Composable
private fun WarningPanel(widthFraction: Float = 0.85f, fill: Boolean = true, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth(widthFraction)
            .then(if (fill) Modifier.fillMaxHeight(0.94f) else Modifier.heightIn(max = 480.dp))
            .background(Pst.bg, RoundedCornerShape(20.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

/** Отдельный экран предупреждений: на весь экран (не диалог-карточка), с отступами под системные панели и клавиатуру. */
@Composable
private fun WarningScreen(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Pst.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

/**
 * На время показа экрана предупреждений снимает горизонтальную блокировку профиля: экран поворачивается вслед за телефоном
 * (в любую сторону). На выходе возвращается прежняя ориентация (у профиля - горизонталь).
 */
@Composable
internal fun FollowDeviceOrientation() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = remember(context) { context.findActivity() }
    androidx.compose.runtime.DisposableEffect(activity) {
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        onDispose { previous?.let { activity.requestedOrientation = it } }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        color = if (on) Pst.onAccent else Pst.text,
        modifier = Modifier
            .background(if (on) Pst.accent else Pst.bgSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        maxLines = 1,
    )
}

/**
 * «Предупреждения»: сначала список станций и перегонов участка (и уже добавленные предупреждения с галочкой «действует» и
 * удалением); выбор места открывает форму, после «Сохранить» возвращаемся к списку, «Готово» закрывает.
 */
@Composable
internal fun WarningsDialog(model: ProfileModel, onVoice: () -> Unit, onDismiss: () -> Unit, leg: LegContext? = null) {
    var draft by remember { mutableStateOf<WarningDraft?>(null) }
    val live = model.live
    val section = live?.section ?: draft?.section ?: run { onDismiss(); return }
    val reversed = live?.reversed ?: draft?.reversed ?: false
    var editing by remember { mutableStateOf<TrackWarning?>(null) }
    var showWhere by remember { mutableStateOf(false) }
    var toRemove by remember { mutableStateOf<RestrictionPass?>(null) }
    var editingOther by remember { mutableStateOf<RestrictionPass?>(null) }
    var toForget by remember { mutableStateOf<TrackWarning?>(null) }
    val zone = remember { java.util.TimeZone.getDefault().id }
    val order = remember(model.stopPoints) { model.stopPoints.map { it.name }.filter { it.isNotBlank() } }
    val active = sortRestrictions(model.displayedRestrictions, order)
    val past = model.pastWarnings
    val pastHidden = rememberPastHidden()
    var pastChecked by remember(section.id) { mutableStateOf(emptySet<String>()) }
    // Выбранные, которых уже нет среди прошлых (стали действующими/удалены), из выбора выпадают.
    val pastIds = past.map { it.id }.toSet()
    val checkedNow = pastChecked.filter { it in pastIds }.toSet()
    val placements by rememberPlacements(active, model.stopPoints)
    var added by remember { mutableStateOf(0) }
    val fact = model.usesFactWarningPlaces
    val legStops = if (fact) emptyList() else model.stopPoints
    val allPlaces = remember(section, reversed, legStops) { warningPlaces(section, reversed, legStops) }
    val junction = model.junctionAhead(section, reversed)
    val factRange = model.factWarningRange(section, reversed)
    val posKm = model.position?.takeIf { !it.offRoute }?.kmAxis
    val places = remember(allPlaces, fact, factRange, reversed, posKm) {
        if (fact) {
            if (factRange == null) emptyList()
            else allPlaces.filter { pl ->
                FactRoute.containsAheadEnd(factRange, pl.startKm, pl.endKm, reversed)
            }
        } else {
            allPlaces.filter { pl ->
                posKm == null || if (reversed) pl.startKm <= posKm + 0.05 else pl.endKm >= posKm - 0.05
            }.ifEmpty { allPlaces }
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FollowDeviceOrientation()
        val portrait = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        WarningScreen {
            val titleBlock: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ДУ-61", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                    Text(
                        text = section.name + if (added > 0) " · добавлено: $added" else "",
                        style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // «Голос» стоит рядом с «Добавить», а «Готово» - отдельно, у противоположного края (чтобы не нажать по ошибке).
            val leftButtons: @Composable () -> Unit = {
                PstButton("Добавить", { if (draft == null) showWhere = true }, kind = PstButtonKind.FILLED, enabled = live != null, height = 40.dp, fontSize = 14)
                PstButton("Голос", onVoice, kind = PstButtonKind.TONAL, height = 40.dp, fontSize = 14)
            }
            val doneButton: @Composable () -> Unit = {
                PstButton("Готово", onDismiss, kind = PstButtonKind.TONAL, height = 40.dp, fontSize = 14)
            }
            if (portrait) {
                titleBlock(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    leftButtons()
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    doneButton()
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    titleBlock(Modifier.weight(1f))
                    leftButtons()
                    androidx.compose.foundation.layout.Spacer(Modifier.size(24.dp))
                    doneButton()
                }
            }
            // Плечо поезда: то же, что в «Поезде» и «Ограничениях поезда» (выбор плеча, пометка «проверено на карте», кнопка «Определить»).
            if (leg != null) LegBlock(leg)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active.isNotEmpty()) {
                    item { SmallCaps(if (model.train == null) "ДЕЙСТВУЮЩИЕ НА УЧАСТКЕ" else "ДЕЙСТВУЮЩИЕ — общий список поезда") }
                    items(active, key = { "a" + it.warningId }) { e ->
                        val row = RestrictionReport.rows(listOf(e), zone).first()
                        com.z_company.route.component.SwipeToRevealDelete(
                            modifier = Modifier.fillMaxWidth(),
                            onDeleteClick = { toRemove = e },
                            onContentClick = {
                                if (e.sectionId == section.id || e.trackLabel != null && model.warningSection(e.sectionId) != null) editing = e.toWarning()
                                else editingOther = e
                            },
                            backgroundVerticalPadding = 0.dp,
                            itemKey = e.warningId,
                        ) { _ -> RestrictionCard(row, e, placementNote(placements[e.warningId])) }
                    }
                }
                if (past.isNotEmpty()) item(key = "past_block") {
                    PastRestrictionsBlock(
                        title = "Прошлые на этом участке",
                        rows = past.map { w ->
                            PastRow(
                                id = w.id, place = restrictionPlaceWithTrack(w.place.ifBlank { w.label }, w.trackLabel),
                                limit = if (w.type == WarningType.SPEED) w.speedKmh?.let { "$it км/ч" } else null,
                                kmText = kmText(section, w),
                                boldTitle = w.label.replaceFirstChar { it.uppercase() }.takeIf { w.type != WarningType.SPEED },
                            )
                        },
                        checked = checkedNow,
                        hidden = pastHidden.hidden,
                        onToggleHidden = pastHidden.toggle,
                        onToggle = { id -> pastChecked = if (id in checkedNow) checkedNow - id else checkedNow + id },
                        onSelectAll = { pastChecked = past.map { it.id }.toSet() },
                        onClear = { pastChecked = emptySet() },
                        onApply = {
                            checkedNow.forEach { model.activatePast(it) }
                            pastChecked = emptySet()
                        },
                        onForget = { id -> toForget = past.firstOrNull { it.id == id } },
                    )
                }
            }
        }
        val currentDraft = draft
        if (currentDraft != null) {
            ProfileRestrictionForm(
                model, currentDraft.section, currentDraft.place,
                onBack = { draft = null }, onSaved = { added++; draft = null },
            )
        } else if (showWhere && live != null) {
            WhereSheet(
                leg = leg,
                places = places.map { WhereItem(it.title, it.isStation) },
                hint = when {
                    fact && factRange == null -> "Список мест появится, когда определятся положение, направление и границы участка."
                    fact && places.isEmpty() -> "Впереди на этом отрезке нет станций или перегонов для добавления."
                    junction != null -> "Выберите станцию или перегон до ближайшей развилки" +
                        (junction.name.takeIf { it.isNotEmpty() }?.let { " (до ст. $it)" } ?: "") + "."
                    else -> "Выберите станцию или перегон участка."
                },
                onPick = {
                    if (showWhere && draft == null) {
                        draft = WarningDraft(section, reversed, places[it])
                        showWhere = false
                    }
                },
                onOther = null,
                onClose = { showWhere = false },
            )
        }
        toRemove?.let { e ->
            com.z_company.route.component.AppAlertDialog(
                onDismissRequest = { toRemove = null },
                title = if (model.train == null) "Снять действующее ограничение?" else "Убрать ограничение из поезда?",
                text = if (e.hasData) "Записанные время и скорость проследования будут удалены." else "Ограничение останется в прошлых ограничениях участка.",
                confirmText = "Убрать", isDestructive = true, dismissText = "Отмена",
                onConfirm = { toRemove = null; model.deleteWarning(e.warningId) },
            )
        }
        editingOther?.let { e ->
            // Ограничение на другом участке плеча (или без участка): правится той же шторкой и тем же путём, что в «Ограничениях поезда».
            RestrictionFormSheet(
                sectionId = e.sectionId,
                place = e.place,
                existing = e.toWarning(),
                kmRequired = e.startAbsKm != null || !e.tracked,
                onSave = { w -> model.saveJournalEdit(e, w).also { if (it == null) editingOther = null } },
                onDelete = { toRemove = e; editingOther = null },
                onDismiss = { editingOther = null },
            )
        }
        toForget?.let { w ->
            com.z_company.route.component.AppAlertDialog(
                onDismissRequest = { toForget = null },
                title = "Удалить из прошлых?",
                text = "Запись ДУ-61 будет стёрта из истории участка.",
                confirmText = "Удалить", isDestructive = true, dismissText = "Отмена",
                onConfirm = { toForget = null; model.forgetPast(w.id) },
            )
        }
        editing?.let { e ->
            ProfileRestrictionForm(
                model, model.warningSection(e.sectionId) ?: section, WarningPlace(e.place, e.startRelKm, e.endRelKm, false), existing = e,
                canChangeTrack = !model.hasPassData(e.id),
                onBack = { editing = null }, onSaved = { editing = null },
            )
        }
    }
}

/** Строка «Плечо» экранов предупреждений и ограничений: текущее плечо поезда и кнопка выбора/смены. */
@Composable
internal fun LegRow(title: String?, onSelectLeg: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("ПЛЕЧО", style = Pst.mono.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = Pst.textMuted)
            Text(
                title ?: "не выбрано",
                style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = if (title == null) Pst.textMuted else Pst.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        PstButton(if (title == null) "Выбрать плечо" else "Сменить", onSelectLeg, kind = if (title == null) PstButtonKind.FILLED else PstButtonKind.TEXT, height = 40.dp, fontSize = 14)
    }
}

/**
 * Компактный выбор плеча прямо на карте поезда (SCREEN_SPECS §6.9, «Выбор плеча на карте»): те же плечи, что в окне
 * «Плечи» в «Поезде». Новое плечо создаётся здесь же ([onCreate]; без него — только подсказка, где создать): плеч нет —
 * кнопка «Создать плечо», есть — та же строка в конце списка. Выбранному определённому плечу — «Сменить маршрут»
 * ([onChangeRoute], над списком).
 *
 * Участки перегона ([sections], первая группа списка): на перегоне их несколько, а плеча нет — карта сама не выбирает
 * (§6.9, «Выбор участка на карте»). Каждый участок — одна строка, чтобы все участки перегона были видны без долгой
 * прокрутки; по нему идут плечи пользователя — строка раскрывается нажатием, и под ней появляются эти плечи (выбираются
 * через [onPickSection] вместе с участком) и строка «без плеча» (только профиль). Участок без таких плеч выбирается самой
 * строкой. Показанный сейчас участок (и его плечо) подсвечен и раскрыт ([selectedId], [selectedSectionId]).
 */
@Composable
internal fun LegPickerDialog(
    phases: List<com.z_company.domain.entities.setting.ServicePhase>,
    selectedId: String?,
    onSelect: (com.z_company.domain.entities.setting.ServicePhase) -> Unit,
    onDismiss: () -> Unit,
    /** Создать новое плечо — редактор открывается поверх карты; null — здесь создать нельзя. */
    onCreate: (() -> Unit)? = null,
    title: String = "Плечо поезда",
    /** Сменить маршрут плеча, которое карта показывает сейчас (оно выбрано и определено); null — нельзя. */
    onChangeRoute: (() -> Unit)? = null,
    /** Участки перегона, где находится поезд, с вариантами по плечам пользователя; пусто — группы нет. */
    sections: List<SectionOption> = emptyList(),
    onPickSection: ((SectionOption) -> Unit)? = null,
    selectedSectionId: String? = null,
) {
    // Плечи, уже показанные вариантами участков, во второй группе не повторяются.
    val listedLegs = sections.mapNotNull { it.leg?.id }.toSet()
    val otherPhases = phases.filterNot { it.id in listedLegs }
    val hasSections = sections.isNotEmpty()
    // Раскрытые участки первой группы: показанный — сразу, чтобы было видно его плечо; остальные закрывает сам пользователь.
    var expanded by remember { mutableStateOf(selectedSectionId?.let(::setOf) ?: emptySet()) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        WarningPanel(widthFraction = 0.9f, fill = false) {
            Text(title, style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
            // Относится к плечу, с чипа которого открыто окно, — поэтому над списком, а не строкой в нём.
            if (onChangeRoute != null) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .background(Pst.surface, RoundedCornerShape(12.dp))
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClickLabel = "Сменить маршрут", onClick = onChangeRoute)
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
            // Есть участки перегона — сначала они; отсутствие плеч сказано в конце списка, а не над ним.
            if (phases.isEmpty() && !hasSections) {
                Text(
                    if (onCreate != null) "Плеч пока нет. Создайте плечо — и оно появится на карте."
                    else "Плеч пока нет. Создайте плечо в разделе «Поезд».",
                    style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted,
                )
                if (onCreate != null) {
                    PstButton("Создать плечо", onCreate, kind = PstButtonKind.CTA, height = 48.dp, modifier = Modifier.fillMaxWidth())
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hasSections && onPickSection != null) {
                    item(key = "sections-title") { PickerGroupTitle("Участки на этом перегоне") }
                    // Участок - строка; по нему идут плечи пользователя - строка раскрывается, и под ней эти плечи и «без плеча».
                    sections.groupBy { it.section.id }.forEach { (sectionId, options) ->
                        val onlySection = options.singleOrNull()?.takeIf { it.leg == null }
                        val open = onlySection == null && sectionId in expanded
                        item(key = "section:$sectionId") {
                            SectionRow(
                                name = options.first().section.name, legs = if (onlySection != null) null else options.size,
                                // С плечами участок подсвечен, только пока свернут и показан без плеча: у раскрытого подсвечена строка «Без плеча».
                                selected = sectionRowShown(
                                    sectionShown = sectionId == selectedSectionId, withLegs = onlySection == null,
                                    legShown = selectedId != null, expanded = open,
                                ),
                                expanded = open,
                            ) {
                                if (onlySection != null) {
                                    onPickSection(onlySection); onDismiss()
                                } else expanded = if (open) expanded - sectionId else expanded + sectionId
                            }
                        }
                        if (onlySection == null && open) {
                            item(key = "section-only:$sectionId") {
                                SectionLegRow(
                                    name = "Без плеча — только профиль участка", leg = null, selected = sectionId == selectedSectionId && selectedId == null,
                                ) {
                                    onPickSection(options.first().copy(leg = null)); onDismiss()
                                }
                            }
                            items(options, key = { "section-leg:$sectionId:${it.leg?.id.orEmpty()}" }) { option ->
                                SectionLegRow(
                                    name = option.leg?.let { "${it.departureStation} — ${it.arrivalStation}" }.orEmpty(),
                                    leg = option.leg,
                                    selected = option.leg?.id == selectedId && sectionId == selectedSectionId,
                                ) {
                                    onPickSection(option); onDismiss()
                                }
                            }
                        }
                    }
                }
                if (hasSections && otherPhases.isNotEmpty()) item(key = "phases-title") { PickerGroupTitle("Плечи") }
                items(otherPhases, key = { it.id }) { p ->
                    val on = p.id == selectedId
                    Row(
                        modifier = Modifier.fillMaxWidth().background(if (on) Pst.accentSoft else Pst.surface, RoundedCornerShape(12.dp))
                            .clickable { onSelect(p); onDismiss() }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "${p.departureStation} — ${p.arrivalStation}",
                            style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text("${p.distance} км", style = Pst.mono.copy(fontSize = 12.sp), color = Pst.textMuted)
                    }
                }
                // Новое плечо — и когда плечи уже есть: окно закрывает сам onCreate (за ним открывается редактор).
                if ((phases.isNotEmpty() || hasSections) && onCreate != null) {
                    item(key = "create") {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable(onClick = onCreate).padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PstIcon(PstIcons.Plus, 18.dp, Pst.accent)
                            Text(
                                "Создать плечо",
                                style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.accent,
                                maxLines = 1, modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (phases.isEmpty() && hasSections) {
                    item(key = "no-legs") {
                        Text(
                            "Плеч пока нет: участки показываются без маршрута и времени в пути.",
                            style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted,
                            modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                PstButton("Закрыть", onDismiss, kind = PstButtonKind.TEXT, height = 40.dp, fontSize = 14)
            }
        }
    }
}

@Composable
private fun PickerGroupTitle(text: String) {
    Text(
        text, style = Pst.sans.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Pst.textMuted,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

/**
 * Строка участка перегона. [legs] — сколько плеч пользователя идут по нему: null — таких нет, строка выбирает сам участок
 * (покажется профиль без маршрута на карте); иначе строка раскрывает эти плечи ([expanded] — раскрыт).
 */
@Composable
private fun SectionRow(name: String, legs: Int?, selected: Boolean, expanded: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(if (selected) Pst.accentSoft else Pst.surface, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PstIcon(PstIcons.SpeedChart, 18.dp, Pst.accent)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                name,
                style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (legs == null) "Профиль участка без плеча — без маршрута на карте" else "${legsCount(legs)} по участку",
                style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (legs != null) PstIcon(if (expanded) PstIcons.ChevronUp else PstIcons.ChevronDown, 18.dp, Pst.textFaint)
    }
}

/**
 * Строка под раскрытым участком: плечо пользователя ([leg]) — «От — До» и расстояние, как строка списка плеч; выбор
 * показывает его на этом участке. [leg] null — строка «без плеча»: [name], только профиль участка.
 */
@Composable
private fun SectionLegRow(name: String, leg: com.z_company.domain.entities.setting.ServicePhase?, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp)
            .background(if (selected) Pst.accentSoft else Pst.surface, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PstIcon(if (leg != null) PstIcons.Shoulder else PstIcons.SpeedChart, 18.dp, if (leg != null) Pst.accent else Pst.textMuted)
        Text(
            name,
            style = Pst.sans.copy(fontSize = 15.sp, fontWeight = if (leg != null) FontWeight.SemiBold else FontWeight.Normal),
            color = if (leg != null) Pst.text else Pst.textMuted,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        leg?.let { Text("${it.distance} км", style = Pst.mono.copy(fontSize = 12.sp), color = Pst.textMuted) }
    }
}

@Composable
private fun SmallCaps(text: String) {
    Text(text, style = Pst.mono.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = Pst.textMuted, modifier = Modifier.padding(top = 6.dp))
}

/**
 * Форма ДУ-61 профиля пути - та же шторка [RestrictionFormSheet], что и у раздела «Поезд»; отличается только тем, куда сохраняется:
 * предупреждение проверяется по оси участка и попадает в хранилище участка (видно на профиле и карте) и в журнал поезда.
 */
@Composable
private fun ProfileRestrictionForm(
    model: ProfileModel, section: SectionProfile, place: WarningPlace, existing: TrackWarning? = null,
    canChangeTrack: Boolean = true,
    onBack: () -> Unit, onSaved: () -> Unit,
) {
    val (base, baseBounds) = remember(model, section, place) {
        model.warningTrackPlacement(section, place.startKm, place.endKm)
    }
    val trackOptions = if (canChangeTrack && (existing == null || existing.trackLabel != null))
        remember(model, base, baseBounds) { model.warningTrackOptions(base, baseBounds.first, baseBounds.second) } else null
    val owner = if (trackOptions != null || existing?.trackLabel != null) base else section
    val bounds = if (owner.id == base.id) baseBounds else place.startKm to place.endKm
    val marks = owner.kmMarks
    // У станции предзаполнено только начало; на перегоне подсказка, где проходят его границы (поля не предзаполняются).
    val prefill = if (existing == null && place.isStation) {
        KmMarks.toAbs(marks, bounds.first)?.let { TrackWarnings.split(it) }?.let { (k, p) -> k.toString() to p.toString() }
    } else null
    val hint = if (existing == null && !place.isStation && marks.isNotEmpty()) {
        val a = KmMarks.toAbs(marks, bounds.first)?.let { KmMarks.position(it).textToPicket() }
        val b = KmMarks.toAbs(marks, bounds.second)?.let { KmMarks.position(it).textToPicket() }
        if (a != null && b != null) "Перегон: $a — $b" else null
    } else null
    RestrictionFormSheet(
        sectionId = owner.id,
        place = place.title,
        existing = existing,
        kmRequired = marks.isNotEmpty() || existing?.startAbsKm != null,
        placeBounds = if (existing == null) bounds else null,
        prefillStart = prefill,
        hint = hint,
        trackOptions = trackOptions,
        onSave = { w ->
            val error = model.saveProfileWarning(owner, w, existing != null)
            if (error == null) onSaved()
            error
        },
        onDelete = existing?.let { e -> { if (model.isWarningActive(e.id)) model.deleteWarning(e.id) else model.forgetPast(e.id); onSaved() } },
        onDismiss = onBack,
    )
}

/** Прошлые предупреждения участка: предложение применить их снова (с галочками по каждому). */
@Composable
internal fun WarningOfferDialog(model: ProfileModel) {
    val offer = model.warningOffer
    val section = model.section
    if (offer.isEmpty() || section == null) return
    var checked by remember(section.id) { mutableStateOf(offer.map { it.id }.toSet()) }
    Dialog(onDismissRequest = { model.answerOffer(emptySet()) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        WarningPanel(widthFraction = 0.9f, fill = false) {
            Text("ДУ-61 на участке", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
            Text(
                "На участке «${section.name}» уже были записи ДУ-61. Сделать их действующими?",
                style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted,
            )
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(offer, key = { it.id }) { w ->
                    Row(
                        modifier = Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(12.dp))
                            .clickable { checked = if (w.id in checked) checked - w.id else checked + w.id }
                            .padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = w.id in checked, onCheckedChange = { checked = if (it) checked + w.id else checked - w.id })
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(w.label, style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = Pst.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${w.place} · ${kmText(section, w)}", style = Pst.sans.copy(fontSize = 11.sp), color = Pst.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                PstButton("Не нужны", { model.answerOffer(emptySet()) }, kind = PstButtonKind.TEXT, height = 40.dp, fontSize = 14)
                PstButton("Применить", { model.answerOffer(checked) }, kind = PstButtonKind.FILLED, height = 40.dp, fontSize = 14)
            }
        }
    }
}

/** «Голос ДУ-61» (шторка): категория ДУ-61 из «Настройки голоса» — включение, за сколько метров, повтор, голос и скорость речи. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun WarningVoiceDialog(model: ProfileModel, onDismiss: () -> Unit) {
    val settings = model.voiceSettings ?: run { onDismiss(); return }
    val cat = com.z_company.domain.track.VoiceCategory.DU61
    var cs by remember { mutableStateOf(settings.category(cat)) }
    var rate by remember { mutableStateOf(settings.rate) }
    var voiceName by remember { mutableStateOf(settings.voiceName) }
    val voices = remember { model.voices() }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Pst.bg,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { PstGrabber() },
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            PstSheetHeader(title = "Голос ДУ-61", onClose = onDismiss)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Озвучка включена", cs.enabled) { cs = cs.copy(enabled = true); settings.setCategory(cat, cs) }
                    Chip("Выключена", !cs.enabled) { cs = cs.copy(enabled = false); settings.setCategory(cat, cs) }
                }
                SettingBlock("ЗА СКОЛЬКО ДО МЕСТА") {
                    listOf(500, 1000, 1500, 2000, 3000).forEach { d ->
                        Chip(if (d >= 1000) "${d / 1000.0}".replace('.', ',').removeSuffix(",0") + " км" else "$d м", cs.distanceM == d) {
                            cs = cs.copy(distanceM = d); settings.setCategory(cat, cs)
                        }
                    }
                }
                SettingBlock("ПОВТОР ПО ВРЕМЕНИ") {
                    listOf(
                        com.z_company.domain.track.VoiceRepeat.Once to "Один раз",
                        com.z_company.domain.track.VoiceRepeat.Time(15) to "15 с",
                        com.z_company.domain.track.VoiceRepeat.Time(30) to "30 с",
                        com.z_company.domain.track.VoiceRepeat.Time(60) to "60 с",
                    ).forEach { (rep, t) ->
                        val on = cs.repeat == rep
                        Chip(t, on) { cs = cs.copy(repeat = rep); settings.setCategory(cat, cs) }
                    }
                }
                SettingBlock("ПОВТОР ПО РАССТОЯНИЮ") {
                    listOf(
                        com.z_company.domain.track.VoiceRepeat.Distance(listOf(500)) to "500 м",
                        com.z_company.domain.track.VoiceRepeat.Distance(listOf(500, 200)) to "500 м + 200 м",
                        com.z_company.domain.track.VoiceRepeat.Distance(listOf(1000, 500)) to "1 км + 0,5 км",
                    ).forEach { (rep, t) ->
                        val on = cs.repeat == rep
                        Chip(t, on) { cs = cs.copy(repeat = rep); settings.setCategory(cat, cs) }
                    }
                }
                SettingBlock("СКОРОСТЬ РЕЧИ") {
                    listOf(0.8f to "Медленно", 1.0f to "Обычно", 1.25f to "Быстро").forEach { (r, t) ->
                        Chip(t, rate == r) { rate = r; settings.rate = r; model.applyVoice() }
                    }
                }
                SettingBlock("ГОЛОС") {
                    Chip("По умолчанию", voiceName.isEmpty()) { voiceName = ""; settings.voiceName = ""; model.applyVoice() }
                    voices.forEachIndexed { i, v ->
                        Chip("Голос ${i + 1}", voiceName == v.name) { voiceName = v.name; settings.voiceName = v.name; model.applyVoice() }
                    }
                }
                if (voices.isEmpty()) {
                    Text(
                        "Русские голоса не найдены — предзаписанные оповещения будут играть и без синтеза речи.",
                        style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted,
                    )
                }
            }
            PstSheetFooter {
                PstButton("Проверить", { model.testVoice() }, kind = PstButtonKind.TONAL, modifier = Modifier.fillMaxWidth())
                PstButton("Готово", onDismiss, kind = PstButtonKind.CTA, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SettingBlock(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = Pst.mono.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = Pst.textMuted)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }
}

/** Редактирование предупреждения по нажатию на карточку на карте или на зону на профиле (окно открывает [ProfileModel.editWarning]). */
@Composable
internal fun WarningEditDialog(model: ProfileModel) {
    model.editingEntry?.let { e ->
        RestrictionFormSheet(
            sectionId = e.sectionId,
            place = e.place,
            existing = e.toWarning(),
            kmRequired = e.startAbsKm != null || !e.tracked,
            onSave = { w -> model.saveJournalEdit(e, w).also { if (it == null) model.closeWarningEdit() } },
            onDelete = { model.removeEntry(e) },
            onDismiss = { model.closeWarningEdit() },
        )
        return
    }
    val w = model.editingWarning ?: return
    val section = model.warningSection(w.sectionId) ?: return
    ProfileRestrictionForm(
        model, section,
        WarningPlace(w.place, w.startRelKm, w.endRelKm, false),
        existing = w,
        canChangeTrack = !model.hasPassData(w.id),
        onBack = { model.closeWarningEdit() },
        onSaved = { model.closeWarningEdit() },
    )
}

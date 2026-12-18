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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
internal class WarningPlace(val title: String, val startKm: Double, val endKm: Double, val isStation: Boolean)

private class WarningDraft(val section: SectionProfile, val reversed: Boolean, val place: WarningPlace)

/**
 * Места ДУ-61 по показанной оси. Станции маршрута карты дополняют справочник участка, только если
 * их можно привязать к этой оси. Ось задаёт порядок в обоих направлениях, не порядок старого плеча.
 */
internal fun warningPlaces(
    section: SectionProfile,
    reversed: Boolean,
    routeStops: List<com.z_company.domain.util.TrainMapStop>,
    sectionPicked: Boolean = false,
): List<WarningPlace> {
    val axisStops = section.stations.filter { it.name.isNotBlank() && it.km.isFinite() && it.km in 0.0..section.lengthKm }
    fun same(a: String, b: String) = com.z_company.domain.track.SectionPicker.sameStation(a, b)
    val mapStops = routeStops.mapNotNull { stop ->
        if (stop.name.isBlank() || !stop.latitude.isFinite() || !stop.longitude.isFinite()) return@mapNotNull null
        val km = axisStops.firstOrNull { same(it.name, stop.name) }?.km
            ?: TrackWarnings.stationKm(section, stop.name, listOf(stop))
            ?: return@mapNotNull null
        if (!km.isFinite() || km !in 0.0..section.lengthKm) return@mapNotNull null
        stop.name to km
    }
    val bounds = if (!sectionPicked && mapStops.size >= 2 &&
        same(mapStops.first().first, routeStops.first().name) &&
        same(mapStops.last().first, routeStops.last().name)
    ) {
        val lo = mapStops.minOf { it.second }
        val hi = mapStops.maxOf { it.second }
        (lo..hi).takeIf { hi > lo }
    } else null
    val stations = axisStops.filter { bounds == null || it.km in bounds }
        .map { it.name to it.km }.toMutableList()
    mapStops.forEach { stop ->
        if (stations.none { same(it.first, stop.first) }) stations.add(stop)
    }
    val ordered = stations.sortedBy { it.second }.let { if (reversed) it.asReversed() else it }
    return buildList {
        ordered.forEachIndexed { index, (name, km) ->
            add(WarningPlace(name, km, km, true))
            ordered.getOrNull(index + 1)?.let { (nextName, nextKm) ->
                if (kotlin.math.abs(km - nextKm) > 1e-6) {
                    add(WarningPlace("$name — $nextName", minOf(km, nextKm), maxOf(km, nextKm), false))
                }
            }
        }
    }
}

internal fun profileAllowsLegDetermination(sectionPicked: Boolean, places: List<WarningPlace>): Boolean =
    !sectionPicked && places.isEmpty()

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
 * удалением); выбор места открывает форму, после «Сохранить» возвращаемся к списку, стрелка «Назад» закрывает.
 */
@Composable
internal fun WarningsDialog(
    model: ProfileModel,
    onVoice: () -> Unit,
    onDismiss: () -> Unit,
    leg: LegContext? = null,
    mapRouteStops: List<com.z_company.domain.util.TrainMapStop> = emptyList(),
) {
    var draft by remember { mutableStateOf<WarningDraft?>(null) }
    val live = model.live
    val section = live?.section ?: draft?.section ?: run { onDismiss(); return }
    val reversed = live?.reversed ?: draft?.reversed ?: false
    // Плечо = выбранному участку («участок = плечо», 17.12.2026, по слову владельца: «показывать то же плечо, что
    // и на участке выбран - станции уже определены, больше данных не нужно»): без плеча поезда/карты строка плеча
    // показывает сам участок. Своё выбранное плечо показывается как раньше; «Сменить» открывает тот же выбор.
    val sectionPicked = model.sectionRoutePicked
    var showShareWarnings by remember(section.id) { mutableStateOf(false) }
    val importedRevision by TrackWarningStore.historyImports.collectAsState()
    LaunchedEffect(model, importedRevision) { if (importedRevision > 0) model.refreshImportedWarnings() }
    val shownLeg = if (leg?.title != null && !sectionPicked) leg else leg?.let { ctx ->
        LegContext(
            title = section.name, phase = null, country = ctx.country,
            onSelect = ctx.onSelect, onUpdate = ctx.onUpdate, onAddNames = ctx.onAddNames,
            onOpenEditor = ctx.onOpenEditor, editorAvailable = ctx.editorAvailable,
            onEditLeg = ctx.onEditLeg, editOverMap = ctx.editOverMap, picker = ctx.picker,
        )
    }
    var editing by remember { mutableStateOf<TrackWarning?>(null) }
    var showWhere by remember { mutableStateOf(false) }
    var toRemove by remember { mutableStateOf<RestrictionPass?>(null) }
    var editingOther by remember { mutableStateOf<RestrictionPass?>(null) }
    var toForget by remember { mutableStateOf<TrackWarning?>(null) }
    var editingPast by remember(section.id) { mutableStateOf<TrackWarning?>(null) }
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
    val routeStops = mapRouteStops.ifEmpty { if (sectionPicked) emptyList() else model.stopPoints }
    val allPlaces = remember(section, reversed, routeStops, sectionPicked) {
        warningPlaces(section, reversed, routeStops, sectionPicked)
    }
    // Если места уже есть на загруженной оси, подпись старого плеча не должна требовать повторного определения.
    val allowLegDetermination = profileAllowsLegDetermination(sectionPicked, allPlaces)
    val posKm = model.position?.takeIf { !it.offRoute }?.kmAxis
    // Единая фильтрация для любого показа (участок выбран или «по факту», 17.12.2026): пройденные места не
    // предлагаются - по позиции на оси; позиции нет (слабый GPS) - показать всё, фильтровать нечем.
    val places = remember(allPlaces, reversed, posKm) {
        allPlaces.filter { pl ->
            posKm == null || if (reversed) pl.startKm <= posKm + 0.05 else pl.endKm >= posKm - 0.05
        }.ifEmpty { allPlaces }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FollowDeviceOrientation()
        Column(
            Modifier.fillMaxSize().background(Pst.bg).statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
          Column(
              Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.z_company.route.component.HeaderBackTile(onDismiss)
                Column(Modifier.weight(1f)) {
                    Text("ДУ-61", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                    Text(
                        text = section.name + if (added > 0) " · добавлено: $added" else "",
                        style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Du61VoiceTile(onClick = onVoice, enabled = model.voiceSettings != null)
            }
            if (shownLeg != null) LegBlock(shownLeg, allowDetermination = allowLegDetermination)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active.isNotEmpty()) {
                    item { SmallCaps(if (model.train == null) "ДЕЙСТВУЮЩИЕ НА УЧАСТКЕ" else "ДЕЙСТВУЮЩИЕ — общий список поезда") }
                    items(active, key = { "a" + it.warningId }) { e ->
                        val row = RestrictionReport.rows(listOf(e), zone).first()
                        val onEdit = {
                            if (e.sectionId == section.id || e.trackLabel != null && model.warningSection(e.sectionId) != null) editing = e.toWarning()
                            else editingOther = e
                        }
                        com.z_company.route.component.SwipeToRevealDelete(
                            modifier = Modifier.fillMaxWidth(),
                            onDeleteClick = { toRemove = e },
                            onContentLongClick = { toRemove = e },
                            onContentClick = onEdit,
                            backgroundVerticalPadding = 0.dp,
                            itemKey = e.warningId,
                        ) { _ -> RestrictionCard(row, e, placementNote(placements[e.warningId]), onEdit = onEdit) }
                    }
                }
                if (past.isNotEmpty()) item(key = "past_block") {
                    PastRestrictionsBlock(
                        title = "Мои ДУ-61",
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
                        onEdit = { id -> editingPast = model.pastWarningForEdit(id) },
                    )
                }
            }
          }
          Du61BottomActions {
              Du61BottomAction("Поделиться", com.z_company.route.R.drawable.share_24px,
                  { showShareWarnings = true }, enabled = model.shareableWarnings.isNotEmpty())
              androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
              Du61BottomAction("Добавить", com.z_company.core.R.drawable.ic_add,
                  { if (draft == null) showWhere = true }, enabled = live != null, isAdd = true)
          }
        }
        editingPast?.let { original ->
            PastWarningEditSheet(
                original = original, stops = routeStops, loadOwner = model::pastWarningSection,
                onSave = { updated -> model.savePastWarning(original, updated).also { if (it == null) editingPast = null } },
                onDelete = { editingPast = null; toForget = original },
                onDismiss = { editingPast = null },
            )
        }
        if (showShareWarnings) Du61ShareDialog(model.shareableWarnings, shownLeg?.title ?: section.name, onDismiss = { showShareWarnings = false })
        val currentDraft = draft
        if (currentDraft != null) {
            ProfileRestrictionForm(
                model, currentDraft.section, currentDraft.place,
                onBack = { draft = null }, onSaved = { added++; draft = null },
            )
        } else if (showWhere && live != null) {
            WhereSheet(
                leg = shownLeg,
                places = places.map { WhereItem(it.title, it.isStation) },
                hint = when {
                    places.isEmpty() -> "На этом участке нет станций или перегонов для добавления."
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
                allowLegDetermination = allowLegDetermination,
            )
        }
        toRemove?.let { e ->
            com.z_company.route.component.AppAlertDialog(
                onDismissRequest = { toRemove = null },
                title = if (model.train == null) "Снять действующее ограничение?" else "Убрать ограничение из поезда?",
                text = if (e.hasData) "Записанные время и скорость проследования будут удалены." else "Предупреждение останется в «Моих ДУ-61».",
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
                title = "Удалить из «Моих ДУ-61»?",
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

/** Название открытого на карте маршрута, а не технического профиля хранения. */
internal fun du61MapOfferLocation(explicitSection: String?, leg: String?, profile: String?): String? =
    listOf(explicitSection, leg, profile).firstOrNull { !it.isNullOrBlank() }?.let(::du61SectionTitle)

/** Сохранённые предупреждения на карте: нижняя шторка с выбором записей. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun WarningOfferSheet(model: ProfileModel, shownRouteTitle: String?) {
    val offer = model.warningOffer
    val section = model.section
    if (offer.isEmpty() || section == null) return
    val title = shownRouteTitle ?: du61SectionTitle(section.name)
    var checked by remember(section.id, title) { mutableStateOf(offer.map { it.id }.toSet()) }
    val offeredIds = offer.map { it.id }.toSet()
    val checkedNow = checked.intersect(offeredIds)
    var editingPast by remember(section.id, title) { mutableStateOf<TrackWarning?>(null) }
    val decline = { model.answerOffer(emptySet()) }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = decline,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Pst.bg,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { PstGrabber() },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PstSheetHeader(title = "Мои ДУ-61", onClose = decline)
            Text(
                "Для «$title» есть сохранённые предупреждения. Сделать выбранные действующими?",
                modifier = Modifier.padding(horizontal = 16.dp),
                style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted,
            )
            LazyColumn(
                Modifier.weight(1f, fill = false).heightIn(max = 440.dp).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(offer, key = { it.id }) { w ->
                    Row(
                        modifier = Modifier.fillMaxWidth().background(Pst.surface, RoundedCornerShape(12.dp))
                            .clickable(onClickLabel = "Редактировать предупреждение") { editingPast = model.pastWarningForEdit(w.id) }
                            .padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = w.id in checked, onCheckedChange = { checked = if (it) checked + w.id else checked - w.id })
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            val place = restrictionPlaceWithTrack(w.place.ifBlank { "Место не указано" }, w.trackLabel)
                            Text(place, style = Pst.sans.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                            Text(kmText(section, w), style = Pst.mono.copy(fontSize = 12.sp), color = Pst.textMuted)
                            Text(w.label, style = Pst.sans.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Pst.accent)
                        }
                        WarningEditButton { editingPast = model.pastWarningForEdit(w.id) }
                    }
                }
            }
            PstSheetFooter {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PstButton("Не нужны", decline, kind = PstButtonKind.TEXT, height = 48.dp, fontSize = 14)
                    PstButton("Применить", { model.answerOffer(checkedNow) }, kind = PstButtonKind.CTA,
                        enabled = checkedNow.isNotEmpty(), height = 48.dp, fontSize = 14, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    editingPast?.let { original ->
        PastWarningEditSheet(
            original = original, stops = model.stopPoints, loadOwner = model::pastWarningSection,
            onSave = { updated -> model.savePastWarning(original, updated).also { if (it == null) editingPast = null } },
            onDismiss = { editingPast = null },
        )
    }
}

/** Настройки оповещений ДУ-61: включение, дистанция и повторы. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun WarningVoiceDialog(model: ProfileModel, onDismiss: () -> Unit) {
    val settings = model.voiceSettings ?: return
    Du61VoiceSettingsSheet(settings, model::testVoice, onDismiss)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun Du61VoiceSettingsSheet(settings: WarningVoiceSettings, onTest: () -> Unit, onDismiss: () -> Unit) {
    val cat = com.z_company.domain.track.VoiceCategory.DU61
    var cs by remember { mutableStateOf(settings.category(cat)) }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Pst.bg,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { PstGrabber() },
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            PstSheetHeader(title = "Звук ДУ-61", onClose = onDismiss)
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
            }
            PstSheetFooter {
                PstButton("Проверить звук", onTest, kind = PstButtonKind.TONAL, modifier = Modifier.fillMaxWidth())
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

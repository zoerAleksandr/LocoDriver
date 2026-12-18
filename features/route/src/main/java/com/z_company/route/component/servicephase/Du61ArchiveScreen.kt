package com.z_company.route.component.servicephase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.use_cases.StationDirectoryUseCase
import com.z_company.domain.track.SectionPicker
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SectionSummary
import com.z_company.domain.track.RestrictionTracks
import com.z_company.domain.track.TrackWarnings
import com.z_company.domain.track.WarningType
import com.z_company.domain.track.restrictionPlaceWithTrack
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.route.component.HeaderBackTile
import com.z_company.route.component.ScreenHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

internal data class Du61ArchiveEntry(val leg: String?, val warning: TrackWarning, val storageKey: String) {
    val groupKey get() = leg?.let { "leg:$it" } ?: "section:${warning.sectionId}"
}

private data class Du61ArchiveSnapshot(
    val entries: List<Du61ArchiveEntry> = emptyList(),
    val sectionNames: Map<String, String> = emptyMap(),
    val stationNames: Map<String, String> = emptyMap(),
)

private fun stationKey(name: String) = name.lowercase().filter(Char::isLetterOrDigit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Du61ArchiveScreen(knownLegs: List<ServicePhase>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { TrackWarningStore(context.applicationContext) }
    val sections: SectionProfileRepository = koinInject()
    val settings: SettingsUseCase = koinInject()
    val directory: StationDirectoryUseCase = koinInject()
    val legResolver = remember(sections) { LegSectionResolver(sections) }
    val myLegs by produceState(emptyList<ServicePhase>(), settings, directory) {
        settings.getUserSettingFlow().collect { setting ->
            value = withContext(Dispatchers.IO) { runCatching { directory.resolve(setting.servicePhases) }.getOrDefault(setting.servicePhases) }
        }
    }
    val imports by TrackWarningStore.historyImports.collectAsState()
    var editRevision by remember { mutableStateOf(0) }
    val snapshot by produceState<Du61ArchiveSnapshot?>(null, imports, editRevision, knownLegs, myLegs) {
        value = withContext(Dispatchers.IO) {
            val entries = store.archive()
            val sectionNames = mutableMapOf<String, String>()
            val stationNames = mutableMapOf<String, String>()
            fun station(name: String) {
                if (name.isNotBlank()) stationNames.putIfAbsent(stationKey(name), name)
            }
            (myLegs + knownLegs).forEach { station(it.departureStation); station(it.arrivalStation) }
            if (entries.isNotEmpty()) {
                sections.summaries(refresh = false).forEach {
                    sectionNames[it.id] = it.name
                    station(it.fromStation)
                    station(it.toStation)
                }
                entries.map { it.warning.sectionId }.distinct().forEach { id ->
                    sections.cached(id)?.let { section ->
                        sectionNames.putIfAbsent(id, section.name)
                        station(section.fromStation)
                        station(section.toStation)
                        section.stations.forEach { station(it.name) }
                    }
                }
            }
            Du61ArchiveSnapshot(entries, sectionNames, stationNames)
        }
    }
    var selectedGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var trackChoice by rememberSaveable(selectedGroup) { mutableStateOf<String?>(null) }
    var showGeneral by rememberSaveable(selectedGroup) { mutableStateOf(false) }
    var showUnknownPaths by rememberSaveable(selectedGroup) { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TrackWarning?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var catalogSectionId by remember { mutableStateOf<String?>(null) }
    var catalogLeg by remember { mutableStateOf<ServicePhase?>(null) }
    var catalogError by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Du61AddTarget?>(null) }
    var place by remember { mutableStateOf<WarningPlace?>(null) }
    val data = snapshot
    val groups = remember(data) { data?.entries.orEmpty().groupBy(Du61ArchiveEntry::groupKey) }
    val current = selectedGroup?.let(groups::get)
    val sourceLegs = current.orEmpty().associate { it.warning.sectionId to it.leg }
    val tracksBySection by produceState<Map<String, List<String>>?>(null, sourceLegs) {
        value = null
        value = withContext(Dispatchers.IO) {
            sourceLegs.mapValues { (id, leg) ->
                val owner = archiveOwner(sections, id)
                if (owner == null) emptyList() else archiveTrackLabels(owner, archiveWindow(owner, leg))
            }
        }
    }
    val catalog = tracksBySection
    val paths = remember(sourceLegs, catalog) {
        if (catalog != null && catalog.keys == sourceLegs.keys) orderedDu61Paths(catalog.values.flatten()) else emptyList()
    }
    val selectedPath = if (paths.size > 1) trackChoice?.takeIf { it in paths } ?: paths.first() else null
    val unknownPaths = current.orEmpty().filter {
        val label = it.warning.trackLabel
        label != null && label !in catalog?.get(it.warning.sectionId).orEmpty()
    }
    val generalEntries = current.orEmpty().filter { it.warning.trackLabel == null }
    val generalVisible = selectedPath != null && showGeneral && generalEntries.isNotEmpty()
    val unknownVisible = selectedPath != null && showUnknownPaths && unknownPaths.isNotEmpty()
    val visible = when {
        selectedPath == null -> current.orEmpty()
        generalVisible -> generalEntries
        unknownVisible -> unknownPaths
        else -> current.orEmpty().filter {
            du61MatchesPath(it.warning.trackLabel, selectedPath, catalog?.get(it.warning.sectionId).orEmpty())
        }
    }
    val groupScroll = rememberLazyListState()
    val detailScroll = androidx.compose.runtime.key(selectedGroup, selectedPath, generalVisible, unknownVisible) { rememberLazyListState() }
    fun title(rows: List<Du61ArchiveEntry>): String {
        val first = rows.first()
        return first.leg?.split('>', limit = 2)?.joinToString(" - ") {
            data?.stationNames?.get(it) ?: it.replaceFirstChar(Char::uppercase)
        } ?: data?.sectionNames?.get(first.warning.sectionId)?.let(::du61SectionTitle) ?: "Участок недоступен"
    }
    val back: () -> Unit = {
        if (selectedGroup == null) onDismiss()
        else { selectedGroup = null; adding = false; catalogSectionId = null; catalogLeg = null; target = null; place = null; sharing = false }
    }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier.fillMaxSize().background(Pst.bg).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ScreenHeader(title = current?.let(::title) ?: "Мои ДУ-61", navigation = { HeaderBackTile(back) })
            if (current != null && selectedPath != null) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        paths.forEach { label ->
                            Du61PathTab("Путь $label", !generalVisible && !unknownVisible && label == selectedPath) {
                                trackChoice = label
                                showGeneral = false
                                showUnknownPaths = false
                            }
                        }
                        if (generalEntries.isNotEmpty()) Du61PathTab("Общее", generalVisible) {
                            showGeneral = true
                            showUnknownPaths = false
                        }
                    }
                    if (unknownPaths.isNotEmpty()) TextButton(onClick = {
                        showGeneral = false
                        showUnknownPaths = !unknownVisible
                    }) {
                        Text(if (unknownVisible) "Вернуться к пути $selectedPath" else "Путь не найден · " + unknownPaths.size,
                            color = Pst.accent)
                    }
                }
            }
            if (data == null || groups.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (data == null) "Открываем предупреждения…" else "Здесь будут сохранённые и полученные предупреждения.",
                        textAlign = TextAlign.Center,
                        style = Pst.sans.copy(fontSize = 14.sp), color = Pst.textMuted,
                    )
                }
            } else {
                LazyColumn(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth().weight(1f),
                    state = if (current == null) groupScroll else detailScroll,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (current == null) {
                        groups.entries.sortedBy { title(it.value) }.forEach { (key, rows) ->
                            item(key = key) {
                                val shape = RoundedCornerShape(16.dp)
                                Row(
                                    Modifier.fillMaxWidth().clip(shape).background(Pst.surface)
                                        .clickable(role = Role.Button) { selectedGroup = key }.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(title(rows), modifier = Modifier.weight(1f),
                                        style = Pst.sans.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                                    Text(rows.size.toString(), style = Pst.mono.copy(fontSize = 14.sp), color = Pst.accent)
                                    PstIcon(PstIcons.ChevronRight, 20.dp, Pst.textMuted)
                                }
                            }
                        }
                    } else {
                        if (visible.isEmpty()) item {
                            Text(if (generalVisible) "Общих предупреждений нет." else "На этом пути предупреждений нет.", modifier = Modifier.padding(vertical = 12.dp),
                                style = Pst.sans.copy(fontSize = 14.sp), color = Pst.textMuted)
                        }
                        items(visible, key = { "${it.storageKey}:${it.warning.id}" }) { entry ->
                            val w = entry.warning
                            val bounds = listOfNotNull(w.startAbsKm, w.endAbsKm).takeIf { it.size == 2 }
                                ?.joinToString(" — ") { KmMarks.position(it).textToPicket() }
                            RestrictionItem(
                                place = w.place.ifBlank { data.sectionNames[w.sectionId] ?: "Место не указано" }.let {
                                    if (unknownVisible || paths.isEmpty()) restrictionPlaceWithTrack(it, w.trackLabel) else it
                                },
                                limit = w.speedKmh?.let { "$it км/ч" }, exceeded = false, kmText = bounds,
                                boldTitle = if (w.type == WarningType.SPEED) null else w.title,
                                modifier = Modifier.clickable { editing = w },
                                trailing = { WarningEditButton { editing = w } },
                                showPlaceLabel = false,
                                extra = {
                                    if (w.type != WarningType.OTHER && w.note.isNotBlank()) {
                                        Text(w.note, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
                                    }
                                },
                            )
                        }
                    }
                }
            }
            Du61BottomActions {
                if (current != null) Du61BottomAction("Поделиться", com.z_company.route.R.drawable.share_24px,
                    { sharing = true }, enabled = visible.isNotEmpty())
                Du61BottomAction("Добавить", com.z_company.core.R.drawable.ic_add,
                    { adding = true }, modifier = Modifier.weight(1f), enabled = true, isAdd = true)
            }
        }
        if (sharing && current != null && visible.isNotEmpty()) {
            Du61ShareDialog(visible.map { it.warning }, title(current), onDismiss = { sharing = false })
        }
        if (adding && current == null) {
            Du61ArchiveCatalogPicker(sections, myLegs,
                opening = catalogSectionId != null || catalogLeg != null, failed = catalogError,
                onPick = { id -> catalogError = false; catalogSectionId = id },
                onPickLeg = { phase -> catalogError = false; catalogLeg = phase },
                onDismiss = { adding = false; catalogSectionId = null; catalogLeg = null; catalogError = false })
        }
        if (adding && current != null) {
            Du61ArchiveTargetPicker(current, sections,
                selectedPath.takeUnless { generalVisible || unknownVisible },
                onPick = { target = it; adding = false },
                onDismiss = { adding = false })
        }
        val catalogId = catalogSectionId
        val pickedLeg = catalogLeg
        if (catalogId != null || pickedLeg != null) {
            LaunchedEffect(catalogId, pickedLeg) {
                val picked = withContext(Dispatchers.IO) {
                    if (pickedLeg != null) {
                        val leg = trainLeg(pickedLeg)
                        val owner = legResolver.section(leg)?.takeIf(SectionProfile::hasProfile)
                        val start = owner?.let { archiveStationKm(it, leg.from) }
                        val end = owner?.let { archiveStationKm(it, leg.to) }
                        if (owner == null || start == null || end == null || start == end) null
                        else archiveSectionTarget(owner, start > end, null, leg.key).copy(verifiedWindow = minOf(start, end) to maxOf(start, end))
                    } else catalogId?.let { archiveOwner(sections, it) }?.takeIf(SectionProfile::hasProfile)
                        ?.let { archiveSectionTarget(it, false, null, inlineDirection = true) }
                }
                catalogSectionId = null
                catalogLeg = null
                if (picked == null) catalogError = true else {
                    adding = false
                    target = picked
                }
            }
        }
        target?.let { picked ->
            val owner = picked.section
            val window = remember(picked) { picked.verifiedWindow ?: archiveWindow(owner, picked.leg) }
            val candidates = remember(picked) {
                warningPlaces(owner, picked.reversed, emptyList(), sectionPicked = true)
                    .filter { window == null || it.startKm >= window.first - 1e-6 && it.endKm <= window.second + 1e-6 }
                    .filter { place -> picked.trackLabel == null ||
                        RestrictionTracks.rangesAt(owner.trackRanges, place.startKm, place.endKm, picked.reversed)
                            .any { picked.trackLabel in it.labels } }
            }
            val chosen = place
            if (chosen == null) {
                WhereSheet(
                    leg = null, places = candidates.map { WhereItem(it.title, it.isStation) },
                    hint = if (candidates.isEmpty()) "Станций в профиле нет. Можно указать место и километры вручную."
                    else "Выберите станцию или перегон.",
                    extraHeader = if (picked.inlineDirection) ({
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Направление", color = Pst.textMuted, style = Pst.sans.copy(fontSize = 12.sp))
                            for (reverse in listOf(false, true)) {
                                val name = if (reverse) owner.toStation + " → " + owner.fromStation
                                    else owner.fromStation + " → " + owner.toStation
                                SectionPickerRow(name = name, subtitle = null, selected = reverse == picked.reversed,
                                    icon = PstIcons.Shoulder) {
                                    target = archiveSectionTarget(owner, reverse, null, inlineDirection = true)
                                }
                            }
                        }
                    }) else null,
                    onPick = { place = candidates[it] },
                    onOther = if (owner.kmMarks.isNotEmpty()) ({
                        place = WarningPlace(owner.name, window?.first ?: 0.0, window?.second ?: owner.lengthKm, false)
                    }) else null,
                    onClose = { target = null },
                )
            } else {
                val trackOptions = remember(picked, chosen) {
                    picked.trackLabel?.let { com.z_company.domain.track.RestrictionTrackOptions(listOf(it), it) }
                        ?: RestrictionTracks.options(owner.trackRanges, chosen.startKm, chosen.endKm,
                            picked.reversed, null, directionKnown = false)
                }
                val prefill = if (chosen.isStation) KmMarks.toAbs(owner.kmMarks, chosen.startKm)?.let {
                    TrackWarnings.split(it).let { (km, pk) -> km.toString() to pk.toString() }
                } else null
                RestrictionFormSheet(
                    sectionId = owner.id, place = chosen.title, kmRequired = owner.kmMarks.isNotEmpty(),
                    placeBounds = chosen.startKm to chosen.endKm, prefillStart = prefill, trackOptions = trackOptions,
                    onSave = { draft ->
                        val zone = RestrictionTracks.resolve(owner, draft)
                            ?: return@RestrictionFormSheet "Проверьте границы и путь на исходном участке."
                        if (zone.baseFromKm < 0.0 || zone.baseToKm > owner.lengthKm ||
                            window != null && (zone.baseFromKm < window.first - 0.001 || zone.baseToKm > window.second + 0.001)) {
                            return@RestrictionFormSheet "Предупреждение выходит за пределы выбранного плеча или участка."
                        }
                        val updated = draft.copy(startRelKm = zone.baseFromKm, endRelKm = zone.baseToKm)
                        val count = withContext(Dispatchers.IO) { store.importPast(listOf(picked.storageKey to updated)) }
                        if (count == null) "Не удалось сохранить предупреждение."
                        else if (count == 0) "Такое предупреждение уже есть в «Моих ДУ-61»."
                        else {
                            if (updated.trackLabel?.let { it in paths } == true) {
                                trackChoice = updated.trackLabel
                                showGeneral = false
                                showUnknownPaths = false
                            }
                            place = null
                            target = null
                            null
                        }
                    },
                    onDismiss = { place = null },
                )
            }
        }
    }
    editing?.let { original ->
        PastWarningEditSheet(
            original = original, stops = emptyList(),
            loadOwner = { id -> sections.cached(id) ?: sections.section(id, refresh = false) },
            onSave = { updated ->
                if (!withContext(Dispatchers.IO) { store.replacePast(original, updated) }) {
                    return@PastWarningEditSheet "Запись изменилась или недоступна. Откройте её заново."
                }
                editRevision++
                editing = null
                null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun Du61PathTab(text: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Text(text,
        modifier = Modifier.clip(shape).background(if (active) Pst.accent else Pst.surface)
            .selectable(selected = active, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
        color = if (active) androidx.compose.ui.graphics.Color.White else Pst.text)
}

private data class Du61AddTarget(
    val section: SectionProfile,
    val storageKey: String,
    val leg: String?,
    val reversed: Boolean,
    val trackLabel: String?,
    val inlineDirection: Boolean = false,
    val verifiedWindow: Pair<Double, Double>? = null,
)

private val du61StationSeparator = Regex("""\s*[—–→]\s*|\s+-\s+""")

internal fun du61SectionTitle(title: String): String = title.replace(du61StationSeparator, " - ")

internal fun orderedDu61Paths(labels: List<String>): List<String> =
    labels.filter(String::isNotBlank).distinct()
        .sortedWith(compareBy<String> { it.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it })

internal fun du61MatchesPath(label: String?, selected: String, sectionLabels: List<String>): Boolean =
    label == selected && selected in sectionLabels

private fun archiveStationKm(owner: SectionProfile, name: String): Double? {
    val matches = owner.stations.filter { SectionPicker.sameStation(it.name, name) }
    return when {
        matches.size == 1 -> matches.single().km
        matches.isNotEmpty() -> null
        SectionPicker.sameStation(owner.fromStation, name) -> 0.0
        SectionPicker.sameStation(owner.toStation, name) -> owner.lengthKm
        else -> null
    }
}

private fun archiveWindow(owner: SectionProfile, leg: String?): Pair<Double, Double>? {
    val ends = leg?.split('>', limit = 2).orEmpty().map { key -> archiveStationKm(owner, key) }
    val first = ends.getOrNull(0) ?: return null
    val last = ends.getOrNull(1) ?: return null
    return minOf(first, last) to maxOf(first, last)
}

private fun archiveTrackLabels(owner: SectionProfile, window: Pair<Double, Double>?): List<String> =
    RestrictionTracks.rangesAt(owner.trackRanges, window?.first ?: 0.0, window?.second ?: owner.lengthKm, false)
        .flatMap { it.labels }.distinct()

private suspend fun archiveOwner(sections: SectionProfileRepository, id: String): SectionProfile? =
    try {
        sections.cached(id) ?: sections.section(id, refresh = false)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Du61ArchiveCatalogPicker(
    sections: SectionProfileRepository,
    myLegs: List<ServicePhase>,
    opening: Boolean,
    failed: Boolean,
    onPick: (String) -> Unit,
    onPickLeg: (ServicePhase) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf(TextFieldValue("")) }
    val catalog by produceState<List<SectionSummary>?>(null, sections) {
        value = withContext(Dispatchers.IO) {
            try {
                sections.summaries().filter(SectionSummary::hasProfile).sortedBy { it.name.lowercase() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
    val terms = remember(search.text) {
        search.text.split(du61StationSeparator).map(::stationKey).filter(String::isNotEmpty)
    }
    val shown = remember(catalog, terms) {
        catalog.orEmpty().filter {
            val name = stationKey(it.name + " " + it.fromStation + " " + it.toStation)
            terms.all { term -> term in name }
        }
    }
    val personal = remember(myLegs, terms) {
        myLegs.filter { it.departureStation.isNotBlank() && it.arrivalStation.isNotBlank() }
            .distinctBy { it.id }.filter {
                val name = stationKey(it.departureStation + " " + it.arrivalStation)
                terms.all { term -> term in name }
            }
    }
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Pst.bg) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PstSheetHeader("Выберите участок", onDismiss)
            PstTextField(search, { search = it }, "Поиск участка", modifier = Modifier.fillMaxWidth(),
                containerColor = Pst.surface)
            if (opening || failed) Text(
                if (opening) "Открываем профиль участка…" else "Профиль не подтвердился. Попробуйте выбрать другой участок.",
                color = if (failed) Pst.danger else Pst.textMuted,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                style = Pst.sans.copy(fontSize = 13.sp),
            )
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)) {
                if (personal.isNotEmpty()) {
                    item(key = "personal-header") { PickerGroupTitle("Мои участки") }
                    items(personal, key = { "leg:" + it.id }) { row ->
                        SectionPickerRow(name = row.departureStation + " - " + row.arrivalStation,
                            subtitle = null, selected = false, icon = PstIcons.Shoulder) { if (!opening) onPickLeg(row) }
                    }
                }
                item(key = "catalog-header") { PickerGroupTitle("Все участки") }
                when {
                    catalog == null -> item { Text("Загружаем справочник участков…", color = Pst.textMuted, modifier = Modifier.padding(vertical = 12.dp)) }
                    catalog.orEmpty().isEmpty() -> item { Text("Нет доступных участков с профилем. Проверьте подключение к интернету.",
                        color = Pst.textMuted, modifier = Modifier.padding(vertical = 12.dp)) }
                    shown.isEmpty() -> item { Text("Участки не найдены.", color = Pst.textMuted, modifier = Modifier.padding(vertical = 12.dp)) }
                    else -> items(shown, key = { "section:" + it.id }) { row ->
                        SectionPickerRow(name = du61SectionTitle(row.name), subtitle = null, selected = false) { if (!opening) onPick(row.id) }
                    }
                }
            }
        }
    }
}

private fun archiveSectionTarget(
    owner: SectionProfile, reversed: Boolean, trackLabel: String?, leg: String? = null,
    inlineDirection: Boolean = false,
): Du61AddTarget {
    val direction = if (reversed) "-" else "+"
    return Du61AddTarget(owner, owner.id + "|" + direction + "|" + leg.orEmpty(), leg, reversed, trackLabel, inlineDirection)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Du61ArchiveTargetPicker(
    rows: List<Du61ArchiveEntry>,
    sections: SectionProfileRepository,
    trackLabel: String?,
    onPick: (Du61AddTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val targets by produceState<List<Du61AddTarget>?>(null, rows, trackLabel) {
        value = withContext(Dispatchers.IO) {
            rows.groupBy { it.warning.sectionId }.flatMap { (id, entries) ->
                val owner = archiveOwner(sections, id)
                if (owner == null || !owner.hasProfile) return@flatMap emptyList()
                val leg = entries.first().leg
                if (trackLabel != null && trackLabel !in archiveTrackLabels(owner, archiveWindow(owner, leg)))
                    return@flatMap emptyList()
                if (leg == null) {
                    listOf(false, true).map { archiveSectionTarget(owner, it, trackLabel) }
                } else entries.map { it.storageKey }.distinct().map { key ->
                    Du61AddTarget(owner, key, leg, key.split('|').getOrNull(1) == "-", trackLabel)
                }
            }
        }
    }
    val available = targets
    if (available?.size == 1) {
        androidx.compose.runtime.LaunchedEffect(available) { onPick(available.single()) }
    } else if (available?.isEmpty() == true) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Участок недоступен") },
            text = { Text("Не удалось открыть профиль. Подключитесь к интернету или скачайте участок заранее.") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
        )
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Pst.bg) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding()) {
                PstSheetHeader("Выберите участок и направление", onDismiss, subtitle = "Мои ДУ-61")
                if (available == null) Text("Открываем профили…", color = Pst.textMuted, modifier = Modifier.padding(vertical = 12.dp))
                else LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 10.dp)) {
                    items(available, key = { it.storageKey }) { option ->
                        val owner = option.section
                        val direction = if (option.reversed) "${owner.toStation} → ${owner.fromStation}" else "${owner.fromStation} → ${owner.toStation}"
                        SectionPickerRow(name = du61SectionTitle(owner.name), subtitle = direction, selected = false) { onPick(option) }
                    }
                }
            }
        }
    }
}

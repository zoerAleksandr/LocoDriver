package com.z_company.route.component.servicephase

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import com.z_company.route.component.HeaderTextTile
import com.z_company.route.component.SwipeToRevealDelete
import com.z_company.route.component.ScreenHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

internal data class Du61ArchiveEntry(val leg: String?, val warning: TrackWarning, val storageKey: String) {
    val shareKey get() = warning.sectionId to warning.id
    val groupKey get() = leg?.let { "leg:$it" } ?: "section:${warning.sectionId}"
}

/** Predates section-wide directionless import. Accept only the two exact full-section keys. */
internal fun du61LegacyDirectionalKeys(neutralKey: String): Set<String> {
    val parts = neutralKey.split('|', limit = 3)
    if (parts.size != 3 || parts[1] != "*") return emptySet()
    val ends = parts[2].split('>', limit = 2)
    if (ends.size != 2 || ends.any(String::isBlank)) return emptySet()
    val sectionId = parts[0]
    val (from, to) = ends
    return setOf("$sectionId|+|$from>$to", "$sectionId|-|$to>$from")
}

private fun TrackWarning.isCommonPortableImport(): Boolean =
    trackLabel == null && runCatching { java.util.UUID.fromString(id).version() == 3 }.getOrDefault(false)

/** Present previously split imports together without changing keys or touching active warnings. */
internal fun du61MergeSplitCommonImports(entries: List<Du61ArchiveEntry>): List<Du61ArchiveEntry> {
    val legacyKeys = entries.asSequence()
        .filter { it.leg == null && it.warning.isCommonPortableImport() }
        .flatMap { du61LegacyDirectionalKeys(it.storageKey).asSequence() }
        .toSet()
    return entries.map { entry ->
        if (entry.storageKey in legacyKeys && entry.warning.isCommonPortableImport()) entry.copy(leg = null)
        else entry
    }.distinctBy { Triple(it.leg, it.warning.sectionId, it.warning.id) }
}

private fun archiveEntryTitle(
    entry: Du61ArchiveEntry,
    sectionNames: Map<String, String>,
    stationNames: Map<String, String>,
): String? =
    (entry.leg?.split('>', limit = 2)?.joinToString(" - ") {
        stationNames[it] ?: it.replaceFirstChar(Char::uppercase)
    } ?: sectionNames[entry.warning.sectionId]?.let(::du61SectionTitle))?.takeIf(String::isNotBlank)

private fun archiveTitleKey(title: String): String {
    fun clean(value: String) = value.trim().lowercase().replace('ё', 'е')
        .replace(Regex("""\s*[-–—→]\s*"""), "-")
        .replace(Regex("""\s+"""), " ")
    val points = title.split(du61StationSeparator).map(::clean)
    if (points.size < 2 || points.any(String::isBlank)) return clean(title)
    val forward = points.joinToString(">")
    val reverse = points.asReversed().joinToString(">")
    return minOf(forward, reverse)
}

/** A single visible row for a named section/leg, in either orientation. */
internal fun du61GroupArchiveByTitle(
    entries: List<Du61ArchiveEntry>,
    sectionNames: Map<String, String>,
    stationNames: Map<String, String>,
): Map<String, List<Du61ArchiveEntry>> =
    entries.groupBy { entry ->
        val displayKey = archiveEntryTitle(entry, sectionNames, stationNames)?.let(::archiveTitleKey)
        if (displayKey.isNullOrEmpty()) entry.groupKey else "title:$displayKey"
    }.mapValues { (_, rows) -> rows.distinctBy { it.shareKey to it.leg } }

internal fun du61ArchiveGroupTitle(
    rows: List<Du61ArchiveEntry>,
    sectionNames: Map<String, String>,
    stationNames: Map<String, String>,
): String {
    val first = archiveEntryTitle(rows.first(), sectionNames, stationNames) ?: return "Участок недоступен"
    val key = archiveTitleKey(first)
    return rows.asSequence().mapNotNull { sectionNames[it.warning.sectionId] }
        .map(::du61SectionTitle).firstOrNull { archiveTitleKey(it) == key } ?: first
}

internal fun du61ArchiveDirection(entry: Du61ArchiveEntry, ownerLabels: List<String>): String? =
    entry.leg?.takeIf { entry.warning.trackLabel == null && orderedDu61Paths(ownerLabels).size <= 1 }

internal data class Du61ArchiveInitialTrack(
    val path: String? = null,
    val general: Boolean = false,
    val unknown: Boolean = false,
)

internal fun du61InitialArchiveTrack(
    paths: List<String>, populatedPaths: Set<String>, hasGeneral: Boolean, hasUnknown: Boolean,
): Du61ArchiveInitialTrack = when {
    paths.size <= 1 -> Du61ArchiveInitialTrack()
    paths.any { it in populatedPaths } -> Du61ArchiveInitialTrack(path = paths.first { it in populatedPaths })
    hasGeneral -> Du61ArchiveInitialTrack(path = paths.first(), general = true)
    hasUnknown -> Du61ArchiveInitialTrack(path = paths.first(), unknown = true)
    else -> Du61ArchiveInitialTrack(path = paths.first())
}

/** Same select-all behaviour as the route list: only the current filter is toggled. */
internal fun <T> du61ToggleVisibleSelection(selected: Set<T>, visible: Set<T>): Set<T> =
    if (visible.isNotEmpty() && selected.containsAll(visible)) selected - visible else selected + visible

private data class Du61ArchiveInventory(val windowLabels: List<String>, val wholeSectionLabels: List<String>)

private data class Du61ArchiveSnapshot(
    val entries: List<Du61ArchiveEntry> = emptyList(),
    val sectionNames: Map<String, String> = emptyMap(),
    val stationNames: Map<String, String> = emptyMap(),
)

private fun stationKey(name: String) = name.lowercase().filter(Char::isLetterOrDigit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Du61ArchiveScreen(
    knownLegs: List<ServicePhase>,
    onDismiss: () -> Unit,
    incomingLink: String? = null,
    onImportDismiss: () -> Unit = {},
) {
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
    var directionChoice by rememberSaveable(selectedGroup) { mutableStateOf<String?>(null) }
    var showGeneral by rememberSaveable(selectedGroup) { mutableStateOf(false) }
    var showUnknownPaths by rememberSaveable(selectedGroup) { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Du61ArchiveEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<TrackWarning?>(null) }
    var closeSwipe by remember { mutableStateOf(0) }
    var sharing by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var pendingBulkDelete by remember { mutableStateOf<List<TrackWarning>>(emptyList()) }
    var adding by remember { mutableStateOf(false) }
    var catalogSectionId by remember { mutableStateOf<String?>(null) }
    var catalogLeg by remember { mutableStateOf<ServicePhase?>(null) }
    var catalogError by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Du61AddTarget?>(null) }
    var place by remember { mutableStateOf<WarningPlace?>(null) }
    val data = snapshot
    val groups = remember(data) {
        data?.let { du61GroupArchiveByTitle(it.entries, it.sectionNames, it.stationNames) }.orEmpty()
    }
    val current = selectedGroup?.let(groups::get)
    val sourceLegs = current.orEmpty().associate { it.warning.sectionId to it.leg }
    val tracksBySection by produceState<Map<String, Du61ArchiveInventory>?>(null, sourceLegs) {
        value = null
        value = withContext(Dispatchers.IO) {
            sourceLegs.mapValues { (id, leg) ->
                val owner = archiveOwner(sections, id)
                if (owner == null) Du61ArchiveInventory(emptyList(), emptyList())
                else Du61ArchiveInventory(archiveTrackLabels(owner, archiveWindow(owner, leg)), archiveTrackLabels(owner, null))
            }
        }
    }
    val catalog = tracksBySection
    fun entryDirection(entry: Du61ArchiveEntry): String? =
        du61ArchiveDirection(entry, catalog?.get(entry.warning.sectionId)?.wholeSectionLabels.orEmpty())
    val directions = if (catalog == null) emptyList() else current.orEmpty().mapNotNull(::entryDirection).distinct()
    val shownDirection = if (directions.size > 1) directionChoice?.takeIf { it in directions }
        ?: directions.first() else null
    val directionEntries = current.orEmpty().filter {
        shownDirection == null || entryDirection(it).let { direction -> direction == null || direction == shownDirection }
    }
    fun directionTitle(direction: String, separator: String): String =
        direction.split('>', limit = 2).joinToString(separator) { data?.stationNames?.get(it) ?: it.replaceFirstChar(Char::uppercase) }
    val paths = remember(sourceLegs, catalog) {
        if (catalog != null && catalog.keys == sourceLegs.keys) orderedDu61Paths(catalog.values.flatMap { it.windowLabels }) else emptyList()
    }
    val unknownPaths = directionEntries.filter {
        val label = it.warning.trackLabel
        label != null && label !in catalog?.get(it.warning.sectionId)?.windowLabels.orEmpty()
    }
    val generalEntries = directionEntries.filter { it.warning.trackLabel == null }
    val populatedPaths = directionEntries.mapNotNull { entry ->
        entry.warning.trackLabel?.takeIf { it in catalog?.get(entry.warning.sectionId)?.windowLabels.orEmpty() }
    }.toSet()
    val autoTrack = du61InitialArchiveTrack(paths, populatedPaths, generalEntries.isNotEmpty(), unknownPaths.isNotEmpty())
    val explicitPath = trackChoice?.takeIf { it in paths }
    val manualGeneral = showGeneral && generalEntries.isNotEmpty()
    val manualUnknown = showUnknownPaths && unknownPaths.isNotEmpty()
    val useAutoTrack = explicitPath == null && !manualGeneral && !manualUnknown
    val selectedPath = if (paths.size > 1) explicitPath ?: autoTrack.path else null
    val generalVisible = selectedPath != null && (manualGeneral || useAutoTrack && autoTrack.general)
    val unknownVisible = selectedPath != null && (manualUnknown || useAutoTrack && autoTrack.unknown)
    val visible = (when {
        selectedPath == null -> directionEntries
        generalVisible -> generalEntries
        unknownVisible -> unknownPaths
        else -> directionEntries.filter {
            du61MatchesPath(it.warning.trackLabel, selectedPath, catalog?.get(it.warning.sectionId)?.windowLabels.orEmpty())
        }
    }).distinctBy(Du61ArchiveEntry::shareKey)

    var shareExcluded by remember(selectedGroup, selectedPath, generalVisible, unknownVisible, shownDirection) {
        mutableStateOf(emptySet<Pair<String, String>>())
    }
    var bulkKeys by remember(selectedGroup, shownDirection) { mutableStateOf(emptySet<Pair<String, String>>()) }
    val picking = sharing || selecting
    val shareAction = rememberDu61ShareAction {
        sharing = false
        selecting = false
        shareExcluded = emptySet()
        bulkKeys = emptySet()
    }
    fun stopPicking() {
        sharing = false
        selecting = false
        shareExcluded = emptySet()
        bulkKeys = emptySet()
        shareAction.error = null
    }
    fun toggleWarning(entry: Du61ArchiveEntry) {
        if (shareAction.busy) return
        val key = entry.shareKey
        if (selecting) bulkKeys = if (key in bulkKeys) bulkKeys - key else bulkKeys + key
        else shareExcluded = if (key in shareExcluded) shareExcluded - key else shareExcluded + key
        shareAction.error = null
    }
    val visibleKeys = visible.map(Du61ArchiveEntry::shareKey).toSet()
    val allVisibleSelected = visibleKeys.isNotEmpty() && bulkKeys.containsAll(visibleKeys)
    val marked = (if (selecting) directionEntries.filter { it.shareKey in bulkKeys }
        else visible.filterNot { it.shareKey in shareExcluded })
        .distinctBy(Du61ArchiveEntry::shareKey).map { it.warning }
    val tooManyMarked = marked.size > Du61ShareLink.maxWarnings
    val groupScroll = rememberLazyListState()
    val detailScroll = androidx.compose.runtime.key(selectedGroup, selectedPath, generalVisible, unknownVisible, shownDirection) { rememberLazyListState() }
    fun title(rows: List<Du61ArchiveEntry>): String =
        du61ArchiveGroupTitle(rows, data?.sectionNames.orEmpty(), data?.stationNames.orEmpty())
    val back: () -> Unit = {
        if (picking) {
            if (!shareAction.busy) stopPicking()
        } else if (selectedGroup == null) onDismiss()
        else { selectedGroup = null; adding = false; catalogSectionId = null; catalogLeg = null; target = null; place = null }
    }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier.fillMaxSize().background(Pst.bg).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ScreenHeader(
                title = "Мои ДУ-61",
                navigation = {
                    if (selecting) HeaderTextTile(if (allVisibleSelected) "Снять" else "Все", {
                        if (!shareAction.busy) {
                            bulkKeys = du61ToggleVisibleSelection(bulkKeys, visibleKeys)
                            shareAction.error = null
                        }
                    }, enabled = visibleKeys.isNotEmpty() && !shareAction.busy)
                    else HeaderBackTile(back)
                },
                actions = {
                    if (selecting || current != null && !sharing && visible.isNotEmpty()) {
                        HeaderTextTile(if (selecting) "Готово" else "Выбрать", {
                            if (!shareAction.busy) {
                                if (selecting) stopPicking()
                                else {
                                    shareAction.error = null
                                    bulkKeys = emptySet()
                                    selecting = true
                                }
                            }
                        }, enabled = !shareAction.busy)
                    }
                },
            )
            if (current != null) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(title(current), style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                        color = Pst.text)
                    if (selecting) Text("Выбрано: ${marked.size}", style = Pst.sans.copy(fontSize = 13.sp),
                        color = Pst.textMuted)
                }
            }
            if (current != null && shownDirection != null) {
                FlowRow(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    directions.forEach { direction ->
                        Du61PathTab(directionTitle(direction, " → "), direction == shownDirection) {
                            if (!shareAction.busy) {
                                if (directionChoice != direction) {
                                    trackChoice = null
                                    showGeneral = false
                                    showUnknownPaths = false
                                }
                                directionChoice = direction
                                shareAction.error = null
                            }
                        }
                    }
                }
            }
            if (current != null && selectedPath != null) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        paths.forEach { label ->
                            Du61PathTab("Путь $label", !generalVisible && !unknownVisible && label == selectedPath) {
                                if (!shareAction.busy) {
                                    shareAction.error = null
                                    trackChoice = label
                                    showGeneral = false
                                    showUnknownPaths = false
                                }
                            }
                        }
                        if (generalEntries.isNotEmpty()) Du61PathTab("Общее", generalVisible) {
                            if (!shareAction.busy) {
                                shareAction.error = null
                                showGeneral = true
                                showUnknownPaths = false
                            }
                        }
                    }
                    if (unknownPaths.isNotEmpty()) TextButton(enabled = !shareAction.busy, onClick = {
                        shareAction.error = null
                        showGeneral = false
                        if (unknownVisible) trackChoice = selectedPath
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
            } else if (current != null && visible.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(if (generalVisible) "Общих предупреждений нет." else "На этом пути предупреждений нет",
                        textAlign = TextAlign.Center, style = Pst.sans.copy(fontSize = 14.sp), color = Pst.textMuted)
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
                                    Text(rows.distinctBy(Du61ArchiveEntry::shareKey).size.toString(), style = Pst.mono.copy(fontSize = 14.sp), color = Pst.accent)
                                    PstIcon(PstIcons.ChevronRight, 20.dp, Pst.textMuted)
                                }
                            }
                        }
                    } else {
                        items(visible, key = { "${it.storageKey}:${it.warning.id}" }) { entry ->
                            val w = entry.warning
                            val bounds = listOfNotNull(w.startAbsKm, w.endAbsKm).takeIf { it.size == 2 }
                                ?.joinToString(" — ") { KmMarks.position(it).textToPicket() }
                            SwipeToRevealDelete(
                                modifier = Modifier.fillMaxWidth(),
                                onDeleteClick = { pendingDelete = w },
                                onContentClick = { if (picking) toggleWarning(entry) else editing = entry },
                                onContentLongClick = if (picking) null else ({ pendingDelete = w }),
                                swipeEnabled = !picking,
                                closeSignal = closeSwipe, backgroundVerticalPadding = 0.dp,
                                itemKey = "${entry.storageKey}:${w.id}",
                            ) {
                                RestrictionItem(
                                    place = w.place.ifBlank { data.sectionNames[w.sectionId] ?: "Место не указано" }.let {
                                        if (unknownVisible || paths.isEmpty()) restrictionPlaceWithTrack(it, w.trackLabel) else it
                                    },
                                    limit = w.speedKmh?.let { "$it км/ч" }, exceeded = false, kmText = bounds,
                                    boldTitle = if (w.type == WarningType.SPEED) null else w.title,
                                    leading = {
                                        AnimatedVisibility(picking,
                                            enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
                                            exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
                                        ) {
                                            Checkbox(checked = if (selecting) entry.shareKey in bulkKeys else entry.shareKey !in shareExcluded,
                                                onCheckedChange = { toggleWarning(entry) },
                                                enabled = !shareAction.busy,
                                                colors = CheckboxDefaults.colors(checkedColor = Pst.cta,
                                                    checkmarkColor = Pst.ctaInk, uncheckedColor = Pst.borderStrong))
                                        }
                                    },
                                    trailing = {
                                        AnimatedVisibility(!picking, enter = fadeIn(), exit = fadeOut()) {
                                            WarningEditButton { if (!picking) editing = entry }
                                        }
                                    },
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
            }
            Du61BottomActions(
                message = if (!picking) null else ({
                    val message = when {
                        tooManyMarked -> "В одну ссылку можно включить до ${Du61ShareLink.maxWarnings} предупреждений."
                        shareAction.error != null -> shareAction.error
                        else -> null
                    }
                    message?.let { Text(it, color = Pst.danger, style = Pst.sans.copy(fontSize = 13.sp)) }
                }),
            ) {
                if (current != null) {
                    if (selecting) {
                        Du61BottomAction("Удалить выбранные", com.z_company.route.R.drawable.delete_24px,
                            { pendingBulkDelete = marked }, enabled = marked.isNotEmpty() && !shareAction.busy)
                    } else if (sharing) {
                        PstButton("Отмена", { stopPicking() }, kind = PstButtonKind.TEXT,
                            enabled = !shareAction.busy, height = 52.dp)
                    } else {
                        Du61BottomAction("Поделиться", com.z_company.route.R.drawable.share_24px, {
                            shareExcluded = emptySet()
                            shareAction.error = null
                            sharing = true
                        }, enabled = visible.isNotEmpty())
                    }
                }
                Crossfade(picking, modifier = Modifier.weight(1f), label = "Действие ДУ-61") { isPicking ->
                    if (isPicking) {
                        PstButton("Поделиться (${marked.size})", {
                            if (picking && current != null) shareAction.send(marked,
                                shownDirection?.let { directionTitle(it, " - ") } ?: title(current))
                        }, Modifier.fillMaxWidth(), kind = PstButtonKind.CTA, height = 52.dp,
                            enabled = picking && marked.isNotEmpty() && !shareAction.busy && !tooManyMarked)
                    } else {
                        Du61BottomAction("Добавить", com.z_company.core.R.drawable.ic_add,
                            { if (!picking) adding = true }, modifier = Modifier.fillMaxWidth(),
                            enabled = !picking, isAdd = true)
                    }
                }
            }
        }
        incomingLink?.let { url -> Du61ImportFromLink(url, onImportDismiss) }
        if (adding && current == null) {
            Du61ArchiveCatalogPicker(sections, myLegs,
                opening = catalogSectionId != null || catalogLeg != null, failed = catalogError,
                onPick = { id -> catalogError = false; catalogSectionId = id },
                onPickLeg = { phase -> catalogError = false; catalogLeg = phase },
                onDismiss = { adding = false; catalogSectionId = null; catalogLeg = null; catalogError = false })
        }
        if (adding && current != null) {
            Du61ArchiveTargetPicker(directionEntries, sections,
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
                    hint = if (candidates.isEmpty()) "В профиле нет доступных станций или перегонов."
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
                    onOther = null,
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
    editing?.let { entry ->
        val original = entry.warning
        PastWarningEditSheet(
            original = original, stops = emptyList(),
            loadOwner = { id -> sections.cached(id) ?: sections.section(id, refresh = false) },
            placeWindow = { owner -> archiveWindow(owner, entry.leg) },
            onSave = { updated ->
                if (!withContext(Dispatchers.IO) { store.replacePast(original, updated) }) {
                    return@PastWarningEditSheet "Запись изменилась или недоступна. Откройте её заново."
                }
                editRevision++
                editing = null
                null
            },
            onDelete = { pendingDelete = original },
            onDismiss = { editing = null },
        )
    }
    pendingDelete?.let { original ->
        Du61DeleteConfirmation(
            warning = original,
            delete = { withContext(Dispatchers.IO) { store.deletePast(original) } },
            onDismiss = { pendingDelete = null; closeSwipe++ },
            onDeleted = {
                if (editing?.warning?.id == original.id) editing = null
                pendingDelete = null
                closeSwipe++
            },
        )
    }
    if (pendingBulkDelete.isNotEmpty()) {
        val batch = pendingBulkDelete
        Du61DeleteConfirmation(
            warnings = batch,
            delete = { withContext(Dispatchers.IO) { store.deletePastBatch(batch) } },
            onDismiss = { pendingBulkDelete = emptyList() },
            onDeleted = {
                pendingBulkDelete = emptyList()
                stopPicking()
                Toast.makeText(context, "Удалено: ${batch.size}", Toast.LENGTH_SHORT).show()
            },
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

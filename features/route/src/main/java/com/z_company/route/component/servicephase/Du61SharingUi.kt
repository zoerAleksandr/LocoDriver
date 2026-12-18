package com.z_company.route.component.servicephase

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.RestrictionTracks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.route.component.HeaderBackTile
import com.z_company.route.component.HeaderTile
import com.z_company.route.component.separateSheetFromScroll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

internal class Du61ShareAction {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    lateinit var send: (List<TrackWarning>, String?) -> Unit
}

@Composable
internal fun rememberDu61ShareAction(onShared: () -> Unit): Du61ShareAction {
    val context = LocalContext.current
    val repo: SectionProfileRepository = koinInject()
    val scope = rememberCoroutineScope()
    val afterSend by rememberUpdatedState(onShared)
    val action = remember { Du61ShareAction() }
    action.send = { warnings, shoulder ->
        val marked = warnings.distinctBy { it.sectionId to it.id }
        if (!action.busy && marked.isNotEmpty() && marked.size <= Du61ShareLink.maxWarnings) {
            action.busy = true
            action.error = null
            scope.launch {
                try {
                    val (textOnly, linked) = marked.partition { it.sectionId == RestrictionPass.NO_SECTION }
                    val profiles = if (linked.isEmpty()) emptyMap() else loadDu61Owners(repo, linked.map { it.sectionId })
                    val rows = withContext(Dispatchers.Default) {
                        linked.mapNotNull { w -> profiles[w.sectionId]?.let { Du61ShareLink.portable(w, it) } }
                    }
                    if (rows.size != linked.size) {
                        action.error = "Не удалось подтвердить ось или границы одной из выбранных записей."
                    } else {
                        val message = withContext(Dispatchers.Default) { du61OutgoingMessage(rows, textOnly, shoulder) }
                        if (message == null) action.error = "Не удалось сформировать ссылку. Попробуйте выбрать меньше записей."
                        else {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, du61EmailSubject(shoulder,
                                    rows.mapNotNull { profiles[it.warning.sectionId]?.name }))
                                putExtra(Intent.EXTRA_TEXT, message)
                            }
                            context.startActivity(Intent.createChooser(send, "Поделиться предупреждениями ДУ-61"))
                            afterSend()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    action.error = "Не удалось открыть меню отправки."
                } finally {
                    action.busy = false
                }
            }
        }
    }
    return action
}

@Composable
internal fun Du61ShareDialog(warnings: List<TrackWarning>, shoulder: String?, onDismiss: () -> Unit) {
    val action = rememberDu61ShareAction(onDismiss)
    val available = remember(warnings) { warnings.distinctBy { it.sectionId to it.id } }
    var excluded by remember(available) { mutableStateOf(emptySet<Int>()) }
    val selected = available.indices.filterNot(excluded::contains)
    Du61TransferScreen(
        title = "Поделиться предупреждениями",
        message = "Нет предупреждений для отправки.".takeIf { available.isEmpty() },
        help = "В одну ссылку помещается до ${Du61ShareLink.maxWarnings} предупреждений. Записи без привязки к участку отправляются текстом, без импорта. Номер поезда, маршрутный лист и данные проследования не передаются. Любой, у кого есть ссылка и приложение, сможет увидеть выбранные предупреждения, включая примечания.",
        busy = action.busy, onDismiss = onDismiss,
        footer = {
            val tooMany = selected.size > Du61ShareLink.maxWarnings
            (if (tooMany) "Снимите отметки: в одну ссылку можно включить до ${Du61ShareLink.maxWarnings} предупреждений." else action.error)
                ?.let { Text(it, color = Pst.danger, style = Pst.sans.copy(fontSize = 13.sp)) }
            PstButton("Поделиться (${selected.size})", { action.send(selected.map(available::get), shoulder) },
                kind = PstButtonKind.CTA, modifier = Modifier.fillMaxWidth(), enabled = selected.isNotEmpty() && !action.busy && !tooMany)
        },
    ) {
        itemsIndexed(available, key = { _, w -> w.sectionId to w.id }) { index, w ->
            TransferWarningCard(w, checked = index !in excluded, enabled = !action.busy,
                problem = "Без привязки к участку · только текст".takeIf { w.sectionId == RestrictionPass.NO_SECTION },
                onToggle = {
                    excluded = if (index in excluded) excluded - index else excluded + index
                    action.error = null
                })
        }
    }
}

private data class Du61ImportPreview(
    val entries: List<Du61ShareLink.Entry> = emptyList(),
    val profiles: Map<String, SectionProfile> = emptyMap(),
    val approved: Map<Int, TrackWarning> = emptyMap(),
    val loading: Boolean = true,
    val invalid: Boolean = false,
)

@Composable
fun Du61ImportFromLink(url: String, onDismiss: () -> Unit) {
    val repo: SectionProfileRepository = koinInject()
    val context = LocalContext.current
    val store = remember(context) { TrackWarningStore(context) }
    Du61ImportReview(url, onDismiss, store) { ids -> loadDu61Owners(repo, ids) }
}

/** Numbered paths and all common warnings on a multi-track section do not require a direction. */
internal fun du61NeedsImportDirection(warning: TrackWarning, owner: SectionProfile): Boolean =
    warning.trackLabel == null &&
        orderedDu61Paths(owner.trackRanges.flatMap { it.labels }).size <= 1

internal fun du61TransferBounds(warning: TrackWarning, verifiedOwner: SectionProfile? = null): String? {
    fun format(first: Double, last: Double) = listOf(first, last).joinToString(" — ") {
        KmMarks.position(it).textToPicket()
    }
    val start = warning.startAbsKm
    val end = warning.endAbsKm
    if (start != null && end != null) return format(start, end)
    val resolved = verifiedOwner?.let { RestrictionTracks.resolve(it, warning) } ?: return null
    val marks = resolved.profile.kmMarks
    val from = KmMarks.toAbs(marks, resolved.warning.fromKm)?.takeIf { it.isFinite() && it >= 0 } ?: return null
    val to = KmMarks.toAbs(marks, resolved.warning.toKm)?.takeIf { it.isFinite() && it >= 0 } ?: return null
    return format(from, to)
}

@Composable
internal fun Du61ImportReview(
    url: String,
    onDismiss: () -> Unit,
    store: TrackWarningStore,
    loadProfiles: suspend (List<String>) -> Map<String, SectionProfile>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preview by produceState(Du61ImportPreview(), url) {
        value = Du61ImportPreview()
        val entries = withContext(Dispatchers.Default) { Du61ShareLink.decode(url) }
        if (entries == null) {
            value = Du61ImportPreview(loading = false, invalid = true)
            return@produceState
        }
        val profiles = loadProfiles(entries.map { it.warning.sectionId })
        val approved = withContext(Dispatchers.Default) {
            entries.mapIndexedNotNull { index, e ->
                profiles[e.warning.sectionId]?.let { Du61ShareLink.validated(e, it) }?.let { index to it }
            }.toMap()
        }
        value = Du61ImportPreview(entries, profiles, approved, loading = false)
    }
    var excluded by remember(url) { mutableStateOf(emptySet<Int>()) }
    var directions by remember(url) { mutableStateOf(emptyMap<String, Boolean>()) }
    var busy by remember(url) { mutableStateOf(false) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    val selected = preview.approved.filterKeys { it !in excluded }.values.toList()
    val requiredDirections = selected.filter { w -> du61NeedsImportDirection(w, preview.profiles.getValue(w.sectionId)) }
        .map { it.sectionId }.toSet()
    val message = when {
        preview.loading -> "Проверяем исходные участки и границы."
        preview.invalid -> "Ссылка повреждена или её формат не поддерживается."
        else -> null
    }
    val sectionGroups = preview.entries.indices.groupBy { preview.entries[it].warning.sectionId }
    val sectionSubtitle = when (sectionGroups.size) {
        0 -> null
        1 -> preview.profiles[sectionGroups.keys.single()]?.name?.takeIf(String::isNotBlank)
            ?: "Участок недоступен"
        else -> "Участки в полученной выписке"
    }
    Du61TransferScreen(
        title = "Импорт ДУ-61",
        subtitle = sectionSubtitle,
        message = message,
        help = "Проверьте путь и границы. Предупреждения сохранятся в «Мои ДУ-61» (Главная → Инструменты) и не станут действующими. Используйте только после сверки с действующим предупреждением.".takeIf { message == null },
        helpTitle = "Как работает импорт",
        busy = busy, onDismiss = onDismiss, asSheet = true,
        footer = {
            error?.let { Text(it, color = Pst.danger, style = Pst.sans.copy(fontSize = 13.sp)) }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PstButton("Не сохранять", onDismiss, kind = PstButtonKind.TEXT,
                    enabled = !busy, height = 48.dp, fontSize = 14)
                PstButton("Сохранить", {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val records = selected.map { w ->
                                val owner = preview.profiles.getValue(w.sectionId)
                                val directed = du61NeedsImportDirection(w, owner)
                                val reverse = directed && directions.getValue(w.sectionId)
                                val names = if (reverse) owner.toStation to owner.fromStation else owner.fromStation to owner.toStation
                                fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
                                val dir = when {
                                    !directed -> "*"
                                    reverse -> "-"
                                    else -> "+"
                                }
                                "${w.sectionId}|$dir|${norm(names.first)}>${norm(names.second)}" to w
                            }
                            val count = withContext(Dispatchers.IO) { store.importPast(records, rejectLegacyDuplicates = true) }
                            if (count == null) error = "Не удалось сохранить историю предупреждений."
                            else {
                                Toast.makeText(context, if (count == 0) "Эти предупреждения уже сохранены" else "Сохранено в «Мои ДУ-61»: $count", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                        } finally {
                            busy = false
                        }
                    }
                }, modifier = Modifier.weight(1f), kind = PstButtonKind.CTA,
                    height = 48.dp, fontSize = 14, enabled = !busy && !preview.loading && !preview.invalid &&
                        selected.isNotEmpty() && requiredDirections.all(directions::containsKey))
            }
        },
    ) {
        sectionGroups.forEach { (id, indices) ->
            val owner = preview.profiles[id]
            if (sectionGroups.size > 1) item(key = "section:$id") {
                Text(owner?.name?.takeIf(String::isNotBlank) ?: "Участок недоступен",
                    style = Pst.sans.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = Pst.text, modifier = Modifier.padding(top = 4.dp))
            }
            if (owner != null && id in requiredDirections) item(key = "direction:$id") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Направление", style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                    listOf(false, true).forEach { reverse ->
                        val label = if (reverse) "${owner.toStation} → ${owner.fromStation}" else "${owner.fromStation} → ${owner.toStation}"
                        PstButton(label, { directions = directions + (id to reverse) }, modifier = Modifier.fillMaxWidth(),
                            kind = if (directions[id] == reverse) PstButtonKind.FILLED else PstButtonKind.TONAL,
                            enabled = !busy, height = 48.dp, maxLines = 2)
                    }
                }
            }
            itemsIndexed(indices, key = { _, index -> preview.entries[index].warning.id }) { _, index ->
                val e = preview.entries[index]
                val problem = when {
                    index in preview.approved -> null
                    owner == null || !owner.hasProfile -> "Участок недоступен. Запись не сохранится."
                    owner.axisHash != e.axisHash -> "Ось участка отличается. Запись не сохранится."
                    else -> "Не совпали километры или путь. Запись не сохранится."
                }
                TransferWarningCard(e.warning, checked = index !in excluded,
                    enabled = !busy, problem = problem, importCard = true,
                    bounds = du61TransferBounds(e.warning, owner.takeIf { index in preview.approved }),
                    onToggle = { excluded = if (index in excluded) excluded - index else excluded + index })
            }
        }
    }
}

private suspend fun loadDu61Owners(repo: SectionProfileRepository, ids: List<String>): Map<String, SectionProfile> {
    val result = mutableMapOf<String, SectionProfile>()
    withContext(Dispatchers.IO) {
        withTimeoutOrNull(12_000) {
            for (id in ids.distinct()) {
                try {
                    val owner = repo.cached(id) ?: repo.section(id, refresh = false)
                    if (owner != null) result[id] = owner
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // One unavailable section does not hide the rest of the preview.
                }
            }
        }
    }
    return result
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Du61TransferScreen(
    title: String, message: String?, busy: Boolean, onDismiss: () -> Unit,
    help: String? = null,
    helpTitle: String = "Как работает отправка",
    subtitle: String? = null,
    asSheet: Boolean = false,
    footer: @Composable () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    var showHelp by remember { mutableStateOf(false) }
    val body: @Composable (Modifier) -> Unit = { size ->
        Column(size.background(Pst.bg),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                HeaderBackTile({ if (!busy) onDismiss() })
                Text(title, modifier = Modifier.weight(1f),
                    style = Pst.sans.copy(fontSize = 21.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                if (help != null) HeaderTile(onClick = { showHelp = true }, description = helpTitle, enabled = !busy) {
                    Text("?", style = Pst.sans.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                }
            }
            LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (message != null) item { Text(message, style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Pst.textMuted) }
                content()
            }
            HorizontalDivider(color = Pst.border)
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) { footer() }
        }
    }
    if (asSheet) {
        val busyNow by rememberUpdatedState(busy)
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true,
            confirmValueChange = { !busyNow || it != SheetValue.Hidden })
        ModalBottomSheet(
            onDismissRequest = { if (!busy) onDismiss() },
            sheetState = state,
            containerColor = Pst.bg,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { PstGrabber() },
        ) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.9f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PstSheetHeader(title, onClose = onDismiss, subtitle = subtitle, closeEnabled = !busy, emphasizeSubtitle = true, action = if (help == null) null else ({
                    HeaderTile(onClick = { showHelp = true }, description = helpTitle, enabled = !busy) {
                        Text("?", style = Pst.sans.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                    }
                }))
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f)
                        .padding(horizontal = 16.dp).separateSheetFromScroll(),
                    contentPadding = PaddingValues(bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (message != null) item {
                        Text(message, style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Pst.textMuted)
                    }
                    content()
                }
                PstSheetFooter { footer() }
            }
        }
    } else {
        Dialog(onDismissRequest = { if (!busy) onDismiss() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                dismissOnBackPress = !busy, dismissOnClickOutside = false)) {
            body(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding())
        }
    }
    if (showHelp && help != null && asSheet) {
        Dialog(onDismissRequest = { showHelp = false }) {
            Column(
                Modifier.widthIn(max = 420.dp).fillMaxWidth()
                    .background(Pst.surface, RoundedCornerShape(20.dp)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(helpTitle, style = Pst.sans.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                Text(help, style = Pst.sans.copy(fontSize = 14.sp, lineHeight = 20.sp), color = Pst.text)
                PstButton("Закрыть", { showHelp = false }, kind = PstButtonKind.TEXT,
                    modifier = Modifier.align(Alignment.End))
            }
        }
    } else if (showHelp && help != null) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(helpTitle) },
            text = { Text(help) },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("Закрыть") } },
        )
    }
}

@Composable
private fun TransferWarningCard(
    w: TrackWarning, checked: Boolean, enabled: Boolean, problem: String? = null,
    importCard: Boolean = false, bounds: String? = du61TransferBounds(w), onToggle: () -> Unit,
) {
    RestrictionItem(
        place = w.place.ifBlank { "Место не подписано" },
        limit = w.speedKmh?.let { "$it км/ч" }, exceeded = false, kmText = bounds,
        boldTitle = if (w.type == WarningType.SPEED) null else w.type.title,
        modifier = Modifier.clickable(enabled = enabled, onClick = onToggle),
        showPlaceLabel = !importCard,
        leading = {
            if (importCard) {
                Checkbox(checked, onCheckedChange = { onToggle() }, enabled = enabled,
                    colors = CheckboxDefaults.colors(
                        checkedColor = Pst.cta, checkmarkColor = Pst.ctaInk, uncheckedColor = Pst.borderStrong,
                    ))
            } else {
                Checkbox(checked, onCheckedChange = { onToggle() }, enabled = enabled)
            }
        },
        extra = {
            if (importCard && bounds == null) Text("Километр и пикет не указаны",
                style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
            w.trackLabel?.let { Text("Путь $it", style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted) }
            if (w.note.isNotBlank()) Text(w.note, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
            problem?.let { Text(it, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.danger) }
        },
    )
}

package com.z_company.route.component.servicephase

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import com.z_company.route.component.HeaderBackTile
import com.z_company.route.component.HeaderTile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

@Composable
internal fun Du61ShareDialog(warnings: List<TrackWarning>, shoulder: String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val repo: SectionProfileRepository = koinInject()
    val scope = rememberCoroutineScope()
    val available = remember(warnings) { warnings.distinctBy { it.sectionId to it.id } }
    var excluded by remember(available) { mutableStateOf(emptySet<Int>()) }
    val selected = available.indices.filterNot(excluded::contains)
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Du61TransferScreen(
        title = "Поделиться предупреждениями",
        message = "Нет предупреждений для отправки.".takeIf { available.isEmpty() },
        help = "В одну ссылку помещается до ${Du61ShareLink.maxWarnings} предупреждений. Записи без привязки к участку отправляются текстом, без импорта. Номер поезда, маршрутный лист и данные проследования не передаются. Любой, у кого есть ссылка и приложение, сможет увидеть выбранные предупреждения, включая примечания.",
        busy = busy, onDismiss = onDismiss,
        footer = {
            val tooMany = selected.size > Du61ShareLink.maxWarnings
            (if (tooMany) "Снимите отметки: в одну ссылку можно включить до ${Du61ShareLink.maxWarnings} предупреждений." else error)
                ?.let { Text(it, color = Pst.danger, style = Pst.sans.copy(fontSize = 13.sp)) }
            PstButton("Поделиться (${selected.size})", {
                busy = true
                error = null
                scope.launch {
                    try {
                        val marked = selected.map(available::get)
                        val (textOnly, linked) = marked.partition { it.sectionId == RestrictionPass.NO_SECTION }
                        val profiles = if (linked.isEmpty()) emptyMap() else loadDu61Owners(repo, linked.map { it.sectionId })
                        val rows = withContext(Dispatchers.Default) {
                            linked.mapNotNull { w -> profiles[w.sectionId]?.let { Du61ShareLink.portable(w, it) } }
                        }
                        if (rows.size != linked.size) {
                            error = "Не удалось подтвердить ось или границы одной из выбранных записей."
                        } else {
                            val message = withContext(Dispatchers.Default) { du61OutgoingMessage(rows, textOnly, shoulder) }
                            if (message == null) error = "Не удалось сформировать ссылку. Попробуйте выбрать меньше записей."
                            else {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, message)
                                }
                                context.startActivity(Intent.createChooser(send, "Поделиться предупреждениями ДУ-61"))
                                onDismiss()
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        error = "Не удалось открыть меню отправки."
                    } finally {
                        busy = false
                    }
                }
            }, kind = PstButtonKind.CTA, modifier = Modifier.fillMaxWidth(), enabled = selected.isNotEmpty() && !busy && !tooMany)
        },
    ) {
        itemsIndexed(available, key = { _, w -> w.sectionId to w.id }) { index, w ->
            TransferWarningCard(w, checked = index !in excluded, enabled = !busy,
                problem = "Без привязки к участку · только текст".takeIf { w.sectionId == RestrictionPass.NO_SECTION },
                onToggle = {
                excluded = if (index in excluded) excluded - index else excluded + index
                error = null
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
    val scope = rememberCoroutineScope()
    val preview by produceState(Du61ImportPreview(), url) {
        value = Du61ImportPreview()
        val entries = withContext(Dispatchers.Default) { Du61ShareLink.decode(url) }
        if (entries == null) {
            value = Du61ImportPreview(loading = false, invalid = true)
            return@produceState
        }
        val profiles = loadDu61Owners(repo, entries.map { it.warning.sectionId })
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
    val requiredDirections = selected.map { it.sectionId }.toSet()
    val message = when {
        preview.loading -> "Проверяем исходные участки и границы."
        preview.invalid -> "Ссылка повреждена или её формат не поддерживается."
        else -> null
    }
    Du61TransferScreen(
        title = "Импорт предупреждений ДУ-61",
        message = message,
        help = "Проверьте границы и выберите направление. Предупреждения сохранятся в «Мои ДУ-61» (Главная → Инструменты) и не станут действующими. Используйте только после сверки с действующим предупреждением.".takeIf { message == null },
        helpTitle = "Как работает импорт",
        busy = busy, onDismiss = onDismiss,
        footer = {
            error?.let { Text(it, color = Pst.danger, style = Pst.sans.copy(fontSize = 13.sp)) }
            if (!preview.loading && !preview.invalid) {
                PstButton("Сохранить в «Мои ДУ-61» (${selected.size})", {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val records = selected.map { w ->
                                val owner = preview.profiles.getValue(w.sectionId)
                                val reverse = directions.getValue(w.sectionId)
                                val names = if (reverse) owner.toStation to owner.fromStation else owner.fromStation to owner.toStation
                                fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
                                val dir = if (reverse) "-" else "+"
                                "${w.sectionId}|$dir|${norm(names.first)}>${norm(names.second)}" to w
                            }
                            val count = withContext(Dispatchers.IO) { store.importPast(records) }
                            if (count == null) error = "Не удалось сохранить историю предупреждений."
                            else {
                                Toast.makeText(context, if (count == 0) "Эти предупреждения уже сохранены" else "Сохранено в «Мои ДУ-61»: $count", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                        } finally {
                            busy = false
                        }
                    }
                }, modifier = Modifier.fillMaxWidth(), kind = PstButtonKind.CTA,
                    enabled = !busy && selected.isNotEmpty() && requiredDirections.all(directions::containsKey))
            }
        },
    ) {
        preview.entries.groupBy { it.warning.sectionId }.keys.forEach { id ->
            val owner = preview.profiles[id]
            if (owner != null && id in requiredDirections) item(key = "direction:$id") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Направление · ${owner.name}", style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
                    listOf(false, true).forEach { reverse ->
                        val label = if (reverse) "${owner.toStation} → ${owner.fromStation}" else "${owner.fromStation} → ${owner.toStation}"
                        PstButton(label, { directions = directions + (id to reverse) }, modifier = Modifier.fillMaxWidth(),
                            kind = if (directions[id] == reverse) PstButtonKind.FILLED else PstButtonKind.TONAL,
                            enabled = !busy, height = 48.dp, maxLines = 2)
                    }
                }
            }
        }
        itemsIndexed(preview.entries, key = { _, entry -> entry.warning.id }) { index, e ->
            val owner = preview.profiles[e.warning.sectionId]
            val problem = when {
                index in preview.approved -> null
                owner == null || !owner.hasProfile -> "Участок недоступен. Запись не сохранится."
                owner.axisHash != e.axisHash -> "Ось участка отличается. Запись не сохранится."
                else -> "Не совпали километры или путь. Запись не сохранится."
            }
            TransferWarningCard(e.warning, checked = index !in excluded,
                enabled = !busy, problem = problem,
                onToggle = { excluded = if (index in excluded) excluded - index else excluded + index })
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

@Composable
private fun Du61TransferScreen(
    title: String, message: String?, busy: Boolean, onDismiss: () -> Unit,
    help: String? = null,
    helpTitle: String = "Как работает отправка",
    footer: @Composable () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    var showHelp by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            dismissOnBackPress = !busy, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(Pst.bg).statusBarsPadding().navigationBarsPadding(),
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
    if (showHelp && help != null) {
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
    w: TrackWarning, checked: Boolean, enabled: Boolean, problem: String? = null, onToggle: () -> Unit,
) {
    val bounds = listOfNotNull(w.startAbsKm, w.endAbsKm).takeIf { it.size == 2 }
        ?.joinToString(" — ") { KmMarks.position(it).textToPicket() }
    RestrictionItem(
        place = w.place.ifBlank { "Место не подписано" },
        limit = w.speedKmh?.let { "$it км/ч" }, exceeded = false, kmText = bounds,
        boldTitle = if (w.type == WarningType.SPEED) null else w.type.title,
        modifier = Modifier.clickable(enabled = enabled, onClick = onToggle),
        leading = { Checkbox(checked, onCheckedChange = { onToggle() }, enabled = enabled) },
        extra = {
            w.trackLabel?.let { Text("Путь $it", style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted) }
            if (w.note.isNotBlank()) Text(w.note, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.textMuted)
            problem?.let { Text(it, style = Pst.sans.copy(fontSize = 12.sp), color = Pst.danger) }
        },
    )
}

package com.z_company.route.component.servicephase

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.util.generateId
import android.util.Base64
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.z_company.repository.SecureTokenStorage
import com.z_company.repository.remote_rest.RemoteRestClient
import java.util.UUID
import org.json.JSONObject
import com.z_company.route.component.AppAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import kotlin.math.roundToInt

internal data class ProfileNoteMarker(val axisKm: Double, val note: ProfileNote)

internal class ProfileNotesState(
    private val store: ProfileNoteStore,
    private val accountId: String,
    private val tokens: SecureTokenStorage,
    val section: SectionProfile,
    val segments: List<ProfileNoteSegment>,
) {
    data class Draft(val id: String, val location: ProfileNoteLocation?, val segment: ProfileNoteSegment?)

    var editor by mutableStateOf<Draft?>(null)
    var shown by mutableStateOf<List<ProfileNote>>(emptyList())
    var busy by mutableStateOf(false)
    val panelOpen: Boolean get() = editor != null || shown.isNotEmpty()

    fun closePanel() {
        if (busy) return
        editor = null
        shown = emptyList()
    }

    var markers by mutableStateOf<List<ProfileNoteMarker>>(emptyList())
        private set

    fun openEditor(axisKm: Double? = null) {
        if (busy) return
        shown = emptyList()
        val point = axisKm?.let { ProfileNoteLocation(it, KmMarks.toAbs(section.kmMarks, it)) }
        editor = Draft(generateId(), point, point?.let { segments.firstOrNull { s -> s.contains(point.axisKm) } })
    }

    suspend fun observe() {
        store.observe(accountId, section.id).collect { notes ->
            markers = withContext(Dispatchers.Default) {
                notes.mapNotNull { note -> note.axisKmOn(section, segments)?.let { ProfileNoteMarker(it, note) } }
            }
        }
    }

    private val changed = Channel<Unit>(Channel.CONFLATED)

    suspend fun sync() {
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                val token = sessionToken() ?: return
                val pending = store.pending(accountId, section.id)
                val snapshot = RemoteRestClient.profileNoteSyncApi.exchange(section.id, token, pending)
                if (sessionToken() == null) return
                currentCoroutineContext().ensureActive()
                store.merge(accountId, section, pending, snapshot)
                if (pending.size == 8) {
                    withTimeoutOrNull(1_000L) { changed.receive() }
                    continue
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Retry in foreground; offline data and queued mutations remain on disk.
            }
            withTimeoutOrNull(30_000L) { changed.receive() }
        }
    }

    private suspend fun sessionToken(): String? {
        val token = tokens.getAuthBearerTokenFlow().first() ?: return null
        if (token.length > 8192) return null
        val owner = runCatching {
            val payload = token.split('.').takeIf { it.size == 3 }?.get(1) ?: return null
            val claims = JSONObject(String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP)))
            UUID.fromString(claims.getString("sub"))
        }.getOrNull()
        return token.takeIf { owner != null && owner.toString().equals(accountId, true) }
    }

    suspend fun save(draft: Draft, location: ProfileNoteLocation, segment: ProfileNoteSegment?, text: String): Boolean =
        store.add(accountId, section.id, ProfileNote(draft.id, section.axisHash, location, segment, text))
            .also { if (it) changed.trySend(Unit) }

    suspend fun delete(noteId: String): Boolean =
        store.delete(accountId, section.id, noteId).also { if (it) changed.trySend(Unit) }
}

@Composable
internal fun rememberProfileNotes(section: SectionProfile?): ProfileNotesState? {
    if (section == null) return null
    val context = LocalContext.current.applicationContext
    val tokens: SecureTokenStorage = koinInject()
    val account by remember(tokens) { tokens.getUserIdFlow() }.collectAsState(initial = null)
    val accountId = account?.takeIf { it.isNotBlank() } ?: return null
    val store = remember(context) { ProfileNoteStore(context) }
    val state = remember(store, accountId, section) { ProfileNotesState(store, accountId, tokens, section, profileNoteSegments(section)) }
    LaunchedEffect(state) { state.observe() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { state.sync() } }
    return state
}

internal data class ProfileNoteAnchor(val position: Offset, val note: ProfileNote)

private data class ProfileNoteBadgePlacement(
    val topLeft: Offset, val tip: Offset, val aboveProfile: Boolean, val anchors: List<ProfileNoteAnchor>,
)

@Composable
internal fun ProfileNoteMarkers(
    anchors: List<ProfileNoteAnchor>, width: Float, height: Float,
    onOpen: (List<ProfileNote>) -> Unit, modifier: Modifier = Modifier,
) {
    if (anchors.isEmpty()) return
    val hitSize = 44.dp
    val density = LocalDensity.current.density
    val hit = hitSize.value * density
    if (width < hit || height < hit) return
    val half = hit / 2f
    fun centerX(anchor: ProfileNoteAnchor) = anchor.position.x.coerceIn(half, width - half)
    val groups = mutableListOf<MutableList<ProfileNoteAnchor>>()
    for (anchor in anchors.sortedBy { it.position.x }) {
        val group = groups.lastOrNull()
        if (group != null && centerX(anchor) - centerX(group.first()) < hit) group += anchor
        else groups.add(mutableListOf(anchor))
    }
    val placements = groups.map { group ->
        val centerX = centerX(group.first())
        val topPoint = group.minOf { it.position.y }
        val above = topPoint >= 40f * density
        val top = if (above) minOf(34f * density, topPoint - 40f * density)
        else (group.maxOf { it.position.y } + 3f * density).coerceAtMost(height - hit)
        ProfileNoteBadgePlacement(Offset(centerX - half, top),
            Offset(centerX, top + (if (above) 36f else 2f) * density), above, group)
    }
    val tint = Pst.accent
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            placements.forEach { placement ->
                placement.anchors.map { it.position }.distinct().forEach { position ->
                    drawLine(tint.copy(alpha = 0.8f), placement.tip, position, strokeWidth = 1.5.dp.toPx())
                }
            }
        }
        placements.forEach { placement ->
            val notes = placement.anchors.map { it.note }
            val label = if (notes.size == 1) "Открыть заметку" else "Открыть заметки: ${notes.size}"
            Box(
                Modifier.absoluteOffset { IntOffset(placement.topLeft.x.roundToInt(), placement.topLeft.y.roundToInt()) }
                    .size(hitSize).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = label }
                    .clickable(role = Role.Button) { onOpen(notes) },
            ) {
                ProfileNoteBadge(tint, placement.aboveProfile)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.ProfileNoteBadge(tint: Color, aboveProfile: Boolean) {
    Canvas(Modifier.align(Alignment.TopCenter).padding(top = if (aboveProfile) 30.dp else 2.dp).size(width = 12.dp, height = 6.dp)) {
        drawPath(Path().apply {
            val base = if (aboveProfile) 0f else size.height
            val tip = if (aboveProfile) size.height else 0f
            moveTo(0f, base)
            lineTo(size.width, base)
            lineTo(size.width / 2, tip)
            close()
        }, tint)
    }
    val shape = RoundedCornerShape(5.dp)
    Box(Modifier.align(Alignment.TopCenter).padding(top = if (aboveProfile) 8.dp else 7.dp).size(23.dp)
        .background(Pst.surface, shape).border(1.5.dp, tint, shape), contentAlignment = Alignment.Center) {
        Text("i", style = Pst.sans.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), color = tint)
    }
}

@Composable
internal fun ProfileNotePanel(state: ProfileNotesState, reversed: Boolean, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = state.editor to state.shown,
        modifier = modifier,
        contentAlignment = Alignment.BottomEnd,
        transitionSpec = {
            (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut())
        },
        contentKey = { (draft, notes) -> draft?.id ?: if (notes.isEmpty()) "closed" else "viewer" },
        label = "profileNotePanel",
    ) { (draft, notes) ->
        when {
            draft != null -> ProfileNoteEditor(state, draft, reversed)
            notes.isNotEmpty() -> ProfileNoteViewer(state, notes, reversed)
        }
    }
}

@Composable
private fun ProfileNoteViewer(state: ProfileNotesState, notes: List<ProfileNote>, reversed: Boolean) {
    val single = notes.singleOrNull()
    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<ProfileNote?>(null) }
    val deleting = state.busy
    var deleteFailed by remember { mutableStateOf(false) }
    val deleteButton: @Composable (ProfileNote) -> Unit = { note ->
        PstButton("Удалить", onClick = { pendingDelete = note; deleteFailed = false },
            enabled = !deleting, kind = PstButtonKind.DANGER, height = 40.dp)
    }
    ProfileNotePanelCard(actions = {
        if (single != null) deleteButton(single)
        PstButton("Закрыть", onClick = state::closePanel, enabled = !deleting,
            kind = PstButtonKind.TONAL, height = 40.dp)
    }) {
        Text(if (single != null) "Заметка" else "Заметки", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
        notes.forEach { note ->
            val coordinate = note.location.railKm?.let { KmMarks.position(it).textToPicket() }
            val place = listOfNotNull(note.segment?.title(reversed), coordinate).joinToString(" · ")
            if (place.isNotEmpty()) Text(place, style = Pst.sans.copy(fontSize = 13.sp), color = Pst.textMuted)
            Text(note.text, style = Pst.sans.copy(fontSize = 16.sp, lineHeight = 22.sp), color = Pst.text)
            if (single == null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { deleteButton(note) }
            }
        }
        if (deleteFailed) Text("Не удалось удалить заметку. Повторите попытку.", style = Pst.sans.copy(fontSize = 13.sp), color = Pst.danger)
    }
    pendingDelete?.let { note ->
        AppAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = "Удалить заметку?",
            text = "Заметка и её метка будут удалены с этого устройства.",
            confirmText = "Удалить",
            dismissText = "Отмена",
            isDestructive = true,
            onConfirm = {
                pendingDelete = null
                state.busy = true
                scope.launch {
                    try {
                        if (state.delete(note.id)) state.shown = state.shown.filterNot { it.id == note.id }
                        else deleteFailed = true
                    } finally {
                        state.busy = false
                    }
                }
            },
        )
    }
}

@Composable
private fun ProfileNoteEditor(state: ProfileNotesState, draft: ProfileNotesState.Draft, reversed: Boolean) {
    val initial = remember(draft) { draft.location?.railKm?.let(KmMarks::position) }
    var km by remember { mutableStateOf(TextFieldValue(initial?.km?.toString().orEmpty())) }
    var picket by remember { mutableStateOf(TextFieldValue(initial?.picket?.toString().orEmpty())) }
    var segment by remember { mutableStateOf(draft.segment) }
    val text = rememberTextFieldState()
    var error by remember { mutableStateOf<String?>(null) }
    val saving = state.busy
    val scope = rememberCoroutineScope()
    val section = state.section
    val hasKilometres = section.kmMarks.isNotEmpty()
    val numeric = KeyboardOptions(keyboardType = KeyboardType.Number)
    val emptyTextError = "Введите текст заметки."
    LaunchedEffect(text) {
        snapshotFlow { text.text.isNotBlank() }.collect { hasText ->
            if (hasText && error == emptyTextError) error = null
        }
    }

    fun save() {
        if (state.busy) return
        val body = text.text.toString()
        if (body.isBlank()) { error = emptyTextError; return }
        if (body.codePointCount(0, body.length) > 4000) { error = "Заметка может содержать до 4 000 символов."; return }
        val railKm = km.text.trim().toIntOrNull()
        val railPicket = picket.text.trim().toIntOrNull()
        val selected = segment
        if (hasKilometres && (railKm == null || railKm < 0 || railPicket == null || railPicket !in 1..10)) {
            error = "Введите километр и пикет от 1 до 10."
            return
        }
        error = null
        state.busy = true
        scope.launch {
            try {
                val location = if (hasKilometres && railKm != null && railPicket != null) {
                    val placement = withContext(Dispatchers.Default) {
                        resolveProfileNotePlacement(section, selected, railKm, railPicket, draft.location)
                    }
                    when (placement) {
                        is ProfileNotePlacement.Found -> placement.location
                        is ProfileNotePlacement.Failure -> {
                            val coordinate = "$railKm км $railPicket пк"
                            error = when (placement) {
                                ProfileNotePlacement.Failure.INVALID_COORDINATES -> "Введите километр и пикет от 1 до 10."
                                ProfileNotePlacement.Failure.OUTSIDE_SECTION -> "На этом участке нет отметки $coordinate."
                                ProfileNotePlacement.Failure.OUTSIDE_SEGMENT -> "На выбранном перегоне нет отметки $coordinate. Проверьте километраж или выберите другой перегон."
                                ProfileNotePlacement.Failure.AMBIGUOUS -> "Отметка $coordinate встречается несколько раз. Уточните перегон или зажмите точку на графике."
                            }
                            return@launch
                        }
                    }
                } else {
                    val anchor = draft.location
                    if (anchor == null) {
                        error = "Зажмите точку на графике, чтобы указать место заметки."
                        return@launch
                    }
                    if (selected != null && !selected.contains(anchor.axisKm)) {
                        error = "Точка на графике вне выбранного перегона. Выберите другой перегон или другую точку."
                        return@launch
                    }
                    anchor
                }
                val place = selected ?: state.segments.firstOrNull { it.contains(location.axisKm) }
                if (state.save(draft, location, place, body)) state.editor = null
                else error = "Не удалось сохранить заметку. Повторите попытку."
            } finally {
                state.busy = false
            }
        }
    }

    val locationFields: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasKilometres) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PstTextField(km, { km = it; error = null }, "Километр", Modifier.weight(1f), keyboardOptions = numeric, mono = true, containerColor = Pst.bgSubtle)
                    PstTextField(picket, { picket = it; error = null }, "Пикет", Modifier.weight(1f), keyboardOptions = numeric, mono = true, containerColor = Pst.bgSubtle)
                }
            } else {
                Text(
                    if (draft.location == null) "У участка нет километровых отметок. Зажмите нужную точку на графике."
                    else "У участка нет километровых отметок. Сохранится выбранная точка графика.",
                    style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 17.sp), color = Pst.textMuted,
                )
            }
            ProfileNoteSegmentSelector(state.segments, segment, reversed) { segment = it; error = null }
        }
    }

    ProfileNotePanelCard(modifier = Modifier.widthIn(max = 640.dp), notice = error, actions = {
        PstButton("Отмена", onClick = state::closePanel, kind = PstButtonKind.TEXT, enabled = !saving, height = 40.dp)
        PstButton("Сохранить", onClick = ::save, enabled = !saving, height = 40.dp)
    }) {
        Text("Новая заметка", style = Pst.sans.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = Pst.text)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 480.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { locationFields() }
                    Box(Modifier.weight(1.2f)) { ProfileNoteTextField(text) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileNoteTextField(text)
                    locationFields()
                }
            }
        }
    }
}

@Composable
private fun ProfileNoteTextField(state: TextFieldState) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        interactionSource = interaction,
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3),
        textStyle = Pst.sans.copy(fontSize = 16.sp, lineHeight = 20.sp, color = Pst.text),
        cursorBrush = SolidColor(Pst.accent),
        decorator = { inner ->
            Column(
                Modifier.fillMaxWidth().background(Pst.bgSubtle, shape)
                    .border(2.dp, if (focused) Pst.accent else Color.Transparent, shape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("Текст заметки", style = Pst.sans.copy(fontSize = 12.sp), color = if (focused) Pst.accent else Pst.textMuted)
                Box(Modifier.fillMaxWidth()) { inner() }
            }
        },
    )
}

@Composable
private fun ProfileNoteSegmentSelector(
    segments: List<ProfileNoteSegment>, selected: ProfileNoteSegment?, reversed: Boolean,
    onSelect: (ProfileNoteSegment?) -> Unit,
) {
    if (segments.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pst.bgSubtle)
            .clickable(role = Role.Button) { expanded = true }.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(selected?.title(reversed) ?: "Выбрать перегон", Modifier.weight(1f),
                style = Pst.sans.copy(fontSize = 14.sp), color = Pst.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            PstIcon(PstIcons.ChevronDown, 16.dp, Pst.textMuted)
        }
        PstSelectionMenu("Перегон", expanded, onDismissRequest = { expanded = false }) {
            (if (reversed) segments.asReversed() else segments).forEach { option ->
                PstSelectionMenuItem(option.title(reversed), selected = option == selected,
                    onClick = { onSelect(option); expanded = false })
            }
            if (selected != null) {
                PstSelectionMenuItem("Определить по километражу", onClick = { onSelect(null); expanded = false })
            }
        }
    }
}

@Composable
private fun ProfileNotePanelCard(
    modifier: Modifier = Modifier.widthIn(max = 440.dp),
    notice: String? = null,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = Pst.surface,
        border = BorderStroke(1.dp, Pst.border),
        shadowElevation = 2.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
            if (notice != null) {
                Text(
                    notice,
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    style = Pst.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = Pst.danger,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = actions)
        }
    }
}

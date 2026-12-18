package com.z_company.route.component.servicephase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.z_company.domain.track.RestrictionTracks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.util.TrainMapStop
import com.z_company.route.component.AppAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** Правка шаблона, не записи журнала. Перенос зоны требует проверки именно на исходной оси. */
internal fun preparePastWarningEdit(
    original: TrackWarning,
    updated: TrackWarning,
    owner: SectionProfile?,
    stops: List<TrainMapStop>,
): TrackWarning? {
    if (original.id != updated.id || original.sectionId != updated.sectionId) return null
    if (original.startAbsKm == updated.startAbsKm && original.endAbsKm == updated.endAbsKm &&
        original.startRelKm == updated.startRelKm && original.endRelKm == updated.endRelKm &&
        original.trackLabel == updated.trackLabel && original.place == updated.place
    ) return updated
    if (owner == null || owner.id != original.sectionId) return null
    if (updated.startAbsKm != null && owner.kmMarks.isEmpty() && updated.trackLabel == null) return null
    val zone = RestrictionTracks.resolve(owner, updated, stops) ?: return null
    return updated.copy(startRelKm = zone.baseFromKm, endRelKm = zone.baseToKm)
}

@Composable
internal fun PastWarningEditSheet(
    original: TrackWarning,
    stops: List<TrainMapStop>,
    loadOwner: suspend (String) -> SectionProfile?,
    onSave: suspend (TrackWarning) -> String?,
    placeWindow: (SectionProfile) -> Pair<Double, Double>? = { null },
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val owner by produceState<SectionProfile?>(null, original.id, original.sectionId) {
        value = try {
            loadOwner(original.sectionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    val tracks = owner?.let {
        RestrictionTracks.options(it.trackRanges, original.startRelKm, original.endRelKm,
            reversed = false, parity = null, directionKnown = false)
    }
    val places = owner?.let { section ->
        val window = placeWindow(section)
        warningPlaces(section, reversed = false, routeStops = stops)
            .filter { window == null || it.startKm >= window.first - 1e-6 && it.endKm <= window.second + 1e-6 }
            .filter { p ->
                original.trackLabel == null ||
                    RestrictionTracks.rangesAt(section.trackRanges, p.startKm, p.endKm, false)
                        .any { original.trackLabel in it.labels }
            }
            .distinctBy { it.title }
    }.orEmpty()
    RestrictionFormSheet(
        sectionId = original.sectionId, place = original.place, existing = original,
        kmRequired = original.startAbsKm != null || original.endAbsKm != null,
        trackOptions = tracks,
        titleOverride = "Редактировать предупреждение",
        preserveExistingKmWhenUntouched = true,
        placeChoices = places,
        onDelete = onDelete,
        onSave = { updated ->
            val validated = withContext(Dispatchers.Default) { preparePastWarningEdit(original, updated, owner, stops) }
            if (validated == null) "Не удалось привязать изменения к исходному участку. Проверьте путь и километры или откройте исходный участок."
            else if (original.place != validated.place) {
                val picked = places.singleOrNull { it.title == validated.place }
                if (picked == null || !picked.isStation &&
                    (validated.startRelKm < picked.startKm - 0.001 || validated.endRelKm > picked.endKm + 0.001)) {
                    "Проверьте границы выбранного места."
                } else onSave(validated)
            } else onSave(validated)
        },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun WarningEditButton(onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick) {
        PstIcon(PstIcons.Edit, 18.dp, Pst.textMuted, description = "Редактировать предупреждение")
    }
}

/** Common confirmation for removal from saved warnings (not from the train journal). */
@Composable
internal fun Du61DeleteConfirmation(
    warning: TrackWarning,
    delete: suspend () -> String?,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit,
) = Du61DeleteConfirmation(listOf(warning), delete, onDismiss, onDeleted)

@Composable
internal fun Du61DeleteConfirmation(
    warnings: List<TrackWarning>,
    delete: suspend () -> String?,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit,
) {
    var error by remember(warnings) { mutableStateOf<String?>(null) }
    var deleting by remember(warnings) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AppAlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = if (warnings.size == 1) "Удалить предупреждение ДУ-61?" else "Удалить выбранные ДУ-61 (${warnings.size})?",
        text = error ?: if (warnings.size == 1) "Запись будет удалена из «Моих ДУ-61». Журнал поезда не изменится."
            else "Записи будут удалены из «Моих ДУ-61». Журнал поезда не изменится.",
        confirmText = "Удалить", isDestructive = true, dismissText = "Отмена",
        onConfirm = {
            if (!deleting) {
                deleting = true
                scope.launch {
                    try {
                        error = delete()
                        if (error == null) onDeleted()
                    } finally { deleting = false }
                }
            }
        },
    )
}

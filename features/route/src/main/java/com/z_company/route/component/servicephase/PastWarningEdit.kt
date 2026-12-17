package com.z_company.route.component.servicephase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.dp
import com.z_company.domain.track.RestrictionTracks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.util.TrainMapStop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        original.trackLabel == updated.trackLabel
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
    RestrictionFormSheet(
        sectionId = original.sectionId, place = original.place, existing = original,
        kmRequired = original.startAbsKm != null || original.endAbsKm != null,
        trackOptions = tracks,
        titleOverride = "ДУ-61: прошлое предупреждение",
        preserveExistingKmWhenUntouched = true,
        onSave = { updated ->
            val validated = withContext(Dispatchers.Default) { preparePastWarningEdit(original, updated, owner, stops) }
            if (validated == null) "Не удалось привязать изменения к исходному участку. Проверьте путь и километры или откройте исходный участок."
            else onSave(validated)
        },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun PastWarningEditButton(onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick) {
        PstIcon(PstIcons.Edit, 18.dp, Pst.textMuted, description = "Редактировать предупреждение")
    }
}

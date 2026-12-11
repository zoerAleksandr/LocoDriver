package com.z_company.route.component.servicephase

import android.content.Context
import android.content.SharedPreferences
import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarnings
import com.z_company.repository.remote_rest.tracks.ProfileNoteSyncBody
import com.z_company.repository.remote_rest.tracks.ProfileNoteSyncOperation
import com.z_company.repository.remote_rest.tracks.ProfileNoteSyncSnapshot
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class ProfileNoteSegment(val from: String, val to: String, val fromKm: Double, val toKm: Double) {
    fun contains(axisKm: Double): Boolean = axisKm >= fromKm - 1e-6 && axisKm <= toKm + 1e-6

    fun title(reversed: Boolean): String = if (reversed) "$to — $from" else "$from — $to"
}

internal data class ProfileNoteLocation(val axisKm: Double, val railKm: Double?)

internal data class ProfileNote(
    val id: String,
    val axisHash: String,
    val location: ProfileNoteLocation,
    val segment: ProfileNoteSegment?,
    val text: String,
    val sharedSegmentName: String? = null,
) {
    fun axisKmOn(section: SectionProfile, segments: List<ProfileNoteSegment>): Double? {
        val length = section.axis.locator.lengthKm.takeIf { it > 0 } ?: section.lengthKm
        if (axisHash == section.axisHash) return location.axisKm.takeIf { it in 0.0..length }
        val railKm = location.railKm ?: return null
        val name = sharedSegmentName ?: segment?.title(reversed = false)
        val segment = name?.let { label -> segments.singleOrNull { it.title(reversed = false) == label } ?: return null }
        return noteCandidates(section, railKm, segment).singleOrNull()
    }
}

internal fun profileNoteSegments(section: SectionProfile): List<ProfileNoteSegment> =
    section.stations.asSequence().filter { it.km.isFinite() && it.name.isNotBlank() }
        .sortedBy { it.km }.distinctBy { it.km }.zipWithNext { from, to ->
            ProfileNoteSegment(from.name, to.name, from.km, to.km)
        }.toList()

internal fun ProfileNoteLocation?.atPicket(km: Int, picket: Int): Boolean =
    this?.railKm?.let(KmMarks::position)?.let { it.km == km && it.picket == picket } == true

internal sealed interface ProfileNotePlacement {
    data class Found(val location: ProfileNoteLocation) : ProfileNotePlacement
    enum class Failure : ProfileNotePlacement { INVALID_COORDINATES, OUTSIDE_SECTION, OUTSIDE_SEGMENT, AMBIGUOUS }
}

internal fun resolveProfileNotePlacement(
    section: SectionProfile, segment: ProfileNoteSegment?, km: Int, picket: Int, anchor: ProfileNoteLocation?,
): ProfileNotePlacement {
    if (km < 0 || picket !in 1..10) return ProfileNotePlacement.Failure.INVALID_COORDINATES
    if (anchor != null && anchor.atPicket(km, picket) && (segment == null || segment.contains(anchor.axisKm))) {
        return ProfileNotePlacement.Found(anchor)
    }
    val railKm = TrackWarnings.absKm(km, picket)
    val onSection = noteCandidates(section, railKm, null)
    if (onSection.isEmpty()) return ProfileNotePlacement.Failure.OUTSIDE_SECTION
    val onSegment = if (segment == null) onSection else onSection.filter(segment::contains)
    return when (onSegment.size) {
        0 -> ProfileNotePlacement.Failure.OUTSIDE_SEGMENT
        1 -> ProfileNotePlacement.Found(ProfileNoteLocation(onSegment.single(), railKm))
        else -> ProfileNotePlacement.Failure.AMBIGUOUS
    }
}

private fun noteCandidates(section: SectionProfile, railKm: Double, segment: ProfileNoteSegment?): List<Double> {
    val length = section.axis.locator.lengthKm.takeIf { it > 0 } ?: section.lengthKm
    return KmMarks.candidates(section.kmMarks, railKm)
        .filter { it >= -1e-6 && it <= length + 1e-6 && (segment == null || segment.contains(it)) }
        .map { it.coerceIn(0.0, length) }.distinct()
}

/** Local notes are independent of trips. The key includes the signed-in account and profile. */
internal class ProfileNoteStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("track_profile_notes", Context.MODE_PRIVATE))

    fun observe(accountId: String, sectionId: String) = callbackFlow {
        val key = key(accountId, sectionId)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key || changed == null) trySend(key)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(key)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.buffer(Channel.CONFLATED).map { key ->
        writes.withLock { runCatching { read(prefs.getString(key, null)) }.getOrDefault(emptyList()) }
    }.flowOn(Dispatchers.IO)

    suspend fun add(accountId: String, sectionId: String, note: ProfileNote): Boolean =
        update(accountId, sectionId, operation(note), note)

    suspend fun delete(accountId: String, sectionId: String, noteId: String): Boolean =
        update(accountId, sectionId, ProfileNoteSyncOperation(noteId), null)

    private data class LocalSync(val revision: Long, val pending: List<ProfileNoteSyncOperation>)

    private fun localSync(key: String, notes: List<ProfileNote>): LocalSync {
        val raw = prefs.getString("$key.sync", null)
            ?: return LocalSync(0, notes.map(::operation))
        val json = JSONObject(raw)
        val pending = json.getJSONArray("pending")
        return LocalSync(json.getLong("revision"), List(pending.length()) {
            ProfileNoteSyncOperation.decode(pending.getJSONObject(it).toString())
        })
    }

    private fun commit(key: String, notes: List<ProfileNote>, sync: LocalSync): Boolean {
        val changes = JSONArray(sync.pending.map {
            JSONObject(it.encode())
        })
        return prefs.edit()
            .putString(key, notes.takeIf { it.isNotEmpty() }?.let { JSONArray(it.map(::encode)).toString() })
            .putString("$key.sync", JSONObject().put("revision", sync.revision).put("pending", changes).toString())
            .commit()
    }

    private suspend fun update(
        accountId: String, sectionId: String, operation: ProfileNoteSyncOperation, note: ProfileNote?,
    ): Boolean = withContext(Dispatchers.IO) {
        writes.withLock {
            runCatching {
                val key = key(accountId, sectionId)
                val before = read(prefs.getString(key, null))
                val sync = localSync(key, before)
                commit(key, before.filterNot { it.id.equals(operation.id, true) } + listOfNotNull(note),
                    sync.copy(pending = sync.pending.filterNot { it.id.equals(operation.id, true) } + operation))
            }.getOrDefault(false)
        }
    }

    suspend fun pending(accountId: String, sectionId: String): List<ProfileNoteSyncOperation> =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val key = key(accountId, sectionId)
                localSync(key, read(prefs.getString(key, null))).pending.filter { op -> op.note?.text?.let { it.codePointCount(0, it.length) <= 4000 } ?: true }.take(8)
            }
        }

    suspend fun merge(accountId: String, section: SectionProfile, sent: List<ProfileNoteSyncOperation>,
                      snapshot: ProfileNoteSyncSnapshot) = withContext(Dispatchers.IO) {
        writes.withLock {
            val key = key(accountId, section.id)
            val before = read(prefs.getString(key, null))
            val local = localSync(key, before)
            if (snapshot.revision < local.revision ||
                (snapshot.revision == local.revision && sent.isEmpty())) return@withLock
            require(snapshot.operations.size <= 1024)
            val server = snapshot.operations.associateBy { it.id.lowercase() }
            require(server.size == snapshot.operations.size)
            val remaining = local.pending.filterNot { op ->
                val acknowledged = server[op.id.lowercase()]
                op in sent && acknowledged != null && (op.note != null || acknowledged.note == null)
            }
            val waiting = remaining.associateBy { it.id.lowercase() }
            val legs = profileNoteSegments(section)
            fun placement(op: ProfileNoteSyncOperation): ProfileNote? = op.note?.let { body ->
                ProfileNote(op.id, body.axisHash.orEmpty(), ProfileNoteLocation(body.axisKm, body.railKm),
                    body.segmentName?.let { label -> legs.singleOrNull { it.title(false) == label } }, body.text, body.segmentName)
            }
            val notes = snapshot.operations.filterNot { waiting.containsKey(it.id.lowercase()) }.mapNotNull(::placement) +
                remaining.filterNot { server[it.id.lowercase()]?.let { remote -> remote.note == null } == true }.mapNotNull(::placement)
            check(commit(key, notes, LocalSync(snapshot.revision, remaining)))
        }
    }

    private fun operation(note: ProfileNote) = ProfileNoteSyncOperation(
        note.id, ProfileNoteSyncBody(note.text, note.location.axisKm, note.location.railKm,
            note.axisHash.takeIf { it.isNotBlank() }, segmentName = note.sharedSegmentName ?: note.segment?.title(false)),
    )

    private fun read(value: String?): List<ProfileNote> {
        val data = JSONArray(value ?: return emptyList())
        return List(data.length()) { decode(data.getJSONObject(it)) }
    }

    private fun encode(note: ProfileNote) = JSONObject().apply {
        put("id", note.id)
        put("axisHash", note.axisHash)
        put("axisKm", note.location.axisKm)
        note.location.railKm?.let { put("railKm", it) }
        note.segment?.let { segment ->
            put("segment", JSONObject().apply {
                put("from", segment.from)
                put("to", segment.to)
                put("fromKm", segment.fromKm)
                put("toKm", segment.toKm)
            })
        }
        note.sharedSegmentName?.let { put("segmentName", it) }
        put("text", note.text)
    }

    private fun decode(data: JSONObject): ProfileNote = ProfileNote(
        id = data.getString("id"),
        axisHash = data.getString("axisHash"),
        location = ProfileNoteLocation(data.getDouble("axisKm"), data.optDouble("railKm").takeIf { it.isFinite() }),
        segment = data.optJSONObject("segment")?.let {
            ProfileNoteSegment(it.getString("from"), it.getString("to"), it.getDouble("fromKm"), it.getDouble("toKm"))
        },
        text = data.getString("text"),
        sharedSegmentName = data.optString("segmentName").takeIf { it.isNotBlank() },
    )

    private fun key(accountId: String, sectionId: String): String = MessageDigest.getInstance("SHA-256")
        .digest(JSONArray(listOf(accountId, sectionId)).toString().encodeToByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        val writes = Mutex()
    }
}

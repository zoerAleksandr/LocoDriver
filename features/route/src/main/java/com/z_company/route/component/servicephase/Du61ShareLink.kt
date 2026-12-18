package com.z_company.route.component.servicephase

import com.z_company.domain.track.KmMarks
import com.z_company.domain.track.RestrictionTracks
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs

/** Ссылка хранит только шаблоны ДУ-61 во фрагменте URL: сервер не получает данные предупреждений. */
object Du61ShareLink {
    private const val schema = 1
    private const val prefix = "https://locodriver.ru/r/du61#"
    private const val maxTokenChars = 3500
    private const val maxUnpackedBytes = 28_000
    internal const val maxWarnings = 20

    internal data class Entry(val axisHash: String, val warning: TrackWarning)

    fun matches(url: String): Boolean {
        if (url.length > maxTokenChars + 80) return url.startsWith(prefix) ||
            url.startsWith("locodriver://share/du61#")
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.rawUserInfo != null || uri.port != -1 || uri.rawQuery != null) return false
        return (uri.scheme == "https" && uri.host == "locodriver.ru" && uri.rawPath in listOf("/r/du61", "/r/du61/")) ||
            (uri.scheme == "locodriver" && uri.host == "share" && uri.rawPath == "/du61")
    }

    internal fun encode(entries: List<Entry>): String? {
        if (entries.size !in 1..maxWarnings || entries.any { !valid(it) }) return null
        val unique = entries.distinctBy { it.copy(warning = it.warning.copy(id = "")) }
        return safely {
            val compressed = ByteArrayOutputStream()
            DataOutputStream(DeflaterOutputStream(compressed)).use { out ->
                out.writeByte(schema)
                out.writeByte(unique.size)
                unique.forEach { write(out, it) }
            }
            val token = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed.toByteArray())
            if (token.length > maxTokenChars) null else prefix + token
        }
    }

    internal fun decode(url: String): List<Entry>? {
        if (!matches(url) || url.length > maxTokenChars + 80) return null
        val token = runCatching { URI(url).rawFragment }.getOrNull()
            ?.takeIf { it.length in 1..maxTokenChars && it.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-' } }
            ?: return null
        return safely {
            val inflated = ByteArrayOutputStream()
            InflaterInputStream(ByteArrayInputStream(Base64.getUrlDecoder().decode(token))).use { zip ->
                val buffer = ByteArray(1024)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    if (inflated.size() + count > maxUnpackedBytes) return null
                    inflated.write(buffer, 0, count)
                }
            }
            DataInputStream(ByteArrayInputStream(inflated.toByteArray())).use { input ->
                if (input.readUnsignedByte() != schema) return null
                val count = input.readUnsignedByte()
                if (count !in 1..maxWarnings) return null
                val entries = List(count) { read(input) ?: return null }
                entries.takeIf { input.read() == -1 && it.distinctBy { entry -> entry.warning.id }.size == it.size }
            }
        }
    }

    /** Проверяем не только версию оси, но и что действующие опоры дадут те же границы предупреждения. */
    internal fun validated(entry: Entry, owner: SectionProfile): TrackWarning? {
        if (!valid(entry) || !owner.hasProfile || owner.id != entry.warning.sectionId || owner.axisHash != entry.axisHash) return null
        val w = entry.warning
        if (w.startAbsKm != null && owner.kmMarks.isEmpty()) return null
        val zone = RestrictionTracks.resolve(owner, w) ?: return null
        if (zone.baseFromKm < 0.0 || zone.baseToKm > owner.lengthKm ||
            abs(zone.baseFromKm - w.startRelKm) > 0.001 || abs(zone.baseToKm - w.endRelKm) > 0.001
        ) return null
        return w
    }

    internal fun portable(warning: TrackWarning, owner: SectionProfile): Entry? {
        if (!owner.hasProfile || warning.sectionId != owner.id ||
            warning.startAbsKm != null && owner.kmMarks.isEmpty()) return null
        val zone = RestrictionTracks.resolve(owner, warning) ?: return null
        val entry = Entry(owner.axisHash, warning.copy(startRelKm = zone.baseFromKm, endRelKm = zone.baseToKm))
        return entry.takeIf { validated(it, owner) != null }
    }

    private fun valid(entry: Entry): Boolean {
        val w = entry.warning
        return entry.axisHash.length in 1..100 && entry.axisHash.all { it.isLetterOrDigit() || it in "_-:" } &&
            runCatching { UUID.fromString(w.sectionId).toString() == w.sectionId }.getOrDefault(false) &&
            w.startRelKm.isFinite() && w.endRelKm.isFinite() && w.startRelKm >= 0.0 &&
            w.endRelKm > w.startRelKm && w.endRelKm <= 10_000.0 &&
            (w.startAbsKm == null) == (w.endAbsKm == null) &&
            listOfNotNull(w.startAbsKm, w.endAbsKm).all { it.isFinite() && it in 0.0..100_000.0 } &&
            (if (w.type == WarningType.SPEED) w.speedKmh?.let { it in 1..200 } == true else w.speedKmh == null) &&
            (w.type != WarningType.OTHER || w.note.isNotBlank()) &&
            clean(w.place, 160) && clean(w.note, 360) &&
            (w.trackLabel?.let { it.isNotBlank() && clean(it, 32) } ?: true)
    }

    private fun clean(text: String, limit: Int): Boolean =
        text.length <= limit && text.none { it.isISOControl() && it != '\n' || CharCategory.FORMAT == it.category }

    private fun write(out: DataOutputStream, e: Entry) {
        val w = e.warning
        out.writeUTF(w.sectionId); out.writeUTF(e.axisHash)
        out.writeDouble(w.startRelKm); out.writeDouble(w.endRelKm)
        out.writeBoolean(w.startAbsKm != null)
        if (w.startAbsKm != null) {
            out.writeDouble(requireNotNull(w.startAbsKm))
            out.writeDouble(requireNotNull(w.endAbsKm))
        }
        out.writeUTF(w.type.name); out.writeShort(w.speedKmh ?: 0)
        out.writeUTF(w.place); out.writeUTF(w.note); out.writeUTF(w.trackLabel.orEmpty())
    }

    private fun read(input: DataInputStream): Entry? {
        val sectionId = input.readUTF()
        val hash = input.readUTF()
        val start = input.readDouble()
        val end = input.readDouble()
        val hasAbs = input.readBoolean()
        val from = if (hasAbs) input.readDouble() else null
        val to = if (hasAbs) input.readDouble() else null
        val kind = input.readUTF()
        val type = WarningType.entries.firstOrNull { it.name == kind }
        val value = input.readUnsignedShort().takeIf { it != 0 }
        val place = input.readUTF()
        val note = input.readUTF()
        val label = input.readUTF().ifBlank { null }
        val warning = TrackWarning("", sectionId, from, to, start, end, type ?: return null, value, note, place, label)
        val entry = Entry(hash, warning)
        if (!valid(entry)) return null
        val bytes = ByteArrayOutputStream().also { out -> DataOutputStream(out).use { write(it, entry) } }
        return entry.copy(warning = warning.copy(id = UUID.nameUUIDFromBytes(bytes.toByteArray()).toString()))
    }

    private inline fun <T> safely(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    }
}

internal fun du61EmailSubject(shoulder: String?, sectionNames: List<String>): String {
    fun clean(value: String) = value.trim().replace(Regex("\\s+"), " ")
    val scope = shoulder?.let(::clean)?.takeIf(String::isNotEmpty)
        ?: sectionNames.map(::clean).filter(String::isNotEmpty).distinct().joinToString(", ").takeIf(String::isNotEmpty)
    return if (scope == null) "ДУ-61" else "ДУ-61 по участку $scope"
}

/** Записи без подтверждённой оси читаются как текст и не попадают в импорт. */
internal fun du61OutgoingMessage(
    linked: List<Du61ShareLink.Entry>,
    textOnly: List<TrackWarning>,
    shoulder: String? = null,
): String? {
    if (linked.isEmpty() && textOnly.isEmpty()) return null
    val link = if (linked.isEmpty()) null else Du61ShareLink.encode(linked) ?: return null
    return buildString {
        append("Вам пришла выписка по ДУ-61")
        val leg = shoulder.orEmpty().trim().replace(Regex("\\s+"), " ")
        if (leg.isNotEmpty()) append("\nПлечо: ").append(leg)
        else append("\nПлечо: не указано")
        val linkedCount = linked.distinctBy { it.copy(warning = it.warning.copy(id = "")) }.size
        append("\nОграничений: ").append(linkedCount + textOnly.size)
        if (link != null) append("\nОткрыть в «Машинисте»:\n").append(link)
        if (textOnly.isNotEmpty()) {
            append("\n\nБез привязки к участку, для сверки (не импортируются):")
            textOnly.forEach { w ->
                val km = listOfNotNull(w.startAbsKm, w.endAbsKm).distinct().joinToString(" — ") { KmMarks.position(it).textToPicket() }
                val fields = listOf(w.place, w.trackLabel?.let { "Путь $it" }.orEmpty(), km, w.title,
                    w.note.takeUnless { w.type == WarningType.OTHER }.orEmpty()).filter { it.isNotBlank() }
                append("\n• ").append(fields.joinToString(" · ") { it.replace('\n', ' ').replace('\r', ' ') })
            }
        }
    }
}

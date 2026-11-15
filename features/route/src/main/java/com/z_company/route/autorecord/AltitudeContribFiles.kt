package com.z_company.route.autorecord

import com.z_company.domain.track.AltitudeContribStore
import com.z_company.domain.track.AltitudeContribText
import com.z_company.domain.track.AxisCache
import com.z_company.domain.track.PendingContribSession
import com.z_company.domain.track.SectionAxis
import java.io.File

/**
 * Временные файлы точек вклада высот (согласие №2). Не Track.db и не зависит от согласия №1: файл живёт только до
 * успешной отправки (или до отзыва согласия / недели). Координаты не логируются.
 */
class FileAltitudeContribStore(private val dir: File) : AltitudeContribStore {
    private fun file(id: String) = File(dir, "$id.pts")

    override fun save(session: PendingContribSession) {
        if (session.samples.isEmpty() || !isSafeId(session.id)) return
        dir.mkdirs()
        val tmp = File(dir, "${session.id}.tmp")
        tmp.writeText(AltitudeContribText.encodeSession(session))
        if (!tmp.renameTo(file(session.id))) tmp.delete()
    }

    override fun pendingIds(): List<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".pts") }?.map { it.name.removeSuffix(".pts") }.orEmpty()

    override fun load(id: String): PendingContribSession? {
        if (!isSafeId(id)) return null
        val f = file(id)
        if (!f.isFile) return null
        return runCatching { AltitudeContribText.decodeSession(f.readText()) }.getOrNull()
    }

    override fun delete(id: String) {
        if (isSafeId(id)) file(id).delete()
    }

    override fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun isSafeId(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }
}

/** Кэш осей участков советника на диске: файл на участок, актуален по `axisHash`; содержимое зашифровано ключом Keystore ([LocalSeal]). */
class FileAxisCache(private val dir: File, private val seal: LocalSeal = LocalSeal.deviceBound()) : AxisCache {
    private fun file(sectionId: String) = File(dir, "$sectionId.axis")

    private fun isSafeId(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }

    override fun load(sectionId: String): SectionAxis? {
        if (!isSafeId(sectionId)) return null
        val f = file(sectionId)
        if (!f.isFile) return null
        return runCatching { AltitudeContribText.decodeAxis(seal.open(f.readBytes())!!.decodeToString()) }.getOrNull()
    }

    override fun save(axis: SectionAxis) {
        if (!isSafeId(axis.sectionId)) return
        dir.mkdirs()
        val tmp = File(dir, "${axis.sectionId}.tmp")
        tmp.writeBytes(seal.seal(AltitudeContribText.encodeAxis(axis).encodeToByteArray()))
        if (!tmp.renameTo(file(axis.sectionId))) tmp.delete()
    }

    override fun retain(keepIds: Set<String>) {
        dir.listFiles { f -> f.name.endsWith(".axis") }?.forEach {
            if (it.name.removeSuffix(".axis") !in keepIds) it.delete()
        }
    }
}

/** Кэш профилей участков на диске: файл `<id>.json` на участок и `index.json` со списком. Содержимое зашифровано ключом Keystore ([LocalSeal]); пишется через временный файл. */
class FileSectionProfileCache(private val dir: File, private val seal: LocalSeal = LocalSeal.deviceBound()) : com.z_company.repository.remote_rest.tracks.SectionProfileCache {
    init { recoverOfflineTransactions() }

    private fun isSafeId(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }

    private fun write(target: File, text: String) {
        dir.mkdirs()
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeBytes(seal.seal(text.encodeToByteArray()))
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw java.io.IOException("Не удалось сохранить файл кэша")
        }
    }

    override fun loadIndex(): String? = File(dir, "index.json").takeIf { it.isFile }?.let { runCatching { seal.open(it.readBytes())?.decodeToString() }.getOrNull() }

    override fun saveIndex(text: String) = write(File(dir, "index.json"), text)

    override fun load(sectionId: String): String? {
        if (!isSafeId(sectionId)) return null
        if (File(dir, "$sectionId.invalid").isFile) return null
        return File(dir, "$sectionId.json").takeIf { it.isFile }?.let { runCatching { seal.open(it.readBytes())?.decodeToString() }.getOrNull() }
    }

    override fun save(sectionId: String, text: String) {
        if (!isSafeId(sectionId)) return
        write(File(dir, "$sectionId.json"), text)
        if (File(dir, "$sectionId.invalid").isFile) {
            if (File(dir, "$sectionId.offline-txn").isFile) File(dir, "$sectionId.valid-pending").writeText("")
            else File(dir, "$sectionId.invalid").delete()
        }
    }

    override fun markInvalid(sectionId: String) {
        if (!isSafeId(sectionId)) return
        dir.mkdirs()
        File(dir, "$sectionId.invalid").writeText("")
        File(dir, "$sectionId.valid-pending").delete()
    }

    override fun retain(keepIds: Set<String>) {
        dir.listFiles { f -> f.name.endsWith(".json") && f.name != "index.json" && f.name != "graph.json" }?.forEach {
            if (it.name.removeSuffix(".json") !in keepIds) it.delete()
        }
    }

    override fun cachedIds(): Set<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && f.name != "index.json" && f.name != "graph.json" }
            ?.map { it.name.removeSuffix(".json") }?.filter(::isSafeId)?.toSet().orEmpty()

    override fun remove(sectionId: String) {
        if (isSafeId(sectionId)) File(dir, "$sectionId.json").delete()
    }

    override fun sizeBytes(sectionId: String): Long =
        if (isSafeId(sectionId)) File(dir, "$sectionId.json").takeIf { it.isFile }?.length() ?: 0L else 0L

    override fun beginOfflineReplace(sectionId: String) {
        if (!isSafeId(sectionId)) return
        dir.mkdirs()
        rollbackOfflineReplace(sectionId)
        val target = File(dir, "$sectionId.json")
        val backup = File(dir, "$sectionId.offline-backup")
        if (target.isFile) target.copyTo(backup, overwrite = true)
        File(dir, "$sectionId.offline-txn").writeText(if (target.isFile) "old" else "new")
    }

    override fun commitOfflineReplace(sectionId: String) {
        if (!isSafeId(sectionId)) return
        File(dir, "$sectionId.offline-backup").delete()
        File(dir, "$sectionId.offline-txn").delete()
        val pending = File(dir, "$sectionId.valid-pending")
        if (pending.isFile) {
            File(dir, "$sectionId.invalid").delete()
            pending.delete()
        }
    }

    override fun rollbackOfflineReplace(sectionId: String) {
        if (!isSafeId(sectionId)) return
        val marker = File(dir, "$sectionId.offline-txn")
        if (!marker.isFile) return
        File(dir, "$sectionId.valid-pending").delete()
        val target = File(dir, "$sectionId.json")
        val backup = File(dir, "$sectionId.offline-backup")
        if (backup.isFile) {
            if (!backup.renameTo(target)) {
                backup.copyTo(target, overwrite = true)
                backup.delete()
            }
        } else {
            target.delete()
        }
        marker.delete()
    }

    private fun recoverOfflineTransactions() {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".offline-txn") }?.forEach { marker ->
            rollbackOfflineReplace(marker.name.removeSuffix(".offline-txn"))
        }
    }
}

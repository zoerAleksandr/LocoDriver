package com.z_company.route.autorecord

import com.z_company.domain.trip.TripSessionData
import com.z_company.domain.trip.TripStore
import com.z_company.domain.trip.TripText
import java.io.File

/**
 * Временные файлы поездок (согласие №2 «Передавать обезличенные данные»). Не Track.db: файл живёт
 * только до успешной отправки (или до отзыва согласия / недели). Координаты не логируются.
 */
class FileTripStore(private val dir: File) : TripStore {
    private fun file(id: String) = File(dir, "$id.trip")

    override fun save(session: TripSessionData) {
        if (session.points.size < 2 || !isSafeId(session.id)) return
        dir.mkdirs()
        val tmp = File(dir, "${session.id}.tmp")
        tmp.writeText(TripText.encodeSession(session))
        if (!tmp.renameTo(file(session.id))) tmp.delete()
    }

    override fun pendingIds(): List<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".trip") }
            ?.map { it.name.removeSuffix(".trip") }.orEmpty()

    override fun load(id: String): TripSessionData? {
        if (!isSafeId(id)) return null
        val f = file(id)
        if (!f.isFile) return null
        return TripText.decodeSession(f.readText())
    }

    override fun delete(id: String) {
        if (isSafeId(id)) file(id).delete()
    }

    override fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun isSafeId(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }
}

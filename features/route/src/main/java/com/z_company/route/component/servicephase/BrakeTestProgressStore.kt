package com.z_company.route.component.servicephase

import android.content.Context
import com.z_company.domain.track.BrakeTestAnnouncements.Phase
import com.z_company.domain.track.BrakeTestAnnouncements.Progress
import com.z_company.domain.track.BrakeTestDirection
import com.z_company.domain.track.BrakeTestLocation

/** Ход оповещения на этом устройстве, ключ: рабочий маршрут, поезд и отправление. */
internal class BrakeTestProgressStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("profile_brake_test_progress", Context.MODE_PRIVATE)

    data class Entry(val departedAtMs: Long, val progress: Progress)

    fun load(key: String): Entry? {
        val parts = prefs.getString(key, null)?.split('|', limit = 5) ?: return null
        if (parts.size != 5) return null
        val phase = Phase.entries.firstOrNull { it.name == parts[0] } ?: return null
        val departedAt = parts[1].toLongOrNull() ?: return null
        val km = parts[2].toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        val direction = BrakeTestDirection.entries.firstOrNull { it.name == parts[3] } ?: return null
        val sectionId = parts[4].takeIf { it.isNotBlank() } ?: return null
        return Entry(departedAt, Progress(BrakeTestLocation(sectionId, km, direction), phase))
    }

    fun save(key: String, departedAtMs: Long, progress: Progress) = synchronized(prefs) {
        val current = load(key)?.progress
        if (current != null && (current.location != progress.location || current.phase >= progress.phase)) return

        val location = progress.location
        val value = "${progress.phase.name}|$departedAtMs|${location.axisKm}|${location.direction.name}|${location.sectionId}"
        prefs.edit().putString(key, value).apply()
    }
}

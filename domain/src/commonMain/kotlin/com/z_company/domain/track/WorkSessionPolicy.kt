package com.z_company.domain.track

/** Рабочая GPS-сессия действует до абсолютного времени окончания маршрута; null означает незавершённый маршрут. */
object WorkSessionPolicy {
    fun isActive(endAtEpochMs: Long?, nowEpochMs: Long): Boolean = endAtEpochMs == null || nowEpochMs < endAtEpochMs
}

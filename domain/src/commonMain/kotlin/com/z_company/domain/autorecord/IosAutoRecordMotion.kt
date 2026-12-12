package com.z_company.domain.autorecord

import com.z_company.domain.track.TrackPoint
import com.z_company.domain.util.DriftFilter
import com.z_company.domain.util.GnssPlausibility

/** Platform bridge: Core Location supplies raw fixes, the same rules as Android filter and classify them. */
class IosAutoRecordMotion {
    private val drift = DriftFilter()
    private val plausibility = GnssPlausibility()
    private val detector = StopDetector(requirePositionProgress = true).also { it.arm() }
    private var lastTime: Long? = null
    private var lastGoodTime: Long? = null

    data class Accepted(val point: TrackPoint, val held: Boolean, val event: StopEvent?)

    fun accept(point: TrackPoint, now: Long, bearing: Float?): Accepted? {
        val accuracy = point.accuracyM
        if (!GnssPlausibility.isTimeSane(point.timeMs, now) || point.timeMs > now + 5_000 ||
            now - point.timeMs > 30_000 || lastTime?.let { point.timeMs <= it } == true ||
            point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0 ||
            accuracy == null || accuracy !in 0f..50f
        ) return null
        lastTime = point.timeMs
        val filtered = drift.process(DriftFilter.Fix(point.timeMs, point.latitude, point.longitude, point.speedKmh, accuracy, bearing))
        val verdict = plausibility.check(
            point.timeMs, filtered.latitude, filtered.longitude, point.speedKmh, accuracy, nowMs = now,
        )
        if (!verdict.accepted) return null
        if (verdict.reason == GnssPlausibility.Reason.NEW_AREA || lastGoodTime?.let { point.timeMs - it > 30_000 } == true) {
            detector.onSignalLost()
        }
        lastGoodTime = point.timeMs
        val clean = point.copy(latitude = filtered.latitude, longitude = filtered.longitude)
        val event = detector.onSample(MotionSample(clean.timeMs, clean.latitude, clean.longitude, clean.speedKmh, accuracy))
        return Accepted(clean, filtered.held, event)
    }
}

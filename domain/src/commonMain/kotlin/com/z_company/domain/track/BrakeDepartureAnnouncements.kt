package com.z_company.domain.track

import kotlin.math.abs

/** Announcements are armed by a station departure and consumed by the first suitable test. */
class BrakeDepartureAnnouncements {
    enum class Reason { INITIAL, AFTER_SHORT_TEST }

    data class StationTimes(val initial: Boolean, val arrivalMs: Long?, val departureMs: Long?)

    private var stoppedAt: String? = null
    private var awaitingTimes: Pair<String, Long>? = null
    private var pending: Reason? = null
    private val announcedDepartures = mutableSetOf<String>()

    fun update(
        headKm: Double,
        direction: Int,
        speedKmh: Double?,
        nowMs: Long,
        stations: List<SectionStation>,
        tests: List<SectionBrakeTest>,
        passenger: Boolean,
        stationTimes: (String) -> StationTimes?,
    ): Reason? {
        if (speedKmh == null || !speedKmh.isFinite()) return null
        if (!VoiceTriggers.canAnnounce(speedKmh)) {
            stoppedAt = stations.minByOrNull { abs(it.km - headKm) }
                ?.takeIf { abs(it.km - headKm) <= 0.3 }?.name
            return null
        }
        stoppedAt?.let { awaitingTimes = it to nowMs }
        stoppedAt = null
        awaitingTimes?.let { (station, timestamp) ->
            val times = stationTimes(station)
            val arrival = times?.arrivalMs
            val departure = times?.departureMs
            val reason = when {
                times?.initial == true -> Reason.INITIAL
                arrival != null && departure != null && departure - arrival >= VoiceTriggers.dwellThresholdMs(passenger) ->
                    Reason.AFTER_SHORT_TEST
                else -> null
            }
            if (reason != null) {
                val key = if (reason == Reason.INITIAL) "initial" else "$station|$departure"
                if (announcedDepartures.add(key)) pending = reason
                awaitingTimes = null
            } else if (nowMs - timestamp > 10 * 60_000L || (arrival != null && departure != null)) {
                awaitingTimes = null
            }
        }
        val reason = pending ?: return null
        if (direction == 0) return null
        if (stations.any { abs(it.km - headKm) <= 1e-9 }) return null
        val nextStation = stations.asSequence()
            .map { (it.km - headKm) * direction }
            .filter { it > 1e-9 }
            .minOrNull() ?: return null
        if (stations.none { (headKm - it.km) * direction >= -1e-9 }) return null
        val test = VoiceTriggers.brakeTestAhead(tests, headKm, direction, headKm + nextStation * direction) ?: return null
        if ((test.km - headKm) * direction >= nextStation - 1e-9) return null
        pending = null
        return reason
    }
}

/** Announces a test exactly once as the train head crosses its axis marker. */
class BrakeTestPassageAnnouncements {
    private var sectionId: String? = null
    private var direction: Int = 0
    private var previousHeadKm: Double? = null
    private val announced = mutableSetOf<Double>()

    fun update(section: String, headKm: Double, direction: Int, moving: Boolean, tests: List<SectionBrakeTest>): List<SectionBrakeTest> {
        if (direction == 0 || !headKm.isFinite()) return emptyList()
        if (sectionId != section || this.direction != direction) {
            sectionId = section
            this.direction = direction
            previousHeadKm = null
            announced.clear()
        }
        if (!moving) return emptyList()
        val previous = previousHeadKm
        val wanted = if (direction > 0) BrakeTestDirection.FORWARD else BrakeTestDirection.REVERSE
        val crossed = if (previous == null) emptyList() else tests.filter { test ->
            val from = (test.km - previous) * direction
            val to = (test.km - headKm) * direction
            test.direction == wanted && from >= 0.0 && to <= 0.0 && announced.add(test.km)
        }
        previousHeadKm = headKm
        return crossed
    }
}

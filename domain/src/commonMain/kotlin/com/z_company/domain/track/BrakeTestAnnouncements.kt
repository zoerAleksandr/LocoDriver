package com.z_company.domain.track

import com.z_company.domain.autorecord.MotionSample
import com.z_company.domain.autorecord.StopDetectionConfig
import com.z_company.domain.autorecord.StopDetector
import com.z_company.domain.autorecord.StopEventType
import com.z_company.domain.util.TrainMapStop
import kotlin.math.abs

/**
 * Оповещения о пробе тормозов после отправления: цепочка «на этом перегоне нужна проба тормозов … на N километре, M пикете» →
 * «через … метров проба тормозов» (повторы - на вызывающем, по настройкам категории) → «сейчас проба тормозов».
 *
 * Проба нужна, только если поезд отправился с первоначальной станции или после стоянки не короче порога (30 минут,
 * пассажирскому - 20). Записанное отправление учитывается через [DECISION_DELAY_MS], независимо от привязки к оси.
 * Запись текущего рейса учитывается при любом времени открытия карты. Если у последней станции записано только
 * прибытие, подтверждённая по GPS стоянка с близким началом и последующим отправлением может сразу включить оповещение.
 */
class BrakeTestAnnouncements {
    /** Почему нужна проба - от этого зависит фраза на перегоне. [MARKED] - постоянное место без привязки к отправлению. */
    enum class Reason { INITIAL, AFTER_DWELL, MARKED }

    sealed class Event {
        /** Поезд на перегоне, где есть место пробы: сказать, что на этом перегоне будет проба. [test] - первое место по ходу. */
        data class Stretch(val test: SectionBrakeTest, val reason: Reason) : Event()
        /** Голова прошла место пробы: «сейчас проба тормозов». */
        data class AtPlace(val test: SectionBrakeTest) : Event()
    }

    /** Станция поезда из «Поезда». */
    data class StationTimes(
        val orderIndex: Int,
        val arrivalMs: Long?,
        val departureMs: Long?,
        val id: String = "",
        val name: String = "",
        val isFinal: Boolean = false,
    ) {
        /** Прибытие связывает подтверждённое по GPS отправление с поздней записью того же отправления. */
        fun departureKey(reason: Reason, timeMs: Long): String {
            val stationKey = id.ifBlank { orderIndex.toString() }
            val time = if (reason == Reason.AFTER_DWELL) arrivalMs ?: timeMs else timeMs
            return "$stationKey|${reason.name}|$time"
        }
    }

    data class Departure(val station: StationTimes, val timeMs: Long, val reason: Reason) {
        val key: String get() = station.departureKey(reason, timeMs)
    }

    enum class Phase { SELECTED, ANNOUNCED, PASSED }
    data class Progress(val location: BrakeTestLocation, val phase: Phase)

    var departure: Departure? = null
        private set
    var progress: Progress? = null
        private set

    private var observingSinceMs: Long? = null
    private var handledGpsArrival: StationTimes? = null
    private val stopConfig = StopDetectionConfig()
    private var stopDetector = StopDetector(stopConfig, requirePositionProgress = true)
    private var lastMotionMs: Long? = null
    private var gpsDwell: GpsDwell? = null

    // Постоянные места (отмечены «напоминать всегда»): сброс - при смене участка или направления.
    private var markedScope: String? = null
    private val markedSpokenStretches = HashSet<String>()
    private val markedPassedPlaces = HashSet<String>()
    private val markedSeenAhead = HashSet<String>()

    private data class GpsDwell(val arrivalMs: Long, val departureMs: Long)

    /** Проба нужна: цепочка включена, пока место не пройдено. */
    val isArmed: Boolean get() = departure != null && progress?.phase != Phase.PASSED

    /** Место пробы, к которому идёт цепочка: первое по ходу на объявленном перегоне; null - цепочки нет или перегон ещё не объявлен. */
    var target: SectionBrakeTest? = null
        private set

    /** Начало наблюдения при выборе поезда. */
    fun reset(startedAtMs: Long) {
        observingSinceMs = startedAtMs - startedAtMs % 60_000L // времена станций записываются с точностью до минуты
        departure = null
        progress = null
        handledGpsArrival = null
        stopDetector = StopDetector(stopConfig, requirePositionProgress = true)
        lastMotionMs = null
        gpsDwell = null
        markedScope = null
        markedSpokenStretches.clear()
        markedPassedPlaces.clear()
        markedSeenAhead.clear()
        resetStretch()
    }

    /** Смена участка или направления: выбранная точка остаётся той же, её координата на профиле ищется заново. */
    fun resetStretch() {
        target = null
    }

    fun restoreProgress(saved: Progress?) {
        progress = saved
        resetStretch()
    }

    fun markAnnounced(location: BrakeTestLocation) {
        val selected = progress ?: return
        if (selected.location == location && selected.phase == Phase.SELECTED) {
            progress = selected.copy(phase = Phase.ANNOUNCED)
        }
    }

    /** Живой фикс, даже если положение на профиле ещё не определено. Разрыв связи не доказывает стоянку. */
    fun observeMotion(sample: MotionSample) {
        val previous = lastMotionMs
        if (previous != null && sample.timeMs <= previous) return
        val speed = sample.speedKmh
        val accuracy = sample.accuracyM
        if (speed == null || !speed.isFinite() || speed < 0 || accuracy == null || accuracy !in 0f..stopConfig.maxAccuracyM) {
            stopDetector.onSignalLost()
            return
        }
        if (previous != null && sample.timeMs - previous > stopConfig.maxGapMs) {
            stopDetector = StopDetector(stopConfig, requirePositionProgress = true)
        }
        lastMotionMs = sample.timeMs
        val event = stopDetector.onSample(sample) ?: return
        if (event.type == StopEventType.DEPARTURE) {
            gpsDwell = GpsDwell(stopDetector.stoppedSince, event.timeMs)
        }
    }

    /**
     * Один такт на профиле. [headKm] - голова на оси участка, [direction] = +1 к росту км оси (0 - неизвестно),
     * [moving] - поезд идёт по свежему фиксу, [stations] - оси станций на профиле.
     */
    fun updatePosition(
        headKm: Double,
        direction: Int,
        moving: Boolean,
        stations: List<SectionStation>,
        tests: List<SectionBrakeTest>,
        sectionId: String = "",
        departureKm: Double? = null,
    ): List<Event> {
        val active = departure ?: return emptyList()
        if (!isArmed || direction == 0 || !headKm.isFinite()) return emptyList()
        target?.takeIf { it in tests }?.let { place ->
            // После объявления держим место до проследования. Колебание GPS у оси станции не начинает цепочку заново.
            if (moving && (place.km - headKm) * direction <= 1e-9) {
                markPassed()
                return listOf(Event.AtPlace(place))
            }
            return emptyList()
        }
        target = null

        val selected = progress
        val wanted = if (direction > 0) BrakeTestDirection.FORWARD else BrakeTestDirection.REVERSE
        val knownPlace = when {
            selected != null -> tests.firstOrNull { it.direction == wanted && it.locationOn(sectionId) == selected.location }
            departureKm != null -> VoiceTriggers.brakeTestAhead(tests, departureKm, direction)
            else -> null
        }
        if (knownPlace != null && (knownPlace.km - headKm) * direction <= 1e-9) {
            // Первое положение уже за точкой: завершаем цепочку тихо, без поиска следующей пробы.
            if (selected == null) progress = Progress(knownPlace.locationOn(sectionId), Phase.SELECTED)
            markPassed()
            return emptyList()
        }
        if (!moving || (departureKm != null && (headKm - departureKm) * direction < -1e-9)) return emptyList()
        if (knownPlace == null && (selected != null || departureKm != null ||
                observingSinceMs?.let { active.timeMs < it } == true)
        ) return emptyList()

        // Перегон - от ближайшей оси станции позади до ближайшей впереди по ходу.
        val axes = stations.map { it.km }.filter { it.isFinite() }
        val behind = axes.filter { (it - headKm) * direction <= 1e-9 }.maxByOrNull { (it - headKm) * direction }
        val ahead = axes.filter { (it - headKm) * direction > 1e-9 }.minByOrNull { (it - headKm) * direction }
        if (behind == null || ahead == null) return emptyList()
        val place = knownPlace ?: VoiceTriggers.brakeTestAhead(tests, headKm, direction, maxKm = ahead) ?: return emptyList()
        if ((place.km - ahead) * direction > 1e-9) return emptyList()
        target = place
        if (selected == null) progress = Progress(place.locationOn(sectionId), Phase.SELECTED)
        return if (selected?.phase == Phase.ANNOUNCED) emptyList() else listOf(Event.Stretch(place, active.reason))
    }

    private fun markPassed() {
        progress = progress?.copy(phase = Phase.PASSED)
        resetStretch()
    }

    /** Места для оповещения на подходе, включая отмеченные для каждой поездки. */
    fun approachTargets(
        headKm: Double,
        direction: Int,
        ordinaryEnabled: Boolean,
        tests: List<SectionBrakeTest>,
        alwaysRemind: (SectionBrakeTest) -> Boolean,
    ): List<SectionBrakeTest> {
        val wanted = when (direction) {
            1 -> BrakeTestDirection.FORWARD
            -1 -> BrakeTestDirection.REVERSE
            else -> return emptyList()
        }
        val ordinaryTarget = target.takeIf { ordinaryEnabled }
        return tests.asSequence()
            .filter { it.direction == wanted && VoiceTriggers.brakeTestDistanceM(it, headKm, direction) > 0 }
            .filter { it == ordinaryTarget || alwaysRemind(it) }
            .distinctBy { it.km }
            .sortedBy { VoiceTriggers.brakeTestDistanceM(it, headKm, direction) }
            .toList()
    }

    /**
     * Постоянные места пробы (отмечены «напоминать всегда», [isMarked]): при выходе на перегон с таким местом - фраза о
     * месте на перегоне ([Event.Stretch] с [Reason.MARKED]), при проследовании места - «сейчас проба тормозов». Работает
     * всю поездку, без привязки к отправлению; каждое место - один раз. Место, оставшееся позади к первому фиксу, не
     * объявляется.
     */
    fun updateMarkedPlaces(
        headKm: Double,
        direction: Int,
        moving: Boolean,
        stations: List<SectionStation>,
        tests: List<SectionBrakeTest>,
        sectionId: String,
        isMarked: (SectionBrakeTest) -> Boolean,
    ): List<Event> {
        if (direction == 0 || !headKm.isFinite()) return emptyList()
        val scope = "$sectionId|$direction"
        if (markedScope != scope) {
            markedScope = scope
            markedSpokenStretches.clear()
            markedPassedPlaces.clear()
            markedSeenAhead.clear()
        }
        val wanted = if (direction > 0) BrakeTestDirection.FORWARD else BrakeTestDirection.REVERSE
        val marked = tests.filter { it.direction == wanted && isMarked(it) }
        val ahead = marked.filter { (it.km - headKm) * direction > 1e-9 }
        ahead.forEach { markedSeenAhead += "${it.km}" }

        val events = ArrayList<Event>(2)
        if (moving) {
            // Перегон - от ближайшей оси станции позади до ближайшей впереди по ходу; объявляем первое место перегона.
            val axes = stations.map { it.km }.filter { it.isFinite() }
            val behind = axes.filter { (it - headKm) * direction <= 1e-9 }.maxByOrNull { (it - headKm) * direction }
            val stretchEnd = axes.filter { (it - headKm) * direction > 1e-9 }.minByOrNull { (it - headKm) * direction }
            if (behind != null && stretchEnd != null) {
                // Объявляется только первое место перегона; второе ждёт своего перегона или «Через N метров».
                val firstOnStretch = ahead.filter { (it.km - stretchEnd) * direction <= 1e-9 }
                    .minByOrNull { (it.km - headKm) * direction }
                if (firstOnStretch != null && "$behind|${firstOnStretch.km}" !in markedSpokenStretches) {
                    markedSpokenStretches += "$behind|${firstOnStretch.km}"
                    events += Event.Stretch(firstOnStretch, Reason.MARKED)
                }
            }
            // «Сейчас» - только для мест, которые в этой поездке уже видели впереди.
            marked.filter { "${it.km}" in markedSeenAhead && "${it.km}" !in markedPassedPlaces && (it.km - headKm) * direction <= 1e-9 }
                .forEach { place ->
                    markedPassedPlaces += "${place.km}"
                    events += Event.AtPlace(place)
                }
        }
        return events
    }

    /** Решение по записанным временам «Поезда», в том числе на стоянке и вне оси. */
    fun observeStationTimes(
        records: List<StationTimes>,
        nowMs: Long,
        passenger: Boolean,
        workStartedMs: Long,
        savedGpsDeparture: (StationTimes) -> Long? = { null },
    ) {
        val dwellMs = VoiceTriggers.dwellThresholdMs(passenger)
        val lastTimed = records.asSequence().filter { it.arrivalMs != null || it.departureMs != null }.maxByOrNull { it.orderIndex }
        val arrival = lastTimed?.arrivalMs
        if (lastTimed?.isFinal == true && arrival != null && arrival <= nowMs && lastTimed.departureMs == null) {
            departure = null
            progress = null
            resetStretch()
            return
        }
        if (lastTimed != null && lastTimed.departureMs == null && arrival != null) {
            if (lastTimed == handledGpsArrival) return
            val dwell = gpsDwell
            val confirmed = dwell?.takeIf {
                abs(it.arrivalMs - arrival) <= GPS_ARRIVAL_TOLERANCE_MS &&
                    it.departureMs - it.arrivalMs >= dwellMs
            }?.departureMs ?: savedGpsDeparture(lastTimed)
            if (confirmed != null && confirmed in workStartedMs..nowMs) {
                handledGpsArrival = lastTimed
                arm(Departure(lastTimed, confirmed, Reason.AFTER_DWELL))
                return
            }
        }
        val initialOrder = records.minOfOrNull { it.orderIndex } ?: return
        val latest = records.asSequence().mapNotNull { station ->
            val time = station.departureMs ?: return@mapNotNull null
            if (time !in workStartedMs..(nowMs - DECISION_DELAY_MS)) return@mapNotNull null
            val reason = when {
                station.orderIndex == initialOrder -> Reason.INITIAL
                station.arrivalMs?.let { time - it >= dwellMs } == true -> Reason.AFTER_DWELL
                else -> return@mapNotNull null
            }
            Departure(station, time, reason)
        }.maxByOrNull { it.station.orderIndex } ?: return
        arm(latest)
    }

    private fun arm(next: Departure) {
        departure?.let { previous ->
            if (next.station.orderIndex < previous.station.orderIndex) return
            if (next.key == previous.key) {
                departure = next
                return
            }
        }
        departure = next
        progress = null
        resetStretch()
    }

    companion object {
        /** Решение о пробе - не раньше чем через столько после записанного отправления: время записывается автоматически с задержкой. */
        const val DECISION_DELAY_MS = 2 * 60_000L
        /** Прибытие в «Поезде» записывается с точностью до минуты. */
        private const val GPS_ARRIVAL_TOLERANCE_MS = 2 * 60_000L

        /** Парк начальной станции может лежать за началом опубликованной оси. */
        fun departureKm(section: SectionProfile, departure: Departure, direction: Int, legStops: List<TrainMapStop>): Double? {
            val name = departure.station.name
            TrackWarnings.stationKm(section, name, legStops)?.let { return it }
            if (departure.reason != Reason.INITIAL) return null
            val endpoint = if (direction > 0) section.fromStation else section.toStation
            val boundaryName = endpoint.trim().lowercase().replace('ё', 'е')
            val parkName = name.trim().lowercase().replace('ё', 'е')
            if (boundaryName.isEmpty() || !parkName.startsWith("$boundaryName ") || !parkName.trimEnd(')').endsWith(" парк")) return null
            return if (direction > 0) section.axis.points.firstOrNull()?.km else section.axis.points.lastOrNull()?.km
        }
    }
}

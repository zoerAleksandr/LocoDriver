package com.z_company.domain.track

import com.z_company.domain.autorecord.MotionSample
import com.z_company.domain.autorecord.StopDetectionConfig
import com.z_company.domain.autorecord.StopDetector
import com.z_company.domain.autorecord.StopEventType
import kotlin.math.abs

/**
 * Оповещения о пробе тормозов после отправления: цепочка «на этом перегоне нужна проба тормозов … на N километре, M пикете» →
 * «через … метров проба тормозов» (повторы - на вызывающем, по настройкам категории) → «сейчас проба тормозов».
 *
 * Проба нужна, только если поезд отправился с первоначальной станции или после стоянки не короче порога (30 минут,
 * пассажирскому - 20). По записанным временам «Поезда» решение принимается через [DECISION_DELAY_MS] после отправления
 * и не позже чем через [DECISION_WINDOW_MS]. Если у последней станции записано только прибытие, подтверждённая по GPS стоянка
 * с близким началом и последующим отправлением может сразу включить оповещение.
 */
class BrakeTestAnnouncements {
    /** Почему нужна проба - от этого зависит фраза на перегоне. */
    enum class Reason { INITIAL, AFTER_DWELL }

    sealed class Event {
        /** Поезд на перегоне, где есть место пробы: сказать, что на этом перегоне будет проба. [test] - первое место по ходу. */
        data class Stretch(val test: SectionBrakeTest, val reason: Reason) : Event()
        /** Голова прошла место пробы: «сейчас проба тормозов». */
        data class AtPlace(val test: SectionBrakeTest) : Event()
    }

    /** Станция поезда из «Поезда»: только порядок и записанные времена (имя не нужно). */
    data class StationTimes(val orderIndex: Int, val arrivalMs: Long?, val departureMs: Long?)

    private sealed class Verdict {
        data object Wait : Verdict()
        data object None : Verdict()
        data class Needed(val reason: Reason) : Verdict()
    }

    /** Последнее записанное отправление, по которому уже решено. */
    private var handled: StationTimes? = null
    private var handledGpsArrival: StationTimes? = null
    private val stopConfig = StopDetectionConfig()
    private var stopDetector = StopDetector(stopConfig, requirePositionProgress = true)
    private var lastMotionMs: Long? = null
    private var gpsDwell: GpsDwell? = null
    private var armed: Reason? = null
    private var announcedStretch: Pair<Double, Double>? = null

    private data class GpsDwell(val arrivalMs: Long, val departureMs: Long)

    /** Проба нужна: цепочка включена, пока место не пройдено. */
    val isArmed: Boolean get() = armed != null

    /** Место пробы, к которому идёт цепочка: первое по ходу на объявленном перегоне; null - цепочки нет или перегон ещё не объявлен. */
    var target: SectionBrakeTest? = null
        private set

    /** Смена поезда: всё с начала. */
    fun reset() {
        handled = null
        handledGpsArrival = null
        stopDetector = StopDetector(stopConfig, requirePositionProgress = true)
        lastMotionMs = null
        gpsDwell = null
        armed = null
        resetStretch()
    }

    /** Смена участка или направления: надобность пробы сохраняется, перегон и место ищутся заново. */
    fun resetStretch() {
        announcedStretch = null
        target = null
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
     * Один такт. [headKm] - голова на оси участка, [direction] = +1 к росту км оси (0 - неизвестно), [moving] - поезд идёт по
     * свежему фиксy (оповещения звучат только в движении, решение - и на стоянке), [stations] - оси станций на профиле,
     * [records] - станции поезда с записанными временами.
     */
    fun update(
        headKm: Double,
        direction: Int,
        moving: Boolean,
        nowMs: Long,
        stations: List<SectionStation>,
        tests: List<SectionBrakeTest>,
        records: List<StationTimes>,
        passenger: Boolean,
    ): List<Event> {
        decide(records, nowMs, VoiceTriggers.dwellThresholdMs(passenger))
        val reason = armed ?: return emptyList()
        if (!moving || direction == 0 || !headKm.isFinite()) return emptyList()
        target?.let { place ->
            // После объявления держим место до проследования. Колебание GPS у оси станции не начинает цепочку заново.
            if ((place.km - headKm) * direction > 1e-9) return emptyList()
            armed = null
            resetStretch()
            return listOf(Event.AtPlace(place))
        }
        // Перегон - от ближайшей оси станции позади до ближайшей впереди по ходу.
        val axes = stations.map { it.km }.filter { it.isFinite() }
        val behind = axes.filter { (it - headKm) * direction <= 1e-9 }.maxByOrNull { (it - headKm) * direction }
        val ahead = axes.filter { (it - headKm) * direction > 1e-9 }.minByOrNull { (it - headKm) * direction }
        if (behind == null || ahead == null) return emptyList()
        val stretch = behind to ahead
        if (announcedStretch != stretch) {
            // Вошли в перегон: место пробы на нём ищется один раз; нет места - тишина до следующего перегона.
            announcedStretch = stretch
            val place = VoiceTriggers.brakeTestAhead(tests, headKm, direction, maxKm = ahead) ?: return emptyList()
            target = place
            return listOf(Event.Stretch(place, reason))
        }
        return emptyList()
    }

    /** Решение по недавнему отправлению: записанному или подтверждённому GPS при наличии записи о прибытии. */
    private fun decide(records: List<StationTimes>, nowMs: Long, dwellMs: Long) {
        var lastTimed: StationTimes? = null
        var lastDeparture: StationTimes? = null
        for (station in records) {
            if ((station.arrivalMs != null || station.departureMs != null) &&
                (lastTimed == null || station.orderIndex > lastTimed.orderIndex)
            ) lastTimed = station
            if (station.departureMs != null && (lastDeparture == null || station.orderIndex > lastDeparture.orderIndex)) {
                lastDeparture = station
            }
        }
        val arrival = lastTimed?.arrivalMs
        if (lastTimed != null && lastTimed.departureMs == null && arrival != null) {
            if (lastTimed == handledGpsArrival) return
            val dwell = gpsDwell
            if (dwell != null && nowMs - dwell.departureMs in 0..DECISION_WINDOW_MS &&
                abs(dwell.arrivalMs - arrival) <= GPS_ARRIVAL_TOLERANCE_MS &&
                dwell.departureMs - dwell.arrivalMs >= dwellMs
            ) {
                handledGpsArrival = lastTimed
                arm(Reason.AFTER_DWELL)
                return
            }
        }
        val latest = lastDeparture ?: return
        val departureMs = latest.departureMs ?: return
        val gpsArrival = handledGpsArrival
        if (latest == handled || (gpsArrival != null && gpsArrival.orderIndex == latest.orderIndex && gpsArrival.arrivalMs == latest.arrivalMs)) return
        if (nowMs < departureMs + DECISION_DELAY_MS) return // времени отправления нужно дать записаться автоматически
        if (nowMs - departureMs > DECISION_WINDOW_MS) {
            handled = latest // давнее отправление - не это поездка
            return
        }
        when (val verdict = needFor(records, latest, dwellMs)) {
            Verdict.Wait -> Unit // времени прибытия ещё нет - ждём записи, пока отправление недавнее
            Verdict.None -> handled = latest
            is Verdict.Needed -> {
                handled = latest
                arm(verdict.reason)
            }
        }
    }

    private fun arm(reason: Reason) {
        armed = reason
        resetStretch()
    }

    private fun needFor(records: List<StationTimes>, latest: StationTimes, dwellMs: Long): Verdict {
        if (records.none { it.orderIndex < latest.orderIndex }) return Verdict.Needed(Reason.INITIAL)
        val arrivalMs = latest.arrivalMs ?: return Verdict.Wait
        return if (latest.departureMs!! - arrivalMs >= dwellMs) Verdict.Needed(Reason.AFTER_DWELL) else Verdict.None
    }

    companion object {
        /** Решение о пробе - не раньше чем через столько после записанного отправления: время записывается автоматически с задержкой. */
        const val DECISION_DELAY_MS = 2 * 60_000L
        /** Отправление считается недавним столько времени; позже цепочка не включается. */
        const val DECISION_WINDOW_MS = 10 * 60_000L
        /** Прибытие в «Поезде» записывается с точностью до минуты. */
        private const val GPS_ARRIVAL_TOLERANCE_MS = 2 * 60_000L
    }
}

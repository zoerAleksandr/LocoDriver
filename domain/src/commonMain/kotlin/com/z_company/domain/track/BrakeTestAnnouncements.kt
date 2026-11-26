package com.z_company.domain.track

/**
 * Оповещения о пробе тормозов после отправления: цепочка «на этом перегоне нужна проба тормозов … на N километре, M пикете» →
 * «через … метров проба тормозов» (повторы - на вызывающем, по настройкам категории) → «сейчас проба тормозов».
 *
 * Проба нужна, только если поезд отправился с первоначальной станции или после стоянки не короче порога (30 минут,
 * пассажирскому - 20). Отправление и стоянка берутся только из записанных времен станций «Поезда»: по последней станции с
 * записанным отправлением; имя станции, её наличие на участке и сам факт остановки не требуются. Решение принимается не раньше
 * чем через [DECISION_DELAY_MS] после записанного отправления (время должно успеть записаться автоматически) и не позже чем
 * через [DECISION_WINDOW_MS] - более старое отправление не считается недавним. Проба не нужна или времен нет - в пути тишина.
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
    private var armed: Reason? = null
    private var announcedStretch: Pair<Double, Double>? = null

    /** Проба нужна: цепочка включена, пока место не пройдено. */
    val isArmed: Boolean get() = armed != null

    /** Место пробы, к которому идёт цепочка: первое по ходу на объявленном перегоне; null - цепочки нет или перегон ещё не объявлен. */
    var target: SectionBrakeTest? = null
        private set

    /** Смена поезда или направления: всё с начала. */
    fun reset() {
        handled = null
        armed = null
        announcedStretch = null
        target = null
    }

    /** Смена участка: надобность пробы сохраняется, перегон и место ищутся заново. */
    fun resetStretch() {
        announcedStretch = null
        target = null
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
        if (armed == null) decide(records, nowMs, VoiceTriggers.dwellThresholdMs(passenger))
        val reason = armed ?: return emptyList()
        if (!moving || direction == 0 || !headKm.isFinite()) return emptyList()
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
        val place = target ?: return emptyList()
        if ((place.km - headKm) * direction <= 1e-9) {
            // Место пройдено: цепочка закончена.
            armed = null
            target = null
            return listOf(Event.AtPlace(place))
        }
        return emptyList()
    }

    /** Решение по последнему записанному отправлению, если оно новое и по нему пора решать. */
    private fun decide(records: List<StationTimes>, nowMs: Long, dwellMs: Long) {
        val latest = records.filter { it.departureMs != null }.maxByOrNull { it.orderIndex } ?: return
        if (latest == handled) return
        val departureMs = latest.departureMs!!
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
                armed = verdict.reason
                announcedStretch = null
                target = null
            }
        }
    }

    private fun needFor(records: List<StationTimes>, latest: StationTimes, dwellMs: Long): Verdict {
        val first = records.minByOrNull { it.orderIndex }
        if (first == null || latest.orderIndex == first.orderIndex) return Verdict.Needed(Reason.INITIAL)
        val arrivalMs = latest.arrivalMs ?: return Verdict.Wait
        return if (latest.departureMs!! - arrivalMs >= dwellMs) Verdict.Needed(Reason.AFTER_DWELL) else Verdict.None
    }

    companion object {
        /** Решение о пробе - не раньше чем через столько после записанного отправления: время записывается автоматически с задержкой. */
        const val DECISION_DELAY_MS = 2 * 60_000L
        /** Отправление считается недавним столько времени; позже цепочка не включается. */
        const val DECISION_WINDOW_MS = 10 * 60_000L
    }
}

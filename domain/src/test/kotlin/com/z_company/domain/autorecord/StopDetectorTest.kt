package com.z_company.domain.autorecord

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StopDetectorTest {

    private val t0 = 1_700_000_000_000L - (1_700_000_000_000L % 60_000L) // кратно минуте

    private fun sample(sec: Int, kmh: Double?, acc: Float? = 5f) =
        MotionSample(t0 + sec * 1000L, 59.0, 30.0, kmh, acc)

    /** Подаёт отсчёты раз в секунду на [from]..[to] со скоростью [kmh]; возвращает первое событие. */
    private fun StopDetector.feed(from: Int, to: Int, kmh: Double?): StopEvent? {
        var ev: StopEvent? = null
        for (s in from..to) onSample(sample(s, kmh))?.let { if (ev == null) ev = it }
        return ev
    }

    @Test
    fun `arrival after a minute below stop speed, time is the start of the window`() {
        val d = StopDetector()
        assertNull(d.feed(0, 59, 1.0))
        val ev = d.onSample(sample(60, 1.0))
        assertNotNull(ev)
        assertEquals(StopEventType.ARRIVAL, ev.type)
        assertEquals(t0, ev.timeMs)
    }

    @Test
    fun `minute time is truncated to the minute`() {
        val d = StopDetector()
        d.onSample(sample(25, 1.0))
        val ev = d.feed(26, 90, 1.0)
        assertNotNull(ev)
        assertEquals(t0 + 25_000L, ev.timeMs)
        assertEquals(t0, ev.minuteTimeMs)
    }

    @Test
    fun `short stop is not an arrival`() {
        val d = StopDetector()
        assertNull(d.feed(0, 40, 0.5))
        assertNull(d.feed(41, 100, 20.0))
    }

    @Test
    fun `a speed blip above stop threshold resets the window`() {
        val d = StopDetector()
        d.feed(0, 50, 1.0)
        d.onSample(sample(51, 3.0))
        assertNull(d.feed(52, 100, 1.0)) // окно началось заново с 52-й секунды
        assertNotNull(d.onSample(sample(112, 1.0)))
    }

    @Test
    fun `departure after 30 s above move speed, abrupt start keeps last rest sample`() {
        val d = StopDetector()
        d.feed(0, 70, 0.0)
        d.feed(71, 99, 0.0)
        assertNull(d.feed(100, 129, 8.0))
        val ev = d.onSample(sample(130, 8.0))
        assertNotNull(ev)
        assertEquals(StopEventType.DEPARTURE, ev.type)
        assertEquals(t0 + 99_000L, ev.timeMs) // последний отсчёт «≈0» перед ростом
    }

    @Test
    fun `smooth acceleration before the minute boundary saves the earlier minute`() {
        val d = StopDetector()
        assertNotNull(d.feed(0, 90, 0.0)) // arrival at 0
        assertNull(d.feed(91, 118, 0.0))
        // Трогание на 118-й секунде, затем +0,25 км/ч за секунду. 1 км/ч — уже на 122-й.
        for (s in 119..168) {
            assertNull(d.onSample(sample(s, (s - 118) * 0.25)))
        }
        val e = assertNotNull(d.onSample(sample(169, 12.75)))
        assertEquals(StopEventType.DEPARTURE, e.type)
        assertEquals(t0 + 118_000L, e.timeMs)
        assertEquals(t0 + 60_000L, e.minuteTimeMs)
    }

    @Test
    fun `isolated low speed spike on the minute boundary does not move departure earlier`() {
        val d = StopDetector()
        assertNotNull(d.feed(0, 119, 0.0))
        assertNull(d.onSample(sample(120, 0.8)))
        val e = assertNotNull(d.feed(121, 151, 8.0))
        assertEquals(t0 + 120_000L, e.timeMs)
        assertEquals(t0 + 120_000L, e.minuteTimeMs)
    }

    @Test
    fun `braking to a stop - arrival is first sample below threshold, not later`() {
        val d = StopDetector()
        d.feed(0, 10, 30.0)
        var ev: StopEvent? = null
        // торможение 30 → 0 за 60 с (0.5 км/ч/с), потом стоим
        for (s in 11..300) {
            val v = (30.0 - (s - 10) * 0.5).coerceAtLeast(0.0)
            d.onSample(sample(s, v))?.let { if (ev == null) ev = it }
        }
        val e = assertNotNull(ev)
        assertEquals(StopEventType.ARRIVAL, e.type)
        // v<2 впервые при s-10 > 56, т.е. s=67
        assertEquals(t0 + 67_000L, e.timeMs)
        assertEquals(t0 + 60_000L, e.minuteTimeMs)
    }

    @Test
    fun `gps speed jitter while standing gives one arrival and no departure`() {
        val d = StopDetector()
        val events = mutableListOf<StopEvent>()
        // дрожание 0..1.9 км/ч и редкие всплески 3 км/ч на 1-2 с
        for (s in 0..600) {
            val v = when {
                s % 97 == 0 && s > 100 -> 3.0
                else -> (s * 7 % 20) / 10.0 // 0.0..1.9
            }
            d.onSample(sample(s, v))?.let { events += it }
        }
        assertEquals(1, events.count { it.type == StopEventType.ARRIVAL })
        assertEquals(0, events.count { it.type == StopEventType.DEPARTURE })
    }

    @Test
    fun `spikes above move speed shorter than 30 s do not depart`() {
        val d = StopDetector()
        d.feed(0, 70, 0.0)
        assertNull(d.feed(71, 90, 8.0)) // 20 с
        assertNull(d.feed(91, 150, 0.0))
    }

    @Test
    fun `rollback does not go before the arrival of the current stop`() {
        val d = StopDetector()
        d.feed(0, 10, 20.0)
        val arr = d.feed(11, 80, 0.0)
        assertNotNull(arr)
        val ev = d.feed(81, 130, 12.0)
        assertNotNull(ev)
        assertEquals(t0 + 80_000L, ev.timeMs)
        assert(ev.timeMs >= arr.timeMs)
    }

    @Test
    fun `speed between thresholds neither departs nor resumes stopped state`() {
        val d = StopDetector()
        d.feed(0, 70, 0.0)
        assertNull(d.feed(100, 200, 4.0))
        assertNull(d.feed(201, 230, 5.0)) // ровно порог — не «выше»
    }

    @Test
    fun `slow crawling does not arrive again and next stop gives a new arrival`() {
        val d = StopDetector()
        d.feed(0, 70, 0.0)
        assertNotNull(d.feed(100, 140, 30.0)) // departure
        assertNull(d.feed(141, 150, 60.0))
        assertNotNull(d.feed(151, 300, 0.0)) // arrival
    }

    @Test
    fun `no repeated arrival while staying stopped`() {
        val d = StopDetector()
        assertNotNull(d.feed(0, 70, 0.0))
        assertNull(d.feed(71, 500, 0.0))
    }

    @Test
    fun `gps gap longer than limit resets the window`() {
        val d = StopDetector()
        d.feed(0, 40, 0.0)
        assertNull(d.onSample(sample(100, 0.0))) // дыра 60 с — окно с 100-й
        assertNotNull(d.feed(101, 160, 0.0))
    }

    @Test
    fun `samples without speed or with poor accuracy are ignored`() {
        val d = StopDetector()
        d.feed(0, 40, 0.0)
        assertNull(d.onSample(sample(45, null)))
        assertNull(d.onSample(sample(50, 30.0, acc = 200f))) // плохой фикс игнорируется и сбрасывает окно (§6.9)
        assertNull(d.onSample(sample(61, 0.0)))
        assertNotNull(d.feed(62, 125, 0.0))
    }

    @Test
    fun `seeded as stopped does not repeat arrival and still gives departure`() {
        val d = StopDetector()
        d.seed(stopped = true, sinceMs = t0 - 600_000L)
        assertNull(d.feed(0, 120, 0.5)) // стоим дальше — повторного прибытия нет
        val ev = d.feed(130, 170, 20.0)
        assertNotNull(ev)
        assertEquals(StopEventType.DEPARTURE, ev.type)
    }

    @Test
    fun `state accessors follow events`() {
        val d = StopDetector()
        assertEquals(false, d.isStopped)
        d.feed(0, 70, 0.0)
        assertEquals(true, d.isStopped)
        assertEquals(t0, d.stoppedSince)
    }

    // ---- Потеря сигнала (SCREEN_SPECS §6.9, §6.2 п.6а) ----

    @Test
    fun `tunnel while moving - no false arrival after signal returns`() {
        val d = StopDetector()
        assertNull(d.feed(0, 60, 80.0))
        d.onSignalLost() // 15 с без fix - уровень LOST
        // 3 минуты тишины, потом поезд снова едет
        assertNull(d.feed(240, 300, 80.0))
        assertEquals(false, d.isStopped)
    }

    @Test
    fun `tunnel gap is not counted as stop window`() {
        val d = StopDetector()
        // Начало медленного участка, затем тоннель 3 минуты, после выхода снова ~0 км/ч.
        assertNull(d.feed(0, 10, 0.5))
        d.onSignalLost()
        // Окно ожидания начинается заново: прибытие не раньше чем через минуту ПОСЛЕ возвращения сигнала.
        assertNull(d.feed(190, 249, 0.5))
        val ev = d.onSample(sample(250, 0.5))
        assertNotNull(ev)
        assertEquals(StopEventType.ARRIVAL, ev.type)
        assertEquals(t0 + 190_000L, ev.timeMs) // не из тоннеля
    }

    @Test
    fun `gap longer than max gap resets window even without explicit signal lost`() {
        val d = StopDetector()
        assertNull(d.feed(0, 40, 0.5))
        assertNull(d.feed(220, 270, 0.5)) // 50 с после возвращения - ещё не минута
        assertNotNull(d.onSample(sample(280, 0.5)))
    }

    @Test
    fun `departure is not lost after signal gap while standing`() {
        val d = StopDetector()
        d.seed(stopped = true, sinceMs = t0 - 600_000L)
        assertNull(d.feed(0, 5, 0.0))
        d.onSignalLost()
        // Сигнал вернулся, поезд уже едет
        assertNull(d.feed(200, 220, 20.0))
        val ev = d.onSample(sample(231, 25.0))
        assertNotNull(ev)
        assertEquals(StopEventType.DEPARTURE, ev.type)
        assertEquals(t0 + 200_000L, ev.timeMs) // откат не уходит через дыру в данных
        assertEquals(false, d.isStopped)
    }

    @Test
    fun `departure cannot roll back across explicit signal loss even within the accepted time gap`() {
        val d = StopDetector()
        assertNotNull(d.feed(0, 119, 0.0))
        d.onSignalLost()
        val e = assertNotNull(d.feed(136, 166, 8.0))
        assertEquals(t0 + 136_000L, e.timeMs)
    }

    @Test
    fun `poor accuracy sample resets stop window`() {
        val d = StopDetector()
        assertNull(d.feed(0, 40, 0.5))
        assertNull(d.onSample(sample(41, 0.0, acc = 120f)))
        // окно началось заново с 42-й секунды
        assertNull(d.feed(42, 100, 0.5))
        val ev = d.onSample(sample(102, 0.5))
        assertNotNull(ev)
        assertEquals(t0 + 42_000L, ev.timeMs)
    }

    @Test
    fun `armed at rest, departure within a minute is recorded without arrival`() {
        val d = StopDetector()
        d.arm()
        assertNull(d.feed(0, 19, 0.0))
        d.feed(20, 29, 3.0)
        val ev = d.feed(30, 70, 15.0)
        assertNotNull(ev)
        assertEquals(StopEventType.DEPARTURE, ev.type)
        assertEquals(t0 + 19_000L, ev.timeMs)
    }

    @Test
    fun `not armed, quick departure is not recorded as before`() {
        val d = StopDetector()
        d.feed(0, 19, 0.0)
        assertNull(d.feed(20, 80, 15.0))
    }

    @Test
    fun `first fix already moving after interference gives estimated departure`() {
        val d = StopDetector()
        d.arm()
        d.markStartObscured()
        val ev = d.feed(100, 140, 20.0)
        assertNotNull(ev)
        assertEquals(StopEventType.DEPARTURE, ev.type)
        assertEquals(t0 + 100_000L - 18_518L, ev.timeMs)
    }

    @Test
    fun `first fix moving without interference is not a departure`() {
        val d = StopDetector()
        d.arm()
        assertNull(d.feed(100, 160, 20.0))
    }
}

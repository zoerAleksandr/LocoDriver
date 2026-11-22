package com.z_company.domain.trip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripRecordingTest {
    private fun p(t: Long, lat: Double = 56.1, lon: Double = 47.2, speed: Double? = 40.0) =
        TripPointSample(tMs = t, lat = lat, lon = lon, speedKmh = speed, accM = 3.0)

    // ---- Буфер ----

    @Test
    fun buffer_drops_duplicate_timestamp_and_overflows_at_cap() {
        val b = TripSessionBuffer(maxPoints = 3)
        assertTrue(b.addPoint(p(1)))
        assertFalse(b.addPoint(p(1)), "дубль времени отбрасывается")
        assertTrue(b.addPoint(p(2)))
        assertTrue(b.addPoint(p(3)))
        assertFalse(b.addPoint(p(4)), "потолок сервера не превышается")
        assertEquals(3, b.size)
    }

    @Test
    fun stops_pair_arrival_and_departure_and_dedupe_repeats() {
        val b = TripSessionBuffer()
        b.addStopArrival("Сергач", 56.1, 47.2, 1_000)
        b.addStopArrival("Сергач", 56.1, 47.2, 2_000) // та же открытая стоянка — не дублируется
        b.addStopDeparture(3_000)
        b.addStopArrival("Шумерля", 55.9, 47.3, 4_000)
        b.addStopDeparture(5_000)
        val s = assertNotNull(b.finish(6_000))
        assertEquals(2, s.stops.size)
        assertEquals(1_000, s.stops[0].arrivedAtMs)
        assertEquals(3_000, s.stops[0].departedAtMs)
        assertEquals("Шумерля", s.stops[1].stationName)
        assertEquals(5_000, s.stops[1].departedAtMs)
    }

    @Test
    fun same_track_choice_consecutively_is_not_an_event() {
        val b = TripSessionBuffer()
        b.addChoice("div1", "t1", "1", 100, "auto")
        b.addChoice("div1", "t1", "1", 200, "auto") // подряд тот же — дедуп
        b.addChoice("div1", "t2", "2", 300, "manual")
        b.addChoice("div2", "t1", "1", 400, "auto") // другое расхождение — событие
        val s = assertNotNull(b.finish(500))
        assertEquals(3, s.choices.size)
        assertEquals("manual", s.choices[1].source)
    }

    @Test
    fun finish_requires_two_points_and_clears_state() {
        val b = TripSessionBuffer()
        assertNull(b.finish(100), "одна точка — не поездка")
        b.addPoint(p(1))
        assertNull(b.finish(200))
        b.addPoint(p(2))
        assertNotNull(b.finish(300))
        assertNull(b.finish(400), "после finish буфер пуст — новый сеанс")
    }

    // ---- Статистика ----

    @Test
    fun stats_distance_skips_teleports_and_uses_max_speed() {
        val points = listOf(
            p(0, lat = 56.1000),
            p(1_000, lat = 56.1010, speed = 60.0),   // ~111 м за 1 с = 400 км/ч — телепорт, не считается
            p(2_000, lat = 56.1011, speed = 50.0),   // ~11 м
            p(3_000, lat = 56.1012, speed = 70.0),   // ~11 м
        )
        val (distanceKm, maxSpeed) = TripStats.distanceAndMaxSpeed(points)
        assertEquals(0.022, distanceKm, 0.005)       // два валидных сегмента по ~11 м
        assertEquals(70.0, maxSpeed)
        val (d2, _) = TripStats.distanceAndMaxSpeed(listOf(p(0, lat = 56.1), p(60_000, lat = 56.1022, speed = 30.0)))
        assertEquals(0.245, d2, 0.01)                // 245 м за 60 с = 14.7 км/ч — валидно
        val avg = TripStats.averageSpeedKmh(10.0, 0, 1_800_000) // 10 км за 30 мин = 20 км/ч
        assertEquals(20.0, avg, 0.01)
    }

    // ---- Формат файла ----

    @Test
    fun trip_text_roundtrip_keeps_all_fields_and_ignores_unknown() {
        val s = TripSessionData(
            id = "trip-1", startedAtMs = 1_000, endedAtMs = 9_000,
            points = listOf(p(1), p(2_000, speed = null, lat = 56.101)),
            stops = listOf(TripStopSample("Сергач", 56.1, 47.2, 2_000, 3_000)),
            choices = listOf(TripChoiceSample("div1", "t2", "2", 4_000, "manual")),
            trainNumber = "3452",
            reversed = true,
        )
        val text = TripText.encodeSession(s)
        assertTrue(text.contains("\"trainNumber\":\"3452\""))
        val back = assertNotNull(TripText.decodeSession(text))
        assertEquals(s, back)
        // Незнакомое поле при чтении игнорируется (гибкость extra-структуры на будущее).
        val withExtra = text.replace("\"id\":\"trip-1\"", "\"id\":\"trip-1\",\"futureField\":123")
        assertEquals(s, TripText.decodeSession(withExtra)?.copy(id = "trip-1"))
    }

    // ---- Журнал ----

    @Test
    fun journal_records_without_session_and_drains_session() {
        TripJournal.clearSession()
        // События без сеанса (согласия не было) — no-op, буфер не создаётся.
        TripJournal.recordChoice("d", "t", null, 1, "auto")
        TripJournal.recordDirection(true)
        TripJournal.setTrainNumber("123")
        assertFalse(TripJournal.isActive())
        TripJournal.recordPoint(p(1))
        TripJournal.recordPoint(p(2))
        assertTrue(TripJournal.isActive(), "первая точка начинает сеанс")
        TripJournal.recordStopArrival("Сергач", 56.1, 47.2, 1_500)
        val s = assertNotNull(TripJournal.drainSession(3_000))
        assertEquals(2, s.points.size)
        assertEquals(1, s.stops.size)
        assertTrue(s.reversed == null || s.reversed is Boolean)
        assertFalse(TripJournal.isActive(), "после drain сеанс закрыт")
        // clearSession стирает накопленное.
        TripJournal.recordPoint(p(1))
        TripJournal.clearSession()
        assertNull(TripJournal.drainSession(10_000))
    }

    @Test
    fun journal_train_number_keeps_last_non_blank() {
        TripJournal.clearSession()
        TripJournal.recordPoint(p(1))
        TripJournal.setTrainNumber(null)
        TripJournal.setTrainNumber("")
        TripJournal.setTrainNumber("3452")
        TripJournal.setTrainNumber("2140")
        val s = assertNotNull(TripJournal.drainSession(2_000))
        assertEquals("2140", s.trainNumber)
    }
}

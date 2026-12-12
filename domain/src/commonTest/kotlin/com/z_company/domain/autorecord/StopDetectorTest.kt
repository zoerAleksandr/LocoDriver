package com.z_company.domain.autorecord

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Сверка стоянок и отправлений с координатами (requirePositionProgress): скорость «около нуля» при ползании и потеря
 * скорости на ходу - не стоянка (фидбек юзера 13.12.2026: на графике скорости видно движение, а автозапись уже
 * зафиксировала стоянку). Без флага поведение прежнее - только скорость.
 */
class StopDetectorTest {
    private val t0 = 1_800_000_000_000L
    private val s = 1_000L

    private fun sample(t: Long, lat: Double, speedKmh: Double) =
        MotionSample(t, lat, 29.0, speedKmh, 5f)

    /** Ползание: скорость по GPS «около нуля», координаты идут по полметра в секунду. */
    @Test fun creepingIsNotAnArrivalWhenPositionsChecked() {
        val checked = StopDetector(requirePositionProgress = true)
        var lat = 59.0
        for (i in 0..140) {
            val event = checked.onSample(sample(t0 + i * s, lat, 1.5))
            assertNull(event, "ползание не событие: i=$i")
            lat += 0.5 / 111_000.0
        }

        val legacy = StopDetector()
        lat = 59.0
        for (i in 0..140) {
            val event = legacy.onSample(sample(t0 + i * s, lat, 1.5))
            lat += 0.5 / 111_000.0
            if (i == 60) {
                assertNotNull(event, "без сверки с координатами поведение прежнее")
                assertEquals(StopEventType.ARRIVAL, event.type)
                assertEquals(t0, event.timeMs)
            } else assertNull(event)
        }
    }

    /** Скорость потерялась на ходу (около нуля по GPS), координаты убегают - стоянки нет. */
    @Test fun speedDropoutWhileMovingIsNotAnArrival() {
        val checked = StopDetector(requirePositionProgress = true)
        var lat = 59.0
        for (i in 0..90) {
            assertNull(checked.onSample(sample(t0 + i * s, lat, 0.5)))
            lat += 20.0 / 111_000.0 // 20 м/с - поезд едет
        }
    }

    /** Ползание, затем настоящая остановка: прибытие - от первой неподвижной точки (не от начала ползания). */
    @Test fun creepThenRealStopArrivesAtTheStillMoment() {
        val checked = StopDetector(requirePositionProgress = true)
        var lat = 59.0
        var arrival: StopEvent? = null
        for (i in 0..300) {
            val moving = i < 90
            val event = checked.onSample(sample(t0 + i * s, lat, if (moving) 1.5 else 0.0))
            if (moving) lat += 0.5 / 111_000.0
            if (event != null) { arrival = event; break }
        }
        // Проверки окна: ползание перезапускает окно на 60-й и 120-й секунде; после остановки в t0+90 с
        // окно с t0+120 подтверждается в t0+180 - прибытием считается t0+120 (не раньше реальной остановки).
        assertNotNull(arrival)
        assertEquals(StopEventType.ARRIVAL, arrival!!.type)
        assertEquals(t0 + 120 * s, arrival!!.timeMs)
    }

    /** Отправление подтверждается фактическим смещением: скорость есть, координаты на месте - стоим дальше. */
    @Test fun departureNeedsPositionProgress() {
        val checked = StopDetector(requirePositionProgress = true).also { it.arm() }
        // Стоим (скорость 0, координаты фиксированы) - на 60-й секунде прибываем.
        var arrival: StopEvent? = null
        for (i in 0..70) checked.onSample(sample(t0 + i * s, 59.0, 0.0))?.let { arrival = it }
        assertEquals(StopEventType.ARRIVAL, assertNotNull(arrival).type)
        // «Поехали» по скорости, но координаты не двигаются: это не отправление.
        val creepSpeedStart = t0 + 71 * s
        for (i in 0..60) assertNull(checked.onSample(sample(creepSpeedStart + i * s, 59.0, 8.0)), "скачок скорости без движения: i=$i")
        // Реальное трогание: 2 м/с. Окно отправления открылось с первого «скоростного» отсчёта без движения,
        // поэтому подтверждение приходит, когда середина окна тоже попадает в движение (~через минуту).
        var lat = 59.0
        var departure: StopEvent? = null
        for (i in 0..140) {
            val t = creepSpeedStart + 61 * s + i * s
            val event = checked.onSample(sample(t, lat, 8.0))
            lat += 2.0 / 111_000.0
            if (event != null) { departure = event; break }
        }
        assertNotNull(departure)
        assertEquals(StopEventType.DEPARTURE, departure!!.type)
    }
}

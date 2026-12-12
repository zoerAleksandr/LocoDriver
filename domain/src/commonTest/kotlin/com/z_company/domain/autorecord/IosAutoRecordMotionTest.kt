package com.z_company.domain.autorecord

import com.z_company.domain.entities.route.Station
import com.z_company.domain.entities.route.Train
import com.z_company.domain.track.InMemoryTrackRepository
import com.z_company.domain.track.TrackPoint
import com.z_company.domain.track.TrackWriter
import kotlin.test.*

class IosAutoRecordMotionTest {
    private val origin = 1_800_000_000_000
    private fun point(sec: Int, lon: Double, speed: Double?, accuracy: Float = 5f) =
        TrackPoint(origin + sec * 1000, 59.0, lon, speed, accuracy)

    @Test fun weakStaleAndDuplicateFixesAreNotAccepted() {
        val recorder = IosAutoRecordMotion()
        val start = point(0, 30.0, 0.0)
        assertNull(recorder.accept(start, start.timeMs + 60_000, null))
        assertNull(recorder.accept(start.copy(accuracyM = 120f), start.timeMs, null))
        assertNotNull(recorder.accept(start, start.timeMs, null))
        assertNull(recorder.accept(start, start.timeMs, null))
        val impossibleJump = point(2, 35.0, 30.0)
        assertNull(recorder.accept(impossibleJump, impossibleJump.timeMs, null))
    }

    @Test fun departureThenArrivalFollowSharedStateMachine() {
        val recorder = IosAutoRecordMotion()
        val output = mutableListOf<StopEvent>()
        fun add(t: Int, lon: Double, speed: Double) {
            val sample = point(t, lon, speed)
            recorder.accept(sample, sample.timeMs, 90f)?.event?.let(output::add)
        }
        for (t in 0..20) add(t, 30.0, 0.0)
        for (t in 21..75) add(t, 30.0 + (t - 20) * 0.00015, 30.0)
        for (t in 76..149) add(t, 30.0 + 55 * 0.00015, 0.0)
        assertEquals(listOf(StopEventType.DEPARTURE, StopEventType.ARRIVAL), output.map { it.type })
        assertTrue(output[0].timeMs < output[1].timeMs)
        val train = Train(trainId = "train", basicId = "route",
            stations = mutableListOf(Station(trainId = "train", stationName = "Выбрано вручную")))
        val departed = assertNotNull(AutoTrainWriter.apply(train, output[0], "GPS-имя"))
        val arrived = assertNotNull(AutoTrainWriter.apply(departed, output[1], "Следующая"))
        assertEquals("Выбрано вручную", arrived.stations.first().stationName)
        assertEquals(output[0].minuteTimeMs, arrived.stations.first().timeDeparture)
        assertEquals(output[1].minuteTimeMs, arrived.stations.last().timeArrival)
    }

    @Test fun noTrackWithoutConsentButStandaloneTrackIsPossible() {
        val store = InMemoryTrackRepository()
        val writer = TrackWriter(store) { "check" }
        val fix = point(1, 30.0, 5.0)
        assertFalse(writer.onPoint("", fix, consent = false))
        assertTrue(store.tracksForTrain("").isEmpty())
        assertTrue(writer.onPoint("", fix, consent = true))
        assertEquals(listOf(fix), store.points("check"))
    }
}

package com.z_company.repository.remote_rest.tracks

import com.z_company.domain.track.AltitudeContribSettings
import com.z_company.domain.trip.TripChoiceSample
import com.z_company.domain.trip.TripPointSample
import com.z_company.domain.trip.TripSessionData
import com.z_company.domain.trip.TripStopSample
import com.z_company.domain.trip.TripStore
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripContributorTest {

    private class FakeSettings(var on: Boolean = true) : AltitudeContribSettings {
        override fun enabled(): Boolean = on
    }

    /** Памятное хранилище: offline-накопление = запись остаётся до успешной отправки. */
    private class FakeTripStore : TripStore {
        val map = LinkedHashMap<String, TripSessionData>()
        override fun save(session: TripSessionData) { map[session.id] = session }
        override fun pendingIds(): List<String> = map.keys.toList()
        override fun load(id: String): TripSessionData? = map[id]
        override fun delete(id: String) { map.remove(id) }
        override fun clear() = map.clear()
    }

    /** Фейковый API: настраиваемые ответы/сбои на postTrip, остальное не используется. */
    private class FakeApi(var result: Result<TripUploadResponseDto> = Result.success(TripUploadResponseDto(accepted = true))) : AdvisorApi {
        val bodies = ArrayList<TripUploadRequestDto>()
        override suspend fun sections(): List<AdvisorSectionSummaryDto> = throw UnsupportedOperationException()
        override suspend fun section(id: String): AdvisorSectionDto = throw UnsupportedOperationException()
        override suspend fun graph(): AdvisorGraphDto = throw UnsupportedOperationException()
        override suspend fun graphPath(fromStation: String, toStation: String): AdvisorGraphPathDto = throw UnsupportedOperationException()
        override suspend fun postAltitudeContrib(token: String, body: AltitudeContribRequest): AltitudeContribResponse = throw UnsupportedOperationException()
        override suspend fun postTrip(token: String, body: TripUploadRequestDto): TripUploadResponseDto {
            bodies += body
            return result.getOrThrow()
        }
    }

    private fun session(id: String, n: Int = 3, ended: Long = 3_000) = TripSessionData(
        id = id, startedAtMs = 1_000, endedAtMs = ended,
        points = (1..n).map { TripPointSample(it * 1_000L, 56.1 + it * 0.0001, 47.2, 40.0, 100.0, null, 3.0) },
        stops = listOf(TripStopSample("Сергач", 56.1, 47.2, 1_000, 2_000)),
        choices = listOf(TripChoiceSample("div1", "t2", "2", 1_500, "manual")),
        trainNumber = "3452",
        reversed = true,
    )

    // ---- Маппинг поездка -> тело запроса ----

    @Test
    fun trip_to_request_compact_points_nulls_and_stats() {
        val c = TripContributor(FakeApi(), FakeTripStore(), FakeSettings())
        val s = session("t1")
        val body = c.tripToRequest(s)!!
        assertEquals("t1", body.tripId)
        assertEquals("android", body.platform)
        assertEquals(1_000.0, body.startedAt)
        assertEquals(3_000.0, body.endedAt)
        assertEquals(7, body.points.first().size, "формат сервера: [tMs, lat, lon, speed, alt, baro|null, acc]")
        assertNull(body.points.first()[5], "нет барометра — null")
        assertTrue(body.distanceKm > 0.0)
        assertEquals(40.0, body.maxSpeedKmh)
        assertTrue(body.avgSpeedKmh > 0.0)
        assertEquals("Сергач", body.stops.first().stationName)
        assertEquals(2_000.0, body.stops.first().departedAt)
        assertEquals("manual", body.trackChoices.first().source)
        assertEquals("2", body.trackChoices.first().trackLabel)
        assertEquals("3452", body.trainNumber)
        assertEquals(true, body.reversed)
    }

    @Test
    fun trip_to_request_rejects_single_point() {
        val c = TripContributor(FakeApi(), FakeTripStore(), FakeSettings())
        val one = session("t1").copy(points = listOf(TripPointSample(1_000, 56.1, 47.2)))
        assertNull(c.tripToRequest(one))
        assertNull(c.tripToRequest(session("t1", n = 0)))
    }

    // ---- Отправка и offline-накопление ----

    @Test
    fun sends_and_deletes_on_success() {
        val api = FakeApi()
        val store = FakeTripStore().apply { save(session("t1")); save(session("t2")) }
        val report = runBlocking { TripContributor(api, store, FakeSettings(), nowMs = { 5_000L }).run("Bearer x") }
        assertEquals(TripContributor.Outcome.DONE, report.outcome)
        assertEquals(2, report.sent)
        assertEquals(0, store.map.size, "отправленное удаляется")
        assertEquals(2, api.bodies.size)
    }

    @Test
    fun network_failure_keeps_sessions_for_retry() {
        val api = FakeApi(result = Result.failure(java.io.IOException("offline")))
        val store = FakeTripStore().apply { save(session("t1")) }
        val report = runBlocking { TripContributor(api, store, FakeSettings(), nowMs = { 5_000L }).run("Bearer x") }
        assertEquals(TripContributor.Outcome.RETRY_LATER, report.outcome)
        assertEquals(1, store.map.size, "offline: поездка накоплена для повторной отправки")
    }

    @Test
    fun unauthorized_keeps_sessions() {
        val api = FakeApi(result = Result.failure(AdvisorApiException(401, "login_required")))
        val store = FakeTripStore().apply { save(session("t1")) }
        val report = runBlocking { TripContributor(api, store, FakeSettings(), nowMs = { 5_000L }).run("Bearer x") }
        assertEquals(TripContributor.Outcome.UNAUTHORIZED, report.outcome)
        assertEquals(1, store.map.size, "401: поездки ждут следующего входа")
    }

    @Test
    fun permanent_client_error_deletes_session() {
        val api = FakeApi(result = Result.failure(AdvisorApiException(413, "too_many_points")))
        val store = FakeTripStore().apply { save(session("t1")) }
        val report = runBlocking { TripContributor(api, store, FakeSettings(), nowMs = { 5_000L }).run("Bearer x") }
        assertEquals(TripContributor.Outcome.DONE, report.outcome)
        assertEquals(0, store.map.size)
        assertEquals(1, report.skipped)
    }

    @Test
    fun no_consent_clears_accumulated() {
        val api = FakeApi()
        val store = FakeTripStore().apply { save(session("t1")) }
        val report = runBlocking { TripContributor(api, store, FakeSettings(on = false)).run("Bearer x") }
        assertEquals(TripContributor.Outcome.NO_CONSENT, report.outcome)
        assertEquals(0, store.map.size, "отзыв согласия: накопленное удалено, ничего не отправлено")
        assertEquals(0, api.bodies.size)
    }

    @Test
    fun old_session_expired_is_dropped() {
        val api = FakeApi()
        val store = FakeTripStore().apply { save(session("old").copy(startedAtMs = 0)) }
        val report = runBlocking {
            TripContributor(api, store, FakeSettings(), nowMs = { 10L * 24 * 3600 * 1000 }).run("Bearer x")
        }
        assertEquals(TripContributor.Outcome.DONE, report.outcome)
        assertEquals(0, store.map.size, "старше недели — удалена без отправки")
        assertEquals(0, api.bodies.size)
    }

}

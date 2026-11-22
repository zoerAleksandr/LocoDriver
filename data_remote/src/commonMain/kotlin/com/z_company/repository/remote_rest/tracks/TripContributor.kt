package com.z_company.repository.remote_rest.tracks

import com.z_company.domain.trip.TripSessionData
import com.z_company.domain.trip.TripStats
import com.z_company.domain.trip.TripStore
import com.z_company.domain.track.AltitudeContribSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Отправка поездок на сервер (POST /v1/advisor/trips; согласие №2 «Передавать обезличенные данные»).
 * Один tripId (UUID) на поездку: сервер делает upsert, повтор после сбоя идемпотентен. Сбои сети/5xx -
 * RETRY_LATER (поездки сохранены), 401 - UNAUTHORIZED (до следующего входа), отзыв согласия - накопленное
 * удалено (как у вклада высот). Файл поездки живёт не дольше недели.
 */
class TripContributor(
    private val api: AdvisorApi,
    private val store: TripStore,
    private val settings: AltitudeContribSettings,
    private val nowMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    enum class Outcome {
        /** Всё, что можно было отправить, обработано (поездки удалены). */
        DONE,

        /** Сеть, 429/5xx: повторить позже; поездки сохранены. */
        RETRY_LATER,

        /** Согласия нет (отозвано): накопленное удалено. */
        NO_CONSENT,

        /** Сессия недействительна (401): поездки сохранены до следующего входа. */
        UNAUTHORIZED,
    }

    data class Report(val outcome: Outcome, val sent: Int = 0, val skipped: Int = 0)

    suspend fun run(token: String): Report {
        return try {
            runInternal(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AdvisorApiException) {
            // Диагностика без координат: статус и код ошибки API.
            println("trip_upload: AdvisorApiException ${e.status} ${e.code.orEmpty().take(120)}")
            Report(if (e.status == 401) Outcome.UNAUTHORIZED else Outcome.RETRY_LATER)
        } catch (e: Exception) {
            // Сеть/таймаут/разбор ответа: детали наружу не отдаём, но тип сбоя виден в logcat.
            println("trip_upload: ${e::class.simpleName}: ${e.message?.take(200)}")
            Report(Outcome.RETRY_LATER)
        }
    }

    private suspend fun runInternal(token: String): Report {
        if (!settings.enabled()) {
            store.clear()
            return Report(Outcome.NO_CONSENT)
        }
        val now = nowMs()
        var sent = 0
        var skipped = 0
        for (id in store.pendingIds()) {
            val session = store.load(id)
            if (session == null || session.points.size < 2 || now - session.startedAtMs > MAX_AGE_MS) {
                store.delete(id)
                continue
            }
            if (!settings.enabled()) {
                store.clear()
                return Report(Outcome.NO_CONSENT, sent, skipped)
            }
            val body = withContext(Dispatchers.Default) { tripToRequest(session) } ?: run {
                skipped++
                store.delete(id)
                continue
            }
            try {
                val r = api.postTrip(token, body)
                if (r.accepted) {
                    sent++
                    store.delete(id)
                } else {
                    // Сервер отклонил (пусто/лимит): поездка не уйдёт, хранить бессмысленно.
                    skipped++
                    store.delete(id)
                }
            } catch (e: AdvisorApiException) {
                if (e.status == 401) return Report(Outcome.UNAUTHORIZED, sent, skipped)
                if (e.status in 400..499 && e.status != 429) {
                    // Постоянный отказ (битое тело, 413 лимит точек): не висим до недели, удаляем.
                    skipped++
                    store.delete(id)
                    continue
                }
                return Report(Outcome.RETRY_LATER, sent, skipped)
            }
        }
        return Report(Outcome.DONE, sent, skipped)
    }

    /** Поездка -> тело запроса: точки массивами [tMs, lat, lon, speed, alt, baro|null, acc], статистика из точек. */
    internal fun tripToRequest(session: TripSessionData): TripUploadRequestDto? {
        val points = session.points
        if (points.size < 2) return null
        val (distanceKm, maxSpeed) = TripStats.distanceAndMaxSpeed(points)
        val avgSpeed = TripStats.averageSpeedKmh(distanceKm, points.first().tMs, session.endedAtMs)
        return TripUploadRequestDto(
            tripId = session.id,
            platform = "android",
            startedAt = points.first().tMs.toDouble(),
            endedAt = (session.endedAtMs ?: points.last().tMs).toDouble(),
            distanceKm = distanceKm,
            maxSpeedKmh = maxSpeed,
            avgSpeedKmh = avgSpeed,
            points = points.map { p ->
                listOf(p.tMs.toDouble(), p.lat, p.lon, p.speedKmh, p.altM, p.baroM, p.accM)
            },
            stops = session.stops.map {
                TripStopRequestDto(it.stationName, it.lat, it.lon, it.arrivedAtMs.toDouble(),
                    it.departedAtMs?.toDouble())
            },
            trainNumber = session.trainNumber,
            reversed = session.reversed,
            trackChoices = session.choices.map {
                TripChoiceRequestDto(it.divergenceId, it.trackId, it.atMs.toDouble(), it.source, it.trackLabel)
            },
        )
    }

    private companion object {
        /** Как у вклада высот: неделя жизни временного файла. */
        const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
    }
}

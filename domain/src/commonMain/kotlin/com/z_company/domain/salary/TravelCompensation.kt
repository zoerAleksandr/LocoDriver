@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.z_company.domain.salary

import com.z_company.domain.brake.BrakeCategory
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.ReleaseType
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.UtilsForEntities.getWorkTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Компенсация за разъездной характер работы (РЖД, 461L), за поездку в оба конца. */
data class TravelCompensation(
    val paymentRouteId: String,
    val departureDate: LocalDate,
    val rateKopecks: Int,
    val multiplier: Int,
) {
    val money: Double get() = rateKopecks * multiplier / 100.0
}

fun calculateTravelCompensations(
    routes: List<Route>,
    timeZone: TimeZone,
    businessTripDates: Set<LocalDate>,
    completedBy: Long? = null,
): List<TravelCompensation> {
    val shifts = routes.asSequence()
        .filter { !it.basicData.isDeleted }
        .distinctBy { it.basicData.id }
        .mapNotNull { route ->
            val start = route.basicData.timeStartWork ?: return@mapNotNull null
            Shift(route, start)
        }
        .sortedWith(compareBy<Shift> { it.start }.thenByDescending { it.route.basicData.updatedAt })
        .distinctBy { it.start }
        .toList()
    return buildList {
        var index = 0
        while (index < shifts.size) {
            val first = shifts[index]
            val trip = mutableListOf(first)
            index++
            while (index < shifts.size && trip.last().restAtTurnaround &&
                trip.last().canFollowWith(shifts[index])
            ) {
                trip += shifts[index++]
            }
            if (trip.size == 1 && !first.isRoundTrip && !first.restAtTurnaround &&
                index < shifts.size && first.isReversedBy(shifts[index], timeZone)
            ) {
                trip += shifts[index++]
            }
            if (trip.last().restAtTurnaround || (trip.size == 1 && !first.isRoundTrip)) continue

            val last = trip.last()
            val finish = last.end ?: last.recordedArrivalTo(first) ?: continue
            if (completedBy != null && finish > completedBy) continue
            val workTimes = trip.dropLast(1).mapNotNull { it.workTime }
            if (workTimes.size != trip.size - 1) continue
            val finalWorkTime = last.workTime ?: last.route.copy(
                basicData = last.route.basicData.copy(timeEndWork = finish),
            ).getWorkTime() ?: continue
            val duration = workTimes.sum() + finalWorkTime
            if (duration < 7 * MILLIS_PER_HOUR) continue

            val trains = trip.flatMap { it.route.trains }
            if (trains.none { isEligibleTrain(it.number) }) continue
            val date = first.start.localDate(timeZone)
            val rate = rateKopecks(date) ?: continue
            val lastDate = (finish - 1).localDate(timeZone)
            if (businessTripDates.any { it in date..lastDate }) continue

            // Обратное направление того же участка не добавляет новый участок.
            val sections = trains.mapNotNull { train ->
                val phase = train.servicePhase ?: return@mapNotNull null
                val from = phase.departureStation.stationKey() ?: return@mapNotNull null
                val to = phase.arrivalStation.stationKey() ?: return@mapNotNull null
                if (from != to) listOf(from, to).sorted() else null
            }.distinct()
            val doubled = trip.count { it.restAtTurnaround } >= 2 &&
                duration >= 12 * MILLIS_PER_HOUR && sections.size >= 3
            val paymentShift = if (first.restAtTurnaround) trip[1] else first
            add(TravelCompensation(paymentShift.route.basicData.id, date, rate, if (doubled) 2 else 1))
        }
    }
}

fun List<MonthOfYear>.travelBusinessTripDates(): Set<LocalDate> = flatMap { month ->
    month.days.mapNotNull { day ->
        if (day.isReleaseDay && day.releaseType == ReleaseType.BusinessTrip) {
            runCatching { LocalDate(month.year, month.month + 1, day.dayOfMonth) }.getOrNull()
        } else null
    }
}.toSet()

private const val MILLIS_PER_HOUR = 3_600_000L

// П. 15 положения № 2343р: компенсация индексируется вместе с зарплатой.
private val rates = listOf(
    LocalDate(2026, 12, 30) to 37_124,
    LocalDate(2026, 10, 1) to 35_454,
    LocalDate(2025, 12, 30) to 34_759,
)

private fun rateKopecks(date: LocalDate): Int? = rates.firstOrNull { date >= it.first }?.second

// Нумерация РЖД № 859р. Вывозные/передаточные, резерв, хозяйственные и
// поезда без пассажиров сами по себе не дают основания для 461L.
private fun isEligibleTrain(rawNumber: String?): Boolean = when (BrakeCategory.parseTrainNumber(rawNumber)) {
    in 1..298, in 301..788, in 801..898, in 921..970,
    in 1001..1998, in 2001..3468, in 3471..3498, in 6001..7598, in 9201..9988 -> true
    else -> false
}

private fun Long.localDate(zone: TimeZone): LocalDate =
    Instant.fromEpochMilliseconds(this).toLocalDateTime(zone).date

private fun String?.stationKey(): String? = this?.trim()?.lowercase()?.takeIf(String::isNotEmpty)

private data class Movement(val from: String, val to: String, val start: Long?, val arrival: Long?)

private class Shift(val route: Route, val start: Long) {
    val end = route.basicData.timeEndWork?.takeIf { it > start }
    val workTime = end?.let { route.getWorkTime()?.takeIf { time -> time > 0L } }
    val restAtTurnaround = route.basicData.restPointOfTurnover
    private val movements = buildList {
        for (train in route.trains) {
            val from = train.stations.firstOrNull { it.stationName.stationKey() != null }
            val to = train.stations.lastOrNull { it.stationName.stationKey() != null }
            val startStation = from?.stationName.stationKey() ?: train.servicePhase?.departureStation.stationKey()
            val endStation = to?.stationName.stationKey() ?: train.servicePhase?.arrivalStation.stationKey()
            if (startStation != null && endStation != null && startStation != endStation) {
                add(Movement(startStation, endStation, from?.timeDeparture ?: from?.timeArrival, to?.timeArrival))
            }
        }
        for (passenger in route.passengers) {
            val from = passenger.stationDeparture.stationKey() ?: continue
            val to = passenger.stationArrival.stationKey() ?: continue
            if (from != to) add(Movement(from, to, passenger.timeDeparture, passenger.timeArrival))
        }
    }.sortedWith(compareBy(nullsLast()) { it.start })

    private val from get() = movements.firstOrNull()?.from
    private val to get() = movements.lastOrNull()?.to

    val isRoundTrip: Boolean
        get() = movements.size >= 2 && from == to &&
            movements.zipWithNext().all { (out, back) -> out.to == back.from }

    fun canFollowWith(next: Shift): Boolean = end?.let { next.start >= it } ?: false

    fun recordedArrivalTo(outbound: Shift): Long? {
        if (route.basicData.timeEndWork != null || to == null || to != outbound.from) return null
        return movements.lastOrNull()?.arrival?.takeIf { it > start }
    }

    fun isReversedBy(next: Shift, zone: TimeZone): Boolean {
        val finish = end ?: return false
        // Без отметки отдыха соседние плечи связываем только при обратном маршруте
        // в день сдачи или на следующий день. Более дальняя связь неоднозначна.
        return !next.restAtTurnaround && !next.isRoundTrip &&
            from != null && to != null && from == next.to && to == next.from && canFollowWith(next) &&
            next.start.localDate(zone).toEpochDays() - finish.localDate(zone).toEpochDays() <= 1 &&
            movements.zipWithNext().all { (out, back) -> out.to == back.from } &&
            next.movements.zipWithNext().all { (out, back) -> out.to == back.from }
    }
}

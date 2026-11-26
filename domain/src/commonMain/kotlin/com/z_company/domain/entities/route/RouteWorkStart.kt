package com.z_company.domain.entities.route

/** Явка по обороту появляется только после задания прибытия пассажиром. */
val Route.turnaroundWorkStart: Long?
    get() = passengers.firstOrNull { it.isWorkStartByArrival && it.timeArrival != null }
        ?.workStartTime

/** Для старых облачных маршрутов без сохранённой явки берём первое отправление до оборота. */
val Route.actualWorkStart: Long?
    get() {
        val arrival = passengers.firstNotNullOfOrNull { passenger ->
            passenger.timeArrival.takeIf { passenger.isWorkStartByArrival }
        } ?: return basicData.timeStartWork
        return basicData.timeStartWorkBeforeArrival
            ?: passengers.mapNotNull { passenger ->
                passenger.timeDeparture?.takeIf {
                    it < arrival &&
                        (basicData.timeEndWork?.let { end -> it < end } ?: true)
                }
            }.minOrNull()
            ?: basicData.timeStartWork
    }

@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.z_company.domain.util_for_entities_test

import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.route.BasicData
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.UtilsForEntities.getNightTime
import com.z_company.domain.entities.route.UtilsForEntities.getShiftNightTime
import com.z_company.domain.entities.setting.NightTime
import com.z_company.domain.entities.setting.UserSettings
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeZoneNightTimeTest {
    private val moscow = TimeZone.of("GMT+3")

    private val route = Route(
        basicData = BasicData(
            timeStartWork = LocalDateTime(2026, 12, 12, 9, 25).toInstant(moscow).toEpochMilliseconds(),
            timeEndWork = LocalDateTime(2026, 12, 12, 15, 5).toInstant(moscow).toEpochMilliseconds(),
        ),
    )
    private val yakutsk = UserSettings(
        timeZone = 6 * 3_600_000L,
        selectMonthOfYear = MonthOfYear(year = 2026, month = 11),
    )

    @Test
    fun moscowRouteOverlapsLocalNightStartingAtEighteen() = runTest {
        assertNightHours(NightTime(startNightHour = 18, endNightHour = 23), (3 * 60 + 5) * 60_000L)
    }

    @Test
    fun sameRouteEndsBeforeLocalNightStartingAtTwentyTwo() = runTest {
        assertNightHours(NightTime(), 0L)
    }

    private suspend fun assertNightHours(window: NightTime, expectedMillis: Long) {
        assertEquals(expectedMillis, route.getShiftNightTime(
            window.startNightHour, window.startNightMinute,
            window.endNightHour, window.endNightMinute, yakutsk.timeZone,
        ))
        assertEquals(expectedMillis, listOf(route).getNightTime(yakutsk.copy(nightTime = window)))
    }
}

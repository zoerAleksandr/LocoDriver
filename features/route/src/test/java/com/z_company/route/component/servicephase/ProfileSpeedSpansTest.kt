package com.z_company.route.component.servicephase

import com.z_company.domain.track.PermanentSpeedCategory
import com.z_company.domain.track.PermanentSpeedRange
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileSpeedSpansTest {
    @Test
    fun mergesOnlyTouchingRangesWithTheSameSpeedForTheSelectedCategory() {
        val ranges = listOf(
            PermanentSpeedRange("1", 0.0, 2.0, freight = 80, passenger = 100),
            PermanentSpeedRange("1", 2.0, 3.0, freight = 80, passenger = 90),
            PermanentSpeedRange("1", 4.0, 5.0, freight = 80, passenger = 90),
            PermanentSpeedRange("1", 5.0, 6.0, freight = 60, passenger = 90),
        )

        assertEquals(
            listOf(ProfileSpeedSpan(0.0, 3.0, 80), ProfileSpeedSpan(4.0, 5.0, 80), ProfileSpeedSpan(5.0, 6.0, 60)),
            profileSpeedSpans(ranges, PermanentSpeedCategory.FREIGHT),
        )
        assertEquals(
            listOf(ProfileSpeedSpan(0.0, 2.0, 100), ProfileSpeedSpan(2.0, 3.0, 90), ProfileSpeedSpan(4.0, 6.0, 90)),
            profileSpeedSpans(ranges, PermanentSpeedCategory.PASSENGER),
        )
    }
}

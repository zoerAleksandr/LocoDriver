package com.z_company.domain.use_cases

import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.BasicData
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.setting.UserSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PermanentLocoTest {
    private fun settings(
        series: String? = null,
        number: String? = null,
        defaultType: LocoType = LocoType.ELECTRIC,
        coefficient: Double = 0.83,
    ) = UserSettings(
        permanentLocoSeries = series,
        permanentLocoNumber = number,
        defaultLocoType = defaultType,
        lastEnteredDieselCoefficient = coefficient,
    )

    @Test
    fun noPermanentLocoKeepsRoute() {
        val route = Route(basicData = BasicData(id = "b1"))
        assertSame(route, PermanentLocoUseCase.withPermanentLoco(route, settings(), null))
        assertSame(route, PermanentLocoUseCase.withPermanentLoco(route, settings(series = "  "), null))
    }

    @Test
    fun addsLocoToNewRoute() {
        val route = Route(basicData = BasicData(id = "b1"))
        val result = PermanentLocoUseCase.withPermanentLoco(
            route,
            settings(series = "2ТЭ10У", number = "0123"),
            null,
        )
        val loco = result.locomotives.single()
        assertEquals("b1", loco.basicId)
        assertEquals("2ТЭ10У", loco.series)
        assertEquals("0123", loco.number)
    }

    @Test
    fun doesNotTouchRouteWithLocomotives() {
        val existing = Locomotive(basicId = "b1", series = "ВЛ10")
        val route = Route(basicData = BasicData(id = "b1"), locomotives = mutableListOf(existing))
        assertSame(
            route,
            PermanentLocoUseCase.withPermanentLoco(route, settings(series = "2ТЭ10У", number = "0123"), null),
        )
    }

    @Test
    fun referenceGivesTypeAndSectionCount() {
        val reference = LocomotiveSeries(
            seriesId = "s1",
            name = "2ТЭ10У",
            type = LocoType.DIESEL,
            sectionCount = 2,
        )
        val result = PermanentLocoUseCase.withPermanentLoco(
            Route(basicData = BasicData(id = "b1")),
            settings(series = "2тэ10у", number = "07", defaultType = LocoType.ELECTRIC),
            reference,
        )
        val loco = result.locomotives.single()
        assertEquals(LocoType.DIESEL, loco.type)
        // Секции основной тяги — по числу из справочника, хвостовая — одна.
        assertEquals(2, loco.dieselSectionList.size)
        assertEquals(1, loco.electricSectionList.size)
    }

    @Test
    fun withoutReferenceUsesFirstDigitAndDefaultType() {
        val result = PermanentLocoUseCase.withPermanentLoco(
            Route(basicData = BasicData(id = "b1")),
            settings(series = "3ЭС6", number = null, defaultType = LocoType.ELECTRIC),
            null,
        )
        val loco = result.locomotives.single()
        assertEquals(LocoType.ELECTRIC, loco.type)
        assertEquals(3, loco.electricSectionList.size)
        assertEquals(1, loco.dieselSectionList.size)
        assertEquals(null, loco.number)
    }

    @Test
    fun dieselSectionsGetLastCoefficient() {
        val reference = LocomotiveSeries(
            seriesId = "s1",
            name = "ТЭМ2",
            type = LocoType.DIESEL,
            sectionCount = 1,
        )
        val result = PermanentLocoUseCase.withPermanentLoco(
            Route(basicData = BasicData(id = "b1")),
            settings(series = "ТЭМ2", coefficient = 0.91),
            reference,
        )
        val loco = result.locomotives.single()
        assertEquals(0.91, loco.dieselSectionList.single().coefficient)
    }

    @Test
    fun isPermanentComparesSeriesCaseInsensitiveAndNumberExact() {
        val s = settings(series = "2ТЭ10У", number = "0123")
        assertTrue(PermanentLocoUseCase.isPermanent(s, "2тэ10у", "0123"))
        assertEquals(false, PermanentLocoUseCase.isPermanent(s, "2ТЭ10У", "123"))
        assertEquals(false, PermanentLocoUseCase.isPermanent(s, "ВЛ10", "0123"))
        assertEquals(false, PermanentLocoUseCase.isPermanent(settings(), "2ТЭ10У", "0123"))
    }
}

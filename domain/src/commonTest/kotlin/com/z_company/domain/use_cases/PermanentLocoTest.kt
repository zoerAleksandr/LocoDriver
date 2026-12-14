package com.z_company.domain.use_cases

import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.BasicData
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.entities.setting.selectLoco
import com.z_company.domain.entities.setting.updateSelected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PermanentLocoTest {
    private fun settings(
        vararg locos: PermanentLoco,
        defaultType: LocoType = LocoType.ELECTRIC,
        coefficient: Double = 0.83,
    ) = UserSettings(
        permanentLocos = locos.toList(),
        defaultLocoType = defaultType,
        lastEnteredDieselCoefficient = coefficient,
    )

    private fun selected(series: String, number: String? = null) =
        PermanentLoco(series = series, number = number, selected = true)

    @Test
    fun noSelectedPermanentLocoKeepsRoute() {
        val route = Route(basicData = BasicData(id = "b1"))
        assertSame(route, PermanentLocoUseCase.withPermanentLoco(route, settings(), null))
        // Есть элементы, но ни один не выбран — подстановки нет.
        assertSame(
            route,
            PermanentLocoUseCase.withPermanentLoco(
                route,
                settings(
                    PermanentLoco(series = "2ТЭ10У", number = "0123", selected = false),
                ),
                null,
            ),
        )
    }

    @Test
    fun addsSelectedLocoToNewRoute() {
        val route = Route(basicData = BasicData(id = "b1"))
        val result = PermanentLocoUseCase.withPermanentLoco(
            route,
            settings(
                PermanentLoco(series = "ВЛ80", selected = false),
                selected("2ТЭ10У", "0123"),
            ),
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
            PermanentLocoUseCase.withPermanentLoco(route, settings(selected("2ТЭ10У", "0123")), null),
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
            settings(selected("2тэ10у", "07"), defaultType = LocoType.ELECTRIC),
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
            settings(selected("3ЭС6"), defaultType = LocoType.ELECTRIC),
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
            settings(selected("ТЭМ2"), coefficient = 0.91),
            reference,
        )
        val loco = result.locomotives.single()
        assertEquals(0.91, loco.dieselSectionList.single().coefficient)
    }

    @Test
    fun isPermanentComparesOnlySelected() {
        val s = settings(
            PermanentLoco(series = "ВЛ80", number = "777", selected = false),
            selected("2ТЭ10У", "0123"),
        )
        assertTrue(PermanentLocoUseCase.isPermanent(s, "2тэ10у", "0123"))
        assertEquals(false, PermanentLocoUseCase.isPermanent(s, "2ТЭ10У", "123"))
        assertEquals(false, PermanentLocoUseCase.isPermanent(s, "ВЛ80", "777"))
        assertEquals(false, PermanentLocoUseCase.isPermanent(s, "ВЛ10", "0123"))
        assertEquals(false, PermanentLocoUseCase.isPermanent(settings(), "2ТЭ10У", "0123"))
    }

    // ── Список постоянных: selectLoco / updateSelected ─────────────────────

    @Test
    fun selectLocoPicksExistingInPlace() {
        val list = listOf(
            PermanentLoco(series = "ВЛ80"),
            selected("2ТЭ10У", "0123"),
        )
        val result = list.selectLoco("вл80", null)
        assertEquals(2, result.size)
        assertTrue(result[0].selected)
        assertEquals(false, result[1].selected)
        assertEquals("ВЛ80", result[0].series)
    }

    @Test
    fun selectLocoAppendsNewAndTrimsNumber() {
        val result = listOf(selected("2ТЭ10У")).selectLoco("ТЭМ2", "  18  ")
        assertEquals(2, result.size)
        assertEquals("ТЭМ2", result[1].series)
        assertEquals("18", result[1].number)
        assertTrue(result[1].selected)
        assertEquals(false, result[0].selected)
    }

    @Test
    fun updateSelectedReplacesInPlaceAndDropsDuplicate() {
        val list = listOf(
            PermanentLoco(series = "ТЭМ2", number = "18"),
            selected("2ТЭ10У", "0123"),
        )
        val result = list.updateSelected("ТЭМ2", "18")
        assertEquals(1, result.size)
        assertEquals("ТЭМ2", result[0].series)
        assertTrue(result[0].selected)
    }

    @Test
    fun updateSelectedAppendsWhenNothingSelected() {
        val list = listOf(PermanentLoco(series = "ВЛ80"))
        val result = list.updateSelected(" 2ТЭ10У ", "")
        assertEquals(2, result.size)
        assertEquals("2ТЭ10У", result[1].series)
        assertEquals(null, result[1].number)
        assertTrue(result[1].selected)
    }
}

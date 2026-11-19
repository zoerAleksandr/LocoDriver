package com.z_company.domain.loco

import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.route.SectionDiesel
import com.z_company.domain.entities.route.SectionElectric
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocoSeriesLengthTest {

    private fun loco(series: String?, electric: Int = 0, diesel: Int = 0) = Locomotive(
        basicId = "b",
        series = series,
        type = if (diesel > 0) LocoType.DIESEL else LocoType.ELECTRIC,
        electricSectionList = MutableList(electric) { SectionElectric() },
        dieselSectionList = MutableList(diesel) { SectionDiesel() },
    )

    private fun series(name: String, lengthM: Int?, sectionCount: Int?) = LocomotiveSeries(
        name = name, type = LocoType.ELECTRIC, lengthM = lengthM, sectionCount = sectionCount,
    )

    @Test
    fun lengthFromUserRecord() {
        assertEquals(34, LocoSeriesLength.lengthM(loco("2ЭС6", electric = 2), series("2ЭС6", 34, 2)))
    }

    @Test
    fun lengthScalesByRouteSections() {
        // В маршруте 3 секции двухсекционной серии: длина пересчитывается пропорционально.
        assertEquals(51, LocoSeriesLength.lengthM(loco("2ЭС6", electric = 3), series("2ЭС6", 34, 2)))
        // Одна секция двухсекционной серии (перегон одиночкой).
        assertEquals(17, LocoSeriesLength.lengthM(loco("2ЭС6", electric = 1), series("2ЭС6", 34, 2)))
    }

    @Test
    fun trailingSectionOfOtherTypeIsIgnored() {
        // Форма локомотива сохраняет электровозу хвостовую дизельную секцию (коэффициент по умолчанию):
        // она не должна менять число секций - считаем секции основного вида тяги.
        val loco = Locomotive(
            basicId = "b",
            series = "2ЭС6",
            type = LocoType.ELECTRIC,
            electricSectionList = MutableList(2) { SectionElectric() },
            dieselSectionList = MutableList(1) { SectionDiesel() },
        )
        assertEquals(34, LocoSeriesLength.lengthM(loco, series("2ЭС6", 34, 2)))
    }

    @Test
    fun lengthFromCatalogWithoutRecord() {
        // Записи справочника нет - длина берётся из каталога заводских спецификаций.
        assertEquals(33, LocoSeriesLength.lengthM(loco("ВЛ80К"), null))
        assertNull(LocoSeriesLength.lengthM(loco("Что-тоНеизвестное"), null))
    }

    @Test
    fun userRecordOverridesCatalog() {
        assertEquals(40, LocoSeriesLength.lengthM(loco("ВЛ80К", electric = 2), series("ВЛ80К", 40, 2)))
    }

    @Test
    fun emptySectionsUseBaseLength() {
        // Секции в маршруте не заполнены - длина серии целиком.
        assertEquals(34, LocoSeriesLength.lengthM(loco("2ЭС6"), series("2ЭС6", 34, 2)))
    }

    @Test
    fun blankSeriesHasNoLength() {
        // Пустая серия в маршруте: длину приписать нельзя, даже если запись с длиной формально есть.
        assertNull(LocoSeriesLength.totalLengthM(listOf(loco("  ", electric = 2)), listOf(series("", 34, 2))))
    }

    @Test
    fun totalIsEmptyWithoutLocos() {
        assertNull(LocoSeriesLength.totalLengthM(emptyList(), listOf(series("2ЭС6", 34, 2))))
    }

    @Test
    fun totalSumsKnownAndSkipsUnknown() {
        val dir = listOf(series("2ЭС6", 34, 2), series("ВЛ80К", 33, 2))
        assertEquals(34, LocoSeriesLength.totalLengthM(listOf(loco("2ЭС6", electric = 2)), dir))
        // ВЛ80К без записи - длина из каталога.
        assertEquals(33, LocoSeriesLength.totalLengthM(listOf(loco("ВЛ80К", electric = 2)), dir))
        // Один известен, второй нет (ни в справочнике, ни в каталоге): учитывается известный.
        assertEquals(34, LocoSeriesLength.totalLengthM(listOf(loco("2ЭС6", electric = 2), loco("Самоделка", electric = 1)), dir))
        assertNull(LocoSeriesLength.totalLengthM(listOf(loco("Неизвестная", electric = 2)), dir))
    }

    @Test
    fun matchIsCaseAndSpaceInsensitive() {
        val dir = listOf(series("2ЭС6", 34, 2))
        assertEquals(34, LocoSeriesLength.totalLengthM(listOf(loco(" 2эс6 ", electric = 2)), dir))
    }

    @Test
    fun lengthPrefilledFromCatalog() {
        val blank = LocomotiveSeries(name = "ТЭП70", type = LocoType.DIESEL)
        assertTrue(LocoSeriesDefaults.needsLength(blank))
        val filled = with(LocoSeriesDefaults) { blank.withDefaults() }
        assertEquals(22, filled.lengthM)
        assertFalse(LocoSeriesDefaults.needsLength(filled))
    }
}

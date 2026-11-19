package com.z_company.domain.loco

import com.z_company.domain.brake.BrakeLocoCatalog
import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.route.LocoType
import kotlin.math.roundToInt

/**
 * Длина локомотива маршрута для линии поезда на профиле пути. Источник длины - серия локомотива
 * (запись справочника пользователя, иначе каталог заводских спецификаций). Длина локомотива хранится
 * целиком (все секции, по осям автосцепок), поэтому для локомотива маршрута она масштабируется
 * пропорционально числу секций: у трёхсекционного 3ТЭ10М в маршруте секций больше, чем у 2ТЭ10В.
 */
object LocoSeriesLength {

    /**
     * Секции локомотива маршрута: секции основного вида тяги ([Locomotive.type]). Секция другого вида
     * не считается: форма локомотива сохраняет электровозу хвостовую дизельную секцию с коэффициентом
     * по умолчанию (и наоборот), и она не должна менять число секций.
     */
    fun sectionCount(loco: Locomotive): Int {
        val primary = if (loco.type == LocoType.DIESEL) loco.dieselSectionList.size else loco.electricSectionList.size
        if (primary > 0) return primary
        return loco.electricSectionList.size + loco.dieselSectionList.size
    }

    /**
     * Длина локомотива маршрута, м; null - у серии нет длины ни в справочнике, ни в каталоге.
     * Число секций в маршруте отличается от типового - длина пересчитывается пропорционально.
     */
    fun lengthM(loco: Locomotive, series: LocomotiveSeries?): Int? {
        val catalog = BrakeLocoCatalog.find(loco.series)
        val base = series?.lengthM ?: catalog?.lengthM ?: return null
        val inRoute = sectionCount(loco)
        val inSeries = series?.sectionCount ?: LocoSeriesDefaults.sectionCountFor(loco.series)
        if (inRoute <= 0 || inSeries <= 0 || inRoute == inSeries) return base
        return (base.toDouble() * inRoute / inSeries).roundToInt().coerceAtLeast(1)
    }

    /**
     * Суммарная длина всех локомотивов маршрута, м; null - локомотивов в маршруте нет или ни про
     * одну серию нет данных о длине. Пустая серия считается «данных нет»: приписать ей длину нельзя.
     */
    fun totalLengthM(locomotives: List<Locomotive>, directory: List<LocomotiveSeries>): Int? {
        if (locomotives.isEmpty()) return null
        val byName = directory.associateBy { it.name.trim().lowercase() }
        var total = 0
        var known = false
        for (loco in locomotives) {
            val series = loco.series?.trim()?.takeIf { it.isNotEmpty() }?.let { byName[it.lowercase()] }
            val m = lengthM(loco, series) ?: continue
            total += m
            known = true
        }
        return total.takeIf { known }
    }
}

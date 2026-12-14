package com.z_company.domain.use_cases

import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.SectionDiesel
import com.z_company.domain.entities.route.SectionElectric
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.repositories.SettingsRepository

/**
 * «Постоянный локомотив» (список в UserSettings.permanentLocos, редактирование —
 * блок в справочнике серий и звезда в форме локомотива): выбранный элемент
 * подставляется в новые маршруты по образцу [PartnerUseCase.withPermanentPartner].
 */
class PermanentLocoUseCase(
    private val settingsRepository: SettingsRepository,
    private val locomotiveSeriesRepository: LocomotiveSeriesRepository,
) {
    /** Новый маршрут (форма, календарь, «Заполнить месяц», копия): добавляет
     *  локомотив из выбранного постоянного, если он задан и в маршруте ещё нет
     *  локомотивов. */
    fun withPermanentLoco(route: Route): Route {
        val settings = settingsRepository.getUserSettings()
        val selected = settings.selectedPermanentLoco ?: return route
        val reference = locomotiveSeriesRepository.getAll()
            .find { it.name.equals(selected.series.trim(), ignoreCase = true) }
        return withPermanentLoco(route, settings, reference)
    }

    companion object {
        fun withPermanentLoco(
            route: Route,
            settings: UserSettings?,
            reference: LocomotiveSeries?,
        ): Route {
            val s = settings ?: return route
            val selected = s.selectedPermanentLoco ?: return route
            val series = selected.series.trim()
            if (series.isEmpty()) return route
            // Копия/импорт с уже заполненным локомотивом не трогаем.
            if (route.locomotives.isNotEmpty()) return route
            // Вид тяги и число секций — из справочника, как при выборе серии
            // в форме локомотива; нет записи — дефолт настроек и правило
            // первой цифры названия.
            val type = reference?.type ?: s.defaultLocoType ?: LocoType.ELECTRIC
            val count = (reference?.sectionCount
                ?: LocoSeriesDefaults.sectionCountFor(series)).coerceIn(1, 9)
            val coefficient = s.lastEnteredDieselCoefficient
            // Секции второго вида тяги — одна пустая, как в форме нового
            // локомотива (хвостовая секция электровоза и наоборот).
            val loco = Locomotive(
                basicId = route.basicData.id,
                series = series,
                number = selected.number?.trim().orEmpty().ifEmpty { null },
                type = type,
                electricSectionList = when (type) {
                    LocoType.ELECTRIC -> (1..count).map { SectionElectric() }
                    LocoType.DIESEL -> listOf(SectionElectric())
                }.toMutableList(),
                dieselSectionList = when (type) {
                    LocoType.DIESEL -> (1..count).map { SectionDiesel(coefficient = coefficient) }
                    LocoType.ELECTRIC -> listOf(SectionDiesel(coefficient = coefficient))
                }.toMutableList(),
            )
            return route.copy(locomotives = (route.locomotives + loco).toMutableList())
        }

        /** Этот локомотив — выбранный постоянный (серия/номер совпадают). */
        fun isPermanent(settings: UserSettings?, series: String?, number: String?): Boolean {
            val selected = settings?.selectedPermanentLoco ?: return false
            return selected.sameLoco(series, number)
        }
    }
}

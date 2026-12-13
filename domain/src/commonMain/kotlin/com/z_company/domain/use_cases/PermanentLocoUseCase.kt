package com.z_company.domain.use_cases

import com.z_company.domain.brake.LocoSeriesDefaults
import com.z_company.domain.entities.norma_time.LocomotiveSeries
import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.entities.route.LocoType
import com.z_company.domain.entities.route.Route
import com.z_company.domain.entities.route.SectionDiesel
import com.z_company.domain.entities.route.SectionElectric
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.repositories.SettingsRepository

/**
 * «Постоянный локомотив» (Настройки хранятся в [UserSettings], тумблер — в форме
 * локомотива): серия и номер подставляются в новые маршруты по образцу
 * [PartnerUseCase.withPermanentPartner].
 */
class PermanentLocoUseCase(
    private val settingsRepository: SettingsRepository,
    private val locomotiveSeriesRepository: LocomotiveSeriesRepository,
) {
    /** Новый маршрут (форма, календарь, «Заполнить месяц», копия): добавляет
     *  локомотив из настройки, если она задана и в маршруте ещё нет локомотивов. */
    fun withPermanentLoco(route: Route): Route {
        val settings = settingsRepository.getUserSettings()
        val series = settings.permanentLocoSeries?.trim().orEmpty()
        if (series.isEmpty()) return route
        val reference = locomotiveSeriesRepository.getAll()
            .find { it.name.equals(series, ignoreCase = true) }
        return withPermanentLoco(route, settings, reference)
    }

    companion object {
        fun withPermanentLoco(
            route: Route,
            settings: UserSettings?,
            reference: LocomotiveSeries?,
        ): Route {
            val series = settings?.permanentLocoSeries?.trim().orEmpty()
            if (series.isEmpty()) return route
            // Копия/импорт с уже заполненным локомотивом не трогаем.
            if (route.locomotives.isNotEmpty()) return route
            // Вид тяги и число секций — из справочника, как при выборе серии
            // в форме локомотива; нет записи — дефолт настроек и правило
            // первой цифры названия.
            val type = reference?.type ?: settings?.defaultLocoType ?: LocoType.ELECTRIC
            val count = (reference?.sectionCount
                ?: LocoSeriesDefaults.sectionCountFor(series)).coerceIn(1, 9)
            val coefficient = settings?.lastEnteredDieselCoefficient
            // Секции второго вида тяги — одна пустая, как в форме нового
            // локомотива (хвостовая секция электровоза и наоборот).
            val loco = Locomotive(
                basicId = route.basicData.id,
                series = series,
                number = settings?.permanentLocoNumber?.trim().orEmpty().ifEmpty { null },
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

        /** Этот локомотив — постоянный (серия/номер совпадают с настройкой). */
        fun isPermanent(settings: UserSettings?, series: String?, number: String?): Boolean {
            val current = settings ?: return false
            val stored = current.permanentLocoSeries?.trim().orEmpty()
            if (stored.isEmpty()) return false
            if (!series.equals(stored, ignoreCase = true)) return false
            val storedNumber = current.permanentLocoNumber?.trim().orEmpty()
            return number?.trim().orEmpty() == storedNumber
        }
    }
}

package com.z_company.repository.remote_rest

import com.z_company.core.ResultState
import com.z_company.core.sendToSentry
import com.z_company.domain.entities.ProductionCalendarDay
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.use_cases.CalendarUseCase
import com.z_company.domain.use_cases.ProductionCalendarUseCase
import com.z_company.domain.util.daysInMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate

/** В декабре подготавливает также следующий год, в том числе из сохранённых дней. */
suspend fun SettingManager.refreshProductionCalendar(
    calendar: CalendarUseCase,
    productionCalendar: ProductionCalendarUseCase,
    settings: UserSettings,
    today: LocalDate,
    refreshExisting: Boolean = false,
) {
    val country = settings.country.ifBlank { "RU" }
    val years = listOfNotNull(
        today.year,
        productionCalendar.nextYearToFetchIfDecember(today.monthNumber, today.year),
    )
    val localMonths = if (refreshExisting) emptyList() else calendar.loadMonthOfYearList()
    for (year in years) {
        try {
            val hasCachedDays = !productionCalendar.needsFetch(country, year)
            val hasLocalMonths = (0..11).all { month ->
                localMonths.any { it.year == year && it.month == month && it.days.size == daysInMonth(year, month) }
            }
            if (!refreshExisting && hasCachedDays && hasLocalMonths) continue

            val cached = if (!refreshExisting && hasCachedDays) {
                (0..11).flatMap { month -> productionCalendar.getByYearMonth(country, year, month) }
                    .takeIf { it.isCompleteYear(year) }
            } else {
                null
            }
            val days = cached ?: run {
                val loaded = getProductionCalendarFromRemote(country, year).first { it !is ResultState.Loading }
                (loaded as? ResultState.Success)?.data?.takeIf { it.isCompleteYear(year) }
            } ?: continue

            val applied = calendar.applyProductionCalendar(days).first { it !is ResultState.Loading }
            if (applied !is ResultState.Success) continue
            calendar.applyRegionalHolidays(settings.region, year, preferCached = cached != null)
                .first { it !is ResultState.Loading }
            if (cached == null) productionCalendar.saveCalendar(days).first { it !is ResultState.Loading }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.sendToSentry("ProductionCalendarRefresh", "refreshProductionCalendar")
        }
    }
}

private fun List<ProductionCalendarDay>.isCompleteYear(year: Int): Boolean {
    val byMonth = groupBy { it.month }
    return all { it.year == year } && byMonth.size == 12 && (0..11).all { month ->
        byMonth[month]?.map { it.dayOfMonth }?.toSet() == (1..daysInMonth(year, month)).toSet()
    }
}

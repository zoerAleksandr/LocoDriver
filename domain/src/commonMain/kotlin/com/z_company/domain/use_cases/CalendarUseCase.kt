package com.z_company.domain.use_cases

import com.z_company.core.ResultState
import com.z_company.core.ResultState.Companion.flowRequest
import com.z_company.domain.entities.Day
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.ProductionCalendarDay
import com.z_company.domain.entities.TagForDay
import com.z_company.domain.entities.calendar.RegionalHoliday
import com.z_company.domain.repositories.CalendarRepositories
import com.z_company.domain.repositories.RegionalHolidaysRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class CalendarUseCase(
    private val repositories: CalendarRepositories,
    private val regionalHolidaysRepository: RegionalHolidaysRepository? = null,
) {
    fun loadFlowMonthOfYearListState(): Flow<List<MonthOfYear>> {
        return repositories.getFlowMonthOfYearListState()
    }

    fun loadMonthOfYearList(): List<MonthOfYear> = repositories.getMonthOfYearList()

    /* For save Calendar in local storage after loading */
    fun saveCalendar(calendar: List<MonthOfYear>): Flow<ResultState<Unit>> {
        return repositories.saveCalendar(calendar)
    }

    fun clearCalendar(): Flow<ResultState<Unit>> {
        return repositories.clearCalendar()
    }

    fun updateMonthOfYear(monthOfYear: MonthOfYear): Flow<ResultState<Unit>> {
        return repositories.updateMonthOfYear(monthOfYear)
    }

    suspend fun loadMonthOfYearById(monthOfYearId: String): MonthOfYear {
        return repositories.getMonthOfYearById(monthOfYearId)
    }

    /**
     * Применяет данные производственного календаря к MonthOfYear.
     * Для каждого месяца обновляет теги дней. Создаёт MonthOfYear если не существует.
     */
    fun applyProductionCalendar(days: List<ProductionCalendarDay>): Flow<ResultState<Unit>> = flowRequest {
        val byMonth = days.groupBy { it.year to it.month }
        val allMonths = repositories.getMonthOfYearList()
        val monthMap = allMonths.groupBy { it.year to it.month }

        byMonth.forEach { (yearMonth, calDays) ->
            val (year, month) = yearMonth
            val tagByDay = calDays.associateBy { it.dayOfMonth }
            val months = monthMap[yearMonth] ?: listOf(MonthOfYear(year = year, month = month))
            months.forEach { existing ->
                val existingDays = existing.days.associateBy { it.dayOfMonth }
                val updatedDays = (existingDays.keys + tagByDay.keys).sorted().map { dayNumber ->
                    val day = existingDays[dayNumber]
                    val tag = tagByDay[dayNumber]?.tag
                    if (day == null) Day(dayOfMonth = dayNumber, tag = tagByDay.getValue(dayNumber).tag)
                    else day.copy(tag = tag ?: day.tag)
                }
                val result = repositories.updateMonthOfYear(existing.copy(days = updatedDays))
                    .first { it !is ResultState.Loading }
                if (result is ResultState.Error) {
                    throw result.entity.throwable ?: IllegalStateException(result.entity.message)
                }
            }
        }
    }

    /**
     * Применяет региональные праздники ПОВЕРХ уже загруженного стандартного
     * календаря. Региональные праздники получают приоритет — день помечается
     * как HOLIDAY независимо от того что было раньше (рабочий, сокращённый и т.д.).
     *
     * Должен вызываться ПОСЛЕ [applyProductionCalendar] для корректного результата.
     *
     * @param region код региона (ISO 3166-2, например "RU-TA"). null — снять
     *   региональные праздники (вернуть к чистому стандартному календарю).
     * @param year год для применения праздников.
     * @param preferCached использовать сохранённые праздники при восстановлении из локального кэша.
     */
    fun applyRegionalHolidays(
        region: String?,
        year: Int,
        preferCached: Boolean = false,
    ): Flow<ResultState<Unit>> = flowRequest {
        if (region == null || regionalHolidaysRepository == null) {
            // Регион не выбран — ничего не делаем (стандартный календарь остаётся).
            return@flowRequest
        }
        val cached = if (preferCached) repositories.getRegionalHolidays(region, year) else emptyList()
        val holidays = cached.ifEmpty { regionalHolidaysRepository.getHolidaysForRegionYear(region, year) }
        // Сохраняем названия в локальную БД, чтобы Календарь не ходил в сеть на
        // каждую загрузку месяца (праздники меняются раз в год).
        if (holidays.isNotEmpty()) repositories.saveRegionalHolidays(holidays)
        if (holidays.isEmpty()) return@flowRequest

        val byMonth = holidays.groupBy { it.month }
        val allMonths = repositories.getMonthOfYearList()

        // ВАЖНО: в локальной БД может быть несколько записей MonthOfYear с одним
        // year+month (наследие старых импортов / синхронизаций). Если обновить
        // только ПЕРВЫЙ найденный, реактивный flow в SettingsViewModel может
        // подхватить ДРУГОЙ дубликат — без HOLIDAY-тегов, и норма "сбросится"
        // на стандартную через долю секунды. Поэтому обновляем ВСЕ найденные
        // дубли — тогда какой бы из них ни выбрал UI, праздник применится.
        byMonth.forEach { (month, monthHolidays) ->
            val matching = allMonths.filter { it.year == year && it.month == month }
            if (matching.isEmpty()) return@forEach
            val regionalDays = monthHolidays.map { it.dayOfMonth }.toSet()
            matching.forEach { existing ->
                val updatedDays = existing.days.map { day ->
                    if (day.dayOfMonth in regionalDays) {
                        day.copy(tag = TagForDay.HOLIDAY)
                    } else {
                        day
                    }
                }
                repositories.updateMonthOfYear(existing.copy(days = updatedDays)).collect {}
            }
        }
    }

    /**
     * Названия региональных праздников за год — из ЛОКАЛЬНОЙ БД (быстро, без сети).
     * Заполняется при выборе региона в настройках ([applyRegionalHolidays]).
     * Ленивая миграция: если локально пусто (регион выбран до появления кеша) —
     * один раз тянем из сети и сохраняем; дальше всегда локально.
     */
    suspend fun getRegionalHolidays(region: String, year: Int): List<RegionalHoliday> {
        val local = repositories.getRegionalHolidays(region, year)
        if (local.isNotEmpty()) return local
        val remote = regionalHolidaysRepository?.getHolidaysForRegionYear(region, year) ?: return emptyList()
        if (remote.isNotEmpty()) repositories.saveRegionalHolidays(remote)
        return remote
    }
}

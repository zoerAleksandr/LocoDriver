package com.z_company.repository.remote_rest

import com.z_company.core.ResultState
import com.z_company.domain.entities.Day
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.ProductionCalendarDay
import com.z_company.domain.entities.TagForDay
import com.z_company.domain.entities.calendar.RegionalHoliday
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.repositories.CalendarRepositories
import com.z_company.domain.repositories.HardcodedRegionalHolidaysRepository
import com.z_company.domain.repositories.ProductionCalendarRepository
import com.z_company.domain.repositories.RegionalHolidaysRepository
import com.z_company.domain.use_cases.CalendarUseCase
import com.z_company.domain.use_cases.ProductionCalendarUseCase
import com.z_company.domain.util.daysInMonth
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProductionCalendarRefreshTest {
    @Test
    fun downloadsNextYearFromDecemberAndReusesItOnRepeat() = runBlocking {
        val store = CalendarStore()
        val requests = mutableListOf<Int>()
        val manager = manager { country, year ->
            requests += year
            days(country, year)
        }
        val settings = UserSettings(country = "BY")
        val calendar = CalendarUseCase(store)
        val production = ProductionCalendarUseCase(store)
        manager.refreshProductionCalendar(calendar, production, settings, LocalDate(2026, 11, 30))
        assertEquals(listOf(2026), requests)

        manager.refreshProductionCalendar(calendar, production, settings, LocalDate(2026, 12, 1))
        manager.refreshProductionCalendar(calendar, production, settings, LocalDate(2026, 12, 1))

        assertEquals(listOf(2026, 2027), requests)
        assertEquals(12, store.months.values.count { it.year == 2027 })
        assertEquals(365, store.productionDays.count { it.year == 2027 && it.country == "BY" })
    }

    @Test
    fun recoversMissingMonthsAndRegionalHolidaysFromCache() = runBlocking {
        val store = CalendarStore()
        store.productionDays += days("RU", 2026) + days("RU", 2027)
        val december = MonthOfYear(year = 2027, month = 11, tariffRate = 250.0,
            days = listOf(Day(1, TagForDay.WORKING_DAY, isReleaseDay = true)))
        store.months[december.id] = december
        store.holidays += RegionalHoliday("RU-TA", 2027, 7, 30, "День Республики Татарстан")
        val regionRepository = object : RegionalHolidaysRepository by HardcodedRegionalHolidaysRepository() {
            override suspend fun getHolidaysForRegionYear(region: String, year: Int): List<RegionalHoliday> {
                assertEquals(2026, year, "Праздники 2027 года должны восстановиться без сети")
                return emptyList()
            }
        }
        val manager = manager { _, _ -> error("Полный календарь уже есть в кэше") }
        manager.refreshProductionCalendar(
            calendar = CalendarUseCase(store, regionRepository),
            productionCalendar = ProductionCalendarUseCase(store),
            settings = UserSettings(country = "RU", region = "RU-TA"),
            today = LocalDate(2026, 12, 1),
        )

        val months = store.months.values.filter { it.year == 2027 }
        assertEquals(12, months.size)
        assertEquals(365, months.sumOf { it.days.size })
        val recoveredDecember = store.months.getValue(december.id)
        assertEquals(250.0, recoveredDecember.tariffRate)
        assertTrue(recoveredDecember.days.first().isReleaseDay)
        assertEquals(TagForDay.HOLIDAY, months.single { it.month == 7 }.days.single { it.dayOfMonth == 30 }.tag)
    }

    private fun manager(response: (String, Int) -> List<ProductionCalendarDay>): SettingManager {
        val api = Proxy.newProxyInstance(RemoteRestApi::class.java.classLoader, arrayOf(RemoteRestApi::class.java)) {
            _, method, args ->
            check(method.name == "getProductionCalendar")
            response(args!![0] as String, args[1] as Int)
        } as RemoteRestApi
        return SettingManager(api)
    }

    private fun days(country: String, year: Int): List<ProductionCalendarDay> =
        (0..11).flatMap { month ->
            (1..daysInMonth(year, month)).map { day ->
                ProductionCalendarDay(country, year, month, day, TagForDay.WORKING_DAY)
            }
        }

    private class CalendarStore : CalendarRepositories, ProductionCalendarRepository {
        val months = mutableMapOf<String, MonthOfYear>()
        val productionDays = mutableListOf<ProductionCalendarDay>()
        val holidays = mutableListOf<RegionalHoliday>()

        override fun getMonthOfYearList() = months.values.toList()
        override fun getFlowMonthOfYearListState() = flowOf(getMonthOfYearList())
        override suspend fun getMonthOfYearById(id: String) = months.getValue(id)
        override fun updateMonthOfYear(monthOfYear: MonthOfYear) = saveCalendar(listOf(monthOfYear))
        override fun saveCalendar(calendar: List<MonthOfYear>) = success {
            calendar.forEach { months[it.id] = it }
        }
        override fun clearCalendar() = success { months.clear() }
        override suspend fun saveRegionalHolidays(holidays: List<RegionalHoliday>) {
            this.holidays += holidays
        }
        override suspend fun getRegionalHolidays(region: String, year: Int) =
            holidays.filter { it.region == region && it.year == year }

        override fun getByYearMonth(country: String, year: Int, month: Int) =
            productionDays.filter { it.country == country && it.year == year && it.month == month }
        override fun getByYearMonthFlow(country: String, year: Int, month: Int) =
            flowOf(getByYearMonth(country, year, month))
        override fun hasDataForYear(country: String, year: Int) =
            productionDays.any { it.country == country && it.year == year }
        override fun saveAll(days: List<ProductionCalendarDay>) = success { productionDays += days }
        override fun clearAll() = success { productionDays.clear() }
        override fun clearByCountry(country: String) = success {
            productionDays.removeAll { it.country == country }
        }

        private fun success(action: () -> Unit) = flowOf(ResultState.Success(action()))
    }
}

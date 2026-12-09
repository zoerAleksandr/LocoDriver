@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.z_company.iosapp.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.z_company.core.ResultState
import com.z_company.domain.entities.Day
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.ProductionCalendarDay
import com.z_company.domain.entities.ReleaseDay
import com.z_company.domain.repositories.SharedPreferencesRepositories
import com.z_company.domain.use_cases.CalendarUseCase
import com.z_company.domain.use_cases.LoadCalendarFromStorage
import com.z_company.domain.use_cases.ProductionCalendarUseCase
import com.z_company.domain.use_cases.ReleaseDayUseCase
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SalarySettingUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.repository.remote_rest.SessionRefresher
import com.z_company.repository.remote_rest.SettingManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
// NSLocale-свойства (currentLocale, countryCode) — extension'ы ObjC-категорий
// в пакете platform.Foundation: нужен звёздочный импорт.
import platform.Foundation.*
import kotlin.time.Clock

/**
 * iOS-аналог init-блока Android `MainViewModel` (SCREEN_SPECS §20), сквозная задача С1.
 *
 * Пока календарь не загружен в `CalendarUseCase`, `NormaUseCase` считает
 * «Норма на месяц» от пустого календаря (= 0 ч). Здесь выполняется цепочка
 * старта: первая установка (страна/пояс), одноразовые миграции тегов,
 * загрузка производственного календаря с сервера и склейка календаря
 * (LoadCalendarFromStorage → CalendarUseCase.saveCalendar).
 *
 * Ошибки не фатальны: логируются через println и не рвут запуск.
 */
class AppInitIosViewModel(
    private val sharedPrefs: SharedPreferencesRepositories,
    private val settingsUseCase: SettingsUseCase,
    private val routeUseCase: RouteUseCase,
    private val calendarUseCase: CalendarUseCase,
    private val loadCalendarFromStorage: LoadCalendarFromStorage,
    private val salarySettingUseCase: SalarySettingUseCase,
    private val productionCalendarUseCase: ProductionCalendarUseCase,
    private val releaseDayUseCase: ReleaseDayUseCase,
    private val settingManager: SettingManager,
    private val sessionRefresher: SessionRefresher,
    private val secureTokenStorage: com.z_company.repository.SecureTokenStorage,
) : ViewModel() {

    // Флаг первого запуска — считываем ОДИН РАЗ до любых async операций,
    // как в Android MainViewModel.
    private val isFirstEntry = sharedPrefs.tokenIsFirstAppEntry()

    private val _appInitialized = MutableStateFlow(false)

    init {
        if (isFirstEntry) {
            sharedPrefs.setIsMigrated(true)
            sharedPrefs.setTimezoneMigrationDone() // новый пользователь — мигрировать нечего
            sharedPrefs.setReleaseDayMigrationDone() // новый пользователь — мигрировать нечего
            sharedPrefs.setProductionCalendarMigrationDone() // теги ещё не накоплены
            applyInitialCountryAndTimezone()
            // Сразу сбрасываем флаг, чтобы даже при завершении процесса
            // он не остался true и не сбросил настройки при следующем запуске
            sharedPrefs.setTokenIsFirstAppEntry(false)
        }
        viewModelScope.launch {
            // Самотест Keychain: запись+чтение пробного значения (ключ vk_id, без секретов).
            try {
                val savedVk = secureTokenStorage.getVkIdFlow().first()
                secureTokenStorage.saveVkId("probe")
                val probe = secureTokenStorage.getVkIdFlow().first()
                println("AppInit: keychain probe → write+read '${probe}', auth token ${secureTokenStorage.getAuthBearerTokenFlow().first()?.let { "len=${it.length}" } ?: "EMPTY"}")
                secureTokenStorage.saveVkId(savedVk ?: "")
            } catch (e: Exception) {
                println("AppInit: keychain probe failed: ${e::class.simpleName}")
            }
            // Продление сессии (POST /v1/auth/refresh) при старте — как Android StartApp.
            val outcome = sessionRefresher.refreshIfDue()
            println("AppInit: session refresh → ${outcome::class.simpleName}")
            if (outcome is SessionRefresher.Outcome.Failed) {
                println("AppInit: session refresh failed: ${outcome.cause?.message}")
            }
            runTimezoneMigration()
            runReleaseDayMigration()
            runProductionCalendarMigration()
            fetchProductionCalendarIfNeeded()
            loadCalendar()
            _appInitialized.value = true
        }
    }

    fun watchAppInitialized(callback: (Boolean) -> Unit) {
        viewModelScope.launch {
            _appInitialized.collect { callback(it) }
        }
    }

    fun dispose() {
        viewModelScope.cancel()
    }

    private suspend fun runTimezoneMigration() {
        if (sharedPrefs.isTimezoneMigrationDone()) return
        try {
            val offsetFromMoscow = settingsUseCase.getUserSetting().timeZone
            routeUseCase.migrateTimestamps(offsetFromMoscow)
            sharedPrefs.setTimezoneMigrationDone()
        } catch (e: Exception) {
            println("AppInitIosViewModel.runTimezoneMigration: ${e.message}")
        }
    }

    /**
     * Одноразовая миграция: переносит дни отвлечений из MonthOfYear.days (isReleaseDay=true)
     * в отдельную таблицу ReleaseDay. Порт Android MainViewModel.runReleaseDayMigration.
     */
    private suspend fun runReleaseDayMigration() {
        if (sharedPrefs.isReleaseDayMigrationDone()) return
        try {
            // Собираем старые дни отвлечений из MonthOfYear.days (isReleaseDay=true)
            val months = calendarUseCase.loadMonthOfYearList()
            val oldReleaseDays = months.flatMap { month ->
                month.days
                    .filter { day -> day.isReleaseDay && day.releaseType != null }
                    .map { day ->
                        ReleaseDay(
                            year = month.year,
                            month = month.month,
                            dayOfMonth = day.dayOfMonth,
                            releaseType = day.releaseType!!
                        )
                    }
            }
            // Если в MonthOfYear нет дней с isReleaseDay — мигрировать нечего
            if (oldReleaseDays.isEmpty()) {
                sharedPrefs.setReleaseDayMigrationDone()
                return
            }
            // Сравниваем по year/month/dayOfMonth — добавляем только отсутствующие.
            // Нельзя использовать replaceAll: это удалит дни, добавленные после обновления.
            val existingKeys = releaseDayUseCase.getAll()
                .map { Triple(it.year, it.month, it.dayOfMonth) }
                .toSet()
            val daysToAdd = oldReleaseDays.filter { day ->
                Triple(day.year, day.month, day.dayOfMonth) !in existingKeys
            }
            if (daysToAdd.isNotEmpty()) {
                releaseDayUseCase.saveAll(daysToAdd).collect {}
            }
            sharedPrefs.setReleaseDayMigrationDone()
        } catch (e: Exception) {
            println("AppInitIosViewModel.runReleaseDayMigration: ${e.message}")
        }
    }

    /**
     * Автоопределение страны и часового пояса при первой установке.
     * Порт Android MainViewModel.applyInitialCountryAndTimezone:
     * страна по локали устройства, смещение от Москвы по системному поясу.
     */
    private fun applyInitialCountryAndTimezone() {
        try {
            // Определяем страну по локали устройства (аналог Locale.getDefault().country)
            val deviceCountry = NSLocale.currentLocale.countryCode ?: ""
            val supportedCountries = listOf("RU", "KZ", "BY")
            val country = if (deviceCountry in supportedCountries) deviceCountry else "RU"

            // Определяем смещение от Москвы по системному часовому поясу
            val moscowOffsetMs = 3 * 3_600_000L // UTC+3 в миллисекундах
            val now = Clock.System.now()
            val deviceOffsetMs =
                TimeZone.currentSystemDefault().offsetAt(now).totalSeconds * 1000L
            val offsetFromMoscow = deviceOffsetMs - moscowOffsetMs
            // Округляем до целых часов (усечение к нулю, как Long-деление в Android)
            val oneHour = 3_600_000L
            val rawOffset = (offsetFromMoscow / oneHour) * oneHour
            // Ограничиваем допустимым диапазоном для поддерживаемых стран:
            // RU: от Калининграда (MSK-1) до Камчатки (MSK+9) → [-1h, +9h] от Москвы
            // KZ/BY: фиксированное значение, не зависит от устройства
            // Вне диапазона (VPN, неверный авто-пояс) → Москва (0L)
            val roundedOffset = when (country) {
                "KZ" -> 7_200_000L // UTC+5 = MSK+2, всегда
                "BY" -> 0L // UTC+3 = MSK, всегда
                else -> if (rawOffset in (-1 * oneHour)..(9 * oneHour)) rawOffset else 0L
            }

            viewModelScope.launch {
                try {
                    val current = settingsUseCase.getUserSetting()
                    settingsUseCase.saveSetting(
                        current.copy(
                            country = country,
                            timeZone = roundedOffset
                        )
                    ).collect {}
                } catch (e: Exception) {
                    println("AppInitIosViewModel.applyInitialCountryAndTimezone: ${e.message}")
                }
            }
        } catch (e: Exception) {
            println("AppInitIosViewModel.applyInitialCountryAndTimezone: ${e.message}")
        }
    }

    /**
     * Одноразовая миграция: копирует теги дней из MonthOfYear.days → ProductionCalendarDay.
     * Порт Android MainViewModel.runProductionCalendarMigration.
     */
    private suspend fun runProductionCalendarMigration() {
        if (sharedPrefs.isProductionCalendarMigrationDone()) return
        try {
            val months = calendarUseCase.loadMonthOfYearList()
            val productionDays = months.flatMap { month ->
                month.days.map { day ->
                    ProductionCalendarDay(
                        country = "RU",
                        year = month.year,
                        month = month.month,
                        dayOfMonth = day.dayOfMonth,
                        tag = day.tag
                    )
                }
            }
            if (productionDays.isNotEmpty()) {
                productionCalendarUseCase.saveCalendar(productionDays).collect {}
            }
            sharedPrefs.setProductionCalendarMigrationDone()
        } catch (e: Exception) {
            println("AppInitIosViewModel.runProductionCalendarMigration: ${e.message}")
        }
    }

    /** Восстанавливает текущий год, а с декабря также следующий, не удаляя локальные месяцы. */
    private suspend fun fetchProductionCalendarIfNeeded() = withContext(Dispatchers.Default) {
        try {
            val settings = settingsUseCase.getUserSetting()
            val country = settings.country.ifBlank { "RU" }
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            val years = listOfNotNull(
                now.year,
                productionCalendarUseCase.nextYearToFetchIfDecember(now.monthNumber, now.year),
            )
            for (year in years) {
                val localByMonth = calendarUseCase.loadMonthOfYearList()
                    .filter { it.year == year }
                    .groupBy { it.month }
                    .mapValues { (_, months) -> months.maxBy { it.days.size } }
                val incomplete = (0..11).filter { month ->
                    val allDays = (1..iosDaysInMonth(year, month)).toSet()
                    localByMonth[month]?.days?.map { it.dayOfMonth }?.toSet() != allDays
                }
                val cached = incomplete.associateWith { month ->
                    productionCalendarUseCase.getByYearMonth(country, year, month)
                        .takeIf { days ->
                            days.map { it.dayOfMonth }.toSet() == (1..iosDaysInMonth(year, month)).toSet()
                        }
                }
                val recovered = cached.mapNotNull { (month, days) ->
                    val baseDays = days ?: return@mapNotNull null
                    val existing = localByMonth[month] ?: MonthOfYear(year = year, month = month)
                    val byNumber = existing.days.associateBy { it.dayOfMonth }
                    val merged = baseDays.sortedBy { it.dayOfMonth }.map { day ->
                        byNumber[day.dayOfMonth]?.copy(tag = day.tag) ?: Day(dayOfMonth = day.dayOfMonth, tag = day.tag)
                    }
                    existing.copy(days = merged)
                }
                val restored = recovered.isNotEmpty() &&
                    calendarUseCase.saveCalendar(recovered).first { it !is ResultState.Loading } is ResultState.Success
                val shouldFetch = productionCalendarUseCase.needsFetch(country, year) ||
                    cached.values.any { it == null }
                val fetched = shouldFetch && fetchAndApplyCalendar(country, year)
                if (restored || fetched) {
                    calendarUseCase.applyRegionalHolidays(settings.region, year).first { it !is ResultState.Loading }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("AppInitIosViewModel.fetchProductionCalendarIfNeeded: ${e.message}")
        }
    }

    private suspend fun fetchAndApplyCalendar(country: String, year: Int): Boolean {
        val response = settingManager.getProductionCalendarFromRemote(country, year)
            .first { it !is ResultState.Loading }
        if (response !is ResultState.Success || response.data.isEmpty()) return false
        val days = response.data
        val applied = calendarUseCase.applyProductionCalendar(days).first { it !is ResultState.Loading }
        if (applied !is ResultState.Success) return false
        productionCalendarUseCase.saveCalendar(days).first { it !is ResultState.Loading }
        return true
    }

    /** Встроенный календарь дополняет недостающие дни, не меняя скачанные теги и тарифы. */
    private suspend fun loadCalendar() = withContext(Dispatchers.Default) {
        try {
            val savedMonths = calendarUseCase.loadMonthOfYearList()
            val stored = savedMonths.groupBy { it.year to it.month }
                .mapValues { (_, months) -> months.maxBy { it.days.size } }
            val lastTariffRate = savedMonths.findLast { it.tariffRate != 0.0 }
                ?.let { salarySettingUseCase.getTariffRateFromCurrentMonthOfYear(it) } ?: 0.0
            val bundled = loadCalendarFromStorage.getMonthOfYearList().first { it !is ResultState.Loading }
            if (bundled is ResultState.Success) {
                val additions = bundled.data.mapNotNull { fallback ->
                    val saved = stored[fallback.year to fallback.month]
                        ?: return@mapNotNull fallback.copy(tariffRate = lastTariffRate)
                    val dayNumbers = saved.days.map { it.dayOfMonth }.toSet()
                    val missing = fallback.days.filterNot { it.dayOfMonth in dayNumbers }
                    if (missing.isEmpty()) null else {
                        saved.copy(days = (saved.days + missing).sortedBy { it.dayOfMonth })
                    }
                }
                if (additions.isNotEmpty()) {
                    calendarUseCase.saveCalendar(additions).first { it !is ResultState.Loading }
                }
            }
            val settings = settingsUseCase.getUserSetting()
            val selected = settings.selectMonthOfYear
            val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            val months = calendarUseCase.loadMonthOfYearList()
            val target = months.filter { it.year == selected.year && it.month == selected.month }
                .maxByOrNull { it.days.size }
                ?: months.filter { it.year == today.year && it.month == today.monthNumber - 1 }
                    .maxByOrNull { it.days.size }
                ?: months.lastOrNull()
                ?: return@withContext
            if (target != selected) {
                settingsUseCase.updateMonthOfYearInUserSetting(target).first { it !is ResultState.Loading }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("AppInitIosViewModel.loadCalendar: ${e.message}")
        }
    }
}

package com.z_company.data_local

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.z_company.domain.entities.SchedulePattern
import com.z_company.domain.entities.WorkScheduleProfile
import com.z_company.domain.entities.norma_time.SectionNumberingType
import com.z_company.domain.repositories.SharedPreferencesRepositories
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.component.KoinComponent

private val DEFAULT_COEFFICIENTS = listOf("0.84", "0.85", "0.86", "0.87", "0.88")
private const val DEFAULT_REFUEL_COEFFICIENT = "0.83"
private const val TOKEN_LAST_REFUEL_COEFFICIENT = "TOKEN_LAST_REFUEL_COEFFICIENT"
private const val TOKEN_IS_LOAD_STATION_NAME_AND_LOCOMOTIVE_SERIES =
    "TOKEN_IS_LOAD_STATION_NAME_AND_LOCOMOTIVE_SERIES"
private const val TOKEN_IS_FIRST_APP_ENTRY_TAG = "TOKEN_IS_FIRST_APP_ENTRY_TAG"
private const val TOKEN_IS_SYNC_TAG = "TOKEN_IS_SYNC_TAG"
private const val TOKEN_SETTINGS_SYNC_PENDING = "TOKEN_SETTINGS_SYNC_PENDING"
private const val TOKEN_IS_CHANGES_HAVE_TAG = "TOKEN_IS_CHANGES_HAVE_TAG"
private const val TOKEN_SUBSCRIPTION_EXPIRATION_TAG = "TOKEN_SUBSCRIPTION_EXPIRATION_TAG"
private const val TOKEN_IS_SHOW_UPDATE_PRESENTATION_VER_1_2_16 =
    "TOKEN_IS_SHOW_UPDATE_PRESENTATION_VER_1_2_16"
private const val STATION_SORT_REVERSED = "STATION_SORT_REVERSED"
private const val STATION_FRAGMENTS_CLEANED = "STATION_FRAGMENTS_CLEANED"
private const val LOCO_LENGTH_PREFILLED = "LOCO_LENGTH_PREFILLED"
private const val SHOW_SEGMENTS = "SHOW_SEGMENTS"
private const val LAST_OTHER_WORK_TYPE_TAG = "LAST_OTHER_WORK_TYPE_TAG"
private const val TOKEN_INPUT_DIESEL_IN_KILO = "TOKEN_INPUT_DIESEL_IN_KILO"
private const val TOKEN_UNDERWORK_INFO_DISMISSED = "TOKEN_UNDERWORK_INFO_DISMISSED"
private const val TOKEN_LOCO_SECTION_TIME = "TOKEN_LOCO_SECTION_TIME"
private const val TOKEN_LOCO_SECTION_HEATING = "TOKEN_LOCO_SECTION_HEATING"
private const val TOKEN_LOCO_SECTION_AUXILIARY = "TOKEN_LOCO_SECTION_AUXILIARY"
private const val TOKEN_LOCO_SECTION_STATISTICS = "TOKEN_LOCO_SECTION_STATISTICS"

private const val SORT_OPTION_TAG = "SORT_OPTION"
private const val SELECTED_FILTERS_TAG = "SELECTED_FILTERS"
private const val IS_EXPANDED_VIEW_TAG = "IS_EXPANDED_VIEW"
private const val SHOW_TURNAROUND_REST_TAG = "SHOW_TURNAROUND_REST"
private const val SHOW_TRAVEL_TIME_TAG = "SHOW_TRAVEL_TIME"
private const val TOKEN_IS_MIGRATED = "TOKEN_IS_MIGRATED"

private const val OP_KEY_PREF = "OP_KEY_PREF"

private const val TOKEN_SHOW_LOCO_HEATING = "TOKEN_SHOW_LOCO_HEATING"
private const val TOKEN_SHOW_LOCO_AUXILIARY = "TOKEN_SHOW_LOCO_AUXILIARY"
private const val TOKEN_SHOW_LOCO_STATISTICS = "TOKEN_SHOW_LOCO_STATISTICS"
private const val TOKEN_SHOW_LOCO_NORMA = "TOKEN_SHOW_LOCO_NORMA"
private const val TOKEN_SHOW_OTHER_CURRENT = "TOKEN_SHOW_OTHER_CURRENT"
private const val TOKEN_LOCO_SECTION_NORMA = "TOKEN_LOCO_SECTION_NORMA"
private const val TOKEN_DEFAULT_LOCO_SECTION_NUMBERING = "TOKEN_DEFAULT_LOCO_SECTION_NUMBERING"
private const val TOKEN_PASSENGER_12H_DONT_ASK = "TOKEN_PASSENGER_12H_DONT_ASK"
private const val TOKEN_LOCO_NORM_HAND_TO_HAND = "TOKEN_LOCO_NORM_HAND_TO_HAND"
private const val TOKEN_PASSENGER_12H_ACCEPTED = "TOKEN_PASSENGER_12H_ACCEPTED"

private const val TOKEN_LAST_SYNC_TIME = "TOKEN_LAST_SYNC_TIME"
private const val TOKEN_ROUTE_SYNC_CURSOR = "TOKEN_ROUTE_SYNC_CURSOR"
private const val TOKEN_TIMEZONE_MIGRATION = "TOKEN_TIMEZONE_MIGRATION"
private const val TOKEN_RELEASE_DAY_MIGRATION = "TOKEN_RELEASE_DAY_MIGRATION"
private const val TOKEN_PRODUCTION_CALENDAR_MIGRATION = "TOKEN_PRODUCTION_CALENDAR_MIGRATION"
private const val TOKEN_TIME_PICKER_KEYBOARD_INPUT = "TOKEN_TIME_PICKER_KEYBOARD_INPUT"
class SharedPreferenceStorage(application: Application) : SharedPreferencesRepositories,
    KoinComponent {
    private val sharedpref: SharedPreferences =
        application.getSharedPreferences(
            application.packageName,
            Context.MODE_PRIVATE
        )
    private val editor = sharedpref.edit()
    private val workScheduleProfileState = MutableStateFlow(readWorkScheduleProfile())

    private fun readWorkScheduleProfile(): WorkScheduleProfile {
        val value = sharedpref.getString(WORK_SCHEDULE_PROFILE_KEY, null)
            ?: return WorkScheduleProfile.standard()
        return runCatching {
            schedulePatternsJson.decodeFromString<WorkScheduleProfile>(value)
        }.getOrElse { WorkScheduleProfile.standard() }
    }

    override fun getWorkScheduleProfile(): WorkScheduleProfile = workScheduleProfileState.value

    override fun getWorkScheduleProfileFlow(): StateFlow<WorkScheduleProfile> = workScheduleProfileState

    override fun setWorkScheduleProfile(profile: WorkScheduleProfile) {
        sharedpref.edit()
            .putString(WORK_SCHEDULE_PROFILE_KEY, schedulePatternsJson.encodeToString(profile))
            .commit()
        workScheduleProfileState.value = profile
    }

    override fun setLastSyncTimestamp(time: Long) {
        editor.putLong(TOKEN_LAST_SYNC_TIME, time).apply()
    }

    override fun getLastSyncTimestamp(): Long =
        sharedpref.getLong(TOKEN_LAST_SYNC_TIME, 0L)

    override fun getRouteSyncCursor(): String? =
        sharedpref.getString(TOKEN_ROUTE_SYNC_CURSOR, null)

    override fun setRouteSyncCursor(value: String?) {
        if (value.isNullOrBlank()) {
            editor.remove(TOKEN_ROUTE_SYNC_CURSOR).apply()
        } else {
            editor.putString(TOKEN_ROUTE_SYNC_CURSOR, value).apply()
        }
    }

    override fun getSettingsSyncPending(): Boolean =
        sharedpref.getBoolean(TOKEN_SETTINGS_SYNC_PENDING, true)

    override fun setSettingsSyncPending(value: Boolean) {
        editor.putBoolean(TOKEN_SETTINGS_SYNC_PENDING, value).apply()
    }


    override fun getOPKeyRobokassa(): String? =
        sharedpref.getString(OP_KEY_PREF, null)


    override fun setOPKeyRobokassa(opKey: String?) {
        editor.putString(OP_KEY_PREF, opKey).apply()
    }



    // Добавлено: Метод для проверки флага миграции
    // Для чего: Чтобы определять, выполнена ли миграция (default false)
    override fun isMigrated(): Boolean =
        sharedpref.getBoolean(TOKEN_IS_MIGRATED, false)

    // Добавлено: Метод для установки флага миграции
    // Для чего: Чтобы отметить миграцию как выполненную после успеха
    override fun setIsMigrated(value: Boolean) {
        editor.putBoolean(TOKEN_IS_MIGRATED, value).apply()
    }

    override fun isShowUpdatePresentation(): Boolean =
        sharedpref.getBoolean(TOKEN_IS_SHOW_UPDATE_PRESENTATION_VER_1_2_16, true)

    override fun enableShowingUpdatePresentation() {
        editor.putBoolean(TOKEN_IS_SHOW_UPDATE_PRESENTATION_VER_1_2_16, false).apply()
    }

    override fun getSubscriptionExpiration(): Long =
        sharedpref.getLong(TOKEN_SUBSCRIPTION_EXPIRATION_TAG, 0L)

    override fun tokenIsChangesHave(): Boolean =
        sharedpref.getBoolean(TOKEN_IS_CHANGES_HAVE_TAG, false)

    override fun tokenIsFirstAppEntry(): Boolean =
        sharedpref.getBoolean(TOKEN_IS_FIRST_APP_ENTRY_TAG, true)

    fun tokesIsSyncDBEnable(): Boolean =
        sharedpref.getBoolean(TOKEN_IS_SYNC_TAG, false)

    override fun setSubscriptionExpiration(value: Long) {
        editor.putLong(TOKEN_SUBSCRIPTION_EXPIRATION_TAG, value).apply()
    }

    override fun setTokenIsChangeHave(value: Boolean) {
        editor.putBoolean(TOKEN_IS_CHANGES_HAVE_TAG, value).apply()
    }

    override fun setTokenIsFirstAppEntry(value: Boolean) {
        // commit() вместо apply() — синхронная запись, защита от потери данных
        // при завершении процесса на Android 16 (process death)
        editor.putBoolean(TOKEN_IS_FIRST_APP_ENTRY_TAG, value).commit()
    }

    fun setTokenIsSyncEnable(value: Boolean) {
        editor.putBoolean(TOKEN_IS_SYNC_TAG, value).apply()
    }

    override fun tokenIsLoadStationAndLocomotiveSeries(): Boolean =
        sharedpref.getBoolean(TOKEN_IS_LOAD_STATION_NAME_AND_LOCOMOTIVE_SERIES, false)

    override fun setTokenIsLoadStationAndLocomotiveSeries(value: Boolean) {
        editor.putBoolean(TOKEN_IS_LOAD_STATION_NAME_AND_LOCOMOTIVE_SERIES, value).apply()
    }

    override fun isStationFragmentsCleaned(): Boolean =
        sharedpref.getBoolean(STATION_FRAGMENTS_CLEANED, false)

    override fun setStationFragmentsCleaned(value: Boolean) {
        editor.putBoolean(STATION_FRAGMENTS_CLEANED, value).apply()
    }

    override fun isLocoLengthPrefilled(): Boolean =
        sharedpref.getBoolean(LOCO_LENGTH_PREFILLED, false)

    override fun setLocoLengthPrefilled(value: Boolean) {
        editor.putBoolean(LOCO_LENGTH_PREFILLED, value).apply()
    }

    override fun toggleStationsSortOrder(value: Boolean) {
        editor.putBoolean(STATION_SORT_REVERSED, value).apply()
    }

    override fun isReversedSortStationList(): Boolean =
        sharedpref.getBoolean(STATION_SORT_REVERSED, false)

    override fun setShowSegments(value: Boolean) {
        editor.putBoolean(SHOW_SEGMENTS, value).apply()
    }

    // По умолчанию перегоны показаны.
    override fun isShowSegments(): Boolean =
        sharedpref.getBoolean(SHOW_SEGMENTS, true)

    override fun toggleInputDieselInKilo(value: Boolean) {
        editor.putBoolean(TOKEN_INPUT_DIESEL_IN_KILO, value).apply()
    }

    override fun isInputDieselInKilo(): Boolean =
        sharedpref.getBoolean(TOKEN_INPUT_DIESEL_IN_KILO, false)

    override fun getSortOption(): String? =
        sharedpref.getString(SORT_OPTION_TAG, null)

    override fun setSortOption(value: String) {
        editor.putString(SORT_OPTION_TAG, value).apply()
    }

    override fun getLastOtherWorkType(): String? =
        sharedpref.getString(LAST_OTHER_WORK_TYPE_TAG, null)

    override fun setLastOtherWorkType(value: String?) {
        if (value.isNullOrBlank()) {
            editor.remove(LAST_OTHER_WORK_TYPE_TAG).apply()
        } else {
            editor.putString(LAST_OTHER_WORK_TYPE_TAG, value).apply()
        }
    }

    override fun getSelectedFilters(): Set<String>? =
        sharedpref.getStringSet(SELECTED_FILTERS_TAG, null)

    override fun setSelectedFilters(values: Set<String>) {
        editor.putStringSet(SELECTED_FILTERS_TAG, values).apply()
    }

    override fun isExpandedView(): Boolean =
        sharedpref.getBoolean(IS_EXPANDED_VIEW_TAG, false)

    override fun setIsExpandedView(value: Boolean) {
        editor.putBoolean(IS_EXPANDED_VIEW_TAG, value).apply()
    }

    override fun isShowTurnaroundRest(): Boolean =
        sharedpref.getBoolean(SHOW_TURNAROUND_REST_TAG, true)

    override fun setShowTurnaroundRest(value: Boolean) {
        editor.putBoolean(SHOW_TURNAROUND_REST_TAG, value).apply()
    }

    override fun toggleShowTravelTime(value: Boolean) {
        editor.putBoolean(SHOW_TRAVEL_TIME_TAG, value).apply()
    }

    override fun isShowTravelTime(): Boolean =
        sharedpref.getBoolean(SHOW_TRAVEL_TIME_TAG, false)

    override fun isUnderworkInfoDismissed(): Boolean =
        sharedpref.getBoolean(TOKEN_UNDERWORK_INFO_DISMISSED, false)

    override fun setUnderworkInfoDismissed() {
        editor.putBoolean(TOKEN_UNDERWORK_INFO_DISMISSED, true).apply()
    }

    override fun isLocoSectionTimeExpanded(): Boolean =
        sharedpref.getBoolean(TOKEN_LOCO_SECTION_TIME, false)

    override fun setLocoSectionTimeExpanded(value: Boolean) {
        editor.putBoolean(TOKEN_LOCO_SECTION_TIME, value).apply()
    }

    override fun isLocoSectionHeatingExpanded(): Boolean =
        sharedpref.getBoolean(TOKEN_LOCO_SECTION_HEATING, false)

    override fun setLocoSectionHeatingExpanded(value: Boolean) {
        editor.putBoolean(TOKEN_LOCO_SECTION_HEATING, value).apply()
    }

    override fun isLocoSectionAuxiliaryExpanded(): Boolean =
        sharedpref.getBoolean(TOKEN_LOCO_SECTION_AUXILIARY, false)

    override fun setLocoSectionAuxiliaryExpanded(value: Boolean) {
        editor.putBoolean(TOKEN_LOCO_SECTION_AUXILIARY, value).apply()
    }

    override fun isLocoSectionStatisticsExpanded(): Boolean =
        sharedpref.getBoolean(TOKEN_LOCO_SECTION_STATISTICS, false)

    override fun setLocoSectionStatisticsExpanded(value: Boolean) {
        editor.putBoolean(TOKEN_LOCO_SECTION_STATISTICS, value).apply()
    }

    override fun isShowLocoHeating(): Boolean =
        sharedpref.getBoolean(TOKEN_SHOW_LOCO_HEATING, false)

    override fun setShowLocoHeating(value: Boolean) {
        editor.putBoolean(TOKEN_SHOW_LOCO_HEATING, value).apply()
    }

    override fun isShowLocoAuxiliary(): Boolean =
        sharedpref.getBoolean(TOKEN_SHOW_LOCO_AUXILIARY, false)

    override fun setShowLocoAuxiliary(value: Boolean) {
        editor.putBoolean(TOKEN_SHOW_LOCO_AUXILIARY, value).apply()
    }

    override fun isShowLocoStatistics(): Boolean =
        sharedpref.getBoolean(TOKEN_SHOW_LOCO_STATISTICS, false)

    override fun setShowLocoStatistics(value: Boolean) {
        editor.putBoolean(TOKEN_SHOW_LOCO_STATISTICS, value).apply()
    }

    override fun isShowLocoNorma(): Boolean =
        sharedpref.getBoolean(TOKEN_SHOW_LOCO_NORMA, false)

    override fun setShowLocoNorma(value: Boolean) {
        editor.putBoolean(TOKEN_SHOW_LOCO_NORMA, value).apply()
    }

    override fun isShowOtherCurrent(): Boolean =
        sharedpref.getBoolean(TOKEN_SHOW_OTHER_CURRENT, false)

    override fun setShowOtherCurrent(value: Boolean) {
        editor.putBoolean(TOKEN_SHOW_OTHER_CURRENT, value).apply()
    }

    override fun isLocoSectionNormaExpanded(): Boolean =
        sharedpref.getBoolean(TOKEN_LOCO_SECTION_NORMA, false)

    override fun setLocoSectionNormaExpanded(value: Boolean) {
        editor.putBoolean(TOKEN_LOCO_SECTION_NORMA, value).apply()
    }

    override fun getDefaultLocoSectionNumberingType(): SectionNumberingType =
        sharedpref.getString(TOKEN_DEFAULT_LOCO_SECTION_NUMBERING, null)
            ?.let { value -> SectionNumberingType.entries.find { it.name == value } }
            ?: SectionNumberingType.NUMERIC

    override fun setDefaultLocoSectionNumberingType(value: SectionNumberingType) {
        editor.putString(TOKEN_DEFAULT_LOCO_SECTION_NUMBERING, value.name).apply()
    }

    override fun isPassenger12hDontAskAgain(): Boolean =
        sharedpref.getBoolean(TOKEN_PASSENGER_12H_DONT_ASK, false)

    override fun setPassenger12hDontAskAgain(value: Boolean) {
        editor.putBoolean(TOKEN_PASSENGER_12H_DONT_ASK, value).apply()
    }

    override fun isLocoNormHandToHand(): Boolean =
        sharedpref.getBoolean(TOKEN_LOCO_NORM_HAND_TO_HAND, false)

    override fun setLocoNormHandToHand(value: Boolean) {
        editor.putBoolean(TOKEN_LOCO_NORM_HAND_TO_HAND, value).apply()
    }

    override fun isPassenger12hAutoAccepted(): Boolean =
        sharedpref.getBoolean(TOKEN_PASSENGER_12H_ACCEPTED, false)

    override fun setPassenger12hAutoAccepted(value: Boolean) {
        editor.putBoolean(TOKEN_PASSENGER_12H_ACCEPTED, value).apply()
    }

    override fun isTimezoneMigrationDone(): Boolean =
        sharedpref.getBoolean(TOKEN_TIMEZONE_MIGRATION, false)

    override fun setTimezoneMigrationDone() {
        editor.putBoolean(TOKEN_TIMEZONE_MIGRATION, true).apply()
    }

    override fun getRecentTimes(key: String): List<Long> {
        val json = sharedpref.getString("recent_times_$key", null) ?: return emptyList()
        return try {
            json.removeSurrounding("[", "]")
                .split(",")
                .filter { it.isNotBlank() }
                .map { it.trim().toLong() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun isReleaseDayMigrationDone(): Boolean =
        sharedpref.getBoolean(TOKEN_RELEASE_DAY_MIGRATION, false)

    override fun setReleaseDayMigrationDone() {
        editor.putBoolean(TOKEN_RELEASE_DAY_MIGRATION, true).apply()
    }

    override fun isProductionCalendarMigrationDone(): Boolean =
        sharedpref.getBoolean(TOKEN_PRODUCTION_CALENDAR_MIGRATION, false)

    override fun setProductionCalendarMigrationDone() {
        editor.putBoolean(TOKEN_PRODUCTION_CALENDAR_MIGRATION, true).apply()
    }

    override fun isTimePickerKeyboardInput(): Boolean =
        sharedpref.getBoolean(TOKEN_TIME_PICKER_KEYBOARD_INPUT, false)

    override fun setTimePickerKeyboardInput(value: Boolean) {
        editor.putBoolean(TOKEN_TIME_PICKER_KEYBOARD_INPUT, value).apply()
    }

    override fun getRecentCoefficients(): List<String> {
        val json = sharedpref.getString("recent_coefficients", null)
            ?: return DEFAULT_COEFFICIENTS
        return try {
            json.removeSurrounding("[", "]")
                .split(",")
                .filter { it.isNotBlank() }
                .map { it.trim() }
                .ifEmpty { DEFAULT_COEFFICIENTS }
        } catch (_: Exception) {
            DEFAULT_COEFFICIENTS
        }
    }

    override fun addRecentCoefficient(value: String) {
        if (value.toDoubleOrNull() == null) return
        val current = getRecentCoefficients().toMutableList()
        current.remove(value)
        current.add(0, value)
        val trimmed = current.take(5)
        editor.putString("recent_coefficients", trimmed.joinToString(",", "[", "]")).apply()
    }

    override fun getLastRefuelCoefficient(): String =
        sharedpref.getString(TOKEN_LAST_REFUEL_COEFFICIENT, null) ?: DEFAULT_REFUEL_COEFFICIENT

    override fun setLastRefuelCoefficient(value: String) {
        if (value.toDoubleOrNull() == null) return
        editor.putString(TOKEN_LAST_REFUEL_COEFFICIENT, value).apply()
    }

    override fun addRecentTime(key: String, timeMillis: Long) {
        val cal = java.util.Calendar.getInstance().apply { this.timeInMillis = timeMillis }
        val newH = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val newM = cal.get(java.util.Calendar.MINUTE)

        val current = getRecentTimes(key).toMutableList()
        // Убираем дубликаты по часам и минутам (игнорируя дату)
        current.removeAll { existing ->
            val c = java.util.Calendar.getInstance().apply { this.timeInMillis = existing }
            c.get(java.util.Calendar.HOUR_OF_DAY) == newH && c.get(java.util.Calendar.MINUTE) == newM
        }
        current.add(0, timeMillis)
        val trimmed = current.take(5)
        editor.putString("recent_times_$key", trimmed.joinToString(",", "[", "]")).apply()
    }

    override fun getSchedulePatterns(): List<SchedulePattern>? {
        val json = sharedpref.getString(SCHEDULE_PATTERNS_KEY, null) ?: return null
        return try {
            schedulePatternsJson.decodeFromString<List<SchedulePattern>>(json)
        } catch (_: Exception) {
            null
        }
    }

    override fun setSchedulePatterns(patterns: List<SchedulePattern>) {
        // Свой editor + commit(): удаление/правка графика должны переживать
        // немедленное закрытие приложения. С общим editor.apply() асинхронная
        // запись могла не долететь до диска при быстром выходе — тогда ключ
        // терялся, и prepareScreen пересеивал дефолты (удалённый график
        // «возвращался» при следующем запуске).
        sharedpref.edit()
            .putString(SCHEDULE_PATTERNS_KEY, schedulePatternsJson.encodeToString(patterns))
            .commit()
    }

    override fun getLastScheduleMonth(): String? = sharedpref.getString("last_schedule_month", null)
    override fun setLastScheduleMonth(value: String) { editor.putString("last_schedule_month", value).apply() }

    // Ключ на тип: LAST_SEEN_ANNOUNCEMENT_NUMBER_news / _update. Пока для типа
    // ничего не сохранено — отдаём старый общий счётчик LAST_SEEN_ANNOUNCEMENT_NUMBER
    // (клиенты до разделения по типам), чтобы не показать заново уже виденное.
    override fun getLastSeenAnnouncementNumber(type: String): Int =
        sharedpref.getInt(
            "${LAST_SEEN_ANNOUNCEMENT_NUMBER}_$type",
            sharedpref.getInt(LAST_SEEN_ANNOUNCEMENT_NUMBER, -1),
        )

    override fun setLastSeenAnnouncementNumber(type: String, value: Int) {
        editor.putInt("${LAST_SEEN_ANNOUNCEMENT_NUMBER}_$type", value).apply()
    }

    override fun getLastSeenSubscriptionPeriod(userId: String): Long =
        sharedpref.getLong("${LAST_SEEN_SUBSCRIPTION_PERIOD}_$userId", -1L)

    override fun setLastSeenSubscriptionPeriod(userId: String, value: Long) {
        editor.putLong("${LAST_SEEN_SUBSCRIPTION_PERIOD}_$userId", value).apply()
    }

    override fun getSubscriptionPeriodReferralDays(userId: String): Int =
        sharedpref.getInt("${SUBSCRIPTION_PERIOD_REFERRAL_DAYS}_$userId", -1)

    override fun setSubscriptionPeriodReferralDays(userId: String, value: Int) {
        editor.putInt("${SUBSCRIPTION_PERIOD_REFERRAL_DAYS}_$userId", value).apply()
    }

    override fun getPendingPayment(): String? =
        sharedpref.getString(PENDING_PAYMENT, null)

    override fun setPendingPayment(value: String?) {
        if (value == null) editor.remove(PENDING_PAYMENT).apply()
        else editor.putString(PENDING_PAYMENT, value).apply()
    }

    override fun getLastSeenReferralAwardedDays(userId: String): Int =
        sharedpref.getInt("${LAST_SEEN_REFERRAL_AWARDED_DAYS}_$userId", -1)

    override fun setLastSeenReferralAwardedDays(userId: String, value: Int) {
        editor.putInt("${LAST_SEEN_REFERRAL_AWARDED_DAYS}_$userId", value).apply()
    }

    override fun getThemeMode(): String? =
        sharedpref.getString(TOKEN_THEME_MODE, null)

    override fun setThemeMode(value: String) {
        editor.putString(TOKEN_THEME_MODE, value).apply()
    }

    override fun getCurrentRouteBlockOrder(): List<String>? =
        sharedpref.getString(CURRENT_ROUTE_BLOCK_ORDER_KEY, null)
            ?.split(',')
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)

    override fun setCurrentRouteBlockOrder(order: List<String>) {
        editor.putString(CURRENT_ROUTE_BLOCK_ORDER_KEY, order.joinToString(",")).apply()
    }

    private companion object {
        const val SCHEDULE_PATTERNS_KEY = "SCHEDULE_PATTERNS"
        const val LAST_SEEN_ANNOUNCEMENT_NUMBER = "LAST_SEEN_ANNOUNCEMENT_NUMBER"
        const val LAST_SEEN_SUBSCRIPTION_PERIOD = "LAST_SEEN_SUBSCRIPTION_PERIOD"
        const val SUBSCRIPTION_PERIOD_REFERRAL_DAYS = "SUBSCRIPTION_PERIOD_REFERRAL_DAYS"
        const val PENDING_PAYMENT = "PENDING_PAYMENT"
        const val LAST_SEEN_REFERRAL_AWARDED_DAYS = "LAST_SEEN_REFERRAL_AWARDED_DAYS"
        const val TOKEN_THEME_MODE = "TOKEN_THEME_MODE"
        const val WORK_SCHEDULE_PROFILE_KEY = "WORK_SCHEDULE_PROFILE"
        const val CURRENT_ROUTE_BLOCK_ORDER_KEY = "CURRENT_ROUTE_BLOCK_ORDER"
        val schedulePatternsJson = Json { ignoreUnknownKeys = true }
    }
}

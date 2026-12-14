package com.z_company.domain.use_cases

import com.z_company.core.ResultState
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.setting.NightTime
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.repositories.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlin.time.Clock

class SettingsUseCase(private val settingsRepository: SettingsRepository) {

    private val localSettingsEditMutex = Mutex()

    fun getTimeZone(timeZoneInMillis: Long = 0L): String {
        val offsetInMillis = timeZoneInMillis + 10_800_000
        val offset = offsetInMillis.div(3_600_000L)
        return "GMT+$offset"
    }

    fun getOffsetBetweenCurrentTimeZoneAndUsageTimeZone(): Flow<Long> {
        return channelFlow {
            getUserSettingFlow().collect { setting ->
                if (setting.timeZone != 0L) {
                    trySend(setting.timeZone)
                }
                else {
                    trySend(0L)
                }
            }
        }
    }

    fun updateMonthOfYearInUserSetting(monthOfYear: MonthOfYear): Flow<ResultState<Unit>> {
        return settingsRepository.updateMonthOfYearInUserSetting(monthOfYear)
    }

    fun saveNightTime(nightTime: NightTime): Flow<ResultState<Unit>> {
        return settingsRepository.updateNightTime(nightTime)
    }

    suspend fun setStations(stations: List<String>) {
        coroutineScope {
            withContext(Dispatchers.Default) {
                settingsRepository.getFlowSettingsState().collect { result ->
                    if (result is ResultState.Success) {
                        result.data?.let { settings ->
                            val oldStations = settings.stationList
                            val newList = mutableListOf<String>()

                            newList.addAll(stations)
                            newList.addAll(oldStations)

                            val uniqueStationsName: MutableList<String> =
                                newList.filter { it.isNotBlank() }.distinct().toMutableList()

                            settingsRepository.setStations(uniqueStationsName).collect()
                        }
                        this.cancel()
                    }
                }
            }
        }
    }

    /** Заменяет список станций целиком (setStations только дополняет). */
    suspend fun replaceStations(stations: List<String>) {
        settingsRepository.setStations(stations).collect()
    }

    fun setDieselCoefficient(coefficient: Double): Flow<ResultState<Unit>> {
        return settingsRepository.setDieselCoefficient(coefficient)
    }

    fun setWorkStartOffsetMinutes(minutes: Int): Flow<ResultState<Unit>> {
        return settingsRepository.setWorkStartOffsetMinutes(minutes)
    }

    /** Список постоянных локомотивов целиком (выбранный — [PermanentLoco.selected]). */
    fun setPermanentLocos(list: List<PermanentLoco>): Flow<ResultState<Unit>> {
        return settingsRepository.setPermanentLocos(list)
    }

    fun updateSubscriptionPeriod(time: Long): Flow<ResultState<Unit>> {
        return settingsRepository.updateSubscriptionPeriod(time)
    }

    fun setDefaultSettings(currentMonthOfYear: MonthOfYear): Flow<ResultState<Unit>> {
        val setting = UserSettings(
            selectMonthOfYear = currentMonthOfYear
        )
        return settingsRepository.setSettings(setting)
    }

    fun getFlowCurrentSettingsState(): Flow<ResultState<UserSettings>> {
        return settingsRepository.getFlowSettingsState()
    }

    fun getUserSettingFlow(): Flow<UserSettings> {
           return settingsRepository.getUserSettingFlow()
    }

    fun getUserSetting(): UserSettings {
        return settingsRepository.getUserSettings()
    }

    fun setUpdateAt(timestamp: Long): Flow<ResultState<Unit>> {
        return settingsRepository.setUpdateAt(timestamp)
    }

    fun setWorkTimeDefault(timeInMillis: Long): Flow<ResultState<Unit>> {
        return settingsRepository.setWorkTimeDefault(timeInMillis)
    }

    /** Сохраняет как есть (updateAt из [settings]) — для данных с сервера и правок, уже проштампованных [nextUpdateAt]. */
    fun saveSetting(settings: UserSettings): Flow<ResultState<Unit>> {
        return settingsRepository.setSettings(settings)
    }

    /**
     * Сохраняет пользовательскую правку UserSettings и монотонно обновляет
     * updateAt. Серверные загрузки должны по-прежнему идти через [saveSetting],
     * чтобы сохранить метку, присланную сервером.
     */
    fun saveLocalEdit(settings: UserSettings): Flow<ResultState<Unit>> = flow {
        localSettingsEditMutex.lock()
        try {
            val stored = settingsRepository.getUserSettings()
            if (settings.copy(updateAt = stored.updateAt) == stored) {
                emit(ResultState.Success(Unit))
                return@flow
            }

            val stamp = nextUpdateAt(maxOf(stored.updateAt, settings.updateAt))
            emitAll(settingsRepository.setSettings(settings.copy(updateAt = stamp)))
        } finally {
            localSettingsEditMutex.unlock()
        }
    }

    /**
     * Метка локальной правки: строго больше прежней. LWW в SyncManager
     * сравнивает её с серверным `updateAt`, и отстающие часы устройства не
     * должны «состарить» правку относительно только что загруженной версии.
     */
    fun nextUpdateAt(previous: Long): Long =
        maxOf(Clock.System.now().toEpochMilliseconds(), previous + 1)

    fun setCurrentMonthOfYear(monthOfYear: MonthOfYear): Flow<ResultState<Unit>> {
        return settingsRepository.setCurrentMonthOfYear(monthOfYear)
    }

    fun clearLocalUserSettingRepository(): Flow<ResultState<Unit>> {
        return settingsRepository.clearRepository()
    }

    fun setShowBreak(value: Boolean): Flow<ResultState<Unit>> {
        return settingsRepository.setShowBreak(value)
    }

    suspend fun removeStation(value: String) {
        coroutineScope {
            withContext(Dispatchers.Default) {
                settingsRepository.getFlowSettingsState().collect { result ->
                    if (result is ResultState.Success) {
                        result.data?.let { settings ->
                            val oldStations = settings.stationList
                            val newList = mutableListOf<String>()
                            newList.addAll(oldStations)
                            // trim-сравнение: в списке имя могло сохраниться с
                            // пробелами, а вызывающий передаёт уже обрезанное.
                            newList.removeAll { it.trim() == value.trim() }

                            settingsRepository.setStations(newList).collect()
                        }
                        this.cancel()
                    }
                }
            }
        }
    }

    suspend fun removeLocomotiveSeries(value: String) {
        coroutineScope {
            withContext(Dispatchers.Default) {
                settingsRepository.getFlowSettingsState().collect { result ->
                    if (result is ResultState.Success) {
                        result.data?.let { settings ->
                            val oldSeries = settings.locomotiveSeriesList
                            val newList = mutableListOf<String>()
                            newList.addAll(oldSeries)
                            newList.removeAll { it.trim() == value.trim() }
                            settingsRepository.setLocomotiveSeriesList(newList).collect()
                        }
                        this.cancel()
                    }
                }
            }
        }
    }

    suspend fun setLocomotiveSeries(series: String) {
        withContext(Dispatchers.Default) {
            var result = settingsRepository.getFlowSettingsState().first { it is ResultState.Success || it is ResultState.Error }
            var settings = if (result is ResultState.Success) {
                result.data
            } else {
                // Create default settings if not exist
                val defaultSettings = UserSettings() // Adjust with appropriate defaults
                settingsRepository.setSettings(defaultSettings).first { it is ResultState.Success || it is ResultState.Error }
                defaultSettings
            }

            val oldSeries = settings?.locomotiveSeriesList ?: emptyList()
            val newList = mutableListOf<String>()
            newList.add(series)
            newList.addAll(oldSeries)
            val uniqueSeriesName: MutableList<String> =
                newList.filter { it.isNotBlank() }.distinct().toMutableList()
            settingsRepository.setLocomotiveSeriesList(uniqueSeriesName).first { it is ResultState.Success || it is ResultState.Error }
        }
    }

    /** Добавляет пользовательский тип «прочей работы» в список настроек (без дублей). */
    suspend fun setOtherWorkType(type: String) {
        if (type.isBlank()) return
        withContext(Dispatchers.Default) {
            val result = settingsRepository.getFlowSettingsState()
                .first { it is ResultState.Success || it is ResultState.Error }
            val settings = if (result is ResultState.Success) result.data else null
            settings?.let { s ->
                val newList = (listOf(type) + s.otherWorkTypeList)
                    .filter { it.isNotBlank() }
                    .distinct()
                if (newList == s.otherWorkTypeList) return@let
                settingsRepository.setSettings(s.copy(otherWorkTypeList = newList, updateAt = nextUpdateAt(s.updateAt)))
                    .first { it is ResultState.Success || it is ResultState.Error }
            }
        }
    }

    /** Удаляет пользовательский тип «прочей работы» из списка настроек. */
    suspend fun removeOtherWorkType(type: String) {
        withContext(Dispatchers.Default) {
            val result = settingsRepository.getFlowSettingsState()
                .first { it is ResultState.Success || it is ResultState.Error }
            val settings = if (result is ResultState.Success) result.data else null
            settings?.let { s ->
                val newList = s.otherWorkTypeList.filterNot { it == type }
                if (newList == s.otherWorkTypeList) return@let
                settingsRepository.setSettings(s.copy(otherWorkTypeList = newList, updateAt = nextUpdateAt(s.updateAt)))
                    .first { it is ResultState.Success || it is ResultState.Error }
            }
        }
    }

    suspend fun setLocomotiveSeriesList(series: List<String>) {
        withContext(Dispatchers.Default) {
            var result = settingsRepository.getFlowSettingsState().first { it is ResultState.Success || it is ResultState.Error }
            var settings = if (result is ResultState.Success) {
                result.data
            } else {
                // Create default settings if not exist
                val defaultSettings = UserSettings() // Adjust with appropriate defaults
                settingsRepository.setSettings(defaultSettings).first { it is ResultState.Success || it is ResultState.Error }
                defaultSettings
            }

            val oldSeries = settings?.locomotiveSeriesList ?: emptyList()
            val newList = mutableListOf<String>()
            newList.addAll(series)
            newList.addAll(oldSeries)
            val uniqueSeriesName: MutableList<String> =
                newList.filter { it.isNotBlank() }.distinct().toMutableList()
            settingsRepository.setLocomotiveSeriesList(uniqueSeriesName).first { it is ResultState.Success || it is ResultState.Error }
        }
    }
}

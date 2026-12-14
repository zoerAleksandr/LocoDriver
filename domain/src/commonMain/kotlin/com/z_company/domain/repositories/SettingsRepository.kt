package com.z_company.domain.repositories

import com.z_company.core.ResultState
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.setting.NightTime
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.domain.entities.setting.UserSettings
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    fun updateSubscriptionPeriod(time: Long): Flow<ResultState<Unit>>
    fun setDieselCoefficient(value: Double): Flow<ResultState<Unit>>
    fun setWorkStartOffsetMinutes(value: Int): Flow<ResultState<Unit>>
    /** Список постоянных локомотивов целиком (выбранный — [PermanentLoco.selected]). */
    fun setPermanentLocos(list: List<PermanentLoco>): Flow<ResultState<Unit>>
    fun updateMonthOfYearInUserSetting(monthOfYear: MonthOfYear): Flow<ResultState<Unit>>
    fun updateNightTime(nightTime: NightTime): Flow<ResultState<Unit>>
    fun setSettings(userSettings: UserSettings): Flow<ResultState<Unit>>
    fun getFlowSettingsState(): Flow<ResultState<UserSettings>>
    fun getUserSettingFlow(): Flow<UserSettings>
    fun getUserSettings(): UserSettings
    fun setUpdateAt(timestamp: Long): Flow<ResultState<Unit>>
    fun setWorkTimeDefault(timeInMillis: Long): Flow<ResultState<Unit>>
    fun setCurrentMonthOfYear(monthOfYear: MonthOfYear): Flow<ResultState<Unit>>
    fun clearRepository(): Flow<ResultState<Unit>>
    fun setStations(stations: List<String>): Flow<ResultState<Unit>>
    fun getStations(): List<String>
    fun setLocomotiveSeriesList(locomotiveSeries: List<String>): Flow<ResultState<Unit>>
    fun getLocomotiveSeriesList(): List<String>
    fun setShowBreak(value: Boolean): Flow<ResultState<Unit>>
}
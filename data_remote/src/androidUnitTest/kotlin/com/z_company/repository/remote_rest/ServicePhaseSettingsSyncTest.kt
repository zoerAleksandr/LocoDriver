package com.z_company.repository.remote_rest

import com.z_company.core.ResultState
import com.z_company.domain.entities.MonthOfYear
import com.z_company.domain.entities.setting.NightTime
import com.z_company.domain.entities.setting.PermanentLoco
import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.UserSettings
import com.z_company.domain.entities.setting.removeServicePhase
import com.z_company.domain.entities.setting.upsertServicePhase
import com.z_company.domain.repositories.SettingsRepository
import com.z_company.domain.use_cases.SettingsUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Регрессия синхронизации плеч: локальная правка должна продвинуть updateAt,
 * выбрать PUSH по LWW и отправить через SettingManager полный новый список.
 */
class ServicePhaseSettingsSyncTest {
    private val phaseA = ServicePhase(id = "a", departureStation = "Москва", arrivalStation = "Тула", distance = 194)
    private val phaseB = ServicePhase(id = "b", departureStation = "Тула", arrivalStation = "Орёл", distance = 250)
    private val remoteUpdateAt = 1_000L

    @Test
    fun addingPhaseIsPersistedAndUploaded() = runBlocking {
        assertEditIsPushed(
            initialPhases = listOf(phaseA),
            expectedPhases = listOf(phaseA, phaseB),
            edit = { it.upsertServicePhase(phaseB) },
        )
    }

    @Test
    fun editingPhaseIsPersistedAndUploadedWithoutDuplicate() = runBlocking {
        val edited = phaseA.copy(arrivalStation = "Калуга", distance = 188)

        assertEditIsPushed(
            initialPhases = listOf(phaseA, phaseB),
            expectedPhases = listOf(edited, phaseB),
            edit = { it.upsertServicePhase(edited) },
        )
    }

    @Test
    fun deletingLastPhaseUploadsAnEmptyList() = runBlocking {
        assertEditIsPushed(
            initialPhases = listOf(phaseA),
            expectedPhases = emptyList(),
            edit = { it.removeServicePhase(phaseA.id) },
        )
    }

    private suspend fun assertEditIsPushed(
        initialPhases: List<ServicePhase>,
        expectedPhases: List<ServicePhase>,
        edit: (List<ServicePhase>) -> List<ServicePhase>,
    ) {
        val initial = UserSettings(updateAt = remoteUpdateAt, servicePhases = initialPhases)
        val repository = InMemorySettingsRepository(initial)
        val settingsUseCase = SettingsUseCase(repository)
        val sentBodies = mutableListOf<UserSettings>()
        val settingManager = SettingManager(recordingApi(sentBodies))

        assertEquals(SettingsSyncAction.NOOP, SettingsLww.decide(initial.updateAt, remoteUpdateAt))

        val saveState = settingsUseCase.saveLocalEdit(
            initial.copy(servicePhases = edit(initial.servicePhases)),
        ).first { it !is ResultState.Loading }

        assertIs<ResultState.Success<Unit>>(saveState)
        val updated = repository.getUserSettings()
        assertEquals(expectedPhases, updated.servicePhases)
        assertTrue(updated.updateAt > initial.updateAt, "updateAt должен измениться, иначе новое устройство не выберет PUSH")
        assertEquals(SettingsSyncAction.PUSH, SettingsLww.decide(updated.updateAt, remoteUpdateAt))

        val uploadState = settingManager.saveUserSettingInRemote(updated, "Bearer test")
            .first { it !is ResultState.Loading }

        assertIs<ResultState.Success<Unit>>(uploadState)
        assertEquals(listOf(updated), sentBodies)
        assertEquals(expectedPhases, sentBodies.single().servicePhases)

        val jsonPayload = RemoteRestClient.appJson.encodeToString(UserSettings.serializer(), sentBodies.single())
        val decodedPayload = RemoteRestClient.appJson.decodeFromString(UserSettings.serializer(), jsonPayload)
        assertEquals(expectedPhases, decodedPayload.servicePhases)
        if (expectedPhases.isEmpty()) {
            assertTrue(jsonPayload.contains("\"servicePhases\":[]"), "Удаление последнего плеча должно уйти как пустой список")
        }
    }

    private fun recordingApi(sentBodies: MutableList<UserSettings>): RemoteRestApi =
        Proxy.newProxyInstance(
            RemoteRestApi::class.java.classLoader,
            arrayOf(RemoteRestApi::class.java),
        ) { _, method, args ->
            if (method.name == "saveUserSetting") {
                sentBodies += args!![1] as UserSettings
                Unit
            } else {
                throw UnsupportedOperationException("Unexpected API call: ${method.name}")
            }
        } as RemoteRestApi

    private class InMemorySettingsRepository(initial: UserSettings) : SettingsRepository {
        private var current = initial

        override fun setSettings(userSettings: UserSettings): Flow<ResultState<Unit>> {
            current = userSettings
            return success()
        }

        override fun getUserSettings(): UserSettings = current
        override fun getUserSettingFlow(): Flow<UserSettings> = flowOf(current)
        override fun getFlowSettingsState(): Flow<ResultState<UserSettings>> = flowOf(ResultState.Success(current))
        override fun getStations(): List<String> = current.stationList
        override fun getLocomotiveSeriesList(): List<String> = current.locomotiveSeriesList

        override fun updateSubscriptionPeriod(time: Long) = success()
        override fun setDieselCoefficient(value: Double) = success()
        override fun setWorkStartOffsetMinutes(value: Int) = success()
        override fun updateMonthOfYearInUserSetting(monthOfYear: MonthOfYear) = success()
        override fun updateNightTime(nightTime: NightTime) = success()
        override fun setUpdateAt(timestamp: Long) = success()
        override fun setWorkTimeDefault(timeInMillis: Long) = success()
        override fun setCurrentMonthOfYear(monthOfYear: MonthOfYear) = success()
        override fun clearRepository() = success()
        override fun setStations(stations: List<String>) = success()
        override fun setLocomotiveSeriesList(locomotiveSeries: List<String>) = success()
        override fun setShowBreak(value: Boolean) = success()
        override fun setPermanentLocos(list: List<PermanentLoco>) = success()

        private fun success(): Flow<ResultState<Unit>> = flowOf(ResultState.Success(Unit))
    }
}

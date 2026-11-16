package com.z_company.domain.entities.setting

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UserSettingsSerializationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun passengerWagonLengthIsIncludedInJsonAndRestored() {
        val encoded = json.encodeToString(
            UserSettings.serializer(),
            UserSettings(passengerWagonLengthMeters = 25.7),
        )

        assertTrue(encoded.contains("\"passengerWagonLengthMeters\":25.7"))
        assertEquals(
            25.7,
            json.decodeFromString(UserSettings.serializer(), encoded).passengerWagonLengthMeters,
        )
    }

    @Test
    fun missingPassengerWagonLengthUsesBackwardCompatibleDefault() {
        val decoded = json.decodeFromString(UserSettings.serializer(), "{}")

        assertEquals(24.5, decoded.passengerWagonLengthMeters)
    }

    @Test
    fun servicePhaseAddEditAndDeletePayloadRoundTrips() {
        val original = ServicePhase(
            id = "phase-1",
            departureStation = "Москва",
            arrivalStation = "Тула",
            distance = 194,
            intermediateStations = listOf(
                ServicePhaseStation(name = "Серпухов"),
            ),
        )
        val edited = original.copy(arrivalStation = "Калуга", distance = 188)
        val settingsStates = listOf(
            UserSettings(servicePhases = listOf(original)),
            UserSettings(servicePhases = listOf(edited)),
            UserSettings(servicePhases = emptyList()),
        )

        val decodedStates = settingsStates.map { settings ->
            val encoded = json.encodeToString(UserSettings.serializer(), settings)
            json.decodeFromString(UserSettings.serializer(), encoded)
        }

        assertEquals(settingsStates.map { it.servicePhases }, decodedStates.map { it.servicePhases })
    }
}

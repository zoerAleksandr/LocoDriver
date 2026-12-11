package com.z_company.iosapp.viewmodel

import com.z_company.domain.track.SectionTrackInventoryRange
import com.z_company.domain.track.SignalDirectionRange
import com.z_company.domain.track.SignalKind
import com.z_company.domain.track.SignalRules
import com.z_company.domain.track.SignalTrack
import com.z_company.domain.track.TrackSignal
import com.z_company.domain.track.TrainParity
import com.z_company.domain.track.TravelParity
import com.z_company.domain.track.resolveTrackInventory

data class IosProfileRoutingSignal(val km: Double, val track: String, val facing: Int)
data class IosProfileRoutingDirection(val fromKm: Double, val toKm: Double, val evenAxisDir: Int)

/** Thin Swift bridge. The Android domain decides parity and track; iOS supplies only published data. */
object IosProfileTrackResolver {
    fun select(
        axisKm: Double,
        fromKm: Double,
        toKm: Double,
        labels: List<String>,
        baseTrack: String?,
        forwardDefaults: Map<String, String>,
        reverseDefaults: Map<String, String>,
        signals: List<IosProfileRoutingSignal>,
        directions: List<IosProfileRoutingDirection>,
        trainNumber: String?,
        reversed: Boolean,
        manual: String?,
    ): String? {
        if (!axisKm.isFinite() || !fromKm.isFinite() || !toKm.isFinite() ||
            axisKm < fromKm || axisKm >= toKm || labels.isEmpty()) return null
        val trackSignals = signals.mapNotNull { item ->
            val track = when (item.track) { "E" -> SignalTrack.EVEN; "O" -> SignalTrack.ODD; else -> return@mapNotNull null }
            if (!item.km.isFinite() || item.facing !in -1..1) return@mapNotNull null
            TrackSignal(item.km, "", track, SignalKind.PASS, item.facing)
        }
        val rules = directions.mapNotNull {
            if (it.evenAxisDir !in listOf(-1, 1) || !it.fromKm.isFinite() || !it.toKm.isFinite() || it.fromKm >= it.toKm) null
            else SignalDirectionRange(it.fromKm, it.toKm, it.evenAxisDir)
        }
        val parity = when (SignalRules.parity(trackSignals, axisKm, if (reversed) -1 else 1, rules)
            ?: SignalRules.parityOfTrainNumber(trainNumber)) {
            TravelParity.EVEN -> TrainParity.EVEN
            TravelParity.ODD -> TrainParity.ODD
            null -> null
        }
        // Unavailable/alternative geometry is already excluded by the protected display profile.
        val range = SectionTrackInventoryRange(fromKm, toKm, labels, baseTrack, forwardDefaults, reverseDefaults)
        return resolveTrackInventory(range, reversed, parity, manual?.takeIf { it in labels }, directionKnown = true).selected
    }
}

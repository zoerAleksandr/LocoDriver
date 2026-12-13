package com.z_company.repository.remote_rest.tracks

import com.z_company.domain.track.SectionReferenceDirection
import com.z_company.domain.track.SectionReferenceKind
import com.z_company.domain.track.SectionReferenceObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal fun decodeAdvisorReferenceObjects(payload: JsonElement?, lengthKm: Double): List<SectionReferenceObject> {
    if (!lengthKm.isFinite() || lengthKm <= 0.0) return emptyList()
    val rows = payload as? JsonArray ?: return emptyList()
    return rows.asSequence().take(2_000).mapNotNull { item ->
        val row = item as? JsonObject ?: return@mapNotNull null
        val number = (row["km"] as? JsonPrimitive)?.takeUnless { it.isString }
        val km = number?.doubleOrNull?.takeIf { it.isFinite() && it in 0.0..lengthKm } ?: return@mapNotNull null
        val kind = when (row.string("kind")) {
            "ktsm" -> SectionReferenceKind.KTSM
            "neutral_section" -> SectionReferenceKind.NEUTRAL_SECTION
            else -> return@mapNotNull null
        }
        val direction = when {
            "direction" !in row || row["direction"] == JsonNull -> SectionReferenceDirection.BOTH
            else -> when (row.string("direction")) {
                "forward" -> SectionReferenceDirection.FORWARD
                "reverse" -> SectionReferenceDirection.REVERSE
                "both" -> SectionReferenceDirection.BOTH
                else -> return@mapNotNull null
            }
        }
        val label = row.string("label")?.take(160)?.filterNot {
            it < ' ' || it.code in 0x7f..0x9f || it.code in 0x202a..0x202e || it.code in 0x2066..0x2069
        }?.trim()?.takeIf { it.isNotEmpty() }
        val trackLabel = when {
            "trackLabel" !in row || row["trackLabel"] == JsonNull -> null
            else -> row.string("trackLabel")?.trim()?.takeIf { value ->
                value.isNotEmpty() && value.length <= 100 && value.none {
                    it < ' ' || it.code in 0x7f..0x9f || it.code in 0x202a..0x202e || it.code in 0x2066..0x2069
                }
            } ?: return@mapNotNull null
        }
        SectionReferenceObject(km, kind, label, direction, trackLabel)
    }.distinct().sortedBy { it.km }.toList()
}

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

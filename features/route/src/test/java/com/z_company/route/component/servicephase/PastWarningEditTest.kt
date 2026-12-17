package com.z_company.route.component.servicephase

import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PastWarningEditTest {
    private val source = SectionProfile(
        id = "source", name = "source", fromStation = "A", toStation = "B", lengthKm = 10.0, axisHash = "source",
        axis = SectionAxis("source", "source", listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(10.0, 55.09, 37.0))),
        elements = listOf(ProfileElement(0.0, 6.0), ProfileElement(6.0, 10.0, noData = true)),
        kmMarks = listOf(KmMark(0.0, 100.0)),
        stations = emptyList(),
    )
    private val old = TrackWarning(
        id = "warning", sectionId = source.id, startAbsKm = 102.0, endAbsKm = 102.5,
        startRelKm = 2.0, endRelKm = 2.5, type = WarningType.SPEED, speedKmh = 40, note = "", place = "A — B",
    )

    @Test fun metadataCanBeCorrectedOfflineWithoutMovingTheWarning() {
        val edited = old.copy(speedKmh = 55, note = "уточнено")
        assertEquals(edited, preparePastWarningEdit(old, edited, null, emptyList()))
        assertNull(preparePastWarningEdit(old, edited.copy(sectionId = "shown"), null, emptyList()))
        assertNull(preparePastWarningEdit(old, edited.copy(id = "new"), null, emptyList()))
    }

    @Test fun movedWarningRequiresTheOriginalAxisAndRecalculatesBounds() {
        val moved = old.copy(startAbsKm = 103.0, endAbsKm = 103.4)
        assertNull(preparePastWarningEdit(old, moved, null, emptyList()))
        assertNull(preparePastWarningEdit(old, moved, source.copy(id = "shown"), emptyList()))
        val actual = assertNotNull(preparePastWarningEdit(old, moved, source, emptyList()))
        assertEquals(3.0, actual.startRelKm, 1e-8)
        assertEquals(3.4, actual.endRelKm, 1e-8)
    }

    @Test fun unknownKilometrageAndUnverifiedTrackCannotBeSaved() {
        val inGap = old.copy(startAbsKm = 106.3, endAbsKm = 106.5)
        assertNull(preparePastWarningEdit(old, inGap, source, emptyList()))
        assertNull(preparePastWarningEdit(old, old.copy(trackLabel = "II"), source, emptyList()))
    }
}

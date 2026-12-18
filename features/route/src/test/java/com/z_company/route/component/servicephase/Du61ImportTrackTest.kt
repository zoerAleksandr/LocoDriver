package com.z_company.route.component.servicephase

import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SectionTrackInventoryRange
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import org.junit.Assert.*
import org.junit.Test

class Du61ImportTrackTest {
    private val id = "550e8400-e29b-41d4-a716-446655440000"
    private val owner = SectionProfile(
        id, "Участок", "А", "Б", 10.0, "test-axis",
        SectionAxis(id, "test-axis", listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(10.0, 55.09, 37.0))),
        listOf(ProfileElement(0.0, 10.0)), listOf(KmMark(0.0, 100.0)), emptyList(),
        trackRanges = listOf(SectionTrackInventoryRange(1.0, 5.0, listOf("1", "2"), "1")),
    )
    private val restriction = TrackWarning("test", id, null, null, 2.0, 2.1, WarningType.SPEED, 33, "Тест", "Место")

    @Test fun initialArchiveTrackUsesTheFirstNonemptyTrackAndLetsGeneralBeTheFallback() {
        val paths = listOf("1", "2", "3")
        assertEquals(Du61ArchiveInitialTrack(path = "2"),
            du61InitialArchiveTrack(paths, setOf("2", "3"), hasGeneral = true, hasUnknown = false))
        assertEquals(Du61ArchiveInitialTrack(path = "1", general = true),
            du61InitialArchiveTrack(paths, emptySet(), hasGeneral = true, hasUnknown = true))
        assertEquals(Du61ArchiveInitialTrack(path = "1", unknown = true),
            du61InitialArchiveTrack(paths, emptySet(), hasGeneral = false, hasUnknown = true))
        assertEquals(Du61ArchiveInitialTrack(path = "1"),
            du61InitialArchiveTrack(paths, emptySet(), hasGeneral = false, hasUnknown = false))
        assertEquals(Du61ArchiveInitialTrack(),
            du61InitialArchiveTrack(listOf("1"), emptySet(), hasGeneral = true, hasUnknown = false))
    }

    @Test fun selectAllAndClearAffectOnlyVisibleWarnings() {
        val hidden = setOf("other-path")
        val visible = setOf("first", "second")
        assertEquals(hidden + visible, du61ToggleVisibleSelection(hidden + "first", visible))
        assertEquals(hidden, du61ToggleVisibleSelection(hidden + visible, visible))
        assertEquals(hidden, du61ToggleVisibleSelection(hidden, emptySet()))
    }

    @Test fun buildsEmailSubjectWithSelectedScopeOrSourceSection() {
        assertEquals("ДУ-61 по участку Лужская — Луга", du61EmailSubject(" Лужская — Луга ", listOf("Иной участок")))
        assertEquals("ДУ-61 по участку Лужская — Волховстрой", du61EmailSubject(null, listOf("Лужская — Волховстрой", "Лужская — Волховстрой")))
        assertEquals("ДУ-61", du61EmailSubject(" ", emptyList()))
    }

    @Test fun noDirectionForNumberedAndCommonMultiTrackWarnings() {
        assertFalse(du61NeedsImportDirection(restriction.copy(trackLabel = "2"), owner))
        assertFalse(du61NeedsImportDirection(restriction, owner))
        val outsideMultiTrackRange = restriction.copy(startRelKm = 6.0, endRelKm = 6.1)
        assertFalse(du61NeedsImportDirection(outsideMultiTrackRange, owner))
        assertTrue(du61NeedsImportDirection(outsideMultiTrackRange, owner.copy(trackRanges = emptyList())))
    }

    @Test fun fiveSplitCommonImportsAppearTogetherButManualAndForeignEntriesStaySeparate() {
        val sectionId = owner.id
        val neutral = "$sectionId|*|а>б"
        val forward = "$sectionId|+|а>б"
        val reverse = "$sectionId|-|б>а"
        fun imported(number: Int) = restriction.copy(id = java.util.UUID.nameUUIDFromBytes(
            "import-$number".toByteArray()).toString())
        val records = listOf(
            Du61ArchiveEntry(null, imported(0), neutral),
            Du61ArchiveEntry(null, imported(1), neutral),
            Du61ArchiveEntry("а>б", imported(2), forward),
            Du61ArchiveEntry("а>б", imported(3), forward),
            Du61ArchiveEntry("б>а", imported(4), reverse),
            Du61ArchiveEntry("а>б", restriction.copy(id = java.util.UUID.randomUUID().toString()), forward),
            Du61ArchiveEntry("а>б", imported(5).copy(sectionId = "other"), "other|+|а>б"),
        )
        val grouped = du61MergeSplitCommonImports(records).groupBy { it.groupKey }
        assertEquals(5, grouped["section:$sectionId"]?.size)
        assertEquals(setOf(neutral, forward, reverse), grouped["section:$sectionId"]?.map { it.storageKey }?.toSet())
        assertEquals(2, grouped["leg:а>б"]?.size)
        assertFalse(grouped.containsKey("leg:б>а"))
    }

    @Test fun archiveMergesReversedNamesWithoutLosingStoredDirectionsOrOriginalAxes() {
        val first = Du61ArchiveEntry(null, restriction.copy(id = "same"), "$id|*|лужская>будогощь")
        val second = Du61ArchiveEntry("лужская>будогощь",
            restriction.copy(id = "same", sectionId = "second"), "second|+|лужская>будогощь")
        val reverse = second.copy(leg = "будогощь>лужская")
        val duplicate = first.copy(storageKey = "$id|+|лужская>будогощь")
        val unknown1 = first.copy(warning = restriction.copy(sectionId = "unknown-one"))
        val unknown2 = first.copy(warning = restriction.copy(sectionId = "unknown-two"))
        val headings = mapOf(id to "Лужская — Будогощь")
        val names = mapOf("лужская" to "Лужская", "будогощь" to "Будогощь")
        val groups = du61GroupArchiveByTitle(listOf(first, second, reverse, duplicate, unknown1, unknown2), headings, names)
        assertEquals(3, groups.size)
        assertEquals(listOf(first, second, reverse), groups["title:будогощь>лужская"])
        assertEquals("Лужская - Будогощь", du61ArchiveGroupTitle(listOf(reverse, first), headings, names))
        assertEquals("лужская>будогощь", du61ArchiveDirection(second, emptyList()))
        assertEquals("будогощь>лужская", du61ArchiveDirection(reverse, listOf("1")))
        assertNull(du61ArchiveDirection(reverse, listOf("1", "2")))
        assertNull(du61ArchiveDirection(first, emptyList()))
        assertEquals(listOf(unknown1), groups["section:unknown-one"])
        assertEquals(listOf(unknown2), groups["section:unknown-two"])
    }

    @Test fun showsExplicitOrVerifiedAxisKilometersAndPickets() {
        assertNull(du61TransferBounds(restriction))
        assertEquals("102 км 1 пк — 102 км 2 пк", du61TransferBounds(restriction.copy(trackLabel = "2"), owner))
        assertEquals("68 км 1 пк — 68 км 2 пк", du61TransferBounds(restriction.copy(startAbsKm = 68.0, endAbsKm = 68.1)))
    }
}

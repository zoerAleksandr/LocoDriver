package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class AlternativeRouteTest {
    private fun section(id: String, length: Double, grade: Double) = SectionProfile(
        id, id, "", "", length, id,
        SectionAxis(id, id, listOf(AxisPoint(0.0, 55.0, 30.0), AxisPoint(length, 55.1, 30.1))),
        listOf(ProfileElement(0.0, length, grade)), listOf(KmMark(0.0, 100.0)), emptyList(),
    )

    @Test fun virtual_section_clips_track_inventory_and_reverses_defaults() {
        val range = SectionTrackInventoryRange(2.0, 8.0, listOf("1", "2"), "2", mapOf("even" to "2"), mapOf("odd" to "1"))
        val base = section("base", 10.0, 1.0).copy(trackRanges = listOf(range))
        val edge = GraphEdge("edge", base.id, 0.0, 10.0, "a", "b", 10.0)
        val result = assertNotNull(VirtualSection.compose(listOf(EdgeTraversal(edge, 9.0, 5.0)), mapOf(base.id to base)))
        val actual = result.trackRanges.single()
        assertEquals(1.0, actual.fromKm)
        assertEquals(4.0, actual.toKm)
        assertEquals(mapOf("odd" to "1"), actual.forwardDefaults)
        assertEquals(mapOf("even" to "2"), actual.reverseDefaults)
    }

    @Test
    fun different_length_and_mileage_in_both_directions() {
        val base = section("base", 10.0, 1.0)
        val track = section("3", 3.0, 5.0).copy(axis = SectionAxis("3", "3", listOf(
            AxisPoint(0.0, 55.02, 30.02), AxisPoint(3.0, 55.04, 30.04),
        )))
        val alternative = AlternativeRoute("divergence", 2.0, 4.0, track)
        val forward = assertNotNull(AlternativeRouteComposer.compose(base, alternative, false))
        assertEquals(11.0, forward.lengthKm, 1e-9)
        assertEquals(100.0, KmMarks.toAbs(forward.kmMarks, 2.0)!!, 1e-9)
        // после слияния подписи продолжаются по доку пути (выход 103), а не базы (104)
        assertEquals(103.0, KmMarks.toAbs(forward.kmMarks, 5.0)!!, 1e-9)
        val reverse = assertNotNull(AlternativeRouteComposer.compose(base, alternative, true))
        assertEquals(11.0, reverse.lengthKm, 1e-9)
        assertEquals(103.0, KmMarks.toAbs(reverse.kmMarks, 6.0)!!, 1e-9)
        assertEquals(-5.0, reverse.elements.first { it.startKm == 6.0 }.gradePermille, 1e-9)
        assertNull(AlternativeRouteComposer.compose(base, alternative.copy(profile = section("other", 3.0, 5.0)), false))
    }

    @Test
    fun track_exit_doc_continues_after_merge_instead_of_jumping_back() {
        // Юдино—Сергач, зона Тюрлема—Свияжск: база калибрована (1 км дока = 1.0275 км оси), линия пути —
        // ровно 1000 м, и док пути на слиянии опережает док базы. После зоны весь километраж базы
        // сдвигается на эту разницу — номера идут дальше (…705.0 → 705.1), а не прыгают назад
        // (регресс: сдвиг «на разницу длин» давал 705.0 → 704.87).
        val baseMarks = (0..12).map { KmMark(it * 1.0275, 700.0 + it) }
        val base = section("base", 12.0, 1.0).copy(kmMarks = baseMarks)
        // концы ветки — точно на базовой оси (гейт стыка 75 м)
        val branch = section("track-2", 3.2, 5.0).copy(
            axis = SectionAxis("track-2", "track-2", listOf(
                AxisPoint(0.0, 55.0 + 0.2 / 12.0, 30.0 + 0.2 / 12.0),
                AxisPoint(3.2, 55.0 + 0.5 / 12.0, 30.0 + 0.5 / 12.0))),
            kmMarks = listOf(KmMark(0.5, 702.0), KmMark(1.5, 703.0), KmMark(2.5, 704.0), KmMark(3.2, 705.0)))
        val route = AlternativeRoute("d", 2.0, 5.0, branch)
        val baseExitDoc = 704.0 + (5.0 - 4 * 1.0275) / 1.0275
        val shift = 705.0 - baseExitDoc

        val forward = assertNotNull(AlternativeRouteComposer.compose(base, route, false))
        assertEquals(12.2, forward.lengthKm, 1e-9)
        // слияние (ось маршрута 5.2): док линии пути 705.0, дальше база продолжает с этим же сдвигом
        assertEquals(705.0, KmMarks.toAbs(forward.kmMarks, 5.2)!!, 1e-6)
        assertEquals(706.0 + shift, KmMarks.toAbs(forward.kmMarks, 6.365)!!, 1e-6)
        val docs = (400..650 step 2).map { KmMarks.toAbs(forward.kmMarks, it / 100.0)!! }
        assertTrue(docs.zipWithNext().all { (a, b) -> b >= a - 1e-9 }, "километраж после слияния монотонен: $docs")

        val reverse = assertNotNull(AlternativeRouteComposer.compose(base, route, true))
        assertEquals(705.0, KmMarks.toAbs(reverse.kmMarks, 7.0)!!, 1e-6)
        assertEquals(706.0 + shift, KmMarks.toAbs(reverse.kmMarks, 5.835)!!, 1e-6)
        val docsRev = (85 downTo 55 step 2).map { KmMarks.toAbs(reverse.kmMarks, it / 10.0)!! }
        assertTrue(docsRev.zipWithNext().all { (a, b) -> b >= a - 1e-9 }, "обратный вид: километраж монотонен: $docsRev")
    }

    @Test fun permanent_speeds_follow_each_axis_in_both_directions() {
        val base = section("base", 10.0, 1.0).copy(permanentSpeeds = listOf(PermanentSpeedRange("3", 0.0, 10.0, 80)))
        val branch = section("3", 3.0, 5.0).copy(
            axis = SectionAxis("3", "3", listOf(AxisPoint(0.0, 55.02, 30.02), AxisPoint(3.0, 55.04, 30.04))),
            permanentSpeeds = listOf(PermanentSpeedRange("3", 0.5, 2.0, 60)))
        val route = AlternativeRoute("divergence", 2.0, 4.0, branch)
        val forward = assertNotNull(AlternativeRouteComposer.compose(base, route, false))
        assertEquals(listOf(0.0 to 2.0, 2.5 to 4.0, 5.0 to 11.0), forward.permanentSpeeds.map { it.fromKm to it.toKm })
        assertNull(permanentSpeedForOccupiedRange(forward.permanentSpeeds, "3", PermanentSpeedCategory.FREIGHT, 1.9, 2.6))
        val reverse = assertNotNull(AlternativeRouteComposer.compose(base, route, true))
        assertEquals(listOf(0.0 to 6.0, 7.0 to 8.5, 9.0 to 11.0), reverse.permanentSpeeds.map { it.fromKm to it.toKm })
    }

    @Test fun specified_track_profile_overrides_shared_profile_without_filling_unknowns() {
        val base = section("base", 10.0, 1.0).copy(trackRanges = listOf(
            SectionTrackInventoryRange(0.0, 10.0, listOf("1", "2"), "2", sharedProfile = true)))
        val branch = section("first", 2.0, 5.0).copy(
            axis = SectionAxis("first", "first", listOf(AxisPoint(0.0, 55.02, 30.02), AxisPoint(2.0, 55.04, 30.04))),
            elements = listOf(ProfileElement(0.0, 1.0, 5.0), ProfileElement(1.0, 2.0, noData = true)))
        val result = assertNotNull(AlternativeRouteComposer.compose(base, AlternativeRoute("first", 2.0, 4.0, branch), false))
        assertEquals(1.0, result.elements.first { it.startKm == 0.0 }.gradePermille)
        assertEquals(5.0, result.elements.first { it.startKm == 2.0 }.gradePermille)
        assertTrue(result.elements.first { it.startKm == 3.0 }.noData)
        assertEquals(1.0, result.elements.first { it.startKm == 4.0 }.gradePermille)
    }

    @Test
    fun virtual_section_keeps_divergence_and_reverses_rules() {
        val track = section("3", 3.0, 5.0)
        val choice = TrackChoice("3", "3", setOf(TrainParity.ODD))
        val forward = TrackChoiceRules(listOf(choice), mapOf(TrainParity.ODD to "3"))
        val reverse = TrackChoiceRules(emptyList())
        val div = SectionTrackDivergence("d", 2.0, 4.0,
            mapOf("3" to AlternativeRoute("3", 2.0, 4.0, track)), forward, reverse)
        val base = section("base", 10.0, 1.0).copy(trackDivergences = listOf(div))
        val edge = GraphEdge("edge", base.id, 0.0, 10.0, "a", "b", 10.0)
        val result = assertNotNull(VirtualSection.compose(listOf(EdgeTraversal(edge, 10.0, 0.0)), mapOf(base.id to base)))
        val mapped = result.trackDivergences.single()
        assertEquals(6.0, mapped.fromKm, 1e-9)
        assertEquals(8.0, mapped.toKm, 1e-9)
        assertEquals(reverse, mapped.forward)
        assertEquals(forward, mapped.reverse)
        assertEquals(-5.0, mapped.tracks.getValue("3").profile.elements.single().gradePermille, 1e-9)
        assertNull(VirtualSection.compose(listOf(EdgeTraversal(edge, 3.0, 10.0)), mapOf(base.id to base)))
    }

    @Test
    fun choice_uses_local_defaults_only_when_parity_is_known() {
        val track = section("3", 3.0, 1.0)
        val choices = listOf("3", "4").map { TrackChoice(it, it, TrainParity.entries.toSet()) }
        val rules = TrackChoiceRules(choices, mapOf(TrainParity.EVEN to "4", TrainParity.ODD to "3"))
        val div = SectionTrackDivergence("d", 2.0, 4.0,
            choices.associate { it.id to AlternativeRoute(it.id, 2.0, 4.0, track) }, rules, rules)
        val base = section("base", 10.0, 1.0).copy(trackDivergences = listOf(div))
        assertEquals("4", upcomingTrackChoice(base, 1.0, false, TrainParity.EVEN)?.selected?.id)
        assertNull(upcomingTrackChoice(base, 1.0, false, null)?.selected)
        assertEquals("3", upcomingTrackChoice(base, 1.0, false, TrainParity.EVEN, mapOf("d" to "3"))?.selected?.id)
        assertEquals(1.0, upcomingTrackChoice(base, 5.0, true, TrainParity.ODD)!!.distanceKm, 1e-9)
        assertNull(upcomingTrackChoice(base, 5.0, false, TrainParity.ODD))
        assertTrue(upcomingTrackChoice(base, 1.0, false, null)!!.choices.size == 2)
        val blocked = div.copy(forward = TrackChoiceRules(emptyList()))
        val later = div.copy(id = "later", fromKm = 5.0, toKm = 7.0)
        val withBlocked = base.copy(trackDivergences = listOf(blocked, later))
        val next = assertNotNull(upcomingTrackChoice(withBlocked, 1.0, false, TrainParity.EVEN))
        assertEquals("d", next.divergence.id)
        assertTrue(next.choices.isEmpty())
    }

    @Test
    fun selection_survives_until_reliable_exit() {
        val rules = TrackChoiceRules(listOf(TrackChoice("3", "3", TrainParity.entries.toSet())))
        val div = SectionTrackDivergence("d", 2.0, 4.0, emptyMap(), rules, rules)
        val base = section("base", 10.0, 1.0).copy(trackDivergences = listOf(div))
        val active = ActiveTrackChoice("base", "d", "3", false)
        assertFalse(hasExitedTrackDivergence(active, base, 4.3, 50.0, 10.0))
        assertFalse(hasExitedTrackDivergence(active, base, 4.3, 5.0, null))
        assertFalse(hasExitedTrackDivergence(active, base, 4.05, 5.0, 10.0))
        assertTrue(hasExitedTrackDivergence(active, base, 4.3, 5.0, 10.0))
        assertTrue(hasExitedTrackDivergence(active.copy(reversed = true), base, 1.8, 5.0, 10.0))
    }

    @Test
    fun strict_track_marks_never_compress_pickets() {
        val marks = listOf(KmMark(0.0, 730.0, strict = true), KmMark(1.0, 731.05, strict = true))
        assertEquals(730.5, KmMarks.toAbs(marks, 0.5)!!, 1e-9)
        assertEquals(731.05, KmMarks.toAbs(marks, 1.0)!!, 1e-9)
        val ticks = KmGrid.ticks(marks, 0.0, 0.95)
        assertTrue(ticks.zipWithNext().all { (a, b) -> kotlin.math.abs((b.axisKm - a.axisKm) - 0.1) < 1e-9 })
    }

    @Test
    fun coordinator_handles_approach_restart_train_change_and_exit() {
        val alternative = section("track", 3.0, 5.0).copy(axis = SectionAxis("track", "hash", listOf(
            AxisPoint(0.0, 55.02, 30.02), AxisPoint(1.5, 55.05, 30.03), AxisPoint(3.0, 55.04, 30.04),
        )))
        val choices = listOf("3", "4").map { TrackChoice(it, it, TrainParity.entries.toSet()) }
        val rules = TrackChoiceRules(choices, mapOf(TrainParity.EVEN to "4", TrainParity.ODD to "3"))
        val divergence = SectionTrackDivergence("d", 2.0, 4.0,
            choices.associate { it.id to AlternativeRoute(it.id, 2.0, 4.0, alternative) }, rules, rules)
        val base = section("base", 10.0, 1.0).copy(trackDivergences = listOf(divergence))
        fun update(lat: Double, lon: Double, parity: TrainParity, number: String, prior: ActiveTrackChoice? = null, known: Boolean = true) =
            TrackChoiceCoordinator.update(base, lat, lon, 10.0, false, known, parity, "train", number, prior)

        val approach = update(55.01, 30.01, TrainParity.EVEN, "2")
        assertEquals("4", approach.active?.trackId)
        val changedTrain = update(55.01, 30.01, TrainParity.ODD, "3", approach.active)
        assertEquals("3", changedTrain.active?.trackId)
        val midway = update(55.05, 30.03, TrainParity.ODD, "3", changedTrain.active)
        assertEquals("3", midway.active?.trackId)
        val restarted = update(55.05, 30.03, TrainParity.ODD, "3")
        assertNull(restarted.active)
        assertTrue(restarted.unresolvedInside)
        assertEquals(2, restarted.choices.size)
        assertTrue(update(55.05, 30.03, TrainParity.ODD, "3", known = false).unresolvedInside)
        assertNull(update(55.042, 30.042, TrainParity.ODD, "3", changedTrain.active).active)
        val reverseApproach = TrackChoiceCoordinator.update(base, 55.05, 30.05, 10.0, true, true,
            TrainParity.ODD, "train", "3", null)
        assertEquals("3", reverseApproach.active?.trackId)
        val onlyFour = TrackChoiceRules(listOf(choices[1]))
        val changed = base.copy(trackDivergences = listOf(divergence.copy(forward = onlyFour)))
        val unavailable = TrackChoiceCoordinator.update(changed, 55.01, 30.01, 10.0, false, true,
            TrainParity.ODD, "train", "3", changedTrain.active)
        assertEquals("4", unavailable.active?.trackId)
    }
}

package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WarningPassTrackerTest {
    private fun speed(from: Double, to: Double, type: WarningType = WarningType.SPEED) = ResolvedWarning(
        TrackWarning("w", "s", null, null, from, to, type, if (type == WarningType.SPEED) 40 else null, "", "ПЕР"),
        from, to,
    )

    @Test
    fun speed_limit_enter_by_head_exit_by_tail() {
        val t = WarningPassTracker()
        val r = speed(10.0, 11.0)
        val len = 0.8 // поезд 800 м
        assertEquals(emptyList(), t.update(r, 9.0, 1, len))
        assertEquals(listOf(WarningEvent.ENTER), t.update(r, 10.05, 1, len))
        assertEquals(emptyList(), t.update(r, 10.9, 1, len))
        // голова за зоной, хвост ещё внутри (11.2 - 0.8 = 10.4)
        assertEquals(emptyList(), t.update(r, 11.2, 1, len))
        assertEquals(emptyList(), t.update(r, 11.7, 1, len))
        assertEquals(listOf(WarningEvent.EXIT), t.update(r, 11.8, 1, len))
        assertEquals(emptyList(), t.update(r, 12.5, 1, len))
    }

    @Test
    fun reverse_direction_mirrors() {
        val t = WarningPassTracker()
        val r = speed(10.0, 11.0)
        assertEquals(emptyList(), t.update(r, 12.0, -1, 0.5))
        assertEquals(listOf(WarningEvent.ENTER), t.update(r, 10.95, -1, 0.5))
        assertEquals(emptyList(), t.update(r, 9.8, -1, 0.5))
        assertEquals(listOf(WarningEvent.EXIT), t.update(r, 9.5, -1, 0.5))
    }

    @Test
    fun other_types_only_enter() {
        val t = WarningPassTracker()
        val r = speed(10.0, 11.0, WarningType.PANTOGRAPH)
        assertEquals(emptyList(), t.update(r, 9.0, 1, 0.5))
        assertEquals(listOf(WarningEvent.ENTER), t.update(r, 10.1, 1, 0.5))
        assertEquals(emptyList(), t.update(r, 11.9, 1, 0.5))
    }

    @Test
    fun short_zone_jump_gives_both_events_and_no_length_means_head_exit() {
        val t = WarningPassTracker()
        val r = speed(10.0, 10.1)
        assertEquals(emptyList(), t.update(r, 9.9, 1, null))
        assertEquals(listOf(WarningEvent.ENTER, WarningEvent.EXIT), t.update(r, 10.2, 1, null))
    }

    @Test
    fun first_sight_inside_announces_enter_after_zone_silent() {
        val a = WarningPassTracker()
        assertEquals(listOf(WarningEvent.ENTER), a.update(speed(10.0, 11.0), 10.5, 1, 0.3))
        val b = WarningPassTracker()
        assertEquals(emptyList(), b.update(speed(10.0, 11.0), 12.0, 1, 0.3))
        assertEquals(emptyList(), b.update(speed(10.0, 11.0), 13.0, 1, 0.3))
    }

    @Test
    fun reset_starts_over_and_texts() {
        val t = WarningPassTracker()
        val r = speed(10.0, 11.0)
        t.update(r, 10.5, 1, 0.2)
        t.reset()
        assertEquals(listOf(WarningEvent.ENTER), t.update(r, 10.6, 1, 0.2))
        assertEquals("Ограничение скорости на 40", r.warning.spokenEnter())
        assertEquals("Конец ограничения скорости на 40", r.warning.spokenExit())
        assertEquals("Через 500 метров ограничение скорости на 40", r.warning.spoken(500))
        val p = speed(10.0, 11.0, WarningType.PANTOGRAPH).warning
        assertEquals("Опустите токоприёмники", p.spokenEnter())
        assertNull(p.spokenExit())
    }

    @Test
    fun is_done_after_exit_and_for_zone_behind() {
        val t = WarningPassTracker()
        val r = speed(10.0, 11.0)
        assertEquals(false, t.isDone("w"))
        t.update(r, 10.5, 1, 0.2)
        assertEquals(false, t.isDone("w"))
        t.update(r, 11.5, 1, 0.2)
        assertEquals(true, t.isDone("w"))
        val behind = WarningPassTracker()
        behind.update(r, 12.0, 1, 0.2)
        assertEquals(true, behind.isDone("w"))
    }

    @Test
    fun speech_queue_orders_enter_ahead_exit_no_more() {
        val q = WarningSpeechQueue()
        q.add(WarnPhrase(emptyList(), WARNING_SPEECH_NO_MORE), WarningSpeechPriority.NO_MORE)
        q.add(WarnPhrase(emptyList(), "выход"), WarningSpeechPriority.EXIT)
        q.add(WarnPhrase(emptyList(), "впереди 1"), WarningSpeechPriority.AHEAD)
        q.add(WarnPhrase(emptyList(), "заход"), WarningSpeechPriority.ENTER)
        q.add(WarnPhrase(emptyList(), "впереди 2"), WarningSpeechPriority.AHEAD)
        q.add(WarnPhrase(emptyList(), "впереди 1"), WarningSpeechPriority.AHEAD) // дубль не добавляется
        assertEquals(
            listOf("заход", "впереди 1", "впереди 2", "выход", WARNING_SPEECH_NO_MORE),
            generateSequence { q.poll() }.toList().map { it.phrase.text },
        )
        assertNull(q.poll())
    }

    @Test
    fun first_fix_with_head_past_zone_still_waits_for_tail_in_both_directions() {
        for (direction in listOf(1, -1)) {
            val tracker = WarningPassTracker()
            val zones = listOf(speed(10.0, 11.0))
            val partial = if (direction > 0) 11.2 else 9.8
            val clear = if (direction > 0) 11.6 else 9.4
            assertEquals(WarningPassTracker.Events(emptyList(), false), tracker.updateAll(zones, partial, direction, 0.5))
            val events = tracker.updateAll(zones, clear, direction, 0.5)
            assertEquals(listOf(WarningEvent.EXIT), events.passages.map { it.second })
            assertEquals(true, events.noMore)
            assertEquals(WarningPassTracker.Events(emptyList(), false), tracker.updateAll(zones, clear, direction, 0.5))
        }
    }

    @Test
    fun no_more_waits_for_later_warning_and_is_silent_when_starting_after_all_zones() {
        val first = speed(10.0, 11.0)
        val second = speed(12.0, 13.0, WarningType.PANTOGRAPH).let { it.copy(warning = it.warning.copy(id = "next")) }
        val zones = listOf(first, second)
        val tracker = WarningPassTracker()
        tracker.updateAll(zones, 10.5, 1, 0.2)
        assertEquals(false, tracker.updateAll(zones, 11.5, 1, 0.2).noMore)
        assertEquals(true, tracker.updateAll(zones, 12.1, 1, 0.2).noMore)
        assertEquals(false, tracker.updateAll(zones, 12.2, 1, 0.2).noMore)
        assertEquals(false, WarningPassTracker().updateAll(zones, 14.0, 1, 0.2).noMore)
    }

    @Test
    fun stopping_preserves_exit_and_no_more_but_drops_stale_approach() {
        val queue = WarningSpeechQueue()
        val exit = WarnPhrase(emptyList(), "выход")
        queue.add(exit, WarningSpeechPriority.EXIT)
        val playing = queue.poll()
        queue.add(WarnPhrase(emptyList(), "впереди"), WarningSpeechPriority.AHEAD)
        queue.add(WarnPhrase(emptyList(), WARNING_SPEECH_NO_MORE), WarningSpeechPriority.NO_MORE)
        queue.retainCompletion(playing)
        queue.retainCompletion(null)
        assertEquals(listOf("выход", WARNING_SPEECH_NO_MORE),
            generateSequence { queue.poll() }.map { it.phrase.text }.toList())
    }

    @Test
    fun chart_label_is_speed_number_or_text() {
        assertEquals("40", speed(10.0, 11.0).warning.chartLabel)
        assertEquals("опустить токоприёмники", speed(10.0, 11.0, WarningType.PANTOGRAPH).warning.chartLabel)
    }
}

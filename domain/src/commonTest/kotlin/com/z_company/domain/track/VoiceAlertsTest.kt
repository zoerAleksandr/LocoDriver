package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceAlertsTest {
    private fun cat(distanceM: Int = 1500, repeat: VoiceRepeat): VoiceCategorySettings =
        VoiceCategorySettings(enabled = true, distanceM = distanceM, repeat = repeat)

    // --- VoiceRepeatState: Once ---
    @Test fun onceSpeaksOnlyFirstTime() {
        val s = VoiceRepeatState(cat(1000, VoiceRepeat.Once))
        assertTrue(s.shouldSpeak(0, 900.0))
        assertFalse(s.shouldSpeak(1000, 800.0))
        // ушёл за зону (сброс), снова вошёл — говорит заново
        assertFalse(s.shouldSpeak(2000, 2000.0))
        assertTrue(s.shouldSpeak(3000, 900.0))
        assertFalse(s.shouldSpeak(4000, 500.0))
    }

    // --- Time ---
    @Test fun timeRepeatsEveryInterval() {
        val s = VoiceRepeatState(cat(1500, VoiceRepeat.Time(30)))
        assertTrue(s.shouldSpeak(0, 1400.0))
        assertFalse(s.shouldSpeak(10_000, 1200.0))
        assertTrue(s.shouldSpeak(30_100, 1000.0))
        assertFalse(s.shouldSpeak(40_000, 900.0))
        assertTrue(s.shouldSpeak(60_500, 800.0))
    }

    @Test fun timeZeroSpeaksOnlyOnce() {
        val s = VoiceRepeatState(cat(1500, VoiceRepeat.Time(0)))
        assertTrue(s.shouldSpeak(0, 1400.0))
        assertFalse(s.shouldSpeak(60_000, 1300.0))
    }

    // --- Distance steps ---
    @Test fun distanceSpeaksAtEntryAndSteps() {
        val s = VoiceRepeatState(cat(1500, VoiceRepeat.Distance(listOf(500, 200))))
        assertTrue(s.shouldSpeak(0, 1400.0))   // вход в зону
        assertFalse(s.shouldSpeak(100, 1000.0))
        assertTrue(s.shouldSpeak(200, 500.0))  // шаг 1
        assertFalse(s.shouldSpeak(300, 400.0))
        assertTrue(s.shouldSpeak(400, 200.0))  // шаг 2
        assertFalse(s.shouldSpeak(500, 150.0))
    }

    @Test fun nearbyObjectAtStartupSkipsAlreadyReachedSteps() {
        val s = VoiceRepeatState(cat(1500, VoiceRepeat.Distance(listOf(1000, 500, 200))))
        assertTrue(s.shouldSpeak(0, 350.0))
        assertFalse(s.shouldSpeak(1000, 350.0))
        assertFalse(s.shouldSpeak(2000, 300.0))
        assertTrue(s.shouldSpeak(3000, 200.0))
        assertFalse(s.shouldSpeak(4000, 190.0))
    }

    @Test fun oneFixCrossingSeveralStepsGivesOneRepeat() {
        val s = VoiceRepeatState(cat(1500, VoiceRepeat.Distance(listOf(1000, 500, 200))))
        assertTrue(s.shouldSpeak(0, 1400.0))
        assertTrue(s.shouldSpeak(1000, 450.0))
        assertFalse(s.shouldSpeak(2000, 400.0))
        assertTrue(s.shouldSpeak(3000, 190.0))
        assertFalse(s.shouldSpeak(4000, 100.0))
    }

    @Test fun initialPhraseCanAlreadyNameTheNextDistanceStep() {
        val s = VoiceRepeatState(cat(1500, VoiceRepeat.Distance(listOf(500, 200))))
        assertTrue(s.shouldSpeak(0, 510.0))
        assertFalse(s.shouldSpeak(1000, 500.0))
        assertTrue(s.shouldSpeak(2000, 190.0))
    }

    @Test fun alertsRequireKnownMovementSpeed() {
        assertFalse(VoiceTriggers.canAnnounce(null))
        assertFalse(VoiceTriggers.canAnnounce(Double.NaN))
        assertFalse(VoiceTriggers.canAnnounce(0.0))
        assertFalse(VoiceTriggers.canAnnounce(4.9))
        assertTrue(VoiceTriggers.canAnnounce(5.0))
        assertTrue(VoiceTriggers.canAnnounce(40.0))
    }

    // --- пауза GPS-фиксов на ходу не обрывает начатую фразу ---
    @Test fun fixGapKeepsPhraseOnlyAtSpeed() {
        assertFalse(VoiceTriggers.keepsSpeakingAcrossFixGap(null))
        assertFalse(VoiceTriggers.keepsSpeakingAcrossFixGap(Double.NaN))
        assertFalse(VoiceTriggers.keepsSpeakingAcrossFixGap(4.9))
        assertFalse(VoiceTriggers.keepsSpeakingAcrossFixGap(29.9))
        assertTrue(VoiceTriggers.keepsSpeakingAcrossFixGap(30.0))
        assertTrue(VoiceTriggers.keepsSpeakingAcrossFixGap(80.0))
    }

    // --- повтор оборванной фразы - после уверенного движения ---
    @Test fun replayWaitsForStableMovement() {
        assertFalse(VoiceTriggers.readyToReplay(null, 10_000))
        assertFalse(VoiceTriggers.readyToReplay(0L, 1_999))
        assertTrue(VoiceTriggers.readyToReplay(0L, 2_000))
        assertTrue(VoiceTriggers.readyToReplay(0L, 9_999))
    }

    // --- защита от «заикания»: одна и та же фраза не перезапускается снова и снова ---
    @Test fun sameMessageIsStartedAtMostTwiceUntilItFinishes() {
        val g = WarningRepeatGuard()
        assertTrue(g.allows("m", 0)); g.started("m", 0)              // первое начало
        assertTrue(g.allows("m", 1_000)); g.started("m", 5_000)      // оборвалась - единственный повтор
        assertFalse(g.allows("m", 9_000))                            // оборвалась снова - молчим
        assertFalse(g.allows("m", 30_000))
        g.finished("m")                                              // другая попытка прозвучала целиком - счёт с нуля
        assertTrue(g.allows("m", 40_000))
        assertEquals(0, g.unfinished("m", 40_000))
    }

    @Test fun repeatBlockExpiresAndDoesNotAffectOtherMessages() {
        val g = WarningRepeatGuard()
        g.started("a", 0); g.started("a", 3_000)
        assertTrue(g.allows("b", 4_000))
        assertEquals(2, g.unfinished("a", 10_000))
        assertFalse(g.allows("a", 63_000))                           // 60 с после последнего начала ещё не прошло
        assertTrue(g.allows("a", 63_001))                            // минута без попыток - можно снова
    }

    @Test fun distanceResetsWhenOutOfZone() {
        val s = VoiceRepeatState(cat(1000, VoiceRepeat.Distance(listOf(500))))
        assertTrue(s.shouldSpeak(0, 900.0))
        assertTrue(s.shouldSpeak(10, 2000.0).not())
        // снова вошёл — говорит как первый раз
        assertTrue(s.shouldSpeak(20, 800.0))
    }

    @Test fun interruptedSpeechKeepsItsCompletionCallback() {
        var played = false
        val speech = WarningSpeech(
            WarnPhrases.text("Проба тормозов"), WarningSpeechPriority.ENTER, "brake-intro",
            shouldPlay = { !played }, onPlayed = { played = true },
        )
        val queue = WarningSpeechQueue()
        queue.add(speech)

        val interrupted = queue.retainCompletion(null).single()
        assertEquals(speech, interrupted)
        assertFalse(played)
        queue.add(interrupted)
        requireNotNull(queue.poll()).onPlayed?.invoke()
        assertTrue(played)
    }

    // --- доступные шаги повторов (решение владельца) ---
    @Test fun changingLeadDistanceKeepsRepeatsOff() {
        val settings = VoiceTriggers.withLeadDistance(cat(1500, VoiceRepeat.Once), 1000)
        assertEquals(1000, settings.distanceM)
        assertEquals(VoiceRepeat.Once, settings.repeat)
        val state = VoiceRepeatState(settings)
        assertTrue(state.shouldSpeak(0L, 950.0))
        assertFalse(state.shouldSpeak(30_000L, 500.0))
        assertFalse(state.shouldSpeak(60_000L, 200.0))
    }

    @Test fun changingLeadDistanceKeepsTimeModeAndResetsOnlyDistanceSteps() {
        val time = VoiceRepeat.Time(30)
        assertEquals(time, VoiceTriggers.withLeadDistance(cat(1500, time), 500).repeat)
        val distance = VoiceRepeat.Distance(listOf(1000, 500))
        assertEquals(VoiceRepeat.Distance(listOf(200)), VoiceTriggers.withLeadDistance(cat(1500, distance), 500).repeat)
        assertEquals(distance, VoiceTriggers.withLeadDistance(cat(1500, distance), 1500).repeat)
    }

    @Test fun repeatOptionsByMainDistance() {
        assertEquals(listOf(500, 1000, 1500, 2000, 3000), VoiceTriggers.leadOptions())
        assertEquals(listOf(200), VoiceTriggers.repeatOptions(500))
        assertEquals(listOf(500, 300), VoiceTriggers.repeatOptions(1000))
        assertEquals(listOf(1000, 500, 300), VoiceTriggers.repeatOptions(1500))
        assertEquals(listOf(1500, 1000, 500), VoiceTriggers.repeatOptions(2000))
        assertEquals(listOf(2000, 1500, 1000), VoiceTriggers.repeatOptions(3000))
    }

    // --- VoiceTriggers.brakeTestAhead ---
    private fun test(km: Double, dir: BrakeTestDirection = BrakeTestDirection.FORWARD) =
        SectionBrakeTest(km = km, direction = dir)

    @Test fun brakeTestAheadPicksNearestInDirection() {
        val tests = listOf(test(1.0, BrakeTestDirection.REVERSE), test(3.0), test(7.0, BrakeTestDirection.REVERSE))
        assertEquals(3.0, VoiceTriggers.brakeTestAhead(tests, 2.0, dir = 1)?.km)
        assertEquals(1.0, VoiceTriggers.brakeTestAhead(tests, 2.0, dir = -1)?.km)
        assertNull(VoiceTriggers.brakeTestAhead(tests, 8.0, dir = 1))
    }

    @Test fun brakeTestAheadHonorsUnassignedAndDirection() {
        // UNASSIGNED «не показывается» — не озвучивается ни в одном направлении.
        val tests = listOf(test(5.0, BrakeTestDirection.REVERSE), test(9.0, BrakeTestDirection.UNASSIGNED))
        assertNull(VoiceTriggers.brakeTestAhead(tests, 0.0, dir = 1))
        assertEquals(5.0, VoiceTriggers.brakeTestAhead(tests, 8.0, dir = -1)?.km)
    }

    @Test fun brakeTestAheadStaysInPeregon() {
        // Проба на следующем перегоне (за станцией 10.0) при выезде со станции 2.0 не берётся.
        val tests = listOf(test(12.0))
        assertNull(VoiceTriggers.brakeTestAhead(tests, 2.0, dir = 1, maxKm = 10.0))
        // Вошли в следующий перегон (за станцией 10.0) — берётся.
        assertEquals(12.0, VoiceTriggers.brakeTestAhead(tests, 10.5, dir = 1, maxKm = 20.0)?.km)
        // На своём перегоне — берётся (прямо у границы inclusive).
        assertEquals(12.0, VoiceTriggers.brakeTestAhead(tests, 2.0, dir = 1, maxKm = 12.0)?.km)
        // Обратное направление: граница тоже по ходу (перегон [5.0, 6.0) — проба на 4.0/4.5 уже за ним, на 5.5 — в нём).
        assertNull(VoiceTriggers.brakeTestAhead(listOf(test(4.0, BrakeTestDirection.REVERSE)), 6.0, dir = -1, maxKm = 5.0))
        assertNull(VoiceTriggers.brakeTestAhead(listOf(test(4.5, BrakeTestDirection.REVERSE)), 6.0, dir = -1, maxKm = 5.0))
        assertEquals(5.5, VoiceTriggers.brakeTestAhead(listOf(test(5.5, BrakeTestDirection.REVERSE)), 6.0, dir = -1, maxKm = 5.0)?.km)
    }

    // --- фраза на перегоне с местом пробы: с километром и пикетом ---
    @Test fun stretchPhraseByReason() {
        val marks = listOf(KmMark(km = 76.0, kmAbs = 76.0, dir = 1, strict = true))
        val t = SectionBrakeTest(km = 76.4, direction = BrakeTestDirection.UNASSIGNED)
        val initial = VoiceTriggers.brakeStretchPhrase(BrakeTestAnnouncements.Reason.INITIAL, t, marks)!!
        assertTrue("после отправления с начальной станции" in initial.text)
        assertTrue("семьдесят шестом километре" in initial.text && "пятом пикете" in initial.text)
        val dwell = VoiceTriggers.brakeStretchPhrase(BrakeTestAnnouncements.Reason.AFTER_DWELL, t, marks)!!
        assertTrue("сокращенного опробования" in dwell.text)
        assertTrue("семьдесят шестом километре" in dwell.text)
        // Постоянное место («напоминать всегда») - без причины, просто место на перегоне.
        val marked = VoiceTriggers.brakeStretchPhrase(BrakeTestAnnouncements.Reason.MARKED, t, marks)!!
        assertEquals("Внимание. На этом перегоне место опробования тормозов на семьдесят шестом километре пятом пикете", marked.text)
        // Километр и пикет места из режимной карты приоритетнее отметок оси.
        val fromPlace = VoiceTriggers.brakeStretchPhrase(BrakeTestAnnouncements.Reason.INITIAL, t.copy(railKm = 541, picket = 3), marks)!!
        assertTrue("пятьсот сорок первом километре" in fromPlace.text && "третьем пикете" in fromPlace.text)
        assertNull(VoiceTriggers.brakeStretchPhrase(BrakeTestAnnouncements.Reason.INITIAL, t, emptyList()))
    }

    // --- сводка перегона с ДУ-61 при выходе на него ---
    @Test fun duSummaryPhraseSingleLimit() {
        val marks = listOf(KmMark(km = 87.0, kmAbs = 87.0, dir = 1, strict = true))
        val zones = listOf(ResolvedWarning(speedWarning(87.4, 88.1, 60), 87.4, 88.1))
        val phrase = VoiceTriggers.duSummaryPhrase(80, zones, 1, marks)!!
        assertEquals(
            "На этом перегоне постоянная скорость восемьдесят километров в час на восемьдесят седьмом километре " +
                "пятом пикете ограничение скорости на шестьдесят километров в час",
            phrase.text,
        )
    }

    @Test fun duSummaryPhraseSeveralLimitsNameTheFirstWithSpeed() {
        val marks = listOf(KmMark(km = 96.0, kmAbs = 96.0, dir = 1, strict = true))
        val zones = listOf(
            ResolvedWarning(speedWarning(103.0, 104.0, 40), 103.0, 104.0),
            ResolvedWarning(speedWarning(96.05, 97.0, 40), 96.05, 97.0),
            ResolvedWarning(speedWarning(99.0, 99.5, 25), 99.0, 99.5),
        )
        val phrase = VoiceTriggers.duSummaryPhrase(80, zones, 1, marks)!!
        assertEquals(
            "На этом перегоне постоянная скорость восемьдесят километров в час ещё будет три ограничения скорости " +
                "первое на девяносто шестом километре первом пикете ограничение скорости на сорок километров в час",
            phrase.text,
        )
        // Без постоянной скорости - «Внимание.» вместо неё; пустой список - фразы нет.
        val alone = VoiceTriggers.duSummaryPhrase(null, listOf(zones[1]), 1, marks)!!
        assertTrue(alone.text.startsWith("Внимание. на девяносто шестом километре"))
        assertNull(VoiceTriggers.duSummaryPhrase(80, emptyList(), 1, marks))
    }

    private fun speedWarning(from: Double, to: Double, speedKmh: Int) = TrackWarning(
        id = "w$from", sectionId = "s", startAbsKm = null, endAbsKm = null,
        startRelKm = from, endRelKm = to, type = WarningType.SPEED, speedKmh = speedKmh, note = "", place = "",
    )

    // --- свежесть фикса: по времени поступления, а не по времени GNSS ---
    @Test fun fixIsFreshByReceiptNotByGnssClock() {
        // Samsung 28.11.2026: часы телефона ушли на 3,3 с вперёд, каждый живый фикса был «старше» 3 с - озвучка молчала всю поездку.
        val now = 1_795_896_087_301L
        assertTrue(VoiceTriggers.fixIsFresh(receivedAtMs = now, nowMs = now))
        assertTrue(VoiceTriggers.isMoving(hasFix = true, speedKmh = 24.2, receivedAtMs = now, nowMs = now))
        // Поступил ровно лимит назад - не свежий; восстановленный из кэша (время поступления неизвестно) - тоже.
        assertFalse(VoiceTriggers.fixIsFresh(receivedAtMs = now - VoiceTriggers.FIX_TIMEOUT_MS, nowMs = now))
        assertFalse(VoiceTriggers.isMoving(hasFix = true, speedKmh = 24.2, receivedAtMs = 0L, nowMs = now))
        // Свежий, но поезд стоит или скорость неизвестна - не движение.
        assertFalse(VoiceTriggers.isMoving(hasFix = true, speedKmh = 4.9, receivedAtMs = now, nowMs = now))
        assertFalse(VoiceTriggers.isMoving(hasFix = true, speedKmh = null, receivedAtMs = now, nowMs = now))
        assertFalse(VoiceTriggers.isMoving(hasFix = false, speedKmh = 24.2, receivedAtMs = now, nowMs = now))
    }

    // --- порог стоянки ---
    @Test fun dwellThresholds() {
        assertEquals(30 * 60_000L, VoiceTriggers.dwellThresholdMs(passenger = false))
        assertEquals(20 * 60_000L, VoiceTriggers.dwellThresholdMs(passenger = true))
    }

    // --- оповещение о стоянке: «Мы стоим уже N минут» ---
    @Test fun dwellAnnouncementFiresOncePerThresholdAndResetsOnMovement() {
        val d = DwellAnnouncements()
        val min = 60_000L
        val t0 = 1_800_000_000_000L
        val all = listOf(5, 20, 30)
        assertEquals(emptyList(), d.update(DwellFix.STANDING, t0, all))
        assertEquals(emptyList(), d.update(DwellFix.STANDING, t0 + 4 * min, all), "до порога тихо")
        assertEquals(listOf(5), d.update(DwellFix.STANDING, t0 + 5 * min, all))
        assertEquals(emptyList(), d.update(DwellFix.STANDING, t0 + 6 * min, all), "порог срабатывает один раз")
        assertEquals(listOf(20), d.update(DwellFix.STANDING, t0 + 20 * min, all))
        assertEquals(listOf(30), d.update(DwellFix.STANDING, t0 + 30 * min, all))
        // Движение сбрасывает счётчик: следующая стоянка считается заново.
        assertEquals(emptyList(), d.update(DwellFix.MOVING, t0 + 31 * min, all))
        assertEquals(emptyList(), d.update(DwellFix.STANDING, t0 + 32 * min, all))
        assertEquals(listOf(5), d.update(DwellFix.STANDING, t0 + 37 * min, all))
    }

    @Test fun dwellHoldsAcrossUnknownFixesAndLateThresholds() {
        val d = DwellAnnouncements()
        val min = 60_000L
        val t0 = 1_800_000_000_000L
        d.update(DwellFix.STANDING, t0, listOf(5))
        assertEquals(emptyList(), d.update(DwellFix.UNKNOWN, t0 + 10 * min, listOf(5)))
        assertEquals(listOf(5), d.update(DwellFix.STANDING, t0 + 12 * min, listOf(5)), "пропуск фиксов счётчик не сбросил")
        // Порог, включённый позже, срабатывает от начала той же стоянки; невыбранные пороги молчат.
        assertEquals(listOf(30), d.update(DwellFix.STANDING, t0 + 41 * min, listOf(30)))
        assertEquals(emptyList(), d.update(DwellFix.STANDING, t0 + 42 * min, listOf(30)))
        assertEquals(emptyList(), d.update(DwellFix.STANDING, t0 + 50 * min, emptyList()), "пороги не выбраны")
    }
}

package com.z_company.route.component.servicephase

import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.ServicePhasePoint
import com.z_company.domain.entities.setting.ServicePhaseStation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Блок плеча наверху карты и память автоматических попыток (TrainMapLeg.kt). */
class MapLegBlockTest {
    private val determined = ServicePhase(
        departureStation = "А", arrivalStation = "В", distance = 120,
        intermediateStations = listOf(ServicePhaseStation(name = "Б", latitude = 59.5, longitude = 30.25)),
        departurePoint = ServicePhasePoint(59.0, 30.0), arrivalPoint = ServicePhasePoint(60.0, 30.0),
    )
    private val undetermined = determined.copy(intermediateStations = emptyList(), measuredSignature = null)

    private val noop: () -> Unit = {}

    /** На перегоне разные участки, а плеча нет: карта предлагает выбрать (11.12.2026). */
    private val stretch = listOf(SectionChoice("luga", "Лужская — Луга"), SectionChoice("b4d0", "Лужская — Будогощь"))

    private fun mapLeg(
        noLeg: Boolean = false,
        unresolved: Boolean = false,
        running: Boolean = false,
        loadingStep: Int = 0,
        failure: String? = null,
        editor: (() -> Unit)? = null,
        dismiss: () -> Unit = noop,
        sectionChoice: List<SectionChoice>? = null,
    ) =
        MapLeg(
            pickPhase = {},
            context = mapLegContext(
                title = if (noLeg) null else "А — В",
                phase = if (noLeg) null else undetermined,
                country = "RU",
                picker = LegPicker(phases = { emptyList() }, stationList = { emptyList() }, pick = {}, save = { _, _ -> }, addStationNames = {}),
            ),
            unresolved = unresolved,
            running = running,
            loadingStep = loadingStep,
            failure = failure,
            start = noop,
            openEditor = editor,
            cancel = noop,
            dismiss = dismiss,
            sectionChoice = sectionChoice,
        )

    @Test fun severalSectionsOfTheStretchWithoutALegAreOfferedInsteadOfTheLegInvite() {
        val block = assertIs<MapLegBlock.ChooseSection>(mapLeg(noLeg = true, sectionChoice = stretch).block(covered = false))
        assertEquals(stretch, block.candidates)
        // Закрытая панель «У плеча нет геоданных» на него не влияет - плеча нет.
        assertEquals(stretch, assertIs<MapLegBlock.ChooseSection>(mapLeg(noLeg = true, sectionChoice = stretch).block(covered = true)).candidates)
    }

    @Test fun sectionChoiceYieldsToLegDeterminationAndItsFailure() {
        // Плечо выбрано и определяется: без участка перегона не обойтись только когда плеча нет.
        assertEquals(MapLegBlock.Loading(0), mapLeg(running = true, sectionChoice = stretch).block(covered = false))
        assertIs<MapLegBlock.Unresolved>(mapLeg(unresolved = true, failure = "нет сети", sectionChoice = stretch).block(covered = false))
    }

    @Test fun sectionCountIsWrittenInRussian() {
        assertEquals("1 участок", sectionsCount(1))
        assertEquals("2 участка", sectionsCount(2))
        assertEquals("5 участков", sectionsCount(5))
        assertEquals("11 участков", sectionsCount(11))
        assertEquals("21 участок", sectionsCount(21))
    }

    @Test fun legCountIsWrittenInRussian() {
        assertEquals("1 плечо", legsCount(1))
        assertEquals("2 плеча", legsCount(2))
        assertEquals("6 плеч", legsCount(6))
        assertEquals("12 плеч", legsCount(12))
        assertEquals("21 плечо", legsCount(21))
    }

    @Test fun withoutLegAndSectionTheBlockInvitesToChooseASectionManually() {
        // «Участок = плечо» (14.12.2026): без плеча и участка (вне рельсов, положения нет) карта предлагает выбрать
        // участок вручную — вместо прежнего приглашения выбрать плечо.
        assertSame(MapLegBlock.InviteSection, mapLeg(noLeg = true).block(covered = false, sectionMissing = true))
        assertSame(MapLegBlock.InviteSection, mapLeg(noLeg = true).block(covered = true, sectionMissing = true))
        // Участок показан или ещё может появиться по положению — блока нет.
        assertNull(mapLeg(noLeg = true).block(covered = false, sectionMissing = false))
        // С плечом приглашение выбирать участок не выскакивает.
        assertNull(mapLeg().block(covered = false, sectionMissing = true))
    }

    @Test fun determinedLegLeavesTheStationBlockAlone() {
        assertNull(mapLeg().block(covered = false))
    }

    @Test fun determinationInProgressShowsTheSphere() {
        assertEquals(MapLegBlock.Loading(0), mapLeg(running = true).block(covered = false))
        assertEquals(MapLegBlock.Loading(0), mapLeg(running = true, unresolved = true).block(covered = true))
    }

    @Test fun determinationStepReachesTheBlockForTheChangingCaption() {
        // Подпись под сферой меняется по шагу конвейера (0-2): блок доносит шаг до представления.
        assertEquals(MapLegBlock.Loading(2), mapLeg(running = true, loadingStep = 2).block(covered = false))
    }

    @Test fun failedAttemptIsExplainedByTheBlockUnlessTheBottomPanelDoesIt() {
        val card = assertIs<MapLegBlock.Unresolved>(mapLeg(unresolved = true, failure = "Нет подключения к интернету.").block(covered = false))
        assertEquals("Нет подключения к интернету.", card.message)
        assertNull(card.onEditor)
        // Причину уже объясняет панель «У плеча нет геоданных» - наверху обычный блок.
        assertNull(mapLeg(unresolved = true).block(covered = true))
    }

    @Test fun failureCardCanBeClosedToGiveTheStationBlockBack() {
        val close: () -> Unit = {}
        val card = assertIs<MapLegBlock.Unresolved>(mapLeg(unresolved = true, dismiss = close).block(covered = false))
        // Попытку отменили: блок зовёт повторить, а закрыть его можно той же кнопкой, что передали.
        assertNull(card.message)
        assertSame(close, card.onDismiss)
    }

    @Test fun whenStationsNeedTheEditorTheBlockLeadsToIt() {
        val toEditor: () -> Unit = {}
        val card = assertIs<MapLegBlock.Unresolved>(mapLeg(unresolved = true, failure = "станция не найдена", editor = toEditor).block(covered = false))
        assertSame(toEditor, card.onEditor)
    }

    // ─── Память автоматических попыток (MapLegAutoAttempts) ─────────────

    private fun leg(id: String, distance: Int = 120) = undetermined.copy(id = id, distance = distance)

    @Test fun automaticRunStartsOncePerLegStateUntilTheLegIsPickedAgain() {
        val a = leg("auto-once")
        assertEquals(MapLegAutoAttempts.Auto.START, MapLegAutoAttempts.auto(a))
        // То же состояние плеча (закрыли и снова открыли карту) - само не начинается.
        assertEquals(MapLegAutoAttempts.Auto.WAIT, MapLegAutoAttempts.auto(a))
        // Другое состояние того же плеча (исправили в редакторе) - новое: его определят снова.
        assertEquals(MapLegAutoAttempts.Auto.START, MapLegAutoAttempts.auto(a.copy(distance = 130)))
        // Явный выбор плеча снимает память: определение начнётся заново.
        MapLegAutoAttempts.forget(a.id)
        assertEquals(MapLegAutoAttempts.Auto.START, MapLegAutoAttempts.auto(a.copy(distance = 130)))
    }

    @Test fun appliedResultIsNotTriedAgainByItself() {
        val a = leg("auto-applied")
        assertEquals(MapLegAutoAttempts.Auto.START, MapLegAutoAttempts.auto(a))
        MapLegAutoAttempts.mark(a.id, MapLegAutoAttempts.Outcome.APPLIED)
        // Плечо изменилось само - карта записала результат (станции, координаты): это состояние - не новая попытка,
        // даже если какая-то станция так и не нашлась и плечо формально не определено.
        val afterApply = a.copy(distance = 121)
        assertEquals(MapLegAutoAttempts.Auto.WAIT, MapLegAutoAttempts.auto(afterApply))
        assertEquals(MapLegAutoAttempts.Outcome.APPLIED, MapLegAutoAttempts.outcome(a.id))
        // А поздняя правка плеча - новое состояние: проверяется снова.
        assertEquals(MapLegAutoAttempts.Auto.START, MapLegAutoAttempts.auto(afterApply.copy(distance = 125)))
    }

    @Test fun attemptWithoutResultIsRememberedUntilTheLegIsPickedAgain() {
        val a = leg("auto-failed")
        MapLegAutoAttempts.auto(a)
        MapLegAutoAttempts.mark(a.id, MapLegAutoAttempts.Outcome.NO_RESULT)
        assertEquals(MapLegAutoAttempts.Outcome.NO_RESULT, MapLegAutoAttempts.outcome(a.id))
        MapLegAutoAttempts.forget(a.id)
        assertNull(MapLegAutoAttempts.outcome(a.id))
        assertEquals(MapLegAutoAttempts.Auto.START, MapLegAutoAttempts.auto(a))
    }
}

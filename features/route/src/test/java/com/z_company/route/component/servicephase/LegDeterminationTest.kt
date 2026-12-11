package com.z_company.route.component.servicephase

import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.ServicePhasePoint
import com.z_company.domain.entities.setting.ServicePhaseStation
import com.z_company.domain.entities.setting.ServicePhaseStationKind
import com.z_company.domain.entities.setting.ServicePhaseStationSource
import com.z_company.domain.track.OfflineLegResult
import com.z_company.domain.track.OfflineLegStation
import com.z_company.repository.remote_rest.response.OsmPathStation
import com.z_company.repository.remote_rest.response.OsmStationCandidate
import com.z_company.route.viewmodel.AutoFillFailure
import com.z_company.route.viewmodel.AutoFillState
import com.z_company.route.viewmodel.PhaseEnd
import com.z_company.route.viewmodel.RouteVariant
import com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Применение результата автоподбора к плечу и решение по ответу сервера — то, что карта поезда делает сама. */
class LegDeterminationTest {
    private val leg = ServicePhase(
        departureStation = "Лужская", arrivalStation = "Волосово", distance = 0,
        departurePoint = ServicePhasePoint(59.78, 29.60), arrivalPoint = ServicePhasePoint(59.35, 29.50),
    )

    private fun pathStation(name: String, km: Double, kind: String = "station") =
        OsmPathStation(name = name, kind = kind, osmId = name.length * 1000L, latitude = 59.0 + km / 100, longitude = 29.5, kmFromStart = km)

    private fun candidate(name: String, lat: Double) = OsmStationCandidate(osmId = 1, name = name, latitude = lat, longitude = 29.5)

    private val ready = AutoFillState.Ready(
        departure = candidate("Лужская", 59.78), arrival = candidate("Волосово", 59.35), lengthKm = 121.4,
        stations = listOf(pathStation("Мшинская", 54.0), pathStation("Сиверская", 90.0), pathStation("О.п. 112 км", 30.0, kind = "halt")),
    )

    @Test fun readyAddsStationsOnlyAndDistanceFromMap() {
        val r = leg.copy(intermediateStations = listOf(ServicePhaseStation(id = "old", name = "Толмачёво", latitude = 59.6, longitude = 29.55, kmFromStart = 80.0)))
        val applied = LegDetermination.fromAutoFill(r, ready)
        // Остановочные пункты не добавляются; своя станция остаётся, найденные встают по километражу.
        assertEquals(listOf("Мшинская", "Толмачёво", "Сиверская"), applied.intermediateStations.map { it.name })
        assertEquals(listOf("Мшинская", "Сиверская"), LegDetermination.stationNames(ready))
        assertEquals(121, applied.distance)
        assertEquals(ServicePhaseStationKind.STATION, applied.intermediateStations.first().kind)
        assertEquals(ServicePhaseStationSource.OSM, applied.intermediateStations.first().source)
        // Координаты крайних станций уже были - их сервер не подменяет.
        assertEquals(leg.departurePoint, applied.departurePoint)
        assertEquals(leg.arrivalPoint, applied.arrivalPoint)
    }

    @Test fun readyFillsMissingEndPoints() {
        val applied = LegDetermination.fromAutoFill(leg.copy(departurePoint = null, arrivalPoint = null), ready)
        assertEquals(59.78, applied.departurePoint!!.latitude)
        assertEquals(59.35, applied.arrivalPoint!!.latitude)
        // До применения плечо не было определено, после - станции по маршруту известны.
        assertFalse(leg.isStationsDetermined)
        assertTrue(applied.isStationsDetermined)
    }

    @Test fun offlineSectionGivesTheSameLeg() {
        val offline = OfflineLegResult(
            sectionId = "s", sectionName = "Лужская — Луга", lengthKm = 121.46,
            departure = OfflineLegStation("Лужская", 59.78, 29.60, 0.0), arrival = OfflineLegStation("Волосово", 59.35, 29.50, 121.46),
            stations = listOf(OfflineLegStation("Мшинская", null, null, 54.0)), line = emptyList(),
        )
        val action = legDetermineAction(AutoFillState.Failed(AutoFillFailure.NO_INTERNET), leg, offline)
        val apply = assertIs<LegDetermineAction.Apply>(action)
        assertEquals(listOf("Мшинская"), apply.phase.intermediateStations.map { it.name })
        assertEquals(121, apply.phase.distance)
        assertEquals(listOf("Мшинская"), apply.stationNames)
        assertEquals("Нет связи с сервером: плечо определено по скачанному участку «Лужская — Луга».", apply.note)
    }

    @Test fun waitingStatesJustWait() {
        assertEquals(LegDetermineAction.Wait, legDetermineAction(AutoFillState.Idle, leg, null))
        assertEquals(LegDetermineAction.Wait, legDetermineAction(AutoFillState.Loading(2), leg, null))
    }

    @Test fun readyBecomesApply() {
        val apply = assertIs<LegDetermineAction.Apply>(legDetermineAction(ready, leg, null))
        assertEquals(121, apply.phase.distance)
        assertEquals(listOf("Мшинская", "Сиверская"), apply.stationNames)
        assertNull(apply.note)
        // Кнопка «Определить»: расстояние - с карты, плечо «измерено».
        assertTrue(apply.measured)
    }

    @Test fun automaticDeterminationKeepsTheDistanceEnteredByHand() {
        val own = leg.copy(distance = 118)
        val apply = assertIs<LegDetermineAction.Apply>(legDetermineAction(ready, own, null, keepDistance = true))
        // Станции и координаты - с карты, а расстояние - своё: определение начинается без действия пользователя.
        assertEquals(listOf("Мшинская", "Сиверская"), apply.phase.intermediateStations.map { it.name })
        assertEquals(118, apply.phase.distance)
        assertFalse(apply.measured)
        // Расстояния не было - берётся с карты, плечо «измерено».
        val fresh = assertIs<LegDetermineAction.Apply>(legDetermineAction(ready, leg, null, keepDistance = true))
        assertEquals(121, fresh.phase.distance)
        assertTrue(fresh.measured)
        // Своё совпало с длиной пути - тоже «измерено».
        val same = assertIs<LegDetermineAction.Apply>(legDetermineAction(ready, leg.copy(distance = 121), null, keepDistance = true))
        assertEquals(121, same.phase.distance)
        assertTrue(same.measured)
    }

    @Test fun offlineResultKeepsTheDistanceEnteredByHandToo() {
        val offline = OfflineLegResult(
            sectionId = "s", sectionName = "Лужская — Луга", lengthKm = 121.46,
            departure = OfflineLegStation("Лужская", 59.78, 29.60, 0.0), arrival = OfflineLegStation("Волосово", 59.35, 29.50, 121.46),
            stations = listOf(OfflineLegStation("Мшинская", null, null, 54.0)), line = emptyList(),
        )
        val apply = assertIs<LegDetermineAction.Apply>(
            legDetermineAction(AutoFillState.Failed(AutoFillFailure.NO_INTERNET), leg.copy(distance = 118), offline, keepDistance = true),
        )
        assertEquals(118, apply.phase.distance)
        assertEquals(listOf("Мшинская"), apply.phase.intermediateStations.map { it.name })
        assertFalse(apply.measured)
    }

    @Test fun severalRoutesAskForTheRouteLikeTheLegEditor() {
        val variants = listOf(RouteVariant("a", 120.0, emptyList(), emptyList()), RouteVariant("b", 133.0, emptyList(), emptyList()))
        val action = assertIs<LegDetermineAction.ChooseRoute>(legDetermineAction(AutoFillState.ChooseRoute(variants), leg, null))
        assertEquals(variants, action.variants)
    }

    @Test fun ambiguousEndStationAsksToClarifyIt() {
        val state = AutoFillState.Choose(PhaseEnd.DEPARTURE, "Лужская", listOf(candidate("Лужская", 59.78), candidate("Лужская", 59.12)))
        assertEquals(LegDetermineAction.ClarifyStation(state), legDetermineAction(state, leg, null))
    }

    @Test fun stationNotFoundLeadsToTheEditorWithAutoFill() {
        val action = assertIs<LegDetermineAction.FixInEditor>(legDetermineAction(AutoFillState.Failed(AutoFillFailure.STATION_NOT_FOUND, PhaseEnd.DEPARTURE, "Лугсая"), leg, null))
        assertTrue(action.autoFill)
        assertTrue(action.reason.startsWith("Станция «Лугсая» не найдена на карте"))
    }

    @Test fun noPathLeadsToTheEditorWithoutAutoFill() {
        val action = assertIs<LegDetermineAction.FixInEditor>(legDetermineAction(AutoFillState.Failed(AutoFillFailure.NO_PATH), leg, null))
        assertFalse(action.autoFill)
        assertTrue(action.reason.contains("не удалось проложить путь"))
        // Уточнение станций и в присутствии скачанного участка остаётся за пользователем: путь по ним не строится.
        val offline = OfflineLegResult("s", "Участок", 1.0, OfflineLegStation("А", 1.0, 1.0, 0.0), OfflineLegStation("Б", 1.0, 1.0, 1.0), emptyList(), emptyList())
        assertIs<LegDetermineAction.FixInEditor>(legDetermineAction(AutoFillState.Failed(AutoFillFailure.NO_PATH), leg, offline))
    }

    @Test fun networkFailureWithoutOfflineSectionAsksToRetryLater() {
        val action = assertIs<LegDetermineAction.Failed>(legDetermineAction(AutoFillState.Failed(AutoFillFailure.NO_INTERNET), leg, null))
        assertEquals("Нет подключения к интернету. Скачайте нужные участки заранее: Профиль → Скачанные участки.", action.message)
        assertIs<LegDetermineAction.Failed>(legDetermineAction(AutoFillState.Failed(AutoFillFailure.RATE_LIMITED), leg, null))
        assertIs<LegDetermineAction.Failed>(legDetermineAction(AutoFillState.Failed(AutoFillFailure.BUSY), leg, null))
    }

    @Test fun signatureMarksTheLegAsMeasured() {
        val measured = LegDetermination.withSignature(leg.copy(distance = 120))
        assertEquals("120|" + measured.coordinateSignature(), measured.measuredSignature)
    }

    @Test fun legWithoutEndCoordinatesChecksOtherRoutesAfterTheServerFindsTheStations() {
        // Координаты крайних есть: варианты маршрута спрашивает сам автоподбор, ещё до поиска станций.
        assertFalse(LegDetermination.needsRouteChoice(leg))
        // Крайней станции нет координат: сервер найдёт её сам и вернёт кратчайший путь — другие маршруты проверяем по ответу.
        assertTrue(LegDetermination.needsRouteChoice(leg.copy(departurePoint = null)))
        assertTrue(LegDetermination.needsRouteChoice(leg.copy(arrivalPoint = null)))
        // Станция с координатами держит маршрут: проверять нечего.
        val pinned = ServicePhaseStation(name = "Толмачёво", latitude = 59.6, longitude = 29.55)
        assertFalse(LegDetermination.needsRouteChoice(leg.copy(departurePoint = null, intermediateStations = listOf(pinned))))
    }

    @Test fun severalRoutesAreOfferedInsteadOfTheShortestOne() {
        val a = RouteVariant("a", 140.8, emptyList(), emptyList())
        val b = RouteVariant("b", 165.0, emptyList(), emptyList())
        val two = assertIs<RouteVariants.Several>(routeVariantsDecision(ServicePhaseAutoFillViewModel.MeasureResult.Ok(140.8, emptyList(), listOf(a, b))))
        assertEquals(listOf(a, b), two.list)
        // Путь один — путь сервера и есть маршрут плеча.
        assertEquals(RouteVariants.Single, routeVariantsDecision(ServicePhaseAutoFillViewModel.MeasureResult.Ok(140.8, emptyList(), listOf(a))))
        assertEquals(RouteVariants.Single, routeVariantsDecision(ServicePhaseAutoFillViewModel.MeasureResult.Ok(140.8, emptyList())))
        assertEquals(RouteVariants.Single, routeVariantsDecision(ServicePhaseAutoFillViewModel.MeasureResult.NoPath))
    }

    @Test fun uncheckedRouteIsNotAppliedSilently() {
        // Проверить маршруты не вышло (сеть, лимит): кратчайший путь молча не записываем — это сбой определения.
        val failed = assertIs<RouteVariants.Failed>(routeVariantsDecision(ServicePhaseAutoFillViewModel.MeasureResult.Failed(AutoFillFailure.RATE_LIMITED)))
        assertEquals(AutoFillFailure.RATE_LIMITED, failed.failure)
    }
}

package com.z_company.route.viewmodel

import com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel.MeasureResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Проверка маршрутов, когда крайние станции плеча нашёл сам сервер: молчаливых кратчайших путей не бывает — либо выбор
 * пользователя, либо сбой с повтором (решение владельца 11.12.2026).
 */
class RouteCheckTest {
    private val shore = RouteVariant("shore", 140.8, emptyList(), emptyList())
    private val gatchina = RouteVariant("gatchina", 165.0, emptyList(), emptyList())
    private val luzhskaya = 59.78 to 29.60
    private val spbsm = 59.85 to 30.38

    @Test fun routesAreCheckedWhenTheServerHasToFindAnEndStation() {
        // Координаты крайних есть: варианты маршрута спрашивает сам старт автоподбора, проверять по ответу нечего.
        assertFalse(routeCheckNeeded(pickRoute = true, viaPoints = emptyList(), departurePoint = luzhskaya, arrivalPoint = spbsm))
        assertTrue(routeCheckNeeded(pickRoute = true, viaPoints = emptyList(), departurePoint = null, arrivalPoint = null))
        assertTrue(routeCheckNeeded(pickRoute = true, viaPoints = emptyList(), departurePoint = luzhskaya, arrivalPoint = null))
        // Станции с координатами держат маршрут — как и заданный путь.
        assertFalse(routeCheckNeeded(pickRoute = true, viaPoints = listOf(luzhskaya), departurePoint = null, arrivalPoint = null))
        assertFalse(routeCheckNeeded(pickRoute = false, viaPoints = emptyList(), departurePoint = null, arrivalPoint = null))
    }

    @Test fun severalRoutesAreOfferedInsteadOfTheShortestOne() {
        val two = assertIs<UncheckedRoute.Choose>(uncheckedRoute(MeasureResult.Ok(140.8, emptyList(), listOf(shore, gatchina))))
        assertEquals(listOf(shore, gatchina), two.variants)
        // Путь один — путь сервера и есть маршрут плеча.
        assertEquals(UncheckedRoute.Keep, uncheckedRoute(MeasureResult.Ok(140.8, emptyList(), listOf(shore))))
        assertEquals(UncheckedRoute.Keep, uncheckedRoute(MeasureResult.Ok(140.8, emptyList())))
        assertEquals(UncheckedRoute.Keep, uncheckedRoute(MeasureResult.NoPath))
    }

    @Test fun uncheckedRouteIsNotAppliedSilently() {
        // Проверить маршруты не вышло (сеть, лимит): кратчайший путь молча не записываем — это сбой определения.
        val failed = assertIs<UncheckedRoute.Failed>(uncheckedRoute(MeasureResult.Failed(AutoFillFailure.RATE_LIMITED)))
        assertEquals(AutoFillFailure.RATE_LIMITED, failed.failure)
    }
}

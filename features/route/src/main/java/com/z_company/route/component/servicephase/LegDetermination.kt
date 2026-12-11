package com.z_company.route.component.servicephase

import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.entities.setting.ServicePhasePoint
import com.z_company.domain.entities.setting.ServicePhaseStation
import com.z_company.domain.entities.setting.ServicePhaseStationKind
import com.z_company.domain.entities.setting.ServicePhaseStationSource
import com.z_company.domain.track.OfflineLegResult
import com.z_company.domain.track.OfflineLegStation
import com.z_company.domain.util.ServicePhaseStationsMerge
import com.z_company.repository.remote_rest.response.OsmStationCandidate
import com.z_company.route.component.sampleVia
import com.z_company.route.viewmodel.AutoFillFailure
import com.z_company.route.viewmodel.AutoFillState
import com.z_company.route.viewmodel.RouteVariant
import com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel
import com.z_company.route.viewmodel.addableStations
import com.z_company.route.viewmodel.message

/**
 * Применение результата определения плеча к самому плечу — одно для всех экранов («Определить» в блоке плеча и
 * автоматическое определение на карте поезда): добавляются все найденные промежуточные СТАНЦИИ (остановочные пункты
 * не добавляются), расстояние — по карте, координаты крайних станций; плечо получает подпись «измерено по карте».
 */
internal object LegDetermination {

    /** Результат автоподбора, применённый целиком (все найденные станции, расстояние по карте, координаты крайних): «проверено». */
    fun fromAutoFill(phase: ServicePhase, ready: AutoFillState.Ready): ServicePhase {
        val found = foundStations(ready)
        val (merged, _) = ServicePhaseStationsMerge.merge(phase.intermediateStations, found, found.map { it.id }.toSet())
        return withFound(phase, merged, ready)
    }

    /**
     * Плечо после смены маршрута определённого плеча: станции — найденные вдоль выбранного пути; станции прежнего маршрута
     * больше ни к чему. Свои станции (внесённые вручную) остаются, только если новый путь через них проходит, —
     * с километражем нового пути.
     */
    fun fromRouteChange(phase: ServicePhase, ready: AutoFillState.Ready): ServicePhase {
        val found = foundStations(ready)
        val own = phase.intermediateStations
            .filter { it.source == ServicePhaseStationSource.MANUAL }
            .mapNotNull { station ->
                val kind = if (station.kind == ServicePhaseStationKind.HALT) "halt" else "station"
                val onPath = ready.stations.firstOrNull {
                    it.kind == kind && ServicePhaseStationsMerge.normalizeName(it.name) == ServicePhaseStationsMerge.normalizeName(station.name)
                } ?: return@mapNotNull null
                station.copy(
                    latitude = station.latitude ?: onPath.latitude,
                    longitude = station.longitude ?: onPath.longitude,
                    kmFromStart = onPath.kmFromStart,
                    esr = station.esr ?: onPath.esr?.takeIf(String::isNotBlank),
                    osmId = station.osmId ?: onPath.osmId,
                )
            }
        val (merged, _) = ServicePhaseStationsMerge.merge(own, found, found.map { it.id }.toSet())
        return withFound(phase, merged, ready)
    }

    /** Найденные вдоль пути промежуточные станции (без остановочных пунктов) — станции плеча с источником «карта». */
    private fun foundStations(ready: AutoFillState.Ready): List<ServicePhaseStation> = ready.stations
        // Только станции: остановочные пункты (о.п.) автоопределение не добавляет.
        .filter { it.kind != "halt" }
        .map { st ->
            ServicePhaseStation(
                name = st.name,
                latitude = st.latitude,
                longitude = st.longitude,
                kmFromStart = st.kmFromStart,
                kind = ServicePhaseStationKind.STATION,
                esr = st.esr?.takeIf(String::isNotBlank),
                osmId = st.osmId,
                source = ServicePhaseStationSource.OSM,
            )
        }

    /** Плечо с результатом: расстояние — по карте, станции — [stations], координаты крайних — найденные, если своих не было. */
    private fun withFound(
        phase: ServicePhase,
        stations: List<ServicePhaseStation>,
        ready: AutoFillState.Ready,
    ): ServicePhase = phase.copy(
        distance = kotlin.math.round(ready.lengthKm).toInt(),
        intermediateStations = stations,
        departurePoint = phase.departurePoint ?: ServicePhasePoint(
            ready.departure.latitude, ready.departure.longitude, ready.departure.osmId, ready.departure.esr?.takeIf(String::isNotBlank),
        ),
        arrivalPoint = phase.arrivalPoint ?: ServicePhasePoint(
            ready.arrival.latitude, ready.arrival.longitude, ready.arrival.osmId, ready.arrival.esr?.takeIf(String::isNotBlank),
        ),
    )

    /** Названия промежуточных станций автоподбора (без остановочных пунктов) — в справочник станций. */
    fun stationNames(ready: AutoFillState.Ready): List<String> = ready.stations.filter { it.kind != "halt" }.map { it.name }

    /** Плечо, определённое по скачанному участку (без сети): та же сборка, источник станций - карта участка. */
    fun fromOffline(phase: ServicePhase, r: OfflineLegResult): ServicePhase {
        val found = r.stations.map { it.toPhaseStation() }
        val (merged, _) = ServicePhaseStationsMerge.merge(phase.intermediateStations, found, found.map { it.id }.toSet())
        fun point(s: OfflineLegStation) = if (s.lat != null && s.lon != null) ServicePhasePoint(s.lat!!, s.lon!!) else null
        return phase.copy(
            distance = kotlin.math.round(r.lengthKm).toInt(),
            intermediateStations = merged,
            departurePoint = phase.departurePoint ?: point(r.departure),
            arrivalPoint = phase.arrivalPoint ?: point(r.arrival),
        )
    }

    /** Подпись «измерено по карте» по координатам плеча в том виде, в каком оно будет показано. */
    fun withSignature(phase: ServicePhase): ServicePhase = phase.copy(measuredSignature = phase.measuredSignatureFor(phase.distance))

    /** «Сменить маршрут» доступен определённому плечу: обе крайние станции на карте известны — между ними и ищутся маршруты. */
    fun canChangeRoute(phase: ServicePhase): Boolean = phase.isStationsDetermined

    /**
     * Запуск с теми же параметрами, что «Подобрать станции» в справочнике: уже есть станции с координатами - путь строго
     * через них (по выбранному маршруту); нет - сперва выбор маршрута, если путей несколько.
     * [route] — путь по заданным точкам (смена маршрута определённого плеча): станции плеча его больше не держат.
     */
    fun start(
        vm: ServicePhaseAutoFillViewModel,
        phase: ServicePhase,
        country: String,
        route: List<Pair<Double, Double>>? = null,
    ) = vm.start(
        departure = phase.departureStation,
        arrival = phase.arrivalStation,
        country = country,
        departureOsmId = phase.departurePoint?.osmId,
        arrivalOsmId = phase.arrivalPoint?.osmId,
        departurePoint = phase.departurePoint?.let { it.latitude to it.longitude },
        arrivalPoint = phase.arrivalPoint?.let { it.latitude to it.longitude },
        viaPoints = route ?: phase.intermediateStations.filter { it.hasCoordinates }.map { it.latitude!! to it.longitude!! },
        pickRoute = route == null && phase.intermediateStations.none { it.hasCoordinates },
    )

    /** Точки выбранного варианта для автоподбора: кратчайший — без точек (путь сервера), другой — его станции (не больше 12, равномерно). */
    fun routePoints(variant: RouteVariant, variants: List<RouteVariant>): List<Pair<Double, Double>> =
        if (variant.id == variants.first().id) emptyList()
        else sampleVia(variant.addableStations().map { it.latitude!! to it.longitude!! }, 12)

    /**
     * Вариант, по которому плечо идёт сейчас (для «Сменить маршрут»): тот, среди станций которого больше всего станций плеча.
     * null — не совпал ни один.
     */
    fun currentRoute(variants: List<RouteVariant>, phase: ServicePhase): Int? {
        val names = phase.intermediateStations.map { ServicePhaseStationsMerge.normalizeName(it.name) }.toSet()
        if (names.isEmpty()) return null
        fun shared(v: RouteVariant) = v.via.count { ServicePhaseStationsMerge.normalizeName(it.name) in names }
        return variants.indices.filter { shared(variants[it]) > 0 }.maxByOrNull { shared(variants[it]) }
    }

    private fun OfflineLegStation.toPhaseStation() = ServicePhaseStation(
        name = name, latitude = lat, longitude = lon, kmFromStart = kmFromStart,
        kind = ServicePhaseStationKind.STATION, source = ServicePhaseStationSource.MAP,
    )
}

/** Что делать карте поезда с ответом автоподбора плеча (чистая логика, без UI). */
internal sealed interface LegDetermineAction {
    /** Сервер ещё не ответил. */
    data object Wait : LegDetermineAction

    /**
     * Плечо определено: [phase] сохранить, [stationNames] — в справочник станций; [note] — пояснение пользователю.
     * [measured] — расстояние плеча теперь равно длине пути по карте (плечо можно пометить «измерено по карте»).
     */
    data class Apply(
        val phase: ServicePhase,
        val stationNames: List<String>,
        val note: String? = null,
        val measured: Boolean = true,
    ) : LegDetermineAction

    /** Между крайними станциями несколько путей — выбрать маршрут (экран вариантов, как в справочнике плеча). */
    data class ChooseRoute(val variants: List<RouteVariant>) : LegDetermineAction

    /** Название крайней станции подходит нескольким станциям — уточнить станцию (как в справочнике плеча). */
    data class ClarifyStation(val state: AutoFillState.Choose) : LegDetermineAction

    /** Станциями нужно заняться в редакторе плеча: [autoFill] — продолжить подбор в нём (станция не найдена), иначе — править станции. */
    data class FixInEditor(val autoFill: Boolean, val reason: String) : LegDetermineAction

    /** Не получилось (сеть, лимит, занятость сервера) — показать [message] и дать повторить. */
    data class Failed(val message: String) : LegDetermineAction
}

/**
 * Решение по состоянию автоподбора. При сетевом сбое плечо берётся из скачанных участков ([offline], может быть null),
 * как у кнопки «Определить» в блоке плеча. [keepDistance] — у плеча сохраняется введённое вручную расстояние
 * (автоматическое определение на карте: действие происходит без нажатия и не переписывает то, что вводил пользователь).
 * [changeRoute] — идёт смена маршрута определённого плеча: в результат идут станции нового пути, а не прежние плюс новые.
 */
internal fun legDetermineAction(
    state: AutoFillState,
    phase: ServicePhase,
    offline: OfflineLegResult?,
    keepDistance: Boolean = false,
    changeRoute: Boolean = false,
): LegDetermineAction = when (state) {
    AutoFillState.Idle, is AutoFillState.Loading -> LegDetermineAction.Wait
    is AutoFillState.Ready -> {
        val (leg, measured) = applied(phase, mapKm(state.lengthKm), keepDistance) {
            if (changeRoute) LegDetermination.fromRouteChange(it, state) else LegDetermination.fromAutoFill(it, state)
        }
        LegDetermineAction.Apply(leg, LegDetermination.stationNames(state), measured = measured)
    }
    is AutoFillState.ChooseRoute -> LegDetermineAction.ChooseRoute(state.variants)
    is AutoFillState.Choose -> LegDetermineAction.ClarifyStation(state)
    is AutoFillState.Failed -> when (state.failure) {
        AutoFillFailure.STATION_NOT_FOUND -> LegDetermineAction.FixInEditor(
            autoFill = true,
            reason = "Станция ${state.name?.let { "«$it» " }.orEmpty()}не найдена на карте: у неё нет координат, их нужно указать.",
        )
        AutoFillFailure.NO_PATH -> LegDetermineAction.FixInEditor(
            autoFill = false,
            reason = "Между станциями плеча не удалось проложить путь по рельсам: станция может стоять не на той ветке, " +
                "а маршрут быть слишком сложным.",
        )
        else -> {
            val r = offline
            if (r != null) {
                val (leg, measured) = applied(phase, mapKm(r.lengthKm), keepDistance) { LegDetermination.fromOffline(it, r) }
                LegDetermineAction.Apply(
                    leg, r.stations.map { it.name },
                    note = "Нет связи с сервером: плечо определено по скачанному участку «${r.sectionName}».",
                    measured = measured,
                )
            } else {
                // При смене маршрута подсказка о скачанных участках не в помощь: выбранный путь участком не подменяется.
                LegDetermineAction.Failed(
                    state.failure.message() + if (changeRoute) "" else ". Скачайте нужные участки заранее: Профиль → Скачанные участки.",
                )
            }
        }
    }
}

private fun mapKm(lengthKm: Double): Int = kotlin.math.round(lengthKm).toInt()

/** Плечо после результата и правда ли его расстояние теперь — длина пути по карте ([mapKm]). */
private fun applied(phase: ServicePhase, mapKm: Int, keepDistance: Boolean, apply: (ServicePhase) -> ServicePhase): Pair<ServicePhase, Boolean> {
    val own = phase.distance.takeIf { it > 0 }
    // Своё расстояние остаётся с прежней подписью «измерено»: она верна только для него.
    if (!keepDistance || own == null || own == mapKm) return apply(phase) to true
    return apply(phase).copy(distance = own, measuredSignature = phase.measuredSignature) to false
}

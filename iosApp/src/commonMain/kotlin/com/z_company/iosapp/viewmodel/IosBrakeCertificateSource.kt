@file:OptIn(kotlin.time.ExperimentalTime::class)


package com.z_company.iosapp.viewmodel

import com.z_company.core.ResultState
import com.z_company.domain.brake.*
import com.z_company.domain.brake.storage.BrakeCertificateRepository
import com.z_company.domain.brake.storage.BrakeCertificateUseCase
import com.z_company.domain.use_cases.TrainUseCase
import com.z_company.domain.use_cases.RouteUseCase
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.domain.entities.route.UtilsForEntities.findCurrentRoute
import com.z_company.repository.remote_rest.RemoteFeatureFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import com.z_company.domain.repositories.LocomotiveSeriesRepository
import com.z_company.domain.util.toFiniteDoubleOrNull

data class IosBrakeCertificateTrain(val routeId: String, val trainId: String, val title: String)

data class IosBrakeChangeResult(val payload: String?, val issue: String?, val confirmationRequired: Boolean = false)

class IosBrakeCertificateSource(
    private val repository: BrakeCertificateRepository,
    private val trains: TrainUseCase,
    private val routes: RouteUseCase,
    private val settings: SettingsUseCase,
    private val series: LocomotiveSeriesRepository,
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; coerceInputValues = true }
    private val useCase = BrakeCertificateUseCase(repository)
    private val mutex = Mutex()

    fun categories() = BrakeNorms.categories
    fun slopes() = SlopeStep.entries.toList()
    fun calculate(payload: String): BrakeCertificateResult? = decode(payload)?.let(BrakeCertificateEngine::calculate)
    fun speed(payload: String): Int? = decode(payload)?.let(BrakeCertificateEngine::blankSpeedKmh)
    fun isPassenger(payload: String): Boolean =
        decode(payload)?.let { BrakeNorms.category(it.categoryId)?.group == TrainGroup.PASSENGER } == true

    private fun decode(payload: String): BrakeCertificateData? =
        runCatching { json.decodeFromString(BrakeCertificateData.serializer(), payload) }.getOrNull()

    @Throws(Exception::class)
    suspend fun availableTrains(currentOnly: Boolean): List<IosBrakeCertificateTrain> = withContext(Dispatchers.Default) {
        val all = routes.getListRoutes().filterNot { it.basicData.isDeleted }
        val visible = if (currentOnly) listOfNotNull(all.findCurrentRoute(Clock.System.now().toEpochMilliseconds(), settings.getUserSetting())) else all
        visible.flatMap { route ->
            route.trains.mapIndexed { index, train ->
                IosBrakeCertificateTrain(route.basicData.id, train.trainId,
                    train.number?.takeIf(String::isNotBlank)?.let { "Поезд № $it" } ?: "Поезд ${index + 1}")
            }
        }
    }

    private suspend fun train(routeId: String, trainId: String) =
        (trains.getTrainById(trainId).first { it !is ResultState.Loading } as? ResultState.Success)?.data
            ?.takeIf { it.trainId == trainId && it.basicId == routeId }

    @Throws(Exception::class)
    suspend fun load(routeId: String, trainId: String): String? = withContext(Dispatchers.Default) {
        val train = train(routeId, trainId) ?: return@withContext null
        val route = routes.getListRoutes().firstOrNull { it.basicData.id == routeId && !it.basicData.isDeleted }
            ?: return@withContext null
        val loco = route.locomotives.lastOrNull()
        val existing = repository.listByRoute(routeId).firstOrNull { it.trainId == trainId && !it.isDeleted }
            ?.let(useCase::decode)?.takeIf { (it.routeId == null || it.routeId == routeId) && (it.trainId == null || it.trainId == trainId) }
        val seed = existing ?: BrakeCertificateData()
        val name = seed.locoSeries.ifBlank { loco?.series.orEmpty() }
        val passport = LocoSeriesDefaults.passportFor(name, series.getAll().firstOrNull { it.name.trim().equals(name.trim(), true) })
        val candidates = TurnaroundPlanner.candidates(train.stations, Clock.System.now().toEpochMilliseconds())
        val byStation = candidates.associateBy { it.stationId }
        val entries = seed.turnaround.map { entry ->
            val stop = byStation[entry.stationId]
            if (stop == null) entry else entry.copy(
                stationName = stop.stationName.orEmpty().ifBlank { entry.stationName },
                stopClass = stop.stopClass, arrivalMs = stop.arrivalMs, departureMs = stop.departureMs,
            )
        } + candidates.filter { candidate -> seed.turnaround.none { it.stationId == candidate.stationId } }.map {
            TurnaroundEntry("t-" + it.stationId, it.stationId, it.stationName.orEmpty(),
                it.stopClass, it.arrivalMs, it.departureMs, auto = true)
        }
        json.encodeToString(BrakeCertificateData.serializer(), seed.copy(
            routeId = routeId, trainId = trainId,
            weight = seed.weight.ifBlank { train.weight.orEmpty() },
            totalAxles = seed.totalAxles.ifBlank { train.axle.orEmpty() },
            trainNumber = seed.trainNumber.ifBlank { train.number.orEmpty() },
            locoSeries = name,
            locoWeight = seed.locoWeight.ifBlank { passport.weightT?.toString().orEmpty() },
            locoAxles = seed.locoAxles.ifBlank { passport.axleCount?.toString().orEmpty() },
            locoPressure = seed.locoPressure.ifBlank { passport.axleLoadTf?.toString().orEmpty() },
            densityGroup = seed.densityGroup ?: passport.brakeVolumeL?.let { volume -> DensityLocoGroup.entries.firstOrNull { it.liters == volume } },
            turnaround = entries,
            locoNumber = seed.locoNumber.ifBlank { loco?.number.orEmpty() },
        ))
    }

    fun recordChange(payload: String, id: String, station: String, weight: String,
                     changes: List<WagonChange>, cutout: Boolean): IosBrakeChangeResult {
        val data = decode(payload) ?: return IosBrakeChangeResult(null, "Проверьте поля справки.")
        val front = BrakeCertificateEngine.input(data) ?: return IosBrakeChangeResult(null, "Заполните лицевую сторону.")
        if (!TurnaroundPlanner.applies(front.category)) return IosBrakeChangeResult(null, "Оборот для этой категории не ведётся.")
        val previous = TurnaroundCompositionHistory.resolve(front, data.rowsMode, data.turnaround)
        val base = if (previous != null) previous.input ?: return IosBrakeChangeResult(null, "Проверьте предыдущую запись оборота.") else front
        val detailed = previous?.rowsMode ?: data.rowsMode
        val prefix = if (cutout) TurnaroundEntry.BRAKE_CUTOUT_PREFIX else TurnaroundEntry.COMPOSITION_NOTE_PREFIX
        val entry = TurnaroundEntry(prefix + id, stationName = station, testKind = "")
        if (changes.size !in 1..50 || changes.any { !it.isValid || (cutout && it.attached) })
            return IosBrakeChangeResult(null, "Проверьте нажатие и число осей во всех группах.")
        val next = if (cutout) {
            val disabled = changes.map { AxleRowData(it.pressureText, it.axlesText) }
            when (val result = TurnaroundBrakeCutout.calculate(base, disabled, detailed)) {
                is TurnaroundBrakeCutout.Result.Invalid -> return IosBrakeChangeResult(null, result.message)
                is TurnaroundBrakeCutout.Result.Calculated -> TurnaroundBrakeCutout.record(entry, base, disabled, result)
            }
        } else {
            val mass = weight.toFiniteDoubleOrNull()?.takeIf { it > 0 }
            if (mass == null) return IosBrakeChangeResult(null, "Введите новый вес, число осей и нажатие.")
            val result = TurnaroundComposition.compute(base, mass, null, changes, detailed)
                ?: return IosBrakeChangeResult(null, "Недостаточно данных для расчёта.")
            val count = result.derivedAxles?.takeIf { it > 0 }
            val actual = result.actual?.takeIf { it >= 0.0 }
            val required = result.required
            if (result.warnings.isNotEmpty() || count == null || actual == null || required == null) {
                return IosBrakeChangeResult(null, result.warnings.firstOrNull() ?: "Изменение не согласуется с данными состава.")
            }
            entry.copy(newWeight = weight, newAxles = count.toString(),
                newActual = actual.toString(), newRequired = required.toString(), changes = changes)
        }
        return IosBrakeChangeResult(json.encodeToString(BrakeCertificateData.serializer(), data.copy(turnaround = data.turnaround + next)), null)
    }

    fun densityAssessment(payload: String, kind: String): BrakeDensity.Assessment? {
        val data = decode(payload) ?: return null
        val measure = data.measurements.firstOrNull { it.kind == kind } ?: return null
        val seconds = measure.seconds?.takeIf { it.isFinite() && it > 0 } ?: return null
        val reference = data.measurements.firstOrNull { it.kind == "II" }?.seconds?.takeIf { it > 0 && it.isFinite() }
        val axles = data.totalAxles.toIntOrNull() ?: 0
        if (kind == "ROUTE") return BrakeDensity.assessRoute(seconds, reference)
        if (isPassenger(payload)) {
            return if (kind == "II") BrakeDensity.assessPassenger(seconds, measure.drop.toFiniteDoubleOrNull()?.takeIf { it >= 0 }) else null
        }
        if (kind == "IV") {
            if (axles in 1..100) return BrakeDensity.Assessment(BrakeDensity.Verdict.NO_NORM, "До 100 осей включительно не проверяется")
            return BrakeDensity.assessFreightIV(seconds, reference)
        }
        val group = if (data.customVolume.isNotBlank()) {
            (BrakeDensity.groupByVolume(data.customVolume) as? BrakeDensity.VolumeGroup.Found)?.group
        } else data.densityGroup ?: BrakeDensity.groupForLoco(data.locoSeries, data.locoNumber)
        val norm = group?.let { BrakeDensity.minTimeSeconds(it, axles, data.chargePressure.toFiniteDoubleOrNull(),
            data.locoCount.toIntOrNull()?.takeIf { count -> count > 0 } ?: 1) }
        return BrakeDensity.assessFreightII(seconds, norm, group != null)
    }

    fun transferDensity(payload: String, targetId: String?, id: String, nowMs: Long, hhmm: String,
                        confirmed: Boolean): IosBrakeChangeResult {
        val data = decode(payload) ?: return IosBrakeChangeResult(null, "Недостаточно данных.")
        val measure = data.measurements.find { it.kind == "ROUTE" }
        val seconds = measure?.seconds?.takeIf { it.isFinite() && it > 0 }
            ?: return IosBrakeChangeResult(null, "Сначала запишите замер в пути.")
        val applies = BrakeNorms.category(data.categoryId)?.let(TurnaroundPlanner::applies) == true
        val selection = TurnaroundTarget.pick(data.turnaround, targetId, nowMs, applies)
        val list = when (selection) {
            TurnaroundPick.NotApplicable -> return IosBrakeChangeResult(null, "Оборот для этой категории не ведётся.")
            TurnaroundPick.CreateNew -> data.turnaround + TurnaroundEntry("m-" + id, densitySec = seconds, readinessTime = hhmm)
            is TurnaroundPick.Existing -> {
                val entry = data.turnaround.first { it.id == selection.id }
                if (entry.densitySec != null && !confirmed) return IosBrakeChangeResult(
                    null, "Заменить прежний замер: ${entry.densitySec} с → $seconds с?", true,
                )
                data.turnaround.map { if (it.id != entry.id) it else
                    it.copy(densitySec = seconds, readinessTime = if (it.densitySec != null) hhmm else it.readinessTime.ifBlank { hhmm }) }
            }
        }
        return IosBrakeChangeResult(json.encodeToString(BrakeCertificateData.serializer(), data.copy(
            turnaround = list, measurements = data.measurements.filterNot { it.kind == "ROUTE" } +
                DensityMeasurementData("ROUTE", drop = measure?.drop.orEmpty()),
        )), null)
    }

    @Throws(Exception::class)
    suspend fun save(payload: String, routeId: String, trainId: String, newId: String): Boolean = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (train(routeId, trainId) == null ||
                routes.getListRoutes().none { it.basicData.id == routeId && !it.basicData.isDeleted }) return@withLock false
            val data = decode(payload) ?: return@withLock false
            if (data.routeId != routeId || data.trainId != trainId) return@withLock false
            val existing = repository.getByTrain(trainId)
            if (existing != null && (existing.routeId != routeId || existing.trainId != trainId)) return@withLock false
            if (data.id.isNotBlank() && existing?.certificateId != data.id) return@withLock false
            if (repository.getById(newId) != null) return@withLock false
            useCase.save(data.copy(id = existing?.certificateId ?: newId), routeId, trainId) { newId }
            if (RemoteFeatureFlags.remoteCertificatesEnabled) routes.markUnsynchronized(routeId).first { it !is ResultState.Loading }
            true
        }
    }
}

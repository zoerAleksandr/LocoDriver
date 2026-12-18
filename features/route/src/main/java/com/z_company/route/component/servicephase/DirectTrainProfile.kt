package com.z_company.route.component.servicephase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.z_company.core.gps.GpsRecorder
import com.z_company.domain.track.SectionStops
import com.z_company.domain.util.ArrivalPlan
import com.z_company.domain.util.GeoFix
import com.z_company.domain.util.ServicePhaseStationsMerge
import com.z_company.domain.util.TrainMapStop
import com.z_company.route.autorecord.AutoRecordManager
import com.z_company.route.util.DeviceLocation
import com.z_company.route.util.GnssQualityMonitor
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

internal fun profileTrainSectionKey(trainId: String?, ends: Pair<String, String>?): String? {
    if (trainId.isNullOrBlank()) return null
    val from = ends?.first?.let(ServicePhaseStationsMerge::normalizeName).orEmpty()
    val to = ends?.second?.let(ServicePhaseStationsMerge::normalizeName).orEmpty()
    return "$trainId|${from.length}:$from|${to.length}:$to"
}

private data class DirectProfileFix(
    val point: GeoFix,
    val speed: Double?,
    val time: Long,
    val received: Long? = null,
)

/** Тот же полный профиль и модель, но без создания MapLibre, карты и её источников. */
@Composable
internal fun DirectTrainProfile(
    legStops: List<TrainMapStop>,
    train: ProfileTrain?,
    trainReady: Boolean,
    workPeriod: ProfileWorkPeriod?,
    leg: LegContext?,
    sectionId: String?,
    sectionHoldsLeg: Boolean,
    factPreferred: Boolean,
    planKey: String?,
    loadZone: suspend () -> String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val recorderRunning by GpsRecorder.isRunning.collectAsState()
    val sensitivity by TrainMapPrefs.sensitivity(context).collectAsState()
    val gnssMonitor = remember { GnssQualityMonitor(context) }
    val gnss by gnssMonitor.quality.collectAsState()
    val permitted = DeviceLocation.hasPermission(context)
    DisposableEffect(permitted) {
        if (permitted) gnssMonitor.start()
        onDispose { gnssMonitor.stop() }
    }
    var fix by remember {
        mutableStateOf(GpsRecorder.latestPoint.value?.let {
            DirectProfileFix(GeoFix(it.latitude, it.longitude, it.accuracyM), it.speedKmh, it.timeMs)
        })
    }
    LaunchedEffect(recorderRunning, permitted, sensitivity) {
        if (recorderRunning) {
            GpsRecorder.points.collect {
                gnssMonitor.onFix(it.accuracyM)
                fix = DirectProfileFix(GeoFix(it.latitude, it.longitude, it.accuracyM), it.speedKmh, it.timeMs, System.currentTimeMillis())
            }
        } else if (permitted) {
            DeviceLocation.updates(context, sensitivity = sensitivity, onRejected = gnssMonitor::onRejected).collect {
                val now = System.currentTimeMillis()
                gnssMonitor.onFix(it.accuracyM)
                fix = DirectProfileFix(GeoFix(it.latitude, it.longitude, it.accuracyM), it.speedKmh, now, now)
            }
        }
    }
    val model = rememberProfileModel(fix?.point, fix?.speed, fix?.time ?: 0L, legStops, train,
        legEnds = leg?.endNames, workPeriod = workPeriod, fixReceivedAtMs = fix?.received,
        chosenSectionId = sectionId, chosenSectionHoldsLeg = sectionHoldsLeg, factPreferred = factPreferred,
        rememberTrainSection = true)
    val manager: AutoRecordManager = koinInject()
    LaunchedEffect(model, workPeriod) {
        if (workPeriod != null) manager.activateProfileVoiceSession(workPeriod, model)
    }
    var shoulderPick by remember { mutableStateOf(0) }
    LaunchedEffect(shoulderPick) {
        if (shoulderPick > 0) model.followPickedLeg()
    }
    val mapLeg = rememberMapLeg(leg, enabled = true, blocked = false, sectionChoice = model.sectionChoice,
        sectionsAtPosition = model::sectionsAtPosition, chooseSection = { model.choose(it) },
        onPhasePicked = { shoulderPick++ }, shownSectionId = model.section?.id,
        factActive = factPreferred, useFact = { model.useAuto() })
    val stops = if (model.sectionRoutePicked || legStops.size < 2) {
        model.section?.let(SectionStops::from).orEmpty().ifEmpty { legStops }
    } else legStops
    val arrivalKey = arrivalPlanKey(planKey, model.section?.id)
    var plan by remember(arrivalKey) { mutableStateOf(TrainMapPlanStore.load(context, arrivalKey)) }
    var zone by remember { mutableStateOf("GMT+3") }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(planKey) { zone = loadZone() }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    LaunchedEffect(plan, now) {
        if (plan?.let { ArrivalPlan.isStale(it, now) } == true) {
            plan = null
            TrainMapPlanStore.clear(context, arrivalKey)
        }
    }
    val speed = fix?.takeIf { it.received != null && now - it.received < 15_000 }?.speed
    val planDistance = plan?.let { model.axisDistanceTo(it.target) }
    val planZones = if (plan == null) SpeedZonesResult(emptyList()) else model.speedZonesAhead(null, fix?.point)
    ProfileFullScreen(model, onDismiss = onDismiss, speedReady = trainReady && model.train == train && !model.awaitingSpeedCertificate,
        leg = mapLeg?.context ?: leg, gnss = gnss, speedKmh = speed, mapRouteStops = stops,
        onPickShoulder = mapLeg?.let { picker -> { phase ->
            if (phase.id == leg?.phase?.id && model.manualView) model.useAuto()
            picker.pickPhase(phase)
        } },
        plan = plan, planDistanceM = planDistance,
        planNote = if (plan != null && planDistance == null) "Нет подтверждённого положения на оси профиля." else null,
        planAhead = {
            val ahead = model.axisStopsAhead(stops).map { ArrivalPlan.TargetStop(it.target, it.distanceM) }
            ahead.ifEmpty { ArrivalPlan.targetStops(stops, null, null) }
        },
        planEtaSpeedKmh = speed, planShownSpeedKmh = speed, planZones = planZones.zones, planZonesNote = planZones.note,
        planZone = zone, onSavePlan = { plan = it; TrainMapPlanStore.save(context, arrivalKey, it) },
        onCancelPlan = { plan = null; TrainMapPlanStore.clear(context, arrivalKey) })
    WarningOfferSheet(model, model.section?.name ?: leg?.title)
}

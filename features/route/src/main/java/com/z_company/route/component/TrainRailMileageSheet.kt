package com.z_company.route.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.z_company.core.ui.theme.Shapes
import com.z_company.domain.util.ServicePhaseStationsMerge.normalizeName
import com.z_company.repository.remote_rest.response.OsmStationCandidate
import com.z_company.route.component.servicephase.CandidateList
import com.z_company.route.component.servicephase.PhaseRouteMap
import com.z_company.route.component.servicephase.Pst
import com.z_company.route.component.servicephase.PstButton
import com.z_company.route.component.servicephase.PstButtonKind
import com.z_company.route.component.servicephase.PstGrabber
import com.z_company.route.component.servicephase.RouteMapStop
import com.z_company.route.util.RailMileageStop
import com.z_company.route.util.TrainRailMileageRoute
import com.z_company.route.util.singleExactMileageStation
import com.z_company.route.viewmodel.AutoFillFailure
import com.z_company.route.viewmodel.ServicePhaseAutoFillViewModel
import com.z_company.route.viewmodel.message
import com.z_company.domain.util.PointStationResult
import com.z_company.domain.util.RenderedStation
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

private sealed interface RailMileageResult {
    data class Loading(val message: String) : RailMileageResult
    data class ChooseStation(val stop: RailMileageStop, val candidates: List<OsmStationCandidate>) : RailMileageResult
    data class Ready(
        val km: Double,
        val stops: List<RouteMapStop>,
        val line: List<Pair<Double, Double>>,
    ) : RailMileageResult {
        val value = km.toString().removeSuffix(".0")
        val displayValue = value.replace('.', ',')
        val label = "$displayValue км"
    }
    data class Failed(val failure: AutoFillFailure) : RailMileageResult
    data object NoPath : RailMileageResult
}

private fun OsmStationCandidate.point() = latitude to longitude

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrainRailMileageSheet(
    route: TrainRailMileageRoute,
    country: String,
    loadStationPoints: suspend () -> Map<String, Pair<Double, Double>>,
    findStation: suspend (Double, Double, RenderedStation?) -> PointStationResult,
    onMapPointConfirmed: (String, Double, Double) -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val railVm: ServicePhaseAutoFillViewModel = viewModel()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val stops = route.stops
    var result by remember { mutableStateOf<RailMileageResult>(RailMileageResult.Loading("Ищем станции на карте…")) }
    var attempt by remember { mutableIntStateOf(0) }
    var reviewStations by remember { mutableStateOf(false) }
    var editingStation by remember { mutableStateOf<RailMileageStop?>(null) }
    var showMap by remember { mutableStateOf(false) }
    val resolved = remember { mutableMapOf<String, OsmStationCandidate>() }
    var directory by remember { mutableStateOf<Map<String, Pair<Double, Double>>>(emptyMap()) }

    LaunchedEffect(stops, attempt) {
        result = RailMileageResult.Loading("Ищем станции на карте…")
        result = withMinimumRailMileageLoading {
            directory = loadStationPoints()
            val points = stops.map { stop ->
                resolved[stop.id]?.point() ?: directory[normalizeName(stop.name)]
            }.toMutableList()
            for ((index, stop) in stops.withIndex()) {
                if (points[index] != null) continue
                val near = points.withIndex().filter { it.value != null }
                    .sortedBy { kotlin.math.abs(it.index - index) }.mapNotNull { it.value }.distinct().take(4)
                val candidates = railVm.lookup(stop.name, country, near, limit = 30)
                    ?: return@withMinimumRailMileageLoading RailMileageResult.Failed(railVm.lastLookupFailure ?: AutoFillFailure.SERVICE)
                val exact = candidates.singleExactMileageStation(stop.name)
                    ?: return@withMinimumRailMileageLoading RailMileageResult.ChooseStation(stop, candidates)
                resolved[stop.id] = exact
                points[index] = exact.point()
            }

            result = RailMileageResult.Loading("Считаем расстояние по рельсам…")
            val routePoints = points.filterNotNull()
            when (val measurement = railVm.measure(routePoints, withGeometry = true)) {
                is ServicePhaseAutoFillViewModel.MeasureResult.Ok -> if (measurement.lengthKm.isFinite() && measurement.lengthKm > 0) {
                    val mapStops = stops.zip(routePoints).map { (stop, point) ->
                        RouteMapStop(resolved[stop.id]?.name ?: stop.name, point.first, point.second)
                    }
                    RailMileageResult.Ready(measurement.lengthKm, mapStops, measurement.variants.firstOrNull()?.line.orEmpty())
                } else RailMileageResult.NoPath
                ServicePhaseAutoFillViewModel.MeasureResult.NoPath -> RailMileageResult.NoPath
                is ServicePhaseAutoFillViewModel.MeasureResult.Failed -> RailMileageResult.Failed(measurement.failure)
            }
        }
    }

    fun updateMapPoint(isStart: Boolean, candidate: OsmStationCandidate) {
        val stop = if (isStart) stops.first() else stops.last()
        onMapPointConfirmed(stop.name, candidate.latitude, candidate.longitude)
        resolved[stop.id] = candidate
        showMap = false
        result = RailMileageResult.Loading("Считаем расстояние по рельсам…")
        attempt++
    }

    val measured = result as? RailMileageResult.Ready
    if (showMap && measured != null) {
        PhaseRouteMap(
            title = "Расстояние по рельсам · ${measured.label}",
            stops = measured.stops,
            missing = 0,
            measuredLine = measured.line,
            onDismiss = { showMap = false },
            departureName = measured.stops.first().name,
            arrivalName = measured.stops.last().name,
            findStation = findStation,
            onApplyStation = { isStart, station ->
                updateMapPoint(isStart, OsmStationCandidate(
                    name = station.name,
                    latitude = station.latitude,
                    longitude = station.longitude,
                    osmId = station.osmId,
                    esr = station.esr,
                ))
            },
            onApplyTypedName = { isStart, latitude, longitude ->
                val stop = if (isStart) measured.stops.first() else measured.stops.last()
                updateMapPoint(isStart, OsmStationCandidate(name = stop.name, latitude = latitude, longitude = longitude))
            },
        )
        return
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Pst.bg,
        contentColor = Pst.text,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { PstGrabber() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val bodyStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Normal, lineHeight = 22.sp)
            Text(
                text = "Расстояние по рельсам",
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 22.sp, lineHeight = 28.sp),
                modifier = Modifier.semantics { heading() },
            )
            val errorStation = result as? RailMileageResult.ChooseStation
            val stationToFind = editingStation ?: errorStation?.stop
            when {
                stationToFind != null -> {
                    val index = stops.indexOf(stationToFind)
                    val near = stops.withIndex().sortedBy { kotlin.math.abs(it.index - index) }
                        .asSequence().map { it.value }.filter { it.id != stationToFind.id }
                        .mapNotNull { resolved[it.id]?.point() ?: directory[normalizeName(it.name)] }
                        .distinct().take(4).toList()
                    key(stationToFind.id) {
                        RailMileageStationSearch(
                            stop = stationToFind,
                            initialCandidates = errorStation?.candidates.orEmpty(),
                            stationMissing = errorStation != null,
                            lookup = { railVm.lookup(it, country, near, limit = 30) },
                            lookupFailure = { railVm.lastLookupFailure ?: AutoFillFailure.SERVICE },
                            onSelect = { candidate ->
                                resolved[stationToFind.id] = candidate
                                editingStation = null
                                reviewStations = false
                                result = RailMileageResult.Loading("Ищем станции на карте…")
                                attempt++
                            },
                        )
                    }
                    if (editingStation != null) {
                        PstButton("К списку станций", onClick = { editingStation = null }, kind = PstButtonKind.TEXT)
                    }
                }
                reviewStations -> {
                    Text("Выберите станцию, которую хотите уточнить на карте", style = bodyStyle)
                    stops.forEach { stop ->
                        PstButton(
                            text = resolved[stop.id]?.name ?: stop.name,
                            onClick = { editingStation = stop },
                            kind = PstButtonKind.TEXT,
                            maxLines = 2,
                        )
                    }
                }
                else -> when (val current = result) {
                    is RailMileageResult.Loading -> {
                        RailMileageLoading(current.message)
                    }
                    is RailMileageResult.Ready -> {
                        RailMileageSummary(current)
                        PstButton(
                            text = "Установить ${current.label}",
                            onClick = { onConfirm(current.value) },
                            modifier = Modifier.fillMaxWidth(),
                            kind = PstButtonKind.CTA,
                        )
                        if (current.line.size >= 2) {
                            PstButton(
                                text = "Посмотреть на карте",
                                onClick = { showMap = true },
                                modifier = Modifier.fillMaxWidth(),
                                kind = PstButtonKind.OUTLINED,
                                height = 48.dp,
                            )
                        }
                    }
                    is RailMileageResult.Failed -> {
                        Text(current.failure.message(), style = bodyStyle)
                        PstButton("Повторить", onClick = { attempt++ }, height = 48.dp)
                    }
                    RailMileageResult.NoPath -> {
                        Text("По этим станциям не удалось построить путь по рельсам", style = bodyStyle)
                        PstButton("Проверить станции", onClick = { reviewStations = true }, height = 48.dp)
                    }
                    is RailMileageResult.ChooseStation -> Unit
                }
            }
            PstButton(
                text = "Отмена",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                kind = PstButtonKind.TEXT,
                height = 48.dp,
            )
        }
    }
}

@Composable
private fun RailMileageSummary(result: RailMileageResult.Ready) {
    val muted = Pst.textMuted
    Column(
        modifier = Modifier.fillMaxWidth().background(Pst.surface, Shapes.medium).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("По карте", style = MaterialTheme.typography.bodySmall, color = muted)
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(fontSize = 23.sp, color = muted)) { append("≈ ") }
                append(result.displayValue)
                withStyle(SpanStyle(fontSize = 17.sp, color = muted)) { append(" км") }
            },
            style = MaterialTheme.typography.displayMedium.copy(fontSize = 34.sp, lineHeight = 42.sp),
            color = Pst.text,
        )
        HorizontalDivider(color = Pst.border)
        Text(
            text = result.stops.joinToString(" → ") { it.name },
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Normal, lineHeight = 22.sp),
            color = muted,
        )
    }
}

@Composable
private fun RailMileageStationSearch(
    stop: RailMileageStop,
    initialCandidates: List<OsmStationCandidate>,
    stationMissing: Boolean,
    lookup: suspend (String) -> List<OsmStationCandidate>?,
    lookupFailure: () -> AutoFillFailure,
    onSelect: (OsmStationCandidate) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var query by remember { mutableStateOf(stop.name) }
    var candidates by remember { mutableStateOf(initialCandidates) }
    var request by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<AutoFillFailure?>(null) }
    var searched by remember { mutableStateOf(false) }
    val search: () -> Unit = {
        if (query.isNotBlank() && request == null) {
            focusManager.clearFocus()
            request = query.trim()
        }
    }
    LaunchedEffect(request) {
        val name = request ?: return@LaunchedEffect
        failure = null
        val (found, searchFailure) = withMinimumRailMileageLoading {
            val found = lookup(name)
            found to if (found == null) lookupFailure() else null
        }
        candidates = found.orEmpty()
        failure = searchFailure
        searched = true
        request = null
    }

    if (request != null) {
        RailMileageLoading("Ищем станцию на карте…", sphereSize = 72.dp)
    } else {
        Text(
            text = when {
                failure != null -> failure?.message().orEmpty()
                candidates.isNotEmpty() -> "Уточните станцию «${stop.name}»"
                searched -> "Ничего не нашли. Проверьте название станции."
                stationMissing -> "Не нашли «${stop.name}» на карте. Уточните название станции."
                else -> "Найдите «${stop.name}» на карте"
            },
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Normal, lineHeight = 22.sp),
        )
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Название станции") },
        shape = Shapes.medium,
        enabled = request == null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { search() }),
    )
    PstButton("Найти станцию", onClick = search, enabled = query.isNotBlank() && request == null, height = 48.dp)
    if (request == null && candidates.isNotEmpty()) {
        // The entire sheet scrolls. A bounded list keeps search and manual entry accessible with the keyboard open.
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
            CandidateList(candidates, selected = null, onSelect = onSelect)
        }
    }
}

private suspend fun <T> withMinimumRailMileageLoading(load: suspend () -> T): T {
    val startedAt = TimeSource.Monotonic.markNow()
    val result = load()
    delay(1_200.milliseconds - startedAt.elapsedNow())
    return result
}

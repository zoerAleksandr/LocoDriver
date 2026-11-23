package com.z_company.route.component.servicephase

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.LiveProfile
import com.z_company.domain.track.RestrictionKind
import com.z_company.domain.track.RestrictionPass
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.SpeedChart
import com.z_company.domain.track.SpeedProfile
import com.z_company.domain.track.TrackAnalysis
import com.z_company.domain.track.TrackPoint
import com.z_company.domain.track.TrainStopMark
import com.z_company.route.viewmodel.TrainFormViewModel
import kotlin.math.roundToLong

/** Ручная проверка обоих графиков на вымышленном треке. Данные живут только в памяти. */
class SpeedChartDemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme { SpeedChartDemo() } }
    }
}

@Composable
private fun SpeedChartDemo() {
    val demo = remember { DemoTrip() }
    val systemDark = isSystemInDarkTheme()
    var dark by rememberSaveable { mutableStateOf(systemDark) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var selectedTime by rememberSaveable { mutableStateOf<Long?>(null) }
    var stripVisible by rememberSaveable { mutableStateOf(true) }
    val selected = demo.track.points.firstOrNull { it.timeMs == selectedTime }

    CompositionLocalProvider(LocalPstMapColors provides PstMapColors.forMap(dark)) {
        Column(Modifier.fillMaxSize().background(Pst.bg).statusBarsPadding().navigationBarsPadding()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("График скорости · демо", color = Pst.text, style = Pst.sans.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold))
                Text("Поездка с 142-го по 152-й км. Разверните график и коснитесь линии, чтобы посмотреть время, скорость и пикет.", color = Pst.text)
                demo.passes.forEach { pass ->
                    Text("${pass.limitKmh} км/ч  ·  ${pass.kmText()}", color = Pst.text, style = Pst.mono.copy(fontSize = 14.sp))
                }
                PstButton(if (dark) "Светлая тема" else "Тёмная тема", onClick = { dark = !dark }, kind = PstButtonKind.TONAL)
            }
            Spacer(Modifier.weight(1f))
            if (stripVisible) {
                SpeedStrip(
                    height = 88.dp,
                    speedKmh = selected?.speedKmh ?: demo.track.points.last().speedKmh,
                    caption = null,
                    samples = demo.samples,
                    limits = demo.limits,
                    profile = SpeedProfile.FREIGHT,
                    selectedTimeMs = selectedTime,
                    emptyText = "Нет данных о скорости",
                    emptyActionLabel = null,
                    onEmptyAction = null,
                    onExpand = { expanded = true },
                    onHide = { stripVisible = false },
                )
            } else {
                PstButton("Показать мини-график", onClick = { stripVisible = true }, modifier = Modifier.padding(12.dp))
            }
        }

        if (expanded) {
            SpeedChartScreen(
                track = demo.track,
                passes = demo.passes,
                sections = demo.sections,
                selectedTimeMs = selectedTime,
                onSelect = { selectedTime = it?.timeMs },
                onOpenConsent = {},
                railKmAt = { lat, lon -> demo.profile.absKmAt(lat, lon) },
                onDismiss = { expanded = false },
            )
        }
    }
}

private class DemoTrip {
    private val latitude = 0.0
    private val degreesPerMeter = 1.0 / TrackAnalysis.distanceM(latitude, 0.0, latitude, 1.0)
    private val knots = listOf(
        0 to 12, 800 to 76, 1700 to 74, 2200 to 38, 2650 to 48, 3400 to 36, 4250 to 82,
        5300 to 73, 5700 to 57, 6100 to 63, 6500 to 54, 7100 to 76, 7700 to 28,
        7950 to 35, 8200 to 25, 8800 to 0, 9600 to 67, 10_000 to 42,
    ).zipWithNext()

    val profile = LiveProfile(
        SectionProfile(
            id = "demo-speed",
            name = "Тестовый участок",
            fromStation = "Начало",
            toStation = "Конец",
            lengthKm = 10.0,
            axisHash = "demo-speed",
            axis = SectionAxis("demo-speed", "demo-speed", listOf(
                AxisPoint(km = 0.0, lat = latitude, lon = 0.0),
                AxisPoint(km = 10.0, lat = latitude, lon = 10_000 * degreesPerMeter),
            )),
            elements = emptyList(),
            kmMarks = listOf(KmMark(km = 0.0, kmAbs = 142.0)),
            stations = emptyList(),
        ),
        reversed = false,
    )
    val sections = mapOf(profile.section.id to profile.section)

    private val times = mutableMapOf<Int, Long>()
    private val points = buildList {
        var time = 1_795_413_600_000L
        var previousSpeed = knots.first().first.second.toDouble()
        for (m in 0..10_000 step 50) {
            val (a, b) = knots.first { m <= it.second.first }
            val speed = a.second + (b.second - a.second) * (m - a.first).toDouble() / (b.first - a.first)
            if (m > 0) {
                val averageSpeed = ((speed + previousSpeed) / 2).coerceAtLeast(6.0)
                time += (50 * 3600 / averageSpeed).roundToLong()
            }
            val point = TrackPoint(time, latitude, m * degreesPerMeter, speed, 5f)
            times[m] = time
            add(point)
            if (m == 8800) {
                add(point.copy(timeMs = time + 45_000L))
                time += 90_000L
                add(point.copy(timeMs = time))
            }
            previousSpeed = speed
        }
    }
    val track = TrainFormViewModel.TrainMapTrack(
        points = points,
        drawPoints = TrackAnalysis.decimate(points),
        stops = listOf(TrainStopMark(latitude, 8800 * degreesPerMeter, "Тестовая станция", timeAt(8800), timeAt(8800) + 90_000L)),
        zone = "GMT+3",
    )
    val passes = listOf(pass(2200, 3400, 40), pass(5700, 6500, 60), pass(7700, 8200, 30))
    val samples = SpeedChart.buildSeries(track.points)
    val limits = SpeedChart.passedLimits(samples, passes, sections)

    private fun timeAt(m: Int): Long = times.getValue(m)

    private fun pass(fromM: Int, toM: Int, speed: Int): RestrictionPass {
        val exit = timeAt(toM + 300)
        return RestrictionPass(
            trainId = "demo-speed-train",
            warningId = "demo-speed-$fromM",
            routeId = "demo-speed-route",
            sectionId = profile.section.id,
            kind = RestrictionKind.SPEED,
            title = "$speed км/ч",
            limitKmh = speed,
            startAbsKm = 142.0 + fromM / 1000.0,
            endAbsKm = 142.0 + toM / 1000.0,
            enterAt = timeAt(fromM),
            exitAt = exit,
            trainLengthM = 300,
            dir = 1,
            updatedAt = exit,
        )
    }
}

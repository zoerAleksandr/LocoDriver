package com.z_company.route.component

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.route.R
import com.z_company.route.ui.ItemAddingScreen
import com.z_company.route.ui.LocoCouplingButton
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

class LocoChainLayoutTestActivity : ComponentActivity() {
    val positions = ConcurrentHashMap<String, Rect>()
    var rawDensity = 1f
    lateinit var composeView: android.view.View
    fun show(scale: Float) = setContent {
        val density = LocalDensity.current.density
        rawDensity = density
        composeView = LocalView.current
        CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
            MaterialTheme(colorScheme = lightColorScheme(
                primaryContainer = Color(0x804488CC), surface = Color.White, outlineVariant = Color.Red,
            )) {
                Box(Modifier.width(320.dp).onGloballyPositioned { positions["frame"] = it.boundsInRoot() }) {
                    ItemAddingScreen(
                        title = "Локомотив",
                        iconRes = R.drawable.ic_card_locomotive_ref,
                        contentList = listOf("А", "Б", "В"),
                        onChangeElementClick = {}, onNewElementClick = {}, basicId = "layout-test", onDeleteClick = {},
                        boundaryAction = { upper, lower ->
                            Box(Modifier.onGloballyPositioned { positions[upper + lower] = it.boundsInRoot() }) {
                                LocoCouplingButton(linked = lower == "Б", onToggle = {})
                            }
                        },
                    ) { index, label ->
                        Text("2ЭС10 № 725" + (index + 1),
                            modifier = Modifier.onGloballyPositioned { positions[label] = it.boundsInRoot() },
                            style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class LocoChainLayoutInstrumentedTest {
    @Test fun buttonStraddlesPairWithoutCoveringDataOrDeleteAtTwoFontScales() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        for (scale in listOf(1f, 2f)) {
            val intent = Intent(instrument.targetContext, LocoChainLayoutTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = instrument.startActivitySync(intent) as LocoChainLayoutTestActivity
            try {
                instrument.runOnMainSync { activity.show(scale) }
                var coords: Map<String, Rect> = emptyMap()
                var density = 1f
                for (attempt in 0 until 40) {
                    instrument.waitForIdleSync()
                    instrument.runOnMainSync {
                        coords = activity.positions.toMap()
                        density = activity.rawDensity
                    }
                    if (coords.keys.containsAll(listOf("frame", "А", "Б", "В", "АБ", "БВ"))) break
                    Thread.sleep(25)
                }
                assertEquals("Two links and three rows at font scale $scale", 6, coords.size)
                for ((top, bottom) in listOf("А" to "Б", "Б" to "В")) {
                    val above = checkNotNull(coords[top])
                    val below = checkNotNull(coords[bottom])
                    val button = checkNotNull(coords[top + bottom])
                    val frame = checkNotNull(coords["frame"])
                    assertTrue("On the boundary at scale $scale", button.center.y > above.center.y && button.center.y < below.center.y)
                    assertTrue("Series and number uncovered at scale $scale", maxOf(above.right, below.right) < button.left)
                    assertTrue("Delete uncovered at scale $scale", button.right <= frame.right - density * 51f)
                    assertEquals(48f, button.width / density, 1f)
                }
                assertTrue(checkNotNull(coords["АБ"]).bottom < checkNotNull(coords["БВ"]).top)
                // Deliberately translucent theme + red divider: sample the active pill at the divider.
                // This point is inside the fill and outside the icon and border.
                val button = checkNotNull(coords["АБ"])
                val origin = IntArray(2)
                instrument.runOnMainSync { activity.composeView.getLocationOnScreen(origin) }
                Thread.sleep(100)
                val screen = checkNotNull(instrument.uiAutomation.takeScreenshot())
                try {
                    val x = origin[0] + (button.center.x - 12f * density).roundToInt()
                    val y = origin[1] + button.center.y.roundToInt()
                    for (dy in -1..1) {
                        val rgb = screen.getPixel(x, y + dy)
                        assertTrue("Divider must not show through at font scale $scale, y-offset $dy: " + rgb.toUInt().toString(16),
                            abs(android.graphics.Color.red(rgb) - 161) <= 3 &&
                                abs(android.graphics.Color.green(rgb) - 195) <= 3 &&
                                abs(android.graphics.Color.blue(rgb) - 229) <= 3)
                    }
                } finally {
                    screen.recycle()
                }
            } finally {
                instrument.runOnMainSync { activity.finish() }
                instrument.waitForIdleSync()
            }
        }
    }
}

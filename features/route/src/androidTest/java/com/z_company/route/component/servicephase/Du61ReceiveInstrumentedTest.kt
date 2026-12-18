package com.z_company.route.component.servicephase

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private const val FIXTURE_SECTION = "550e8400-e29b-41d4-a716-446655440000"
private const val WRONG_SECTION = "650e8400-e29b-41d4-a716-446655440000"
private const val FIXTURE_KEY = "$FIXTURE_SECTION|+|альфа>бета"

private fun section(id: String) = SectionProfile(
    id, "Тестовый участок", "Альфа", "Бета", 10.0, "test-axis",
    SectionAxis(id, "test-axis", listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(10.0, 55.09, 37.0))),
    listOf(ProfileElement(0.0, 10.0)), listOf(KmMark(0.0, 100.0)), emptyList(),
)

class Du61TestReceiverActivity : ComponentActivity() {
    @Volatile var importDismissed = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = checkNotNull(intent.dataString)
        val scope = checkNotNull(intent.getStringExtra("receiver"))
        val store = TrackWarningStore(getSharedPreferences(scope, Context.MODE_PRIVATE))
        setContent {
            MaterialTheme {
                var dismissed by remember { mutableStateOf(false) }
                Text("Мои ДУ-61")
                if (!dismissed) Du61ImportReview(url, { dismissed = true; importDismissed = true }, store) { ids ->
                    ids.filter { it == FIXTURE_SECTION }.associateWith(::section)
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class Du61ReceiveInstrumentedTest {
    @Test fun importingFiveSplitCommonWarningsDoesNotCreateDuplicates() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "du61_merge_" + UUID.randomUUID()
        val store = TrackWarningStore(ctx.getSharedPreferences(name, Context.MODE_PRIVATE))
        val warnings = (1..5).map { i ->
            TrackWarning(UUID.nameUUIDFromBytes("fixture-$i".toByteArray()).toString(), FIXTURE_SECTION,
                100.0 + i, 100.1 + i, i.toDouble(), i + 0.1, WarningType.SPEED, 40 + i, "ТЕСТ", "Альфа — Бета")
        }
        val neutral = "$FIXTURE_SECTION|*|альфа>бета"
        val reverse = "$FIXTURE_SECTION|-|бета>альфа"
        try {
            store.save(neutral, warnings.take(2))
            store.save(reverse, warnings.drop(2))
            val original = store.archive()
            assertEquals(5, original.size)
            assertEquals(setOf("section:$FIXTURE_SECTION"), original.map { it.groupKey }.toSet())
            assertEquals(0, store.importPast(warnings.map { neutral to it }, rejectLegacyDuplicates = true))
            assertEquals(original.toSet(), store.archive().toSet())
            assertEquals(2, store.load(neutral, FIXTURE_SECTION).size)
            assertEquals(3, store.load(reverse, FIXTURE_SECTION).size)
        } finally {
            ctx.deleteSharedPreferences(name)
        }
    }


    @Test fun deleteSavedWarningRemovesCopiesWithoutTouchingOtherRowsOrActiveWarnings() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "du61_delete_" + UUID.randomUUID()
        val store = TrackWarningStore(ctx.getSharedPreferences(name, Context.MODE_PRIVATE))
        val first = TrackWarning("test-delete", FIXTURE_SECTION, 103.0, 103.1, 3.0, 3.1,
            WarningType.SPEED, 45, "ТЕСТ", "Альфа — Бета")
        val kept = first.copy(id = "test-keep", speedKmh = 55)
        val second = first.copy(id = "test-delete-second", speedKmh = 60)
        val reverse = "$FIXTURE_SECTION|-|бета>альфа"
        try {
            store.save(FIXTURE_KEY, listOf(first, second, kept))
            store.save(reverse, listOf(first))
            store.setMapActive(FIXTURE_KEY, first.id, true)
            assertTrue(store.deletePastBatch(listOf(first, second))?.contains("действующее") == true)
            assertEquals(3, store.loadAll(FIXTURE_SECTION).size)
            assertEquals(setOf(first.id), store.mapActiveIds(FIXTURE_KEY))
            store.setMapActive(FIXTURE_KEY, first.id, false)
            assertTrue(store.deletePastBatch(listOf(first, second.copy(speedKmh = 99))) != null)
            assertEquals(3, store.loadAll(FIXTURE_SECTION).size)
            assertEquals(null, store.deletePastBatch(listOf(first, second)))
            assertEquals(listOf(kept), store.loadAll(FIXTURE_SECTION))
            assertTrue(store.load(reverse, FIXTURE_SECTION).isEmpty())
        } finally {
            ctx.deleteSharedPreferences(name)
        }
    }


    @Test fun receivedLinkSavesOnlyVerifiedRowsInIndependentArchiveAndNeverActivates() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val senderName = "du61_sender_" + UUID.randomUUID()
        val receiverName = "du61_receiver_" + UUID.randomUUID()
        val sender = TrackWarningStore(context.getSharedPreferences(senderName, Context.MODE_PRIVATE))
        val receiver = TrackWarningStore(context.getSharedPreferences(receiverName, Context.MODE_PRIVATE))
        val own = section(FIXTURE_SECTION)
        val missing = section(WRONG_SECTION)
        fun warning(id: String, p: SectionProfile, km: Double, speed: Int, place: String) =
            TrackWarning(id, p.id, km, km + 0.1, 0.0, 0.0, WarningType.SPEED, speed, "ТЕСТ, не для движения", place)
        val first = warning("sender-1", own, 103.0, 45, "ТЕСТ Альфа — Бета")
        val second = warning("sender-2", own, 104.0, 60, "ТЕСТ Бета")
        val unavailable = warning("sender-3", missing, 103.0, 25, "ТЕСТ: другой участок")
        sender.save(FIXTURE_KEY, listOf(first, second))
        fun link(vararg warnings: Pair<TrackWarning, SectionProfile>): String {
            val entries = warnings.map { (w, profile) -> checkNotNull(Du61ShareLink.portable(w, profile)) }
            val shared = checkNotNull(du61OutgoingMessage(entries, emptyList(), "Альфа — Бета"))
            return shared.lineSequence().single { it.startsWith("https://") }
        }
        val ui = instrument.uiAutomation
        val accessibility = ui.serviceInfo
        accessibility.flags = accessibility.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        ui.serviceInfo = accessibility
        fun roots() = ui.windows.mapNotNull { it.root } + listOfNotNull(ui.rootInActiveWindow)
        fun find(node: AccessibilityNodeInfo, title: String): AccessibilityNodeInfo? {
            if (node.text?.toString() == title || node.contentDescription?.toString() == title) return node
            return (0 until node.childCount).asSequence().mapNotNull(node::getChild)
                .mapNotNull { find(it, title) }.firstOrNull()
        }
        fun node(title: String): AccessibilityNodeInfo? =
            roots().asSequence().mapNotNull { find(it, title) }.firstOrNull()
        fun await(title: String): AccessibilityNodeInfo {
            repeat(80) {
                instrument.waitForIdleSync()
                node(title)?.let { return it }
                Thread.sleep(100)
            }
            fun visibleText(n: AccessibilityNodeInfo): List<String> =
                listOfNotNull(n.text?.toString(), n.contentDescription?.toString()) +
                    (0 until n.childCount).mapNotNull(n::getChild).flatMap(::visibleText)
            error("Не найдено на экране импорта: $title. Видно: " + roots().flatMap(::visibleText).distinct().take(40))
        }
        fun clickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo {
            var n: AccessibilityNodeInfo? = node
            while (n != null) {
                if (n.isClickable) return n
                n = n.parent
            }
            return node
        }
        fun click(title: String) {
            await(title)
            repeat(60) {
                instrument.waitForIdleSync()
                val action = node(title)?.let(::clickable)
                if (action?.isEnabled == true && action.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                Thread.sleep(100)
            }
            error("Кнопка не стала доступной: $title")
        }
        fun session(url: String, missingItem: Boolean, decline: Boolean = false) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url), context, Du61TestReceiverActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("receiver", receiverName)
            val activity = instrument.startActivitySync(intent) as Du61TestReceiverActivity
            try {
                await("Импорт ДУ-61")
                val save = "Сохранить"
                if (missingItem) {
                    await("Участок недоступен. Запись не сохранится.")
                    click("ТЕСТ: другой участок")
                }
                assertFalse("До выбора направления сохранение недоступно", clickable(await(save)).isEnabled)
                if (decline) {
                    click("Не сохранять")
                } else {
                    click("Альфа → Бета")
                    click(save)
                }
                repeat(80) {
                    if (!activity.importDismissed) {
                        instrument.waitForIdleSync()
                        Thread.sleep(25)
                    }
                }
                assertTrue("Шторка закрывается после выбора", activity.importDismissed)
                await("Мои ДУ-61")
            } finally {
                instrument.runOnMainSync { activity.finish() }
                instrument.waitForIdleSync()
            }
        }
        try {
            assertTrue(receiver.archive().isEmpty())
            session(link(first to own), missingItem = false, decline = true)
            assertTrue(receiver.archive().isEmpty())
            session(link(first to own), missingItem = false)
            assertEquals(listOf(45), receiver.archive().map { it.warning.speedKmh })
            val group = link(unavailable to missing, first to own, second to own)
            session(group, missingItem = true)
            assertEquals(setOf(45, 60), receiver.archive().map { it.warning.speedKmh }.toSet())
            assertEquals(setOf(FIXTURE_KEY), receiver.archive().map { it.storageKey }.toSet())
            assertTrue(receiver.mapActiveIds(FIXTURE_KEY).isEmpty())
            assertTrue(context.getSharedPreferences(receiverName, Context.MODE_PRIVATE).all.keys.none { it.startsWith("map_active:") })
            session(group, missingItem = true)
            assertEquals(2, receiver.archive().size)
            assertEquals(setOf("sender-1", "sender-2"), sender.archive().map { it.warning.id }.toSet())
        } finally {
            context.deleteSharedPreferences(senderName)
            context.deleteSharedPreferences(receiverName)
        }
    }
}

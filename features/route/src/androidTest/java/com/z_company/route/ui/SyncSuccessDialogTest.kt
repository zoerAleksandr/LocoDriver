package com.z_company.route.ui

import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.core.ui.theme.LocoAppTheme
import com.z_company.route.viewmodel.SyncType
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

class SyncSuccessTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val type = SyncType.valueOf(checkNotNull(intent.getStringExtra("type")))
        setContent {
            LocoAppTheme {
                var dismissed by remember { mutableStateOf(false) }
                if (dismissed) Text("Окно закрыто")
                else SyncProgressDialog(showDialog = false, isSyncSuccess = true, isSyncComplete = true,
                    syncType = type, progressMap = emptyMap(), syncRouteErrors = emptyList(),
                    syncRoutesTotalAttempted = 0, syncRoutesSavedCount = 0, onDismiss = { dismissed = true })
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class SyncSuccessDialogTest {
    @Test fun resultUsesShortTitleAndSingleDoneAction() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val ui = instrument.uiAutomation
        fun find(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? =
            if (node.text?.toString() == text) node
            else (0 until node.childCount).asSequence().mapNotNull(node::getChild)
                .mapNotNull { find(it, text) }.firstOrNull()
        fun visible(text: String) = ui.rootInActiveWindow?.let { find(it, text) }
        fun await(text: String): AccessibilityNodeInfo {
            repeat(80) {
                instrument.waitForIdleSync()
                visible(text)?.let { return it }
                Thread.sleep(100)
            }
            error("Не найдено на экране: $text")
        }
        val cases = listOf(SyncType.Sync to "Синхронизация завершена", SyncType.Upload to "Выгрузка завершена",
            SyncType.Download to "Загрузка завершена")
        for ((type, title) in cases) {
            val ctx = instrument.targetContext
            val intent = Intent(ctx, SyncSuccessTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("type", type.name)
            val activity = instrument.startActivitySync(intent)
            try {
                await(title)
                assertNull(visible("Данные успешно синхронизированы."))
                assertNull(visible("Отлично!"))
                val done = await("Готово")
                val clickable = generateSequence(done) { it.parent }.first { it.isClickable }
                assertTrue(clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await("Окно закрыто")
            } finally {
                instrument.runOnMainSync { activity.finish() }
                instrument.waitForIdleSync()
            }
        }
    }
}

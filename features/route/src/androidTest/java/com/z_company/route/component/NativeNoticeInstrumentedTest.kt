package com.z_company.route.component

import android.content.Intent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.z_company.core.ui.snackbar.AppToast
import com.z_company.core.ui.snackbar.showAppNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeNoticeInstrumentedTest {
    @Test fun routeConfirmationUsesToastButUndoRemainsActionable() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, LocoChainLayoutTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as LocoChainLayoutTestActivity
        try {
            instrument.runOnMainSync {
                activity.show(1f)
                AppToast.initialize(activity)
            }
            val host = SnackbarHostState()
            withTimeout(3_000) {
                val result = withContext(Dispatchers.Main) { host.showAppNotice("Тест: маршрут сохранён") }
                assertEquals(SnackbarResult.Dismissed, result)
                assertNull(host.currentSnackbarData)

                val pending = async(Dispatchers.Main) {
                    host.showAppNotice(message = "Тест: маршрут удалён", actionLabel = "Отменить")
                }
                while (host.currentSnackbarData == null) delay(10)
                withContext(Dispatchers.Main) {
                    val data = checkNotNull(host.currentSnackbarData)
                    assertEquals("Отменить", data.visuals.actionLabel)
                    data.performAction()
                }
                assertEquals(SnackbarResult.ActionPerformed, pending.await())
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
        }
    }
}

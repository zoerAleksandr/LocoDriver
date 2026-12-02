package com.z_company.loco_driver.widget

import android.content.BroadcastReceiver
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.updateAll
import com.z_company.core.sendToSentry
import io.sentry.kotlin.multiplatform.Sentry
import io.sentry.kotlin.multiplatform.protocol.Breadcrumb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

internal fun BroadcastReceiver.requestWidgetRefreshAfterUpdate(context: Context, widget: GlanceAppWidget) {
    val broadcast = goAsync()
    val appContext = context.applicationContext
    val widgetType = widget.javaClass.simpleName
    CoroutineScope(Dispatchers.Main).launch {
        try {
            Sentry.addBreadcrumb(Breadcrumb.info("$widgetType package replacement: requesting refresh"))
            withTimeout(8_000) {
                widget.updateAll(appContext)
            }
            Sentry.addBreadcrumb(Breadcrumb.info("$widgetType package replacement: refresh requested"))
        } catch (_: TimeoutCancellationException) {
            IllegalStateException("Widget refresh request exceeded its broadcast deadline")
                .sendToSentry(widgetType, "requestRefreshAfterUpdate")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            error.sendToSentry(widgetType, "requestRefreshAfterUpdate")
        } finally {
            broadcast.finish()
        }
    }
}

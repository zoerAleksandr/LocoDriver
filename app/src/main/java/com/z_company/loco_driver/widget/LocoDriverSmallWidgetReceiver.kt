package com.z_company.loco_driver.widget

import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

class LocoDriverSmallWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LocoDriverSmallWidget()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            requestWidgetRefreshAfterUpdate(context, glanceAppWidget)
        } else {
            super.onReceive(context, intent)
        }
    }
}

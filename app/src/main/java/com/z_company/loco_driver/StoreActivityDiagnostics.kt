package com.z_company.loco_driver

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import io.sentry.kotlin.multiplatform.Sentry
import io.sentry.kotlin.multiplatform.protocol.Breadcrumb

internal object StoreActivityDiagnostics : Application.ActivityLifecycleCallbacks {
    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        val launcher = when (activity.javaClass.name) {
            "com.android.billingclient.api.ProxyBillingActivity" -> "play_billing"
            "ru.rustore.sdk.activitylauncher.RuStoreActivityLauncher" -> "rustore"
            else -> return
        }
        val hasExtras = runCatching { activity.intent?.extras?.isEmpty == false }.getOrNull()
        val newTask = ((activity.intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_NEW_TASK) != 0
        Sentry.addBreadcrumb(
            Breadcrumb.info(
                "store_activity launcher=$launcher restored=${savedInstanceState != null} " +
                    "has_extras=$hasExtras new_task=$newTask",
            ),
        )
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

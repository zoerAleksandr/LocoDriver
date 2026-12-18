package com.z_company.route.component.servicephase

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.z_company.work_manager.FeatureUsage
import kotlinx.coroutines.delay

/** Не учитываем короткое открытие, фон и пустой профиль. Время на экранном устройстве не сохраняется. */
@Composable
internal fun RecordFeatureUsage(kind: FeatureUsage.Kind, visible: Boolean) {
    val screenContext = LocalContext.current
    val context = screenContext.applicationContext
    // Вложенный Dialog может оставить lifecycle навигационного экрана в STARTED.
    // Видимость самого экрана задана композицией; фон определяем по окну Activity.
    val owner = (screenContext.hostActivity() as? LifecycleOwner) ?: LocalLifecycleOwner.current
    LaunchedEffect(kind, visible, owner, context) {
        if (!visible) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(60_000)
                runCatching { FeatureUsage.mark(context, kind) }
            }
        }
    }
}

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext?.hostActivity()
    else -> null
}

package com.z_company.core.ui.snackbar

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult

/** Shared short, passive Android feedback. Use a snackbar or dialog for any action. */
object AppToast {
    @Volatile private var appContext: Context? = null
    private var replacement: Toast? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    fun canShowShort(message: String): Boolean =
        appContext != null && useNativeNotice(message, null, false, SnackbarDuration.Short)

    fun show(message: String, long: Boolean = false, replacePrevious: Boolean = false): Boolean {
        val context = appContext ?: return false
        if (message.isBlank()) return false
        fun display() {
            if (replacePrevious) replacement?.cancel()
            val toast = Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT)
            if (replacePrevious) replacement = toast
            toast.show()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) display()
        else Handler(Looper.getMainLooper()).post { display() }
        return true
    }
}

/** Android text toasts are limited to two lines. Keep long, persistent and actionable messages in-app. */
internal fun useNativeNotice(
    message: String,
    actionLabel: String?,
    withDismissAction: Boolean,
    duration: SnackbarDuration,
): Boolean = actionLabel == null && !withDismissAction && duration == SnackbarDuration.Short &&
    message.isNotBlank() && message.length <= 64 && '\n' !in message && '\r' !in message

suspend fun SnackbarHostState.showAppNotice(
    message: String,
    actionLabel: String? = null,
    withDismissAction: Boolean = false,
    duration: SnackbarDuration = if (actionLabel == null) SnackbarDuration.Short else SnackbarDuration.Indefinite,
): SnackbarResult {
    if (useNativeNotice(message, actionLabel, withDismissAction, duration) && AppToast.show(message)) {
        return SnackbarResult.Dismissed
    }
    return showSnackbar(message, actionLabel, withDismissAction, duration)
}

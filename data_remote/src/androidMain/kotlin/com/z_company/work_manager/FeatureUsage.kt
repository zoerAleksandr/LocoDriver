package com.z_company.work_manager

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.z_company.domain.use_cases.SettingsUseCase
import com.z_company.repository.remote_rest.RemoteRestClient
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Отдельно от диагностики: не передаёт аккаунт, версию устройства или данные поездки. */
object FeatureUsage : KoinComponent {
    enum class Kind(val bit: Int, val proBit: Int = 0) { MAP(1, 8), PROFILE(2, 16), ROUTE_SAVED(4) }

    private val settings: SettingsUseCase by inject()
    private const val WORK = "feature_usage_daily"
    private const val DAY_MS = 86_400_000L
    private const val QUEUE_DAYS = 30L
    private const val ID = "installation"
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("feature_usage_daily", Context.MODE_PRIVATE)

    @Synchronized fun mark(context: Context, kind: Kind) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val day = now / DAY_MS
        val pro = kind.proBit != 0 && runCatching { settings.getUserSetting().subscriptionPeriod > now }.getOrDefault(false)
        val mask = kind.bit or (if (pro) kind.proBit else 0)
        val seen = prefs.getInt("seen:$day", 0)
        val added = mask and seen.inv()
        if (added == 0) return
        val pending = prefs.getInt("pending:$day", 0)
        val edit = prefs.edit().putInt("seen:$day", seen or mask).putInt("pending:$day", pending or added)
        prefs.all.keys.filter {
            val n = it.substringAfter(':', "").toLongOrNull()
            n != null && n < day - QUEUE_DAYS
        }.forEach { edit.remove(it) }
        if (!prefs.contains(ID)) edit.putString(ID, UUID.randomUUID().toString())
        edit.apply()
        // Отладочные эмуляторы оставляют отметки локально и не засоряют статистику.
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<FeatureUsageWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    internal data class Batch(val id: String, val days: Map<Long, Int>)

    @Synchronized internal fun batch(context: Context): Batch? {
        val prefs = prefs(context)
        val id = prefs.getString(ID, null) ?: return null
        val today = System.currentTimeMillis() / DAY_MS
        val days = prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith("pending:")) return@mapNotNull null
            val day = key.substringAfter(':').toLongOrNull() ?: return@mapNotNull null
            if (day !in (today - QUEUE_DAYS)..today || value !is Int) return@mapNotNull null
            day to value
        }.toMap()
        return if (days.isEmpty()) null else Batch(id, days)
    }

    @Synchronized internal fun isCurrent(context: Context, batch: Batch): Boolean =
        prefs(context).getString(ID, null) == batch.id

    @Synchronized internal fun acknowledge(context: Context, batch: Batch) {
        val prefs = prefs(context)
        if (prefs.getString(ID, null) != batch.id) return
        val edit = prefs.edit()
        batch.days.forEach { (day, sent) ->
            val key = "pending:$day"
            val remaining = prefs.getInt(key, 0) and sent.inv()
            if (remaining == 0) edit.remove(key) else edit.putInt(key, remaining)
        }
        edit.apply()
    }
}

class FeatureUsageWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val batch = FeatureUsage.batch(applicationContext) ?: return@withContext Result.success()
        val days = JSONArray()
        batch.days.forEach { (day, mask) -> days.put(JSONObject().put("day", day).put("mask", mask)) }
        val payload = JSONObject().put("installation", batch.id).put("days", days).toString().toByteArray(Charsets.UTF_8)
        if (!FeatureUsage.isCurrent(applicationContext, batch)) return@withContext Result.success()
        try {
            // Отдельное соединение: без Authorization, кук и переадресации на другой хост.
            val connection = URL(RemoteRestClient.PROD_BASE_URL + "v1/feature-usage/days").openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.useCaches = false
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
                if (connection.responseCode != 204) return@withContext retryOrStop()
                FeatureUsage.acknowledge(applicationContext, batch)
                Result.success()
            } finally {
                connection.disconnect()
            }
        } catch (_: java.io.IOException) {
            retryOrStop()
        }
    }

    private fun retryOrStop(): Result = if (runAttemptCount >= 12) Result.success() else Result.retry()
}

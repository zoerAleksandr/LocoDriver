package com.z_company.loco_driver.track

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.z_company.repository.SecureTokenStorage
import com.z_company.repository.remote_rest.tracks.TripContributor
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

/**
 * Фоновая отправка поездок (согласие №2 «Передавать обезличенные данные»): после сеанса «АВТО»
 * и при старте приложения. Только при сети; сбои повторяются с экспоненциальной паузой. Без входа
 * в аккаунт и без согласия ничего не отправляет; отзыв согласия удаляет накопленное. Координаты
 * не логируются.
 */
class TripUploadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params), KoinComponent {

    private val contributor: TripContributor by inject()
    private val tokenStorage: SecureTokenStorage by inject()

    override suspend fun doWork(): Result {
        val token = tokenStorage.getAuthBearerTokenFlow().first()
        // Без входа поездки остаются до недели; отозванное согласие обрабатывает сам contributor.
        if (token.isNullOrBlank()) return Result.success()
        val report = contributor.run("Bearer $token")
        // Метрика (без координат): в logcat видно, сколько поездок ушло/осталось.
        android.util.Log.i("trip_upload", "outcome=${report.outcome} sent=${report.sent} skipped=${report.skipped} attempt=$runAttemptCount")
        return when (report.outcome) {
            TripContributor.Outcome.RETRY_LATER ->
                if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
            else -> Result.success()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 8
    }
}

/** Постановка [TripUploadWorker] в WorkManager. */
object TripUploadScheduler {
    private const val NAME = "trip_upload"

    fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<TripUploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
    }

    /** Согласие №2 отозвано: отменить ожидающую отправку (накопленное удаляет contributor). */
    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}

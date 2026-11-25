package com.z_company.core.gps

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.z_company.domain.gnss.GnssQuality
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Переиспользуемая GPS-запись: foreground service + поток точек. Не знает ни про поезд, ни про
 * навигатор; потребитель подписывается на [points] и сам решает, что делать с данными.
 *
 * Контракт:
 *  - [start] — запускает service (разрешение на геолокацию должно быть уже выдано, а приложение
 *    находиться на экране: иначе Android 12+ не разрешит стартовать location-service);
 *  - [stop] — останавливает; то же делает действие «Выключить» в уведомлении;
 *  - [points] — горячий поток фиксов (без повторов для опоздавших подписчиков);
 *  - [isRunning] — true между start и stop (в т.ч. если остановку инициировало уведомление).
 * Работает в одном процессе с приложением: поток живёт, пока жив service.
 */
object GpsRecorder {

    private val _points = MutableSharedFlow<GpsPoint>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val points: SharedFlow<GpsPoint> = _points.asSharedFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    /** True only when the GPS service is owned by the automatic trip recorder. */
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    /** Последний принятый GPS фикс для мгновенного восстановления положения при повторном открытии карты. */
    private val _latestPoint = MutableStateFlow<GpsPoint?>(null)
    val latestPoint: StateFlow<GpsPoint?> = _latestPoint.asStateFlow()

    fun restoreLatestPoint(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("gps_recorder", Context.MODE_PRIVATE)
        val time = prefs.getLong("last_point_time", 0L)
        if (time <= 0L || System.currentTimeMillis() - time > 24 * 60 * 60 * 1000L) return
        val lat = java.lang.Double.longBitsToDouble(prefs.getLong("last_point_lat", 0L))
        val lon = java.lang.Double.longBitsToDouble(prefs.getLong("last_point_lon", 0L))
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        _latestPoint.value = GpsPoint(
            time, lat, lon,
            prefs.getFloat("last_point_speed", -1f).takeIf { it >= 0f },
            prefs.getFloat("last_point_accuracy", -1f).takeIf { it >= 0f },
        )
    }

    internal fun clearLatestPoint(context: Context) {
        _latestPoint.value = null
        context.applicationContext.getSharedPreferences("gps_recorder", Context.MODE_PRIVATE).edit()
            .remove("last_point_time").remove("last_point_lat").remove("last_point_lon")
            .remove("last_point_speed").remove("last_point_accuracy").apply()
    }

    /** false, пока GPS-провайдер выключен в системе. */
    private val _gpsAvailable = MutableStateFlow(true)
    val gpsAvailable: StateFlow<Boolean> = _gpsAvailable.asStateFlow()

    /**
     * Качество связи со спутниками (раз в секунду, пока служба работает; вне записи - UNKNOWN). Правила уровней и
     * сглаживание - `domain.gnss` (SCREEN_SPECS §6.9).
     */
    private val _quality = MutableStateFlow(GnssQuality())
    val quality: StateFlow<GnssQuality> = _quality.asStateFlow()

    /** Запуск; повторный вызов при работающей записи только обновляет текст уведомления. */
    fun start(context: Context, config: GpsRecorderConfig) {
        val intent = Intent(context, GpsRecordingService::class.java)
            .setAction(GpsRecordingService.ACTION_START)
            .putExtra(GpsRecordingService.EXTRA_TITLE, config.notificationTitle)
            .putExtra(GpsRecordingService.EXTRA_TEXT, config.notificationText)
            .putExtra(GpsRecordingService.EXTRA_STOP_LABEL, config.stopActionLabel)
            .putExtra(GpsRecordingService.EXTRA_ICON, config.smallIconRes)
            .putExtra(GpsRecordingService.EXTRA_CHANNEL, config.channelName)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
        // Останавливаем только владельца автозаписи; фоновая озвучка профиля может продолжать использовать GPS-службу.
        runCatching {
            context.startService(
                Intent(context, GpsRecordingService::class.java).setAction(GpsRecordingService.ACTION_STOP),
            )
        }
    }

    /** GPS в фоне на время активного служебного маршрута, без записи автотрека. */
    fun startWorkSession(context: Context, endAtMs: Long?) {
        val intent = Intent(context, GpsRecordingService::class.java)
            .setAction(GpsRecordingService.ACTION_START_WORK_SESSION)
            .putExtra(GpsRecordingService.EXTRA_END_AT_MS, endAtMs ?: 0L)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stopWorkSession(context: Context) {
        runCatching {
            context.startService(Intent(context, GpsRecordingService::class.java).setAction(GpsRecordingService.ACTION_STOP_WORK_SESSION))
        }
    }

    /** Фоновый источник GPS для голосовых оповещений профиля пути (без записи точек как автозаписи). */
    fun startProfileVoice(context: Context, config: GpsRecorderConfig) {
        val intent = Intent(context, GpsRecordingService::class.java)
            .setAction(GpsRecordingService.ACTION_START_PROFILE_VOICE)
            .putExtra(GpsRecordingService.EXTRA_TITLE, config.notificationTitle)
            .putExtra(GpsRecordingService.EXTRA_TEXT, config.notificationText)
            .putExtra(GpsRecordingService.EXTRA_STOP_LABEL, config.stopActionLabel)
            .putExtra(GpsRecordingService.EXTRA_ICON, config.smallIconRes)
            .putExtra(GpsRecordingService.EXTRA_CHANNEL, config.channelName)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stopProfileVoice(context: Context) {
        runCatching {
            context.startService(
                Intent(context, GpsRecordingService::class.java).setAction(GpsRecordingService.ACTION_STOP_PROFILE_VOICE),
            )
        }
    }

    internal fun emit(point: GpsPoint) {
        _latestPoint.value = point
        _points.tryEmit(point)
    }

    internal fun setRunning(value: Boolean) {
        _isRunning.value = value
    }

    internal fun setRecording(value: Boolean) {
        _isRecording.value = value
    }

    internal fun setQuality(value: GnssQuality) {
        _quality.value = value
    }

    internal fun setGpsAvailable(value: Boolean) {
        _gpsAvailable.value = value
    }
}

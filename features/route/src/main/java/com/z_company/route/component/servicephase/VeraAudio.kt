package com.z_company.route.component.servicephase

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import com.z_company.domain.track.WarnPhrases
import com.z_company.domain.track.WarnFragmentTexts
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Вызывается при запуске приложения и сразу возвращает управление. */
fun warmWarningVoice(context: Context) {
    val appContext = context.applicationContext
    CoroutineScope(Dispatchers.Default).launch {
        val settings = WarningVoiceSettings(appContext)
        if (settings.enabled) {
            val keys = WarnPhrases.speedLimit(45, 5, 40).keys +
                WarnPhrases.crossing(0).keys + WarnPhrases.crossing(2000).keys
            val pack = settings.voicePack
            VeraAudio.prepare(appContext, pack, keys) { VeraAudio.warmRemaining(appContext, pack) }
        }
    }
}

/** Общий кэш декодированных фрагментов на время жизни процесса. Все загрузки идут на рабочем потоке. */
internal object VeraAudio {
    data class Clip(val id: Int, val durationMs: Int)
    data class Prepared(val pool: SoundPool, val clips: List<Clip>)

    private data class Pending(val key: Pair<String, String>, val clip: Clip)
    private val dispatch = CoroutineScope(Dispatchers.Default)
    private val worker by lazy {
        Handler(HandlerThread("VeraAudio", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper)
    }
    private val main = Handler(Looper.getMainLooper())
    private val loaded = mutableMapOf<Pair<String, String>, Clip>()
    private val pending = mutableMapOf<Int, Pending>()
    private val waiters = mutableMapOf<Pair<String, String>, MutableList<(Clip?) -> Unit>>()
    private val warmingPacks = mutableSetOf<String>()
    private val pool by lazy {
        SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .build()
            .also { soundPool ->
                soundPool.setOnLoadCompleteListener { _, id, status ->
                    val item = pending.remove(id) ?: return@setOnLoadCompleteListener
                    val clip = item.clip.takeIf { status == 0 }
                    if (clip != null) loaded[item.key] = clip
                    else soundPool.unload(id)
                    complete(item.key, clip)
                }
            }
    }

    fun prepare(context: Context, pack: String, keys: List<String>, onReady: (Prepared?) -> Unit) {
        dispatch.launch {
            worker.postAtFrontOfQueue { prepareOnWorker(context, pack, keys, onReady) }
        }
    }

    /** Прогрев по одному файлу: запрос живой фразы проходит раньше очередного файла. */
    fun warmRemaining(context: Context, pack: String) {
        dispatch.launch {
            worker.post {
                val soundPool = runCatching { pool }.getOrNull() ?: return@post
                if (!warmingPacks.add(pack)) return@post
                val keys = WarnFragmentTexts.TEXTS.keys.iterator()
                fun next() {
                    while (keys.hasNext()) {
                        val key = pack to keys.next()
                        if (key in loaded) continue
                        load(context, soundPool, key) { worker.post { next() } }
                        return
                    }
                }
                next()
            }
        }
    }

    /** Другой локальный проигрыватель на случай отказа SoundPool. */
    fun playDirect(context: Context, pack: String, keys: List<String>, onDone: (Boolean) -> Unit): () -> Unit {
        val cancelled = AtomicBoolean()
        // Читается и изменяется только на рабочем потоке.
        var player: MediaPlayer? = null
        var timeout: Runnable? = null

        fun release() {
            timeout?.let { worker.removeCallbacks(it) }
            timeout = null
            val current = player
            player = null
            runCatching { current?.release() }
        }

        fun finish(success: Boolean) {
            release()
            main.post { if (!cancelled.get()) onDone(success) }
        }

        fun next(index: Int) {
            if (cancelled.get()) return
            if (index == keys.size) {
                finish(true)
                return
            }
            runCatching {
                val current = MediaPlayer()
                player = current
                fun fail() { if (player === current) finish(false) }
                current.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                current.setOnPreparedListener {
                    if (player === current && !cancelled.get()) {
                        runCatching { current.start() }.onFailure { fail() }
                    }
                }
                current.setOnErrorListener { _, _, _ -> fail(); true }
                current.setOnCompletionListener {
                    if (player === current) {
                        release()
                        next(index + 1)
                    }
                }
                context.assets.openFd("${WarnPhrases.ASSET_DIR}/$pack/${keys[index]}.ogg").use { asset ->
                    current.setDataSource(asset.fileDescriptor, asset.startOffset, asset.length)
                }
                timeout = Runnable { fail() }.also { worker.postDelayed(it, 15_000) }
                current.prepareAsync()
            }.onFailure { finish(false) }
        }

        dispatch.launch { worker.postAtFrontOfQueue { next(0) } }
        return {
            cancelled.set(true)
            dispatch.launch { worker.postAtFrontOfQueue { release() } }
        }
    }

    private fun prepareOnWorker(context: Context, pack: String, keys: List<String>, onReady: (Prepared?) -> Unit) {
        val uniqueKeys = keys.distinct()
        if (uniqueKeys.isEmpty()) {
            main.post { onReady(null) }
            return
        }
        val clips = mutableMapOf<String, Clip>()
        var remaining = uniqueKeys.size
        var finished = false
        fun finish(audio: Prepared?) {
            if (finished) return
            finished = true
            main.post { onReady(audio) }
        }
        val soundPool = runCatching { pool }.getOrElse {
            finish(null)
            return
        }
        for (key in uniqueKeys) {
            load(context, soundPool, pack to key) { clip ->
                if (clip != null) clips[key] = clip
                if (--remaining == 0) finish(
                    if (clips.size == uniqueKeys.size) Prepared(soundPool, keys.map(clips::getValue)) else null,
                )
            }
        }
    }

    private fun load(context: Context, pool: SoundPool, key: Pair<String, String>, onReady: (Clip?) -> Unit) {
        loaded[key]?.let { onReady(it); return }
        waiters[key]?.let { it.add(onReady); return }
        waiters[key] = mutableListOf(onReady)
        val clip = runCatching {
            context.assets.openFd("${WarnPhrases.ASSET_DIR}/${key.first}/${key.second}.ogg").use { asset ->
                val duration = durationMs(asset)
                val id = pool.load(asset, 1)
                check(id != 0)
                Clip(id, duration)
            }
        }.getOrNull()
        if (clip == null) complete(key, null)
        else {
            val item = Pending(key, clip)
            pending[clip.id] = item
            worker.postDelayed({
                if (pending[clip.id] === item) {
                    pending.remove(clip.id)
                    pool.unload(clip.id)
                    complete(key, null)
                }
            }, 8_000)
        }
    }

    private fun complete(key: Pair<String, String>, clip: Clip?) {
        waiters.remove(key)?.forEach { it(clip) }
    }

    private fun durationMs(asset: AssetFileDescriptor): Int {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(asset.fileDescriptor, asset.startOffset, asset.length)
            val duration = (0 until extractor.trackCount).mapNotNull { index ->
                val format = extractor.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else null
            }.maxOrNull() ?: error("У фрагмента нет длительности")
            check(duration > 0)
            return ((duration + 999) / 1000).toInt()
        } finally {
            extractor.release()
        }
    }
}

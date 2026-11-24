package com.z_company.route.component.servicephase

import com.z_company.domain.track.WarningSpeechPriority
import com.z_company.domain.track.WarningSpeechQueue

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.VoiceCategory
import com.z_company.domain.track.VoiceCategorySettings
import com.z_company.domain.track.VoiceRepeat
import com.z_company.domain.track.WarnFragmentTexts
import com.z_company.domain.track.WarnPhrase
import com.z_company.domain.track.WarnPhrases
import com.z_company.domain.track.WarningType
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Предупреждения по участкам: хранятся на устройстве (SharedPreferences, JSON по ключу «участок + направление + плечо») и на сервер не уходят. Список
 * сохранённых живёт между поездками - при повторном проследовании участка их предлагается применить снова.
 */
internal class TrackWarningStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("track_warnings", Context.MODE_PRIVATE),
    )

    /** [key] - ключ хранения ([ProfileModel.warningsKey]: участок + направление + плечо), [sectionId] - id участка в самих записях. */
    fun load(key: String, sectionId: String): List<TrackWarning> = runCatching {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).map { fromJson(sectionId, arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    /** История участка: предупреждения всех ключей (плечо/направление) участка без повторов. */
    fun loadAll(sectionId: String): List<TrackWarning> = runCatching {
        prefs.all.keys.filter { it == sectionId || it.startsWith("$sectionId|") }.flatMap { load(it, sectionId) }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    /** История только из ключей выбранного плеча и направления его следования. */
    fun loadEvery(from: String, to: String): List<TrackWarning> = runCatching {
        fun norm(value: String) = value.lowercase().filter { it.isLetterOrDigit() }
        val wanted = "${norm(from)}>${norm(to)}"
        prefs.all.keys
            .filter { key -> key.substringAfterLast('|', "") == wanted }
            .flatMap { load(it, it.substringBefore('|')) }
            .distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun save(key: String, list: List<TrackWarning>) {
        runCatching {
            if (list.isEmpty()) prefs.edit().remove(key).apply()
            else prefs.edit().putString(key, JSONArray(list.map { toJson(it) }).toString()).apply()
        }
    }

    fun mapActiveIds(key: String): Set<String> = prefs.getStringSet("map_active:$key|active", null).orEmpty()

    fun setMapActive(key: String, id: String, active: Boolean): Set<String> {
        val storageKey = "map_active:$key|active"
        val before = mapActiveIds(key)
        val after = if (active) before + id else before - id
        prefs.edit().apply {
            if (after.isEmpty()) remove(storageKey) else putStringSet(storageKey, after)
        }.apply()
        return after
    }

    /** Заменить предупреждение [w] во всех ключах его участка (плечо/направление) - правка из «Ограничений поезда». */
    fun updateEverywhere(w: TrackWarning) = mutateEverywhere(w.sectionId) { list -> list.map { if (it.id == w.id) w else it } }

    /** Убрать предупреждение [id] участка [sectionId] из всех ключей. */
    fun removeEverywhere(sectionId: String, id: String) = mutateEverywhere(sectionId) { list -> list.filter { it.id != id } }

    private fun mutateEverywhere(sectionId: String, change: (List<TrackWarning>) -> List<TrackWarning>) {
        runCatching {
            prefs.all.keys.filter { it == sectionId || it.startsWith("$sectionId|") }.forEach { key ->
                val before = load(key, sectionId)
                val after = change(before)
                if (after != before) save(key, after)
            }
        }
    }

    private fun toJson(w: TrackWarning) = JSONObject().apply {
        put("id", w.id)
        w.startAbsKm?.let { put("sa", it) }
        w.endAbsKm?.let { put("ea", it) }
        put("sr", w.startRelKm)
        put("er", w.endRelKm)
        put("t", w.type.name)
        w.speedKmh?.let { put("v", it) }
        put("n", w.note)
        put("p", w.place)
        w.trackLabel?.let { put("trackLabel", it) }
    }

    private fun fromJson(sectionId: String, o: JSONObject) = TrackWarning(
        id = o.getString("id"),
        sectionId = sectionId,
        startAbsKm = if (o.has("sa")) o.getDouble("sa") else null,
        endAbsKm = if (o.has("ea")) o.getDouble("ea") else null,
        startRelKm = o.getDouble("sr"),
        endRelKm = o.getDouble("er"),
        type = runCatching { WarningType.valueOf(o.getString("t")) }.getOrDefault(WarningType.OTHER),
        speedKmh = if (o.has("v")) o.getInt("v") else null,
        note = o.optString("n"),
        place = o.optString("p"),
        trackLabel = o.optString("trackLabel").takeIf { it.isNotBlank() },
    )
}

/** Настройки голосовых предупреждений: включено, за сколько метров, как часто повторять, голос и скорость речи. */
internal class WarningVoiceSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("warning_voice", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }

    /** Имя голоса TTS; пусто - голос по умолчанию для русского. */
    var voiceName: String
        get() = prefs.getString("voice", "") ?: ""
        set(v) { prefs.edit().putString("voice", v).apply() }

    var rate: Float
        get() = prefs.getFloat("rate", 1.0f)
        set(v) { prefs.edit().putFloat("rate", v).apply() }

    /** Голосовой пакет предзаписи; сейчас один — Вера. */
    var voicePack: String
        get() = prefs.getString("voicePack", "vera")?.takeIf { it in KNOWN_PACKS } ?: "vera"
        set(v) { prefs.edit().putString("voicePack", v).apply() }

    companion object {
        val KNOWN_PACKS = setOf("vera")
    }

    /** Настройки категории ([VoiceCategory]): переключатель, дистанция, политика повтора. */
    fun category(c: VoiceCategory): VoiceCategorySettings {
        val p = "cat.${c.name}"
        val enabled = prefs.getBoolean("$p.on", true)
        val legacyDu61 = c == VoiceCategory.DU61
        val distance = prefs.getInt("$p.dist", if (legacyDu61) prefs.getInt("distance", 2000) else 2000)
        val repeat: VoiceRepeat = when (prefs.getString("$p.rep", null)) {
            "time" -> VoiceRepeat.Time(prefs.getInt("$p.repTime", 30))
            "dist" -> VoiceRepeat.Distance(
                prefs.getString("$p.repSteps", null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it > 0 }
                    ?: listOf(500),
            )
            else -> if (legacyDu61 && prefs.contains("repeat")) {
                val seconds = prefs.getInt("repeat", 30)
                if (seconds > 0) VoiceRepeat.Time(seconds) else VoiceRepeat.Once
            } else {
                VoiceRepeat.Distance(listOf(500))
            }
        }
        return VoiceCategorySettings(enabled, distance, repeat)
    }

    fun setCategory(c: VoiceCategory, s: VoiceCategorySettings) {
        val p = "cat.${c.name}"
        val e = prefs.edit()
            .putBoolean("$p.on", s.enabled)
            .putInt("$p.dist", s.distanceM)
            .putString("$p.rep", when (s.repeat) {
                VoiceRepeat.Once -> "once"
                is VoiceRepeat.Time -> "time"
                is VoiceRepeat.Distance -> "dist"
            })
        when (val r = s.repeat) {
            is VoiceRepeat.Time -> e.putInt("$p.repTime", r.intervalSec)
            is VoiceRepeat.Distance -> e.putString("$p.repSteps", r.steps.joinToString(","))
            VoiceRepeat.Once -> Unit
        }
        e.apply()
    }
}

/**
 * Озвучка. Приоритет - предзаписанные фрагменты (ogg из assets, сборка фразы по ключам [WarnPhrase.keys] через [SoundPool];
 * работает на любом устройстве без TTS-движка и Google-сервисов), произвольные тексты (note, «хвосты») и полное отсутствие
 * фрагментов - фолбэк в системный TextToSpeech (русский), которого может и не быть. Сообщения идут через очередь с приоритетами
 * ([WarningSpeechQueue]): заход на место ограничения, затем лежащее впереди, затем выход всем составом, затем «больше
 * предупреждений нет». Воспроизведение и очередь управляются на главном потоке. Освобождается через [shutdown].
 */
internal class WarningVoice(context: Context, private val settings: WarningVoiceSettings) {
    private val appContext = context.applicationContext
    private var ttsReady = false
    private var tts: TextToSpeech? = null
    private val queue = WarningSpeechQueue()
    private var speaking = false
    private val handler = Handler(Looper.getMainLooper())
    private val playbackCallbacks = Any()
    private var playingClip: Pair<SoundPool, Int>? = null
    private var utteranceNumber = 0L
    private var activeUtteranceId: String? = null
    private var closed = false

    /** Ключ фрагмента → soundId и длительность (мс). */
    private var clips = emptyMap<String, Pair<Int, Int>>()
    private var soundPool: SoundPool? = null
    private var clipsReady = false
    private var loadedPack: String? = null
    private var packLoading = false

    init {
        tts = TextToSpeech(appContext) { status ->
            handler.post {
                if (closed || status != TextToSpeech.SUCCESS) return@post
                ttsReady = true
                apply()
                runCatching {
                    tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) = finishUtterance(utteranceId)
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) = finishUtterance(utteranceId)
                    })
                }
            }
        }
        ensurePack()
    }

    /** Пакет (голос) изменился в настройках — фоново перезагружаем фрагменты, пока играет старый. */
    private fun ensurePack() {
        val pack = settings.voicePack
        if (loadedPack == pack || packLoading) return
        packLoading = true
        Thread {
            val pool = SoundPool.Builder()
                .setMaxStreams(1)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            val newClips = HashMap<String, Pair<Int, Int>>()
            var failed = 0
            for (key in WarnFragmentTexts.TEXTS.keys) {
                runCatching {
                    val afd = appContext.assets.openFd("${WarnPhrases.ASSET_DIR}/$pack/$key.ogg")
                    val durationMs = audioDurationMs(afd)
                    val id = pool.load(afd, 1)
                    newClips[key] = id to durationMs
                }.onFailure { failed++ }
            }
            handler.post {
                if (closed) {
                    pool.release()
                    return@post
                }
                clips = newClips
                soundPool?.release()
                soundPool = pool
                clipsReady = newClips.isNotEmpty() && failed == 0
                loadedPack = pack
                packLoading = false
            }
        }.start()
    }

    /** Длительность ogg через MediaExtractor. */
    private fun audioDurationMs(afd: AssetFileDescriptor): Int = runCatching {
        val extractor = MediaExtractor()
        extractor.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
        var us = -1L
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            if (format.containsKey(MediaFormat.KEY_DURATION)) us = maxOf(us, format.getLong(MediaFormat.KEY_DURATION))
        }
        extractor.release()
        if (us > 0) (us / 1000).toInt() else 0
    }.getOrDefault(0)

    /** Русские голоса устройства для выбора в настройках (используются только фолбэком). */
    fun voices(): List<Voice> = runCatching {
        tts?.voices.orEmpty().filter { it.locale.language == "ru" && !it.isNetworkConnectionRequired }.sortedBy { it.name }
    }.getOrDefault(emptyList())

    /** Применить текущие настройки (язык, голос, скорость) - влияет на TTS-фолбэк. */
    fun apply() {
        val t = tts ?: return
        if (!ttsReady) return
        runCatching {
            t.language = Locale("ru", "RU")
            settings.voiceName.takeIf { it.isNotBlank() }?.let { name -> t.voices?.firstOrNull { it.name == name }?.let { t.voice = it } }
            t.setSpeechRate(settings.rate)
        }
    }

    /** Поставить сообщение в очередь с приоритетом; если сейчас тишина - начать говорить. */
    fun speak(phrase: WarnPhrase, priority: WarningSpeechPriority = WarningSpeechPriority.AHEAD) {
        if (closed || !settings.enabled) return
        ensurePack() // голос сменили в настройках — перезагружаем фрагменты
        queue.add(phrase, priority)
        speakNext()
    }

    /** Текстовая фраза (фолбэк-путь). */
    fun speak(text: String, priority: WarningSpeechPriority = WarningSpeechPriority.AHEAD) =
        speak(WarnPhrases.text(text), priority)

    private fun finishUtterance(utteranceId: String?) {
        handler.post {
            if (utteranceId != null && activeUtteranceId == utteranceId) {
                activeUtteranceId = null
                finished()
            }
        }
    }

    /** Фраза закончилась (или не удалась): говорить следующую по приоритету. */
    private fun finished() {
        speaking = false
        speakNext()
    }

    private fun speakNext() {
        if (speaking) return
        val phrase = queue.poll() ?: return
        speaking = true
        // Фрагменты: на устройстве без ассетов (clips пуст) фраза всё равно дойдёт до TTS по тексту.
        if (phrase.keys.isNotEmpty() && clipsReady) { playKeys(phrase) } else { speakFallback(phrase) }
    }

    /** Последовательное проигрывание фрагментов; затем [WarnPhrase.tail] (если есть) - в TTS. */
    private fun playKeys(phrase: WarnPhrase) {
        val pool = soundPool ?: return speakFallback(phrase)
        val phraseClips = phrase.keys.map { clips[it] ?: return speakFallback(phrase) }
        var playAtMs = SystemClock.uptimeMillis()
        for ((id, durationMs) in phraseClips) {
            handler.postAtTime({
                val streamId = runCatching { pool.play(id, 1f, 1f, 1, 0, 1f) }.getOrDefault(0)
                if (streamId != 0) playingClip = pool to streamId
            }, playbackCallbacks, playAtMs)
            playAtMs += durationMs.coerceAtLeast(0) + GAP_MS
        }
        val tail = phrase.tail
        handler.postAtTime({
            if (tail.isNullOrBlank() || !ttsSpeak(tail)) finished() else Unit
        }, playbackCallbacks, playAtMs)
    }

    private fun speakFallback(phrase: WarnPhrase) {
        val text = phrase.text
        val tail = phrase.tail
        val full = if (tail.isNullOrBlank()) text else "$text. $tail"
        if (!ttsSpeak(full)) finished()
    }

    /** Говорить TTS; false - движка нет (проигрывание закончено: иначе очередь встала бы навсегда). */
    private fun ttsSpeak(text: String): Boolean {
        if (!ttsReady) return false
        val utteranceId = "warning-${++utteranceNumber}"
        val status = runCatching { tts?.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId) }.getOrNull()
        if (status != TextToSpeech.SUCCESS) return false
        activeUtteranceId = utteranceId
        return true
    }

    fun stop() {
        if (!speaking && queue.isEmpty && playingClip == null) return
        queue.clear()
        handler.removeCallbacksAndMessages(playbackCallbacks)
        playingClip?.let { (pool, streamId) -> runCatching { pool.stop(streamId) } }
        playingClip = null
        if (activeUtteranceId != null) {
            activeUtteranceId = null
            runCatching { tts?.stop() }
        }
        speaking = false
    }

    fun shutdown() {
        closed = true
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
        runCatching { soundPool?.release() }
        soundPool = null
        clips = emptyMap()
        clipsReady = false
    }

    companion object {
        /** Пауза между фрагментами собранной фразы, мс. */
        private const val GAP_MS = 0L
    }
}

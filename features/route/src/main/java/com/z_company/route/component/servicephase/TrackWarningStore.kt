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

    /** За сколько метров до начала зоны начать озвучку. */
    var distanceM: Int
        get() = prefs.getInt("distance", 1500)
        set(v) { prefs.edit().putInt("distance", v).apply() }

    /** Через сколько секунд повторять; 0 - один раз. */
    var repeatSec: Int
        get() = prefs.getInt("repeat", 30)
        set(v) { prefs.edit().putInt("repeat", v).apply() }

    /** Имя голоса TTS; пусто - голос по умолчанию для русского. */
    var voiceName: String
        get() = prefs.getString("voice", "") ?: ""
        set(v) { prefs.edit().putString("voice", v).apply() }

    var rate: Float
        get() = prefs.getFloat("rate", 1.0f)
        set(v) { prefs.edit().putFloat("rate", v).apply() }

    /** Голосовой пакет предзаписи: "oksana" (женский) или "zahar" (мужской); каталог assets/warnings/<пакет>/. */
    var voicePack: String
        get() = prefs.getString("voicePack", "oksana")?.takeIf { it in KNOWN_PACKS } ?: "oksana"
        set(v) { prefs.edit().putString("voicePack", v).apply() }

    companion object {
        val KNOWN_PACKS = setOf("oksana", "zahar")
    }

    /** Настройки категории ([VoiceCategory]): переключатель, дистанция, политика повтора. */
    fun category(c: VoiceCategory): VoiceCategorySettings {
        val p = "cat.${c.name}"
        val enabled = prefs.getBoolean("$p.on", true)
        val distance = prefs.getInt("$p.dist", defaultDistance(c))
        val repeat: VoiceRepeat = when (prefs.getString("$p.rep", null)) {
            "time" -> VoiceRepeat.Time(prefs.getInt("$p.repTime", 30))
            "dist" -> VoiceRepeat.Distance(
                prefs.getString("$p.repSteps", null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it > 0 }
                    ?: listOf(500),
            )
            else -> defaultRepeat(c)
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

    /** Дистанция по умолчанию: за 2 км (решение владельца). */
    private fun defaultDistance(c: VoiceCategory) = 2000

    /** Повтор по умолчанию: один повтор за 500 м. */
    private fun defaultRepeat(c: VoiceCategory): VoiceRepeat = VoiceRepeat.Distance(listOf(500))
}

/**
 * Озвучка. Приоритет - предзаписанные фрагменты (ogg из assets, сборка фразы по ключам [WarnPhrase.keys] через [SoundPool];
 * работает на любом устройстве без TTS-движка и Google-сервисов), произвольные тексты (note, «хвосты») и полное отсутствие
 * фрагментов - фолбэк в системный TextToSpeech (русский), которого может и не быть. Сообщения идут через очередь с приоритетами
 * ([WarningSpeechQueue]): заход на место ограничения, затем лежащее впереди, затем выход всем составом, затем «больше
 * предупреждений нет»; говорящееся сейчас не обрывается. Освобождается через [shutdown].
 */
internal class WarningVoice(context: Context, private val settings: WarningVoiceSettings) {
    private val appContext = context.applicationContext
    private var ttsReady = false
    private var tts: TextToSpeech? = null
    private val queue = WarningSpeechQueue()
    private var speaking = false
    private val handler = Handler(Looper.getMainLooper())

    /** soundId -> длительность, мс; загрузка ассетов идёт в фоне, [clipsReady] - все загружены. */
    private val clips = HashMap<String, Pair<Int, Int>>()
    private var soundPool: SoundPool? = null
    private var clipsReady = false
    private var loadedPack: String? = null
    private var packLoading = false

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                apply()
                runCatching {
                    tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) = finished()
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) = finished()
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
                    synchronized(newClips) { newClips[key] = id to durationMs }
                }.onFailure { failed++ }
            }
            synchronized(clips) { clips.clear(); clips.putAll(newClips) }
            val old = soundPool
            soundPool = pool
            runCatching { old?.release() }
            clipsReady = newClips.isNotEmpty() && failed == 0
            loadedPack = pack
            packLoading = false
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
        if (!settings.enabled) return
        ensurePack() // голос сменили в настройках — перезагружаем фрагменты
        synchronized(queue) { queue.add(phrase, priority) }
        speakNext()
    }

    /** Текстовая фраза (фолбэк-путь). */
    fun speak(text: String, priority: WarningSpeechPriority = WarningSpeechPriority.AHEAD) =
        speak(WarnPhrases.text(text), priority)

    /** Фраза закончилась (или не удалась): говорить следующую по приоритету. */
    private fun finished() {
        synchronized(queue) { speaking = false }
        speakNext()
    }

    private fun speakNext() {
        val phrase = synchronized(queue) {
            if (speaking) return
            queue.poll().also { speaking = it != null }
        } ?: return
        // Фрагменты: на устройстве без ассетов (clips пуст) фраза всё равно дойдёт до TTS по тексту.
        if (phrase.keys.isNotEmpty() && clipsReady) { playKeys(phrase) } else { speakFallback(phrase) }
    }

    /** Последовательное проигрывание фрагментов; затем [WarnPhrase.tail] (если есть) - в TTS. */
    private fun playKeys(phrase: WarnPhrase) {
        var offsetMs = 0L
        for (key in phrase.keys) {
            val clip = synchronized(clips) { clips[key] }
            if (clip == null) { // не загрузился - всю фразу в TTS, чтобы не молчать
                handler.post { speakFallback(phrase) }
                return
            }
            val (id, durationMs) = clip
            handler.postDelayed({ runCatching { soundPool?.play(id, 1f, 1f, 1, 0, 1f) } }, offsetMs)
            offsetMs += durationMs.coerceAtLeast(0) + GAP_MS
        }
        val tail = phrase.tail
        handler.postDelayed({
            if (tail.isNullOrBlank() || !ttsSpeak(tail)) finished() else Unit
        }, offsetMs)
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
        val ok = runCatching { tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "warning") }.getOrNull()
        return ok == TextToSpeech.SUCCESS
    }

    /** Движок не говорит (страховка от потерянного onDone: иначе очередь встала бы навсегда). */
    private fun ttsIdle(): Boolean = runCatching { tts?.isSpeaking != true }.getOrDefault(true)

    fun shutdown() {
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        ttsReady = false
        handler.removeCallbacksAndMessages(null)
        runCatching { soundPool?.release() }
        soundPool = null
        synchronized(clips) { clips.clear() }
        clipsReady = false
        synchronized(queue) { queue.clear(); speaking = false }
    }

    companion object {
        /** Пауза между фрагментами собранной фразы, мс. */
        private const val GAP_MS = 0L
    }
}

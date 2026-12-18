package com.z_company.route.component.servicephase

import com.z_company.domain.track.WarningSpeechPriority
import com.z_company.domain.track.WarningSpeechQueue
import com.z_company.domain.track.WarningSpeech

import android.content.Context
import android.content.SharedPreferences
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.z_company.domain.track.BrakeTestLocation
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.VoiceCategory
import com.z_company.domain.track.VoiceCategorySettings
import com.z_company.domain.track.VoiceRepeat
import com.z_company.domain.track.WarnPhrase
import com.z_company.domain.track.WarnPhrases
import com.z_company.domain.track.WarningRepeatGuard
import com.z_company.domain.track.WarningType
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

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
        val reversed = "${norm(to)}>${norm(from)}"
        prefs.all.keys
            .filter { key ->
                val parts = key.split('|', limit = 3)
                parts.getOrNull(2) == wanted || (parts.getOrNull(1) == "*" && parts.getOrNull(2) == reversed)
            }
            .flatMap { load(it, it.substringBefore('|')) }
            .distinctBy { it.id }
    }.getOrDefault(emptyList())

    /** Снимок для «ДУ-61» на Главной. Использует ту же историю, без копирования и активации. */
    fun archive(): List<Du61ArchiveEntry> = synchronized(prefs) {
        val entries = prefs.all.entries.asSequence()
            .filter { (key, value) -> !key.startsWith("map_active:") && value is String && value.startsWith("[") }
            .flatMap { (key, _) ->
                val sectionId = key.substringBefore('|')
                val parts = key.split('|', limit = 3)
                val leg = parts.getOrNull(2)?.takeUnless { parts.getOrNull(1) == "*" }?.takeIf {
                    val ends = it.split('>', limit = 2)
                    ends.size == 2 && ends.all(String::isNotBlank)
                }
                load(key, sectionId).asSequence().map { Du61ArchiveEntry(leg, it, key) }
            }
            .toList()
        du61MergeSplitCommonImports(entries)
    }

    fun save(key: String, list: List<TrackWarning>) {
        runCatching {
            if (list.isEmpty()) prefs.edit().remove(key).apply()
            else prefs.edit().putString(key, JSONArray(list.map { toJson(it) }).toString()).apply()
        }
    }

    fun mapActiveIds(key: String): Set<String> = prefs.getStringSet("map_active:$key|active", null).orEmpty()

    fun setMapActive(key: String, id: String, active: Boolean): Set<String> = synchronized(prefs) {
        val storageKey = "map_active:$key|active"
        val before = mapActiveIds(key)
        val after = if (active) before + id else before - id
        prefs.edit().apply {
            if (after.isEmpty()) remove(storageKey) else putStringSet(storageKey, after)
        }.apply()
        after
    }

    /** Заменить предупреждение [w] во всех ключах его участка (плечо/направление) - правка из «Ограничений поезда». */
    fun updateEverywhere(w: TrackWarning) = mutateEverywhere(w.sectionId) { list -> list.map { if (it.id == w.id) w else it } }

    /** Правит шаблон истории в исходных ключах, не меняя активность и не создавая новую запись. */
    fun replacePast(original: TrackWarning, updated: TrackWarning): Boolean = synchronized(prefs) {
        if (original.id != updated.id || original.sectionId != updated.sectionId) return@synchronized false
        runCatching {
            val owners = prefs.all.keys.filter { it == original.sectionId || it.startsWith("${original.sectionId}|") }
                .map { key -> key to load(key, original.sectionId) }
                .filter { (_, entries) -> entries.any { it.id == original.id } }
            if (owners.isEmpty() || owners.none { (_, entries) -> original in entries }) return@synchronized false
            val change = prefs.edit()
            owners.forEach { (key, entries) ->
                val replaced = entries.map { if (it.id == original.id) updated else it }
                change.putString(key, JSONArray(replaced.map(::toJson)).toString())
            }
            change.commit()
        }.getOrDefault(false)
    }

    companion object {
        val historyImports = MutableStateFlow(0L)
    }

    /** Импорт только в историю. Не записывает активные ID или журнал поезда. */
    fun importPast(
        entries: List<Pair<String, TrackWarning>>,
        rejectLegacyDuplicates: Boolean = false,
    ): Int? = synchronized(prefs) {
        if (entries.isEmpty() || entries.any { (key, w) -> !key.startsWith("${w.sectionId}|") }) return@synchronized null
        runCatching {
            val edit = prefs.edit()
            var added = 0
            entries.groupBy { it.first }.forEach { (key, group) ->
                val section = group.first().second.sectionId
                val existing = load(key, section).toMutableList()
                val legacyIds = if (rejectLegacyDuplicates) du61LegacyDirectionalKeys(key)
                    .flatMap { legacy -> load(legacy, section) }.mapTo(hashSetOf()) { it.id } else emptySet()
                val before = existing.size
                group.forEach { (_, w) ->
                    if (w.id !in legacyIds && existing.none { it.id == w.id || it == w.copy(id = it.id) }) {
                        existing.add(w)
                        added++
                    }
                }
                if (existing.size != before) edit.putString(key, JSONArray(existing.map(::toJson)).toString())
            }
            if (added == 0) 0
            else if (edit.commit()) {
                historyImports.update { it + 1 }
                added
            } else null
        }.getOrNull()
    }

    /** Remove the saved template only. Active map warnings depend on this same history. */
    fun deletePast(original: TrackWarning): String? = deletePastBatch(listOf(original))

    fun deletePastBatch(originals: List<TrackWarning>): String? = synchronized(prefs) {
        val requested = originals.distinctBy { it.sectionId to it.id }
        if (requested.isEmpty()) return@synchronized null
        val ids = requested.mapTo(hashSetOf()) { it.id }
        val preferences = prefs.all
        if (preferences.any { (key, value) ->
            key.startsWith("map_active:") && value is Set<*> && value.any { it is String && it in ids }
        }) return@synchronized "Сначала снимите действующее ограничение на карте."
        val changes = mutableMapOf<String, List<TrackWarning>>()
        for ((sectionId, warnings) in requested.groupBy { it.sectionId }) {
            val removeIds = warnings.mapTo(hashSetOf()) { it.id }
            val rows = preferences.keys.filter { it == sectionId || it.startsWith("$sectionId|") }
                .associateWith { load(it, sectionId) }.filterValues { list -> list.any { it.id in removeIds } }
            val existing = rows.values.flatten().toSet()
            if (warnings.any { it !in existing }) {
                return@synchronized "Запись изменилась или недоступна. Откройте её заново."
            }
            rows.forEach { (key, list) -> changes[key] = list.filterNot { it.id in removeIds } }
        }
        val edit = prefs.edit()
        changes.forEach { (key, left) ->
            if (left.isEmpty()) edit.remove(key) else edit.putString(key, JSONArray(left.map(::toJson)).toString())
        }
        if (!edit.commit()) return@synchronized "Не удалось удалить предупреждения."
        historyImports.update { it + 1 }
        null
    }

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

/** Настройки голосовых предупреждений: включение, дистанция и повторы. */
internal class WarningVoiceSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("warning_voice", Context.MODE_PRIVATE)
    private val brakeTestReminders = context.applicationContext.getSharedPreferences("profile_brake_test_reminders", Context.MODE_PRIVATE)

    var hasBrakeTestReminders by mutableStateOf(brakeTestReminders.all.isNotEmpty())
        private set

    fun remindsBeforeBrakeTest(location: BrakeTestLocation): Boolean =
        brakeTestReminders.getBoolean(brakeTestKey(location), false)

    fun setBrakeTestReminder(location: BrakeTestLocation, enabled: Boolean) {
        val key = brakeTestKey(location)
        val edit = brakeTestReminders.edit()
        if (enabled) edit.putBoolean(key, true) else edit.remove(key)
        edit.apply()
        hasBrakeTestReminders = brakeTestReminders.all.isNotEmpty()
    }

    private fun brakeTestKey(location: BrakeTestLocation) =
        "${location.sectionId}|${location.axisKm}|${location.direction.name}"

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }

    /** Выбранные пороги оповещения о стоянке, мин ([com.z_company.domain.track.WarnPhrases.DWELL_MINUTES]); пусто - выключено. */
    fun dwellMinutes(): List<Int> =
        prefs.getString("dwell.minutes", null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it in com.z_company.domain.track.WarnPhrases.DWELL_MINUTES }?.distinct()?.sorted()
            ?: emptyList()

    fun setDwellMinutes(minutes: List<Int>) {
        val value = minutes.filter { it in com.z_company.domain.track.WarnPhrases.DWELL_MINUTES }
            .distinct().sorted().joinToString(",")
        prefs.edit().apply { if (value.isEmpty()) remove("dwell.minutes") else putString("dwell.minutes", value) }.apply()
    }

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
            "once" -> VoiceRepeat.Once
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
 * предупреждений нет». Оборванная на середине фраза не считается прозвучавшей: о выходе и отсутствии предупреждений
 * очередь помнит сама, остальные выдаются вызывающему через [drainInterrupted] для повтора - один раз: сообщение, которое
 * обрывалось дважды подряд, больше не запускается, пока не прозвучит целиком ([WarningRepeatGuard]). Воспроизведение и
 * очередь управляются на главном потоке. Освобождается через [shutdown].
 */
internal class WarningVoice(context: Context, private val settings: WarningVoiceSettings) {
    private val appContext = context.applicationContext
    private var ttsReady = false
    private var ttsInitializing = true
    private var pendingTts: String? = null
    private var tts: TextToSpeech? = null
    private val queue = WarningSpeechQueue()
    /** Оборванные фразы, не сохранённые в очереди: заполняется на главном потоке, забирается из потока фиксов. */
    private val interrupted = ConcurrentLinkedQueue<WarningSpeech>()
    /** Защита от «заикания»: одно и то же сообщение не перезапускается снова и снова (главный поток). */
    private val repeatGuard = WarningRepeatGuard()
    private var playing: WarningSpeech? = null
    private var speaking = false
    private val handler = Handler(Looper.getMainLooper())
    private val playbackCallbacks = Any()
    private var playingClip: Pair<SoundPool, Int>? = null
    private var utteranceNumber = 0L
    private var activeUtteranceId: String? = null
    private var closed = false
    private var previewing = false
    private var playbackGeneration = 0L
    private var cancelDirectPlayback: (() -> Unit)? = null

    init {
        tts = TextToSpeech(appContext) { status ->
            handler.post {
                if (closed) return@post
                ttsInitializing = false
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = runCatching {
                        tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) = finishUtterance(utteranceId)
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) = finishUtterance(utteranceId, failed = true)
                            override fun onError(utteranceId: String?, errorCode: Int) =
                                finishUtterance(utteranceId, failed = true)
                        }) == TextToSpeech.SUCCESS
                    }.getOrDefault(false)
                    configureSynthesis()
                }
                pendingTts?.let {
                    pendingTts = null
                    handler.removeCallbacksAndMessages(playbackCallbacks)
                    speakWithTts(it)
                }
            }
        }
    }

    /** Синтез нужен лишь для фраз без записи; голос и темп оставляем стандартными. */
    private fun configureSynthesis() {
        val t = tts ?: return
        if (!ttsReady) return
        runCatching { t.language = Locale("ru", "RU") }
    }

    /** Поставить сообщение в очередь с приоритетом; если сейчас тишина - начать говорить. [key] - ключ состояния повторов фразы. */
    fun speak(
        phrase: WarnPhrase,
        priority: WarningSpeechPriority = WarningSpeechPriority.AHEAD,
        key: String? = null,
        shouldPlay: (() -> Boolean)? = null,
        onPlayed: (() -> Unit)? = null,
    ) = speak(WarningSpeech(phrase, priority, key, shouldPlay, onPlayed))

    fun speak(speech: WarningSpeech) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { speak(speech) }
            return
        }
        if (closed || !settings.enabled) return
        queue.add(speech)
        speakNext()
    }

    /** Фразы, оборванные остановкой (стоянка, потеря скорости или фикса), в порядке прерывания; после вызова список пуст. */
    fun drainInterrupted(): List<WarningSpeech> {
        val out = ArrayList<WarningSpeech>()
        while (true) out += interrupted.poll() ?: break
        return out
    }

    fun playPreview() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { playPreview() }
            return
        }
        if (closed || !settings.enabled) return
        stopPlayback()
        previewing = true
        startPhrase(previewPhrase, null)
    }

    /** Текстовая фраза (фолбэк-путь). */
    fun speak(text: String, priority: WarningSpeechPriority = WarningSpeechPriority.AHEAD) =
        speak(WarnPhrases.text(text), priority)

    private fun finishUtterance(utteranceId: String?, failed: Boolean = false) {
        handler.post {
            if (utteranceId != null && activeUtteranceId == utteranceId) {
                activeUtteranceId = null
                if (failed) Log.w(AUDIO_TAG, "Text to speech playback failed")
                finished(playedFully = !failed)
            }
        }
    }

    /** Фраза закончилась (или не удалась): говорить следующую по приоритету. */
    private fun finished(playedFully: Boolean = true) {
        val completed = playing
        completed?.let { repeatGuard.finished(message(it)) }
        handler.removeCallbacksAndMessages(playbackCallbacks)
        playingClip = null
        speaking = false
        playing = null
        previewing = false
        if (playedFully) completed?.onPlayed?.invoke()
        speakNext()
    }

    private fun speakNext() {
        if (speaking) return
        while (true) {
            val next = queue.poll() ?: return
            if (next.shouldPlay?.invoke() == false) continue
            // Одна и та же фраза уже начиналась дважды подряд и обрывалась - больше не начинается ([WarningRepeatGuard]).
            if (!repeatGuard.allows(message(next), SystemClock.uptimeMillis())) continue
            playing = next
            startPhrase(next.phrase, next.key)
            return
        }
    }

    /** Идентичность сообщения: ключ его объекта, у однократной фразы - текст. */
    private fun message(s: WarningSpeech) = s.key ?: s.phrase.text

    /** Оборванную фразу повторяют, только если это её первый повтор (см. [WarningRepeatGuard]). */
    private fun mayRepeat(s: WarningSpeech): Boolean = repeatGuard.allows(message(s), SystemClock.uptimeMillis())

    /** [id] - ключ состояния повторов (однократная фраза - без него): по нему считается число незавершённых начал. */
    private fun startPhrase(phrase: WarnPhrase, id: String?) {
        speaking = true
        repeatGuard.started(id ?: phrase.text, SystemClock.uptimeMillis())
        if (phrase.keys.isEmpty()) {
            speakFallback(phrase)
            return
        }
        val generation = ++playbackGeneration
        val pack = settings.voicePack
        VeraAudio.prepare(appContext, pack, phrase.keys) { audio ->
            if (closed || generation != playbackGeneration) return@prepare
            if (audio != null) playKeys(phrase, audio, pack)
            else playDirect(phrase, pack, from = 0)
        }
    }

    /** Планируем следующий фрагмент относительно фактического запуска предыдущего. */
    private fun playKeys(phrase: WarnPhrase, audio: VeraAudio.Prepared, pack: String) {
        fun play(index: Int) {
            if (index == audio.clips.size) {
                finishRecordedPhrase(phrase)
                return
            }
            val (id, durationMs) = audio.clips[index]
            val streamId = runCatching { audio.pool.play(id, 1f, 1f, 1, 0, 1f) }.getOrDefault(0)
            if (streamId == 0) {
                playDirect(phrase, pack, from = index)
                return
            }
            playingClip = audio.pool to streamId
            handler.postAtTime({
                play(index + 1)
            }, playbackCallbacks, SystemClock.uptimeMillis() + durationMs)
        }
        play(0)
    }

    private fun finishRecordedPhrase(phrase: WarnPhrase) {
        val tail = phrase.tail
        if (tail.isNullOrBlank()) finished() else speakWithTts(tail)
    }

    private fun playDirect(phrase: WarnPhrase, pack: String, from: Int) {
        Log.w(AUDIO_TAG, "SoundPool unavailable, trying local recording with MediaPlayer")
        val generation = playbackGeneration
        cancelDirectPlayback = VeraAudio.playDirect(appContext, pack, phrase.keys.drop(from)) onDone@{ success ->
            if (closed || generation != playbackGeneration) return@onDone
            cancelDirectPlayback = null
            when {
                success -> finishRecordedPhrase(phrase)
                previewing -> {
                    Toast.makeText(appContext, "Не удалось воспроизвести запись Веры", Toast.LENGTH_SHORT).show()
                    finished(playedFully = false)
                }
                else -> speakFallback(phrase)
            }
        }
    }

    private fun speakFallback(phrase: WarnPhrase) {
        val tail = phrase.tail
        speakWithTts(if (tail.isNullOrBlank()) phrase.text else "${phrase.text}. $tail")
    }

    private fun speakWithTts(text: String) {
        if (ttsInitializing) {
            pendingTts = text
            handler.postAtTime({
                pendingTts = null
                Log.w(AUDIO_TAG, "Text to speech initialization timed out")
                finished(playedFully = false)
            }, playbackCallbacks, SystemClock.uptimeMillis() + TTS_INIT_TIMEOUT_MS)
            return
        }
        val utteranceId = "warning-${++utteranceNumber}"
        val status = if (ttsReady) runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId)
        }.getOrNull() else null
        if (status != TextToSpeech.SUCCESS) {
            Log.w(AUDIO_TAG, "Text to speech unavailable")
            finished(playedFully = false)
            return
        }
        activeUtteranceId = utteranceId
        handler.postAtTime({
            if (activeUtteranceId == utteranceId) {
                activeUtteranceId = null
                runCatching { tts?.stop() }
                Log.w(AUDIO_TAG, "Text to speech playback timed out")
                finished(playedFully = false)
            }
        }, playbackCallbacks, SystemClock.uptimeMillis() + TTS_PLAYBACK_TIMEOUT_MS)
    }

    fun resume() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { resume() }
            return
        }
        if (!closed && settings.enabled && !previewing) speakNext()
    }

    /**
     * [preserveCompletion]: сообщения о выходе и «больше предупреждений нет» остаются в очереди до возобновления движения,
     * остальные ожидающие и начатая фраза выдаются для повтора ([drainInterrupted]) - не более одного. Без него очередь
     * очищается целиком, но при [replayCutKeyed] оборванная фраза с ключом всё равно выдаётся: после смены пути, направления
     * или поезда она повторится, если её объект по-прежнему впереди.
     */
    fun stop(preserveCompletion: Boolean = false, replayCutKeyed: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { stop(preserveCompletion, replayCutKeyed) }
            return
        }
        if (previewing) {
            if (preserveCompletion) interrupted.addAll(queue.retainCompletion(null).filter(::mayRepeat)) else queue.clear()
        } else stopPlayback(preserveCompletion, replayCutKeyed)
    }

    private fun stopPlayback(preserveCompletion: Boolean = false, replayCutKeyed: Boolean = false) {
        // Фраза, которая звучит и на стоянке (оповещение о стоянке), договаривается: следующий фикс «поезд стоит» её не режет.
        if (preserveCompletion && !replayCutKeyed && playing?.acrossStop == true) {
            queue.retainCompletion(null)
            return
        }
        ++playbackGeneration
        previewing = false
        val cut = playing
        playing = null
        if (preserveCompletion) {
            // Ожидающие фразы тоже не прозвучали.
            interrupted.addAll(queue.retainCompletion(cut).filter(::mayRepeat))
        } else {
            queue.clear()
            interrupted.clear()
        }
        if (!speaking && playingClip == null) return
        pendingTts = null
        cancelDirectPlayback?.invoke()
        cancelDirectPlayback = null
        handler.removeCallbacksAndMessages(playbackCallbacks)
        playingClip?.let { (pool, streamId) -> runCatching { pool.stop(streamId) } }
        playingClip = null
        if (activeUtteranceId != null) {
            activeUtteranceId = null
            runCatching { tts?.stop() }
        }
        speaking = false
        // Начатая фраза оборвана на середине. О выходе и «больше предупреждений нет» очередь уже помнит.
        if (cut != null && cut.priority < WarningSpeechPriority.EXIT && mayRepeat(cut) &&
            (preserveCompletion || replayCutKeyed && cut.key != null)
        ) interrupted.add(cut)
    }

    fun shutdown() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { shutdown() }
            return
        }
        closed = true
        stopPlayback()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
    }

    companion object {
        private const val AUDIO_TAG = "WarningVoice"
        private const val TTS_INIT_TIMEOUT_MS = 4_000L
        private const val TTS_PLAYBACK_TIMEOUT_MS = 60_000L
        private val previewPhrase by lazy { WarnPhrases.speedLimit(45, 5, 40) }
    }
}

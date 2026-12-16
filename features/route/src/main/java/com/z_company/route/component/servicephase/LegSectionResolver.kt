package com.z_company.route.component.servicephase

import android.util.Log
import com.z_company.domain.track.LegFit
import com.z_company.domain.track.LegSection
import com.z_company.domain.track.SectionPicker
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrainLeg
import com.z_company.repository.remote_rest.tracks.SectionProfileRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Участок плеча поезда - ОДИН участок, на котором строится профиль плеча и куда кладутся предупреждения ДУ-61.
 *
 * Плечо «Веймарн — Лужская» лежит сразу в нескольких опубликованных участках (Лужская — Луга, Лужская — Будогощь, …) с общей
 * осью на этом отрезке. Раньше профиль брал первый подходящий по положению, а экран ДУ-61 в «Поезде» - тот, что выбран в диалоге:
 * предупреждение оказывалось на участке, которого нет на профиле, и не показывалось и не озвучивалось. Теперь профиль и все экраны
 * ДУ-61 спрашивают участок плеча здесь.
 *
 * Порядок выбора:
 * 1. участок, совпадающий с плечом по концам (самый свежий из таких);
 * 2. иначе из участков, содержащих плечо, - самый свежий, с последними правками в кабинете ([SectionSummary.updatedAt] - дата
 *    последнего сохранения). Кандидаты идут от свежего к старому; берётся первый, где обе крайние станции плеча есть по названию
 *    и все станции плеча лежат на оси; такого не нашлось - лучший по станциям плеча на оси, затем по крайним станциям по названию.
 *
 * Выбор ничего не помнит: каждый раз считается по списку сервера, поэтому сохранение участка в кабинете меняет участок плеча
 * без переустановки. «Сменить» на профиле - только просмотр другого участка, участок плеча он не меняет. Кандидат берётся
 * с телефона, а если его там нет - качается: не больше [NETWORK_LOADS] загрузок и столько же неудачных попыток за выбор
 * (без сети остаются только сохранённые). Вызовы из разных корутин выстраиваются в очередь через [mutex].
 */
class LegSectionResolver(
    private val repo: SectionProfileRepository,
    /** Куда писать строку о выбранном участке (по умолчанию - logcat, тег `LegSection`); в тестах подменяется. */
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) {
    private val mutex = Mutex()

    /** Участок плеча (с профилем и осью) - всегда автоматический выбор; null - плеча нет или подходящий участок не найден (нет сети и ничего не сохранено). */
    suspend fun section(leg: TrainLeg): SectionProfile? {
        if (leg.from.isBlank() || leg.to.isBlank() || SectionPicker.sameStation(leg.from, leg.to)) return null
        return mutex.withLock { resolve(leg) }
    }

    private suspend fun resolve(leg: TrainLeg): SectionProfile? {
        val summaries = runCatching { repo.summaries(refresh = false) }.getOrNull().orEmpty()
            .ifEmpty { runCatching { repo.summaries() }.getOrNull().orEmpty() }
        val candidates = LegSection.candidates(summaries, leg)
        val freshest = LegSection.freshestFirst(candidates)
        // Участок, совпадающий с плечом по концам, точнее любого содержащего - идёт первым. Ищется по ВСЕМУ списку:
        // точка прибытия плеча могла определиться в справочнике в другом месте («челябинск» - станция в 10 км от
        // концевой «Челябинск-Главный» участка «Златоуст — Челябинск») и габарит её не накрывает - кандидатом
        // участок не становится, а совпадение по концам остаётся верным.
        val exact = LegSection.exact(summaries, leg)
        val order = (if (exact == null) emptyList() else listOf(exact)) + freshest.filter { it.id != exact?.id }
        val scored = ArrayList<Pair<SectionProfile, LegFit>>()
        var loads = 0
        var failures = 0
        for (c in order) {
            var found = cached(c.id)
            if (found == null && loads < NETWORK_LOADS && failures < NETWORK_LOADS && !repo.deviceRejected && !repo.rateLimited) {
                found = network(c.id)
                if (found == null) failures++ else loads++
            }
            val section = found ?: continue
            val fit = LegSection.fit(section, leg)
            // Совпадающий по концам принимается и без геометрической сверки: линия маршрута та же, а крайняя точка
            // плеча может стоять у соседней станции (см. выше).
            if (fit.ends == LegFit.EndFit.NONE && c !== exact) continue
            scored += section to fit
            // Идём от самого свежего: первое полное совпадение и есть самый свежий подходящий участок.
            if (fit.complete || c === exact) break
        }
        val best = LegSection.best(scored) ?: return null.also { report(leg, null, "подходящего не нашлось", order.size) }
        val complete = scored.first { it.first === best }.second.complete
        return best.also { report(leg, it, if (exact != null && it.id == exact.id) "совпадает с плечом" else if (complete) "самый свежий" else "лучший по станциям плеча", order.size) }
    }

    /** В лог устройства (logcat, тег `LegSection`): какой участок взят для плеча и почему - без координат. */
    private suspend fun report(leg: TrainLeg, s: SectionProfile?, why: String, candidates: Int) {
        val savedAtMs = s?.let { sec -> runCatching { repo.summaries(refresh = false) }.getOrNull().orEmpty().firstOrNull { it.id == sec.id }?.updatedAt }
        val savedText = savedAtMs?.let { ms ->
            java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm").format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()))
        }
        val chosen = s?.let { "${it.id.take(8)} «${it.name}»" } ?: "нет участка"
        log("«${leg.from} — ${leg.to}»: $chosen ($why; кандидатов $candidates${if (savedText != null) "; сохранён $savedText" else ""})")
    }

    private suspend fun cached(id: String): SectionProfile? = runCatching { repo.cached(id) }.getOrNull()

    private suspend fun network(id: String): SectionProfile? = runCatching { repo.section(id, refresh = false) }.getOrNull()

    companion object {
        /** Сколько кандидатов можно скачать по сети за один выбор (остальные - только из кэша). */
        private const val NETWORK_LOADS = 4
        private const val TAG = "LegSection"
    }
}

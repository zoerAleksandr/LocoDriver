package com.z_company.domain.track

/**
 * Защита от «заикания»: сообщение не начинается снова, если оно уже начиналось [maxStarts] раз подряд и ни разу не было
 * договорено (первое начало и единственный повтор). Счёт сбрасывается, когда сообщение прозвучало целиком, или после
 * [blockMs] без новых попыток. Идентичность сообщения определяет вызывающий - обычно ключ его объекта, иначе текст.
 */
class WarningRepeatGuard(private val maxStarts: Int = 2, private val blockMs: Long = 60_000L) {
    private val starts = HashMap<String, Pair<Int, Long>>()

    /** Сколько раз сообщение начиналось подряд и не было договорено; [nowMs] - монотонное время. */
    fun unfinished(id: String, nowMs: Long): Int {
        val (count, startedAtMs) = starts[id] ?: return 0
        if (nowMs - startedAtMs > blockMs) {
            starts.remove(id)
            return 0
        }
        return count
    }

    /** Можно ли начать сообщение. */
    fun allows(id: String, nowMs: Long): Boolean = unfinished(id, nowMs) < maxStarts

    fun started(id: String, nowMs: Long) {
        starts[id] = (unfinished(id, nowMs) + 1) to nowMs
    }

    /** Сообщение прозвучало целиком. */
    fun finished(id: String) {
        starts.remove(id)
    }
}

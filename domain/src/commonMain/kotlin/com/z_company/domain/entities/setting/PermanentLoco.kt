package com.z_company.domain.entities.setting

import kotlinx.serialization.Serializable

/**
 * Элемент списка «постоянных локомотивов» (UserSettings.permanentLocos).
 * Номер необязателен: допустимы «серия» и «серия + номер».
 * Ровно один элемент списка может быть выбранным ([selected]) — он и только он
 * подставляется в новые маршруты.
 */
@Serializable
data class PermanentLoco(
    val series: String,
    val number: String? = null,
    val selected: Boolean = false,
) {
    /** Ключ сравнения: серия без учёта регистра, номер — точно. */
    fun sameLoco(series: String?, number: String?): Boolean =
        this.series.trim().equals(series?.trim().orEmpty(), ignoreCase = true) &&
            (this.number?.trim().orEmpty()) == (number?.trim().orEmpty())
}

/** Сделать этот локомотив выбранным: существующий элемент выбирается на месте,
 *  нового — добавляется в конец; выбор с остальных снимается. */
fun List<PermanentLoco>.selectLoco(series: String, number: String?): List<PermanentLoco> {
    val exists = any { it.sameLoco(series, number) }
    return if (exists) {
        map { if (it.sameLoco(series, number)) it.copy(selected = true) else it.copy(selected = false) }
    } else {
        map { it.copy(selected = false) } + PermanentLoco(
            series = series,
            number = number?.trim().orEmpty().ifEmpty { null },
            selected = true,
        )
    }
}

/** Обновить выбранный элемент новыми серией/номером (на его месте), убрав
 *  возможный дубликат; если выбранного нет — добавить его выбранным. */
fun List<PermanentLoco>.updateSelected(series: String, number: String?): List<PermanentLoco> {
    val fresh = PermanentLoco(
        series = series.trim(),
        number = number?.trim().orEmpty().ifEmpty { null },
        selected = true,
    )
    var replaced = false
    val result = mapNotNull { item ->
        when {
            item.selected && !replaced -> {
                replaced = true
                fresh
            }
            // Дубликат нового значения среди невыбранных не нужен.
            item.sameLoco(fresh.series, fresh.number) -> null
            else -> item.copy(selected = false)
        }
    }
    return if (replaced) result else (map { it.copy(selected = false) } + fresh)
}

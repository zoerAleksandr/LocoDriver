package com.z_company.domain.brake

/** Данные локомотива для подсчёта обеспечения тормозами: учётный вес, тормозные оси и нажатие на ось. */
data class LocoBrakeData(
    val series: String,
    val weight: Double,
    val axles: Int,
    /** Нажатие на ось, тс; null - достоверного источника нет, вводится вручную. */
    val pressurePerAxle: Double?,
    val note: String? = null,
    /**
     * Вес подтверждён документом (табл. 4-5 прежней Инструкции 277). false - справочно
     * (открытые данные производителя): вес в справочник серий пользователя не предзаполняется (число осей - да).
     */
    val weightAxlesConfirmed: Boolean = true,
    /**
     * Длина локомотива целиком (все секции, по осям автосцепок), м; null - достоверного значения
     * нет. Заводская спецификация - открытые данные, предзаполняется в справочник серий для длины
     * поезда на профиле пути.
     */
    val lengthM: Int? = null,
)

/**
 * Справочник по таблицам 4 и 5 прежней Инструкции 277 (только серии, для которых обе таблицы дают однозначную строку). В Правилах 2025 г.
 * (п. 8.2 и п. 6.1, 6.3 прил. 2) эти данные не приведены: их утверждает владелец инфраструктуры - не подтверждено по действующему документу, значения можно править.
 * Нажатие - груженый/пассажирский режим для чугунных колодок. Остальные серии вводятся вручную.
 */
object BrakeLocoCatalog {
    private const val NEW_NOTE = "вес и оси справочно (открытые данные производителя), нажатие 14 тс/ось - по указанию владельца; объём ГР - в группах плотности (справочно)"
    private const val NEW_NOTE_5K = "вес, оси и нажатие 14 тс/ось по проекту Приложения 2 (Нормы), предоставлен владельцем; объём ГР - в группах плотности"
    private const val PRJ = "проект Приложения 2 (Нормы), предоставлен владельцем"
    private const val PASS = "Пассажирский режим (скоростной режим даёт большее нажатие)"

    val items: List<LocoBrakeData> = listOf(
        // lengthM - длина по осям автосцепок (все секции), м: заводские спецификации (Википедия,
        // справочники); для сцепов - длина секции × число секций (2ТЭ10 - 2×16 969 и т.п.).
        // null (2ТЭ121: первые 44 000, с № 005 42 000) - однозначного значения нет.
        LocoBrakeData("ВЛ10", 184.0, 8, 14.0, "ВЛ10 с № 19; для № 1-18 вес тот же", lengthM = 33),
        LocoBrakeData("ВЛ10У", 200.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ11", 184.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ11М", 184.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ15", 288.0, 12, 14.0, lengthM = 45),
        LocoBrakeData("ВЛ60", 138.0, 6, 11.0, "Все индексы", lengthM = 21),
        LocoBrakeData("ВЛ65", 138.0, 6, 14.0, lengthM = 23),
        LocoBrakeData("ВЛ80К", 184.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ80Р", 192.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ80С", 192.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ80Т", 192.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ82", 192.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ82М", 200.0, 8, 14.0, lengthM = 33),
        LocoBrakeData("ВЛ85", 288.0, 12, 14.0, lengthM = 45),
        LocoBrakeData("ЧС2", 120.0, 6, 12.0, PASS, lengthM = 19),
        LocoBrakeData("ЧС2Т", 128.0, 6, 12.0, PASS, lengthM = 19),
        LocoBrakeData("ЧС4", 126.0, 6, 12.0, PASS, lengthM = 20),
        LocoBrakeData("ЧС4Т", 126.0, 6, 12.0, PASS, lengthM = 20),
        LocoBrakeData("ЧС6", 164.0, 8, 12.0, PASS, lengthM = 33),
        LocoBrakeData("ЧС7", 172.0, 8, 12.0, PASS, lengthM = 34),
        LocoBrakeData("ЧС8", 175.0, 8, 12.0, PASS, lengthM = 34),
        LocoBrakeData("ЧС200", 156.0, 8, 12.0, PASS, lengthM = 33),
        LocoBrakeData("ЭП1", 135.0, 6, 14.0, "Пассажирский режим (на скоростном режиме 18 тс)", lengthM = 23),
        LocoBrakeData("ТЭП60", 129.0, 6, 12.0, lengthM = 19),
        LocoBrakeData("2ТЭП60", 258.0, 12, 12.0, lengthM = 39),
        LocoBrakeData("ТЭП70", 136.0, 6, 12.0, lengthM = 22),
        LocoBrakeData("ТЭП10", 129.0, 6, 11.5, lengthM = 19),
        LocoBrakeData("2ТЭ10В", 276.0, 12, 12.0, lengthM = 34),
        LocoBrakeData("2ТЭ10У", 276.0, 12, 12.0, lengthM = 34),
        LocoBrakeData("3ТЭ10М", 414.0, 18, 12.0, lengthM = 51),
        LocoBrakeData("4ТЭ10С", 552.0, 24, 12.0, lengthM = 68),
        LocoBrakeData("2ТЭ121", 300.0, 12, 12.0),
        LocoBrakeData("2М62", 240.0, 12, 12.0, lengthM = 35),
        LocoBrakeData("2М62У", 252.0, 12, 12.0, lengthM = 35),
        LocoBrakeData("3М62У", 378.0, 18, 12.0, lengthM = 52),
        LocoBrakeData("ЧМЭ3", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ЧМЭ3Т", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ЧМЭ3Э", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ТЭМ2А", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ТЭМ2У", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ТЭМ2УМ", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ТЭМ16", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ТЭМ17", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ТЭМ18", 123.0, 6, 11.0, lengthM = 17),
        LocoBrakeData("ТЭМ7", 180.0, 8, 13.0, lengthM = 22),
        LocoBrakeData("ТЭМ7А", 180.0, 8, 13.0, lengthM = 22),
        // Серии из проекта Приложения 2 (Нормы) - табл. 4 (нажатие) и 5 (учётный вес, оси); предоставлен владельцем, документ - проект
        LocoBrakeData("ВЛ8", 184.0, 8, 14.0, PRJ, lengthM = 28),
        LocoBrakeData("ВЛ8М", 184.0, 8, 14.0, PRJ, lengthM = 28),
        LocoBrakeData("ВЛ11К", 192.0, 8, 14.0, PRJ, lengthM = 33),
        LocoBrakeData("ЭП1М", 135.0, 6, 14.0, "$PRJ; на скоростном режиме 18 тс", lengthM = 23),
        LocoBrakeData("ЭП2К", 135.0, 6, 14.0, "$PRJ; на скоростном режиме 18 тс", lengthM = 22),
        LocoBrakeData("ЭП10", 135.0, 6, 16.0, PRJ, lengthM = 23),
        LocoBrakeData("ЧС2К", 126.0, 6, 12.0, "$PRJ; пассажирский режим (на скоростном 16 тс)", lengthM = 19),
        LocoBrakeData("ЧС3", 84.0, 4, 14.0, PRJ, lengthM = 17),
        LocoBrakeData("2ТЭ25К", 288.0, 12, 14.3, "$PRJ; нажатие 14,3 (2ТЭ25А - 14,4)", lengthM = 40),
        LocoBrakeData("ТЭМ21", 94.0, 4, 14.2, PRJ, lengthM = 17),
        LocoBrakeData("2ТЭ70", 276.0, 12, 14.0, PRJ, lengthM = 43),
        LocoBrakeData("2ТЭ116", 276.0, 12, 12.0, PRJ, lengthM = 36),
        LocoBrakeData("ТЭП70У", 138.5, 6, 12.0, "$PRJ; на скоростном режиме более 60 км/ч 19 тс", lengthM = 22),
        LocoBrakeData("ТЭП70БС", 138.5, 6, 14.0, "$PRJ; пассажирский режим (на скоростном более 60 км/ч 19 тс)", lengthM = 22),
        // Современные грузовые электровозы переменного/постоянного тока: вес и оси - справочно (открытые данные производителя, не из 277/Правил);
        // нажатие на ось достоверно не найдено - вводится вручную.
        LocoBrakeData("2ЭС4К", 192.0, 8, 14.0, NEW_NOTE, weightAxlesConfirmed = false, lengthM = 35),
        LocoBrakeData("3ЭС4К", 288.0, 12, 14.0, NEW_NOTE, weightAxlesConfirmed = false, lengthM = 53),
        LocoBrakeData("2ЭС5К", 192.0, 8, 14.0, NEW_NOTE_5K, lengthM = 35),
        LocoBrakeData("3ЭС5К", 288.0, 12, 14.0, NEW_NOTE, weightAxlesConfirmed = false, lengthM = 53),
        LocoBrakeData("2ЭС6", 192.0, 8, 14.0, NEW_NOTE, weightAxlesConfirmed = false, lengthM = 34),
    )

    private fun norm(s: String): String = s.trim().uppercase().filter { it != ' ' && it != '-' && it != '_' }.map {
        when (it) {
            'A' -> 'А'; 'B' -> 'В'; 'C' -> 'С'; 'E' -> 'Е'; 'H' -> 'Н'; 'K' -> 'К'; 'M' -> 'М'
            'O' -> 'О'; 'P' -> 'Р'; 'T' -> 'Т'; 'X' -> 'Х'; 'Y' -> 'У'; else -> it
        }
    }.joinToString("")

    /** Точное совпадение серии (регистр, пробелы, дефисы и латиница-двойники не учитываются). */
    fun find(series: String?): LocoBrakeData? {
        val n = norm(series ?: return null)
        if (n.isEmpty()) return null
        return byNorm[n]
    }

    // Нормализованные ключи каталога - один раз: find() вызывается на каждый символ ввода серии.
    private val byNorm: Map<String, LocoBrakeData> = items.associateBy { norm(it.series) }
}

/** Данные для предзаполнения справки из маршрута (поезд и локомотив); строки как в `Train`/`Locomotive`. */
data class BrakePrefill(
    val weight: String? = null,
    val axles: String? = null,
    val trainNumber: String? = null,
    val locoSeries: String? = null,
    val locoNumber: String? = null,
    /** Маршрут и поезд-источник (для повторного «Заполнить из маршрута»); в расчёте не участвуют. */
    val routeId: String? = null,
    val trainId: String? = null,
) {
    /** Без пустых и нулевых значений: поле поезда «0» или пустое за данные не считается. */
    fun sanitized(): BrakePrefill {
        fun num(v: String?): String? {
            val t = v?.trim().orEmpty().replace(',', '.')
            return t.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0.0 }?.let { v!!.trim() }
        }
        return BrakePrefill(
            weight = num(weight),
            axles = axles?.trim()?.takeIf { (it.toIntOrNull() ?: 0) > 0 },
            trainNumber = trainNumber?.trim()?.takeIf { it.isNotEmpty() },
            locoSeries = locoSeries?.trim()?.takeIf { it.isNotEmpty() },
            locoNumber = locoNumber?.trim()?.takeIf { it.isNotEmpty() },
            routeId = routeId?.takeIf { it.isNotBlank() },
            trainId = trainId?.takeIf { it.isNotBlank() },
        )
    }
}

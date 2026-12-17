package com.z_company.route.component.servicephase

import com.z_company.domain.entities.setting.ServicePhase
import com.z_company.domain.track.LegSection
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrainLeg
import com.z_company.domain.util.TrainMapRoute

/*
 * Участок на карте без плеча поезда (решение владельца 11.12.2026: «если на этом перегоне разные участки и нету плеча
 * поезда или поезда, то не выбирать самому, а предлагать доступные участки, и только потом запоминать выбор; в следующий раз
 * открывать тот же участок, если поезд в его пределах»). Чистая логика без UI и без сети.
 */

/** Участок в списке выбора: идентификатор, название и длина (км, для подписи в шторке; null — неизвестна). */
internal data class SectionChoice(val id: String, val name: String, val lengthKm: Double? = null)

/**
 * Какой участок показать «по факту» (плеча нет) из лежащих рядом с поездом ([near] - по возрастанию расстояния до оси).
 *
 * Участки перегона - те, что с общей осью под поездом. Сам выбирается только однозначный случай: текущий участок, пока он
 * рядом (не меняется сам), участок, выбранный раньше на этом месте ([preferredId]), или единственный. Несколько разных
 * участков - [FactChoice.Ask]: приложение за пользователя не выбирает.
 */
internal sealed interface FactChoice {
    class Show(val section: LocatedSection) : FactChoice
    class Ask(val candidates: List<LocatedSection>) : FactChoice
    data object None : FactChoice
}

internal fun factSectionChoice(near: List<LocatedSection>, preferredId: String?, currentId: String?): FactChoice {
    near.firstOrNull { it.match.sectionId == currentId }?.let { return FactChoice.Show(it) }
    val candidates = sectionsAtStretch(near)
    if (candidates.isEmpty()) return FactChoice.None
    candidates.firstOrNull { it.match.sectionId == preferredId }?.let { return FactChoice.Show(it) }
    if (candidates.size == 1) return FactChoice.Show(candidates.first())
    return FactChoice.Ask(candidates)
}

/**
 * Какой участок показать «по факту», когда карта только открылась. По точке из прошлой сессии ([oldFix]; живого положения
 * ещё нет) выбранный участок не подставляется, а несколько разных участков не предлагаются - null: поезд мог уехать
 * с перегона, где осталась точка, и список предлагал бы участки не того места. Решит первый живой фикс. Текущий и
 * единственный участок однозначны и по старой точке.
 */
/**
 * Предпросмотр участка по старой точке GPS (когда правило 11.12 запрещает подставлять и спрашивать до живого фикса):
 * выбранный раньше участок этого перегона, иначе ближайший. Полоса показывает его сразу, живой фикс пересмотрит.
 */
internal fun oldFixPreviewSection(near: List<LocatedSection>, preferredId: String?): String? {
    val stretch = sectionsAtStretch(near)
    return (stretch.firstOrNull { it.match.sectionId == preferredId } ?: stretch.firstOrNull())?.match?.sectionId
}

internal fun factChoiceForFix(near: List<LocatedSection>, preferredId: String?, currentId: String?, oldFix: Boolean): FactChoice? {
    val choice = factSectionChoice(near, if (oldFix) null else preferredId, currentId)
    return if (oldFix && choice is FactChoice.Ask) null else choice
}

/** Участки перегона: с общей осью под поездом (с ближайшим); без профиля в список не идут, если рядом есть участки с профилем. */
internal fun sectionsAtStretch(near: List<LocatedSection>): List<LocatedSection> {
    val reference = near.minByOrNull { it.match.distanceM } ?: return emptyList()
    // Сам ближайший - всегда участник: у края оси общность с ним не проверяется.
    val shared = listOf(reference) + near.filter { it !== reference && reference.hasCommonAxisNearTrain(it) }
    return shared.filter { it.hasProfile }.ifEmpty { shared }
}

/**
 * Участки перегона по названию - порядок списка выбора. У них общая ось, и «ближайший» меняется от фикса к фиксу
 * на сантиметры: по расстоянию список перетыкался бы между открытиями окна.
 */
internal fun <T> sectionsByName(sections: List<T>, name: (T) -> String): List<T> =
    sections.sortedWith(compareBy({ name(it).lowercase() }, { name(it) }))

/**
 * Подсветка строки участка в списке выбора: показан сам участок (без плеча) - строка подсвечена, пока свернута
 * ([expanded] false; у раскрытой подсвечена строка «Без плеча» под ней). По участку показано плечо ([legShown]) -
 * подсвечено оно, а не участок.
 */
internal fun sectionRowShown(sectionShown: Boolean, withLegs: Boolean, legShown: Boolean, expanded: Boolean): Boolean =
    sectionShown && (!withLegs || (!legShown && !expanded))

/**
 * Вариант показа на перегоне: участок и - если определённое плечо пользователя идёт по нему (обе крайние станции по названию,
 * все станции плеча лежат на оси) - это плечо: направление, станции и время в пути на карте. У участка без такого плеча вариант
 * один; у участка, по которому идут два плеча (туда и обратно), - по варианту на каждое.
 */
internal data class SectionOption(val section: SectionChoice, val leg: ServicePhase?)

internal fun sectionOptions(sections: List<Pair<SectionChoice, SectionProfile>>, legs: List<ServicePhase>): List<SectionOption> {
    val determined = legs.filter { it.isStationsDetermined }
    return sections.flatMap { (choice, profile) ->
        val fitting = determined.filter { LegSection.fit(profile, trainLeg(it)).complete }
        if (fitting.isEmpty()) listOf(SectionOption(choice, null)) else fitting.map { SectionOption(choice, it) }
    }
}

/** Плечо пользователя для сверки с участком: крайние станции по названиям и станции с координатами. */
internal fun trainLeg(phase: ServicePhase): TrainLeg =
    TrainLeg(phase.departureStation, phase.arrivalStation, TrainMapRoute.stops(phase))

/** Единственное определённое плечо, идущее по участку ([sectionOptions] даёт для него варианты с плечом). */
internal fun legForSection(section: SectionProfile, legs: List<ServicePhase>): ServicePhase? {
    val determined = legs.filter { it.isStationsDetermined }
    val fitting = determined.filter { LegSection.fit(section, trainLeg(it)).complete }
    return fitting.singleOrNull()
}

/**
 * Что открыть на карте без поезда по памяти: сначала запомненное плечо ([leg]) - только если поезд в его пределах; иначе
 * участок, выбранный раньше ([sectionId]), - тоже только в пределах; иначе ничего - карта предложит выбрать.
 * В пределах или нет, известно не всегда (нет положения, участка плеча нет в кэше): [legWithin] null - считать, что в пределах.
 *
 * Исключение (14.12.2026, «участок = плечо»): выбранный вручную участок держится и вне пределов, когда рядом с положением
 * участков нет вовсе ([sectionsNearby] false - пользователь не на рельсах, «дома»): карту открыли посмотреть выбранный
 * участок, а не приглашение выбрать заново.
 */
internal sealed interface BareMapRestore {
    /** Плечо; [sectionId] - участок, выбранный вместе с ним (показывается он), null - участок плеча определяется по общему правилу. */
    class Leg(val phase: ServicePhase, val sectionId: String?) : BareMapRestore
    /** Участок; [leg] - единственное определённое плечо, идущее по нему (null - показывается без плеча). */
    class Section(val sectionId: String, val leg: ServicePhase?) : BareMapRestore
    data object Nothing : BareMapRestore
}

internal fun bareMapRestore(
    leg: ServicePhase?,
    legWithin: Boolean?,
    legSectionId: String?,
    sectionId: String?,
    sectionWithin: Boolean?,
    sectionLeg: ServicePhase?,
    sectionsNearby: Boolean? = null,
): BareMapRestore = when {
    leg != null && legWithin != false -> BareMapRestore.Leg(leg, legSectionId)
    sectionId != null && (sectionWithin == true || sectionsNearby == false) ->
        BareMapRestore.Section(sectionId, sectionLeg)
    else -> BareMapRestore.Nothing
}

/**
 * Есть ли участки справочника рядом с точкой (до габарита участка не дальше [NEARBY_BOX_M]): по габаритам списка участков,
 * без загрузки осей. null - решить нельзя (нет положения или списка): старое правило «только в пределах».
 */
internal fun sectionsNearby(
    summaries: List<com.z_company.domain.track.SectionSummary>,
    lat: Double?,
    lon: Double?,
): Boolean? {
    if (lat == null || lon == null || summaries.isEmpty()) return null
    return summaries.any { s -> (s.box?.distanceM(lat, lon) ?: Double.MAX_VALUE) <= NEARBY_BOX_M }
}

/** Радиус «рядом» для габаритов участков, м. */
private const val NEARBY_BOX_M = 5_000.0

package com.z_company.domain.track

/** Adapts the authenticated iOS catalog/axis to the same selection and fit rules as Android. */
object IosProfileLeg {
    fun summary(id: String, name: String, from: String, to: String, km: Double,
                elements: Int, updatedAt: Double, box: List<Double>?): SectionSummary =
        SectionSummary(id, name, from, to, km, elements > 0, updatedAt.toLong(), SectionBox.of(box))

    fun ordered(summaries: List<SectionSummary>, leg: TrainLeg): List<SectionSummary> {
        val candidates = LegSection.candidates(summaries, leg)
        val exact = LegSection.exact(candidates, leg)
        val freshest = LegSection.freshestFirst(candidates)
        return if (exact == null) freshest else listOf(exact) + freshest.filter { it.id != exact.id }
    }

    fun exactId(summaries: List<SectionSummary>, leg: TrainLeg): String? =
        LegSection.exact(LegSection.candidates(summaries, leg), leg)?.id

    fun evaluate(summary: SectionSummary, stations: List<SectionStation>, geometry: List<AxisPoint>,
                 leg: TrainLeg): IosProfileLegFit {
        val section = SectionProfile(
            summary.id, summary.name, summary.fromStation, summary.toStation, summary.lengthKm, "",
            SectionAxis(summary.id, "", geometry), emptyList(), emptyList(), stations,
        )
        val fit = LegSection.fit(section, leg)
        val from = leg.pointOf(leg.from)
        val to = leg.pointOf(leg.to)
        val names = listOf(leg.from, leg.to)
        val range = LegMatch.axisRange(section, names, from, to)
        return IosProfileLegFit(
            LegMatch.fits(section, leg.from, leg.to, from, to),
            LegMatch.reversed(section, names, from, to) == true,
            range?.start ?: 0.0, range?.endInclusive ?: summary.lengthKm,
            fit.ends.ordinal, fit.stopsOnAxis, fit.complete,
        )
    }

    fun preferred(candidate: IosProfileLegFit, current: IosProfileLegFit?): Boolean =
        candidate.endRank > 0 && (current == null || candidate.stopsOnAxis > current.stopsOnAxis ||
            (candidate.stopsOnAxis == current.stopsOnAxis && candidate.endRank > current.endRank))
}

data class IosProfileLegFit(
    val matches: Boolean, val reversed: Boolean, val lowerKm: Double, val upperKm: Double,
    val endRank: Int, val stopsOnAxis: Int, val complete: Boolean,
)

package com.z_company.domain.loco

import com.z_company.domain.entities.route.Locomotive

/** Explicit links between adjacent route entries; locomotive numbers are not identifiers. */
object LocoConsist {
    fun order(locos: List<Locomotive>): List<Locomotive> =
        locos.sortedWith(compareBy { it.timeStartOfAcceptance ?: Long.MAX_VALUE })

    fun linkKey(a: String, b: String): String = if (a <= b) "$a|$b" else "$b|$a"

    fun groups(locos: List<Locomotive>, links: Set<String>): List<List<Locomotive>> = buildList {
        val members = mutableListOf<Locomotive>()
        for (next in order(locos)) {
            val previous = members.lastOrNull()
            if (previous != null && linkKey(previous.locoId, next.locoId) !in links) {
                add(members.toList())
                members.clear()
            }
            members.add(next)
        }
        if (members.isNotEmpty()) add(members.toList())
    }

    /** On the profile, use the last visible locomotive or its explicitly linked group. */
    fun forLast(locos: List<Locomotive>, links: Set<String>): List<Locomotive> =
        groups(locos, links).lastOrNull().orEmpty()

    fun combinedLengthM(lengths: List<Int?>): Int? =
        if (lengths.isEmpty() || lengths.any { it == null || it <= 0 }) null else lengths.sumOf { it ?: 0 }
}

package com.z_company.route.component

import com.z_company.domain.entities.route.Locomotive
import com.z_company.domain.loco.LocoConsist
import org.junit.Assert.*
import org.junit.Test

class LocoConsistTest {
    private fun loco(id: String, start: Long? = null) =
        Locomotive(locoId = id, basicId = "test", timeStartOfAcceptance = start)

    @Test fun lastInFormOrderWithoutLinks() {
        val locos = listOf(loco("c", 30), loco("a", 10), loco("b", 20))
        assertEquals(listOf("c"), LocoConsist.forLast(locos, emptySet()).map { it.locoId })
        assertEquals(listOf("d"), LocoConsist.forLast(locos + loco("d"), emptySet()).map { it.locoId })
        assertEquals(listOf("a"), LocoConsist.forLast(listOf(loco("a")), emptySet()).map { it.locoId })
        assertTrue(LocoConsist.forLast(emptyList(), emptySet()).isEmpty())
    }

    @Test fun onlyLinksAdjacentToLastAreCounted() {
        val locos = listOf(loco("a"), loco("b"), loco("c"))
        val lengths = mapOf("a" to 22, "b" to 37, "c" to 53)
        fun train(links: Set<String>, values: Map<String, Int> = lengths) =
            LocoConsist.combinedLengthM(LocoConsist.forLast(locos, links).map { values[it.locoId] })?.plus(1400)
        val bc = LocoConsist.linkKey("c", "b")
        assertEquals(1453, train(emptySet()))
        assertEquals(1490, train(setOf(bc)))
        assertEquals(1495, train(setOf(bc), lengths + ("b" to 42)))
        assertEquals(1453, train(setOf(LocoConsist.linkKey("a", "c"))))
        assertEquals(1453, train(setOf(LocoConsist.linkKey("a", "b"))))
        assertEquals(1512, train(setOf(bc, LocoConsist.linkKey("a", "b"))))
        assertNull(train(setOf(bc), lengths - "b"))
    }
}

package com.z_company.route.component.servicephase

import com.z_company.domain.track.AxisPoint
import com.z_company.domain.track.KmMark
import com.z_company.domain.track.ProfileElement
import com.z_company.domain.track.SectionAxis
import com.z_company.domain.track.SectionProfile
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Du61ShareLinkTest {
    private val id = "550e8400-e29b-41d4-a716-446655440000"
    private val section = SectionProfile(
        id, "Участок", "А", "Б", 10.0, "test-axis",
        SectionAxis(id, "test-axis", listOf(AxisPoint(0.0, 55.0, 37.0), AxisPoint(10.0, 55.09, 37.0))),
        listOf(ProfileElement(0.0, 10.0)), listOf(KmMark(0.0, 100.0)), emptyList(),
    )
    private val warning = TrackWarning(
        id = "private-original-id", sectionId = id,
        startAbsKm = 103.0, endAbsKm = 103.4, startRelKm = 0.0, endRelKm = 0.0,
        type = WarningType.SPEED, speedKmh = 45, note = "Проверить при проследовании", place = "А — Б",
    )

    @Test
    fun roundTripUsesOnlyPortableWarningAndFragment() {
        val entry = assertNotNull(Du61ShareLink.portable(warning, section))
        val url = assertNotNull(Du61ShareLink.encode(listOf(entry)))
        assertEquals("https://locodriver.ru/r/du61", url.substringBefore('#'))
        val imported = assertNotNull(Du61ShareLink.decode(url)).single()
        assertTrue(imported.warning.id != warning.id)
        assertEquals(entry.warning.copy(id = imported.warning.id), imported.warning)
        assertEquals(imported, Du61ShareLink.decode(url)?.single())
        assertEquals(imported, Du61ShareLink.decode("locodriver://share/du61#" + url.substringAfter('#'))?.single())
        assertEquals(imported.warning, Du61ShareLink.validated(imported, section))
        val repeated = Du61ShareLink.encode(listOf(entry, entry.copy(warning = entry.warning.copy(id = "duplicate"))))
        assertEquals(url, repeated)
    }

    @Test
    fun rejectsWrongHostMalformedLinksAndExcessiveUnpacking() {
        assertFalse(Du61ShareLink.matches("https://notlocodriver.ru/r/du61#abcd"))
        assertFalse(Du61ShareLink.matches("https://locodriver.ru/r/other#abcd"))
        assertFalse(Du61ShareLink.matches("https://x@locodriver.ru/r/du61#abcd"))
        assertNull(Du61ShareLink.decode("https://locodriver.ru/r/du61#"+ "x".repeat(4000)))
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { it.write(ByteArray(40_000)) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        assertNull(Du61ShareLink.decode("https://locodriver.ru/r/du61#$token"))
        assertNull(Du61ShareLink.decode("https://locodriver.ru/r/du61#%%%%"))
    }

    @Test
    fun importRequiresMatchingProfilePathAndKilometerAnchors() {
        val entry = assertNotNull(Du61ShareLink.portable(warning, section))
        assertNull(Du61ShareLink.validated(entry, section.copy(axisHash = "moved-axis")))
        assertNull(Du61ShareLink.validated(entry, section.copy(kmMarks = listOf(KmMark(0.0, 100.1)))))
        assertNull(Du61ShareLink.validated(entry, section.copy(elements = listOf(
            ProfileElement(0.0, 3.1), ProfileElement(3.1, 10.0, noData = true)
        ))))
        assertNull(Du61ShareLink.portable(warning.copy(trackLabel = "II"), section))
        assertNull(Du61ShareLink.portable(warning.copy(speedKmh = 0), section))
    }
    @Test
    fun sendsSingleWarningWithoutProfileAsTextAndNeverImportsIt() {
        val unbound = warning.copy(sectionId = "none", note = "Для сверки")
        val text = assertNotNull(du61OutgoingMessage(emptyList(), listOf(unbound)))
        assertTrue("А — Б" in text && "45 км/ч" in text && "не импортируются" in text)
        assertFalse("https://" in text || unbound.id in text)
        val linked = assertNotNull(Du61ShareLink.portable(warning, section))
        val mixed = assertNotNull(du61OutgoingMessage(listOf(linked), listOf(unbound)))
        val url = mixed.lineSequence().first { it.startsWith("https://") }
        val records = assertNotNull(Du61ShareLink.decode(url))
        assertEquals(listOf(section.id), records.map { it.warning.sectionId })
        assertTrue("Для сверки" in mixed)
    }

    @Test
    fun extractContainsSelectedLegAndExactCountForSingleAndMultipleWarnings() {
        val one = assertNotNull(Du61ShareLink.portable(warning, section))
        val two = assertNotNull(Du61ShareLink.portable(warning.copy(
            id = "second-fixture", startAbsKm = 104.0, endAbsKm = 104.4, speedKmh = 60,
        ), section))
        listOf(listOf(one), listOf(one, two)).forEach { entries ->
            val text = assertNotNull(du61OutgoingMessage(entries, emptyList(), "Лужская — Луга"))
            assertTrue("Вам пришла выписка по ДУ-61\nПлечо: Лужская — Луга\nОграничений: ${entries.size}" in text)
            val url = text.lineSequence().last()
            val received = assertNotNull(Du61ShareLink.decode(url))
            assertEquals(entries.map { it.warning.speedKmh }, received.map {
                assertNotNull(Du61ShareLink.validated(it, section)).speedKmh
            })
        }
    }

}

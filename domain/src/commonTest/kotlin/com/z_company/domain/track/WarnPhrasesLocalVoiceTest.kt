package com.z_company.domain.track

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WarnPhrasesLocalVoiceTest {
    @Test fun wholeSectionSpeedUsesRecordedVeraFragments() {
        val phrase = WarnPhrases.constSpeedWholeSection(80)

        assertEquals("На всём участке постоянная скорость восемьдесят километров в час", phrase.text)
        assertEquals("const_whole_head kmh_80", phrase.keys.joinToString(" "))
        assertTrue(phrase.keys.all { it in WarnFragmentTexts.TEXTS })
    }

    @Test fun brakeAtPlaceUsesRecordedVeraFragment() {
        val phrase = WarnPhrases.brakeAtPlace()

        assertEquals("Сейчас проба тормозов", phrase.text)
        assertEquals(listOf("brake_at_place"), phrase.keys)
        assertTrue(phrase.keys.all { it in WarnFragmentTexts.TEXTS })
    }
}

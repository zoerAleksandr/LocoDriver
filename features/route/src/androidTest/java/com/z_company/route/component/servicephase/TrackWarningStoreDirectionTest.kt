package com.z_company.route.component.servicephase

import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.z_company.domain.track.LegWarnings
import com.z_company.domain.track.TrackWarning
import com.z_company.domain.track.WarningType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackWarningStoreDirectionTest {

    @Test
    fun saveAndLoadEvery_returnsWarningsForMatchingOrderedLegOnly() {
        val store = TrackWarningStore(MemPrefs())
        val alphaToBeta = warning("alpha-beta", "section-forward", "Alpha — Beta")
        val placeInReverseOrder = warning("wrong-place-order", "section-forward", "Beta — Alpha")
        val betaToAlpha = warning("beta-alpha", "section-reverse", "Beta — Alpha")
        val alphaToGamma = warning("alpha-gamma", "section-other", "Alpha — Gamma")

        store.save("section-forward|+|alpha>beta", listOf(alphaToBeta, placeInReverseOrder))
        store.save("section-reverse|-|beta>alpha", listOf(betaToAlpha))
        store.save("section-other|+|alpha>gamma", listOf(alphaToGamma))

        val forwardCandidates = store.loadEvery("Alpha", "Beta")
            .filter { LegWarnings.matches(it.place, listOf("Alpha", "Beta")) }
        val reverseCandidates = store.loadEvery("Beta", "Alpha")
            .filter { LegWarnings.matches(it.place, listOf("Beta", "Alpha")) }
        assertEquals(listOf(alphaToBeta), forwardCandidates)
        assertEquals(listOf(betaToAlpha), reverseCandidates)
        assertEquals(emptyList<TrackWarning>(), store.loadEvery("Beta", "Gamma"))
    }

    private fun warning(id: String, sectionId: String, place: String) = TrackWarning(
        id = id,
        sectionId = sectionId,
        startAbsKm = 12.3,
        endAbsKm = 12.4,
        startRelKm = 1.3,
        endRelKm = 1.4,
        type = WarningType.SPEED,
        speedKmh = 40,
        note = "",
        place = place,
    )

    /** Изолированное SharedPreferences для проверки реального JSON-кодирования хранилища. */
    private class MemPrefs : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?) = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) =
            (values[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int) = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = values[key] as? Boolean ?: defValue
        override fun contains(key: String?) = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { removed += key }
            override fun clear() = apply { removed += values.keys }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                removed.forEach(values::remove)
                values.putAll(pending)
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}

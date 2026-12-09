package com.example.dnd_override

import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DndOverrideServiceTest {
    @Test
    fun overrideEnabledDefaultsTrue() {
        val ctx = FakeContext(FakeSharedPreferences())
        assertTrue(DndOverrideService.isOverrideEnabled(ctx))
    }

    @Test
    fun overrideEnabledReadsSharedPreferences() {
        val prefs = FakeSharedPreferences()
        prefs.values["overrideEnabled"] = false
        val ctx = FakeContext(prefs)
        assertFalse(DndOverrideService.isOverrideEnabled(ctx))
    }


    @Test
    fun persistentStatusRequiresAllConditions() {
        val booleanValues = listOf(false, true)
        var checkedCases = 0
        for (overrideEnabled in booleanValues) {
            for (serviceConnected in booleanValues) {
                for (dndActive in booleanValues) {
                    assertEquals(
                        overrideEnabled && serviceConnected && dndActive,
                        DndOverrideService.shouldShowPersistentStatus(
                            overrideEnabled = overrideEnabled,
                            serviceConnected = serviceConnected,
                            dndActive = dndActive,
                        ),
                    )
                    checkedCases++
                }
            }
        }
        assertEquals(8, checkedCases)
    }

    private class FakeContext(private val prefs: SharedPreferences) : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    private class FakeSharedPreferences : SharedPreferences {
        val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?): String? =
            values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValue: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") (values[key] as? MutableSet<String> ?: defValue)
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}

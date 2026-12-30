package com.example.dnd_override

import android.app.NotificationManager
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
    fun testKeywordMatchObeysAllowedList() {
        val keywords = listOf("mom", "urgent")
        assertTrue(DndOverrideService.matchesKeyword("Mom", keywords))
        assertTrue(DndOverrideService.matchesKeyword("MOMMY urgent", keywords))
        assertFalse(DndOverrideService.matchesKeyword("random", keywords))
        assertFalse(DndOverrideService.matchesKeyword("", keywords))
    }

    @Test
    fun suppressKeywordMatchUsesSameContainsRule() {
        assertTrue(DndOverrideService.matchesKeyword("Eggs and toast", listOf("eggs")))
        assertTrue(DndOverrideService.matchesKeyword("please no EGGS", listOf("eggs")))
        assertFalse(DndOverrideService.matchesKeyword("toast only", listOf("eggs")))
    }

    @Test
    fun shouldOverrideRequiresTriggerAndNoSuppress() {
        val triggers = listOf("mom")
        val suppress = listOf("eggs")
        assertTrue(DndOverrideService.shouldOverride("call mom", triggers, emptyList()))
        assertFalse(DndOverrideService.shouldOverride("eggs for dinner", triggers, suppress))
        assertFalse(DndOverrideService.shouldOverride("mom brought eggs", triggers, suppress))
        assertFalse(DndOverrideService.shouldOverride("nothing here", triggers, suppress))
    }

    @Test
    fun shouldOverrideUsesArabicNormalization() {
        val triggers = listOf("ماما")
        val suppress = listOf("بيض")
        assertTrue(DndOverrideService.shouldOverride("اتصلت ماما الآن", triggers, emptyList()))
        assertFalse(DndOverrideService.shouldOverride("ماما جابت بيض", triggers, suppress))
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

    @Test
    fun duplicateNotificationRequiresSameKeyTextAndWindow() {
        val key = "0|com.example|1|null|1000"
        val now = 10_000L
        assertTrue(DndOverrideService.isDuplicateNotification(key, "hello", now, key, "hello", now - 4999L))
        assertFalse(DndOverrideService.isDuplicateNotification(key, "new message", now, key, "hello", now - 1000L))
        assertFalse(DndOverrideService.isDuplicateNotification(key, "hello", now, key, "hello", now - 6000L))
        assertFalse(DndOverrideService.isDuplicateNotification("other-key", "hello", now, key, "hello", now - 1000L))
    }

    @Test
    fun dndFilterActiveExcludesAllAndUnknown() {
        assertFalse(DndOverrideService.isDndFilterActive(NotificationManager.INTERRUPTION_FILTER_ALL))
        assertFalse(DndOverrideService.isDndFilterActive(0))
        assertTrue(DndOverrideService.isDndFilterActive(NotificationManager.INTERRUPTION_FILTER_PRIORITY))
        assertTrue(DndOverrideService.isDndFilterActive(NotificationManager.INTERRUPTION_FILTER_NONE))
    }

    @Test
    fun getKeywordsReturnsSortedOrder() {
        val prefs = FakeSharedPreferences()
        prefs.values["keywords"] = mutableSetOf("zzz", "aaa", "mom")
        val ctx = FakeContext(prefs)
        assertEquals(listOf("aaa", "mom", "zzz"), DndOverrideService.getKeywords(ctx))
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

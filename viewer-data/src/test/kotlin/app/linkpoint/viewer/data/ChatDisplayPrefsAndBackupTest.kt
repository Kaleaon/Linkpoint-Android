package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class ChatDisplayInMemoryPrefs : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = value
            }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = values.toSet()
            }
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            removals += key
            staged.remove(key)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            staged.clear()
            removals.clear()
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) data.clear()
            for (k in removals) data.remove(k)
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class ChatDisplayPrefsAndBackupTest {

    @Test
    fun defaultsAndPersistenceForChatFontSizeAndTimestamps() {
        val backing = ChatDisplayInMemoryPrefs()
        val prefs = Prefs(backing)

        assertEquals(ChatFontSize.MEDIUM, prefs.chatFontSize)
        assertTrue(prefs.showChatTimestamps)
        assertFalse(prefs.showChatTimestampSeconds)

        for (size in ChatFontSize.entries) {
            prefs.chatFontSize = size
            assertEquals(size.storageKey, backing.data[ChatDisplayPrefs.KEY_CHAT_FONT_SIZE])
            assertEquals(size, Prefs(backing).chatFontSize)
        }

        prefs.showChatTimestamps = false
        prefs.showChatTimestampSeconds = true
        assertEquals(false, backing.data[ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMPS])
        assertEquals(true, backing.data[ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMP_SECONDS])
        assertFalse(Prefs(backing).showChatTimestamps)
        assertTrue(Prefs(backing).showChatTimestampSeconds)
    }

    @Test
    fun invalidChatFontSizeKeysFailClosedToMedium() {
        val backing = ChatDisplayInMemoryPrefs()
        backing.data[ChatDisplayPrefs.KEY_CHAT_FONT_SIZE] = "giant_corrupted"
        assertEquals(ChatFontSize.MEDIUM, Prefs(backing).chatFontSize)

        assertEquals(ChatFontSize.MEDIUM, ChatFontSize.fromKey(null))
        assertEquals(ChatFontSize.MEDIUM, ChatFontSize.fromKey(""))
        assertEquals(ChatFontSize.MEDIUM, ChatFontSize.fromKey("   "))
        assertEquals(ChatFontSize.MEDIUM, ChatFontSize.fromKey("unknown"))
        assertEquals(ChatFontSize.SMALL, ChatFontSize.fromKey("  SMALL "))
        assertEquals(ChatFontSize.LARGE, ChatFontSize.fromKey("Large"))
        assertEquals(ChatFontSize.HUGE, ChatFontSize.fromKey("HUGE"))
    }

    @Test
    fun fontSizeScalesMatchExpectedFourStepProgression() {
        assertEquals(0.85f, ChatFontSize.SMALL.scale, 1e-4f)
        assertEquals(1.0f, ChatFontSize.MEDIUM.scale, 1e-4f)
        assertEquals(1.15f, ChatFontSize.LARGE.scale, 1e-4f)
        assertEquals(1.30f, ChatFontSize.HUGE.scale, 1e-4f)
    }

    @Test
    fun backupExportImportAndResetPreserveChatDisplayPrefsUnderAppearanceUi() {
        val sourceBacking = ChatDisplayInMemoryPrefs()
        val sourcePrefs = Prefs(sourceBacking)
        sourcePrefs.chatFontSize = ChatFontSize.HUGE
        sourcePrefs.showChatTimestamps = false
        sourcePrefs.showChatTimestampSeconds = true

        val document = sourcePrefs.exportSettingsBackup(
            appVersion = "test",
            categories = setOf(SettingsCategory.APPEARANCE_UI),
        )
        val encoded = SettingsBackupCodec.encode(document)
        val parsed = SettingsBackupCodec.decode(encoded)
        assertTrue("Encoded backup must decode cleanly", parsed is SettingsBackupParseResult.Success)
        val decodedDoc = (parsed as SettingsBackupParseResult.Success).document

        val targetBacking = ChatDisplayInMemoryPrefs()
        val targetPrefs = Prefs(targetBacking)
        assertEquals(ChatFontSize.MEDIUM, targetPrefs.chatFontSize)
        assertTrue(targetPrefs.showChatTimestamps)
        assertFalse(targetPrefs.showChatTimestampSeconds)

        val importResult = targetPrefs.importSettingsBackup(
            document = decodedDoc,
            selectedCategories = setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(importResult.appliedEntryCount >= 3)
        assertEquals(ChatFontSize.HUGE, targetPrefs.chatFontSize)
        assertFalse(targetPrefs.showChatTimestamps)
        assertTrue(targetPrefs.showChatTimestampSeconds)

        val _ = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertEquals(ChatFontSize.MEDIUM, targetPrefs.chatFontSize)
        assertTrue(targetPrefs.showChatTimestamps)
        assertFalse(targetPrefs.showChatTimestampSeconds)
    }
}

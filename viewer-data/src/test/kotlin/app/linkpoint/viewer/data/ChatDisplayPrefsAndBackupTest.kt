package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals(ClockDisplayMode.LOCAL, prefs.clockDisplayMode)
        assertFalse(prefs.showImsInLocalChat)
        assertFalse(prefs.showGroupChatInLocalChat)

        for (size in ChatFontSize.entries) {
            prefs.chatFontSize = size
            assertEquals(size.storageKey, backing.data[ChatDisplayPrefs.KEY_CHAT_FONT_SIZE])
            assertEquals(size, Prefs(backing).chatFontSize)
        }

        for (mode in ClockDisplayMode.entries) {
            prefs.clockDisplayMode = mode
            assertEquals(mode.storageKey, backing.data[ChatDisplayPrefs.KEY_CLOCK_DISPLAY_MODE])
            assertEquals(mode, Prefs(backing).clockDisplayMode)
        }
        assertEquals(ClockDisplayMode.BOTH, ClockDisplayMode.LOCAL.next())
        assertEquals(ClockDisplayMode.SLT, ClockDisplayMode.BOTH.next())
        assertEquals(ClockDisplayMode.LOCAL, ClockDisplayMode.SLT.next())
        assertEquals(ClockDisplayMode.LOCAL, ClockDisplayMode.fromKey("invalid_mode"))
        assertEquals(ClockDisplayMode.SLT, ClockDisplayMode.fromKey(" SLT "))
        assertEquals(ClockDisplayMode.BOTH, ClockDisplayMode.fromKey("both"))

        prefs.showChatTimestamps = false
        prefs.showChatTimestampSeconds = true
        prefs.showImsInLocalChat = true
        prefs.showGroupChatInLocalChat = true
        assertEquals(false, backing.data[ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMPS])
        assertEquals(true, backing.data[ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMP_SECONDS])
        assertEquals(true, backing.data[ChatDisplayPrefs.KEY_SHOW_IMS_IN_LOCAL_CHAT])
        assertEquals(true, backing.data[ChatDisplayPrefs.KEY_SHOW_GROUP_CHAT_IN_LOCAL_CHAT])
        assertFalse(Prefs(backing).showChatTimestamps)
        assertTrue(Prefs(backing).showChatTimestampSeconds)
        assertTrue(Prefs(backing).showImsInLocalChat)
        assertTrue(Prefs(backing).showGroupChatInLocalChat)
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
        sourcePrefs.clockDisplayMode = ClockDisplayMode.BOTH
        sourcePrefs.showImsInLocalChat = true
        sourcePrefs.showGroupChatInLocalChat = true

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
        assertFalse(targetPrefs.showImsInLocalChat)
        assertFalse(targetPrefs.showGroupChatInLocalChat)

        val importResult = targetPrefs.importSettingsBackup(
            document = decodedDoc,
            selectedCategories = setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(importResult.appliedEntryCount >= 5)
        assertEquals(ChatFontSize.HUGE, targetPrefs.chatFontSize)
        assertFalse(targetPrefs.showChatTimestamps)
        assertTrue(targetPrefs.showChatTimestampSeconds)
        assertEquals(ClockDisplayMode.BOTH, targetPrefs.clockDisplayMode)
        assertTrue(targetPrefs.showImsInLocalChat)
        assertTrue(targetPrefs.showGroupChatInLocalChat)

        val _ = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertEquals(ChatFontSize.MEDIUM, targetPrefs.chatFontSize)
        assertTrue(targetPrefs.showChatTimestamps)
        assertFalse(targetPrefs.showChatTimestampSeconds)
        assertEquals(ClockDisplayMode.LOCAL, targetPrefs.clockDisplayMode)
        assertFalse(targetPrefs.showImsInLocalChat)
        assertFalse(targetPrefs.showGroupChatInLocalChat)
    }

    @Test
    fun perSourceChatTextColorsPersistSanitizeAndReset() {
        val backing = ChatDisplayInMemoryPrefs()
        val prefs = Prefs(backing)

        assertTrue(prefs.chatTextColors.isEmpty())
        for (source in ChatColorSource.entries) {
            assertNull(prefs.chatTextColor(source))
        }

        prefs.setChatTextColor(ChatColorSource.FRIENDS, 0xFF34D399L)
        prefs.setChatTextColor(ChatColorSource.OWNER_SAY, 0x00FBBF24L) // alpha stripped -> forced opaque
        assertEquals(0xFF34D399L, prefs.chatTextColor(ChatColorSource.FRIENDS))
        assertEquals(0xFFFBBF24L, prefs.chatTextColor(ChatColorSource.OWNER_SAY))
        assertEquals(
            mapOf(
                ChatColorSource.FRIENDS to 0xFF34D399L,
                ChatColorSource.OWNER_SAY to 0xFFFBBF24L,
            ),
            Prefs(backing).chatTextColors,
        )

        // Non-positive or null clears back to theme default
        prefs.setChatTextColor(ChatColorSource.FRIENDS, null)
        assertNull(prefs.chatTextColor(ChatColorSource.FRIENDS))
        assertFalse(backing.data.containsKey(ChatColorSource.FRIENDS.prefKey))

        prefs.setChatTextColor(ChatColorSource.SYSTEM, 0L)
        assertNull(prefs.chatTextColor(ChatColorSource.SYSTEM))

        // Corrupted non-Long entry fails closed to null
        backing.data[ChatColorSource.GROUP.prefKey] = "corrupted"
        assertNull(prefs.chatTextColor(ChatColorSource.GROUP))

        prefs.resetChatTextColors()
        assertTrue(prefs.chatTextColors.isEmpty())
    }

    @Test
    fun perSourceChatTextColorKeysAreRegisteredAndSurviveBackupImportAndReset() {
        for (source in ChatColorSource.entries) {
            val spec = PrefsKeyRegistry.resolve(source.prefKey)
            assertNotNull("Expected ${source.prefKey} in PrefsKeyRegistry", spec)
            assertEquals(SettingsCategory.APPEARANCE_UI, spec!!.category)
            assertEquals(PrefValueType.LONG, spec.valueType)
        }

        val sourceBacking = ChatDisplayInMemoryPrefs()
        val sourcePrefs = Prefs(sourceBacking)
        sourcePrefs.setChatTextColor(ChatColorSource.OWN, 0xFF38BDF8L)
        sourcePrefs.setChatTextColor(ChatColorSource.OWNER_SAY, 0xFFFBBF24L)
        sourcePrefs.setChatTextColor(ChatColorSource.GROUP, 0xFF5EEAD4L)

        val document = sourcePrefs.exportSettingsBackup(
            appVersion = "test",
            categories = setOf(SettingsCategory.APPEARANCE_UI),
        )
        val decoded = (SettingsBackupCodec.decode(SettingsBackupCodec.encode(document)) as SettingsBackupParseResult.Success).document

        val targetBacking = ChatDisplayInMemoryPrefs()
        val targetPrefs = Prefs(targetBacking)
        val importResult = targetPrefs.importSettingsBackup(
            document = decoded,
            selectedCategories = setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(importResult.appliedEntryCount >= 3)
        assertEquals(0xFF38BDF8L, targetPrefs.chatTextColor(ChatColorSource.OWN))
        assertEquals(0xFFFBBF24L, targetPrefs.chatTextColor(ChatColorSource.OWNER_SAY))
        assertEquals(0xFF5EEAD4L, targetPrefs.chatTextColor(ChatColorSource.GROUP))

        val _ = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertTrue(targetPrefs.chatTextColors.isEmpty())
    }
}

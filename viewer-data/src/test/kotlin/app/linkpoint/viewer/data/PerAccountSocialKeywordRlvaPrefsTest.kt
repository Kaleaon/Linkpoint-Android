package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.KeywordHighlightStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID

private class PerAccountTestSharedPreferences : SharedPreferences {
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
            staged.remove(key)
            removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            staged.clear()
            removals.clear()
            clearAll = true
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) data.clear()
            for (k in removals) data.remove(k)
            for ((k, v) in staged) data[k] = v
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class PerAccountSocialKeywordRlvaPrefsTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private fun newPrefs(): Pair<Prefs, PerAccountTestSharedPreferences> {
        val sp = PerAccountTestSharedPreferences()
        return Prefs(sp = sp) to sp
    }

    @Test
    fun presenceKeywordAutoReplaceAndRlvaAreIsolatedAcrossAccounts() {
        val (prefs, _) = newPrefs()
        val accountA = prefs.canonicalAccountScope("agni", "Luna Vance")
        val accountB = prefs.canonicalAccountScope("agni", "Alt Tester")
        val ownerA = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val ownerB = UUID.fromString("22222222-2222-2222-2222-222222222222")

        // Account A configures all four preference families
        prefs.setAwayMessageForAccount(accountA, "Luna is away")
        prefs.setBusyMessageForAccount(accountA, "Luna is busy")
        prefs.setAutoResponseEnabledForAccount(accountA, true)
        prefs.setAutoResponseMessageForAccount(accountA, "Luna auto-reply")
        prefs.setAutoAwayTimeoutSecondsForAccount(accountA, 600)
        prefs.setSyncAndroidDndToBusyForAccount(accountA, true)
        prefs.setVipFriendsSkipAutoReplyForAccount(accountA, true)

        prefs.setKeywordAlertsEnabledForAccount(accountA, true)
        prefs.setKeywordAlertsListForAccount(accountA, "auction, raffle")
        prefs.setKeywordAlertsNegativeListForAccount(accountA, "spam")
        prefs.setKeywordAlertsHighlightStyleForAccount(accountA, KeywordHighlightStyle.TERTIARY)

        prefs.setChatAutoReplaceEnabledForAccount(accountA, true)
        prefs.saveChatAutoReplaceLists(
            listOf(AutoReplaceList(name = "Luna", entries = mapOf("brb" to "be right back"))),
            accountA,
        )

        prefs.setRlvaEnabledForAccount(accountA, true)
        prefs.setRlvaOwnerVerificationModeForAccount(accountA, RlvaOwnerVerificationMode.TRUSTED_OWNERS)
        prefs.saveRlvaTrustedOwnersForAccount(accountA, setOf(ownerA))

        // Account B starts completely clean — especially RLVa strictly OFF
        assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, prefs.awayMessageForAccount(accountB))
        assertEquals(PresenceConfig.DEFAULT_BUSY_MESSAGE, prefs.busyMessageForAccount(accountB))
        assertFalse(prefs.autoResponseEnabledForAccount(accountB))
        assertEquals(PresenceConfig.DEFAULT_AUTO_AWAY_TIMEOUT_SECONDS, prefs.autoAwayTimeoutSecondsForAccount(accountB))
        assertFalse(prefs.syncAndroidDndToBusyForAccount(accountB))
        assertFalse(prefs.vipFriendsSkipAutoReplyForAccount(accountB))

        val bKeywords = prefs.loadKeywordAlertConfig(accountB)
        assertFalse(bKeywords.enabled)
        assertEquals("", bKeywords.rawKeywords)
        assertEquals("", bKeywords.rawNegativeKeywords)
        assertEquals(KeywordHighlightStyle.AMBER, bKeywords.highlightStyle)

        assertFalse(prefs.chatAutoReplaceEnabledForAccount(accountB))
        assertEquals(app.linkpoint.core.chat.DefaultAutoReplaceLists.defaults(), prefs.loadChatAutoReplaceLists(accountB))

        assertFalse(prefs.rlvaEnabledForAccount(accountB))
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, prefs.rlvaOwnerVerificationModeForAccount(accountB))
        assertTrue(prefs.loadRlvaTrustedOwnersForAccount(accountB).isEmpty())

        // Account B sets distinct values without disturbing Account A
        prefs.setAwayMessageForAccount(accountB, "Alt away")
        prefs.setKeywordAlertsListForAccount(accountB, "hunt")
        prefs.saveRlvaTrustedOwnersForAccount(accountB, setOf(ownerB))

        assertEquals("Luna is away", prefs.awayMessageForAccount(accountA))
        assertEquals("auction, raffle", prefs.loadKeywordAlertConfig(accountA).rawKeywords)
        assertEquals(setOf(ownerA), prefs.loadRlvaTrustedOwnersForAccount(accountA))
        assertEquals("Alt away", prefs.awayMessageForAccount(accountB))
        assertEquals("hunt", prefs.loadKeywordAlertConfig(accountB).rawKeywords)
        assertEquals(setOf(ownerB), prefs.loadRlvaTrustedOwnersForAccount(accountB))
    }

    @Test
    fun legacyGlobalKeysMigrateOnceToFirstReadingAccountOnly() {
        val (prefs, sp) = newPrefs()
        val accountA = prefs.canonicalAccountScope("agni", "Legacy Owner")
        val accountB = prefs.canonicalAccountScope("agni", "Fresh Alt")
        val legacyOwner = UUID.fromString("33333333-3333-3333-3333-333333333333")

        // Seed pre-scoping global keys
        sp.data["presence_away_message"] = "Legacy away"
        sp.data[Prefs.KEY_KEYWORD_ALERTS_ENABLED] = true
        sp.data[Prefs.KEY_KEYWORD_ALERTS_LIST] = "legacy_kw"
        sp.data[Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED] = true
        sp.data["rlva_enabled"] = true
        sp.data["rlva_owner_verification_mode"] = RlvaOwnerVerificationMode.TRUSTED_OWNERS.name
        sp.data["${Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX}${prefs.activeGridCacheKey}"] = legacyOwner.toString()

        // Account A reads first and inherits the legacy settings
        assertEquals("Legacy away", prefs.awayMessageForAccount(accountA))
        assertTrue(prefs.loadKeywordAlertConfig(accountA).enabled)
        assertEquals("legacy_kw", prefs.loadKeywordAlertConfig(accountA).rawKeywords)
        assertTrue(prefs.chatAutoReplaceEnabledForAccount(accountA))
        assertTrue(prefs.rlvaEnabledForAccount(accountA))
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, prefs.rlvaOwnerVerificationModeForAccount(accountA))
        assertEquals(setOf(legacyOwner), prefs.loadRlvaTrustedOwnersForAccount(accountA))

        // Legacy global keys are cleared after migration
        assertFalse(sp.contains("presence_away_message"))
        assertFalse(sp.contains(Prefs.KEY_KEYWORD_ALERTS_ENABLED))
        assertFalse(sp.contains(Prefs.KEY_KEYWORD_ALERTS_LIST))
        assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED))
        assertFalse(sp.contains("rlva_enabled"))
        assertFalse(sp.contains("rlva_owner_verification_mode"))

        // Account B does NOT inherit Account A's migrated legacy settings
        assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, prefs.awayMessageForAccount(accountB))
        assertFalse(prefs.loadKeywordAlertConfig(accountB).enabled)
        assertEquals("", prefs.loadKeywordAlertConfig(accountB).rawKeywords)
        assertFalse(prefs.chatAutoReplaceEnabledForAccount(accountB))
        assertFalse(prefs.rlvaEnabledForAccount(accountB))
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, prefs.rlvaOwnerVerificationModeForAccount(accountB))
        assertTrue(prefs.loadRlvaTrustedOwnersForAccount(accountB).isEmpty())
    }

    @Test
    fun perAccountResetOnlyClearsTargetAccount() {
        val (prefs, _) = newPrefs()
        val accountA = prefs.canonicalAccountScope("agni", "Luna Vance")
        val accountB = prefs.canonicalAccountScope("agni", "Alt Tester")
        val ownerA = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val ownerB = UUID.fromString("55555555-5555-5555-5555-555555555555")

        prefs.setAwayMessageForAccount(accountA, "A away")
        prefs.setAwayMessageForAccount(accountB, "B away")
        prefs.setKeywordAlertsEnabledForAccount(accountA, true)
        prefs.setKeywordAlertsEnabledForAccount(accountB, true)
        prefs.setChatAutoReplaceEnabledForAccount(accountA, true)
        prefs.setChatAutoReplaceEnabledForAccount(accountB, true)
        prefs.setRlvaEnabledForAccount(accountA, true)
        prefs.saveRlvaTrustedOwnersForAccount(accountA, setOf(ownerA))
        prefs.setRlvaEnabledForAccount(accountB, true)
        prefs.saveRlvaTrustedOwnersForAccount(accountB, setOf(ownerB))

        prefs.resetPresenceSettingsForAccount(accountA)
        prefs.resetKeywordAlertSettingsForAccount(accountA)
        prefs.resetChatAutoReplaceSettingsForAccount(accountA)
        prefs.resetRlvaSettingsForAccount(accountA)

        // Account A is back to defaults
        assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, prefs.awayMessageForAccount(accountA))
        assertFalse(prefs.loadKeywordAlertConfig(accountA).enabled)
        assertFalse(prefs.chatAutoReplaceEnabledForAccount(accountA))
        assertFalse(prefs.rlvaEnabledForAccount(accountA))
        assertTrue(prefs.loadRlvaTrustedOwnersForAccount(accountA).isEmpty())

        // Account B is completely untouched
        assertEquals("B away", prefs.awayMessageForAccount(accountB))
        assertTrue(prefs.loadKeywordAlertConfig(accountB).enabled)
        assertTrue(prefs.chatAutoReplaceEnabledForAccount(accountB))
        assertTrue(prefs.rlvaEnabledForAccount(accountB))
        assertEquals(setOf(ownerB), prefs.loadRlvaTrustedOwnersForAccount(accountB))
    }

    @Test
    fun prefsKeyRegistryAllowlistsSocialKeywordAutoReplaceAndExcludesRlva() {
        val scopeSuffix = "agni_luna_vance"

        val presenceResolved = PrefsKeyRegistry.resolve("${Prefs.KEY_PRESENCE_AWAY_MESSAGE_V1_PREFIX}$scopeSuffix")
        assertNotNull(presenceResolved)
        assertEquals(SettingsCategory.SOCIAL_AO, presenceResolved!!.category)
        assertEquals(PrefValueType.STRING, presenceResolved.valueType)

        val keywordResolved = PrefsKeyRegistry.resolve("${Prefs.KEY_KEYWORD_ALERTS_ENABLED_V1_PREFIX}$scopeSuffix")
        assertNotNull(keywordResolved)
        assertEquals(SettingsCategory.SOCIAL_AO, keywordResolved!!.category)
        assertEquals(PrefValueType.BOOLEAN, keywordResolved.valueType)

        val autoReplaceResolved = PrefsKeyRegistry.resolve("${Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED_V1_PREFIX}$scopeSuffix")
        assertNotNull(autoReplaceResolved)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, autoReplaceResolved!!.category)
        assertEquals(PrefValueType.BOOLEAN, autoReplaceResolved.valueType)

        // Security-critical RLVa per-account keys MUST remain strictly excluded from backup/reset
        assertTrue(PrefsKeyRegistry.isExcludedKey("${Prefs.KEY_RLVA_ENABLED_V1_PREFIX}$scopeSuffix"))
        assertNull(PrefsKeyRegistry.resolve("${Prefs.KEY_RLVA_ENABLED_V1_PREFIX}$scopeSuffix"))
        assertTrue(PrefsKeyRegistry.isExcludedKey("${Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX}$scopeSuffix"))
        assertNull(PrefsKeyRegistry.resolve("${Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX}$scopeSuffix"))
        assertTrue(PrefsKeyRegistry.isExcludedKey("${Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX}$scopeSuffix"))
        assertNull(PrefsKeyRegistry.resolve("${Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX}$scopeSuffix"))
    }

    @Test
    fun isSyntheticAccountScopeDetectsFallbackScopesAcrossGrids() {
        val (prefs, _) = newPrefs()
        prefs.rememberedName = ""

        assertTrue(isSyntheticAccountScope(""))
        assertTrue(isSyntheticAccountScope("   "))
        assertTrue(isSyntheticAccountScope("resident"))
        assertTrue(isSyntheticAccountScope("Resident"))
        assertTrue(isSyntheticAccountScope(prefs.defaultAccountScope()))
        assertTrue(isSyntheticAccountScope(prefs.canonicalAccountScope("agni", "")))
        assertTrue(isSyntheticAccountScope(prefs.canonicalAccountScope("aditi", "resident")))
        assertTrue(isSyntheticAccountScope(prefs.canonicalAccountScope("local", "resident")))
        assertTrue(isSyntheticAccountScope(prefs.canonicalAccountScope("custom_grid_example", "resident")))

        assertFalse(isSyntheticAccountScope(prefs.canonicalAccountScope("agni", "Luna Vance")))
        assertFalse(isSyntheticAccountScope(prefs.canonicalAccountScope("aditi", "Alice")))
        assertFalse(isSyntheticAccountScope(prefs.canonicalAccountScope("custom_grid_example", "Bob Builder")))
    }

    @Test
    fun syntheticPreLoginScopeReadsLegacyKeysReadOnlyUntilRealAccountMigratesOnce() {
        val (prefs, sp) = newPrefs()
        prefs.gridKey = "agni"
        prefs.remember = false
        prefs.rememberedName = ""

        val legacyOwner = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val legacyGridOwnersKey = "${Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX}${prefs.activeGridCacheKey}"
        val legacyAutoReplaceXml = app.linkpoint.core.chat.AutoReplaceLlsdCodec.exportToXml(
            listOf(AutoReplaceList(name = "Legacy", entries = mapOf("ty" to "thank you"))),
        )

        // Seed legacy pre-scoping keys (boolean, int, string, and trusted owners)
        sp.data["rlva_enabled"] = true
        sp.data["rlva_owner_verification_mode"] = RlvaOwnerVerificationMode.TRUSTED_OWNERS.name
        sp.data[legacyGridOwnersKey] = legacyOwner.toString()
        sp.data["rlva_trusted_owners"] = legacyOwner.toString()
        sp.data["presence_away_message"] = "Legacy away message"
        sp.data["presence_auto_away_timeout_seconds"] = 480
        sp.data["presence_sync_android_dnd_to_busy"] = true
        sp.data[Prefs.KEY_KEYWORD_ALERTS_ENABLED] = true
        sp.data[Prefs.KEY_KEYWORD_ALERTS_LIST] = "legacy_alert"
        sp.data[Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED] = true
        sp.data[Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML] = legacyAutoReplaceXml

        val syntheticScope = prefs.defaultAccountScope()
        assertTrue(isSyntheticAccountScope(syntheticScope))

        // Cold startup reads through defaultAccountScope() and explicit synthetic scope must return
        // legacy values read-only without writing synthetic scoped keys or deleting legacy keys.
        assertTrue(prefs.rlvaEnabled)
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, prefs.rlvaOwnerVerificationMode)
        assertEquals(setOf(legacyOwner), prefs.loadRlvaTrustedOwnersForAccount(syntheticScope))
        assertEquals("Legacy away message", prefs.awayMessageForAccount(syntheticScope))
        assertEquals(480, prefs.autoAwayTimeoutSecondsForAccount(syntheticScope))
        assertTrue(prefs.syncAndroidDndToBusyForAccount(syntheticScope))
        assertTrue(prefs.loadKeywordAlertConfig(syntheticScope).enabled)
        assertEquals("legacy_alert", prefs.loadKeywordAlertConfig(syntheticScope).rawKeywords)
        assertTrue(prefs.chatAutoReplaceEnabledForAccount(syntheticScope))
        assertEquals(1, prefs.loadChatAutoReplaceLists(syntheticScope).size)

        // Every legacy key must still exist and no synthetic scoped key may have been created.
        assertTrue(sp.contains("rlva_enabled"))
        assertTrue(sp.contains("rlva_owner_verification_mode"))
        assertTrue(sp.contains(legacyGridOwnersKey))
        assertTrue(sp.contains("rlva_trusted_owners"))
        assertTrue(sp.contains("presence_away_message"))
        assertTrue(sp.contains("presence_auto_away_timeout_seconds"))
        assertTrue(sp.contains("presence_sync_android_dnd_to_busy"))
        assertTrue(sp.contains(Prefs.KEY_KEYWORD_ALERTS_ENABLED))
        assertTrue(sp.contains(Prefs.KEY_KEYWORD_ALERTS_LIST))
        assertTrue(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED))
        assertTrue(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))

        val safeSynthetic = ChatLogStore.sanitizeKey(syntheticScope)
        assertFalse(sp.contains("${Prefs.KEY_RLVA_ENABLED_V1_PREFIX}$safeSynthetic"))
        assertFalse(sp.contains("${Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX}$safeSynthetic"))
        assertFalse(sp.contains("${Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX}$safeSynthetic"))
        assertFalse(sp.contains("${Prefs.KEY_PRESENCE_AWAY_MESSAGE_V1_PREFIX}$safeSynthetic"))
        assertFalse(sp.contains("${Prefs.KEY_PRESENCE_AUTO_AWAY_TIMEOUT_SECONDS_V1_PREFIX}$safeSynthetic"))

        // Real account A logs in (with rememberedName still blank) and migrates legacy keys once.
        val realAccountA = prefs.canonicalAccountScope("agni", "Upgrading User")
        assertTrue(prefs.rlvaEnabledForAccount(realAccountA))
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, prefs.rlvaOwnerVerificationModeForAccount(realAccountA))
        assertEquals(setOf(legacyOwner), prefs.loadRlvaTrustedOwnersForAccount(realAccountA))
        assertEquals("Legacy away message", prefs.awayMessageForAccount(realAccountA))
        assertEquals(480, prefs.autoAwayTimeoutSecondsForAccount(realAccountA))
        assertTrue(prefs.syncAndroidDndToBusyForAccount(realAccountA))
        assertTrue(prefs.loadKeywordAlertConfig(realAccountA).enabled)
        assertEquals("legacy_alert", prefs.loadKeywordAlertConfig(realAccountA).rawKeywords)
        assertTrue(prefs.chatAutoReplaceEnabledForAccount(realAccountA))
        assertEquals("Legacy", prefs.loadChatAutoReplaceLists(realAccountA).single().name)

        // Legacy keys are cleaned up after real-account migration.
        assertFalse(sp.contains("rlva_enabled"))
        assertFalse(sp.contains("rlva_owner_verification_mode"))
        assertFalse(sp.contains(legacyGridOwnersKey))
        assertFalse(sp.contains("rlva_trusted_owners"))
        assertFalse(sp.contains("presence_away_message"))
        assertFalse(sp.contains("presence_auto_away_timeout_seconds"))
        assertFalse(sp.contains("presence_sync_android_dnd_to_busy"))
        assertFalse(sp.contains(Prefs.KEY_KEYWORD_ALERTS_ENABLED))
        assertFalse(sp.contains(Prefs.KEY_KEYWORD_ALERTS_LIST))
        assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED))
        assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))

        // Second real account B starts with safe defaults (RLVa OFF).
        val realAccountB = prefs.canonicalAccountScope("agni", "Second Alt")
        assertFalse(prefs.rlvaEnabledForAccount(realAccountB))
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, prefs.rlvaOwnerVerificationModeForAccount(realAccountB))
        assertTrue(prefs.loadRlvaTrustedOwnersForAccount(realAccountB).isEmpty())
        assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, prefs.awayMessageForAccount(realAccountB))
        assertEquals(PresenceConfig.DEFAULT_AUTO_AWAY_TIMEOUT_SECONDS, prefs.autoAwayTimeoutSecondsForAccount(realAccountB))
        assertFalse(prefs.syncAndroidDndToBusyForAccount(realAccountB))
        assertFalse(prefs.loadKeywordAlertConfig(realAccountB).enabled)
        assertFalse(prefs.chatAutoReplaceEnabledForAccount(realAccountB))
    }

    @Test
    fun syntheticPreLoginScopeReadsGlobalLegacyTrustedOwnersWithoutDeletingThem() {
        val (prefs, sp) = newPrefs()
        prefs.rememberedName = ""
        val legacyOwner = UUID.fromString("77777777-7777-7777-7777-777777777777")
        sp.data["rlva_trusted_owners"] = legacyOwner.toString()

        val syntheticScope = prefs.defaultAccountScope()
        assertEquals(setOf(legacyOwner), prefs.loadRlvaTrustedOwnersForAccount(syntheticScope))
        assertTrue(sp.contains("rlva_trusted_owners"))

        val realAccount = prefs.canonicalAccountScope("agni", "Real Resident")
        assertEquals(setOf(legacyOwner), prefs.loadRlvaTrustedOwnersForAccount(realAccount))
        assertFalse(sp.contains("rlva_trusted_owners"))
    }
}

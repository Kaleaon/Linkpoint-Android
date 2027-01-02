package app.linkpoint.viewer

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.AutoReplaceLlsdCodec
import app.linkpoint.core.chat.DefaultAutoReplaceLists
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.data.FileBackedPrefsBlobStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.chatAutoReplaceEnabledForAccount
import app.linkpoint.viewer.data.isSyntheticAccountScope
import app.linkpoint.viewer.data.loadChatAutoReplaceLists
import app.linkpoint.viewer.data.loadKeywordAlertConfig
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.KeywordAlertsSettingsPanel
import app.linkpoint.viewer.ui.PresenceSettingsDialog
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class PerAccountSocialKeywordRlvaReloadTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun switchingAccountsReloadsSocialKeywordAutoReplaceAndRlvaWithoutCrossContamination() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit().clear().commit()
        val ownerA = UUID.fromString("11111111-1111-1111-1111-111111111111")

        // Account A: Luna Vance on Agni
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Luna Vance"
        host.reloadAccountScopedPreferencesFromStore()

        host.updatePresenceSettings(
            awayMessage = "Luna away",
            busyMessage = "Luna busy",
            busyAutoDeclineTp = false,
            autoResponseEnabled = true,
            autoResponseMessage = "Luna auto-reply",
            syncAndroidDndToBusy = true,
        )
        host.setKeywordAlertsEnabled(true)
        host.setKeywordAlertsList("auction, gala")
        host.setKeywordAlertsNegativeList("spam")
        host.setChatAutoReplaceEnabled(true)
        host.setChatAutoReplaceLists(
            listOf(AutoReplaceList(name = "Luna", entries = mapOf("omw" to "on my way"))),
        )
        host.setRlvaEnabled(true)
        host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
        assertTrue(host.addRlvaTrustedOwner(ownerA))

        // Switch to Account B: Alt Tester on Agni
        host.prefs.rememberedName = "Alt Tester"
        host.reloadAccountScopedPreferencesFromStore()

        assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, host.session.presenceConfig.value.awayMessage)
        assertFalse(host.session.presenceConfig.value.autoResponseEnabled)
        assertFalse(host.syncAndroidDndToBusy.value)
        assertFalse(host.keywordAlertConfig.value.enabled)
        assertEquals("", host.keywordAlertConfig.value.rawKeywords)
        assertFalse(host.chatAutoReplaceEnabled.value)
        assertEquals(DefaultAutoReplaceLists.defaults(), host.chatAutoReplaceLists.value)
        assertFalse(host.rlvaEnabled.value)
        assertFalse(host.session.rlva.enabled)
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, host.rlvaOwnerVerificationMode.value)
        assertTrue(host.rlvaTrustedOwners.value.isEmpty())

        // Switch back to Account A and confirm full restoration
        host.prefs.rememberedName = "Luna Vance"
        host.reloadAccountScopedPreferencesFromStore()

        assertEquals("Luna away", host.session.presenceConfig.value.awayMessage)
        assertTrue(host.session.presenceConfig.value.autoResponseEnabled)
        assertTrue(host.syncAndroidDndToBusy.value)
        assertTrue(host.keywordAlertConfig.value.enabled)
        assertEquals("auction, gala", host.keywordAlertConfig.value.rawKeywords)
        assertEquals("spam", host.keywordAlertConfig.value.rawNegativeKeywords)
        assertTrue(host.chatAutoReplaceEnabled.value)
        assertEquals(1, host.chatAutoReplaceLists.value.size)
        assertTrue(host.rlvaEnabled.value)
        assertTrue(host.session.rlva.enabled)
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, host.rlvaOwnerVerificationMode.value)
        assertEquals(setOf(ownerA), host.rlvaTrustedOwners.value)

        // Reset RLVa for Account A only
        host.resetRlvaSettingsForActiveAccount()
        assertFalse(host.rlvaEnabled.value)
        assertFalse(host.session.rlva.enabled)
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, host.rlvaOwnerVerificationMode.value)
        assertTrue(host.rlvaTrustedOwners.value.isEmpty())
    }

    @Test
    fun presenceDialogShowsAccountScopeBannerAndResetsActiveAccountOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit().clear().commit()

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alt Tester"
        host.reloadAccountScopedPreferencesFromStore()
        host.updatePresenceSettings(
            awayMessage = "Alt stays intact",
            busyMessage = PresenceConfig.DEFAULT_BUSY_MESSAGE,
            busyAutoDeclineTp = true,
        )

        host.prefs.rememberedName = "Luna Vance"
        host.reloadAccountScopedPreferencesFromStore()
        host.updatePresenceSettings(
            awayMessage = "Luna custom away",
            busyMessage = PresenceConfig.DEFAULT_BUSY_MESSAGE,
            busyAutoDeclineTp = true,
            autoResponseEnabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PresenceSettingsDialog(host = host, onDismiss = {})
            }
        }

        val _ = composeRule.onNodeWithTag("presence_account_scope_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Saved for Luna Vance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("presence_account_scope_reset").performClick()
        composeRule.waitForIdle()

        // Dismissing the confirmation dialog leaves Luna's settings intact
        val _ = composeRule.onNodeWithTag("confirm_destructive_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("Luna custom away", host.session.presenceConfig.value.awayMessage)
        assertTrue(host.session.presenceConfig.value.autoResponseEnabled)

        // Confirming the dialog resets Luna's settings
        val _ = composeRule.onNodeWithTag("presence_account_scope_reset").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, host.session.presenceConfig.value.awayMessage)
        assertFalse(host.session.presenceConfig.value.autoResponseEnabled)

        // Alt Tester's presence settings remain untouched
        host.prefs.rememberedName = "Alt Tester"
        host.reloadAccountScopedPreferencesFromStore()
        assertEquals("Alt stays intact", host.session.presenceConfig.value.awayMessage)
    }

    @Test
    fun keywordAlertsPanelShowsAccountScopeBannerAndResetsActiveAccountOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.sp.edit().clear().commit()

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Luna Vance"
        host.reloadAccountScopedPreferencesFromStore()
        host.setKeywordAlertsEnabled(true)
        host.setKeywordAlertsList("auction")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                KeywordAlertsSettingsPanel(
                    host = host,
                    presetGroup = PaletteFamily.entries.first(),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("keyword_alerts_account_scope_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Saved for Luna Vance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("keyword_alerts_account_scope_reset").performClick()
        composeRule.waitForIdle()

        // Dismissing leaves keyword alerts intact
        val _ = composeRule.onNodeWithTag("confirm_destructive_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.keywordAlertConfig.value.enabled)
        assertEquals("auction", host.keywordAlertConfig.value.rawKeywords)

        // Confirming resets keyword alerts
        val _ = composeRule.onNodeWithTag("keyword_alerts_account_scope_reset").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse(host.keywordAlertConfig.value.enabled)
        assertEquals("", host.keywordAlertConfig.value.rawKeywords)
    }

    @Test
    fun coldStartWithRememberMeDisabledPreservesLegacyRlvaAndSocialSettingsUntilLoginReload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val spName = "cold_start_legacy_migration_${UUID.randomUUID()}"
        val sp = app.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val blobDir = File(app.cacheDir, spName)
        val legacyOwner = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val legacyAutoReplaceXml = AutoReplaceLlsdCodec.exportToXml(
            listOf(AutoReplaceList(name = "UpgradeList", entries = mapOf("brb" to "be right back"))),
        )
        val legacyGridOwnersKey = "rlva_trusted_owners_v2_${Grid.AGNI.key}"

        // Seed legacy pre-scoping prefs with Remember me disabled (blank rememberedName)
        assertTrue(
            sp.edit()
                .clear()
                .putString("grid", Grid.AGNI.key)
                .putBoolean("remember", false)
                .putString("name", "")
                .putBoolean("rlva_enabled", true)
                .putString("rlva_owner_verification_mode", RlvaOwnerVerificationMode.TRUSTED_OWNERS.name)
                .putString(legacyGridOwnersKey, legacyOwner.toString())
                .putString("presence_away_message", "Upgrading away")
                .putInt("presence_auto_away_timeout_seconds", 720)
                .putBoolean("presence_sync_android_dnd_to_busy", true)
                .putBoolean("keyword_alerts_enabled", true)
                .putString("keyword_alerts_list", "upgrade_kw")
                .putBoolean(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED, true)
                .putString(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML, legacyAutoReplaceXml)
                .commit(),
        )

        val coldPrefs = Prefs(
            sp = sp,
            blobStore = FileBackedPrefsBlobStore(blobDir),
        )
        val coldHost = ViewerHost(app, coldPrefs)
        try {
            // Cold startup ran ViewerHost construction & startup collectors under the synthetic scope.
            assertTrue(isSyntheticAccountScope(coldHost.activeAccountKey()))
            assertTrue(coldHost.rlvaEnabled.value)
            assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, coldHost.rlvaOwnerVerificationMode.value)
            assertEquals(setOf(legacyOwner), coldHost.rlvaTrustedOwners.value)

            // Even an explicit pre-login reload under blank rememberedName must not delete legacy keys.
            coldHost.reloadAccountScopedPreferencesFromStore()
            assertTrue(sp.contains("rlva_enabled"))
            assertTrue(sp.contains("rlva_owner_verification_mode"))
            assertTrue(sp.contains(legacyGridOwnersKey))
            assertTrue(sp.contains("presence_away_message"))
            assertTrue(sp.contains("presence_auto_away_timeout_seconds"))
            assertTrue(sp.contains("presence_sync_android_dnd_to_busy"))
            assertTrue(sp.contains("keyword_alerts_enabled"))
            assertTrue(sp.contains("keyword_alerts_list"))
            assertTrue(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED))
            assertTrue(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))

            // Simulate login resolving the real account while Remember me stays disabled (rememberedName == "").
            setConnectedSessionAccount(coldHost, Grid.AGNI.key, "Upgrading Resident")
            assertEquals("", coldHost.prefs.rememberedName)
            assertFalse(isSyntheticAccountScope(coldHost.activeAccountKey()))

            coldHost.reloadAccountScopedPreferencesFromStore()

            // Legacy RLVa and social settings are restored into the authenticated account scope.
            assertTrue(coldHost.rlvaEnabled.value)
            assertTrue(coldHost.session.rlva.enabled)
            assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, coldHost.rlvaOwnerVerificationMode.value)
            assertEquals(setOf(legacyOwner), coldHost.rlvaTrustedOwners.value)
            assertEquals("Upgrading away", coldHost.session.presenceConfig.value.awayMessage)
            assertEquals(720, coldHost.session.presenceConfig.value.autoAwayTimeoutSeconds)
            assertTrue(coldHost.syncAndroidDndToBusy.value)
            assertTrue(coldHost.keywordAlertConfig.value.enabled)
            assertEquals("upgrade_kw", coldHost.keywordAlertConfig.value.rawKeywords)
            assertTrue(coldHost.chatAutoReplaceEnabled.value)
            assertEquals("UpgradeList", coldHost.chatAutoReplaceLists.value.single().name)

            // Legacy keys are removed once claimed by the real account.
            assertFalse(sp.contains("rlva_enabled"))
            assertFalse(sp.contains("rlva_owner_verification_mode"))
            assertFalse(sp.contains(legacyGridOwnersKey))
            assertFalse(sp.contains("presence_away_message"))
            assertFalse(sp.contains("presence_auto_away_timeout_seconds"))
            assertFalse(sp.contains("presence_sync_android_dnd_to_busy"))
            assertFalse(sp.contains("keyword_alerts_enabled"))
            assertFalse(sp.contains("keyword_alerts_list"))
            assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED))
            assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))

            // A second alt logging in afterward starts with safe defaults (RLVa OFF).
            setConnectedSessionAccount(coldHost, Grid.AGNI.key, "Fresh Alt")
            coldHost.reloadAccountScopedPreferencesFromStore()

            assertFalse(coldHost.rlvaEnabled.value)
            assertFalse(coldHost.session.rlva.enabled)
            assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, coldHost.rlvaOwnerVerificationMode.value)
            assertTrue(coldHost.rlvaTrustedOwners.value.isEmpty())
            assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, coldHost.session.presenceConfig.value.awayMessage)
            assertFalse(coldHost.keywordAlertConfig.value.enabled)
            assertFalse(coldHost.chatAutoReplaceEnabled.value)
            assertEquals(DefaultAutoReplaceLists.defaults(), coldHost.chatAutoReplaceLists.value)
        } finally {
            coldHost.close()
            val _ = blobDir.deleteRecursively()
        }
    }

    @Test
    fun logoutResetsKeywordAlertsAndAutoReplaceFlowsToDefaults() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val spName = "logout_keyword_autoreplace_${UUID.randomUUID()}"
        val sp = app.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val blobDir = File(app.cacheDir, spName)
        assertTrue(sp.edit().clear().commit())
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(blobDir))
        val host = ViewerHost(app, prefs)
        try {
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Luna Vance"
            host.reloadAccountScopedPreferencesFromStore()

            host.setKeywordAlertsEnabled(true)
            host.setKeywordAlertsList("auction, gala")
            host.setKeywordAlertsNegativeList("spam")
            host.setKeywordAlertsHighlightStyle(KeywordHighlightStyle.TERTIARY)
            host.setChatAutoReplaceEnabled(true)
            host.setChatAutoReplaceLists(
                listOf(AutoReplaceList(name = "Luna", entries = mapOf("omw" to "on my way"))),
            )

            host.logout()

            assertEquals(KeywordAlertConfig(), host.keywordAlertConfig.value)
            assertFalse(host.chatAutoReplaceEnabled.value)
            assertEquals(DefaultAutoReplaceLists.defaults(), host.chatAutoReplaceLists.value)
        } finally {
            host.logoutJob?.cancel()
            host.close()
            val _ = blobDir.deleteRecursively()
        }
    }

    @Test
    fun disconnectedGridSwitchReloadsKeywordAlertsAndAutoReplaceAndIsolatesEdits() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val spName = "grid_switch_keyword_autoreplace_${UUID.randomUUID()}"
        val sp = app.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val blobDir = File(app.cacheDir, spName)
        assertTrue(sp.edit().clear().commit())
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(blobDir))
        val host = ViewerHost(app, prefs)
        try {
            host.prefs.rememberedName = "Luna Vance"
            runSuspendDrainingMainLooper { host.activateGrid(Grid.AGNI.key) }

            val agniScope = host.activeAccountKey()
            val agniLists = listOf(AutoReplaceList(name = "AgniList", entries = mapOf("omw" to "on my way")))
            host.setKeywordAlertsEnabled(true)
            host.setKeywordAlertsList("agni_alert")
            host.setKeywordAlertsNegativeList("agni_ignore")
            host.setChatAutoReplaceEnabled(true)
            host.setChatAutoReplaceLists(agniLists)

            // Disconnected grid switch to Aditi must clear stale Agni values and load Aditi defaults.
            runSuspendDrainingMainLooper { host.activateGrid(Grid.ADITI.key) }
            val aditiScope = host.activeAccountKey()
            assertEquals(KeywordAlertConfig(), host.keywordAlertConfig.value)
            assertFalse(host.chatAutoReplaceEnabled.value)
            assertEquals(DefaultAutoReplaceLists.defaults(), host.chatAutoReplaceLists.value)

            // Editing auto-replace and keyword alerts on Aditi must not copy or overwrite Agni's lists.
            assertTrue(host.addAutoReplaceList("AditiList"))
            host.setChatAutoReplaceEnabled(true)
            host.setKeywordAlertsEnabled(true)
            host.setKeywordAlertsList("aditi_alert")

            val persistedAditiLists = prefs.loadChatAutoReplaceLists(aditiScope)
            assertTrue(persistedAditiLists.any { it.name == "AditiList" })
            assertFalse(persistedAditiLists.any { it.name == "AgniList" })
            assertEquals(agniLists, prefs.loadChatAutoReplaceLists(agniScope))

            // Switching back to Agni via selectActiveGrid reloads Agni's stored settings and survives cache switch.
            host.selectActiveGrid(Grid.AGNI.key)
            runSuspendDrainingMainLooper { host.awaitGridCacheIdle() }
            assertTrue(host.keywordAlertConfig.value.enabled)
            assertEquals("agni_alert", host.keywordAlertConfig.value.rawKeywords)
            assertEquals("agni_ignore", host.keywordAlertConfig.value.rawNegativeKeywords)
            assertTrue(host.chatAutoReplaceEnabled.value)
            assertEquals(agniLists, host.chatAutoReplaceLists.value)

            // Switching back to Aditi via activateGrid restores Aditi's stored settings.
            runSuspendDrainingMainLooper { host.activateGrid(Grid.ADITI.key) }
            assertTrue(host.keywordAlertConfig.value.enabled)
            assertEquals("aditi_alert", host.keywordAlertConfig.value.rawKeywords)
            assertTrue(host.chatAutoReplaceEnabled.value)
            assertEquals(persistedAditiLists, host.chatAutoReplaceLists.value)
        } finally {
            host.close()
            val _ = blobDir.deleteRecursively()
        }
    }

    @Test
    fun removingActiveSavedAccountClearsInMemoryKeywordAlertsAndAutoReplaceImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val spName = "remove_account_keyword_autoreplace_${UUID.randomUUID()}"
        val sp = app.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val blobDir = File(app.cacheDir, spName)
        assertTrue(sp.edit().clear().commit())
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(blobDir))
        val host = ViewerHost(app, prefs)
        try {
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Luna Vance"
            host.reloadAccountScopedPreferencesFromStore()

            val activeProfile = requireNotNull(host.saveAccountProfile(Grid.AGNI, "Luna Vance"))
            val inactiveProfile = requireNotNull(host.saveAccountProfile(Grid.ADITI, "Alt Tester"))
            val activeScope = host.activeAccountKey()

            val lunaLists = listOf(AutoReplaceList(name = "Luna", entries = mapOf("brb" to "be right back")))
            host.setKeywordAlertsEnabled(true)
            host.setKeywordAlertsList("auction")
            host.setChatAutoReplaceEnabled(true)
            host.setChatAutoReplaceLists(lunaLists)

            // Removing an inactive saved account must leave the active account's in-memory flows untouched.
            host.removeSavedAccount(inactiveProfile)
            assertTrue(host.keywordAlertConfig.value.enabled)
            assertEquals("auction", host.keywordAlertConfig.value.rawKeywords)
            assertTrue(host.chatAutoReplaceEnabled.value)
            assertEquals(lunaLists, host.chatAutoReplaceLists.value)

            // Removing the active saved account must purge disk prefs and immediately reset in-memory flows.
            host.removeSavedAccount(activeProfile)
            assertEquals(KeywordAlertConfig(), host.keywordAlertConfig.value)
            assertFalse(host.chatAutoReplaceEnabled.value)
            assertEquals(DefaultAutoReplaceLists.defaults(), host.chatAutoReplaceLists.value)
            assertEquals(KeywordAlertConfig(), prefs.loadKeywordAlertConfig(activeScope))
            assertFalse(prefs.chatAutoReplaceEnabledForAccount(activeScope))
            assertEquals(DefaultAutoReplaceLists.defaults(), prefs.loadChatAutoReplaceLists(activeScope))

            runSuspendDrainingMainLooper { host.awaitGridCacheIdle() }
        } finally {
            host.close()
            val _ = blobDir.deleteRecursively()
        }
    }

    private fun runSuspendDrainingMainLooper(block: suspend () -> Unit) {
        val completed = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val ioScope = liveIoTestScope()
        try {
            val _ = ioScope.launch {
                try {
                    block()
                } catch (t: Throwable) {
                    failure.set(t)
                } finally {
                    completed.set(true)
                }
            }
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                completed.get()
            }
            failure.get()?.let { throw it }
        } finally {
            ioScope.cancel()
        }
    }

    private fun setConnectedSessionAccount(
        host: ViewerHost,
        gridKey: String,
        residentName: String,
    ) {
        val gridField = ViewerHost::class.java.getDeclaredField("activeSessionGridKey")
        gridField.isAccessible = true
        gridField.set(host, gridKey)

        val residentField = ViewerHost::class.java.getDeclaredField("activeSessionResidentName")
        residentField.isAccessible = true
        residentField.set(host, residentName)

        val stateField = host.session.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED
    }
}

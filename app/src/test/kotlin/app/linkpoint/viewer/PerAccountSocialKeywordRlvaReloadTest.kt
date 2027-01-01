package app.linkpoint.viewer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.DefaultAutoReplaceLists
import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.KeywordAlertsSettingsPanel
import app.linkpoint.viewer.ui.PresenceSettingsDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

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

        assertFalse(host.keywordAlertConfig.value.enabled)
        assertEquals("", host.keywordAlertConfig.value.rawKeywords)
    }
}

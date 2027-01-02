package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.CompanionAltState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port")
class PerAccountIdentityUiComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chatComposerShowsSendingAsBadgeOnlyWhenMultipleAccountsOrAltsConfigured() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Maya Linden"

        val mainAccount = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Maya Linden",
            accentColorKey = AccountAccentColor.CYAN.key,
            roleBadge = "Main",
        )
        val storeAlt = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Storebot Resident",
            accentColorKey = AccountAccentColor.AMBER.key,
            roleBadge = "Store",
        )

        host.savedAccounts.value = listOf(mainAccount)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                Composer(
                    host = host,
                    text = "",
                    onText = {},
                    hint = "Say something...",
                    dictationKey = ChatDraftKey.Local,
                    isLocalChat = true,
                    onSend = {},
                )
            }
        }

        // Single-account mode keeps the badge hidden.
        composeRule.waitForIdle()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("chat_composer_sending_as_badge").fetchSemanticsNodes().size,
        )

        // Adding a second saved account surfaces the "Sending as" badge.
        host.savedAccounts.value = listOf(mainAccount, storeAlt)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_composer_sending_as_badge")
            .assertIsDisplayed()
            .assertTextContains("Maya Linden", substring = true)
            .assertTextContains("Main", substring = true)
    }

    @Test
    fun paymentPayingFromIdentityBannerShowsActiveAvatarNameAndRoleBadge() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                PaymentPayingFromIdentityBanner(
                    accountName = "Storebot Resident",
                    accent = AccountAccentColor.AMBER,
                    roleBadge = "Store",
                )
            }
        }

        composeRule.onNodeWithTag("payment_paying_from_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("payment_paying_from_name")
            .assertIsDisplayed()
            .assertTextContains("Storebot Resident", substring = true)
        composeRule.onNodeWithTag("payment_paying_from_role_badge")
            .assertIsDisplayed()
            .assertTextContains("Store", substring = true)
    }

    @Test
    fun altMonitorSheetRendersCompanionRoleBadgesFromSavedAccounts() {
        val storeProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Storebot Resident",
            accentColorKey = AccountAccentColor.AMBER.key,
            roleBadge = "Store",
        )
        val rpProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Kai Builder",
            accentColorKey = AccountAccentColor.VIOLET.key,
            roleBadge = "RP",
        )
        val alts = listOf(
            CompanionAltState(
                accountScope = storeProfile.normalizedIdentity(),
                profile = storeProfile,
                gridLabel = storeProfile.gridLabel,
                connectionState = ConnectionState.CONNECTED,
                unreadCount = 2,
                items = emptyList(),
            ),
            CompanionAltState(
                accountScope = rpProfile.normalizedIdentity(),
                profile = rpProfile,
                gridLabel = rpProfile.gridLabel,
                connectionState = ConnectionState.CONNECTED,
                unreadCount = 0,
                items = emptyList(),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                AltMonitorSheetContent(
                    alts = alts,
                    savedAccounts = listOf(storeProfile, rpProfile),
                    selectedAccountScope = storeProfile.normalizedIdentity(),
                    onSelectAlt = {},
                    onManageAlts = {},
                    onClose = {},
                    onPromoteTo3d = {},
                    onDisconnect = {},
                    onAcceptOffer = { _, _ -> true },
                    onDeclineOffer = { _, _ -> true },
                    onSelectReplyPeer = { _, _, _ -> },
                    onSendReply = { _, _, _, _ -> true },
                )
            }
        }

        composeRule.onNodeWithTag("alt_monitor_role_badge_${storeProfile.normalizedIdentity()}")
            .assertIsDisplayed()
            .assertTextContains("Store", substring = true)
        composeRule.onNodeWithTag("alt_monitor_role_badge_${rpProfile.normalizedIdentity()}")
            .assertIsDisplayed()
            .assertTextContains("RP", substring = true)
    }

    @Test
    fun savedAccountRowInlineIdentityEditorUpdatesAccentAndDistinctGroup() {
        val profile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Maya Linden",
            accentColorKey = AccountAccentColor.CYAN.key,
            roleBadge = "Main",
            useDistinctNotificationGroup = true,
        )
        var lastAccent: String? = profile.accentColorKey
        var lastDistinctGroup: Boolean = profile.useDistinctNotificationGroup
        var customizeToggled = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                SavedAccountRow(
                    profile = profile,
                    gridLabel = profile.gridLabel,
                    isActive = true,
                    isMonitored = false,
                    monitorDisabled = false,
                    hasSavedPassword = true,
                    cardShape = LocalLinkpointLook.current.cardShape,
                    onMonitor = {},
                    onSwitch = {},
                    onRemove = {},
                    identityEditorExpanded = true,
                    onToggleIdentityEditor = { customizeToggled = true },
                    onUpdateIdentity = { accentKey, _, _, useDistinctGroup ->
                        lastAccent = accentKey
                        lastDistinctGroup = useDistinctGroup
                    },
                    onPickNotificationTone = {},
                )
            }
        }

        val tagSuffix = "${profile.gridKey}_${profile.residentName}"
        composeRule.onNodeWithTag("alt_role_badge_$tagSuffix")
            .assertIsDisplayed()
            .assertTextContains("Main", substring = true)
        composeRule.onNodeWithTag("alt_customize_$tagSuffix").performClick()
        assertTrue(customizeToggled)

        composeRule.onNodeWithTag("alt_accent_${tagSuffix}_${AccountAccentColor.AMBER.key}").performClick()
        assertEquals(AccountAccentColor.AMBER.key, lastAccent)

        composeRule.onNodeWithTag("alt_distinct_group_switch_$tagSuffix").performClick()
        assertFalse(lastDistinctGroup)
    }

    @Test
    fun altAccountSwitcherSurfacesLocalizedNoticeWhenTonePickerThrowsActivityNotFound() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousAccounts = host.savedAccounts.value
        val profile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Alice Resident",
        )
        host.savedAccounts.value = listOf(profile)

        val failingRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ): Unit = throw ActivityNotFoundException("No ringtone picker")
            }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides failingRegistryOwner) {
                        AltAccountSwitcherDialog(
                            host = host,
                            onOpenPresenceSettings = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val listNode = composeRule.onNode(hasScrollAction())
            val customizeTag = "alt_customize_${profile.gridKey}_${profile.residentName}"
            val _ = listNode.performScrollToNode(hasTestTag(customizeTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(customizeTag).assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val tonePickerTag = "alt_tone_picker_${profile.gridKey}_${profile.residentName}"
            val _ = listNode.performScrollToNode(hasTestTag(tonePickerTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tonePickerTag).assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val _ = listNode.performScrollToNode(hasTestTag("alt_switch_biometric_error"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("alt_switch_biometric_error")
                .assertIsDisplayed()
                .assertTextContains(app.getString(FeatureSettingsR.string.account_identity_tone_picker_unavailable))
        } finally {
            host.savedAccounts.value = previousAccounts
        }
    }
}

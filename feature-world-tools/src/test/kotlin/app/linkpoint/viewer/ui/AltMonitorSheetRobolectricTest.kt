package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.CompanionAltState
import app.linkpoint.viewer.CompanionInboxItem
import app.linkpoint.viewer.CompanionStartResult
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port")
class AltMonitorSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleAlts(): List<CompanionAltState> {
        val lunaId = UUID.randomUUID()
        val offerId = UUID.randomUUID()
        val ariaProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Aria.Trader",
            startLocation = "last",
        )
        val kaiProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Kai.Builder",
            startLocation = "last",
        )
        val ariaItems = listOf(
            CompanionInboxItem.Payment(
                notice = PaymentNotice(
                    id = 301L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = UUID.randomUUID(),
                    targetName = "Marcus.Vane",
                    isResident = true,
                    amount = 1500,
                    description = "Purchased Cybernetic Wing Pack",
                    timestampMs = System.currentTimeMillis() - 120_000L,
                ),
            ),
            CompanionInboxItem.InventoryOffer(
                offer = PendingOffer.InventoryOffer(
                    id = offerId,
                    fromName = "Sora.K",
                    text = "Mesh Jacket Demo",
                    fromId = UUID.randomUUID(),
                    assetType = 6,
                ),
                timestampMs = System.currentTimeMillis() - 90_000L,
            ),
            CompanionInboxItem.GroupNoticeItem(
                notice = GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = UUID.randomUUID(),
                    groupName = "SL Builders Guild",
                    senderName = "Mod.Elena",
                    subject = "Region Restart in 10 mins",
                    body = "Save your prims before the rolling restart.",
                    timestampMs = System.currentTimeMillis() - 60_000L,
                ),
            ),
            CompanionInboxItem.InstantMessage(
                id = 42L,
                senderId = lunaId,
                sessionId = lunaId,
                senderName = "Luna.Sterling",
                text = "Hey Aria! Are the new hair packs listed yet?",
                timestampMs = System.currentTimeMillis() - 10_000L,
                isOutgoing = false,
            ),
        )
        return listOf(
            CompanionAltState(
                accountScope = ariaProfile.normalizedIdentity(),
                profile = ariaProfile,
                gridLabel = Grid.AGNI.label,
                connectionState = ConnectionState.CONNECTED,
                unreadCount = 3,
                selectedReplyPeerId = lunaId,
                selectedReplyPeerName = "Luna.Sterling",
                items = ariaItems,
            ),
            CompanionAltState(
                accountScope = kaiProfile.normalizedIdentity(),
                profile = kaiProfile,
                gridLabel = Grid.AGNI.label,
                connectionState = ConnectionState.CONNECTED,
                unreadCount = 1,
                items = emptyList(),
            ),
        )
    }

    @Test
    fun rendersTwoCompanionAltsWithActionBarUnifiedInboxAndComposer() {
        val alts = sampleAlts()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = alts.first().accountScope,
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

        composeRule.onNodeWithText("Alt Monitor").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_manage_alts_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alt_monitor_tab_${alts[0].accountScope}").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_tab_${alts[1].accountScope}").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_promote_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alt_monitor_disconnect_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)

        composeRule.onNodeWithText("Marcus.Vane", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Sora.K", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_composer_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_composer_input").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_composer_send")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun switchingAltTabsAndTriggeringActionsInvokesCallbacks() {
        val alts = sampleAlts()
        val offerItem = alts[0].items.filterIsInstance<CompanionInboxItem.InventoryOffer>().first()
        var selectedScope: String? = null
        var promotedProfile: SavedAccountProfile? = null
        var disconnectedScope: String? = null
        var acceptedOffer: Pair<String, UUID>? = null
        var sentReply: Triple<String, UUID, String>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = alts.first().accountScope,
                    onSelectAlt = { selectedScope = it },
                    onManageAlts = {},
                    onClose = {},
                    onPromoteTo3d = { promotedProfile = it },
                    onDisconnect = { disconnectedScope = it },
                    onAcceptOffer = { scope, offerId ->
                        acceptedOffer = scope to offerId
                        true
                    },
                    onDeclineOffer = { _, _ -> true },
                    onSelectReplyPeer = { _, _, _ -> },
                    onSendReply = { scope, peerId, text, _ ->
                        sentReply = Triple(scope, peerId, text)
                        true
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("alt_monitor_tab_${alts[1].accountScope}").performClick()
        assertEquals(alts[1].accountScope, selectedScope)

        val _ = composeRule.onNodeWithTag("alt_monitor_offer_accept_${offerItem.offer.id}").performClick()
        assertEquals(alts[0].accountScope to offerItem.offer.id, acceptedOffer)

        val _ = composeRule.onNodeWithTag("alt_monitor_promote_button").performClick()
        assertEquals(alts[0].profile, promotedProfile)

        // Disconnect opens confirmation dialog instead of logging out immediately
        val _ = composeRule.onNodeWithTag("alt_monitor_disconnect_button").performClick()
        assertNull(disconnectedScope)
        composeRule.onNodeWithTag("alt_monitor_disconnect_confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_disconnect_cancel").assertIsDisplayed()

        // Cancel dismisses dialog without disconnecting
        val _ = composeRule.onNodeWithTag("alt_monitor_disconnect_cancel").performClick()
        assertNull(disconnectedScope)
        composeRule.onNodeWithTag("alt_monitor_disconnect_confirm").assertDoesNotExist()

        // Confirm invokes onDisconnect
        val _ = composeRule.onNodeWithTag("alt_monitor_disconnect_button").performClick()
        val _ = composeRule.onNodeWithTag("alt_monitor_disconnect_confirm").performClick()
        assertEquals(alts[0].accountScope, disconnectedScope)

        composeRule.onNodeWithTag("alt_monitor_composer_input").performTextInput("Yes, listed now!")
        val _ = composeRule.onNodeWithTag("alt_monitor_composer_send").performClick()
        assertEquals(
            Triple(alts[0].accountScope, alts[0].selectedReplyPeerId!!, "Yes, listed now!"),
            sentReply,
        )
    }

    @Test
    fun failedOfferActionsAndInlineReplySurfaceDismissibleErrorBanner() {
        val alts = sampleAlts()
        val offerItem = alts[0].items.filterIsInstance<CompanionInboxItem.InventoryOffer>().first()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = alts.first().accountScope,
                    onSelectAlt = {},
                    onManageAlts = {},
                    onClose = {},
                    onPromoteTo3d = {},
                    onDisconnect = {},
                    onAcceptOffer = { _, _ -> false },
                    onDeclineOffer = { _, _ -> false },
                    onSelectReplyPeer = { _, _, _ -> },
                    onSendReply = { _, _, _, _ -> false },
                )
            }
        }

        // Failed accept shows assertive inline error banner
        val _ = composeRule.onNodeWithTag("alt_monitor_offer_accept_${offerItem.offer.id}").performClick()
        composeRule.onNodeWithTag("alt_monitor_action_error_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        composeRule.onNodeWithText("Could not accept inventory offer", substring = true).assertIsDisplayed()

        // Dismiss clears banner
        val _ = composeRule.onNodeWithTag("alt_monitor_action_error_dismiss").performClick()
        composeRule.onNodeWithTag("alt_monitor_action_error_banner").assertDoesNotExist()

        // Failed decline shows inline error banner
        val _ = composeRule.onNodeWithTag("alt_monitor_offer_decline_${offerItem.offer.id}").performClick()
        composeRule.onNodeWithTag("alt_monitor_action_error_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Could not decline inventory offer", substring = true).assertIsDisplayed()

        // Failed IM reply shows inline error banner and preserves composer text until edited
        composeRule.onNodeWithTag("alt_monitor_composer_input").performTextInput("Hello?")
        composeRule.onNodeWithTag("alt_monitor_action_error_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("alt_monitor_composer_send").performClick()
        composeRule.onNodeWithTag("alt_monitor_action_error_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Message could not be sent", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Hello?").assertIsDisplayed()
    }

    @Test
    fun disconnectedErrorBannerShowsAssertiveAlertAndRetryAction() {
        val disconnectedAlt = sampleAlts().first().copy(
            connectionState = ConnectionState.DISCONNECTED,
            errorMessage = "Login timed out",
        )
        var retriedProfile: SavedAccountProfile? = null
        var nextReconnectResult: CompanionStartResult = CompanionStartResult.Started(disconnectedAlt.accountScope)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = listOf(disconnectedAlt),
                    selectedAccountScope = disconnectedAlt.accountScope,
                    onSelectAlt = {},
                    onManageAlts = {},
                    onClose = {},
                    onPromoteTo3d = {},
                    onDisconnect = {},
                    onAcceptOffer = { _, _ -> true },
                    onDeclineOffer = { _, _ -> true },
                    onSelectReplyPeer = { _, _, _ -> },
                    onSendReply = { _, _, _, _ -> true },
                    onReconnect = { profile, onResult ->
                        retriedProfile = profile
                        onResult(nextReconnectResult)
                    },
                )
            }
        }

        composeRule.onNodeWithTag("alt_monitor_error_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        composeRule.onNodeWithText("Login timed out").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_monitor_retry_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("alt_monitor_retry_button").performClick()
        assertEquals(disconnectedAlt.profile, retriedProfile)
        composeRule.onNodeWithTag("alt_monitor_action_error_banner").assertDoesNotExist()

        // Missing saved password surfaces clear guidance to Manage Alts
        nextReconnectResult = CompanionStartResult.MissingSavedPassword
        val _ = composeRule.onNodeWithTag("alt_monitor_retry_button").performClick()
        composeRule.onNodeWithTag("alt_monitor_action_error_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Saved password was removed", substring = true).assertIsDisplayed()
    }

    @Test
    fun switchingAltTabsResetsPendingDisconnectConfirmation() {
        val alts = sampleAlts()
        var currentScope by mutableStateOf(alts[0].accountScope)
        var disconnectedScope: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = currentScope,
                    onSelectAlt = { currentScope = it },
                    onManageAlts = {},
                    onClose = {},
                    onPromoteTo3d = {},
                    onDisconnect = { disconnectedScope = it },
                    onAcceptOffer = { _, _ -> true },
                    onDeclineOffer = { _, _ -> true },
                    onSelectReplyPeer = { _, _, _ -> },
                    onSendReply = { _, _, _, _ -> true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("alt_monitor_disconnect_button").performClick()
        composeRule.onNodeWithTag("alt_monitor_disconnect_confirm").assertIsDisplayed()

        // Switch active alt tab programmatically; confirmation dialog must reset
        composeRule.runOnIdle {
            currentScope = alts[1].accountScope
        }
        composeRule.onNodeWithTag("alt_monitor_disconnect_confirm").assertDoesNotExist()
        assertNull(disconnectedScope)
    }

    @Test
    fun rendersEmptyStateWhenNoCompanionsActive() {
        var manageClicked = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = emptyList(),
                    selectedAccountScope = null,
                    onSelectAlt = {},
                    onManageAlts = { manageClicked = true },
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

        composeRule.onNodeWithTag("alt_monitor_empty_alts").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("alt_monitor_manage_alts_button").performClick()
        assertTrue(manageClicked)
    }

    @Test
    fun replyComposerExposesAccessibilityLabelWithAndWithoutReplyPeer() {
        val alts = sampleAlts()
        var selectedScope by mutableStateOf(alts[0].accountScope)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = selectedScope,
                    onSelectAlt = { selectedScope = it },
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

        val expectedWithPeer = "Reply as ${LocaleFormatters.isolateBidi("Aria.Trader")}…"
        val beforeNode = composeRule.onNodeWithTag("alt_monitor_composer_input").fetchSemanticsNode()
        assertEquals(
            listOf(expectedWithPeer),
            beforeNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        composeRule.onNodeWithTag("alt_monitor_composer_input").performTextInput("On my way")
        composeRule.waitForIdle()

        val afterNode = composeRule.onNodeWithTag("alt_monitor_composer_input").fetchSemanticsNode()
        assertEquals(
            listOf(expectedWithPeer),
            afterNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val _ = composeRule.onNodeWithTag("alt_monitor_tab_${alts[1].accountScope}").performClick()
        composeRule.waitForIdle()

        val expectedWithoutPeer = "Tap an IM to reply as ${LocaleFormatters.isolateBidi("Kai.Builder")}"
        val noPeerNode = composeRule.onNodeWithTag("alt_monitor_composer_input").fetchSemanticsNode()
        assertEquals(
            listOf(expectedWithoutPeer),
            noPeerNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun swissGridAltMonitorTabStripRendersHairlineTabsAndSwitchesSelection() {
        val alts = sampleAlts()
        var selectedScope by mutableStateOf(alts[0].accountScope)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
            ) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = selectedScope,
                    onSelectAlt = { selectedScope = it },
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
        composeRule.waitForIdle()

        val firstTab = composeRule.onNodeWithTag("alt_monitor_tab_${alts[0].accountScope}")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Tab, firstTab.config.getOrNull(SemanticsProperties.Role))

        val secondTab = composeRule.onNodeWithTag("alt_monitor_tab_${alts[1].accountScope}")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Tab, secondTab.config.getOrNull(SemanticsProperties.Role))

        composeRule.onNodeWithText("Aria.Trader").assertIsDisplayed()
        composeRule.onNodeWithText("Kai.Builder").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("alt_monitor_tab_${alts[1].accountScope}").performClick()
        composeRule.waitForIdle()
        assertEquals(alts[1].accountScope, selectedScope)
        val _ = composeRule.onNodeWithTag("alt_monitor_tab_${alts[1].accountScope}").assertIsSelected()
        val _ = composeRule.onNodeWithTag("alt_monitor_tab_${alts[0].accountScope}").assertIsNotSelected()
    }
}

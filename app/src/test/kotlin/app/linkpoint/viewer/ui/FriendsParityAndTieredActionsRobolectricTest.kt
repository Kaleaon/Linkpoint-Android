package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class FriendsParityAndTieredActionsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun peopleHubBadgesFriendsTabWithPendingFriendOfferCountOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val friendOffer1 = PendingOffer.Friend(
            id = UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111"),
            fromName = "Elena Vance",
            text = "Would you like to be friends?",
        )
        val friendOffer2 = PendingOffer.Friend(
            id = UUID.fromString("aaaaaaaa-2222-2222-2222-222222222222"),
            fromName = "Marcus Sterling",
            text = "Adding you!",
        )
        val lureOffer = PendingOffer.Lure(
            id = UUID.fromString("bbbbbbbb-1111-1111-1111-111111111111"),
            fromName = "Maya Lin",
            text = "Join me at the plaza",
        )
        setSessionFlow(app.host.session, "_offers", listOf(friendOffer1, friendOffer2, lureOffer))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    PeopleHubScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("people_tab_friends_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionEquals("2 unread")

        setSessionFlow(app.host.session, "_offers", emptyList<PendingOffer>())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("people_tab_friends_badge", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun pendingFriendRequestsBannerRendersOffersAndGuardsDisconnectedState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val offerId = UUID.fromString("cccccccc-1111-1111-1111-111111111111")
        val offer = PendingOffer.Friend(
            id = offerId,
            fromName = "Elena Vance",
            text = "Let's explore together!",
        )
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(app.host.session, "_offers", listOf(offer))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("friends_pending_requests_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("friends_pending_request_$offerId").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Elena Vance").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Let's explore together!").assertIsDisplayed()

        val acceptNode = composeRule.onNodeWithTag("friends_pending_accept_$offerId")
        val declineNode = composeRule.onNodeWithTag("friends_pending_decline_$offerId")
        val _ = acceptNode.assertIsDisplayed().assertIsNotEnabled()
        val _ = declineNode.assertIsDisplayed().assertIsNotEnabled()
        assertTrue("Accept button height must be >= 48.dp", acceptNode.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue("Decline button height must be >= 48.dp", declineNode.getUnclippedBoundsInRoot().height >= 48.dp)

        // When connected, Accept and Decline become enabled.
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        val _ = acceptNode.assertIsEnabled()
        val _ = declineNode.assertIsEnabled()
    }

    @Test
    fun headerShowsOnlineSummaryAndAddFriendNavigatesToPeopleSearch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val aliceId = UUID.fromString("11111111-aaaa-1111-1111-111111111111")
        val bobId = UUID.fromString("22222222-bbbb-2222-2222-222222222222")
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(id = aliceId, name = "Alice Resident", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = bobId, name = "Bob Builder", online = false, rightsGiven = 0, rightsHas = 0),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("friends_online_summary")
            .assertIsDisplayed()
            .assertTextContains("1 online", substring = true)
            .assertTextContains("2 total contacts", substring = true)

        val addFriendButton = composeRule.onNodeWithTag("friends_add_friend_button")
        val _ = addFriendButton.assertIsDisplayed()
        assertTrue(
            "Add Friend button height must be >= 48.dp",
            addFriendButton.getUnclippedBoundsInRoot().height >= 48.dp,
        )

        val _ = addFriendButton.performClick()
        composeRule.waitForIdle()

        assertEquals(
            "people",
            app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SEARCH],
        )
        assertEquals("MORE", app.host.pendingTabNavigation.value?.second)
        assertEquals("GRID_SEARCH", app.host.pendingMoreNavigation.value?.second)
    }

    @Test
    fun friendRowExposesInlinePermissionsQuickActionsAndHidesThemInConferenceMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val aliceId = UUID.fromString("33333333-aaaa-3333-3333-333333333333")
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = 0,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val quickIm = composeRule.onNodeWithTag("friend_row_im_$aliceId")
        val _ = quickIm.assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("friend_row_perm_online_$aliceId").assertDoesNotExist()
        composeRule.onNodeWithTag("friend_row_offer_tp_$aliceId").assertDoesNotExist()

        val disclosureToggle = composeRule.onNodeWithTag("friend_row_disclosure_toggle_$aliceId")
        assertTrue(
            "Disclosure toggle height must be >= 48.dp",
            disclosureToggle.getUnclippedBoundsInRoot().height >= 48.dp,
        )
        val _ = disclosureToggle.performClick()
        composeRule.waitForIdle()

        val onlineToggle = composeRule.onNodeWithTag("friend_row_perm_online_$aliceId")
        val mapToggle = composeRule.onNodeWithTag("friend_row_perm_map_$aliceId")
        val modifyToggle = composeRule.onNodeWithTag("friend_row_perm_modify_$aliceId")
        val quickOfferTp = composeRule.onNodeWithTag("friend_row_offer_tp_$aliceId")

        val _ = onlineToggle.assertIsDisplayed().assertIsOn().assertIsNotEnabled()
        val _ = mapToggle.assertIsDisplayed().assertIsOff().assertIsNotEnabled()
        val _ = modifyToggle.assertIsDisplayed().assertIsOff().assertIsNotEnabled()
        val _ = quickOfferTp.assertIsDisplayed().assertIsNotEnabled()
        val _ = quickIm.assertIsDisplayed().assertIsEnabled()

        assertTrue("ONLINE chip height must be >= 48.dp", onlineToggle.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue("MAP chip height must be >= 48.dp", mapToggle.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue("EDIT chip height must be >= 48.dp", modifyToggle.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue("Message chip height must be >= 48.dp", quickIm.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue("Offer TP chip height must be >= 48.dp", quickOfferTp.getUnclippedBoundsInRoot().height >= 48.dp)

        // Quick Message opens IM target immediately without opening detail sheet.
        val _ = quickIm.performClick()
        composeRule.waitForIdle()
        assertEquals(aliceId to "Alice Resident", app.host.imTarget.value)
        composeRule.onNodeWithTag("friend_detail_sheet").assertDoesNotExist()

        // Connected state enables permission toggles and Offer Teleport.
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        val _ = onlineToggle.assertIsEnabled()
        val _ = mapToggle.assertIsEnabled()
        val _ = modifyToggle.assertIsEnabled()
        val _ = quickOfferTp.assertIsEnabled()

        // Conference selection mode hides inline row controls.
        val _ = composeRule.onNodeWithTag("friends_conference_select_toggle").performClick()
        composeRule.waitForIdle()
        onlineToggle.assertDoesNotExist()
        mapToggle.assertDoesNotExist()
        modifyToggle.assertDoesNotExist()
        quickIm.assertDoesNotExist()
        quickOfferTp.assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun friendDetailSheetGroupsActionsIntoSocialUtilitiesAndModerationWithDivider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val aliceId = UUID.fromString("44444444-aaaa-4444-4444-444444444444")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.MAP,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(800.dp).height(1100.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("friend_row_$aliceId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("friend_detail_sheet").assertIsDisplayed()

        val socialBounds = composeRule.onNodeWithTag("friend_detail_section_social").getUnclippedBoundsInRoot()
        val utilitiesBounds = composeRule.onNodeWithTag("friend_detail_section_utilities").getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("friend_detail_moderation_divider").getUnclippedBoundsInRoot()
        val moderationBounds = composeRule.onNodeWithTag("friend_detail_section_moderation").getUnclippedBoundsInRoot()

        assertTrue("Social section must precede Utilities", socialBounds.bottom <= utilitiesBounds.top)
        assertTrue("Utilities section must precede moderation divider", utilitiesBounds.bottom <= dividerBounds.top)
        assertTrue("Moderation divider must precede Moderation section", dividerBounds.bottom <= moderationBounds.top)

        // Social actions are visible by default; secondary accordions start collapsed.
        val socialTags = listOf(
            "friend_im_$aliceId",
            "friend_offer_tp_$aliceId",
            "friend_request_tp_$aliceId",
            "friend_locate_map_$aliceId",
        )
        socialTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag("friend_pay_$aliceId").assertDoesNotExist()
        composeRule.onNodeWithTag("friend_remove_$aliceId").assertDoesNotExist()
        composeRule.onNodeWithTag("friend_right_online_$aliceId").assertDoesNotExist()

        // Expand Utilities, Moderation, and Permissions accordions.
        val _ = composeRule.onNodeWithTag("friend_detail_utilities_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_detail_moderation_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_detail_permissions_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        // All existing action and permission test tags remain intact once expanded.
        val expectedExpandedTags = listOf(
            "friend_pay_$aliceId",
            "friend_share_$aliceId",
            "friend_profile_$aliceId",
            "friend_save_contact_$aliceId",
            "friend_block_$aliceId",
            "friend_report_abuse_$aliceId",
            "friend_remove_$aliceId",
            "friend_right_online_$aliceId",
            "friend_right_map_$aliceId",
            "friend_right_modify_$aliceId",
        )
        expectedExpandedTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }

        // Remove Friend still opens RemoveFriendConfirmationDialog.
        val _ = composeRule.onNodeWithTag("friend_remove_$aliceId").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_remove_confirm_dialog").assertIsDisplayed()
    }

    @Test
    fun friendsConferenceSelectionDisablesOfflineAndSurfacesNullAndDisconnectErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("00000000-aaaa-5555-5555-555555555555")
        val aliceId = UUID.fromString("55555555-aaaa-5555-5555-555555555555")
        val bobId = UUID.fromString("66666666-bbbb-6666-6666-666666666666")
        setSessionSelfId(app.host.session, selfId)
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(id = aliceId, name = "Alice Resident", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = bobId, name = "Bob Builder", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        // Enter conference selection mode and select 2 friends while disconnected -> Start stays disabled.
        val _ = composeRule.onNodeWithTag("friends_conference_select_toggle").performClick()
        val _ = composeRule.onNodeWithTag("friend_row_$aliceId").performClick()
        val _ = composeRule.onNodeWithTag("friend_row_$bobId").performClick()
        composeRule.waitForIdle()

        val startButton = composeRule.onNodeWithTag("friends_conference_start_btn")
        val _ = startButton.assertIsDisplayed().assertIsNotEnabled()

        // Connect and enable RLVa @sendim=n so startConferenceSession returns null.
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@sendim=n")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()

        val _ = startButton.assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val feedbackBanner = composeRule.onNodeWithTag("friends_conference_feedback_banner")
        val _ = feedbackBanner
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Unable to start conference right now.")))

        // Cancel clears the selection bar and feedback banner when re-entering selection mode.
        val _ = composeRule
            .onNode(hasText("Cancel") and hasAnyAncestor(hasTestTag("friends_conference_action_bar")))
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friends_conference_select_toggle").performClick()
        composeRule.waitForIdle()
        feedbackBanner.assertDoesNotExist()

        // Disconnect race between enablement and click surfaces reconnecting banner and clears on reconnect.
        val _ = composeRule.onNodeWithTag("friend_row_$aliceId").performClick()
        val _ = composeRule.onNodeWithTag("friend_row_$bobId").performClick()
        composeRule.waitForIdle()

        val staleStartClick = startButton.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        setSessionFlow(app.host.session, "_state", ConnectionState.RECONNECTING)
        composeRule.runOnUiThread { val _ = staleStartClick() }
        composeRule.waitForIdle()

        val _ = feedbackBanner
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Reconnecting to simulator. Please wait until connected.")))

        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        feedbackBanner.assertDoesNotExist()
    }

    @Test
    fun contactSetBatchConferenceSurfacesNullAndDisconnectErrorsAndClearsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("00000000-aaaa-7777-7777-777777777777")
        val aliceId = UUID.fromString("77777777-aaaa-7777-7777-777777777777")
        val bobId = UUID.fromString("88888888-bbbb-8888-8888-888888888888")
        setSessionSelfId(app.host.session, selfId)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(id = aliceId, name = "Alice Resident", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = bobId, name = "Bob Builder", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        app.host.createContactSet(
            name = "Club Staff",
            colorArgb = 0xFF336699L,
            notifyPresence = true,
            sortByOnline = true,
        )
        val setId = app.host.contactSetState.value.sets.first { it.name == "Club Staff" }.id
        app.host.setContactSetMembers(setId, setOf(aliceId, bobId))

        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@sendim=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contact_sets_filter_$setId").performClick()
        composeRule.waitForIdle()

        val conferenceBtn = composeRule.onNodeWithTag("contact_set_batch_conference_btn")
        val feedbackBanner = composeRule.onNodeWithTag("contact_set_batch_feedback_banner")

        // Null conference session ID shows conference start failed banner.
        val _ = conferenceBtn.assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = feedbackBanner
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Unable to start conference right now.")))

        // Disconnect race shows reconnecting banner and auto-clears when connected again.
        val staleConferenceClick = conferenceBtn.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        setSessionFlow(app.host.session, "_state", ConnectionState.RECONNECTING)
        composeRule.runOnUiThread { val _ = staleConferenceClick() }
        composeRule.waitForIdle()

        val _ = feedbackBanner
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Reconnecting to simulator. Please wait until connected.")))

        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        feedbackBanner.assertDoesNotExist()
    }

    @Test
    fun friendListRightsToggleDisconnectRaceShowsInlineBannerAndClearsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val aliceId = UUID.fromString("99999999-aaaa-9999-9999-999999999999")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(id = aliceId, name = "Alice Resident", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("friend_row_disclosure_toggle_$aliceId").performClick()
        composeRule.waitForIdle()
        val mapToggle = composeRule.onNodeWithTag("friend_row_perm_map_$aliceId")
        val _ = mapToggle.assertIsDisplayed().assertIsEnabled()

        val staleToggleClick = mapToggle.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        setSessionFlow(app.host.session, "_state", ConnectionState.RECONNECTING)
        composeRule.runOnUiThread { val _ = staleToggleClick() }
        composeRule.waitForIdle()

        val banner = composeRule.onNodeWithTag("friends_action_feedback_banner")
        val _ = banner
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Reconnecting to simulator. Please wait until connected.")))

        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        banner.assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun friendDetailSheetRightsToggleDisconnectRaceShowsInlineBannerAndClearsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val aliceId = UUID.fromString("12121212-aaaa-1212-1212-121212121212")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(id = aliceId, name = "Alice Resident", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(800.dp).height(1100.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("friend_row_$aliceId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("friend_detail_permissions_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        val detailMapSwitch = composeRule.onNodeWithTag("friend_right_map_$aliceId")
        val _ = detailMapSwitch.performScrollTo().assertIsDisplayed().assertIsEnabled()

        val staleSwitchClick = detailMapSwitch.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        setSessionFlow(app.host.session, "_state", ConnectionState.RECONNECTING)
        composeRule.runOnUiThread { val _ = staleSwitchClick() }
        composeRule.waitForIdle()

        val banner = composeRule.onNodeWithTag("friend_share_feedback_banner")
        val _ = banner
            .performScrollTo()
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Reconnecting to simulator. Please wait until connected.")))

        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        banner.assertDoesNotExist()
    }

    @Test
    fun friendRowDisclosureDisplaysReceivedRightsAcrossBitmasksDisconnectedAndLiveUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val aliceId = UUID.fromString("13131313-aaaa-1313-1313-131313131313")
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(app.host.session, "_offers", emptyList<PendingOffer>())
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = 0,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(440.dp).height(900.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("friend_row_disclosure_toggle_$aliceId").performClick()
        composeRule.waitForIdle()

        // Disconnected: outgoing toggles stay disabled while received badges stay visible.
        val _ = composeRule.onNodeWithTag("friend_row_perm_online_$aliceId").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("friend_row_received_permissions_label_$aliceId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Granted to you")
        val _ = composeRule.onNodeWithTag("friend_row_received_permissions_none_$aliceId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("No permissions granted")

        val onlineBadge = composeRule.onNodeWithTag("friend_row_perm_has_online_$aliceId", useUnmergedTree = true)
        val mapBadge = composeRule.onNodeWithTag("friend_row_perm_has_map_$aliceId", useUnmergedTree = true)
        val modifyBadge = composeRule.onNodeWithTag("friend_row_perm_has_modify_$aliceId", useUnmergedTree = true)

        val _ = onlineBadge.assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "See Online: not granted to you"),
        )
        val _ = mapBadge.assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Map Location: not granted to you"),
        )
        val _ = modifyBadge.assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Modify Objects: not granted to you"),
        )
        assertFalse(
            "Received online badge must be non-interactive",
            SemanticsActions.OnClick in onlineBadge.fetchSemanticsNode().config,
        )
        assertFalse(
            "Received map badge must be non-interactive",
            SemanticsActions.OnClick in mapBadge.fetchSemanticsNode().config,
        )
        assertFalse(
            "Received modify badge must be non-interactive",
            SemanticsActions.OnClick in modifyBadge.fetchSemanticsNode().config,
        )

        // Live update to partial received rights (ONLINE | MAP).
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE or FriendRights.MAP,
                ),
            ),
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("friend_row_received_permissions_none_$aliceId", useUnmergedTree = true).assertDoesNotExist()
        val _ = onlineBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "See Online: granted to you"),
        )
        val _ = mapBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Map Location: granted to you"),
        )
        val _ = modifyBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Modify Objects: not granted to you"),
        )

        // Live update to full received rights (ONLINE | MAP | MODIFY).
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE or FriendRights.MAP or FriendRights.MODIFY,
                ),
            ),
        )
        composeRule.waitForIdle()

        val _ = onlineBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "See Online: granted to you"),
        )
        val _ = mapBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Map Location: granted to you"),
        )
        val _ = modifyBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Modify Objects: granted to you"),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun friendDetailSheetDisplaysReceivedRightsAcrossBitmasksDisconnectedAndLiveUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val aliceId = UUID.fromString("14141414-aaaa-1414-1414-141414141414")
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Maya Linden",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = 0,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(800.dp).height(1100.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("friend_row_$aliceId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("friend_detail_permissions_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("friend_right_online_$aliceId")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("friend_rights_received_$aliceId")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("friend_rights_received_none_$aliceId")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("No permissions granted")

        val onlineBadge = composeRule.onNodeWithTag("friend_right_has_online_$aliceId")
        val mapBadge = composeRule.onNodeWithTag("friend_right_has_map_$aliceId")
        val modifyBadge = composeRule.onNodeWithTag("friend_right_has_modify_$aliceId")

        val _ = onlineBadge.performScrollTo().assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not granted to you"),
        )
        val _ = mapBadge.performScrollTo().assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not granted to you"),
        )
        val _ = modifyBadge.performScrollTo().assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not granted to you"),
        )
        assertFalse(
            "Detail sheet received online badge must be non-interactive",
            SemanticsActions.OnClick in onlineBadge.fetchSemanticsNode().config,
        )

        // Live update to partial received rights (ONLINE | MAP).
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Maya Linden",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE or FriendRights.MAP,
                ),
            ),
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("friend_rights_received_none_$aliceId").assertDoesNotExist()
        val _ = onlineBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Granted to you"),
        )
        val _ = mapBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Granted to you"),
        )
        val _ = modifyBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not granted to you"),
        )

        // Live update to full received rights (ONLINE | MAP | MODIFY).
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = aliceId,
                    name = "Maya Linden",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE or FriendRights.MAP or FriendRights.MODIFY,
                ),
            ),
        )
        composeRule.waitForIdle()

        val _ = onlineBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Granted to you"),
        )
        val _ = mapBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Granted to you"),
        )
        val _ = modifyBadge.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Granted to you"),
        )
    }
}

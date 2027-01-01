package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose & slash-command tests verifying shared RLVa privacy and nearby
 * guards across [PoserDrawer], [WorldAoDrawer] / [DanceSyncInviteNearbyDialog],
 * [ResidentPickerDialog], [AvatarRenderSettingsScreen], and `/tp`, `/follow`, `/lookat`.
 */
@RunWith(RobolectricTestRunner::class)
class RlvaSecondarySurfacesPrivacyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.clearRlvaRestrictions()
        app.host.setRlvaEnabled(false)
        app.host.clearAvatarOverrides()
        app.host.danceDeck.leaveSyncedGroupDance()
        setSessionFlow(app.host.session, "_nearby", emptyList<NearbyAvatar>())
        setSessionFlow(app.host.session, "_friends", emptyList<Friend>())
        setSessionFlow(app.host.session, "_gridSearch", GridSearchState())
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun applyRlvaCommand(app: TestLinkpointApp, objectId: UUID, command: String) {
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(objectId, "RlvaPrivacyCollar", command)
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    @Test
    fun poserDrawerHidesNearbyUnderShowNearbyAndRedactsNamesUnderShowNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val alice = NearbyAvatar(
            id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
            name = "Alice Poser",
            x = 130,
            y = 128,
            z = 25,
            distance = 5.0,
        )

        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_nearby", listOf(alice))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoserDrawer(host = host, onClose = {})
            }
        }
        composeRule.waitForIdle()

        // Unrestricted: both self chip and nearby resident chip with raw name are visible.
        val _ = composeRule.onNodeWithTag("poser_target_self").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_target_${alice.id}")
            .assertIsDisplayed()
            .assertTextContains("Alice Poser")

        // @shownearby=n hides nearby chips while keeping self chip usable.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("poser_target_${alice.id}").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("poser_target_self").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Release @shownearby=y and enforce @shownames=n -> chip returns with redacted name.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@shownearby=y")
            applyRlvaCommand(app, lockObjectId, "@shownames=n")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_target_${alice.id}")
            .assertIsDisplayed()
            .assertTextContains(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME)
        assertEquals(0, composeRule.onAllNodesWithText("Alice Poser", substring = true).fetchSemanticsNodes().size)

        // Master switch off restores raw name.
        composeRule.runOnUiThread {
            host.setRlvaEnabled(false)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_target_${alice.id}")
            .assertIsDisplayed()
            .assertTextContains("Alice Poser")
    }

    @Test
    fun worldAoDanceInviteDialogHidesNearbyUnderShowNearbyAndRedactsNamesUnderShowNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val bob = NearbyAvatar(
            id = UUID.fromString("20000000-0000-4000-8000-000000000002"),
            name = "Bob Dancer",
            x = 131,
            y = 128,
            z = 25,
            distance = 4.0,
        )

        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_nearby", listOf(bob))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldAoDrawer(host = host, onClose = {})
            }
        }
        composeRule.waitForIdle()

        // Switch to Dance Deck, start Synced Group Dance, and open Invite Nearby dialog.
        val _ = composeRule.onNodeWithTag("ao_tab_dance_deck").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ao_dance_sync_accordion_header").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ao_dance_start_sync_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ao_dance_invite_nearby_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ao_dance_invite_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ao_dance_invite_peer_${bob.id}")
            .assertIsDisplayed()
            .assertTextContains("Bob Dancer")

        // @shownames=n redacts invite row name.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@shownames=n")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ao_dance_invite_peer_${bob.id}")
            .assertIsDisplayed()
            .assertTextContains(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME)
        assertEquals(0, composeRule.onAllNodesWithText("Bob Dancer", substring = true).fetchSemanticsNodes().size)

        // @shownearby=n hides nearby invite rows altogether.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("ao_dance_invite_peer_${bob.id}").fetchSemanticsNodes().size)

        // Master switch off restores nearby invite row and raw name.
        composeRule.runOnUiThread {
            host.setRlvaEnabled(false)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ao_dance_invite_peer_${bob.id}")
            .assertIsDisplayed()
            .assertTextContains("Bob Dancer")
    }

    @Test
    fun residentPickerDialogRedactsNamesHidesDistancesAndSkipsDirectoryUnderRlvaLocks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val carolId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val daveId = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val eveId = UUID.fromString("30000000-0000-4000-8000-000000000004")

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = carolId, name = "Carol Friend", online = true, rightsGiven = 0, rightsHas = 0)),
        )
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(NearbyAvatar(id = daveId, name = "Dave Nearby", x = 140, y = 128, z = 25, distance = 12.0)),
        )
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                people = listOf(DirPeopleResult(agentId = eveId, firstName = "Eve", lastName = "Directory", online = true)),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = false,
                    host = host,
                    onDismiss = {},
                    onConfirmShare = { _, _ -> },
                    dialogTitleOverride = "Pick resident",
                )
            }
        }
        composeRule.waitForIdle()

        // Unrestricted: Friends shows Carol Friend, Nearby shows Dave Nearby and 12 m.
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$carolId")
            .assertIsDisplayed()
            .assertTextContains("Carol Friend")
        val _ = composeRule.onNodeWithTag("inventory_share_tab_nearby").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$daveId")
            .assertIsDisplayed()
            .assertTextContains("Dave Nearby")
            .assertTextContains("12 m")

        // @showloc=n hides meter distance on nearby rows while keeping names visible.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@showloc=n")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$daveId")
            .assertIsDisplayed()
            .assertTextContains("Dave Nearby")
            .assertTextContains("—")
        assertEquals(0, composeRule.onAllNodesWithText("12 m", substring = true).fetchSemanticsNodes().size)

        // @shownames=n redacts nearby & friend names and disables directory search/suggestions.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@shownames=n")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$daveId")
            .assertIsDisplayed()
            .assertTextContains(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME)
        assertEquals(0, composeRule.onAllNodesWithText("Dave Nearby", substring = true).fetchSemanticsNodes().size)

        val _ = composeRule.onNodeWithTag("inventory_share_tab_friends").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$carolId")
            .assertIsDisplayed()
            .assertTextContains(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME)
        assertEquals(0, composeRule.onAllNodesWithText("Carol Friend", substring = true).fetchSemanticsNodes().size)

        val _ = composeRule.onNodeWithTag("inventory_share_tab_search").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_share_search_input").performTextInput("Eve")
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("inventory_share_recipient_$eveId").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Eve Directory", substring = true).fetchSemanticsNodes().size)
        assertFalse("searchPeople must not run while @shownames=n is active", host.session.gridSearch.value.searching)

        // Master switch off restores names and distances.
        composeRule.runOnUiThread {
            host.setRlvaEnabled(false)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_share_search_input").performTextClearance()
        val _ = composeRule.onNodeWithTag("inventory_share_tab_nearby").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$daveId")
            .assertIsDisplayed()
            .assertTextContains("Dave Nearby")
            .assertTextContains("12 m")
    }

    @Test
    fun avatarRenderSettingsScreenUsesVisibleNearbyAndRedactsNamesUnderRlvaLocks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val frankId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val graceId = UUID.fromString("40000000-0000-4000-8000-000000000002")

        host.setAvatarOverride(frankId, AvatarRenderOverride.ALWAYS_RENDER, displayName = null)
        host.setAvatarOverride(graceId, AvatarRenderOverride.ALWAYS_JELLYDOLL, displayName = "Grace Override")
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(NearbyAvatar(id = frankId, name = "Frank Nearby", x = 132, y = 128, z = 25, distance = 6.0)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                AvatarRenderSettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$frankId"))
        val _ = composeRule.onNodeWithTag("avatar_render_row_$frankId")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Frank Nearby")))
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$graceId"))
        val _ = composeRule.onNodeWithTag("avatar_render_row_$graceId")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Grace Override")))

        // @shownearby=n prevents nearby-only name resolution for Frank while Grace stays visible.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithText("Frank Nearby", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$graceId"))
        val _ = composeRule.onNodeWithTag("avatar_render_row_$graceId")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Grace Override")))

        // @shownames=n redacts all override row display names.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, lockObjectId, "@shownames=n")
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithText("Grace Override", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$graceId"))
        val _ = composeRule.onNodeWithTag("avatar_render_row_$graceId")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME)))

        // Master switch off restores both names.
        composeRule.runOnUiThread {
            host.setRlvaEnabled(false)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$frankId"))
        val _ = composeRule.onNodeWithTag("avatar_render_row_$frankId")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Frank Nearby")))
    }

    @Test
    fun slashCommandsRejectResidentLookupUnderShowNearbyAndRespectRlvaMasterSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.fromString("50000000-0000-4000-8000-000000000001")
        val heidi = NearbyAvatar(
            id = UUID.fromString("50000000-0000-4000-8000-000000000002"),
            name = "Heidi Target",
            x = 135,
            y = 128,
            z = 25,
            distance = 7.0,
        )

        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_nearby", listOf(heidi))
        host.focusCameraTarget.value = null

        // Enforce @shownearby=n ONLY (canShowNames() remains true).
        applyRlvaCommand(app, lockObjectId, "@shownearby=n")
        assertTrue(host.session.rlva.canShowNames())
        assertFalse(host.session.rlva.canShowNearby())

        val tpResult = dispatchChatOrSlashCommand(host, "/tp2 Heidi")
        assertTrue("Expected RLVa error for /tp2 under @shownearby=n, got $tpResult", tpResult is SlashCommandDispatchResult.Error)
        assertEquals("Resident lookup is restricted by RLVa", (tpResult as SlashCommandDispatchResult.Error).message)

        val followResult = dispatchChatOrSlashCommand(host, "/follow Heidi")
        assertTrue("Expected RLVa error for /follow under @shownearby=n, got $followResult", followResult is SlashCommandDispatchResult.Error)
        assertEquals("Resident lookup is restricted by RLVa", (followResult as SlashCommandDispatchResult.Error).message)

        val lookAtResult = dispatchChatOrSlashCommand(host, "/lookat Heidi")
        assertTrue("Expected RLVa error for /lookat under @shownearby=n, got $lookAtResult", lookAtResult is SlashCommandDispatchResult.Error)
        assertEquals("Resident lookup is restricted by RLVa", (lookAtResult as SlashCommandDispatchResult.Error).message)
        assertNull("Camera target must not update when /lookat is blocked by @shownearby=n", host.focusCameraTarget.value)

        // Master switch off allows /lookat again even though restriction remains stored.
        host.setRlvaEnabled(false)
        val lookAtUnlocked = dispatchChatOrSlashCommand(host, "/lookat Heidi")
        assertTrue("Expected Status for /lookat when RLVa is disabled, got $lookAtUnlocked", lookAtUnlocked is SlashCommandDispatchResult.Status)
        assertEquals("Heidi Target", host.focusCameraTarget.value?.displayName)
    }
}

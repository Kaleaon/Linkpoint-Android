package app.linkpoint.wear

import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.text.BidiFormatter
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearGestureItem
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatMessage
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearLocalChatType
import app.linkpoint.core.wear.WearNearbyAvatar
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitSwitchState
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearQuickRoutineItem
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.GeneratedWearDesignTokens
import app.linkpoint.wear.ui.LocalWearFeedback
import app.linkpoint.wear.ui.WEAR_LAYOUT_PACK_LCARS
import app.linkpoint.wear.ui.WEAR_LAYOUT_PACK_RULE_RAIL
import app.linkpoint.wear.ui.WEAR_LAYOUT_PACK_SWEEP_ALIAS
import app.linkpoint.wear.ui.WearChromeStyle
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearDestination
import app.linkpoint.wear.ui.WearFeedbackCue
import app.linkpoint.wear.ui.WearLayoutPackMode
import app.linkpoint.wear.ui.WearSpacingTokens
import app.linkpoint.wear.ui.WearStatusPalette
import app.linkpoint.wear.ui.buildImReplyRemoteInputIntent
import app.linkpoint.wear.ui.buildLocalChatRemoteInputIntent
import app.linkpoint.wear.ui.extractImReplyText
import app.linkpoint.wear.ui.extractLocalChatText
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WearCompanionScreenComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `round viewport renders connected muted state and requires confirmation before teleport home`() {
        val commands = mutableListOf<WearCommand>()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.ONLINE,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
        composeRule.onNodeWithText("Ahern").assertIsDisplayed()

        // Tap Voice Mute chip
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.VOICE_MUTE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.VOICE_MUTE_CHIP)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<WearCommand>(WearCommand.ToggleVoiceMute), commands)

        // Tap Away chip
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.AWAY_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.AWAY_CHIP)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.SetPresence(PresenceStatus.AWAY), commands.last())

        // Tap Teleport Home -> must NOT send command until explicitly confirmed
        val countBeforeTpTap = commands.size
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.TELEPORT_HOME_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP)
            .performClick()
        assertEquals(countBeforeTpTap, commands.size)
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG).assertIsDisplayed()

        // Cancel dismisses dialog without sending TeleportHome
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_CANCEL).performClick()
        assertEquals(countBeforeTpTap, commands.size)

        // Open confirmation again and confirm -> sends TeleportHome
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.TELEPORT_HOME_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP)
            .performClick()
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_YES).performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.TeleportHome, commands.last())
    }

    @Test
    @Config(qualifiers = "w210dp-h210dp-notround")
    fun `square viewport renders disconnected state and dispatches sync request`() {
        val commands = mutableListOf<WearCommand>()

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(commands.contains(WearCommand.RequestSync))
    }

    @Test
    fun `command tap shows in-flight sending state, failure retry chip, and retries successfully`() {
        val commands = mutableListOf<WearCommand>()
        val firstResult = CompletableDeferred<WearCommandResult>()
        var attempts = 0

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                onCommand = { command ->
                    commands += command
                    attempts++
                    if (attempts == 1) {
                        firstResult.await()
                    } else {
                        WearCommandResult.Sent
                    }
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP).performClick()

        // While deferred is incomplete, sending feedback is shown.
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER).assertIsDisplayed()

        // Complete with NoConnectedPhone -> actionable retry chip is shown.
        val _ = firstResult.complete(WearCommandResult.NoConnectedPhone)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_RETRY_CHIP).assertIsDisplayed()
        composeRule.onNodeWithText("No phone connected").assertIsDisplayed()
        composeRule.onNodeWithText("Tap to retry").assertIsDisplayed()

        // Tapping retry dispatches the same command again and shows Sent feedback.
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_RETRY_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<WearCommand>(WearCommand.RequestSync, WearCommand.RequestSync), commands)
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER).assertIsDisplayed()
        composeRule.onNodeWithText("Sent to phone").assertIsDisplayed()
    }

    @Test
    fun `teleport confirmation dialog survives state restoration`() {
        val restorationTester = StateRestorationTester(composeRule)
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 0,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )

        restorationTester.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.TELEPORT_HOME_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP).performClick()
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG).assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG).assertIsDisplayed()
    }

    @Test
    fun `round viewport navigates to unread IMs and sends canned quick reply`() {
        val commands = mutableListOf<WearCommand>()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 2,
        )
        val unreadIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice Resident",
                    lastMessagePreview = "Meet at the sandbox?",
                    unreadCount = 2,
                    timestampMs = 5_000L,
                ),
            ),
            updatedAtMs = 5_000L,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                unreadIms = unreadIms,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_IM_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_IM_CHIP).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(WearCompanionTestTags.IM_LIST).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1").performClick()
        composeRule.waitForIdle()

        val cannedTag = "${WearCompanionTestTags.IM_CANNED_CHIP_PREFIX}On my way"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(cannedTag))
        composeRule.onNodeWithTag(cannedTag).performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf<WearCommand>(
                WearCommand.SendImReply(
                    peerId = "peer-1",
                    message = "On my way",
                    peerName = "Alice Resident",
                ),
            ),
            commands,
        )

        // Verify RemoteInput intent construction and result extraction.
        val remoteIntent = buildImReplyRemoteInputIntent("Reply to Alice Resident")
        assertEquals("android.support.wearable.input.action.REMOTE_INPUT", remoteIntent.action)
        val resultIntent = Intent()
        val bundle = Bundle().apply { putCharSequence("linkpoint_wear_im_reply", "See you soon") }
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder("linkpoint_wear_im_reply").build()),
            resultIntent,
            bundle,
        )
        assertEquals("See you soon", extractImReplyText(resultIntent))
    }

    @Test
    @Config(qualifiers = "w210dp-h210dp-notround")
    fun `square viewport displays nearby avatar radar sorted by distance and returns to overview`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Morris",
            onlineFriendsCount = 3,
        )
        val radar = WearRadarSnapshot(
            connected = true,
            avatars = listOf(
                WearNearbyAvatar(id = "far", displayName = "Bob Builder", distanceMeters = 42.3),
                WearNearbyAvatar(id = "near", displayName = "Alice Resident", distanceMeters = 4.6),
            ),
            updatedAtMs = 6_000L,
        )

        var backDispatcher: OnBackPressedDispatcher? = null
        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            WearCompanionScreen(
                snapshot = snapshot,
                nearbyRadar = radar,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_RADAR_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_RADAR_CHIP).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(WearCompanionTestTags.RADAR_LIST).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.RADAR_ITEM_PREFIX}near"))
        composeRule.onNodeWithText("Alice Resident").assertIsDisplayed()
        composeRule.onNodeWithText("5 m").assertIsDisplayed()

        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.REGION_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
    }

    @Test
    fun `radar renders hidden distance fallback and distinct rows for redacted avatars`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = null,
            onlineFriendsCount = 0,
        )
        val radar = WearRadarSnapshot(
            connected = true,
            avatars = listOf(
                WearNearbyAvatar(id = "redacted-avatar-1", displayName = "Resident", distanceMeters = null),
                WearNearbyAvatar(id = "redacted-avatar-2", displayName = "Resident", distanceMeters = null),
            ),
            totalCount = 2,
            updatedAtMs = 7_000L,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                nearbyRadar = radar,
                initialDestination = WearDestination.RADAR,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.RADAR_LIST).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.RADAR_ITEM_PREFIX}redacted-avatar-1"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.RADAR_ITEM_PREFIX}redacted-avatar-1").assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.RADAR_ITEM_PREFIX}redacted-avatar-2"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.RADAR_ITEM_PREFIX}redacted-avatar-2").assertIsDisplayed()
        assertEquals(2, composeRule.onAllNodes(hasText("—")).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(hasText(" m", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun `round viewport triggers quick routine and stops running routine`() {
        val commands = mutableListOf<WearCommand>()
        val idleRoutines = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(
                WearQuickRoutineItem(id = "r1", name = "Arrive Home", summary = "2 steps"),
            ),
            runState = WearRoutineRunState.IDLE,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                routines = idleRoutines,
                initialDestination = WearDestination.ROUTINES,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}r1"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}r1")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<WearCommand>(WearCommand.RunQuickRoutine("r1")), commands)
    }

    @Test
    @Config(qualifiers = "w210dp-h210dp-notround")
    fun `square viewport shows running routine stop chip and disables other routines`() {
        val commands = mutableListOf<WearCommand>()
        val runningRoutines = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(
                WearQuickRoutineItem(id = "r1", name = "Arrive Home", summary = "2 steps"),
            ),
            runState = WearRoutineRunState.RUNNING,
            activeRoutineId = "r1",
            activeRoutineName = "Arrive Home",
            stepIndex = 1,
            totalSteps = 2,
            statusMessage = "Teleporting...",
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                routines = runningRoutines,
                initialDestination = WearDestination.ROUTINES,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.ROUTINES_STATUS_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STATUS_CARD).assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.ROUTINES_STOP_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STOP_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<WearCommand>(WearCommand.StopQuickRoutine), commands)

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}r1"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}r1").assertIsNotEnabled()
    }

    @Test
    fun `round viewport remote camera shutter dispatches immediate and 3s timer capture and shows error`() {
        val commands = mutableListOf<WearCommand>()
        val errorStatus = WearCameraStatusSnapshot(
            state = WearCameraCaptureState.ERROR,
            errorMessage = "Open the 3D view on your phone first",
            updatedAtMs = 9_000L,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                cameraStatus = errorStatus,
                initialDestination = WearDestination.CAMERA,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_STATUS_CARD))
        composeRule.onNodeWithText("Open the 3D view on your phone first").assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_SHUTTER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_SHUTTER_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.CaptureSnapshot(countdownSeconds = 0), commands.last())

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_TIMER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_TIMER_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.CaptureSnapshot(countdownSeconds = 3), commands.last())
    }

    @Test
    @Config(qualifiers = "ar-w227dp-h227dp-round")
    fun `arabic rtl companion screen isolates dynamic region name with BidiFormatter`() {
        val ar = Locale.forLanguageTag("ar")
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(ar)
            val expectedRegion = BidiFormatter.getInstance(ar).unicodeWrap("Ahern")
            val snapshot = WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 3,
                unreadImCount = 1,
                voiceActive = true,
                voiceMuted = false,
                presenceStatus = PresenceStatus.ONLINE,
            )

            composeRule.setContent {
                WearCompanionScreen(
                    snapshot = snapshot,
                    onCommand = { WearCommandResult.Sent },
                )
            }

            composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
            composeRule.onNodeWithText(expectedRegion).assertIsDisplayed()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `offers screen requires confirmation dialog for lures and paid group invites and allows direct decline`() {
        val commands = mutableListOf<WearCommand>()
        val lureId = "11111111-1111-1111-1111-111111111111"
        val paidGroupId = "22222222-2222-2222-2222-222222222222"
        val invId = "33333333-3333-3333-3333-333333333333"

        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = lureId,
                    kind = WearOfferKind.LURE,
                    fromName = "Alice",
                    messagePreview = "Meet at Ahern!",
                ),
                WearPendingOfferItem(
                    id = paidGroupId,
                    kind = WearOfferKind.GROUP_INVITE,
                    fromName = "VIP Club",
                    messagePreview = "Join our group",
                    membershipFee = 250,
                ),
                WearPendingOfferItem(
                    id = invId,
                    kind = WearOfferKind.INVENTORY,
                    fromName = "Vendor Bot",
                    messagePreview = "Gift Box",
                    detailLabel = "Object",
                ),
            ),
            totalCount = 3,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                pendingOffers = offers,
                initialDestination = WearDestination.OFFERS,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        // Accepting a Lure opens confirmation dialog before sending RespondToOffer.
        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_actions_$lureId")
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$lureId").performClick()
        assertTrue(commands.isEmpty())
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_DIALOG).assertIsDisplayed()
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_YES).performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.RespondToOffer(offerId = lureId, accept = true), commands.last())

        // Accepting a paid Group Invitation opens confirmation dialog showing fee before sending.
        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_actions_$paidGroupId")
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$paidGroupId").performClick()
        assertEquals(1, commands.size)
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_DIALOG).assertIsDisplayed()
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_CANCEL).performClick()
        assertEquals(1, commands.size)

        // Declining an inventory offer dispatches directly without confirmation dialog.
        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_actions_$invId")
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_DECLINE_PREFIX}$invId").performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.RespondToOffer(offerId = invId, accept = false), commands.last())
    }

    @Test
    fun `outfits screen highlights active outfit and dispatches WearSavedOutfit on non-active tap`() {
        val commands = mutableListOf<WearCommand>()
        val activeId = "44444444-4444-4444-4444-444444444444"
        val formalId = "55555555-5555-5555-5555-555555555555"

        val outfits = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = activeId,
            activeOutfitTitle = "Casual Denim",
            outfits = listOf(
                WearSavedOutfitItem(folderId = activeId, name = "Casual Denim"),
                WearSavedOutfitItem(folderId = formalId, name = "Formal Suit"),
            ),
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                savedOutfits = outfits,
                initialDestination = WearDestination.OUTFITS,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OUTFITS_ACTIVE_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.OUTFITS_ACTIVE_CARD).assertIsDisplayed()

        // Active outfit chip is disabled so tapping does not re-equip.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$activeId"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$activeId").assertIsNotEnabled()

        // Non-active outfit chip is enabled and dispatches WearSavedOutfit.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$formalId"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$formalId")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.WearSavedOutfit(folderId = formalId, replace = true), commands.last())
    }

    @Test
    fun `outfits screen disables buttons while switching, announces failures assertively, and emits feedback cues`() {
        val activeId = "44444444-4444-4444-4444-444444444444"
        val formalId = "55555555-5555-5555-5555-555555555555"
        val emittedCues = mutableListOf<WearFeedbackCue>()
        val baseOutfits = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = activeId,
            activeOutfitTitle = "Casual Denim",
            outfits = listOf(
                WearSavedOutfitItem(folderId = activeId, name = "Casual Denim"),
                WearSavedOutfitItem(folderId = formalId, name = "Formal Suit"),
            ),
        )
        var outfitsState by mutableStateOf(
            baseOutfits.copy(
                switchState = WearOutfitSwitchState.SWITCHING,
                pendingOutfitId = formalId,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearFeedback provides { cue -> emittedCues += cue }) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    savedOutfits = outfitsState,
                    initialDestination = WearDestination.OUTFITS,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        // Switching status card is visible and all outfit buttons are disabled.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OUTFITS_STATUS_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.OUTFITS_STATUS_CARD).assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Polite,
            composeRule.onNodeWithTag(WearCompanionTestTags.OUTFITS_STATUS_CARD)
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$formalId"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$formalId").assertIsNotEnabled()
        assertTrue(emittedCues.isEmpty())

        // Transition to FAILED shows error message, uses assertive live region, re-enables button, and emits ERROR cue.
        outfitsState = baseOutfits.copy(
            switchState = WearOutfitSwitchState.FAILED,
            pendingOutfitId = formalId,
            statusMessage = "Blocked by RLVa lock",
        )
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OUTFITS_STATUS_CARD))
        val failedCard = composeRule.onNodeWithTag(WearCompanionTestTags.OUTFITS_STATUS_CARD)
        failedCard.assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Assertive,
            failedCard.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )
        composeRule.onNodeWithText("Blocked by RLVa lock").assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$formalId"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}$formalId").assertIsEnabled()
        assertEquals(listOf(WearFeedbackCue.ERROR), emittedCues)

        // Transition to APPLIED emits SUCCESS cue.
        outfitsState = baseOutfits.copy(
            activeOutfitId = formalId,
            activeOutfitTitle = "Formal Suit",
            switchState = WearOutfitSwitchState.APPLIED,
            pendingOutfitId = formalId,
            statusMessage = "Applied outfit",
        )
        composeRule.waitForIdle()
        assertEquals(listOf(WearFeedbackCue.ERROR, WearFeedbackCue.SUCCESS), emittedCues)
    }

    @Test
    fun `offline state disables offer and outfit mutation chips and shows fallback guidance`() {
        val offerId = "66666666-6666-6666-6666-666666666666"
        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = offerId,
                    kind = WearOfferKind.FRIEND,
                    fromName = "Alice",
                    messagePreview = "Be friends?",
                ),
            ),
            totalCount = 1,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                pendingOffers = offers,
                initialDestination = WearDestination.OFFERS,
                onCommand = { WearCommandResult.NoConnectedPhone },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OFFERS_OFFLINE_TEXT))
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFERS_OFFLINE_TEXT).assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_actions_$offerId")
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$offerId").assertIsNotEnabled()
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_DECLINE_PREFIX}$offerId").assertIsNotEnabled()
    }

    @Test
    fun `system back returns to overview from all six sub-screens and exits only from overview`() {
        var backDispatcher: OnBackPressedDispatcher? = null
        var rootExitCount = 0
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
        )

        composeRule.setContent {
            val dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            backDispatcher = dispatcher
            DisposableEffect(dispatcher) {
                val fallback = object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        rootExitCount++
                    }
                }
                dispatcher.addCallback(fallback)
                onDispose { fallback.remove() }
            }
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        val subScreens = listOf(
            WearCompanionTestTags.NAV_IM_CHIP to WearCompanionTestTags.IM_LIST,
            WearCompanionTestTags.NAV_RADAR_CHIP to WearCompanionTestTags.RADAR_LIST,
            WearCompanionTestTags.NAV_ROUTINES_CHIP to WearCompanionTestTags.ROUTINES_LIST,
            WearCompanionTestTags.NAV_CAMERA_CHIP to WearCompanionTestTags.CAMERA_LIST,
            WearCompanionTestTags.NAV_OFFERS_CHIP to WearCompanionTestTags.OFFERS_LIST,
            WearCompanionTestTags.NAV_OUTFITS_CHIP to WearCompanionTestTags.OUTFITS_LIST,
        )

        for ((navChipTag, screenListTag) in subScreens) {
            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag(navChipTag))
            composeRule.onNodeWithTag(navChipTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(screenListTag).assertIsDisplayed()

            composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
            assertEquals("Back from $screenListTag must not exit activity", 0, rootExitCount)
        }

        // System back from OVERVIEW delegates to the host activity exit path.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(1, rootExitCount)
    }

    @Test
    fun `system back pops IM thread to unread list before returning to overview`() {
        var backDispatcher: OnBackPressedDispatcher? = null
        var rootExitCount = 0
        val unreadIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice Resident",
                    lastMessagePreview = "Meet at the sandbox?",
                    unreadCount = 2,
                    timestampMs = 5_000L,
                ),
            ),
            updatedAtMs = 5_000L,
        )

        composeRule.setContent {
            val dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            backDispatcher = dispatcher
            DisposableEffect(dispatcher) {
                val fallback = object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        rootExitCount++
                    }
                }
                dispatcher.addCallback(fallback)
                onDispose { fallback.remove() }
            }
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern", unreadImCount = 2),
                unreadIms = unreadIms,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_IM_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_IM_CHIP).performClick()
        composeRule.waitForIdle()

        val threadTag = "${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
        composeRule.onNodeWithTag(threadTag).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_DICTATE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_DICTATE_CHIP).assertIsDisplayed()

        // First back pops IM thread -> IM thread list.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_DICTATE_CHIP).assertDoesNotExist()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
        composeRule.onNodeWithTag(threadTag).assertIsDisplayed()
        assertEquals(0, rootExitCount)

        // Second back pops IM thread list -> OVERVIEW.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
        assertEquals(0, rootExitCount)

        // Third back exits from OVERVIEW.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(1, rootExitCount)
    }

    @Test
    fun `initialDestination seeds overview on back stack so back returns to overview`() {
        var backDispatcher: OnBackPressedDispatcher? = null
        var rootExitCount = 0

        composeRule.setContent {
            val dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            backDispatcher = dispatcher
            DisposableEffect(dispatcher) {
                val fallback = object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        rootExitCount++
                    }
                }
                dispatcher.addCallback(fallback)
                onDispose { fallback.remove() }
            }
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                initialDestination = WearDestination.CAMERA,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_LIST).assertIsDisplayed()

        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
        assertEquals(0, rootExitCount)

        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(1, rootExitCount)
    }

    @Test
    fun `system back dismisses offer confirmation dialog before popping offers route`() {
        var backDispatcher: OnBackPressedDispatcher? = null
        val commands = mutableListOf<WearCommand>()
        val lureId = "77777777-7777-7777-7777-777777777777"
        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = lureId,
                    kind = WearOfferKind.LURE,
                    fromName = "Alice",
                    messagePreview = "Meet at Ahern!",
                ),
            ),
            totalCount = 1,
        )

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                pendingOffers = offers,
                initialDestination = WearDestination.OFFERS,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_actions_$lureId")
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$lureId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_DIALOG).assertIsDisplayed()

        // First back dismisses the AlertDialog and keeps OFFERS active without sending command.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_DIALOG).assertDoesNotExist()
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFERS_LIST).assertIsDisplayed()
        assertTrue(commands.isEmpty())

        // Second back pops OFFERS -> OVERVIEW.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
    }

    @Test
    fun `nested IM thread route and back stack survive state restoration`() {
        val restorationTester = StateRestorationTester(composeRule)
        val unreadIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice Resident",
                    lastMessagePreview = "Meet at the sandbox?",
                    unreadCount = 2,
                    timestampMs = 5_000L,
                ),
            ),
            updatedAtMs = 5_000L,
        )

        var backDispatcher: OnBackPressedDispatcher? = null
        restorationTester.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern", unreadImCount = 2),
                unreadIms = unreadIms,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_IM_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_IM_CHIP).performClick()
        composeRule.waitForIdle()

        val threadTag = "${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
        composeRule.onNodeWithTag(threadTag).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_DICTATE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_DICTATE_CHIP).assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()

        // Thread route survives recreation.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_DICTATE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_DICTATE_CHIP).assertIsDisplayed()

        // System back / swipe-to-dismiss pops back to IM list, then back to OVERVIEW.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
        composeRule.onNodeWithTag(threadTag).assertIsDisplayed()

        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
    }

    @Test
    fun `initialDestination does not re-navigate after returning to overview and restoring state`() {
        val restorationTester = StateRestorationTester(composeRule)
        var backDispatcher: OnBackPressedDispatcher? = null

        restorationTester.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                initialDestination = WearDestination.ROUTINES,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_LIST).assertIsDisplayed()
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithTag(WearCompanionTestTags.CONTROLS_LIST).assertIsDisplayed()
    }

    @Test
    fun `local chat screen renders nearby feed, toggles say or whisper, sends quick reply, and opens emotes`() {
        val commands = mutableListOf<WearCommand>()
        val localChat = WearLocalChatSnapshot(
            connected = true,
            messages = listOf(
                WearLocalChatMessage(
                    id = 1L,
                    senderName = "Maya Chen",
                    text = "Meet by the pier!",
                    timestampMs = 2_000L,
                    chatType = WearLocalChatType.SAY,
                ),
                WearLocalChatMessage(
                    id = 2L,
                    senderName = "Liam Vance",
                    text = "psst secret",
                    timestampMs = 1_000L,
                    chatType = WearLocalChatType.WHISPER,
                ),
            ),
            updatedAtMs = 2_000L,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                localChat = localChat,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        // Navigate from Overview to Local Chat.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_LOCAL_CHAT_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_LOCAL_CHAT_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_CHAT_LIST).assertIsDisplayed()

        // Toggle Say -> Whisper mode.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP))
        composeRule.onNodeWithText("Mode: Say").assertIsDisplayed()
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Mode: Whisper").assertIsDisplayed()

        // Nearby message is rendered.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.LOCAL_CHAT_MESSAGE_PREFIX}1"))
        composeRule.onNodeWithText("Meet by the pier!").assertIsDisplayed()

        // Quick reply sends SendLocalChat with current WHISPER mode.
        val quickTag = "${WearCompanionTestTags.LOCAL_CHAT_QUICK_PREFIX}0"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(quickTag))
        composeRule.onNodeWithTag(quickTag).performClick()
        composeRule.waitForIdle()
        assertEquals(
            WearCommand.SendLocalChat(message = "Hi everyone!", chatType = WearLocalChatType.WHISPER),
            commands.last(),
        )

        // Emotes pill navigates to Emotes screen.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.LOCAL_CHAT_EMOTES_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_CHAT_EMOTES_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.EMOTES_LIST).assertIsDisplayed()

        // Verify RemoteInput intent helper for Local Chat.
        val intent = buildLocalChatRemoteInputIntent("Say in local chat")
        assertEquals("android.support.wearable.input.action.REMOTE_INPUT", intent.action)
        val resultIntent = Intent()
        val bundle = Bundle().apply { putCharSequence("linkpoint_wear_local_chat", "Hello everyone!") }
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder("linkpoint_wear_local_chat").build()),
            resultIntent,
            bundle,
        )
        assertEquals("Hello everyone!", extractLocalChatText(resultIntent))
    }

    @Test
    fun `emotes screen triggers synced gesture, built-in slash-me emote, and toggles off-wrist away`() {
        val commands = mutableListOf<WearCommand>()
        val toggleValues = mutableListOf<Boolean>()
        val gestureId = "12345678-1234-1234-1234-1234567890ab"
        val gestures = WearGesturesSnapshot(
            connected = true,
            gestures = listOf(
                WearGestureItem(itemId = gestureId, name = "Applause", trigger = "/clap"),
            ),
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                activeGestures = gestures,
                offWristAwayEnabled = false,
                offWristSensorAvailable = true,
                onToggleOffWristAway = { toggleValues += it },
                initialDestination = WearDestination.EMOTES,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        // Synced gesture dispatches TriggerGesture.
        val gestureTag = "${WearCompanionTestTags.EMOTE_GESTURE_PREFIX}$gestureId"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(gestureTag))
        composeRule.onNodeWithTag(gestureTag).performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.TriggerGesture(itemId = gestureId), commands.last())

        // Built-in /me emote dispatches SendLocalChat.
        val builtinTag = "${WearCompanionTestTags.EMOTE_BUILTIN_PREFIX}wave"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(builtinTag))
        composeRule.onNodeWithTag(builtinTag).performClick()
        composeRule.waitForIdle()
        assertEquals(
            WearCommand.SendLocalChat(message = "/me waves", chatType = WearLocalChatType.SAY),
            commands.last(),
        )

        // Off-wrist Away pill toggles state.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.EMOTES_AUTO_AWAY_PILL))
        composeRule.onNodeWithTag(WearCompanionTestTags.EMOTES_AUTO_AWAY_PILL)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(true), toggleValues)
    }

    @Test
    fun `overview disables off-wrist away chip when hardware sensor is unavailable`() {
        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                offWristAwayEnabled = false,
                offWristSensorAvailable = false,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OFF_WRIST_AWAY_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.OFF_WRIST_AWAY_CHIP)
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun `round 227dp offers screen places accept and decline side by side with 48dp touch targets at default scale`() {
        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = "offer-round-geo",
                    kind = WearOfferKind.LURE,
                    fromName = "Alice Resident",
                    messagePreview = "Join me at Ahern",
                ),
            ),
            totalCount = 1,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                pendingOffers = offers,
                initialDestination = WearDestination.OFFERS,
                onCommand = { WearCommandResult.Sent },
            )
        }

        val acceptTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}offer-round-geo"
        val declineTag = "${WearCompanionTestTags.OFFER_DECLINE_PREFIX}offer-round-geo"
        composeRule.onNode(hasScrollAction()).performScrollToKey("offer_actions_offer-round-geo")

        val acceptNode = composeRule.onNodeWithTag(acceptTag).assertIsDisplayed()
        val declineNode = composeRule.onNodeWithTag(declineTag).assertIsDisplayed()
        val acceptBounds = acceptNode.getUnclippedBoundsInRoot()
        val declineBounds = declineNode.getUnclippedBoundsInRoot()

        assertWearBoundsWithinViewportWidth(acceptBounds, maxViewportWidthDp = 227f, label = "round accept")
        assertWearBoundsWithinViewportWidth(declineBounds, maxViewportWidthDp = 227f, label = "round decline")
        assertWearMinimumTouchTarget(acceptNode, label = "round accept")
        assertWearMinimumTouchTarget(declineNode, label = "round decline")
        assertWearBoundsNoOverlap(acceptBounds, declineBounds, firstLabel = "round accept", secondLabel = "round decline")
        assertTrue(
            "Expected side-by-side layout at default font scale on 227dp round viewport, " +
                "but accept=$acceptBounds decline=$declineBounds",
            declineBounds.left >= acceptBounds.right - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w210dp-h210dp-notround")
    fun `square 210dp offers screen renders side by side at default scale without overlap or clipping`() {
        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = "offer-square-default",
                    kind = WearOfferKind.FRIEND,
                    fromName = "Bob Builder",
                    messagePreview = "Friend request",
                ),
            ),
            totalCount = 1,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                pendingOffers = offers,
                initialDestination = WearDestination.OFFERS,
                onCommand = { WearCommandResult.Sent },
            )
        }

        val acceptTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}offer-square-default"
        val declineTag = "${WearCompanionTestTags.OFFER_DECLINE_PREFIX}offer-square-default"
        composeRule.onNode(hasScrollAction()).performScrollToKey("offer_actions_offer-square-default")

        val acceptNode = composeRule.onNodeWithTag(acceptTag).assertIsDisplayed()
        val declineNode = composeRule.onNodeWithTag(declineTag).assertIsDisplayed()
        val acceptBounds = acceptNode.getUnclippedBoundsInRoot()
        val declineBounds = declineNode.getUnclippedBoundsInRoot()

        assertWearBoundsWithinViewportWidth(acceptBounds, maxViewportWidthDp = 210f, label = "square accept")
        assertWearBoundsWithinViewportWidth(declineBounds, maxViewportWidthDp = 210f, label = "square decline")
        assertWearMinimumTouchTarget(acceptNode, label = "square accept")
        assertWearMinimumTouchTarget(declineNode, label = "square decline")
        assertWearBoundsNoOverlap(acceptBounds, declineBounds, firstLabel = "square accept", secondLabel = "square decline")
        assertTrue(
            "Expected side-by-side layout at default font scale on 210dp square viewport, " +
                "but accept=$acceptBounds decline=$declineBounds",
            declineBounds.left >= acceptBounds.right - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w210dp-h210dp-notround")
    fun `square 210dp offers screen stacks accept and decline vertically at 200 percent font scale`() {
        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = "offer-square-2x",
                    kind = WearOfferKind.GROUP_INVITE,
                    fromName = "Second Life Builders Guild",
                    messagePreview = "Join our community",
                    membershipFee = 50,
                ),
            ),
            totalCount = 1,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    pendingOffers = offers,
                    initialDestination = WearDestination.OFFERS,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        val acceptTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}offer-square-2x"
        val declineTag = "${WearCompanionTestTags.OFFER_DECLINE_PREFIX}offer-square-2x"
        composeRule.onNode(hasScrollAction()).performScrollToKey("offer_actions_offer-square-2x")

        val acceptNode = composeRule.onNodeWithTag(acceptTag).assertIsDisplayed()
        val declineNode = composeRule.onNodeWithTag(declineTag).assertIsDisplayed()
        val acceptBounds = acceptNode.getUnclippedBoundsInRoot()
        val declineBounds = declineNode.getUnclippedBoundsInRoot()

        assertWearBoundsWithinViewportWidth(acceptBounds, maxViewportWidthDp = 210f, label = "square 2x accept")
        assertWearBoundsWithinViewportWidth(declineBounds, maxViewportWidthDp = 210f, label = "square 2x decline")
        assertWearMinimumTouchTarget(acceptNode, label = "square 2x accept")
        assertWearMinimumTouchTarget(declineNode, label = "square 2x decline")
        assertWearBoundsNoOverlap(acceptBounds, declineBounds, firstLabel = "square 2x accept", secondLabel = "square 2x decline")
        assertTrue(
            "Expected vertical stacking at fontScale = 2.0f on 210dp square viewport, " +
                "but accept=$acceptBounds decline=$declineBounds",
            declineBounds.top >= acceptBounds.bottom - 0.5.dp,
        )
    }

    @Test
    fun `rule_rail layoutPackKey renders tracked uppercase section headers and 1dp hairline dividers`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
            paletteKey = "deco",
            layoutPackKey = "rule_rail",
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToKey(WearCompanionTestTags.SECTION_PRESENCE_VOICE)
        composeRule.onNodeWithTag(WearCompanionTestTags.SECTION_PRESENCE_VOICE).assertIsDisplayed()
        composeRule.onNodeWithTag(
            "${WearCompanionTestTags.RULE_RAIL_HEADER_DIVIDER_PREFIX}presence_voice",
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNodeWithText("PRESENCE & VOICE").assertIsDisplayed()
    }

    @Test
    fun `blank layoutPackKey retains default Material 3 section headers without rule_rail hairlines`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            presenceStatus = PresenceStatus.ONLINE,
            paletteKey = "deco",
            layoutPackKey = "",
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToKey(WearCompanionTestTags.SECTION_PRESENCE_VOICE)
        composeRule.onNodeWithTag(WearCompanionTestTags.SECTION_PRESENCE_VOICE).assertIsDisplayed()
        composeRule.onNodeWithTag(
            "${WearCompanionTestTags.RULE_RAIL_HEADER_DIVIDER_PREFIX}presence_voice",
            useUnmergedTree = true,
        ).assertDoesNotExist()
        composeRule.onNodeWithText("Presence & Voice").assertIsDisplayed()
    }

    @Test
    fun `WearChromeStyle resolve maps lcars, sweep, rule_rail, and fallback keys cleanly`() {
        val palette = WearStatusPalette.resolve("lcars")

        listOf(
            WEAR_LAYOUT_PACK_LCARS,
            WEAR_LAYOUT_PACK_SWEEP_ALIAS,
            "  LCARS  ",
            "  SwEeP\t",
        ).forEach { rawKey ->
            val resolved = WearChromeStyle.resolve(rawKey, palette)
            assertEquals("Expected LCARS mode for '$rawKey'", WearLayoutPackMode.LCARS, resolved.mode)
            assertTrue("Expected isLcars=true for '$rawKey'", resolved.isLcars)
            assertFalse("Expected isRuleRail=false for '$rawKey'", resolved.isRuleRail)
            assertTrue("Expected uppercaseTrackedHeaders=true for '$rawKey'", resolved.uppercaseTrackedHeaders)
            assertEquals("Expected 1.5sp header tracking for '$rawKey'", 1.5.sp, resolved.headerLetterSpacing)
            assertEquals("Expected 0dp hairlineWidth for '$rawKey'", WearSpacingTokens.ZeroDp, resolved.hairlineWidth)
            assertEquals(
                "Expected pill containerCornerRadius for '$rawKey'",
                WearSpacingTokens.DefaultContainerCornerRadius,
                resolved.containerCornerRadius,
            )
            assertEquals(
                "Expected pill tileCornerRadiusDp for '$rawKey'",
                GeneratedWearDesignTokens.TILE_PILL_CORNER_RADIUS_DP,
                resolved.tileCornerRadiusDp,
                0.001f,
            )
        }

        val ruleRail = WearChromeStyle.resolve("  ${WEAR_LAYOUT_PACK_RULE_RAIL.uppercase(Locale.ROOT)} ", palette)
        assertEquals(WearLayoutPackMode.RULE_RAIL, ruleRail.mode)
        assertTrue(ruleRail.isRuleRail)
        assertFalse(ruleRail.isLcars)
        assertTrue(ruleRail.uppercaseTrackedHeaders)
        assertEquals(1.5.sp, ruleRail.headerLetterSpacing)
        assertEquals(WearSpacingTokens.RuleRailHairlineWidth, ruleRail.hairlineWidth)
        assertEquals(WearSpacingTokens.RuleRailContainerCornerRadius, ruleRail.containerCornerRadius)
        assertEquals(
            GeneratedWearDesignTokens.TILE_RULE_RAIL_CORNER_RADIUS_DP,
            ruleRail.tileCornerRadiusDp,
            0.001f,
        )

        listOf("", "   ", "unknown_pack").forEach { rawKey ->
            val fallback = WearChromeStyle.resolve(rawKey, palette)
            assertEquals("Expected DEFAULT mode for '$rawKey'", WearLayoutPackMode.DEFAULT, fallback.mode)
            assertFalse(fallback.isRuleRail)
            assertFalse(fallback.isLcars)
            assertFalse(fallback.uppercaseTrackedHeaders)
            assertEquals(TextUnit.Unspecified, fallback.headerLetterSpacing)
            assertEquals(WearSpacingTokens.ZeroDp, fallback.hairlineWidth)
            assertEquals(WearSpacingTokens.DefaultContainerCornerRadius, fallback.containerCornerRadius)
        }
    }

    @Test
    fun `lcars layoutPackKey renders tracked uppercase section headers and pill-capped accent bar without rule_rail hairlines`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
            paletteKey = "lcars",
            layoutPackKey = WEAR_LAYOUT_PACK_LCARS,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToKey(WearCompanionTestTags.SECTION_PRESENCE_VOICE)
        composeRule.onNodeWithTag(WearCompanionTestTags.SECTION_PRESENCE_VOICE).assertIsDisplayed()
        composeRule.onNodeWithTag(
            "${WearCompanionTestTags.LCARS_HEADER_ACCENT_BAR_PREFIX}presence_voice",
            useUnmergedTree = true,
        )
            .assertIsDisplayed()
            .assertHasNoClickAction()
        composeRule.onNodeWithTag(
            "${WearCompanionTestTags.RULE_RAIL_HEADER_DIVIDER_PREFIX}presence_voice",
            useUnmergedTree = true,
        ).assertDoesNotExist()
        composeRule.onNodeWithText("PRESENCE & VOICE").assertIsDisplayed()
    }

    @Test
    fun `sweep alias layoutPackKey renders LCARS tracked uppercase section headers and pill-capped accent bar`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
            paletteKey = "lcars_tng",
            layoutPackKey = WEAR_LAYOUT_PACK_SWEEP_ALIAS,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToKey(WearCompanionTestTags.SECTION_PRESENCE_VOICE)
        composeRule.onNodeWithTag(WearCompanionTestTags.SECTION_PRESENCE_VOICE).assertIsDisplayed()
        composeRule.onNodeWithTag(
            "${WearCompanionTestTags.LCARS_HEADER_ACCENT_BAR_PREFIX}presence_voice",
            useUnmergedTree = true,
        )
            .assertIsDisplayed()
            .assertHasNoClickAction()
        composeRule.onNodeWithTag(
            "${WearCompanionTestTags.RULE_RAIL_HEADER_DIVIDER_PREFIX}presence_voice",
            useUnmergedTree = true,
        ).assertDoesNotExist()
        composeRule.onNodeWithText("PRESENCE & VOICE").assertIsDisplayed()
    }

    private fun assertWearBoundsWithinViewportWidth(
        bounds: DpRect,
        maxViewportWidthDp: Float,
        label: String,
    ) {
        assertTrue(
            "Expected $label left (${bounds.left}) >= 0.dp",
            bounds.left >= (-0.5).dp,
        )
        assertTrue(
            "Expected $label right (${bounds.right}) <= $maxViewportWidthDp.dp",
            bounds.right <= (maxViewportWidthDp + 0.5f).dp,
        )
    }

    private fun assertWearMinimumTouchTarget(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val semanticsNode = node.fetchSemanticsNode()
        val touchBoundsPx = semanticsNode.touchBoundsInRoot
        val density = semanticsNode.layoutInfo.density
        val touchHeight = with(density) { touchBoundsPx.height.toDp() }
        val touchWidth = with(density) { touchBoundsPx.width.toDp() }
        assertTrue(
            "Expected $label touch target height ($touchHeight) >= 48.dp",
            touchHeight >= 47.5.dp,
        )
        assertTrue(
            "Expected $label touch target width ($touchWidth) >= 48.dp",
            touchWidth >= 47.5.dp,
        )
    }

    private fun assertWearBoundsNoOverlap(
        first: DpRect,
        second: DpRect,
        firstLabel: String,
        secondLabel: String,
    ) {
        val horizontalOverlap = first.left < second.right - 0.5.dp && second.left < first.right - 0.5.dp
        val verticalOverlap = first.top < second.bottom - 0.5.dp && second.top < first.bottom - 0.5.dp
        assertTrue(
            "Expected $firstLabel ($first) and $secondLabel ($second) not to overlap",
            !(horizontalOverlap && verticalOverlap),
        )
    }
}

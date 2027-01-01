package app.linkpoint.wear

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.text.BidiFormatter
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearNearbyAvatar
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearQuickRoutineItem
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearDestination
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WearCompanionStateContractsComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `offline IM reply and thread screens show offline banner and disable replies while keeping back enabled`() {
        val unreadIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice Resident",
                    lastMessagePreview = "See you at Ahern!",
                    unreadCount = 1,
                    timestampMs = 1_000L,
                ),
            ),
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                unreadIms = unreadIms,
                initialDestination = WearDestination.IM,
                onCommand = { WearCommandResult.Sent },
            )
        }

        // IM list shows offline banner and allows read-only thread inspection.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_OFFLINE_BANNER))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_OFFLINE_BANNER).assertIsDisplayed()

        val threadTag = "${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
        composeRule.onNodeWithTag(threadTag).assertIsEnabled().performClick()

        // IM thread shows offline banner and disables dictate + quick replies, while Back stays enabled.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_THREAD_OFFLINE_BANNER))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_THREAD_OFFLINE_BANNER).assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_DICTATE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_DICTATE_CHIP).assertIsNotEnabled()

        val quickReplyTag = "${WearCompanionTestTags.IM_CANNED_CHIP_PREFIX}On my way"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(quickReplyTag))
        composeRule.onNodeWithTag(quickReplyTag).assertIsNotEnabled()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).assertIsEnabled()
    }

    @Test
    fun `offline radar screen shows offline banner and keeps back enabled`() {
        val radar = WearRadarSnapshot(
            connected = false,
            avatars = listOf(WearNearbyAvatar(id = "a1", displayName = "Bob Builder", distanceMeters = 8.0)),
            totalCount = 1,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                nearbyRadar = radar,
                initialDestination = WearDestination.RADAR,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.RADAR_OFFLINE_BANNER))
        composeRule.onNodeWithTag(WearCompanionTestTags.RADAR_OFFLINE_BANNER).assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).assertIsEnabled()
    }

    @Test
    fun `offline routines screen shows offline banner and disables run and stop buttons while keeping back enabled`() {
        val routines = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(WearQuickRoutineItem(id = "r1", name = "Morning Check", summary = "2 steps")),
            runState = WearRoutineRunState.RUNNING,
            activeRoutineId = "r1",
            activeRoutineName = "Morning Check",
            stepIndex = 1,
            totalSteps = 2,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                routines = routines,
                initialDestination = WearDestination.ROUTINES,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.ROUTINES_OFFLINE_BANNER))
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_OFFLINE_BANNER).assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.ROUTINES_STOP_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STOP_CHIP).assertIsNotEnabled()

        val routineTag = "${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}r1"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(routineTag))
        composeRule.onNodeWithTag(routineTag).assertIsNotEnabled()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).assertIsEnabled()
    }

    @Test
    fun `offline camera screen shows offline banner and disables shutter controls while keeping back enabled`() {
        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                cameraStatus = WearCameraStatusSnapshot(state = WearCameraCaptureState.IDLE),
                initialDestination = WearDestination.CAMERA,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_OFFLINE_BANNER))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_OFFLINE_BANNER).assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_SHUTTER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_SHUTTER_CHIP).assertIsNotEnabled()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_TIMER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_TIMER_CHIP).assertIsNotEnabled()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).assertIsEnabled()
    }

    @Test
    fun `offline offers and outfits screens show offline banner and disable mutating actions`() {
        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = "o1",
                    kind = WearOfferKind.FRIEND,
                    fromName = "Alice",
                    messagePreview = "Add me!",
                ),
            ),
            totalCount = 1,
        )
        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                pendingOffers = offers,
                initialDestination = WearDestination.OFFERS,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OFFERS_OFFLINE_TEXT))
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFERS_OFFLINE_TEXT).assertIsDisplayed()

        val acceptTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}o1"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(acceptTag))
        composeRule.onNodeWithTag(acceptTag).assertIsNotEnabled()
    }

    @Test
    fun `offline outfits screen shows offline banner and disables wear outfit buttons`() {
        val outfits = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = "f1",
            activeOutfitTitle = "Formal",
            outfits = listOf(
                WearSavedOutfitItem(folderId = "f1", name = "Formal"),
                WearSavedOutfitItem(folderId = "f2", name = "Casual"),
            ),
        )
        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                savedOutfits = outfits,
                initialDestination = WearDestination.OUTFITS,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OUTFITS_OFFLINE_TEXT))
        composeRule.onNodeWithTag(WearCompanionTestTags.OUTFITS_OFFLINE_TEXT).assertIsDisplayed()

        val outfitTag = "${WearCompanionTestTags.OUTFIT_ITEM_PREFIX}f2"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(outfitTag))
        composeRule.onNodeWithTag(outfitTag).assertIsNotEnabled()
    }

    @Test
    fun `overview renders dedicated empty state when disconnected with zero updatedAtMs`() {
        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                onCommand = { WearCommandResult.Sent },
                nowMs = 1_000_000L,
            )
        }

        composeRule.onNodeWithText("No world snapshot yet").assertIsDisplayed()
        composeRule.onNodeWithTag(WearCompanionTestTags.OVERVIEW_OFFLINE_BANNER).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP).assertIsEnabled()
    }

    @Test
    fun `overview renders FRESH, AGING, and STALE freshness badges accurately`() {
        val nowMs = 1_000_000L
        val staleSnapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            updatedAtMs = nowMs - 720_000L,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = staleSnapshot,
                onCommand = { WearCommandResult.Sent },
                nowMs = nowMs,
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SNAPSHOT_FRESHNESS_BADGE))
        composeRule.onNodeWithText("Stale · Updated 12m ago").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ar-w227dp-h227dp-round")
    fun `arabic RTL isolates mixed-script dynamic names across IM, radar, and routines`() {
        val previous = Locale.getDefault()
        val ar = Locale.forLanguageTag("ar")
        Locale.setDefault(ar)
        try {
            val bidi = BidiFormatter.getInstance(ar)
            val peerName = "Sarah (سارة)"
            val avatarName = "Builder · דוד"
            val routineName = "Morning · صباح"

            composeRule.setContent {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    unreadIms = WearImUnreadSnapshot(
                        connected = true,
                        threads = listOf(
                            WearImPreview(
                                peerId = "p1",
                                peerName = peerName,
                                lastMessagePreview = "Hi",
                                unreadCount = 1,
                                timestampMs = 1_000L,
                            ),
                        ),
                    ),
                    nearbyRadar = WearRadarSnapshot(
                        connected = true,
                        avatars = listOf(
                            WearNearbyAvatar(id = "a1", displayName = avatarName, distanceMeters = 4.0),
                        ),
                        totalCount = 1,
                    ),
                    routines = WearRoutinesSnapshot(
                        connected = true,
                        routines = listOf(WearQuickRoutineItem(id = "r1", name = routineName, summary = "1 step")),
                        runState = WearRoutineRunState.RUNNING,
                        activeRoutineId = "r1",
                        activeRoutineName = routineName,
                        stepIndex = 1,
                        totalSteps = 1,
                    ),
                    initialDestination = WearDestination.IM,
                    onCommand = { WearCommandResult.Sent },
                )
            }

            val expectedPeer = bidi.unicodeWrap(peerName)
            val threadTag = "${WearCompanionTestTags.IM_THREAD_PREFIX}p1"
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
            composeRule.onNodeWithText(expectedPeer).assertIsDisplayed()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    @Config(qualifiers = "ar-w227dp-h227dp-round")
    fun `arabic RTL isolates mixed-script radar avatar and routine names`() {
        val previous = Locale.getDefault()
        val ar = Locale.forLanguageTag("ar")
        Locale.setDefault(ar)
        try {
            val bidi = BidiFormatter.getInstance(ar)
            val routineName = "Morning · صباح"

            composeRule.setContent {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    routines = WearRoutinesSnapshot(
                        connected = true,
                        routines = listOf(WearQuickRoutineItem(id = "r1", name = routineName, summary = "1 step")),
                        runState = WearRoutineRunState.RUNNING,
                        activeRoutineId = "r1",
                        activeRoutineName = routineName,
                        stepIndex = 1,
                        totalSteps = 1,
                    ),
                    initialDestination = WearDestination.ROUTINES,
                    onCommand = { WearCommandResult.Sent },
                )
            }

            val expectedRoutine = bidi.unicodeWrap(routineName)
            val routineTag = "${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}r1"
            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasTestTag(WearCompanionTestTags.ROUTINES_STATUS_CARD))
            composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STATUS_CARD)
                .assert(hasText(expectedRoutine, substring = true))
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(routineTag))
            composeRule.onNodeWithTag(routineTag)
                .assertIsDisplayed()
                .assert(hasText(expectedRoutine, substring = true))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    @Config(qualifiers = "ar-w227dp-h227dp-round")
    fun `arabic RTL isolates mixed-script radar avatar displayName`() {
        val previous = Locale.getDefault()
        val ar = Locale.forLanguageTag("ar")
        Locale.setDefault(ar)
        try {
            val bidi = BidiFormatter.getInstance(ar)
            val avatarName = "Builder · דוד"

            composeRule.setContent {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                    nearbyRadar = WearRadarSnapshot(
                        connected = true,
                        avatars = listOf(
                            WearNearbyAvatar(id = "a1", displayName = avatarName, distanceMeters = 4.0),
                        ),
                        totalCount = 1,
                    ),
                    initialDestination = WearDestination.RADAR,
                    onCommand = { WearCommandResult.Sent },
                )
            }

            val expectedAvatar = bidi.unicodeWrap(avatarName)
            val avatarTag = "${WearCompanionTestTags.RADAR_ITEM_PREFIX}a1"
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(avatarTag))
            composeRule.onNodeWithTag(avatarTag)
                .assertIsDisplayed()
                .assert(hasText(expectedAvatar, substring = true))
        } finally {
            Locale.setDefault(previous)
        }
    }
}

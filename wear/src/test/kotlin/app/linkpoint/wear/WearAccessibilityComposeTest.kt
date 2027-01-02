package app.linkpoint.wear

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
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
import app.linkpoint.wear.locale.WearLocaleHelper
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearDestination
import app.linkpoint.wear.ui.resolveWearAccessibleTimeoutMs
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WearAccessibilityComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeAccessibilityManager(
        private val recommendedTimeout: (Long, Boolean, Boolean, Boolean) -> Long,
    ) : AccessibilityManager {
        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean,
        ): Long = recommendedTimeout(
            originalTimeoutMillis,
            containsIcons,
            containsText,
            containsControls,
        )
    }

    private fun SemanticsNodeInteraction.assertNonInteractiveReadOnlyContainer() {
        val config = fetchSemanticsNode().config
        assertNull(
            "Read-only container must not expose Disabled semantics",
            config.getOrNull(SemanticsProperties.Disabled),
        )
        assertNotEquals(
            "Read-only container must not expose Button role",
            Role.Button,
            config.getOrNull(SemanticsProperties.Role),
        )
    }

    private fun hasLiveRegion(mode: LiveRegionMode): SemanticsMatcher = SemanticsMatcher(
        description = "has liveRegion == $mode",
    ) { node ->
        node.config.getOrNull(SemanticsProperties.LiveRegion) == mode
    }

    private fun hasNoLiveRegion(): SemanticsMatcher = SemanticsMatcher(
        description = "has no liveRegion",
    ) { node ->
        node.config.getOrNull(SemanticsProperties.LiveRegion) == null
    }

    @Test
    fun `resolveWearAccessibleTimeoutMs clamps, scales, and preserves Long MAX_VALUE`() {
        assertEquals(0L, resolveWearAccessibleTimeoutMs(baseTimeoutMs = -100L))
        assertEquals(2_500L, resolveWearAccessibleTimeoutMs(baseTimeoutMs = 2_500L, accessibilityManager = null))

        val shorterManager = FakeAccessibilityManager { _, _, _, _ -> 1_000L }
        assertEquals(
            2_500L,
            resolveWearAccessibleTimeoutMs(baseTimeoutMs = 2_500L, accessibilityManager = shorterManager),
        )

        val extendedManager = FakeAccessibilityManager { original, _, containsText, _ ->
            if (containsText) original * 3L else original
        }
        assertEquals(
            7_500L,
            resolveWearAccessibleTimeoutMs(baseTimeoutMs = 2_500L, accessibilityManager = extendedManager),
        )

        val infiniteManager = FakeAccessibilityManager { _, _, _, _ -> Long.MAX_VALUE }
        assertEquals(
            Long.MAX_VALUE,
            resolveWearAccessibleTimeoutMs(baseTimeoutMs = 2_500L, accessibilityManager = infiniteManager),
        )
    }

    @Test
    fun `command feedback banner exposes polite and assertive live regions`() {
        val firstResult = CompletableDeferred<WearCommandResult>()
        var attempts = 0

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                onCommand = {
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

        // Sending -> Polite live region
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER)
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))

        // Failed -> Assertive live region
        val _ = firstResult.complete(WearCommandResult.NoConnectedPhone)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_RETRY_CHIP)
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Assertive))

        // Sent -> Polite live region
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_RETRY_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER)
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
    }

    @Test
    fun `sent feedback scales dismiss timeout using LocalAccessibilityManager`() {
        val scaledManager = FakeAccessibilityManager { _, _, _, _ -> 6_000L }

        composeRule.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides scaledManager) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot.OFFLINE,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP).performClick()
        composeRule.mainClock.advanceTimeBy(500L)

        // Still visible well past the 2500ms default timeout because OS recommended 6000ms.
        composeRule.mainClock.advanceTimeBy(3_000L)
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER).assertIsDisplayed()

        // Dismissed once 6000ms elapses.
        composeRule.mainClock.advanceTimeBy(3_500L)
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER).assertDoesNotExist()
    }

    @Test
    fun `sent feedback does not auto-dismiss when OS recommends Long MAX_VALUE`() {
        val infiniteManager = FakeAccessibilityManager { _, _, _, _ -> Long.MAX_VALUE }

        composeRule.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides infiniteManager) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot.OFFLINE,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP).performClick()
        composeRule.mainClock.advanceTimeBy(60_000L)

        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER)
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
    }

    @Test
    fun `camera status card is non-interactive and updates live region by state severity`() {
        var status by mutableStateOf(WearCameraStatusSnapshot.IDLE)

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                cameraStatus = status,
                initialDestination = WearDestination.CAMERA,
                onCommand = { WearCommandResult.Sent },
            )
        }

        // IDLE -> no liveRegion, non-interactive
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_STATUS_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_STATUS_CARD)
            .assertIsDisplayed()
            .assert(hasNoLiveRegion())
            .assertNonInteractiveReadOnlyContainer()

        // CAPTURING -> Polite
        status = WearCameraStatusSnapshot(state = WearCameraCaptureState.CAPTURING, updatedAtMs = 1L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_STATUS_CARD)
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertNonInteractiveReadOnlyContainer()

        // SAVED -> Polite
        status = WearCameraStatusSnapshot(
            state = WearCameraCaptureState.SAVED,
            fileName = "shot_01.png",
            updatedAtMs = 2L,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_STATUS_CARD)
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertNonInteractiveReadOnlyContainer()

        // ERROR -> Assertive
        status = WearCameraStatusSnapshot(
            state = WearCameraCaptureState.ERROR,
            errorMessage = "Open the 3D view on your phone first",
            updatedAtMs = 3L,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_STATUS_CARD)
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
            .assertNonInteractiveReadOnlyContainer()

        // 3s countdown -> Polite
        status = WearCameraStatusSnapshot.IDLE
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_TIMER_CHIP))
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_TIMER_CHIP).performClick()
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_STATUS_CARD)
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertNonInteractiveReadOnlyContainer()
    }

    @Test
    fun `routines status card is non-interactive and matches live region severity`() {
        var routines by mutableStateOf(
            WearRoutinesSnapshot(
                connected = true,
                routines = listOf(WearQuickRoutineItem(id = "r1", name = "Arrive Home", summary = "2 steps")),
                runState = WearRoutineRunState.RUNNING,
                activeRoutineId = "r1",
                activeRoutineName = "Arrive Home",
                stepIndex = 1,
                totalSteps = 2,
                statusMessage = "Teleporting...",
            ),
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                routines = routines,
                initialDestination = WearDestination.ROUTINES,
                onCommand = { WearCommandResult.Sent },
            )
        }

        // RUNNING -> Polite
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.ROUTINES_STATUS_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STATUS_CARD)
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertNonInteractiveReadOnlyContainer()

        // COMPLETED -> Polite
        routines = routines.copy(runState = WearRoutineRunState.COMPLETED)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STATUS_CARD)
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertNonInteractiveReadOnlyContainer()

        // CANCELLED -> Polite
        routines = routines.copy(runState = WearRoutineRunState.CANCELLED)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STATUS_CARD)
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertNonInteractiveReadOnlyContainer()

        // FAILED -> Assertive
        routines = routines.copy(runState = WearRoutineRunState.FAILED)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.ROUTINES_STATUS_CARD)
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
            .assertNonInteractiveReadOnlyContainer()
    }

    @Test
    fun `outfits active card is non-interactive and radar rows are interactive buttons with merged semantics`() {
        val activeId = "44444444-4444-4444-4444-444444444444"
        var destination by mutableStateOf(WearDestination.OUTFITS)
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                savedOutfits = WearOutfitsSnapshot(
                    connected = true,
                    activeOutfitId = activeId,
                    activeOutfitTitle = "Casual Denim",
                    outfits = listOf(WearSavedOutfitItem(folderId = activeId, name = "Casual Denim")),
                ),
                nearbyRadar = WearRadarSnapshot(
                    connected = true,
                    avatars = listOf(
                        WearNearbyAvatar(id = "near", displayName = "Alice Resident", distanceMeters = 4.6),
                    ),
                ),
                initialDestination = destination,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.OUTFITS_ACTIVE_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.OUTFITS_ACTIVE_CARD)
            .assertIsDisplayed()
            .assertNonInteractiveReadOnlyContainer()

        // Navigate back to overview and open Radar.
        composeRule.runOnUiThread { backDispatcher!!.onBackPressed() }
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_RADAR_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_RADAR_CHIP).performClick()
        composeRule.waitForIdle()

        val radarItemTag = "${WearCompanionTestTags.RADAR_ITEM_PREFIX}near"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(radarItemTag))
        val radarNode = composeRule.onNodeWithTag(radarItemTag)
            .assertIsDisplayed()
        radarNode.assertHasClickAction().assertIsEnabled()
        val mergedTexts = radarNode.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text)
            .orEmpty()
            .map { it.text }
        assertTrue("Expected merged displayName in radar row, got $mergedTexts", mergedTexts.contains("Alice Resident"))
        assertTrue("Expected merged distance in radar row, got $mergedTexts", mergedTexts.contains("5 m"))
        // Keep destination referenced cleanly
        assertEquals(WearDestination.OUTFITS, destination)
    }

    @Test
    fun `im thread preview card is non-interactive and dictation error exposes assertive live region`() {
        val failingRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I : Any?, O : Any?> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ): Unit = throw ActivityNotFoundException("No remote input handler")
            }
        }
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
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides failingRegistryOwner) {
                WearCompanionScreen(
                    snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern", unreadImCount = 2),
                    unreadIms = unreadIms,
                    initialDestination = WearDestination.IM,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        val threadTag = "${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
        composeRule.onNodeWithTag(threadTag).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_THREAD_PREVIEW_CARD))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_THREAD_PREVIEW_CARD)
            .assertIsDisplayed()
            .assertNonInteractiveReadOnlyContainer()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_DICTATE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_DICTATE_CHIP).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.IM_DICTATE_UNAVAILABLE_TEXT))
        composeRule.onNodeWithTag(WearCompanionTestTags.IM_DICTATE_UNAVAILABLE_TEXT)
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
    }

    @Test
    fun `offers screen renders non-interactive offer cards and unique offer-specific button descriptions`() {
        val lureId = "11111111-1111-1111-1111-111111111111"
        val friendId = "22222222-2222-2222-2222-222222222222"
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
                    id = friendId,
                    kind = WearOfferKind.FRIEND,
                    fromName = "Bob",
                    messagePreview = "Be friends?",
                ),
            ),
            totalCount = 2,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot(connected = true, regionName = "Ahern"),
                pendingOffers = offers,
                initialDestination = WearDestination.OFFERS,
                onCommand = { WearCommandResult.Sent },
            )
        }

        // Offer cards are non-interactive read-only containers.
        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_card_$lureId")
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ITEM_PREFIX}$lureId")
            .assertIsDisplayed()
            .assertNonInteractiveReadOnlyContainer()

        // Accept/Decline buttons have unique offer-specific contentDescriptions.
        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_actions_$lureId")
        val lureAcceptCd = composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$lureId")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()
        val lureDeclineCd = composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_DECLINE_PREFIX}$lureId")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()

        assertTrue("Expected lure kind and sender in accept cd, got: $lureAcceptCd", lureAcceptCd.contains("Teleport Lure") && lureAcceptCd.contains("Alice"))
        assertTrue("Expected lure kind and sender in decline cd, got: $lureDeclineCd", lureDeclineCd.contains("Teleport Lure") && lureDeclineCd.contains("Alice"))

        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_card_$friendId")
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ITEM_PREFIX}$friendId")
            .assertIsDisplayed()
            .assertNonInteractiveReadOnlyContainer()

        composeRule.onNode(hasScrollAction())
            .performScrollToKey("offer_actions_$friendId")
        val friendAcceptCd = composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}$friendId")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()
        val friendDeclineCd = composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_DECLINE_PREFIX}$friendId")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()

        assertTrue("Expected friend kind and sender in accept cd, got: $friendAcceptCd", friendAcceptCd.contains("Friend") && friendAcceptCd.contains("Bob"))
        assertTrue("Expected friend kind and sender in decline cd, got: $friendDeclineCd", friendDeclineCd.contains("Friend") && friendDeclineCd.contains("Bob"))
        assertEquals(4, setOf(lureAcceptCd, lureDeclineCd, friendAcceptCd, friendDeclineCd).size)

        // Verify all 11 locales format accept/decline descriptions with both kind and sender name.
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val locales = listOf("", "ar", "de", "es", "fr", "it", "ja", "ko", "pt-BR", "ru", "zh-CN")
        for (tag in locales) {
            val ctx = if (tag.isEmpty()) baseContext else WearLocaleHelper.wrapContextInternal(baseContext, sdkInt = 31, languageTag = tag)
            val kind = ctx.getString(R.string.wear_offer_kind_lure)
            val accept = ctx.getString(R.string.wear_offer_accept_cd, kind, "Alice")
            val decline = ctx.getString(R.string.wear_offer_decline_cd, kind, "Alice")
            assertTrue("Locale '$tag' accept cd missing kind/sender: $accept", accept.contains(kind) && accept.contains("Alice"))
            assertTrue("Locale '$tag' decline cd missing kind/sender: $decline", decline.contains(kind) && decline.contains("Alice"))
            assertNotEquals("Locale '$tag' accept and decline cd must differ", accept, decline)
        }
    }

    @Test
    fun `wear companion screens render cleanly at 200 percent font scale`() {
        val offers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = "offer-scale",
                    kind = WearOfferKind.GROUP_INVITE,
                    fromName = "Second Life Builders Guild",
                    messagePreview = "Join our community",
                    membershipFee = 100,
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
                    snapshot = WearPresenceSnapshot(
                        connected = true,
                        regionName = "Ahern Welcome Area",
                        onlineFriendsCount = 12,
                        unreadImCount = 3,
                        voiceActive = true,
                        voiceMuted = false,
                        presenceStatus = PresenceStatus.ONLINE,
                    ),
                    pendingOffers = offers,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
        composeRule.onNodeWithTag(WearCompanionTestTags.STATUS_BADGE, useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_OFFERS_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_OFFERS_CHIP)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.OFFER_ITEM_PREFIX}offer-scale"))
        composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ITEM_PREFIX}offer-scale")
            .assertIsDisplayed()
            .assertNonInteractiveReadOnlyContainer()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}offer-scale"))
        val acceptNode = composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}offer-scale")
            .assertIsDisplayed()
        val declineNode = composeRule.onNodeWithTag("${WearCompanionTestTags.OFFER_DECLINE_PREFIX}offer-scale")
            .assertIsDisplayed()

        val acceptBounds = acceptNode.getUnclippedBoundsInRoot()
        val declineBounds = declineNode.getUnclippedBoundsInRoot()

        assertBoundsWithinViewportWidth(acceptBounds, maxViewportWidthDp = 227f, label = "offer accept button")
        assertBoundsWithinViewportWidth(declineBounds, maxViewportWidthDp = 227f, label = "offer decline button")
        assertMinimumTouchTarget(acceptNode, label = "offer accept button")
        assertMinimumTouchTarget(declineNode, label = "offer decline button")
        assertNoBoundsOverlap(acceptBounds, declineBounds, firstLabel = "accept", secondLabel = "decline")
        assertTrue(
            "Expected Accept and Decline to stack vertically at fontScale = 2.0f, " +
                "but accept=$acceptBounds decline=$declineBounds",
            declineBounds.top >= acceptBounds.bottom - 0.5.dp,
        )
    }

    private fun assertBoundsWithinViewportWidth(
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

    private fun assertMinimumTouchTarget(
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

    private fun assertNoBoundsOverlap(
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

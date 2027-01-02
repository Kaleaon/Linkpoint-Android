package app.linkpoint.wear

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import app.linkpoint.compose.testsupport.LayoutInteractionMode
import app.linkpoint.compose.testsupport.LayoutInvariantCore
import app.linkpoint.compose.testsupport.LayoutInvariantViolation
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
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
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearQuickRoutineItem
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.LinkpointWearTheme
import app.linkpoint.wear.ui.WearCameraScreen
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearEmotesScreen
import app.linkpoint.wear.ui.WearImReplyScreen
import app.linkpoint.wear.ui.WearLocalChatScreen
import app.linkpoint.wear.ui.WearOffersScreen
import app.linkpoint.wear.ui.WearOutfitsScreen
import app.linkpoint.wear.ui.WearOverviewScreen
import app.linkpoint.wear.ui.WearRadarScreen
import app.linkpoint.wear.ui.WearRoutinesScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WearScreensLayoutInvariantAndSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private enum class WearScreenCase(
        val id: String,
        val displayName: String,
    ) {
        OVERVIEW("wear_overview", "WearOverviewScreen"),
        COMPANION("wear_companion", "WearCompanionScreen"),
        LOCAL_CHAT("wear_local_chat", "WearLocalChatScreen"),
        IM_REPLY("wear_im_reply", "WearImReplyScreen"),
        RADAR("wear_radar", "WearRadarScreen"),
        OFFERS("wear_offers", "WearOffersScreen"),
        CAMERA("wear_camera", "WearCameraScreen"),
        EMOTES("wear_emotes", "WearEmotesScreen"),
        OUTFITS("wear_outfits", "WearOutfitsScreen"),
        ROUTINES("wear_routines", "WearRoutinesScreen"),
    }

    private data class ViewportScaleConfig(
        val name: String,
        val viewportDp: Int,
        val fontScale: Float,
    )

    private val matrixConfigs = listOf(
        ViewportScaleConfig("round_192dp_1x", 192, 1.0f),
        ViewportScaleConfig("round_192dp_1_3x", 192, 1.3f),
        ViewportScaleConfig("round_192dp_2x", 192, 2.0f),
        ViewportScaleConfig("round_227dp_1x", 227, 1.0f),
        ViewportScaleConfig("round_227dp_1_3x", 227, 1.3f),
        ViewportScaleConfig("round_227dp_2x", 227, 2.0f),
    )

    private val snapshotBaseConfigs = listOf(
        ViewportScaleConfig("round_192dp_1x", 192, 1.0f),
        ViewportScaleConfig("round_227dp_1x", 227, 1.0f),
    )

    private val samplePresence = WearPresenceSnapshot(
        connected = true,
        regionName = "Ahern Plaza",
        onlineFriendsCount = 12,
        unreadImCount = 3,
        voiceActive = true,
        voiceMuted = false,
        presenceStatus = PresenceStatus.ONLINE,
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleUnreadIms = WearImUnreadSnapshot(
        threads = listOf(
            WearImPreview(
                peerId = "peer-1",
                peerName = "Alex Resident",
                lastMessagePreview = "Meet at the sandbox platform?",
                unreadCount = 2,
                timestampMs = FIXED_NOW_MS - 30_000L,
            ),
            WearImPreview(
                peerId = "peer-2",
                peerName = "Taylor Linden",
                lastMessagePreview = "Sent the landmark for the concert.",
                unreadCount = 1,
                timestampMs = FIXED_NOW_MS - 120_000L,
            ),
        ),
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleRadar = WearRadarSnapshot(
        avatars = listOf(
            WearNearbyAvatar(
                id = "av-1",
                displayName = "Alex Resident",
                distanceMeters = 8.0,
            ),
            WearNearbyAvatar(
                id = "av-2",
                displayName = "Jordan Explorer",
                distanceMeters = 24.0,
            ),
        ),
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleOffers = WearOffersSnapshot(
        connected = true,
        offers = listOf(
            WearPendingOfferItem(
                id = "offer-1",
                kind = WearOfferKind.LURE,
                fromName = "Alex Resident",
                messagePreview = "Teleport offer to Ahern Sandbox",
                detailLabel = "Ahern Sandbox",
            ),
            WearPendingOfferItem(
                id = "offer-2",
                kind = WearOfferKind.FRIEND,
                fromName = "Sam Builder",
                messagePreview = "Friendship request",
            ),
        ),
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleCamera = WearCameraStatusSnapshot(
        state = WearCameraCaptureState.IDLE,
        activePreset = "behind",
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleLocalChat = WearLocalChatSnapshot(
        messages = listOf(
            WearLocalChatMessage(
                id = 1L,
                senderName = "Alex Resident",
                text = "Welcome to Ahern Plaza!",
                chatType = WearLocalChatType.SAY,
                timestampMs = FIXED_NOW_MS - 15_000L,
            ),
            WearLocalChatMessage(
                id = 2L,
                senderName = "Morgan Whisperer",
                text = "Quick note from nearby stage.",
                chatType = WearLocalChatType.WHISPER,
                timestampMs = FIXED_NOW_MS - 5_000L,
            ),
        ),
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleGestures = WearGesturesSnapshot(
        gestures = listOf(
            WearGestureItem(
                itemId = "gest-1",
                name = "Wave Hello",
                trigger = "/wave",
            ),
            WearGestureItem(
                itemId = "gest-2",
                name = "Victory Cheer",
                trigger = "/cheer",
            ),
        ),
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleOutfits = WearOutfitsSnapshot(
        connected = true,
        outfits = listOf(
            WearSavedOutfitItem(
                folderId = "outfit-1",
                name = "Evening Cyber Jacket",
            ),
            WearSavedOutfitItem(
                folderId = "outfit-2",
                name = "Casual Explorer",
            ),
        ),
        updatedAtMs = FIXED_NOW_MS,
    )

    private val sampleRoutines = WearRoutinesSnapshot(
        runState = WearRoutineRunState.IDLE,
        routines = listOf(
            WearQuickRoutineItem(
                id = "routine-1",
                name = "Stage Arrival",
                stepCount = 3,
            ),
            WearQuickRoutineItem(
                id = "routine-2",
                name = "Quiet Mode",
                stepCount = 2,
            ),
        ),
        updatedAtMs = FIXED_NOW_MS,
    )

    @Composable
    private fun RenderWearScreen(
        screen: WearScreenCase,
        viewportDp: Int,
        fontScale: Float,
    ) {
        val baseDensity = LocalDensity.current
        val baseConfig = LocalConfiguration.current
        val adjustedConfig = Configuration(baseConfig).apply {
            screenWidthDp = viewportDp
            screenHeightDp = viewportDp
            this.fontScale = fontScale
        }
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalConfiguration provides adjustedConfig,
        ) {
            LinkpointWearTheme {
                Box(
                    modifier = Modifier
                        .size(viewportDp.dp)
                        .background(Color.Black)
                        .testTag("wear_snapshot_host_${screen.id}"),
                ) {
                    val listState = rememberTransformingLazyColumnState()
                    when (screen) {
                        WearScreenCase.OVERVIEW -> WearOverviewScreen(
                            norm = samplePresence,
                            unreadIms = sampleUnreadIms,
                            nearbyRadar = sampleRadar,
                            routines = sampleRoutines,
                            pendingOffers = sampleOffers,
                            savedOutfits = sampleOutfits,
                            localChat = sampleLocalChat,
                            activeGestures = sampleGestures,
                            listState = listState,
                            commandFeedback = null,
                            inFlightCommand = null,
                            isSending = false,
                            localUiAudioMuted = false,
                            onToggleLocalUiAudioMuted = {},
                            offWristAwayEnabled = false,
                            offWristSensorAvailable = true,
                            onToggleOffWristAway = {},
                            onCommand = {},
                            onNavigate = {},
                            onRequestTeleportHome = {},
                            modifier = Modifier.fillMaxSize(),
                            nowMs = FIXED_NOW_MS,
                        )

                        WearScreenCase.COMPANION -> WearCompanionScreen(
                            snapshot = samplePresence,
                            onCommand = { WearCommandResult.Sent },
                            modifier = Modifier.fillMaxSize(),
                            unreadIms = sampleUnreadIms,
                            nearbyRadar = sampleRadar,
                            routines = sampleRoutines,
                            cameraStatus = sampleCamera,
                            pendingOffers = sampleOffers,
                            savedOutfits = sampleOutfits,
                            localChat = sampleLocalChat,
                            activeGestures = sampleGestures,
                            nowMs = FIXED_NOW_MS,
                            timeTextOverride = "10:10",
                        )

                        WearScreenCase.LOCAL_CHAT -> WearLocalChatScreen(
                            isConnected = true,
                            regionName = samplePresence.regionName,
                            localChatSnapshot = sampleLocalChat,
                            listState = listState,
                            isSending = false,
                            feedbackBanner = null,
                            onSendLocalChat = {},
                            onOpenEmotes = {},
                            modifier = Modifier.fillMaxSize(),
                        )

                        WearScreenCase.IM_REPLY -> WearImReplyScreen(
                            isConnected = true,
                            unreadIms = sampleUnreadIms,
                            listState = listState,
                            isSending = false,
                            feedbackBanner = null,
                            onSelectThread = {},
                            modifier = Modifier.fillMaxSize(),
                        )

                        WearScreenCase.RADAR -> WearRadarScreen(
                            isConnected = true,
                            radar = sampleRadar,
                            listState = listState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        WearScreenCase.OFFERS -> WearOffersScreen(
                            isConnected = true,
                            offersSnapshot = sampleOffers,
                            listState = listState,
                            isSending = false,
                            feedbackBanner = null,
                            onRespondToOffer = {},
                            modifier = Modifier.fillMaxSize(),
                        )

                        WearScreenCase.CAMERA -> WearCameraScreen(
                            isConnected = true,
                            cameraStatus = sampleCamera,
                            listState = listState,
                            isSending = false,
                            feedbackBanner = null,
                            onCapture = {},
                            modifier = Modifier.fillMaxSize(),
                        )

                        WearScreenCase.EMOTES -> WearEmotesScreen(
                            isConnected = true,
                            gesturesSnapshot = sampleGestures,
                            offWristAwayEnabled = false,
                            offWristSensorAvailable = true,
                            onToggleOffWristAway = {},
                            listState = listState,
                            isSending = false,
                            feedbackBanner = null,
                            onTriggerGesture = {},
                            onSendEmoteChat = {},
                            modifier = Modifier.fillMaxSize(),
                        )

                        WearScreenCase.OUTFITS -> WearOutfitsScreen(
                            isConnected = true,
                            outfitsSnapshot = sampleOutfits,
                            listState = listState,
                            isSending = false,
                            feedbackBanner = null,
                            onWearOutfit = {},
                            modifier = Modifier.fillMaxSize(),
                        )

                        WearScreenCase.ROUTINES -> WearRoutinesScreen(
                            isConnected = true,
                            routinesSnapshot = sampleRoutines,
                            listState = listState,
                            isSending = false,
                            feedbackBanner = null,
                            onRunRoutine = {},
                            onStopRoutine = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }

    private fun sweepScreenInvariants(
        screen: WearScreenCase,
        configs: List<ViewportScaleConfig> = matrixConfigs,
        captureSnapshotsFor: Set<String> = snapshotBaseConfigs.mapTo(mutableSetOf()) { it.name },
    ) {
        val allViolations = mutableListOf<LayoutInvariantViolation>()
        var activeConfig by mutableStateOf<ViewportScaleConfig?>(null)
        composeRule.setContent {
            val cfg = activeConfig
            if (cfg != null) {
                key(screen.id, cfg.name) {
                    RenderWearScreen(
                        screen = screen,
                        viewportDp = cfg.viewportDp,
                        fontScale = cfg.fontScale,
                    )
                }
            }
        }
        for (cfg in configs) {
            activeConfig = cfg
            composeRule.waitForIdle()

            val violations = LayoutInvariantCore.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = screen.id,
                surfaceDisplayName = screen.displayName,
                configName = cfg.name,
                viewportWidthDp = cfg.viewportDp.toFloat(),
                viewportHeightDp = cfg.viewportDp.toFloat(),
                fontScale = cfg.fontScale,
                interactionMode = LayoutInteractionMode.TOUCH,
                checkMidWordWrap = true,
                applyRootTransformScale = true,
                hostRootTagPrefixes = listOf("wear_snapshot_host_"),
            )
            allViolations += violations

            if (cfg.name in captureSnapshotsFor) {
                composeRule.onNodeWithTag("wear_snapshot_host_${screen.id}")
                    .captureRoboImage("src/test/snapshots/${screen.id}_${cfg.name}.png")
            }
        }

        assertTrue(
            "Expected zero layout invariant violations for ${screen.displayName}, got ${allViolations.size}:\n" +
                allViolations.joinToString("\n") { it.formatMessage() },
            allViolations.isEmpty(),
        )
    }

    @Test
    fun wearOverviewScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.OVERVIEW)
    }

    @Test
    fun wearCompanionScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.COMPANION)
    }

    @Test
    fun wearLocalChatScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.LOCAL_CHAT)
    }

    @Test
    fun wearImReplyScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.IM_REPLY)
    }

    @Test
    fun wearRadarScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.RADAR)
    }

    @Test
    fun wearOffersScreenPassesInvariantsAcross192_210_227dpAndSnapshots() {
        val offersConfigs = listOf(
            ViewportScaleConfig("round_192dp_1x", 192, 1.0f),
            ViewportScaleConfig("round_192dp_1_3x", 192, 1.3f),
            ViewportScaleConfig("round_192dp_2x", 192, 2.0f),
            ViewportScaleConfig("round_210dp_1x", 210, 1.0f),
            ViewportScaleConfig("round_210dp_1_3x", 210, 1.3f),
            ViewportScaleConfig("round_210dp_2x", 210, 2.0f),
            ViewportScaleConfig("round_227dp_1x", 227, 1.0f),
            ViewportScaleConfig("round_227dp_1_3x", 227, 1.3f),
            ViewportScaleConfig("round_227dp_2x", 227, 2.0f),
        )
        sweepScreenInvariants(
            screen = WearScreenCase.OFFERS,
            configs = offersConfigs,
            captureSnapshotsFor = setOf("round_192dp_1x", "round_210dp_1x", "round_227dp_1x"),
        )
    }

    @Test
    fun wearCameraScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.CAMERA)
    }

    @Test
    fun wearEmotesScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.EMOTES)
    }

    @Test
    fun wearOutfitsScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.OUTFITS)
    }

    @Test
    fun wearRoutinesScreenPassesInvariantsAndSnapshots() {
        sweepScreenInvariants(WearScreenCase.ROUTINES)
    }

    @Test
    fun singleLineEllipsisSlotsReportValidTextLayoutResultsWithoutUnexpectedClipping() {
        val screensToInspect = listOf(
            WearScreenCase.LOCAL_CHAT to listOf(
                WearCompanionTestTags.LOCAL_CHAT_MODE_CHIP,
                WearCompanionTestTags.LOCAL_CHAT_EMOTES_CHIP,
            ),
            WearScreenCase.EMOTES to listOf(
                "${WearCompanionTestTags.EMOTE_GESTURE_PREFIX}gest-1",
            ),
            WearScreenCase.CAMERA to listOf(
                WearCompanionTestTags.CAMERA_ACTIVE_PRESET_TEXT,
            ),
            WearScreenCase.RADAR to listOf(
                "${WearCompanionTestTags.RADAR_ITEM_PREFIX}av-1",
            ),
        )

        val failures = mutableListOf<String>()
        var activeInspection by mutableStateOf<Pair<WearScreenCase, Int>?>(null)
        composeRule.setContent {
            val current = activeInspection
            if (current != null) {
                val (screen, viewportDp) = current
                key(screen.id, viewportDp) {
                    RenderWearScreen(
                        screen = screen,
                        viewportDp = viewportDp,
                        fontScale = 1.0f,
                    )
                }
            }
        }
        for ((screen, scrollKeys) in screensToInspect) {
            for (viewportDp in listOf(192, 227)) {
                activeInspection = screen to viewportDp
                composeRule.waitForIdle()

                val root = composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
                val textLayoutsChecked = collectTextLayoutChecks(
                    node = root,
                    screenName = "${screen.displayName}@${viewportDp}dp",
                    failures = failures,
                )
                if (textLayoutsChecked == 0) {
                    failures += "${screen.displayName}@${viewportDp}dp: expected at least one GetTextLayoutResult node"
                }

                // Also scroll key items into view on screens with lists so offscreen ellipsis slots are measured.
                val listTag = when (screen) {
                    WearScreenCase.LOCAL_CHAT -> WearCompanionTestTags.LOCAL_CHAT_LIST
                    WearScreenCase.EMOTES -> WearCompanionTestTags.EMOTES_LIST
                    WearScreenCase.CAMERA -> WearCompanionTestTags.CAMERA_LIST
                    WearScreenCase.RADAR -> WearCompanionTestTags.RADAR_LIST
                    else -> null
                }
                if (listTag != null) {
                    for (tag in scrollKeys) {
                        try {
                            composeRule.onNodeWithTag(listTag).performScrollToNode(hasTestTag(tag))
                            composeRule.waitForIdle()
                            val scrolledRoot = composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
                            val scrolledCount = collectTextLayoutChecks(
                                node = scrolledRoot,
                                screenName = "${screen.displayName}@${viewportDp}dp[$tag]",
                                failures = failures,
                            )
                            if (scrolledCount == 0) {
                                failures += "${screen.displayName}@${viewportDp}dp[$tag]: expected GetTextLayoutResult nodes after scroll"
                            }
                        } catch (_: AssertionError) {
                            // Item may already be visible; initial root pass already inspected visible nodes.
                        } catch (_: IllegalArgumentException) {
                            // Non-scrollable or already-visible target.
                        }
                    }
                }
            }
        }

        assertTrue(
            "Single-line ellipsis GetTextLayoutResult verification failed:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    private fun collectTextLayoutChecks(
        node: SemanticsNode,
        screenName: String,
        failures: MutableList<String>,
    ): Int {
        var checked = 0
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        if (action != null && node.size.width > 0 && node.size.height > 0) {
            val results = mutableListOf<TextLayoutResult>()
            val invoked = action(results)
            if (invoked && results.isNotEmpty()) {
                checked += results.size
                val tag = node.config.getOrNull(SemanticsProperties.TestTag) ?: "<untagged>"
                for (layout in results) {
                    if (layout.lineCount <= 0) {
                        failures += "$screenName ($tag): text layout has 0 lines for '${layout.layoutInput.text}'"
                    }
                    if (layout.layoutInput.maxLines == 1 && layout.lineCount > 1) {
                        failures += "$screenName ($tag): maxLines=1 text wrapped to ${layout.lineCount} lines"
                    }
                    val midWordToken = LayoutInvariantCore.findMidWordWrapToken(layout)
                    if (midWordToken != null) {
                        failures += "$screenName ($tag): mid-word wrap detected on token '$midWordToken'"
                    }
                }
            }
        }
        for (child in node.children) {
            checked += collectTextLayoutChecks(child, screenName, failures)
        }
        return checked
    }

    private companion object {
        const val FIXED_NOW_MS: Long = 1_700_000_000_000L
    }
}

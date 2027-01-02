package app.linkpoint.viewer.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.HingeSafeOverlayPaneMetrics
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.TOAST_SWIPE_DISMISS_THRESHOLD_DP
import app.linkpoint.viewer.ui.components.TOAST_SWIPE_DISMISS_VELOCITY_PX_PER_SEC
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.shouldDismissToastSwipe
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import android.view.KeyEvent as AndroidKeyEvent

/**
 * Behavioral unit and Robolectric Compose tests verifying:
 * - Breakpoint viewport height caps (`70vh` phone, `65vh` tablet, `60vh` desktop) and tabletop
 *   `min(paneHeightDp, breakpointCap)` clamping in [RootMainTopOverlayHost] / [TopOverlayStack].
 * - Shared horizontal swipe-to-dismiss on [AlertToastHost] cards (dismiss past threshold,
 *   spring back on short drag).
 * - Root bubble-up `Key.Escape` dismissal order, modal/world-overlay gating, and child-first
 *   precedence in [dispatchRootBubbleKeyEvent] and [dismissTopmostOverlayItem].
 */
@RunWith(RobolectricTestRunner::class)
class TopOverlayHeightSwipeEscapeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun offerQuickReplyToast(
        controller: QuickReplyToastController,
        conversationKey: String,
        title: String,
        text: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val _ = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = conversationKey,
                senderId = UUID.nameUUIDFromBytes(conversationKey.toByteArray()).toString(),
                messageTimestampMs = nowMs,
            ),
            title = title,
            text = text,
            context = QuickReplyToastContext(
                nowMs = nowMs,
                appInForeground = true,
                doNotDisturb = false,
            ),
            replyTargetId = UUID.nameUUIDFromBytes(conversationKey.toByteArray()),
        )
    }

    private fun populateOverflowingTopOverlays(
        app: TestLinkpointApp,
        alertIds: List<String>,
    ) {
        val host = app.host
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()
        host.onScreenCaptured()

        alertIds.forEachIndexed { idx, id ->
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = id,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Group Notice ${idx + 1}: Builders Guild",
                    subtitle = "Weekly Showcase",
                    body = "Long notification body line $idx repeated to ensure the stacked top overlay exceeds the viewport height cap and scrolls internally without covering the full 3D viewport.",
                    timestampMs = 1_700_000_000_000L + idx,
                    modal = false,
                ),
            )
        }
        repeat(4) { idx ->
            offerQuickReplyToast(
                controller = host.quickReplyToasts,
                conversationKey = "im:cap-$idx",
                title = "Resident ${idx + 1}",
                text = "Stacked quick-reply toast message #$idx with enough text to overflow the top overlay stack height cap cleanly.",
            )
        }
    }

    @Test
    fun resolveTopOverlayMaxHeightFractionAndTabletopCapMath() {
        assertEquals(0.70f, resolveTopOverlayMaxHeightFraction(360.dp), 0.0001f)
        assertEquals(0.70f, resolveTopOverlayMaxHeightFraction(599.dp), 0.0001f)
        assertEquals(0.65f, resolveTopOverlayMaxHeightFraction(600.dp), 0.0001f)
        assertEquals(0.65f, resolveTopOverlayMaxHeightFraction(839.dp), 0.0001f)
        assertEquals(0.60f, resolveTopOverlayMaxHeightFraction(840.dp), 0.0001f)
        assertEquals(0.60f, resolveTopOverlayMaxHeightFraction(1280.dp), 0.0001f)

        val flatMetrics = HingeSafeOverlayPaneMetrics(
            safePanePx = ModalSafePanePx(
                leftPx = 0f,
                topPx = 0f,
                widthPx = 720f,
                heightPx = 900f,
                isConstrained = false,
                postureKind = DevicePostureKind.FLAT,
            ),
            paneWidthDp = 720.dp,
            paneHeightDp = 900.dp,
        )
        assertEquals(
            585.dp,
            resolveTopOverlayMaxHeightDp(
                windowWidthDp = 720.dp,
                windowHeightDp = 900.dp,
                overlayMetrics = flatMetrics,
            ),
        )

        val smallerTabletopPane = HingeSafeOverlayPaneMetrics(
            safePanePx = ModalSafePanePx(
                leftPx = 0f,
                topPx = 0f,
                widthPx = 720f,
                heightPx = 440f,
                isConstrained = true,
                postureKind = DevicePostureKind.TABLETOP,
            ),
            paneWidthDp = 720.dp,
            paneHeightDp = 440.dp,
        )
        assertEquals(
            440.dp,
            resolveTopOverlayMaxHeightDp(
                windowWidthDp = 720.dp,
                windowHeightDp = 900.dp,
                overlayMetrics = smallerTabletopPane,
            ),
        )

        val largerTabletopPane = HingeSafeOverlayPaneMetrics(
            safePanePx = ModalSafePanePx(
                leftPx = 0f,
                topPx = 0f,
                widthPx = 720f,
                heightPx = 700f,
                isConstrained = true,
                postureKind = DevicePostureKind.TABLETOP,
            ),
            paneWidthDp = 720.dp,
            paneHeightDp = 700.dp,
        )
        assertEquals(
            585.dp,
            resolveTopOverlayMaxHeightDp(
                windowWidthDp = 720.dp,
                windowHeightDp = 900.dp,
                overlayMetrics = largerTabletopPane,
            ),
        )
    }

    @Test
    fun shouldDismissToastSwipeMatchesSharedThresholds() {
        assertTrue(shouldDismissToastSwipe(offsetPx = 96f, velocityPxPerSec = 0f, dismissThresholdPx = 96f))
        assertTrue(shouldDismissToastSwipe(offsetPx = -100f, velocityPxPerSec = 0f, dismissThresholdPx = 96f))
        assertTrue(
            shouldDismissToastSwipe(
                offsetPx = 24f,
                velocityPxPerSec = TOAST_SWIPE_DISMISS_VELOCITY_PX_PER_SEC,
                dismissThresholdPx = 96f,
            ),
        )
        assertFalse(
            shouldDismissToastSwipe(
                offsetPx = 20f,
                velocityPxPerSec = TOAST_SWIPE_DISMISS_VELOCITY_PX_PER_SEC + 200f,
                dismissThresholdPx = 96f,
            ),
        )
        assertFalse(shouldDismissToastSwipe(offsetPx = 48f, velocityPxPerSec = 100f, dismissThresholdPx = 96f))
        assertEquals(96.dp, TOAST_SWIPE_DISMISS_THRESHOLD_DP)
    }

    @Test
    fun phoneTopOverlayStackCapsHeightAt70vh() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wasDnd = app.host.session.doNotDisturb.value
        val alertIds = listOf("cap-phone-1", "cap-phone-2")
        try {
            composeRule.setContent {
                val privacyShield by app.host.privacyShieldState.collectAsStateWithLifecycle()
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RootMainTopOverlayHost(
                        host = app.host,
                        privacyShield = privacyShield,
                        zenMode = false,
                        shellTopOverlayInsetDp = 0.dp,
                    )
                }
            }
            populateOverflowingTopOverlays(app, alertIds)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("top_overlay_stack").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val bounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            val expectedCapDp = 891.dp * 0.70f
            assertTrue(
                "Phone TopOverlayStack height (${bounds.height}) must not exceed 70vh ($expectedCapDp)",
                bounds.height <= expectedCapDp + 1.dp,
            )
        } finally {
            alertIds.forEach { app.host.dismissAlertToast(it) }
            app.host.quickReplyToasts.clear()
            app.host.dismissPrivacyShieldScreenshotNotice()
            app.host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun tabletTopOverlayStackCapsHeightAt65vh() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wasDnd = app.host.session.doNotDisturb.value
        val alertIds = listOf("cap-tablet-1", "cap-tablet-2")
        try {
            composeRule.setContent {
                val privacyShield by app.host.privacyShieldState.collectAsStateWithLifecycle()
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RootMainTopOverlayHost(
                        host = app.host,
                        privacyShield = privacyShield,
                        zenMode = false,
                        shellTopOverlayInsetDp = 0.dp,
                    )
                }
            }
            populateOverflowingTopOverlays(app, alertIds)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("top_overlay_stack").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val bounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            val expectedCapDp = 900.dp * 0.65f
            assertTrue(
                "Tablet TopOverlayStack height (${bounds.height}) must not exceed 65vh ($expectedCapDp)",
                bounds.height <= expectedCapDp + 1.dp,
            )
        } finally {
            alertIds.forEach { app.host.dismissAlertToast(it) }
            app.host.quickReplyToasts.clear()
            app.host.dismissPrivacyShieldScreenshotNotice()
            app.host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun desktopTopOverlayStackCapsHeightAt60vh() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wasDnd = app.host.session.doNotDisturb.value
        val alertIds = listOf("cap-desktop-1", "cap-desktop-2")
        try {
            composeRule.setContent {
                val privacyShield by app.host.privacyShieldState.collectAsStateWithLifecycle()
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RootMainTopOverlayHost(
                        host = app.host,
                        privacyShield = privacyShield,
                        zenMode = false,
                        shellTopOverlayInsetDp = 0.dp,
                    )
                }
            }
            populateOverflowingTopOverlays(app, alertIds)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("top_overlay_stack").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val bounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            val expectedCapDp = 800.dp * 0.60f
            assertTrue(
                "Desktop TopOverlayStack height (${bounds.height}) must not exceed 60vh ($expectedCapDp)",
                bounds.height <= expectedCapDp + 1.dp,
            )
        } finally {
            alertIds.forEach { app.host.dismissAlertToast(it) }
            app.host.quickReplyToasts.clear()
            app.host.dismissPrivacyShieldScreenshotNotice()
            app.host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun tabletopTopOverlayStackNeverExceedsPaneHeightDp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wasDnd = app.host.session.doNotDisturb.value
        val alertIds = listOf("cap-tabletop-1", "cap-tabletop-2")
        val hinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        lateinit var density: Density

        try {
            composeRule.setContent {
                density = LocalDensity.current
                val privacyShield by app.host.privacyShieldState.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        RootMainTopOverlayHost(
                            host = app.host,
                            privacyShield = privacyShield,
                            zenMode = false,
                            shellTopOverlayInsetDp = 0.dp,
                        )
                    }
                }
            }
            populateOverflowingTopOverlays(app, alertIds)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("top_overlay_stack").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val bounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            val bottomPx = with(density) { bounds.bottom.toPx() }
            assertTrue(
                "Tabletop TopOverlayStack bottom ($bottomPx px) must stay above hinge top (${hinge.top}px)",
                bottomPx <= hinge.top + 1f,
            )
        } finally {
            alertIds.forEach { app.host.dismissAlertToast(it) }
            app.host.quickReplyToasts.clear()
            app.host.dismissPrivacyShieldScreenshotNotice()
            app.host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun alertToastCardSwipesToDismissAndShortDragSpringsBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val toastId = "swipe-alert-1"
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.notificationPresentation.reset()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AlertToastHost(host = host, applyTopInsetPadding = false)
                }
            }
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = toastId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Builders Guild",
                    subtitle = "Group Notice",
                    body = "Weekly showcase starts in 15 minutes at Main Plaza",
                    timestampMs = 1_700_000_000_000L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$toastId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val initialLeft = composeRule.onNodeWithTag("alert_toast_card_$toastId")
                .getUnclippedBoundsInRoot()
                .left

            // Short drag below threshold springs back and does NOT dismiss the alert toast
            composeRule.onNodeWithTag("alert_toast_card_$toastId").performTouchInput {
                down(center)
                moveBy(Offset(x = 24f, y = 0f), delayMillis = 100L)
                up()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("alert_toast_card_$toastId").assertIsDisplayed()
            assertEquals(1, host.activeAlertToasts.value.size)
            val settledLeft = composeRule.onNodeWithTag("alert_toast_card_$toastId")
                .getUnclippedBoundsInRoot()
                .left
            assertEquals(
                "Short drag must spring back to zero offset",
                initialLeft.value,
                settledLeft.value,
                1.5f,
            )

            // Full horizontal swipe past threshold dismisses via host.dismissAlertToast
            composeRule.onNodeWithTag("alert_toast_card_$toastId").performTouchInput {
                swipeRight()
            }
            composeRule.waitForIdle()
            assertTrue(
                "Swiping AlertToastHost card past threshold must dismiss it",
                host.activeAlertToasts.value.isEmpty(),
            )
            composeRule.onNodeWithTag("alert_toast_card_$toastId").assertDoesNotExist()
        } finally {
            host.dismissAlertToast(toastId)
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun escapeKeyDismissesTopOverlaysInDeterministicOrderAndRespectsModalAndWorldOverlayGates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val alertId = "escape-alert-1"
        val restartNotificationId = "escape-restart-1"
        val restartState = RegionRestartState(
            regionName = "Sandbox Plaza",
            restartAtMs = System.currentTimeMillis() + 300_000L,
            rawMessage = "Region will restart in 5 minutes.",
            notificationId = restartNotificationId,
            updatedAtMs = System.currentTimeMillis(),
        )
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()
        host.onScreenCaptured()

        var hasOpenModal by mutableStateOf(true)
        var hasOpenWorldOverlay by mutableStateOf(false)
        var dismissedRestartId by mutableStateOf<String?>(null)
        val audioEvents = mutableListOf<UiInteractionSound>()
        var lastConsumed = false

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                val focusRequester = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    focusRequester.requestFocus()
                }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRequester(focusRequester)
                            .focusable()
                            .onPreviewKeyEvent { keyEvent ->
                                dispatchRootPreviewKeyEvent(
                                    key = keyEvent.key,
                                    type = keyEvent.type,
                                    isCtrlPressed = keyEvent.isCtrlPressed,
                                    isShiftPressed = keyEvent.isShiftPressed,
                                    isAltPressed = keyEvent.isAltPressed,
                                    isMetaPressed = keyEvent.isMetaPressed,
                                    textInputFocused = false,
                                    hasOpenModal = hasOpenModal,
                                    hasOpenWorldOverlay = hasOpenWorldOverlay,
                                    isPersistentRadarMapVisible = false,
                                    floaters = emptyList(),
                                    isDesktopFloatersMode = false,
                                    performUiAudio = { audioEvents += it },
                                    onCyclePersistentPane = {},
                                    onDispatchDesktopMenuAction = {},
                                )
                            }
                            .onKeyEvent { keyEvent ->
                                val currentPrivacy = host.privacyShieldState.value
                                val consumed = dispatchRootBubbleKeyEvent(
                                    keyEvent = keyEvent,
                                    textInputFocused = false,
                                    hasOpenShellModal = hasOpenModal,
                                    hasOpenWorldOverlay = hasOpenWorldOverlay,
                                    isDesktopModeEnabled = false,
                                    performUiAudio = { audioEvents += it },
                                    onActivateMenuBar = {},
                                    hasActiveTopOverlay = hasActiveTopOverlayItem(
                                        host = host,
                                        privacyShield = currentPrivacy,
                                        dismissedRestartId = dismissedRestartId,
                                        regionRestartState = restartState,
                                    ),
                                    onDismissTopOverlay = {
                                        dismissTopmostOverlayItem(
                                            host = host,
                                            privacyShield = currentPrivacy,
                                            dismissedRestartId = dismissedRestartId,
                                            onDismissRestartId = { dismissedRestartId = it },
                                            regionRestartState = restartState,
                                        )
                                    },
                                )
                                lastConsumed = consumed
                                consumed
                            }
                            .testTag("escape_host_root"),
                    ) {
                        RootMainTopOverlayHost(
                            host = host,
                            privacyShield = privacyShield,
                            zenMode = false,
                            shellTopOverlayInsetDp = 0.dp,
                            dismissedRestartId = dismissedRestartId,
                            onDismissRestartId = { dismissedRestartId = it },
                        )
                    }
                }
            }

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Simulator Alert",
                    subtitle = "",
                    body = "Parcel notice",
                    timestampMs = 1_700_000_000_000L,
                    modal = false,
                ),
            )
            offerQuickReplyToast(
                controller = host.quickReplyToasts,
                conversationKey = "im:escape-1",
                title = "Alex Rivera",
                text = "Meet at the sandbox platform?",
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val escapeDown = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ESCAPE))

            // 1. Blocked while hasOpenModal = true
            composeRule.onNodeWithTag("escape_host_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()
            assertFalse("Escape must yield when hasOpenModal is true", lastConsumed)
            assertEquals(1, host.activeAlertToasts.value.size)

            // 2. Blocked while hasOpenWorldOverlay = true
            composeRule.runOnUiThread {
                hasOpenModal = false
                hasOpenWorldOverlay = true
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("escape_host_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()
            assertFalse("Escape must yield when hasOpenWorldOverlay is true", lastConsumed)
            assertEquals(1, host.activeAlertToasts.value.size)

            // 3. Unblocked: deterministic dismissal order:
            //    alert toast -> quick-reply toast -> screenshot banner -> restart banner
            composeRule.runOnUiThread { hasOpenWorldOverlay = false }
            composeRule.waitForIdle()

            // First Escape clears alert toast
            composeRule.onNodeWithTag("escape_host_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()
            assertTrue(lastConsumed)
            assertTrue(host.activeAlertToasts.value.isEmpty())
            assertEquals(1, host.quickReplyToasts.items.value.size)

            // Second Escape clears quick-reply toast
            composeRule.onNodeWithTag("escape_host_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()
            assertTrue(lastConsumed)
            assertTrue(host.quickReplyToasts.items.value.isEmpty())
            assertTrue(host.privacyShieldState.value.screenshotNoticeVisible)

            // Third Escape clears screenshot banner
            composeRule.onNodeWithTag("escape_host_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()
            assertTrue(lastConsumed)
            assertFalse(host.privacyShieldState.value.screenshotNoticeVisible)
            assertEquals(null, dismissedRestartId)

            // Fourth Escape clears dismissible restart banner
            composeRule.onNodeWithTag("escape_host_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()
            assertTrue(lastConsumed)
            assertEquals(restartNotificationId, dismissedRestartId)

            // Fifth Escape does nothing when no active top overlay remains
            composeRule.onNodeWithTag("escape_host_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()
            assertFalse(lastConsumed)
            assertEquals(
                listOf(
                    UiInteractionSound.DRAWER_CLOSE,
                    UiInteractionSound.DRAWER_CLOSE,
                    UiInteractionSound.DRAWER_CLOSE,
                    UiInteractionSound.DRAWER_CLOSE,
                ),
                audioEvents,
            )
        } finally {
            host.dismissAlertToast(alertId)
            host.quickReplyToasts.clear()
            host.dismissPrivacyShieldScreenshotNotice()
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun keypadRightSoftKeyDismissesAllFourTopOverlaysInOrderAndRestoresNonHomeZenAndHomeSoftKeys() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val alertId = "softkey-alert-1"
        val zenAlertId = "softkey-zen-alert-1"
        val homeAlertId = "softkey-home-alert-1"
        val restartNotificationId = "softkey-restart-1"
        val restartState = RegionRestartState(
            regionName = "Sandbox Plaza",
            restartAtMs = System.currentTimeMillis() + 300_000L,
            rawMessage = "Region will restart in 5 minutes.",
            notificationId = restartNotificationId,
            updatedAtMs = System.currentTimeMillis(),
        )
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        val softKeyHost = SoftKeyHost()
        val keypadMode = KeypadModeState(
            hasNoTouchscreen = true,
            hasDpadNavigation = true,
            has12KeyKeyboard = true,
        )
        val audioEvents = mutableListOf<UiInteractionSound>()
        var zenMode by mutableStateOf(false)
        var onHomeTab by mutableStateOf(false)
        var dismissedRestartId by mutableStateOf<String?>(null)
        var activeRestartOverride by mutableStateOf<RegionRestartState?>(restartState)
        var optionsCount = 0
        var backCount = 0
        var zenExitCount = 0

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                CompositionLocalProvider(
                    LocalKeypadMode provides keypadMode,
                    LocalSoftKeyRegistry provides softKeyHost,
                    LocalUiAudioFeedback provides { audioEvents += it },
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        RegisterSoftKeys(
                            left = if (!zenMode) {
                                SoftKeyAction("Options") { optionsCount++ }
                            } else {
                                null
                            },
                            center = SoftKeyAction("Select", legendOnly = true),
                            right = when {
                                zenMode -> SoftKeyAction("Back", allowDuringTextInput = true) { zenExitCount++ }
                                !onHomeTab -> SoftKeyAction("Back", allowDuringTextInput = true) { backCount++ }
                                else -> null
                            },
                        )
                        Box(Modifier.fillMaxSize()) {
                            RootMainTopOverlayHost(
                                host = host,
                                privacyShield = privacyShield,
                                zenMode = zenMode,
                                shellTopOverlayInsetDp = 0.dp,
                                dismissedRestartId = dismissedRestartId,
                                onDismissRestartId = { dismissedRestartId = it },
                                onOpenOptions = if (!zenMode) {
                                    { optionsCount++ }
                                } else {
                                    null
                                },
                                regionRestartStateOverride = activeRestartOverride,
                            )
                            SoftKeyBar(applySystemBarPadding = false)
                        }
                    }
                }
            }

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Simulator Alert",
                    subtitle = "",
                    body = "Parcel notice",
                    timestampMs = 1_700_000_000_000L,
                    modal = false,
                ),
            )
            offerQuickReplyToast(
                controller = host.quickReplyToasts,
                conversationKey = "im:softkey-1",
                title = "Alex Rivera",
                text = "Meet at the sandbox platform?",
            )
            host.onScreenCaptured()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            // Chrome non-home tab: Options preserved on left, Select legend-only center, Dismiss on right
            val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Options")
            val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Select")
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Dismiss")
            assertTrue(softKeyHost.activeEntry.value?.center?.legendOnly == true)
            assertTrue(softKeyHost.activeEntry.value?.right?.allowDuringTextInput == true)

            // Left Soft Key opens shell Options while overlays remain active
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_LEFT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertEquals(1, optionsCount)
            assertEquals(1, host.activeAlertToasts.value.size)

            audioEvents.clear()

            // 1. First Right Soft Key clears alert toast without navigating away
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertTrue(host.activeAlertToasts.value.isEmpty())
            assertEquals(1, host.quickReplyToasts.items.value.size)
            assertEquals(0, backCount)
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Dismiss")

            // 2. Second Right Soft Key clears quick-reply toast
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertTrue(host.quickReplyToasts.items.value.isEmpty())
            assertTrue(host.privacyShieldState.value.screenshotNoticeVisible)
            assertEquals(0, backCount)

            // 3. Third Right Soft Key clears screenshot notice
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertFalse(host.privacyShieldState.value.screenshotNoticeVisible)
            assertEquals(null, dismissedRestartId)
            assertEquals(0, backCount)

            // 4. Fourth Right Soft Key clears dismissible region restart banner and restores non-home Back
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertEquals(restartNotificationId, dismissedRestartId)
            assertEquals(0, backCount)
            assertEquals(
                listOf(
                    UiInteractionSound.DRAWER_CLOSE,
                    UiInteractionSound.DRAWER_CLOSE,
                    UiInteractionSound.DRAWER_CLOSE,
                    UiInteractionSound.DRAWER_CLOSE,
                ),
                audioEvents,
            )
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")

            // Pressing Right Soft Key now invokes the underlying non-home Back action
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertEquals(1, backCount)

            // Zen mode: left is null, right dismisses overlay without exiting Zen, then restores Zen Back
            composeRule.runOnUiThread {
                activeRestartOverride = null
                zenMode = true
            }
            composeRule.waitForIdle()
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = zenAlertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Zen Alert",
                    subtitle = "",
                    body = "Incoming notice in Zen mode",
                    timestampMs = 1_700_000_000_100L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$zenAlertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("")
            val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Select")
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Dismiss")
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertTrue(host.activeAlertToasts.value.isEmpty())
            assertEquals(0, zenExitCount)
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertEquals(1, zenExitCount)

            // Home tab: right is null underneath, becomes Dismiss while toast is active, restores to empty
            composeRule.runOnUiThread {
                zenMode = false
                onHomeTab = true
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("")
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = homeAlertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Home Alert",
                    subtitle = "",
                    body = "Incoming notice on Home tab",
                    timestampMs = 1_700_000_000_200L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$homeAlertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Dismiss")
            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        AndroidKeyEvent.KEYCODE_SOFT_RIGHT,
                        AndroidKeyEvent.ACTION_DOWN,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertTrue(host.activeAlertToasts.value.isEmpty())
            val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("")
        } finally {
            host.dismissAlertToast(alertId)
            host.dismissAlertToast(zenAlertId)
            host.dismissAlertToast(homeAlertId)
            host.quickReplyToasts.clear()
            host.dismissPrivacyShieldScreenshotNotice()
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun escapeTriggersFocusedDesktopInlineChatInputBeforeRootTopOverlayDismissal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val alertId = "escape-inline-chat-alert-1"
        host.session.setDoNotDisturb(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        var chatValue by mutableStateOf("hello world")
        var returnedFocusToViewportCount = 0
        var dismissedRestartId by mutableStateOf<String?>(null)
        val rootFocusRequester = FocusRequester()

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRequester(rootFocusRequester)
                            .focusable()
                            .onPreviewKeyEvent { keyEvent ->
                                dispatchRootPreviewKeyEvent(
                                    key = keyEvent.key,
                                    type = keyEvent.type,
                                    isCtrlPressed = keyEvent.isCtrlPressed,
                                    isShiftPressed = keyEvent.isShiftPressed,
                                    isAltPressed = keyEvent.isAltPressed,
                                    isMetaPressed = keyEvent.isMetaPressed,
                                    textInputFocused = true,
                                    hasOpenModal = false,
                                    hasOpenWorldOverlay = false,
                                    isPersistentRadarMapVisible = false,
                                    floaters = emptyList(),
                                    isDesktopFloatersMode = true,
                                    performUiAudio = {},
                                    onCyclePersistentPane = {},
                                    onDispatchDesktopMenuAction = {},
                                )
                            }
                            .onKeyEvent { keyEvent ->
                                val currentPrivacy = host.privacyShieldState.value
                                dispatchRootBubbleKeyEvent(
                                    keyEvent = keyEvent,
                                    textInputFocused = true,
                                    hasOpenShellModal = false,
                                    hasOpenWorldOverlay = false,
                                    isDesktopModeEnabled = true,
                                    performUiAudio = {},
                                    onActivateMenuBar = {},
                                    hasActiveTopOverlay = hasActiveTopOverlayItem(
                                        host = host,
                                        privacyShield = currentPrivacy,
                                        dismissedRestartId = dismissedRestartId,
                                    ),
                                    onDismissTopOverlay = {
                                        dismissTopmostOverlayItem(
                                            host = host,
                                            privacyShield = currentPrivacy,
                                            dismissedRestartId = dismissedRestartId,
                                            onDismissRestartId = { dismissedRestartId = it },
                                        )
                                    },
                                )
                            }
                            .testTag("escape_inline_chat_root"),
                    ) {
                        DesktopInlineChatInput(
                            value = chatValue,
                            onValueChange = { chatValue = it },
                            onSubmit = {},
                            minWidth = 180.dp,
                            maxWidth = 320.dp,
                            height = 40.dp,
                            modifier = Modifier.align(Alignment.BottomCenter),
                            onReturnFocusToViewport = {
                                returnedFocusToViewportCount++
                                rootFocusRequester.requestFocus()
                            },
                        )
                        RootMainTopOverlayHost(
                            host = host,
                            privacyShield = privacyShield,
                            zenMode = false,
                            shellTopOverlayInsetDp = 0.dp,
                            dismissedRestartId = dismissedRestartId,
                            onDismissRestartId = { dismissedRestartId = it },
                        )
                    }
                }
            }

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Alert",
                    subtitle = "",
                    body = "Parcel notice",
                    timestampMs = 1_700_000_001_000L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("desktop_taskbar_chat_input").performClick()
            composeRule.waitForIdle()

            val escapeDown = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ESCAPE))
            composeRule.onNodeWithTag("desktop_taskbar_chat_input").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertEquals(1, returnedFocusToViewportCount)
            assertEquals("Alert toast must remain visible after child handles Escape", 1, host.activeAlertToasts.value.size)

            composeRule.onNodeWithTag("escape_inline_chat_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertTrue("Second unhandled Escape must bubble up to dismiss alert toast", host.activeAlertToasts.value.isEmpty())
        } finally {
            host.dismissAlertToast(alertId)
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun escapeTriggersFocusedWorldChatBarBeforeRootTopOverlayDismissal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val alertId = "escape-world-chat-alert-1"
        host.session.setDoNotDisturb(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        var chatDismissedCount = 0
        var dismissedRestartId by mutableStateOf<String?>(null)
        val rootFocusRequester = FocusRequester()
        val chatFocusRequester = FocusRequester()

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusRequester(rootFocusRequester)
                                .focusable()
                                .onPreviewKeyEvent { keyEvent ->
                                    dispatchRootPreviewKeyEvent(
                                        key = keyEvent.key,
                                        type = keyEvent.type,
                                        isCtrlPressed = keyEvent.isCtrlPressed,
                                        isShiftPressed = keyEvent.isShiftPressed,
                                        isAltPressed = keyEvent.isAltPressed,
                                        isMetaPressed = keyEvent.isMetaPressed,
                                        textInputFocused = host.worldInput.textInputFocused,
                                        hasOpenModal = false,
                                        hasOpenWorldOverlay = false,
                                        isPersistentRadarMapVisible = false,
                                        floaters = emptyList(),
                                        isDesktopFloatersMode = false,
                                        performUiAudio = {},
                                        onCyclePersistentPane = {},
                                        onDispatchDesktopMenuAction = {},
                                    )
                                }
                                .onKeyEvent { keyEvent ->
                                    val currentPrivacy = host.privacyShieldState.value
                                    dispatchRootBubbleKeyEvent(
                                        keyEvent = keyEvent,
                                        textInputFocused = host.worldInput.textInputFocused,
                                        hasOpenShellModal = false,
                                        hasOpenWorldOverlay = false,
                                        isDesktopModeEnabled = false,
                                        performUiAudio = {},
                                        onActivateMenuBar = {},
                                        hasActiveTopOverlay = hasActiveTopOverlayItem(
                                            host = host,
                                            privacyShield = currentPrivacy,
                                            dismissedRestartId = dismissedRestartId,
                                        ),
                                        onDismissTopOverlay = {
                                            dismissTopmostOverlayItem(
                                                host = host,
                                                privacyShield = currentPrivacy,
                                                dismissedRestartId = dismissedRestartId,
                                                onDismissRestartId = { dismissedRestartId = it },
                                            )
                                        },
                                    )
                                }
                                .testTag("escape_world_chat_root"),
                        ) {
                            WorldChatBar(
                                host = host,
                                focusRequester = chatFocusRequester,
                                onOpenFullChat = {},
                                modifier = Modifier.align(Alignment.BottomCenter),
                                onDismissed = {
                                    chatDismissedCount++
                                    rootFocusRequester.requestFocus()
                                },
                            )
                            RootMainTopOverlayHost(
                                host = host,
                                privacyShield = privacyShield,
                                zenMode = false,
                                shellTopOverlayInsetDp = 0.dp,
                                dismissedRestartId = dismissedRestartId,
                                onDismissRestartId = { dismissedRestartId = it },
                            )
                        }
                    }
                }
            }

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Alert",
                    subtitle = "",
                    body = "Parcel notice",
                    timestampMs = 1_700_000_002_000L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("world_chat_input").performClick()
            composeRule.waitForIdle()

            val escapeDown = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ESCAPE))
            composeRule.onNodeWithTag("world_chat_input").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertTrue("WorldChatBar Escape handler must run before Root", chatDismissedCount >= 1)
            assertEquals("Alert toast must remain visible after WorldChatBar handles Escape", 1, host.activeAlertToasts.value.size)

            composeRule.onNodeWithTag("escape_world_chat_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertTrue("Second unhandled Escape must bubble up to dismiss alert toast", host.activeAlertToasts.value.isEmpty())
        } finally {
            host.dismissAlertToast(alertId)
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun escapeTriggersFocusedTranscriptSearchBeforeRootTopOverlayDismissal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val alertId = "escape-transcript-search-alert-1"
        host.session.setDoNotDisturb(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        var searchOpen by mutableStateOf(true)
        var dismissedRestartId by mutableStateOf<String?>(null)
        val searchFocusRequester = FocusRequester()

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) {
                    searchFocusRequester.requestFocus()
                }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onPreviewKeyEvent { keyEvent ->
                                dispatchRootPreviewKeyEvent(
                                    key = keyEvent.key,
                                    type = keyEvent.type,
                                    isCtrlPressed = keyEvent.isCtrlPressed,
                                    isShiftPressed = keyEvent.isShiftPressed,
                                    isAltPressed = keyEvent.isAltPressed,
                                    isMetaPressed = keyEvent.isMetaPressed,
                                    textInputFocused = searchOpen,
                                    hasOpenModal = false,
                                    hasOpenWorldOverlay = false,
                                    isPersistentRadarMapVisible = false,
                                    floaters = emptyList(),
                                    isDesktopFloatersMode = false,
                                    performUiAudio = {},
                                    onCyclePersistentPane = {},
                                    onDispatchDesktopMenuAction = {},
                                )
                            }
                            .onKeyEvent { keyEvent ->
                                val currentPrivacy = host.privacyShieldState.value
                                dispatchRootBubbleKeyEvent(
                                    keyEvent = keyEvent,
                                    textInputFocused = searchOpen,
                                    hasOpenShellModal = false,
                                    hasOpenWorldOverlay = false,
                                    isDesktopModeEnabled = false,
                                    performUiAudio = {},
                                    onActivateMenuBar = {},
                                    hasActiveTopOverlay = hasActiveTopOverlayItem(
                                        host = host,
                                        privacyShield = currentPrivacy,
                                        dismissedRestartId = dismissedRestartId,
                                    ),
                                    onDismissTopOverlay = {
                                        dismissTopmostOverlayItem(
                                            host = host,
                                            privacyShield = currentPrivacy,
                                            dismissedRestartId = dismissedRestartId,
                                            onDismissRestartId = { dismissedRestartId = it },
                                        )
                                    },
                                )
                            },
                    ) {
                        Column(
                            modifier = Modifier
                                .size(240.dp)
                                .transcriptSearchKeyShortcuts(
                                    isOpen = searchOpen,
                                    onOpen = { searchOpen = true },
                                    onClose = { searchOpen = false },
                                )
                                .focusRequester(searchFocusRequester)
                                .focusable()
                                .testTag("transcript_search_focus_host"),
                        ) {}
                        RootMainTopOverlayHost(
                            host = host,
                            privacyShield = privacyShield,
                            zenMode = false,
                            shellTopOverlayInsetDp = 0.dp,
                            dismissedRestartId = dismissedRestartId,
                            onDismissRestartId = { dismissedRestartId = it },
                        )
                    }
                }
            }

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Alert",
                    subtitle = "",
                    body = "Parcel notice",
                    timestampMs = 1_700_000_003_000L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val escapeDown = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ESCAPE))
            composeRule.onNodeWithTag("transcript_search_focus_host").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertFalse("TranscriptSearch must close on first Escape", searchOpen)
            assertEquals("Alert toast must remain visible after TranscriptSearch closes", 1, host.activeAlertToasts.value.size)

            composeRule.onNodeWithTag("transcript_search_focus_host").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertTrue("Second unhandled Escape must bubble up to dismiss alert toast", host.activeAlertToasts.value.isEmpty())
        } finally {
            host.dismissAlertToast(alertId)
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun escapeDismissesFocusedQuickReplyCardBeforeAlertToastInRootTopOverlay() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val alertId = "escape-quick-reply-alert-1"
        val conversationKey = "im:focused-quick-reply"
        host.session.setDoNotDisturb(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        var dismissedRestartId by mutableStateOf<String?>(null)
        val rootFocusRequester = FocusRequester()

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRequester(rootFocusRequester)
                            .focusable()
                            .onPreviewKeyEvent { keyEvent ->
                                dispatchRootPreviewKeyEvent(
                                    key = keyEvent.key,
                                    type = keyEvent.type,
                                    isCtrlPressed = keyEvent.isCtrlPressed,
                                    isShiftPressed = keyEvent.isShiftPressed,
                                    isAltPressed = keyEvent.isAltPressed,
                                    isMetaPressed = keyEvent.isMetaPressed,
                                    textInputFocused = false,
                                    hasOpenModal = false,
                                    hasOpenWorldOverlay = false,
                                    isPersistentRadarMapVisible = false,
                                    floaters = emptyList(),
                                    isDesktopFloatersMode = false,
                                    performUiAudio = {},
                                    onCyclePersistentPane = {},
                                    onDispatchDesktopMenuAction = {},
                                )
                            }
                            .onKeyEvent { keyEvent ->
                                val currentPrivacy = host.privacyShieldState.value
                                dispatchRootBubbleKeyEvent(
                                    keyEvent = keyEvent,
                                    textInputFocused = false,
                                    hasOpenShellModal = false,
                                    hasOpenWorldOverlay = false,
                                    isDesktopModeEnabled = false,
                                    performUiAudio = {},
                                    onActivateMenuBar = {},
                                    hasActiveTopOverlay = hasActiveTopOverlayItem(
                                        host = host,
                                        privacyShield = currentPrivacy,
                                        dismissedRestartId = dismissedRestartId,
                                    ),
                                    onDismissTopOverlay = {
                                        dismissTopmostOverlayItem(
                                            host = host,
                                            privacyShield = currentPrivacy,
                                            dismissedRestartId = dismissedRestartId,
                                            onDismissRestartId = { dismissedRestartId = it },
                                        )
                                    },
                                )
                            }
                            .testTag("escape_quick_reply_root"),
                    ) {
                        RootMainTopOverlayHost(
                            host = host,
                            privacyShield = privacyShield,
                            zenMode = false,
                            shellTopOverlayInsetDp = 0.dp,
                            dismissedRestartId = dismissedRestartId,
                            onDismissRestartId = { dismissedRestartId = it },
                        )
                    }
                }
            }

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Alert",
                    subtitle = "",
                    body = "Parcel notice",
                    timestampMs = 1_700_000_004_000L,
                    modal = false,
                ),
            )
            offerQuickReplyToast(
                controller = host.quickReplyToasts,
                conversationKey = conversationKey,
                title = "Alex Rivera",
                text = "Ready to teleport?",
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithTag("quick_reply_toggle_$conversationKey").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("quick_reply_toggle_$conversationKey").performClick()
            composeRule.waitForIdle()

            val escapeDown = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ESCAPE))
            composeRule.onNodeWithTag("quick_reply_toast_$conversationKey").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertTrue("Focused quick-reply card must dismiss on first Escape", host.quickReplyToasts.items.value.isEmpty())
            assertEquals("Alert toast must remain visible when focused quick-reply card consumes Escape", 1, host.activeAlertToasts.value.size)

            composeRule.runOnUiThread {
                rootFocusRequester.requestFocus()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("escape_quick_reply_root").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertTrue("Second unhandled Escape must bubble up to dismiss alert toast", host.activeAlertToasts.value.isEmpty())
        } finally {
            host.dismissAlertToast(alertId)
            host.quickReplyToasts.clear()
            host.session.setDoNotDisturb(wasDnd)
        }
    }

    @Test
    fun escapeExitsDpadCaptureBeforeRootTopOverlayDismissal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDnd = host.session.doNotDisturb.value
        val alertId = "escape-dpad-capture-alert-1"
        host.session.setDoNotDisturb(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        var captureActive by mutableStateOf(false)
        var exitCaptureCount = 0
        var dismissedRestartId by mutableStateOf<String?>(null)
        val controlFocusRequester = FocusRequester()

        try {
            composeRule.setContent {
                val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) {
                    controlFocusRequester.requestFocus()
                }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onPreviewKeyEvent { keyEvent ->
                                dispatchRootPreviewKeyEvent(
                                    key = keyEvent.key,
                                    type = keyEvent.type,
                                    isCtrlPressed = keyEvent.isCtrlPressed,
                                    isShiftPressed = keyEvent.isShiftPressed,
                                    isAltPressed = keyEvent.isAltPressed,
                                    isMetaPressed = keyEvent.isMetaPressed,
                                    textInputFocused = false,
                                    hasOpenModal = false,
                                    hasOpenWorldOverlay = false,
                                    isPersistentRadarMapVisible = false,
                                    floaters = emptyList(),
                                    isDesktopFloatersMode = false,
                                    performUiAudio = {},
                                    onCyclePersistentPane = {},
                                    onDispatchDesktopMenuAction = {},
                                )
                            }
                            .onKeyEvent { keyEvent ->
                                val currentPrivacy = host.privacyShieldState.value
                                dispatchRootBubbleKeyEvent(
                                    keyEvent = keyEvent,
                                    textInputFocused = false,
                                    hasOpenShellModal = false,
                                    hasOpenWorldOverlay = false,
                                    isDesktopModeEnabled = false,
                                    performUiAudio = {},
                                    onActivateMenuBar = {},
                                    hasActiveTopOverlay = hasActiveTopOverlayItem(
                                        host = host,
                                        privacyShield = currentPrivacy,
                                        dismissedRestartId = dismissedRestartId,
                                    ),
                                    onDismissTopOverlay = {
                                        dismissTopmostOverlayItem(
                                            host = host,
                                            privacyShield = currentPrivacy,
                                            dismissedRestartId = dismissedRestartId,
                                            onDismissRestartId = { dismissedRestartId = it },
                                        )
                                    },
                                )
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .focusRequester(controlFocusRequester)
                                .linkpointDpadCapture(
                                    onCaptureChanged = { captureActive = it },
                                    onExitCapture = { exitCaptureCount++ },
                                    onCapturedKeyEvent = { true },
                                )
                                .focusable()
                                .testTag("dpad_capture_control"),
                        )
                        RootMainTopOverlayHost(
                            host = host,
                            privacyShield = privacyShield,
                            zenMode = false,
                            shellTopOverlayInsetDp = 0.dp,
                            dismissedRestartId = dismissedRestartId,
                            onDismissRestartId = { dismissedRestartId = it },
                        )
                    }
                }
            }

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Alert",
                    subtitle = "",
                    body = "Parcel notice",
                    timestampMs = 1_700_000_005_000L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_card_$alertId").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val enterDown = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_CENTER))
            composeRule.onNodeWithTag("dpad_capture_control").performKeyPress(enterDown)
            composeRule.waitForIdle()
            assertTrue("Control must enter D-pad capture mode", captureActive)

            val escapeDown = KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_ESCAPE))
            composeRule.onNodeWithTag("dpad_capture_control").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertFalse("First Escape must exit D-pad capture mode", captureActive)
            assertEquals(1, exitCaptureCount)
            assertEquals("Alert toast must remain visible after exiting D-pad capture", 1, host.activeAlertToasts.value.size)

            composeRule.onNodeWithTag("dpad_capture_control").performKeyPress(escapeDown)
            composeRule.waitForIdle()

            assertTrue("Second unhandled Escape must bubble up to dismiss alert toast", host.activeAlertToasts.value.isEmpty())
        } finally {
            host.dismissAlertToast(alertId)
            host.session.setDoNotDisturb(wasDnd)
        }
    }
}

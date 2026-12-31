package app.linkpoint.viewer.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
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
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HingeSafeOverlayPaneMetrics
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.TOAST_SWIPE_DISMISS_THRESHOLD_DP
import app.linkpoint.viewer.ui.components.TOAST_SWIPE_DISMISS_VELOCITY_PX_PER_SEC
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.shouldDismissToastSwipe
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
 * - Root `Key.Escape` dismissal order and modal/world-overlay gating in
 *   [dispatchRootPreviewKeyEvent] and [dismissTopmostOverlayItem].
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
                                val currentPrivacy = host.privacyShieldState.value
                                val consumed = dispatchRootPreviewKeyEvent(
                                    key = keyEvent.key,
                                    type = keyEvent.type,
                                    isCtrlPressed = keyEvent.isCtrlPressed,
                                    isShiftPressed = keyEvent.isShiftPressed,
                                    isAltPressed = keyEvent.isAltPressed,
                                    textInputFocused = false,
                                    hasOpenModal = hasOpenModal,
                                    hasOpenWorldOverlay = hasOpenWorldOverlay,
                                    isPersistentRadarMapVisible = false,
                                    floaters = emptyList(),
                                    isDesktopFloatersMode = false,
                                    performUiAudio = { audioEvents += it },
                                    onCyclePersistentPane = {},
                                    onDispatchDesktopMenuAction = {},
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
}

package app.linkpoint.viewer.ui.components

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AutoPilotFloatingChip
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.HingeSafeOverlayHorizontalAnchor
import app.linkpoint.viewer.ui.HingeSafeOverlayVerticalAnchor
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.McpApprovalOverlayCard
import app.linkpoint.viewer.ui.OfflineOutboxReadyBanner
import app.linkpoint.viewer.ui.TopOverlayStack
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.crystal.TeleportModalSheetContent
import app.linkpoint.viewer.ui.resolveMinHingeGapDp
import app.linkpoint.viewer.ui.safeAreaChromePadding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [HingeSafeOverlayFrame], [TopOverlayStack],
 * [QuickReplyToastHost], [OfflineOutboxReadyBanner], [AutoPilotFloatingChip], and
 * [LinkpointSnackbarHost] stay clear of vertical and horizontal hinges in `BOOK` (LTR/RTL) and
 * `TABLETOP` postures, preserve drafts/focus across live posture changes, and pass touches outside
 * visible card bounds through to the screen below.
 */
@RunWith(RobolectricTestRunner::class)
class HingeSafeOverlayFrameComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertDisjointFromBookHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hingeBoundsPx: HingeBoundsPx,
        posture: WindowPostureState,
        layoutDirection: LayoutDirection,
    ) {
        val leftPx = with(density) { boundsDp.left.toPx() }
        val topPx = with(density) { boundsDp.top.toPx() }
        val rightPx = with(density) { boundsDp.right.toPx() }
        val bottomPx = with(density) { boundsDp.bottom.toPx() }

        assertTrue("$label must have positive width (got ${rightPx - leftPx}px)", rightPx > leftPx)
        assertTrue("$label must have positive height (got ${bottomPx - topPx}px)", bottomPx > topPx)

        val minGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val rawGap = (hingeBoundsPx.right - hingeBoundsPx.left).toFloat().coerceAtLeast(0f)
        val effectiveGap = maxOf(rawGap, minGapPx)
        val midpoint = (hingeBoundsPx.left + hingeBoundsPx.right) * 0.5f
        val safeGapStart = if (rawGap < effectiveGap) midpoint - effectiveGap * 0.5f else hingeBoundsPx.left.toFloat()
        val safeGapEnd = safeGapStart + effectiveGap

        if (layoutDirection == LayoutDirection.Rtl) {
            assertTrue(
                "$label in BOOK RTL must stay left of hinge gap (rightPx=$rightPx, safeGapStart=$safeGapStart)",
                rightPx <= safeGapStart + 1f,
            )
        } else {
            assertTrue(
                "$label in BOOK LTR must stay right of hinge gap (leftPx=$leftPx, safeGapEnd=$safeGapEnd)",
                leftPx >= safeGapEnd - 1f,
            )
        }
    }

    private fun offerQuickReplyToast(
        controller: QuickReplyToastController,
        conversationKey: String,
        title: String,
        text: String,
        peerId: UUID = UUID.randomUUID(),
    ) {
        val nowMs = System.currentTimeMillis()
        val _ = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = conversationKey,
                senderId = peerId.toString(),
                messageTimestampMs = nowMs,
            ),
            title = title,
            text = text,
            context = QuickReplyToastContext(
                appInForeground = true,
                doNotDisturb = false,
                nowMs = nowMs,
            ),
            replyTargetId = peerId,
            replyPeerName = title,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun topOverlayStackAndQuickReplyAvoidVerticalHingeInBookLtrAndRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val conversationKey = "im:book-test"
        offerQuickReplyToast(
            controller = app.host.quickReplyToasts,
            conversationKey = conversationKey,
            title = "Ada Resident",
            text = "Meet at the sandbox?",
        )

        val hinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        try {
            composeRule.setContent {
                density = LocalDensity.current
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            HingeSafeOverlayFrame(
                                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                                paneContentAlignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize(),
                            ) { overlayMetrics ->
                                TopOverlayStack(
                                    host = app.host,
                                    privacyShield = PrivacyShieldState(),
                                    maxHeightDp = if (
                                        overlayMetrics.isConstrained &&
                                        overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                                    ) {
                                        overlayMetrics.paneHeightDp
                                    } else {
                                        Dp.Unspecified
                                    },
                                )
                            }
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_reply_toggle_$conversationKey").performClick()
            composeRule.waitForIdle()
            val ltrStackBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge(
                "TopOverlayStack BOOK LTR",
                ltrStackBounds,
                density,
                hinge,
                bookPosture,
                LayoutDirection.Ltr,
            )
            val ltrFieldBounds = composeRule.onNodeWithTag("quick_reply_field_$conversationKey").getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge(
                "QuickReply field BOOK LTR",
                ltrFieldBounds,
                density,
                hinge,
                bookPosture,
                LayoutDirection.Ltr,
            )

            composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
            composeRule.waitForIdle()
            val rtlStackBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge(
                "TopOverlayStack BOOK RTL",
                rtlStackBounds,
                density,
                hinge,
                bookPosture,
                LayoutDirection.Rtl,
            )
            val rtlFieldBounds = composeRule.onNodeWithTag("quick_reply_field_$conversationKey").getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge(
                "QuickReply field BOOK RTL",
                rtlFieldBounds,
                density,
                hinge,
                bookPosture,
                LayoutDirection.Rtl,
            )
        } finally {
            app.host.quickReplyToasts.clear()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun topOverlayStackCapsHeightToUpperPaneInTabletopPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        offerQuickReplyToast(
            controller = app.host.quickReplyToasts,
            conversationKey = "im:tabletop-1",
            title = "Resident One",
            text = "First stacked quick reply message with plenty of text to take vertical height.",
        )
        offerQuickReplyToast(
            controller = app.host.quickReplyToasts,
            conversationKey = "im:tabletop-2",
            title = "Resident Two",
            text = "Second stacked quick reply message that pushes the stack toward the crease.",
        )
        offerQuickReplyToast(
            controller = app.host.quickReplyToasts,
            conversationKey = "im:tabletop-3",
            title = "Resident Three",
            text = "Third stacked quick reply message verifying upper-pane height cap in tabletop mode.",
        )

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
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            HingeSafeOverlayFrame(
                                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                                paneContentAlignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize(),
                            ) { overlayMetrics ->
                                TopOverlayStack(
                                    host = app.host,
                                    privacyShield = PrivacyShieldState(),
                                    maxHeightDp = if (
                                        overlayMetrics.isConstrained &&
                                        overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                                    ) {
                                        overlayMetrics.paneHeightDp
                                    } else {
                                        Dp.Unspecified
                                    },
                                )
                            }
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val stackBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            val bottomPx = with(density) { stackBounds.bottom.toPx() }
            assertTrue(
                "TopOverlayStack bottom ($bottomPx px) must stay above tabletop hinge top (${hinge.top}px)",
                bottomPx <= hinge.top + 1f,
            )
        } finally {
            app.host.quickReplyToasts.clear()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun quickReplyDraftAndFocusSurviveLivePostureTransitions() {
        val controller = QuickReplyToastController()
        val conversationKey = "im:live-transition"
        offerQuickReplyToast(
            controller = controller,
            conversationKey = conversationKey,
            title = "Kai Resident",
            text = "Still coming over?",
        )

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                            paneContentAlignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            QuickReplyToastHost(
                                controller = controller,
                                onSend = { _, _ -> QuickReplySendResult.Sent },
                                onOpen = {},
                                applyTopInsetPadding = false,
                            )
                        }
                    }
                }
            }
        }

        val fieldTag = "quick_reply_field_$conversationKey"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_reply_toggle_$conversationKey").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(fieldTag).performClick()
        composeRule.onNodeWithTag(fieldTag).performTextInput("On my way!")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(fieldTag).assertIsFocused()
        val _ = composeRule.onNodeWithTag(fieldTag).assertTextContains("On my way!")

        // FLAT -> BOOK: draft and focus must survive
        composeRule.runOnUiThread { posture = bookPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(fieldTag).assertIsFocused()
        val _ = composeRule.onNodeWithTag(fieldTag).assertTextContains("On my way!")

        // BOOK -> TABLETOP: draft and focus must survive
        composeRule.runOnUiThread { posture = tabletopPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(fieldTag).assertIsFocused()
        val _ = composeRule.onNodeWithTag(fieldTag).assertTextContains("On my way!")

        // TABLETOP -> FLAT: draft and focus must survive
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(fieldTag).assertIsFocused()
        val _ = composeRule.onNodeWithTag(fieldTag).assertTextContains("On my way!")
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun offlineOutboxBannerAndAutoPilotChipAvoidHingeAndAllowTouchPassThrough() {
        val hinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var showChip by mutableStateOf(false)
        var backgroundClicks by mutableIntStateOf(0)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        ThemedButton(
                            onClick = { backgroundClicks++ },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .testTag("underlying_screen_button"),
                        ) {
                            Text("Underlying Action")
                        }
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                            paneContentAlignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (!showChip) {
                                OfflineOutboxReadyBanner(
                                    pendingCount = 3,
                                    onReview = {},
                                    onDismiss = {},
                                )
                            } else {
                                AutoPilotFloatingChip(
                                    autoPilot = AutoPilotState.WalkingTo(
                                        label = "Sandbox Plaza",
                                        targetX = 128f,
                                        targetY = 128f,
                                        targetZ = 25f,
                                        distanceMeters = 42f,
                                    ),
                                    onStop = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bannerLtr = composeRule.onNodeWithTag("offline_outbox_ready_banner").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "OfflineOutboxReadyBanner BOOK LTR",
            bannerLtr,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // Touches outside visible banner bounds must pass through to underlying screen
        val _ = composeRule.onNodeWithTag("underlying_screen_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, backgroundClicks)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val bannerRtl = composeRule.onNodeWithTag("offline_outbox_ready_banner").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "OfflineOutboxReadyBanner BOOK RTL",
            bannerRtl,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Rtl,
        )

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            showChip = true
        }
        composeRule.waitForIdle()
        val chipLtr = composeRule.onNodeWithTag("autopilot_status_banner").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "AutoPilotFloatingChip BOOK LTR",
            chipLtr,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val chipRtl = composeRule.onNodeWithTag("autopilot_status_banner").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "AutoPilotFloatingChip BOOK RTL",
            chipRtl,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Rtl,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun linkpointSnackbarHostAvoidsVerticalHingeInBookLtrRtlAndStartRailOffsetScaffold() {
        val hinge = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 1200)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var showStartRail by mutableStateOf(false)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            val snackbarHostState = remember { SnackbarHostState() }
            LaunchedEffect(Unit) {
                val _ = snackbarHostState.showSnackbar(
                    message = "Landmark removed",
                    actionLabel = "Undo",
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (showStartRail) {
                            Box(
                                modifier = Modifier
                                    .width(96.dp)
                                    .fillMaxHeight()
                                    .testTag("wide_start_nav_rail"),
                            )
                        }
                        Scaffold(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            snackbarHost = {
                                LinkpointSnackbarHost(hostState = snackbarHostState)
                            },
                        ) { _ ->
                            Box(modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        // Full-width BOOK LTR
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("undo_snackbar_action").assertIsDisplayed()
        val ltrBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "LinkpointSnackbarHost BOOK LTR",
            ltrBounds,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // Verify 48dp minimum touch targets on action and dismiss buttons
        val actionBounds = composeRule.onNodeWithTag("undo_snackbar_action").getUnclippedBoundsInRoot()
        assertTrue((actionBounds.right - actionBounds.left) >= 48.dp)
        assertTrue((actionBounds.bottom - actionBounds.top) >= 48.dp)
        val dismissBounds = composeRule.onNodeWithTag("undo_snackbar_dismiss").getUnclippedBoundsInRoot()
        assertTrue((dismissBounds.right - dismissBounds.left) >= 48.dp)
        assertTrue((dismissBounds.bottom - dismissBounds.top) >= 48.dp)

        // Wide start rail offset in BOOK LTR
        composeRule.runOnUiThread { showStartRail = true }
        composeRule.waitForIdle()
        val railLtrBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "LinkpointSnackbarHost Rail-Offset BOOK LTR",
            railLtrBounds,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // Wide start rail offset in BOOK RTL
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val railRtlBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "LinkpointSnackbarHost Rail-Offset BOOK RTL",
            railRtlBounds,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Rtl,
        )

        // FLAT posture preserves full-width snackbar layout
        composeRule.runOnUiThread {
            showStartRail = false
            direction = LayoutDirection.Ltr
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        val flatBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        val flatWidthPx = with(density) { (flatBounds.right - flatBounds.left).toPx() }
        assertTrue(
            "FLAT snackbar should span full width minus 24dp padding (got ${flatWidthPx}px)",
            flatWidthPx >= 800f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun topOverlayStackAndQuickReplyPreserveHeightFocusAndDraftWithImeInTabletopPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val conversationKey = "im:tabletop-ime"
        offerQuickReplyToast(
            controller = app.host.quickReplyToasts,
            conversationKey = conversationKey,
            title = "Nova Resident",
            text = "Are you ready for the event in the upper sandbox?",
        )

        val hinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        lateinit var density: Density
        var hostView: View? = null

        try {
            composeRule.setContent {
                density = LocalDensity.current
                hostView = LocalView.current
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            HingeSafeOverlayFrame(
                                verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                                paneContentAlignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize(),
                                paneTestTag = "top_overlay_stack_pane",
                            ) { overlayMetrics ->
                                TopOverlayStack(
                                    host = app.host,
                                    privacyShield = PrivacyShieldState(),
                                    maxHeightDp = if (
                                        overlayMetrics.isConstrained &&
                                        overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                                    ) {
                                        overlayMetrics.paneHeightDp
                                    } else {
                                        Dp.Unspecified
                                    },
                                )
                            }
                        }
                    }
                }
            }

            val fieldTag = "quick_reply_field_$conversationKey"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_reply_toggle_$conversationKey").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(fieldTag).performClick()
            composeRule.onNodeWithTag(fieldTag).performTextInput("Heading there now")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(fieldTag).assertIsFocused()
            val _ = composeRule.onNodeWithTag(fieldTag).assertTextContains("Heading there now")

            val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
            val imeHeightPx = with(density) { 300.dp.roundToPx() }
            composeRule.runOnUiThread {
                val imeInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
            }
            composeRule.waitForIdle()

            val stackBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            val stackBottomPx = with(density) { stackBounds.bottom.toPx() }
            val stackHeightDp = stackBounds.bottom - stackBounds.top
            assertTrue(
                "TopOverlayStack bottom ($stackBottomPx px) must stay above tabletop hinge top (${hinge.top}px)",
                stackBottomPx <= hinge.top + 1f,
            )
            assertTrue(
                "TopOverlayStack must retain usable height >= 120.dp with 300dp IME open (got $stackHeightDp)",
                stackHeightDp >= 120.dp,
            )
            val _ = composeRule.onNodeWithTag(fieldTag).assertIsFocused()
            val _ = composeRule.onNodeWithTag(fieldTag).assertTextContains("Heading there now")
        } finally {
            app.host.quickReplyToasts.clear()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun teleportModalSheetAvoidsBookHingeAndClampsExpandedHistoryInTabletopPosture() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val teleport = TeleportSessionState(
            active = true,
            destination = "Sandbox Plaza (128, 128, 25)",
            regionName = "Sandbox Plaza",
            phase = TeleportPhase.CONTACTING,
            stepPercent = 55,
            statusText = "Connecting to destination simulator",
        )
        val now = System.currentTimeMillis()
        val recentLocations = (1..8).map { index ->
            TeleportHistoryEntry(
                regionName = "Region Destination $index",
                regionHandle = ((1000L + index) * 256L shl 32) or (1000L * 256L),
                x = 128f,
                y = 128f,
                z = 25f,
                timestampMs = now - index * 60_000L,
            )
        }

        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                            paneContentAlignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                            paneTestTag = "teleport_banner_overlay_pane",
                        ) { overlayMetrics ->
                            TeleportModalSheetContent(
                                teleport = teleport,
                                onRetry = {},
                                onRetryHome = {},
                                onCancel = {},
                                recentLocations = recentLocations,
                                reducedMotion = true,
                                maxHeightDp = if (
                                    overlayMetrics.isConstrained &&
                                    overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                                ) {
                                    overlayMetrics.paneHeightDp
                                } else {
                                    Dp.Unspecified
                                },
                            )
                        }
                    }
                }
            }
        }

        // BOOK LTR
        composeRule.waitForIdle()
        val ltrBannerBounds = composeRule.onNodeWithTag("teleport_status_banner").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "TeleportModalSheet BOOK LTR",
            ltrBannerBounds,
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // BOOK RTL
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBannerBounds = composeRule.onNodeWithTag("teleport_status_banner").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "TeleportModalSheet BOOK RTL",
            rtlBannerBounds,
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Rtl,
        )

        // TABLETOP with expanded history dropdown
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_banner_history_toggle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_banner_history_dropdown").assertIsDisplayed()
        val tabletopBannerBounds = composeRule.onNodeWithTag("teleport_status_banner").getUnclippedBoundsInRoot()
        val bannerBottomPx = with(density) { tabletopBannerBounds.bottom.toPx() }
        assertTrue(
            "TeleportModalSheet bottom ($bannerBottomPx px) must stay above tabletop hinge top (${tabletopHinge.top}px)",
            bannerBottomPx <= tabletopHinge.top + 1f,
        )

        val dropdownVisibleBounds = composeRule.onNodeWithTag("teleport_banner_history_dropdown")
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Expanded teleport history dropdown visible bottom (${dropdownVisibleBounds.bottom}px) must stay above tabletop hinge top (${tabletopHinge.top}px)",
            dropdownVisibleBounds.bottom <= tabletopHinge.top + 1f,
        )
        assertTrue(
            "Expanded teleport history dropdown must remain visibly rendered above the hinge (height=${dropdownVisibleBounds.height}px)",
            dropdownVisibleBounds.height > 0f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun mcpApprovalOverlayCardAvoidsBookHingeAndAllowsTouchPassThrough() {
        val hinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val now = System.currentTimeMillis()
        val pendingApproval = McpPendingApproval(
            id = "mcp-req-book-1",
            clientName = "Test Assistant",
            toolName = "teleport_to_region",
            toolTitle = "Teleport to Sandbox",
            category = McpToolCategory.NAVIGATION,
            argumentsSummary = "Region: Sandbox Plaza (128, 128, 25)",
            createdAtMs = now,
            expiresAtMs = now + 60_000L,
            canApproveForSession = true,
        )
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var backgroundClicks by mutableIntStateOf(0)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        ThemedButton(
                            onClick = { backgroundClicks++ },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .testTag("underlying_mcp_screen_button"),
                        ) {
                            Text("Underlying Control")
                        }
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                            paneContentAlignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                            paneTestTag = "mcp_approval_overlay_pane",
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                McpApprovalOverlayCard(
                                    pending = pendingApproval,
                                    queueCount = 1,
                                    onDecision = { _, _ -> },
                                    onKillSwitch = {},
                                    modifier = Modifier.widthIn(max = 460.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // BOOK LTR
        composeRule.waitForIdle()
        val ltrCardBounds = composeRule.onNodeWithTag("mcp_approval_card").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "McpApprovalOverlayCard BOOK LTR",
            ltrCardBounds,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // Touches outside card bounds must pass through to underlying controls
        val _ = composeRule.onNodeWithTag("underlying_mcp_screen_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, backgroundClicks)

        // BOOK RTL
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlCardBounds = composeRule.onNodeWithTag("mcp_approval_card").getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "McpApprovalOverlayCard BOOK RTL",
            rtlCardBounds,
            density,
            hinge,
            bookPosture,
            LayoutDirection.Rtl,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun linkpointSnackbarHostAvoidsTabletopHingeWithImeClosedAndOpen() {
        val hinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var backgroundClicks by mutableIntStateOf(0)
        lateinit var density: Density
        var hostView: View? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            val snackbarHostState = remember { SnackbarHostState() }
            LaunchedEffect(Unit) {
                val _ = snackbarHostState.showSnackbar(
                    message = "Object moved to trash",
                    actionLabel = "Undo",
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        snackbarHost = {
                            LinkpointSnackbarHost(hostState = snackbarHostState)
                        },
                    ) { _ ->
                        Box(modifier = Modifier.fillMaxSize()) {
                            ThemedButton(
                                onClick = { backgroundClicks++ },
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .testTag("tabletop_snackbar_underlying_button"),
                            ) {
                                Text("Underlying Action")
                            }
                        }
                    }
                }
            }
        }

        // 1. IME closed -> snackbar stays strictly in lower tabletop pane below horizontal hinge
        composeRule.waitForIdle()
        val closedBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val closedTopPx = with(density) { closedBounds.top.toPx() }
        assertTrue(
            "TABLETOP snackbar with IME closed must stay below hinge bottom (topPx=$closedTopPx, hingeBottom=${hinge.bottom})",
            closedTopPx >= hinge.bottom - 1f,
        )

        // 2. IME open (400dp fills lower pane) -> snackbar moves cleanly into upper tabletop pane above hinge
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val imeHeightPx = with(density) { 400.dp.roundToPx() }
        composeRule.runOnUiThread {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
        }
        composeRule.waitForIdle()
        val openBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val openBottomPx = with(density) { openBounds.bottom.toPx() }
        assertTrue(
            "TABLETOP snackbar with 400dp IME open must stay above hinge top (bottomPx=$openBottomPx, hingeTop=${hinge.top})",
            openBottomPx <= hinge.top + 1f,
        )
        val actionBounds = composeRule.onNodeWithTag("undo_snackbar_action").getUnclippedBoundsInRoot()
        assertTrue((actionBounds.right - actionBounds.left) >= 48.dp)
        assertTrue((actionBounds.bottom - actionBounds.top) >= 48.dp)

        // Touch pass-through outside snackbar surface still reaches underlying content
        val _ = composeRule.onNodeWithTag("tabletop_snackbar_underlying_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, backgroundClicks)

        // 3. IME dismissed -> snackbar returns cleanly to lower tabletop pane below hinge
        composeRule.runOnUiThread {
            val emptyInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, emptyInsets)
        }
        composeRule.waitForIdle()
        val dismissedBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dismissedTopPx = with(density) { dismissedBounds.top.toPx() }
        assertTrue(
            "TABLETOP snackbar after IME dismiss must stay below hinge bottom (topPx=$dismissedTopPx, hingeBottom=${hinge.bottom})",
            dismissedTopPx >= hinge.bottom - 1f,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun themedToolPanelKeepsFullHostInBookAndTabletopAndPreservesFlatRowWeight() {
        val bookHinge = HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 1200)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 588, right = 840, bottom = 612)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var useWeightedFlatRow by mutableStateOf(false)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (useWeightedFlatRow) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            ThemedToolPanel(
                                title = "Weighted Left Panel",
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("flat_weighted_left_panel"),
                            ) {
                                Text("Left body")
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("flat_weighted_right_sibling"),
                            ) {
                                Text("Right sibling")
                            }
                        }
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            ThemedToolPanel(
                                title = "Sized Tool Panel",
                                modifier = Modifier
                                    .widthIn(max = 560.dp)
                                    .padding(16.dp)
                                    .testTag("sized_tool_panel"),
                            ) {
                                Text("Panel content")
                            }
                        }
                    }
                }
            }
        }

        // BOOK LTR: caller widthIn(max = 560.dp) + padding(16.dp) must not shrink outer host or cross hinge
        composeRule.waitForIdle()
        val ltrBounds = composeRule.onNodeWithTag("sized_tool_panel")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "ThemedToolPanel BOOK LTR",
            ltrBounds,
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Ltr,
        )

        // BOOK RTL: stays strictly in physical left pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBounds = composeRule.onNodeWithTag("sized_tool_panel")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "ThemedToolPanel BOOK RTL",
            rtlBounds,
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Rtl,
        )

        // TABLETOP: stays strictly in lower pane below horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val tabletopBounds = composeRule.onNodeWithTag("sized_tool_panel")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val tabletopTopPx = with(density) { tabletopBounds.top.toPx() }
        assertTrue(
            "ThemedToolPanel in TABLETOP must stay below hinge (topPx=$tabletopTopPx, hingeBottom=${tabletopHinge.bottom})",
            tabletopTopPx >= tabletopHinge.bottom - 1f,
        )

        // FLAT wide-split Row: RowScope.weight(1f) on ThemedToolPanel must still split 50/50
        composeRule.runOnUiThread {
            posture = WindowPostureState.FLAT
            useWeightedFlatRow = true
        }
        composeRule.waitForIdle()
        val leftBounds = composeRule.onNodeWithTag("flat_weighted_left_panel")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val rightBounds = composeRule.onNodeWithTag("flat_weighted_right_sibling")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val leftWidth = (leftBounds.right - leftBounds.left).value
        val rightWidth = (rightBounds.right - rightBounds.left).value
        assertEquals("FLAT weighted ThemedToolPanel should take half width", 420f, leftWidth, 2f)
        assertEquals("FLAT weighted sibling should take half width", 420f, rightWidth, 2f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun hingeSafeOverlayFramePassesTapsOutsideBoundsInBookAndTabletop() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(bookPosture)
        var backgroundClicks by mutableIntStateOf(0)
        var overlayClicks by mutableIntStateOf(0)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        ThemedButton(
                            onClick = { backgroundClicks++ },
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(12.dp)
                                .testTag("hinge_overlay_underlying_top_start"),
                        ) {
                            Text("Underlying")
                        }
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            paneContentAlignment = Alignment.BottomCenter,
                            paneTestTag = "hinge_overlay_passthrough_pane",
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            ThemedButton(
                                onClick = { overlayClicks++ },
                                modifier = Modifier
                                    .padding(12.dp)
                                    .testTag("hinge_overlay_foreground_button"),
                            ) {
                                Text("Overlay Action")
                            }
                        }
                    }
                }
            }
        }

        // BOOK posture: overlay stays in trailing pane, underlying button in leading pane receives tap
        composeRule.waitForIdle()
        val bookOverlayBounds = composeRule.onNodeWithTag("hinge_overlay_foreground_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge(
            "Overlay button BOOK LTR",
            bookOverlayBounds,
            density,
            bookHinge,
            bookPosture,
            LayoutDirection.Ltr,
        )
        val _ = composeRule.onNodeWithTag("hinge_overlay_underlying_top_start").performClick()
        val _ = composeRule.onNodeWithTag("hinge_overlay_foreground_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, backgroundClicks)
        assertEquals(1, overlayClicks)

        // TABLETOP posture: overlay stays in lower pane, underlying button in upper pane receives tap
        composeRule.runOnUiThread { posture = tabletopPosture }
        composeRule.waitForIdle()
        val tabletopOverlayBounds = composeRule.onNodeWithTag("hinge_overlay_foreground_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val tabletopTopPx = with(density) { tabletopOverlayBounds.top.toPx() }
        assertTrue(
            "Overlay button in TABLETOP must stay below hinge (topPx=$tabletopTopPx, hingeBottom=${tabletopHinge.bottom})",
            tabletopTopPx >= tabletopHinge.bottom - 1f,
        )
        val _ = composeRule.onNodeWithTag("hinge_overlay_underlying_top_start").performClick()
        val _ = composeRule.onNodeWithTag("hinge_overlay_foreground_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, backgroundClicks)
        assertEquals(2, overlayClicks)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun tabletopLowerPaneConsumesHingeFacingTopInsetsWhilePreservingOuterEdges() {
        val tabletopHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeOverlayPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "overlay_tabletop_lower_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("overlay_tabletop_lower_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 48.dp.roundToPx() }
        val navBottomPx = with(density) { 36.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 16.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val metrics = checkNotNull(observedMetrics)
        assertTrue("TABLETOP lower overlay pane must report hasConsumedInsets", metrics.hasConsumedInsets)
        assertTrue("TABLETOP lower overlay pane must report consumedTopInsetPx > 0", metrics.consumedTopInsetPx > 0)
        assertEquals(0, metrics.consumedLeftInsetPx)
        assertEquals(0, metrics.consumedRightInsetPx)
        assertEquals(0, metrics.consumedBottomInsetPx)

        val paneBounds = composeRule.onNodeWithTag("overlay_tabletop_lower_inset_pane").getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag("overlay_tabletop_lower_inset_child").getUnclippedBoundsInRoot()

        assertEquals(
            "Hinge-facing top inset must be consumed in TABLETOP lower overlay pane",
            with(density) { paneBounds.top.toPx() },
            with(density) { childBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in TABLETOP lower overlay pane",
            with(density) { paneBounds.bottom.toPx() } - navBottomPx,
            with(density) { childBounds.bottom.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer left cutout inset must be preserved in TABLETOP lower overlay pane",
            with(density) { paneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { childBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer right cutout inset must be preserved in TABLETOP lower overlay pane",
            with(density) { paneBounds.right.toPx() } - cutoutRightPx,
            with(density) { childBounds.right.toPx() },
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun tabletopUpperPaneConsumesHingeFacingBottomInsetsWhilePreservingOuterEdges() {
        val tabletopHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeOverlayPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "overlay_tabletop_upper_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("overlay_tabletop_upper_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 48.dp.roundToPx() }
        val navBottomPx = with(density) { 36.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 16.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val metrics = checkNotNull(observedMetrics)
        assertTrue("TABLETOP upper overlay pane must report hasConsumedInsets", metrics.hasConsumedInsets)
        assertTrue("TABLETOP upper overlay pane must report consumedBottomInsetPx > 0", metrics.consumedBottomInsetPx > 0)
        assertEquals(0, metrics.consumedLeftInsetPx)
        assertEquals(0, metrics.consumedTopInsetPx)
        assertEquals(0, metrics.consumedRightInsetPx)

        val paneBounds = composeRule.onNodeWithTag("overlay_tabletop_upper_inset_pane").getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag("overlay_tabletop_upper_inset_child").getUnclippedBoundsInRoot()

        assertEquals(
            "Hinge-facing bottom inset must be consumed in TABLETOP upper overlay pane",
            with(density) { paneBounds.bottom.toPx() },
            with(density) { childBounds.bottom.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer top status bar inset must be preserved in TABLETOP upper overlay pane",
            with(density) { paneBounds.top.toPx() } + statusTopPx,
            with(density) { childBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer left cutout inset must be preserved in TABLETOP upper overlay pane",
            with(density) { paneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { childBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer right cutout inset must be preserved in TABLETOP upper overlay pane",
            with(density) { paneBounds.right.toPx() } - cutoutRightPx,
            with(density) { childBounds.right.toPx() },
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookLtrPanesConsumeHingeFacingHorizontalInsetsWhilePreservingOuterEdges() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var horizontalAnchor by mutableStateOf(HingeSafeOverlayHorizontalAnchor.TRAILING)
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeOverlayPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    horizontalAnchor = horizontalAnchor,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "overlay_book_ltr_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("overlay_book_ltr_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 32.dp.roundToPx() }
        val navBottomPx = with(density) { 24.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 28.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        // BOOK LTR TRAILING (physical right pane): consumes physical left inset, preserves right/top/bottom
        val trailingMetrics = checkNotNull(observedMetrics)
        assertTrue(trailingMetrics.hasConsumedInsets)
        assertTrue("BOOK LTR trailing overlay pane must report consumedLeftInsetPx > 0", trailingMetrics.consumedLeftInsetPx > 0)
        assertEquals(0, trailingMetrics.consumedTopInsetPx)
        assertEquals(0, trailingMetrics.consumedRightInsetPx)
        assertEquals(0, trailingMetrics.consumedBottomInsetPx)

        val trailingPaneBounds = composeRule.onNodeWithTag("overlay_book_ltr_inset_pane").getUnclippedBoundsInRoot()
        val trailingChildBounds = composeRule.onNodeWithTag("overlay_book_ltr_inset_child").getUnclippedBoundsInRoot()
        assertEquals(
            "Hinge-facing physical left inset must be consumed in BOOK LTR trailing overlay pane",
            with(density) { trailingPaneBounds.left.toPx() },
            with(density) { trailingChildBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer physical right cutout inset must be preserved in BOOK LTR trailing overlay pane",
            with(density) { trailingPaneBounds.right.toPx() } - cutoutRightPx,
            with(density) { trailingChildBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer top status bar inset must be preserved in BOOK LTR trailing overlay pane",
            with(density) { trailingPaneBounds.top.toPx() } + statusTopPx,
            with(density) { trailingChildBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in BOOK LTR trailing overlay pane",
            with(density) { trailingPaneBounds.bottom.toPx() } - navBottomPx,
            with(density) { trailingChildBounds.bottom.toPx() },
            1.5f,
        )

        // BOOK LTR LEADING (physical left pane): consumes physical right inset, preserves left/top/bottom
        composeRule.runOnUiThread { horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING }
        composeRule.waitForIdle()

        val leadingMetrics = checkNotNull(observedMetrics)
        assertTrue(leadingMetrics.hasConsumedInsets)
        assertTrue("BOOK LTR leading overlay pane must report consumedRightInsetPx > 0", leadingMetrics.consumedRightInsetPx > 0)
        assertEquals(0, leadingMetrics.consumedLeftInsetPx)
        assertEquals(0, leadingMetrics.consumedTopInsetPx)
        assertEquals(0, leadingMetrics.consumedBottomInsetPx)

        val leadingPaneBounds = composeRule.onNodeWithTag("overlay_book_ltr_inset_pane").getUnclippedBoundsInRoot()
        val leadingChildBounds = composeRule.onNodeWithTag("overlay_book_ltr_inset_child").getUnclippedBoundsInRoot()
        assertEquals(
            "Hinge-facing physical right inset must be consumed in BOOK LTR leading overlay pane",
            with(density) { leadingPaneBounds.right.toPx() },
            with(density) { leadingChildBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer physical left cutout inset must be preserved in BOOK LTR leading overlay pane",
            with(density) { leadingPaneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { leadingChildBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer top status bar inset must be preserved in BOOK LTR leading overlay pane",
            with(density) { leadingPaneBounds.top.toPx() } + statusTopPx,
            with(density) { leadingChildBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in BOOK LTR leading overlay pane",
            with(density) { leadingPaneBounds.bottom.toPx() } - navBottomPx,
            with(density) { leadingChildBounds.bottom.toPx() },
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookRtlPanesConsumeHingeFacingHorizontalInsetsWhilePreservingOuterEdges() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var horizontalAnchor by mutableStateOf(HingeSafeOverlayHorizontalAnchor.TRAILING)
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeOverlayPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    horizontalAnchor = horizontalAnchor,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "overlay_book_rtl_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("overlay_book_rtl_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 32.dp.roundToPx() }
        val navBottomPx = with(density) { 24.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 28.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        // BOOK RTL TRAILING (physical left pane): consumes physical right inset, preserves left/top/bottom
        val trailingMetrics = checkNotNull(observedMetrics)
        assertTrue(trailingMetrics.hasConsumedInsets)
        assertTrue("BOOK RTL trailing overlay pane must report consumedRightInsetPx > 0", trailingMetrics.consumedRightInsetPx > 0)
        assertEquals(0, trailingMetrics.consumedLeftInsetPx)
        assertEquals(0, trailingMetrics.consumedTopInsetPx)
        assertEquals(0, trailingMetrics.consumedBottomInsetPx)

        val trailingPaneBounds = composeRule.onNodeWithTag("overlay_book_rtl_inset_pane").getUnclippedBoundsInRoot()
        val trailingChildBounds = composeRule.onNodeWithTag("overlay_book_rtl_inset_child").getUnclippedBoundsInRoot()
        assertEquals(
            "Hinge-facing physical right inset must be consumed in BOOK RTL trailing overlay pane",
            with(density) { trailingPaneBounds.right.toPx() },
            with(density) { trailingChildBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer physical left cutout inset must be preserved in BOOK RTL trailing overlay pane",
            with(density) { trailingPaneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { trailingChildBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer top status bar inset must be preserved in BOOK RTL trailing overlay pane",
            with(density) { trailingPaneBounds.top.toPx() } + statusTopPx,
            with(density) { trailingChildBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in BOOK RTL trailing overlay pane",
            with(density) { trailingPaneBounds.bottom.toPx() } - navBottomPx,
            with(density) { trailingChildBounds.bottom.toPx() },
            1.5f,
        )

        // BOOK RTL LEADING (physical right pane): consumes physical left inset, preserves right/top/bottom
        composeRule.runOnUiThread { horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING }
        composeRule.waitForIdle()

        val leadingMetrics = checkNotNull(observedMetrics)
        assertTrue(leadingMetrics.hasConsumedInsets)
        assertTrue("BOOK RTL leading overlay pane must report consumedLeftInsetPx > 0", leadingMetrics.consumedLeftInsetPx > 0)
        assertEquals(0, leadingMetrics.consumedTopInsetPx)
        assertEquals(0, leadingMetrics.consumedRightInsetPx)
        assertEquals(0, leadingMetrics.consumedBottomInsetPx)

        val leadingPaneBounds = composeRule.onNodeWithTag("overlay_book_rtl_inset_pane").getUnclippedBoundsInRoot()
        val leadingChildBounds = composeRule.onNodeWithTag("overlay_book_rtl_inset_child").getUnclippedBoundsInRoot()
        assertEquals(
            "Hinge-facing physical left inset must be consumed in BOOK RTL leading overlay pane",
            with(density) { leadingPaneBounds.left.toPx() },
            with(density) { leadingChildBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer physical right cutout inset must be preserved in BOOK RTL leading overlay pane",
            with(density) { leadingPaneBounds.right.toPx() } - cutoutRightPx,
            with(density) { leadingChildBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer top status bar inset must be preserved in BOOK RTL leading overlay pane",
            with(density) { leadingPaneBounds.top.toPx() } + statusTopPx,
            with(density) { leadingChildBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in BOOK RTL leading overlay pane",
            with(density) { leadingPaneBounds.bottom.toPx() } - navBottomPx,
            with(density) { leadingChildBounds.bottom.toPx() },
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun flatPosturePreservesAllFourSafeAreaChromeInsets() {
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeOverlayPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "overlay_flat_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("overlay_flat_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 48.dp.roundToPx() }
        val navBottomPx = with(density) { 36.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 16.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val metrics = checkNotNull(observedMetrics)
        assertFalse(metrics.hasConsumedInsets)
        assertEquals(0, metrics.consumedLeftInsetPx)
        assertEquals(0, metrics.consumedTopInsetPx)
        assertEquals(0, metrics.consumedRightInsetPx)
        assertEquals(0, metrics.consumedBottomInsetPx)

        val paneBounds = composeRule.onNodeWithTag("overlay_flat_inset_pane").getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag("overlay_flat_inset_child").getUnclippedBoundsInRoot()

        assertEquals(
            with(density) { paneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { childBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            with(density) { paneBounds.top.toPx() } + statusTopPx,
            with(density) { childBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            with(density) { paneBounds.right.toPx() } - cutoutRightPx,
            with(density) { childBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            with(density) { paneBounds.bottom.toPx() } - navBottomPx,
            with(density) { childBounds.bottom.toPx() },
            1.5f,
        )
    }
}

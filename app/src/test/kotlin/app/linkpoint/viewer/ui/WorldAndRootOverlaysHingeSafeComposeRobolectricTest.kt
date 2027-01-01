package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.ActionWheelActivationMode
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.input.ActionWheelState
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoRecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying that [GamepadActionWheelContent],
 * [TimelapseDimScreenOverlay], [VisualLensCropOverlay] compact-stack mode, [ConnectingScreen],
 * and [WorldPanoramaCaptureScrim] stay disjoint from physical book and tabletop hinges,
 * respect docked trailing drawers, and preserve full-screen scrims and flat-posture layouts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldAndRootOverlaysHingeSafeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun bookPosture(hinge: HingeBoundsPx): WindowPostureState = WindowPostureState(
        kind = DevicePostureKind.BOOK,
        hingeBoundsPx = hinge,
        isSeparating = true,
        occlusionType = FoldingFeature.OcclusionType.FULL,
    )

    private fun tabletopPosture(hinge: HingeBoundsPx): WindowPostureState = WindowPostureState(
        kind = DevicePostureKind.TABLETOP,
        hingeBoundsPx = hinge,
        isSeparating = true,
        occlusionType = FoldingFeature.OcclusionType.FULL,
    )

    private fun assertInBookPane(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hinge: HingeBoundsPx,
        posture: WindowPostureState,
        layoutDirection: LayoutDirection,
        horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
    ) {
        val leftPx = with(density) { boundsDp.left.toPx() }
        val rightPx = with(density) { boundsDp.right.toPx() }
        assertTrue("$label must have positive width", rightPx > leftPx)

        val minGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val rawGap = (hinge.right - hinge.left).toFloat().coerceAtLeast(0f)
        val effectiveGap = maxOf(rawGap, minGapPx)
        val midpoint = (hinge.left + hinge.right) * 0.5f
        val safeGapStart = if (rawGap < effectiveGap) midpoint - effectiveGap * 0.5f else hinge.left.toFloat()
        val safeGapEnd = safeGapStart + effectiveGap

        val expectPhysicalLeft = when (horizontalAnchor) {
            HingeSafeOverlayHorizontalAnchor.LEADING -> layoutDirection == LayoutDirection.Ltr
            HingeSafeOverlayHorizontalAnchor.TRAILING -> layoutDirection == LayoutDirection.Rtl
        }
        if (expectPhysicalLeft) {
            assertTrue(
                "$label must stay in physical left pane (rightPx=$rightPx, safeGapStart=$safeGapStart)",
                rightPx <= safeGapStart + 1f,
            )
        } else {
            assertTrue(
                "$label must stay in physical right pane (leftPx=$leftPx, safeGapEnd=$safeGapEnd)",
                leftPx >= safeGapEnd - 1f,
            )
        }
    }

    private fun assertDisjointFromTabletopHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hinge: HingeBoundsPx,
        posture: WindowPostureState,
        expectUpperPane: Boolean,
    ) {
        val topPx = with(density) { boundsDp.top.toPx() }
        val bottomPx = with(density) { boundsDp.bottom.toPx() }
        assertTrue("$label must have positive height", bottomPx > topPx)

        val minGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val rawGap = (hinge.bottom - hinge.top).toFloat().coerceAtLeast(0f)
        val effectiveGap = maxOf(rawGap, minGapPx)
        val midpoint = (hinge.top + hinge.bottom) * 0.5f
        val safeGapStart = if (rawGap < effectiveGap) midpoint - effectiveGap * 0.5f else hinge.top.toFloat()
        val safeGapEnd = safeGapStart + effectiveGap

        if (expectUpperPane) {
            assertTrue(
                "$label in TABLETOP must stay above hinge (bottomPx=$bottomPx, safeGapStart=$safeGapStart)",
                bottomPx <= safeGapStart + 1f,
            )
        } else {
            assertTrue(
                "$label in TABLETOP must stay below hinge (topPx=$topPx, safeGapEnd=$safeGapEnd)",
                topPx >= safeGapEnd - 1f,
            )
        }
    }

    private fun actionWheelStrings(): ActionWheelStrings = ActionWheelStrings(
        title = "Action Wheel",
        backLabel = "Back",
        cancelLabel = "Cancel",
        rlvaLockedLabel = "Blocked by RLVa",
        categoryLabels = mapOf(
            ActionWheelCategory.GESTURES to "Gestures",
            ActionWheelCategory.OUTFITS to "Outfits",
            ActionWheelCategory.CAMERA_PRESETS to "Camera",
            ActionWheelCategory.LANDMARKS to "Landmarks",
            ActionWheelCategory.QUICK_TOOLS to "Quick Tools",
            ActionWheelCategory.VOICE to "Voice",
            ActionWheelCategory.SIT_STAND to "Sit / Stand",
            ActionWheelCategory.AUDIO_MUTE to "Audio",
        ),
        sitLabel = "Sit",
        standLabel = "Stand",
        muteAudioLabel = "Mute Audio",
        unmuteAudioLabel = "Unmute Audio",
        muteMicLabel = "Mute Mic",
        unmuteMicLabel = "Unmute Mic",
        voicePanelLabel = "Voice Panel",
        openAllTemplate = "Open %1\$s",
        cameraDefaultLabel = "Default Cam",
        cameraRearLabel = "Rear View",
        cameraFrontLabel = "Front View",
        cameraLeftLabel = "Left Side",
        cameraRightLabel = "Right Side",
        teleportHomeLabel = "Teleport Home",
        toolPhototoolsLabel = "Phototools",
        toolQuickPrefsLabel = "Quick Prefs",
        toolBuildLabel = "Build Studio",
        toolAoLabel = "Anim Overrider",
        toolGesturesLabel = "Gestures",
        toolOutfitsLabel = "Outfits",
        toolPlacesLabel = "Places",
        toolToolsLabel = "Tools Menu",
    )

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun gamepadActionWheelStaysHingeSafeInBookTabletopAndSwitchesPaneForDockedDrawer() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        val strings = actionWheelStrings()
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var dockedTrailingDrawerActive by mutableStateOf(false)
        var viewportClicks = 0
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("gamepad_wheel_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        GamepadActionWheelContent(
                            wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 1),
                            activeCategory = null,
                            activationMode = ActionWheelActivationMode.HOLD,
                            slices = slices,
                            strings = strings,
                            onSelectSlice = {},
                            onBackOrClose = {},
                            horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive),
                        )
                    }
                }
            }
        }

        // 1. BOOK LTR default (no docked drawer): trailing (physical right) pane
        composeRule.waitForIdle()
        val ringBookLtrTrailing = composeRule.onNodeWithTag("gamepad_action_wheel_ring")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertInBookPane(
            label = "GamepadActionWheel ring BOOK LTR trailing",
            boundsDp = ringBookLtrTrailing,
            density = density,
            hinge = bookHinge,
            posture = book,
            layoutDirection = LayoutDirection.Ltr,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
        )

        // Underlying viewport remains clickable (non-blocking overlay)
        val _ = composeRule.onNodeWithTag("gamepad_wheel_underlying_viewport").performClick()
        assertEquals("GamepadActionWheelOverlay must not block viewport touches", 1, viewportClicks)

        // 2. BOOK LTR with docked trailing drawer active: relocates to leading (physical left) pane
        composeRule.runOnUiThread { dockedTrailingDrawerActive = true }
        composeRule.waitForIdle()
        val ringBookLtrLeading = composeRule.onNodeWithTag("gamepad_action_wheel_ring")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertInBookPane(
            label = "GamepadActionWheel ring BOOK LTR leading",
            boundsDp = ringBookLtrLeading,
            density = density,
            hinge = bookHinge,
            posture = book,
            layoutDirection = LayoutDirection.Ltr,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
        )

        // 3. BOOK RTL with docked trailing drawer active: relocates to leading (physical right) pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val ringBookRtlLeading = composeRule.onNodeWithTag("gamepad_action_wheel_ring")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertInBookPane(
            label = "GamepadActionWheel ring BOOK RTL leading",
            boundsDp = ringBookRtlLeading,
            density = density,
            hinge = bookHinge,
            posture = book,
            layoutDirection = LayoutDirection.Rtl,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
        )

        // 4. BOOK RTL default (no docked drawer): trailing (physical left) pane
        composeRule.runOnUiThread { dockedTrailingDrawerActive = false }
        composeRule.waitForIdle()
        val ringBookRtlTrailing = composeRule.onNodeWithTag("gamepad_action_wheel_ring")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertInBookPane(
            label = "GamepadActionWheel ring BOOK RTL trailing",
            boundsDp = ringBookRtlTrailing,
            density = density,
            hinge = bookHinge,
            posture = book,
            layoutDirection = LayoutDirection.Rtl,
            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
        )

        // 5. TABLETOP: stays inside lower control pane below horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val ringTabletop = composeRule.onNodeWithTag("gamepad_action_wheel_ring")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge(
            label = "GamepadActionWheel ring TABLETOP",
            boundsDp = ringTabletop,
            density = density,
            hinge = tabletopHinge,
            posture = tabletop,
            expectUpperPane = false,
        )

        // 6. FLAT: overlay spans full viewport and centers the ring
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val overlayFlat = composeRule.onNodeWithTag("gamepad_action_wheel_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("FLAT overlay must span full width (got ${overlayFlat.right - overlayFlat.left})", (overlayFlat.right - overlayFlat.left) >= 719.dp)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun timelapseDimScreenOverlayKeepsFullScreenScrimAndHingeSafeCard() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        val snapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 65_000L,
            encodedFrames = 30,
            captureMode = VideoCaptureMode.TIMELAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var wakeClicks = 0
        var stopClicks = 0
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    TimelapseDimScreenOverlay(
                        videoRecordingState = snapshot,
                        onWakeScreen = { wakeClicks++ },
                        onStopCapture = { stopClicks++ },
                    )
                }
            }
        }

        // 1. BOOK LTR: full-screen scrim, card + chips in trailing pane
        composeRule.waitForIdle()
        val scrimBook = composeRule.onNodeWithTag("timelapse_dim_screen_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Dim scrim must span full width", (scrimBook.right - scrimBook.left) >= 719.dp)
        assertTrue("Dim scrim must span full height", (scrimBook.bottom - scrimBook.top) >= 899.dp)

        for (tag in listOf(
            "timelapse_dim_overlay_card",
            "timelapse_dim_overlay_wake",
            "timelapse_dim_overlay_stop",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertInBookPane("TimelapseDim $tag BOOK LTR", bounds, density, bookHinge, book, LayoutDirection.Ltr)
        }

        // 2. BOOK RTL: card + chips in physical left pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        for (tag in listOf(
            "timelapse_dim_overlay_card",
            "timelapse_dim_overlay_wake",
            "timelapse_dim_overlay_stop",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertInBookPane("TimelapseDim $tag BOOK RTL", bounds, density, bookHinge, book, LayoutDirection.Rtl)
        }

        // 3. TABLETOP: full-screen scrim, card + chips in lower control pane
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val scrimTabletop = composeRule.onNodeWithTag("timelapse_dim_screen_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Dim scrim must span full width in TABLETOP", (scrimTabletop.right - scrimTabletop.left) >= 719.dp)
        assertTrue("Dim scrim must span full height in TABLETOP", (scrimTabletop.bottom - scrimTabletop.top) >= 899.dp)

        for (tag in listOf(
            "timelapse_dim_overlay_card",
            "timelapse_dim_overlay_wake",
            "timelapse_dim_overlay_stop",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge(
                label = "TimelapseDim $tag TABLETOP",
                boundsDp = bounds,
                density = density,
                hinge = tabletopHinge,
                posture = tabletop,
                expectUpperPane = false,
            )
        }

        // Controls remain interactive
        val _ = composeRule.onNodeWithTag("timelapse_dim_overlay_wake").performClick()
        val _ = composeRule.onNodeWithTag("timelapse_dim_overlay_stop").performClick()
        composeRule.waitForIdle()
        assertEquals(1, wakeClicks)
        assertEquals(1, stopClicks)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun visualLensCropOverlayCompactStackStaysHingeSafeInBookAndTabletop() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 680)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 330, right = 720, bottom = 350)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var cropRect by mutableStateOf(NormalizedCropRect.DEFAULT)
        lateinit var baseDensity: Density

        composeRule.setContent {
            baseDensity = LocalDensity.current
            val largeFontDensity = Density(density = baseDensity.density, fontScale = 2.0f)
            val snapshot = remember { createBitmap(64, 64).asImageBitmap() }
            CompositionLocalProvider(
                LocalDensity provides largeFontDensity,
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    // 720x680 with fontScale=2.0f triggers useCompactStack (fontScale >= 1.8f && maxHeight < 720.dp)
                    Box(modifier = Modifier.size(width = 720.dp, height = 680.dp)) {
                        VisualLensCropOverlay(
                            snapshotImage = snapshot,
                            cropRect = cropRect,
                            onCropChange = { cropRect = it },
                            onConfirmScan = {},
                            onRecapture = {},
                            onCancel = {},
                        )
                    }
                }
            }
        }

        // 1. BOOK LTR: compact stack pane, header, and action bar stay right of vertical hinge
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("visual_lens_crop_compact_hinge_pane").assertIsDisplayed()
        val canvasBounds = composeRule.onNodeWithTag("visual_lens_crop_canvas").getUnclippedBoundsInRoot()
        assertTrue("Crop canvas must remain full width", (canvasBounds.right - canvasBounds.left) >= 719.dp)
        assertTrue("Crop canvas must remain full height", (canvasBounds.bottom - canvasBounds.top) >= 679.dp)

        for (tag in listOf("visual_lens_crop_header", "visual_lens_crop_action_bar")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertInBookPane("VisualLensCropOverlay compact $tag BOOK LTR", bounds, baseDensity, bookHinge, book, LayoutDirection.Ltr)
        }

        // 2. BOOK RTL: header and action bar stay left of vertical hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        for (tag in listOf("visual_lens_crop_header", "visual_lens_crop_action_bar")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertInBookPane("VisualLensCropOverlay compact $tag BOOK RTL", bounds, baseDensity, bookHinge, book, LayoutDirection.Rtl)
        }

        // 3. TABLETOP: compact stack pane, header, and action bar stay below horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        for (tag in listOf("visual_lens_crop_compact_hinge_pane", "visual_lens_crop_header", "visual_lens_crop_action_bar")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge(
                label = "VisualLensCropOverlay compact $tag TABLETOP",
                boundsDp = bounds,
                density = baseDensity,
                hinge = tabletopHinge,
                posture = tabletop,
                expectUpperPane = false,
            )
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun connectingScreenStaysHingeSafeInBookAndTabletopAndPreservesCancel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        // ConnectingScreen hosts an animated logo and loading spinner; advance manually.
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ConnectingScreen(
                        host = app.host,
                        state = ConnectionState.CONNECTING,
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        // 1. BOOK LTR
        for (tag in listOf(
            "connecting_screen_logo",
            "connecting_status_loader",
            "connecting_cancel_button",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertInBookPane("ConnectingScreen $tag BOOK LTR", bounds, density, bookHinge, book, LayoutDirection.Ltr)
        }

        // 2. BOOK RTL
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        for (tag in listOf(
            "connecting_screen_logo",
            "connecting_status_loader",
            "connecting_cancel_button",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertInBookPane("ConnectingScreen $tag BOOK RTL", bounds, density, bookHinge, book, LayoutDirection.Rtl)
        }

        // 3. TABLETOP: stays inside lower pane below horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        for (tag in listOf(
            "connecting_screen_logo",
            "connecting_status_loader",
            "connecting_cancel_button",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge(
                label = "ConnectingScreen $tag TABLETOP",
                boundsDp = bounds,
                density = density,
                hinge = tabletopHinge,
                posture = tabletop,
                expectUpperPane = false,
            )
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldPanoramaCaptureScrimKeepsFullScreenOpaqueBackdropAndHingeSafeStatus() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldPanoramaCaptureScrim()
                }
            }
        }

        // 1. BOOK LTR: opaque scrim covers full viewport, status elements in trailing pane
        composeRule.waitForIdle()
        val scrimBook = composeRule.onNodeWithTag("world_panorama_capture_scrim")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Panorama scrim must span full width", (scrimBook.right - scrimBook.left) >= 719.dp)
        assertTrue("Panorama scrim must span full height", (scrimBook.bottom - scrimBook.top) >= 899.dp)

        for (tag in listOf(
            "world_panorama_capture_icon",
            "world_panorama_capture_title",
            "world_panorama_capture_subtitle",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertInBookPane("WorldPanoramaCaptureScrim $tag BOOK LTR", bounds, density, bookHinge, book, LayoutDirection.Ltr)
        }

        // 2. BOOK RTL: status elements in physical left pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        for (tag in listOf(
            "world_panorama_capture_icon",
            "world_panorama_capture_title",
            "world_panorama_capture_subtitle",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertInBookPane("WorldPanoramaCaptureScrim $tag BOOK RTL", bounds, density, bookHinge, book, LayoutDirection.Rtl)
        }

        // 3. TABLETOP: full-screen scrim, status elements in upper display pane
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val scrimTabletop = composeRule.onNodeWithTag("world_panorama_capture_scrim")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Panorama scrim must span full width in TABLETOP", (scrimTabletop.right - scrimTabletop.left) >= 719.dp)
        assertTrue("Panorama scrim must span full height in TABLETOP", (scrimTabletop.bottom - scrimTabletop.top) >= 899.dp)

        for (tag in listOf(
            "world_panorama_capture_icon",
            "world_panorama_capture_title",
            "world_panorama_capture_subtitle",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge(
                label = "WorldPanoramaCaptureScrim $tag TABLETOP",
                boundsDp = bounds,
                density = density,
                hinge = tabletopHinge,
                posture = tabletop,
                expectUpperPane = true,
            )
        }
    }
}

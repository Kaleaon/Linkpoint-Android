package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofTapFocusTarget
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughBackend
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.MarqueeSelectionRect
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.math.PI

/**
 * Behavioral Robolectric Compose tests verifying that [SoundRadarOverlayContent],
 * [WorldCameraPassthroughOverlay], [WorldViewportFocusModeHintSlot],
 * [WorldInlineSubViewOverlay], and [HudMacroStripOverlay] stay hinge-safe in `BOOK` and
 * `TABLETOP` postures, clamp tabletop bottom padding to the lower pane height, and preserve
 * `FLAT` posture layout and live state across posture transitions.
 */
@RunWith(RobolectricTestRunner::class)
class WorldOverlaysHingeAndTabletopComposeRobolectricTest {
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

    private fun assertDisjointFromBookHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hinge: HingeBoundsPx,
        posture: WindowPostureState,
        layoutDirection: LayoutDirection,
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

        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "$label in BOOK LTR must stay right of hinge (leftPx=$leftPx, safeGapEnd=$safeGapEnd)",
                leftPx >= safeGapEnd - 1f,
            )
        } else {
            assertTrue(
                "$label in BOOK RTL must stay left of hinge (rightPx=$rightPx, safeGapStart=$safeGapStart)",
                rightPx <= safeGapStart + 1f,
            )
        }
    }

    private fun assertInBookPane(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hinge: HingeBoundsPx,
        posture: WindowPostureState,
        layoutDirection: LayoutDirection,
        horizontalAnchor: HingeSafeOverlayHorizontalAnchor,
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

    private fun assertNonOverlapping(label: String, first: DpRect, second: DpRect) {
        val separated = first.right.value <= second.left.value + 1f ||
            second.right.value <= first.left.value + 1f ||
            first.bottom.value <= second.top.value + 1f ||
            second.bottom.value <= first.top.value + 1f
        assertTrue("$label must not overlap (first=$first, second=$second)", separated)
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

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun soundRadarOverlayStaysDisjointFromHingeInBookAndTabletopAndPreservesFlatLayout() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        val objectKey = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val voiceKey = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
        val blips = listOf(
            SoundRadarBlip(
                id = "sound:fountain",
                kind = SoundRadarBlipKind.OBJECT_SOUND,
                azimuthRad = (PI / 4.0).toFloat(),
                elevationRad = 0f,
                distanceMeters = 6f,
                intensity = 0.85f,
                label = "Fountain",
                sourceId = objectKey,
                mixerSourceKey = objectKey,
            ),
            SoundRadarBlip(
                id = "voice:alice",
                kind = SoundRadarBlipKind.VOICE,
                azimuthRad = -(PI / 2.0).toFloat(),
                elevationRad = 0f,
                distanceMeters = 10f,
                intensity = 0.9f,
                label = "Alice",
                sourceId = voiceKey,
                captionText = "Hello from off-screen",
                captionIsLive = true,
            ),
        )
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var viewportClicks = 0
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            val hingeObstacle = resolveSoundRadarHingeObstacleRect(
                posture = posture,
                viewportWidthDp = 720f,
                viewportHeightDp = 900f,
                density = density.density,
            )
            val obstacles = collectSoundRadarHudObstacles(
                viewportWidthDp = 720f,
                viewportHeightDp = 900f,
                hingeObstacleBounds = hingeObstacle,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("radar_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        SoundRadarOverlayContent(
                            blips = blips,
                            hudTopClearance = 48.dp,
                            hudBottomClearance = 96.dp,
                            showRadarRing = true,
                            showEdgeVoiceCaptionPills = true,
                            obstacleRects = obstacles,
                            onSetSourceGain = { _, _ -> },
                            onToggleSessionMute = {},
                        )
                    }
                }
            }
        }

        // 1. BOOK LTR: radar overlay, ring canvas, blip hit target, and caption pills canvas stay right of hinge
        composeRule.waitForIdle()
        val blipTag = "sound_radar_blip_hit_$objectKey"
        for (tag in listOf(
            SOUND_RADAR_OVERLAY_TEST_TAG,
            SOUND_RADAR_CANVAS_TEST_TAG,
            SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG,
            blipTag,
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("SoundRadar $tag BOOK LTR", bounds, density, bookHinge, book, LayoutDirection.Ltr)
        }

        // Tap outside radar controls reaches underlying viewport (non-blocking frame)
        val _ = composeRule.onNodeWithTag("radar_underlying_viewport").performClick()
        assertEquals("Underlying viewport must remain clickable outside radar controls", 1, viewportClicks)

        // 2. BOOK RTL: stays left of hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val canvasRtl = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("SoundRadar canvas BOOK RTL", canvasRtl, density, bookHinge, book, LayoutDirection.Rtl)

        // 3. TABLETOP: stays inside upper pane above horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        for (tag in listOf(
            SOUND_RADAR_OVERLAY_TEST_TAG,
            SOUND_RADAR_CANVAS_TEST_TAG,
            SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG,
            blipTag,
        )) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("SoundRadar $tag TABLETOP", bounds, density, tabletopHinge, tabletop, expectUpperPane = true)
        }

        // 4. FLAT: overlay spans full viewport minus outer padding and centers the ring
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val flatOverlay = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).getUnclippedBoundsInRoot()
        assertTrue("FLAT radar overlay must start near left edge (left=${flatOverlay.left})", flatOverlay.left <= 16.dp)
        assertTrue("FLAT radar overlay must extend near right edge (right=${flatOverlay.right})", flatOverlay.right >= 704.dp)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldCameraPassthroughOverlayKeepsScrimsFullBleedAndControlsHingeSafe() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        val passthroughState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.REAR,
            backend = CameraPassthroughBackend.ARCORE_6DOF,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
            liveLightMatchEnabled = true,
        )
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
                    WorldCameraPassthroughOverlay(
                        state = passthroughState,
                        notice = "Move slowly to refine tracking",
                        captureMode = PhototoolsCaptureMode.PHOTO,
                        videoRecordingSupported = true,
                        isVideoRecording = true,
                        isCapturingPhoto = false,
                        onExitPassthrough = {},
                        onResetAnchor = {},
                        onRecenter = {},
                        onToggleLiveLightMatch = {},
                        onToggleLens = {},
                        onOpenPhototools = {},
                        onSelectCaptureMode = {},
                        onShutterClick = {},
                        videoElapsedMs = 42_000L,
                    )
                }
            }
        }

        val topTags = listOf(
            "ar_passthrough_exit",
            "ar_passthrough_status_title",
            "ar_passthrough_reset_anchor",
            "ar_passthrough_recording_badge",
            "ar_passthrough_notice",
        )
        val bottomTags = listOf(
            "ar_passthrough_chip_row",
            "ar_passthrough_mode_switch",
            "ar_passthrough_shutter",
        )

        // 1. BOOK LTR: scrims span full viewport width, controls stay right of vertical hinge
        composeRule.waitForIdle()
        val topScrimBook = composeRule.onNodeWithTag("ar_passthrough_top_scrim").getUnclippedBoundsInRoot()
        val bottomScrimBook = composeRule.onNodeWithTag("ar_passthrough_bottom_scrim").getUnclippedBoundsInRoot()
        assertTrue("Top scrim must stay full-bleed in BOOK (left=${topScrimBook.left}, right=${topScrimBook.right})", topScrimBook.left <= 1.dp && topScrimBook.right >= 719.dp)
        assertTrue("Bottom scrim must stay full-bleed in BOOK (left=${bottomScrimBook.left}, right=${bottomScrimBook.right})", bottomScrimBook.left <= 1.dp && bottomScrimBook.right >= 719.dp)
        for (tag in topTags + bottomTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("AR Passthrough $tag BOOK LTR", bounds, density, bookHinge, book, LayoutDirection.Ltr)
        }

        // 2. BOOK RTL: controls stay left of vertical hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        for (tag in listOf("ar_passthrough_exit", "ar_passthrough_shutter")) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("AR Passthrough $tag BOOK RTL", bounds, density, bookHinge, book, LayoutDirection.Rtl)
        }

        // 3. TABLETOP: top controls stay above hinge, bottom controls stay below hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        for (tag in topTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("AR Passthrough $tag TABLETOP", bounds, density, tabletopHinge, tabletop, expectUpperPane = true)
        }
        for (tag in bottomTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("AR Passthrough $tag TABLETOP", bounds, density, tabletopHinge, tabletop, expectUpperPane = false)
        }

        // 4. FLAT: top exit button sits on left edge, reset anchor sits on right edge
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val exitFlat = composeRule.onNodeWithTag("ar_passthrough_exit").getUnclippedBoundsInRoot()
        val resetFlat = composeRule.onNodeWithTag("ar_passthrough_reset_anchor").getUnclippedBoundsInRoot()
        assertTrue("FLAT exit button must sit on leading side (left=${exitFlat.left})", exitFlat.left < 100.dp)
        assertTrue("FLAT reset button must sit on trailing side (right=${resetFlat.right})", resetFlat.right > 600.dp)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldViewportFocusModeHintSlotStaysHingeSafeInBookAndTabletop() {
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
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldViewportFocusModeHintSlot(
                            isTouchMode = false,
                            zenMode = false,
                            anyOverlayOpen = false,
                            activeTopBanner = null,
                            hudFocused = true,
                            hudTopClearance = 48.dp,
                        )
                    }
                }
            }
        }

        // 1. BOOK LTR: pill stays inside trailing (physical right) half-pane clear of hinge
        composeRule.waitForIdle()
        val hintLtr = composeRule.onNodeWithTag("world_viewport_focus_mode_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("FocusModeHint BOOK LTR", hintLtr, density, bookHinge, book, LayoutDirection.Ltr)

        // 2. BOOK RTL: pill stays inside trailing (physical left) half-pane clear of hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val hintRtl = composeRule.onNodeWithTag("world_viewport_focus_mode_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("FocusModeHint BOOK RTL", hintRtl, density, bookHinge, book, LayoutDirection.Rtl)

        // 3. TABLETOP: pill stays in upper pane above horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val hintTabletop = composeRule.onNodeWithTag("world_viewport_focus_mode_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("FocusModeHint TABLETOP", hintTabletop, density, tabletopHinge, tabletop, expectUpperPane = true)

        // 4. FLAT: pill is centered horizontally across the full 720dp viewport
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val hintFlat = composeRule.onNodeWithTag("world_viewport_focus_mode_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        val flatCenterDp = (hintFlat.left + hintFlat.right) / 2f
        assertTrue("FLAT focus hint must center near 360dp (actual=$flatCenterDp)", flatCenterDp in 340.dp..380.dp)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun inlineSubViewAndMacroStripClampTabletopBottomPaddingWithoutClippingAtHinge() {
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(tabletop)
        lateinit var density: Density

        val sampleMacro = HudTapMacro(
            id = "macro-1",
            label = "Dance",
            hudKey = HudStableKey.ObjectUuid(UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")),
            hudLabel = "AO HUD",
        )

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // WorldInlineSubViewOverlay inside bottom HingeSafeOverlayFrame with tabletop clamp
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            paneContentAlignment = Alignment.BottomCenter,
                            paneTestTag = "test_inline_tabletop_hinge_pane",
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            val isTabletopConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                            val effectiveBottomPadding = clampTabletopOverlayBottomPaddingDp(
                                bottomPaddingDp = 420.dp,
                                paneHeightDp = overlayMetrics.paneHeightDp,
                                isTabletopConstrained = isTabletopConstrained,
                            )
                            WorldInlineSubViewOverlay(
                                worldSubView = "cam",
                                camMode = CameraMode.ORBIT,
                                drawDistanceMeters = 128f,
                                qualityPreset = GraphicsPreset.MID,
                                frameRateCap = FrameRateCap.AUTO,
                                shadowDetail = 1,
                                batterySaverEnabled = false,
                                onSelectSubView = {},
                                onSnapFront = {},
                                onSelectOrbit = {},
                                onSelectMouselook = {},
                                onCycleDrawDistance = {},
                                onCycleQuality = {},
                                onCycleFrameRateCap = {},
                                onCycleShadowDetail = {},
                                onToggleBatterySaver = {},
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = effectiveBottomPadding),
                            )
                        }

                        // HudMacroStripOverlay inside bottom HingeSafeOverlayFrame with tabletop clamp
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            paneContentAlignment = Alignment.BottomCenter,
                            paneTestTag = "test_macro_tabletop_hinge_pane",
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            val isTabletopConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                            val effectiveBottomPadding = clampTabletopOverlayBottomPaddingDp(
                                bottomPaddingDp = 430.dp,
                                paneHeightDp = overlayMetrics.paneHeightDp,
                                isTabletopConstrained = isTabletopConstrained,
                            )
                            HudMacroStripOverlay(
                                macros = listOf(sampleMacro),
                                canShowHuds = true,
                                recordModeEnabled = false,
                                onTriggerMacro = {},
                                onToggleRecordMode = {},
                                onCollapse = {},
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = effectiveBottomPadding),
                            )
                        }
                    }
                }
            }
        }

        // In TABLETOP, both strips must sit inside the lower pane below the hinge with >= 48.dp height
        composeRule.waitForIdle()
        val inlineBounds = composeRule.onNodeWithTag("world_inline_subview_overlay")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("WorldInlineSubViewOverlay TABLETOP", inlineBounds, density, tabletopHinge, tabletop, expectUpperPane = false)
        assertTrue("Inline strip must fit inside lower pane (height=${inlineBounds.height})", inlineBounds.height >= HUD_MIN_TOUCH_TARGET)

        val macroBounds = composeRule.onNodeWithTag("world_hud_macro_strip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("HudMacroStripOverlay TABLETOP", macroBounds, density, tabletopHinge, tabletop, expectUpperPane = false)
        assertTrue("Macro strip must fit inside lower pane (height=${macroBounds.height})", macroBounds.height >= HUD_MIN_TOUCH_TARGET)

        // In FLAT, oversized bottom padding is preserved unclamped (sits higher up in the 900dp viewport)
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val inlineFlat = composeRule.onNodeWithTag("world_inline_subview_overlay").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("FLAT inline strip should sit at unclamped bottom padding (bottom=${inlineFlat.bottom})", inlineFlat.bottom <= 485.dp)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun hudPrecisionLoupeOverlayStaysDisjointFromBookAndTabletopHingesAndPreservesFlatLayout() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var reticleX by mutableFloatStateOf(360f)
        var reticleY by mutableFloatStateOf(450f)
        var viewportClicks = 0
        var pinToggles = 0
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
                                .testTag("loupe_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = reticleX,
                            reticleY = reticleY,
                            pinOnRelease = false,
                            onTogglePinOnRelease = { pinToggles++ },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val loupeTags = listOf(
            "world_hud_loupe_circle",
            "world_hud_loupe_action_pill",
            "world_hud_loupe_pin_macro_btn",
        )

        // 1. BOOK LTR with finger on hinge midpoint: all loupe controls stay strictly right of hinge
        composeRule.waitForIdle()
        for (tag in loupeTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("HudLoupe $tag BOOK LTR", bounds, density, bookHinge, book, LayoutDirection.Ltr)
        }
        val _ = composeRule.onNodeWithTag("world_hud_loupe_pin_macro_btn").performClick()
        assertEquals("Pin macro button must remain clickable in BOOK LTR", 1, pinToggles)
        val _ = composeRule.onNodeWithTag("loupe_underlying_viewport").performClick()
        assertEquals("Underlying viewport must remain clickable outside loupe controls", 1, viewportClicks)

        // 2. BOOK RTL with finger on hinge midpoint: all loupe controls stay strictly left of hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        for (tag in loupeTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromBookHinge("HudLoupe $tag BOOK RTL", bounds, density, bookHinge, book, LayoutDirection.Rtl)
        }

        // 3. TABLETOP upper pane: all loupe controls stay strictly above horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
            reticleX = 360f
            reticleY = 410f
        }
        composeRule.waitForIdle()
        for (tag in loupeTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("HudLoupe $tag TABLETOP upper", bounds, density, tabletopHinge, tabletop, expectUpperPane = true)
        }

        // 4. TABLETOP lower pane near hinge: flips below fingertip and stays strictly below horizontal hinge
        composeRule.runOnUiThread {
            reticleY = 480f
        }
        composeRule.waitForIdle()
        for (tag in loupeTags) {
            val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertDisjointFromTabletopHinge("HudLoupe $tag TABLETOP lower", bounds, density, tabletopHinge, tabletop, expectUpperPane = false)
        }

        // 5. FLAT posture: loupe circle centers horizontally over finger X
        composeRule.runOnUiThread {
            posture = WindowPostureState.FLAT
            reticleX = 360f
            reticleY = 450f
        }
        composeRule.waitForIdle()
        val flatCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").assertIsDisplayed().getUnclippedBoundsInRoot()
        val flatCenterXPx = with(density) { ((flatCircleBounds.left + flatCircleBounds.right) * 0.5f).toPx() }
        assertEquals("FLAT loupe circle must remain centered on finger X", 360f, flatCenterXPx, 2f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun buildMarqueeOverlayPillStaysDisjointFromBookAndTabletopHingesWhileSelectionBoxRemainsFullBleed() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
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
                                .testTag("marquee_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        BuildMarqueeOverlay(
                            marqueeRect = MarqueeSelectionRect(startX = 80f, startY = 120f, endX = 620f, endY = 700f),
                            boxSelectEnabled = true,
                            copySelectionEnabled = false,
                            selectedCount = 3,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        // 1. BOOK LTR: pill stays right of hinge while selection box canvas remains full-bleed
        composeRule.waitForIdle()
        val pillBookLtr = composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("BuildMarquee pill BOOK LTR", pillBookLtr, density, bookHinge, book, LayoutDirection.Ltr)
        val canvasBookLtr = composeRule.onNodeWithTag("build_marquee_selection_box").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals("Marquee canvas must stay full-bleed left=0dp", 0f, canvasBookLtr.left.value, 1f)
        assertEquals("Marquee canvas must stay full-bleed right=720dp", 720f, canvasBookLtr.right.value, 1f)

        val _ = composeRule.onNodeWithTag("marquee_underlying_viewport").performClick()
        assertEquals("Underlying viewport must remain clickable through BuildMarqueeOverlay", 1, viewportClicks)

        // 2. BOOK RTL: pill stays left of hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val pillBookRtl = composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromBookHinge("BuildMarquee pill BOOK RTL", pillBookRtl, density, bookHinge, book, LayoutDirection.Rtl)

        // 3. TABLETOP: pill stays in upper pane above horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val pillTabletop = composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("BuildMarquee pill TABLETOP", pillTabletop, density, tabletopHinge, tabletop, expectUpperPane = true)

        // 4. FLAT: pill is top-centered across full 720dp viewport
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val pillFlat = composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val flatCenterX = (pillFlat.left.value + pillFlat.right.value) * 0.5f
        assertEquals("FLAT build_selection_mode_pill must stay top-centered across full viewport", 360f, flatCenterX, 2f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun buildMarqueeOverlayWithLeadingAnchorAvoidsDockedTrailingDrawerInBookLtrAndRtl() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides book,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        BuildMarqueeOverlay(
                            marqueeRect = MarqueeSelectionRect(startX = 80f, startY = 120f, endX = 620f, endY = 700f),
                            boxSelectEnabled = true,
                            copySelectionEnabled = false,
                            selectedCount = 2,
                            horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive = true),
                            modifier = Modifier.fillMaxSize(),
                        )
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                            paneContentAlignment = Alignment.TopEnd,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 300.dp, height = 420.dp)
                                    .testTag("world_docked_trailing_drawer_slot"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrPill = composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val ltrDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("BuildMarquee pill BOOK LTR", ltrPill, density, bookHinge, book, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK LTR BuildMarquee vs drawer", ltrPill, ltrDrawer)
        val canvasLtr = composeRule.onNodeWithTag("build_marquee_selection_box").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(0f, canvasLtr.left.value, 1f)
        assertEquals(720f, canvasLtr.right.value, 1f)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlPill = composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val rtlDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("BuildMarquee pill BOOK RTL", rtlPill, density, bookHinge, book, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK RTL BuildMarquee vs drawer", rtlPill, rtlDrawer)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun viewportGizmoModeBarAvoidsHingeAndDockedDrawerAcrossPosturesAndPreservesFullBleedCanvas() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        val gizmoFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                mode = GizmoMode.TRANSLATE,
                pivotScreenX = 360f,
                pivotScreenY = 450f,
            ),
        )
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var selectedMode by mutableStateOf(GizmoMode.TRANSLATE)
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
                                .testTag("gizmo_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        ViewportGizmoOverlay(
                            stateFlow = gizmoFlow,
                            visible = true,
                            onModeChange = { selectedMode = it },
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                            horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive = true),
                            modifier = Modifier.fillMaxSize(),
                        )
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                            paneContentAlignment = Alignment.TopEnd,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 300.dp, height = 420.dp)
                                    .testTag("world_docked_trailing_drawer_slot"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrBar = composeRule.onNodeWithTag("viewport_gizmo_mode_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val ltrDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("Gizmo mode bar BOOK LTR", ltrBar, density, bookHinge, book, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK LTR Gizmo mode bar vs drawer", ltrBar, ltrDrawer)
        val canvasBounds = composeRule.onNodeWithTag("viewport_gizmo_canvas").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(0f, canvasBounds.left.value, 1f)
        assertEquals(720f, canvasBounds.right.value, 1f)

        val _ = composeRule.onNodeWithTag("gizmo_mode_rotate").performClick()
        assertEquals(GizmoMode.ROTATE, selectedMode)
        val _ = composeRule.onNodeWithTag("gizmo_underlying_viewport").performClick()
        assertEquals(1, viewportClicks)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBar = composeRule.onNodeWithTag("viewport_gizmo_mode_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val rtlDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("Gizmo mode bar BOOK RTL", rtlBar, density, bookHinge, book, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK RTL Gizmo mode bar vs drawer", rtlBar, rtlDrawer)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val tabletopBar = composeRule.onNodeWithTag("viewport_gizmo_mode_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("Gizmo mode bar TABLETOP", tabletopBar, density, tabletopHinge, tabletop, expectUpperPane = true)

        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val flatBar = composeRule.onNodeWithTag("viewport_gizmo_mode_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val flatCenterX = (flatBar.left.value + flatBar.right.value) * 0.5f
        assertEquals("FLAT viewport_gizmo_mode_bar must stay top-centered", 360f, flatCenterX, 2f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun terrainSculptTopStatusPillAvoidsHingeAndDockedDrawerAcrossPostures() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var undoClicks = 0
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
                                .testTag("terrain_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        val screenPadding = LocalLinkpointDensity.current.screenPadding
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                            horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive = true),
                            paneContentAlignment = Alignment.TopCenter,
                            paneTestTag = "terrain_sculpt_top_pill_hinge_pane",
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            val maxPillWidth = if (overlayMetrics.isConstrained) {
                                minOf(420.dp, (overlayMetrics.paneWidthDp - screenPadding * 2).coerceAtLeast(0.dp))
                            } else {
                                420.dp
                            }
                            TerrainSculptTopStatusPill(
                                elevationMeters = 24.5f,
                                lockedHeightMeters = null,
                                stylusPressure = null,
                                strengthFraction = 0.5f,
                                canTerraform = true,
                                regionBlocksTerraform = false,
                                isConnected = true,
                                undoFeedback = null,
                                onUndo = { undoClicks++ },
                                onClose = {},
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 64.dp, start = screenPadding, end = screenPadding)
                                    .widthIn(max = maxPillWidth),
                            )
                        }
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                            paneContentAlignment = Alignment.TopEnd,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 300.dp, height = 420.dp)
                                    .testTag("world_docked_trailing_drawer_slot"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrPill = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container").assertIsDisplayed().getUnclippedBoundsInRoot()
        val ltrDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("TerrainSculpt pill BOOK LTR", ltrPill, density, bookHinge, book, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK LTR TerrainSculpt pill vs drawer", ltrPill, ltrDrawer)

        val _ = composeRule.onNodeWithTag("terrain_sculpt_undo_button").performClick()
        assertEquals(1, undoClicks)
        val _ = composeRule.onNodeWithTag("terrain_underlying_viewport").performClick()
        assertEquals(1, viewportClicks)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlPill = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container").assertIsDisplayed().getUnclippedBoundsInRoot()
        val rtlDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("TerrainSculpt pill BOOK RTL", rtlPill, density, bookHinge, book, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK RTL TerrainSculpt pill vs drawer", rtlPill, rtlDrawer)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val tabletopPill = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("TerrainSculpt pill TABLETOP", tabletopPill, density, tabletopHinge, tabletop, expectUpperPane = true)

        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val flatPill = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container").assertIsDisplayed().getUnclippedBoundsInRoot()
        val flatCenterX = (flatPill.left.value + flatPill.right.value) * 0.5f
        assertEquals("FLAT terrain_sculpt_top_pill_container must stay top-centered", 360f, flatCenterX, 2f)
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun dofTapFocusPromptPillFitsBookHalfPaneAvoidsDrawerAndKeepsReticleFullBleed() {
        val bookHinge = HingeBoundsPx(left = 290, top = 0, right = 310, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 600, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var doneClicks = 0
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
                                .testTag("dof_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        DofTapFocusReticleOverlay(
                            cinematicLook = CinematicLookSettings(
                                dofEnabled = true,
                                dofTapFocusTarget = DofTapFocusTarget(
                                    screenNormX = 0.75f,
                                    screenNormY = 0.5f,
                                    distanceMeters = 4.5f,
                                ),
                            ),
                            tapFocusPickMode = true,
                            captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                            liveFocusDistanceMeters = 4.5f,
                            onDoneTapFocus = { doneClicks++ },
                            onToggleTrackSubject = {},
                            horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive = true),
                            modifier = Modifier.fillMaxSize(),
                        )
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                            horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                            paneContentAlignment = Alignment.TopEnd,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 250.dp, height = 400.dp)
                                    .testTag("world_docked_trailing_drawer_slot"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrPill = composeRule.onNodeWithTag("dof_tap_focus_prompt_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val ltrDone = composeRule.onNodeWithTag("dof_tap_focus_done_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        val ltrDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("DoF prompt pill BOOK LTR", ltrPill, density, bookHinge, book, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK LTR DoF prompt pill vs drawer", ltrPill, ltrDrawer)
        assertTrue("Done button must fit inside prompt pill (done=$ltrDone, pill=$ltrPill)", ltrDone.right.value <= ltrPill.right.value + 1f)

        val _ = composeRule.onNodeWithTag("dof_tap_focus_done_button").performClick()
        assertEquals(1, doneClicks)
        val _ = composeRule.onNodeWithTag("dof_underlying_viewport").performClick()
        assertEquals(1, viewportClicks)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlPill = composeRule.onNodeWithTag("dof_tap_focus_prompt_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val rtlDrawer = composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("DoF prompt pill BOOK RTL", rtlPill, density, bookHinge, book, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertNonOverlapping("BOOK RTL DoF prompt pill vs drawer", rtlPill, rtlDrawer)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val tabletopPill = composeRule.onNodeWithTag("dof_tap_focus_prompt_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("DoF prompt pill TABLETOP", tabletopPill, density, tabletopHinge, tabletop, expectUpperPane = true)

        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val flatPill = composeRule.onNodeWithTag("dof_tap_focus_prompt_pill").assertIsDisplayed().getUnclippedBoundsInRoot()
        val flatCenterX = (flatPill.left.value + flatPill.right.value) * 0.5f
        assertEquals("FLAT dof_tap_focus_prompt_pill must stay top-centered", 300f, flatCenterX, 2f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun mouselookRecaptureHintAndCockpitDropZoneStayInLeadingPaneAcrossPostures() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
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
                                .testTag("mouselook_drop_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        CockpitDropZoneOverlay(
                            accepted = true,
                            label = "Drop to rez object in world",
                            icon = LinkpointIcons.World.Object3d,
                            testTag = "world_drag_drop_overlay",
                        )
                        MouselookRecaptureHint(visible = true)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dropTintLtr = composeRule.onNodeWithTag("world_drag_drop_overlay").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals("Drop-zone tint must stay full-bleed left=0dp", 0f, dropTintLtr.left.value, 1f)
        assertEquals("Drop-zone tint must stay full-bleed right=720dp", 720f, dropTintLtr.right.value, 1f)
        val dropChipLtr = composeRule.onNodeWithTag("world_drag_drop_overlay_chip").assertIsDisplayed().getUnclippedBoundsInRoot()
        val hintLtr = composeRule.onNodeWithTag("world_mouselook_recapture_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("Drop chip BOOK LTR", dropChipLtr, density, bookHinge, book, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertInBookPane("Mouselook hint BOOK LTR", hintLtr, density, bookHinge, book, LayoutDirection.Ltr, HingeSafeOverlayHorizontalAnchor.LEADING)

        val _ = composeRule.onNodeWithTag("mouselook_drop_underlying_viewport").performClick()
        assertEquals(1, viewportClicks)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val dropChipRtl = composeRule.onNodeWithTag("world_drag_drop_overlay_chip").assertIsDisplayed().getUnclippedBoundsInRoot()
        val hintRtl = composeRule.onNodeWithTag("world_mouselook_recapture_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane("Drop chip BOOK RTL", dropChipRtl, density, bookHinge, book, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)
        assertInBookPane("Mouselook hint BOOK RTL", hintRtl, density, bookHinge, book, LayoutDirection.Rtl, HingeSafeOverlayHorizontalAnchor.LEADING)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val dropChipTabletop = composeRule.onNodeWithTag("world_drag_drop_overlay_chip").assertIsDisplayed().getUnclippedBoundsInRoot()
        val hintTabletop = composeRule.onNodeWithTag("world_mouselook_recapture_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge("Drop chip TABLETOP", dropChipTabletop, density, tabletopHinge, tabletop, expectUpperPane = true)
        assertDisjointFromTabletopHinge("Mouselook hint TABLETOP", hintTabletop, density, tabletopHinge, tabletop, expectUpperPane = true)

        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val dropChipFlat = composeRule.onNodeWithTag("world_drag_drop_overlay_chip").assertIsDisplayed().getUnclippedBoundsInRoot()
        val hintFlat = composeRule.onNodeWithTag("world_mouselook_recapture_hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals("FLAT drop chip must stay centered", 360f, (dropChipFlat.left.value + dropChipFlat.right.value) * 0.5f, 2f)
        assertEquals("FLAT mouselook hint must stay centered", 360f, (hintFlat.left.value + hintFlat.right.value) * 0.5f, 2f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun viewportLookCompareOverlayAvoidsHingeAndPassesTapsInBookAndTabletop() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val book = bookPosture(bookHinge)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletop = tabletopPosture(tabletopHinge)
        var posture by mutableStateOf(book)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var splitFraction by mutableFloatStateOf(0.5f)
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
                                .align(Alignment.BottomStart)
                                .size(120.dp)
                                .testTag("look_compare_underlying_viewport")
                                .clickable { viewportClicks++ },
                        )
                        ViewportLookCompareOverlay(
                            visible = true,
                            splitRatio = splitFraction,
                            beforeLabel = "Before",
                            onSplitRatioChange = { splitFraction = it },
                        )
                    }
                }
            }
        }

        // BOOK LTR: stays in trailing pane and passes taps outside its bounds to underlying viewport
        composeRule.waitForIdle()
        val ltrHandle = composeRule.onNodeWithTag("viewport_look_compare_handle").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane(
            "ViewportLookCompareOverlay BOOK LTR",
            ltrHandle,
            density,
            bookHinge,
            book,
            LayoutDirection.Ltr,
            HingeSafeOverlayHorizontalAnchor.TRAILING,
        )
        val _ = composeRule.onNodeWithTag("look_compare_underlying_viewport").performClick()
        assertEquals(1, viewportClicks)

        // BOOK RTL: stays in physical left pane
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlHandle = composeRule.onNodeWithTag("viewport_look_compare_handle").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertInBookPane(
            "ViewportLookCompareOverlay BOOK RTL",
            rtlHandle,
            density,
            bookHinge,
            book,
            LayoutDirection.Rtl,
            HingeSafeOverlayHorizontalAnchor.TRAILING,
        )

        // TABLETOP: stays in upper pane above horizontal hinge and passes taps to lower-pane viewport
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletop
        }
        composeRule.waitForIdle()
        val tabletopHandle = composeRule.onNodeWithTag("viewport_look_compare_handle").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertDisjointFromTabletopHinge(
            "ViewportLookCompareOverlay TABLETOP",
            tabletopHandle,
            density,
            tabletopHinge,
            tabletop,
            expectUpperPane = true,
        )
        val _ = composeRule.onNodeWithTag("look_compare_underlying_viewport").performClick()
        assertEquals(2, viewportClicks)
    }
}

package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.HudTapMacroCodec
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class HudLoupeAndMacrosComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hudTapMacroCodecRoundTripsAndIgnoresMalformedJson() {
        val attachUuid = UUID.randomUUID()
        val objUuid = UUID.randomUUID()
        val childUuid = UUID.randomUUID()
        val macros = listOf(
            HudTapMacro(
                id = "m-attach",
                label = "AO Sit",
                hudKey = HudStableKey.AttachItem(attachUuid),
                hudLabel = "AO HUD",
                childFullId = childUuid,
                childName = "SitBtn",
                relativePosition = Vec3(0.1f, 0.2f, -0.05f),
                relativeRotation = Quat(0f, 0f, 0f, 1f),
                faceIndex = 3,
                hitPosition = Vec3(0.1f, 0.2f, 0f),
                uv = Vec3(0.25f, 0.75f, 0f),
                st = Vec3(0.25f, 0.75f, 0f),
                normal = Vec3(0f, 0f, 1f),
                binormal = Vec3(1f, 0f, 0f),
            ),
            HudTapMacro(
                id = "m-obj",
                label = "Alpha Feet",
                hudKey = HudStableKey.ObjectUuid(objUuid),
                hudLabel = "Body HUD",
            ),
        )

        val encoded = HudTapMacroCodec.encode(macros)
        val decoded = HudTapMacroCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("m-attach", decoded[0].id)
        assertEquals("AO Sit", decoded[0].label)
        assertEquals(HudStableKey.AttachItem(attachUuid), decoded[0].hudKey)
        assertEquals(childUuid, decoded[0].childFullId)
        assertEquals(3, decoded[0].faceIndex)
        assertEquals(HudStableKey.ObjectUuid(objUuid), decoded[1].hudKey)

        assertTrue(HudTapMacroCodec.decode("not-json").isEmpty())
        assertTrue(HudTapMacroCodec.decode("").isEmpty())
    }

    @Test
    fun prefsIsolatesHudTapMacrosPerAvatarAndGridScope() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(ctx)
        val avatarA = UUID.randomUUID()
        val avatarB = UUID.randomUUID()
        val macroA = HudTapMacro(
            id = "m-a",
            label = "Smile",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "Face HUD",
        )
        val macroB = HudTapMacro(
            id = "m-b",
            label = "Dance",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "Dance HUD",
        )

        prefs.saveHudTapMacros(avatarA, listOf(macroA), "secondlife")
        prefs.saveHudTapMacros(avatarB, listOf(macroB), "secondlife")
        prefs.saveHudTapMacros(avatarA, emptyList(), "osgrid")

        assertEquals(listOf("m-a"), prefs.loadHudTapMacros(avatarA, "secondlife").map { it.id })
        assertEquals(listOf("m-b"), prefs.loadHudTapMacros(avatarB, "secondlife").map { it.id })
        assertTrue(prefs.loadHudTapMacros(avatarA, "osgrid").isEmpty())
    }

    @Test
    fun computeHudLoupeCenterOffsetsAboveFingerAndFlipsNearTopEdge() {
        // Middle of viewport: loupe sits directly above finger.
        val (midX, midY) = computeHudLoupeCenterPx(
            fingerX = 500f,
            fingerY = 800f,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1920f,
            loupeRadiusPx = 144f,
            offsetAboveFingerPx = 220f,
            edgeMarginPx = 24f,
            pillClearancePx = 112f,
        )
        assertEquals(500f, midX, 0.5f)
        assertEquals(580f, midY, 0.5f)

        // Near top edge: flips below finger so loupe stays inside viewport.
        val (_, topY) = computeHudLoupeCenterPx(
            fingerX = 500f,
            fingerY = 60f,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1920f,
            loupeRadiusPx = 144f,
            offsetAboveFingerPx = 220f,
            edgeMarginPx = 24f,
            pillClearancePx = 112f,
        )
        assertTrue("Loupe near top edge must flip below finger", topY > 60f)
    }

    @Test
    fun computeHudLoupeCenterClampsInsideSafeAreaInsetsOnAllEdges() {
        val viewportW = 1080f
        val viewportH = 2400f
        val radius = 216f // 72dp at 3x
        val offsetAbove = 288f // 96dp at 3x
        val edgeMargin = 36f // 12dp at 3x
        val pillClearance = 168f // 56dp at 3x
        val insetLeft = 96f
        val insetTop = 144f
        val insetRight = 84f
        val insetBottom = 180f

        // Near top safe inset: flips below finger and stays below insetTop + edgeMargin.
        val (topLeftX, topLeftY) = computeHudLoupeCenterPx(
            fingerX = 20f,
            fingerY = 180f,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            safeInsetLeftPx = insetLeft,
            safeInsetTopPx = insetTop,
            safeInsetRightPx = insetRight,
            safeInsetBottomPx = insetBottom,
        )
        assertEquals(insetLeft + radius + edgeMargin, topLeftX, 0.5f)
        assertTrue("Lens top must stay clear of top safe inset", topLeftY - radius >= insetTop + edgeMargin - 0.5f)
        assertTrue("Lens near top safe inset must flip below finger", topLeftY > 180f)

        // Near bottom-right safe insets: clamps lens and pill clear of right and bottom insets.
        val (bottomRightX, bottomRightY) = computeHudLoupeCenterPx(
            fingerX = 1070f,
            fingerY = 2380f,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            safeInsetLeftPx = insetLeft,
            safeInsetTopPx = insetTop,
            safeInsetRightPx = insetRight,
            safeInsetBottomPx = insetBottom,
        )
        assertEquals(viewportW - insetRight - radius - edgeMargin, bottomRightX, 0.5f)
        assertEquals(viewportH - insetBottom - radius - pillClearance - edgeMargin, bottomRightY, 0.5f)
        assertTrue(
            "Pill bottom must stay clear of bottom safe inset",
            bottomRightY + radius + pillClearance <= viewportH - insetBottom - edgeMargin + 0.5f,
        )
    }

    @Test
    fun computeHudLoupeProjectionNormalizesFullBleedAndProjectsAllEdgesAndCorners() {
        val viewportW = 1080f
        val viewportH = 1920f
        val bmpW = 1080
        val bmpH = 1920
        val lensSize = 432f // 144dp at 3x -> 4x zoom samples 108x108 px (18dp half-width = 54px)

        fun assertZeroAimingDrift(reticleX: Float, reticleY: Float, proj: HudLoupeProjection) {
            val expectedBmpX = (reticleX / viewportW).coerceIn(0f, 1f) * bmpW
            val expectedBmpY = (reticleY / viewportH).coerceIn(0f, 1f) * bmpH
            val projectedBmpX = proj.srcOffset.x + (proj.crosshairOffset.x / lensSize) * proj.srcSize.width
            val projectedBmpY = proj.srcOffset.y + (proj.crosshairOffset.y / lensSize) * proj.srcSize.height
            assertEquals("X aiming drift for ($reticleX, $reticleY)", expectedBmpX, projectedBmpX, 0.01f)
            assertEquals("Y aiming drift for ($reticleX, $reticleY)", expectedBmpY, projectedBmpY, 0.01f)
        }

        // Mid-screen: unclamped crop places crosshair at exact lens center.
        val mid = computeHudLoupeProjection(
            reticleX = 540f,
            reticleY = 960f,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            bitmapWidthPx = bmpW,
            bitmapHeightPx = bmpH,
            lensWidthPx = lensSize,
            lensHeightPx = lensSize,
        )
        assertEquals(108, mid.srcSize.width)
        assertEquals(108, mid.srcSize.height)
        assertEquals(486, mid.srcOffset.x)
        assertEquals(906, mid.srcOffset.y)
        assertEquals(lensSize * 0.5f, mid.crosshairOffset.x, 0.01f)
        assertEquals(lensSize * 0.5f, mid.crosshairOffset.y, 0.01f)
        assertZeroAimingDrift(540f, 960f, mid)

        // All four edges within 18 dp (54 px at 3x): crop clamps and crosshair shifts to match exact target pixel.
        val edgeCases = listOf(
            18f to 960f, // left edge
            (viewportW - 18f) to 960f, // right edge
            540f to 18f, // top edge
            540f to (viewportH - 18f), // bottom edge
        )
        for ((rx, ry) in edgeCases) {
            val proj = computeHudLoupeProjection(
                reticleX = rx,
                reticleY = ry,
                viewportWidthPx = viewportW,
                viewportHeightPx = viewportH,
                bitmapWidthPx = bmpW,
                bitmapHeightPx = bmpH,
                lensWidthPx = lensSize,
                lensHeightPx = lensSize,
            )
            assertZeroAimingDrift(rx, ry, proj)
        }
        val leftProj = computeHudLoupeProjection(18f, 960f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(0, leftProj.srcOffset.x)
        assertTrue("Left-edge crosshair must shift left of lens center", leftProj.crosshairOffset.x < lensSize * 0.5f)
        val rightProj = computeHudLoupeProjection(viewportW - 18f, 960f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(bmpW - rightProj.srcSize.width, rightProj.srcOffset.x)
        assertTrue("Right-edge crosshair must shift right of lens center", rightProj.crosshairOffset.x > lensSize * 0.5f)
        val topProj = computeHudLoupeProjection(540f, 18f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(0, topProj.srcOffset.y)
        assertTrue("Top-edge crosshair must shift above lens center", topProj.crosshairOffset.y < lensSize * 0.5f)
        val bottomProj = computeHudLoupeProjection(540f, viewportH - 18f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(bmpH - bottomProj.srcSize.height, bottomProj.srcOffset.y)
        assertTrue("Bottom-edge crosshair must shift below lens center", bottomProj.crosshairOffset.y > lensSize * 0.5f)

        // All four corners: simultaneous X/Y clamping with zero aiming drift.
        val corners = listOf(
            0f to 0f,
            viewportW to 0f,
            0f to viewportH,
            viewportW to viewportH,
            12f to 12f,
            (viewportW - 12f) to (viewportH - 12f),
        )
        for ((cx, cy) in corners) {
            val proj = computeHudLoupeProjection(
                reticleX = cx,
                reticleY = cy,
                viewportWidthPx = viewportW,
                viewportHeightPx = viewportH,
                bitmapWidthPx = bmpW,
                bitmapHeightPx = bmpH,
                lensWidthPx = lensSize,
                lensHeightPx = lensSize,
            )
            assertZeroAimingDrift(cx, cy, proj)
        }

        // Scaled snapshot bitmap (half-resolution capture): normalization still maps accurately.
        val halfBmpProj = computeHudLoupeProjection(
            reticleX = 27f,
            reticleY = 1893f,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            bitmapWidthPx = 540,
            bitmapHeightPx = 960,
            lensWidthPx = lensSize,
            lensHeightPx = lensSize,
        )
        assertEquals(0, halfBmpProj.srcOffset.x)
        assertEquals(960 - halfBmpProj.srcSize.height, halfBmpProj.srcOffset.y)
        val halfMappedX = halfBmpProj.srcOffset.x + (halfBmpProj.crosshairOffset.x / lensSize) * halfBmpProj.srcSize.width
        val halfMappedY = halfBmpProj.srcOffset.y + (halfBmpProj.crosshairOffset.y / lensSize) * halfBmpProj.srcSize.height
        assertEquals(27f / viewportW * 540f, halfMappedX, 0.01f)
        assertEquals(1893f / viewportH * 960f, halfMappedY, 0.01f)
    }

    @Test
    fun hudPrecisionLoupeOverlayStaysFullBleedWhileClampingLensInsideSafeAreaInsets() {
        val snapshot = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = snapshot,
                            reticleX = 12f,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            safeAreaInsets = WindowInsets(left = 24.dp, top = 48.dp, right = 16.dp, bottom = 36.dp),
                            shellOverlayInsets = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 20.dp),
                        )
                    }
                }
            }

            val overlayBounds = composeRule.onNodeWithTag("world_hud_loupe_overlay").getUnclippedBoundsInRoot()
            assertEquals("Overlay must start at full-bleed left=0dp", 0f, overlayBounds.left.value, 1f)
            assertEquals("Overlay must start at full-bleed top=0dp", 0f, overlayBounds.top.value, 1f)
            assertEquals("Overlay must span full-bleed width", 400f, overlayBounds.right.value, 1f)
            assertEquals("Overlay must span full-bleed height", 800f, overlayBounds.bottom.value, 1f)

            val lensCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()
            // Safe insets: left = 24 + 8 = 32dp, top = 48 + 12 = 60dp, plus 12dp edge margin.
            assertTrue(
                "Lens circle left (${lensCircleBounds.left}) must clear safe+shell left inset (44dp)",
                lensCircleBounds.left.value >= 43f,
            )
            assertTrue(
                "Lens circle top (${lensCircleBounds.top}) must clear safe+shell top inset (72dp)",
                lensCircleBounds.top.value >= 71f,
            )
            composeRule.onNodeWithTag("world_hud_loupe_action_pill").assertIsDisplayed()
        } finally {
            snapshot.recycle()
        }
    }

    @Test
    fun hudPrecisionLoupeOverlayDisplaysReticleAndTogglesPinMacro() {
        var pinToggled = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HudPrecisionLoupeOverlay(
                    snapshotBitmap = null,
                    reticleX = 240f,
                    reticleY = 480f,
                    pinOnRelease = false,
                    onTogglePinOnRelease = { pinToggled++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_loupe_zoom_badge").assertIsDisplayed()
        composeRule.onNodeWithText("4x").assertIsDisplayed()
        composeRule.onNodeWithText("Release to Tap").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_loupe_pin_macro_btn").performClick()
        assertEquals(1, pinToggled)
    }

    @Test
    fun hudMacroStripOverlayTriggersMacrosAndControls() {
        val triggered = mutableListOf<String>()
        var recordToggled = 0
        var collapsed = 0
        val macros = listOf(
            HudTapMacro(
                id = "m1",
                label = "AO Sit",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "AO HUD",
            ),
            HudTapMacro(
                id = "m2",
                label = "Alpha: Feet",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "Body HUD",
            ),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HudMacroStripOverlay(
                    macros = macros,
                    canShowHuds = true,
                    recordModeEnabled = false,
                    onTriggerMacro = { triggered += it.id },
                    onToggleRecordMode = { recordToggled++ },
                    onCollapse = { collapsed++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_macro_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_macro_chip_m1").performClick()
        composeRule.onNodeWithTag("world_hud_macro_chip_m2").performClick()
        composeRule.onNodeWithTag("world_hud_macro_strip_add").performClick()
        composeRule.onNodeWithTag("world_hud_macro_strip_collapse").performClick()

        assertEquals(listOf("m1", "m2"), triggered)
        assertEquals(1, recordToggled)
        assertEquals(1, collapsed)
    }

    @Test
    fun hudMacroStripStacksVerticallyWithStandButtonAndQuickTouchBannerWithoutOverlap() {
        val macros = listOf(
            HudTapMacro(
                id = "m1",
                label = "AO Sit",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "AO HUD",
            ),
            HudTapMacro(
                id = "m2",
                label = "Smile",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "Face HUD",
            ),
        )
        val extraHudPadH = 16.dp
        val trailingDrawerClearance = 220.dp
        val startPadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
        val endPadding = maxOf(startPadding, trailingDrawerClearance)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                Box(modifier = Modifier.size(width = 800.dp, height = 480.dp)) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = startPadding,
                                end = endPadding,
                                top = 12.dp,
                                bottom = 78.dp,
                            )
                            .widthIn(max = 480.dp)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(listSpacing),
                    ) {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 128.dp, minHeight = 48.dp)
                                .testTag("world_stand_up_button"),
                        ) {
                            Text("Stand")
                        }
                        WorldQuickTouchBanner(
                            message = "Door: Touch",
                            onOpenMenu = {},
                        )
                        HudMacroStripOverlay(
                            macros = macros,
                            canShowHuds = true,
                            recordModeEnabled = false,
                            onTriggerMacro = {},
                            onToggleRecordMode = {},
                            onCollapse = {},
                        )
                    }
                }
            }
        }

        val standBounds = composeRule.onNodeWithTag("world_stand_up_button").getUnclippedBoundsInRoot()
        val bannerBounds = composeRule.onNodeWithTag("world_quick_touch_banner").getUnclippedBoundsInRoot()
        val stripBounds = composeRule.onNodeWithTag("world_hud_macro_strip").getUnclippedBoundsInRoot()

        assertTrue(
            "Stand button bottom (${standBounds.bottom}) must stay above quick-touch banner top (${bannerBounds.top})",
            standBounds.bottom <= bannerBounds.top,
        )
        assertTrue(
            "Quick-touch banner bottom (${bannerBounds.bottom}) must stay above macro strip top (${stripBounds.top})",
            bannerBounds.bottom <= stripBounds.top,
        )
        assertTrue(
            "Macro strip left (${stripBounds.left}) must clear start padding ($startPadding)",
            stripBounds.left >= startPadding - 1.dp,
        )
        assertTrue(
            "Macro strip right (${stripBounds.right}) must clear trailing drawer clearance ($endPadding)",
            stripBounds.right <= 800.dp - endPadding + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("world_hud_macro_chip_m1").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_hud_macro_strip_add")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_hud_macro_strip_collapse")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun wornHudPanelExposesLoupeToggleAndMacroManagementActions() {
        var loupeToggled = 0
        var recordToggled = 0
        val triggered = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        val macro = HudTapMacro(
            id = "m1",
            label = "Smile",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "Face HUD",
        )
        val worn = listOf(
            HudOption(
                localId = 100L,
                label = "Face HUD",
                pointId = 31,
                pointName = "HUD Center",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornHudPanel(
                    wornHuds = worn,
                    visibleHudIds = listOf(100L),
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1920,
                    hudScaleFor = { 1f },
                    canReattach = { false },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {},
                    onToggleHudVisibility = {},
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onReattachHud = {},
                    onClose = {},
                    loupeModeEnabled = false,
                    onToggleLoupeMode = { loupeToggled++ },
                    macroRecordModeEnabled = false,
                    onToggleMacroRecordMode = { recordToggled++ },
                    hudTapMacros = listOf(macro),
                    onTriggerMacro = { triggered += it.id },
                    onDeleteMacro = { deleted += it },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_loupe_toggle").performClick()
        composeRule.onNodeWithTag("world_hud_macro_record_toggle").performClick()
        composeRule.onNodeWithTag("world_hud_panel_macro_trigger_m1").performClick()
        composeRule.onNodeWithTag("world_hud_panel_macro_delete_m1").performClick()

        assertEquals(1, loupeToggled)
        assertEquals(1, recordToggled)
        assertEquals(listOf("m1"), triggered)
        assertEquals(listOf("m1"), deleted)
        assertFalse(deleted.isEmpty())
    }
}

package app.linkpoint.viewer.ui

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.HudPick
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudTapMacroCodec
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadHudTapMacros
import app.linkpoint.viewer.data.saveHudTapMacros
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudPickHit
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.PointerCapturePolicy
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HudLoupeAndMacrosComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun computeHudLoupeCenterStaysDisjointFromBookAndTabletopHingesAndPreservesFlat() {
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
        val radius = 72f
        val widePillHalfExtent = 110f
        val offsetAbove = 96f
        val edgeMargin = 12f
        val pillClearance = 56f

        // 1. BOOK LTR: finger on hinge midpoint picks trailing (physical right) pane and keeps wide pill off hinge.
        val (bookLtrMidX, _) = computeHudLoupeCenterPx(
            fingerX = 360f,
            fingerY = 450f,
            viewportWidthPx = 720f,
            viewportHeightPx = 900f,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            posture = bookPosture,
            layoutDirection = LayoutDirection.Ltr,
            density = 1f,
            horizontalHalfExtentPx = widePillHalfExtent,
        )
        assertTrue(
            "BOOK LTR midpoint must keep wide pill right of hinge (left=${bookLtrMidX - widePillHalfExtent})",
            bookLtrMidX - widePillHalfExtent >= 370f + edgeMargin - 0.5f,
        )

        // BOOK LTR: finger in left pane stays strictly left of hinge.
        val (bookLtrLeftX, _) = computeHudLoupeCenterPx(
            fingerX = 330f,
            fingerY = 450f,
            viewportWidthPx = 720f,
            viewportHeightPx = 900f,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            posture = bookPosture,
            layoutDirection = LayoutDirection.Ltr,
            density = 1f,
            horizontalHalfExtentPx = widePillHalfExtent,
        )
        assertTrue(
            "BOOK LTR left pane must keep wide pill left of hinge (right=${bookLtrLeftX + widePillHalfExtent})",
            bookLtrLeftX + widePillHalfExtent <= 350f - edgeMargin + 0.5f,
        )

        // 2. BOOK RTL: finger on hinge midpoint picks trailing (physical left) pane.
        val (bookRtlMidX, _) = computeHudLoupeCenterPx(
            fingerX = 360f,
            fingerY = 450f,
            viewportWidthPx = 720f,
            viewportHeightPx = 900f,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            posture = bookPosture,
            layoutDirection = LayoutDirection.Rtl,
            density = 1f,
            horizontalHalfExtentPx = widePillHalfExtent,
        )
        assertTrue(
            "BOOK RTL midpoint must keep wide pill left of hinge (right=${bookRtlMidX + widePillHalfExtent})",
            bookRtlMidX + widePillHalfExtent <= 350f - edgeMargin + 0.5f,
        )

        // 3. BOOK narrow half-pane (narrower than wide pill): clamps cleanly to pane center without crashing.
        val (narrowCenterX, _) = computeHudLoupeCenterPx(
            fingerX = 360f,
            fingerY = 450f,
            viewportWidthPx = 720f,
            viewportHeightPx = 900f,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            posture = bookPosture,
            layoutDirection = LayoutDirection.Ltr,
            density = 1f,
            horizontalHalfExtentPx = 240f,
        )
        assertEquals("Narrow BOOK half-pane must clamp to pane center", (370f + 720f) * 0.5f, narrowCenterX, 0.5f)

        // 4. TABLETOP upper pane: finger near bottom of upper pane keeps lens + action pill above hinge.
        val (_, tabletopUpperY) = computeHudLoupeCenterPx(
            fingerX = 360f,
            fingerY = 420f,
            viewportWidthPx = 720f,
            viewportHeightPx = 900f,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            posture = tabletopPosture,
            density = 1f,
        )
        assertTrue(
            "TABLETOP upper pane must keep action pill above hinge (bottom=${tabletopUpperY + radius + pillClearance})",
            tabletopUpperY + radius + pillClearance <= 440f - edgeMargin + 0.5f,
        )

        // 5. TABLETOP lower pane: finger near top of lower pane flips below fingertip inside lower pane.
        val (_, tabletopLowerY) = computeHudLoupeCenterPx(
            fingerX = 360f,
            fingerY = 480f,
            viewportWidthPx = 720f,
            viewportHeightPx = 900f,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            posture = tabletopPosture,
            density = 1f,
        )
        assertTrue("TABLETOP lower pane near hinge must flip below fingertip", tabletopLowerY > 480f)
        assertTrue(
            "TABLETOP lower pane must keep lens top below hinge (top=${tabletopLowerY - radius})",
            tabletopLowerY - radius >= 460f + edgeMargin - 0.5f,
        )

        // 6. FLAT posture: finger at center stays centered across full viewport.
        val (flatX, flatY) = computeHudLoupeCenterPx(
            fingerX = 360f,
            fingerY = 450f,
            viewportWidthPx = 720f,
            viewportHeightPx = 900f,
            loupeRadiusPx = radius,
            offsetAboveFingerPx = offsetAbove,
            edgeMarginPx = edgeMargin,
            pillClearancePx = pillClearance,
            posture = WindowPostureState.FLAT,
            density = 1f,
            horizontalHalfExtentPx = widePillHalfExtent,
        )
        assertEquals(360f, flatX, 0.5f)
        assertEquals(450f - offsetAbove, flatY, 0.5f)
    }

    @Test
    fun computeHudLoupeProjectionNormalizesFullBleedAndProjectsAllEdgesAndCorners() {
        val viewportW = 1080f
        val viewportH = 1920f
        val bmpW = 1080
        val bmpH = 1920
        val lensSize = 432f // 144dp at 3x -> 4x zoom samples 108x108 px (18dp half-width = 54px)
        val lensRadius = lensSize * 0.5f
        val reticleRadiusPx = 18f // 6dp at 3x

        fun assertZeroAimingDrift(reticleX: Float, reticleY: Float, proj: HudLoupeProjection) {
            val expectedBmpX = (reticleX / viewportW).coerceIn(0f, 1f) * bmpW
            val expectedBmpY = (reticleY / viewportH).coerceIn(0f, 1f) * bmpH
            val projectedBmpX = proj.srcOffset.x +
                ((proj.crosshairOffset.x - proj.dstOffset.x) / proj.dstSize.width.toFloat()) * proj.srcSize.width
            val projectedBmpY = proj.srcOffset.y +
                ((proj.crosshairOffset.y - proj.dstOffset.y) / proj.dstSize.height.toFloat()) * proj.srcSize.height
            assertEquals("X aiming drift for ($reticleX, $reticleY)", expectedBmpX, projectedBmpX, 0.01f)
            assertEquals("Y aiming drift for ($reticleX, $reticleY)", expectedBmpY, projectedBmpY, 0.01f)
        }

        fun assertReticleStrictlyInsideLens(reticleX: Float, reticleY: Float, proj: HudLoupeProjection) {
            val distFromCenter = hypot(
                proj.crosshairOffset.x - lensRadius,
                proj.crosshairOffset.y - lensRadius,
            )
            assertTrue(
                "Crosshair + 6dp reticle for ($reticleX, $reticleY) must stay strictly inside circular lens " +
                    "(dist=$distFromCenter, reticleRadius=$reticleRadiusPx, lensRadius=$lensRadius)",
                distFromCenter + reticleRadiusPx < lensRadius,
            )
        }

        // Mid-screen: unclamped crop places crosshair at exact lens center with full-lens destination.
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
        assertEquals(0, mid.dstOffset.x)
        assertEquals(0, mid.dstOffset.y)
        assertEquals(432, mid.dstSize.width)
        assertEquals(432, mid.dstSize.height)
        assertEquals(lensRadius, mid.crosshairOffset.x, 0.01f)
        assertEquals(lensRadius, mid.crosshairOffset.y, 0.01f)
        assertZeroAimingDrift(540f, 960f, mid)
        assertReticleStrictlyInsideLens(540f, 960f, mid)

        // All four edges within 18 dp (54 px at 3x): destination bounds pad out-of-bounds areas while
        // keeping the target pixel and crosshair centered in the circular lens with zero aiming drift.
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
            assertReticleStrictlyInsideLens(rx, ry, proj)
        }
        val leftProj = computeHudLoupeProjection(18f, 960f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(0, leftProj.srcOffset.x)
        assertTrue("Left-edge destination must pad right of lens left edge", leftProj.dstOffset.x > 0)
        assertEquals("Left-edge crosshair must stay centered", lensRadius, leftProj.crosshairOffset.x, 0.5f)
        val rightProj = computeHudLoupeProjection(viewportW - 18f, 960f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(bmpW - rightProj.srcSize.width, rightProj.srcOffset.x)
        assertTrue(
            "Right-edge destination must pad left of lens right edge",
            rightProj.dstOffset.x + rightProj.dstSize.width < lensSize,
        )
        assertEquals("Right-edge crosshair must stay centered", lensRadius, rightProj.crosshairOffset.x, 0.5f)
        val topProj = computeHudLoupeProjection(540f, 18f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(0, topProj.srcOffset.y)
        assertTrue("Top-edge destination must pad below lens top edge", topProj.dstOffset.y > 0)
        assertEquals("Top-edge crosshair must stay centered", lensRadius, topProj.crosshairOffset.y, 0.5f)
        val bottomProj = computeHudLoupeProjection(540f, viewportH - 18f, viewportW, viewportH, bmpW, bmpH, lensSize, lensSize)
        assertEquals(bmpH - bottomProj.srcSize.height, bottomProj.srcOffset.y)
        assertTrue(
            "Bottom-edge destination must pad above lens bottom edge",
            bottomProj.dstOffset.y + bottomProj.dstSize.height < lensSize,
        )
        assertEquals("Bottom-edge crosshair must stay centered", lensRadius, bottomProj.crosshairOffset.y, 0.5f)

        // All four corners: padded destination bounds keep the crosshair + 6dp reticle centered and visible.
        val corners = listOf(
            0f to 0f,
            viewportW to 0f,
            0f to viewportH,
            viewportW to viewportH,
            12f to 12f,
            (viewportW - 12f) to 12f,
            12f to (viewportH - 12f),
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
            assertReticleStrictlyInsideLens(cx, cy, proj)
            assertEquals("Corner crosshair X must stay centered for ($cx, $cy)", lensRadius, proj.crosshairOffset.x, 0.5f)
            assertEquals("Corner crosshair Y must stay centered for ($cx, $cy)", lensRadius, proj.crosshairOffset.y, 0.5f)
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
        val halfMappedX = halfBmpProj.srcOffset.x +
            ((halfBmpProj.crosshairOffset.x - halfBmpProj.dstOffset.x) / halfBmpProj.dstSize.width.toFloat()) *
            halfBmpProj.srcSize.width
        val halfMappedY = halfBmpProj.srcOffset.y +
            ((halfBmpProj.crosshairOffset.y - halfBmpProj.dstOffset.y) / halfBmpProj.dstSize.height.toFloat()) *
            halfBmpProj.srcSize.height
        assertEquals(27f / viewportW * 540f, halfMappedX, 0.01f)
        assertEquals(1893f / viewportH * 960f, halfMappedY, 0.01f)
        assertReticleStrictlyInsideLens(27f, 1893f, halfBmpProj)
    }

    private fun dispatchWindowInsets(
        view: View,
        statusTopDp: Float = 0f,
        navBottomDp: Float = 0f,
        cutoutLeftDp: Float = 0f,
        cutoutRightDp: Float = 0f,
    ) {
        val density = view.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (statusTopDp * density).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (navBottomDp * density).toInt()))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(
                    (cutoutLeftDp * density).toInt(),
                    0,
                    (cutoutRightDp * density).toInt(),
                    0,
                ),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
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
                            shellOverlayInsets = PaddingValues(start = 0.dp, top = 64.dp, end = 0.dp, bottom = 84.dp),
                        )
                    }
                }
            }

            val overlayBounds = composeRule.onNodeWithTag("world_hud_loupe_overlay").getUnclippedBoundsInRoot()
            assertEquals("Overlay must start at full-bleed left=0dp", 0f, overlayBounds.left.value, 1f)
            assertEquals("Overlay must start at full-bleed top=0dp", 0f, overlayBounds.top.value, 1f)
            assertEquals("Overlay must span full-bleed width", 400f, overlayBounds.right.value, 1f)
            assertEquals("Overlay must span full-bleed height", 800f, overlayBounds.bottom.value, 1f)

            val lensGroupBounds = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
            val lensCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()
            // Uncovered left edge uses safeAreaInsets (24dp) + 12dp edge margin = 36dp.
            assertEquals(
                "Lens group left must use uncovered safeAreaInsets without shell inset",
                36f,
                lensGroupBounds.left.value,
                1.5f,
            )
            // Covered top edge uses shellOverlayInsets (64dp) + 12dp edge margin = 76dp without double-counting 48dp safe top.
            assertEquals(
                "Lens circle top must use covered shellOverlayInsets without double-counting safeAreaInsets",
                76f,
                lensCircleBounds.top.value,
                1.5f,
            )
            composeRule.onNodeWithTag("world_hud_loupe_action_pill").assertIsDisplayed()
        } finally {
            snapshot.recycle()
        }
    }

    @Test
    fun hudPrecisionLoupeOverlayDeduplicatesCoveredRtlStartEdgeAndKeepsUncoveredSafeEdges() {
        val snapshot = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                            HudPrecisionLoupeOverlay(
                                snapshotBitmap = snapshot,
                                reticleX = 390f,
                                reticleY = 16f,
                                pinOnRelease = false,
                                onTogglePinOnRelease = {},
                                safeAreaInsets = WindowInsets(left = 18.dp, top = 28.dp, right = 32.dp, bottom = 24.dp),
                                shellOverlayInsets = PaddingValues(start = 96.dp, top = 0.dp, end = 0.dp, bottom = 0.dp),
                            )
                        }
                    }
                }
            }

            val lensGroupBounds = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
            val lensCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()
            // RTL start rail sits on the physical right edge (96dp). With AbsoluteAlignment.TopLeft
            // and absoluteOffset, the physical right edge of the lens group clamps to
            // 400 - 96 - 12 = 292dp without double-counting the 32dp right safe inset.
            assertEquals(
                "RTL covered start edge must clamp to shellOverlayInsets without double-counting right safe inset",
                292f,
                lensGroupBounds.right.value,
                1.5f,
            )
            // Uncovered top edge retains 28dp safe inset + 12dp margin = 40dp.
            assertEquals(
                "Uncovered top edge must retain safeAreaInsets clearance",
                28f + 12f,
                lensCircleBounds.top.value,
                1.5f,
            )
        } finally {
            snapshot.recycle()
        }
    }

    @Test
    fun hudPrecisionLoupeOverlayAvoidsDoubleCountingInOrbitalHudAndLiquidGlassShells() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val orbitalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }
        lateinit var hostView: View
        var useLiquidGlass by mutableStateOf(false)
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
            val activeLayout = if (useLiquidGlass) LayoutPacks.LIQUID_GLASS else orbitalLayout
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                val shellState = ShellChromeState(
                    title = "World",
                    subtitle = "Ahern (128, 128, 24)",
                    balance = "L$ 4,250",
                    isWide = false,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = activeLayout,
                )
                if (useLiquidGlass) {
                    LiquidGlassShell(state = shellState) {
                        measuredOverlayInsets = LocalShellOverlayInsets.current
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = 12f,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = shellState,
                    ) {
                        measuredOverlayInsets = LocalShellOverlayInsets.current
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = 12f,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val statusTopDp = 28f
        val navBottomDp = 24f
        val cutoutLeftDp = 14f
        val cutoutRightDp = 14f
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val orbitalLensGroup = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
        val orbitalLens = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()
        assertEquals(
            "Orbital HUD loupe top must match single overlay top inset + 12dp margin",
            measuredOverlayInsets.calculateTopPadding().value + 12f,
            orbitalLens.top.value,
            2f,
        )
        assertEquals(
            "Orbital HUD loupe left must clear uncovered left cutout + 12dp margin",
            cutoutLeftDp + 12f,
            orbitalLensGroup.left.value,
            2f,
        )

        composeRule.runOnUiThread {
            useLiquidGlass = true
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val liquidLensGroup = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
        val liquidLens = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()
        assertEquals(
            "Liquid Glass loupe top must match single overlay top inset + 12dp margin",
            measuredOverlayInsets.calculateTopPadding().value + 12f,
            liquidLens.top.value,
            2f,
        )
        assertEquals(
            "Liquid Glass loupe left must clear uncovered left cutout + 12dp margin",
            cutoutLeftDp + 12f,
            liquidLensGroup.left.value,
            2f,
        )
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
    fun resolveHudLoupeMaxLongEdgePxCapsByDeviceTierAndBatterySaver() {
        assertEquals(
            HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX,
            resolveHudLoupeMaxLongEdgePx(DeviceTier.CONSTRAINED, batterySaver = false),
        )
        assertEquals(
            HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX,
            resolveHudLoupeMaxLongEdgePx(DeviceTier.CONSTRAINED, batterySaver = true),
        )
        assertEquals(
            HUD_LOUPE_MAX_LONG_EDGE_STANDARD_PX,
            resolveHudLoupeMaxLongEdgePx(DeviceTier.STANDARD, batterySaver = false),
        )
        assertEquals(
            HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX,
            resolveHudLoupeMaxLongEdgePx(DeviceTier.STANDARD, batterySaver = true),
        )
        assertEquals(
            HUD_LOUPE_MAX_LONG_EDGE_STANDARD_PX,
            resolveHudLoupeMaxLongEdgePx(DeviceTier.HIGH_END, batterySaver = false),
        )
        assertEquals(
            HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX,
            resolveHudLoupeMaxLongEdgePx(DeviceTier.HIGH_END, batterySaver = true),
        )
    }

    @Test
    fun computeHudLoupeProjectionStaysAccurateOnDownscaledLoupeBitmaps() {
        val configs = listOf(
            Triple(1080f to 2400f, 288 to 640, 432f),
            Triple(1080f to 2400f, 486 to 1080, 432f),
            Triple(1440f to 3120f, 295 to 640, 576f),
        )
        for ((viewport, bitmap, lensSize) in configs) {
            val (viewportW, viewportH) = viewport
            val (bmpW, bmpH) = bitmap
            val lensRadius = lensSize * 0.5f
            val reticleRadiusPx = lensSize * (6f / 144f)
            val samplePoints = listOf(
                viewportW * 0.5f to viewportH * 0.5f,
                0f to 0f,
                viewportW to 0f,
                0f to viewportH,
                viewportW to viewportH,
                12f to 12f,
                (viewportW - 12f) to (viewportH - 12f),
                24f to viewportH * 0.5f,
                (viewportW - 24f) to viewportH * 0.5f,
                viewportW * 0.5f to 24f,
                viewportW * 0.5f to (viewportH - 24f),
            )
            for ((rx, ry) in samplePoints) {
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
                assertTrue(proj.srcOffset.x >= 0)
                assertTrue(proj.srcOffset.y >= 0)
                assertTrue(proj.srcSize.width >= 1)
                assertTrue(proj.srcSize.height >= 1)
                assertTrue(proj.srcOffset.x + proj.srcSize.width <= bmpW)
                assertTrue(proj.srcOffset.y + proj.srcSize.height <= bmpH)
                assertTrue(proj.dstSize.width >= 1)
                assertTrue(proj.dstSize.height >= 1)
                val expectedBmpX = (rx / viewportW).coerceIn(0f, 1f) * bmpW
                val expectedBmpY = (ry / viewportH).coerceIn(0f, 1f) * bmpH
                val projectedBmpX = proj.srcOffset.x +
                    ((proj.crosshairOffset.x - proj.dstOffset.x) / proj.dstSize.width.toFloat()) * proj.srcSize.width
                val projectedBmpY = proj.srcOffset.y +
                    ((proj.crosshairOffset.y - proj.dstOffset.y) / proj.dstSize.height.toFloat()) * proj.srcSize.height
                assertEquals("X aiming drift on ${bmpW}x$bmpH for ($rx, $ry)", expectedBmpX, projectedBmpX, 0.01f)
                assertEquals("Y aiming drift on ${bmpW}x$bmpH for ($rx, $ry)", expectedBmpY, projectedBmpY, 0.01f)
                val distFromCenter = hypot(
                    proj.crosshairOffset.x - lensRadius,
                    proj.crosshairOffset.y - lensRadius,
                )
                assertTrue(
                    "Crosshair + reticle must stay inside circular lens on ${bmpW}x$bmpH for ($rx, $ry)",
                    distFromCenter + reticleRadiusPx < lensRadius,
                )
            }
        }
    }

    @Test
    fun computeHudLoupeProjectionHandlesTinyBitmapsAndOutOfRangeReticleInputs() {
        val viewportW = 1080f
        val viewportH = 1920f
        val lensSize = 432f
        val lensRadius = lensSize * 0.5f
        val reticleRadiusPx = 18f
        val samplePoints = listOf(
            -50f to -50f,
            0f to 0f,
            540f to 960f,
            viewportW to viewportH,
            viewportW + 100f to viewportH + 100f,
        )
        for ((rx, ry) in samplePoints) {
            val proj = computeHudLoupeProjection(
                reticleX = rx,
                reticleY = ry,
                viewportWidthPx = viewportW,
                viewportHeightPx = viewportH,
                bitmapWidthPx = 1,
                bitmapHeightPx = 1,
                lensWidthPx = lensSize,
                lensHeightPx = lensSize,
            )
            assertEquals(0, proj.srcOffset.x)
            assertEquals(0, proj.srcOffset.y)
            assertEquals(1, proj.srcSize.width)
            assertEquals(1, proj.srcSize.height)
            assertTrue(proj.dstSize.width >= 1)
            assertTrue(proj.dstSize.height >= 1)
            val expectedBmpX = (rx / viewportW).coerceIn(0f, 1f)
            val expectedBmpY = (ry / viewportH).coerceIn(0f, 1f)
            val projectedBmpX = proj.srcOffset.x +
                ((proj.crosshairOffset.x - proj.dstOffset.x) / proj.dstSize.width.toFloat()) * proj.srcSize.width
            val projectedBmpY = proj.srcOffset.y +
                ((proj.crosshairOffset.y - proj.dstOffset.y) / proj.dstSize.height.toFloat()) * proj.srcSize.height
            assertEquals("1x1 X aiming drift for ($rx, $ry)", expectedBmpX, projectedBmpX, 0.01f)
            assertEquals("1x1 Y aiming drift for ($rx, $ry)", expectedBmpY, projectedBmpY, 0.01f)
            val distFromCenter = hypot(
                proj.crosshairOffset.x - lensRadius,
                proj.crosshairOffset.y - lensRadius,
            )
            assertTrue(
                "1x1 crosshair + reticle must stay strictly inside circular lens for ($rx, $ry)",
                distFromCenter + reticleRadiusPx < lensRadius,
            )
        }
    }

    @Test
    fun hudPrecisionLoupeOverlayContinuesRenderingCleanlyWhenBitmapRecycledOnTrim() {
        val snapshot = Bitmap.createBitmap(288, 640, Bitmap.Config.ARGB_8888)
        var activeBitmap by mutableStateOf<Bitmap?>(snapshot)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = activeBitmap,
                            reticleX = 200f,
                            reticleY = 400f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                        )
                    }
                }
            }

            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_loupe_circle").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_loupe_zoom_badge").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_loupe_action_pill").assertIsDisplayed()

            // Simulate trimMemory recycling the loupe bitmap mid-gesture.
            composeRule.runOnIdle {
                activeBitmap = null
                if (!snapshot.isRecycled) {
                    snapshot.recycle()
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_loupe_circle").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_loupe_zoom_badge").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_loupe_action_pill").assertIsDisplayed()
        } finally {
            if (!snapshot.isRecycled) {
                snapshot.recycle()
            }
        }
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

        // Tapping delete must open confirmation dialog without deleting yet.
        assertEquals(1, loupeToggled)
        assertEquals(1, recordToggled)
        assertEquals(listOf("m1"), triggered)
        assertTrue(deleted.isEmpty())
        val _ = composeRule.onNodeWithTag("world_hud_macro_delete_confirm")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_hud_macro_delete_cancel")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Canceling dismisses the dialog and preserves the macro.
        composeRule.onNodeWithTag("world_hud_macro_delete_cancel").performClick()
        composeRule.onNodeWithTag("world_hud_macro_delete_confirm").assertDoesNotExist()
        assertTrue(deleted.isEmpty())

        // Reopening and confirming deletes the macro once and closes the dialog.
        composeRule.onNodeWithTag("world_hud_panel_macro_delete_m1").performClick()
        composeRule.onNodeWithTag("world_hud_macro_delete_confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_macro_delete_confirm").performClick()
        composeRule.onNodeWithTag("world_hud_macro_delete_confirm").assertDoesNotExist()
        assertEquals(listOf("m1"), deleted)
        assertFalse(deleted.isEmpty())
    }

    @Test
    fun wornHudPanelClearsDeleteConfirmationWhenMacroRemovedExternally() {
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
        var macros by mutableStateOf(listOf(macro))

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
                    hudTapMacros = macros,
                    onDeleteMacro = { deleted += it },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_panel_macro_delete_m1").performClick()
        composeRule.onNodeWithTag("world_hud_macro_delete_confirm").assertIsDisplayed()

        // External state reset removes the macro; dialog must close without deleting.
        composeRule.runOnUiThread {
            macros = emptyList()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_macro_delete_confirm").assertDoesNotExist()
        assertTrue(deleted.isEmpty())

        // Re-adding a macro with the same ID must not reopen the stale dialog.
        composeRule.runOnUiThread {
            macros = listOf(macro)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_macro_delete_confirm").assertDoesNotExist()
    }

    @Test
    fun worldScreenClearsHudLoupeSessionOnBackgroundingAndMemoryTrim() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val fakeRenderer = object : FakeWorldRenderEngine() {
            override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null
            override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCancel: (() -> Unit)? = null
        }
        var isActive by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val selection = remember { fakeRenderer to RenderBackendStatus() }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                    isActive = isActive,
                )
            }
        }
        composeRule.waitForIdle()

        // Start a HUD loupe session and verify the overlay appears.
        composeRule.runOnUiThread {
            val started = fakeRenderer.onHudLoupeStart?.invoke(200f, 300f)
            assertEquals(true, started)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()

        // Unmapped trim level (0) must NOT dismiss the active loupe.
        composeRule.runOnUiThread {
            app.onTrimMemory(0)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()

        // Mapped trim level (TRIM_MEMORY_UI_HIDDEN) clears the loupe session.
        composeRule.runOnUiThread {
            app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()

        // Re-open the loupe and verify onLowMemory() also clears it.
        composeRule.runOnUiThread {
            val started = fakeRenderer.onHudLoupeStart?.invoke(220f, 320f)
            assertEquals(true, started)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()

        composeRule.runOnUiThread {
            app.onLowMemory()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()

        // Re-open the loupe and verify backgrounding (isActive = false -> isWorldResumed = false) clears it.
        composeRule.runOnUiThread {
            val started = fakeRenderer.onHudLoupeStart?.invoke(240f, 340f)
            assertEquals(true, started)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()

        composeRule.runOnUiThread {
            isActive = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
    }

    @Test
    fun worldScreenClearsAndBlocksHudLoupeSessionInZenMode() {
        RuntimeEnvironment.setQualifiers("w800dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val macrosField = host.javaClass.getDeclaredField("_hudTapMacros").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val macrosFlow = macrosField.get(host) as MutableStateFlow<List<HudTapMacro>>
        val originalMacros = macrosFlow.value
        val originalMacroStripVisible = host.hudMacroStripVisible.value
        var cancelTouchGestureCalls = 0
        val fakeRenderer = object : FakeWorldRenderEngine() {
            override var hudLoupeModeEnabled: Boolean = false
            override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null
            override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCancel: (() -> Unit)? = null

            override fun cancelActiveTouchGestures() {
                cancelTouchGestureCalls++
            }
        }
        var zenMode by mutableStateOf(false)
        val sampleMacro = HudTapMacro(
            id = "zen-loupe-m1",
            label = "AO Sit",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "AO HUD",
        )

        try {
            macrosFlow.value = listOf(sampleMacro)
            host.setHudMacroStripVisible(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { fakeRenderer to RenderBackendStatus() }
                    WorldScreenHudTestHost(
                        host = host,
                        selection = selection,
                        isActive = true,
                        zenMode = zenMode,
                    )
                }
            }
            composeRule.waitForIdle()

            // Enable macro record mode so renderer.hudLoupeModeEnabled is active before entering zen mode.
            composeRule.onNodeWithTag("world_hud_macro_strip_add").performClick()
            composeRule.waitForIdle()
            assertTrue(
                "renderer.hudLoupeModeEnabled must be true when macro record mode is enabled",
                fakeRenderer.hudLoupeModeEnabled,
            )

            // Start an active precision loupe session.
            composeRule.runOnUiThread {
                assertEquals(true, fakeRenderer.onHudLoupeStart?.invoke(200f, 300f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
            assertTrue("Active loupe must mark overlayOpen true", host.worldInput.overlayOpen)

            // Entering zen mode must hide and clear the loupe, cancel touch gestures, and disable loupe mode.
            val cancelsBeforeZen = cancelTouchGestureCalls
            composeRule.runOnUiThread {
                zenMode = true
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
            assertFalse("Clearing loupe in zen mode must clear overlayOpen", host.worldInput.overlayOpen)
            assertFalse(
                "renderer.hudLoupeModeEnabled must be disabled in zen mode",
                fakeRenderer.hudLoupeModeEnabled,
            )
            assertTrue(
                "Entering zen mode must cancel active touch gestures",
                cancelTouchGestureCalls > cancelsBeforeZen,
            )

            // New loupe activations must be rejected while zen mode is active.
            composeRule.runOnUiThread {
                assertEquals(false, fakeRenderer.onHudLoupeStart?.invoke(220f, 320f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
            assertFalse("Rejected loupe start in zen mode must keep overlayOpen false", host.worldInput.overlayOpen)

            // Exiting zen mode must not restore the cleared session, while restoring the loupe mode toggle.
            composeRule.runOnUiThread {
                zenMode = false
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
            assertTrue(
                "renderer.hudLoupeModeEnabled must resume after exiting zen mode",
                fakeRenderer.hudLoupeModeEnabled,
            )
            composeRule.runOnUiThread {
                assertEquals(true, fakeRenderer.onHudLoupeStart?.invoke(240f, 340f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
        } finally {
            macrosFlow.value = originalMacros
            host.setHudMacroStripVisible(originalMacroStripVisible)
            host.worldInput.overlayOpen = false
        }
    }

    @Test
    fun worldScreenClearsAndBlocksHudLoupeSessionInHud2dEditLayoutMode() {
        RuntimeEnvironment.setQualifiers("w800dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val macrosField = host.javaClass.getDeclaredField("_hudTapMacros").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val macrosFlow = macrosField.get(host) as MutableStateFlow<List<HudTapMacro>>
        val originalMacros = macrosFlow.value
        val originalMacroStripVisible = host.hudMacroStripVisible.value
        val fakeRenderer = object : FakeWorldRenderEngine() {
            override var hudLoupeModeEnabled: Boolean = false
            override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null
            override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCancel: (() -> Unit)? = null
        }
        var hud2dEditActive = false
        val sampleMacro = HudTapMacro(
            id = "edit-loupe-m1",
            label = "AO Sit",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "AO HUD",
        )

        try {
            macrosFlow.value = listOf(sampleMacro)
            host.setHudMacroStripVisible(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { fakeRenderer to RenderBackendStatus() }
                    WorldScreenHudTestHost(
                        host = host,
                        selection = selection,
                        isActive = true,
                        onHud2dEditLayoutModeChanged = { hud2dEditActive = it },
                    )
                }
            }
            composeRule.waitForIdle()

            // Enable macro record mode so renderer.hudLoupeModeEnabled is active before entering layout edit mode.
            composeRule.onNodeWithTag("world_hud_macro_strip_add").performClick()
            composeRule.waitForIdle()
            assertTrue(
                "renderer.hudLoupeModeEnabled must be true when macro record mode is enabled",
                fakeRenderer.hudLoupeModeEnabled,
            )

            // Start an active precision loupe session.
            composeRule.runOnUiThread {
                assertEquals(true, fakeRenderer.onHudLoupeStart?.invoke(200f, 300f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()

            // Entering 2D HUD layout editing mode must hide and clear the loupe and disable loupe mode.
            composeRule.runOnUiThread {
                host.requestHud2dEditLayoutMode()
            }
            composeRule.waitForIdle()
            assertTrue("2D HUD layout edit mode must be active", hud2dEditActive)
            composeRule.onNodeWithTag("world_hud_2d_edit_bar").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
            assertFalse(
                "renderer.hudLoupeModeEnabled must be disabled in 2D HUD layout edit mode",
                fakeRenderer.hudLoupeModeEnabled,
            )

            // New loupe activations must be rejected while 2D HUD layout edit mode is active.
            composeRule.runOnUiThread {
                assertEquals(false, fakeRenderer.onHudLoupeStart?.invoke(220f, 320f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()

            // Exiting layout edit mode must keep the cleared session dismissed while restoring loupe mode.
            composeRule.onNodeWithTag("world_hud_2d_edit_done").performClick()
            composeRule.waitForIdle()
            assertFalse("2D HUD layout edit mode must exit after clicking Done", hud2dEditActive)
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
            assertTrue(
                "renderer.hudLoupeModeEnabled must resume after exiting 2D HUD layout edit mode",
                fakeRenderer.hudLoupeModeEnabled,
            )
            composeRule.runOnUiThread {
                assertEquals(true, fakeRenderer.onHudLoupeStart?.invoke(240f, 340f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
        } finally {
            macrosFlow.value = originalMacros
            host.pendingHud2dEditLayoutRequest.value = null
            host.setHudMacroStripVisible(originalMacroStripVisible)
            host.worldInput.overlayOpen = false
        }
    }

    @Test
    fun hudLoupeOverlaySuppressesWorldInputWithoutCancellingActiveDragLifecycle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val fakeRenderer = object : FakeWorldRenderEngine() {
            override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null
            override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCancel: (() -> Unit)? = null
        }
        val movementKeyCodes = listOf(
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_E,
            KeyEvent.KEYCODE_C,
            KeyEvent.KEYCODE_F,
            KeyEvent.KEYCODE_M,
            KeyEvent.KEYCODE_SPACE,
        )

        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false
        assertFalse(host.worldInput.textInputFocused)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { fakeRenderer to RenderBackendStatus() }
                    WorldScreenHudTestHost(
                        host = host,
                        selection = selection,
                        isActive = true,
                    )
                }
            }
            composeRule.waitForIdle()
            assertFalse("overlayOpen should start false", host.worldInput.overlayOpen)

            // Starting the precision loupe must mark anyOverlayOpen -> worldInput.overlayOpen = true.
            composeRule.runOnUiThread {
                assertEquals(true, fakeRenderer.onHudLoupeStart?.invoke(200f, 300f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
            assertTrue("Opening HUD loupe must suppress world input via overlayOpen", host.worldInput.overlayOpen)
            assertFalse(
                "resolveViewportHoldsFocus must return false in theater cockpit when hudLoupeActive",
                resolveViewportHoldsFocus(
                    theaterCockpitActive = true,
                    theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                    composeHudFocused = false,
                    surfaceHasViewFocus = true,
                    anyOverlayOpen = host.worldInput.overlayOpen,
                    textInputFocused = host.worldInput.textInputFocused,
                    imeVisible = false,
                ),
            )
            assertFalse(
                "PointerCapturePolicy must disable capture while hudLoupeActive",
                PointerCapturePolicy.shouldCapture(
                    isMouselook = true,
                    worldActive = true,
                    windowHasFocus = true,
                    overlayOpen = host.worldInput.overlayOpen,
                    textInputFocused = host.worldInput.textInputFocused,
                    isInPip = false,
                ),
            )

            for (keyCode in movementKeyCodes) {
                assertFalse(
                    "Key $keyCode must be suppressed while HUD loupe is active",
                    host.worldInput.dispatchKeyDirect(keyCode, down = true),
                )
            }
            assertFalse(
                "Gamepad motion must be suppressed while HUD loupe is active",
                host.worldInput.dispatchMotionDirect(rawLeftY = -1f, rawRightX = 1f),
            )
            assertFalse(
                "Mouse scroll must be suppressed while HUD loupe is active",
                host.worldInput.dispatchMouseScrollDirect(1f),
            )
            assertEquals(0f, host.worldInput.axes.value.moveForward, 0.0001f)
            assertEquals(0f, host.worldInput.axes.value.moveStrafe, 0.0001f)

            // Continuous drag updates must not be cancelled by overlay suppression.
            composeRule.runOnUiThread {
                fakeRenderer.onHudLoupeMove?.invoke(240f, 340f)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
            assertTrue("overlayOpen must remain true while dragging the HUD loupe", host.worldInput.overlayOpen)

            // Releasing the loupe restores world input routing.
            composeRule.runOnUiThread {
                fakeRenderer.onHudLoupeCommit?.invoke(240f, 340f)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
            assertFalse("overlayOpen must clear after HUD loupe commit", host.worldInput.overlayOpen)
        } finally {
            host.worldInput.clearHeld()
            host.worldInput.overlayOpen = false
        }
    }

    @Test
    fun hudMacroPinDialogGatesOverlayOpenAndTextInputFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val draftHit = HudPickHit(
            hudRootId = 100L,
            point = AttachmentPoint(id = AttachmentPoint.HUD_CENTER, name = "Center", isHud = true),
            pick = HudPick(
                localId = 101L,
                faceIndex = 0,
                position = Vec3.ZERO,
                uv = Vec3(0.5f, 0.5f, 0f),
                st = Vec3(0.5f, 0.5f, 0f),
                depth = 0.1f,
            ),
            position = Vec3.ZERO,
        )
        val fakeRenderer = object : FakeWorldRenderEngine() {
            override var onHudLoupeStart: ((xPx: Float, yPx: Float) -> Boolean)? = null
            override var onHudLoupeMove: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCommit: ((xPx: Float, yPx: Float) -> Unit)? = null
            override var onHudLoupeCancel: (() -> Unit)? = null

            override fun commitHudLoupeTap(
                xPx: Float,
                yPx: Float,
            ): HudPickHit = draftHit
        }
        val movementKeyCodes = listOf(
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_E,
            KeyEvent.KEYCODE_C,
            KeyEvent.KEYCODE_F,
            KeyEvent.KEYCODE_M,
            KeyEvent.KEYCODE_SPACE,
        )

        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false
        assertFalse(host.worldInput.textInputFocused)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { fakeRenderer to RenderBackendStatus() }
                    WorldScreenHudTestHost(
                        host = host,
                        selection = selection,
                        isActive = true,
                    )
                }
            }
            composeRule.waitForIdle()

            // Start loupe, enable pin-on-release, and commit to open HudTapMacroNameDialog.
            composeRule.runOnUiThread {
                assertEquals(true, fakeRenderer.onHudLoupeStart?.invoke(200f, 300f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_loupe_pin_macro_btn").performClick()
            composeRule.runOnUiThread {
                fakeRenderer.onHudLoupeCommit?.invoke(200f, 300f)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("world_hud_loupe_overlay").assertDoesNotExist()
            composeRule.onNodeWithTag("world_hud_macro_name_input").assertIsDisplayed()
            assertTrue(
                "pendingMacroDraftHit != null must keep worldInput.overlayOpen true",
                host.worldInput.overlayOpen,
            )

            // Focus and type movement letters into the macro name field.
            composeRule.onNodeWithTag("world_hud_macro_name_input").performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Focusing world_hud_macro_name_input must set worldInput.textInputFocused",
                host.worldInput.textInputFocused,
            )
            for (keyCode in movementKeyCodes) {
                assertFalse(
                    "Key $keyCode must not trigger avatar movement while naming a HUD macro",
                    host.worldInput.dispatchKeyDirect(keyCode, down = true),
                )
            }
            assertFalse(
                "Gamepad motion must not leak while HudTapMacroNameDialog is open",
                host.worldInput.dispatchMotionDirect(rawLeftY = -1f, rawRightX = 1f),
            )
            assertFalse(
                "Mouse scroll must not leak while HudTapMacroNameDialog is open",
                host.worldInput.dispatchMouseScrollDirect(1f),
            )
            composeRule.onNodeWithTag("world_hud_macro_name_input").performTextInput("wasdecfm ")
            composeRule.onNodeWithTag("world_hud_macro_name_input").assertTextContains("wasdecfm ")
            assertEquals(0f, host.worldInput.axes.value.moveForward, 0.0001f)

            // Dismissing the dialog must restore overlayOpen and textInputFocused.
            composeRule.onNodeWithTag("world_hud_macro_name_cancel").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_hud_macro_name_input").assertDoesNotExist()
            assertFalse("overlayOpen must clear when macro dialog closes", host.worldInput.overlayOpen)
            assertFalse("textInputFocused must clear when macro dialog closes", host.worldInput.textInputFocused)
        } finally {
            host.worldInput.clearHeld()
            host.worldInput.overlayOpen = false
        }
    }

    @Test
    fun wornHudPanelRenameMacroDialogSuppressesHardwareWorldKeysWhileFocused() {
        val worldInput = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
            viewportFocused = true
        }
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
        val movementKeyCodes = listOf(
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_E,
            KeyEvent.KEYCODE_C,
            KeyEvent.KEYCODE_F,
            KeyEvent.KEYCODE_M,
            KeyEvent.KEYCODE_SPACE,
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
                    hudTapMacros = listOf(macro),
                    macroNameFieldModifier = Modifier.worldTextInputFocus(worldInput),
                )
            }
        }

        // Open rename dialog from WornHudPanel and focus the text field.
        composeRule.onNodeWithTag("world_hud_panel_macro_rename_m1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_macro_name_input").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_macro_name_input").performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Focusing rename macro input must set worldInput.textInputFocused",
            worldInput.textInputFocused,
        )
        for (keyCode in movementKeyCodes) {
            assertFalse(
                "Key $keyCode must be suppressed while renaming a macro in WornHudPanel",
                worldInput.dispatchKeyDirect(keyCode, down = true),
            )
        }
        composeRule.onNodeWithTag("world_hud_macro_name_input").performTextInput(" W")
        composeRule.onNodeWithTag("world_hud_macro_name_input").assertTextContains("W", substring = true)

        // Closing the rename dialog must release textInputFocused and restore keyboard routing.
        composeRule.onNodeWithTag("world_hud_macro_name_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_macro_name_input").assertDoesNotExist()
        assertFalse("Closing rename dialog must clear worldInput.textInputFocused", worldInput.textInputFocused)
        assertTrue(
            "World keyboard routing must resume after rename dialog closes",
            worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true),
        )
        worldInput.clearHeld()
    }

    @Test
    fun seatedStandButtonAndMacroStripDoNotOverlapAtDefaultAndMaxScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val isSeatedField = host.session.javaClass.getDeclaredField("_isSeated").apply { isAccessible = true }
        val macrosField = host.javaClass.getDeclaredField("_hudTapMacros").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val isSeatedFlow = isSeatedField.get(host.session) as MutableStateFlow<Boolean>

        @Suppress("UNCHECKED_CAST")
        val macrosFlow = macrosField.get(host) as MutableStateFlow<List<HudTapMacro>>
        val originalSeated = isSeatedFlow.value
        val originalMacros = macrosFlow.value
        val originalMacroStripVisible = host.hudMacroStripVisible.value
        val originalLayout = host.hudOverlayLayoutSettings.value
        val testMacros = listOf(
            HudTapMacro(
                id = "m-sit",
                label = "AO Sit",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "AO HUD",
            ),
            HudTapMacro(
                id = "m-smile",
                label = "Smile",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "Face HUD",
            ),
        )

        try {
            isSeatedFlow.value = true
            macrosFlow.value = testMacros
            host.setHudMacroStripVisible(true)
            host.hudOverlayLayoutSettings.value = originalLayout.copy(
                macroStripScale = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                    Box(modifier = Modifier.size(width = 800.dp, height = 600.dp)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                            isActive = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // At 1.0x scale, both Stand button and macro strip are displayed and non-overlapping.
            val stand1x = composeRule.onNodeWithTag("world_stand_up_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val strip1x = composeRule.onNodeWithTag("world_hud_macro_strip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "At 1.0x scale, macro strip bottom (${strip1x.bottom}) must stay above stand button top (${stand1x.top})",
                strip1x.bottom <= stand1x.top + 0.5.dp,
            )

            // Scale macro strip to 1.40x and verify both remain displayed and non-overlapping.
            composeRule.runOnUiThread {
                host.hudOverlayLayoutSettings.value = originalLayout.copy(
                    macroStripScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                )
            }
            composeRule.waitForIdle()

            val stand14x = composeRule.onNodeWithTag("world_stand_up_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val strip14x = composeRule.onNodeWithTag("world_hud_macro_strip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "At 1.40x scale, macro strip bottom (${strip14x.bottom}) must stay above stand button top (${stand14x.top})",
                strip14x.bottom <= stand14x.top + 0.5.dp,
            )
            assertTrue(
                "At 1.40x scale, macro strip height (${strip14x.height}) must grow beyond 1.0x height (${strip1x.height})",
                strip14x.height > strip1x.height,
            )
        } finally {
            isSeatedFlow.value = originalSeated
            macrosFlow.value = originalMacros
            host.setHudMacroStripVisible(originalMacroStripVisible)
            host.hudOverlayLayoutSettings.value = originalLayout
        }
    }

    @Test
    fun quickTouchBannerSuppressesHudMacroStripWhileActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val macrosField = host.javaClass.getDeclaredField("_hudTapMacros").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val macrosFlow = macrosField.get(host) as MutableStateFlow<List<HudTapMacro>>
        val originalMacros = macrosFlow.value
        val originalMacroStripVisible = host.hudMacroStripVisible.value
        val fakeRenderer = FakeWorldRenderEngine()
        val testMacros = listOf(
            HudTapMacro(
                id = "m-ao",
                label = "AO Sit",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "AO HUD",
            ),
        )

        try {
            macrosFlow.value = testMacros
            host.setHudMacroStripVisible(true)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val selection = remember { fakeRenderer to RenderBackendStatus() }
                    Box(modifier = Modifier.size(width = 800.dp, height = 600.dp)) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = selection,
                            isActive = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Initially, macro strip is visible and quick-touch banner is absent.
            val _ = composeRule.onNodeWithTag("world_hud_macro_strip").assertIsDisplayed()
            composeRule.onNodeWithTag("world_quick_touch_banner").assertDoesNotExist()

            // Triggering a quick-touch pick displays WorldQuickTouchBanner and suppresses the macro strip.
            val pickId = UUID.randomUUID()
            val pickHit = PickHit(
                obj = SimObject(
                    localId = 4242L,
                    fullId = pickId,
                    clickAction = ClickAction.TOUCH,
                ),
                distance = 2f,
                worldPoint = Vec3(128f, 128f, 25f),
                localPoint = Vec3.ZERO,
                faceIndex = 0,
                uv = Vec3(0.5f, 0.5f, 0f),
                isAvatar = false,
                fullId = pickId,
            )
            composeRule.runOnUiThread {
                fakeRenderer.onWorldPick?.invoke(pickHit)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_quick_touch_banner").assertIsDisplayed()
            composeRule.onNodeWithTag("world_hud_macro_strip").assertDoesNotExist()
        } finally {
            macrosFlow.value = originalMacros
            host.setHudMacroStripVisible(originalMacroStripVisible)
        }
    }

    @Test
    fun hudMacroStripScalesHintChipTextAndTouchTargetsAt075x100xAnd140x() {
        var currentScale by mutableFloatStateOf(0.75f)
        var macros by mutableStateOf<List<HudTapMacro>>(emptyList())
        val sampleMacro = HudTapMacro(
            id = "scale-m1",
            label = "AO Sit",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "AO HUD",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HudMacroStripOverlay(
                    macros = macros,
                    canShowHuds = true,
                    recordModeEnabled = false,
                    onTriggerMacro = {},
                    onToggleRecordMode = {},
                    onCollapse = {},
                    scale = currentScale,
                )
            }
        }

        fun readFontSize(tag: String): Float {
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            return results.first().layoutInput.style.fontSize.value
        }

        // Empty hint text scaling at 0.75x, 1.0x, 1.40x
        composeRule.waitForIdle()
        val hint075 = readFontSize("world_hud_macro_strip_hint")
        val add075 = composeRule.onNodeWithTag("world_hud_macro_strip_add").getUnclippedBoundsInRoot()
        assertTrue("0.75x add button must preserve 48dp floor", add075.height >= 48.dp)

        currentScale = 1.0f
        composeRule.waitForIdle()
        val hint100 = readFontSize("world_hud_macro_strip_hint")

        currentScale = 1.40f
        composeRule.waitForIdle()
        val hint140 = readFontSize("world_hud_macro_strip_hint")
        val add140 = composeRule.onNodeWithTag("world_hud_macro_strip_add").getUnclippedBoundsInRoot()
        assertTrue("1.40x add button (${add140.height}) must scale above 66dp", add140.height >= 66.dp)
        assertTrue("Hint text must scale from 0.75x ($hint075) to 1.0x ($hint100)", hint075 < hint100)
        assertTrue("Hint text must scale from 1.0x ($hint100) to 1.40x ($hint140)", hint100 < hint140)

        // Populated macro chip text scaling at 0.75x, 1.0x, 1.40x
        macros = listOf(sampleMacro)
        currentScale = 0.75f
        composeRule.waitForIdle()
        val chip075 = readFontSize("world_hud_macro_chip_scale-m1")

        currentScale = 1.0f
        composeRule.waitForIdle()
        val chip100 = readFontSize("world_hud_macro_chip_scale-m1")

        currentScale = 1.40f
        composeRule.waitForIdle()
        val chip140 = readFontSize("world_hud_macro_chip_scale-m1")

        assertTrue("Macro chip text must scale from 0.75x ($chip075) to 1.0x ($chip100)", chip075 < chip100)
        assertTrue("Macro chip text must scale from 1.0x ($chip100) to 1.40x ($chip140)", chip100 < chip140)
    }
}

package app.linkpoint.viewer.ui

import android.graphics.Region
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedTelemetryCard
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose and token-resolution tests verifying that the four 3D World HUD
 * overlays (`ViewportHoverTooltipOverlay`, `ProjectedWorldLabelOverlay`, `World3dHudSafeRectGuide`,
 * and `minimap_resident_callout` in `WorldMinimapOverlay`) adapt to active `LocalLinkpointLayout`
 * and `LocalLinkpointLook` tokens across `LayoutPacks.CYBERPUNK`, `LayoutPacks.METRO`, and
 * `LayoutPacks.POLISHED`.
 */
@RunWith(RobolectricTestRunner::class)
class WorldHudCyberpunkOverlaysComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun viewportHoverTooltipStyleAdaptsToCyberpunkMetroAndPolishedPacks() {
        val palette = Palettes.byKey("vaporwave")

        val cyberScheme = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val cyberExtra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
        val cyberLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberScheme, cyberExtra)
        val cyberStyle = resolveViewportHoverTooltipFrameStyle(LayoutPacks.CYBERPUNK, cyberLook, cyberScheme)
        assertEquals(HudOverlayCornerStyle.CHAMFER, cyberStyle.cornerStyle)
        assertEquals(cyberLook.panelSurface, cyberStyle.fillColor)
        assertNotNull(cyberLook.panelBorder)
        assertEquals((cyberLook.panelBorder?.brush as? SolidColor)?.value, cyberStyle.borderColor)
        assertEquals(cyberLook.panelBorder?.width, cyberStyle.borderWidthDp)
        assertEquals(4.dp, cyberStyle.cornerSizeDp)

        val metroScheme = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
        val metroExtra = buildLinkpointExtraColors(palette, LayoutPacks.METRO)
        val metroLook = LookResolver.resolve(LayoutPacks.METRO, metroScheme, metroExtra)
        val metroStyle = resolveViewportHoverTooltipFrameStyle(LayoutPacks.METRO, metroLook, metroScheme)
        assertEquals(HudOverlayCornerStyle.SHARP, metroStyle.cornerStyle)
        assertEquals(0.dp, metroStyle.cornerSizeDp)

        val polishedScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val polishedLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedScheme, polishedExtra)
        val polishedStyle = resolveViewportHoverTooltipFrameStyle(LayoutPacks.POLISHED, polishedLook, polishedScheme)
        assertEquals(HudOverlayCornerStyle.ROUNDED, polishedStyle.cornerStyle)
        assertEquals(8.dp, polishedStyle.cornerSizeDp)

        val win95Scheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val win95Look = LookResolver.resolve(LayoutPacks.WIN95, win95Scheme, win95Extra)
        val win95Style = resolveViewportHoverTooltipFrameStyle(LayoutPacks.WIN95, win95Look, win95Scheme)
        assertEquals(HudOverlayCornerStyle.SHARP, win95Style.cornerStyle)
        assertEquals(0.dp, win95Style.cornerSizeDp)
        assertEquals(1f, win95Style.fillColor.alpha, 0.001f)
        assertEquals(win95Look.cardSurface.copy(alpha = 1f), win95Style.fillColor)
        assertEquals(win95Look.controlBorder, win95Style.borderColor)
        assertEquals(win95Look.controlBorderWidth, win95Style.borderWidthDp)
        assertEquals(win95Look.cardContentColor, win95Style.textColor)
        assertTrue(
            "WIN95 hover tooltip text contrast must meet WCAG AA",
            ColorContrast.contrastRatio(win95Style.textColor, win95Style.fillColor) >= ColorContrast.WCAG_AA_TEXT,
        )

        val skeuoScheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
        val skeuoLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, skeuoScheme, skeuoExtra)
        val skeuoStyle = resolveViewportHoverTooltipFrameStyle(LayoutPacks.SKEUOMORPH, skeuoLook, skeuoScheme)
        assertEquals(HudOverlayCornerStyle.ROUNDED, skeuoStyle.cornerStyle)
        assertEquals(8.dp, skeuoStyle.cornerSizeDp)
        assertEquals(1f, skeuoStyle.fillColor.alpha, 0.001f)
        assertEquals(skeuoLook.controlBorder, skeuoStyle.borderColor)
        assertEquals(skeuoLook.controlBorderWidth, skeuoStyle.borderWidthDp)
        assertEquals(skeuoLook.cardContentColor, skeuoStyle.textColor)

        val m3Scheme = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3Scheme, m3Extra)
        val m3Style = resolveViewportHoverTooltipFrameStyle(LayoutPacks.M3_EXPRESSIVE, m3Look, m3Scheme)
        assertEquals(HudOverlayCornerStyle.ROUNDED, m3Style.cornerStyle)
        assertEquals(m3Scheme.hudOverlaySurface(m3Look), m3Style.fillColor)
        assertEquals(m3Scheme.surfaceContainerHigh.copy(alpha = 1f), m3Style.fillColor.copy(alpha = 1f))
        assertEquals(Color.Transparent, m3Style.borderColor)
        assertEquals(0.dp, m3Style.borderWidthDp)
        assertEquals(m3Scheme.onSurface, m3Style.textColor)
    }

    @Test
    fun projectedWorldLabelStyleAdaptsToPacksAndPreservesWcagAaTextContrastUnderCyberpunk() {
        val palette = Palettes.byKey("vaporwave")

        val cyberScheme = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val cyberExtra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
        val cyberLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberScheme, cyberExtra)
        val cyberStyle = resolveProjectedWorldLabelFrameStyle(
            layout = LayoutPacks.CYBERPUNK,
            look = cyberLook,
            colorScheme = cyberScheme,
            extraColors = cyberExtra,
        )
        assertEquals(HudOverlayCornerStyle.CHAMFER, cyberStyle.cornerStyle)
        assertEquals((cyberLook.panelBorder?.brush as? SolidColor)?.value, cyberStyle.borderColor)
        assertEquals(cyberLook.panelBorder?.width, cyberStyle.borderWidthDp)
        assertEquals(4.dp, cyberStyle.chamferCutDp)

        val metroScheme = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
        val metroExtra = buildLinkpointExtraColors(palette, LayoutPacks.METRO)
        val metroLook = LookResolver.resolve(LayoutPacks.METRO, metroScheme, metroExtra)
        val metroStyle = resolveProjectedWorldLabelFrameStyle(
            layout = LayoutPacks.METRO,
            look = metroLook,
            colorScheme = metroScheme,
            extraColors = metroExtra,
        )
        assertEquals(HudOverlayCornerStyle.SHARP, metroStyle.cornerStyle)

        val polishedScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val polishedLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedScheme, polishedExtra)
        val polishedStyle = resolveProjectedWorldLabelFrameStyle(
            layout = LayoutPacks.POLISHED,
            look = polishedLook,
            colorScheme = polishedScheme,
            extraColors = polishedExtra,
        )
        assertEquals(HudOverlayCornerStyle.ROUNDED, polishedStyle.cornerStyle)

        // Verify WCAG AA (>= 4.5:1) nameplate and hover text contrast under CYBERPUNK across all 64 palettes.
        for (p in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(p, LayoutPacks.CYBERPUNK)
            val extra = buildLinkpointExtraColors(p, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra)
            val style = resolveProjectedWorldLabelFrameStyle(LayoutPacks.CYBERPUNK, look, cs, extra)
            val resolvedNameplate = resolveNameplateTextColor(cs.onSurface, style.nameplateFill)
            val resolvedHover = resolveHoverTextColor(0xFF808080.toInt(), style.hoverFill)
            for (backdrop in listOf(Color.Black, Color.White)) {
                val npBg = compositeOver(style.nameplateFill, backdrop)
                val npRatio = ColorContrast.contrastRatio(resolvedNameplate, npBg)
                assertTrue(
                    "${p.key}: Cyberpunk nameplate text contrast $npRatio < 4.5",
                    npRatio >= ColorContrast.WCAG_AA_TEXT,
                )
                val hvBg = compositeOver(style.hoverFill, backdrop)
                val hvRatio = ColorContrast.contrastRatio(resolvedHover, hvBg)
                assertTrue(
                    "${p.key}: Cyberpunk hover text contrast $hvRatio < 4.5",
                    hvRatio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun safeRectGuideGeometryAdaptsToCyberpunkMetroAndPolishedPacks() {
        val cyberGeometry = resolveSafeRectGuideGeometry(LayoutPacks.CYBERPUNK)
        assertEquals(HudOverlayCornerStyle.CHAMFER, cyberGeometry.cornerStyle)
        assertEquals(8.dp, cyberGeometry.cornerSizeDp)

        val metroGeometry = resolveSafeRectGuideGeometry(LayoutPacks.METRO)
        assertEquals(HudOverlayCornerStyle.SHARP, metroGeometry.cornerStyle)
        assertEquals(0.dp, metroGeometry.cornerSizeDp)

        val polishedGeometry = resolveSafeRectGuideGeometry(LayoutPacks.POLISHED)
        assertEquals(HudOverlayCornerStyle.ROUNDED, polishedGeometry.cornerStyle)
        assertEquals(12.dp, polishedGeometry.cornerSizeDp)
    }

    @Test
    fun minimapResidentCalloutUsesPanelBorderWithWcagAaChromeContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra)
            val chrome = resolveMinimapResidentCalloutChrome(LayoutPacks.CYBERPUNK, look, cs)

            assertEquals("${palette.key}: callout must use look.panelSurface under CYBERPUNK", look.panelSurface, chrome.containerColor)
            assertEquals("${palette.key}: callout must use look.panelBorder under CYBERPUNK", look.panelBorder, chrome.border)
            val borderColor = (chrome.border?.brush as? SolidColor)?.value
            assertNotNull("${palette.key}: panelBorder must be a SolidColor", borderColor)
            val opaqueSurface = chrome.containerColor.copy(alpha = 1f)
            val contrast = ColorContrast.contrastRatio(borderColor!!, opaqueSurface)
            assertTrue(
                "${palette.key}: CYBERPUNK minimap callout border contrast $contrast < 3.0",
                contrast >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        // Verify fallback when panelBorder is null (e.g. LayoutPacks.LCARS / CardStyle.CAP).
        val palette = Palettes.ALL.first()
        val lcarsCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val lcarsExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS)
        val lcarsLook = LookResolver.resolve(LayoutPacks.LCARS, lcarsCs, lcarsExtra)
        val lcarsChrome = resolveMinimapResidentCalloutChrome(LayoutPacks.LCARS, lcarsLook, lcarsCs)
        assertEquals(lcarsLook.borderStroke(color = lcarsCs.hudOverlayBorderColor(lcarsLook, minAlpha = 0.65f)), lcarsChrome.border)

        // Verify CardStyle.TONAL (M3_EXPRESSIVE) omits the callout border and uses surfaceContainerHigh.
        val m3Cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3Cs, m3Extra)
        val m3Chrome = resolveMinimapResidentCalloutChrome(LayoutPacks.M3_EXPRESSIVE, m3Look, m3Cs)
        assertEquals(m3Cs.hudOverlaySurface(m3Look), m3Chrome.containerColor)
        assertEquals(m3Cs.surfaceContainerHigh.copy(alpha = 1f), m3Chrome.containerColor.copy(alpha = 1f))
        assertNull("M3_EXPRESSIVE minimap callout must omit border under CardStyle.TONAL", m3Chrome.border)
    }

    @Test
    fun buildChamferedRectPathReusesPathAndClampsBounds() {
        val path = Path()
        buildChamferedRectPath(
            path = path,
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertFalse(path.isEmpty)
        val bounds = path.getBounds()
        assertEquals(10f, bounds.left, 0.5f)
        assertEquals(20f, bounds.top, 0.5f)
        assertEquals(130f, bounds.right, 0.5f)
        assertEquals(60f, bounds.bottom, 0.5f)

        // Verify actual corner containment on the rendered Path: all 4 corners cut in SYMMETRIC_FOUR_CORNER.
        val clip = Region(0, 0, 200, 200)
        val symmetricRegion = Region().apply {
            assertTrue(setPath(path.asAndroidPath(), clip))
        }
        assertFalse("SYMMETRIC_FOUR_CORNER top-left corner must be cut", symmetricRegion.contains(11, 21))
        assertFalse("SYMMETRIC_FOUR_CORNER top-right corner must be cut", symmetricRegion.contains(129, 21))
        assertFalse("SYMMETRIC_FOUR_CORNER bottom-left corner must be cut", symmetricRegion.contains(11, 59))
        assertFalse("SYMMETRIC_FOUR_CORNER bottom-right corner must be cut", symmetricRegion.contains(129, 59))
        assertTrue("SYMMETRIC_FOUR_CORNER interior must be filled", symmetricRegion.contains(70, 40))

        // Reuse the same Path for ASYMMETRIC_TWO_CORNER in LTR: top-left & bottom-right sharp, top-right & bottom-left cut.
        buildChamferedRectPath(
            path = path,
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        val asymmetricLtrRegion = Region().apply {
            assertTrue(setPath(path.asAndroidPath(), clip))
        }
        assertTrue("ASYMMETRIC_TWO_CORNER LTR top-left must stay sharp", asymmetricLtrRegion.contains(11, 21))
        assertFalse("ASYMMETRIC_TWO_CORNER LTR top-right must be cut", asymmetricLtrRegion.contains(129, 21))
        assertFalse("ASYMMETRIC_TWO_CORNER LTR bottom-left must be cut", asymmetricLtrRegion.contains(11, 59))
        assertTrue("ASYMMETRIC_TWO_CORNER LTR bottom-right must stay sharp", asymmetricLtrRegion.contains(129, 59))

        // Reuse the same Path for ASYMMETRIC_TWO_CORNER in RTL: mirrored to top-left & bottom-right cut.
        buildChamferedRectPath(
            path = path,
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Rtl,
        )
        val asymmetricRtlRegion = Region().apply {
            assertTrue(setPath(path.asAndroidPath(), clip))
        }
        assertFalse("ASYMMETRIC_TWO_CORNER RTL top-left must be cut", asymmetricRtlRegion.contains(11, 21))
        assertTrue("ASYMMETRIC_TWO_CORNER RTL top-right must stay sharp", asymmetricRtlRegion.contains(129, 21))
        assertTrue("ASYMMETRIC_TWO_CORNER RTL bottom-left must stay sharp", asymmetricRtlRegion.contains(11, 59))
        assertFalse("ASYMMETRIC_TWO_CORNER RTL bottom-right must be cut", asymmetricRtlRegion.contains(129, 59))

        // Reuse the same Path for NONE: all 4 corners sharp.
        buildChamferedRectPath(
            path = path,
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.NONE,
            layoutDirection = LayoutDirection.Ltr,
        )
        val noneRegion = Region().apply {
            assertTrue(setPath(path.asAndroidPath(), clip))
        }
        assertTrue("NONE top-left must stay sharp", noneRegion.contains(11, 21))
        assertTrue("NONE top-right must stay sharp", noneRegion.contains(129, 21))
        assertTrue("NONE bottom-left must stay sharp", noneRegion.contains(11, 59))
        assertTrue("NONE bottom-right must stay sharp", noneRegion.contains(129, 59))

        // Reusing the same Path resets prior geometry to the new rectangle and clamps cutPx.
        buildChamferedRectPath(
            path = path,
            left = 4f,
            top = 6f,
            width = 20f,
            height = 12f,
            cutPx = 99f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        val nextBounds = path.getBounds()
        assertEquals(4f, nextBounds.left, 0.5f)
        assertEquals(6f, nextBounds.top, 0.5f)
        assertEquals(24f, nextBounds.right, 0.5f)
        assertEquals(18f, nextBounds.bottom, 0.5f)
    }

    @Test
    fun overlayStyleResolversDistinguishCyberpunkAsymmetricAndStargateSymmetricChamferMode() {
        val palette = Palettes.byKey("vaporwave")
        val packs = listOf(
            LayoutPacks.CYBERPUNK to ChamferMode.ASYMMETRIC_TWO_CORNER,
            LayoutPacks.STARGATE to ChamferMode.SYMMETRIC_FOUR_CORNER,
            LayoutPacks.METRO to ChamferMode.NONE,
            LayoutPacks.POLISHED to ChamferMode.NONE,
        )

        for ((pack, expectedMode) in packs) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals("${pack.key} preview chamferMode", expectedMode, resolveHudOverlayLayoutPreviewStyle(pack, look, cs).chamferMode)
            assertEquals("${pack.key} cluster outline chamferMode", expectedMode, resolveHud2dClusterOutlineStyle(pack, look).chamferMode)
            assertEquals("${pack.key} safe rect guide chamferMode", expectedMode, resolveSafeRectGuideGeometry(pack).chamferMode)
            assertEquals("${pack.key} snap grid chamferMode", expectedMode, resolveHud2dSnapGridStyle(pack, look).chamferMode)
            assertEquals("${pack.key} projected label chamferMode", expectedMode, resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra).chamferMode)
            assertEquals("${pack.key} look-at crosshair chamferMode", expectedMode, resolveProjectedLookAtFrameStyle(pack, look, cs, extra).chamferMode)
            assertEquals("${pack.key} hover tooltip chamferMode", expectedMode, resolveViewportHoverTooltipFrameStyle(pack, look, cs, extra).chamferMode)
            assertEquals("${pack.key} OAR preview border chamferMode", expectedMode, resolveOfflineGridOarPreviewBorderSpec(look, pack, cs).chamferMode)
        }
    }

    @Test
    fun safeRectGuideAndHoverTooltipRenderInCyberpunkAndStargateUnderLtrAndRtl() {
        val hoverFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(label = "Mirrored Blade", screenX = 160f, screenY = 220f),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var direction by mutableStateOf(LayoutDirection.Rtl)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        World3dHudSafeRectGuide(hudOverlayLayout = HudOverlayLayoutSettings())
                        ViewportHoverTooltipOverlay(
                            hoveredTargetFlow = hoverFlow,
                            visible = true,
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        // Verify corner ticks mirror properly for Cyberpunk RTL vs LTR and stay symmetric for Stargate.
        val cyberRtlTicks = resolveChamferedCornerTickSegments(
            left = 20f,
            top = 20f,
            right = 220f,
            bottom = 140f,
            cutPx = 8f,
            armEnd = 18f,
            chamferMode = LayoutPacks.CYBERPUNK.chamferMode,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertTrue((Offset(20f, 28f) to Offset(28f, 20f)) in cyberRtlTicks)
        assertTrue((Offset(220f - 18f, 20f) to Offset(220f, 20f)) in cyberRtlTicks)

        composeRule.runOnUiThread {
            layoutPack = LayoutPacks.STARGATE
            direction = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()
    }

    @Test
    fun viewportHoverTooltipOverlayRendersAcrossCyberpunkMetroAndPolished() {
        val hoverFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(label = "Cyber Terminal", screenX = 180f, screenY = 260f),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var visible by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ViewportHoverTooltipOverlay(
                        hoveredTargetFlow = hoverFlow,
                        visible = visible,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        hoverFlow.value = ViewportHoverTarget(label = "Metro Sign", screenX = 200f, screenY = 300f)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        hoverFlow.value = ViewportHoverTarget(label = "Polished Lantern", screenX = 220f, screenY = 320f)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.WIN95 }
        hoverFlow.value = ViewportHoverTarget(label = "Retro Dialog", screenX = 240f, screenY = 340f)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        composeRule.runOnUiThread { visible = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertDoesNotExist()
    }

    @Test
    fun projectedWorldLabelOverlayRendersNameplatesHoverTextAndChatBubblesUnderCyberpunkMetroAndPolished() {
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 10L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Nova Chrome",
                    secondaryText = "6.2 m",
                    screenX = 210f,
                    screenY = 280f,
                    distanceMeters = 6.2f,
                ),
                ProjectedWorldLabel(
                    localId = 10L,
                    kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
                    text = "Jacking into the grid now.",
                    screenX = 210f,
                    screenY = 220f,
                    distanceMeters = 6.2f,
                    alpha = 0.90f,
                ),
                ProjectedWorldLabel(
                    localId = 20L,
                    kind = ProjectedWorldLabelKind.HOVER_TEXT,
                    text = "GRID NODE ONLINE",
                    screenX = 320f,
                    screenY = 360f,
                    distanceMeters = 4.0f,
                    textColorArgb = 0xFF00F0FF.toInt(),
                ),
            ),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()
    }

    @Test
    fun world3dHudSafeRectGuideRendersUnderCyberpunkMetroAndPolished() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    World3dHudSafeRectGuide(
                        hudOverlayLayout = HudOverlayLayoutSettings(
                            horizontalPadding = 0.08f,
                            topPadding = 0.10f,
                            bottomPadding = 0.12f,
                        ),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()
    }

    @Test
    fun minimapResidentCalloutRendersUnderCyberpunkAndPolished() {
        val mayaId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val nearby = listOf(
            NearbyAvatar(
                id = mayaId,
                name = "Kira Vance",
                x = 148,
                y = 148,
                z = 30,
                distance = 28.0,
            ),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true),
                    selfPos = Vec3(128f, 128f, 25f),
                    selfId = null,
                    cameraYawRad = 0f,
                    nearbyAvatars = nearby,
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    rlvaCanShowNames = true,
                    friendIds = setOf(mayaId),
                    onTapWalk = { _, _ -> },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = {},
                    onToggleRotate = {},
                    onClose = {},
                )
            }
        }

        val actions = composeRule.onNodeWithTag("minimap_canvas")
            .fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
        val inspect = actions.first { it.label == "Inspect Kira Vance" }
        composeRule.runOnUiThread {
            val _ = inspect.action()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("minimap_resident_callout").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Kira Vance").assertIsDisplayed()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("minimap_resident_callout").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Kira Vance").assertIsDisplayed()
    }

    @Test
    fun projectedLookAtFrameStyleAdaptsToPacksAndMeetsWcagAaChromeContrastAcrossAllPalettes() {
        val expectedCornerStyles = mapOf(
            LayoutPacks.CYBERPUNK to HudOverlayCornerStyle.CHAMFER,
            LayoutPacks.STARGATE to HudOverlayCornerStyle.CHAMFER,
            LayoutPacks.METRO to HudOverlayCornerStyle.SHARP,
            LayoutPacks.POLISHED to HudOverlayCornerStyle.ROUNDED,
        )
        for (pack in LayoutPacks.ALL) {
            val expectedCornerStyle = expectedCornerStyles[pack]
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val style = resolveProjectedLookAtFrameStyle(
                    layout = pack,
                    look = look,
                    colorScheme = cs,
                    extraColors = extra,
                )
                if (expectedCornerStyle != null) {
                    assertEquals(
                        "${palette.key}/${pack.key}: unexpected LookAt corner style",
                        expectedCornerStyle,
                        style.cornerStyle,
                    )
                    if (expectedCornerStyle == HudOverlayCornerStyle.CHAMFER) {
                        assertTrue(
                            "${palette.key}/${pack.key}: chamferCutDp must be >= 4.dp",
                            style.chamferCutDp >= 4.dp,
                        )
                    } else {
                        assertEquals(0.dp, style.chamferCutDp)
                    }
                }
                val backdrops = listOf(
                    "opaque" to style.fillColor.copy(alpha = 1f),
                    "over-black" to ColorContrast.compositeOver(style.fillColor, ColorContrast.BLACK),
                    "over-white" to ColorContrast.compositeOver(style.fillColor, ColorContrast.WHITE),
                )
                for ((backdropName, bg) in backdrops) {
                    val contrast = ColorContrast.contrastRatio(style.borderColor, bg)
                    assertTrue(
                        "${palette.key}/${pack.key} ($backdropName): LookAt border contrast $contrast < ${ColorContrast.WCAG_AA_CHROME}",
                        contrast >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun hudOverlayLayoutControlStylesAdaptToPacksAndMeetWcagAaChromeContrastAcrossAllPalettes() {
        val packs = listOf(
            LayoutPacks.CYBERPUNK to HudOverlayCornerStyle.CHAMFER,
            LayoutPacks.STARGATE to HudOverlayCornerStyle.CHAMFER,
            LayoutPacks.METRO to HudOverlayCornerStyle.SHARP,
            LayoutPacks.POLISHED to HudOverlayCornerStyle.ROUNDED,
        )
        for ((pack, expectedCornerStyle) in packs) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)

                val previewStyle = resolveHudOverlayLayoutPreviewStyle(pack, look, cs)
                assertEquals(
                    "${palette.key}/${pack.key}: preview corner style mismatch",
                    expectedCornerStyle,
                    previewStyle.cornerStyle,
                )
                val previewContrast = ColorContrast.contrastRatio(
                    previewStyle.safeAreaBorderColor,
                    previewStyle.frameFillColor.copy(alpha = 1f),
                )
                assertTrue(
                    "${palette.key}/${pack.key}: preview safe-area border contrast $previewContrast < ${ColorContrast.WCAG_AA_CHROME}",
                    previewContrast >= ColorContrast.WCAG_AA_CHROME,
                )

                val gridStyle = resolveHud2dSnapGridStyle(pack, look)
                assertEquals(expectedCornerStyle, gridStyle.cornerStyle)
                val outlineStyle = resolveHud2dClusterOutlineStyle(pack, look)
                assertEquals(expectedCornerStyle, outlineStyle.cornerStyle)

                when (expectedCornerStyle) {
                    HudOverlayCornerStyle.CHAMFER -> {
                        assertTrue(previewStyle.frameCornerDp >= 6.dp)
                        assertTrue(previewStyle.safeAreaCornerDp >= 4.dp)
                        assertTrue(previewStyle.blockCornerDp >= 2.dp)
                        assertTrue(gridStyle.outerCornerDp >= 8.dp)
                        assertTrue(gridStyle.activeCellCornerDp >= 4.dp)
                        assertTrue(outlineStyle.outlineCornerDp >= 6.dp)
                    }

                    HudOverlayCornerStyle.SHARP -> {
                        assertEquals(0.dp, previewStyle.frameCornerDp)
                        assertEquals(0.dp, previewStyle.safeAreaCornerDp)
                        assertEquals(0.dp, previewStyle.blockCornerDp)
                        assertEquals(0.dp, gridStyle.outerCornerDp)
                        assertEquals(0.dp, gridStyle.activeCellCornerDp)
                        assertEquals(0.dp, outlineStyle.outlineCornerDp)
                    }

                    HudOverlayCornerStyle.ROUNDED -> {
                        assertTrue(previewStyle.frameCornerDp > 0.dp)
                        assertTrue(gridStyle.outerCornerDp > 0.dp)
                        assertTrue(outlineStyle.outlineCornerDp > 0.dp)
                    }
                }
            }
        }
    }

    @Test
    fun projectedLookAtCrosshairOverlayRendersUnderCyberpunkStargateMetroAndPolished() {
        val crosshairsFlow = MutableStateFlow(
            listOf(
                ProjectedLookAtCrosshair(
                    sourceId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
                    displayName = "Aria Vance",
                    colorArgb = 0xFF00F0FF.toInt(),
                    screenX = 200f,
                    screenY = 260f,
                    sourceScreenX = 120f,
                    sourceScreenY = 180f,
                    distanceMeters = 7.5f,
                ),
            ),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ProjectedLookAtCrosshairOverlay(
                        crosshairsFlow = crosshairsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        showLines = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_lookat_crosshair_overlay").assertExists()

        for (nextPack in listOf(LayoutPacks.STARGATE, LayoutPacks.METRO, LayoutPacks.POLISHED)) {
            composeRule.runOnUiThread { layoutPack = nextPack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_lookat_crosshair_overlay").assertExists()
        }
    }

    @Test
    fun hudOverlayLayoutPreviewSnapGridAndDraggableClusterRenderUnderCyberpunkAndStargate() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        val settings = HudOverlayLayoutSettings(
            horizontalPadding = 0.08f,
            topPadding = 0.10f,
            bottomPadding = 0.12f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                Column(modifier = Modifier.fillMaxSize()) {
                    HudOverlayLayoutControls(
                        settings = settings,
                        onGlobalScaleChange = {},
                        onHorizontalPaddingChange = {},
                        onTopPaddingChange = {},
                        onBottomPaddingChange = {},
                        onSelectPreset = {},
                        onReset = {},
                        tagPrefix = "chamfer_hud_layout",
                    )
                    Box(modifier = Modifier.size(320.dp, 240.dp)) {
                        Hud2dSnapGridOverlay(
                            layoutSettings = settings,
                            activeDragGuide = Hud2dActiveDragGuide(
                                clusterId = Hud2dClusterId.MINIMAP,
                                snappedPosition = Hud2dClusterPosition(0.75f, 0.25f),
                            ),
                        )
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.MINIMAP,
                            editMode = true,
                            viewportWidthDp = 320.dp,
                            viewportHeightDp = 240.dp,
                            layoutSettings = settings.withClusterPosition(
                                Hud2dClusterId.MINIMAP,
                                Hud2dClusterPosition(0.75f, 0.25f),
                            ),
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = null,
                            defaultAlignment = Alignment.TopEnd,
                            onCommitPosition = { _, _ -> },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Text("Minimap")
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("chamfer_hud_layout_controls").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.STARGATE }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chamfer_hud_layout_controls").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap").assertExists()
    }

    @Test
    fun projectedWorldLabelArcComplexityBadgesRenderAcrossCyberpunkMetroAndPolished() {
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 101L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Vex Chrome",
                    secondaryText = "4.8 m",
                    screenX = 180f,
                    screenY = 240f,
                    distanceMeters = 4.8f,
                    arcScore = 128_400,
                    complexitySeverity = AvatarComplexitySeverity.NEAR_LIMIT,
                    isJellyDoll = false,
                ),
                ProjectedWorldLabel(
                    localId = 102L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Heavy Mesh",
                    secondaryText = "9.5 m",
                    screenX = 280f,
                    screenY = 360f,
                    distanceMeters = 9.5f,
                    arcScore = 410_000,
                    complexitySeverity = AvatarComplexitySeverity.OVER_LIMIT,
                    isJellyDoll = true,
                ),
            ),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        complexityXRayEnabled = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()
    }

    @Test
    fun cyberpunkHudOverlaysUpgradeBorderWidthAndFloorsUnderHighContrastOverride() {
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 202L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "High Contrast Resident",
                    secondaryText = "3.2 m",
                    screenX = 200f,
                    screenY = 220f,
                    distanceMeters = 3.2f,
                    arcScore = 42_000,
                    complexitySeverity = AvatarComplexitySeverity.NEAR_LIMIT,
                    isJellyDoll = false,
                ),
            ),
        )
        var highContrast by mutableStateOf(false)
        var observedHudBorderWidth = 0.dp
        var observedHighContrast = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("vaporwave"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = highContrast,
            ) {
                val look = app.linkpoint.viewer.theme.LocalLinkpointLook.current
                observedHudBorderWidth = look.hudOverlayBorderWidth
                observedHighContrast = look.highContrast
                Box(modifier = Modifier.fillMaxSize()) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        complexityXRayEnabled = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Standard mode must keep highContrast = false", observedHighContrast)
        assertEquals("Standard Cyberpunk HUD overlay border must remain 1.5.dp", 1.5.dp, observedHudBorderWidth)
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        assertTrue("High-contrast override must set look.highContrast = true", observedHighContrast)
        assertEquals("High-contrast Cyberpunk HUD overlay border must thicken to 2.dp", 2.dp, observedHudBorderWidth)
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()
    }

    @Test
    fun cyberpunkProjectedOverlaysEnforceOpaqueFillsAndHighContrastFloorsAcrossAll64Palettes() {
        val sampleArgbInputs = listOf(
            "black" to 0xFF000000.toInt(),
            "white" to 0xFFFFFFFF.toInt(),
            "mid-gray" to 0xFF808080.toInt(),
            "neon-cyan" to 0xFF00F0FF.toInt(),
            "neon-magenta" to 0xFFFF00C8.toInt(),
            "amber" to 0xFFFFB000.toInt(),
            "deep-blue" to 0xFF1020A0.toInt(),
        )
        val translucentHoverArgb = 0x55808080

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val hcLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra, highContrast = true)
            assertTrue("${palette.key}: highContrast must be true", hcLook.highContrast)
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, hcLook.chromeFloor, 0.001)
            assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, hcLook.textFloor, 0.001)

            // LookAt frame style: opaque fill + 4.5:1 chrome border + 7.0:1 resident name text.
            val lookAtStyle = resolveProjectedLookAtFrameStyle(
                layout = LayoutPacks.CYBERPUNK,
                look = hcLook,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            assertEquals(HudOverlayCornerStyle.CHAMFER, lookAtStyle.cornerStyle)
            assertEquals(
                "${palette.key}: High Contrast LookAt fill must be opaque",
                1f,
                lookAtStyle.fillColor.alpha,
                0.001f,
            )
            val lookAtBorderRatio = ColorContrast.contrastRatio(lookAtStyle.borderColor, lookAtStyle.fillColor)
            assertTrue(
                "${palette.key}: High Contrast LookAt border contrast $lookAtBorderRatio < ${hcLook.chromeFloor}",
                lookAtBorderRatio >= hcLook.chromeFloor,
            )

            val lookAtNameCache = ProjectedOverlayTextColorCache(
                fillColor = lookAtStyle.fillColor,
                minRatio = hcLook.textFloor,
            )
            for ((label, argb) in sampleArgbInputs) {
                val resolvedName = resolveProjectedLookAtNameColor(
                    colorArgb = argb,
                    fillColor = lookAtStyle.fillColor,
                    minRatio = hcLook.textFloor,
                )
                assertEquals(
                    "${palette.key}/$label: cached LookAt name color must match direct resolver",
                    resolvedName,
                    lookAtNameCache.resolve(argb),
                )
                val nameRatio = ColorContrast.contrastRatio(resolvedName, lookAtStyle.fillColor)
                assertTrue(
                    "${palette.key}/$label: High Contrast LookAt name contrast $nameRatio < ${hcLook.textFloor}",
                    nameRatio >= hcLook.textFloor,
                )
            }

            // World label frame style: opaque fills + 4.5:1 chrome border.
            val worldStyle = resolveProjectedWorldLabelFrameStyle(
                layout = LayoutPacks.CYBERPUNK,
                look = hcLook,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            assertEquals(HudOverlayCornerStyle.CHAMFER, worldStyle.cornerStyle)
            assertEquals(
                "${palette.key}: High Contrast nameplate fill must be opaque",
                1f,
                worldStyle.nameplateFill.alpha,
                0.001f,
            )
            assertEquals(
                "${palette.key}: High Contrast hover fill must be opaque",
                1f,
                worldStyle.hoverFill.alpha,
                0.001f,
            )
            val worldBorderNpRatio = ColorContrast.contrastRatio(worldStyle.borderColor, worldStyle.nameplateFill)
            assertTrue(
                "${palette.key}: High Contrast world label border vs nameplate $worldBorderNpRatio < ${hcLook.chromeFloor}",
                worldBorderNpRatio >= hcLook.chromeFloor,
            )
            val worldBorderHvRatio = ColorContrast.contrastRatio(worldStyle.borderColor, worldStyle.hoverFill)
            assertTrue(
                "${palette.key}: High Contrast world label border vs hover $worldBorderHvRatio < ${hcLook.chromeFloor}",
                worldBorderHvRatio >= hcLook.chromeFloor,
            )

            // Nameplate primary and secondary text meet 7.0:1.
            val npTitle = resolveNameplateTextColor(
                rawColor = cs.onSurface,
                pillFill = worldStyle.nameplateFill,
                minRatio = hcLook.textFloor,
            )
            val npTitleRatio = ColorContrast.contrastRatio(npTitle, worldStyle.nameplateFill)
            assertTrue(
                "${palette.key}: High Contrast nameplate title contrast $npTitleRatio < ${hcLook.textFloor}",
                npTitleRatio >= hcLook.textFloor,
            )
            val npDist = resolveNameplateTextColor(
                rawColor = cs.onSurfaceVariant,
                pillFill = worldStyle.nameplateFill,
                minRatio = hcLook.textFloor,
            )
            val npDistRatio = ColorContrast.contrastRatio(npDist, worldStyle.nameplateFill)
            assertTrue(
                "${palette.key}: High Contrast nameplate distance contrast $npDistRatio < ${hcLook.textFloor}",
                npDistRatio >= hcLook.textFloor,
            )

            // Hover text (including translucent inputs) meets 7.0:1 while zero-alpha stays hidden.
            val hoverCache = HoverTextColorCache(
                pillFill = worldStyle.hoverFill,
                minRatio = hcLook.textFloor,
            )
            assertEquals(Color.Transparent, hoverCache.resolve(0x00FFFFFF))
            for ((label, argb) in sampleArgbInputs + ("translucent-gray" to translucentHoverArgb)) {
                val resolvedHover = resolveHoverTextColor(
                    textColorArgb = argb,
                    pillFill = worldStyle.hoverFill,
                    minRatio = hcLook.textFloor,
                )
                assertEquals(
                    "${palette.key}/$label: cached hover color must match direct resolver",
                    resolvedHover,
                    hoverCache.resolve(argb),
                )
                val composited = compositeOver(resolvedHover, worldStyle.hoverFill)
                val hoverRatio = ColorContrast.contrastRatio(composited, worldStyle.hoverFill)
                assertTrue(
                    "${palette.key}/$label: High Contrast hover text contrast $hoverRatio < ${hcLook.textFloor}",
                    hoverRatio >= hcLook.textFloor,
                )
            }

            // Chat and voice bubbles: opaque fills, 4.5:1 chrome borders, 7.0:1 text.
            val bubbleChrome = resolveProjectedBubbleChromeColors(
                frameStyle = worldStyle,
                colorScheme = cs,
                extraColors = extra,
                look = hcLook,
                clampedBubbleOpacity = 0.78f,
                glassEnabled = true,
            )
            assertEquals(
                "${palette.key}: High Contrast chat bubble fill must be opaque",
                1f,
                bubbleChrome.chatBubbleBaseFill.alpha,
                0.001f,
            )
            assertEquals(
                "${palette.key}: High Contrast voice bubble fill must be opaque",
                1f,
                bubbleChrome.voiceBubbleBaseFill.alpha,
                0.001f,
            )
            val chatBorderRatio = ColorContrast.contrastRatio(
                bubbleChrome.chatBubbleBorderBaseColor,
                bubbleChrome.chatBubbleBaseFill,
            )
            assertTrue(
                "${palette.key}: High Contrast chat border contrast $chatBorderRatio < ${hcLook.chromeFloor}",
                chatBorderRatio >= hcLook.chromeFloor,
            )
            val voiceLiveBorderRatio = ColorContrast.contrastRatio(
                bubbleChrome.voiceBubbleLiveBorderColor,
                bubbleChrome.voiceBubbleBaseFill,
            )
            assertTrue(
                "${palette.key}: High Contrast voice live border contrast $voiceLiveBorderRatio < ${hcLook.chromeFloor}",
                voiceLiveBorderRatio >= hcLook.chromeFloor,
            )
            val voiceRecentBorderRatio = ColorContrast.contrastRatio(
                bubbleChrome.voiceBubbleRecentBorderColor,
                bubbleChrome.voiceBubbleBaseFill,
            )
            assertTrue(
                "${palette.key}: High Contrast voice recent border contrast $voiceRecentBorderRatio < ${hcLook.chromeFloor}",
                voiceRecentBorderRatio >= hcLook.chromeFloor,
            )
            val chatTextRatio = ColorContrast.contrastRatio(
                bubbleChrome.chatBubbleTextColor,
                bubbleChrome.chatBubbleBaseFill,
            )
            assertTrue(
                "${palette.key}: High Contrast chat bubble text contrast $chatTextRatio < ${hcLook.textFloor}",
                chatTextRatio >= hcLook.textFloor,
            )
            val voiceTextRatio = ColorContrast.contrastRatio(
                bubbleChrome.voiceBubbleTextColor,
                bubbleChrome.voiceBubbleBaseFill,
            )
            assertTrue(
                "${palette.key}: High Contrast voice bubble text contrast $voiceTextRatio < ${hcLook.textFloor}",
                voiceTextRatio >= hcLook.textFloor,
            )
        }
    }

    @Test
    fun standardCyberpunkProjectedOverlaysPreserveTranslucencyAndEnforceLookAtNameAaContrastAcrossAll64Palettes() {
        val residentArgbs = listOf(
            "black" to 0xFF000000.toInt(),
            "white" to 0xFFFFFFFF.toInt(),
            "mid-gray" to 0xFF777777.toInt(),
            "saturated-red" to 0xFFFF0000.toInt(),
            "saturated-green" to 0xFF00FF00.toInt(),
            "saturated-blue" to 0xFF0000FF.toInt(),
            "neon-cyan" to 0xFF00F0FF.toInt(),
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra, highContrast = false)

            val lookAtStyle = resolveProjectedLookAtFrameStyle(
                layout = LayoutPacks.CYBERPUNK,
                look = look,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            assertEquals(
                "${palette.key}: standard LookAt pill alpha must preserve LOOKAT_PILL_ALPHA",
                LOOKAT_PILL_ALPHA,
                lookAtStyle.fillColor.alpha,
                0.001f,
            )

            val worldStyle = resolveProjectedWorldLabelFrameStyle(
                layout = LayoutPacks.CYBERPUNK,
                look = look,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            assertEquals(
                "${palette.key}: standard nameplate pill alpha must preserve NAMEPLATE_PILL_ALPHA",
                NAMEPLATE_PILL_ALPHA,
                worldStyle.nameplateFill.alpha,
                0.001f,
            )
            assertEquals(
                "${palette.key}: standard hover pill alpha must preserve HOVER_TEXT_PILL_ALPHA",
                HOVER_TEXT_PILL_ALPHA,
                worldStyle.hoverFill.alpha,
                0.001f,
            )

            for ((label, argb) in residentArgbs) {
                val resolvedName = resolveProjectedLookAtNameColor(
                    colorArgb = argb,
                    fillColor = lookAtStyle.fillColor,
                    minRatio = look.textFloor,
                )
                for (backdrop in listOf(Color.Black, Color.White)) {
                    val srgbBg = compositeOver(lookAtStyle.fillColor, backdrop)
                    val srgbRatio = ColorContrast.contrastRatio(resolvedName, srgbBg)
                    assertTrue(
                        "${palette.key}/$label: standard LookAt name contrast $srgbRatio < ${ColorContrast.WCAG_AA_TEXT} (sRGB)",
                        srgbRatio >= ColorContrast.WCAG_AA_TEXT,
                    )
                    val canonicalBg = ColorContrast.compositeOver(lookAtStyle.fillColor, backdrop)
                    val canonicalRatio = ColorContrast.contrastRatio(resolvedName, canonicalBg)
                    assertTrue(
                        "${palette.key}/$label: standard LookAt name contrast $canonicalRatio < ${ColorContrast.WCAG_AA_TEXT} (canonical)",
                        canonicalRatio >= ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun projectedLookAtCrosshairOverlayRendersUnderCyberpunkHighContrastOverride() {
        val crosshairsFlow = MutableStateFlow(
            listOf(
                ProjectedLookAtCrosshair(
                    sourceId = UUID.fromString("33333333-4444-5555-6666-777777777777"),
                    displayName = "High Contrast LookAt",
                    colorArgb = 0xFF101010.toInt(),
                    screenX = 210f,
                    screenY = 260f,
                    sourceScreenX = 110f,
                    sourceScreenY = 170f,
                    distanceMeters = 5.0f,
                ),
            ),
        )
        var highContrast by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("vaporwave"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ProjectedLookAtCrosshairOverlay(
                        crosshairsFlow = crosshairsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        showLines = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lookat_crosshair_overlay").assertExists()

        composeRule.runOnUiThread { highContrast = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lookat_crosshair_overlay").assertExists()
    }

    @Test
    fun touchHudControlsAndThemedBorderHonorHighContrastBorderFloorAcrossCyberpunkAndStargate() {
        var activePack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var highContrast by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("vaporwave"),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val dpadInteraction = remember { MutableInteractionSource() }
                Column(modifier = Modifier.fillMaxSize()) {
                    AlwaysRunToggleButton(
                        alwaysRun = false,
                        onToggle = {},
                    )
                    DirectionalPadButton(
                        icon = LinkpointIcons.Nav.ArrowUpward,
                        label = "Forward",
                        interactionSource = dpadInteraction,
                        onStepClick = {},
                        testTag = "test_dpad_forward",
                        borderColor = cs.primary,
                    )
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = {},
                        modifier = Modifier.testTag("test_touch_joystick"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .themedBorder(color = cs.primary, width = 1.dp)
                            .testTag("test_themed_border_1dp"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .themedBorder(border = BorderStroke(1.5.dp, cs.primary))
                            .testTag("test_themed_border_stroke_1_5dp"),
                    )
                }
            }
        }

        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            for (hc in listOf(true, false)) {
                composeRule.runOnUiThread {
                    activePack = pack
                    highContrast = hc
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("world_always_run_toggle").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("test_dpad_forward").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("test_touch_joystick").assertIsDisplayed()

                val expectedMin = if (hc) 2.dp else 1.dp
                val alwaysRunWidths = borderWidthsOnNode("world_always_run_toggle")
                assertTrue(
                    "${pack.key} (hc=$hc) AlwaysRunToggleButton must have border >= $expectedMin, got $alwaysRunWidths",
                    alwaysRunWidths.any { it >= expectedMin },
                )
                val dpadWidths = borderWidthsOnNode("test_dpad_forward")
                assertTrue(
                    "${pack.key} (hc=$hc) DirectionalPadButton must have border >= $expectedMin, got $dpadWidths",
                    dpadWidths.any { it >= expectedMin },
                )
                val explicit1dpWidths = borderWidthsOnNode("test_themed_border_1dp")
                assertEquals(
                    "${pack.key} (hc=$hc) explicit 1.dp themedBorder width",
                    listOf(expectedMin),
                    explicit1dpWidths,
                )
                val explicitStrokeWidths = borderWidthsOnNode("test_themed_border_stroke_1_5dp")
                assertEquals(
                    "${pack.key} (hc=$hc) explicit 1.5.dp BorderStroke themedBorder width",
                    listOf(if (hc) 2.dp else 1.5.dp),
                    explicitStrokeWidths,
                )
            }
        }
    }

    @Test
    fun worldLagMeterOverlayRendersCyberpunkHeaderRuleOnlyForCyberpunkPack() {
        val nowMs = 50_000L
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        val simTelemetry = SimTelemetry(
            simFps = 44.5f,
            timeDilation = 0.99f,
            physicsFps = 45.0f,
            pingRttMs = 48L,
            packetLossRatio = 0f,
            activeAgents = 12,
            activeScripts = 420,
            updatedAtMs = nowMs - 1_000L,
            frameTimeMs = 20.1f,
            scriptsTimeMs = 9.4f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                WorldLagMeterOverlay(
                    worldStats = WorldStats(fps = 58, targetFps = 60, frameTimeMs = 17.2f),
                    simTelemetry = simTelemetry,
                    regionName = "Neon Sector",
                    vramBudgetMb = 512,
                    onDisableOverlay = {},
                    initialExpanded = true,
                    nowMsOverride = nowMs,
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_lag_meter_cyberpunk_telemetry_rule").assertIsDisplayed()
        composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_lag_meter_causes_section").assertIsDisplayed()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.PIP_BOY }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_lag_meter_cyberpunk_telemetry_rule").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertIsDisplayed()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.STARGATE }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_lag_meter_cyberpunk_telemetry_rule").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_lag_meter_stargate_chevron_accent").assertIsDisplayed()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_lag_meter_cyberpunk_telemetry_rule").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_stargate_chevron_accent").assertDoesNotExist()
    }

    @Test
    fun themedTelemetryCardAndAvatarHealthSheetPreserveBoundsUnderCyberpunk() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("vaporwave"),
                layout = layoutPack,
                highContrastOverride = highContrast,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ThemedTelemetryCard(
                        modifier = Modifier
                            .size(width = 180.dp, height = 64.dp)
                            .testTag("cyberpunk_telemetry_card_probe"),
                        showBorder = false,
                    ) {
                        Text("Telemetry Probe")
                    }
                    AvatarHealthSheet(
                        host = app.host,
                        onResetSkeleton = {},
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }
        }

        val cyberpunkBounds = composeRule.onNodeWithTag("cyberpunk_telemetry_card_probe")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(180f, cyberpunkBounds.width.value, 1f)
        assertEquals(64f, cyberpunkBounds.height.value, 1f)
        val _ = composeRule.onNodeWithText("Telemetry Probe").assertIsDisplayed()

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        val hcBounds = composeRule.onNodeWithTag("cyberpunk_telemetry_card_probe")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(cyberpunkBounds.width, hcBounds.width)
        assertEquals(cyberpunkBounds.height, hcBounds.height)

        composeRule.runOnUiThread {
            highContrast = false
            layoutPack = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()
        val polishedBounds = composeRule.onNodeWithTag("cyberpunk_telemetry_card_probe")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(cyberpunkBounds.width, polishedBounds.width)
        assertEquals(cyberpunkBounds.height, polishedBounds.height)
    }

    private fun borderWidthsOnNode(testTag: String): List<Dp> {
        val node = composeRule.onNodeWithTag(testTag, useUnmergedTree = true).fetchSemanticsNode()
        val widths = mutableListOf<Dp>()
        node.layoutInfo.getModifierInfo().forEach { info ->
            info.modifier.foldIn(Unit) { _, element ->
                if (element.javaClass.name.contains("BorderModifier")) {
                    val widthField = element.javaClass.declaredFields.firstOrNull {
                        it.name == "width" || it.name.startsWith("width-")
                    }
                    if (widthField != null) {
                        widthField.isAccessible = true
                        when (val raw = widthField.get(element)) {
                            is Dp -> widths += raw
                            is Float -> widths += raw.dp
                        }
                    }
                }
            }
        }
        return widths
    }

    private fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        return Color(
            red = fg.red * a + bg.red * inv,
            green = fg.green * a + bg.green * inv,
            blue = fg.blue * a + bg.blue * inv,
            alpha = 1f,
        )
    }
}

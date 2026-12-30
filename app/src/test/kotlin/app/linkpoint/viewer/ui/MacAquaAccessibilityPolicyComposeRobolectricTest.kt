package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * Offline Compose Robolectric verification of [MacAquaAccessibilityPolicy] across
 * [macAquaPinstripe], [macAquaPorcelainSurface], [macAquaGel], [MacAquaTrafficLightOrbButton],
 * and [DesktopMenuBar] under standard, reduced-effects, and High-Contrast modes.
 */
@RunWith(RobolectricTestRunner::class)
class MacAquaAccessibilityPolicyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aquaModifiersAndTrafficLightsTransitionCleanlyAcrossStandardReducedEffectsAndHighContrast() {
        var highContrast by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var capturedPolicy: MacAquaAccessibilityPolicy? = null
        var capturedTreatment: SurfaceTreatment? = null
        var capturedMenuColors: MacAquaMenuBarColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    val hc = LocalHighContrastEnabled.current
                    val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                    assertEquals(highContrast, hc)
                    capturedPolicy = policy
                    capturedTreatment = look.surfaceTreatment
                    capturedMenuColors = resolveMacAquaMenuBarColors(cs, policy)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(120.dp, 36.dp)
                                .macAquaPinstripe()
                                .testTag("aqua_pinstripe_box"),
                        ) {
                            Text("Pinstripe")
                        }
                        Box(
                            modifier = Modifier
                                .size(120.dp, 48.dp)
                                .macAquaPorcelainSurface(cornerRadius = 12.dp)
                                .testTag("aqua_porcelain_box"),
                        ) {
                            Text("Porcelain")
                        }
                        Box(
                            modifier = Modifier
                                .size(120.dp, 40.dp)
                                .macAquaGel(base = cs.primary, highlight = lp.specularHighlight)
                                .testTag("aqua_gel_box"),
                        ) {
                            Text("Gel")
                        }
                        MacAquaTrafficLightOrbButton(
                            dotColor = cs.error,
                            rimBackground = cs.surfaceContainerHigh,
                            contentDescription = "Close",
                            onClick = {},
                            modifier = Modifier.testTag("aqua_traffic_light_close"),
                        )
                    }
                }
            }
        }

        // 1. Standard mode: AQUA_PORCELAIN with pinstripe, porcelain highlights, and gel specular enabled
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("aqua_pinstripe_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_porcelain_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_gel_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_traffic_light_close").assertIsDisplayed()
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, capturedTreatment)
        val stdPolicy = requireNotNull(capturedPolicy)
        assertTrue(stdPolicy.allowPinstripe)
        assertTrue(stdPolicy.allowPorcelainHighlights)
        assertTrue(stdPolicy.allowGelSpecular)
        assertEquals(ColorContrast.WCAG_AA_TEXT, stdPolicy.textFloor, 1e-6)
        assertNotNull(capturedMenuColors)

        // 2. Reduced-effects mode: glassEnabled = false disables decorative effects while keeping AA floors
        glassEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("aqua_pinstripe_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_porcelain_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_gel_box").assertIsDisplayed()
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, capturedTreatment)
        val reducedPolicy = requireNotNull(capturedPolicy)
        assertFalse(reducedPolicy.allowPinstripe)
        assertFalse(reducedPolicy.allowPorcelainHighlights)
        assertFalse(reducedPolicy.allowGelSpecular)
        assertTrue(reducedPolicy.forceOpaqueContainer)
        assertEquals(ColorContrast.WCAG_AA_TEXT, reducedPolicy.textFloor, 1e-6)

        // 3. High-Contrast mode: downgrades AQUA_PORCELAIN -> STANDARD and raises floors to 7.0 / 4.5
        glassEnabled = true
        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("aqua_pinstripe_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_porcelain_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_gel_box").assertIsDisplayed()
        composeRule.onNodeWithTag("aqua_traffic_light_close").assertIsDisplayed()
        assertEquals(SurfaceTreatment.STANDARD, capturedTreatment)
        val hcPolicy = requireNotNull(capturedPolicy)
        assertFalse(hcPolicy.allowPinstripe)
        assertFalse(hcPolicy.allowPorcelainHighlights)
        assertFalse(hcPolicy.allowGelSpecular)
        assertTrue(hcPolicy.forceOpaqueContainer)
        assertEquals(7.0, hcPolicy.textFloor, 1e-6)
        assertEquals(4.5, hcPolicy.chromeFloor, 1e-6)
    }

    @Test
    fun macAquaTrafficLightClusterGeometryHasZeroLeadingVoidAndUniform8dpGaps() {
        var canMinimise by mutableStateOf(true)
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = true,
                    isShaded = false,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "geom_aqua",
                        title = "People",
                        rect = LpRect(40, 40, 340, 320),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = canMinimise,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chrome = requireNotNull(capturedChrome)
        val expectedStartPadding = chrome.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr)
        val titlebarBounds = composeRule.onNodeWithTag("floater_titlebar_geom_aqua").getUnclippedBoundsInRoot()

        // 3-button floater: first orb sits at titlebar leading padding, inter-orb gaps equal 8dp
        val closeOrb3 = composeRule.onNodeWithTag("floater_close_chrome_geom_aqua", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val minimiseOrb3 = composeRule.onNodeWithTag("floater_minimise_chrome_geom_aqua", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val shadeOrb3 = composeRule.onNodeWithTag("floater_shade_chrome_geom_aqua", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val leadingOffset3 = closeOrb3.left - titlebarBounds.left
        assertTrue(
            "3-button first orb must align with titlebar leading padding ($expectedStartPadding), got $leadingOffset3",
            abs(leadingOffset3.value - expectedStartPadding.value) <= 1.5f,
        )
        val gapCloseToMinimise = minimiseOrb3.left - closeOrb3.right
        val gapMinimiseToShade = shadeOrb3.left - minimiseOrb3.right
        assertTrue(
            "3-button close->minimise gap must be 8dp, got $gapCloseToMinimise",
            abs(gapCloseToMinimise.value - MAC_AQUA_ORB_GAP.value) <= 1.5f,
        )
        assertTrue(
            "3-button minimise->shade gap must be 8dp, got $gapMinimiseToShade",
            abs(gapMinimiseToShade.value - MAC_AQUA_ORB_GAP.value) <= 1.5f,
        )
        for (tag in listOf("floater_close_geom_aqua", "floater_minimise_geom_aqua", "floater_shade_geom_aqua")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // 2-button floater: first orb still sits at titlebar leading padding, gap still equals 8dp
        composeRule.runOnIdle { canMinimise = false }
        composeRule.waitForIdle()
        val closeOrb2 = composeRule.onNodeWithTag("floater_close_chrome_geom_aqua", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val shadeOrb2 = composeRule.onNodeWithTag("floater_shade_chrome_geom_aqua", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val leadingOffset2 = closeOrb2.left - titlebarBounds.left
        assertTrue(
            "2-button first orb must align with titlebar leading padding ($expectedStartPadding), got $leadingOffset2",
            abs(leadingOffset2.value - expectedStartPadding.value) <= 1.5f,
        )
        val gap2Button = shadeOrb2.left - closeOrb2.right
        assertTrue(
            "2-button close->shade gap must be 8dp, got $gap2Button",
            abs(gap2Button.value - MAC_AQUA_ORB_GAP.value) <= 1.5f,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun macAquaTrafficLightGlyphsRespondToUnfocusedClusterHoverKeyboardFocusAndHighContrast() {
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "glyph_aqua",
                        title = "Radar",
                        rect = LpRect(40, 40, 340, 320),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Body")
                    }
                }
            }
        }

        fun visibleGlyph(tag: String): MacAquaTrafficLightGlyph? = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(MacAquaTrafficLightVisibleGlyphKey)

        // 1. Focused + idle in standard mode: glyphs hidden
        composeRule.waitForIdle()
        assertNull(visibleGlyph("floater_close_glyph_aqua"))
        assertNull(visibleGlyph("floater_minimise_glyph_aqua"))
        assertNull(visibleGlyph("floater_shade_glyph_aqua"))

        // 2. Unfocused floater: all grey orbs show distinct glyphs
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.CLOSE, visibleGlyph("floater_close_glyph_aqua"))
        assertEquals(MacAquaTrafficLightGlyph.MINIMISE, visibleGlyph("floater_minimise_glyph_aqua"))
        assertEquals(MacAquaTrafficLightGlyph.SHADE_COLLAPSE, visibleGlyph("floater_shade_glyph_aqua"))

        // 3. Unfocused + shaded: shade orb switches to SHADE_EXPAND
        composeRule.runOnIdle { isShaded = true }
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.SHADE_EXPAND, visibleGlyph("floater_shade_glyph_aqua"))

        // 4. Focused + group hover on traffic-light cluster reveals all glyphs together
        composeRule.runOnIdle {
            isFocused = true
            isShaded = false
        }
        composeRule.waitForIdle()
        assertNull(visibleGlyph("floater_close_glyph_aqua"))
        composeRule.onNodeWithTag("floater_aqua_traffic_lights_glyph_aqua").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.CLOSE, visibleGlyph("floater_close_glyph_aqua"))
        assertEquals(MacAquaTrafficLightGlyph.MINIMISE, visibleGlyph("floater_minimise_glyph_aqua"))
        assertEquals(MacAquaTrafficLightGlyph.SHADE_COLLAPSE, visibleGlyph("floater_shade_glyph_aqua"))
        composeRule.onNodeWithTag("floater_aqua_traffic_lights_glyph_aqua").performMouseInput {
            exit()
        }
        composeRule.waitForIdle()
        assertNull(visibleGlyph("floater_close_glyph_aqua"))

        // 5. Focused + keyboard focus on single orb reveals its glyph
        composeRule.onNodeWithTag("floater_minimise_glyph_aqua").requestFocus()
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.MINIMISE, visibleGlyph("floater_minimise_glyph_aqua"))

        // 6. High-contrast mode always reveals all glyphs even when focused and idle
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.CLOSE, visibleGlyph("floater_close_glyph_aqua"))
        assertEquals(MacAquaTrafficLightGlyph.MINIMISE, visibleGlyph("floater_minimise_glyph_aqua"))
        assertEquals(MacAquaTrafficLightGlyph.SHADE_COLLAPSE, visibleGlyph("floater_shade_glyph_aqua"))
    }

    @Test
    fun macAquaTrafficLightMidpointTouchZonesRouteTapsToIntendedOrb() {
        // Pure midpoint partition verification (LTR and RTL)
        assertEquals(0, resolveMacAquaTrafficLightSlotIndex(6f, 3, 12f, 8f, 52f, isRtl = false))
        assertEquals(0, resolveMacAquaTrafficLightSlotIndex(15.5f, 3, 12f, 8f, 52f, isRtl = false))
        assertEquals(1, resolveMacAquaTrafficLightSlotIndex(16.5f, 3, 12f, 8f, 52f, isRtl = false))
        assertEquals(1, resolveMacAquaTrafficLightSlotIndex(26f, 3, 12f, 8f, 52f, isRtl = false))
        assertEquals(1, resolveMacAquaTrafficLightSlotIndex(35.5f, 3, 12f, 8f, 52f, isRtl = false))
        assertEquals(2, resolveMacAquaTrafficLightSlotIndex(36.5f, 3, 12f, 8f, 52f, isRtl = false))
        assertEquals(2, resolveMacAquaTrafficLightSlotIndex(46f, 3, 12f, 8f, 52f, isRtl = false))
        assertEquals(2, resolveMacAquaTrafficLightSlotIndex(6f, 3, 12f, 8f, 52f, isRtl = true))
        assertEquals(0, resolveMacAquaTrafficLightSlotIndex(46f, 3, 12f, 8f, 52f, isRtl = true))
        assertEquals(12.dp, resolveMacAquaTrafficLightClusterWidth(1))
        assertEquals(32.dp, resolveMacAquaTrafficLightClusterWidth(2))
        assertEquals(52.dp, resolveMacAquaTrafficLightClusterWidth(3))

        var closeClicks = 0
        var minimiseClicks = 0
        var shadeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "tap_aqua",
                        title = "Inventory",
                        rect = LpRect(40, 40, 340, 320),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shadeClicks++ },
                        onMinimise = { minimiseClicks++ },
                        onClose = { closeClicks++ },
                    ) {
                        Text(text = "Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Tap exact center of each orb inside the cluster and confirm only its callback fires
        val clusterNode = composeRule.onNodeWithTag("floater_aqua_traffic_lights_tap_aqua")
        clusterNode.performTouchInput {
            val y = height / 2f
            click(Offset(6.dp.toPx(), y))
        }
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
        assertEquals(0, minimiseClicks)
        assertEquals(0, shadeClicks)

        clusterNode.performTouchInput {
            val y = height / 2f
            click(Offset(26.dp.toPx(), y))
        }
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(0, shadeClicks)

        clusterNode.performTouchInput {
            val y = height / 2f
            click(Offset(46.dp.toPx(), y))
        }
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, shadeClicks)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopCameraHudMacAquaCloseOrbRevealsGlyphOnHoverFocusAndHighContrast() {
        var highContrast by mutableStateOf(false)
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = { closeClicks++ },
                    )
                }
            }
        }

        fun closeGlyph(): MacAquaTrafficLightGlyph? = composeRule.onNodeWithTag("desktop_camera_hud_close")
            .fetchSemanticsNode()
            .config
            .getOrNull(MacAquaTrafficLightVisibleGlyphKey)

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_close")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        assertNull(closeGlyph())

        // Hover reveals Close glyph
        composeRule.onNodeWithTag("desktop_camera_hud_close").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.CLOSE, closeGlyph())
        composeRule.onNodeWithTag("desktop_camera_hud_close").performMouseInput {
            exit()
        }
        composeRule.waitForIdle()
        assertNull(closeGlyph())

        // Keyboard focus reveals Close glyph
        composeRule.onNodeWithTag("desktop_camera_hud_close").requestFocus()
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.CLOSE, closeGlyph())

        // High-contrast mode reveals Close glyph
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        assertEquals(MacAquaTrafficLightGlyph.CLOSE, closeGlyph())

        // Tapping invokes onClose
        composeRule.onNodeWithTag("desktop_camera_hud_close").performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
    }
}

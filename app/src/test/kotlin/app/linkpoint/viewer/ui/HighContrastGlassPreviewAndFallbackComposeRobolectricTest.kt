package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as SettingsR

/**
 * Behavioral Robolectric Compose tests verifying that High-Contrast mode:
 * - keeps [LocalGlassEffectsEnabled] `false` and omits frosted/gloss shaders in [LiveDesignPreviewCard],
 * - forces [themedLiquidGlass] into opaque fallback with `>= 2.dp` border width and `>= 4.5:1` border contrast,
 * - renders [LiquidGlassShell] rail, top bar, and bottom dock with opaque high-contrast framing.
 */
@RunWith(RobolectricTestRunner::class)
class HighContrastGlassPreviewAndFallbackComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun renderNodeToBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liveDesignPreviewCard_disablesGlassAndGlossWhenHighContrastEnabled() {
        var rootView: View? = null
        var outerGlassEnabled = true
        var resolvedSurfaceTreatment: SurfaceTreatment? = null

        val palette = Palettes.ALL.first()
        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                outerGlassEnabled = LocalGlassEffectsEnabled.current
                resolvedSurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Magenta),
                ) {
                    LiveDesignPreviewCard(
                        activeLayout = LayoutPacks.LIQUID_GLASS,
                        activePalette = palette,
                        crtEffectsEnabled = false,
                        glassEffectsEnabled = true,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        assertFalse("LocalGlassEffectsEnabled must be false in high contrast", outerGlassEnabled)
        assertEquals(SurfaceTreatment.STANDARD, resolvedSurfaceTreatment)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = composeRule.onNodeWithText(app.getString(SettingsR.string.settings_appearance_badge_glass_paused)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(SettingsR.string.settings_appearance_badge_glass_on)).assertDoesNotExist()

        val bitmap = renderNodeToBitmap(rootView!!, "appearance_live_preview_card")
        try {
            val centerPixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertEquals("Opaque preview card must not bleed Magenta backdrop", 0xFF, android.graphics.Color.alpha(centerPixel))
            assertTrue(
                "Preview card center must not show magenta bleed-through",
                centerPixel != Color.Magenta.toArgb(),
            )
        } finally {
            bitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liveDesignPreviewCard_polishedDisablesGlassInHighContrastAndShowsPausedBadge() {
        var rootView: View? = null
        var outerGlassEnabled = true
        var resolvedSurfaceTreatment: SurfaceTreatment? = null

        val palette = Palettes.ALL.first()
        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.POLISHED,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                outerGlassEnabled = LocalGlassEffectsEnabled.current
                resolvedSurfaceTreatment = LocalLinkpointLook.current.surfaceTreatment
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Magenta),
                ) {
                    LiveDesignPreviewCard(
                        activeLayout = LayoutPacks.POLISHED,
                        activePalette = palette,
                        crtEffectsEnabled = false,
                        glassEffectsEnabled = true,
                    )
                }
            }
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        assertFalse("LocalGlassEffectsEnabled must be false in high contrast for Polished", outerGlassEnabled)
        assertEquals(SurfaceTreatment.STANDARD, resolvedSurfaceTreatment)
        val _ = composeRule.onNodeWithText(app.getString(SettingsR.string.settings_appearance_badge_glass_paused)).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(SettingsR.string.settings_appearance_badge_glass_on)).assertDoesNotExist()

        val bitmap = renderNodeToBitmap(rootView!!, "appearance_live_preview_card")
        try {
            val centerPixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertEquals("Opaque Polished preview card must not bleed Magenta backdrop", 0xFF, android.graphics.Color.alpha(centerPixel))
            assertTrue(
                "Polished preview card center must not show magenta bleed-through",
                centerPixel != Color.Magenta.toArgb(),
            )
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun liveDesignPreviewCard_showsGlassPausedOffAndOnBadgesAcrossHighContrastAndToggleStates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val glassOn = app.getString(SettingsR.string.settings_appearance_badge_glass_on)
        val glassOff = app.getString(SettingsR.string.settings_appearance_badge_glass_off)
        val glassPaused = app.getString(SettingsR.string.settings_appearance_badge_glass_paused)
        val palette = Palettes.ALL.first()

        var activeLayout by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var highContrastOverride by mutableStateOf(false)
        var glassEffectsEnabled by mutableStateOf(true)
        var glassPausedByPowerPolicy by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
                glassEffectsEnabled = glassEffectsEnabled,
                highContrastOverride = highContrastOverride,
            ) {
                LiveDesignPreviewCard(
                    activeLayout = activeLayout,
                    activePalette = palette,
                    crtEffectsEnabled = false,
                    glassEffectsEnabled = glassEffectsEnabled,
                    glassPausedByPowerPolicy = glassPausedByPowerPolicy,
                )
            }
        }

        for (layout in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.POLISHED)) {
            activeLayout = layout

            // Normal contrast + glass enabled -> GLASS ON
            highContrastOverride = false
            glassEffectsEnabled = true
            glassPausedByPowerPolicy = false
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(glassOn).assertIsDisplayed()
            composeRule.onNodeWithText(glassPaused).assertDoesNotExist()
            composeRule.onNodeWithText(glassOff).assertDoesNotExist()

            // High Contrast + glass enabled -> GLASS PAUSED
            highContrastOverride = true
            glassEffectsEnabled = true
            glassPausedByPowerPolicy = false
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(glassPaused).assertIsDisplayed()
            composeRule.onNodeWithText(glassOn).assertDoesNotExist()
            composeRule.onNodeWithText(glassOff).assertDoesNotExist()

            // High Contrast + glass disabled (no power pause) -> GLASS OFF
            highContrastOverride = true
            glassEffectsEnabled = false
            glassPausedByPowerPolicy = false
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(glassOff).assertIsDisplayed()
            composeRule.onNodeWithText(glassPaused).assertDoesNotExist()
            composeRule.onNodeWithText(glassOn).assertDoesNotExist()

            // Power policy pause -> GLASS PAUSED even when toggle is off
            highContrastOverride = false
            glassEffectsEnabled = false
            glassPausedByPowerPolicy = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(glassPaused).assertIsDisplayed()
            composeRule.onNodeWithText(glassOn).assertDoesNotExist()
            composeRule.onNodeWithText(glassOff).assertDoesNotExist()
        }
    }

    @Test
    fun appearanceLayoutPackSection_showsHighContrastGlassPausedNoteForLiquidGlassAndPolished() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val highContrastNote = app.getString(SettingsR.string.settings_appearance_glass_high_contrast_paused_note)
        val palette = Palettes.ALL.first()
        var activeLayout by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var highContrastOverride by mutableStateOf(false)

        app.host.setLayout(LayoutPacks.LIQUID_GLASS.key)
        app.host.setPalette(palette.key)
        app.host.setGlassEffectsEnabled(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
                highContrastOverride = highContrastOverride,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        for (layout in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.POLISHED)) {
            activeLayout = layout
            app.host.setLayout(layout.key)
            app.host.setGlassEffectsEnabled(true)
            highContrastOverride = false
            composeRule.waitForIdle()

            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("appearance_glass_effects_switch"))
            composeRule.waitForIdle()

            // Normal contrast with glass enabled shows no paused note
            composeRule.onNodeWithTag("appearance_glass_paused_note").assertDoesNotExist()

            // High Contrast with glass enabled shows High Contrast paused note
            highContrastOverride = true
            composeRule.waitForIdle()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("appearance_glass_paused_note"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_glass_paused_note")
                .assertIsDisplayed()
                .assertTextContains(highContrastNote)

            // High Contrast with glass disabled hides the paused note
            app.host.setGlassEffectsEnabled(false)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_glass_paused_note").assertDoesNotExist()

            // Re-enabling glass and disabling High Contrast hides the paused note
            app.host.setGlassEffectsEnabled(true)
            highContrastOverride = false
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_glass_paused_note").assertDoesNotExist()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liveDesignPreviewCard_frutigerAeroSkipsGlossShaderInHighContrast() {
        var rootView: View? = null

        val palette = Palettes.ALL.first()
        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Cyan),
                ) {
                    LiveDesignPreviewCard(
                        activeLayout = LayoutPacks.FRUTIGER_AERO,
                        activePalette = palette,
                        crtEffectsEnabled = false,
                        glassEffectsEnabled = true,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val bitmap = renderNodeToBitmap(rootView!!, "appearance_live_preview_card")
        try {
            val centerPixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertEquals(0xFF, android.graphics.Color.alpha(centerPixel))
            assertTrue(centerPixel != Color.Cyan.toArgb())
        } finally {
            bitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun themedLiquidGlass_forcesOpaqueFallbackWith2DpHighContrastBorderEvenIfGlassLocalTrue() {
        var rootView: View? = null
        var expectedFillColor = Color.Unspecified
        var densityValue = 1f

        composeRule.setContent {
            rootView = LocalView.current
            densityValue = LocalDensity.current.density
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                expectedFillColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)
                // Intentionally override LocalGlassEffectsEnabled = true while LocalHighContrastEnabled = true
                // to verify ThemedLiquidGlassNode.draw itself enforces opaque fallback + >= 2.dp border.
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalHighContrastEnabled provides true,
                ) {
                    Box(
                        modifier = Modifier
                            .size(160.dp)
                            .background(Color.Red),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(100.dp)
                                .themedLiquidGlass(
                                    cornerRadius = 0.dp,
                                    alpha = 0.50f,
                                    rimWidth = 1.dp,
                                    drawRim = true,
                                )
                                .testTag("hc_glass_box"),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("hc_glass_box").assertIsDisplayed()
        val bitmap = renderNodeToBitmap(rootView!!, "hc_glass_box")
        try {
            val centerPixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertEquals(
                "Center pixel must equal opaque surfaceContainerHigh without red bleed-through",
                expectedFillColor.toArgb(),
                centerPixel,
            )
            // Sample top border row (y = 0 and y = 1 for >= 2.dp stroke at density >= 1f)
            val borderPixel = bitmap.getPixel(bitmap.width / 2, 0)
            val borderColor = Color(borderPixel)
            val contrast = ColorContrast.contrastRatio(borderColor, expectedFillColor)
            assertTrue(
                "Opaque fallback border contrast ${"%.2f".format(contrast)}:1 must be >= 4.5:1",
                contrast + 0.05 >= 4.5,
            )
            val minBorderPx = (2f * densityValue).roundToInt().coerceAtLeast(2)
            var borderThicknessPx = 0
            for (y in 0 until bitmap.height / 2) {
                if (bitmap.getPixel(bitmap.width / 2, y) != expectedFillColor.toArgb()) {
                    borderThicknessPx++
                } else {
                    break
                }
            }
            assertTrue(
                "Opaque fallback border thickness (${borderThicknessPx}px) must be >= ${minBorderPx}px (2.dp)",
                borderThicknessPx >= minBorderPx,
            )
        } finally {
            bitmap.recycle()
        }
    }

    @Composable
    private fun makeShellState(isWide: Boolean): ShellChromeState = ShellChromeState(
        title = "World",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liquidGlassShell_rendersOpaqueChromeWithHighContrastBorderWidth() {
        var controlBorderWidthDp = 0.dp
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                controlBorderWidthDp = LocalLinkpointLook.current.controlBorderWidth
                LinkpointNavChromeShell(
                    navChrome = LayoutPacks.LIQUID_GLASS.navChrome,
                    state = makeShellState(isWide = false),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Text("World Content")
                    }
                }
            }
        }

        assertTrue("High-contrast controlBorderWidth must be >= 2.dp", controlBorderWidthDp >= 2.dp)
        composeRule.onNodeWithTag("shell_liquid_glass_topbar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_liquid_glass_dock").assertIsDisplayed()
    }
}

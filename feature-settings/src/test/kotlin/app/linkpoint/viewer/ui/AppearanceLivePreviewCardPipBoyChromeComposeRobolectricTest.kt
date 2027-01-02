package app.linkpoint.viewer.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppearanceLivePreviewCardPipBoyChromeComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.install(
            stringProvider = { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun pipBoyLiveDesignPreviewCardDrawsCornerBracketsAndTelemetryRuleAcrossPalettesAndHighContrast() {
        val pipBoyPalettes = listOf(
            Palettes.byKey("pipboy_green"),
            Palettes.byKey("pipboy_manual"),
        )
        var activePalette by mutableStateOf(pipBoyPalettes.first())
        var highContrast by mutableStateOf(false)
        var hostView: View? = null
        var density: Density? = null
        var expectedBracketColor: Color? = null
        var expectedCardColor: Color? = null
        var expectedInnerContainerColor: Color? = null
        var expectedTelemetryAccentColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.PIP_BOY,
                crtEffectsEnabled = false,
                highContrastOverride = highContrast,
            ) {
                hostView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val cardColor = previewCardContainerColor(
                    previewCardChrome = look.previewCardChrome,
                    cardSurface = look.cardSurface,
                    glassEnabled = false,
                    highContrast = highContrast,
                )
                val opaqueCardColor = if (cardColor.alpha < 1f) {
                    cardColor.compositeOver(cs.surface)
                } else {
                    cardColor
                }.copy(alpha = 1f)
                expectedCardColor = opaqueCardColor
                expectedBracketColor = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = opaqueCardColor,
                    highContrast = highContrast,
                )
                val innerColor = previewCardInnerContainerColor(
                    useEditorialInkRules = false,
                    colorScheme = cs,
                    previewCardChrome = look.previewCardChrome,
                    highContrast = highContrast,
                )
                val opaqueInnerColor = if (innerColor.alpha < 1f) {
                    innerColor.compositeOver(cardColor.takeIf { it.alpha > 0f } ?: cs.surface)
                } else {
                    innerColor
                }.copy(alpha = 1f)
                expectedInnerContainerColor = opaqueInnerColor
                expectedTelemetryAccentColor = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = opaqueInnerColor,
                    highContrast = highContrast,
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(cs.background)
                        .padding(16.dp),
                ) {
                    LiveDesignPreviewCard(
                        activeLayout = LayoutPacks.PIP_BOY,
                        activePalette = activePalette,
                        crtEffectsEnabled = false,
                        glassEffectsEnabled = false,
                    )
                }
            }
        }

        for (palette in pipBoyPalettes) {
            for (hc in listOf(false, true)) {
                composeRule.runOnIdle {
                    activePalette = palette
                    highContrast = hc
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("appearance_live_preview_pipboy_telemetry_rule")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(4.dp)
                    .assertWidthIsAtLeast(1.dp)

                val view = requireNotNull(hostView)
                val currentDensity = requireNotNull(density)
                val expectedBracket = requireNotNull(expectedBracketColor)
                val opaqueCard = requireNotNull(expectedCardColor)
                val opaqueInner = requireNotNull(expectedInnerContainerColor)
                val expectedTelemetryAccent = requireNotNull(expectedTelemetryAccentColor)

                val bitmap = captureBitmap(view)
                val bounds = composeRule.onNodeWithTag("appearance_live_preview_card").fetchSemanticsNode().boundsInRoot
                val swPx = with(currentDensity) { 2.dp.toPx() }.coerceAtLeast(1f)
                val halfPx = swPx / 2f
                val armPx = with(currentDensity) { 10.dp.toPx() }
                    .coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
                val bracketX = (bounds.left + armPx * 0.5f).roundToInt()
                val topEdgeY = (bounds.top + halfPx).toInt()
                val sampledBracket = Color(bitmap.getPixel(bracketX, topEdgeY))

                assertEquals(
                    "Pip-Boy preview card (${palette.key}, highContrast=$hc) must draw corner L-bracket",
                    expectedBracket.toArgb(),
                    sampledBracket.toArgb(),
                )
                val minRatio = ColorContrast.chromeFloor(hc)
                assertTrue(
                    "Pip-Boy corner bracket (${palette.key}, highContrast=$hc) must meet WCAG chrome floor >= $minRatio",
                    ColorContrast.contrastRatio(sampledBracket, opaqueCard) >= minRatio,
                )
                assertTrue(
                    "Pip-Boy telemetry rule accent (${palette.key}, highContrast=$hc) must meet WCAG chrome floor >= $minRatio",
                    ColorContrast.contrastRatio(expectedTelemetryAccent, opaqueInner) >= minRatio,
                )
            }
        }
    }

    @Test
    fun pipBoyTelemetryRuleIsOmittedForNonPipBoyLayoutPacks() {
        var activeLayout by mutableStateOf(LayoutPacks.PIP_BOY)
        val palette = Palettes.byKey("pipboy_green")

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
                crtEffectsEnabled = false,
            ) {
                LiveDesignPreviewCard(
                    activeLayout = activeLayout,
                    activePalette = palette,
                    crtEffectsEnabled = false,
                    glassEffectsEnabled = false,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_pipboy_telemetry_rule").assertIsDisplayed()

        for (nonPipBoyPack in listOf(LayoutPacks.DEFAULT, LayoutPacks.STARGATE)) {
            composeRule.runOnIdle { activeLayout = nonPipBoyPack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_live_preview_pipboy_telemetry_rule").assertDoesNotExist()
        }
    }

    @Test
    fun liveDesignPreviewCardPropagatesResolvedCrtLocalsToWireframePreview() {
        val pipBoyLayout = LayoutPacks.PIP_BOY
        val pipBoyPalette = Palettes.byKey("pipboy_green")
        var outerCrtEnabled by mutableStateOf(true)
        var previewCrtEnabled by mutableStateOf(false)
        var crtPausedByPowerPolicy by mutableStateOf(false)
        var crtPausedByReducedMotion by mutableStateOf(false)
        var hostView: View? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = pipBoyPalette,
                layout = pipBoyLayout,
                crtEffectsEnabled = outerCrtEnabled,
            ) {
                hostView = LocalView.current
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                ) {
                    LiveDesignPreviewCard(
                        activeLayout = pipBoyLayout,
                        activePalette = pipBoyPalette,
                        crtEffectsEnabled = previewCrtEnabled,
                        glassEffectsEnabled = false,
                        crtPausedByPowerPolicy = crtPausedByPowerPolicy,
                        crtPausedByReducedMotion = crtPausedByReducedMotion,
                    )
                }
            }
        }

        // Baseline: outer CRT OFF, preview CRT OFF -> no scanlines in wireframe or overlay.
        composeRule.runOnIdle {
            outerCrtEnabled = false
            previewCrtEnabled = false
            crtPausedByPowerPolicy = false
            crtPausedByReducedMotion = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val baselineOffWireframePixels = captureWireframePixels(requireNotNull(hostView))

        // Outer CRT ON, preview CRT OFF -> LocalCrtEffectsEnabled must be false inside preview.
        composeRule.runOnIdle {
            outerCrtEnabled = true
            previewCrtEnabled = false
            crtPausedByPowerPolicy = false
            crtPausedByReducedMotion = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val outerOnPreviewOffPixels = captureWireframePixels(requireNotNull(hostView))
        assertTrue(
            "Wireframe preview must not draw scanlines when outer theme enables CRT but preview disables CRT",
            baselineOffWireframePixels.contentEquals(outerOnPreviewOffPixels),
        )

        // Outer CRT ON, preview CRT paused by power policy -> LocalCrtEffectsEnabled must be false.
        composeRule.runOnIdle {
            outerCrtEnabled = true
            previewCrtEnabled = true
            crtPausedByPowerPolicy = true
            crtPausedByReducedMotion = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val powerPausedPixels = captureWireframePixels(requireNotNull(hostView))
        assertTrue(
            "Wireframe preview must not draw scanlines when preview CRT is paused by power policy",
            baselineOffWireframePixels.contentEquals(powerPausedPixels),
        )

        // Outer CRT ON, preview CRT paused by reduced motion -> LocalCrtEffectsEnabled must be false.
        composeRule.runOnIdle {
            outerCrtEnabled = true
            previewCrtEnabled = true
            crtPausedByPowerPolicy = false
            crtPausedByReducedMotion = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val reducedMotionPausedPixels = captureWireframePixels(requireNotNull(hostView))
        assertTrue(
            "Wireframe preview must not draw scanlines when preview CRT is paused by reduced motion",
            baselineOffWireframePixels.contentEquals(reducedMotionPausedPixels),
        )

        // Outer CRT OFF, preview CRT ON -> LocalCrtEffectsEnabled must be true inside preview.
        composeRule.runOnIdle {
            outerCrtEnabled = false
            previewCrtEnabled = true
            crtPausedByPowerPolicy = false
            crtPausedByReducedMotion = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
        val outerOffPreviewOnPixels = captureWireframePixels(requireNotNull(hostView))
        assertFalse(
            "Wireframe preview must render CRT scanlines when preview enables CRT even if enclosing theme disables CRT",
            baselineOffWireframePixels.contentEquals(outerOffPreviewOnPixels),
        )
    }

    private fun captureBitmap(view: View): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    private fun captureWireframePixels(view: View): IntArray {
        val bitmap = captureBitmap(view)
        val bounds = composeRule.onNodeWithTag("appearance_live_preview_wireframe").fetchSemanticsNode().boundsInRoot
        val left = bounds.left.roundToInt().coerceIn(0, bitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, bitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, bitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, bitmap.height - top)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, left, top, width, height)
        return pixels
    }
}

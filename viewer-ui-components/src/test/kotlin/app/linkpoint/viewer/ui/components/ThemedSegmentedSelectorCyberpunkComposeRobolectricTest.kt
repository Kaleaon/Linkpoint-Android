package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class ThemedSegmentedSelectorCyberpunkComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val cyberpunkPalettes by lazy {
        listOf(
            Palettes.byKey("vaporwave"),
            Palettes.byKey("paper"),
        )
    }

    @Test
    fun cyberpunkSegmentedSelectorTokensMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.CYBERPUNK
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val resolved = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (useHudScrim in listOf(false, true)) {
                    val mode = if (useHudScrim) "hudScrim" else "standard"
                    val tokens = resolveSegmentedSelectorVisualTokens(
                        look = resolved,
                        colorScheme = cs,
                        isLight = extra.isLight,
                        trackOutline = extra.trackOutline,
                        glassEnabled = false,
                        useHudScrim = useHudScrim,
                    )
                    assertTrue("${palette.key} ($mode, hc=$highContrast) must enable isCyberpunk", tokens.isCyberpunk)
                    assertNull(
                        "${palette.key} ($mode, hc=$highContrast) must suppress flat containerBorder",
                        tokens.containerBorder,
                    )

                    val opaqueContainer = if (!useHudScrim && tokens.containerColor.alpha > 0f) {
                        tokens.containerColor.copy(alpha = 1f)
                    } else {
                        cs.surfaceContainer.copy(alpha = 1f)
                    }
                    val frameColors = resolveCyberpunkTacticalFrameColors(
                        accentColor = cs.primary,
                        containerColor = opaqueContainer,
                        colorScheme = cs,
                        highContrast = highContrast,
                    )
                    val bottomRatio = ColorContrast.contrastRatio(frameColors.bottomBorderColor, opaqueContainer)
                    if (frameColors.bottomBorderColor.alpha < 1f || bottomRatio < chromeFloor) {
                        failures += "${palette.key} ($mode, hc=$highContrast) tactical bottomBorder: alpha=${frameColors.bottomBorderColor.alpha}, ratio=$bottomRatio < $chromeFloor"
                    }
                    val topRatio = ColorContrast.contrastRatio(frameColors.topBorderColor, opaqueContainer)
                    if (frameColors.topBorderColor.alpha < 1f || topRatio < chromeFloor) {
                        failures += "${palette.key} ($mode, hc=$highContrast) tactical topBorder: alpha=${frameColors.topBorderColor.alpha}, ratio=$topRatio < $chromeFloor"
                    }
                    val tickRatio = ColorContrast.contrastRatio(frameColors.tickColor, opaqueContainer)
                    if (frameColors.tickColor.alpha < 1f || tickRatio < chromeFloor) {
                        failures += "${palette.key} ($mode, hc=$highContrast) tactical tickColor: alpha=${frameColors.tickColor.alpha}, ratio=$tickRatio < $chromeFloor"
                    }
                }
            }
        }

        val samplePalette = Palettes.byKey("vaporwave")
        for (pack in LayoutPacks.ALL) {
            if (pack.navChrome == NavChrome.CYBERPUNK) continue
            val cs = buildLinkpointColorScheme(samplePalette, pack)
            val extra = buildLinkpointExtraColors(samplePalette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val tokens = resolveSegmentedSelectorVisualTokens(
                look = resolved,
                colorScheme = cs,
                isLight = extra.isLight,
                trackOutline = extra.trackOutline,
                glassEnabled = false,
            )
            assertFalse("${pack.key} must not enable isCyberpunk", tokens.isCyberpunk)
        }

        assertTrue(
            "Cyberpunk segmented selector chrome failed WCAG 2.2 AA contrast:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cyberpunkSegmentedSelectorRendersTacticalCornerTicksAndPreservesTouchTargets() {
        var palette by mutableStateOf(cyberpunkPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var selected by mutableStateOf("alpha")
        var compact by mutableStateOf(false)
        var showSubtitles by mutableStateOf(false)
        var fontScale by mutableFloatStateOf(1f)
        var rootView: View? = null
        var density: Density? = null
        var expectedFrameColors: CyberpunkTacticalFrameColors? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(palette = palette, layout = layout) {
                    rootView = LocalView.current
                    density = LocalDensity.current
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    expectedFrameColors = resolveCyberpunkTacticalFrameColors(
                        accentColor = cs.primary,
                        containerColor = look.segInactiveContainer.copy(alpha = 1f),
                        colorScheme = cs,
                        highContrast = look.highContrast,
                    )
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        Column {
                            ThemedSegmentedSelector(
                                options = listOf(
                                    ThemedSegmentedOption(
                                        value = "alpha",
                                        label = "Alpha",
                                        subtitle = if (showSubtitles) "Node 1" else null,
                                        testTag = "seg_alpha",
                                    ),
                                    ThemedSegmentedOption(
                                        value = "beta",
                                        label = "Beta",
                                        subtitle = if (showSubtitles) "Node 2" else null,
                                        testTag = "seg_beta",
                                    ),
                                    ThemedSegmentedOption(
                                        value = "gamma",
                                        label = "Gamma",
                                        enabled = false,
                                        testTag = "seg_gamma",
                                    ),
                                ),
                                selectedValue = selected,
                                onSelect = { selected = it },
                                compact = compact,
                                containerTestTag = "cyberpunk_seg_container",
                            )
                        }
                    }
                }
            }
        }

        val screenshotDir = System.getenv("LINKPOINT_CAPTURE_SCREENSHOT_DIR")
        for (targetPalette in cyberpunkPalettes) {
            composeRule.runOnIdle {
                palette = targetPalette
                layout = LayoutPacks.CYBERPUNK
                selected = "alpha"
                compact = false
                showSubtitles = false
                fontScale = 1f
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("seg_alpha").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("seg_beta").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("seg_gamma").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

            val view = requireNotNull(rootView)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val currentDensity = requireNotNull(density)
            val bounds = composeRule.onNodeWithTag("cyberpunk_seg_container").fetchSemanticsNode().boundsInRoot
            val cuts = resolveCyberpunkCornerCuts(
                cutSize = LayoutPacks.CYBERPUNK.cornerSmall.coerceAtLeast(4.dp),
                cornerRadii = null,
                layoutDirection = LayoutDirection.Ltr,
                widthPx = bounds.width,
                heightPx = bounds.height,
                density = currentDensity,
            )
            assertTrue("Top-right cut must be > 0px after clamping cornerSmall to >= 4.dp", cuts.topRightPx > 0f)
            assertTrue("Bottom-left cut must be > 0px after clamping cornerSmall to >= 4.dp", cuts.bottomLeftPx > 0f)

            val swPx = with(currentDensity) { 2.dp.toPx() }
            val halfPx = swPx / 2f
            val armPx = with(currentDensity) { 10.dp.toPx() }.coerceAtMost(minOf(bounds.width, bounds.height) * 0.25f)
            val frameColors = requireNotNull(expectedFrameColors)

            // Top-right horizontal arm pixel: Offset(w - topRightCut - len, half) .. Offset(w - topRightCut, half)
            val topRightArmX = (bounds.right - cuts.topRightPx - armPx * 0.5f).roundToInt()
            val topEdgeY = (bounds.top + halfPx).toInt()
            // Bottom-left horizontal arm pixel: Offset(bottomLeftCut, h - half) .. Offset(bottomLeftCut + len, h - half)
            val bottomLeftArmX = (bounds.left + cuts.bottomLeftPx + armPx * 0.5f).roundToInt()
            val bottomEdgeY = (bounds.bottom - halfPx).toInt()
            // Center top-edge wireframe tick pixel
            val centerTickX = ((bounds.left + bounds.right) * 0.5f).roundToInt()

            assertEquals(
                "Top-right Cyberpunk corner tick pixel must match expected topBorderColor (${targetPalette.key})",
                frameColors.topBorderColor.toArgb(),
                bitmap.getPixel(topRightArmX, topEdgeY),
            )
            assertEquals(
                "Bottom-left Cyberpunk corner tick pixel must match expected bottomBorderColor (${targetPalette.key})",
                frameColors.bottomBorderColor.toArgb(),
                bitmap.getPixel(bottomLeftArmX, bottomEdgeY),
            )
            assertEquals(
                "Top-edge Cyberpunk wireframe tick pixel must match expected tickColor (${targetPalette.key})",
                frameColors.tickColor.toArgb(),
                bitmap.getPixel(centerTickX, topEdgeY),
            )

            if (!screenshotDir.isNullOrBlank() && targetPalette.key == "vaporwave") {
                val cropHeight = (bounds.bottom + 32f).roundToInt().coerceAtMost(bitmap.height)
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, cropHeight)
                FileOutputStream(File(screenshotDir, "cyberpunk_segmented_selector_1x.png")).use { out ->
                    cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }

            val _ = composeRule.onNodeWithTag("seg_beta").performClick()
            composeRule.waitForIdle()
            assertEquals("beta", selected)

            val _ = composeRule.onNodeWithTag("seg_gamma").performClick()
            composeRule.waitForIdle()
            assertEquals("beta", selected)
        }

        // Compact + subtitle + 2.0x font scale
        composeRule.runOnIdle {
            palette = cyberpunkPalettes.first()
            layout = LayoutPacks.CYBERPUNK
            compact = true
            showSubtitles = true
            fontScale = 2.0f
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("seg_alpha").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("seg_beta").assertHeightIsAtLeast(48.dp)

        if (!screenshotDir.isNullOrBlank()) {
            val view = requireNotNull(rootView)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val bounds = composeRule.onNodeWithTag("cyberpunk_seg_container").fetchSemanticsNode().boundsInRoot
            val cropHeight = (bounds.bottom + 32f).roundToInt().coerceAtMost(bitmap.height)
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, cropHeight)
            FileOutputStream(File(screenshotDir, "cyberpunk_segmented_selector_2x.png")).use { out ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }

        // Non-Cyberpunk layout pack omits Cyberpunk corner ticks
        composeRule.runOnIdle {
            palette = cyberpunkPalettes.first()
            layout = LayoutPacks.DEFAULT
            compact = false
            showSubtitles = false
            fontScale = 1f
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("seg_alpha").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val defaultView = requireNotNull(rootView)
        val defaultBitmap = Bitmap.createBitmap(defaultView.width, defaultView.height, Bitmap.Config.ARGB_8888)
        defaultView.draw(Canvas(defaultBitmap))
        val defaultBounds = composeRule.onNodeWithTag("cyberpunk_seg_container").fetchSemanticsNode().boundsInRoot
        val defaultCenterX = ((defaultBounds.left + defaultBounds.right) * 0.5f).roundToInt()
        val defaultTopY = (defaultBounds.top + with(requireNotNull(density)) { 1.dp.toPx() }).toInt()
        assertNotEquals(
            "Non-Cyberpunk layout pack must not draw Cyberpunk top-edge wireframe tick",
            requireNotNull(expectedFrameColors).tickColor.toArgb(),
            defaultBitmap.getPixel(defaultCenterX, defaultTopY),
        )
    }
}

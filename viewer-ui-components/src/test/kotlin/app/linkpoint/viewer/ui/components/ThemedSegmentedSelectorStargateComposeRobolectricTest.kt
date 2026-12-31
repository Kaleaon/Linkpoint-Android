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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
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
class ThemedSegmentedSelectorStargateComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val stargatePalettes by lazy {
        listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.byKey("stargate_sg1"),
            Palettes.byKey("stargate_destiny"),
        )
    }

    @Test
    fun stargateSegmentedSelectorTokensMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.STARGATE
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)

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
                assertTrue("${palette.key} ($mode) must enable isStargateCommand", tokens.isStargateCommand)
                assertNull("${palette.key} ($mode) must suppress flat containerBorder", tokens.containerBorder)

                val opaqueContainer = tokens.containerColor.copy(alpha = 1f)
                val activeRatio = ColorContrast.contrastRatio(
                    tokens.stargateActiveLockBarColor,
                    tokens.activeContainer.copy(alpha = 1f),
                )
                if (tokens.stargateActiveLockBarColor.alpha < 1f || activeRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key} ($mode) active lock bar: alpha=${tokens.stargateActiveLockBarColor.alpha}, ratio=$activeRatio"
                }
                val inactiveRatio = ColorContrast.contrastRatio(
                    tokens.stargateInactiveLockBarColor,
                    opaqueContainer,
                )
                if (tokens.stargateInactiveLockBarColor.alpha < 1f || inactiveRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key} ($mode) inactive lock bar: alpha=${tokens.stargateInactiveLockBarColor.alpha}, ratio=$inactiveRatio"
                }
                val frameColors = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = opaqueContainer,
                    colorScheme = cs,
                    highContrast = false,
                )
                val bottomRatio = ColorContrast.contrastRatio(frameColors.bottomBorderColor, opaqueContainer)
                if (bottomRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key} ($mode) tactical bottomBorder: ratio=$bottomRatio"
                }
            }
        }

        val samplePalette = Palettes.byKey("stargate_atlantis")
        for (pack in LayoutPacks.ALL) {
            if (pack.navChrome == NavChrome.STARGATE_COMMAND) continue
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
            assertFalse("${pack.key} must not enable isStargateCommand", tokens.isStargateCommand)
        }

        assertTrue(
            "Stargate segmented selector chrome failed WCAG 2.2 AA contrast:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stargateSegmentedSelectorRendersTacticalFrameLockBarsAndPreservesTouchTargets() {
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var selected by mutableStateOf("alpha")
        var compact by mutableStateOf(false)
        var showSubtitles by mutableStateOf(false)
        var fontScale by mutableFloatStateOf(1f)
        var rootView: View? = null
        var density: Density? = null
        var expectedBorderColor: Color? = null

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
                    expectedBorderColor = resolveStargateTacticalFrameColors(
                        accentColor = cs.primary,
                        containerColor = look.segInactiveContainer.copy(alpha = 1f),
                        colorScheme = cs,
                        highContrast = look.highContrast,
                    ).bottomBorderColor
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        Column {
                            ThemedSegmentedSelector(
                                options = listOf(
                                    ThemedSegmentedOption(
                                        value = "alpha",
                                        label = "Alpha",
                                        subtitle = if (showSubtitles) "Gate 1" else null,
                                        testTag = "seg_alpha",
                                    ),
                                    ThemedSegmentedOption(
                                        value = "beta",
                                        label = "Beta",
                                        subtitle = if (showSubtitles) "Gate 2" else null,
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
                                containerTestTag = "stargate_seg_container",
                            )
                        }
                    }
                }
            }
        }

        val screenshotDir = System.getenv("LINKPOINT_CAPTURE_SCREENSHOT_DIR")
        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle {
                palette = targetPalette
                layout = LayoutPacks.STARGATE
                selected = "alpha"
                compact = false
                showSubtitles = false
                fontScale = 1f
            }
            composeRule.waitForIdle()

            val alphaLockBounds = composeRule.onNodeWithTag("seg_alpha_stargate_chevron_lock", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val betaLockBounds = composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val gammaLockBounds = composeRule.onNodeWithTag("seg_gamma_stargate_chevron_lock", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertEquals(18f, alphaLockBounds.width.value, 1f)
            assertEquals(8f, betaLockBounds.width.value, 1f)
            assertEquals(8f, gammaLockBounds.width.value, 1f)
            assertEquals(2.5f, alphaLockBounds.height.value, 0.75f)

            val _ = composeRule.onNodeWithTag("seg_alpha").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("seg_beta").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("seg_gamma").assertHeightIsAtLeast(48.dp)

            val view = requireNotNull(rootView)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val currentDensity = requireNotNull(density)
            val bounds = composeRule.onNodeWithTag("stargate_seg_container").fetchSemanticsNode().boundsInRoot
            val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
            val halfPx = swPx / 2f
            val maxChamfer = minOf(bounds.width, bounds.height) * 0.25f
            val chamferPx = with(currentDensity) {
                LayoutPacks.STARGATE.cornerSmall.coerceAtLeast(4.dp).toPx()
            }.coerceIn(0f, maxChamfer)
            val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
            val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
            val topBracketY = (bounds.top + halfPx).toInt()
            val bottomBracketY = (bounds.bottom - halfPx).toInt()
            val expectedArgb = requireNotNull(expectedBorderColor).toArgb()

            assertEquals(
                "Top-left tactical bracket pixel must match expected border color (${targetPalette.key})",
                expectedArgb,
                bitmap.getPixel(bracketX, topBracketY),
            )
            assertEquals(
                "Bottom-left tactical bracket pixel must match expected border color (${targetPalette.key})",
                expectedArgb,
                bitmap.getPixel(bracketX, bottomBracketY),
            )

            if (!screenshotDir.isNullOrBlank() && targetPalette.key == "stargate_atlantis") {
                val cropHeight = (bounds.bottom + 32f).roundToInt().coerceAtMost(bitmap.height)
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, cropHeight)
                FileOutputStream(File(screenshotDir, "stargate_segmented_selector_1x.png")).use { out ->
                    cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }

            val _ = composeRule.onNodeWithTag("seg_beta").performClick()
            composeRule.waitForIdle()
            assertEquals("beta", selected)
            assertEquals(
                8f,
                composeRule.onNodeWithTag("seg_alpha_stargate_chevron_lock", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot().width.value,
                1f,
            )
            assertEquals(
                18f,
                composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot().width.value,
                1f,
            )

            val _ = composeRule.onNodeWithTag("seg_gamma").performClick()
            composeRule.waitForIdle()
            assertEquals("beta", selected)
        }

        // Compact + subtitle + 2.0x font scale
        composeRule.runOnIdle {
            palette = stargatePalettes.first()
            layout = LayoutPacks.STARGATE
            compact = true
            showSubtitles = true
            fontScale = 2.0f
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("seg_alpha").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("seg_beta").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true).assertIsDisplayed()

        if (!screenshotDir.isNullOrBlank()) {
            val view = requireNotNull(rootView)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val bounds = composeRule.onNodeWithTag("stargate_seg_container").fetchSemanticsNode().boundsInRoot
            val cropHeight = (bounds.bottom + 32f).roundToInt().coerceAtMost(bitmap.height)
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, cropHeight)
            FileOutputStream(File(screenshotDir, "stargate_segmented_selector_2x.png")).use { out ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }

        // Non-Stargate layout pack omits StargateChevronLockBar
        composeRule.runOnIdle {
            layout = LayoutPacks.DEFAULT
            compact = false
            showSubtitles = false
            fontScale = 1f
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("seg_alpha_stargate_chevron_lock", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("seg_alpha").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }
}

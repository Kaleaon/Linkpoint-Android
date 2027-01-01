package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Behavioral draw-order and contrast-envelope tests for `Modifier.macAquaPorcelainSurface`,
 * `resolveHudOverlayBadgeColors`, and Aqua unselected chip colors.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MacAquaPorcelainDrawOrderComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureNodeBitmap(hostView: View, tag: String): Bitmap {
        val full = Bitmap.createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        hostView.draw(Canvas(full))
        val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        val density = composeRule.density.density
        val left = (bounds.left.value * density).toInt().coerceIn(0, full.width - 1)
        val top = (bounds.top.value * density).toInt().coerceIn(0, full.height - 1)
        val width = ((bounds.right.value - bounds.left.value) * density).toInt().coerceIn(1, full.width - left)
        val height = ((bounds.bottom.value - bounds.top.value) * density).toInt().coerceIn(1, full.height - top)
        return Bitmap.createBitmap(full, left, top, width, height)
    }

    @Test
    fun porcelainBaseFillAndSheenDrawBehindChildContentWhenPaintBaseFillIsTrue() {
        val baseColor = Color(0xFF204060)
        val childColor = Color(0xFFCC1122)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = false,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .macAquaPorcelainSurface(
                                cornerRadius = 0.dp,
                                containerColor = baseColor,
                                paintBaseFill = true,
                            )
                            .testTag("porcelain_host"),
                    ) {
                        // Child sits in the top-center where the crown highlight sheen is strongest.
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 6.dp)
                                .size(width = 40.dp, height = 30.dp)
                                .background(childColor),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bitmap = captureNodeBitmap(hostView, "porcelain_host")
        // Sample inside the child box at the top-center: must match exact childColor without white sheen haze.
        val childPixel = Color(bitmap.getPixel(bitmap.width / 2, (bitmap.height * 0.16f).toInt()))
        assertTrue(
            "Child content should render unblended over porcelain sheen; expected $childColor, got $childPixel",
            abs(childPixel.red - childColor.red) < 0.03f &&
                abs(childPixel.green - childColor.green) < 0.03f &&
                abs(childPixel.blue - childColor.blue) < 0.03f,
        )

        // Sample the exposed top-left porcelain area (outside child box): base fill + crown highlight should be painted.
        val topPorcelainPixel = Color(bitmap.getPixel((bitmap.width * 0.12f).toInt(), (bitmap.height * 0.08f).toInt()))
        assertTrue(
            "Top exposed porcelain pixel should be opaque and brighter than raw baseColor; got $topPorcelainPixel",
            topPorcelainPixel.alpha > 0.99f &&
                ColorContrast.relativeLuminance(topPorcelainPixel) > ColorContrast.relativeLuminance(baseColor),
        )
    }

    @Test
    fun porcelainInnerWrapperDoesNotOverwriteParentBackdropWhenPaintBaseFillIsFalse() {
        val parentBackdrop = Color(0xFF1A6B3A)
        val childColor = Color(0xFF1122CC)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = false,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .background(parentBackdrop)
                            .testTag("porcelain_inner_host"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .macAquaPorcelainSurface(
                                    cornerRadius = 0.dp,
                                    containerColor = Color.White,
                                    paintBaseFill = false,
                                ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 6.dp)
                                    .size(width = 40.dp, height = 30.dp)
                                    .background(childColor),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bitmap = captureNodeBitmap(hostView, "porcelain_inner_host")
        // Child renders crisp without sheen overdraw
        val childPixel = Color(bitmap.getPixel(bitmap.width / 2, (bitmap.height * 0.16f).toInt()))
        assertTrue(
            "Inner-wrapper child must render unblended; expected $childColor, got $childPixel",
            abs(childPixel.red - childColor.red) < 0.03f &&
                abs(childPixel.green - childColor.green) < 0.03f &&
                abs(childPixel.blue - childColor.blue) < 0.03f,
        )

        // Exposed mid-area must remain green-dominant from parentBackdrop (not overwritten by opaque white base fill)
        val midPixel = Color(bitmap.getPixel((bitmap.width * 0.12f).toInt(), bitmap.height / 2))
        assertTrue(
            "Inner-wrapper must preserve parent green backdrop rather than double-painting opaque white; got $midPixel",
            midPixel.green > midPixel.red + 0.15f && midPixel.green > midPixel.blue + 0.05f,
        )
    }

    @Test
    fun porcelainHighContrastPaintsOpaqueBaseFillWithoutSheenBehindContent() {
        val translucentBase = Color(0xFF335577).copy(alpha = 0.72f)
        val expectedOpaque = translucentBase.copy(alpha = 1f)
        val childColor = Color(0xFFEEAA00)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = true,
            ) {
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .background(Color.Black)
                        .testTag("porcelain_hc_host"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .macAquaPorcelainSurface(
                                cornerRadius = 0.dp,
                                containerColor = translucentBase,
                                paintBaseFill = true,
                            ),
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 6.dp)
                                .size(width = 40.dp, height = 30.dp)
                                .background(childColor),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bitmap = captureNodeBitmap(hostView, "porcelain_hc_host")
        val topExposed = Color(bitmap.getPixel((bitmap.width * 0.12f).toInt(), (bitmap.height * 0.08f).toInt()))
        assertTrue(
            "High-contrast porcelain must paint exact opaque base fill without sheen; expected $expectedOpaque, got $topExposed",
            abs(topExposed.red - expectedOpaque.red) < 0.02f &&
                abs(topExposed.green - expectedOpaque.green) < 0.02f &&
                abs(topExposed.blue - expectedOpaque.blue) < 0.02f,
        )
        val childPixel = Color(bitmap.getPixel(bitmap.width / 2, (bitmap.height * 0.16f).toInt()))
        assertTrue(
            "High-contrast child must render on top of opaque fill; expected $childColor, got $childPixel",
            abs(childPixel.red - childColor.red) < 0.02f &&
                abs(childPixel.green - childColor.green) < 0.02f &&
                abs(childPixel.blue - childColor.blue) < 0.02f,
        )
    }

    @Test
    fun hudOverlayBadgeColorsCalibrateAgainstAquaPorcelainEnvelopeAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aquaPack = LayoutPacks.MAC_AQUA
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, highContrast = highContrast)
                val expectedFloor = look.textFloor

                val colors = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                    preferredContentColor = cs.onSurfaceVariant,
                    preferredBorderColor = cs.outlineVariant,
                )
                val overBlack = ColorContrast.compositeOver(colors.containerColor, Color.Black)
                val overWhite = ColorContrast.compositeOver(colors.containerColor, Color.White)
                val opaqueBase = colors.containerColor.copy(alpha = 1f)
                val bases = listOf(overBlack, overWhite, opaqueBase)
                val backdrops = if (!highContrast) {
                    bases.flatMap { base ->
                        val isLightBackdrop = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                colorScheme = cs,
                                isLightBackdrop = isLightBackdrop,
                                specularHighlight = extra.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = isLightBackdrop,
                        )
                    }
                } else {
                    bases
                }
                for (bg in backdrops) {
                    val ratio = ColorContrast.contrastRatio(colors.contentColor, bg)
                    if (ratio + epsilon < expectedFloor) {
                        failures += "${palette.key}(hc=$highContrast) ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "Aqua porcelain HudOverlayBadgeColors failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun unselectedAquaPorcelainChipsUseTransparentHostContainerAndCalibratedInk() {
        val aquaPack = LayoutPacks.MAC_AQUA
        val palette = Palettes.byKey("aqua_pinstripe")
        val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = false)
        val look = LookResolver.resolve(aquaPack, cs, extra, highContrast = false)
        val stateTokens = ThemedControlStateTokens.resolve(look = look, colorScheme = cs, highContrast = false)

        val base = look.chipInactiveContainer
        val isLightBackdrop = ColorContrast.isLightSurface(base)
        val highlight = ColorContrast.aquaPorcelainHighlightFor(
            colorScheme = cs,
            isLightBackdrop = isLightBackdrop,
            specularHighlight = look.specularHighlight,
        )
        val expectedInactiveInk = ColorContrast.bestOnAquaPorcelainColor(
            base = base,
            highlight = highlight,
            shadow = cs.scrim,
            preferred = look.chipInactiveContent,
            alternate = cs.onSurface,
            isLightBackdrop = isLightBackdrop,
            minRatio = look.textFloor,
        )

        var filterColorsMatchExpected = false
        var assistContainer = Color.Unspecified
        var assistLabel = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = aquaPack,
                highContrastOverride = false,
            ) {
                val filterColors = resolveThemedFilterChipColors(
                    selected = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    useFrostedGlass = false,
                    useAquaUnselectedPorcelain = true,
                )
                val expectedFilterColors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                    containerColor = Color.Transparent,
                    labelColor = expectedInactiveInk,
                    iconColor = expectedInactiveInk,
                    disabledContainerColor = stateTokens.chipDisabledContainerColor,
                    disabledLabelColor = stateTokens.chipDisabledContentColor,
                    disabledLeadingIconColor = stateTokens.chipDisabledContentColor,
                    disabledTrailingIconColor = stateTokens.chipDisabledContentColor,
                    selectedContainerColor = look.chipActiveContainer,
                    disabledSelectedContainerColor = stateTokens.chipDisabledSelectedContainerColor,
                    selectedLabelColor = look.chipActiveContent,
                    selectedLeadingIconColor = look.chipActiveContent,
                )
                filterColorsMatchExpected = (filterColors == expectedFilterColors)

                val assistColors = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    active = false,
                    useFrostedGlass = false,
                    useAquaUnselectedPorcelain = true,
                )
                assistContainer = assistColors.containerColor
                assistLabel = assistColors.labelColor
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "FilterChip unselected Aqua porcelain colors must use transparent container and porcelain-calibrated ink",
            filterColorsMatchExpected,
        )
        assertEquals(Color.Transparent, assistContainer)
        assertEquals(expectedInactiveInk, assistLabel)

        val envelope = ColorContrast.aquaPorcelainCompositeEnvelope(
            base = base,
            highlight = highlight,
            shadow = cs.scrim,
            isLightBackdrop = isLightBackdrop,
        )
        for (bg in envelope) {
            assertTrue(
                "Aqua porcelain chip inactive ink must meet 4.5:1 against porcelain envelope",
                ColorContrast.contrastRatio(expectedInactiveInk, bg) >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
        }
    }
}

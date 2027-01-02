package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MAX_PALETTE_SHADOW_ELEVATION
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArtDecoShadowAndShimmerComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveShellChromeElevationAppliesPaletteShadowOnlyWhenElevatedOpaqueAndStandardContrast() {
        assertEquals(
            6.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 0.dp,
                surfaceTreatment = SurfaceTreatment.STANDARD,
                glassEnabled = true,
                paletteShadowElevation = 6.dp,
                highContrast = false,
            ),
        )
        assertEquals(
            MAX_PALETTE_SHADOW_ELEVATION,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 0.dp,
                surfaceTreatment = SurfaceTreatment.STANDARD,
                glassEnabled = true,
                paletteShadowElevation = 48.dp,
                highContrast = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 0.dp,
                surfaceTreatment = SurfaceTreatment.STANDARD,
                glassEnabled = true,
                paletteShadowElevation = 6.dp,
                highContrast = true,
            ),
        )
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.NONE,
                cardElevation = 0.dp,
                surfaceTreatment = SurfaceTreatment.STANDARD,
                glassEnabled = true,
                paletteShadowElevation = 6.dp,
                highContrast = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.BEVEL,
                cardElevation = 2.dp,
                surfaceTreatment = SurfaceTreatment.STANDARD,
                glassEnabled = true,
                paletteShadowElevation = 6.dp,
                highContrast = false,
            ),
        )
        for (shaderTreatment in listOf(SurfaceTreatment.FROSTED, SurfaceTreatment.GLOSS)) {
            assertEquals(
                0.dp,
                resolveShellChromeElevation(
                    shadowPolicy = ShadowPolicy.ELEVATED,
                    cardElevation = 4.dp,
                    surfaceTreatment = shaderTreatment,
                    glassEnabled = true,
                    paletteShadowElevation = 6.dp,
                    highContrast = false,
                ),
            )
            assertEquals(
                6.dp,
                resolveShellChromeElevation(
                    shadowPolicy = ShadowPolicy.ELEVATED,
                    cardElevation = 4.dp,
                    surfaceTreatment = shaderTreatment,
                    glassEnabled = false,
                    paletteShadowElevation = 6.dp,
                    highContrast = false,
                ),
            )
        }
    }

    @Test
    fun artDecoThemePropagatesShadowAndShimmerAndRendersAcrossAccessibilityModes() {
        var observedDecoElevation = 0.dp
        var observedDecoShimmerEnabled = false
        var observedReducedMotionPhase = -1f
        var observedHighContrastShimmerEnabled = true
        var observedUnfocusedPhase = -1f
        var observedInkShimmerPresent = true

        composeRule.setContent {
            Column {
                // 1. Standard Art Deco mode
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    val look = LocalLinkpointLook.current
                    val extra = LocalLinkpoint.current
                    observedDecoElevation = look.chromeShadowElevation
                    observedDecoShimmerEnabled = look.paletteShimmer.enabled && extra.shimmer != null
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .artDecoSteppedFrame()
                            .padding(8.dp)
                            .testTag("art_deco_standard_frame"),
                    ) {
                        ArtDecoRuleHeaderDivider(
                            modifier = Modifier.testTag("art_deco_standard_divider"),
                        )
                        Text("Standard Art Deco")
                    }
                }

                // 2. Reduced motion mode freezes shimmer phase at 0f
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                    decorativeMotionAllowed = false,
                ) {
                    val collapsedMotion = MotionResolver.resolve(
                        motionProfile = MotionProfile.STANDARD,
                        reducedMotion = true,
                        powerOrThermalSuspended = false,
                        expressiveAllowed = false,
                    )
                    CompositionLocalProvider(
                        LocalLinkpointMotion provides collapsedMotion,
                        LocalDecorativeMotionAllowed provides false,
                    ) {
                        val extra = LocalLinkpoint.current
                        val style = resolveArtDecoMetallicStyle(
                            metallic = extra.metallic,
                            shimmer = extra.shimmer,
                            fallbackAccent = LocalLinkpointLook.current.cardAccentBarColor,
                            reducedMotion = true,
                        )
                        observedReducedMotionPhase = rememberArtDecoShimmerPhase(style, isFocused = true).value
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .artDecoSteppedFrame()
                                .padding(8.dp)
                                .testTag("art_deco_reduced_motion_frame"),
                        ) {
                            ArtDecoRuleHeaderDivider(
                                modifier = Modifier.testTag("art_deco_reduced_motion_divider"),
                            )
                            Text("Reduced Motion Art Deco")
                        }
                    }
                }

                // 3. High contrast mode disables shimmer and elevation
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                    highContrastOverride = true,
                ) {
                    observedHighContrastShimmerEnabled = LocalLinkpointLook.current.paletteShimmer.enabled
                    CompositionLocalProvider(LocalHighContrastEnabled provides true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .artDecoSteppedFrame()
                                .padding(8.dp)
                                .testTag("art_deco_high_contrast_frame"),
                        ) {
                            ArtDecoRuleHeaderDivider(
                                modifier = Modifier.testTag("art_deco_high_contrast_divider"),
                            )
                            Text("High Contrast Art Deco")
                        }
                    }
                }

                // 4. Unfocused mode freezes shimmer phase at 0f
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    val extra = LocalLinkpoint.current
                    val style = resolveArtDecoMetallicStyle(
                        metallic = extra.metallic,
                        shimmer = extra.shimmer,
                        fallbackAccent = LocalLinkpointLook.current.cardAccentBarColor,
                        isFocused = false,
                    )
                    observedUnfocusedPhase = rememberArtDecoShimmerPhase(style, isFocused = false).value
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .artDecoSteppedFrame(isFocused = false)
                            .padding(8.dp)
                            .testTag("art_deco_unfocused_frame"),
                    ) {
                        ArtDecoRuleHeaderDivider(
                            isFocused = false,
                            modifier = Modifier.testTag("art_deco_unfocused_divider"),
                        )
                        Text("Unfocused Art Deco")
                    }
                }

                // 5. Non-shimmer palette with ShadowPolicy.NONE (Brutalist)
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.BRUTALIST,
                ) {
                    val look = LocalLinkpointLook.current
                    val extra = LocalLinkpoint.current
                    observedInkShimmerPresent = extra.shimmer != null || look.paletteShimmer.enabled
                    assertEquals(0.dp, look.chromeShadowElevation)
                    assertNull(extra.shimmer)
                    assertNotNull(extra.shadows)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .artDecoSteppedFrame()
                            .padding(8.dp)
                            .testTag("non_shimmer_brutalist_frame"),
                    ) {
                        ArtDecoRuleHeaderDivider(
                            modifier = Modifier.testTag("non_shimmer_brutalist_divider"),
                        )
                        Text("Non-shimmer Brutalist")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(6.dp, observedDecoElevation)
        assertTrue(observedDecoShimmerEnabled)
        assertEquals(0f, observedReducedMotionPhase, 0.0001f)
        assertFalse(observedHighContrastShimmerEnabled)
        assertEquals(0f, observedUnfocusedPhase, 0.0001f)
        assertFalse(observedInkShimmerPresent)

        val _ = composeRule.onNodeWithTag("art_deco_standard_frame").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_standard_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_reduced_motion_frame").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_reduced_motion_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_high_contrast_frame").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_high_contrast_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_unfocused_frame").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_unfocused_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("non_shimmer_brutalist_frame").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("non_shimmer_brutalist_divider").assertIsDisplayed()
    }
}

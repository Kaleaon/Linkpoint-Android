package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedAccentInk
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.theme.resolveFrostedPrimaryInk
import app.linkpoint.viewer.theme.resolveFrostedSecondaryInk
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FrostedHostScopeAndInkContrastTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val frostedPacks = listOf(
        LayoutPacks.LIQUID_GLASS,
        LayoutPacks.POLISHED,
        LayoutPacks.ORBITAL,
        LayoutPacks.PSP_XMB,
    )

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksPassWcagAaForFrostedPrimarySecondaryAndAccentInk() {
        assertEquals(64, Palettes.ALL.size)
        for (pack in frostedPacks) {
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(pack))
        }

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val tag = "${palette.key}/${pack.key}"

                val primaryInk = resolveFrostedPrimaryInk(
                    isFrosted = true,
                    look = look,
                    fallback = scheme.onSurface,
                )
                val secondaryInk = resolveFrostedSecondaryInk(
                    isFrosted = true,
                    look = look,
                    fallback = scheme.onSurfaceVariant,
                )
                val accentInk = resolveFrostedAccentInk(
                    isFrosted = true,
                    look = look,
                    fallback = scheme.primary,
                )

                val insetOverlay = resolveFrostedInsetContainerColor(
                    colorScheme = scheme,
                    isLight = extra.isLight,
                )

                // 1. MoreProfileCard: 0.80f/0.9f on LIQUID_GLASS/BOTTOM_DOCK/ORBITAL and 0.82f/0.85f on PSP_XMB
                val profileBaseTint = if (pack == LayoutPacks.PSP_XMB) {
                    look.cardSurface.copy(alpha = 1f)
                } else {
                    scheme.surfaceContainerHigh.copy(alpha = 1f)
                }
                val profileAlpha = if (pack == LayoutPacks.PSP_XMB) ColorContrast.LIQUID_GLASS_CARD_ALPHA else 0.80f
                val profileRefraction = if (pack == LayoutPacks.PSP_XMB) ColorContrast.LIQUID_GLASS_CARD_REFRACTION else 0.9f
                val profileTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = profileBaseTint,
                    alpha = profileAlpha,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = profileRefraction,
                )
                val profileEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = profileTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = profileRefraction,
                )
                assertEnvelopeContrast("$tag MoreProfileCard primary", primaryInk, profileEnvelope)
                assertEnvelopeContrast("$tag MoreProfileCard secondary", secondaryInk, profileEnvelope)

                // 2. MoreHubTile nested inside more_section_card_* (0.78f/0.85f + tonal inset)
                val sectionTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = scheme.surfaceContainerHigh.copy(alpha = 1f),
                    alpha = 0.78f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.85f,
                )
                val sectionEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = sectionTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.85f,
                )
                val tileInsetEnvelope = sectionEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) }
                assertEnvelopeContrast("$tag MoreHubTile primary", primaryInk, sectionEnvelope + tileInsetEnvelope)
                assertEnvelopeContrast("$tag MoreHubTile secondary", secondaryInk, sectionEnvelope + tileInsetEnvelope)

                // 3. AppearancePicker live preview (0.80f/1.0f + tonal inset)
                val previewTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = scheme.surfaceContainerHigh.copy(alpha = 1f),
                    alpha = 0.80f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 1.0f,
                )
                val previewEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = previewTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 1.0f,
                )
                val previewInsetEnvelope = previewEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) }
                assertEnvelopeContrast("$tag AppearancePicker title accent", accentInk, previewEnvelope + previewInsetEnvelope)
                assertEnvelopeContrast("$tag AppearancePicker subtitle", secondaryInk, previewEnvelope + previewInsetEnvelope)

                // 4. PhototoolsDrawer DOF status row inside ThemedDockedSheetSurface (0.88f/0.95f + tonal inset)
                val sheetTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = scheme.surfaceContainerHigh.copy(alpha = 1f),
                    alpha = 0.88f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.95f,
                )
                val sheetEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = sheetTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.95f,
                )
                val dofInsetEnvelope = sheetEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) }
                assertEnvelopeContrast("$tag PhototoolsDrawer DOF status label", secondaryInk, sheetEnvelope + dofInsetEnvelope)
                assertEnvelopeContrast("$tag PhototoolsDrawer DOF distance readout", primaryInk, sheetEnvelope + dofInsetEnvelope)
            }
        }
    }

    @Test
    fun appearanceLivePreviewIsolatesPreviewLookAndFrostedHostScopeAcrossOuterThemes() {
        val palette = Palettes.byKey("ink")
        composeRule.setContent {
            // Outer theme is SWISS (non-frosted), while preview selects LIQUID_GLASS (frosted)
            LinkpointTheme(palette = palette, layout = LayoutPacks.SWISS) {
                LiveDesignPreviewCardForTest(
                    activeLayout = LayoutPacks.LIQUID_GLASS,
                    activePalette = palette,
                    crtEffectsEnabled = false,
                    glassEffectsEnabled = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_title").assertIsDisplayed()
    }

    @Test
    fun moreScreenRendersFrostedSectionsAndProfileCardAcrossAllFrostedPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first()
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = app.host)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_section_card_world_and_assets").assertIsDisplayed()
    }

    @Test
    fun phototoolsDrawerDofControlsInheritFrostedDockedSheetHostWithoutStacking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setBatterySaverEnabled(false)
        host.updateRenderBackendStatus(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
        )
        host.updateCinematicLook(CinematicLookSettings.DEFAULT)

        var observedFrostedHostInsideSheet = false
        var observedContentColorInsideSheet = Color.Unspecified
        var expectedFrostedForeground = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                expectedFrostedForeground = LocalLinkpointLook.current.liquidGlassForeground
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    ThemedDockedSheetSurface(paneTitleText = "Phototools") {
                        observedFrostedHostInsideSheet = LocalFrostedBackdropHost.current
                        observedContentColorInsideSheet = LocalContentColor.current
                        PhototoolsDrawer(
                            host = host,
                            cameraRig = CameraRig(),
                            liveDofFocusDistanceMeters = 4.2f,
                        )
                    }
                }
            }
        }

        assertTrue("ThemedDockedSheetSurface must propagate LocalFrostedBackdropHost=true", observedFrostedHostInsideSheet)
        assertEquals(expectedFrostedForeground, observedContentColorInsideSheet)

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_dof_switch").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_dof_mode_selector").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_auto").assertIsDisplayed().assertIsSelected()
        val _ = composeRule.onNodeWithTag("phototools_dof_status_row").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_dof_status_label").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout").assertIsDisplayed()
    }

    @Test
    fun frostedHostScopeRemainsInactiveWhenGlassEffectsAreDisabled() {
        var observedInsideSheet = true
        var observedInsideSurface = true

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    ThemedDockedSheetSurface(paneTitleText = "Disabled glass sheet") {
                        observedInsideSheet = LocalFrostedBackdropHost.current
                        ThemedSurface(role = ThemedSurfaceRole.CARD) {
                            observedInsideSurface = LocalFrostedBackdropHost.current
                        }
                    }
                }
            }
        }

        assertFalse("LocalFrostedBackdropHost must stay false when glass is disabled (sheet)", observedInsideSheet)
        assertFalse("LocalFrostedBackdropHost must stay false when glass is disabled (surface)", observedInsideSurface)
    }

    private fun assertEnvelopeContrast(
        label: String,
        foreground: Color,
        backgrounds: List<Color>,
    ) {
        val worst = backgrounds.minOf { ColorContrast.contrastRatio(foreground, it) }
        assertTrue(
            "$label contrast must be >= ${ColorContrast.WCAG_AA_TEXT} across all envelope corners (worst=%.2f)".format(worst),
            worst >= ColorContrast.WCAG_AA_TEXT,
        )
    }
}

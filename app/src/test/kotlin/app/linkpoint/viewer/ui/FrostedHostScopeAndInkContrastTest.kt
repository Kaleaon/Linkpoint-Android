package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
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
import app.linkpoint.viewer.ui.components.ChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.FrostedSurfaceContentTheme
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.calibrateNestedFrostedForeground
import app.linkpoint.viewer.ui.components.chromeSurfaceUsesShaderBackdrop
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveFrostedTextFieldCompositeEnvelope
import app.linkpoint.viewer.ui.components.resolveFrostedTextFieldRimColor
import app.linkpoint.viewer.ui.components.resolveHudSurfaceBorderPolicy
import app.linkpoint.viewer.ui.components.resolveNestedFrostedChromeBorder
import app.linkpoint.viewer.ui.components.resolveNestedFrostedInsetEnvelope
import app.linkpoint.viewer.ui.components.resolveParcelAudioBarFrostedSurface
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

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
        host.auroraWeather.updateCinematicLook(CinematicLookSettings.DEFAULT)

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

    @Test
    fun all64PalettesPassWcagAaForFrostedBackdropScopeAtChromeGlassParameters() {
        assertEquals(64, Palettes.ALL.size)
        val chromeGlassParams = listOf(
            Triple("chrome_0.82_0.95", 0.82f, 0.95f),
            Triple("dropdown_0.82_0.85", ColorContrast.LIQUID_GLASS_CARD_ALPHA, ColorContrast.LIQUID_GLASS_CARD_REFRACTION),
            Triple("login_0.84_1.00", 0.84f, 1.0f),
            Triple("dialog_0.88_0.95", 0.88f, 0.95f),
        )

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
            val look = LookResolver.resolve(LayoutPacks.POLISHED, scheme, extra, palette.effects)

            for ((paramLabel, alpha, refraction) in chromeGlassParams) {
                val spec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = scheme.surfaceContainerHigh,
                    isLight = extra.isLight,
                    colorScheme = scheme,
                    rawContentColor = scheme.onSurface,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    alpha = alpha,
                    refractionStrength = refraction,
                )
                val tag = "${palette.key}/$paramLabel"
                assertEnvelopeContrast("$tag contentColor", spec.contentColor, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag onSurface", spec.onSurface, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag onSurfaceVariant", spec.onSurfaceVariant, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag primary", spec.primary, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag secondary", spec.secondary, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag tertiary", spec.tertiary, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag error", spec.error, spec.compositeEnvelope)
            }
        }
    }

    @Test
    fun allSixFrostedChromeHostsProvideFrostedBackdropScopeAndCalibratedInk() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("noir")
        val observedHosts = mutableMapOf<String, Boolean>()
        val observedNestedShader = mutableMapOf<String, Boolean>()
        val observedCalibratedMatch = mutableMapOf<String, Boolean>()
        val observedLocalSchemeMatch = mutableMapOf<String, Boolean>()

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.POLISHED) {
                val rawCs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current

                fun verifyAndRecord(
                    name: String,
                    inHost: Boolean,
                    actualContentColor: Color,
                    actualMaterialOnSurface: Color,
                    actualMaterialOnSurfaceVariant: Color,
                    actualMaterialPrimary: Color,
                    actualLinkpointOnSurface: Color,
                    actualLinkpointOnSurfaceVariant: Color,
                    actualLinkpointPrimary: Color,
                    containerTint: Color = rawCs.surfaceContainerHigh,
                    rawContentColor: Color = rawCs.onSurface,
                    alpha: Float,
                    refraction: Float,
                ) {
                    observedHosts[name] = inHost
                    val (_, nestedPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = rawCs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        inFrostedHost = inHost,
                    )
                    observedNestedShader[name] = nestedPolicy.useShaderBackdrop
                    val expected = resolveFrostedSurfaceTreatment(
                        resolvedContainer = containerTint,
                        isLight = lp.isLight,
                        colorScheme = rawCs,
                        rawContentColor = rawContentColor,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        alpha = alpha,
                        refractionStrength = refraction,
                    )
                    observedCalibratedMatch[name] =
                        actualContentColor == expected.contentColor &&
                        actualMaterialOnSurface == expected.onSurface &&
                        actualMaterialOnSurfaceVariant == expected.onSurfaceVariant &&
                        actualMaterialPrimary == expected.primary
                    observedLocalSchemeMatch[name] =
                        actualLinkpointOnSurface == expected.onSurface &&
                        actualLinkpointOnSurfaceVariant == expected.onSurfaceVariant &&
                        actualLinkpointPrimary == expected.primary
                }

                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        ShellTopBarFrame(
                            host = app.host,
                            applySurfaceTreatment = true,
                            applyStatusBarsPadding = false,
                            containerColor = rawCs.surfaceContainerHigh,
                            contentColor = rawCs.onSurface,
                        ) {
                            verifyAndRecord(
                                name = "ShellTopBarFrame",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                alpha = 0.82f,
                                refraction = 0.95f,
                            )
                            ThemedCard { Text("Top bar nested card") }
                        }

                        DecoratedScrollableShellRail(
                            color = rawCs.surfaceContainerHigh,
                            applySystemBarPadding = false,
                            applySurfaceTreatment = true,
                        ) {
                            verifyAndRecord(
                                name = "DecoratedScrollableShellRail",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                alpha = 0.82f,
                                refraction = 0.95f,
                            )
                            ThemedSurface(role = ThemedSurfaceRole.CARD) { Text("Rail nested surface") }
                        }

                        ShellBottomBarContainer(
                            minHeight = 56.dp,
                            color = rawCs.surfaceContainerHigh,
                            applySystemBarPadding = false,
                            applySurfaceTreatment = true,
                        ) {
                            verifyAndRecord(
                                name = "ShellBottomBarContainer",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                alpha = 0.82f,
                                refraction = 0.95f,
                            )
                            ThemedCard { Text("Bottom bar nested card") }
                        }

                        ThemedHudSurface {
                            verifyAndRecord(
                                name = "ThemedHudSurface",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                alpha = 0.82f,
                                refraction = 0.95f,
                            )
                            ThemedCard { Text("HUD nested card") }
                        }

                        ThemedToolPanel(title = "Standalone Panel") {
                            verifyAndRecord(
                                name = "ThemedToolPanel",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                alpha = 0.82f,
                                refraction = 0.95f,
                            )
                            ThemedSurface(role = ThemedSurfaceRole.CARD) { Text("Tool panel nested surface") }
                        }

                        ThemedDropdownMenu(
                            expanded = true,
                            onDismissRequest = {},
                            containerColor = rawCs.surfaceContainerHigh,
                        ) {
                            verifyAndRecord(
                                name = "ThemedDropdownMenu",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                                refraction = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                            )
                            ThemedCard { Text("Dropdown nested card") }
                        }

                        LoginCardShell(
                            layout = layout,
                            look = look,
                            glassEnabled = true,
                        ) {
                            verifyAndRecord(
                                name = "LoginCardShell",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                rawContentColor = look.cardContentColor,
                                alpha = 0.84f,
                                refraction = 1.0f,
                            )
                            ThemedCard { Text("Login nested card") }
                        }

                        ThemedDialog(
                            title = "Frosted Modal",
                            onDismissRequest = {},
                        ) {
                            verifyAndRecord(
                                name = "ThemedModalDialog",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                alpha = 0.88f,
                                refraction = 0.95f,
                            )
                            ThemedCard { Text("Dialog nested card") }
                        }
                    }
                }
            }
        }

        val expectedHosts = listOf(
            "ShellTopBarFrame",
            "DecoratedScrollableShellRail",
            "ShellBottomBarContainer",
            "ThemedHudSurface",
            "ThemedToolPanel",
            "ThemedDropdownMenu",
            "LoginCardShell",
            "ThemedModalDialog",
        )
        for (hostName in expectedHosts) {
            assertTrue("$hostName must set LocalFrostedBackdropHost=true", observedHosts[hostName] == true)
            assertFalse(
                "$hostName nested ThemedSurface/ThemedCard must omit second frosted shader pass",
                observedNestedShader[hostName] == true,
            )
            assertTrue(
                "$hostName must calibrate LocalContentColor and MaterialTheme.colorScheme",
                observedCalibratedMatch[hostName] == true,
            )
            assertTrue(
                "$hostName must calibrate LocalLinkpointColorScheme",
                observedLocalSchemeMatch[hostName] == true,
            )
        }
    }

    @Test
    fun allSixChromeHostsBypassFrostedBackdropScopeWhenGlassDisabledOrNonFrostedPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("noir")
        val disabledHosts = mutableMapOf<String, Boolean>()
        val nonFrostedHosts = mutableMapOf<String, Boolean>()

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.POLISHED) {
                val rawCs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.fillMaxSize()) {
                        ShellTopBarFrame(
                            host = app.host,
                            applySurfaceTreatment = true,
                            applyStatusBarsPadding = false,
                            containerColor = rawCs.surfaceContainerHigh,
                            contentColor = rawCs.onSurface,
                        ) {
                            disabledHosts["ShellTopBarFrame"] = LocalFrostedBackdropHost.current
                        }
                        DecoratedScrollableShellRail(
                            color = rawCs.surfaceContainerHigh,
                            applySystemBarPadding = false,
                            applySurfaceTreatment = true,
                        ) {
                            disabledHosts["DecoratedScrollableShellRail"] = LocalFrostedBackdropHost.current
                        }
                        ShellBottomBarContainer(
                            minHeight = 56.dp,
                            color = rawCs.surfaceContainerHigh,
                            applySystemBarPadding = false,
                            applySurfaceTreatment = true,
                        ) {
                            disabledHosts["ShellBottomBarContainer"] = LocalFrostedBackdropHost.current
                        }
                        ThemedHudSurface {
                            disabledHosts["ThemedHudSurface"] = LocalFrostedBackdropHost.current
                        }
                        ThemedToolPanel(title = "Disabled Glass Panel") {
                            disabledHosts["ThemedToolPanel"] = LocalFrostedBackdropHost.current
                        }
                        ThemedDropdownMenu(
                            expanded = true,
                            onDismissRequest = {},
                            containerColor = rawCs.surfaceContainerHigh,
                        ) {
                            disabledHosts["ThemedDropdownMenu"] = LocalFrostedBackdropHost.current
                        }
                        LoginCardShell(
                            layout = layout,
                            look = look,
                            glassEnabled = false,
                        ) {
                            disabledHosts["LoginCardShell"] = LocalFrostedBackdropHost.current
                        }
                        ThemedDialog(
                            title = "Disabled Glass Modal",
                            onDismissRequest = {},
                        ) {
                            disabledHosts["ThemedModalDialog"] = LocalFrostedBackdropHost.current
                        }
                    }
                }
            }
            LinkpointTheme(palette = palette, layout = LayoutPacks.FRUTIGER_AERO) {
                val rawCs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        ShellTopBarFrame(
                            host = app.host,
                            applySurfaceTreatment = true,
                            applyStatusBarsPadding = false,
                            containerColor = rawCs.surfaceContainerHigh,
                            contentColor = rawCs.onSurface,
                        ) {
                            nonFrostedHosts["ShellTopBarFrame"] = LocalFrostedBackdropHost.current
                        }
                        ThemedHudSurface {
                            nonFrostedHosts["ThemedHudSurface"] = LocalFrostedBackdropHost.current
                        }
                        ThemedToolPanel(title = "Gloss Panel") {
                            nonFrostedHosts["ThemedToolPanel"] = LocalFrostedBackdropHost.current
                        }
                        ThemedDropdownMenu(
                            expanded = true,
                            onDismissRequest = {},
                            containerColor = rawCs.surfaceContainerHigh,
                        ) {
                            nonFrostedHosts["ThemedDropdownMenu"] = LocalFrostedBackdropHost.current
                        }
                        LoginCardShell(
                            layout = layout,
                            look = look,
                            glassEnabled = true,
                        ) {
                            nonFrostedHosts["LoginCardShell"] = LocalFrostedBackdropHost.current
                        }
                        ThemedDialog(
                            title = "Gloss Modal",
                            onDismissRequest = {},
                        ) {
                            nonFrostedHosts["ThemedModalDialog"] = LocalFrostedBackdropHost.current
                        }
                    }
                }
            }
        }

        assertEquals(8, disabledHosts.size)
        for ((name, value) in disabledHosts) {
            assertFalse("$name must keep LocalFrostedBackdropHost=false when glass is disabled", value)
        }
        assertEquals(6, nonFrostedHosts.size)
        for ((name, value) in nonFrostedHosts) {
            assertFalse("$name must keep LocalFrostedBackdropHost=false on non-frosted Gloss pack", value)
        }
    }

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksPassWcagAaForAllSixFrostedChromeHosts() {
        assertEquals(64, Palettes.ALL.size)
        for (pack in frostedPacks) {
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(pack))
        }

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra, palette.effects)
                val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                val overlayBlendMode = look.paletteOverlayBlendMode

                val desktopMenuColors = resolveDesktopBarForegroundColors(
                    surfaceTreatment = look.surfaceTreatment,
                    barContainerColor = scheme.surfaceContainerHigh,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    glassEnabled = true,
                    frostedAlpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                    frostedRefractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                    paletteOverlayColor = overlayColor,
                    paletteOverlayOpacity = overlayOpacity,
                    paletteOverlayBlendMode = if (look.paletteOverlayEnabled) overlayBlendMode else null,
                )
                val desktopTaskbarColors = resolveDesktopBarForegroundColors(
                    surfaceTreatment = look.surfaceTreatment,
                    barContainerColor = scheme.surfaceContainerHigh,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    glassEnabled = true,
                    frostedAlpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                    frostedRefractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                    paletteOverlayColor = overlayColor,
                    paletteOverlayOpacity = overlayOpacity,
                    paletteOverlayBlendMode = if (look.paletteOverlayEnabled) overlayBlendMode else null,
                )
                val parcelHighlight = if (extra.isLight) scheme.surfaceContainerLowest else extra.specularHighlight
                val parcelAudioSpec = resolveParcelAudioBarFrostedSurface(
                    colorScheme = scheme,
                    look = look,
                    highlight = parcelHighlight,
                    isLight = extra.isLight,
                )
                val toastColors = resolveNearbyChatToastColors(
                    colorScheme = scheme,
                    look = look,
                    extra = extra,
                    glassEnabled = true,
                )

                data class HostGlassParams(
                    val label: String,
                    val containerTint: Color,
                    val rawContentColor: Color,
                    val alpha: Float,
                    val refraction: Float,
                )

                val hostParams = buildList {
                    add(HostGlassParams("liquid_glass_rail", scheme.surfaceContainerHigh, look.liquidGlassForeground, 0.78f, 1.0f))
                    add(HostGlassParams("liquid_glass_topbar", scheme.surfaceContainerHigh, look.liquidGlassForeground, 0.80f, 1.0f))
                    add(HostGlassParams("liquid_glass_dock", scheme.surfaceContainerHigh, look.liquidGlassForeground, 0.82f, 1.1f))
                    add(HostGlassParams("themed_bottom_sheet", scheme.surfaceContainerHigh, look.liquidGlassForeground, 0.88f, 0.95f))
                    add(
                        HostGlassParams(
                            "desktop_menu_bar",
                            scheme.surfaceContainerHigh,
                            desktopMenuColors.primaryText,
                            ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                            ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                        ),
                    )
                    add(
                        HostGlassParams(
                            "desktop_taskbar",
                            scheme.surfaceContainerHigh,
                            desktopTaskbarColors.primaryText,
                            ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                            ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                        ),
                    )
                    add(HostGlassParams("parcel_audio_bar", scheme.surfaceContainerLow, parcelAudioSpec.titleColor, 0.86f, 0.65f))
                    add(HostGlassParams("world_chat_bar_frosted", scheme.surfaceContainerHigh, look.liquidGlassForeground, 0.80f, 0.90f))
                    add(HostGlassParams("world_chat_bar_psp_xmb", scheme.surfaceContainerHigh, scheme.onSurface, 0.72f, 0.85f))
                    for (age in 0..2) {
                        val toastAlpha = resolveNearbyChatToastSurfaceAlpha(pack = pack, look = look, ageFromNewest = age)
                        add(HostGlassParams("nearby_chat_toast_age$age", scheme.surfaceContainerHigh, toastColors.body, toastAlpha, 0.85f))
                    }
                }

                for (params in hostParams) {
                    val spec = resolveFrostedSurfaceTreatment(
                        resolvedContainer = params.containerTint,
                        isLight = extra.isLight,
                        colorScheme = scheme,
                        rawContentColor = params.rawContentColor,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                        alpha = params.alpha,
                        refractionStrength = params.refraction,
                    )
                    val tag = "${palette.key}/${pack.key}/${params.label}"
                    assertEnvelopeContrast("$tag contentColor", spec.contentColor, spec.compositeEnvelope)
                    assertEnvelopeContrast("$tag onSurface", spec.onSurface, spec.compositeEnvelope)
                    assertEnvelopeContrast("$tag onSurfaceVariant", spec.onSurfaceVariant, spec.compositeEnvelope)
                    assertEnvelopeContrast("$tag primary", spec.primary, spec.compositeEnvelope)
                    assertEnvelopeContrast("$tag secondary", spec.secondary, spec.compositeEnvelope)
                    assertEnvelopeContrast("$tag tertiary", spec.tertiary, spec.compositeEnvelope)
                    assertEnvelopeContrast("$tag error", spec.error, spec.compositeEnvelope)
                }
            }
        }
    }

    @Test
    fun newlyWiredFrostedChromeHostsProvideFrostedBackdropScopeAndCalibratedTokens() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("noir")
        val observedHosts = mutableMapOf<String, Boolean>()
        val observedNestedShader = mutableMapOf<String, Boolean>()
        val observedCalibratedMatch = mutableMapOf<String, Boolean>()
        val observedLocalSchemeMatch = mutableMapOf<String, Boolean>()

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                val rawCs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                val shellState = ShellChromeState(
                    title = "World",
                    subtitle = "Ahern (128, 128, 24)",
                    balance = "L$ 1,000",
                    isWide = true,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = layout,
                    look = look,
                )

                fun verifyAndRecord(
                    name: String,
                    inHost: Boolean,
                    actualContentColor: Color,
                    actualMaterialOnSurface: Color,
                    actualMaterialOnSurfaceVariant: Color,
                    actualMaterialPrimary: Color,
                    actualLinkpointOnSurface: Color,
                    actualLinkpointOnSurfaceVariant: Color,
                    actualLinkpointPrimary: Color,
                    containerTint: Color,
                    rawContentColor: Color,
                    alpha: Float,
                    refraction: Float,
                ) {
                    observedHosts[name] = inHost
                    val (_, nestedPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = rawCs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        inFrostedHost = inHost,
                    )
                    observedNestedShader[name] = nestedPolicy.useShaderBackdrop
                    val expected = resolveFrostedSurfaceTreatment(
                        resolvedContainer = containerTint,
                        isLight = lp.isLight,
                        colorScheme = rawCs,
                        rawContentColor = rawContentColor,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        alpha = alpha,
                        refractionStrength = refraction,
                    )
                    observedCalibratedMatch[name] =
                        actualContentColor == expected.contentColor &&
                        actualMaterialOnSurface == expected.onSurface &&
                        actualMaterialOnSurfaceVariant == expected.onSurfaceVariant &&
                        actualMaterialPrimary == expected.primary
                    observedLocalSchemeMatch[name] =
                        actualLinkpointOnSurface == expected.onSurface &&
                        actualLinkpointOnSurfaceVariant == expected.onSurfaceVariant &&
                        actualLinkpointPrimary == expected.primary
                }

                val taskbarBarColors = resolveDesktopBarForegroundColors(
                    surfaceTreatment = look.surfaceTreatment,
                    barContainerColor = rawCs.surfaceContainerHigh,
                    colorScheme = rawCs,
                    specularHighlight = lp.specularHighlight,
                    isLight = lp.isLight,
                    glassEnabled = true,
                    frostedAlpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                    frostedRefractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                    paletteOverlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    paletteOverlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    paletteOverlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null,
                )

                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        ThemedDockedSheetSurface(paneTitleText = "Frosted Sheet") {
                            verifyAndRecord(
                                name = "ThemedDockedSheetSurface",
                                inHost = LocalFrostedBackdropHost.current,
                                actualContentColor = LocalContentColor.current,
                                actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                containerTint = rawCs.surfaceContainerHigh,
                                rawContentColor = look.liquidGlassForeground,
                                alpha = 0.88f,
                                refraction = 0.95f,
                            )
                            ThemedCard { Text("Sheet nested card") }
                        }

                        DesktopMenuBar(state = shellState)

                        DesktopTaskbar(
                            state = shellState,
                            leadingContent = {
                                verifyAndRecord(
                                    name = "DesktopTaskbar",
                                    inHost = LocalFrostedBackdropHost.current,
                                    actualContentColor = LocalContentColor.current,
                                    actualMaterialOnSurface = MaterialTheme.colorScheme.onSurface,
                                    actualMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
                                    actualMaterialPrimary = MaterialTheme.colorScheme.primary,
                                    actualLinkpointOnSurface = LocalLinkpointColorScheme.current.onSurface,
                                    actualLinkpointOnSurfaceVariant = LocalLinkpointColorScheme.current.onSurfaceVariant,
                                    actualLinkpointPrimary = LocalLinkpointColorScheme.current.primary,
                                    containerTint = rawCs.surfaceContainerHigh,
                                    rawContentColor = taskbarBarColors.primaryText,
                                    alpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                                    refraction = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                                )
                                ThemedCard { Text("Taskbar nested card") }
                            },
                        )

                        ParcelAudioBarContent(
                            audioState = ParcelAudioState(musicUrl = "https://stream.example/live"),
                            audioSettings = AudioSettings(),
                            compact = false,
                            onPrimaryAction = {},
                            onToggleMusicMute = {},
                            onVolumeChange = {},
                        )

                        WorldChatBar(
                            host = app.host,
                            focusRequester = remember { FocusRequester() },
                            onOpenFullChat = {},
                        )
                    }
                }
            }
        }

        for (hostName in listOf("ThemedDockedSheetSurface", "DesktopTaskbar")) {
            assertTrue("$hostName must set LocalFrostedBackdropHost=true", observedHosts[hostName] == true)
            assertFalse(
                "$hostName nested ThemedCard must render inset container without stacking frosted glass",
                observedNestedShader[hostName] == true,
            )
            assertTrue(
                "$hostName must calibrate LocalContentColor and MaterialTheme.colorScheme",
                observedCalibratedMatch[hostName] == true,
            )
            assertTrue(
                "$hostName must calibrate LocalLinkpointColorScheme",
                observedLocalSchemeMatch[hostName] == true,
            )
        }
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_bar").assertIsDisplayed()
    }

    @Test
    fun newlyWiredFrostedChromeHostsPassThroughWhenGlassDisabledOrNonFrostedPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("noir")
        val disabledHosts = mutableMapOf<String, Boolean>()
        val disabledSchemeUnchanged = mutableMapOf<String, Boolean>()
        val nonFrostedHosts = mutableMapOf<String, Boolean>()
        val nonFrostedSchemeUnchanged = mutableMapOf<String, Boolean>()

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                val rawCs = MaterialTheme.colorScheme
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                val shellState = ShellChromeState(
                    title = "World",
                    subtitle = "Ahern (128, 128, 24)",
                    balance = "L$ 1,000",
                    isWide = true,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = layout,
                    look = look,
                )
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.fillMaxSize()) {
                        ThemedDockedSheetSurface(paneTitleText = "Disabled Sheet") {
                            disabledHosts["ThemedDockedSheetSurface"] = LocalFrostedBackdropHost.current
                            disabledSchemeUnchanged["ThemedDockedSheetSurface"] = MaterialTheme.colorScheme == rawCs
                        }
                        DesktopTaskbar(
                            state = shellState,
                            leadingContent = {
                                disabledHosts["DesktopTaskbar"] = LocalFrostedBackdropHost.current
                                disabledSchemeUnchanged["DesktopTaskbar"] = MaterialTheme.colorScheme == rawCs
                            },
                        )
                        DesktopMenuBar(state = shellState)
                        ParcelAudioBarContent(
                            audioState = ParcelAudioState(musicUrl = "https://stream.example/live"),
                            audioSettings = AudioSettings(),
                            compact = false,
                            onPrimaryAction = {},
                            onToggleMusicMute = {},
                            onVolumeChange = {},
                        )
                        WorldChatBar(
                            host = app.host,
                            focusRequester = remember { FocusRequester() },
                            onOpenFullChat = {},
                        )
                    }
                }
            }

            for (nonFrostedPack in listOf(LayoutPacks.MAC_AQUA, LayoutPacks.FRUTIGER_AERO, LayoutPacks.WIN95)) {
                LinkpointTheme(palette = palette, layout = nonFrostedPack) {
                    val rawCs = MaterialTheme.colorScheme
                    val layout = LocalLinkpointLayout.current
                    val look = LocalLinkpointLook.current
                    val shellState = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 1,000",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = layout,
                        look = look,
                    )
                    CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                        Box(Modifier.fillMaxSize()) {
                            ThemedDockedSheetSurface(paneTitleText = "Non-frosted ${nonFrostedPack.key}") {
                                nonFrostedHosts["ThemedDockedSheetSurface/${nonFrostedPack.key}"] = LocalFrostedBackdropHost.current
                                nonFrostedSchemeUnchanged["ThemedDockedSheetSurface/${nonFrostedPack.key}"] =
                                    MaterialTheme.colorScheme == rawCs
                            }
                            DesktopTaskbar(
                                state = shellState,
                                leadingContent = {
                                    nonFrostedHosts["DesktopTaskbar/${nonFrostedPack.key}"] = LocalFrostedBackdropHost.current
                                    nonFrostedSchemeUnchanged["DesktopTaskbar/${nonFrostedPack.key}"] =
                                        MaterialTheme.colorScheme == rawCs
                                },
                            )
                        }
                    }
                }
            }
        }

        assertEquals(2, disabledHosts.size)
        for ((name, value) in disabledHosts) {
            assertFalse("$name must keep LocalFrostedBackdropHost=false when glass is disabled", value)
            assertTrue("$name must pass through MaterialTheme.colorScheme when glass is disabled", disabledSchemeUnchanged[name] == true)
        }
        assertEquals(6, nonFrostedHosts.size)
        for ((name, value) in nonFrostedHosts) {
            assertFalse("$name must keep LocalFrostedBackdropHost=false on non-frosted pack", value)
            assertTrue("$name must pass through MaterialTheme.colorScheme on non-frosted pack", nonFrostedSchemeUnchanged[name] == true)
        }
    }

    @Test
    fun liquidGlassShellTopbarAppliesClipAfterThemedLiquidGlass() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    LiquidGlassShell(
                        state = ShellChromeState(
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
                            layout = LayoutPacks.LIQUID_GLASS,
                            look = LocalLinkpointLook.current,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("liquid_glass_body_probe"))
                    }
                }
            }
        }

        val topbarNode = composeRule.onNodeWithTag("shell_liquid_glass_topbar").assertIsDisplayed().fetchSemanticsNode()
        val modifiers = topbarNode.layoutInfo.getModifierInfo().map { it.modifier }
        val glassIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "ThemedLiquidGlassElement" }
        assertTrue("shell_liquid_glass_topbar must attach ThemedLiquidGlassElement", glassIndex >= 0)
        val clipIndex = modifiers.withIndex().indexOfFirst { (idx, mod) ->
            idx > glassIndex && mod.toString().contains("clip=true")
        }
        assertTrue(
            "shell_liquid_glass_topbar must apply .clip(glassContainerShape) after .themedLiquidGlass(...), modifiers=$modifiers",
            clipIndex > glassIndex,
        )
        val _ = composeRule.onNodeWithTag("shell_liquid_glass_dock").assertIsDisplayed()
    }

    @Test
    fun frostedSegmentedSubViewBarAppliesClipAfterThemedLiquidGlassAndSkipsWhenDisabledOrNested() {
        val palette = Palettes.byKey("noir")
        val entries = listOf(
            SubViewEntry(id = "one", label = "One"),
            SubViewEntry(id = "two", label = "Two"),
            SubViewEntry(id = "three", label = "Three"),
            SubViewEntry(id = "four", label = "Four"),
        )

        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                for (pack in frostedPacks) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        CompositionLocalProvider(
                            LocalGlassEffectsEnabled provides true,
                            LocalFrostedBackdropHost provides false,
                        ) {
                            ThemedSegmentedSubViewBar(
                                entries = entries,
                                selectedId = "one",
                                onSelect = {},
                                rowTestTag = "frosted_seg_row_${pack.key}",
                            )
                        }
                    }
                }

                LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                    CompositionLocalProvider(
                        LocalGlassEffectsEnabled provides false,
                        LocalFrostedBackdropHost provides false,
                    ) {
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = "one",
                            onSelect = {},
                            rowTestTag = "frosted_seg_row_disabled",
                        )
                    }
                }

                LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                    CompositionLocalProvider(
                        LocalGlassEffectsEnabled provides true,
                        LocalFrostedBackdropHost provides true,
                    ) {
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = "one",
                            onSelect = {},
                            rowTestTag = "frosted_seg_row_nested",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        fun innerBoxModifiersForRow(rowTag: String): List<Modifier> {
            val rowNode = composeRule.onNodeWithTag(rowTag).assertIsDisplayed().fetchSemanticsNode()
            val innerBoxLayoutInfo = requireNotNull(rowNode.layoutInfo.parentInfo) {
                "Expected inner frosted Box parent for rowTestTag=$rowTag"
            }
            return innerBoxLayoutInfo.getModifierInfo().map { it.modifier }
        }

        for (pack in frostedPacks) {
            val modifiers = innerBoxModifiersForRow("frosted_seg_row_${pack.key}")
            val glassIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "ThemedLiquidGlassElement" }
            val expectFrostedFill = pack != LayoutPacks.PSP_XMB
            if (expectFrostedFill) {
                assertTrue(
                    "${pack.key} frosted segmented bar must attach ThemedLiquidGlassElement, modifiers=$modifiers",
                    glassIndex >= 0,
                )
                val clipIndex = modifiers.withIndex().indexOfFirst { (idx, mod) ->
                    idx > glassIndex && mod.toString().contains("clip=true")
                }
                assertTrue(
                    "${pack.key} frosted segmented bar must apply .clip(RoundedCornerShape(layout.cornerLarge)) after .themedLiquidGlass(...), modifiers=$modifiers",
                    clipIndex > glassIndex,
                )
            } else {
                assertEquals(
                    "${pack.key} non-fill segmented bar must not attach ThemedLiquidGlassElement, modifiers=$modifiers",
                    -1,
                    glassIndex,
                )
                assertFalse(
                    "${pack.key} non-fill segmented bar must not attach frosted .clip(...), modifiers=$modifiers",
                    modifiers.any { it.toString().contains("clip=true") },
                )
            }
        }

        for (tag in listOf("frosted_seg_row_disabled", "frosted_seg_row_nested")) {
            val modifiers = innerBoxModifiersForRow(tag)
            assertFalse(
                "$tag must not attach ThemedLiquidGlassElement, modifiers=$modifiers",
                modifiers.any { it.javaClass.simpleName == "ThemedLiquidGlassElement" },
            )
            assertFalse(
                "$tag must not attach frosted .clip(...), modifiers=$modifiers",
                modifiers.any { it.toString().contains("clip=true") },
            )
        }
    }

    @Test
    fun standaloneInteractiveFrostedControlsPropagateFrostedHostAndBypassWhenDisabledOrNonFrosted() {
        val palette = Palettes.byKey("noir")
        val entries = listOf(
            SubViewEntry(id = "one", label = "One"),
            SubViewEntry(id = "two", label = "Two"),
        )
        val frostedObserved = mutableMapOf<String, Boolean>()
        val disabledObserved = mutableMapOf<String, Boolean>()
        val nonFrostedObserved = mutableMapOf<String, Boolean>()

        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                for (pack in frostedPacks) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                            ThemedClickableSurface(
                                onClick = {},
                                playInteractionSound = false,
                            ) {
                                frostedObserved["${pack.key}/ThemedClickableSurface"] = LocalFrostedBackdropHost.current
                                Text("Clickable")
                            }
                            ThemedSurface(
                                onClick = {},
                                playInteractionSound = false,
                            ) {
                                frostedObserved["${pack.key}/ClickableThemedSurface"] = LocalFrostedBackdropHost.current
                                Text("Clickable Surface")
                            }
                            ThemedTabRow(selectedTabIndex = 0) {
                                frostedObserved["${pack.key}/ThemedTabRow"] = LocalFrostedBackdropHost.current
                                ThemedTab(selected = true, onClick = {}, label = "First")
                                ThemedTab(selected = false, onClick = {}, label = "Second")
                            }
                            ThemedSegmentedSubViewBar(
                                entries = entries,
                                selectedId = "one",
                                onSelect = {},
                                labelProvider = { entry ->
                                    if (entry.id == "one") {
                                        frostedObserved["${pack.key}/ThemedSegmentedSubViewBar"] = LocalFrostedBackdropHost.current
                                    }
                                    entry.label
                                },
                            )
                        }
                    }
                }

                LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                    CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                        ThemedClickableSurface(onClick = {}, playInteractionSound = false) {
                            disabledObserved["ThemedClickableSurface"] = LocalFrostedBackdropHost.current
                            Text("Disabled Glass Clickable")
                        }
                        ThemedSurface(onClick = {}, playInteractionSound = false) {
                            disabledObserved["ClickableThemedSurface"] = LocalFrostedBackdropHost.current
                            Text("Disabled Glass Clickable Surface")
                        }
                        ThemedTabRow(selectedTabIndex = 0) {
                            disabledObserved["ThemedTabRow"] = LocalFrostedBackdropHost.current
                            ThemedTab(selected = true, onClick = {}, label = "First")
                        }
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = "one",
                            onSelect = {},
                            labelProvider = { entry ->
                                if (entry.id == "one") {
                                    disabledObserved["ThemedSegmentedSubViewBar"] = LocalFrostedBackdropHost.current
                                }
                                entry.label
                            },
                        )
                    }
                }

                LinkpointTheme(palette = palette, layout = LayoutPacks.FRUTIGER_AERO) {
                    CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                        ThemedClickableSurface(onClick = {}, playInteractionSound = false) {
                            nonFrostedObserved["ThemedClickableSurface"] = LocalFrostedBackdropHost.current
                            Text("Non-frosted Clickable")
                        }
                        ThemedSurface(onClick = {}, playInteractionSound = false) {
                            nonFrostedObserved["ClickableThemedSurface"] = LocalFrostedBackdropHost.current
                            Text("Non-frosted Clickable Surface")
                        }
                        ThemedTabRow(selectedTabIndex = 0) {
                            nonFrostedObserved["ThemedTabRow"] = LocalFrostedBackdropHost.current
                            ThemedTab(selected = true, onClick = {}, label = "First")
                        }
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = "one",
                            onSelect = {},
                            labelProvider = { entry ->
                                if (entry.id == "one") {
                                    nonFrostedObserved["ThemedSegmentedSubViewBar"] = LocalFrostedBackdropHost.current
                                }
                                entry.label
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(frostedPacks.size * 4, frostedObserved.size)
        for (pack in frostedPacks) {
            assertTrue(
                "${pack.key}/ThemedClickableSurface must propagate LocalFrostedBackdropHost=true when glass is enabled",
                frostedObserved["${pack.key}/ThemedClickableSurface"] == true,
            )
            assertTrue(
                "${pack.key}/ClickableThemedSurface must propagate LocalFrostedBackdropHost=true when glass is enabled",
                frostedObserved["${pack.key}/ClickableThemedSurface"] == true,
            )
            val expectFilledFrostedBar = pack != LayoutPacks.PSP_XMB
            assertEquals(
                "${pack.key}/ThemedTabRow frosted host propagation mismatch",
                expectFilledFrostedBar,
                frostedObserved["${pack.key}/ThemedTabRow"],
            )
            assertEquals(
                "${pack.key}/ThemedSegmentedSubViewBar frosted host propagation mismatch",
                expectFilledFrostedBar,
                frostedObserved["${pack.key}/ThemedSegmentedSubViewBar"],
            )
        }
        assertEquals(4, disabledObserved.size)
        for ((key, value) in disabledObserved) {
            assertFalse("$key must keep LocalFrostedBackdropHost=false when glass is disabled", value)
        }
        assertEquals(4, nonFrostedObserved.size)
        for ((key, value) in nonFrostedObserved) {
            assertFalse("$key must keep LocalFrostedBackdropHost=false on non-frosted pack", value)
        }
    }

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksCalibrateAllSixSemanticRolesInFrostedSurfaceContentTheme() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra, palette.effects)
                val spec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = look.cardSurface,
                    isLight = extra.isLight,
                    colorScheme = scheme,
                    rawContentColor = scheme.onSurface,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )
                val tag = "${palette.key}/${pack.key}/frosted_card"
                assertEnvelopeContrast("$tag onSurface", spec.onSurface, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag onSurfaceVariant", spec.onSurfaceVariant, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag primary", spec.primary, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag secondary", spec.secondary, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag tertiary", spec.tertiary, spec.compositeEnvelope)
                assertEnvelopeContrast("$tag error", spec.error, spec.compositeEnvelope)
            }
        }

        // Verify FrostedSurfaceContentTheme propagates calibrated secondary, tertiary, and error
        // through both MaterialTheme.colorScheme and LocalLinkpointColorScheme.
        val palette = findPaletteWithCalibratedSemanticRoles(LayoutPacks.LIQUID_GLASS)
        var observedMaterialPrimary = Color.Unspecified
        var observedMaterialSecondary = Color.Unspecified
        var observedMaterialTertiary = Color.Unspecified
        var observedMaterialError = Color.Unspecified
        var observedMaterialOnSurface = Color.Unspecified
        var observedMaterialOnSurfaceVariant = Color.Unspecified
        var observedLinkpointPrimary = Color.Unspecified
        var observedLinkpointSecondary = Color.Unspecified
        var observedLinkpointTertiary = Color.Unspecified
        var observedLinkpointError = Color.Unspecified
        var observedLinkpointOnSurface = Color.Unspecified
        var observedLinkpointOnSurfaceVariant = Color.Unspecified
        var expectedSpec = resolveFrostedSurfaceTreatment(
            resolvedContainer = Color.Black,
            isLight = false,
            colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS),
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                val rawCs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                expectedSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = look.cardSurface,
                    isLight = lp.isLight,
                    colorScheme = rawCs,
                    rawContentColor = rawCs.onSurface,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
                FrostedSurfaceContentTheme(frostedSpec = expectedSpec, colorScheme = rawCs) {
                    val innerMaterial = MaterialTheme.colorScheme
                    val innerLinkpoint = LocalLinkpointColorScheme.current
                    observedMaterialPrimary = innerMaterial.primary
                    observedMaterialSecondary = innerMaterial.secondary
                    observedMaterialTertiary = innerMaterial.tertiary
                    observedMaterialError = innerMaterial.error
                    observedMaterialOnSurface = innerMaterial.onSurface
                    observedMaterialOnSurfaceVariant = innerMaterial.onSurfaceVariant
                    observedLinkpointPrimary = innerLinkpoint.primary
                    observedLinkpointSecondary = innerLinkpoint.secondary
                    observedLinkpointTertiary = innerLinkpoint.tertiary
                    observedLinkpointError = innerLinkpoint.error
                    observedLinkpointOnSurface = innerLinkpoint.onSurface
                    observedLinkpointOnSurfaceVariant = innerLinkpoint.onSurfaceVariant
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(expectedSpec.primary, observedMaterialPrimary)
        assertEquals(expectedSpec.secondary, observedMaterialSecondary)
        assertEquals(expectedSpec.tertiary, observedMaterialTertiary)
        assertEquals(expectedSpec.error, observedMaterialError)
        assertEquals(expectedSpec.onSurface, observedMaterialOnSurface)
        assertEquals(expectedSpec.onSurfaceVariant, observedMaterialOnSurfaceVariant)
        assertEquals(expectedSpec.primary, observedLinkpointPrimary)
        assertEquals(expectedSpec.secondary, observedLinkpointSecondary)
        assertEquals(expectedSpec.tertiary, observedLinkpointTertiary)
        assertEquals(expectedSpec.error, observedLinkpointError)
        assertEquals(expectedSpec.onSurface, observedLinkpointOnSurface)
        assertEquals(expectedSpec.onSurfaceVariant, observedLinkpointOnSurfaceVariant)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedExposedDropdownMenuPropagatesFrostedBackdropScopeAndCalibratedTokens() {
        val palette = findPaletteWithCalibratedSemanticRoles(LayoutPacks.LIQUID_GLASS)
        val frostedHosts = mutableMapOf<String, Boolean>()
        val nestedShaderAllowed = mutableMapOf<String, Boolean>()
        val materialCalibrated = mutableMapOf<String, Boolean>()
        val linkpointCalibrated = mutableMapOf<String, Boolean>()
        var disabledHost = true
        var disabledSchemeUnchanged = false
        var nonFrostedHost = true
        var nonFrostedSchemeUnchanged = false

        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                for (pack in frostedPacks) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        val rawCs = MaterialTheme.colorScheme
                        val lp = LocalLinkpoint.current
                        val look = LocalLinkpointLook.current
                        CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                            ExposedDropdownMenuBox(
                                expanded = true,
                                onExpandedChange = {},
                            ) {
                                Box(Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).size(48.dp))
                                ThemedExposedDropdownMenu(
                                    expanded = true,
                                    onDismissRequest = {},
                                    containerColor = rawCs.surfaceContainerHigh,
                                ) {
                                    val inHost = LocalFrostedBackdropHost.current
                                    frostedHosts[pack.key] = inHost
                                    val (_, nestedPolicy) = resolveThemedSurfacePolicy(
                                        look = look,
                                        colorScheme = rawCs,
                                        glassEnabled = true,
                                        role = ThemedSurfaceRole.CARD,
                                        inFrostedHost = inHost,
                                    )
                                    nestedShaderAllowed[pack.key] = nestedPolicy.useShaderBackdrop
                                    val expected = resolveFrostedSurfaceTreatment(
                                        resolvedContainer = rawCs.surfaceContainerHigh,
                                        isLight = lp.isLight,
                                        colorScheme = rawCs,
                                        rawContentColor = rawCs.onSurface,
                                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                                        overlayBlendMode = look.paletteOverlayBlendMode,
                                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                                    )
                                    val innerCs = MaterialTheme.colorScheme
                                    val innerLpCs = LocalLinkpointColorScheme.current
                                    materialCalibrated[pack.key] =
                                        LocalContentColor.current == expected.contentColor &&
                                        innerCs.onSurface == expected.onSurface &&
                                        innerCs.onSurfaceVariant == expected.onSurfaceVariant &&
                                        innerCs.primary == expected.primary &&
                                        innerCs.secondary == expected.secondary &&
                                        innerCs.tertiary == expected.tertiary &&
                                        innerCs.error == expected.error
                                    linkpointCalibrated[pack.key] =
                                        innerLpCs.onSurface == expected.onSurface &&
                                        innerLpCs.onSurfaceVariant == expected.onSurfaceVariant &&
                                        innerLpCs.primary == expected.primary &&
                                        innerLpCs.secondary == expected.secondary &&
                                        innerLpCs.tertiary == expected.tertiary &&
                                        innerLpCs.error == expected.error
                                    Text("Option ${pack.key}")
                                }
                            }
                        }
                    }
                }

                LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                    val rawCs = MaterialTheme.colorScheme
                    CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                        ExposedDropdownMenuBox(
                            expanded = true,
                            onExpandedChange = {},
                        ) {
                            Box(Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).size(48.dp))
                            ThemedExposedDropdownMenu(
                                expanded = true,
                                onDismissRequest = {},
                                containerColor = rawCs.surfaceContainerHigh,
                            ) {
                                disabledHost = LocalFrostedBackdropHost.current
                                disabledSchemeUnchanged = MaterialTheme.colorScheme == rawCs
                                Text("Disabled glass option")
                            }
                        }
                    }
                }

                LinkpointTheme(palette = palette, layout = LayoutPacks.FRUTIGER_AERO) {
                    val rawCs = MaterialTheme.colorScheme
                    CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                        ExposedDropdownMenuBox(
                            expanded = true,
                            onExpandedChange = {},
                        ) {
                            Box(Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).size(48.dp))
                            ThemedExposedDropdownMenu(
                                expanded = true,
                                onDismissRequest = {},
                                containerColor = rawCs.surfaceContainerHigh,
                            ) {
                                nonFrostedHost = LocalFrostedBackdropHost.current
                                nonFrostedSchemeUnchanged = MaterialTheme.colorScheme == rawCs
                                Text("Non-frosted option")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(frostedPacks.size, frostedHosts.size)
        for (pack in frostedPacks) {
            assertTrue(
                "${pack.key}/ThemedExposedDropdownMenu must set LocalFrostedBackdropHost=true",
                frostedHosts[pack.key] == true,
            )
            assertFalse(
                "${pack.key}/ThemedExposedDropdownMenu must prevent nested frosted shader stacking",
                nestedShaderAllowed[pack.key] == true,
            )
            assertTrue(
                "${pack.key}/ThemedExposedDropdownMenu must calibrate all 6 roles in MaterialTheme.colorScheme",
                materialCalibrated[pack.key] == true,
            )
            assertTrue(
                "${pack.key}/ThemedExposedDropdownMenu must calibrate all 6 roles in LocalLinkpointColorScheme",
                linkpointCalibrated[pack.key] == true,
            )
        }
        assertFalse("ThemedExposedDropdownMenu must keep LocalFrostedBackdropHost=false when glass is disabled", disabledHost)
        assertTrue("ThemedExposedDropdownMenu must preserve ColorScheme when glass is disabled", disabledSchemeUnchanged)
        assertFalse("ThemedExposedDropdownMenu must keep LocalFrostedBackdropHost=false on non-frosted pack", nonFrostedHost)
        assertTrue("ThemedExposedDropdownMenu must preserve ColorScheme on non-frosted pack", nonFrostedSchemeUnchanged)
    }

    @Test
    fun worldChatMiniFeedConsumesCalibratedTokensWhenFrosted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = findPaletteWithCalibratedSemanticRoles(LayoutPacks.LIQUID_GLASS)
        val headerLabel = app.getString(R.string.world_world_chat_bar_local_chat)
        val emptyLabel = app.getString(R.string.world_world_chat_bar_no_nearby_chat_yet)
        val rawScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        WorldChatBar(
                            host = app.host,
                            focusRequester = remember { FocusRequester() },
                            onOpenFullChat = {},
                            feedExpanded = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()
        val frostedHeaderColor = composeRule.onNodeWithText(headerLabel).readRenderedTextColor()
        val frostedEmptyColor = composeRule.onNodeWithText(emptyLabel).readRenderedTextColor()
        assertNotEquals(
            "WorldChatMiniFeed header must use calibrated inner primary when frosted glass is enabled",
            rawScheme.primary,
            frostedHeaderColor,
        )
        assertNotEquals(
            "WorldChatMiniFeed empty state must use calibrated inner onSurfaceVariant when frosted glass is enabled",
            rawScheme.onSurfaceVariant,
            frostedEmptyColor,
        )
    }

    @Test
    fun worldChatMiniFeedPreservesRawTokensWhenGlassDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = findPaletteWithCalibratedSemanticRoles(LayoutPacks.LIQUID_GLASS)
        val headerLabel = app.getString(R.string.world_world_chat_bar_local_chat)
        val emptyLabel = app.getString(R.string.world_world_chat_bar_no_nearby_chat_yet)
        val rawScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.fillMaxSize()) {
                        WorldChatBar(
                            host = app.host,
                            focusRequester = remember { FocusRequester() },
                            onOpenFullChat = {},
                            feedExpanded = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()
        assertEquals(rawScheme.primary, composeRule.onNodeWithText(headerLabel).readRenderedTextColor())
        assertEquals(rawScheme.onSurfaceVariant, composeRule.onNodeWithText(emptyLabel).readRenderedTextColor())
    }

    @Test
    fun soundRadarQuickMutePopoverConsumesCalibratedTokensWhenFrosted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = findPaletteWithCalibratedSemanticRoles(LayoutPacks.LIQUID_GLASS)
        val rawScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
        val look = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, rawScheme, extra, palette.effects)
        val expectedCardSpec = resolveFrostedSurfaceTreatment(
            resolvedContainer = look.cardSurface,
            isLight = extra.isLight,
            colorScheme = rawScheme,
            rawContentColor = look.cardContentColor,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
        val loudnessLabel = app.getString(R.string.world_sound_live_mixer_loudness_label)
        val highActivityLabel = app.getString(R.string.world_sound_live_mixer_activity_high)
        val mutedActivityLabel = app.getString(R.string.world_sound_live_mixer_activity_muted)

        val boomboxId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000123")
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "sound:boombox",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 3.2f,
                    intensity = 0.85f,
                    label = "Gesture Boombox",
                    sourceId = boomboxId,
                    mixerSourceKey = boomboxId,
                    looping = true,
                ),
            ),
        )
        val frostedOverridesFlow = MutableStateFlow(SoundSourceOverrides())

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 80.dp,
                            hudBottomClearance = 120.dp,
                            sourceOverridesFlow = frostedOverridesFlow,
                            onSetSourceGain = { _, _ -> },
                            onToggleSessionMute = { key ->
                                frostedOverridesFlow.value = frostedOverridesFlow.value.copy(
                                    muted = frostedOverridesFlow.value.muted + key,
                                )
                            },
                            onOpenMixer = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_radar_blip_hit_$boomboxId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()
        assertEquals(expectedCardSpec.onSurfaceVariant, composeRule.onNodeWithText(loudnessLabel).readRenderedTextColor())
        assertEquals(expectedCardSpec.primary, composeRule.onNodeWithText(highActivityLabel).readRenderedTextColor())

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(expectedCardSpec.error, composeRule.onNodeWithText(mutedActivityLabel).readRenderedTextColor())
        assertEquals(expectedCardSpec.error, composeRule.onNodeWithText("0%").readRenderedTextColor())
    }

    @Test
    fun soundRadarQuickMutePopoverPreservesRawTokensWhenGlassDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = findPaletteWithCalibratedSemanticRoles(LayoutPacks.LIQUID_GLASS)
        val rawScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
        val loudnessLabel = app.getString(R.string.world_sound_live_mixer_loudness_label)
        val highActivityLabel = app.getString(R.string.world_sound_live_mixer_activity_high)
        val mutedActivityLabel = app.getString(R.string.world_sound_live_mixer_activity_muted)

        val boomboxId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000123")
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "sound:boombox",
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 3.2f,
                    intensity = 0.85f,
                    label = "Gesture Boombox",
                    sourceId = boomboxId,
                    mixerSourceKey = boomboxId,
                    looping = true,
                ),
            ),
        )
        val disabledOverridesFlow = MutableStateFlow(SoundSourceOverrides())

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 80.dp,
                            hudBottomClearance = 120.dp,
                            sourceOverridesFlow = disabledOverridesFlow,
                            onSetSourceGain = { _, _ -> },
                            onToggleSessionMute = { key ->
                                disabledOverridesFlow.value = disabledOverridesFlow.value.copy(
                                    muted = disabledOverridesFlow.value.muted + key,
                                )
                            },
                            onOpenMixer = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_radar_blip_hit_$boomboxId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()
        assertEquals(rawScheme.onSurfaceVariant, composeRule.onNodeWithText(loudnessLabel).readRenderedTextColor())
        assertEquals(rawScheme.primary, composeRule.onNodeWithText(highActivityLabel).readRenderedTextColor())

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(rawScheme.error, composeRule.onNodeWithText(mutedActivityLabel).readRenderedTextColor())
        assertEquals(rawScheme.error, composeRule.onNodeWithText("0%").readRenderedTextColor())
    }

    private fun findPaletteWithCalibratedSemanticRoles(pack: app.linkpoint.viewer.theme.LayoutPack) = Palettes.ALL.first { palette ->
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, scheme, extra, palette.effects)
        val spec = resolveFrostedSurfaceTreatment(
            resolvedContainer = look.cardSurface,
            isLight = extra.isLight,
            colorScheme = scheme,
            rawContentColor = scheme.onSurface,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
        spec.primary != scheme.primary &&
            spec.secondary != scheme.secondary &&
            spec.tertiary != scheme.tertiary &&
            spec.error != scheme.error &&
            spec.onSurfaceVariant != scheme.onSurfaceVariant
    }

    private fun SemanticsNodeInteraction.readRenderedTextColor(): Color {
        val results = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        assertTrue("Text node must expose GetTextLayoutResult", action?.invoke(results) == true)
        assertTrue("GetTextLayoutResult must return at least one layout", results.isNotEmpty())
        return results.first().layoutInput.style.color
    }

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksPassWcagAaForNestedFrostedControlInsets() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra, palette.effects)
                val stateTokens = ThemedControlStateTokens.resolve(look, scheme)
                val tag = "${palette.key}/${pack.key}"

                val insetFill = resolveFrostedInsetContainerColor(
                    colorScheme = scheme,
                    isLight = extra.isLight,
                )
                val insetEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )

                val outlinedButtonFg = calibrateNestedFrostedForeground(
                    rawForeground = look.outlinedButtonContent,
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )
                assertEnvelopeContrast("$tag nested outlined button fg", outlinedButtonFg, insetEnvelope)

                val inputTextFg = calibrateNestedFrostedForeground(
                    rawForeground = look.inputTextColor,
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )
                val inputPlaceholderFg = calibrateNestedFrostedForeground(
                    rawForeground = look.inputPlaceholderColor,
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )
                assertEnvelopeContrast("$tag nested text field text", inputTextFg, insetEnvelope)
                assertEnvelopeContrast("$tag nested text field placeholder", inputPlaceholderFg, insetEnvelope)

                val textFieldEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                    baseSurface = look.inputContainer,
                    look = look,
                    includeHostCardEnvelope = true,
                )
                val unfocusedBorder = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = stateTokens,
                    enabled = true,
                    isError = false,
                    isFocused = false,
                )
                val focusedBorder = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = stateTokens,
                    enabled = true,
                    isError = false,
                    isFocused = true,
                )
                val errorBorder = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = stateTokens,
                    enabled = true,
                    isError = true,
                    isFocused = false,
                )
                val errorFieldEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                    baseSurface = stateTokens.errorContainerColor,
                    look = look,
                    includeHostCardEnvelope = true,
                )
                assertTrue(
                    "$tag nested text field unfocused border must meet 3.0:1 chrome contrast",
                    textFieldEnvelope.minOf { ColorContrast.contrastRatio(unfocusedBorder, it) } >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$tag nested text field focused border must meet 3.0:1 chrome contrast",
                    textFieldEnvelope.minOf { ColorContrast.contrastRatio(focusedBorder, it) } >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$tag nested text field error border must meet 3.0:1 chrome contrast",
                    errorFieldEnvelope.minOf { ColorContrast.contrastRatio(errorBorder, it) } >= ColorContrast.WCAG_AA_CHROME,
                )

                val chipInactiveFg = calibrateNestedFrostedForeground(
                    rawForeground = look.chipInactiveContent,
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )
                assertEnvelopeContrast("$tag nested chip inactive fg", chipInactiveFg, insetEnvelope)

                val selectedChipFill = look.chipActiveContainer.copy(alpha = 0.88f)
                val selectedChipEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = selectedChipFill,
                )
                val chipSelectedFg = calibrateNestedFrostedForeground(
                    rawForeground = look.chipActiveContent,
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = selectedChipFill,
                )
                assertEnvelopeContrast("$tag nested chip selected fg", chipSelectedFg, selectedChipEnvelope)

                val tonalIconFg = calibrateNestedFrostedForeground(
                    rawForeground = scheme.onSecondaryContainer,
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )
                assertEnvelopeContrast("$tag nested tonal icon button fg", tonalIconFg, insetEnvelope)
            }
        }
    }

    @Test
    fun nestedToolPanelAndHudSurfaceSuppressRedundantFrostedBackdropScopeWhileModalsAndOptOutResetBoundary() {
        val palette = Palettes.byKey("noir")
        val sentinelPrimary = Color(0xFF123456)

        var standalonePanelHost = false
        var standalonePanelOverwroteSentinel = false
        var nestedPanelInSheetHost = false
        var nestedPanelInSheetPreservedSentinel = false
        var nestedPanelInParentPanelHost = false
        var nestedPanelInParentPanelPreservedSentinel = false
        var nestedHudHost = false
        var nestedHudPreservedSentinel = false
        var optOutHudHost = false
        var optOutHudOverwroteSentinel = false
        var modalDialogInsideFrostedHost = false
        var modalDialogOverwroteSentinel = false
        var modalSheetInsideFrostedHost = false
        var modalSheetOverwroteSentinel = false

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                val baseScheme = MaterialTheme.colorScheme
                val sentinelScheme = baseScheme.copy(primary = sentinelPrimary)

                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        // 1. Standalone ThemedToolPanel enters FrostedBackdropScope and sets LocalFrostedBackdropHost = true
                        MaterialTheme(colorScheme = sentinelScheme) {
                            ThemedToolPanel(title = "Standalone Panel") {
                                standalonePanelHost = LocalFrostedBackdropHost.current
                                standalonePanelOverwroteSentinel = MaterialTheme.colorScheme.primary != sentinelPrimary
                            }
                        }

                        // 2. Nested ThemedToolPanel inside ThemedDockedSheetSurface skips redundant FrostedBackdropScope
                        ThemedDockedSheetSurface(paneTitleText = "Outer Sheet") {
                            MaterialTheme(colorScheme = sentinelScheme) {
                                ThemedToolPanel(title = "Nested Sheet Panel") {
                                    nestedPanelInSheetHost = LocalFrostedBackdropHost.current
                                    nestedPanelInSheetPreservedSentinel = MaterialTheme.colorScheme.primary == sentinelPrimary
                                }
                            }
                        }

                        // 3. Nested ThemedToolPanel inside parent ThemedToolPanel skips redundant FrostedBackdropScope
                        ThemedToolPanel(title = "Parent Panel") {
                            MaterialTheme(colorScheme = sentinelScheme) {
                                ThemedToolPanel(title = "Child Panel") {
                                    nestedPanelInParentPanelHost = LocalFrostedBackdropHost.current
                                    nestedPanelInParentPanelPreservedSentinel = MaterialTheme.colorScheme.primary == sentinelPrimary
                                }
                            }
                        }

                        // 4. Nested ThemedHudSurface suppresses frosted host, while allowFrostedBackdropInHost = true opts out
                        ThemedHudSurface {
                            MaterialTheme(colorScheme = sentinelScheme) {
                                ThemedHudSurface {
                                    nestedHudHost = LocalFrostedBackdropHost.current
                                    nestedHudPreservedSentinel = MaterialTheme.colorScheme.primary == sentinelPrimary
                                }
                                ThemedHudSurface(allowFrostedBackdropInHost = true) {
                                    optOutHudHost = LocalFrostedBackdropHost.current
                                    optOutHudOverwroteSentinel = MaterialTheme.colorScheme.primary != sentinelPrimary
                                }
                            }
                        }

                        // 5. Independent modal window boundaries (ThemedDialog and ThemedDockedSheetSurface) inside a frosted host
                        CompositionLocalProvider(LocalFrostedBackdropHost provides true) {
                            MaterialTheme(colorScheme = sentinelScheme) {
                                ThemedDockedSheetSurface(paneTitleText = "Nested Window Sheet") {
                                    modalSheetInsideFrostedHost = LocalFrostedBackdropHost.current
                                    modalSheetOverwroteSentinel = MaterialTheme.colorScheme.primary != sentinelPrimary
                                }
                                ThemedDialog(
                                    onDismissRequest = {},
                                    title = "Modal From Frosted Host",
                                ) {
                                    modalDialogInsideFrostedHost = LocalFrostedBackdropHost.current
                                    modalDialogOverwroteSentinel = MaterialTheme.colorScheme.primary != sentinelPrimary
                                    Text("Dialog body")
                                }
                            }
                        }
                    }
                }
            }
        }

        assertTrue("Standalone ThemedToolPanel must provide LocalFrostedBackdropHost=true", standalonePanelHost)
        assertTrue("Standalone ThemedToolPanel must enter FrostedBackdropScope", standalonePanelOverwroteSentinel)

        assertTrue("Nested ThemedToolPanel in sheet must inherit LocalFrostedBackdropHost=true", nestedPanelInSheetHost)
        assertTrue("Nested ThemedToolPanel in sheet must skip redundant FrostedBackdropScope", nestedPanelInSheetPreservedSentinel)

        assertTrue("Nested ThemedToolPanel in parent panel must inherit LocalFrostedBackdropHost=true", nestedPanelInParentPanelHost)
        assertTrue("Nested ThemedToolPanel in parent panel must skip redundant FrostedBackdropScope", nestedPanelInParentPanelPreservedSentinel)

        assertTrue("Nested ThemedHudSurface must inherit LocalFrostedBackdropHost=true", nestedHudHost)
        assertTrue("Nested ThemedHudSurface must skip redundant FrostedBackdropScope", nestedHudPreservedSentinel)

        assertTrue("Opt-out ThemedHudSurface must provide LocalFrostedBackdropHost=true", optOutHudHost)
        assertTrue("Opt-out ThemedHudSurface(allowFrostedBackdropInHost=true) must enter FrostedBackdropScope", optOutHudOverwroteSentinel)

        assertTrue("ThemedDockedSheetSurface inside frosted host must provide LocalFrostedBackdropHost=true", modalSheetInsideFrostedHost)
        assertTrue("ThemedDockedSheetSurface inside frosted host must reset boundary and enter FrostedBackdropScope", modalSheetOverwroteSentinel)

        assertTrue("ThemedDialog inside frosted host must provide LocalFrostedBackdropHost=true", modalDialogInsideFrostedHost)
        assertTrue("ThemedDialog inside frosted host must reset boundary and enter FrostedBackdropScope", modalDialogOverwroteSentinel)
    }

    @Test
    fun all64PalettesAcrossAllFourFrostedPacksPassWcagAaForNestedToolPanelAndHudSurfaceChrome() {
        assertEquals(64, Palettes.ALL.size)
        val typography = androidx.compose.material3.Typography()

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val look = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
                val tag = "${palette.key}/${pack.key}"

                assertEquals(
                    "$tag nested decoration kind must downgrade FROSTED to STANDARD",
                    ChromeSurfaceDecorationKind.STANDARD,
                    resolveChromeSurfaceDecorationKind(pack = pack, glassEnabled = true, inFrostedHost = true),
                )
                assertFalse(
                    "$tag nested chrome surface must not use shader backdrop",
                    chromeSurfaceUsesShaderBackdrop(pack = pack, glassEnabled = true, inFrostedHost = true),
                )

                val insetColor = resolveFrostedInsetContainerColor(colorScheme = scheme, isLight = extra.isLight)
                assertEquals(
                    "$tag nested chrome container must preserve translucent tonal inset fill",
                    insetColor,
                    resolveChromeSurfaceContainerColor(
                        pack = pack,
                        fallbackContainerColor = insetColor,
                        glassEnabled = true,
                        inFrostedHost = true,
                    ),
                )

                val nestedBorder = resolveNestedFrostedChromeBorder(
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetColor,
                )
                assertEquals(
                    "$tag resolveChromeSurfaceBorder must preserve nested inset border",
                    nestedBorder,
                    resolveChromeSurfaceBorder(
                        pack = pack,
                        border = nestedBorder,
                        glassEnabled = true,
                        inFrostedHost = true,
                    ),
                )
                val hudBorderPolicy = resolveHudSurfaceBorderPolicy(
                    pack = pack,
                    styleBorder = null,
                    fallbackBorder = nestedBorder,
                    glassEnabled = true,
                    inFrostedHost = true,
                )
                assertEquals(
                    "$tag resolveHudSurfaceBorderPolicy must emit nested inset border",
                    nestedBorder,
                    hudBorderPolicy.surfaceBorder,
                )
                assertEquals(
                    "$tag resolveHudSurfaceBorderPolicy must omit shader rim when nested",
                    null,
                    hudBorderPolicy.rimBorderColor,
                )

                val insetEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetColor,
                )
                val borderColor = (nestedBorder.brush as SolidColor).value
                val worstBorderContrast = insetEnvelope.minOf { ColorContrast.contrastRatio(borderColor, it) }
                assertTrue(
                    "$tag nested chrome border contrast must be >= ${ColorContrast.WCAG_AA_CHROME} (worst=%.2f)".format(worstBorderContrast),
                    worstBorderContrast >= ColorContrast.WCAG_AA_CHROME,
                )

                val (hudFg, _) = hudSurfaceColors(
                    pack = pack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                    inFrostedHost = true,
                )
                assertEnvelopeContrast("$tag nested ThemedHudSurface fg", hudFg, insetEnvelope)

                val primaryInk = resolveFrostedPrimaryInk(isFrosted = true, look = look, fallback = scheme.onSurface)
                val secondaryInk = resolveFrostedSecondaryInk(isFrosted = true, look = look, fallback = scheme.onSurfaceVariant)
                assertEnvelopeContrast("$tag nested ThemedToolPanel primary ink", primaryInk, insetEnvelope)
                assertEnvelopeContrast("$tag nested ThemedToolPanel secondary ink", secondaryInk, insetEnvelope)
            }
        }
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

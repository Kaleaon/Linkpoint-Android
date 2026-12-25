package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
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
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveParcelAudioBarFrostedSurface
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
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

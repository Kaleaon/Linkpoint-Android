package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MetallicVariant
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.Composer
import app.linkpoint.viewer.ui.LayoutWireframePreview
import app.linkpoint.viewer.ui.LinkpointNavChromeShell
import app.linkpoint.viewer.ui.MoreScreen
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.NavigationLayoutProjection
import app.linkpoint.viewer.ui.NonWorldSplitHost
import app.linkpoint.viewer.ui.PersistentSidePaneMode
import app.linkpoint.viewer.ui.SettingsThemeStyle
import app.linkpoint.viewer.ui.ShellBottomBarContainer
import app.linkpoint.viewer.ui.ShellChromeState
import app.linkpoint.viewer.ui.SplitCockpitMode
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.WorldChatBar
import app.linkpoint.viewer.ui.WorldStatsAndPerformanceOverlay
import app.linkpoint.viewer.ui.WorldTouchCockpit
import app.linkpoint.viewer.ui.computeLeftRailWireframeGeometry
import app.linkpoint.viewer.ui.resolveFeaturedComboChipShape
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import app.linkpoint.viewer.ui.resolveNonWorldSplitArtDecoStyle
import app.linkpoint.viewer.ui.resolveShellBottomBarBorder
import app.linkpoint.viewer.ui.resolveTouchCockpitHeaderFrameStyle
import app.linkpoint.viewer.ui.shouldShowChatComposerTopDivider
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ArtDecoChromeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveArtDecoMetallicStyleReadsPaletteDecoGoldAndDegradesForAccessibility() {
        val decoPalette = Palettes.byKey("deco")
        val metallic = decoPalette.effects?.metallic
        assertNotNull("paletteDeco must define MetallicEffect", metallic)
        val fallbackAccent = Color(0xFFE8BD38)

        val standard = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = false,
            highContrast = false,
        )
        assertTrue("Standard mode must use metallic gold gradient", standard.useGradient)
        assertEquals(MetallicVariant.GOLD, standard.variant)
        assertEquals(Color(0xFFD4AF37), standard.solidColor)
        assertTrue("Expected multi-stop metallic gradient", standard.gradientStops.size >= 4)
        assertTrue("Expected highlight stop #FFD700", Color(0xFFFFD700) in standard.gradientStops)
        assertTrue("Expected shadow stop #B8860B", Color(0xFFB8860B) in standard.gradientStops)
        assertTrue("Expected shimmer stop #FFF8DC", Color(0xFFFFF8DC) in standard.gradientStops)

        val reduced = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = true,
            highContrast = false,
        )
        assertFalse("Reduced motion must degrade gradient to solid accent gold", reduced.useGradient)
        assertEquals(Color(0xFFD4AF37), reduced.solidColor)
        assertEquals(listOf(Color(0xFFD4AF37)), reduced.gradientStops)

        val highContrast = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = false,
            highContrast = true,
        )
        assertFalse("High contrast must degrade gradient to solid accent gold", highContrast.useGradient)
        assertEquals(Color(0xFFD4AF37), highContrast.solidColor)
        assertEquals(listOf(Color(0xFFD4AF37)), highContrast.gradientStops)

        val noMetallic = resolveArtDecoMetallicStyle(
            metallic = null,
            fallbackAccent = fallbackAccent,
            reducedMotion = false,
            highContrast = false,
        )
        assertFalse(noMetallic.useGradient)
        assertNull(noMetallic.variant)
        assertEquals(fallbackAccent, noMetallic.solidColor)

        val inactiveAccent = Color(0xFF8C7D5A)
        val unfocused = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = inactiveAccent,
            reducedMotion = false,
            highContrast = false,
            isFocused = false,
        )
        assertFalse("Unfocused Art Deco chrome must disable metallic gradient", unfocused.useGradient)
        assertNull("Unfocused Art Deco chrome must clear metallic variant", unfocused.variant)
        assertEquals(0f, unfocused.intensity, 0.0001f)
        assertEquals(inactiveAccent, unfocused.solidColor)
        assertEquals(listOf(inactiveAccent), unfocused.gradientStops)
        assertEquals(inactiveAccent.copy(alpha = 0.55f), unfocused.subtleColor)

        val unfocusedHighContrast = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = inactiveAccent,
            reducedMotion = false,
            highContrast = true,
            isFocused = false,
        )
        assertFalse(unfocusedHighContrast.useGradient)
        assertNull(unfocusedHighContrast.variant)
        assertEquals(0f, unfocusedHighContrast.intensity, 0.0001f)
        assertEquals(inactiveAccent, unfocusedHighContrast.solidColor)
        assertEquals(
            "High contrast must keep full solidColor opacity on the unfocused outer hairline",
            inactiveAccent,
            unfocusedHighContrast.subtleColor,
        )
        assertEquals(
            "High contrast must keep full solidColor opacity on the focused outer hairline",
            Color(0xFFD4AF37),
            highContrast.subtleColor,
        )
    }

    @Test
    fun functionalPerimeterIsOpaqueAndContrastSafeEvenOnMatchingMetallicSurface() {
        val metallic = Palettes.byKey("deco").effects?.metallic
        val gold = Color(0xFFD4AF37)
        for (highContrast in listOf(false, true)) {
            val raw = resolveArtDecoMetallicStyle(
                metallic = metallic,
                fallbackAccent = gold,
                highContrast = highContrast,
            )
            assertNull("Uncalibrated style without surfaceBackground must not set perimeterColor", raw.perimeterColor)
            for (surface in listOf(gold, gold.copy(alpha = 0.96f), Color.Black, Color.White)) {
                val calibrated = resolveArtDecoMetallicStyle(
                    metallic = metallic,
                    fallbackAccent = gold,
                    highContrast = highContrast,
                    surfaceBackground = surface,
                )
                val perimeter = requireNotNull(calibrated.perimeterColor)
                assertEquals(1f, perimeter.alpha, 0.0001f)
                for (scene in listOf(Color.Black, Color.White)) {
                    val background = ColorContrast.compositeOver(surface, scene)
                    assertTrue(
                        "Frame boundary must contrast with actual surface",
                        ColorContrast.contrastRatio(perimeter, background) >= (if (highContrast) 4.5 else 3.0) - 0.01,
                    )
                }
                if (highContrast) {
                    assertEquals(perimeter, calibrated.solidColor)
                    assertEquals(perimeter, calibrated.subtleColor)
                    assertEquals(listOf(perimeter), calibrated.gradientStops)
                    assertFalse(calibrated.useGradient)
                } else {
                    assertEquals(raw.useGradient, calibrated.useGradient)
                    assertEquals(raw.gradientStops.size, calibrated.gradientStops.size)
                }
            }
        }
    }

    @Test
    fun artDecoFeaturedComboSelectsRuleRailAndDecoAndRendersSteppedPreviewChrome() {
        assertEquals(
            PreviewCardChrome.ART_DECO_STEPPED,
            LookResolver.previewCardChromeFor(LayoutPacks.RULE_RAIL),
        )
        assertEquals(
            PreviewCardChrome.SWISS_HAIRLINE,
            LookResolver.previewCardChromeFor(LayoutPacks.SWISS),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        app.host.setPalette("ink")

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("featured_combo_art_deco_gold")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.RULE_RAIL.key, app.host.layout.value)
        assertEquals("deco", app.host.palette.value)

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertExists()
    }

    @Test
    fun artDecoSteppedFrameAndRuleHeaderDividerRenderWithoutClipping() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .artDecoSteppedFrame()
                        .padding(12.dp)
                        .testTag("art_deco_stepped_container"),
                ) {
                    ArtDecoRuleHeaderDivider(
                        modifier = Modifier.testTag("art_deco_rule_header_divider"),
                    )
                    Text("Art Deco Header")
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("art_deco_stepped_container").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_rule_header_divider").assertIsDisplayed()
    }

    @Test
    fun artDecoToolPanelClearsDiamondFromSemanticsAndRendersSteppedRuleDivider() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                ThemedToolPanel(
                    title = "Inventory",
                    onClose = {},
                ) {
                    Text("Art Deco Panel Body")
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("INVENTORY").assertIsDisplayed()
        val _ = composeRule.onAllNodes(hasText("◆", substring = true), useUnmergedTree = false)
            .assertCountEquals(0)
        val _ = composeRule.onAllNodes(hasText("◆", substring = true), useUnmergedTree = true)
            .assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("panel_art_deco_rule_divider")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
    }

    @Test
    fun artDecoFeaturedComboChipUsesRectangleShapeUnderRoundedActiveLayouts() {
        val artDecoCombo = LayoutPacks.FEATURED_COMBOS.first { it.id == "art_deco_gold" }
        val artDecoLayout = LayoutPacks.byKey(artDecoCombo.layoutKey)

        for (roundedActiveLayout in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.M3_EXPRESSIVE)) {
            assertEquals(
                "Art Deco stepped chip must resolve RectangleShape even when ${roundedActiveLayout.key} is active",
                RectangleShape,
                resolveFeaturedComboChipShape(
                    activeLayout = roundedActiveLayout,
                    comboLayout = artDecoLayout,
                ),
            )
            assertEquals(
                "Stepped chip must guard against non-zero cornerSmall on stepped packs",
                RectangleShape,
                resolveFeaturedComboChipShape(
                    activeLayout = roundedActiveLayout,
                    comboLayout = artDecoLayout.copy(cornerSmall = 12.dp),
                ),
            )
            assertEquals(
                "Non-stepped featured chips must keep the active layout button shape",
                SettingsThemeStyle.buttonShape(roundedActiveLayout),
                resolveFeaturedComboChipShape(
                    activeLayout = roundedActiveLayout,
                    comboLayout = LayoutPacks.TERMINAL,
                ),
            )
        }
    }

    @Test
    fun artDecoFeaturedComboChipRendersWithTouchTargetUnderLiquidGlassAndSelectsRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.LIQUID_GLASS.key)
        app.host.setPalette("liquid_glass")

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("featured_combo_art_deco_gold")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.RULE_RAIL.key, app.host.layout.value)
        assertEquals("deco", app.host.palette.value)
    }

    @Test
    fun artDecoResolvesSquareStatusDotAndHudIndicatorShapesWhileRoundedPacksStayCircular() {
        val decoPalette = Palettes.byKey("deco")
        val artDecoLook = LookResolver.resolve(
            layout = LayoutPacks.RULE_RAIL,
            colorScheme = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL),
            extra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL),
        )
        assertEquals(RectangleShape, artDecoLook.statusDotShape)
        assertEquals(RectangleShape, artDecoLook.hudStatusIndicatorShape)

        val liquidGlassPalette = Palettes.byKey("liquid_glass")
        val liquidGlassLook = LookResolver.resolve(
            layout = LayoutPacks.LIQUID_GLASS,
            colorScheme = buildLinkpointColorScheme(liquidGlassPalette, LayoutPacks.LIQUID_GLASS),
            extra = buildLinkpointExtraColors(liquidGlassPalette, LayoutPacks.LIQUID_GLASS),
        )
        assertEquals(CircleShape, liquidGlassLook.statusDotShape)
        assertEquals(CircleShape, liquidGlassLook.hudStatusIndicatorShape)

        for (pack in LayoutPacks.ALL) {
            val resolved = LookResolver.resolve(
                layout = pack,
                colorScheme = buildLinkpointColorScheme(decoPalette, pack),
                extra = buildLinkpointExtraColors(decoPalette, pack),
            )
            val expected = when {
                pack.look.card == CardStyle.CHAMFER -> LookResolver.badgeShapeFor(pack)
                pack.cornerProfile == CornerProfile.SHARP -> RectangleShape
                else -> CircleShape
            }
            assertEquals(
                "Pack ${pack.key} statusDotShape must follow CardStyle.CHAMFER before CornerProfile.SHARP",
                expected,
                resolved.statusDotShape,
            )
            val expectedHudShape = LookResolver.hudStatusIndicatorShapeFor(pack)
            assertEquals(
                "Pack ${pack.key} hudStatusIndicatorShape must match LookResolver.hudStatusIndicatorShapeFor",
                expectedHudShape,
                resolved.hudStatusIndicatorShape,
            )
        }
    }

    @Test
    fun artDecoHudSurfaceBorderPolicySuppressesDefaultBorderAndPreservesExplicitOverride() {
        assertEquals(
            SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
            LookResolver.toolPanelChromeFor(LayoutPacks.RULE_RAIL).surfaceCornerFrame,
        )

        val decoPalette = Palettes.byKey("deco")
        val inkPalette = Palettes.byKey("ink")
        for (palette in listOf(decoPalette, inkPalette)) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val look = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra)
            val styleBorder = look.panelBorder ?: BorderStroke(1.dp, cs.outlineVariant)
            val fallbackBorder = BorderStroke(1.dp, cs.outline)
            val semanticOverride = BorderStroke(1.5.dp, cs.error)

            val defaultPolicy = resolveHudSurfaceBorderPolicy(
                pack = LayoutPacks.RULE_RAIL,
                styleBorder = styleBorder,
                fallbackBorder = fallbackBorder,
                borderOverride = null,
            )
            assertNull(
                "${palette.key} RULE_RAIL HUD surface must suppress default Surface border so artDecoSteppedFrame owns perimeter",
                defaultPolicy.surfaceBorder,
            )
            assertNull(defaultPolicy.rimBorderColor)

            val overridePolicy = resolveHudSurfaceBorderPolicy(
                pack = LayoutPacks.RULE_RAIL,
                styleBorder = styleBorder,
                fallbackBorder = fallbackBorder,
                borderOverride = semanticOverride,
            )
            assertNull(
                "${palette.key} RULE_RAIL HUD surface must suppress flat surfaceBorder even with semantic borderOverride",
                overridePolicy.surfaceBorder,
            )
            assertEquals(
                "${palette.key} RULE_RAIL HUD surface must route solid semantic borderOverride into rimBorderColor",
                cs.error,
                overridePolicy.rimBorderColor,
            )
            assertEquals(
                "${palette.key} RULE_RAIL HUD surface must preserve solid semantic borderOverride width in rimBorderWidth",
                1.5.dp,
                overridePolicy.rimBorderWidth,
            )

            val gradientOverride = BorderStroke(
                2.dp,
                Brush.linearGradient(listOf(cs.primary, cs.error)),
            )
            val gradientPolicy = resolveHudSurfaceBorderPolicy(
                pack = LayoutPacks.RULE_RAIL,
                styleBorder = styleBorder,
                fallbackBorder = fallbackBorder,
                borderOverride = gradientOverride,
            )
            assertNull(
                "${palette.key} RULE_RAIL HUD surface must not reintroduce flat surfaceBorder for non-solid brush overrides",
                gradientPolicy.surfaceBorder,
            )
            assertNull(
                "${palette.key} RULE_RAIL HUD surface must leave rimBorderColor null for non-solid brush overrides",
                gradientPolicy.rimBorderColor,
            )
            assertEquals(1.dp, gradientPolicy.rimBorderWidth)
        }
    }

    @Test
    fun artDecoChromeRimStyleCalibratesSemanticOverrideToWcagContrastFloors() {
        for (paletteKey in listOf("deco", "ink")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val bg = cs.surfaceContainerHigh
            val defaultMetallic = resolveArtDecoMetallicStyle(
                metallic = palette.effects?.metallic,
                fallbackAccent = cs.primary,
                highContrast = false,
                surfaceBackground = bg,
            )

            // When rimBorderColor is null, the existing metallic style is preserved.
            val preserved = resolveArtDecoChromeRimStyle(
                artDecoMetallicStyle = defaultMetallic,
                accentColor = cs.primary,
                rimBorderColor = null,
                highContrast = false,
                surfaceBackground = bg,
            )
            assertSame(defaultMetallic, preserved)

            // When rimBorderColor is non-null, semantic override is calibrated to WCAG AA chrome/text floors.
            for (highContrast in listOf(false, true)) {
                val floor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
                val tinted = resolveArtDecoChromeRimStyle(
                    artDecoMetallicStyle = defaultMetallic,
                    accentColor = cs.primary,
                    rimBorderColor = cs.error,
                    highContrast = highContrast,
                    surfaceBackground = bg,
                )
                assertFalse("Semantic rim override must render solid calibrated tint without gold shimmer", tinted.useGradient)
                val perimeter = tinted.perimeterColor ?: tinted.solidColor
                val ratio = ColorContrast.contrastRatio(perimeter, bg)
                assertTrue(
                    "$paletteKey hc=$highContrast semantic rim perimeter contrast $ratio < $floor",
                    ratio >= floor - 0.01,
                )
            }
        }
    }

    @Test
    fun artDecoAndStargateSuppressChatComposerAndParcelAudioBarFlushDividers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val decoPalette = Palettes.byKey("deco")
        for (frameOwnedPack in listOf(LayoutPacks.RULE_RAIL, LayoutPacks.STARGATE)) {
            val cs = buildLinkpointColorScheme(decoPalette, frameOwnedPack)
            val spec = resolveChromeSurfaceFramingSpec(
                pack = frameOwnedPack,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                highContrast = false,
            )
            assertTrue("${frameOwnedPack.key} must own outer border", spec.frameOwnsOuterBorder)
            assertFalse(
                "${frameOwnedPack.key} must suppress chat_composer_top_divider when frameOwnsOuterBorder is true",
                shouldShowChatComposerTopDivider(spec),
            )
        }
        for (unframedPack in listOf(LayoutPacks.DEFAULT, LayoutPacks.TERMINAL)) {
            val cs = buildLinkpointColorScheme(decoPalette, unframedPack)
            val spec = resolveChromeSurfaceFramingSpec(
                pack = unframedPack,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                highContrast = false,
            )
            assertFalse("${unframedPack.key} must not own outer border", spec.frameOwnsOuterBorder)
            assertTrue(
                "${unframedPack.key} must keep chat_composer_top_divider when unframed and borderless",
                shouldShowChatComposerTopDivider(spec),
            )
        }

        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var floatingOverlay by mutableStateOf(false)
        val audioState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/deco",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Gatsby Brass", station = "Deco FM"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = activePack,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ParcelAudioBarContent(
                        audioState = audioState,
                        audioSettings = audioSettings,
                        compact = false,
                        floatingOverlay = floatingOverlay,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                    Composer(
                        host = app.host,
                        text = "",
                        onText = {},
                        hint = "Say something",
                        onSend = {},
                    )
                }
            }
        }

        for (pack in listOf(LayoutPacks.RULE_RAIL, LayoutPacks.STARGATE)) {
            for (floating in listOf(false, true)) {
                composeRule.runOnIdle {
                    activePack = pack
                    floatingOverlay = floating
                }
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("chat_composer_top_divider").assertDoesNotExist()
                composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()
            }
        }

        composeRule.runOnIdle {
            activePack = LayoutPacks.DEFAULT
            floatingOverlay = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_composer_top_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_divider").assertIsDisplayed()
    }

    @Test
    fun resolveArtDecoMetallicStyleScalesSubtleAlphaProportionallyForTranslucentFallbackAccent() {
        val attenuatedAccent = Color(0xFFD4AF37).copy(alpha = 0.40f)
        val normal = resolveArtDecoMetallicStyle(
            metallic = Palettes.byKey("deco").effects?.metallic,
            fallbackAccent = attenuatedAccent,
            reducedMotion = false,
            highContrast = false,
            isFocused = false,
        )
        assertEquals(attenuatedAccent, normal.solidColor)
        assertEquals(0.40f * 0.55f, normal.subtleColor.alpha, 0.001f)

        val highContrast = resolveArtDecoMetallicStyle(
            metallic = Palettes.byKey("deco").effects?.metallic,
            fallbackAccent = attenuatedAccent,
            reducedMotion = false,
            highContrast = true,
            isFocused = false,
        )
        assertEquals(attenuatedAccent, highContrast.subtleColor)
    }

    @Test
    fun artDecoThemedHudSurfaceRendersAcrossDecoAndNonMetallicPalettesWithAndWithoutBorderOverride() {
        var activePaletteKey by mutableStateOf("deco")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedHudSurface(
                        modifier = Modifier.testTag("art_deco_hud_default"),
                    ) {
                        Text(
                            text = "HUD Telemetry ($activePaletteKey)",
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    ThemedHudSurface(
                        borderOverride = BorderStroke(1.5.dp, Color(0xFFB00020)),
                        modifier = Modifier.testTag("art_deco_hud_override"),
                    ) {
                        Text(
                            text = "HUD Override ($activePaletteKey)",
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .artDecoSteppedFrame(drawOuterPerimeter = false)
                            .padding(8.dp)
                            .testTag("art_deco_brackets_only"),
                    ) {
                        Text("Brackets Only ($activePaletteKey)")
                    }
                }
            }
        }
        for (paletteKey in listOf("deco", "ink")) {
            activePaletteKey = paletteKey
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("art_deco_hud_default").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("art_deco_hud_override").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("art_deco_brackets_only").assertIsDisplayed()
        }
    }

    @Test
    fun artDecoWorldChatBarRendersCleanlyUnderRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val focusRequester = remember { FocusRequester() }
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = focusRequester,
                    onOpenFullChat = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_input")
            .performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
    }

    @Test
    fun lookResolverFrameOwnsOuterBorderPolicyMatchesStargateAndArtDecoAcrossAllPacks() {
        val expectedFrameOwned = setOf(
            NavChrome.STARGATE_COMMAND,
            NavChrome.LEFT_RAIL,
        )
        for (pack in LayoutPacks.ALL) {
            val tokens = LookResolver.toolPanelChromeFor(pack)
            val expected = pack.navChrome in expectedFrameOwned
            assertEquals(
                "${pack.key} frameOwnsOuterBorder must match expected frame-owned packs",
                expected,
                tokens.frameOwnsOuterBorder,
            )
            assertEquals(
                "${pack.key} surfaceCornerFrame.ownsOuterBorder must match frameOwnsOuterBorder",
                tokens.frameOwnsOuterBorder,
                tokens.surfaceCornerFrame.ownsOuterBorder,
            )
        }
    }

    @Test
    fun sharedChromeBorderResolversSuppressFlatBordersForRuleRailAcrossMetallicAndNonMetallicPalettes() {
        val typography = Typography()
        for (paletteKey in listOf("deco", "ink")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val resolved = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra)
            val fallbackBorder = BorderStroke(1.dp, cs.outlineVariant)

            val panelStyle = panelChromeStyle(
                pack = LayoutPacks.RULE_RAIL,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            assertNull(
                "$paletteKey RULE_RAIL panelChromeStyle.border must be null so artDecoSteppedFrame owns perimeter",
                panelStyle.border,
            )

            val modalTokens = modalChromeTokens(
                pack = LayoutPacks.RULE_RAIL,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            assertNull(
                "$paletteKey RULE_RAIL modalChromeTokens.border must be null so artDecoSteppedFrame owns perimeter",
                modalTokens.border,
            )

            assertNull(
                "$paletteKey RULE_RAIL resolveChromeSurfaceBorder must suppress default flat border",
                resolveChromeSurfaceBorder(
                    pack = LayoutPacks.RULE_RAIL,
                    border = fallbackBorder,
                ),
            )
        }

        // Non-frame-owned flat packs must preserve their flat border in resolveChromeSurfaceBorder.
        val nonFrameBorder = BorderStroke(1.dp, Color.Gray)
        assertEquals(
            nonFrameBorder,
            resolveChromeSurfaceBorder(
                pack = LayoutPacks.BRUTALIST,
                border = nonFrameBorder,
            ),
        )
    }

    @Test
    fun rememberChromeArtDecoMetallicStyleResolvesMetallicGradientAndDegradesOnCollapsedMotion() {
        var activePaletteKey by mutableStateOf("deco")
        var activeLayout by mutableStateOf(LayoutPacks.RULE_RAIL)
        var collapseMotion by mutableStateOf(false)
        var highContrastOverride by mutableStateOf(false)
        var observedStyle: ArtDecoMetallicStyle? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = activeLayout,
                highContrastOverride = highContrastOverride,
            ) {
                val motion = if (collapseMotion) {
                    MotionResolver.collapsedFor(MotionProfile.EXPRESSIVE)
                } else {
                    LocalLinkpointMotion.current
                }
                CompositionLocalProvider(LocalLinkpointMotion provides motion) {
                    observedStyle = rememberChromeArtDecoMetallicStyle(
                        pack = activeLayout,
                        accentColor = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val decoNormal = observedStyle
        assertNotNull("RULE_RAIL + deco must resolve an ArtDecoMetallicStyle", decoNormal)
        assertTrue("RULE_RAIL + deco normal motion must enable metallic gradient", decoNormal!!.useGradient)
        assertEquals(MetallicVariant.GOLD, decoNormal.variant)
        assertTrue("Metallic gradient must have multiple stops", decoNormal.gradientStops.size >= 4)

        collapseMotion = true
        composeRule.waitForIdle()
        val decoReduced = observedStyle
        assertNotNull("RULE_RAIL + deco collapsed motion must still resolve style", decoReduced)
        assertFalse("RULE_RAIL + deco collapsed motion must degrade metallic gradient to solid", decoReduced!!.useGradient)
        assertEquals(1, decoReduced.gradientStops.size)

        collapseMotion = false
        highContrastOverride = true
        composeRule.waitForIdle()
        val decoHighContrast = observedStyle
        assertNotNull("RULE_RAIL + deco high contrast must still resolve style", decoHighContrast)
        assertFalse("RULE_RAIL + deco high contrast must degrade metallic gradient to solid", decoHighContrast!!.useGradient)
        assertEquals(1, decoHighContrast.gradientStops.size)
        assertEquals(
            "High contrast subtle color must promote to opaque solidColor",
            decoHighContrast.solidColor,
            decoHighContrast.subtleColor,
        )

        highContrastOverride = false
        activePaletteKey = "ink"
        composeRule.waitForIdle()
        val inkNormal = observedStyle
        assertNotNull("RULE_RAIL + non-metallic ink must resolve fallback style", inkNormal)
        assertFalse("Non-metallic palette must not enable metallic gradient", inkNormal!!.useGradient)

        activePaletteKey = "deco"
        activeLayout = LayoutPacks.BRUTALIST
        composeRule.waitForIdle()
        assertNull("Non-Art-Deco pack must return null from rememberChromeArtDecoMetallicStyle", observedStyle)
    }

    @Test
    fun artDecoSharedChromeSurfacesRenderAcrossDecoInkAndCollapsedMotion() {
        var activePaletteKey by mutableStateOf("deco")
        var collapseMotion by mutableStateOf(false)
        var showDialog by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                val motion = if (collapseMotion) {
                    MotionResolver.collapsedFor(MotionProfile.EXPRESSIVE)
                } else {
                    LocalLinkpointMotion.current
                }
                CompositionLocalProvider(LocalLinkpointMotion provides motion) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedToolPanel(
                            title = "Art Deco Panel",
                            modifier = Modifier.testTag("art_deco_tool_panel"),
                        ) {
                            Text("Panel Content ($activePaletteKey)")
                        }
                        ThemedDockedSheetSurface(
                            modifier = Modifier.testTag("art_deco_bottom_sheet"),
                            paneTitleText = "Art Deco Sheet",
                            applyNavigationBarsPadding = false,
                            applyImePadding = false,
                        ) {
                            Text(
                                text = "Sheet Content ($activePaletteKey)",
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                        ShellBottomBarContainer(
                            minHeight = 48.dp,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(4.dp),
                            applySystemBarPadding = false,
                            applySurfaceTreatment = true,
                            containerModifier = Modifier.testTag("art_deco_decorated_chrome_surface"),
                        ) {
                            Text("Shell Chrome ($activePaletteKey)")
                        }
                    }
                    if (showDialog) {
                        ThemedDialog(
                            onDismissRequest = { showDialog = false },
                            title = "Art Deco Dialog",
                            content = {
                                Text("Dialog Body ($activePaletteKey)")
                            },
                            confirmButton = {
                                Text("OK")
                            },
                        )
                    }
                }
            }
        }

        for ((paletteKey, reduced) in listOf("deco" to false, "deco" to true, "ink" to false)) {
            activePaletteKey = paletteKey
            collapseMotion = reduced
            showDialog = false
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("art_deco_tool_panel").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("art_deco_bottom_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("art_deco_decorated_chrome_surface").assertIsDisplayed()

            showDialog = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Dialog Body ($paletteKey)").assertIsDisplayed()
        }
    }

    @Test
    fun artDecoTouchCockpitHeaderFrameStyleSuppressesBorderAndUsesRectangleShape() {
        val fallbackBorder = BorderStroke(1.dp, Color(0xFFD4AF37))
        val artDecoStyle = resolveTouchCockpitHeaderFrameStyle(
            navChrome = NavChrome.LEFT_RAIL,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(RectangleShape, artDecoStyle.shape)
        assertNull(
            "Art Deco TouchCockpitHeader must suppress flat fallbackBorder when artDecoSteppedFrame owns perimeter",
            artDecoStyle.border,
        )
        assertEquals(0.dp, artDecoStyle.chamferSize)

        val defaultStyle = resolveTouchCockpitHeaderFrameStyle(
            navChrome = LayoutPacks.DEFAULT.navChrome,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(RectangleShape, defaultStyle.shape)
        assertEquals(fallbackBorder, defaultStyle.border)
        assertEquals(0.dp, defaultStyle.chamferSize)

        val stargateStyle = resolveTouchCockpitHeaderFrameStyle(
            navChrome = NavChrome.STARGATE_COMMAND,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(RectangleShape, stargateStyle.shape)
        assertNull(stargateStyle.border)
        assertEquals(0.dp, stargateStyle.chamferSize)
    }

    @Test
    fun artDecoWorldStatsCompactRenderStripRendersUnderRuleRail() {
        val statsFlow = MutableStateFlow(
            WorldStats(
                fps = 45,
                drawn = 120,
                objectsInRegion = 180,
                avatars = 4,
                vramUsedMb = 96,
            ),
        )
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        var activePaletteKey by mutableStateOf("deco")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                WorldStatsAndPerformanceOverlay(
                    perfMonitorEnabled = false,
                    showRenderStats = true,
                    latestWorldStatsFlow = statsFlow,
                    preloadTelemetryFlow = preloadFlow,
                    vramBudgetMb = 512,
                    developerMode = false,
                    onDisablePerfMonitor = {},
                )
            }
        }

        for (paletteKey in listOf("deco", "ink")) {
            activePaletteKey = paletteKey
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_render_stats_overlay").assertIsDisplayed()
        }
    }

    @Test
    fun artDecoWorldChatMiniFeedRendersCleanlyUnderRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val focusRequester = remember { FocusRequester() }
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = focusRequester,
                    onOpenFullChat = {},
                    feedExpanded = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
    }

    @Test
    fun artDecoWorldTouchCockpitRendersCleanlyUnderRuleRail() {
        val cameraRig = CameraRig()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
            ) {
                WorldTouchCockpit(
                    presentationState = ExternalPresentationState(
                        activeDisplayName = "Theater Display",
                    ),
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Chat") },
                    radarContent = { Text("Radar") },
                    inventoryContent = { Text("Inventory") },
                    phototoolsContent = { Text("Phototools") },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
        val headerNode = composeRule.onNodeWithTag("world_touch_cockpit_header")
        val _ = headerNode.assertIsDisplayed()
        val headerModifiers = headerNode.fetchSemanticsNode().layoutInfo.getModifierInfo()
        assertFalse(
            "TouchCockpitHeader must not apply a nested artDecoSteppedFrame drawWithContent modifier under RULE_RAIL",
            headerModifiers.any { it.modifier.javaClass.name.contains("DrawWithContent") },
        )
        assertFalse(
            "TouchCockpitHeader must not apply a flat BorderModifier under RULE_RAIL",
            headerModifiers.any { it.modifier.javaClass.name.contains("BorderModifier") },
        )

        // Internal Art Deco divider color calibrated against cockpit background must meet WCAG AA floors.
        for (paletteKey in listOf("deco", "ink")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            for (highContrast in listOf(false, true)) {
                val style = resolveArtDecoMetallicStyle(
                    metallic = palette.effects?.metallic,
                    fallbackAccent = cs.primary,
                    highContrast = highContrast,
                    surfaceBackground = cs.background,
                )
                val floor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
                val ratio = ColorContrast.contrastRatio(style.subtleColor, cs.background)
                assertTrue(
                    "$paletteKey hc=$highContrast WorldTouchCockpit Art Deco divider contrast $ratio < $floor",
                    ratio >= floor - 0.01,
                )
            }
        }
    }

    @Test
    fun resolveChromeSurfaceFramingSpecSuppressesBordersForArtDecoAndStargateAndPreservesOthers() {
        val sampleBorder = BorderStroke(1.dp, Color(0xFFD4AF37))
        val decoPalette = Palettes.byKey("deco")

        for (frameOwnedPack in listOf(LayoutPacks.RULE_RAIL, LayoutPacks.STARGATE)) {
            val cs = buildLinkpointColorScheme(decoPalette, frameOwnedPack)
            val spec = resolveChromeSurfaceFramingSpec(
                pack = frameOwnedPack,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                border = sampleBorder,
                highContrast = false,
            )
            assertTrue(
                "Expected frameOwnsOuterBorder=true for ${frameOwnedPack.key}",
                spec.frameOwnsOuterBorder,
            )
            assertNull(
                "Expected flat outer border suppressed for ${frameOwnedPack.key}",
                spec.surfaceBorder,
            )
            if (frameOwnedPack == LayoutPacks.STARGATE) {
                assertEquals(SurfaceCornerFrame.STARGATE_TACTICAL_FRAME, spec.surfaceCornerFrame)
                assertNotNull("Expected Stargate tactical colors", spec.stargateTacticalColors)
            } else {
                assertEquals(SurfaceCornerFrame.ART_DECO_STEPPED_FRAME, spec.surfaceCornerFrame)
                assertNull("Expected null Stargate tactical colors for Art Deco", spec.stargateTacticalColors)
            }
        }

        val preservedPacks = listOf(
            LayoutPacks.PIP_BOY,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.METRO,
            LayoutPacks.DEFAULT,
        )
        for (pack in preservedPacks) {
            val cs = buildLinkpointColorScheme(decoPalette, pack)
            val spec = resolveChromeSurfaceFramingSpec(
                pack = pack,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                border = sampleBorder,
                highContrast = false,
            )
            assertFalse(
                "Expected frameOwnsOuterBorder=false for ${pack.key}",
                spec.frameOwnsOuterBorder,
            )
            assertEquals(
                "Expected flat outer border preserved for ${pack.key}",
                sampleBorder,
                spec.surfaceBorder,
            )
            assertNull(
                "Expected null Stargate tactical colors for ${pack.key}",
                spec.stargateTacticalColors,
            )
        }
    }

    @Test
    fun chromeSurfaceFrameDispatchesExhaustivelyAcrossAllCornerFrames() {
        val decoPalette = Palettes.byKey("deco")
        val artDecoCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val artDecoModifier = Modifier.chromeSurfaceFrame(
            pack = LayoutPacks.RULE_RAIL,
            colorScheme = artDecoCs,
            containerColor = artDecoCs.surfaceContainerLow,
        )
        assertNotEquals(
            "Expected chromeSurfaceFrame to attach Art Deco stepped frame modifier",
            Modifier,
            artDecoModifier,
        )

        val stargateCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.STARGATE)
        val stargateModifier = Modifier.chromeSurfaceFrame(
            pack = LayoutPacks.STARGATE,
            colorScheme = stargateCs,
            containerColor = stargateCs.surfaceContainerLow,
        )
        assertNotEquals(
            "Expected chromeSurfaceFrame to attach Stargate tactical frame modifier",
            Modifier,
            stargateModifier,
        )

        val pipBoyCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.PIP_BOY)
        val pipBoyBase = Modifier
        assertNotEquals(
            "Expected Pip-Boy chromeSurfaceFrame to attach brackets by default",
            Modifier,
            Modifier.chromeSurfaceFrame(
                pack = LayoutPacks.PIP_BOY,
                colorScheme = pipBoyCs,
                containerColor = pipBoyCs.background,
            ),
        )
        assertSame(
            "Expected Pip-Boy chromeSurfaceFrame to be a no-op when includePipBoyBrackets=false",
            pipBoyBase,
            pipBoyBase.chromeSurfaceFrame(
                pack = LayoutPacks.PIP_BOY,
                colorScheme = pipBoyCs,
                containerColor = pipBoyCs.background,
                includePipBoyBrackets = false,
            ),
        )
        assertNotEquals(
            "Expected Pip-Boy chromeSurfaceFrame to attach brackets when includePipBoyBrackets=true",
            Modifier,
            Modifier.chromeSurfaceFrame(
                pack = LayoutPacks.PIP_BOY,
                colorScheme = pipBoyCs,
                containerColor = pipBoyCs.background,
                includePipBoyBrackets = true,
            ),
        )

        val cyberpunkCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.CYBERPUNK)
        val cyberpunkBase = Modifier
        assertSame(
            "Expected Cyberpunk chromeSurfaceFrame to be a no-op when includeCyberpunkCornerTicks=false",
            cyberpunkBase,
            cyberpunkBase.chromeSurfaceFrame(
                pack = LayoutPacks.CYBERPUNK,
                colorScheme = cyberpunkCs,
                containerColor = cyberpunkCs.surfaceContainerLow,
                includeCyberpunkCornerTicks = false,
            ),
        )
        assertNotEquals(
            "Expected Cyberpunk chromeSurfaceFrame to attach corner ticks when includeCyberpunkCornerTicks=true",
            Modifier,
            Modifier.chromeSurfaceFrame(
                pack = LayoutPacks.CYBERPUNK,
                colorScheme = cyberpunkCs,
                containerColor = cyberpunkCs.surfaceContainerLow,
                includeCyberpunkCornerTicks = true,
            ),
        )

        for (nonePack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.DEFAULT)) {
            val cs = buildLinkpointColorScheme(decoPalette, nonePack)
            val base = Modifier
            assertSame(
                "Expected chromeSurfaceFrame to be a no-op for ${nonePack.key}",
                base,
                base.chromeSurfaceFrame(
                    pack = nonePack,
                    colorScheme = cs,
                    containerColor = cs.surfaceContainerLow,
                    includePipBoyBrackets = true,
                    includeCyberpunkCornerTicks = true,
                ),
            )
        }
    }

    @Test
    fun artDecoDropdownAndSnackbarSuppressFlatBordersAndAttachSharedFrameModifier() {
        val palettes = listOf(Palettes.byKey("deco"), Palettes.byKey("ink"))
        for (palette in palettes) {
            for (frameOwnedPack in listOf(LayoutPacks.RULE_RAIL, LayoutPacks.STARGATE)) {
                val cs = buildLinkpointColorScheme(palette, frameOwnedPack)
                val extra = buildLinkpointExtraColors(palette, frameOwnedPack)
                val look = LookResolver.resolve(frameOwnedPack, cs, extra)

                val dropdownStyle = resolveThemedDropdownContainerStyle(look)
                assertNull(
                    "${palette.key}/${frameOwnedPack.key} dropdown must suppress flat outer border",
                    dropdownStyle.border,
                )
                assertTrue(
                    "${palette.key}/${frameOwnedPack.key} chromeShadowElevation must be > 0.dp",
                    look.chromeShadowElevation > 0.dp,
                )
                assertTrue(
                    "${palette.key}/${frameOwnedPack.key} overlayShadowElevation must be > 0.dp",
                    look.overlayShadowElevation > 0.dp,
                )
                assertEquals(
                    "${palette.key}/${frameOwnedPack.key} dropdown shadow must match overlayShadowElevation",
                    look.overlayShadowElevation,
                    dropdownStyle.shadowElevation,
                )
                if (frameOwnedPack == LayoutPacks.RULE_RAIL) {
                    assertEquals(
                        "${palette.key}/RULE_RAIL inline cardElevation must remain 0.dp",
                        0.dp,
                        look.cardElevation,
                    )
                }

                val snackbarStyle = resolveLinkpointSnackbarStyle(look, cs, frameOwnedPack)
                assertNull(
                    "${palette.key}/${frameOwnedPack.key} snackbar must suppress flat outer border",
                    snackbarStyle.border,
                )
                assertTrue(
                    "${palette.key}/${frameOwnedPack.key} snackbar elevation must be >= 6.dp",
                    snackbarStyle.elevation >= 6.dp,
                )
            }

            for (borderedPack in listOf(LayoutPacks.PIP_BOY, LayoutPacks.CYBERPUNK, LayoutPacks.LIQUID_GLASS)) {
                val cs = buildLinkpointColorScheme(palette, borderedPack)
                val extra = buildLinkpointExtraColors(palette, borderedPack)
                val look = LookResolver.resolve(borderedPack, cs, extra)

                val dropdownStyle = resolveThemedDropdownContainerStyle(look)
                assertNotNull(
                    "${palette.key}/${borderedPack.key} dropdown must preserve flat outer border",
                    dropdownStyle.border,
                )
            }
        }

        var capturedDropdownModifier: Modifier = Modifier
        var capturedSharedFrameModifier: Modifier = Modifier
        var reducedMotion by mutableStateOf(false)

        composeRule.setContent {
            val motion = MotionResolver.resolve(if (reducedMotion) MotionProfile.REDUCED else MotionProfile.STANDARD)
            CompositionLocalProvider(LocalLinkpointMotion provides motion) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val (style, policy) = resolveThemedDropdownSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                    )
                    capturedDropdownModifier = Modifier.themedDropdownSurfaceTreatment(
                        style = style,
                        containerColor = style.containerColor,
                        surfacePolicy = policy,
                        shape = style.shape,
                    )
                    capturedSharedFrameModifier = Modifier.rememberChromeSurfaceFrame(
                        pack = LayoutPacks.RULE_RAIL,
                        colorScheme = cs,
                        containerColor = cs.surfaceContainerLow,
                    )
                }
            }
        }

        for (isReduced in listOf(false, true)) {
            reducedMotion = isReduced
            composeRule.waitForIdle()
            assertNotEquals(
                "Expected Art Deco themedDropdownSurfaceTreatment to attach stepped frame (reducedMotion=$isReduced)",
                Modifier,
                capturedDropdownModifier,
            )
            assertNotEquals(
                "Expected Art Deco rememberChromeSurfaceFrame to attach stepped frame (reducedMotion=$isReduced)",
                Modifier,
                capturedSharedFrameModifier,
            )
        }
    }

    @Test
    fun artDecoParcelAudioBarChatComposerSnackbarAndDropdownRenderWithPreservedTagsAndTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var paletteKey by mutableStateOf("deco")
        var reducedMotion by mutableStateOf(false)
        val snackbarHostState = SnackbarHostState()
        val audioState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/deco",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Gatsby Lounge", station = "Empire Radio"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f)

        composeRule.setContent {
            val motion = MotionResolver.resolve(if (reducedMotion) MotionProfile.REDUCED else MotionProfile.STANDARD)
            CompositionLocalProvider(LocalLinkpointMotion provides motion) {
                LinkpointTheme(
                    palette = Palettes.byKey(paletteKey),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    LaunchedEffect(Unit) {
                        val _ = snackbarHostState.showSnackbar(
                            message = "Layout saved",
                            actionLabel = "Undo",
                            withDismissAction = true,
                            duration = SnackbarDuration.Indefinite,
                        )
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            ParcelAudioBarContent(
                                audioState = audioState,
                                audioSettings = audioSettings,
                                compact = false,
                                onPrimaryAction = {},
                                onToggleMusicMute = {},
                                onVolumeChange = {},
                            )
                            Composer(
                                host = app.host,
                                text = "",
                                onText = {},
                                hint = "Send message",
                                onSend = {},
                            )
                            ThemedDropdownMenu(
                                expanded = true,
                                onDismissRequest = {},
                                modifier = Modifier.testTag("art_deco_dropdown_menu"),
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text("Export Preset") },
                                    onClick = {},
                                )
                            }
                        }
                        LinkpointSnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }

        for (targetPalette in listOf("deco", "ink")) {
            for (isReduced in listOf(false, true)) {
                composeRule.runOnIdle {
                    paletteKey = targetPalette
                    reducedMotion = isReduced
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("chat_composer_bar").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("undo_snackbar_action")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("undo_snackbar_dismiss")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("art_deco_dropdown_menu").assertIsDisplayed()
                val _ = composeRule.onNodeWithText("Export Preset").assertIsDisplayed()
            }
        }
    }

    @Test
    fun rememberHighContrastEnabledAndChromeArtDecoMetallicStyleRecomposeOnHighContrastOverrideToggle() {
        var highContrastOverride by mutableStateOf<Boolean?>(false)
        var observedHighContrast = true
        var observedStyle: ArtDecoMetallicStyle? = null
        val fallbackAccent = Color(0xFFE8BD38)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = highContrastOverride,
            ) {
                observedHighContrast = rememberHighContrastEnabled()
                observedStyle = rememberChromeArtDecoMetallicStyle(
                    pack = LayoutPacks.RULE_RAIL,
                    accentColor = fallbackAccent,
                )
            }
        }

        composeRule.waitForIdle()
        assertFalse("rememberHighContrastEnabled must be false when highContrastOverride=false", observedHighContrast)
        val initialStyle = requireNotNull(observedStyle)
        assertTrue("Art Deco metallic style must use gradient when high contrast is off", initialStyle.useGradient)
        assertEquals(Color(0xFFD4AF37), initialStyle.solidColor)
        assertNotEquals("Expected attenuated subtleColor when high contrast is off", initialStyle.solidColor, initialStyle.subtleColor)
        assertTrue("Expected multi-stop metallic gradient when high contrast is off", initialStyle.gradientStops.size >= 4)

        highContrastOverride = true
        composeRule.waitForIdle()
        assertTrue("rememberHighContrastEnabled must recompose to true on highContrastOverride=true", observedHighContrast)
        val highContrastStyle = requireNotNull(observedStyle)
        assertFalse("Art Deco metallic style must disable gradient when high contrast is active", highContrastStyle.useGradient)
        assertEquals(Color(0xFFD4AF37), highContrastStyle.solidColor)
        assertEquals("Subtle stroke must upgrade to full solid stroke color in high contrast", highContrastStyle.solidColor, highContrastStyle.subtleColor)
        assertEquals(listOf(Color(0xFFD4AF37)), highContrastStyle.gradientStops)

        highContrastOverride = false
        composeRule.waitForIdle()
        assertFalse("rememberHighContrastEnabled must recompose back to false on highContrastOverride=false", observedHighContrast)
        val restoredStyle = requireNotNull(observedStyle)
        assertTrue("Art Deco metallic style must restore gradient when high contrast turns off", restoredStyle.useGradient)
        assertEquals(Color(0xFFD4AF37), restoredStyle.solidColor)
        assertNotEquals("Expected attenuated subtleColor when high contrast turns off", restoredStyle.solidColor, restoredStyle.subtleColor)
        assertTrue("Expected multi-stop metallic gradient when high contrast turns off", restoredStyle.gradientStops.size >= 4)
    }

    @Test
    fun rememberHighContrastEnabledDefaultsToFalseOutsideLinkpointTheme() {
        var observedHighContrast = true

        composeRule.setContent {
            observedHighContrast = rememberHighContrastEnabled()
        }

        composeRule.waitForIdle()
        assertFalse("rememberHighContrastEnabled must default to false outside LinkpointTheme", observedHighContrast)
    }

    @Test
    fun moreHubSuppressesProfileAndTileBorderWhilePreservingSectionBorderAndTouchTargetsUnderRuleRail() {
        val artDecoPack = LayoutPacks.RULE_RAIL
        val decoPalette = Palettes.byKey("deco")
        val artDecoLook = LookResolver.resolve(
            artDecoPack,
            buildLinkpointColorScheme(decoPalette, artDecoPack),
            buildLinkpointExtraColors(decoPalette, artDecoPack),
        )
        for (glassEnabled in listOf(true, false)) {
            val config = resolveMoreHubChromeConfig(
                layout = artDecoPack,
                look = artDecoLook,
                glassEnabled = glassEnabled,
            )
            assertNull(
                "RULE_RAIL MoreHub must suppress profileAndTileBorder so artDecoSteppedFrame owns outer perimeter (glass=$glassEnabled)",
                config.profileAndTileBorder,
            )
            assertNotNull(
                "RULE_RAIL MoreHub must keep sectionCardBorder intact (glass=$glassEnabled)",
                config.sectionCardBorder,
            )
        }

        val cyberpunkPack = LayoutPacks.CYBERPUNK
        val cyberpunkLook = LookResolver.resolve(
            cyberpunkPack,
            buildLinkpointColorScheme(decoPalette, cyberpunkPack),
            buildLinkpointExtraColors(decoPalette, cyberpunkPack),
        )
        val cyberpunkConfig = resolveMoreHubChromeConfig(
            layout = cyberpunkPack,
            look = cyberpunkLook,
            glassEnabled = false,
        )
        assertNotNull(
            "CYBERPUNK MoreHub must preserve profileAndTileBorder",
            cyberpunkConfig.profileAndTileBorder,
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = artDecoPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    MoreScreen(host = app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_section_toggle_system_and_account"))
        val _ = composeRule.onNodeWithTag("more_section_toggle_system_and_account").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_settings"))
        val _ = composeRule.onNodeWithTag("more_item_settings")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
    }

    @Test
    fun artDecoInverseSurfaceCalibrationMeetsWcagContrastAcrossAllCanonicalPalettes() {
        assertTrue(
            "Expected all 64 canonical palettes to be present",
            Palettes.ALL.size >= 64,
        )
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val inverseBg = cs.inverseSurface.copy(alpha = 1f)
            val metallic = palette.effects?.metallic

            for (metallicInput in listOf(metallic, null)) {
                val modeLabel = if (metallicInput != null) "metallic" else "fallback"

                val standard = resolveArtDecoMetallicStyle(
                    metallic = metallicInput,
                    fallbackAccent = cs.primary,
                    reducedMotion = false,
                    highContrast = false,
                    surfaceBackground = cs.inverseSurface,
                )
                assertTrue(
                    "${palette.key} ($modeLabel) standard solidColor must meet 3.0:1 on inverseSurface",
                    ColorContrast.contrastRatio(standard.solidColor, inverseBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "${palette.key} ($modeLabel) standard subtleColor must meet 3.0:1 on inverseSurface",
                    ColorContrast.contrastRatio(standard.subtleColor, inverseBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                standard.gradientStops.forEachIndexed { idx, stop ->
                    assertTrue(
                        "${palette.key} ($modeLabel) standard gradientStop[$idx] must meet 3.0:1 on inverseSurface",
                        ColorContrast.contrastRatio(stop, inverseBg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }

                val highContrast = resolveArtDecoMetallicStyle(
                    metallic = metallicInput,
                    fallbackAccent = cs.primary,
                    reducedMotion = false,
                    highContrast = true,
                    surfaceBackground = cs.inverseSurface,
                )
                assertFalse(
                    "${palette.key} ($modeLabel) highContrast must degrade metallic gradient to solid",
                    highContrast.useGradient,
                )
                assertEquals(
                    "${palette.key} ($modeLabel) highContrast must collapse gradientStops to solidColor",
                    listOf(highContrast.solidColor),
                    highContrast.gradientStops,
                )
                assertEquals(
                    "${palette.key} ($modeLabel) highContrast must promote subtleColor to solidColor",
                    highContrast.solidColor,
                    highContrast.subtleColor,
                )
                assertTrue(
                    "${palette.key} ($modeLabel) highContrast solidColor must meet 4.5:1 on inverseSurface",
                    ColorContrast.contrastRatio(highContrast.solidColor, inverseBg) >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun rememberChromeArtDecoMetallicStyleForwardsSurfaceBackgroundAndExplicitHighContrast() {
        val customLightSurface = Color(0xFFF6F1E4)
        val customDarkSurface = Color(0xFF10131A)
        var inverseBg = Color.Unspecified
        var inverseStandardStyle: ArtDecoMetallicStyle? = null
        var inverseExplicitHighContrastStyle: ArtDecoMetallicStyle? = null
        var customLightStandardStyle: ArtDecoMetallicStyle? = null
        var customLightHighContrastStyle: ArtDecoMetallicStyle? = null
        var customDarkStandardStyle: ArtDecoMetallicStyle? = null
        var customDarkHighContrastStyle: ArtDecoMetallicStyle? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                inverseBg = cs.inverseSurface.copy(alpha = 1f)
                inverseStandardStyle = rememberChromeArtDecoMetallicStyle(
                    pack = LayoutPacks.RULE_RAIL,
                    accentColor = cs.primary,
                    surfaceBackground = cs.inverseSurface,
                )
                inverseExplicitHighContrastStyle = rememberChromeArtDecoMetallicStyle(
                    pack = LayoutPacks.RULE_RAIL,
                    accentColor = cs.primary,
                    surfaceBackground = cs.inverseSurface,
                    highContrast = true,
                )
                customLightStandardStyle = rememberChromeArtDecoMetallicStyle(
                    pack = LayoutPacks.RULE_RAIL,
                    accentColor = cs.primary,
                    surfaceBackground = customLightSurface,
                    highContrast = false,
                )
                customLightHighContrastStyle = rememberChromeArtDecoMetallicStyle(
                    pack = LayoutPacks.RULE_RAIL,
                    accentColor = cs.primary,
                    surfaceBackground = customLightSurface,
                    highContrast = true,
                )
                customDarkStandardStyle = rememberChromeArtDecoMetallicStyle(
                    pack = LayoutPacks.RULE_RAIL,
                    accentColor = cs.primary,
                    surfaceBackground = customDarkSurface,
                    highContrast = false,
                )
                customDarkHighContrastStyle = rememberChromeArtDecoMetallicStyle(
                    pack = LayoutPacks.RULE_RAIL,
                    accentColor = cs.primary,
                    surfaceBackground = customDarkSurface,
                    highContrast = true,
                )
            }
        }
        composeRule.waitForIdle()

        val invStd = requireNotNull(inverseStandardStyle)
        assertTrue(
            "deco inverseSurface standard solidColor must meet 3.0:1",
            ColorContrast.contrastRatio(invStd.solidColor, inverseBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "deco inverseSurface standard subtleColor must meet 3.0:1",
            ColorContrast.contrastRatio(invStd.subtleColor, inverseBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        invStd.gradientStops.forEach { stop ->
            assertTrue(
                "deco inverseSurface standard gradient stop must meet 3.0:1",
                ColorContrast.contrastRatio(stop, inverseBg) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        val invHc = requireNotNull(inverseExplicitHighContrastStyle)
        assertFalse(
            "Explicit highContrast=true must degrade metallic gradient even when theme highContrastOverride=false",
            invHc.useGradient,
        )
        assertEquals(listOf(invHc.solidColor), invHc.gradientStops)
        assertEquals(invHc.solidColor, invHc.subtleColor)
        assertTrue(
            "deco inverseSurface explicit highContrast must meet 4.5:1",
            ColorContrast.contrastRatio(invHc.solidColor, inverseBg) >= ColorContrast.WCAG_AA_TEXT,
        )

        for ((label, bg, std, hc) in listOf(
            Quad("customLight", customLightSurface, requireNotNull(customLightStandardStyle), requireNotNull(customLightHighContrastStyle)),
            Quad("customDark", customDarkSurface, requireNotNull(customDarkStandardStyle), requireNotNull(customDarkHighContrastStyle)),
        )) {
            assertTrue(
                "$label standard solidColor must meet 3.0:1",
                ColorContrast.contrastRatio(std.solidColor, bg) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$label standard subtleColor must meet 3.0:1",
                ColorContrast.contrastRatio(std.subtleColor, bg) >= ColorContrast.WCAG_AA_CHROME,
            )
            std.gradientStops.forEach { stop ->
                assertTrue(
                    "$label standard gradient stop must meet 3.0:1",
                    ColorContrast.contrastRatio(stop, bg) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
            assertFalse("$label highContrast must disable gradient", hc.useGradient)
            assertEquals(listOf(hc.solidColor), hc.gradientStops)
            assertEquals(hc.solidColor, hc.subtleColor)
            assertTrue(
                "$label highContrast solidColor must meet 4.5:1",
                ColorContrast.contrastRatio(hc.solidColor, bg) >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun artDecoCustomSurfaceDialogAndChromeFallbacksRenderAcrossStandardAndHighContrastModes() {
        val customLightSurface = Color(0xFFF6F1E4)
        val customDarkSurface = Color(0xFF10131A)
        var paletteKey by mutableStateOf("deco")
        var layoutPack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var highContrastOverride by mutableStateOf(false)
        var dialogSurfaceColor by mutableStateOf(customLightSurface)
        var capturedFrameModifier: Modifier = Modifier
        var capturedFallbackFrameModifier: Modifier = Modifier
        var capturedDecorModifier: Modifier = Modifier
        var capturedFallbackDecorModifier: Modifier = Modifier

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = layoutPack,
                highContrastOverride = highContrastOverride,
            ) {
                val cs = MaterialTheme.colorScheme
                capturedFrameModifier = Modifier.rememberChromeSurfaceFrame(
                    pack = layoutPack,
                    colorScheme = cs,
                    containerColor = cs.inverseSurface,
                    highContrast = highContrastOverride,
                )
                capturedFallbackFrameModifier = Modifier.chromeSurfaceFrame(
                    pack = layoutPack,
                    colorScheme = cs,
                    containerColor = cs.inverseSurface,
                    highContrast = highContrastOverride,
                )
                capturedDecorModifier = Modifier.rememberThemedChromeSurfaceDecoration(
                    pack = layoutPack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    containerColorOverride = dialogSurfaceColor,
                )
                capturedFallbackDecorModifier = Modifier.themedChromeSurfaceDecoration(
                    pack = layoutPack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    containerColorOverride = dialogSurfaceColor,
                    highContrast = highContrastOverride,
                )
                ThemedDialog(
                    onDismissRequest = {},
                    headerContent = { _, _, _ ->
                        Text("Calibrated Dialog")
                    },
                    containerColor = dialogSurfaceColor,
                    content = {
                        Text("Custom surface body ($paletteKey, hc=$highContrastOverride)")
                    },
                    confirmButton = {
                        Text("OK")
                    },
                )
            }
        }

        for (targetPalette in listOf("deco", "ink")) {
            for (hc in listOf(false, true)) {
                for (surface in listOf(customLightSurface, customDarkSurface)) {
                    composeRule.runOnIdle {
                        paletteKey = targetPalette
                        layoutPack = LayoutPacks.RULE_RAIL
                        highContrastOverride = hc
                        dialogSurfaceColor = surface
                    }
                    composeRule.waitForIdle()
                    assertNotEquals(Modifier, capturedFrameModifier)
                    assertNotEquals(Modifier, capturedFallbackFrameModifier)
                    assertNotEquals(Modifier, capturedDecorModifier)
                    assertNotEquals(Modifier, capturedFallbackDecorModifier)
                    val _ = composeRule.onNodeWithText("Custom surface body ($targetPalette, hc=$hc)")
                        .assertIsDisplayed()
                }
            }
        }

        // Default transparent shader backdrop on LIQUID_GLASS must remain intact when containerColor is unspecified.
        composeRule.runOnIdle {
            paletteKey = "liquid_glass"
            layoutPack = LayoutPacks.LIQUID_GLASS
            highContrastOverride = false
            dialogSurfaceColor = Color.Unspecified
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Custom surface body (liquid_glass, hc=false)")
            .assertIsDisplayed()
    }

    @Test
    fun artDecoDialogsRenderGildedFooterRuleAndSteppedSheetDragHandleWhileSwissKeepsExistingChrome() {
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var highContrast by mutableStateOf(false)
        var showAlertDialog by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val tokens = modalChromeTokens(
                    pack = activePack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    resolvedLook = look,
                )
                Column(modifier = Modifier.fillMaxSize()) {
                    ThemedSheetDragHandle(
                        style = sheetDragHandleStyleFor(activePack),
                        color = tokens.dragHandleColor,
                        surfaceBackground = tokens.opaqueSurfaceRef,
                    )
                    if (showAlertDialog) {
                        ThemedAlertDialog(
                            onDismissRequest = {},
                            title = { Text("Art Deco Alert") },
                            text = { Text("Alert body") },
                            confirmButton = {
                                ThemedButton(onClick = {}, playInteractionSound = false) {
                                    Text("Apply")
                                }
                            },
                            playTransitionSound = false,
                        )
                    } else {
                        ThemedDialog(
                            title = "Art Deco Dialog",
                            onDismissRequest = {},
                            playTransitionSound = false,
                            confirmButton = {
                                ThemedButton(onClick = {}, playInteractionSound = false) {
                                    Text("Apply")
                                }
                            },
                        ) {
                            Text("Dialog body")
                        }
                    }
                }
            }
        }

        // Standard Art Deco: gilded footer rule + stepped sheet drag handle.
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(THEMED_SHEET_ART_DECO_DRAG_HANDLE_TAG).assertIsDisplayed()

        // High-contrast Art Deco + ThemedAlertDialog delegation: still renders Art Deco footer rule and handle.
        composeRule.runOnIdle {
            highContrast = true
            showAlertDialog = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(THEMED_SHEET_ART_DECO_DRAG_HANDLE_TAG).assertIsDisplayed()

        // Swiss Grid (CardStyle.RULE, NavChrome.SWISS_GRID): keeps Swiss hairline footer and SHARP_BAR handle.
        composeRule.runOnIdle {
            activePack = LayoutPacks.SWISS
            highContrast = false
            showAlertDialog = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_SHEET_ART_DECO_DRAG_HANDLE_TAG).assertDoesNotExist()
    }

    @Test
    fun artDecoToolPanelFooterRendersSteppedGoldRuleAcrossStandardHighContrastAndReducedMotion() {
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                val baseMotion = LocalLinkpointMotion.current
                val effectiveMotion = if (reducedMotion) {
                    MotionResolver.resolve(MotionProfile.REDUCED)
                } else {
                    baseMotion
                }
                CompositionLocalProvider(LocalLinkpointMotion provides effectiveMotion) {
                    ThemedToolPanel(
                        title = "Quick Prefs",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                        footer = {
                            Text("Apply Preferences")
                        },
                    ) {
                        Text("Panel Body")
                    }
                }
            }
        }

        for ((hc, rm) in listOf(false to false, true to false, false to true)) {
            composeRule.runOnIdle {
                activePack = LayoutPacks.RULE_RAIL
                highContrast = hc
                reducedMotion = rm
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
                .assertIsDisplayed()
                .assertHeightIsEqualTo(6.dp)
        }

        // Non-Art-Deco packs preserve their existing footer divider styles.
        composeRule.runOnIdle {
            activePack = LayoutPacks.POLISHED
            highContrast = false
            reducedMotion = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(0.5.dp)

        composeRule.runOnIdle {
            activePack = LayoutPacks.SWISS
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(1.dp)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun artDecoTitlelessBottomSheetFooterRendersSteppedGoldRuleAcrossStandardHighContrastAndReducedMotion() {
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                val baseMotion = LocalLinkpointMotion.current
                val effectiveMotion = if (reducedMotion) {
                    MotionResolver.resolve(MotionProfile.REDUCED)
                } else {
                    baseMotion
                }
                CompositionLocalProvider(LocalLinkpointMotion provides effectiveMotion) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    Surface(modifier = Modifier.fillMaxSize()) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Untitled Art Deco Sheet",
                            sheetState = sheetState,
                            playTransitionSound = false,
                            footer = {
                                Text("Close Sheet")
                            },
                        ) {
                            Text("Untitled Sheet Body")
                        }
                    }
                }
            }
        }

        for ((hc, rm) in listOf(false to false, true to false, false to true)) {
            composeRule.runOnIdle {
                activePack = LayoutPacks.RULE_RAIL
                highContrast = hc
                reducedMotion = rm
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("bottom_sheet_footer_divider")
                .assertIsDisplayed()
                .assertHeightIsEqualTo(6.dp)
        }

        // Non-Art-Deco packs with DialogFooterDividerKind.NONE omit the untitled sheet footer divider.
        composeRule.runOnIdle {
            activePack = LayoutPacks.POLISHED
            highContrast = false
            reducedMotion = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bottom_sheet_footer_divider").assertDoesNotExist()

        // Terminal CRT preserves its subtle untitled sheet footer divider.
        composeRule.runOnIdle {
            activePack = LayoutPacks.TERMINAL
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(0.5.dp)
    }

    @Test
    fun artDecoRuleAndRailShellCompactBottomBarRendersSteppedRuleAndSuppressesFlatBorder() {
        val sampleBorder = BorderStroke(1.dp, Color(0xFFD4AF37))
        assertNull(
            "ShellBottomBarContainer must continue suppressing chromeBorder when topDividerStyle is DOUBLE_EDITORIAL",
            resolveShellBottomBarBorder(
                chromeBorder = sampleBorder,
                topDividerStyle = ThemedDividerStyle.DOUBLE_EDITORIAL,
            ),
        )
        assertSame(
            sampleBorder,
            resolveShellBottomBarBorder(
                chromeBorder = sampleBorder,
                topDividerStyle = ThemedDividerStyle.SINGLE,
            ),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = highContrast,
            ) {
                val baseMotion = LocalLinkpointMotion.current
                val effectiveMotion = if (reducedMotion) {
                    MotionResolver.resolve(MotionProfile.REDUCED)
                } else {
                    baseMotion
                }
                CompositionLocalProvider(LocalLinkpointMotion provides effectiveMotion) {
                    Box(Modifier.size(width = 390.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LEFT_RAIL,
                            state = ShellChromeState(
                                title = "Local Chat",
                                subtitle = "Welcome Island",
                                balance = "L$1,250",
                                isWide = false,
                                isCompactHeight = false,
                                viewportWidthDp = 390.dp,
                                isUltraCompactWidth = false,
                                snack = SnackbarHostState(),
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.CHAT,
                                onSelectDestination = {},
                                destinationBadges = emptyMap(),
                                navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                                layout = LocalLinkpointLayout.current,
                                look = LocalLinkpointLook.current,
                            ),
                        ) {
                            Text("Rule and Rail Compact Body")
                        }
                    }
                }
            }
        }

        for ((hc, rm) in listOf(false to false, true to false, false to true)) {
            composeRule.runOnIdle {
                highContrast = hc
                reducedMotion = rm
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_rule_rail_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shell_rule_rail_bottom_divider")
                .assertIsDisplayed()
                .assertHeightIsEqualTo(6.dp)
        }
    }

    @Test
    fun artDecoNonWorldSplitHostResolvesCalibratedMetallicChromeAndRendersToggleAndHingeControls() {
        val decoPalette = Palettes.byKey("deco")
        val metallic = decoPalette.effects?.metallic
        val standardCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL, highContrast = false)
        val standardExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL, standardCs, highContrast = false)
        val standardLook = LookResolver.resolve(LayoutPacks.RULE_RAIL, standardCs, standardExtra, highContrast = false)
        val hcCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.RULE_RAIL, hcCs, hcExtra, highContrast = true)

        val standardStyle = requireNotNull(
            resolveNonWorldSplitArtDecoStyle(
                navChrome = NavChrome.LEFT_RAIL,
                metallic = metallic,
                fallbackAccent = standardCs.primary,
                surfaceBackground = standardLook.panelSurface,
                reducedMotion = false,
                highContrast = false,
            ),
        )
        assertTrue("Standard Art Deco split style must enable metallic gradient", standardStyle.useGradient)
        val standardDivider = requireNotNull(standardStyle.perimeterColor)
        assertTrue(
            "Standard Art Deco split divider must meet 3.0:1 against panelSurface",
            ColorContrast.contrastRatio(standardDivider, standardLook.panelSurface.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME - 0.01,
        )
        assertTrue(
            "Standard Art Deco split icon tint must meet 3.0:1 against panelSurface",
            ColorContrast.contrastRatio(standardStyle.solidColor, standardLook.panelSurface.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME - 0.01,
        )

        val reducedStyle = requireNotNull(
            resolveNonWorldSplitArtDecoStyle(
                navChrome = NavChrome.LEFT_RAIL,
                metallic = metallic,
                fallbackAccent = standardCs.primary,
                surfaceBackground = standardLook.panelSurface,
                reducedMotion = true,
                highContrast = false,
            ),
        )
        assertFalse("Reduced-motion Art Deco split style must disable gradient", reducedStyle.useGradient)
        assertEquals(listOf(reducedStyle.solidColor), reducedStyle.gradientStops)

        val highContrastStyle = requireNotNull(
            resolveNonWorldSplitArtDecoStyle(
                navChrome = NavChrome.LEFT_RAIL,
                metallic = metallic,
                fallbackAccent = hcCs.primary,
                surfaceBackground = hcLook.panelSurface,
                reducedMotion = false,
                highContrast = true,
            ),
        )
        assertFalse("High-contrast Art Deco split style must disable gradient", highContrastStyle.useGradient)
        assertEquals(highContrastStyle.perimeterColor, highContrastStyle.solidColor)
        assertTrue(
            "High-contrast Art Deco split divider must meet 4.5:1 against panelSurface",
            ColorContrast.contrastRatio(highContrastStyle.solidColor, hcLook.panelSurface.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT - 0.01,
        )

        for (nonArtDeco in listOf(NavChrome.STARGATE_COMMAND, NavChrome.CYBERPUNK, NavChrome.BOTTOM_DOCK)) {
            assertNull(
                "Expected null Art Deco split style for $nonArtDeco",
                resolveNonWorldSplitArtDecoStyle(
                    navChrome = nonArtDeco,
                    metallic = metallic,
                    fallbackAccent = standardCs.primary,
                    surfaceBackground = standardLook.panelSurface,
                ),
            )
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var sidePaneVisible by mutableStateOf(false)
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)
        var toggleClicks = 0

        fun pumpFrames() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = highContrast,
            ) {
                val baseMotion = LocalLinkpointMotion.current
                val effectiveMotion = if (reducedMotion) {
                    MotionResolver.resolve(MotionProfile.REDUCED)
                } else {
                    baseMotion
                }
                CompositionLocalProvider(LocalLinkpointMotion provides effectiveMotion) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.CHAT,
                            splitMode = splitMode,
                            posture = WindowPostureState(),
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 411f,
                            containerHeightPx = 891f,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = sidePaneVisible,
                            onToggleSidePaneVisible = { toggleClicks++ },
                        ) {
                            Text("Art Deco Primary Pane")
                        }
                    }
                }
            }
        }

        var expectedClicks = 0
        for ((hc, rm) in listOf(false to false, true to false, false to true)) {
            // Collapsed WIDE_HORIZONTAL mounts the stepped-frame Art Deco side toggle rail.
            composeRule.runOnUiThread {
                highContrast = hc
                reducedMotion = rm
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
                sidePaneVisible = false
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("non_world_split_host").assertIsDisplayed()
            composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            pumpFrames()
            expectedClicks++
            assertEquals(expectedClicks, toggleClicks)

            // Tabletop visible mode renders the stepped-frame hinge spacer; collapsed mode renders the toggle bar.
            composeRule.runOnUiThread {
                splitMode = SplitCockpitMode.TABLETOP
                sidePaneVisible = true
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
            composeRule.onNodeWithTag("non_world_split_hinge_stargate_chevron_accent").assertDoesNotExist()

            composeRule.runOnUiThread {
                sidePaneVisible = false
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            pumpFrames()
            expectedClicks++
            assertEquals(expectedClicks, toggleClicks)
        }
    }

    @Test
    fun resolveArtDecoPanelDividerInputsPreservesSemanticAccentAndOpaqueSurface() {
        val typography = Typography()
        for (paletteKey in listOf("deco", "ink")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val look = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra)
            val customAccent = cs.error

            val panelStyle = panelChromeStyle(
                pack = LayoutPacks.RULE_RAIL,
                accentColor = customAccent,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )
            assertEquals(
                "$paletteKey RULE_RAIL panel containerColor should default to translucent 0.96f alpha",
                0.96f,
                panelStyle.containerColor.alpha,
                0.001f,
            )

            val resolved = resolveArtDecoPanelDividerInputs(panelStyle, cs)
            assertEquals(
                "$paletteKey Art Deco divider must preserve custom leadingBadgeColor accent",
                customAccent,
                resolved.fallbackAccent,
            )
            assertEquals(
                "$paletteKey Art Deco divider surfaceBackground must be opaque for contrast calibration",
                1f,
                resolved.surfaceBackground.alpha,
                0.0001f,
            )
            assertEquals(
                "$paletteKey Art Deco divider surfaceBackground must match opaque panel container RGB",
                panelStyle.containerColor.copy(alpha = 1f),
                resolved.surfaceBackground,
            )

            val unspecifiedAccent = resolveArtDecoPanelDividerInputs(
                style = panelStyle.copy(leadingBadgeColor = Color.Unspecified),
                colorScheme = cs,
            )
            assertEquals(
                "$paletteKey unspecified leadingBadgeColor must fall back to colorScheme.primary",
                cs.primary,
                unspecifiedAccent.fallbackAccent,
            )

            for (emptySurface in listOf(Color.Transparent, Color.Unspecified)) {
                val fallbackSurface = resolveArtDecoPanelDividerInputs(
                    style = panelStyle.copy(containerColor = emptySurface),
                    colorScheme = cs,
                )
                assertEquals(
                    "$paletteKey empty containerColor ($emptySurface) must fall back to opaque surfaceContainerLow",
                    cs.surfaceContainerLow.copy(alpha = 1f),
                    fallbackSurface.surfaceBackground,
                )
                assertEquals(1f, fallbackSurface.surfaceBackground.alpha, 0.0001f)
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun artDecoWideShellMirrorsLeadingRailInRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    val state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "Ahern · 128,128",
                        balance = "L$2,450",
                        isWide = true,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.INVENTORY,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = state,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("art_deco_shell_rtl_content"),
                        ) {
                            Text("Art Deco Content")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val ltrRailBounds = composeRule.onNodeWithTag("shell_rule_rail_rail")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val ltrContentBounds = composeRule.onNodeWithTag("art_deco_shell_rtl_content")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In LTR, the Art Deco rail must appear to the left of main content (rail=$ltrRailBounds, content=$ltrContentBounds)",
            ltrRailBounds.right <= ltrContentBounds.left + 1f,
        )

        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()

        val rtlRailBounds = composeRule.onNodeWithTag("shell_rule_rail_rail")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val rtlContentBounds = composeRule.onNodeWithTag("art_deco_shell_rtl_content")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In RTL, the Art Deco rail must mirror to the right of main content (rail=$rtlRailBounds, content=$rtlContentBounds)",
            rtlContentBounds.right <= rtlRailBounds.left + 1f,
        )
        assertTrue(
            "In RTL, the mirrored rail left edge must shift past its LTR left edge (ltr=$ltrRailBounds, rtl=$rtlRailBounds)",
            rtlRailBounds.left > ltrRailBounds.left,
        )
    }

    @Test
    fun artDecoPanelSpineContainerMirrorsLeadingRuleSpineInRtl() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    PanelSpineContainer(
                        spine = PanelSpineStyle.ART_DECO_RULE,
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("art_deco_spine_container"),
                    ) { contentModifier ->
                        Box(
                            modifier = contentModifier
                                .fillMaxWidth()
                                .testTag("art_deco_spine_content")
                                .padding(12.dp),
                        ) {
                            Text("Art Deco Spine Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val ltrContainerBounds = composeRule.onNodeWithTag("art_deco_spine_container")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val ltrContentBounds = composeRule.onNodeWithTag("art_deco_spine_content")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val ltrLeadingOffset = ltrContentBounds.left - ltrContainerBounds.left
        val ltrTrailingOffset = ltrContainerBounds.right - ltrContentBounds.right
        assertTrue(
            "In LTR, the 3dp ART_DECO_RULE spine must offset content from the left edge (leading=$ltrLeadingOffset, trailing=$ltrTrailingOffset)",
            ltrLeadingOffset >= 2f && ltrTrailingOffset <= 1f,
        )

        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()

        val rtlContainerBounds = composeRule.onNodeWithTag("art_deco_spine_container")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val rtlContentBounds = composeRule.onNodeWithTag("art_deco_spine_content")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val rtlLeadingOffset = rtlContentBounds.left - rtlContainerBounds.left
        val rtlTrailingOffset = rtlContainerBounds.right - rtlContentBounds.right
        assertTrue(
            "In RTL, the 3dp ART_DECO_RULE spine must mirror to the right edge (leading=$rtlLeadingOffset, trailing=$rtlTrailingOffset)",
            rtlLeadingOffset <= 1f && rtlTrailingOffset >= 2f,
        )
    }

    @Test
    fun artDecoWireframePreviewRendersMirroredLeftRailInRtl() {
        val ltr = computeLeftRailWireframeGeometry(
            widthPx = 64f,
            heightPx = 48f,
            density = 1f,
            isRtl = false,
            highContrast = false,
        )
        val rtl = computeLeftRailWireframeGeometry(
            widthPx = 64f,
            heightPx = 48f,
            density = 1f,
            isRtl = true,
            highContrast = false,
        )
        assertTrue(
            "In LTR, LEFT_RAIL wireframe must order rail < divider < content (ltr=$ltr)",
            ltr.railTopLeft.x < ltr.dividerX && ltr.dividerX < ltr.contentTopLeft.x,
        )
        assertTrue(
            "In RTL, LEFT_RAIL wireframe must mirror to content < divider < rail (rtl=$rtl)",
            rtl.contentTopLeft.x < rtl.dividerX && rtl.dividerX < rtl.railTopLeft.x,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    LayoutWireframePreview(
                        chrome = NavChrome.LEFT_RAIL,
                        selected = true,
                        modifier = Modifier
                            .size(width = 64.dp, height = 48.dp)
                            .testTag("art_deco_left_rail_wireframe_rtl"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("art_deco_left_rail_wireframe_rtl")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(64.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun artDecoThemedLinearProgressIndicatorRendersHairlineRuleInRtl() {
        val ltrBounds = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = 0.65f,
            indeterminatePhase = 0f,
            reducedMotion = false,
            isRtl = false,
        )
        val rtlBounds = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = 0.65f,
            indeterminatePhase = 0f,
            reducedMotion = false,
            isRtl = true,
        )
        assertEquals(0f, ltrBounds.leftPx, 0.01f)
        assertEquals(130f, ltrBounds.widthPx, 0.01f)
        assertEquals(70f, rtlBounds.leftPx, 0.01f)
        assertEquals(130f, rtlBounds.widthPx, 0.01f)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    ThemedLinearProgressIndicator(
                        progress = { 0.65f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(HAIRLINE_RULE_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(10.dp)
    }

    private data class Quad(
        val label: String,
        val bg: Color,
        val standard: ArtDecoMetallicStyle,
        val highContrast: ArtDecoMetallicStyle,
    )
}

package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.ChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockCornerRadius
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockStrokeWidth
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import app.linkpoint.viewer.ui.components.resolveThemedBorderStroke
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedClickableSurfaceColors
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import app.linkpoint.viewer.ui.previewCardContainerColor
import app.linkpoint.viewer.ui.previewCardUsesShaderBackdrop
import app.linkpoint.viewer.ui.resolveOrbitalCanopySubtitleColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LookTokenAndControlContractPart2Test : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun pressControlThumbShapeMatchesTwoDpMicroRadiusWhilePipBoyRemainsOneDp() {
        val palette = Palettes.ALL.first()
        val press = LayoutPacks.PRESS
        val pipBoy = LayoutPacks.PIP_BOY

        val resolvedPress = LookResolver.resolve(
            press,
            buildLinkpointColorScheme(palette, press),
            buildLinkpointExtraColors(palette, press),
        )
        val resolvedPipBoy = LookResolver.resolve(
            pipBoy,
            buildLinkpointColorScheme(palette, pipBoy),
            buildLinkpointExtraColors(palette, pipBoy),
        )

        assertEquals(RoundedCornerShape(2.dp), LookResolver.controlThumbShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.controlThumbShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.controlTrackShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.controlTrackShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.checkboxShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.checkboxShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.radioShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.radioShape)
        assertEquals(CircleShape, LookResolver.avatarClipShapeFor(press))

        assertEquals(RoundedCornerShape(1.dp), LookResolver.controlThumbShapeFor(pipBoy))
        assertEquals(RoundedCornerShape(1.dp), resolvedPipBoy.controlThumbShape)
    }

    @Test
    fun terminalAndPipBoySegmentedBlockStrokeScalesWithControlBorderWidth() {
        val palette = Palettes.ALL.first()
        val terminal = LayoutPacks.TERMINAL
        val pipBoy = LayoutPacks.PIP_BOY

        val resolvedTerminal = LookResolver.resolve(
            terminal,
            buildLinkpointColorScheme(palette, terminal, highContrast = false),
            buildLinkpointExtraColors(palette, terminal),
            highContrast = false,
        )
        val resolvedTerminalHighContrast = LookResolver.resolve(
            terminal,
            buildLinkpointColorScheme(palette, terminal, highContrast = true),
            buildLinkpointExtraColors(palette, terminal),
            highContrast = true,
        )
        val resolvedPipBoy = LookResolver.resolve(
            pipBoy,
            buildLinkpointColorScheme(palette, pipBoy, highContrast = false),
            buildLinkpointExtraColors(palette, pipBoy),
            highContrast = false,
        )
        val resolvedPipBoyHighContrast = LookResolver.resolve(
            pipBoy,
            buildLinkpointColorScheme(palette, pipBoy, highContrast = true),
            buildLinkpointExtraColors(palette, pipBoy),
            highContrast = true,
        )

        assertEquals(1.dp, resolveSegmentedBlockStrokeWidth(resolvedTerminal))
        assertEquals(resolvedTerminal.controlBorderWidth, resolveSegmentedBlockStrokeWidth(resolvedTerminal))
        assertEquals(2.dp, resolveSegmentedBlockStrokeWidth(resolvedTerminalHighContrast))
        assertEquals(
            resolvedTerminalHighContrast.controlBorderWidth,
            resolveSegmentedBlockStrokeWidth(resolvedTerminalHighContrast),
        )
        assertEquals(2.dp, resolveSegmentedBlockCornerRadius(resolvedTerminal))
        assertEquals(2.dp, resolveSegmentedBlockCornerRadius(resolvedTerminalHighContrast))

        assertEquals(1.5.dp, resolveSegmentedBlockStrokeWidth(resolvedPipBoy))
        assertEquals(resolvedPipBoy.controlBorderWidth, resolveSegmentedBlockStrokeWidth(resolvedPipBoy))
        assertEquals(2.dp, resolveSegmentedBlockStrokeWidth(resolvedPipBoyHighContrast))
        assertEquals(
            resolvedPipBoyHighContrast.controlBorderWidth,
            resolveSegmentedBlockStrokeWidth(resolvedPipBoyHighContrast),
        )
        assertEquals(0.dp, resolveSegmentedBlockCornerRadius(resolvedPipBoy))
        assertEquals(0.dp, resolveSegmentedBlockCornerRadius(resolvedPipBoyHighContrast))
    }

    @Test
    fun sharpZeroDpCanonicalPacksResolveStrictlyToRectangleShapeAndRuleQuietCardsAreTransparent() {
        val palette = Palettes.ALL.first()
        val sharpCanonicalPacks = listOf(
            LayoutPacks.SWISS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.BRUTALIST,
            LayoutPacks.METRO,
            LayoutPacks.WIN95,
        )
        for (pack in sharpCanonicalPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} buttonShape must be RectangleShape", RectangleShape, resolved.buttonShape)
            assertEquals("${pack.key} badgeShape must be RectangleShape", RectangleShape, resolved.badgeShape)
            assertEquals("${pack.key} inputShape must be RectangleShape", RectangleShape, resolved.inputShape)
            assertEquals("${pack.key} cardShape must be RectangleShape", RectangleShape, resolved.cardShape)
            assertEquals("${pack.key} panelShape must be RectangleShape", RectangleShape, resolved.panelShape)
            assertEquals("${pack.key} progressTrackShape must be RectangleShape", RectangleShape, resolved.progressTrackShape)
        }

        // RULE and QUIET cards must be transparent, sharp RectangleShape, with no 4-sided border and single hairline rule
        for (pack in LayoutPacks.ALL.filter { it.look.card == CardStyle.RULE || it.look.card == CardStyle.QUIET }) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} cardShapeFor must be RectangleShape", RectangleShape, LookResolver.cardShapeFor(pack))
            assertEquals("${pack.key} cardShape must be RectangleShape", RectangleShape, resolved.cardShape)
            assertEquals("${pack.key} tileShape must be RectangleShape", RectangleShape, resolved.tileShape)
            assertEquals("${pack.key} feedShape must be RectangleShape", RectangleShape, resolved.feedShape)
            assertEquals("${pack.key} cardSurface must be Transparent", Color.Transparent, resolved.cardSurface)
            assertNull("${pack.key} cardBorder must be null", resolved.cardBorder)
            if (pack.look.card == CardStyle.RULE) {
                assertEquals("${pack.key} must have 1.dp top rule", 1.dp, resolved.cardTopRuleWidth)
                assertEquals("${pack.key} must have 0.dp bottom rule", 0.dp, resolved.cardBottomRuleWidth)
            } else {
                assertEquals("${pack.key} must have 0.dp top rule", 0.dp, resolved.cardTopRuleWidth)
                assertEquals("${pack.key} must have 1.dp bottom rule", 1.dp, resolved.cardBottomRuleWidth)
            }
        }

        // Press keeps rounded buttons, badges, inputs, and floating tool panels while decoupling
        // panel chrome bodySpacing (6.dp compact floor) from its 0.dp quiet card stack gap
        val pressScheme = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressResolved = LookResolver.resolve(LayoutPacks.PRESS, pressScheme, pressExtra)
        assertTrue("press buttonShape must remain RoundedCornerShape", pressResolved.buttonShape is RoundedCornerShape)
        assertTrue("press badgeShape must remain RoundedCornerShape", pressResolved.badgeShape is RoundedCornerShape)
        assertTrue("press inputShape must remain RoundedCornerShape", pressResolved.inputShape is RoundedCornerShape)
        assertTrue("press panelShape must remain RoundedCornerShape", pressResolved.panelShape is RoundedCornerShape)
        val pressPanelStyle = panelChromeStyle(
            pack = LayoutPacks.PRESS,
            accentColor = pressScheme.primary,
            colorScheme = pressScheme,
            typography = Typography(),
            extra = pressExtra,
            resolvedLook = pressResolved,
        )
        assertEquals("press panelChromeStyle bodySpacing must use 6.dp floor", 6.dp, pressPanelStyle.bodySpacing)
        val polishedScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val polishedResolved = LookResolver.resolve(LayoutPacks.POLISHED, polishedScheme, polishedExtra)
        val polishedPanelStyle = panelChromeStyle(
            pack = LayoutPacks.POLISHED,
            accentColor = polishedScheme.primary,
            colorScheme = polishedScheme,
            typography = Typography(),
            extra = polishedExtra,
            resolvedLook = polishedResolved,
        )
        assertEquals("polished panelChromeStyle bodySpacing must preserve positive gap", 12.dp, polishedPanelStyle.bodySpacing)
        val brutalistScheme = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
        val brutalistResolved = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistScheme, brutalistExtra)
        val brutalistPanelStyle = panelChromeStyle(
            pack = LayoutPacks.BRUTALIST,
            accentColor = brutalistScheme.primary,
            colorScheme = brutalistScheme,
            typography = Typography(),
            extra = brutalistExtra,
            resolvedLook = brutalistResolved,
        )
        assertEquals("brutalist panelChromeStyle bodySpacing must preserve 4.dp gap", 4.dp, brutalistPanelStyle.bodySpacing)
        assertEquals("brutalist segmentedDividerAlpha must be opaque 1.0f", 1.0f, brutalistResolved.segmentedDividerAlpha, 0.0001f)
        assertEquals("press segmentedDividerAlpha must be opaque 1.0f", 1.0f, pressResolved.segmentedDividerAlpha, 0.0001f)
        for (pack in LayoutPacks.ALL.filter { it.look.seg == SegStyle.TEXT }) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} SegStyle.TEXT segmentedDividerAlpha must be opaque 1.0f",
                1.0f,
                resolved.segmentedDividerAlpha,
                0.0001f,
            )
            assertEquals(
                "${pack.key} SegStyle.TEXT segmentedDividerAlphaFor must be opaque 1.0f",
                1.0f,
                LookResolver.segmentedDividerAlphaFor(pack),
                0.0001f,
            )
        }
        assertEquals("polished non-TEXT segmentedDividerAlpha must remain 0.45f", 0.45f, polishedResolved.segmentedDividerAlpha, 0.0001f)

        // List spacing must unify with ResolvedDensityTokens.listSpacing, honor compact look.gap
        // (4.dp..6.dp), and preserve Swiss Grid's canonical 16dp / 24dp modular rhythm.
        assertEquals(4.dp, LookResolver.listSpacingFor(LayoutPacks.BRUTALIST))
        assertEquals(4.dp, LookResolver.listSpacingFor(LayoutPacks.CYBERPUNK))
        assertEquals(6.dp, LookResolver.listSpacingFor(LayoutPacks.PRESS))
        assertEquals(0.dp, LookResolver.cardStackSpacingFor(LayoutPacks.PRESS))
        assertEquals(0.dp, LookResolver.cardStackSpacingFor(LayoutPacks.RULE_RAIL))
        assertEquals(9.dp, LookResolver.listSpacingFor(LayoutPacks.TERMINAL))
        assertEquals(10.dp, LookResolver.listSpacingFor(LayoutPacks.PIP_BOY))
        assertEquals(14.dp, LookResolver.listSpacingFor(LayoutPacks.M3_EXPRESSIVE))
        assertEquals(14.dp, LookResolver.listSpacingFor(LayoutPacks.LIQUID_GLASS))
        assertEquals(11.dp, LookResolver.listSpacingFor(LayoutPacks.FRUTIGER_AERO))
        assertEquals(14.dp, LookResolver.listSpacingFor(LayoutPacks.POLISHED))
        assertEquals(16.dp, LookResolver.listSpacingFor(LayoutPacks.SWISS))

        val swissDensity = LookResolver.densityTokensFor(LayoutPacks.SWISS)
        assertEquals(16.dp, swissDensity.listSpacing)
        assertEquals(24.dp, swissDensity.sectionSpacing)
        assertEquals(16.dp, swissDensity.screenPadding)
        assertEquals(16.dp, swissDensity.cardPadding)
        assertEquals(16.dp, swissDensity.rowVerticalPadding)
        assertTrue("Swiss Grid minTouchTarget must stay >= 48.dp", swissDensity.minTouchTarget >= 48.dp)

        val m3Density = LookResolver.densityTokensFor(LayoutPacks.M3_EXPRESSIVE)
        assertEquals(14.dp, m3Density.listSpacing)
        assertEquals(20.dp, m3Density.sectionSpacing)
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} listSpacing must match densityTokens.listSpacing",
                resolved.densityTokens.listSpacing,
                resolved.listSpacing,
            )
            assertEquals(
                "${pack.key} listSpacingFor must match densityTokens.listSpacing",
                resolved.densityTokens.listSpacing,
                LookResolver.listSpacingFor(pack),
            )
            assertEquals(
                "${pack.key} cardStackSpacing must match LookResolver.cardStackSpacingFor",
                LookResolver.cardStackSpacingFor(pack),
                resolved.cardStackSpacing,
            )
            if (pack.look.gap > 0.dp) {
                assertEquals(
                    "${pack.key} positive-gap pack cardStackSpacing must equal listSpacing",
                    LookResolver.listSpacingFor(pack),
                    LookResolver.cardStackSpacingFor(pack),
                )
            }
        }
    }

    @Test
    fun pressCompactAndSectionCardStacksPreserveLegacySpacingForEveryOtherPack() {
        assertEquals(4.dp, LookResolver.densityTokensFor(DensityProfile.COMPACT).compactSpacing)
        assertEquals(12.dp, LookResolver.densityTokensFor(DensityProfile.COMPACT).sectionSpacing)
        assertEquals(6.dp, LookResolver.densityTokensFor(DensityProfile.STANDARD).compactSpacing)
        assertEquals(16.dp, LookResolver.densityTokensFor(DensityProfile.STANDARD).sectionSpacing)
        assertEquals(8.dp, LookResolver.densityTokensFor(DensityProfile.COMFORTABLE).compactSpacing)
        assertEquals(20.dp, LookResolver.densityTokensFor(DensityProfile.COMFORTABLE).sectionSpacing)
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            for (compactDensityEnabled in listOf(false, true)) {
                val resolved = LookResolver.resolve(pack, scheme, extra, compactDensityEnabled = compactDensityEnabled)
                val original = LookResolver.densityTokensFor(pack, compactDensityEnabled)
                val press = pack.key == LayoutPacks.PRESS.key
                assertEquals(
                    "${pack.key} compact card stack (compact override=$compactDensityEnabled)",
                    if (press) 0.dp else original.compactSpacing,
                    resolved.compactCardStackSpacing,
                )
                assertEquals(
                    "${pack.key} section card stack (compact override=$compactDensityEnabled)",
                    if (press) 0.dp else original.sectionSpacing,
                    resolved.sectionCardStackSpacing,
                )
            }
        }
    }

    @Test
    fun textTabSegmentedDividerMeetsWcagChromeContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val textPacks = LayoutPacks.ALL.filter { it.look.seg == SegStyle.TEXT }
        assertTrue(
            "All canonical SegStyle.TEXT packs must be covered",
            textPacks.containsAll(
                listOf(
                    LayoutPacks.PRESS,
                    LayoutPacks.BRUTALIST,
                    LayoutPacks.SWISS,
                    LayoutPacks.RULE_RAIL,
                    LayoutPacks.PSP_XMB,
                ),
            ),
        )
        for (palette in Palettes.ALL) {
            for (pack in textPacks) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, scheme, extra)
                assertEquals(
                    "$tag SegStyle.TEXT segmentedDividerAlpha must be opaque 1.0f",
                    1.0f,
                    resolved.segmentedDividerAlpha,
                    0.0001f,
                )
                val divider = resolved.headerDividerColor.copy(alpha = resolved.segmentedDividerAlpha)
                val onSurface = ColorContrast.compositeOver(divider, scheme.surface)
                assertMinContrast(
                    "$tag segmented divider vs surface",
                    onSurface,
                    scheme.surface,
                    ColorContrast.WCAG_AA_CHROME,
                )
                val onBackground = ColorContrast.compositeOver(divider, scheme.background)
                assertMinContrast(
                    "$tag segmented divider vs background",
                    onBackground,
                    scheme.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun sharedChromeAndPackNativeControlsFollowLookTokens() {
        val shellPrimitives = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellChromePrimitives.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellCyberpunkTelemetry.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellTabLabelsAndBadges.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellBookBottomDockChrome.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellNavigationRails.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellHeaderFrames.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellMetroCompactChrome.kt",
        ).joinToString("\n", transform = ::readAppSource)
        assertTrue("ShellTabBadgeImpl must read LocalLinkpointLook", shellPrimitives.contains("LocalLinkpointLook.current"))
        assertTrue("ShellTabBadgeImpl must use look.badgeShape", shellPrimitives.contains("shape = look.badgeShape"))
        assertFalse("ShellChromePrimitives must not hardcode CircleShape", shellPrimitives.contains("CircleShape"))

        val worldScreen = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt") +
            "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldQuickTouchControls.kt")
        assertTrue("WorldScreen must read LocalLinkpointLook", worldScreen.contains("LocalLinkpointLook.current"))
        assertTrue("WorldScreen must use look.buttonShape on HUD buttons", worldScreen.contains("shape = look.buttonShape"))
        assertTrue("WorldScreen must use ThemedDockedSheetSurface on docked tool host", worldScreen.contains("ThemedDockedSheetSurface("))

        val skinControls = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinCheckboxControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinRadioControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSliderControl.kt",
        ).joinToString("\n") { readAppSource(it) }
        for (prop in listOf("switchStyle", "checkboxStyle", "radioStyle", "sliderThumbStyle")) {
            assertTrue("SkinNativeControls must dispatch exhaustively on profile.$prop", skinControls.contains("when (profile.$prop)"))
        }

        val themedControls = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedControls.kt")
        val buttonBody = themedControls.substringAfter("fun ThemedButton(").substringBefore("fun ThemedIconButton(")
        assertTrue("ThemedButton must apply bevel3DFrame", buttonBody.contains("bevel3DFrame("))
        assertTrue("ThemedButton must check WIN95_CLASSIC", buttonBody.contains("NavChrome.WIN95_CLASSIC"))
        assertTrue("ThemedButton must check WINAMP_CLASSIC", buttonBody.contains("NavChrome.WINAMP_CLASSIC"))
    }

    @Test
    fun all21LayoutPacksResolveProgressTrackShapeConsistentWithPackGeometry() {
        val palette = Palettes.ALL.first()
        val sharpKeys = setOf(
            LayoutPacks.METRO.key,
            LayoutPacks.SWISS.key,
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.RULE_RAIL.key,
            LayoutPacks.WIN95.key,
            LayoutPacks.WINAMP.key,
        )
        val chamferKeys = setOf(
            LayoutPacks.CYBERPUNK.key,
            LayoutPacks.STARGATE.key,
        )
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(LookResolver.trackShapeFor(pack), resolved.progressTrackShape)
            when (pack.key) {
                in sharpKeys -> assertEquals(
                    "${pack.key} progressTrackShape must be RectangleShape",
                    RectangleShape,
                    resolved.progressTrackShape,
                )

                in chamferKeys -> assertTrue(
                    "${pack.key} progressTrackShape must be CutCornerShape",
                    resolved.progressTrackShape is CutCornerShape,
                )

                else -> assertTrue(
                    "${pack.key} progressTrackShape must be RoundedCornerShape",
                    resolved.progressTrackShape is RoundedCornerShape,
                )
            }
        }
    }

    @Test
    fun sharedTracksAndMigratedKitsUseLookTokensWithoutRawBorderedSurfaceCards() {
        val chrome = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedTrackChrome.kt")
        val linearTrackBody = chrome.substringAfter("fun ThemedLinearTrack(").substringBefore("fun ThemedStackedTrack(")
        val stackedTrackBody = chrome.substringAfter("fun ThemedStackedTrack(")
        assertTrue("ThemedLinearTrack must keep shape optional", linearTrackBody.contains("shape: Shape? = null"))
        assertTrue("ThemedLinearTrack must default to progressTrackShape", linearTrackBody.contains("look.progressTrackShape"))
        assertTrue("ThemedLinearTrack must use controlBorderWidth", linearTrackBody.contains("look.controlBorderWidth"))
        assertTrue("ThemedStackedTrack must keep shape optional", stackedTrackBody.contains("shape: Shape? = null"))
        assertTrue("ThemedStackedTrack must default to progressTrackShape", stackedTrackBody.contains("look.progressTrackShape"))
        assertTrue("ThemedStackedTrack must use controlBorderWidth", stackedTrackBody.contains("look.controlBorderWidth"))

        val trackOverridePattern = Regex("""Themed(?:Linear|Stacked)Track\s*\([^)]*shape\s*=\s*MaterialTheme\.shapes\.""", RegexOption.DOT_MATCHES_ALL)
        for (path in listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/CacheSettingsSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/crystal/TeleportModalSheet.kt",
        )) {
            val src = readAppSource(path)
            assertFalse(
                "$path must not override ThemedLinearTrack/ThemedStackedTrack with MaterialTheme.shapes.*",
                trackOverridePattern.containsMatchIn(src),
            )
        }

        val borderedSurfacePattern = Regex("""(?<![A-Za-z0-9_])Surface\s*\([^)]*border\s*=""", RegexOption.DOT_MATCHES_ALL)
        val rawSurfacePattern = Regex("""(?<![A-Za-z0-9_])Surface\s*\(""")
        val migratedFiles = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/StatePrimitives.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/LinkpointAsyncStateView.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/DestinationScreens.kt",
        )
        for (path in migratedFiles) {
            val src = readAppSource(path)
            assertTrue("$path must use ThemedCard", src.contains("ThemedCard("))
            assertTrue("$path must consume LocalLinkpointLook", src.contains("LocalLinkpointLook.current"))
            assertFalse(
                "$path must contain zero raw bordered Surface card calls",
                borderedSurfacePattern.containsMatchIn(src),
            )
        }
        assertFalse(
            "StatePrimitives.kt must contain zero raw Surface calls",
            rawSurfacePattern.containsMatchIn(readAppSource(migratedFiles[0])),
        )
        assertFalse(
            "LinkpointAsyncStateView.kt must contain zero raw Surface calls",
            rawSurfacePattern.containsMatchIn(readAppSource(migratedFiles[1])),
        )
        val destSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GridConsoleScreen.kt") +
            "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GridConsoleSeverityToggleChip.kt")
        // The All counter and the three severity counters share
        // GridConsoleSeverityToggleChip, which applies look.badgeShape
        // once for all four call sites. One findAll distinguishes both
        // counts via capture groups: group 1 is the chip's single
        // badgeShape use, group 2 is every chip occurrence (four call
        // sites plus the composable definition).
        val severityCounts = Regex("""(shape\s*=\s*look\.badgeShape)|(GridConsoleSeverityToggleChip\()""")
            .findAll(destSrc)
            .fold(0 to 0) { (badgeShapes, chipOccurrences), match ->
                if (match.groupValues[1].isNotEmpty()) {
                    (badgeShapes + 1) to chipOccurrences
                } else {
                    badgeShapes to (chipOccurrences + 1)
                }
            }
        assertEquals(
            "Grid Console counter chips must use look.badgeShape once for All plus three severity counters",
            1 to 4,
            severityCounts.first to (severityCounts.second - 1),
        )
    }

    @Test
    fun chromeSurfaceDecorationCoversAll21PacksAndSurfaceTreatments() {
        for (pack in LayoutPacks.ALL) {
            val expected = when (LookResolver.surfaceTreatmentFor(pack)) {
                SurfaceTreatment.FROSTED -> ChromeSurfaceDecorationKind.FROSTED
                SurfaceTreatment.GLOSS -> ChromeSurfaceDecorationKind.GLOSS
                SurfaceTreatment.AQUA_PORCELAIN -> ChromeSurfaceDecorationKind.AQUA_PORCELAIN
                SurfaceTreatment.BEVEL -> ChromeSurfaceDecorationKind.BEVEL
                SurfaceTreatment.STANDARD -> ChromeSurfaceDecorationKind.STANDARD
            }
            assertEquals(
                "${pack.key} chrome surface decoration must match LookResolver.surfaceTreatmentFor",
                expected,
                resolveChromeSurfaceDecorationKind(pack),
            )
            if (expected == ChromeSurfaceDecorationKind.FROSTED) {
                assertEquals(
                    "${pack.key} frosted decoration must preserve frosted glass with custom tint override",
                    ChromeSurfaceDecorationKind.FROSTED,
                    resolveChromeSurfaceDecorationKind(pack, hasContainerColorOverride = true),
                )
                assertEquals(
                    "${pack.key} frosted decoration must fall back to STANDARD when glass is disabled",
                    ChromeSurfaceDecorationKind.STANDARD,
                    resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                )
            } else {
                assertEquals(
                    "${pack.key} ($expected) decoration must remain unchanged when glass is disabled",
                    expected,
                    resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                )
            }
        }

        // Explicit verification of the reconciled packs plus PIP_BOY
        assertEquals(ChromeSurfaceDecorationKind.FROSTED, resolveChromeSurfaceDecorationKind(LayoutPacks.POLISHED))
        assertEquals(ChromeSurfaceDecorationKind.FROSTED, resolveChromeSurfaceDecorationKind(LayoutPacks.ORBITAL))
        assertEquals(ChromeSurfaceDecorationKind.FROSTED, resolveChromeSurfaceDecorationKind(LayoutPacks.PSP_XMB))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.POLISHED, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.ORBITAL, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.PSP_XMB, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.AQUA_PORCELAIN, resolveChromeSurfaceDecorationKind(LayoutPacks.MAC_AQUA))
        assertEquals(ChromeSurfaceDecorationKind.AQUA_PORCELAIN, resolveChromeSurfaceDecorationKind(LayoutPacks.MAC_AQUA, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.GLOSS, resolveChromeSurfaceDecorationKind(LayoutPacks.FRUTIGER_AERO))
        assertEquals(ChromeSurfaceDecorationKind.GLOSS, resolveChromeSurfaceDecorationKind(LayoutPacks.FRUTIGER_AERO, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.SKEUOMORPH))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.SKEUOMORPH, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.WINAMP))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.WINAMP, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.PIP_BOY))
    }

    @Test
    fun liquidGlassResolvesDedicatedFrostedControlProfileWhileAquaPacksStayOnAquaGel() {
        val liquidGlass = LookResolver.controlProfileFor(LayoutPacks.LIQUID_GLASS)
        assertEquals(SwitchControlStyle.FROSTED_GLASS, liquidGlass.switchStyle)
        assertEquals(CheckboxControlStyle.FROSTED_GLASS, liquidGlass.checkboxStyle)
        assertEquals(RadioControlStyle.FROSTED_GLASS, liquidGlass.radioStyle)
        assertEquals(SliderThumbStyle.FROSTED_GLASS, liquidGlass.sliderThumbStyle)

        val macAqua = LookResolver.controlProfileFor(LayoutPacks.MAC_AQUA)
        assertEquals("mac_aqua switch must stay AQUA_GEL", SwitchControlStyle.AQUA_GEL, macAqua.switchStyle)
        assertEquals("mac_aqua checkbox must stay AQUA_GEL", CheckboxControlStyle.AQUA_GEL, macAqua.checkboxStyle)
        assertEquals("mac_aqua radio must stay AQUA_GEL", RadioControlStyle.AQUA_GEL, macAqua.radioStyle)
        assertEquals("mac_aqua slider thumb must stay AQUA_ORB", SliderThumbStyle.AQUA_ORB, macAqua.sliderThumbStyle)

        val frutigerAero = LookResolver.controlProfileFor(LayoutPacks.FRUTIGER_AERO)
        assertEquals("frutiger_aero switch must use AERO_GLOSS", SwitchControlStyle.AERO_GLOSS, frutigerAero.switchStyle)
        assertEquals("frutiger_aero checkbox must use AERO_GLOSS", CheckboxControlStyle.AERO_GLOSS, frutigerAero.checkboxStyle)
        assertEquals("frutiger_aero radio must use AERO_GLOSS", RadioControlStyle.AERO_GLOSS, frutigerAero.radioStyle)
        assertEquals("frutiger_aero slider thumb must stay AQUA_ORB", SliderThumbStyle.AQUA_ORB, frutigerAero.sliderThumbStyle)
    }

    @Test
    fun themedSurfacePolicySupportsOpaqueScrimOptOutUnderLiquidGlass() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.LIQUID_GLASS
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, cs, extra)

        val (style, scrimPolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = true,
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = cs.background,
            contentColor = cs.onBackground,
            useDefaultBorder = false,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            allowSurfaceTreatment = false,
        )
        assertEquals(RectangleShape, style.shape)
        assertFalse("Opaque scrim opt-out must disable shader backdrop", scrimPolicy.useShaderBackdrop)
        assertEquals("Opaque scrim opt-out must preserve full opacity background", cs.background, scrimPolicy.surfaceColor)
        assertEquals(1f, scrimPolicy.surfaceColor.alpha, 0.0001f)
        assertNull("Opaque scrim opt-out must not add default border", scrimPolicy.surfaceBorder)
    }

    @Test
    fun orbitalCanopySubtitleColorMeetsWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val expectedRegressions = setOf("metro_magenta", "bauhaus")
        var checkedRegressions = 0
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val subtitleColor = resolveOrbitalCanopySubtitleColor(scheme)
            assertMinContrast(
                "${palette.key} orbital canopy subtitle vs surfaceContainerHigh",
                subtitleColor,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )
            if (palette.key in expectedRegressions) {
                checkedRegressions++
            }
        }
        assertEquals(expectedRegressions.size, checkedRegressions)
    }

    @Test
    fun themedTabRowStyleResolvesLookTokensAndWcagContrastAcrossAllPalettesAndPacks() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)
                val tabRowStyle = resolveThemedTabRowStyle(resolved)
                val expectHiddenIndicator = resolved.usesRetroBevelChrome() ||
                    resolved.usesSkeuomorphTactileBevel() ||
                    resolved.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
                    resolved.surfaceTreatment == SurfaceTreatment.GLOSS
                if (expectHiddenIndicator) {
                    assertFalse(
                        "$tag tab showIndicator must be false for retro bevel, Skeuomorph tactile bevel, Aqua porcelain, and gloss packs",
                        tabRowStyle.showIndicator,
                    )
                } else {
                    assertTrue(
                        "$tag tab showIndicator must be true for non-retro/non-skeuomorph/non-aqua/non-gloss packs",
                        tabRowStyle.showIndicator,
                    )
                }

                when (layout.look.seg) {
                    SegStyle.PIVOT -> {
                        assertEquals("$tag pivot tab containerColor must be transparent", Color.Transparent, tabRowStyle.containerColor)
                        assertFalse("$tag pivot tab showDivider must be false", tabRowStyle.showDivider)
                        assertEquals("$tag pivot tab dividerColor must be transparent", Color.Transparent, tabRowStyle.dividerColor)
                        assertEquals("$tag pivot tab dividerThickness must be 0.dp", 0.dp, tabRowStyle.dividerThickness)
                        assertEquals("$tag pivot tab indicatorShape must be RectangleShape", RectangleShape, tabRowStyle.indicatorShape)
                        assertEquals("$tag pivot tab contentColor must use segActiveContent", resolved.segActiveContent, tabRowStyle.contentColor)
                        assertEquals("$tag pivot tab unselectedContentColor must use segInactiveContent", resolved.segInactiveContent, tabRowStyle.unselectedContentColor)
                        assertMinContrast("$tag pivot tab selected content", tabRowStyle.contentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag pivot tab unselected content", tabRowStyle.unselectedContentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                    }

                    SegStyle.TEXT -> {
                        assertEquals("$tag text tab containerColor must be transparent", Color.Transparent, tabRowStyle.containerColor)
                        assertTrue("$tag text tab showDivider must be true", tabRowStyle.showDivider)
                        assertEquals(
                            "$tag text tab dividerColor must use headerDividerColor at segmentedDividerAlpha",
                            resolved.headerDividerColor.copy(alpha = resolved.segmentedDividerAlpha),
                            tabRowStyle.dividerColor,
                        )
                        assertEquals("$tag text tab dividerColor must be opaque", 1.0f, tabRowStyle.dividerColor.alpha, 0.0001f)
                        assertEquals("$tag text tab dividerThickness must use controlBorderWidth", resolved.controlBorderWidth, tabRowStyle.dividerThickness)
                        assertEquals("$tag text tab indicatorShape must be RectangleShape", RectangleShape, tabRowStyle.indicatorShape)
                        assertEquals("$tag text tab contentColor must use segActiveContent", resolved.segActiveContent, tabRowStyle.contentColor)
                        assertEquals("$tag text tab unselectedContentColor must use segInactiveContent", resolved.segInactiveContent, tabRowStyle.unselectedContentColor)
                        assertMinContrast("$tag text tab selected content", tabRowStyle.contentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag text tab unselected content", tabRowStyle.unselectedContentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast(
                            "$tag text tab divider",
                            ColorContrast.compositeOver(tabRowStyle.dividerColor, scheme.surface),
                            scheme.surface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }

                    SegStyle.FILL -> {
                        assertTrue("$tag tab showDivider must be true", tabRowStyle.showDivider)
                        assertEquals("$tag tab containerColor must use sectionSurface", resolved.sectionSurface, tabRowStyle.containerColor)
                        assertEquals("$tag tab indicatorShape must use navIndicatorShape", resolved.navIndicatorShape, tabRowStyle.indicatorShape)
                        assertEquals("$tag tab dividerThickness must use controlBorderWidth", resolved.controlBorderWidth, tabRowStyle.dividerThickness)
                        assertMinContrast("$tag tab selected content", tabRowStyle.contentColor, tabRowStyle.containerColor, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag tab unselected content", tabRowStyle.unselectedContentColor, tabRowStyle.containerColor, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag tab divider", tabRowStyle.dividerColor, tabRowStyle.containerColor, ColorContrast.WCAG_AA_CHROME)
                    }
                }
            }
        }
    }

    @Test
    fun themedDividerStyleResolvesPackThicknessAndWcagContrastAcrossAllPalettesAndPacks() {
        val heavyBorderPacks = setOf(
            LayoutPacks.PIP_BOY.key,
            LayoutPacks.WIN95.key,
            LayoutPacks.WINAMP.key,
        )
        val borderlessPacks = setOf(
            LayoutPacks.LCARS.key,
            LayoutPacks.METRO.key,
            LayoutPacks.PSP_XMB.key,
        )

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)
                val cardBgRef = if (resolved.cardSurface == Color.Transparent) scheme.surface else resolved.cardSurface

                val single = resolveThemedDividerStyle(resolved, style = ThemedDividerStyle.SINGLE)
                assertEquals("$tag SINGLE thickness must match controlBorderWidth", resolved.controlBorderWidth, single.thickness)
                assertMinContrast("$tag SINGLE divider color", single.color, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                val expectEtchedBevel = layout.key == LayoutPacks.WIN95.key || layout.key == LayoutPacks.WINAMP.key
                assertEquals("$tag SINGLE isEtchedBevel must match retro bevel chrome", expectEtchedBevel, single.isEtchedBevel)

                when (layout.key) {
                    in heavyBorderPacks -> assertEquals("$tag heavy pack SINGLE thickness must be 1.5.dp", 1.5.dp, single.thickness)
                    in borderlessPacks -> assertEquals("$tag borderless pack SINGLE thickness must clamp to 1.dp", 1.dp, single.thickness)
                    else -> assertEquals("$tag standard pack SINGLE thickness must be 1.dp", 1.dp, single.thickness)
                }

                val editorial = resolveThemedDividerStyle(resolved, style = ThemedDividerStyle.DOUBLE_EDITORIAL)
                assertTrue("$tag DOUBLE_EDITORIAL primary thickness must be >= 1.5.dp", editorial.thickness >= 1.5.dp)
                val expectedEditorialSecondary = if (resolved.usesWireframeHudChrome) 1.dp else 0.5.dp
                assertEquals(
                    "$tag DOUBLE_EDITORIAL secondary thickness must match wireframe HUD contract",
                    expectedEditorialSecondary,
                    editorial.secondaryThickness,
                )
                assertEquals("$tag DOUBLE_EDITORIAL gap must be 2.dp", 2.dp, editorial.doubleRuleGap)
                assertFalse("$tag DOUBLE_EDITORIAL must not use etched bevel groove", editorial.isEtchedBevel)
                assertMinContrast("$tag DOUBLE_EDITORIAL primary color", editorial.color, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag DOUBLE_EDITORIAL secondary color", editorial.secondaryColor, cardBgRef, ColorContrast.WCAG_AA_CHROME)

                val subtle = resolveThemedDividerStyle(resolved, style = ThemedDividerStyle.SUBTLE)
                if (resolved.usesWireframeHudChrome) {
                    assertEquals("$tag wireframe HUD SUBTLE thickness must keep 1.dp floor", 1.dp, subtle.thickness)
                    assertEquals("$tag wireframe HUD SUBTLE secondaryThickness must keep 1.dp floor", 1.dp, subtle.secondaryThickness)
                } else {
                    val expectedSubtle = (resolved.controlBorderWidth * 0.5f).coerceAtLeast(0.5.dp)
                    assertEquals("$tag non-wireframe SUBTLE thickness must follow hairline formula", expectedSubtle, subtle.thickness)
                }
                assertTrue("$tag SUBTLE thickness must be >= 0.5.dp", subtle.thickness >= 0.5.dp)
                assertTrue("$tag SUBTLE thickness must be <= controlBorderWidth", subtle.thickness <= resolved.controlBorderWidth)
                assertFalse("$tag SUBTLE must not use etched bevel groove", subtle.isEtchedBevel)
                assertMinContrast("$tag SUBTLE divider color", subtle.color, cardBgRef, ColorContrast.WCAG_AA_CHROME)
            }
        }

        assertEquals(
            "Brutalist section titles must resolve SectionTitleDividerKind.SINGLE",
            SectionTitleDividerKind.SINGLE,
            LookResolver.sectionTitleChromeFor(NavChrome.BRUTALIST).dividerKind,
        )
    }

    @Test
    fun themedDividerStyleEnforcesWcagContrastOnTransparentAndUnspecifiedSurfaces() {
        val transparentCardPacks = listOf(
            LayoutPacks.PRESS,
            LayoutPacks.SWISS,
            LayoutPacks.RULE_RAIL,
        )

        for (palette in Palettes.ALL) {
            for (layout in transparentCardPacks) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)
                assertEquals("$tag must resolve cardSurface to Color.Transparent", Color.Transparent, resolved.cardSurface)

                val opaqueBackdrop = resolved.cardContrastSurface.copy(alpha = 1f)
                // Synthesize a worst-case 1.0:1 low-contrast divider and content color matching the backdrop.
                val lowContrastLook = resolved.copy(
                    cardSurface = Color.Transparent,
                    headerDividerColor = opaqueBackdrop,
                    cardContentColor = opaqueBackdrop,
                )

                for (surfaceOverride in listOf(null, Color.Transparent, Color.Unspecified)) {
                    val surfaceLabel = surfaceOverride?.toString() ?: "default(cardSurface)"
                    val single = if (surfaceOverride == null) {
                        resolveThemedDividerStyle(lowContrastLook, style = ThemedDividerStyle.SINGLE)
                    } else {
                        resolveThemedDividerStyle(
                            lowContrastLook,
                            style = ThemedDividerStyle.SINGLE,
                            surfaceColor = surfaceOverride,
                        )
                    }
                    assertNotEquals(
                        "$tag [$surfaceLabel] SINGLE must adjust low-contrast divider color",
                        opaqueBackdrop,
                        single.color,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] SINGLE divider color",
                        single.color,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )

                    val editorial = if (surfaceOverride == null) {
                        resolveThemedDividerStyle(lowContrastLook, style = ThemedDividerStyle.DOUBLE_EDITORIAL)
                    } else {
                        resolveThemedDividerStyle(
                            lowContrastLook,
                            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                            surfaceColor = surfaceOverride,
                        )
                    }
                    assertNotEquals(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL primary must adjust low-contrast content color",
                        opaqueBackdrop,
                        editorial.color,
                    )
                    assertNotEquals(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL secondary must adjust low-contrast divider color",
                        opaqueBackdrop,
                        editorial.secondaryColor,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL primary color",
                        editorial.color,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL secondary color",
                        editorial.secondaryColor,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )

                    val subtle = if (surfaceOverride == null) {
                        resolveThemedDividerStyle(lowContrastLook, style = ThemedDividerStyle.SUBTLE)
                    } else {
                        resolveThemedDividerStyle(
                            lowContrastLook,
                            style = ThemedDividerStyle.SUBTLE,
                            surfaceColor = surfaceOverride,
                        )
                    }
                    assertNotEquals(
                        "$tag [$surfaceLabel] SUBTLE must adjust low-contrast divider color",
                        opaqueBackdrop,
                        subtle.color,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] SUBTLE divider color",
                        subtle.color,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun themedDividerStylePreservesTranslucentSurfaceBlending() {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.PRESS
        val scheme = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val resolved = LookResolver.resolve(layout, scheme, extra)

        val translucentSurface = Color(0xFF406080).copy(alpha = 0.5f)
        val expectedBlendedBg = ColorContrast.blend(
            resolved.panelSurface.copy(alpha = 1f),
            translucentSurface,
            translucentSurface.alpha,
        )
        val lowContrastLook = resolved.copy(
            headerDividerColor = expectedBlendedBg,
            cardContentColor = expectedBlendedBg,
        )

        val single = resolveThemedDividerStyle(
            lowContrastLook,
            style = ThemedDividerStyle.SINGLE,
            surfaceColor = translucentSurface,
        )
        val editorial = resolveThemedDividerStyle(
            lowContrastLook,
            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
            surfaceColor = translucentSurface,
        )
        val subtle = resolveThemedDividerStyle(
            lowContrastLook,
            style = ThemedDividerStyle.SUBTLE,
            surfaceColor = translucentSurface,
        )

        assertMinContrast("translucent SINGLE divider", single.color, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
        assertMinContrast("translucent DOUBLE_EDITORIAL primary", editorial.color, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
        assertMinContrast("translucent DOUBLE_EDITORIAL secondary", editorial.secondaryColor, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
        assertMinContrast("translucent SUBTLE divider", subtle.color, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
    }

    @Test
    fun densityTokensAndCheckboxShapesScaleAndMatchAcrossAll21Packs() {
        val compact = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val comfortable = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        assertEquals(6.dp, compact.rowVerticalPadding)
        assertEquals(10.dp, standard.rowVerticalPadding)
        assertEquals(14.dp, comfortable.rowVerticalPadding)
        assertEquals(2.dp, compact.microSpacing)
        assertEquals(4.dp, standard.microSpacing)
        assertEquals(6.dp, comfortable.microSpacing)
        assertEquals(4.dp, compact.compactSpacing)
        assertEquals(6.dp, standard.compactSpacing)
        assertEquals(8.dp, comfortable.compactSpacing)
        assertEquals(4.dp, compact.itemSpacing)
        assertEquals(6.dp, standard.itemSpacing)
        assertEquals(8.dp, comfortable.itemSpacing)
        for (tier in listOf(compact, standard, comfortable)) {
            assertTrue(
                "${tier.densityProfile} spacing must be strictly ordered: micro < item < list < section",
                tier.microSpacing < tier.itemSpacing &&
                    tier.itemSpacing < tier.listSpacing &&
                    tier.listSpacing < tier.sectionSpacing,
            )
            assertEquals(tier.compactSpacing, tier.itemSpacing)
            assertEquals(tier.microSpacing, tier.microArrangement.spacing)
            assertEquals(tier.itemSpacing, tier.itemArrangement.spacing)
            assertEquals(tier.listSpacing, tier.listArrangement.spacing)
            assertEquals(tier.sectionSpacing, tier.sectionArrangement.spacing)
            assertEquals(tier.microSpacing, tier.microContentPadding.calculateTopPadding())
            assertEquals(tier.microSpacing, tier.microContentPadding.calculateBottomPadding())
            assertEquals(tier.compactSpacing, tier.compactContentPadding.calculateTopPadding())
            assertEquals(tier.compactSpacing, tier.compactContentPadding.calculateBottomPadding())
        }
        val swiss = LookResolver.densityTokensFor(LayoutPacks.SWISS)
        assertEquals(4.dp, swiss.microSpacing)
        assertEquals(8.dp, swiss.compactSpacing)
        assertEquals(8.dp, swiss.itemSpacing)
        assertEquals(16.dp, swiss.listSpacing)
        assertEquals(24.dp, swiss.sectionSpacing)
        assertEquals(4.dp, LookResolver.densityTokensFor(LayoutPacks.FRUTIGER_AERO).microSpacing)
        assertEquals(8.dp, LookResolver.densityTokensFor(LayoutPacks.FRUTIGER_AERO).compactSpacing)
        assertEquals(3.dp, LookResolver.densityTokensFor(LayoutPacks.TERMINAL).microSpacing)
        assertEquals(6.dp, LookResolver.densityTokensFor(LayoutPacks.TERMINAL).compactSpacing)
        assertEquals(6.dp, compact.textButtonHorizontalPadding)
        assertEquals(8.dp, standard.textButtonHorizontalPadding)
        assertEquals(10.dp, comfortable.textButtonHorizontalPadding)
        assertTrue(
            "Compact textButtonHorizontalPadding must be smaller than controlHorizontalPadding",
            compact.textButtonHorizontalPadding < compact.controlHorizontalPadding,
        )
        assertTrue(
            "Standard textButtonHorizontalPadding must be smaller than controlHorizontalPadding",
            standard.textButtonHorizontalPadding < standard.controlHorizontalPadding,
        )
        assertTrue(
            "Comfortable textButtonHorizontalPadding must be smaller than controlHorizontalPadding",
            comfortable.textButtonHorizontalPadding < comfortable.controlHorizontalPadding,
        )
        assertEquals(48.dp, compact.minTouchTarget)
        assertEquals(48.dp, standard.minTouchTarget)
        assertEquals(48.dp, comfortable.minTouchTarget)

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(LookResolver.densityTokensFor(pack), resolved.densityTokens)
            assertEquals(resolved.densityTokens.listSpacing, resolved.listSpacing)
            assertEquals(LookResolver.checkboxShapeFor(pack), resolved.checkboxShape)
            assertTrue("${pack.key} touch target floor must be >= 48.dp", resolved.densityTokens.minTouchTarget >= 48.dp)
        }
    }

    @Test
    fun themedBorderSpecResolvesPackTokensAndExplicitOverridesAcrossAll21Packs() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            val defaultCard = resolveThemedBorderSpec(resolved)
            val suppressByDefault = resolved.usesRetroBevelChrome() ||
                (pack.look.card == CardStyle.TONAL && !resolved.highContrast)
            val expectedDefaultWidth = if (suppressByDefault) 0.dp else resolved.controlBorderWidth
            assertEquals("${pack.key} default border width", expectedDefaultWidth, defaultCard.width)
            assertEquals("${pack.key} default border color", resolved.controlBorder, defaultCard.color)
            assertEquals("${pack.key} default card shape", resolved.cardShape, defaultCard.shape)
            if (resolved.usesRetroBevelChrome()) {
                val optInCard = resolveThemedBorderSpec(resolved, allowOnRetroBevel = true)
                assertEquals("${pack.key} allowOnRetroBevel border width", resolved.controlBorderWidth, optInCard.width)
            }
            if (pack.look.card == CardStyle.TONAL) {
                val optInCard = resolveThemedBorderSpec(resolved, allowOnTonal = true)
                assertEquals("${pack.key} allowOnTonal border width", resolved.controlBorderWidth, optInCard.width)

                val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack)
                val hcResolved = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
                val hcDefaultCard = resolveThemedBorderSpec(hcResolved)
                assertEquals("${pack.key} high-contrast border width", hcResolved.controlBorderWidth, hcDefaultCard.width)
            }

            assertEquals("${pack.key} tile shape", resolved.tileShape, resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.TILE).shape)
            assertEquals("${pack.key} badge shape", resolved.badgeShape, resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.BADGE).shape)
            assertEquals("${pack.key} panel shape", resolved.panelShape, resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.PANEL).shape)
            assertEquals(
                "${pack.key} viewport overlay shape",
                resolved.panelShape,
                resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.VIEWPORT_OVERLAY).shape,
            )

            val overrideColor = Color(0xFF11AAFF)
            val overridden = resolveThemedBorderSpec(
                look = resolved,
                color = overrideColor,
                width = 2.dp,
                shape = CircleShape,
            )
            val expectedOverrideWidth = if (suppressByDefault) 0.dp else 2.dp
            assertEquals(expectedOverrideWidth, overridden.width)
            assertEquals(overrideColor, overridden.color)
            assertEquals(CircleShape, overridden.shape)
            if (resolved.usesRetroBevelChrome()) {
                val optInOverridden = resolveThemedBorderSpec(
                    look = resolved,
                    color = overrideColor,
                    width = 2.dp,
                    shape = CircleShape,
                    allowOnRetroBevel = true,
                )
                assertEquals(2.dp, optInOverridden.width)
            }
            if (pack.look.card == CardStyle.TONAL) {
                val optInOverridden = resolveThemedBorderSpec(
                    look = resolved,
                    color = overrideColor,
                    width = 2.dp,
                    shape = CircleShape,
                    allowOnTonal = true,
                )
                assertEquals(2.dp, optInOverridden.width)
            }
        }
    }

    @Test
    fun themedBorderSpecAndStrokeEnforceControlBorderWidthFloorAcrossCyberpunkStargateAndAllPacks() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            val stdScheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, pack)
            val stdLook = LookResolver.resolve(pack, stdScheme, stdExtra, highContrast = false)
            assertEquals("${pack.key} standard controlBorderWidth", 1.dp, stdLook.controlBorderWidth)

            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
            assertEquals("${pack.key} high contrast controlBorderWidth", 2.dp, hcLook.controlBorderWidth)

            // Explicit positive widths below controlBorderWidth clamp up to 2.dp in High Contrast.
            assertEquals(1.dp, resolveThemedBorderSpec(stdLook, color = stdScheme.primary, width = 1.dp).width)
            assertEquals(1.5.dp, resolveThemedBorderSpec(stdLook, color = stdScheme.primary, width = 1.5.dp).width)
            assertEquals(2.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.dp).width)
            assertEquals(2.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.5.dp).width)

            // Explicit widths above controlBorderWidth remain verbatim.
            assertEquals(2.5.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 2.5.dp).width)
            assertEquals(3.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 3.dp).width)

            // 0.dp and Color.Transparent are never forced to 2.dp.
            assertEquals(0.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 0.dp).width)
            assertEquals(
                1.dp,
                resolveThemedBorderSpec(
                    look = hcLook,
                    color = Color.Transparent,
                    width = 1.dp,
                    enforceContrast = false,
                ).width,
            )

            // Micro-previews can opt out via enforceMinWidth = false.
            assertEquals(
                0.5.dp,
                resolveThemedBorderSpec(
                    look = stdLook,
                    color = stdScheme.outlineVariant,
                    width = 0.5.dp,
                    enforceMinWidth = false,
                ).width,
            )
            assertEquals(
                0.75.dp,
                resolveThemedBorderSpec(
                    look = hcLook,
                    color = hcScheme.outlineVariant,
                    width = 0.75.dp,
                    enforceMinWidth = false,
                ).width,
            )

            // BorderStroke overload enforces the same floor for solid and gradient strokes.
            assertEquals(
                2.dp,
                resolveThemedBorderStroke(hcLook, BorderStroke(1.dp, hcScheme.primary))?.width,
            )
            assertEquals(
                2.dp,
                resolveThemedBorderStroke(hcLook, BorderStroke(1.5.dp, hcScheme.primary))?.width,
            )
            assertEquals(
                2.5.dp,
                resolveThemedBorderStroke(hcLook, BorderStroke(2.5.dp, hcScheme.primary))?.width,
            )
            assertEquals(
                null,
                resolveThemedBorderStroke(hcLook, BorderStroke(0.dp, hcScheme.primary)),
            )
            assertEquals(
                1.dp,
                resolveThemedBorderStroke(
                    look = hcLook,
                    border = BorderStroke(1.dp, Color.Transparent),
                    enforceContrast = false,
                )?.width,
            )
            assertEquals(
                0.5.dp,
                resolveThemedBorderStroke(
                    look = hcLook,
                    border = BorderStroke(0.5.dp, hcScheme.primary),
                    enforceMinWidth = false,
                )?.width,
            )
            val gradientStroke = BorderStroke(1.dp, Brush.linearGradient(listOf(hcScheme.primary, hcScheme.secondary)))
            val resolvedGradient = resolveThemedBorderStroke(hcLook, gradientStroke)
            assertEquals(2.dp, resolvedGradient?.width)
            assertEquals(gradientStroke.brush, resolvedGradient?.brush)
        }

        // All 21 packs enforce the High Contrast floor while preserving retro bevel suppression.
        for (pack in LayoutPacks.ALL) {
            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
            val spec = resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.dp)
            val stroke = resolveThemedBorderStroke(hcLook, BorderStroke(1.dp, hcScheme.primary))
            if (hcLook.usesRetroBevelChrome()) {
                assertEquals("${pack.key} retro bevel must still suppress spec width to 0.dp", 0.dp, spec.width)
                assertEquals("${pack.key} retro bevel must still suppress solid BorderStroke", null, stroke)
                assertEquals(
                    "${pack.key} retro bevel opt-in must clamp to controlBorderWidth",
                    hcLook.controlBorderWidth,
                    resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.dp, allowOnRetroBevel = true).width,
                )
                assertEquals(
                    "${pack.key} retro bevel BorderStroke opt-in must clamp to controlBorderWidth",
                    hcLook.controlBorderWidth,
                    resolveThemedBorderStroke(
                        hcLook,
                        BorderStroke(1.dp, hcScheme.primary),
                        allowOnRetroBevel = true,
                    )?.width,
                )
            } else {
                assertTrue(
                    "${pack.key} HC spec width ${spec.width} must be >= ${hcLook.controlBorderWidth}",
                    spec.width >= hcLook.controlBorderWidth && spec.width >= 2.dp,
                )
                assertTrue(
                    "${pack.key} HC BorderStroke width ${stroke?.width} must be >= ${hcLook.controlBorderWidth}",
                    stroke != null && stroke.width >= hcLook.controlBorderWidth && stroke.width >= 2.dp,
                )
            }
        }
    }

    @Test
    fun emphasisBorderWidthEnforcesWireframeControlWidthAndPreservesNonWireframeWidthsAcrossAllPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            val expectsWireframe = LookResolver.usesWireframeHudChrome(pack)

            assertEquals(
                "${pack.key} ResolvedLook.usesWireframeHudChrome must match LookResolver.usesWireframeHudChrome",
                expectsWireframe,
                resolved.usesWireframeHudChrome,
            )
            if (expectsWireframe) {
                assertEquals("${pack.key} default emphasisBorderWidth", resolved.controlBorderWidth, resolved.emphasisBorderWidth())
                assertEquals("${pack.key} 1.5dp emphasisBorderWidth", resolved.controlBorderWidth, resolved.emphasisBorderWidth(1.5.dp))
                assertEquals("${pack.key} 2.5dp emphasisBorderWidth", resolved.controlBorderWidth, resolved.emphasisBorderWidth(2.5.dp))
                assertEquals("${pack.key} wireframe controlBorderWidth must be 1.dp", 1.dp, resolved.emphasisBorderWidth())
            } else {
                assertEquals("${pack.key} default emphasisBorderWidth", 2.dp, resolved.emphasisBorderWidth())
                assertEquals("${pack.key} 1.5dp emphasisBorderWidth", 1.5.dp, resolved.emphasisBorderWidth(1.5.dp))
                assertEquals("${pack.key} 2.5dp emphasisBorderWidth", 2.5.dp, resolved.emphasisBorderWidth(2.5.dp))
            }

            // Explicit width overrides on borderStroke and resolveThemedBorderSpec remain verbatim
            // and WCAG AA contrast enforcement stays active by default.
            val translucentBorder = resolved.borderStroke(
                color = scheme.primary.copy(alpha = 0.25f),
                width = resolved.emphasisBorderWidth(),
            )
            assertEquals(
                "${pack.key} borderStroke width must match emphasisBorderWidth",
                resolved.emphasisBorderWidth(),
                translucentBorder.width,
            )
            val resolvedColor = (translucentBorder.brush as androidx.compose.ui.graphics.SolidColor).value
            assertTrue(
                "${pack.key} translucent emphasis border must meet WCAG AA chrome contrast >= 3.0:1",
                ColorContrast.compositedContrastRatio(resolvedColor, resolved.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "${pack.key} explicit borderStroke width override must remain verbatim",
                3.dp,
                resolved.borderStroke(color = scheme.primary, width = 3.dp).width,
            )
        }

        // METRO (TOP_PIVOT) keeps 3.dp for hudChipActiveBorderWidth without leaking 3.dp into emphasisBorderWidth.
        val metroPack = LayoutPacks.METRO
        val metroLook = LookResolver.resolve(
            metroPack,
            buildLinkpointColorScheme(palette, metroPack),
            buildLinkpointExtraColors(palette, metroPack),
        )
        assertEquals(3.dp, metroLook.hudChipActiveBorderWidth)
        assertEquals(2.dp, metroLook.emphasisBorderWidth())
        assertEquals(1.5.dp, metroLook.emphasisBorderWidth(1.5.dp))
        assertEquals(2.5.dp, metroLook.emphasisBorderWidth(2.5.dp))
    }

    @Test
    fun themedClickableSurfaceDimsContainerContentAndBorderWhenDisabled() {
        val enabledBorder = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF336699))
        val enabledColors = resolveThemedClickableSurfaceColors(
            enabled = true,
            color = Color(0xFF222222),
            contentColor = Color(0xFFEEEEEE),
            border = enabledBorder,
        )
        assertEquals(Color(0xFF222222), enabledColors.containerColor)
        assertEquals(Color(0xFFEEEEEE), enabledColors.contentColor)
        assertEquals(enabledBorder, enabledColors.border)

        val disabledColors = resolveThemedClickableSurfaceColors(
            enabled = false,
            color = Color(0xFF222222),
            contentColor = Color(0xFFEEEEEE),
            border = enabledBorder,
        )
        assertTrue(
            "Disabled container alpha should be dimmed below enabled alpha",
            disabledColors.containerColor.alpha < enabledColors.containerColor.alpha,
        )
        assertTrue(
            "Disabled content alpha should be dimmed below enabled alpha",
            disabledColors.contentColor.alpha < enabledColors.contentColor.alpha,
        )
        val disabledBorderColor = (disabledColors.border?.brush as? androidx.compose.ui.graphics.SolidColor)?.value
        assertNotNull("Disabled border should remain a SolidColor stroke", disabledBorderColor)
        assertTrue(
            "Disabled border alpha should be dimmed below enabled alpha",
            (disabledBorderColor?.alpha ?: 1f) < 1f,
        )

        val transparentDisabled = resolveThemedClickableSurfaceColors(
            enabled = false,
            color = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            border = null,
        )
        assertEquals(Color.Transparent, transparentDisabled.containerColor)
        assertNull(transparentDisabled.border)
    }

    @Test
    fun liveDesignPreviewCardUsesTransparentFillForAllShaderBackedChrome() {
        val opaqueSurface = Color(0xFF223344)
        val shaderBacked = setOf(
            PreviewCardChrome.LIQUID_GLASS,
            PreviewCardChrome.FRUTIGER_AERO_GLOSS,
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.PSP_XMB_FROSTED,
        )
        for (chrome in PreviewCardChrome.entries) {
            val resolvedColor = previewCardContainerColor(chrome, opaqueSurface)
            assertEquals(
                "$chrome previewCardUsesShaderBackdrop mismatch",
                chrome in shaderBacked,
                previewCardUsesShaderBackdrop(chrome),
            )
            if (chrome in shaderBacked) {
                assertEquals(
                    "$chrome must resolve Color.Transparent so shader backdrop is visible",
                    Color.Transparent,
                    resolvedColor,
                )
            } else {
                assertEquals(
                    "$chrome must preserve cardSurface",
                    opaqueSurface,
                    resolvedColor,
                )
            }
        }

        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.LIQUID_GLASS, LayoutPacks.FRUTIGER_AERO, LayoutPacks.MAC_AQUA, LayoutPacks.PSP_XMB)) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} LiveDesignPreviewCard must use Color.Transparent when glass is enabled",
                Color.Transparent,
                previewCardContainerColor(look.previewCardChrome, look.cardSurface, glassEnabled = true),
            )
            if (look.previewCardChrome == PreviewCardChrome.LIQUID_GLASS) {
                assertFalse(
                    "${pack.key} preview must disable shader backdrop when glass is disabled",
                    previewCardUsesShaderBackdrop(look.previewCardChrome, glassEnabled = false),
                )
                assertEquals(
                    "${pack.key} LiveDesignPreviewCard must fall back to opaque cardSurface when glassEnabled = false",
                    look.cardSurface.copy(alpha = 1f),
                    previewCardContainerColor(look.previewCardChrome, look.cardSurface, glassEnabled = false),
                )
            }
        }
    }

    @Test
    fun softCardStyleMatchesFrostedSurfaceTokensAndOneDpBorderFloorAcrossAllPalettes() {
        val softPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.SOFT }
        assertTrue("Expected canonical CardStyle.SOFT packs", softPacks.isNotEmpty())

        for (palette in Palettes.ALL) {
            val frostedScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val frostedExtra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val frostedLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, frostedScheme, frostedExtra)

            for (pack in softPacks) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val softLook = LookResolver.resolve(pack, scheme, extra)

                assertEquals("$tag cardSurface must match surfaceContainerLow", scheme.surfaceContainerLow, softLook.cardSurface)
                assertEquals("$tag tileSurface must match surfaceContainerLow", scheme.surfaceContainerLow, softLook.tileSurface)
                assertEquals(
                    "$tag panelSurface must match surfaceContainerLow@HUD_OVERLAY_SURFACE_ALPHA",
                    scheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA),
                    softLook.panelSurface,
                )
                assertEquals("$tag cardSurface must match FROSTED", frostedLook.cardSurface, softLook.cardSurface)
                assertEquals("$tag tileSurface must match FROSTED", frostedLook.tileSurface, softLook.tileSurface)
                assertEquals("$tag panelSurface must match FROSTED", frostedLook.panelSurface, softLook.panelSurface)
                val expectedSoftElevation = if (pack.navChrome == NavChrome.ORBITAL_HUD) 8.dp else 4.dp
                assertEquals("$tag cardElevation must be $expectedSoftElevation", expectedSoftElevation, softLook.cardElevation)
                assertEquals("$tag FROSTED cardElevation must remain 6.dp", 6.dp, frostedLook.cardElevation)
                assertEquals("$tag CardStyle.SOFT cardAccentBarWidth must be 3.dp", 3.dp, softLook.cardAccentBarWidth)
                assertNotNull("$tag CardStyle.SOFT must enforce >= 1.dp cardBorder floor", softLook.cardBorder)
                assertNotNull("$tag CardStyle.SOFT must enforce >= 1.dp panelBorder floor", softLook.panelBorder)
                assertTrue(
                    "$tag CardStyle.SOFT cardBorder width must be >= 1.dp",
                    softLook.cardBorder!!.width >= 1.dp,
                )
            }
        }
    }

    @Test
    fun cardStyleSoftMatchesFrostedSurfaceTokensAndBorderFloorAcrossAllSoftPacks() {
        val softPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.MAC_AQUA,
        )
        for (palette in listOf(Palettes.ALL.first(), Palettes.requireByKey("paper"), Palettes.requireByKey("cyber_ice"))) {
            val frostedScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val frostedExtra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val frostedLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, frostedScheme, frostedExtra)

            for (pack in softPacks) {
                assertEquals("${pack.key} must use CardStyle.SOFT", CardStyle.SOFT, pack.look.card)
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val softLook = LookResolver.resolve(pack, scheme, extra)
                val tag = "${palette.key} × ${pack.key}"

                assertEquals("$tag cardSurface must match CardStyle.FROSTED (surfaceContainerLow)", scheme.surfaceContainerLow, softLook.cardSurface)
                assertEquals("$tag tileSurface must match CardStyle.FROSTED (surfaceContainerLow)", scheme.surfaceContainerLow, softLook.tileSurface)
                assertEquals("$tag panelSurface must match CardStyle.FROSTED (surfaceContainerLow @ HUD_OVERLAY_SURFACE_ALPHA)", scheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA), softLook.panelSurface)
                assertEquals("$tag cardSurface must equal FROSTED", frostedLook.cardSurface, softLook.cardSurface)
                assertEquals("$tag tileSurface must equal FROSTED", frostedLook.tileSurface, softLook.tileSurface)
                assertEquals("$tag panelSurface must equal FROSTED", frostedLook.panelSurface, softLook.panelSurface)
                val cardBorder = requireNotNull(softLook.cardBorder) { "$tag cardBorder must be non-null with 1.dp floor" }
                val panelBorder = requireNotNull(softLook.panelBorder) { "$tag panelBorder must be non-null with 1.dp floor" }
                val frostedCardBorder = requireNotNull(frostedLook.cardBorder) { "$tag frosted cardBorder must be non-null" }
                val frostedPanelBorder = requireNotNull(frostedLook.panelBorder) { "$tag frosted panelBorder must be non-null" }
                assertTrue("$tag cardBorder.width must enforce >= 1.dp floor", cardBorder.width >= 1.dp)
                assertTrue("$tag panelBorder.width must enforce >= 1.dp floor", panelBorder.width >= 1.dp)
                assertEquals("$tag cardBorder.width must equal FROSTED", frostedCardBorder.width, cardBorder.width)
                assertEquals("$tag panelBorder.width must equal FROSTED", frostedPanelBorder.width, panelBorder.width)
                val expectedSoftElevation = if (pack.navChrome == NavChrome.ORBITAL_HUD) 8.dp else 4.dp
                assertEquals("$tag cardElevation must be $expectedSoftElevation", expectedSoftElevation, softLook.cardElevation)
                assertEquals("$tag FROSTED cardElevation must remain 6.dp", 6.dp, frostedLook.cardElevation)
                assertEquals("$tag cardAccentBarWidth must be 3.dp", 3.dp, softLook.cardAccentBarWidth)
            }
        }
    }

    @Test
    fun themedCardSurfacePolicyZerosShadowPreservesCallerBorderAndEnforcesFrostedRimContrast() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val callerBorder = BorderStroke(2.dp, scheme.primary)

                val defaultPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    shadowElevation = 6.dp,
                )
                val explicitBorderPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    border = callerBorder,
                    shadowElevation = 6.dp,
                )

                val expectsShader = look.cardSurface != Color.Transparent &&
                    (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.GLOSS)

                assertEquals("$tag useShaderBackdrop", expectsShader, defaultPolicy.useShaderBackdrop)

                if (expectsShader) {
                    assertEquals("$tag shader card surfaceColor must be transparent", Color.Transparent, defaultPolicy.surfaceColor)
                    assertEquals("$tag shader card must zero shadowElevation", 0.dp, defaultPolicy.shadowElevation)
                    assertEquals("$tag shader card must zero tonalElevation", 0.dp, defaultPolicy.tonalElevation)
                    assertNull("$tag shader card with no caller border must not double-draw default border", defaultPolicy.surfaceBorder)
                    assertEquals("$tag default frostedRimBorderWidth must be 1.dp", 1.dp, defaultPolicy.frostedRimBorderWidth)
                    if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                        assertNull("$tag frosted card must route solid caller border into rim instead of Surface", explicitBorderPolicy.surfaceBorder)
                        assertEquals("$tag frosted card must route caller border color to rim", scheme.primary, explicitBorderPolicy.frostedRimBorderColor)
                        assertEquals("$tag frosted card must route caller border width to rim", 2.dp, explicitBorderPolicy.frostedRimBorderWidth)
                        assertNull("$tag frosted card must leave glossRimBorderColor null", explicitBorderPolicy.glossRimBorderColor)
                    } else {
                        assertNull("$tag gloss card must route solid caller border into rim instead of Surface", explicitBorderPolicy.surfaceBorder)
                        assertEquals("$tag gloss card must route caller border color to gloss rim", scheme.primary, explicitBorderPolicy.glossRimBorderColor)
                        assertNull("$tag gloss card with no caller border must leave glossRimBorderColor null", defaultPolicy.glossRimBorderColor)
                    }
                    assertEquals("$tag shader card with caller border must still zero shadowElevation", 0.dp, explicitBorderPolicy.shadowElevation)
                } else {
                    val expectedShadow = if (look.overlayShadowPolicy == ShadowPolicy.NONE || look.cardSurface == Color.Transparent) 0.dp else 6.dp
                    assertEquals("$tag non-shader card shadowElevation", expectedShadow, defaultPolicy.shadowElevation)
                    if (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                        assertNull("$tag ${pack.look.card} card suppresses 4-sided solid caller border", explicitBorderPolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag non-shader card preserves caller border", callerBorder, explicitBorderPolicy.surfaceBorder)
                    }
                }

                // Frosted rim border color passed to liquidGlassSurface must meet WCAG 2.2 AA chrome contrast (>= 3.0:1)
                val contrastRef = if (look.cardSurface == Color.Transparent) scheme.surface else look.cardSurface.copy(alpha = 1f)
                assertMinContrast(
                    "$tag ThemedCard frostedRimBorderColor vs cardSurface",
                    defaultPolicy.frostedRimBorderColor,
                    contrastRef,
                    ColorContrast.WCAG_AA_CHROME,
                )
                if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                    val isLightBackdrop = ColorContrast.relativeLuminance(contrastRef) >= 0.35
                    val highlight = ColorContrast.defaultLiquidGlassHighlight(scheme.onSurface, isLightBackdrop)
                    val cardTint = ColorContrast.resolveLiquidGlassTint(
                        baseTint = contrastRef,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = highlight,
                        isLight = isLightBackdrop,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    )
                    ColorContrast.liquidGlassCompositeEnvelope(
                        tint = cardTint,
                        highlight = highlight,
                        isLight = isLightBackdrop,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    ).forEachIndexed { idx, bg ->
                        assertMinContrast(
                            "$tag ThemedCard frostedRimBorderColor vs translucent env[$idx]",
                            defaultPolicy.frostedRimBorderColor,
                            bg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }

                // LocalGlassEffectsEnabled = false fallback must never leave a missing background
                val fallbackPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    border = callerBorder,
                    shadowElevation = 4.dp,
                )
                assertFalse("$tag glassEnabled=false must disable useShaderBackdrop", fallbackPolicy.useShaderBackdrop)
                if (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                    assertNull("$tag ${pack.look.card} glassEnabled=false suppresses 4-sided solid caller border", fallbackPolicy.surfaceBorder)
                } else {
                    assertEquals("$tag glassEnabled=false must restore caller border on Surface", callerBorder, fallbackPolicy.surfaceBorder)
                }
                if (look.surfaceTreatment == SurfaceTreatment.FROSTED && look.cardSurface != Color.Transparent) {
                    assertEquals("$tag frosted fallback must be opaque", 1f, fallbackPolicy.surfaceColor.alpha, 0.001f)
                }
            }
        }
    }
}

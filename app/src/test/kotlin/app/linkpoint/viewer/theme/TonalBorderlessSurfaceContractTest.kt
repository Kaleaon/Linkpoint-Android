package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.NotificationAlertSeverity
import app.linkpoint.viewer.ui.components.ChromeElevation
import app.linkpoint.viewer.ui.components.HeaderSoundState
import app.linkpoint.viewer.ui.components.PanelDividerStyle
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.chromeElevationFor
import app.linkpoint.viewer.ui.components.hudChipBorder
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudChipSolidBackgroundColor
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveAccountRoleBadgeBorderSpec
import app.linkpoint.viewer.ui.components.resolveDesktopInlineChatInputBorder
import app.linkpoint.viewer.ui.components.resolveDesktopMenuBarTriggerBorder
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveFloaterGeometryPopoverBorder
import app.linkpoint.viewer.ui.components.resolveLinkpointInlineTextFieldBorder
import app.linkpoint.viewer.ui.components.resolveLinkpointInlineTextFieldContainerColor
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveMasterAudioMuteButtonBorder
import app.linkpoint.viewer.ui.components.resolveParcelAudioControlBorder
import app.linkpoint.viewer.ui.components.resolveReaderTypographyToggleBorder
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarBorder
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarContainerBorder
import app.linkpoint.viewer.ui.components.resolveSliderControlContainerColor
import app.linkpoint.viewer.ui.components.resolveSliderNumericValueChipBorder
import app.linkpoint.viewer.ui.components.resolveSliderNumericValueChipShape
import app.linkpoint.viewer.ui.components.resolveSliderResetButtonBorder
import app.linkpoint.viewer.ui.components.resolveTeleportHistoryPanelBorder
import app.linkpoint.viewer.ui.components.resolveTeleportHistoryTriggerBorder
import app.linkpoint.viewer.ui.components.resolveThemedAccordionCountBadgeColors
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderShape
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import app.linkpoint.viewer.ui.components.resolveThemedBorderStroke
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedClickableSurfaceColors
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedDropdownSelectorBorder
import app.linkpoint.viewer.ui.components.resolveThemedIconButtonContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerColors
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceChildTonalTier
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveViewportOverlayAccentBorder
import app.linkpoint.viewer.ui.components.shouldSuppressSurfaceRoleBorder
import app.linkpoint.viewer.ui.components.shouldSuppressTonalSurfaceBorder
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.resolveAutopilotStripBorder
import app.linkpoint.viewer.ui.resolveAutopilotStripBorderColor
import app.linkpoint.viewer.ui.resolveBulkQueueItemThumbnailBorder
import app.linkpoint.viewer.ui.resolveCommandPaletteSearchBarBorder
import app.linkpoint.viewer.ui.resolveDesktopBarBorder
import app.linkpoint.viewer.ui.resolveDesktopCameraHudBorder
import app.linkpoint.viewer.ui.resolveHeaderSoundContainerColor
import app.linkpoint.viewer.ui.resolveLayoutPackTileBorder
import app.linkpoint.viewer.ui.resolveM3ExpressivePortraitNavTopDividerThickness
import app.linkpoint.viewer.ui.resolveM3ExpressiveSelectedNavLabelColor
import app.linkpoint.viewer.ui.resolveMaterialYouPaletteTileBorder
import app.linkpoint.viewer.ui.resolveMinimapResidentCalloutChrome
import app.linkpoint.viewer.ui.resolveNearbyChatToastBorder
import app.linkpoint.viewer.ui.resolveNotificationCardSurfaceStyle
import app.linkpoint.viewer.ui.resolvePaletteRowBorder
import app.linkpoint.viewer.ui.resolvePhototoolsDofStatusRowBorder
import app.linkpoint.viewer.ui.resolvePhototoolsVideoTimerBorder
import app.linkpoint.viewer.ui.resolvePresetGroupCardBorder
import app.linkpoint.viewer.ui.resolveRadialPieButtonBorder
import app.linkpoint.viewer.ui.resolveSettingsAccentBadgeColors
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import app.linkpoint.viewer.ui.resolveSplitCockpitToolsTriggerBorder
import app.linkpoint.viewer.ui.resolveTextureConsoleControlBorder
import app.linkpoint.viewer.ui.resolveViewportHoverTooltipFrameStyle
import app.linkpoint.viewer.ui.resolveVoicePttHoldButtonBorder
import app.linkpoint.viewer.ui.resolveWorldActionTileBorder
import app.linkpoint.viewer.ui.resolveWorldChatBarBorder
import app.linkpoint.viewer.ui.resolveWorldChatBarSurfaceConfig
import app.linkpoint.viewer.ui.resolveWorldChatBarTonalElevation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral contract tests verifying that [CardStyle.TONAL] / [NavChrome.M3_EXPRESSIVE]
 * overlay surfaces, panels, bars, and controls resolve borderless at the token root while
 * preserving borders, dividers, focus rings, and elevation rules across all non-tonal packs.
 */
class TonalBorderlessSurfaceContractTest {

    @Test
    fun lookResolverPanelBorderIsNullForTonalAndPreservedForNonTonalPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            when (pack.look.card) {
                CardStyle.TONAL -> {
                    assertNull("${pack.key} cardBorder must be null", resolved.cardBorder)
                    assertNull("${pack.key} panelBorder must be null", resolved.panelBorder)
                }

                CardStyle.FLAT, CardStyle.CAP -> {
                    assertNull("${pack.key} panelBorder must remain null", resolved.panelBorder)
                }

                CardStyle.BEVEL -> {
                    val isSharpBevel = pack.navChrome == NavChrome.WIN95_CLASSIC || pack.navChrome == NavChrome.WINAMP_CLASSIC
                    if (isSharpBevel) {
                        assertNull("${pack.key} sharp bevel panelBorder must be null", resolved.panelBorder)
                    } else {
                        assertNotNull("${pack.key} non-sharp bevel panelBorder must remain non-null", resolved.panelBorder)
                    }
                }

                CardStyle.BOX, CardStyle.CRT, CardStyle.CHAMFER,
                CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED,
                -> {
                    assertNotNull("${pack.key} panelBorder must remain non-null", resolved.panelBorder)
                }

                CardStyle.RULE, CardStyle.QUIET -> {
                    if (pack.borderWidth > 0.dp) {
                        assertNotNull("${pack.key} panelBorder must remain non-null", resolved.panelBorder)
                    } else {
                        assertNull("${pack.key} panelBorder must be null when borderWidth is 0.dp", resolved.panelBorder)
                    }
                }
            }
        }
    }

    @Test
    fun panelSurfaceAndDropdownMenuInheritNullBorderForTonalPack() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.M3_EXPRESSIVE
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val resolved = LookResolver.resolve(pack, cs, extra)

        val panelStyle = resolveThemedSurfaceStyle(
            look = resolved,
            colorScheme = cs,
            role = ThemedSurfaceRole.PANEL,
        )
        assertNull("ThemedSurface(PANEL) must be borderless for M3_EXPRESSIVE", panelStyle.border)

        val dropdownStyle = resolveThemedDropdownContainerStyle(resolved)
        assertNull("ThemedDropdownMenu must be borderless for M3_EXPRESSIVE", dropdownStyle.border)
    }

    @Test
    fun modalChromeTokensOmitBorderForTonalAndPreserveNonBeveledNonTonalPacks() {
        val palette = Palettes.ALL.first()
        val typography = Typography()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val tokens = modalChromeTokens(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )

            val expectNullBorder = pack.navChrome == NavChrome.WINAMP_CLASSIC ||
                pack.navChrome == NavChrome.WIN95_CLASSIC ||
                LookResolver.toolPanelChromeFor(pack).frameOwnsOuterBorder ||
                resolved.surfaceTreatment == SurfaceTreatment.FROSTED ||
                resolved.surfaceTreatment == SurfaceTreatment.GLOSS ||
                pack.look.card == CardStyle.TONAL

            if (expectNullBorder) {
                assertNull("${pack.key} modal border must be null", tokens.border)
            } else {
                assertNotNull("${pack.key} modal border must be preserved", tokens.border)
            }
        }
    }

    @Test
    fun segmentedSubViewBarOmitsFallbackBorderForTonalAndPreservesNonTonalFillPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val border = resolveSegmentedSubViewBarBorder(resolved)

            when (pack.look.seg) {
                SegStyle.FILL -> {
                    if (pack.look.card == CardStyle.TONAL || resolved.usesRetroBevelChrome()) {
                        assertNull("${pack.key} SegStyle.FILL must omit flat border for TONAL/retro-bevel", border)
                    } else {
                        assertNotNull("${pack.key} non-tonal SegStyle.FILL must keep border", border)
                    }
                }

                SegStyle.PIVOT, SegStyle.TEXT -> {
                    assertNull("${pack.key} ${pack.look.seg} must remain borderless", border)
                }
            }
        }
    }

    @Test
    fun toolChromePanelStyleUsesNullBorderAndNoDividerForTonal() {
        val palette = Palettes.ALL.first()
        val typography = Typography()
        val pack = LayoutPacks.M3_EXPRESSIVE
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val resolved = LookResolver.resolve(pack, cs, extra)
        val style = panelChromeStyle(
            pack = pack,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = typography,
            extra = extra,
            resolvedLook = resolved,
        )

        assertNull("M3_EXPRESSIVE floating tool panel must be borderless", style.border)
        assertEquals(
            "M3_EXPRESSIVE floating tool panel must omit header divider",
            PanelDividerStyle.NONE,
            style.divider,
        )
    }

    @Test
    fun worldChatBarIsBorderlessUnfocusedPreservesFocusBorderAndAppliesTonalElevationForM3Expressive() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            val unfocusedBorder = resolveWorldChatBarBorder(pack, resolved, inputFocused = false)
            val focusedBorder = resolveWorldChatBarBorder(pack, resolved, inputFocused = true)
            val unfocusedSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = pack.navChrome,
                look = resolved,
                inputFocused = false,
                glassEnabled = true,
            )
            val focusedSurface = resolveWorldChatBarSurfaceConfig(
                navChrome = pack.navChrome,
                look = resolved,
                inputFocused = true,
                glassEnabled = true,
            )
            val tonalElevation = resolveWorldChatBarTonalElevation(pack, resolved)
            val toastBorder = resolveNearbyChatToastBorder(pack, resolved, borderAlpha = 0.55f)
            val shellChromeTonalElevation = resolveShellChromeElevation(resolved.shadowPolicy, resolved.cardTonalElevation)
            val shellChromeShadowElevation = resolveShellChromeElevation(resolved.shadowPolicy, resolved.chromeShadowElevation)

            if (pack.navChrome == NavChrome.M3_EXPRESSIVE) {
                assertNull("M3_EXPRESSIVE WorldChatBar must be borderless when unfocused", unfocusedBorder)
                assertNotNull("M3_EXPRESSIVE WorldChatBar must preserve focus border when focused", focusedBorder)
                assertNull("M3_EXPRESSIVE WorldChatBar surface config must be borderless when unfocused", unfocusedSurface.border)
                assertNotNull("M3_EXPRESSIVE WorldChatBar surface config must preserve focus border when focused", focusedSurface.border)
                assertEquals(
                    "M3_EXPRESSIVE WorldChatBar must apply 0.dp tonalElevation to avoid double-tinting",
                    0.dp,
                    tonalElevation,
                )
                assertEquals(
                    "M3_EXPRESSIVE shell chrome tonalElevation must resolve to 0.dp",
                    0.dp,
                    shellChromeTonalElevation,
                )
                assertEquals(
                    "M3_EXPRESSIVE shell chrome shadowElevation must preserve cardElevation",
                    resolved.cardElevation,
                    shellChromeShadowElevation,
                )
                assertTrue("M3_EXPRESSIVE cardElevation must be positive", resolved.cardElevation > 0.dp)
                assertNull("M3_EXPRESSIVE NearbyChatOverlayStrip toast pills must be borderless", toastBorder)
            } else {
                if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
                    assertNull(
                        "STARGATE_COMMAND WorldChatBar unfocused border must be null (framed by stargateTacticalFrame)",
                        unfocusedBorder,
                    )
                    assertNull(
                        "STARGATE_COMMAND WorldChatBar focused border must be null (framed by stargateTacticalFrame)",
                        focusedBorder,
                    )
                    assertNull(
                        "STARGATE_COMMAND NearbyChatOverlayStrip toast pills must be borderless (framed by stargateTacticalFrame)",
                        toastBorder,
                    )
                } else if (pack.navChrome == NavChrome.LEFT_RAIL) {
                    assertNull(
                        "LEFT_RAIL WorldChatMiniFeed unfocused border must be null (framed by artDecoSteppedFrame)",
                        unfocusedBorder,
                    )
                    assertNull(
                        "LEFT_RAIL WorldChatMiniFeed focused border must be null (framed by artDecoSteppedFrame)",
                        focusedBorder,
                    )
                    assertNull(
                        "LEFT_RAIL WorldChatBar surface config unfocused border must be null (framed by artDecoSteppedFrame)",
                        unfocusedSurface.border,
                    )
                    assertNull(
                        "LEFT_RAIL WorldChatBar surface config focused border must be null (framed by artDecoSteppedFrame)",
                        focusedSurface.border,
                    )
                    assertNull(
                        "LEFT_RAIL NearbyChatOverlayStrip toast pills must be borderless (framed by artDecoSteppedFrame)",
                        toastBorder,
                    )
                } else {
                    assertNotNull("${pack.key} WorldChatBar unfocused border must be preserved", unfocusedBorder)
                    assertNotNull("${pack.key} WorldChatBar focused border must be preserved", focusedBorder)
                    assertNotNull("${pack.key} NearbyChatOverlayStrip toast pill border must be preserved", toastBorder)
                }
                val expectedTonal = if (
                    pack.navChrome == NavChrome.BOTTOM_DOCK ||
                    pack.navChrome == NavChrome.SKEUOMORPH
                ) {
                    resolved.cardTonalElevation
                } else {
                    0.dp
                }
                assertEquals("${pack.key} WorldChatBar tonalElevation", expectedTonal, tonalElevation)
            }
        }
    }

    @Test
    fun tonalInputContainerUsesSurfaceContainerHighestAndNonTonalPacksPreserveExistingContainers() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, cs, extra)

                when (pack.look.card) {
                    CardStyle.TONAL -> {
                        assertEquals(
                            "${palette.key}/${pack.key} tonal inputContainer must use surfaceContainerHighest",
                            cs.surfaceContainerHighest,
                            resolved.inputContainer,
                        )
                    }

                    CardStyle.CAP -> {
                        assertEquals(
                            "${palette.key}/${pack.key} CAP inputContainer must remain surfaceContainerLow",
                            cs.surfaceContainerLow,
                            resolved.inputContainer,
                        )
                    }

                    CardStyle.BOX -> {
                        val expected = if (!pack.uppercaseHeaders) cs.surfaceContainerLow else cs.background
                        assertEquals("${palette.key}/${pack.key} BOX inputContainer", expected, resolved.inputContainer)
                    }

                    CardStyle.CRT -> {
                        assertEquals("${palette.key}/${pack.key} CRT inputContainer", cs.background, resolved.inputContainer)
                    }

                    else -> {
                        assertEquals(
                            "${palette.key}/${pack.key} non-tonal inputContainer must remain surfaceContainerLowest",
                            cs.surfaceContainerLowest,
                            resolved.inputContainer,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun activeThemedIconButtonOmitsBorderForTonalAndPreservesPrimaryBorderForNonTonalPacks() {
        val palette = Palettes.ALL.first()
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x61EEEEEE),
        )
        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (pack in LayoutPacks.ALL) {
                val tag = "${pack.key}(hc=$highContrast)"
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val resolved = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val enabledStyle = resolveThemedIconButtonContainerStyle(
                    look = resolved,
                    enabled = true,
                    activeContainer = true,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = cs.secondaryContainer,
                    onSecondaryContainer = cs.onSecondaryContainer,
                    primary = cs.primary,
                )
                val disabledStyle = resolveThemedIconButtonContainerStyle(
                    look = resolved,
                    enabled = false,
                    activeContainer = true,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = cs.secondaryContainer,
                    onSecondaryContainer = cs.onSecondaryContainer,
                    primary = cs.primary,
                )

                assertEquals("$tag active icon button must fill with secondaryContainer", cs.secondaryContainer, enabledStyle.containerColor)
                val opaqueActiveBg = if (enabledStyle.containerColor.alpha < 1f) {
                    ColorContrast.compositeOver(enabledStyle.containerColor, resolved.cardContrastSurface)
                } else {
                    enabledStyle.containerColor.copy(alpha = 1f)
                }
                assertTrue(
                    "$tag active icon button content must meet >= $textFloor:1 against active container",
                    ColorContrast.contrastRatio(enabledStyle.contentColor, opaqueActiveBg) >= textFloor,
                )
                if (pack.look.card == CardStyle.TONAL && !highContrast) {
                    assertNull("$tag enabled active icon button must omit border", enabledStyle.borderColor)
                    assertNull("$tag disabled active icon button must omit border", disabledStyle.borderColor)
                } else {
                    val expectedCalibratedBorder = ColorContrast.resolveInteractiveBorderColor(
                        borderColor = cs.primary,
                        backgrounds = listOf(resolved.cardContrastSurface, resolved.panelSurface).distinct(),
                        minRatio = chromeFloor,
                        clampOpaque = true,
                    )
                    assertEquals(
                        "$tag enabled active icon button must use calibrated primary border",
                        expectedCalibratedBorder,
                        enabledStyle.borderColor,
                    )
                    assertTrue(
                        "$tag enabled active icon border must meet >= $chromeFloor:1 against cardContrastSurface",
                        ColorContrast.contrastRatio(enabledStyle.borderColor!!, resolved.cardContrastSurface) >= chromeFloor,
                    )
                    assertTrue(
                        "$tag enabled active icon border must meet >= $chromeFloor:1 against panelSurface",
                        ColorContrast.contrastRatio(enabledStyle.borderColor!!, resolved.panelSurface) >= chromeFloor,
                    )
                    val expectedDisabledBorder = if (resolved.usesWireframeChromePolicy || highContrast) {
                        expectedCalibratedBorder
                    } else {
                        expectedCalibratedBorder.copy(alpha = 0.38f)
                    }
                    assertEquals(
                        "$tag disabled active icon button must preserve expected calibrated border",
                        expectedDisabledBorder,
                        disabledStyle.borderColor,
                    )
                }
            }
        }
    }

    @Test
    fun appearancePickerCardsAndTilesAreBorderlessForTonalAndPreserveBordersForNonTonalPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            val presetExpandedBorder = resolvePresetGroupCardBorder(
                look = resolved,
                containsActive = false,
                isExpanded = true,
                groupAccent = cs.primary,
            )
            val presetActiveBorder = resolvePresetGroupCardBorder(
                look = resolved,
                containsActive = true,
                isExpanded = false,
                groupAccent = cs.primary,
            )
            val presetIdleBorder = resolvePresetGroupCardBorder(
                look = resolved,
                containsActive = false,
                isExpanded = false,
                groupAccent = cs.primary,
            )
            val layoutTileSelectedBorder = resolveLayoutPackTileBorder(pack, resolved, selected = true, colorScheme = cs)
            val layoutTileUnselectedBorder = resolveLayoutPackTileBorder(pack, resolved, selected = false, colorScheme = cs)
            val materialYouSelectedBorder = resolveMaterialYouPaletteTileBorder(resolved, selected = true, colorScheme = cs)
            val materialYouUnselectedBorder = resolveMaterialYouPaletteTileBorder(resolved, selected = false, colorScheme = cs)
            val paletteRowSelectedBorder = resolvePaletteRowBorder(pack, resolved, selected = true, groupAccent = cs.primary)
            val paletteRowUnselectedBorder = resolvePaletteRowBorder(pack, resolved, selected = false, groupAccent = cs.primary)

            assertNull("${pack.key} idle preset group card border must be null", presetIdleBorder)
            assertNull("${pack.key} unselected palette row border must be null", paletteRowUnselectedBorder)

            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} expanded preset group card must be borderless", presetExpandedBorder)
                assertNull("${pack.key} active preset group card must be borderless", presetActiveBorder)
                assertNull("${pack.key} selected LayoutPackTile must be borderless", layoutTileSelectedBorder)
                assertNull("${pack.key} unselected LayoutPackTile must be borderless", layoutTileUnselectedBorder)
                assertNull("${pack.key} selected MaterialYouPaletteTile must be borderless", materialYouSelectedBorder)
                assertNull("${pack.key} unselected MaterialYouPaletteTile must be borderless", materialYouUnselectedBorder)
                assertNull("${pack.key} selected PaletteRow must be borderless", paletteRowSelectedBorder)
            } else {
                val expectedPresetWidth = resolved.emphasisBorderWidth(1.5.dp)
                assertNotNull("${pack.key} expanded preset group card must keep border", presetExpandedBorder)
                assertNotNull("${pack.key} active preset group card must keep border", presetActiveBorder)
                assertEquals(
                    "${pack.key} expanded preset group card border width must match emphasisBorderWidth(1.5.dp)",
                    expectedPresetWidth,
                    presetExpandedBorder?.width,
                )
                assertEquals(
                    "${pack.key} active preset group card border width must match emphasisBorderWidth(1.5.dp)",
                    expectedPresetWidth,
                    presetActiveBorder?.width,
                )
                assertNotNull("${pack.key} selected LayoutPackTile must keep border", layoutTileSelectedBorder)
                assertNotNull("${pack.key} unselected LayoutPackTile must keep border", layoutTileUnselectedBorder)
                assertNotNull("${pack.key} selected MaterialYouPaletteTile must keep border", materialYouSelectedBorder)
                assertNotNull("${pack.key} unselected MaterialYouPaletteTile must keep border", materialYouUnselectedBorder)
                assertNotNull("${pack.key} selected PaletteRow must keep border", paletteRowSelectedBorder)
            }
        }
    }

    @Test
    fun desktopBarsCameraHudTaskbarControlsAndFloatersAreBorderlessForTonalAndPreserveNonTonalPacks() {
        val palette = Palettes.byKey("lcars_tng")
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolved = LookResolver.resolve(pack, cs, extra, palette.effects, palette.desktopAdaptation)
            val barBorder = resolveDesktopBarBorder(resolved, cs.outlineVariant)
            val cameraHudBorder = resolveDesktopCameraHudBorder(pack.cameraHud, pack, cs.outlineVariant)
            val activeTaskbarWidth = resolveDesktopTaskbarControlBorderWidth(resolved, isActive = true)
            val inactiveTaskbarWidth = resolveDesktopTaskbarControlBorderWidth(resolved, isActive = false)
            val expandedMenuTriggerBorder = resolveDesktopMenuBarTriggerBorder(
                look = resolved,
                expanded = true,
                expandedColor = cs.primary,
                idleColor = cs.outlineVariant,
            )
            val collapsedMenuTriggerBorder = resolveDesktopMenuBarTriggerBorder(
                look = resolved,
                expanded = false,
                expandedColor = cs.primary,
                idleColor = cs.outlineVariant,
            )
            val inlineChatInputBorder = resolveDesktopInlineChatInputBorder(
                look = resolved,
                outlineColor = cs.outlineVariant,
            )
            val activeFloater = resolved.resolveFloaterChrome(isActive = true, isShaded = false)

            assertNull(
                "${pack.key} menu trigger with custom frameModifier must omit flat border",
                resolveDesktopMenuBarTriggerBorder(
                    look = resolved,
                    expanded = true,
                    expandedColor = cs.primary,
                    idleColor = cs.outlineVariant,
                    hasCustomFrameModifier = true,
                ),
            )
            assertNull(
                "${pack.key} idle-transparent menu trigger must omit flat border",
                resolveDesktopMenuBarTriggerBorder(
                    look = resolved,
                    expanded = false,
                    expandedColor = cs.primary,
                    idleColor = cs.outlineVariant,
                    isIdleTransparent = true,
                ),
            )
            assertNull(
                "${pack.key} inline chat input with custom frameModifier must omit flat border",
                resolveDesktopInlineChatInputBorder(
                    look = resolved,
                    outlineColor = cs.outlineVariant,
                    hasCustomFrameModifier = true,
                ),
            )

            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} desktop bar border must be null", barBorder)
                assertNull("${pack.key} desktop camera HUD border must be null", cameraHudBorder)
                assertEquals("${pack.key} active taskbar control border width must be 0.dp", 0.dp, activeTaskbarWidth)
                assertEquals("${pack.key} inactive taskbar control border width must be 0.dp", 0.dp, inactiveTaskbarWidth)
                assertNull("${pack.key} expanded desktop menu trigger border must be null", expandedMenuTriggerBorder)
                assertNull("${pack.key} collapsed desktop menu trigger border must be null", collapsedMenuTriggerBorder)
                assertNull("${pack.key} inline chat input border must be null", inlineChatInputBorder)
                assertEquals(
                    "${pack.key} inline chat input container must resolve to surfaceContainerHighest",
                    cs.surfaceContainerHighest,
                    resolved.inputContainer,
                )
                assertNull("${pack.key} floater outer border must be null", activeFloater.border)
                assertEquals("${pack.key} floater actionButtonBorderWidth must be 0.dp", 0.dp, activeFloater.actionButtonBorderWidth)
                assertEquals("${pack.key} floater windowSurface must be surfaceContainerHigh", cs.surfaceContainerHigh, activeFloater.windowSurface)

                val borderedTonalLook = resolved.copy(panelBorder = resolved.borderStroke(cs.outlineVariant))
                assertNotNull(
                    "${pack.key} tonal pack with explicit panelBorder must preserve expanded menu trigger border",
                    resolveDesktopMenuBarTriggerBorder(
                        look = borderedTonalLook,
                        expanded = true,
                        expandedColor = cs.primary,
                        idleColor = cs.outlineVariant,
                    ),
                )
                assertNotNull(
                    "${pack.key} tonal pack with explicit panelBorder must preserve inline chat input border",
                    resolveDesktopInlineChatInputBorder(
                        look = borderedTonalLook,
                        outlineColor = cs.outlineVariant,
                    ),
                )
            } else {
                if (LookResolver.isSharpBevel(pack)) {
                    assertNull("${pack.key} sharp bevel desktop bar border must be null", barBorder)
                    assertNull("${pack.key} sharp bevel expanded menu trigger border must be null", expandedMenuTriggerBorder)
                    assertNull("${pack.key} sharp bevel collapsed menu trigger border must be null", collapsedMenuTriggerBorder)
                    assertNull("${pack.key} sharp bevel inline chat input border must be null", inlineChatInputBorder)
                } else {
                    assertNotNull("${pack.key} non-tonal desktop bar border must be preserved", barBorder)
                    assertNotNull("${pack.key} non-tonal expanded menu trigger border must be preserved", expandedMenuTriggerBorder)
                    assertNotNull("${pack.key} non-tonal collapsed menu trigger border must be preserved", collapsedMenuTriggerBorder)
                    assertNotNull("${pack.key} non-tonal inline chat input border must be preserved", inlineChatInputBorder)
                }
                if (pack.cameraHud.shadow == ShadowPolicy.BEVEL) {
                    assertNull("${pack.key} bevel camera HUD border must be null", cameraHudBorder)
                } else {
                    assertNotNull("${pack.key} non-tonal camera HUD border must be preserved", cameraHudBorder)
                }
                assertTrue("${pack.key} active taskbar control border width must remain > 0.dp", activeTaskbarWidth > 0.dp)
                assertTrue("${pack.key} inactive taskbar control border width must remain > 0.dp", inactiveTaskbarWidth > 0.dp)
            }
        }
    }

    @Test
    fun tonalOverlayChromeParcelAudioBarAndSnackbarSuppressTonalElevationWhilePreservingShadows() {
        val palette = Palettes.byKey("material_design")
        val typography = Typography()

        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        val m3Cs = buildLinkpointColorScheme(palette, m3Pack)
        val m3Extra = buildLinkpointExtraColors(palette, m3Pack)
        val m3Look = LookResolver.resolve(m3Pack, m3Cs, m3Extra)
        val m3Style = panelChromeStyle(
            pack = m3Pack,
            accentColor = m3Cs.primary,
            colorScheme = m3Cs,
            typography = typography,
            extra = m3Extra,
            resolvedLook = m3Look,
        )

        assertTrue("M3_EXPRESSIVE panel style must set suppressTonalElevation", m3Style.suppressTonalElevation)
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 8.dp),
            chromeElevationFor(
                shadowPolicy = m3Style.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = m3Style.flatOverlayChrome,
                suppressTonalElevation = m3Style.suppressTonalElevation,
            ),
        )
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 10.dp),
            chromeElevationFor(
                shadowPolicy = m3Style.shadowPolicy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = m3Style.flatOverlayChrome,
                suppressTonalElevation = m3Style.suppressTonalElevation,
            ),
        )
        assertEquals(
            ChromeElevation(tonal = 0.dp, shadow = 12.dp),
            chromeElevationFor(
                shadowPolicy = m3Style.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                flatOverlayChrome = m3Style.flatOverlayChrome,
                suppressTonalElevation = m3Style.suppressTonalElevation,
            ),
        )
        assertEquals(
            "M3_EXPRESSIVE ParcelAudioBar tonal elevation must resolve to 0.dp",
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = m3Look.shadowPolicy,
                cardElevation = m3Look.cardTonalElevation,
                surfaceTreatment = m3Look.surfaceTreatment,
                glassEnabled = true,
            ),
        )
        assertEquals(
            "M3_EXPRESSIVE ParcelAudioBar shadow elevation must preserve 4.dp",
            4.dp,
            resolveShellChromeElevation(
                shadowPolicy = m3Look.shadowPolicy,
                cardElevation = m3Look.cardElevation,
                surfaceTreatment = m3Look.surfaceTreatment,
                glassEnabled = true,
            ),
        )
        val m3Snackbar = resolveLinkpointSnackbarStyle(m3Look, m3Cs)
        assertEquals("M3_EXPRESSIVE snackbar tonalElevation must be 0.dp", 0.dp, m3Snackbar.tonalElevation)
        assertTrue("M3_EXPRESSIVE snackbar shadow elevation must remain >= 6.dp", m3Snackbar.elevation >= 6.dp)

        for (pack in listOf(LayoutPacks.COMPACT, LayoutPacks.SKEUOMORPH, LayoutPacks.MAC_AQUA)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            assertFalse("${pack.key} must not suppress tonal elevation", style.suppressTonalElevation)
            assertEquals(
                "${pack.key} dialog chrome elevation must preserve 6.dp tonal and 12.dp shadow",
                ChromeElevation(tonal = 6.dp, shadow = 12.dp),
                chromeElevationFor(
                    shadowPolicy = style.shadowPolicy,
                    elevatedShadow = 12.dp,
                    bevelShadow = 3.dp,
                    flatOverlayChrome = style.flatOverlayChrome,
                    suppressTonalElevation = style.suppressTonalElevation,
                ),
            )
        }
        val pipBoyCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val pipBoyExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
        val pipBoyResolved = LookResolver.resolve(LayoutPacks.PIP_BOY, pipBoyCs, pipBoyExtra)
        val pipBoyStyle = panelChromeStyle(
            pack = LayoutPacks.PIP_BOY,
            accentColor = pipBoyCs.primary,
            colorScheme = pipBoyCs,
            typography = typography,
            extra = pipBoyExtra,
            resolvedLook = pipBoyResolved,
        )
        assertFalse("pipboy must not suppress tonal elevation", pipBoyStyle.suppressTonalElevation)
        assertEquals(
            "pipboy uses ShadowPolicy.ELEVATED so dialog chrome elevation must resolve tonal 6.dp and shadow 12.dp",
            ChromeElevation(tonal = 6.dp, shadow = 12.dp),
            chromeElevationFor(
                shadowPolicy = pipBoyStyle.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                flatOverlayChrome = pipBoyStyle.flatOverlayChrome,
                suppressTonalElevation = pipBoyStyle.suppressTonalElevation,
            ),
        )
    }

    @Test
    fun worldAndDesktopOverlayControlsAreBorderlessForTonalAndPreserveBordersForNonTonalPacks() {
        val palette = Palettes.byKey("material_design")
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolved = LookResolver.resolve(pack, cs, extra, palette.effects, palette.desktopAdaptation)

            val floaterPopoverBorder = resolveFloaterGeometryPopoverBorder(resolved)
            val floaterPopoverGlassBorder = resolveFloaterGeometryPopoverBorder(resolved, glassEnabled = true)
            val videoTimerIdleBorder = resolvePhototoolsVideoTimerBorder(resolved, cs.outlineVariant)
            val videoTimerRecordingBorder = resolvePhototoolsVideoTimerBorder(resolved, cs.error)
            val dofStatusRowBorder = resolvePhototoolsDofStatusRowBorder(resolved, cs.outlineVariant)
            val sharedMediaBannerBorder = resolveWorldActionTileBorder(resolved, cs.primary)
            val autopilotStripBorder = resolveAutopilotStripBorder(resolved, cs)

            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} floater geometry popover border must be null", floaterPopoverBorder)
                assertNull("${pack.key} Phototools idle video timer border must be null", videoTimerIdleBorder)
                assertNull("${pack.key} Phototools recording video timer border must be null", videoTimerRecordingBorder)
                assertNull("${pack.key} Phototools DoF status row border must be null", dofStatusRowBorder)
                assertNull("${pack.key} WorldActionSharedMediaBanner border must be null", sharedMediaBannerBorder)
                assertNull("${pack.key} world_autopilot_strip borderOverride must be null", autopilotStripBorder)

                val explicitBorder = resolved.borderStroke(cs.outlineVariant)
                val borderedTonalLook = resolved.copy(
                    panelBorder = explicitBorder,
                    cardBorder = explicitBorder,
                )
                assertNotNull(
                    "${pack.key} tonal pack with explicit panelBorder must preserve floater geometry popover border",
                    resolveFloaterGeometryPopoverBorder(borderedTonalLook),
                )
                assertNotNull(
                    "${pack.key} tonal pack with explicit cardBorder must preserve Phototools video timer border",
                    resolvePhototoolsVideoTimerBorder(borderedTonalLook, cs.outlineVariant),
                )
                assertNotNull(
                    "${pack.key} tonal pack with explicit cardBorder must preserve Phototools DoF status row border",
                    resolvePhototoolsDofStatusRowBorder(borderedTonalLook, cs.outlineVariant),
                )
                assertNotNull(
                    "${pack.key} tonal pack with explicit cardBorder must preserve WorldAction tile border",
                    resolveWorldActionTileBorder(borderedTonalLook, cs.primary),
                )
                assertNotNull(
                    "${pack.key} tonal pack with explicit cardBorder must preserve world_autopilot_strip borderOverride",
                    resolveAutopilotStripBorder(borderedTonalLook, cs),
                )
            } else {
                assertNotNull("${pack.key} non-tonal floater geometry popover border must be preserved", floaterPopoverBorder)
                if (resolved.surfaceTreatment == SurfaceTreatment.FROSTED || resolved.surfaceTreatment == SurfaceTreatment.GLOSS) {
                    assertNull(
                        "${pack.key} frosted/gloss floater geometry popover border must be null when glassEnabled = true",
                        floaterPopoverGlassBorder,
                    )
                    val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                    val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                    val hcResolved = LookResolver.resolve(
                        pack,
                        hcCs,
                        hcExtra,
                        palette.effects,
                        palette.desktopAdaptation,
                        highContrast = true,
                    )
                    assertNotNull(
                        "${pack.key} high-contrast frosted/gloss floater geometry popover border must remain non-null when glassEnabled = true",
                        resolveFloaterGeometryPopoverBorder(hcResolved, glassEnabled = true),
                    )
                } else {
                    assertNotNull(
                        "${pack.key} non-frosted/non-gloss non-tonal floater geometry popover border must be preserved when glassEnabled = true",
                        floaterPopoverGlassBorder,
                    )
                }
                assertNotNull("${pack.key} non-tonal Phototools idle video timer border must be preserved", videoTimerIdleBorder)
                assertNotNull("${pack.key} non-tonal Phototools recording video timer border must be preserved", videoTimerRecordingBorder)
                assertNotNull("${pack.key} non-tonal Phototools DoF status row border must be preserved", dofStatusRowBorder)
                assertNotNull("${pack.key} non-tonal WorldActionSharedMediaBanner border must be preserved", sharedMediaBannerBorder)
                assertNotNull("${pack.key} non-tonal world_autopilot_strip borderOverride must be preserved", autopilotStripBorder)
                assertEquals(
                    "${pack.key} non-tonal world_autopilot_strip border must match resolveAutopilotStripBorderColor",
                    resolved.borderStroke(color = resolveAutopilotStripBorderColor(cs)),
                    autopilotStripBorder,
                )
            }
        }
    }

    @Test
    fun inlineTextFieldAndSliderControlsAreBorderlessForTonalAndPreserveNonTonalAndCallerOverrides() {
        val palette = Palettes.ALL.first()
        val explicitCallerBorder = BorderStroke(2.dp, Color.Magenta)
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            val inlineDefaultBorder = resolveLinkpointInlineTextFieldBorder(
                look = resolved,
                outlineColor = cs.outlineVariant,
            )
            val inlineExplicitBorder = resolveLinkpointInlineTextFieldBorder(
                look = resolved,
                outlineColor = cs.outlineVariant,
                explicitBorder = explicitCallerBorder,
            )
            val resetBorder = resolveSliderResetButtonBorder(
                look = resolved,
                outlineColor = cs.outlineVariant,
            )
            val chipBorder = resolveSliderNumericValueChipBorder(
                look = resolved,
                outlineColor = cs.outlineVariant,
            )
            val chipContainer = resolveSliderControlContainerColor(
                look = resolved,
                colorScheme = cs,
            )
            val enabledChipColors = resolveThemedClickableSurfaceColors(
                enabled = true,
                color = chipContainer,
                contentColor = cs.onSurface,
                border = chipBorder,
            )
            val disabledChipColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = chipContainer,
                contentColor = cs.onSurface,
                border = chipBorder,
                surfaceColor = cs.surface,
            )

            assertEquals(
                "${pack.key} LinkpointInlineTextField must preserve explicit caller border override",
                explicitCallerBorder,
                inlineExplicitBorder,
            )

            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} LinkpointInlineTextField default border must be null", inlineDefaultBorder)
                assertNull("${pack.key} slider reset button border must be null", resetBorder)
                assertNull("${pack.key} SliderNumericValueChip border must be null", chipBorder)
                assertNull("${pack.key} enabled SliderNumericValueChip surface border must be null", enabledChipColors.border)
                assertNull("${pack.key} disabled SliderNumericValueChip surface border must be null", disabledChipColors.border)
            } else {
                val expectedOutline = resolved.borderStroke(cs.outlineVariant)
                assertEquals(
                    "${pack.key} LinkpointInlineTextField must preserve outlineVariant border",
                    expectedOutline,
                    inlineDefaultBorder,
                )
                assertEquals(
                    "${pack.key} slider reset button must preserve outlineVariant border",
                    expectedOutline,
                    resetBorder,
                )
                assertEquals(
                    "${pack.key} SliderNumericValueChip must preserve outlineVariant border",
                    expectedOutline,
                    chipBorder,
                )
                assertEquals(
                    "${pack.key} enabled SliderNumericValueChip surface border must preserve outlineVariant",
                    expectedOutline,
                    enabledChipColors.border,
                )
                assertNotNull(
                    "${pack.key} disabled SliderNumericValueChip surface border must remain non-null",
                    disabledChipColors.border,
                )
            }
        }
    }

    @Test
    fun tonalControlsAndInactiveFloaterTitlebarsStepContainerTiersAndPreserveNonTonalDefaults() {
        val explicitCallerContainer = Color.Cyan
        for (pack in LayoutPacks.ALL) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, cs, extra)

                val sliderContainer = resolveSliderControlContainerColor(
                    look = resolved,
                    colorScheme = cs,
                )
                val chipShape = resolveSliderNumericValueChipShape(resolved)
                val inlineDefaultContainer = resolveLinkpointInlineTextFieldContainerColor(
                    look = resolved,
                    colorScheme = cs,
                )
                val inlineExplicitContainer = resolveLinkpointInlineTextFieldContainerColor(
                    look = resolved,
                    colorScheme = cs,
                    explicitContainerColor = explicitCallerContainer,
                )

                assertEquals(
                    "${pack.key}/${palette.key} SliderNumericValueChip shape must route through look.chipShape",
                    resolved.chipShape,
                    chipShape,
                )
                assertEquals(
                    "${pack.key}/${palette.key} LinkpointInlineTextField must preserve explicit caller containerColor",
                    explicitCallerContainer,
                    inlineExplicitContainer,
                )

                if (pack.look.card == CardStyle.TONAL) {
                    assertEquals(
                        "${pack.key}/${palette.key} tonal slider controls must step onto look.inputContainer",
                        resolved.inputContainer,
                        sliderContainer,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key} tonal LinkpointInlineTextField must default to look.inputContainer",
                        resolved.inputContainer,
                        inlineDefaultContainer,
                    )
                    assertNotEquals(
                        "${pack.key}/${palette.key} tonal slider controls must separate from cardSurface",
                        resolved.cardSurface,
                        sliderContainer,
                    )
                    assertNotEquals(
                        "${pack.key}/${palette.key} tonal LinkpointInlineTextField must separate from cardSurface",
                        resolved.cardSurface,
                        inlineDefaultContainer,
                    )

                    val chipBorder = resolveSliderNumericValueChipBorder(resolved, cs.outlineVariant)
                    val enabledChip = resolveThemedClickableSurfaceColors(
                        enabled = true,
                        color = sliderContainer,
                        contentColor = cs.onSurface,
                        border = chipBorder,
                        surfaceColor = cs.surface,
                    )
                    val disabledChip = resolveThemedClickableSurfaceColors(
                        enabled = false,
                        color = sliderContainer,
                        contentColor = cs.onSurface,
                        border = chipBorder,
                        surfaceColor = cs.surface,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key} enabled tonal SliderNumericValueChip must use stepped container",
                        sliderContainer,
                        enabledChip.containerColor,
                    )
                    assertNotEquals(
                        "${pack.key}/${palette.key} disabled tonal SliderNumericValueChip must preserve container dimming",
                        enabledChip.containerColor,
                        disabledChip.containerColor,
                    )
                } else {
                    assertEquals(
                        "${pack.key}/${palette.key} non-tonal slider controls must keep surfaceContainerHigh",
                        cs.surfaceContainerHigh,
                        sliderContainer,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key} non-tonal LinkpointInlineTextField must keep surfaceContainerLow",
                        cs.surfaceContainerLow,
                        inlineDefaultContainer,
                    )
                }
            }
        }

        // Verify M3_EXPRESSIVE specifically for pill chip shape and inactive STANDARD floater titlebar separation
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, m3Pack)
            val extra = buildLinkpointExtraColors(palette, m3Pack)
            val resolved = LookResolver.resolve(m3Pack, cs, extra)

            assertEquals(
                "M3_EXPRESSIVE/${palette.key} SliderNumericValueChip must resolve to pill chipShape",
                LookResolver.badgeShapeFor(m3Pack),
                resolveSliderNumericValueChipShape(resolved),
            )

            for (highContrast in listOf(false, true)) {
                val modeCs = buildLinkpointColorScheme(palette, m3Pack, highContrast = highContrast)
                val modeExtra = buildLinkpointExtraColors(palette, m3Pack, modeCs, highContrast = highContrast)
                val modeResolved = LookResolver.resolve(m3Pack, modeCs, modeExtra, highContrast = highContrast)
                val inactiveChrome = LookResolver.resolveFloaterChrome(
                    layout = m3Pack,
                    colorScheme = modeCs,
                    isActive = false,
                    isShaded = false,
                    highContrast = highContrast,
                )
                assertEquals(
                    "M3_EXPRESSIVE/${palette.key} (hc=$highContrast) inactive floater windowSurface must stay surfaceContainerHigh",
                    modeCs.surfaceContainerHigh,
                    inactiveChrome.windowSurface,
                )
                assertEquals(
                    "M3_EXPRESSIVE/${palette.key} (hc=$highContrast) inactive STANDARD titlebar must step to surfaceContainerHighest",
                    modeCs.surfaceContainerHighest,
                    inactiveChrome.titleBarBackground,
                )
                assertNotEquals(
                    "M3_EXPRESSIVE/${palette.key} (hc=$highContrast) inactive titlebar must separate from windowSurface",
                    inactiveChrome.windowSurface,
                    inactiveChrome.titleBarBackground,
                )
                assertNotEquals(
                    "M3_EXPRESSIVE/${palette.key} (hc=$highContrast) slider controls must separate from floater windowSurface",
                    inactiveChrome.windowSurface,
                    resolveSliderControlContainerColor(modeResolved, modeCs),
                )
                assertNotEquals(
                    "M3_EXPRESSIVE/${palette.key} (hc=$highContrast) LinkpointInlineTextField must separate from floater windowSurface",
                    inactiveChrome.windowSurface,
                    resolveLinkpointInlineTextFieldContainerColor(modeResolved, modeCs),
                )
                val minTextFloor = ColorContrast.textFloor(highContrast)
                val opaqueTitleBar = ColorContrast.compositeOver(
                    foreground = inactiveChrome.titleBarBackground,
                    background = inactiveChrome.windowSurface,
                )
                val titleContrast = ColorContrast.contrastRatio(inactiveChrome.titleBarForeground, opaqueTitleBar)
                assertTrue(
                    "M3_EXPRESSIVE/${palette.key} (hc=$highContrast) inactive titlebar foreground contrast ($titleContrast) must meet $minTextFloor",
                    titleContrast >= minTextFloor,
                )
            }
        }
    }

    @Test
    fun hudSegmentedSubViewBarContainerBorderOmitsStrokeForTonalAndRetroBevelAndPreservesNonTonalFillPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            val hudFillBorder = resolveSegmentedSubViewBarContainerBorder(
                look = resolved,
                colorScheme = cs,
                segStyle = SegStyle.FILL,
                isPipBoy = pack.navChrome == NavChrome.PIP_BOY,
                useFrostedGlass = false,
                nestedInFrostedHost = false,
                useHudScrim = true,
            )

            val expectNull = pack.navChrome == NavChrome.PIP_BOY ||
                pack.navChrome == NavChrome.STARGATE_COMMAND ||
                pack.navChrome == NavChrome.CYBERPUNK ||
                pack.look.card == CardStyle.TONAL ||
                resolved.usesRetroBevelChrome()

            if (expectNull) {
                assertNull(
                    "${pack.key} HUD segmented bar (SegStyle.FILL) must omit flat border for TONAL/retro-bevel/Pip-Boy/Stargate/Cyberpunk",
                    hudFillBorder,
                )
            } else {
                val expectedBorder = resolveSegmentedSubViewBarBorder(resolved)
                    ?: resolved.borderStroke(cs.hudOverlayBorderColor(resolved))
                assertEquals(
                    "${pack.key} non-tonal HUD segmented bar (SegStyle.FILL) must preserve container border",
                    expectedBorder,
                    hudFillBorder,
                )
                assertNotNull("${pack.key} non-tonal HUD segmented bar border must be non-null", hudFillBorder)
            }
        }
    }

    @Test
    fun themedInlineStatusBannerOmitsBorderColorForTonalAndPreservesRuleAndNonTonalPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)

            for (tone in StatusBadgeTone.entries) {
                val expectedColors = resolveThemedInlineStatusBannerColors(
                    tone = tone,
                    look = resolved,
                    cs = cs,
                    lp = extra,
                )
                val style = resolveThemedInlineStatusBannerStyle(
                    tone = tone,
                    look = resolved,
                    colorScheme = cs,
                    linkpointColors = extra,
                )

                when (pack.look.card) {
                    CardStyle.TONAL -> {
                        assertEquals("${pack.key}/$tone must use TILE role", ThemedSurfaceRole.TILE, style.role)
                        assertNull("${pack.key}/$tone must resolve null borderColor for CardStyle.TONAL", style.borderColor)
                        val surfaceStyle = resolveThemedSurfaceStyle(
                            look = resolved,
                            colorScheme = cs,
                            role = style.role,
                            shape = style.shape,
                            containerColor = style.containerColor,
                            borderColor = style.borderColor,
                        )
                        assertNull("${pack.key}/$tone ThemedSurface border must be null for CardStyle.TONAL", surfaceStyle.border)
                    }

                    CardStyle.RULE -> {
                        assertEquals("${pack.key}/$tone must route to CARD role for top hairline", ThemedSurfaceRole.CARD, style.role)
                        assertEquals(
                            "${pack.key}/$tone must preserve semantic borderColor for CardStyle.RULE",
                            expectedColors.borderColor,
                            style.borderColor,
                        )
                    }

                    CardStyle.QUIET -> {
                        assertEquals("${pack.key}/$tone must route to CARD role for bottom hairline", ThemedSurfaceRole.CARD, style.role)
                        assertEquals(
                            "${pack.key}/$tone must preserve semantic borderColor for CardStyle.QUIET",
                            expectedColors.borderColor,
                            style.borderColor,
                        )
                        val surfaceStyle = resolveThemedSurfaceStyle(
                            look = resolved,
                            colorScheme = cs,
                            role = style.role,
                            shape = style.shape,
                            containerColor = style.containerColor,
                            borderColor = style.borderColor,
                        )
                        assertNull(
                            "${pack.key}/$tone ThemedSurface border must be null for CardStyle.QUIET",
                            surfaceStyle.border,
                        )
                    }

                    else -> {
                        assertEquals("${pack.key}/$tone must use TILE role", ThemedSurfaceRole.TILE, style.role)
                        assertEquals(
                            "${pack.key}/$tone must preserve semantic borderColor for non-tonal pack",
                            expectedColors.borderColor,
                            style.borderColor,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun themedInlineStatusBannerTonalFillsSeparateFromSurfaceContainerLowAndMeetContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        assertEquals(CardStyle.TONAL, m3Pack.look.card)

        val failures = mutableListOf<String>()
        val opaqueTones = setOf(
            StatusBadgeTone.WARNING,
            StatusBadgeTone.POSITIVE,
            StatusBadgeTone.NEUTRAL,
        )

        for (highContrast in listOf(false, true)) {
            val expectedTextFloor = ColorContrast.textFloor(highContrast)
            val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, m3Pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, m3Pack, highContrast = highContrast)
                val look = LookResolver.resolve(m3Pack, cs, extra, palette.effects, highContrast = highContrast)

                val stylesByTone = StatusBadgeTone.entries.associateWith { tone ->
                    resolveThemedInlineStatusBannerStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = extra,
                    )
                }

                for ((tone, style) in stylesByTone) {
                    val tag = "${palette.key}(hc=$highContrast)/$tone"
                    assertEquals("$tag must keep TILE role", ThemedSurfaceRole.TILE, style.role)
                    if (style.containerColor == cs.surfaceContainerLow) {
                        failures += "$tag containerColor must differ from surfaceContainerLow"
                    }
                    if (tone in opaqueTones) {
                        assertEquals(
                            "$tag tonal containerColor must remain opaque",
                            1.0f,
                            style.containerColor.alpha,
                            0.001f,
                        )
                    }

                    val surfaceStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = style.role,
                        shape = style.shape,
                        containerColor = style.containerColor,
                        borderColor = style.borderColor,
                    )
                    if (!highContrast) {
                        assertNull("$tag must omit borderColor at normal contrast", style.borderColor)
                        assertNull("$tag ThemedSurface border must be null at normal contrast", surfaceStyle.border)
                        assertEquals("$tag tonal elevation must be 0.dp", 0.dp, surfaceStyle.tonalElevation)
                        assertEquals("$tag shadow elevation must be 0.dp", 0.dp, surfaceStyle.shadowElevation)
                    } else {
                        assertNotNull("$tag must restore borderColor in high contrast", style.borderColor)
                        assertNotNull("$tag ThemedSurface border must be restored in high contrast", surfaceStyle.border)
                    }

                    val effectiveBackgrounds = if (style.containerColor.alpha < 1f) {
                        listOf(
                            ColorContrast.compositeOver(style.containerColor, cs.surfaceContainerLow),
                            ColorContrast.compositeOver(style.containerColor, cs.surface),
                        )
                    } else {
                        listOf(style.containerColor.copy(alpha = 1f))
                    }
                    val minTextRatio = effectiveBackgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(style.contentColor, bg)
                    }
                    val minIconRatio = effectiveBackgrounds.minOf { bg ->
                        ColorContrast.contrastRatio(style.iconTint, bg)
                    }
                    if (minTextRatio < expectedTextFloor) {
                        failures += "$tag text=${"%.2f".format(minTextRatio)} < ${"%.2f".format(expectedTextFloor)}"
                    }
                    if (minIconRatio < expectedChromeFloor) {
                        failures += "$tag icon=${"%.2f".format(minIconRatio)} < ${"%.2f".format(expectedChromeFloor)}"
                    }
                }

                val warningFill = stylesByTone.getValue(StatusBadgeTone.WARNING).containerColor
                val positiveFill = stylesByTone.getValue(StatusBadgeTone.POSITIVE).containerColor
                val neutralFill = stylesByTone.getValue(StatusBadgeTone.NEUTRAL).containerColor
                if (warningFill == neutralFill) {
                    failures += "${palette.key}(hc=$highContrast) WARNING fill must differ from NEUTRAL"
                }
                if (positiveFill == neutralFill) {
                    failures += "${palette.key}(hc=$highContrast) POSITIVE fill must differ from NEUTRAL"
                }
                if (!highContrast && warningFill == positiveFill) {
                    failures += "${palette.key}(hc=$highContrast) WARNING fill must differ from POSITIVE"
                }
            }
        }

        assertTrue(
            "Tonal inline status banner contract failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun centralizedTonalSuppressionRemovesCallerBordersAcrossRolesWhilePreservingOptOutsViewportOverlaysAndHighContrast() {
        val palette = Palettes.ALL.first()
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        val cs = buildLinkpointColorScheme(palette, m3Pack)
        val extra = buildLinkpointExtraColors(palette, m3Pack)
        val tonalLook = LookResolver.resolve(m3Pack, cs, extra, highContrast = false)
        val tonalHighContrastLook = LookResolver.resolve(m3Pack, cs, extra, highContrast = true)
        val solidBorder = tonalLook.borderStroke(cs.primary)
        val gradientBorder = BorderStroke(1.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))

        assertTrue(
            "shouldSuppressTonalSurfaceBorder must return true for tonal pack with null border",
            shouldSuppressTonalSurfaceBorder(tonalLook, useDefaultBorder = true, border = null),
        )
        assertTrue(
            "shouldSuppressTonalSurfaceBorder must return true for tonal pack with solid BorderStroke",
            shouldSuppressTonalSurfaceBorder(tonalLook, useDefaultBorder = true, border = solidBorder),
        )
        assertFalse(
            "shouldSuppressTonalSurfaceBorder must preserve borders when highContrast is true",
            shouldSuppressTonalSurfaceBorder(tonalHighContrastLook, useDefaultBorder = true, border = solidBorder),
        )
        assertFalse(
            "shouldSuppressTonalSurfaceBorder must preserve borders when useDefaultBorder is false",
            shouldSuppressTonalSurfaceBorder(tonalLook, useDefaultBorder = false, border = solidBorder),
        )
        assertFalse(
            "shouldSuppressTonalSurfaceBorder must preserve borders when allowRuleBorderRouting is false",
            shouldSuppressTonalSurfaceBorder(
                look = tonalLook,
                useDefaultBorder = true,
                border = solidBorder,
                allowRuleBorderRouting = false,
            ),
        )
        assertFalse(
            "shouldSuppressTonalSurfaceBorder must preserve non-solid brush borders",
            shouldSuppressTonalSurfaceBorder(tonalLook, useDefaultBorder = true, border = gradientBorder),
        )

        val suppressedRoles = listOf(
            ThemedSurfaceRole.CARD,
            ThemedSurfaceRole.TILE,
            ThemedSurfaceRole.BADGE,
            ThemedSurfaceRole.PANEL,
        )
        for (role in suppressedRoles) {
            assertTrue(
                "shouldSuppressSurfaceRoleBorder must suppress $role for CardStyle.TONAL",
                shouldSuppressSurfaceRoleBorder(
                    look = tonalLook,
                    role = role,
                    useDefaultBorder = true,
                    border = solidBorder,
                ),
            )
            val styleFromColor = resolveThemedSurfaceStyle(
                look = tonalLook,
                colorScheme = cs,
                role = role,
                borderColor = cs.primary,
            )
            assertNull("resolveThemedSurfaceStyle($role) must suppress borderColor for CardStyle.TONAL", styleFromColor.border)

            val (policyStyle, backdropPolicy) = resolveThemedSurfacePolicy(
                look = tonalLook,
                colorScheme = cs,
                glassEnabled = false,
                role = role,
                borderColor = cs.primary,
            )
            assertNull("resolveThemedSurfacePolicy($role) style.border must be null for CardStyle.TONAL", policyStyle.border)
            assertNull("resolveThemedSurfacePolicy($role) surfaceBorder must be null for CardStyle.TONAL", backdropPolicy.surfaceBorder)

            val (_, hcBackdropPolicy) = resolveThemedSurfacePolicy(
                look = tonalHighContrastLook,
                colorScheme = cs,
                glassEnabled = false,
                role = role,
                borderColor = cs.primary,
            )
            assertNotNull("resolveThemedSurfacePolicy($role) must preserve border in High Contrast mode", hcBackdropPolicy.surfaceBorder)
            assertEquals(
                "High Contrast border width on $role must be 2.dp",
                2.dp,
                hcBackdropPolicy.surfaceBorder?.width,
            )

            val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                look = tonalLook,
                colorScheme = cs,
                glassEnabled = false,
                role = role,
                borderColor = cs.primary,
                allowRuleBorderRouting = false,
            )
            assertNotNull("resolveThemedSurfacePolicy($role) must preserve border when allowRuleBorderRouting is false", optOutPolicy.surfaceBorder)

            val (_, noDefaultBorderPolicy) = resolveThemedSurfacePolicy(
                look = tonalLook,
                colorScheme = cs,
                glassEnabled = false,
                role = role,
                borderColor = cs.primary,
                useDefaultBorder = false,
            )
            assertNotNull("resolveThemedSurfacePolicy($role) must preserve border when useDefaultBorder is false", noDefaultBorderPolicy.surfaceBorder)

            val (_, gradientPolicy) = resolveThemedSurfacePolicy(
                look = tonalLook,
                colorScheme = cs,
                glassEnabled = false,
                role = role,
                border = gradientBorder,
            )
            assertEquals(
                "resolveThemedSurfacePolicy($role) must preserve non-solid Brush border",
                gradientBorder,
                gradientPolicy.surfaceBorder,
            )
        }

        // VIEWPORT_OVERLAY must be excluded from tonal border suppression
        assertFalse(
            "shouldSuppressSurfaceRoleBorder must exclude VIEWPORT_OVERLAY for CardStyle.TONAL",
            shouldSuppressSurfaceRoleBorder(
                look = tonalLook,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                useDefaultBorder = true,
                border = solidBorder,
            ),
        )
        val overlayStyle = resolveThemedSurfaceStyle(
            look = tonalLook,
            colorScheme = cs,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            borderColor = cs.primary,
        )
        assertNotNull("resolveThemedSurfaceStyle(VIEWPORT_OVERLAY) must preserve caller borderColor", overlayStyle.border)
        val (_, overlayPolicy) = resolveThemedSurfacePolicy(
            look = tonalLook,
            colorScheme = cs,
            glassEnabled = false,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            borderColor = cs.primary,
        )
        assertNotNull("resolveThemedSurfacePolicy(VIEWPORT_OVERLAY) must preserve caller borderColor", overlayPolicy.surfaceBorder)

        // resolveThemedCardSurfacePolicy must suppress tonal borders when !highContrast and preserve opt-outs/HC
        val tonalCardPolicy = resolveThemedCardSurfacePolicy(
            look = tonalLook,
            colorScheme = cs,
            glassEnabled = false,
            borderColor = cs.primary,
        )
        assertNull("resolveThemedCardSurfacePolicy must suppress borderColor for CardStyle.TONAL", tonalCardPolicy.surfaceBorder)

        val tonalCardSolidPolicy = resolveThemedCardSurfacePolicy(
            look = tonalLook,
            colorScheme = cs,
            glassEnabled = false,
            border = solidBorder,
        )
        assertNull("resolveThemedCardSurfacePolicy must suppress solid BorderStroke for CardStyle.TONAL", tonalCardSolidPolicy.surfaceBorder)

        val tonalCardHcPolicy = resolveThemedCardSurfacePolicy(
            look = tonalHighContrastLook,
            colorScheme = cs,
            glassEnabled = false,
            borderColor = cs.primary,
        )
        assertNotNull("resolveThemedCardSurfacePolicy must preserve borderColor in High Contrast mode", tonalCardHcPolicy.surfaceBorder)
        assertEquals("High Contrast card border width must be 2.dp", 2.dp, tonalCardHcPolicy.surfaceBorder?.width)

        val tonalCardOptOutPolicy = resolveThemedCardSurfacePolicy(
            look = tonalLook,
            colorScheme = cs,
            glassEnabled = false,
            borderColor = cs.primary,
            allowRuleBorderRouting = false,
        )
        assertNotNull("resolveThemedCardSurfacePolicy must preserve borderColor when allowRuleBorderRouting is false", tonalCardOptOutPolicy.surfaceBorder)

        // Non-tonal packs must never trigger shouldSuppressTonalSurfaceBorder
        for (pack in LayoutPacks.ALL.filter { it.look.card != CardStyle.TONAL }) {
            val packCs = buildLinkpointColorScheme(palette, pack)
            val packExtra = buildLinkpointExtraColors(palette, pack)
            val packLook = LookResolver.resolve(pack, packCs, packExtra)
            assertFalse(
                "${pack.key} must not trigger shouldSuppressTonalSurfaceBorder",
                shouldSuppressTonalSurfaceBorder(packLook, useDefaultBorder = true, border = null),
            )
        }
    }

    @Test
    fun highContrastTonalSurfacesAndBordersResolve2dpContrastVerifiedStrokes() {
        val pack = LayoutPacks.M3_EXPRESSIVE
        val palettes = listOf(
            Palettes.byKey("material_design_dark"),
            Palettes.byKey("material_design"),
        )
        for (palette in palettes) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, pack, highContrast = true)
            val resolved = LookResolver.resolve(pack, cs, extra, highContrast = true)

            assertNotNull("${palette.key} high-contrast cardBorder must be non-null", resolved.cardBorder)
            assertNotNull("${palette.key} high-contrast panelBorder must be non-null", resolved.panelBorder)
            assertNotNull(
                "${palette.key} high-contrast viewportOverlayBorder must be non-null",
                resolved.viewportOverlayBorder,
            )
            val cardBorder = requireNotNull(resolved.cardBorder)
            val panelBorder = requireNotNull(resolved.panelBorder)
            val overlayBorder = requireNotNull(resolved.viewportOverlayBorder)
            assertEquals("${palette.key} cardBorder width must be 2.dp", 2.dp, cardBorder.width)
            assertEquals("${palette.key} panelBorder width must be 2.dp", 2.dp, panelBorder.width)
            assertEquals("${palette.key} viewportOverlayBorder width must be 2.dp", 2.dp, overlayBorder.width)

            val cardColor = (cardBorder.brush as SolidColor).value
            val panelColor = (panelBorder.brush as SolidColor).value
            val overlayColor = (overlayBorder.brush as SolidColor).value
            assertTrue(
                "${palette.key} cardBorder must meet >= 4.5:1 against cardSurface",
                ColorContrast.contrastRatio(cardColor, resolved.cardSurface) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            assertTrue(
                "${palette.key} panelBorder must meet >= 4.5:1 against panelSurface",
                ColorContrast.contrastRatio(panelColor, resolved.panelSurface) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            assertTrue(
                "${palette.key} viewportOverlayBorder must meet >= 4.5:1 against viewportOverlaySurface",
                ColorContrast.contrastRatio(overlayColor, resolved.viewportOverlaySurface) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )

            val panelStyle = resolveThemedSurfaceStyle(
                look = resolved,
                colorScheme = cs,
                role = ThemedSurfaceRole.PANEL,
            )
            assertEquals(
                "${palette.key} ThemedSurface(PANEL) must inherit 2dp high-contrast panelBorder",
                panelBorder,
                panelStyle.border,
            )
            val dropdownStyle = resolveThemedDropdownContainerStyle(resolved)
            assertEquals(
                "${palette.key} ThemedDropdownMenu must inherit 2dp high-contrast panelBorder",
                panelBorder,
                dropdownStyle.border,
            )
        }
    }

    @Test
    fun directBorderControlsAreBorderlessForTonalAndPreserveNonTonalAndHighContrastBorders() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val hcLook = LookResolver.resolve(pack, cs, extra, highContrast = true)

            val tpTriggerCollapsed = resolveTeleportHistoryTriggerBorder(look, cs, isExpanded = false, expandedContainerColor = cs.primaryContainer)
            val tpTriggerExpanded = resolveTeleportHistoryTriggerBorder(look, cs, isExpanded = true, expandedContainerColor = cs.primaryContainer)
            val tpPanel = resolveTeleportHistoryPanelBorder(look, cs.outlineVariant)
            val parcelAudio = resolveParcelAudioControlBorder(look, cs.outlineVariant, 1.dp)
            val masterMute = resolveMasterAudioMuteButtonBorder(look, cs.outlineVariant)
            val dropdownCollapsed = resolveThemedDropdownSelectorBorder(look, expanded = false)
            val dropdownExpanded = resolveThemedDropdownSelectorBorder(look, expanded = true)
            val paletteSearchIdle = resolveCommandPaletteSearchBarBorder(look, cs, isListening = false)
            val paletteSearchListening = resolveCommandPaletteSearchBarBorder(look, cs, isListening = true)
            val readerToggle = resolveReaderTypographyToggleBorder(look, cs.outlineVariant)
            val textureConsoleFreeze = resolveTextureConsoleControlBorder(look, cs.primary)
            val textureConsoleSort = resolveTextureConsoleControlBorder(look, cs.outlineVariant)

            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} TeleportHistoryDropdown collapsed trigger border must be null", tpTriggerCollapsed)
                assertNull("${pack.key} TeleportHistoryDropdown expanded trigger border must be null", tpTriggerExpanded)
                assertNull("${pack.key} TeleportHistoryDropdown panel border must be null", tpPanel)
                assertNull("${pack.key} ParcelAudioBar control border must be null", parcelAudio)
                assertNull("${pack.key} MasterAudioMuteButton border must be null", masterMute)
                assertNull("${pack.key} ThemedDropdownSelector collapsed border must be null", dropdownCollapsed)
                assertNull("${pack.key} ThemedDropdownSelector expanded border must be null", dropdownExpanded)
                assertNull("${pack.key} CommandPaletteSearchBar idle border must be null", paletteSearchIdle)
                assertNull("${pack.key} CommandPaletteSearchBar listening border must be null", paletteSearchListening)
                assertNull("${pack.key} ReaderTypographyToggle border must be null", readerToggle)
                assertNull("${pack.key} TextureConsoleSheet freeze button border must be null", textureConsoleFreeze)
                assertNull("${pack.key} TextureConsoleSheet sort button border must be null", textureConsoleSort)

                // High Contrast mode restores borders on all seven tonal controls
                assertNotNull("${pack.key} HC TeleportHistoryDropdown trigger border must be restored", resolveTeleportHistoryTriggerBorder(hcLook, cs, isExpanded = false, expandedContainerColor = cs.primaryContainer))
                assertNotNull("${pack.key} HC TeleportHistoryDropdown panel border must be restored", resolveTeleportHistoryPanelBorder(hcLook, cs.outlineVariant))
                assertNotNull("${pack.key} HC ParcelAudioBar control border must be restored", resolveParcelAudioControlBorder(hcLook, cs.outlineVariant, 1.dp))
                assertNotNull("${pack.key} HC MasterAudioMuteButton border must be restored", resolveMasterAudioMuteButtonBorder(hcLook, cs.outlineVariant))
                assertNotNull("${pack.key} HC ThemedDropdownSelector border must be restored", resolveThemedDropdownSelectorBorder(hcLook, expanded = false))
                assertNotNull("${pack.key} HC CommandPaletteSearchBar border must be restored", resolveCommandPaletteSearchBarBorder(hcLook, cs, isListening = false))
                assertNotNull("${pack.key} HC ReaderTypographyToggle border must be restored", resolveReaderTypographyToggleBorder(hcLook, cs.outlineVariant))
                assertNotNull("${pack.key} HC TextureConsoleSheet control border must be restored", resolveTextureConsoleControlBorder(hcLook, cs.outlineVariant))
            } else {
                assertNotNull("${pack.key} non-tonal TeleportHistoryDropdown collapsed trigger border must be preserved", tpTriggerCollapsed)
                assertNotNull("${pack.key} non-tonal TeleportHistoryDropdown expanded trigger border must be preserved", tpTriggerExpanded)
                assertNotNull("${pack.key} non-tonal TeleportHistoryDropdown panel border must be preserved", tpPanel)
                assertNotNull("${pack.key} non-tonal ParcelAudioBar control border must be preserved", parcelAudio)
                assertNotNull("${pack.key} non-tonal MasterAudioMuteButton border must be preserved", masterMute)
                assertNotNull("${pack.key} non-tonal ThemedDropdownSelector collapsed border must be preserved", dropdownCollapsed)
                assertNotNull("${pack.key} non-tonal ThemedDropdownSelector expanded border must be preserved", dropdownExpanded)
                assertNotNull("${pack.key} non-tonal CommandPaletteSearchBar idle border must be preserved", paletteSearchIdle)
                assertNotNull("${pack.key} non-tonal CommandPaletteSearchBar listening border must be preserved", paletteSearchListening)
                if (LookResolver.isSharpBevel(pack)) {
                    assertNull("${pack.key} sharp bevel ReaderTypographyToggle border must remain null", readerToggle)
                } else {
                    assertNotNull("${pack.key} non-tonal ReaderTypographyToggle border must be preserved", readerToggle)
                }
                assertNotNull("${pack.key} non-tonal TextureConsoleSheet freeze button border must be preserved", textureConsoleFreeze)
                assertNotNull("${pack.key} non-tonal TextureConsoleSheet sort button border must be preserved", textureConsoleSort)
            }
        }
    }

    @Test
    fun highContrastTonalFloatersModalsAndDesktopChromeRestore2dpBorders() {
        val pack = LayoutPacks.M3_EXPRESSIVE
        val typography = Typography()
        for (paletteKey in listOf("material_design_dark", "material_design")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, pack, highContrast = true)
            val resolved = LookResolver.resolve(pack, cs, extra, highContrast = true)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val directFloater = LookResolver.resolveFloaterChrome(
                        layout = pack,
                        colorScheme = cs,
                        isActive = isActive,
                        isShaded = isShaded,
                        highContrast = true,
                    )
                    assertEquals(
                        "$paletteKey direct floater (active=$isActive, shaded=$isShaded) borderWidth must be 2.dp",
                        2.dp,
                        directFloater.borderWidth,
                    )
                    assertNotNull(
                        "$paletteKey direct floater (active=$isActive, shaded=$isShaded) border must be non-null",
                        directFloater.border,
                    )
                    val directBorder = requireNotNull(directFloater.border)
                    assertTrue(
                        "$paletteKey direct floater border must meet >= 4.5:1 contrast",
                        ColorContrast.contrastRatio(
                            (directBorder.brush as SolidColor).value,
                            directFloater.windowSurface,
                        ) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                    )

                    val fallbackFloater = resolved.copy(floaterChromeStates = null)
                        .resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    assertEquals(
                        "$paletteKey fallback floater borderWidth must be 2.dp",
                        2.dp,
                        fallbackFloater.borderWidth,
                    )
                    assertNotNull("$paletteKey fallback floater border must be non-null", fallbackFloater.border)
                }
            }

            val modal = modalChromeTokens(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            assertNotNull("$paletteKey high-contrast tonal modal must render a border", modal.border)
            assertEquals("$paletteKey high-contrast tonal modal border width must be 2.dp", 2.dp, modal.border!!.width)

            val toolPanel = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = resolved,
            )
            assertNotNull("$paletteKey high-contrast tonal tool panel must render a border", toolPanel.border)
            assertEquals("$paletteKey high-contrast tonal tool panel border width must be 2.dp", 2.dp, toolPanel.border!!.width)

            val resolvedBarBorder = resolveDesktopBarBorder(resolved, cs.outlineVariant)
            assertNotNull(
                "$paletteKey high-contrast desktop bar border must be non-null",
                resolvedBarBorder,
            )
            val barBorder = requireNotNull(resolvedBarBorder)
            assertEquals(2.dp, barBorder.width)

            val resolvedCameraHudBorder = resolveDesktopCameraHudBorder(
                pack.cameraHud,
                pack,
                cs.outlineVariant,
                highContrast = true,
            )
            assertNotNull(
                "$paletteKey high-contrast desktop camera HUD border must be non-null",
                resolvedCameraHudBorder,
            )
            val cameraHudBorder = requireNotNull(resolvedCameraHudBorder)
            assertEquals(2.dp, cameraHudBorder.width)
            assertNull(
                "$paletteKey default desktop camera HUD border must remain null",
                resolveDesktopCameraHudBorder(pack.cameraHud, pack, cs.outlineVariant, highContrast = false),
            )

            assertNotNull(
                "$paletteKey high-contrast menu bar trigger border must be non-null",
                resolveDesktopMenuBarTriggerBorder(resolved, expanded = false, cs.primary, cs.outlineVariant),
            )
            assertNotNull(
                "$paletteKey high-contrast desktop inline chat input border must be non-null",
                resolveDesktopInlineChatInputBorder(resolved, cs.outlineVariant),
            )
            assertEquals(
                "$paletteKey high-contrast taskbar control border width must be 2.dp",
                2.dp,
                resolveDesktopTaskbarControlBorderWidth(resolved, isActive = false),
            )
            assertNotNull(
                "$paletteKey high-contrast floater geometry popover border must be non-null",
                resolveFloaterGeometryPopoverBorder(resolved),
            )
        }
    }

    @Test
    fun highContrastTonalInteractiveControlsAndOverlaysRestoreBorders() {
        val pack = LayoutPacks.M3_EXPRESSIVE
        val palette = Palettes.byKey("material_design_dark")
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
        val extra = buildLinkpointExtraColors(palette, pack, highContrast = true)
        val resolved = LookResolver.resolve(pack, cs, extra, highContrast = true)

        assertNotNull(
            "High-contrast inline text field must restore border",
            resolveLinkpointInlineTextFieldBorder(resolved, cs.outlineVariant),
        )
        assertNotNull(
            "High-contrast slider reset button must restore border",
            resolveSliderResetButtonBorder(resolved, cs.outlineVariant),
        )
        assertNotNull(
            "High-contrast slider numeric value chip must restore border",
            resolveSliderNumericValueChipBorder(resolved, cs.outlineVariant),
        )
        assertNotNull(
            "High-contrast HUD chip must restore border",
            hudChipBorder(
                showStatefulActiveCue = false,
                navChrome = pack.navChrome,
                resolvedLook = resolved,
                chipBorderColor = cs.outlineVariant,
                activeCueColor = cs.primary,
            ),
        )
        assertNotNull(
            "High-contrast segmented sub-view bar must restore border",
            resolveSegmentedSubViewBarBorder(resolved),
        )
        assertNotNull(
            "High-contrast HUD segmented sub-view bar must restore border",
            resolveSegmentedSubViewBarContainerBorder(
                look = resolved,
                colorScheme = cs,
                segStyle = SegStyle.FILL,
                useHudScrim = true,
            ),
        )
        for (tone in StatusBadgeTone.entries) {
            val bannerStyle = resolveThemedInlineStatusBannerStyle(
                tone = tone,
                look = resolved,
                colorScheme = cs,
                linkpointColors = extra,
            )
            assertNotNull("High-contrast status banner ($tone) must restore borderColor", bannerStyle.borderColor)
        }
        assertNotNull(
            "High-contrast preset group card (active) must restore border",
            resolvePresetGroupCardBorder(resolved, containsActive = true, isExpanded = false, groupAccent = cs.primary),
        )
        assertNotNull(
            "High-contrast layout pack tile must restore border",
            resolveLayoutPackTileBorder(pack, resolved, selected = false, colorScheme = cs),
        )
        assertNotNull(
            "High-contrast Material You palette tile must restore border",
            resolveMaterialYouPaletteTileBorder(resolved, selected = false, colorScheme = cs),
        )
        assertNotNull(
            "High-contrast selected palette row must restore border",
            resolvePaletteRowBorder(pack, resolved, selected = true, groupAccent = cs.primary),
        )
        val tooltipStyle = resolveViewportHoverTooltipFrameStyle(
            layout = pack,
            look = resolved,
            colorScheme = cs,
            extraColors = extra,
        )
        assertEquals("High-contrast viewport hover tooltip borderWidthDp must be 2.dp", 2.dp, tooltipStyle.borderWidthDp)
        assertTrue(
            "High-contrast viewport hover tooltip borderColor must not be transparent",
            tooltipStyle.borderColor != Color.Transparent,
        )
        val minimapCallout = resolveMinimapResidentCalloutChrome(
            layout = pack,
            look = resolved,
            colorScheme = cs,
            extraColors = extra,
        )
        assertNotNull("High-contrast minimap resident callout must restore border", minimapCallout.border)
        val expectedUnfocusedChatBorder = resolveWorldChatBarBorder(pack, resolved, inputFocused = false)
        assertNotNull(
            "High-contrast unfocused WorldChatBar must restore border",
            expectedUnfocusedChatBorder,
        )
        val highContrastChatBarSurface = resolveWorldChatBarSurfaceConfig(
            navChrome = pack.navChrome,
            look = resolved,
            inputFocused = false,
            glassEnabled = true,
            highContrast = true,
        )
        assertEquals(
            "High-contrast unfocused WorldChatBar surface config must restore border matching resolveWorldChatBarBorder",
            expectedUnfocusedChatBorder,
            highContrastChatBarSurface.border,
        )
        val lookOnlyHighContrastChatBarSurface = resolveWorldChatBarSurfaceConfig(
            navChrome = pack.navChrome,
            look = resolved,
            inputFocused = false,
            glassEnabled = true,
            highContrast = false,
        )
        assertEquals(
            "High-contrast unfocused WorldChatBar surface config must also restore border when only look.highContrast is true",
            expectedUnfocusedChatBorder,
            lookOnlyHighContrastChatBarSurface.border,
        )
        val highContrastToastBorder = resolveNearbyChatToastBorder(pack, resolved, borderAlpha = 0.55f)
        assertNotNull(
            "High-contrast M3_EXPRESSIVE NearbyChatOverlayStrip toast pills must restore border",
            highContrastToastBorder,
        )
        val highContrastPortraitNavDivider = resolveM3ExpressivePortraitNavTopDividerThickness(resolved, pack.borderWidth)
        assertNotNull(
            "High-contrast M3_EXPRESSIVE portrait NavigationBar must render top divider",
            highContrastPortraitNavDivider,
        )
        assertTrue(
            "High-contrast M3_EXPRESSIVE portrait NavigationBar top divider must have positive thickness",
            checkNotNull(highContrastPortraitNavDivider) > 0.dp,
        )

        val standardCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val standardExtra = buildLinkpointExtraColors(palette, pack, highContrast = false)
        val standardResolved = LookResolver.resolve(pack, standardCs, standardExtra, highContrast = false)
        assertNull(
            "Standard M3_EXPRESSIVE unfocused WorldChatBar surface config must stay borderless",
            resolveWorldChatBarSurfaceConfig(
                navChrome = pack.navChrome,
                look = standardResolved,
                inputFocused = false,
                glassEnabled = true,
                highContrast = false,
            ).border,
        )
        assertNotNull(
            "Unfocused WorldChatBar surface config must restore border when highContrast flag is passed directly",
            resolveWorldChatBarSurfaceConfig(
                navChrome = pack.navChrome,
                look = standardResolved,
                inputFocused = false,
                glassEnabled = true,
                highContrast = true,
            ).border,
        )
        assertNull(
            "Standard M3_EXPRESSIVE NearbyChatOverlayStrip toast pills must stay borderless",
            resolveNearbyChatToastBorder(pack, standardResolved, borderAlpha = 0.55f),
        )
        assertNull(
            "Standard M3_EXPRESSIVE portrait NavigationBar must omit top divider",
            resolveM3ExpressivePortraitNavTopDividerThickness(standardResolved, pack.borderWidth),
        )
        for (customFramedPack in LayoutPacks.ALL.filter {
            it.navChrome == NavChrome.STARGATE_COMMAND || it.navChrome == NavChrome.LEFT_RAIL
        }) {
            val hcCustomCs = buildLinkpointColorScheme(palette, customFramedPack, highContrast = true)
            val hcCustomExtra = buildLinkpointExtraColors(palette, customFramedPack, highContrast = true)
            val hcCustomLook = LookResolver.resolve(customFramedPack, hcCustomCs, hcCustomExtra, highContrast = true)
            assertNull(
                "High-contrast ${customFramedPack.navChrome} toast pills must keep null border (drawn by custom frame modifier)",
                resolveNearbyChatToastBorder(customFramedPack, hcCustomLook, borderAlpha = 0.55f),
            )
        }
        assertNotNull(
            "High-contrast radial pie button must restore border",
            resolveRadialPieButtonBorder(resolved, cs.outlineVariant),
        )
        val notificationStyle = resolveNotificationCardSurfaceStyle(
            look = resolved,
            colorScheme = cs,
            isActive = true,
            isUnread = true,
            isCautionCard = false,
            alertSeverity = NotificationAlertSeverity.INFO,
        )
        assertNotNull("High-contrast notification card must restore border", notificationStyle.border)
        val iconButtonColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = cs.onSurface,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
        )
        val iconStyle = resolveThemedIconButtonContainerStyle(
            look = resolved,
            enabled = true,
            activeContainer = true,
            baseColors = iconButtonColors,
            defaultColors = iconButtonColors,
            hasCustomColors = false,
            secondaryContainer = cs.secondaryContainer,
            onSecondaryContainer = cs.onSecondaryContainer,
            primary = cs.primary,
        )
        assertNotNull("High-contrast active tonal icon button must restore borderColor", iconStyle.borderColor)
        assertNotNull("High-contrast autopilot strip must restore border", resolveAutopilotStripBorder(resolved, cs))
        assertNotNull(
            "High-contrast Phototools video timer must restore border",
            resolvePhototoolsVideoTimerBorder(resolved, cs.outlineVariant),
        )
        assertNotNull(
            "High-contrast Phototools DoF status row must restore border",
            resolvePhototoolsDofStatusRowBorder(resolved, cs.outlineVariant),
        )
        assertNotNull(
            "High-contrast WorldAction tile must restore border",
            resolveWorldActionTileBorder(resolved, cs.primary),
        )
    }

    @Test
    fun m3ExpressiveSelectedNavLabelEnforces7To1ContrastInHighContrastMode() {
        val pack = LayoutPacks.M3_EXPRESSIVE
        for (paletteKey in listOf("material_design_dark", "material_design")) {
            val palette = Palettes.byKey(paletteKey)
            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val railLabel = resolveM3ExpressiveSelectedNavLabelColor(
                hcCs.onSurface,
                hcCs.surfaceContainer,
                highContrast = true,
            )
            val compressedLabel = resolveM3ExpressiveSelectedNavLabelColor(
                hcCs.onPrimaryContainer,
                hcCs.primaryContainer,
                highContrast = true,
            )
            val barLabel = resolveM3ExpressiveSelectedNavLabelColor(
                hcCs.onSurface,
                hcCs.surfaceContainerHigh,
                highContrast = true,
            )
            assertTrue(
                "$paletteKey high-contrast rail label must meet >= 7.0:1",
                ColorContrast.contrastRatio(railLabel, hcCs.surfaceContainer) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertTrue(
                "$paletteKey high-contrast compressed rail label must meet >= 7.0:1",
                ColorContrast.contrastRatio(compressedLabel, hcCs.primaryContainer) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertTrue(
                "$paletteKey high-contrast bar label must meet >= 7.0:1",
                ColorContrast.contrastRatio(barLabel, hcCs.surfaceContainerHigh) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
        }

        // Synthetic mid-contrast pair (~5.0:1) stays >= 4.5:1 in standard mode and is raised to >= 7.0:1 in high contrast.
        val syntheticBg = Color(0xFF1F1F1F)
        val syntheticFg = Color(0xFF909090)
        val standardResolved = resolveM3ExpressiveSelectedNavLabelColor(syntheticFg, syntheticBg, highContrast = false)
        val highContrastResolved = resolveM3ExpressiveSelectedNavLabelColor(syntheticFg, syntheticBg, highContrast = true)
        assertTrue(
            "Standard selected nav label must meet >= 4.5:1",
            ColorContrast.contrastRatio(standardResolved, syntheticBg) >= ColorContrast.WCAG_AA_TEXT,
        )
        assertTrue(
            "High-contrast selected nav label must meet >= 7.0:1",
            ColorContrast.contrastRatio(highContrastResolved, syntheticBg) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )
    }

    @Test
    fun tonalChipInactiveContainerUsesSurfaceContainerHighestWithSeparationContrastAndDisabledDimming() {
        for (highContrast in listOf(false, true)) {
            val textFloor = if (highContrast) {
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT
            } else {
                ColorContrast.WCAG_AA_TEXT
            }
            val chromeFloor = if (highContrast) {
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME
            } else {
                ColorContrast.WCAG_AA_CHROME
            }
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack)
                    val resolved = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    when (pack.look.card) {
                        CardStyle.TONAL -> {
                            assertEquals(
                                "$tag tonal chipInactiveContainer must use surfaceContainerHighest",
                                cs.surfaceContainerHighest,
                                resolved.chipInactiveContainer,
                            )
                            val hasDistinctTonalStep = cs.surfaceContainerHighest != cs.surfaceContainerHigh
                            if (palette == Palettes.ALL.first() || palette.key == "material_design" || palette.key == "material_design_dark") {
                                assertTrue(
                                    "$tag default/Material palette must have distinct surfaceContainerHighest vs surfaceContainerHigh",
                                    hasDistinctTonalStep,
                                )
                            }
                            if (hasDistinctTonalStep) {
                                assertNotEquals(
                                    "$tag tonal chipInactiveContainer must differ from cardSurface",
                                    resolved.cardSurface,
                                    resolved.chipInactiveContainer,
                                )
                                assertNotEquals(
                                    "$tag tonal chipInactiveContainer must differ from opaque panelSurface",
                                    resolved.panelSurface.copy(alpha = 1f),
                                    resolved.chipInactiveContainer,
                                )
                            }
                            assertTrue(
                                "$tag tonal chipInactiveContent must meet text contrast >= $textFloor",
                                ColorContrast.contrastRatio(resolved.chipInactiveContent, resolved.chipInactiveContainer) >= textFloor,
                            )
                            assertTrue(
                                "$tag tonal chipBorderColor must meet chrome contrast >= $chromeFloor",
                                ColorContrast.contrastRatio(resolved.chipBorderColor, resolved.chipInactiveContainer) >= chromeFloor,
                            )

                            val stateTokens = ThemedControlStateTokens.resolve(
                                look = resolved,
                                colorScheme = cs,
                                highContrast = highContrast,
                            )
                            if (hasDistinctTonalStep) {
                                assertNotEquals(
                                    "$tag tonal chipDisabledContainerColor must dim away from chipInactiveContainer",
                                    resolved.chipInactiveContainer,
                                    stateTokens.chipDisabledContainerColor,
                                )
                            }

                            val (hudFg, hudBaseBg) = hudChipColors(
                                active = false,
                                accent = cs.primary,
                                navChrome = pack.navChrome,
                                colorScheme = cs,
                                extra = extra,
                                highContrast = highContrast,
                            )
                            val hudBg = hudChipSolidBackgroundColor(
                                isActive = false,
                                activeBaseBg = hudBaseBg,
                                resolvedLook = resolved,
                                colorScheme = cs,
                            )
                            assertTrue(
                                "$tag tonal HUD chip inactive fg must meet text contrast >= $textFloor against opaque chipInactiveContainer",
                                ColorContrast.contrastRatio(hudFg, hudBg.copy(alpha = 1f)) >= textFloor,
                            )
                        }

                        CardStyle.CAP -> {
                            assertEquals(
                                "$tag CAP chipInactiveContainer must remain surfaceContainerHigh",
                                cs.surfaceContainerHigh,
                                resolved.chipInactiveContainer,
                            )
                        }

                        CardStyle.BOX -> {
                            val expected = if (!pack.uppercaseHeaders) cs.surfaceContainerHigh else cs.background
                            assertEquals("$tag BOX chipInactiveContainer", expected, resolved.chipInactiveContainer)
                        }

                        CardStyle.CRT -> {
                            assertEquals(
                                "$tag CRT chipInactiveContainer must remain background",
                                cs.background,
                                resolved.chipInactiveContainer,
                            )
                        }

                        else -> {
                            assertEquals(
                                "$tag non-tonal chipInactiveContainer must remain surfaceContainerHigh",
                                cs.surfaceContainerHigh,
                                resolved.chipInactiveContainer,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun themedAccordionSectionUsesCardQuietRulesAndBadgeRolesAcrossAllPacks() {
        val fallbackShape = RoundedCornerShape(8.dp)
        val palette = Palettes.byKey("material_design")
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolved = LookResolver.resolve(pack, cs, extra, palette.effects, palette.desktopAdaptation)
            val headerShape = resolveThemedAccordionHeaderShape(resolved, fallbackShape)

            val (normalStyle, normalPolicy) = resolveThemedSurfacePolicy(
                look = resolved,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                shape = headerShape,
                containerColor = cs.surfaceContainerHigh,
                borderColor = cs.outlineVariant,
            )
            val normalRule = resolveThemedSurfaceRuleStyle(
                look = resolved,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = null,
                borderColor = cs.outlineVariant,
                containerColor = normalStyle.containerColor,
                colorScheme = cs,
            )
            val dangerContainer = cs.subtleContainerTint(ContainerTone.ERROR)
            val (dangerStyle, dangerPolicy) = resolveThemedSurfacePolicy(
                look = resolved,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                shape = headerShape,
                containerColor = dangerContainer,
                borderColor = cs.error,
            )
            val dangerRule = resolveThemedSurfaceRuleStyle(
                look = resolved,
                role = ThemedSurfaceRole.CARD,
                useDefaultBorder = true,
                border = null,
                borderColor = cs.error,
                containerColor = dangerStyle.containerColor,
                colorScheme = cs,
            )

            // Count pills and active badges use ThemedSurfaceRole.BADGE across every pack.
            val (normalBadgeStyle, _) = resolveThemedSurfacePolicy(
                look = resolved,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.BADGE,
                shape = RoundedCornerShape(4.dp),
                containerColor = cs.surfaceContainerHighest,
            )
            val normalBadgeRule = resolveThemedSurfaceRuleStyle(
                look = resolved,
                role = ThemedSurfaceRole.BADGE,
                useDefaultBorder = true,
                border = null,
                borderColor = null,
                containerColor = normalBadgeStyle.containerColor,
                colorScheme = cs,
            )
            val (dangerBadgeStyle, _) = resolveThemedSurfacePolicy(
                look = resolved,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.BADGE,
                shape = RoundedCornerShape(4.dp),
                containerColor = cs.errorContainer,
            )
            val dangerBadgeRule = resolveThemedSurfaceRuleStyle(
                look = resolved,
                role = ThemedSurfaceRole.BADGE,
                useDefaultBorder = true,
                border = null,
                borderColor = null,
                containerColor = dangerBadgeStyle.containerColor,
                colorScheme = cs,
            )
            assertEquals(
                "${pack.key} non-danger accordion count pill must preserve surfaceContainerHighest fill",
                cs.surfaceContainerHighest,
                normalBadgeStyle.containerColor,
            )
            assertEquals(
                "${pack.key} danger accordion count pill must preserve errorContainer fill",
                cs.errorContainer,
                dangerBadgeStyle.containerColor,
            )
            assertEquals("${pack.key} non-danger badge must omit bottom rule", 0.dp, normalBadgeRule.bottomRuleWidth)
            assertEquals("${pack.key} danger badge must omit bottom rule", 0.dp, dangerBadgeRule.bottomRuleWidth)

            when (pack.look.card) {
                CardStyle.QUIET, CardStyle.RULE -> {
                    assertNull("${pack.key} quiet/rule accordion shape must delegate to look.cardShape", headerShape)
                    assertEquals("${pack.key} accordion header must resolve to RectangleShape", RectangleShape, normalStyle.shape)
                    assertEquals("${pack.key} danger accordion header must resolve to RectangleShape", RectangleShape, dangerStyle.shape)
                    assertNull("${pack.key} accordion header must suppress 4-sided border", normalPolicy.surfaceBorder)
                    assertNull("${pack.key} danger accordion header must suppress 4-sided border", dangerPolicy.surfaceBorder)
                    assertTrue(
                        "${pack.key} quiet/rule accordion header must route to hairline rule",
                        normalRule.topRuleWidth > 0.dp || normalRule.bottomRuleWidth > 0.dp,
                    )
                    assertTrue(
                        "${pack.key} quiet/rule danger accordion header must route to hairline rule",
                        dangerRule.topRuleWidth > 0.dp || dangerRule.bottomRuleWidth > 0.dp,
                    )
                    assertTrue(
                        "${pack.key} normal accordion hairline rule must meet WCAG AA chrome contrast",
                        ColorContrast.contrastRatio(normalRule.ruleColor, resolved.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    if (pack == LayoutPacks.PRESS) {
                        assertEquals("PRESS non-danger accordion header must normalize to transparent", Color.Transparent, normalStyle.containerColor)
                        assertEquals("PRESS danger accordion header must keep error tint", dangerContainer, dangerStyle.containerColor)
                        assertEquals("PRESS accordion bottom rule must be 1.dp", 1.dp, normalRule.bottomRuleWidth)
                        assertEquals("PRESS danger accordion bottom rule must be 1.dp", 1.dp, dangerRule.bottomRuleWidth)
                        assertNotEquals("PRESS danger rule color must differ from normal rule color", normalRule.ruleColor, dangerRule.ruleColor)
                        assertEquals("PRESS cardStackSpacing must be 0.dp", 0.dp, resolved.cardStackSpacing)
                    }
                }

                CardStyle.TONAL -> {
                    assertEquals("${pack.key} tonal accordion must preserve fallback shape", fallbackShape, headerShape)
                    assertNull("${pack.key} tonal accordion header must be borderless", normalPolicy.surfaceBorder)
                    assertNull("${pack.key} tonal danger accordion header must be borderless", dangerPolicy.surfaceBorder)
                    assertEquals("${pack.key} tonal accordion must have 0.dp bottom rule", 0.dp, normalRule.bottomRuleWidth)
                    assertEquals("${pack.key} tonal cardStackSpacing must match listSpacing", resolved.densityTokens.listSpacing, resolved.cardStackSpacing)
                }

                else -> {
                    assertEquals("${pack.key} accordion must preserve fallback shape", fallbackShape, headerShape)
                    assertEquals("${pack.key} cardStackSpacing must match listSpacing", resolved.densityTokens.listSpacing, resolved.cardStackSpacing)
                    val expectsSuppressed = pack.look.card == CardStyle.FLAT ||
                        (LookResolver.isSharpBevel(resolved) && resolved.surfaceTreatment == SurfaceTreatment.BEVEL)
                    if (!expectsSuppressed) {
                        assertNotNull("${pack.key} boxed accordion header must preserve 4-sided border", normalPolicy.surfaceBorder)
                        assertNotNull("${pack.key} boxed danger accordion header must preserve 4-sided border", dangerPolicy.surfaceBorder)
                    }
                }
            }
        }
    }

    @Test
    fun tonalAccordionHeaderStepsToSurfaceContainerHighestAndSeparatesCountBadgeAcrossPalettes() {
        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack)
                    val resolved = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    val headerBg = resolveThemedAccordionHeaderContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        isDanger = false,
                    )
                    val countBadge = resolveThemedAccordionCountBadgeColors(
                        look = resolved,
                        colorScheme = cs,
                        isDanger = false,
                    )
                    val (_, headerPolicy) = resolveThemedSurfacePolicy(
                        look = resolved,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = ThemedSurfaceRole.CARD,
                        shape = resolveThemedAccordionHeaderShape(resolved, resolved.tileShape),
                        containerColor = headerBg,
                        borderColor = cs.outlineVariant,
                    )
                    val headerBorder = headerPolicy.surfaceBorder

                    if (pack.look.card == CardStyle.TONAL) {
                        assertEquals(
                            "$tag tonal non-danger accordion header must use surfaceContainerHighest",
                            cs.surfaceContainerHighest,
                            headerBg,
                        )
                        if (cs.surfaceContainerHighest != cs.surfaceContainerHigh) {
                            assertNotEquals(
                                "$tag tonal accordion header must differ from cardSurface",
                                resolved.cardSurface,
                                headerBg,
                            )
                            assertNotEquals(
                                "$tag tonal accordion header must differ from opaque panelSurface",
                                resolved.panelSurface.copy(alpha = 1f),
                                headerBg,
                            )
                        }
                        assertNotEquals(
                            "$tag tonal accordion count badge container must differ from headerBg",
                            headerBg,
                            countBadge.containerColor,
                        )
                        assertEquals(
                            "$tag tonal accordion count badge container must use secondaryContainer",
                            cs.secondaryContainer,
                            countBadge.containerColor,
                        )
                        assertEquals(
                            "$tag tonal accordion count badge text must use onSecondaryContainer",
                            cs.onSecondaryContainer,
                            countBadge.contentColor,
                        )
                        if (resolved.cardBorder == null) {
                            assertNull("$tag borderless tonal accordion header must omit border", headerBorder)
                        } else {
                            assertNotNull("$tag high-contrast tonal accordion header must keep border", headerBorder)
                        }
                    } else {
                        assertEquals(
                            "$tag non-tonal non-danger accordion header must remain surfaceContainerHigh",
                            cs.surfaceContainerHigh,
                            headerBg,
                        )
                        assertEquals(
                            "$tag non-tonal non-danger accordion count badge must remain surfaceContainerHighest",
                            cs.surfaceContainerHighest,
                            countBadge.containerColor,
                        )
                    }

                    val dangerHeaderBg = resolveThemedAccordionHeaderContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        isDanger = true,
                    )
                    val dangerCountBadge = resolveThemedAccordionCountBadgeColors(
                        look = resolved,
                        colorScheme = cs,
                        isDanger = true,
                    )
                    assertEquals(
                        "$tag danger accordion header must preserve subtle or wireframe error tint",
                        cs.subtleContainerTint(
                            ContainerTone.ERROR,
                            highContrast = highContrast,
                            brutalist = resolved.usesWireframeChromePolicy,
                        ),
                        dangerHeaderBg,
                    )
                    assertEquals(
                        "$tag danger accordion count badge must preserve errorContainer",
                        cs.errorContainer,
                        dangerCountBadge.containerColor,
                    )
                    assertEquals(
                        "$tag danger accordion count badge text must preserve onErrorContainer",
                        cs.onErrorContainer,
                        dangerCountBadge.contentColor,
                    )
                }
            }
        }
    }

    @Test
    fun tonalCardsStepInwardInsideHighHostsAndStayDistinctFromHostAndControls() {
        val typography = Typography()
        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack)
                    val resolved = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    val baseContainer = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.BASE,
                    )
                    val lowContainer = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.LOW,
                    )
                    val highParentContainer = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val standardParentContainer = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )

                    assertEquals("$tag BASE canvas card must remain look.cardSurface", resolved.cardSurface, baseContainer)
                    assertEquals("$tag LOW parent card must remain look.cardSurface", resolved.cardSurface, lowContainer)

                    val (highStyle, highPolicy) = resolveThemedSurfacePolicy(
                        look = resolved,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = ThemedSurfaceRole.CARD,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val highCardPolicy = resolveThemedCardSurfacePolicy(
                        look = resolved,
                        colorScheme = cs,
                        glassEnabled = false,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val (nestedStyle, nestedPolicy) = resolveThemedSurfacePolicy(
                        look = resolved,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = ThemedSurfaceRole.CARD,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )

                    if (pack.look.card == CardStyle.TONAL && !highContrast) {
                        assertEquals("$tag tonal BASE card must be surfaceContainerHigh", cs.surfaceContainerHigh, baseContainer)
                        assertEquals("$tag tonal HIGH-parent card must step to surfaceContainer", cs.surfaceContainer, highParentContainer)
                        assertEquals("$tag tonal HIGH-parent surface style must step to surfaceContainer", cs.surfaceContainer, highStyle.containerColor)
                        assertEquals("$tag tonal HIGH-parent card policy must step to surfaceContainer", cs.surfaceContainer, highCardPolicy.surfaceColor)
                        assertNull("$tag tonal HIGH-parent card must stay borderless", highPolicy.surfaceBorder)
                        assertNull("$tag tonal HIGH-parent card policy must stay borderless", highCardPolicy.surfaceBorder)
                        assertEquals("$tag tonal HIGH-parent card tonalElevation must stay 0.dp", 0.dp, highCardPolicy.tonalElevation)

                        assertEquals("$tag tonal STANDARD-parent card must step to surfaceContainerLow", cs.surfaceContainerLow, standardParentContainer)
                        assertEquals("$tag tonal STANDARD-parent surface style must step to surfaceContainerLow", cs.surfaceContainerLow, nestedStyle.containerColor)
                        assertNull("$tag tonal STANDARD-parent card must stay borderless", nestedPolicy.surfaceBorder)

                        val modalTokens = modalChromeTokens(
                            pack = pack,
                            accentColor = cs.primary,
                            colorScheme = cs,
                            typography = typography,
                            extra = extra,
                            resolvedLook = resolved,
                        )
                        val activeFloater = resolved.resolveFloaterChrome(isActive = true, isShaded = false)
                        val accordionHeaderBg = resolveThemedAccordionHeaderContainerColor(
                            look = resolved,
                            colorScheme = cs,
                            isDanger = false,
                        )

                        if (cs.surfaceContainer != cs.surfaceContainerHigh) {
                            assertNotEquals("$tag stepped card must differ from modal host", modalTokens.opaqueSurfaceRef, highParentContainer)
                            assertNotEquals("$tag stepped card must differ from panel host", resolved.panelSurface.copy(alpha = 1f), highParentContainer)
                            assertNotEquals("$tag stepped card must differ from floater host", activeFloater.windowSurface, highParentContainer)
                        }
                        if (cs.surfaceContainer != cs.surfaceContainerHighest) {
                            assertNotEquals("$tag stepped card must differ from inactive chips", resolved.chipInactiveContainer, highParentContainer)
                            assertNotEquals("$tag stepped card must differ from text inputs", resolved.inputContainer, highParentContainer)
                            assertNotEquals("$tag stepped card must differ from accordion headers", accordionHeaderBg, highParentContainer)
                        }
                        if (cs.surfaceContainerLow != cs.surfaceContainer) {
                            assertNotEquals("$tag nested card-in-card must differ from parent card", highParentContainer, standardParentContainer)
                        }

                        assertEquals(
                            "$tag BASE card child tier must be HIGH",
                            TonalSurfaceTier.HIGH,
                            resolveThemedSurfaceChildTonalTier(resolved, cs, ThemedSurfaceRole.CARD, null, baseContainer, TonalSurfaceTier.BASE),
                        )
                        assertEquals(
                            "$tag HIGH-parent card child tier must be STANDARD",
                            TonalSurfaceTier.STANDARD,
                            resolveThemedSurfaceChildTonalTier(resolved, cs, ThemedSurfaceRole.CARD, null, highParentContainer, TonalSurfaceTier.HIGH),
                        )
                        assertEquals(
                            "$tag STANDARD-parent card child tier must be LOW",
                            TonalSurfaceTier.LOW,
                            resolveThemedSurfaceChildTonalTier(resolved, cs, ThemedSurfaceRole.CARD, null, standardParentContainer, TonalSurfaceTier.STANDARD),
                        )

                        val steppedRatio = ColorContrast.contrastRatio(highStyle.contentColor, highStyle.containerColor)
                        assertTrue(
                            "$tag stepped surfaceContainer content contrast ${"%.2f".format(steppedRatio)} must meet textFloor ${resolved.textFloor}",
                            steppedRatio >= resolved.textFloor - 0.01,
                        )
                        val nestedRatio = ColorContrast.contrastRatio(nestedStyle.contentColor, nestedStyle.containerColor)
                        assertTrue(
                            "$tag nested surfaceContainerLow content contrast ${"%.2f".format(nestedRatio)} must meet textFloor ${resolved.textFloor}",
                            nestedRatio >= resolved.textFloor - 0.01,
                        )
                    } else {
                        assertEquals("$tag non-tonal or HC HIGH-parent card must keep look.cardSurface", resolved.cardSurface, highParentContainer)
                        assertEquals("$tag non-tonal or HC STANDARD-parent card must keep look.cardSurface", resolved.cardSurface, standardParentContainer)
                    }
                }
            }
        }
    }

    @Test
    fun tonalParentTierPreservesExplicitSemanticContainersAndNonCardRoles() {
        val tonalPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.TONAL }
        assertTrue("Expected at least one CardStyle.TONAL pack", tonalPacks.isNotEmpty())
        val palette = Palettes.ALL.first()
        for (pack in tonalPacks) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val semanticColors = listOf(
                "errorContainer" to cs.errorContainer,
                "primaryContainer" to cs.primaryContainer,
                "secondaryContainer" to cs.secondaryContainer,
                "tertiaryContainer" to cs.tertiaryContainer,
            )
            for ((name, semanticColor) in semanticColors) {
                for (tier in listOf(TonalSurfaceTier.HIGH, TonalSurfaceTier.STANDARD)) {
                    val actual = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = semanticColor,
                        parentTonalTier = tier,
                    )
                    assertEquals(
                        "${pack.key}/$name/$tier must preserve explicit semantic containerColor",
                        semanticColor,
                        actual,
                    )
                }
            }

            val nonCardRoles = listOf(
                ThemedSurfaceRole.TILE to resolved.tileSurface,
                ThemedSurfaceRole.BADGE to resolved.sectionSurface,
                ThemedSurfaceRole.PANEL to resolved.panelSurface,
                ThemedSurfaceRole.VIEWPORT_OVERLAY to resolved.viewportOverlaySurface,
            )
            for ((role, expected) in nonCardRoles) {
                val actual = resolveThemedSurfaceContainerColor(
                    look = resolved,
                    colorScheme = cs,
                    role = role,
                    containerColor = null,
                    parentTonalTier = TonalSurfaceTier.HIGH,
                )
                assertEquals(
                    "${pack.key}/$role must not step under parentTonalTier=HIGH",
                    expected,
                    actual,
                )
            }
        }
    }

    @Test
    fun tonalModalPanelAndFloaterHostsResolveToHighTonalSurfaceTier() {
        val typography = Typography()
        val tonalPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.TONAL }
        for (palette in Palettes.ALL) {
            for (pack in tonalPacks) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, cs, extra, highContrast = false)
                val tag = "${palette.key}/${pack.key}"

                val modalTokens = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )
                val activeFloater = resolved.resolveFloaterChrome(isActive = true, isShaded = false)

                assertEquals(
                    "$tag modal host must resolve to TonalSurfaceTier.HIGH",
                    TonalSurfaceTier.HIGH,
                    resolveTonalSurfaceTier(modalTokens.opaqueSurfaceRef, cs),
                )
                assertEquals(
                    "$tag tool panel host must resolve to TonalSurfaceTier.HIGH",
                    TonalSurfaceTier.HIGH,
                    resolveTonalSurfaceTier(resolved.panelSurface, cs),
                )
                assertEquals(
                    "$tag floater window host must resolve to TonalSurfaceTier.HIGH",
                    TonalSurfaceTier.HIGH,
                    resolveTonalSurfaceTier(activeFloater.windowSurface, cs),
                )
            }
        }
    }

    @Test
    fun tonalSettingsAccentBadgeSuppressesNormalContrastBorderAndPreservesHighContrastBorderAcrossAllPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        assertEquals(CardStyle.TONAL, m3Pack.look.card)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, m3Pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = m3Pack,
                    scheme = cs,
                    highContrast = highContrast,
                )
                val look = LookResolver.resolve(m3Pack, cs, extra, highContrast = highContrast)
                val expectedTextFloor = ColorContrast.textFloor(highContrast)
                val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
                val badgeAccents = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "info" to extra.info,
                )

                for ((accentName, accent) in badgeAccents) {
                    val tag = "${palette.key}[m3_expressive,hc=$highContrast,$accentName]"
                    val badge = resolveSettingsAccentBadgeColors(
                        layout = m3Pack,
                        colorScheme = cs,
                        look = look,
                        accent = accent,
                    )
                    val surfaceStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = badge.containerColor,
                        contentColor = badge.contentColor,
                        border = badge.border,
                        useDefaultBorder = false,
                    )

                    val textRatio = ColorContrast.contrastRatio(badge.contentColor, badge.containerColor)
                    if (textRatio < expectedTextFloor) {
                        failures += "$tag text=${"%.2f".format(textRatio)} < ${"%.2f".format(expectedTextFloor)}"
                    }

                    if (!highContrast) {
                        assertNull("$tag must suppress border in normal contrast", badge.border)
                        assertNull("$tag ThemedSurface border must stay null in normal contrast", surfaceStyle.border)
                    } else {
                        val border = badge.border
                        assertNotNull("$tag must preserve border in high contrast", border)
                        assertEquals("$tag high-contrast border width must be 2.dp", 2.dp, border!!.width)
                        val borderColor = (border.brush as SolidColor).value
                        val borderRatio = ColorContrast.contrastRatio(borderColor, badge.containerColor)
                        if (borderRatio < expectedChromeFloor) {
                            failures += "$tag border=${"%.2f".format(borderRatio)} < ${"%.2f".format(expectedChromeFloor)}"
                        }
                        assertNotNull("$tag ThemedSurface border must remain non-null in high contrast", surfaceStyle.border)
                    }
                }
            }
        }

        assertTrue(
            "Tonal SettingsAccentBadge contract failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun tonalTilesStepInStandardCardsAndSameTierNeutralFillsNormalizeAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack)
                    val resolved = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    val tileInStandard = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )
                    val tileInHigh = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val explicitCardInHigh = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerHigh,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val explicitTileInHigh = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainerHigh,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val poseStandInactiveTile = resolveThemedSurfaceContainerColor(
                        look = resolved,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainer,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )

                    assertEquals("$tag TILE under HIGH must stay look.tileSurface", resolved.tileSurface, tileInHigh)

                    if (pack.look.card == CardStyle.TONAL && !highContrast) {
                        val semanticTokens = setOf(
                            cs.primaryContainer.copy(alpha = 1f),
                            cs.secondaryContainer.copy(alpha = 1f),
                            cs.tertiaryContainer.copy(alpha = 1f),
                            cs.errorContainer.copy(alpha = 1f),
                        )
                        val highIsSemantic = cs.surfaceContainerHigh.copy(alpha = 1f) in semanticTokens
                        val stdIsSemantic = cs.surfaceContainer.copy(alpha = 1f) in semanticTokens

                        assertEquals("$tag TILE under STANDARD must step to surfaceContainerLow", cs.surfaceContainerLow, tileInStandard)
                        if (highIsSemantic) {
                            assertEquals("$tag semantic-aliased surfaceContainerHigh CARD must stay unchanged", cs.surfaceContainerHigh, explicitCardInHigh)
                            assertEquals("$tag semantic-aliased surfaceContainerHigh TILE must stay unchanged", cs.surfaceContainerHigh, explicitTileInHigh)
                        } else {
                            assertEquals("$tag explicit surfaceContainerHigh CARD in HIGH must normalize to surfaceContainer", cs.surfaceContainer, explicitCardInHigh)
                            assertEquals("$tag explicit surfaceContainerHigh TILE in HIGH must normalize to surfaceContainer", cs.surfaceContainer, explicitTileInHigh)
                            if (cs.surfaceContainer != cs.surfaceContainerHigh) {
                                assertNotEquals("$tag normalized CARD must differ from HIGH host", cs.surfaceContainerHigh, explicitCardInHigh)
                                assertNotEquals("$tag normalized TILE must differ from HIGH host", cs.surfaceContainerHigh, explicitTileInHigh)
                            }
                            assertEquals(
                                "$tag normalized HIGH-parent CARD must propagate STANDARD tier",
                                TonalSurfaceTier.STANDARD,
                                resolveThemedSurfaceChildTonalTier(
                                    look = resolved,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = cs.surfaceContainerHigh,
                                    resolvedContainerColor = explicitCardInHigh,
                                    parentTonalTier = TonalSurfaceTier.HIGH,
                                ),
                            )
                        }
                        if (stdIsSemantic) {
                            assertEquals("$tag semantic-aliased surfaceContainer TILE must stay unchanged", cs.surfaceContainer, poseStandInactiveTile)
                        } else {
                            assertEquals("$tag PoseStand inactive TILE in STANDARD must normalize to surfaceContainerLow", cs.surfaceContainerLow, poseStandInactiveTile)
                            if (cs.surfaceContainerLow != cs.surfaceContainer) {
                                assertNotEquals("$tag PoseStand inactive TILE must differ from STANDARD card parent", cs.surfaceContainer, poseStandInactiveTile)
                            }
                            assertEquals(
                                "$tag normalized STANDARD-parent TILE must propagate LOW tier",
                                TonalSurfaceTier.LOW,
                                resolveThemedSurfaceChildTonalTier(
                                    look = resolved,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = cs.surfaceContainer,
                                    resolvedContainerColor = poseStandInactiveTile,
                                    parentTonalTier = TonalSurfaceTier.STANDARD,
                                ),
                            )
                        }
                        if (cs.surfaceContainerLow != cs.surfaceContainer) {
                            assertNotEquals("$tag stepped TILE must differ from STANDARD card parent", cs.surfaceContainer, tileInStandard)
                        }
                        assertEquals(
                            "$tag stepped STANDARD-parent TILE must propagate LOW tier",
                            TonalSurfaceTier.LOW,
                            resolveThemedSurfaceChildTonalTier(
                                look = resolved,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.TILE,
                                containerColor = null,
                                resolvedContainerColor = tileInStandard,
                                parentTonalTier = TonalSurfaceTier.STANDARD,
                            ),
                        )

                        // Opt-out and semantic preservation
                        assertEquals(
                            "$tag allowNeutralCardFillNormalization=false must keep surfaceContainerHigh",
                            cs.surfaceContainerHigh,
                            resolveThemedSurfaceContainerColor(
                                look = resolved,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.CARD,
                                containerColor = cs.surfaceContainerHigh,
                                allowNeutralCardFillNormalization = false,
                                parentTonalTier = TonalSurfaceTier.HIGH,
                            ),
                        )
                        assertEquals(
                            "$tag translucent active PoseStand tile must stay unchanged",
                            cs.primaryContainer.copy(alpha = 0.15f),
                            resolveThemedSurfaceContainerColor(
                                look = resolved,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.TILE,
                                containerColor = cs.primaryContainer.copy(alpha = 0.15f),
                                parentTonalTier = TonalSurfaceTier.STANDARD,
                            ),
                        )
                        assertEquals(
                            "$tag semantic primaryContainer TILE must stay unchanged",
                            cs.primaryContainer,
                            resolveThemedSurfaceContainerColor(
                                look = resolved,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.TILE,
                                containerColor = cs.primaryContainer,
                                parentTonalTier = TonalSurfaceTier.STANDARD,
                            ),
                        )
                    } else {
                        assertEquals("$tag non-tonal/HC TILE under STANDARD must keep look.tileSurface", resolved.tileSurface, tileInStandard)
                        if (pack.look.card != CardStyle.RULE && pack.look.card != CardStyle.QUIET) {
                            assertEquals("$tag non-tonal/HC explicit CARD in HIGH must stay surfaceContainerHigh", cs.surfaceContainerHigh, explicitCardInHigh)
                            assertEquals("$tag non-tonal/HC explicit TILE in STANDARD must stay surfaceContainer", cs.surfaceContainer, poseStandInactiveTile)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun themedBorderSpecAndStrokeSuppressSolidBordersOnTonalNormalContrastWithOptInAndHighContrastPreservation() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val stdScheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, pack)
            val stdLook = LookResolver.resolve(pack, stdScheme, stdExtra, highContrast = false)

            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)

            val solidStroke = BorderStroke(1.5.dp, stdScheme.outlineVariant)
            val hcSolidStroke = BorderStroke(1.5.dp, hcScheme.outlineVariant)
            val gradientStroke = BorderStroke(1.5.dp, Brush.linearGradient(listOf(stdScheme.primary, stdScheme.secondary)))

            val stdSpec = resolveThemedBorderSpec(stdLook, color = stdScheme.outlineVariant, width = 1.5.dp)
            val stdStroke = resolveThemedBorderStroke(stdLook, solidStroke)
            val stdGradient = resolveThemedBorderStroke(stdLook, gradientStroke)

            val expectSuppressed = stdLook.usesRetroBevelChrome() || pack.look.card == CardStyle.TONAL
            if (expectSuppressed) {
                assertEquals("${pack.key} normal-contrast spec width must be suppressed", 0.dp, stdSpec.width)
                assertNull("${pack.key} normal-contrast solid stroke must be suppressed", stdStroke)
            } else {
                assertEquals("${pack.key} non-tonal spec width must be preserved", 1.5.dp, stdSpec.width)
                assertNotNull("${pack.key} non-tonal solid stroke must be preserved", stdStroke)
            }
            assertNotNull("${pack.key} non-solid gradient brush must never be suppressed", stdGradient)

            if (pack.look.card == CardStyle.TONAL) {
                val optInSpec = resolveThemedBorderSpec(
                    look = stdLook,
                    color = stdScheme.outlineVariant,
                    width = 1.5.dp,
                    allowOnTonal = true,
                )
                val optInStroke = resolveThemedBorderStroke(
                    look = stdLook,
                    border = solidStroke,
                    allowOnTonal = true,
                )
                assertEquals("${pack.key} allowOnTonal=true must restore spec width", 1.5.dp, optInSpec.width)
                assertNotNull("${pack.key} allowOnTonal=true must restore solid stroke", optInStroke)
                assertEquals("${pack.key} allowOnTonal=true stroke width", 1.5.dp, optInStroke!!.width)

                val hcSpec = resolveThemedBorderSpec(hcLook, color = hcScheme.outlineVariant, width = 1.dp)
                val hcStroke = resolveThemedBorderStroke(hcLook, hcSolidStroke)
                assertTrue(
                    "${pack.key} high-contrast spec width must meet controlBorderWidth floor",
                    hcSpec.width >= hcLook.controlBorderWidth,
                )
                assertNotNull("${pack.key} high-contrast solid stroke must be preserved", hcStroke)
                assertTrue(
                    "${pack.key} high-contrast stroke width must meet controlBorderWidth floor",
                    hcStroke!!.width >= hcLook.controlBorderWidth,
                )
            }
        }
    }

    @Test
    fun headerSoundIdleContainerColorUsesSurfaceContainerHighForTonalNormalContrast() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val stdScheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, pack)
            val stdLook = LookResolver.resolve(pack, stdScheme, stdExtra, highContrast = false)

            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)

            val expectedStdIdle = if (pack.look.card == CardStyle.TONAL) {
                stdScheme.surfaceContainerHigh
            } else {
                stdScheme.surface
            }
            assertEquals(
                "${pack.key} IDLE sound container color",
                expectedStdIdle,
                resolveHeaderSoundContainerColor(HeaderSoundState.IDLE, stdLook, stdScheme),
            )
            assertEquals(
                "${pack.key} high-contrast IDLE sound container color",
                hcScheme.surface,
                resolveHeaderSoundContainerColor(HeaderSoundState.IDLE, hcLook, hcScheme),
            )
            assertEquals(
                "${pack.key} VOICE_LIVE sound container color",
                stdScheme.primaryContainer,
                resolveHeaderSoundContainerColor(HeaderSoundState.VOICE_LIVE, stdLook, stdScheme),
            )
            assertEquals(
                "${pack.key} MASTER_MUTED sound container color",
                stdScheme.errorContainer,
                resolveHeaderSoundContainerColor(HeaderSoundState.MASTER_MUTED, stdLook, stdScheme),
            )
        }
    }

    @Test
    fun accountRoleBadgeBulkThumbnailSplitCockpitTriggerAndVoicePttSuppressBordersOnNormalContrastTonalOnly() {
        val palette = Palettes.byKey("material_design")
        for (highContrast in listOf(false, true)) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val tag = "${pack.key}(hc=$highContrast)"
                val expectTonalSuppression = pack.look.card == CardStyle.TONAL && !highContrast

                // 1. AccountRoleBadgePill
                val badgeSpec = resolveAccountRoleBadgeBorderSpec(
                    look = look,
                    accentColor = cs.primary,
                )
                if (expectTonalSuppression || look.usesRetroBevelChrome()) {
                    assertEquals(
                        "$tag AccountRoleBadgePill must suppress border width",
                        0.dp,
                        badgeSpec.width,
                    )
                } else {
                    assertTrue(
                        "$tag AccountRoleBadgePill must preserve border width >= controlBorderWidth",
                        badgeSpec.width >= look.controlBorderWidth && badgeSpec.width > 0.dp,
                    )
                }

                // 2. BulkQueueItemThumbnail across all four status tones
                val thumbnailColors = listOf(
                    "default" to cs.outlineVariant,
                    "skipped" to cs.tertiary,
                    "failed" to cs.error,
                    "uploaded" to extra.ok,
                )
                for ((toneName, borderColor) in thumbnailColors) {
                    val thumbBorder = resolveBulkQueueItemThumbnailBorder(
                        look = look,
                        borderColor = borderColor,
                    )
                    val thumbSurface = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainerHigh,
                        border = thumbBorder,
                        useDefaultBorder = false,
                    )
                    if (expectTonalSuppression) {
                        assertNull("$tag BulkQueueItemThumbnail[$toneName] must suppress border", thumbBorder)
                        assertNull("$tag BulkQueueItemThumbnail[$toneName] surface border must be null", thumbSurface.border)
                    } else {
                        assertNotNull("$tag BulkQueueItemThumbnail[$toneName] must preserve border", thumbBorder)
                        assertTrue(
                            "$tag BulkQueueItemThumbnail[$toneName] border width must meet controlBorderWidth",
                            thumbBorder!!.width >= look.controlBorderWidth,
                        )
                        assertNotNull("$tag BulkQueueItemThumbnail[$toneName] surface border must be non-null", thumbSurface.border)
                    }
                }

                // 3. split_cockpit_tools_menu_trigger
                val triggerBorder = resolveSplitCockpitToolsTriggerBorder(
                    look = look,
                    borderColor = cs.onSurface,
                )
                val triggerSurface = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    containerColor = cs.surfaceContainerHigh,
                    border = triggerBorder,
                    useDefaultBorder = false,
                )
                if (expectTonalSuppression) {
                    assertNull("$tag split_cockpit_tools_menu_trigger must suppress border", triggerBorder)
                    assertNull("$tag split_cockpit_tools_menu_trigger surface border must be null", triggerSurface.border)
                } else {
                    assertNotNull("$tag split_cockpit_tools_menu_trigger must preserve border", triggerBorder)
                    assertTrue(
                        "$tag split_cockpit_tools_menu_trigger border width must meet controlBorderWidth",
                        triggerBorder!!.width >= look.controlBorderWidth,
                    )
                    assertNotNull("$tag split_cockpit_tools_menu_trigger surface border must be non-null", triggerSurface.border)
                }

                // 4. VoiceControlsSheet hold-to-talk button (idle vs active)
                val idlePttBorder = resolveVoicePttHoldButtonBorder(
                    look = look,
                    borderColor = cs.onPrimary,
                    pttActive = false,
                )
                assertNull("$tag idle PTT button must remain borderless", idlePttBorder)

                val activePttBorder = resolveVoicePttHoldButtonBorder(
                    look = look,
                    borderColor = cs.onPrimary,
                    pttActive = true,
                )
                val activePttSurface = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.primary,
                    contentColor = cs.onPrimary,
                    border = activePttBorder,
                    useDefaultBorder = false,
                )
                if (expectTonalSuppression) {
                    assertNull("$tag active PTT button must suppress border in normal-contrast tonal", activePttBorder)
                    assertNull("$tag active PTT ThemedSurface border must be null", activePttSurface.border)
                } else {
                    assertNotNull("$tag active PTT button must preserve border", activePttBorder)
                    assertTrue(
                        "$tag active PTT border width must meet emphasisBorderWidth",
                        activePttBorder!!.width >= look.emphasisBorderWidth(),
                    )
                    assertNotNull("$tag active PTT ThemedSurface border must be non-null", activePttSurface.border)
                }
            }
        }
    }

    @Test
    fun viewportOverlayAccentBorderIsBorderlessForTonalNormalContrastAndPreservesHighContrastExplicitOverridesAndNonTonalPacks() {
        val palette = Palettes.byKey("material_design")
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolved = LookResolver.resolve(pack, cs, extra, palette.effects, palette.desktopAdaptation)

            val primaryBorder = resolveViewportOverlayAccentBorder(resolved, cs.primary)
            val errorBorder = resolveViewportOverlayAccentBorder(resolved, cs.error)
            val hudWidthBorder = resolveViewportOverlayAccentBorder(
                look = resolved,
                color = cs.primary,
                width = resolved.hudOverlayBorderWidth,
            )

            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
            val hcResolved = LookResolver.resolve(
                pack,
                hcCs,
                hcExtra,
                palette.effects,
                palette.desktopAdaptation,
                highContrast = true,
            )
            val hcPrimaryBorder = resolveViewportOverlayAccentBorder(hcResolved, hcCs.primary)
            val hcErrorBorder = resolveViewportOverlayAccentBorder(hcResolved, hcCs.error)
            val hcHudWidthBorder = resolveViewportOverlayAccentBorder(
                look = hcResolved,
                color = hcCs.primary,
                width = hcResolved.hudOverlayBorderWidth,
            )

            if (pack.look.card == CardStyle.TONAL) {
                assertNull(
                    "${pack.key} normal-contrast tonal viewport overlay primary border must be null",
                    primaryBorder,
                )
                assertNull(
                    "${pack.key} normal-contrast tonal viewport overlay error border must be null",
                    errorBorder,
                )
                assertNull(
                    "${pack.key} normal-contrast tonal viewport overlay HUD-width border must be null",
                    hudWidthBorder,
                )

                val explicitBorder = resolved.borderStroke(cs.outlineVariant)
                val borderedTonalLook = resolved.copy(viewportOverlayBorder = explicitBorder)
                assertEquals(
                    "${pack.key} tonal pack with explicit viewportOverlayBorder must preserve primary border",
                    borderedTonalLook.borderStroke(color = cs.primary),
                    resolveViewportOverlayAccentBorder(borderedTonalLook, cs.primary),
                )
                assertEquals(
                    "${pack.key} tonal pack with explicit viewportOverlayBorder must preserve error border",
                    borderedTonalLook.borderStroke(color = cs.error),
                    resolveViewportOverlayAccentBorder(borderedTonalLook, cs.error),
                )
                assertEquals(
                    "${pack.key} tonal pack with explicit viewportOverlayBorder must preserve HUD-width border",
                    borderedTonalLook.borderStroke(color = cs.primary, width = borderedTonalLook.hudOverlayBorderWidth),
                    resolveViewportOverlayAccentBorder(
                        look = borderedTonalLook,
                        color = cs.primary,
                        width = borderedTonalLook.hudOverlayBorderWidth,
                    ),
                )
            } else {
                assertEquals(
                    "${pack.key} non-tonal viewport overlay primary border must match borderStroke",
                    resolved.borderStroke(color = cs.primary),
                    primaryBorder,
                )
                assertEquals(
                    "${pack.key} non-tonal viewport overlay error border must match borderStroke",
                    resolved.borderStroke(color = cs.error),
                    errorBorder,
                )
                assertEquals(
                    "${pack.key} non-tonal viewport overlay HUD-width border must match borderStroke",
                    resolved.borderStroke(color = cs.primary, width = resolved.hudOverlayBorderWidth),
                    hudWidthBorder,
                )
            }

            assertNotNull(
                "${pack.key} high-contrast viewport overlay primary border must be non-null",
                hcPrimaryBorder,
            )
            assertEquals(
                "${pack.key} high-contrast viewport overlay primary border must match borderStroke",
                hcResolved.borderStroke(color = hcCs.primary),
                hcPrimaryBorder,
            )
            assertEquals(
                "${pack.key} high-contrast viewport overlay error border must match borderStroke",
                hcResolved.borderStroke(color = hcCs.error),
                hcErrorBorder,
            )
            assertEquals(
                "${pack.key} high-contrast viewport overlay HUD-width border must match borderStroke",
                hcResolved.borderStroke(color = hcCs.primary, width = hcResolved.hudOverlayBorderWidth),
                hcHudWidthBorder,
            )
        }
    }
}

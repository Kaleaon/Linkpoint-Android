package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ChromeElevation
import app.linkpoint.viewer.ui.components.PanelDividerStyle
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.chromeElevationFor
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveDesktopInlineChatInputBorder
import app.linkpoint.viewer.ui.components.resolveDesktopMenuBarTriggerBorder
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveFloaterGeometryPopoverBorder
import app.linkpoint.viewer.ui.components.resolveLinkpointInlineTextFieldBorder
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveMasterAudioMuteButtonBorder
import app.linkpoint.viewer.ui.components.resolveParcelAudioControlBorder
import app.linkpoint.viewer.ui.components.resolveReaderTypographyToggleBorder
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarBorder
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarContainerBorder
import app.linkpoint.viewer.ui.components.resolveSliderNumericValueChipBorder
import app.linkpoint.viewer.ui.components.resolveSliderResetButtonBorder
import app.linkpoint.viewer.ui.components.resolveTeleportHistoryPanelBorder
import app.linkpoint.viewer.ui.components.resolveTeleportHistoryTriggerBorder
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedClickableSurfaceColors
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedDropdownSelectorBorder
import app.linkpoint.viewer.ui.components.resolveThemedIconButtonContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerColors
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.shouldSuppressSurfaceRoleBorder
import app.linkpoint.viewer.ui.components.shouldSuppressTonalSurfaceBorder
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.resolveAutopilotStripBorder
import app.linkpoint.viewer.ui.resolveAutopilotStripBorderColor
import app.linkpoint.viewer.ui.resolveCommandPaletteSearchBarBorder
import app.linkpoint.viewer.ui.resolveDesktopBarBorder
import app.linkpoint.viewer.ui.resolveDesktopCameraHudBorder
import app.linkpoint.viewer.ui.resolveLayoutPackTileBorder
import app.linkpoint.viewer.ui.resolveMaterialYouPaletteTileBorder
import app.linkpoint.viewer.ui.resolveNearbyChatToastBorder
import app.linkpoint.viewer.ui.resolvePaletteRowBorder
import app.linkpoint.viewer.ui.resolvePhototoolsDofStatusRowBorder
import app.linkpoint.viewer.ui.resolvePhototoolsVideoTimerBorder
import app.linkpoint.viewer.ui.resolvePresetGroupCardBorder
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import app.linkpoint.viewer.ui.resolveTextureConsoleControlBorder
import app.linkpoint.viewer.ui.resolveWorldActionTileBorder
import app.linkpoint.viewer.ui.resolveWorldChatBarBorder
import app.linkpoint.viewer.ui.resolveWorldChatBarSurfaceConfig
import app.linkpoint.viewer.ui.resolveWorldChatBarTonalElevation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED ||
                LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.GLOSS ||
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
            val shellChromeShadowElevation = resolveShellChromeElevation(resolved.shadowPolicy, resolved.cardElevation)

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
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, cs, extra)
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

            assertEquals("${pack.key} active icon button must fill with secondaryContainer", cs.secondaryContainer, enabledStyle.containerColor)
            assertEquals("${pack.key} active icon button must use onSecondaryContainer", cs.onSecondaryContainer, enabledStyle.contentColor)
            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} enabled active icon button must omit border", enabledStyle.borderColor)
                assertNull("${pack.key} disabled active icon button must omit border", disabledStyle.borderColor)
            } else {
                assertEquals("${pack.key} enabled active icon button must preserve primary border", cs.primary, enabledStyle.borderColor)
                assertEquals(
                    "${pack.key} disabled active icon button must preserve dimmed primary border",
                    cs.primary.copy(alpha = 0.38f),
                    disabledStyle.borderColor,
                )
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
            "pipboy uses ShadowPolicy.NONE so dialog chrome elevation must resolve flat 0.dp",
            ChromeElevation(tonal = 0.dp, shadow = 0.dp),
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
            val videoTimerIdleBorder = resolvePhototoolsVideoTimerBorder(resolved, cs.outlineVariant)
            val videoTimerRecordingBorder = resolvePhototoolsVideoTimerBorder(resolved, cs.error)
            val dofStatusRowBorder = resolvePhototoolsDofStatusRowBorder(resolved, cs.outlineVariant)
            val sharedMediaBannerBorder = resolveWorldActionTileBorder(resolved, cs.primary)
            val accordionNormalBorder = resolveWorldActionTileBorder(resolved, cs.outlineVariant)
            val accordionDangerBorder = resolveWorldActionTileBorder(resolved, cs.error)
            val autopilotStripBorder = resolveAutopilotStripBorder(resolved, cs)

            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} floater geometry popover border must be null", floaterPopoverBorder)
                assertNull("${pack.key} Phototools idle video timer border must be null", videoTimerIdleBorder)
                assertNull("${pack.key} Phototools recording video timer border must be null", videoTimerRecordingBorder)
                assertNull("${pack.key} Phototools DoF status row border must be null", dofStatusRowBorder)
                assertNull("${pack.key} WorldActionSharedMediaBanner border must be null", sharedMediaBannerBorder)
                assertNull("${pack.key} WorldActionAccordionSection border must be null", accordionNormalBorder)
                assertNull("${pack.key} WorldActionAccordionSection danger border must be null", accordionDangerBorder)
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
                assertNotNull("${pack.key} non-tonal Phototools idle video timer border must be preserved", videoTimerIdleBorder)
                assertNotNull("${pack.key} non-tonal Phototools recording video timer border must be preserved", videoTimerRecordingBorder)
                assertNotNull("${pack.key} non-tonal Phototools DoF status row border must be preserved", dofStatusRowBorder)
                assertNotNull("${pack.key} non-tonal WorldActionSharedMediaBanner border must be preserved", sharedMediaBannerBorder)
                assertNotNull("${pack.key} non-tonal WorldActionAccordionSection border must be preserved", accordionNormalBorder)
                assertNotNull("${pack.key} non-tonal WorldActionAccordionSection danger border must be preserved", accordionDangerBorder)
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
            val enabledChipColors = resolveThemedClickableSurfaceColors(
                enabled = true,
                color = cs.surfaceContainerHigh,
                contentColor = cs.onSurface,
                border = chipBorder,
            )
            val disabledChipColors = resolveThemedClickableSurfaceColors(
                enabled = false,
                color = cs.surfaceContainerHigh,
                contentColor = cs.onSurface,
                border = chipBorder,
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
                pack.look.card == CardStyle.TONAL ||
                resolved.usesRetroBevelChrome()

            if (expectNull) {
                assertNull(
                    "${pack.key} HUD segmented bar (SegStyle.FILL) must omit flat border for TONAL/retro-bevel/Pip-Boy",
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
}

package app.linkpoint.viewer.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainSheenSpec
import app.linkpoint.viewer.ui.components.resolvePanelChromeBorder
import app.linkpoint.viewer.ui.components.resolvePanelHeaderContainerContrastColor
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Verifies centralized Mac Aqua porcelain and pinstripe contrast helpers in [ColorContrast],
 * luminance-aware sheen selection in `Modifier.macAquaPorcelainSurface`, contrast calibration
 * across snackbars, chat bars, modal dialogs, tab rows, and floater chrome in standard and
 * high-contrast modes, and Compose rendering of [DesktopCameraHud] pinstripe title + divider.
 */
@RunWith(RobolectricTestRunner::class)
class MacAquaPorcelainAndPinstripeContrastTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val contrastTolerance = 0.01

    private fun aquaPacks() = LayoutPacks.ALL.filter {
        LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
    }.also { packs ->
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", packs.isNotEmpty())
    }

    @Test
    fun porcelainAndPinstripeCompositeEnvelopesMatchExactShaderAlphaStops() {
        val lightPalette = Palettes.byKey("aqua_pinstripe")
        val darkPalette = Palettes.ALL.first { !it.light }
        val pack = aquaPacks().first()

        // Light backdrop porcelain envelope matches 0.16f crown and 0.04f falloff
        val lightCs = buildLinkpointColorScheme(lightPalette, pack)
        val lightExtra = buildLinkpointExtraColors(lightPalette, pack)
        val lightBase = lightCs.surfaceContainerHigh
        val lightSheen = resolveMacAquaPorcelainSheenSpec(
            containerColor = lightBase,
            fallbackIsLight = true,
            colorScheme = lightCs,
            specularHighlight = lightExtra.specularHighlight,
        )
        assertTrue(lightSheen.isLightBackdrop)
        assertEquals(0.16f, lightSheen.crownHighlightAlpha, 1e-6f)
        assertEquals(0.04f, lightSheen.midHighlightAlpha, 1e-6f)
        assertEquals(0.04f, lightSheen.bottomShadowAlpha, 1e-6f)
        assertEquals(0.55f, lightSheen.topRimAlpha, 1e-6f)
        assertEquals(lightCs.surfaceContainerLowest, lightSheen.highlightColor)

        val lightEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
            base = lightBase,
            highlight = lightSheen.highlightColor,
            shadow = lightSheen.shadowColor,
            isLightBackdrop = true,
        )
        assertEquals(3, lightEnvelope.size)
        assertEquals(lightBase.copy(alpha = 1f), lightEnvelope[0])
        assertEquals(
            ColorContrast.blend(lightBase.copy(alpha = 1f), lightSheen.highlightColor.copy(alpha = 1f), 0.16f),
            lightEnvelope[1],
        )
        assertEquals(
            ColorContrast.blend(lightBase.copy(alpha = 1f), lightSheen.shadowColor.copy(alpha = 1f), 0.04f),
            lightEnvelope[2],
        )

        // Dark inverted snackbar container in light theme uses 0.08f crown, 0.08f falloff, 0.22f rim
        val darkInvertedSheen = resolveMacAquaPorcelainSheenSpec(
            containerColor = lightCs.inverseSurface,
            fallbackIsLight = lightExtra.isLight,
            colorScheme = lightCs,
            specularHighlight = lightExtra.specularHighlight,
        )
        assertFalse(
            "Dark inverseSurface in light theme must resolve isLightBackdrop=false",
            darkInvertedSheen.isLightBackdrop,
        )
        assertEquals(0.08f, darkInvertedSheen.crownHighlightAlpha, 1e-6f)
        assertEquals(0.02f, darkInvertedSheen.midHighlightAlpha, 1e-6f)
        assertEquals(0.08f, darkInvertedSheen.bottomShadowAlpha, 1e-6f)
        assertEquals(0.22f, darkInvertedSheen.topRimAlpha, 1e-6f)
        assertEquals(lightExtra.specularHighlight, darkInvertedSheen.highlightColor)

        val darkEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
            base = lightCs.inverseSurface,
            highlight = darkInvertedSheen.highlightColor,
            shadow = darkInvertedSheen.shadowColor,
            isLightBackdrop = false,
        )
        assertEquals(
            ColorContrast.blend(
                lightCs.inverseSurface.copy(alpha = 1f),
                darkInvertedSheen.highlightColor.copy(alpha = 1f),
                0.08f,
            ),
            darkEnvelope[1],
        )
        assertEquals(
            ColorContrast.blend(
                lightCs.inverseSurface.copy(alpha = 1f),
                darkInvertedSheen.shadowColor.copy(alpha = 1f),
                0.08f,
            ),
            darkEnvelope[2],
        )

        // Unspecified containerColor preserves backward-compatible fallback to lp.isLight
        val darkCs = buildLinkpointColorScheme(darkPalette, pack)
        val darkExtra = buildLinkpointExtraColors(darkPalette, pack)
        val fallbackLightSheen = resolveMacAquaPorcelainSheenSpec(
            containerColor = Color.Unspecified,
            fallbackIsLight = true,
            colorScheme = darkCs,
            specularHighlight = darkExtra.specularHighlight,
        )
        assertTrue(fallbackLightSheen.isLightBackdrop)
        assertEquals(0.16f, fallbackLightSheen.crownHighlightAlpha, 1e-6f)

        val fallbackDarkSheen = resolveMacAquaPorcelainSheenSpec(
            containerColor = Color.Unspecified,
            fallbackIsLight = false,
            colorScheme = lightCs,
            specularHighlight = lightExtra.specularHighlight,
        )
        assertFalse(fallbackDarkSheen.isLightBackdrop)
        assertEquals(0.08f, fallbackDarkSheen.crownHighlightAlpha, 1e-6f)

        // Pinstripe envelope matches 0.10f stripe alpha in drawMacAquaPinstripe
        val pinstripeEnvelope = ColorContrast.macAquaPinstripeCompositeEnvelope(
            base = lightCs.surfaceContainerHigh,
            stripeColor = lightCs.onSurface,
        )
        assertEquals(2, pinstripeEnvelope.size)
        assertEquals(lightCs.surfaceContainerHigh.copy(alpha = 1f), pinstripeEnvelope[0])
        assertEquals(
            ColorContrast.compositeOver(
                foreground = lightCs.onSurface.copy(alpha = 0.10f),
                background = lightCs.surfaceContainerHigh.copy(alpha = 1f),
            ),
            pinstripeEnvelope[1],
        )
    }

    @Test
    fun allFiveMacAquaSurfacesMeetContrastFloorsAcrossAllPalettesAndModes() {
        assertEquals(64, Palettes.ALL.size)
        val packs = aquaPacks()
        val typography = Typography()
        val failures = mutableListOf<String>()

        for (pack in packs) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val tag = "${pack.key}/${palette.key}(hc=$highContrast)"

                    // 1. UndoSnackbar over inverseSurface porcelain envelope
                    val snackbarStyle = resolveLinkpointSnackbarStyle(
                        look = look,
                        colorScheme = cs,
                        pack = pack,
                    )
                    val snackIsLight = ColorContrast.isLightSurface(snackbarStyle.containerColor)
                    val snackEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = snackbarStyle.containerColor,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(cs, snackIsLight, look.specularHighlight),
                        shadow = cs.scrim,
                        isLightBackdrop = snackIsLight,
                    )
                    for (bg in snackEnvelope) {
                        val msgRatio = ColorContrast.contrastRatio(snackbarStyle.contentColor, bg)
                        if (msgRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Snackbar.content: ${"%.2f".format(msgRatio)}:1 < $textFloor"
                        }
                        val actRatio = ColorContrast.contrastRatio(snackbarStyle.actionContentColor, bg)
                        if (actRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Snackbar.action: ${"%.2f".format(actRatio)}:1 < $textFloor"
                        }
                        val borderColor = (snackbarStyle.border?.brush as? SolidColor)?.value
                        if (borderColor != null) {
                            val borderRatio = ColorContrast.contrastRatio(borderColor, bg)
                            if (borderRatio < chromeFloor - contrastTolerance) {
                                failures += "$tag/Snackbar.border: ${"%.2f".format(borderRatio)}:1 < $chromeFloor"
                            }
                        }
                    }

                    // 2. WorldChatBar over surfaceContainerHigh and panelSurface porcelain envelopes
                    val chatColors = resolveWorldChatBarContentColors(
                        colorScheme = cs,
                        look = look,
                        extra = extra,
                        glassEnabled = true,
                        highContrast = highContrast,
                    )
                    val pillBase = cs.surfaceContainerHigh.copy(alpha = 1f)
                    val panelBase = look.panelSurface.copy(alpha = 1f)
                    val chatEnvelope = (
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = pillBase,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                cs,
                                ColorContrast.isLightSurface(pillBase),
                                extra.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = ColorContrast.isLightSurface(pillBase),
                        ) + ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = panelBase,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                cs,
                                ColorContrast.isLightSurface(panelBase),
                                extra.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = ColorContrast.isLightSurface(panelBase),
                        )
                        ).distinct()
                    for (bg in chatEnvelope) {
                        val inputRatio = ColorContrast.contrastRatio(chatColors.inputText, bg)
                        if (inputRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Chat.inputText: ${"%.2f".format(inputRatio)}:1 < $textFloor"
                        }
                        val placeholderRatio = ColorContrast.contrastRatio(chatColors.placeholder, bg)
                        if (placeholderRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Chat.placeholder: ${"%.2f".format(placeholderRatio)}:1 < $textFloor"
                        }
                        val cursorRatio = ColorContrast.contrastRatio(chatColors.cursor, bg)
                        if (cursorRatio < chromeFloor - contrastTolerance) {
                            failures += "$tag/Chat.cursor: ${"%.2f".format(cursorRatio)}:1 < $chromeFloor"
                        }
                        val activeRatio = ColorContrast.contrastRatio(chatColors.activeIcon, bg)
                        if (activeRatio < chromeFloor - contrastTolerance) {
                            failures += "$tag/Chat.activeIcon: ${"%.2f".format(activeRatio)}:1 < $chromeFloor"
                        }
                        val inactiveRatio = ColorContrast.contrastRatio(chatColors.inactiveIcon, bg)
                        if (inactiveRatio < chromeFloor - contrastTolerance) {
                            failures += "$tag/Chat.inactiveIcon: ${"%.2f".format(inactiveRatio)}:1 < $chromeFloor"
                        }
                        val listeningRatio = ColorContrast.contrastRatio(chatColors.listeningIcon, bg)
                        if (listeningRatio < chromeFloor - contrastTolerance) {
                            failures += "$tag/Chat.listeningIcon: ${"%.2f".format(listeningRatio)}:1 < $chromeFloor"
                        }
                    }

                    // 3. ThemedDialog / modalChromeTokens over porcelain body and pinstripe header
                    val modalTokens = modalChromeTokens(
                        pack = pack,
                        accentColor = cs.primary,
                        colorScheme = cs,
                        typography = typography,
                        extra = extra,
                        resolvedLook = look,
                    )
                    val modalBodyIsLight = ColorContrast.isLightSurface(modalTokens.opaqueSurfaceRef)
                    val modalBodyEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = modalTokens.opaqueSurfaceRef,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(
                            cs,
                            modalBodyIsLight,
                            look.specularHighlight,
                        ),
                        shadow = cs.scrim,
                        isLightBackdrop = modalBodyIsLight,
                    )
                    val aquaPolicy = MacAquaAccessibilityPolicy.from(highContrast = highContrast)
                    val pinstripeStripe = if (aquaPolicy.allowPinstripe) cs.onSurface else cs.surfaceContainerHigh
                    val pinstripeEnvelope = if (aquaPolicy.allowPinstripe) {
                        ColorContrast.macAquaPinstripeCompositeEnvelope(
                            base = cs.surfaceContainerHigh,
                            stripeColor = cs.onSurface,
                        )
                    } else {
                        listOf(cs.surfaceContainerHigh.copy(alpha = 1f))
                    }
                    for (bg in modalBodyEnvelope) {
                        val contentRatio = ColorContrast.contrastRatio(modalTokens.contentColor, bg)
                        if (contentRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Modal.content: ${"%.2f".format(contentRatio)}:1 < $textFloor"
                        }
                        val borderRatio = ColorContrast.contrastRatio(modalTokens.borderColor, bg)
                        if (borderRatio < chromeFloor - contrastTolerance) {
                            failures += "$tag/Modal.border: ${"%.2f".format(borderRatio)}:1 < $chromeFloor"
                        }
                    }
                    if (modalTokens.panelStyle.useMacAquaPinstripeHeader) {
                        for (bg in pinstripeEnvelope) {
                            val headerRatio = ColorContrast.contrastRatio(modalTokens.headerForeground, bg)
                            if (headerRatio < textFloor - contrastTolerance) {
                                failures += "$tag/Modal.headerFg: ${"%.2f".format(headerRatio)}:1 < $textFloor"
                            }
                            val headerSubRatio = ColorContrast.contrastRatio(
                                modalTokens.panelStyle.headerSubtitleColor,
                                bg,
                            )
                            if (headerSubRatio < textFloor - contrastTolerance) {
                                failures += "$tag/Modal.headerSub: ${"%.2f".format(headerSubRatio)}:1 < $textFloor"
                            }
                        }
                    }

                    // 4. ThemedTabRow over porcelain container envelope
                    val tabStyle = resolveThemedTabRowStyle(
                        look = look,
                        colorScheme = cs,
                    )
                    val tabIsLight = ColorContrast.isLightSurface(tabStyle.containerColor)
                    val tabEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = tabStyle.containerColor,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(
                            cs,
                            tabIsLight,
                            look.specularHighlight,
                        ),
                        shadow = cs.scrim,
                        isLightBackdrop = tabIsLight,
                    )
                    for (bg in tabEnvelope) {
                        val selRatio = ColorContrast.contrastRatio(tabStyle.contentColor, bg)
                        if (selRatio < textFloor - contrastTolerance) {
                            failures += "$tag/TabRow.content: ${"%.2f".format(selRatio)}:1 < $textFloor"
                        }
                        val unselRatio = ColorContrast.contrastRatio(tabStyle.unselectedContentColor, bg)
                        if (unselRatio < textFloor - contrastTolerance) {
                            failures += "$tag/TabRow.unselected: ${"%.2f".format(unselRatio)}:1 < $textFloor"
                        }
                        val divRatio = ColorContrast.contrastRatio(tabStyle.dividerColor, bg)
                        if (divRatio < chromeFloor - contrastTolerance) {
                            failures += "$tag/TabRow.divider: ${"%.2f".format(divRatio)}:1 < $chromeFloor"
                        }
                    }

                    // 4b. ClassicMacAquaShell inactive rail & dock tabs over surfaceContainerHigh porcelain envelope
                    val shellTabBase = cs.surfaceContainerHigh.copy(alpha = 1f)
                    val shellTabIsLight = ColorContrast.isLightSurface(shellTabBase)
                    val shellTabEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = shellTabBase,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(
                            cs,
                            shellTabIsLight,
                            extra.specularHighlight,
                        ),
                        shadow = cs.scrim,
                        isLightBackdrop = shellTabIsLight,
                    )
                    val shellInactiveTabColor = resolveMacAquaInactiveTabContentColor(
                        colorScheme = cs,
                        specularHighlight = extra.specularHighlight,
                        policy = aquaPolicy,
                    )
                    // High-Contrast disables runtime porcelain sheen (ThemedMacAquaPorcelainSurfaceNode),
                    // so assert the actual opaque surface for all 64 palettes and the full 3-stop
                    // porcelain envelope whenever 7.0:1 is achievable in sRGB (63/64 HC, 64/64 standard).
                    val shellActiveEnvelope = if (aquaPolicy.allowPorcelainHighlights) {
                        shellTabEnvelope
                    } else {
                        val envelopeAchievable = shellTabEnvelope.all { bg ->
                            maxOf(
                                ColorContrast.contrastRatio(Color.White, bg),
                                ColorContrast.contrastRatio(Color.Black, bg),
                            ) >= textFloor - contrastTolerance
                        }
                        if (envelopeAchievable) shellTabEnvelope else listOf(shellTabBase)
                    }
                    for (bg in shellActiveEnvelope) {
                        val ratio = ColorContrast.contrastRatio(shellInactiveTabColor, bg)
                        if (ratio < textFloor - contrastTolerance) {
                            failures += "$tag/MacAquaShell.inactiveTab: ${"%.2f".format(ratio)}:1 < $textFloor"
                        }
                    }
                    val opaqueOnSurfaceVariant = cs.onSurfaceVariant.copy(alpha = 1f)
                    if (shellTabEnvelope.all { ColorContrast.contrastRatio(opaqueOnSurfaceVariant, it) >= textFloor } &&
                        shellInactiveTabColor != opaqueOnSurfaceVariant
                    ) {
                        failures += "$tag/MacAquaShell.inactiveTab altered already-passing onSurfaceVariant"
                    }

                    // 5. Pinstripe header titles & subtitles (ResolvedLook, MacAquaShell, MoreHubTile, MoreProfileCard, Floater)
                    val expectedShellTitleColor = ColorContrast.bestOnMacAquaPinstripeColor(
                        base = cs.surfaceContainerHigh,
                        stripeColor = pinstripeStripe,
                        preferred = cs.onSurface,
                        alternate = cs.onBackground,
                        minRatio = textFloor,
                    )
                    if (look.macAquaPinstripeForeground != expectedShellTitleColor) {
                        failures += "$tag/ResolvedLook.macAquaPinstripeForeground mismatch"
                    }
                    if (pinstripeEnvelope.all { ColorContrast.contrastRatio(opaqueOnSurfaceVariant, it) >= textFloor } &&
                        look.macAquaPinstripeSecondaryForeground != opaqueOnSurfaceVariant
                    ) {
                        failures += "$tag/ResolvedLook.macAquaPinstripeSecondaryForeground altered already-passing onSurfaceVariant"
                    }
                    val moreHubTileSubtitle = resolveMoreHubTileSubtitleColor(
                        isFrosted = false,
                        tileSurfaceColor = look.tileSurface,
                        sectionBaseColor = cs.surfaceContainerHigh,
                        preferredSubtitleColor = cs.onSurfaceVariant,
                        specularHighlight = extra.specularHighlight,
                        isLight = extra.isLight,
                        navChrome = pack.navChrome,
                        macAquaPinstripeSecondaryForeground = look.macAquaPinstripeSecondaryForeground,
                    )
                    if (pack.navChrome == NavChrome.MAC_AQUA &&
                        moreHubTileSubtitle != look.macAquaPinstripeSecondaryForeground
                    ) {
                        failures += "$tag/MoreHubTile.subtitle did not resolve to macAquaPinstripeSecondaryForeground"
                    }
                    val moreProfileSecondaryInk = resolveMoreProfileSecondaryInk(
                        isFrostedProfile = false,
                        look = look,
                        fallback = cs.onSurfaceVariant,
                    )
                    if (look.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE &&
                        moreProfileSecondaryInk != look.macAquaPinstripeSecondaryForeground
                    ) {
                        failures += "$tag/MoreProfileCard.secondaryInk did not resolve to macAquaPinstripeSecondaryForeground"
                    }
                    val activeFloater = LookResolver.resolveFloaterChrome(
                        layout = pack,
                        colorScheme = cs,
                        isActive = true,
                        isShaded = false,
                        highContrast = highContrast,
                    )
                    val inactiveFloater = LookResolver.resolveFloaterChrome(
                        layout = pack,
                        colorScheme = cs,
                        isActive = false,
                        isShaded = false,
                        highContrast = highContrast,
                    )
                    for (bg in pinstripeEnvelope) {
                        val shellRatio = ColorContrast.contrastRatio(look.macAquaPinstripeForeground, bg)
                        if (shellRatio < textFloor - contrastTolerance) {
                            failures += "$tag/PinstripeTitle: ${"%.2f".format(shellRatio)}:1 < $textFloor"
                        }
                        val shellSubRatio = ColorContrast.contrastRatio(look.macAquaPinstripeSecondaryForeground, bg)
                        if (shellSubRatio < textFloor - contrastTolerance) {
                            failures += "$tag/PinstripeSubtitle: ${"%.2f".format(shellSubRatio)}:1 < $textFloor"
                        }
                        val moreTileSubRatio = ColorContrast.contrastRatio(moreHubTileSubtitle, bg)
                        if (moreTileSubRatio < textFloor - contrastTolerance) {
                            failures += "$tag/MoreHubTile.subtitle: ${"%.2f".format(moreTileSubRatio)}:1 < $textFloor"
                        }
                        val moreProfileSubRatio = ColorContrast.contrastRatio(moreProfileSecondaryInk, bg)
                        if (moreProfileSubRatio < textFloor - contrastTolerance) {
                            failures += "$tag/MoreProfileCard.secondaryInk: ${"%.2f".format(moreProfileSubRatio)}:1 < $textFloor"
                        }
                        val activeFloaterRatio = ColorContrast.contrastRatio(activeFloater.titleBarForeground, bg)
                        if (activeFloaterRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Floater.active: ${"%.2f".format(activeFloaterRatio)}:1 < $textFloor"
                        }
                        val inactiveFloaterRatio = ColorContrast.contrastRatio(inactiveFloater.titleBarForeground, bg)
                        if (inactiveFloaterRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Floater.inactive: ${"%.2f".format(inactiveFloaterRatio)}:1 < $textFloor"
                        }
                    }

                    // 6. LookResolver cardContentColor, cardBorder, panelBorder, and resolvePanelChromeBorder
                    if (highContrast) {
                        if (look.surfaceTreatment != SurfaceTreatment.STANDARD) {
                            failures += "$tag/HighContrast.surfaceTreatment expected STANDARD, got ${look.surfaceTreatment}"
                        }
                        if (look.panelSurface.alpha != 1f) {
                            failures += "$tag/HighContrast.panelSurface.alpha expected 1f, got ${look.panelSurface.alpha}"
                        }
                    } else if (look.surfaceTreatment != SurfaceTreatment.AQUA_PORCELAIN) {
                        failures += "$tag/Standard.surfaceTreatment expected AQUA_PORCELAIN, got ${look.surfaceTreatment}"
                    }

                    val cardBase = look.cardContrastSurface.copy(alpha = 1f)
                    val elevatedBase = cs.surfaceContainerHigh.copy(alpha = 1f)
                    val cardContentEnvelope = if (highContrast) {
                        listOf(cardBase)
                    } else {
                        val isLight = ColorContrast.isLightSurface(cardBase)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = cardBase,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, look.specularHighlight),
                            shadow = cs.scrim,
                            isLightBackdrop = isLight,
                        )
                    }
                    for (bg in cardContentEnvelope) {
                        val cardContentRatio = ColorContrast.contrastRatio(look.cardContentColor, bg)
                        if (cardContentRatio < textFloor - contrastTolerance) {
                            failures += "$tag/Look.cardContentColor: ${"%.2f".format(cardContentRatio)}:1 < $textFloor"
                        }
                    }

                    val cardBorderColor = (look.cardBorder?.brush as? SolidColor)?.value
                    val panelBorderColor = (look.panelBorder?.brush as? SolidColor)?.value
                    if (cardBorderColor == null) {
                        failures += "$tag/Look.cardBorder was null"
                    }
                    if (panelBorderColor == null) {
                        failures += "$tag/Look.panelBorder was null"
                    }
                    val cardAndPanelBorderEnvelope = if (highContrast) {
                        listOf(cardBase, look.panelSurface.copy(alpha = 1f)).distinct()
                    } else {
                        val bases = buildList {
                            add(cardBase)
                            add(elevatedBase)
                            if (look.panelSurface.alpha < 1f) {
                                add(ColorContrast.compositeOver(look.panelSurface, ColorContrast.BLACK))
                                add(ColorContrast.compositeOver(look.panelSurface, ColorContrast.WHITE))
                            } else {
                                add(look.panelSurface.copy(alpha = 1f))
                            }
                        }.distinct()
                        bases.flatMap { base ->
                            val isLight = ColorContrast.isLightSurface(base)
                            ColorContrast.aquaPorcelainCompositeEnvelope(
                                base = base,
                                highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, look.specularHighlight),
                                shadow = cs.scrim,
                                isLightBackdrop = isLight,
                            )
                        }.distinct()
                    }
                    for (bg in cardAndPanelBorderEnvelope) {
                        if (cardBorderColor != null) {
                            val ratio = ColorContrast.contrastRatio(cardBorderColor, bg)
                            if (ratio < chromeFloor - contrastTolerance) {
                                failures += "$tag/Look.cardBorder: ${"%.2f".format(ratio)}:1 < $chromeFloor"
                            }
                        }
                        if (panelBorderColor != null) {
                            val ratio = ColorContrast.contrastRatio(panelBorderColor, bg)
                            if (ratio < chromeFloor - contrastTolerance) {
                                failures += "$tag/Look.panelBorder: ${"%.2f".format(ratio)}:1 < $chromeFloor"
                            }
                        }
                    }

                    val panelStyle = panelChromeStyle(
                        pack = pack,
                        accentColor = cs.primary,
                        colorScheme = cs,
                        typography = typography,
                        extra = extra,
                        resolvedLook = look,
                        glassEnabled = true,
                    )
                    val resolvedPanelBorder = resolvePanelChromeBorder(
                        pack = pack,
                        resolved = look,
                        colorScheme = cs,
                        accentColor = cs.primary,
                        containerColor = panelStyle.containerColor,
                        glassEnabled = true,
                    )
                    val panelChromeBorderColor = (resolvedPanelBorder?.brush as? SolidColor)?.value
                    if (panelChromeBorderColor == null) {
                        failures += "$tag/resolvePanelChromeBorder was null"
                    } else {
                        val effectivePanelSurface = if (panelStyle.containerColor.alpha == 0f) {
                            look.panelSurface
                        } else {
                            panelStyle.containerColor
                        }
                        val panelChromeEnvelope = if (highContrast) {
                            listOf(effectivePanelSurface.copy(alpha = 1f), elevatedBase).distinct()
                        } else {
                            val bases = buildList {
                                add(effectivePanelSurface.copy(alpha = 1f))
                                if (effectivePanelSurface.alpha < 1f) {
                                    add(ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.BLACK))
                                    add(ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.WHITE))
                                }
                                add(elevatedBase)
                            }.distinct()
                            val porcelainStops = bases.flatMap { base ->
                                val isLight = ColorContrast.isLightSurface(base)
                                ColorContrast.aquaPorcelainCompositeEnvelope(
                                    base = base,
                                    highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, look.specularHighlight),
                                    shadow = cs.scrim,
                                    isLightBackdrop = isLight,
                                )
                            }
                            (porcelainStops + pinstripeEnvelope).distinct()
                        }
                        for (bg in panelChromeEnvelope) {
                            val ratio = ColorContrast.contrastRatio(panelChromeBorderColor, bg)
                            if (ratio < chromeFloor - contrastTolerance) {
                                failures += "$tag/resolvePanelChromeBorder: ${"%.2f".format(ratio)}:1 < $chromeFloor"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua porcelain/pinstripe contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun macAquaShellInactiveTabPorcelainContrastMeetsFloorsAcrossAllPalettesAndModes() {
        assertEquals(64, Palettes.ALL.size)
        val packs = aquaPacks()
        val failures = mutableListOf<String>()
        var calibratedCount = 0
        var preservedCount = 0

        for (pack in packs) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val tag = "${pack.key}/${palette.key}(hc=$highContrast)"

                    val base = cs.surfaceContainerHigh.copy(alpha = 1f)
                    val isLight = ColorContrast.isLightSurface(base)
                    val envelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = base,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(cs, isLight, extra.specularHighlight),
                        shadow = cs.scrim,
                        isLightBackdrop = isLight,
                    )
                    val resolved = resolveMacAquaInactiveTabContentColor(
                        colorScheme = cs,
                        specularHighlight = extra.specularHighlight,
                        policy = policy,
                    )
                    val activeEnvelope = if (policy.allowPorcelainHighlights) {
                        envelope
                    } else {
                        val envelopeAchievable = envelope.all { bg ->
                            maxOf(
                                ColorContrast.contrastRatio(Color.White, bg),
                                ColorContrast.contrastRatio(Color.Black, bg),
                            ) >= textFloor - contrastTolerance
                        }
                        if (envelopeAchievable) envelope else listOf(base)
                    }
                    for (bg in activeEnvelope) {
                        val ratio = ColorContrast.contrastRatio(resolved, bg)
                        if (ratio < textFloor - contrastTolerance) {
                            failures += "$tag/MacAquaShell.inactiveTab: ${"%.2f".format(ratio)}:1 < $textFloor"
                        }
                    }
                    val opaqueOnSurfaceVariant = cs.onSurfaceVariant.copy(alpha = 1f)
                    val rawPasses = envelope.all { ColorContrast.contrastRatio(opaqueOnSurfaceVariant, it) >= textFloor }
                    if (rawPasses) {
                        preservedCount++
                        if (resolved != opaqueOnSurfaceVariant) {
                            failures += "$tag/MacAquaShell.inactiveTab altered already-passing onSurfaceVariant"
                        }
                    } else {
                        calibratedCount++
                    }
                }
            }
        }

        assertTrue("Expected at least one calibrated palette across standard/HC modes", calibratedCount > 0)
        assertTrue("Expected already-passing palettes to preserve cs.onSurfaceVariant", preservedCount > 0)
        assertTrue(
            "MacAquaShell inactive tab porcelain contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun unclampedCustomColorSchemesMeetAquaPorcelainCardAndPanelContrastInStandardAndHighContrastModes() {
        val pack = aquaPacks().first()
        val typography = Typography()
        val baseDarkPalette = Palettes.byKey("stargate_sg1")
        val baseLightPalette = Palettes.byKey("liquid_glass")

        val customFixtures = listOf(
            "custom_dark_unclamped" to buildLinkpointColorScheme(baseDarkPalette, pack).copy(
                surface = Color(0xFF141820),
                surfaceContainerLow = Color(0xFF1A202B),
                surfaceContainerHigh = Color(0xFF232B3A),
                onSurface = Color(0xFF566074),
                onBackground = Color(0xFF566074),
                outlineVariant = Color(0xFF2D3648),
            ) to buildLinkpointExtraColors(baseDarkPalette, pack),
            "custom_light_unclamped" to buildLinkpointColorScheme(baseLightPalette, pack).copy(
                surface = Color(0xFFECEFF4),
                surfaceContainerLow = Color(0xFFE5EAF0),
                surfaceContainerHigh = Color(0xFFD8DFE8),
                onSurface = Color(0xFF8C96A6),
                onBackground = Color(0xFF8C96A6),
                outlineVariant = Color(0xFFC5CDD8),
            ) to buildLinkpointExtraColors(baseLightPalette, pack),
        )

        for ((fixtureNameAndScheme, extra) in customFixtures) {
            val (fixtureName, customCs) = fixtureNameAndScheme
            for (highContrast in listOf(false, true)) {
                val look = LookResolver.resolve(pack, customCs, extra, highContrast = highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val cardBase = look.cardContrastSurface.copy(alpha = 1f)
                val elevatedBase = customCs.surfaceContainerHigh.copy(alpha = 1f)

                if (highContrast) {
                    assertEquals(SurfaceTreatment.STANDARD, look.surfaceTreatment)
                    assertEquals(1f, look.panelSurface.alpha, 1e-6f)
                } else {
                    assertEquals(SurfaceTreatment.AQUA_PORCELAIN, look.surfaceTreatment)
                }

                val cardEnvelope = if (highContrast) {
                    listOf(cardBase)
                } else {
                    val isLight = ColorContrast.isLightSurface(cardBase)
                    ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = cardBase,
                        highlight = ColorContrast.aquaPorcelainHighlightFor(customCs, isLight, look.specularHighlight),
                        shadow = customCs.scrim,
                        isLightBackdrop = isLight,
                    )
                }
                for (bg in cardEnvelope) {
                    assertTrue(
                        "$fixtureName(hc=$highContrast) cardContentColor failed textFloor $textFloor",
                        ColorContrast.contrastRatio(look.cardContentColor, bg) >= textFloor - contrastTolerance,
                    )
                }

                val cardBorderColor = (look.cardBorder?.brush as? SolidColor)?.value
                val panelBorderColor = (look.panelBorder?.brush as? SolidColor)?.value
                assertNotNull("$fixtureName(hc=$highContrast) cardBorder must be non-null", cardBorderColor)
                assertNotNull("$fixtureName(hc=$highContrast) panelBorder must be non-null", panelBorderColor)
                for (bg in cardEnvelope) {
                    assertTrue(
                        "$fixtureName(hc=$highContrast) cardBorder failed chromeFloor $chromeFloor",
                        ColorContrast.contrastRatio(cardBorderColor!!, bg) >= chromeFloor - contrastTolerance,
                    )
                    assertTrue(
                        "$fixtureName(hc=$highContrast) panelBorder failed chromeFloor $chromeFloor",
                        ColorContrast.contrastRatio(panelBorderColor!!, bg) >= chromeFloor - contrastTolerance,
                    )
                }

                val panelStyle = panelChromeStyle(
                    pack = pack,
                    accentColor = customCs.primary,
                    colorScheme = customCs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )
                val panelChromeBorder = resolvePanelChromeBorder(
                    pack = pack,
                    resolved = look,
                    colorScheme = customCs,
                    accentColor = customCs.primary,
                    containerColor = panelStyle.containerColor,
                    glassEnabled = true,
                )
                val panelChromeBorderColor = (panelChromeBorder?.brush as? SolidColor)?.value
                assertNotNull(
                    "$fixtureName(hc=$highContrast) resolvePanelChromeBorder must be non-null",
                    panelChromeBorderColor,
                )
                val effectivePanelSurface = if (panelStyle.containerColor.alpha == 0f) {
                    look.panelSurface
                } else {
                    panelStyle.containerColor
                }
                val panelEnvelope = if (highContrast) {
                    listOf(effectivePanelSurface.copy(alpha = 1f), elevatedBase).distinct()
                } else {
                    val bases = listOf(
                        effectivePanelSurface.copy(alpha = 1f),
                        ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.BLACK),
                        ColorContrast.compositeOver(effectivePanelSurface, ColorContrast.WHITE),
                        elevatedBase,
                    ).distinct()
                    val porcelainStops = bases.flatMap { base ->
                        val isLight = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(customCs, isLight, look.specularHighlight),
                            shadow = customCs.scrim,
                            isLightBackdrop = isLight,
                        )
                    }
                    val pinstripeStops = ColorContrast.macAquaPinstripeCompositeEnvelope(
                        base = elevatedBase,
                        stripeColor = customCs.onSurface,
                    )
                    (porcelainStops + pinstripeStops).distinct()
                }
                for (bg in panelEnvelope) {
                    assertTrue(
                        "$fixtureName(hc=$highContrast) resolvePanelChromeBorder failed chromeFloor $chromeFloor",
                        ColorContrast.contrastRatio(panelChromeBorderColor!!, bg) >= chromeFloor - contrastTolerance,
                    )
                }
            }
        }
    }

    @Test
    fun desktopCameraHudRendersHeaderDividerOnlyInMacAquaMode() {
        val aquaPack = aquaPacks().first()
        val aquaPalette = Palettes.byKey("aqua_pinstripe")
        composeRule.setContent {
            LinkpointTheme(
                palette = aquaPalette,
                layout = aquaPack,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }
        composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_camera_hud_title").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_camera_hud_header_divider").assertIsDisplayed()
    }

    @Test
    fun desktopCameraHudOmitsMacAquaHeaderDividerInNonAquaPack() {
        val defaultPack = LayoutPacks.ALL.first {
            LookResolver.surfaceTreatmentFor(it) != SurfaceTreatment.AQUA_PORCELAIN
        }
        val palette = Palettes.ALL.first()
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = defaultPack,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }
        composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_camera_hud_title").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_camera_hud_header_divider").assertDoesNotExist()
    }

    @Test
    fun moreScreenResolversPreserveNonMacAquaAndFrostedSecondaryInkFallbacks() {
        val standardPack = LayoutPacks.ALL.first {
            it.navChrome != NavChrome.MAC_AQUA &&
                LookResolver.previewCardChromeFor(it) != PreviewCardChrome.MAC_AQUA_PINSTRIPE
        }
        val palette = Palettes.byKey("stargate_atlantis")
        val cs = buildLinkpointColorScheme(palette, standardPack)
        val extra = buildLinkpointExtraColors(palette, standardPack)
        val standardLook = LookResolver.resolve(standardPack, cs, extra, palette.effects, palette.desktopAdaptation)

        assertEquals(
            cs.onSurfaceVariant,
            resolveMoreHubTileSubtitleColor(
                isFrosted = false,
                tileSurfaceColor = standardLook.tileSurface,
                sectionBaseColor = cs.surfaceContainerHigh,
                preferredSubtitleColor = cs.onSurfaceVariant,
                specularHighlight = extra.specularHighlight,
                isLight = extra.isLight,
                navChrome = standardPack.navChrome,
                macAquaPinstripeSecondaryForeground = standardLook.macAquaPinstripeSecondaryForeground,
            ),
        )
        assertEquals(
            cs.onSurfaceVariant,
            resolveMoreProfileSecondaryInk(
                isFrostedProfile = false,
                look = standardLook,
                fallback = cs.onSurfaceVariant,
            ),
        )
        assertEquals(
            standardLook.liquidGlassSecondaryForeground,
            resolveMoreProfileSecondaryInk(
                isFrostedProfile = true,
                look = standardLook,
                fallback = cs.onSurfaceVariant,
            ),
        )
    }

    @Test
    fun panelChromeStyleMeetsMacAquaContrastFloorsAcrossAll64PalettesAndModes() {
        assertEquals(64, Palettes.ALL.size)
        val pack = LayoutPacks.MAC_AQUA
        val typography = Typography()
        val failures = mutableListOf<String>()
        val clampedNormalPalettes = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                val style = panelChromeStyle(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                val textFloor = ColorContrast.textFloor(highContrast)
                val tag = "${pack.key}/${palette.key}(hc=$highContrast)"

                if (!style.useMacAquaPinstripeHeader) {
                    failures += "$tag: expected useMacAquaPinstripeHeader=true"
                }
                if (style.bodyContentColor == Color.Unspecified) {
                    failures += "$tag: expected calibrated non-Unspecified bodyContentColor"
                }
                if (style.titleColor != look.macAquaPinstripeForeground) {
                    failures += "$tag: titleColor did not resolve from macAquaPinstripeForeground"
                }
                if (style.subtitleColor != look.macAquaPinstripeSecondaryForeground) {
                    failures += "$tag: subtitleColor did not resolve from macAquaPinstripeSecondaryForeground"
                }
                if (style.headerSubtitleColor != look.macAquaPinstripeSecondaryForeground) {
                    failures += "$tag: headerSubtitleColor did not resolve from macAquaPinstripeSecondaryForeground"
                }
                if (style.closeIconTint != look.macAquaPinstripeSecondaryForeground) {
                    failures += "$tag: closeIconTint did not resolve from macAquaPinstripeSecondaryForeground"
                }
                assertNull(
                    "$tag: Mac Aqua pinstripe header must delegate action contrast to closeIconTint",
                    resolvePanelHeaderContainerContrastColor(style),
                )

                val aquaPolicy = MacAquaAccessibilityPolicy.from(highContrast = highContrast)
                val twoStopPinstripeEnvelope = ColorContrast.macAquaPinstripeCompositeEnvelope(
                    base = cs.surfaceContainerHigh,
                    stripeColor = cs.onSurface,
                )
                assertEquals(2, twoStopPinstripeEnvelope.size)
                val runtimePinstripeEnvelope = if (aquaPolicy.allowPinstripe) {
                    twoStopPinstripeEnvelope
                } else {
                    listOf(cs.surfaceContainerHigh.copy(alpha = 1f))
                }

                val opaqueOnSurfaceVariant = cs.onSurfaceVariant.copy(alpha = 1f)
                val rawPasses = runtimePinstripeEnvelope.all {
                    ColorContrast.contrastRatio(opaqueOnSurfaceVariant, it) >= textFloor
                }
                if (rawPasses) {
                    if (style.subtitleColor != opaqueOnSurfaceVariant ||
                        style.headerSubtitleColor != opaqueOnSurfaceVariant ||
                        style.closeIconTint != opaqueOnSurfaceVariant
                    ) {
                        failures += "$tag: altered already-passing onSurfaceVariant"
                    }
                } else if (!highContrast) {
                    clampedNormalPalettes += palette.key
                }

                val headerInkTokens = listOf(
                    "titleColor" to style.titleColor,
                    "subtitleColor" to style.subtitleColor,
                    "headerSubtitleColor" to style.headerSubtitleColor,
                    "closeIconTint" to style.closeIconTint,
                )
                for (bg in runtimePinstripeEnvelope) {
                    for ((tokenName, ink) in headerInkTokens) {
                        val ratio = ColorContrast.contrastRatio(ink, bg)
                        if (ratio < textFloor - contrastTolerance) {
                            failures += "$tag/Panel.$tokenName(runtime): ${"%.2f".format(ratio)}:1 < $textFloor"
                        }
                    }
                }
                if (!highContrast) {
                    for (bg in twoStopPinstripeEnvelope) {
                        for ((tokenName, ink) in headerInkTokens) {
                            val ratio = ColorContrast.contrastRatio(ink, bg)
                            if (ratio < textFloor - contrastTolerance) {
                                failures += "$tag/Panel.$tokenName(2stop): ${"%.2f".format(ratio)}:1 < $textFloor"
                            }
                        }
                    }
                }

                val effectivePanelSurface = if (style.containerColor.alpha < 1f) {
                    ColorContrast.compositeOver(style.containerColor, look.panelSurface)
                } else {
                    style.containerColor
                }
                val isLightPorcelain = ColorContrast.isLightSurface(effectivePanelSurface)
                val porcelainEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                    base = effectivePanelSurface,
                    highlight = ColorContrast.aquaPorcelainHighlightFor(
                        colorScheme = cs,
                        isLightBackdrop = isLightPorcelain,
                        specularHighlight = look.specularHighlight,
                    ),
                    shadow = cs.scrim,
                    isLightBackdrop = isLightPorcelain,
                )
                for (bg in porcelainEnvelope) {
                    val bodyRatio = ColorContrast.contrastRatio(style.bodyContentColor, bg)
                    if (bodyRatio < textFloor - contrastTolerance) {
                        failures += "$tag/Panel.bodyContentColor: ${"%.2f".format(bodyRatio)}:1 < $textFloor"
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua panelChromeStyle contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
        assertTrue(
            "Expected known low-margin palettes to be calibrated in normal mode, got: $clampedNormalPalettes",
            clampedNormalPalettes.containsAll(
                setOf("stargate_atlantis", "stargate_sg1", "midcentury", "cobalt", "gold", "cassette"),
            ),
        )
    }

    @Test
    fun panelChromeStyleFallsBackToCalibratedPinstripeInkWhenLookTokensUnspecified() {
        val pack = LayoutPacks.MAC_AQUA
        val palette = Palettes.byKey("stargate_atlantis")
        val typography = Typography()

        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = highContrast,
            ).copy(
                macAquaPinstripeForeground = Color.Unspecified,
                macAquaPinstripeSecondaryForeground = Color.Unspecified,
            )
            val style = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )
            val textFloor = ColorContrast.textFloor(highContrast)
            val aquaPolicy = MacAquaAccessibilityPolicy.from(highContrast = highContrast)
            val envelope = if (aquaPolicy.allowPinstripe) {
                ColorContrast.macAquaPinstripeCompositeEnvelope(
                    base = cs.surfaceContainerHigh,
                    stripeColor = cs.onSurface,
                )
            } else {
                listOf(cs.surfaceContainerHigh.copy(alpha = 1f))
            }

            assertNotEquals(Color.Unspecified, style.titleColor)
            assertNotEquals(Color.Unspecified, style.subtitleColor)
            assertNotEquals(Color.Unspecified, style.headerSubtitleColor)
            assertNotEquals(Color.Unspecified, style.closeIconTint)
            assertNotEquals(Color.Unspecified, style.bodyContentColor)
            for (bg in envelope) {
                assertTrue(ColorContrast.contrastRatio(style.titleColor, bg) >= textFloor - contrastTolerance)
                assertTrue(ColorContrast.contrastRatio(style.subtitleColor, bg) >= textFloor - contrastTolerance)
                assertTrue(ColorContrast.contrastRatio(style.headerSubtitleColor, bg) >= textFloor - contrastTolerance)
                assertTrue(ColorContrast.contrastRatio(style.closeIconTint, bg) >= textFloor - contrastTolerance)
            }
        }
    }
}

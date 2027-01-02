package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.chromeElevationFor
import app.linkpoint.viewer.ui.components.resolveBrutalistControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedLinearProgressStyle
import app.linkpoint.viewer.ui.resolveDesktopCameraHudShadowElevation
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LookTokenAndControlContractPart5Test : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun artDecoResolvesSteppedDesktopAdaptationAndSharpFloaterChromeAcrossAll64Palettes() {
        val artDecoPack = LayoutPacks.RULE_RAIL
        val canonicalDecoAdaptation = requireNotNull(Palettes.byKey("deco").desktopAdaptation)
        assertEquals(canonicalDecoAdaptation, artDecoPack.desktopAdaptation)
        assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, artDecoPack.desktopAdaptation.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, artDecoPack.desktopAdaptation.windowChrome.cornerStyle)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(0.18f, artDecoPack.desktopAdaptation.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.cameraHud.panelRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.cameraHud.buttonRadius)
        assertFalse(artDecoPack.desktopAdaptation.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose overridden RULE_RAIL", artDecoPack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, artDecoPack)
            val extra = buildLinkpointExtraColors(palette, artDecoPack, scheme)
            val resolvedLook = LookResolver.resolve(artDecoPack, scheme, extra, palette.effects, palette.desktopAdaptation)
            assertEquals(
                "${palette.key} must preserve pack-owned Art Deco desktopAdaptation",
                artDecoPack.desktopAdaptation,
                resolvedLook.desktopAdaptation,
            )

            val allFourStates = listOf(
                resolvedLook.resolveFloaterChrome(isActive = true, isShaded = false),
                resolvedLook.resolveFloaterChrome(isActive = true, isShaded = true),
                resolvedLook.resolveFloaterChrome(isActive = false, isShaded = false),
                resolvedLook.resolveFloaterChrome(isActive = false, isShaded = true),
            )
            for (chrome in allFourStates) {
                val stateTag = "${palette.key} active=${chrome.isActive} shaded=${chrome.isShaded}"
                val expectedTitleBarBg = if (chrome.isActive) scheme.surfaceContainerHigh else scheme.surfaceContainer
                assertTrue("$stateTag must enable isGeometricStepped", chrome.isGeometricStepped)
                assertFalse("$stateTag must disable isGlassChrome", chrome.isGlassChrome)
                assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                assertEquals(DesktopCornerStyle.SHARP, chrome.cornerStyle)
                assertEquals(0.dp, chrome.panelRadius)
                assertEquals(0.dp, chrome.controlRadius)
                assertEquals(0.dp, chrome.titleCapRadius)
                assertEquals(RectangleShape, chrome.shape)
                assertEquals(RectangleShape, chrome.actionButtonShape)
                assertEquals(
                    "$stateTag titleBarBackground must use dark ruled surface instead of solid primary",
                    expectedTitleBarBg,
                    chrome.titleBarBackground,
                )
                assertMinContrast(
                    "$stateTag titleBarForeground on titleBarBackground",
                    chrome.titleBarForeground,
                    chrome.titleBarBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$stateTag actionButtonForeground on titleBarBackground",
                    chrome.actionButtonForeground,
                    chrome.titleBarBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }

        // Direct resolveFloaterChrome call with a glass desktopAdaptation still guards Art Deco
        val aeroPalette = Palettes.byKey("aero")
        val aeroScheme = buildLinkpointColorScheme(aeroPalette, artDecoPack)
        val directGlassOverride = LookResolver.resolveFloaterChrome(
            layout = artDecoPack,
            colorScheme = aeroScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = requireNotNull(aeroPalette.desktopAdaptation),
        )
        assertTrue("Direct resolveFloaterChrome on RULE_RAIL must keep isGeometricStepped", directGlassOverride.isGeometricStepped)
        assertFalse("Direct resolveFloaterChrome on RULE_RAIL must suppress isGlassChrome", directGlassOverride.isGlassChrome)
        assertEquals(DesktopCornerStyle.SHARP, directGlassOverride.cornerStyle)
        assertEquals(0.dp, directGlassOverride.panelRadius)
        assertEquals(0.dp, directGlassOverride.controlRadius)
        assertEquals(0.dp, directGlassOverride.titleCapRadius)
        assertEquals(RectangleShape, directGlassOverride.shape)
        assertEquals(aeroScheme.surfaceContainerHigh, directGlassOverride.titleBarBackground)

        // CanonicalLayoutPacks.RULE_RAIL with non-zero radii and PILL/SHARP/QUIET/ROUNDED corner styles
        // must still resolve sharp 0.dp RectangleShape and dark ruled titlebars.
        val decoPalette = Palettes.byKey("deco")
        val canonicalRuleRail = CanonicalLayoutPacks.RULE_RAIL
        val canonicalScheme = buildLinkpointColorScheme(decoPalette, canonicalRuleRail)
        for (cornerStyle in listOf(
            DesktopCornerStyle.PILL,
            DesktopCornerStyle.SHARP,
            DesktopCornerStyle.QUIET,
            DesktopCornerStyle.ROUNDED,
        )) {
            val nonZeroRadiusAdaptation = DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.STANDARD,
                    cornerStyle = cornerStyle,
                    panelRadius = 18.dp,
                    controlRadius = 12.dp,
                ),
                sweep = DesktopAdaptation.DEFAULT.sweep.copy(
                    titleCapRadius = 14.dp,
                ),
            )
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val tag = "CanonicalLayoutPacks.RULE_RAIL cornerStyle=$cornerStyle active=$isActive shaded=$isShaded"
                    val chrome = LookResolver.resolveFloaterChrome(
                        layout = canonicalRuleRail,
                        colorScheme = canonicalScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = nonZeroRadiusAdaptation,
                    )
                    val expectedBg = if (isActive) canonicalScheme.surfaceContainerHigh else canonicalScheme.surfaceContainer
                    assertTrue("$tag must enable isGeometricStepped", chrome.isGeometricStepped)
                    assertEquals("$tag headerStyle", DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                    assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                    assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                    assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                    assertEquals("$tag titleCapRadius", 0.dp, chrome.titleCapRadius)
                    assertEquals("$tag shape", RectangleShape, chrome.shape)
                    assertEquals("$tag actionButtonShape", RectangleShape, chrome.actionButtonShape)
                    assertEquals("$tag titleBarBackground", expectedBg, chrome.titleBarBackground)
                    assertMinContrast(
                        "$tag titleBarForeground on titleBarBackground",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }

        // Higher-priority layout guards must still take precedence over isArtDecoRuleLayout.
        val ruleLook = canonicalRuleRail.look
        for ((name, guardedLayout, expectedHeader) in listOf(
            Triple("PRESS", LayoutPacks.PRESS, DesktopHeaderStyle.EDITORIAL),
            Triple("SWISS", LayoutPacks.SWISS.copy(look = ruleLook), DesktopHeaderStyle.RULE),
            Triple("BRUTALIST", LayoutPacks.BRUTALIST.copy(look = ruleLook), DesktopHeaderStyle.FLAT),
            Triple("CYBERPUNK", LayoutPacks.CYBERPUNK.copy(look = ruleLook), DesktopHeaderStyle.STANDARD),
            Triple("STARGATE", LayoutPacks.STARGATE.copy(look = ruleLook), DesktopHeaderStyle.STARGATE_TACTICAL),
        )) {
            val guardedScheme = buildLinkpointColorScheme(decoPalette, guardedLayout)
            val guardedChrome = LookResolver.resolveFloaterChrome(
                layout = guardedLayout,
                colorScheme = guardedScheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = canonicalDecoAdaptation,
            )
            assertFalse("$name must take precedence over isGeometricStepped", guardedChrome.isGeometricStepped)
            assertEquals("$name must keep its guarded headerStyle", expectedHeader, guardedChrome.headerStyle)
        }
    }

    @Test
    fun pressResolvesEditorialDesktopAdaptationAndGuardedFloaterChromeAcrossAll64Palettes() {
        val pressPack = LayoutPacks.PRESS
        val pressDa = pressPack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.EDITORIAL, pressDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.QUIET, pressDa.windowChrome.cornerStyle)
        assertEquals(3.dp, pressDa.windowChrome.panelRadius)
        assertEquals(2.dp, pressDa.windowChrome.controlRadius)
        assertEquals(1.dp, pressDa.windowChrome.borderWidth)
        assertEquals(DesktopTextTransform.NONE, pressDa.menuBar.textTransform)
        assertEquals(0.08f, pressDa.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(3.dp, pressDa.menuBar.dropdownRadius)
        assertEquals(2.dp, pressDa.taskbar.buttonRadius)
        assertEquals(2.dp, pressDa.taskbar.quickChatBorderRadius)
        assertEquals(3.dp, pressDa.cameraHud.panelRadius)
        assertEquals(2.dp, pressDa.cameraHud.buttonRadius)
        assertFalse("PRESS desktopAdaptation must disable sweep elbow bar", pressDa.sweep.showElbowBar)
        assertEquals("PRESS headerLetterSpacing must stay intact for display labels", 0.4f, pressPack.headerLetterSpacing, 0.0001f)
        assertTrue("LayoutPacks.ALL must expose overridden PRESS", pressPack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pressPack)
            val extra = buildLinkpointExtraColors(palette, pressPack, scheme)
            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val resolvedLook = LookResolver.resolve(
                    layout = pressPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                val da = resolvedLook.desktopAdaptation
                assertEquals("${palette.key} Press must retain editorial desktopAdaptation", pressDa, da)
                assertEquals(DesktopHeaderStyle.EDITORIAL, da.windowChrome.headerStyle)
                assertEquals(DesktopCornerStyle.QUIET, da.windowChrome.cornerStyle)
                assertEquals(3.dp, da.windowChrome.panelRadius)
                assertEquals(2.dp, da.windowChrome.controlRadius)
                assertEquals(DesktopTextTransform.NONE, da.menuBar.textTransform)
                assertEquals(0.08f, da.menuBar.letterSpacingEm, 0.0001f)
                assertEquals(3.dp, da.menuBar.dropdownRadius)
                assertEquals(2.dp, da.taskbar.buttonRadius)
                assertEquals(2.dp, da.taskbar.quickChatBorderRadius)
                assertEquals(3.dp, da.cameraHud.panelRadius)
                assertEquals(2.dp, da.cameraHud.buttonRadius)
                assertFalse("${palette.key} Press sweep.showElbowBar must remain false", da.sweep.showElbowBar)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/press active=$isActive shaded=$isShaded"
                        assertEquals("$tag headerStyle", DesktopHeaderStyle.EDITORIAL, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.QUIET, chrome.cornerStyle)
                        assertFalse("$tag must never resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must never resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must never show elbow bar", chrome.showElbowBar)
                        assertFalse("$tag must never show elbow badge", chrome.elbowBadge.visible)
                        assertEquals("$tag panelRadius", 3.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 2.dp, chrome.controlRadius)
                        assertEquals("$tag borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("$tag titleBarHeight", 26.dp, chrome.titleBarHeight)
                        assertEquals("$tag editorial titleLetterSpacingEm", 0f, chrome.titleLetterSpacingEm, 0.0001f)
                        val expectedShape = RoundedCornerShape(if (isShaded) 2.25.dp else 3.dp)
                        assertEquals("$tag quiet rounded shape", expectedShape, chrome.shape)
                        assertEquals("$tag actionButtonShape", RoundedCornerShape(2.dp), chrome.actionButtonShape)

                        val opaqueTitleBarBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            opaqueTitleBarBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        assertEquals("$tag primary editorial rule must be opaque", 1f, chrome.headerAccentRuleColor.alpha, 0.0001f)
                        assertMinContrast(
                            "$tag primary editorial rule on titleBarBackground",
                            chrome.headerAccentRuleColor,
                            opaqueTitleBarBg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        assertEquals("$tag secondary editorial rule must be opaque", 1f, chrome.headerSecondaryRuleColor.alpha, 0.0001f)
                        assertMinContrast(
                            "$tag secondary editorial rule on titleBarBackground",
                            chrome.headerSecondaryRuleColor,
                            opaqueTitleBarBg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }

        // Guard direct resolveFloaterChrome fallback when a non-editorial DesktopAdaptation sets LCARS/GLASS or showElbowBar=true
        val fallbackPalette = Palettes.byKey("material_design_dark")
        val fallbackScheme = buildLinkpointColorScheme(fallbackPalette, pressPack)
        val fallbackAdaptations = listOf(
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
            LayoutPacks.LCARS.desktopAdaptation,
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation,
        )
        for (fallbackDa in fallbackAdaptations) {
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val guarded = LookResolver.resolveFloaterChrome(
                        layout = pressPack,
                        colorScheme = fallbackScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = fallbackDa,
                    )
                    assertEquals(DesktopHeaderStyle.EDITORIAL, guarded.headerStyle)
                    assertEquals(DesktopCornerStyle.QUIET, guarded.cornerStyle)
                    assertFalse(guarded.isSweepDesk)
                    assertFalse(guarded.isGlassChrome)
                    assertFalse(guarded.showElbowBar)
                    assertFalse(guarded.elbowBadge.visible)
                }
            }
        }
    }

    @Test
    fun swissResolvesRuleDesktopAdaptationAndGuardedFloaterChromeAcrossAll64Palettes() {
        val swissPack = LayoutPacks.SWISS
        val swissDa = swissPack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.RULE, swissDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, swissDa.windowChrome.cornerStyle)
        assertEquals(0.dp, swissDa.windowChrome.panelRadius)
        assertEquals(0.dp, swissDa.windowChrome.controlRadius)
        assertEquals(1.dp, swissDa.windowChrome.borderWidth)
        assertEquals(DesktopTextTransform.NONE, swissDa.menuBar.textTransform)
        assertEquals(0.02f, swissDa.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(0.dp, swissDa.menuBar.dropdownRadius)
        assertEquals(0.dp, swissDa.taskbar.buttonRadius)
        assertEquals(0.dp, swissDa.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, swissDa.cameraHud.panelRadius)
        assertEquals(0.dp, swissDa.cameraHud.buttonRadius)
        assertEquals(0.dp, swissDa.sweep.titleCapRadius)
        assertFalse("SWISS desktopAdaptation must disable sweep elbow bar", swissDa.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose overridden SWISS", swissPack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, swissPack)
            val extra = buildLinkpointExtraColors(palette, swissPack, scheme)
            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val resolvedLook = LookResolver.resolve(
                    layout = swissPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                val da = resolvedLook.desktopAdaptation
                assertEquals("${palette.key} Swiss must retain sharp rule desktopAdaptation", swissDa, da)
                assertEquals(DesktopHeaderStyle.RULE, da.windowChrome.headerStyle)
                assertEquals(DesktopCornerStyle.SHARP, da.windowChrome.cornerStyle)
                assertEquals(0.dp, da.windowChrome.panelRadius)
                assertEquals(0.dp, da.windowChrome.controlRadius)
                assertEquals(1.dp, da.windowChrome.borderWidth)
                assertEquals(DesktopTextTransform.NONE, da.menuBar.textTransform)
                assertEquals(0.02f, da.menuBar.letterSpacingEm, 0.0001f)
                assertEquals(0.dp, da.menuBar.dropdownRadius)
                assertEquals(0.dp, da.taskbar.buttonRadius)
                assertEquals(0.dp, da.taskbar.quickChatBorderRadius)
                assertEquals(0.dp, da.cameraHud.panelRadius)
                assertEquals(0.dp, da.cameraHud.buttonRadius)
                assertEquals(0.dp, da.sweep.titleCapRadius)
                assertFalse("${palette.key} Swiss windowChrome.shadow must be disabled", da.windowChrome.shadow.enabled)
                assertFalse("${palette.key} Swiss menuBar.dropdownShadow must be disabled", da.menuBar.dropdownShadow.enabled)
                assertFalse("${palette.key} Swiss cameraHud.shadow must be disabled", da.cameraHud.shadow.enabled)
                assertFalse("${palette.key} Swiss sweep.showElbowBar must remain false", da.sweep.showElbowBar)

                val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(
                    desktopAdaptation = da,
                    flatOverlayChrome = resolvedLook.flatOverlayChrome,
                )
                assertEquals("${palette.key} Swiss menuBar dropdownShadow must be NONE", DesktopShadowSpec.NONE, menuBarChrome.dropdownShadow)
                assertEquals("${palette.key} Swiss menuBar dropdownShadowElevation must be 0.dp", 0.dp, menuBarChrome.dropdownShadowElevation)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/swiss active=$isActive shaded=$isShaded"
                        assertEquals("$tag headerStyle", DesktopHeaderStyle.RULE, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertFalse("$tag must never resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must never resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must never show elbow bar", chrome.showElbowBar)
                        assertFalse("$tag must never show elbow badge", chrome.elbowBadge.visible)
                        assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                        assertEquals("$tag titleCapRadius", 0.dp, chrome.titleCapRadius)
                        assertEquals("$tag borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("$tag sharp rectangle shape", RectangleShape, chrome.shape)
                        assertEquals("$tag actionButtonShape", RectangleShape, chrome.actionButtonShape)

                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val actionFg = ColorContrast.compositeOver(
                            foreground = chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                            background = chrome.titleBarBackground,
                        )
                        assertMinContrast(
                            "$tag actionButtonForeground on titleBarBackground",
                            actionFg,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }

        // Guard direct resolveFloaterChrome fallback when a non-Swiss DesktopAdaptation sets DEFAULT/LCARS/GLASS or showElbowBar=true
        val fallbackPalette = Palettes.byKey("material_design_dark")
        val fallbackScheme = buildLinkpointColorScheme(fallbackPalette, swissPack)
        val fallbackAdaptations = listOf(
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
            LayoutPacks.LCARS.desktopAdaptation,
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation,
        )
        for (fallbackDa in fallbackAdaptations) {
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val guarded = LookResolver.resolveFloaterChrome(
                        layout = swissPack,
                        colorScheme = fallbackScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = fallbackDa,
                    )
                    assertEquals(DesktopHeaderStyle.RULE, guarded.headerStyle)
                    assertEquals(DesktopCornerStyle.SHARP, guarded.cornerStyle)
                    assertEquals(0.dp, guarded.panelRadius)
                    assertEquals(0.dp, guarded.controlRadius)
                    assertEquals(0.dp, guarded.titleCapRadius)
                    assertEquals(RectangleShape, guarded.shape)
                    assertEquals(RectangleShape, guarded.actionButtonShape)
                    assertFalse(guarded.isSweepDesk)
                    assertFalse(guarded.isGlassChrome)
                    assertFalse(guarded.showElbowBar)
                    assertFalse(guarded.elbowBadge.visible)
                }
            }
        }
    }

    @Test
    fun brutalistResolvesSharpFlatDesktopAdaptationAndGuardedFloaterChromeAcrossAll64Palettes() {
        val brutalistPack = LayoutPacks.BRUTALIST
        val brutalistDa = brutalistPack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.FLAT, brutalistDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, brutalistDa.windowChrome.cornerStyle)
        assertEquals(0.dp, brutalistDa.windowChrome.panelRadius)
        assertEquals(0.dp, brutalistDa.windowChrome.controlRadius)
        assertEquals(1.dp, brutalistDa.windowChrome.borderWidth)
        assertFalse("BRUTALIST windowChrome shadow must be disabled", brutalistDa.windowChrome.shadow.enabled)
        assertEquals(DesktopTextTransform.UPPERCASE, brutalistDa.menuBar.textTransform)
        assertEquals(0.0f, brutalistDa.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(0.dp, brutalistDa.menuBar.dropdownRadius)
        assertFalse("BRUTALIST menuBar dropdownShadow must be disabled", brutalistDa.menuBar.dropdownShadow.enabled)
        assertEquals(0.dp, brutalistDa.taskbar.buttonRadius)
        assertEquals(0.dp, brutalistDa.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, brutalistDa.cameraHud.panelRadius)
        assertEquals(0.dp, brutalistDa.cameraHud.buttonRadius)
        assertFalse("BRUTALIST cameraHud shadow must be disabled", brutalistDa.cameraHud.shadow.enabled)
        assertEquals(0.dp, brutalistDa.sweep.titleCapRadius)
        assertFalse("BRUTALIST desktopAdaptation must disable sweep elbow bar", brutalistDa.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose overridden BRUTALIST", brutalistPack in LayoutPacks.ALL)
        assertEquals("LayoutPacks.byKey must expose overridden BRUTALIST", brutalistPack, LayoutPacks.byKey("brutalist"))

        val coveredStyles = mutableSetOf<DesktopCornerStyle>()
        for (palette in Palettes.ALL) {
            palette.desktopAdaptation?.windowChrome?.cornerStyle?.let { coveredStyles += it }
            val scheme = buildLinkpointColorScheme(palette, brutalistPack)
            val extra = buildLinkpointExtraColors(palette, brutalistPack, scheme)
            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val resolvedLook = LookResolver.resolve(
                    layout = brutalistPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                val da = resolvedLook.desktopAdaptation
                assertEquals("${palette.key} Brutalist must retain sharp flat desktopAdaptation", brutalistDa, da)

                val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(da)
                assertEquals(0.0f, menuBarChrome.letterSpacingEm, 0.0001f)
                assertEquals(DesktopTextTransform.UPPERCASE, menuBarChrome.textTransform)
                assertEquals(0.dp, menuBarChrome.dropdownRadius)
                assertEquals(RectangleShape, menuBarChrome.controlShape)
                assertEquals(RectangleShape, menuBarChrome.dropdownShape)
                assertEquals(0.dp, menuBarChrome.dropdownShadowElevation)
                assertTrue(menuBarChrome.height >= 24.dp)

                val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(da)
                assertEquals(0.dp, taskbarChrome.buttonRadius)
                assertEquals(RectangleShape, taskbarChrome.buttonShape)
                assertEquals(0.dp, taskbarChrome.quickChatBorderRadius)
                assertEquals(RectangleShape, taskbarChrome.quickChatShape)
                assertTrue(taskbarChrome.height >= 24.dp)

                val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(
                    desktopAdaptation = da,
                    flatOverlayChrome = resolvedLook.flatOverlayChrome,
                )
                assertEquals(0.dp, cameraHudChrome.panelRadius)
                assertEquals(RectangleShape, cameraHudChrome.panelShape)
                assertEquals(0.dp, cameraHudChrome.buttonRadius)
                assertEquals(RectangleShape, cameraHudChrome.buttonShape)
                assertEquals(0.dp, cameraHudChrome.shadowElevation)
                assertFalse(cameraHudChrome.shadow.enabled)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/brutalist active=$isActive shaded=$isShaded"
                        assertEquals("$tag headerStyle", DesktopHeaderStyle.FLAT, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertFalse("$tag must never resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must never resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must never show elbow bar", chrome.showElbowBar)
                        assertFalse("$tag must never show elbow badge", chrome.elbowBadge.visible)
                        assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                        assertEquals("$tag titleCapRadius", 0.dp, chrome.titleCapRadius)
                        assertEquals("$tag borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("$tag titleLetterSpacingEm", 0.0f, chrome.titleLetterSpacingEm, 0.0001f)
                        assertEquals("$tag sharp rectangle shape", RectangleShape, chrome.shape)
                        assertEquals("$tag actionButtonShape", RectangleShape, chrome.actionButtonShape)
                        assertEquals("$tag zero elevation", 0.dp, chrome.elevation)
                        assertFalse("$tag disabled shadow", chrome.shadow.enabled)

                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val actionFg = ColorContrast.compositeOver(
                            foreground = chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                            background = chrome.titleBarBackground,
                        )
                        assertMinContrast(
                            "$tag actionButtonForeground on titleBarBackground",
                            actionFg,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
        assertTrue(
            "Expected canonical palettes to cover SHARP, ROUNDED, PILL, and QUIET",
            coveredStyles.containsAll(
                setOf(
                    DesktopCornerStyle.SHARP,
                    DesktopCornerStyle.ROUNDED,
                    DesktopCornerStyle.PILL,
                    DesktopCornerStyle.QUIET,
                ),
            ),
        )

        // Guard direct resolveFloaterChrome fallback when a non-Brutalist DesktopAdaptation sets DEFAULT/LCARS/GLASS or showElbowBar=true
        val fallbackPalette = Palettes.byKey("material_design_dark")
        val fallbackScheme = buildLinkpointColorScheme(fallbackPalette, brutalistPack)
        val fallbackAdaptations = listOf(
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
            LayoutPacks.LCARS.desktopAdaptation,
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation,
        )
        for (fallbackDa in fallbackAdaptations) {
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val guarded = LookResolver.resolveFloaterChrome(
                        layout = brutalistPack,
                        colorScheme = fallbackScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = fallbackDa,
                    )
                    assertEquals(DesktopHeaderStyle.FLAT, guarded.headerStyle)
                    assertEquals(DesktopCornerStyle.SHARP, guarded.cornerStyle)
                    assertEquals(0.dp, guarded.panelRadius)
                    assertEquals(0.dp, guarded.controlRadius)
                    assertEquals(0.dp, guarded.titleCapRadius)
                    assertEquals(1.dp, guarded.borderWidth)
                    assertEquals(0.0f, guarded.titleLetterSpacingEm, 0.0001f)
                    assertEquals(RectangleShape, guarded.shape)
                    assertEquals(RectangleShape, guarded.actionButtonShape)
                    assertEquals(0.dp, guarded.elevation)
                    assertFalse(guarded.shadow.enabled)
                    assertFalse(guarded.isSweepDesk)
                    assertFalse(guarded.isGlassChrome)
                    assertFalse(guarded.showElbowBar)
                    assertFalse(guarded.elbowBadge.visible)
                }
            }
        }
    }

    @Test
    fun stargateCommandFloaterChromeResolvesCutCornerShapesAndTacticalFrameFlag() {
        val scheme = buildLinkpointColorScheme(Palettes.byKey("ink"), LayoutPacks.STARGATE)
        val extra = buildLinkpointExtraColors(Palettes.byKey("ink"), LayoutPacks.STARGATE, scheme)
        val look = LookResolver.resolve(LayoutPacks.STARGATE, scheme, extra)

        val expandedActive = look.resolveFloaterChrome(isActive = true, isShaded = false)
        val shadedActive = look.resolveFloaterChrome(isActive = true, isShaded = true)
        val expandedInactive = look.resolveFloaterChrome(isActive = false, isShaded = false)
        val shadedInactive = look.resolveFloaterChrome(isActive = false, isShaded = true)

        assertEquals(CutCornerShape(6.dp), expandedActive.shape)
        assertEquals(CutCornerShape(4.dp), shadedActive.shape)
        assertEquals(CutCornerShape(6.dp), expandedInactive.shape)
        assertEquals(CutCornerShape(4.dp), shadedInactive.shape)
        for (chrome in listOf(expandedActive, shadedActive, expandedInactive, shadedInactive)) {
            assertEquals(CutCornerShape(4.dp), chrome.actionButtonShape)
            assertEquals(1.25.dp, chrome.borderWidth)
            assertTrue("Stargate floater must enable tactical frame", chrome.isStargateTacticalFrame)
            assertFalse("Stargate floater must not enable Cyberpunk corner ticks", chrome.isCyberpunkCornerTicksFrame)
            assertFalse("Stargate floater must not be LCARS sweep desk", chrome.isSweepDesk)
            assertFalse("Stargate floater must not show LCARS elbow badge", chrome.elbowBadge.visible)
            assertFalse("Stargate floater must not be bevel frame", chrome.isBevelFrame)
        }

        val cyberpunkScheme = buildLinkpointColorScheme(Palettes.byKey("ink"), LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(Palettes.byKey("ink"), LayoutPacks.CYBERPUNK, cyberpunkScheme)
        val cyberpunkLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberpunkScheme, cyberpunkExtra)
        val cyberpunkExpanded = cyberpunkLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val cyberpunkShaded = cyberpunkLook.resolveFloaterChrome(isActive = true, isShaded = true)
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, cyberpunkLook.chamferMode)
        assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, look.chamferMode)
        assertEquals(ChamferMode.NONE, LayoutPacks.POLISHED.chamferMode)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkExpanded.shape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkShaded.shape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkExpanded.actionButtonShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkShaded.actionButtonShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.cardShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.panelShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.tileShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.feedShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.buttonShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.badgeShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.navIndicatorShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.inputShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.progressTrackShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.controlTrackShape)
        assertEquals(cyberpunkChamferShape(3.dp), cyberpunkLook.controlThumbShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.checkboxShape)
        assertEquals(cyberpunkChamferShape(5.dp), cyberpunkLook.radioShape)
        assertEquals(cyberpunkChamferShape(6.dp), cyberpunkLook.avatarClipShape)
        assertEquals(CutCornerShape(6.dp), look.cardShape)
        assertEquals(CutCornerShape(8.dp), look.panelShape)
        assertEquals(CutCornerShape(5.dp), look.tileShape)
        assertEquals(CutCornerShape(6.dp), look.feedShape)
        assertEquals(CutCornerShape(4.dp), look.buttonShape)
        assertEquals(CutCornerShape(4.dp), look.badgeShape)
        assertEquals(CutCornerShape(4.dp), look.navIndicatorShape)
        assertEquals(CutCornerShape(4.dp), look.inputShape)
        assertEquals(CutCornerShape(4.dp), look.progressTrackShape)
        assertEquals(CutCornerShape(4.dp), look.controlTrackShape)
        assertEquals(CutCornerShape(3.dp), look.controlThumbShape)
        assertEquals(CutCornerShape(4.dp), look.checkboxShape)
        assertEquals(CutCornerShape(5.dp), look.radioShape)
        assertEquals(CutCornerShape(6.dp), look.avatarClipShape)
        assertEquals(1.25.dp, cyberpunkExpanded.borderWidth)
        assertEquals(1.25.dp, cyberpunkShaded.borderWidth)
        assertTrue(cyberpunkExpanded.isCyberpunkCornerTicksFrame)
        assertTrue(cyberpunkShaded.isCyberpunkCornerTicksFrame)
        assertFalse(cyberpunkExpanded.isStargateTacticalFrame)
        assertFalse(cyberpunkShaded.isStargateTacticalFrame)
    }

    @Test
    fun compactBoxPackResolvesElevatedSurfacesAndNeutralDividerWithoutRegressingTerminalOrBrutalist() {
        for (palette in Palettes.ALL) {
            // Compact Dock: mixed-case rounded CardStyle.BOX with ShadowPolicy.ELEVATED
            val compactCs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
            val compactExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT)
            val compactLook = LookResolver.resolve(LayoutPacks.COMPACT, compactCs, compactExtra)
            assertEquals("compact cardElevation must be 2.dp for ${palette.key}", 2.dp, compactLook.cardElevation)
            assertTrue("compact cardElevation must be > 0.dp for ${palette.key}", compactLook.cardElevation > 0.dp)
            assertEquals("compact tileSurface must use surfaceContainer for ${palette.key}", compactCs.surfaceContainer, compactLook.tileSurface)
            if (compactCs.surfaceContainer != compactCs.background) {
                assertTrue("compact tileSurface must separate from background for ${palette.key}", compactLook.tileSurface != compactCs.background)
            }
            assertEquals("compact sectionSurface must use surfaceContainerLow for ${palette.key}", compactCs.surfaceContainerLow, compactLook.sectionSurface)
            if (compactCs.surfaceContainerLow != compactCs.background) {
                assertTrue("compact sectionSurface must separate from background for ${palette.key}", compactLook.sectionSurface != compactCs.background)
            }
            assertEquals(
                "compact panelSurface must use surfaceContainer at 0.95 alpha for ${palette.key}",
                compactCs.surfaceContainer.copy(alpha = 0.95f),
                compactLook.panelSurface,
            )
            if (compactCs.surfaceContainer != compactCs.background) {
                assertTrue(
                    "compact panelSurface must separate from background for ${palette.key}",
                    compactLook.panelSurface.copy(alpha = 1f) != compactCs.background,
                )
            }
            assertEquals(
                "compact chipInactiveContainer must use surfaceContainerHigh for ${palette.key}",
                compactCs.surfaceContainerHigh,
                compactLook.chipInactiveContainer,
            )
            if (compactCs.surfaceContainerHigh != compactCs.background) {
                assertTrue(
                    "compact chipInactiveContainer must separate from background for ${palette.key}",
                    compactLook.chipInactiveContainer != compactCs.background,
                )
            }
            assertEquals(
                "compact inputContainer must use surfaceContainerLow for ${palette.key}",
                compactCs.surfaceContainerLow,
                compactLook.inputContainer,
            )
            if (compactCs.surfaceContainerLow != compactCs.background) {
                assertTrue(
                    "compact inputContainer must separate from background for ${palette.key}",
                    compactLook.inputContainer != compactCs.background,
                )
            }
            val expectedCompactDivider = ColorContrast.ensureMinContrast(
                compactCs.outlineVariant,
                compactLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "compact headerDividerColor must derive from outlineVariant for ${palette.key}",
                expectedCompactDivider,
                compactLook.headerDividerColor,
            )
            if (expectedCompactDivider != compactCs.primary) {
                assertTrue(
                    "compact headerDividerColor must not use colorScheme.primary for ${palette.key}",
                    compactLook.headerDividerColor != compactCs.primary,
                )
            }
            if (palette == Palettes.ALL.first()) {
                assertTrue("default palette compact tileSurface must separate from background", compactLook.tileSurface != compactCs.background)
                assertTrue("default palette compact sectionSurface must separate from background", compactLook.sectionSurface != compactCs.background)
                assertTrue("default palette compact panelSurface must separate from background", compactLook.panelSurface.copy(alpha = 1f) != compactCs.background)
                assertTrue("default palette compact chipInactiveContainer must separate from background", compactLook.chipInactiveContainer != compactCs.background)
                assertTrue("default palette compact inputContainer must separate from background", compactLook.inputContainer != compactCs.background)
                assertTrue("default palette compact headerDividerColor must not use primary", compactLook.headerDividerColor != compactCs.primary)
            }

            // Terminal: uppercase CardStyle.BOX keeps flat 0.dp elevation, background surfaces, and primary divider
            val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
            val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
            val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)
            assertEquals("terminal cardElevation must remain 0.dp for ${palette.key}", 0.dp, terminalLook.cardElevation)
            assertEquals("terminal tileSurface must remain background for ${palette.key}", terminalCs.background, terminalLook.tileSurface)
            assertEquals("terminal sectionSurface must remain background for ${palette.key}", terminalCs.background, terminalLook.sectionSurface)
            assertEquals(
                "terminal panelSurface must remain background at 0.95 alpha for ${palette.key}",
                terminalCs.background.copy(alpha = 0.95f),
                terminalLook.panelSurface,
            )
            assertEquals("terminal chipInactiveContainer must remain background for ${palette.key}", terminalCs.background, terminalLook.chipInactiveContainer)
            assertEquals("terminal inputContainer must remain background for ${palette.key}", terminalCs.background, terminalLook.inputContainer)
            val expectedTerminalDivider = ColorContrast.ensureMinContrast(
                terminalCs.primary,
                terminalLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "terminal headerDividerColor must remain derived from primary for ${palette.key}",
                expectedTerminalDivider,
                terminalLook.headerDividerColor,
            )

            // Brutalist: sharp uppercase CardStyle.BOX keeps flat 0.dp elevation, surfaceContainer surfaces, and outlineVariant divider
            val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
            val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
            assertEquals("brutalist cardElevation must remain 0.dp for ${palette.key}", 0.dp, brutalistLook.cardElevation)
            assertEquals("brutalist tileSurface must remain surfaceContainer for ${palette.key}", brutalistCs.surfaceContainer, brutalistLook.tileSurface)
            assertEquals("brutalist sectionSurface must remain surfaceContainer for ${palette.key}", brutalistCs.surfaceContainer, brutalistLook.sectionSurface)
            assertEquals(
                "brutalist panelSurface must remain opaque surfaceContainer for ${palette.key}",
                brutalistCs.surfaceContainer.copy(alpha = 1f),
                brutalistLook.panelSurface,
            )
            assertEquals(
                "brutalist viewportOverlaySurface must remain opaque surfaceContainer for ${palette.key}",
                brutalistCs.surfaceContainer.copy(alpha = 1f),
                brutalistLook.viewportOverlaySurface,
            )
            val brutalistFloaterChrome = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.BRUTALIST,
                colorScheme = brutalistCs,
                isActive = true,
                isShaded = false,
                highContrast = false,
            )
            assertEquals(
                "brutalist floater actionButtonAlpha must be 1.0f for ${palette.key}",
                1f,
                brutalistFloaterChrome.actionButtonAlpha,
                0.0001f,
            )
            val expectedBrutalistDivider = ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "brutalist headerDividerColor must derive from outlineVariant for ${palette.key}",
                expectedBrutalistDivider,
                brutalistLook.headerDividerColor,
            )
        }
    }

    @Test
    fun chromeProfileSeparatesBrutalistTerminalPipBoyAndCompactDock() {
        assertEquals(ChromeProfile.BRUTALIST, LookResolver.chromeProfileFor(LayoutPacks.BRUTALIST))
        assertEquals(ChromeProfile.TERMINAL_CRT, LookResolver.chromeProfileFor(LayoutPacks.TERMINAL))
        assertEquals(ChromeProfile.TERMINAL_CRT, LookResolver.chromeProfileFor(LayoutPacks.PIP_BOY))
        assertEquals(ChromeProfile.STANDARD, LookResolver.chromeProfileFor(LayoutPacks.COMPACT))

        val firstPalette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(firstPalette, pack)
            val extra = buildLinkpointExtraColors(firstPalette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            val expectedProfile = when (pack.navChrome) {
                NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> ChromeProfile.TERMINAL_CRT
                NavChrome.BRUTALIST -> ChromeProfile.BRUTALIST
                else -> ChromeProfile.STANDARD
            }
            assertEquals("${pack.key} chromeProfileFor", expectedProfile, LookResolver.chromeProfileFor(pack))
            assertEquals("${pack.key} resolved.chromeProfile", expectedProfile, resolved.chromeProfile)
        }

        for (palette in Palettes.ALL) {
            // Brutalist: unblended surfaceContainer header, WCAG-verified onSurface fg, opaque 1dp outlineVariant borders & divider
            val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
            val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
            val (brutalistHeaderFg, brutalistHeaderBg) = LookResolver.headerColorsFor(
                LayoutPacks.BRUTALIST,
                brutalistCs.primary,
                brutalistCs,
                brutalistExtra,
            )
            val expectedBrutalistBorderColor = ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(ChromeProfile.BRUTALIST, brutalistLook.chromeProfile)
            assertEquals("${palette.key} Brutalist header bg must be unblended surfaceContainer", brutalistCs.surfaceContainer, brutalistHeaderBg)
            assertEquals(brutalistHeaderBg, brutalistLook.headerBackground)
            assertEquals(
                ColorContrast.ensureMinContrast(brutalistCs.onSurface, brutalistCs.surfaceContainer, ColorContrast.WCAG_AA_TEXT),
                brutalistHeaderFg,
            )
            assertEquals(brutalistHeaderFg, brutalistLook.headerForeground)
            assertEquals(BorderStroke(1.dp, expectedBrutalistBorderColor), brutalistLook.cardBorder)
            assertEquals(brutalistLook.cardBorder, brutalistLook.panelBorder)
            assertEquals(1f, (brutalistLook.cardBorder?.brush as? SolidColor)?.value?.alpha ?: 0f, 0.001f)
            assertEquals(expectedBrutalistBorderColor, brutalistLook.headerDividerColor)
            assertEquals(0.dp, brutalistLook.cardElevation)
            assertEquals(RectangleShape, brutalistLook.cardShape)
            assertEquals(RectangleShape, brutalistLook.panelShape)

            // Terminal & Pip-Boy: retain 0.14f accent header wash and primary accent borders/dividers
            for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, cs, extra)
                val expectedBg = ColorContrast.blend(cs.background, cs.primary, 0.14f)
                val expectedFg = ColorContrast.ensureMinContrast(cs.primary, expectedBg, ColorContrast.WCAG_AA_TEXT)
                val expectedPrimaryBorder = ColorContrast.ensureMinContrast(
                    cs.primary,
                    resolved.cardContrastSurface,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertEquals(ChromeProfile.TERMINAL_CRT, resolved.chromeProfile)
                assertEquals("${palette.key} ${pack.key} headerBackground", expectedBg, resolved.headerBackground)
                assertEquals("${palette.key} ${pack.key} headerForeground", expectedFg, resolved.headerForeground)
                assertEquals(BorderStroke(pack.borderWidth.coerceAtLeast(1.dp), expectedPrimaryBorder), resolved.cardBorder)
                assertEquals(expectedPrimaryBorder, resolved.headerDividerColor)
            }

            // Compact Dock: STANDARD box profile with outlineVariant borders & divider
            val compactCs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
            val compactExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT)
            val compactLook = LookResolver.resolve(LayoutPacks.COMPACT, compactCs, compactExtra)
            val expectedCompactBorder = ColorContrast.ensureMinContrast(
                compactCs.outlineVariant,
                compactLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(ChromeProfile.STANDARD, compactLook.chromeProfile)
            assertEquals(compactCs.surfaceContainer, compactLook.headerBackground)
            assertEquals(BorderStroke(1.dp, expectedCompactBorder), compactLook.cardBorder)
            assertEquals(expectedCompactBorder, compactLook.headerDividerColor)
        }
    }

    @Test
    fun brutalistControlsAndSkinContractsEnforceCanonical1dpBorders() {
        assertEquals(1.dp, LayoutPacks.BRUTALIST.borderWidth)
        assertEquals(CardStyle.BOX, LayoutPacks.BRUTALIST.look.card)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
            val resolved = LookResolver.resolve(LayoutPacks.BRUTALIST, scheme, extra)
            assertEquals(
                "${palette.key} BRUTALIST controlBorderWidth must be 1.dp",
                1.dp,
                resolved.controlBorderWidth,
            )
            assertEquals(
                "${palette.key} Brutalist native control border width must match canonical 1.dp without a 2.dp floor",
                1.dp,
                resolveBrutalistControlBorderWidth(resolved),
            )
        }

        val root = loadSkinContractsRoot()
        val navBrutalist = root.getValue("navChrome").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "BRUTALIST" }
        val chromeEnums = root.getValue("chromeEnums").jsonObject
        val headerBrutalist = chromeEnums.getValue("LoginHeaderStyle").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "BRUTALIST_BLOCK" }
        val previewBrutalist = chromeEnums.getValue("PreviewCardChrome").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "BRUTALIST_FRAME" }

        val brutalistDescriptions = mapOf(
            "navChrome.BRUTALIST" to navBrutalist.getValue("description").jsonPrimitive.content,
            "chromeEnums.LoginHeaderStyle.BRUTALIST_BLOCK" to headerBrutalist.getValue("description").jsonPrimitive.content,
            "chromeEnums.PreviewCardChrome.BRUTALIST_FRAME" to previewBrutalist.getValue("description").jsonPrimitive.content,
        )
        for ((entryName, description) in brutalistDescriptions) {
            val normalized = description.lowercase()
            assertTrue("$entryName must describe 1dp borders: '$description'", "1dp" in normalized)
            assertFalse("$entryName must not describe thick borders: '$description'", "thick" in normalized)
            assertFalse("$entryName must not describe heavy borders: '$description'", "heavy" in normalized)
        }
    }

    @Test
    fun brutalistTypographyKeepsBodyStylesOnSansSerifInStandardAndLargeTypeModes() {
        assertEquals(PackFontRegistry.MONOSPACE, LayoutPacks.BRUTALIST.displayFontFamily)
        assertEquals(PackFontRegistry.SANS_SERIF, LayoutPacks.BRUTALIST.bodyFontFamily)
        assertEquals(0.0f, LayoutPacks.BRUTALIST.headerLetterSpacing, 0.0f)

        for (largeType in listOf(false, true)) {
            val typography = LayoutPacks.typographyFor(
                pack = LayoutPacks.BRUTALIST,
                largeTypeEnabled = largeType,
            )
            assertEquals("BRUTALIST bodyLarge (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.bodyLarge.fontFamily)
            assertEquals("BRUTALIST bodyMedium (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.bodyMedium.fontFamily)
            assertEquals("BRUTALIST bodySmall (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.bodySmall.fontFamily)
            assertEquals("BRUTALIST labelMedium (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.labelMedium.fontFamily)
            assertEquals("BRUTALIST labelSmall (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.labelSmall.fontFamily)

            assertEquals("BRUTALIST displayLarge (largeType=$largeType)", PackFontRegistry.MONOSPACE, typography.displayLarge.fontFamily)
            assertEquals("BRUTALIST titleMedium (largeType=$largeType)", PackFontRegistry.MONOSPACE, typography.titleMedium.fontFamily)
            assertEquals("BRUTALIST labelLarge (largeType=$largeType)", PackFontRegistry.MONOSPACE, typography.labelLarge.fontFamily)
        }
    }

    @Test
    fun flatWireframeOverlayElevationCentralizedAcrossAll21LayoutPacks() {
        val palette = Palettes.ALL.first()
        val expectedFlatWireframeKeys = setOf(
            LayoutPacks.TERMINAL.key,
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.METRO.key,
        )
        val expectedWireframeHudKeys = setOf(LayoutPacks.TERMINAL.key, LayoutPacks.BRUTALIST.key)
        val expectedFlatOverlayKeys = setOf(
            LayoutPacks.TERMINAL.key,
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.METRO.key,
            LayoutPacks.SWISS.key,
        )

        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val expectedFlatWireframe = pack.key in expectedFlatWireframeKeys
            val expectedWireframeHud = pack.key in expectedWireframeHudKeys
            val expectedFlatOverlay = pack.key in expectedFlatOverlayKeys

            assertEquals("${pack.key} isFlatWireframeOverlay", expectedFlatWireframe, LookResolver.isFlatWireframeOverlay(pack))
            assertEquals("${pack.key} usesWireframeHudChrome", expectedWireframeHud, LookResolver.usesWireframeHudChrome(pack))
            assertEquals("${pack.key} isFlatOverlayChrome", expectedFlatOverlay, LookResolver.isFlatOverlayChrome(pack))
            assertEquals(
                "${pack.key} hudChipActiveCueThicknessFor must match resolved hudChipActiveBorderWidth",
                look.hudChipActiveBorderWidth,
                LookResolver.hudChipActiveCueThicknessFor(pack.navChrome),
            )
            if (pack == LayoutPacks.SWISS) {
                assertEquals("${pack.key} active HUD chip border width must remain 2.dp", 2.dp, look.hudChipActiveBorderWidth)
            }
            if (pack == LayoutPacks.RULE_RAIL) {
                assertEquals("${pack.key} active HUD chip border width must align to 1.dp hairline", 1.dp, look.hudChipActiveBorderWidth)
                val highContrastLook = LookResolver.resolve(
                    pack,
                    scheme,
                    extra,
                    palette.effects,
                    palette.desktopAdaptation,
                    highContrast = true,
                )
                assertEquals(
                    "${pack.key} high-contrast active HUD chip border width must preserve 2.dp floor",
                    2.dp,
                    highContrastLook.hudChipActiveBorderWidth,
                )
            }
            assertEquals("${pack.key} resolved.flatOverlayChrome", expectedFlatOverlay, look.flatOverlayChrome)
            val expectedOverlayShadowPolicy = if (expectedFlatOverlay) ShadowPolicy.NONE else pack.shadowPolicy
            assertEquals(
                "${pack.key} overlayShadowPolicyFor",
                expectedOverlayShadowPolicy,
                LookResolver.overlayShadowPolicyFor(pack),
            )
            assertEquals(
                "${pack.key} resolved.overlayShadowPolicy",
                expectedOverlayShadowPolicy,
                look.overlayShadowPolicy,
            )

            val dropdown = resolveThemedDropdownContainerStyle(look)
            val snackbar = resolveLinkpointSnackbarStyle(look, scheme)
            val hudShadow = resolveDesktopCameraHudShadowElevation(pack.cameraHud, flatOverlayChrome = look.flatOverlayChrome)
            val activeFloater = look.resolveFloaterChrome(isActive = true, isShaded = false)
            val inactiveFloater = look.resolveFloaterChrome(isActive = false, isShaded = false)

            if (expectedFlatOverlay) {
                assertEquals("${pack.key} dropdown tonal must be 0.dp", 0.dp, dropdown.tonalElevation)
                assertEquals("${pack.key} dropdown shadow must be 0.dp", 0.dp, dropdown.shadowElevation)
                assertNotNull("${pack.key} dropdown must retain border", dropdown.border)
                assertEquals("${pack.key} dropdown border width must be 1.dp", 1.dp, dropdown.border?.width)
                assertEquals("${pack.key} snackbar elevation must be 0.dp", 0.dp, snackbar.elevation)
                assertNotNull("${pack.key} snackbar must retain border", snackbar.border)
                assertEquals("${pack.key} camera HUD shadow must be 0.dp", 0.dp, hudShadow)
                assertEquals("${pack.key} active floater elevation must be 0.dp", 0.dp, activeFloater.elevation)
                assertEquals("${pack.key} inactive floater elevation must be 0.dp", 0.dp, inactiveFloater.elevation)
                assertEquals("${pack.key} active floater shadow must be NONE", DesktopShadowSpec.NONE, activeFloater.shadow)
                assertEquals("${pack.key} inactive floater shadow must be NONE", DesktopShadowSpec.NONE, inactiveFloater.shadow)
                assertNotNull("${pack.key} active floater must retain border", activeFloater.border)
                assertEquals("${pack.key} active floater border width must be 1.dp", 1.dp, activeFloater.borderWidth)
                assertNotNull("${pack.key} inactive floater must retain border", inactiveFloater.border)
                assertEquals("${pack.key} inactive floater border width must be 1.dp", 1.dp, inactiveFloater.borderWidth)
            } else if (pack.shadowPolicy == ShadowPolicy.ELEVATED) {
                assertTrue("${pack.key} elevated dropdown must preserve non-zero shadow", dropdown.shadowElevation > 0.dp)
                assertTrue("${pack.key} elevated snackbar must preserve >= 6.dp elevation", snackbar.elevation >= 6.dp)
                assertTrue("${pack.key} active floater elevation must remain > 0.dp", activeFloater.elevation > 0.dp)
                assertTrue("${pack.key} inactive floater elevation must remain > 0.dp", inactiveFloater.elevation > 0.dp)
                assertTrue(
                    "${pack.key} active floater elevation (${activeFloater.elevation}) must exceed inactive (${inactiveFloater.elevation})",
                    activeFloater.elevation > inactiveFloater.elevation,
                )
                assertTrue("${pack.key} active floater must preserve enabled shadow", activeFloater.shadow.enabled)
                assertTrue("${pack.key} inactive floater must preserve enabled shadow", inactiveFloater.shadow.enabled)
                if (pack == LayoutPacks.RULE_RAIL) {
                    val expectedWindowShadow = LayoutPacks.RULE_RAIL.desktopAdaptation.windowChrome.shadow
                    val expectedCameraHudShadow = LayoutPacks.RULE_RAIL.desktopAdaptation.cameraHud.shadow
                    val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(
                        desktopAdaptation = look.desktopAdaptation,
                        isSharpBevel = LookResolver.isSharpBevel(pack),
                        flatOverlayChrome = look.flatOverlayChrome,
                        isChamfer = look.look.card == CardStyle.CHAMFER,
                    )
                    val modalElevation = chromeElevationFor(
                        shadowPolicy = look.overlayShadowPolicy,
                        elevatedShadow = 12.dp,
                        bevelShadow = 3.dp,
                        flatOverlayChrome = look.flatOverlayChrome,
                    )
                    assertEquals("RULE_RAIL inline CardStyle.RULE card elevation must stay 0.dp", 0.dp, look.cardElevation)
                    assertTrue("RULE_RAIL chromeShadowElevation must be > 0.dp", look.chromeShadowElevation > 0.dp)
                    assertTrue("RULE_RAIL overlayShadowElevation must be > 0.dp", look.overlayShadowElevation > 0.dp)
                    assertEquals(
                        "RULE_RAIL dropdown shadow must match overlayShadowElevation",
                        look.overlayShadowElevation,
                        dropdown.shadowElevation,
                    )
                    assertEquals("RULE_RAIL active floater must keep RectangleShape", RectangleShape, activeFloater.shape)
                    assertEquals("RULE_RAIL inactive floater must keep RectangleShape", RectangleShape, inactiveFloater.shape)
                    assertEquals("RULE_RAIL active floater shadow must match ART_DECO_DESKTOP_ADAPTATION", expectedWindowShadow, activeFloater.shadow)
                    assertTrue(
                        "RULE_RAIL inactive floater shadow blur (${inactiveFloater.shadow.blurRadius}) must be dimmed below active (${expectedWindowShadow.blurRadius})",
                        inactiveFloater.shadow.blurRadius < expectedWindowShadow.blurRadius,
                    )
                    assertEquals("RULE_RAIL camera HUD shadow must match ART_DECO_DESKTOP_ADAPTATION", expectedCameraHudShadow, cameraHudChrome.shadow)
                    assertTrue("RULE_RAIL camera HUD shadowElevation must be > 0.dp", cameraHudChrome.shadowElevation > 0.dp)
                    assertTrue("RULE_RAIL camera HUD helper shadow must be > 0.dp", hudShadow > 0.dp)
                    assertTrue("RULE_RAIL modal chromeElevationFor shadow must be > 0.dp", modalElevation.shadow > 0.dp)
                }
            }
        }
    }

    @Test
    fun ruleRailSeparatesChromeAndOverlayShadowsFromFlatCardsAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, cs)
            val look = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra)
            assertEquals("${palette.key} RULE_RAIL cardElevation must stay 0.dp", 0.dp, look.cardElevation)
            assertTrue("${palette.key} RULE_RAIL chromeShadowElevation must be > 0.dp", look.chromeShadowElevation > 0.dp)
            assertTrue("${palette.key} RULE_RAIL overlayShadowElevation must be > 0.dp", look.overlayShadowElevation > 0.dp)
        }
    }

    @Test
    fun linearProgressStyleUsesButtCapsAndSuppressesStopIndicatorForRectangleTracks() {
        val palette = Palettes.ALL.first()
        var rectangleCount = 0
        var chamferedCount = 0
        var roundedCount = 0

        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val style = resolveThemedLinearProgressStyle(look.progressTrackShape)

            if (look.progressTrackShape == RectangleShape || look.progressTrackShape is CutCornerShape) {
                if (look.progressTrackShape == RectangleShape) {
                    rectangleCount++
                } else {
                    chamferedCount++
                }
                assertEquals("${pack.key} angular progress track must use StrokeCap.Butt", StrokeCap.Butt, style.strokeCap)
                assertEquals("${pack.key} angular progress track must use 0.dp gap", 0.dp, style.gapSize)
                assertTrue("${pack.key} angular progress track must suppress stop indicator", style.suppressStopIndicator)
            } else {
                if (look.progressTrackShape is RoundedCornerShape) {
                    roundedCount++
                }
                assertEquals(
                    "${pack.key} rounded progress track must keep Material 3 stroke cap",
                    ProgressIndicatorDefaults.LinearStrokeCap,
                    style.strokeCap,
                )
                assertNull(
                    "${pack.key} rounded progress track must keep Material 3 default gap size",
                    style.gapSize,
                )
                assertFalse(
                    "${pack.key} rounded progress track must preserve Material 3 stop indicator",
                    style.suppressStopIndicator,
                )
            }
        }

        assertTrue("Expected at least one RectangleShape progress track pack", rectangleCount > 0)
        assertTrue("Expected at least one CutCornerShape progress track pack", chamferedCount > 0)
        assertTrue("Expected at least one RoundedCornerShape progress track pack", roundedCount > 0)

        val swissScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, swissScheme)
        val swissLook = LookResolver.resolve(LayoutPacks.SWISS, swissScheme, swissExtra, palette.effects, palette.desktopAdaptation)
        assertEquals(RectangleShape, swissLook.progressTrackShape)
        val swissStyle = resolveThemedLinearProgressStyle(swissLook.progressTrackShape)
        assertEquals(StrokeCap.Butt, swissStyle.strokeCap)
        assertEquals(0.dp, swissStyle.gapSize)
        assertTrue(swissStyle.suppressStopIndicator)

        val cyberpunkScheme = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, cyberpunkScheme)
        val cyberpunkLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberpunkScheme, cyberpunkExtra, palette.effects, palette.desktopAdaptation)
        assertTrue("CYBERPUNK progressTrackShape must be CutCornerShape", cyberpunkLook.progressTrackShape is CutCornerShape)
        val cyberpunkStyle = resolveThemedLinearProgressStyle(cyberpunkLook.progressTrackShape)
        assertEquals(StrokeCap.Butt, cyberpunkStyle.strokeCap)
        assertEquals(0.dp, cyberpunkStyle.gapSize)
        assertTrue(cyberpunkStyle.suppressStopIndicator)

        val customChamferStyle = resolveThemedLinearProgressStyle(CutCornerShape(8.dp))
        assertEquals(StrokeCap.Butt, customChamferStyle.strokeCap)
        assertEquals(0.dp, customChamferStyle.gapSize)
        assertTrue(customChamferStyle.suppressStopIndicator)
    }

    @Test
    fun metroDesktopChromePreservesSharpFlatShadowFreeContractAcrossAllPalettes() {
        val metro = LayoutPacks.METRO
        val expectedDa = requireNotNull(Palettes.byKey("metro").desktopAdaptation)

        assertTrue("METRO must resolve isFlatWireframeOverlay = true", LookResolver.isFlatWireframeOverlay(metro))
        assertFalse("METRO must keep usesWireframeHudChrome = false for TOP_PIVOT HUD chips", LookResolver.usesWireframeHudChrome(metro))

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metro)
            val extra = buildLinkpointExtraColors(palette, metro, scheme)
            val look = LookResolver.resolve(metro, scheme, extra, palette.effects, palette.desktopAdaptation)

            assertEquals("METRO/${palette.key} must preserve canonical desktopAdaptation", expectedDa, look.desktopAdaptation)
            assertTrue("METRO/${palette.key} must set flatOverlayChrome = true", look.flatOverlayChrome)
            assertEquals("METRO/${palette.key} must retain TOP_PIVOT 3.dp HUD chip cue", 3.dp, look.hudChipActiveBorderWidth)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "METRO/${palette.key} active=$isActive shaded=$isShaded"
                    assertEquals("$tag shape must be RectangleShape", RectangleShape, chrome.shape)
                    assertEquals("$tag elevation must be 0.dp", 0.dp, chrome.elevation)
                    assertEquals("$tag shadow must be DesktopShadowSpec.NONE", DesktopShadowSpec.NONE, chrome.shadow)
                    assertEquals("$tag headerStyle must be FLAT", DesktopHeaderStyle.FLAT, chrome.headerStyle)
                    assertEquals("$tag cornerStyle must be SHARP", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                    assertEquals("$tag actionButtonShape must be RectangleShape", RectangleShape, chrome.actionButtonShape)
                    val border = chrome.border
                    assertNotNull("$tag must retain WCAG AA contrast border", border)
                    assertTrue("$tag border width must be >= 1.dp", border!!.width >= 1.dp)
                    val borderColor = (border.brush as androidx.compose.ui.graphics.SolidColor).value
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderColor,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = look.desktopAdaptation,
                isSharpBevel = false,
                flatOverlayChrome = look.flatOverlayChrome,
            )
            assertEquals("METRO/${palette.key} cameraHud panelRadius must be 0.dp", 0.dp, hudChrome.panelRadius)
            assertEquals("METRO/${palette.key} cameraHud buttonRadius must be 0.dp", 0.dp, hudChrome.buttonRadius)
            assertEquals("METRO/${palette.key} cameraHud panelShape must be RectangleShape", RectangleShape, hudChrome.panelShape)
            assertEquals("METRO/${palette.key} cameraHud buttonShape must be RectangleShape", RectangleShape, hudChrome.buttonShape)
            assertEquals("METRO/${palette.key} cameraHud shadow must be NONE", DesktopShadowSpec.NONE, hudChrome.shadow)
            assertEquals("METRO/${palette.key} cameraHud shadowElevation must be 0.dp", 0.dp, hudChrome.shadowElevation)

            val menuBar = LookResolver.resolveDesktopMenuBarChrome(desktopAdaptation = look.desktopAdaptation)
            assertEquals("METRO/${palette.key} menuBar textTransform must be LOWERCASE", DesktopTextTransform.LOWERCASE, menuBar.textTransform)
            assertEquals("METRO/${palette.key} menuBar controlShape must be RectangleShape", RectangleShape, menuBar.controlShape)
            assertEquals("METRO/${palette.key} menuBar dropdownShape must be RectangleShape", RectangleShape, menuBar.dropdownShape)
            assertEquals("METRO/${palette.key} menuBar dropdownShadowElevation must be 0.dp", 0.dp, menuBar.dropdownShadowElevation)

            val taskbar = LookResolver.resolveDesktopTaskbarChrome(desktopAdaptation = look.desktopAdaptation)
            assertEquals("METRO/${palette.key} taskbar buttonShape must be RectangleShape", RectangleShape, taskbar.buttonShape)
            assertEquals("METRO/${palette.key} taskbar quickChatShape must be RectangleShape", RectangleShape, taskbar.quickChatShape)
        }
    }

    @Test
    fun allElevenSharpPacksResolveNonCircularStatusIndicatorAndSwatchShapesWhileRoundedPacksKeepCircleShape() {
        val palette = Palettes.ALL.first()
        val sharpPacks = LayoutPacks.ALL.filter { it.cornerProfile == CornerProfile.SHARP }
        val nonSharpPacks = LayoutPacks.ALL.filter { it.cornerProfile != CornerProfile.SHARP }

        assertEquals(
            "Expected 11 CornerProfile.SHARP canonical layout packs",
            11,
            sharpPacks.size,
        )
        assertEquals(
            "Expected 10 non-SHARP canonical layout packs",
            10,
            nonSharpPacks.size,
        )

        for (pack in sharpPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve hudStatusIndicatorShape to CircleShape",
                CircleShape,
                resolved.hudStatusIndicatorShape,
            )
            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve hudStatusIndicatorShape to pill RoundedCornerShape(999.dp)",
                RoundedCornerShape(999.dp),
                resolved.hudStatusIndicatorShape,
            )
            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve swatchShape to CircleShape",
                CircleShape,
                resolved.swatchShape,
            )
            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve swatchShape to pill RoundedCornerShape(999.dp)",
                RoundedCornerShape(999.dp),
                resolved.swatchShape,
            )

            when {
                pack.look.card == CardStyle.CHAMFER -> {
                    assertTrue(
                        "Chamfer sharp pack ${pack.key} hudStatusIndicatorShape must be CutCornerShape, was ${resolved.hudStatusIndicatorShape}",
                        resolved.hudStatusIndicatorShape is CutCornerShape,
                    )
                    assertTrue(
                        "Chamfer sharp pack ${pack.key} swatchShape must be CutCornerShape, was ${resolved.swatchShape}",
                        resolved.swatchShape is CutCornerShape,
                    )
                }

                pack.cornerSmall == 0.dp -> {
                    assertEquals(
                        "Zero-corner sharp pack ${pack.key} hudStatusIndicatorShape must be RectangleShape",
                        RectangleShape,
                        resolved.hudStatusIndicatorShape,
                    )
                    assertEquals(
                        "Zero-corner sharp pack ${pack.key} swatchShape must be RectangleShape",
                        RectangleShape,
                        resolved.swatchShape,
                    )
                }

                else -> {
                    assertEquals(
                        "Small-radius sharp pack ${pack.key} hudStatusIndicatorShape must cap at 2.dp",
                        RoundedCornerShape(pack.cornerSmall.coerceAtMost(2.dp)),
                        resolved.hudStatusIndicatorShape,
                    )
                    assertEquals(
                        "Small-radius sharp pack ${pack.key} swatchShape must match badgeShape",
                        resolved.badgeShape,
                        resolved.swatchShape,
                    )
                }
            }
        }

        for (pack in nonSharpPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            assertEquals(
                "Non-sharp pack ${pack.key} must preserve CircleShape for hudStatusIndicatorShape",
                CircleShape,
                resolved.hudStatusIndicatorShape,
            )
            assertEquals(
                "Non-sharp pack ${pack.key} must preserve CircleShape for swatchShape",
                CircleShape,
                resolved.swatchShape,
            )
        }
    }

    @Test
    fun resolveFloaterChromeMacAquaEnforcesTokensAndContrastAcrossAllPalettes() {
        val pack = CanonicalLayoutPacks.MAC_AQUA
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val resolvedLook = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val pinstripeBase = scheme.surfaceContainerHigh
            val pinstripeStripe = ColorContrast.compositeOver(
                foreground = scheme.onSurface.copy(alpha = 0.10f),
                background = pinstripeBase,
            )

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "${palette.key}/mac_aqua active=$isActive shaded=$isShaded"
                    assertTrue("$tag must enable isMacAquaChrome", chrome.isMacAquaChrome)
                    assertFalse("$tag must not be glass chrome", chrome.isGlassChrome)
                    assertFalse("$tag must not be bevel frame", chrome.isBevelFrame)
                    assertEquals("$tag must use TRAFFIC_LIGHT action style", FloaterActionButtonStyle.TRAFFIC_LIGHT, chrome.actionButtonStyle)
                    assertEquals("$tag must use porcelain surfaceContainerLowest body", scheme.surfaceContainerLowest, chrome.windowSurface)
                    val expectedShape = RoundedCornerShape(if (isShaded) pack.cornerSmall else pack.cornerMedium)
                    assertEquals("$tag shape", expectedShape, chrome.shape)
                    assertEquals(
                        "$tag titleBarBackground",
                        if (isActive) scheme.surfaceContainerHigh else scheme.surfaceContainer,
                        chrome.titleBarBackground,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on titleBarBackground",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on pinstripeBase",
                        chrome.titleBarForeground,
                        pinstripeBase,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on pinstripeStripe",
                        chrome.titleBarForeground,
                        pinstripeStripe,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderBrush = chrome.border?.brush as? SolidColor
                    assertNotNull("$tag must emit solid border", borderBrush)
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderBrush!!.value,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }
}

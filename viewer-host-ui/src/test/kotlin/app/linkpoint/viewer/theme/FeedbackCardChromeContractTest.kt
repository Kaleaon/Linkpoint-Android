package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.ui.NotificationAlertSeverity
import app.linkpoint.viewer.ui.resolveNotificationCardSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM contract tests verifying [resolveFeedbackCardChrome] and wireframe feedback /
 * notification card chrome across all 64 canonical palettes and all layout packs.
 */
class FeedbackCardChromeContractTest {

    private fun solidBorderColor(border: androidx.compose.foundation.BorderStroke, label: String): Color {
        val brush = border.brush
        assertTrue("$label: expected SolidColor border brush", brush is SolidColor)
        return (brush as SolidColor).value
    }

    private fun assertMinContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val effectiveBg = if (bg.alpha < 1f) ColorContrast.compositeOver(bg, ColorContrast.BLACK) else bg
        val ratio = ColorContrast.compositedContrastRatio(fg, effectiveBg)
        assertTrue(
            "$label: contrast %.2f:1 < required %.1f:1 (fg=%s, bg=%s)".format(ratio, minRatio, fg, effectiveBg),
            ratio >= minRatio - 0.01,
        )
    }

    @Test
    fun brutalistFeedbackCardChromeEnforcesOpaque1dpBordersIconBoxAndMonoUppercaseHeadersAcrossAll64Palettes() {
        val pack = LayoutPacks.BRUTALIST
        val baseTitleStyle = TextStyle(fontSize = 14.sp, fontFamily = FontFamily.SansSerif)

        for (highContrast in listOf(false, true)) {
            val expectedBorderWidth = if (highContrast) 2.dp else 1.dp
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)

                assertEquals(ChromeProfile.BRUTALIST, look.chromeProfile)
                assertEquals(expectedBorderWidth, look.controlBorderWidth)

                val cases = listOf(
                    Triple("active_error", cs.error, cs.subtleContainerTint(ContainerTone.ERROR, highContrast = highContrast)),
                    Triple("active_banner_error", cs.error, cs.errorContainer),
                    Triple("active_banner_success", cs.primary, cs.primaryContainer),
                    Triple("active_offline_warn", extra.warn, null),
                    Triple("active_ok", extra.ok, null),
                    Triple("inactive_empty", cs.primary, null),
                    Triple("inactive_stale", cs.onSurfaceVariant, null),
                )

                for ((caseName, accent, containerColor) in cases) {
                    val isActive = caseName.startsWith("active_")
                    val tag = "${palette.key}[hc=$highContrast]/$caseName"
                    val chrome = resolveFeedbackCardChrome(
                        look = look,
                        colorScheme = cs,
                        accentColor = accent,
                        isActive = isActive,
                        containerColor = containerColor,
                        nonBrutalistBorderColor = accent.copy(alpha = 0.45f),
                        nonBrutalistBorderWidth = 0.5.dp,
                        baseTitleStyle = baseTitleStyle,
                    )

                    val border = assertNotNull("$tag: Brutalist card border must be non-null", chrome.border)
                        .let { chrome.border!! }
                    assertEquals("$tag: card border width", expectedBorderWidth, border.width)
                    val borderColor = solidBorderColor(border, "$tag cardBorder")
                    assertEquals("$tag: card border must be opaque", 1.0f, borderColor.alpha, 0.0001f)
                    if (containerColor != null) {
                        val effectiveContainer = ColorContrast.compositeOver(containerColor, look.cardContrastSurface)
                        assertMinContrast("$tag card border vs container", borderColor, effectiveContainer, chromeFloor)
                    } else {
                        assertMinContrast("$tag card border vs cardContrastSurface", borderColor, look.cardContrastSurface, chromeFloor)
                    }

                    assertEquals("$tag: icon box fill must be opaque", 1.0f, chrome.iconBoxContainerColor.alpha, 0.0001f)
                    val iconBoxBorder = assertNotNull("$tag: Brutalist icon box border must be non-null", chrome.iconBoxBorder)
                        .let { chrome.iconBoxBorder!! }
                    assertEquals("$tag: icon box border width", expectedBorderWidth, iconBoxBorder.width)
                    val iconBoxBorderColor = solidBorderColor(iconBoxBorder, "$tag iconBoxBorder")
                    assertEquals("$tag: icon box border must be opaque", 1.0f, iconBoxBorderColor.alpha, 0.0001f)
                    assertMinContrast(
                        "$tag icon box border vs iconBoxContainerColor",
                        iconBoxBorderColor,
                        chrome.iconBoxContainerColor,
                        chromeFloor,
                    )

                    assertEquals("$tag: icon tint must be opaque", 1.0f, chrome.iconTint.alpha, 0.0001f)
                    assertMinContrast(
                        "$tag icon tint vs iconBoxContainerColor",
                        chrome.iconTint,
                        chrome.iconBoxContainerColor,
                        textFloor,
                    )

                    assertEquals("$tag: header font family", look.monoFontFamily, chrome.headerTitleStyle.fontFamily)
                    assertEquals("$tag: header letter spacing", look.headerLetterSpacing.sp, chrome.headerTitleStyle.letterSpacing)
                    assertEquals("$tag: header title formatting", "REGION OFFLINE", chrome.formatTitle("Region Offline"))
                }
            }
        }
    }

    @Test
    fun brutalistNotificationCardSurfaceStyleEnforcesOpaque1dpBordersForAllStatesAcrossAll64Palettes() {
        val pack = LayoutPacks.BRUTALIST

        for (highContrast in listOf(false, true)) {
            val expectedBorderWidth = if (highContrast) 2.dp else 1.dp
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)

                val states = listOf(
                    NotificationStateCase("active_caution", isActive = true, isUnread = true, isCaution = true, severity = NotificationAlertSeverity.CRITICAL),
                    NotificationStateCase("active_critical", isActive = true, isUnread = true, isCaution = false, severity = NotificationAlertSeverity.CRITICAL),
                    NotificationStateCase("active_warning", isActive = true, isUnread = true, isCaution = false, severity = NotificationAlertSeverity.WARNING),
                    NotificationStateCase("active_success", isActive = true, isUnread = false, isCaution = false, severity = NotificationAlertSeverity.SUCCESS),
                    NotificationStateCase("active_info", isActive = true, isUnread = false, isCaution = false, severity = NotificationAlertSeverity.INFO),
                    NotificationStateCase("active_unread_neutral", isActive = true, isUnread = true, isCaution = false, severity = null),
                    NotificationStateCase("inactive_unread", isActive = false, isUnread = true, isCaution = false, severity = NotificationAlertSeverity.WARNING),
                    NotificationStateCase("inactive_read", isActive = false, isUnread = false, isCaution = false, severity = null),
                )

                for (state in states) {
                    val tag = "${palette.key}[hc=$highContrast]/${state.name}"
                    val style = resolveNotificationCardSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        isActive = state.isActive,
                        isUnread = state.isUnread,
                        isCautionCard = state.isCaution,
                        alertSeverity = state.severity,
                        successColor = extra.ok,
                    )
                    val border = assertNotNull("$tag: Brutalist notification card must have a border", style.border)
                        .let { style.border!! }
                    assertEquals("$tag: notification border width", expectedBorderWidth, border.width)
                    val borderColor = solidBorderColor(border, "$tag notificationBorder")
                    assertEquals("$tag: notification border must be opaque", 1.0f, borderColor.alpha, 0.0001f)
                    val effectiveContainer = ColorContrast.compositeOver(style.containerColor, look.cardContrastSurface)
                    assertMinContrast("$tag notification border vs container", borderColor, effectiveContainer, chromeFloor)
                    assertNull("$tag: Brutalist notification card must not add accentBarColor", style.accentBarColor)
                }
            }
        }
    }

    @Test
    fun terminalAndPipBoyFeedbackCardChromeEnforceOpaqueWireframeBordersIconBoxAndMonoUppercaseHeadersAcrossAll64Palettes() {
        val baseTitleStyle = TextStyle(fontSize = 14.sp, fontFamily = FontFamily.SansSerif)
        val terminalPacks = listOf(
            LayoutPacks.TERMINAL to 1.dp,
            LayoutPacks.PIP_BOY to 1.5.dp,
        )

        for ((pack, aaBorderWidth) in terminalPacks) {
            for (highContrast in listOf(false, true)) {
                val expectedBorderWidth = if (highContrast) 2.dp else aaBorderWidth
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)

                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)

                    assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
                    assertTrue("${pack.key}: usesWireframeChromePolicy must be true", look.usesWireframeChromePolicy)
                    assertEquals(
                        "${pack.key}: wireframeInactiveBorderColor must be primary",
                        cs.primary,
                        look.wireframeInactiveBorderColor(cs),
                    )
                    assertEquals(expectedBorderWidth, look.controlBorderWidth)

                    val cases = listOf(
                        Triple("active_error", cs.error, cs.subtleContainerTint(ContainerTone.ERROR, highContrast = highContrast)),
                        Triple("active_banner_error", cs.error, cs.errorContainer),
                        Triple("active_banner_success", cs.primary, cs.primaryContainer),
                        Triple("active_offline_warn", extra.warn, null),
                        Triple("active_ok", extra.ok, null),
                        Triple("inactive_empty", cs.primary, null),
                        Triple("inactive_stale", cs.onSurfaceVariant, null),
                    )

                    for ((caseName, accent, containerColor) in cases) {
                        val isActive = caseName.startsWith("active_")
                        val tag = "${pack.key}/${palette.key}[hc=$highContrast]/$caseName"
                        val chrome = resolveFeedbackCardChrome(
                            look = look,
                            colorScheme = cs,
                            accentColor = accent,
                            isActive = isActive,
                            containerColor = containerColor,
                            nonBrutalistBorderColor = accent.copy(alpha = 0.45f),
                            nonBrutalistBorderWidth = 0.5.dp,
                            baseTitleStyle = baseTitleStyle,
                        )

                        val border = assertNotNull("$tag: wireframe card border must be non-null", chrome.border)
                            .let { chrome.border!! }
                        assertEquals("$tag: card border width", expectedBorderWidth, border.width)
                        val borderColor = solidBorderColor(border, "$tag cardBorder")
                        assertEquals("$tag: card border must be opaque", 1.0f, borderColor.alpha, 0.0001f)
                        if (containerColor != null) {
                            val effectiveContainer = ColorContrast.compositeOver(containerColor, look.cardContrastSurface)
                            assertMinContrast("$tag card border vs container", borderColor, effectiveContainer, chromeFloor)
                        } else {
                            assertMinContrast("$tag card border vs cardContrastSurface", borderColor, look.cardContrastSurface, chromeFloor)
                        }

                        assertEquals("$tag: icon box fill must be opaque", 1.0f, chrome.iconBoxContainerColor.alpha, 0.0001f)
                        assertEquals(
                            "$tag: icon box fill must match surfaceContainerLowest",
                            cs.surfaceContainerLowest.copy(alpha = 1f),
                            chrome.iconBoxContainerColor,
                        )
                        val iconBoxBorder = assertNotNull("$tag: wireframe icon box border must be non-null", chrome.iconBoxBorder)
                            .let { chrome.iconBoxBorder!! }
                        assertEquals("$tag: icon box border width", expectedBorderWidth, iconBoxBorder.width)
                        val iconBoxBorderColor = solidBorderColor(iconBoxBorder, "$tag iconBoxBorder")
                        assertEquals("$tag: icon box border must be opaque", 1.0f, iconBoxBorderColor.alpha, 0.0001f)
                        assertMinContrast(
                            "$tag icon box border vs iconBoxContainerColor",
                            iconBoxBorderColor,
                            chrome.iconBoxContainerColor,
                            chromeFloor,
                        )

                        assertEquals("$tag: icon tint must be opaque", 1.0f, chrome.iconTint.alpha, 0.0001f)
                        assertMinContrast(
                            "$tag icon tint vs iconBoxContainerColor",
                            chrome.iconTint,
                            chrome.iconBoxContainerColor,
                            textFloor,
                        )

                        assertEquals("$tag: header font family", look.monoFontFamily, chrome.headerTitleStyle.fontFamily)
                        assertEquals("$tag: header letter spacing", look.headerLetterSpacing.sp, chrome.headerTitleStyle.letterSpacing)
                        assertEquals("$tag: header title formatting", "REGION OFFLINE", chrome.formatTitle("Region Offline"))
                    }
                }
            }
        }
    }

    @Test
    fun terminalAndPipBoyNotificationCardSurfaceStyleEnforceOpaqueWireframeBordersAcrossAll64Palettes() {
        val terminalPacks = listOf(
            LayoutPacks.TERMINAL to 1.dp,
            LayoutPacks.PIP_BOY to 1.5.dp,
        )

        for ((pack, aaBorderWidth) in terminalPacks) {
            for (highContrast in listOf(false, true)) {
                val expectedBorderWidth = if (highContrast) 2.dp else aaBorderWidth
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)

                    val states = listOf(
                        NotificationStateCase("active_caution", isActive = true, isUnread = true, isCaution = true, severity = NotificationAlertSeverity.CRITICAL),
                        NotificationStateCase("active_critical", isActive = true, isUnread = true, isCaution = false, severity = NotificationAlertSeverity.CRITICAL),
                        NotificationStateCase("active_warning", isActive = true, isUnread = true, isCaution = false, severity = NotificationAlertSeverity.WARNING),
                        NotificationStateCase("active_success", isActive = true, isUnread = false, isCaution = false, severity = NotificationAlertSeverity.SUCCESS),
                        NotificationStateCase("active_info", isActive = true, isUnread = false, isCaution = false, severity = NotificationAlertSeverity.INFO),
                        NotificationStateCase("active_unread_neutral", isActive = true, isUnread = true, isCaution = false, severity = null),
                        NotificationStateCase("inactive_unread", isActive = false, isUnread = true, isCaution = false, severity = NotificationAlertSeverity.WARNING),
                        NotificationStateCase("inactive_read", isActive = false, isUnread = false, isCaution = false, severity = null),
                    )

                    for (state in states) {
                        val tag = "${pack.key}/${palette.key}[hc=$highContrast]/${state.name}"
                        val style = resolveNotificationCardSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            isActive = state.isActive,
                            isUnread = state.isUnread,
                            isCautionCard = state.isCaution,
                            alertSeverity = state.severity,
                            successColor = extra.ok,
                        )
                        val border = assertNotNull("$tag: wireframe notification card must have a border", style.border)
                            .let { style.border!! }
                        assertEquals("$tag: notification border width", expectedBorderWidth, border.width)
                        val borderColor = solidBorderColor(border, "$tag notificationBorder")
                        assertEquals("$tag: notification border must be opaque", 1.0f, borderColor.alpha, 0.0001f)
                        val effectiveContainer = ColorContrast.compositeOver(style.containerColor, look.cardContrastSurface)
                        assertMinContrast("$tag notification border vs container", borderColor, effectiveContainer, chromeFloor)
                        assertNull("$tag: wireframe notification card must not add accentBarColor", style.accentBarColor)
                    }
                }
            }
        }
    }

    @Test
    fun nonBrutalistPacksPreserveExistingIconFillTitleStyleAndBorderPolicies() {
        val palette = Palettes.ALL.first()
        val baseTitleStyle = TextStyle(fontSize = 14.sp, fontFamily = FontFamily.SansSerif)
        val nonWireframePacks = LayoutPacks.ALL.filter {
            it !in setOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        }
        assertEquals(18, nonWireframePacks.size)

        for (pack in nonWireframePacks) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra, palette.effects)
            val tag = pack.key

            val chrome = resolveFeedbackCardChrome(
                look = look,
                colorScheme = cs,
                accentColor = cs.error,
                isActive = true,
                containerColor = cs.errorContainer,
                nonBrutalistBorderColor = cs.error.copy(alpha = 0.45f),
                baseTitleStyle = baseTitleStyle,
            )

            assertEquals("$tag: subtle icon fill preserved", cs.error.copy(alpha = 0.14f), chrome.iconBoxContainerColor)
            assertNull("$tag: non-wireframe icon box border must remain null", chrome.iconBoxBorder)
            val compositedOnErrorContainer = ColorContrast.compositeOver(chrome.iconBoxContainerColor, cs.errorContainer)
            val compositedOnSurfaceContainerHigh = ColorContrast.compositeOver(chrome.iconBoxContainerColor, cs.surfaceContainerHigh)
            assertMinContrast("$tag icon tint vs errorContainer", chrome.iconTint, compositedOnErrorContainer, look.textFloor)
            assertMinContrast("$tag icon tint vs surfaceContainerHigh", chrome.iconTint, compositedOnSurfaceContainerHigh, look.textFloor)
            if (pack == LayoutPacks.METRO) {
                assertEquals(
                    "$tag: Metro header title style must use Light weight and -0.25.sp tracking",
                    baseTitleStyle.copy(
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-0.25).sp,
                    ),
                    chrome.headerTitleStyle,
                )
                assertEquals("$tag: Metro must lowercase feedback card titles", "region offline", chrome.formatTitle("Region Offline"))
            } else {
                assertEquals("$tag: header title style preserved", baseTitleStyle, chrome.headerTitleStyle)
                assertEquals("$tag: title case preserved", "Region Offline", chrome.formatTitle("Region Offline"))
            }

            if (look.look.card in setOf(CardStyle.QUIET, CardStyle.RULE, CardStyle.TONAL, CardStyle.FLAT)) {
                assertNull("$tag: borderless card style must return null border", chrome.border)
                val notifStyle = resolveNotificationCardSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    isActive = true,
                    isUnread = true,
                    isCautionCard = false,
                    alertSeverity = NotificationAlertSeverity.WARNING,
                    successColor = extra.ok,
                )
                assertNull("$tag: notification card must preserve null border", notifStyle.border)
            } else if (look.cardBorder != null) {
                val expectedBorder = look.borderStroke(color = cs.error.copy(alpha = 0.45f))
                assertEquals("$tag: non-wireframe bordered pack preserves border", expectedBorder, chrome.border)
            }
        }
    }

    @Test
    fun nonBrutalistIconTintMeetsAaAndHighContrastFloorsAcrossAll64PalettesAnd18Packs() {
        val nonWireframePacks = LayoutPacks.ALL.filter {
            it !in setOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        }
        assertEquals(18, nonWireframePacks.size)
        for (highContrast in listOf(false, true)) {
            val expectedFloor = ColorContrast.textFloor(highContrast)
            for (pack in nonWireframePacks) {
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)

                    for ((name, accent) in listOf(
                        "primary" to cs.primary,
                        "secondary" to cs.secondary,
                        "tertiary" to cs.tertiary,
                        "error" to cs.error,
                        "ok" to extra.ok,
                        "warn" to extra.warn,
                    )) {
                        val tag = "${palette.key}/${pack.key}[hc=$highContrast]/$name"
                        val chrome = resolveFeedbackCardChrome(
                            look = look,
                            colorScheme = cs,
                            accentColor = accent,
                            isActive = true,
                        )
                        val compositedOnCard = ColorContrast.compositeOver(
                            chrome.iconBoxContainerColor,
                            look.cardContrastSurface,
                        )
                        val compositedOnHigh = ColorContrast.compositeOver(
                            chrome.iconBoxContainerColor,
                            cs.surfaceContainerHigh,
                        )
                        assertEquals("$tag: icon tint must be opaque", 1.0f, chrome.iconTint.alpha, 0.0001f)
                        assertMinContrast("$tag vs cardContrastSurface", chrome.iconTint, compositedOnCard, expectedFloor)
                        assertMinContrast("$tag vs surfaceContainerHigh", chrome.iconTint, compositedOnHigh, expectedFloor)
                    }
                }
            }
        }
    }

    private data class NotificationStateCase(
        val name: String,
        val isActive: Boolean,
        val isUnread: Boolean,
        val isCaution: Boolean,
        val severity: NotificationAlertSeverity?,
    )
}

package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM 64-palette contrast contract tests for [resolveTintedSurfaceText] and all seven
 * migrated badge, chip, feedback-icon, and opaque-label configurations across AA (`4.5:1` text /
 * `3.0:1` chrome) and High-Contrast (`7.0:1` text / `4.5:1` chrome) modes.
 */
class TintedSurfaceTextContrastTest {

    private fun assertMinContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.compositedContrastRatio(fg, bg)
        assertTrue(
            "$label: contrast %.2f:1 < required %.1f:1 (fg=%s, bg=%s)".format(ratio, minRatio, fg, bg),
            ratio >= minRatio - 0.01,
        )
    }

    @Test
    fun resolveTintedSurfaceTextMeetsAaAndHighContrastFloorsAcrossAll64PalettesForMaterialOkAndExtremeSwatches() {
        val extremeSwatches = listOf(
            "swatch_black" to Color(0xFF000000),
            "swatch_white" to Color(0xFFFFFFFF),
            "swatch_mid_gray" to Color(0xFF808080),
        )
        val alphas = listOf(0.14f, 0.15f, 0.16f, 0.24f)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, cs)
                val backdrops = listOf(cs.surface, cs.surfaceContainerLow, cs.surfaceContainerHigh)

                val semanticTints = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "error" to cs.error,
                    "onSurfaceVariant" to cs.onSurfaceVariant,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                )

                for ((toneName, tint) in semanticTints + extremeSwatches) {
                    val isUserSwatch = toneName.startsWith("swatch_")
                    val preferredFg = if (isUserSwatch) cs.onSurface else tint
                    val preferredSecondaryFg = if (isUserSwatch) cs.onSurfaceVariant else tint

                    for (alpha in alphas) {
                        val resolved = cs.resolveTintedSurfaceText(
                            tintColor = tint,
                            tintAlpha = alpha,
                            preferredContentColor = preferredFg,
                            preferredSecondaryContentColor = preferredSecondaryFg,
                            preferredBorderColor = tint,
                            highContrast = highContrast,
                        )
                        val tag = "${palette.key}[hc=$highContrast]/$toneName@${"%.2f".format(alpha)}"
                        assertEquals("$tag: contentColor must be opaque", 1.0f, resolved.contentColor.alpha, 0.0001f)
                        assertEquals("$tag: secondaryContentColor must be opaque", 1.0f, resolved.secondaryContentColor.alpha, 0.0001f)
                        val borderColor = assertNotNull("$tag: borderColor must be non-null", resolved.borderColor)
                            .let { resolved.borderColor!! }
                        assertEquals("$tag: borderColor must be opaque", 1.0f, borderColor.alpha, 0.0001f)

                        for (bg in backdrops) {
                            val composited = ColorContrast.compositeOver(resolved.containerColor, bg)
                            assertMinContrast("$tag contentColor", resolved.contentColor, composited, textFloor)
                            assertMinContrast("$tag secondaryContentColor", resolved.secondaryContentColor, composited, textFloor)
                            assertMinContrast("$tag borderColor", borderColor, composited, chromeFloor)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun migratedBadgeAndChipSitesMeetContrastFloorsAcrossAll64Palettes() {
        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, cs)
                val backdrops = listOf(cs.surface, cs.surfaceContainerLow, cs.surfaceContainerHigh)

                // 1. BomLayerCards (0.16f over surfaceContainerLow / surfaceContainerHigh)
                for (accent in listOf(cs.primary, cs.secondary, cs.tertiary)) {
                    val bom = cs.resolveTintedSurfaceText(
                        tintColor = accent,
                        tintAlpha = 0.16f,
                        highContrast = highContrast,
                    )
                    for (bg in backdrops) {
                        assertMinContrast(
                            "${palette.key}[hc=$highContrast]/BomLayerCards",
                            bom.contentColor,
                            ColorContrast.compositeOver(bom.containerColor, bg),
                            textFloor,
                        )
                    }
                }

                // 2. AssetUploadPreviewCards (0.14f + border across neutral, primary, ok, error)
                for (tint in listOf(cs.onSurfaceVariant, cs.primary, extra.ok, cs.error)) {
                    val upload = cs.resolveTintedSurfaceText(
                        tintColor = tint,
                        tintAlpha = 0.14f,
                        preferredBorderColor = tint,
                        highContrast = highContrast,
                    )
                    val border = upload.borderColor!!
                    for (bg in backdrops) {
                        val composited = ColorContrast.compositeOver(upload.containerColor, bg)
                        assertMinContrast("${palette.key}[hc=$highContrast]/AssetUploadPreviewCards", upload.contentColor, composited, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/AssetUploadPreviewCards border", border, composited, chromeFloor)
                    }
                }

                // 3. InventoryHygieneSheet (0.15f secondary lock badges)
                val hygiene = cs.resolveTintedSurfaceText(
                    tintColor = cs.secondary,
                    tintAlpha = 0.15f,
                    highContrast = highContrast,
                )
                for (bg in backdrops) {
                    assertMinContrast(
                        "${palette.key}[hc=$highContrast]/InventoryHygieneSheet",
                        hygiene.contentColor,
                        ColorContrast.compositeOver(hygiene.containerColor, bg),
                        textFloor,
                    )
                }

                // 4. ContactSetBadge (0.16f) & ContactSetFilterBar (0.24f + secondary muted icon + border)
                for (swatch in listOf(Color(0xFF000000), Color(0xFFFFFFFF), Color(0xFF808080), Color(0xFF00FF00), Color(0xFFFF00FF))) {
                    val badge = cs.resolveTintedSurfaceText(
                        tintColor = swatch,
                        tintAlpha = 0.16f,
                        preferredContentColor = cs.onSurface,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    val filter = cs.resolveTintedSurfaceText(
                        tintColor = swatch,
                        tintAlpha = 0.24f,
                        preferredContentColor = cs.onSurface,
                        preferredSecondaryContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    for (bg in backdrops) {
                        val badgeComp = ColorContrast.compositeOver(badge.containerColor, bg)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetBadge", badge.contentColor, badgeComp, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetBadge border", badge.borderColor!!, badgeComp, chromeFloor)

                        val filterComp = ColorContrast.compositeOver(filter.containerColor, bg)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetFilterBar label", filter.contentColor, filterComp, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetFilterBar icon", filter.secondaryContentColor, filterComp, textFloor)
                        assertMinContrast("${palette.key}[hc=$highContrast]/ContactSetFilterBar border", filter.borderColor!!, filterComp, chromeFloor)
                    }
                }

                // 5. WorldGesturesSoundboardUi opaque tile pairs
                for ((container, content) in listOf(
                    cs.surfaceContainerHigh to cs.onSurface,
                    cs.primaryContainer to cs.onPrimaryContainer,
                    cs.secondaryContainer to cs.onSecondaryContainer,
                    cs.tertiaryContainer to cs.onTertiaryContainer,
                    cs.errorContainer to cs.onErrorContainer,
                )) {
                    assertMinContrast(
                        "${palette.key}[hc=$highContrast]/WorldGesturesSoundboardUi",
                        content,
                        container,
                        textFloor,
                    )
                }
            }
        }
    }

    @Test
    fun resolvedLookExposesGlossCardSurfaceAndTreatmentAwareCardContrastBackdropsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val aeroCs = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = false)
            val aeroExtra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, aeroCs, highContrast = false)
            val aeroLook = LookResolver.resolve(
                LayoutPacks.FRUTIGER_AERO,
                aeroCs,
                aeroExtra,
                palette.effects,
                highContrast = false,
            )
            val expectedGloss = ColorContrast.aeroGlossCompositedSurface(
                aeroLook.cardContrastSurface,
                ColorContrast.specularHighlightFor(aeroCs, aeroExtra),
            )
            assertEquals("${palette.key} Aero AA surfaceTreatment", SurfaceTreatment.GLOSS, aeroLook.surfaceTreatment)
            assertEquals("${palette.key} Aero AA glossCardSurface", expectedGloss, aeroLook.glossCardSurface)
            assertTrue(
                "${palette.key} Aero AA cardContrastBackdrops must include cardContrastSurface",
                aeroLook.cardContrastSurface in aeroLook.cardContrastBackdrops,
            )
            assertTrue(
                "${palette.key} Aero AA cardContrastBackdrops must include glossCardSurface",
                aeroLook.glossCardSurface in aeroLook.cardContrastBackdrops,
            )

            val aeroHcCs = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = true)
            val aeroHcExtra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, aeroHcCs, highContrast = true)
            val aeroHcLook = LookResolver.resolve(
                LayoutPacks.FRUTIGER_AERO,
                aeroHcCs,
                aeroHcExtra,
                palette.effects,
                highContrast = true,
            )
            assertEquals("${palette.key} Aero HC surfaceTreatment", SurfaceTreatment.STANDARD, aeroHcLook.surfaceTreatment)
            assertEquals("${palette.key} Aero HC glossCardSurface", aeroHcLook.cardContrastSurface, aeroHcLook.glossCardSurface)
            assertEquals(
                "${palette.key} Aero HC cardContrastBackdrops",
                listOf(aeroHcLook.cardContrastSurface),
                aeroHcLook.cardContrastBackdrops,
            )

            val frostedCs = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS, highContrast = false)
            val frostedExtra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS, frostedCs, highContrast = false)
            val frostedLook = LookResolver.resolve(
                LayoutPacks.LIQUID_GLASS,
                frostedCs,
                frostedExtra,
                palette.effects,
                highContrast = false,
            )
            assertEquals("${palette.key} Frosted surfaceTreatment", SurfaceTreatment.FROSTED, frostedLook.surfaceTreatment)
            assertTrue(
                "${palette.key} Frosted cardContrastBackdrops must include cardContrastSurface",
                frostedLook.cardContrastSurface in frostedLook.cardContrastBackdrops,
            )
            assertTrue(
                "${palette.key} Frosted cardContrastBackdrops must include frostedCardEnvelope",
                frostedLook.cardContrastBackdrops.containsAll(frostedLook.frostedCardEnvelope),
            )

            val defaultCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
            val defaultExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, defaultCs, highContrast = false)
            val defaultLook = LookResolver.resolve(
                LayoutPacks.DEFAULT,
                defaultCs,
                defaultExtra,
                palette.effects,
                highContrast = false,
            )
            assertEquals("${palette.key} Default glossCardSurface", defaultLook.cardContrastSurface, defaultLook.glossCardSurface)
            assertEquals(
                "${palette.key} Default cardContrastBackdrops",
                listOf(defaultLook.cardContrastSurface),
                defaultLook.cardContrastBackdrops,
            )
        }
    }

    @Test
    fun frutigerAeroGlossTintedBadgesMeetAaAndHighContrastFloorsAcrossAll64Palettes() {
        val extremeSwatches = listOf(
            "swatch_black" to Color(0xFF000000),
            "swatch_white" to Color(0xFFFFFFFF),
            "swatch_mid_gray" to Color(0xFF808080),
        )
        val alphas = listOf(0.14f, 0.15f, 0.16f, 0.24f)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    LayoutPacks.FRUTIGER_AERO,
                    cs,
                    extra,
                    palette.effects,
                    highContrast = highContrast,
                )
                val expectedBackdrops = listOf(
                    cs.surface,
                    cs.surfaceContainerLow,
                    cs.surfaceContainerHigh,
                    look.cardContrastSurface,
                    look.glossCardSurface,
                ).distinct()

                val semanticTints = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "error" to cs.error,
                    "onSurfaceVariant" to cs.onSurfaceVariant,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                )

                for ((toneName, tint) in semanticTints + extremeSwatches) {
                    val isUserSwatch = toneName.startsWith("swatch_")
                    val preferredFg = if (isUserSwatch) cs.onSurface else tint
                    val preferredSecondaryFg = if (isUserSwatch) cs.onSurfaceVariant else tint

                    for (alpha in alphas) {
                        val resolved = cs.resolveTintedSurfaceText(
                            look = look,
                            tintColor = tint,
                            tintAlpha = alpha,
                            preferredContentColor = preferredFg,
                            preferredSecondaryContentColor = preferredSecondaryFg,
                            preferredBorderColor = tint,
                            highContrast = highContrast,
                        )
                        val tag = "${palette.key}[aero,hc=$highContrast]/$toneName@${"%.2f".format(alpha)}"
                        assertEquals("$tag: contentColor must be opaque", 1.0f, resolved.contentColor.alpha, 0.0001f)
                        assertEquals("$tag: secondaryContentColor must be opaque", 1.0f, resolved.secondaryContentColor.alpha, 0.0001f)
                        val borderColor = assertNotNull("$tag: borderColor must be non-null", resolved.borderColor)
                            .let { resolved.borderColor!! }
                        assertEquals("$tag: borderColor must be opaque", 1.0f, borderColor.alpha, 0.0001f)
                        if (!highContrast && !isUserSwatch) {
                            assertTrue(
                                "$tag: semantic Aero badge must remain translucent (alpha=${resolved.containerColor.alpha})",
                                resolved.containerColor.alpha > 0f && resolved.containerColor.alpha < 1f,
                            )
                        }

                        for (bg in expectedBackdrops) {
                            val composited = ColorContrast.compositeOver(resolved.containerColor, bg)
                            assertMinContrast("$tag contentColor", resolved.contentColor, composited, textFloor)
                            assertMinContrast("$tag secondaryContentColor", resolved.secondaryContentColor, composited, textFloor)
                            assertMinContrast("$tag borderColor", borderColor, composited, chromeFloor)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun frutigerAeroGlossFeatureCallSitesAndSiblingCallersMeetContrastFloorsAcrossAll64Palettes() {
        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    LayoutPacks.FRUTIGER_AERO,
                    cs,
                    extra,
                    palette.effects,
                    highContrast = highContrast,
                )
                val cardBackdrops = listOf(look.cardContrastSurface, look.glossCardSurface).distinct()

                // 1. BomLayerCards (0.16f)
                for (accent in listOf(cs.primary, cs.secondary, cs.tertiary)) {
                    val bom = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = accent,
                        tintAlpha = 0.16f,
                        highContrast = highContrast,
                    )
                    for (bg in cardBackdrops) {
                        assertMinContrast(
                            "${palette.key}[aero,hc=$highContrast]/BomLayerCards",
                            bom.contentColor,
                            ColorContrast.compositeOver(bom.containerColor, bg),
                            textFloor,
                        )
                    }
                }

                // 2. AssetUploadPreviewCards (0.14f + border across neutral, primary, ok, error)
                for (tint in listOf(cs.onSurfaceVariant, cs.primary, extra.ok, cs.error)) {
                    val upload = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = tint,
                        tintAlpha = 0.14f,
                        preferredBorderColor = tint,
                        highContrast = highContrast,
                    )
                    val border = upload.borderColor!!
                    for (bg in cardBackdrops) {
                        val composited = ColorContrast.compositeOver(upload.containerColor, bg)
                        assertMinContrast("${palette.key}[aero,hc=$highContrast]/AssetUploadPreviewCards", upload.contentColor, composited, textFloor)
                        assertMinContrast("${palette.key}[aero,hc=$highContrast]/AssetUploadPreviewCards border", border, composited, chromeFloor)
                    }
                }

                // 3. InventoryHygieneSheet (0.15f secondary lock badges)
                val hygiene = cs.resolveTintedSurfaceText(
                    look = look,
                    tintColor = cs.secondary,
                    tintAlpha = 0.15f,
                    highContrast = highContrast,
                )
                for (bg in cardBackdrops) {
                    assertMinContrast(
                        "${palette.key}[aero,hc=$highContrast]/InventoryHygieneSheet",
                        hygiene.contentColor,
                        ColorContrast.compositeOver(hygiene.containerColor, bg),
                        textFloor,
                    )
                }

                // 4. ContactSetBadge (0.16f) & ContactSetFilterBar (0.24f + secondary icon + border)
                for (swatch in listOf(Color(0xFF000000), Color(0xFFFFFFFF), Color(0xFF808080), Color(0xFF00FF00), Color(0xFFFF00FF))) {
                    val badge = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = swatch,
                        tintAlpha = 0.16f,
                        preferredContentColor = cs.onSurface,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    val filter = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = swatch,
                        tintAlpha = 0.24f,
                        preferredContentColor = cs.onSurface,
                        preferredSecondaryContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    for (bg in cardBackdrops) {
                        val badgeComp = ColorContrast.compositeOver(badge.containerColor, bg)
                        assertMinContrast("${palette.key}[aero,hc=$highContrast]/ContactSetBadge", badge.contentColor, badgeComp, textFloor)
                        assertMinContrast("${palette.key}[aero,hc=$highContrast]/ContactSetBadge border", badge.borderColor!!, badgeComp, chromeFloor)

                        val filterComp = ColorContrast.compositeOver(filter.containerColor, bg)
                        assertMinContrast("${palette.key}[aero,hc=$highContrast]/ContactSetFilterBar label", filter.contentColor, filterComp, textFloor)
                        assertMinContrast("${palette.key}[aero,hc=$highContrast]/ContactSetFilterBar icon", filter.secondaryContentColor, filterComp, textFloor)
                        assertMinContrast("${palette.key}[aero,hc=$highContrast]/ContactSetFilterBar border", filter.borderColor!!, filterComp, chromeFloor)
                    }
                }

                // 5. FeedbackCardChrome (0.14f icon box over Frutiger Aero glossed card)
                for ((name, accent) in listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "error" to cs.error,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                )) {
                    val chrome = resolveFeedbackCardChrome(
                        look = look,
                        colorScheme = cs,
                        accentColor = accent,
                        isActive = true,
                    )
                    for (bg in cardBackdrops) {
                        val iconComp = ColorContrast.compositeOver(chrome.iconBoxContainerColor, bg)
                        assertMinContrast(
                            "${palette.key}[aero,hc=$highContrast]/FeedbackCardChrome/$name",
                            chrome.iconTint,
                            iconComp,
                            textFloor,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun brutalistTintedSurfaceTextEnforcesOpaqueBoxAndBorderAcrossAll64Palettes() {
        val extremeSwatches = listOf(
            "swatch_black" to Color(0xFF000000),
            "swatch_white" to Color(0xFFFFFFFF),
            "swatch_mid_gray" to Color(0xFF808080),
            "swatch_transparent" to Color.Transparent,
        )
        val alphas = listOf(0.14f, 0.15f, 0.16f, 0.24f)

        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    LayoutPacks.BRUTALIST,
                    cs,
                    extra,
                    palette.effects,
                    highContrast = highContrast,
                )
                assertEquals(ChromeProfile.BRUTALIST, look.chromeProfile)
                val expectedContainer = cs.surfaceContainerLowest.copy(alpha = 1f)
                val expectedBorderBackdrops = buildList {
                    add(expectedContainer)
                    add(cs.surface)
                    add(cs.surfaceContainerLow)
                    add(cs.surfaceContainerHigh)
                    addAll(look.cardContrastBackdrops)
                }
                    .filter { it != Color.Unspecified && it != Color.Transparent }
                    .map { it.copy(alpha = 1f) }
                    .distinct()

                val semanticTints = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "error" to cs.error,
                    "onSurfaceVariant" to cs.onSurfaceVariant,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                )

                for ((toneName, tint) in semanticTints + extremeSwatches) {
                    val isUserSwatch = toneName.startsWith("swatch_")
                    val preferredFg = if (isUserSwatch) cs.onSurface else tint
                    val preferredSecondaryFg = if (isUserSwatch) cs.onSurfaceVariant else tint

                    for (alpha in alphas) {
                        for (explicitBorder in listOf(null, tint)) {
                            val resolved = cs.resolveTintedSurfaceText(
                                look = look,
                                tintColor = tint,
                                tintAlpha = alpha,
                                preferredContentColor = preferredFg,
                                preferredSecondaryContentColor = preferredSecondaryFg,
                                preferredBorderColor = explicitBorder,
                                highContrast = highContrast,
                            )
                            val tag = "${palette.key}[brutalist,hc=$highContrast]/$toneName@${"%.2f".format(alpha)}/border=${explicitBorder != null}"
                            assertEquals("$tag: containerColor must be opaque", 1.0f, resolved.containerColor.alpha, 0.0001f)
                            assertEquals("$tag: containerColor must match surfaceContainerLowest", expectedContainer, resolved.containerColor)
                            assertEquals("$tag: contentColor must be opaque", 1.0f, resolved.contentColor.alpha, 0.0001f)
                            assertEquals("$tag: secondaryContentColor must be opaque", 1.0f, resolved.secondaryContentColor.alpha, 0.0001f)
                            val borderColor = assertNotNull("$tag: borderColor must be non-null", resolved.borderColor)
                                .let { resolved.borderColor!! }
                            assertEquals("$tag: borderColor must be opaque", 1.0f, borderColor.alpha, 0.0001f)

                            assertMinContrast("$tag contentColor", resolved.contentColor, resolved.containerColor, textFloor)
                            assertMinContrast("$tag secondaryContentColor", resolved.secondaryContentColor, resolved.containerColor, textFloor)
                            for (bg in expectedBorderBackdrops) {
                                assertMinContrast("$tag borderColor", borderColor, bg, chromeFloor)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun terminalAndPipBoyTintedSurfaceTextEnforceOpaqueBoxAndPrimaryFallbackBorderAcrossAll64Palettes() {
        val extremeSwatches = listOf(
            "swatch_black" to Color(0xFF000000),
            "swatch_white" to Color(0xFFFFFFFF),
            "swatch_mid_gray" to Color(0xFF808080),
            "swatch_transparent" to Color.Transparent,
        )
        val alphas = listOf(0.14f, 0.15f, 0.16f, 0.24f)

        assertEquals(64, Palettes.ALL.size)
        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            for (highContrast in listOf(false, true)) {
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        pack,
                        cs,
                        extra,
                        palette.effects,
                        highContrast = highContrast,
                    )
                    assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
                    assertTrue("${pack.key}: usesWireframeChromePolicy must be true", look.usesWireframeChromePolicy)
                    val expectedContainer = cs.surfaceContainerLowest.copy(alpha = 1f)
                    val expectedBorderBackdrops = buildList {
                        add(expectedContainer)
                        add(cs.surface)
                        add(cs.surfaceContainerLow)
                        add(cs.surfaceContainerHigh)
                        addAll(look.cardContrastBackdrops)
                    }
                        .filter { it != Color.Unspecified && it != Color.Transparent }
                        .map { it.copy(alpha = 1f) }
                        .distinct()

                    val semanticTints = listOf(
                        "primary" to cs.primary,
                        "secondary" to cs.secondary,
                        "tertiary" to cs.tertiary,
                        "error" to cs.error,
                        "onSurfaceVariant" to cs.onSurfaceVariant,
                        "ok" to extra.ok,
                        "warn" to extra.warn,
                    )

                    for ((toneName, tint) in semanticTints + extremeSwatches) {
                        val isUserSwatch = toneName.startsWith("swatch_")
                        val preferredFg = if (isUserSwatch) cs.onSurface else tint
                        val preferredSecondaryFg = if (isUserSwatch) cs.onSurfaceVariant else tint

                        for (alpha in alphas) {
                            for (explicitBorder in listOf(null, tint)) {
                                val resolved = cs.resolveTintedSurfaceText(
                                    look = look,
                                    tintColor = tint,
                                    tintAlpha = alpha,
                                    preferredContentColor = preferredFg,
                                    preferredSecondaryContentColor = preferredSecondaryFg,
                                    preferredBorderColor = explicitBorder,
                                    highContrast = highContrast,
                                )
                                val tag = "${palette.key}[${pack.key},hc=$highContrast]/$toneName@${"%.2f".format(alpha)}/border=${explicitBorder != null}"
                                assertEquals("$tag: containerColor must be opaque", 1.0f, resolved.containerColor.alpha, 0.0001f)
                                assertEquals("$tag: containerColor must match surfaceContainerLowest", expectedContainer, resolved.containerColor)
                                assertEquals("$tag: contentColor must be opaque", 1.0f, resolved.contentColor.alpha, 0.0001f)
                                assertEquals("$tag: secondaryContentColor must be opaque", 1.0f, resolved.secondaryContentColor.alpha, 0.0001f)
                                val borderColor = assertNotNull("$tag: borderColor must be non-null", resolved.borderColor)
                                    .let { resolved.borderColor!! }
                                assertEquals("$tag: borderColor must be opaque", 1.0f, borderColor.alpha, 0.0001f)

                                if (tint == Color.Transparent && explicitBorder == null) {
                                    val expectedPrimaryFallback = ColorContrast.ensureMinContrastAgainstAll(
                                        fg = cs.primary.copy(alpha = 1f),
                                        backgrounds = expectedBorderBackdrops,
                                        minRatio = chromeFloor,
                                    )
                                    assertEquals("$tag: transparent fallback border must use primary", expectedPrimaryFallback, borderColor)
                                }

                                assertMinContrast("$tag contentColor", resolved.contentColor, resolved.containerColor, textFloor)
                                assertMinContrast("$tag secondaryContentColor", resolved.secondaryContentColor, resolved.containerColor, textFloor)
                                for (bg in expectedBorderBackdrops) {
                                    assertMinContrast("$tag borderColor", borderColor, bg, chromeFloor)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun brutalistFeatureCallSitesAndNonBrutalistPackPreservationAcrossAll64Palettes() {
        val nonWireframePacks = LayoutPacks.ALL.filter {
            LookResolver.chromeProfileFor(it) !in setOf(ChromeProfile.BRUTALIST, ChromeProfile.TERMINAL_CRT)
        }
        assertEquals(18, nonWireframePacks.size)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    LayoutPacks.BRUTALIST,
                    cs,
                    extra,
                    palette.effects,
                    highContrast = highContrast,
                )
                val expectedContainer = cs.surfaceContainerLowest.copy(alpha = 1f)
                val expectedBorderBackdrops = (listOf(expectedContainer, cs.surface, cs.surfaceContainerLow, cs.surfaceContainerHigh) + look.cardContrastBackdrops)
                    .map { it.copy(alpha = 1f) }
                    .distinct()

                // 1. BomLayerCards (0.16f, no explicit preferredBorderColor)
                for (accent in listOf(cs.primary, cs.secondary, cs.tertiary)) {
                    val bom = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = accent,
                        tintAlpha = 0.16f,
                        highContrast = highContrast,
                    )
                    assertEquals(expectedContainer, bom.containerColor)
                    val border = assertNotNull(bom.borderColor).let { bom.borderColor!! }
                    assertEquals(1.0f, border.alpha, 0.0001f)
                    assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/BomLayerCards", bom.contentColor, bom.containerColor, textFloor)
                    for (bg in expectedBorderBackdrops) {
                        assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/BomLayerCards border", border, bg, chromeFloor)
                    }
                }

                // 2. AssetUploadPreviewCards (0.14f + border)
                for (tint in listOf(cs.onSurfaceVariant, cs.primary, extra.ok, cs.error)) {
                    val upload = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = tint,
                        tintAlpha = 0.14f,
                        preferredBorderColor = tint,
                        highContrast = highContrast,
                    )
                    assertEquals(expectedContainer, upload.containerColor)
                    val border = assertNotNull(upload.borderColor).let { upload.borderColor!! }
                    assertEquals(1.0f, border.alpha, 0.0001f)
                    assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/AssetUploadPreviewCards", upload.contentColor, upload.containerColor, textFloor)
                    for (bg in expectedBorderBackdrops) {
                        assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/AssetUploadPreviewCards border", border, bg, chromeFloor)
                    }
                }

                // 3. InventoryHygieneSheet (0.15f secondary lock badges)
                val hygiene = cs.resolveTintedSurfaceText(
                    look = look,
                    tintColor = cs.secondary,
                    tintAlpha = 0.15f,
                    highContrast = highContrast,
                )
                assertEquals(expectedContainer, hygiene.containerColor)
                val hygieneBorder = assertNotNull(hygiene.borderColor).let { hygiene.borderColor!! }
                assertEquals(1.0f, hygieneBorder.alpha, 0.0001f)
                assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/InventoryHygieneSheet", hygiene.contentColor, hygiene.containerColor, textFloor)
                for (bg in expectedBorderBackdrops) {
                    assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/InventoryHygieneSheet border", hygieneBorder, bg, chromeFloor)
                }

                // 4. ContactSetBadge (0.16f) & ContactSetFilterBar (0.24f + secondary icon + border)
                for (swatch in listOf(Color(0xFF000000), Color(0xFFFFFFFF), Color(0xFF808080), Color(0xFF00FF00), Color(0xFFFF00FF))) {
                    val badge = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = swatch,
                        tintAlpha = 0.16f,
                        preferredContentColor = cs.onSurface,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    val filter = cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = swatch,
                        tintAlpha = 0.24f,
                        preferredContentColor = cs.onSurface,
                        preferredSecondaryContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                    assertEquals(expectedContainer, badge.containerColor)
                    assertEquals(expectedContainer, filter.containerColor)
                    assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/ContactSetBadge", badge.contentColor, badge.containerColor, textFloor)
                    assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/ContactSetFilterBar label", filter.contentColor, filter.containerColor, textFloor)
                    assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/ContactSetFilterBar icon", filter.secondaryContentColor, filter.containerColor, textFloor)
                    for (bg in expectedBorderBackdrops) {
                        assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/ContactSetBadge border", badge.borderColor!!, bg, chromeFloor)
                        assertMinContrast("${palette.key}[brutalist,hc=$highContrast]/ContactSetFilterBar border", filter.borderColor!!, bg, chromeFloor)
                    }
                }
            }
        }

        // Non-wireframe packs keep translucent fills and null border when preferredBorderColor == null.
        val samplePalette = Palettes.ALL.first()
        for (pack in nonWireframePacks) {
            val cs = buildLinkpointColorScheme(samplePalette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(samplePalette, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, samplePalette.effects, highContrast = false)
            val resolved = cs.resolveTintedSurfaceText(
                look = look,
                tintColor = cs.primary,
                tintAlpha = 0.16f,
                preferredBorderColor = null,
                highContrast = false,
            )
            assertTrue(
                "${pack.key}: non-wireframe badge must remain translucent (alpha=${resolved.containerColor.alpha})",
                resolved.containerColor.alpha > 0f && resolved.containerColor.alpha < 1f,
            )
            assertEquals("${pack.key}: non-wireframe borderColor must remain null when omitted", null, resolved.borderColor)
        }
    }
}

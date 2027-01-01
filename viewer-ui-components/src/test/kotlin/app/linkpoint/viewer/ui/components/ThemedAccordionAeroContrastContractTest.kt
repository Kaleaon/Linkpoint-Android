package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM contract tests verifying [ThemedAccordionSection] header foreground contrast,
 * Frutiger Aero / Mac Aqua specular rim routing, high-contrast solid border preservation,
 * non-gloss surface border policies, and the 4-uniform AGSL gloss shader contract across
 * all 64 canonical palettes.
 */
class ThemedAccordionAeroContrastContractTest {

    @Test
    fun accordionHeadersPassAeroGlossAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val glossPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.GLOSS
        }
        assertTrue("Expected at least one GLOSS layout pack", glossPacks.isNotEmpty())
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (pack in glossPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
                val highlight = ColorContrast.specularHighlightFor(cs, extra)
                val liveGloss = resolveFrutigerAeroGlossColors(cs)
                assertEquals(
                    "${palette.key}×${pack.key} must resolve SurfaceTreatment.GLOSS",
                    SurfaceTreatment.GLOSS,
                    look.surfaceTreatment,
                )

                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}×${pack.key}(std,danger=$isDanger)"
                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = false,
                        specularHighlight = highlight,
                    )
                    val surfaceContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = false,
                    )
                    val borderColor = resolveThemedAccordionHeaderBorderColor(
                        isDanger = isDanger,
                        colorScheme = cs,
                    )
                    if (isDanger) {
                        assertEquals("$tag danger header must pass error borderColor", cs.error, borderColor)
                    } else {
                        assertNull("$tag normal header must omit neutral borderColor so Aero draws specular rim", borderColor)
                    }
                    assertEquals("$tag gloss surface container must be opaque", 1f, surfaceContainer.alpha, 0.0001f)

                    val (_, policy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        shape = resolveThemedAccordionHeaderShape(look, look.tileShape),
                        containerColor = surfaceContainer,
                        borderColor = borderColor,
                    )
                    assertTrue("$tag must activate GLOSS shader backdrop", policy.useShaderBackdrop)
                    assertNull("$tag must not draw flat outer Surface border over Aero gloss rim", policy.surfaceBorder)
                    if (isDanger) {
                        assertEquals("$tag danger header must route error border into glossRimBorderColor", cs.error, policy.glossRimBorderColor)
                    } else {
                        assertNull("$tag normal header must leave glossRimBorderColor null", policy.glossRimBorderColor)
                    }

                    val rimTint = policy.glossRimBorderColor ?: liveGloss.accent
                    val outerRim = resolveFrutigerAeroOuterRimColor(
                        base = surfaceContainer,
                        accent = rimTint,
                        minRatio = look.chromeFloor,
                    )
                    val rimRatio = ColorContrast.contrastRatio(outerRim, surfaceContainer)
                    if (rimRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "$tag outerRim vs base ${"%.2f".format(rimRatio)}:1 < 3.0:1"
                    }

                    val peakBg = ColorContrast.aeroGlossCompositedSurface(
                        base = surfaceContainer,
                        highlight = highlight,
                    )
                    for ((bgLabel, bg) in listOf("base" to surfaceContainer, "peakGloss" to peakBg)) {
                        for ((slot, fg) in listOf(
                            "title" to headerColors.titleColor,
                            "summary" to headerColors.summaryColor,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                                failures += "$tag $slot vs $bgLabel ${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                        for ((slot, fg) in listOf(
                            "accentIcon" to headerColors.accentTint,
                            "chevron" to headerColors.chevronTint,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                                failures += "$tag $slot vs $bgLabel ${"%.2f".format(ratio)}:1 < 3.0:1"
                            }
                        }
                    }
                }

                // High-contrast mode: opaque fill, solid >= 2.dp border, 7.0:1 text, 4.5:1 chrome
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
                assertEquals(SurfaceTreatment.STANDARD, hcLook.surfaceTreatment)

                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}×${pack.key}(hc,danger=$isDanger)"
                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        isDanger = isDanger,
                        highContrast = true,
                        specularHighlight = hcExtra.specularHighlight,
                    )
                    val surfaceContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = hcLook,
                        colorScheme = hcCs,
                        isDanger = isDanger,
                        highContrast = true,
                    )
                    val borderColor = resolveThemedAccordionHeaderBorderColor(
                        isDanger = isDanger,
                        colorScheme = hcCs,
                    )
                    val (_, hcPolicy) = resolveThemedSurfacePolicy(
                        look = hcLook,
                        colorScheme = hcCs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        shape = resolveThemedAccordionHeaderShape(hcLook, hcLook.tileShape),
                        containerColor = surfaceContainer,
                        borderColor = borderColor,
                    )
                    assertFalse("$tag high-contrast must not activate shader backdrop", hcPolicy.useShaderBackdrop)
                    assertNull("$tag high-contrast must leave glossRimBorderColor null", hcPolicy.glossRimBorderColor)
                    assertNotNull("$tag high-contrast must keep solid surfaceBorder", hcPolicy.surfaceBorder)
                    assertTrue(
                        "$tag high-contrast border width must be >= 2.dp",
                        (hcPolicy.surfaceBorder?.width ?: 0.dp) >= 2.dp,
                    )

                    val opaqueBase = if (surfaceContainer.alpha < 1f) {
                        ColorContrast.compositeOver(surfaceContainer, hcCs.surfaceContainerHigh)
                    } else {
                        surfaceContainer.copy(alpha = 1f)
                    }
                    for ((slot, fg) in listOf(
                        "title" to headerColors.titleColor,
                        "summary" to headerColors.summaryColor,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fg, opaqueBase)
                        if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                            failures += "$tag $slot vs opaqueBase ${"%.2f".format(ratio)}:1 < 7.0:1"
                        }
                    }
                    for ((slot, fg) in listOf(
                        "accentIcon" to headerColors.accentTint,
                        "chevron" to headerColors.chevronTint,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fg, opaqueBase)
                        if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon) {
                            failures += "$tag $slot vs opaqueBase ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Accordion Aero gloss & high-contrast contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun accordionHeadersPassFrostedGlassAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED
        }
        assertTrue("Expected at least one FROSTED layout pack", frostedPacks.isNotEmpty())
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
                val highlight = ColorContrast.specularHighlightFor(cs, extra)
                assertEquals(
                    "${palette.key}×${pack.key} must resolve SurfaceTreatment.FROSTED",
                    SurfaceTreatment.FROSTED,
                    look.surfaceTreatment,
                )

                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}×${pack.key}(std,danger=$isDanger)"
                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = false,
                        specularHighlight = highlight,
                    )
                    val surfaceContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = false,
                    )
                    val borderColor = resolveThemedAccordionHeaderBorderColor(
                        isDanger = isDanger,
                        colorScheme = cs,
                    )
                    if (isDanger) {
                        assertEquals("$tag danger header must pass error borderColor", cs.error, borderColor)
                    } else {
                        assertNull("$tag normal header must omit neutral borderColor so frosted rim stays default", borderColor)
                    }
                    assertEquals("$tag frosted surface container must be opaque", 1f, surfaceContainer.alpha, 0.0001f)

                    val (_, policy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        shape = resolveThemedAccordionHeaderShape(look, look.tileShape),
                        containerColor = surfaceContainer,
                        borderColor = borderColor,
                    )
                    assertTrue("$tag must activate FROSTED shader backdrop", policy.useShaderBackdrop)
                    assertNull("$tag must clear flat surfaceBorder when frosted shader owns the rim", policy.surfaceBorder)
                    assertNull("$tag frosted surface must leave glossRimBorderColor null", policy.glossRimBorderColor)
                    if (isDanger) {
                        assertEquals(
                            "$tag danger header must route error border into frostedRimBorderColor",
                            cs.error,
                            policy.frostedRimBorderColor,
                        )
                    }

                    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                    val frostedIsLight = ColorContrast.isLightSurface(surfaceContainer)
                    val runtimeEnvelope = resolveFrostedSurfaceTreatment(
                        resolvedContainer = surfaceContainer,
                        isLight = frostedIsLight,
                        colorScheme = cs,
                        frostedRimBorderColor = policy.frostedRimBorderColor,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                        minTextContrast = look.textFloor,
                        minChromeContrast = look.chromeFloor,
                    ).compositeEnvelope
                    val controlEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = surfaceContainer,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = highlight,
                        isLight = frostedIsLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                        minTextContrast = look.textFloor,
                    )
                    val frostedBackgrounds = buildList {
                        add("base" to surfaceContainer)
                        runtimeEnvelope.forEachIndexed { idx, bg -> add("runtimeEnvelope[$idx]" to bg) }
                        controlEnvelope.forEachIndexed { idx, bg -> add("controlEnvelope[$idx]" to bg) }
                        if (!isDanger) {
                            look.frostedCardEnvelope.forEachIndexed { idx, bg -> add("frostedCardEnvelope[$idx]" to bg) }
                        }
                    }

                    for ((bgLabel, bg) in frostedBackgrounds) {
                        for ((slot, fg) in listOf(
                            "title" to headerColors.titleColor,
                            "summary" to headerColors.summaryColor,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                                failures += "$tag $slot vs $bgLabel ${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                        for ((slot, fg) in listOf(
                            "accentIcon" to headerColors.accentTint,
                            "chevron" to headerColors.chevronTint,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                                failures += "$tag $slot vs $bgLabel ${"%.2f".format(ratio)}:1 < 3.0:1"
                            }
                        }
                    }

                    // Nested accordion badges must remain non-frosted.
                    val badgeColors = resolveThemedAccordionCountBadgeColors(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                    )
                    val (_, badgePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = badgeColors.containerColor,
                        contentColor = badgeColors.contentColor,
                        allowSurfaceTreatment = false,
                    )
                    assertFalse("$tag badge must disable nested frosted shader", badgePolicy.useShaderBackdrop)
                }

                // High-contrast mode: opaque fill, solid >= 2.dp border, 7.0:1 text, 4.5:1 chrome
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
                assertEquals(SurfaceTreatment.STANDARD, hcLook.surfaceTreatment)

                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}×${pack.key}(hc,danger=$isDanger)"
                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        isDanger = isDanger,
                        highContrast = true,
                        specularHighlight = hcExtra.specularHighlight,
                    )
                    val surfaceContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = hcLook,
                        colorScheme = hcCs,
                        isDanger = isDanger,
                        highContrast = true,
                    )
                    val borderColor = resolveThemedAccordionHeaderBorderColor(
                        isDanger = isDanger,
                        colorScheme = hcCs,
                    )
                    val (_, hcPolicy) = resolveThemedSurfacePolicy(
                        look = hcLook,
                        colorScheme = hcCs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        shape = resolveThemedAccordionHeaderShape(hcLook, hcLook.tileShape),
                        containerColor = surfaceContainer,
                        borderColor = borderColor,
                    )
                    assertFalse("$tag high-contrast must not activate shader backdrop", hcPolicy.useShaderBackdrop)
                    assertNotNull("$tag high-contrast must keep solid surfaceBorder", hcPolicy.surfaceBorder)
                    assertTrue(
                        "$tag high-contrast border width must be >= 2.dp",
                        (hcPolicy.surfaceBorder?.width ?: 0.dp) >= 2.dp,
                    )

                    val opaqueBase = if (surfaceContainer.alpha < 1f) {
                        ColorContrast.compositeOver(surfaceContainer, hcCs.surfaceContainerHigh)
                    } else {
                        surfaceContainer.copy(alpha = 1f)
                    }
                    for ((slot, fg) in listOf(
                        "title" to headerColors.titleColor,
                        "summary" to headerColors.summaryColor,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fg, opaqueBase)
                        if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                            failures += "$tag $slot vs opaqueBase ${"%.2f".format(ratio)}:1 < 7.0:1"
                        }
                    }
                    for ((slot, fg) in listOf(
                        "accentIcon" to headerColors.accentTint,
                        "chevron" to headerColors.chevronTint,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fg, opaqueBase)
                        if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon) {
                            failures += "$tag $slot vs opaqueBase ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Accordion frosted glass & high-contrast contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun accordionBadgesDisableNestedGlossAndPassContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val glossPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.GLOSS
        }
        assertTrue("Expected at least one GLOSS layout pack", glossPacks.isNotEmpty())
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (pack in glossPacks) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val minRatio = if (highContrast) {
                        ColorContrast.WCAG_HIGH_CONTRAST_TEXT
                    } else {
                        ColorContrast.WCAG_AA_TEXT
                    }
                    val mode = if (highContrast) "hc" else "std"

                    for (isDanger in listOf(false, true)) {
                        val activeColors = resolveThemedAccordionActiveBadgeColors(
                            look = look,
                            colorScheme = cs,
                            isDanger = isDanger,
                        )
                        val countColors = resolveThemedAccordionCountBadgeColors(
                            look = look,
                            colorScheme = cs,
                            isDanger = isDanger,
                        )

                        val expectedActiveContainer = if (isDanger) cs.errorContainer else cs.primaryContainer
                        val expectedCountContainer = if (isDanger) cs.errorContainer else cs.surfaceContainerHighest
                        val tag = "${palette.key}×${pack.key}($mode,danger=$isDanger)"
                        assertEquals(
                            "$tag activeBadge must keep exact semantic container token",
                            expectedActiveContainer,
                            activeColors.containerColor,
                        )
                        assertEquals(
                            "$tag countBadge must keep exact semantic container token",
                            expectedCountContainer,
                            countColors.containerColor,
                        )

                        for ((badgeName, badgeColors) in listOf(
                            "activeBadge" to activeColors,
                            "countBadge" to countColors,
                        )) {
                            val badgeTag = "$tag $badgeName"
                            val (style, policy) = resolveThemedSurfacePolicy(
                                look = look,
                                colorScheme = cs,
                                glassEnabled = true,
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.badgeShape,
                                containerColor = badgeColors.containerColor,
                                contentColor = badgeColors.contentColor,
                                allowSurfaceTreatment = false,
                            )
                            assertFalse(
                                "$badgeTag must disable nested shader backdrop under Frutiger Aero",
                                policy.useShaderBackdrop,
                            )
                            assertNull(
                                "$badgeTag must not populate glossRimBorderColor when surface treatment is disabled",
                                policy.glossRimBorderColor,
                            )
                            assertEquals(
                                "$badgeTag surface container must remain opaque",
                                1f,
                                policy.surfaceColor.alpha,
                                0.0001f,
                            )
                            if (highContrast) {
                                assertNotNull(
                                    "$badgeTag high-contrast must keep solid surfaceBorder",
                                    policy.surfaceBorder,
                                )
                                assertTrue(
                                    "$badgeTag high-contrast border width must be >= 2.dp",
                                    (policy.surfaceBorder?.width ?: 0.dp) >= 2.dp,
                                )
                            }

                            val helperRatio = ColorContrast.contrastRatio(
                                badgeColors.contentColor,
                                badgeColors.containerColor.copy(alpha = 1f),
                            )
                            if (helperRatio < minRatio - epsilon) {
                                failures += "$badgeTag helper contrast ${"%.2f".format(helperRatio)}:1 < $minRatio:1"
                            }
                            val surfaceRatio = ColorContrast.contrastRatio(
                                style.contentColor,
                                policy.surfaceColor,
                            )
                            if (surfaceRatio < minRatio - epsilon) {
                                failures += "$badgeTag surface contrast ${"%.2f".format(surfaceRatio)}:1 < $minRatio:1"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Accordion badge Aero gloss & high-contrast contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun glossBackdropPolicyRoutesSolidCallerBorderToRimAndPreservesNonGlossBorders() {
        val aeroPalette = Palettes.ALL.first { it.key == "aero" }
        val aeroCs = buildLinkpointColorScheme(aeroPalette, LayoutPacks.FRUTIGER_AERO)
        val aeroExtra = buildLinkpointExtraColors(aeroPalette, LayoutPacks.FRUTIGER_AERO, aeroCs)
        val aeroLook = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, aeroCs, aeroExtra)
        val callerBorder = BorderStroke(1.dp, aeroCs.primary)
        val defaultBorder = BorderStroke(1.dp, aeroCs.outlineVariant)

        val policyWithBorder = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = aeroLook.surfaceTreatment,
            colorScheme = aeroCs,
            glassEnabled = true,
            resolvedContainerColor = aeroCs.surfaceContainerHigh,
            defaultBorder = defaultBorder,
            callerBorder = callerBorder,
            useDefaultBorder = true,
        )
        assertTrue("GLOSS with callerBorder must keep shader backdrop", policyWithBorder.useShaderBackdrop)
        assertNull("GLOSS with solid callerBorder must clear flat surfaceBorder", policyWithBorder.surfaceBorder)
        assertEquals("GLOSS must route solid callerBorder to glossRimBorderColor", aeroCs.primary, policyWithBorder.glossRimBorderColor)

        val policyWithoutBorder = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = aeroLook.surfaceTreatment,
            colorScheme = aeroCs,
            glassEnabled = true,
            resolvedContainerColor = aeroCs.surfaceContainerHigh,
            defaultBorder = defaultBorder,
            callerBorder = null,
            useDefaultBorder = true,
        )
        assertTrue("GLOSS without callerBorder must keep shader backdrop", policyWithoutBorder.useShaderBackdrop)
        assertNull("GLOSS without callerBorder must leave surfaceBorder null", policyWithoutBorder.surfaceBorder)
        assertNull("GLOSS without callerBorder must leave glossRimBorderColor null", policyWithoutBorder.glossRimBorderColor)

        // Non-gloss treatments must never populate glossRimBorderColor, and non-shader
        // treatments must preserve callerBorder as the flat surfaceBorder.
        for (treatment in SurfaceTreatment.entries.filter { it != SurfaceTreatment.GLOSS }) {
            val policy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = treatment,
                colorScheme = aeroCs,
                glassEnabled = true,
                resolvedContainerColor = aeroCs.surfaceContainerHigh,
                defaultBorder = defaultBorder,
                callerBorder = callerBorder,
                useDefaultBorder = true,
            )
            assertNull("$treatment must leave glossRimBorderColor null", policy.glossRimBorderColor)
            if (!policy.useShaderBackdrop) {
                assertEquals("$treatment must preserve callerBorder on surfaceBorder", callerBorder, policy.surfaceBorder)
            }
        }
    }

    @Test
    fun frutigerAeroGlossAgslShaderKeepsFourUniformContract() {
        val source = LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL
        val uniforms = Regex("""uniform\s+\S+\s+(\w+)\s*;""")
            .findAll(source)
            .map { it.groupValues[1] }
            .toList()
        assertEquals(
            "FRUTIGER_AERO_GLOSS_AGSL must keep its exact 4-uniform contract",
            listOf("uResolution", "uBase", "uAccent", "uHighlight"),
            uniforms,
        )
    }

    @Test
    fun accordionHeadersPassMacAquaPorcelainAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val aquaPack = LayoutPacks.MAC_AQUA
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, palette.effects, highContrast = highContrast)
                val expectedTreatment = if (highContrast) SurfaceTreatment.STANDARD else SurfaceTreatment.AQUA_PORCELAIN
                assertEquals(
                    "${palette.key}(hc=$highContrast) expected $expectedTreatment",
                    expectedTreatment,
                    look.surfaceTreatment,
                )
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}(hc=$highContrast,danger=$isDanger)"
                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = highContrast,
                        specularHighlight = extra.specularHighlight,
                    )
                    val surfaceContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = highContrast,
                    )
                    if (isDanger && !highContrast) {
                        assertEquals(
                            "$tag Mac Aqua danger header surface container must be pre-composited opaque",
                            1f,
                            surfaceContainer.alpha,
                            0.0001f,
                        )
                    }

                    val opaqueBase = if (surfaceContainer.alpha < 1f) {
                        ColorContrast.compositeOver(surfaceContainer, cs.surfaceContainerHigh)
                    } else {
                        surfaceContainer.copy(alpha = 1f)
                    }
                    val backdrops = look.contrastBackdropsFor(
                        baseSurface = opaqueBase,
                        colorScheme = cs,
                        highContrast = highContrast,
                        specularHighlight = extra.specularHighlight,
                    )

                    for ((idx, bg) in backdrops.withIndex()) {
                        for ((slot, fg) in listOf(
                            "title" to headerColors.titleColor,
                            "summary" to headerColors.summaryColor,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio + epsilon < textFloor) {
                                failures += "$tag $slot stop=$idx ${"%.2f".format(ratio)}:1 < $textFloor:1"
                            }
                        }
                        for ((slot, fg) in listOf(
                            "accentIcon" to headerColors.accentTint,
                            "chevron" to headerColors.chevronTint,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio + epsilon < chromeFloor) {
                                failures += "$tag $slot stop=$idx ${"%.2f".format(ratio)}:1 < $chromeFloor:1"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Accordion Mac Aqua porcelain contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.resolveAppLocaleCatalogFile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * Behavioral and structural contract tests verifying the shared shell chrome primitives,
 * layout/look token propagation, live chat unread badge tracking, scrollable wide-screen rails,
 * top-bar recovery banner placement, heading semantics, and localized tab labels across all 21 Linkpoint shells.
 */
class ShellErgonomicsAndA11yContractTest {
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (File(dir, "app/src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").exists()) return dir
            dir = dir.parentFile ?: return dir
        }
        return File(".")
    }

    private fun uiFile(name: String): String = KotlinPackageSourceLookup.readAppSource("app/linkpoint/viewer/ui/$name", repoRoot())

    private fun uiSymbolSource(symbolName: String): String = try {
        KotlinPackageSourceLookup.readSymbolSource("app", "app.linkpoint.viewer.ui", symbolName)
    } catch (e: IllegalStateException) {
        KotlinPackageSourceLookup.readSymbolSourceAcrossModules("app.linkpoint.viewer.ui", symbolName)
    }

    private fun designPackSources(): String = listOf(
        "PipBoyConsoleShell",
        "StargateCommandShell",
        "LiquidGlassShell",
    ).joinToString("\n", transform = ::uiSymbolSource)

    private fun classicShellSources(): String = listOf(
        "WinampClassicShell",
        "Win95ClassicShell",
        "FrutigerAeroShell",
        "PspXmbShell",
        "MacAquaShell",
    ).joinToString("\n", transform = ::uiSymbolSource)

    private fun shellChromeSources(): String = listOf(
        "ShellChromePrimitives.kt",
        "ShellCyberpunkTelemetry.kt",
        "ShellTabLabelsAndBadges.kt",
        "ShellBookBottomDockChrome.kt",
        "ShellNavigationRails.kt",
        "ShellHeaderFrames.kt",
        "ShellMetroCompactChrome.kt",
    ).joinToString("\n", transform = ::uiFile)

    private fun rootShellSources(): String = listOf(
        "Root.kt",
        "RootMainEffects.kt",
        "RootMainActiveContent.kt",
        "RootMainShellHost.kt",
        "RootNavigationEffects.kt",
        "RootModalAndOverlayHosts.kt",
        "RootDestinationRouting.kt",
    ).joinToString("\n", transform = ::uiFile)

    private fun sliceFunction(
        src: String,
        signature: String,
    ): String {
        val start = src.indexOf(signature)
        assertTrue("Expected function $signature to exist", start >= 0)
        val bodyStart = src.indexOf('{', start)
        assertTrue("Expected opening brace for $signature", bodyStart >= 0)
        var depth = 0
        var idx = bodyStart
        while (idx < src.length) {
            when (src[idx]) {
                '{' -> {
                    depth++
                }

                '}' -> {
                    depth--
                    if (depth == 0) return src.substring(start, idx + 1)
                }
            }
            idx++
        }
        error("Unclosed function body for $signature")
    }

    @Test
    fun formatShellBadgeCount_formatsZeroOneToNinetyNineAndCap() {
        assertNull(formatShellBadgeCount(-5))
        assertNull(formatShellBadgeCount(0))
        assertEquals("1", formatShellBadgeCount(1))
        assertEquals("3", formatShellBadgeCount(3))
        assertEquals("99", formatShellBadgeCount(99))
        assertEquals("99+", formatShellBadgeCount(100))
        assertEquals("99+", formatShellBadgeCount(420))
    }

    @Test
    fun resolvePackRailBaseWidth_preservesStandardsContractsAndScalesDesktopSideDocksWithinBounds() {
        // LCARS declares a 76dp direct rail contract which must be preserved verbatim.
        val lcarsRailWidth = resolvePackRailBaseWidth(LpLayoutModel.geometryFor("lcars"))
        assertEquals(76.dp, lcarsRailWidth)

        // Compact Dock declares a 72dp ultra-slim rail contract, strictly narrower than LCARS and >= 68dp floor,
        // expanding to 96dp on wide non-world tablets (>= 1024dp) while staying strictly narrower than polished (107dp).
        val compactGeometry = LpLayoutModel.geometryFor("compact")
        val compactRailWidth = resolvePackRailBaseWidth(compactGeometry)
        val polishedRailWidth = resolvePackRailBaseWidth(LpLayoutModel.geometryFor("polished"))
        assertEquals(72.dp, compactRailWidth)
        assertTrue(
            "Compact rail width $compactRailWidth must stay in [68.dp, 72.dp] and < LCARS $lcarsRailWidth",
            compactRailWidth in SHELL_PACK_RAIL_MIN_WIDTH..72.dp && compactRailWidth < lcarsRailWidth,
        )
        assertEquals(96, LpLayoutModel.wideTabletRailWidthDp("compact"))
        assertEquals(
            72.dp,
            resolvePackRailBaseWidthForViewport(
                packGeometry = compactGeometry,
                viewportWidthDp = 840.dp,
                preferSlimWorldRail = false,
            ),
        )
        val compactWideTabletWidth = resolvePackRailBaseWidthForViewport(
            packGeometry = compactGeometry,
            viewportWidthDp = 1024.dp,
            preferSlimWorldRail = false,
        )
        assertEquals(96.dp, compactWideTabletWidth)
        assertTrue(
            "Compact wide-tablet rail width $compactWideTabletWidth must stay strictly narrower than polished $polishedRailWidth",
            compactWideTabletWidth < polishedRailWidth,
        )
        assertEquals(
            96.dp,
            resolvePackRailBaseWidthForViewport(
                packGeometry = compactGeometry,
                viewportWidthDp = 1280.dp,
                preferSlimWorldRail = false,
            ),
        )
        assertEquals(
            72.dp,
            resolvePackRailBaseWidthForViewport(
                packGeometry = compactGeometry,
                viewportWidthDp = 1280.dp,
                preferSlimWorldRail = true,
            ),
        )

        // Orbital HUD (68dp slim) and Liquid Glass (72dp slim) expand to 104dp on wide non-world tablets
        // (>= 1024dp) while preserving slim contracts at < 1024dp and in 3D World mode.
        for ((packKey, expectedSlimWidth) in listOf("orbital" to 68.dp, "liquid_glass" to 72.dp)) {
            val packGeometry = LpLayoutModel.geometryFor(packKey)
            assertEquals(expectedSlimWidth, resolvePackRailBaseWidth(packGeometry))
            assertEquals(104, LpLayoutModel.wideTabletRailWidthDp(packKey))
            assertEquals(
                expectedSlimWidth,
                resolvePackRailBaseWidthForViewport(
                    packGeometry = packGeometry,
                    viewportWidthDp = 840.dp,
                    preferSlimWorldRail = false,
                ),
            )
            assertEquals(
                104.dp,
                resolvePackRailBaseWidthForViewport(
                    packGeometry = packGeometry,
                    viewportWidthDp = 1024.dp,
                    preferSlimWorldRail = false,
                ),
            )
            assertEquals(
                104.dp,
                resolvePackRailBaseWidthForViewport(
                    packGeometry = packGeometry,
                    viewportWidthDp = 1280.dp,
                    preferSlimWorldRail = false,
                ),
            )
            assertEquals(
                expectedSlimWidth,
                resolvePackRailBaseWidthForViewport(
                    packGeometry = packGeometry,
                    viewportWidthDp = 1024.dp,
                    preferSlimWorldRail = true,
                ),
            )
            assertEquals(
                expectedSlimWidth,
                resolvePackRailBaseWidthForViewport(
                    packGeometry = packGeometry,
                    viewportWidthDp = 1280.dp,
                    preferSlimWorldRail = true,
                ),
            )
        }

        // Art Deco rule_rail declares a direct-contract 104dp rail width, 0dp panel gap, and 64dp
        // bar/toolbar height (with sideDockWidth clamping up to 240dp), expanding to 132dp on wide
        // non-world tablets (>= 1024dp) while keeping 104dp in world mode.
        val ruleRailGeometry = LpLayoutModel.geometryFor("rule_rail")
        assertEquals(104, ruleRailGeometry.dockRailWidthDp)
        assertEquals(0, ruleRailGeometry.panelGapDp)
        assertEquals(64, ruleRailGeometry.dockBarHeightDp)
        assertEquals(64, ruleRailGeometry.toolbarHeightDp)
        assertEquals(240, LpLayoutModel.sideDockWidth(ruleRailGeometry))
        assertEquals(132, LpLayoutModel.wideTabletRailWidthDp("rule_rail"))
        assertEquals(104.dp, resolvePackRailBaseWidth(ruleRailGeometry))
        assertEquals(
            104.dp,
            resolvePackRailBaseWidthForViewport(
                packGeometry = ruleRailGeometry,
                viewportWidthDp = 840.dp,
                preferSlimWorldRail = false,
            ),
        )
        assertEquals(
            132.dp,
            resolvePackRailBaseWidthForViewport(
                packGeometry = ruleRailGeometry,
                viewportWidthDp = 1024.dp,
                preferSlimWorldRail = false,
            ),
        )
        assertEquals(
            132.dp,
            resolvePackRailBaseWidthForViewport(
                packGeometry = ruleRailGeometry,
                viewportWidthDp = 1280.dp,
                preferSlimWorldRail = false,
            ),
        )
        assertEquals(
            104.dp,
            resolvePackRailBaseWidthForViewport(
                packGeometry = ruleRailGeometry,
                viewportWidthDp = 1280.dp,
                preferSlimWorldRail = true,
            ),
        )

        // Standard phone viewports (360-430dp) preserve 104dp at default font scale, while extra-narrow
        // split-screen windows (< 320dp) clamp gracefully to 35% of window width (floored at 68dp).
        for (phoneWidth in listOf(360.dp, 390.dp, 411.dp, 430.dp)) {
            assertEquals(
                104.dp,
                computeAdaptiveRailWidth(
                    baseWidth = 104.dp,
                    fontScale = 1.0f,
                    windowWidthDp = phoneWidth,
                ),
            )
        }
        assertEquals(
            98.dp,
            computeAdaptiveRailWidth(baseWidth = 104.dp, fontScale = 1.0f, windowWidthDp = 280.dp),
        )
        assertEquals(
            70.dp,
            computeAdaptiveRailWidth(baseWidth = 104.dp, fontScale = 1.0f, windowWidthDp = 200.dp),
        )
        assertEquals(
            SHELL_PACK_RAIL_MIN_WIDTH,
            computeAdaptiveRailWidth(baseWidth = 104.dp, fontScale = 1.0f, windowWidthDp = 180.dp),
        )

        // Synthetic standards contract (<= 148dp) is preserved directly while respecting the min width floor.
        val directContract = LpLayoutModel.geometryFor("lcars").copy(dockRailWidthDp = 96)
        assertEquals(96.dp, resolvePackRailBaseWidth(directContract))

        // Desktop side-dock budgets (> 148dp) scale proportionally into [68dp, 120dp].
        val desktopBudget = LpLayoutModel.geometryFor("polished_glass").copy(dockRailWidthDp = 300)
        assertEquals(100.dp, resolvePackRailBaseWidth(desktopBudget))

        // Every registered pack geometry resolves within [SHELL_PACK_RAIL_MIN_WIDTH, SHELL_PACK_RAIL_MAX_BASE_WIDTH]
        // and stays within adaptive rail caps across font scales and viewport widths.
        assertTrue("Expected at least 21 pack geometries", LpLayoutModel.GEOMETRY.size >= 21)
        for ((key, geometry) in LpLayoutModel.GEOMETRY) {
            val baseWidth = resolvePackRailBaseWidth(geometry)
            assertTrue(
                "Pack $key base rail width $baseWidth must be >= $SHELL_PACK_RAIL_MIN_WIDTH",
                baseWidth >= SHELL_PACK_RAIL_MIN_WIDTH,
            )
            assertTrue(
                "Pack $key base rail width $baseWidth must be <= $SHELL_PACK_RAIL_MAX_BASE_WIDTH",
                baseWidth <= SHELL_PACK_RAIL_MAX_BASE_WIDTH,
            )
            for (fontScale in listOf(1.0f, 1.3f, 1.5f, 2.0f)) {
                for (viewportWidth in listOf(400.dp, 840.dp, 1280.dp)) {
                    val adaptive =
                        computeAdaptiveRailWidth(
                            baseWidth = baseWidth,
                            fontScale = fontScale,
                            windowWidthDp = viewportWidth,
                        )
                    assertTrue(
                        "Pack $key adaptive rail width $adaptive must be <= $SHELL_ADAPTIVE_RAIL_MAX_WIDTH",
                        adaptive <= SHELL_ADAPTIVE_RAIL_MAX_WIDTH,
                    )
                    assertTrue(
                        "Pack $key adaptive rail width $adaptive must be <= 35% of $viewportWidth",
                        adaptive <= viewportWidth * SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION + 0.5.dp,
                    )
                }
            }
        }
    }

    @Test
    fun resolveTextOnlyPackRailBaseWidth_resolvesMetroAndScalesWithinTextRailCaps() {
        val metroGeometry = LpLayoutModel.geometryFor("metro")
        val metroBaseWidth = resolveTextOnlyPackRailBaseWidth(metroGeometry)
        assertEquals(160.dp, metroBaseWidth)

        // Smaller contracts clamp to SHELL_TEXT_RAIL_MIN_WIDTH; oversized desktop docks clamp to SHELL_TEXT_RAIL_MAX_BASE_WIDTH.
        assertEquals(
            SHELL_TEXT_RAIL_MIN_WIDTH,
            resolveTextOnlyPackRailBaseWidth(metroGeometry.copy(dockRailWidthDp = 120)),
        )
        assertEquals(
            SHELL_TEXT_RAIL_MIN_WIDTH,
            resolveTextOnlyPackRailBaseWidth(metroGeometry.copy(dockRailWidthDp = 280)),
        )
        assertEquals(
            SHELL_TEXT_RAIL_MAX_BASE_WIDTH,
            resolveTextOnlyPackRailBaseWidth(metroGeometry.copy(dockRailWidthDp = 400)),
        )

        for (fontScale in listOf(1.0f, 1.3f, 1.5f, 2.0f)) {
            for (viewportWidth in listOf(680.dp, 840.dp, 1280.dp)) {
                val adaptive =
                    computeAdaptiveRailWidth(
                        baseWidth = metroBaseWidth,
                        fontScale = fontScale,
                        windowWidthDp = viewportWidth,
                        maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                    )
                assertTrue(
                    "Metro text-only adaptive rail width $adaptive must be >= $metroBaseWidth",
                    adaptive >= metroBaseWidth,
                )
                assertTrue(
                    "Metro text-only adaptive rail width $adaptive must be <= $SHELL_TEXT_RAIL_MAX_WIDTH",
                    adaptive <= SHELL_TEXT_RAIL_MAX_WIDTH,
                )
                assertTrue(
                    "Metro text-only adaptive rail width $adaptive must be <= 35% of $viewportWidth",
                    adaptive <= viewportWidth * SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION + 0.5.dp,
                )
            }
        }

        // At 200% font scale on a 680dp tablet, Metro caps at 220dp leaving 460dp for main content.
        assertEquals(
            SHELL_TEXT_RAIL_MAX_WIDTH,
            computeAdaptiveRailWidth(
                baseWidth = metroBaseWidth,
                fontScale = 2.0f,
                windowWidthDp = 680.dp,
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
            ),
        )

        // Press (dockRailWidthDp = 300) resolves to 150.dp and scales within text-rail and viewport caps.
        val pressGeometry = LpLayoutModel.geometryFor("press")
        val pressBaseWidth = resolveTextOnlyPackRailBaseWidth(pressGeometry)
        assertEquals(150.dp, pressBaseWidth)

        for (fontScale in listOf(1.0f, 1.3f, 1.5f, 2.0f)) {
            for (viewportWidth in listOf(680.dp, 840.dp, 1280.dp)) {
                val adaptive =
                    computeAdaptiveRailWidth(
                        baseWidth = pressBaseWidth,
                        fontScale = fontScale,
                        windowWidthDp = viewportWidth,
                        maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                    )
                assertTrue(
                    "Press text-only adaptive rail width $adaptive must be >= $pressBaseWidth",
                    adaptive >= pressBaseWidth,
                )
                assertTrue(
                    "Press text-only adaptive rail width $adaptive must be <= $SHELL_TEXT_RAIL_MAX_WIDTH",
                    adaptive <= SHELL_TEXT_RAIL_MAX_WIDTH,
                )
                assertTrue(
                    "Press text-only adaptive rail width $adaptive must be <= 35% of $viewportWidth",
                    adaptive <= viewportWidth * SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION + 0.5.dp,
                )
            }
        }

        // At 200% font scale on a 680dp tablet, Press caps at 220dp leaving 460dp for main content.
        assertEquals(
            SHELL_TEXT_RAIL_MAX_WIDTH,
            computeAdaptiveRailWidth(
                baseWidth = pressBaseWidth,
                fontScale = 2.0f,
                windowWidthDp = 680.dp,
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
            ),
        )

        // Terminal (dockRailWidthDp = 300) resolves to 150.dp and scales within text-rail and viewport caps.
        val terminalGeometry = LpLayoutModel.geometryFor("terminal")
        assertEquals(300, terminalGeometry.dockRailWidthDp)
        val terminalBaseWidth = resolveTextOnlyPackRailBaseWidth(terminalGeometry)
        assertEquals(150.dp, terminalBaseWidth)

        for (fontScale in listOf(1.0f, 1.3f, 1.5f, 2.0f)) {
            for (viewportWidth in listOf(680.dp, 840.dp, 1280.dp)) {
                val adaptive =
                    computeAdaptiveRailWidth(
                        baseWidth = terminalBaseWidth,
                        fontScale = fontScale,
                        windowWidthDp = viewportWidth,
                        maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                    )
                assertTrue(
                    "Terminal text-only adaptive rail width $adaptive must be >= $terminalBaseWidth",
                    adaptive >= terminalBaseWidth,
                )
                assertTrue(
                    "Terminal text-only adaptive rail width $adaptive must be <= $SHELL_TEXT_RAIL_MAX_WIDTH",
                    adaptive <= SHELL_TEXT_RAIL_MAX_WIDTH,
                )
                assertTrue(
                    "Terminal text-only adaptive rail width $adaptive must be <= 35% of $viewportWidth",
                    adaptive <= viewportWidth * SHELL_ADAPTIVE_RAIL_MAX_VIEWPORT_FRACTION + 0.5.dp,
                )
            }
        }

        // At 200% font scale on a 680dp tablet, Terminal caps at 220dp leaving 460dp for main content.
        assertEquals(
            SHELL_TEXT_RAIL_MAX_WIDTH,
            computeAdaptiveRailWidth(
                baseWidth = terminalBaseWidth,
                fontScale = 2.0f,
                windowWidthDp = 680.dp,
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
            ),
        )
    }

    @Test
    fun resolveTerminalRailChromeBudget_budgetsNavHeaderAndMergedCompactChromeAccurately() {
        val unmerged = resolveTerminalRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
        )
        assertEquals(24.dp, unmerged.baseHeaderHeight)
        assertEquals(24.dp, unmerged.minHeaderHeight)
        assertEquals(0.dp, unmerged.extraFixedHeight)

        val tabletMetrics = computeFitRailMetrics(
            availableHeight = 792.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 48.dp,
            baseHeaderHeight = unmerged.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = unmerged.minHeaderHeight,
            extraFixedHeight = unmerged.extraFixedHeight,
        )
        assertFalse("Standard tablet Terminal rail must fit without scrolling", tabletMetrics.requiresScroll)
        assertEquals(0, tabletMetrics.compressionPass)
        assertEquals(48.dp, tabletMetrics.itemHeight)
        assertEquals(24.dp, tabletMetrics.headerHeight)

        val merged = resolveTerminalRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
        )
        assertEquals(72.dp, merged.baseHeaderHeight)
        assertEquals(72.dp, merged.minHeaderHeight)
        assertEquals(9.dp, merged.extraFixedHeight)

        // Compact landscape viewport (840x412dp with 8dp total vertical content padding -> 404dp available)
        // must preserve the 72dp merged header floor (48dp trigger + 24dp NAV) and 48dp item touch targets.
        val compactLandscapeMetrics = computeFitRailMetrics(
            availableHeight = 404.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 48.dp,
            baseHeaderHeight = merged.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = merged.minHeaderHeight,
            extraFixedHeight = merged.extraFixedHeight,
        )
        assertTrue("Compact landscape 412dp Terminal rail must require scroll", compactLandscapeMetrics.requiresScroll)
        assertEquals(72.dp, compactLandscapeMetrics.headerHeight)
        assertEquals(48.dp, compactLandscapeMetrics.itemHeight)
        assertEquals(
            48.dp * NavDestination.ALL_ITEMS.size + 72.dp + 2.dp * NavDestination.ALL_ITEMS.size + 9.dp,
            compactLandscapeMetrics.totalHeight,
        )
    }

    @Test
    fun resolveShellChromeElevation_andRuleWidth_respectShadowPolicyAndBorderTokens() {
        assertEquals(0.dp, resolveShellChromeElevation(ShadowPolicy.NONE, 6.dp))
        assertEquals(0.dp, resolveShellChromeElevation(ShadowPolicy.BEVEL, 6.dp))
        assertEquals(6.dp, resolveShellChromeElevation(ShadowPolicy.ELEVATED, 6.dp))

        // Active shader-backed surfaces suppress drop shadow elevation; disabled glass or non-shader surfaces preserve it.
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 6.dp,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                glassEnabled = true,
            ),
        )
        assertEquals(
            6.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 6.dp,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                glassEnabled = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 4.dp,
                surfaceTreatment = SurfaceTreatment.GLOSS,
                glassEnabled = true,
            ),
        )
        assertEquals(
            4.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 4.dp,
                surfaceTreatment = SurfaceTreatment.GLOSS,
                glassEnabled = false,
            ),
        )
        assertEquals(
            6.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 6.dp,
                surfaceTreatment = SurfaceTreatment.AQUA_PORCELAIN,
                glassEnabled = true,
            ),
        )
        assertEquals(
            6.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 6.dp,
                surfaceTreatment = SurfaceTreatment.AQUA_PORCELAIN,
                glassEnabled = false,
            ),
        )
        assertEquals(
            6.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.ELEVATED,
                cardElevation = 6.dp,
                surfaceTreatment = SurfaceTreatment.STANDARD,
                glassEnabled = true,
            ),
        )
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.NONE,
                cardElevation = 6.dp,
                surfaceTreatment = SurfaceTreatment.FROSTED,
                glassEnabled = false,
            ),
        )
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = ShadowPolicy.BEVEL,
                cardElevation = 6.dp,
                surfaceTreatment = SurfaceTreatment.GLOSS,
                glassEnabled = false,
            ),
        )

        assertEquals(2.dp, resolveShellRuleWidth(2.dp))
        assertEquals(1.dp, resolveShellRuleWidth(0.dp, fallback = 1.dp))
        assertEquals(1.5.dp, resolveShellRuleWidth(0.dp, fallback = 1.5.dp))

        // Liquid Glass pack: 0dp elevation when translucent glass is active, opaque 6dp elevation when glass is disabled.
        val palette = Palettes.ALL.first()
        val liquidPack = LayoutPacks.LIQUID_GLASS
        val liquidCs = buildLinkpointColorScheme(palette, liquidPack)
        val liquidExtra = buildLinkpointExtraColors(palette, liquidPack)
        val liquidLook = LookResolver.resolve(liquidPack, liquidCs, liquidExtra)
        assertEquals(SurfaceTreatment.FROSTED, liquidLook.surfaceTreatment)
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = liquidLook.shadowPolicy,
                cardElevation = liquidLook.cardElevation,
                surfaceTreatment = liquidLook.surfaceTreatment,
                glassEnabled = true,
            ),
        )
        assertEquals(
            liquidLook.cardElevation,
            resolveShellChromeElevation(
                shadowPolicy = liquidLook.shadowPolicy,
                cardElevation = liquidLook.chromeShadowElevation,
                surfaceTreatment = liquidLook.surfaceTreatment,
                glassEnabled = false,
            ),
        )

        // Art Deco (RULE_RAIL): inline CardStyle.RULE cards stay at 0dp while opaque chrome/overlays stay elevated.
        val artDecoPack = LayoutPacks.RULE_RAIL
        val artDecoCs = buildLinkpointColorScheme(palette, artDecoPack)
        val artDecoExtra = buildLinkpointExtraColors(palette, artDecoPack)
        val artDecoLook = LookResolver.resolve(artDecoPack, artDecoCs, artDecoExtra)
        assertEquals(0.dp, artDecoLook.cardElevation)
        assertTrue(artDecoLook.chromeShadowElevation > 0.dp)
        assertTrue(artDecoLook.overlayShadowElevation > 0.dp)
        assertEquals(
            artDecoLook.chromeShadowElevation,
            resolveShellChromeElevation(
                shadowPolicy = artDecoLook.shadowPolicy,
                cardElevation = artDecoLook.chromeShadowElevation,
                surfaceTreatment = artDecoLook.surfaceTreatment,
                glassEnabled = true,
            ),
        )

        // Flat overlay packs (TERMINAL, SWISS) and high-contrast SKEUOMORPH keep 0dp chrome/overlay elevation.
        for (flatPack in listOf(LayoutPacks.TERMINAL, LayoutPacks.SWISS)) {
            val flatCs = buildLinkpointColorScheme(palette, flatPack)
            val flatExtra = buildLinkpointExtraColors(palette, flatPack)
            val flatLook = LookResolver.resolve(flatPack, flatCs, flatExtra)
            assertEquals("${flatPack.key} chromeShadowElevation must be 0.dp", 0.dp, flatLook.chromeShadowElevation)
            assertEquals("${flatPack.key} overlayShadowElevation must be 0.dp", 0.dp, flatLook.overlayShadowElevation)
        }
        val skeuoCs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
        val skeuoHcLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, skeuoCs, skeuoExtra, highContrast = true)
        assertEquals(0.dp, skeuoHcLook.cardElevation)
        assertEquals(0.dp, skeuoHcLook.chromeShadowElevation)
        assertEquals(0.dp, skeuoHcLook.overlayShadowElevation)
    }

    @Test
    fun resolveShellBottomBarBorder_omitsOuterBorderWhenDoubleEditorialDividerOwnsEdge() {
        val chromeBorder = BorderStroke(1.dp, Color.Black)
        assertNull(resolveShellBottomBarBorder(chromeBorder, ThemedDividerStyle.DOUBLE_EDITORIAL))
        assertEquals(chromeBorder, resolveShellBottomBarBorder(chromeBorder, ThemedDividerStyle.SINGLE))
        assertEquals(chromeBorder, resolveShellBottomBarBorder(chromeBorder, ThemedDividerStyle.SUBTLE))
        assertEquals(chromeBorder, resolveShellBottomBarBorder(chromeBorder, topDividerStyle = null))
        assertNull(resolveShellBottomBarBorder(chromeBorder = null, topDividerStyle = ThemedDividerStyle.DOUBLE_EDITORIAL))
    }

    @Test
    fun resolveShellDestinationBadges_derivesUnreadCountsFromChatUnreadStateAndSocialCounts() {
        val imSessionA = UUID.randomUUID()
        val imSessionB = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val conferenceId = UUID.randomUUID()

        assertEquals(
            mapOf(
                NavDestination.CHAT to 0,
                NavDestination.FRIENDS to 0,
                NavDestination.GROUPS to 0,
            ),
            resolveShellDestinationBadges(
                chatUnread = ChatUnreadState(),
                unreadNotices = 0,
                pendingOffersCount = 0,
            ),
        )

        val unreadState =
            ChatUnreadState(
                localCount = 2,
                imCounts = mapOf(imSessionA to 3, imSessionB to 1),
                groupCounts = mapOf(groupId to 4),
                conferenceCounts = mapOf(conferenceId to 5),
            )
        assertEquals(
            mapOf(
                NavDestination.CHAT to 15,
                NavDestination.FRIENDS to 6,
                NavDestination.GROUPS to 4,
            ),
            resolveShellDestinationBadges(
                chatUnread = unreadState,
                unreadNotices = 4,
                pendingOffersCount = 2,
            ),
        )

        // Negative values are defensively clamped to zero.
        assertEquals(
            mapOf(
                NavDestination.CHAT to 0,
                NavDestination.FRIENDS to 0,
                NavDestination.GROUPS to 0,
            ),
            resolveShellDestinationBadges(
                chatUnread = ChatUnreadState(localCount = -2),
                unreadNotices = -3,
                pendingOffersCount = -1,
            ),
        )
    }

    @Test
    fun resolveShellDestinationBadgesWithMoreRollup_handlesPresetsAndHiddenDestinationsWithoutDoubleCountingNotices() {
        val baseBadges = resolveShellDestinationBadges(
            chatUnread = ChatUnreadState(localCount = 5),
            unreadNotices = 4,
            pendingOffersCount = 2,
        )
        assertEquals(5, baseBadges[NavDestination.CHAT])
        assertEquals(6, baseBadges[NavDestination.FRIENDS])
        assertEquals(4, baseBadges[NavDestination.GROUPS])

        // Default compact bar keeps CHAT and FRIENDS visible, so unreadNotices must not roll into MORE.
        val defaultProjection = NavigationLayoutPreset.DEFAULT.toSettings().toProjection()
        val defaultCompactVisible = resolveVisibleNavDestinations(defaultProjection, RenderedNavChromeMode.COMPACT_BAR)
        val defaultCompactRolled = resolveShellDestinationBadgesWithMoreRollup(baseBadges, defaultCompactVisible)
        assertEquals(0, defaultCompactRolled[NavDestination.MORE])

        // BUILDER preset keeps CHAT visible but hides FRIENDS and GROUPS: MORE = pendingOffers (2) + unreadNotices (4) = 6 (no double-count).
        val builderProjection = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val builderCompactVisible = resolveVisibleNavDestinations(builderProjection, RenderedNavChromeMode.COMPACT_BAR)
        val builderCompactRolled = resolveShellDestinationBadgesWithMoreRollup(baseBadges, builderCompactVisible)
        assertEquals(6, builderCompactRolled[NavDestination.MORE])

        // 4-slot compact bar hiding CHAT, FRIENDS, and GROUPS rolls all three without double-counting unreadNotices: 5 + 2 + 4 = 11.
        val fourSlotProjection = NavigationLayoutSettings(
            destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
            compactPrimarySlots = NavigationLayoutSettings.MIN_COMPACT_PRIMARY_SLOTS,
        ).toProjection()
        val fourSlotVisible = resolveVisibleNavDestinations(fourSlotProjection, RenderedNavChromeMode.COMPACT_BAR)
        val fourSlotRolled = resolveShellDestinationBadgesWithMoreRollup(baseBadges, fourSlotVisible)
        assertEquals(11, fourSlotRolled[NavDestination.MORE])

        // Hidden FRIENDS with visible GROUPS rolls only pendingOffers (2), leaving unreadNotices (4) on GROUPS.
        val hiddenFriendsVisibleGroups = listOf(
            NavDestination.WORLD,
            NavDestination.CHAT,
            NavDestination.GROUPS,
            NavDestination.MORE,
        )
        val hiddenFriendsRolled = resolveShellDestinationBadgesWithMoreRollup(baseBadges, hiddenFriendsVisibleGroups)
        assertEquals(2, hiddenFriendsRolled[NavDestination.MORE])

        // Wide rail shows CHAT, FRIENDS, and GROUPS, so MORE rollup is 0.
        val wideRailVisible = resolveVisibleNavDestinations(defaultProjection, RenderedNavChromeMode.START_RAIL)
        val wideRailRolled = resolveShellDestinationBadgesWithMoreRollup(baseBadges, wideRailVisible)
        assertEquals(0, wideRailRolled[NavDestination.MORE])
    }

    @Test
    fun shellChromePrimitives_enforcesThemeTokensSemanticsAndScrollability() {
        val primitivesSrc = shellChromeSources()
        val stringsShellXml = resolveAppLocaleCatalogFile("src/main/res/values/strings_shell.xml").readText()

        val requiredPrimitivesTokens =
            listOf(
                "internal data class ShellChromeState",
                "val layout: LayoutPack",
                "val look: ResolvedLook",
                "val packGeometry: LpPackGeometry",
                "val destinationBadges: Map<NavDestination, Int> = emptyMap()",
                "internal fun resolvePackRailBaseWidth(",
                "internal fun resolveShellChromeElevation(",
                "internal fun resolveShellRuleWidth(",
                "internal fun ShellTabBadge(",
                "MaterialTheme.colorScheme",
                "pluralStringResource(R.plurals.shell_tab_unread_count",
                "internal fun ScrollableShellRail(",
                ".verticalScroll(scrollState)",
                ".selectableGroup()",
                "internal fun ShellTopBarFrame(",
                "ErrorRecoveryBanner(host)",
                "internal fun ShellTitleHeading(",
                "internal fun resolveTabLabelRes(",
                "LocalLinkpointLayout.current.spacingUnit",
                "LocalLinkpointLook.current.listSpacing",
                "LocalLinkpointLook.current.navIndicatorShape",
            )
        for (token in requiredPrimitivesTokens) {
            assertTrue("ShellChromePrimitives.kt must contain $token", primitivesSrc.contains(token))
        }
        assertTrue(
            primitivesSrc.contains("Modifier.semantics { heading() }") ||
                primitivesSrc.contains("modifier.semantics { heading() }"),
        )

        assertFalse(
            "ShellChromePrimitives.kt must not contain hardcoded Color(0x...) literals",
            Regex("""Color\(\s*0x""").containsMatchIn(primitivesSrc),
        )
        assertFalse(
            "ShellChromePrimitives.kt must not use CircularProgressIndicator",
            primitivesSrc.contains("CircularProgressIndicator"),
        )
        assertTrue(
            "strings_shell.xml must declare shell_tab_unread_count plural resource",
            stringsShellXml.contains("""name="shell_tab_unread_count""""),
        )
    }

    @Test
    fun allTwentyOneShells_shareStateContractTokensTopBarBannerHeadingsScrollableRailsBadgesAndLocalizedLabels() {
        val rootSrc = rootShellSources()
        val rootNavSrc = listOf(
            "RootNavChromeShells.kt",
            "RootNavMetroAndRuleShells.kt",
            "RootNavEditorialAndDockShells.kt",
        ).joinToString("\n", transform = ::uiFile)
        val rootLcarsSrc = uiFile("RootLcarsShell.kt")
        val rootLcarsSectionsSrc = uiFile("LcarsSplitFrameSections.kt")
        val rootOrbitalSrc = uiFile("RootOrbitalShell.kt")
        val canonicalPackSrc = uiFile("CanonicalPackShells.kt")
        val designPackSrc = designPackSources()
        val classicSrc = classicShellSources()

        // Main derives live chat unread counts from session.chatUnreadState and passes ShellChromeState with layout & look tokens to all 21 shells.
        val requiredRootWiring =
            listOf(
                "rememberShellDestinationBadges(session = session)",
                "host.layoutState.collectAsStateWithLifecycle()",
                "LpLayoutModel.geometryFor(",
                "layout = LocalLinkpointLayout.current",
                "look = LocalLinkpointLook.current",
                "packGeometry =",
            )
        for (token in requiredRootWiring) {
            assertTrue("Root.kt must contain $token", rootSrc.contains(token))
        }
        assertTrue(Regex("""val chromeState\s*=\s*ShellChromeState\(""").containsMatchIn(rootSrc))

        val rootShellEntries =
            listOf(
                rootNavSrc to "internal fun PolishedGlassShell(",
                rootNavSrc to "internal fun TerminalWireframeShell(",
                rootLcarsSrc to "internal fun LcarsSplitFrameShell(",
                rootNavSrc to "internal fun MetroPivotShell(",
                rootNavSrc to "internal fun RuleAndRailShell(",
                rootNavSrc to "internal fun PressEditorialShell(",
                rootOrbitalSrc to "internal fun OrbitalHudShell(",
                uiFile("CompactDockShell.kt") to "internal fun CompactDockShell(",
            )
        val canonicalPackShellNames =
            listOf(
                "internal fun SwissGridShell(",
                "internal fun BrutalistShell(",
                "internal fun SkeuomorphShell(",
                "internal fun CyberpunkShell(",
            )
        val designPackShellNames =
            listOf(
                "internal fun PipBoyConsoleShell(",
                "internal fun StargateCommandShell(",
                "internal fun LiquidGlassShell(",
                "internal fun M3ExpressiveShell(",
            )
        val classicShellNames =
            listOf(
                "internal fun WinampClassicShell(",
                "internal fun Win95ClassicShell(",
                "internal fun FrutigerAeroShell(",
                "internal fun PspXmbShell(",
                "internal fun MacAquaShell(",
            )

        val allShellBodies =
            buildList {
                rootShellEntries.forEach { (src, sig) ->
                    val body = if (sig == "internal fun LcarsSplitFrameShell(") {
                        sliceFunction(src, sig) + "\n" + rootLcarsSectionsSrc
                    } else {
                        sliceFunction(src, sig)
                    }
                    add(sig to body)
                }
                canonicalPackShellNames.forEach { add(it to sliceFunction(canonicalPackSrc, it)) }
                designPackShellNames.forEach { add(it to sliceFunction(designPackSrc, it)) }
                classicShellNames.forEach { add(it to sliceFunction(classicSrc, it)) }
            }
        assertEquals("Expected all 21 layout-pack shells", 21, allShellBodies.size)

        val hardcodedLabelRegex = Regex("""\b(t|tab|selectedTab)\.label\b""")
        val hardcodedBaseWidthRegex = Regex("""baseWidth\s*=\s*\d+(\.\d+)?\.dp""")
        val hardcodedAdaptiveRailRegex = Regex("""rememberAdaptiveRailWidth\(\s*\d+(\.\d+)?\.dp""")
        val requiredShellTokens =
            listOf(
                "state: ShellChromeState",
                "navIndicatorShape",
                "spacingUnit",
                "listSpacing",
                "packGeometry",
                "dockBarHeightDp",
                "panelGapDp",
                "shellChatDropTarget(",
            )
        for ((sig, body) in allShellBodies) {
            for (token in requiredShellTokens) {
                assertTrue("$sig must reference $token", body.contains(token))
            }
            val usesSharpBevelChrome = sig == "internal fun Win95ClassicShell("
            assertTrue(
                "$sig must apply look.panelBorder, look.controlBorderWidth, layout.borderWidth, or bevel3DFrame on chrome frames",
                "panelBorder" in body || "controlBorderWidth" in body || "borderWidth" in body || (usesSharpBevelChrome && "bevel3DFrame" in body),
            )
            assertTrue(
                "$sig must apply look.cardElevation or look.shadowPolicy on chrome frames",
                "cardElevation" in body || "shadowPolicy" in body,
            )
            assertNull(
                "$sig must not hardcode literal baseWidth Dp on ScrollableShellRail",
                hardcodedBaseWidthRegex.find(body),
            )
            assertNull(
                "$sig must not pass hardcoded literal Dp to rememberAdaptiveRailWidth",
                hardcodedAdaptiveRailRegex.find(body),
            )
            assertTrue(
                "$sig must mount ShellTopBarFrame(host = state.host",
                Regex("""ShellTopBarFrame\(\s*host\s*=\s*state\.host""").containsMatchIn(body),
            )
            assertFalse(
                "$sig must not mount ErrorRecoveryBanner directly outside ShellTopBarFrame",
                body.contains("ErrorRecoveryBanner("),
            )
            assertTrue(
                "$sig must apply heading semantics via ShellHeaderRow or ShellTitleHeading",
                body.contains("ShellHeaderRow(") || body.contains("ShellTitleHeading("),
            )
            assertTrue(
                "$sig must render unread badges via ShellBadgedTabIcon, ShellTabBadge, or WinampTransportTabButton",
                body.contains("ShellBadgedTabIcon(") || body.contains("ShellTabBadge(") ||
                    body.contains("badgeCount = state.badgeCount("),
            )
            assertTrue(
                "$sig must use localizedTabLabel( for tab labels",
                body.contains("localizedTabLabel(") || sig.contains("WinampClassicShell"),
            )
            assertFalse(
                "$sig must not hardcode English .label properties",
                hardcodedLabelRegex.containsMatchIn(body),
            )
        }

        // WinampTransportTabButton also uses localizedTabLabel and ShellBadgedTabIcon.
        val winampTabButton = sliceFunction(classicSrc, "private fun WinampTransportTabButton(")
        assertTrue(winampTabButton.contains("localizedTabLabel("))
        assertTrue(winampTabButton.contains("ShellBadgedTabIcon("))
        assertFalse(hardcodedLabelRegex.containsMatchIn(winampTabButton))

        // Wide-screen rails: all custom rails use ScrollableShellRail, and M3 NavigationRails scroll vertically.
        val customRailShells =
            allShellBodies.filterNot { (sig, _) ->
                sig.contains("M3ExpressiveShell")
            }
        for ((sig, body) in customRailShells) {
            if (body.contains("_rail")) {
                assertTrue("$sig wide rail must use ScrollableShellRail", body.contains("ScrollableShellRail("))
            }
        }
        val railItemDestinationRegex =
            Regex("""(?:railItemModifier|AdaptiveM3NavigationRailItem)\([^)]*\bdestination\s*=""")
        for ((sig, body) in allShellBodies) {
            if (body.contains("useRailLabel = true")) {
                assertTrue(
                    "$sig renders useRailLabel = true and must wire destination = on railItemModifier or call railTabFullLabelSemantics",
                    railItemDestinationRegex.containsMatchIn(body) || body.contains("railTabFullLabelSemantics("),
                )
            }
        }
        val m3Body = sliceFunction(designPackSrc, "internal fun M3ExpressiveShell(")
        assertTrue(
            "internal fun M3ExpressiveShell( NavigationRail must scroll vertically",
            m3Body.contains("AdaptiveM3NavigationRail("),
        )
        assertTrue(
            "internal fun M3ExpressiveShell( must wire pinnedScrollBehavior for top bar tonal shift",
            m3Body.contains("pinnedScrollBehavior"),
        )
        assertTrue(
            "internal fun M3ExpressiveShell( must compute scrolled top bar color via resolveM3ExpressiveScrolledTopBarColor",
            m3Body.contains("resolveM3ExpressiveScrolledTopBarColor"),
        )
        assertTrue(
            "internal fun M3ExpressiveShell( must attach nestedScroll to ShellScaffoldFrame",
            m3Body.contains("nestedScroll"),
        )

        // Verify zero hardcoded Color(0x...) and zero CircularProgressIndicator in CanonicalPackShells, DesignPackShells & ClassicAppShells.
        val shellFiles =
            listOf(
                "CanonicalPackShells.kt" to canonicalPackSrc,
                "DesignPackShells.kt" to designPackSrc,
                "ClassicShells" to classicSrc,
            )
        for ((name, src) in shellFiles) {
            assertFalse(
                "$name must not contain hardcoded Color(0x...) literals",
                Regex("""Color\(\s*0x""").containsMatchIn(src),
            )
            assertFalse("$name must not use CircularProgressIndicator", src.contains("CircularProgressIndicator"))
        }
    }

    @Test
    fun splitCockpitReopenHeaderVoiceAndShellChromeContractsHold() {
        val rootSrc = rootShellSources()
        val designPackSrc = designPackSources()
        val classicSrc = classicShellSources()

        // 1. Split cockpit reopen button uses themed ThemedHudChip with 48dp touch target, not FilledTonalIconButton.
        val reopenBlock =
            rootSrc
                .substringAfter("if (!isZen && canSplit && !splitCockpitEnabled)")
                .substringBefore("NavDestination.INVENTORY ->")
        assertTrue("Reopen control must use ThemedHudChip", reopenBlock.contains("ThemedHudChip("))
        assertFalse("Reopen control must not use unthemed FilledTonalIconButton", reopenBlock.contains("FilledTonalIconButton("))
        assertTrue("Reopen control must keep split_cockpit_expand tag", reopenBlock.contains("split_cockpit_expand"))
        assertTrue(
            "Reopen control must enforce 48.dp touch target",
            reopenBlock.contains("minWidth = 48.dp, minHeight = 48.dp"),
        )

        // 2. HeaderActionIcons exposes unified global Sound button backed by host.session.voice & audioSettings.
        val headerActionsSrc = uiFile("RootHeaderActions.kt")
        val headerFn = sliceFunction(headerActionsSrc, "internal fun HeaderActionIcons(")
        assertTrue("HeaderActionIcons must read host.session.voice", headerFn.contains("host.session.voice"))
        assertTrue("HeaderActionIcons must expose topbar_sound_button", headerFn.contains("topbar_sound_button"))
        assertTrue("HeaderActionIcons must open UnifiedSoundSheetDialog", headerFn.contains("UnifiedSoundSheetDialog("))
        assertTrue("HeaderActionIcons must gate sound control on host != null", headerFn.contains("if (host != null)"))

        // 3. PipBoyConsoleShell hides the bottom telemetry bar on wide rail layouts and docks telemetry into the left rail.
        val pipBoyBody = sliceFunction(designPackSrc, "internal fun PipBoyConsoleShell(")
        assertTrue(
            "PipBoyConsoleShell must pass hideBottomBarOnWide = compactPolicy.useStartRail to ShellScaffoldFrame",
            pipBoyBody.contains("hideBottomBarOnWide = compactPolicy.useStartRail"),
        )
        assertTrue(
            "PipBoyConsoleShell must render shell_pipboy_telemetry_bar",
            pipBoyBody.contains("shell_pipboy_telemetry_bar"),
        )
        assertTrue(
            "PipBoyConsoleShell must render shell_pipboy_rail_telemetry when docking telemetry in the left rail",
            pipBoyBody.contains("shell_pipboy_rail_telemetry"),
        )

        // 4. Win95ClassicShell preserves the bottom taskbar on wide screens and renders interactive weighted menus beside HeaderActionIcons.
        val win95Body = sliceFunction(classicSrc, "internal fun Win95ClassicShell(")
        assertTrue(
            "Win95ClassicShell must pass hideBottomBarOnWide = false to ShellScaffoldFrame",
            win95Body.contains("hideBottomBarOnWide = false"),
        )
        assertFalse(
            "Win95ClassicShell must not render static shell_classic_app_file_view_world_help text",
            win95Body.contains("shell_classic_app_file_view_world_help"),
        )
        assertFalse(
            "Win95ClassicShell must not render wide ScrollableShellRail (shell_win95_rail)",
            win95Body.contains("shell_win95_rail"),
        )
        val menuStrip =
            win95Body
                .substringAfter("Win95MenuBarStrip(")
                .substringBefore("HeaderActionIcons(state)")
        assertTrue(
            "Win95ClassicShell interactive menu strip must use Modifier.weight(1f) beside HeaderActionIcons(state)",
            menuStrip.contains("Modifier.weight(1f)"),
        )
    }

    @Test
    fun shellBottomBarInsetOrderingPackRulesWideRailsAndParcelAudioBarContractsHold() {
        val primitivesSrc = shellChromeSources()
        val rootSrc = rootShellSources()
        val rootNavSrc = listOf(
            "RootNavChromeShells.kt",
            "RootNavMetroAndRuleShells.kt",
            "RootNavEditorialAndDockShells.kt",
        ).joinToString("\n", transform = ::uiFile)
        val rootLcarsSrc = uiFile("RootLcarsShell.kt")
        val rootOrbitalSrc = uiFile("RootOrbitalShell.kt")
        val canonicalPackSrc = uiFile("CanonicalPackShells.kt")
        val designPackSrc = designPackSources()
        val classicSrc = classicShellSources()
        val audioBarSrc = uiFile("components/ParcelAudioBar.kt")

        // 1. ShellBottomBarContainer applies safeBottomBarPadding() before heightIn(min = minHeight).
        val bottomBarHelper = sliceFunction(primitivesSrc, "internal fun ShellBottomBarContainer(")
        assertTrue(
            "ShellBottomBarContainer must apply safeBottomBarPadding() before heightIn(min = minHeight)",
            Regex("""\.safeBottomBarPadding\(\)[\s\S]*?\.heightIn\(min\s*=\s*minHeight\)""").find(bottomBarHelper) != null,
        )

        // 2. All 14 migrated bottom bars (plus M3ExpressiveShell scrollable branch) use ShellBottomBarContainer,
        // and no shell applies heightIn(min = dockBarHeight) before safeBottomBarPadding().
        val migratedBottomBarShells =
            listOf(
                canonicalPackSrc to "internal fun SwissGridShell(",
                canonicalPackSrc to "internal fun BrutalistShell(",
                canonicalPackSrc to "internal fun SkeuomorphShell(",
                canonicalPackSrc to "internal fun CyberpunkShell(",
                classicSrc to "internal fun WinampClassicShell(",
                classicSrc to "internal fun Win95ClassicShell(",
                classicSrc to "internal fun PspXmbShell(",
                designPackSrc to "internal fun PipBoyConsoleShell(",
                designPackSrc to "internal fun StargateCommandShell(",
                designPackSrc to "internal fun M3ExpressiveShell(",
                rootNavSrc to "internal fun TerminalWireframeShell(",
                rootNavSrc to "internal fun MetroPivotShell(",
                rootNavSrc to "internal fun RuleAndRailShell(",
                rootNavSrc to "internal fun PressEditorialShell(",
                uiFile("CompactDockShell.kt") to "internal fun CompactDockShell(",
            )
        val badHeightBeforePadRegex =
            Regex("""heightIn\s*\(\s*min\s*=\s*dockBarHeight\s*\)[\s\S]{0,120}safeBottomBarPadding\s*\(\s*\)""")
        for ((src, sig) in migratedBottomBarShells) {
            val body = sliceFunction(src, sig)
            assertTrue("$sig must use ShellBottomBarContainer(", "ShellBottomBarContainer(" in body)
            assertNull(
                "$sig must not apply heightIn(min = dockBarHeight) before safeBottomBarPadding()",
                badHeightBeforePadRegex.find(body),
            )
        }

        // 3. SkeuomorphShell keeps safeStartRailPadding() inside DecoratedScrollableShellRail and
        //    routes all five surface-treated shells through shared decorated chrome containers.
        val skeuoBody = sliceFunction(canonicalPackSrc, "internal fun SkeuomorphShell(")
        assertTrue(
            "SkeuomorphShell must use DecoratedScrollableShellRail with inner safeStartRailPadding(), " +
                "applySurfaceTreatment = true, and roundedTactileBevel polarity on ShellTabSurface items",
            "DecoratedScrollableShellRail(" in skeuoBody &&
                "applySystemBarPadding = true" in skeuoBody &&
                ".safeStartRailPadding()" !in skeuoBody &&
                "applySystemBarPadding = false" !in skeuoBody &&
                "roundedTactileBevel(" in skeuoBody &&
                "raised = !active" in skeuoBody &&
                "bevel3DFrame(" !in skeuoBody &&
                "applySurfaceTreatment = true" in skeuoBody,
        )
        val orbitalBody = sliceFunction(rootOrbitalSrc, "internal fun OrbitalHudShell(")
        val polishedBody = sliceFunction(rootNavSrc, "internal fun PolishedGlassShell(")
        val macAquaBody = sliceFunction(classicSrc, "internal fun MacAquaShell(")
        val pspXmbBody = sliceFunction(classicSrc, "internal fun PspXmbShell(")
        assertTrue(
            "OrbitalHudShell, PolishedGlassShell, PspXmbShell, and MacAquaShell must route chrome through shared surface-treatment containers",
            "DecoratedScrollableShellRail(" in orbitalBody &&
                "applySurfaceTreatment = true" in orbitalBody &&
                "DecoratedScrollableShellRail(" in polishedBody &&
                "applySurfaceTreatment = true" in polishedBody &&
                "applySurfaceTreatment = true" in pspXmbBody &&
                "DecoratedScrollableShellRail(" in macAquaBody &&
                "applySurfaceTreatment = true" in macAquaBody &&
                "macAquaPinstripe(" in macAquaBody &&
                "themedLiquidGlass(" !in macAquaBody,
        )

        // 4. LcarsSplitFrameShell keeps IME padding on the content body and uses panelGap instead of hardcoded 3.dp.
        val lcarsBody = sliceFunction(rootLcarsSrc, "internal fun LcarsSplitFrameShell(")
        assertFalse(
            "LcarsSplitFrameShell must not union WindowInsets.ime on its outer frame",
            "WindowInsets.ime" in lcarsBody,
        )
        assertTrue("LcarsSplitFrameShell must apply .imePadding() on its body pane", ".imePadding()" in lcarsBody)
        assertNull(
            "LcarsSplitFrameShell must not hardcode 3.dp structural gaps",
            Regex("""(spacedBy|Spacer\(Modifier\.(height|width))\s*\(\s*3\.dp\b""").find(lcarsBody),
        )

        // 5. PspXmbShell removes .shadow(...) from its background-less ScrollableShellRail,
        //    enforces 48dp touch targets on rail and crossbar tabs, applies activeHaloShape on
        //    both rail and crossbar, and derives top-bar padding/spacer from spacingUnit.
        val pspBody = sliceFunction(classicSrc, "internal fun PspXmbShell(")
        assertNull(
            "PspXmbShell ScrollableShellRail must not apply .shadow(",
            Regex("""ScrollableShellRail\([\s\S]*?\.shadow\([\s\S]*?\)\s*\{""").find(pspBody),
        )
        assertTrue(
            "PspXmbShell wide rail must apply minimumInteractiveComponentSize(), minWidth = 48.dp, railItemModifier, and activeHaloShape",
            Regex(
                """shell_psp_xmb_rail[\s\S]*?\.minimumInteractiveComponentSize\(\)[\s\S]*?\.defaultMinSize\(minWidth\s*=\s*48\.dp\)[\s\S]*?\.railItemModifier\(selected\s*=\s*active,\s*destination\s*=\s*dest\)[\s\S]*?\.clip\(activeHaloShape\)[\s\S]*?ShellScaffoldFrame\(""",
            ).find(pspBody) != null,
        )
        assertTrue(
            "PspXmbShell compact crossbar must apply minimumInteractiveComponentSize(), minWidth = 48.dp, and non-zero horizontal padding",
            Regex(
                """shell_psp_xmb_crossbar[\s\S]*?\.minimumInteractiveComponentSize\(\)[\s\S]*?\.defaultMinSize\(minWidth\s*=\s*48\.dp,\s*minHeight\s*=\s*52\.dp\)[\s\S]*?horizontal\s*=\s*if\s*\(isScrollable\)\s*LocalLinkpointDensity\.current\.listSpacing\s*else\s*2\.dp""",
            ).find(pspBody) != null,
        )
        assertNull(
            "PspXmbShell topBar must not hardcode padding(horizontal = 14.dp, vertical = 4.dp)",
            Regex("""padding\(\s*horizontal\s*=\s*14\.dp\s*,\s*vertical\s*=\s*4\.dp\s*\)""").find(pspBody),
        )
        assertNull(
            "PspXmbShell topBar must not hardcode Spacer(Modifier.height(4.dp))",
            Regex("""Spacer\(Modifier\.height\(4\.dp\)\)""").find(pspBody),
        )
        assertTrue(
            "PspXmbShell topBar must derive padding and spacer height from spacingUnit",
            Regex("""ShellTopBarFrame\([\s\S]*?spacingUnit[\s\S]*?Spacer\(Modifier\.height\(\(spacingUnit""").find(pspBody) != null,
        )

        // 6. All 21 shells honor toolbarHeightDp (via ShellHeaderRow or explicit toolbarHeightDp on custom top bars).
        assertTrue(
            "ShellHeaderRow must enforce state.packGeometry.toolbarHeightDp.dp minimum height",
            Regex(
                """internal fun ShellHeaderRow\([\s\S]{0,1200}minHeight:\s*Dp\s*=\s*state\.packGeometry\.toolbarHeightDp\.dp[\s\S]{0,1200}\.heightIn\(min\s*=\s*minHeight\)""",
            ).find(rootSrc) != null,
        )
        for ((src, sig) in listOf(
            rootNavSrc to "internal fun PolishedGlassShell(",
            designPackSrc to "internal fun M3ExpressiveShell(",
            classicSrc to "internal fun Win95ClassicShell(",
        )) {
            val body = sliceFunction(src, sig)
            assertTrue("$sig custom top bar must enforce toolbarHeightDp", "toolbarHeightDp" in body)
        }

        // 7. Sub-element borders/dividers in the 10 shells derive from chromeRuleWidth instead of hardcoded 0.5-1.5dp.
        val ruleWidthShells =
            listOf(
                canonicalPackSrc to "internal fun BrutalistShell(",
                canonicalPackSrc to "internal fun SkeuomorphShell(",
                canonicalPackSrc to "internal fun CyberpunkShell(",
                designPackSrc to "internal fun PipBoyConsoleShell(",
                designPackSrc to "internal fun StargateCommandShell(",
                designPackSrc to "internal fun LiquidGlassShell(",
                rootNavSrc to "internal fun TerminalWireframeShell(",
                rootNavSrc to "internal fun RuleAndRailShell(",
                rootNavSrc to "internal fun PressEditorialShell(",
                rootOrbitalSrc to "internal fun OrbitalHudShell(",
            )
        val hardcodedSubRuleRegex =
            Regex("""(BorderStroke|\.border)\s*\(\s*(0\.5|1|1\.25|1\.5)\.dp\b""")
        for ((src, sig) in ruleWidthShells) {
            val body = sliceFunction(src, sig)
            assertTrue("$sig must derive sub-element rules from chromeRuleWidth", "chromeRuleWidth" in body)
            assertNull(
                "$sig must not hardcode 0.5dp-1.5dp BorderStroke/border widths",
                hardcodedSubRuleRegex.find(body),
            )
        }
        val pipBoyTelemetry = sliceFunction(designPackSrc, "private fun PipBoyTelemetryCell(")
        val pipBoyGauge = sliceFunction(designPackSrc, "private fun PipBoyLinkGaugeCell(")
        assertTrue("PipBoyTelemetryCell must accept borderWidth", "borderWidth: Dp" in pipBoyTelemetry)
        assertTrue("PipBoyLinkGaugeCell must accept borderWidth", "borderWidth: Dp" in pipBoyGauge)
        assertNull("PipBoyTelemetryCell must not hardcode 1.dp border", hardcodedSubRuleRegex.find(pipBoyTelemetry))
        assertNull("PipBoyLinkGaugeCell must not hardcode 1.dp border", hardcodedSubRuleRegex.find(pipBoyGauge))

        // 8. ParcelAudioBar consumes pack geometry, rule width, surfaceTreatment, shadowPolicy, and densityTokens.
        val requiredAudioBarTokens =
            listOf(
                "LpLayoutModel.geometryFor(",
                "resolveShellRuleWidth(",
                "resolveShellChromeElevation(",
                "surfaceTreatment",
                "shadowPolicy",
                "densityTokens",
                "toolbarHeightDp",
            )
        for (token in requiredAudioBarTokens) {
            assertTrue("ParcelAudioBar.kt must reference $token", token in audioBarSrc)
        }
        assertNull(
            "ParcelAudioBar.kt must not hardcode BorderStroke(1.dp, ...)",
            Regex("""BorderStroke\s*\(\s*1\.dp\b""").find(audioBarSrc),
        )
        assertNull(
            "ParcelAudioBar.kt must not call HorizontalDivider without explicit thickness",
            Regex("""HorizontalDivider\s*\(\s*color\s*=""").find(audioBarSrc),
        )

        // 9. LiquidGlassShell does not chain duplicate trailing .border(...) modifiers onto .themedLiquidGlass(...) containers
        //    and passes surfaceTreatment + glassEnabled into resolveShellChromeElevation alongside FrutigerAeroShell and ParcelAudioBar.
        val liquidGlassBody = sliceFunction(designPackSrc, "internal fun LiquidGlassShell(")
        assertNull(
            "LiquidGlassShell must not chain a trailing .border(...) after .themedLiquidGlass(...)",
            Regex("""\.themedLiquidGlass\([^)]*\)\s*\.border\(""").find(liquidGlassBody),
        )
        assertTrue(
            "LiquidGlassShell must pass look.surfaceTreatment to resolveShellChromeElevation",
            "surfaceTreatment = look.surfaceTreatment" in liquidGlassBody &&
                "LocalGlassEffectsEnabled.current" in liquidGlassBody,
        )
        val frutigerBody = sliceFunction(classicSrc, "internal fun FrutigerAeroShell(")
        assertTrue(
            "FrutigerAeroShell must pass look.surfaceTreatment and glassEnabled to resolveShellChromeElevation",
            "surfaceTreatment = look.surfaceTreatment" in frutigerBody &&
                "glassEnabled = glassEnabled" in frutigerBody,
        )
        assertTrue(
            "ParcelAudioBar.kt must pass look.chromeShadowElevation, look.surfaceTreatment, and glassEnabled to resolveShellChromeElevation",
            "cardElevation = look.chromeShadowElevation" in audioBarSrc &&
                "surfaceTreatment = look.surfaceTreatment" in audioBarSrc &&
                "glassEnabled = glassEnabled" in audioBarSrc,
        )

        // 10. OrbitalHudShell propagates capsule cornerRadius and uses a WCAG-clamped primary border without
        //     unreachable chromeBorder fallbacks, while DecoratedChromeSurface suppresses shader rim when border != null.
        val decoratedChromeBody = sliceFunction(primitivesSrc, "internal fun DecoratedChromeSurface(")
        assertTrue(
            "DecoratedChromeSurface must forward cornerRadius, clamp RectangleShape to 0.dp, suppress shader rim when border != null or rectangular, and opt out of ThemedSurface default borders and surface treatment",
            "val resolvedCornerRadius = if (isRectangularEdgeChrome) 0.dp else cornerRadius" in decoratedChromeBody &&
                "cornerRadius = resolvedCornerRadius" in decoratedChromeBody &&
                "drawRim = border == null && !isRectangularEdgeChrome" in decoratedChromeBody &&
                "useDefaultBorder = false" in decoratedChromeBody &&
                "applySurfaceTreatment = false" in decoratedChromeBody &&
                "allowSurfaceTreatment = false" in decoratedChromeBody,
        )
        val audioBarAeroGlossCall =
            Regex("""Modifier\.frutigerAeroGloss\s*\([^)]*\)""").find(audioBarSrc)?.value.orEmpty()
        assertTrue(
            "ParcelAudioBar.kt must pass cornerRadius = 0.dp and drawRim = false to Modifier.frutigerAeroGloss",
            "cornerRadius = 0.dp" in audioBarAeroGlossCall &&
                "drawRim = false" in audioBarAeroGlossCall,
        )
        assertTrue(
            "OrbitalHudShell must pass cornerLarge for canopy, navIndicatorRadius.topStart for dock, and unified WCAG primary accent border",
            "cornerRadius = state.layout.cornerLarge" in orbitalBody &&
                "cornerRadius = state.layout.navIndicatorRadius.topStart" in orbitalBody &&
                "resolveOrbitalCapsuleBorderColor(cs, highContrast = look.highContrast)" in orbitalBody &&
                "look.borderStroke(accentBorderColor, width = chromeRuleWidth)" in orbitalBody &&
                "chromeBorder ?:" !in orbitalBody,
        )

        // 11. PressEditorialShell omits the 4-sided container border on ShellBottomBarContainer,
        //     keeps its single top editorial rule derived from chromeRuleWidth/borderWidth, and
        //     tints active compact tab icons and labels with cs.primary.
        val pressBody = sliceFunction(rootNavSrc, "internal fun PressEditorialShell(")
        assertNull(
            "PressEditorialShell ShellBottomBarContainer must omit border = so only the top editorial divider renders",
            Regex("""ShellBottomBarContainer\s*\([^)]*\bborder\s*=""").find(pressBody),
        )
        assertTrue(
            "PressEditorialShell must keep borderWidth, chromeRuleWidth, and top ThemedHorizontalDivider",
            "borderWidth" in pressBody &&
                "chromeRuleWidth" in pressBody &&
                "ThemedHorizontalDivider(thickness = chromeRuleWidth)" in pressBody,
        )
        assertTrue(
            "PressEditorialShell must combine state.look.controlBorderWidth into chromeRuleWidth",
            Regex("""val\s+chromeRuleWidth\s*=\s*maxOf\([\s\S]*?state\.look\.controlBorderWidth[\s\S]*?\)""")
                .find(pressBody) != null,
        )
        assertTrue(
            "PressEditorialShell compact active tab icon must use cs.primary tint",
            Regex("""ShellBadgedTabIcon\([\s\S]*?tint\s*=\s*if\s*\(active\)\s*cs\.primary\s*else\s*cs\.onSurfaceVariant""")
                .find(pressBody) != null,
        )
        assertTrue(
            "PressEditorialShell compact active tab label must use cs.primary color",
            Regex("""localizedTabLabel\(dest\)[\s\S]*?color\s*=\s*if\s*\(active\)\s*cs\.primary\s*else\s*cs\.onSurfaceVariant""")
                .find(pressBody) != null,
        )
        assertTrue(
            "PressEditorialShell wide text-only rail must use resolveTextOnlyPackRailBaseWidth and SHELL_TEXT_RAIL_MAX_WIDTH",
            "baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry)" in pressBody &&
                "maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH" in pressBody,
        )

        // 12. TerminalWireframeShell omits border = chromeBorder on ShellBottomBarContainer (rendering only the
        //     single top ThemedHorizontalDivider), enforces toolbarHeightDp on ShellTopBarFrame, and uppercases
        //     the bracketed header title when state.layout.uppercaseHeaders is enabled.
        val terminalBody = sliceFunction(rootNavSrc, "internal fun TerminalWireframeShell(")
        assertFalse(
            "TerminalWireframeShell must omit border = chromeBorder on ShellBottomBarContainer",
            "border = chromeBorder" in terminalBody,
        )
        assertNull(
            "TerminalWireframeShell ShellBottomBarContainer must not set a four-sided border",
            Regex("""ShellBottomBarContainer\([\s\S]*?border\s*=""").find(terminalBody),
        )
        assertTrue(
            "TerminalWireframeShell must keep ThemedHorizontalDivider as the single top border",
            "ThemedHorizontalDivider(" in terminalBody,
        )
        assertTrue(
            "TerminalWireframeShell must apply toolbarHeightDp to ShellTopBarFrame",
            Regex("""ShellTopBarFrame\([\s\S]*?\.heightIn\(min\s*=\s*packGeometry\.toolbarHeightDp\.dp\)""")
                .find(terminalBody) != null,
        )
        assertTrue(
            "TerminalWireframeShell wide text-only rail must use resolveTextOnlyPackRailBaseWidth and SHELL_TEXT_RAIL_MAX_WIDTH",
            "baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry)" in terminalBody &&
                "maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH" in terminalBody,
        )
        assertTrue(
            "TerminalWireframeShell must budget merged rail header chrome via resolveTerminalRailChromeBudget",
            "resolveTerminalRailChromeBudget(" in terminalBody &&
                "baseHeaderHeight = railBudget.baseHeaderHeight" in terminalBody &&
                "minHeaderHeight = railBudget.minHeaderHeight" in terminalBody &&
                "extraFixedHeight = railBudget.extraFixedHeight" in terminalBody,
        )

        // 13. BrutalistShell omits four-sided borders on ShellBottomBarContainer and compact ShellTabSurface,
        //     renders a single top ThemedHorizontalDivider, uses spacingUnit header padding, and uses dockBarHeight.
        val brutalistBody = sliceFunction(canonicalPackSrc, "internal fun BrutalistShell(")
        val brutalistBottomBar = brutalistBody.substringAfter("bottomBar = {")
        assertNull(
            "BrutalistShell ShellBottomBarContainer must omit four-sided border =",
            Regex("""ShellBottomBarContainer\s*\([^)]*\bborder\s*=""").find(brutalistBottomBar),
        )
        assertNull(
            "BrutalistShell compact ShellTabSurface must omit four-sided border =",
            Regex("""ShellTabSurface\s*\([^)]*\bborder\s*=""").find(brutalistBottomBar),
        )
        assertTrue(
            "BrutalistShell bottom bar must draw a single top ThemedHorizontalDivider",
            "ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.outline)" in brutalistBottomBar,
        )
        assertTrue(
            "BrutalistShell header must use spacingUnit padding",
            "Modifier.padding(horizontal = spacingUnit, vertical = spacingUnit)" in brutalistBody,
        )
        assertTrue(
            "BrutalistShell tabs must use dockBarHeight instead of hardcoded 52.dp",
            "defaultMinSize(minHeight = dockBarHeight)" in brutalistBody &&
                "defaultMinSize(minHeight = 52.dp)" !in brutalistBody,
        )
        assertTrue(
            "TerminalWireframeShell must uppercase the bracketed header title when uppercaseHeaders is true",
            "state.layout.uppercaseHeaders" in terminalBody &&
                "\"[ \${state.title.uppercase()} ]\"" in terminalBody,
        )
    }

    @Test
    fun orbitalCapsuleBorderColor_meetsWcagChromeContrastAcrossAllPalettes() {
        assertTrue("Expected canonical palettes to be present", Palettes.ALL.isNotEmpty())
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val borderColor = resolveOrbitalCapsuleBorderColor(scheme)
            val ratioVsSurface = ColorContrast.contrastRatio(borderColor, scheme.surfaceContainerHigh)
            val ratioVsBackground = ColorContrast.contrastRatio(borderColor, scheme.background)
            assertTrue(
                "Orbital border contrast vs surfaceContainerHigh for palette '${palette.key}' " +
                    "was $ratioVsSurface (expected >= ${ColorContrast.WCAG_AA_CHROME})",
                ratioVsSurface >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Orbital border contrast vs background for palette '${palette.key}' " +
                    "was $ratioVsBackground (expected >= ${ColorContrast.WCAG_AA_CHROME})",
                ratioVsBackground >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun orbitalActiveNavPillBorderColor_meetsWcagChromeContrastAgainstPrimaryContainerAcrossAllPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf(
            "retro_os",
            "cassette",
            "bauhaus",
            "midcentury",
            "lcars",
            "paper",
            "lcars_tng",
        )
        var checkedRegressions = 0
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val highContrastLook = LookResolver.resolve(
                layout = LayoutPacks.ORBITAL,
                colorScheme = scheme,
                extra = extra,
                highContrast = true,
            )
            val primaryContainer = scheme.opaqueContainerColors(ContainerTone.PRIMARY).container
            val activeBorder = resolveOrbitalActiveNavPillBorderColor(scheme, look)
            val ratioVsPrimaryContainer = ColorContrast.compositedContrastRatio(activeBorder, primaryContainer)
            assertTrue(
                "Orbital active nav pill border contrast vs primaryContainer for palette '${palette.key}' " +
                    "was $ratioVsPrimaryContainer (expected >= ${ColorContrast.WCAG_AA_CHROME})",
                ratioVsPrimaryContainer >= ColorContrast.WCAG_AA_CHROME,
            )
            val highContrastBorder = resolveOrbitalActiveNavPillBorderColor(scheme, highContrastLook)
            val highContrastRatio = ColorContrast.compositedContrastRatio(highContrastBorder, primaryContainer)
            assertTrue(
                "Orbital high-contrast active nav pill border contrast vs primaryContainer for palette '${palette.key}' " +
                    "was $highContrastRatio (expected >= ${LookResolver.HIGH_CONTRAST_CHROME_FLOOR})",
                highContrastRatio >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }
        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun m3ExpressiveShell_bodySheetShapeIsRectangleForWorldAndRoundedForNonWorld() {
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        val expectedRounded = RoundedCornerShape(topStart = m3Layout.cornerLarge, topEnd = m3Layout.cornerLarge)

        assertEquals(
            RectangleShape,
            resolveM3ExpressiveBodySheetShape(NavDestination.WORLD, m3Layout.cornerLarge),
        )
        assertEquals(
            expectedRounded,
            resolveM3ExpressiveBodySheetShape(NavDestination.CHAT, m3Layout.cornerLarge),
        )
        for (dest in NavDestination.ALL_ITEMS) {
            val resolved = resolveM3ExpressiveBodySheetShape(dest, m3Layout.cornerLarge)
            if (dest == NavDestination.WORLD) {
                assertEquals(RectangleShape, resolved)
            } else {
                assertEquals(expectedRounded, resolved)
            }
        }
    }

    @Test
    fun m3ExpressiveShell_selectedNavLabelColorMeetsWcagAaAcrossAllPalettes() {
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        val auditedKeys = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            auditedKeys.add(palette.key)
            val cs = buildLinkpointColorScheme(palette, m3Layout)

            val railLabel = resolveM3ExpressiveSelectedNavLabelColor(cs.onSurface, cs.surfaceContainer)
            val railRatio = ColorContrast.contrastRatio(railLabel, cs.surfaceContainer)
            assertTrue(
                "Palette ${palette.key} rail selected label contrast $railRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                railRatio >= ColorContrast.WCAG_AA_TEXT,
            )

            val compressedRailLabel = resolveM3ExpressiveSelectedNavLabelColor(
                cs.onPrimaryContainer,
                cs.primaryContainer,
            )
            val compressedRailRatio = ColorContrast.contrastRatio(compressedRailLabel, cs.primaryContainer)
            assertTrue(
                "Palette ${palette.key} compressed rail selected label contrast $compressedRailRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                compressedRailRatio >= ColorContrast.WCAG_AA_TEXT,
            )

            val barLabel = resolveM3ExpressiveSelectedNavLabelColor(cs.onSurface, cs.surfaceContainerHigh)
            val barRatio = ColorContrast.contrastRatio(barLabel, cs.surfaceContainerHigh)
            assertTrue(
                "Palette ${palette.key} bottom bar selected label contrast $barRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                barRatio >= ColorContrast.WCAG_AA_TEXT,
            )
        }

        assertTrue("Expected bauhaus palette in audit", "bauhaus" in auditedKeys)
        assertTrue("Expected metro_magenta palette in audit", "metro_magenta" in auditedKeys)
        assertTrue("Expected lcars_tng palette in audit", "lcars_tng" in auditedKeys)
        assertTrue("Expected retro_os palette in audit", "retro_os" in auditedKeys)
        assertTrue("Expected paper palette in audit", "paper" in auditedKeys)
        assertTrue("Expected deep palette in audit", "deep" in auditedKeys)
        assertTrue("Expected charcoal palette in audit", "charcoal" in auditedKeys)

        assertEquals(RoundedCornerShape(999.dp), LookResolver.navIndicatorShapeFor(m3Layout))

        // Synthetic low-contrast custom palette pair must still be lifted to WCAG AA 4.5:1.
        val syntheticBg = Color(0xFF444444)
        val syntheticFg = Color(0xFF666666)
        val guarded = resolveM3ExpressiveSelectedNavLabelColor(syntheticFg, syntheticBg)
        assertTrue(
            "Guarded synthetic label contrast must be >= ${ColorContrast.WCAG_AA_TEXT}",
            ColorContrast.contrastRatio(guarded, syntheticBg) >= ColorContrast.WCAG_AA_TEXT,
        )
    }

    @Test
    fun everyShellRenderingCompactRailHeader_wiresMergedHeaderChromeBudget() {
        val shellFiles = listOf(
            "Root.kt",
            "RootMainEffects.kt",
            "RootMainActiveContent.kt",
            "RootMainShellHost.kt",
            "RootNavigationEffects.kt",
            "RootModalAndOverlayHosts.kt",
            "RootDestinationRouting.kt",
            "RootNavChromeShells.kt",
            "RootNavMetroAndRuleShells.kt",
            "RootNavEditorialAndDockShells.kt",
            "CompactDockShell.kt",
            "RootLcarsShell.kt",
            "RootOrbitalShell.kt",
            "ClassicWinampShell.kt",
            "ClassicWin95Shell.kt",
            "ClassicFrutigerAeroShell.kt",
            "ClassicPspXmbShell.kt",
            "ClassicMacAquaShell.kt",
            "CanonicalPackShells.kt",
            "DesignPackShells.kt",
            "PipBoyConsoleShell.kt",
            "StargateCommandShell.kt",
        )
        val shellDeclRegex = Regex("""(?:private|internal)\s+fun\s+(\w+Shell)\s*\(""")
        val auditedShells = mutableListOf<String>()
        val missingBudgets = mutableListOf<String>()

        for (fileName in shellFiles) {
            val src = uiFile(fileName)
            var match = shellDeclRegex.find(src)
            while (match != null) {
                val shellName = match.groupValues[1]
                val body = if (fileName == "RootLcarsShell.kt" && shellName == "LcarsSplitFrameShell") {
                    sliceFunction(src, match.value) + "\n" + uiFile("LcarsSplitFrameSections.kt")
                } else {
                    sliceFunction(src, match.value)
                }
                if ("ShellCompactRailHeaderSection(" in body) {
                    auditedShells += "$fileName:$shellName"
                    val hasBaseHeader = "baseHeaderHeight =" in body
                    val hasMinHeader = "minHeaderHeight =" in body
                    if (!hasBaseHeader || !hasMinHeader) {
                        missingBudgets += "$fileName:$shellName (baseHeaderHeight=$hasBaseHeader, minHeaderHeight=$hasMinHeader)"
                    }
                }
                match = match.next()
            }
        }

        assertTrue(
            "Expected at least 20 shells rendering ShellCompactRailHeaderSection, found ${auditedShells.size}: $auditedShells",
            auditedShells.size >= 20,
        )
        assertTrue(
            "Every shell rendering ShellCompactRailHeaderSection must wire baseHeaderHeight and minHeaderHeight:\n" +
                missingBudgets.joinToString("\n"),
            missingBudgets.isEmpty(),
        )
    }

    @Test
    fun adaptiveRailOverflowAndCyberpunkAccent_enforceFocusRingFocusGroupAndWcagContrast() {
        val primitivesSrc = shellChromeSources()
        val canonicalPackSrc = uiFile("CanonicalPackShells.kt")

        val overflowButtonBody = sliceFunction(primitivesSrc, "private fun AdaptiveRailOverflowButton(")
        assertTrue(
            "AdaptiveRailOverflowButton must create an explicit MutableInteractionSource",
            "MutableInteractionSource()" in overflowButtonBody,
        )
        assertTrue(
            "AdaptiveRailOverflowButton must attach linkpointFocusRingIndicator with navIndicatorShape",
            "linkpointFocusRingIndicator(" in overflowButtonBody &&
                "look.navIndicatorShape" in overflowButtonBody,
        )
        assertTrue(
            "AdaptiveRailOverflowButton must use audioClickable with explicit interactionSource and ripple()",
            "audioClickable(" in overflowButtonBody &&
                "interactionSource = interactionSource" in overflowButtonBody &&
                "indication = ripple()" in overflowButtonBody &&
                "role = Role.Button" in overflowButtonBody,
        )
        assertTrue(
            "AdaptiveRailOverflowButton must resolve chevron tint via resolveAdaptiveNavOverflowChevronTint",
            "resolveAdaptiveNavOverflowChevronTint(" in overflowButtonBody &&
                "fadeColor = resolvedFadeBase" in overflowButtonBody,
        )
        assertFalse(
            "AdaptiveRailOverflowButton must not hardcode raw cs.primary.copy(alpha = 0.88f)",
            "cs.primary.copy(alpha = 0.88f)" in overflowButtonBody,
        )
        assertTrue(
            "AdaptiveRailOverflowButton must preserve 48dp minimum touch target",
            "minimumInteractiveComponentSize()" in overflowButtonBody &&
                "defaultMinSize(minHeight = 48.dp)" in overflowButtonBody,
        )

        val scrollableRailBody = sliceFunction(primitivesSrc, "internal fun ScrollableShellRail(")
        assertTrue(
            "ScrollableShellRail scrollable Column must attach focusGroup() alongside verticalScroll and selectableGroup",
            ".focusGroup()" in scrollableRailBody &&
                ".verticalScroll(scrollState)" in scrollableRailBody &&
                ".selectableGroup()" in scrollableRailBody,
        )

        val cyberpunkBody = sliceFunction(canonicalPackSrc, "internal fun CyberpunkShell(")
        assertTrue(
            "CyberpunkShell 3dp top rail accent bar must use cyberpunkChrome.railDivider",
            "CYBERPUNK_RAIL_TOP_ACCENT_HEIGHT" in cyberpunkBody &&
                ".background(cyberpunkChrome.railDivider)" in cyberpunkBody,
        )
        assertFalse(
            "CyberpunkShell must not paint top rail accent bar with raw cs.primary",
            ".background(cs.primary)" in cyberpunkBody,
        )

        // Behavioral verification across all 64 palettes for opaque and frosted rail overflow chevrons.
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra)
            val opaqueTint = resolveAdaptiveNavOverflowChevronTint(
                colorScheme = cs,
                look = look,
                surfaceTreatment = SurfaceTreatment.STANDARD,
                fadeColor = cs.surfaceContainerLowest,
                glassEnabled = true,
            )
            assertTrue(
                "${palette.key}: opaque rail overflow chevron must satisfy WCAG_AA_CHROME",
                ColorContrast.contrastRatio(opaqueTint, cs.surfaceContainerLowest) >= ColorContrast.WCAG_AA_CHROME,
            )

            val frostedCs = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val frostedExtra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val frostedLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, frostedCs, frostedExtra)
            assertEquals(
                "${palette.key}: frosted rail overflow chevron must use liquidGlassForeground when glass is enabled",
                frostedLook.liquidGlassForeground,
                resolveAdaptiveNavOverflowChevronTint(
                    colorScheme = frostedCs,
                    look = frostedLook,
                    surfaceTreatment = SurfaceTreatment.FROSTED,
                    fadeColor = frostedCs.surfaceContainerHigh,
                    glassEnabled = true,
                ),
            )
        }
    }

    @Test
    fun metroPivotShell_passesMatchingOverflowFadeColorAndEnforcesWcagChevronContrast() {
        val rootNavSrc = uiFile("RootNavMetroAndRuleShells.kt")
        val metroBody = sliceFunction(rootNavSrc, "internal fun MetroPivotShell(")

        val pivotNavBarMatch = Regex(
            """shell_metro_pivot[\s\S]*?AdaptiveCompactNavBar\s*\([\s\S]*?overflowFadeColor\s*=\s*cs\.background\b[\s\S]*?bottomBar\s*=""",
        ).find(metroBody)
        assertTrue(
            "MetroPivotShell shell_metro_pivot AdaptiveCompactNavBar must pass overflowFadeColor = cs.background",
            pivotNavBarMatch != null,
        )

        val appBarNavBarMatch = Regex(
            """bottomBar\s*=[\s\S]*?shell_metro_appbar[\s\S]*?AdaptiveCompactNavBar\s*\([\s\S]*?overflowFadeColor\s*=\s*cs\.surfaceContainerLow\b""",
        ).find(metroBody)
        assertTrue(
            "MetroPivotShell shell_metro_appbar AdaptiveCompactNavBar must pass overflowFadeColor = cs.surfaceContainerLow",
            appBarNavBarMatch != null,
        )

        // Behavioral verification across all Metro palettes and all 64 palettes paired with LayoutPacks.METRO.
        val metroPaletteKeys = listOf("metro", "metro_zune", "metro_magenta", "metro_cyan")
        for (key in metroPaletteKeys) {
            val palette = Palettes.byKey(key)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
            assertEquals(
                "Expected Metro palette '$key' background to be pure black",
                Color(0xFF000000),
                cs.background,
            )
        }

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.METRO)
            val look = LookResolver.resolve(LayoutPacks.METRO, cs, extra)

            val pivotChevronTint = resolveAdaptiveNavOverflowChevronTint(
                colorScheme = cs,
                look = look,
                surfaceTreatment = look.surfaceTreatment,
                fadeColor = cs.background,
                glassEnabled = true,
            )
            assertTrue(
                "${palette.key}: Metro pivot overflow chevron must satisfy WCAG_AA_CHROME against cs.background",
                ColorContrast.contrastRatio(pivotChevronTint, cs.background) >= ColorContrast.WCAG_AA_CHROME,
            )

            val appBarChevronTint = resolveAdaptiveNavOverflowChevronTint(
                colorScheme = cs,
                look = look,
                surfaceTreatment = look.surfaceTreatment,
                fadeColor = cs.surfaceContainerLow,
                glassEnabled = true,
            )
            assertTrue(
                "${palette.key}: Metro compact app bar overflow chevron must satisfy WCAG_AA_CHROME against cs.surfaceContainerLow",
                ColorContrast.contrastRatio(appBarChevronTint, cs.surfaceContainerLow) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun winampClassicShell_passesMatchingOverflowFadeColorAndEnforcesWcagChevronContrast() {
        val winampSrc = uiFile("ClassicWinampShell.kt")
        val winampBody = sliceFunction(winampSrc, "internal fun WinampClassicShell(")

        val dockNavBarMatch = Regex(
            """shell_winamp_dock[\s\S]*?AdaptiveCompactNavBar\s*\([\s\S]*?overflowFadeColor\s*=\s*cs\.surfaceContainerHigh\b""",
        ).find(winampBody)
        assertTrue(
            "WinampClassicShell shell_winamp_dock AdaptiveCompactNavBar must pass overflowFadeColor = cs.surfaceContainerHigh",
            dockNavBarMatch != null,
        )

        val winampPalette = Palettes.byKey("winamp_classic")
        val winampCs = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        assertTrue(
            "winamp_classic surfaceContainerHigh must differ from surface so matching overflowFadeColor prevents a dark chevron patch",
            winampCs.surfaceContainerHigh != winampCs.surface,
        )

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.WINAMP, cs, extra, highContrast = highContrast)
                val expectedFloor = if (highContrast) {
                    LookResolver.HIGH_CONTRAST_CHROME_FLOOR
                } else {
                    ColorContrast.WCAG_AA_CHROME
                }
                val chevronTint = resolveAdaptiveNavOverflowChevronTint(
                    colorScheme = cs,
                    look = look,
                    surfaceTreatment = look.surfaceTreatment,
                    fadeColor = cs.surfaceContainerHigh,
                    glassEnabled = true,
                )
                val ratio = ColorContrast.contrastRatio(chevronTint, cs.surfaceContainerHigh.copy(alpha = 1f))
                assertTrue(
                    "${palette.key} (highContrast=$highContrast): Winamp compact dock overflow chevron must satisfy >= $expectedFloor against cs.surfaceContainerHigh, got $ratio",
                    ratio >= expectedFloor,
                )
            }
        }
    }

    @Test
    fun m3ExpressiveShell_passesMatchingOverflowFadeColorAndEnforcesWcagChevronContrast() {
        val m3Src = uiFile("M3ExpressiveShell.kt")
        val m3Body = sliceFunction(m3Src, "internal fun M3ExpressiveShell(")

        val dockNavBarMatch = Regex(
            """shell_m3_expressive_dock[\s\S]*?AdaptiveCompactNavBar\s*\([\s\S]*?overflowFadeColor\s*=\s*cs\.surfaceContainerHigh\b""",
        ).find(m3Body)
        assertTrue(
            "M3ExpressiveShell shell_m3_expressive_dock AdaptiveCompactNavBar must pass overflowFadeColor = cs.surfaceContainerHigh",
            dockNavBarMatch != null,
        )

        val darkPalette = Palettes.byKey("material_design_dark")
        val darkCs = buildLinkpointColorScheme(darkPalette, LayoutPacks.M3_EXPRESSIVE)
        assertTrue(
            "material_design_dark surfaceContainerHigh must differ from surface so matching overflowFadeColor prevents a dark chevron patch",
            darkCs.surfaceContainerHigh != darkCs.surface,
        )

        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, cs, extra, highContrast = highContrast)
                val expectedFloor = if (highContrast) {
                    LookResolver.HIGH_CONTRAST_CHROME_FLOOR
                } else {
                    ColorContrast.WCAG_AA_CHROME
                }
                val chevronTint = resolveAdaptiveNavOverflowChevronTint(
                    colorScheme = cs,
                    look = look,
                    surfaceTreatment = look.surfaceTreatment,
                    fadeColor = cs.surfaceContainerHigh,
                    glassEnabled = true,
                )
                val ratio = ColorContrast.contrastRatio(chevronTint, cs.surfaceContainerHigh.copy(alpha = 1f))
                assertTrue(
                    "${palette.key} (highContrast=$highContrast): M3 Expressive compact dock overflow chevron must satisfy >= $expectedFloor against cs.surfaceContainerHigh, got $ratio",
                    ratio >= expectedFloor,
                )
            }
        }
    }
}

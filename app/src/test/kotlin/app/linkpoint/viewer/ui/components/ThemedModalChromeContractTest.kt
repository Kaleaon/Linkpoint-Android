package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopShadowSpec
import app.linkpoint.viewer.theme.DialogFooterBackgroundRole
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.resolveDesktopCameraHudShadowElevation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Exhaustive JVM contract tests for Linkpoint's shared [ThemedDialog] and [ThemedBottomSheet]
 * primitives:
 * 1. WCAG 2.2 AA contrast verification (`>= 4.5:1` text, `>= 3.0:1` borders and drag handles)
 *    across all 62 [Palettes.ALL] × 21 [LayoutPacks.ALL] (1,302 combinations).
 * 2. Pack-native sheet top corner geometry ([sheetTopShapeFor]) and drag-handle styling
 *    ([sheetDragHandleStyleFor]) across all 21 layout packs.
 * 3. Source-scanning guardrail preventing any raw Material 3 `AlertDialog` anywhere under
 *    `viewer/ui/` and any raw `ModalBottomSheet` outside `components/ThemedBottomSheet.kt`.
 * 4. Accessibility & composition contract verification for [ThemedDialog], [ThemedBottomSheet],
 *    and [ConfirmDestructiveDialog].
 */
class ThemedModalChromeContractTest {

    private fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")
    }

    private fun resolveRepoRoot(): File = listOf(File("."), File(".."))
        .firstOrNull { File(it, "tools/ci/ui_token_exemption_manifest.json").isFile }
        ?: error("Could not locate repository root containing tools/ci/ui_token_exemption_manifest.json from ${File(".").absolutePath}")

    private fun resolveUiDirs(): List<File> {
        val repoRoot = resolveRepoRoot()
        val manifestFile = File(repoRoot, "tools/ci/ui_token_exemption_manifest.json")
        val rawJson = manifestFile.inputStream().use { it.readBytes().toString(Charsets.UTF_8) }
        val roots = Json.parseToJsonElement(rawJson)
            .jsonObject
            .getValue("ui_kotlin_source_roots")
            .jsonArray
            .map { it.jsonPrimitive.content }
        return roots.map { relRoot ->
            val dir = File(repoRoot, relRoot)
            check(dir.isDirectory) {
                "Could not locate UI Kotlin source root '$relRoot' declared in tools/ci/ui_token_exemption_manifest.json from ${repoRoot.absolutePath}"
            }
            dir
        }
    }

    private fun listUiKotlinFiles(uiDir: File): List<Pair<String, File>> = (listOf(uiDir) + resolveUiDirs())
        .distinctBy { it.canonicalFile }
        .flatMap { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .map { dir.toPath().relativize(it.toPath()).toString().replace('\\', '/') to it }
                .toList()
        }
        .sortedBy { it.first }

    private fun loadUiFileSources(uiDir: File): Map<String, String> {
        val repoRootPath = resolveRepoRoot().toPath()
        val result = linkedMapOf<String, String>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val key = if (relPath !in result) {
                relPath
            } else {
                repoRootPath.relativize(file.toPath()).toString().replace('\\', '/')
            }
            result[key] = readSourceLines(file).joinToString("\n")
        }
        return result
    }

    private fun readSourceLines(file: File): List<String> = file.readLines()

    private fun extractTopLevelCallArgs(
        lines: List<String>,
        startLine: Int,
        startCol: Int,
        maxLines: Int = 60,
    ): String {
        val topLevel = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var started = false
        var lineIdx = startLine
        var col = startCol
        loop@ while (lineIdx < lines.size && lineIdx < startLine + maxLines) {
            val cur = lines[lineIdx]
            while (col < cur.length) {
                val ch = cur[col]
                when (ch) {
                    '(' -> {
                        parenDepth++
                        started = true
                    }

                    ')' -> {
                        parenDepth--
                        if (started && parenDepth == 0) break@loop
                    }

                    '{' -> braceDepth++

                    '}' -> if (braceDepth > 0) braceDepth--

                    else -> {
                        if (started && parenDepth == 1 && braceDepth == 0) {
                            topLevel.append(ch)
                        }
                    }
                }
                col++
            }
            if (started && parenDepth == 1 && braceDepth == 0) {
                topLevel.append(' ')
            }
            lineIdx++
            col = 0
        }
        return topLevel.toString()
    }

    private fun assertMinContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val actual = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(actual)}:1 < ${"%.1f".format(minRatio)}:1",
            actual >= minRatio - 0.01,
        )
    }

    @Test
    fun modalChromeTokensMeetWcagAaAcrossAll64PalettesBy21LayoutPacks() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)
        val typography = Typography()

        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, scheme, extra)
                val tokens = modalChromeTokens(
                    pack = pack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                )

                // Shader-backed FROSTED and GLOSS packs must keep Surface transparent while preserving opaqueSurfaceRef
                val treatment = LookResolver.surfaceTreatmentFor(pack)
                if (treatment == SurfaceTreatment.FROSTED || treatment == SurfaceTreatment.GLOSS) {
                    assertEquals(
                        "$tag ($treatment) modal surfaceColor must be Color.Transparent",
                        Color.Transparent,
                        tokens.surfaceColor,
                    )
                } else {
                    assertEquals(
                        "$tag ($treatment) modal surfaceColor must match opaqueSurfaceRef",
                        tokens.opaqueSurfaceRef,
                        tokens.surfaceColor,
                    )
                    if (treatment == SurfaceTreatment.AQUA_PORCELAIN) {
                        val modalElevation = chromeElevationFor(
                            shadowPolicy = tokens.panelStyle.shadowPolicy,
                            elevatedShadow = 12.dp,
                            bevelShadow = 3.dp,
                            isTransparentSurface = tokens.surfaceColor == Color.Transparent,
                        )
                        assertEquals(
                            "$tag AQUA_PORCELAIN modal must preserve elevated shadow",
                            12.dp,
                            modalElevation.shadow,
                        )
                    }
                }
                assertEquals(
                    "$tag opaqueSurfaceRef must remain fully opaque for contrast math",
                    1f,
                    tokens.opaqueSurfaceRef.alpha,
                    0.001f,
                )

                // WCAG 2.2 AA text contrast >= 4.5:1
                assertMinContrast(
                    "$tag content vs surface",
                    tokens.contentColor,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$tag headerFg vs headerBg",
                    tokens.headerForeground,
                    tokens.headerBackgroundRef,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$tag subtitle vs subtitleBg",
                    tokens.subtitleColor,
                    tokens.subtitleBackgroundRef,
                    ColorContrast.WCAG_AA_TEXT,
                )
                val headerSubtitleBg = when {
                    tokens.panelStyle.headerBackground == Color.Transparent -> tokens.opaqueSurfaceRef

                    tokens.panelStyle.headerBackground.alpha < 1f -> ColorContrast.compositeOver(
                        tokens.panelStyle.headerBackground,
                        tokens.opaqueSurfaceRef,
                    )

                    else -> tokens.headerBackgroundRef
                }
                assertMinContrast(
                    "$tag headerSubtitle vs headerSubtitleBg",
                    tokens.panelStyle.headerSubtitleColor,
                    headerSubtitleBg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                if (tokens.panelStyle.headerBackground != Color.Transparent &&
                    tokens.panelStyle.headerBackground.alpha >= 1f &&
                    tokens.panelStyle.headerBackground != headerSubtitleBg
                ) {
                    assertMinContrast(
                        "$tag headerSubtitle vs headerBackground",
                        tokens.panelStyle.headerSubtitleColor,
                        tokens.panelStyle.headerBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }
                assertMinContrast(
                    "$tag destructiveContent vs destructiveContainer",
                    tokens.destructiveContent,
                    tokens.destructiveContainer,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$tag dismissContent vs surface",
                    tokens.dismissContent,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_TEXT,
                )

                val isBeveled = pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.WIN95_CLASSIC
                val isFrameOwned = LookResolver.toolPanelChromeFor(pack).frameOwnsOuterBorder
                if (isBeveled || isFrameOwned || treatment == SurfaceTreatment.FROSTED || treatment == SurfaceTreatment.GLOSS || pack.look.card == CardStyle.TONAL) {
                    assertNull(
                        "$tag ($treatment) modal must suppress outer Surface border for bevel, frame-owned perimeter, frosted/gloss rim, or borderless tonal hierarchy",
                        tokens.border,
                    )
                } else {
                    assertNotNull("$tag ($treatment) modal must retain outer Surface border", tokens.border)
                }

                // WCAG 2.2 AA non-text UI component contrast >= 3.0:1
                assertMinContrast(
                    "$tag borderColor vs surface",
                    tokens.borderColor,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "$tag dragHandleColor vs surface",
                    tokens.dragHandleColor,
                    tokens.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun frostedModalChromeTokensMeetWcagAaAgainstLiquidGlassEnvelopeAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = LayoutPacks.ALL.filter { LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED }
        assertEquals(
            setOf(
                NavChrome.ORBITAL_HUD,
                NavChrome.LIQUID_GLASS,
                NavChrome.BOTTOM_DOCK,
                NavChrome.PSP_XMB,
            ),
            frostedPacks.map { it.navChrome }.toSet(),
        )
        val typography = Typography()
        val modalGlassAlpha = 0.88f
        val modalGlassRefraction = 0.95f

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val resolved = LookResolver.resolve(
                    pack,
                    scheme,
                    extra,
                    palette.effects,
                    palette.desktopAdaptation,
                )
                val tokens = modalChromeTokens(
                    pack = pack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                    glassEnabled = true,
                )

                assertEquals("$tag frosted modal surfaceColor must be Transparent", Color.Transparent, tokens.surfaceColor)
                assertNull("$tag frosted modal border must be null", tokens.border)
                assertEquals("$tag panelStyle.titleColor must match headerForeground", tokens.headerForeground, tokens.panelStyle.titleColor)
                assertEquals("$tag panelStyle.subtitleColor must match subtitleColor", tokens.subtitleColor, tokens.panelStyle.subtitleColor)

                val rawBaseTint = if (resolved.paletteOverlayEnabled) {
                    applyLiquidGlassOverlayTint(
                        tint = tokens.opaqueSurfaceRef,
                        overlayColor = resolved.paletteOverlayColor,
                        overlayOpacity = resolved.paletteOverlayOpacity,
                        overlayBlendMode = resolved.paletteOverlayBlendMode,
                    )
                } else {
                    tokens.opaqueSurfaceRef
                }
                val frostedTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = rawBaseTint,
                    alpha = modalGlassAlpha,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = modalGlassRefraction,
                )
                val compositeEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = frostedTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = modalGlassRefraction,
                )
                assertEquals("$tag composite envelope must have 4 surfaces", 4, compositeEnvelope.size)

                val bodySurfaces = listOf(tokens.opaqueSurfaceRef) + compositeEnvelope
                val headerBg = tokens.panelStyle.headerBackground
                val headerSurfaces = if (headerBg != Color.Transparent && headerBg.alpha < 1f) {
                    bodySurfaces.map { bg -> ColorContrast.compositeOver(headerBg, bg) }
                } else {
                    bodySurfaces
                }
                val subtitleSurfaces = if (tokens.panelStyle.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER) {
                    bodySurfaces
                } else {
                    headerSurfaces
                }

                bodySurfaces.forEachIndexed { idx, bg ->
                    assertMinContrast("$tag contentColor vs body[$idx]", tokens.contentColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag dismissContent vs body[$idx]", tokens.dismissContent, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag borderColor vs body[$idx]", tokens.borderColor, bg, ColorContrast.WCAG_AA_CHROME)
                    assertMinContrast("$tag dragHandleColor vs body[$idx]", tokens.dragHandleColor, bg, ColorContrast.WCAG_AA_CHROME)
                }
                headerSurfaces.forEachIndexed { idx, bg ->
                    assertMinContrast("$tag headerForeground vs header[$idx]", tokens.headerForeground, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag panelStyle.titleColor vs header[$idx]", tokens.panelStyle.titleColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag panelStyle.headerSubtitleColor vs header[$idx]", tokens.panelStyle.headerSubtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag panelStyle.closeIconTint vs header[$idx]", tokens.panelStyle.closeIconTint, bg, ColorContrast.WCAG_AA_CHROME)
                }
                subtitleSurfaces.forEachIndexed { idx, bg ->
                    assertMinContrast("$tag subtitleColor vs subtitle[$idx]", tokens.subtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                }

                // Opaque fallback when glassEnabled = false must remain WCAG AA compliant
                val opaqueTokens = modalChromeTokens(
                    pack = pack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = resolved,
                    glassEnabled = false,
                )
                assertEquals("$tag opaque fallback surfaceColor must match opaqueSurfaceRef", opaqueTokens.opaqueSurfaceRef, opaqueTokens.surfaceColor)
                assertMinContrast("$tag opaque contentColor vs surface", opaqueTokens.contentColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag opaque headerForeground vs headerBg", opaqueTokens.headerForeground, opaqueTokens.headerBackgroundRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag opaque subtitleColor vs subtitleBg", opaqueTokens.subtitleColor, opaqueTokens.subtitleBackgroundRef, ColorContrast.WCAG_AA_TEXT)
                val opaqueHeaderSubtitleBg = when {
                    opaqueTokens.panelStyle.headerBackground == Color.Transparent -> opaqueTokens.opaqueSurfaceRef

                    opaqueTokens.panelStyle.headerBackground.alpha < 1f -> ColorContrast.compositeOver(
                        opaqueTokens.panelStyle.headerBackground,
                        opaqueTokens.opaqueSurfaceRef,
                    )

                    else -> opaqueTokens.headerBackgroundRef
                }
                assertMinContrast(
                    "$tag opaque headerSubtitleColor vs headerSubtitleBg",
                    opaqueTokens.panelStyle.headerSubtitleColor,
                    opaqueHeaderSubtitleBg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast("$tag opaque dismissContent vs surface", opaqueTokens.dismissContent, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag opaque borderColor vs surface", opaqueTokens.borderColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag opaque dragHandleColor vs surface", opaqueTokens.dragHandleColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)
            }
        }
    }

    @Test
    fun sheetTopShapeAndDragHandleMatchEveryLayoutPackFamily() {
        assertEquals(21, LayoutPacks.ALL.size)

        for (pack in LayoutPacks.ALL) {
            val shape = sheetTopShapeFor(pack)
            val handle = sheetDragHandleStyleFor(pack)

            when (pack.look.card) {
                CardStyle.CAP -> {
                    assertTrue("${pack.key} must use RoundedCornerShape", shape is RoundedCornerShape)
                    assertEquals("${pack.key} must use LCARS dual capsule handle", SheetDragHandleStyle.LCARS_DUAL_CAPSULE, handle)
                }

                CardStyle.CHAMFER -> {
                    assertTrue("${pack.key} must use CutCornerShape", shape is CutCornerShape)
                    val expectedHandle = if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
                        SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE
                    } else {
                        SheetDragHandleStyle.CHAMFERED_BAR
                    }
                    assertEquals("${pack.key} drag handle must match Stargate vs Cyberpunk", expectedHandle, handle)
                }

                CardStyle.FLAT -> {
                    assertEquals("${pack.key} must use sharp RectangleShape", RectangleShape, shape)
                    assertEquals("${pack.key} must use sharp bar handle", SheetDragHandleStyle.SHARP_BAR, handle)
                }

                CardStyle.CRT -> {
                    assertTrue("${pack.key} (CRT) must use RoundedCornerShape", shape is RoundedCornerShape)
                    assertEquals("${pack.key} (CRT) must use terminal rule handle", SheetDragHandleStyle.TERMINAL_RULE, handle)
                }

                CardStyle.BOX -> {
                    if (pack.cornerSmall == 0.dp) {
                        assertEquals("${pack.key} (0dp BOX) must use RectangleShape", RectangleShape, shape)
                    } else {
                        assertTrue("${pack.key} (rounded BOX) must use RoundedCornerShape", shape is RoundedCornerShape)
                    }
                    if (pack.navChrome == NavChrome.PIP_BOY || pack.navChrome == NavChrome.BOTTOM_TERMINAL) {
                        assertEquals("${pack.key} must use terminal rule handle", SheetDragHandleStyle.TERMINAL_RULE, handle)
                    } else if (pack.cornerSmall == 0.dp) {
                        assertEquals("${pack.key} must use sharp bar handle", SheetDragHandleStyle.SHARP_BAR, handle)
                    } else {
                        assertEquals("${pack.key} must use rounded pill handle", SheetDragHandleStyle.ROUNDED_PILL, handle)
                    }
                }

                CardStyle.RULE, CardStyle.QUIET -> {
                    val leadingShape = sheetLeadingEdgeShapeFor(pack)
                    if (pack.cornerMedium == 0.dp) {
                        assertEquals("${pack.key} (0dp ${pack.look.card}) must use RectangleShape", RectangleShape, shape)
                        assertEquals("${pack.key} (0dp ${pack.look.card}) leading edge must use RectangleShape", RectangleShape, leadingShape)
                    } else {
                        assertTrue("${pack.key} (rounded ${pack.look.card}) must use RoundedCornerShape", shape is RoundedCornerShape)
                        assertTrue("${pack.key} (rounded ${pack.look.card}) leading edge must use RoundedCornerShape", leadingShape is RoundedCornerShape)
                    }
                    val expectedHandle = when {
                        pack.navChrome == NavChrome.LEFT_RAIL -> SheetDragHandleStyle.ART_DECO_STEPPED_RULE
                        pack.isSharpCorners -> SheetDragHandleStyle.SHARP_BAR
                        else -> SheetDragHandleStyle.ROUNDED_PILL
                    }
                    assertEquals(
                        "${pack.key} drag handle must match sharp vs rounded corner profile",
                        expectedHandle,
                        handle,
                    )
                }

                CardStyle.BEVEL -> {
                    if (pack.cornerSmall == 0.dp || pack.cornerMedium == 0.dp) {
                        assertEquals("${pack.key} (sharp BEVEL) must use RectangleShape", RectangleShape, shape)
                        assertEquals("${pack.key} (sharp BEVEL) must use sharp bar handle", SheetDragHandleStyle.SHARP_BAR, handle)
                    } else {
                        assertTrue("${pack.key} (rounded BEVEL) must use RoundedCornerShape", shape is RoundedCornerShape)
                        assertEquals("${pack.key} (rounded BEVEL) must use rounded pill handle", SheetDragHandleStyle.ROUNDED_PILL, handle)
                    }
                }

                CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> {
                    if (pack.isSharpCorners) {
                        assertEquals("${pack.key} (sharp ${pack.look.card}) must use RectangleShape", RectangleShape, shape)
                        assertEquals("${pack.key} (sharp ${pack.look.card}) must use sharp bar handle", SheetDragHandleStyle.SHARP_BAR, handle)
                    } else {
                        assertTrue("${pack.key} must use RoundedCornerShape", shape is RoundedCornerShape)
                        assertEquals("${pack.key} must use rounded pill handle", SheetDragHandleStyle.ROUNDED_PILL, handle)
                    }
                }
            }
        }
    }

    @Test
    fun noRawMaterial3AlertDialogOrModalBottomSheetRemainsOutsideThemedBottomSheet() {
        val uiDir = resolveUiDir()
        val alertDialogCallRegex = Regex("""\bAlertDialog\s*\(""")
        val alertDialogImportRegex = Regex("""^\s*import\s+androidx\.compose\.material3\.AlertDialog\b""")
        val bottomSheetCallRegex = Regex("""\bModalBottomSheet\s*\(""")
        val bottomSheetImportRegex = Regex("""^\s*import\s+androidx\.compose\.material3\.ModalBottomSheet\b""")
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            readSourceLines(file).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (alertDialogCallRegex.containsMatchIn(line) || alertDialogImportRegex.containsMatchIn(line)) {
                    violations += "$relPath:${idx + 1} (raw AlertDialog): $trimmed"
                }
                if (relPath != "components/ThemedBottomSheet.kt" &&
                    (bottomSheetCallRegex.containsMatchIn(line) || bottomSheetImportRegex.containsMatchIn(line))
                ) {
                    violations += "$relPath:${idx + 1} (raw ModalBottomSheet): $trimmed"
                }
            }
        }

        assertTrue(
            "Found forbidden raw Material 3 AlertDialog or ModalBottomSheet usage under viewer/ui/ " +
                "(use ThemedDialog or ThemedBottomSheet instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun evaluateDirectThemedModalDialogContract(
        fileSources: Map<String, String>,
        allowlist: Set<String> = DIRECT_THEMED_MODAL_DIALOG_ALLOWLIST,
    ): List<String> {
        val modalDialogCallRegex = Regex("""\bThemedModalDialog\s*\(""")
        val matchedAllowlist = mutableSetOf<String>()
        val violations = mutableListOf<String>()

        for ((relPath, source) in fileSources.entries.sortedBy { it.key }) {
            if (relPath.startsWith("components/")) continue
            val masked = app.linkpoint.viewer.CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
            masked.lineSequence().forEachIndexed { idx, line ->
                if (!modalDialogCallRegex.containsMatchIn(line)) return@forEachIndexed
                if (relPath in allowlist) {
                    matchedAllowlist += relPath
                } else {
                    violations += "$relPath:${idx + 1}: direct ThemedModalDialog(...) call outside components/ " +
                        "(migrate to ThemedDialog or audit and allowlist full-screen host)"
                }
            }
        }

        for (relPath in allowlist.sorted()) {
            if (relPath !in matchedAllowlist) {
                violations += "$relPath: stale direct ThemedModalDialog allowlist entry " +
                    "(0 remaining ThemedModalDialog calls; remove from allowlist)"
            }
        }

        return violations
    }

    @Test
    fun noUnallowlistedDirectThemedModalDialogCallsOutsideComponents() {
        val uiDir = resolveUiDir()
        val fileSources = listUiKotlinFiles(uiDir).associate { (relPath, file) ->
            relPath to readSourceLines(file).joinToString("\n")
        }
        val violations = evaluateDirectThemedModalDialogContract(fileSources)

        assertTrue(
            "Found forbidden direct ThemedModalDialog calls outside viewer/ui/components/ " +
                "or stale allowlist entries (use ThemedDialog instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun directThemedModalDialogContractRejectsUnallowlistedCallAndStaleAllowlistEntry() {
        val allowlist = setOf("AllowedHost.kt", "StaleHost.kt")
        val fixture = mapOf(
            "components/ThemedBottomSheet.kt" to "fun Sheet() { ThemedModalDialog(onDismissRequest = {}, paneTitle = \"x\") {} }",
            "AllowedHost.kt" to "fun Allowed() { ThemedModalDialog(onDismissRequest = {}, paneTitle = \"x\") {} }",
            "StaleHost.kt" to "fun Migrated() { ThemedDialog(title = \"x\", onDismissRequest = {}) {} }",
            "NewRegressionDialog.kt" to "fun Bad() { ThemedModalDialog(onDismissRequest = {}, paneTitle = \"x\") {} }",
        )

        val violations = evaluateDirectThemedModalDialogContract(fixture, allowlist)
        assertEquals(2, violations.size)
        assertTrue(
            "Expected unallowlisted call violation, got: $violations",
            violations.any { it.startsWith("NewRegressionDialog.kt:1: direct ThemedModalDialog") },
        )
        assertTrue(
            "Expected stale allowlist violation, got: $violations",
            violations.any { it.startsWith("StaleHost.kt: stale direct ThemedModalDialog allowlist entry") },
        )
    }

    companion object {
        private val DIRECT_THEMED_MODAL_DIALOG_ALLOWLIST: Set<String> = setOf(
            "AutoReplaceSettingsDialogHost.kt",
            "MaterialEditorDialog.kt",
            "ArSpatialInspectorSheet.kt",
            "OfflineDressingRoomSheet.kt",
        )
    }

    @Test
    fun noStructuralControlOverridesPackShapeWithCircleShape() {
        val uiDir = resolveUiDir()
        val controlCallRegex = Regex(
            """(?<![A-Za-z0-9_])(ThemedButton|ThemedTextField|ThemedClickableSurface|Surface)\s*\(""",
        )
        val circleShapeArgRegex = Regex("""\bshape\s*=\s*CircleShape\b""")
        val circleShapeTokenRegex = Regex("""\bCircleShape\b""")

        // All map pins and structural controls now use theme look shapes; no CircleShape
        // overrides remain on guarded structural controls.
        val circularClickableSurfaceAllowlist = emptySet<String>()
        val circularSurfaceAllowlist = emptySet<String>()

        val matchedCircularClickableSurfaceFiles = mutableSetOf<String>()
        val matchedCircularSurfaceFiles = mutableSetOf<String>()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val lines = readSourceLines(file)
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (
                    relPath in setOf(
                        "SnapshotPreviewSheet.kt",
                        "SnapshotPreviewSections.kt",
                        "SnapshotPreviewMediaSupport.kt",
                    ) &&
                    circleShapeTokenRegex.find(line) != null
                ) {
                    violations += "$relPath:${idx + 1} (CircleShape in SnapshotPreviewSheet): $trimmed"
                }
                val match = controlCallRegex.find(line) ?: return@forEachIndexed
                val controlName = match.groupValues[1]
                val topLevelArgs = extractTopLevelCallArgs(lines, idx, match.range.first)
                if (circleShapeArgRegex.find(topLevelArgs) == null) return@forEachIndexed

                val isAllowed = when (controlName) {
                    "ThemedClickableSurface" -> {
                        if (relPath in circularClickableSurfaceAllowlist) {
                            matchedCircularClickableSurfaceFiles += relPath
                            true
                        } else {
                            false
                        }
                    }

                    "Surface" -> {
                        if (relPath in circularSurfaceAllowlist) {
                            matchedCircularSurfaceFiles += relPath
                            true
                        } else {
                            false
                        }
                    }

                    else -> false
                }
                if (!isAllowed) {
                    violations += "$relPath:${idx + 1} ($controlName shape = CircleShape): $trimmed"
                }
            }
        }

        for (relPath in circularClickableSurfaceAllowlist) {
            if (relPath !in matchedCircularClickableSurfaceFiles) {
                violations += "$relPath: stale circularClickableSurfaceAllowlist entry " +
                    "(0 remaining ThemedClickableSurface shape = CircleShape calls; remove from allowlist)"
            }
        }
        for (relPath in circularSurfaceAllowlist) {
            if (relPath !in matchedCircularSurfaceFiles) {
                violations += "$relPath: stale circularSurfaceAllowlist entry " +
                    "(0 remaining Surface shape = CircleShape calls; remove from allowlist)"
            }
        }

        assertTrue(
            "Found forbidden structural `shape = CircleShape` overrides under viewer/ui/ " +
                "(use LocalLinkpointLook.current.buttonShape / chipShape / badgeShape / inputShape / segShape " +
                "or LocalLinkpointLayout.current.dragHandleShape() instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun themedModalPrimitivesPreserveAccessibilityAndConfirmDestructiveContract() {
        fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

        val componentsDir = File(
            resolveRepoRoot(),
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components",
        )
        val dialogSrc = loadPackage("viewer-ui-components", "app.linkpoint.viewer.ui.components")
        val sheetSrc = dialogSrc
        val confirmFile = File(componentsDir, "ConfirmDestructiveDialog.kt")
        assertTrue("Expected ConfirmDestructiveDialog.kt at ${confirmFile.path}", confirmFile.isFile)
        val confirmSrc = confirmFile.readText()
        val overlayFile = File(componentsDir, "AccessibleModalOverlayHost.kt")
        assertTrue("Expected AccessibleModalOverlayHost.kt at ${overlayFile.path}", overlayFile.isFile)
        val overlaySrc = overlayFile.readText()
        val controlsSrc = dialogSrc
        val eventReminderSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        fun assertAllPresent(source: String, requirements: List<Pair<String, String>>) {
            for ((needle, message) in requirements) {
                assertTrue(message, source.contains(needle))
            }
        }

        // ThemedDialog & ThemedModalDialog contracts
        assertAllPresent(
            dialogSrc,
            listOf(
                "LocalLinkpointLook.current" to "ThemedDialog must read LocalLinkpointLook",
                "modalChromeTokens(" to "ThemedDialog must compute modalChromeTokens",
                "accessibleOverlayPane(" to "ThemedDialog must apply accessibleOverlayPane",
                "NonModalPanelFocusEffect(" to "ThemedDialog must run NonModalPanelFocusEffect",
                "linkpointFocusableHeader(" to "ThemedDialog must bind linkpointFocusableHeader",
                ".onPreviewKeyEvent" to "ThemedDialog must intercept Escape via onPreviewKeyEvent",
                "shouldRouteOverlayEscapeToDismissHandler(" to "ThemedDialog must route Escape via shouldRouteOverlayEscapeToDismissHandler",
                "ThemedFlowActionRow(" to "ThemedDialog must use ThemedFlowActionRow for wrapping footers",
                ".imePadding()" to "ThemedDialog must preserve imePadding()",
                "SyncDialogWindowSystemBars()" to "ThemedDialog.kt must sync dialog window system bars",
                "blurBackdrop: Boolean = dimBehind" to "ThemedModalDialog must expose blurBackdrop defaulting to dimBehind",
                "RegisterBackdropBlurOverlay(enabled = blurBackdrop)" to "ThemedModalDialog must pass blurBackdrop directly to RegisterBackdropBlurOverlay",
                "SyncDialogWindowDimBehind(dimBehind = dimBehind)" to "ThemedModalDialog must keep SyncDialogWindowDimBehind controlled by dimBehind",
            ),
        )
        assertFalse(
            "ThemedModalDialog must not gate RegisterBackdropBlurOverlay on dimBehind",
            Regex("""if\s*\(\s*dimBehind\s*\)\s*\{\s*RegisterBackdropBlurOverlay\(""").containsMatchIn(dialogSrc),
        )
        assertTrue(
            "Both ThemedModalDialog and ThemedDialog must invoke SyncDialogWindowSystemBars()",
            dialogSrc.split("SyncDialogWindowSystemBars()").size >= 3,
        )

        // AccessibleModalOverlayHost & ThemedAlertDialog system bar, dim, blur, and modal-window contracts
        assertAllPresent(
            overlaySrc,
            listOf(
                "SyncDialogWindowSystemBars()" to "AccessibleModalOverlayHost must invoke SyncDialogWindowSystemBars()",
                "SyncDialogWindowDimBehind(dimBehind = false)" to "AccessibleModalOverlayHost must clear native dialog dim behind",
                "RegisterBackdropBlurOverlay(" to "AccessibleModalOverlayHost must register backdrop blur for scrimmed overlays",
                "LocalInsideModalWindow provides true" to "AccessibleModalOverlayHost must provide LocalInsideModalWindow = true",
            ),
        )
        assertAllPresent(
            controlsSrc,
            listOf(
                "ThemedDialog(" to "ThemedAlertDialog must delegate to ThemedDialog (which syncs dialog window system bars)",
            ),
        )
        assertAllPresent(
            eventReminderSrc,
            listOf(
                "ThemedDialog(" to "EventReminderPickerDialog must use ThemedDialog instead of raw Dialog",
            ),
        )

        // ThemedBottomSheet contracts
        assertAllPresent(
            sheetSrc,
            listOf(
                "containerColor = Color.Transparent" to "ThemedBottomSheet must make outer M3 sheet container transparent",
                "dragHandle = null" to "ThemedBottomSheet must replace stock M3 dragHandle with null",
                "ThemedSheetDragHandle(" to "ThemedBottomSheet must render ThemedSheetDragHandle",
                "ThemedToolPanel(" to "ThemedBottomSheet must delegate titled chrome to ThemedToolPanel",
                ".safeBottomBarPadding()" to "ThemedBottomSheet must preserve safeBottomBarPadding()",
                ".imePadding()" to "ThemedBottomSheet must preserve imePadding()",
                "accessibleOverlayPane(" to "ThemedBottomSheet must apply accessibleOverlayPane",
                "isTraversalGroup = true" to "ThemedBottomSheet must set isTraversalGroup = true when paneTitleText is blank",
                "NonModalPanelFocusEffect(" to "ThemedBottomSheet must run NonModalPanelFocusEffect",
                "shouldDismissOverlayOnKeyEvent(" to "ThemedBottomSheet must handle Escape via shouldDismissOverlayOnKeyEvent",
                "LocalPanelHeaderFocusRequester" to "ThemedBottomSheet must provide LocalPanelHeaderFocusRequester when title is null",
                "title: String," to "ThemedBottomSheet must expose a compile-time-safe titled overload with non-null title: String",
                "paneTitleText: String," to "ThemedBottomSheet must expose a compile-time-safe untitled overload with non-null paneTitleText: String",
                "currentTitle == null && !currentDelegateHeaderFocus" to "ThemedBottomSheet must not bind headerFocusRequester to the outer container when delegating focus",
                "SyncDialogWindowSystemBars()" to "ThemedBottomSheet must invoke SyncDialogWindowSystemBars()",
                "blurBackdrop = dialogScrimColor != Color.Transparent" to "ThemedBottomSheet mountDialogHost must tie blurBackdrop to dialogScrimColor != Color.Transparent",
            ),
        )

        // ConfirmDestructiveDialog contracts
        assertAllPresent(
            confirmSrc,
            listOf(
                "ThemedDialog(" to "ConfirmDestructiveDialog must wrap ThemedDialog",
                "ThemedButton(" to "ConfirmDestructiveDialog must use ThemedButton",
                "48.dp" to "ConfirmDestructiveDialog must preserve 48.dp min touch height",
            ),
        )
        assertFalse("ConfirmDestructiveDialog must not use raw AlertDialog", confirmSrc.contains("AlertDialog("))
        assertFalse("ConfirmDestructiveDialog must not pin footer buttons with .weight(1f)", confirmSrc.contains(".weight(1f)"))
        assertFalse(
            "ConfirmDestructiveDialog must not use raw Material 3 TextButton",
            Regex("""\bTextButton\s*\(""").containsMatchIn(confirmSrc),
        )
    }

    @Test
    fun everyThemedBottomSheetCallSiteProvidesNonBlankTitleOrPaneTitleText() {
        val uiDir = resolveUiDir()
        val callRegex = Regex("""\bThemedBottomSheet\s*\(""")
        val namedTitleRegex = Regex("""\btitle\s*=\s*(?!null\b|""\b|"\s*")\S""")
        val namedPaneTitleRegex = Regex("""\bpaneTitleText\s*=\s*(?!null\b|""\b|"\s*")\S""")
        val titlelessAllowlist = setOf(
            "components/ThemedResponsiveContainers.kt",
            "WorldToolsMenuSheet.kt",
        )
        val violations = mutableListOf<String>()
        var totalCallSites = 0
        var allowlistedTitlelessSites = 0

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath == "components/ThemedBottomSheet.kt") continue
            val content = file.readText()
            for (match in callRegex.findAll(content)) {
                totalCallSites++
                val lineNumber = content.take(match.range.first).count { it == '\n' } + 1
                var depth = 0
                var cursor = match.range.last
                while (cursor < content.length) {
                    when (content[cursor]) {
                        '(' -> depth++

                        ')' -> {
                            depth--
                            if (depth == 0) break
                        }
                    }
                    cursor++
                }
                val argsSlice = content.slice((match.range.last + 1) until cursor)
                val hasTitle = namedTitleRegex.containsMatchIn(argsSlice)
                if (!hasTitle) {
                    if (relPath in titlelessAllowlist) {
                        allowlistedTitlelessSites++
                        if (!namedPaneTitleRegex.containsMatchIn(argsSlice)) {
                            violations += "$relPath:$lineNumber (allowlisted titleless host) omits a non-blank paneTitleText"
                        }
                    } else {
                        violations += "$relPath:$lineNumber omits a non-blank title (use the titled ThemedBottomSheet overload)"
                    }
                }
            }
        }

        assertTrue("Expected at least 30 ThemedBottomSheet call sites under viewer/ui/", totalCallSites >= 30)
        assertEquals(
            "Expected exactly 2 allowlisted titleless ThemedBottomSheet hosts (components/ThemedResponsiveContainers.kt and WorldToolsMenuSheet.kt)",
            2,
            allowlistedTitlelessSites,
        )
        assertEquals(
            "Every production ThemedBottomSheet call site (except the allowlisted titleless hosts) must provide a non-blank title:\n" +
                violations.joinToString("\n"),
            true,
            violations.isEmpty(),
        )
    }

    @Test
    fun panelAndModalChromeStyleHandleWin95TitlebarBevelSkeuomorphAndPipBoyCrt() {
        val palette = Palettes.ALL.first()
        val typography = Typography()

        val win95Cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val win95Panel = panelChromeStyle(LayoutPacks.WIN95, win95Cs.primary, win95Cs, typography, win95Extra)
        assertEquals(RectangleShape, win95Panel.shape)
        assertEquals(win95Cs.primary, win95Panel.headerBackground)
        assertEquals(PanelDividerStyle.NONE, win95Panel.divider)
        assertEquals(PanelCloseStyle.BEVELED_SQUARE, win95Panel.closeStyle)

        val win95Modal = modalChromeTokens(LayoutPacks.WIN95, win95Cs.primary, win95Cs, typography, win95Extra)
        assertEquals(RectangleShape, win95Modal.dialogShape)
        assertEquals(RectangleShape, sheetTopShapeFor(LayoutPacks.WIN95))
        assertEquals(SheetDragHandleStyle.SHARP_BAR, sheetDragHandleStyleFor(LayoutPacks.WIN95))

        val skeuoCs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
        val skeuoPanel = panelChromeStyle(LayoutPacks.SKEUOMORPH, skeuoCs.primary, skeuoCs, typography, skeuoExtra)
        assertTrue(skeuoPanel.shape is RoundedCornerShape)
        assertTrue(sheetTopShapeFor(LayoutPacks.SKEUOMORPH) is RoundedCornerShape)
        assertEquals(SheetDragHandleStyle.ROUNDED_PILL, sheetDragHandleStyleFor(LayoutPacks.SKEUOMORPH))

        val pipBoyCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val pipBoyExtra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
        val pipBoyPanel = panelChromeStyle(LayoutPacks.PIP_BOY, pipBoyCs.primary, pipBoyCs, typography, pipBoyExtra)
        assertTrue(pipBoyPanel.shape is RoundedCornerShape)
        assertEquals("[ STATUS ]", pipBoyPanel.formatTitle("status"))
        assertEquals("// telemetry", pipBoyPanel.formatSubtitle("telemetry"))
        assertEquals(PanelSubtitlePlacement.BELOW_HEADER, pipBoyPanel.subtitlePlacement)

        val pipBoyModal = modalChromeTokens(LayoutPacks.PIP_BOY, pipBoyCs.primary, pipBoyCs, typography, pipBoyExtra)
        assertTrue(pipBoyModal.dialogShape is RoundedCornerShape)
        assertTrue(sheetTopShapeFor(LayoutPacks.PIP_BOY) is RoundedCornerShape)
        assertEquals(SheetDragHandleStyle.TERMINAL_RULE, sheetDragHandleStyleFor(LayoutPacks.PIP_BOY))

        val swissCs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS)
        val swissPanel = panelChromeStyle(LayoutPacks.SWISS, swissCs.primary, swissCs, typography, swissExtra)
        assertEquals(RectangleShape, swissPanel.shape)
        assertEquals(4.dp, swissPanel.topStripHeight)
        assertEquals(PanelDividerStyle.SINGLE, swissPanel.divider)

        val swissModal = modalChromeTokens(LayoutPacks.SWISS, swissCs.primary, swissCs, typography, swissExtra)
        assertEquals(RectangleShape, swissModal.dialogShape)
        assertEquals(4.dp, swissModal.panelStyle.topStripHeight)
        assertEquals(PanelDividerStyle.SINGLE, swissModal.panelStyle.divider)
        assertEquals(RectangleShape, sheetTopShapeFor(LayoutPacks.SWISS))
        assertEquals(RectangleShape, sheetLeadingEdgeShapeFor(LayoutPacks.SWISS))
        assertEquals(SheetDragHandleStyle.SHARP_BAR, sheetDragHandleStyleFor(LayoutPacks.SWISS))
        assertEquals(SheetDragHandleStyle.ART_DECO_STEPPED_RULE, sheetDragHandleStyleFor(LayoutPacks.RULE_RAIL))

        val decoPalette = Palettes.byKey("deco")
        val artDecoCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val artDecoExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL)
        val artDecoLook = LookResolver.resolve(LayoutPacks.RULE_RAIL, artDecoCs, artDecoExtra)
        val artDecoModal = modalChromeTokens(
            pack = LayoutPacks.RULE_RAIL,
            accentColor = artDecoCs.primary,
            colorScheme = artDecoCs,
            typography = typography,
            extra = artDecoExtra,
            resolvedLook = artDecoLook,
        )
        assertNull(sheetDragHandleShapeFor(SheetDragHandleStyle.ART_DECO_STEPPED_RULE, artDecoLook))
        assertEquals(
            ColorContrast.ensureMinContrast(
                fg = artDecoCs.primary,
                bg = artDecoModal.opaqueSurfaceRef,
                minRatio = artDecoLook.chromeFloor,
            ),
            artDecoModal.dragHandleColor,
        )
        assertMinContrast(
            "Art Deco dragHandleColor vs opaqueSurfaceRef",
            artDecoModal.dragHandleColor,
            artDecoModal.opaqueSurfaceRef,
            artDecoLook.chromeFloor,
        )
        val artDecoFooterChrome = resolveThemedDialogFooterChrome(
            tokens = artDecoLook.dialogFooterChrome,
            colorScheme = artDecoCs,
            chromeProfile = artDecoLook.chromeProfile,
        )
        assertTrue(artDecoFooterChrome.showDivider)
        assertEquals(THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG, artDecoFooterChrome.dividerTestTag)
        assertEquals(Color.Transparent, artDecoFooterChrome.backgroundColor)
        assertEquals(2.dp, artDecoFooterChrome.horizontalInsetOffset)

        val cyberPalette = Palettes.byKey("cyber_ice")
        val cyberpunkCs = buildLinkpointColorScheme(cyberPalette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(cyberPalette, LayoutPacks.CYBERPUNK)
        val cyberpunkLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberpunkCs, cyberpunkExtra)
        val cyberpunkFooterChrome = resolveThemedDialogFooterChrome(
            tokens = cyberpunkLook.dialogFooterChrome,
            colorScheme = cyberpunkCs,
            chromeProfile = cyberpunkLook.chromeProfile,
        )
        assertTrue(cyberpunkFooterChrome.showDivider)
        assertEquals(THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG, cyberpunkFooterChrome.dividerTestTag)
        assertEquals(Color.Transparent, cyberpunkFooterChrome.backgroundColor)
        assertEquals(2.dp, cyberpunkFooterChrome.horizontalInsetOffset)

        val stargatePalette = Palettes.byKey("stargate_atlantis")
        val stargateCs = buildLinkpointColorScheme(stargatePalette, LayoutPacks.STARGATE)
        val stargateExtra = buildLinkpointExtraColors(stargatePalette, LayoutPacks.STARGATE)
        val stargateLook = LookResolver.resolve(LayoutPacks.STARGATE, stargateCs, stargateExtra)
        val stargateFooterChrome = resolveThemedDialogFooterChrome(
            tokens = stargateLook.dialogFooterChrome,
            colorScheme = stargateCs,
            chromeProfile = stargateLook.chromeProfile,
        )
        assertTrue(stargateFooterChrome.showDivider)
        assertEquals(THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG, stargateFooterChrome.dividerTestTag)
        assertEquals(Color.Transparent, stargateFooterChrome.backgroundColor)
        assertEquals(2.dp, stargateFooterChrome.horizontalInsetOffset)

        assertTrue(sheetTopShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertTrue(sheetLeadingEdgeShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
    }

    @Test
    fun stargateChevronDragHandleContractAndContrastAcrossAllPalettes() {
        assertEquals(SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE, sheetDragHandleStyleFor(LayoutPacks.STARGATE))
        assertEquals(SheetDragHandleStyle.CHAMFERED_BAR, sheetDragHandleStyleFor(LayoutPacks.CYBERPUNK))

        val typography = Typography()
        val cyberpunkPalette = Palettes.byKey("cyber_ice")
        val cyberpunkCs = buildLinkpointColorScheme(cyberpunkPalette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(cyberpunkPalette, LayoutPacks.CYBERPUNK)
        val cyberpunkLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberpunkCs, cyberpunkExtra)
        assertEquals(
            LookResolver.sheetChamferDragHandleShapeFor(cyberpunkLook),
            sheetDragHandleShapeFor(SheetDragHandleStyle.CHAMFERED_BAR, cyberpunkLook),
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            for (highContrast in listOf(false, true)) {
                val look = LookResolver.resolve(
                    layout = LayoutPacks.STARGATE,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                assertNull(
                    "${palette.key} (hc=$highContrast) STARGATE_CHEVRON_HANDLE must resolve null clip shape",
                    sheetDragHandleShapeFor(SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE, look),
                )
                val tokens = modalChromeTokens(
                    pack = LayoutPacks.STARGATE,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = tokens.dragHandleColor,
                    surfaceBackground = tokens.opaqueSurfaceRef,
                    highContrast = highContrast,
                )
                val floor = ColorContrast.chromeFloor(highContrast)
                assertMinContrast(
                    "${palette.key} (hc=$highContrast) Stargate chevronActive vs opaqueSurfaceRef",
                    tactical.chevronActive,
                    tokens.opaqueSurfaceRef,
                    floor,
                )
                assertMinContrast(
                    "${palette.key} (hc=$highContrast) Stargate chevronIdle vs opaqueSurfaceRef",
                    tactical.chevronIdle,
                    tokens.opaqueSurfaceRef,
                    floor,
                )
            }
        }
    }

    @Test
    fun transparentModalSurfacesZeroShadowElevationForAllShadowPolicies() {
        for (policy in ShadowPolicy.entries) {
            val dialogElevation = chromeElevationFor(
                shadowPolicy = policy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                isTransparentSurface = true,
            )
            assertEquals("Dialog $policy transparent surface must zero shadowElevation", 0.dp, dialogElevation.shadow)

            val sheetElevation = chromeElevationFor(
                shadowPolicy = policy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = true,
            )
            assertEquals("Sheet $policy transparent surface must zero shadowElevation", 0.dp, sheetElevation.shadow)
        }
    }

    private data class RawChromeBudget(
        val rawSurface: Int,
        val hardcodedBorderStroke: Int,
    )

    private val rawSurfaceCallRegex = Regex("""(?<![A-Za-z0-9_.])Surface\s*\(""")
    private val hardcodedOneDpBorderStrokeRegex = Regex(
        """\bBorderStroke\s*\(\s*(?:width\s*=\s*)?1(?:\.0)?\.dp\b""",
    )

    private val coreThemeChromeAllowlist = setOf(
        "components/SkinCheckboxControl.kt",
        "components/SkinRadioControl.kt",
        "components/SkinSliderControl.kt",
        "components/SkinSwitchControl.kt",
        "components/ThemedCardsAndClickableSurfaces.kt",
        "components/ThemedControls.kt",
        "components/ThemedDialog.kt",
        "components/ThemedDockedSheetSurface.kt",
        "components/ThemedSurfacesAndCards.kt",
        "components/ThemedToolChrome.kt",
    )

    /**
     * Migrated shell overlays (6) and post-9992110a3 screens (5) that must maintain
     * zero raw `Surface(` and zero hardcoded `BorderStroke(1.dp, ...)` usages.
     */
    private val zeroToleranceMigratedFiles = setOf(
        "components/QuickReplyToastHost.kt",
        "PrivacyShieldBanner.kt",
        "RegionRestartEvacuationUi.kt",
        "SnapshotPreviewSheet.kt",
        "SnapshotPreviewSections.kt",
        "SnapshotPreviewMediaSupport.kt",
        "NotificationCenterUi.kt",
        "NotificationBellAndToastHost.kt",
        "NotificationCautionModals.kt",
        "NotificationCardActionRows.kt",
        "PlacesDrawer.kt",
        "PlacesDrawerTabs.kt",
        "PlacesFavoritesTab.kt",
        "PlacesHistoryTab.kt",
        "PlacesDestinationsTab.kt",
        "PlacesDrawerLandmarkComponents.kt",
        "PlacesDrawerModalOverlay.kt",
        "AutoReplaceSettingsScreen.kt",
        "InventoryLinkManagerSheet.kt",
        "qr/QrPairingSheet.kt",
        "PhototoolsDrawer.kt",
        "PhototoolsVideoCaptureBarRow.kt",
        "PhototoolsEnvironmentTab.kt",
        "PhototoolsLookTab.kt",
        "SecurityBiometricSettingsPanel.kt",
        "AccountMaturitySettingsPanel.kt",
        "SettingsChatCommandAndAutoReplaceSection.kt",
        "AutoReplaceSettingsDialogHost.kt",
        "SettingsOverheadChatBubblesSection.kt",
        "SettingsHudOverlayLayoutPanel.kt",
        "SettingsDiagnosticsPanel.kt",
        "McpControlCenterScreen.kt",
    )

    /**
     * Per-file baseline ratchet for legacy UI files under `app/src/main/kotlin/app/linkpoint/viewer/ui/`.
     * Counts may only decrease (and entries must be removed once both counts reach 0); new files or
     * count increases fail CI.
     */
    private val legacyRawSurfaceAndBorderBaseline = emptyMap<String, RawChromeBudget>()

    private fun stripKotlinComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        var inString = false
        var inTripleString = false
        while (i < n) {
            if (inTripleString) {
                if (i + 2 < n && source[i] == '"' && source[i + 1] == '"' && source[i + 2] == '"') {
                    inTripleString = false
                    out.append("\"\"\"")
                    i += 3
                } else {
                    out.append(source[i])
                    i++
                }
            } else if (inString) {
                if (source[i] == '\\' && i + 1 < n) {
                    out.append(source[i])
                    out.append(source[i + 1])
                    i += 2
                } else if (source[i] == '"') {
                    inString = false
                    out.append('"')
                    i++
                } else {
                    out.append(source[i])
                    i++
                }
            } else {
                if (i + 2 < n && source[i] == '"' && source[i + 1] == '"' && source[i + 2] == '"') {
                    inTripleString = true
                    out.append("\"\"\"")
                    i += 3
                } else if (source[i] == '"') {
                    inString = true
                    out.append('"')
                    i++
                } else if (i + 1 < n && source[i] == '/' && source[i + 1] == '/') {
                    while (i < n && source[i] != '\n') i++
                } else if (i + 1 < n && source[i] == '/' && source[i + 1] == '*') {
                    i += 2
                    while (i + 1 < n && !(source[i] == '*' && source[i + 1] == '/')) {
                        if (source[i] == '\n') out.append('\n')
                        i++
                    }
                    i += 2
                } else {
                    out.append(source[i])
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun countRegexMatches(regex: Regex, text: String): Int {
        var count = 0
        var match = regex.find(text)
        while (match != null) {
            count++
            match = match.next()
        }
        return count
    }

    private fun evaluateRawSurfaceAndBorderRatchet(
        fileSources: Map<String, String>,
        coreChromeAllowlist: Set<String>,
        zeroToleranceFiles: Set<String>,
        legacyBaseline: Map<String, RawChromeBudget>,
    ): List<String> {
        val violations = mutableListOf<String>()
        val observed = mutableMapOf<String, RawChromeBudget>()

        for ((relPath, source) in fileSources.toSortedMap()) {
            if (relPath in coreChromeAllowlist) continue
            val stripped = stripKotlinComments(source)
            val rawSurfaceCount = countRegexMatches(rawSurfaceCallRegex, stripped)
            val borderCount = countRegexMatches(hardcodedOneDpBorderStrokeRegex, stripped)
            observed[relPath] = RawChromeBudget(rawSurfaceCount, borderCount)

            if (relPath in zeroToleranceFiles) {
                if (rawSurfaceCount > 0 || borderCount > 0) {
                    violations += "$relPath (migrated overlay/screen must have 0 raw Surface( and 0 BorderStroke(1.dp): " +
                        "found rawSurface=$rawSurfaceCount, hardcodedBorderStroke=$borderCount)"
                }
                continue
            }

            val budget = legacyBaseline[relPath] ?: RawChromeBudget(0, 0)
            if (rawSurfaceCount > budget.rawSurface) {
                violations += "$relPath raw Surface( count regressed: found $rawSurfaceCount, " +
                    "baseline max ${budget.rawSurface} (use ThemedSurface or ThemedCard)"
            }
            if (borderCount > budget.hardcodedBorderStroke) {
                violations += "$relPath hardcoded BorderStroke(1.dp) count regressed: found $borderCount, " +
                    "baseline max ${budget.hardcodedBorderStroke} (use LocalLinkpointLook.current.controlBorderWidth or ThemedSurface)"
            }
        }

        for (requiredPath in zeroToleranceFiles.sorted()) {
            if (requiredPath !in fileSources) {
                violations += "$requiredPath is listed in zeroToleranceMigratedFiles but no longer exists"
            }
        }

        for ((legacyPath, budget) in legacyBaseline.toSortedMap()) {
            val actual = observed[legacyPath]
            if (actual == null) {
                violations += "$legacyPath is in legacyRawSurfaceAndBorderBaseline but no longer exists (remove stale entry)"
            } else if (actual.rawSurface == 0 && actual.hardcodedBorderStroke == 0) {
                violations += "$legacyPath now has 0 raw Surface( and 0 BorderStroke(1.dp) " +
                    "(remove stale baseline entry $budget to tighten the ratchet)"
            }
        }

        return violations
    }

    @Test
    fun rawSurfaceAndHardcodedBorderStrokeRatchetEnforcedAcrossViewerUi() {
        val uiDir = resolveUiDir()
        val fileSources = loadUiFileSources(uiDir)

        val violations = evaluateRawSurfaceAndBorderRatchet(
            fileSources = fileSources,
            coreChromeAllowlist = coreThemeChromeAllowlist,
            zeroToleranceFiles = zeroToleranceMigratedFiles,
            legacyBaseline = legacyRawSurfaceAndBorderBaseline,
        )

        assertTrue(
            "Raw Surface( / hardcoded BorderStroke(1.dp) ratchet violations under viewer/ui/:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun rawSurfaceAndBorderRatchetRejectsRegressionsInFixtures() {
        val baseline = mapOf(
            "LegacyScreen.kt" to RawChromeBudget(rawSurface = 1, hardcodedBorderStroke = 1),
        )
        val zeroTolerance = setOf("MigratedOverlay.kt")
        val coreChrome = setOf("components/ThemedControls.kt")

        // Passing fixture: core chrome allowlisted, comments ignored, legacy within budget, migrated clean
        val cleanFixture = mapOf(
            "components/ThemedControls.kt" to "Surface(border = BorderStroke(1.dp, Color.Red)) {}",
            "MigratedOverlay.kt" to """
                // Surface(shape = RectangleShape)
                /* BorderStroke(1.dp, Color.Red) */
                ThemedSurface(border = BorderStroke(look.controlBorderWidth, cs.outline)) {}
            """.trimIndent(),
            "LegacyScreen.kt" to "Surface(border = BorderStroke(1.dp, cs.outline)) {}",
        )
        assertTrue(
            evaluateRawSurfaceAndBorderRatchet(cleanFixture, coreChrome, zeroTolerance, baseline).isEmpty(),
        )

        // Regression 1: new feature file introduces raw Surface(
        val newFileSurfaceFixture = cleanFixture + ("NewFeatureScreen.kt" to "Surface(color = cs.surface) {}")
        val newFileSurfaceViolations = evaluateRawSurfaceAndBorderRatchet(
            newFileSurfaceFixture,
            coreChrome,
            zeroTolerance,
            baseline,
        )
        assertEquals(1, newFileSurfaceViolations.size)
        assertTrue(newFileSurfaceViolations.first().startsWith("NewFeatureScreen.kt raw Surface("))

        // Regression 2: migrated overlay introduces multi-line BorderStroke(width = 1.dp, ...)
        val migratedBorderFixture = cleanFixture + (
            "MigratedOverlay.kt" to "ThemedSurface(border = BorderStroke(\n width = 1.dp,\n color = cs.outline\n)) {}"
            )
        val migratedBorderViolations = evaluateRawSurfaceAndBorderRatchet(
            migratedBorderFixture,
            coreChrome,
            zeroTolerance,
            baseline,
        )
        assertEquals(1, migratedBorderViolations.size)
        assertTrue(migratedBorderViolations.first().startsWith("MigratedOverlay.kt"))

        // Regression 3: legacy file exceeds its baseline raw Surface( count
        val legacyIncreaseFixture = cleanFixture + (
            "LegacyScreen.kt" to "Surface(border = BorderStroke(1.dp, cs.outline)) {}\nSurface() {}"
            )
        val legacyIncreaseViolations = evaluateRawSurfaceAndBorderRatchet(
            legacyIncreaseFixture,
            coreChrome,
            zeroTolerance,
            baseline,
        )
        assertEquals(1, legacyIncreaseViolations.size)
        assertTrue(legacyIncreaseViolations.first().startsWith("LegacyScreen.kt raw Surface("))
    }

    @Test
    fun m3ExpressiveTonalOverlayChromePreservesBorderlessCardsAndTonalSurfaces() {
        val pack = LayoutPacks.M3_EXPRESSIVE
        assertEquals(CardStyle.TONAL, pack.look.card)
        assertEquals(SegStyle.FILL, pack.look.seg)
        assertEquals(ShadowPolicy.ELEVATED, pack.shadowPolicy)
        assertTrue(sheetTopShapeFor(pack) is RoundedCornerShape)
        assertEquals(SheetDragHandleStyle.ROUNDED_PILL, sheetDragHandleStyleFor(pack))

        val typography = Typography()
        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${pack.key}"
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            // Borderless tonal cards with tonal container hierarchy and elevated depth
            assertNull("$tag CardStyle.TONAL cards must be borderless", resolved.cardBorder)
            assertEquals("$tag cardSurface must use surfaceContainerHigh", scheme.surfaceContainerHigh, resolved.cardSurface)
            assertEquals("$tag tileSurface must use surfaceContainer", scheme.surfaceContainer, resolved.tileSurface)
            assertEquals("$tag cardElevation must remain 4.dp", 4.dp, resolved.cardElevation)
            assertTrue("$tag cardShape must be RoundedCornerShape", resolved.cardShape is RoundedCornerShape)
            assertTrue("$tag panelShape must be RoundedCornerShape", resolved.panelShape is RoundedCornerShape)

            // Borderless tonal panels rely on container hierarchy instead of hairline borders
            assertNull("$tag CardStyle.TONAL panelBorder must be null", resolved.panelBorder)
            assertEquals(
                "$tag panelSurface must use tonal surfaceContainerHigh at 0.96 alpha",
                scheme.surfaceContainerHigh.copy(alpha = 0.96f),
                resolved.panelSurface,
            )

            // ThemedToolChrome / ThemedToolPanel
            val panelStyle = panelChromeStyle(pack, scheme.primary, scheme, typography, extra, resolved)
            assertTrue("$tag panelStyle shape must be RoundedCornerShape", panelStyle.shape is RoundedCornerShape)
            assertEquals("$tag panelStyle must preserve resolved tonal panelBorder", resolved.panelBorder, panelStyle.border)
            assertEquals("$tag panelStyle containerColor must use tonal panelSurface", resolved.panelSurface, panelStyle.containerColor)
            assertEquals("$tag panelStyle must use M3_PILL leading badge", PanelLeadingBadge.M3_PILL, panelStyle.leadingBadge)
            assertTrue("$tag panelStyle must keep elevatedChrome enabled", panelStyle.elevatedChrome)

            // ThemedDialog / ThemedBottomSheet modal chrome tokens
            val modalTokens = modalChromeTokens(pack, scheme.primary, scheme, typography, extra, resolved)
            assertTrue("$tag dialogShape must be RoundedCornerShape", modalTokens.dialogShape is RoundedCornerShape)
            assertEquals("$tag modal opaqueSurfaceRef must match tonal surfaceContainerHigh", scheme.surfaceContainerHigh, modalTokens.opaqueSurfaceRef)
            assertEquals("$tag modal surfaceColor must match opaqueSurfaceRef", modalTokens.opaqueSurfaceRef, modalTokens.surfaceColor)
            assertNull("$tag CardStyle.TONAL modal border must be null", modalTokens.border)
            assertMinContrast("$tag modal borderColor vs surface", modalTokens.borderColor, modalTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("$tag modal dragHandleColor vs surface", modalTokens.dragHandleColor, modalTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)

            // ThemedSegmentedSubViewBar & WorldChatBar tonal tokens
            assertTrue("$tag segShape must be RoundedCornerShape", resolved.segShape is RoundedCornerShape)
            assertTrue("$tag WorldChatBar inputShape must be RoundedCornerShape", resolved.inputShape is RoundedCornerShape)
            assertTrue("$tag WorldChatBar feedShape must be RoundedCornerShape", resolved.feedShape is RoundedCornerShape)
        }
    }

    @Test
    fun m3ExpressiveShellNavigationLabelsMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val pack = LayoutPacks.M3_EXPRESSIVE

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${pack.key}"
            val scheme = buildLinkpointColorScheme(palette, pack)

            // Compact NavigationBar & scrollable dock container: surfaceContainerHigh
            assertMinContrast(
                "$tag selectedTextColor (primary) vs surfaceContainerHigh",
                scheme.primary,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "$tag unselectedTextColor (onSurfaceVariant) vs surfaceContainerHigh",
                scheme.onSurfaceVariant,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )

            // Wide NavigationRail container: surfaceContainer
            assertMinContrast(
                "$tag selectedTextColor (primary) vs surfaceContainer",
                scheme.primary,
                scheme.surfaceContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "$tag unselectedTextColor (onSurfaceVariant) vs surfaceContainer",
                scheme.onSurfaceVariant,
                scheme.surfaceContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun brutalistFlatChromeAndTerminalPipBoyOrnamentsAreExplicitlySeparated() {
        val typography = Typography()

        for (palette in Palettes.ALL) {
            // Brutalist: flat raw box without Terminal ornaments
            val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
            val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
            val brutalistPanel = panelChromeStyle(
                pack = LayoutPacks.BRUTALIST,
                accentColor = brutalistCs.primary,
                colorScheme = brutalistCs,
                typography = typography,
                extra = brutalistExtra,
                resolvedLook = brutalistLook,
            )
            val brutalistModal = modalChromeTokens(
                pack = LayoutPacks.BRUTALIST,
                accentColor = brutalistCs.primary,
                colorScheme = brutalistCs,
                typography = typography,
                extra = brutalistExtra,
                resolvedLook = brutalistLook,
            )

            assertEquals(ChromeProfile.BRUTALIST, brutalistLook.chromeProfile)
            assertEquals(RectangleShape, brutalistPanel.shape)
            assertEquals(ShadowPolicy.NONE, brutalistPanel.shadowPolicy)
            assertFalse(brutalistPanel.elevatedChrome)
            assertEquals(brutalistLook.panelBorder, brutalistPanel.border)
            assertEquals(1.dp, brutalistPanel.border?.width)
            assertEquals(1f, (brutalistPanel.border?.brush as? SolidColor)?.value?.alpha ?: 0f, 0.001f)
            assertEquals(Color.Transparent, brutalistPanel.headerBackground)
            assertEquals(0.0.sp, brutalistPanel.titleStyle.letterSpacing)
            assertEquals("INVENTORY", brutalistPanel.formatTitle("Inventory"))
            assertEquals("Region status", brutalistPanel.formatSubtitle("Region status"))
            assertEquals(PanelSubtitlePlacement.IN_HEADER, brutalistPanel.subtitlePlacement)
            assertEquals(brutalistCs.onSurfaceVariant, brutalistPanel.closeIconTint)

            assertEquals(RectangleShape, brutalistModal.dialogShape)
            assertEquals(1.dp, brutalistModal.borderWidth)
            assertEquals(
                ColorContrast.ensureMinContrast(
                    brutalistCs.outlineVariant,
                    brutalistModal.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_CHROME,
                ),
                brutalistModal.borderColor,
            )
            assertEquals(
                ColorContrast.ensureMinContrast(
                    brutalistCs.outline,
                    brutalistModal.opaqueSurfaceRef,
                    ColorContrast.WCAG_AA_CHROME,
                ),
                brutalistModal.dragHandleColor,
            )

            // Terminal & Pip-Boy: retain brackets, prompt/slash subtitles, pack tracking, 0.14f wash, and accent borders/handles
            for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val panel = panelChromeStyle(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                val modal = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )

                assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
                assertEquals(cs.primary.copy(alpha = 0.78f), (panel.border?.brush as? SolidColor)?.value)
                assertEquals(cs.primary.copy(alpha = 0.14f), panel.headerBackground)
                assertEquals(pack.headerLetterSpacing.sp, panel.titleStyle.letterSpacing)
                assertEquals("[ INVENTORY ]", panel.formatTitle("Inventory"))
                val expectedSubtitle = if (pack == LayoutPacks.TERMINAL) "> Region status" else "// Region status"
                assertEquals(expectedSubtitle, panel.formatSubtitle("Region status"))
                assertEquals(PanelSubtitlePlacement.BELOW_HEADER, panel.subtitlePlacement)
                assertEquals(panel.titleColor, panel.closeIconTint)
                assertEquals(
                    ColorContrast.ensureMinContrast(cs.primary, modal.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME),
                    modal.borderColor,
                )
                assertEquals(
                    ColorContrast.ensureMinContrast(cs.primary, modal.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME),
                    modal.dragHandleColor,
                )
            }

            // Compact Dock: STANDARD box profile without Terminal ornaments
            val compactCs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
            val compactExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT)
            val compactLook = LookResolver.resolve(LayoutPacks.COMPACT, compactCs, compactExtra)
            val compactPanel = panelChromeStyle(
                pack = LayoutPacks.COMPACT,
                accentColor = compactCs.primary,
                colorScheme = compactCs,
                typography = typography,
                extra = compactExtra,
                resolvedLook = compactLook,
            )
            val compactModal = modalChromeTokens(
                pack = LayoutPacks.COMPACT,
                accentColor = compactCs.primary,
                colorScheme = compactCs,
                typography = typography,
                extra = compactExtra,
                resolvedLook = compactLook,
            )

            assertEquals(ChromeProfile.STANDARD, compactLook.chromeProfile)
            assertEquals(Color.Transparent, compactPanel.headerBackground)
            assertEquals("Inventory", compactPanel.formatTitle("Inventory"))
            assertEquals("Region status", compactPanel.formatSubtitle("Region status"))
            assertEquals(PanelSubtitlePlacement.IN_HEADER, compactPanel.subtitlePlacement)
            assertEquals(
                ColorContrast.ensureMinContrast(compactCs.outlineVariant, compactModal.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME),
                compactModal.borderColor,
            )
            assertEquals(
                ColorContrast.ensureMinContrast(compactCs.outline, compactModal.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME),
                compactModal.dragHandleColor,
            )
        }
    }

    @Test
    fun terminalFlatWireframeOverlaysSuppressElevationWhilePreservingElevatedPacks() {
        val typography = Typography()
        val testPalettes = listOf(
            Palettes.ALL.first(),
            Palettes.requireByKey("amber"),
            Palettes.requireByKey("cyberv"),
            Palettes.requireByKey("paper"),
        )

        for (palette in testPalettes) {
            val terminalPack = LayoutPacks.TERMINAL
            val terminalCs = buildLinkpointColorScheme(palette, terminalPack)
            val terminalExtra = buildLinkpointExtraColors(palette, terminalPack, terminalCs)
            val terminalLook = LookResolver.resolve(
                terminalPack,
                terminalCs,
                terminalExtra,
                palette.effects,
                palette.desktopAdaptation,
            )
            val terminalModal = modalChromeTokens(
                pack = terminalPack,
                accentColor = terminalCs.primary,
                colorScheme = terminalCs,
                typography = typography,
                extra = terminalExtra,
                resolvedLook = terminalLook,
            )
            assertTrue("TERMINAL must resolve flatOverlayChrome = true", terminalLook.flatOverlayChrome)
            assertTrue("TERMINAL panelStyle must propagate flatOverlayChrome = true", terminalModal.panelStyle.flatOverlayChrome)
            assertEquals(ShadowPolicy.NONE, terminalLook.overlayShadowPolicy)

            // 1. ThemedDialog
            val dialogElevation = chromeElevationFor(
                shadowPolicy = terminalModal.panelStyle.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                isTransparentSurface = terminalModal.surfaceColor == Color.Transparent,
                flatOverlayChrome = terminalModal.panelStyle.flatOverlayChrome,
            )
            assertEquals("TERMINAL ThemedDialog must be flat (0dp tonal & shadow)", ChromeElevation(0.dp, 0.dp), dialogElevation)
            assertNotNull("TERMINAL ThemedDialog must keep 1dp border", terminalModal.border)

            // 2. ThemedBottomSheet
            val sheetElevation = chromeElevationFor(
                shadowPolicy = terminalModal.panelStyle.shadowPolicy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = terminalModal.surfaceColor == Color.Transparent,
                flatOverlayChrome = terminalModal.panelStyle.flatOverlayChrome,
            )
            assertEquals("TERMINAL ThemedBottomSheet must be flat (0dp tonal & shadow)", ChromeElevation(0.dp, 0.dp), sheetElevation)

            // 3. ThemedDropdownMenu
            val dropdownStyle = resolveThemedDropdownContainerStyle(terminalLook)
            assertEquals("TERMINAL dropdown tonalElevation must be 0.dp", 0.dp, dropdownStyle.tonalElevation)
            assertEquals("TERMINAL dropdown shadowElevation must be 0.dp", 0.dp, dropdownStyle.shadowElevation)
            assertNotNull("TERMINAL dropdown must retain 1dp wireframe border", dropdownStyle.border)

            // 4. LinkpointSnackbarHost
            val snackbarStyle = resolveLinkpointSnackbarStyle(terminalLook, terminalCs)
            assertEquals("TERMINAL snackbar elevation must be 0.dp", 0.dp, snackbarStyle.elevation)
            assertNotNull("TERMINAL snackbar must retain 1dp wireframe border", snackbarStyle.border)

            // 5. DesktopCameraHud (uses ThemedHudSurface + resolveDesktopCameraHudShadowElevation)
            val hudElevation = chromeElevationFor(
                shadowPolicy = terminalModal.panelStyle.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = terminalModal.panelStyle.flatOverlayChrome,
            )
            assertEquals("TERMINAL DesktopCameraHud / ThemedHudSurface must be flat", ChromeElevation(0.dp, 0.dp), hudElevation)
            assertEquals(
                "TERMINAL resolveDesktopCameraHudShadowElevation must be 0.dp",
                0.dp,
                resolveDesktopCameraHudShadowElevation(terminalPack.cameraHud, flatOverlayChrome = terminalLook.flatOverlayChrome),
            )

            // 6. Desktop Floaters (active and inactive)
            for (isActive in listOf(true, false)) {
                val floater = terminalLook.resolveFloaterChrome(isActive = isActive, isShaded = false)
                assertEquals("TERMINAL floater active=$isActive elevation must be 0.dp", 0.dp, floater.elevation)
                assertEquals("TERMINAL floater active=$isActive shadow must be NONE", DesktopShadowSpec.NONE, floater.shadow)
                assertNotNull("TERMINAL floater active=$isActive must retain border", floater.border)
                assertEquals("TERMINAL floater active=$isActive border width must be 1.dp", 1.dp, floater.borderWidth)
            }

            // Swiss Grid (CardStyle.RULE, sharp 0.dp corners) suppresses overlay shadows/tonal
            // elevation while keeping 1.dp hairline borders and non-wireframe 2.dp HUD chip chrome.
            val swissPack = LayoutPacks.SWISS
            val swissCs = buildLinkpointColorScheme(palette, swissPack)
            val swissExtra = buildLinkpointExtraColors(palette, swissPack, swissCs)
            val swissLook = LookResolver.resolve(
                swissPack,
                swissCs,
                swissExtra,
                palette.effects,
                palette.desktopAdaptation,
            )
            val swissModal = modalChromeTokens(
                pack = swissPack,
                accentColor = swissCs.primary,
                colorScheme = swissCs,
                typography = typography,
                extra = swissExtra,
                resolvedLook = swissLook,
            )
            assertTrue("SWISS must resolve flatOverlayChrome = true", swissLook.flatOverlayChrome)
            assertTrue("SWISS panelStyle must propagate flatOverlayChrome = true", swissModal.panelStyle.flatOverlayChrome)
            assertEquals("SWISS overlayShadowPolicy must be NONE", ShadowPolicy.NONE, swissLook.overlayShadowPolicy)
            assertFalse("SWISS must not use wireframe HUD chrome", LookResolver.usesWireframeHudChrome(swissPack))
            assertEquals("SWISS active HUD chip border width must remain 2.dp", 2.dp, swissLook.hudChipActiveBorderWidth)

            val swissDialogElevation = chromeElevationFor(
                shadowPolicy = swissModal.panelStyle.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                isTransparentSurface = swissModal.surfaceColor == Color.Transparent,
                flatOverlayChrome = swissModal.panelStyle.flatOverlayChrome,
            )
            assertEquals("SWISS ThemedDialog must be flat (0dp tonal & shadow)", ChromeElevation(0.dp, 0.dp), swissDialogElevation)
            assertNotNull("SWISS ThemedDialog must keep 1dp hairline border", swissModal.border)
            assertEquals("SWISS ThemedDialog border width must be 1.dp", 1.dp, swissModal.border?.width)

            val swissSheetElevation = chromeElevationFor(
                shadowPolicy = swissModal.panelStyle.shadowPolicy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = swissModal.surfaceColor == Color.Transparent,
                flatOverlayChrome = swissModal.panelStyle.flatOverlayChrome,
            )
            assertEquals("SWISS ThemedBottomSheet must be flat (0dp tonal & shadow)", ChromeElevation(0.dp, 0.dp), swissSheetElevation)

            val swissDropdownStyle = resolveThemedDropdownContainerStyle(swissLook)
            assertEquals("SWISS dropdown tonalElevation must be 0.dp", 0.dp, swissDropdownStyle.tonalElevation)
            assertEquals("SWISS dropdown shadowElevation must be 0.dp", 0.dp, swissDropdownStyle.shadowElevation)
            assertNotNull("SWISS dropdown must retain 1dp hairline border", swissDropdownStyle.border)
            assertEquals("SWISS dropdown border width must be 1.dp", 1.dp, swissDropdownStyle.border?.width)

            val swissSnackbarStyle = resolveLinkpointSnackbarStyle(swissLook, swissCs)
            assertEquals("SWISS snackbar elevation must be 0.dp", 0.dp, swissSnackbarStyle.elevation)
            assertNotNull("SWISS snackbar must retain 1dp hairline border", swissSnackbarStyle.border)
            assertEquals("SWISS snackbar border width must be 1.dp", 1.dp, swissSnackbarStyle.border?.width)

            val swissHudElevation = chromeElevationFor(
                shadowPolicy = swissModal.panelStyle.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = swissModal.panelStyle.flatOverlayChrome,
            )
            assertEquals("SWISS ThemedToolPanel / ThemedHudSurface must be flat", ChromeElevation(0.dp, 0.dp), swissHudElevation)
            assertEquals(
                "SWISS resolveDesktopCameraHudShadowElevation must be 0.dp",
                0.dp,
                resolveDesktopCameraHudShadowElevation(swissPack.cameraHud, flatOverlayChrome = swissLook.flatOverlayChrome),
            )

            for (isActive in listOf(true, false)) {
                val floater = swissLook.resolveFloaterChrome(isActive = isActive, isShaded = false)
                assertEquals("SWISS floater active=$isActive elevation must be 0.dp", 0.dp, floater.elevation)
                assertEquals("SWISS floater active=$isActive shadow must be NONE", DesktopShadowSpec.NONE, floater.shadow)
                assertNotNull("SWISS floater active=$isActive must retain border", floater.border)
                assertEquals("SWISS floater active=$isActive border width must be 1.dp", 1.dp, floater.borderWidth)
            }

            // Elevated packs (COMPACT, SKEUOMORPH, MAC_AQUA) must preserve non-zero overlay elevation
            for (elevatedPack in listOf(LayoutPacks.COMPACT, LayoutPacks.SKEUOMORPH, LayoutPacks.MAC_AQUA)) {
                val cs = buildLinkpointColorScheme(palette, elevatedPack)
                val extra = buildLinkpointExtraColors(palette, elevatedPack, cs)
                val look = LookResolver.resolve(elevatedPack, cs, extra, palette.effects, palette.desktopAdaptation)
                val modal = modalChromeTokens(
                    pack = elevatedPack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                assertFalse("${elevatedPack.key} must not be classified as flatOverlayChrome", look.flatOverlayChrome)
                assertFalse(
                    "${elevatedPack.key} must not suppress tonal elevation",
                    modal.panelStyle.suppressTonalElevation,
                )
                assertEquals("${elevatedPack.key} overlayShadowPolicy must remain ELEVATED", ShadowPolicy.ELEVATED, look.overlayShadowPolicy)

                val elevatedDialog = chromeElevationFor(
                    shadowPolicy = modal.panelStyle.shadowPolicy,
                    elevatedShadow = 12.dp,
                    bevelShadow = 3.dp,
                    isTransparentSurface = modal.surfaceColor == Color.Transparent,
                    flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                    suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
                )
                assertEquals("${elevatedPack.key} dialog must preserve 6.dp tonal elevation", 6.dp, elevatedDialog.tonal)
                assertEquals("${elevatedPack.key} dialog must preserve 12.dp shadow elevation", 12.dp, elevatedDialog.shadow)

                val elevatedSheet = chromeElevationFor(
                    shadowPolicy = modal.panelStyle.shadowPolicy,
                    elevatedShadow = 10.dp,
                    bevelShadow = 2.dp,
                    isTransparentSurface = modal.surfaceColor == Color.Transparent,
                    flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                    suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
                )
                assertEquals("${elevatedPack.key} sheet must preserve 6.dp tonal elevation", 6.dp, elevatedSheet.tonal)
                assertEquals("${elevatedPack.key} sheet must preserve 10.dp shadow elevation", 10.dp, elevatedSheet.shadow)

                val elevatedDropdown = resolveThemedDropdownContainerStyle(look)
                assertTrue("${elevatedPack.key} dropdown must preserve non-zero shadow", elevatedDropdown.shadowElevation > 0.dp)

                val elevatedSnackbar = resolveLinkpointSnackbarStyle(look, cs)
                assertTrue("${elevatedPack.key} snackbar must preserve >= 6.dp elevation", elevatedSnackbar.elevation >= 6.dp)

                val elevatedFloater = look.resolveFloaterChrome(isActive = true, isShaded = false)
                val inactiveFloater = look.resolveFloaterChrome(isActive = false, isShaded = false)
                assertTrue("${elevatedPack.key} active floater must preserve > 0.dp elevation", elevatedFloater.elevation > 0.dp)
                assertTrue(
                    "${elevatedPack.key} active floater elevation (${elevatedFloater.elevation}) must exceed inactive (${inactiveFloater.elevation})",
                    elevatedFloater.elevation > inactiveFloater.elevation,
                )
                assertTrue("${elevatedPack.key} active floater must preserve enabled shadow", elevatedFloater.shadow.enabled)
            }
        }
    }

    @Test
    fun m3ExpressiveModalAndSnackbarOverlaysSuppressTonalElevationWhilePreservingDropShadows() {
        val typography = Typography()
        for (paletteKey in listOf("material_design", "material_design_dark", "ink")) {
            val palette = Palettes.byKey(paletteKey)
            val m3Pack = LayoutPacks.M3_EXPRESSIVE
            val cs = buildLinkpointColorScheme(palette, m3Pack)
            val extra = buildLinkpointExtraColors(palette, m3Pack, cs)
            val look = LookResolver.resolve(m3Pack, cs, extra, palette.effects, palette.desktopAdaptation)
            val modal = modalChromeTokens(
                pack = m3Pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )

            assertFalse("$paletteKey M3_EXPRESSIVE must not be flatOverlayChrome", modal.panelStyle.flatOverlayChrome)
            assertTrue("$paletteKey M3_EXPRESSIVE must suppress tonal elevation", modal.panelStyle.suppressTonalElevation)

            val dialogElevation = chromeElevationFor(
                shadowPolicy = modal.panelStyle.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                isTransparentSurface = modal.surfaceColor == Color.Transparent,
                flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
            )
            assertEquals("$paletteKey M3_EXPRESSIVE dialog tonal elevation must be 0.dp", 0.dp, dialogElevation.tonal)
            assertEquals("$paletteKey M3_EXPRESSIVE dialog shadow elevation must remain 12.dp", 12.dp, dialogElevation.shadow)

            val sheetElevation = chromeElevationFor(
                shadowPolicy = modal.panelStyle.shadowPolicy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = modal.surfaceColor == Color.Transparent,
                flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
            )
            assertEquals("$paletteKey M3_EXPRESSIVE sheet tonal elevation must be 0.dp", 0.dp, sheetElevation.tonal)
            assertEquals("$paletteKey M3_EXPRESSIVE sheet shadow elevation must remain 10.dp", 10.dp, sheetElevation.shadow)

            val hudElevation = chromeElevationFor(
                shadowPolicy = modal.panelStyle.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = modal.surfaceColor == Color.Transparent,
                flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
            )
            assertEquals("$paletteKey M3_EXPRESSIVE HUD/panel tonal elevation must be 0.dp", 0.dp, hudElevation.tonal)
            assertEquals("$paletteKey M3_EXPRESSIVE HUD/panel shadow elevation must remain 8.dp", 8.dp, hudElevation.shadow)

            val snackbarStyle = resolveLinkpointSnackbarStyle(look, cs)
            assertEquals("$paletteKey M3_EXPRESSIVE snackbar tonalElevation must be 0.dp", 0.dp, snackbarStyle.tonalElevation)
            assertTrue("$paletteKey M3_EXPRESSIVE snackbar elevation must remain >= 6.dp", snackbarStyle.elevation >= 6.dp)
        }
    }

    @Test
    fun frostedModalChromeTokensMeetCompositeEnvelopeWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects)
                val tokens = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )

                val baseWithOverlay = if (look.paletteOverlayEnabled) {
                    applyLiquidGlassOverlayTint(
                        tint = tokens.opaqueSurfaceRef,
                        overlayColor = look.paletteOverlayColor,
                        overlayOpacity = look.paletteOverlayOpacity,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                    )
                } else {
                    tokens.opaqueSurfaceRef
                }
                val frostedModalTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = baseWithOverlay,
                    alpha = 0.88f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.95f,
                )
                val modalEnvelope = listOf(tokens.opaqueSurfaceRef) + ColorContrast.liquidGlassCompositeEnvelope(
                    tint = frostedModalTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.95f,
                )

                for (bg in modalEnvelope) {
                    assertMinContrast("$tag frosted modal contentColor", tokens.contentColor, bg, ColorContrast.WCAG_AA_TEXT)
                    if (tokens.subtitleBackgroundRef == tokens.opaqueSurfaceRef) {
                        assertMinContrast("$tag frosted modal subtitleColor", tokens.subtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                    }
                    assertMinContrast("$tag frosted modal dismissContent", tokens.dismissContent, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag frosted modal borderColor", tokens.borderColor, bg, ColorContrast.WCAG_AA_CHROME)
                    assertMinContrast("$tag frosted modal dragHandleColor", tokens.dragHandleColor, bg, ColorContrast.WCAG_AA_CHROME)
                    if (tokens.panelStyle.headerBackground == Color.Transparent &&
                        tokens.panelStyle.closeStyle != PanelCloseStyle.BEVELED_SQUARE
                    ) {
                        assertMinContrast(
                            "$tag frosted modal closeIconTint",
                            tokens.panelStyle.closeIconTint,
                            bg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }

                // Opaque fallback when glassEnabled = false
                val opaqueTokens = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = false,
                )
                assertEquals("$tag glassEnabled=false must use opaque surfaceColor", opaqueTokens.opaqueSurfaceRef, opaqueTokens.surfaceColor)
                assertMinContrast("$tag opaque modal contentColor", opaqueTokens.contentColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag opaque modal dismissContent", opaqueTokens.dismissContent, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
            }
        }
    }

    private val bareThemedChipCallRegex = Regex("""(?<![A-Za-z0-9_.])ThemedChip\s*\(""")
    private val bareThemedFilledTonalIconButtonCallRegex = Regex(
        """(?<![A-Za-z0-9_.])ThemedFilledTonalIconButton\s*\(""",
    )
    private val desktopCameraHudTaskbarToggleRegex = Regex(
        """fun\s+DesktopCameraHudTaskbarToggle\b[\s\S]*""",
    )

    private val floatingHudOverlayFullFiles = setOf(
        "WorldCamFlyActionCluster.kt",
        "WorldHudTopEssentialsChips.kt",
        "WorldHudTopOverlay.kt",
        "WorldZenToggleAndRenderReasons.kt",
    )

    private fun evaluateFloatingHudOverlayPrimitiveContract(
        fileSources: Map<String, String>,
    ): List<String> {
        val violations = mutableListOf<String>()

        for (relPath in floatingHudOverlayFullFiles.sorted()) {
            val source = fileSources[relPath]
            if (source == null) {
                violations += "$relPath is missing from guarded floating HUD overlay files"
                continue
            }
            val stripped = stripKotlinComments(source)
            val bareChipCount = countRegexMatches(bareThemedChipCallRegex, stripped)
            val bareIconButtonCount = countRegexMatches(bareThemedFilledTonalIconButtonCallRegex, stripped)
            if (bareChipCount > 0) {
                violations += "$relPath must use ThemedHudChip instead of bare ThemedChip( (found $bareChipCount)"
            }
            if (bareIconButtonCount > 0) {
                violations += "$relPath must use ThemedHudIconButton instead of bare " +
                    "ThemedFilledTonalIconButton( (found $bareIconButtonCount)"
            }
        }

        val desktopHudSource = fileSources["DesktopCameraHud.kt"]
        if (desktopHudSource == null) {
            violations += "DesktopCameraHud.kt is missing from guarded floating HUD overlay files"
        } else {
            val stripped = stripKotlinComments(desktopHudSource)
            val taskbarToggleBody = desktopCameraHudTaskbarToggleRegex.find(stripped)?.value
            if (taskbarToggleBody == null) {
                violations += "DesktopCameraHud.kt must define DesktopCameraHudTaskbarToggle"
            } else {
                val bareChipCount = countRegexMatches(bareThemedChipCallRegex, taskbarToggleBody)
                val bareIconButtonCount = countRegexMatches(
                    bareThemedFilledTonalIconButtonCallRegex,
                    taskbarToggleBody,
                )
                if (bareChipCount > 0) {
                    violations += "DesktopCameraHud.kt DesktopCameraHudTaskbarToggle must use ThemedHudChip " +
                        "instead of bare ThemedChip( (found $bareChipCount)"
                }
                if (bareIconButtonCount > 0) {
                    violations += "DesktopCameraHud.kt DesktopCameraHudTaskbarToggle must use " +
                        "ThemedHudIconButton instead of bare ThemedFilledTonalIconButton( " +
                        "(found $bareIconButtonCount)"
                }
            }
        }

        return violations
    }

    @Test
    fun floatingHudOverlayFilesUseThemedHudPrimitives() {
        val uiDir = resolveUiDir()
        val fileSources = loadUiFileSources(uiDir)

        val violations = evaluateFloatingHudOverlayPrimitiveContract(fileSources)
        assertTrue(
            "Floating 3D HUD overlay primitive contract violations:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun floatingHudOverlayPrimitiveContractRejectsRegressionsInFixtures() {
        val cleanFixture = mapOf(
            "WorldCamFlyActionCluster.kt" to """
                // ThemedChip(selected = false)
                /* ThemedFilledTonalIconButton(onClick = {}) {} */
                ThemedHudChip(label = "Fly", onClick = {})
                ThemedHudIconButton(onClick = {}) {}
            """.trimIndent(),
            "WorldHudTopEssentialsChips.kt" to "ThemedHudChip(label = \"Quick\", onClick = {})",
            "WorldHudTopOverlay.kt" to "ThemedHudIconButton(onClick = {}) {}",
            "WorldZenToggleAndRenderReasons.kt" to "ThemedHudIconButton(onClick = {}) {}",
            "DesktopCameraHud.kt" to """
                fun DesktopCameraHud() {
                    ThemedFilledTonalIconButton(onClick = {}) {}
                }
                fun DesktopCameraHudTaskbarToggle() {
                    ThemedHudChip(label = "CAM HUD", onClick = {})
                }
            """.trimIndent(),
        )
        assertTrue(evaluateFloatingHudOverlayPrimitiveContract(cleanFixture).isEmpty())

        val bareChipRegression = cleanFixture + (
            "WorldCamFlyActionCluster.kt" to "ThemedChip(selected = false, onClick = {})"
            )
        val bareChipViolations = evaluateFloatingHudOverlayPrimitiveContract(bareChipRegression)
        assertEquals(1, bareChipViolations.size)
        assertTrue(bareChipViolations.first().startsWith("WorldCamFlyActionCluster.kt must use ThemedHudChip"))

        val bareIconRegression = cleanFixture + (
            "WorldHudTopOverlay.kt" to "ThemedFilledTonalIconButton(onClick = {}) {}"
            )
        val bareIconViolations = evaluateFloatingHudOverlayPrimitiveContract(bareIconRegression)
        assertEquals(1, bareIconViolations.size)
        assertTrue(bareIconViolations.first().startsWith("WorldHudTopOverlay.kt must use ThemedHudIconButton"))

        val taskbarChipRegression = cleanFixture + (
            "DesktopCameraHud.kt" to """
                fun DesktopCameraHudTaskbarToggle() {
                    ThemedChip(selected = true, onClick = {})
                }
            """.trimIndent()
            )
        val taskbarViolations = evaluateFloatingHudOverlayPrimitiveContract(taskbarChipRegression)
        assertEquals(1, taskbarViolations.size)
        assertTrue(
            taskbarViolations.first().startsWith("DesktopCameraHud.kt DesktopCameraHudTaskbarToggle must use ThemedHudChip"),
        )
    }

    @Test
    fun bevelShadowPolicyOverlaysZeroMaterialDropShadowsWhilePreservingElevatedRoundedBevels() {
        val typography = Typography()
        val palette = Palettes.byKey("winamp_classic")

        for (bevelPack in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)) {
            val cs = buildLinkpointColorScheme(palette, bevelPack)
            val extra = buildLinkpointExtraColors(palette, bevelPack, cs)
            val look = LookResolver.resolve(bevelPack, cs, extra, palette.effects, palette.desktopAdaptation)
            val modal = modalChromeTokens(
                pack = bevelPack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )

            assertEquals("${bevelPack.key} must use ShadowPolicy.BEVEL", ShadowPolicy.BEVEL, modal.panelStyle.shadowPolicy)
            assertFalse("${bevelPack.key} must not rely on flatOverlayChrome to zero bevel shadows", modal.panelStyle.flatOverlayChrome)

            val dialogElevation = chromeElevationFor(
                shadowPolicy = modal.panelStyle.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                isTransparentSurface = modal.surfaceColor == Color.Transparent,
                flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
            )
            assertEquals(
                "${bevelPack.key} ThemedDialog must resolve 0.dp tonal and 0.dp shadow elevation",
                ChromeElevation(tonal = 0.dp, shadow = 0.dp),
                dialogElevation,
            )

            val sheetElevation = chromeElevationFor(
                shadowPolicy = modal.panelStyle.shadowPolicy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = modal.surfaceColor == Color.Transparent,
                flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
            )
            assertEquals(
                "${bevelPack.key} ThemedBottomSheet must resolve 0.dp tonal and 0.dp shadow elevation",
                ChromeElevation(tonal = 0.dp, shadow = 0.dp),
                sheetElevation,
            )

            val panelAndHudElevation = chromeElevationFor(
                shadowPolicy = modal.panelStyle.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                isTransparentSurface = false,
                flatOverlayChrome = modal.panelStyle.flatOverlayChrome,
                suppressTonalElevation = modal.panelStyle.suppressTonalElevation,
            )
            assertEquals(
                "${bevelPack.key} ThemedToolPanel / ThemedHudSurface must resolve 0.dp tonal and 0.dp shadow elevation",
                ChromeElevation(tonal = 0.dp, shadow = 0.dp),
                panelAndHudElevation,
            )

            assertEquals(
                "${bevelPack.key} legacy resolveDesktopCameraHudShadowElevation must resolve 0.dp",
                0.dp,
                resolveDesktopCameraHudShadowElevation(bevelPack.cameraHud, flatOverlayChrome = look.flatOverlayChrome),
            )
        }

        // Rounded bevel pack SKEUOMORPH uses ShadowPolicy.ELEVATED and must preserve elevated shadows.
        val skeuoPack = LayoutPacks.SKEUOMORPH
        val skeuoCs = buildLinkpointColorScheme(palette, skeuoPack)
        val skeuoExtra = buildLinkpointExtraColors(palette, skeuoPack, skeuoCs)
        val skeuoLook = LookResolver.resolve(skeuoPack, skeuoCs, skeuoExtra, palette.effects, palette.desktopAdaptation)
        val skeuoModal = modalChromeTokens(
            pack = skeuoPack,
            accentColor = skeuoCs.primary,
            colorScheme = skeuoCs,
            typography = typography,
            extra = skeuoExtra,
            resolvedLook = skeuoLook,
        )
        assertEquals("SKEUOMORPH must keep ShadowPolicy.ELEVATED", ShadowPolicy.ELEVATED, skeuoModal.panelStyle.shadowPolicy)
        assertEquals(
            "SKEUOMORPH ThemedDialog must preserve elevated tonal and shadow elevation",
            ChromeElevation(tonal = 6.dp, shadow = 12.dp),
            chromeElevationFor(
                shadowPolicy = skeuoModal.panelStyle.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                isTransparentSurface = skeuoModal.surfaceColor == Color.Transparent,
                flatOverlayChrome = skeuoModal.panelStyle.flatOverlayChrome,
                suppressTonalElevation = skeuoModal.panelStyle.suppressTonalElevation,
            ),
        )
        assertEquals(
            "SKEUOMORPH legacy resolveDesktopCameraHudShadowElevation must preserve 6.dp",
            6.dp,
            resolveDesktopCameraHudShadowElevation(skeuoPack.cameraHud, flatOverlayChrome = skeuoLook.flatOverlayChrome),
        )
    }

    @Test
    fun chromeSurfaceDecorationPolicyDowngradesFrostedInHostAndPreservesNonFrostedPacksAcrossAll21Packs() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val insetFill = resolveFrostedInsetContainerColor(colorScheme = scheme, isLight = extra.isLight)
            val insetBorder = resolveNestedFrostedChromeInsetBorder(
                look = look,
                colorScheme = scheme,
                isLight = extra.isLight,
                insetColor = insetFill,
            )
            val standaloneKind = resolveChromeSurfaceDecorationKind(pack = pack, glassEnabled = true, highContrast = false, inFrostedHost = false)
            val nestedKind = resolveChromeSurfaceDecorationKind(pack = pack, glassEnabled = true, highContrast = false, inFrostedHost = true)

            if (LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED) {
                assertEquals("${pack.key} standalone must be FROSTED", ChromeSurfaceDecorationKind.FROSTED, standaloneKind)
                assertEquals("${pack.key} nested must downgrade to STANDARD", ChromeSurfaceDecorationKind.STANDARD, nestedKind)
                assertTrue("${pack.key} standalone must use shader backdrop", chromeSurfaceUsesShaderBackdrop(pack = pack, inFrostedHost = false))
                assertFalse("${pack.key} nested must skip shader backdrop", chromeSurfaceUsesShaderBackdrop(pack = pack, inFrostedHost = true))
                assertEquals(
                    "${pack.key} standalone container color must be Transparent",
                    Color.Transparent,
                    resolveChromeSurfaceContainerColor(pack = pack, fallbackContainerColor = insetFill, inFrostedHost = false),
                )
                assertEquals(
                    "${pack.key} nested container color must return translucent inset fill",
                    insetFill,
                    resolveChromeSurfaceContainerColor(pack = pack, fallbackContainerColor = insetFill, inFrostedHost = true),
                )
                assertNull(
                    "${pack.key} standalone border must be null (shader owns rim)",
                    resolveChromeSurfaceBorder(pack = pack, border = insetBorder, inFrostedHost = false),
                )
                assertEquals(
                    "${pack.key} nested border must be restored",
                    insetBorder,
                    resolveChromeSurfaceBorder(pack = pack, border = insetBorder, inFrostedHost = true),
                )
                val nestedHudBorder = resolveHudSurfaceBorderPolicy(
                    pack = pack,
                    styleBorder = null,
                    fallbackBorder = insetBorder,
                    inFrostedHost = true,
                )
                assertEquals("${pack.key} nested HUD surface border must use fallback inset border", insetBorder, nestedHudBorder.surfaceBorder)
                assertNull("${pack.key} nested HUD surface rimBorderColor must be null", nestedHudBorder.rimBorderColor)
            } else {
                assertEquals("${pack.key} non-frosted decoration kind must be invariant to inFrostedHost", standaloneKind, nestedKind)
                assertEquals(
                    "${pack.key} non-frosted shader backdrop must be invariant to inFrostedHost",
                    chromeSurfaceUsesShaderBackdrop(pack = pack, inFrostedHost = false),
                    chromeSurfaceUsesShaderBackdrop(pack = pack, inFrostedHost = true),
                )
                assertEquals(
                    "${pack.key} non-frosted container color must be invariant to inFrostedHost",
                    resolveChromeSurfaceContainerColor(pack = pack, fallbackContainerColor = look.panelSurface, inFrostedHost = false),
                    resolveChromeSurfaceContainerColor(pack = pack, fallbackContainerColor = look.panelSurface, inFrostedHost = true),
                )
                assertEquals(
                    "${pack.key} non-frosted border must be invariant to inFrostedHost",
                    resolveChromeSurfaceBorder(pack = pack, border = look.panelBorder, inFrostedHost = false),
                    resolveChromeSurfaceBorder(pack = pack, border = look.panelBorder, inFrostedHost = true),
                )
                assertEquals(
                    "${pack.key} non-frosted HUD border policy must be invariant to inFrostedHost",
                    resolveHudSurfaceBorderPolicy(pack = pack, styleBorder = look.panelBorder, fallbackBorder = insetBorder, inFrostedHost = false),
                    resolveHudSurfaceBorderPolicy(pack = pack, styleBorder = look.panelBorder, fallbackBorder = insetBorder, inFrostedHost = true),
                )
            }
        }
    }

    @Test
    fun modalWindowOptOutPreservesFrostedBackdropAcrossAll64PalettesAndFourFrostedPacks() {
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        val typography = Typography()
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val tag = "${palette.key}/${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra, palette.effects)
                val modal = modalChromeTokens(
                    pack = pack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )

                // Independent modal window boundary (inFrostedHost = false) keeps frosted glass active
                assertEquals(
                    "$tag modal window opt-out must stay FROSTED",
                    ChromeSurfaceDecorationKind.FROSTED,
                    resolveChromeSurfaceDecorationKind(pack = pack, glassEnabled = true, highContrast = false, inFrostedHost = false),
                )
                assertEquals("$tag modal surfaceColor must remain Transparent for shader backdrop", Color.Transparent, modal.surfaceColor)
                assertNull("$tag modal outer border must remain null while shader owns rim", modal.border)

                // Nested chrome inside that modal window (inFrostedHost = true) downgrades with contrast-verified border
                val insetFill = resolveFrostedInsetContainerColor(colorScheme = scheme, isLight = extra.isLight)
                val insetBorder = resolveNestedFrostedChromeInsetBorder(
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )
                val insetEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = scheme,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )
                val borderColor = (insetBorder.brush as SolidColor).value
                val worstChromeContrast = insetEnvelope.minOf { ColorContrast.contrastRatio(borderColor, it) }
                assertTrue(
                    "$tag nested modal chrome inset border must meet 3.0:1 contrast (worst=%.2f)".format(worstChromeContrast),
                    worstChromeContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
                )
            }
        }
    }

    @Test
    fun pressDialogFooterChromeUsesTransparentGroundAndContrastCheckedDoubleEditorialRule() {
        val typography = Typography()
        val pressFooterTokens = LookResolver.dialogFooterChromeFor(LayoutPacks.PRESS)
        assertTrue(pressFooterTokens.showDivider)
        assertEquals(DialogFooterDividerKind.EDITORIAL, pressFooterTokens.dividerKind)
        assertEquals(DialogFooterBackgroundRole.TRANSPARENT, pressFooterTokens.backgroundRole)
        assertEquals(2.dp, pressFooterTokens.horizontalInsetOffset)

        val palettes = listOf(
            Palettes.byKey("material_design_light"),
            Palettes.byKey("material_design_dark"),
        )
        for (palette in palettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PRESS, cs, extra, highContrast = highContrast)

                val tokenizedFooter = resolveThemedDialogFooterChrome(
                    tokens = look.dialogFooterChrome,
                    colorScheme = cs,
                    chromeProfile = look.chromeProfile,
                )
                assertTrue(tokenizedFooter.showDivider)
                assertEquals(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG, tokenizedFooter.dividerTestTag)
                assertEquals(Color.Transparent, tokenizedFooter.backgroundColor)
                assertEquals(2.dp, tokenizedFooter.horizontalInsetOffset)

                val legacyFooter = resolveThemedDialogFooterChrome(
                    headStyle = HeadStyle.EDITORIAL,
                    chromeProfile = look.chromeProfile,
                    colorScheme = cs,
                )
                assertTrue(legacyFooter.showDivider)
                assertEquals(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG, legacyFooter.dividerTestTag)
                assertEquals(Color.Transparent, legacyFooter.backgroundColor)
                assertEquals(2.dp, legacyFooter.horizontalInsetOffset)

                val modalTokens = modalChromeTokens(
                    pack = LayoutPacks.PRESS,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                val divider = resolveThemedDividerStyle(
                    look = look,
                    style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                    surfaceColor = modalTokens.opaqueSurfaceRef,
                    highContrast = highContrast,
                )
                val expectedFloor = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
                assertMinContrast(
                    "Press (${palette.key}, hc=$highContrast) dialog footer primary editorial rule",
                    divider.color,
                    modalTokens.opaqueSurfaceRef,
                    expectedFloor,
                )
                assertMinContrast(
                    "Press (${palette.key}, hc=$highContrast) dialog footer secondary editorial rule",
                    divider.secondaryColor,
                    modalTokens.opaqueSurfaceRef,
                    expectedFloor,
                )
                if (highContrast) {
                    assertTrue(
                        "High-contrast Press dialog footer primary rule must be >= 2.dp, got ${divider.thickness}",
                        divider.thickness >= 2.dp,
                    )
                    assertTrue(
                        "High-contrast Press dialog footer secondary rule must be >= 2.dp, got ${divider.secondaryThickness}",
                        divider.secondaryThickness >= 2.dp,
                    )
                } else {
                    val totalHeight = divider.thickness + divider.doubleRuleGap + divider.secondaryThickness
                    assertTrue(
                        "Standard Press dialog footer double rule height must be >= 3.5.dp, got $totalHeight",
                        totalHeight >= 3.5.dp,
                    )
                }
            }
        }
    }
}

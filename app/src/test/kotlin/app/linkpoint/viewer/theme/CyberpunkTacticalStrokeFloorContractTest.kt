package app.linkpoint.viewer.theme

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Static source contract guardrail ensuring Cyberpunk shell chrome, shared radar perimeters,
 * People/Sound radars, and world HUD overlays route every tactical stroke through
 * [resolveHighContrastShellRuleWidth] or [resolveTacticalStrokeTokens] with zero unguarded sub-2dp
 * or raw pixel stroke literals.
 */
class CyberpunkTacticalStrokeFloorContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (File(dir, "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/HighContrastStrokeTokens.kt").exists()) {
                return dir
            }
            dir = dir.parentFile ?: return dir
        }
        return File(".")
    }

    private fun readRepoFile(relativePath: String): String {
        val file = File(repoRoot(), relativePath)
        assertTrue("Expected source file to exist: $relativePath", file.isFile)
        return file.readText()
    }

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
                '{' -> depth++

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
    fun cyberpunkShellUsesHighContrastShellRuleWidth() {
        val src = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/CanonicalPackShells.kt")
        val body = sliceFunction(src, "internal fun CyberpunkShell(")

        assertTrue(
            "CyberpunkShell must resolve chromeRuleWidth via resolveHighContrastShellRuleWidth",
            body.contains("resolveHighContrastShellRuleWidth("),
        )
        assertFalse(
            "CyberpunkShell must not regress to unguarded resolveShellRuleWidth",
            body.contains("resolveShellRuleWidth("),
        )
    }

    @Test
    fun sharedCyberpunkRadarPerimeterUsesDensityScaledTacticalStrokeTokens() {
        val src = readRepoFile("viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui/RadarFilterSortLogic.kt")
        val perimeterFn = sliceFunction(src, "private fun DrawScope.drawCyberpunkRadarPerimeter(")

        assertFalse(
            "RadarFilterSortLogic.kt must not define raw pixel CYBERPUNK_PERIMETER_STROKE_PX",
            src.contains("CYBERPUNK_PERIMETER_STROKE_PX"),
        )
        assertFalse(
            "RadarFilterSortLogic.kt must not define raw pixel CYBERPUNK_CARDINAL_TICK_STROKE_PX",
            src.contains("CYBERPUNK_CARDINAL_TICK_STROKE_PX"),
        )
        assertFalse(
            "RadarFilterSortLogic.kt must not define raw pixel CYBERPUNK_DIAGONAL_TICK_STROKE_PX",
            src.contains("CYBERPUNK_DIAGONAL_TICK_STROKE_PX"),
        )
        assertTrue(
            "drawCyberpunkRadarPerimeter must accept highContrast and consume resolveTacticalStrokeTokens",
            perimeterFn.contains("highContrast: Boolean") && perimeterFn.contains("resolveTacticalStrokeTokens(highContrast)"),
        )
        assertFalse(
            "drawCyberpunkRadarPerimeter must not hardcode raw float strokeWidth literals",
            Regex("""strokeWidth(?:Px)?\s*=\s*\d+(?:\.\d+)?f""").containsMatchIn(perimeterFn),
        )

        val minimapSrc = readRepoFile("feature-social/src/main/kotlin/app/linkpoint/viewer/ui/WorldMinimapRadarChrome.kt")
        assertTrue(
            "WorldMinimapRadarChrome must pass highContrast into drawRadarTacticalPerimeter",
            minimapSrc.contains("highContrast = tokens.highContrast"),
        )
    }

    @Test
    fun peopleRadarPlotCanvasUsesTacticalStrokeTokensAndCyberpunkDualHaloCrosshairs() {
        val src = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/PeopleRadarPlotCanvas.kt")

        assertTrue(
            "PeopleRadarPlotCanvas must resolve TacticalStrokeTokens",
            src.contains("resolveTacticalStrokeTokens(highContrast)"),
        )
        assertTrue(
            "PeopleRadarPlotCanvas must render RadarCrosshairStyle.CYBERPUNK with drawCyberpunkDualHaloLine",
            src.contains("drawCyberpunkDualHaloLine("),
        )
        assertTrue(
            "PeopleRadarPlotCanvas must forward highContrast to drawRadarTacticalPerimeter",
            src.contains("highContrast = highContrast"),
        )
        assertFalse(
            "PeopleRadarPlotCanvas must not hardcode raw pixel strokeWidth = 1f for grid or crosshair",
            Regex("""strokeWidth\s*=\s*1(?:\.0)?f\b""").containsMatchIn(src),
        )
        assertFalse(
            "PeopleRadarPlotCanvas must not hardcode raw pixel Stroke(width = 1.4f..1.6f) for range rings",
            Regex("""Stroke\(\s*width\s*=\s*if\s*\(navChrome\s*==\s*NavChrome\.M3_EXPRESSIVE\)\s*2(?:\.\d+)?f\s*else\s*1\.[456]f""").containsMatchIn(src),
        )
    }

    @Test
    fun soundRadarAndHudOverlaysConsumeTacticalStrokeTokensWithoutUnguardedSubTwoDpLiterals() {
        val soundRadarRendererSrc = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/SoundRadarCanvasRenderer.kt")
        val soundRadarOverlaySrc = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/SoundRadarOverlay.kt")
        val soundOctagonStart = soundRadarRendererSrc.indexOf("SoundRadarReticleStyle.CYBERPUNK_OCTAGON ->")
        assertTrue("Expected CYBERPUNK_OCTAGON branch in SoundRadarCanvasRenderer.kt", soundOctagonStart >= 0)
        val soundOctagonBlock = soundRadarRendererSrc.substring(
            soundOctagonStart,
            minOf(soundRadarRendererSrc.length, soundOctagonStart + 2500),
        )
        assertTrue(
            "SoundRadarCanvasRenderer CYBERPUNK_OCTAGON must consume resolveTacticalStrokeTokens(highContrast)",
            soundOctagonBlock.contains("resolveTacticalStrokeTokens(highContrast)"),
        )
        assertFalse(
            "SoundRadarCanvasRenderer CYBERPUNK_OCTAGON must not hardcode 1.6.dp or 1.4.dp stroke literals",
            Regex("""(?:octStrokePx|diagonalStrokePx)\s*=\s*1\.[46]\.dp\.toPx\(\)""").containsMatchIn(soundOctagonBlock),
        )
        assertTrue(
            "SoundRadarOverlay must pass highContrast to drawSoundRadarRing",
            soundRadarOverlaySrc.contains("highContrast = highContrast"),
        )

        val auditedHudFiles = listOf(
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/Hud2dSnapGridOverlay.kt" to listOf(
                """val\s+strokePx\s*=\s*1\.25\.dp\.toPx\(\)""",
                """val\s+gridStrokePx\s*=\s*1\.dp\.toPx\(\)""",
                """val\s+snapStrokePx\s*=\s*1\.5\.dp\.toPx\(\)""",
                """Stroke\(\s*width\s*=\s*1\.5\.dp\.toPx\(\)\s*\)""",
            ),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldViewportLabelsAndReticle.kt" to listOf(
                """val\s+strokeWidthPx\s*=\s*1\.5\.dp\.toPx\(\)""",
            ),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/World3dHudSafeRectGuide.kt" to listOf(
                """val\s+strokePx\s*=\s*1\.25\.dp\.toPx\(\)""",
            ),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/ProjectedLookAtCrosshairOverlay.kt" to listOf(
                """val\s+ringStroke\s*=\s*1\.25\.dp\.toPx\(\)""",
                """val\s+sightlineStroke\s*=\s*1\.5\.dp\.toPx\(\)""",
            ),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/StylusHoverReticleOverlay.kt" to listOf(
                """val\s+strokeWidthPx\s*=\s*with\(density\)\s*\{\s*1\.75\.dp\.toPx\(\)\s*\}""",
            ),
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/HudPrecisionLoupeOverlay.kt" to listOf(
                """val\s+crosshairStrokePx\s*=\s*with\(density\)\s*\{\s*1\.dp\.toPx\(\)\s*\}""",
                """val\s+reticleStrokeWidthPx\s*=\s*with\(density\)\s*\{\s*1\.5\.dp\.toPx\(\)\s*\}""",
            ),
        )

        for ((path, forbiddenPatterns) in auditedHudFiles) {
            val src = readRepoFile(path)
            assertTrue(
                "$path must consume resolveTacticalStrokeTokens(look.highContrast)",
                src.contains("resolveTacticalStrokeTokens(look.highContrast)"),
            )
            for (pattern in forbiddenPatterns) {
                assertFalse(
                    "$path must not contain unguarded sub-2dp stroke literal matching /$pattern/",
                    Regex(pattern).containsMatchIn(src),
                )
            }
        }
    }
}

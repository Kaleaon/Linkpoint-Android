package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Pure-JVM 64-palette WCAG 2.1 SC 1.4.11 (3.0:1 standard) and High Contrast (4.5:1) sweep for
 * [ColorContrast.resolveNonTextAccent] covering all 13+ audited foreground/backdrop pairs across:
 * 1. `CacheSettingsSection` stacked usage chart & legend (`trackFill` and `surfaceContainer`)
 * 2. `PoserSilhouettePickerSection` bone links (`surfaceContainerHigh`) & unselected joints (`surface`)
 * 3. `SoundStudioWaveform` inactive trim bars (`surfaceContainerLowest`)
 * 4. `ChatVoiceBar` idle voice meter bars (`surfaceContainer`)
 * 5. `HudOverlayLayoutControls` Sound Radar & Perf/Lag preview blocks (`surfaceContainerLow`)
 */
class NonTextAccentContrastSweepTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun loadCanonicalPaletteKeys(): Set<String> {
        val candidates = listOf(
            File("../app/src/main/design-tokens/canonical-tokens.json"),
            File("app/src/main/design-tokens/canonical-tokens.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate app/src/main/design-tokens/canonical-tokens.json from ${File(".").absolutePath}")
        val root = Json.parseToJsonElement(Files.readString(file.toPath(), Charsets.UTF_8)).jsonObject
        return root.getValue("palettes").jsonArray
            .map { it.jsonObject.getValue("androidKey").jsonPrimitive.content }
            .toSet()
    }

    @Test
    fun resolveNonTextAccentPreservesWashWhenHeadroomExistsAndClampsWhenNeeded() {
        val darkBg = Color(0xFF0A0D10)
        val brightAccent = Color(0xFF6CFF9A)

        // Bright green at 0.55 weight over near-black already exceeds 3.0:1, so the softened
        // opaque composite should be preserved rather than jumping to full opacity.
        val softened = ColorContrast.resolveNonTextAccent(
            candidate = brightAccent,
            backdrop = darkBg,
            preferredTintWeight = 0.55f,
            highContrast = false,
        )
        assertEquals(1f, softened.alpha, 1e-5f)
        assertTrue(
            "Softened accent must meet 3.0:1 standard chrome floor",
            ColorContrast.contrastRatio(softened, darkBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Softened accent should preserve lower luminance than full-weight accent when headroom exists",
            ColorContrast.relativeLuminance(softened) < ColorContrast.relativeLuminance(brightAccent),
        )

        // Very low contrast candidate must clamp lightness to satisfy both standard and HC floors.
        val lowContrastCandidate = Color(0xFF1A2026)
        val clampedStd = ColorContrast.resolveNonTextAccent(
            candidate = lowContrastCandidate,
            backdrop = darkBg,
            preferredTintWeight = 0.45f,
            highContrast = false,
        )
        val clampedHc = ColorContrast.resolveNonTextAccent(
            candidate = lowContrastCandidate,
            backdrop = darkBg,
            preferredTintWeight = 0.45f,
            highContrast = true,
        )
        assertEquals(1f, clampedStd.alpha, 1e-5f)
        assertEquals(1f, clampedHc.alpha, 1e-5f)
        assertTrue(
            "Standard clamped accent must meet 3.0:1",
            ColorContrast.contrastRatio(clampedStd, darkBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "High Contrast clamped accent must meet 4.5:1",
            ColorContrast.contrastRatio(clampedHc, darkBg) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )

        // Transparent/unspecified pass through unchanged; empty backdrops return opaque candidate.
        assertEquals(Color.Transparent, ColorContrast.resolveNonTextAccent(Color.Transparent, darkBg))
        assertEquals(Color.Unspecified, ColorContrast.resolveNonTextAccent(Color.Unspecified, darkBg))
        assertEquals(
            brightAccent.copy(alpha = 1f),
            ColorContrast.resolveNonTextAccent(brightAccent.copy(alpha = 0.4f), emptyList()),
        )
    }

    @Test
    fun allAuditedNonTextAccentPairsPassAcrossAll64CanonicalPalettesInStandardAndHighContrast() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals("Expected 64 canonical palettes in canonical-tokens.json", 64, canonicalKeys.size)
        assertEquals("Expected 64 palettes in Palettes.ALL", 64, Palettes.ALL.size)
        assertEquals(
            "Palettes.ALL keys must match canonical-tokens.json",
            canonicalKeys,
            Palettes.ALL.map { it.key }.toSet(),
        )

        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val floor = ColorContrast.chromeFloor(highContrast)
            val modeLabel = if (highContrast) "HC" else "STD"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, scheme = cs, highContrast = highContrast)

                fun checkMultiBackdrop(
                    name: String,
                    resolved: Color,
                    backdrops: List<Pair<String, Color>>,
                ) {
                    if (resolved.alpha < 1f) {
                        failures += "${palette.key} [$modeLabel] $name must be opaque (alpha=${resolved.alpha})"
                    }
                    for ((bgName, bg) in backdrops) {
                        val ratio = ColorContrast.contrastRatio(resolved, bg.copy(alpha = 1f))
                        if (ratio < floor) {
                            failures += "${palette.key} [$modeLabel] $name over $bgName = ${"%.2f".format(ratio)} < $floor"
                        }
                    }
                }

                // 1. CacheSettingsSection: multi-series buckets & external storage over trackFill and surfaceContainer
                val cacheBackdrops = listOf(lp.trackFill, cs.surfaceContainer)
                val cacheNamedBackdrops = listOf("trackFill" to lp.trackFill, "surfaceContainer" to cs.surfaceContainer)

                val cacheSounds = ColorContrast.resolveNonTextAccent(cs.primary, cacheBackdrops, highContrast = highContrast)
                val cacheStreaming = ColorContrast.resolveNonTextAccent(cs.secondary, cacheBackdrops, highContrast = highContrast)
                val cacheTextures = ColorContrast.resolveNonTextAccent(cs.tertiary, cacheBackdrops, highContrast = highContrast)
                val cacheMeshes = ColorContrast.resolveNonTextAccent(
                    candidate = cs.primary,
                    backdrops = cacheBackdrops,
                    preferredTintWeight = 0.55f,
                    highContrast = highContrast,
                )
                val cacheGltf = ColorContrast.resolveNonTextAccent(
                    candidate = cs.tertiary,
                    backdrops = cacheBackdrops,
                    preferredTintWeight = 0.72f,
                    highContrast = highContrast,
                )
                val cacheDownloads = ColorContrast.resolveNonTextAccent(
                    candidate = cs.secondary,
                    backdrops = cacheBackdrops,
                    preferredTintWeight = 0.55f,
                    highContrast = highContrast,
                )
                val cacheActiveGridExternal = ColorContrast.resolveNonTextAccent(
                    candidate = lp.info,
                    backdrops = cacheBackdrops,
                    highContrast = highContrast,
                )
                val cacheInactiveGrids = ColorContrast.resolveNonTextAccent(
                    candidate = cs.outline,
                    backdrops = cacheBackdrops,
                    highContrast = highContrast,
                )
                val cacheSharedStorage = ColorContrast.resolveNonTextAccent(
                    candidate = cs.onSurfaceVariant,
                    backdrops = cacheBackdrops,
                    highContrast = highContrast,
                )

                checkMultiBackdrop("cache.SOUNDS", cacheSounds, cacheNamedBackdrops)
                checkMultiBackdrop("cache.STREAMING", cacheStreaming, cacheNamedBackdrops)
                checkMultiBackdrop("cache.TEXTURES", cacheTextures, cacheNamedBackdrops)
                checkMultiBackdrop("cache.MESHES_ASSETS", cacheMeshes, cacheNamedBackdrops)
                checkMultiBackdrop("cache.GLTF_ASSETS", cacheGltf, cacheNamedBackdrops)
                checkMultiBackdrop("cache.DOWNLOADS", cacheDownloads, cacheNamedBackdrops)
                checkMultiBackdrop("cache.activeGridExternal", cacheActiveGridExternal, cacheNamedBackdrops)
                checkMultiBackdrop("cache.inactiveGrids", cacheInactiveGrids, cacheNamedBackdrops)
                checkMultiBackdrop("cache.sharedStorage", cacheSharedStorage, cacheNamedBackdrops)

                // 2. PoserSilhouettePickerSection: body/hand bone links & unselected joint dots
                val poserBodyBoneLinks = ColorContrast.resolveNonTextAccent(
                    candidate = cs.outline,
                    backdrop = cs.surfaceContainerHigh,
                    preferredTintWeight = 0.7f,
                    highContrast = highContrast,
                )
                val poserHandBoneLinks = ColorContrast.resolveNonTextAccent(
                    candidate = cs.outline,
                    backdrop = cs.surfaceContainerHigh,
                    preferredTintWeight = 0.75f,
                    highContrast = highContrast,
                )
                val poserUnselectedJoint = ColorContrast.resolveNonTextAccent(
                    candidate = cs.onSurfaceVariant,
                    backdrop = cs.surface,
                    preferredTintWeight = 0.65f,
                    highContrast = highContrast,
                )
                checkMultiBackdrop(
                    "poser.bodyBoneLinks",
                    poserBodyBoneLinks,
                    listOf("surfaceContainerHigh" to cs.surfaceContainerHigh),
                )
                checkMultiBackdrop(
                    "poser.handBoneLinks",
                    poserHandBoneLinks,
                    listOf("surfaceContainerHigh" to cs.surfaceContainerHigh),
                )
                checkMultiBackdrop(
                    "poser.unselectedJointDot",
                    poserUnselectedJoint,
                    listOf("surface" to cs.surface),
                )

                // 3. SoundStudioWaveform: inactive trim bars over surfaceContainerLowest
                val soundStudioActiveBar = ColorContrast.resolveNonTextAccent(
                    candidate = cs.primary,
                    backdrop = cs.surfaceContainerLowest,
                    highContrast = highContrast,
                )
                val soundStudioInactiveBar = ColorContrast.resolveNonTextAccent(
                    candidate = cs.onSurfaceVariant,
                    backdrop = cs.surfaceContainerLowest,
                    preferredTintWeight = 0.35f,
                    highContrast = highContrast,
                )
                checkMultiBackdrop(
                    "soundStudio.activeTrimBar",
                    soundStudioActiveBar,
                    listOf("surfaceContainerLowest" to cs.surfaceContainerLowest),
                )
                checkMultiBackdrop(
                    "soundStudio.inactiveTrimBar",
                    soundStudioInactiveBar,
                    listOf("surfaceContainerLowest" to cs.surfaceContainerLowest),
                )

                // 4. ChatVoiceBar: idle & active voice meter bars over surfaceContainer
                val voiceActiveBar = ColorContrast.resolveNonTextAccent(
                    candidate = cs.primary,
                    backdrop = cs.surfaceContainer,
                    highContrast = highContrast,
                )
                val voiceIdleBar = ColorContrast.resolveNonTextAccent(
                    candidate = cs.primary,
                    backdrop = cs.surfaceContainer,
                    preferredTintWeight = 0.45f,
                    highContrast = highContrast,
                )
                checkMultiBackdrop(
                    "chatVoiceBar.activeBar",
                    voiceActiveBar,
                    listOf("surfaceContainer" to cs.surfaceContainer),
                )
                checkMultiBackdrop(
                    "chatVoiceBar.idleBar",
                    voiceIdleBar,
                    listOf("surfaceContainer" to cs.surfaceContainer),
                )

                // 5. HudOverlayLayoutControls: Sound Radar & Perf/Lag preview blocks over surfaceContainerLow
                val hudSoundRadar = ColorContrast.resolveNonTextAccent(
                    candidate = cs.secondary,
                    backdrop = cs.surfaceContainerLow,
                    preferredTintWeight = 0.55f,
                    highContrast = highContrast,
                )
                val hudPerfLag = ColorContrast.resolveNonTextAccent(
                    candidate = cs.outline,
                    backdrop = cs.surfaceContainerLow,
                    preferredTintWeight = 0.72f,
                    highContrast = highContrast,
                )
                checkMultiBackdrop(
                    "hudOverlayPreview.soundRadar",
                    hudSoundRadar,
                    listOf("surfaceContainerLow" to cs.surfaceContainerLow),
                )
                checkMultiBackdrop(
                    "hudOverlayPreview.perfLag",
                    hudPerfLag,
                    listOf("surfaceContainerLow" to cs.surfaceContainerLow),
                )
            }
        }

        assertTrue(
            "Non-text accent 64-palette contrast failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}

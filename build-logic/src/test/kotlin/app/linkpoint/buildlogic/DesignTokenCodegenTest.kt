package app.linkpoint.buildlogic

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesignTokenCodegenTest {
    @Test
    fun renderEmitsCanonicalColorSchemeOverridesForMaterialDesignPalettes() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected canonical-tokens.json at ${snapshot.absolutePath}", snapshot.isFile)

        val generated = DesignTokenCodegen.render(snapshot)
        val registryKt = requireNotNull(generated["GeneratedCanonicalPalettes.kt"])
        val paletteShards =
            generated.filterKeys { it.startsWith(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX) }
        assertTrue("Expected non-empty palette family shards", paletteShards.isNotEmpty())
        val allPaletteShardSources = paletteShards.values.joinToString("\n")

        assertTrue(
            "Expected CanonicalPalettes registry to reference material_design factories",
            registryKt.contains("paletteMaterialDesign(),") &&
                registryKt.contains("paletteMaterialDesignDark(),"),
        )
        assertTrue(
            "Expected PaletteColorSchemeOverrides block for material_design",
            allPaletteShardSources.contains("internal fun paletteMaterialDesign(): PaletteDef =") &&
                allPaletteShardSources.contains("secondaryContainer = 0xFFCAC7D2,") &&
                allPaletteShardSources.contains("onSecondaryContainer = 0xFF21005D,") &&
                allPaletteShardSources.contains("tertiaryContainer = 0xFFDBC8CE,") &&
                allPaletteShardSources.contains("onTertiaryContainer = 0xFF21005D,") &&
                allPaletteShardSources.contains("errorContainer = 0xFFFFDAD6,") &&
                allPaletteShardSources.contains("onErrorContainer = 0xFF410002,") &&
                allPaletteShardSources.contains("surfaceVariant = 0xFFE7E0EC,") &&
                allPaletteShardSources.contains("outline = 0xFF877A93,"),
        )
        assertTrue(
            "Expected PaletteColorSchemeOverrides block for material_design_dark",
            allPaletteShardSources.contains("internal fun paletteMaterialDesignDark(): PaletteDef =") &&
                allPaletteShardSources.contains("secondaryContainer = 0xFF4C3B68,") &&
                allPaletteShardSources.contains("onSecondaryContainer = 0xFFFFFFFF,") &&
                allPaletteShardSources.contains("tertiaryContainer = 0xFFB8305B,") &&
                allPaletteShardSources.contains("onTertiaryContainer = 0xFFFFFFFF,") &&
                allPaletteShardSources.contains("errorContainer = 0xFF93000A,") &&
                allPaletteShardSources.contains("onErrorContainer = 0xFFFFDAD6,") &&
                allPaletteShardSources.contains("surfaceVariant = 0xFF49454F,") &&
                allPaletteShardSources.contains("outline = 0xFFA7A3AE,"),
        )
        for ((fileName, content) in generated) {
            if (fileName == "GeneratedCanonicalPalettes.kt" ||
                fileName.startsWith(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX)
            ) {
                val lineCount = content.lines().size
                assertTrue(
                    "Generated palette file $fileName has $lineCount lines (must stay <= 2000)",
                    lineCount <= 2000,
                )
            }
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun renderEmitsExtendedOnTertiaryAndInverseColorSchemeOverridesWhenPresent() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        val parsed = JsonSlurper().parse(snapshot) as MutableMap<String, Any?>
        val palettes = parsed["palettes"] as List<MutableMap<String, Any?>>
        for (palette in palettes) {
            when (palette["androidKey"]) {
                "material_design" -> {
                    val colorScheme = palette["colorScheme"] as MutableMap<String, Any?>
                    colorScheme["onTertiary"] = "#FFFFFF"
                    colorScheme["inverseSurface"] = "#1D1B20"
                    colorScheme["inverseOnSurface"] = "#FEF7FF"
                    colorScheme["inversePrimary"] = "#EADDFF"
                }

                "material_design_dark" -> {
                    val colorScheme = palette["colorScheme"] as MutableMap<String, Any?>
                    colorScheme["onTertiary"] = "#1F1F1F"
                    colorScheme["inverseSurface"] = "#E6E0E9"
                    colorScheme["inverseOnSurface"] = "#141218"
                    colorScheme["inversePrimary"] = "#4F378B"
                }
            }
        }
        val tempFile = Files.createTempFile("canonical-tokens-12-cs-", ".json").toFile()
        try {
            tempFile.writeText(JsonOutput.toJson(parsed))
            val generated = DesignTokenCodegen.render(tempFile)
            val allPaletteShardSources =
                generated
                    .filterKeys { it.startsWith(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX) }
                    .values
                    .joinToString("\n")
            assertTrue(
                "Expected all 12 PaletteColorSchemeOverrides fields for material_design",
                allPaletteShardSources.contains("onTertiary = 0xFFFFFFFF,") &&
                    allPaletteShardSources.contains("inverseSurface = 0xFF1D1B20,") &&
                    allPaletteShardSources.contains("inverseOnSurface = 0xFFFEF7FF,") &&
                    allPaletteShardSources.contains("inversePrimary = 0xFFEADDFF,"),
            )
            assertTrue(
                "Expected all 12 PaletteColorSchemeOverrides fields for material_design_dark",
                allPaletteShardSources.contains("onTertiary = 0xFF1F1F1F,") &&
                    allPaletteShardSources.contains("inverseSurface = 0xFFE6E0E9,") &&
                    allPaletteShardSources.contains("inverseOnSurface = 0xFF141218,") &&
                    allPaletteShardSources.contains("inversePrimary = 0xFF4F378B,"),
            )
        } finally {
            tempFile.delete()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun renderOmitsColorSchemeOverridesWhenAbsentFromSnapshot() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        val parsed = JsonSlurper().parse(snapshot) as MutableMap<String, Any?>
        val palettes = parsed["palettes"] as List<MutableMap<String, Any?>>
        for (palette in palettes) {
            palette.remove("colorScheme")
        }
        val tempFile = Files.createTempFile("canonical-tokens-no-cs-", ".json").toFile()
        try {
            tempFile.writeText(JsonOutput.toJson(parsed))
            val generated = DesignTokenCodegen.render(tempFile)
            val allPaletteSources =
                generated
                    .filterKeys {
                        it == "GeneratedCanonicalPalettes.kt" ||
                            it.startsWith(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX)
                    }.values
                    .joinToString("\n")
            assertFalse(
                "Palettes without colorScheme must not emit PaletteColorSchemeOverrides",
                allPaletteSources.contains("colorScheme = PaletteColorSchemeOverrides("),
            )
        } finally {
            tempFile.delete()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun renderEmitsStargateDesktopAdaptationAndTelemetryDeterministically() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected canonical-tokens.json at ${snapshot.absolutePath}", snapshot.isFile)

        val firstRun = DesignTokenCodegen.render(snapshot)
        val secondRun = DesignTokenCodegen.render(snapshot)
        assertTrue(
            "Repeated DesignTokenCodegen.render runs must produce identical output",
            firstRun == secondRun,
        )

        val layoutPacksKt = requireNotNull(firstRun["GeneratedCanonicalLayoutPacks.kt"])
        val layoutPackShards =
            firstRun.filterKeys { it.startsWith(DesignTokenCodegen.LAYOUT_PACK_SHARD_DIR_PREFIX) }
        assertTrue("Expected non-empty layout pack shards", layoutPackShards.isNotEmpty())
        val allLayoutPackShardSources = layoutPackShards.values.joinToString("\n")

        assertTrue(
            "Expected CanonicalLayoutPacks index to delegate STARGATE to factory",
            layoutPacksKt.contains("val STARGATE: LayoutPack = layoutPackStargate()"),
        )
        assertTrue(
            "Expected STARGATE to emit generated DesktopAdaptation with STARGATE_TACTICAL header and 6.dp panelRadius",
            allLayoutPackShardSources.contains("headerStyle = DesktopHeaderStyle.STARGATE_TACTICAL,") &&
                allLayoutPackShardSources.contains("cornerStyle = DesktopCornerStyle.SHARP,") &&
                allLayoutPackShardSources.contains("panelRadius = 6.dp,") &&
                allLayoutPackShardSources.contains("controlRadius = 4.dp,"),
        )
        assertTrue(
            "Expected STARGATE to emit StargateTelemetryTokens and STARGATE_TELEMETRY accessor",
            allLayoutPackShardSources.contains("stargateTelemetry = StargateTelemetryTokens(") &&
                allLayoutPackShardSources.contains("chevronCount = 7,") &&
                allLayoutPackShardSources.contains("notchCount = 3,") &&
                allLayoutPackShardSources.contains("headerCompactInlineMinWidth = 480.dp,") &&
                allLayoutPackShardSources.contains("desktopMenuReadoutBreakpoint = 960.dp,") &&
                layoutPacksKt.contains(
                    "val STARGATE_TELEMETRY: StargateTelemetryTokens = requireNotNull(STARGATE.stargateTelemetry)",
                ),
        )
        assertTrue(
            "CanonicalLayoutPacks must keep emitting DEFAULT_DESKTOP_ADAPTATION",
            layoutPacksKt.contains("val DEFAULT_DESKTOP_ADAPTATION = DesktopAdaptation("),
        )
        assertFalse(
            "All 21 canonical layout packs must emit explicit DesktopAdaptation blocks without falling back to DEFAULT_DESKTOP_ADAPTATION",
            allLayoutPackShardSources.contains("desktopAdaptation = DEFAULT_DESKTOP_ADAPTATION,"),
        )
        val inlineDesktopAdaptationCount =
            Regex("""desktopAdaptation = DesktopAdaptation\(""").findAll(allLayoutPackShardSources).count()
        assertEquals(
            "Expected all 21 canonical layout packs to emit inline DesktopAdaptation blocks",
            21,
            inlineDesktopAdaptationCount,
        )
        assertTrue(
            "GeneratedCanonicalLayoutPacks.kt must stay thin (< 250 lines), got ${layoutPacksKt.lines().size}",
            layoutPacksKt.lines().size < 250,
        )
        for ((fileName, content) in layoutPackShards) {
            val lineCount = content.lines().size
            assertTrue(
                "Generated layout pack shard $fileName has $lineCount lines (must stay <= 2000)",
                lineCount <= 2000,
            )
        }

        val parsed = JsonSlurper().parse(snapshot) as MutableMap<String, Any?>
        val layouts = parsed["layouts"] as List<MutableMap<String, Any?>>
        for (layout in layouts) {
            if (layout["id"] != "stargate_command") {
                layout.remove("desktopAdaptation")
            }
        }
        val tempFile = Files.createTempFile("canonical-tokens-missing-desktop-", ".json").toFile()
        try {
            tempFile.writeText(JsonOutput.toJson(parsed))
            val error =
                assertThrows(IllegalArgumentException::class.java) {
                    DesignTokenCodegen.render(tempFile)
                }
            assertTrue(
                "Expected missing layout desktopAdaptation to fail fast, got: ${error.message}",
                error.message.orEmpty().contains("desktopAdaptation must be defined in canonical-tokens.json"),
            )
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun renderEmitsCanonicalDensityAndTactileBevelTokensForSchemaV7() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected canonical-tokens.json at ${snapshot.absolutePath}", snapshot.isFile)

        val generated = DesignTokenCodegen.render(snapshot)
        val densityAndBevelKt = requireNotNull(generated["GeneratedCanonicalDensityAndBevelTokens.kt"])
        assertTrue(
            "Expected MIN_TOUCH_TARGET = 48.dp",
            densityAndBevelKt.contains("val MIN_TOUCH_TARGET: Dp = 48.dp"),
        )
        assertTrue(
            "Expected COMPACT, STANDARD, COMFORTABLE density tiers",
            densityAndBevelKt.contains("val COMPACT: ResolvedDensityTokens = ResolvedDensityTokens(") &&
                densityAndBevelKt.contains("val STANDARD: ResolvedDensityTokens = ResolvedDensityTokens(") &&
                densityAndBevelKt.contains("val COMFORTABLE: ResolvedDensityTokens = ResolvedDensityTokens("),
        )
        assertTrue(
            "Expected layout overrides for SwissGrid, FrutigerAero, BottomTerminal",
            densityAndBevelKt.contains("object SwissGridOverride") &&
                densityAndBevelKt.contains("object FrutigerAeroOverride") &&
                densityAndBevelKt.contains("object BottomTerminalOverride"),
        )
        assertTrue(
            "Expected TactileBevel numeric alpha and rim width constants",
            densityAndBevelKt.contains("const val DISABLED_ALPHA_SCALE: Float = 0.38f") &&
                densityAndBevelKt.contains("const val HIGH_CONTRAST_ALPHA_SCALE: Float = 0.0f") &&
                densityAndBevelKt.contains("val NORMAL_RIM_WIDTH: Dp = 1.dp") &&
                densityAndBevelKt.contains("val HIGH_CONTRAST_RIM_WIDTH_FLOOR: Dp = 2.dp") &&
                densityAndBevelKt.contains("const val RAISED_LIGHT_TOP_ARC: Float = 0.42f") &&
                densityAndBevelKt.contains("const val SUNKEN_DARK_TOP_ARC: Float = 0.4f"),
        )
    }

    @Test
    fun renderEmitsCanonicalMotionTokensFromSchemaV7Snapshot() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected canonical-tokens.json at ${snapshot.absolutePath}", snapshot.isFile)

        val generated = DesignTokenCodegen.render(snapshot)
        val motionKt = requireNotNull(generated["GeneratedCanonicalMotionTokens.kt"])
        assertTrue(motionKt.contains("object CanonicalMotionTokens"))
        assertTrue(motionKt.contains("const val STANDARD_SETTLE_DURATION_MS: Int = 280"))
        assertTrue(motionKt.contains("const val STANDARD_PRESS_DURATION_MS: Int = 120"))
        assertTrue(motionKt.contains("const val STANDARD_REFLOW_DURATION_MS: Int = 200"))
        assertTrue(motionKt.contains("const val STANDARD_TOGGLE_SLIDE_DURATION_MS: Int = 180"))
        assertTrue(motionKt.contains("const val EXPRESSIVE_SETTLE_DURATION_MS: Int = 340"))
        assertTrue(motionKt.contains("const val EXPRESSIVE_SPRING_DAMPING_RATIO: Float = 0.75f"))
        assertTrue(motionKt.contains("const val EXPRESSIVE_SPRING_STIFFNESS: Float = 400.0f"))
        assertTrue(motionKt.contains("const val REDUCED_SETTLE_DURATION_MS: Int = 0"))
        assertTrue(motionKt.contains("const val REDUCED_POLICY_OVERLAY_MODE: String = \"CROSSFADE\""))
        assertTrue(motionKt.contains("const val REDUCED_POLICY_OVERLAY_DURATION_MS: Int = 150"))
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun renderEmitsSliderTrackStyleForAll21PacksAndWinampSharp() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected canonical-tokens.json at ${snapshot.absolutePath}", snapshot.isFile)

        val generated = DesignTokenCodegen.render(snapshot)
        val layoutPackShards =
            generated.filterKeys { it.startsWith(DesignTokenCodegen.LAYOUT_PACK_SHARD_DIR_PREFIX) }
        assertTrue("Expected non-empty layout pack shards", layoutPackShards.isNotEmpty())
        val allLayoutPackShardSources = layoutPackShards.values.joinToString("\n")

        val sliderTrackStyleCount =
            Regex("""sliderTrackStyle = SliderTrackStyle\.[A-Z_]+,""").findAll(allLayoutPackShardSources).count()
        assertEquals(
            "Expected all 21 canonical layout packs to emit explicit sliderTrackStyle",
            21,
            sliderTrackStyleCount,
        )

        val winampBlock =
            allLayoutPackShardSources
                .substringAfter("internal fun layoutPackWinamp(): LayoutPack =")
                .substringBefore("internal fun layoutPack")
        assertTrue(
            "Expected WINAMP LayoutPack to emit sliderTrackStyle = SliderTrackStyle.SHARP",
            winampBlock.contains("sliderTrackStyle = SliderTrackStyle.SHARP,"),
        )

        val missingParsed = JsonSlurper().parse(snapshot) as MutableMap<String, Any?>
        val missingLayouts = missingParsed["layouts"] as List<MutableMap<String, Any?>>
        missingLayouts.first().remove("sliderTrackStyle")
        val missingFile = Files.createTempFile("canonical-tokens-missing-slider-", ".json").toFile()
        try {
            missingFile.writeText(JsonOutput.toJson(missingParsed))
            val error =
                assertThrows(IllegalArgumentException::class.java) {
                    DesignTokenCodegen.render(missingFile)
                }
            assertTrue(
                "Expected missing sliderTrackStyle to fail fast, got: ${error.message}",
                error.message.orEmpty().contains("Missing required 'sliderTrackStyle'"),
            )
        } finally {
            missingFile.delete()
        }

        val invalidParsed = JsonSlurper().parse(snapshot) as MutableMap<String, Any?>
        val invalidLayouts = invalidParsed["layouts"] as List<MutableMap<String, Any?>>
        invalidLayouts.first()["sliderTrackStyle"] = "INVALID_TRACK_STYLE"
        val invalidFile = Files.createTempFile("canonical-tokens-invalid-slider-", ".json").toFile()
        try {
            invalidFile.writeText(JsonOutput.toJson(invalidParsed))
            val error =
                assertThrows(IllegalArgumentException::class.java) {
                    DesignTokenCodegen.render(invalidFile)
                }
            assertTrue(
                "Expected invalid sliderTrackStyle to fail fast, got: ${error.message}",
                error.message.orEmpty().contains("Invalid 'sliderTrackStyle'"),
            )
        } finally {
            invalidFile.delete()
        }
    }

    @Test
    fun renderShardsWearDesignTokensByFamilyWithinLineCeiling() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected canonical-tokens.json at ${snapshot.absolutePath}", snapshot.isFile)

        val generated = DesignTokenCodegen.render(snapshot)
        val wearIndexKt = requireNotNull(generated["GeneratedWearDesignTokens.kt"])
        val wearShards =
            generated.filterKeys { it.startsWith(DesignTokenCodegen.WEAR_PALETTE_SHARD_DIR_PREFIX) }
        assertTrue("Expected non-empty Wear palette shards", wearShards.isNotEmpty())
        val allWearShardSources = wearShards.values.joinToString("\n")

        assertTrue(
            "Expected GeneratedWearDesignTokens.kt to retain DEFAULT_PALETTE_KEY and delegate DARK_PALETTES to factory calls",
            wearIndexKt.contains("const val DEFAULT_PALETTE_KEY: String = \"cobalt\"") &&
                wearIndexKt.contains("\"cobalt\" to wearPaletteCobalt(),"),
        )
        assertTrue(
            "Expected Wear palette shards to define internal fun wearPaletteCobalt()",
            allWearShardSources.contains("internal fun wearPaletteCobalt(): WearCanonicalPalette = WearCanonicalPalette("),
        )
        assertTrue(
            "GeneratedWearDesignTokens.kt must stay thin (< 350 lines), got ${wearIndexKt.lines().size}",
            wearIndexKt.lines().size < 350,
        )
        for ((fileName, content) in wearShards) {
            val lineCount = content.lines().size
            assertTrue(
                "Generated Wear shard $fileName has $lineCount lines (must stay <= 2000)",
                lineCount <= 2000,
            )
            assertTrue(
                "Generated Wear shard $fileName has $lineCount lines (expected < 900)",
                lineCount < 900,
            )
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun renderHandlesSimulatedGrowthOfDarkPalettesAndLayoutPacksWithinLineCeiling() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        val parsed = JsonSlurper().parse(snapshot) as MutableMap<String, Any?>
        val palettes = (parsed["palettes"] as List<MutableMap<String, Any?>>).toMutableList()
        val templateDark =
            requireNotNull(palettes.firstOrNull { !(it["light"] as Boolean) }) {
                "Expected at least one dark palette in canonical-tokens.json"
            }
        val targetFamily = templateDark["family"] as String
        for (i in 1..40) {
            val clone = LinkedHashMap(templateDark)
            clone["androidKey"] = "synthetic_dark_$i"
            clone["id"] = "synthetic_dark_$i"
            clone["name"] = "Synthetic Dark $i"
            clone["family"] = targetFamily
            palettes += clone
        }
        parsed["palettes"] = palettes

        val layouts = (parsed["layouts"] as List<MutableMap<String, Any?>>).toMutableList()
        val templateLayout = layouts.first()
        for (i in 1..16) {
            val clone = LinkedHashMap(templateLayout)
            clone["androidKey"] = "synthetic_layout_$i"
            clone["id"] = "synthetic_layout_$i"
            clone["constName"] = "SYNTHETIC_LAYOUT_$i"
            clone["name"] = "Synthetic Layout $i"
            layouts += clone
        }
        parsed["layouts"] = layouts

        val tempFile = Files.createTempFile("canonical-tokens-growth-", ".json").toFile()
        try {
            tempFile.writeText(JsonOutput.toJson(parsed))
            val firstRun = DesignTokenCodegen.render(tempFile)
            val secondRun = DesignTokenCodegen.render(tempFile)
            assertEquals("Simulated growth render must be deterministic", firstRun, secondRun)

            val wearShards =
                firstRun.filterKeys { it.startsWith(DesignTokenCodegen.WEAR_PALETTE_SHARD_DIR_PREFIX) }
            assertTrue(
                "Expected multi-part Wear palette shard splitting when a family exceeds 20 dark palettes",
                wearShards.keys.any { it.contains("Part2.kt") },
            )
            val layoutShards =
                firstRun.filterKeys { it.startsWith(DesignTokenCodegen.LAYOUT_PACK_SHARD_DIR_PREFIX) }
            assertTrue(
                "Expected at least 5 layout pack shards for 37 layout packs capped at 8 per shard",
                layoutShards.size >= 5,
            )

            for ((fileName, content) in firstRun) {
                val lineCount = content.lines().size
                assertTrue(
                    "Generated file $fileName has $lineCount lines under simulated growth (must stay <= 2000)",
                    lineCount <= 2000,
                )
            }
        } finally {
            tempFile.delete()
        }
    }
}

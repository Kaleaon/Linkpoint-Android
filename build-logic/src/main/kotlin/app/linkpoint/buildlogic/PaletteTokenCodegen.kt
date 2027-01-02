package app.linkpoint.buildlogic

import app.linkpoint.buildlogic.DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX
import app.linkpoint.buildlogic.DesignTokenCodegen.appendDesktopAdaptation
import app.linkpoint.buildlogic.DesignTokenCodegen.escapeKotlinString
import app.linkpoint.buildlogic.DesignTokenCodegen.familyToPascalCase
import app.linkpoint.buildlogic.DesignTokenCodegen.formatFloat
import app.linkpoint.buildlogic.DesignTokenCodegen.hexAlphaToKotlinLong
import app.linkpoint.buildlogic.DesignTokenCodegen.hexToKotlinLong
import app.linkpoint.buildlogic.DesignTokenCodegen.toPascalIdentifier

internal object PaletteTokenCodegen {
    private const val MAX_PALETTES_PER_SHARD = 12

    private val baseColorOrder =
        listOf(
            "bg",
            "surf",
            "surf2",
            "ink",
            "ink2",
            "muted",
            "pri",
            "onpri",
            "priC",
            "onpriC",
            "sec",
            "onsec",
            "sec2",
            "bdg",
            "onbdg",
            "info",
            "outv",
            "ok",
            "onok",
            "err",
            "onerr",
            "warn",
            "onwarn",
            "sky1",
            "sky2",
            "gnd",
            "gnd2",
        )

    private val colorSchemeOverrideOrder =
        listOf(
            "secondaryContainer",
            "onSecondaryContainer",
            "onTertiary",
            "tertiaryContainer",
            "onTertiaryContainer",
            "errorContainer",
            "onErrorContainer",
            "surfaceVariant",
            "outline",
            "inverseSurface",
            "inverseOnSurface",
            "inversePrimary",
        )

    private val surfaceTokenOrder =
        listOf(
            "surfaceDim",
            "surfaceContainerLowest",
            "surfaceContainerLow",
            "surfaceContainer",
            "surfaceContainerHigh",
            "surfaceContainerHighest",
            "surfaceBright",
        )

    private fun paletteFactoryName(androidKey: String): String = "palette${toPascalIdentifier(androidKey, "palette factory name")}"

    @Suppress("UNCHECKED_CAST")
    private fun StringBuilder.appendPaletteEffects(effects: Map<String, Any?>) {
        val shadows = effects["shadows"] as Map<String, Any?>
        appendLine("            effects = PaletteEffects(")
        appendLine("                shadows = ShadowEffect(")
        appendLine("                    enabled = ${shadows["enabled"] as Boolean},")
        appendLine("                    elevation = ${formatFloat(shadows["elevation"] as Number)},")
        appendLine("                    blur = ${formatFloat(shadows["blur"] as Number)},")
        appendLine("                    color = ${hexAlphaToKotlinLong(shadows["color"] as String)},")
        appendLine("                ),")
        val blur = effects["blur"] as? Map<String, Any?>
        if (blur != null) {
            appendLine("                blur = BlurEffect(")
            appendLine("                    enabled = ${blur["enabled"] as Boolean},")
            appendLine("                    radius = ${formatFloat(blur["radius"] as Number)},")
            appendLine("                ),")
        }
        val gradients = effects["gradients"] as? Map<String, Any?>
        if (gradients != null) {
            val stops = gradients["stops"] as List<Map<String, Any?>>
            appendLine("                gradients = GradientEffect(")
            appendLine("                    enabled = ${gradients["enabled"] as Boolean},")
            appendLine("                    angle = ${formatFloat(gradients["angle"] as Number)},")
            appendLine("                    stops = listOf(")
            for (stop in stops) {
                appendLine(
                    "                        GradientStop(" +
                        "offset = ${formatFloat(stop["offset"] as Number)}, " +
                        "color = ${hexToKotlinLong(stop["color"] as String)}),",
                )
            }
            appendLine("                    ),")
            appendLine("                ),")
        }
        val metallic = effects["metallic"] as? Map<String, Any?>
        if (metallic != null) {
            val grad = metallic["gradient"] as Map<String, String>
            appendLine("                metallic = MetallicEffect(")
            appendLine("                    enabled = ${metallic["enabled"] as Boolean},")
            appendLine("                    variant = MetallicVariant.${metallic["variant"] as String},")
            appendLine("                    gradient = MetallicGradient(")
            appendLine("                        base = ${hexToKotlinLong(grad.getValue("base"))},")
            appendLine("                        highlight = ${hexToKotlinLong(grad.getValue("highlight"))},")
            appendLine("                        shadow = ${hexToKotlinLong(grad.getValue("shadow"))},")
            appendLine("                        shimmer = ${hexToKotlinLong(grad.getValue("shimmer"))},")
            appendLine("                    ),")
            appendLine("                    intensity = ${formatFloat(metallic["intensity"] as Number)},")
            appendLine("                ),")
        }
        val overlays = effects["overlays"] as? Map<String, Any?>
        if (overlays != null) {
            appendLine("                overlays = OverlayEffect(")
            appendLine("                    enabled = ${overlays["enabled"] as Boolean},")
            appendLine("                    color = ${hexToKotlinLong(overlays["color"] as String)},")
            appendLine("                    opacity = ${formatFloat(overlays["opacity"] as Number)},")
            appendLine("                    blendMode = \"${escapeKotlinString(overlays["blendMode"] as String)}\",")
            appendLine("                ),")
        }
        val shimmer = effects["shimmer"] as? Map<String, Any?>
        if (shimmer != null) {
            appendLine("                shimmer = ShimmerEffect(")
            appendLine("                    enabled = ${shimmer["enabled"] as Boolean},")
            appendLine("                    speed = ${formatFloat(shimmer["speed"] as Number)},")
            appendLine("                    intensity = ${formatFloat(shimmer["intensity"] as Number)},")
            appendLine("                    angle = ${formatFloat(shimmer["angle"] as Number)},")
            appendLine("                ),")
        }
        appendLine("            ),")
    }

    @Suppress("UNCHECKED_CAST")
    fun renderPalettesByFamily(
        palettes: List<Map<String, Any?>>,
        aliases: Map<String, String>,
    ): Map<String, String> {
        val factoryNames = LinkedHashMap<String, String>(palettes.size)
        val seenFactoryNames = HashSet<String>(palettes.size)
        for (palette in palettes) {
            val rawKey = palette["androidKey"] as String
            val fnName = paletteFactoryName(rawKey)
            require(seenFactoryNames.add(fnName)) {
                "Duplicate palette factory name '$fnName' for key '$rawKey'"
            }
            factoryNames[rawKey] = fnName
        }

        val registryContent =
            buildString {
                appendLine(
                    "// AUTO-GENERATED by :app:generateDesignTokens from " +
                        "app/src/main/design-tokens/canonical-tokens.json.",
                )
                appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
                appendLine("package app.linkpoint.viewer.theme")
                appendLine()
                appendLine("/** Immutable canonical colour palettes generated from linkpoint-design palettes.js. */")
                appendLine("object CanonicalPalettes {")
                appendLine("    val ALL: List<PaletteDef> = listOf(")
                for (palette in palettes) {
                    val rawKey = palette["androidKey"] as String
                    appendLine("        ${factoryNames.getValue(rawKey)}(),")
                }
                appendLine("    )")
                appendLine()
                appendLine("    val CANONICAL_KEYS: Set<String> = ALL.map { it.key }.toSet()")
                appendLine()
                appendLine("    val ALIASES: Map<String, String> = mapOf(")
                for ((alias, target) in aliases) {
                    appendLine("        \"${escapeKotlinString(alias)}\" to \"${escapeKotlinString(target)}\",")
                }
                appendLine("    )")
                appendLine()
                appendLine("    val FAMILIES: Map<String, PaletteFamily> = mapOf(")
                for (palette in palettes) {
                    val androidKey = escapeKotlinString(palette["androidKey"] as String)
                    val family = palette["family"] as String
                    appendLine("        \"$androidKey\" to PaletteFamily.$family,")
                }
                appendLine("    )")
                appendLine("}")
            }

        val result = LinkedHashMap<String, String>()
        result["GeneratedCanonicalPalettes.kt"] = registryContent

        val palettesByFamily = palettes.groupBy { it["family"] as String }.toSortedMap()
        for ((family, familyPalettes) in palettesByFamily) {
            val familySuffix = familyToPascalCase(family)
            val shardCount = (familyPalettes.size + MAX_PALETTES_PER_SHARD - 1) / MAX_PALETTES_PER_SHARD
            val baseChunkSize = familyPalettes.size / shardCount
            val remainder = familyPalettes.size % shardCount
            var offset = 0
            for (shardIndex in 0 until shardCount) {
                val chunkSize = baseChunkSize + if (shardIndex < remainder) 1 else 0
                val shardPalettes = familyPalettes.subList(offset, offset + chunkSize)
                offset += chunkSize
                val fileName =
                    if (shardCount == 1) {
                        "${PALETTE_SHARD_DIR_PREFIX}GeneratedCanonicalPalettes$familySuffix.kt"
                    } else {
                        "${PALETTE_SHARD_DIR_PREFIX}GeneratedCanonicalPalettes${familySuffix}Part${shardIndex + 1}.kt"
                    }
                result[fileName] = renderPaletteShard(shardPalettes, factoryNames)
            }
        }
        return result
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderPaletteShard(
        palettes: List<Map<String, Any?>>,
        factoryNames: Map<String, String>,
    ): String {
        val body =
            buildString {
                for ((index, palette) in palettes.withIndex()) {
                    val rawKey = palette["androidKey"] as String
                    val fnName = factoryNames.getValue(rawKey)
                    val androidKey = escapeKotlinString(rawKey)
                    val name = escapeKotlinString(palette["name"] as String)
                    val light = palette["light"] as Boolean
                    val note = escapeKotlinString(palette["note"] as String)
                    val colors = palette["colors"] as Map<String, String>
                    val surfaceTokens = palette["surfaceTokens"] as Map<String, String>
                    val colorScheme = palette["colorScheme"] as? Map<String, Any?>
                    val effects = palette["effects"] as? Map<String, Any?>
                    val paletteDesktopAdaptation =
                        requireNotNull(palette["desktopAdaptation"] as? Map<String, Any?>) {
                            "Missing required 'desktopAdaptation' block on palette '$androidKey' in canonical-tokens.json."
                        }

                    if (index > 0) {
                        appendLine()
                    }
                    appendLine("internal fun $fnName(): PaletteDef =")
                    appendLine("    PaletteDef(")
                    appendLine("        key = \"$androidKey\",")
                    appendLine("        name = \"$name\",")
                    appendLine("        light = $light,")
                    appendLine("        note = \"$note\",")
                    appendLine("        c = mapOf(")
                    for (token in baseColorOrder) {
                        val hex =
                            requireNotNull(colors[token]) {
                                "Missing color token '$token' in palette '$androidKey'"
                            }
                        appendLine("            \"$token\" to ${hexToKotlinLong(hex)},")
                    }
                    appendLine("        ),")
                    for (surfaceToken in surfaceTokenOrder) {
                        val hex = surfaceTokens[surfaceToken]
                        val expr = if (hex != null) hexToKotlinLong(hex) else "null"
                        appendLine("        $surfaceToken = $expr,")
                    }
                    if (effects != null) {
                        appendPaletteEffects(effects)
                    }
                    appendLine("        desktopAdaptation = DesktopAdaptation(")
                    appendDesktopAdaptation("            ", paletteDesktopAdaptation, "palettes.$androidKey.desktopAdaptation")
                    appendLine("        ),")
                    if (colorScheme != null && colorScheme.isNotEmpty()) {
                        val overrideEntries =
                            colorSchemeOverrideOrder.mapNotNull { roleKey ->
                                val rawValue = colorScheme[roleKey] ?: return@mapNotNull null
                                val hex =
                                    rawValue as? String
                                        ?: throw IllegalArgumentException(
                                            "Invalid non-string colorScheme.$roleKey in palette '$androidKey'",
                                        )
                                roleKey to hexToKotlinLong(hex)
                            }
                        if (overrideEntries.isNotEmpty()) {
                            appendLine("        colorScheme = PaletteColorSchemeOverrides(")
                            for ((roleKey, argbExpr) in overrideEntries) {
                                appendLine("            $roleKey = $argbExpr,")
                            }
                            appendLine("        ),")
                        }
                    }
                    appendLine("    )")
                }
            }

        val imports =
            buildList {
                if ("Color(" in body) add("androidx.compose.ui.graphics.Color")
                if (".dp" in body) add("androidx.compose.ui.unit.dp")
                if (".sp" in body) add("androidx.compose.ui.unit.sp")
            }

        return buildString {
            appendLine(
                "// AUTO-GENERATED by :app:generateDesignTokens from " +
                    "app/src/main/design-tokens/canonical-tokens.json.",
            )
            appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
            appendLine("package app.linkpoint.viewer.theme")
            if (imports.isNotEmpty()) {
                appendLine()
                for (imp in imports) {
                    appendLine("import $imp")
                }
            }
            appendLine()
            append(body)
        }
    }
}

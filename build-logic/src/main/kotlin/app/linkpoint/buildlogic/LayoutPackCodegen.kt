package app.linkpoint.buildlogic

import app.linkpoint.buildlogic.DesignTokenCodegen.LAYOUT_PACK_SHARD_DIR_PREFIX
import app.linkpoint.buildlogic.DesignTokenCodegen.appendDesktopAdaptation
import app.linkpoint.buildlogic.DesignTokenCodegen.escapeKotlinString
import app.linkpoint.buildlogic.DesignTokenCodegen.formatDp
import app.linkpoint.buildlogic.DesignTokenCodegen.formatFloat
import app.linkpoint.buildlogic.DesignTokenCodegen.toPascalIdentifier

internal object LayoutPackCodegen {
    private const val MAX_LAYOUT_PACKS_PER_SHARD = 8

    private val navChromeAliases =
        mapOf(
            "POLISHED" to "BOTTOM_DOCK",
            "ORBITAL" to "ORBITAL_HUD",
            "STARGATE" to "STARGATE_COMMAND",
            "WINAMP" to "WINAMP_CLASSIC",
        )

    private val validShadowPolicies = setOf("NONE", "BEVEL", "ELEVATED")
    private val validSliderTrackStyles =
        setOf(
            "ROUNDED",
            "SHARP",
            "HAIRLINE",
            "TACTILE_GROOVE",
            "CHAMFERED",
            "SEGMENTED_BLOCKS",
            "SEGMENTED_PILLS",
        )

    private val validFontTokens =
        setOf(
            "ANTONIO",
            "NUNITO_SANS",
            "JOST",
            "SOURCE_SERIF_4",
            "SHARE_TECH_MONO",
            "JETBRAINS_MONO",
            "INTER",
            "OPEN_SANS",
            "ROBOTO",
            "SANS_SERIF",
            "SERIF",
            "MONOSPACE",
        )

    private fun layoutPackFactoryName(androidKey: String): String = "layoutPack${toPascalIdentifier(androidKey, "layout pack factory name")}"

    private fun StringBuilder.appendStargateTelemetry(
        indent: String,
        telemetry: Map<String, Any?>,
        ownerLabel: String,
    ) {
        fun reqInt(key: String): Int = requireNotNull((telemetry[key] as? Number)?.toInt()) {
            "Missing integer '$ownerLabel.stargateTelemetry.$key' in canonical-tokens.json"
        }

        fun reqDp(key: String): String = formatDp(
            requireNotNull(telemetry[key] as? Number) {
                "Missing dp number '$ownerLabel.stargateTelemetry.$key' in canonical-tokens.json"
            },
        )

        fun reqFloat(key: String): String = formatFloat(
            requireNotNull(telemetry[key] as? Number) {
                "Missing float number '$ownerLabel.stargateTelemetry.$key' in canonical-tokens.json"
            },
        )

        appendLine("${indent}chevronCount = ${reqInt("chevronCount")},")
        appendLine("${indent}chevronNarrowWidthThreshold = ${reqDp("chevronNarrowWidthThresholdDp")},")
        appendLine("${indent}chevronFullPreferredGap = ${reqDp("chevronFullPreferredGapDp")},")
        appendLine("${indent}chevronNarrowMinGap = ${reqDp("chevronNarrowMinGapDp")},")
        appendLine("${indent}chevronNarrowMaxGap = ${reqDp("chevronNarrowMaxGapDp")},")
        appendLine("${indent}chevronTipMaxWidthRatio = ${reqFloat("chevronTipMaxWidthRatio")},")
        appendLine("${indent}chevronTipMaxHeightRatio = ${reqFloat("chevronTipMaxHeightRatio")},")
        appendLine("${indent}chevronMaxTip = ${reqDp("chevronMaxTipDp")},")
        appendLine("${indent}chevronMinStripHeight = ${reqDp("chevronMinStripHeightDp")},")
        appendLine("${indent}chevronAccentPreferredGap = ${reqDp("chevronAccentPreferredGapDp")},")
        appendLine("${indent}chevronAccentMaxTip = ${reqDp("chevronAccentMaxTipDp")},")
        appendLine("${indent}chevronAccentTipMaxWidthRatio = ${reqFloat("chevronAccentTipMaxWidthRatio")},")
        appendLine("${indent}notchCount = ${reqInt("notchCount")},")
        appendLine("${indent}notchMinSurfaceWidth = ${reqDp("notchMinSurfaceWidthDp")},")
        appendLine("${indent}notchMinSurfaceHeight = ${reqDp("notchMinSurfaceHeightDp")},")
        appendLine("${indent}notchWidth = ${reqDp("notchWidthDp")},")
        appendLine("${indent}notchHeight = ${reqDp("notchHeightDp")},")
        appendLine("${indent}notchGap = ${reqDp("notchGapDp")},")
        appendLine("${indent}notchTipInset = ${reqDp("notchTipInsetDp")},")
        appendLine("${indent}notchCenterAlpha = ${reqFloat("notchCenterAlpha")},")
        appendLine("${indent}notchSideAlpha = ${reqFloat("notchSideAlpha")},")
        appendLine("${indent}headerCompactInlineMinWidth = ${reqDp("headerCompactInlineMinWidthDp")},")
        appendLine("${indent}headerCompactInlineWideWidth = ${reqDp("headerCompactInlineWideWidthDp")},")
        appendLine("${indent}headerCompactInlineStripWideWidth = ${reqDp("headerCompactInlineStripWideWidthDp")},")
        appendLine("${indent}headerCompactInlineStripCompactWidth = ${reqDp("headerCompactInlineStripCompactWidthDp")},")
        appendLine("${indent}headerCompactInlineStripHeight = ${reqDp("headerCompactInlineStripHeightDp")},")
        appendLine("${indent}headerCompactInlineReadoutMaxWidth = ${reqDp("headerCompactInlineReadoutMaxWidthDp")},")
        appendLine("${indent}headerCompactHairlineStripMaxWidth = ${reqDp("headerCompactHairlineStripMaxWidthDp")},")
        appendLine("${indent}headerCompactHairlineStripHeight = ${reqDp("headerCompactHairlineStripHeightDp")},")
        appendLine("${indent}headerFullStripMaxWidth = ${reqDp("headerFullStripMaxWidthDp")},")
        appendLine("${indent}headerFullStripHeight = ${reqDp("headerFullStripHeightDp")},")
        appendLine("${indent}desktopMenuStripWideWidth = ${reqDp("desktopMenuStripWideWidthDp")},")
        appendLine("${indent}desktopMenuReadoutBreakpoint = ${reqDp("desktopMenuReadoutBreakpointDp")},")
        appendLine("${indent}desktopMenuMediumBreakpoint = ${reqDp("desktopMenuMediumBreakpointDp")},")
        appendLine("${indent}desktopMenuStripMinBreakpoint = ${reqDp("desktopMenuStripMinBreakpointDp")},")
        appendLine("${indent}desktopMenuStripMediumWidth = ${reqDp("desktopMenuStripMediumWidthDp")},")
        appendLine("${indent}desktopMenuStripCompactWidth = ${reqDp("desktopMenuStripCompactWidthDp")},")
        appendLine("${indent}desktopMenuReadoutMaxWidth = ${reqDp("desktopMenuReadoutMaxWidthDp")},")
    }

    @Suppress("UNCHECKED_CAST")
    fun renderLayoutPacks(
        layouts: List<Map<String, Any?>>,
        aliases: Map<String, String>,
        defaultDesktopAdaptation: Map<String, Any?>,
        onWarning: (String) -> Unit,
    ): Map<String, String> {
        val factoryNames = LinkedHashMap<String, String>(layouts.size)
        val seenFactoryNames = HashSet<String>(layouts.size)
        for (layout in layouts) {
            val rawKey = layout["androidKey"] as String
            val fnName = layoutPackFactoryName(rawKey)
            require(seenFactoryNames.add(fnName)) {
                "Duplicate layout pack factory name '$fnName' for key '$rawKey'"
            }
            factoryNames[rawKey] = fnName
        }

        val indexBody =
            buildString {
                appendLine("/** Immutable canonical layout packs generated from linkpoint-design layouts.js. */")
                appendLine("object CanonicalLayoutPacks {")
                appendLine("    val DEFAULT_DESKTOP_ADAPTATION = DesktopAdaptation(")
                appendDesktopAdaptation("        ", defaultDesktopAdaptation, "desktopAdaptation")
                appendLine("    )")
                appendLine()
                for (layout in layouts) {
                    val constName = layout["constName"] as String
                    val rawKey = layout["androidKey"] as String
                    appendLine("    val $constName: LayoutPack = ${factoryNames.getValue(rawKey)}()")
                }
                appendLine()
                val hasStargateTelemetry =
                    layouts.any { it["constName"] == "STARGATE" && it["stargateTelemetry"] is Map<*, *> }
                if (hasStargateTelemetry) {
                    appendLine(
                        "    val STARGATE_TELEMETRY: StargateTelemetryTokens = requireNotNull(STARGATE.stargateTelemetry)",
                    )
                    appendLine()
                }
                appendLine("    val ALL: List<LayoutPack> = listOf(")
                for (layout in layouts) {
                    appendLine("        ${layout["constName"]},")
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
                appendLine("}")
            }

        val indexImports =
            buildList {
                if ("Color(" in indexBody) add("androidx.compose.ui.graphics.Color")
                if (".dp" in indexBody) add("androidx.compose.ui.unit.dp")
                if (".sp" in indexBody) add("androidx.compose.ui.unit.sp")
            }

        val indexContent =
            buildString {
                appendLine(
                    "// AUTO-GENERATED by :app:generateDesignTokens from " +
                        "app/src/main/design-tokens/canonical-tokens.json.",
                )
                appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
                appendLine("package app.linkpoint.viewer.theme")
                if (indexImports.isNotEmpty()) {
                    appendLine()
                    for (imp in indexImports) {
                        appendLine("import $imp")
                    }
                }
                appendLine()
                append(indexBody)
            }

        val result = LinkedHashMap<String, String>()
        result["GeneratedCanonicalLayoutPacks.kt"] = indexContent

        if (layouts.isNotEmpty()) {
            val shardCount = (layouts.size + MAX_LAYOUT_PACKS_PER_SHARD - 1) / MAX_LAYOUT_PACKS_PER_SHARD
            val baseChunkSize = layouts.size / shardCount
            val remainder = layouts.size % shardCount
            var offset = 0
            for (shardIndex in 0 until shardCount) {
                val chunkSize = baseChunkSize + if (shardIndex < remainder) 1 else 0
                val shardLayouts = layouts.subList(offset, offset + chunkSize)
                offset += chunkSize
                val fileName = "${LAYOUT_PACK_SHARD_DIR_PREFIX}GeneratedCanonicalLayoutPacksPart${shardIndex + 1}.kt"
                result[fileName] = renderLayoutPackShard(shardLayouts, factoryNames, onWarning)
            }
        }
        return result
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderLayoutPackShard(
        layouts: List<Map<String, Any?>>,
        factoryNames: Map<String, String>,
        onWarning: (String) -> Unit,
    ): String {
        val body =
            buildString {
                for ((index, layout) in layouts.withIndex()) {
                    val constName = layout["constName"] as String
                    val rawKey = layout["androidKey"] as String
                    val fnName = factoryNames.getValue(rawKey)
                    val androidKey = escapeKotlinString(rawKey)
                    val name = escapeKotlinString(layout["name"] as String)
                    val subtitle = escapeKotlinString(layout["subtitle"] as String)
                    val rawNavChrome = layout["navChrome"] as String
                    val remappedNavChrome = navChromeAliases[rawNavChrome]
                    if (remappedNavChrome != null) {
                        onWarning(
                            "[generateDesignTokens] Layout '$constName' (androidKey='$androidKey') uses legacy " +
                                "navChrome alias '$rawNavChrome'; remapping to '$remappedNavChrome'. " +
                                "Re-export canonical-tokens.json from linkpoint-design to remove this warning.",
                        )
                    }
                    val navChrome = remappedNavChrome ?: rawNavChrome
                    val cornerSmall = formatDp(layout["cornerSmallDp"] as Number)
                    val cornerMedium = formatDp(layout["cornerMediumDp"] as Number)
                    val cornerLarge = formatDp(layout["cornerLargeDp"] as Number)
                    val navRadius = layout["navIndicatorRadiusDp"] as Map<String, Any?>
                    val navTopStart = formatDp(navRadius["topStart"] as Number)
                    val navTopEnd = formatDp(navRadius["topEnd"] as Number)
                    val navBottomEnd = formatDp(navRadius["bottomEnd"] as Number)
                    val navBottomStart = formatDp(navRadius["bottomStart"] as Number)
                    val borderWidth = formatDp(layout["borderWidthDp"] as Number)
                    val useVoidBackground = layout["useVoidBackground"] as Boolean
                    val uppercaseHeaders = layout["uppercaseHeaders"] as Boolean
                    val displayFontToken = layout["displayFontToken"] as? String
                    require(!displayFontToken.isNullOrBlank()) {
                        "Missing required 'displayFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json. Expected one of ${validFontTokens.joinToString(", ")}. " +
                            "Update linkpoint-design/scripts/export-android-tokens.mjs and re-export canonical-tokens.json."
                    }
                    require(displayFontToken in validFontTokens) {
                        "Invalid 'displayFontToken' '$displayFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json; expected one of ${validFontTokens.joinToString(", ")}."
                    }
                    val bodyFontToken = layout["bodyFontToken"] as? String
                    require(!bodyFontToken.isNullOrBlank()) {
                        "Missing required 'bodyFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json. Expected one of ${validFontTokens.joinToString(", ")}. " +
                            "Update linkpoint-design/scripts/export-android-tokens.mjs and re-export canonical-tokens.json."
                    }
                    require(bodyFontToken in validFontTokens) {
                        "Invalid 'bodyFontToken' '$bodyFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json; expected one of ${validFontTokens.joinToString(", ")}."
                    }
                    val spacingUnit = formatDp(layout["spacingUnitDp"] as Number)
                    val headerLetterSpacing = formatFloat(layout["headerLetterSpacing"] as Number)
                    val cornerProfile = layout["cornerProfile"] as String
                    val densityProfile = layout["densityProfile"] as String
                    val motionProfile = layout["motionProfile"] as String
                    val rawShadowPolicy = layout["shadowPolicy"] as? String
                    require(!rawShadowPolicy.isNullOrBlank()) {
                        "Missing required 'shadowPolicy' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json. Expected one of ${validShadowPolicies.joinToString(", ")}. " +
                            "Update linkpoint-design/scripts/export-android-tokens.mjs to emit 'shadowPolicy' from " +
                            "docs/layout-variations.json and re-export canonical-tokens.json."
                    }
                    val shadowPolicy = rawShadowPolicy
                    require(shadowPolicy in validShadowPolicies) {
                        "Invalid 'shadowPolicy' '$shadowPolicy' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json; expected one of ${validShadowPolicies.joinToString(", ")} " +
                            "(uppercased from linkpoint-design/docs/layout-variations.json)."
                    }
                    val rawSliderTrackStyle = layout["sliderTrackStyle"] as? String
                    require(!rawSliderTrackStyle.isNullOrBlank()) {
                        "Missing required 'sliderTrackStyle' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json. Expected one of ${validSliderTrackStyles.joinToString(", ")}. " +
                            "Update linkpoint-design/scripts/export-android-tokens.mjs and re-export canonical-tokens.json."
                    }
                    val sliderTrackStyle = rawSliderTrackStyle
                    require(sliderTrackStyle in validSliderTrackStyles) {
                        "Invalid 'sliderTrackStyle' '$sliderTrackStyle' on layout '$constName' (androidKey='$androidKey') in " +
                            "canonical-tokens.json; expected one of ${validSliderTrackStyles.joinToString(", ")}."
                    }
                    val look = layout["look"] as Map<String, Any?>
                    val lookHead = look["head"] as String
                    val lookCard = look["card"] as String
                    val lookSeg = look["seg"] as String
                    val lookChips = look["chips"] as Boolean
                    val lookGap = formatDp(look["gapDp"] as Number)
                    val lookMeasure = (look["measureDp"] as? Number)?.let { formatDp(it) }

                    if (index > 0) {
                        appendLine()
                    }
                    appendLine("internal fun $fnName(): LayoutPack =")
                    appendLine("    LayoutPack(")
                    appendLine("        key = \"$androidKey\",")
                    appendLine("        name = \"$name\",")
                    appendLine("        subtitle = \"$subtitle\",")
                    appendLine("        navChrome = NavChrome.$navChrome,")
                    appendLine("        cornerSmall = $cornerSmall,")
                    appendLine("        cornerMedium = $cornerMedium,")
                    appendLine("        cornerLarge = $cornerLarge,")
                    appendLine(
                        "        navIndicatorRadius = NavIndicatorRadius(" +
                            "topStart = $navTopStart, topEnd = $navTopEnd, " +
                            "bottomEnd = $navBottomEnd, bottomStart = $navBottomStart),",
                    )
                    appendLine("        borderWidth = $borderWidth,")
                    appendLine("        useVoidBackground = $useVoidBackground,")
                    appendLine("        uppercaseHeaders = $uppercaseHeaders,")
                    appendLine("        displayFontFamily = PackFontRegistry.$displayFontToken,")
                    appendLine("        bodyFontFamily = PackFontRegistry.$bodyFontToken,")
                    appendLine("        spacingUnit = $spacingUnit,")
                    appendLine("        headerLetterSpacing = $headerLetterSpacing,")
                    appendLine("        cornerProfile = CornerProfile.$cornerProfile,")
                    appendLine("        densityProfile = DensityProfile.$densityProfile,")
                    appendLine("        motionProfile = MotionProfile.$motionProfile,")
                    appendLine("        shadowPolicy = ShadowPolicy.$shadowPolicy,")
                    appendLine("        sliderTrackStyle = SliderTrackStyle.$sliderTrackStyle,")
                    appendLine("        look = LayoutLook(")
                    appendLine("            head = HeadStyle.$lookHead,")
                    appendLine("            card = CardStyle.$lookCard,")
                    appendLine("            seg = SegStyle.$lookSeg,")
                    appendLine("            chips = $lookChips,")
                    appendLine("            gap = $lookGap,")
                    if (lookMeasure != null) {
                        appendLine("            measure = $lookMeasure,")
                    }
                    appendLine("        ),")
                    val layoutDesktopAdaptation =
                        requireNotNull(layout["desktopAdaptation"] as? Map<String, Any?>) {
                            "layouts.$androidKey.desktopAdaptation must be defined in canonical-tokens.json"
                        }
                    appendLine("        desktopAdaptation = DesktopAdaptation(")
                    appendDesktopAdaptation("            ", layoutDesktopAdaptation, "layouts.$androidKey.desktopAdaptation")
                    appendLine("        ),")
                    val layoutStargateTelemetry = layout["stargateTelemetry"] as? Map<String, Any?>
                    if (layoutStargateTelemetry != null) {
                        appendLine("        stargateTelemetry = StargateTelemetryTokens(")
                        appendStargateTelemetry("            ", layoutStargateTelemetry, "layouts.$androidKey")
                        appendLine("        ),")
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

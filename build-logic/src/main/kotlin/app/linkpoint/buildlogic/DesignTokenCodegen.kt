package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files

object DesignTokenCodegen {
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
            "tertiaryContainer",
            "onTertiaryContainer",
            "errorContainer",
            "onErrorContainer",
            "surfaceVariant",
            "outline",
        )

    private val navChromeAliases =
        mapOf(
            "POLISHED" to "BOTTOM_DOCK",
            "ORBITAL" to "ORBITAL_HUD",
            "STARGATE" to "STARGATE_COMMAND",
            "WINAMP" to "WINAMP_CLASSIC",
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

    private fun escapeKotlinString(raw: String): String = raw.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun hexToKotlinLong(hex: String): String {
        val clean = hex.removePrefix("#").uppercase()
        require(clean.length == 6 && clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            "Invalid 6-digit hex color: $hex"
        }
        return "0xFF$clean"
    }

    private fun hexAlphaToKotlinLong(hex: String): String {
        val clean = hex.removePrefix("#").uppercase()
        require(
            (clean.length == 6 || clean.length == 8) &&
                clean.all { it in '0'..'9' || it in 'A'..'F' },
        ) {
            "Invalid hex color: $hex"
        }
        return if (clean.length == 6) {
            "0xFF$clean"
        } else {
            // CSS #RRGGBBAA -> Android ARGB 0xAARRGGBB
            "0x${clean.substring(6, 8)}${clean.substring(0, 6)}"
        }
    }

    private fun formatDp(value: Number): String {
        val d = value.toDouble()
        return if (d == d.toLong().toDouble()) "${d.toLong()}.dp" else "$d.dp"
    }

    private fun formatSp(value: Number): String {
        val d = value.toDouble()
        return if (d == d.toLong().toDouble()) "${d.toLong()}.sp" else "$d.sp"
    }

    private fun formatFloat(value: Number): String {
        val d = value.toDouble()
        return "${d}f"
    }

    private val validShadowPolicies = setOf("NONE", "BEVEL", "ELEVATED")
    private val validDesktopHeaderStyles =
        setOf("STANDARD", "GEOMETRIC_STEPPED", "RULE", "GLASS", "TERMINAL_BAR", "LCARS_ELBOW", "FLAT", "EDITORIAL")
    private val validDesktopCornerStyles = setOf("ROUNDED", "SHARP", "PILL", "QUIET")
    private val validDesktopTextTransforms = setOf("UPPERCASE", "NONE", "LOWERCASE")
    private val validDesktopDockAlignments = setOf("LEFT", "CENTER", "RIGHT")
    private val validDesktopAccentBands = setOf("PRIMARY", "SECONDARY")

    @Suppress("UNCHECKED_CAST")
    private fun StringBuilder.appendDesktopShadow(
        indent: String,
        fieldName: String,
        shadow: Map<String, Any?>,
        ownerLabel: String,
    ) {
        val enabled =
            requireNotNull(shadow["enabled"] as? Boolean) {
                "Missing boolean '$ownerLabel.$fieldName.enabled' in canonical-tokens.json"
            }
        val offsetX =
            formatDp(
                requireNotNull(shadow["offsetXDp"] as? Number) {
                    "Missing number '$ownerLabel.$fieldName.offsetXDp' in canonical-tokens.json"
                },
            )
        val offsetY =
            formatDp(
                requireNotNull(shadow["offsetYDp"] as? Number) {
                    "Missing number '$ownerLabel.$fieldName.offsetYDp' in canonical-tokens.json"
                },
            )
        val blurRadius =
            formatDp(
                requireNotNull(shadow["blurRadiusDp"] as? Number) {
                    "Missing number '$ownerLabel.$fieldName.blurRadiusDp' in canonical-tokens.json"
                },
            )
        val colorHex =
            requireNotNull(shadow["color"] as? String) {
                "Missing string '$ownerLabel.$fieldName.color' in canonical-tokens.json"
            }
        appendLine("$indent$fieldName = DesktopShadowSpec(")
        appendLine("$indent    enabled = $enabled,")
        appendLine("$indent    offsetX = $offsetX,")
        appendLine("$indent    offsetY = $offsetY,")
        appendLine("$indent    blurRadius = $blurRadius,")
        appendLine("$indent    color = Color(${hexAlphaToKotlinLong(colorHex)}),")
        appendLine("$indent),")
    }

    @Suppress("UNCHECKED_CAST")
    private fun StringBuilder.appendDesktopAdaptation(
        indent: String,
        da: Map<String, Any?>,
        ownerLabel: String,
    ) {
        val wc =
            requireNotNull(da["windowChrome"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.windowChrome' in canonical-tokens.json"
            }
        val mb =
            requireNotNull(da["menuBar"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.menuBar' in canonical-tokens.json"
            }
        val tb =
            requireNotNull(da["taskbar"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.taskbar' in canonical-tokens.json"
            }
        val ch =
            requireNotNull(da["cameraHud"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.cameraHud' in canonical-tokens.json"
            }
        val sw =
            requireNotNull(da["sweep"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.sweep' in canonical-tokens.json"
            }

        val headerStyle = wc["headerStyle"] as? String
        require(headerStyle in validDesktopHeaderStyles) {
            "Invalid '$ownerLabel.windowChrome.headerStyle'='$headerStyle'"
        }
        val cornerStyle = wc["cornerStyle"] as? String
        require(cornerStyle in validDesktopCornerStyles) {
            "Invalid '$ownerLabel.windowChrome.cornerStyle'='$cornerStyle'"
        }
        val textTransform = mb["textTransform"] as? String
        require(textTransform in validDesktopTextTransforms) {
            "Invalid '$ownerLabel.menuBar.textTransform'='$textTransform'"
        }
        val dockAlignment = tb["dockAlignment"] as? String
        require(dockAlignment in validDesktopDockAlignments) {
            "Invalid '$ownerLabel.taskbar.dockAlignment'='$dockAlignment'"
        }
        val accentBand = sw["accentBand"] as? String
        require(accentBand in validDesktopAccentBands) {
            "Invalid '$ownerLabel.sweep.accentBand'='$accentBand'"
        }

        appendLine("${indent}windowChrome = DesktopWindowChromeTokens(")
        appendLine("$indent    titleBarHeight = ${formatDp(wc["titleBarHeightDp"] as Number)},")
        appendLine("$indent    headerStyle = DesktopHeaderStyle.$headerStyle,")
        appendLine("$indent    cornerStyle = DesktopCornerStyle.$cornerStyle,")
        appendLine("$indent    panelRadius = ${formatDp(wc["panelRadiusDp"] as Number)},")
        appendLine("$indent    controlRadius = ${formatDp(wc["controlRadiusDp"] as Number)},")
        appendLine("$indent    borderWidth = ${formatDp(wc["borderWidthDp"] as Number)},")
        appendDesktopShadow("$indent    ", "shadow", wc["shadow"] as Map<String, Any?>, "$ownerLabel.windowChrome")
        appendLine("$indent),")
        appendLine("${indent}menuBar = DesktopMenuBarTokens(")
        appendLine("$indent    height = ${formatDp(mb["heightDp"] as Number)},")
        appendLine("$indent    fontSize = ${formatSp(mb["fontSizeSp"] as Number)},")
        appendLine("$indent    letterSpacingEm = ${formatFloat(mb["letterSpacingEm"] as Number)},")
        appendLine("$indent    textTransform = DesktopTextTransform.$textTransform,")
        appendLine("$indent    dropdownRadius = ${formatDp(mb["dropdownRadiusDp"] as Number)},")
        appendDesktopShadow(
            "$indent    ",
            "dropdownShadow",
            mb["dropdownShadow"] as Map<String, Any?>,
            "$ownerLabel.menuBar",
        )
        appendLine("$indent),")
        appendLine("${indent}taskbar = DesktopTaskbarTokens(")
        appendLine("$indent    height = ${formatDp(tb["heightDp"] as Number)},")
        appendLine("$indent    buttonRadius = ${formatDp(tb["buttonRadiusDp"] as Number)},")
        appendLine("$indent    dockAlignment = DesktopDockAlignment.$dockAlignment,")
        appendLine("$indent    quickChatBorderRadius = ${formatDp(tb["quickChatBorderRadiusDp"] as Number)},")
        appendLine("$indent),")
        appendLine("${indent}cameraHud = DesktopAdaptationCameraHudTokens(")
        appendLine("$indent    panelRadius = ${formatDp(ch["panelRadiusDp"] as Number)},")
        appendLine("$indent    buttonRadius = ${formatDp(ch["buttonRadiusDp"] as Number)},")
        appendDesktopShadow("$indent    ", "shadow", ch["shadow"] as Map<String, Any?>, "$ownerLabel.cameraHud")
        appendLine("$indent),")
        appendLine("${indent}sweep = DesktopSweepTokens(")
        appendLine("$indent    elbowWidth = ${formatDp(sw["elbowWidthDp"] as Number)},")
        appendLine("$indent    titleCapRadius = ${formatDp(sw["titleCapRadiusDp"] as Number)},")
        appendLine("$indent    accentBand = DesktopAccentBand.$accentBand,")
        appendLine("$indent    showElbowBar = ${sw["showElbowBar"] as Boolean},")
        appendLine("$indent),")
    }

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

    @Suppress("UNCHECKED_CAST")
    fun render(
        snapshotFile: File,
        onWarning: (String) -> Unit = {},
    ): Map<String, String> {
        val parsed = JsonSlurper().parse(snapshotFile) as Map<String, Any?>
        val rawSchemaVersion = parsed["schemaVersion"]
        val schemaVersion =
            when (rawSchemaVersion) {
                is Int -> rawSchemaVersion
                is Long -> rawSchemaVersion.toInt()
                else -> null
            }
        require(schemaVersion == 6) {
            "Unsupported canonical-tokens.json schemaVersion '$rawSchemaVersion' (expected 6). " +
                "Re-export canonical-tokens.json using linkpoint-design/scripts/export-android-tokens.mjs " +
                "(schema v6)."
        }
        val defaultDesktopAdaptation =
            requireNotNull(parsed["desktopAdaptation"] as? Map<String, Any?>) {
                "Missing required top-level 'desktopAdaptation' block in canonical-tokens.json (schema v6)."
            }
        val layouts = parsed["layouts"] as List<Map<String, Any?>>
        val palettes = parsed["palettes"] as List<Map<String, Any?>>
        val layoutAliases = parsed["layoutAliases"] as Map<String, String>
        val paletteAliases = parsed["paletteAliases"] as Map<String, String>

        val paletteFiles = renderPalettesByFamily(palettes, paletteAliases)
        return buildMap {
            put(
                "GeneratedCanonicalLayoutPacks.kt",
                renderLayoutPacks(layouts, layoutAliases, defaultDesktopAdaptation, onWarning),
            )
            putAll(paletteFiles)
            put("GeneratedWearDesignTokens.kt", renderWearTokens(palettes, paletteAliases))
        }
    }

    private val wearLightToDarkCounterparts =
        mapOf(
            "material_design" to "material_design_dark",
            "liquid_glass" to "liquid_glass_dark",
            "pipboy_manual" to "pipboy_green",
            "aero" to "aero_aurora",
            "liquid_sky" to "aurora",
        )

    private const val WEAR_DEFAULT_PALETTE_KEY = "cobalt"

    private fun hexToKotlinArgbInt(hex: String): String = "${hexToKotlinLong(hex)}.toInt()"

    @Suppress("UNCHECKED_CAST")
    private fun renderWearTokens(
        palettes: List<Map<String, Any?>>,
        aliases: Map<String, String>,
    ): String = buildString {
        val darkPalettes = palettes.filter { !(it["light"] as Boolean) }
        val darkKeys = darkPalettes.map { it["androidKey"] as String }.toSet()
        require(WEAR_DEFAULT_PALETTE_KEY in darkKeys) {
            "Canonical dark default palette '$WEAR_DEFAULT_PALETTE_KEY' not found in canonical-tokens.json."
        }
        val lightPalettes = palettes.filter { it["light"] as Boolean }

        appendLine(
            "// AUTO-GENERATED by :app:generateDesignTokens from " +
                "app/src/main/design-tokens/canonical-tokens.json.",
        )
        appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
        appendLine("package app.linkpoint.wear.ui")
        appendLine()
        appendLine("/**")
        appendLine(" * Compact OLED-safe canonical palette and spacing token catalog for `:wear`.")
        appendLine(" *")
        appendLine(" * Generated from `app/src/main/design-tokens/canonical-tokens.json` so `:wear`")
        appendLine(" * stays completely decoupled from `:app` and `:viewer-theme`.")
        appendLine(" */")
        appendLine("data class WearCanonicalPalette(")
        appendLine("    val key: String,")
        appendLine("    val surfaceArgb: Int,")
        appendLine("    val surfaceVariantArgb: Int,")
        appendLine("    val inkArgb: Int,")
        appendLine("    val inkSecondaryArgb: Int,")
        appendLine("    val primaryArgb: Int,")
        appendLine("    val onPrimaryArgb: Int,")
        appendLine("    val primaryContainerArgb: Int,")
        appendLine("    val onPrimaryContainerArgb: Int,")
        appendLine("    val secondaryArgb: Int,")
        appendLine("    val onSecondaryArgb: Int,")
        appendLine("    val outlineArgb: Int,")
        appendLine("    val okArgb: Int,")
        appendLine("    val onOkArgb: Int,")
        appendLine("    val warnArgb: Int,")
        appendLine("    val onWarnArgb: Int,")
        appendLine("    val errorArgb: Int,")
        appendLine("    val onErrorArgb: Int,")
        appendLine("    val infoArgb: Int,")
        appendLine(")")
        appendLine()
        appendLine("object GeneratedWearDesignTokens {")
        appendLine("    const val DEFAULT_PALETTE_KEY: String = \"$WEAR_DEFAULT_PALETTE_KEY\"")
        appendLine("    const val OLED_BACKGROUND_ARGB: Int = 0xFF000000.toInt()")
        appendLine("    const val ON_LIGHT_ARGB: Int = 0xFF000000.toInt()")
        appendLine("    const val ON_DARK_ARGB: Int = 0xFFF9FAFB.toInt()")
        appendLine()
        appendLine("    const val SCREEN_HORIZONTAL_PADDING_DP: Float = 10f")
        appendLine("    const val SCREEN_VERTICAL_PADDING_DP: Float = 24f")
        appendLine("    const val LIST_ITEM_SPACING_DP: Float = 6f")
        appendLine("    const val ACTION_ROW_SPACING_DP: Float = 4f")
        appendLine("    const val TILE_PILL_CORNER_RADIUS_DP: Float = 20f")
        appendLine("    const val TILE_PILL_HORIZONTAL_PADDING_DP: Float = 12f")
        appendLine("    const val TILE_PILL_VERTICAL_PADDING_DP: Float = 8f")
        appendLine("    const val TILE_SPACER_DP: Float = 6f")
        appendLine()
        appendLine("    val ALL_CANONICAL_KEYS: Set<String> = setOf(")
        for (palette in palettes) {
            val androidKey = escapeKotlinString(palette["androidKey"] as String)
            appendLine("        \"$androidKey\",")
        }
        appendLine("    )")
        appendLine()
        appendLine("    val ALIASES: Map<String, String> = mapOf(")
        for ((alias, target) in aliases) {
            appendLine("        \"${escapeKotlinString(alias)}\" to \"${escapeKotlinString(target)}\",")
        }
        appendLine("    )")
        appendLine()
        appendLine("    val LIGHT_TO_DARK_FALLBACK: Map<String, String> = mapOf(")
        for (palette in lightPalettes) {
            val lightKey = palette["androidKey"] as String
            val darkTarget = wearLightToDarkCounterparts[lightKey]?.takeIf { it in darkKeys }
                ?: WEAR_DEFAULT_PALETTE_KEY
            appendLine(
                "        \"${escapeKotlinString(lightKey)}\" to \"${escapeKotlinString(darkTarget)}\",",
            )
        }
        appendLine("    )")
        appendLine()
        appendLine("    val DARK_PALETTES: Map<String, WearCanonicalPalette> = mapOf(")
        for (palette in darkPalettes) {
            val rawKey = palette["androidKey"] as String
            val androidKey = escapeKotlinString(rawKey)
            val colors = palette["colors"] as Map<String, String>
            fun req(token: String): String {
                val hex =
                    requireNotNull(colors[token]) {
                        "Missing color token '$token' in palette '$androidKey'"
                    }
                return hexToKotlinArgbInt(hex)
            }
            appendLine("        \"$androidKey\" to WearCanonicalPalette(")
            appendLine("            key = \"$androidKey\",")
            appendLine("            surfaceArgb = ${req("surf")},")
            appendLine("            surfaceVariantArgb = ${req("surf2")},")
            appendLine("            inkArgb = ${req("ink")},")
            appendLine("            inkSecondaryArgb = ${req("ink2")},")
            appendLine("            primaryArgb = ${req("pri")},")
            appendLine("            onPrimaryArgb = ${req("onpri")},")
            appendLine("            primaryContainerArgb = ${req("priC")},")
            appendLine("            onPrimaryContainerArgb = ${req("onpriC")},")
            appendLine("            secondaryArgb = ${req("sec")},")
            appendLine("            onSecondaryArgb = ${req("onsec")},")
            appendLine("            outlineArgb = ${req("outv")},")
            appendLine("            okArgb = ${req("ok")},")
            appendLine("            onOkArgb = ${req("onok")},")
            appendLine("            warnArgb = ${req("warn")},")
            appendLine("            onWarnArgb = ${req("onwarn")},")
            appendLine("            errorArgb = ${req("err")},")
            appendLine("            onErrorArgb = ${req("onerr")},")
            appendLine("            infoArgb = ${req("info")},")
            appendLine("        ),")
        }
        appendLine("    )")
        appendLine()
        appendLine("    fun resolvePaletteKey(rawKey: String): String {")
        appendLine("        val normalized = rawKey.trim().lowercase()")
        appendLine("        if (normalized.isEmpty()) return DEFAULT_PALETTE_KEY")
        appendLine("        val unaliased = ALIASES[normalized] ?: normalized")
        appendLine("        val darkKey = LIGHT_TO_DARK_FALLBACK[unaliased] ?: unaliased")
        appendLine("        return if (darkKey in DARK_PALETTES) darkKey else DEFAULT_PALETTE_KEY")
        appendLine("    }")
        appendLine()
        appendLine("    fun resolve(rawKey: String): WearCanonicalPalette = DARK_PALETTES.getValue(resolvePaletteKey(rawKey))")
        appendLine("}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderLayoutPacks(
        layouts: List<Map<String, Any?>>,
        aliases: Map<String, String>,
        defaultDesktopAdaptation: Map<String, Any?>,
        onWarning: (String) -> Unit,
    ): String = buildString {
        appendLine(
            "// AUTO-GENERATED by :app:generateDesignTokens from " +
                "app/src/main/design-tokens/canonical-tokens.json.",
        )
        appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
        appendLine("package app.linkpoint.viewer.theme")
        appendLine()
        appendLine("import androidx.compose.ui.graphics.Color")
        appendLine("import androidx.compose.ui.unit.dp")
        appendLine("import androidx.compose.ui.unit.sp")
        appendLine()
        appendLine("/** Immutable canonical layout packs generated from linkpoint-design layouts.js. */")
        appendLine("object CanonicalLayoutPacks {")
        appendLine("    val DEFAULT_DESKTOP_ADAPTATION = DesktopAdaptation(")
        appendDesktopAdaptation("        ", defaultDesktopAdaptation, "desktopAdaptation")
        appendLine("    )")
        appendLine()
        for (layout in layouts) {
            val constName = layout["constName"] as String
            val androidKey = escapeKotlinString(layout["androidKey"] as String)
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
            val look = layout["look"] as Map<String, Any?>
            val lookHead = look["head"] as String
            val lookCard = look["card"] as String
            val lookSeg = look["seg"] as String
            val lookChips = look["chips"] as Boolean
            val lookGap = formatDp(look["gapDp"] as Number)
            val lookMeasure = (look["measureDp"] as? Number)?.let { formatDp(it) }

            appendLine("    val $constName = LayoutPack(")
            appendLine("        key = \"$androidKey\",")
            appendLine("        name = \"$name\",")
            appendLine("        subtitle = \"$subtitle\",")
            appendLine("        navChrome = NavChrome.$navChrome,")
            appendLine("        cornerSmall = $cornerSmall,")
            appendLine("        cornerMedium = $cornerMedium,")
            appendLine("        cornerLarge = $cornerLarge,")
            appendLine("        navIndicatorRadius = NavIndicatorRadius(")
            appendLine("            topStart = $navTopStart,")
            appendLine("            topEnd = $navTopEnd,")
            appendLine("            bottomEnd = $navBottomEnd,")
            appendLine("            bottomStart = $navBottomStart,")
            appendLine("        ),")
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
            appendLine("        desktopAdaptation = DEFAULT_DESKTOP_ADAPTATION,")
            appendLine("    )")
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

    private fun paletteFactoryName(androidKey: String): String {
        val pascal =
            androidKey
                .split(Regex("[^A-Za-z0-9]+"))
                .filter { it.isNotEmpty() }
                .joinToString("") { part ->
                    part.replaceFirstChar { ch -> ch.uppercaseChar() }
                }
        require(pascal.isNotEmpty()) { "Cannot derive palette factory name from '$androidKey'" }
        return "palette$pascal"
    }

    internal const val PALETTE_SHARD_DIR_PREFIX = "palettes/"
    private const val MAX_PALETTES_PER_SHARD = 12

    private fun familyToPascalCase(family: String): String {
        val pascal =
            family
                .split(Regex("[^A-Za-z0-9]+"))
                .filter { it.isNotEmpty() }
                .joinToString("") { part ->
                    part.lowercase().replaceFirstChar { ch -> ch.uppercaseChar() }
                }
        require(pascal.isNotEmpty()) { "Cannot derive palette family file suffix from '$family'" }
        return pascal
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderPalettesByFamily(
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

        val imports = buildList {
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

    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")
    private const val UPSTREAM_DESIGN_TARBALL_BASE_URL =
        "https://codeload.github.com/Kaleaon/linkpoint-design/tar.gz"

    @Suppress("UNCHECKED_CAST")
    internal fun verifyCanonicalTokensProvenance(
        canonicalTokensFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
    ) {
        val parsed =
            try {
                JsonSlurper().parse(canonicalTokensFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse canonical-tokens.json at ${canonicalTokensFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("canonical-tokens.json root must be a JSON object.")

        val sourceCommit = parsed["sourceCommit"] as? String
        if (sourceCommit == null || !gitShaRegex.matches(sourceCommit)) {
            throw GradleException(
                "canonical-tokens.json sourceCommit must be a 40-character lowercase hex Git SHA (found '$sourceCommit'). " +
                    "Re-export canonical-tokens.json from linkpoint-design/scripts/export-android-tokens.mjs.",
            )
        }
        val declaredContentHash = parsed["contentHash"] as? String
        if (declaredContentHash == null || !contentHashRegex.matches(declaredContentHash)) {
            throw GradleException(
                "canonical-tokens.json contentHash must match 'sha256:<64 hex chars>' (found '$declaredContentHash'). " +
                    "Re-export canonical-tokens.json from linkpoint-design/scripts/export-android-tokens.mjs.",
            )
        }

        if (upstreamDesignRepoDir == null && !verifyUpstreamRemote) {
            return
        }

        val tempRoot = Files.createTempDirectory("linkpoint-upstream-tokens-").toFile()
        try {
            val exportDir = File(tempRoot, "repo").apply { mkdirs() }
            if (upstreamDesignRepoDir != null) {
                if (!upstreamDesignRepoDir.isDirectory) {
                    throw GradleException(
                        "upstream linkpoint-design checkout directory does not exist: ${upstreamDesignRepoDir.path}",
                    )
                }
                val ancestorProcess =
                    ProcessBuilder(
                        "git",
                        "-C",
                        upstreamDesignRepoDir.absolutePath,
                        "merge-base",
                        "--is-ancestor",
                        sourceCommit,
                        "HEAD",
                    ).redirectErrorStream(true)
                        .start()
                val ancestorOut = ancestorProcess.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val ancestorExit = ancestorProcess.waitFor()
                if (ancestorExit != 0) {
                    throw GradleException(
                        "canonical-tokens.json upstream provenance check failed: commit '$sourceCommit' is not " +
                            "reachable from HEAD in '${upstreamDesignRepoDir.path}' (git merge-base --is-ancestor exit " +
                            "$ancestorExit${if (ancestorOut.isNotBlank()) ": ${ancestorOut.trim()}" else ""}). " +
                            "Upstream token edits to Kaleaon/linkpoint-design main first and re-export canonical-tokens.json.",
                    )
                }

                val archiveFile = File(tempRoot, "upstream.tar")
                val archiveProcess =
                    ProcessBuilder(
                        "git",
                        "-C",
                        upstreamDesignRepoDir.absolutePath,
                        "archive",
                        "--format=tar",
                        "-o",
                        archiveFile.absolutePath,
                        sourceCommit,
                    ).redirectErrorStream(true)
                        .start()
                val archiveOut = archiveProcess.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val archiveExit = archiveProcess.waitFor()
                if (archiveExit != 0) {
                    throw GradleException(
                        "Failed to archive upstream linkpoint-design@$sourceCommit from '${upstreamDesignRepoDir.path}' " +
                            "(git archive exit $archiveExit: ${archiveOut.trim()}).",
                    )
                }
                val untarProcess =
                    ProcessBuilder("tar", "-xf", archiveFile.absolutePath, "-C", exportDir.absolutePath)
                        .redirectErrorStream(true)
                        .start()
                val untarOut = untarProcess.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val untarExit = untarProcess.waitFor()
                if (untarExit != 0) {
                    throw GradleException(
                        "Failed to extract upstream linkpoint-design@$sourceCommit archive (tar exit $untarExit: ${untarOut.trim()}).",
                    )
                }
            } else {
                val tarGzFile = File(tempRoot, "upstream.tar.gz")
                val url = "$UPSTREAM_DESIGN_TARBALL_BASE_URL/$sourceCommit"
                val connection = URI(url).toURL().openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                try {
                    val statusCode = connection.responseCode
                    if (statusCode != HttpURLConnection.HTTP_OK) {
                        throw GradleException(
                            "canonical-tokens.json upstream fetch failed with HTTP $statusCode for '$url'. " +
                                "Upstream token edits to Kaleaon/linkpoint-design first and re-export canonical-tokens.json.",
                        )
                    }
                    connection.inputStream.use { input ->
                        tarGzFile.outputStream().use { output -> input.copyTo(output) }
                    }
                } finally {
                    connection.disconnect()
                }
                val untarProcess =
                    ProcessBuilder(
                        "tar",
                        "-xzf",
                        tarGzFile.absolutePath,
                        "--strip-components=1",
                        "-C",
                        exportDir.absolutePath,
                    ).redirectErrorStream(true)
                        .start()
                val untarOut = untarProcess.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val untarExit = untarProcess.waitFor()
                if (untarExit != 0) {
                    throw GradleException(
                        "Failed to extract upstream linkpoint-design@$sourceCommit tarball (tar exit $untarExit: ${untarOut.trim()}).",
                    )
                }
            }

            val exporterScript = File(exportDir, "scripts/export-android-tokens.mjs")
            if (!exporterScript.isFile) {
                throw GradleException(
                    "upstream linkpoint-design@$sourceCommit is missing scripts/export-android-tokens.mjs.",
                )
            }
            val nodeProcess =
                ProcessBuilder(
                    "node",
                    exporterScript.absolutePath,
                    "--source-commit",
                    sourceCommit,
                ).directory(exportDir)
                    .redirectErrorStream(false)
                    .start()
            val stdout = nodeProcess.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val stderr = nodeProcess.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val nodeExit = nodeProcess.waitFor()
            if (nodeExit != 0) {
                throw GradleException(
                    "Failed to run upstream linkpoint-design@$sourceCommit scripts/export-android-tokens.mjs " +
                        "(exit $nodeExit: ${stderr.trim()}).",
                )
            }

            val upstreamParsed =
                try {
                    JsonSlurper().parseText(stdout) as? Map<String, Any?>
                } catch (e: Exception) {
                    throw GradleException(
                        "Failed to parse upstream export-android-tokens.mjs output at commit '$sourceCommit': ${e.message}",
                        e,
                    )
                }
                    ?: throw GradleException("Upstream export-android-tokens.mjs output must be a JSON object.")

            val upstreamContentHash = upstreamParsed["contentHash"] as? String
            val localCanonicalPayloadHash = SkinContractsVerifier.computeContentHash(parsed)
            val upstreamCanonicalPayloadHash = SkinContractsVerifier.computeContentHash(upstreamParsed)

            if (declaredContentHash != upstreamContentHash || localCanonicalPayloadHash != upstreamCanonicalPayloadHash) {
                throw GradleException(
                    "canonical-tokens.json upstream provenance mismatch against linkpoint-design@$sourceCommit:\n" +
                        " - declared contentHash: $declaredContentHash (upstream export: $upstreamContentHash)\n" +
                        " - canonical payload SHA-256: $localCanonicalPayloadHash (upstream export: $upstreamCanonicalPayloadHash)\n" +
                        "Do not hand-edit app/src/main/design-tokens/canonical-tokens.json locally. " +
                        "Upstream the change to Kaleaon/linkpoint-design first, re-export via " +
                        "`node scripts/export-android-tokens.mjs --validate`, and run `./gradlew :app:generateDesignTokens`.",
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}

object IconRegistryCodegen {
    data class ParsedIcon(
        val key: String,
        val semanticRole: String,
        val objectName: String,
        val propertyName: String,
        val materialFamily: String,
        val materialName: String,
        val mirrorInRtl: Boolean,
        val autoMirrored: Boolean,
    )

    private val roleObjectNames =
        mapOf(
            "action" to "Action",
            "avatar" to "Avatar",
            "communication" to "Comms",
            "inventory" to "Inventory",
            "layout" to "Layout",
            "media" to "Media",
            "navigation" to "Nav",
            "status" to "Status",
            "system" to "System",
            "world" to "World",
        )

    private val allowedFamilies = setOf("Filled", "AutoMirrored.Filled")

    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")

    @Suppress("UNCHECKED_CAST")
    fun verifyProvenance(
        iconRegistryFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
    ) {
        if (!iconRegistryFile.isFile) {
            throw GradleException(
                "Missing required icon-registry.v1.json at ${iconRegistryFile.path}. " +
                    "Sync docs/icon-registry.v1.json from linkpoint-design.",
            )
        }
        val parsed =
            try {
                JsonSlurper().parse(iconRegistryFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse icon-registry.v1.json at ${iconRegistryFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("icon-registry.v1.json root must be a JSON object.")

        val errors = mutableListOf<String>()
        val sourceCommit = parsed["sourceCommit"] as? String
        if (sourceCommit == null || !gitShaRegex.matches(sourceCommit)) {
            errors += "sourceCommit must be a 40-character lowercase hex Git SHA (found '$sourceCommit')"
        }

        val declaredHash = parsed["contentHash"] as? String
        val declaredSourceHash = parsed["sourceContentHash"] as? String
        val expectedHash = SkinContractsVerifier.computeContentHash(parsed)

        if (declaredHash == null || !contentHashRegex.matches(declaredHash)) {
            errors += "contentHash must match 'sha256:<64 hex chars>' (found '$declaredHash')"
        } else if (declaredHash != expectedHash) {
            errors +=
                "contentHash mismatch: declared '$declaredHash' does not match computed '$expectedHash'. " +
                "Do not hand-edit icon-registry.v1.json without updating linkpoint-design/docs/icon-registry.v1.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/icon-registry.v1.json first and re-sync sourceCommit, contentHash, and sourceContentHash."
        }

        if (
            (upstreamDesignRepoDir != null || verifyUpstreamRemote) &&
            sourceCommit != null &&
            gitShaRegex.matches(sourceCommit) &&
            declaredSourceHash != null &&
            contentHashRegex.matches(declaredSourceHash)
        ) {
            val upstreamParsed =
                SkinContractsVerifier.loadUpstreamDesignJson(
                    repoRelativePath = "docs/icon-registry.v1.json",
                    sourceCommit = sourceCommit,
                    upstreamDesignRepoDir = upstreamDesignRepoDir,
                    verifyUpstreamRemote = verifyUpstreamRemote,
                    errors = errors,
                )
            if (upstreamParsed != null) {
                val upstreamHash = SkinContractsVerifier.computeContentHash(upstreamParsed)
                if (declaredSourceHash != upstreamHash) {
                    errors +=
                        "upstream provenance mismatch: sourceContentHash '$declaredSourceHash' does not match " +
                        "canonical SHA-256 '$upstreamHash' of linkpoint-design@$sourceCommit docs/icon-registry.v1.json. " +
                        "Update linkpoint-design/docs/icon-registry.v1.json first and re-sync Android."
                }
            }
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "icon-registry.v1.json provenance verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/icon-registry.v1.json from linkpoint-design and re-run `./gradlew :app:verifyDesignTokensParity`.",
            )
        }
    }

    private fun toPascalCase(slug: String): String = slug
        .split('_')
        .filter { it.isNotEmpty() }
        .joinToString("") { part ->
            part.replaceFirstChar { ch -> ch.uppercaseChar() }
        }

    @Suppress("UNCHECKED_CAST")
    fun validateAndParse(iconRegistryFile: File): List<ParsedIcon> {
        if (!iconRegistryFile.isFile) {
            throw GradleException(
                "Missing icon registry snapshot '${iconRegistryFile.path}'.",
            )
        }
        val parsed =
            JsonSlurper().parse(iconRegistryFile) as? Map<String, Any?>
                ?: throw GradleException(
                    "Invalid JSON root in '${iconRegistryFile.path}' (expected object).",
                )
        val rawSchemaVersion = parsed["schemaVersion"]
        val schemaVersion =
            when (rawSchemaVersion) {
                is Int -> rawSchemaVersion
                is Long -> rawSchemaVersion.toInt()
                else -> null
            }
        if (schemaVersion != 1) {
            throw GradleException(
                "Unsupported icon-registry.v1.json schemaVersion '$rawSchemaVersion' (expected 1).",
            )
        }
        val rawIcons =
            parsed["icons"] as? List<Map<String, Any?>>
                ?: throw GradleException(
                    "Missing or invalid 'icons' array in icon-registry.v1.json.",
                )
        if (rawIcons.isEmpty()) {
            throw GradleException("icon-registry.v1.json 'icons' array must not be empty.")
        }

        val errors = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()
        val seenProperties = mutableMapOf<Pair<String, String>, String>()
        val result = mutableListOf<ParsedIcon>()

        for ((index, entry) in rawIcons.withIndex()) {
            val key = (entry["key"] as? String)?.trim().orEmpty()
            if (key.isEmpty() || '.' !in key) {
                errors += "icons[$index]: missing or malformed 'key' ('$key')"
                continue
            }
            if (!seenKeys.add(key)) {
                errors += "icons[$index]: duplicate icon key '$key'"
                continue
            }
            val role = (entry["semanticRole"] as? String)?.trim().orEmpty()
            val objectName = roleObjectNames[role]
            if (objectName == null) {
                errors += "icons[$index] ('$key'): unknown semanticRole '$role' (allowed: ${roleObjectNames.keys.sorted()})"
                continue
            }
            val slug = key.substringAfter('.')
            val propertyName = toPascalCase(slug)
            if (propertyName.isEmpty() || !propertyName[0].isLetter()) {
                errors += "icons[$index] ('$key'): derived Kotlin property name '$propertyName' is invalid"
                continue
            }
            val priorKey = seenProperties.put(objectName to propertyName, key)
            if (priorKey != null) {
                errors += "icons[$index] ('$key'): collides with '$priorKey' at LinkpointIcons.$objectName.$propertyName"
                continue
            }

            val strokeGuidance = entry["strokeGuidance"] as? Map<String, Any?>
            val mirrorInRtl = strokeGuidance?.get("mirrorInRtl") as? Boolean
            if (mirrorInRtl == null) {
                errors += "icons[$index] ('$key'): missing boolean strokeGuidance.mirrorInRtl"
                continue
            }

            val androidMaterial = entry["androidMaterial"] as? Map<String, Any?>
            val materialFamily = (androidMaterial?.get("family") as? String)?.trim().orEmpty()
            val materialName = (androidMaterial?.get("name") as? String)?.trim().orEmpty()
            val autoMirrored = androidMaterial?.get("autoMirrored") as? Boolean
            if (materialFamily !in allowedFamilies) {
                errors += "icons[$index] ('$key'): unsupported androidMaterial.family '$materialFamily' (allowed: $allowedFamilies)"
                continue
            }
            if (materialName.isEmpty() || !materialName[0].isLetter()) {
                errors += "icons[$index] ('$key'): missing or invalid androidMaterial.name '$materialName'"
                continue
            }
            if (autoMirrored == null) {
                errors += "icons[$index] ('$key'): missing boolean androidMaterial.autoMirrored"
                continue
            }
            if (mirrorInRtl && (!autoMirrored || materialFamily != "AutoMirrored.Filled")) {
                errors +=
                    "icons[$index] ('$key'): strokeGuidance.mirrorInRtl=true requires " +
                    "androidMaterial.family='AutoMirrored.Filled' and autoMirrored=true " +
                    "(got family='$materialFamily', autoMirrored=$autoMirrored, name='$materialName')"
                continue
            }
            if (!mirrorInRtl && (autoMirrored || materialFamily == "AutoMirrored.Filled")) {
                errors +=
                    "icons[$index] ('$key'): strokeGuidance.mirrorInRtl=false conflicts with " +
                    "androidMaterial.family='$materialFamily', autoMirrored=$autoMirrored"
                continue
            }

            result +=
                ParsedIcon(
                    key = key,
                    semanticRole = role,
                    objectName = objectName,
                    propertyName = propertyName,
                    materialFamily = materialFamily,
                    materialName = materialName,
                    mirrorInRtl = mirrorInRtl,
                    autoMirrored = autoMirrored,
                )
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "icon-registry.v1.json validation failed:\n" + errors.joinToString("\n") { " - $it" },
            )
        }
        return result
    }

    fun render(iconRegistryFile: File): String {
        val icons = validateAndParse(iconRegistryFile)
        val imports = sortedSetOf<String>()
        imports += "androidx.compose.material.icons.Icons"
        imports += "androidx.compose.ui.graphics.vector.ImageVector"
        for (icon in icons) {
            val importPkg =
                if (icon.materialFamily == "AutoMirrored.Filled") {
                    "androidx.compose.material.icons.automirrored.filled"
                } else {
                    "androidx.compose.material.icons.filled"
                }
            imports += "$importPkg.${icon.materialName}"
        }

        val grouped =
            icons
                .groupBy { it.objectName }
                .toSortedMap()

        return buildString {
            appendLine(
                "// AUTO-GENERATED by :app:generateDesignTokens from " +
                    "app/src/main/design-tokens/icon-registry.v1.json.",
            )
            appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
            appendLine("package app.linkpoint.viewer.theme")
            appendLine()
            for (imp in imports) {
                appendLine("import $imp")
            }
            appendLine()
            appendLine(
                "/** Immutable canonical icon registry generated from linkpoint-design icon-registry.v1.json. */",
            )
            appendLine("object LinkpointIcons {")
            appendLine("    const val ICON_COUNT: Int = ${icons.size}")
            appendLine()
            val groupEntries = grouped.entries.toList()
            for ((groupIndex, entry) in groupEntries.withIndex()) {
                val (objectName, groupIcons) = entry
                appendLine("    object $objectName {")
                for (icon in groupIcons.sortedBy { it.propertyName }) {
                    appendLine("        val ${icon.propertyName}: ImageVector")
                    appendLine("            get() = Icons.${icon.materialFamily}.${icon.materialName}")
                }
                appendLine("    }")
                if (groupIndex < groupEntries.lastIndex) {
                    appendLine()
                }
            }
            appendLine("}")
        }
    }
}

@DisableCachingByDefault(
    because = "Writes generated Kotlin design token sources directly into checked-in source paths.",
)
abstract class GenerateDesignTokensTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val snapshotFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconRegistryFile: RegularFileProperty

    @get:OutputFile
    abstract val layoutPacksOutputFile: RegularFileProperty

    @get:OutputFile
    abstract val palettesOutputFile: RegularFileProperty

    @get:OutputDirectory
    abstract val paletteShardsOutputDir: DirectoryProperty

    @get:OutputFile
    abstract val iconsOutputFile: RegularFileProperty

    @get:OutputFile
    abstract val wearTokensOutputFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val rendered =
            DesignTokenCodegen.render(snapshotFile.get().asFile) { warning ->
                logger.warn(warning)
            }
        val layoutOut = layoutPacksOutputFile.get().asFile
        val _ = layoutOut.parentFile?.mkdirs()
        layoutOut.writeText(rendered.getValue("GeneratedCanonicalLayoutPacks.kt"), Charsets.UTF_8)
        val palettesOut = palettesOutputFile.get().asFile
        val _ = palettesOut.parentFile?.mkdirs()
        palettesOut.writeText(rendered.getValue("GeneratedCanonicalPalettes.kt"), Charsets.UTF_8)
        val shardsDir = paletteShardsOutputDir.get().asFile
        val _ = shardsDir.mkdirs()
        val expectedShardNames =
            rendered.keys
                .filter { it.startsWith(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX) }
                .map { it.removePrefix(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX) }
                .toSet()
        for (existing in shardsDir.listFiles().orEmpty()) {
            if (existing.isFile && existing.name.endsWith(".kt") && existing.name !in expectedShardNames) {
                check(existing.delete()) { "Failed to delete stale palette shard file: ${existing.path}" }
            }
        }
        for ((relPath, content) in rendered) {
            if (!relPath.startsWith(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX)) continue
            val shardName = relPath.removePrefix(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX)
            File(shardsDir, shardName).writeText(content, Charsets.UTF_8)
        }
        val iconsOut = iconsOutputFile.get().asFile
        val _ = iconsOut.parentFile?.mkdirs()
        iconsOut.writeText(IconRegistryCodegen.render(iconRegistryFile.get().asFile), Charsets.UTF_8)
        val wearTokensOut = wearTokensOutputFile.get().asFile
        val _ = wearTokensOut.parentFile?.mkdirs()
        wearTokensOut.writeText(rendered.getValue("GeneratedWearDesignTokens.kt"), Charsets.UTF_8)
    }
}

@CacheableTask
abstract class VerifyDesignTokensParityTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val snapshotFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val skinContractsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconRegistryFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val screenCatalogFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val navigationTaxonomyFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val layoutPacksFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val palettesFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val paletteShardsDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val wearTokensFile: RegularFileProperty

    @get:Input
    @get:Optional
    abstract val upstreamDesignRepoDir: Property<String>

    @get:Input
    @get:Optional
    abstract val verifyUpstreamRemote: Property<Boolean>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val canonicalSnapshot = snapshotFile.get().asFile
        val expected =
            DesignTokenCodegen.render(canonicalSnapshot) { warning ->
                logger.warn(warning)
            }
        val expectedIcons = IconRegistryCodegen.render(iconRegistryFile.get().asFile)
        val shardsDir = paletteShardsDir.get().asFile
        val expectedShardEntries =
            expected.entries
                .filter { it.key.startsWith(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX) }
                .sortedBy { it.key }
        val pairs =
            buildList {
                add(
                    Triple(
                        "GeneratedCanonicalLayoutPacks.kt",
                        layoutPacksFile.get().asFile,
                        expected.getValue("GeneratedCanonicalLayoutPacks.kt"),
                    ),
                )
                add(
                    Triple(
                        "GeneratedCanonicalPalettes.kt",
                        palettesFile.get().asFile,
                        expected.getValue("GeneratedCanonicalPalettes.kt"),
                    ),
                )
                for ((relPath, expectedContent) in expectedShardEntries) {
                    val shardName = relPath.removePrefix(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX)
                    add(Triple(relPath, File(shardsDir, shardName), expectedContent))
                }
                add(
                    Triple(
                        "LinkpointIcons.kt",
                        iconsFile.get().asFile,
                        expectedIcons,
                    ),
                )
                add(
                    Triple(
                        "GeneratedWearDesignTokens.kt",
                        wearTokensFile.get().asFile,
                        expected.getValue("GeneratedWearDesignTokens.kt"),
                    ),
                )
            }
        val drifted = mutableListOf<String>()
        for ((fileName, actualFile, expectedContent) in pairs) {
            if (!actualFile.isFile) {
                drifted += "$fileName (missing)"
            } else if (actualFile.readText(Charsets.UTF_8) != expectedContent) {
                drifted += "$fileName (content differs from design-tokens snapshot)"
            }
        }
        val expectedShardNames =
            expectedShardEntries
                .map { it.key.removePrefix(DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX) }
                .toSet()
        for (existing in shardsDir.listFiles().orEmpty().sortedBy { it.name }) {
            if (existing.isFile && existing.name.endsWith(".kt") && existing.name !in expectedShardNames) {
                drifted += "${DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX}${existing.name} (stale unexpected palette shard)"
            }
        }
        if (drifted.isNotEmpty()) {
            throw GradleException(
                "Generated design token Kotlin catalogs are out of sync with app/src/main/design-tokens/:\n" +
                    drifted.joinToString("\n") { " - $it" } +
                    "\nRun `./gradlew :app:generateDesignTokens` and commit the updated files.",
            )
        }
        val upstreamDir =
            upstreamDesignRepoDir.orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(::File)
        val verifyRemote = verifyUpstreamRemote.getOrElse(false)
        DesignTokenCodegen.verifyCanonicalTokensProvenance(
            canonicalTokensFile = canonicalSnapshot,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        SkinContractsVerifier.verify(
            skinContractsFile = skinContractsFile.get().asFile,
            canonicalTokensFile = canonicalSnapshot,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        IconRegistryCodegen.verifyProvenance(
            iconRegistryFile = iconRegistryFile.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        ScreenCatalogVerifier.verify(
            screenCatalogFile = screenCatalogFile.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        NavigationTaxonomyVerifier.verify(
            navigationTaxonomyFile = navigationTaxonomyFile.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        val outFile = reportFile.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.writeText("OK\n", Charsets.UTF_8)
    }
}

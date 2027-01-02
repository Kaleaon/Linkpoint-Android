package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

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
    private val validDesktopHeaderStyles =
        setOf(
            "STANDARD",
            "GEOMETRIC_STEPPED",
            "RULE",
            "GLASS",
            "TERMINAL_BAR",
            "LCARS_ELBOW",
            "FLAT",
            "EDITORIAL",
            "STARGATE_TACTICAL",
        )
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
        val offsetXNum =
            requireNotNull(shadow["offsetXDp"] as? Number) {
                "Missing number '$ownerLabel.$fieldName.offsetXDp' in canonical-tokens.json"
            }
        val offsetYNum =
            requireNotNull(shadow["offsetYDp"] as? Number) {
                "Missing number '$ownerLabel.$fieldName.offsetYDp' in canonical-tokens.json"
            }
        val blurRadiusNum =
            requireNotNull(shadow["blurRadiusDp"] as? Number) {
                "Missing number '$ownerLabel.$fieldName.blurRadiusDp' in canonical-tokens.json"
            }
        val colorHex =
            requireNotNull(shadow["color"] as? String) {
                "Missing string '$ownerLabel.$fieldName.color' in canonical-tokens.json"
            }
        val colorLong = hexAlphaToKotlinLong(colorHex)
        if (!enabled && offsetXNum.toDouble() == 0.0 && offsetYNum.toDouble() == 0.0 &&
            blurRadiusNum.toDouble() == 0.0 && colorLong == "0x00000000"
        ) {
            appendLine("$indent$fieldName = DesktopShadowSpec.NONE,")
            return
        }
        val offsetX = formatDp(offsetXNum)
        val offsetY = formatDp(offsetYNum)
        val blurRadius = formatDp(blurRadiusNum)
        appendLine("$indent$fieldName = DesktopShadowSpec(")
        appendLine("$indent    enabled = $enabled,")
        appendLine("$indent    offsetX = $offsetX,")
        appendLine("$indent    offsetY = $offsetY,")
        appendLine("$indent    blurRadius = $blurRadius,")
        appendLine("$indent    color = Color($colorLong),")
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
        require(schemaVersion == 7) {
            "Unsupported canonical-tokens.json schemaVersion '$rawSchemaVersion' (expected 7). " +
                "Re-export canonical-tokens.json using linkpoint-design/scripts/export-android-tokens.mjs " +
                "(schema v7)."
        }
        val defaultDesktopAdaptation =
            requireNotNull(parsed["desktopAdaptation"] as? Map<String, Any?>) {
                "Missing required top-level 'desktopAdaptation' block in canonical-tokens.json (schema v7)."
            }
        val motionContracts =
            requireNotNull(parsed["motionContracts"] as? Map<String, Any?>) {
                "Missing required top-level 'motionContracts' block in canonical-tokens.json (schema v7)."
            }
        val layouts = parsed["layouts"] as List<Map<String, Any?>>
        val palettes = parsed["palettes"] as List<Map<String, Any?>>
        val layoutAliases = parsed["layoutAliases"] as Map<String, String>
        val paletteAliases = parsed["paletteAliases"] as Map<String, String>
        val densityTokens = parsed["densityTokens"] as? Map<String, Any?>
        val tactileBevel = parsed["tactileBevel"] as? Map<String, Any?>
        if (schemaVersion == 7) {
            requireNotNull(densityTokens) {
                "Missing required top-level 'densityTokens' block in canonical-tokens.json (schema v7)."
            }
            requireNotNull(tactileBevel) {
                "Missing required top-level 'tactileBevel' block in canonical-tokens.json (schema v7)."
            }
        }

        val paletteFiles = renderPalettesByFamily(palettes, paletteAliases)
        return buildMap {
            put(
                "GeneratedCanonicalLayoutPacks.kt",
                renderLayoutPacks(layouts, layoutAliases, defaultDesktopAdaptation, onWarning),
            )
            put(
                "GeneratedCanonicalMotionTokens.kt",
                renderMotionTokens(motionContracts),
            )
            putAll(paletteFiles)
            put("GeneratedWearDesignTokens.kt", renderWearTokens(palettes, paletteAliases))
            if (densityTokens != null && tactileBevel != null) {
                put(
                    "GeneratedCanonicalDensityAndBevelTokens.kt",
                    renderDensityAndBevelTokens(densityTokens, tactileBevel),
                )
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderDensityAndBevelTokens(
        densityTokens: Map<String, Any?>,
        tactileBevel: Map<String, Any?>,
    ): String = buildString {
        val minTouchTarget = formatDp(densityTokens["minTouchTarget"] as Number)
        val compactGapClamp = densityTokens["compactGapClamp"] as Map<String, Any?>
        val compactGapMin = formatDp(compactGapClamp["min"] as Number)
        val compactGapMax = formatDp(compactGapClamp["max"] as Number)
        val tiers = densityTokens["tiers"] as Map<String, Map<String, Any?>>
        val layoutOverrides = densityTokens["layoutOverrides"] as Map<String, Map<String, Any?>>
        val swiss = layoutOverrides.getValue("SWISS_GRID")
        val frutiger = layoutOverrides.getValue("FRUTIGER_AERO")
        val terminal = layoutOverrides.getValue("BOTTOM_TERMINAL")

        val raised = tactileBevel["raised"] as Map<String, Map<String, Any?>>
        val sunken = tactileBevel["sunken"] as Map<String, Map<String, Any?>>
        val raisedLight = raised.getValue("light")
        val raisedDark = raised.getValue("dark")
        val sunkenLight = sunken.getValue("light")
        val sunkenDark = sunken.getValue("dark")

        appendLine(
            "// AUTO-GENERATED by :app:generateDesignTokens from " +
                "app/src/main/design-tokens/canonical-tokens.json.",
        )
        appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
        appendLine("package app.linkpoint.viewer.theme")
        appendLine()
        appendLine("import androidx.compose.ui.unit.Dp")
        appendLine("import androidx.compose.ui.unit.dp")
        appendLine()
        appendLine("/**")
        appendLine(" * Immutable canonical density and tactile bevel token tables generated from")
        appendLine(" * `linkpoint-design` canonical token schema v7.")
        appendLine(" */")
        appendLine("object GeneratedCanonicalDensityAndBevelTokens {")
        appendLine("    val MIN_TOUCH_TARGET: Dp = $minTouchTarget")
        appendLine("    val COMPACT_GAP_MIN: Dp = $compactGapMin")
        appendLine("    val COMPACT_GAP_MAX: Dp = $compactGapMax")
        appendLine()

        for (tierName in listOf("COMPACT", "STANDARD", "COMFORTABLE")) {
            val tier = tiers.getValue(tierName)
            appendLine("    val $tierName: ResolvedDensityTokens = ResolvedDensityTokens(")
            appendLine("        densityProfile = DensityProfile.$tierName,")
            appendLine("        controlHorizontalPadding = ${formatDp(tier["controlHorizontalPadding"] as Number)},")
            appendLine("        controlVerticalPadding = ${formatDp(tier["controlVerticalPadding"] as Number)},")
            appendLine("        textButtonHorizontalPadding = ${formatDp(tier["textButtonHorizontalPadding"] as Number)},")
            appendLine("        menuItemHorizontalPadding = ${formatDp(tier["menuItemHorizontalPadding"] as Number)},")
            appendLine("        menuItemVerticalPadding = ${formatDp(tier["menuItemVerticalPadding"] as Number)},")
            appendLine("        rowVerticalPadding = ${formatDp(tier["rowVerticalPadding"] as Number)},")
            appendLine("        microSpacing = ${formatDp(tier["microSpacing"] as Number)},")
            appendLine("        compactSpacing = ${formatDp(tier["compactSpacing"] as Number)},")
            appendLine("        listSpacing = ${formatDp(tier["listSpacing"] as Number)},")
            appendLine("        screenPadding = ${formatDp(tier["screenPadding"] as Number)},")
            appendLine("        cardPadding = ${formatDp(tier["cardPadding"] as Number)},")
            appendLine("        sectionSpacing = ${formatDp(tier["sectionSpacing"] as Number)},")
            appendLine("        minTouchTarget = ${formatDp(tier["minTouchTarget"] as Number)},")
            appendLine("        hudChipHorizontalPadding = ${formatDp(tier["hudChipHorizontalPadding"] as Number)},")
            appendLine("        hudChipIconGap = ${formatDp(tier["hudChipIconGap"] as Number)},")
            appendLine("    )")
            appendLine()
        }

        appendLine("    fun densityTokensFor(profile: DensityProfile): ResolvedDensityTokens = when (profile) {")
        appendLine("        DensityProfile.COMPACT -> COMPACT")
        appendLine("        DensityProfile.STANDARD -> STANDARD")
        appendLine("        DensityProfile.COMFORTABLE -> COMFORTABLE")
        appendLine("    }")
        appendLine()
        appendLine("    object SwissGridOverride {")
        appendLine("        val rowVerticalPadding: Dp = ${formatDp(swiss["rowVerticalPadding"] as Number)}")
        appendLine("        val microSpacing: Dp = ${formatDp(swiss["microSpacing"] as Number)}")
        appendLine("        val compactSpacing: Dp = ${formatDp(swiss["compactSpacing"] as Number)}")
        appendLine("        val listSpacing: Dp = ${formatDp(swiss["listSpacing"] as Number)}")
        appendLine("        val screenPadding: Dp = ${formatDp(swiss["screenPadding"] as Number)}")
        appendLine("        val cardPadding: Dp = ${formatDp(swiss["cardPadding"] as Number)}")
        appendLine("        val sectionSpacing: Dp = ${formatDp(swiss["sectionSpacing"] as Number)}")
        appendLine("    }")
        appendLine()
        appendLine("    object FrutigerAeroOverride {")
        appendLine("        val microSpacing: Dp = ${formatDp(frutiger["microSpacing"] as Number)}")
        appendLine("        val compactSpacing: Dp = ${formatDp(frutiger["compactSpacing"] as Number)}")
        appendLine(
            "        const val INHERIT_LIST_SPACING_FROM_GAP: Boolean = " +
                "${frutiger["inheritListSpacingFromGap"] as Boolean}",
        )
        appendLine(
            "        const val INHERIT_SCREEN_AND_CARD_PADDING_FROM_SPACING_UNIT: Boolean = " +
                "${frutiger["inheritScreenAndCardPaddingFromSpacingUnit"] as Boolean}",
        )
        appendLine("    }")
        appendLine()
        appendLine("    object BottomTerminalOverride {")
        appendLine("        val microSpacing: Dp = ${formatDp(terminal["microSpacing"] as Number)}")
        appendLine("        val compactSpacing: Dp = ${formatDp(terminal["compactSpacing"] as Number)}")
        appendLine(
            "        const val INHERIT_LIST_SPACING_FROM_GAP: Boolean = " +
                "${terminal["inheritListSpacingFromGap"] as Boolean}",
        )
        appendLine("    }")
        appendLine()
        appendLine("    object TactileBevel {")
        appendLine("        const val DISABLED_ALPHA_SCALE: Float = ${formatFloat(tactileBevel["disabledAlphaScale"] as Number)}")
        appendLine("        const val HIGH_CONTRAST_ALPHA_SCALE: Float = ${formatFloat(tactileBevel["highContrastAlphaScale"] as Number)}")
        appendLine("        val NORMAL_RIM_WIDTH: Dp = ${formatDp(tactileBevel["normalRimWidth"] as Number)}")
        appendLine("        val HIGH_CONTRAST_RIM_WIDTH_FLOOR: Dp = ${formatDp(tactileBevel["highContrastRimWidthFloor"] as Number)}")
        appendLine()
        appendLine("        const val RAISED_LIGHT_TOP_SHEEN: Float = ${formatFloat(raisedLight["topSheen"] as Number)}")
        appendLine("        const val RAISED_LIGHT_BOTTOM_SHEEN: Float = ${formatFloat(raisedLight["bottomSheen"] as Number)}")
        appendLine("        const val RAISED_LIGHT_TOP_ARC: Float = ${formatFloat(raisedLight["topArc"] as Number)}")
        appendLine("        const val RAISED_LIGHT_BOTTOM_ARC: Float = ${formatFloat(raisedLight["bottomArc"] as Number)}")
        appendLine()
        appendLine("        const val RAISED_DARK_TOP_SHEEN: Float = ${formatFloat(raisedDark["topSheen"] as Number)}")
        appendLine("        const val RAISED_DARK_BOTTOM_SHEEN: Float = ${formatFloat(raisedDark["bottomSheen"] as Number)}")
        appendLine("        const val RAISED_DARK_TOP_ARC: Float = ${formatFloat(raisedDark["topArc"] as Number)}")
        appendLine("        const val RAISED_DARK_BOTTOM_ARC: Float = ${formatFloat(raisedDark["bottomArc"] as Number)}")
        appendLine()
        appendLine("        const val SUNKEN_LIGHT_TOP_SHEEN: Float = ${formatFloat(sunkenLight["topSheen"] as Number)}")
        appendLine("        const val SUNKEN_LIGHT_BOTTOM_SHEEN: Float = ${formatFloat(sunkenLight["bottomSheen"] as Number)}")
        appendLine("        const val SUNKEN_LIGHT_TOP_ARC: Float = ${formatFloat(sunkenLight["topArc"] as Number)}")
        appendLine("        const val SUNKEN_LIGHT_BOTTOM_ARC: Float = ${formatFloat(sunkenLight["bottomArc"] as Number)}")
        appendLine()
        appendLine("        const val SUNKEN_DARK_TOP_SHEEN: Float = ${formatFloat(sunkenDark["topSheen"] as Number)}")
        appendLine("        const val SUNKEN_DARK_BOTTOM_SHEEN: Float = ${formatFloat(sunkenDark["bottomSheen"] as Number)}")
        appendLine("        const val SUNKEN_DARK_TOP_ARC: Float = ${formatFloat(sunkenDark["topArc"] as Number)}")
        appendLine("        const val SUNKEN_DARK_BOTTOM_ARC: Float = ${formatFloat(sunkenDark["bottomArc"] as Number)}")
        appendLine("    }")
        appendLine("}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderMotionTokens(motionContracts: Map<String, Any?>): String = buildString {
        val contractId = escapeKotlinString(motionContracts["id"] as String)
        val contractSchemaVersion = (motionContracts["schemaVersion"] as Number).toInt()
        val profiles =
            requireNotNull(motionContracts["profiles"] as? Map<String, Any?>) {
                "Missing 'profiles' in motionContracts."
            }
        val reducedMotionPolicy =
            requireNotNull(motionContracts["reducedMotionPolicy"] as? Map<String, Any?>) {
                "Missing 'reducedMotionPolicy' in motionContracts."
            }

        fun reqProfile(name: String): Map<String, Any?> = requireNotNull(profiles[name] as? Map<String, Any?>) {
            "Missing motion profile '$name' in motionContracts.profiles."
        }

        fun appendCurveConsts(
            prefix: String,
            tuple: List<Any?>,
        ) {
            require(tuple.size == 4) { "Expected 4-number cubic-bezier tuple for $prefix, got ${tuple.size}" }
            val labels = listOf("A", "B", "C", "D")
            for (i in 0..3) {
                appendLine("    const val ${prefix}_${labels[i]}: Float = ${formatFloat(tuple[i] as Number)}")
            }
        }

        appendLine(
            "// AUTO-GENERATED by :app:generateDesignTokens from " +
                "app/src/main/design-tokens/canonical-tokens.json.",
        )
        appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
        appendLine("package app.linkpoint.viewer.theme")
        appendLine()
        appendLine(
            "/** Immutable canonical motion tokens generated from linkpoint-design docs/motion-contracts.v1.json. */",
        )
        appendLine("object CanonicalMotionTokens {")
        appendLine("    const val CONTRACT_ID: String = \"$contractId\"")
        appendLine("    const val SCHEMA_VERSION: Int = $contractSchemaVersion")
        appendLine()

        for (profileName in listOf("STANDARD", "EXPRESSIVE", "REDUCED")) {
            val profile = reqProfile(profileName)
            val curves = profile["curves"] as Map<String, Any?>
            val spring = profile["spring"] as Map<String, Any?>
            appendLine("    const val ${profileName}_SETTLE_DURATION_MS: Int = ${(profile["settleMs"] as Number).toInt()}")
            appendLine("    const val ${profileName}_PRESS_DURATION_MS: Int = ${(profile["pressMs"] as Number).toInt()}")
            appendLine("    const val ${profileName}_REFLOW_DURATION_MS: Int = ${(profile["reflowMs"] as Number).toInt()}")
            appendLine(
                "    const val ${profileName}_TOGGLE_SLIDE_DURATION_MS: Int = " +
                    "${(profile["toggleSlideMs"] as Number).toInt()}",
            )
            appendLine("    const val ${profileName}_OVERLAY_DURATION_MS: Int = ${(profile["overlayMs"] as Number).toInt()}")
            appendCurveConsts("${profileName}_SETTLE_CURVE", curves["settle"] as List<Any?>)
            appendCurveConsts("${profileName}_PRESS_CURVE", curves["press"] as List<Any?>)
            appendCurveConsts("${profileName}_REFLOW_CURVE", curves["reflow"] as List<Any?>)
            appendCurveConsts("${profileName}_TOGGLE_SLIDE_CURVE", curves["toggleSlide"] as List<Any?>)
            appendCurveConsts("${profileName}_OVERLAY_CURVE", curves["overlay"] as List<Any?>)
            appendLine("    const val ${profileName}_SPRING_ENABLED: Boolean = ${spring["enabled"] as Boolean}")
            appendLine(
                "    const val ${profileName}_SPRING_DAMPING_RATIO: Float = " +
                    formatFloat(spring["dampingRatio"] as Number),
            )
            appendLine(
                "    const val ${profileName}_SPRING_STIFFNESS: Float = " +
                    formatFloat(spring["stiffness"] as Number),
            )
            appendLine()
        }

        for (ruleKey in listOf("imperative", "spatial", "infinite")) {
            val rule = reducedMotionPolicy[ruleKey] as Map<String, Any?>
            val upper = ruleKey.uppercase()
            appendLine("    const val REDUCED_POLICY_${upper}_MODE: String = \"${escapeKotlinString(rule["mode"] as String)}\"")
            appendLine(
                "    const val REDUCED_POLICY_${upper}_DURATION_MS: Int = " +
                    "${(rule["durationMs"] as Number).toInt()}",
            )
        }
        val overlayRule = reducedMotionPolicy["overlay"] as Map<String, Any?>
        appendLine(
            "    const val REDUCED_POLICY_OVERLAY_MODE: String = " +
                "\"${escapeKotlinString(overlayRule["mode"] as String)}\"",
        )
        appendLine(
            "    const val REDUCED_POLICY_OVERLAY_DURATION_MS: Int = " +
                "${(overlayRule["durationMs"] as Number).toInt()}",
        )
        appendCurveConsts("REDUCED_POLICY_OVERLAY_CURVE", overlayRule["curve"] as List<Any?>)
        appendLine("}")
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
        appendLine(" * Per-palette OLED surface elevation bounds from `wearableAdaptation.surfaceElevationBounds`.")
        appendLine(" */")
        appendLine("data class WearSurfaceElevationBounds(")
        appendLine("    val minLuminance: Double,")
        appendLine("    val maxLuminance: Double,")
        appendLine("    val maxSurfaceHex: String,")
        appendLine("    val maxSurfaceArgb: Int,")
        appendLine("    val maxElevationDp: Int,")
        appendLine(")")
        appendLine()
        appendLine("/**")
        appendLine(" * Per-palette Always-On Display ambient burn-in budget from `wearableAdaptation.ambientAod`.")
        appendLine(" */")
        appendLine("data class WearAmbientAodTokens(")
        appendLine("    val lowBitColorBudget: Int,")
        appendLine("    val maxOnPixelRatio: Double,")
        appendLine("    val maxLuminance: Double,")
        appendLine("    val textArgb: Int,")
        appendLine("    val accentArgb: Int,")
        appendLine("    val minTextContrastRatio: Double,")
        appendLine(")")
        appendLine()
        appendLine("/**")
        appendLine(" * Compact OLED-safe canonical palette and spacing token catalog for `:wear`.")
        appendLine(" *")
        appendLine(" * Generated from `app/src/main/design-tokens/canonical-tokens.json` so `:wear`")
        appendLine(" * stays completely decoupled from `:app` and `:viewer-theme`.")
        appendLine(" */")
        appendLine("data class WearCanonicalPalette(")
        appendLine("    val key: String,")
        appendLine("    val backgroundArgb: Int,")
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
        appendLine("    val surfaceElevationBounds: WearSurfaceElevationBounds,")
        appendLine("    val ambientAod: WearAmbientAodTokens,")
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
        appendLine("    const val TILE_RULE_RAIL_CORNER_RADIUS_DP: Float = 4f")
        appendLine("    const val RULE_RAIL_HAIRLINE_DP: Float = 1f")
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
            val wearableAdaptation = palette["wearableAdaptation"] as? Map<String, Any?> ?: emptyMap()
            val derivedDark = wearableAdaptation["derivedDarkTokens"] as? Map<String, String> ?: emptyMap()
            val elevationBounds = wearableAdaptation["surfaceElevationBounds"] as? Map<String, Any?> ?: emptyMap()
            val ambientAod = wearableAdaptation["ambientAod"] as? Map<String, Any?> ?: emptyMap()

            fun reqColor(token: String): String {
                val hex =
                    requireNotNull(colors[token]) {
                        "Missing color token '$token' in palette '$androidKey'"
                    }
                return hexToKotlinArgbInt(hex)
            }

            fun reqDerivedOrColor(derivedKey: String, colorFallbackKey: String): String {
                val hex = derivedDark[derivedKey]
                    ?: requireNotNull(colors[colorFallbackKey]) {
                        "Missing color token '$colorFallbackKey' in palette '$androidKey'"
                    }
                return hexToKotlinArgbInt(hex)
            }

            val backgroundHex = derivedDark["background"]
                ?: (wearableAdaptation["oledCanvas"] as? String)
                ?: "#000000"
            val surfaceHex = derivedDark["surface"] ?: requireNotNull(colors["surf"]) {
                "Missing color token 'surf' in palette '$androidKey'"
            }
            val minLuminance = (elevationBounds["minLuminance"] as? Number)?.toDouble() ?: 0.0
            val maxLuminance = (elevationBounds["maxLuminance"] as? Number)?.toDouble() ?: 0.06
            val maxSurfaceHex = (elevationBounds["maxSurfaceHex"] as? String) ?: surfaceHex
            val maxElevationDp = (elevationBounds["maxElevationDp"] as? Number)?.toInt() ?: 4

            val lowBitColorBudget = (ambientAod["lowBitColorBudget"] as? Number)?.toInt() ?: 4
            val maxOnPixelRatio = (ambientAod["maxOnPixelRatio"] as? Number)?.toDouble() ?: 0.15
            val ambientMaxLuminance = (ambientAod["maxLuminance"] as? Number)?.toDouble() ?: 0.45
            val ambientTextHex = (ambientAod["textHex"] as? String)
                ?: derivedDark["onSurface"]
                ?: requireNotNull(colors["ink"]) { "Missing color token 'ink' in palette '$androidKey'" }
            val ambientAccentHex = (ambientAod["accentHex"] as? String)
                ?: derivedDark["primary"]
                ?: requireNotNull(colors["pri"]) { "Missing color token 'pri' in palette '$androidKey'" }
            val minTextContrastRatio = (ambientAod["minTextContrastRatio"] as? Number)?.toDouble() ?: 4.5

            appendLine("        \"$androidKey\" to WearCanonicalPalette(")
            appendLine("            key = \"$androidKey\",")
            appendLine("            backgroundArgb = ${hexToKotlinArgbInt(backgroundHex)},")
            appendLine("            surfaceArgb = ${reqDerivedOrColor("surface", "surf")},")
            appendLine("            surfaceVariantArgb = ${reqColor("surf2")},")
            appendLine("            inkArgb = ${reqDerivedOrColor("onSurface", "ink")},")
            appendLine("            inkSecondaryArgb = ${reqColor("ink2")},")
            appendLine("            primaryArgb = ${reqDerivedOrColor("primary", "pri")},")
            appendLine("            onPrimaryArgb = ${reqDerivedOrColor("onPrimary", "onpri")},")
            appendLine("            primaryContainerArgb = ${reqColor("priC")},")
            appendLine("            onPrimaryContainerArgb = ${reqColor("onpriC")},")
            appendLine("            secondaryArgb = ${reqDerivedOrColor("secondary", "sec")},")
            appendLine("            onSecondaryArgb = ${reqDerivedOrColor("onSecondary", "onsec")},")
            appendLine("            outlineArgb = ${reqDerivedOrColor("outline", "outv")},")
            appendLine("            okArgb = ${reqColor("ok")},")
            appendLine("            onOkArgb = ${reqColor("onok")},")
            appendLine("            warnArgb = ${reqColor("warn")},")
            appendLine("            onWarnArgb = ${reqColor("onwarn")},")
            appendLine("            errorArgb = ${reqColor("err")},")
            appendLine("            onErrorArgb = ${reqColor("onerr")},")
            appendLine("            infoArgb = ${reqColor("info")},")
            appendLine("            surfaceElevationBounds = WearSurfaceElevationBounds(")
            appendLine("                minLuminance = $minLuminance,")
            appendLine("                maxLuminance = $maxLuminance,")
            appendLine("                maxSurfaceHex = \"${escapeKotlinString(maxSurfaceHex)}\",")
            appendLine("                maxSurfaceArgb = ${hexToKotlinArgbInt(maxSurfaceHex)},")
            appendLine("                maxElevationDp = $maxElevationDp,")
            appendLine("            ),")
            appendLine("            ambientAod = WearAmbientAodTokens(")
            appendLine("                lowBitColorBudget = $lowBitColorBudget,")
            appendLine("                maxOnPixelRatio = $maxOnPixelRatio,")
            appendLine("                maxLuminance = $ambientMaxLuminance,")
            appendLine("                textArgb = ${hexToKotlinArgbInt(ambientTextHex)},")
            appendLine("                accentArgb = ${hexToKotlinArgbInt(ambientAccentHex)},")
            appendLine("                minTextContrastRatio = $minTextContrastRatio,")
            appendLine("            ),")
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

            appendLine("    val $constName = LayoutPack(")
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
            val layoutDesktopAdaptation = requireNotNull(layout["desktopAdaptation"] as? Map<String, Any?>) {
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
            appendLine()
        }
        val hasStargateTelemetry =
            layouts.any { it["constName"] == "STARGATE" && it["stargateTelemetry"] is Map<*, *> }
        if (hasStargateTelemetry) {
            appendLine("    val STARGATE_TELEMETRY: StargateTelemetryTokens = requireNotNull(STARGATE.stargateTelemetry)")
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

    private val coreAutoMirroredFilledIcons =
        setOf(
            "ArrowBack",
            "ArrowForward",
            "ExitToApp",
            "KeyboardArrowLeft",
            "KeyboardArrowRight",
            "List",
            "Send",
        )

    private val coreFilledIcons =
        setOf(
            "AccountBox",
            "AccountCircle",
            "Add",
            "AddCircle",
            "ArrowBack",
            "ArrowDropDown",
            "ArrowForward",
            "Build",
            "Call",
            "Check",
            "CheckCircle",
            "Clear",
            "Close",
            "Create",
            "DateRange",
            "Delete",
            "Done",
            "Edit",
            "Email",
            "ExitToApp",
            "Face",
            "Favorite",
            "FavoriteBorder",
            "Home",
            "Info",
            "KeyboardArrowDown",
            "KeyboardArrowLeft",
            "KeyboardArrowRight",
            "KeyboardArrowUp",
            "List",
            "LocationOn",
            "Lock",
            "MailOutline",
            "Menu",
            "MoreVert",
            "Notifications",
            "Person",
            "Phone",
            "Place",
            "PlayArrow",
            "Refresh",
            "Search",
            "Send",
            "Settings",
            "Share",
            "ShoppingCart",
            "Star",
            "ThumbUp",
            "Warning",
        )

    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")

    @Suppress("UNCHECKED_CAST")
    fun verifyProvenance(
        iconRegistryFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
        requireDesignHead: Boolean = false,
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
            SkinContractsVerifier.verifyUpstreamDesignProvenance(
                repoRelativePath = "docs/icon-registry.v1.json",
                sourceCommit = sourceCommit,
                declaredSourceHash = declaredSourceHash,
                upstreamDesignRepoDir = upstreamDesignRepoDir,
                verifyUpstreamRemote = verifyUpstreamRemote,
                requireDesignHead = requireDesignHead,
                errors = errors,
            )
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "icon-registry.v1.json provenance verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/icon-registry.v1.json from linkpoint-design.",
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
            val isCoreIcon =
                if (icon.materialFamily == "AutoMirrored.Filled") {
                    icon.materialName in coreAutoMirroredFilledIcons
                } else {
                    icon.materialName in coreFilledIcons
                }
            val basePkg =
                if (isCoreIcon) {
                    "androidx.compose.material.icons"
                } else {
                    "app.linkpoint.viewer.theme.icons"
                }
            val familyPkg =
                if (icon.materialFamily == "AutoMirrored.Filled") {
                    "automirrored.filled"
                } else {
                    "filled"
                }
            imports += "$basePkg.$familyPkg.${icon.materialName}"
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
    abstract val motionTokensOutputFile: RegularFileProperty

    @get:OutputFile
    abstract val palettesOutputFile: RegularFileProperty

    @get:OutputDirectory
    abstract val paletteShardsOutputDir: DirectoryProperty

    @get:OutputFile
    abstract val iconsOutputFile: RegularFileProperty

    @get:OutputFile
    abstract val wearTokensOutputFile: RegularFileProperty

    @get:OutputFile
    abstract val densityAndBevelOutputFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val rendered =
            DesignTokenCodegen.render(snapshotFile.get().asFile) { warning ->
                logger.warn(warning)
            }
        val layoutOut = layoutPacksOutputFile.get().asFile
        val _ = layoutOut.parentFile?.mkdirs()
        layoutOut.writeText(rendered.getValue("GeneratedCanonicalLayoutPacks.kt"), Charsets.UTF_8)
        val motionOut = motionTokensOutputFile.get().asFile
        val _ = motionOut.parentFile?.mkdirs()
        motionOut.writeText(rendered.getValue("GeneratedCanonicalMotionTokens.kt"), Charsets.UTF_8)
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
        val densityAndBevelContent = rendered["GeneratedCanonicalDensityAndBevelTokens.kt"]
        if (densityAndBevelContent != null) {
            val densityOut = densityAndBevelOutputFile.get().asFile
            val _ = densityOut.parentFile?.mkdirs()
            densityOut.writeText(densityAndBevelContent, Charsets.UTF_8)
        }
    }
}

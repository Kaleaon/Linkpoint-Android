package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import java.io.File

object DesignTokenCodegen {
    internal const val PALETTE_SHARD_DIR_PREFIX = "palettes/"
    internal const val WEAR_PALETTE_SHARD_DIR_PREFIX = "wear/palettes/"
    internal const val LAYOUT_PACK_SHARD_DIR_PREFIX = "layouts/"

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

    internal fun escapeKotlinString(raw: String): String = raw.replace("\\", "\\\\").replace("\"", "\\\"")

    internal fun hexToKotlinLong(hex: String): String {
        val clean = hex.removePrefix("#").uppercase()
        require(clean.length == 6 && clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            "Invalid 6-digit hex color: $hex"
        }
        return "0xFF$clean"
    }

    internal fun hexAlphaToKotlinLong(hex: String): String {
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

    internal fun hexToKotlinArgbInt(hex: String): String = "${hexToKotlinLong(hex)}.toInt()"

    internal fun formatDp(value: Number): String {
        val d = value.toDouble()
        return if (d == d.toLong().toDouble()) "${d.toLong()}.dp" else "$d.dp"
    }

    internal fun formatSp(value: Number): String {
        val d = value.toDouble()
        return if (d == d.toLong().toDouble()) "${d.toLong()}.sp" else "$d.sp"
    }

    internal fun formatFloat(value: Number): String {
        val d = value.toDouble()
        return "${d}f"
    }

    internal fun toPascalIdentifier(
        raw: String,
        label: String,
    ): String {
        val pascal =
            raw
                .split(Regex("[^A-Za-z0-9]+"))
                .filter { it.isNotEmpty() }
                .joinToString("") { part ->
                    part.replaceFirstChar { ch -> ch.uppercaseChar() }
                }
        require(pascal.isNotEmpty()) { "Cannot derive $label from '$raw'" }
        return pascal
    }

    internal fun familyToPascalCase(family: String): String {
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
    internal fun StringBuilder.appendDesktopShadow(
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
    internal fun StringBuilder.appendDesktopAdaptation(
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

        val layoutFiles =
            LayoutPackCodegen.renderLayoutPacks(layouts, layoutAliases, defaultDesktopAdaptation, onWarning)
        val paletteFiles = PaletteTokenCodegen.renderPalettesByFamily(palettes, paletteAliases)
        val wearFiles = WearDesignTokenCodegen.renderWearTokens(palettes, paletteAliases)
        return buildMap {
            putAll(layoutFiles)
            put(
                "GeneratedCanonicalMotionTokens.kt",
                renderMotionTokens(motionContracts),
            )
            putAll(paletteFiles)
            putAll(wearFiles)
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
}

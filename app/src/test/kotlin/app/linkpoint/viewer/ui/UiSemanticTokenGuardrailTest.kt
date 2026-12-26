package app.linkpoint.viewer.ui

import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CI source-scanning guardrail enforcing Linkpoint's one-design-truth contract across
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/`:
 * - Screens must use `MaterialTheme.shapes` or `LayoutPack` shape helpers instead of
 *   unconditional `RoundedCornerShape(<literal>.dp)` literals (which break 0dp sharp
 *   layout packs such as Metro and Windows 95).
 * - UI files must use `MaterialTheme.colorScheme` and `LocalLinkpoint.current` semantic
 *   tokens (`overlayScrim`, `onOverlayScrim`, `specularHighlight`) instead of raw
 *   `Color.White` or `Color.Black` literals.
 */
class UiSemanticTokenGuardrailTest {

    private fun resolveRepoRoot(): File {
        val candidates = listOf(
            File("."),
            File(".."),
        )
        return candidates.firstOrNull { File(it, "tools/ci/ui_token_exemption_manifest.json").isFile }
            ?: error("Could not locate repository root containing tools/ci/ui_token_exemption_manifest.json from ${File(".").absolutePath}")
    }

    private class SimpleJsonParser(private val text: String) {
        private var pos = 0

        fun parseObject(): Map<String, Any> {
            skipWhitespace()
            require(pos < text.length && text[pos] == '{') { "Expected '{' at position $pos" }
            pos++
            val result = LinkedHashMap<String, Any>()
            skipWhitespace()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return result
            }
            while (pos < text.length) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                require(pos < text.length && text[pos] == ':') { "Expected ':' after key '$key' at $pos" }
                pos++
                result[key] = parseValue()
                skipWhitespace()
                if (pos < text.length && text[pos] == ',') {
                    pos++
                } else if (pos < text.length && text[pos] == '}') {
                    pos++
                    return result
                } else {
                    error("Expected ',' or '}' at position $pos")
                }
            }
            error("Unterminated JSON object")
        }

        private fun parseValue(): Any {
            skipWhitespace()
            require(pos < text.length) { "Unexpected end of JSON" }
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                else -> parseInt()
            }
        }

        private fun parseArray(): List<Any> {
            pos++ // '['
            val items = mutableListOf<Any>()
            skipWhitespace()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return items
            }
            while (pos < text.length) {
                items += parseValue()
                skipWhitespace()
                if (pos < text.length && text[pos] == ',') {
                    pos++
                } else if (pos < text.length && text[pos] == ']') {
                    pos++
                    return items
                } else {
                    error("Expected ',' or ']' at position $pos")
                }
            }
            error("Unterminated JSON array")
        }

        private fun parseString(): String {
            require(pos < text.length && text[pos] == '"') { "Expected '\"' at $pos" }
            pos++
            val sb = StringBuilder()
            while (pos < text.length) {
                val ch = text[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    require(pos < text.length) { "Unterminated escape in JSON string" }
                    val esc = text[pos++]
                    sb.append(
                        when (esc) {
                            '"', '\\', '/' -> esc
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            else -> esc
                        },
                    )
                } else {
                    sb.append(ch)
                }
            }
            error("Unterminated JSON string")
        }

        private fun parseInt(): Int {
            val sb = StringBuilder()
            if (pos < text.length && text[pos] == '-') {
                sb.append(text[pos++])
            }
            while (pos < text.length && text[pos] in '0'..'9') {
                sb.append(text[pos++])
            }
            return sb.toString().toIntOrNull()
                ?: error("Invalid integer token '$sb' at position $pos")
        }

        private fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) {
                pos++
            }
        }
    }

    private data class SharedUiTokenExemptionManifest(
        val schemaVersion: Int,
        val rawMap: Map<String, Any>,
        val decorativeOrGlassGatedSurfaceFillCounts: Map<String, Int>,
        val verifiedContainerAlphaExemptionFiles: Set<String>,
        val selfTintedSemanticFillHelperExemptFiles: Set<String>,
        val rawDisabledModifierAlphaExemptFiles: Set<String>,
        val trackedLiveRegressionBudgets: Map<String, Int>,
    )

    private fun Map<String, Any>.requireStringSet(key: String): Set<String> {
        val raw = this[key] as? List<*> ?: error("Manifest key '$key' must be a JSON string array")
        return raw.map { item ->
            (item as? String)?.takeIf { it.isNotBlank() }
                ?: error("Manifest key '$key' contains invalid entry: $item")
        }.toSet()
    }

    private fun Map<String, Any>.requireIntMap(key: String): Map<String, Int> {
        val raw = this[key] as? Map<*, *> ?: error("Manifest key '$key' must be a JSON object")
        val out = LinkedHashMap<String, Int>()
        for ((k, v) in raw) {
            val strKey = (k as? String)?.takeIf { it.isNotBlank() }
                ?: error("Manifest key '$key' contains invalid key: $k")
            val intVal = v as? Int ?: error("Manifest key '$key' entry '$strKey' must be an Int")
            out[strKey] = intVal
        }
        return out
    }

    private val sharedManifest: SharedUiTokenExemptionManifest by lazy {
        val manifestFile = File(resolveRepoRoot(), "tools/ci/ui_token_exemption_manifest.json")
        val rawText = manifestFile.inputStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = SimpleJsonParser(rawText).parseObject()
        val version = root["schema_version"] as? Int
            ?: error("Manifest missing integer 'schema_version'")
        SharedUiTokenExemptionManifest(
            schemaVersion = version,
            rawMap = root,
            decorativeOrGlassGatedSurfaceFillCounts = root.requireIntMap("decorative_or_glass_gated_surface_fill_counts"),
            verifiedContainerAlphaExemptionFiles = root.requireStringSet("verified_container_alpha_exemption_files"),
            selfTintedSemanticFillHelperExemptFiles = root.requireStringSet("self_tinted_semantic_fill_helper_exempt_files"),
            rawDisabledModifierAlphaExemptFiles = root.requireStringSet("raw_disabled_modifier_alpha_exempt_files"),
            trackedLiveRegressionBudgets = root.requireIntMap("tracked_live_regression_budgets"),
        )
    }

    @Test
    fun uiTokenExemptionManifestIsValidAndMatchesRepoFiles() {
        val repoRoot = resolveRepoRoot()
        val uiDir = resolveUiDir()
        val manifest = sharedManifest
        assertEquals("Expected ui_token_exemption_manifest.json schema_version == 1", 1, manifest.schemaVersion)

        val requiredUiFileListKeys = listOf(
            "raw_black_white_exempt_files",
            "raw_dialog_exempt_files",
            "raw_dropdown_menu_exempt_files",
            "raw_material3_control_exempt_files",
            "raw_snackbar_host_exempt_files",
            "core_chrome_wrapper_files",
            "core_divider_wrapper_files",
            "raw_font_scale_allowed_files",
            "docked_sheet_and_canonical_shell_files",
            "desktop_chrome_adaptive_height_files",
            "viewport_overlay_guarded_files",
            "pip_boy_audited_shared_files",
            "raw_disabled_modifier_alpha_exempt_files",
            "self_tinted_semantic_fill_helper_exempt_files",
            "verified_container_alpha_exemption_files",
        )
        for (key in requiredUiFileListKeys) {
            val entries = manifest.rawMap.requireStringSet(key)
            assertTrue("Manifest list '$key' should not be empty", entries.isNotEmpty())
            for (relUi in entries) {
                assertTrue(
                    "Manifest key '$key' references missing UI file: $relUi",
                    File(uiDir, relUi).isFile,
                )
            }
        }

        val markers = manifest.rawMap["inline_exemption_markers"] as? Map<*, *>
            ?: error("Manifest missing 'inline_exemption_markers'")
        assertTrue("Manifest inline_exemption_markers should not be empty", markers.isNotEmpty())

        for ((relUi, count) in manifest.decorativeOrGlassGatedSurfaceFillCounts) {
            assertTrue("Count for $relUi must be > 0", count > 0)
            assertTrue("Manifest surface fill count references missing UI file: $relUi", File(uiDir, relUi).isFile)
        }
        for ((relRepo, budget) in manifest.trackedLiveRegressionBudgets) {
            assertTrue("Tracked regression budget for $relRepo must be > 0", budget > 0)
            assertTrue(
                "Manifest tracked_live_regression_budgets references missing file: $relRepo",
                File(repoRoot, relRepo).isFile,
            )
        }
    }

    private fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")
    }

    private fun resolveWidgetsDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/widgets"),
            File("app/src/main/kotlin/app/linkpoint/viewer/widgets"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/widgets directory from ${File(".").absolutePath}")
    }

    private fun resolveModuleMainKotlinDir(moduleName: String): File {
        val candidates = listOf(
            File("../$moduleName/src/main/kotlin"),
            File("$moduleName/src/main/kotlin"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate $moduleName/src/main/kotlin directory from ${File(".").absolutePath}")
    }

    private fun listUiKotlinFiles(uiDir: File): List<Pair<String, File>> = uiDir.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .map { uiDir.toPath().relativize(it.toPath()).toString().replace('\\', '/') to it }
        .sortedBy { it.first }
        .toList()

    /**
     * Low-level procedural artwork/logo shaders that legitimately define specular gradient cores.
     */
    private val rawBlackWhiteExemptFiles = setOf(
        "crystal/CrystalLoader.kt",
        "crystal/LinkpointCrystal.kt",
        "crystal/TeleportCrystalHero.kt",
        "logo/LinkpointLogo.kt",
    )

    /**
     * All UI files now route `RoundedCornerShape` literals through `LookResolver` / `LayoutPack`
     * tokens; no file-wide shape exemptions remain.
     */
    private val packBranchedShapeExemptFiles = emptySet<String>()

    /**
     * All UI files have been migrated to [ThemedDialog] and [ThemedBottomSheet]; no legacy
     * unshaped raw modal exemptions remain.
     */
    private val legacyUnshapedModalExemptFiles = emptySet<String>()

    private val rawBlackWhiteRegex = Regex("""\bColor\.(White|Black)\b""")
    private val rawHexColorRegex = Regex("""\bColor\s*\(\s*0[xX][0-9A-Fa-f_]+[lL]?\s*\)""")
    private val inlineColorExemptionRegex = Regex("""//\s*guardrail-allow-hardcoded-color:\s*\S+""")
    private val semanticContainerCopyAlphaRegex = Regex(
        """\b(?:primary|secondary|tertiary|error)Container\.copy\s*\([^)]*?\balpha\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b[^)]*\)""",
    )
    private val inlineContainerAlphaExemptionRegex = Regex("""//\s*guardrail-allow-container-alpha:\s*\S+""")
    private val hudOverlaySurfaceCopyAlphaRegex = Regex(
        """\b(?:surface|surfaceContainer|surfaceContainerLowest|surfaceContainerLow|surfaceContainerHigh|surfaceContainerHighest)\.copy\s*\([^)]*?\balpha\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b[^)]*\)""",
    )
    private val hudOverlaySurfaceTokenCopyAlphaRegex = Regex(
        """\b(?:surface|surfaceContainer|surfaceContainerLowest|surfaceContainerLow|surfaceContainerHigh|surfaceContainerHighest)\.copy\s*\([^)]*?\balpha\s*=\s*[A-Za-z0-9_.]*\b(?:hudOverlaySurfaceAlpha|hudMacroStripSurfaceAlpha)\b[^)]*\)""",
    )
    private val simpleIdentifierRegex = Regex("""^[A-Za-z_][A-Za-z0-9_]*$""")
    private val floatLiteralRegex = Regex("""\b([0-9]+(?:\.[0-9]+)?)[fF]\b""")

    /**
     * Scoped per-file allowlist of verified non-container translucent (`< 1.0f`)
     * `surface`/`surfaceContainer`/`surfaceContainerLowest`/`surfaceContainerLow`/
     * `surfaceContainerHigh`/`surfaceContainerHighest` `.copy(alpha = ...)` usages under
     * `viewer/ui/` (non-text canvas drawing, letterbox masks, and glass-gated native controls
     * with opaque `1.0f` fallback when glass is disabled).
     *
     * Text-bearing and overlay UI containers must use `ThemedCard`, default `ThemedSurface` roles,
     * `look.sectionSurface`, `cs.surfaceContainerHigh`, `ColorScheme.hudOverlaySurface(look)`,
     * `ColorScheme.hudDisabledOverlaySurface(look)` (`0.95f` alpha floor, `1.0f` in Brutalist
     * mode), or `look.hudBannerSurfaceAlpha` to preserve >= 4.5:1 WCAG 2.1 AA contrast across all
     * 128 canonical palette modes over `#000000` and `#FFFFFF` scenes and ensure opaque `1.0f`
     * panels in Brutalist mode. Do not add UI container exemptions or increase counts here.
     */
    private val decorativeOrGlassGatedSurfaceFillCounts: Map<String, Int>
        get() = sharedManifest.decorativeOrGlassGatedSurfaceFillCounts

    /**
     * Explicit allowlist of UI files permitted to use `// guardrail-allow-container-alpha: <reason>`
     * on translucent `(primary|secondary|tertiary|error)Container.copy(alpha = ...)` fills.
     *
     * Active HUD banners, badges, and buttons must use `ColorScheme.opaqueContainerColors(...)`
     * (`1.0f` alpha) or `look.hudBannerSurfaceAlpha` so live 3D viewport backdrops cannot bleed
     * through and drop contrast below WCAG 2.1 AA. Do not add new HUD overlays here; remove
     * entries as remaining exemptions are verified or migrated.
     */
    private val verifiedContainerAlphaExemptionFiles: Set<String>
        get() = sharedManifest.verifiedContainerAlphaExemptionFiles
    private val selfTintedSemanticFillRegex = Regex(
        """\b(?:lp\.(?:ok|warn)|cs\.error)\.copy\s*\([^)]*?\balpha\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b[^)]*\)""",
    )
    private val inlineSelfTintedFillExemptionRegex = Regex("""//\s*guardrail-allow-self-tinted-fill:\s*\S+""")
    private val borderAssignmentLineRegex = Regex("""\b(?:val|var)\s+[A-Za-z0-9_]*[Bb]order[A-Za-z0-9_]*\s*=|\bborder(?:Color)?\s*=""")
    private val iconTintAssignmentLineRegex = Regex("""\btint\s*=""")
    private val selfTintedSemanticFillHelperExemptFiles: Set<String>
        get() = sharedManifest.selfTintedSemanticFillHelperExemptFiles

    /**
     * Ratcheted legacy allowlist of UI files that still contain raw `.copy(alpha = ...)` fills on
     * `lp.ok`, `lp.warn`, or `cs.error` (or 2D canvas parcel fills). Remove entries as files are
     * migrated to `AccessibleControlsDefaults.resolveStatusBadgeColors` /
     * `resolveTintedSurfaceColors`; do not add new files here.
     */
    private val legacySelfTintedSemanticFillExemptFiles = setOf(
        "ParcelAdminScreen.kt",
        "WorldMinimapOverlay.kt",
    )
    private val borderLineRegex = Regex("""\bBorderStroke\s*\(|\.borderStroke\s*\(|\.border\s*\(|\.themedBorder\s*\(""")
    private val literalDpRegex = Regex("""\b\d+(\.\d+)?\.dp\b""")
    private val themedButtonCallRegex = Regex("""\bThemedButton\s*\(""")
    private val cornerLargeClampRegex = Regex("""\bcornerLarge\.coerceAtLeast\b""")
    private val roundedCornerPercentNamedParamRegex = Regex(
        """\b(?:percent|topStartPercent|topEndPercent|bottomStartPercent|bottomEndPercent)\s*=""",
    )
    private val roundedCornerIntPercentArgRegex = Regex(
        """^(?:[A-Za-z_][A-Za-z0-9_]*\s*=\s*)?\d+$""",
    )
    private val modalCallRegex = Regex("""\b(ModalBottomSheet|AlertDialog)\s*\(""")
    private val topLevelShapeArgRegex = Regex("""\bshape\s*=""")
    private val rawDialogCallRegex = Regex("""(?<![A-Za-z0-9_])Dialog\s*\(""")
    private val rawDropdownMenuCallRegex = Regex("""(?<![A-Za-z0-9_])(?:Exposed)?DropdownMenu\s*\(""")
    private val rawMaterial3ControlCallRegex = Regex(
        """(?<![A-Za-z0-9_.])(""" +
            listOf(
                "Button",
                "ElevatedButton",
                "FilledTonalButton",
                "OutlinedButton",
                "TextButton",
                "IconButton",
                "FilledIconButton",
                "FilledTonalIconButton",
                "OutlinedIconButton",
                "IconToggleButton",
                "FilledIconToggleButton",
                "FilledTonalIconToggleButton",
                "OutlinedIconToggleButton",
                "FloatingActionButton",
                "SmallFloatingActionButton",
                "LargeFloatingActionButton",
                "ExtendedFloatingActionButton",
                "Card",
                "ElevatedCard",
                "OutlinedCard",
                "AssistChip",
                "ElevatedAssistChip",
                "FilterChip",
                "ElevatedFilterChip",
                "InputChip",
                "SuggestionChip",
                "ElevatedSuggestionChip",
                "Checkbox",
                "TriStateCheckbox",
                "RadioButton",
                "Switch",
                "Slider",
                "RangeSlider",
                "TextField",
                "OutlinedTextField",
                "DropdownMenu",
                "ExposedDropdownMenu",
                "DropdownMenuItem",
                "Tab",
                "LeadingIconTab",
                "TabRow",
                "PrimaryTabRow",
                "SecondaryTabRow",
                "ScrollableTabRow",
                "PrimaryScrollableTabRow",
                "SecondaryScrollableTabRow",
                "ModalBottomSheet",
                "AlertDialog",
                "SnackbarHost",
                "CircularProgressIndicator",
                "LinearProgressIndicator",
                "SegmentedButton",
                "SingleChoiceSegmentedButtonRow",
                "MultiChoiceSegmentedButtonRow",
                "Badge",
                "BadgedBox",
                "ListItem",
            ).joinToString("|") +
            """)\s*[({]""",
    )
    private val circleShapeRegex = Regex("""\bCircleShape\b""")
    private val circleShapeGuardedControlRegex = Regex(
        """(?<![A-Za-z0-9_])(""" +
            listOf(
                "ThemedButton",
                "ThemedClickableSurface",
                "ThemedEntityIconButton",
                "ThemedIconButton",
                "ThemedFilledTonalIconButton",
                "ThemedSurface",
                "ThemedCard",
                "ThemedChip",
                "ThemedHudSurface",
                "ThemedHudChip",
                "ThemedToolPanel",
                "ThemedDockedSheetSurface",
                "ThemedTextField",
                "ThemedAlertDialog",
                "ThemedDropdownMenu",
                "ThemedDialog",
                "ThemedHoldActionButton",
                "ThemedSelectionActionBar",
                "ThemedLinearTrack",
                "ThemedStackedTrack",
                "Surface",
                "Box",
                "Row",
                "Column",
                "Text",
            ).joinToString("|") +
            """)\s*\(""",
    )
    private val roundedCornerShapeCallRegex = Regex("""\bRoundedCornerShape\s*\(""")
    private val smallShapeOverrideRegex = Regex("""\bshape\s*=\s*MaterialTheme\.shapes\.small\b""")
    private val rawSafeAreaInsetRegex = Regex(
        """\.(?:navigationBarsPadding|statusBarsPadding|systemBarsPadding)\s*\(""",
    )
    private val redundantSheetInsetRegex = Regex("""\.(navigationBarsPadding|imePadding)\s*\(""")
    private val themedBottomSheetCallRegex = Regex("""\bThemedBottomSheet\s*\(""")
    private val rawSnackbarHostCallRegex = Regex("""(?<![A-Za-z0-9_])SnackbarHost\s*\(""")
    private val rawSurfaceCallRegex = Regex("""(?<![A-Za-z0-9_.])Surface\s*\(""")
    private val rawBorderStrokeCallRegex = Regex("""(?<![A-Za-z0-9_.])BorderStroke\s*\(""")
    private val rawModifierBorderCallRegex = Regex("""\.border\s*\(""")
    private val tokenizedLookBorderDirectArgRegex = Regex(
        """^\s*(?:border\s*=\s*)?(?:LocalLinkpointLook\.current|look|resolved)\.[A-Za-z][A-Za-z0-9_]*Border\b\s*[,)]""",
    )
    private val modifierBorderFirstIdentifierArgRegex = Regex(
        """^\s*(?:border\s*=\s*)?([A-Za-z_][A-Za-z0-9_]*)\s*[,)]""",
    )
    private val tokenizedLookBorderLetPrefixRegex = Regex(
        """\b(?:LocalLinkpointLook\.current|look|resolved)\.[A-Za-z][A-Za-z0-9_]*Border\??\.let\s*\{\s*(?:([A-Za-z_][A-Za-z0-9_]*)\s*->\s*)?([^{}]*)$""",
    )
    private val shadowElevationLiteralRegex = Regex("""\bshadowElevation\s*=\s*([0-9]+(?:\.[0-9]+)?)\.dp\b""")
    private val tonalElevationLiteralRegex = Regex("""\btonalElevation\s*=\s*([0-9]+(?:\.[0-9]+)?)\.dp\b""")
    private val rawDividerCallRegex = Regex("""(?<![A-Za-z0-9_.])(?:HorizontalDivider|VerticalDivider)\s*\(""")
    private val declarationLineRegex = Regex(
        """^(?:(?:private|internal|public|protected|override|inline|data|sealed|abstract|open)\s+)*(?:fun|class)\b""",
    )
    private val arrangementSpacedByRegex = Regex("""\bArrangement\.spacedBy\s*\(""")
    private val literalSpacedByRegex = Regex("""\bArrangement\.spacedBy\s*\(\s*(?:space\s*=\s*)?\d+(?:\.\d+)?\.dp\b""")
    private val inlineLiteralSpacingExemptionRegex = Regex("""//\s*guardrail-allow-literal-spacing:\s*\S+""")
    private val densityTokenRefRegex = Regex(
        """\b(?:LocalLinkpointDensity|densityTokens|microSpacing|compactSpacing|itemSpacing|listSpacing|sectionSpacing|spacingUnit)\b|layout\.look\.gap""",
    )
    private val zeroContentPaddingRegex = Regex("""\bcontentPadding\s*=\s*PaddingValues\s*\(\s*0\.dp\s*\)""")
    private val inlineZeroPaddingExemptionRegex = Regex("""//\s*guardrail-allow-zero-padding:\s*\S+""")
    private val paddingCallStartRegex = Regex("""\.padding\s*\(""")
    private val contentPaddingCallStartRegex = Regex("""\bcontentPadding\s*=\s*PaddingValues\s*\(""")
    private val spacerCallStartRegex = Regex("""(?<![A-Za-z0-9_.])Spacer\s*\(""")
    private val dpLiteralValueRegex = Regex("""(?<![A-Za-z0-9_.])(\d+(?:\.\d+)?)\.dp\b""")
    private val inlineLiteralPaddingExemptionRegex = Regex("""//\s*guardrail-allow-literal-padding:\s*\S+""")
    private val inlineLiteralContentPaddingExemptionRegex = Regex(
        """//\s*guardrail-allow-literal-(?:content-)?padding:\s*\S+""",
    )
    private val inlineLiteralSpacerExemptionRegex = Regex(
        """//\s*guardrail-allow-literal-(?:spacer|padding):\s*\S+""",
    )
    private val inlineCommentStripRegex = Regex("""//.*$""")
    private val nonZeroLiteralElevationRegex = Regex(
        """\b(?:shadowElevation|tonalElevation)\s*=[^,\n]*?\b(?!0(?:\.0+)?\.dp\b)\d+(?:\.\d+)?\.dp\b""",
    )
    private val hardcodedMonospaceRegex = Regex("""\bFontFamily\.Monospace\b""")
    private val hardcodedFontSizeRegex = Regex(
        """\b(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*(?:[Ff]ont[Ss]ize|[Ll]ine[Hh]eight|[Tt]ext[Ss]ize|[Ss]ize)(?:\s*:\s*[A-Za-z0-9_.<>?]+)?\s*=\s*(?:[^\n;]*?\b)?\d+(?:\.\d+)?\.sp\b""" +
            """|\b(?:fontSize|lineHeight)\s*=\s*(?:(?:[^,\n;()]|\([^)\n]*\))*?\b)?\d+(?:\.\d+)?\.sp\b""",
    )
    private val inlineFontSizeExemptionRegex = Regex("""//\s*guardrail-allow-hardcoded-font-size:\s*\S+""")
    private val fixedHeightModifierRegex = Regex("""\.height\s*\(\s*(?!IntrinsicSize\.)[^)]+\)""")
    private val hairlineFixedHeightModifierRegex = Regex("""^\.height\s*\(\s*[0-4](?:\.0+)?\.dp\s*\)$""")
    private val spacerFixedHeightLineRegex = Regex("""\bSpacer\s*\([^)]*\.height\s*\(""")
    private val fixedSizeTextContainerHeaderRegex = Regex(
        """\b(?:Box|ThemedSurface|Surface|ThemedClickableSurface)\s*\(""",
    )
    private val literalFixedSizeModifierRegex = Regex(
        """\.size\s*\(\s*(?:(?:width\s*=\s*)?\d+(?:\.\d+)?\.dp(?:\s*,\s*height\s*=\s*\d+(?:\.\d+)?\.dp)?)\s*\)""",
    )
    private val composableTextCallRegex = Regex("""\bText\s*\(""")
    private val rawFontScaleReadRegex = Regex("""\.\s*fontScale\b""")

    /**
     * Verified non-buggy raw `.fontScale` call sites under `app/src/main/kotlin/app/linkpoint/viewer/ui/`:
     * - `components/AccessibleControls.kt`: single-row guard checks `fontScale < 1.5f` (above the
     *   `1.35f` Large Type floor, so behavior at 1.0x + Large Type is intentionally unchanged).
     * - `components/ConfirmDestructiveDialog.kt`: `buttonMinWidth` checks `fontScale >= 1.5f`
     *   (above the `1.35f` Large Type floor).
     * - `VoiceUi.kt`: reads `MeasureScope.fontScale` inside a custom `Layout` alongside
     *   `maxIntrinsicWidth` measurement rather than a raw `LocalDensity.current.fontScale` breakpoint.
     */
    private val rawFontScaleAllowedFiles = setOf(
        "components/AccessibleControls.kt",
        "components/ConfirmDestructiveDialog.kt",
        "VoiceUi.kt",
    )

    /**
     * Ratcheted legacy allowlist of UI files calling `Arrangement.spacedBy(` that have not yet
     * been migrated to `LocalLinkpointLook.current.densityTokens` (or `listSpacing` / `spacingUnit` /
     * `layout.look.gap`). Remove entries as files are migrated; new spaced UI files must adopt
     * density tokens from day one.
     */
    private val legacyNonDensitySpacedFiles = emptySet<String>()

    /**
     * Ratcheted per-file ceiling for unexempted `contentPadding = PaddingValues(0.dp)` overrides.
     * Prefer default density-scaled `ThemedCard` / `ResponsiveScreenContainer` padding, or add an
     * inline `// guardrail-allow-zero-padding: <reason>` comment for legitimate edge-to-edge/nested
     * padding layouts. Lower or remove entries as files are cleaned up.
     */
    private val legacyZeroContentPaddingAllowlist = emptyMap<String, Int>()

    /**
     * Ratcheted per-file ceiling for unexempted literal `.dp` `Arrangement.spacedBy(...)` calls.
     * New and migrated UI files must read `LocalLinkpointLook.current.densityTokens` (`listSpacing`
     * or `sectionSpacing`), or document genuine micro-gaps with an inline
     * `// guardrail-allow-literal-spacing: <reason>` comment. Lower or remove entries as files are
     * migrated; ceilings only ratchet downward.
     */
    private val legacyLiteralSpacedByAllowlist = emptyMap<String, Int>()

    /**
     * Ratcheted per-file ceiling for unexempted `.padding(...)` calls containing literal `>= 4.dp`
     * values across `viewer/ui/` and `widgets/PresenceGlanceWidget.kt`. Use
     * `LocalLinkpointDensity.current` / `LocalLinkpointLook.current.densityTokens` (`microSpacing`,
     * `compactSpacing`, `listSpacing`, `screenPadding`, `cardPadding`, `sectionSpacing`, or
     * `LookResolver.densityTokensFor` in Glance widgets), or document genuine optical offsets /
     * fixed hardware geometry with `// guardrail-allow-literal-padding: <reason>`.
     *
     * Note: `McpControlCenterScreen.kt` and `McpHudOverlays.kt` are protected under the
     * `security` category in `.github/sensitive-paths.json` and are deferred to a dedicated
     * maintainer-reviewed PR.
     */
    private val legacyLiteralPaddingAllowlist = mapOf(
        "ActiveOutfitHeroCard.kt" to 1,
        "AdaptiveNonWorldSplitHost.kt" to 2,
        "AdaptiveSplitCockpit.kt" to 2,
        "AnimationExplorerPanel.kt" to 1,
        "AppearancePicker.kt" to 6,
        "ArSpatialInspectorSheet.kt" to 5,
        "AreaSearchPanel.kt" to 2,
        "AssetUploadPreviewCards.kt" to 1,
        "AvatarHealthSheet.kt" to 4,
        "AvatarRenderSettingsScreen.kt" to 2,
        "BlockedListScreen.kt" to 1,
        "BodyShapeStudio.kt" to 1,
        "BomLayerCards.kt" to 5,
        "BugReportUi.kt" to 2,
        "BuildStudioContentsTab.kt" to 6,
        "BuildStudioControlRows.kt" to 1,
        "BuildStudioGridControls.kt" to 1,
        "BuildStudioPbrSection.kt" to 1,
        "BuildStudioTargetAndPermissions.kt" to 2,
        "BuildStudioTextureTab.kt" to 2,
        "BuyLandModal.kt" to 2,
        "CalendarScreen.kt" to 1,
        "ChatAutoReplaceUi.kt" to 1,
        "ChatComposer.kt" to 2,
        "ChatComposerAssistUi.kt" to 3,
        "ChatIntelligenceUi.kt" to 4,
        "ChatMenusAndVoiceCall.kt" to 1,
        "ChatRichContent.kt" to 7,
        "ChatScreen.kt" to 9,
        "ChatTranscriptList.kt" to 1,
        "ChatTranslationComponents.kt" to 1,
        "ChatTranslationSettingsSection.kt" to 1,
        "CommandPaletteSheet.kt" to 6,
        "CompanionAltMonitorBadge.kt" to 1,
        "ConferenceConversation.kt" to 1,
        "ContactSetsUi.kt" to 5,
        "ControllerMappingDiagram.kt" to 4,
        "ControlsSettingsScreen.kt" to 1,
        "DesktopCameraHud.kt" to 2,
        "DestinationScreens.kt" to 2,
        "EepEditorDialog.kt" to 5,
        "EstateAdminTabs.kt" to 1,
        "EstateTelehubDialog.kt" to 1,
        "GestureEditorDialog.kt" to 2,
        "GesturesScreen.kt" to 1,
        "GraphicsSettingsSection.kt" to 5,
        "GridSearchScreen.kt" to 1,
        "GridSplashPanel.kt" to 2,
        "GriefGuardOverlays.kt" to 3,
        "GroupActiveRoleCard.kt" to 1,
        "GroupAdminPanels.kt" to 2,
        "GroupChatPanels.kt" to 2,
        "GroupDetailView.kt" to 1,
        "GroupLandAndMoneyTab.kt" to 1,
        "GroupsChat.kt" to 2,
        "GroupsNoticesDigestSubView.kt" to 2,
        "GroupsRolesSubView.kt" to 1,
        "GroupsScreen.kt" to 1,
        "HopItineraryHudPill.kt" to 2,
        "HudMacroStripOverlay.kt" to 1,
        "HudOverlayLayoutControls.kt" to 2,
        "HudPrecisionLoupeOverlay.kt" to 3,
        "InspectAvatarAttachmentsSheet.kt" to 1,
        "InventoryActionBottomSheet.kt" to 2,
        "InventoryActionSheetRows.kt" to 2,
        "InventoryBulkPermissionsSheet.kt" to 2,
        "InventoryCreateMenuSheet.kt" to 1,
        "InventoryDialogs.kt" to 3,
        "InventoryGridAndRecents.kt" to 5,
        "InventoryHeaderAndBreadcrumbs.kt" to 9,
        "InventoryLinkManagerSheet.kt" to 5,
        "InventoryMediaPreviewSheet.kt" to 2,
        "InventoryScreen.kt" to 3,
        "InventorySearchAndStatusSection.kt" to 7,
        "InventorySharePickerSheet.kt" to 3,
        "InventoryShoppingToolsUi.kt" to 3,
        "LandWatchdogPanel.kt" to 1,
        "LanguagePicker.kt" to 1,
        "LindenSpendGuardrailUi.kt" to 2,
        "LocalTexturePickerSheet.kt" to 1,
        "LocalTextureSketchpadDialog.kt" to 1,
        "LoginStartupOverlay.kt" to 1,
        "LookCompareOverlay.kt" to 3,
        "LslPreprocessorEditorUi.kt" to 3,
        "LslScriptEditorDialog.kt" to 12,
        "MarketplaceListingsView.kt" to 3,
        "McpControlCenterScreen.kt" to 8,
        "McpHudOverlays.kt" to 2,
        "MediaFilterDialogs.kt" to 4,
        "MoreScreens.kt" to 2,
        "MyEnvironmentsPickerSheet.kt" to 1,
        "MyLandScreen.kt" to 1,
        "NotificationsAndConnectionSettingsSection.kt" to 5,
        "ObjectBackupExportDialog.kt" to 1,
        "ObjectBuySheet.kt" to 3,
        "OfflineCompanionHubScreen.kt" to 2,
        "OfflineTravelJournalTab.kt" to 2,
        "OutfitTagsUi.kt" to 2,
        "OutfitsStartersSubView.kt" to 1,
        "OxpImportWizardDialog.kt" to 1,
        "ParcelAdminScreen.kt" to 3,
        "PhototoolsDrawer.kt" to 2,
        "PipBoyInventoryTerminal.kt" to 14,
        "PlacesHomeActionsBar.kt" to 1,
        "PlanetScreen.kt" to 1,
        "PocketModeCommuterDeck.kt" to 2,
        "PostUnpackTriageSheet.kt" to 1,
        "PreTeleportReadinessSheet.kt" to 2,
        "PresenceAndLogsUi.kt" to 1,
        "PrivacyShieldBanner.kt" to 2,
        "ProfileScreen.kt" to 1,
        "RadarPresenceComponents.kt" to 2,
        "RecentPeopleScreen.kt" to 1,
        "RegionRestartEvacuationUi.kt" to 1,
        "ResourceInfoComponents.kt" to 1,
        "RoleplayStudioUi.kt" to 4,
        "SavedOutfitContentsList.kt" to 4,
        "SavedOutfitLookbookCard.kt" to 2,
        "ScriptDebugConsoleSheet.kt" to 10,
        "ScriptEditorAssistantUi.kt" to 4,
        "SettingsThemeStyle.kt" to 2,
        "ShapeXmlImportPreviewSheet.kt" to 1,
        "SharedMediaSheet.kt" to 2,
        "SnapshotPreviewSheet.kt" to 1,
        "SocialAndRlvaUi.kt" to 1,
        "SoftKeyHost.kt" to 1,
        "SoundScreen.kt" to 1,
        "StylusHoverReticleOverlay.kt" to 1,
        "SystemDialogSheetHost.kt" to 3,
        "TeleportRecoverySheet.kt" to 1,
        "TeleportScreen.kt" to 3,
        "TryOnSandboxUi.kt" to 4,
        "ViewportGizmoOverlay.kt" to 1,
        "VoiceActionCoordinator.kt" to 1,
        "VoiceUi.kt" to 3,
        "WardrobeLayerPickerSheet.kt" to 1,
        "WorldActionSheet.kt" to 3,
        "WorldAoDanceDeckPane.kt" to 2,
        "WorldAoDrawer.kt" to 3,
        "WorldChatBar.kt" to 10,
        "WorldDockedOverlayBand.kt" to 1,
        "WorldInlineSubViewOverlay.kt" to 2,
        "WorldMapLandmarksPanel.kt" to 1,
        "WorldMapPhotoMemorySheet.kt" to 3,
        "WorldMapSimInfoCard.kt" to 2,
        "WorldMinimapOverlay.kt" to 3,
        "WorldModeBanners.kt" to 4,
        "WorldOverlaySheetHost.kt" to 3,
        "WorldRadialPieMenu.kt" to 1,
        "WorldStatusBanners.kt" to 3,
        "WorldTouchCockpit.kt" to 5,
        "WorldViewportFocus.kt" to 2,
        "WorldViewportSurface.kt" to 1,
        "WorldWornHudSheets.kt" to 1,
        "WornAttachmentRowCard.kt" to 1,
        "components/BlockKeypad.kt" to 1,
        "components/KeywordAlertBadge.kt" to 1,
        "components/LcarsPrimitives.kt" to 1,
        "components/LinkpointBadge.kt" to 1,
        "components/LiquidGlassShaders.kt" to 1,
        "components/ParcelAudioBar.kt" to 1,
        "components/QuickReplyToastHost.kt" to 1,
        "components/TranscriptSearch.kt" to 7,
        "components/UndoSnackbar.kt" to 1,
        "logo/LinkpointLogo.kt" to 1,
        "qr/QrPairingSheet.kt" to 2,
        "qr/ResidentPassSheet.kt" to 1,
        "widgets/PresenceGlanceWidget.kt" to 1,
    )

    /**
     * Ratcheted per-file ceiling for unexempted `contentPadding = PaddingValues(...)` calls
     * containing literal `>= 4.dp` values across `viewer/ui/` and
     * `widgets/PresenceGlanceWidget.kt`. Use `ResolvedDensityTokens` helpers
     * (`microContentPadding`, `compactContentPadding`, `screenContentPadding`,
     * `cardContentPadding`, `rowContentPadding`, `buttonContentPadding`,
     * `textButtonContentPadding`, `menuItemContentPadding`), or document genuine exceptions with
     * `// guardrail-allow-literal-content-padding: <reason>` (or `// guardrail-allow-literal-padding: <reason>`).
     *
     * Note: `McpControlCenterScreen.kt` is protected under the `security` category in
     * `.github/sensitive-paths.json` and is deferred to a dedicated maintainer-reviewed PR.
     */
    private val legacyLiteralContentPaddingAllowlist = mapOf(
        "BodyShapeStudio.kt" to 7,
        "ChatAutoReplaceUi.kt" to 1,
        "ChatComposer.kt" to 1,
        "ChatRichContent.kt" to 7,
        "ChatTranslationComponents.kt" to 2,
        "CommandPaletteSheet.kt" to 2,
        "ContactSetsUi.kt" to 2,
        "ErrorRecoveryComponents.kt" to 1,
        "FavoritesBar.kt" to 1,
        "GridSplashPanel.kt" to 1,
        "GroupAdminPanels.kt" to 1,
        "InventoryGridAndRecents.kt" to 1,
        "InventoryHeaderAndBreadcrumbs.kt" to 2,
        "InventoryMediaPreviewSheet.kt" to 1,
        "InventoryShoppingToolsUi.kt" to 1,
        "LanguagePicker.kt" to 1,
        "LindenSpendGuardrailUi.kt" to 1,
        "MarketplaceListingsView.kt" to 1,
        "McpControlCenterScreen.kt" to 1,
        "NotificationsAndConnectionSettingsSection.kt" to 1,
        "OfflineCompanionHubScreen.kt" to 2,
        "OfflineTravelJournalTab.kt" to 2,
        "PlacesDrawerTileGrid.kt" to 1,
        "PrivacyShieldBanner.kt" to 1,
        "ProfileScreen.kt" to 2,
        "QuickRoutinesSection.kt" to 11,
        "RoutinesAndRulesScreen.kt" to 12,
        "ScriptDebugConsoleSheet.kt" to 1,
        "SystemDialogSheetHost.kt" to 1,
        "TryOnSandboxUi.kt" to 4,
        "WorldCameraControlsSheet.kt" to 2,
        "WorldMapPhotoMemorySheet.kt" to 3,
        "WorldModeBanners.kt" to 1,
        "WorldViewportLabelsAndReticle.kt" to 1,
        "WornHudPanel.kt" to 1,
        "components/BlockKeypad.kt" to 1,
        "crystal/TeleportModalSheet.kt" to 1,
    )

    /**
     * Ratcheted per-file ceiling for unexempted `Spacer(...)` calls containing literal `>= 4.dp`
     * dimensions across `viewer/ui/` and `widgets/PresenceGlanceWidget.kt`. Use
     * `ResolvedDensityTokens` (`microSpacing`, `compactSpacing`, `itemSpacing`, `listSpacing`,
     * `sectionSpacing`, `minTouchTarget`), or document genuine optical offsets / fixed hardware
     * geometry with `// guardrail-allow-literal-spacer: <reason>` (or
     * `// guardrail-allow-literal-padding: <reason>`).
     *
     * Note: `McpControlCenterScreen.kt` is protected under the `security` category in
     * `.github/sensitive-paths.json` and is deferred to a dedicated maintainer-reviewed PR.
     */
    private val legacyLiteralSpacerAllowlist = mapOf(
        "AppearanceEditorTab.kt" to 2,
        "AreaSearchPanel.kt" to 8,
        "AssetBlacklistScreen.kt" to 1,
        "AssetUploadBulkQueue.kt" to 2,
        "AssetUploadPreviewCards.kt" to 5,
        "AvatarHealthSheet.kt" to 1,
        "BackupRestoreResetSection.kt" to 6,
        "BlockedListScreen.kt" to 1,
        "BodyShapeStudio.kt" to 5,
        "BomLayerManagerTab.kt" to 4,
        "BugReportUi.kt" to 8,
        "BuyLandModal.kt" to 2,
        "CacheSettingsSection.kt" to 2,
        "CalendarScreen.kt" to 3,
        "ChatRichContent.kt" to 3,
        "ChatScreen.kt" to 1,
        "ChatTranscriptList.kt" to 3,
        "ChatTranslationSettingsSection.kt" to 2,
        "CommandPaletteSheet.kt" to 3,
        "ContactSetsUi.kt" to 3,
        "ContactsScreen.kt" to 1,
        "ControllerMappingDiagram.kt" to 2,
        "ControlsSettingsScreen.kt" to 1,
        "DestinationScreens.kt" to 7,
        "EepCameraLightingCaptureDialog.kt" to 4,
        "EepEditorDialog.kt" to 4,
        "ErrorRecoveryComponents.kt" to 1,
        "EstateAdminTabs.kt" to 3,
        "EstateToolsSection.kt" to 7,
        "EstateTopObjectsSheet.kt" to 1,
        "ExperiencesScreen.kt" to 1,
        "GestureEditorDialog.kt" to 9,
        "GesturesScreen.kt" to 2,
        "GraphicsSettingsSection.kt" to 1,
        "GridSearchScreen.kt" to 4,
        "GridSplashPanel.kt" to 1,
        "GroupAdminPanels.kt" to 3,
        "GroupDetailView.kt" to 2,
        "GroupJoinFlow.kt" to 1,
        "GroupNoticeCard.kt" to 4,
        "GroupsActiveTitleBanner.kt" to 1,
        "GroupsRolesSubView.kt" to 1,
        "GroupsScreen.kt" to 1,
        "HopItineraryHudPill.kt" to 5,
        "HopItineraryPanel.kt" to 4,
        "HudOverlayLayoutControls.kt" to 3,
        "InspectAvatarAttachmentsSheet.kt" to 1,
        "InventoryContentListSection.kt" to 13,
        "InventoryDialogs.kt" to 2,
        "InventoryGridAndRecents.kt" to 2,
        "InventoryHeaderAndBreadcrumbs.kt" to 1,
        "InventoryLinkManagerSheet.kt" to 4,
        "InventoryMediaPreviewSheet.kt" to 1,
        "InventorySearchAndStatusSection.kt" to 1,
        "InventoryShoppingToolsUi.kt" to 6,
        "LandWatchdogPanel.kt" to 1,
        "LindenPaymentModal.kt" to 5,
        "LindenSpendGuardrailUi.kt" to 5,
        "LocalTexturePickerSheet.kt" to 3,
        "LocalTextureSketchpadDialog.kt" to 1,
        "LoginTopBar.kt" to 4,
        "MapInspectorQuickActionsSection.kt" to 5,
        "MapInspectorSearchAndSelectionSection.kt" to 1,
        "MapInspectorTeleportHeader.kt" to 4,
        "MarketplaceListingsView.kt" to 2,
        "McpControlCenterScreen.kt" to 13,
        "McpHudOverlays.kt" to 2,
        "MediaFilterDialogs.kt" to 1,
        "MeshAssetIntegrityScannerPanel.kt" to 4,
        "MicSoundRecorderDialog.kt" to 5,
        "MyEnvironmentsPickerSheet.kt" to 1,
        "NotecardReaderSheet.kt" to 3,
        "NotificationsAndConnectionSettingsSection.kt" to 2,
        "ObjectBuySheet.kt" to 2,
        "ObjectInspectorCards.kt" to 9,
        "OfflineCompanionHubScreen.kt" to 2,
        "OfflineGridCards.kt" to 4,
        "OfflineInventoryTab.kt" to 2,
        "OfflineOutboxUi.kt" to 4,
        "OfflineTravelJournalTab.kt" to 2,
        "OutfitBomDialogs.kt" to 2,
        "ParcelAdminScreen.kt" to 2,
        "ParcelBanDurationDialog.kt" to 2,
        "PhototoolsDrawer.kt" to 2,
        "PhototoolsLookTab.kt" to 1,
        "PlacesDrawerTileGrid.kt" to 1,
        "PlacesHomeActionsBar.kt" to 2,
        "PlacesLandmarkCardHeader.kt" to 1,
        "PoserDrawer.kt" to 9,
        "PresenceAndLogsUi.kt" to 1,
        "ProfileExtrasSupport.kt" to 1,
        "ProfileInventoryTexturePicker.kt" to 1,
        "ProfileScreen.kt" to 2,
        "ProfileSocialSheets.kt" to 2,
        "QuickPrefsDrawer.kt" to 1,
        "ReportAbuseDialog.kt" to 1,
        "RoleplayStudioUi.kt" to 1,
        "RoutinesAndRulesScreen.kt" to 1,
        "SettingsThemeStyle.kt" to 1,
        "SharedMultiGridCacheComponents.kt" to 2,
        "SnapshotPreviewSheet.kt" to 1,
        "SoundScreen.kt" to 13,
        "SystemDialogSheetHost.kt" to 4,
        "VoiceUi.kt" to 3,
        "WardrobeLayerPickerSheet.kt" to 3,
        "WorldCameraControlsSheet.kt" to 1,
        "WorldChatBar.kt" to 1,
        "WorldGesturesSheet.kt" to 1,
        "WorldMapLandmarksPanel.kt" to 2,
        "WorldMapLegendSheet.kt" to 1,
        "WorldMapPhotoMemorySheet.kt" to 1,
        "WorldMapSimInfoCard.kt" to 3,
        "WorldOverlaySheetHost.kt" to 1,
        "WorldTouchCockpit.kt" to 7,
        "WorldWornHudSheets.kt" to 2,
        "WornHudPanel.kt" to 12,
        "components/AdaptiveActionBarPrimitives.kt" to 1,
        "components/BlockKeypad.kt" to 1,
        "components/StatePrimitives.kt" to 1,
        "components/TranscriptAutoScroll.kt" to 1,
        "crystal/TeleportModalSheet.kt" to 7,
        "logo/LinkpointLogo.kt" to 1,
        "poser/PoseCaptureDialog.kt" to 4,
        "qr/QrPairingSheet.kt" to 1,
        "widgets/PresenceGlanceWidget.kt" to 3,
    )

    private val rawSnackbarHostExemptFiles = setOf(
        "components/UndoSnackbar.kt",
    )

    /**
     * Shared core chrome wrapper files that legitimately wrap raw Material 3 `Surface` and
     * `BorderStroke` primitives and are therefore exempt from screen-level ratchets.
     */
    private val coreChromeWrapperFiles = setOf(
        "components/ThemedControls.kt",
        "components/ThemedControlStateTokens.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedBottomSheet.kt",
        "components/UndoSnackbar.kt",
        "components/ThemedDialog.kt",
    )

    /**
     * Core chrome wrapper files permitted to call raw Material 3 `HorizontalDivider` /
     * `VerticalDivider`.
     */
    private val coreDividerWrapperFiles = setOf(
        "components/ThemedControls.kt",
    )

    /**
     * Ratcheted legacy allowlist of UI files outside [coreChromeWrapperFiles] that still call raw
     * `Surface(` (including inline shapes, indirect shape variables, and default-shape calls),
     * mapped to their exact observed occurrence count. Migrate these incrementally to
     * `ThemedSurface`, `ThemedCard`, or `ThemedInlineStatusBanner` and lower/remove entries as
     * files are migrated.
     */
    private val legacyRawSurfaceAllowlist = emptyMap<String, Int>()

    /**
     * Ratcheted legacy allowlist of UI files outside [coreChromeWrapperFiles] that still construct
     * raw `BorderStroke(` instances, mapped to their exact observed occurrence count. Migrate
     * incrementally to `ThemedSurface` / `ThemedCard` / `LocalLinkpointLook.current` border tokens
     * and lower/remove entries as files are migrated.
     */
    private val legacyBorderStrokeAllowlist = emptyMap<String, Int>()

    /**
     * Ratcheted legacy allowlist of UI files outside [coreChromeWrapperFiles] that still invoke
     * raw `Modifier.border(` directly, mapped to their exact observed occurrence count. Migrate
     * incrementally to `ThemedSurface`, `ThemedCard`, or `LocalLinkpointLook.current.borderStroke`
     * and lower/remove entries as files are migrated.
     */
    private val legacyModifierBorderAllowlist = emptyMap<String, Int>()

    /**
     * Ratcheted legacy allowlist of UI files that still specify non-zero `shadowElevation = <N>.dp`
     * literals directly (`0.dp` resets remain permitted for flat theme packs).
     */
    private val legacyShadowElevationLiteralAllowlist = emptyMap<String, Int>()

    /**
     * Ratcheted legacy allowlist of UI files that still specify non-zero `tonalElevation = <N>.dp`
     * literals directly (`0.dp` resets remain permitted for flat theme packs).
     */
    private val legacyTonalElevationLiteralAllowlist = emptyMap<String, Int>()

    /**
     * Zero-growth legacy allowlist of UI files that still invoke raw `.navigationBarsPadding()`,
     * `.statusBarsPadding()`, or `.systemBarsPadding()` instead of `safeBottomBarPadding()` /
     * `safeTopBarPadding()`. All UI files have been migrated; no exemptions remain.
     */
    private val legacyRawSafeAreaInsetAllowlist = emptyMap<String, Int>()

    private val literalCornerRadiusCallRegex = Regex(
        """\bCornerRadius\s*\([^)]*\b\d+(?:\.\d+)?\.dp\.toPx\s*\(\s*\)""",
    )

    /**
     * Ratcheted legacy allowlist of UI files that still pass literal `<n>.dp.toPx()` arguments to
     * Canvas `CornerRadius(...)` instead of reading `LocalLinkpointLayout.current` corner tokens
     * (which breaks sharp `0.dp` packs such as Metro, Windows 95, Swiss Grid, and Brutalist).
     */
    private val legacyLiteralCornerRadiusAllowlist = mapOf(
        "ControllerMappingDiagram.kt" to 1,
    )

    private val rawDialogExemptFiles = setOf(
        "components/ThemedDialog.kt",
        "components/AccessibleModalOverlayHost.kt",
    )

    private val rawDropdownMenuExemptFiles = setOf(
        "components/ThemedControls.kt",
    )

    /**
     * Shared UI wrapper files that legitimately delegate to raw Material 3 interactive,
     * container, modal, snackbar, or progress primitives.
     */
    private val rawMaterial3ControlExemptFiles = setOf(
        "components/ThemedControls.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedBottomSheet.kt",
        "components/UndoSnackbar.kt",
    )

    /**
     * Narrow, documented allowlists for legitimate circular geometry:
     * - Geometric viewport optics (`VirtualTouchJoystick.kt`, `WorldRadialPieMenu.kt`,
     *   `WorldViewportLabelsAndReticle.kt`)
     * - Skin-native circular controls & shells (`components/LiquidGlassShaders.kt`,
     *   `components/SkinNativeControls.kt`, `ClassicAppShells.kt`, `FloaterWindowFrame.kt`,
     *   `components/DesktopChromeControls.kt`, `WorldChatBarSupport.kt`)
     *
     * No structural `ThemedClickableSurface`, `Surface`, or `ThemedSurface` CircleShape
     * exemptions remain.
     */
    private val circularClickableSurfaceAllowlist = emptySet<String>()
    private val circularSurfaceAllowlist = emptySet<String>()
    private val circularThemedSurfaceAllowlist = emptyMap<String, Int>()

    /**
     * Ratcheted per-file count caps for legitimate circular [Box] usages in geometric optics and
     * skin-native controls only. Zero non-shell UI screens may appear here.
     */
    private val circularBoxAllowlist = mapOf(
        // Geometric viewport optics (2 files)
        "WorldRadialPieMenu.kt" to 1,
        "WorldViewportLabelsAndReticle.kt" to 2,
        // Shell & skin-native circular controls
        "components/LiquidGlassShaders.kt" to 1,
        "components/SkinNativeControls.kt" to 12,
    )

    /**
     * Narrow allowlist for any non-comment, non-import [CircleShape] reference (including helper
     * functions and property assignments outside direct composable arguments). Restricted strictly
     * to the 3 geometric optics files and 4 shell / skin-native / core shape-inspection files.
     */
    private val circleShapeExpressionAllowlist = setOf(
        // Geometric viewport optics
        "VirtualTouchJoystick.kt",
        "WorldRadialPieMenu.kt",
        "WorldViewportLabelsAndReticle.kt",
        // Shell & skin-native circular controls / core shape-inspection utilities
        "WorldChatBarSupport.kt",
        "components/LiquidGlassShaders.kt",
        "components/SkinNativeControls.kt",
        "components/ThemedControls.kt",
    )

    private val drawRoundRectCallRegex = Regex("""(?<![A-Za-z0-9_])drawRoundRect\s*\(""")
    private val chamferBranchContextRegex = Regex(
        """\b(?:HudOverlayCornerStyle\.(?:CHAMFER|ROUNDED)|CardStyle\.CHAMFER|isChamfered)\b""",
    )

    /**
     * Ratcheted per-file count caps for non-HUD/non-card `drawRoundRect` usages (layout preview
     * thumbnails, gamepad diagram, circular movement-pad schematic, vector microphone icon glyph,
     * skin-native shaders/controls, and segmented meter bars) that intentionally do not branch on
     * `CardStyle.CHAMFER` or `HudOverlayCornerStyle.CHAMFER`.
     */
    private val drawRoundRectNonChamferAllowlist = mapOf(
        "AppearancePicker.kt" to 23,
        "ControllerMappingDiagram.kt" to 1,
        "HudOverlayLayoutControls.kt" to 1,
        "components/LiquidGlassShaders.kt" to 9,
        "components/SegmentedMeter.kt" to 1,
        "components/SkinNativeControls.kt" to 10,
        "components/ThemedControls.kt" to 1,
    )

    private val dockedSheetAndCanonicalShellFiles = listOf(
        "SystemDialogSheetHost.kt",
        "WorldScreen.kt",
        "CanonicalPackShells.kt",
    )

    private fun readSourceLines(file: File): List<String> = file.readLines()

    private fun extractFunctionLines(lines: List<String>, signaturePrefix: String): List<Pair<Int, String>> {
        val startIdx = lines.indexOfFirst { it.trimStart().startsWith(signaturePrefix) }
        if (startIdx < 0) return emptyList()
        val result = mutableListOf<Pair<Int, String>>()
        var braceDepth = 0
        var sawBodyStart = false
        for (i in startIdx until lines.size) {
            val line = lines[i]
            result += (i + 1) to line
            for (ch in line) {
                if (ch == '{') {
                    braceDepth++
                    sawBodyStart = true
                } else if (ch == '}') {
                    braceDepth--
                }
            }
            if (sawBodyStart && braceDepth == 0) break
        }
        return result
    }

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

    private fun extractCallArgs(
        lines: List<String>,
        startLine: Int,
        startCol: Int,
        maxLines: Int = 60,
    ): String {
        val args = StringBuilder()
        var parenDepth = 0
        var started = false
        var skipLambdaBraceDepth = 0
        var lastNonWhitespaceChar: Char? = null
        var lineIdx = startLine
        var col = startCol
        loop@ while (lineIdx < lines.size && lineIdx < startLine + maxLines) {
            val cur = lines[lineIdx]
            val trimmed = cur.trim()
            if (lineIdx > startLine && (trimmed.startsWith("//") || trimmed.startsWith("*"))) {
                lineIdx++
                col = 0
                continue
            }
            while (col < cur.length) {
                val ch = cur[col]
                if (skipLambdaBraceDepth > 0) {
                    if (ch == '{') {
                        skipLambdaBraceDepth++
                    } else if (ch == '}') {
                        skipLambdaBraceDepth--
                    }
                    col++
                    continue
                }
                when (ch) {
                    '(' -> {
                        parenDepth++
                        started = true
                        if (parenDepth > 1) args.append(ch)
                    }

                    ')' -> {
                        parenDepth--
                        if (started && parenDepth == 0) break@loop
                        if (started) args.append(ch)
                    }

                    '{' if started && parenDepth == 1 && lastNonWhitespaceChar == '=' -> {
                        skipLambdaBraceDepth = 1
                    }

                    else -> {
                        if (started && parenDepth >= 1) {
                            args.append(ch)
                        }
                    }
                }
                if (started && !ch.isWhitespace()) {
                    lastNonWhitespaceChar = ch
                }
                col++
            }
            if (started && parenDepth >= 1 && skipLambdaBraceDepth == 0) {
                args.append(' ')
            }
            lineIdx++
            col = 0
        }
        return args.toString()
    }

    private fun findHardcodedColorViolations(
        relPath: String,
        lines: List<String>,
        allowFileExemption: Boolean = true,
    ): List<String> {
        if (allowFileExemption && relPath in rawBlackWhiteExemptFiles) return emptyList()
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (inlineColorExemptionRegex.find(line) != null) return@forEachIndexed
            if (rawBlackWhiteRegex.find(line) != null || rawHexColorRegex.find(line) != null) {
                violations += "$relPath:${idx + 1}: $trimmed"
            }
        }
        return violations
    }

    private fun findRoundedCornerPercentViolations(
        relPath: String,
        lines: List<String>,
        allowFileExemption: Boolean = true,
    ): List<String> {
        if (allowFileExemption && relPath in packBranchedShapeExemptFiles) return emptyList()
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            var match = roundedCornerShapeCallRegex.find(line)
            while (match != null) {
                val topLevelArgs = extractTopLevelCallArgs(lines, idx, match.range.first, maxLines = 12)
                val hasNamedPercent = roundedCornerPercentNamedParamRegex.find(topLevelArgs) != null
                val hasIntPercentArg = topLevelArgs.split(',').any { rawArg ->
                    val arg = rawArg.trim()
                    arg.isNotEmpty() && roundedCornerIntPercentArgRegex.find(arg) != null
                }
                if (hasNamedPercent || hasIntPercentArg) {
                    violations += "$relPath:${idx + 1} (RoundedCornerShape percent): $trimmed"
                    break
                }
                match = match.next()
            }
        }
        return violations
    }

    private fun countCircularControlCalls(
        lines: List<String>,
        targetControl: String,
    ): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            var match = circleShapeGuardedControlRegex.find(line)
            while (match != null) {
                if (match.groupValues[1] == targetControl) {
                    val callArgs = extractCallArgs(lines, idx, match.range.first)
                    if (circleShapeRegex.find(callArgs) != null) {
                        hits += (idx + 1) to trimmed
                    }
                }
                match = match.next()
            }
        }
        return hits
    }

    private fun countCircularBoxCalls(lines: List<String>): List<Pair<Int, String>> = countCircularControlCalls(lines, "Box")

    private fun countCircularThemedSurfaceCalls(lines: List<String>): List<Pair<Int, String>> = countCircularControlCalls(lines, "ThemedSurface")

    private fun findAdHocCircleShapeViolations(
        relPath: String,
        lines: List<String>,
        allowFileAllowlist: Boolean = true,
        matchedAllowlistHits: MutableSet<Pair<String, String>>? = null,
        includeCircularBox: Boolean = true,
        includeCircularThemedSurface: Boolean = true,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            var match = circleShapeGuardedControlRegex.find(line)
            while (match != null) {
                val controlName = match.groupValues[1]
                if ((controlName == "Box" && !includeCircularBox) ||
                    (controlName == "ThemedSurface" && !includeCircularThemedSurface)
                ) {
                    match = match.next()
                    continue
                }
                val callArgs = extractCallArgs(lines, idx, match.range.first)
                if (circleShapeRegex.find(callArgs) != null) {
                    val isAllowed = allowFileAllowlist && when (controlName) {
                        "ThemedClickableSurface" -> relPath in circularClickableSurfaceAllowlist
                        "Surface" -> relPath in circularSurfaceAllowlist
                        "ThemedSurface" -> relPath in circularThemedSurfaceAllowlist
                        "Box" -> relPath in circularBoxAllowlist
                        else -> false
                    }
                    if (isAllowed) {
                        matchedAllowlistHits?.let { it += controlName to relPath }
                    } else {
                        violations += "$relPath:${idx + 1} ($controlName CircleShape): $trimmed"
                    }
                }
                match = match.next()
            }
        }
        return violations
    }

    /**
     * Catches any non-comment, non-import [CircleShape] reference in non-shell UI files, including
     * helper expressions or property assignments outside direct composable arguments (such as
     * `LoginHeaderStyle.PSP_XMB_DOT -> CircleShape` or `val dotShape = CircleShape`).
     */
    private fun findNonShellCircleShapeExpressionViolations(
        relPath: String,
        lines: List<String>,
        allowFileAllowlist: Boolean = true,
        matchedAllowlistFiles: MutableSet<String>? = null,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("import ")) {
                return@forEachIndexed
            }
            val codeBeforeInlineComment = trimmed.substringBefore("//")
            if (circleShapeRegex.find(codeBeforeInlineComment) != null) {
                if (allowFileAllowlist && relPath in circleShapeExpressionAllowlist) {
                    matchedAllowlistFiles?.add(relPath)
                } else {
                    violations += "$relPath:${idx + 1} (CircleShape expression): $trimmed"
                }
            }
        }
        return violations
    }

    private fun findRawMaterial3ControlViolations(
        relPath: String,
        lines: List<String>,
        allowFileExemption: Boolean = true,
    ): List<String> {
        if (allowFileExemption && relPath in rawMaterial3ControlExemptFiles) return emptyList()
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (declarationLineRegex.find(trimmed) != null) return@forEachIndexed
            var match = rawMaterial3ControlCallRegex.find(line)
            while (match != null) {
                violations += "$relPath:${idx + 1} (raw ${match.groupValues[1]}): $trimmed"
                match = match.next()
            }
        }
        return violations
    }

    @Test
    fun noThemedControlOrSurfaceUsesAdHocCircleShape() {
        val uiDir = resolveUiDir()
        val files = listUiKotlinFiles(uiDir).map { (relPath, file) ->
            relPath to readSourceLines(file)
        }
        val violations = mutableListOf<String>()
        val matchedAllowlistHits = mutableSetOf<Pair<String, String>>()
        val matchedExpressionAllowlistFiles = mutableSetOf<String>()

        for ((relPath, lines) in files) {
            violations += findAdHocCircleShapeViolations(
                relPath = relPath,
                lines = lines,
                matchedAllowlistHits = matchedAllowlistHits,
                includeCircularBox = true,
                includeCircularThemedSurface = true,
            )
            violations += findNonShellCircleShapeExpressionViolations(
                relPath = relPath,
                lines = lines,
                allowFileAllowlist = true,
                matchedAllowlistFiles = matchedExpressionAllowlistFiles,
            )
        }

        for (relPath in circleShapeExpressionAllowlist) {
            if (relPath !in matchedExpressionAllowlistFiles) {
                violations += "$relPath: stale circleShapeExpressionAllowlist entry " +
                    "(0 remaining CircleShape expressions; remove from allowlist)"
            }
        }

        for (relPath in circularClickableSurfaceAllowlist) {
            if (("ThemedClickableSurface" to relPath) !in matchedAllowlistHits) {
                violations += "$relPath: stale circularClickableSurfaceAllowlist entry " +
                    "(0 remaining ThemedClickableSurface CircleShape hits; remove from allowlist)"
            }
        }
        for (relPath in circularSurfaceAllowlist) {
            if (("Surface" to relPath) !in matchedAllowlistHits) {
                violations += "$relPath: stale circularSurfaceAllowlist entry " +
                    "(0 remaining Surface CircleShape hits; remove from allowlist)"
            }
        }

        violations += evaluateCountRatchetGuardrail(
            files = files,
            allowlist = circularThemedSurfaceAllowlist,
            allowlistName = "circularThemedSurfaceAllowlist",
            itemLabel = "ThemedSurface CircleShape",
            hitCounter = { _, lines -> countCircularThemedSurfaceCalls(lines) },
        )

        violations += evaluateCountRatchetGuardrail(
            files = files,
            allowlist = circularBoxAllowlist,
            allowlistName = "circularBoxAllowlist",
            itemLabel = "Box CircleShape",
            hitCounter = { _, lines -> countCircularBoxCalls(lines) },
        )

        assertTrue(
            "Found forbidden ad-hoc CircleShape arguments or modifiers on guarded themed controls, " +
                "Surface, or Box (use LocalLinkpointLook.current.buttonShape or badgeShape instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun findRawSafeAreaInsetCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            generateSequence(rawSafeAreaInsetRegex.find(line)) { it.next() }.forEach {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    private fun stripCommentsPreservingOffsets(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var blockCommentDepth = 0
        var inLineComment = false
        var inString = false
        var inRawString = false
        while (i < source.length) {
            val ch = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
            when {
                inLineComment -> {
                    if (ch == '\n') {
                        inLineComment = false
                        out.append('\n')
                    } else {
                        out.append(' ')
                    }
                    i++
                }

                blockCommentDepth > 0 -> {
                    if (ch == '/' && next == '*') {
                        blockCommentDepth++
                        out.append("  ")
                        i += 2
                    } else if (ch == '*' && next == '/') {
                        blockCommentDepth--
                        out.append("  ")
                        i += 2
                    } else {
                        out.append(if (ch == '\n') '\n' else ' ')
                        i++
                    }
                }

                inRawString -> {
                    if (ch == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"') {
                        inRawString = false
                        out.append("\"\"\"")
                        i += 3
                    } else {
                        out.append(ch)
                        i++
                    }
                }

                inString -> {
                    if (ch == '\\' && i + 1 < source.length) {
                        out.append(ch).append(next)
                        i += 2
                    } else {
                        if (ch == '"') inString = false
                        out.append(ch)
                        i++
                    }
                }

                ch == '/' && next == '/' -> {
                    inLineComment = true
                    out.append("  ")
                    i += 2
                }

                ch == '/' && next == '*' -> {
                    blockCommentDepth = 1
                    out.append("  ")
                    i += 2
                }

                ch == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    inRawString = true
                    out.append("\"\"\"")
                    i += 3
                }

                ch == '"' -> {
                    inString = true
                    out.append(ch)
                    i++
                }

                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun findBalancedParenCallRanges(
        code: String,
        callStartRegex: Regex,
    ): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        generateSequence(callStartRegex.find(code)) { it.next() }.forEach { match ->
            var depth = 0
            var inString = false
            var idx = match.range.last
            while (idx < code.length) {
                val ch = code[idx]
                if (inString) {
                    if (ch == '\\' && idx + 1 < code.length) {
                        idx += 2
                        continue
                    }
                    if (ch == '"') inString = false
                } else {
                    when (ch) {
                        '"' -> inString = true

                        '(' -> depth++

                        ')' -> {
                            depth--
                            if (depth == 0) {
                                ranges += match.range.first..idx
                                break
                            }
                        }
                    }
                }
                idx++
            }
        }
        return ranges
    }

    private fun lineIndexForOffset(
        lineStartOffsets: IntArray,
        offset: Int,
    ): Int {
        var lo = 0
        var hi = lineStartOffsets.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lineStartOffsets[mid] <= offset) {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return hi.coerceAtLeast(0)
    }

    private fun findMidAlphaContainerFillViolations(
        relPath: String,
        lines: List<String>,
        allowInlineExemption: Boolean = relPath in verifiedContainerAlphaExemptionFiles,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val borderRanges = findBalancedParenCallRanges(code, borderLineRegex)
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(semanticContainerCopyAlphaRegex.find(code)) { it.next() }.forEach { match ->
            val alpha = match.groupValues[1].toFloatOrNull() ?: return@forEach
            if (alpha <= 0.0f || alpha >= 1.0f) return@forEach
            if (borderRanges.any { match.range.first in it }) return@forEach

            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val endLineIdx = lineIndexForOffset(lineStartOffsets, match.range.last)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach
            if (isInsideBorderVariableDeclaration(lines, startLineIdx)) return@forEach
            val hasExemption = allowInlineExemption && (startLineIdx..endLineIdx).any { lineIdx ->
                inlineContainerAlphaExemptionRegex.find(lines[lineIdx]) != null
            }
            if (hasExemption) return@forEach

            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    @Test
    fun noUiScreenUsesMidAlphaContainerFills() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        val activeAllowlistedExemptions = mutableSetOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val lines = readSourceLines(file)
            violations += findMidAlphaContainerFillViolations(relPath, lines)
            if (relPath in verifiedContainerAlphaExemptionFiles &&
                findMidAlphaContainerFillViolations(relPath, lines, allowInlineExemption = false).isNotEmpty()
            ) {
                activeAllowlistedExemptions += relPath
            }
        }

        val staleAllowlistEntries = (verifiedContainerAlphaExemptionFiles - activeAllowlistedExemptions).sorted()
        assertTrue(
            "Found stale entries in verifiedContainerAlphaExemptionFiles that no longer need " +
                "guardrail-allow-container-alpha exemptions; remove them to lock in progress:\n" +
                staleAllowlistEntries.joinToString("\n"),
            staleAllowlistEntries.isEmpty(),
        )

        assertTrue(
            "Found forbidden translucent (> 0.0f and < 1.0f) *Container.copy(alpha = ...) fills under viewer/ui/ " +
                "(use cs.opaqueContainerColors(...) for high-emphasis HUD/banner surfaces or cs.subtleContainerTint(...) " +
                "for subtle selection tints; blanket '// guardrail-allow-container-alpha: <reason>' comments are only " +
                "permitted for verified entries in verifiedContainerAlphaExemptionFiles):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun findSubFloorHudSurfaceFillViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val borderRanges = findBalancedParenCallRanges(code, borderLineRegex)
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(hudOverlaySurfaceCopyAlphaRegex.find(code)) { it.next() }.forEach { match ->
            val alpha = match.groupValues[1].toFloatOrNull() ?: return@forEach
            if (alpha <= 0.0f || alpha >= 1.0f) return@forEach
            if (borderRanges.any { match.range.first in it }) return@forEach

            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach
            if (isInsideBorderVariableDeclaration(lines, startLineIdx)) return@forEach

            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        generateSequence(hudOverlaySurfaceTokenCopyAlphaRegex.find(code)) { it.next() }.forEach { match ->
            if (borderRanges.any { match.range.first in it }) return@forEach

            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach
            if (isInsideBorderVariableDeclaration(lines, startLineIdx)) return@forEach

            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    @Test
    fun noUiScreenUsesSubFloorHudSurfaceFills() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        val staleAllowlistEntries = mutableListOf<String>()
        val observedFiles = mutableSetOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            observedFiles += relPath
            val fileViolations = findSubFloorHudSurfaceFillViolations(relPath, readSourceLines(file))
            val expectedCount = decorativeOrGlassGatedSurfaceFillCounts[relPath]
            if (expectedCount == null) {
                violations += fileViolations
            } else {
                if (fileViolations.size > expectedCount) {
                    violations += "$relPath exceeded decorative/glass-gated surface fill count ($expectedCount -> ${fileViolations.size}):"
                    violations += fileViolations
                } else if (fileViolations.size < expectedCount) {
                    staleAllowlistEntries += "$relPath (expected $expectedCount, actual ${fileViolations.size})"
                }
            }
        }

        for (relPath in decorativeOrGlassGatedSurfaceFillCounts.keys.sorted()) {
            if (relPath !in observedFiles) {
                staleAllowlistEntries += "$relPath (file removed)"
            }
        }

        assertTrue(
            "Found stale entries in decorativeOrGlassGatedSurfaceFillCounts; lower or remove them to lock in progress:\n" +
                staleAllowlistEntries.joinToString("\n"),
            staleAllowlistEntries.isEmpty(),
        )

        assertTrue(
            "Found hardcoded translucent surface/surfaceContainer/surfaceContainerLowest/surfaceContainerLow/" +
                "surfaceContainerHigh/surfaceContainerHighest .copy(alpha = ...) fills (< 1.0f) or raw " +
                "look.hudOverlaySurfaceAlpha/look.hudMacroStripSurfaceAlpha copies under viewer/ui/ " +
                "(use cs.hudOverlaySurface(look), cs.hudDisabledOverlaySurface(look), or " +
                "look.hudBannerSurfaceAlpha on floating overlays so Brutalist mode resolves to opaque 1.0f " +
                "and non-Brutalist packs preserve >= 4.5:1 WCAG 2.1 AA contrast across all 128 canonical " +
                "palette modes):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun subFloorHudSurfaceGuardrailRejectsUnguardedFillsAndAllowsSafeUsages() {
        val sampleLines = listOf(
            "val a = cs.surface.copy(alpha = 0.90f)",
            "val b = cs.surfaceContainer.copy(alpha = 0.92f)",
            "val c = cs.surfaceContainerLow.copy(alpha = 0.85f)",
            "val d = cs.surfaceContainerHigh.copy(alpha = 0.94f)",
            "val e = cs.hudOverlaySurface(look)",
            "val f = cs.surfaceContainer.copy(alpha = 0.95f)",
            "val g = cs.surface.copy(alpha = 1.0f)",
            "val h = cs.surface.copy(alpha = 0f)",
            "val i = BorderStroke(1.dp, cs.surfaceContainer.copy(alpha = 0.5f))",
            "val j = Modifier.border(1.dp, cs.surface.copy(alpha = 0.6f))",
            "val borderColor = cs.surfaceContainerHigh.copy(alpha = 0.5f)",
            "",
            "// cs.surfaceContainer.copy(alpha = 0.92f) in comment",
            "val k = cs.surfaceContainer.copy(",
            "    alpha = 0.92f,",
            ")",
            "/*",
            "val l = cs.surfaceContainerHigh.copy(",
            "    alpha = 0.90f,",
            ")",
            "*/",
            "val m = cs.surfaceContainerLowest.copy(alpha = 0.88f)",
            "val n = cs.surfaceContainerHighest.copy(alpha = 0.72f)",
            "val o = cs.surfaceContainer.copy(alpha = 0.97f)",
            "val p = cs.surfaceContainer.copy(alpha = look.hudMacroStripSurfaceAlpha)",
            "val q = cs.surfaceContainerHigh.copy(alpha = look.hudOverlaySurfaceAlpha)",
            "val r = cs.hudDisabledOverlaySurface(look)",
            "val s = cs.hudOverlaySurface(look, baseColor = cs.surfaceContainerLowest)",
        )
        val violations = findSubFloorHudSurfaceFillViolations("SampleOverlay.kt", sampleLines)
        assertEquals(
            "Expected exactly 11 hardcoded translucent or raw-token surface fill violations, got: $violations",
            listOf(
                "SampleOverlay.kt:1: val a = cs.surface.copy(alpha = 0.90f)",
                "SampleOverlay.kt:2: val b = cs.surfaceContainer.copy(alpha = 0.92f)",
                "SampleOverlay.kt:3: val c = cs.surfaceContainerLow.copy(alpha = 0.85f)",
                "SampleOverlay.kt:4: val d = cs.surfaceContainerHigh.copy(alpha = 0.94f)",
                "SampleOverlay.kt:6: val f = cs.surfaceContainer.copy(alpha = 0.95f)",
                "SampleOverlay.kt:14: val k = cs.surfaceContainer.copy(",
                "SampleOverlay.kt:22: val m = cs.surfaceContainerLowest.copy(alpha = 0.88f)",
                "SampleOverlay.kt:23: val n = cs.surfaceContainerHighest.copy(alpha = 0.72f)",
                "SampleOverlay.kt:24: val o = cs.surfaceContainer.copy(alpha = 0.97f)",
                "SampleOverlay.kt:25: val p = cs.surfaceContainer.copy(alpha = look.hudMacroStripSurfaceAlpha)",
                "SampleOverlay.kt:26: val q = cs.surfaceContainerHigh.copy(alpha = look.hudOverlaySurfaceAlpha)",
            ),
            violations,
        )
    }

    private val liveHudOverlayFileRegex = Regex(
        """^(?:World.*|.*(?:Hud|Overlay).*|GroupsActiveTitleBanner\.kt|PrivacyShieldBanner\.kt|VirtualTouchJoystick\.kt|VoiceActionCoordinator\.kt)$""",
    )
    private val modifierAlphaInlineArgRegex = Regex("""\.alpha\s*\(([^()]*+(?:\([^()]*\)[^()]*)*)\)""")

    private fun isLiveHudOverlayFile(relPath: String): Boolean = '/' !in relPath && liveHudOverlayFileRegex.matches(relPath)

    private fun isVerifiedTransientAlphaAnimation(
        code: String,
        argExpr: String,
    ): Boolean {
        if (!simpleIdentifierRegex.matches(argExpr)) return false
        val candidates = linkedSetOf(argExpr)
        val aliasRegex = Regex("""\bval\s+${Regex.escape(argExpr)}\s*=\s*if\s*\([^)]*\)\s*1(?:\.0+)?[fF]?\s*else\s+([A-Za-z_][A-Za-z0-9_]*)""")
        aliasRegex.find(code)?.groupValues?.getOrNull(1)?.let { candidates += it }
        for (candidate in candidates) {
            val animDeclRegex = Regex("""\bval\s+${Regex.escape(candidate)}\s+by\s+animateFloatAsState\s*\(([^()]*+(?:\([^()]*\)[^()]*)*)\)""")
            generateSequence(animDeclRegex.find(code)) { it.next() }.forEach { match ->
                val animArgs = match.groupValues[1]
                val targetValueRegex = Regex("""\btargetValue\s*=\s*([^,\n()]*+(?:\([^()]*\)[^,\n()]*)*)""")
                val firstArgRegex = Regex("""^\s*([^,\n()]*+(?:\([^()]*\)[^,\n()]*)*)""")
                val targetExpr = targetValueRegex.find(animArgs)?.groupValues?.getOrNull(1)
                    ?: firstArgRegex.find(animArgs)?.groupValues?.getOrNull(1)
                    ?: ""
                val hasSteadyStateSubOneTarget = generateSequence(floatLiteralRegex.find(targetExpr)) { it.next() }
                    .mapNotNull { it.groupValues[1].toFloatOrNull() }
                    .any { it > 0.0f && it < 1.0f }
                if (!hasSteadyStateSubOneTarget) {
                    return true
                }
            }
        }
        return false
    }

    private fun findLiveHudContainerAlphaViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()
        generateSequence(modifierAlphaInlineArgRegex.find(code)) { it.next() }.forEach { match ->
            val rawArg = match.groupValues[1].trim()
            val literalAlpha = rawArg.removeSuffix("f").removeSuffix("F").toFloatOrNull()
            if (literalAlpha != null && literalAlpha >= 1.0f) return@forEach
            if (isVerifiedTransientAlphaAnimation(code, rawArg)) return@forEach

            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach
            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    @Test
    fun midAlphaContainerGuardrailRejectsUnguardedFillsAndAllowsSafeOrExemptedUsages() {
        val sampleLines = listOf(
            "val a = cs.primaryContainer.copy(alpha = 0.35f)",
            "val b = cs.secondaryContainer.copy(alpha = 0.6f)",
            "val c = cs.tertiaryContainer.copy(alpha = 0.45f)",
            "val d = cs.errorContainer.copy(alpha = 0.70f)",
            "val e = cs.primaryContainer.copy(alpha = 0.50f) // guardrail-allow-container-alpha:",
            "val f = cs.primaryContainer.copy(alpha = 0.22f)",
            "val g = cs.primaryContainer.copy(alpha = 0.16f)",
            "val h = cs.primaryContainer.copy(alpha = 1.0f)",
            "val i = cs.primaryContainer.copy(alpha = 0.92f) // guardrail-allow-container-alpha: near-opaque HUD overlay",
            "val j = BorderStroke(1.dp, cs.primaryContainer.copy(alpha = 0.4f))",
            "// cs.primaryContainer.copy(alpha = 0.55f) in comment",
            "val k = cs.primaryContainer.copy(",
            "    alpha = 0.72f,",
            ")",
            "val l = cs.tertiaryContainer.copy(",
            "    alpha = 0.85f, // guardrail-allow-container-alpha:",
            ")",
            "val m = cs.secondaryContainer.copy(",
            "    alpha = 0.88f, // guardrail-allow-container-alpha: near-opaque HUD overlay",
            ")",
            "val n = cs.errorContainer.copy( // guardrail-allow-container-alpha: near-opaque HUD overlay",
            "    alpha = 0.90f,",
            ")",
            "val o = BorderStroke(",
            "    1.dp,",
            "    if (active) {",
            "        cs.primaryContainer.copy(",
            "            alpha = 0.5f,",
            "        )",
            "    } else {",
            "        cs.outlineVariant.copy(alpha = 0.5f)",
            "    },",
            ")",
            "val p = Modifier.border(",
            "    1.dp,",
            "    cs.secondaryContainer.copy(",
            "        alpha = 0.6f,",
            "    ),",
            ")",
            "/*",
            "val q = cs.primaryContainer.copy(",
            "    alpha = 0.55f,",
            ")",
            "*/",
        )
        val unallowlistedViolations = findMidAlphaContainerFillViolations("SampleScreen.kt", sampleLines)
        assertEquals(
            "Expected non-allowlisted files to reject blanket guardrail-allow-container-alpha exemptions as well as unguarded fills, got: $unallowlistedViolations",
            listOf(
                "SampleScreen.kt:1: val a = cs.primaryContainer.copy(alpha = 0.35f)",
                "SampleScreen.kt:2: val b = cs.secondaryContainer.copy(alpha = 0.6f)",
                "SampleScreen.kt:3: val c = cs.tertiaryContainer.copy(alpha = 0.45f)",
                "SampleScreen.kt:4: val d = cs.errorContainer.copy(alpha = 0.70f)",
                "SampleScreen.kt:5: val e = cs.primaryContainer.copy(alpha = 0.50f) // guardrail-allow-container-alpha:",
                "SampleScreen.kt:6: val f = cs.primaryContainer.copy(alpha = 0.22f)",
                "SampleScreen.kt:7: val g = cs.primaryContainer.copy(alpha = 0.16f)",
                "SampleScreen.kt:9: val i = cs.primaryContainer.copy(alpha = 0.92f) // guardrail-allow-container-alpha: near-opaque HUD overlay",
                "SampleScreen.kt:12: val k = cs.primaryContainer.copy(",
                "SampleScreen.kt:15: val l = cs.tertiaryContainer.copy(",
                "SampleScreen.kt:18: val m = cs.secondaryContainer.copy(",
                "SampleScreen.kt:21: val n = cs.errorContainer.copy( // guardrail-allow-container-alpha: near-opaque HUD overlay",
            ),
            unallowlistedViolations,
        )

        val allowlistedViolations = findMidAlphaContainerFillViolations(
            relPath = "LslScriptEditorDialog.kt",
            lines = sampleLines,
        )
        assertEquals(
            "Expected allowlisted files to permit documented guardrail-allow-container-alpha exemptions while still rejecting empty or unguarded fills, got: $allowlistedViolations",
            listOf(
                "LslScriptEditorDialog.kt:1: val a = cs.primaryContainer.copy(alpha = 0.35f)",
                "LslScriptEditorDialog.kt:2: val b = cs.secondaryContainer.copy(alpha = 0.6f)",
                "LslScriptEditorDialog.kt:3: val c = cs.tertiaryContainer.copy(alpha = 0.45f)",
                "LslScriptEditorDialog.kt:4: val d = cs.errorContainer.copy(alpha = 0.70f)",
                "LslScriptEditorDialog.kt:5: val e = cs.primaryContainer.copy(alpha = 0.50f) // guardrail-allow-container-alpha:",
                "LslScriptEditorDialog.kt:6: val f = cs.primaryContainer.copy(alpha = 0.22f)",
                "LslScriptEditorDialog.kt:7: val g = cs.primaryContainer.copy(alpha = 0.16f)",
                "LslScriptEditorDialog.kt:12: val k = cs.primaryContainer.copy(",
                "LslScriptEditorDialog.kt:15: val l = cs.tertiaryContainer.copy(",
            ),
            allowlistedViolations,
        )
    }

    private fun isInsideBorderVariableDeclaration(
        lines: List<String>,
        startLineIdx: Int,
    ): Boolean {
        if (borderAssignmentLineRegex.find(lines[startLineIdx]) != null) return true
        val lookbackStart = (startLineIdx - 6).coerceAtLeast(0)
        for (idx in startLineIdx - 1 downTo lookbackStart) {
            val trimmed = lines[idx].trim()
            if (trimmed.isEmpty() || trimmed == "}") break
            if (borderAssignmentLineRegex.find(trimmed) != null) return true
        }
        return false
    }

    private fun findSelfTintedSemanticFillViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        if (relPath in selfTintedSemanticFillHelperExemptFiles) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val borderRanges = findBalancedParenCallRanges(code, borderLineRegex)
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(selfTintedSemanticFillRegex.find(code)) { it.next() }.forEach { match ->
            val alpha = match.groupValues[1].toFloatOrNull() ?: return@forEach
            if (alpha >= 1.0f) return@forEach
            if (borderRanges.any { match.range.first in it }) return@forEach

            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val endLineIdx = lineIndexForOffset(lineStartOffsets, match.range.last)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach
            if (iconTintAssignmentLineRegex.find(lines[startLineIdx]) != null) return@forEach
            if (isInsideBorderVariableDeclaration(lines, startLineIdx)) return@forEach

            val hasExemption = (startLineIdx..endLineIdx).any { lineIdx ->
                inlineSelfTintedFillExemptionRegex.find(lines[lineIdx]) != null
            }
            if (hasExemption) return@forEach

            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    @Test
    fun noUiScreenUsesUnguardedSelfTintedSemanticFills() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        val matchedLegacyFiles = mutableSetOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val fileViolations = findSelfTintedSemanticFillViolations(relPath, readSourceLines(file))
            if (relPath in legacySelfTintedSemanticFillExemptFiles) {
                if (fileViolations.isNotEmpty()) {
                    matchedLegacyFiles += relPath
                }
            } else {
                violations += fileViolations
            }
        }

        val staleLegacyFiles = (legacySelfTintedSemanticFillExemptFiles - matchedLegacyFiles).sorted()
        assertTrue(
            "Found unguarded raw .copy(alpha = ...) self-tinted semantic fills (lp.ok, lp.warn, cs.error) " +
                "under viewer/ui/ (route through AccessibleControlsDefaults.resolveStatusBadgeColors / " +
                "resolveTintedSurfaceColors, ThemedStatusBadge, or add a documented " +
                "'// guardrail-allow-self-tinted-fill: <reason>' exemption):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
        assertTrue(
            "Stale entries in legacySelfTintedSemanticFillExemptFiles (remove migrated files to ratchet): " +
                staleLegacyFiles.joinToString(", "),
            staleLegacyFiles.isEmpty(),
        )
    }

    @Test
    fun selfTintedSemanticFillGuardrailRejectsUnguardedFillsAndAllowsSafeOrExemptedUsages() {
        val sampleLines = listOf(
            "val a = lp.ok.copy(alpha = 0.14f)",
            "val b = lp.warn.copy(alpha = 0.22f)",
            "val c = cs.error.copy(alpha = 0.16f)",
            "val d = lp.warn.copy(alpha = 0.14f) // guardrail-allow-self-tinted-fill:",
            "val e = lp.ok.copy(alpha = 1.0f)",
            "val f = lp.warn.copy(alpha = 0.14f) // guardrail-allow-self-tinted-fill: custom canvas tint",
            "val g = BorderStroke(1.dp, cs.error.copy(alpha = 0.45f))",
            "val h = Modifier.border(1.dp, lp.warn.copy(alpha = 0.55f))",
            "val borderColor = if (ok) lp.ok.copy(alpha = 0.5f) else cs.outlineVariant",
            "val statusBorder = when {",
            "    isError -> cs.error.copy(alpha = 0.45f)",
            "    else -> cs.outlineVariant",
            "}",
            "Icon(imageVector = Icons.Filled.Error, contentDescription = null, tint = cs.error.copy(alpha = 0.8f))",
            "// lp.ok.copy(alpha = 0.14f) in comment",
            "val i = cs.error.copy(",
            "    alpha = 0.14f,",
            ")",
            "val j = lp.ok.copy( // guardrail-allow-self-tinted-fill: explicit composited contrast",
            "    alpha = 0.16f,",
            ")",
            "/*",
            "val k = lp.warn.copy(alpha = 0.18f)",
            "*/",
        )
        val violations = findSelfTintedSemanticFillViolations("SampleScreen.kt", sampleLines)
        assertEquals(
            "Expected exactly 5 unexempted self-tinted semantic fill violations, got: $violations",
            listOf(
                "SampleScreen.kt:1: val a = lp.ok.copy(alpha = 0.14f)",
                "SampleScreen.kt:2: val b = lp.warn.copy(alpha = 0.22f)",
                "SampleScreen.kt:3: val c = cs.error.copy(alpha = 0.16f)",
                "SampleScreen.kt:4: val d = lp.warn.copy(alpha = 0.14f) // guardrail-allow-self-tinted-fill:",
                "SampleScreen.kt:16: val i = cs.error.copy(",
            ),
            violations,
        )
        assertEquals(
            "Shared contrast helper file should be exempt",
            emptyList<String>(),
            findSelfTintedSemanticFillViolations("components/AccessibleControls.kt", sampleLines),
        )
    }

    private fun countRawSurfaceCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            if (declarationLineRegex.find(trimmed) != null) return@forEachIndexed
            generateSequence(rawSurfaceCallRegex.find(line)) { it.next() }.forEach {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    private fun countBorderStrokeCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            if (declarationLineRegex.find(trimmed) != null) return@forEachIndexed
            generateSequence(rawBorderStrokeCallRegex.find(line)) { it.next() }.forEach {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    private fun isTokenizedLookBorderCall(
        lines: List<String>,
        lineIdx: Int,
        match: MatchResult,
    ): Boolean {
        val line = lines[lineIdx]
        val afterOpenParen = line.substring(match.range.last + 1)
        if (tokenizedLookBorderDirectArgRegex.containsMatchIn(afterOpenParen)) {
            return true
        }
        val firstIdentArg = modifierBorderFirstIdentifierArgRegex.find(afterOpenParen)?.groupValues?.get(1)
            ?: return false
        val startLine = maxOf(0, lineIdx - 2)
        val prefixBuilder = StringBuilder()
        for (i in startLine until lineIdx) {
            prefixBuilder.append(lines[i]).append('\n')
        }
        prefixBuilder.append(line.substring(0, match.range.first))
        val letMatch = tokenizedLookBorderLetPrefixRegex.find(prefixBuilder.toString()) ?: return false
        val lambdaParam = letMatch.groupValues[1].ifEmpty { "it" }
        return firstIdentArg == lambdaParam
    }

    private fun countModifierBorderCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            if (declarationLineRegex.find(trimmed) != null) return@forEachIndexed
            generateSequence(rawModifierBorderCallRegex.find(line)) { it.next() }.forEach { match ->
                if (!isTokenizedLookBorderCall(lines, idx, match)) {
                    hits += (idx + 1) to trimmed
                }
            }
        }
        return hits
    }

    private fun countRawDividerCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            if (declarationLineRegex.find(trimmed) != null) return@forEachIndexed
            generateSequence(rawDividerCallRegex.find(line)) { it.next() }.forEach {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    private fun countNonZeroElevationLiterals(
        lines: List<String>,
        regex: Regex,
    ): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            generateSequence(regex.find(line)) { it.next() }.forEach { match ->
                val value = match.groupValues[1].toDoubleOrNull() ?: 0.0
                if (value > 0.0) {
                    hits += (idx + 1) to trimmed
                }
            }
        }
        return hits
    }

    private fun countNonZeroShadowElevationCalls(lines: List<String>): List<Pair<Int, String>> = countNonZeroElevationLiterals(lines, shadowElevationLiteralRegex)

    private fun countNonZeroTonalElevationCalls(lines: List<String>): List<Pair<Int, String>> = countNonZeroElevationLiterals(lines, tonalElevationLiteralRegex)

    private fun evaluateCountRatchetGuardrail(
        files: List<Pair<String, List<String>>>,
        allowlist: Map<String, Int>,
        allowlistName: String,
        itemLabel: String,
        wrappers: Set<String> = emptySet(),
        wrappersName: String? = null,
        hitCounter: (relPath: String, lines: List<String>) -> List<Pair<Int, String>>,
    ): List<String> {
        val violations = mutableListOf<String>()
        val observedCounts = mutableMapOf<String, Int>()
        val seenFiles = mutableSetOf<String>()

        for ((relPath, lines) in files) {
            seenFiles += relPath
            if (relPath in wrappers) continue
            val hits = hitCounter(relPath, lines)
            if (hits.isEmpty()) continue
            observedCounts[relPath] = hits.size
            val ceiling = allowlist[relPath]
            if (ceiling == null) {
                for ((lineNo, trimmed) in hits) {
                    violations += "$relPath:$lineNo (unlisted $itemLabel): $trimmed"
                }
            } else if (hits.size > ceiling) {
                violations += "$relPath: $itemLabel count grew from ceiling $ceiling to ${hits.size}"
            }
        }

        if (wrappersName != null) {
            for (wrapperPath in wrappers) {
                if (wrapperPath !in seenFiles) {
                    violations += "$wrapperPath: stale $wrappersName entry (file not found under viewer/ui/)"
                }
            }
        }

        for ((relPath, ceiling) in allowlist) {
            val actual = observedCounts[relPath] ?: 0
            if (actual == 0) {
                violations += "$relPath: stale $allowlistName entry " +
                    "(0 remaining ${itemLabel}s; remove from allowlist, ceiling was $ceiling)"
            } else if (actual < ceiling) {
                violations += "$relPath: over-sized $allowlistName cap " +
                    "(actual $actual < ceiling $ceiling; ratchet cap down)"
            }
        }

        return violations
    }

    private fun countLiteralCornerRadiusCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            if (declarationLineRegex.find(trimmed) != null) return@forEachIndexed
            generateSequence(literalCornerRadiusCallRegex.find(line)) { it.next() }.forEach {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    private fun evaluateLiteralCornerRadiusGuardrail(
        files: List<Pair<String, List<String>>>,
        allowlist: Map<String, Int>,
    ): List<String> = evaluateCountRatchetGuardrail(
        files = files,
        allowlist = allowlist,
        allowlistName = "legacyLiteralCornerRadiusAllowlist",
        itemLabel = "literal CornerRadius(<n>.dp.toPx()) call",
        hitCounter = { _, lines -> countLiteralCornerRadiusCalls(lines) },
    )

    private fun evaluateRawDividerGuardrail(
        files: List<Pair<String, List<String>>>,
        wrappers: Set<String>,
    ): List<String> = evaluateCountRatchetGuardrail(
        files = files,
        allowlist = emptyMap(),
        allowlistName = "legacyRawDividerAllowlist",
        itemLabel = "raw divider call",
        wrappers = wrappers,
        wrappersName = "coreDividerWrapperFiles",
        hitCounter = { _, lines -> countRawDividerCalls(lines) },
    )

    private fun evaluateRawSurfaceGuardrail(
        files: List<Pair<String, List<String>>>,
        allowlist: Map<String, Int>,
        wrappers: Set<String>,
    ): List<String> = evaluateCountRatchetGuardrail(
        files = files,
        allowlist = allowlist,
        allowlistName = "legacyRawSurfaceAllowlist",
        itemLabel = "raw Surface( call",
        wrappers = wrappers,
        wrappersName = "coreChromeWrapperFiles",
        hitCounter = { _, lines -> countRawSurfaceCalls(lines) },
    )

    private fun evaluateBorderStrokeGuardrail(
        files: List<Pair<String, List<String>>>,
        allowlist: Map<String, Int>,
        wrappers: Set<String>,
    ): List<String> = evaluateCountRatchetGuardrail(
        files = files,
        allowlist = allowlist,
        allowlistName = "legacyBorderStrokeAllowlist",
        itemLabel = "raw BorderStroke( call",
        wrappers = wrappers,
        wrappersName = "coreChromeWrapperFiles",
        hitCounter = { _, lines -> countBorderStrokeCalls(lines) },
    )

    private fun evaluateModifierBorderGuardrail(
        files: List<Pair<String, List<String>>>,
        allowlist: Map<String, Int>,
        wrappers: Set<String>,
    ): List<String> = evaluateCountRatchetGuardrail(
        files = files,
        allowlist = allowlist,
        allowlistName = "legacyModifierBorderAllowlist",
        itemLabel = "raw Modifier.border( call",
        wrappers = wrappers,
        wrappersName = "coreChromeWrapperFiles",
        hitCounter = { _, lines -> countModifierBorderCalls(lines) },
    )

    @Test
    fun noNewLiteralCornerRadiusCallsOutsideAllowlist() {
        val uiDir = resolveUiDir()
        val files = listUiKotlinFiles(uiDir).map { (relPath, file) ->
            relPath to readSourceLines(file)
        }
        val violations = evaluateLiteralCornerRadiusGuardrail(
            files = files,
            allowlist = legacyLiteralCornerRadiusAllowlist,
        )

        assertTrue(
            "Found new literal CornerRadius(<n>.dp.toPx()) calls outside the ratcheted legacy allowlist " +
                "(derive Canvas corner radii from LocalLinkpointLayout.current corner tokens instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun literalCornerRadiusGuardrailRejectsSyntheticCallsAndStaleAllowlistEntries() {
        val syntheticFiles = listOf(
            "NewCanvasOverlay.kt" to listOf(
                "val r = CornerRadius(cornerRad, cornerRad)",
                "val circle = CornerRadius(moveSize * 0.5f, moveSize * 0.5f)",
                "// CornerRadius(6.dp.toPx(), 6.dp.toPx()) in line comment",
                "* CornerRadius(4.dp.toPx(), 4.dp.toPx()) in KDoc",
                "/* CornerRadius(3.dp.toPx(), 3.dp.toPx()) in block comment */",
                "val hardcoded = CornerRadius(6.dp.toPx(), 6.dp.toPx())",
            ),
            "MigratedCanvasOverlay.kt" to listOf(
                "val r = CornerRadius(frameCornerDp.toPx(), frameCornerDp.toPx())",
            ),
        )
        val violations = evaluateLiteralCornerRadiusGuardrail(
            files = syntheticFiles,
            allowlist = mapOf("MigratedCanvasOverlay.kt" to 2),
        )
        assertTrue(
            "Expected synthetic literal CornerRadius violation, got: $violations",
            violations.any { it.startsWith("NewCanvasOverlay.kt:6 (unlisted literal CornerRadius(<n>.dp.toPx()) call)") },
        )
        assertTrue(
            "Expected stale allowlist entry violation for MigratedCanvasOverlay.kt, got: $violations",
            violations.any { it.startsWith("MigratedCanvasOverlay.kt: stale legacyLiteralCornerRadiusAllowlist entry") },
        )
        assertTrue(
            "Expected exactly 2 violations (1 synthetic literal call + 1 stale allowlist entry), got: $violations",
            violations.size == 2,
        )
    }

    private fun findDensityAdoptionViolation(relPath: String, lines: List<String>): String? {
        var usesSpacedBy = false
        var referencesDensityToken = false
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue
            if (arrangementSpacedByRegex.find(line) != null) {
                usesSpacedBy = true
            }
            if (densityTokenRefRegex.find(line) != null) {
                referencesDensityToken = true
            }
        }
        return if (usesSpacedBy && !referencesDensityToken) {
            "$relPath: calls Arrangement.spacedBy(...) without referencing densityTokens, listSpacing, spacingUnit, or layout.look.gap"
        } else {
            null
        }
    }

    private fun findLiteralSpacedByViolations(relPath: String, lines: List<String>): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val codeOnly = inlineCommentStripRegex.replace(line, "")
            var match = literalSpacedByRegex.find(codeOnly)
            if (match != null) {
                val prevLine = if (idx > 0) lines[idx - 1] else ""
                val exempted = inlineLiteralSpacingExemptionRegex.find(line) != null ||
                    inlineLiteralSpacingExemptionRegex.find(prevLine) != null
                if (!exempted) {
                    while (match != null) {
                        violations += "$relPath:${idx + 1}: $trimmed"
                        match = match.next()
                    }
                }
            }
        }
        return violations
    }

    private fun findZeroContentPaddingViolations(relPath: String, lines: List<String>): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (zeroContentPaddingRegex.find(line) != null) {
                val prevLine = if (idx > 0) lines[idx - 1] else ""
                val exempted = inlineZeroPaddingExemptionRegex.find(line) != null ||
                    inlineZeroPaddingExemptionRegex.find(prevLine) != null
                if (!exempted) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }
        return violations
    }

    private fun stripCommentsForLine(line: String, inBlockComment: Boolean): Pair<String, Boolean> {
        var activeBlock = inBlockComment
        val out = StringBuilder(line.length)
        var i = 0
        while (i < line.length) {
            if (activeBlock) {
                if (i + 1 < line.length && line[i] == '*' && line[i + 1] == '/') {
                    activeBlock = false
                    i += 2
                } else {
                    i++
                }
            } else if (i + 1 < line.length && line[i] == '/' && line[i + 1] == '/') {
                break
            } else if (i + 1 < line.length && line[i] == '/' && line[i + 1] == '*') {
                activeBlock = true
                i += 2
            } else {
                out.append(line[i])
                i++
            }
        }
        return out.toString() to activeBlock
    }

    private fun hasDpLiteralAtLeast(text: String, thresholdDp: Double = 4.0): Boolean {
        var match = dpLiteralValueRegex.find(text)
        while (match != null) {
            val value = match.groupValues[1].toDoubleOrNull() ?: 0.0
            if (value >= thresholdDp) return true
            match = match.next()
        }
        return false
    }

    private fun findDensityTokenCallViolations(
        relPath: String,
        lines: List<String>,
        callStartRegex: Regex,
        exemptionRegex: Regex,
    ): List<String> {
        val violations = mutableListOf<String>()
        val codeLines = ArrayList<String>(lines.size)
        var inBlock = false
        for (line in lines) {
            val (stripped, nextBlock) = stripCommentsForLine(line, inBlock)
            codeLines += stripped
            inBlock = nextBlock
        }

        lines.forEachIndexed { idx, rawLine ->
            val codeLine = codeLines[idx]
            var match = callStartRegex.find(codeLine)
            while (match != null) {
                val argBuilder = StringBuilder()
                var depth = 0
                var scanIdx = idx
                var charIdx = match.range.last
                var closed = false
                while (scanIdx < codeLines.size && !closed) {
                    val scanCode = codeLines[scanIdx]
                    while (charIdx < scanCode.length) {
                        val ch = scanCode[charIdx]
                        argBuilder.append(ch)
                        if (ch == '(') {
                            depth++
                        } else if (ch == ')') {
                            depth--
                            if (depth == 0) {
                                closed = true
                                break
                            }
                        }
                        charIdx++
                    }
                    if (!closed) {
                        argBuilder.append(' ')
                        scanIdx++
                        charIdx = 0
                    }
                }
                val endLineIdx = if (scanIdx < lines.size) scanIdx else lines.lastIndex
                if (hasDpLiteralAtLeast(argBuilder.toString(), 4.0)) {
                    var exempted = false
                    val checkStart = if (idx > 0) idx - 1 else idx
                    for (checkIdx in checkStart..endLineIdx) {
                        if (exemptionRegex.find(lines[checkIdx]) != null) {
                            exempted = true
                            break
                        }
                    }
                    if (!exempted) {
                        violations += "$relPath:${idx + 1}: ${rawLine.trim()}"
                    }
                }
                match = match.next()
            }
        }
        return violations
    }

    private fun findLiteralPaddingViolations(relPath: String, lines: List<String>): List<String> = findDensityTokenCallViolations(
        relPath = relPath,
        lines = lines,
        callStartRegex = paddingCallStartRegex,
        exemptionRegex = inlineLiteralPaddingExemptionRegex,
    )

    private fun findLiteralContentPaddingViolations(relPath: String, lines: List<String>): List<String> = findDensityTokenCallViolations(
        relPath = relPath,
        lines = lines,
        callStartRegex = contentPaddingCallStartRegex,
        exemptionRegex = inlineLiteralContentPaddingExemptionRegex,
    )

    private fun findLiteralSpacerViolations(relPath: String, lines: List<String>): List<String> = findDensityTokenCallViolations(
        relPath = relPath,
        lines = lines,
        callStartRegex = spacerCallStartRegex,
        exemptionRegex = inlineLiteralSpacerExemptionRegex,
    )

    private fun listDensityGuardedFiles(): List<Pair<String, File>> {
        val uiFiles = listUiKotlinFiles(resolveUiDir())
        val glanceWidget = File(resolveWidgetsDir(), "PresenceGlanceWidget.kt")
        assertTrue(
            "Expected PresenceGlanceWidget.kt to exist at ${glanceWidget.path}",
            glanceWidget.isFile,
        )
        return uiFiles + ("widgets/PresenceGlanceWidget.kt" to glanceWidget)
    }

    @Test
    fun noNewLiteralPaddingCalls() {
        val violations = mutableListOf<String>()
        val observedCounts = mutableMapOf<String, Int>()

        for ((relPath, file) in listDensityGuardedFiles()) {
            val hits = findLiteralPaddingViolations(relPath, readSourceLines(file))
            if (hits.isEmpty()) continue
            observedCounts[relPath] = hits.size
            val ceiling = legacyLiteralPaddingAllowlist[relPath]
            if (ceiling == null) {
                violations += hits
            } else if (hits.size > ceiling) {
                violations += "$relPath: unexempted literal >= 4.dp .padding(...) count grew from ceiling $ceiling to ${hits.size}"
            }
        }

        for ((relPath, ceiling) in legacyLiteralPaddingAllowlist) {
            val actual = observedCounts[relPath] ?: 0
            if (actual == 0) {
                violations += "$relPath: stale legacyLiteralPaddingAllowlist entry (0 remaining literal >= 4.dp .padding calls; remove from allowlist, ceiling was $ceiling)"
            } else if (actual < ceiling) {
                violations += "$relPath: over-sized legacyLiteralPaddingAllowlist cap (actual $actual < ceiling $ceiling; ratchet cap down)"
            }
        }

        assertTrue(
            "Found new unexempted literal >= 4.dp .padding(...) call(s) outside the ratcheted allowlist " +
                "(use LocalLinkpointDensity.current / LocalLinkpointLook.current.densityTokens or " +
                "LookResolver.densityTokensFor, or document genuine optical/hardware offsets with " +
                "`// guardrail-allow-literal-padding: <reason>`):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noNewLiteralContentPaddingCalls() {
        val violations = mutableListOf<String>()
        val observedCounts = mutableMapOf<String, Int>()

        for ((relPath, file) in listDensityGuardedFiles()) {
            val hits = findLiteralContentPaddingViolations(relPath, readSourceLines(file))
            if (hits.isEmpty()) continue
            observedCounts[relPath] = hits.size
            val ceiling = legacyLiteralContentPaddingAllowlist[relPath]
            if (ceiling == null) {
                violations += hits
            } else if (hits.size > ceiling) {
                violations += "$relPath: unexempted literal >= 4.dp contentPadding = PaddingValues(...) count grew from ceiling $ceiling to ${hits.size}"
            }
        }

        for ((relPath, ceiling) in legacyLiteralContentPaddingAllowlist) {
            val actual = observedCounts[relPath] ?: 0
            if (actual == 0) {
                violations += "$relPath: stale legacyLiteralContentPaddingAllowlist entry (0 remaining literal >= 4.dp contentPadding calls; remove from allowlist, ceiling was $ceiling)"
            } else if (actual < ceiling) {
                violations += "$relPath: over-sized legacyLiteralContentPaddingAllowlist cap (actual $actual < ceiling $ceiling; ratchet cap down)"
            }
        }

        assertTrue(
            "Found new unexempted literal >= 4.dp contentPadding = PaddingValues(...) call(s) outside the ratcheted allowlist " +
                "(use ResolvedDensityTokens helpers such as microContentPadding/compactContentPadding/screenContentPadding/cardContentPadding/rowContentPadding/buttonContentPadding, " +
                "or document genuine exceptions with `// guardrail-allow-literal-content-padding: <reason>`):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noNewLiteralSpacerCalls() {
        val violations = mutableListOf<String>()
        val observedCounts = mutableMapOf<String, Int>()

        for ((relPath, file) in listDensityGuardedFiles()) {
            val hits = findLiteralSpacerViolations(relPath, readSourceLines(file))
            if (hits.isEmpty()) continue
            observedCounts[relPath] = hits.size
            val ceiling = legacyLiteralSpacerAllowlist[relPath]
            if (ceiling == null) {
                violations += hits
            } else if (hits.size > ceiling) {
                violations += "$relPath: unexempted literal >= 4.dp Spacer(...) count grew from ceiling $ceiling to ${hits.size}"
            }
        }

        for ((relPath, ceiling) in legacyLiteralSpacerAllowlist) {
            val actual = observedCounts[relPath] ?: 0
            if (actual == 0) {
                violations += "$relPath: stale legacyLiteralSpacerAllowlist entry (0 remaining literal >= 4.dp Spacer calls; remove from allowlist, ceiling was $ceiling)"
            } else if (actual < ceiling) {
                violations += "$relPath: over-sized legacyLiteralSpacerAllowlist cap (actual $actual < ceiling $ceiling; ratchet cap down)"
            }
        }

        assertTrue(
            "Found new unexempted literal >= 4.dp Spacer(...) call(s) outside the ratcheted allowlist " +
                "(use ResolvedDensityTokens microSpacing/compactSpacing/itemSpacing/listSpacing/sectionSpacing/minTouchTarget or " +
                "LookResolver.densityTokensFor, or document genuine exceptions with `// guardrail-allow-literal-spacer: <reason>`):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun literalPaddingContentPaddingAndSpacerGuardrailHelpersRejectViolationsAndAcceptExemptions() {
        val paddingSample = listOf(
            "Box(Modifier.padding(12.dp)) {}",
            "Box(Modifier.padding(",
            "    horizontal = 16.dp,",
            "    vertical = 4.dp,",
            ")) {}",
            "Box(Modifier.padding(8.dp)) {} // guardrail-allow-literal-padding:",
            "Box(Modifier.padding(8.dp)) {} // guardrail-allow-literal-padding: optical bezel alignment",
            "// guardrail-allow-literal-padding: hardware hinge clearance",
            "Box(Modifier.padding(16.dp)) {}",
            "Box(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {}",
            "Box(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {}",
            "Box(Modifier.padding(horizontal = 2.dp, vertical = 1.dp)) {}",
            "Box(Modifier.padding(density.screenPadding)) {}",
            "// Box(Modifier.padding(16.dp)) {} commented out",
            "/* Box(Modifier.padding(24.dp)) {} block commented */",
        )
        val paddingViolations = findLiteralPaddingViolations("SamplePadding.kt", paddingSample)
        assertEquals(
            "Expected exactly 5 literal padding violations (lines 1, 2, empty-reason line 6, 4.dp line 10, and 6.dp line 11), got: $paddingViolations",
            5,
            paddingViolations.size,
        )

        val contentPaddingSample = listOf(
            "LazyColumn(contentPadding = PaddingValues(12.dp)) {}",
            "ThemedButton(contentPadding = PaddingValues(",
            "    horizontal = 12.dp,",
            "    vertical = 6.dp,",
            ")) {}",
            "ThemedButton(contentPadding = PaddingValues(8.dp)) {} // guardrail-allow-literal-content-padding:",
            "ThemedButton(contentPadding = PaddingValues(8.dp)) {} // guardrail-allow-literal-content-padding: fixed chip inset",
            "// guardrail-allow-literal-padding: fixed toolbar inset",
            "ThemedButton(contentPadding = PaddingValues(10.dp)) {}",
            "ThemedButton(contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {}",
            "ThemedButton(contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp)) {}",
            "ThemedButton(contentPadding = density.microContentPadding) {}",
            "ThemedButton(contentPadding = density.compactContentPadding) {}",
            "ThemedButton(contentPadding = density.buttonContentPadding) {}",
            "// LazyColumn(contentPadding = PaddingValues(16.dp)) {} commented out",
        )
        val contentPaddingViolations = findLiteralContentPaddingViolations("SampleContentPadding.kt", contentPaddingSample)
        assertEquals(
            "Expected exactly 4 literal contentPadding violations (lines 1, 2, empty-reason line 6, and 6.dp/4.dp line 10), got: $contentPaddingViolations",
            4,
            contentPaddingViolations.size,
        )

        val spacerSample = listOf(
            "Spacer(Modifier.height(16.dp))",
            "Spacer(",
            "    modifier = Modifier.width(8.dp),",
            ")",
            "Spacer(Modifier.size(12.dp)) // guardrail-allow-literal-spacer:",
            "Spacer(Modifier.width(12.dp)) // guardrail-allow-literal-spacer: optical balance",
            "// guardrail-allow-literal-padding: hardware safe-area gap",
            "Spacer(Modifier.height(24.dp))",
            "Spacer(Modifier.height(4.dp))",
            "Spacer(Modifier.width(6.dp))",
            "Spacer(Modifier.height(2.dp))",
            "Spacer(Modifier.height(density.sectionSpacing))",
            "Spacer(Modifier.width(density.itemSpacing))",
            "// Spacer(Modifier.height(16.dp)) commented out",
            "/* Spacer(Modifier.width(12.dp)) block commented */",
        )
        val spacerViolations = findLiteralSpacerViolations("SampleSpacer.kt", spacerSample)
        assertEquals(
            "Expected exactly 5 literal Spacer violations (lines 1, 2, empty-reason line 5, 4.dp line 9, and 6.dp line 10), got: $spacerViolations",
            5,
            spacerViolations.size,
        )
    }

    private fun findHardcodedMonospaceViolations(relPath: String, lines: List<String>): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (hardcodedMonospaceRegex.find(line) != null) {
                violations += "$relPath:${idx + 1}: $trimmed"
            }
        }
        return violations
    }

    @Test
    fun unifiedCountRatchetHelperRejectsGrowthLooseCapsStaleEntriesAndHonorsWrappers() {
        val syntheticFiles = listOf(
            "components/ThemedControls.kt" to listOf(
                "Modifier.border(1.dp, cs.outline)",
            ),
            "ExactScreen.kt" to listOf(
                "Modifier.border(1.dp, cs.outline)",
                "Modifier.border(2.dp, cs.primary)",
            ),
            "GrownScreen.kt" to listOf(
                "Modifier.border(1.dp, cs.outline)",
                "Modifier.border(1.dp, cs.primary)",
            ),
            "LooseCapScreen.kt" to listOf(
                "Modifier.border(1.dp, cs.outline)",
            ),
            "MigratedScreen.kt" to listOf(
                "ThemedCard { Text(\"Clean\") }",
            ),
            "UnlistedScreen.kt" to listOf(
                "Modifier.border(1.dp, cs.outline)",
            ),
        )
        val violations = evaluateCountRatchetGuardrail(
            files = syntheticFiles,
            allowlist = mapOf(
                "ExactScreen.kt" to 2,
                "GrownScreen.kt" to 1,
                "LooseCapScreen.kt" to 3,
                "MigratedScreen.kt" to 2,
            ),
            allowlistName = "syntheticAllowlist",
            itemLabel = "raw .border( call",
            wrappers = setOf("components/ThemedControls.kt", "components/MissingWrapper.kt"),
            wrappersName = "syntheticWrappers",
            hitCounter = { _, lines -> countModifierBorderCalls(lines) },
        )
        assertTrue(
            "Expected unlisted violation for UnlistedScreen.kt, got: $violations",
            violations.any { it.startsWith("UnlistedScreen.kt:1 (unlisted raw .border( call)") },
        )
        assertTrue(
            "Expected growth violation for GrownScreen.kt, got: $violations",
            violations.any { it.startsWith("GrownScreen.kt: raw .border( call count grew from ceiling 1 to 2") },
        )
        assertTrue(
            "Expected loose cap violation for LooseCapScreen.kt, got: $violations",
            violations.any { it.startsWith("LooseCapScreen.kt: over-sized syntheticAllowlist cap (actual 1 < ceiling 3") },
        )
        assertTrue(
            "Expected stale entry violation for MigratedScreen.kt, got: $violations",
            violations.any { it.startsWith("MigratedScreen.kt: stale syntheticAllowlist entry") },
        )
        assertTrue(
            "Expected stale wrapper violation for MissingWrapper.kt, got: $violations",
            violations.any { it.startsWith("components/MissingWrapper.kt: stale syntheticWrappers entry") },
        )
        assertEquals(
            "Expected exactly 5 violations (unlisted, grown, loose cap, stale allowlist, stale wrapper), got: $violations",
            5,
            violations.size,
        )
    }

    @Test
    fun expandedCircleShapeGuardrailRejectsThemedControlsAndBracedModifiers() {
        val sampleLines = listOf(
            "ThemedIconButton(onClick = {}, modifier = Modifier.then(if (isOpen) { Modifier.clip(CircleShape) } else { Modifier })) {}",
            "ThemedFilledTonalIconButton(onClick = {}, shape = CircleShape) {}",
            "ThemedSurface(shape = CircleShape) {}",
            "ThemedCard(shape = CircleShape) {}",
            "ThemedChip(shape = CircleShape) {}",
            "ThemedHudSurface(shape = CircleShape) {}",
            "ThemedHudChip(shape = CircleShape) {}",
            "ThemedToolPanel(shape = CircleShape) {}",
            "ThemedDockedSheetSurface(shape = CircleShape) {}",
            "ThemedTextField(value = \"\", onValueChange = {}, shape = CircleShape)",
            "ThemedAlertDialog(onDismissRequest = {}, confirmButton = {}, shape = CircleShape)",
            "ThemedDropdownMenu(expanded = true, onDismissRequest = {}, shape = CircleShape) {}",
            "ThemedDialog(onDismissRequest = {}, shape = CircleShape) {}",
            "ThemedHoldActionButton(onPressStart = {}, onPressEnd = {}, shape = CircleShape) {}",
            "ThemedSelectionActionBar(shape = CircleShape) {}",
            "ThemedLinearTrack(progress = 0.5f, shape = CircleShape)",
            "ThemedStackedTrack(segments = emptyList(), shape = CircleShape)",
            "ThemedIconButton(onClick = {}, activeContainer = isOpen) {}",
            "ThemedAlertDialog(onDismissRequest = {}, title = { Box(modifier = Modifier.clip(CircleShape)) }, confirmButton = {})",
            "// ThemedIconButton(onClick = {}, modifier = Modifier.clip(CircleShape)) {}",
        )
        val violations = findAdHocCircleShapeViolations(
            relPath = "SampleScreen.kt",
            lines = sampleLines,
            allowFileAllowlist = false,
            includeCircularBox = false,
        )
        assertEquals(
            "Expected exactly 17 ad-hoc CircleShape violations across all guarded themed controls without blaming slot lambdas, got: $violations",
            17,
            violations.size,
        )
        assertTrue(
            "Expected ThemedTextField CircleShape violation, got: $violations",
            violations.any { it.contains("(ThemedTextField CircleShape)") },
        )
    }

    private fun findHardcodedFontSizeViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(hardcodedFontSizeRegex.find(code)) { it.next() }.forEach { match ->
            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val endLineIdx = lineIndexForOffset(lineStartOffsets, match.range.last)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach

            val checkFrom = (startLineIdx - 1).coerceAtLeast(0)
            val exempted = (checkFrom..endLineIdx).any { lineIdx ->
                inlineFontSizeExemptionRegex.find(lines[lineIdx]) != null
            }
            if (!exempted && reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    private fun findNonZeroLiteralElevationViolations(relPath: String, lines: List<String>): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            val code = inlineCommentStripRegex.replace(line, "")
            if (nonZeroLiteralElevationRegex.find(code) != null) {
                violations += "$relPath:${idx + 1}: $trimmed"
            }
        }
        return violations
    }

    private val canonicalThemeRegistryFiles = setOf(
        "GeneratedCanonicalLayoutPacks.kt",
        "GeneratedCanonicalPalettes.kt",
        "LayoutPacks.kt",
        "Palettes.kt",
    )

    private fun listLcarsGuardrailSourceFiles(): List<Pair<String, File>> {
        val uiDir = resolveUiDir()
        val themeDir = File(uiDir.parentFile, "theme")
        val uiFiles = listUiKotlinFiles(uiDir)
            .filter { (relPath, _) -> relPath != "components/LcarsPrimitives.kt" }
        val themeFiles = listUiKotlinFiles(themeDir)
            .filter { (relPath, _) -> relPath !in canonicalThemeRegistryFiles }
            .map { (relPath, file) -> "theme/$relPath" to file }
        return uiFiles + themeFiles
    }

    private val rawColorBlackRegex = Regex("""\bColor\.Black\b""")
    private val lcarsContextHeaderRegex = Regex(
        """\b(?:LcarsSplitFrameShell|LcarsElbowHeader|LCARS_SPLIT_FRAME|LCARS_PILL|LCARS_ELBOW|LCARS_DUAL_CAPSULE|LCARS_CAP|CardStyle\.CAP|HeadStyle\.SWEEP|isSweepDesk)\b|\bchrome\.(?:elbowBadge|showElbowBar)\b""",
    )
    private val lcarsShapeContextHeaderRegex = Regex(
        """\b(?:LcarsSplitFrameShell|LcarsElbowHeader|LCARS_SPLIT_FRAME|LCARS_PILL|LCARS_ELBOW|LCARS_DUAL_CAPSULE|LCARS_CAP|CardStyle\.CAP|isSweepDesk)\b|\bchrome\.(?:elbowBadge|showElbowBar)\b""",
    )
    private val lcarsFloaterElbowContextHeaderRegex = Regex("""\bchrome\.(?:elbowBadge|showElbowBar)\b""")
    private val literalPill999Regex = Regex("""\bRoundedCornerShape\s*\(\s*999(?:\.0)?\.dp\s*\)""")
    private val inlineLcarsShapeRegex = Regex("""\bRoundedCornerShape\s*\(""")
    private val inlineLiteralLcarsShapeRegex = Regex(
        """\bRoundedCornerShape\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""",
    )
    private val inlineLcarsElbowCanvasRegex = Regex("""\b(?:elbowPath|Path\s*\(\s*\))\b|\barcTo\s*\(""")
    private val hardcodedLcarsGeometryDpRegex = Regex(
        """\b(?:spineWidth|barHeight|outerRadius|innerRadius|elbowOverhang|accentBlockWidth|endCapWidth)\s*=\s*[^,\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""" +
            """|\bcoerceAtLeast\s*\(\s*(?:if\s*\([^)]*\)\s*)?(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""" +
            """|\b(?:LCARS_ELBOW|LCARS_CAP|LCARS_DUAL_CAPSULE|LCARS_SPLIT_FRAME|CardStyle\.CAP|HeadStyle\.SWEEP|isSweepDesk)\s*->\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""" +
            """|\bPaddingValues\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""" +
            """|\bBorderStroke\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""" +
            """|\bborderStroke\s*\([^)\n]*?\bwidth\s*=\s*[^,\n)]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""" +
            """|\.border\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""" +
            """|\b(?:dialogPad|padding)\b[^)\n]*?[+\-]\s*(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""",
    )
    private val hardcodedLcarsElbowPaddingRegex = Regex(
        """\bpadding\s*\([^)\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.dp\b""",
    )
    private val hardcodedLcarsLetterSpacingSpRegex = Regex(
        """\b(?:titleLetterSpacing|letterSpacing|labelLetterSpacing)\s*=\s*[^\n]*?\b(?:[1-9]\d*(?:\.\d+)?|0\.[1-9]\d*)\.sp\b""",
    )

    private fun hasArrowOutsideParens(code: String, initialParenDepth: Int): Boolean {
        var parenDepth = initialParenDepth
        var inDoubleQuote = false
        var inSingleQuote = false
        var escaped = false
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (inDoubleQuote) {
                if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inDoubleQuote = false
                }
                i++
                continue
            }
            if (inSingleQuote) {
                if (ch == '\\') {
                    escaped = true
                } else if (ch == '\'') {
                    inSingleQuote = false
                }
                i++
                continue
            }
            when (ch) {
                '"' -> inDoubleQuote = true
                '\'' -> inSingleQuote = true
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '-' -> if (parenDepth <= 0 && i + 1 < code.length && code[i + 1] == '>') return true
            }
            i++
        }
        return false
    }

    private fun collectLcarsBranchLines(
        lines: List<String>,
        contextHeaderRegex: Regex = lcarsContextHeaderRegex,
    ): List<Pair<Int, String>> {
        val collected = mutableListOf<Pair<Int, String>>()
        var inLcarsBranch = false
        var branchBraceDepth = 0
        var branchParenDepth = 0
        var branchSawBrace = false
        var nonBracedLinesRemaining = 0

        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            val code = inlineCommentStripRegex.replace(line, "")
            val isHeaderLine = contextHeaderRegex.find(code) != null

            if (inLcarsBranch && !branchSawBrace && !isHeaderLine && branchParenDepth <= 0) {
                if (trimmed.isEmpty() || trimmed.startsWith("}") || hasArrowOutsideParens(code, branchParenDepth)) {
                    inLcarsBranch = false
                }
            }

            if (!inLcarsBranch && isHeaderLine) {
                inLcarsBranch = true
                branchBraceDepth = 0
                branchParenDepth = 0
                branchSawBrace = false
                nonBracedLinesRemaining = 12
            }

            if (inLcarsBranch) {
                collected += (idx + 1) to line
                var inDoubleQuote = false
                var inSingleQuote = false
                var escaped = false
                for (ch in code) {
                    if (escaped) {
                        escaped = false
                        continue
                    }
                    if (inDoubleQuote) {
                        if (ch == '\\') {
                            escaped = true
                        } else if (ch == '"') {
                            inDoubleQuote = false
                        }
                        continue
                    }
                    if (inSingleQuote) {
                        if (ch == '\\') {
                            escaped = true
                        } else if (ch == '\'') {
                            inSingleQuote = false
                        }
                        continue
                    }
                    when (ch) {
                        '"' -> inDoubleQuote = true

                        '\'' -> inSingleQuote = true

                        '{' -> {
                            branchBraceDepth++
                            branchSawBrace = true
                        }

                        '}' -> branchBraceDepth--

                        '(' -> branchParenDepth++

                        ')' -> if (branchParenDepth > 0) branchParenDepth--
                    }
                }
                if (branchSawBrace && branchBraceDepth <= 0 && branchParenDepth <= 0) {
                    inLcarsBranch = false
                } else if (!branchSawBrace && branchParenDepth <= 0) {
                    nonBracedLinesRemaining--
                    if (nonBracedLinesRemaining <= 0) {
                        inLcarsBranch = false
                    }
                }
            }
        }
        return collected
    }

    private fun findLcarsBranchViolations(
        relPath: String,
        lines: List<String>,
        forbiddenRegex: Regex,
        contextHeaderRegex: Regex = lcarsContextHeaderRegex,
    ): List<String> = collectLcarsBranchLines(lines, contextHeaderRegex).mapNotNull { (lineNo, line) ->
        val code = inlineCommentStripRegex.replace(line, "")
        if (forbiddenRegex.find(code) != null) {
            "$relPath:$lineNo: ${line.trim()}"
        } else {
            null
        }
    }

    private val namedExcessiveFontWeightRegex = Regex("""\bFontWeight\.(?:Black|ExtraBold|W800|W900)\b""")
    private val numericFontWeightRegex = Regex("""\bFontWeight\s*\(\s*(?:weight\s*=\s*)?(\d+)\s*,?\s*\)""")

    private fun findExcessiveFontWeightViolations(
        relPath: String,
        numberedLines: List<Pair<Int, String>>,
        maxWeight: Int = 700,
    ): List<String> {
        if (numberedLines.isEmpty()) return emptyList()
        val rawLines = numberedLines.map { it.second }
        val joined = rawLines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(rawLines.size)
        var offset = 0
        for (i in rawLines.indices) {
            lineStartOffsets[i] = offset
            offset += rawLines[i].length + 1
        }
        val violations = mutableListOf<Pair<Int, String>>()
        val reportedLines = mutableSetOf<Int>()

        fun recordViolation(matchStart: Int) {
            val idx = lineIndexForOffset(lineStartOffsets, matchStart)
            val (lineNo, rawLine) = numberedLines[idx]
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return
            if (reportedLines.add(lineNo)) {
                violations += lineNo to "$relPath:$lineNo: $trimmed"
            }
        }

        generateSequence(namedExcessiveFontWeightRegex.find(code)) { it.next() }.forEach { match ->
            recordViolation(match.range.first)
        }
        generateSequence(numericFontWeightRegex.find(code)) { it.next() }.forEach { match ->
            val numericWeight = match.groupValues[1].toIntOrNull() ?: return@forEach
            if (numericWeight > maxWeight) {
                recordViolation(match.range.first)
            }
        }
        return violations.sortedBy { it.first }.map { it.second }
    }

    private val importStatementRegex = Regex("""^\s*import\s+([A-Za-z0-9_.*]+)""")
    private val forbiddenLcarsArchitectureImportRegex = Regex(
        """^(?:app\.linkpoint\.core\.protocol|app\.linkpoint\.viewer\.net|com\.google\.android\.filament|app\.linkpoint\.viewer\.world)(?:\.|$)""",
    )
    private val corePackageImportRegex = Regex("""^app\.linkpoint\.core(?:\.|$)""")
    private val lcarsReferenceWordRegex = Regex("""lcars""", RegexOption.IGNORE_CASE)
    private val shellChromeAllowedCoreImports = setOf(
        "app.linkpoint.core.ViewerSession",
        "app.linkpoint.core.model.ChatUnreadState",
        "app.linkpoint.core.model.ConnectionState",
        "app.linkpoint.core.model.SimTelemetry",
        "app.linkpoint.core.tools.MapTiles",
        "app.linkpoint.core.tools.RegionRatingKind",
    )
    private val motionTokensAllowedWorldImports = setOf(
        "app.linkpoint.viewer.world.DevicePowerState",
    )

    private fun findLcarsIsolationImportViolations(
        relPath: String,
        lines: List<String>,
        allowedCoreImports: Set<String> = emptySet(),
        allowedWorldImports: Set<String> = emptySet(),
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            val code = inlineCommentStripRegex.replace(line, "")
            val match = importStatementRegex.find(code) ?: return@forEachIndexed
            val importedSymbol = match.groupValues[1]
            val isForbiddenArchitectureImport =
                forbiddenLcarsArchitectureImportRegex.find(importedSymbol) != null &&
                    importedSymbol !in allowedWorldImports
            val isForbiddenCoreImport =
                corePackageImportRegex.find(importedSymbol) != null &&
                    importedSymbol !in allowedCoreImports
            if (isForbiddenArchitectureImport || isForbiddenCoreImport) {
                violations += "$relPath:${idx + 1}: $trimmed"
            }
        }
        return violations
    }

    private fun findModuleLcarsReferenceViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val violations = mutableListOf<String>()
        val reportedLines = mutableSetOf<Int>()
        generateSequence(lcarsReferenceWordRegex.find(code)) { it.next() }.forEach { match ->
            val idx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val lineNo = idx + 1
            if (reportedLines.add(lineNo)) {
                violations += "$relPath:$lineNo: ${lines[idx].trim()}"
            }
        }
        return violations
    }

    private fun findFixedHeightModifierViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(fixedHeightModifierRegex.find(code)) { it.next() }.forEach { match ->
            if (hairlineFixedHeightModifierRegex.matches(match.value.trim())) return@forEach
            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach
            if (spacerFixedHeightLineRegex.find(startTrimmed) != null) return@forEach
            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    private fun findMatchingDelimiter(
        source: String,
        openIndex: Int,
        openChar: Char,
        closeChar: Char,
    ): Int {
        var depth = 0
        var inString = false
        var escaped = false
        var idx = openIndex
        while (idx < source.length) {
            val ch = source[idx]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true

                    openChar -> depth++

                    closeChar -> {
                        depth--
                        if (depth == 0) return idx
                    }
                }
            }
            idx++
        }
        return -1
    }

    private fun findFixedSizeTextContainerViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(fixedSizeTextContainerHeaderRegex.find(code)) { it.next() }.forEach { match ->
            val openParen = match.range.last
            val closeParen = findMatchingDelimiter(code, openParen, '(', ')')
            if (closeParen < 0) return@forEach
            val args = code.subSequence(openParen, closeParen + 1)
            if (literalFixedSizeModifierRegex.find(args) == null) return@forEach
            var braceIdx = closeParen + 1
            while (braceIdx < code.length && code[braceIdx].isWhitespace()) {
                braceIdx++
            }
            if (braceIdx >= code.length || code[braceIdx] != '{') return@forEach
            val closeBrace = findMatchingDelimiter(code, braceIdx, '{', '}')
            if (closeBrace < 0) return@forEach
            val body = code.subSequence(braceIdx + 1, closeBrace)
            if (composableTextCallRegex.find(body) == null) return@forEach
            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val startTrimmed = lines[startLineIdx].trim()
            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    private fun findRawFontScaleViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (relPath in rawFontScaleAllowedFiles || lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(rawFontScaleReadRegex.find(code)) { it.next() }.forEach { match ->
            val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val startTrimmed = lines[startLineIdx].trim()
            if (startTrimmed.startsWith("//") || startTrimmed.startsWith("*")) return@forEach
            if (reportedStartLines.add(startLineIdx)) {
                violations += "$relPath:${startLineIdx + 1}: $startTrimmed"
            }
        }
        return violations
    }

    private val anyWhenHeaderRegex = Regex("""\bwhen\s*\([^)\n]*\)\s*\{""")
    private val navChromeBranchValueRegex = Regex("""\bNavChrome\.[A-Z0-9_]+\b""")
    private val elseArrowBranchRegex = Regex("""\belse\s*->""")

    private fun findNonExhaustiveNavChromeWhenViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val joined = lines.joinToString("\n")
        val code = stripCommentsPreservingOffsets(joined)
        val lineStartOffsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStartOffsets[i] = offset
            offset += lines[i].length + 1
        }
        val violations = mutableListOf<String>()
        val reportedStartLines = mutableSetOf<Int>()

        generateSequence(anyWhenHeaderRegex.find(code)) { it.next() }.forEach { match ->
            var idx = match.range.last + 1
            var depth = 1
            var inString = false
            var inChar = false
            var foundTopLevelNavChrome = false
            var foundTopLevelElse = false
            while (idx < code.length && depth > 0) {
                val ch = code[idx]
                if (inString) {
                    if (ch == '\\' && idx + 1 < code.length) {
                        idx += 2
                        continue
                    }
                    if (ch == '"') inString = false
                    idx++
                    continue
                }
                if (inChar) {
                    if (ch == '\\' && idx + 1 < code.length) {
                        idx += 2
                        continue
                    }
                    if (ch == '\'') inChar = false
                    idx++
                    continue
                }
                when (ch) {
                    '"' -> inString = true

                    '\'' -> inChar = true

                    '{' -> depth++

                    '}' -> depth--

                    else -> if (depth == 1) {
                        val prevChar = if (idx > 0) code[idx - 1] else ' '
                        if (!prevChar.isLetterOrDigit() && prevChar != '_') {
                            if (!foundTopLevelNavChrome && ch == 'N' && navChromeBranchValueRegex.matchAt(code, idx) != null) {
                                foundTopLevelNavChrome = true
                            }
                            if (!foundTopLevelElse && ch == 'e' && elseArrowBranchRegex.matchAt(code, idx) != null) {
                                foundTopLevelElse = true
                            }
                            if (foundTopLevelNavChrome && foundTopLevelElse) {
                                break
                            }
                        }
                    }
                }
                idx++
            }
            if (foundTopLevelNavChrome && foundTopLevelElse) {
                val startLineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
                if (reportedStartLines.add(startLineIdx)) {
                    violations += "$relPath:${startLineIdx + 1}: ${lines[startLineIdx].trim()}"
                }
            }
        }
        return violations
    }

    private fun countUnguardedDrawRoundRectCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (drawRoundRectCallRegex.find(line) == null) return@forEachIndexed
            val windowStart = (idx - 35).coerceAtLeast(0)
            var hasChamferBranch = false
            for (lookback in windowStart..idx) {
                val prevTrimmed = lines[lookback].trim()
                if (prevTrimmed.startsWith("//") || prevTrimmed.startsWith("*")) continue
                if (chamferBranchContextRegex.find(lines[lookback]) != null) {
                    hasChamferBranch = true
                    break
                }
            }
            if (!hasChamferBranch) {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    @Test
    fun noHudOrCardDrawRoundRectOmitsChamferHandling() {
        val uiDir = resolveUiDir()
        val files = listUiKotlinFiles(uiDir).map { (relPath, file) ->
            relPath to readSourceLines(file)
        }
        val violations = evaluateCountRatchetGuardrail(
            files = files,
            allowlist = drawRoundRectNonChamferAllowlist,
            allowlistName = "drawRoundRectNonChamferAllowlist",
            itemLabel = "unguarded drawRoundRect (missing CHAMFER handling)",
            hitCounter = { _, lines -> countUnguardedDrawRoundRectCalls(lines) },
        )
        assertTrue(
            "Found unguarded drawRoundRect calls under viewer/ui/ without CardStyle.CHAMFER or " +
                "HudOverlayCornerStyle.CHAMFER handling (branch on CardStyle.CHAMFER / " +
                "HudOverlayCornerStyle.CHAMFER and reuse a remembered Path with buildChamferedRectPath):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun drawRoundRectChamferGuardrailRejectsUnguardedCallsAndAllowsChamferBranchedCalls() {
        val sampleLines = listOf(
            "Canvas(modifier = Modifier) {",
            "    drawRoundRect(color = Color.Red)",
            "    when (frameStyle.cornerStyle) {",
            "        HudOverlayCornerStyle.CHAMFER -> drawPath(path = framePath, color = Color.Cyan)",
            "        HudOverlayCornerStyle.ROUNDED -> drawRoundRect(color = Color.Blue)",
            "    }",
            "}",
        )
        val hits = countUnguardedDrawRoundRectCalls(sampleLines)
        assertEquals(
            "Expected only the unguarded drawRoundRect on line 2 to be flagged, got: $hits",
            listOf(2 to "drawRoundRect(color = Color.Red)"),
            hits,
        )
    }

    private val lowAlphaOutlineVariantRegex = Regex(
        """\boutlineVariant\.copy\s*\([^)]*?\balpha\s*=\s*(?:[^)]*?\b)?(0(?:\.[0-9]+)?)f?\b""",
    )
    private val nonBorderOutlineVariantContextRegex = Regex(
        """\.background\s*\(|\bval\s+(?:contour|gridLineColor|hatchColor|unlitColor)\s*=|\bdisabledStroke\s*=|^\s*!(?:enabled|runEnabled)\s*->|\bif\s*\(\s*(?:enabled|itemEval\.isEligible|inScene)\s*\)|//\s*guardrail-allow-(?:disabled|contrast-clamped)-border:\s*\S+""",
    )
    private val winampUnlitDotGuardRegex = Regex("""\boutlineVariant\.copy\s*\(\s*alpha\s*=\s*if\s*\(\s*enabled\s*\)""")

    private fun findLowAlphaOutlineVariantBorderViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val match = lowAlphaOutlineVariantRegex.find(line) ?: return@forEachIndexed
            val alpha = match.groupValues[1].toFloatOrNull() ?: return@forEachIndexed
            if (alpha >= 1.0f) return@forEachIndexed
            if (nonBorderOutlineVariantContextRegex.find(line) != null) return@forEachIndexed
            if (winampUnlitDotGuardRegex.find(line) != null && idx > 0) {
                val windowStart = (idx - 5).coerceAtLeast(0)
                val inBackground = (windowStart..idx).any { Regex("""\.background\s*\(""").find(lines[it]) != null }
                if (inBackground) return@forEachIndexed
            }
            violations += "$relPath:${idx + 1}: $trimmed"
        }
        return violations
    }

    private val lowAlphaSemanticBorderTokenRegex = Regex(
        """\b(primary|secondary|tertiary|error|ok|warn|controlBorder)\.copy\s*\(\s*alpha\s*=\s*(?:if\s*\([^)]*\)\s*)?(0(?:\.[0-9]+)?)f?\b""",
    )
    private val semanticBorderContextRegex = Regex(
        """\b(?:borderColor|border|badgeBorder|pillBorder|avatarBorder|statusBorder|headerBorder|cardBorder|modeBorderColor|borderStroke|themedBorder)\b|\.border\s*\(""",
    )
    private val decorativeDividerContextRegex = Regex(
        """\b(?:ThemedHorizontalDivider|HorizontalDivider|VerticalDivider)\s*\(""",
    )
    private val nonBorderSemanticLineRegex = Regex(
        """\.background\s*\(|\b(?:containerColor|backgroundColor|contentColor|badgeBackground|trackColor|indicatorColor|disabledStroke|buttonOutlinedDisabledBorderColor|ThemedHorizontalDivider|HorizontalDivider|VerticalDivider)\b|\bval\s+(?:contour|gridLineColor|hatchColor|unlitColor|selectionFill|fingerRingFillColor|fingerRingStrokeColor|crosshairColor|reticleFillColor)\s*=|\b(?:drawLine|drawCircle|drawRect|drawArc|drawPath|RadarCrosshairStyle)\b|^\s*!(?:enabled|runEnabled)\s*->|\bif\s*\(\s*(?:enabled|itemEval\.isEligible)\s*\)|//\s*guardrail-allow-(?:disabled|contrast-clamped)-border:\s*\S+""",
    )
    private val borderBlockStartRegex = Regex(
        """\b(?:borderColor|border|badgeBorder|pillBorder|avatarBorder|statusBorder|headerBorder|cardBorder|modeBorderColor)\s*=|\bborderStroke\s*\(|\bthemedBorder\s*\(|\.border\s*\(""",
    )
    private val disabledEnforceContrastRegex = Regex(
        """\benforceContrast\s*=\s*(?:false|enabled|inScene)\b""",
    )

    private fun findLowAlphaSemanticBorderViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val match = lowAlphaSemanticBorderTokenRegex.find(line) ?: return@forEachIndexed
            val alpha = match.groupValues[2].toFloatOrNull() ?: return@forEachIndexed
            if (alpha >= 1.0f) return@forEachIndexed
            if (nonBorderSemanticLineRegex.find(line) != null) return@forEachIndexed
            val dividerLookbackStart = (idx - 3).coerceAtLeast(0)
            if ((dividerLookbackStart..idx).any { decorativeDividerContextRegex.find(lines[it]) != null }) {
                return@forEachIndexed
            }
            val hasBorderOnLine = semanticBorderContextRegex.find(line) != null
            val lookbackStart = (idx - 10).coerceAtLeast(0)
            val lookbackHasBorder = (lookbackStart..idx).any { borderBlockStartRegex.find(lines[it]) != null }
            if (!hasBorderOnLine && !lookbackHasBorder) return@forEachIndexed
            val lookaheadEnd = (idx + 3).coerceAtMost(lines.lastIndex)
            val hasDisabledEnforceContrast = (lookbackStart..lookaheadEnd).any {
                disabledEnforceContrastRegex.find(lines[it]) != null
            }
            if (hasDisabledEnforceContrast && Regex("""\belse\b""").find(line) != null) {
                return@forEachIndexed
            }
            violations += "$relPath:${idx + 1}: $trimmed"
        }
        return violations
    }

    private val pipBoyLowAlphaAccentCopyRegex = Regex(
        """\b(?:(?:cs|colorScheme|MaterialTheme\.colorScheme)\.)?(?:primary|primaryContainer|resolvedAccent)\.copy\s*\([^)]*?\balpha\s*=\s*([0-9]+(?:\.[0-9]+)?)f?""",
    )
    private val pipBoyChromeStrokeContextRegex = Regex(
        """\b(?:borderStroke|borderColor|themedBorder|ThemedHorizontalDivider|ThemedVerticalDivider|drawRect|drawLine|dimAccent)\b""",
    )
    private val pipBoyContextMarkerRegex = Regex("""\b(?:isPipBoy|PipBoy\w*|PIP_BOY|pipBoy\w*)\b""")
    private val pipBoyLowAlphaStrokeExemptionRegex = Regex("""//\s*guardrail-allow-pipboy-low-alpha-stroke:\s*\S+""")
    private val pipBoyLowAlphaStrokeMinAlpha = 0.70f

    private fun findUnclampedPipBoyLowAlphaStrokes(
        relPath: String,
        lines: List<String>,
    ): List<Pair<Int, String>> {
        val isDedicatedPipBoyFile = relPath.substringAfterLast('/').startsWith("PipBoy")
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            if (pipBoyLowAlphaStrokeExemptionRegex.find(line) != null) return@forEachIndexed
            val match = pipBoyLowAlphaAccentCopyRegex.find(line) ?: return@forEachIndexed
            val alphaValue = match.groupValues[1].toFloatOrNull() ?: return@forEachIndexed
            if (alphaValue >= pipBoyLowAlphaStrokeMinAlpha) return@forEachIndexed

            val hasStrokeContext = if (pipBoyChromeStrokeContextRegex.find(line) != null) {
                true
            } else if (trimmed.startsWith("val ") || trimmed.startsWith("var ")) {
                false
            } else {
                val strokeStart = (idx - 3).coerceAtLeast(0)
                var found = false
                for (ctxIdx in (idx - 1) downTo strokeStart) {
                    val prevTrimmed = lines[ctxIdx].trim()
                    if (prevTrimmed.endsWith(")") && !prevTrimmed.endsWith("),")) break
                    if (pipBoyChromeStrokeContextRegex.find(lines[ctxIdx]) != null) {
                        found = true
                        break
                    }
                }
                found
            }
            if (!hasStrokeContext) return@forEachIndexed

            val hasPipBoyContext = isDedicatedPipBoyFile || (idx - 12).coerceAtLeast(0).let { start ->
                (start..idx).any { ctxIdx -> pipBoyContextMarkerRegex.find(lines[ctxIdx]) != null }
            }
            if (!hasPipBoyContext) return@forEachIndexed

            hits += (idx + 1) to trimmed
        }
        return hits
    }

    private val themedSurfaceCallRegex = Regex("""\bThemedSurface\s*\(""")
    private val panelSurfaceRoleRegex = Regex("""\brole\s*=\s*ThemedSurfaceRole\.PANEL\b""")
    private val panelSurfaceOverrideArgRegex = Regex("""\b(shape|borderColor)\s*=""")

    private fun findRootPanelSurfaceOverrideViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        var idx = 0
        while (idx < lines.size) {
            val trimmed = lines[idx].trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                idx++
                continue
            }
            val match = themedSurfaceCallRegex.find(lines[idx])
            if (match == null) {
                idx++
                continue
            }
            var parenDepth = 0
            var endIdx = idx
            var sawOpenParen = false
            loop@ while (endIdx < lines.size) {
                val scanLine = lines[endIdx]
                for (ch in scanLine) {
                    if (ch == '(') {
                        parenDepth++
                        sawOpenParen = true
                    } else if (ch == ')') {
                        parenDepth--
                        if (sawOpenParen && parenDepth == 0) {
                            break@loop
                        }
                    }
                }
                endIdx++
            }
            val blockEnd = endIdx.coerceAtMost(lines.lastIndex)
            val isPanelRole = (idx..blockEnd).any { panelSurfaceRoleRegex.find(lines[it]) != null }
            if (isPanelRole) {
                for (lineIdx in idx..blockEnd) {
                    val lineTrimmed = lines[lineIdx].trim()
                    if (lineTrimmed.startsWith("//") || lineTrimmed.startsWith("*")) continue
                    val overrideMatch = panelSurfaceOverrideArgRegex.find(lines[lineIdx])
                    if (overrideMatch != null) {
                        violations += "$relPath:${lineIdx + 1}: ${overrideMatch.groupValues[1]} override on PANEL ThemedSurface ($lineTrimmed)"
                    }
                }
            }
            idx = blockEnd + 1
        }
        return violations
    }

    private val rawDisabledModifierAlphaExemptFiles: Set<String>
        get() = sharedManifest.rawDisabledModifierAlphaExemptFiles

    /**
     * Ratcheted allowlist for pre-existing non-disabled HUD overlay/layout fades that use
     * conditional `Modifier.alpha(if (...) ...)` (HUD edit-mode layout dimming and mini-feed
     * expanded dimming). Do not add disabled controls or increase counts here.
     */
    private val nonDisabledConditionalModifierAlphaAllowlist = mapOf(
        "WorldOverlaySheetHost.kt" to 2,
        "WorldCamFlyActionCluster.kt" to 1,
    )

    private val inlineModifierAlphaExemptionRegex = Regex("""//\s*guardrail-allow-modifier-alpha:\s*\S+""")
    private val rawConditionalModifierAlphaRegex = Regex(
        """\.alpha\s*\(\s*if\s*\([^)]*\)\s*(?:(?:1(?:\.0+)?f?\s+else\s+0?\.\d+f?)|(?:0?\.\d+f?\s+else\s+1(?:\.0+)?f?))\s*\)""",
    )
    private val rawOutfitActionAlphaCallRegex = Regex("""\.alpha\s*\([^)]*\boutfitActionAlpha\s*\(""")
    private val localDisabledAlphaValRegex = Regex(
        """\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=]+)?=\s*(?:if\s*\([^)]*\)\s*(?:(?:1(?:\.0+)?f?\s+else\s+0?\.\d+f?)|(?:0?\.\d+f?\s+else\s+1(?:\.0+)?f?))|[^\n]*\boutfitActionAlpha\s*\()""",
    )
    private val modifierAlphaIdentifierRegex = Regex("""\.alpha\s*\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*\)""")

    private fun findRawDisabledModifierAlphaViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        val disabledAlphaVars = mutableSetOf<String>()
        lines.forEachIndexed { idx, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                return@forEachIndexed
            }
            val codeLine = inlineCommentStripRegex.replace(rawLine, "")
            if (declarationLineRegex.find(trimmed) != null) {
                disabledAlphaVars.clear()
            }
            localDisabledAlphaValRegex.find(codeLine)?.let { match ->
                disabledAlphaVars += match.groupValues[1]
            }
            if (inlineModifierAlphaExemptionRegex.find(rawLine) != null) {
                return@forEachIndexed
            }
            val isConditionalDisabledAlpha = rawConditionalModifierAlphaRegex.find(codeLine) != null
            val isOutfitAlphaCall = rawOutfitActionAlphaCallRegex.find(codeLine) != null
            val isDisabledAlphaVarCall = modifierAlphaIdentifierRegex.find(codeLine)
                ?.groupValues
                ?.get(1)
                ?.let { it in disabledAlphaVars } == true
            if (isConditionalDisabledAlpha || isOutfitAlphaCall || isDisabledAlphaVarCall) {
                violations += "$relPath:${idx + 1}: raw disabled Modifier.alpha(...) -> $trimmed"
            }
        }
        return violations
    }

    @Test
    fun noRawDisabledModifierAlphaOutsideControlTokenHelpers() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in rawDisabledModifierAlphaExemptFiles) continue
            val found = findRawDisabledModifierAlphaViolations(relPath, readSourceLines(file))
            val allowedCount = nonDisabledConditionalModifierAlphaAllowlist[relPath] ?: 0
            if (found.size > allowedCount) {
                violations += found
            }
        }
        assertTrue(
            "Raw disabled Modifier.alpha(...) calls found outside ThemedControlStateTokens.kt and " +
                "SkinNativeControls.kt. Use Modifier.themedEnabledState(enabled) for disabled controls, " +
                "or annotate non-disabled animations/decorative fades with " +
                "`// guardrail-allow-modifier-alpha: <reason>`:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun rawDisabledModifierAlphaGuardrailFlagsConditionalDisabledAlphaAndAllowsExemptions() {
        val sampleLines = listOf(
            "@Composable",
            "fun SampleScreen(enabled: Boolean, disabled: Boolean, pulseAlpha: Float) {",
            "    val rowAlpha = if (enabled) 1f else 0.5f",
            "    val outfitAlpha = InventoryActionLogic.outfitActionAlpha(enabled)",
            "    Box(modifier = Modifier.alpha(if (enabled) 1f else 0.5f)) {}",
            "    Box(modifier = Modifier.alpha(if (disabled) 0.42f else 1f)) {}",
            "    Box(modifier = Modifier.alpha(InventoryActionLogic.outfitActionAlpha(enabled))) {}",
            "    Box(modifier = Modifier.alpha(rowAlpha)) {}",
            "    Box(modifier = Modifier.alpha(outfitAlpha)) {}",
            "    Box(modifier = Modifier.themedEnabledState(enabled)) {}",
            "    Box(modifier = Modifier.alpha(pulseAlpha)) {}",
            "    Box(modifier = Modifier.alpha(0f)) {}",
            "    Box(modifier = Modifier.alpha(if (enabled) 1f else 0.4f)) {} // guardrail-allow-modifier-alpha: decorative fade",
            "}",
        )
        val violations = findRawDisabledModifierAlphaViolations("SampleScreen.kt", sampleLines)
        assertEquals(
            "Expected lines 5..9 to be flagged and themedEnabledState / animation / inline-exempt lines to pass, got: $violations",
            5,
            violations.size,
        )
        assertTrue(violations[0].startsWith("SampleScreen.kt:5: raw disabled"))
        assertTrue(violations[1].startsWith("SampleScreen.kt:6: raw disabled"))
        assertTrue(violations[2].startsWith("SampleScreen.kt:7: raw disabled"))
        assertTrue(violations[3].startsWith("SampleScreen.kt:8: raw disabled"))
        assertTrue(violations[4].startsWith("SampleScreen.kt:9: raw disabled"))
    }

    private val directDisabledAlphaExemptFiles = setOf(
        "components/ThemedControlStateTokens.kt",
    )
    private val directDisabledAlphaRefRegex = Regex("""\bThemedControlStateTokens\.DISABLED_ALPHA\b""")
    private val highContrastDisabledAlphaRefRegex = Regex("""\bHIGH_CONTRAST_DISABLED_ALPHA\b""")
    private val inlineDisabledAlphaExemptionRegex = Regex("""//\s*guardrail-allow-disabled-alpha:\s*\S+""")

    private fun findDirectDisabledAlphaViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                return@forEachIndexed
            }
            val codeLine = inlineCommentStripRegex.replace(rawLine, "")
            if (directDisabledAlphaRefRegex.find(codeLine) == null) {
                return@forEachIndexed
            }
            if (inlineDisabledAlphaExemptionRegex.find(rawLine) != null) {
                return@forEachIndexed
            }
            val windowStart = maxOf(0, idx - 5)
            val windowEnd = minOf(lines.lastIndex, idx + 5)
            val hasHighContrastPairing = (windowStart..windowEnd).any { neighborIdx ->
                val neighborRaw = lines[neighborIdx]
                val neighborTrimmed = neighborRaw.trim()
                if (neighborTrimmed.startsWith("//") || neighborTrimmed.startsWith("*")) {
                    false
                } else {
                    val neighborCode = inlineCommentStripRegex.replace(neighborRaw, "")
                    highContrastDisabledAlphaRefRegex.find(neighborCode) != null
                }
            }
            if (!hasHighContrastPairing) {
                violations += "$relPath:${idx + 1}: direct ThemedControlStateTokens.DISABLED_ALPHA without HIGH_CONTRAST_DISABLED_ALPHA -> $trimmed"
            }
        }
        return violations
    }

    @Test
    fun noDirectDisabledAlphaWithoutHighContrastHandling() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in directDisabledAlphaExemptFiles) continue
            violations += findDirectDisabledAlphaViolations(relPath, readSourceLines(file))
        }
        assertTrue(
            "Direct ThemedControlStateTokens.DISABLED_ALPHA reads found outside ThemedControlStateTokens.kt " +
                "without paired HIGH_CONTRAST_DISABLED_ALPHA handling. Use stateTokens.disabledAlpha, " +
                "Modifier.themedEnabledState(enabled), or pair with HIGH_CONTRAST_DISABLED_ALPHA " +
                "(or annotate intentional exceptions with `// guardrail-allow-disabled-alpha: <reason>`):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun directDisabledAlphaGuardrailFlagsUnpairedReadsAndAllowsHighContrastOrExemptions() {
        val sampleLines = listOf(
            "fun sample(enabled: Boolean, highContrast: Boolean) {",
            "    val bad = if (enabled) 1f else ThemedControlStateTokens.DISABLED_ALPHA",
            "    val allowed = if (enabled) 1f else ThemedControlStateTokens.DISABLED_ALPHA // guardrail-allow-disabled-alpha: intentional fallback",
            "    // ThemedControlStateTokens.DISABLED_ALPHA in comment",
            "    val spacer1 = 1",
            "    val spacer2 = 2",
            "    val spacer3 = 3",
            "    val spacer4 = 4",
            "    val spacer5 = 5",
            "    val good = if (highContrast) {",
            "        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA",
            "    } else {",
            "        ThemedControlStateTokens.DISABLED_ALPHA",
            "    }",
            "}",
        )
        val violations = findDirectDisabledAlphaViolations("SampleControl.kt", sampleLines)
        assertEquals(
            "Expected only line 2 to be flagged, got: $violations",
            1,
            violations.size,
        )
        assertTrue(violations[0].startsWith("SampleControl.kt:2: direct ThemedControlStateTokens.DISABLED_ALPHA"))
    }

    private val onContainerCopyCallStartRegex = Regex(
        """\bon(?:Primary|Secondary|Tertiary|Error)Container\.copy\s*\(""",
    )
    private val alphaParamStartRegex = Regex("""\balpha\s*=\s*""")
    private val floatNumericLiteralRegex = Regex("""(?<![A-Za-z0-9_.])([0-9]+(?:\.[0-9]+)?)[fF]?\b""")

    private fun extractBalancedParenContent(text: String, openParenIndex: Int): String? {
        if (openParenIndex < 0 || openParenIndex >= text.length || text[openParenIndex] != '(') {
            return null
        }
        var depth = 0
        for (i in openParenIndex until text.length) {
            when (text[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) {
                        return text.slice((openParenIndex + 1) until i)
                    }
                }
            }
        }
        return text.drop(openParenIndex + 1)
    }

    private fun hasLowAlphaOnContainerCopy(line: String): Boolean {
        var match = onContainerCopyCallStartRegex.find(line)
        while (match != null) {
            val openParenIdx = match.range.last
            val args = extractBalancedParenContent(line, openParenIdx)
            if (args != null) {
                val alphaMatch = alphaParamStartRegex.find(args)
                val alphaExpr = if (alphaMatch != null) {
                    args.drop(alphaMatch.range.last + 1)
                } else {
                    args
                }
                val hasLowLiteral = generateSequence(floatNumericLiteralRegex.find(alphaExpr)) { it.next() }
                    .any { numMatch ->
                        val value = numMatch.groupValues[1].toFloatOrNull()
                        value != null && value < 1.0f
                    }
                if (hasLowLiteral) return true
            }
            match = match.next()
        }
        return false
    }

    private fun findThemedButtonOnContainerLowAlphaTextViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        var idx = 0
        while (idx < lines.size) {
            val trimmed = lines[idx].trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                idx++
                continue
            }
            val buttonMatch = themedButtonCallRegex.find(lines[idx])
            if (buttonMatch == null) {
                idx++
                continue
            }

            // Walk past the balanced (...) argument list of ThemedButton(...)
            var parenDepth = 0
            var sawOpenParen = false
            var lineIdx = idx
            var col = buttonMatch.range.first
            var closedParenLine = -1
            var closedParenCol = -1
            parenLoop@ while (lineIdx < lines.size) {
                val cur = lines[lineIdx]
                while (col < cur.length) {
                    val ch = cur[col]
                    if (ch == '(') {
                        parenDepth++
                        sawOpenParen = true
                    } else if (ch == ')') {
                        parenDepth--
                        if (sawOpenParen && parenDepth == 0) {
                            closedParenLine = lineIdx
                            closedParenCol = col
                            break@parenLoop
                        }
                    }
                    col++
                }
                lineIdx++
                col = 0
            }

            if (closedParenLine < 0) {
                idx++
                continue
            }

            // Check inside the trailing content lambda { ... } if present
            var braceLine = closedParenLine
            var braceCol = closedParenCol + 1
            var foundLambdaStart = false
            lambdaSearch@ while (braceLine < lines.size && braceLine <= closedParenLine + 2) {
                val cur = lines[braceLine]
                while (braceCol < cur.length) {
                    val ch = cur[braceCol]
                    if (ch == '{') {
                        foundLambdaStart = true
                        break@lambdaSearch
                    } else if (!ch.isWhitespace()) {
                        break@lambdaSearch
                    }
                    braceCol++
                }
                braceLine++
                braceCol = 0
            }

            if (foundLambdaStart) {
                var braceDepth = 0
                var scanLine = braceLine
                var scanCol = braceCol
                var lambdaEndLine = braceLine
                braceLoop@ while (scanLine < lines.size) {
                    val cur = lines[scanLine]
                    while (scanCol < cur.length) {
                        val ch = cur[scanCol]
                        if (ch == '{') {
                            braceDepth++
                        } else if (ch == '}') {
                            braceDepth--
                            if (braceDepth == 0) {
                                lambdaEndLine = scanLine
                                break@braceLoop
                            }
                        }
                        scanCol++
                    }
                    scanLine++
                    scanCol = 0
                }
                for (bodyIdx in braceLine..lambdaEndLine.coerceAtMost(lines.lastIndex)) {
                    val bodyLine = lines[bodyIdx]
                    val bodyTrimmed = bodyLine.trim()
                    if (bodyTrimmed.startsWith("//") || bodyTrimmed.startsWith("*")) continue
                    if (hasLowAlphaOnContainerCopy(bodyLine)) {
                        violations += "$relPath:${bodyIdx + 1}: raw < 1.0f alpha override on on*Container inside ThemedButton ($bodyTrimmed)"
                    }
                }
                idx = lambdaEndLine + 1
            } else {
                idx = closedParenLine + 1
            }
        }
        return violations
    }

    private val nonScrollableModalCallStartRegex = Regex(
        """(?<![A-Za-z0-9_.])(ThemedDialog|ThemedBottomSheet)\s*\(""",
    )
    private val scrollableBodyFalseArgRegex = Regex("""\bscrollableBody\s*=\s*false\b""")
    private val modalScrollableContainerCallRegex = Regex(
        """(?<![A-Za-z0-9_.])(Column|LazyColumn|LazyVerticalGrid|LazyVerticalStaggeredGrid)\s*\(""",
    )
    private val verticalScrollModifierRegex = Regex("""\.verticalScroll\s*\(""")
    private val heightInMaxModifierRegex = Regex("""\.heightIn\s*\([^)]*\bmax\s*=""")
    private val weightModifierRegex = Regex("""\.weight\s*\(""")
    private val composableCallOrControlFlowStartRegex = Regex("""^[A-Z][A-Za-z0-9_]*\s*[({]""")

    private fun stripCommentsPreservingLineCount(lines: List<String>): String {
        val out = StringBuilder()
        var inBlockComment = false
        lines.forEachIndexed { lineIndex, line ->
            if (lineIndex > 0) out.append('\n')
            var i = 0
            var inString = false
            while (i < line.length) {
                val ch = line[i]
                val next = if (i + 1 < line.length) line[i + 1] else '\u0000'
                if (inBlockComment) {
                    if (ch == '*' && next == '/') {
                        out.append("  ")
                        inBlockComment = false
                        i += 2
                    } else {
                        out.append(' ')
                        i++
                    }
                } else if (inString) {
                    out.append(ch)
                    if (ch == '\\' && i + 1 < line.length) {
                        out.append(next)
                        i += 2
                    } else {
                        if (ch == '"') inString = false
                        i++
                    }
                } else if (ch == '/' && next == '/') {
                    while (i < line.length) {
                        out.append(' ')
                        i++
                    }
                } else if (ch == '/' && next == '*') {
                    out.append("  ")
                    inBlockComment = true
                    i += 2
                } else {
                    if (ch == '"') inString = true
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun skipWhitespace(text: String, startIndex: Int): Int {
        var i = startIndex
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun lineNumberAtOffset(text: String, offset: Int): Int {
        var line = 1
        val limit = offset.coerceAtMost(text.length)
        for (i in 0 until limit) {
            if (text[i] == '\n') line++
        }
        return line
    }

    private fun hasTopLevelScrollableBodyFalse(argsText: String): Boolean {
        var parenDepth = 0
        var braceDepth = 0
        var inString = false
        val topLevel = StringBuilder(argsText.length)
        var i = 0
        while (i < argsText.length) {
            val ch = argsText[i]
            if (inString) {
                if (ch == '\\' && i + 1 < argsText.length) {
                    topLevel.append("  ")
                    i += 2
                    continue
                }
                if (ch == '"') inString = false
                topLevel.append(' ')
            } else {
                when (ch) {
                    '"' -> {
                        inString = true
                        topLevel.append(' ')
                    }

                    '(' -> {
                        parenDepth++
                        topLevel.append(' ')
                    }

                    ')' -> {
                        parenDepth--
                        topLevel.append(' ')
                    }

                    '{' -> {
                        braceDepth++
                        topLevel.append(' ')
                    }

                    '}' -> {
                        braceDepth--
                        topLevel.append(' ')
                    }

                    else -> topLevel.append(if (parenDepth == 0 && braceDepth == 0) ch else ' ')
                }
            }
            i++
        }
        return scrollableBodyFalseArgRegex.find(topLevel.toString()) != null
    }

    private fun hasTrailingSiblingComposableInSameBlock(bodyText: String, afterContainerEnd: Int): Boolean {
        var i = skipWhitespace(bodyText, afterContainerEnd)
        var braceDepth = 0
        var parenDepth = 0
        var inString = false
        while (i < bodyText.length) {
            val ch = bodyText[i]
            if (inString) {
                if (ch == '\\' && i + 1 < bodyText.length) {
                    i += 2
                    continue
                }
                if (ch == '"') inString = false
                i++
                continue
            }
            when (ch) {
                '"' -> {
                    inString = true
                    i++
                }

                '(' -> {
                    parenDepth++
                    i++
                }

                ')' -> {
                    if (parenDepth > 0) parenDepth--
                    i++
                }

                '{' -> {
                    braceDepth++
                    i++
                }

                '}' -> {
                    if (braceDepth == 0) return false
                    braceDepth--
                    i++
                }

                else -> {
                    if (braceDepth == 0 && parenDepth == 0 && !ch.isWhitespace() && ch != ';') {
                        val remaining = bodyText.slice(i until bodyText.length)
                        if (composableCallOrControlFlowStartRegex.find(remaining) != null) {
                            return true
                        }
                    }
                    i++
                }
            }
        }
        return false
    }

    private fun findUnweightedMaxHeightScrollableInNonScrollableModalViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val code = stripCommentsPreservingLineCount(lines)
        val violations = mutableListOf<String>()
        var modalMatch = nonScrollableModalCallStartRegex.find(code)
        while (modalMatch != null) {
            val modalName = modalMatch.groupValues[1]
            val openParenIdx = modalMatch.range.last
            val closeParenIdx = findMatchingDelimiter(code, openParenIdx, '(', ')')
            if (closeParenIdx > openParenIdx) {
                val argsText = code.slice((openParenIdx + 1) until closeParenIdx)
                if (hasTopLevelScrollableBodyFalse(argsText)) {
                    val afterParen = skipWhitespace(code, closeParenIdx + 1)
                    if (afterParen < code.length && code[afterParen] == '{') {
                        val closeBodyIdx = findMatchingDelimiter(code, afterParen, '{', '}')
                        if (closeBodyIdx > afterParen) {
                            val bodyText = code.slice((afterParen + 1) until closeBodyIdx)
                            var containerMatch = modalScrollableContainerCallRegex.find(bodyText)
                            while (containerMatch != null) {
                                val containerName = containerMatch.groupValues[1]
                                val cOpenParen = containerMatch.range.last
                                val cCloseParen = findMatchingDelimiter(bodyText, cOpenParen, '(', ')')
                                if (cCloseParen > cOpenParen) {
                                    val cArgs = bodyText.slice((cOpenParen + 1) until cCloseParen)
                                    val isScrollable = containerName != "Column" ||
                                        verticalScrollModifierRegex.find(cArgs) != null
                                    val hasMaxHeight = heightInMaxModifierRegex.find(cArgs) != null
                                    val hasWeight = weightModifierRegex.find(cArgs) != null
                                    if (isScrollable && hasMaxHeight && !hasWeight) {
                                        val afterCArgs = skipWhitespace(bodyText, cCloseParen + 1)
                                        val containerEnd = if (afterCArgs < bodyText.length && bodyText[afterCArgs] == '{') {
                                            val cCloseBrace = findMatchingDelimiter(bodyText, afterCArgs, '{', '}')
                                            if (cCloseBrace > afterCArgs) cCloseBrace + 1 else cCloseParen + 1
                                        } else {
                                            cCloseParen + 1
                                        }
                                        if (hasTrailingSiblingComposableInSameBlock(bodyText, containerEnd)) {
                                            val absOffset = afterParen + 1 + containerMatch.range.first
                                            val lineNo = lineNumberAtOffset(code, absOffset)
                                            violations += "$relPath:$lineNo: unweighted heightIn(max = ...) $containerName " +
                                                "before trailing sibling inside $modalName(scrollableBody = false)"
                                        }
                                    }
                                }
                                containerMatch = containerMatch.next()
                            }
                        }
                    }
                }
            }
            modalMatch = modalMatch.next()
        }
        return violations
    }

    private val screenConfigDimensionsRegex = Regex(
        """\bLocalConfiguration\.current\.screen(?:Width|Height)Dp\b""",
    )
    private val fixedChunkedTwoGridRegex = Regex(
        """\.chunked\s*\(\s*2\s*\)""",
    )
    private val adHocMaxWidthBreakpointRegex = Regex(
        """\bmaxWidth\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)\.dp\b""",
    )
    private val fixedWidthDpModifierRegex = Regex(
        """\.width\s*\(\s*(\d+(?:\.\d+)?)\.dp\s*\)""",
    )
    private val fixedHeightDpModifierRegex = Regex(
        """\.height\s*\(\s*(\d+(?:\.\d+)?)\.dp\s*\)""",
    )

    /**
     * Ratcheted per-file ceiling allowlist for legacy ad-hoc `maxWidth <op> <N>.dp` breakpoint
     * checks under `viewer/ui/` (excluding `WindowPosture.kt` and `0.dp` zero-bounds guards).
     *
     * Do NOT add new files or increase ceilings here; route new breakpoints through shared
     * font-scale-aware helpers in `WindowPosture.kt` and remove entries once migrated to 0.
     */
    private val legacyAdHocMaxWidthBreakpointAllowlist = mapOf(
        "AssetUploadPreviewCards.kt" to 1,
        "ChatRichContent.kt" to 2,
        "ClassicAppShells.kt" to 1,
        "ControllerMappingDiagram.kt" to 1,
        "DestinationScreens.kt" to 1,
        "LoginScreen.kt" to 2,
        "MapScreen.kt" to 2,
        "MeshUploadDialog.kt" to 1,
        "MeshUploadStudioCard.kt" to 3,
        "PlanetScreen.kt" to 1,
        "WorldOverlaySheetHost.kt" to 1,
        "WorldViewportAndOverlayHost.kt" to 1,
        "components/AdaptiveActionBarPrimitives.kt" to 1,
    )

    /**
     * Ratcheted per-file ceiling allowlist for legacy fixed `.width(>= 100.dp)` container
     * modifiers under `viewer/ui/`. Use `.widthIn(...)` or proportional sizing for new UI
     * containers and remove entries once migrated to 0.
     */
    private val legacyFixedWidthContainerAllowlist = mapOf(
        "ChangeThumbnailSheet.kt" to 2,
        "WorldTouchCockpit.kt" to 1,
    )

    /**
     * Ratcheted per-file ceiling allowlist for legacy fixed `.height(>= 40.dp)` container
     * modifiers under `viewer/ui/`. Use `.heightIn(min = ...)` or `.defaultMinSize(minHeight = ...)`
     * so text-bearing containers expand cleanly at 1.5x–2.0x font scale, and remove entries once
     * migrated to 0.
     */
    private val legacyFixedHeightContainerAllowlist = mapOf(
        "AdaptiveNonWorldSplitHost.kt" to 1,
        "AssetUploadPreviewCards.kt" to 1,
        "BugReportUi.kt" to 2,
        "DestinationsGuidePane.kt" to 1,
        "HudOverlayLayoutControls.kt" to 1,
        "InventoryShoppingToolsUi.kt" to 1,
        "OfflineBuildStudioScreen.kt" to 1,
        "components/StatePrimitives.kt" to 1,
        "poser/PoseCaptureDialog.kt" to 3,
    )

    private fun computeLineStartOffsets(lines: List<String>): IntArray {
        val offsets = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            offsets[i] = offset
            offset += lines[i].length + 1
        }
        return offsets
    }

    private fun findScreenConfigDimensionReads(lines: List<String>): List<Pair<Int, String>> {
        if (lines.isEmpty()) return emptyList()
        val code = stripCommentsPreservingOffsets(lines.joinToString("\n"))
        val lineStartOffsets = computeLineStartOffsets(lines)
        val hits = mutableListOf<Pair<Int, String>>()
        generateSequence(screenConfigDimensionsRegex.find(code)) { it.next() }.forEach { match ->
            val lineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val trimmed = lines[lineIdx].trim()
            if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                hits += (lineIdx + 1) to trimmed
            }
        }
        return hits
    }

    private fun findFixedChunkedTwoGrids(lines: List<String>): List<Pair<Int, String>> {
        if (lines.isEmpty()) return emptyList()
        val code = stripCommentsPreservingOffsets(lines.joinToString("\n"))
        val lineStartOffsets = computeLineStartOffsets(lines)
        val hits = mutableListOf<Pair<Int, String>>()
        generateSequence(fixedChunkedTwoGridRegex.find(code)) { it.next() }.forEach { match ->
            val lineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val trimmed = lines[lineIdx].trim()
            if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                hits += (lineIdx + 1) to trimmed
            }
        }
        return hits
    }

    private fun findAdHocMaxWidthBreakpoints(
        relPath: String,
        lines: List<String>,
    ): List<Pair<Int, String>> {
        if (relPath == "WindowPosture.kt" || lines.isEmpty()) return emptyList()
        val code = stripCommentsPreservingOffsets(lines.joinToString("\n"))
        val lineStartOffsets = computeLineStartOffsets(lines)
        val hits = mutableListOf<Pair<Int, String>>()
        generateSequence(adHocMaxWidthBreakpointRegex.find(code)) { it.next() }.forEach { match ->
            val threshold = match.groupValues[1].toDoubleOrNull() ?: return@forEach
            if (threshold == 0.0) return@forEach
            val lineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val trimmed = lines[lineIdx].trim()
            if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                hits += (lineIdx + 1) to trimmed
            }
        }
        return hits
    }

    private fun findFixedWidthContainerModifiers(lines: List<String>): List<Pair<Int, String>> {
        if (lines.isEmpty()) return emptyList()
        val code = stripCommentsPreservingOffsets(lines.joinToString("\n"))
        val lineStartOffsets = computeLineStartOffsets(lines)
        val hits = mutableListOf<Pair<Int, String>>()
        generateSequence(fixedWidthDpModifierRegex.find(code)) { it.next() }.forEach { match ->
            val widthDp = match.groupValues[1].toDoubleOrNull() ?: return@forEach
            if (widthDp < 100.0) return@forEach
            val lineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val trimmed = lines[lineIdx].trim()
            if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                hits += (lineIdx + 1) to trimmed
            }
        }
        return hits
    }

    private fun findFixedHeightContainerModifiers(lines: List<String>): List<Pair<Int, String>> {
        if (lines.isEmpty()) return emptyList()
        val code = stripCommentsPreservingOffsets(lines.joinToString("\n"))
        val lineStartOffsets = computeLineStartOffsets(lines)
        val hits = mutableListOf<Pair<Int, String>>()
        generateSequence(fixedHeightDpModifierRegex.find(code)) { it.next() }.forEach { match ->
            val heightDp = match.groupValues[1].toDoubleOrNull() ?: return@forEach
            if (heightDp < 40.0) return@forEach
            val lineIdx = lineIndexForOffset(lineStartOffsets, match.range.first)
            val trimmed = lines[lineIdx].trim()
            if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                hits += (lineIdx + 1) to trimmed
            }
        }
        return hits
    }

    private fun evaluateRatchetedAllowlist(
        observedHitsByFile: Map<String, List<Pair<Int, String>>>,
        allowlist: Map<String, Int>,
        allowlistName: String,
        label: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        for ((relPath, hits) in observedHitsByFile) {
            if (hits.isEmpty()) continue
            val ceiling = allowlist[relPath]
            if (ceiling == null) {
                for ((lineNo, trimmed) in hits) {
                    violations += "$relPath:$lineNo ($label): $trimmed"
                }
            } else if (hits.size > ceiling) {
                violations += "$relPath: $label count grew from ceiling $ceiling to ${hits.size}"
            }
        }
        for ((relPath, ceiling) in allowlist) {
            val actual = observedHitsByFile[relPath]?.size ?: 0
            if (actual == 0) {
                violations += "$relPath: stale $allowlistName entry " +
                    "(0 remaining $label sites; remove from allowlist, ceiling was $ceiling)"
            }
        }
        return violations
    }

    @Test
    fun adHocMaxWidthBreakpointsStayWithinRatchetedLegacyCeilings() {
        val uiDir = resolveUiDir()
        val observed = mutableMapOf<String, List<Pair<Int, String>>>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val hits = findAdHocMaxWidthBreakpoints(relPath, readSourceLines(file))
            if (hits.isNotEmpty()) {
                observed[relPath] = hits
            }
        }
        val violations = evaluateRatchetedAllowlist(
            observedHitsByFile = observed,
            allowlist = legacyAdHocMaxWidthBreakpointAllowlist,
            allowlistName = "legacyAdHocMaxWidthBreakpointAllowlist",
            label = "ad-hoc maxWidth breakpoint",
        )
        assertTrue(
            "Ad-hoc `maxWidth` breakpoint guardrail violations under viewer/ui/ " +
                "(use shared font-scale-aware helpers in WindowPosture.kt instead of literal maxWidth dp checks):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun fixedWidthContainersStayWithinRatchetedLegacyCeilings() {
        val uiDir = resolveUiDir()
        val observed = mutableMapOf<String, List<Pair<Int, String>>>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val hits = findFixedWidthContainerModifiers(readSourceLines(file))
            if (hits.isNotEmpty()) {
                observed[relPath] = hits
            }
        }
        val violations = evaluateRatchetedAllowlist(
            observedHitsByFile = observed,
            allowlist = legacyFixedWidthContainerAllowlist,
            allowlistName = "legacyFixedWidthContainerAllowlist",
            label = "fixed .width(>=100.dp) container",
        )
        assertTrue(
            "Fixed `.width(>= 100.dp)` container guardrail violations under viewer/ui/ " +
                "(use `.widthIn(...)` or proportional layout weights so text scales cleanly):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun fixedHeightContainersStayWithinRatchetedLegacyCeilings() {
        val uiDir = resolveUiDir()
        val observed = mutableMapOf<String, List<Pair<Int, String>>>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val hits = findFixedHeightContainerModifiers(readSourceLines(file))
            if (hits.isNotEmpty()) {
                observed[relPath] = hits
            }
        }
        val violations = evaluateRatchetedAllowlist(
            observedHitsByFile = observed,
            allowlist = legacyFixedHeightContainerAllowlist,
            allowlistName = "legacyFixedHeightContainerAllowlist",
            label = "fixed .height(>=40.dp) container",
        )
        assertTrue(
            "Fixed `.height(>= 40.dp)` container guardrail violations under viewer/ui/ " +
                "(use `.heightIn(min = ...)` or `.defaultMinSize(minHeight = ...)` so text expands cleanly):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun responsiveLayoutGuardrailsRejectViolationsAndAcceptCommentsAndAdaptiveHelpers() {
        val screenConfigSample = listOf(
            "val w = LocalConfiguration.current.screenWidthDp",
            "val h = LocalConfiguration.current.screenHeightDp",
            "val windowClass = currentLinkpointWindowClass()",
            "// LocalConfiguration.current.screenWidthDp",
            "/* LocalConfiguration.current.screenHeightDp */",
        )
        assertEquals(
            listOf(
                1 to "val w = LocalConfiguration.current.screenWidthDp",
                2 to "val h = LocalConfiguration.current.screenHeightDp",
            ),
            findScreenConfigDimensionReads(screenConfigSample),
        )

        val chunkedSample = listOf(
            "for (pair in items.chunked(2)) {",
            "AdaptiveTwoColumnGrid(items = items) { item, mod -> }",
            "items.chunked(columns)",
            "// items.chunked(2)",
            "/* items.chunked(2) */",
        )
        assertEquals(
            listOf(1 to "for (pair in items.chunked(2)) {"),
            findFixedChunkedTwoGrids(chunkedSample),
        )

        val maxWidthSample = listOf(
            "if (maxWidth >= 360.dp) {",
            "if (maxWidth > 0.dp) {",
            "if (rememberShouldUseExpandedInlineRow(maxWidth)) {",
            "// if (maxWidth < 680.dp)",
            "/* maxWidth < 400.dp */",
        )
        assertEquals(
            listOf(1 to "if (maxWidth >= 360.dp) {"),
            findAdHocMaxWidthBreakpoints("SampleScreen.kt", maxWidthSample),
        )
        assertEquals(
            emptyList<Pair<Int, String>>(),
            findAdHocMaxWidthBreakpoints("WindowPosture.kt", maxWidthSample),
        )

        val fixedSizeSample = listOf(
            "Modifier.width(136.dp)",
            "Modifier.width(48.dp)",
            "Modifier.widthIn(min = 136.dp, max = 240.dp)",
            "Modifier.height(48.dp)",
            "Modifier.height(24.dp)",
            "Modifier.heightIn(min = 48.dp)",
            "// Modifier.width(180.dp).height(64.dp)",
        )
        assertEquals(
            listOf(1 to "Modifier.width(136.dp)"),
            findFixedWidthContainerModifiers(fixedSizeSample),
        )
        assertEquals(
            listOf(4 to "Modifier.height(48.dp)"),
            findFixedHeightContainerModifiers(fixedSizeSample),
        )

        val ratchetViolations = evaluateRatchetedAllowlist(
            observedHitsByFile = mapOf(
                "NewScreen.kt" to listOf(10 to "Modifier.width(140.dp)"),
                "OverCeiling.kt" to listOf(1 to "Modifier.width(120.dp)", 2 to "Modifier.width(160.dp)"),
            ),
            allowlist = mapOf(
                "OverCeiling.kt" to 1,
                "StaleEntry.kt" to 1,
            ),
            allowlistName = "sampleAllowlist",
            label = "fixed width",
        )
        assertEquals(3, ratchetViolations.size)
    }

    /**
     * Ratcheted legacy allowlist of remaining unclamped equal-width multi-button `Row` sites under
     * `viewer/ui/`. Clamped (`maxLines = 1`) and mixed unweighted/weighted multi-button `Row`s have
     * zero tolerance and must use `AdaptiveCardActionBar(..., strategy = AdaptiveCardActionStrategy.STACKED_ROWS)`,
     * `AdaptiveContentActionRow`, or `ThemedFlowActionRow`. Do not add new files or increase counts.
     */
    private val legacyUngatedMultiButtonRowAllowlist = mapOf(
        "AppearanceEditorTab.kt" to 1,
        "AreaSearchPanel.kt" to 2,
        "AutoReplaceSettingsScreen.kt" to 1,
        "BackupRestoreResetSection.kt" to 5,
        "BomLayerManagerTab.kt" to 1,
        "BugReportUi.kt" to 3,
        "BuildStudioLegacyMaterialSection.kt" to 1,
        "BuildStudioPbrSection.kt" to 1,
        "BuildStudioShapeTab.kt" to 1,
        "BuildStudioTextureTab.kt" to 2,
        "CalendarScreen.kt" to 1,
        "ChatRichContent.kt" to 1,
        "ChatTranslationSettingsSection.kt" to 1,
        "ConferenceConversation.kt" to 1,
        "EstateCovenantTab.kt" to 1,
        "EstateToolsSection.kt" to 4,
        "GroupDetailView.kt" to 1,
        "GroupsScreen.kt" to 1,
        "LoginScreen.kt" to 2,
        "McpHudOverlays.kt" to 1,
        "MeshAssetIntegrityScannerPanel.kt" to 1,
        "MeshUploadDialog.kt" to 1,
        "MicSoundRecorderDialog.kt" to 1,
        "MyLandScreen.kt" to 1,
        "NotificationCenterUi.kt" to 5,
        "ObjectBuySheet.kt" to 1,
        "OfflineGridCards.kt" to 2,
        "ParcelAdminScreen.kt" to 5,
        "ParcelObjectsSection.kt" to 1,
        "PoserDrawer.kt" to 1,
        "RezStudioPlanWizardDialog.kt" to 1,
        "RoutinesAndRulesScreen.kt" to 2,
        "SettingsScreen.kt" to 1,
        "SharedMultiGridCacheComponents.kt" to 1,
        "TryOnSandboxUi.kt" to 1,
        "WorldCameraControlsSheet.kt" to 1,
        "components/BlockKeypad.kt" to 1,
        "components/LinkpointAsyncStateView.kt" to 1,
        "poser/PoseCaptureDialog.kt" to 1,
        "qr/QrPairingSheet.kt" to 1,
    )

    private data class UngatedMultiButtonRowHit(
        val line: Int,
        val summary: String,
        val isClamped: Boolean,
        val isMixedWeight: Boolean,
    )

    private val rowCallStartRegex = Regex("""(?<![A-Za-z0-9_.])Row\s*(?:\(|(?=\{))""")
    private val horizontalScrollRegex = Regex("""\bhorizontalScroll\b""")
    private val nestedLayoutCallStartRegex = Regex("""(?<![A-Za-z0-9_.])(?:Column|Row|ThemedFlowActionRow)\s*(?:\(|(?=\{))""")
    private val textCallRegex = Regex("""(?<![A-Za-z0-9_.])Text\s*\(""")
    private val maxLinesOneRegex = Regex("""\bmaxLines\s*=\s*1\b""")
    private val multiButtonRowWeightModifierRegex = Regex("""\.weight\s*\(""")
    private val elseBranchBetweenRegex = Regex("""\}\s*else\b""")
    private val ifBranchStartRegex = Regex("""\bif\s*\([^)]*\)\s*\{\s*$""")
    private val compactRowGateRegex = Regex(
        """\b(?:isCompactActionBarSpace|isCompact|isCompactPhone|compactWidth|fontScale\s*>=|currentEffectiveFontScale|effectiveFontScale)\b""",
    )

    private fun stripCommentsAndStringsPreservingLines(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            if (c == '/' && i + 1 < n && source[i + 1] == '/') {
                while (i < n && source[i] != '\n') {
                    out.append(' ')
                    i++
                }
            } else if (c == '/' && i + 1 < n && source[i + 1] == '*') {
                out.append("  ")
                i += 2
                while (i < n) {
                    if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                        out.append("  ")
                        i += 2
                        break
                    }
                    out.append(if (source[i] == '\n') '\n' else ' ')
                    i++
                }
            } else if (c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                out.append("   ")
                i += 3
                while (i < n) {
                    if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                        out.append("   ")
                        i += 3
                        break
                    }
                    out.append(if (source[i] == '\n') '\n' else ' ')
                    i++
                }
            } else if (c == '"') {
                out.append(' ')
                i++
                while (i < n) {
                    if (source[i] == '\\' && i + 1 < n) {
                        out.append("  ")
                        i += 2
                    } else if (source[i] == '"') {
                        out.append(' ')
                        i++
                        break
                    } else {
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun findMatchingDelimiterIndex(text: String, openIndex: Int, openChar: Char, closeChar: Char): Int {
        var depth = 0
        for (idx in openIndex until text.length) {
            when (text[idx]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return idx
                }
            }
        }
        return -1
    }

    private fun countNewlinesBefore(text: String, endExclusive: Int): Int {
        var count = 0
        val limit = endExclusive.coerceAtMost(text.length)
        for (idx in 0 until limit) {
            if (text[idx] == '\n') count++
        }
        return count
    }

    private fun findUngatedMultiButtonRows(relPath: String, lines: List<String>): List<UngatedMultiButtonRowHit> {
        if (relPath == "components/AdaptiveActionBarPrimitives.kt") return emptyList()
        val raw = lines.joinToString("\n")
        val clean = stripCommentsAndStringsPreservingLines(raw)
        val hits = mutableListOf<UngatedMultiButtonRowHit>()

        var rowMatch = rowCallStartRegex.find(clean, 0)
        while (rowMatch != null) {
            val pos = rowMatch.range.last
            var header = ""
            val braceStart = if (clean[pos] == '(') {
                val endParen = findMatchingDelimiterIndex(clean, pos, '(', ')')
                if (endParen == -1) {
                    rowMatch = rowCallStartRegex.find(clean, rowMatch.range.last + 1)
                    continue
                }
                header = clean.slice(pos..endParen)
                var k = endParen + 1
                while (k < clean.length && clean[k].isWhitespace()) k++
                if (k < clean.length && clean[k] == '{') k else -1
            } else {
                pos
            }
            if (braceStart != -1 && horizontalScrollRegex.find(header) == null) {
                val braceEnd = findMatchingDelimiterIndex(clean, braceStart, '{', '}')
                if (braceEnd != -1) {
                    val body = clean.slice(braceStart..braceEnd)
                    val buttons = mutableListOf<Triple<Int, Boolean, Pair<Boolean, Boolean>>>()
                    var btnMatch = themedButtonCallRegex.find(body, 0)
                    while (btnMatch != null) {
                        val bp = btnMatch.range.last
                        val be = findMatchingDelimiterIndex(body, bp, '(', ')')
                        if (be != -1) {
                            val bHeader = body.slice(bp..be)
                            var bk = be + 1
                            while (bk < body.length && body[bk].isWhitespace()) bk++
                            val bBody = if (bk < body.length && body[bk] == '{') {
                                val bbe = findMatchingDelimiterIndex(body, bk, '{', '}')
                                if (bbe != -1) body.slice(bk..bbe) else ""
                            } else {
                                ""
                            }
                            var nestedInLayout = false
                            if (btnMatch.range.first > 1) {
                                val prefix = body.slice(1 until btnMatch.range.first)
                                var layoutMatch = nestedLayoutCallStartRegex.find(prefix, 0)
                                while (layoutMatch != null) {
                                    val lp = layoutMatch.range.last + 1
                                    val lBrace = if (body[lp] == '(') {
                                        val le = findMatchingDelimiterIndex(body, lp, '(', ')')
                                        if (le != -1) {
                                            var lk = le + 1
                                            while (lk < body.length && body[lk].isWhitespace()) lk++
                                            if (lk < body.length && body[lk] == '{') lk else -1
                                        } else {
                                            -1
                                        }
                                    } else {
                                        lp
                                    }
                                    if (lBrace != -1) {
                                        val lbe = findMatchingDelimiterIndex(body, lBrace, '{', '}')
                                        if (lbe != -1 && btnMatch.range.first in (lBrace + 1) until lbe) {
                                            nestedInLayout = true
                                            break
                                        }
                                    }
                                    layoutMatch = nestedLayoutCallStartRegex.find(prefix, layoutMatch.range.last + 1)
                                }
                            }
                            if (!nestedInLayout) {
                                val hasText = textCallRegex.find(bBody) != null
                                val hasClamp = maxLinesOneRegex.find(bBody) != null
                                val hasWeight = multiButtonRowWeightModifierRegex.find(bHeader) != null
                                buttons += Triple(btnMatch.range.first, hasText, hasClamp to hasWeight)
                            }
                        }
                        btnMatch = themedButtonCallRegex.find(body, btnMatch.range.last + 1)
                    }

                    val hasAnyText = buttons.any { it.second }
                    val isMutuallyExclusiveIfElse = if (buttons.size == 2) {
                        val between = body.slice(buttons[0].first until buttons[1].first)
                        val beforeFirst = body.slice(0 until buttons[0].first).trimEnd()
                        elseBranchBetweenRegex.find(between) != null && ifBranchStartRegex.find(beforeFirst) != null
                    } else {
                        false
                    }
                    if (buttons.size >= 2 && hasAnyText && !isMutuallyExclusiveIfElse) {
                        val lineNo = countNewlinesBefore(raw, rowMatch.range.first) + 1
                        val ctxStart = (lineNo - 35).coerceAtLeast(0)
                        val ctx = lines.subList(ctxStart, lineNo.coerceAtMost(lines.size)).joinToString("\n")
                        if (compactRowGateRegex.find(ctx) == null) {
                            val isClamped = buttons.any { it.third.first }
                            val anyWeighted = buttons.any { it.third.second }
                            val allWeighted = buttons.all { it.third.second }
                            val isMixedWeight = anyWeighted && !allWeighted
                            val snippet = lines.getOrNull(lineNo - 1)?.trim().orEmpty()
                            hits += UngatedMultiButtonRowHit(
                                line = lineNo,
                                summary = snippet,
                                isClamped = isClamped,
                                isMixedWeight = isMixedWeight,
                            )
                        }
                    }
                }
            }
            rowMatch = rowCallStartRegex.find(clean, rowMatch.range.last + 1)
        }
        return hits
    }

    @Test
    fun multiButtonRowsAvoidClampedOrMixedWeightsAndStayWithinRatchetedLegacyCeilings() {
        val uiDir = resolveUiDir()
        val highRiskViolations = mutableListOf<String>()
        val observedLegacy = mutableMapOf<String, List<Pair<Int, String>>>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val hits = findUngatedMultiButtonRows(relPath, readSourceLines(file))
            val legacyHits = mutableListOf<Pair<Int, String>>()
            for (hit in hits) {
                if (hit.isClamped || hit.isMixedWeight) {
                    val reasons = buildList {
                        if (hit.isClamped) add("maxLines=1")
                        if (hit.isMixedWeight) add("mixed unweighted/weighted buttons")
                    }.joinToString(" + ")
                    highRiskViolations += "$relPath:${hit.line} ($reasons): ${hit.summary}"
                } else {
                    legacyHits += hit.line to hit.summary
                }
            }
            if (legacyHits.isNotEmpty()) {
                observedLegacy[relPath] = legacyHits
            }
        }

        assertTrue(
            "Found high-risk un-gated multi-button Row(s) with maxLines=1 or mixed unweighted/weighted " +
                "buttons under viewer/ui/. Migrate to AdaptiveCardActionBar(..., strategy = " +
                "AdaptiveCardActionStrategy.STACKED_ROWS), AdaptiveContentActionRow, or ThemedFlowActionRow:\n" +
                highRiskViolations.joinToString("\n"),
            highRiskViolations.isEmpty(),
        )

        val ratchetViolations = evaluateRatchetedAllowlist(
            observedHitsByFile = observedLegacy,
            allowlist = legacyUngatedMultiButtonRowAllowlist,
            allowlistName = "legacyUngatedMultiButtonRowAllowlist",
            label = "un-gated multi-button Row",
        )
        assertTrue(
            "Un-gated multi-button Row guardrail violations under viewer/ui/ " +
                "(use AdaptiveCardActionBar(..., strategy = AdaptiveCardActionStrategy.STACKED_ROWS) " +
                "instead of adding new un-gated multi-button Rows):\n" +
                ratchetViolations.joinToString("\n"),
            ratchetViolations.isEmpty(),
        )
    }

    @Test
    fun multiButtonRowGuardrailClassifiesClampedMixedAndExemptRows() {
        val clampedSample = listOf(
            "Row(modifier = Modifier.fillMaxWidth()) {",
            "    ThemedButton(onClick = {}, modifier = Modifier.weight(1f)) {",
            "        Text(\"Confirm\", maxLines = 1, overflow = TextOverflow.Ellipsis)",
            "    }",
            "    ThemedButton(onClick = {}, modifier = Modifier.weight(1f)) {",
            "        Text(\"Cancel\")",
            "    }",
            "}",
        )
        val clampedHits = findUngatedMultiButtonRows("SampleDialog.kt", clampedSample)
        assertEquals(1, clampedHits.size)
        assertTrue(clampedHits.first().isClamped)
        assertEquals(false, clampedHits.first().isMixedWeight)

        val mixedSample = listOf(
            "Row(modifier = Modifier.fillMaxWidth()) {",
            "    ThemedButton(onClick = {}, modifier = Modifier.weight(1f)) {",
            "        Text(\"Retry\")",
            "    }",
            "    ThemedButton(onClick = {}) {",
            "        Text(\"Cancel\")",
            "    }",
            "}",
        )
        val mixedHits = findUngatedMultiButtonRows("SampleCard.kt", mixedSample)
        assertEquals(1, mixedHits.size)
        assertEquals(false, mixedHits.first().isClamped)
        assertTrue(mixedHits.first().isMixedWeight)

        val scrollingSample = listOf(
            "Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {",
            "    ThemedButton(onClick = {}) { Text(\"One\", maxLines = 1) }",
            "    ThemedButton(onClick = {}) { Text(\"Two\", maxLines = 1) }",
            "}",
        )
        assertEquals(emptyList<UngatedMultiButtonRowHit>(), findUngatedMultiButtonRows("SampleBar.kt", scrollingSample))

        val gatedSample = listOf(
            "val isCompact = isCompactActionBarSpace(maxWidth, currentEffectiveFontScale())",
            "if (!isCompact) {",
            "    Row(modifier = Modifier.fillMaxWidth()) {",
            "        ThemedButton(onClick = {}, modifier = Modifier.weight(1f)) { Text(\"A\", maxLines = 1) }",
            "        ThemedButton(onClick = {}) { Text(\"B\") }",
            "    }",
            "}",
        )
        assertEquals(emptyList<UngatedMultiButtonRowHit>(), findUngatedMultiButtonRows("GatedCard.kt", gatedSample))

        val mutuallyExclusiveSample = listOf(
            "Row(modifier = Modifier.fillMaxWidth()) {",
            "    if (canConfirm) {",
            "        ThemedButton(onClick = {}) { Text(\"Confirm\", maxLines = 1) }",
            "    } else {",
            "        ThemedButton(onClick = {}) { Text(\"Retry\", maxLines = 1) }",
            "    }",
            "}",
        )
        assertEquals(emptyList<UngatedMultiButtonRowHit>(), findUngatedMultiButtonRows("BranchCard.kt", mutuallyExclusiveSample))

        assertEquals(
            emptyList<UngatedMultiButtonRowHit>(),
            findUngatedMultiButtonRows("components/AdaptiveActionBarPrimitives.kt", clampedSample),
        )
    }
}

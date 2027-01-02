package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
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
        val uiKotlinSourceRoots: List<String>,
        val decorativeOrGlassGatedSurfaceFillCounts: Map<String, Int>,
        val verifiedContainerAlphaExemptionFiles: Set<String>,
        val selfTintedSemanticFillHelperExemptFiles: Set<String>,
        val rawDisabledModifierAlphaExemptFiles: Set<String>,
        val windowContainerSizeBreakpointExemptFiles: Set<String>,
        val nonSpacingInlineExemptionAllowlists: Map<String, Set<String>>,
        val win95ChromeBevelGuardedFiles: List<String>,
        val brutalistWireframeChromeIdentityExemptFiles: Set<String>,
        val rigidAdaptiveRowExemptFiles: Set<String>,
    )

    private fun Map<String, Any>.requireStringList(key: String): List<String> {
        val raw = this[key] as? List<*> ?: error("Manifest key '$key' must be a JSON string array")
        return raw.map { item ->
            (item as? String)?.takeIf { it.isNotBlank() }
                ?: error("Manifest key '$key' contains invalid entry: $item")
        }
    }

    private fun Map<String, Any>.requireStringSet(key: String): Set<String> = requireStringList(key).toSet()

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

    private fun Map<String, Any>.requireStringSetMap(key: String): Map<String, Set<String>> {
        val raw = this[key] as? Map<*, *> ?: error("Manifest key '$key' must be a JSON object")
        val out = LinkedHashMap<String, Set<String>>()
        for ((k, v) in raw) {
            val strKey = (k as? String)?.takeIf { it.isNotBlank() }
                ?: error("Manifest key '$key' contains invalid key: $k")
            val listVal = v as? List<*> ?: error("Manifest key '$key' entry '$strKey' must be a JSON string array")
            out[strKey] = listVal.map { item ->
                (item as? String)?.takeIf { it.isNotBlank() }
                    ?: error("Manifest key '$key' entry '$strKey' contains invalid item: $item")
            }.toSet()
        }
        return out
    }

    private fun readManifestJsonObject(relPath: String): Map<String, Any> {
        val manifestFile = File(resolveRepoRoot(), relPath)
        val rawText = manifestFile.inputStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
        return SimpleJsonParser(rawText).parseObject()
    }

    private val sharedManifest: SharedUiTokenExemptionManifest by lazy {
        val root = readManifestJsonObject("tools/ci/ui_token_exemption_manifest.json")
        val version = root["schema_version"] as? Int
            ?: error("Manifest missing integer 'schema_version'")
        SharedUiTokenExemptionManifest(
            schemaVersion = version,
            rawMap = root,
            uiKotlinSourceRoots = root.requireStringList("ui_kotlin_source_roots"),
            decorativeOrGlassGatedSurfaceFillCounts = root.requireIntMap("decorative_or_glass_gated_surface_fill_counts"),
            verifiedContainerAlphaExemptionFiles = root.requireStringSet("verified_container_alpha_exemption_files"),
            selfTintedSemanticFillHelperExemptFiles = root.requireStringSet("self_tinted_semantic_fill_helper_exempt_files"),
            rawDisabledModifierAlphaExemptFiles = root.requireStringSet("raw_disabled_modifier_alpha_exempt_files"),
            windowContainerSizeBreakpointExemptFiles = root.requireStringSet("window_container_size_breakpoint_exempt_files"),
            nonSpacingInlineExemptionAllowlists = root.requireStringSetMap("non_spacing_inline_exemption_allowlists"),
            win95ChromeBevelGuardedFiles = root.requireStringList("win95_chrome_bevel_guarded_files"),
            brutalistWireframeChromeIdentityExemptFiles = root.requireStringSet("brutalist_wireframe_chrome_identity_exempt_files"),
            rigidAdaptiveRowExemptFiles = root.requireStringSet("rigid_adaptive_row_exempt_files"),
        )
    }

    @Test
    fun uiTokenExemptionManifestIsValidAndMatchesRepoFiles() {
        val repoRoot = resolveRepoRoot()
        val uiDirs = resolveUiDirs()
        val manifest = sharedManifest
        assertEquals("Expected ui_token_exemption_manifest.json schema_version == 1", 1, manifest.schemaVersion)
        assertTrue(
            "Manifest list 'ui_kotlin_source_roots' should not be empty",
            manifest.uiKotlinSourceRoots.isNotEmpty(),
        )
        for (relRoot in manifest.uiKotlinSourceRoots) {
            assertTrue(
                "Manifest ui_kotlin_source_roots references missing directory: $relRoot",
                File(repoRoot, relRoot).isDirectory,
            )
        }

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
            "window_container_size_breakpoint_exempt_files",
            "circle_shape_exempt_files",
            "brutalist_wireframe_chrome_identity_exempt_files",
        )
        for (key in requiredUiFileListKeys) {
            val entries = manifest.rawMap.requireStringSet(key)
            assertTrue("Manifest list '$key' should not be empty", entries.isNotEmpty())
            for (relUi in entries) {
                assertTrue(
                    "Manifest key '$key' references missing UI file: $relUi",
                    uiDirs.any { File(it, relUi).isFile },
                )
            }
        }

        val markers = manifest.rawMap["inline_exemption_markers"] as? Map<*, *>
            ?: error("Manifest missing 'inline_exemption_markers'")
        assertTrue("Manifest inline_exemption_markers should not be empty", markers.isNotEmpty())

        for ((relUi, count) in manifest.decorativeOrGlassGatedSurfaceFillCounts) {
            assertTrue("Count for $relUi must be > 0", count > 0)
            assertTrue(
                "Manifest surface fill count references missing UI file: $relUi",
                uiDirs.any { File(it, relUi).isFile },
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

    private fun resolveUiDirs(): List<File> {
        val repoRoot = resolveRepoRoot()
        return sharedManifest.uiKotlinSourceRoots.map { relRoot ->
            val dir = File(repoRoot, relRoot)
            check(dir.isDirectory) {
                "Could not locate UI Kotlin source root '$relRoot' declared in tools/ci/ui_token_exemption_manifest.json from ${repoRoot.absolutePath}"
            }
            dir
        }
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

    private fun listUiKotlinFiles(uiDir: File): List<Pair<String, File>> = (listOf(uiDir) + resolveUiDirs())
        .distinctBy { it.canonicalFile }
        .flatMap { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .map { dir.toPath().relativize(it.toPath()).toString().replace('\\', '/') to it }
                .toList()
        }
        .sortedBy { it.first }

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

    private val rawBlackWhiteRegex = Regex(
        """\bColor\.(White|Black|DarkGray|Gray|LightGray|Red|Green|Blue|Yellow|Cyan|Magenta)\b""",
    )

    // Shared descriptive multi-word rationale pattern (at least 2 words of >= 2 chars starting with alphanumeric).
    private val waiverRationalePattern = """[A-Za-z0-9][A-Za-z0-9_./():-]+\s+[A-Za-z0-9][A-Za-z0-9_./():-]+"""
    private val waiverColonRationaleRegex = Regex("""^\s*:\s*$waiverRationalePattern""")
    private val nonSpacingInlineWaiverMarkers = listOf(
        "guardrail-allow-hardcoded-color",
        "guardrail-allow-container-alpha",
        "guardrail-allow-self-tinted-fill",
        "guardrail-allow-hardcoded-font-size",
        "guardrail-allow-pipboy-low-alpha-stroke",
        "guardrail-allow-modifier-alpha",
        "guardrail-allow-disabled-border",
        "guardrail-allow-contrast-clamped-border",
        "guardrail-allow-raw-bevel3d",
        "guardrail-allow-disabled-alpha",
    )
    private val nonSpacingInlineWaiverRegex = Regex(
        """//\s*(${nonSpacingInlineWaiverMarkers.joinToString("|") { Regex.escape(it) }})\b([^\n]*)""",
    )

    private val rawHexColorRegex = Regex("""\bColor\s*\(\s*0[xX][0-9A-Fa-f_]+[lL]?\s*\)""")
    private val inlineColorExemptionRegex = Regex("""//\s*guardrail-allow-hardcoded-color:\s*$waiverRationalePattern""")
    private val semanticContainerCopyAlphaRegex = Regex(
        """\b(?:primary|secondary|tertiary|error)Container\.copy\s*\([^)]*?\balpha\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b[^)]*\)""",
    )
    private val inlineContainerAlphaExemptionRegex = Regex("""//\s*guardrail-allow-container-alpha:\s*$waiverRationalePattern""")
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
    private val inlineSelfTintedFillExemptionRegex = Regex("""//\s*guardrail-allow-self-tinted-fill:\s*$waiverRationalePattern""")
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
        "ParcelBoundsSelector.kt",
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
    private val literalSpacedByRegex = Regex(
        """\bArrangement\.spacedBy\s*\(\s*(?:space\s*=\s*)?""" +
            """(?:\d+(?:\.\d+)?\.dp\b""" +
            """|if\s*\((?:[^()]|\([^()]*\))*\)\s*(?:\{\s*)?""" +
            """(?:\d+(?:\.\d+)?\.dp\b|(?:[^,()]|\([^()]*\))+?\belse\s+(?:\{\s*)?\d+(?:\.\d+)?\.dp\b))""",
    )
    private val inlineLiteralSpacingExemptionRegex = Regex("""//\s*guardrail-allow-literal-spacing:\s*$waiverRationalePattern""")
    private val densityTokenRefRegex = Regex(
        """\b(?:LocalLinkpointDensity|densityTokens|microSpacing|compactSpacing|itemSpacing|listSpacing|sectionSpacing|spacingUnit)\b|layout\.look\.gap""",
    )
    private val zeroContentPaddingRegex = Regex("""\bcontentPadding\s*=\s*PaddingValues\s*\(\s*0\.dp\s*\)""")
    private val inlineZeroPaddingExemptionRegex = Regex("""//\s*guardrail-allow-zero-padding:\s*$waiverRationalePattern""")
    private val paddingCallStartRegex = Regex("""\.padding\s*\(""")
    private val contentPaddingCallStartRegex = Regex("""\bcontentPadding\s*=\s*PaddingValues\s*\(""")
    private val spacerCallStartRegex = Regex("""(?<![A-Za-z0-9_.])Spacer\s*\(""")
    private val dpLiteralValueRegex = Regex("""(?<![A-Za-z0-9_.])(\d+(?:\.\d+)?)\.dp\b""")
    private val inlineLiteralPaddingExemptionRegex = Regex("""//\s*guardrail-allow-literal-padding:\s*$waiverRationalePattern""")
    private val inlineLiteralContentPaddingExemptionRegex = Regex(
        """//\s*guardrail-allow-literal-(?:content-)?padding:\s*$waiverRationalePattern""",
    )
    private val inlineLiteralSpacerExemptionRegex = Regex(
        """//\s*guardrail-allow-literal-(?:spacer|padding):\s*$waiverRationalePattern""",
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
    private val inlineFontSizeExemptionRegex = Regex("""//\s*guardrail-allow-hardcoded-font-size:\s*$waiverRationalePattern""")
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
        "components/AccessibleToggleAndMenuControls.kt",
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
        "components/ThemedCardsAndClickableSurfaces.kt",
        "components/ThemedDockedSheetSurface.kt",
        "components/ThemedSurfacesAndCards.kt",
        "components/ThemedTextFields.kt",
        "components/SkinCheckboxControl.kt",
        "components/SkinRadioControl.kt",
        "components/SkinSliderControl.kt",
        "components/SkinSwitchControl.kt",
        "components/UndoSnackbar.kt",
        "components/ThemedDialog.kt",
    )

    /**
     * Core chrome wrapper files permitted to call raw Material 3 `HorizontalDivider` /
     * `VerticalDivider`.
     */
    private val coreDividerWrapperFiles = setOf(
        "components/ThemedSelectionControls.kt",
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

    private val rawDialogExemptFiles = setOf(
        "components/ThemedDialog.kt",
        "components/AccessibleModalOverlayHost.kt",
    )

    private val rawDropdownMenuExemptFiles = setOf(
        "components/ThemedDialogsAndMenus.kt",
    )

    /**
     * Shared UI wrapper files that legitimately delegate to raw Material 3 interactive,
     * container, modal, snackbar, or progress primitives.
     */
    private val rawMaterial3ControlExemptFiles = setOf(
        "components/ThemedControls.kt",
        "components/ThemedDialogsAndMenus.kt",
        "components/ThemedSelectionControls.kt",
        "components/ThemedTextFields.kt",
        "components/SkinSliderControl.kt",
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
        // Geometric viewport optics (3 files)
        "GamepadActionWheelOverlay.kt" to 1,
        "WorldRadialPieMenu.kt" to 1,
        "WorldViewportLabelsAndReticle.kt" to 2,
        // Shell & skin-native circular controls
        "components/LiquidGlassShaders.kt" to 1,
        "components/SkinRadioControl.kt" to 9,
        "components/SkinSliderControl.kt" to 1,
        "components/SkinSwitchControl.kt" to 2,
    )

    /**
     * Narrow allowlist for any non-comment, non-import [CircleShape] reference (including helper
     * functions and property assignments outside direct composable arguments). Restricted strictly
     * to the 3 geometric optics files and shell / skin-native / core shape-inspection files.
     */
    private val circleShapeExpressionAllowlist: Set<String>
        get() = sharedManifest.rawMap.requireStringSet("circle_shape_exempt_files")

    private val drawRoundRectCallRegex = Regex("""(?<![A-Za-z0-9_])drawRoundRect\s*\(""")
    private val chamferBranchContextRegex = Regex(
        """\b(?:HudOverlayCornerStyle\.(?:CHAMFER|ROUNDED)|SegmentedMeterCornerStyle\.CHAMFER|SliderTrackStyle\.CHAMFERED|CardStyle\.CHAMFER|isChamfered|drawChamferedRect|buildChamferedRectPath|setChamferedRect)\b""",
    )
    private val whenKeywordRegex = Regex("""\bwhen\b""")
    private val ifKeywordParenRegex = Regex("""\bif\s*\(""")
    private val elseKeywordRegex = Regex("""\belse\b""")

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
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            // Listed files are exempt regardless of count (no ceiling).
            if (relPath in decorativeOrGlassGatedSurfaceFillCounts) continue
            violations += findSubFloorHudSurfaceFillViolations(relPath, readSourceLines(file))
        }
        assertTrue(
            "Found hardcoded translucent surface fills under viewer/ui/ outside the exempt list:\n" +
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
            relPath = "WorldMovementPadOverlay.kt",
            lines = sampleLines,
            allowInlineExemption = true,
        )
        assertEquals(
            "Expected allowlisted files to permit documented guardrail-allow-container-alpha exemptions while still rejecting empty or unguarded fills, got: $allowlistedViolations",
            listOf(
                "WorldMovementPadOverlay.kt:1: val a = cs.primaryContainer.copy(alpha = 0.35f)",
                "WorldMovementPadOverlay.kt:2: val b = cs.secondaryContainer.copy(alpha = 0.6f)",
                "WorldMovementPadOverlay.kt:3: val c = cs.tertiaryContainer.copy(alpha = 0.45f)",
                "WorldMovementPadOverlay.kt:4: val d = cs.errorContainer.copy(alpha = 0.70f)",
                "WorldMovementPadOverlay.kt:5: val e = cs.primaryContainer.copy(alpha = 0.50f) // guardrail-allow-container-alpha:",
                "WorldMovementPadOverlay.kt:6: val f = cs.primaryContainer.copy(alpha = 0.22f)",
                "WorldMovementPadOverlay.kt:7: val g = cs.primaryContainer.copy(alpha = 0.16f)",
                "WorldMovementPadOverlay.kt:12: val k = cs.primaryContainer.copy(",
                "WorldMovementPadOverlay.kt:15: val l = cs.tertiaryContainer.copy(",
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
            findSelfTintedSemanticFillViolations("components/AccessibleControlDefaults.kt", sampleLines),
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
        // Listed files are exempt regardless of hit count (no ceiling);
        // stale/slack allowlist entries do not fail.
        val violations = mutableListOf<String>()
        val seenFiles = mutableSetOf<String>()
        for ((relPath, lines) in files) {
            seenFiles += relPath
            if (relPath in wrappers) continue
            val hits = hitCounter(relPath, lines)
            if (hits.isEmpty() || relPath in allowlist) continue
            for ((lineNo, trimmed) in hits) {
                violations += "$relPath:$lineNo (unlisted $itemLabel): $trimmed"
            }
        }
        if (wrappersName != null) {
            for (wrapperPath in wrappers) {
                if (wrapperPath !in seenFiles) {
                    violations += "$wrapperPath: stale $wrappersName entry (file not found under viewer/ui/)"
                }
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
            allowlist = emptyMap(),
        )

        assertTrue(
            "Found literal CornerRadius(<n>.dp.toPx()) calls (zero-allowlist; " +
                "derive Canvas corner radii from LocalLinkpointLayout.current corner tokens instead):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun literalCornerRadiusGuardrailRejectsSyntheticCallsAndIgnoresStaleAllowlistEntries() {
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
            "Expected exactly 1 violation (synthetic literal call; stale entry ignored), got: $violations",
            violations.size == 1,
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
        val codeLines = lines.map { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                ""
            } else {
                inlineCommentStripRegex.replace(line, "")
            }
        }
        val joined = codeLines.joinToString("\n")
        val violations = mutableListOf<String>()
        var match = literalSpacedByRegex.find(joined)
        while (match != null) {
            var idx = 0
            for (pos in 0 until match.range.first) {
                if (joined[pos] == '\n') idx++
            }
            val rawLine = lines[idx]
            val prevLine = if (idx > 0) lines[idx - 1] else ""
            val exempted = inlineLiteralSpacingExemptionRegex.find(rawLine) != null ||
                inlineLiteralSpacingExemptionRegex.find(prevLine) != null
            if (!exempted) {
                violations += "$relPath:${idx + 1}: ${rawLine.trim()}"
            }
            match = match.next()
        }
        return violations
    }

    @Test
    fun hardcodedColorAndConditionalSpacedByGuardrailsRejectSyntheticRegressions() {
        val colorSample = listOf(
            "val c1 = Color.Black",
            "val c2 = Color.DarkGray",
            "val c3 = Color.Gray",
            "val c4 = Color.LightGray",
            "val c5 = Color.White",
            "val c6 = Color.Red",
            "val c7 = Color.Green",
            "val c8 = Color.Blue",
            "val c9 = Color.Yellow",
            "val c10 = Color.Cyan",
            "val c11 = Color.Magenta",
            "val okTransparent = Color.Transparent",
            "val okUnspecified = Color.Unspecified",
            "val okExempt = Color.DarkGray // guardrail-allow-hardcoded-color: chart swatch",
            "// Color.DarkGray in comment",
        )
        val colorViolations = findHardcodedColorViolations("SampleColors.kt", colorSample)
        assertEquals(
            "Expected all 11 opaque named Compose colors to be flagged while allowing Transparent/Unspecified/exempted, got: $colorViolations",
            11,
            colorViolations.size,
        )
        assertTrue(
            "Expected Color.DarkGray violation on line 2, got: $colorViolations",
            colorViolations.any { it.startsWith("SampleColors.kt:2:") },
        )

        val spacedBySample = listOf(
            "Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {}",
            "Row(horizontalArrangement = Arrangement.spacedBy(if (flag) 4.dp else 6.dp)) {}",
            "Row(horizontalArrangement = Arrangement.spacedBy(if (flag) 4.dp else density.listSpacing)) {}",
            "Row(horizontalArrangement = Arrangement.spacedBy(if (flag) density.listSpacing else 6.dp)) {}",
            "Column(",
            "    verticalArrangement = Arrangement.spacedBy(",
            "        if (compactBanner) 2.dp else density.listSpacing,",
            "    ),",
            ") {}",
            "Row(horizontalArrangement = Arrangement.spacedBy(if (flag) density.compactSpacing else density.listSpacing)) {}",
            "Row(horizontalArrangement = Arrangement.spacedBy(if (flag) 4.dp else 6.dp)) {} // guardrail-allow-literal-spacing: optical alignment",
            "// Row(horizontalArrangement = Arrangement.spacedBy(if (flag) 4.dp else 6.dp)) {}",
        )
        val spacedByViolations = findLiteralSpacedByViolations("SampleSpacing.kt", spacedBySample)
        assertEquals(
            "Expected exactly 5 literal/conditional Arrangement.spacedBy violations, got: $spacedByViolations",
            5,
            spacedByViolations.size,
        )
        assertTrue(
            "Expected conditional spacedBy violation on line 2, got: $spacedByViolations",
            spacedByViolations.any { it.startsWith("SampleSpacing.kt:2:") },
        )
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

    private val inlineSpacingOverrideMarkerRegex = Regex(
        """//\s*(guardrail-allow-(?:zero-padding|literal-spacing|literal-content-padding|literal-padding|literal-spacer))\b""",
    )

    @Test
    fun noInlineSpacingOverrideMarkersRemain() {
        val violations = mutableListOf<String>()
        for ((relPath, file) in listDensityGuardedFiles()) {
            var count = 0
            for (line in readSourceLines(file)) {
                count += generateSequence(inlineSpacingOverrideMarkerRegex.find(line)) { it.next() }.count()
            }
            if (count > 0) {
                violations += "$relPath: $count inline spacing override marker(s) (strict zero-allowlist)"
            }
        }
        assertTrue(
            "Inline spacing override violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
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
        val codeLines = stripCommentsAndStringsPreservingLines(lines.joinToString("\n")).split("\n")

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

        for ((relPath, file) in listDensityGuardedFiles()) {
            violations += findLiteralPaddingViolations(relPath, readSourceLines(file))
        }

        assertTrue(
            "Found unexempted literal >= 4.dp .padding(...) call(s) " +
                "(use LocalLinkpointDensity.current / LocalLinkpointLook.current.densityTokens or " +
                "LookResolver.densityTokensFor):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noNewLiteralContentPaddingCalls() {
        val violations = mutableListOf<String>()

        for ((relPath, file) in listDensityGuardedFiles()) {
            violations += findLiteralContentPaddingViolations(relPath, readSourceLines(file))
        }

        assertTrue(
            "Found unexempted literal >= 4.dp contentPadding = PaddingValues(...) call(s) " +
                "(use ResolvedDensityTokens helpers such as microContentPadding/compactContentPadding/screenContentPadding/cardContentPadding/rowContentPadding/buttonContentPadding):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noNewLiteralSpacerCalls() {
        val violations = mutableListOf<String>()

        for ((relPath, file) in listDensityGuardedFiles()) {
            violations += findLiteralSpacerViolations(relPath, readSourceLines(file))
        }

        assertTrue(
            "Found unexempted literal >= 4.dp Spacer(...) call(s) " +
                "(use ResolvedDensityTokens microSpacing/compactSpacing/itemSpacing/listSpacing/sectionSpacing/minTouchTarget or " +
                "LookResolver.densityTokensFor):\n" +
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
    fun unifiedCountRatchetHelperRejectsUnlistedAndHonorsWrappersAndListedFiles() {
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
        assertEquals(
            "Expected exactly 2 violations (unlisted + stale wrapper; listed counts/stale ignored), got: $violations",
            2,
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

    private fun skipBalanced(text: String, openIdx: Int, openChar: Char, closeChar: Char): Int {
        var depth = 0
        var i = openIdx
        while (i < text.length) {
            when (text[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
            i++
        }
        return -1
    }

    private fun collectChamferGuardedSpans(masked: String): List<IntRange> {
        val spans = mutableListOf<IntRange>()
        val n = masked.length
        for (match in whenKeywordRegex.findAll(masked)) {
            var idx = match.range.last + 1
            while (idx < n && masked[idx].isWhitespace()) idx++
            if (idx < n && masked[idx] == '(') {
                idx = skipBalanced(masked, idx, '(', ')')
                if (idx < 0) continue
                while (idx < n && masked[idx].isWhitespace()) idx++
            }
            if (idx >= n || masked[idx] != '{') continue
            val end = skipBalanced(masked, idx, '{', '}')
            if (end < 0) continue
            if (chamferBranchContextRegex.containsMatchIn(masked.substring(idx, end))) {
                spans += idx until end
            }
        }
        for (match in ifKeywordParenRegex.findAll(masked)) {
            val openParen = match.range.last
            val afterCond = skipBalanced(masked, openParen, '(', ')')
            if (afterCond < 0) continue
            var idx = afterCond
            while (idx < n && masked[idx].isWhitespace()) idx++
            if (idx >= n || masked[idx] != '{') continue
            val thenEnd = skipBalanced(masked, idx, '{', '}')
            if (thenEnd < 0) continue
            if (!chamferBranchContextRegex.containsMatchIn(masked.substring(openParen, thenEnd))) continue
            var cursor = thenEnd
            while (cursor < n) {
                while (cursor < n && masked[cursor].isWhitespace()) cursor++
                val elseMatch = elseKeywordRegex.matchAt(masked, cursor) ?: break
                cursor = elseMatch.range.last + 1
                while (cursor < n && masked[cursor].isWhitespace()) cursor++
                if (cursor < n && masked[cursor] == '{') {
                    val elseEnd = skipBalanced(masked, cursor, '{', '}')
                    if (elseEnd >= 0) {
                        spans += cursor until elseEnd
                    }
                    break
                }
                val elseIfMatch = ifKeywordParenRegex.matchAt(masked, cursor) ?: break
                val branchAfterCond = skipBalanced(masked, elseIfMatch.range.last, '(', ')')
                if (branchAfterCond < 0) break
                cursor = branchAfterCond
                while (cursor < n && masked[cursor].isWhitespace()) cursor++
                if (cursor >= n || masked[cursor] != '{') break
                val branchEnd = skipBalanced(masked, cursor, '{', '}')
                if (branchEnd < 0) break
                spans += cursor until branchEnd
                cursor = branchEnd
            }
        }
        return spans
    }

    private fun countUnguardedDrawRoundRectCalls(lines: List<String>): List<Pair<Int, String>> {
        val source = lines.joinToString("\n")
        if ("drawRoundRect" !in source) return emptyList()
        val masked = stripCommentsAndStringsPreservingLines(source)
        if ("drawRoundRect" !in masked) return emptyList()
        val lineStarts = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStarts[i] = offset
            offset += lines[i].length + 1
        }
        val guardedSpans = collectChamferGuardedSpans(masked)
        val hits = mutableListOf<Pair<Int, String>>()
        for (match in drawRoundRectCallRegex.findAll(masked)) {
            val pos = match.range.first
            if (guardedSpans.any { pos in it }) continue
            val searchIdx = lineStarts.binarySearch(pos)
            val lineIdx = if (searchIdx >= 0) searchIdx else (-searchIdx - 2).coerceAtLeast(0)
            hits += (lineIdx + 1) to lines[lineIdx].trim()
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
            allowlist = emptyMap(),
            allowlistName = "zeroAllowlist",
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
        val paddingLines = List(40) { "            val spacer$it = $it" }
        val sampleLines = buildList {
            add("Canvas(modifier = Modifier) {")
            add("    drawRoundRect(color = Color.Red)")
            add("    when (frameStyle.cornerStyle) {")
            add("        HudOverlayCornerStyle.CHAMFER -> drawPath(path = framePath, color = Color.Cyan)")
            addAll(paddingLines)
            add("        HudOverlayCornerStyle.ROUNDED -> drawRoundRect(color = Color.Blue)")
            add("    }")
            add("    drawRoundRect(color = Color.Yellow)")
            add("}")
        }
        val hits = countUnguardedDrawRoundRectCalls(sampleLines)
        assertEquals(
            "Expected only the unguarded drawRoundRect calls outside the chamfered when block to be flagged, got: $hits",
            listOf(
                2 to "drawRoundRect(color = Color.Red)",
                sampleLines.size - 1 to "drawRoundRect(color = Color.Yellow)",
            ),
            hits,
        )
    }

    private val lowAlphaOutlineVariantRegex = Regex(
        """\boutlineVariant\.copy\s*\([^)]*?\balpha\s*=\s*(?:[^)]*?\b)?(0(?:\.[0-9]+)?)f?\b""",
    )
    private val nonBorderOutlineVariantContextRegex = Regex(
        """\.background\s*\(|\bval\s+(?:contour|gridLineColor|hatchColor|unlitColor)\s*=|\bdisabledStroke\s*=|^\s*!(?:enabled|runEnabled)\s*->|\bif\s*\(\s*(?:enabled|itemEval\.isEligible|inScene)\s*\)|//\s*guardrail-allow-(?:disabled|contrast-clamped)-border:\s*$waiverRationalePattern""",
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
        """\.background\s*\(|\b(?:containerColor|backgroundColor|contentColor|badgeBackground|trackColor|indicatorColor|disabledStroke|buttonOutlinedDisabledBorderColor|ThemedHorizontalDivider|HorizontalDivider|VerticalDivider)\b|\bval\s+(?:contour|gridLineColor|hatchColor|unlitColor|selectionFill|fingerRingFillColor|fingerRingStrokeColor|crosshairColor|reticleFillColor)\s*=|\b(?:drawLine|drawCircle|drawRect|drawArc|drawPath|RadarCrosshairStyle)\b|^\s*!(?:enabled|runEnabled)\s*->|\bif\s*\(\s*(?:enabled|itemEval\.isEligible)\s*\)|//\s*guardrail-allow-(?:disabled|contrast-clamped)-border:\s*$waiverRationalePattern""",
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
    private val pipBoyLowAlphaStrokeExemptionRegex = Regex("""//\s*guardrail-allow-pipboy-low-alpha-stroke:\s*$waiverRationalePattern""")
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
     * Ratcheted allowlist for pre-existing non-disabled layout/state fades that use
     * conditional `Modifier.alpha(if (...) ...)` (HUD edit-mode layout dimming).
     * Do not add disabled controls or increase counts here.
     */
    private val nonDisabledConditionalModifierAlphaAllowlist = mapOf(
        "WorldCamFlyActionCluster.kt" to 1,
    )

    private val inlineModifierAlphaExemptionRegex = Regex("""//\s*guardrail-allow-modifier-alpha:\s*$waiverRationalePattern""")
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
            // Listed non-disabled fade files are exempt regardless of count (no ceiling).
            if (relPath in nonDisabledConditionalModifierAlphaAllowlist) continue
            violations += findRawDisabledModifierAlphaViolations(relPath, readSourceLines(file))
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

    private val rawDisabledColorAlphaExemptFiles: Set<String>
        get() = rawDisabledModifierAlphaExemptFiles + "components/ThemedClickableSurfaceState.kt"

    /**
     * Ratcheted allowlist for pre-existing conditional `Color.copy(alpha = ...)` disabled branches
     * outside shared control token helpers. Do not add new files or increase counts here.
     */
    private val preExistingRawDisabledColorAlphaAllowlist = mapOf(
        "PipBoyInventoryParityHelpers.kt" to 1,
        "ScriptDialogInteractionContent.kt" to 1,
        "components/ThemedTextFields.kt" to 1,
    )

    private val inlineColorAlphaExemptionRegex = Regex("""//\s*guardrail-allow-color-alpha:\s*$waiverRationalePattern""")
    private val disabledConditionIdentifierPattern =
        """\b(?!glassEnabled\b|effectiveGlassEnabled\b)(?:[A-Za-z0-9_]*[Ee]nabled|[A-Za-z0-9_]*[Dd]isabled)\b"""
    private val inlineConditionalColorAlphaRegex = Regex(
        """\.copy\s*\(\s*alpha\s*=\s*if\s*\([^)]*$disabledConditionIdentifierPattern[^)]*\)""",
    )
    private val conditionalBranchColorAlphaRegex = Regex(
        """\bif\s*\([^)]*$disabledConditionIdentifierPattern[^)]*\).*\.copy\s*\(\s*alpha\s*=(?!\s*1(?:\.0+)?f?\s*\))[^)]+\)""",
    )
    private val whenDisabledBranchColorAlphaRegex = Regex(
        """(?:!\s*)?$disabledConditionIdentifierPattern\s*->.*\.copy\s*\(\s*alpha\s*=(?!\s*1(?:\.0+)?f?\s*\))[^)]+\)""",
    )

    private fun findRawDisabledColorAlphaViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                return@forEachIndexed
            }
            if (inlineColorAlphaExemptionRegex.find(rawLine) != null) {
                return@forEachIndexed
            }
            val codeLine = inlineCommentStripRegex.replace(rawLine, "")
            val isViolation = inlineConditionalColorAlphaRegex.find(codeLine) != null ||
                conditionalBranchColorAlphaRegex.find(codeLine) != null ||
                whenDisabledBranchColorAlphaRegex.find(codeLine) != null
            if (isViolation) {
                violations += "$relPath:${idx + 1}: raw disabled Color.copy(alpha = ...) -> $trimmed"
            }
        }
        return violations
    }

    @Test
    fun noRawDisabledColorAlphaOutsideControlTokenHelpers() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            if (relPath in rawDisabledColorAlphaExemptFiles) continue
            val found = findRawDisabledColorAlphaViolations(relPath, readSourceLines(file))
            val allowedCount = preExistingRawDisabledColorAlphaAllowlist[relPath] ?: 0
            if (found.size > allowedCount) {
                violations += found
            }
        }
        assertTrue(
            "Raw disabled Color.copy(alpha = ...) branches found outside control token helpers. " +
                "Use ThemedControlStateTokens, rememberSliderNumericValueChipColors, or " +
                "LocalContentColor.current for disabled controls, or annotate verified non-disabled " +
                "decorative/animated alpha copies with `// guardrail-allow-color-alpha: <reason>`:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun rawDisabledColorAlphaGuardrailFlagsConditionalDisabledBranchesAndAllowsExemptions() {
        val sampleLines = listOf(
            "@Composable",
            "fun SampleControl(enabled: Boolean, closeEnabled: Boolean, glassEnabled: Boolean, pulseAlpha: Float) {",
            "    val c1 = if (enabled) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.5f)",
            "    val c2 = if (closeEnabled) tint else tint.copy(alpha = stateTokens.disabledAlpha)",
            "    val c3 = cs.outlineVariant.copy(alpha = if (enabled) 0.55f else 0.25f)",
            "    val c4 = when { !enabled -> cs.outlineVariant.copy(alpha = 0.5f); else -> cs.outlineVariant }",
            "    val ok1 = if (glassEnabled) Color.Transparent else look.cardSurface.copy(alpha = 1f)",
            "    val ok2 = if (enabled) aeroBaseTint else stateTokens.hudDisabledContainerColor.copy(alpha = 1f)",
            "    val ok3 = cs.primary.copy(alpha = pulseAlpha)",
            "    val ok4 = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.4f) // guardrail-allow-color-alpha: decorative fade",
            "}",
        )
        val violations = findRawDisabledColorAlphaViolations("SampleControl.kt", sampleLines)
        assertEquals(
            "Expected lines 3..6 to be flagged and glass/opaque/animation/inline-exempt lines to pass, got: $violations",
            4,
            violations.size,
        )
        assertTrue(violations[0].startsWith("SampleControl.kt:3: raw disabled Color.copy"))
        assertTrue(violations[1].startsWith("SampleControl.kt:4: raw disabled Color.copy"))
        assertTrue(violations[2].startsWith("SampleControl.kt:5: raw disabled Color.copy"))
        assertTrue(violations[3].startsWith("SampleControl.kt:6: raw disabled Color.copy"))
    }

    private val directDisabledAlphaExemptFiles = setOf(
        "components/ThemedControlStateTokens.kt",
    )
    private val directDisabledAlphaRefRegex = Regex("""\bThemedControlStateTokens\.DISABLED_ALPHA\b""")
    private val highContrastDisabledAlphaRefRegex = Regex("""\bHIGH_CONTRAST_DISABLED_ALPHA\b""")
    private val inlineDisabledAlphaExemptionRegex = Regex("""//\s*guardrail-allow-disabled-alpha:\s*$waiverRationalePattern""")

    private fun findDirectDisabledAlphaViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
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
                if (neighborTrimmed.startsWith("//") ||
                    neighborTrimmed.startsWith("*") ||
                    neighborTrimmed.startsWith("/*")
                ) {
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
            "/** matching ThemedControlStateTokens.DISABLED_ALPHA in KDoc */",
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
    private val adHocMaxHeightBreakpointRegex = Regex(
        """\bmaxHeight\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)f?\.dp\b""",
    )
    private val windowContainerSizeVarRegex = Regex(
        """\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*LocalWindowInfo\.current\.containerSize\b""",
    )
    private val windowContainerSizeDirectDpCmpRegex = Regex(
        """\bcontainerSize\.(?:width|height)\.toDp\(\)(?:\.value)?\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)(?:\.dp\b|f\b|\b)""",
    )
    private val valDeclRegex = Regex(
        """\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=""",
    )
    private val fixedWidthDpModifierRegex = Regex(
        """\.width\s*\(\s*(\d+(?:\.\d+)?)\.dp\s*\)""",
    )
    private val fixedHeightDpModifierRegex = Regex(
        """\.height\s*\(\s*(\d+(?:\.\d+)?)\.dp\s*\)""",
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

    private fun findAdHocMaxHeightBreakpoints(
        relPath: String,
        lines: List<String>,
    ): List<Pair<Int, String>> {
        if (relPath == "WindowPosture.kt" || lines.isEmpty()) return emptyList()
        val source = lines.joinToString("\n")
        if (adHocMaxHeightBreakpointRegex.find(source) == null) return emptyList()
        val code = stripCommentsPreservingOffsets(source)
        val lineStartOffsets = computeLineStartOffsets(lines)
        val hits = mutableListOf<Pair<Int, String>>()
        generateSequence(adHocMaxHeightBreakpointRegex.find(code)) { it.next() }.forEach { match ->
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

    private fun findRawWindowContainerSizeBreakpoints(
        relPath: String,
        lines: List<String>,
        exemptFiles: Set<String> = sharedManifest.windowContainerSizeBreakpointExemptFiles,
    ): List<Pair<Int, String>> {
        if (relPath in exemptFiles || lines.isEmpty()) return emptyList()
        val source = lines.joinToString("\n")
        if (windowContainerSizeVarRegex.find(source) == null &&
            windowContainerSizeDirectDpCmpRegex.find(source) == null &&
            Regex("""\bLocalWindowInfo\.current\.containerSize\b""").find(source) == null
        ) {
            return emptyList()
        }
        val code = stripCommentsPreservingOffsets(source)
        val codeLines = code.split("\n")
        val lineStartOffsets = computeLineStartOffsets(lines)
        val hits = mutableListOf<Pair<Int, String>>()
        val seenLines = mutableSetOf<Int>()

        fun record(lineIdx: Int) {
            if (!seenLines.add(lineIdx)) return
            val trimmed = lines[lineIdx].trim()
            if (!trimmed.startsWith("//") && !trimmed.startsWith("*")) {
                hits += (lineIdx + 1) to trimmed
            }
        }

        generateSequence(windowContainerSizeDirectDpCmpRegex.find(code)) { it.next() }.forEach { match ->
            val threshold = match.groupValues[1].toDoubleOrNull() ?: return@forEach
            if (threshold != 0.0) {
                record(lineIndexForOffset(lineStartOffsets, match.range.first))
            }
        }

        val sizeVars = generateSequence(windowContainerSizeVarRegex.find(code)) { it.next() }
            .map { it.groupValues[1] }
            .toSortedSet()
        val sizeVarGroup = sizeVars.joinToString("|") { Regex.escape(it) }
        if (sizeVarGroup.isNotEmpty()) {
            val sizeVarDirectRegex = Regex(
                """\b(?:$sizeVarGroup)\.(?:width|height)\.toDp\(\)(?:\.value)?\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)(?:\.dp\b|f\b|\b)""",
            )
            generateSequence(sizeVarDirectRegex.find(code)) { it.next() }.forEach { match ->
                val threshold = match.groupValues[1].toDoubleOrNull() ?: return@forEach
                if (threshold != 0.0) {
                    record(lineIndexForOffset(lineStartOffsets, match.range.first))
                }
            }
        }

        val containerRef = if (sizeVarGroup.isNotEmpty()) {
            """(?:LocalWindowInfo\.current\.containerSize|$sizeVarGroup)"""
        } else {
            """LocalWindowInfo\.current\.containerSize"""
        }
        val pxVarRegex = Regex("""\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*$containerRef\.(?:width|height)\b""")
        val pxVars = generateSequence(pxVarRegex.find(code)) { it.next() }
            .map { it.groupValues[1] }
            .toSortedSet()
        val pxVarGroup = pxVars.joinToString("|") { Regex.escape(it) }
        val toDpRegex = if (pxVarGroup.isNotEmpty()) {
            Regex("""\b(?:$containerRef\.(?:width|height)|$pxVarGroup)\.toDp\(\)""")
        } else {
            Regex("""\b$containerRef\.(?:width|height)\.toDp\(\)""")
        }

        val dpVars = mutableSetOf<String>()
        for (idx in codeLines.indices) {
            val decl = valDeclRegex.find(codeLines[idx]) ?: continue
            val end = minOf(codeLines.size, idx + 5)
            val window = codeLines.subList(idx, end).joinToString("\n")
            if ("WindowLayoutClass.DEFAULT" in window) continue
            if (toDpRegex.find(window) != null) {
                dpVars += decl.groupValues[1]
            }
        }

        if (dpVars.isNotEmpty()) {
            val dpVarGroup = dpVars.sorted().joinToString("|") { Regex.escape(it) }
            val dpCmpRegex = Regex(
                """\b(?:$dpVarGroup)\s*(?:>=|<=|<|>)\s*(\d+(?:\.\d+)?)(?:\.dp\b|f\b|\b)""",
            )
            val dpRevCmpRegex = Regex(
                """\b(\d+(?:\.\d+)?)(?:\.dp|f)\s*(?:>=|<=|<|>)\s*(?:$dpVarGroup)\b""",
            )
            for (rx in listOf(dpCmpRegex, dpRevCmpRegex)) {
                generateSequence(rx.find(code)) { it.next() }.forEach { match ->
                    val threshold = match.groupValues[1].toDoubleOrNull() ?: return@forEach
                    if (threshold != 0.0) {
                        record(lineIndexForOffset(lineStartOffsets, match.range.first))
                    }
                }
            }
        }

        val sizingHelperCallRegex = Regex(
            """\b(?:resolveTabletModalBounds|computeWorldActionSheetMaxHeight|classifyLinkpointWindowClass|centeredModalMaxHeightFor|resolveStableLoginWindowHeightDp|resolve(?:Tablet|Desktop|Sheet|Dialog|Modal)[A-Za-z0-9_]*(?:Bounds|Height|Width|Size)|compute[A-Za-z0-9_]*(?:Sheet|Dialog|Modal|Window)[A-Za-z0-9_]*(?:MaxHeight|MaxWidth|Height|Width|Bounds))\s*\(""",
        )
        val dpVarRefRegex = if (dpVars.isNotEmpty()) {
            Regex("""\b(?:${dpVars.sorted().joinToString("|") { Regex.escape(it) }})\b""")
        } else {
            null
        }
        generateSequence(sizingHelperCallRegex.find(code)) { it.next() }.forEach { match ->
            val openParenIdx = match.range.last
            var depth = 0
            var pos = openParenIdx
            while (pos < code.length) {
                when (code[pos]) {
                    '(' -> depth++

                    ')' -> {
                        depth--
                        if (depth == 0) break
                    }
                }
                pos++
            }
            val argsText = code.substring(openParenIdx, minOf(code.length, pos + 1))
            if (toDpRegex.find(argsText) != null || (dpVarRefRegex != null && dpVarRefRegex.find(argsText) != null)) {
                record(lineIndexForOffset(lineStartOffsets, match.range.first))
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
        // Listed files are exempt regardless of hit count (no ceiling);
        // stale allowlist entries do not fail.
        val violations = mutableListOf<String>()
        for ((relPath, hits) in observedHitsByFile) {
            if (hits.isEmpty() || relPath in allowlist) continue
            for ((lineNo, trimmed) in hits) {
                violations += "$relPath:$lineNo ($label): $trimmed"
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
            allowlist = emptyMap(),
            allowlistName = "legacyAdHocMaxWidthBreakpointAllowlist",
            label = "ad-hoc maxWidth breakpoint",
        )
        assertTrue(
            "Ad-hoc `maxWidth` breakpoint guardrail violations under viewer/ui/ " +
                "(zero-allowlist; use shared font-scale-aware helpers in WindowPosture.kt instead of literal maxWidth dp checks):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noAdHocMaxHeightBreakpointsOutsideWindowPosture() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            for ((lineNo, trimmed) in findAdHocMaxHeightBreakpoints(relPath, readSourceLines(file))) {
                violations += "$relPath:$lineNo (ad-hoc maxHeight breakpoint): $trimmed"
            }
        }
        assertTrue(
            "Ad-hoc `maxHeight` breakpoint guardrail violations under viewer/ui/ " +
                "(use LocalWindowLayoutClass.current.isCompactHeight or named WindowPosture.kt helpers):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noRawWindowContainerSizeDpBreakpointsOutsideExemptPrimitives() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            for ((lineNo, trimmed) in findRawWindowContainerSizeBreakpoints(relPath, readSourceLines(file))) {
                violations += "$relPath:$lineNo (raw LocalWindowInfo.current.containerSize dp breakpoint): $trimmed"
            }
        }
        assertTrue(
            "Raw `LocalWindowInfo.current.containerSize` dp breakpoint violations under viewer/ui/ " +
                "(use LocalWindowLayoutClass.current or WindowPosture.kt helpers):\n" +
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
            allowlist = emptyMap(),
            allowlistName = "legacyFixedWidthContainerAllowlist",
            label = "fixed .width(>=100.dp) container",
        )
        assertTrue(
            "Fixed `.width(>= 100.dp)` container guardrail violations under viewer/ui/ " +
                "(zero-allowlist; use `.widthIn(...)` or proportional layout weights so text scales cleanly):\n" +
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
            allowlist = emptyMap(),
            allowlistName = "legacyFixedHeightContainerAllowlist",
            label = "fixed .height(>=40.dp) container",
        )
        assertTrue(
            "Fixed `.height(>= 40.dp)` container guardrail violations under viewer/ui/ " +
                "(zero-allowlist; use `.heightIn(min = ...)` or `.defaultMinSize(minHeight = ...)` so text expands cleanly):\n" +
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

        val maxHeightSample = listOf(
            "if (maxHeight < 480.dp) {",
            "if (maxHeight > 0.dp) {",
            "if (LocalWindowLayoutClass.current.isCompactHeight) {",
            "// if (maxHeight < 360.dp)",
            "/* maxHeight <= 140.dp */",
        )
        assertEquals(
            listOf(1 to "if (maxHeight < 480.dp) {"),
            findAdHocMaxHeightBreakpoints("SampleScreen.kt", maxHeightSample),
        )
        assertEquals(
            emptyList<Pair<Int, String>>(),
            findAdHocMaxHeightBreakpoints("WindowPosture.kt", maxHeightSample),
        )

        val containerSizeViolationSample = listOf(
            "val density = LocalDensity.current",
            "val windowWidthDp = with(density) {",
            "    LocalWindowInfo.current.containerSize.width.toDp()",
            "}",
            "val isWide = windowWidthDp >= 600.dp",
            "val directWide = with(density) { LocalWindowInfo.current.containerSize.width.toDp() >= 840.dp }",
            "val positiveGuard = windowWidthDp > 0.dp",
            "// if (windowWidthDp >= 600.dp)",
        )
        assertEquals(
            listOf(
                5 to "val isWide = windowWidthDp >= 600.dp",
                6 to "val directWide = with(density) { LocalWindowInfo.current.containerSize.width.toDp() >= 840.dp }",
            ),
            findRawWindowContainerSizeBreakpoints("SampleScreen.kt", containerSizeViolationSample).sortedBy { it.first },
        )
        assertEquals(
            emptyList<Pair<Int, String>>(),
            findRawWindowContainerSizeBreakpoints("WindowPosture.kt", containerSizeViolationSample),
        )
        val containerSizeHelperIndirectSample = listOf(
            "val density = LocalDensity.current",
            "val containerSize = LocalWindowInfo.current.containerSize",
            "val windowWidthDp = with(density) { containerSize.width.toDp() }",
            "val windowHeightDp = with(density) { containerSize.height.toDp() }",
            "val bounds = resolveTabletModalBounds(windowWidthDp = windowWidthDp, windowHeightDp = windowHeightDp)",
            "val maxSheetHeight = computeWorldActionSheetMaxHeight(windowHeightDp)",
        )
        assertEquals(
            listOf(
                5 to "val bounds = resolveTabletModalBounds(windowWidthDp = windowWidthDp, windowHeightDp = windowHeightDp)",
                6 to "val maxSheetHeight = computeWorldActionSheetMaxHeight(windowHeightDp)",
            ),
            findRawWindowContainerSizeBreakpoints("SampleDialog.kt", containerSizeHelperIndirectSample).sortedBy { it.first },
        )
        assertEquals(
            emptyList<Pair<Int, String>>(),
            findRawWindowContainerSizeBreakpoints("components/ThemedDialog.kt", containerSizeHelperIndirectSample),
        )
        val containerSizePxVarHelperSample = listOf(
            "val windowContainerHeightPx = LocalWindowInfo.current.containerSize.height",
            "val windowHeightDp = with(density) { windowContainerHeightPx.toDp().value }",
            "val stableHeight = resolveStableLoginWindowHeightDp(liveWindowHeightDp = windowHeightDp, preImeWindowHeightDp = 700f, imeVisible = false)",
        )
        assertEquals(
            listOf(
                3 to "val stableHeight = resolveStableLoginWindowHeightDp(liveWindowHeightDp = windowHeightDp, preImeWindowHeightDp = 700f, imeVisible = false)",
            ),
            findRawWindowContainerSizeBreakpoints("LoginSample.kt", containerSizePxVarHelperSample),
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
        assertEquals(1, ratchetViolations.size) // only unlisted NewScreen; listed/stale ignored (no ceiling)
    }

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
            allowlist = emptyMap(),
            allowlistName = "legacyUngatedMultiButtonRowAllowlist",
            label = "un-gated multi-button Row",
        )
        assertTrue(
            "Un-gated multi-button Row guardrail violations under viewer/ui/ " +
                "(zero-allowlist; use AdaptiveCardActionBar(..., strategy = AdaptiveCardActionStrategy.STACKED_ROWS) " +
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

    private val enforceMinWidthFalseRegex = Regex("""\benforceMinWidth\s*=\s*false\b""")

    /**
     * Empty ratcheted allowlist: no UI file under `viewer/ui/` may opt out of the High Contrast
     * `controlBorderWidth` (`2.dp`) floor via `enforceMinWidth = false`.
     */
    private val enforceMinWidthFalseAllowlist: Map<String, Int> = emptyMap()

    private fun countEnforceMinWidthFalseCalls(lines: List<String>): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val codeOnly = inlineCommentStripRegex.replace(line, "")
            if (enforceMinWidthFalseRegex.find(codeOnly) != null) {
                hits += (idx + 1) to trimmed
            }
        }
        return hits
    }

    @Test
    fun noUnexemptedEnforceMinWidthFalseInUi() {
        val uiDir = resolveUiDir()
        val files = listUiKotlinFiles(uiDir).map { (relPath, file) ->
            relPath to readSourceLines(file)
        }
        val violations = evaluateCountRatchetGuardrail(
            files = files,
            allowlist = enforceMinWidthFalseAllowlist,
            allowlistName = "enforceMinWidthFalseAllowlist",
            itemLabel = "enforceMinWidth = false",
            hitCounter = { _, lines -> countEnforceMinWidthFalseCalls(lines) },
        )
        assertTrue(
            "Found unexempted enforceMinWidth = false calls under viewer/ui/ " +
                "(remove enforceMinWidth = false so High Contrast 2.dp controlBorderWidth is enforced):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun enforceMinWidthFalseGuardrailFlagsUnexemptedCallsAndAllowsExemptPreviews() {
        assertTrue(
            "enforceMinWidthFalseAllowlist must remain empty",
            enforceMinWidthFalseAllowlist.isEmpty(),
        )
        val offendingFiles = listOf(
            "SampleRow.kt" to listOf(
                "ThemedSurface(",
                "    border = look.borderStroke(color = cs.outlineVariant, width = 1.dp, enforceMinWidth = false),",
                ") {}",
            ),
            "AppearanceLivePreviewCard.kt" to listOf(
                "previewLook.borderStroke(colorScheme.outlineVariant, width = 0.75.dp, enforceMinWidth = false)",
            ),
            "DeveloperSettingsScreen.kt" to listOf(
                "LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant, width = 0.75.dp, enforceMinWidth = false)",
            ),
        )
        val violations = evaluateCountRatchetGuardrail(
            files = offendingFiles,
            allowlist = enforceMinWidthFalseAllowlist,
            allowlistName = "enforceMinWidthFalseAllowlist",
            itemLabel = "enforceMinWidth = false",
            hitCounter = { _, lines -> countEnforceMinWidthFalseCalls(lines) },
        )
        assertEquals(3, violations.size)
        assertTrue(
            "Expected SampleRow.kt violation, got: $violations",
            violations[0].startsWith("SampleRow.kt:2"),
        )
        assertTrue(
            "Expected AppearanceLivePreviewCard.kt violation, got: $violations",
            violations[1].startsWith("AppearanceLivePreviewCard.kt:1"),
        )
        assertTrue(
            "Expected DeveloperSettingsScreen.kt violation, got: $violations",
            violations[2].startsWith("DeveloperSettingsScreen.kt:1"),
        )

        val cleanFiles = listOf(
            "SampleRow.kt" to listOf(
                "// enforceMinWidth = false in comment is ignored",
                "ThemedSurface(border = look.borderStroke(color = cs.outlineVariant)) {}",
            ),
        )
        assertEquals(
            emptyList<String>(),
            evaluateCountRatchetGuardrail(
                files = cleanFiles,
                allowlist = enforceMinWidthFalseAllowlist,
                allowlistName = "enforceMinWidthFalseAllowlist",
                itemLabel = "enforceMinWidth = false",
                hitCounter = { _, lines -> countEnforceMinWidthFalseCalls(lines) },
            ),
        )
    }

    private val rawBevel3DFrameCallRegex = Regex("""\bbevel3DFrame\s*\(""")
    private val rawBevel3DFrameExemptionRegex = Regex("""//\s*guardrail-allow-raw-bevel3d:\s*$waiverRationalePattern""")

    private val win95ChromeBevelGuardedFiles: List<String>
        get() = sharedManifest.win95ChromeBevelGuardedFiles

    private fun findUnexemptedRawBevel3DFrameCalls(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val codeOnly = inlineCommentStripRegex.replace(line, "")
            if (rawBevel3DFrameCallRegex.find(codeOnly) != null &&
                rawBevel3DFrameExemptionRegex.find(line) == null
            ) {
                violations += "$relPath:${idx + 1}: $trimmed"
            }
        }
        return violations
    }

    @Test
    fun noUnexemptedRawBevel3DFrameInWin95ChromeFiles() {
        val uiDirs = resolveUiDirs()
        val violations = mutableListOf<String>()
        for (relPath in win95ChromeBevelGuardedFiles) {
            val file = uiDirs.firstNotNullOfOrNull { File(it, relPath).takeIf(File::isFile) }
            assertTrue("Expected Win95 chrome file to exist in manifest ui_kotlin_source_roots: $relPath", file != null)
            violations += findUnexemptedRawBevel3DFrameCalls(relPath, readSourceLines(requireNotNull(file)))
        }
        assertTrue(
            "Found unexempted raw bevel3DFrame(...) calls in Win95 chrome files " +
                "(use retroBevelChrome(look) or document an explicit // guardrail-allow-raw-bevel3d: <reason>):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun win95RawBevel3DFrameGuardrailFlagsUnexemptedCallsAndAllowsDocumentedExemptions() {
        assertTrue(
            "win95ChromeBevelGuardedFiles must cover ThemedSelectionControls.kt",
            "components/ThemedSelectionControls.kt" in win95ChromeBevelGuardedFiles,
        )
        assertTrue(
            "win95ChromeBevelGuardedFiles must cover SkinCheckboxControl.kt",
            "components/SkinCheckboxControl.kt" in win95ChromeBevelGuardedFiles,
        )
        assertTrue(
            "win95ChromeBevelGuardedFiles must cover SkinSliderControl.kt",
            "components/SkinSliderControl.kt" in win95ChromeBevelGuardedFiles,
        )

        val offending = findUnexemptedRawBevel3DFrameCalls(
            relPath = "DesktopChrome.kt",
            lines = listOf(
                "import app.linkpoint.viewer.ui.components.bevel3DFrame",
                "// .bevel3DFrame(sunken = false)",
                "Modifier.retroBevelChrome(look = state.look)",
                "Modifier.bevel3DFrame(sunken = false, doubleBevel = false) // guardrail-allow-raw-bevel3d: non-retro fallback",
                "Modifier.bevel3DFrame(sunken = startSelected)",
            ),
        )
        assertEquals(1, offending.size)
        assertTrue(
            "Expected line 5 violation, got: $offending",
            offending.single().startsWith("DesktopChrome.kt:5:"),
        )

        val offendingFormControl = findUnexemptedRawBevel3DFrameCalls(
            relPath = "components/SkinSliderControl.kt",
            lines = listOf(
                "Modifier.retroBevelChrome(tokens = retroBevel, polarity = thumbPolarity, compact = true)",
                "Modifier.bevel3DFrame(raised = true, thickness = retroBevel.thickness)",
            ),
        )
        assertEquals(1, offendingFormControl.size)
        assertTrue(
            "Expected line 2 violation in SkinSliderControl.kt, got: $offendingFormControl",
            offendingFormControl.single().startsWith("components/SkinSliderControl.kt:2:"),
        )

        val clean = findUnexemptedRawBevel3DFrameCalls(
            relPath = "ClassicWinampShell.kt",
            lines = listOf(
                "Modifier.retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED)",
                "Modifier.bevel3DFrame(sunken = false, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel",
            ),
        )
        assertEquals(emptyList<String>(), clean)
    }

    private val wearRawColorRegex = Regex(
        """\bColor\s*\(\s*0x[0-9A-Fa-f]{6,8}|\bColor\.(?:Black|White|Red|Green|Blue|Yellow|Gray|Cyan|Magenta|DarkGray|LightGray)\b|\b0xFF[0-9A-Fa-f]{6}\b""",
    )
    private val wearBareMaterialThemeRegex = Regex("""\bMaterialTheme\s*\{""")
    private val wearMaterialScopeStartRegex = Regex("""\bmaterialScope\s*\(""")
    private val wearMaterialScopeColorSchemeRegex = Regex("""\b(?:defaultColorScheme|colorScheme)\s*=""")
    private val wearDpLiteralRegex = Regex("""\b\d+(?:\.\d+)?\.dp\b|DimensionBuilders\.dp\s*\(""")

    private fun findWearSemanticTokenViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val fileName = relPath.substringAfterLast('/')
        if (fileName == "GeneratedWearDesignTokens.kt") return emptyList()
        val exemptSpacing = fileName == "WearSpacingTokens.kt"
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val codeOnly = inlineCommentStripRegex.replace(line, "")
            if (wearRawColorRegex.find(codeOnly) != null) {
                violations += "$relPath:${idx + 1}: raw color literal in :wear: $trimmed"
            }
            if (wearBareMaterialThemeRegex.find(codeOnly) != null) {
                violations += "$relPath:${idx + 1}: bare MaterialTheme in :wear (use LinkpointWearTheme): $trimmed"
            }
            if (!exemptSpacing && wearDpLiteralRegex.find(codeOnly) != null) {
                violations += "$relPath:${idx + 1}: literal dp/DimensionBuilders.dp in :wear (use WearSpacingTokens): $trimmed"
            }
            val scopeMatch = wearMaterialScopeStartRegex.find(codeOnly)
            if (scopeMatch != null) {
                val callText = StringBuilder()
                var depth = 0
                var started = false
                var scanIdx = idx
                while (scanIdx < lines.size) {
                    val scanLine = inlineCommentStripRegex.replace(lines[scanIdx], "")
                    val startCol = if (scanIdx == idx) scopeMatch.range.first else 0
                    var col = startCol
                    while (col < scanLine.length) {
                        val ch = scanLine[col]
                        callText.append(ch)
                        if (ch == '(') {
                            depth++
                            started = true
                        } else if (ch == ')' && started) {
                            depth--
                            if (depth == 0) break
                        }
                        col++
                    }
                    if (started && depth == 0) break
                    callText.append('\n')
                    scanIdx++
                }
                if (wearMaterialScopeColorSchemeRegex.find(callText) == null) {
                    violations += "$relPath:${idx + 1}: unconfigured materialScope(...) in :wear"
                }
            }
        }
        return violations
    }

    @Test
    fun wearModuleUsesSyncedThemeAndNamedTokens() {
        val wearDir = resolveModuleMainKotlinDir("wear")
        val violations = mutableListOf<String>()
        wearDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val relPath = file.relativeTo(wearDir).path.replace('\\', '/')
                violations += findWearSemanticTokenViolations(relPath, readSourceLines(file))
            }
        assertTrue(
            "Found unexempted raw colors, bare MaterialTheme/materialScope, or literal dp values in :wear:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun wearSemanticTokenGuardrailDetectsRawColorsBareThemeAndDpLiterals() {
        val violations = findWearSemanticTokenViolations(
            relPath = "app/linkpoint/wear/ui/SampleWearScreen.kt",
            lines = listOf(
                "MaterialTheme {",
                "    val c = Color(0xFF4CAF50)",
                "    val p = PaddingValues(horizontal = 10.dp)",
                "    materialScope(context = context, deviceConfiguration = params) {",
                "        DimensionBuilders.dp(6f)",
                "    }",
                "}",
            ),
        )
        assertEquals(5, violations.size)
    }

    private val localIndicationCurrentRegex = Regex("""\bLocalIndication\.current\b""")

    private fun findDesktopChromeLocalIndicationViolations(
        relPath: String,
        lines: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
            val codeOnly = inlineCommentStripRegex.replace(line, "")
            if (localIndicationCurrentRegex.find(codeOnly) != null) {
                violations += "$relPath:${idx + 1}: DesktopChromeControls must use ripple() instead of LocalIndication.current: $trimmed"
            }
        }
        return violations
    }

    @Test
    fun desktopChromeControlsDoNotReferenceLocalIndicationCurrent() {
        val desktopControlFiles = KotlinPackageSourceLookup.listPackageFiles(
            moduleDir = "viewer-ui-components",
            packageName = "app.linkpoint.viewer.ui.components",
        ).filter { it.name.startsWith("Desktop") }
        assertTrue(
            "Expected Desktop*.kt control files in viewer-ui-components app.linkpoint.viewer.ui.components",
            desktopControlFiles.isNotEmpty(),
        )
        val violations = desktopControlFiles.flatMap { controlsFile ->
            findDesktopChromeLocalIndicationViolations(
                relPath = "components/${controlsFile.name}",
                lines = readSourceLines(controlsFile),
            )
        }
        assertTrue(
            "Desktop chrome control files must not reference LocalIndication.current (which duplicates linkpointFocusRingIndicator):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun desktopChromeLocalIndicationGuardrailDetectsReintroduction() {
        val violations = findDesktopChromeLocalIndicationViolations(
            relPath = "components/DesktopChromeControls.kt",
            lines = listOf(
                ".linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)",
                ".audioClickable(interactionSource = interactionSource, indication = LocalIndication.current, onClick = onClick)",
                ".audioClickable(interactionSource = interactionSource, indication = ripple(), onClick = onClick)",
                "// LocalIndication.current in comment is ignored",
            ),
        )
        assertEquals(1, violations.size)
    }

    private val rawInteractiveModifierRegex = Regex(
        """\.\s*(?:audioClickable|clickable|audioToggleable|toggleable|audioSelectable|selectable|audioCombinedClickable|combinedClickable)\s*\(""",
    )
    private val safeListItemCallRegex = Regex("""\bSafeListItem\s*\(""")
    private val themedSurfaceOrCardCallRegex = Regex("""\b(ThemedSurface|ThemedCard)\s*\(""")

    private fun extractNamedArgFromCall(argsText: String, paramName: String): String {
        var depthP = 0
        var depthB = 0
        var depthS = 0
        var start = 0
        val parts = mutableListOf<String>()
        for (idx in argsText.indices) {
            when (argsText[idx]) {
                '(' -> depthP++

                ')' -> depthP--

                '{' -> depthB++

                '}' -> depthB--

                '[' -> depthS++

                ']' -> depthS--

                ',' -> if (depthP == 0 && depthB == 0 && depthS == 0) {
                    parts += argsText.substring(start, idx)
                    start = idx + 1
                }
            }
        }
        parts += argsText.substring(start)
        val namedArgRegex = Regex("""^\s*${Regex.escape(paramName)}\s*=\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
        for (part in parts) {
            val match = namedArgRegex.matchEntire(part)
            if (match != null) return match.groupValues[1]
        }
        return ""
    }

    private fun extractModifierArgFromCall(argsText: String): String = extractNamedArgFromCall(argsText, "modifier")

    private fun findMatchingParenIndex(text: String, openIdx: Int): Int {
        var depth = 0
        for (pos in openIdx until text.length) {
            when (text[pos]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) return pos
                }
            }
        }
        return -1
    }

    private fun stripCommentsPreservingNewlines(source: String): String {
        val sb = StringBuilder(source.length)
        var i = 0
        var inStr: Char? = null
        while (i < source.length) {
            val ch = source[i]
            if (inStr != null) {
                sb.append(' ')
                if (ch == '\\' && i + 1 < source.length) {
                    sb.append(' ')
                    i += 2
                    continue
                }
                if (ch == inStr) inStr = null
                i++
                continue
            }
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '/') {
                while (i < source.length && source[i] != '\n') {
                    sb.append(' ')
                    i++
                }
                continue
            }
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '*') {
                sb.append("  ")
                i += 2
                while (i < source.length) {
                    if (source[i] == '*' && i + 1 < source.length && source[i + 1] == '/') {
                        sb.append("  ")
                        i += 2
                        break
                    }
                    sb.append(if (source[i] == '\n') '\n' else ' ')
                    i++
                }
                continue
            }
            if (ch == '"' || ch == '\'') {
                inStr = ch
                sb.append(' ')
                i++
                continue
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    private fun findRawClickableCalls(
        source: String,
        relPath: String,
        callRegex: Regex,
        label: String,
    ): List<String> {
        val masked = stripCommentsPreservingNewlines(source)
        val violations = mutableListOf<String>()
        for (match in callRegex.findAll(masked)) {
            val openIdx = match.range.last
            val closeIdx = findMatchingParenIndex(masked, openIdx)
            if (closeIdx == -1) continue
            val modifierArg = extractModifierArgFromCall(masked.substring(openIdx + 1, closeIdx))
            if (rawInteractiveModifierRegex.containsMatchIn(modifierArg) && "themedInteractiveState" !in modifierArg) {
                val lineNo = masked.substring(0, match.range.first).count { it == '\n' } + 1
                violations += "$relPath:$lineNo: $label without themedInteractiveState"
            }
        }
        return violations
    }

    private val clickableContainerCallRegex = Regex("""\b(?:Row|Box|BoxWithConstraints|Column)\s*\(""")
    private val directClickableModifierRegex = Regex("""\.\s*(?:audioClickable|clickable)\s*\(""")
    private val directModifierRootRegex = Regex("""^\s*(?:Modifier|modifier)\b""")

    private fun findDirectClickableContainerCalls(
        source: String,
        relPath: String,
    ): List<String> {
        val masked = stripCommentsPreservingNewlines(source)
        val violations = mutableListOf<String>()
        for (match in clickableContainerCallRegex.findAll(masked)) {
            val openIdx = match.range.last
            val closeIdx = findMatchingParenIndex(masked, openIdx)
            if (closeIdx == -1) continue
            val modifierArg = extractModifierArgFromCall(masked.substring(openIdx + 1, closeIdx))
            if (
                directModifierRootRegex.containsMatchIn(modifierArg) &&
                directClickableModifierRegex.containsMatchIn(modifierArg) &&
                "themedInteractiveState" !in modifierArg
            ) {
                val lineNo = masked.substring(0, match.range.first).count { it == '\n' } + 1
                violations += "$relPath:$lineNo: clickable container attaches clickable/audioClickable without themedInteractiveState"
            }
        }
        return violations
    }

    @Test
    fun safeListItemCallSitesDoNotAttachRawInteractiveModifiersWithoutThemedInteractiveState() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()
        listUiKotlinFiles(uiDir).forEach { (relPath, file) ->
            val source = file.readText(Charsets.UTF_8)
            if ("SafeListItem" in source) {
                violations += findRawClickableCalls(
                    source = source,
                    relPath = relPath,
                    callRegex = safeListItemCallRegex,
                    label = "SafeListItem attaches raw click/toggle/select modifier",
                )
            }
        }
        assertTrue(
            "Found SafeListItem call sites attaching raw click/toggle/select modifiers without themedInteractiveState:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun rawClickableThemedSurfaceAndCardSitesRespectRatchetedAllowlist() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        listUiKotlinFiles(uiDir).forEach { (relPath, file) ->
            val source = file.readText(Charsets.UTF_8)
            if ("ThemedSurface" in source || "ThemedCard" in source) {
                violations += findRawClickableCalls(
                    source = source,
                    relPath = relPath,
                    callRegex = themedSurfaceOrCardCallRegex,
                    label = "ThemedSurface/ThemedCard attaches raw click/toggle/select modifier",
                )
            }
        }

        assertTrue(
            "Found raw clickable ThemedSurface/ThemedCard without themedInteractiveState (zero allowed):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun extractedFeatureModuleClickableContainersWireThemedInteractiveState() {
        val repoRoot = resolveRepoRoot()
        val guardedModulePrefixes = setOf(
            "viewer-ui-components/",
            "feature-build-studio/",
            "feature-settings/",
        )
        val guardedDirs = resolveUiDirs().filter { dir ->
            val relDir = repoRoot.toPath().relativize(dir.toPath()).toString().replace('\\', '/') + "/"
            guardedModulePrefixes.any { prefix -> relDir.startsWith(prefix) }
        }
        assertTrue(
            "Expected viewer-ui-components, feature-build-studio, and feature-settings in resolveUiDirs()",
            guardedDirs.size == guardedModulePrefixes.size,
        )
        val violations = mutableListOf<String>()
        guardedDirs.forEach { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .forEach { file ->
                    val relPath = repoRoot.toPath().relativize(file.toPath()).toString().replace('\\', '/')
                    val source = file.readText(Charsets.UTF_8)
                    violations += findDirectClickableContainerCalls(source = source, relPath = relPath)
                }
        }
        assertTrue(
            "Found clickable containers in extracted UI modules omitting themedInteractiveState:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun extractedFeatureModuleClickableContainerGuardrailDetectsMissingThemedInteractiveState() {
        val violations = findDirectClickableContainerCalls(
            relPath = "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SampleRow.kt",
            source = """
                @Composable
                fun SampleRow() {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .audioClickable(role = Role.Button) {},
                    ) {}
                    Box(
                        modifier = Modifier
                            .themedInteractiveState(interactionSource = src)
                            .audioClickable(interactionSource = src, indication = LocalIndication.current) {},
                    ) {}
                }
            """.trimIndent(),
        )
        assertEquals(1, violations.size)
    }

    @Test
    fun auditedSharedInteractiveComponentsWireThemedInteractiveState() {
        val uiDirs = resolveUiDirs()
        val auditedFiles = listOf(
            "components/ThemedHairlineChipTab.kt",
            "components/ThemedSegmentedSubViewBar.kt",
            "components/AccessiblePrecisionSliders.kt",
            "components/AccessibleToggleAndMenuControls.kt",
            "components/BedtimeWindDownSheet.kt",
            "components/ParcelAudioBar.kt",
            "components/ThemedToolChrome.kt",
            "components/TeleportHistoryDropdown.kt",
            "components/QuickReplyToastHost.kt",
            "components/PoseStandControlCard.kt",
        )
        val missing = auditedFiles.filter { relPath ->
            val file = uiDirs.firstNotNullOfOrNull { dir -> File(dir, relPath).takeIf(File::isFile) }
            file == null || "themedInteractiveState(" !in stripCommentsPreservingNewlines(file.readText(Charsets.UTF_8))
        }
        assertTrue(
            "Expected all audited shared interactive component files to wire themedInteractiveState(...), missing: $missing",
            missing.isEmpty(),
        )
    }

    private fun findNonSpacingInlineWaiverViolations(
        relPath: String,
        lines: List<String>,
        allowlistsByMarker: Map<String, Set<String>>,
    ): Pair<List<String>, Set<String>> {
        val violations = mutableListOf<String>()
        val observedMarkers = mutableSetOf<String>()
        lines.forEachIndexed { idx, rawLine ->
            nonSpacingInlineWaiverRegex.findAll(rawLine).forEach { match ->
                val marker = match.groupValues[1]
                val tail = match.groupValues[2]
                observedMarkers += marker
                val allowedFiles = allowlistsByMarker[marker].orEmpty()
                if (relPath !in allowedFiles) {
                    violations += "$relPath:${idx + 1}: unallowlisted inline waiver '$marker' -> ${rawLine.trim()}"
                }
                if (waiverColonRationaleRegex.find(tail) == null) {
                    violations += "$relPath:${idx + 1}: inline waiver '$marker' requires a descriptive multi-word rationale -> ${rawLine.trim()}"
                }
            }
        }
        return violations to observedMarkers
    }

    @Test
    fun nonSpacingInlineWaiversRespectFileAllowlistsAndDescriptiveRationales() {
        val uiDir = resolveUiDir()
        val allowlistsByMarker = sharedManifest.nonSpacingInlineExemptionAllowlists +
            ("guardrail-allow-container-alpha" to verifiedContainerAlphaExemptionFiles)
        val violations = mutableListOf<String>()
        val observedByMarker = mutableMapOf<String, MutableSet<String>>()
        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val (fileViolations, seenMarkers) = findNonSpacingInlineWaiverViolations(
                relPath = relPath,
                lines = readSourceLines(file),
                allowlistsByMarker = allowlistsByMarker,
            )
            violations += fileViolations
            for (marker in seenMarkers) {
                observedByMarker.getOrPut(marker) { mutableSetOf() }.add(relPath)
            }
        }
        val staleEntries = mutableListOf<String>()
        for ((marker, allowlistedFiles) in sharedManifest.nonSpacingInlineExemptionAllowlists) {
            val observed = observedByMarker[marker].orEmpty()
            for (relPath in (allowlistedFiles - observed).sorted()) {
                staleEntries += "$marker: $relPath (0 remaining occurrences; remove from ui_token_exemption_manifest.json)"
            }
        }
        assertTrue(
            "Found stale entries in non_spacing_inline_exemption_allowlists:\n" + staleEntries.joinToString("\n"),
            staleEntries.isEmpty(),
        )
        assertTrue(
            "Found unallowlisted or inadequately documented non-spacing inline waivers:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun nonSpacingInlineWaiverGuardrailRejectsUnlistedFilesAndTrivialRationales() {
        val allowlists = mapOf(
            "guardrail-allow-hardcoded-color" to setOf("AllowedScreen.kt"),
            "guardrail-allow-raw-bevel3d" to setOf("AllowedScreen.kt"),
            "guardrail-allow-disabled-alpha" to emptySet(),
        )
        val (unlistedViolations, _) = findNonSpacingInlineWaiverViolations(
            relPath = "UnlistedScreen.kt",
            lines = listOf(
                "val c = Color.Black // guardrail-allow-hardcoded-color: camera viewfinder backdrop",
                "val a = ThemedControlStateTokens.DISABLED_ALPHA // guardrail-allow-disabled-alpha: x",
            ),
            allowlistsByMarker = allowlists,
        )
        assertEquals(
            "Expected 1 unlisted error on line 1 + 1 unlisted and 1 rationale error on line 2, got: $unlistedViolations",
            3,
            unlistedViolations.size,
        )

        val (trivialRationaleViolations, _) = findNonSpacingInlineWaiverViolations(
            relPath = "AllowedScreen.kt",
            lines = listOf(
                "val c1 = Color.Black // guardrail-allow-hardcoded-color: x",
                "val c2 = Color.White // guardrail-allow-hardcoded-color: ok",
                "val c3 = Color.Gray // guardrail-allow-hardcoded-color: a b",
                "val c4 = Color.Black // guardrail-allow-hardcoded-color: camera viewfinder backdrop",
                "val b1 = Modifier.bevel3DFrame(sunken = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel",
            ),
            allowlistsByMarker = allowlists,
        )
        assertEquals(
            "Expected lines 1..3 trivial rationales to fail and lines 4..5 multi-word rationales to pass (no count ceiling), got: $trivialRationaleViolations",
            3,
            trivialRationaleViolations.size,
        )
    }

    private val themedSurfaceOrClickableCallRegex = Regex("""(?<![A-Za-z0-9_])(ThemedSurface|ThemedClickableSurface)\s*\(""")
    private val themedSurfaceBorderGuardedCallRegex = Regex("""(?<![A-Za-z0-9_])(ThemedSurface|ThemedClickableSurface|ThemedCard)\s*\(""")
    private val materialThemeShapesReferenceRegex = Regex("""\bMaterialTheme\.shapes\.""")
    private val outlineVariantTokenRegex = Regex("""\boutlineVariant\b""")

    private fun countThemedSurfaceMaterialShapesOverrides(lines: List<String>): List<Pair<Int, String>> {
        val masked = stripCommentsPreservingNewlines(lines.joinToString("\n"))
        val hits = mutableListOf<Pair<Int, String>>()
        for (match in themedSurfaceOrClickableCallRegex.findAll(masked)) {
            val openIdx = match.range.last
            val closeIdx = findMatchingParenIndex(masked, openIdx)
            if (closeIdx == -1) continue
            val argsText = masked.substring(openIdx + 1, closeIdx)
            val shapeArg = extractNamedArgFromCall(argsText, "shape")
            if (materialThemeShapesReferenceRegex.containsMatchIn(shapeArg)) {
                val lineNo = masked.substring(0, match.range.first).count { it == '\n' } + 1
                hits += lineNo to lines[lineNo - 1].trim()
            }
        }
        return hits
    }

    private fun countThemedSurfaceOutlineVariantBorderOverrides(lines: List<String>): List<Pair<Int, String>> {
        val masked = stripCommentsPreservingNewlines(lines.joinToString("\n"))
        val hits = mutableListOf<Pair<Int, String>>()
        for (match in themedSurfaceBorderGuardedCallRegex.findAll(masked)) {
            val openIdx = match.range.last
            val closeIdx = findMatchingParenIndex(masked, openIdx)
            if (closeIdx == -1) continue
            val argsText = masked.substring(openIdx + 1, closeIdx)
            val borderArg = extractNamedArgFromCall(argsText, "border")
            val borderColorArg = extractNamedArgFromCall(argsText, "borderColor")
            if (outlineVariantTokenRegex.containsMatchIn(borderArg) || outlineVariantTokenRegex.containsMatchIn(borderColorArg)) {
                val lineNo = masked.substring(0, match.range.first).count { it == '\n' } + 1
                hits += lineNo to lines[lineNo - 1].trim()
            }
        }
        return hits
    }

    @Test
    fun themedSurfacesRespectRatchetedMaterialShapesOverrideAllowlist() {
        val violations = mutableListOf<String>()
        for (uiDir in resolveUiDirs()) {
            for ((relPath, file) in listUiKotlinFiles(uiDir)) {
                for ((lineNo, trimmed) in countThemedSurfaceMaterialShapesOverrides(readSourceLines(file))) {
                    violations += "$relPath:$lineNo: $trimmed"
                }
            }
        }
        assertTrue(
            "Found explicit MaterialTheme.shapes overrides on ThemedSurface/ThemedClickableSurface " +
                "(omit shape to inherit ThemedSurfaceRole defaults or use look.*Shape):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun themedSurfaceMaterialShapesGuardrailRejectsSyntheticOverrides() {
        val sampleLines = listOf(
            "ThemedSurface(role = ThemedSurfaceRole.CARD, shape = MaterialTheme.shapes.medium) {}",
            "ThemedSurface(role = ThemedSurfaceRole.TILE, shape = MaterialTheme.shapes.small) {}",
            "ThemedSurface(role = ThemedSurfaceRole.BADGE, shape = MaterialTheme.shapes.extraSmall) {}",
            "ThemedClickableSurface(onClick = {}, shape = MaterialTheme.shapes.small) {}",
            "ThemedSurface(role = ThemedSurfaceRole.CARD) {}",
            "ThemedSurface(role = ThemedSurfaceRole.BADGE, shape = look.tileShape) {}",
            "// ThemedSurface(shape = MaterialTheme.shapes.medium) {}",
        )
        val hits = countThemedSurfaceMaterialShapesOverrides(sampleLines)
        assertEquals(
            "Expected exactly 4 MaterialTheme.shapes override hits on ThemedSurface/ThemedClickableSurface, got: $hits",
            4,
            hits.size,
        )
    }

    @Test
    fun themedSurfacesRespectRatchetedOutlineVariantBorderAllowlist() {
        val violations = mutableListOf<String>()
        for (uiDir in resolveUiDirs()) {
            for ((relPath, file) in listUiKotlinFiles(uiDir)) {
                for ((lineNo, trimmed) in countThemedSurfaceOutlineVariantBorderOverrides(readSourceLines(file))) {
                    violations += "$relPath:$lineNo: $trimmed"
                }
            }
        }
        assertTrue(
            "Found cs.outlineVariant border overrides on ThemedSurface/ThemedClickableSurface/ThemedCard " +
                "(omit border/borderColor or pass null to inherit look.cardBorder):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private val clipCallRegex = Regex("""\.\s*clip\s*\(""")

    private fun countClipMaterialShapesOverrides(lines: List<String>): List<Pair<Int, String>> {
        val masked = stripCommentsPreservingNewlines(lines.joinToString("\n"))
        val hits = mutableListOf<Pair<Int, String>>()
        for (match in clipCallRegex.findAll(masked)) {
            val openIdx = match.range.last
            val closeIdx = findMatchingParenIndex(masked, openIdx)
            if (closeIdx == -1) continue
            val inner = masked.substring(openIdx + 1, closeIdx)
            if (materialThemeShapesReferenceRegex.containsMatchIn(inner)) {
                val lineNo = masked.substring(0, match.range.first).count { it == '\n' } + 1
                hits += lineNo to lines[lineNo - 1].trim()
            }
        }
        return hits
    }

    @Test
    fun uiFilesDoNotClipWithMaterialThemeShapes() {
        val violations = mutableListOf<String>()
        for (uiDir in resolveUiDirs()) {
            for ((relPath, file) in listUiKotlinFiles(uiDir)) {
                for ((lineNo, trimmed) in countClipMaterialShapesOverrides(readSourceLines(file))) {
                    violations += "$relPath:$lineNo: $trimmed"
                }
            }
        }
        assertTrue(
            "Found .clip(MaterialTheme.shapes.*) calls bypassing layout-pack geometry " +
                "(use look.tileShape, look.cardShape, or look.badgeShape):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun themedSurfaceOutlineVariantBorderGuardrailRejectsSyntheticOverrides() {
        val sampleLines = listOf(
            "ThemedSurface(role = ThemedSurfaceRole.CARD, borderColor = cs.outlineVariant) {}",
            "ThemedSurface(role = ThemedSurfaceRole.TILE, borderColor = if (selected) cs.primary else cs.outlineVariant) {}",
            "ThemedClickableSurface(onClick = {}, border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant)) {}",
            "ThemedCard(borderColor = cs.outlineVariant) {}",
            "ThemedSurface(role = ThemedSurfaceRole.CARD) {}",
            "ThemedSurface(role = ThemedSurfaceRole.TILE, borderColor = if (selected) cs.primary else null) {}",
            "// ThemedSurface(borderColor = cs.outlineVariant) {}",
        )
        val hits = countThemedSurfaceOutlineVariantBorderOverrides(sampleLines)
        assertEquals(
            "Expected exactly 4 outlineVariant border override hits on themed surfaces, got: $hits",
            4,
            hits.size,
        )
    }

    @Test
    fun circleShapeGuardrailRejectsSyntheticThemedButtonSurfaceAndProgressBoxClips() {
        val sampleLines = listOf(
            "ThemedButton(onClick = {}, shape = CircleShape) {}",
            "ThemedSurface(role = ThemedSurfaceRole.BADGE, shape = CircleShape) {}",
            "ThemedClickableSurface(onClick = {}, shape = CircleShape) {}",
            "Box(modifier = Modifier.height(6.dp).clip(CircleShape).background(cs.primary)) {}",
            "ThemedButton(onClick = {}) {}",
            "ThemedSurface(role = ThemedSurfaceRole.BADGE) {}",
            "Box(modifier = Modifier.height(6.dp).clip(look.progressTrackShape).background(cs.primary)) {}",
        )
        val violations = findAdHocCircleShapeViolations(
            relPath = "SyntheticScreen.kt",
            lines = sampleLines,
            allowFileAllowlist = false,
            includeCircularBox = true,
            includeCircularThemedSurface = true,
        )
        assertEquals(
            "Expected exactly 4 synthetic CircleShape violations (ThemedButton, ThemedSurface, ThemedClickableSurface, progress Box), got: $violations",
            4,
            violations.size,
        )
        assertTrue(violations.any { it.contains("(ThemedButton CircleShape)") })
        assertTrue(violations.any { it.contains("(ThemedSurface CircleShape)") })
        assertTrue(violations.any { it.contains("(ThemedClickableSurface CircleShape)") })
        assertTrue(violations.any { it.contains("(Box CircleShape)") })
    }

    private val unthemedAudioInteractiveCallRegex = Regex(
        """\.\s*(audioClickable|audioSelectable|audioToggleable|audioCombinedClickable)\s*(?:\(|\{)""",
    )
    private val themedInteractiveStateCallRegex = Regex(
        """\.\s*themedInteractiveState\s*\(""",
    )
    private val funModifierAudioDeclRegex = Regex(
        """\bfun\s+(?:<[^>]+>\s+)?Modifier\s*$""",
    )
    private val interactionSourceArgRegex = Regex(
        """\binteractionSource\s*=\s*([A-Za-z_][A-Za-z0-9_]*)""",
    )
    private val firstPositionalIdentRegex = Regex(
        """^\s*([A-Za-z_][A-Za-z0-9_]*)\s*(?:,|$)""",
    )
    private val enclosingFunHeaderRegex = Regex(
        """\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_.<>?]*\.)?[A-Za-z_][A-Za-z0-9_]*\s*\(""",
    )

    private fun skipBalancedDelimiter(text: String, openIdx: Int, openChar: Char, closeChar: Char): Int {
        var depth = 0
        var i = openIdx
        while (i < text.length) {
            when (text[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
            i++
        }
        return -1
    }

    private fun extractModifierChainSpan(masked: String, dotIdx: Int): IntRange {
        var i = dotIdx - 1
        while (i >= 0) {
            while (i >= 0 && masked[i].isWhitespace()) i--
            if (i < 0) break
            val ch = masked[i]
            if (ch == ')' || ch == '}' || ch == ']') {
                val matchOpen = when (ch) {
                    ')' -> '('
                    '}' -> '{'
                    else -> '['
                }
                var depth = 1
                i--
                while (i >= 0 && depth > 0) {
                    if (masked[i] == ch) {
                        depth++
                    } else if (masked[i] == matchOpen) {
                        depth--
                    }
                    i--
                }
                continue
            }
            if (ch.isLetterOrDigit() || ch == '_') {
                while (i >= 0 && (masked[i].isLetterOrDigit() || masked[i] == '_')) i--
                var j = i
                while (j >= 0 && masked[j].isWhitespace()) j--
                if (j >= 0 && masked[j] == '.') {
                    i = j - 1
                    continue
                }
                break
            }
            break
        }
        val start = i + 1

        val n = masked.length
        var j = dotIdx
        while (j < n) {
            while (j < n && masked[j].isWhitespace()) j++
            if (j >= n || masked[j] != '.') break
            j++
            while (j < n && masked[j].isWhitespace()) j++
            if (j >= n || !(masked[j].isLetter() || masked[j] == '_')) break
            while (j < n && (masked[j].isLetterOrDigit() || masked[j] == '_')) j++
            var k = j
            while (k < n && masked[k].isWhitespace()) k++
            if (k < n && masked[k] == '(') {
                val endP = skipBalancedDelimiter(masked, k, '(', ')')
                if (endP == -1) break
                j = endP
                k = j
                while (k < n && masked[k].isWhitespace()) k++
            }
            if (k < n && masked[k] == '{') {
                val endB = skipBalancedDelimiter(masked, k, '{', '}')
                if (endB == -1) break
                j = endB
            }
        }
        return start until j
    }

    private fun findEnclosingFunRange(masked: String, pos: Int): IntRange {
        var best = 0 until masked.length
        val n = masked.length
        for (match in enclosingFunHeaderRegex.findAll(masked)) {
            if (match.range.first > pos) break
            val endP = skipBalancedDelimiter(masked, match.range.last, '(', ')')
            if (endP == -1) continue
            var k = endP
            while (k < n && masked[k] != '{' && masked[k] != '=') k++
            if (k < n && masked[k] == '{') {
                val endB = skipBalancedDelimiter(masked, k, '{', '}')
                if (endB != -1 && pos in match.range.first until endB) {
                    best = match.range.first until endB
                }
            }
        }
        return best
    }

    private fun findUnthemedAudioInteractiveLines(source: String): List<Int> {
        val masked = stripCommentsAndStringsPreservingLines(source)
        val lines = mutableListOf<Int>()
        for (match in unthemedAudioInteractiveCallRegex.findAll(masked)) {
            val dotIdx = match.range.first
            val prefix = masked.substring((dotIdx - 80).coerceAtLeast(0), dotIdx)
            if (funModifierAudioDeclRegex.containsMatchIn(prefix)) continue

            val chainSpan = extractModifierChainSpan(masked, dotIdx)
            val chainText = masked.substring(chainSpan.first, chainSpan.last + 1)
            if (themedInteractiveStateCallRegex.containsMatchIn(chainText)) continue

            val callOpen = match.range.last
            var srcVar: String? = null
            if (masked[callOpen] == '(') {
                val callClose = skipBalancedDelimiter(masked, callOpen, '(', ')')
                if (callClose != -1) {
                    val args = masked.substring(callOpen + 1, callClose - 1)
                    srcVar = interactionSourceArgRegex.find(args)?.groupValues?.get(1)
                }
            }

            var pairedBySrc = false
            if (srcVar != null) {
                val funRange = findEnclosingFunRange(masked, dotIdx)
                val funSlice = masked.substring(funRange.first, funRange.last + 1)
                for (tm in themedInteractiveStateCallRegex.findAll(funSlice)) {
                    val tOpen = tm.range.last
                    val tClose = skipBalancedDelimiter(funSlice, tOpen, '(', ')')
                    if (tClose == -1) continue
                    val tArgs = funSlice.substring(tOpen + 1, tClose - 1)
                    val namedSrc = interactionSourceArgRegex.find(tArgs)?.groupValues?.get(1)
                    val posSrc = firstPositionalIdentRegex.find(tArgs)?.groupValues?.get(1)
                    if (namedSrc == srcVar || posSrc == srcVar) {
                        pairedBySrc = true
                        break
                    }
                }
            }
            if (pairedBySrc) continue

            val lineNo = masked.substring(0, dotIdx).count { it == '\n' } + 1
            lines += lineNo
        }
        return lines
    }

    private fun hasUnthemedAudioInteractiveWithoutThemedState(source: String): Boolean = findUnthemedAudioInteractiveLines(source).isNotEmpty()

    @Test
    fun audioInteractiveModifierFilesMustUseThemedInteractiveState() {
        val uiDir = resolveUiDir()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val source = readSourceLines(file).joinToString("\n")
            val unthemedLines = findUnthemedAudioInteractiveLines(source)
            if (unthemedLines.isNotEmpty()) {
                violations += "$relPath (lines ${unthemedLines.joinToString(", ")}): calls " +
                    ".audioClickable/.audioSelectable/.audioToggleable/.audioCombinedClickable without " +
                    ".themedInteractiveState in its modifier chain (use .themedAudioClickable / " +
                    ".themedAudioSelectable / .themedAudioToggleable / .themedAudioCombinedClickable or attach .themedInteractiveState)"
            }
        }

        assertTrue(
            "Found UI files using unthemed .audioClickable/.audioSelectable/.audioToggleable without " +
                "themedInteractiveState:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun unthemedAudioInteractiveGuardrailRejectsSyntheticUnthemedCalls() {
        assertTrue(
            "Unthemed .audioClickable without themedInteractiveState should be flagged",
            hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.audioClickable(onClick = onClick)) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            "Unthemed .audioSelectable without themedInteractiveState should be flagged",
            hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.audioSelectable(selected = true, onClick = onClick)) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            "Unthemed .audioToggleable without themedInteractiveState should be flagged",
            hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.audioToggleable(value = true, onValueChange = {})) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            "Unthemed .audioCombinedClickable without themedInteractiveState should be flagged",
            hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.audioCombinedClickable(onClickLabel = "Open", onClick = onClick)) {}
                """.trimIndent(),
            ),
        )
        assertEquals(
            "Mixed file with one paired control and one unpaired .audioClickable must flag the unpaired line",
            listOf(9),
            findUnthemedAudioInteractiveLines(
                """
                @Composable
                fun Mixed(onClick: () -> Unit) {
                    val src = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .themedInteractiveState(interactionSource = src)
                            .audioClickable(interactionSource = src, onClick = onClick),
                    ) {}
                    Box(modifier = Modifier.audioClickable(onClick = onClick)) {}
                }
                """.trimIndent(),
            ),
        )
        assertEquals(
            "Mixed file with a separate unshared interactionSource must still flag the unpaired line",
            listOf(10),
            findUnthemedAudioInteractiveLines(
                """
                @Composable
                fun MixedSeparateSource(onClick: () -> Unit) {
                    val pairedSrc = remember { MutableInteractionSource() }
                    val unpairedSrc = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .themedInteractiveState(interactionSource = pairedSrc)
                            .audioClickable(interactionSource = pairedSrc, onClick = onClick),
                    ) {}
                    Box(modifier = Modifier.audioClickable(interactionSource = unpairedSrc, onClick = onClick)) {}
                }
                """.trimIndent(),
            ),
        )
        assertTrue(
            ".themedAudioClickable should pass",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.themedAudioClickable(onClick = onClick)) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            ".themedAudioSelectable should pass",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.themedAudioSelectable(selected = true, onClick = onClick)) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            ".themedAudioToggleable should pass",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.themedAudioToggleable(value = true, onValueChange = {})) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            ".themedAudioCombinedClickable should pass",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(modifier = Modifier.themedAudioCombinedClickable(onClickLabel = "Open", onClick = onClick)) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            ".audioClickable paired with .themedInteractiveState should pass",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                Row(
                    modifier = Modifier
                        .themedInteractiveState(interactionSource = interactionSource)
                        .audioClickable(interactionSource = interactionSource, onClick = onClick),
                ) {}
                """.trimIndent(),
            ),
        )
        assertTrue(
            "Split-modifier shared wrapper pairing via interactionSource in the same function should pass",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                @Composable
                fun SharedChip(onClick: () -> Unit) {
                    val src = remember { MutableInteractionSource() }
                    val interactionModifier = Modifier.audioClickable(interactionSource = src, onClick = onClick)
                    Box(modifier = Modifier.themedInteractiveState(interactionSource = src).then(interactionModifier)) {}
                }
                """.trimIndent(),
            ),
        )
        assertTrue(
            "Extension function declaration Modifier.audioClickable should be ignored",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                @Composable
                fun Modifier.audioClickable(onClick: () -> Unit): Modifier = this
                """.trimIndent(),
            ),
        )
        assertTrue(
            "Commented-out .audioClickable should be ignored",
            !hasUnthemedAudioInteractiveWithoutThemedState(
                """
                // Row(modifier = Modifier.audioClickable(onClick = onClick)) {}
                val label = ".audioClickable(onClick = onClick)"
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun noRawTopAppBarOutsideUiComponentsAndAllLayoutPacksResolveHeadStyle() {
        val legacyRawTopAppBarAllowlist = emptyMap<String, Int>()
        val legacyEditorialHeadStyleAllowlist = emptyMap<String, Int>()
        val rawTopAppBarRegex = Regex("""(?<![A-Za-z0-9_])TopAppBar\s*\(""")
        val editorialHeadStyleRegex = Regex("""(?<![A-Za-z0-9_])HeadStyle\.EDITORIAL(?![A-Za-z0-9_])""")
        val uiDir = resolveUiDir()
        val repoRootPath = resolveRepoRoot().canonicalFile.toPath()
        val violations = mutableListOf<String>()
        val editorialViolations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val repoRelPath = repoRootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
            val isThemeOrUiComponents = repoRelPath.startsWith("viewer-theme/") ||
                repoRelPath.startsWith("viewer-ui-components/")
            val skipRawTopAppBar = relPath.startsWith("components/") || isThemeOrUiComponents
            if (skipRawTopAppBar && isThemeOrUiComponents) continue

            val lines = readSourceLines(file)
            var rawTopAppBarCount = 0
            var editorialHeadStyleCount = 0
            for (line in lines) {
                val code = line.substringBefore("//")
                if (!skipRawTopAppBar && rawTopAppBarRegex.containsMatchIn(code)) {
                    rawTopAppBarCount += 1
                }
                if (!isThemeOrUiComponents && editorialHeadStyleRegex.containsMatchIn(code)) {
                    editorialHeadStyleCount += 1
                }
            }
            if (!skipRawTopAppBar) {
                val allowed = legacyRawTopAppBarAllowlist[relPath] ?: 0
                if (rawTopAppBarCount > allowed) {
                    violations += "$repoRelPath: $rawTopAppBarCount raw TopAppBar( call(s) (allowed=$allowed); use ThemedScreenHeader instead"
                }
            }
            if (!isThemeOrUiComponents) {
                val allowedEditorial = legacyEditorialHeadStyleAllowlist[repoRelPath] ?: 0
                if (editorialHeadStyleCount > allowedEditorial) {
                    editorialViolations += "$repoRelPath: $editorialHeadStyleCount HeadStyle.EDITORIAL check(s) (allowed=$allowedEditorial); use ThemedScreenHeader or LookResolver.resolveScreenHeaderStyle instead"
                }
            }
        }
        assertTrue(
            "Raw Material 3 TopAppBar( calls found outside ui/components/:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        assertTrue(
            "Raw HeadStyle.EDITORIAL checks found outside viewer-theme/ and viewer-ui-components/:\n${editorialViolations.joinToString("\n")}",
            editorialViolations.isEmpty(),
        )

        val typography = androidx.compose.material3.Typography()
        val palette = app.linkpoint.viewer.theme.Palettes.ALL.first()
        val coveredHeadStyles = mutableSetOf<app.linkpoint.viewer.theme.HeadStyle>()
        for (pack in app.linkpoint.viewer.theme.LayoutPacks.ALL) {
            val cs = app.linkpoint.viewer.theme.buildLinkpointColorScheme(palette, layout = pack)
            val style = app.linkpoint.viewer.theme.LookResolver.resolveScreenHeaderStyle(
                layout = pack,
                colorScheme = cs,
                typography = typography,
            )
            coveredHeadStyles += style.headStyle
            val fgRatio = app.linkpoint.viewer.theme.ColorContrast.contrastRatio(
                style.contentColor,
                style.opaqueReferenceBackground,
            )
            assertTrue(
                "Pack ${pack.key} (${style.headStyle}) header foreground contrast $fgRatio < 4.5",
                fgRatio >= app.linkpoint.viewer.theme.ColorContrast.WCAG_AA_TEXT - 0.05,
            )
        }
        assertEquals(
            "All 6 HeadStyle variants must be represented across the 21 canonical layout packs",
            app.linkpoint.viewer.theme.HeadStyle.entries.toSet(),
            coveredHeadStyles,
        )
    }

    private val rawBrutalistWireframeGatingRegex = Regex(
        """\b(?:brutalist|forceOpaqueContainer|isBrutalist)\s*=\s*(?:\n\s*)?[^\n;)]*?\bChromeProfile\.BRUTALIST\b|!=\s*ChromeProfile\.BRUTALIST\b|\bChromeProfile\.BRUTALIST\s*!=""",
    )

    private fun findRawBrutalistWireframeGatingViolations(
        source: String,
        displayPath: String,
    ): List<String> {
        if ("ChromeProfile.BRUTALIST" !in source) return emptyList()
        val stripped = stripCommentsAndStringsForGuardrail(source)
        return rawBrutalistWireframeGatingRegex.findAll(stripped).map { match ->
            val lineNo = stripped.substring(0, match.range.first).count { it == '\n' } + 1
            val snippet = match.value.replace(Regex("""\s+"""), " ").trim()
            "$displayPath:$lineNo: raw ChromeProfile.BRUTALIST wireframe gating ($snippet); " +
                "use look.usesWireframeChromePolicy or a ResolvedLook-aware resolver overload"
        }.toList()
    }

    private fun stripCommentsAndStringsForGuardrail(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val ch = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                ch == '/' && next == '/' -> {
                    out.append("  ")
                    i += 2
                    while (i < n && source[i] != '\n') {
                        out.append(' ')
                        i++
                    }
                }

                ch == '/' && next == '*' -> {
                    out.append("  ")
                    i += 2
                    var depth = 1
                    while (i < n && depth > 0) {
                        val c = source[i]
                        val nx = if (i + 1 < n) source[i + 1] else '\u0000'
                        if (c == '/' && nx == '*') {
                            depth++
                            out.append("  ")
                            i += 2
                        } else if (c == '*' && nx == '/') {
                            depth--
                            out.append("  ")
                            i += 2
                        } else {
                            out.append(if (c == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }

                ch == '"' -> {
                    out.append(' ')
                    i++
                    while (i < n) {
                        val c = source[i]
                        if (c == '\\' && i + 1 < n) {
                            out.append("  ")
                            i += 2
                        } else if (c == '"') {
                            out.append(' ')
                            i++
                            break
                        } else {
                            out.append(if (c == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }

                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    @Test
    fun noRawBrutalistWireframeGatingInUiSources() {
        // Verify synthetic violations are detected.
        val syntheticViolation = """
            val colors = AccessibleControlsDefaults.resolveStatusBadgeColors(
                brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
            )
            val forceOpaqueContainer = look.chromeProfile == ChromeProfile.BRUTALIST || look.highContrast
            val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST
            val allowHalo = look.chromeProfile != ChromeProfile.BRUTALIST
        """.trimIndent()
        val syntheticHits = findRawBrutalistWireframeGatingViolations(syntheticViolation, "Synthetic.kt")
        assertEquals(
            "Expected all 4 synthetic raw ChromeProfile.BRUTALIST wireframe gating forms to be flagged, got: $syntheticHits",
            4,
            syntheticHits.size,
        )

        // Verify legitimate non-wireframe checks and comments do not trigger false positives.
        val cleanSnippet = """
            // brutalist = look.chromeProfile == ChromeProfile.BRUTALIST
            val label = "brutalist = look.chromeProfile == ChromeProfile.BRUTALIST"
            val titleTransform = if (chromeProfile == ChromeProfile.BRUTALIST) { s -> s } else { s -> s.uppercase() }
            val useWireframe = look.usesWireframeChromePolicy
        """.trimIndent()
        assertTrue(
            "Clean snippet should produce zero violations, got: ${findRawBrutalistWireframeGatingViolations(cleanSnippet, "Clean.kt")}",
            findRawBrutalistWireframeGatingViolations(cleanSnippet, "Clean.kt").isEmpty(),
        )

        val uiDir = resolveUiDir()
        val repoRootPath = resolveRepoRoot().canonicalFile.toPath()
        val exemptFiles = sharedManifest.brutalistWireframeChromeIdentityExemptFiles
        val matchedExempt = mutableSetOf<String>()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val repoRelPath = repoRootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
            val source = file.inputStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
            val hits = findRawBrutalistWireframeGatingViolations(source, repoRelPath)
            if (relPath in exemptFiles) {
                if (hits.isNotEmpty()) {
                    matchedExempt += relPath
                }
            } else {
                violations += hits
            }
        }

        val staleExempt = (exemptFiles - matchedExempt).sorted()
        assertTrue(
            "Stale brutalist_wireframe_chrome_identity_exempt_files entries with zero remaining hits: $staleExempt",
            staleExempt.isEmpty(),
        )
        assertTrue(
            "Raw ChromeProfile.BRUTALIST wireframe gating found in UI sources:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    private fun findTrailingBraceBlock(text: String, matchEnd: Int): Pair<Int, Int>? {
        val pos = matchEnd - 1
        val braceStart = if (text[pos] == '(') {
            val endParen = findMatchingDelimiter(text, pos, '(', ')')
            if (endParen == -1) return null
            var j = endParen + 1
            while (j < text.length && text[j] in " \t\r\n") j++
            if (j >= text.length || text[j] != '{') return null
            j
        } else {
            pos
        }
        val braceEnd = findMatchingDelimiter(text, braceStart, '{', '}')
        return if (braceEnd == -1) null else braceStart to braceEnd
    }

    private fun splitTopLevelWhenBranches(whenBody: String): List<String> {
        val arrowPositions = mutableListOf<Int>()
        var paren = 0
        var brace = 0
        var bracket = 0
        var i = 0
        while (i < whenBody.length - 1) {
            when (whenBody[i]) {
                '(' -> paren++

                ')' -> paren = (paren - 1).coerceAtLeast(0)

                '{' -> brace++

                '}' -> brace = (brace - 1).coerceAtLeast(0)

                '[' -> bracket++

                ']' -> bracket = (bracket - 1).coerceAtLeast(0)

                '-' -> if (whenBody[i + 1] == '>' && paren == 0 && brace == 0 && bracket == 0) {
                    arrowPositions += i + 2
                    i += 2
                    continue
                }
            }
            i++
        }
        if (arrowPositions.isEmpty()) return listOf(whenBody)
        return arrowPositions.mapIndexed { idx, start ->
            val end = if (idx + 1 < arrowPositions.size) arrowPositions[idx + 1] - 2 else whenBody.length
            whenBody.substring(start, end)
        }
    }

    private data class ConcurrentRowControls(
        val textFields: Int,
        val weightedTextFields: Int,
        val buttons: Int,
        val weightedChips: Int,
    )

    private fun countConcurrentRowControls(body: String): ConcurrentRowControls {
        val nestedContainerRe = Regex("""\b(Row|Column|LazyColumn)\s*(?:\(|\{)""")
        val whenRe = Regex("""\bwhen\b""")
        val controlCallRe = Regex("""\b(ThemedTextField|ThemedButton|ThemedChip)\s*\(""")
        val weightRe = Regex("""\.weight\s*\(""")

        var tfCount = 0
        var tfWeighted = 0
        var btnCount = 0
        var chipWeighted = 0
        val skipRanges = mutableListOf<IntRange>()

        for (nm in nestedContainerRe.findAll(body)) {
            if (nm.range.first > 0 && body[nm.range.first - 1] == '.') continue
            val block = findTrailingBraceBlock(body, nm.range.last + 1) ?: continue
            skipRanges += nm.range.first..block.second
        }

        for (wm in whenRe.findAll(body)) {
            if (skipRanges.any { wm.range.first in it }) continue
            var j = wm.range.last + 1
            while (j < body.length && body[j] in " \t\r\n") j++
            if (j < body.length && body[j] == '(') {
                val endParen = findMatchingDelimiter(body, j, '(', ')')
                if (endParen == -1) continue
                j = endParen + 1
                while (j < body.length && body[j] in " \t\r\n") j++
            }
            if (j >= body.length || body[j] != '{') continue
            val braceEnd = findMatchingDelimiter(body, j, '{', '}')
            if (braceEnd == -1) continue
            skipRanges += wm.range.first..braceEnd
            val whenBody = body.substring(j + 1, braceEnd)
            var maxTf = 0
            var maxTfW = 0
            var maxBtn = 0
            var maxChipW = 0
            for (branch in splitTopLevelWhenBranches(whenBody)) {
                val counts = countConcurrentRowControls(branch)
                maxTf = maxOf(maxTf, counts.textFields)
                maxTfW = maxOf(maxTfW, counts.weightedTextFields)
                maxBtn = maxOf(maxBtn, counts.buttons)
                maxChipW = maxOf(maxChipW, counts.weightedChips)
            }
            tfCount += maxTf
            tfWeighted += maxTfW
            btnCount += maxBtn
            chipWeighted += maxChipW
        }

        for (cm in controlCallRe.findAll(body)) {
            if (skipRanges.any { cm.range.first in it }) continue
            if (cm.range.first > 0 && body[cm.range.first - 1] == '.') continue
            val name = cm.groupValues[1]
            val cpStart = cm.range.last
            val cpEnd = findMatchingDelimiter(body, cpStart, '(', ')')
            val args = if (cpEnd != -1) body.substring(cpStart, cpEnd + 1) else ""
            val hasWeight = weightRe.containsMatchIn(args)
            when (name) {
                "ThemedTextField" -> {
                    tfCount++
                    if (hasWeight) tfWeighted++
                }

                "ThemedButton" -> btnCount++

                "ThemedChip" -> if (hasWeight) chipWeighted++
            }
        }

        return ConcurrentRowControls(tfCount, tfWeighted, btnCount, chipWeighted)
    }

    private fun findRigidAdaptiveRowViolations(
        source: String,
        displayPath: String,
    ): List<String> {
        if ("Row" !in source || ("ThemedTextField" !in source && "ThemedChip" !in source)) {
            return emptyList()
        }
        val masked = stripCommentsAndStringsForGuardrail(source)
        val rowStartRe = Regex("""\bRow\s*(?:\(|\{)""")
        val violations = mutableListOf<String>()
        for (match in rowStartRe.findAll(masked)) {
            if (match.range.first > 0 && masked[match.range.first - 1] == '.') continue
            val block = findTrailingBraceBlock(masked, match.range.last + 1) ?: continue
            val body = masked.substring(block.first + 1, block.second)
            val counts = countConcurrentRowControls(body)
            val lineNo = masked.substring(0, match.range.first).count { it == '\n' } + 1
            when {
                counts.textFields >= 2 ->
                    violations +=
                        "$displayPath:$lineNo: rigid Row contains ${counts.textFields} ThemedTextField inputs; use AdaptiveTwoColumnFormRow instead"

                counts.weightedTextFields >= 1 && counts.buttons >= 1 ->
                    violations +=
                        "$displayPath:$lineNo: rigid Row pairs weighted ThemedTextField with ThemedButton; use AdaptiveInputActionRow instead"

                counts.weightedChips >= 2 ->
                    violations +=
                        "$displayPath:$lineNo: rigid Row contains ${counts.weightedChips} weighted ThemedChip items; use AdaptiveActionButtonGroup or MovableReflowRowOrColumn instead"
            }
        }
        return violations
    }

    @Test
    fun noUnwrappedRigidFormOrChipRowsInUiSources() {
        val syntheticViolations = """
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedTextField(value = "a", onValueChange = {}, modifier = Modifier.weight(1f))
                ThemedTextField(value = "b", onValueChange = {}, modifier = Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedTextField(value = "a", onValueChange = {}, modifier = Modifier.weight(1f))
                ThemedButton(onClick = {}) { Text("Save") }
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                ThemedChip(label = "One", onClick = {}, modifier = Modifier.weight(1f))
                ThemedChip(label = "Two", onClick = {}, modifier = Modifier.weight(1f))
            }
        """.trimIndent()
        val syntheticHits = findRigidAdaptiveRowViolations(syntheticViolations, "Synthetic.kt")
        assertEquals(
            "Expected all 3 synthetic rigid Row patterns to be flagged, got: $syntheticHits",
            3,
            syntheticHits.size,
        )

        val cleanSnippet = """
            AdaptiveTwoColumnFormRow(
                firstField = { mod -> ThemedTextField(value = "a", onValueChange = {}, modifier = mod) },
                secondField = { mod -> ThemedTextField(value = "b", onValueChange = {}, modifier = mod) },
            )
            AdaptiveInputActionRow(
                input = { mod -> ThemedTextField(value = "a", onValueChange = {}, modifier = mod) },
                action = { mod -> ThemedButton(onClick = {}, modifier = mod) { Text("Save") } },
            )
            AdaptiveActionButtonGroup { itemModifier ->
                ThemedChip(label = "One", onClick = {}, modifier = itemModifier)
                ThemedChip(label = "Two", onClick = {}, modifier = itemModifier)
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                when (mode) {
                    0 -> ThemedChip(label = "Add", onClick = {}, modifier = Modifier.weight(1f))
                    else -> ThemedChip(label = "Remove", onClick = {}, modifier = Modifier.weight(1f))
                }
            }
        """.trimIndent()
        assertTrue(
            "Clean snippet should produce zero violations, got: ${findRigidAdaptiveRowViolations(cleanSnippet, "Clean.kt")}",
            findRigidAdaptiveRowViolations(cleanSnippet, "Clean.kt").isEmpty(),
        )

        val uiDir = resolveUiDir()
        val repoRootPath = resolveRepoRoot().canonicalFile.toPath()
        val exemptFiles = sharedManifest.rigidAdaptiveRowExemptFiles
        val matchedExempt = mutableSetOf<String>()
        val violations = mutableListOf<String>()

        for ((relPath, file) in listUiKotlinFiles(uiDir)) {
            val repoRelPath = repoRootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
            val source = file.inputStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
            val hits = findRigidAdaptiveRowViolations(source, repoRelPath)
            if (relPath in exemptFiles) {
                if (hits.isNotEmpty()) {
                    matchedExempt += relPath
                }
            } else {
                violations += hits
            }
        }

        val staleExempt = (exemptFiles - matchedExempt).sorted()
        assertTrue(
            "Stale rigid_adaptive_row_exempt_files entries with zero remaining hits: $staleExempt",
            staleExempt.isEmpty(),
        )
        assertTrue(
            "Unwrapped rigid form/chip Row layouts found in UI sources:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}

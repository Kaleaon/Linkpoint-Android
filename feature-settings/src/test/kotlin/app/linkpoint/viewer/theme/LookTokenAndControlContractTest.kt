package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.LiquidGlassShaderSources
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockCornerRadius
import app.linkpoint.viewer.ui.previewCardUsesEditorialInkRules
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class LookTokenAndControlContractTest : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun screenFilesHaveZeroRawMaterial3ControlImportsOrCallSites() {
        val uiDirs = resolveUiDirs()
        val forbiddenWidgets = listOf(
            "Button",
            "FilledTonalButton",
            "OutlinedButton",
            "TextButton",
            "ElevatedButton",
            "OutlinedTextField",
            "TextField",
            "FilterChip",
            "AssistChip",
            "InputChip",
            "SuggestionChip",
            "Switch",
            "Slider",
            "Checkbox",
            "RadioButton",
            "Card",
            "PrimaryTabRow",
            "SecondaryTabRow",
            "PrimaryScrollableTabRow",
            "SecondaryScrollableTabRow",
            "TabRow",
            "DropdownMenu",
            "Tab",
        )
        val importPattern = Regex("""^\s*import\s+androidx\.compose\.material3\.(${forbiddenWidgets.joinToString("|")})\s*$""", RegexOption.MULTILINE)
        val callPattern = Regex("""(?<!\bclass\s)(?<![A-Za-z0-9_.])(${forbiddenWidgets.joinToString("|")})\s*\(""")
        val allowedComponentWrapperFiles = setOf(
            "components${File.separator}ThemedControls.kt",
            "components${File.separator}ThemedTextFields.kt",
            "components${File.separator}ThemedSelectionControls.kt",
            "components${File.separator}ThemedDialogsAndMenus.kt",
            "components${File.separator}SkinSliderControl.kt",
        )

        val matchedWrapperFiles = mutableSetOf<String>()
        val violations = mutableListOf<String>()
        for (uiDir in uiDirs) {
            uiDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val rel = file.relativeTo(uiDir).path
                    val isAllowedWrapper = rel in allowedComponentWrapperFiles
                    val src = file.readText()
                    importPattern.findAll(src).forEach { match ->
                        if (isAllowedWrapper) {
                            matchedWrapperFiles += rel
                        } else {
                            violations += "$rel: forbidden M3 import '${match.groupValues[1]}'"
                        }
                    }
                    // Strip single-line comments before checking call sites
                    val codeOnly = src.lines().joinToString("\n") { line ->
                        val idx = line.indexOf("//")
                        if (idx >= 0) line.substring(0, idx) else line
                    }
                    callPattern.findAll(codeOnly).forEach { match ->
                        if (isAllowedWrapper) {
                            matchedWrapperFiles += rel
                        } else {
                            violations += "$rel: forbidden raw M3 call '${match.groupValues[1]}('"
                        }
                    }
                }
        }

        for (allowedRel in allowedComponentWrapperFiles) {
            if (allowedRel !in matchedWrapperFiles) {
                violations += "$allowedRel: stale allowedComponentWrapperFiles entry " +
                    "(0 forbidden Material 3 imports or calls; remove from allowlist)"
            }
        }

        assertTrue(
            "Screen files must use themed control wrappers instead of raw Material 3 controls:\n${violations.take(25).joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun screenFilesHaveZeroRawInteractiveSurfaceCallSites() {
        // Verify parser detects raw interactive Surface calls while ignoring non-interactive containers and comments.
        val syntheticViolations = findRawInteractiveSurfaceViolations(
            relPath = "Synthetic.kt",
            source = """
                // Surface(onClick = {})
                /* Surface(selected = true, onClick = {}) */
                Surface(
                    shape = look.panelShape,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.clickable(onClick = {}),
                ) {}
                Surface(
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    onClick = {},
                ) {}
                Surface(selected = true, onClick = {}) {}
                Surface(checked = false, onCheckedChange = {}) {}
            """.trimIndent(),
        )
        assertEquals(
            "Expected synthetic sample to report exactly 3 raw interactive Surface violations",
            3,
            syntheticViolations.size,
        )

        val uiDirs = resolveUiDirs()
        val allowedWrapperFile = "components${File.separator}ThemedCardsAndClickableSurfaces.kt"
        var allowedWrapperHitCount = 0
        val violations = mutableListOf<String>()
        for (uiDir in uiDirs) {
            uiDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val rel = file.relativeTo(uiDir).path
                    val fileViolations = findRawInteractiveSurfaceViolations(rel, file.readText())
                    if (rel == allowedWrapperFile) {
                        allowedWrapperHitCount += fileViolations.size
                    } else {
                        violations += fileViolations
                    }
                }
        }

        if (allowedWrapperHitCount == 0) {
            violations += "$allowedWrapperFile: stale allowedWrapperFile entry " +
                "(0 raw interactive Surface calls; remove exemption)"
        }

        assertTrue(
            "Screen files must use ThemedClickableSurface instead of raw interactive Material 3 Surface:\n" +
                violations.take(25).joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun allTenSemanticResolvedLookTokensHaveVerifiedUiConsumers() {
        val allUiSource = resolveUiDirs()
            .flatMap { uiDir ->
                uiDir.walkTopDown()
                    .filter { it.isFile && it.extension == "kt" }
                    .toList()
            }
            .joinToString("\n") { it.readText() }

        val requiredTokens = listOf(
            "cardAccentBarWidth",
            "cardAccentBarColor",
            "cardTopRuleWidth",
            "cardBottomRuleWidth",
            "segShape",
            "segActiveContainer",
            "segActiveContent",
            "segInactiveContainer",
            "segInactiveContent",
            "progressTrackShape",
            "measure",
        )
        for (token in requiredTokens) {
            assertTrue(
                "ResolvedLook.$token must be consumed under viewer/ui/",
                Regex("""\.$token\b""").containsMatchIn(allUiSource),
            )
        }
    }

    @Test
    fun uiFilesDoNotPassHardcodedEmphasisDpLiteralsDirectlyToThemedBorderOrBorderStroke() {
        val syntheticViolations = findHardcodedEmphasisBorderWidthViolations(
            relPath = "Synthetic.kt",
            source = """
                // Modifier.themedBorder(width = 2.dp, color = cs.primary)
                /* look.borderStroke(cs.primary, 4.dp) */
                Modifier.themedBorder(width = look.emphasisBorderWidth(2.dp), color = cs.primary)
                look.borderStroke(color = cs.primary, width = look.emphasisBorderWidth(1.5.dp))
                Modifier.themedBorder(width = 1.dp, color = cs.outlineVariant)
                Modifier.themedBorder(width = 0.5.dp, color = cs.outlineVariant)
                Modifier.themedBorder(width = 2.dp, color = cs.primary)
                look.borderStroke(color = cs.primary, width = maxOf(look.controlBorderWidth, 1.5.dp))
                look.borderStroke(scrimColors.shutterRingColor, 4.dp)
            """.trimIndent(),
        )
        assertEquals(
            "Expected synthetic sample to report exactly 3 hardcoded emphasis border width violations",
            3,
            syntheticViolations.size,
        )

        val sep = File.separator
        val allowedLegacyEmphasisBorderCounts = mapOf(
            "AppearanceLivePreviewCard.kt" to 1,
            "CanonicalPackShells.kt" to 2,
            "DesktopCameraHudLogic.kt" to 1,
            "InventoryGridAndRecents.kt" to 2,
            "LoginHeaderAndBanners.kt" to 1,
            "RootOrbitalShell.kt" to 1,
            "SpatialPinSheets.kt" to 1,
            "StargateCommandShell.kt" to 1,
            "WorldViewportLabelsAndReticle.kt" to 2,
            "components${sep}ChromeSurfaceDecorationPolicy.kt" to 1,
        )

        val observedCounts = mutableMapOf<String, Int>()
        val violations = mutableListOf<String>()
        for (uiDir in resolveUiDirs()) {
            uiDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val rel = file.relativeTo(uiDir).path
                    val fileViolations = findHardcodedEmphasisBorderWidthViolations(rel, file.readText())
                    if (fileViolations.isNotEmpty()) {
                        observedCounts[rel] = (observedCounts[rel] ?: 0) + fileViolations.size
                    }
                    val allowedCount = allowedLegacyEmphasisBorderCounts[rel] ?: 0
                    if (fileViolations.size > allowedCount) {
                        violations += fileViolations
                    }
                }
        }

        for ((allowedRel, allowedCount) in allowedLegacyEmphasisBorderCounts) {
            val observed = observedCounts[allowedRel] ?: 0
            if (observed < allowedCount) {
                violations += "$allowedRel: stale allowedLegacyEmphasisBorderCounts ceiling " +
                    "(expected $allowedCount, observed $observed; tighten or remove entry)"
            }
        }

        assertTrue(
            "UI border calls must route emphasis widths (> 1.dp) through look.emphasisBorderWidth(...):\n" +
                violations.take(25).joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun lookAwareContrastResolversDoNotHardcodeWcagAaLiterals() {
        val repoRoot = resolveRepoRoot()
        val guardedBlocks = listOf(
            "resolveThemedSurfaceStyle" to extractFunctionBody(
                File(repoRoot, "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedSurfaceStyleModels.kt").readText(),
                "fun resolveThemedSurfaceStyle(",
            ),
            "resolveThemedTabColors" to KotlinPackageSourceLookup.readDeclarationBlock(
                moduleDir = "viewer-theme",
                packageName = "app.linkpoint.viewer.ui.components",
                symbolName = "resolveThemedTabColors",
            ),
            "calibrateFrostedControlLook" to KotlinPackageSourceLookup.readDeclarationBlock(
                moduleDir = "viewer-ui-components",
                packageName = "app.linkpoint.viewer.ui.components",
                symbolName = "calibrateFrostedControlLook",
            ),
            "ThemedTab" to extractFunctionBody(
                File(repoRoot, "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedSelectionControls.kt").readText(),
                "fun ThemedTab(",
            ),
            "resolveDesktopTaskbarControlContentColor" to KotlinPackageSourceLookup.readDeclarationBlock(
                moduleDir = "viewer-ui-components",
                packageName = "app.linkpoint.viewer.ui.components",
                symbolName = "resolveDesktopTaskbarControlContentColor",
            ),
        )

        val violations = mutableListOf<String>()
        for ((name, body) in guardedBlocks) {
            if ("WCAG_AA_TEXT" in body) {
                violations += "$name body must not hardcode WCAG_AA_TEXT; use look.textFloor or minRatio parameter"
            }
            if ("WCAG_AA_CHROME" in body) {
                violations += "$name body must not hardcode WCAG_AA_CHROME; use look.chromeFloor or minRatio parameter"
            }
        }
        assertTrue(
            "Hardcoded WCAG AA contrast literal violations:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun canonicalTokensBundleConformsToSchemaV7Contract() {
        val root = loadCanonicalTokensRoot()
        val schemaVersion = root.getValue("schemaVersion").jsonPrimitive.content.toIntOrNull()
        assertEquals(
            "canonical-tokens.json must use schemaVersion 7 (re-export from linkpoint-design/scripts/export-android-tokens.mjs)",
            7,
            schemaVersion,
        )
        assertEquals(
            "https://kaleaon.github.io/linkpoint-design/schemas/android-canonical-tokens.schema.v7.json",
            root.getValue("\$schema").jsonPrimitive.content,
        )
        val topDesktopAdaptation = root.getValue("desktopAdaptation").jsonObject
        assertEquals(
            setOf("windowChrome", "menuBar", "taskbar", "cameraHud", "sweep"),
            topDesktopAdaptation.keys,
        )
        assertEquals(7, topDesktopAdaptation.getValue("windowChrome").jsonObject.size)
        assertEquals(6, topDesktopAdaptation.getValue("menuBar").jsonObject.size)
        assertEquals(4, topDesktopAdaptation.getValue("taskbar").jsonObject.size)
        assertEquals(3, topDesktopAdaptation.getValue("cameraHud").jsonObject.size)
        assertEquals(4, topDesktopAdaptation.getValue("sweep").jsonObject.size)
        val densityTokens = root.getValue("densityTokens").jsonObject
        assertEquals(
            setOf("minTouchTarget", "compactGapClamp", "tiers", "layoutOverrides"),
            densityTokens.keys,
        )
        val tactileBevel = root.getValue("tactileBevel").jsonObject
        assertEquals(
            setOf(
                "disabledAlphaScale",
                "highContrastAlphaScale",
                "normalRimWidth",
                "highContrastRimWidthFloor",
                "raised",
                "sunken",
            ),
            tactileBevel.keys,
        )
        val motionContracts = root.getValue("motionContracts").jsonObject
        assertEquals(
            1,
            motionContracts.getValue("schemaVersion").jsonPrimitive.content.toIntOrNull(),
        )
        assertEquals(
            "linkpoint-motion-contracts-v1",
            motionContracts.getValue("id").jsonPrimitive.content,
        )
        assertTrue(
            "motionContracts must define systemReserved, springBounds, profiles, and reducedMotionPolicy",
            motionContracts.keys.containsAll(
                setOf("systemReserved", "springBounds", "profiles", "reducedMotionPolicy"),
            ),
        )
        assertTrue(
            "motionContracts.profiles must be non-empty",
            motionContracts.getValue("profiles").jsonObject.isNotEmpty(),
        )
        val skinContractsRoot = loadSkinContractsRoot()
        assertEquals(
            "canonical-tokens.json and skin-contracts.v1.json must record matching sourceCommit SHAs",
            skinContractsRoot.getValue("sourceCommit").jsonPrimitive.content,
            root.getValue("sourceCommit").jsonPrimitive.content,
        )
        val layouts = root.getValue("layouts").jsonArray
        assertEquals(21, layouts.size)
        val validFontTokens = PackFontToken.entries.map { it.name }.toSet()
        val validShadowPolicies = ShadowPolicy.entries.map { it.name }.toSet()
        for (elem in layouts) {
            val entry = elem.jsonObject
            val id = entry.getValue("canonicalId").jsonPrimitive.content
            val displayFontToken = entry.getValue("displayFontToken").jsonPrimitive.content
            val bodyFontToken = entry.getValue("bodyFontToken").jsonPrimitive.content
            val shadowPolicy = entry.getValue("shadowPolicy").jsonPrimitive.content
            assertTrue(
                "$id displayFontToken '$displayFontToken' must be a valid PackFontToken",
                displayFontToken in validFontTokens,
            )
            assertTrue(
                "$id bodyFontToken '$bodyFontToken' must be a valid PackFontToken",
                bodyFontToken in validFontTokens,
            )
            assertTrue(
                "$id shadowPolicy '$shadowPolicy' must be a valid ShadowPolicy",
                shadowPolicy in validShadowPolicies,
            )
            if (id == "stargate") {
                assertEquals(
                    "stargate navChrome must be STARGATE_COMMAND directly in canonical-tokens.json",
                    "STARGATE_COMMAND",
                    entry.getValue("navChrome").jsonPrimitive.content,
                )
            }
            if (id == "winamp") {
                assertEquals(
                    "winamp navChrome must be WINAMP_CLASSIC in canonical-tokens.json",
                    "WINAMP_CLASSIC",
                    entry.getValue("navChrome").jsonPrimitive.content,
                )
                assertEquals(
                    "winamp look.card must be BEVEL in canonical-tokens.json",
                    "BEVEL",
                    entry.getValue("look").jsonObject.getValue("card").jsonPrimitive.content,
                )
                assertEquals(
                    "winamp shadowPolicy must be BEVEL in canonical-tokens.json",
                    "BEVEL",
                    shadowPolicy,
                )
            }
        }

        val win95PaletteJson = root.getValue("palettes").jsonArray
            .map { it.jsonObject }
            .firstOrNull { it.getValue("canonicalId").jsonPrimitive.content == "win95_classic" }
        assertNotNull("Expected win95_classic entry in canonical-tokens.json", win95PaletteJson)
        val win95ShadowsJson = win95PaletteJson!!
            .getValue("effects").jsonObject
            .getValue("shadows").jsonObject
        val win95Blur = win95ShadowsJson.getValue("blur").jsonPrimitive.content.toFloat()
        assertEquals("win95_classic in canonical-tokens.json must use zero-blur shadows", 0f, win95Blur, 0f)

        val expectedWin95Da = LayoutPacks.WIN95.desktopAdaptation
        val win95DaJson = win95PaletteJson.getValue("desktopAdaptation").jsonObject
        val win95ChromeJson = win95DaJson.getValue("windowChrome").jsonObject
        val win95ChromeShadowJson = win95ChromeJson.getValue("shadow").jsonObject
        assertEquals(
            expectedWin95Da.windowChrome.titleBarHeight.value,
            win95ChromeJson.getValue("titleBarHeightDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.windowChrome.headerStyle.name,
            win95ChromeJson.getValue("headerStyle").jsonPrimitive.content,
        )
        assertEquals(
            expectedWin95Da.windowChrome.cornerStyle.name,
            win95ChromeJson.getValue("cornerStyle").jsonPrimitive.content,
        )
        assertEquals(
            expectedWin95Da.windowChrome.panelRadius.value,
            win95ChromeJson.getValue("panelRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.windowChrome.controlRadius.value,
            win95ChromeJson.getValue("controlRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.windowChrome.borderWidth.value,
            win95ChromeJson.getValue("borderWidthDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(2.dp, expectedWin95Da.windowChrome.shadow.offsetX)
        assertEquals(2.dp, expectedWin95Da.windowChrome.shadow.offsetY)
        assertEquals(0.dp, expectedWin95Da.windowChrome.shadow.blurRadius)
        val win95JsonOffsetX = win95ChromeShadowJson.getValue("offsetXDp").jsonPrimitive.content.toFloat()
        assertTrue(
            "win95_classic canonical-tokens.json offsetXDp must be 2f (or legacy 1f before next linkpoint-design sync), got $win95JsonOffsetX",
            win95JsonOffsetX == 2f || win95JsonOffsetX == 1f,
        )
        assertEquals(
            expectedWin95Da.windowChrome.shadow.offsetY.value,
            win95ChromeShadowJson.getValue("offsetYDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.windowChrome.shadow.blurRadius.value,
            win95ChromeShadowJson.getValue("blurRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )

        val retroOsPaletteJson = root.getValue("palettes").jsonArray
            .map { it.jsonObject }
            .firstOrNull { it.getValue("canonicalId").jsonPrimitive.content == "retro_os" }
        assertNotNull("Expected retro_os entry in canonical-tokens.json", retroOsPaletteJson)
        val retroOsChromeShadowJson = retroOsPaletteJson!!
            .getValue("desktopAdaptation").jsonObject
            .getValue("windowChrome").jsonObject
            .getValue("shadow").jsonObject
        assertEquals(
            expectedWin95Da.windowChrome.shadow.offsetX.value,
            retroOsChromeShadowJson.getValue("offsetXDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.windowChrome.shadow.offsetY.value,
            retroOsChromeShadowJson.getValue("offsetYDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.windowChrome.shadow.blurRadius.value,
            retroOsChromeShadowJson.getValue("blurRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )

        val win95MenuJson = win95DaJson.getValue("menuBar").jsonObject
        val win95MenuShadowJson = win95MenuJson.getValue("dropdownShadow").jsonObject
        assertEquals(
            expectedWin95Da.menuBar.height.value,
            win95MenuJson.getValue("heightDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.menuBar.fontSize.value,
            win95MenuJson.getValue("fontSizeSp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.menuBar.letterSpacingEm,
            win95MenuJson.getValue("letterSpacingEm").jsonPrimitive.content.toFloat(),
            0.0001f,
        )
        assertEquals(
            expectedWin95Da.menuBar.textTransform.name,
            win95MenuJson.getValue("textTransform").jsonPrimitive.content,
        )
        assertEquals(
            expectedWin95Da.menuBar.dropdownRadius.value,
            win95MenuJson.getValue("dropdownRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.menuBar.dropdownShadow.blurRadius.value,
            win95MenuShadowJson.getValue("blurRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )

        val win95TaskbarJson = win95DaJson.getValue("taskbar").jsonObject
        assertEquals(
            expectedWin95Da.taskbar.height.value,
            win95TaskbarJson.getValue("heightDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.taskbar.buttonRadius.value,
            win95TaskbarJson.getValue("buttonRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.taskbar.dockAlignment.name,
            win95TaskbarJson.getValue("dockAlignment").jsonPrimitive.content,
        )
        assertEquals(
            expectedWin95Da.taskbar.quickChatBorderRadius.value,
            win95TaskbarJson.getValue("quickChatBorderRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )

        val win95CameraJson = win95DaJson.getValue("cameraHud").jsonObject
        val win95CameraShadowJson = win95CameraJson.getValue("shadow").jsonObject
        assertEquals(
            expectedWin95Da.cameraHud.panelRadius.value,
            win95CameraJson.getValue("panelRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.cameraHud.buttonRadius.value,
            win95CameraJson.getValue("buttonRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.cameraHud.shadow.blurRadius.value,
            win95CameraShadowJson.getValue("blurRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )

        val win95SweepJson = win95DaJson.getValue("sweep").jsonObject
        assertEquals(
            expectedWin95Da.sweep.elbowWidth.value,
            win95SweepJson.getValue("elbowWidthDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.sweep.titleCapRadius.value,
            win95SweepJson.getValue("titleCapRadiusDp").jsonPrimitive.content.toFloat(),
            0f,
        )
        assertEquals(
            expectedWin95Da.sweep.accentBand.name,
            win95SweepJson.getValue("accentBand").jsonPrimitive.content,
        )
        assertEquals(
            expectedWin95Da.sweep.showElbowBar,
            win95SweepJson.getValue("showElbowBar").jsonPrimitive.content.toBooleanStrict(),
        )
    }

    @Test
    fun win95ClassicPresetMaintainsZeroBlurShadowsAndSharpBevelComboParity() {
        val palette = Palettes.byKey("win95_classic")
        assertEquals("win95_classic", palette.key)
        val shadowEffect = palette.effects?.shadows
        assertNotNull("Palettes.byKey(\"win95_classic\") must declare effects.shadows", shadowEffect)
        assertEquals("win95_classic ShadowEffect.blur must be 0f", 0f, shadowEffect!!.blur, 0f)

        val combo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.id == "win95_desktop" }
        assertNotNull("Expected win95_desktop in LayoutPacks.FEATURED_COMBOS", combo)
        assertEquals(LayoutPacks.WIN95.key, combo!!.layoutKey)
        assertEquals("win95_classic", combo.paletteKey)

        val win95Layout = LayoutPacks.byKey(combo.layoutKey)
        assertEquals(CornerProfile.SHARP, win95Layout.cornerProfile)
        assertEquals(ShadowPolicy.BEVEL, win95Layout.shadowPolicy)
        assertEquals(CardStyle.BEVEL, win95Layout.look.card)
        assertEquals(0.dp, win95Layout.cornerSmall)
        assertEquals(0.dp, win95Layout.cornerMedium)
        assertEquals(0.dp, win95Layout.cornerLarge)

        val paletteDa = palette.desktopAdaptation
        assertNotNull("Palettes.byKey(\"win95_classic\") must declare desktopAdaptation", paletteDa)
        assertEquals(
            "Palettes.byKey(\"win95_classic\").desktopAdaptation must match LayoutPacks.WIN95.desktopAdaptation",
            LayoutPacks.WIN95.desktopAdaptation,
            paletteDa,
        )
        assertEquals(DesktopCornerStyle.SHARP, paletteDa!!.windowChrome.cornerStyle)
        assertEquals(0.dp, paletteDa.windowChrome.panelRadius)
        assertEquals(0.dp, paletteDa.windowChrome.controlRadius)
        assertEquals(2.dp, paletteDa.windowChrome.borderWidth)
        assertEquals(0.dp, paletteDa.windowChrome.shadow.blurRadius)
        assertEquals(DesktopTextTransform.NONE, paletteDa.menuBar.textTransform)
        assertEquals(0.dp, paletteDa.menuBar.dropdownRadius)
        assertEquals(0.dp, paletteDa.menuBar.dropdownShadow.blurRadius)
        assertEquals(0.dp, paletteDa.taskbar.buttonRadius)
        assertEquals(0.dp, paletteDa.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, paletteDa.cameraHud.panelRadius)
        assertEquals(0.dp, paletteDa.cameraHud.buttonRadius)
        assertEquals(0.dp, paletteDa.cameraHud.shadow.blurRadius)
        assertEquals(2.dp, paletteDa.windowChrome.shadow.offsetX)
        assertEquals(2.dp, paletteDa.windowChrome.shadow.offsetY)

        val retroOsPalette = Palettes.byKey("retro_os")
        assertEquals("retro_os", retroOsPalette.key)
        val retroOsEffectShadow = retroOsPalette.effects?.shadows
        assertNotNull("Palettes.byKey(\"retro_os\") must declare effects.shadows", retroOsEffectShadow)
        assertEquals("retro_os ShadowEffect.elevation must be 2f", 2f, retroOsEffectShadow!!.elevation, 0f)
        assertEquals("retro_os ShadowEffect.blur must be 0f", 0f, retroOsEffectShadow.blur, 0f)
        assertEquals("retro_os ShadowEffect.color must match win95_classic", 0x73000000, retroOsEffectShadow.color)
        assertEquals(
            "Palettes.byKey(\"retro_os\").desktopAdaptation must match LayoutPacks.WIN95.desktopAdaptation",
            LayoutPacks.WIN95.desktopAdaptation,
            retroOsPalette.desktopAdaptation,
        )
    }

    @Test
    fun all21LayoutPacksProvideValidSemanticLookTokensMatchingCanonicalDefinitions() {
        assertEquals(21, LayoutPacks.ALL.size)
        for (pack in LayoutPacks.ALL) {
            assertNotNull("${pack.key} must declare LayoutLook", pack.look)
            assertTrue("${pack.key} gap must be non-negative", pack.look.gap.value >= 0f)
        }

        // Verify canonical packs match linkpoint-design layouts.js
        assertEquals(CardStyle.BOX, LayoutPacks.TERMINAL.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.TERMINAL.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.TERMINAL.look.seg)
        assertTrue(LayoutPacks.TERMINAL.look.chips)

        assertEquals(CardStyle.CRT, LayoutPacks.PIP_BOY.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.PIP_BOY.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.PIP_BOY.look.seg)

        assertEquals(CardStyle.RULE, LayoutPacks.SWISS.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.SWISS.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.SWISS.look.seg)
        assertFalse(LayoutPacks.SWISS.look.chips)
        assertEquals(16.dp, LayoutPacks.SWISS.look.gap)

        assertEquals(CardStyle.BOX, LayoutPacks.BRUTALIST.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.BRUTALIST.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.BRUTALIST.look.seg)
        assertFalse(LayoutPacks.BRUTALIST.look.chips)
        assertEquals(4.dp, LayoutPacks.BRUTALIST.look.gap)

        assertEquals(CardStyle.BEVEL, LayoutPacks.SKEUOMORPH.look.card)
        assertEquals(HeadStyle.STACK, LayoutPacks.SKEUOMORPH.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.SKEUOMORPH.look.seg)

        assertEquals(CardStyle.CAP, LayoutPacks.LCARS.look.card)
        assertEquals(HeadStyle.SWEEP, LayoutPacks.LCARS.look.head)
        assertEquals(SegStyle.FILL, LayoutPacks.LCARS.look.seg)
        assertTrue(LayoutPacks.LCARS.look.chips)

        assertEquals(CardStyle.FLAT, LayoutPacks.METRO.look.card)
        assertEquals(HeadStyle.PIVOT, LayoutPacks.METRO.look.head)
        assertEquals(SegStyle.PIVOT, LayoutPacks.METRO.look.seg)
        assertFalse(LayoutPacks.METRO.look.chips)
        assertTrue("Metro must use pure-black void background", LayoutPacks.METRO.useVoidBackground)

        assertEquals(CardStyle.RULE, LayoutPacks.RULE_RAIL.look.card)
        assertEquals(HeadStyle.RULE, LayoutPacks.RULE_RAIL.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.RULE_RAIL.look.seg)
        assertFalse(LayoutPacks.RULE_RAIL.look.chips)

        assertEquals(CardStyle.QUIET, LayoutPacks.PRESS.look.card)
        assertEquals(HeadStyle.EDITORIAL, LayoutPacks.PRESS.look.head)
        assertEquals(SegStyle.TEXT, LayoutPacks.PRESS.look.seg)
        assertFalse(LayoutPacks.PRESS.look.chips)
        assertNotNull("Press editorial layout must define reading measure", LayoutPacks.PRESS.look.measure)

        assertEquals(CardStyle.GLOSS, LayoutPacks.FRUTIGER_AERO.look.card)
        assertEquals(CardStyle.FROSTED, LayoutPacks.LIQUID_GLASS.look.card)
        assertEquals(CardStyle.TONAL, LayoutPacks.M3_EXPRESSIVE.look.card)
        assertEquals(CardStyle.CHAMFER, LayoutPacks.STARGATE.look.card)
        assertEquals(CardStyle.CHAMFER, LayoutPacks.CYBERPUNK.look.card)
        assertEquals(4.dp, LayoutPacks.CYBERPUNK.look.gap)

        // Canonical retro_os resolves cleanly alongside saved win95 keys
        assertEquals(LayoutPacks.WIN95, LayoutPacks.byKey("retro_os"))
        assertEquals(LayoutPacks.WIN95, LayoutPacks.byKey("retro-os"))
        assertEquals(LayoutPacks.WIN95, LayoutPacks.byKey("win95"))
        assertTrue(LayoutPacks.isCanonical("retro_os"))
        assertTrue(LayoutPacks.isCanonical("retro-os"))
        assertTrue(LayoutPacks.isCanonical("win95"))
        assertEquals(HeadStyle.TITLEBAR, LayoutPacks.WIN95.look.head)
        assertEquals(CardStyle.BEVEL, LayoutPacks.WIN95.look.card)
        assertEquals(SegStyle.FILL, LayoutPacks.WIN95.look.seg)
        assertTrue(LayoutPacks.WIN95.look.chips)
        assertEquals(8.dp, LayoutPacks.WIN95.look.gap)
    }

    @Test
    fun sharpBevelWin95PreservesZeroDpCornersAndElevationWhileSkeuomorphStaysRounded() {
        val win95 = LayoutPacks.WIN95
        val skeuomorph = LayoutPacks.SKEUOMORPH
        val pipBoy = LayoutPacks.PIP_BOY

        assertTrue("Win95 must trigger isSharpBevel", LookResolver.isSharpBevel(win95))
        assertFalse("Skeuomorph must not trigger isSharpBevel", LookResolver.isSharpBevel(skeuomorph))
        assertFalse("Pip-Boy CRT must not trigger isSharpBevel", LookResolver.isSharpBevel(pipBoy))

        // Win95 sharp bevel: RectangleShape across all shapes and 0.dp elevation
        assertEquals(RectangleShape, LookResolver.buttonShapeFor(win95))
        assertEquals(RectangleShape, LookResolver.badgeShapeFor(win95))
        assertEquals(RectangleShape, LookResolver.cardShapeFor(win95))
        assertEquals(RectangleShape, LookResolver.panelShapeFor(win95))
        assertEquals(RectangleShape, LookResolver.inputShapeFor(win95))
        assertEquals(RectangleShape, LookResolver.trackShapeFor(win95))

        // Skeuomorph rounded bevel: RoundedCornerShape preserved across all shapes
        assertTrue(LookResolver.buttonShapeFor(skeuomorph) is RoundedCornerShape)
        assertTrue(LookResolver.badgeShapeFor(skeuomorph) is RoundedCornerShape)
        assertTrue(LookResolver.cardShapeFor(skeuomorph) is RoundedCornerShape)
        assertTrue(LookResolver.panelShapeFor(skeuomorph) is RoundedCornerShape)
        assertTrue(LookResolver.inputShapeFor(skeuomorph) is RoundedCornerShape)
        assertTrue(LookResolver.trackShapeFor(skeuomorph) is RoundedCornerShape)

        // Pip-Boy CRT: crisp 2dp RoundedCornerShape across shapes
        assertTrue(LookResolver.buttonShapeFor(pipBoy) is RoundedCornerShape)
        assertTrue(LookResolver.badgeShapeFor(pipBoy) is RoundedCornerShape)
        assertTrue(LookResolver.cardShapeFor(pipBoy) is RoundedCornerShape)
        assertTrue(LookResolver.panelShapeFor(pipBoy) is RoundedCornerShape)
        assertTrue(LookResolver.inputShapeFor(pipBoy) is RoundedCornerShape)
        assertTrue(LookResolver.trackShapeFor(pipBoy) is RoundedCornerShape)

        for (palette in Palettes.ALL) {
            val win95Cs = buildLinkpointColorScheme(palette, win95)
            val win95Extra = buildLinkpointExtraColors(palette, win95)
            val win95Look = LookResolver.resolve(win95, win95Cs, win95Extra)
            assertEquals("Win95 cardElevation must be 0.dp for ${palette.key}", 0.dp, win95Look.cardElevation)
            assertEquals(RectangleShape, win95Look.cardShape)
            assertEquals(RectangleShape, win95Look.panelShape)
            assertEquals(RectangleShape, win95Look.buttonShape)
            assertEquals(RectangleShape, win95Look.badgeShape)
            assertEquals(RectangleShape, win95Look.inputShape)
            assertEquals(RectangleShape, win95Look.tileShape)
            assertEquals(RectangleShape, win95Look.feedShape)
            val (win95HeaderFg, win95HeaderBg) = LookResolver.headerColorsFor(win95, win95Cs.primary, win95Cs, win95Extra)
            assertEquals("Win95 TITLEBAR header bg must use opaque accent", win95Cs.primary.copy(alpha = 1f), win95HeaderBg)
            assertTrue(
                "Win95 TITLEBAR header contrast must meet WCAG AA for ${palette.key}",
                ColorContrast.contrastRatio(win95HeaderFg, win95HeaderBg) >= ColorContrast.WCAG_AA_TEXT,
            )

            val skeuoCs = buildLinkpointColorScheme(palette, skeuomorph)
            val skeuoExtra = buildLinkpointExtraColors(palette, skeuomorph)
            val skeuoLook = LookResolver.resolve(skeuomorph, skeuoCs, skeuoExtra)
            assertEquals("Skeuomorph cardElevation must remain 2.dp for ${palette.key}", 2.dp, skeuoLook.cardElevation)
            assertTrue(skeuoLook.cardShape is RoundedCornerShape)
            assertTrue(skeuoLook.tileShape is RoundedCornerShape)
            assertTrue(skeuoLook.feedShape is RoundedCornerShape)

            val pipBoyCs = buildLinkpointColorScheme(palette, pipBoy)
            val pipBoyExtra = buildLinkpointExtraColors(palette, pipBoy)
            val pipBoyLook = LookResolver.resolve(pipBoy, pipBoyCs, pipBoyExtra)
            assertEquals("Pip-Boy CRT cardElevation must be 0.dp for ${palette.key}", 0.dp, pipBoyLook.cardElevation)
            assertNotNull("Pip-Boy CRT must resolve cardBorder for ${palette.key}", pipBoyLook.cardBorder)
        }
    }

    @Test
    fun all21LayoutPacksMatchSkinContractsSurfaceTreatmentAndShadowPolicy() {
        val expectedTreatments = loadSkinContractsSurfaceTreatments()
        assertEquals(
            "skin-contracts.v1.json must define every NavChrome value",
            NavChrome.entries.toSet(),
            expectedTreatments.keys,
        )

        val canonicalShadowPolicies = loadCanonicalShadowPolicies()
        assertEquals(21, canonicalShadowPolicies.size)

        val expectedNoneKeys = setOf(
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.LCARS.key,
            LayoutPacks.METRO.key,
        )
        val expectedBevelKeys = setOf(LayoutPacks.WIN95.key, LayoutPacks.WINAMP.key)
        val palette = Palettes.ALL.first()

        assertEquals(21, LayoutPacks.ALL.size)
        for (pack in LayoutPacks.ALL) {
            val contractTreatment = expectedTreatments.getValue(pack.navChrome)
            assertEquals(
                "${pack.key} (${pack.navChrome}) surfaceTreatmentFor must match skin-contracts.v1.json",
                contractTreatment,
                LookResolver.surfaceTreatmentFor(pack),
            )

            val expectedShadowPolicy = when (pack.key) {
                in expectedNoneKeys -> ShadowPolicy.NONE
                in expectedBevelKeys -> ShadowPolicy.BEVEL
                else -> ShadowPolicy.ELEVATED
            }
            assertEquals(
                "${pack.key} shadowPolicy must match layout-schema.v3.json contract",
                expectedShadowPolicy,
                pack.shadowPolicy,
            )
            canonicalShadowPolicies[pack.key]?.let { canonicalPolicy ->
                assertEquals(
                    "${pack.key} shadowPolicy must match canonical-tokens.json",
                    canonicalPolicy,
                    pack.shadowPolicy,
                )
            }

            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} resolved.surfaceTreatment must match skin-contracts.v1.json",
                contractTreatment,
                resolved.surfaceTreatment,
            )
            assertEquals(
                "${pack.key} resolved.shadowPolicy must match pack.shadowPolicy",
                expectedShadowPolicy,
                resolved.shadowPolicy,
            )
            assertEquals(
                "${pack.key} resolved.elevatedChrome must derive from shadowPolicy == ELEVATED",
                expectedShadowPolicy == ShadowPolicy.ELEVATED,
                resolved.elevatedChrome,
            )
        }

        // Explicit checks for the reconciled SurfaceTreatment skins
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.POLISHED))
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.ORBITAL))
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.PSP_XMB))
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA))
        assertEquals(SurfaceTreatment.GLOSS, LookResolver.surfaceTreatmentFor(LayoutPacks.FRUTIGER_AERO))
        assertEquals(SurfaceTreatment.BEVEL, LookResolver.surfaceTreatmentFor(LayoutPacks.WIN95))
        assertEquals(SurfaceTreatment.BEVEL, LookResolver.surfaceTreatmentFor(LayoutPacks.WINAMP))
    }

    @Test
    fun pipBoyLayoutResolvesElevatedShadowPolicyAndNonZeroFloaterElevation() {
        assertEquals(
            "CanonicalLayoutPacks.PIP_BOY must emit ShadowPolicy.ELEVATED",
            ShadowPolicy.ELEVATED,
            CanonicalLayoutPacks.PIP_BOY.shadowPolicy,
        )
        assertEquals(
            "LayoutPacks.PIP_BOY must use ShadowPolicy.ELEVATED",
            ShadowPolicy.ELEVATED,
            LayoutPacks.PIP_BOY.shadowPolicy,
        )

        val palette = Palettes.requireByKey("pipboy_blue")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme)
        val resolvedLook = LookResolver.resolve(
            layout = LayoutPacks.PIP_BOY,
            colorScheme = scheme,
            extra = extra,
            paletteDesktopAdaptation = palette.desktopAdaptation,
        )
        assertEquals(ShadowPolicy.ELEVATED, resolvedLook.shadowPolicy)
        assertTrue("PIP_BOY resolved look must enable elevatedChrome", resolvedLook.elevatedChrome)

        val activeChrome = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.PIP_BOY,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = resolvedLook.desktopAdaptation,
            isLight = palette.light,
        )
        assertTrue("Active PIP_BOY desktop floater must have shadow enabled", activeChrome.shadow.enabled)
        assertNotEquals("Active PIP_BOY desktop floater shadow must not be NONE", DesktopShadowSpec.NONE, activeChrome.shadow)
        assertTrue("Active PIP_BOY desktop floater must have non-zero elevation", activeChrome.elevation > 0.dp)

        val inactiveChrome = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.PIP_BOY,
            colorScheme = scheme,
            isActive = false,
            isShaded = false,
            desktopAdaptation = resolvedLook.desktopAdaptation,
            isLight = palette.light,
        )
        assertTrue("Inactive PIP_BOY desktop floater must retain shadow enabled", inactiveChrome.shadow.enabled)
        assertTrue("Inactive PIP_BOY desktop floater must have non-zero elevation", inactiveChrome.elevation > 0.dp)
        assertTrue(
            "Active PIP_BOY floater elevation must exceed inactive elevation",
            activeChrome.elevation > inactiveChrome.elevation,
        )
    }

    @Test
    fun sevenSyncedPalettesMatchUpstreamDesktopChromeProfiles() {
        data class ExpectedChrome(
            val headerStyle: DesktopHeaderStyle,
            val cornerStyle: DesktopCornerStyle,
            val panelRadiusDp: Float,
            val controlRadiusDp: Float,
            val borderWidthDp: Float,
        )

        val expectedProfiles = mapOf(
            "pipboy_blue" to ExpectedChrome(DesktopHeaderStyle.TERMINAL_BAR, DesktopCornerStyle.SHARP, 2f, 2f, 2f),
            "pipboy_white" to ExpectedChrome(DesktopHeaderStyle.TERMINAL_BAR, DesktopCornerStyle.SHARP, 2f, 2f, 2f),
            "pipboy_manual" to ExpectedChrome(DesktopHeaderStyle.TERMINAL_BAR, DesktopCornerStyle.SHARP, 2f, 2f, 2f),
            "cyber_ice" to ExpectedChrome(DesktopHeaderStyle.GLASS, DesktopCornerStyle.PILL, 20f, 14f, 1f),
            "stargate_sg1" to ExpectedChrome(DesktopHeaderStyle.GEOMETRIC_STEPPED, DesktopCornerStyle.SHARP, 6f, 4f, 1f),
            "stargate_destiny" to ExpectedChrome(DesktopHeaderStyle.GEOMETRIC_STEPPED, DesktopCornerStyle.SHARP, 6f, 4f, 1f),
            "stargate_atlantis" to ExpectedChrome(DesktopHeaderStyle.GLASS, DesktopCornerStyle.ROUNDED, 16f, 14f, 1f),
        )

        val defaultLayout = LayoutPacks.POLISHED.copy(desktopAdaptation = DesktopAdaptation.DEFAULT)
        for ((key, expected) in expectedProfiles) {
            val palette = Palettes.requireByKey(key)
            val paletteWc = requireNotNull(palette.desktopAdaptation) {
                "$key must declare palette desktopAdaptation"
            }.windowChrome
            assertEquals("$key palette headerStyle", expected.headerStyle, paletteWc.headerStyle)
            assertEquals("$key palette cornerStyle", expected.cornerStyle, paletteWc.cornerStyle)
            assertEquals("$key palette panelRadius", expected.panelRadiusDp.dp, paletteWc.panelRadius)
            assertEquals("$key palette controlRadius", expected.controlRadiusDp.dp, paletteWc.controlRadius)
            assertEquals("$key palette borderWidth", expected.borderWidthDp.dp, paletteWc.borderWidth)

            val scheme = buildLinkpointColorScheme(palette, defaultLayout)
            val extra = buildLinkpointExtraColors(palette, defaultLayout, scheme)
            val resolvedWc = LookResolver.resolve(
                layout = defaultLayout,
                colorScheme = scheme,
                extra = extra,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            ).desktopAdaptation.windowChrome
            assertEquals("$key resolved headerStyle on default layout", expected.headerStyle, resolvedWc.headerStyle)
            assertEquals("$key resolved cornerStyle on default layout", expected.cornerStyle, resolvedWc.cornerStyle)
            assertEquals("$key resolved panelRadius on default layout", expected.panelRadiusDp.dp, resolvedWc.panelRadius)
            assertEquals("$key resolved controlRadius on default layout", expected.controlRadiusDp.dp, resolvedWc.controlRadius)
            assertEquals("$key resolved borderWidth on default layout", expected.borderWidthDp.dp, resolvedWc.borderWidth)
        }
    }

    @Test
    fun skinContractsAreSelfConsistentAcrossNavChromeSurfaceTreatmentsAndChromeEnums() {
        val root = loadSkinContractsRoot()

        // 0. Verify sourceCommit, contentHash, and sourceContentHash provenance fields
        val gitShaRegex = Regex("^[0-9a-f]{40}$")
        val sha256Regex = Regex("^sha256:[0-9a-f]{64}$")
        val sourceCommit = root.getValue("sourceCommit").jsonPrimitive.content
        val contentHash = root.getValue("contentHash").jsonPrimitive.content
        val sourceContentHash = root.getValue("sourceContentHash").jsonPrimitive.content
        assertTrue(
            "skin-contracts.v1.json sourceCommit must be a 40-char lowercase hex SHA (found '$sourceCommit')",
            gitShaRegex.matches(sourceCommit),
        )
        assertTrue(
            "skin-contracts.v1.json contentHash must be a sha256 digest (found '$contentHash')",
            sha256Regex.matches(contentHash),
        )
        assertTrue(
            "skin-contracts.v1.json sourceContentHash must be a sha256 digest (found '$sourceContentHash')",
            sha256Regex.matches(sourceContentHash),
        )
        assertEquals(
            "skin-contracts.v1.json sourceContentHash must match contentHash",
            contentHash,
            sourceContentHash,
        )

        // 1. Parse surfaceTreatments -> webCardLooks and verify coverage
        val surfaceTreatmentsArray = root.getValue("surfaceTreatments").jsonArray
        val looksByTreatment = linkedMapOf<SurfaceTreatment, Set<String>>()
        for (stElem in surfaceTreatmentsArray) {
            val stObj = stElem.jsonObject
            val treatment = SurfaceTreatment.valueOf(stObj.getValue("name").jsonPrimitive.content)
            val webCardLooksArray = stObj.getValue("webCardLooks").jsonArray
            val looks = linkedSetOf<String>()
            for (lookElem in webCardLooksArray) {
                val cardLook = lookElem.jsonPrimitive.content
                assertTrue(
                    "Duplicate webCardLook '$cardLook' inside surfaceTreatments[$treatment]",
                    looks.add(cardLook),
                )
            }
            val previousSet = looksByTreatment.put(treatment, looks)
            assertNull("Duplicate surfaceTreatment '$treatment' in skin-contracts.v1.json", previousSet)
        }
        assertEquals(
            "surfaceTreatments must cover every SurfaceTreatment enum entry",
            SurfaceTreatment.entries.toSet(),
            looksByTreatment.keys,
        )

        // 2. Verify every navChrome entry's webCardLook belongs to its declared surfaceTreatment
        //    and matches LayoutPack.look.card
        val packByNavChrome = LayoutPacks.ALL.associateBy { it.navChrome }
        assertEquals(
            "Expected 1:1 mapping between LayoutPacks.ALL and NavChrome.entries",
            NavChrome.entries.toSet(),
            packByNavChrome.keys,
        )
        val navChromeArray = root.getValue("navChrome").jsonArray
        val seenNavChromes = linkedSetOf<NavChrome>()
        for (navElem in navChromeArray) {
            val entry = navElem.jsonObject
            val navChrome = NavChrome.valueOf(entry.getValue("name").jsonPrimitive.content)
            val declaredTreatment = SurfaceTreatment.valueOf(entry.getValue("surfaceTreatment").jsonPrimitive.content)
            val webCardLook = entry.getValue("webCardLook").jsonPrimitive.content
            assertTrue("Duplicate navChrome entry '$navChrome' in skin-contracts.v1.json", seenNavChromes.add(navChrome))

            val allowedLooks = looksByTreatment.getValue(declaredTreatment)
            assertTrue(
                "navChrome '$navChrome' declares webCardLook='$webCardLook' which is not in " +
                    "surfaceTreatments[$declaredTreatment].webCardLooks=$allowedLooks",
                webCardLook in allowedLooks,
            )

            val pack = packByNavChrome.getValue(navChrome)
            val packCardLook = pack.look.card.name.lowercase()
            assertEquals(
                "navChrome '$navChrome' (${pack.key}) webCardLook must match LayoutPack.look.card",
                packCardLook,
                webCardLook,
            )
            assertEquals(
                "LookResolver.surfaceTreatmentFor(${pack.key}) must match skin-contracts.v1.json",
                declaredTreatment,
                LookResolver.surfaceTreatmentFor(pack),
            )
        }
        assertEquals(NavChrome.entries.toSet(), seenNavChromes)

        // 3. Verify chromeEnums cover every Kotlin SliderTrackStyle, LoginHeaderStyle, and PreviewCardChrome entry
        val chromeEnums = root.getValue("chromeEnums").jsonObject
        fun parseEnumNames(key: String): Set<String> {
            val array = chromeEnums.getValue(key).jsonArray
            val names = linkedSetOf<String>()
            for (elem in array) {
                val name = elem.jsonObject.getValue("name").jsonPrimitive.content
                assertTrue("Duplicate $key entry '$name' in skin-contracts.v1.json", names.add(name))
            }
            return names
        }
        assertEquals(
            "skin-contracts.v1.json chromeEnums.SliderTrackStyle must match Kotlin SliderTrackStyle.entries",
            SliderTrackStyle.entries.map { it.name }.toSet(),
            parseEnumNames("SliderTrackStyle"),
        )
        assertEquals(
            "skin-contracts.v1.json chromeEnums.LoginHeaderStyle must match Kotlin LoginHeaderStyle.entries",
            LoginHeaderStyle.entries.map { it.name }.toSet(),
            parseEnumNames("LoginHeaderStyle"),
        )
        assertEquals(
            "skin-contracts.v1.json chromeEnums.PreviewCardChrome must match Kotlin PreviewCardChrome.entries",
            PreviewCardChrome.entries.map { it.name }.toSet(),
            parseEnumNames("PreviewCardChrome"),
        )
    }

    @Test
    fun lookResolverEnforcesWcagContrastAcrossAll64PalettesBy21LayoutPacks() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)
        val expectedTreatments = loadSkinContractsSurfaceTreatments()
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)

                assertEquals(layout.look, resolved.look)
                assertEquals(layout.key, resolved.layoutKey)
                val expectedTreatment = expectedTreatments.getValue(layout.navChrome)
                assertEquals("$tag surfaceTreatment must match skin-contracts.v1.json", expectedTreatment, resolved.surfaceTreatment)
                assertEquals("$tag shadowPolicy must match LayoutPack", layout.shadowPolicy, resolved.shadowPolicy)
                assertEquals(
                    "$tag elevatedChrome must derive from shadowPolicy == ELEVATED",
                    layout.shadowPolicy == ShadowPolicy.ELEVATED,
                    resolved.elevatedChrome,
                )
                assertNotNull("$tag controlTrackShape must be resolved", resolved.controlTrackShape)
                assertNotNull("$tag progressTrackShape must be resolved", resolved.progressTrackShape)
                assertTrue("$tag controlBorderWidth must be >= 1dp", resolved.controlBorderWidth >= 1.dp)
                assertNotNull("$tag controlThumbShape must be resolved", resolved.controlThumbShape)
                assertNotNull("$tag checkboxShape must be resolved", resolved.checkboxShape)
                assertNotNull("$tag radioShape must be resolved", resolved.radioShape)
                assertNotNull("$tag sliderTrackStyle must be resolved", resolved.sliderTrackStyle)
                assertNotNull("$tag avatarClipShape must be resolved", resolved.avatarClipShape)
                assertNotNull("$tag loginHeaderStyle must be resolved", resolved.loginHeaderStyle)
                assertNotNull("$tag previewCardChrome must be resolved", resolved.previewCardChrome)

                // Text contrast >= 4.5:1
                val cardBgRef = if (resolved.cardSurface == Color.Transparent) scheme.surface else resolved.cardSurface
                assertMinContrast("$tag cardContent vs cardSurface", resolved.cardContentColor, cardBgRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag headerFg vs headerBg", resolved.headerForeground, resolved.headerBackground, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag primaryButton", resolved.primaryButtonContent, resolved.primaryButtonContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag tonalButton", resolved.tonalButtonContent, resolved.tonalButtonContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag outlinedButton vs cardSurface", resolved.outlinedButtonContent, cardBgRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag textButton vs cardSurface", resolved.textButtonContent, cardBgRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag chipActive", resolved.chipActiveContent, resolved.chipActiveContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag chipInactive", resolved.chipInactiveContent, resolved.chipInactiveContainer, ColorContrast.WCAG_AA_TEXT)
                val segActiveBgRef = if (resolved.segActiveContainer == Color.Transparent) scheme.surface else resolved.segActiveContainer
                val segInactiveBgRef = if (resolved.segInactiveContainer == Color.Transparent) scheme.surface else resolved.segInactiveContainer
                assertMinContrast("$tag segActive", resolved.segActiveContent, segActiveBgRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag segInactive", resolved.segInactiveContent, segInactiveBgRef, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag inputText vs inputContainer", resolved.inputTextColor, resolved.inputContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag inputPlaceholder vs inputContainer", resolved.inputPlaceholderColor, resolved.inputContainer, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag controlThumbOn vs trackOn", resolved.controlThumbOn, resolved.controlTrackOn, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$tag controlThumbOff vs trackOff", resolved.controlThumbOff, resolved.controlTrackOff, ColorContrast.WCAG_AA_TEXT)

                // Chrome contrast >= 3.0:1
                assertMinContrast("$tag headerDivider vs cardSurface", resolved.headerDividerColor, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag outlinedButtonBorder vs cardSurface", resolved.outlinedButtonBorder, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag chipBorder vs chipInactiveContainer", resolved.chipBorderColor, resolved.chipInactiveContainer, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag inputFocusedBorder vs inputContainer", resolved.inputFocusedBorder, resolved.inputContainer, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag inputUnfocusedBorder vs inputContainer", resolved.inputUnfocusedBorder, resolved.inputContainer, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag controlBorder vs cardSurface", resolved.controlBorder, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag focusRingColor vs cardSurface", resolved.focusRingColor, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag focusRingHaloColor vs focusRingColor", resolved.focusRingHaloColor, resolved.focusRingColor, ColorContrast.WCAG_AA_CHROME)
                assertTwoColorFocusContrast("$tag focusRing pair vs panelSurface", resolved.focusRingColor, resolved.focusRingHaloColor, resolved.panelSurface, ColorContrast.WCAG_AA_CHROME)
                assertTwoColorFocusContrast("$tag focusRing pair vs headerBackground", resolved.focusRingColor, resolved.focusRingHaloColor, resolved.headerBackground, ColorContrast.WCAG_AA_CHROME)
                val isRetroOsBevelTitlebar = layout.look.card == CardStyle.BEVEL && layout.look.head == HeadStyle.TITLEBAR
                assertEquals(
                    "$tag focusRingStyle must be DOTTED iff BEVEL + TITLEBAR",
                    if (isRetroOsBevelTitlebar) FocusRingStyle.DOTTED else FocusRingStyle.SOLID,
                    resolved.focusRingStyle,
                )
                assertEquals(
                    "$tag focusRingExtraInset must be 4.dp iff BEVEL + TITLEBAR",
                    if (isRetroOsBevelTitlebar) 4.dp else 0.dp,
                    resolved.focusRingExtraInset,
                )

                // Static Liquid Glass pill border >= 3.0:1 against primaryContainer
                assertMinContrast(
                    "$tag liquidGlassActivePillBorder vs primaryContainer",
                    resolved.liquidGlassActivePillBorder,
                    scheme.primaryContainer.copy(alpha = 1f),
                    ColorContrast.WCAG_AA_CHROME,
                )

                // Translucent + damped AGSL Liquid Glass contrast invariants
                if (resolved.surfaceTreatment == SurfaceTreatment.FROSTED) {
                    val frostedBtnTint = ColorContrast.resolveLiquidGlassTint(
                        baseTint = scheme.surfaceContainerHigh,
                        alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
                    )
                    val frostedBtnEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                        tint = frostedBtnTint,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
                    )
                    frostedBtnEnvelope.forEachIndexed { idx, bg ->
                        assertMinContrast("$tag frosted outlinedButtonContent env[$idx]", resolved.outlinedButtonContent, bg, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag frosted outlinedButtonBorder env[$idx]", resolved.outlinedButtonBorder, bg, ColorContrast.WCAG_AA_CHROME)
                    }
                }
            }
        }
    }

    @Test
    fun liquidGlassTranslucentAndAgslContrastEnvelopesPassAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertTrue(
            "REFRACTIVE_GLASS_AGSL shader source must be non-empty",
            LiquidGlassShaderSources.REFRACTIVE_GLASS_AGSL.isNotBlank(),
        )
        assertTrue(
            "Damped dark-mode AGSL topSpecular gain must stay <= 0.08 so dark glass clears WCAG AA",
            ColorContrast.LIQUID_GLASS_AGSL_DARK_SPECULAR_GAIN <= 0.08f,
        )
        assertTrue(
            "Light-mode AGSL topSpecular delta must remain positive for glass meniscus cues",
            ColorContrast.LIQUID_GLASS_AGSL_LIGHT_SPECULAR_DELTA > 0f,
        )

        val shellPresets = listOf(
            Triple("rail", ColorContrast.LIQUID_GLASS_RAIL_ALPHA, ColorContrast.LIQUID_GLASS_RAIL_REFRACTION),
            Triple("topbar", ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA, ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION),
            Triple("dock", ColorContrast.LIQUID_GLASS_DOCK_ALPHA, ColorContrast.LIQUID_GLASS_DOCK_REFRACTION),
        )
        val envelopeLabels = listOf("plain/#FFFFFF", "plain/#000000", "agsl/#FFFFFF", "agsl/#000000")

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val resolved = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, scheme, extra)

            // Rail, top bar, and dock over #FFFFFF and #000000 in plain and damped AGSL modes
            for ((surfaceName, alpha, refraction) in shellPresets) {
                val resolvedTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = scheme.surfaceContainerHigh,
                    alpha = alpha,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = refraction,
                )
                assertTrue(
                    "${palette.key} $surfaceName tint must remain translucent (< 0.98 alpha)",
                    resolvedTint.alpha < ColorContrast.LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX,
                )
                val envelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = resolvedTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = refraction,
                )
                envelope.forEachIndexed { idx, bg ->
                    val ctx = "${palette.key} $surfaceName ${envelopeLabels[idx]}"
                    assertMinContrast("$ctx liquidGlassForeground", resolved.liquidGlassForeground, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$ctx liquidGlassSecondaryForeground", resolved.liquidGlassSecondaryForeground, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$ctx liquidGlassRimBorder", resolved.liquidGlassRimBorder, bg, ColorContrast.WCAG_AA_CHROME)
                }
            }

            // Frosted outlined button over #FFFFFF and #000000 in plain and damped AGSL modes
            val buttonTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = scheme.surfaceContainerHigh,
                alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            )
            assertTrue(
                "${palette.key} frosted outlined button alpha must be >= 0.80",
                buttonTint.alpha >= 0.80f,
            )
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = buttonTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            ).forEachIndexed { idx, bg ->
                val ctx = "${palette.key} outlinedButton ${envelopeLabels[idx]}"
                assertMinContrast("$ctx outlinedButtonContent", resolved.outlinedButtonContent, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("$ctx outlinedButtonBorder", resolved.outlinedButtonBorder, bg, ColorContrast.WCAG_AA_CHROME)
            }

            // Static pill borders (LoginHeaderStyle.LIQUID_GLASS_PILL & active LiquidGlassShell nav pills)
            assertMinContrast(
                "${palette.key} liquidGlassActivePillBorder vs primaryContainer",
                resolved.liquidGlassActivePillBorder,
                scheme.primaryContainer.copy(alpha = 1f),
                ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun allFrostedPacksEnforceCardTextAndBorderContrastAgainstLiquidGlassEnvelopeAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.LIQUID_GLASS,
        )
        assertEquals(
            "All 4 FROSTED packs must map to SurfaceTreatment.FROSTED",
            frostedPacks.map { it.key }.toSet(),
            LayoutPacks.ALL.filter { LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED }.map { it.key }.toSet(),
        )
        assertEquals(
            "MAC_AQUA must remain on SurfaceTreatment.AQUA_PORCELAIN",
            SurfaceTreatment.AQUA_PORCELAIN,
            LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA),
        )

        val envelopeLabels = listOf("plain/#FFFFFF", "plain/#000000", "agsl/#FFFFFF", "agsl/#000000")
        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, scheme, extra)
                val cardContrastSurface = resolved.cardSurface.copy(alpha = 1f)
                val frostedCardTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = cardContrastSurface,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )
                val envelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = frostedCardTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )
                val cardBorder = resolved.cardBorder
                val panelBorder = resolved.panelBorder
                assertNotNull("${palette.key} × ${pack.key} cardBorder must be non-null", cardBorder)
                assertNotNull("${palette.key} × ${pack.key} panelBorder must be non-null", panelBorder)
                val cardBorderColor = (cardBorder!!.brush as SolidColor).value
                val panelBorderColor = (panelBorder!!.brush as SolidColor).value

                envelope.forEachIndexed { idx, bg ->
                    val ctx = "${palette.key} × ${pack.key} card ${envelopeLabels[idx]}"
                    assertMinContrast("$ctx cardContentColor", resolved.cardContentColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$ctx cardBorder", cardBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                    assertMinContrast("$ctx panelBorder", panelBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }
            }
        }
    }

    @Test
    fun focusRingStyleAndExtraInsetMatchRetroOsContract() {
        val palette = Palettes.ALL.first()
        val win95 = LookResolver.resolve(
            LayoutPacks.WIN95,
            buildLinkpointColorScheme(palette, LayoutPacks.WIN95),
            buildLinkpointExtraColors(palette, LayoutPacks.WIN95),
        )
        assertEquals(FocusRingStyle.DOTTED, win95.focusRingStyle)
        assertEquals(4.dp, win95.focusRingExtraInset)

        for (nonRetroPack in listOf(LayoutPacks.WINAMP, LayoutPacks.SKEUOMORPH)) {
            val resolved = LookResolver.resolve(
                nonRetroPack,
                buildLinkpointColorScheme(palette, nonRetroPack),
                buildLinkpointExtraColors(palette, nonRetroPack),
            )
            assertEquals("${nonRetroPack.key} must use SOLID focus ring", FocusRingStyle.SOLID, resolved.focusRingStyle)
            assertEquals("${nonRetroPack.key} must use 0.dp extra inset", 0.dp, resolved.focusRingExtraInset)
        }

        for (layout in LayoutPacks.ALL) {
            val resolved = LookResolver.resolve(
                layout,
                buildLinkpointColorScheme(palette, layout),
                buildLinkpointExtraColors(palette, layout),
            )
            val expectedStyle = if (layout.key == LayoutPacks.WIN95.key) FocusRingStyle.DOTTED else FocusRingStyle.SOLID
            val expectedInset = if (layout.key == LayoutPacks.WIN95.key) 4.dp else 0.dp
            assertEquals("${layout.key} focusRingStyle", expectedStyle, resolved.focusRingStyle)
            assertEquals("${layout.key} focusRingExtraInset", expectedInset, resolved.focusRingExtraInset)
        }
    }

    @Test
    fun skinNativeControlsHaveZeroMaterial3FallbackBranches() {
        val skinControlFiles = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinNativeControlPalettes.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinCheckboxControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinRadioControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSliderControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinProgressControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinMacAquaProgressIndicators.kt",
        )
        val src = skinControlFiles.joinToString("\n") { readAppSource(it) }
        assertFalse("SkinNativeControls must not import Material 3 Switch", src.contains("import androidx.compose.material3.Switch"))
        assertFalse("SkinNativeControls must not import Material 3 Checkbox", src.contains("import androidx.compose.material3.Checkbox"))
        assertFalse("SkinNativeControls must not import Material 3 RadioButton", src.contains("import androidx.compose.material3.RadioButton"))
        assertFalse("SkinNativeControls must not call stock Switch(", Regex("""(?<![A-Za-z0-9_])Switch\s*\(""").containsMatchIn(src))
        assertFalse("SkinNativeControls must not call stock Checkbox(", Regex("""(?<![A-Za-z0-9_])Checkbox\s*\(""").containsMatchIn(src))
        assertFalse("SkinNativeControls must not call stock RadioButton(", Regex("""(?<![A-Za-z0-9_])RadioButton\s*\(""").containsMatchIn(src))
        assertFalse("SkinSlider must not guard custom chrome behind usesCustomChrome fallback", src.contains("usesCustomChrome"))
        // Palette contrast calculations choose alternate colors, not widget implementations.
        val controlBranches = src.replace(Regex("""\belse\s*->\s*ColorContrast\.(BLACK\b|ensureMinContrastAgainstAll\()"""), "")
        assertFalse("Skin controls must not fall back to other widgets", Regex("""\belse\s*->""").containsMatchIn(controlBranches))
        assertTrue("SkinNativeControls must consume LocalLinkpointLook", src.contains("LocalLinkpointLook"))
        assertTrue("SkinNativeControls must consume resolved.controlProfile", src.contains("resolved.controlProfile"))
    }

    @Test
    fun teleportHistoryDropdownGatesAnimationsOnReducedMotion() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/TeleportHistoryDropdown.kt")
        assertTrue(
            "TeleportHistoryDropdown must read rememberReducedMotionEnabled()",
            src.contains("rememberReducedMotionEnabled()"),
        )
        assertTrue(
            "TeleportHistoryDropdown must use snap() when reduced motion is enabled",
            src.contains("snap()"),
        )
        assertTrue(
            "TeleportHistoryDropdown must use EnterTransition.None when reduced motion is enabled",
            src.contains("EnterTransition.None"),
        )
        assertTrue(
            "TeleportHistoryDropdown must use ExitTransition.None when reduced motion is enabled",
            src.contains("ExitTransition.None"),
        )
    }

    @Test
    fun refactoredChromeAndScreensUseLocalLinkpointLookAndLookResolver() {
        val chrome = KotlinPackageSourceLookup.readPackageSource(
            moduleDir = "viewer-ui-components",
            packageName = "app.linkpoint.viewer.ui.components",
        )
        assertTrue("ThemedToolChrome must use LocalLinkpointLook", chrome.contains("LocalLinkpointLook"))
        assertTrue("ThemedToolChrome must delegate to LookResolver", chrome.contains("LookResolver."))

        val more = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/MoreHubTileGrid.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/MetroMoreTileGrid.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/MoreUtilityScreens.kt",
        ).joinToString("\n") { readAppSource(it) }
        assertTrue("MoreScreens must use LocalLinkpointLook", more.contains("LocalLinkpointLook"))

        val chatBar = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt")
        assertTrue("WorldChatBar must use LocalLinkpointLook", chatBar.contains("LocalLinkpointLook"))

        val settingsStyle = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/SettingsThemeStyle.kt")
        assertTrue("SettingsThemeStyle must delegate to LookResolver", settingsStyle.contains("LookResolver."))

        val cockpit = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AdaptiveSplitCockpit.kt")
        assertTrue("AdaptiveSplitCockpit must use LocalLinkpointLook", cockpit.contains("LocalLinkpointLook"))
        assertFalse("AdaptiveSplitCockpit must not switch on navChrome", cockpit.contains("when (pack.navChrome)"))

        val segBar = KotlinPackageSourceLookup.readPackageSource(
            moduleDir = "viewer-ui-components",
            packageName = "app.linkpoint.viewer.ui.components",
            symbolName = "ThemedSegmentedSubViewBar",
        )
        assertTrue("ThemedSegmentedSubViewBar must import LocalLinkpointLook", segBar.contains("import app.linkpoint.viewer.theme.LocalLinkpointLook"))
        assertTrue("ThemedSegmentedSubViewBar must import SegStyle", segBar.contains("import app.linkpoint.viewer.theme.SegStyle"))
        assertFalse("ThemedSegmentedSubViewBar must not switch on navChrome", segBar.contains("when (navChrome)"))

        val chat = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt")
        assertTrue("ChatScreen must gate thread strips on look.chips", chat.contains("look.chips"))

        val login = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/LoginScreen.kt") +
            "\n" + readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/LoginHeaderAndBanners.kt")
        assertTrue("LoginScreen must switch on look.loginHeaderStyle", login.contains("when (look.loginHeaderStyle)"))
        assertTrue("LoginScreen must expose login_header_swiss", login.contains("login_header_swiss"))
        assertTrue("LoginScreen must expose login_header_brutalist", login.contains("login_header_brutalist"))
        assertTrue("LoginScreen must expose login_header_skeuomorph", login.contains("login_header_skeuomorph"))
        assertTrue("LoginScreen must expose login_header_cyberpunk", login.contains("login_header_cyberpunk"))

        assertTrue("MoreScreens must consume look.avatarClipShape", more.contains("look.avatarClipShape"))
        assertTrue("MoreScreens must consume look.previewCardChrome", more.contains("look.previewCardChrome"))

        val picker = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AppearancePicker.kt")
        assertTrue("AppearancePicker must consume LocalLinkpointLook", picker.contains("LocalLinkpointLook"))
        assertTrue("AppearancePicker must consume previewCardChrome", picker.contains("previewCardChrome"))

        val controls = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinCheckboxControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinRadioControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSliderControl.kt",
        ).joinToString("\n") { readAppSource(it) }
        assertTrue("SkinNativeControls must consume resolved.controlTrackShape", controls.contains("resolved.controlTrackShape"))
        assertTrue("SkinNativeControls must consume resolved.controlThumbShape", controls.contains("resolved.controlThumbShape"))
        assertTrue("SkinNativeControls must consume resolved.checkboxShape", controls.contains("resolved.checkboxShape"))
        assertTrue("SkinNativeControls must consume resolved.radioShape", controls.contains("resolved.radioShape"))
        assertTrue("SkinNativeControls must consume resolved.sliderTrackStyle", controls.contains("resolved.sliderTrackStyle"))
    }

    @Test
    fun shellFilesContainZeroLegacyTabEntriesLoopsAndCanonicalShellsUseNavDestination() {
        val shellFiles = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/CanonicalPackShells.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/DesignPackShells.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyConsoleShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/StargateCommandShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ClassicWinampShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ClassicWin95Shell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ClassicFrutigerAeroShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ClassicPspXmbShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ClassicMacAquaShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/Root.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootMainEffects.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootMainActiveContent.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootMainShellHost.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootNavigationEffects.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootModalAndOverlayHosts.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootDestinationRouting.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootNavChromeShells.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootNavMetroAndRuleShells.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootNavEditorialAndDockShells.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/CompactDockShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootLcarsShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootOrbitalShell.kt",
        )
        val legacyOrStaticNavPattern =
            Regex("""\b(Tab\.entries|NavDestination\.(ALL_ITEMS|COMPACT_ITEMS|COMPACT_PIVOT_ITEMS))\b""")
        for (path in shellFiles) {
            val src = readAppSource(path)
            assertFalse(
                "$path must not iterate over legacy Tab.entries or hardcoded static NavDestination lists; read state.navLayout projections",
                legacyOrStaticNavPattern.containsMatchIn(src),
            )
            assertFalse(
                "$path must not reference removed LocalTabBadges; read state.badgeCount(dest)",
                src.contains("LocalTabBadges"),
            )
        }

        val canonical = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/CanonicalPackShells.kt")
        assertEquals(
            "CanonicalPackShells must iterate state.navLayout.wideItems across all 4 rails",
            4,
            Regex("""state\.navLayout\.wideItems\.forEach""").findAll(canonical).count(),
        )
        assertEquals(
            "All four compact bars must receive the current navigation items",
            4,
            Regex("""items\s*=\s*state\.navLayout\.compactItems\b""").findAll(canonical).count(),
        )
        assertEquals(
            "All 4 compact bottom bars must resolve active selection via state.navLayout.compactSelectionFor",
            4,
            Regex("""state\.navLayout\.compactSelectionFor\(state\.selectedDestination\)\s*==\s*dest""").findAll(canonical).count(),
        )
        assertEquals(
            "All 8 canonical shell nav loops must invoke state.onSelectDestination(dest)",
            8,
            Regex("""state\.onSelectDestination\(dest\)""").findAll(canonical).count(),
        )
        assertEquals(
            "All 8 canonical shell nav loops must tag items with nav_tab_\${dest.testTagKey}",
            8,
            Regex("""testTag\("nav_tab_\$\{dest\.testTagKey\}"\)""").findAll(canonical).count(),
        )
    }

    @Test
    fun all21LayoutPacksResolveExplicitControlAndChromeTokens() {
        val palette = Palettes.ALL.first()
        val resolvedByKey = LayoutPacks.ALL.associate { layout ->
            val scheme = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            layout.key to LookResolver.resolve(layout, scheme, extra)
        }
        assertEquals(21, resolvedByKey.size)

        // Swiss Grid: 0dp rectangular controls, hairline slider, Swiss login/preview chrome
        val swiss = resolvedByKey.getValue(LayoutPacks.SWISS.key)
        assertEquals(RectangleShape, swiss.controlTrackShape)
        assertEquals(RectangleShape, swiss.controlThumbShape)
        assertEquals(RectangleShape, swiss.checkboxShape)
        assertEquals(RectangleShape, swiss.radioShape)
        assertEquals(SliderTrackStyle.HAIRLINE, swiss.sliderTrackStyle)
        assertEquals(RectangleShape, swiss.avatarClipShape)
        assertEquals(LoginHeaderStyle.SWISS_GRID_RULE, swiss.loginHeaderStyle)
        assertEquals(PreviewCardChrome.SWISS_HAIRLINE, swiss.previewCardChrome)

        // Brutalist: 0dp sharp rectangular controls, sharp slider, square avatar, Brutalist chrome
        val brutalist = resolvedByKey.getValue(LayoutPacks.BRUTALIST.key)
        assertEquals(RectangleShape, brutalist.controlTrackShape)
        assertEquals(RectangleShape, brutalist.controlThumbShape)
        assertEquals(RectangleShape, brutalist.checkboxShape)
        assertEquals(RectangleShape, brutalist.radioShape)
        assertEquals(SliderTrackStyle.SHARP, brutalist.sliderTrackStyle)
        assertEquals(RectangleShape, brutalist.avatarClipShape)
        assertEquals(LoginHeaderStyle.BRUTALIST_BLOCK, brutalist.loginHeaderStyle)
        assertEquals(PreviewCardChrome.BRUTALIST_FRAME, brutalist.previewCardChrome)

        // Skeuomorph: tactile pill/circle controls, groove slider, rounded avatar, tactile chrome
        val skeuomorph = resolvedByKey.getValue(LayoutPacks.SKEUOMORPH.key)
        assertTrue(skeuomorph.controlTrackShape is RoundedCornerShape)
        assertEquals(CircleShape, skeuomorph.controlThumbShape)
        assertTrue(skeuomorph.checkboxShape is RoundedCornerShape)
        assertEquals(CircleShape, skeuomorph.radioShape)
        assertEquals(SliderTrackStyle.TACTILE_GROOVE, skeuomorph.sliderTrackStyle)
        assertTrue(skeuomorph.avatarClipShape is RoundedCornerShape)
        assertEquals(LoginHeaderStyle.SKEUOMORPH_BEZEL, skeuomorph.loginHeaderStyle)
        assertEquals(PreviewCardChrome.SKEUOMORPH_TACTILE, skeuomorph.previewCardChrome)

        // Cyberpunk: chamfered cut-corner controls & avatar, chamfered HUD slider & chrome
        val cyberpunk = resolvedByKey.getValue(LayoutPacks.CYBERPUNK.key)
        assertTrue(cyberpunk.controlTrackShape is CutCornerShape)
        assertTrue(cyberpunk.controlThumbShape is CutCornerShape)
        assertTrue(cyberpunk.checkboxShape is CutCornerShape)
        assertTrue(cyberpunk.radioShape is CutCornerShape)
        assertEquals(SliderTrackStyle.CHAMFERED, cyberpunk.sliderTrackStyle)
        assertTrue(cyberpunk.avatarClipShape is CutCornerShape)
        assertEquals(LoginHeaderStyle.CYBERPUNK_HUD, cyberpunk.loginHeaderStyle)
        assertEquals(PreviewCardChrome.CYBERPUNK_CHAMFER, cyberpunk.previewCardChrome)
        assertEquals(ShadowPolicy.ELEVATED, cyberpunk.shadowPolicy)
        assertTrue("Cyberpunk cardElevation must be > 0.dp under ShadowPolicy.ELEVATED", cyberpunk.cardElevation > 0.dp)
        assertEquals(2.dp, cyberpunk.cardElevation)

        // Win95 Classic: 0dp sharp square avatar clip shape matching retro beveled chrome
        val win95 = resolvedByKey.getValue(LayoutPacks.WIN95.key)
        assertEquals(RectangleShape, LookResolver.avatarClipShapeFor(LayoutPacks.WIN95))
        assertEquals(RectangleShape, win95.avatarClipShape)

        // Verify all 21 NavChrome packs resolve explicit controlProfile and non-NONE loginHeaderStyle
        for (layout in LayoutPacks.ALL) {
            val resolved = resolvedByKey.getValue(layout.key)
            assertEquals(
                "${layout.key} controlProfile must match LookResolver.controlProfileFor",
                LookResolver.controlProfileFor(layout),
                resolved.controlProfile,
            )
            assertEquals(
                "${layout.key} controlProfile.sliderTrackStyle must match resolved.sliderTrackStyle",
                resolved.sliderTrackStyle,
                resolved.controlProfile.sliderTrackStyle,
            )
            assertTrue(
                "${layout.key} must resolve an explicit non-NONE LoginHeaderStyle",
                resolved.loginHeaderStyle != LoginHeaderStyle.NONE,
            )
        }

        // Verify distinctive packs resolve non-generic PreviewCardChrome
        assertEquals(PreviewCardChrome.LCARS_CAP, resolvedByKey.getValue(LayoutPacks.LCARS.key).previewCardChrome)
        assertEquals(PreviewCardChrome.MAC_AQUA_PINSTRIPE, resolvedByKey.getValue(LayoutPacks.MAC_AQUA.key).previewCardChrome)
        assertEquals(PreviewCardChrome.CRT_TERMINAL, resolvedByKey.getValue(LayoutPacks.PIP_BOY.key).previewCardChrome)
        assertEquals(PreviewCardChrome.SWISS_HAIRLINE, resolvedByKey.getValue(LayoutPacks.TERMINAL.key).previewCardChrome)
        assertEquals(PreviewCardChrome.STARGATE_COMMAND, resolvedByKey.getValue(LayoutPacks.STARGATE.key).previewCardChrome)
        assertEquals(PreviewCardChrome.METRO_FLAT, resolvedByKey.getValue(LayoutPacks.METRO.key).previewCardChrome)
        assertEquals(PreviewCardChrome.ART_DECO_STEPPED, resolvedByKey.getValue(LayoutPacks.RULE_RAIL.key).previewCardChrome)
        assertEquals(PreviewCardChrome.PSP_XMB_FROSTED, resolvedByKey.getValue(LayoutPacks.PSP_XMB.key).previewCardChrome)
        val press = resolvedByKey.getValue(LayoutPacks.PRESS.key)
        assertEquals(RoundedCornerShape(2.dp), press.radioShape)
        assertEquals(PreviewCardChrome.SWISS_HAIRLINE, press.previewCardChrome)
        assertTrue(previewCardUsesEditorialInkRules(press.previewCardChrome, LayoutPacks.PRESS.navChrome))
        assertFalse(previewCardUsesEditorialInkRules(swiss.previewCardChrome, LayoutPacks.SWISS.navChrome))
        assertFalse(
            previewCardUsesEditorialInkRules(
                resolvedByKey.getValue(LayoutPacks.RULE_RAIL.key).previewCardChrome,
                LayoutPacks.RULE_RAIL.navChrome,
            ),
        )

        // Spot-check preserved existing packs & v3 surface treatments
        assertEquals(SliderTrackStyle.SEGMENTED_BLOCKS, resolvedByKey.getValue(LayoutPacks.PIP_BOY.key).sliderTrackStyle)
        assertEquals(SliderTrackStyle.SEGMENTED_PILLS, resolvedByKey.getValue(LayoutPacks.LCARS.key).sliderTrackStyle)
        assertEquals(LoginHeaderStyle.DOCK_PILL, resolvedByKey.getValue(LayoutPacks.POLISHED.key).loginHeaderStyle)
        assertEquals(LoginHeaderStyle.COMPACT_STRIP, resolvedByKey.getValue(LayoutPacks.COMPACT.key).loginHeaderStyle)
        assertEquals(LoginHeaderStyle.ART_DECO_RULE, resolvedByKey.getValue(LayoutPacks.RULE_RAIL.key).loginHeaderStyle)
        assertEquals(LoginHeaderStyle.METRO_PIVOT, resolvedByKey.getValue(LayoutPacks.METRO.key).loginHeaderStyle)
        assertEquals(PreviewCardChrome.LIQUID_GLASS, resolvedByKey.getValue(LayoutPacks.POLISHED.key).previewCardChrome)
        assertEquals(PreviewCardChrome.LIQUID_GLASS, resolvedByKey.getValue(LayoutPacks.LIQUID_GLASS.key).previewCardChrome)
        assertEquals(PreviewCardChrome.LIQUID_GLASS, resolvedByKey.getValue(LayoutPacks.ORBITAL.key).previewCardChrome)
        assertEquals(PreviewCardChrome.LIQUID_GLASS, LookResolver.previewCardChromeFor(LayoutPacks.ORBITAL))
        assertEquals(PreviewCardChrome.LIQUID_GLASS, LookResolver.previewCardChromeFor(LayoutPacks.POLISHED))
        assertEquals(SurfaceTreatment.BEVEL, resolvedByKey.getValue(LayoutPacks.SKEUOMORPH.key).surfaceTreatment)
        assertEquals(SurfaceTreatment.GLOSS, resolvedByKey.getValue(LayoutPacks.FRUTIGER_AERO.key).surfaceTreatment)
        assertEquals(SurfaceTreatment.FROSTED, resolvedByKey.getValue(LayoutPacks.LIQUID_GLASS.key).surfaceTreatment)
        assertEquals(SurfaceTreatment.FROSTED, resolvedByKey.getValue(LayoutPacks.ORBITAL.key).surfaceTreatment)
        assertEquals(SurfaceTreatment.FROSTED, resolvedByKey.getValue(LayoutPacks.POLISHED.key).surfaceTreatment)
    }

    @Test
    fun terminalAndPipBoyResolveDistinctControlShapesAndBorderWidths() {
        val palette = Palettes.ALL.first()
        val terminal = LayoutPacks.TERMINAL
        val pipBoy = LayoutPacks.PIP_BOY

        val resolvedTerminal = LookResolver.resolve(
            terminal,
            buildLinkpointColorScheme(palette, terminal),
            buildLinkpointExtraColors(palette, terminal),
        )
        val resolvedPipBoy = LookResolver.resolve(
            pipBoy,
            buildLinkpointColorScheme(palette, pipBoy),
            buildLinkpointExtraColors(palette, pipBoy),
        )

        // Terminal: canonical 1.dp borders, 4.dp track/checkbox/radio corners, 2.dp slider thumb
        // corners, 2.dp segmented slider block corners, and 9.dp look.gap list spacing.
        assertEquals(1.dp, resolvedTerminal.controlBorderWidth)
        assertEquals(RoundedCornerShape(4.dp), LookResolver.controlTrackShapeFor(terminal))
        assertEquals(RoundedCornerShape(4.dp), resolvedTerminal.controlTrackShape)
        assertEquals(RoundedCornerShape(4.dp), LookResolver.checkboxShapeFor(terminal))
        assertEquals(RoundedCornerShape(4.dp), resolvedTerminal.checkboxShape)
        assertEquals(RoundedCornerShape(4.dp), LookResolver.radioShapeFor(terminal))
        assertEquals(RoundedCornerShape(4.dp), resolvedTerminal.radioShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.controlThumbShapeFor(terminal))
        assertEquals(RoundedCornerShape(2.dp), resolvedTerminal.controlThumbShape)
        assertEquals(SliderTrackStyle.SEGMENTED_BLOCKS, resolvedTerminal.sliderTrackStyle)
        assertEquals(2.dp, resolveSegmentedBlockCornerRadius(resolvedTerminal))
        assertEquals(9.dp, LookResolver.densityTokensFor(terminal).listSpacing)
        assertEquals(9.dp, resolvedTerminal.listSpacing)
        assertEquals(
            "1dp wireframes, 4dp corners, monospace telemetry, command bar",
            terminal.subtitle,
        )

        // Pip-Boy: preserved 1.5.dp borders, 2.dp track/checkbox/radio corners, 1.dp slider thumb corners,
        // 0.dp sharp segmented slider blocks, and 10.dp list spacing.
        assertEquals(1.5.dp, resolvedPipBoy.controlBorderWidth)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.controlTrackShapeFor(pipBoy))
        assertEquals(RoundedCornerShape(2.dp), resolvedPipBoy.controlTrackShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.checkboxShapeFor(pipBoy))
        assertEquals(RoundedCornerShape(2.dp), resolvedPipBoy.checkboxShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.radioShapeFor(pipBoy))
        assertEquals(RoundedCornerShape(2.dp), resolvedPipBoy.radioShape)
        assertEquals(RoundedCornerShape(1.dp), LookResolver.controlThumbShapeFor(pipBoy))
        assertEquals(RoundedCornerShape(1.dp), resolvedPipBoy.controlThumbShape)
        assertEquals(SliderTrackStyle.SEGMENTED_BLOCKS, resolvedPipBoy.sliderTrackStyle)
        assertEquals(0.dp, resolveSegmentedBlockCornerRadius(resolvedPipBoy))
        assertEquals(10.dp, LookResolver.densityTokensFor(pipBoy).listSpacing)
        assertEquals(10.dp, resolvedPipBoy.listSpacing)
    }
}

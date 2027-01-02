package app.linkpoint.viewer.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Typography
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.ui.NotificationAlertSeverity
import app.linkpoint.viewer.ui.components.AeroControlSurfaceMode
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.ChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS
import app.linkpoint.viewer.ui.components.FrostedControlSurfaceMode
import app.linkpoint.viewer.ui.components.LiquidGlassShaderSources
import app.linkpoint.viewer.ui.components.SheetDragHandleStyle
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedIconButtonSurfaceKind
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.artDecoDiamondBorderColor
import app.linkpoint.viewer.ui.components.calibrateFrostedControlLook
import app.linkpoint.viewer.ui.components.chromeElevationFor
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveAeroControlSurfaceMode
import app.linkpoint.viewer.ui.components.resolveArtDecoCheckboxColors
import app.linkpoint.viewer.ui.components.resolveArtDecoRadioColors
import app.linkpoint.viewer.ui.components.resolveBrutalistControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveChamferedSliderInactiveStrokeColor
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.resolveEditorialControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveEditorialRadioBorderWidth
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurface
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurfaceMode
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveNestedFrostedActiveChipBorderColor
import app.linkpoint.viewer.ui.components.resolveNestedFrostedInsetEnvelope
import app.linkpoint.viewer.ui.components.resolveParcelAudioBarFrostedSurface
import app.linkpoint.viewer.ui.components.resolveRoundedSliderTrackHeight
import app.linkpoint.viewer.ui.components.resolveRoundedSliderTrackStrokeWidth
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockCornerRadius
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockStrokeWidth
import app.linkpoint.viewer.ui.components.resolveSheetShaderBottomCornerRadius
import app.linkpoint.viewer.ui.components.resolveSheetShaderCornerRadii
import app.linkpoint.viewer.ui.components.resolveSkinSliderAlpha
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import app.linkpoint.viewer.ui.components.resolveThemedBorderStroke
import app.linkpoint.viewer.ui.components.resolveThemedCardAccentBarColor
import app.linkpoint.viewer.ui.components.resolveThemedCardContentPadding
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedChipAccentLook
import app.linkpoint.viewer.ui.components.resolveThemedChipFrostedRimColor
import app.linkpoint.viewer.ui.components.resolveThemedClickableSurfaceColors
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedDropdownSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedIconButtonContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedIconButtonSurfaceSpec
import app.linkpoint.viewer.ui.components.resolveThemedLinearProgressStyle
import app.linkpoint.viewer.ui.components.resolveThemedOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.resolveThemedOutlinedButtonBorderPolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedTabColors
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import app.linkpoint.viewer.ui.components.resolveXmbCheckboxColors
import app.linkpoint.viewer.ui.components.resolveXmbControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveXmbRadioColors
import app.linkpoint.viewer.ui.components.resolveXmbSliderOrbColors
import app.linkpoint.viewer.ui.components.resolveXmbSwitchColors
import app.linkpoint.viewer.ui.components.sheetDragHandleShapeFor
import app.linkpoint.viewer.ui.components.sheetDragHandleStyleFor
import app.linkpoint.viewer.ui.components.sheetLeadingEdgeShapeFor
import app.linkpoint.viewer.ui.components.sheetTopShapeFor
import app.linkpoint.viewer.ui.components.shouldRouteExplicitCardBorderToRule
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import app.linkpoint.viewer.ui.lcarsWireframeElbowColors
import app.linkpoint.viewer.ui.loginHeaderDotShape
import app.linkpoint.viewer.ui.moreTileAppliesBackdropInsideSurfaceClip
import app.linkpoint.viewer.ui.previewCardAppliesBackdropInsideSurfaceClip
import app.linkpoint.viewer.ui.previewCardBorder
import app.linkpoint.viewer.ui.previewCardContainerColor
import app.linkpoint.viewer.ui.previewCardTopRuleWidth
import app.linkpoint.viewer.ui.previewCardUsesEditorialInkRules
import app.linkpoint.viewer.ui.previewCardUsesShaderBackdrop
import app.linkpoint.viewer.ui.resolveDesktopCameraHudShadowElevation
import app.linkpoint.viewer.ui.resolveImComposeResidentShapeTokens
import app.linkpoint.viewer.ui.resolveLcarsChromeColors
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import app.linkpoint.viewer.ui.resolveNotificationCardSurfaceStyle
import app.linkpoint.viewer.ui.resolveOrbitalCanopySubtitleColor
import app.linkpoint.viewer.ui.resolveRadarCardBorderStyle
import app.linkpoint.viewer.ui.resolveViewportHoverTooltipFrameStyle
import app.linkpoint.viewer.ui.shouldEmitFloaterHeaderDivider
import app.linkpoint.viewer.ui.wireframeOuterCornerRadius
import app.linkpoint.viewer.ui.worldDockedViewportHostShapeFor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Exhaustive JVM contract tests for Linkpoint's semantic look token architecture:
 * 1. All 17 [LayoutPack] entries declare non-null, valid [LayoutLook] tokens matching `layouts.js`.
 * 2. [LookResolver.resolve] enforces WCAG 2.2 AA contrast (>= 4.5:1 text, >= 3.0:1 chrome) across
 *    all 56 palettes × 17 layout packs (952 combinations).
 * 3. `SkinNativeControls.kt` renders skin-native indicators for all 17 packs with zero stock
 *    Material 3 fallbacks.
 * 4. Screen files under `app/src/main/kotlin/app/linkpoint/viewer/ui/` (excluding `components/`)
 *    contain zero raw Material 3 interactive control imports or call sites.
 * 5. Refactored chrome/screen files consume `LocalLinkpointLook` / `LookResolver`.
 */
class LookTokenAndControlContractTest {

    private fun resolveAppDir(): File {
        val direct = File("src/main/kotlin/app/linkpoint/viewer")
        if (direct.exists()) return File(".")
        val nested = File("app/src/main/kotlin/app/linkpoint/viewer")
        if (nested.exists()) return File("app")
        error("Could not locate app module from ${File(".").absolutePath}")
    }

    private fun resolveRepoRoot(): File = listOf(File("."), File(".."))
        .firstOrNull { File(it, "tools/ci/ui_token_exemption_manifest.json").isFile }
        ?: error("Could not locate repository root containing tools/ci/ui_token_exemption_manifest.json from ${File(".").absolutePath}")

    private fun resolveUiDirs(): List<File> {
        val repoRoot = resolveRepoRoot()
        val manifestFile = File(repoRoot, "tools/ci/ui_token_exemption_manifest.json")
        val rawJson = manifestFile.inputStream().use { it.readBytes().toString(Charsets.UTF_8) }
        val roots = Json.parseToJsonElement(rawJson)
            .jsonObject
            .getValue("ui_kotlin_source_roots")
            .jsonArray
            .map { it.jsonPrimitive.content }
        return roots.map { relRoot ->
            val dir = File(repoRoot, relRoot)
            check(dir.isDirectory) {
                "Could not locate UI Kotlin source root '$relRoot' declared in tools/ci/ui_token_exemption_manifest.json from ${repoRoot.absolutePath}"
            }
            dir
        }
    }

    private fun readAppSource(relPath: String): String {
        val file = File(resolveAppDir(), relPath)
        if (file.name == "WorldScreen.kt" || file.name == "AppearancePicker.kt" || file.name == "ChatScreen.kt") {
            return KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        }
        return KotlinPackageSourceLookup.readAppSource(relPath)
    }

    private fun loadSkinContractsRoot(): JsonObject {
        val file = File(resolveAppDir(), "src/main/design-tokens/skin-contracts.v1.json")
        assertTrue("Expected checked-in skin-contracts.v1.json at ${file.path}", file.isFile)
        return Json.parseToJsonElement(Files.readString(file.toPath(), Charsets.UTF_8)).jsonObject
    }

    private fun loadSkinContractsSurfaceTreatments(): Map<NavChrome, SurfaceTreatment> {
        val root = loadSkinContractsRoot()
        val navChromeArray = root.getValue("navChrome").jsonArray
        val result = linkedMapOf<NavChrome, SurfaceTreatment>()
        for (elem in navChromeArray) {
            val entry = elem.jsonObject
            val chrome = NavChrome.valueOf(entry.getValue("name").jsonPrimitive.content)
            val treatment = SurfaceTreatment.valueOf(entry.getValue("surfaceTreatment").jsonPrimitive.content)
            val previous = result.put(chrome, treatment)
            assertNull("Duplicate navChrome entry '$chrome' in skin-contracts.v1.json", previous)
        }
        return result
    }

    private fun loadCanonicalTokensRoot(): JsonObject {
        val file = File(resolveAppDir(), "src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected checked-in canonical-tokens.json at ${file.path}", file.isFile)
        return Json.parseToJsonElement(Files.readString(file.toPath(), Charsets.UTF_8)).jsonObject
    }

    private fun loadCanonicalShadowPolicies(): Map<String, ShadowPolicy> {
        val root = loadCanonicalTokensRoot()
        val schemaVersion = root.getValue("schemaVersion").jsonPrimitive.content.toIntOrNull()
        assertEquals(
            "canonical-tokens.json must use schemaVersion 7",
            7,
            schemaVersion,
        )
        val layouts = root.getValue("layouts").jsonArray
        val result = linkedMapOf<String, ShadowPolicy>()
        for (elem in layouts) {
            val entry = elem.jsonObject
            val key = entry.getValue("androidKey").jsonPrimitive.content
            val policy = ShadowPolicy.valueOf(entry.getValue("shadowPolicy").jsonPrimitive.content)
            result[key] = policy
        }
        return result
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
                assertMinContrast("$tag focusRingHaloColor vs focusRingColor", resolved.focusRingHaloColor, resolved.focusRingColor, 9.0)
                assertTwoColorFocusContrast("$tag focusRing pair vs panelSurface", resolved.focusRingColor, resolved.focusRingHaloColor, resolved.panelSurface, ColorContrast.WCAG_AA_CHROME)
                assertTwoColorFocusContrast("$tag focusRing pair vs headerBackground", resolved.focusRingColor, resolved.focusRingHaloColor, resolved.headerBackground, ColorContrast.WCAG_AA_CHROME)
                if (layout.navChrome == NavChrome.LCARS_SPLIT_FRAME) {
                    val lcars = resolveLcarsChromeColors(scheme, highContrast = false)
                    val lcarsRailSurfaces = listOf(
                        "primary" to lcars.inactivePrimaryBlocks[0].background,
                        "secondary" to lcars.inactivePrimaryBlocks[1].background,
                        "tertiary" to lcars.inactivePrimaryBlocks[2].background,
                        "activeSubViewBlock" to lcars.activeSubViewBlock.background,
                        "lowerSpineBg" to lcars.lowerSpineBackground,
                    )
                    for ((role, bg) in lcarsRailSurfaces) {
                        assertTwoColorFocusContrast("$tag focusRing pair vs LCARS $role", resolved.focusRingColor, resolved.focusRingHaloColor, bg, ColorContrast.WCAG_AA_CHROME)
                    }
                }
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
    fun focusRingPairClearsLcarsRailBlocksInStandardAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val lcarsPack = LayoutPacks.LCARS
        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "highContrast" else "standard"
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val lcarsSurfaceFloor = if (highContrast) 6.89 else chromeFloor
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} [$mode]"
                val scheme = buildLinkpointColorScheme(palette, lcarsPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcarsPack, scheme, highContrast = highContrast)
                val resolved = LookResolver.resolve(lcarsPack, scheme, extra, highContrast = highContrast)
                val lcars = resolveLcarsChromeColors(scheme, highContrast = highContrast)
                val cardBgRef = if (resolved.cardSurface == Color.Transparent) scheme.surface else resolved.cardSurface

                assertMinContrast("$tag focusRingColor vs cardSurface", resolved.focusRingColor, cardBgRef, chromeFloor)
                assertMinContrast("$tag focusRingHaloColor vs focusRingColor", resolved.focusRingHaloColor, resolved.focusRingColor, 9.0)

                val lcarsSurfaces = listOf(
                    "scheme.primary" to scheme.primary.copy(alpha = 1f),
                    "scheme.secondary" to scheme.secondary.copy(alpha = 1f),
                    "scheme.tertiary" to scheme.tertiary.copy(alpha = 1f),
                    "primary" to lcars.inactivePrimaryBlocks[0].background,
                    "secondary" to lcars.inactivePrimaryBlocks[1].background,
                    "tertiary" to lcars.inactivePrimaryBlocks[2].background,
                    "primaryContainer" to lcars.inactivePrimaryBlocks[3].background,
                    "activePrimaryBlock" to lcars.activePrimaryBlock.background,
                    "activeSubViewBlock" to lcars.activeSubViewBlock.background,
                    "inactiveSubViewBlock" to lcars.inactiveSubViewBlock.background,
                    "lowerSpineBg" to lcars.lowerSpineBackground,
                )
                for ((role, bg) in lcarsSurfaces) {
                    assertTwoColorFocusContrast(
                        "$tag focusRing pair vs LCARS $role",
                        resolved.focusRingColor,
                        resolved.focusRingHaloColor,
                        bg,
                        lcarsSurfaceFloor,
                    )
                }
            }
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

    private fun findRawInteractiveSurfaceViolations(relPath: String, source: String): List<String> {
        val codeOnly = stripCommentsAndStringBodies(source)
        val surfaceCallPattern = Regex("""(?<![A-Za-z0-9_.])Surface\s*\(""")
        val interactiveArgPattern = Regex("""\b(onClick|selected|checked|onCheckedChange)\s*=""")
        val violations = mutableListOf<String>()
        var searchIndex = 0
        while (searchIndex < codeOnly.length) {
            val match = surfaceCallPattern.find(codeOnly, searchIndex) ?: break
            val argsStart = match.range.last + 1
            val topLevelArgs = StringBuilder()
            var parenDepth = 1
            var braceDepth = 0
            var bracketDepth = 0
            var i = argsStart
            while (i < codeOnly.length && parenDepth > 0) {
                val c = codeOnly[i]
                when (c) {
                    '(' -> parenDepth++

                    ')' -> parenDepth--

                    '{' -> braceDepth++

                    '}' -> if (braceDepth > 0) braceDepth--

                    '[' -> bracketDepth++

                    ']' -> if (bracketDepth > 0) bracketDepth--

                    else -> if (parenDepth == 1 && braceDepth == 0 && bracketDepth == 0) {
                        topLevelArgs.append(c)
                    }
                }
                i++
            }
            val interactiveMatch = interactiveArgPattern.find(topLevelArgs)
            if (interactiveMatch != null) {
                val lineNumber = 1 + codeOnly.take(match.range.first).count { it == '\n' }
                violations += "$relPath:$lineNumber: raw interactive Surface(${interactiveMatch.groupValues[1]} = ...)"
            }
            searchIndex = argsStart
        }
        return violations
    }

    private fun stripCommentsAndStringBodies(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                c == '/' && next == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') {
                        i++
                    }
                }

                c == '/' && next == '*' -> {
                    var depth = 1
                    i += 2
                    while (i < n && depth > 0) {
                        val cur = source[i]
                        val nxt = if (i + 1 < n) source[i + 1] else '\u0000'
                        when {
                            cur == '/' && nxt == '*' -> {
                                depth++
                                i += 2
                            }

                            cur == '*' && nxt == '/' -> {
                                depth--
                                i += 2
                            }

                            else -> {
                                if (cur == '\n') out.append('\n')
                                i++
                            }
                        }
                    }
                }

                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("\"\"")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            i += 3
                            break
                        }
                        if (source[i] == '\n') out.append('\n')
                        i++
                    }
                }

                c == '"' -> {
                    out.append("\"\"")
                    i++
                    while (i < n) {
                        val cur = source[i]
                        if (cur == '\\' && i + 1 < n) {
                            i += 2
                        } else if (cur == '"') {
                            i++
                            break
                        } else {
                            if (cur == '\n') out.append('\n')
                            i++
                        }
                    }
                }

                c == '\'' -> {
                    out.append("''")
                    i++
                    while (i < n) {
                        val cur = source[i]
                        if (cur == '\\' && i + 1 < n) {
                            i += 2
                        } else if (cur == '\'') {
                            i++
                            break
                        } else {
                            i++
                        }
                    }
                }

                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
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

    @Test
    fun pressControlThumbShapeMatchesTwoDpMicroRadiusWhilePipBoyRemainsOneDp() {
        val palette = Palettes.ALL.first()
        val press = LayoutPacks.PRESS
        val pipBoy = LayoutPacks.PIP_BOY

        val resolvedPress = LookResolver.resolve(
            press,
            buildLinkpointColorScheme(palette, press),
            buildLinkpointExtraColors(palette, press),
        )
        val resolvedPipBoy = LookResolver.resolve(
            pipBoy,
            buildLinkpointColorScheme(palette, pipBoy),
            buildLinkpointExtraColors(palette, pipBoy),
        )

        assertEquals(RoundedCornerShape(2.dp), LookResolver.controlThumbShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.controlThumbShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.controlTrackShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.controlTrackShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.checkboxShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.checkboxShape)
        assertEquals(RoundedCornerShape(2.dp), LookResolver.radioShapeFor(press))
        assertEquals(RoundedCornerShape(2.dp), resolvedPress.radioShape)
        assertEquals(CircleShape, LookResolver.avatarClipShapeFor(press))

        assertEquals(RoundedCornerShape(1.dp), LookResolver.controlThumbShapeFor(pipBoy))
        assertEquals(RoundedCornerShape(1.dp), resolvedPipBoy.controlThumbShape)
    }

    @Test
    fun terminalAndPipBoySegmentedBlockStrokeScalesWithControlBorderWidth() {
        val palette = Palettes.ALL.first()
        val terminal = LayoutPacks.TERMINAL
        val pipBoy = LayoutPacks.PIP_BOY

        val resolvedTerminal = LookResolver.resolve(
            terminal,
            buildLinkpointColorScheme(palette, terminal, highContrast = false),
            buildLinkpointExtraColors(palette, terminal),
            highContrast = false,
        )
        val resolvedTerminalHighContrast = LookResolver.resolve(
            terminal,
            buildLinkpointColorScheme(palette, terminal, highContrast = true),
            buildLinkpointExtraColors(palette, terminal),
            highContrast = true,
        )
        val resolvedPipBoy = LookResolver.resolve(
            pipBoy,
            buildLinkpointColorScheme(palette, pipBoy, highContrast = false),
            buildLinkpointExtraColors(palette, pipBoy),
            highContrast = false,
        )
        val resolvedPipBoyHighContrast = LookResolver.resolve(
            pipBoy,
            buildLinkpointColorScheme(palette, pipBoy, highContrast = true),
            buildLinkpointExtraColors(palette, pipBoy),
            highContrast = true,
        )

        assertEquals(1.dp, resolveSegmentedBlockStrokeWidth(resolvedTerminal))
        assertEquals(resolvedTerminal.controlBorderWidth, resolveSegmentedBlockStrokeWidth(resolvedTerminal))
        assertEquals(2.dp, resolveSegmentedBlockStrokeWidth(resolvedTerminalHighContrast))
        assertEquals(
            resolvedTerminalHighContrast.controlBorderWidth,
            resolveSegmentedBlockStrokeWidth(resolvedTerminalHighContrast),
        )
        assertEquals(2.dp, resolveSegmentedBlockCornerRadius(resolvedTerminal))
        assertEquals(2.dp, resolveSegmentedBlockCornerRadius(resolvedTerminalHighContrast))

        assertEquals(1.5.dp, resolveSegmentedBlockStrokeWidth(resolvedPipBoy))
        assertEquals(resolvedPipBoy.controlBorderWidth, resolveSegmentedBlockStrokeWidth(resolvedPipBoy))
        assertEquals(2.dp, resolveSegmentedBlockStrokeWidth(resolvedPipBoyHighContrast))
        assertEquals(
            resolvedPipBoyHighContrast.controlBorderWidth,
            resolveSegmentedBlockStrokeWidth(resolvedPipBoyHighContrast),
        )
        assertEquals(0.dp, resolveSegmentedBlockCornerRadius(resolvedPipBoy))
        assertEquals(0.dp, resolveSegmentedBlockCornerRadius(resolvedPipBoyHighContrast))
    }

    @Test
    fun sharpZeroDpCanonicalPacksResolveStrictlyToRectangleShapeAndRuleQuietCardsAreTransparent() {
        val palette = Palettes.ALL.first()
        val sharpCanonicalPacks = listOf(
            LayoutPacks.SWISS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.BRUTALIST,
            LayoutPacks.METRO,
            LayoutPacks.WIN95,
        )
        for (pack in sharpCanonicalPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} buttonShape must be RectangleShape", RectangleShape, resolved.buttonShape)
            assertEquals("${pack.key} badgeShape must be RectangleShape", RectangleShape, resolved.badgeShape)
            assertEquals("${pack.key} inputShape must be RectangleShape", RectangleShape, resolved.inputShape)
            assertEquals("${pack.key} cardShape must be RectangleShape", RectangleShape, resolved.cardShape)
            assertEquals("${pack.key} panelShape must be RectangleShape", RectangleShape, resolved.panelShape)
            assertEquals("${pack.key} progressTrackShape must be RectangleShape", RectangleShape, resolved.progressTrackShape)
        }

        // RULE and QUIET cards must be transparent, sharp RectangleShape, with no 4-sided border and single hairline rule
        for (pack in LayoutPacks.ALL.filter { it.look.card == CardStyle.RULE || it.look.card == CardStyle.QUIET }) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} cardShapeFor must be RectangleShape", RectangleShape, LookResolver.cardShapeFor(pack))
            assertEquals("${pack.key} cardShape must be RectangleShape", RectangleShape, resolved.cardShape)
            assertEquals("${pack.key} tileShape must be RectangleShape", RectangleShape, resolved.tileShape)
            assertEquals("${pack.key} feedShape must be RectangleShape", RectangleShape, resolved.feedShape)
            assertEquals("${pack.key} cardSurface must be Transparent", Color.Transparent, resolved.cardSurface)
            assertNull("${pack.key} cardBorder must be null", resolved.cardBorder)
            if (pack.look.card == CardStyle.RULE) {
                assertEquals("${pack.key} must have 1.dp top rule", 1.dp, resolved.cardTopRuleWidth)
                assertEquals("${pack.key} must have 0.dp bottom rule", 0.dp, resolved.cardBottomRuleWidth)
            } else {
                assertEquals("${pack.key} must have 0.dp top rule", 0.dp, resolved.cardTopRuleWidth)
                assertEquals("${pack.key} must have 1.dp bottom rule", 1.dp, resolved.cardBottomRuleWidth)
            }
        }

        // Press keeps rounded buttons, badges, inputs, and floating tool panels while decoupling
        // panel chrome bodySpacing (6.dp compact floor) from its 0.dp quiet card stack gap
        val pressScheme = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressResolved = LookResolver.resolve(LayoutPacks.PRESS, pressScheme, pressExtra)
        assertTrue("press buttonShape must remain RoundedCornerShape", pressResolved.buttonShape is RoundedCornerShape)
        assertTrue("press badgeShape must remain RoundedCornerShape", pressResolved.badgeShape is RoundedCornerShape)
        assertTrue("press inputShape must remain RoundedCornerShape", pressResolved.inputShape is RoundedCornerShape)
        assertTrue("press panelShape must remain RoundedCornerShape", pressResolved.panelShape is RoundedCornerShape)
        val pressPanelStyle = panelChromeStyle(
            pack = LayoutPacks.PRESS,
            accentColor = pressScheme.primary,
            colorScheme = pressScheme,
            typography = Typography(),
            extra = pressExtra,
            resolvedLook = pressResolved,
        )
        assertEquals("press panelChromeStyle bodySpacing must use 6.dp floor", 6.dp, pressPanelStyle.bodySpacing)
        val polishedScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val polishedResolved = LookResolver.resolve(LayoutPacks.POLISHED, polishedScheme, polishedExtra)
        val polishedPanelStyle = panelChromeStyle(
            pack = LayoutPacks.POLISHED,
            accentColor = polishedScheme.primary,
            colorScheme = polishedScheme,
            typography = Typography(),
            extra = polishedExtra,
            resolvedLook = polishedResolved,
        )
        assertEquals("polished panelChromeStyle bodySpacing must preserve positive gap", 12.dp, polishedPanelStyle.bodySpacing)
        val brutalistScheme = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
        val brutalistResolved = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistScheme, brutalistExtra)
        val brutalistPanelStyle = panelChromeStyle(
            pack = LayoutPacks.BRUTALIST,
            accentColor = brutalistScheme.primary,
            colorScheme = brutalistScheme,
            typography = Typography(),
            extra = brutalistExtra,
            resolvedLook = brutalistResolved,
        )
        assertEquals("brutalist panelChromeStyle bodySpacing must preserve 4.dp gap", 4.dp, brutalistPanelStyle.bodySpacing)
        assertEquals("brutalist segmentedDividerAlpha must be opaque 1.0f", 1.0f, brutalistResolved.segmentedDividerAlpha, 0.0001f)
        assertEquals("press segmentedDividerAlpha must be opaque 1.0f", 1.0f, pressResolved.segmentedDividerAlpha, 0.0001f)
        for (pack in LayoutPacks.ALL.filter { it.look.seg == SegStyle.TEXT }) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} SegStyle.TEXT segmentedDividerAlpha must be opaque 1.0f",
                1.0f,
                resolved.segmentedDividerAlpha,
                0.0001f,
            )
            assertEquals(
                "${pack.key} SegStyle.TEXT segmentedDividerAlphaFor must be opaque 1.0f",
                1.0f,
                LookResolver.segmentedDividerAlphaFor(pack),
                0.0001f,
            )
        }
        assertEquals("polished non-TEXT segmentedDividerAlpha must remain 0.45f", 0.45f, polishedResolved.segmentedDividerAlpha, 0.0001f)

        // List spacing must unify with ResolvedDensityTokens.listSpacing, honor compact look.gap
        // (4.dp..6.dp), and preserve Swiss Grid's canonical 16dp / 24dp modular rhythm.
        assertEquals(4.dp, LookResolver.listSpacingFor(LayoutPacks.BRUTALIST))
        assertEquals(4.dp, LookResolver.listSpacingFor(LayoutPacks.CYBERPUNK))
        assertEquals(6.dp, LookResolver.listSpacingFor(LayoutPacks.PRESS))
        assertEquals(0.dp, LookResolver.cardStackSpacingFor(LayoutPacks.PRESS))
        assertEquals(0.dp, LookResolver.cardStackSpacingFor(LayoutPacks.RULE_RAIL))
        assertEquals(9.dp, LookResolver.listSpacingFor(LayoutPacks.TERMINAL))
        assertEquals(10.dp, LookResolver.listSpacingFor(LayoutPacks.PIP_BOY))
        assertEquals(14.dp, LookResolver.listSpacingFor(LayoutPacks.M3_EXPRESSIVE))
        assertEquals(14.dp, LookResolver.listSpacingFor(LayoutPacks.LIQUID_GLASS))
        assertEquals(11.dp, LookResolver.listSpacingFor(LayoutPacks.FRUTIGER_AERO))
        assertEquals(14.dp, LookResolver.listSpacingFor(LayoutPacks.POLISHED))
        assertEquals(16.dp, LookResolver.listSpacingFor(LayoutPacks.SWISS))

        val swissDensity = LookResolver.densityTokensFor(LayoutPacks.SWISS)
        assertEquals(16.dp, swissDensity.listSpacing)
        assertEquals(24.dp, swissDensity.sectionSpacing)
        assertEquals(16.dp, swissDensity.screenPadding)
        assertEquals(16.dp, swissDensity.cardPadding)
        assertEquals(16.dp, swissDensity.rowVerticalPadding)
        assertTrue("Swiss Grid minTouchTarget must stay >= 48.dp", swissDensity.minTouchTarget >= 48.dp)

        val m3Density = LookResolver.densityTokensFor(LayoutPacks.M3_EXPRESSIVE)
        assertEquals(14.dp, m3Density.listSpacing)
        assertEquals(20.dp, m3Density.sectionSpacing)
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} listSpacing must match densityTokens.listSpacing",
                resolved.densityTokens.listSpacing,
                resolved.listSpacing,
            )
            assertEquals(
                "${pack.key} listSpacingFor must match densityTokens.listSpacing",
                resolved.densityTokens.listSpacing,
                LookResolver.listSpacingFor(pack),
            )
            assertEquals(
                "${pack.key} cardStackSpacing must match LookResolver.cardStackSpacingFor",
                LookResolver.cardStackSpacingFor(pack),
                resolved.cardStackSpacing,
            )
            if (pack.look.gap > 0.dp) {
                assertEquals(
                    "${pack.key} positive-gap pack cardStackSpacing must equal listSpacing",
                    LookResolver.listSpacingFor(pack),
                    LookResolver.cardStackSpacingFor(pack),
                )
            }
        }
    }

    @Test
    fun pressCompactAndSectionCardStacksPreserveLegacySpacingForEveryOtherPack() {
        assertEquals(4.dp, LookResolver.densityTokensFor(DensityProfile.COMPACT).compactSpacing)
        assertEquals(12.dp, LookResolver.densityTokensFor(DensityProfile.COMPACT).sectionSpacing)
        assertEquals(6.dp, LookResolver.densityTokensFor(DensityProfile.STANDARD).compactSpacing)
        assertEquals(16.dp, LookResolver.densityTokensFor(DensityProfile.STANDARD).sectionSpacing)
        assertEquals(8.dp, LookResolver.densityTokensFor(DensityProfile.COMFORTABLE).compactSpacing)
        assertEquals(20.dp, LookResolver.densityTokensFor(DensityProfile.COMFORTABLE).sectionSpacing)
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            for (compactDensityEnabled in listOf(false, true)) {
                val resolved = LookResolver.resolve(pack, scheme, extra, compactDensityEnabled = compactDensityEnabled)
                val original = LookResolver.densityTokensFor(pack, compactDensityEnabled)
                val press = pack.key == LayoutPacks.PRESS.key
                assertEquals(
                    "${pack.key} compact card stack (compact override=$compactDensityEnabled)",
                    if (press) 0.dp else original.compactSpacing,
                    resolved.compactCardStackSpacing,
                )
                assertEquals(
                    "${pack.key} section card stack (compact override=$compactDensityEnabled)",
                    if (press) 0.dp else original.sectionSpacing,
                    resolved.sectionCardStackSpacing,
                )
            }
        }
    }

    @Test
    fun textTabSegmentedDividerMeetsWcagChromeContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val textPacks = LayoutPacks.ALL.filter { it.look.seg == SegStyle.TEXT }
        assertTrue(
            "All canonical SegStyle.TEXT packs must be covered",
            textPacks.containsAll(
                listOf(
                    LayoutPacks.PRESS,
                    LayoutPacks.BRUTALIST,
                    LayoutPacks.SWISS,
                    LayoutPacks.RULE_RAIL,
                    LayoutPacks.PSP_XMB,
                ),
            ),
        )
        for (palette in Palettes.ALL) {
            for (pack in textPacks) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, scheme, extra)
                assertEquals(
                    "$tag SegStyle.TEXT segmentedDividerAlpha must be opaque 1.0f",
                    1.0f,
                    resolved.segmentedDividerAlpha,
                    0.0001f,
                )
                val divider = resolved.headerDividerColor.copy(alpha = resolved.segmentedDividerAlpha)
                val onSurface = ColorContrast.compositeOver(divider, scheme.surface)
                assertMinContrast(
                    "$tag segmented divider vs surface",
                    onSurface,
                    scheme.surface,
                    ColorContrast.WCAG_AA_CHROME,
                )
                val onBackground = ColorContrast.compositeOver(divider, scheme.background)
                assertMinContrast(
                    "$tag segmented divider vs background",
                    onBackground,
                    scheme.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun sharedChromeAndPackNativeControlsFollowLookTokens() {
        val shellPrimitives = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellChromePrimitives.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellCyberpunkTelemetry.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellTabLabelsAndBadges.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellBookBottomDockChrome.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellNavigationRails.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellHeaderFrames.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ShellMetroCompactChrome.kt",
        ).joinToString("\n", transform = ::readAppSource)
        assertTrue("ShellTabBadgeImpl must read LocalLinkpointLook", shellPrimitives.contains("LocalLinkpointLook.current"))
        assertTrue("ShellTabBadgeImpl must use look.badgeShape", shellPrimitives.contains("shape = look.badgeShape"))
        assertFalse("ShellChromePrimitives must not hardcode CircleShape", shellPrimitives.contains("CircleShape"))

        val worldScreen = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt") +
            "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldQuickTouchControls.kt")
        assertTrue("WorldScreen must read LocalLinkpointLook", worldScreen.contains("LocalLinkpointLook.current"))
        assertTrue("WorldScreen must use look.buttonShape on HUD buttons", worldScreen.contains("shape = look.buttonShape"))
        assertTrue("WorldScreen must use ThemedDockedSheetSurface on docked tool host", worldScreen.contains("ThemedDockedSheetSurface("))

        val skinControls = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinCheckboxControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinRadioControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSliderControl.kt",
        ).joinToString("\n") { readAppSource(it) }
        for (prop in listOf("switchStyle", "checkboxStyle", "radioStyle", "sliderThumbStyle")) {
            assertTrue("SkinNativeControls must dispatch exhaustively on profile.$prop", skinControls.contains("when (profile.$prop)"))
        }

        val themedControls = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedControls.kt")
        val buttonBody = themedControls.substringAfter("fun ThemedButton(").substringBefore("fun ThemedIconButton(")
        assertTrue("ThemedButton must apply bevel3DFrame", buttonBody.contains("bevel3DFrame("))
        assertTrue("ThemedButton must check WIN95_CLASSIC", buttonBody.contains("NavChrome.WIN95_CLASSIC"))
        assertTrue("ThemedButton must check WINAMP_CLASSIC", buttonBody.contains("NavChrome.WINAMP_CLASSIC"))
    }

    @Test
    fun all21LayoutPacksResolveProgressTrackShapeConsistentWithPackGeometry() {
        val palette = Palettes.ALL.first()
        val sharpKeys = setOf(
            LayoutPacks.METRO.key,
            LayoutPacks.SWISS.key,
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.RULE_RAIL.key,
            LayoutPacks.WIN95.key,
            LayoutPacks.WINAMP.key,
        )
        val chamferKeys = setOf(
            LayoutPacks.CYBERPUNK.key,
            LayoutPacks.STARGATE.key,
        )
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(LookResolver.trackShapeFor(pack), resolved.progressTrackShape)
            when (pack.key) {
                in sharpKeys -> assertEquals(
                    "${pack.key} progressTrackShape must be RectangleShape",
                    RectangleShape,
                    resolved.progressTrackShape,
                )

                in chamferKeys -> assertTrue(
                    "${pack.key} progressTrackShape must be CutCornerShape",
                    resolved.progressTrackShape is CutCornerShape,
                )

                else -> assertTrue(
                    "${pack.key} progressTrackShape must be RoundedCornerShape",
                    resolved.progressTrackShape is RoundedCornerShape,
                )
            }
        }
    }

    @Test
    fun sharedTracksAndMigratedKitsUseLookTokensWithoutRawBorderedSurfaceCards() {
        val chrome = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedTrackChrome.kt")
        val linearTrackBody = chrome.substringAfter("fun ThemedLinearTrack(").substringBefore("fun ThemedStackedTrack(")
        val stackedTrackBody = chrome.substringAfter("fun ThemedStackedTrack(")
        assertTrue("ThemedLinearTrack must keep shape optional", linearTrackBody.contains("shape: Shape? = null"))
        assertTrue("ThemedLinearTrack must default to progressTrackShape", linearTrackBody.contains("look.progressTrackShape"))
        assertTrue("ThemedLinearTrack must use controlBorderWidth", linearTrackBody.contains("look.controlBorderWidth"))
        assertTrue("ThemedStackedTrack must keep shape optional", stackedTrackBody.contains("shape: Shape? = null"))
        assertTrue("ThemedStackedTrack must default to progressTrackShape", stackedTrackBody.contains("look.progressTrackShape"))
        assertTrue("ThemedStackedTrack must use controlBorderWidth", stackedTrackBody.contains("look.controlBorderWidth"))

        val trackOverridePattern = Regex("""Themed(?:Linear|Stacked)Track\s*\([^)]*shape\s*=\s*MaterialTheme\.shapes\.""", RegexOption.DOT_MATCHES_ALL)
        for (path in listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/CacheSettingsSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/crystal/TeleportModalSheet.kt",
        )) {
            val src = readAppSource(path)
            assertFalse(
                "$path must not override ThemedLinearTrack/ThemedStackedTrack with MaterialTheme.shapes.*",
                trackOverridePattern.containsMatchIn(src),
            )
        }

        val borderedSurfacePattern = Regex("""(?<![A-Za-z0-9_])Surface\s*\([^)]*border\s*=""", RegexOption.DOT_MATCHES_ALL)
        val rawSurfacePattern = Regex("""(?<![A-Za-z0-9_])Surface\s*\(""")
        val migratedFiles = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/StatePrimitives.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/LinkpointAsyncStateView.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/DestinationScreens.kt",
        )
        for (path in migratedFiles) {
            val src = readAppSource(path)
            assertTrue("$path must use ThemedCard", src.contains("ThemedCard("))
            assertTrue("$path must consume LocalLinkpointLook", src.contains("LocalLinkpointLook.current"))
            assertFalse(
                "$path must contain zero raw bordered Surface card calls",
                borderedSurfacePattern.containsMatchIn(src),
            )
        }
        assertFalse(
            "StatePrimitives.kt must contain zero raw Surface calls",
            rawSurfacePattern.containsMatchIn(readAppSource(migratedFiles[0])),
        )
        assertFalse(
            "LinkpointAsyncStateView.kt must contain zero raw Surface calls",
            rawSurfacePattern.containsMatchIn(readAppSource(migratedFiles[1])),
        )
        val destSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GridConsoleScreen.kt") +
            "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/GridConsoleSeverityToggleChip.kt")
        // The All counter and the three severity counters share
        // GridConsoleSeverityToggleChip, which applies look.badgeShape
        // once for all four call sites. One findAll distinguishes both
        // counts via capture groups: group 1 is the chip's single
        // badgeShape use, group 2 is every chip occurrence (four call
        // sites plus the composable definition).
        val severityCounts = Regex("""(shape\s*=\s*look\.badgeShape)|(GridConsoleSeverityToggleChip\()""")
            .findAll(destSrc)
            .fold(0 to 0) { (badgeShapes, chipOccurrences), match ->
                if (match.groupValues[1].isNotEmpty()) {
                    (badgeShapes + 1) to chipOccurrences
                } else {
                    badgeShapes to (chipOccurrences + 1)
                }
            }
        assertEquals(
            "Grid Console counter chips must use look.badgeShape once for All plus three severity counters",
            1 to 4,
            severityCounts.first to (severityCounts.second - 1),
        )
    }

    @Test
    fun chromeSurfaceDecorationCoversAll21PacksAndSurfaceTreatments() {
        for (pack in LayoutPacks.ALL) {
            val expected = when (LookResolver.surfaceTreatmentFor(pack)) {
                SurfaceTreatment.FROSTED -> ChromeSurfaceDecorationKind.FROSTED
                SurfaceTreatment.GLOSS -> ChromeSurfaceDecorationKind.GLOSS
                SurfaceTreatment.AQUA_PORCELAIN -> ChromeSurfaceDecorationKind.AQUA_PORCELAIN
                SurfaceTreatment.BEVEL -> ChromeSurfaceDecorationKind.BEVEL
                SurfaceTreatment.STANDARD -> ChromeSurfaceDecorationKind.STANDARD
            }
            assertEquals(
                "${pack.key} chrome surface decoration must match LookResolver.surfaceTreatmentFor",
                expected,
                resolveChromeSurfaceDecorationKind(pack),
            )
            if (expected == ChromeSurfaceDecorationKind.FROSTED) {
                assertEquals(
                    "${pack.key} frosted decoration must preserve frosted glass with custom tint override",
                    ChromeSurfaceDecorationKind.FROSTED,
                    resolveChromeSurfaceDecorationKind(pack, hasContainerColorOverride = true),
                )
                assertEquals(
                    "${pack.key} frosted decoration must fall back to STANDARD when glass is disabled",
                    ChromeSurfaceDecorationKind.STANDARD,
                    resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                )
            } else {
                assertEquals(
                    "${pack.key} ($expected) decoration must remain unchanged when glass is disabled",
                    expected,
                    resolveChromeSurfaceDecorationKind(pack, glassEnabled = false),
                )
            }
        }

        // Explicit verification of the reconciled packs plus PIP_BOY
        assertEquals(ChromeSurfaceDecorationKind.FROSTED, resolveChromeSurfaceDecorationKind(LayoutPacks.POLISHED))
        assertEquals(ChromeSurfaceDecorationKind.FROSTED, resolveChromeSurfaceDecorationKind(LayoutPacks.ORBITAL))
        assertEquals(ChromeSurfaceDecorationKind.FROSTED, resolveChromeSurfaceDecorationKind(LayoutPacks.PSP_XMB))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.POLISHED, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.ORBITAL, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.PSP_XMB, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.AQUA_PORCELAIN, resolveChromeSurfaceDecorationKind(LayoutPacks.MAC_AQUA))
        assertEquals(ChromeSurfaceDecorationKind.AQUA_PORCELAIN, resolveChromeSurfaceDecorationKind(LayoutPacks.MAC_AQUA, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.GLOSS, resolveChromeSurfaceDecorationKind(LayoutPacks.FRUTIGER_AERO))
        assertEquals(ChromeSurfaceDecorationKind.GLOSS, resolveChromeSurfaceDecorationKind(LayoutPacks.FRUTIGER_AERO, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.SKEUOMORPH))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.SKEUOMORPH, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.WINAMP))
        assertEquals(ChromeSurfaceDecorationKind.BEVEL, resolveChromeSurfaceDecorationKind(LayoutPacks.WINAMP, glassEnabled = false))
        assertEquals(ChromeSurfaceDecorationKind.STANDARD, resolveChromeSurfaceDecorationKind(LayoutPacks.PIP_BOY))
    }

    @Test
    fun liquidGlassResolvesDedicatedFrostedControlProfileWhileAquaPacksStayOnAquaGel() {
        val liquidGlass = LookResolver.controlProfileFor(LayoutPacks.LIQUID_GLASS)
        assertEquals(SwitchControlStyle.FROSTED_GLASS, liquidGlass.switchStyle)
        assertEquals(CheckboxControlStyle.FROSTED_GLASS, liquidGlass.checkboxStyle)
        assertEquals(RadioControlStyle.FROSTED_GLASS, liquidGlass.radioStyle)
        assertEquals(SliderThumbStyle.FROSTED_GLASS, liquidGlass.sliderThumbStyle)

        val macAqua = LookResolver.controlProfileFor(LayoutPacks.MAC_AQUA)
        assertEquals("mac_aqua switch must stay AQUA_GEL", SwitchControlStyle.AQUA_GEL, macAqua.switchStyle)
        assertEquals("mac_aqua checkbox must stay AQUA_GEL", CheckboxControlStyle.AQUA_GEL, macAqua.checkboxStyle)
        assertEquals("mac_aqua radio must stay AQUA_GEL", RadioControlStyle.AQUA_GEL, macAqua.radioStyle)
        assertEquals("mac_aqua slider thumb must stay AQUA_ORB", SliderThumbStyle.AQUA_ORB, macAqua.sliderThumbStyle)

        val frutigerAero = LookResolver.controlProfileFor(LayoutPacks.FRUTIGER_AERO)
        assertEquals("frutiger_aero switch must use AERO_GLOSS", SwitchControlStyle.AERO_GLOSS, frutigerAero.switchStyle)
        assertEquals("frutiger_aero checkbox must use AERO_GLOSS", CheckboxControlStyle.AERO_GLOSS, frutigerAero.checkboxStyle)
        assertEquals("frutiger_aero radio must use AERO_GLOSS", RadioControlStyle.AERO_GLOSS, frutigerAero.radioStyle)
        assertEquals("frutiger_aero slider thumb must stay AQUA_ORB", SliderThumbStyle.AQUA_ORB, frutigerAero.sliderThumbStyle)
    }

    @Test
    fun themedSurfacePolicySupportsOpaqueScrimOptOutUnderLiquidGlass() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.LIQUID_GLASS
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, cs, extra)

        val (style, scrimPolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = true,
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = cs.background,
            contentColor = cs.onBackground,
            useDefaultBorder = false,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            allowSurfaceTreatment = false,
        )
        assertEquals(RectangleShape, style.shape)
        assertFalse("Opaque scrim opt-out must disable shader backdrop", scrimPolicy.useShaderBackdrop)
        assertEquals("Opaque scrim opt-out must preserve full opacity background", cs.background, scrimPolicy.surfaceColor)
        assertEquals(1f, scrimPolicy.surfaceColor.alpha, 0.0001f)
        assertNull("Opaque scrim opt-out must not add default border", scrimPolicy.surfaceBorder)
    }

    @Test
    fun orbitalCanopySubtitleColorMeetsWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val expectedRegressions = setOf("metro_magenta", "bauhaus")
        var checkedRegressions = 0
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val subtitleColor = resolveOrbitalCanopySubtitleColor(scheme)
            assertMinContrast(
                "${palette.key} orbital canopy subtitle vs surfaceContainerHigh",
                subtitleColor,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )
            if (palette.key in expectedRegressions) {
                checkedRegressions++
            }
        }
        assertEquals(expectedRegressions.size, checkedRegressions)
    }

    @Test
    fun themedTabRowStyleResolvesLookTokensAndWcagContrastAcrossAllPalettesAndPacks() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)
                val tabRowStyle = resolveThemedTabRowStyle(resolved)
                val expectHiddenIndicator = resolved.usesRetroBevelChrome() ||
                    resolved.usesSkeuomorphTactileBevel() ||
                    resolved.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
                    resolved.surfaceTreatment == SurfaceTreatment.GLOSS
                if (expectHiddenIndicator) {
                    assertFalse(
                        "$tag tab showIndicator must be false for retro bevel, Skeuomorph tactile bevel, Aqua porcelain, and gloss packs",
                        tabRowStyle.showIndicator,
                    )
                } else {
                    assertTrue(
                        "$tag tab showIndicator must be true for non-retro/non-skeuomorph/non-aqua/non-gloss packs",
                        tabRowStyle.showIndicator,
                    )
                }

                when (layout.look.seg) {
                    SegStyle.PIVOT -> {
                        assertEquals("$tag pivot tab containerColor must be transparent", Color.Transparent, tabRowStyle.containerColor)
                        assertFalse("$tag pivot tab showDivider must be false", tabRowStyle.showDivider)
                        assertEquals("$tag pivot tab dividerColor must be transparent", Color.Transparent, tabRowStyle.dividerColor)
                        assertEquals("$tag pivot tab dividerThickness must be 0.dp", 0.dp, tabRowStyle.dividerThickness)
                        assertEquals("$tag pivot tab indicatorShape must be RectangleShape", RectangleShape, tabRowStyle.indicatorShape)
                        assertEquals("$tag pivot tab contentColor must use segActiveContent", resolved.segActiveContent, tabRowStyle.contentColor)
                        assertEquals("$tag pivot tab unselectedContentColor must use segInactiveContent", resolved.segInactiveContent, tabRowStyle.unselectedContentColor)
                        assertMinContrast("$tag pivot tab selected content", tabRowStyle.contentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag pivot tab unselected content", tabRowStyle.unselectedContentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                    }

                    SegStyle.TEXT -> {
                        assertEquals("$tag text tab containerColor must be transparent", Color.Transparent, tabRowStyle.containerColor)
                        assertTrue("$tag text tab showDivider must be true", tabRowStyle.showDivider)
                        assertEquals(
                            "$tag text tab dividerColor must use headerDividerColor at segmentedDividerAlpha",
                            resolved.headerDividerColor.copy(alpha = resolved.segmentedDividerAlpha),
                            tabRowStyle.dividerColor,
                        )
                        assertEquals("$tag text tab dividerColor must be opaque", 1.0f, tabRowStyle.dividerColor.alpha, 0.0001f)
                        assertEquals("$tag text tab dividerThickness must use controlBorderWidth", resolved.controlBorderWidth, tabRowStyle.dividerThickness)
                        assertEquals("$tag text tab indicatorShape must be RectangleShape", RectangleShape, tabRowStyle.indicatorShape)
                        assertEquals("$tag text tab contentColor must use segActiveContent", resolved.segActiveContent, tabRowStyle.contentColor)
                        assertEquals("$tag text tab unselectedContentColor must use segInactiveContent", resolved.segInactiveContent, tabRowStyle.unselectedContentColor)
                        assertMinContrast("$tag text tab selected content", tabRowStyle.contentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag text tab unselected content", tabRowStyle.unselectedContentColor, scheme.surface, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast(
                            "$tag text tab divider",
                            ColorContrast.compositeOver(tabRowStyle.dividerColor, scheme.surface),
                            scheme.surface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }

                    SegStyle.FILL -> {
                        assertTrue("$tag tab showDivider must be true", tabRowStyle.showDivider)
                        assertEquals("$tag tab containerColor must use sectionSurface", resolved.sectionSurface, tabRowStyle.containerColor)
                        assertEquals("$tag tab indicatorShape must use navIndicatorShape", resolved.navIndicatorShape, tabRowStyle.indicatorShape)
                        assertEquals("$tag tab dividerThickness must use controlBorderWidth", resolved.controlBorderWidth, tabRowStyle.dividerThickness)
                        assertMinContrast("$tag tab selected content", tabRowStyle.contentColor, tabRowStyle.containerColor, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag tab unselected content", tabRowStyle.unselectedContentColor, tabRowStyle.containerColor, ColorContrast.WCAG_AA_TEXT)
                        assertMinContrast("$tag tab divider", tabRowStyle.dividerColor, tabRowStyle.containerColor, ColorContrast.WCAG_AA_CHROME)
                    }
                }
            }
        }
    }

    @Test
    fun themedDividerStyleResolvesPackThicknessAndWcagContrastAcrossAllPalettesAndPacks() {
        val heavyBorderPacks = setOf(
            LayoutPacks.PIP_BOY.key,
            LayoutPacks.WIN95.key,
            LayoutPacks.WINAMP.key,
        )
        val borderlessPacks = setOf(
            LayoutPacks.LCARS.key,
            LayoutPacks.METRO.key,
            LayoutPacks.PSP_XMB.key,
        )

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)
                val cardBgRef = if (resolved.cardSurface == Color.Transparent) scheme.surface else resolved.cardSurface

                val single = resolveThemedDividerStyle(resolved, style = ThemedDividerStyle.SINGLE)
                assertEquals("$tag SINGLE thickness must match controlBorderWidth", resolved.controlBorderWidth, single.thickness)
                assertMinContrast("$tag SINGLE divider color", single.color, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                val expectEtchedBevel = layout.key == LayoutPacks.WIN95.key || layout.key == LayoutPacks.WINAMP.key
                assertEquals("$tag SINGLE isEtchedBevel must match retro bevel chrome", expectEtchedBevel, single.isEtchedBevel)

                when (layout.key) {
                    in heavyBorderPacks -> assertEquals("$tag heavy pack SINGLE thickness must be 1.5.dp", 1.5.dp, single.thickness)
                    in borderlessPacks -> assertEquals("$tag borderless pack SINGLE thickness must clamp to 1.dp", 1.dp, single.thickness)
                    else -> assertEquals("$tag standard pack SINGLE thickness must be 1.dp", 1.dp, single.thickness)
                }

                val editorial = resolveThemedDividerStyle(resolved, style = ThemedDividerStyle.DOUBLE_EDITORIAL)
                assertTrue("$tag DOUBLE_EDITORIAL primary thickness must be >= 1.5.dp", editorial.thickness >= 1.5.dp)
                val expectedEditorialSecondary = if (resolved.usesWireframeHudChrome) 1.dp else 0.5.dp
                assertEquals(
                    "$tag DOUBLE_EDITORIAL secondary thickness must match wireframe HUD contract",
                    expectedEditorialSecondary,
                    editorial.secondaryThickness,
                )
                assertEquals("$tag DOUBLE_EDITORIAL gap must be 2.dp", 2.dp, editorial.doubleRuleGap)
                assertFalse("$tag DOUBLE_EDITORIAL must not use etched bevel groove", editorial.isEtchedBevel)
                assertMinContrast("$tag DOUBLE_EDITORIAL primary color", editorial.color, cardBgRef, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("$tag DOUBLE_EDITORIAL secondary color", editorial.secondaryColor, cardBgRef, ColorContrast.WCAG_AA_CHROME)

                val subtle = resolveThemedDividerStyle(resolved, style = ThemedDividerStyle.SUBTLE)
                if (resolved.usesWireframeHudChrome) {
                    assertEquals("$tag wireframe HUD SUBTLE thickness must keep 1.dp floor", 1.dp, subtle.thickness)
                    assertEquals("$tag wireframe HUD SUBTLE secondaryThickness must keep 1.dp floor", 1.dp, subtle.secondaryThickness)
                } else {
                    val expectedSubtle = (resolved.controlBorderWidth * 0.5f).coerceAtLeast(0.5.dp)
                    assertEquals("$tag non-wireframe SUBTLE thickness must follow hairline formula", expectedSubtle, subtle.thickness)
                }
                assertTrue("$tag SUBTLE thickness must be >= 0.5.dp", subtle.thickness >= 0.5.dp)
                assertTrue("$tag SUBTLE thickness must be <= controlBorderWidth", subtle.thickness <= resolved.controlBorderWidth)
                assertFalse("$tag SUBTLE must not use etched bevel groove", subtle.isEtchedBevel)
                assertMinContrast("$tag SUBTLE divider color", subtle.color, cardBgRef, ColorContrast.WCAG_AA_CHROME)
            }
        }

        assertEquals(
            "Brutalist section titles must resolve SectionTitleDividerKind.SINGLE",
            SectionTitleDividerKind.SINGLE,
            LookResolver.sectionTitleChromeFor(NavChrome.BRUTALIST).dividerKind,
        )
    }

    @Test
    fun themedDividerStyleEnforcesWcagContrastOnTransparentAndUnspecifiedSurfaces() {
        val transparentCardPacks = listOf(
            LayoutPacks.PRESS,
            LayoutPacks.SWISS,
            LayoutPacks.RULE_RAIL,
        )

        for (palette in Palettes.ALL) {
            for (layout in transparentCardPacks) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, scheme, extra)
                assertEquals("$tag must resolve cardSurface to Color.Transparent", Color.Transparent, resolved.cardSurface)

                val opaqueBackdrop = resolved.cardContrastSurface.copy(alpha = 1f)
                // Synthesize a worst-case 1.0:1 low-contrast divider and content color matching the backdrop.
                val lowContrastLook = resolved.copy(
                    cardSurface = Color.Transparent,
                    headerDividerColor = opaqueBackdrop,
                    cardContentColor = opaqueBackdrop,
                )

                for (surfaceOverride in listOf(null, Color.Transparent, Color.Unspecified)) {
                    val surfaceLabel = surfaceOverride?.toString() ?: "default(cardSurface)"
                    val single = if (surfaceOverride == null) {
                        resolveThemedDividerStyle(lowContrastLook, style = ThemedDividerStyle.SINGLE)
                    } else {
                        resolveThemedDividerStyle(
                            lowContrastLook,
                            style = ThemedDividerStyle.SINGLE,
                            surfaceColor = surfaceOverride,
                        )
                    }
                    assertNotEquals(
                        "$tag [$surfaceLabel] SINGLE must adjust low-contrast divider color",
                        opaqueBackdrop,
                        single.color,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] SINGLE divider color",
                        single.color,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )

                    val editorial = if (surfaceOverride == null) {
                        resolveThemedDividerStyle(lowContrastLook, style = ThemedDividerStyle.DOUBLE_EDITORIAL)
                    } else {
                        resolveThemedDividerStyle(
                            lowContrastLook,
                            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                            surfaceColor = surfaceOverride,
                        )
                    }
                    assertNotEquals(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL primary must adjust low-contrast content color",
                        opaqueBackdrop,
                        editorial.color,
                    )
                    assertNotEquals(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL secondary must adjust low-contrast divider color",
                        opaqueBackdrop,
                        editorial.secondaryColor,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL primary color",
                        editorial.color,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] DOUBLE_EDITORIAL secondary color",
                        editorial.secondaryColor,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )

                    val subtle = if (surfaceOverride == null) {
                        resolveThemedDividerStyle(lowContrastLook, style = ThemedDividerStyle.SUBTLE)
                    } else {
                        resolveThemedDividerStyle(
                            lowContrastLook,
                            style = ThemedDividerStyle.SUBTLE,
                            surfaceColor = surfaceOverride,
                        )
                    }
                    assertNotEquals(
                        "$tag [$surfaceLabel] SUBTLE must adjust low-contrast divider color",
                        opaqueBackdrop,
                        subtle.color,
                    )
                    assertMinContrast(
                        "$tag [$surfaceLabel] SUBTLE divider color",
                        subtle.color,
                        opaqueBackdrop,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun themedDividerStylePreservesTranslucentSurfaceBlending() {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.PRESS
        val scheme = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        val resolved = LookResolver.resolve(layout, scheme, extra)

        val translucentSurface = Color(0xFF406080).copy(alpha = 0.5f)
        val expectedBlendedBg = ColorContrast.blend(
            resolved.panelSurface.copy(alpha = 1f),
            translucentSurface,
            translucentSurface.alpha,
        )
        val lowContrastLook = resolved.copy(
            headerDividerColor = expectedBlendedBg,
            cardContentColor = expectedBlendedBg,
        )

        val single = resolveThemedDividerStyle(
            lowContrastLook,
            style = ThemedDividerStyle.SINGLE,
            surfaceColor = translucentSurface,
        )
        val editorial = resolveThemedDividerStyle(
            lowContrastLook,
            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
            surfaceColor = translucentSurface,
        )
        val subtle = resolveThemedDividerStyle(
            lowContrastLook,
            style = ThemedDividerStyle.SUBTLE,
            surfaceColor = translucentSurface,
        )

        assertMinContrast("translucent SINGLE divider", single.color, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
        assertMinContrast("translucent DOUBLE_EDITORIAL primary", editorial.color, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
        assertMinContrast("translucent DOUBLE_EDITORIAL secondary", editorial.secondaryColor, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
        assertMinContrast("translucent SUBTLE divider", subtle.color, expectedBlendedBg, ColorContrast.WCAG_AA_CHROME)
    }

    @Test
    fun densityTokensAndCheckboxShapesScaleAndMatchAcrossAll21Packs() {
        val compact = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val comfortable = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        assertEquals(6.dp, compact.rowVerticalPadding)
        assertEquals(10.dp, standard.rowVerticalPadding)
        assertEquals(14.dp, comfortable.rowVerticalPadding)
        assertEquals(2.dp, compact.microSpacing)
        assertEquals(4.dp, standard.microSpacing)
        assertEquals(6.dp, comfortable.microSpacing)
        assertEquals(4.dp, compact.compactSpacing)
        assertEquals(6.dp, standard.compactSpacing)
        assertEquals(8.dp, comfortable.compactSpacing)
        assertEquals(4.dp, compact.itemSpacing)
        assertEquals(6.dp, standard.itemSpacing)
        assertEquals(8.dp, comfortable.itemSpacing)
        for (tier in listOf(compact, standard, comfortable)) {
            assertTrue(
                "${tier.densityProfile} spacing must be strictly ordered: micro < item < list < section",
                tier.microSpacing < tier.itemSpacing &&
                    tier.itemSpacing < tier.listSpacing &&
                    tier.listSpacing < tier.sectionSpacing,
            )
            assertEquals(tier.compactSpacing, tier.itemSpacing)
            assertEquals(tier.microSpacing, tier.microArrangement.spacing)
            assertEquals(tier.itemSpacing, tier.itemArrangement.spacing)
            assertEquals(tier.listSpacing, tier.listArrangement.spacing)
            assertEquals(tier.sectionSpacing, tier.sectionArrangement.spacing)
            assertEquals(tier.microSpacing, tier.microContentPadding.calculateTopPadding())
            assertEquals(tier.microSpacing, tier.microContentPadding.calculateBottomPadding())
            assertEquals(tier.compactSpacing, tier.compactContentPadding.calculateTopPadding())
            assertEquals(tier.compactSpacing, tier.compactContentPadding.calculateBottomPadding())
        }
        val swiss = LookResolver.densityTokensFor(LayoutPacks.SWISS)
        assertEquals(4.dp, swiss.microSpacing)
        assertEquals(8.dp, swiss.compactSpacing)
        assertEquals(8.dp, swiss.itemSpacing)
        assertEquals(16.dp, swiss.listSpacing)
        assertEquals(24.dp, swiss.sectionSpacing)
        assertEquals(4.dp, LookResolver.densityTokensFor(LayoutPacks.FRUTIGER_AERO).microSpacing)
        assertEquals(8.dp, LookResolver.densityTokensFor(LayoutPacks.FRUTIGER_AERO).compactSpacing)
        assertEquals(3.dp, LookResolver.densityTokensFor(LayoutPacks.TERMINAL).microSpacing)
        assertEquals(6.dp, LookResolver.densityTokensFor(LayoutPacks.TERMINAL).compactSpacing)
        assertEquals(6.dp, compact.textButtonHorizontalPadding)
        assertEquals(8.dp, standard.textButtonHorizontalPadding)
        assertEquals(10.dp, comfortable.textButtonHorizontalPadding)
        assertTrue(
            "Compact textButtonHorizontalPadding must be smaller than controlHorizontalPadding",
            compact.textButtonHorizontalPadding < compact.controlHorizontalPadding,
        )
        assertTrue(
            "Standard textButtonHorizontalPadding must be smaller than controlHorizontalPadding",
            standard.textButtonHorizontalPadding < standard.controlHorizontalPadding,
        )
        assertTrue(
            "Comfortable textButtonHorizontalPadding must be smaller than controlHorizontalPadding",
            comfortable.textButtonHorizontalPadding < comfortable.controlHorizontalPadding,
        )
        assertEquals(48.dp, compact.minTouchTarget)
        assertEquals(48.dp, standard.minTouchTarget)
        assertEquals(48.dp, comfortable.minTouchTarget)

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(LookResolver.densityTokensFor(pack), resolved.densityTokens)
            assertEquals(resolved.densityTokens.listSpacing, resolved.listSpacing)
            assertEquals(LookResolver.checkboxShapeFor(pack), resolved.checkboxShape)
            assertTrue("${pack.key} touch target floor must be >= 48.dp", resolved.densityTokens.minTouchTarget >= 48.dp)
        }
    }

    @Test
    fun themedBorderSpecResolvesPackTokensAndExplicitOverridesAcrossAll21Packs() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            val defaultCard = resolveThemedBorderSpec(resolved)
            val suppressByDefault = resolved.usesRetroBevelChrome() ||
                (pack.look.card == CardStyle.TONAL && !resolved.highContrast)
            val expectedDefaultWidth = if (suppressByDefault) 0.dp else resolved.controlBorderWidth
            assertEquals("${pack.key} default border width", expectedDefaultWidth, defaultCard.width)
            assertEquals("${pack.key} default border color", resolved.controlBorder, defaultCard.color)
            assertEquals("${pack.key} default card shape", resolved.cardShape, defaultCard.shape)
            if (resolved.usesRetroBevelChrome()) {
                val optInCard = resolveThemedBorderSpec(resolved, allowOnRetroBevel = true)
                assertEquals("${pack.key} allowOnRetroBevel border width", resolved.controlBorderWidth, optInCard.width)
            }
            if (pack.look.card == CardStyle.TONAL) {
                val optInCard = resolveThemedBorderSpec(resolved, allowOnTonal = true)
                assertEquals("${pack.key} allowOnTonal border width", resolved.controlBorderWidth, optInCard.width)

                val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack)
                val hcResolved = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
                val hcDefaultCard = resolveThemedBorderSpec(hcResolved)
                assertEquals("${pack.key} high-contrast border width", hcResolved.controlBorderWidth, hcDefaultCard.width)
            }

            assertEquals("${pack.key} tile shape", resolved.tileShape, resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.TILE).shape)
            assertEquals("${pack.key} badge shape", resolved.badgeShape, resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.BADGE).shape)
            assertEquals("${pack.key} panel shape", resolved.panelShape, resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.PANEL).shape)
            assertEquals(
                "${pack.key} viewport overlay shape",
                resolved.panelShape,
                resolveThemedBorderSpec(resolved, role = ThemedSurfaceRole.VIEWPORT_OVERLAY).shape,
            )

            val overrideColor = Color(0xFF11AAFF)
            val overridden = resolveThemedBorderSpec(
                look = resolved,
                color = overrideColor,
                width = 2.dp,
                shape = CircleShape,
            )
            val expectedOverrideWidth = if (suppressByDefault) 0.dp else 2.dp
            assertEquals(expectedOverrideWidth, overridden.width)
            assertEquals(overrideColor, overridden.color)
            assertEquals(CircleShape, overridden.shape)
            if (resolved.usesRetroBevelChrome()) {
                val optInOverridden = resolveThemedBorderSpec(
                    look = resolved,
                    color = overrideColor,
                    width = 2.dp,
                    shape = CircleShape,
                    allowOnRetroBevel = true,
                )
                assertEquals(2.dp, optInOverridden.width)
            }
            if (pack.look.card == CardStyle.TONAL) {
                val optInOverridden = resolveThemedBorderSpec(
                    look = resolved,
                    color = overrideColor,
                    width = 2.dp,
                    shape = CircleShape,
                    allowOnTonal = true,
                )
                assertEquals(2.dp, optInOverridden.width)
            }
        }
    }

    @Test
    fun themedBorderSpecAndStrokeEnforceControlBorderWidthFloorAcrossCyberpunkStargateAndAllPacks() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            val stdScheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, pack)
            val stdLook = LookResolver.resolve(pack, stdScheme, stdExtra, highContrast = false)
            assertEquals("${pack.key} standard controlBorderWidth", 1.dp, stdLook.controlBorderWidth)

            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
            assertEquals("${pack.key} high contrast controlBorderWidth", 2.dp, hcLook.controlBorderWidth)

            // Explicit positive widths below controlBorderWidth clamp up to 2.dp in High Contrast.
            assertEquals(1.dp, resolveThemedBorderSpec(stdLook, color = stdScheme.primary, width = 1.dp).width)
            assertEquals(1.5.dp, resolveThemedBorderSpec(stdLook, color = stdScheme.primary, width = 1.5.dp).width)
            assertEquals(2.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.dp).width)
            assertEquals(2.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.5.dp).width)

            // Explicit widths above controlBorderWidth remain verbatim.
            assertEquals(2.5.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 2.5.dp).width)
            assertEquals(3.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 3.dp).width)

            // 0.dp and Color.Transparent are never forced to 2.dp.
            assertEquals(0.dp, resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 0.dp).width)
            assertEquals(
                1.dp,
                resolveThemedBorderSpec(
                    look = hcLook,
                    color = Color.Transparent,
                    width = 1.dp,
                    enforceContrast = false,
                ).width,
            )

            // Micro-previews can opt out via enforceMinWidth = false.
            assertEquals(
                0.5.dp,
                resolveThemedBorderSpec(
                    look = stdLook,
                    color = stdScheme.outlineVariant,
                    width = 0.5.dp,
                    enforceMinWidth = false,
                ).width,
            )
            assertEquals(
                0.75.dp,
                resolveThemedBorderSpec(
                    look = hcLook,
                    color = hcScheme.outlineVariant,
                    width = 0.75.dp,
                    enforceMinWidth = false,
                ).width,
            )

            // BorderStroke overload enforces the same floor for solid and gradient strokes.
            assertEquals(
                2.dp,
                resolveThemedBorderStroke(hcLook, BorderStroke(1.dp, hcScheme.primary))?.width,
            )
            assertEquals(
                2.dp,
                resolveThemedBorderStroke(hcLook, BorderStroke(1.5.dp, hcScheme.primary))?.width,
            )
            assertEquals(
                2.5.dp,
                resolveThemedBorderStroke(hcLook, BorderStroke(2.5.dp, hcScheme.primary))?.width,
            )
            assertEquals(
                null,
                resolveThemedBorderStroke(hcLook, BorderStroke(0.dp, hcScheme.primary)),
            )
            assertEquals(
                1.dp,
                resolveThemedBorderStroke(
                    look = hcLook,
                    border = BorderStroke(1.dp, Color.Transparent),
                    enforceContrast = false,
                )?.width,
            )
            assertEquals(
                0.5.dp,
                resolveThemedBorderStroke(
                    look = hcLook,
                    border = BorderStroke(0.5.dp, hcScheme.primary),
                    enforceMinWidth = false,
                )?.width,
            )
            val gradientStroke = BorderStroke(1.dp, Brush.linearGradient(listOf(hcScheme.primary, hcScheme.secondary)))
            val resolvedGradient = resolveThemedBorderStroke(hcLook, gradientStroke)
            assertEquals(2.dp, resolvedGradient?.width)
            assertEquals(gradientStroke.brush, resolvedGradient?.brush)
        }

        // All 21 packs enforce the High Contrast floor while preserving retro bevel suppression.
        for (pack in LayoutPacks.ALL) {
            val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
            val spec = resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.dp)
            val stroke = resolveThemedBorderStroke(hcLook, BorderStroke(1.dp, hcScheme.primary))
            if (hcLook.usesRetroBevelChrome()) {
                assertEquals("${pack.key} retro bevel must still suppress spec width to 0.dp", 0.dp, spec.width)
                assertEquals("${pack.key} retro bevel must still suppress solid BorderStroke", null, stroke)
                assertEquals(
                    "${pack.key} retro bevel opt-in must clamp to controlBorderWidth",
                    hcLook.controlBorderWidth,
                    resolveThemedBorderSpec(hcLook, color = hcScheme.primary, width = 1.dp, allowOnRetroBevel = true).width,
                )
                assertEquals(
                    "${pack.key} retro bevel BorderStroke opt-in must clamp to controlBorderWidth",
                    hcLook.controlBorderWidth,
                    resolveThemedBorderStroke(
                        hcLook,
                        BorderStroke(1.dp, hcScheme.primary),
                        allowOnRetroBevel = true,
                    )?.width,
                )
            } else {
                assertTrue(
                    "${pack.key} HC spec width ${spec.width} must be >= ${hcLook.controlBorderWidth}",
                    spec.width >= hcLook.controlBorderWidth && spec.width >= 2.dp,
                )
                assertTrue(
                    "${pack.key} HC BorderStroke width ${stroke?.width} must be >= ${hcLook.controlBorderWidth}",
                    stroke != null && stroke.width >= hcLook.controlBorderWidth && stroke.width >= 2.dp,
                )
            }
        }
    }

    @Test
    fun emphasisBorderWidthEnforcesWireframeControlWidthAndPreservesNonWireframeWidthsAcrossAllPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            val expectsWireframe = LookResolver.usesWireframeHudChrome(pack)

            assertEquals(
                "${pack.key} ResolvedLook.usesWireframeHudChrome must match LookResolver.usesWireframeHudChrome",
                expectsWireframe,
                resolved.usesWireframeHudChrome,
            )
            if (expectsWireframe) {
                assertEquals("${pack.key} default emphasisBorderWidth", resolved.controlBorderWidth, resolved.emphasisBorderWidth())
                assertEquals("${pack.key} 1.5dp emphasisBorderWidth", resolved.controlBorderWidth, resolved.emphasisBorderWidth(1.5.dp))
                assertEquals("${pack.key} 2.5dp emphasisBorderWidth", resolved.controlBorderWidth, resolved.emphasisBorderWidth(2.5.dp))
                assertEquals("${pack.key} wireframe controlBorderWidth must be 1.dp", 1.dp, resolved.emphasisBorderWidth())
            } else {
                assertEquals("${pack.key} default emphasisBorderWidth", 2.dp, resolved.emphasisBorderWidth())
                assertEquals("${pack.key} 1.5dp emphasisBorderWidth", 1.5.dp, resolved.emphasisBorderWidth(1.5.dp))
                assertEquals("${pack.key} 2.5dp emphasisBorderWidth", 2.5.dp, resolved.emphasisBorderWidth(2.5.dp))
            }

            // Explicit width overrides on borderStroke and resolveThemedBorderSpec remain verbatim
            // and WCAG AA contrast enforcement stays active by default.
            val translucentBorder = resolved.borderStroke(
                color = scheme.primary.copy(alpha = 0.25f),
                width = resolved.emphasisBorderWidth(),
            )
            assertEquals(
                "${pack.key} borderStroke width must match emphasisBorderWidth",
                resolved.emphasisBorderWidth(),
                translucentBorder.width,
            )
            val resolvedColor = (translucentBorder.brush as androidx.compose.ui.graphics.SolidColor).value
            assertTrue(
                "${pack.key} translucent emphasis border must meet WCAG AA chrome contrast >= 3.0:1",
                ColorContrast.compositedContrastRatio(resolvedColor, resolved.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "${pack.key} explicit borderStroke width override must remain verbatim",
                3.dp,
                resolved.borderStroke(color = scheme.primary, width = 3.dp).width,
            )
        }

        // METRO (TOP_PIVOT) keeps 3.dp for hudChipActiveBorderWidth without leaking 3.dp into emphasisBorderWidth.
        val metroPack = LayoutPacks.METRO
        val metroLook = LookResolver.resolve(
            metroPack,
            buildLinkpointColorScheme(palette, metroPack),
            buildLinkpointExtraColors(palette, metroPack),
        )
        assertEquals(3.dp, metroLook.hudChipActiveBorderWidth)
        assertEquals(2.dp, metroLook.emphasisBorderWidth())
        assertEquals(1.5.dp, metroLook.emphasisBorderWidth(1.5.dp))
        assertEquals(2.5.dp, metroLook.emphasisBorderWidth(2.5.dp))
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

    private fun findHardcodedEmphasisBorderWidthViolations(
        relPath: String,
        source: String,
    ): List<String> {
        val codeOnly = stripCommentsAndStringBodies(source)
        val borderCallPattern = Regex("""(?<![A-Za-z0-9_])(themedBorder|borderStroke)\s*\(""")
        val dpLiteralPattern = Regex("""\b(\d+(?:\.\d+)?)\.dp\b""")
        val violations = mutableListOf<String>()
        var searchIndex = 0
        while (searchIndex < codeOnly.length) {
            val match = borderCallPattern.find(codeOnly, searchIndex) ?: break
            val callName = match.groupValues[1]
            val argsStart = match.range.last + 1
            var parenDepth = 1
            var i = argsStart
            while (i < codeOnly.length && parenDepth > 0) {
                when (codeOnly[i]) {
                    '(' -> parenDepth++
                    ')' -> parenDepth--
                }
                i++
            }
            val argsText = codeOnly.substring(argsStart, (i - 1).coerceAtLeast(argsStart))
            val withoutEmphasisHelper = stripFunctionCallSubtrees(argsText, "emphasisBorderWidth")
            val emphasisLiteral = dpLiteralPattern.findAll(withoutEmphasisHelper)
                .firstOrNull { dpMatch -> (dpMatch.groupValues[1].toDoubleOrNull() ?: 0.0) > 1.0 }
            if (emphasisLiteral != null) {
                val lineNumber = 1 + codeOnly.take(match.range.first).count { it == '\n' }
                violations += "$relPath:$lineNumber: hardcoded emphasis border width " +
                    "'${emphasisLiteral.value}' passed directly to $callName(...)"
            }
            searchIndex = argsStart
        }
        return violations
    }

    private fun stripFunctionCallSubtrees(
        text: String,
        functionName: String,
    ): String {
        val callPattern = Regex("""(?<![A-Za-z0-9_])$functionName\s*\(""")
        val out = StringBuilder(text.length)
        var cursor = 0
        while (cursor < text.length) {
            val match = callPattern.find(text, cursor)
            if (match == null) {
                out.append(text, cursor, text.length)
                break
            }
            out.append(text, cursor, match.range.first)
            var depth = 1
            var i = match.range.last + 1
            while (i < text.length && depth > 0) {
                when (text[i]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                i++
            }
            cursor = i
        }
        return out.toString()
    }

    @Test
    fun themedClickableSurfaceDimsContainerContentAndBorderWhenDisabled() {
        val enabledBorder = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF336699))
        val enabledColors = resolveThemedClickableSurfaceColors(
            enabled = true,
            color = Color(0xFF222222),
            contentColor = Color(0xFFEEEEEE),
            border = enabledBorder,
        )
        assertEquals(Color(0xFF222222), enabledColors.containerColor)
        assertEquals(Color(0xFFEEEEEE), enabledColors.contentColor)
        assertEquals(enabledBorder, enabledColors.border)

        val disabledColors = resolveThemedClickableSurfaceColors(
            enabled = false,
            color = Color(0xFF222222),
            contentColor = Color(0xFFEEEEEE),
            border = enabledBorder,
        )
        assertTrue(
            "Disabled container alpha should be dimmed below enabled alpha",
            disabledColors.containerColor.alpha < enabledColors.containerColor.alpha,
        )
        assertTrue(
            "Disabled content alpha should be dimmed below enabled alpha",
            disabledColors.contentColor.alpha < enabledColors.contentColor.alpha,
        )
        val disabledBorderColor = (disabledColors.border?.brush as? androidx.compose.ui.graphics.SolidColor)?.value
        assertNotNull("Disabled border should remain a SolidColor stroke", disabledBorderColor)
        assertTrue(
            "Disabled border alpha should be dimmed below enabled alpha",
            (disabledBorderColor?.alpha ?: 1f) < 1f,
        )

        val transparentDisabled = resolveThemedClickableSurfaceColors(
            enabled = false,
            color = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            border = null,
        )
        assertEquals(Color.Transparent, transparentDisabled.containerColor)
        assertNull(transparentDisabled.border)
    }

    @Test
    fun liveDesignPreviewCardUsesTransparentFillForAllShaderBackedChrome() {
        val opaqueSurface = Color(0xFF223344)
        val shaderBacked = setOf(
            PreviewCardChrome.LIQUID_GLASS,
            PreviewCardChrome.FRUTIGER_AERO_GLOSS,
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.PSP_XMB_FROSTED,
        )
        for (chrome in PreviewCardChrome.entries) {
            val resolvedColor = previewCardContainerColor(chrome, opaqueSurface)
            assertEquals(
                "$chrome previewCardUsesShaderBackdrop mismatch",
                chrome in shaderBacked,
                previewCardUsesShaderBackdrop(chrome),
            )
            if (chrome in shaderBacked) {
                assertEquals(
                    "$chrome must resolve Color.Transparent so shader backdrop is visible",
                    Color.Transparent,
                    resolvedColor,
                )
            } else {
                assertEquals(
                    "$chrome must preserve cardSurface",
                    opaqueSurface,
                    resolvedColor,
                )
            }
        }

        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.LIQUID_GLASS, LayoutPacks.FRUTIGER_AERO, LayoutPacks.MAC_AQUA, LayoutPacks.PSP_XMB)) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} LiveDesignPreviewCard must use Color.Transparent when glass is enabled",
                Color.Transparent,
                previewCardContainerColor(look.previewCardChrome, look.cardSurface, glassEnabled = true),
            )
            if (look.previewCardChrome == PreviewCardChrome.LIQUID_GLASS) {
                assertFalse(
                    "${pack.key} preview must disable shader backdrop when glass is disabled",
                    previewCardUsesShaderBackdrop(look.previewCardChrome, glassEnabled = false),
                )
                assertEquals(
                    "${pack.key} LiveDesignPreviewCard must fall back to opaque cardSurface when glassEnabled = false",
                    look.cardSurface.copy(alpha = 1f),
                    previewCardContainerColor(look.previewCardChrome, look.cardSurface, glassEnabled = false),
                )
            }
        }
    }

    @Test
    fun softCardStyleMatchesFrostedSurfaceTokensAndOneDpBorderFloorAcrossAllPalettes() {
        val softPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.SOFT }
        assertTrue("Expected canonical CardStyle.SOFT packs", softPacks.isNotEmpty())

        for (palette in Palettes.ALL) {
            val frostedScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val frostedExtra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val frostedLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, frostedScheme, frostedExtra)

            for (pack in softPacks) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val softLook = LookResolver.resolve(pack, scheme, extra)

                assertEquals("$tag cardSurface must match surfaceContainerLow", scheme.surfaceContainerLow, softLook.cardSurface)
                assertEquals("$tag tileSurface must match surfaceContainerLow", scheme.surfaceContainerLow, softLook.tileSurface)
                assertEquals(
                    "$tag panelSurface must match surfaceContainerLow@HUD_OVERLAY_SURFACE_ALPHA",
                    scheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA),
                    softLook.panelSurface,
                )
                assertEquals("$tag cardSurface must match FROSTED", frostedLook.cardSurface, softLook.cardSurface)
                assertEquals("$tag tileSurface must match FROSTED", frostedLook.tileSurface, softLook.tileSurface)
                assertEquals("$tag panelSurface must match FROSTED", frostedLook.panelSurface, softLook.panelSurface)
                val expectedSoftElevation = if (pack.navChrome == NavChrome.ORBITAL_HUD) 8.dp else 4.dp
                assertEquals("$tag cardElevation must be $expectedSoftElevation", expectedSoftElevation, softLook.cardElevation)
                assertEquals("$tag FROSTED cardElevation must remain 6.dp", 6.dp, frostedLook.cardElevation)
                assertEquals("$tag CardStyle.SOFT cardAccentBarWidth must be 3.dp", 3.dp, softLook.cardAccentBarWidth)
                assertNotNull("$tag CardStyle.SOFT must enforce >= 1.dp cardBorder floor", softLook.cardBorder)
                assertNotNull("$tag CardStyle.SOFT must enforce >= 1.dp panelBorder floor", softLook.panelBorder)
                assertTrue(
                    "$tag CardStyle.SOFT cardBorder width must be >= 1.dp",
                    softLook.cardBorder!!.width >= 1.dp,
                )
            }
        }
    }

    @Test
    fun cardStyleSoftMatchesFrostedSurfaceTokensAndBorderFloorAcrossAllSoftPacks() {
        val softPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.MAC_AQUA,
        )
        for (palette in listOf(Palettes.ALL.first(), Palettes.requireByKey("paper"), Palettes.requireByKey("cyber_ice"))) {
            val frostedScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val frostedExtra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val frostedLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, frostedScheme, frostedExtra)

            for (pack in softPacks) {
                assertEquals("${pack.key} must use CardStyle.SOFT", CardStyle.SOFT, pack.look.card)
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val softLook = LookResolver.resolve(pack, scheme, extra)
                val tag = "${palette.key} × ${pack.key}"

                assertEquals("$tag cardSurface must match CardStyle.FROSTED (surfaceContainerLow)", scheme.surfaceContainerLow, softLook.cardSurface)
                assertEquals("$tag tileSurface must match CardStyle.FROSTED (surfaceContainerLow)", scheme.surfaceContainerLow, softLook.tileSurface)
                assertEquals("$tag panelSurface must match CardStyle.FROSTED (surfaceContainerLow @ HUD_OVERLAY_SURFACE_ALPHA)", scheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA), softLook.panelSurface)
                assertEquals("$tag cardSurface must equal FROSTED", frostedLook.cardSurface, softLook.cardSurface)
                assertEquals("$tag tileSurface must equal FROSTED", frostedLook.tileSurface, softLook.tileSurface)
                assertEquals("$tag panelSurface must equal FROSTED", frostedLook.panelSurface, softLook.panelSurface)
                val cardBorder = requireNotNull(softLook.cardBorder) { "$tag cardBorder must be non-null with 1.dp floor" }
                val panelBorder = requireNotNull(softLook.panelBorder) { "$tag panelBorder must be non-null with 1.dp floor" }
                val frostedCardBorder = requireNotNull(frostedLook.cardBorder) { "$tag frosted cardBorder must be non-null" }
                val frostedPanelBorder = requireNotNull(frostedLook.panelBorder) { "$tag frosted panelBorder must be non-null" }
                assertTrue("$tag cardBorder.width must enforce >= 1.dp floor", cardBorder.width >= 1.dp)
                assertTrue("$tag panelBorder.width must enforce >= 1.dp floor", panelBorder.width >= 1.dp)
                assertEquals("$tag cardBorder.width must equal FROSTED", frostedCardBorder.width, cardBorder.width)
                assertEquals("$tag panelBorder.width must equal FROSTED", frostedPanelBorder.width, panelBorder.width)
                val expectedSoftElevation = if (pack.navChrome == NavChrome.ORBITAL_HUD) 8.dp else 4.dp
                assertEquals("$tag cardElevation must be $expectedSoftElevation", expectedSoftElevation, softLook.cardElevation)
                assertEquals("$tag FROSTED cardElevation must remain 6.dp", 6.dp, frostedLook.cardElevation)
                assertEquals("$tag cardAccentBarWidth must be 3.dp", 3.dp, softLook.cardAccentBarWidth)
            }
        }
    }

    @Test
    fun themedCardSurfacePolicyZerosShadowPreservesCallerBorderAndEnforcesFrostedRimContrast() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val callerBorder = BorderStroke(2.dp, scheme.primary)

                val defaultPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    shadowElevation = 6.dp,
                )
                val explicitBorderPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    border = callerBorder,
                    shadowElevation = 6.dp,
                )

                val expectsShader = look.cardSurface != Color.Transparent &&
                    (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.GLOSS)

                assertEquals("$tag useShaderBackdrop", expectsShader, defaultPolicy.useShaderBackdrop)

                if (expectsShader) {
                    assertEquals("$tag shader card surfaceColor must be transparent", Color.Transparent, defaultPolicy.surfaceColor)
                    assertEquals("$tag shader card must zero shadowElevation", 0.dp, defaultPolicy.shadowElevation)
                    assertEquals("$tag shader card must zero tonalElevation", 0.dp, defaultPolicy.tonalElevation)
                    assertNull("$tag shader card with no caller border must not double-draw default border", defaultPolicy.surfaceBorder)
                    assertEquals("$tag default frostedRimBorderWidth must be 1.dp", 1.dp, defaultPolicy.frostedRimBorderWidth)
                    if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                        assertNull("$tag frosted card must route solid caller border into rim instead of Surface", explicitBorderPolicy.surfaceBorder)
                        assertEquals("$tag frosted card must route caller border color to rim", scheme.primary, explicitBorderPolicy.frostedRimBorderColor)
                        assertEquals("$tag frosted card must route caller border width to rim", 2.dp, explicitBorderPolicy.frostedRimBorderWidth)
                        assertNull("$tag frosted card must leave glossRimBorderColor null", explicitBorderPolicy.glossRimBorderColor)
                    } else {
                        assertNull("$tag gloss card must route solid caller border into rim instead of Surface", explicitBorderPolicy.surfaceBorder)
                        assertEquals("$tag gloss card must route caller border color to gloss rim", scheme.primary, explicitBorderPolicy.glossRimBorderColor)
                        assertNull("$tag gloss card with no caller border must leave glossRimBorderColor null", defaultPolicy.glossRimBorderColor)
                    }
                    assertEquals("$tag shader card with caller border must still zero shadowElevation", 0.dp, explicitBorderPolicy.shadowElevation)
                } else {
                    val expectedShadow = if (look.overlayShadowPolicy == ShadowPolicy.NONE || look.cardSurface == Color.Transparent) 0.dp else 6.dp
                    assertEquals("$tag non-shader card shadowElevation", expectedShadow, defaultPolicy.shadowElevation)
                    if (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                        assertNull("$tag ${pack.look.card} card suppresses 4-sided solid caller border", explicitBorderPolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag non-shader card preserves caller border", callerBorder, explicitBorderPolicy.surfaceBorder)
                    }
                }

                // Frosted rim border color passed to liquidGlassSurface must meet WCAG 2.2 AA chrome contrast (>= 3.0:1)
                val contrastRef = if (look.cardSurface == Color.Transparent) scheme.surface else look.cardSurface.copy(alpha = 1f)
                assertMinContrast(
                    "$tag ThemedCard frostedRimBorderColor vs cardSurface",
                    defaultPolicy.frostedRimBorderColor,
                    contrastRef,
                    ColorContrast.WCAG_AA_CHROME,
                )
                if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                    val isLightBackdrop = ColorContrast.relativeLuminance(contrastRef) >= 0.35
                    val highlight = ColorContrast.defaultLiquidGlassHighlight(scheme.onSurface, isLightBackdrop)
                    val cardTint = ColorContrast.resolveLiquidGlassTint(
                        baseTint = contrastRef,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = highlight,
                        isLight = isLightBackdrop,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    )
                    ColorContrast.liquidGlassCompositeEnvelope(
                        tint = cardTint,
                        highlight = highlight,
                        isLight = isLightBackdrop,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    ).forEachIndexed { idx, bg ->
                        assertMinContrast(
                            "$tag ThemedCard frostedRimBorderColor vs translucent env[$idx]",
                            defaultPolicy.frostedRimBorderColor,
                            bg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }

                // LocalGlassEffectsEnabled = false fallback must never leave a missing background
                val fallbackPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    border = callerBorder,
                    shadowElevation = 4.dp,
                )
                assertFalse("$tag glassEnabled=false must disable useShaderBackdrop", fallbackPolicy.useShaderBackdrop)
                if (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                    assertNull("$tag ${pack.look.card} glassEnabled=false suppresses 4-sided solid caller border", fallbackPolicy.surfaceBorder)
                } else {
                    assertEquals("$tag glassEnabled=false must restore caller border on Surface", callerBorder, fallbackPolicy.surfaceBorder)
                }
                if (look.surfaceTreatment == SurfaceTreatment.FROSTED && look.cardSurface != Color.Transparent) {
                    assertEquals("$tag frosted fallback must be opaque", 1f, fallbackPolicy.surfaceColor.alpha, 0.001f)
                }
            }
        }
    }

    @Test
    fun sharedSurfaceBackdropPolicyUnifiesThemedSurfaceAndDropdownMenusAcrossAllPalettesAndPacks() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val callerBorder = BorderStroke(2.dp, scheme.primary)
                val isShaderTreatment = look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                    look.surfaceTreatment == SurfaceTreatment.GLOSS

                // 1. ThemedSurface across roles
                for (role in ThemedSurfaceRole.entries) {
                    val (style, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = role,
                        shadowElevation = 6.dp,
                    )
                    val (_, explicitSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = role,
                        border = callerBorder,
                        shadowElevation = 6.dp,
                    )
                    val expectsShader = style.containerColor != Color.Transparent &&
                        style.containerColor.alpha >= 0.7f &&
                        isShaderTreatment
                    val stargateTacticalFrameOwnsBorder =
                        role == ThemedSurfaceRole.VIEWPORT_OVERLAY &&
                            look.toolPanelChrome.frameOwnsOuterBorder &&
                            look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME
                    if (role == ThemedSurfaceRole.VIEWPORT_OVERLAY) {
                        assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) default containerColor", look.viewportOverlaySurface, style.containerColor)
                        assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) default border", look.viewportOverlayBorder, style.border)
                        if (!expectsShader) {
                            if (stargateTacticalFrameOwnsBorder) {
                                assertNull("$tag ThemedSurface(VIEWPORT_OVERLAY) Stargate tactical frame suppresses flat surfaceBorder", surfacePolicy.surfaceBorder)
                                val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                                    look = look,
                                    colorScheme = scheme,
                                    glassEnabled = true,
                                    role = role,
                                    shadowElevation = 6.dp,
                                    allowTacticalFrame = false,
                                )
                                assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) allowTacticalFrame=false restores default surfaceBorder", look.viewportOverlayBorder, optOutPolicy.surfaceBorder)
                            } else {
                                assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) non-shader default surfaceBorder", look.viewportOverlayBorder, surfacePolicy.surfaceBorder)
                            }
                        }
                    }
                    assertEquals("$tag ThemedSurface($role) useShaderBackdrop", expectsShader, surfacePolicy.useShaderBackdrop)
                    if (expectsShader) {
                        assertEquals("$tag ThemedSurface($role) surfaceColor must be transparent", Color.Transparent, surfacePolicy.surfaceColor)
                        assertEquals("$tag ThemedSurface($role) tonalElevation must be 0.dp", 0.dp, surfacePolicy.tonalElevation)
                        assertEquals("$tag ThemedSurface($role) shadowElevation must be 0.dp", 0.dp, surfacePolicy.shadowElevation)
                        assertNull("$tag ThemedSurface($role) must omit default border on shader", surfacePolicy.surfaceBorder)
                        if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                            assertNull("$tag ThemedSurface($role) frosted must route solid caller border into rim", explicitSurfacePolicy.surfaceBorder)
                            assertEquals("$tag ThemedSurface($role) frosted must route caller border color to rim", scheme.primary, explicitSurfacePolicy.frostedRimBorderColor)
                            assertEquals("$tag ThemedSurface($role) frosted must route caller border width to rim", 2.dp, explicitSurfacePolicy.frostedRimBorderWidth)
                            assertNull("$tag ThemedSurface($role) frosted must leave glossRimBorderColor null", explicitSurfacePolicy.glossRimBorderColor)
                        } else {
                            assertNull("$tag ThemedSurface($role) gloss must route solid caller border into rim", explicitSurfacePolicy.surfaceBorder)
                            assertEquals("$tag ThemedSurface($role) gloss must route caller border color to gloss rim", scheme.primary, explicitSurfacePolicy.glossRimBorderColor)
                            assertNull("$tag ThemedSurface($role) gloss without caller border must leave glossRimBorderColor null", surfacePolicy.glossRimBorderColor)
                        }
                        assertEquals("$tag ThemedSurface($role) caller border must still zero shadow", 0.dp, explicitSurfacePolicy.shadowElevation)
                    } else {
                        val expectedShadow = if (look.overlayShadowPolicy == ShadowPolicy.NONE || style.containerColor == Color.Transparent) 0.dp else 6.dp
                        assertEquals("$tag ThemedSurface($role) non-shader shadow obeys ShadowPolicy", expectedShadow, surfacePolicy.shadowElevation)
                        val suppressesSolidSurfaceBorder = ((role == ThemedSurfaceRole.CARD || role == ThemedSurfaceRole.TILE) && (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET)) ||
                            (role != ThemedSurfaceRole.VIEWPORT_OVERLAY && pack.look.card == CardStyle.TONAL && !look.highContrast) ||
                            LookResolver.isSharpBevel(look) ||
                            stargateTacticalFrameOwnsBorder
                        if (suppressesSolidSurfaceBorder) {
                            assertNull("$tag ${pack.look.card} ThemedSurface($role) suppresses 4-sided solid caller border", explicitSurfacePolicy.surfaceBorder)
                        } else {
                            assertEquals("$tag ThemedSurface($role) non-shader preserves caller border", callerBorder, explicitSurfacePolicy.surfaceBorder)
                        }
                    }
                    val surfaceContrastRef = if (style.containerColor == Color.Transparent) {
                        scheme.surface
                    } else {
                        style.containerColor.copy(alpha = 1f)
                    }
                    assertMinContrast(
                        "$tag ThemedSurface($role) frostedRimBorderColor",
                        surfacePolicy.frostedRimBorderColor,
                        surfaceContrastRef,
                        ColorContrast.WCAG_AA_CHROME,
                    )

                    val (_, fallbackSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = false,
                        role = role,
                        border = callerBorder,
                        shadowElevation = 4.dp,
                    )
                    assertFalse("$tag ThemedSurface($role) glassEnabled=false disables shader", fallbackSurfacePolicy.useShaderBackdrop)
                    val suppressesSolidFallbackBorder = ((role == ThemedSurfaceRole.CARD || role == ThemedSurfaceRole.TILE) && (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET)) ||
                        (role != ThemedSurfaceRole.VIEWPORT_OVERLAY && pack.look.card == CardStyle.TONAL && !look.highContrast) ||
                        LookResolver.isSharpBevel(look) ||
                        stargateTacticalFrameOwnsBorder
                    if (suppressesSolidFallbackBorder) {
                        assertNull("$tag ${pack.look.card} ThemedSurface($role) glassEnabled=false suppresses 4-sided solid caller border", fallbackSurfacePolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag ThemedSurface($role) glassEnabled=false restores caller border", callerBorder, fallbackSurfacePolicy.surfaceBorder)
                    }
                    if (look.surfaceTreatment == SurfaceTreatment.FROSTED &&
                        style.containerColor != Color.Transparent &&
                        style.containerColor.alpha >= 0.7f
                    ) {
                        assertEquals("$tag ThemedSurface($role) frosted fallback must be opaque", 1f, fallbackSurfacePolicy.surfaceColor.alpha, 0.001f)
                    }
                }

                // Low-alpha tinted ThemedSurface must not activate shader backdrop; Brutalist composites
                // translucent containers onto opaque surface, while other chrome profiles preserve tint alpha.
                val tintedColor = scheme.primary.copy(alpha = 0.12f)
                val (tintedStyle, tintedPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    containerColor = tintedColor,
                )
                assertFalse("$tag low-alpha ThemedSurface must not activate shader backdrop", tintedPolicy.useShaderBackdrop)
                if (look.chromeProfile == ChromeProfile.BRUTALIST) {
                    val expectedBackdrop = if (
                        look.cardSurface != Color.Transparent &&
                        look.cardSurface != Color.Unspecified &&
                        look.cardSurface.alpha > 0f
                    ) {
                        look.cardSurface.copy(alpha = 1f)
                    } else {
                        scheme.surface.copy(alpha = 1f)
                    }
                    val expectedBrutalist = ColorContrast.compositeOver(tintedColor, expectedBackdrop).copy(alpha = 1f)
                    assertEquals("$tag brutalist low-alpha ThemedSurface must composite onto opaque surface", expectedBrutalist, tintedStyle.containerColor)
                    assertEquals("$tag brutalist low-alpha ThemedSurface backdrop must match opaque container", expectedBrutalist, tintedPolicy.surfaceColor)
                } else {
                    assertEquals("$tag low-alpha ThemedSurface must preserve tint alpha", tintedColor, tintedPolicy.surfaceColor)
                }

                // 2. ThemedDropdownMenu & ThemedExposedDropdownMenu
                val (dropdownStyle, dropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    tonalElevation = 3.dp,
                    shadowElevation = 8.dp,
                )
                val (_, explicitDropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    border = callerBorder,
                    useDefaultBorder = false,
                    tonalElevation = 3.dp,
                    shadowElevation = 8.dp,
                )
                val expectsDropdownShader = dropdownStyle.containerColor != Color.Transparent && isShaderTreatment
                assertEquals("$tag Dropdown useShaderBackdrop", expectsDropdownShader, dropdownPolicy.useShaderBackdrop)
                if (expectsDropdownShader) {
                    assertEquals("$tag Dropdown shader surfaceColor must be transparent", Color.Transparent, dropdownPolicy.surfaceColor)
                    assertEquals("$tag Dropdown shader tonalElevation must be 0.dp", 0.dp, dropdownPolicy.tonalElevation)
                    assertEquals("$tag Dropdown shader shadowElevation must be 0.dp", 0.dp, dropdownPolicy.shadowElevation)
                    assertNull("$tag Dropdown shader must omit default M3 border", dropdownPolicy.surfaceBorder)
                    if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                        assertNull("$tag Dropdown frosted must route solid caller border into rim", explicitDropdownPolicy.surfaceBorder)
                        assertEquals("$tag Dropdown frosted must route caller border color to rim", scheme.primary, explicitDropdownPolicy.frostedRimBorderColor)
                        assertEquals("$tag Dropdown frosted must route caller border width to rim", 2.dp, explicitDropdownPolicy.frostedRimBorderWidth)
                        assertNull("$tag Dropdown frosted must leave glossRimBorderColor null", explicitDropdownPolicy.glossRimBorderColor)
                    } else {
                        assertNull("$tag Dropdown gloss must route solid caller border into rim", explicitDropdownPolicy.surfaceBorder)
                        assertEquals("$tag Dropdown gloss must route caller border color to gloss rim", scheme.primary, explicitDropdownPolicy.glossRimBorderColor)
                        assertNull("$tag Dropdown gloss without caller border must leave glossRimBorderColor null", dropdownPolicy.glossRimBorderColor)
                    }
                    assertEquals("$tag Dropdown shader with caller border must zero shadow", 0.dp, explicitDropdownPolicy.shadowElevation)
                } else {
                    assertEquals("$tag Dropdown non-shader preserves shadow", 8.dp, dropdownPolicy.shadowElevation)
                    if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
                        assertEquals("$tag Dropdown AQUA_PORCELAIN style containerColor must be opaque", 1f, dropdownStyle.containerColor.alpha, 0.001f)
                        assertEquals("$tag Dropdown AQUA_PORCELAIN glassEnabled=true must be opaque", 1f, dropdownPolicy.surfaceColor.alpha, 0.001f)
                    }
                    if (LookResolver.isSharpBevel(look)) {
                        assertNull("$tag Dropdown sharp-bevel omits flat default border", dropdownPolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag Dropdown non-shader preserves default border", dropdownStyle.border, dropdownPolicy.surfaceBorder)
                    }
                    assertEquals("$tag Dropdown non-shader preserves caller border", callerBorder, explicitDropdownPolicy.surfaceBorder)
                }
                val dropdownContrastRef = if (dropdownStyle.containerColor == Color.Transparent) {
                    scheme.surface
                } else {
                    dropdownStyle.containerColor.copy(alpha = 1f)
                }
                assertMinContrast(
                    "$tag Dropdown frostedRimBorderColor",
                    dropdownPolicy.frostedRimBorderColor,
                    dropdownContrastRef,
                    ColorContrast.WCAG_AA_CHROME,
                )

                val (_, fallbackDropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    shadowElevation = 8.dp,
                )
                assertFalse("$tag Dropdown glassEnabled=false disables shader", fallbackDropdownPolicy.useShaderBackdrop)
                if (
                    (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) &&
                    dropdownStyle.containerColor != Color.Transparent
                ) {
                    assertEquals("$tag Dropdown fallback must be opaque", 1f, fallbackDropdownPolicy.surfaceColor.alpha, 0.001f)
                }
            }
        }

        // Edge case: non-SolidColor caller brush on frosted ThemedSurface falls back cleanly without crashing
        val glassPalette = Palettes.ALL.first()
        val glassScheme = buildLinkpointColorScheme(glassPalette, LayoutPacks.LIQUID_GLASS)
        val glassExtra = buildLinkpointExtraColors(glassPalette, LayoutPacks.LIQUID_GLASS)
        val glassLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, glassScheme, glassExtra)
        val gradientBorder = BorderStroke(2.dp, Brush.horizontalGradient(listOf(glassScheme.primary, glassScheme.secondary)))
        val (_, gradientPolicy) = resolveThemedSurfacePolicy(
            look = glassLook,
            colorScheme = glassScheme,
            glassEnabled = true,
            border = gradientBorder,
        )
        assertTrue("Gradient caller border keeps frosted shader backdrop active", gradientPolicy.useShaderBackdrop)
        assertEquals("Non-SolidColor caller border falls back to Surface border without crashing", gradientBorder, gradientPolicy.surfaceBorder)
        assertEquals("Non-SolidColor caller border keeps default 1.dp frosted rim width", 1.dp, gradientPolicy.frostedRimBorderWidth)

        // Edge case: ThemedButton(OUTLINED) single-rim routing and glassEnabled=false / disabled fallbacks
        val glassStateTokens = ThemedControlStateTokens.resolve(glassLook, glassScheme)
        val frostedOutlinedDefault = resolveThemedOutlinedButtonBorderPolicy(
            enabled = true,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = true,
        )
        assertTrue("Frosted enabled outlined button must route border to rim", frostedOutlinedDefault.useFrostedRimBorder)
        assertNull("Frosted enabled outlined button must pass null border to OutlinedButton", frostedOutlinedDefault.buttonBorder)
        assertEquals(glassLook.outlinedButtonBorder, frostedOutlinedDefault.frostedRimBorderColor)
        assertEquals(glassLook.controlBorderWidth, frostedOutlinedDefault.frostedRimBorderWidth)

        val customOutline = BorderStroke(2.dp, glassScheme.error)
        val frostedOutlinedCustom = resolveThemedOutlinedButtonBorderPolicy(
            enabled = true,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = true,
            callerBorder = customOutline,
        )
        assertTrue("Frosted enabled outlined button with caller border routes to rim", frostedOutlinedCustom.useFrostedRimBorder)
        assertNull("Frosted enabled outlined button with caller border omits OutlinedButton border", frostedOutlinedCustom.buttonBorder)
        assertEquals(glassScheme.error, frostedOutlinedCustom.frostedRimBorderColor)
        assertEquals(2.dp, frostedOutlinedCustom.frostedRimBorderWidth)

        val frostedOutlinedNoGlass = resolveThemedOutlinedButtonBorderPolicy(
            enabled = true,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = false,
            callerBorder = customOutline,
        )
        assertFalse("glassEnabled=false must not route outlined button border to rim", frostedOutlinedNoGlass.useFrostedRimBorder)
        assertEquals("glassEnabled=false must preserve OutlinedButton border", customOutline, frostedOutlinedNoGlass.buttonBorder)

        val frostedOutlinedDisabled = resolveThemedOutlinedButtonBorderPolicy(
            enabled = false,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = true,
        )
        assertFalse("Disabled outlined button skips frosted shader and keeps OutlinedButton border", frostedOutlinedDisabled.useFrostedRimBorder)
        assertNotNull("Disabled outlined button must retain its BorderStroke", frostedOutlinedDisabled.buttonBorder)
        assertEquals(glassStateTokens.buttonOutlinedDisabledBorderColor, frostedOutlinedDisabled.frostedRimBorderColor)
    }

    @Test
    fun bottomSheetShaderCornersStayFlatAndMacAquaPreviewClipsInsideSurfaceShape() {
        val shaderPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.FRUTIGER_AERO,
        )
        assertEquals(
            "Expected all five FROSTED and GLOSS shader-backed packs",
            setOf(
                NavChrome.BOTTOM_DOCK,
                NavChrome.LIQUID_GLASS,
                NavChrome.ORBITAL_HUD,
                NavChrome.PSP_XMB,
                NavChrome.FRUTIGER_AERO,
            ),
            shaderPacks.map { it.navChrome }.toSet(),
        )

        for (pack in LayoutPacks.ALL) {
            val topShape = sheetTopShapeFor(pack)
            assertEquals(
                "${pack.key} bottom sheet shader bottomCornerRadius must be 0.dp for flat bottom edges",
                0.dp,
                resolveSheetShaderBottomCornerRadius(pack, topShape),
            )
            val topRadii = resolveSheetShaderCornerRadii(pack, topShape)
            assertEquals(
                "${pack.key} bottom sheet shader bottomStart must be 0.dp",
                0.dp,
                topRadii.bottomStart,
            )
            assertEquals(
                "${pack.key} bottom sheet shader bottomEnd must be 0.dp",
                0.dp,
                topRadii.bottomEnd,
            )
            if (pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER) {
                assertEquals(
                    "${pack.key} asymmetric bottom sheet shader must cut only topEnd at 8.dp",
                    SurfaceCornerRadii(topStart = 0.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
                    topRadii,
                )
            } else if (pack.chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER) {
                assertEquals(
                    "${pack.key} symmetric bottom sheet shader must cut both top corners at 8.dp",
                    SurfaceCornerRadii(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
                    topRadii,
                )
            }

            val sideShape = sheetLeadingEdgeShapeFor(pack)
            val sideRadii = resolveSheetShaderCornerRadii(pack, sideShape)
            assertEquals(
                "${pack.key} trailing side sheet shader topEnd must be 0.dp",
                0.dp,
                sideRadii.topEnd,
            )
            assertEquals(
                "${pack.key} trailing side sheet shader bottomEnd must be 0.dp",
                0.dp,
                sideRadii.bottomEnd,
            )
            when {
                pack.look.card == CardStyle.CAP -> {
                    val scale = when (LookResolver.densityTokensFor(pack).densityProfile) {
                        DensityProfile.COMPACT -> 0.90f
                        DensityProfile.STANDARD -> 1.00f
                        DensityProfile.COMFORTABLE -> 1.15f
                    }
                    assertEquals(
                        "${pack.key} CAP trailing side sheet shader must preserve density-scaled asymmetric 24dp/10dp leading radii",
                        SurfaceCornerRadii(
                            topStart = 24.dp * scale,
                            topEnd = 0.dp,
                            bottomEnd = 0.dp,
                            bottomStart = 10.dp * scale,
                        ),
                        sideRadii,
                    )
                }

                pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER -> {
                    assertEquals(
                        "${pack.key} asymmetric trailing side sheet shader must cut only bottomStart at 8.dp",
                        SurfaceCornerRadii(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
                        sideRadii,
                    )
                }

                else -> {
                    assertEquals(
                        "${pack.key} trailing side sheet shader topStart must match bottomStart",
                        sideRadii.topStart,
                        sideRadii.bottomStart,
                    )
                }
            }

            val palette = Palettes.ALL.first()
            val look = LookResolver.resolve(
                pack,
                buildLinkpointColorScheme(palette, pack),
                buildLinkpointExtraColors(palette, pack),
            )
            if (pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER) {
                assertEquals(
                    "${pack.key} chamfer drag handle must use cyberpunkChamferShape(2.dp)",
                    cyberpunkChamferShape(2.dp),
                    sheetDragHandleShapeFor(SheetDragHandleStyle.CHAMFERED_BAR, look),
                )
                assertEquals(
                    "${pack.key} desktop taskbar focus indicator must use cyberpunkChamferShape(2.dp)",
                    cyberpunkChamferShape(2.dp),
                    LookResolver.desktopTaskbarFocusIndicatorShapeFor(look),
                )
            } else if (pack.chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER) {
                assertEquals(
                    "${pack.key} chamfer drag handle must keep symmetric CutCornerShape(2.dp)",
                    CutCornerShape(2.dp),
                    sheetDragHandleShapeFor(SheetDragHandleStyle.CHAMFERED_BAR, look),
                )
                assertEquals(
                    "${pack.key} desktop taskbar focus indicator must keep symmetric CutCornerShape(2.dp)",
                    CutCornerShape(2.dp),
                    LookResolver.desktopTaskbarFocusIndicatorShapeFor(look),
                )
            }
            assertEquals(
                "${pack.key} floating world drawer must use pack panelShape",
                look.panelShape,
                worldDockedViewportHostShapeFor(
                    pack = pack,
                    panelShape = look.panelShape,
                    dockedTrailingDrawerActive = true,
                ),
            )
            assertEquals(
                "${pack.key} bottom-docked world drawer must keep sheetTopShapeFor(pack)",
                topShape,
                worldDockedViewportHostShapeFor(
                    pack = pack,
                    panelShape = look.panelShape,
                    dockedTrailingDrawerActive = false,
                ),
            )
        }
        assertEquals(
            "RectangleShape must resolve to SurfaceCornerRadii.Zero",
            SurfaceCornerRadii.Zero,
            resolveSheetShaderCornerRadii(LayoutPacks.POLISHED, RectangleShape),
        )
        for (pack in shaderPacks) {
            val modalShape = RoundedCornerShape(pack.cornerLarge)
            assertEquals(
                "${pack.key} centered modal shape must preserve rounded bottomCornerRadius",
                pack.cornerLarge,
                resolveSheetShaderBottomCornerRadius(pack, modalShape),
            )
            assertEquals(
                "${pack.key} centered modal shape must preserve all four rounded corners",
                SurfaceCornerRadii.all(pack.cornerLarge),
                resolveSheetShaderCornerRadii(pack, modalShape),
            )
        }

        // LiveDesignPreviewCard and More screen must clip MAC_AQUA pinstripes and PSP_XMB silk waves inside Surface's rounded shapes
        for (chrome in PreviewCardChrome.entries) {
            assertEquals(
                "$chrome previewCardAppliesBackdropInsideSurfaceClip must be true only for MAC_AQUA_PINSTRIPE and PSP_XMB_FROSTED",
                chrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE ||
                    chrome == PreviewCardChrome.PSP_XMB_FROSTED,
                previewCardAppliesBackdropInsideSurfaceClip(chrome),
            )
        }
        for (navChrome in NavChrome.entries) {
            assertEquals(
                "$navChrome moreTileAppliesBackdropInsideSurfaceClip must be true only for MAC_AQUA",
                navChrome == NavChrome.MAC_AQUA,
                moreTileAppliesBackdropInsideSurfaceClip(navChrome),
            )
        }
        assertEquals(
            "MAC_AQUA must resolve PreviewCardChrome.MAC_AQUA_PINSTRIPE",
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            LookResolver.previewCardChromeFor(LayoutPacks.MAC_AQUA),
        )
        assertEquals(
            "PSP_XMB must resolve PreviewCardChrome.PSP_XMB_FROSTED",
            PreviewCardChrome.PSP_XMB_FROSTED,
            LookResolver.previewCardChromeFor(LayoutPacks.PSP_XMB),
        )
        assertTrue(
            "MAC_AQUA previewShape must be RoundedCornerShape",
            LookResolver.cardShapeFor(LayoutPacks.MAC_AQUA) is RoundedCornerShape,
        )
        assertTrue(
            "PSP_XMB previewShape must be RoundedCornerShape",
            LookResolver.cardShapeFor(LayoutPacks.PSP_XMB) is RoundedCornerShape,
        )
        val macAquaPalette = Palettes.ALL.first()
        val macAquaLook = LookResolver.resolve(
            LayoutPacks.MAC_AQUA,
            buildLinkpointColorScheme(macAquaPalette, LayoutPacks.MAC_AQUA),
            buildLinkpointExtraColors(macAquaPalette, LayoutPacks.MAC_AQUA),
        )
        assertTrue(
            "MAC_AQUA tileShape must be RoundedCornerShape",
            macAquaLook.tileShape is RoundedCornerShape,
        )
    }

    @Test
    fun pspXmbLoginHeaderDotClipsWithCircleShapeDespiteSoftBadgeShape() {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
        val resolved = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra)

        assertEquals(LoginHeaderStyle.PSP_XMB_DOT, resolved.loginHeaderStyle)
        assertEquals(RoundedCornerShape(8.dp), resolved.badgeShape)
        assertEquals(
            "LoginHeaderStyle.PSP_XMB_DOT must clip its indicator dot with CircleShape",
            CircleShape,
            loginHeaderDotShape(resolved.loginHeaderStyle, resolved.badgeShape),
        )
    }

    @Test
    fun stargateResolvesChamferNavIndicatorAvatarClipElevatedDepthAndDedicatedPreviewChrome() {
        val stargateNav = LookResolver.navIndicatorShapeFor(LayoutPacks.STARGATE)
        assertTrue(
            "Stargate navIndicatorShapeFor must return CutCornerShape",
            stargateNav is CutCornerShape,
        )
        assertTrue(
            "Cyberpunk CardStyle.CHAMFER navIndicatorShapeFor must return CutCornerShape",
            LookResolver.navIndicatorShapeFor(LayoutPacks.CYBERPUNK) is CutCornerShape,
        )
        assertEquals(
            "Stargate avatarClipShapeFor must return CutCornerShape(6.dp)",
            CutCornerShape(6.dp),
            LookResolver.avatarClipShapeFor(LayoutPacks.STARGATE),
        )
        assertEquals(
            "Stargate previewCardChromeFor must return PreviewCardChrome.STARGATE_COMMAND",
            PreviewCardChrome.STARGATE_COMMAND,
            LookResolver.previewCardChromeFor(LayoutPacks.STARGATE),
        )
        assertEquals(
            "Cyberpunk previewCardChromeFor must remain PreviewCardChrome.CYBERPUNK_CHAMFER",
            PreviewCardChrome.CYBERPUNK_CHAMFER,
            LookResolver.previewCardChromeFor(LayoutPacks.CYBERPUNK),
        )

        val root = loadSkinContractsRoot()
        val previewCardChromeNames = root
            .getValue("chromeEnums")
            .jsonObject
            .getValue("PreviewCardChrome")
            .jsonArray
            .map { it.jsonObject.getValue("name").jsonPrimitive.content }
            .toSet()
        assertTrue(
            "skin-contracts.v1.json must declare PreviewCardChrome.STARGATE_COMMAND",
            PreviewCardChrome.STARGATE_COMMAND.name in previewCardChromeNames,
        )

        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK)) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(ShadowPolicy.ELEVATED, resolved.shadowPolicy)
            assertTrue(
                "${pack.key} CardStyle.CHAMFER under ShadowPolicy.ELEVATED must have non-zero cardElevation (was ${resolved.cardElevation})",
                resolved.cardElevation > 0.dp,
            )
            assertEquals("${pack.key} cardElevation must resolve to 2.dp", 2.dp, resolved.cardElevation)
        }

        val stargateNoneShadow = LayoutPacks.STARGATE.copy(shadowPolicy = ShadowPolicy.NONE)
        val stargateNoneScheme = buildLinkpointColorScheme(palette, stargateNoneShadow)
        val stargateNoneExtra = buildLinkpointExtraColors(palette, stargateNoneShadow)
        assertEquals(
            "CardStyle.CHAMFER under ShadowPolicy.NONE must remain 0.dp",
            0.dp,
            LookResolver.resolve(stargateNoneShadow, stargateNoneScheme, stargateNoneExtra).cardElevation,
        )

        for (nonePack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.LCARS, LayoutPacks.METRO)) {
            val scheme = buildLinkpointColorScheme(palette, nonePack)
            val extra = buildLinkpointExtraColors(palette, nonePack)
            assertEquals(
                "${nonePack.key} ShadowPolicy.NONE pack must remain 0.dp cardElevation",
                0.dp,
                LookResolver.resolve(nonePack, scheme, extra).cardElevation,
            )
        }
    }

    @Test
    fun sliderTrackStyleMapsStargateArtDecoAndPressToPackNativeStyles() {
        assertEquals(SliderTrackStyle.CHAMFERED, LookResolver.sliderTrackStyleFor(LayoutPacks.STARGATE))
        assertEquals(SliderTrackStyle.HAIRLINE, LookResolver.sliderTrackStyleFor(LayoutPacks.RULE_RAIL))
        assertEquals(SliderTrackStyle.HAIRLINE, LookResolver.sliderTrackStyleFor(LayoutPacks.PRESS))
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.PSP_XMB))

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(LookResolver.sliderTrackStyleFor(pack), resolved.sliderTrackStyle)
            assertEquals(resolved.sliderTrackStyle, resolved.controlProfile.sliderTrackStyle)
        }
    }

    @Test
    fun pspXmbControlsConsumeResolvedContrastTokensAndSlimRoundedTrackAcrossAll64Palettes() {
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.PSP_XMB))
        assertEquals(5.dp, resolveRoundedSliderTrackHeight(SliderThumbStyle.XMB_ORB))
        assertEquals(8.dp, resolveRoundedSliderTrackHeight(SliderThumbStyle.AQUA_ORB))
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val modeLabel = if (highContrast) "High Contrast" else "standard"
                val tag = "${palette.key} × ${LayoutPacks.PSP_XMB.key} ($modeLabel)"
                val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB, scheme, highContrast = highContrast)
                val resolved = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra, highContrast = highContrast)

                assertEquals("$tag sliderTrackStyle must be ROUNDED", SliderTrackStyle.ROUNDED, resolved.sliderTrackStyle)
                assertEquals("$tag controlProfile.sliderTrackStyle must be ROUNDED", SliderTrackStyle.ROUNDED, resolved.controlProfile.sliderTrackStyle)
                assertEquals(
                    "$tag XMB control border width must be ${if (highContrast) "2.dp" else "1.5.dp"}",
                    if (highContrast) 2.dp else 1.5.dp,
                    resolveXmbControlBorderWidth(resolved),
                )
                assertEquals(
                    "$tag ROUNDED slider track stroke width must be ${if (highContrast) "2.dp" else "1.dp"}",
                    if (highContrast) 2.dp else 1.dp,
                    resolveRoundedSliderTrackStrokeWidth(resolved),
                )

                val switchOn = resolveXmbSwitchColors(resolved, checked = true)
                val switchOff = resolveXmbSwitchColors(resolved, checked = false)
                assertEquals("$tag XMB_LINE checked track must use controlTrackOn", resolved.controlTrackOn, switchOn.trackLine)
                assertEquals("$tag XMB_LINE unchecked track must use controlBorder", resolved.controlBorder, switchOff.trackLine)
                assertEquals("$tag XMB_LINE checked thumb fill must use controlTrackOn", resolved.controlTrackOn, switchOn.thumbFill)
                assertEquals("$tag XMB_LINE unchecked thumb fill must use controlTrackOff", resolved.controlTrackOff, switchOff.thumbFill)
                assertEquals("$tag XMB_LINE checked thumb border must use controlThumbOn", resolved.controlThumbOn, switchOn.thumbBorder)
                assertEquals("$tag XMB_LINE unchecked thumb border must use controlBorder", resolved.controlBorder, switchOff.thumbBorder)

                val checkboxOn = resolveXmbCheckboxColors(resolved, checked = true)
                val checkboxOff = resolveXmbCheckboxColors(resolved, checked = false)
                assertEquals("$tag XMB_GLOW checked fill must use controlTrackOn", resolved.controlTrackOn, checkboxOn.boxFill)
                assertEquals("$tag XMB_GLOW unchecked fill must be Transparent", Color.Transparent, checkboxOff.boxFill)
                assertEquals("$tag XMB_GLOW checked border must use controlTrackOn", resolved.controlTrackOn, checkboxOn.border)
                assertEquals("$tag XMB_GLOW unchecked border must use controlBorder", resolved.controlBorder, checkboxOff.border)
                assertEquals("$tag XMB_GLOW checkmark tint must use controlThumbOn", resolved.controlThumbOn, checkboxOn.checkTint)

                val radioOn = resolveXmbRadioColors(resolved, selected = true)
                val radioOff = resolveXmbRadioColors(resolved, selected = false)
                assertEquals("$tag XMB_RING selected border must use controlTrackOn", resolved.controlTrackOn, radioOn.ringBorder)
                assertEquals("$tag XMB_RING unselected border must use controlBorder", resolved.controlBorder, radioOff.ringBorder)
                assertEquals("$tag XMB_RING inner dot must use controlTrackOn", resolved.controlTrackOn, radioOn.dotFill)

                val orb = resolveXmbSliderOrbColors(resolved)
                assertEquals("$tag XMB_ORB fill must use controlTrackOn", resolved.controlTrackOn, orb.fill)
                assertEquals("$tag XMB_ORB border must use controlThumbOn", resolved.controlThumbOn, orb.border)

                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)
                assertMinContrast("$tag XMB_LINE off track vs surface", switchOff.trackLine, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_LINE off thumb border vs surface", switchOff.thumbBorder, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_LINE on thumb border vs fill", switchOn.thumbBorder, switchOn.thumbFill, textFloor)
                assertMinContrast("$tag XMB_GLOW off border vs surface", checkboxOff.border, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_GLOW checkmark vs box fill", checkboxOn.checkTint, checkboxOn.boxFill, textFloor)
                assertMinContrast("$tag XMB_RING unselected ring vs surface", radioOff.ringBorder, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_ORB border vs orb fill", orb.border, orb.fill, textFloor)
            }
        }
    }

    @Test
    fun compactDockHoverTooltipAndRoundedSliderTrackScaleBordersInHighContrast() {
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.COMPACT))
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${LayoutPacks.COMPACT.key}"
            val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT, stdScheme, highContrast = false)
            val stdLook = LookResolver.resolve(LayoutPacks.COMPACT, stdScheme, stdExtra, highContrast = false)

            val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT, hcScheme, highContrast = true)
            val hcLook = LookResolver.resolve(LayoutPacks.COMPACT, hcScheme, hcExtra, highContrast = true)

            val stdTooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.COMPACT, stdLook, stdScheme, stdExtra)
            val hcTooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.COMPACT, hcLook, hcScheme, hcExtra)
            assertEquals("$tag standard-contrast tooltip borderWidthDp must be 1.dp", 1.dp, stdTooltip.borderWidthDp)
            assertEquals("$tag high-contrast tooltip borderWidthDp must be 2.dp", 2.dp, hcTooltip.borderWidthDp)

            assertEquals("$tag standard-contrast rounded slider stroke must be 1.dp", 1.dp, resolveRoundedSliderTrackStrokeWidth(stdLook))
            assertEquals("$tag high-contrast rounded slider stroke must be 2.dp", 2.dp, resolveRoundedSliderTrackStrokeWidth(hcLook))
        }

        // Verify sharp non-tonal (METRO) and tonal (M3_EXPRESSIVE) tooltip branches preserve standard contrast and scale in high contrast
        val samplePalette = Palettes.ALL.first()
        val metroStdScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.METRO, highContrast = false)
        val metroStdExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.METRO, metroStdScheme, highContrast = false)
        val metroStdLook = LookResolver.resolve(LayoutPacks.METRO, metroStdScheme, metroStdExtra, highContrast = false)
        val metroHcScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.METRO, highContrast = true)
        val metroHcExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.METRO, metroHcScheme, highContrast = true)
        val metroHcLook = LookResolver.resolve(LayoutPacks.METRO, metroHcScheme, metroHcExtra, highContrast = true)
        assertEquals(
            "METRO sharp tooltip standard-contrast borderWidthDp must be 1.dp",
            1.dp,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.METRO, metroStdLook, metroStdScheme, metroStdExtra).borderWidthDp,
        )
        assertEquals(
            "METRO sharp tooltip high-contrast borderWidthDp must match controlBorderWidth",
            metroHcLook.controlBorderWidth,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.METRO, metroHcLook, metroHcScheme, metroHcExtra).borderWidthDp,
        )

        val m3StdScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.M3_EXPRESSIVE, highContrast = false)
        val m3StdExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.M3_EXPRESSIVE, m3StdScheme, highContrast = false)
        val m3StdLook = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3StdScheme, m3StdExtra, highContrast = false)
        val m3HcScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.M3_EXPRESSIVE, highContrast = true)
        val m3HcExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.M3_EXPRESSIVE, m3HcScheme, highContrast = true)
        val m3HcLook = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3HcScheme, m3HcExtra, highContrast = true)
        assertEquals(
            "M3_EXPRESSIVE tonal tooltip standard-contrast borderWidthDp must be 0.dp",
            0.dp,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.M3_EXPRESSIVE, m3StdLook, m3StdScheme, m3StdExtra).borderWidthDp,
        )
        assertEquals(
            "M3_EXPRESSIVE tonal tooltip high-contrast borderWidthDp must be 2.dp",
            2.dp,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.M3_EXPRESSIVE, m3HcLook, m3HcScheme, m3HcExtra).borderWidthDp,
        )
    }

    @Test
    fun artDecoDiamondControlsConsumeResolvedContrastTokensAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${LayoutPacks.RULE_RAIL.key}"
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val resolved = LookResolver.resolve(LayoutPacks.RULE_RAIL, scheme, extra)

            assertEquals("$tag checkboxStyle must be ART_DECO_DIAMOND", CheckboxControlStyle.ART_DECO_DIAMOND, resolved.controlProfile.checkboxStyle)
            assertEquals("$tag radioStyle must be ART_DECO_DIAMOND", RadioControlStyle.ART_DECO_DIAMOND, resolved.controlProfile.radioStyle)

            assertEquals("$tag ART_DECO_DIAMOND active border must use controlTrackOn", resolved.controlTrackOn, artDecoDiamondBorderColor(active = true, resolved = resolved))
            assertEquals("$tag ART_DECO_DIAMOND inactive border must use controlBorder", resolved.controlBorder, artDecoDiamondBorderColor(active = false, resolved = resolved))

            val checkboxOn = resolveArtDecoCheckboxColors(resolved, checked = true)
            val checkboxOff = resolveArtDecoCheckboxColors(resolved, checked = false)
            assertEquals("$tag ART_DECO_DIAMOND checked fill must use controlTrackOn", resolved.controlTrackOn, checkboxOn.boxFill)
            assertEquals("$tag ART_DECO_DIAMOND unchecked fill must be Transparent", Color.Transparent, checkboxOff.boxFill)
            assertEquals("$tag ART_DECO_DIAMOND checked border must use controlTrackOn", resolved.controlTrackOn, checkboxOn.border)
            assertEquals("$tag ART_DECO_DIAMOND unchecked border must use controlBorder", resolved.controlBorder, checkboxOff.border)
            assertEquals("$tag ART_DECO_DIAMOND checkmark tint must use controlThumbOn", resolved.controlThumbOn, checkboxOn.checkTint)

            val radioOn = resolveArtDecoRadioColors(resolved, selected = true)
            val radioOff = resolveArtDecoRadioColors(resolved, selected = false)
            assertEquals("$tag ART_DECO_DIAMOND selected border must use controlTrackOn", resolved.controlTrackOn, radioOn.border)
            assertEquals("$tag ART_DECO_DIAMOND unselected border must use controlBorder", resolved.controlBorder, radioOff.border)
            assertEquals("$tag ART_DECO_DIAMOND inner diamond fill must use controlTrackOn", resolved.controlTrackOn, radioOn.innerFill)

            assertMinContrast("$tag ART_DECO_DIAMOND unchecked border vs surface", checkboxOff.border, resolved.cardContrastSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("$tag ART_DECO_DIAMOND checkmark vs box fill", checkboxOn.checkTint, checkboxOn.boxFill, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("$tag ART_DECO_DIAMOND unselected radio border vs surface", radioOff.border, resolved.cardContrastSurface, ColorContrast.WCAG_AA_CHROME)
        }
    }

    @Test
    fun artDecoLeftRailResolvesSharpZeroDpControlTracksAvatarsSheetsAndHairlineSliders() {
        val artDeco = LayoutPacks.RULE_RAIL
        val palette = Palettes.ALL.first()
        val resolved = LookResolver.resolve(
            artDeco,
            buildLinkpointColorScheme(palette, artDeco),
            buildLinkpointExtraColors(palette, artDeco),
        )

        assertTrue("Art Deco must report isSharpCorners", artDeco.isSharpCorners)
        assertEquals(RectangleShape, LookResolver.controlTrackShapeFor(artDeco))
        assertEquals(RectangleShape, resolved.controlTrackShape)
        assertEquals(RectangleShape, LookResolver.avatarClipShapeFor(artDeco))
        assertEquals(RectangleShape, resolved.avatarClipShape)
        assertEquals(SliderTrackStyle.HAIRLINE, LookResolver.sliderTrackStyleFor(artDeco))
        assertEquals(SliderTrackStyle.HAIRLINE, resolved.sliderTrackStyle)
        assertEquals(SliderTrackStyle.HAIRLINE, resolved.controlProfile.sliderTrackStyle)
        assertEquals(RectangleShape, sheetTopShapeFor(artDeco))
        assertEquals(RectangleShape, sheetLeadingEdgeShapeFor(artDeco))

        // Swiss Grid (CardStyle.RULE, sharp 0.dp corners) also resolves sheets to RectangleShape
        assertEquals(RectangleShape, sheetTopShapeFor(LayoutPacks.SWISS))
        assertEquals(RectangleShape, sheetLeadingEdgeShapeFor(LayoutPacks.SWISS))

        // Press keeps its 2dp control tracks, circular avatars, and 3dp cornerMedium sheets
        // (matching ThemedModalChromeContractTest)
        assertTrue(LookResolver.controlTrackShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertEquals(CircleShape, LookResolver.avatarClipShapeFor(LayoutPacks.PRESS))
        assertTrue(sheetTopShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertTrue(sheetLeadingEdgeShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)

        // Rounded packs remain unaffected
        assertTrue(LookResolver.controlTrackShapeFor(LayoutPacks.POLISHED) is RoundedCornerShape)
        assertEquals(CircleShape, LookResolver.avatarClipShapeFor(LayoutPacks.POLISHED))
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.POLISHED))
        assertTrue(sheetTopShapeFor(LayoutPacks.POLISHED) is RoundedCornerShape)
        assertTrue(sheetLeadingEdgeShapeFor(LayoutPacks.POLISHED) is RoundedCornerShape)
    }

    @Test
    fun dropdownContainerStyleResolvesElevatedShadowLcarsContrastBorderAndSurfaceTreatmentAcrossAll21Packs() {
        val testPalettes = listOf(
            Palettes.ALL.first(),
            Palettes.requireByKey("cyber_ice"),
            Palettes.requireByKey("cyberv"),
            Palettes.requireByKey("vaporwave"),
            Palettes.requireByKey("noir"),
            Palettes.requireByKey("lcars"),
        )
        var elevatedCount = 0
        for (pack in LayoutPacks.ALL) {
            if (pack.shadowPolicy == ShadowPolicy.ELEVATED) elevatedCount++
            for (palette in testPalettes) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val style = resolveThemedDropdownContainerStyle(look)

                assertEquals("$tag surfaceTreatment must match look", look.surfaceTreatment, style.surfaceTreatment)
                assertEquals("$tag showCrtBrackets must match CardStyle.CRT", pack.look.card == CardStyle.CRT, style.showCrtBrackets)

                if (look.overlayShadowPolicy == ShadowPolicy.ELEVATED) {
                    assertTrue(
                        "$tag elevated dropdown must have non-zero shadowElevation (was ${style.shadowElevation})",
                        style.shadowElevation > 0.dp,
                    )
                } else {
                    assertEquals("$tag non-elevated or flat wireframe dropdown must have 0.dp shadowElevation", 0.dp, style.shadowElevation)
                }

                if (pack.look.card == CardStyle.CAP) {
                    assertNotNull("$tag LCARS dropdown must resolve contrast-verified fallback border", style.border)
                    val borderColor = (style.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag LCARS fallback border must use SolidColor", borderColor)
                    assertMinContrast(
                        "$tag LCARS dropdown fallback border vs panelSurface",
                        borderColor!!,
                        style.containerColor,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
        assertEquals("Expected 16 ShadowPolicy.ELEVATED packs", 16, elevatedCount)
    }

    @Test
    fun motionResolverHandlesReducedProfileAndPreservesReducedEffectiveProfileWhenCollapsed() {
        val directReduced = MotionResolver.resolve(MotionProfile.REDUCED)
        assertEquals(MotionProfile.REDUCED, directReduced.requestedProfile)
        assertEquals(MotionProfile.REDUCED, directReduced.effectiveProfile)
        assertTrue(directReduced.isMotionCollapsed)
        assertFalse(directReduced.isExpressiveActive)
        assertFalse(directReduced.isSpringSettle)
        assertEquals(0, directReduced.settleDurationMs)
        assertEquals(0, directReduced.pressDurationMs)
        assertEquals(0, directReduced.reflowDurationMs)
        assertEquals(0, directReduced.toggleSlideDurationMs)
        assertEquals(snap<Float>(), directReduced.settleSpec<Float>())
        assertEquals(EnterTransition.None, directReduced.expandEnterTransition())
        assertEquals(ExitTransition.None, directReduced.shrinkExitTransition())

        for (profile in MotionProfile.entries) {
            val collapsed = MotionResolver.collapsedFor(profile)
            assertEquals(profile, collapsed.requestedProfile)
            assertEquals(MotionProfile.REDUCED, collapsed.effectiveProfile)
            assertTrue(collapsed.isMotionCollapsed)
            assertEquals(0, collapsed.settleDurationMs)

            val viaReducedFlag = MotionResolver.resolve(profile, reducedMotion = true)
            assertEquals(MotionProfile.REDUCED, viaReducedFlag.effectiveProfile)
            assertTrue(viaReducedFlag.isMotionCollapsed)

            val viaPowerSuspended = MotionResolver.resolve(profile, powerOrThermalSuspended = true)
            assertEquals(MotionProfile.REDUCED, viaPowerSuspended.effectiveProfile)
            assertTrue(viaPowerSuspended.isMotionCollapsed)
        }
    }

    @Test
    fun skinSliderAlphaAndThemedIconButtonContainerStyleMatchPackContracts() {
        assertEquals(1f, resolveSkinSliderAlpha(enabled = true), 0.0001f)
        assertEquals(1f, resolveSkinSliderAlpha(enabled = true, highContrast = true), 0.0001f)
        assertEquals(0.45f, resolveSkinSliderAlpha(enabled = false), 0.0001f)
        assertEquals(0.45f, resolveSkinSliderAlpha(enabled = false, highContrast = false), 0.0001f)
        assertEquals(0.65f, resolveSkinSliderAlpha(enabled = false, highContrast = true), 0.0001f)
        assertEquals(ChamferedCornerShape(8.dp), ChamferedCornerShape(8.dp))

        val palette = Palettes.ALL.first()
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x61EEEEEE),
        )
        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK, LayoutPacks.M3_EXPRESSIVE)) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val activeStyle = resolveThemedIconButtonContainerStyle(
                look = look,
                enabled = true,
                activeContainer = true,
                baseColors = transparentColors,
                defaultColors = transparentColors,
                hasCustomColors = false,
                secondaryContainer = scheme.secondaryContainer,
                onSecondaryContainer = scheme.onSecondaryContainer,
                primary = scheme.primary,
            )
            assertEquals("${pack.key} active icon button must clip/fill with look.buttonShape", look.buttonShape, activeStyle.shape)
            assertEquals(scheme.secondaryContainer, activeStyle.containerColor)
            val opaqueActiveBg = if (activeStyle.containerColor.alpha < 1f) {
                ColorContrast.compositeOver(activeStyle.containerColor, look.cardContrastSurface)
            } else {
                activeStyle.containerColor.copy(alpha = 1f)
            }
            assertMinContrast(
                "${pack.key} active icon button content vs active container",
                activeStyle.contentColor,
                opaqueActiveBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} active icon button must omit border under CardStyle.TONAL", activeStyle.borderColor)
            } else {
                val borderColor = activeStyle.borderColor
                assertNotNull("${pack.key} active icon button must keep border under ${pack.look.card}", borderColor)
                assertMinContrast(
                    "${pack.key} active icon button border vs cardContrastSurface",
                    borderColor!!,
                    look.cardContrastSurface,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "${pack.key} active icon button border vs panelSurface",
                    borderColor,
                    look.panelSurface,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun activeThemedIconButtonCalibratesForegroundAndBorderAcrossAll21PacksAndHighContrast() {
        val palette = Palettes.ALL.first()
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x61EEEEEE),
        )
        val customContentColor = Color(0xFF00E5FF)
        val customColors = transparentColors.copy(contentColor = customContentColor)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (pack in LayoutPacks.ALL) {
                val tag = "${pack.key}(hc=$highContrast)"
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(look, scheme, highContrast = highContrast)

                val activeStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = true,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                assertEquals("$tag active shape must match look.buttonShape", look.buttonShape, activeStyle.shape)
                assertEquals("$tag active container must use secondaryContainer", scheme.secondaryContainer, activeStyle.containerColor)

                val opaqueActiveBg = if (activeStyle.containerColor.alpha < 1f) {
                    ColorContrast.compositeOver(activeStyle.containerColor, look.cardContrastSurface)
                } else {
                    activeStyle.containerColor.copy(alpha = 1f)
                }
                assertMinContrast(
                    "$tag active icon foreground vs active container",
                    activeStyle.contentColor,
                    opaqueActiveBg,
                    textFloor,
                )
                if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                    val glossedBg = ColorContrast.aeroGlossCompositedSurface(opaqueActiveBg, look.specularHighlight)
                    assertMinContrast(
                        "$tag GLOSS active icon foreground vs peak glossed container",
                        activeStyle.contentColor,
                        glossedBg,
                        textFloor,
                    )
                }

                if (pack.look.card == CardStyle.TONAL && !highContrast) {
                    assertNull("$tag tonal active icon button must omit border in standard contrast", activeStyle.borderColor)
                } else {
                    val border = activeStyle.borderColor
                    assertNotNull("$tag active icon button must render calibrated border", border)
                    assertMinContrast(
                        "$tag active icon border vs cardContrastSurface",
                        border!!,
                        look.cardContrastSurface,
                        chromeFloor,
                    )
                    assertMinContrast(
                        "$tag active icon border vs panelSurface",
                        border,
                        look.panelSurface,
                        chromeFloor,
                    )
                }

                val customStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = true,
                    baseColors = customColors,
                    defaultColors = transparentColors,
                    hasCustomColors = true,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                assertEquals("$tag caller-supplied custom contentColor must be preserved", customContentColor, customStyle.contentColor)

                val inactiveStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = false,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                assertEquals("$tag inactive container must stay transparent", Color.Transparent, inactiveStyle.containerColor)
                assertNull("$tag inactive border must stay null", inactiveStyle.borderColor)
            }
        }
    }

    @Test
    fun activeThemedIconButtonRoutesSpecialSurfacesAndCalibratesForegroundsAcrossAll21Packs() {
        val palette = Palettes.ALL.first()
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x61EEEEEE),
        )
        val frostedPackKeys = setOf("polished", "liquid_glass", "orbital", "psp_xmb")
        val retroBevelPackKeys = setOf("win95", "winamp")

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (pack in LayoutPacks.ALL) {
                val tag = "${pack.key}(hc=$highContrast)"
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(look, scheme, highContrast = highContrast)
                val containerStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = true,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                val activeColors = IconButtonColors(
                    containerColor = containerStyle.containerColor,
                    contentColor = containerStyle.contentColor,
                    disabledContainerColor = containerStyle.containerColor,
                    disabledContentColor = stateTokens.filledTonalIconButtonDisabledContentColor,
                )

                when {
                    pack.key in frostedPackKeys && !highContrast -> {
                        val standalone = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = true, inFrostedHost = false),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                        )
                        assertEquals("$tag standalone frosted must route to FROSTED_STANDALONE_GLASS", ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS, standalone.kind)
                        val frosted = standalone.frostedButtonSurface
                        assertNotNull("$tag standalone frosted spec must be present", frosted)
                        for (bg in frosted!!.compositeEnvelope) {
                            assertMinContrast("$tag standalone frosted fg vs envelope", standalone.effectiveColors.contentColor, bg, textFloor)
                            assertMinContrast("$tag standalone frosted rim vs envelope", frosted.rimBorderColor, bg, chromeFloor)
                        }

                        val nested = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = true, inFrostedHost = true),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                        )
                        assertEquals("$tag nested frosted must route to FROSTED_NESTED_INSET", ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET, nested.kind)
                        assertTrue("$tag nested inset fill must be specified", nested.nestedInsetFill != Color.Unspecified)
                        val nestedEnvelope = resolveNestedFrostedInsetEnvelope(
                            look = look,
                            colorScheme = scheme,
                            isLight = extra.isLight,
                            insetColor = nested.nestedInsetFill,
                        )
                        for (bg in nestedEnvelope) {
                            assertMinContrast("$tag nested frosted fg vs inset envelope", nested.effectiveColors.contentColor, bg, textFloor)
                        }

                        val opaqueFallback = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = false,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = false, inFrostedHost = false),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                        )
                        assertEquals("$tag glass-disabled frosted must route to FROSTED_OPAQUE_FALLBACK", ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK, opaqueFallback.kind)
                        assertEquals("$tag opaque fallback container must be fully opaque", 1f, opaqueFallback.effectiveColors.containerColor.alpha, 0.0001f)
                    }

                    pack.key == "frutiger_aero" && !highContrast -> {
                        val standaloneAeroMode = resolveAeroControlSurfaceMode(
                            surfaceTreatment = look.surfaceTreatment,
                            glassEnabled = true,
                            inAeroGlossHost = false,
                        )
                        assertEquals("$tag standalone Aero mode must be STANDALONE_GLOSS", AeroControlSurfaceMode.STANDALONE_GLOSS, standaloneAeroMode)
                        val gloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = standaloneAeroMode,
                        )
                        assertEquals("$tag FRUTIGER_AERO must route to GLOSS", ThemedIconButtonSurfaceKind.GLOSS, gloss.kind)
                        assertEquals("$tag GLOSS M3 container must be transparent", Color.Transparent, gloss.effectiveColors.containerColor)
                        assertMinContrast(
                            "$tag GLOSS fg vs peak glossed surface",
                            gloss.effectiveColors.contentColor,
                            ColorContrast.aeroGlossCompositedSurface(gloss.baseContainer, extra.specularHighlight),
                            textFloor,
                        )

                        val nestedAeroMode = resolveAeroControlSurfaceMode(
                            surfaceTreatment = look.surfaceTreatment,
                            glassEnabled = true,
                            inAeroGlossHost = true,
                        )
                        assertEquals("$tag nested Aero mode must be NESTED_INSET", AeroControlSurfaceMode.NESTED_INSET, nestedAeroMode)
                        val nestedGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                            aeroMode = nestedAeroMode,
                        )
                        assertEquals("$tag nested FRUTIGER_AERO must route to GLOSS_NESTED_INSET", ThemedIconButtonSurfaceKind.GLOSS_NESTED_INSET, nestedGloss.kind)
                        assertTrue("$tag nested Aero inset fill must be specified", nestedGloss.nestedInsetFill != Color.Unspecified)
                        assertEquals("$tag nested Aero containerColor must use inset fill", nestedGloss.nestedInsetFill, nestedGloss.effectiveColors.containerColor)
                        assertMinContrast(
                            "$tag nested Aero fg vs inset fill",
                            nestedGloss.effectiveColors.contentColor,
                            nestedGloss.nestedInsetFill,
                            textFloor,
                        )
                        assertTrue("$tag nested Aero rim must be specified", nestedGloss.nestedAeroRimColor != Color.Unspecified)
                        assertMinContrast(
                            "$tag nested Aero rim vs inset fill",
                            nestedGloss.nestedAeroRimColor,
                            nestedGloss.nestedInsetFill,
                            chromeFloor,
                        )
                        assertMinContrast(
                            "$tag nested Aero rim vs glossed host surface",
                            nestedGloss.nestedAeroRimColor,
                            ColorContrast.aeroGlossCompositedSurface(look.cardSurface.copy(alpha = 1f), extra.specularHighlight),
                            chromeFloor,
                        )

                        val glassDisabledAeroMode = resolveAeroControlSurfaceMode(
                            surfaceTreatment = look.surfaceTreatment,
                            glassEnabled = false,
                            inAeroGlossHost = false,
                        )
                        assertEquals("$tag glass-disabled Aero mode must be NONE", AeroControlSurfaceMode.NONE, glassDisabledAeroMode)
                        val glassDisabledGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = false,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = glassDisabledAeroMode,
                        )
                        assertEquals("$tag glass-disabled FRUTIGER_AERO must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, glassDisabledGloss.kind)

                        val disabledStandaloneGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = false,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = standaloneAeroMode,
                        )
                        assertEquals("$tag disabled standalone FRUTIGER_AERO must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, disabledStandaloneGloss.kind)

                        val disabledNestedGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = false,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = nestedAeroMode,
                        )
                        assertEquals("$tag disabled nested FRUTIGER_AERO must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, disabledNestedGloss.kind)

                        assertEquals(
                            "$tag retro bevel must force Aero mode to NONE",
                            AeroControlSurfaceMode.NONE,
                            resolveAeroControlSurfaceMode(
                                surfaceTreatment = SurfaceTreatment.GLOSS,
                                glassEnabled = true,
                                inAeroGlossHost = false,
                                isRetroBevel = true,
                            ),
                        )
                        assertEquals(
                            "$tag non-gloss treatment must force Aero mode to NONE",
                            AeroControlSurfaceMode.NONE,
                            resolveAeroControlSurfaceMode(
                                surfaceTreatment = SurfaceTreatment.STANDARD,
                                glassEnabled = true,
                                inAeroGlossHost = false,
                            ),
                        )
                    }

                    pack.key == "mac_aqua" && !highContrast -> {
                        val aqua = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag MAC_AQUA must route to AQUA_PORCELAIN", ThemedIconButtonSurfaceKind.AQUA_PORCELAIN, aqua.kind)
                        assertNotNull("$tag MAC_AQUA must resolve MacAquaButtonGelStyle", aqua.aquaGelStyle)
                        assertEquals("$tag MAC_AQUA M3 container must be transparent", Color.Transparent, aqua.effectiveColors.containerColor)
                    }

                    pack.key in retroBevelPackKeys -> {
                        val retro = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag retro pack must route to RETRO_BEVEL", ThemedIconButtonSurfaceKind.RETRO_BEVEL, retro.kind)
                    }

                    pack.key == "skeuomorph" -> {
                        val skeuo = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag SKEUOMORPH must route to SKEUOMORPH_BEVEL", ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL, skeuo.kind)
                        assertTrue("$tag SKEUOMORPH must apply tactile bevel", skeuo.applySkeuomorphBevel)
                    }

                    else -> {
                        val standard = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = true, inFrostedHost = false),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag non-special or high-contrast pack must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, standard.kind)
                        val opaqueActiveBg = if (standard.effectiveColors.containerColor.alpha < 1f) {
                            ColorContrast.compositeOver(standard.effectiveColors.containerColor, look.cardContrastSurface)
                        } else {
                            standard.effectiveColors.containerColor.copy(alpha = 1f)
                        }
                        assertMinContrast(
                            "$tag STANDARD active fg vs container",
                            standard.effectiveColors.contentColor,
                            opaqueActiveBg,
                            textFloor,
                        )
                    }
                }

                val inactiveSpec = resolveThemedIconButtonSurfaceSpec(
                    look = look,
                    colorScheme = scheme,
                    colors = transparentColors,
                    shape = containerStyle.shape,
                    cornerSmall = pack.cornerSmall,
                    enabled = true,
                    isPressed = false,
                    glassEnabled = true,
                    frostedMode = FrostedControlSurfaceMode.NONE,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                assertEquals("$tag inactive transparent button must route to NONE", ThemedIconButtonSurfaceKind.NONE, inactiveSpec.kind)
            }
        }
    }

    @Test
    fun m3ExpressivePillShapesRouteThroughLookResolverTokensAndKeepSoftDragHandleFullPill() {
        val palette = Palettes.ALL.first()
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        val m3Scheme = buildLinkpointColorScheme(palette, m3Pack)
        val m3Extra = buildLinkpointExtraColors(palette, m3Pack)
        val m3Look = LookResolver.resolve(m3Pack, m3Scheme, m3Extra)

        // M3 Expressive slider thumb routes through resolved.controlThumbShape (CircleShape -> full vertical pill)
        assertEquals(SliderThumbStyle.M3_EXPRESSIVE_BAR, m3Look.controlProfile.sliderThumbStyle)
        assertEquals(CircleShape, LookResolver.controlThumbShapeFor(m3Pack))
        assertEquals(CircleShape, m3Look.controlThumbShape)

        // M3 Expressive panel badge and sheet drag handle route through resolved.badgeShape
        assertEquals(RoundedCornerShape(999.dp), LookResolver.badgeShapeFor(m3Pack))
        assertEquals(RoundedCornerShape(999.dp), m3Look.badgeShape)
        assertEquals(SheetDragHandleStyle.ROUNDED_PILL, sheetDragHandleStyleFor(m3Pack))
        assertEquals(
            m3Look.badgeShape,
            sheetDragHandleShapeFor(SheetDragHandleStyle.ROUNDED_PILL, m3Look),
        )

        // Every pack using SheetDragHandleStyle.ROUNDED_PILL (including CardStyle.SOFT) must resolve
        // a RoundedCornerShape with corner radius >= 2.dp (full pill on a 4.dp tall drag handle).
        val handleSize = Size(36f, 4f)
        val density = Density(1f)
        var softRoundedPillCount = 0
        for (pack in LayoutPacks.ALL) {
            if (sheetDragHandleStyleFor(pack) != SheetDragHandleStyle.ROUNDED_PILL) continue
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val handleShape = sheetDragHandleShapeFor(SheetDragHandleStyle.ROUNDED_PILL, look)
            assertEquals("${pack.key} ROUNDED_PILL handle must use resolved.badgeShape", look.badgeShape, handleShape)
            assertTrue(
                "${pack.key} ROUNDED_PILL handle shape must be RoundedCornerShape (was $handleShape)",
                handleShape is RoundedCornerShape,
            )
            val rounded = handleShape as RoundedCornerShape
            val topStartPx = rounded.topStart.toPx(handleSize, density)
            assertTrue(
                "${pack.key} ROUNDED_PILL handle corner radius ($topStartPx) must be >= 2.0px for a 4.dp tall full pill",
                topStartPx >= 2f,
            )
            if (pack.look.card == CardStyle.SOFT) {
                softRoundedPillCount++
                assertTrue(
                    "${pack.key} CardStyle.SOFT badgeShape corner radius ($topStartPx) must be >= 6.0px",
                    topStartPx >= 6f,
                )
            }
        }
        assertTrue("Expected at least one CardStyle.SOFT pack using ROUNDED_PILL", softRoundedPillCount > 0)
    }

    @Test
    fun everySharpCornerPackAvoidsCircleRadioExceptWin95AndNeverUsesRoundedPillDragHandle() {
        assertEquals(21, LayoutPacks.ALL.size)

        // Explicit canonical expectations for the sharp packs fixed in LookResolver.radioShapeFor
        assertEquals(RectangleShape, LookResolver.radioShapeFor(LayoutPacks.METRO))
        assertEquals(CircleShape, LookResolver.radioShapeFor(LayoutPacks.WINAMP))
        assertEquals(RoundedCornerShape(2.dp), LookResolver.radioShapeFor(LayoutPacks.PIP_BOY))
        assertEquals(CircleShape, LookResolver.radioShapeFor(LayoutPacks.WIN95))

        // Press (BOTTOM_EDITORIAL) keeps micro-radius sheet corners while using a SHARP_BAR drag handle
        assertTrue(sheetTopShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertTrue(sheetLeadingEdgeShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertEquals(SheetDragHandleStyle.SHARP_BAR, sheetDragHandleStyleFor(LayoutPacks.PRESS))

        val sharpPacks = LayoutPacks.ALL.filter { it.cornerProfile == CornerProfile.SHARP || it.isSharpCorners }
        assertTrue("Expected sharp layout packs", sharpPacks.isNotEmpty())
        val allowedSharpDragHandles = setOf(
            SheetDragHandleStyle.SHARP_BAR,
            SheetDragHandleStyle.TERMINAL_RULE,
            SheetDragHandleStyle.CHAMFERED_BAR,
            SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE,
            SheetDragHandleStyle.ART_DECO_STEPPED_RULE,
        )

        for (pack in sharpPacks) {
            val radioShape = LookResolver.radioShapeFor(pack)
            if (pack.navChrome == NavChrome.WIN95_CLASSIC || pack.navChrome == NavChrome.WINAMP_CLASSIC) {
                assertEquals(
                    "${pack.navChrome} preserves intentional retro circular radio well",
                    CircleShape,
                    radioShape,
                )
            } else {
                assertTrue(
                    "Sharp pack ${pack.key} (${pack.navChrome}) must never resolve radioShapeFor to CircleShape",
                    radioShape != CircleShape,
                )
            }

            val handleStyle = sheetDragHandleStyleFor(pack)
            assertTrue(
                "Sharp pack ${pack.key} must never use ROUNDED_PILL drag handle (was $handleStyle)",
                handleStyle != SheetDragHandleStyle.ROUNDED_PILL && handleStyle in allowedSharpDragHandles,
            )
        }
    }

    @Test
    fun terminalWireframePackMatchesCanonicalTokensGeometryAndTightDefaultTypography() {
        val pack = LayoutPacks.TERMINAL
        val canonical = CanonicalLayoutPacks.TERMINAL
        assertEquals(CanonicalLayoutPacks.TERMINAL, LayoutPacks.TERMINAL)
        assertEquals("terminal", pack.key)
        assertEquals(NavChrome.BOTTOM_TERMINAL, pack.navChrome)
        assertEquals(1.dp, pack.borderWidth)
        assertEquals(4.dp, pack.cornerSmall)
        assertEquals(4.dp, pack.cornerMedium)
        assertTrue("TERMINAL must keep uppercaseHeaders enabled", pack.uppercaseHeaders)
        assertEquals(PackFontRegistry.JETBRAINS_MONO, pack.displayFontFamily)
        assertEquals(PackFontRegistry.JETBRAINS_MONO, pack.bodyFontFamily)

        val desktopAdaptation = pack.desktopAdaptation
        assertEquals(DesktopCornerStyle.SHARP, desktopAdaptation.windowChrome.cornerStyle)
        assertEquals(4.dp, desktopAdaptation.windowChrome.panelRadius)
        assertEquals(canonical.desktopAdaptation.windowChrome.shadow, desktopAdaptation.windowChrome.shadow)
        assertTrue("TERMINAL windowChrome shadow must be enabled", desktopAdaptation.windowChrome.shadow.enabled)
        assertEquals(Color(0x99000000), desktopAdaptation.windowChrome.shadow.color)
        assertEquals(canonical.desktopAdaptation.menuBar.dropdownShadow, desktopAdaptation.menuBar.dropdownShadow)
        assertTrue("TERMINAL menuBar dropdownShadow must be enabled", desktopAdaptation.menuBar.dropdownShadow.enabled)
        assertEquals(Color(0x99000000), desktopAdaptation.menuBar.dropdownShadow.color)
        assertEquals(canonical.desktopAdaptation.cameraHud.shadow, desktopAdaptation.cameraHud.shadow)
        assertTrue("TERMINAL cameraHud shadow must be enabled", desktopAdaptation.cameraHud.shadow.enabled)
        assertEquals(Color(0x80000000), desktopAdaptation.cameraHud.shadow.color)

        val geometry = LpLayoutModel.geometryFor(pack.key)
        assertEquals(12, geometry.minMetadataDp)

        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val resolved = LookResolver.resolve(pack, scheme, extra)
        assertEquals(canonical.desktopAdaptation, resolved.desktopAdaptation)
        assertTrue("TERMINAL keeps flat wireframe overlay chrome contract", resolved.flatOverlayChrome)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val floaterChrome = resolved.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                val tag = "TERMINAL active=$isActive shaded=$isShaded"
                assertEquals("$tag cornerStyle must be SHARP", DesktopCornerStyle.SHARP, floaterChrome.cornerStyle)
                assertEquals("$tag panelRadius must stay 4.dp", 4.dp, floaterChrome.panelRadius)
                assertEquals("$tag bottomCornerRadius must stay 4.dp", 4.dp, floaterChrome.bottomCornerRadius)
                assertEquals("$tag shape must preserve 4.dp corners", RoundedCornerShape(4.dp), floaterChrome.shape)
                assertEquals("$tag borderWidth must stay 1.dp", 1.dp, floaterChrome.borderWidth)
            }
        }

        val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(desktopAdaptation = resolved.desktopAdaptation)
        assertEquals(canonical.desktopAdaptation.menuBar.dropdownShadow, menuBarChrome.dropdownShadow)
        assertTrue("TERMINAL menuBar dropdownShadow must be enabled", menuBarChrome.dropdownShadow.enabled)
        assertEquals(Color(0x99000000), menuBarChrome.dropdownShadow.color)
        assertTrue("TERMINAL menuBar dropdownShadowElevation must be > 0.dp", menuBarChrome.dropdownShadowElevation > 0.dp)

        val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(desktopAdaptation = resolved.desktopAdaptation)
        assertEquals(canonical.desktopAdaptation.cameraHud.shadow, cameraHudChrome.shadow)
        assertTrue("TERMINAL cameraHud shadow must be enabled", cameraHudChrome.shadow.enabled)
        assertEquals(Color(0x80000000), cameraHudChrome.shadow.color)
        assertTrue("TERMINAL cameraHud shadowElevation must be > 0.dp", cameraHudChrome.shadowElevation > 0.dp)
        assertEquals(PreviewCardChrome.SWISS_HAIRLINE, resolved.previewCardChrome)
        assertNotEquals(PreviewCardChrome.CRT_TERMINAL, resolved.previewCardChrome)
        assertEquals(1.dp, resolved.cardBorder?.width)
        assertEquals(resolved.cardBorder, previewCardBorder(resolved, scheme, pack))
        assertEquals(1.dp, previewCardBorder(resolved, scheme, pack)?.width)
        assertEquals(0.dp, previewCardTopRuleWidth(resolved))
        assertEquals(RoundedCornerShape(4.dp), resolved.radioShape)
        assertEquals(9.dp, resolved.densityTokens.listSpacing)
        assertEquals(9.dp, resolved.listSpacing)
        assertEquals(2.dp, resolveSegmentedBlockCornerRadius(resolved))
        assertTrue("TERMINAL must use wireframe HUD chrome", LookResolver.usesWireframeHudChrome(pack))
        assertEquals(1.dp, resolved.hudChipActiveBorderWidth)
        assertEquals(1.dp, LookResolver.hudChipActiveCueThicknessFor(pack.navChrome))
        assertEquals(1.dp, resolved.hudOverlayBorderWidth)
        assertEquals(RoundedCornerShape(2.dp), resolved.hudStatusIndicatorShape)
        assertEquals(0.88f, resolved.hudChipInactiveAlpha, 0.0001f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, resolved.hudOverlaySurfaceAlpha, 0.0001f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, resolved.hudMacroStripSurfaceAlpha, 0.0001f)
        assertEquals(0.9.sp, resolved.hudChipLabelLetterSpacing)

        val pipBoyResolved = LookResolver.resolve(
            LayoutPacks.PIP_BOY,
            buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY),
            buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY),
        )
        assertEquals(PreviewCardChrome.CRT_TERMINAL, pipBoyResolved.previewCardChrome)
        assertEquals(RoundedCornerShape(2.dp), pipBoyResolved.radioShape)
        assertEquals(10.dp, pipBoyResolved.densityTokens.listSpacing)
        assertEquals(10.dp, pipBoyResolved.listSpacing)
        assertEquals(0.dp, resolveSegmentedBlockCornerRadius(pipBoyResolved))
        assertEquals(1.5.dp, pipBoyResolved.controlBorderWidth)
        assertFalse("PIP_BOY must not use flat wireframe HUD chrome", LookResolver.usesWireframeHudChrome(LayoutPacks.PIP_BOY))
        assertEquals(2.dp, pipBoyResolved.hudChipActiveBorderWidth)
        assertEquals(2.dp, LookResolver.hudChipActiveCueThicknessFor(LayoutPacks.PIP_BOY.navChrome))
        assertEquals(1.5.dp, pipBoyResolved.hudOverlayBorderWidth)
        assertEquals(RoundedCornerShape(2.dp), pipBoyResolved.hudStatusIndicatorShape)

        val defaultType = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
        val materialDefault = Typography()
        assertTrue(
            "TERMINAL default titleMedium lineHeight (${defaultType.titleMedium.lineHeight}) must be tighter than M3 default (${materialDefault.titleMedium.lineHeight})",
            defaultType.titleMedium.lineHeight.value < materialDefault.titleMedium.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default titleSmall lineHeight (${defaultType.titleSmall.lineHeight}) must be tighter than M3 default (${materialDefault.titleSmall.lineHeight})",
            defaultType.titleSmall.lineHeight.value < materialDefault.titleSmall.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default bodyLarge lineHeight (${defaultType.bodyLarge.lineHeight}) must be tighter than M3 default (${materialDefault.bodyLarge.lineHeight})",
            defaultType.bodyLarge.lineHeight.value < materialDefault.bodyLarge.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default bodyMedium lineHeight (${defaultType.bodyMedium.lineHeight}) must be tighter than M3 default (${materialDefault.bodyMedium.lineHeight})",
            defaultType.bodyMedium.lineHeight.value < materialDefault.bodyMedium.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default labelLarge lineHeight (${defaultType.labelLarge.lineHeight}) must be tighter than M3 default (${materialDefault.labelLarge.lineHeight})",
            defaultType.labelLarge.lineHeight.value < materialDefault.labelLarge.lineHeight.value,
        )
        assertEquals(20.sp, defaultType.titleMedium.lineHeight)
        assertEquals(18.sp, defaultType.titleSmall.lineHeight)
        assertEquals(20.sp, defaultType.bodyLarge.lineHeight)
        assertEquals(18.sp, defaultType.bodyMedium.lineHeight)
        assertEquals(18.sp, defaultType.labelLarge.lineHeight)
        assertEquals(12.sp, defaultType.labelSmall.fontSize)
        assertEquals(
            clampMetadataLineHeight(
                materialDefault.labelSmall.fontSize,
                14.sp,
                geometry.minMetadataDp,
            ),
            defaultType.labelSmall.lineHeight,
        )
    }

    @Test
    fun cardStyleRuleAndQuietHairlinesPaddingAndPreviewChromeMatchContract() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val explicitBorder = BorderStroke(2.dp, scheme.primary)

                // 1. ThemedSurface hairline rule contract
                val defaultCardRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = null,
                    colorScheme = scheme,
                )
                val expectedTop = if (pack.look.card == CardStyle.RULE) 1.dp else 0.dp
                val expectedBottom = if (pack.look.card == CardStyle.QUIET) 1.dp else 0.dp
                assertEquals("$tag ThemedSurface(CARD) topRuleWidth", expectedTop, defaultCardRule.topRuleWidth)
                assertEquals("$tag ThemedSurface(CARD) bottomRuleWidth", expectedBottom, defaultCardRule.bottomRuleWidth)
                if (expectedTop > 0.dp || expectedBottom > 0.dp) {
                    assertEquals("$tag ThemedSurface(CARD) default ruleColor", look.headerDividerColor, defaultCardRule.ruleColor)
                    assertMinContrast(
                        "$tag ThemedSurface(CARD) default ruleColor vs cardContrastSurface",
                        defaultCardRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // borderColor tints the hairline rule with WCAG AA chrome contrast
                val tintedSurfaceRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = scheme.error,
                    colorScheme = scheme,
                )
                if (expectedTop > 0.dp || expectedBottom > 0.dp) {
                    assertMinContrast(
                        "$tag ThemedSurface(CARD) tinted ruleColor vs cardContrastSurface",
                        tintedSurfaceRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // SolidColor explicit border routes to top/bottom rule in CardStyle.RULE and CardStyle.QUIET; opt-out and other layouts suppress rules
                val expectsRuleRouting = pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET
                assertEquals(
                    "$tag shouldRouteExplicitCardBorderToRule with allowRuleBorderRouting=true",
                    expectsRuleRouting,
                    shouldRouteExplicitCardBorderToRule(
                        look = look,
                        useDefaultBorder = true,
                        border = explicitBorder,
                        allowRuleBorderRouting = true,
                    ),
                )
                assertFalse(
                    "$tag shouldRouteExplicitCardBorderToRule with allowRuleBorderRouting=false",
                    shouldRouteExplicitCardBorderToRule(
                        look = look,
                        useDefaultBorder = true,
                        border = explicitBorder,
                        allowRuleBorderRouting = false,
                    ),
                )
                val withExplicitBorder = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = null,
                    colorScheme = scheme,
                )
                if (expectsRuleRouting) {
                    assertEquals(expectedTop, withExplicitBorder.topRuleWidth)
                    assertEquals(expectedBottom, withExplicitBorder.bottomRuleWidth)
                    assertMinContrast(
                        "$tag ThemedSurface(CARD) routed explicit border ruleColor vs cardContrastSurface",
                        withExplicitBorder.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                } else {
                    assertEquals(0.dp, withExplicitBorder.topRuleWidth)
                    assertEquals(0.dp, withExplicitBorder.bottomRuleWidth)
                }

                val withExplicitBorderOptOut = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = null,
                    colorScheme = scheme,
                    allowRuleBorderRouting = false,
                )
                assertEquals(0.dp, withExplicitBorderOptOut.topRuleWidth)
                assertEquals(0.dp, withExplicitBorderOptOut.bottomRuleWidth)

                val withoutDefaultBorder = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = false,
                    border = null,
                    borderColor = null,
                    colorScheme = scheme,
                )
                assertEquals(0.dp, withoutDefaultBorder.topRuleWidth)
                assertEquals(0.dp, withoutDefaultBorder.bottomRuleWidth)

                // 1b. borderColor routing on ThemedSurface & ThemedCard surface policies
                val isRuleCard = expectedTop > 0.dp || expectedBottom > 0.dp
                val expectedTintedStroke = look.borderStroke(scheme.error)
                val (tintedCardStyle, tintedCardSurfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val directTintedCardStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = ThemedSurfaceRole.CARD,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val tintedThemedCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val suppressesCardBorderColor = isRuleCard || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)
                if (pack.look.card == CardStyle.FLAT && !look.highContrast) {
                    // Plain surfaces retain explicit strokes. ThemedCard routes them to its accent bar.
                    assertNotNull("$tag FLAT surface keeps its tinted stroke", tintedCardStyle.border)
                    assertEquals(tintedCardStyle.border, tintedCardSurfacePolicy.surfaceBorder)
                    assertEquals(tintedCardStyle.border, directTintedCardStyle.border)
                    assertNull(tintedThemedCardPolicy.surfaceBorder)
                } else if (suppressesCardBorderColor) {
                    assertNull("$tag ThemedSurface(CARD) with borderColor must omit 4-sided style border", tintedCardStyle.border)
                    assertNull("$tag ThemedSurface(CARD) with borderColor must omit 4-sided surfaceBorder", tintedCardSurfacePolicy.surfaceBorder)
                    assertNull("$tag resolveThemedSurfaceStyle(CARD) with borderColor must omit 4-sided border", directTintedCardStyle.border)
                    assertNull("$tag ThemedCard with borderColor must omit 4-sided surfaceBorder", tintedThemedCardPolicy.surfaceBorder)
                } else {
                    assertEquals("$tag non-rule/flat ThemedSurface(CARD) must preserve borderColor stroke", expectedTintedStroke, tintedCardStyle.border)
                    assertEquals("$tag non-rule/flat ThemedSurface(CARD) must preserve surfaceBorder", expectedTintedStroke, tintedCardSurfacePolicy.surfaceBorder)
                    assertEquals("$tag non-rule/flat resolveThemedSurfaceStyle(CARD) must preserve borderColor stroke", expectedTintedStroke, directTintedCardStyle.border)
                    assertEquals("$tag non-rule/flat ThemedCard must preserve borderColor stroke", expectedTintedStroke, tintedThemedCardPolicy.surfaceBorder)
                }

                // SolidColor explicit border routes/suppresses in CardStyle.RULE, CardStyle.QUIET, and CardStyle.FLAT unless allowRuleBorderRouting = false; others preserve 4-sided border
                val (_, explicitCardSurfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                val explicitThemedCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                if (pack.look.card == CardStyle.FLAT && !look.highContrast) {
                    assertEquals(explicitBorder.width, explicitCardSurfacePolicy.surfaceBorder?.width)
                    assertTrue(explicitCardSurfacePolicy.surfaceBorder?.brush is SolidColor)
                    assertNull(explicitThemedCardPolicy.surfaceBorder)
                } else if (isRuleCard || pack.look.card == CardStyle.FLAT || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                    assertNull("$tag ${pack.look.card} ThemedSurface(CARD) must suppress SolidColor explicit border", explicitCardSurfacePolicy.surfaceBorder)
                    assertNull("$tag ${pack.look.card} ThemedCard must suppress SolidColor explicit border", explicitThemedCardPolicy.surfaceBorder)
                } else {
                    assertEquals("$tag non-RULE/QUIET/FLAT ThemedSurface(CARD) must preserve explicit border", explicitBorder, explicitCardSurfacePolicy.surfaceBorder)
                    assertEquals("$tag non-RULE/QUIET/FLAT ThemedCard must preserve explicit border", explicitBorder, explicitThemedCardPolicy.surfaceBorder)
                }

                val (_, explicitOptOutSurfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                val explicitOptOutCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                assertEquals("$tag ThemedSurface(CARD) with allowRuleBorderRouting=false must preserve explicit border", explicitBorder, explicitOptOutSurfacePolicy.surfaceBorder)
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false must preserve explicit border", explicitBorder, explicitOptOutCardPolicy.surfaceBorder)

                val tileRule = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.TILE,
                    useDefaultBorder = true,
                    border = null,
                    borderColor = null,
                    colorScheme = scheme,
                )
                assertEquals("$tag TILE topRuleWidth", expectedTop, tileRule.topRuleWidth)
                assertEquals("$tag TILE bottomRuleWidth", expectedBottom, tileRule.bottomRuleWidth)
                if (pack.look.card == CardStyle.RULE) {
                    assertEquals("$tag CardStyle.RULE tileSurface must be transparent", Color.Transparent, look.tileSurface)
                    val highContrastLook = LookResolver.resolve(pack, scheme, extra, highContrast = true)
                    assertEquals(
                        "$tag CardStyle.RULE highContrast tileSurface must be opaque surface",
                        scheme.surface.copy(alpha = 1f),
                        highContrastLook.tileSurface,
                    )
                }

                val (tileStyle, tilePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.TILE,
                    borderColor = scheme.error,
                    useDefaultBorder = true,
                )
                if (isRuleCard || (pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                    assertNull("$tag ${pack.look.card} TILE must omit 4-sided borderColor stroke", tileStyle.border)
                    assertNull("$tag ${pack.look.card} TILE must omit 4-sided surfaceBorder", tilePolicy.surfaceBorder)
                } else {
                    assertEquals("$tag TILE must preserve 4-sided borderColor stroke", expectedTintedStroke, tileStyle.border)
                    assertEquals("$tag TILE must preserve 4-sided surfaceBorder", expectedTintedStroke, tilePolicy.surfaceBorder)
                }

                for (nonCardRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                    val nonCardRule = resolveThemedSurfaceRuleStyle(
                        look = look,
                        role = nonCardRole,
                        useDefaultBorder = true,
                        border = null,
                        borderColor = null,
                        colorScheme = scheme,
                    )
                    assertEquals("$tag $nonCardRole must not draw top rule", 0.dp, nonCardRule.topRuleWidth)
                    assertEquals("$tag $nonCardRole must not draw bottom rule", 0.dp, nonCardRule.bottomRuleWidth)

                    val (nonCardStyle, nonCardPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = false,
                        role = nonCardRole,
                        borderColor = scheme.error,
                        useDefaultBorder = true,
                    )
                    if ((nonCardRole != ThemedSurfaceRole.VIEWPORT_OVERLAY && pack.look.card == CardStyle.TONAL && !look.highContrast) || LookResolver.isSharpBevel(look)) {
                        assertNull("$tag ${pack.look.card} $nonCardRole must omit 4-sided borderColor stroke", nonCardStyle.border)
                        assertNull("$tag ${pack.look.card} $nonCardRole must omit 4-sided surfaceBorder", nonCardPolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag $nonCardRole must preserve 4-sided borderColor stroke", expectedTintedStroke, nonCardStyle.border)
                        val frameOwnsBorder = nonCardRole == ThemedSurfaceRole.VIEWPORT_OVERLAY &&
                            look.toolPanelChrome.frameOwnsOuterBorder &&
                            look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME
                        if (frameOwnsBorder) {
                            assertNull("$tag tactical frame must not draw a second border", nonCardPolicy.surfaceBorder)
                        } else {
                            assertEquals("$tag $nonCardRole must preserve 4-sided surfaceBorder", expectedTintedStroke, nonCardPolicy.surfaceBorder)
                        }
                    }
                }

                // 2. ThemedCard accentBarColor / borderColor tint, WCAG AA chrome contrast & suppression
                val defaultThemedCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    colorScheme = scheme,
                )
                assertEquals("$tag ThemedCard default topRuleWidth", expectedTop, defaultThemedCardRule.topRuleWidth)
                assertEquals("$tag ThemedCard default bottomRuleWidth", expectedBottom, defaultThemedCardRule.bottomRuleWidth)

                val accentedCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                )
                val borderTintedCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    colorScheme = scheme,
                    borderColor = scheme.error,
                )
                val accentOverridesBorderRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.primary,
                    colorScheme = scheme,
                    borderColor = scheme.error,
                )
                val transparentBorderCardRule = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = null,
                    colorScheme = scheme,
                    borderColor = Color.Transparent,
                )
                if (isRuleCard) {
                    assertEquals("$tag ThemedCard default ruleColor", look.headerDividerColor, defaultThemedCardRule.ruleColor)
                    assertEquals("$tag ThemedCard transparent borderColor falls back to headerDividerColor", look.headerDividerColor, transparentBorderCardRule.ruleColor)
                    assertMinContrast(
                        "$tag ThemedCard accented ruleColor vs cardContrastSurface",
                        accentedCardRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    val expectedAccentedColor = ColorContrast.ensureMinContrast(
                        scheme.error,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertEquals("$tag ThemedCard accented ruleColor", expectedAccentedColor, accentedCardRule.ruleColor)
                    assertEquals("$tag ThemedCard borderColor-tinted ruleColor", expectedAccentedColor, borderTintedCardRule.ruleColor)
                    assertMinContrast(
                        "$tag ThemedCard borderColor-tinted ruleColor vs cardContrastSurface",
                        borderTintedCardRule.ruleColor,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    val expectedPrimaryTint = ColorContrast.ensureMinContrast(
                        scheme.primary,
                        look.cardContrastSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertEquals("$tag ThemedCard accentBarColor takes precedence over borderColor", expectedPrimaryTint, accentOverridesBorderRule.ruleColor)
                } else {
                    assertEquals("$tag non-rule ThemedCard default ruleColor must be transparent", Color.Transparent, defaultThemedCardRule.ruleColor)
                    assertEquals("$tag non-rule ThemedCard accented ruleColor must be transparent", Color.Transparent, accentedCardRule.ruleColor)
                    assertEquals("$tag non-rule ThemedCard borderColor ruleColor must be transparent", Color.Transparent, borderTintedCardRule.ruleColor)
                }

                val themedCardWithExplicitBorder = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = scheme.error,
                )
                if (isRuleCard) {
                    assertEquals("$tag ${pack.look.card} ThemedCard routes SolidColor border to expected top rule", expectedTop, themedCardWithExplicitBorder.topRuleWidth)
                    assertEquals("$tag ${pack.look.card} ThemedCard routes SolidColor border to expected bottom rule", expectedBottom, themedCardWithExplicitBorder.bottomRuleWidth)
                    assertEquals(
                        "$tag ${pack.look.card} ThemedCard accentBarColor takes precedence over routed explicit border",
                        ColorContrast.ensureMinContrast(scheme.error, look.cardContrastSurface, ColorContrast.WCAG_AA_CHROME),
                        themedCardWithExplicitBorder.ruleColor,
                    )
                } else {
                    assertEquals("$tag non-RULE/QUIET ThemedCard with explicit border suppresses top rule", 0.dp, themedCardWithExplicitBorder.topRuleWidth)
                    assertEquals("$tag non-RULE/QUIET ThemedCard with explicit border suppresses bottom rule", 0.dp, themedCardWithExplicitBorder.bottomRuleWidth)
                    assertEquals("$tag non-RULE/QUIET ThemedCard with explicit border clears ruleColor", Color.Transparent, themedCardWithExplicitBorder.ruleColor)
                }

                val themedCardWithExplicitBorderOptOut = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                    useDefaultBorder = true,
                    border = explicitBorder,
                    borderColor = scheme.error,
                    allowRuleBorderRouting = false,
                )
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false suppresses top rule", 0.dp, themedCardWithExplicitBorderOptOut.topRuleWidth)
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false suppresses bottom rule", 0.dp, themedCardWithExplicitBorderOptOut.bottomRuleWidth)
                assertEquals("$tag ThemedCard with allowRuleBorderRouting=false clears ruleColor", Color.Transparent, themedCardWithExplicitBorderOptOut.ruleColor)

                val themedCardWithoutDefaultBorder = resolveThemedCardRuleStyle(
                    look = look,
                    accentBarColor = scheme.error,
                    colorScheme = scheme,
                    useDefaultBorder = false,
                    border = null,
                    borderColor = scheme.error,
                )
                assertEquals("$tag ThemedCard with useDefaultBorder=false suppresses top rule", 0.dp, themedCardWithoutDefaultBorder.topRuleWidth)
                assertEquals("$tag ThemedCard with useDefaultBorder=false suppresses bottom rule", 0.dp, themedCardWithoutDefaultBorder.bottomRuleWidth)
                assertEquals("$tag ThemedCard with useDefaultBorder=false clears ruleColor", Color.Transparent, themedCardWithoutDefaultBorder.ruleColor)

                // 3. ThemedCard default contentPadding, horizontal padding, and neutral fill normalization
                // in CardStyle.RULE and CardStyle.QUIET vs other card styles under both standard and high contrast
                val explicitPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                for (highContrast in listOf(false, true)) {
                    val modeTag = "$tag[hc=$highContrast]"
                    val modeScheme = if (highContrast) {
                        buildLinkpointColorScheme(palette, pack, highContrast = true)
                    } else {
                        scheme
                    }
                    val modeExtra = if (highContrast) {
                        buildLinkpointExtraColors(palette, pack, modeScheme, highContrast = true)
                    } else {
                        extra
                    }
                    val modeLook = if (highContrast) {
                        LookResolver.resolve(pack, modeScheme, modeExtra, highContrast = true)
                    } else {
                        look
                    }
                    val defaultHorizontal = modeLook.densityTokens.cardPadding
                    val resolvedPadding = resolveThemedCardContentPadding(look = modeLook, contentPadding = null)
                    val resolvedHorizontal = resolveThemedCardHorizontalPadding(
                        look = modeLook,
                        defaultHorizontal = defaultHorizontal,
                    )
                    when (pack.look.card) {
                        CardStyle.RULE -> {
                            if (highContrast) {
                                assertEquals(
                                    "$modeTag CardStyle.RULE high-contrast cardSurface must stay opaque",
                                    modeScheme.surface.copy(alpha = 1f),
                                    modeLook.cardSurface,
                                )
                            }
                            assertEquals(2.dp, resolvedPadding.calculateStartPadding(LayoutDirection.Ltr))
                            assertEquals(2.dp, resolvedPadding.calculateEndPadding(LayoutDirection.Ltr))
                            assertEquals(
                                modeLook.densityTokens.cardContentPadding.calculateTopPadding(),
                                resolvedPadding.calculateTopPadding(),
                            )
                            assertEquals(
                                modeLook.densityTokens.cardContentPadding.calculateBottomPadding(),
                                resolvedPadding.calculateBottomPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE resolveThemedCardHorizontalPadding must preserve defaultHorizontal",
                                defaultHorizontal,
                                resolvedHorizontal,
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE semantic card fill must keep density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding,
                                resolveThemedCardContentPadding(
                                    look = modeLook,
                                    contentPadding = null,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE neutral CARD fill must normalize to cardSurface",
                                modeLook.cardSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.surfaceContainerLow,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE neutral TILE fill must normalize to tileSurface",
                                modeLook.tileSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = modeScheme.surfaceContainerLow,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.RULE semantic CARD fill must stay unchanged",
                                modeScheme.errorContainer,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                        }

                        CardStyle.QUIET -> {
                            if (highContrast) {
                                assertEquals(
                                    "$modeTag CardStyle.QUIET high-contrast cardSurface must stay opaque",
                                    modeScheme.surface.copy(alpha = 1f),
                                    modeLook.cardSurface,
                                )
                            }
                            assertEquals(
                                "$modeTag CardStyle.QUIET default start padding must be flush 0.dp",
                                0.dp,
                                resolvedPadding.calculateStartPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default end padding must be flush 0.dp",
                                0.dp,
                                resolvedPadding.calculateEndPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default top padding must be 4.dp",
                                4.dp,
                                resolvedPadding.calculateTopPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default bottom padding must match density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding.calculateBottomPadding(),
                                resolvedPadding.calculateBottomPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET default horizontal padding must be flush 0.dp",
                                0.dp,
                                resolvedHorizontal,
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET semantic horizontal padding must preserve defaultHorizontal",
                                defaultHorizontal,
                                resolveThemedCardHorizontalPadding(
                                    look = modeLook,
                                    defaultHorizontal = defaultHorizontal,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                            val zeroAlphaPadding = resolveThemedCardContentPadding(
                                look = modeLook,
                                contentPadding = null,
                                containerColor = modeScheme.primary.copy(alpha = 0f),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET zero-alpha start padding must be flush 0.dp",
                                0.dp,
                                zeroAlphaPadding.calculateStartPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET zero-alpha end padding must be flush 0.dp",
                                0.dp,
                                zeroAlphaPadding.calculateEndPadding(LayoutDirection.Ltr),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET zero-alpha top padding must be 4.dp",
                                4.dp,
                                zeroAlphaPadding.calculateTopPadding(),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET opaque filled card must keep density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding,
                                resolveThemedCardContentPadding(
                                    look = modeLook,
                                    contentPadding = null,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET translucent filled card must keep density cardContentPadding",
                                modeLook.densityTokens.cardContentPadding,
                                resolveThemedCardContentPadding(
                                    look = modeLook,
                                    contentPadding = null,
                                    containerColor = modeScheme.primaryContainer.copy(alpha = 0.35f),
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET neutral CARD fill must normalize to cardSurface",
                                modeLook.cardSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.surfaceContainerLow,
                                ),
                            )
                            assertEquals(
                                if (highContrast) {
                                    "$modeTag CardStyle.QUIET high-contrast neutral TILE fill must stay excluded from card normalization"
                                } else {
                                    "$modeTag CardStyle.QUIET standard neutral TILE fill must normalize to transparent tileSurface"
                                },
                                if (highContrast) modeScheme.surfaceContainerHigh else modeLook.tileSurface,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = modeScheme.surfaceContainerHigh,
                                ),
                            )
                            assertEquals(
                                "$modeTag CardStyle.QUIET semantic CARD fill must stay unchanged",
                                modeScheme.errorContainer,
                                resolveThemedSurfaceContainerColor(
                                    look = modeLook,
                                    colorScheme = modeScheme,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = modeScheme.errorContainer,
                                ),
                            )
                        }

                        else -> {
                            assertEquals(
                                "$modeTag non-RULE/non-QUIET card padding must stay unchanged",
                                modeLook.densityTokens.cardContentPadding,
                                resolvedPadding,
                            )
                            assertEquals(
                                "$modeTag non-RULE/non-QUIET horizontal padding must stay unchanged",
                                defaultHorizontal,
                                resolvedHorizontal,
                            )
                        }
                    }
                    assertEquals(
                        "$modeTag explicit contentPadding override must be preserved",
                        explicitPadding,
                        resolveThemedCardContentPadding(look = modeLook, contentPadding = explicitPadding),
                    )
                }

                // 4. AppearancePicker previewCardBorder and previewCardTopRuleWidth
                val previewBorder = previewCardBorder(look, scheme, pack)
                val previewTopRule = previewCardTopRuleWidth(look)
                if (look.previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE) {
                    assertEquals(
                        "$tag SWISS_HAIRLINE preview border must honor ResolvedLook.cardBorder",
                        look.cardBorder,
                        previewBorder,
                    )
                    assertEquals(
                        "$tag SWISS_HAIRLINE preview top rule must honor ResolvedLook.cardTopRuleWidth",
                        look.cardTopRuleWidth,
                        previewTopRule,
                    )
                    when (pack.look.card) {
                        CardStyle.RULE -> {
                            assertNull("$tag SWISS_HAIRLINE CardStyle.RULE preview must not draw 4-sided border", previewBorder)
                            assertEquals("$tag SWISS_HAIRLINE CardStyle.RULE preview must draw 1dp top rule", 1.dp, previewTopRule)
                        }

                        CardStyle.QUIET -> {
                            assertNull("$tag SWISS_HAIRLINE CardStyle.QUIET preview must not draw 4-sided border", previewBorder)
                            assertEquals("$tag SWISS_HAIRLINE CardStyle.QUIET preview must have 0dp top rule", 0.dp, previewTopRule)
                        }

                        CardStyle.BOX -> {
                            assertEquals(
                                "$tag SWISS_HAIRLINE CardStyle.BOX preview must draw 1dp wireframe border",
                                1.dp,
                                previewBorder?.width,
                            )
                            assertEquals("$tag SWISS_HAIRLINE CardStyle.BOX preview must have 0dp top rule", 0.dp, previewTopRule)
                        }

                        else -> Unit
                    }
                } else {
                    assertEquals("$tag non-SWISS_HAIRLINE preview must have 0dp top rule", 0.dp, previewTopRule)
                }
                if (look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS) {
                    assertNull(
                        "$tag FRUTIGER_AERO_GLOSS preview must suppress duplicate surface border with glass enabled",
                        previewCardBorder(look, scheme, pack, glassEnabled = true),
                    )
                    assertNull(
                        "$tag FRUTIGER_AERO_GLOSS preview must suppress duplicate surface border with glass disabled",
                        previewCardBorder(look, scheme, pack, glassEnabled = false),
                    )
                }
            }
        }
    }

    @Test
    fun moreHubChromeConfigResolvesSwissTopHairlineRuleAndOmitsRulesForNonRulePacks() {
        val samplePalettes = listOf(Palettes.byKey("ink"), Palettes.ALL.first(), Palettes.ALL.last()).distinctBy { it.key }
        for (palette in samplePalettes) {
            for (pack in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val tag = "${palette.key}/${pack.key}"

                for (glassEnabled in listOf(true, false)) {
                    val config = resolveMoreHubChromeConfig(
                        layout = pack,
                        look = look,
                        glassEnabled = glassEnabled,
                    )
                    if (pack.look.card == CardStyle.RULE) {
                        assertNull("$tag (glass=$glassEnabled) CardStyle.RULE must not draw 4-sided section border", config.sectionCardBorder)
                        assertNull("$tag (glass=$glassEnabled) CardStyle.RULE must not draw 4-sided profile/tile border", config.profileAndTileBorder)
                        assertEquals("$tag (glass=$glassEnabled) CardStyle.RULE must resolve 1dp top rule", 1.dp, config.topRuleWidth)
                        assertEquals("$tag (glass=$glassEnabled) CardStyle.RULE top rule must use headerDividerColor", look.headerDividerColor, config.topRuleColor)
                        assertTrue(
                            "$tag (glass=$glassEnabled) top rule color must meet WCAG AA chrome contrast",
                            ColorContrast.contrastRatio(config.topRuleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
                        )
                    } else {
                        assertEquals("$tag (glass=$glassEnabled) non-RULE pack must have 0dp top rule", 0.dp, config.topRuleWidth)
                        assertEquals("$tag (glass=$glassEnabled) non-RULE pack must have transparent top rule color", Color.Transparent, config.topRuleColor)
                    }
                }
            }
        }

        val swissPalette = Palettes.byKey("ink")
        val swissLook = LookResolver.resolve(
            LayoutPacks.SWISS,
            buildLinkpointColorScheme(swissPalette, LayoutPacks.SWISS),
            buildLinkpointExtraColors(swissPalette, LayoutPacks.SWISS),
        )
        assertEquals(RectangleShape, swissLook.cardShape)
        assertEquals(0.dp, LayoutPacks.SWISS.cornerMedium)
        val swissConfig = resolveMoreHubChromeConfig(
            layout = LayoutPacks.SWISS,
            look = swissLook,
            glassEnabled = true,
        )
        assertEquals(1.dp, swissConfig.topRuleWidth)
        assertEquals(swissLook.headerDividerColor, swissConfig.topRuleColor)
        assertNull(swissConfig.sectionCardBorder)
        assertNull(swissConfig.profileAndTileBorder)
    }

    @Test
    fun frutigerAeroTokensShapesFeaturedPairingAndShaderContractMatchSpec() {
        val aero = LayoutPacks.FRUTIGER_AERO

        // 1. Density tokens honor pack spacingUnit (14dp) and look.gap (11dp) while preserving non-Aero packs
        val aeroDensity = LookResolver.densityTokensFor(aero)
        assertEquals(14.dp, aeroDensity.cardPadding)
        assertEquals(14.dp, aeroDensity.screenPadding)
        assertEquals(11.dp, aeroDensity.listSpacing)
        assertTrue("FRUTIGER_AERO minTouchTarget must remain >= 48.dp", aeroDensity.minTouchTarget >= 48.dp)
        assertEquals(11.dp, LookResolver.listSpacingFor(aero))

        for (otherComfortable in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.SWISS, LayoutPacks.POLISHED)) {
            val tokens = LookResolver.densityTokensFor(otherComfortable)
            assertEquals("${otherComfortable.key} cardPadding must remain COMFORTABLE default", 16.dp, tokens.cardPadding)
            assertEquals("${otherComfortable.key} screenPadding must remain COMFORTABLE default", 16.dp, tokens.screenPadding)
            val expectedListSpacing = if (otherComfortable == LayoutPacks.SWISS) 16.dp else 14.dp
            assertEquals(
                "${otherComfortable.key} listSpacing must preserve expected spacing",
                expectedListSpacing,
                tokens.listSpacing,
            )
        }

        // 2. Button shape and segmented control shape use layout.cornerSmall (12dp)
        val expectedButtonShape = RoundedCornerShape(12.dp)
        assertEquals(expectedButtonShape, LookResolver.buttonShapeFor(aero))

        val aeroPalette = Palettes.byKey("aero")
        assertTrue("Canonical featured 'aero' palette must be light-first", aeroPalette.light)
        val scheme = buildLinkpointColorScheme(aeroPalette, aero)
        val extra = buildLinkpointExtraColors(aeroPalette, aero)
        val resolved = LookResolver.resolve(aero, scheme, extra)
        assertEquals(expectedButtonShape, resolved.buttonShape)
        assertEquals(expectedButtonShape, resolved.segShape)
        assertEquals(aeroDensity, resolved.densityTokens)

        // 3. Header letter spacing equals 0.96f and matches canonical-tokens.json
        assertEquals(0.96f, aero.headerLetterSpacing, 0.0001f)
        val canonicalRoot = loadCanonicalTokensRoot()
        val canonicalAero = canonicalRoot
            .getValue("layouts")
            .jsonArray
            .map { it.jsonObject }
            .first { it.getValue("androidKey").jsonPrimitive.content == aero.key }
        assertEquals(
            0.96f,
            canonicalAero.getValue("headerLetterSpacing").jsonPrimitive.content.toFloat(),
            0.0001f,
        )

        // 4. Featured combo pairs FRUTIGER_AERO with light 'aero' while 'aero_aurora' remains selectable
        val featuredAero = LayoutPacks.FEATURED_COMBOS.first { it.layoutKey == aero.key }
        assertEquals("aero", featuredAero.paletteKey)
        assertTrue(
            "aero_aurora must remain registered as a selectable dark palette",
            Palettes.ALL.any { it.key == "aero_aurora" && !it.light },
        )

        // 5. Shader default radius and color role bindings match skin-contracts.v1.json
        val contractsRoot = loadSkinContractsRoot()
        val glossShader = contractsRoot
            .getValue("shaders")
            .jsonObject
            .getValue("FRUTIGER_AERO_GLOSS_AGSL")
            .jsonObject
        assertEquals(12, glossShader.getValue("defaultCornerRadiusDp").jsonPrimitive.content.toInt())
        assertEquals(12.dp, FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS)

        val uniformsByName = glossShader
            .getValue("uniforms")
            .jsonArray
            .associate { elem ->
                val obj = elem.jsonObject
                obj.getValue("name").jsonPrimitive.content to obj
            }
        assertEquals(
            "secondary",
            uniformsByName.getValue("uAccent").getValue("colorRole").jsonPrimitive.content,
        )
        assertEquals(
            "specularHighlight",
            uniformsByName.getValue("uHighlight").getValue("colorRole").jsonPrimitive.content,
        )

        val repoRoot = resolveRepoRoot()
        val androidShadersRef = contractsRoot
            .getValue("metadata")
            .jsonObject
            .getValue("references")
            .jsonObject
            .getValue("androidShaders")
            .jsonPrimitive
            .content
        assertTrue(
            "metadata.references.androidShaders '$androidShadersRef' must resolve to an existing repository file",
            File(repoRoot, androidShadersRef).isFile,
        )
        for ((shaderId, shaderElement) in contractsRoot.getValue("shaders").jsonObject) {
            val sourceFile = shaderElement.jsonObject.getValue("sourceFile").jsonPrimitive.content
            assertTrue(
                "shader '$shaderId' sourceFile '$sourceFile' must resolve to an existing repository file",
                File(repoRoot, sourceFile).isFile,
            )
        }

        val shaderColors = resolveFrutigerAeroGlossColors(scheme)
        assertEquals(scheme.secondary, shaderColors.accent)
        assertEquals(ColorContrast.specularHighlightFor(scheme), shaderColors.highlight)
    }

    @Test
    fun polishedUsesRoundedButtonAndSegShapesWhilePreservingSoftPackPillsAndChips() {
        val polishedPack = LayoutPacks.POLISHED
        val orbitalPack = LayoutPacks.ORBITAL
        val macAquaPack = LayoutPacks.MAC_AQUA
        val pspXmbPack = LayoutPacks.PSP_XMB
        val palette = Palettes.ALL.first()

        assertEquals(RoundedCornerShape(polishedPack.cornerSmall), LookResolver.buttonShapeFor(polishedPack))
        assertEquals(RoundedCornerShape(10.dp), LookResolver.buttonShapeFor(polishedPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(orbitalPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(macAquaPack))
        assertEquals(RoundedCornerShape(8.dp), LookResolver.buttonShapeFor(pspXmbPack))

        val polishedLook = LookResolver.resolve(
            polishedPack,
            buildLinkpointColorScheme(palette, polishedPack),
            buildLinkpointExtraColors(palette, polishedPack),
        )
        assertEquals(RoundedCornerShape(10.dp), polishedLook.buttonShape)
        assertEquals(RoundedCornerShape(10.dp), polishedLook.segShape)
        assertEquals(RoundedCornerShape(999.dp), polishedLook.chipShape)
        assertEquals(RoundedCornerShape(999.dp), LookResolver.trackShapeFor(polishedPack))

        val orbitalLook = LookResolver.resolve(
            orbitalPack,
            buildLinkpointColorScheme(palette, orbitalPack),
            buildLinkpointExtraColors(palette, orbitalPack),
        )
        assertEquals(RoundedCornerShape(999.dp), orbitalLook.buttonShape)
        assertEquals(RoundedCornerShape(999.dp), orbitalLook.segShape)

        val macAquaLook = LookResolver.resolve(
            macAquaPack,
            buildLinkpointColorScheme(palette, macAquaPack),
            buildLinkpointExtraColors(palette, macAquaPack),
        )
        assertEquals(RoundedCornerShape(999.dp), macAquaLook.buttonShape)
        assertEquals(RoundedCornerShape(999.dp), macAquaLook.segShape)
    }

    @Test
    fun frutigerAeroUsesCurvedButtonAndSegShapesDedicatedControlProfileAndCurvedWireframeCorner() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val macAquaPack = LayoutPacks.MAC_AQUA
        val liquidGlassPack = LayoutPacks.LIQUID_GLASS
        val palette = Palettes.ALL.first()

        // Requirement 1: FRUTIGER_AERO uses curved 12dp buttonShape & segShape while other CardStyle.GLOSS packs keep 999dp pill
        val nonAeroGlossPack = aeroPack.copy(navChrome = NavChrome.MAC_AQUA)
        assertEquals(RoundedCornerShape(aeroPack.cornerSmall), LookResolver.buttonShapeFor(aeroPack))
        assertEquals(RoundedCornerShape(12.dp), LookResolver.buttonShapeFor(aeroPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(nonAeroGlossPack))
        assertEquals(RoundedCornerShape(999.dp), LookResolver.buttonShapeFor(macAquaPack))

        val aeroLook = LookResolver.resolve(
            aeroPack,
            buildLinkpointColorScheme(palette, aeroPack),
            buildLinkpointExtraColors(palette, aeroPack),
        )
        assertEquals(RoundedCornerShape(12.dp), aeroLook.buttonShape)
        assertEquals(RoundedCornerShape(12.dp), aeroLook.segShape)

        val macAquaLook = LookResolver.resolve(
            macAquaPack,
            buildLinkpointColorScheme(palette, macAquaPack),
            buildLinkpointExtraColors(palette, macAquaPack),
        )
        assertEquals(LookResolver.buttonShapeFor(macAquaPack), macAquaLook.buttonShape)
        assertEquals(LookResolver.buttonShapeFor(macAquaPack), macAquaLook.segShape)

        // Requirement 5: FRUTIGER_AERO maps to dedicated AERO_GLOSS, MAC_AQUA keeps AQUA_GEL, LIQUID_GLASS uses FROSTED_GLASS
        val aeroControls = LookResolver.controlProfileFor(aeroPack)
        assertEquals(SwitchControlStyle.AERO_GLOSS, aeroControls.switchStyle)
        assertEquals(CheckboxControlStyle.AERO_GLOSS, aeroControls.checkboxStyle)
        assertEquals(RadioControlStyle.AERO_GLOSS, aeroControls.radioStyle)

        val macAquaControls = LookResolver.controlProfileFor(macAquaPack)
        assertEquals(SwitchControlStyle.AQUA_GEL, macAquaControls.switchStyle)
        assertEquals(CheckboxControlStyle.AQUA_GEL, macAquaControls.checkboxStyle)
        assertEquals(RadioControlStyle.AQUA_GEL, macAquaControls.radioStyle)

        val liquidGlassControls = LookResolver.controlProfileFor(liquidGlassPack)
        assertEquals(SwitchControlStyle.FROSTED_GLASS, liquidGlassControls.switchStyle)
        assertEquals(CheckboxControlStyle.FROSTED_GLASS, liquidGlassControls.checkboxStyle)
        assertEquals(RadioControlStyle.FROSTED_GLASS, liquidGlassControls.radioStyle)

        // Requirement 6: AppearancePicker LayoutWireframePreview maps FRUTIGER_AERO and PSP_XMB to curved corner radius (not 2f fallback)
        val aeroPreviewRadius = wireframeOuterCornerRadius(NavChrome.FRUTIGER_AERO)
        assertEquals(CornerRadius(8f, 8f), aeroPreviewRadius)
        assertTrue(
            "FRUTIGER_AERO preview corner radius must be curved (> 2f)",
            aeroPreviewRadius.x > 2f && aeroPreviewRadius.y > 2f,
        )
        val pspXmbPreviewRadius = wireframeOuterCornerRadius(NavChrome.PSP_XMB)
        assertEquals(CornerRadius(8f, 8f), pspXmbPreviewRadius)

        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.STARGATE_COMMAND))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.CYBERPUNK))
    }

    @Test
    fun hudStatusIndicatorShapeUsesBadgeShapeForChamferAndBrutalistAndCircleForRounded() {
        val palette = Palettes.byKey("stargate_sg1")

        for (chamferPack in listOf(LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK)) {
            val scheme = buildLinkpointColorScheme(palette, chamferPack)
            val extra = buildLinkpointExtraColors(palette, chamferPack, scheme)
            val look = LookResolver.resolve(chamferPack, scheme, extra, palette.effects)
            val expectedBadge = if (chamferPack == LayoutPacks.CYBERPUNK) {
                cyberpunkChamferShape(4.dp)
            } else {
                CutCornerShape(4.dp)
            }
            assertEquals(expectedBadge, look.badgeShape)
            assertEquals(
                "${chamferPack.key} must use chamfered badgeShape for hudStatusIndicatorShape",
                look.badgeShape,
                look.hudStatusIndicatorShape,
            )
        }

        val brutalistScheme = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistScheme)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistScheme, brutalistExtra, palette.effects)
        assertEquals(RectangleShape, brutalistLook.hudStatusIndicatorShape)

        val polishedScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, polishedScheme)
        val polishedLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedScheme, polishedExtra, palette.effects)
        assertEquals(CircleShape, polishedLook.hudStatusIndicatorShape)
    }

    @Test
    fun palettesRequireByKeyResolvesCanonicalAndAliasesAndRejectsUnknownKeys() {
        val canonicalKeys = listOf("cyber_ice", "cyberv", "vaporwave", "noir", "lcars", "paper", "aero")
        for (key in canonicalKeys) {
            val palette = Palettes.requireByKey(key)
            assertEquals("Expected canonical palette key for '$key'", key, palette.key)
        }

        assertEquals("cyber_ice", Palettes.requireByKey("cyber-ice").key)
        assertEquals("cyber_ice", Palettes.requireByKey(" CYBER-ICE ").key)
        assertEquals("cyberv", Palettes.requireByKey("cyber-violet").key)
        assertEquals("noir", Palettes.requireByKey("neo-noir-neon").key)
        assertEquals("paper", Palettes.requireByKey("paper-ink").key)
        assertEquals("aero", Palettes.requireByKey("frutiger-aero").key)

        val invalidNeonCyber = assertThrows(IllegalArgumentException::class.java) {
            val _ = Palettes.requireByKey("neon_cyber")
        }
        assertEquals("Unknown palette key: 'neon_cyber'", invalidNeonCyber.message)

        val invalidBlank = assertThrows(IllegalArgumentException::class.java) {
            val _ = Palettes.requireByKey("   ")
        }
        assertNotNull(invalidBlank.message)

        // Production byKey() retains its safe fallback to ALL.first() ("ink") for unknown keys.
        assertEquals(Palettes.ALL.first().key, Palettes.byKey("neon_cyber").key)
    }

    @Test
    fun cyberpunkAndThemedControlRobolectricTestsUseResolvablePaletteKeys() {
        val guardedTestFiles = listOf(
            "src/test/kotlin/app/linkpoint/viewer/ui/CyberpunkShellTelemetryAndChromeRobolectricTest.kt",
            "src/test/kotlin/app/linkpoint/viewer/ui/SkinControlProfileComposeRobolectricTest.kt",
            "src/test/kotlin/app/linkpoint/viewer/ui/components/ThemedControlStatesComposeRobolectricTest.kt",
            "src/test/kotlin/app/linkpoint/viewer/ui/AvatarComplexityXRayComposeRobolectricTest.kt",
        )
        val directCallPattern = Regex("""Palettes\.(?:byKey|requireByKey)\(\s*"([^"]+)"\s*\)""")
        val paletteKeyListPattern = Regex("""paletteKeys\s*=\s*listOf\(([^)]+)\)""")
        val quotedStringPattern = Regex(""""([^"]+)"""")

        for (relPath in guardedTestFiles) {
            val source = readAppSource(relPath)
            val discoveredKeys = mutableListOf<String>()

            var directMatch = directCallPattern.find(source)
            while (directMatch != null) {
                discoveredKeys += directMatch.groupValues[1]
                directMatch = directMatch.next()
            }

            var listMatch = paletteKeyListPattern.find(source)
            while (listMatch != null) {
                val listBody = listMatch.groupValues[1]
                var keyMatch = quotedStringPattern.find(listBody)
                while (keyMatch != null) {
                    discoveredKeys += keyMatch.groupValues[1]
                    keyMatch = keyMatch.next()
                }
                listMatch = listMatch.next()
            }

            assertTrue(
                "Expected at least one literal palette key in $relPath",
                discoveredKeys.isNotEmpty(),
            )
            for (key in discoveredKeys) {
                assertNotNull(
                    "Palette key '$key' in $relPath must resolve to a registered canonical palette or alias",
                    Palettes.resolveKey(key),
                )
            }
        }
    }

    @Test
    fun chamferedSliderInactiveStrokeAndCyberpunkHudThumbMeetContrastAcrossAll56Palettes() {
        val chamferPacks = listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)
        for (pack in chamferPacks) {
            assertEquals(SliderTrackStyle.CHAMFERED, LookResolver.sliderTrackStyleFor(pack))
        }
        assertEquals(SliderThumbStyle.CYBERPUNK_HUD, LookResolver.controlProfileFor(LayoutPacks.CYBERPUNK).sliderThumbStyle)

        for (palette in Palettes.ALL) {
            for (pack in chamferPacks) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, scheme, extra)

                val inactiveStroke = resolveChamferedSliderInactiveStrokeColor(
                    controlBorder = resolved.controlBorder,
                    trackFill = extra.trackFill,
                )
                assertMinContrast(
                    "$tag chamfered inactive segment stroke vs trackFill",
                    inactiveStroke,
                    extra.trackFill,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "$tag slider controlThumbOn vs controlTrackOn",
                    resolved.controlThumbOn,
                    resolved.controlTrackOn,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun resolveFloaterChromeMatchesLookJsAcrossAll21LayoutPacksAndStates() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val resolvedLook = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val direct = LookResolver.resolveFloaterChrome(
                        layout = pack,
                        colorScheme = scheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = resolvedLook.desktopAdaptation,
                    )
                    assertEquals("${pack.key} active=$isActive shaded=$isShaded parity", direct, chrome)

                    val wc = resolvedLook.desktopAdaptation.windowChrome
                    val sweep = resolvedLook.desktopAdaptation.sweep
                    val isLcarsSplitFrame = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME
                    val isSweepDesk = isLcarsSplitFrame &&
                        pack.look.head == HeadStyle.SWEEP &&
                        pack.look.card != CardStyle.CHAMFER
                    val isTitlebarChrome = pack.look.head == HeadStyle.TITLEBAR
                    assertEquals(isSweepDesk, chrome.isSweepDesk)
                    if (pack.look.card == CardStyle.CHAMFER) {
                        assertFalse("${pack.key} CHAMFER must not be classified as LCARS sweep desk", chrome.isSweepDesk)
                    }
                    assertEquals(isTitlebarChrome, chrome.isTitlebarChrome)
                    assertEquals(pack.navChrome == NavChrome.STARGATE_COMMAND, chrome.isStargateTacticalFrame)
                    assertEquals(pack.navChrome == NavChrome.CYBERPUNK, chrome.isCyberpunkCornerTicksFrame)
                    assertEquals(pack.navChrome == NavChrome.PIP_BOY, chrome.isPipBoyBracketsFrame)
                    assertEquals(pack.shadowPolicy, chrome.shadowPolicy)
                    assertEquals(wc.titleBarHeight, chrome.titleBarHeight)
                    assertEquals(wc.headerStyle, chrome.headerStyle)
                    assertEquals(wc.cornerStyle, chrome.cornerStyle)
                    assertEquals(wc.panelRadius, chrome.panelRadius)
                    assertEquals(wc.controlRadius, chrome.controlRadius)
                    assertEquals(sweep.elbowWidth, chrome.elbowWidth)
                    assertEquals(sweep.titleCapRadius, chrome.titleCapRadius)
                    assertEquals(sweep.accentBand, chrome.accentBand)

                    when (pack.shadowPolicy) {
                        ShadowPolicy.BEVEL -> {
                            assertTrue("${pack.key} BEVEL must enable bevel frame", chrome.isBevelFrame)
                            assertEquals("${pack.key} BEVEL must use 0dp RectangleShape", RectangleShape, chrome.shape)
                            assertNull("${pack.key} BEVEL uses bevel frame instead of standard border", chrome.border)
                            assertEquals("${pack.key} BEVEL must have 0dp M3 elevation", 0.dp, chrome.elevation)
                            assertTrue("${pack.key} BEVEL must emit hard pixel shadow", chrome.shadow.enabled)
                            assertEquals(0.dp, chrome.shadow.blurRadius)
                            val expectedOffsetX = if (isActive) {
                                wc.shadow.offsetX.coerceIn(3.dp, 4.dp)
                            } else {
                                wc.shadow.offsetX.coerceIn(1.dp, 2.dp)
                            }
                            val expectedOffsetY = if (isActive) {
                                wc.shadow.offsetY.coerceIn(3.dp, 4.dp)
                            } else {
                                wc.shadow.offsetY.coerceIn(1.dp, 2.dp)
                            }
                            assertEquals(expectedOffsetX, chrome.shadow.offsetX)
                            assertEquals(expectedOffsetY, chrome.shadow.offsetY)
                        }

                        ShadowPolicy.NONE, ShadowPolicy.ELEVATED -> {
                            assertFalse("${pack.key} must not use bevel frame", chrome.isBevelFrame)
                            val isBorderlessTonal = pack.look.card == CardStyle.TONAL && wc.borderWidth <= 0.dp
                            if (pack.look.card == CardStyle.TONAL) {
                                assertEquals("${pack.key} TONAL floater must use surfaceContainerHigh", scheme.surfaceContainerHigh, chrome.windowSurface)
                            }
                            if (isBorderlessTonal) {
                                assertNull("${pack.key} borderless TONAL floater must omit outer border", chrome.border)
                                assertEquals("${pack.key} borderless TONAL floater must have 0.dp borderWidth", 0.dp, chrome.borderWidth)
                                assertEquals("${pack.key} borderless TONAL floater must have 0.dp actionButtonBorderWidth", 0.dp, chrome.actionButtonBorderWidth)
                            } else {
                                assertNotNull("${pack.key} must emit border", chrome.border)
                            }
                            if (resolvedLook.flatOverlayChrome) {
                                assertEquals("${pack.key} flat wireframe floater must have 0dp elevation", 0.dp, chrome.elevation)
                                assertEquals(
                                    "${pack.key} flat wireframe floater must emit DesktopShadowSpec.NONE",
                                    DesktopShadowSpec.NONE,
                                    chrome.shadow,
                                )
                            } else {
                                assertEquals(wc.shadow.enabled, chrome.shadow.enabled)
                            }
                            if (isSweepDesk) {
                                assertEquals(wc.borderWidth.coerceAtLeast(0.dp), chrome.borderWidth)
                                val topRadius = wc.panelRadius.coerceAtLeast(0.dp)
                                val bottomRadius = (topRadius - 8.dp).coerceAtLeast(0.dp)
                                val expectedShape = if (topRadius <= 0.dp) {
                                    RectangleShape
                                } else if (isShaded) {
                                    RoundedCornerShape(topRadius)
                                } else {
                                    RoundedCornerShape(
                                        topStart = topRadius,
                                        topEnd = topRadius,
                                        bottomEnd = bottomRadius,
                                        bottomStart = bottomRadius,
                                    )
                                }
                                assertEquals("${pack.key} LCARS shape active=$isActive shaded=$isShaded", expectedShape, chrome.shape)
                            } else {
                                val expectedBorderWidth = when {
                                    pack.look.card == CardStyle.CHAMFER -> wc.borderWidth.coerceAtLeast(1.25.dp)
                                    isBorderlessTonal -> 0.dp
                                    else -> wc.borderWidth.coerceAtLeast(1.dp)
                                }
                                assertEquals(expectedBorderWidth, chrome.borderWidth)
                                if (pack.look.card == CardStyle.CHAMFER) {
                                    val expectedShape = if (pack == LayoutPacks.CYBERPUNK) {
                                        cyberpunkChamferShape(
                                            if (isShaded) {
                                                pack.cornerSmall.coerceAtLeast(4.dp)
                                            } else {
                                                pack.cornerMedium.coerceAtLeast(CYBERPUNK_CHAMFER_CUT_SIZE)
                                            },
                                        )
                                    } else {
                                        CutCornerShape(
                                            if (isShaded) {
                                                pack.cornerSmall.coerceAtLeast(4.dp)
                                            } else {
                                                pack.cornerMedium.coerceAtLeast(6.dp)
                                            },
                                        )
                                    }
                                    assertEquals("${pack.key} chamfer shape shaded=$isShaded", expectedShape, chrome.shape)
                                } else if (chrome.isGlassChrome && LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.GLOSS) {
                                    val expectedRadius = if (isShaded) pack.cornerSmall else pack.cornerLarge
                                    val expectedShape = if (expectedRadius == 0.dp) {
                                        RectangleShape
                                    } else {
                                        RoundedCornerShape(expectedRadius)
                                    }
                                    assertEquals("${pack.key} glass shape shaded=$isShaded", expectedShape, chrome.shape)
                                }
                            }
                        }
                    }

                    val expectedShowElbowBar = isSweepDesk && sweep.showElbowBar
                    assertEquals(expectedShowElbowBar, chrome.showElbowBar)
                    val expectedElbowVisible = expectedShowElbowBar
                    assertEquals(expectedElbowVisible, chrome.elbowBadge.visible)
                    if (isSweepDesk) {
                        assertEquals(if (isActive) "LCARS" else "SYS", chrome.elbowBadge.label)
                        assertEquals(FloaterActionButtonStyle.PILL, chrome.actionButtonStyle)
                    }

                    if (isTitlebarChrome) {
                        assertEquals(0.04f, chrome.titleLetterSpacingEm, 0.0001f)
                    } else {
                        val expectedLetterSpacingEm = when {
                            chrome.headerStyle == DesktopHeaderStyle.EDITORIAL -> 0.0f

                            chrome.isGeometricStepped -> resolvedLook.desktopAdaptation.menuBar.letterSpacingEm.takeIf { it > 0f }
                                ?: (pack.headerLetterSpacing / 10f).coerceAtMost(0.14f)

                            pack.headerLetterSpacing <= 0f -> 0.0f

                            else -> (pack.headerLetterSpacing / 10f).coerceAtMost(0.14f)
                        }
                        assertEquals(
                            "${pack.key} titleLetterSpacingEm",
                            expectedLetterSpacingEm,
                            chrome.titleLetterSpacingEm,
                            0.0001f,
                        )
                    }

                    if (isTitlebarChrome || chrome.isBevelFrame) {
                        assertEquals(FloaterActionButtonStyle.BEVEL, chrome.actionButtonStyle)
                        assertEquals(28.dp, chrome.actionButtonSize)
                        assertEquals(RectangleShape, chrome.actionButtonShape)
                        assertTrue(chrome.actionButtonUseBevel)
                    } else {
                        assertFalse(chrome.actionButtonUseBevel)
                        val isSharpFlatWireframe = resolvedLook.flatOverlayChrome &&
                            pack.cornerProfile == CornerProfile.SHARP &&
                            pack.cornerMedium <= 0.dp &&
                            wc.cornerStyle == DesktopCornerStyle.SHARP
                        val expectedActionShape = when {
                            isSharpFlatWireframe -> RectangleShape

                            pack.look.card == CardStyle.CHAMFER -> {
                                val cutSize = pack.cornerSmall.coerceAtLeast(4.dp)
                                resolveChamferShape(layout = pack, cyberpunkCutSize = cutSize, symmetricCutSize = cutSize)
                            }

                            wc.controlRadius <= 0.dp -> RectangleShape

                            else -> RoundedCornerShape(wc.controlRadius)
                        }
                        assertEquals("${pack.key} actionButtonShape", expectedActionShape, chrome.actionButtonShape)
                    }

                    if (pack == LayoutPacks.BRUTALIST) {
                        assertEquals("Brutalist titleLetterSpacingEm", 0.0f, chrome.titleLetterSpacingEm, 0.0001f)
                        assertEquals("Brutalist floater borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("Brutalist floater shape", RectangleShape, chrome.shape)
                    }
                }
            }
        }
    }

    @Test
    fun resolveFloaterChromeEnforcesWcagAaContrastAcrossAll64PalettesAnd21Layouts() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val resolvedLook = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)

                for (isActive in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = false)
                    val tag = "${palette.key}/${pack.key} active=$isActive"
                    assertMinContrast(
                        "$tag titleBarForeground on titleBarBackground",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    if (chrome.elbowBadge.visible) {
                        assertMinContrast(
                            "$tag elbowBadge foreground on background",
                            chrome.elbowBadge.foreground,
                            chrome.elbowBadge.background,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                    val actionBg = if (chrome.actionButtonBackground.alpha > 0f) {
                        chrome.actionButtonBackground
                    } else {
                        chrome.titleBarBackground
                    }
                    assertTrue(
                        "$tag actionButtonAlpha must be in [0.85f, 1f] (got ${chrome.actionButtonAlpha})",
                        chrome.actionButtonAlpha in 0.85f..1f,
                    )
                    val compositedActionFg = ColorContrast.compositeOver(
                        foreground = chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                        background = actionBg,
                    )
                    assertMinContrast(
                        "$tag composited actionButtonForeground (alpha=${chrome.actionButtonAlpha}) on actionBg",
                        compositedActionFg,
                        actionBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderBrush = chrome.border?.brush as? SolidColor
                    if (borderBrush != null) {
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderBrush.value,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                    if (chrome.isStargateTacticalFrame) {
                        val accent = if (isActive) scheme.primary else scheme.outlineVariant
                        val tactical = stargateTacticalColors(
                            colorScheme = scheme,
                            accentColor = accent,
                            surfaceBackground = chrome.windowSurface,
                            highContrast = false,
                        )
                        assertMinContrast(
                            "$tag stargate tactical frame border on windowSurface",
                            tactical.border,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        assertMinContrast(
                            "$tag stargate tactical chevron on windowSurface",
                            tactical.chevronActive,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun resolveFloaterChromeDisablesElbowChromeForAllNonLcarsLayoutsAcrossAll64PalettesAndNullAdaptations() {
        val nonLcarsPacks = LayoutPacks.ALL.filter { it.key != LayoutPacks.LCARS.key }
        assertEquals(20, nonLcarsPacks.size)

        val inkBase = Palettes.byKey("ink")
        val lcarsBase = Palettes.byKey("lcars")
        val testPalettes = Palettes.ALL + listOf(
            PaletteDef(
                key = "custom_null_adaptation",
                name = inkBase.name,
                light = inkBase.light,
                note = inkBase.note,
                c = inkBase.c,
                desktopAdaptation = null,
            ),
            PaletteDef(
                key = "lcars_null_adaptation",
                name = lcarsBase.name,
                light = lcarsBase.light,
                note = lcarsBase.note,
                c = lcarsBase.c,
                desktopAdaptation = null,
            ),
        )

        for (palette in testPalettes) {
            for (pack in nonLcarsPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val resolvedLook = LookResolver.resolve(
                    layout = pack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${pack.key} x ${palette.key} active=$isActive shaded=$isShaded"
                        assertFalse("$tag must not resolve isSweepDesk", chrome.isSweepDesk)
                        assertFalse("$tag must not enable showElbowBar", chrome.showElbowBar)
                        assertFalse("$tag must not enable elbowBadge.visible", chrome.elbowBadge.visible)
                    }
                }
            }

            val lcarsScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
            val lcarsExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, lcarsScheme)
            val lcarsLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = lcarsScheme,
                extra = lcarsExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = lcarsLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "lcars x ${palette.key} active=$isActive shaded=$isShaded"
                    assertTrue("$tag must resolve isSweepDesk", chrome.isSweepDesk)
                    assertTrue("$tag must enable showElbowBar", chrome.showElbowBar)
                    assertTrue("$tag must enable elbowBadge.visible", chrome.elbowBadge.visible)
                    assertEquals(if (isActive) "LCARS" else "SYS", chrome.elbowBadge.label)
                }
            }
        }
    }

    @Test
    fun frutigerAeroResolvesGlassDesktopAdaptationAndTranslucentFloaterChromeAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        assertEquals(
            DesktopHeaderStyle.GLASS,
            aeroPack.desktopAdaptation.windowChrome.headerStyle,
        )
        assertEquals(16.dp, aeroPack.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(aeroPack.cornerSmall, aeroPack.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(aeroPack.cornerSmall, aeroPack.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(aeroPack.cornerSmall, aeroPack.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(10.dp, aeroPack.desktopAdaptation.cameraHud.buttonRadius)
        assertTrue("LayoutPacks.ALL must expose overridden FRUTIGER_AERO", LayoutPacks.ALL.contains(aeroPack))

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack, scheme)
            val resolvedLook = LookResolver.resolve(aeroPack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val activeExpanded = resolvedLook.resolveFloaterChrome(isActive = true, isShaded = false)
            val inactiveExpanded = resolvedLook.resolveFloaterChrome(isActive = false, isShaded = false)
            val activeShaded = resolvedLook.resolveFloaterChrome(isActive = true, isShaded = true)

            assertTrue("${palette.key} active must resolve glass chrome", activeExpanded.isGlassChrome)
            assertTrue("${palette.key} inactive must resolve glass chrome", inactiveExpanded.isGlassChrome)
            assertEquals("${palette.key} active shadow must be neutral black", Color(0x38000000), activeExpanded.shadow.color)
            assertEquals("${palette.key} inactive shadow red must stay neutral black", 0f, inactiveExpanded.shadow.color.red, 0f)
            assertEquals("${palette.key} inactive shadow green must stay neutral black", 0f, inactiveExpanded.shadow.color.green, 0f)
            assertEquals("${palette.key} inactive shadow blue must stay neutral black", 0f, inactiveExpanded.shadow.color.blue, 0f)
            assertTrue(
                "${palette.key} inactive shadow alpha must scale down cleanly",
                inactiveExpanded.shadow.color.alpha > 0f && inactiveExpanded.shadow.color.alpha < activeExpanded.shadow.color.alpha,
            )
            assertTrue(
                "${palette.key} active titleBarBackground must be translucent (got alpha=${activeExpanded.titleBarBackground.alpha})",
                activeExpanded.titleBarBackground.alpha < 1f,
            )
            assertTrue(
                "${palette.key} inactive titleBarBackground must be translucent (got alpha=${inactiveExpanded.titleBarBackground.alpha})",
                inactiveExpanded.titleBarBackground.alpha < 1f,
            )
            assertEquals(RoundedCornerShape(aeroPack.cornerLarge), activeExpanded.shape)
            assertEquals(RoundedCornerShape(aeroPack.cornerSmall), activeShaded.shape)

            val highlight = ColorContrast.specularHighlightFor(scheme)
            for (chrome in listOf(activeExpanded, inactiveExpanded)) {
                val compositedBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                val glossedBg = ColorContrast.aeroGlossCompositedSurface(compositedBg, highlight)
                assertMinContrast(
                    "${palette.key} active=${chrome.isActive} titleBarForeground on glossed composited titlebar",
                    chrome.titleBarForeground,
                    glossedBg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun artDecoResolvesSteppedDesktopAdaptationAndSharpFloaterChromeAcrossAll64Palettes() {
        val artDecoPack = LayoutPacks.RULE_RAIL
        val canonicalDecoAdaptation = requireNotNull(Palettes.byKey("deco").desktopAdaptation)
        assertEquals(canonicalDecoAdaptation, artDecoPack.desktopAdaptation)
        assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, artDecoPack.desktopAdaptation.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, artDecoPack.desktopAdaptation.windowChrome.cornerStyle)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(0.18f, artDecoPack.desktopAdaptation.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.cameraHud.panelRadius)
        assertEquals(0.dp, artDecoPack.desktopAdaptation.cameraHud.buttonRadius)
        assertFalse(artDecoPack.desktopAdaptation.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose overridden RULE_RAIL", artDecoPack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, artDecoPack)
            val extra = buildLinkpointExtraColors(palette, artDecoPack, scheme)
            val resolvedLook = LookResolver.resolve(artDecoPack, scheme, extra, palette.effects, palette.desktopAdaptation)
            assertEquals(
                "${palette.key} must preserve pack-owned Art Deco desktopAdaptation",
                artDecoPack.desktopAdaptation,
                resolvedLook.desktopAdaptation,
            )

            val allFourStates = listOf(
                resolvedLook.resolveFloaterChrome(isActive = true, isShaded = false),
                resolvedLook.resolveFloaterChrome(isActive = true, isShaded = true),
                resolvedLook.resolveFloaterChrome(isActive = false, isShaded = false),
                resolvedLook.resolveFloaterChrome(isActive = false, isShaded = true),
            )
            for (chrome in allFourStates) {
                val stateTag = "${palette.key} active=${chrome.isActive} shaded=${chrome.isShaded}"
                val expectedTitleBarBg = if (chrome.isActive) scheme.surfaceContainerHigh else scheme.surfaceContainer
                assertTrue("$stateTag must enable isGeometricStepped", chrome.isGeometricStepped)
                assertFalse("$stateTag must disable isGlassChrome", chrome.isGlassChrome)
                assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                assertEquals(DesktopCornerStyle.SHARP, chrome.cornerStyle)
                assertEquals(0.dp, chrome.panelRadius)
                assertEquals(0.dp, chrome.controlRadius)
                assertEquals(0.dp, chrome.titleCapRadius)
                assertEquals(RectangleShape, chrome.shape)
                assertEquals(RectangleShape, chrome.actionButtonShape)
                assertEquals(
                    "$stateTag titleBarBackground must use dark ruled surface instead of solid primary",
                    expectedTitleBarBg,
                    chrome.titleBarBackground,
                )
                assertMinContrast(
                    "$stateTag titleBarForeground on titleBarBackground",
                    chrome.titleBarForeground,
                    chrome.titleBarBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$stateTag actionButtonForeground on titleBarBackground",
                    chrome.actionButtonForeground,
                    chrome.titleBarBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }

        // Direct resolveFloaterChrome call with a glass desktopAdaptation still guards Art Deco
        val aeroPalette = Palettes.byKey("aero")
        val aeroScheme = buildLinkpointColorScheme(aeroPalette, artDecoPack)
        val directGlassOverride = LookResolver.resolveFloaterChrome(
            layout = artDecoPack,
            colorScheme = aeroScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = requireNotNull(aeroPalette.desktopAdaptation),
        )
        assertTrue("Direct resolveFloaterChrome on RULE_RAIL must keep isGeometricStepped", directGlassOverride.isGeometricStepped)
        assertFalse("Direct resolveFloaterChrome on RULE_RAIL must suppress isGlassChrome", directGlassOverride.isGlassChrome)
        assertEquals(DesktopCornerStyle.SHARP, directGlassOverride.cornerStyle)
        assertEquals(0.dp, directGlassOverride.panelRadius)
        assertEquals(0.dp, directGlassOverride.controlRadius)
        assertEquals(0.dp, directGlassOverride.titleCapRadius)
        assertEquals(RectangleShape, directGlassOverride.shape)
        assertEquals(aeroScheme.surfaceContainerHigh, directGlassOverride.titleBarBackground)

        // CanonicalLayoutPacks.RULE_RAIL with non-zero radii and PILL/SHARP/QUIET/ROUNDED corner styles
        // must still resolve sharp 0.dp RectangleShape and dark ruled titlebars.
        val decoPalette = Palettes.byKey("deco")
        val canonicalRuleRail = CanonicalLayoutPacks.RULE_RAIL
        val canonicalScheme = buildLinkpointColorScheme(decoPalette, canonicalRuleRail)
        for (cornerStyle in listOf(
            DesktopCornerStyle.PILL,
            DesktopCornerStyle.SHARP,
            DesktopCornerStyle.QUIET,
            DesktopCornerStyle.ROUNDED,
        )) {
            val nonZeroRadiusAdaptation = DesktopAdaptation.DEFAULT.copy(
                windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                    headerStyle = DesktopHeaderStyle.STANDARD,
                    cornerStyle = cornerStyle,
                    panelRadius = 18.dp,
                    controlRadius = 12.dp,
                ),
                sweep = DesktopAdaptation.DEFAULT.sweep.copy(
                    titleCapRadius = 14.dp,
                ),
            )
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val tag = "CanonicalLayoutPacks.RULE_RAIL cornerStyle=$cornerStyle active=$isActive shaded=$isShaded"
                    val chrome = LookResolver.resolveFloaterChrome(
                        layout = canonicalRuleRail,
                        colorScheme = canonicalScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = nonZeroRadiusAdaptation,
                    )
                    val expectedBg = if (isActive) canonicalScheme.surfaceContainerHigh else canonicalScheme.surfaceContainer
                    assertTrue("$tag must enable isGeometricStepped", chrome.isGeometricStepped)
                    assertEquals("$tag headerStyle", DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                    assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                    assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                    assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                    assertEquals("$tag titleCapRadius", 0.dp, chrome.titleCapRadius)
                    assertEquals("$tag shape", RectangleShape, chrome.shape)
                    assertEquals("$tag actionButtonShape", RectangleShape, chrome.actionButtonShape)
                    assertEquals("$tag titleBarBackground", expectedBg, chrome.titleBarBackground)
                    assertMinContrast(
                        "$tag titleBarForeground on titleBarBackground",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }

        // Higher-priority layout guards must still take precedence over isArtDecoRuleLayout.
        val ruleLook = canonicalRuleRail.look
        for ((name, guardedLayout, expectedHeader) in listOf(
            Triple("PRESS", LayoutPacks.PRESS, DesktopHeaderStyle.EDITORIAL),
            Triple("SWISS", LayoutPacks.SWISS.copy(look = ruleLook), DesktopHeaderStyle.RULE),
            Triple("BRUTALIST", LayoutPacks.BRUTALIST.copy(look = ruleLook), DesktopHeaderStyle.FLAT),
            Triple("CYBERPUNK", LayoutPacks.CYBERPUNK.copy(look = ruleLook), DesktopHeaderStyle.STANDARD),
            Triple("STARGATE", LayoutPacks.STARGATE.copy(look = ruleLook), DesktopHeaderStyle.STARGATE_TACTICAL),
        )) {
            val guardedScheme = buildLinkpointColorScheme(decoPalette, guardedLayout)
            val guardedChrome = LookResolver.resolveFloaterChrome(
                layout = guardedLayout,
                colorScheme = guardedScheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = canonicalDecoAdaptation,
            )
            assertFalse("$name must take precedence over isGeometricStepped", guardedChrome.isGeometricStepped)
            assertEquals("$name must keep its guarded headerStyle", expectedHeader, guardedChrome.headerStyle)
        }
    }

    @Test
    fun pressResolvesEditorialDesktopAdaptationAndGuardedFloaterChromeAcrossAll64Palettes() {
        val pressPack = LayoutPacks.PRESS
        val pressDa = pressPack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.EDITORIAL, pressDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.QUIET, pressDa.windowChrome.cornerStyle)
        assertEquals(3.dp, pressDa.windowChrome.panelRadius)
        assertEquals(2.dp, pressDa.windowChrome.controlRadius)
        assertEquals(1.dp, pressDa.windowChrome.borderWidth)
        assertEquals(DesktopTextTransform.NONE, pressDa.menuBar.textTransform)
        assertEquals(0.08f, pressDa.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(3.dp, pressDa.menuBar.dropdownRadius)
        assertEquals(2.dp, pressDa.taskbar.buttonRadius)
        assertEquals(2.dp, pressDa.taskbar.quickChatBorderRadius)
        assertEquals(3.dp, pressDa.cameraHud.panelRadius)
        assertEquals(2.dp, pressDa.cameraHud.buttonRadius)
        assertFalse("PRESS desktopAdaptation must disable sweep elbow bar", pressDa.sweep.showElbowBar)
        assertEquals("PRESS headerLetterSpacing must stay intact for display labels", 0.4f, pressPack.headerLetterSpacing, 0.0001f)
        assertTrue("LayoutPacks.ALL must expose overridden PRESS", pressPack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pressPack)
            val extra = buildLinkpointExtraColors(palette, pressPack, scheme)
            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val resolvedLook = LookResolver.resolve(
                    layout = pressPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                val da = resolvedLook.desktopAdaptation
                assertEquals("${palette.key} Press must retain editorial desktopAdaptation", pressDa, da)
                assertEquals(DesktopHeaderStyle.EDITORIAL, da.windowChrome.headerStyle)
                assertEquals(DesktopCornerStyle.QUIET, da.windowChrome.cornerStyle)
                assertEquals(3.dp, da.windowChrome.panelRadius)
                assertEquals(2.dp, da.windowChrome.controlRadius)
                assertEquals(DesktopTextTransform.NONE, da.menuBar.textTransform)
                assertEquals(0.08f, da.menuBar.letterSpacingEm, 0.0001f)
                assertEquals(3.dp, da.menuBar.dropdownRadius)
                assertEquals(2.dp, da.taskbar.buttonRadius)
                assertEquals(2.dp, da.taskbar.quickChatBorderRadius)
                assertEquals(3.dp, da.cameraHud.panelRadius)
                assertEquals(2.dp, da.cameraHud.buttonRadius)
                assertFalse("${palette.key} Press sweep.showElbowBar must remain false", da.sweep.showElbowBar)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/press active=$isActive shaded=$isShaded"
                        assertEquals("$tag headerStyle", DesktopHeaderStyle.EDITORIAL, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.QUIET, chrome.cornerStyle)
                        assertFalse("$tag must never resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must never resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must never show elbow bar", chrome.showElbowBar)
                        assertFalse("$tag must never show elbow badge", chrome.elbowBadge.visible)
                        assertEquals("$tag panelRadius", 3.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 2.dp, chrome.controlRadius)
                        assertEquals("$tag borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("$tag titleBarHeight", 26.dp, chrome.titleBarHeight)
                        assertEquals("$tag editorial titleLetterSpacingEm", 0f, chrome.titleLetterSpacingEm, 0.0001f)
                        val expectedShape = RoundedCornerShape(if (isShaded) 2.25.dp else 3.dp)
                        assertEquals("$tag quiet rounded shape", expectedShape, chrome.shape)
                        assertEquals("$tag actionButtonShape", RoundedCornerShape(2.dp), chrome.actionButtonShape)

                        val opaqueTitleBarBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            opaqueTitleBarBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        assertEquals("$tag primary editorial rule must be opaque", 1f, chrome.headerAccentRuleColor.alpha, 0.0001f)
                        assertMinContrast(
                            "$tag primary editorial rule on titleBarBackground",
                            chrome.headerAccentRuleColor,
                            opaqueTitleBarBg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        assertEquals("$tag secondary editorial rule must be opaque", 1f, chrome.headerSecondaryRuleColor.alpha, 0.0001f)
                        assertMinContrast(
                            "$tag secondary editorial rule on titleBarBackground",
                            chrome.headerSecondaryRuleColor,
                            opaqueTitleBarBg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }

        // Guard direct resolveFloaterChrome fallback when a non-editorial DesktopAdaptation sets LCARS/GLASS or showElbowBar=true
        val fallbackPalette = Palettes.byKey("material_design_dark")
        val fallbackScheme = buildLinkpointColorScheme(fallbackPalette, pressPack)
        val fallbackAdaptations = listOf(
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
            LayoutPacks.LCARS.desktopAdaptation,
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation,
        )
        for (fallbackDa in fallbackAdaptations) {
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val guarded = LookResolver.resolveFloaterChrome(
                        layout = pressPack,
                        colorScheme = fallbackScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = fallbackDa,
                    )
                    assertEquals(DesktopHeaderStyle.EDITORIAL, guarded.headerStyle)
                    assertEquals(DesktopCornerStyle.QUIET, guarded.cornerStyle)
                    assertFalse(guarded.isSweepDesk)
                    assertFalse(guarded.isGlassChrome)
                    assertFalse(guarded.showElbowBar)
                    assertFalse(guarded.elbowBadge.visible)
                }
            }
        }
    }

    @Test
    fun swissResolvesRuleDesktopAdaptationAndGuardedFloaterChromeAcrossAll64Palettes() {
        val swissPack = LayoutPacks.SWISS
        val swissDa = swissPack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.RULE, swissDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, swissDa.windowChrome.cornerStyle)
        assertEquals(0.dp, swissDa.windowChrome.panelRadius)
        assertEquals(0.dp, swissDa.windowChrome.controlRadius)
        assertEquals(1.dp, swissDa.windowChrome.borderWidth)
        assertEquals(DesktopTextTransform.NONE, swissDa.menuBar.textTransform)
        assertEquals(0.02f, swissDa.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(0.dp, swissDa.menuBar.dropdownRadius)
        assertEquals(0.dp, swissDa.taskbar.buttonRadius)
        assertEquals(0.dp, swissDa.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, swissDa.cameraHud.panelRadius)
        assertEquals(0.dp, swissDa.cameraHud.buttonRadius)
        assertEquals(0.dp, swissDa.sweep.titleCapRadius)
        assertFalse("SWISS desktopAdaptation must disable sweep elbow bar", swissDa.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose overridden SWISS", swissPack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, swissPack)
            val extra = buildLinkpointExtraColors(palette, swissPack, scheme)
            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val resolvedLook = LookResolver.resolve(
                    layout = swissPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                val da = resolvedLook.desktopAdaptation
                assertEquals("${palette.key} Swiss must retain sharp rule desktopAdaptation", swissDa, da)
                assertEquals(DesktopHeaderStyle.RULE, da.windowChrome.headerStyle)
                assertEquals(DesktopCornerStyle.SHARP, da.windowChrome.cornerStyle)
                assertEquals(0.dp, da.windowChrome.panelRadius)
                assertEquals(0.dp, da.windowChrome.controlRadius)
                assertEquals(1.dp, da.windowChrome.borderWidth)
                assertEquals(DesktopTextTransform.NONE, da.menuBar.textTransform)
                assertEquals(0.02f, da.menuBar.letterSpacingEm, 0.0001f)
                assertEquals(0.dp, da.menuBar.dropdownRadius)
                assertEquals(0.dp, da.taskbar.buttonRadius)
                assertEquals(0.dp, da.taskbar.quickChatBorderRadius)
                assertEquals(0.dp, da.cameraHud.panelRadius)
                assertEquals(0.dp, da.cameraHud.buttonRadius)
                assertEquals(0.dp, da.sweep.titleCapRadius)
                assertFalse("${palette.key} Swiss windowChrome.shadow must be disabled", da.windowChrome.shadow.enabled)
                assertFalse("${palette.key} Swiss menuBar.dropdownShadow must be disabled", da.menuBar.dropdownShadow.enabled)
                assertFalse("${palette.key} Swiss cameraHud.shadow must be disabled", da.cameraHud.shadow.enabled)
                assertFalse("${palette.key} Swiss sweep.showElbowBar must remain false", da.sweep.showElbowBar)

                val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(
                    desktopAdaptation = da,
                    flatOverlayChrome = resolvedLook.flatOverlayChrome,
                )
                assertEquals("${palette.key} Swiss menuBar dropdownShadow must be NONE", DesktopShadowSpec.NONE, menuBarChrome.dropdownShadow)
                assertEquals("${palette.key} Swiss menuBar dropdownShadowElevation must be 0.dp", 0.dp, menuBarChrome.dropdownShadowElevation)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/swiss active=$isActive shaded=$isShaded"
                        assertEquals("$tag headerStyle", DesktopHeaderStyle.RULE, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertFalse("$tag must never resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must never resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must never show elbow bar", chrome.showElbowBar)
                        assertFalse("$tag must never show elbow badge", chrome.elbowBadge.visible)
                        assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                        assertEquals("$tag titleCapRadius", 0.dp, chrome.titleCapRadius)
                        assertEquals("$tag borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("$tag sharp rectangle shape", RectangleShape, chrome.shape)
                        assertEquals("$tag actionButtonShape", RectangleShape, chrome.actionButtonShape)

                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val actionFg = ColorContrast.compositeOver(
                            foreground = chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                            background = chrome.titleBarBackground,
                        )
                        assertMinContrast(
                            "$tag actionButtonForeground on titleBarBackground",
                            actionFg,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }

        // Guard direct resolveFloaterChrome fallback when a non-Swiss DesktopAdaptation sets DEFAULT/LCARS/GLASS or showElbowBar=true
        val fallbackPalette = Palettes.byKey("material_design_dark")
        val fallbackScheme = buildLinkpointColorScheme(fallbackPalette, swissPack)
        val fallbackAdaptations = listOf(
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
            LayoutPacks.LCARS.desktopAdaptation,
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation,
        )
        for (fallbackDa in fallbackAdaptations) {
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val guarded = LookResolver.resolveFloaterChrome(
                        layout = swissPack,
                        colorScheme = fallbackScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = fallbackDa,
                    )
                    assertEquals(DesktopHeaderStyle.RULE, guarded.headerStyle)
                    assertEquals(DesktopCornerStyle.SHARP, guarded.cornerStyle)
                    assertEquals(0.dp, guarded.panelRadius)
                    assertEquals(0.dp, guarded.controlRadius)
                    assertEquals(0.dp, guarded.titleCapRadius)
                    assertEquals(RectangleShape, guarded.shape)
                    assertEquals(RectangleShape, guarded.actionButtonShape)
                    assertFalse(guarded.isSweepDesk)
                    assertFalse(guarded.isGlassChrome)
                    assertFalse(guarded.showElbowBar)
                    assertFalse(guarded.elbowBadge.visible)
                }
            }
        }
    }

    @Test
    fun brutalistResolvesSharpFlatDesktopAdaptationAndGuardedFloaterChromeAcrossAll64Palettes() {
        val brutalistPack = LayoutPacks.BRUTALIST
        val brutalistDa = brutalistPack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.FLAT, brutalistDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, brutalistDa.windowChrome.cornerStyle)
        assertEquals(0.dp, brutalistDa.windowChrome.panelRadius)
        assertEquals(0.dp, brutalistDa.windowChrome.controlRadius)
        assertEquals(1.dp, brutalistDa.windowChrome.borderWidth)
        assertFalse("BRUTALIST windowChrome shadow must be disabled", brutalistDa.windowChrome.shadow.enabled)
        assertEquals(DesktopTextTransform.UPPERCASE, brutalistDa.menuBar.textTransform)
        assertEquals(0.0f, brutalistDa.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(0.dp, brutalistDa.menuBar.dropdownRadius)
        assertFalse("BRUTALIST menuBar dropdownShadow must be disabled", brutalistDa.menuBar.dropdownShadow.enabled)
        assertEquals(0.dp, brutalistDa.taskbar.buttonRadius)
        assertEquals(0.dp, brutalistDa.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, brutalistDa.cameraHud.panelRadius)
        assertEquals(0.dp, brutalistDa.cameraHud.buttonRadius)
        assertFalse("BRUTALIST cameraHud shadow must be disabled", brutalistDa.cameraHud.shadow.enabled)
        assertEquals(0.dp, brutalistDa.sweep.titleCapRadius)
        assertFalse("BRUTALIST desktopAdaptation must disable sweep elbow bar", brutalistDa.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose overridden BRUTALIST", brutalistPack in LayoutPacks.ALL)
        assertEquals("LayoutPacks.byKey must expose overridden BRUTALIST", brutalistPack, LayoutPacks.byKey("brutalist"))

        val coveredStyles = mutableSetOf<DesktopCornerStyle>()
        for (palette in Palettes.ALL) {
            palette.desktopAdaptation?.windowChrome?.cornerStyle?.let { coveredStyles += it }
            val scheme = buildLinkpointColorScheme(palette, brutalistPack)
            val extra = buildLinkpointExtraColors(palette, brutalistPack, scheme)
            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val resolvedLook = LookResolver.resolve(
                    layout = brutalistPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                val da = resolvedLook.desktopAdaptation
                assertEquals("${palette.key} Brutalist must retain sharp flat desktopAdaptation", brutalistDa, da)

                val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(da)
                assertEquals(0.0f, menuBarChrome.letterSpacingEm, 0.0001f)
                assertEquals(DesktopTextTransform.UPPERCASE, menuBarChrome.textTransform)
                assertEquals(0.dp, menuBarChrome.dropdownRadius)
                assertEquals(RectangleShape, menuBarChrome.controlShape)
                assertEquals(RectangleShape, menuBarChrome.dropdownShape)
                assertEquals(0.dp, menuBarChrome.dropdownShadowElevation)
                assertTrue(menuBarChrome.height >= 24.dp)

                val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(da)
                assertEquals(0.dp, taskbarChrome.buttonRadius)
                assertEquals(RectangleShape, taskbarChrome.buttonShape)
                assertEquals(0.dp, taskbarChrome.quickChatBorderRadius)
                assertEquals(RectangleShape, taskbarChrome.quickChatShape)
                assertTrue(taskbarChrome.height >= 24.dp)

                val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(
                    desktopAdaptation = da,
                    flatOverlayChrome = resolvedLook.flatOverlayChrome,
                )
                assertEquals(0.dp, cameraHudChrome.panelRadius)
                assertEquals(RectangleShape, cameraHudChrome.panelShape)
                assertEquals(0.dp, cameraHudChrome.buttonRadius)
                assertEquals(RectangleShape, cameraHudChrome.buttonShape)
                assertEquals(0.dp, cameraHudChrome.shadowElevation)
                assertFalse(cameraHudChrome.shadow.enabled)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/brutalist active=$isActive shaded=$isShaded"
                        assertEquals("$tag headerStyle", DesktopHeaderStyle.FLAT, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertFalse("$tag must never resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must never resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must never show elbow bar", chrome.showElbowBar)
                        assertFalse("$tag must never show elbow badge", chrome.elbowBadge.visible)
                        assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                        assertEquals("$tag titleCapRadius", 0.dp, chrome.titleCapRadius)
                        assertEquals("$tag borderWidth", 1.dp, chrome.borderWidth)
                        assertEquals("$tag titleLetterSpacingEm", 0.0f, chrome.titleLetterSpacingEm, 0.0001f)
                        assertEquals("$tag sharp rectangle shape", RectangleShape, chrome.shape)
                        assertEquals("$tag actionButtonShape", RectangleShape, chrome.actionButtonShape)
                        assertEquals("$tag zero elevation", 0.dp, chrome.elevation)
                        assertFalse("$tag disabled shadow", chrome.shadow.enabled)

                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val actionFg = ColorContrast.compositeOver(
                            foreground = chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                            background = chrome.titleBarBackground,
                        )
                        assertMinContrast(
                            "$tag actionButtonForeground on titleBarBackground",
                            actionFg,
                            chrome.titleBarBackground,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
        assertTrue(
            "Expected canonical palettes to cover SHARP, ROUNDED, PILL, and QUIET",
            coveredStyles.containsAll(
                setOf(
                    DesktopCornerStyle.SHARP,
                    DesktopCornerStyle.ROUNDED,
                    DesktopCornerStyle.PILL,
                    DesktopCornerStyle.QUIET,
                ),
            ),
        )

        // Guard direct resolveFloaterChrome fallback when a non-Brutalist DesktopAdaptation sets DEFAULT/LCARS/GLASS or showElbowBar=true
        val fallbackPalette = Palettes.byKey("material_design_dark")
        val fallbackScheme = buildLinkpointColorScheme(fallbackPalette, brutalistPack)
        val fallbackAdaptations = listOf(
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
            LayoutPacks.LCARS.desktopAdaptation,
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation,
        )
        for (fallbackDa in fallbackAdaptations) {
            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val guarded = LookResolver.resolveFloaterChrome(
                        layout = brutalistPack,
                        colorScheme = fallbackScheme,
                        isActive = isActive,
                        isShaded = isShaded,
                        desktopAdaptation = fallbackDa,
                    )
                    assertEquals(DesktopHeaderStyle.FLAT, guarded.headerStyle)
                    assertEquals(DesktopCornerStyle.SHARP, guarded.cornerStyle)
                    assertEquals(0.dp, guarded.panelRadius)
                    assertEquals(0.dp, guarded.controlRadius)
                    assertEquals(0.dp, guarded.titleCapRadius)
                    assertEquals(1.dp, guarded.borderWidth)
                    assertEquals(0.0f, guarded.titleLetterSpacingEm, 0.0001f)
                    assertEquals(RectangleShape, guarded.shape)
                    assertEquals(RectangleShape, guarded.actionButtonShape)
                    assertEquals(0.dp, guarded.elevation)
                    assertFalse(guarded.shadow.enabled)
                    assertFalse(guarded.isSweepDesk)
                    assertFalse(guarded.isGlassChrome)
                    assertFalse(guarded.showElbowBar)
                    assertFalse(guarded.elbowBadge.visible)
                }
            }
        }
    }

    @Test
    fun stargateCommandFloaterChromeResolvesCutCornerShapesAndTacticalFrameFlag() {
        val scheme = buildLinkpointColorScheme(Palettes.byKey("ink"), LayoutPacks.STARGATE)
        val extra = buildLinkpointExtraColors(Palettes.byKey("ink"), LayoutPacks.STARGATE, scheme)
        val look = LookResolver.resolve(LayoutPacks.STARGATE, scheme, extra)

        val expandedActive = look.resolveFloaterChrome(isActive = true, isShaded = false)
        val shadedActive = look.resolveFloaterChrome(isActive = true, isShaded = true)
        val expandedInactive = look.resolveFloaterChrome(isActive = false, isShaded = false)
        val shadedInactive = look.resolveFloaterChrome(isActive = false, isShaded = true)

        assertEquals(CutCornerShape(6.dp), expandedActive.shape)
        assertEquals(CutCornerShape(4.dp), shadedActive.shape)
        assertEquals(CutCornerShape(6.dp), expandedInactive.shape)
        assertEquals(CutCornerShape(4.dp), shadedInactive.shape)
        for (chrome in listOf(expandedActive, shadedActive, expandedInactive, shadedInactive)) {
            assertEquals(CutCornerShape(4.dp), chrome.actionButtonShape)
            assertEquals(1.25.dp, chrome.borderWidth)
            assertTrue("Stargate floater must enable tactical frame", chrome.isStargateTacticalFrame)
            assertFalse("Stargate floater must not enable Cyberpunk corner ticks", chrome.isCyberpunkCornerTicksFrame)
            assertFalse("Stargate floater must not be LCARS sweep desk", chrome.isSweepDesk)
            assertFalse("Stargate floater must not show LCARS elbow badge", chrome.elbowBadge.visible)
            assertFalse("Stargate floater must not be bevel frame", chrome.isBevelFrame)
        }

        val cyberpunkScheme = buildLinkpointColorScheme(Palettes.byKey("ink"), LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(Palettes.byKey("ink"), LayoutPacks.CYBERPUNK, cyberpunkScheme)
        val cyberpunkLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberpunkScheme, cyberpunkExtra)
        val cyberpunkExpanded = cyberpunkLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val cyberpunkShaded = cyberpunkLook.resolveFloaterChrome(isActive = true, isShaded = true)
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, cyberpunkLook.chamferMode)
        assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, look.chamferMode)
        assertEquals(ChamferMode.NONE, LayoutPacks.POLISHED.chamferMode)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkExpanded.shape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkShaded.shape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkExpanded.actionButtonShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkShaded.actionButtonShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.cardShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.panelShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.tileShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkLook.feedShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.buttonShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.badgeShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.navIndicatorShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.inputShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.progressTrackShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.controlTrackShape)
        assertEquals(cyberpunkChamferShape(3.dp), cyberpunkLook.controlThumbShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkLook.checkboxShape)
        assertEquals(cyberpunkChamferShape(5.dp), cyberpunkLook.radioShape)
        assertEquals(cyberpunkChamferShape(6.dp), cyberpunkLook.avatarClipShape)
        assertEquals(CutCornerShape(6.dp), look.cardShape)
        assertEquals(CutCornerShape(8.dp), look.panelShape)
        assertEquals(CutCornerShape(5.dp), look.tileShape)
        assertEquals(CutCornerShape(6.dp), look.feedShape)
        assertEquals(CutCornerShape(4.dp), look.buttonShape)
        assertEquals(CutCornerShape(4.dp), look.badgeShape)
        assertEquals(CutCornerShape(4.dp), look.navIndicatorShape)
        assertEquals(CutCornerShape(4.dp), look.inputShape)
        assertEquals(CutCornerShape(4.dp), look.progressTrackShape)
        assertEquals(CutCornerShape(4.dp), look.controlTrackShape)
        assertEquals(CutCornerShape(3.dp), look.controlThumbShape)
        assertEquals(CutCornerShape(4.dp), look.checkboxShape)
        assertEquals(CutCornerShape(5.dp), look.radioShape)
        assertEquals(CutCornerShape(6.dp), look.avatarClipShape)
        assertEquals(1.25.dp, cyberpunkExpanded.borderWidth)
        assertEquals(1.25.dp, cyberpunkShaded.borderWidth)
        assertTrue(cyberpunkExpanded.isCyberpunkCornerTicksFrame)
        assertTrue(cyberpunkShaded.isCyberpunkCornerTicksFrame)
        assertFalse(cyberpunkExpanded.isStargateTacticalFrame)
        assertFalse(cyberpunkShaded.isStargateTacticalFrame)
    }

    @Test
    fun compactBoxPackResolvesElevatedSurfacesAndNeutralDividerWithoutRegressingTerminalOrBrutalist() {
        for (palette in Palettes.ALL) {
            // Compact Dock: mixed-case rounded CardStyle.BOX with ShadowPolicy.ELEVATED
            val compactCs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
            val compactExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT)
            val compactLook = LookResolver.resolve(LayoutPacks.COMPACT, compactCs, compactExtra)
            assertEquals("compact cardElevation must be 2.dp for ${palette.key}", 2.dp, compactLook.cardElevation)
            assertTrue("compact cardElevation must be > 0.dp for ${palette.key}", compactLook.cardElevation > 0.dp)
            assertEquals("compact tileSurface must use surfaceContainer for ${palette.key}", compactCs.surfaceContainer, compactLook.tileSurface)
            if (compactCs.surfaceContainer != compactCs.background) {
                assertTrue("compact tileSurface must separate from background for ${palette.key}", compactLook.tileSurface != compactCs.background)
            }
            assertEquals("compact sectionSurface must use surfaceContainerLow for ${palette.key}", compactCs.surfaceContainerLow, compactLook.sectionSurface)
            if (compactCs.surfaceContainerLow != compactCs.background) {
                assertTrue("compact sectionSurface must separate from background for ${palette.key}", compactLook.sectionSurface != compactCs.background)
            }
            assertEquals(
                "compact panelSurface must use surfaceContainer at 0.95 alpha for ${palette.key}",
                compactCs.surfaceContainer.copy(alpha = 0.95f),
                compactLook.panelSurface,
            )
            if (compactCs.surfaceContainer != compactCs.background) {
                assertTrue(
                    "compact panelSurface must separate from background for ${palette.key}",
                    compactLook.panelSurface.copy(alpha = 1f) != compactCs.background,
                )
            }
            assertEquals(
                "compact chipInactiveContainer must use surfaceContainerHigh for ${palette.key}",
                compactCs.surfaceContainerHigh,
                compactLook.chipInactiveContainer,
            )
            if (compactCs.surfaceContainerHigh != compactCs.background) {
                assertTrue(
                    "compact chipInactiveContainer must separate from background for ${palette.key}",
                    compactLook.chipInactiveContainer != compactCs.background,
                )
            }
            assertEquals(
                "compact inputContainer must use surfaceContainerLow for ${palette.key}",
                compactCs.surfaceContainerLow,
                compactLook.inputContainer,
            )
            if (compactCs.surfaceContainerLow != compactCs.background) {
                assertTrue(
                    "compact inputContainer must separate from background for ${palette.key}",
                    compactLook.inputContainer != compactCs.background,
                )
            }
            val expectedCompactDivider = ColorContrast.ensureMinContrast(
                compactCs.outlineVariant,
                compactLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "compact headerDividerColor must derive from outlineVariant for ${palette.key}",
                expectedCompactDivider,
                compactLook.headerDividerColor,
            )
            if (expectedCompactDivider != compactCs.primary) {
                assertTrue(
                    "compact headerDividerColor must not use colorScheme.primary for ${palette.key}",
                    compactLook.headerDividerColor != compactCs.primary,
                )
            }
            if (palette == Palettes.ALL.first()) {
                assertTrue("default palette compact tileSurface must separate from background", compactLook.tileSurface != compactCs.background)
                assertTrue("default palette compact sectionSurface must separate from background", compactLook.sectionSurface != compactCs.background)
                assertTrue("default palette compact panelSurface must separate from background", compactLook.panelSurface.copy(alpha = 1f) != compactCs.background)
                assertTrue("default palette compact chipInactiveContainer must separate from background", compactLook.chipInactiveContainer != compactCs.background)
                assertTrue("default palette compact inputContainer must separate from background", compactLook.inputContainer != compactCs.background)
                assertTrue("default palette compact headerDividerColor must not use primary", compactLook.headerDividerColor != compactCs.primary)
            }

            // Terminal: uppercase CardStyle.BOX keeps flat 0.dp elevation, background surfaces, and primary divider
            val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
            val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
            val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)
            assertEquals("terminal cardElevation must remain 0.dp for ${palette.key}", 0.dp, terminalLook.cardElevation)
            assertEquals("terminal tileSurface must remain background for ${palette.key}", terminalCs.background, terminalLook.tileSurface)
            assertEquals("terminal sectionSurface must remain background for ${palette.key}", terminalCs.background, terminalLook.sectionSurface)
            assertEquals(
                "terminal panelSurface must remain background at 0.95 alpha for ${palette.key}",
                terminalCs.background.copy(alpha = 0.95f),
                terminalLook.panelSurface,
            )
            assertEquals("terminal chipInactiveContainer must remain background for ${palette.key}", terminalCs.background, terminalLook.chipInactiveContainer)
            assertEquals("terminal inputContainer must remain background for ${palette.key}", terminalCs.background, terminalLook.inputContainer)
            val expectedTerminalDivider = ColorContrast.ensureMinContrast(
                terminalCs.primary,
                terminalLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "terminal headerDividerColor must remain derived from primary for ${palette.key}",
                expectedTerminalDivider,
                terminalLook.headerDividerColor,
            )

            // Brutalist: sharp uppercase CardStyle.BOX keeps flat 0.dp elevation, surfaceContainer surfaces, and outlineVariant divider
            val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
            val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
            assertEquals("brutalist cardElevation must remain 0.dp for ${palette.key}", 0.dp, brutalistLook.cardElevation)
            assertEquals("brutalist tileSurface must remain surfaceContainer for ${palette.key}", brutalistCs.surfaceContainer, brutalistLook.tileSurface)
            assertEquals("brutalist sectionSurface must remain surfaceContainer for ${palette.key}", brutalistCs.surfaceContainer, brutalistLook.sectionSurface)
            assertEquals(
                "brutalist panelSurface must remain opaque surfaceContainer for ${palette.key}",
                brutalistCs.surfaceContainer.copy(alpha = 1f),
                brutalistLook.panelSurface,
            )
            assertEquals(
                "brutalist viewportOverlaySurface must remain opaque surfaceContainer for ${palette.key}",
                brutalistCs.surfaceContainer.copy(alpha = 1f),
                brutalistLook.viewportOverlaySurface,
            )
            val brutalistFloaterChrome = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.BRUTALIST,
                colorScheme = brutalistCs,
                isActive = true,
                isShaded = false,
                highContrast = false,
            )
            assertEquals(
                "brutalist floater actionButtonAlpha must be 1.0f for ${palette.key}",
                1f,
                brutalistFloaterChrome.actionButtonAlpha,
                0.0001f,
            )
            val expectedBrutalistDivider = ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(
                "brutalist headerDividerColor must derive from outlineVariant for ${palette.key}",
                expectedBrutalistDivider,
                brutalistLook.headerDividerColor,
            )
        }
    }

    @Test
    fun chromeProfileSeparatesBrutalistTerminalPipBoyAndCompactDock() {
        assertEquals(ChromeProfile.BRUTALIST, LookResolver.chromeProfileFor(LayoutPacks.BRUTALIST))
        assertEquals(ChromeProfile.TERMINAL_CRT, LookResolver.chromeProfileFor(LayoutPacks.TERMINAL))
        assertEquals(ChromeProfile.TERMINAL_CRT, LookResolver.chromeProfileFor(LayoutPacks.PIP_BOY))
        assertEquals(ChromeProfile.STANDARD, LookResolver.chromeProfileFor(LayoutPacks.COMPACT))

        val firstPalette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(firstPalette, pack)
            val extra = buildLinkpointExtraColors(firstPalette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            val expectedProfile = when (pack.navChrome) {
                NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> ChromeProfile.TERMINAL_CRT
                NavChrome.BRUTALIST -> ChromeProfile.BRUTALIST
                else -> ChromeProfile.STANDARD
            }
            assertEquals("${pack.key} chromeProfileFor", expectedProfile, LookResolver.chromeProfileFor(pack))
            assertEquals("${pack.key} resolved.chromeProfile", expectedProfile, resolved.chromeProfile)
        }

        for (palette in Palettes.ALL) {
            // Brutalist: unblended surfaceContainer header, WCAG-verified onSurface fg, opaque 1dp outlineVariant borders & divider
            val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
            val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
            val (brutalistHeaderFg, brutalistHeaderBg) = LookResolver.headerColorsFor(
                LayoutPacks.BRUTALIST,
                brutalistCs.primary,
                brutalistCs,
                brutalistExtra,
            )
            val expectedBrutalistBorderColor = ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(ChromeProfile.BRUTALIST, brutalistLook.chromeProfile)
            assertEquals("${palette.key} Brutalist header bg must be unblended surfaceContainer", brutalistCs.surfaceContainer, brutalistHeaderBg)
            assertEquals(brutalistHeaderBg, brutalistLook.headerBackground)
            assertEquals(
                ColorContrast.ensureMinContrast(brutalistCs.onSurface, brutalistCs.surfaceContainer, ColorContrast.WCAG_AA_TEXT),
                brutalistHeaderFg,
            )
            assertEquals(brutalistHeaderFg, brutalistLook.headerForeground)
            assertEquals(BorderStroke(1.dp, expectedBrutalistBorderColor), brutalistLook.cardBorder)
            assertEquals(brutalistLook.cardBorder, brutalistLook.panelBorder)
            assertEquals(1f, (brutalistLook.cardBorder?.brush as? SolidColor)?.value?.alpha ?: 0f, 0.001f)
            assertEquals(expectedBrutalistBorderColor, brutalistLook.headerDividerColor)
            assertEquals(0.dp, brutalistLook.cardElevation)
            assertEquals(RectangleShape, brutalistLook.cardShape)
            assertEquals(RectangleShape, brutalistLook.panelShape)

            // Terminal & Pip-Boy: retain 0.14f accent header wash and primary accent borders/dividers
            for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val resolved = LookResolver.resolve(pack, cs, extra)
                val expectedBg = ColorContrast.blend(cs.background, cs.primary, 0.14f)
                val expectedFg = ColorContrast.ensureMinContrast(cs.primary, expectedBg, ColorContrast.WCAG_AA_TEXT)
                val expectedPrimaryBorder = ColorContrast.ensureMinContrast(
                    cs.primary,
                    resolved.cardContrastSurface,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertEquals(ChromeProfile.TERMINAL_CRT, resolved.chromeProfile)
                assertEquals("${palette.key} ${pack.key} headerBackground", expectedBg, resolved.headerBackground)
                assertEquals("${palette.key} ${pack.key} headerForeground", expectedFg, resolved.headerForeground)
                assertEquals(BorderStroke(pack.borderWidth.coerceAtLeast(1.dp), expectedPrimaryBorder), resolved.cardBorder)
                assertEquals(expectedPrimaryBorder, resolved.headerDividerColor)
            }

            // Compact Dock: STANDARD box profile with outlineVariant borders & divider
            val compactCs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT)
            val compactExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT)
            val compactLook = LookResolver.resolve(LayoutPacks.COMPACT, compactCs, compactExtra)
            val expectedCompactBorder = ColorContrast.ensureMinContrast(
                compactCs.outlineVariant,
                compactLook.cardContrastSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(ChromeProfile.STANDARD, compactLook.chromeProfile)
            assertEquals(compactCs.surfaceContainer, compactLook.headerBackground)
            assertEquals(BorderStroke(1.dp, expectedCompactBorder), compactLook.cardBorder)
            assertEquals(expectedCompactBorder, compactLook.headerDividerColor)
        }
    }

    @Test
    fun brutalistControlsAndSkinContractsEnforceCanonical1dpBorders() {
        assertEquals(1.dp, LayoutPacks.BRUTALIST.borderWidth)
        assertEquals(CardStyle.BOX, LayoutPacks.BRUTALIST.look.card)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
            val resolved = LookResolver.resolve(LayoutPacks.BRUTALIST, scheme, extra)
            assertEquals(
                "${palette.key} BRUTALIST controlBorderWidth must be 1.dp",
                1.dp,
                resolved.controlBorderWidth,
            )
            assertEquals(
                "${palette.key} Brutalist native control border width must match canonical 1.dp without a 2.dp floor",
                1.dp,
                resolveBrutalistControlBorderWidth(resolved),
            )
        }

        val root = loadSkinContractsRoot()
        val navBrutalist = root.getValue("navChrome").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "BRUTALIST" }
        val chromeEnums = root.getValue("chromeEnums").jsonObject
        val headerBrutalist = chromeEnums.getValue("LoginHeaderStyle").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "BRUTALIST_BLOCK" }
        val previewBrutalist = chromeEnums.getValue("PreviewCardChrome").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "BRUTALIST_FRAME" }

        val brutalistDescriptions = mapOf(
            "navChrome.BRUTALIST" to navBrutalist.getValue("description").jsonPrimitive.content,
            "chromeEnums.LoginHeaderStyle.BRUTALIST_BLOCK" to headerBrutalist.getValue("description").jsonPrimitive.content,
            "chromeEnums.PreviewCardChrome.BRUTALIST_FRAME" to previewBrutalist.getValue("description").jsonPrimitive.content,
        )
        for ((entryName, description) in brutalistDescriptions) {
            val normalized = description.lowercase()
            assertTrue("$entryName must describe 1dp borders: '$description'", "1dp" in normalized)
            assertFalse("$entryName must not describe thick borders: '$description'", "thick" in normalized)
            assertFalse("$entryName must not describe heavy borders: '$description'", "heavy" in normalized)
        }
    }

    @Test
    fun brutalistTypographyKeepsBodyStylesOnSansSerifInStandardAndLargeTypeModes() {
        assertEquals(PackFontRegistry.MONOSPACE, LayoutPacks.BRUTALIST.displayFontFamily)
        assertEquals(PackFontRegistry.SANS_SERIF, LayoutPacks.BRUTALIST.bodyFontFamily)
        assertEquals(0.0f, LayoutPacks.BRUTALIST.headerLetterSpacing, 0.0f)

        for (largeType in listOf(false, true)) {
            val typography = LayoutPacks.typographyFor(
                pack = LayoutPacks.BRUTALIST,
                largeTypeEnabled = largeType,
            )
            assertEquals("BRUTALIST bodyLarge (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.bodyLarge.fontFamily)
            assertEquals("BRUTALIST bodyMedium (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.bodyMedium.fontFamily)
            assertEquals("BRUTALIST bodySmall (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.bodySmall.fontFamily)
            assertEquals("BRUTALIST labelMedium (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.labelMedium.fontFamily)
            assertEquals("BRUTALIST labelSmall (largeType=$largeType)", PackFontRegistry.SANS_SERIF, typography.labelSmall.fontFamily)

            assertEquals("BRUTALIST displayLarge (largeType=$largeType)", PackFontRegistry.MONOSPACE, typography.displayLarge.fontFamily)
            assertEquals("BRUTALIST titleMedium (largeType=$largeType)", PackFontRegistry.MONOSPACE, typography.titleMedium.fontFamily)
            assertEquals("BRUTALIST labelLarge (largeType=$largeType)", PackFontRegistry.MONOSPACE, typography.labelLarge.fontFamily)
        }
    }

    @Test
    fun flatWireframeOverlayElevationCentralizedAcrossAll21LayoutPacks() {
        val palette = Palettes.ALL.first()
        val expectedFlatWireframeKeys = setOf(
            LayoutPacks.TERMINAL.key,
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.METRO.key,
        )
        val expectedWireframeHudKeys = setOf(LayoutPacks.TERMINAL.key, LayoutPacks.BRUTALIST.key)
        val expectedFlatOverlayKeys = setOf(
            LayoutPacks.TERMINAL.key,
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.METRO.key,
            LayoutPacks.SWISS.key,
        )

        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val expectedFlatWireframe = pack.key in expectedFlatWireframeKeys
            val expectedWireframeHud = pack.key in expectedWireframeHudKeys
            val expectedFlatOverlay = pack.key in expectedFlatOverlayKeys

            assertEquals("${pack.key} isFlatWireframeOverlay", expectedFlatWireframe, LookResolver.isFlatWireframeOverlay(pack))
            assertEquals("${pack.key} usesWireframeHudChrome", expectedWireframeHud, LookResolver.usesWireframeHudChrome(pack))
            assertEquals("${pack.key} isFlatOverlayChrome", expectedFlatOverlay, LookResolver.isFlatOverlayChrome(pack))
            assertEquals(
                "${pack.key} hudChipActiveCueThicknessFor must match resolved hudChipActiveBorderWidth",
                look.hudChipActiveBorderWidth,
                LookResolver.hudChipActiveCueThicknessFor(pack.navChrome),
            )
            if (pack == LayoutPacks.SWISS) {
                assertEquals("${pack.key} active HUD chip border width must remain 2.dp", 2.dp, look.hudChipActiveBorderWidth)
            }
            if (pack == LayoutPacks.RULE_RAIL) {
                assertEquals("${pack.key} active HUD chip border width must align to 1.dp hairline", 1.dp, look.hudChipActiveBorderWidth)
                val highContrastLook = LookResolver.resolve(
                    pack,
                    scheme,
                    extra,
                    palette.effects,
                    palette.desktopAdaptation,
                    highContrast = true,
                )
                assertEquals(
                    "${pack.key} high-contrast active HUD chip border width must preserve 2.dp floor",
                    2.dp,
                    highContrastLook.hudChipActiveBorderWidth,
                )
            }
            assertEquals("${pack.key} resolved.flatOverlayChrome", expectedFlatOverlay, look.flatOverlayChrome)
            val expectedOverlayShadowPolicy = if (expectedFlatOverlay) ShadowPolicy.NONE else pack.shadowPolicy
            assertEquals(
                "${pack.key} overlayShadowPolicyFor",
                expectedOverlayShadowPolicy,
                LookResolver.overlayShadowPolicyFor(pack),
            )
            assertEquals(
                "${pack.key} resolved.overlayShadowPolicy",
                expectedOverlayShadowPolicy,
                look.overlayShadowPolicy,
            )

            val dropdown = resolveThemedDropdownContainerStyle(look)
            val snackbar = resolveLinkpointSnackbarStyle(look, scheme)
            val hudShadow = resolveDesktopCameraHudShadowElevation(pack.cameraHud, flatOverlayChrome = look.flatOverlayChrome)
            val activeFloater = look.resolveFloaterChrome(isActive = true, isShaded = false)
            val inactiveFloater = look.resolveFloaterChrome(isActive = false, isShaded = false)

            if (expectedFlatOverlay) {
                assertEquals("${pack.key} dropdown tonal must be 0.dp", 0.dp, dropdown.tonalElevation)
                assertEquals("${pack.key} dropdown shadow must be 0.dp", 0.dp, dropdown.shadowElevation)
                assertNotNull("${pack.key} dropdown must retain border", dropdown.border)
                assertEquals("${pack.key} dropdown border width must be 1.dp", 1.dp, dropdown.border?.width)
                assertEquals("${pack.key} snackbar elevation must be 0.dp", 0.dp, snackbar.elevation)
                assertNotNull("${pack.key} snackbar must retain border", snackbar.border)
                assertEquals("${pack.key} camera HUD shadow must be 0.dp", 0.dp, hudShadow)
                assertEquals("${pack.key} active floater elevation must be 0.dp", 0.dp, activeFloater.elevation)
                assertEquals("${pack.key} inactive floater elevation must be 0.dp", 0.dp, inactiveFloater.elevation)
                assertEquals("${pack.key} active floater shadow must be NONE", DesktopShadowSpec.NONE, activeFloater.shadow)
                assertEquals("${pack.key} inactive floater shadow must be NONE", DesktopShadowSpec.NONE, inactiveFloater.shadow)
                assertNotNull("${pack.key} active floater must retain border", activeFloater.border)
                assertEquals("${pack.key} active floater border width must be 1.dp", 1.dp, activeFloater.borderWidth)
                assertNotNull("${pack.key} inactive floater must retain border", inactiveFloater.border)
                assertEquals("${pack.key} inactive floater border width must be 1.dp", 1.dp, inactiveFloater.borderWidth)
            } else if (pack.shadowPolicy == ShadowPolicy.ELEVATED) {
                assertTrue("${pack.key} elevated dropdown must preserve non-zero shadow", dropdown.shadowElevation > 0.dp)
                assertTrue("${pack.key} elevated snackbar must preserve >= 6.dp elevation", snackbar.elevation >= 6.dp)
                assertTrue("${pack.key} active floater elevation must remain > 0.dp", activeFloater.elevation > 0.dp)
                assertTrue("${pack.key} inactive floater elevation must remain > 0.dp", inactiveFloater.elevation > 0.dp)
                assertTrue(
                    "${pack.key} active floater elevation (${activeFloater.elevation}) must exceed inactive (${inactiveFloater.elevation})",
                    activeFloater.elevation > inactiveFloater.elevation,
                )
                assertTrue("${pack.key} active floater must preserve enabled shadow", activeFloater.shadow.enabled)
                assertTrue("${pack.key} inactive floater must preserve enabled shadow", inactiveFloater.shadow.enabled)
                if (pack == LayoutPacks.RULE_RAIL) {
                    val expectedWindowShadow = LayoutPacks.RULE_RAIL.desktopAdaptation.windowChrome.shadow
                    val expectedCameraHudShadow = LayoutPacks.RULE_RAIL.desktopAdaptation.cameraHud.shadow
                    val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(
                        desktopAdaptation = look.desktopAdaptation,
                        isSharpBevel = LookResolver.isSharpBevel(pack),
                        flatOverlayChrome = look.flatOverlayChrome,
                        isChamfer = look.look.card == CardStyle.CHAMFER,
                    )
                    val modalElevation = chromeElevationFor(
                        shadowPolicy = look.overlayShadowPolicy,
                        elevatedShadow = 12.dp,
                        bevelShadow = 3.dp,
                        flatOverlayChrome = look.flatOverlayChrome,
                    )
                    assertEquals("RULE_RAIL inline CardStyle.RULE card elevation must stay 0.dp", 0.dp, look.cardElevation)
                    assertTrue("RULE_RAIL chromeShadowElevation must be > 0.dp", look.chromeShadowElevation > 0.dp)
                    assertTrue("RULE_RAIL overlayShadowElevation must be > 0.dp", look.overlayShadowElevation > 0.dp)
                    assertEquals(
                        "RULE_RAIL dropdown shadow must match overlayShadowElevation",
                        look.overlayShadowElevation,
                        dropdown.shadowElevation,
                    )
                    assertEquals("RULE_RAIL active floater must keep RectangleShape", RectangleShape, activeFloater.shape)
                    assertEquals("RULE_RAIL inactive floater must keep RectangleShape", RectangleShape, inactiveFloater.shape)
                    assertEquals("RULE_RAIL active floater shadow must match ART_DECO_DESKTOP_ADAPTATION", expectedWindowShadow, activeFloater.shadow)
                    assertTrue(
                        "RULE_RAIL inactive floater shadow blur (${inactiveFloater.shadow.blurRadius}) must be dimmed below active (${expectedWindowShadow.blurRadius})",
                        inactiveFloater.shadow.blurRadius < expectedWindowShadow.blurRadius,
                    )
                    assertEquals("RULE_RAIL camera HUD shadow must match ART_DECO_DESKTOP_ADAPTATION", expectedCameraHudShadow, cameraHudChrome.shadow)
                    assertTrue("RULE_RAIL camera HUD shadowElevation must be > 0.dp", cameraHudChrome.shadowElevation > 0.dp)
                    assertTrue("RULE_RAIL camera HUD helper shadow must be > 0.dp", hudShadow > 0.dp)
                    assertTrue("RULE_RAIL modal chromeElevationFor shadow must be > 0.dp", modalElevation.shadow > 0.dp)
                }
            }
        }
    }

    @Test
    fun ruleRailSeparatesChromeAndOverlayShadowsFromFlatCardsAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, cs)
            val look = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra)
            assertEquals("${palette.key} RULE_RAIL cardElevation must stay 0.dp", 0.dp, look.cardElevation)
            assertTrue("${palette.key} RULE_RAIL chromeShadowElevation must be > 0.dp", look.chromeShadowElevation > 0.dp)
            assertTrue("${palette.key} RULE_RAIL overlayShadowElevation must be > 0.dp", look.overlayShadowElevation > 0.dp)
        }
    }

    @Test
    fun linearProgressStyleUsesButtCapsAndSuppressesStopIndicatorForRectangleTracks() {
        val palette = Palettes.ALL.first()
        var rectangleCount = 0
        var chamferedCount = 0
        var roundedCount = 0

        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val style = resolveThemedLinearProgressStyle(look.progressTrackShape)

            if (look.progressTrackShape == RectangleShape || look.progressTrackShape is CutCornerShape) {
                if (look.progressTrackShape == RectangleShape) {
                    rectangleCount++
                } else {
                    chamferedCount++
                }
                assertEquals("${pack.key} angular progress track must use StrokeCap.Butt", StrokeCap.Butt, style.strokeCap)
                assertEquals("${pack.key} angular progress track must use 0.dp gap", 0.dp, style.gapSize)
                assertTrue("${pack.key} angular progress track must suppress stop indicator", style.suppressStopIndicator)
            } else {
                if (look.progressTrackShape is RoundedCornerShape) {
                    roundedCount++
                }
                assertEquals(
                    "${pack.key} rounded progress track must keep Material 3 stroke cap",
                    ProgressIndicatorDefaults.LinearStrokeCap,
                    style.strokeCap,
                )
                assertNull(
                    "${pack.key} rounded progress track must keep Material 3 default gap size",
                    style.gapSize,
                )
                assertFalse(
                    "${pack.key} rounded progress track must preserve Material 3 stop indicator",
                    style.suppressStopIndicator,
                )
            }
        }

        assertTrue("Expected at least one RectangleShape progress track pack", rectangleCount > 0)
        assertTrue("Expected at least one CutCornerShape progress track pack", chamferedCount > 0)
        assertTrue("Expected at least one RoundedCornerShape progress track pack", roundedCount > 0)

        val swissScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, swissScheme)
        val swissLook = LookResolver.resolve(LayoutPacks.SWISS, swissScheme, swissExtra, palette.effects, palette.desktopAdaptation)
        assertEquals(RectangleShape, swissLook.progressTrackShape)
        val swissStyle = resolveThemedLinearProgressStyle(swissLook.progressTrackShape)
        assertEquals(StrokeCap.Butt, swissStyle.strokeCap)
        assertEquals(0.dp, swissStyle.gapSize)
        assertTrue(swissStyle.suppressStopIndicator)

        val cyberpunkScheme = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, cyberpunkScheme)
        val cyberpunkLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberpunkScheme, cyberpunkExtra, palette.effects, palette.desktopAdaptation)
        assertTrue("CYBERPUNK progressTrackShape must be CutCornerShape", cyberpunkLook.progressTrackShape is CutCornerShape)
        val cyberpunkStyle = resolveThemedLinearProgressStyle(cyberpunkLook.progressTrackShape)
        assertEquals(StrokeCap.Butt, cyberpunkStyle.strokeCap)
        assertEquals(0.dp, cyberpunkStyle.gapSize)
        assertTrue(cyberpunkStyle.suppressStopIndicator)

        val customChamferStyle = resolveThemedLinearProgressStyle(CutCornerShape(8.dp))
        assertEquals(StrokeCap.Butt, customChamferStyle.strokeCap)
        assertEquals(0.dp, customChamferStyle.gapSize)
        assertTrue(customChamferStyle.suppressStopIndicator)
    }

    @Test
    fun metroDesktopChromePreservesSharpFlatShadowFreeContractAcrossAllPalettes() {
        val metro = LayoutPacks.METRO
        val expectedDa = requireNotNull(Palettes.byKey("metro").desktopAdaptation)

        assertTrue("METRO must resolve isFlatWireframeOverlay = true", LookResolver.isFlatWireframeOverlay(metro))
        assertFalse("METRO must keep usesWireframeHudChrome = false for TOP_PIVOT HUD chips", LookResolver.usesWireframeHudChrome(metro))

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metro)
            val extra = buildLinkpointExtraColors(palette, metro, scheme)
            val look = LookResolver.resolve(metro, scheme, extra, palette.effects, palette.desktopAdaptation)

            assertEquals("METRO/${palette.key} must preserve canonical desktopAdaptation", expectedDa, look.desktopAdaptation)
            assertTrue("METRO/${palette.key} must set flatOverlayChrome = true", look.flatOverlayChrome)
            assertEquals("METRO/${palette.key} must retain TOP_PIVOT 3.dp HUD chip cue", 3.dp, look.hudChipActiveBorderWidth)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "METRO/${palette.key} active=$isActive shaded=$isShaded"
                    assertEquals("$tag shape must be RectangleShape", RectangleShape, chrome.shape)
                    assertEquals("$tag elevation must be 0.dp", 0.dp, chrome.elevation)
                    assertEquals("$tag shadow must be DesktopShadowSpec.NONE", DesktopShadowSpec.NONE, chrome.shadow)
                    assertEquals("$tag headerStyle must be FLAT", DesktopHeaderStyle.FLAT, chrome.headerStyle)
                    assertEquals("$tag cornerStyle must be SHARP", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                    assertEquals("$tag actionButtonShape must be RectangleShape", RectangleShape, chrome.actionButtonShape)
                    val border = chrome.border
                    assertNotNull("$tag must retain WCAG AA contrast border", border)
                    assertTrue("$tag border width must be >= 1.dp", border!!.width >= 1.dp)
                    val borderColor = (border.brush as androidx.compose.ui.graphics.SolidColor).value
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderColor,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = look.desktopAdaptation,
                isSharpBevel = false,
                flatOverlayChrome = look.flatOverlayChrome,
            )
            assertEquals("METRO/${palette.key} cameraHud panelRadius must be 0.dp", 0.dp, hudChrome.panelRadius)
            assertEquals("METRO/${palette.key} cameraHud buttonRadius must be 0.dp", 0.dp, hudChrome.buttonRadius)
            assertEquals("METRO/${palette.key} cameraHud panelShape must be RectangleShape", RectangleShape, hudChrome.panelShape)
            assertEquals("METRO/${palette.key} cameraHud buttonShape must be RectangleShape", RectangleShape, hudChrome.buttonShape)
            assertEquals("METRO/${palette.key} cameraHud shadow must be NONE", DesktopShadowSpec.NONE, hudChrome.shadow)
            assertEquals("METRO/${palette.key} cameraHud shadowElevation must be 0.dp", 0.dp, hudChrome.shadowElevation)

            val menuBar = LookResolver.resolveDesktopMenuBarChrome(desktopAdaptation = look.desktopAdaptation)
            assertEquals("METRO/${palette.key} menuBar textTransform must be LOWERCASE", DesktopTextTransform.LOWERCASE, menuBar.textTransform)
            assertEquals("METRO/${palette.key} menuBar controlShape must be RectangleShape", RectangleShape, menuBar.controlShape)
            assertEquals("METRO/${palette.key} menuBar dropdownShape must be RectangleShape", RectangleShape, menuBar.dropdownShape)
            assertEquals("METRO/${palette.key} menuBar dropdownShadowElevation must be 0.dp", 0.dp, menuBar.dropdownShadowElevation)

            val taskbar = LookResolver.resolveDesktopTaskbarChrome(desktopAdaptation = look.desktopAdaptation)
            assertEquals("METRO/${palette.key} taskbar buttonShape must be RectangleShape", RectangleShape, taskbar.buttonShape)
            assertEquals("METRO/${palette.key} taskbar quickChatShape must be RectangleShape", RectangleShape, taskbar.quickChatShape)
        }
    }

    @Test
    fun allElevenSharpPacksResolveNonCircularStatusIndicatorAndSwatchShapesWhileRoundedPacksKeepCircleShape() {
        val palette = Palettes.ALL.first()
        val sharpPacks = LayoutPacks.ALL.filter { it.cornerProfile == CornerProfile.SHARP }
        val nonSharpPacks = LayoutPacks.ALL.filter { it.cornerProfile != CornerProfile.SHARP }

        assertEquals(
            "Expected 11 CornerProfile.SHARP canonical layout packs",
            11,
            sharpPacks.size,
        )
        assertEquals(
            "Expected 10 non-SHARP canonical layout packs",
            10,
            nonSharpPacks.size,
        )

        for (pack in sharpPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve hudStatusIndicatorShape to CircleShape",
                CircleShape,
                resolved.hudStatusIndicatorShape,
            )
            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve hudStatusIndicatorShape to pill RoundedCornerShape(999.dp)",
                RoundedCornerShape(999.dp),
                resolved.hudStatusIndicatorShape,
            )
            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve swatchShape to CircleShape",
                CircleShape,
                resolved.swatchShape,
            )
            assertNotEquals(
                "Sharp pack ${pack.key} must not resolve swatchShape to pill RoundedCornerShape(999.dp)",
                RoundedCornerShape(999.dp),
                resolved.swatchShape,
            )

            when {
                pack.look.card == CardStyle.CHAMFER -> {
                    assertTrue(
                        "Chamfer sharp pack ${pack.key} hudStatusIndicatorShape must be CutCornerShape, was ${resolved.hudStatusIndicatorShape}",
                        resolved.hudStatusIndicatorShape is CutCornerShape,
                    )
                    assertTrue(
                        "Chamfer sharp pack ${pack.key} swatchShape must be CutCornerShape, was ${resolved.swatchShape}",
                        resolved.swatchShape is CutCornerShape,
                    )
                }

                pack.cornerSmall == 0.dp -> {
                    assertEquals(
                        "Zero-corner sharp pack ${pack.key} hudStatusIndicatorShape must be RectangleShape",
                        RectangleShape,
                        resolved.hudStatusIndicatorShape,
                    )
                    assertEquals(
                        "Zero-corner sharp pack ${pack.key} swatchShape must be RectangleShape",
                        RectangleShape,
                        resolved.swatchShape,
                    )
                }

                else -> {
                    assertEquals(
                        "Small-radius sharp pack ${pack.key} hudStatusIndicatorShape must cap at 2.dp",
                        RoundedCornerShape(pack.cornerSmall.coerceAtMost(2.dp)),
                        resolved.hudStatusIndicatorShape,
                    )
                    assertEquals(
                        "Small-radius sharp pack ${pack.key} swatchShape must match badgeShape",
                        resolved.badgeShape,
                        resolved.swatchShape,
                    )
                }
            }
        }

        for (pack in nonSharpPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)

            assertEquals(
                "Non-sharp pack ${pack.key} must preserve CircleShape for hudStatusIndicatorShape",
                CircleShape,
                resolved.hudStatusIndicatorShape,
            )
            assertEquals(
                "Non-sharp pack ${pack.key} must preserve CircleShape for swatchShape",
                CircleShape,
                resolved.swatchShape,
            )
        }
    }

    @Test
    fun resolveFloaterChromeMacAquaEnforcesTokensAndContrastAcrossAllPalettes() {
        val pack = CanonicalLayoutPacks.MAC_AQUA
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            val resolvedLook = LookResolver.resolve(pack, scheme, extra, palette.effects, palette.desktopAdaptation)
            val pinstripeBase = scheme.surfaceContainerHigh
            val pinstripeStripe = ColorContrast.compositeOver(
                foreground = scheme.onSurface.copy(alpha = 0.10f),
                background = pinstripeBase,
            )

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "${palette.key}/mac_aqua active=$isActive shaded=$isShaded"
                    assertTrue("$tag must enable isMacAquaChrome", chrome.isMacAquaChrome)
                    assertFalse("$tag must not be glass chrome", chrome.isGlassChrome)
                    assertFalse("$tag must not be bevel frame", chrome.isBevelFrame)
                    assertEquals("$tag must use TRAFFIC_LIGHT action style", FloaterActionButtonStyle.TRAFFIC_LIGHT, chrome.actionButtonStyle)
                    assertEquals("$tag must use porcelain surfaceContainerLowest body", scheme.surfaceContainerLowest, chrome.windowSurface)
                    val expectedShape = RoundedCornerShape(if (isShaded) pack.cornerSmall else pack.cornerMedium)
                    assertEquals("$tag shape", expectedShape, chrome.shape)
                    assertEquals(
                        "$tag titleBarBackground",
                        if (isActive) scheme.surfaceContainerHigh else scheme.surfaceContainer,
                        chrome.titleBarBackground,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on titleBarBackground",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on pinstripeBase",
                        chrome.titleBarForeground,
                        pinstripeBase,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on pinstripeStripe",
                        chrome.titleBarForeground,
                        pinstripeStripe,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderBrush = chrome.border?.brush as? SolidColor
                    assertNotNull("$tag must emit solid border", borderBrush)
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderBrush!!.value,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    private fun assertMinContrast(
        label: String,
        fg: androidx.compose.ui.graphics.Color,
        bg: androidx.compose.ui.graphics.Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ratio ${"%.2f".format(ratio)}:1 is below ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - 0.01,
        )
    }

    private fun assertTwoColorFocusContrast(
        label: String,
        ring: androidx.compose.ui.graphics.Color,
        halo: androidx.compose.ui.graphics.Color,
        bg: androidx.compose.ui.graphics.Color,
        minRatio: Double,
    ) {
        val bestRatio = maxOf(
            ColorContrast.contrastRatio(ring, bg),
            ColorContrast.contrastRatio(halo, bg),
        )
        assertTrue(
            "$label best two-color contrast ratio ${"%.2f".format(bestRatio)}:1 is below ${"%.1f".format(minRatio)}:1",
            bestRatio >= minRatio - 0.01,
        )
    }

    @Test
    fun frostedPacksMeetCompositeEnvelopeWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )

        fun frostedEnvelope(
            look: ResolvedLook,
            extra: LinkpointColors,
            baseSurface: Color,
            alpha: Float,
            refractionStrength: Float,
        ): List<Color> {
            val baseWithOverlay = if (look.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = baseSurface,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                baseSurface
            }
            val resolvedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = baseWithOverlay,
                alpha = alpha,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
            return listOf(baseSurface.copy(alpha = 1f)) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = resolvedTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
        }

        for (pack in frostedPacks) {
            assertEquals("${pack.key} must resolve SurfaceTreatment.FROSTED", SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(pack))
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects)

                val cardEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = look.cardContrastSurface,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )
                for (bg in cardEnvelope) {
                    assertMinContrast("$tag textButtonContent", look.textButtonContent, bg, ColorContrast.WCAG_AA_TEXT)
                }

                val chipEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = look.chipInactiveContainer,
                    alpha = 0.76f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                ) + cardEnvelope
                for (bg in chipEnvelope) {
                    assertMinContrast("$tag chipInactiveContent", look.chipInactiveContent, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag chipBorderColor", look.chipBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                val segRefBg = if (look.segInactiveContainer == Color.Transparent) cs.surface else look.segInactiveContainer
                val segEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = segRefBg,
                    alpha = 0.72f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                ) + cardEnvelope
                for (bg in segEnvelope) {
                    assertMinContrast("$tag segInactiveContent", look.segInactiveContent, bg, ColorContrast.WCAG_AA_TEXT)
                }

                val inputEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = look.inputContainer,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                ) + cardEnvelope
                for (bg in inputEnvelope) {
                    assertMinContrast("$tag inputTextColor", look.inputTextColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag inputPlaceholderColor", look.inputPlaceholderColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag inputFocusedBorder", look.inputFocusedBorder, bg, ColorContrast.WCAG_AA_CHROME)
                    assertMinContrast("$tag inputUnfocusedBorder", look.inputUnfocusedBorder, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // Verify frosted control surface tint, surface polarity, overlay-before-calibration,
                // foreground calibration, and rim border resolution across all frosted controls
                val controlSpecs = listOf(
                    Triple("textField", look.inputContainer, ColorContrast.LIQUID_GLASS_CARD_ALPHA),
                    Triple("chip", look.chipInactiveContainer, 0.76f),
                    Triple("tabRow", cs.surfaceContainerHigh, ColorContrast.LIQUID_GLASS_CARD_ALPHA),
                    Triple("tonalIconBtn", cs.secondaryContainer, 0.80f),
                    Triple("segBar", segRefBg, 0.72f),
                )
                for ((controlName, baseContainer, alpha) in controlSpecs) {
                    val spec = resolveFrostedControlSurface(
                        baseContainer = baseContainer,
                        alpha = alpha,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        rawBorderColor = cs.outlineVariant,
                        look = look,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                    )
                    assertEquals("$tag $controlName pre-overlaid tint must equal effectiveTint", spec.tint, spec.effectiveTint)
                    assertEquals(
                        "$tag $controlName polarity must derive from baseContainer",
                        ColorContrast.isLightSurface(baseContainer),
                        spec.isLight,
                    )
                    for (bg in spec.compositeEnvelope) {
                        assertMinContrast("$tag $controlName rimBorder", spec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                    }
                }

                // Selected ThemedChip: derives polarity from primary active container, calibrates foreground >= 4.5:1,
                // and routes enabled active frosted rim through frostedChipSurface.rimBorderColor >= look.chromeFloor
                val stateTokens = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    highContrast = false,
                )
                val selectedChipSpec = resolveFrostedControlSurface(
                    baseContainer = look.chipActiveContainer,
                    alpha = 0.88f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = look.chipBorderColor,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                assertEquals(
                    "$tag selectedChip polarity must match ColorContrast.isLightSurface(chipActiveContainer)",
                    ColorContrast.isLightSurface(look.chipActiveContainer),
                    selectedChipSpec.isLight,
                )
                val selectedChipRim = resolveThemedChipFrostedRimColor(
                    frostedChipSurface = selectedChipSpec,
                    enabled = true,
                    isActiveVisual = true,
                    stateTokens = stateTokens,
                )
                assertEquals(
                    "$tag enabled active frosted chip must use calibrated rimBorderColor",
                    selectedChipSpec.rimBorderColor,
                    selectedChipRim,
                )
                assertEquals(
                    "$tag disabled active frosted chip must preserve chipDisabledSelectedBorderColor",
                    stateTokens.chipDisabledSelectedBorderColor,
                    resolveThemedChipFrostedRimColor(
                        frostedChipSurface = selectedChipSpec,
                        enabled = false,
                        isActiveVisual = true,
                        stateTokens = stateTokens,
                    ),
                )
                val selectedChipFg = selectedChipSpec.calibrateForeground(look.chipActiveContent)
                for (bg in selectedChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag selectedChip fg", selectedChipFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag selectedChip rimBorder", selectedChipRim, bg, look.chromeFloor)
                }

                // Nested active frosted chip border meets look.chromeFloor against the nested inset envelope
                val nestedActiveBorder = resolveNestedFrostedActiveChipBorderColor(
                    look = look,
                    colorScheme = cs,
                    isLight = look.isLight,
                )
                val nestedActiveEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = cs,
                    isLight = look.isLight,
                    insetColor = look.chipActiveContainer.copy(alpha = 0.88f),
                )
                for (bg in nestedActiveEnvelope) {
                    assertMinContrast("$tag nestedActiveChip border", nestedActiveBorder, bg, look.chromeFloor)
                }

                // Custom accent active frosted chip via resolveThemedChipAccentLook also meets look.chromeFloor
                val accentLook = resolveThemedChipAccentLook(
                    look = look,
                    colorScheme = cs,
                    accent = cs.tertiary,
                )
                val accentChipSpec = resolveFrostedControlSurface(
                    baseContainer = accentLook.chipActiveContainer,
                    alpha = 0.88f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = accentLook.chipBorderColor,
                    look = accentLook,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                val accentChipRim = resolveThemedChipFrostedRimColor(
                    frostedChipSurface = accentChipSpec,
                    enabled = true,
                    isActiveVisual = true,
                    stateTokens = stateTokens,
                )
                for (bg in accentChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag accent selectedChip rimBorder", accentChipRim, bg, accentLook.chromeFloor)
                }

                // High Contrast mode: active standalone & nested frosted chip rims honor look.chromeFloor (4.5:1)
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, palette.effects, highContrast = true)
                val hcStateTokens = ThemedControlStateTokens.resolve(
                    look = hcLook,
                    colorScheme = hcCs,
                    highContrast = true,
                )
                val hcSelectedChipSpec = resolveFrostedControlSurface(
                    baseContainer = hcLook.chipActiveContainer,
                    alpha = 0.88f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = hcLook.chipBorderColor,
                    look = hcLook,
                    highlight = hcExtra.specularHighlight,
                    isLight = hcExtra.isLight,
                )
                val hcSelectedChipRim = resolveThemedChipFrostedRimColor(
                    frostedChipSurface = hcSelectedChipSpec,
                    enabled = true,
                    isActiveVisual = true,
                    stateTokens = hcStateTokens,
                )
                assertEquals(
                    "$tag HC enabled active frosted chip must use calibrated rimBorderColor",
                    hcSelectedChipSpec.rimBorderColor,
                    hcSelectedChipRim,
                )
                for (bg in hcSelectedChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag HC selectedChip rimBorder", hcSelectedChipRim, bg, hcLook.chromeFloor)
                }
                val hcNestedActiveBorder = resolveNestedFrostedActiveChipBorderColor(
                    look = hcLook,
                    colorScheme = hcCs,
                    isLight = hcLook.isLight,
                )
                val hcNestedActiveEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = hcLook,
                    colorScheme = hcCs,
                    isLight = hcLook.isLight,
                    insetColor = hcLook.chipActiveContainer.copy(alpha = 0.88f),
                )
                for (bg in hcNestedActiveEnvelope) {
                    assertMinContrast("$tag HC nestedActiveChip border", hcNestedActiveBorder, bg, hcLook.chromeFloor)
                }

                // Inactive ThemedChip: text >= 4.5:1 and rim border >= 3.0:1
                val inactiveChipSpec = resolveFrostedControlSurface(
                    baseContainer = look.chipInactiveContainer,
                    alpha = 0.76f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = look.chipBorderColor,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                assertEquals(
                    "$tag disabled inactive frosted chip must preserve chipDisabledBorderColor",
                    stateTokens.chipDisabledBorderColor,
                    resolveThemedChipFrostedRimColor(
                        frostedChipSurface = inactiveChipSpec,
                        enabled = false,
                        isActiveVisual = false,
                        stateTokens = stateTokens,
                    ),
                )
                val inactiveChipFg = inactiveChipSpec.calibrateForeground(look.chipInactiveContent)
                for (bg in inactiveChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag inactiveChip fg", inactiveChipFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag inactiveChip rimBorder", inactiveChipSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // ThemedFilledTonalIconButton: calibrated onSecondaryContainer >= 4.5:1 and rim >= 3.0:1
                val tonalIconSpec = resolveFrostedControlSurface(
                    baseContainer = cs.secondaryContainer,
                    alpha = 0.80f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = cs.outlineVariant,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                val tonalIconFg = tonalIconSpec.calibrateForeground(cs.onSecondaryContainer)
                for (bg in tonalIconSpec.compositeEnvelope) {
                    assertMinContrast("$tag tonalIconBtn fg", tonalIconFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag tonalIconBtn rimBorder", tonalIconSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // ThemedButton(OUTLINED): text >= 4.5:1 and rim border >= 3.0:1
                val outlinedBtnSpec = resolveFrostedControlSurface(
                    baseContainer = cs.surfaceContainerHigh,
                    alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
                    rawBorderColor = look.outlinedButtonBorder,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                val outlinedBtnFg = outlinedBtnSpec.calibrateForeground(look.outlinedButtonContent)
                for (bg in outlinedBtnSpec.compositeEnvelope) {
                    assertMinContrast("$tag outlinedBtn fg", outlinedBtnFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag outlinedBtn rimBorder", outlinedBtnSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // Elevated frosted surface (Modifier.themedSurfaceTreatment): cardContentColor, onSurface, onSurfaceVariant >= 4.5:1, rim >= 3.0:1
                val elevatedSurfaceSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = cs.surfaceContainerHigh,
                    isLight = extra.isLight,
                    colorScheme = cs,
                    frostedRimBorderColor = cs.outlineVariant,
                    rawContentColor = look.cardContentColor,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
                for (bg in elevatedSurfaceSpec.compositeEnvelope) {
                    assertMinContrast("$tag elevatedSurface cardContentColor", elevatedSurfaceSpec.contentColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag elevatedSurface onSurface", elevatedSurfaceSpec.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag elevatedSurface onSurfaceVariant", elevatedSurfaceSpec.onSurfaceVariant, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag elevatedSurface rimBorder", elevatedSurfaceSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // ParcelAudioBar: title >= 4.5:1, icons >= 4.5:1, and rim border >= 3.0:1
                val parcelAudioHighlight = if (extra.isLight) cs.surfaceContainerLowest else extra.specularHighlight
                val parcelAudioSpec = resolveParcelAudioBarFrostedSurface(
                    colorScheme = cs,
                    look = look,
                    highlight = parcelAudioHighlight,
                    isLight = extra.isLight,
                )
                for (bg in parcelAudioSpec.surface.compositeEnvelope) {
                    assertMinContrast("$tag parcelAudioBar title", parcelAudioSpec.titleColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag parcelAudioBar secondaryIcon", parcelAudioSpec.secondaryIconColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag parcelAudioBar liveIcon", parcelAudioSpec.liveIconColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag parcelAudioBar rimBorder", parcelAudioSpec.surface.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }
            }
        }

        // MAC_AQUA must remain SurfaceTreatment.AQUA_PORCELAIN (excluded from frosted clamping)
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA))
    }

    @Test
    fun artDecoRuleHeaderColorsUseWcagVerifiedAccentAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(HeadStyle.RULE, LayoutPacks.RULE_RAIL.look.head)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${LayoutPacks.RULE_RAIL.key}"
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val (headerFg, headerBg) = LookResolver.headerColorsFor(
                LayoutPacks.RULE_RAIL,
                cs.primary,
                cs,
                extra,
            )
            val expectedFg = ColorContrast.ensureMinContrast(
                cs.primary,
                cs.surfaceContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertEquals("$tag HeadStyle.RULE header bg must use surfaceContainer", cs.surfaceContainer, headerBg)
            assertEquals("$tag HeadStyle.RULE header fg must use WCAG-verified accent", expectedFg, headerFg)
            assertMinContrast("$tag HeadStyle.RULE header fg vs bg", headerFg, headerBg, ColorContrast.WCAG_AA_TEXT)

            val resolved = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra)
            assertEquals("$tag resolved headerBackground must match headerColorsFor", headerBg, resolved.headerBackground)
            assertEquals("$tag resolved headerForeground must match headerColorsFor", headerFg, resolved.headerForeground)
        }

        // Canonical Art Deco palette must keep raw gold tokens unaltered by contrast fallbacks.
        val decoPalette = Palettes.byKey("deco")
        val decoCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val decoExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL)
        val (decoHeaderFg, decoHeaderBg) = LookResolver.headerColorsFor(
            LayoutPacks.RULE_RAIL,
            decoCs.primary,
            decoCs,
            decoExtra,
        )
        assertEquals("paletteDeco header bg must be surfaceContainer", decoCs.surfaceContainer, decoHeaderBg)
        assertEquals("paletteDeco header fg must preserve raw primary gold", decoCs.primary, decoHeaderFg)
        assertEquals(
            "paletteDeco primary on surface must remain unaltered by WCAG AA guard",
            decoCs.primary,
            ColorContrast.ensureMinContrast(decoCs.primary, decoCs.surface, ColorContrast.WCAG_AA_TEXT),
        )
        assertEquals(
            "paletteDeco primary on surfaceContainerLow must remain unaltered by WCAG AA guard",
            decoCs.primary,
            ColorContrast.ensureMinContrast(decoCs.primary, decoCs.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT),
        )
        assertEquals(
            "paletteDeco onPrimaryContainer on primaryContainer must remain unaltered by WCAG AA guard",
            decoCs.onPrimaryContainer,
            ColorContrast.bestOnColor(
                container = decoCs.primaryContainer,
                preferred = decoCs.onPrimaryContainer,
                alternate = decoCs.onSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            ),
        )
    }

    @Test
    fun metroFlatCardAndTileBorderRoutingSuppressesBoxStrokesAndRoutesAccentBar() {
        val metro = LayoutPacks.METRO
        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${metro.key}"
            val cs = buildLinkpointColorScheme(palette, metro)
            val extra = buildLinkpointExtraColors(palette, metro)
            val look = LookResolver.resolve(metro, cs, extra)
            val solidBorder = look.borderStroke(cs.outlineVariant)
            val tintedBorderColor = cs.primary.copy(alpha = 0.55f)
            val gradientBorder = BorderStroke(1.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))

            // 1. CARD and TILE suppress borderColor and SolidColor border when useDefaultBorder & allowRuleBorderRouting are true
            val cardWithBorderColor = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                borderColor = tintedBorderColor,
                useDefaultBorder = true,
            )
            val cardWithSolidBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = true,
            )
            assertNull("$tag Metro ThemedCard with borderColor must omit 4-sided border", cardWithBorderColor.surfaceBorder)
            assertNull("$tag Metro ThemedCard with SolidColor border must omit 4-sided border", cardWithSolidBorder.surfaceBorder)

            for (flatRole in listOf(ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE)) {
                val (restingStyle, restingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    useDefaultBorder = true,
                )
                val directRestingStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    useDefaultBorder = true,
                )
                assertNull("$tag Metro $flatRole resting style.border must be null", restingStyle.border)
                assertNull("$tag Metro $flatRole resting surfaceBorder must be null", restingPolicy.surfaceBorder)
                assertNull("$tag Metro $flatRole direct resting style.border must be null", directRestingStyle.border)

                val (policyColorStyle, policyColorBackdrop) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                )
                val (policySolidStyle, policySolidBackdrop) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                val directColorStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                )
                val directSolidStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                assertNotNull("$tag Metro $flatRole resolveThemedSurfacePolicy(borderColor) style.border", policyColorStyle.border)
                assertEquals("$tag Metro $flatRole resolveThemedSurfacePolicy(borderColor) surfaceBorder", policyColorStyle.border, policyColorBackdrop.surfaceBorder)
                assertNotNull("$tag Metro $flatRole resolveThemedSurfacePolicy(border) style.border", policySolidStyle.border)
                assertEquals("$tag Metro $flatRole resolveThemedSurfacePolicy(border) surfaceBorder", policySolidStyle.border, policySolidBackdrop.surfaceBorder)
                assertNotNull("$tag Metro $flatRole resolveThemedSurfaceStyle(borderColor) border", directColorStyle.border)
                assertNotNull("$tag Metro $flatRole resolveThemedSurfaceStyle(border) border", directSolidStyle.border)

                // Opt-out flags preserve explicit borders on CARD and TILE
                val (_, noDefaultBorderPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = false,
                )
                val (_, noRoutingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                val directNoDefaultStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = false,
                )
                val directNoRoutingStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                assertEquals("$tag Metro $flatRole useDefaultBorder=false preserves border", solidBorder, noDefaultBorderPolicy.surfaceBorder)
                assertEquals("$tag Metro $flatRole allowRuleBorderRouting=false preserves border", solidBorder, noRoutingPolicy.surfaceBorder)
                assertEquals("$tag Metro $flatRole direct useDefaultBorder=false preserves borderColor", look.borderStroke(tintedBorderColor), directNoDefaultStyle.border)
                assertEquals("$tag Metro $flatRole direct allowRuleBorderRouting=false preserves borderColor", look.borderStroke(tintedBorderColor), directNoRoutingStyle.border)

                // Non-SolidColor gradient brush borders are never silently dropped
                val (gradientStyle, gradientPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = gradientBorder,
                    useDefaultBorder = true,
                )
                assertEquals("$tag Metro $flatRole must preserve gradient style border", gradientBorder, gradientStyle.border)
                assertEquals("$tag Metro $flatRole must preserve gradient surfaceBorder", gradientBorder, gradientPolicy.surfaceBorder)
            }

            // 2. BADGE, PANEL, and VIEWPORT_OVERLAY preserve 4-sided caller borders (including HUD viewportOverlayBorder)
            for (preservedRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                val (colorStyle, colorPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = preservedRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                )
                val (solidStyle, solidPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = preservedRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                // The policy resolves borderColor against the raw container
                // (clampOpaque = false, no explicit container), then the style
                // resolver contrast-clamps the resulting SolidColor stroke
                // against the composited container backdrop (clampOpaque =
                // true) — the same clamp the HUD overlay case below models.
                // For translucent containers (VIEWPORT_OVERLAY) that second
                // pass can raise alpha by a step (retro_os: 159 -> 160/255),
                // so the expectation must model both passes, not just one.
                fun contrastBackdrop(containerColor: Color): Color = when {
                    containerColor == Color.Transparent -> cs.surface
                    containerColor.alpha < 1f -> containerColor.compositeOver(cs.surface)
                    else -> containerColor
                }
                val policyTintedStroke = look.borderStroke(
                    color = tintedBorderColor,
                    containerColor = colorStyle.containerColor,
                    clampOpaque = false,
                )
                val expectedTintedStroke = BorderStroke(
                    policyTintedStroke.width,
                    look.resolveInteractiveBorderColor(
                        color = (policyTintedStroke.brush as SolidColor).value,
                        containerColor = contrastBackdrop(colorStyle.containerColor),
                        clampOpaque = true,
                    ),
                )
                val expectedSolidStroke = BorderStroke(
                    solidBorder.width,
                    look.resolveInteractiveBorderColor(
                        color = (solidBorder.brush as SolidColor).value,
                        containerColor = contrastBackdrop(solidStyle.containerColor),
                        clampOpaque = true,
                    ),
                )
                assertEquals("$tag Metro $preservedRole preserves borderColor style", expectedTintedStroke, colorStyle.border)
                assertEquals("$tag Metro $preservedRole preserves borderColor surfaceBorder", expectedTintedStroke, colorPolicy.surfaceBorder)
                assertEquals("$tag Metro $preservedRole preserves SolidColor style", expectedSolidStroke, solidStyle.border)
                assertEquals("$tag Metro $preservedRole preserves SolidColor surfaceBorder", expectedSolidStroke, solidPolicy.surfaceBorder)
                for ((resolved, containerColor) in listOf(
                    colorStyle.border to colorStyle.containerColor,
                    solidStyle.border to solidStyle.containerColor,
                )) {
                    val actualColor = (requireNotNull(resolved).brush as SolidColor).value
                    assertTrue(
                        "$tag Metro $preservedRole rendered border must meet 3.0:1 contrast",
                        ColorContrast.compositedContrastRatio(
                            actualColor,
                            contrastBackdrop(containerColor),
                        ) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            val overlayBorder = look.viewportOverlayBorder
            assertNotNull("$tag Metro viewportOverlayBorder must remain non-null for HUD overlays", overlayBorder)
            assertEquals("$tag Metro viewportOverlayBorder width must remain 1.dp", 1.dp, overlayBorder!!.width)
            val (_, hudPanelPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.PANEL,
                border = overlayBorder,
                useDefaultBorder = false,
            )
            assertEquals("$tag Metro HUD PANEL must preserve viewportOverlayBorder", overlayBorder, hudPanelPolicy.surfaceBorder)

            val (defaultOverlayStyle, defaultOverlayPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            )
            assertEquals("$tag Metro VIEWPORT_OVERLAY default containerColor must use viewportOverlaySurface", look.viewportOverlaySurface, defaultOverlayStyle.containerColor)
            assertEquals("$tag Metro VIEWPORT_OVERLAY default style.border must use viewportOverlayBorder", overlayBorder, defaultOverlayStyle.border)
            assertEquals("$tag Metro VIEWPORT_OVERLAY default policy.surfaceBorder must use viewportOverlayBorder", overlayBorder, defaultOverlayPolicy.surfaceBorder)

            val hudBorderColor = cs.hudOverlayBorderColor(look)
            val expectedHudStroke = look.borderStroke(hudBorderColor)
            val (explicitOverlayStyle, explicitOverlayPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                border = expectedHudStroke,
            )
            // Explicit SolidColor strokes are contrast-clamped against the
            // container (alpha raised minimally); width/hue routing preserved.
            val hudContrastBg = if (look.viewportOverlaySurface.alpha < 1f) {
                ColorContrast.compositeOver(look.viewportOverlaySurface, cs.surface)
            } else {
                look.viewportOverlaySurface
            }
            val clampedHudStroke = BorderStroke(
                expectedHudStroke.width,
                look.resolveInteractiveBorderColor(
                    color = hudBorderColor,
                    containerColor = hudContrastBg,
                    clampOpaque = true,
                ),
            )
            assertEquals("$tag Metro VIEWPORT_OVERLAY must preserve caller SolidColor hudOverlayBorderColor in style (contrast-clamped)", clampedHudStroke, explicitOverlayStyle.border)
            assertEquals("$tag Metro VIEWPORT_OVERLAY must preserve caller SolidColor hudOverlayBorderColor in policy (contrast-clamped)", clampedHudStroke, explicitOverlayPolicy.surfaceBorder)

            // 3. ThemedCard opt-outs and gradient border preservation
            val cardNoDefault = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = false,
            )
            val cardNoRouting = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                borderColor = tintedBorderColor,
                useDefaultBorder = true,
                allowRuleBorderRouting = false,
            )
            val cardGradient = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = gradientBorder,
                useDefaultBorder = true,
            )
            assertEquals("$tag Metro ThemedCard useDefaultBorder=false preserves border", solidBorder, cardNoDefault.surfaceBorder)
            assertEquals("$tag Metro ThemedCard allowRuleBorderRouting=false preserves borderColor", look.borderStroke(tintedBorderColor), cardNoRouting.surfaceBorder)
            assertEquals("$tag Metro ThemedCard preserves gradient border", gradientBorder, cardGradient.surfaceBorder)

            // 4. ThemedCard 4dp accent bar routing under Metro
            assertEquals("$tag Metro cardAccentBarWidth must remain 4.dp", 4.dp, look.cardAccentBarWidth)
            assertEquals(
                "$tag Metro ThemedCard routes borderColor to accent bar when accentBarColor is null",
                tintedBorderColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard routes SolidColor border to accent bar when accentBarColor is null",
                cs.error,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    border = BorderStroke(1.dp, cs.error),
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard keeps explicit accentBarColor precedence over borderColor",
                cs.tertiary,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = cs.tertiary,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard keeps explicit Color.Transparent accentBarColor opt-out",
                Color.Transparent,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = Color.Transparent,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard ignores transparent borderColor for accent bar",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    borderColor = Color.Transparent,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard ignores gradient border for accent bar",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    border = gradientBorder,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard skips accent bar routing when useDefaultBorder=false",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    useDefaultBorder = false,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard skips accent bar routing when allowRuleBorderRouting=false",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    allowRuleBorderRouting = false,
                    borderColor = tintedBorderColor,
                ),
            )

            // 5. Outlined button border remains 1dp under Metro
            val stateTokens = ThemedControlStateTokens.resolve(look, cs)
            val outlinedBorder = resolveThemedOutlinedButtonBorder(
                enabled = true,
                isRetroBevel = false,
                look = look,
                stateTokens = stateTokens,
            )
            assertNotNull("$tag Metro outlined button must retain its 1dp border", outlinedBorder)
            assertEquals("$tag Metro outlined button border width must remain 1.dp", 1.dp, outlinedBorder!!.width)
        }

        // Non-FLAT pack (e.g., LCARS with CardStyle.CAP) must not route borderColor into cardAccentBarColor
        val palette = Palettes.ALL.first()
        val capCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val capExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS)
        val capLook = LookResolver.resolve(LayoutPacks.LCARS, capCs, capExtra)
        assertEquals(
            "Non-FLAT CardStyle.CAP must keep default cardAccentBarColor when accentBarColor is null",
            capLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = capLook,
                accentBarColor = null,
                borderColor = capCs.error,
            ),
        )
    }

    @Test
    fun metroFlatCardAndTileSuppressCallerSolidBordersWhilePreservingBadgesPanelsOverlaysAndButtons() {
        val metroPack = LayoutPacks.METRO
        assertEquals(CardStyle.FLAT, metroPack.look.card)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${metroPack.key}"
            val scheme = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack)
            val look = LookResolver.resolve(metroPack, scheme, extra)
            val solidBorder = look.borderStroke(scheme.outlineVariant)
            val gradientBorder = BorderStroke(2.dp, Brush.linearGradient(listOf(scheme.primary, scheme.tertiary)))

            // LookResolver keeps 1dp controlBorderWidth, 4dp accent bar, and contrast-checked viewportOverlayBorder
            assertEquals("$tag controlBorderWidth must remain >= 1.dp", 1.dp, look.controlBorderWidth)
            assertEquals("$tag Metro cardAccentBarWidth must remain 4.dp", 4.dp, look.cardAccentBarWidth)
            assertNotNull("$tag Metro viewportOverlayBorder must remain non-null", look.viewportOverlayBorder)

            // Outlined buttons retain their 1dp border stroke under Metro
            val stateTokens = ThemedControlStateTokens.resolve(look, scheme)
            val outlinedBtnBorder = resolveThemedOutlinedButtonBorder(
                enabled = true,
                isRetroBevel = false,
                look = look,
                stateTokens = stateTokens,
            )
            assertNotNull("$tag Metro outlined button must retain its border", outlinedBtnBorder)
            assertEquals("$tag Metro outlined button border width must remain 1.dp", 1.dp, outlinedBtnBorder?.width)

            // 1. resolveThemedCardSurfacePolicy suppresses borderColor and SolidColor border when routing is active
            val cardWithBorderColor = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                borderColor = scheme.primary.copy(alpha = 0.55f),
            )
            assertNull("$tag Metro ThemedCard(borderColor) must suppress 4-sided border", cardWithBorderColor.surfaceBorder)

            val cardWithSolidBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                border = solidBorder,
            )
            assertNull("$tag Metro ThemedCard(SolidColor border) must suppress 4-sided border", cardWithSolidBorder.surfaceBorder)

            val cardWithGradientBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                border = gradientBorder,
            )
            assertEquals("$tag Metro ThemedCard must preserve non-SolidColor gradient border", gradientBorder, cardWithGradientBorder.surfaceBorder)

            // Opt-out flags preserve explicit caller borders on ThemedCard
            val cardOptOutDefaultBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = false,
            )
            assertEquals("$tag Metro ThemedCard(useDefaultBorder=false) must preserve border", solidBorder, cardOptOutDefaultBorder.surfaceBorder)

            val cardOptOutRouting = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                borderColor = scheme.error,
                allowRuleBorderRouting = false,
            )
            assertEquals(
                "$tag Metro ThemedCard(allowRuleBorderRouting=false) must preserve borderColor",
                look.borderStroke(scheme.error),
                cardOptOutRouting.surfaceBorder,
            )

            // 2. resolveThemedSurfacePolicy & resolveThemedSurfaceStyle keep resting CARD/TILE borderless
            //    while preserving explicit caller borders (contrast-clamped) across CARD, TILE, BADGE, and PANEL
            for (flatRole in listOf(ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE)) {
                val (restingStyle, restingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                )
                assertNull("$tag Metro $flatRole resting style border must be null", restingStyle.border)
                assertNull("$tag Metro $flatRole resting policy surfaceBorder must be null", restingPolicy.surfaceBorder)

                val (solidStyle, solidPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                )
                assertEquals("$tag Metro $flatRole style(SolidColor border) must preserve border", solidBorder, solidStyle.border)
                assertEquals("$tag Metro $flatRole policy(SolidColor border) must preserve border", solidBorder, solidPolicy.surfaceBorder)

                val directSolidStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = flatRole,
                    border = solidBorder,
                )
                assertEquals("$tag Metro direct resolveThemedSurfaceStyle($flatRole, SolidColor) must preserve border", solidBorder, directSolidStyle.border)

                val directBorderColorStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = flatRole,
                    borderColor = scheme.error,
                )
                assertEquals(
                    "$tag Metro direct resolveThemedSurfaceStyle($flatRole, borderColor) must preserve borderColor",
                    look.borderStroke(scheme.error),
                    directBorderColorStyle.border,
                )

                val (gradStyle, gradPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    border = gradientBorder,
                )
                assertEquals("$tag Metro $flatRole must preserve gradient border in style", gradientBorder, gradStyle.border)
                assertEquals("$tag Metro $flatRole must preserve gradient border in policy", gradientBorder, gradPolicy.surfaceBorder)

                val (optOutDefaultStyle, optOutDefaultPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = false,
                )
                assertEquals("$tag Metro $flatRole(useDefaultBorder=false) must preserve border", solidBorder, optOutDefaultStyle.border)
                assertEquals("$tag Metro $flatRole(useDefaultBorder=false) policy must preserve border", solidBorder, optOutDefaultPolicy.surfaceBorder)

                val (optOutRoutingStyle, optOutRoutingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    borderColor = scheme.error,
                    allowRuleBorderRouting = false,
                )
                val expectedErrorStroke = look.borderStroke(scheme.error)
                assertEquals("$tag Metro $flatRole(allowRuleBorderRouting=false) must preserve borderColor", expectedErrorStroke, optOutRoutingStyle.border)
                assertEquals("$tag Metro $flatRole(allowRuleBorderRouting=false) policy must preserve borderColor", expectedErrorStroke, optOutRoutingPolicy.surfaceBorder)
            }

            for (preservedRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                val (solidStyle, solidPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = preservedRole,
                    border = solidBorder,
                )
                assertEquals("$tag Metro $preservedRole must preserve SolidColor border in style", solidBorder, solidStyle.border)
                assertEquals("$tag Metro $preservedRole must preserve SolidColor border in policy", solidBorder, solidPolicy.surfaceBorder)

                val directBorderColorStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = preservedRole,
                    borderColor = scheme.error,
                )
                assertEquals(
                    "$tag Metro $preservedRole direct resolveThemedSurfaceStyle must preserve borderColor",
                    look.borderStroke(scheme.error),
                    directBorderColorStyle.border,
                )

                // Floating HUD overlay pattern (PANEL/BADGE + useDefaultBorder=false + viewportOverlayBorder)
                val (_, overlayPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = preservedRole,
                    border = look.viewportOverlayBorder,
                    useDefaultBorder = false,
                )
                assertEquals("$tag Metro $preservedRole HUD overlay must preserve viewportOverlayBorder", look.viewportOverlayBorder, overlayPolicy.surfaceBorder)
            }
        }
    }

    @Test
    fun metroFlatCardRoutesSemanticBorderColorIntoLeftAccentBarWithExplicitPrecedence() {
        val palette = Palettes.ALL.first()
        val metroPack = LayoutPacks.METRO
        val metroScheme = buildLinkpointColorScheme(palette, metroPack)
        val metroExtra = buildLinkpointExtraColors(palette, metroPack)
        val metroLook = LookResolver.resolve(metroPack, metroScheme, metroExtra)

        val selectedTint = metroScheme.primary.copy(alpha = 0.55f)
        val errorTint = metroScheme.error
        val tertiaryTint = metroScheme.tertiary
        val solidBorder = BorderStroke(1.dp, errorTint)
        val gradientBorder = BorderStroke(2.dp, Brush.linearGradient(listOf(metroScheme.primary, metroScheme.tertiary)))

        // Default with no border or accentBarColor falls back to look.cardAccentBarColor
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(look = metroLook),
        )

        // borderColor routes into left accent bar when accentBarColor is null
        assertEquals(
            selectedTint,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                borderColor = selectedTint,
            ),
        )

        // SolidColor border routes into left accent bar when accentBarColor is null
        assertEquals(
            errorTint,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = solidBorder,
            ),
        )

        // Explicit accentBarColor always takes precedence over border and borderColor (including Color.Transparent)
        assertEquals(
            tertiaryTint,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = tertiaryTint,
                border = solidBorder,
                borderColor = selectedTint,
            ),
        )
        assertEquals(
            Color.Transparent,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = Color.Transparent,
                border = solidBorder,
                borderColor = selectedTint,
            ),
        )

        // Transparent or zero-alpha border colors do not hide the default Metro accent bar
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                borderColor = Color.Transparent,
            ),
        )
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = BorderStroke(1.dp, errorTint.copy(alpha = 0f)),
            ),
        )

        // Non-SolidColor gradient border is not routed into the accent bar
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = gradientBorder,
            ),
        )

        // Opt-out flags prevent routing into the accent bar
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                borderColor = selectedTint,
                useDefaultBorder = false,
            ),
        )
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = solidBorder,
                allowRuleBorderRouting = false,
            ),
        )

        // Non-FLAT packs with accent bars (e.g. LCARS CardStyle.CAP) do not route caller borders into accent bar
        val lcarsPack = LayoutPacks.LCARS
        val lcarsScheme = buildLinkpointColorScheme(palette, lcarsPack)
        val lcarsExtra = buildLinkpointExtraColors(palette, lcarsPack)
        val lcarsLook = LookResolver.resolve(lcarsPack, lcarsScheme, lcarsExtra)
        assertEquals(
            lcarsLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = lcarsLook,
                accentBarColor = null,
                borderColor = lcarsScheme.error,
            ),
        )
    }

    @Test
    fun resolveFloaterChromeLiquidGlassEnforcesGlassAdaptationShapesAndContrastAcrossAllPalettes() {
        val pack = LayoutPacks.LIQUID_GLASS
        val da = pack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.GLASS, da.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.ROUNDED, da.windowChrome.cornerStyle)
        assertEquals(18.dp, da.windowChrome.panelRadius)
        assertEquals(14.dp, da.windowChrome.controlRadius)
        assertEquals(14.dp, da.taskbar.buttonRadius)
        assertEquals(14.dp, da.taskbar.quickChatBorderRadius)
        assertEquals(pack, LayoutPacks.byKey(pack.key))
        assertTrue(pack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolvedLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            assertEquals(da.windowChrome, resolvedLook.desktopAdaptation.windowChrome)
            assertEquals(da.menuBar, resolvedLook.desktopAdaptation.menuBar)
            assertEquals(da.taskbar, resolvedLook.desktopAdaptation.taskbar)
            assertEquals(da.sweep, resolvedLook.desktopAdaptation.sweep)
            assertEquals(da.cameraHud.panelRadius, resolvedLook.desktopAdaptation.cameraHud.panelRadius)
            assertEquals(da.cameraHud.buttonRadius, resolvedLook.desktopAdaptation.cameraHud.buttonRadius)
            assertTrue(resolvedLook.desktopAdaptation.cameraHud.shadow.enabled)
            assertTrue(resolvedLook.desktopAdaptation.cameraHud.shadow.blurRadius > 0.dp)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "${palette.key}/liquid_glass active=$isActive shaded=$isShaded"
                    assertTrue("$tag must resolve isGlassChrome", chrome.isGlassChrome)
                    assertEquals(DesktopHeaderStyle.GLASS, chrome.headerStyle)
                    assertEquals(DesktopCornerStyle.ROUNDED, chrome.cornerStyle)
                    assertEquals(
                        "$tag shape",
                        RoundedCornerShape(if (isShaded) 14.dp else 22.dp),
                        chrome.shape,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on opaque fallback",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground.copy(alpha = 1f),
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val compositedBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                    assertMinContrast(
                        "$tag titleBarForeground on composited titlebar",
                        chrome.titleBarForeground,
                        compositedBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderColor = (chrome.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag border must be present", borderColor)
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderColor!!,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        // Direct resolveFloaterChrome call with DEFAULT_DESKTOP_ADAPTATION still enables glass chrome for LIQUID_GLASS
        val defaultScheme = buildLinkpointColorScheme(Palettes.byKey("liquid_glass"), pack)
        val directExpanded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        val directShaded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        assertTrue(directExpanded.isGlassChrome)
        assertTrue(directShaded.isGlassChrome)
        assertEquals(RoundedCornerShape(22.dp), directExpanded.shape)
        assertEquals(RoundedCornerShape(14.dp), directShaded.shape)
    }

    @Test
    fun resolveFloaterChromeOrbitalEnforcesFrostedCapsuleCornersAndContrastAcrossAllPalettes() {
        val pack = LayoutPacks.ORBITAL
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.ORBITAL))
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.LIQUID_GLASS))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.POLISHED))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.PSP_XMB))

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolvedLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
            )

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "${palette.key}/orbital active=$isActive shaded=$isShaded"
                    assertTrue("$tag must resolve isGlassChrome", chrome.isGlassChrome)
                    assertEquals(
                        "$tag shape",
                        RoundedCornerShape(if (isShaded) 14.dp else 26.dp),
                        chrome.shape,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on opaque fallback",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground.copy(alpha = 1f),
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val compositedBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                    assertMinContrast(
                        "$tag titleBarForeground on composited titlebar",
                        chrome.titleBarForeground,
                        compositedBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderColor = (chrome.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag border must be present", borderColor)
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderColor!!,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        // Direct resolveFloaterChrome call with DEFAULT_DESKTOP_ADAPTATION preserves Orbital's 26dp / 14dp capsule corners
        val defaultScheme = buildLinkpointColorScheme(Palettes.byKey("ink"), pack)
        val directExpanded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        val directShaded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        assertTrue(directExpanded.isGlassChrome)
        assertTrue(directShaded.isGlassChrome)
        assertEquals(RoundedCornerShape(26.dp), directExpanded.shape)
        assertEquals(RoundedCornerShape(14.dp), directShaded.shape)

        // Zero or negative corner tokens fall back safely to RectangleShape
        val nonPositiveOrbital = pack.copy(cornerSmall = (-2).dp, cornerLarge = 0.dp)
        val nonPositiveExpanded = LookResolver.resolveFloaterChrome(
            layout = nonPositiveOrbital,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = false,
        )
        val nonPositiveShaded = LookResolver.resolveFloaterChrome(
            layout = nonPositiveOrbital,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = true,
        )
        assertEquals(RectangleShape, nonPositiveExpanded.shape)
        assertEquals(RectangleShape, nonPositiveShaded.shape)
    }

    @Test
    fun lcarsFloaterChromeHonorsDesktopAdaptationTokensWithoutHardcodedClamps() {
        val lcarsPack = LayoutPacks.LCARS
        val scheme = buildLinkpointColorScheme(Palettes.byKey("lcars"), lcarsPack)

        val defaultChrome = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
        )
        assertEquals(1.dp, defaultChrome.borderWidth)
        assertEquals(1.dp, defaultChrome.border?.width)
        assertEquals(
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 14.dp, bottomStart = 14.dp),
            defaultChrome.shape,
        )

        val customAdaptation = lcarsPack.desktopAdaptation.copy(
            windowChrome = lcarsPack.desktopAdaptation.windowChrome.copy(
                panelRadius = 10.dp,
                borderWidth = 0.5.dp,
            ),
        )
        val customExpanded = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = customAdaptation,
        )
        assertEquals(0.5.dp, customExpanded.borderWidth)
        assertEquals(0.5.dp, customExpanded.border?.width)
        assertEquals(
            RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomEnd = 2.dp, bottomStart = 2.dp),
            customExpanded.shape,
        )

        val customShaded = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = customAdaptation,
        )
        assertEquals(RoundedCornerShape(10.dp), customShaded.shape)

        val sharpAdaptation = lcarsPack.desktopAdaptation.copy(
            windowChrome = lcarsPack.desktopAdaptation.windowChrome.copy(
                panelRadius = 0.dp,
                borderWidth = 3.dp,
            ),
        )
        val sharpExpanded = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = sharpAdaptation,
        )
        assertEquals(3.dp, sharpExpanded.borderWidth)
        assertEquals(RectangleShape, sharpExpanded.shape)

        val lcarsPalette = Palettes.byKey("lcars")
        val lcarsLook = LookResolver.resolve(
            lcarsPack,
            scheme,
            buildLinkpointExtraColors(lcarsPalette, lcarsPack),
        )
        val previewBorder = previewCardBorder(lcarsLook, scheme, lcarsPack)
        assertEquals(lcarsLook.controlBorderWidth, previewBorder?.width)
    }

    @Test
    fun brutalistOverlayAndBannerTokensResolveToOpaqueAcrossAll128PaletteModes() {
        val brutalistPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BRUTALIST }
        val auditedModes = listOf(
            "standard" to brutalistPack,
            "void" to LayoutPacks.LCARS,
        )
        var checkedModes = 0
        for (palette in Palettes.ALL) {
            for ((modeName, schemeLayout) in auditedModes) {
                checkedModes++
                val scheme = buildLinkpointColorScheme(palette, schemeLayout)
                val extra = buildLinkpointExtraColors(palette, schemeLayout, scheme)
                val look = LookResolver.resolve(brutalistPack, scheme, extra)
                val label = "${palette.key} ($modeName)"

                assertEquals("hudOverlaySurfaceAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudOverlaySurfaceAlpha, 0.0001f)
                assertEquals("hudBannerSurfaceAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudBannerSurfaceAlpha, 0.0001f)
                assertEquals("hudOverlayBorderAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudOverlayBorderAlpha, 0.0001f)
                assertEquals("hudBannerBorderAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudBannerBorderAlpha, 0.0001f)

                val overlaySurface = scheme.hudOverlaySurface(look)
                assertEquals("hudOverlaySurface must resolve opaque in Brutalist ($label)", 1.0f, overlaySurface.alpha, 0.0001f)
                assertTrue(
                    "onSurface text contrast < 4.5:1 on Brutalist hudOverlaySurface ($label)",
                    ColorContrast.contrastRatio(scheme.onSurface, overlaySurface) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "onSurfaceVariant text contrast < 4.5:1 on Brutalist hudOverlaySurface ($label)",
                    ColorContrast.contrastRatio(scheme.onSurfaceVariant, overlaySurface) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "primary text contrast < 4.5:1 on Brutalist hudOverlaySurface ($label)",
                    ColorContrast.contrastRatio(scheme.primary, overlaySurface) >= ColorContrast.WCAG_AA_TEXT,
                )

                val lensSurface = scheme.surfaceContainerLowest.copy(alpha = look.hudOverlaySurfaceAlpha)
                val heroBadgeSurface = scheme.surfaceContainerHighest.copy(alpha = look.hudBannerSurfaceAlpha)
                val errorBannerSurface = scheme.errorContainer.copy(alpha = look.hudBannerSurfaceAlpha)
                assertEquals("lensSurface must be opaque in Brutalist ($label)", 1.0f, lensSurface.alpha, 0.0001f)
                assertEquals("heroBadgeSurface must be opaque in Brutalist ($label)", 1.0f, heroBadgeSurface.alpha, 0.0001f)
                assertEquals("errorBannerSurface must be opaque in Brutalist ($label)", 1.0f, errorBannerSurface.alpha, 0.0001f)

                val overlayBorders = listOf(
                    "outlineVariant" to scheme.hudOverlayBorderColor(look, surfaceBackground = overlaySurface),
                    "primary" to scheme.hudOverlayBorderColor(look, baseColor = scheme.primary, surfaceBackground = overlaySurface),
                    "warn" to scheme.hudOverlayBorderColor(look, baseColor = extra.warn, surfaceBackground = overlaySurface),
                    "bannerPrimary" to scheme.hudOverlayBorderColor(
                        look = look,
                        baseColor = scheme.primary,
                        minAlpha = look.hudBannerBorderAlpha,
                        surfaceBackground = overlaySurface,
                    ),
                    "bannerError" to scheme.hudOverlayBorderColor(
                        look = look,
                        baseColor = scheme.error,
                        minAlpha = look.hudBannerBorderAlpha,
                        surfaceBackground = heroBadgeSurface,
                    ),
                )
                for ((borderName, borderColor) in overlayBorders) {
                    assertEquals(
                        "$borderName border must be opaque in Brutalist ($label)",
                        1.0f,
                        borderColor.alpha,
                        0.0001f,
                    )
                    val bg = if (borderName == "bannerError") heroBadgeSurface else overlaySurface
                    assertTrue(
                        "$borderName border contrast < 3.0:1 in Brutalist ($label)",
                        ColorContrast.contrastRatio(borderColor, bg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
        assertTrue("Expected at least 128 canonical palette modes checked, got $checkedModes", checkedModes >= 128)
    }

    @Test
    fun nonBrutalistOverlayTokensPreserveTranslucencyAndWcagAaContrast() {
        val translucentPacks = LayoutPacks.ALL.filter {
            it.navChrome != NavChrome.BRUTALIST && it.navChrome != NavChrome.CYBERPUNK
        }
        assertTrue("Expected non-Brutalist packs to exist", translucentPacks.isNotEmpty())
        val samplePalettes = listOf(Palettes.ALL.first(), Palettes.byKey("lcars"), Palettes.ALL.last())
        for (pack in translucentPacks) {
            for (palette in samplePalettes) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val label = "${pack.key}/${palette.key}"

                assertTrue("Expected translucent hudOverlaySurfaceAlpha < 1.0f ($label)", look.hudOverlaySurfaceAlpha < 1.0f)
                assertEquals(
                    "Expected HUD_OVERLAY_SURFACE_ALPHA banner surface alpha ($label)",
                    HUD_OVERLAY_SURFACE_ALPHA,
                    look.hudBannerSurfaceAlpha,
                    0.0001f,
                )

                val overlaySurface = scheme.hudOverlaySurface(look)
                val overBlack = ColorContrast.compositeOver(overlaySurface, Color.Black)
                val overWhite = ColorContrast.compositeOver(overlaySurface, Color.White)
                assertTrue(
                    "onSurface contrast < 4.5:1 over black ($label)",
                    ColorContrast.contrastRatio(scheme.onSurface, overBlack) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "onSurface contrast < 4.5:1 over white ($label)",
                    ColorContrast.contrastRatio(scheme.onSurface, overWhite) >= ColorContrast.WCAG_AA_TEXT,
                )
                val overlayBorder = scheme.hudOverlayBorderColor(look)
                assertTrue(
                    "hudOverlayBorderColor alpha ${overlayBorder.alpha} must stay in [${look.hudOverlayBorderAlpha}, 1.0f] ($label)",
                    overlayBorder.alpha in (look.hudOverlayBorderAlpha - 0.0001f)..1.0f,
                )
                assertTrue(
                    "hudOverlayBorderColor composited contrast < 3.0:1 over black ($label)",
                    ColorContrast.compositedContrastRatio(overlayBorder, overBlack) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "hudOverlayBorderColor composited contrast < 3.0:1 over white ($label)",
                    ColorContrast.compositedContrastRatio(overlayBorder, overWhite) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun allPalettesAndLayoutsMeetHudOverlayCompositedContrastInStandardAndHighContrastModes() {
        val opaqueBorderPackKeys = setOf(
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.CYBERPUNK.key,
            LayoutPacks.TERMINAL.key,
        )
        val lowContrastCustomBase = Color(0xFF777777)
        var checkedStandardPairs = 0
        var checkedHighContrastPairs = 0
        var preservedTranslucentBorderPairs = 0
        val failures = mutableListOf<String>()

        fun worstCaseBackgrounds(surface: Color): List<Pair<String, Color>> = if (surface.alpha >= 1f) {
            listOf("opaque" to surface.copy(alpha = 1f))
        } else {
            listOf(
                "black" to ColorContrast.compositeOver(surface, Color.Black),
                "white" to ColorContrast.compositeOver(surface, Color.White),
            )
        }

        for (pack in LayoutPacks.ALL) {
            for (palette in Palettes.ALL) {
                val label = "${pack.key}/${palette.key}"

                // --- Standard mode (highContrast = false) ---
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = false)
                checkedStandardPairs++

                val overlaySurface = scheme.hudOverlaySurface(look)
                val overlayBgs = worstCaseBackgrounds(overlaySurface)
                val overlayBorder = scheme.hudOverlayBorderColor(look)
                if (overlayBorder.alpha < look.hudOverlayBorderAlpha - 0.0001f || overlayBorder.alpha > 1.0f) {
                    failures += "$label [std]: hudOverlayBorderColor alpha ${overlayBorder.alpha} outside [${look.hudOverlayBorderAlpha}, 1.0]"
                }
                if (pack.key in opaqueBorderPackKeys && overlayBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [std]: opaque pack hudOverlayBorderColor alpha ${overlayBorder.alpha} != 1.0"
                }
                if (pack.key !in opaqueBorderPackKeys && overlayBorder.alpha < 1.0f - 0.0001f) {
                    preservedTranslucentBorderPairs++
                }
                val noGlassBorder = scheme.hudOverlayBorderColor(look, glassEnabled = false)
                if (noGlassBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [std]: glassEnabled=false hudOverlayBorderColor alpha ${noGlassBorder.alpha} != 1.0"
                }
                for ((bgName, bg) in overlayBgs) {
                    val ratio = ColorContrast.compositedContrastRatio(overlayBorder, bg)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: hudOverlayBorderColor over $bgName ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                val customSurface = scheme.surfaceContainerHigh.copy(alpha = look.hudOverlaySurfaceAlpha)
                val customBgs = worstCaseBackgrounds(customSurface)
                val customOverlayBorder = scheme.hudOverlayBorderColor(
                    look = look,
                    baseColor = scheme.primary,
                    surfaceBackground = customSurface,
                )
                for ((bgName, bg) in customBgs) {
                    val ratio = ColorContrast.compositedContrastRatio(customOverlayBorder, bg)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: custom hudOverlayBorderColor over $bgName ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                val recessedSurface = scheme.hudRecessedOverlaySurface(look)
                val recessedBgs = worstCaseBackgrounds(recessedSurface)
                val recessedBorder = scheme.hudRecessedOverlayBorderColor(look)
                val recessedContent = scheme.hudRecessedOverlayContentColor(look)
                val customRecessedBorder = scheme.hudRecessedOverlayBorderColor(
                    look = look,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = customSurface,
                )
                val customRecessedContent = scheme.hudRecessedOverlayContentColor(
                    look = look,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = customSurface,
                )
                for ((bgName, bg) in recessedBgs) {
                    val borderRatio = ColorContrast.compositedContrastRatio(recessedBorder, bg)
                    if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                    }
                    val contentRatio = ColorContrast.contrastRatio(recessedContent, bg)
                    if (contentRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$label [std]: hudRecessedOverlayContentColor over $bgName ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                    }
                }
                for ((bgName, bg) in customBgs) {
                    val borderRatio = ColorContrast.compositedContrastRatio(customRecessedBorder, bg)
                    if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$label [std]: custom hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                    }
                    val contentRatio = ColorContrast.contrastRatio(customRecessedContent, bg)
                    if (contentRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$label [std]: custom hudRecessedOverlayContentColor over $bgName ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                    }
                }

                // --- High-contrast mode (highContrast = true) ---
                val hcScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcScheme)
                val hcLook = LookResolver.resolve(pack, hcScheme, hcExtra, highContrast = true)
                checkedHighContrastPairs++

                val hcOverlaySurface = hcScheme.hudOverlaySurface(hcLook)
                val hcOverlayBgs = worstCaseBackgrounds(hcOverlaySurface)
                val hcOverlayBorder = hcScheme.hudOverlayBorderColor(hcLook)
                if (hcOverlayBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [hc]: hudOverlayBorderColor alpha ${hcOverlayBorder.alpha} != 1.0"
                }
                for ((bgName, bg) in hcOverlayBgs) {
                    val ratio = ColorContrast.compositedContrastRatio(hcOverlayBorder, bg)
                    if (ratio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: hudOverlayBorderColor over $bgName ${"%.2f".format(ratio)}:1 < 4.5:1"
                    }
                }

                val hcRecessedSurface = hcScheme.hudRecessedOverlaySurface(hcLook)
                val hcRecessedBgs = worstCaseBackgrounds(hcRecessedSurface)
                val hcRecessedBorder = hcScheme.hudRecessedOverlayBorderColor(hcLook)
                val hcRecessedContent = hcScheme.hudRecessedOverlayContentColor(hcLook)
                if (hcRecessedBorder.alpha < 1.0f - 0.0001f) {
                    failures += "$label [hc]: hudRecessedOverlayBorderColor alpha ${hcRecessedBorder.alpha} != 1.0"
                }
                for ((bgName, bg) in hcRecessedBgs) {
                    val borderRatio = ColorContrast.compositedContrastRatio(hcRecessedBorder, bg)
                    if (borderRatio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(borderRatio)}:1 < 4.5:1"
                    }
                    val contentRatio = ColorContrast.contrastRatio(hcRecessedContent, bg)
                    if (contentRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "$label [hc]: hudRecessedOverlayContentColor over $bgName ${"%.2f".format(contentRatio)}:1 < 7.0:1"
                    }
                }

                val hcCustomSurface = hcScheme.surfaceContainerHigh.copy(alpha = hcLook.hudOverlaySurfaceAlpha)
                val hcCustomBgs = worstCaseBackgrounds(hcCustomSurface)
                val hcCustomOverlayBorder = hcScheme.hudOverlayBorderColor(
                    look = hcLook,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = hcCustomSurface,
                )
                val hcCustomRecessedBorder = hcScheme.hudRecessedOverlayBorderColor(
                    look = hcLook,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = hcCustomSurface,
                )
                val hcCustomRecessedContent = hcScheme.hudRecessedOverlayContentColor(
                    look = hcLook,
                    baseColor = lowContrastCustomBase,
                    surfaceBackground = hcCustomSurface,
                )
                for ((bgName, bg) in hcCustomBgs) {
                    val overlayRatio = ColorContrast.compositedContrastRatio(hcCustomOverlayBorder, bg)
                    if (overlayRatio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: custom hudOverlayBorderColor over $bgName ${"%.2f".format(overlayRatio)}:1 < 4.5:1"
                    }
                    val recessedBorderRatio = ColorContrast.compositedContrastRatio(hcCustomRecessedBorder, bg)
                    if (recessedBorderRatio < LookResolver.HIGH_CONTRAST_CHROME_FLOOR) {
                        failures += "$label [hc]: custom hudRecessedOverlayBorderColor over $bgName ${"%.2f".format(recessedBorderRatio)}:1 < 4.5:1"
                    }
                    val recessedContentRatio = ColorContrast.contrastRatio(hcCustomRecessedContent, bg)
                    if (recessedContentRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "$label [hc]: custom hudRecessedOverlayContentColor over $bgName ${"%.2f".format(recessedContentRatio)}:1 < 7.0:1"
                    }
                }
            }
        }

        assertEquals(
            "Expected all 64 palettes x 21 layouts checked in standard mode",
            Palettes.ALL.size * LayoutPacks.ALL.size,
            checkedStandardPairs,
        )
        assertEquals(
            "Expected all 64 palettes x 21 layouts checked in high-contrast mode",
            Palettes.ALL.size * LayoutPacks.ALL.size,
            checkedHighContrastPairs,
        )
        assertTrue(
            "Expected translucent layout packs to preserve alpha < 1.0f whenever composited contrast passes",
            preservedTranslucentBorderPairs > 0,
        )
        assertTrue(
            "HUD overlay composited contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun metroResolvesDesktopAdaptationAndContrastSafeFloaterChromeAcrossAll64Palettes() {
        val metroPack = LayoutPacks.METRO
        val metroDa = metroPack.desktopAdaptation
        assertEquals(NavChrome.TOP_PIVOT, metroPack.navChrome)
        assertEquals(CardStyle.FLAT, metroPack.look.card)
        assertEquals(0.dp, metroPack.cornerSmall)
        assertEquals(0.dp, metroPack.cornerMedium)
        assertEquals(0.dp, metroPack.cornerLarge)
        assertEquals(0.dp, metroPack.borderWidth)
        assertEquals(ShadowPolicy.NONE, metroPack.shadowPolicy)
        assertEquals(DesktopHeaderStyle.FLAT, metroDa.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.SHARP, metroDa.windowChrome.cornerStyle)
        assertEquals(0.dp, metroDa.windowChrome.panelRadius)
        assertEquals(0.dp, metroDa.windowChrome.controlRadius)
        assertFalse("Metro desktop window chrome must disable shadows", metroDa.windowChrome.shadow.enabled)
        assertEquals(0.dp, metroDa.taskbar.buttonRadius)
        assertEquals(0.dp, metroDa.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, metroDa.cameraHud.panelRadius)
        assertEquals(0.dp, metroDa.cameraHud.buttonRadius)
        assertFalse("Metro desktop sweep must hide elbow bar", metroDa.sweep.showElbowBar)
        assertTrue("LayoutPacks.ALL must expose METRO", metroPack in LayoutPacks.ALL)
        assertEquals("Expected 64 palettes in Palettes.ALL", 64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack, scheme)

            for (paletteDesktopOverride in listOf(palette.desktopAdaptation, null)) {
                val overrideTag = if (paletteDesktopOverride == null) "nullOverride" else "paletteOverride"
                val resolvedLook = LookResolver.resolve(
                    layout = metroPack,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = paletteDesktopOverride,
                )
                assertEquals(
                    "${palette.key}/$overrideTag must preserve Metro's sharp flat DesktopAdaptation",
                    metroDa,
                    resolvedLook.desktopAdaptation,
                )

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val tag = "${palette.key}/metro/$overrideTag active=$isActive shaded=$isShaded"

                        assertEquals("$tag headerStyle", DesktopHeaderStyle.FLAT, chrome.headerStyle)
                        assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertEquals("$tag panelRadius", 0.dp, chrome.panelRadius)
                        assertEquals("$tag controlRadius", 0.dp, chrome.controlRadius)
                        assertEquals("$tag shape", RectangleShape, chrome.shape)
                        assertFalse("$tag must not resolve glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must not resolve LCARS sweep desk", chrome.isSweepDesk)
                        assertFalse("$tag must not resolve bevel frame", chrome.isBevelFrame)
                        assertFalse("$tag must not resolve Mac Aqua chrome", chrome.isMacAquaChrome)
                        assertFalse("$tag must not resolve geometric stepped chrome", chrome.isGeometricStepped)
                        assertFalse("$tag showElbowBar", chrome.showElbowBar)
                        assertFalse("$tag elbowBadge.visible", chrome.elbowBadge.visible)

                        val compositedTitleBarBg = ColorContrast.compositeOver(
                            chrome.titleBarBackground,
                            chrome.windowSurface,
                        )
                        assertMinContrast(
                            "$tag titleBarForeground on titleBarBackground",
                            chrome.titleBarForeground,
                            compositedTitleBarBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        val actionBtnBg = if (chrome.isTitlebarChrome) chrome.windowSurface else compositedTitleBarBg
                        assertMinContrast(
                            "$tag actionButtonForeground on action button surface",
                            chrome.actionButtonForeground,
                            actionBtnBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        assertMinContrast(
                            "$tag headerAccentRuleColor on titleBarBackground",
                            chrome.headerAccentRuleColor,
                            compositedTitleBarBg,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                        val borderColor = (chrome.border?.brush as? SolidColor)?.value
                        assertNotNull("$tag non-bevel floater border must be present", borderColor)
                        assertMinContrast(
                            "$tag floater border on windowSurface",
                            borderColor!!,
                            chrome.windowSurface,
                            ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun metroCardStyleFlatResolvesBorderlessCardPolicyAndWorkflowCardStylesAcrossAll64Palettes() {
        val metroPack = LayoutPacks.METRO
        assertEquals("Expected 64 palettes in Palettes.ALL", 64, Palettes.ALL.size)
        assertEquals(Color(0xFF000000), OledVoidTokens.BG)
        assertTrue(
            "OledVoidTokens.SURF_LOW must achieve >= 1.09:1 contrast against pure black",
            ColorContrast.contrastRatio(OledVoidTokens.SURF_LOW, OledVoidTokens.BG) >= 1.09,
        )
        assertTrue(
            "OledVoidTokens must preserve strict monotonic luminance ordering BG < SURF_LOW < SURF < SURF2",
            ColorContrast.relativeLuminance(OledVoidTokens.BG) < ColorContrast.relativeLuminance(OledVoidTokens.SURF_LOW) &&
                ColorContrast.relativeLuminance(OledVoidTokens.SURF_LOW) < ColorContrast.relativeLuminance(OledVoidTokens.SURF) &&
                ColorContrast.relativeLuminance(OledVoidTokens.SURF) < ColorContrast.relativeLuminance(OledVoidTokens.SURF2),
        )

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack, scheme)
            val look = LookResolver.resolve(
                layout = metroPack,
                colorScheme = scheme,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val tag = "${palette.key}/metro"

            assertEquals("$tag void surfaceContainerLow", OledVoidTokens.SURF_LOW, scheme.surfaceContainerLow)
            assertEquals("$tag card style", CardStyle.FLAT, look.look.card)
            assertEquals("$tag cardShape", RectangleShape, look.cardShape)
            assertEquals("$tag tileShape", RectangleShape, look.tileShape)
            assertNull("$tag cardBorder must be null for standard CardStyle.FLAT", look.cardBorder)
            assertNull("$tag panelBorder must be null for standard CardStyle.FLAT", look.panelBorder)
            assertEquals("$tag cardShadowElevation", 0.dp, look.cardShadowElevation)
            assertEquals("$tag cardTonalElevation", 0.dp, look.cardTonalElevation)
            assertEquals("$tag cardAccentBarWidth", 4.dp, look.cardAccentBarWidth)
            assertEquals("$tag cardTopRuleWidth", 0.dp, look.cardTopRuleWidth)
            assertEquals("$tag cardBottomRuleWidth", 0.dp, look.cardBottomRuleWidth)

            val hcScheme = buildLinkpointColorScheme(palette, metroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, metroPack, hcScheme, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = metroPack,
                colorScheme = hcScheme,
                extra = hcExtra,
                highContrast = true,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val hcTag = "$tag/hc"
            val hcCardBorder = requireNotNull(hcLook.cardBorder) {
                "$hcTag cardBorder must be non-null for high-contrast CardStyle.FLAT"
            }
            assertEquals("$hcTag cardBorder width", 2.dp, hcCardBorder.width)
            val hcCardBorderColor = requireNotNull((hcCardBorder.brush as? SolidColor)?.value) {
                "$hcTag cardBorder brush must be SolidColor"
            }
            assertMinContrast(
                "$hcTag cardBorder on cardSurface",
                hcCardBorderColor,
                hcLook.cardSurface,
                hcLook.chromeFloor,
            )
            val hcPanelBorder = requireNotNull(hcLook.panelBorder) {
                "$hcTag panelBorder must be non-null for high-contrast CardStyle.FLAT"
            }
            assertEquals("$hcTag panelBorder width", 2.dp, hcPanelBorder.width)
            val hcPanelBorderColor = requireNotNull((hcPanelBorder.brush as? SolidColor)?.value) {
                "$hcTag panelBorder brush must be SolidColor"
            }
            assertMinContrast(
                "$hcTag panelBorder on panelSurface",
                hcPanelBorderColor,
                hcLook.panelSurface,
                hcLook.chromeFloor,
            )
            assertMinContrast(
                "$hcTag panelBorder on cardSurface",
                hcPanelBorderColor,
                hcLook.cardSurface,
                hcLook.chromeFloor,
            )

            for (glassEnabled in listOf(false, true)) {
                val defaultPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = glassEnabled,
                )
                assertNull("$tag glass=$glassEnabled default card policy must be borderless", defaultPolicy.surfaceBorder)
                assertEquals("$tag glass=$glassEnabled surfaceColor", look.cardSurface, defaultPolicy.surfaceColor)
                assertEquals("$tag glass=$glassEnabled tonalElevation", 0.dp, defaultPolicy.tonalElevation)
                assertEquals("$tag glass=$glassEnabled shadowElevation", 0.dp, defaultPolicy.shadowElevation)

                val hcDefaultPolicy = resolveThemedCardSurfacePolicy(
                    look = hcLook,
                    colorScheme = hcScheme,
                    glassEnabled = glassEnabled,
                )
                assertEquals(
                    "$hcTag glass=$glassEnabled default card policy must preserve 2.dp high-contrast border",
                    hcCardBorder,
                    hcDefaultPolicy.surfaceBorder,
                )

                val explicitBorder = BorderStroke(1.dp, scheme.primary)
                val routedPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = glassEnabled,
                    border = explicitBorder,
                )
                assertNull("$tag glass=$glassEnabled routed SolidColor border must omit 4-sided border", routedPolicy.surfaceBorder)
                assertEquals("$tag glass=$glassEnabled routed tonalElevation", 0.dp, routedPolicy.tonalElevation)
                assertEquals("$tag glass=$glassEnabled routed shadowElevation", 0.dp, routedPolicy.shadowElevation)

                val explicitPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = glassEnabled,
                    border = explicitBorder,
                    useDefaultBorder = false,
                )
                assertEquals("$tag glass=$glassEnabled explicit border must be preserved when useDefaultBorder=false", explicitBorder, explicitPolicy.surfaceBorder)
                assertEquals("$tag glass=$glassEnabled explicit tonalElevation", 0.dp, explicitPolicy.tonalElevation)
                assertEquals("$tag glass=$glassEnabled explicit shadowElevation", 0.dp, explicitPolicy.shadowElevation)
            }

            val notificationCases = listOf(
                // (isActive, isUnread, isCaution) to (severity, expectedBg, rawAccentColor)
                Triple(false, false, false) to Triple(null, scheme.surfaceContainerLow, null),
                Triple(true, false, false) to Triple(null, scheme.surfaceContainerHigh, null),
                Triple(true, true, false) to Triple(null, scheme.surfaceContainerHigh, scheme.primary),
                Triple(true, true, false) to Triple(
                    NotificationAlertSeverity.INFO,
                    scheme.subtleContainerTint(ContainerTone.PRIMARY),
                    scheme.primary,
                ),
                Triple(true, true, false) to Triple(
                    NotificationAlertSeverity.WARNING,
                    scheme.subtleContainerTint(ContainerTone.TERTIARY),
                    scheme.tertiary,
                ),
                Triple(true, true, false) to Triple(
                    NotificationAlertSeverity.CRITICAL,
                    scheme.subtleContainerTint(ContainerTone.ERROR),
                    scheme.error,
                ),
                Triple(true, true, true) to Triple(
                    NotificationAlertSeverity.CRITICAL,
                    scheme.subtleContainerTint(ContainerTone.ERROR),
                    scheme.error,
                ),
            )
            for ((flags, expected) in notificationCases) {
                val (isActive, isUnread, isCaution) = flags
                val (severity, expectedBg, rawAccentColor) = expected
                val style = resolveNotificationCardSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    isActive = isActive,
                    isUnread = isUnread,
                    isCautionCard = isCaution,
                    alertSeverity = severity,
                )
                val nTag = "$tag notif active=$isActive unread=$isUnread caution=$isCaution severity=$severity"
                assertEquals("$nTag containerColor", expectedBg, style.containerColor)
                assertNotEquals("$nTag CardStyle.FLAT notification container must not be transparent", Color.Transparent, style.containerColor)
                assertNull("$nTag CardStyle.FLAT notification must omit 4-sided border", style.border)
                if (rawAccentColor == null) {
                    assertEquals("$nTag passive notification accentBarColor", Color.Transparent, style.accentBarColor)
                } else {
                    val accentBar = style.accentBarColor
                    assertNotNull("$nTag active/unread notification accentBarColor must be present", accentBar)
                    assertNotEquals("$nTag active/unread notification accentBarColor must be visible", Color.Transparent, accentBar)
                    val effectiveCardBg = ColorContrast.compositeOver(expectedBg, scheme.background)
                    assertMinContrast(
                        "$nTag accentBarColor on background",
                        accentBar!!,
                        scheme.background,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    assertMinContrast(
                        "$nTag accentBarColor on card surface",
                        accentBar,
                        effectiveCardBg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            val radarCases = listOf(
                Triple(false, false, Color.Transparent),
                Triple(true, false, scheme.primary),
                Triple(true, true, scheme.primary),
                Triple(false, true, scheme.primary),
            )
            for ((isSelected, isConferenceSelected, expectedAccentBarColor) in radarCases) {
                val style = resolveRadarCardBorderStyle(
                    look = look,
                    colorScheme = scheme,
                    isSelected = isSelected,
                    isConferenceSelected = isConferenceSelected,
                )
                val rTag = "$tag radar selected=$isSelected conference=$isConferenceSelected"
                assertNull("$rTag CardStyle.FLAT radar must omit 4-sided border", style.border)
                assertNull("$rTag CardStyle.FLAT radar must omit borderColor", style.borderColor)
                assertEquals("$rTag CardStyle.FLAT radar accentBarColor", expectedAccentBarColor, style.accentBarColor)
            }
        }
    }

    @Test
    fun lcarsFloaterChromeIsStrictlyGatedAcrossAll21LayoutsAnd64PalettesPlusNullAdaptation() {
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(64, Palettes.ALL.size)
        assertFalse(
            "DesktopAdaptation.DEFAULT.sweep.showElbowBar must be false",
            DesktopAdaptation.DEFAULT.sweep.showElbowBar,
        )
        assertFalse(
            "CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION.sweep.showElbowBar must be false",
            CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION.sweep.showElbowBar,
        )
        assertFalse(
            "FRUTIGER_AERO desktopAdaptation must disable sweep.showElbowBar",
            LayoutPacks.FRUTIGER_AERO.desktopAdaptation.sweep.showElbowBar,
        )
        assertFalse(
            "LIQUID_GLASS desktopAdaptation must disable sweep.showElbowBar",
            LayoutPacks.LIQUID_GLASS.desktopAdaptation.sweep.showElbowBar,
        )
        assertTrue(
            "LCARS desktopAdaptation must keep sweep.showElbowBar enabled",
            LayoutPacks.LCARS.desktopAdaptation.sweep.showElbowBar,
        )

        val lcarsForcedAdaptation = DesktopAdaptation.DEFAULT.copy(
            windowChrome = DesktopAdaptation.DEFAULT.windowChrome.copy(
                headerStyle = DesktopHeaderStyle.LCARS_ELBOW,
            ),
            sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = true),
        )

        for (pack in LayoutPacks.ALL) {
            val isLcars = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME
            for (palette in Palettes.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                for (usePaletteAdaptation in listOf(true, false)) {
                    val paletteAdaptation = if (usePaletteAdaptation) palette.desktopAdaptation else null
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = scheme,
                        extra = extra,
                        paletteEffects = palette.effects,
                        paletteDesktopAdaptation = paletteAdaptation,
                    )
                    val mode = if (usePaletteAdaptation) "paletteAdaptation" else "nullAdaptation"
                    if (!isLcars) {
                        assertFalse(
                            "${pack.key} × ${palette.key} ($mode) must not propagate sweep.showElbowBar",
                            look.desktopAdaptation.sweep.showElbowBar,
                        )
                        assertNotEquals(
                            "${pack.key} × ${palette.key} ($mode) must not propagate LCARS_ELBOW headerStyle",
                            DesktopHeaderStyle.LCARS_ELBOW,
                            look.desktopAdaptation.windowChrome.headerStyle,
                        )
                    }
                    for (isActive in listOf(true, false)) {
                        for (isShaded in listOf(true, false)) {
                            val tag = "${pack.key} × ${palette.key} ($mode) active=$isActive shaded=$isShaded"
                            val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                            if (isLcars) {
                                assertTrue("$tag LCARS must enable isSweepDesk", chrome.isSweepDesk)
                                assertTrue("$tag LCARS must enable showElbowBar", chrome.showElbowBar)
                                assertTrue("$tag LCARS must show elbowBadge", chrome.elbowBadge.visible)
                                assertEquals(
                                    "$tag LCARS elbowBadge label",
                                    if (isActive) "LCARS" else "SYS",
                                    chrome.elbowBadge.label,
                                )
                                assertEquals(
                                    "$tag LCARS pill action buttons",
                                    FloaterActionButtonStyle.PILL,
                                    chrome.actionButtonStyle,
                                )
                            } else {
                                assertFalse("$tag non-LCARS must not enable isSweepDesk", chrome.isSweepDesk)
                                assertFalse("$tag non-LCARS must not enable showElbowBar", chrome.showElbowBar)
                                assertFalse("$tag non-LCARS must not show elbowBadge", chrome.elbowBadge.visible)
                                assertNotEquals(
                                    "$tag non-LCARS must not resolve LCARS_ELBOW headerStyle",
                                    DesktopHeaderStyle.LCARS_ELBOW,
                                    chrome.headerStyle,
                                )
                            }
                        }
                    }
                }
            }

            if (!isLcars) {
                val samplePalette = Palettes.byKey("lcars")
                val sampleScheme = buildLinkpointColorScheme(samplePalette, pack)
                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(true, false)) {
                        val direct = LookResolver.resolveFloaterChrome(
                            layout = pack,
                            colorScheme = sampleScheme,
                            isActive = isActive,
                            isShaded = isShaded,
                            desktopAdaptation = lcarsForcedAdaptation,
                        )
                        val tag = "${pack.key} direct LCARS adaptation active=$isActive shaded=$isShaded"
                        assertFalse("$tag must not enable isSweepDesk", direct.isSweepDesk)
                        assertFalse("$tag must not enable showElbowBar", direct.showElbowBar)
                        assertFalse("$tag must not show elbowBadge", direct.elbowBadge.visible)
                    }
                }
            }
        }
    }

    @Test
    fun imComposeResidentCardShapeTokensFollowLookAcrossAllLayoutPacks() {
        val samplePalette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(samplePalette, pack)
            val extra = buildLinkpointExtraColors(samplePalette, pack, scheme)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            val shapes = resolveImComposeResidentShapeTokens(resolved)

            assertEquals(
                "${pack.key} ImComposeResidentCard avatarShape must match look.badgeShape",
                resolved.badgeShape,
                shapes.avatarShape,
            )
            assertEquals(
                "${pack.key} ImComposeResidentCard statusDotShape must match look.statusDotShape",
                resolved.statusDotShape,
                shapes.statusDotShape,
            )

            when {
                pack.look.card == CardStyle.CHAMFER -> {
                    assertEquals(
                        "${pack.key} chamfered pack statusDotShape must match badgeShape",
                        resolved.badgeShape,
                        shapes.statusDotShape,
                    )
                    assertTrue(
                        "${pack.key} chamfered pack statusDotShape must be CutCornerShape",
                        shapes.statusDotShape is CutCornerShape,
                    )
                    assertTrue(
                        "${pack.key} chamfered pack avatarShape must be CutCornerShape",
                        shapes.avatarShape is CutCornerShape,
                    )
                }

                pack.cornerProfile == CornerProfile.SHARP -> {
                    assertEquals(
                        "${pack.key} sharp pack statusDotShape must be RectangleShape",
                        RectangleShape,
                        shapes.statusDotShape,
                    )
                    assertNotEquals(
                        "${pack.key} sharp pack avatarShape must not hardcode CircleShape",
                        CircleShape,
                        shapes.avatarShape,
                    )
                }

                else -> {
                    assertEquals(
                        "${pack.key} non-sharp pack statusDotShape must be CircleShape",
                        CircleShape,
                        shapes.statusDotShape,
                    )
                }
            }
        }

        for (chamferPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            val chamferScheme = buildLinkpointColorScheme(samplePalette, chamferPack)
            val chamferLook = LookResolver.resolve(
                chamferPack,
                chamferScheme,
                buildLinkpointExtraColors(samplePalette, chamferPack, chamferScheme),
            )
            val chamferShapes = resolveImComposeResidentShapeTokens(chamferLook)
            assertTrue(
                "${chamferPack.key} avatarShape must be CutCornerShape",
                chamferShapes.avatarShape is CutCornerShape,
            )
            assertEquals(
                "${chamferPack.key} statusDotShape must match badgeShape",
                chamferLook.badgeShape,
                chamferShapes.statusDotShape,
            )
            assertTrue(
                "${chamferPack.key} statusDotShape must be CutCornerShape",
                chamferShapes.statusDotShape is CutCornerShape,
            )
        }

        val ruleRailScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.RULE_RAIL)
        val ruleRailLook = LookResolver.resolve(
            LayoutPacks.RULE_RAIL,
            ruleRailScheme,
            buildLinkpointExtraColors(samplePalette, LayoutPacks.RULE_RAIL, ruleRailScheme),
        )
        val ruleRailShapes = resolveImComposeResidentShapeTokens(ruleRailLook)
        assertEquals("RULE_RAIL avatarShape must be RectangleShape", RectangleShape, ruleRailShapes.avatarShape)
        assertEquals("RULE_RAIL statusDotShape must be RectangleShape", RectangleShape, ruleRailShapes.statusDotShape)

        val m3Scheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.M3_EXPRESSIVE)
        val m3Look = LookResolver.resolve(
            LayoutPacks.M3_EXPRESSIVE,
            m3Scheme,
            buildLinkpointExtraColors(samplePalette, LayoutPacks.M3_EXPRESSIVE, m3Scheme),
        )
        val m3Shapes = resolveImComposeResidentShapeTokens(m3Look)
        assertEquals("M3_EXPRESSIVE avatarShape must be pill RoundedCornerShape(999.dp)", RoundedCornerShape(999.dp), m3Shapes.avatarShape)
        assertEquals("M3_EXPRESSIVE statusDotShape must be CircleShape", CircleShape, m3Shapes.statusDotShape)
    }

    @Test
    fun lcarsWireframeElbowColorsMeetChromeContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertFalse(
            "LayoutPacks.DEFAULT must be non-void so light palettes retain light accents",
            LayoutPacks.DEFAULT.useVoidBackground,
        )

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val frameBg = scheme.scrim
            for (selected in listOf(true, false)) {
                val elbowColors = lcarsWireframeElbowColors(
                    colorScheme = scheme,
                    selected = selected,
                    frameBg = frameBg,
                )
                val rawTop = if (selected) scheme.primary else scheme.secondary
                val rawLower = scheme.tertiary

                val topRatio = ColorContrast.contrastRatio(elbowColors.topElbow, frameBg)
                if (topRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key} (selected=$selected) topElbow contrast=$topRatio < ${ColorContrast.WCAG_AA_CHROME}"
                }
                val lowerRatio = ColorContrast.contrastRatio(elbowColors.lowerElbow, frameBg)
                if (lowerRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key} (selected=$selected) lowerElbow contrast=$lowerRatio < ${ColorContrast.WCAG_AA_CHROME}"
                }

                if (ColorContrast.contrastRatio(rawTop.copy(alpha = 1f), frameBg.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME) {
                    assertEquals(
                        "${palette.key} (selected=$selected) already-passing topElbow must stay unchanged",
                        rawTop.copy(alpha = 1f),
                        elbowColors.topElbow,
                    )
                }
                if (ColorContrast.contrastRatio(rawLower.copy(alpha = 1f), frameBg.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME) {
                    assertEquals(
                        "${palette.key} (selected=$selected) already-passing lowerElbow must stay unchanged",
                        rawLower.copy(alpha = 1f),
                        elbowColors.lowerElbow,
                    )
                }
            }
        }

        assertTrue(
            "LCARS wireframe elbow contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsWireframeElbowColorsMeetHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val baseScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = true)
            for (selected in listOf(true, false)) {
                assertEquals(
                    "${palette.key} (selected=$selected) highContrast=false must match default",
                    lcarsWireframeElbowColors(baseScheme, selected = selected, frameBg = baseScheme.scrim),
                    lcarsWireframeElbowColors(baseScheme, selected = selected, frameBg = baseScheme.scrim, highContrast = false),
                )

                val elbowColors = lcarsWireframeElbowColors(
                    colorScheme = hcScheme,
                    selected = selected,
                    frameBg = hcScheme.scrim,
                    highContrast = true,
                )
                val topRatio = ColorContrast.contrastRatio(elbowColors.topElbow, hcScheme.scrim)
                if (topRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                    failures += "${palette.key} (selected=$selected) hc topElbow contrast=$topRatio < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}"
                }
                val lowerRatio = ColorContrast.contrastRatio(elbowColors.lowerElbow, hcScheme.scrim)
                if (lowerRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                    failures += "${palette.key} (selected=$selected) hc lowerElbow contrast=$lowerRatio < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}"
                }
            }
        }

        assertTrue(
            "LCARS wireframe elbow high-contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun borderStrokeEnforcesControlBorderWidthFloorInZeroBorderPacksWhilePreservingTransparentAndOptOut() {
        val zeroBorderPacks = listOf(
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.PSP_XMB,
        )
        for (layout in zeroBorderPacks) {
            assertEquals("${layout.key} must remain a 0.dp borderWidth pack", 0.dp, layout.borderWidth)
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, layout, scheme)
                val look = LookResolver.resolve(layout, scheme, extra, highContrast = false)

                val zeroWidthStroke = look.borderStroke(color = scheme.outlineVariant, width = 0.dp)
                assertTrue(
                    "$tag borderStroke(width = 0.dp) width ${zeroWidthStroke.width} must be >= 1.dp",
                    zeroWidthStroke.width >= 1.dp,
                )
                assertEquals(
                    "$tag borderStroke(width = 0.dp) must clamp to controlBorderWidth",
                    look.controlBorderWidth,
                    zeroWidthStroke.width,
                )

                val subFloorStroke = look.borderStroke(color = scheme.outlineVariant, width = 0.5.dp)
                assertEquals(
                    "$tag borderStroke(width = 0.5.dp) must clamp to controlBorderWidth",
                    look.controlBorderWidth,
                    subFloorStroke.width,
                )

                val widerStroke = look.borderStroke(color = scheme.primary, width = 3.dp)
                assertEquals(
                    "$tag borderStroke(width = 3.dp) must preserve wider explicit width",
                    3.dp,
                    widerStroke.width,
                )

                val transparentStroke = look.borderStroke(color = Color.Transparent, width = 0.5.dp)
                assertEquals(
                    "$tag borderStroke(Color.Transparent, width = 0.5.dp) must preserve requested width",
                    0.5.dp,
                    transparentStroke.width,
                )
                assertEquals(
                    "$tag borderStroke(Color.Transparent, width = 0.5.dp) must preserve Color.Transparent",
                    Color.Transparent,
                    (transparentStroke.brush as SolidColor).value,
                )

                val hairlineOptOut = look.borderStroke(
                    color = scheme.outlineVariant,
                    width = 0.75.dp,
                    enforceMinWidth = false,
                )
                assertEquals(
                    "$tag borderStroke(enforceMinWidth = false, width = 0.75.dp) must preserve requested width",
                    0.75.dp,
                    hairlineOptOut.width,
                )
            }
        }
    }

    @Test
    fun desktopCapsuleChromeGatingPreservesNonCapsuleFrostedTaskbarShapesAndGuardsTerminalDividers() {
        // Capsule gating restricts 999dp capsule chrome to LIQUID_GLASS and ORBITAL_HUD
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.LIQUID_GLASS))
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.ORBITAL))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.POLISHED))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.PSP_XMB))

        // POLISHED and PSP_XMB remain SurfaceTreatment.FROSTED while preserving their DesktopAdaptation taskbar shapes
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.POLISHED))
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.PSP_XMB))
        val polishedTaskbar = LookResolver.resolveDesktopTaskbarChrome(LayoutPacks.POLISHED.desktopAdaptation)
        assertEquals(RoundedCornerShape(12.dp), polishedTaskbar.buttonShape)
        assertEquals(RoundedCornerShape(12.dp), polishedTaskbar.quickChatShape)
        val pspXmbTaskbar = LookResolver.resolveDesktopTaskbarChrome(LayoutPacks.PSP_XMB.desktopAdaptation)
        assertEquals(RoundedCornerShape(8.dp), pspXmbTaskbar.buttonShape)
        assertEquals(RoundedCornerShape(8.dp), pspXmbTaskbar.quickChatShape)

        // TERMINAL_BAR, LCARS_ELBOW, and STARGATE_TACTICAL join FLAT, RULE, and EDITORIAL in omitting the redundant ThemedHorizontalDivider
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.TERMINAL_BAR))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.FLAT))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.RULE))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.EDITORIAL))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.LCARS_ELBOW))
        assertFalse(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.STARGATE_TACTICAL))
        assertTrue(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.STANDARD))
        assertTrue(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.GLASS))
        assertTrue(shouldEmitFloaterHeaderDivider(DesktopHeaderStyle.GEOMETRIC_STEPPED))

        val stargateScheme = buildLinkpointColorScheme(Palettes.byKey("stargate_atlantis"), LayoutPacks.STARGATE)
        val stargateActive = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateScheme,
            isActive = true,
            isShaded = false,
            highContrast = false,
        )
        val stargateInactive = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateScheme,
            isActive = false,
            isShaded = false,
            highContrast = false,
        )
        val stargateActiveHc = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateScheme,
            isActive = true,
            isShaded = false,
            highContrast = true,
        )
        val defaultExpanded = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.DEFAULT,
            colorScheme = buildLinkpointColorScheme(Palettes.byKey("classic"), LayoutPacks.DEFAULT),
            isActive = true,
            isShaded = false,
        )

        val activeGeom = requireNotNull(app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateActive, shaded = false, highContrast = false))
        val inactiveGeom = requireNotNull(app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateInactive, shaded = false, highContrast = false))
        val activeHcGeom = requireNotNull(app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateActiveHc, shaded = false, highContrast = true))
        assertTrue(activeGeom.dividerStrokeWidth > inactiveGeom.dividerStrokeWidth)
        assertTrue(activeGeom.chevronStripHeight > inactiveGeom.chevronStripHeight)
        assertTrue(activeHcGeom.dividerStrokeWidth > activeGeom.dividerStrokeWidth)
        assertTrue(activeHcGeom.chevronStripHeight > activeGeom.chevronStripHeight)
        assertTrue(activeGeom.activeChevronIndex > inactiveGeom.activeChevronIndex)
        assertEquals(null, app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(stargateActive, shaded = true, highContrast = false))
        assertEquals(null, app.linkpoint.viewer.ui.resolveStargateHeaderRuleGeometry(defaultExpanded, shaded = false, highContrast = false))
    }

    @Test
    fun ruledAndQuietCardSurfacesNormalizeOpaqueNeutralContainerOverrides() {
        val ruledPacks = listOf(LayoutPacks.SWISS, LayoutPacks.RULE_RAIL, LayoutPacks.PRESS)
        val palettes = Palettes.ALL

        for (pack in ruledPacks) {
            for (palette in palettes) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, scheme)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = false)
                val highContrastLook = LookResolver.resolve(pack, scheme, extra, highContrast = true)
                val tag = "${pack.key}/${palette.key}"

                assertEquals("$tag standard contrast cardSurface must be Transparent", Color.Transparent, look.cardSurface)
                assertNotEquals("$tag highContrast cardSurface must stay opaque", Color.Transparent, highContrastLook.cardSurface)

                val neutralTokens = listOf(
                    "surface" to scheme.surface,
                    "surfaceContainerLowest" to scheme.surfaceContainerLowest,
                    "surfaceContainerLow" to scheme.surfaceContainerLow,
                    "surfaceContainer" to scheme.surfaceContainer,
                    "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                    "surfaceContainerHighest" to scheme.surfaceContainerHighest,
                    "surfaceVariant" to scheme.surfaceVariant,
                    "surfaceDim" to scheme.surfaceDim,
                    "surfaceBright" to scheme.surfaceBright,
                    "background" to scheme.background,
                )

                val semanticContainers = setOf(
                    scheme.errorContainer.copy(alpha = 1f),
                    scheme.primaryContainer.copy(alpha = 1f),
                    scheme.secondaryContainer.copy(alpha = 1f),
                    scheme.tertiaryContainer.copy(alpha = 1f),
                )
                for ((tokenName, tokenColor) in neutralTokens) {
                    if (tokenColor.copy(alpha = 1f) in semanticContainers) continue
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = tokenColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfaceStyle must normalize to Transparent",
                        Color.Transparent,
                        style.containerColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfaceStyle must use look.cardContentColor",
                        look.cardContentColor,
                        style.contentColor,
                    )

                    val (policyStyle, backdropPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = tokenColor,
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfacePolicy style must normalize to Transparent",
                        Color.Transparent,
                        policyStyle.containerColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD resolveThemedSurfacePolicy surfaceColor must normalize to Transparent",
                        Color.Transparent,
                        backdropPolicy.surfaceColor,
                    )
                    assertEquals(
                        "$tag $tokenName CARD normalized backdrop must suppress tonalElevation",
                        0.dp,
                        backdropPolicy.tonalElevation,
                    )
                    assertEquals(
                        "$tag $tokenName CARD normalized backdrop must suppress shadowElevation",
                        0.dp,
                        backdropPolicy.shadowElevation,
                    )

                    val cardPolicy = resolveThemedCardSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        containerColor = tokenColor,
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                    )
                    assertEquals(
                        "$tag $tokenName resolveThemedCardSurfacePolicy must normalize to Transparent",
                        Color.Transparent,
                        cardPolicy.surfaceColor,
                    )
                    assertEquals(
                        "$tag $tokenName resolveThemedCardSurfacePolicy must suppress tonalElevation",
                        0.dp,
                        cardPolicy.tonalElevation,
                    )
                    assertEquals(
                        "$tag $tokenName resolveThemedCardSurfacePolicy must suppress shadowElevation",
                        0.dp,
                        cardPolicy.shadowElevation,
                    )
                }

                // High contrast mode normalizes explicit neutral CARD fills to opaque cardSurface
                // while keeping CardStyle.QUIET TILE neutral overrides excluded from card normalization.
                if (scheme.surfaceContainerLow.copy(alpha = 1f) !in semanticContainers) {
                    val hcStyle = resolveThemedSurfaceStyle(
                        look = highContrastLook,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(
                        "$tag highContrast=true must normalize explicit neutral CARD containerColor to cardSurface",
                        highContrastLook.cardSurface,
                        hcStyle.containerColor,
                    )
                    val (hcPolicyStyle, hcBackdropPolicy) = resolveThemedSurfacePolicy(
                        look = highContrastLook,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(highContrastLook.cardSurface, hcPolicyStyle.containerColor)
                    assertEquals(highContrastLook.cardSurface, hcBackdropPolicy.surfaceColor)
                }
                if (pack.look.card == CardStyle.QUIET && scheme.surfaceContainerHigh.copy(alpha = 1f) !in semanticContainers) {
                    val hcQuietTileStyle = resolveThemedSurfaceStyle(
                        look = highContrastLook,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = scheme.surfaceContainerHigh,
                    )
                    assertEquals(
                        "$tag highContrast=true CardStyle.QUIET TILE must preserve explicit neutral containerColor",
                        scheme.surfaceContainerHigh,
                        hcQuietTileStyle.containerColor,
                    )
                }

                // Explicit opt-out keeps neutral containerColor
                val optOutStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = scheme.surfaceContainerLow,
                    allowNeutralCardFillNormalization = false,
                )
                assertEquals(
                    "$tag allowNeutralCardFillNormalization=false must preserve neutral CARD containerColor",
                    scheme.surfaceContainerLow,
                    optOutStyle.containerColor,
                )
                val (optOutPolicyStyle, optOutBackdropPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = scheme.surfaceContainerLow,
                    allowNeutralCardFillNormalization = false,
                )
                assertEquals(scheme.surfaceContainerLow, optOutPolicyStyle.containerColor)
                assertEquals(scheme.surfaceContainerLow, optOutBackdropPolicy.surfaceColor)
                val optOutCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    containerColor = scheme.surfaceContainerLow,
                    allowNeutralCardFillNormalization = false,
                )
                assertEquals(scheme.surfaceContainerLow, optOutCardPolicy.surfaceColor)

                // Semantic highlight fills and translucent fills are preserved
                val preservedColors = listOf(
                    "errorContainer" to scheme.errorContainer,
                    "primaryContainer" to scheme.primaryContainer,
                    "secondaryContainer" to scheme.secondaryContainer,
                    "tertiaryContainer" to scheme.tertiaryContainer,
                    "translucentSurfaceLow" to scheme.surfaceContainerLow.copy(alpha = 0.85f),
                    "translucentSurface" to scheme.surface.copy(alpha = 0.5f),
                )
                for ((label, color) in preservedColors) {
                    val semanticStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = scheme,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = color,
                    )
                    assertEquals(
                        "$tag $label must be preserved in resolveThemedSurfaceStyle",
                        color,
                        semanticStyle.containerColor,
                    )
                    val (semanticPolicyStyle, semanticBackdropPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = color,
                    )
                    assertEquals(color, semanticPolicyStyle.containerColor)
                    assertEquals(color, semanticBackdropPolicy.surfaceColor)
                }

                // TILE normalizes non-semantic neutral fills to Color.Transparent in CardStyle.RULE and preserves them in CardStyle.QUIET
                val semanticContainerSet = setOf(
                    scheme.primaryContainer,
                    scheme.secondaryContainer,
                    scheme.tertiaryContainer,
                    scheme.errorContainer,
                )
                val expectedTileNeutral = if (look.tileSurface == Color.Transparent && scheme.surfaceContainerLow !in semanticContainerSet) {
                    Color.Transparent
                } else {
                    scheme.surfaceContainerLow
                }
                val tileNeutralStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = scheme.surfaceContainerLow,
                )
                assertEquals(
                    "$tag role=TILE neutral containerColor",
                    expectedTileNeutral,
                    tileNeutralStyle.containerColor,
                )
                val (tilePolicyStyle, tileBackdropPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = scheme.surfaceContainerLow,
                )
                assertEquals(expectedTileNeutral, tilePolicyStyle.containerColor)
                assertEquals(expectedTileNeutral, tileBackdropPolicy.surfaceColor)

                // Non-CARD/TILE roles keep explicit neutral containerColor
                val nonCardRoles = listOf(
                    ThemedSurfaceRole.BADGE,
                    ThemedSurfaceRole.PANEL,
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                )
                for (role in nonCardRoles) {
                    val roleStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = scheme,
                        role = role,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(
                        "$tag role=$role must preserve explicit neutral containerColor",
                        scheme.surfaceContainerLow,
                        roleStyle.containerColor,
                    )
                    val (rolePolicyStyle, roleBackdropPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = role,
                        containerColor = scheme.surfaceContainerLow,
                    )
                    assertEquals(scheme.surfaceContainerLow, rolePolicyStyle.containerColor)
                    assertEquals(scheme.surfaceContainerLow, roleBackdropPolicy.surfaceColor)
                }
            }
        }

        // Non-ruled layout packs keep explicit neutral CARD containerColor
        val nonRuledPacks = LayoutPacks.ALL.filter {
            it.look.card != CardStyle.RULE && it.look.card != CardStyle.QUIET
        }
        val defaultPalette = Palettes.ALL.first()
        for (pack in nonRuledPacks) {
            val scheme = buildLinkpointColorScheme(defaultPalette, pack)
            val extra = buildLinkpointExtraColors(defaultPalette, pack, scheme)
            val look = LookResolver.resolve(pack, scheme, extra, highContrast = false)
            val style = resolveThemedSurfaceStyle(
                look = look,
                colorScheme = scheme,
                role = ThemedSurfaceRole.CARD,
                containerColor = scheme.surfaceContainerHigh,
            )
            assertEquals(
                "${pack.key} non-ruled pack must preserve explicit neutral CARD containerColor",
                scheme.surfaceContainerHigh,
                style.containerColor,
            )
        }
    }

    @Test
    fun pressEditorialControlBordersScaleWithControlBorderWidthInHighContrastMode() {
        val press = LayoutPacks.PRESS
        assertEquals(1.dp, press.borderWidth)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, press)
            val extra = buildLinkpointExtraColors(palette, press, scheme)

            val standard = LookResolver.resolve(press, scheme, extra, highContrast = false)
            assertEquals(SwitchControlStyle.EDITORIAL_RULE, standard.controlProfile.switchStyle)
            assertEquals(CheckboxControlStyle.EDITORIAL_RULE, standard.controlProfile.checkboxStyle)
            assertEquals(RadioControlStyle.EDITORIAL_SQUARE, standard.controlProfile.radioStyle)
            assertEquals(SliderThumbStyle.EDITORIAL_MARKER, standard.controlProfile.sliderThumbStyle)
            assertEquals("${palette.key} PRESS standard controlBorderWidth must be 1.dp", 1.dp, standard.controlBorderWidth)
            assertEquals(
                "${palette.key} PRESS standard switch/checkbox border width must stay 1.dp",
                1.dp,
                resolveEditorialControlBorderWidth(standard),
            )
            assertEquals(
                "${palette.key} PRESS standard unselected radio border width must stay 1.dp",
                1.dp,
                resolveEditorialRadioBorderWidth(standard, selected = false),
            )
            assertEquals(
                "${palette.key} PRESS standard selected radio border width must preserve 1.5.dp emphasis",
                1.5.dp,
                resolveEditorialRadioBorderWidth(standard, selected = true),
            )

            val highContrast = LookResolver.resolve(press, scheme, extra, highContrast = true)
            assertEquals("${palette.key} PRESS high-contrast controlBorderWidth must be 2.dp", 2.dp, highContrast.controlBorderWidth)
            assertEquals(
                "${palette.key} PRESS high-contrast switch/checkbox border width must scale to 2.dp",
                2.dp,
                resolveEditorialControlBorderWidth(highContrast),
            )
            assertEquals(
                "${palette.key} PRESS high-contrast unselected radio border width must scale to 2.dp",
                2.dp,
                resolveEditorialRadioBorderWidth(highContrast, selected = false),
            )
            assertEquals(
                "${palette.key} PRESS high-contrast selected radio border width must scale to 2.dp",
                2.dp,
                resolveEditorialRadioBorderWidth(highContrast, selected = true),
            )
        }
    }

    @Test
    fun nonFrostedControlTrackOnEnforcesChromeContrastAgainstCardSurfaceForLowContrastSchemes() {
        val nonFrostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) != SurfaceTreatment.FROSTED
        }
        assertTrue("Expected Press to be included in non-frosted packs", LayoutPacks.PRESS in nonFrostedPacks)

        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }

        for (pack in nonFrostedPacks) {
            for (highContrast in listOf(false, true)) {
                val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
                val expectedTextFloor = ColorContrast.textFloor(highContrast)

                val baseLightScheme = buildLinkpointColorScheme(lightPalette, pack)
                val lightExtra = buildLinkpointExtraColors(lightPalette, pack, baseLightScheme)
                val lowContrastLightScheme = baseLightScheme.copy(
                    primary = Color(0xFFE6E6E6),
                    onPrimary = Color(0xFFDFDFDF),
                    surface = Color(0xFFF5F5F5),
                    surfaceContainer = Color(0xFFF2F2F2),
                    surfaceContainerLow = Color(0xFFF4F4F4),
                    surfaceContainerHigh = Color(0xFFEEEEEE),
                    background = Color(0xFFF5F5F5),
                )
                val resolvedLight = LookResolver.resolve(
                    pack,
                    lowContrastLightScheme,
                    lightExtra,
                    highContrast = highContrast,
                )
                val lightTag = "${pack.key} low-contrast light (hc=$highContrast)"
                assertNotEquals(
                    "$lightTag controlTrackOn must shift away from low-contrast raw primary",
                    lowContrastLightScheme.primary,
                    resolvedLight.controlTrackOn,
                )
                assertMinContrast(
                    "$lightTag controlTrackOn vs cardContrastSurface",
                    resolvedLight.controlTrackOn,
                    resolvedLight.cardContrastSurface,
                    expectedChromeFloor,
                )
                assertMinContrast(
                    "$lightTag controlThumbOn vs controlTrackOn",
                    resolvedLight.controlThumbOn,
                    resolvedLight.controlTrackOn,
                    expectedTextFloor,
                )

                val baseDarkScheme = buildLinkpointColorScheme(darkPalette, pack)
                val darkExtra = buildLinkpointExtraColors(darkPalette, pack, baseDarkScheme)
                val lowContrastDarkScheme = baseDarkScheme.copy(
                    primary = Color(0xFF282828),
                    onPrimary = Color(0xFF2F2F2F),
                    surface = Color(0xFF181818),
                    surfaceContainer = Color(0xFF1B1B1B),
                    surfaceContainerLow = Color(0xFF191919),
                    surfaceContainerHigh = Color(0xFF1E1E1E),
                    background = Color(0xFF181818),
                )
                val resolvedDark = LookResolver.resolve(
                    pack,
                    lowContrastDarkScheme,
                    darkExtra,
                    highContrast = highContrast,
                )
                val darkTag = "${pack.key} low-contrast dark (hc=$highContrast)"
                assertNotEquals(
                    "$darkTag controlTrackOn must shift away from low-contrast raw primary",
                    lowContrastDarkScheme.primary,
                    resolvedDark.controlTrackOn,
                )
                assertMinContrast(
                    "$darkTag controlTrackOn vs cardContrastSurface",
                    resolvedDark.controlTrackOn,
                    resolvedDark.cardContrastSurface,
                    expectedChromeFloor,
                )
                assertMinContrast(
                    "$darkTag controlThumbOn vs controlTrackOn",
                    resolvedDark.controlThumbOn,
                    resolvedDark.controlTrackOn,
                    expectedTextFloor,
                )
            }
        }
    }

    @Test
    fun macAquaStructuralIdentityFlagsStayTrueInHighContrastAndStayIsolatedToMacAqua() {
        val palette = Palettes.byKey("aqua_pinstripe")
        for (pack in LayoutPacks.ALL) {
            val expectedMacAqua = pack.navChrome == NavChrome.MAC_AQUA
            assertEquals(
                "LookResolver.usesMacAquaControls(${pack.key})",
                expectedMacAqua,
                LookResolver.usesMacAquaControls(pack),
            )
            assertEquals(
                "LookResolver.usesMacAquaFloatingDock(${pack.key})",
                expectedMacAqua,
                LookResolver.usesMacAquaFloatingDock(pack),
            )

            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, scheme)
            for (highContrast in listOf(false, true)) {
                val resolved = LookResolver.resolve(
                    pack,
                    scheme,
                    extra,
                    palette.effects,
                    palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                assertEquals(
                    "ResolvedLook.usesMacAquaControls(${pack.key}, hc=$highContrast)",
                    expectedMacAqua,
                    resolved.usesMacAquaControls,
                )
                assertEquals(
                    "ResolvedLook.usesMacAquaFloatingDock(${pack.key}, hc=$highContrast)",
                    expectedMacAqua,
                    resolved.usesMacAquaFloatingDock,
                )
                if (expectedMacAqua) {
                    val expectedTreatment = if (highContrast) {
                        SurfaceTreatment.STANDARD
                    } else {
                        SurfaceTreatment.AQUA_PORCELAIN
                    }
                    assertEquals(
                        "MAC_AQUA surfaceTreatment (hc=$highContrast)",
                        expectedTreatment,
                        resolved.surfaceTreatment,
                    )
                }
            }
        }
    }

    @Test
    fun resolveThemedSurfaceStyleHonorsLookTextFloorAcrossAll64PalettesInStandardAndHighContrast() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val packs = listOf(LayoutPacks.DEFAULT, LayoutPacks.FRUTIGER_AERO, LayoutPacks.LIQUID_GLASS, LayoutPacks.METRO)
        val nonCardRoles = listOf(
            ThemedSurfaceRole.VIEWPORT_OVERLAY,
            ThemedSurfaceRole.PANEL,
            ThemedSurfaceRole.TILE,
            ThemedSurfaceRole.BADGE,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in packs) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val expectedFloor = look.textFloor
                    val tag = "${palette.key}×${pack.key}(hc=$highContrast)"

                    for (role in nonCardRoles) {
                        val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                        val contrastBg = when {
                            style.containerColor == Color.Transparent -> cs.surface
                            style.containerColor.alpha < 1f -> style.containerColor.compositeOver(cs.surface)
                            else -> style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag role=$role ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }

                    // Custom containerColor CARD (e.g., primaryContainer, surfaceContainerHigh)
                    for ((label, customContainer) in listOf(
                        "primaryContainer" to cs.primaryContainer,
                        "surfaceContainerHigh" to cs.surfaceContainerHigh,
                    )) {
                        val style = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = customContainer,
                            allowNeutralCardFillNormalization = false,
                        )
                        val contrastBg = if (style.containerColor.alpha < 1f) {
                            style.containerColor.compositeOver(cs.surface)
                        } else {
                            style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag customCard($label) ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedSurfaceStyle look.textFloor failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedTabColorsCalibratesSelectedAndCustomUnselectedAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val packs = listOf(LayoutPacks.DEFAULT, LayoutPacks.FRUTIGER_AERO, LayoutPacks.LIQUID_GLASS, LayoutPacks.MAC_AQUA)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in packs) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val rowStyle = resolveThemedTabRowStyle(look = look, colorScheme = cs)
                    val tabColors = resolveThemedTabColors(
                        look = look,
                        colorScheme = cs,
                        selectedContentColor = cs.onSurface,
                        unselectedContentColor = cs.onSurfaceVariant,
                        tabRowContainerColor = rowStyle.containerColor,
                        selectedContainerColor = cs.primaryContainer,
                        inAeroGlossHost = look.surfaceTreatment == SurfaceTreatment.GLOSS,
                        specularHighlight = ColorContrast.specularHighlightFor(cs, extra),
                        selected = true,
                        enabled = true,
                    )
                    val expectedFloor = look.textFloor
                    val tag = "${palette.key}×${pack.key}(hc=$highContrast)"
                    val rowBg = when {
                        rowStyle.containerColor == Color.Transparent -> cs.surface
                        rowStyle.containerColor.alpha < 1f -> rowStyle.containerColor.compositeOver(cs.surface)
                        else -> rowStyle.containerColor
                    }
                    val selBg = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) cs.primaryContainer else rowBg
                    val selRatio = ColorContrast.contrastRatio(tabColors.selectedContentColor, selBg)
                    val unselRatio = ColorContrast.contrastRatio(tabColors.unselectedContentColor, rowBg)
                    if (selRatio < expectedFloor - epsilon) {
                        failures += "$tag selected ratio=${"%.2f".format(selRatio)}:1 < $expectedFloor:1"
                    }
                    if (unselRatio < expectedFloor - epsilon) {
                        failures += "$tag custom unselected ratio=${"%.2f".format(unselRatio)}:1 < $expectedFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedTabColors contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun calibrateFrostedControlLookHonorsLookTextAndChromeFloorsAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val pack = LayoutPacks.LIQUID_GLASS
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val frostedSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = cs.surfaceContainerHigh,
                    isLight = extra.isLight,
                    colorScheme = cs,
                    frostedRimBorderColor = cs.outlineVariant,
                    rawContentColor = look.cardContentColor,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    minTextContrast = look.textFloor,
                    minChromeContrast = look.chromeFloor,
                )
                val calibrated = calibrateFrostedControlLook(
                    look = look,
                    frostedSpec = frostedSpec,
                    colorScheme = cs,
                )
                val tag = "${palette.key}(hc=$highContrast)"
                val thumbRatio = ColorContrast.contrastRatio(calibrated.controlThumbOn, calibrated.controlTrackOn)
                if (thumbRatio < look.textFloor - epsilon) {
                    failures += "$tag controlThumbOn ratio=${"%.2f".format(thumbRatio)}:1 < ${look.textFloor}:1"
                }
                for ((idx, bg) in frostedSpec.compositeEnvelope.withIndex()) {
                    val borderRatio = ColorContrast.contrastRatio(calibrated.controlBorder, bg)
                    if (borderRatio < look.chromeFloor - epsilon) {
                        failures += "$tag controlBorder vs envelope[$idx] ratio=${"%.2f".format(borderRatio)}:1 < ${look.chromeFloor}:1"
                    }
                }
            }
        }

        assertTrue(
            "calibrateFrostedControlLook contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun terminalCrtResolvesPrimaryChipAndUnfocusedInputBordersAcrossAllPalettes() {
        val terminalCrtPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        for (pack in terminalCrtPacks) {
            for (highContrast in listOf(false, true)) {
                val expectedChromeFloor = if (highContrast) {
                    LookResolver.HIGH_CONTRAST_CHROME_FLOOR
                } else {
                    ColorContrast.WCAG_AA_CHROME
                }
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
                    val expectedChipBorder = ColorContrast.ensureMinContrast(
                        cs.primary,
                        look.chipInactiveContainer,
                        expectedChromeFloor,
                    )
                    val expectedInputUnfocusedBorder = ColorContrast.ensureMinContrast(
                        cs.primary,
                        look.inputContainer,
                        expectedChromeFloor,
                    )
                    val tag = "${pack.key}/${palette.key}/hc=$highContrast"
                    assertEquals(
                        "$tag chipBorderColor must resolve from colorScheme.primary",
                        expectedChipBorder,
                        look.chipBorderColor,
                    )
                    assertEquals(
                        "$tag inputUnfocusedBorder must resolve from colorScheme.primary",
                        expectedInputUnfocusedBorder,
                        look.inputUnfocusedBorder,
                    )
                    assertTrue(
                        "$tag chipBorderColor contrast must meet $expectedChromeFloor",
                        ColorContrast.contrastRatio(look.chipBorderColor, look.chipInactiveContainer) >= expectedChromeFloor - 0.01,
                    )
                    assertTrue(
                        "$tag inputUnfocusedBorder contrast must meet $expectedChromeFloor",
                        ColorContrast.contrastRatio(look.inputUnfocusedBorder, look.inputContainer) >= expectedChromeFloor - 0.01,
                    )
                }
            }
        }

        // Non-terminal CardStyle.BOX layout (Brutalist) stays on outlineVariant rather than primary.
        val palette = Palettes.ALL.first()
        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
        assertEquals(ChromeProfile.BRUTALIST, brutalistLook.chromeProfile)
        assertEquals(
            ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.chipInactiveContainer,
                ColorContrast.WCAG_AA_CHROME,
            ),
            brutalistLook.chipBorderColor,
        )
        assertEquals(
            ColorContrast.ensureMinContrast(
                brutalistCs.outlineVariant,
                brutalistLook.inputContainer,
                ColorContrast.WCAG_AA_CHROME,
            ),
            brutalistLook.inputUnfocusedBorder,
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
    fun radarCardBorderStyleDelegatesUnselectedToCardBorderAndDifferentiatesHighContrastSelection() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            if (pack.look.card == CardStyle.QUIET || pack.look.card == CardStyle.FLAT) continue
            val cs = buildLinkpointColorScheme(palette, pack)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            val unselected = resolveRadarCardBorderStyle(look, cs, isSelected = false)
            assertEquals(
                "${pack.key}: unselected radar card must delegate border to look.cardBorder",
                look.cardBorder,
                unselected.border,
            )
            assertNull(unselected.borderColor)
            assertNull(unselected.accentBarColor)

            val selected = resolveRadarCardBorderStyle(look, cs, isSelected = true)
            assertNotNull("${pack.key}: selected radar card must produce a border", selected.border)
            assertEquals(
                "${pack.key}: selected radar card width must match look.emphasisBorderWidth()",
                look.emphasisBorderWidth(),
                selected.border!!.width,
            )

            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcLp = buildLinkpointExtraColors(palette, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcLp, highContrast = true)

            val hcUnselected = resolveRadarCardBorderStyle(hcLook, hcCs, isSelected = false)
            val hcSelected = resolveRadarCardBorderStyle(hcLook, hcCs, isSelected = true)
            assertEquals(
                "${pack.key}: High Contrast unselected radar card must delegate to look.cardBorder",
                hcLook.cardBorder,
                hcUnselected.border,
            )
            val hcSelectedBorder = requireNotNull(hcSelected.border) {
                "${pack.key}: High Contrast selected radar card must produce a border"
            }
            assertEquals(
                "${pack.key}: High Contrast selected radar card width must step above controlBorderWidth",
                hcLook.controlBorderWidth + 1.dp,
                hcSelectedBorder.width,
            )
            hcUnselected.border?.let { unselectedBorder ->
                assertTrue(
                    "${pack.key}: High Contrast selected width (${hcSelectedBorder.width}) must exceed unselected width (${unselectedBorder.width})",
                    hcSelectedBorder.width > unselectedBorder.width,
                )
            }
            val selectedBrush = requireNotNull(hcSelectedBorder.brush as? androidx.compose.ui.graphics.SolidColor) {
                "${pack.key}: High Contrast selected border brush must be SolidColor"
            }
            assertMinContrast(
                "${pack.key} High Contrast selected radar border vs cardContrastSurface",
                selectedBrush.value,
                hcLook.cardContrastSurface,
                LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
        }
    }

    @Test
    fun resolveThemedChipAccentLookEnforcesLookTextFloorInStandardAndHighContrast() {
        val failures = mutableListOf<String>()
        val sampledPacks = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        for (palette in Palettes.ALL) {
            for (pack in sampledPacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else ColorContrast.WCAG_AA_TEXT
                    assertEquals(expectedFloor, look.textFloor, 0.001)

                    for ((accentName, accent) in listOf("secondary" to cs.secondary, "tertiary" to cs.tertiary)) {
                        val accentLook = resolveThemedChipAccentLook(
                            look = look,
                            colorScheme = cs,
                            accent = accent,
                        )
                        val opaqueAccent = accent.copy(alpha = 1f)
                        val maxPossible = maxOf(
                            ColorContrast.contrastRatio(Color.White, opaqueAccent),
                            ColorContrast.contrastRatio(Color.Black, opaqueAccent),
                        )
                        val actual = ColorContrast.contrastRatio(accentLook.chipActiveContent, opaqueAccent)
                        val targetFloor = minOf(look.textFloor, maxPossible - 0.01)
                        if (actual + 0.01 < targetFloor) {
                            failures += "${palette.key}/${pack.key}/hc=$highContrast/$accentName: " +
                                "ratio=${"%.2f".format(actual)} < target=${"%.2f".format(targetFloor)} " +
                                "(textFloor=${look.textFloor}, maxPossible=${"%.2f".format(maxPossible)})"
                        }
                    }
                }
            }
        }
        assertTrue(
            "resolveThemedChipAccentLook textFloor violations (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )

        // Direct regression check: mid-dark accent where a 5.0:1 preferred foreground passes 4.5:1
        // in standard mode but must be re-calibrated to >= 7.0:1 in High Contrast mode.
        val palette = Palettes.ALL.first { !it.light }
        val pack = LayoutPacks.TERMINAL
        val accent = Color(0xFF002B36)
        val mediumInk = Color(0xFF7D9BA3)
        val mediumRatio = ColorContrast.contrastRatio(mediumInk, accent)
        assertTrue(
            "Expected fixture ink to pass 4.5:1 and fail 7.0:1, got $mediumRatio",
            mediumRatio >= ColorContrast.WCAG_AA_TEXT && mediumRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )

        val stdCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, pack, stdCs, highContrast = false)
        val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, palette.effects, highContrast = false)
            .copy(chipActiveContent = mediumInk)
        val stdAccentLook = resolveThemedChipAccentLook(stdLook, stdCs, accent)
        assertEquals(
            "Standard mode (4.5:1 floor) should keep preferred foreground meeting 4.5:1",
            mediumInk,
            stdAccentLook.chipActiveContent,
        )

        val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, palette.effects, highContrast = true)
            .copy(chipActiveContent = mediumInk)
        val hcAccentLook = resolveThemedChipAccentLook(hcLook, hcCs, accent)
        val hcRatio = ColorContrast.contrastRatio(hcAccentLook.chipActiveContent, accent)
        assertTrue(
            "High Contrast mode (7.0:1 floor) must calibrate foreground to >= 7.0:1, got $hcRatio",
            hcRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )
    }

    private fun extractFunctionBody(source: String, signaturePrefix: String): String {
        val sigStart = source.indexOf(signaturePrefix)
        assertTrue("Could not find $signaturePrefix in source", sigStart >= 0)
        val openBrace = source.indexOf('{', sigStart)
        assertTrue("Could not find opening brace for $signaturePrefix", openBrace >= 0)
        var depth = 0
        var i = openBrace
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openBrace, i + 1)
                }
            }
            i++
        }
        error("Unbalanced braces for $signaturePrefix")
    }
}

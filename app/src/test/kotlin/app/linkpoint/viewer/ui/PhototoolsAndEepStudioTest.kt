package app.linkpoint.viewer.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guards verifying that [WorldScreen] wires all Phototools snapshot/upload/EEP
 * callbacks and mounts [EepEditorDialog], and that [EepEditorDialog] follows the Ktheme
 * [ThemedToolPanel] + [ThemedHudChip] + [ThemedLabeledSlider] contract without raw Material
 * TabRow or Slider widgets.
 */
class PhototoolsAndEepStudioTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        val files = when (file.name) {
            "WorldScreen.kt" -> listOf(
                file,
                File(file.parentFile, "WorldScreenStateHost.kt"),
                File(file.parentFile, "WorldOverlaySheetHost.kt"),
                File(file.parentFile, "WorldHudTopOverlay.kt"),
                File(file.parentFile, "WorldScriptDebugAndGyro.kt"),
                File(file.parentFile, "WorldTheaterAndSnapshotOverlays.kt"),
                File(file.parentFile, "WorldScreenActiveContent.kt"),
                File(file.parentFile, "WorldRendererPickEffects.kt"),
            )

            "GlesWorldRenderer.kt" -> listOf(
                file,
                File(file.parentFile, "GlesAvatarSyncCoordinator.kt"),
                File(file.parentFile, "GlesSceneDiagnostics.kt"),
                File(file.parentFile, "GlesPresentationPacingPolicy.kt"),
                File(file.parentFile, "GlesSpotProjector.kt"),
                File(file.parentFile, "GlesWorldRendererLifecycle.kt"),
                File(file.parentFile, "GlesWorldRendererSceneSync.kt"),
                File(file.parentFile, "GlesWorldRendererGeometry.kt"),
                File(file.parentFile, "GlesWorldRendererFramePass.kt"),
                File(file.parentFile, "GlesWorldRendererDrawItems.kt"),
                File(file.parentFile, "GlesWorldRendererDrawBuckets.kt"),
                File(file.parentFile, "GlesRendererColorAndLightingHelpers.kt"),
                File(file.parentFile, "GlesRendererSkinningAndScalingHelpers.kt"),
            )

            else -> listOf(file)
        }
        return files.joinToString("\n") { it.readText() }
    }

    @Test
    fun worldScreenWiresAllPhototoolsCallbacksAndMountsEepEditorDialog() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        val drawerStart = world.indexOf("\n    PhototoolsDrawer(")
        assertTrue("WorldScreen must render PhototoolsDrawer", drawerStart >= 0)
        val drawerBlock = world.substring(drawerStart, (drawerStart + 1_200).coerceAtMost(world.length))

        for (requiredArg in listOf(
            "selectedFormat =",
            "selectedResolution =",
            "onSelectFormat =",
            "onSelectResolution =",
            "onUploadSnapshotToSl =",
            "onOpenEepEditor =",
        )) {
            assertTrue(
                "PhototoolsDrawer call in WorldScreen must pass '$requiredArg'",
                drawerBlock.contains(requiredArg),
            )
        }

        for ((message, snippet) in listOf(
            "WorldScreen must render WorldPhototoolsDrawer for ActiveWorldTool.PHOTOTOOLS" to
                "ActiveWorldTool.PHOTOTOOLS -> WorldPhototoolsDrawer(",
            "WorldScreen must save 2D snapshots with SnapshotCapture.save2dSnapshot" to
                "SnapshotCapture.save2dSnapshot(",
            "WorldScreen must still update cached viewport snapshot for bug reports" to
                "updateCachedViewportSnapshot",
            "WorldScreen must capture a frozen surface frame with SnapshotCapture.captureSurfaceBitmap for SL upload preview" to
                "SnapshotCapture.captureSurfaceBitmap(",
            "WorldScreen must route SL snapshot uploads through SnapshotPreviewSheet" to
                "SnapshotPreviewSheet(",
            "WorldScreen must mount EepEditorDialog via ActiveWorldTool.EEP_EDITOR" to
                "ActiveWorldTool.EEP_EDITOR -> EepEditorDialog(",
            "WorldScreen must dismiss active tools (including EEP editor) when zenMode activates" to
                "activeTool = ActiveWorldTool.NONE",
        )) {
            assertTrue(message, world.contains(snippet))
        }
    }

    @Test
    fun eepEditorDialogUsesThemedToolPanelRoleTabsAndLabeledSliders() {
        val eep = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/EepEditorDialog.kt")

        assertTrue("EepEditorDialog must wrap content in ThemedToolPanel", eep.contains("ThemedToolPanel("))
        assertTrue("EepEditorDialog must render tabs with ThemedHudChip", eep.contains("ThemedHudChip("))
        assertTrue("EepEditorDialog tabs must declare Role.Tab", eep.contains("role = Role.Tab"))
        assertTrue("EepEditorDialog sliders must use ThemedLabeledSlider", eep.contains("ThemedLabeledSlider("))

        assertFalse("EepEditorDialog must not use raw Material TabRow", Regex("""(?<![A-Za-z0-9_])TabRow\s*\(""").containsMatchIn(eep))
        assertFalse("EepEditorDialog must not use raw Material Slider", Regex("""(?<![A-Za-z0-9_])Slider\s*\(""").containsMatchIn(eep))

        // Preserve existing test tags used by UI verification and accessibility checks.
        for (tag in listOf(
            "eep_editor_dialog",
            "eep_tab_\${tab.name.lowercase()}",
            "eep_tab_body",
            "eep_pinned_footer",
            "eep_sun_az",
            "eep_revert_local",
            "eep_apply_parcel",
            "eep_apply_region",
            "eep_load_inventory_button",
            "eep_open_save_dialog_button",
            "eep_save_inventory_button",
            "eep_asset_name_input",
        )) {
            assertTrue("EepEditorDialog must preserve testTag '$tag'", eep.contains(tag))
        }

        // Pin mode tabs and commit/inventory chrome outside the weighted scrollable slider body.
        for ((message, snippet) in listOf(
            "EepEditorDialog must pass scrollableBody = false to ThemedToolPanel" to "scrollableBody = false",
            "EepEditorDialog must apply weight(1f, fill = false) to the inner tab body" to ".weight(1f, fill = false)",
            "EepEditorDialog must apply verticalScroll to the inner tab body" to ".verticalScroll(",
            "EepEditorDialog must reset inner scroll position when activeTab changes" to "LaunchedEffect(activeTab)",
        )) {
            assertTrue(message, eep.contains(snippet))
        }

        // Inventory load and save controls must not be gated behind EepTab.DAY_CYCLE.
        val dayCycleBranch = eep
            .substringAfter("EepTab.DAY_CYCLE ->")
            .substringBefore("ThemedHorizontalDivider()")
        for (tag in listOf("eep_load_inventory_button", "eep_save_inventory_button", "eep_asset_name_input")) {
            assertFalse(
                "EepEditorDialog must not gate '$tag' behind EepTab.DAY_CYCLE",
                dayCycleBranch.contains(tag),
            )
        }
    }

    @Test
    fun phototoolsAndWorldScreenWireHandheldGyroViewfinderControlsAndLifecycle() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")
        val drawer = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsDrawer.kt") + "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsCameraTab.kt")

        assertTrue(
            "WorldScreen must instantiate HandheldGyroViewfinderController",
            Regex("""HandheldGyroViewfinderController\(\s*context\s*=\s*ctx,""").containsMatchIn(world),
        )
        assertTrue(
            "WorldScreen must expose Gyro Viewfinder snapshot HUD bar controls",
            world.contains("world_gyro_viewfinder_toggle") &&
                world.contains("world_gyro_recenter_chip") &&
                world.contains("world_gyro_lock_chip") &&
                world.contains("world_gyro_shutter_chip"),
        )
        assertTrue(
            "WorldScreen must pause gyro sensor when Phototools closes or activity pauses",
            // Camera passthrough (a5890af3) also wants gyro tracking, so tracking is
            // gated on wantsGyro rather than phototoolsOpen alone; it must still be
            // ANDed with isWorldResumed and fall through to syncTracking(false).
            world.contains(
                "val phototoolsOpen = activeTool == ActiveWorldTool.PHOTOTOOLS\n" +
                    "        val wantsGyro = (phototoolsOpen && gyroViewfinderState.enabled) || cameraPassthroughActive\n" +
                    "        val canTrack = isWorldResumed && wantsGyro",
            ) && world.contains("gyroViewfinder.syncTracking(false)"),
        )

        for (tag in listOf(
            "phototools_gyro_toggle",
            "phototools_gyro_unavailable",
            "phototools_gyro_recenter",
            "phototools_gyro_lock",
            "phototools_gyro_sensitivity",
            "phototools_gyro_dutch_roll",
        )) {
            assertTrue("PhototoolsDrawer must expose testTag '$tag'", drawer.contains(tag))
        }
    }

    @Test
    fun phototoolsDrawerExposesColorGradingSlidersAndSavedLookPresets() {
        val drawer = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsDrawer.kt") + "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsLookTab.kt")

        assertTrue("PhototoolsDrawer must use ThemedLabeledSlider", drawer.contains("ThemedLabeledSlider("))
        assertTrue("PhototoolsDrawer must use ThemedTextField for saved look names", drawer.contains("ThemedTextField("))
        assertTrue(
            "PhototoolsDrawer saved look input must wire worldTextInputFocus(host.worldInput)",
            drawer.contains(".worldTextInputFocus(host.worldInput)"),
        )
        assertTrue("PhototoolsDrawer must collect host.savedLookPresets", drawer.contains("host.savedLookPresets.collectAsStateWithLifecycle()"))
        assertTrue("PhototoolsDrawer must call host.auroraWeather.saveCurrentLookPreset", drawer.contains("host.auroraWeather.saveCurrentLookPreset("))
        assertTrue("PhototoolsDrawer must call host.auroraWeather.applySavedLookPreset", drawer.contains("host.auroraWeather.applySavedLookPreset("))
        assertTrue("PhototoolsDrawer must call host.auroraWeather.deleteSavedLookPreset", drawer.contains("host.auroraWeather.deleteSavedLookPreset("))

        for (tag in listOf(
            "phototools_temperature",
            "phototools_tint",
            "phototools_shadows",
            "phototools_midtones",
            "phototools_highlights",
            "phototools_look_name_input",
            "phototools_save_look_button",
            "phototools_saved_look_\${preset.id}",
            "phototools_delete_look_\${preset.id}",
        )) {
            assertTrue("PhototoolsDrawer must declare testTag '$tag'", drawer.contains(tag))
        }
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Behavioral and source-contract tests for splitting [ActiveWorldTool] panels into:
 * - Non-modal bottom-docked live-viewport host (no scrim, live 3D orbiting, interactive 3-detent drag handle)
 * - Flat single-layer [ModalBottomSheet] host (`ThemedToolPanel(embeddedInSheet = true)`)
 * - Responsive drawers without fixed `420.dp..460.dp` caps (`scrollableBody = true` for outer-scrolling
 *   drawers, and an inner scrollable `phototools_tab_body` in `PhototoolsDrawer` to pin its header tabs
 *   and capture bar)
 * - Consistent `ThemedToolPanel` chrome, viewport-proportional height caps, chevron icons, and
 *   `imePadding()` + `navigationBarsPadding()` across all tool/media/places/camera/action sheets
 */
class WorldToolHostSplitTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        val files = when (file.name) {
            "WorldScreen.kt" -> listOf(
                file,
                File(file.parentFile, "WorldScreenStateHost.kt"),
                File(file.parentFile, "WorldEngineLifecycleEffects.kt"),
                File(file.parentFile, "WorldViewportAndOverlayHost.kt"),
                File(file.parentFile, "WorldDockedOverlayBand.kt"),
                File(file.parentFile, "WorldOverlaySheetHost.kt"),
                File(file.parentFile, "WorldWornHudSheets.kt"),
                File(file.parentFile, "WorldHudTopOverlay.kt"),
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
    fun activeWorldToolPresentationModeClassifiesAllToolsDeterministically() {
        val dockedTools = setOf(
            ActiveWorldTool.QUICK_PREFS,
            ActiveWorldTool.AO,
            ActiveWorldTool.BODY_SHAPE,
            ActiveWorldTool.OUTFITS,
            ActiveWorldTool.PHOTOTOOLS,
            ActiveWorldTool.EEP_EDITOR,
            ActiveWorldTool.POSER,
            ActiveWorldTool.PLACES,
            ActiveWorldTool.ANIMATION_EXPLORER,
            ActiveWorldTool.BUILD_STUDIO,
            ActiveWorldTool.TERRAIN_SCULPT,
            ActiveWorldTool.SCRIPT_DEBUG,
        )
        val modalTools = setOf(
            ActiveWorldTool.TOOLS_MENU,
            ActiveWorldTool.VOICE_MIXER,
            ActiveWorldTool.RLVA_AUDIT,
            ActiveWorldTool.LOVENSE_CONTROL,
            ActiveWorldTool.AVATAR_HEALTH,
            ActiveWorldTool.COMBAT_STATUS,
            ActiveWorldTool.PARCEL_BUDGET,
            ActiveWorldTool.GRIEF_GUARD_TRAY,
            ActiveWorldTool.GESTURES,
            ActiveWorldTool.TARGET_PICKER,
            ActiveWorldTool.COMMAND_PALETTE,
            ActiveWorldTool.LSL_BRIDGE,
            ActiveWorldTool.PARCEL_BUDGET,
        )

        assertEquals(ActiveWorldTool.entries.toSet(), dockedTools + modalTools + ActiveWorldTool.NONE)
        assertTrue(dockedTools.intersect(modalTools).isEmpty())
        assertEquals(WorldToolPresentationMode.NONE, ActiveWorldTool.NONE.presentationMode)
        for (tool in dockedTools) {
            assertEquals(
                "$tool must route to DOCKED_VIEWPORT for live 3D viewport orbiting",
                WorldToolPresentationMode.DOCKED_VIEWPORT,
                tool.presentationMode,
            )
        }
        for (tool in modalTools) {
            assertEquals(
                "$tool must route to MODAL_SHEET",
                WorldToolPresentationMode.MODAL_SHEET,
                tool.presentationMode,
            )
        }
        assertEquals(
            "All ActiveWorldTool entries must be accounted for",
            ActiveWorldTool.entries.size,
            1 + dockedTools.size + modalTools.size,
        )
    }

    @Test
    fun dockedViewportDetentMathComputesHeightsSnapsAndPeekTogglesAccurately() {
        val viewport = 800.dp

        val peekH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, viewport)
        val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewport)
        val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewport)

        assertEquals(112.dp, peekH)
        assertEquals(288.dp, compactH) // 36% of 800dp
        assertEquals(448.dp, expandedH) // 56% of 800dp

        // Stationary release snaps to nearest detent
        assertEquals(
            DockedViewportDetent.PEEK,
            DockedViewportDetentMath.resolveSnapDetent(150.dp, velocityPxPerSec = 0f, viewportHeight = viewport),
        )
        assertEquals(
            DockedViewportDetent.COMPACT,
            DockedViewportDetentMath.resolveSnapDetent(300.dp, velocityPxPerSec = 0f, viewportHeight = viewport),
        )
        assertEquals(
            DockedViewportDetent.EXPANDED,
            DockedViewportDetentMath.resolveSnapDetent(410.dp, velocityPxPerSec = 0f, viewportHeight = viewport),
        )

        // Upward fling from peek snaps to compact; upward fling from compact snaps to expanded
        assertEquals(
            DockedViewportDetent.COMPACT,
            DockedViewportDetentMath.resolveSnapDetent(140.dp, velocityPxPerSec = -900f, viewportHeight = viewport),
        )
        assertEquals(
            DockedViewportDetent.EXPANDED,
            DockedViewportDetentMath.resolveSnapDetent(290.dp, velocityPxPerSec = -900f, viewportHeight = viewport),
        )

        // Downward fling from expanded snaps to compact; downward fling from compact snaps to peek
        assertEquals(
            DockedViewportDetent.COMPACT,
            DockedViewportDetentMath.resolveSnapDetent(420.dp, velocityPxPerSec = 900f, viewportHeight = viewport),
        )
        assertEquals(
            DockedViewportDetent.PEEK,
            DockedViewportDetentMath.resolveSnapDetent(280.dp, velocityPxPerSec = 900f, viewportHeight = viewport),
        )

        // Single-tap cycle order and peek toggle restoration
        assertEquals(DockedViewportDetent.COMPACT, DockedViewportDetentMath.nextCycleDetent(DockedViewportDetent.EXPANDED))
        assertEquals(DockedViewportDetent.PEEK, DockedViewportDetentMath.nextCycleDetent(DockedViewportDetent.COMPACT))
        assertEquals(DockedViewportDetent.EXPANDED, DockedViewportDetentMath.nextCycleDetent(DockedViewportDetent.PEEK))

        assertEquals(
            DockedViewportDetent.PEEK,
            DockedViewportDetentMath.togglePeek(DockedViewportDetent.COMPACT, DockedViewportDetent.COMPACT),
        )
        assertEquals(
            DockedViewportDetent.COMPACT,
            DockedViewportDetentMath.togglePeek(DockedViewportDetent.PEEK, DockedViewportDetent.COMPACT),
        )
        assertEquals(
            DockedViewportDetent.EXPANDED,
            DockedViewportDetentMath.togglePeek(DockedViewportDetent.PEEK, DockedViewportDetent.PEEK),
        )
    }

    @Test
    fun worldActionSheetMaxHeightIsViewportProportionalWithSafeFloorAndFallback() {
        assertEquals(448.dp, computeWorldActionSheetMaxHeight(800.dp))
        assertEquals(240.dp, computeWorldActionSheetMaxHeight(300.dp))
        assertEquals(420.dp, computeWorldActionSheetMaxHeight(0.dp))
    }

    @Test
    fun themedToolPanelSupportsEmbeddedInSheetWithoutDuplicatingSurfaceChrome() {
        val chromeSrc = loadPackage("app", "app.linkpoint.viewer.ui.components")
        val panelBody = chromeSrc
            .substringAfter("fun ThemedToolPanel(")
            .substringBefore("internal fun hudChipColors(")

        assertTrue(
            "ThemedToolPanel must expose embeddedInSheet: Boolean = false",
            panelBody.contains("embeddedInSheet: Boolean = false"),
        )
        assertTrue(
            "ThemedToolPanel must omit outerPadding when embeddedInSheet is true",
            panelBody.contains("if (!embeddedInSheet && style.outerPadding > 0.dp)"),
        )
        assertTrue(
            "ThemedToolPanel must bypass outer Surface when embeddedInSheet is true",
            panelBody.contains("if (embeddedInSheet) {"),
        )
    }

    @Test
    fun worldScreenSplitsDockedAndModalToolHostsWithInteractiveDragHandleAndImePadding() {
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "WorldScreen must mount non-modal docked tool host",
            worldSrc.contains("testTag(\"world_docked_tool_host\")"),
        )
        val dockedBlock = worldSrc
            .substringAfter("if (dockedViewportHostActive) {")
            .substringBefore("sharedMediaTarget?.let")
        // ThemedDockedSheetSurface applies safeBottomBarOrImePadding() internally when
        // applyNavigationBarsPadding and applyImePadding are both true (ThemedBottomSheet.kt);
        // a raw .navigationBarsPadding() or outer .imePadding() here would double-apply and
        // violate the UiSemanticTokenGuardrailTest safe-area ratchet (empty allowlist).
        assertTrue(
            "Docked host must apply navigation-bar padding via ThemedDockedSheetSurface",
            dockedBlock.contains("applyNavigationBarsPadding = true"),
        )
        assertTrue(
            "Docked host must apply unified IME padding via ThemedDockedSheetSurface",
            dockedBlock.contains("applyImePadding = true"),
        )
        assertFalse("Docked host must not wrap in ModalBottomSheet", dockedBlock.contains("ModalBottomSheet("))
        assertTrue("Docked host must expose interactive drag handle", dockedBlock.contains("testTag(\"world_docked_drag_handle\")"))
        assertTrue("Docked drag handle must support vertical dragging", dockedBlock.contains("Orientation.Vertical"))
        assertTrue("Docked drag handle must enforce 48dp minHeight", dockedBlock.contains("defaultMinSize(minHeight = 48.dp)"))
        assertTrue(
            "Docked host must wrap Camera Controls in ThemedToolPanel",
            dockedBlock.contains("camControlsExpanded ->") &&
                dockedBlock.contains("ThemedToolPanel(") &&
                dockedBlock.contains("testTag(\"world_cam_bottom_sheet\")") &&
                dockedBlock.contains("testTag(\"world_camera_controls_panel\")"),
        )
        for (tool in listOf("QUICK_PREFS", "AO", "PHOTOTOOLS", "EEP_EDITOR", "POSER", "PLACES", "BODY_SHAPE", "OUTFITS", "BUILD_STUDIO")) {
            assertTrue("Docked host must route ActiveWorldTool.$tool", dockedBlock.contains("ActiveWorldTool.$tool"))
        }

        val modalBlock = loadPackage("app", "app.linkpoint.viewer.ui")
            .substringAfter("fun WorldScreenState.WorldModalToolSheetHost(", missingDelimiterValue = "")
            .substringBefore("internal fun shouldShowLiveCaptionsOverlay(", missingDelimiterValue = "")
        assertFalse(
            "Modal tool host must not redundantly re-apply navigationBarsPadding()",
            modalBlock.contains(".navigationBarsPadding()"),
        )
        assertFalse(
            "Modal tool host must not redundantly re-apply imePadding()",
            modalBlock.contains(".imePadding()"),
        )
        val requiredModalSnippets = listOf(
            "world_tools_close_button",
            "headerFocusRequester = activeDrawerFocusRequester",
            "if (!showSnapshotPreview && activeTool == ActiveWorldTool.COMMAND_PALETTE)",
            "WorldCommandPaletteSheet(",
            "if (!showSnapshotPreview && activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET)",
        )
        for (snippet in requiredModalSnippets) {
            assertTrue("Modal sheet host must contain $snippet", modalBlock.contains(snippet))
        }
        for (tool in listOf("TOOLS_MENU", "VOICE_MIXER", "RLVA_AUDIT", "LOVENSE_CONTROL", "AVATAR_HEALTH", "GRIEF_GUARD_TRAY", "GESTURES", "TARGET_PICKER", "COMMAND_PALETTE", "LSL_BRIDGE")) {
            assertTrue("Modal host must route ActiveWorldTool.$tool", modalBlock.contains("ActiveWorldTool.$tool"))
        }
        for (dockedTool in listOf("QUICK_PREFS", "AO")) {
            assertFalse(
                "Modal host must not route docked ActiveWorldTool.$dockedTool",
                modalBlock.contains("ActiveWorldTool.$dockedTool ->"),
            )
        }

        val chatBarGuard = worldSrc
            .substringAfter("// Persistent 3D local chat bar")
            .substringBefore("WorldChatBar(")
        assertTrue(
            "WorldChatBar must hide while docked Camera Controls is open",
            chatBarGuard.contains("!camControlsExpanded"),
        )
    }

    @Test
    fun bodyShapeSharedMediaPlacesActionSheetEepAndSystemDialogMeetChromeContracts() {
        val bodyShapeSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val sheetFn = bodyShapeSrc.substringAfter("fun BodyShapeStudioSheet(")
        assertTrue("BodyShapeStudioSheet must accept embeddedInSheet", sheetFn.contains("embeddedInSheet: Boolean = false"))
        assertTrue("BodyShapeStudioSheet must delegate to ThemedToolPanel", sheetFn.contains("ThemedToolPanel("))
        assertTrue("BodyShapeStudioSheet must preserve shape_sheet_toggle", sheetFn.contains("testTag = \"shape_sheet_toggle\""))
        assertTrue("BodyShapeStudioSheet must preserve shape_sheet_close", sheetFn.contains("closeTestTag = \"shape_sheet_close\""))
        assertFalse("BodyShapeStudioSheet must not duplicate outer Surface", sheetFn.contains("Surface("))

        val sharedMediaSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val mediaModal = sharedMediaSrc.substringAfter("ThemedBottomSheet(").substringBefore("// Multi-face selector")
        assertFalse(
            "SharedMediaSheet must not redundantly re-apply navigationBarsPadding()",
            mediaModal.contains(".navigationBarsPadding()"),
        )
        assertFalse(
            "SharedMediaSheet must not redundantly re-apply imePadding()",
            mediaModal.contains(".imePadding()"),
        )
        assertTrue("SharedMediaSheet must delegate title to ThemedBottomSheet", mediaModal.contains("title = displayName"))
        assertTrue("SharedMediaSheet must pass scrollableBody = true", mediaModal.contains("scrollableBody = true"))
        assertTrue("SharedMediaSheet must preserve shared_media_close tag", mediaModal.contains("closeTestTag = \"shared_media_close\""))

        val placesSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val placesSurface = placesSrc.substringAfter("Surface(").substringBefore("testTag(\"places_drawer\")")
        assertTrue("PlacesDrawer Surface must apply imePadding()", placesSurface.contains(".imePadding()"))
        assertTrue("PlacesDrawer must render header through ThemedToolPanel", placesSrc.contains("ThemedToolPanel("))
        assertTrue("PlacesDrawer must preserve places_drawer_close tag", placesSrc.contains("closeTestTag = \"places_drawer_close\""))

        val actionSheetSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("WorldActionSheet must compute viewport-proportional height via LocalWindowInfo", actionSheetSrc.contains("LocalWindowInfo.current"))
        assertTrue("WorldActionSheet must apply heightIn(max = maxSheetHeight)", actionSheetSrc.contains(".heightIn(max = maxSheetHeight)"))

        val eepSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("EepEditorDialog must delegate collapse chevron to ThemedToolPanelCollapseButton", eepSrc.contains("ThemedToolPanelCollapseButton("))
        assertFalse("EepEditorDialog must not use Visibility or VisibilityOff peek icons", eepSrc.contains("Icons.Filled.Visibility"))

        val systemDialogSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val containerFn = systemDialogSrc
            .substringAfter("private fun SystemDialogSheetContainer(")
            .substringBefore("private fun RegionRestartSheetContent(")
        assertTrue(
            "SystemDialogSheetContainer must apply unified IME padding via ThemedDockedSheetSurface",
            containerFn.contains("applyImePadding = true"),
        )
        assertTrue("SystemDialogSheetContainer must compute viewport-relative height via LocalWindowInfo", containerFn.contains("LocalWindowInfo.current"))
        assertFalse("SystemDialogSheetContainer must not hardcode heightIn(max = 420.dp)", containerFn.contains("heightIn(max = 420.dp)"))
    }

    @Test
    fun allSixFormerlyCappedDrawersEnableScrollableBodyAndRemoveFixedHeightCaps() {
        val outerScrollDrawers = listOf(
            "app/linkpoint/viewer/ui/QuickPrefsDrawer.kt" to "440.dp",
            "app/linkpoint/viewer/ui/WorldAoDrawer.kt" to "430.dp",
            "app/linkpoint/viewer/ui/PoserDrawer.kt" to "460.dp",
        )
        val phototoolsPath = "app/linkpoint/viewer/ui/PhototoolsDrawer.kt"
        val buildStudioPath = "app/linkpoint/viewer/ui/BuildStudioSheet.kt"
        val eepEditorPath = "app/linkpoint/viewer/ui/EepEditorDialog.kt"
        val innerScrollPaths = setOf(phototoolsPath, buildStudioPath, eepEditorPath)
        val allDrawers = outerScrollDrawers +
            (phototoolsPath to "440.dp") +
            (buildStudioPath to "420.dp") +
            (eepEditorPath to "420.dp")

        for ((path, oldCap) in allDrawers) {
            val src = readAppSource(path)
            val requiredTokens = when (path) {
                phototoolsPath -> listOf(
                    "embeddedInSheet: Boolean = false",
                    "scrollableBody = false",
                    ".weight(1f, fill = false)",
                    ".verticalScroll(tabScrollState)",
                    "testTag(\"phototools_tab_body\")",
                    "testTag(\"phototools_pinned_capture_bar\")",
                )

                buildStudioPath -> listOf(
                    "embeddedInSheet: Boolean = false",
                    "scrollableBody = false",
                    ".weight(1f, fill = false)",
                    ".verticalScroll(tabScrollState)",
                    "testTag(\"build_studio_tab_body\")",
                    "testTag(\"build_studio_tab_row\")",
                )

                eepEditorPath -> listOf(
                    "embeddedInSheet: Boolean = false",
                    "scrollableBody = false",
                    ".weight(1f, fill = false)",
                    ".verticalScroll(tabScrollState)",
                    "testTag(\"eep_tab_body\")",
                    "testTag(\"eep_pinned_footer\")",
                )

                else -> listOf(
                    "embeddedInSheet: Boolean = false",
                    "scrollableBody = true",
                )
            }
            for (token in requiredTokens) {
                assertTrue("$path must contain '$token'", src.contains(token))
            }
            val forbiddenTokens = if (path in innerScrollPaths) {
                listOf("heightIn(max = $oldCap)", "scrollableBody = true")
            } else {
                listOf("heightIn(max = $oldCap)")
            }
            for (token in forbiddenTokens) {
                assertFalse("$path must not contain '$token'", src.contains(token))
            }
            if (path == phototoolsPath) {
                val tabBodyBlock = extractBalancedBraceBlock(src, "testTag(\"phototools_tab_body\")")
                assertFalse(
                    "$phototoolsPath must keep phototools_pinned_capture_bar outside the scrolling phototools_tab_body column",
                    tabBodyBlock.contains("phototools_pinned_capture_bar"),
                )
            }
        }
    }

    @Test
    fun sharedMediaSheetComposesOutsideBottomCenterHudGuardAndStaysZenGated() {
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val dockedBandSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val bottomCenterGuard =
            "if (!zenMode && (isSeated || banner != null || pick != null || dockedViewportHostActive)) {"
        val bottomCenterBlock = extractBalancedBraceBlock(dockedBandSrc, bottomCenterGuard)

        assertFalse(
            "SharedMediaSheet must not compose inside the bottom-center HUD guard",
            bottomCenterBlock.contains("SharedMediaSheet("),
        )
        assertFalse(
            "sharedMediaTarget must not be gated by the bottom-center HUD guard",
            bottomCenterBlock.contains("sharedMediaTarget?.let"),
        )

        val afterBottomCenter = worldSrc
            .substringAfter("WorldDockedOverlayBand(", missingDelimiterValue = "")
            .substringBefore("// Floating 3D Mini-Map HUD")
        assertTrue(
            "Expected WorldDockedOverlayBand( invocation in WorldScreen.kt",
            afterBottomCenter.isNotEmpty(),
        )
        val zenGatedSharedMediaBlock = extractBalancedBraceBlock(afterBottomCenter, "if (!zenMode) {")
        assertTrue(
            "Hoisted SharedMediaSheet must remain gated by !zenMode before WorldMinimapHud",
            zenGatedSharedMediaBlock.contains("sharedMediaTarget?.let") &&
                zenGatedSharedMediaBlock.contains("SharedMediaSheet("),
        )
    }

    @Test
    fun anyOverlayOpenGatesOnlyModalSheetsAndExcludesDockedViewportPanels() {
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val anyOverlayBlock = worldSrc
            .substringAfter("val anyOverlayOpen: Boolean get() =")
            .substringBefore("val viewportHoldsFocus")

        assertTrue(
            "anyOverlayOpen must gate tools strictly on WorldToolPresentationMode.MODAL_SHEET",
            anyOverlayBlock.contains("activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET"),
        )
        assertFalse(
            "anyOverlayOpen must not block hardware input for all activeTool != ActiveWorldTool.NONE",
            anyOverlayBlock.contains("activeTool != ActiveWorldTool.NONE"),
        )
        assertFalse(
            "anyOverlayOpen must exclude non-modal docked camControlsExpanded",
            anyOverlayBlock.contains("camControlsExpanded"),
        )

        val requiredModalTerms = listOf(
            "selectedPick != null",
            "sharedMediaTarget != null",
            "hudMenuOpen",
            "hudEditLayoutMode",
            "chatMiniFeedExpanded",
            "showSnapshotPreview",
            "capturing360",
            "pendingTeleportPrompt != null",
            "pendingChatCommandPrompt != null",
            "groupInspectorState != null",
            "parcelInspectorState != null",
            "activeTeleport != null",
            "activeError != null",
        )
        for (term in requiredModalTerms) {
            assertTrue(
                "anyOverlayOpen must continue gating modal/blocking surface '$term'",
                anyOverlayBlock.contains(term),
            )
        }

        assertTrue(
            "WorldScreen must continue propagating anyOverlayOpen (via " +
                "worldInputOverlaySuppressed, which also covers theater cockpit) " +
                "to host.worldInput.overlayOpen",
            worldSrc.contains(
                "host.worldInput.overlayOpen = if (isActive) worldInputOverlaySuppressed else false",
            ) && worldSrc.contains("anyOverlayOpen = anyOverlayOpen,"),
        )
    }

    private fun extractBalancedBraceBlock(source: String, startToken: String): String {
        val startIdx = source.indexOf(startToken)
        assertTrue("Expected token '$startToken' in source", startIdx >= 0)
        val openBraceIdx = source.indexOf('{', startIdx)
        assertTrue("Expected opening brace after '$startToken'", openBraceIdx >= 0)
        var depth = 0
        for (i in openBraceIdx until source.length) {
            when (source[i]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) {
                        return source.substring(startIdx, i + 1)
                    }
                }
            }
        }
        error("Unbalanced braces starting at '$startToken'")
    }
}

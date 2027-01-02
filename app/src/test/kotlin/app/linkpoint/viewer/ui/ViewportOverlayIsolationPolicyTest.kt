package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ViewportOverlayIsolationPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class ModeCase(
        val name: String,
        val state: ViewportOverlayIsolationState,
        val allowsCaptureChrome: Boolean,
        val allowsProjectedWorldUi: Boolean,
        val allowsViewportLookCompare: Boolean,
        val allowsModalSheet: Boolean,
        val allowsShellFloatingMediaBar: Boolean,
    )

    private val isolatedModeMatrix = listOf(
        ModeCase(
            name = "default (no isolated modes active)",
            state = ViewportOverlayIsolationState(),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = true,
            allowsModalSheet = true,
            allowsShellFloatingMediaBar = true,
        ),
        ModeCase(
            name = "zenMode",
            state = ViewportOverlayIsolationState(zenMode = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "capturingPhoto",
            state = ViewportOverlayIsolationState(capturingPhoto = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "capturing360",
            state = ViewportOverlayIsolationState(capturing360 = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "isHidingCaptureOverlaysForSnapshot",
            state = ViewportOverlayIsolationState(isHidingCaptureOverlaysForSnapshot = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "2D UI window snapshot (capturingPhoto + isHidingCaptureOverlaysForSnapshot)",
            state = ViewportOverlayIsolationState(
                capturingPhoto = true,
                isHidingCaptureOverlaysForSnapshot = true,
            ),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "showSnapshotPreview",
            state = ViewportOverlayIsolationState(showSnapshotPreview = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "showContactSheetStudio",
            state = ViewportOverlayIsolationState(showContactSheetStudio = true),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = true,
            allowsModalSheet = true,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "hud2dEditLayoutMode",
            state = ViewportOverlayIsolationState(hud2dEditLayoutMode = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "hudEditLayoutMode",
            state = ViewportOverlayIsolationState(hudEditLayoutMode = true),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = false,
            allowsModalSheet = true,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "cameraPassthroughActive",
            state = ViewportOverlayIsolationState(cameraPassthroughActive = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsViewportLookCompare = false,
            allowsModalSheet = true,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "timelapseDimScreenActive",
            state = ViewportOverlayIsolationState(timelapseDimScreenActive = true),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = true,
            allowsModalSheet = true,
            allowsShellFloatingMediaBar = false,
        ),
        ModeCase(
            name = "isInPip",
            state = ViewportOverlayIsolationState(isInPip = true),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsViewportLookCompare = false,
            allowsModalSheet = false,
            allowsShellFloatingMediaBar = false,
        ),
    )

    @Test
    fun tierMatrixEnforcesSuppressionAcrossEveryIsolatedModeFlag() {
        for (case in isolatedModeMatrix) {
            assertEquals(
                "CAPTURE_CHROME mismatch for ${case.name}",
                case.allowsCaptureChrome,
                case.state.allows(ViewportOverlayTier.CAPTURE_CHROME),
            )
            assertEquals(
                "PROJECTED_WORLD_UI mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                case.state.allows(ViewportOverlayTier.PROJECTED_WORLD_UI),
            )
            assertEquals(
                "VIEWPORT_LOOK_COMPARE mismatch for ${case.name}",
                case.allowsViewportLookCompare,
                case.state.allows(ViewportOverlayTier.VIEWPORT_LOOK_COMPARE),
            )
            assertEquals(
                "MODAL_SHEET mismatch for ${case.name}",
                case.allowsModalSheet,
                case.state.allows(ViewportOverlayTier.MODAL_SHEET),
            )
            assertEquals(
                "SHELL_FLOATING_MEDIA_BAR mismatch for ${case.name}",
                case.allowsShellFloatingMediaBar,
                case.state.allows(ViewportOverlayTier.SHELL_FLOATING_MEDIA_BAR),
            )
        }
    }

    @Test
    fun phototoolsCompositionOverlayRespectsModeMatrixAndActiveTool() {
        assertFalse(
            shouldShowPhototoolsCompositionOverlay(
                activeTool = ActiveWorldTool.NONE,
                isolationState = ViewportOverlayIsolationState(),
            ),
        )
        for (case in isolatedModeMatrix) {
            assertEquals(
                "PhototoolsCompositionOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowPhototoolsCompositionOverlay(
                    activeTool = ActiveWorldTool.PHOTOTOOLS,
                    isolationState = case.state,
                ),
            )
        }
    }

    @Test
    fun worldCenterReticleRespectsModeMatrixAndMouselookOrHardwareInput() {
        val clearState = ViewportOverlayIsolationState()
        assertFalse(
            shouldShowViewportCenterReticle(
                isMouselook = false,
                hardwareActive = false,
                isolationState = clearState,
            ),
        )
        assertTrue(
            shouldShowViewportCenterReticle(
                isMouselook = true,
                hardwareActive = false,
                isolationState = clearState,
            ),
        )
        assertTrue(
            shouldShowViewportCenterReticle(
                isMouselook = false,
                hardwareActive = true,
                isolationState = clearState,
            ),
        )
        for (case in isolatedModeMatrix) {
            assertEquals(
                "WorldCenterReticle (mouselook) mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowViewportCenterReticle(
                    isMouselook = true,
                    hardwareActive = false,
                    isolationState = case.state,
                ),
            )
            assertEquals(
                "WorldCenterReticle (hardwareActive) mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowViewportCenterReticle(
                    isMouselook = false,
                    hardwareActive = true,
                    isolationState = case.state,
                ),
            )
        }
    }

    @Test
    fun buildMarqueeOverlayRespectsModeMatrixAndSelectionPreconditions() {
        val clearState = ViewportOverlayIsolationState()
        assertFalse(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.NONE,
                buildBoxSelectMode = true,
                buildCopySelectionMode = false,
                hasBuildMarqueeRect = false,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                buildBoxSelectMode = false,
                buildCopySelectionMode = false,
                hasBuildMarqueeRect = false,
                isolationState = clearState,
            ),
        )
        assertTrue(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                buildBoxSelectMode = false,
                buildCopySelectionMode = true,
                hasBuildMarqueeRect = false,
                isolationState = clearState,
            ),
        )
        assertTrue(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                buildBoxSelectMode = false,
                buildCopySelectionMode = false,
                hasBuildMarqueeRect = true,
                isolationState = clearState,
            ),
        )
        for (case in isolatedModeMatrix) {
            assertEquals(
                "BuildMarqueeOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowBuildMarqueeOverlay(
                    activeTool = ActiveWorldTool.BUILD_STUDIO,
                    buildBoxSelectMode = true,
                    buildCopySelectionMode = false,
                    hasBuildMarqueeRect = false,
                    isolationState = case.state,
                ),
            )
        }
    }

    @Test
    fun projectedWorldOverlaysRespectModeMatrixAndFeaturePreconditions() {
        val clearState = ViewportOverlayIsolationState()
        assertFalse(
            shouldShowProjectedWorldLabels(
                isolationState = clearState,
                showHoverText = false,
                showAvatarNameplates = false,
                showChatBubbles = false,
                showVoiceCaptionBubbles = false,
                complexityXRayEnabled = false,
                objectBudgetXRayEnabled = false,
                privacyShieldActive = false,
                showRegionSpatialPins = false,
            ),
        )
        assertFalse(
            shouldShowProjectedWorldLabels(
                isolationState = clearState,
                showHoverText = false,
                showAvatarNameplates = false,
                showChatBubbles = false,
                showVoiceCaptionBubbles = false,
                complexityXRayEnabled = false,
                objectBudgetXRayEnabled = true,
                privacyShieldActive = true,
                showRegionSpatialPins = false,
            ),
        )
        assertTrue(
            shouldShowProjectedWorldLabels(
                isolationState = clearState,
                showHoverText = false,
                showAvatarNameplates = false,
                showChatBubbles = false,
                showVoiceCaptionBubbles = false,
                complexityXRayEnabled = false,
                objectBudgetXRayEnabled = true,
                privacyShieldActive = false,
                showRegionSpatialPins = false,
            ),
        )
        assertFalse(
            shouldShowProjectedLookAtCrosshairOverlay(
                isolationState = clearState,
                showLookAtCrosshairs = false,
            ),
        )
        assertFalse(
            shouldShowProjectedPointAtBeamOverlay(
                isolationState = clearState,
                privacyShieldActive = true,
                showSelectionBeam = true,
            ),
        )
        assertFalse(
            shouldShowProjectedPointAtBeamOverlay(
                isolationState = clearState,
                privacyShieldActive = false,
                showSelectionBeam = false,
            ),
        )

        for (case in isolatedModeMatrix) {
            assertEquals(
                "ProjectedWorldLabelOverlay mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                shouldShowProjectedWorldLabels(
                    isolationState = case.state,
                    showHoverText = true,
                    showAvatarNameplates = false,
                    showChatBubbles = false,
                    showVoiceCaptionBubbles = false,
                    complexityXRayEnabled = false,
                    objectBudgetXRayEnabled = false,
                    privacyShieldActive = false,
                    showRegionSpatialPins = false,
                ),
            )
            assertEquals(
                "ProjectedLookAtCrosshairOverlay mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                shouldShowProjectedLookAtCrosshairOverlay(
                    isolationState = case.state,
                    showLookAtCrosshairs = true,
                ),
            )
            assertEquals(
                "ProjectedPointAtBeamOverlay mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                shouldShowProjectedPointAtBeamOverlay(
                    isolationState = case.state,
                    privacyShieldActive = false,
                    showSelectionBeam = true,
                ),
            )
            assertEquals(
                "ProjectedScriptErrorOverlay mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                shouldShowProjectedScriptErrorOverlay(
                    isolationState = case.state,
                ),
            )
        }
    }

    @Test
    fun siblingPoliciesDelegateToSharedIsolationStateIncludingPassthroughAndSnapshotHide() {
        for (case in isolatedModeMatrix) {
            assertEquals(
                "DofTapFocusReticleOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowDofTapFocusReticleOverlay(
                    activeTool = ActiveWorldTool.PHOTOTOOLS,
                    dofEnabled = true,
                    isolationState = case.state,
                ),
            )
            assertEquals(
                "ViewportLookCompareOverlay mismatch for ${case.name}",
                case.allowsViewportLookCompare,
                shouldShowViewportLookCompareOverlay(
                    liveSplitAvailable = true,
                    splitWipeEnabled = true,
                    bypassActive = false,
                    isolationState = case.state,
                ),
            )
        }
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
                cameraPassthroughActive = true,
            ),
        )
    }

    @Test
    fun modalSheetRegistryTracksAllTenSheetsAndRespectsModalSheetIsolationTier() {
        val clearIsolation = ViewportOverlayIsolationState()
        assertFalse(
            hasVisibleViewportModalSheet(
                isolationState = clearIsolation,
                modalSheetState = ViewportModalSheetState(),
            ),
        )

        val tenModalCases = listOf(
            "sharedMediaTarget" to ViewportModalSheetState(hasSharedMediaTarget = true),
            "visualLensTarget" to ViewportModalSheetState(hasVisualLensTarget = true),
            "inspectAvatarAttachmentsTarget" to ViewportModalSheetState(hasInspectAvatarAttachmentsTarget = true),
            "arSpatialInspectorSubject" to ViewportModalSheetState(hasArSpatialInspectorSubject = true),
            "inspectedSpatialPinId" to ViewportModalSheetState(hasInspectedSpatialPin = true),
            "editorSpatialPinDraft" to ViewportModalSheetState(hasEditorSpatialPinDraft = true),
            "quickBuyTarget" to ViewportModalSheetState(hasQuickBuyTarget = true),
            "toolbarButtonsPickerEdge" to ViewportModalSheetState(hasToolbarButtonsPickerEdge = true),
            "showTextureConsoleSheet" to ViewportModalSheetState(showTextureConsoleSheet = true),
            "pendingLeasePrompt" to ViewportModalSheetState(hasPendingLeasePrompt = true),
        )

        for ((sheetName, modalState) in tenModalCases) {
            assertTrue("hasAnyOpenModalSheet must be true for $sheetName", modalState.hasAnyOpenModalSheet)
            for (modeCase in isolatedModeMatrix) {
                assertEquals(
                    "hasVisibleViewportModalSheet mismatch for $sheetName under ${modeCase.name}",
                    modeCase.allowsModalSheet,
                    hasVisibleViewportModalSheet(
                        isolationState = modeCase.state,
                        modalSheetState = modalState,
                    ),
                )
            }
        }
    }

    @Test
    fun hudPrecisionLoupeOverlayRespectsModeMatrixIncluding3dHudEditAndPip() {
        val clearState = ViewportOverlayIsolationState()
        assertFalse(
            shouldShowHudPrecisionLoupeOverlay(
                hudLoupeActive = false,
                isolationState = clearState,
            ),
        )
        assertTrue(
            shouldShowHudPrecisionLoupeOverlay(
                hudLoupeActive = true,
                isolationState = clearState,
            ),
        )
        for (case in isolatedModeMatrix) {
            val expected = case.allowsCaptureChrome && !case.state.hudEditLayoutMode && !case.state.isInPip
            assertEquals(
                "HudPrecisionLoupeOverlay mismatch for ${case.name}",
                expected,
                shouldShowHudPrecisionLoupeOverlay(
                    hudLoupeActive = true,
                    isolationState = case.state,
                ),
            )
        }
    }

    @Test
    fun transientViewportOverlaysRespectModeMatrixAndFeaturePreconditions() {
        val clearState = ViewportOverlayIsolationState()
        assertFalse(
            shouldShowViewportHoverTooltipOverlay(
                anyOverlayOpen = true,
                pointerCaptured = false,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowViewportHoverTooltipOverlay(
                anyOverlayOpen = false,
                pointerCaptured = true,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowStylusHoverReticleOverlay(
                anyOverlayOpen = true,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowViewportGizmoOverlay(
                activeTool = ActiveWorldTool.NONE,
                anyOverlayOpen = false,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowViewportGizmoOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                anyOverlayOpen = true,
                isolationState = clearState,
            ),
        )
        assertTrue(
            shouldShowViewportGizmoOverlay(
                activeTool = ActiveWorldTool.POSER,
                anyOverlayOpen = false,
                isolationState = clearState,
            ),
        )
        assertTrue(
            shouldShowViewportGizmoOverlay(
                activeTool = ActiveWorldTool.TERRAIN_SCULPT,
                anyOverlayOpen = false,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowTerrainSculptTopStatusPill(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                anyOverlayOpen = false,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowTerrainSculptTopStatusPill(
                activeTool = ActiveWorldTool.TERRAIN_SCULPT,
                anyOverlayOpen = true,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowMouselookRecaptureHint(
                anyOverlayOpen = true,
                mouselookRecapturePromptVisible = true,
                pointerCaptured = false,
                isMouselook = true,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowMouselookRecaptureHint(
                anyOverlayOpen = false,
                mouselookRecapturePromptVisible = false,
                pointerCaptured = false,
                isMouselook = true,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowMouselookRecaptureHint(
                anyOverlayOpen = false,
                mouselookRecapturePromptVisible = true,
                pointerCaptured = true,
                isMouselook = true,
                isolationState = clearState,
            ),
        )
        assertFalse(
            shouldShowMouselookRecaptureHint(
                anyOverlayOpen = false,
                mouselookRecapturePromptVisible = true,
                pointerCaptured = false,
                isMouselook = false,
                isolationState = clearState,
            ),
        )

        for (case in isolatedModeMatrix) {
            assertEquals(
                "ViewportHoverTooltipOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowViewportHoverTooltipOverlay(
                    anyOverlayOpen = false,
                    pointerCaptured = false,
                    isolationState = case.state,
                ),
            )
            assertEquals(
                "StylusHoverReticleOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowStylusHoverReticleOverlay(
                    anyOverlayOpen = false,
                    isolationState = case.state,
                ),
            )
            assertEquals(
                "ViewportGizmoOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowViewportGizmoOverlay(
                    activeTool = ActiveWorldTool.BUILD_STUDIO,
                    anyOverlayOpen = false,
                    isolationState = case.state,
                ),
            )
            assertEquals(
                "TerrainSculptTopStatusPill mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowTerrainSculptTopStatusPill(
                    activeTool = ActiveWorldTool.TERRAIN_SCULPT,
                    anyOverlayOpen = false,
                    isolationState = case.state,
                ),
            )
            assertEquals(
                "MouselookRecaptureHint mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowMouselookRecaptureHint(
                    anyOverlayOpen = false,
                    mouselookRecapturePromptVisible = true,
                    pointerCaptured = false,
                    isMouselook = true,
                    isolationState = case.state,
                ),
            )
        }
    }
}

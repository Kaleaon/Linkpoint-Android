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

    private data class ModeFlagCase(
        val name: String,
        val state: ViewportOverlayModeState,
        val allowsCaptureChrome: Boolean,
        val allowsProjectedWorldUi: Boolean,
        val allowsLookCompare: Boolean,
    )

    private val modeMatrix = listOf(
        ModeFlagCase(
            name = "default",
            state = ViewportOverlayModeState(),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsLookCompare = true,
        ),
        ModeFlagCase(
            name = "zenMode",
            state = ViewportOverlayModeState(zenMode = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "capturingPhoto",
            state = ViewportOverlayModeState(capturingPhoto = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = true,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "capturing360",
            state = ViewportOverlayModeState(capturing360 = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "isHidingCaptureOverlaysForSnapshot",
            state = ViewportOverlayModeState(isHidingCaptureOverlaysForSnapshot = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = true,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "showSnapshotPreview",
            state = ViewportOverlayModeState(showSnapshotPreview = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "hud2dEditLayoutMode",
            state = ViewportOverlayModeState(hud2dEditLayoutMode = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "hudEditLayoutMode",
            state = ViewportOverlayModeState(hudEditLayoutMode = true),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "cameraPassthroughActive",
            state = ViewportOverlayModeState(cameraPassthroughActive = true),
            allowsCaptureChrome = false,
            allowsProjectedWorldUi = false,
            allowsLookCompare = false,
        ),
        ModeFlagCase(
            name = "isInPip",
            state = ViewportOverlayModeState(isInPip = true),
            allowsCaptureChrome = true,
            allowsProjectedWorldUi = true,
            allowsLookCompare = false,
        ),
    )

    @Test
    fun overlayTierMatrixEnforcesExpectedIsolationForEveryModeFlag() {
        for (case in modeMatrix) {
            assertEquals(
                "CAPTURE_CHROME mismatch for ${case.name}",
                case.allowsCaptureChrome,
                case.state.isOverlayTierVisible(ViewportOverlayVisibilityTier.CAPTURE_CHROME),
            )
            assertEquals(
                "PROJECTED_WORLD_UI mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                case.state.isOverlayTierVisible(ViewportOverlayVisibilityTier.PROJECTED_WORLD_UI),
            )
            assertEquals(
                "LOOK_COMPARE mismatch for ${case.name}",
                case.allowsLookCompare,
                case.state.isOverlayTierVisible(ViewportOverlayVisibilityTier.LOOK_COMPARE),
            )
        }
    }

    @Test
    fun everyOverlayPolicyFunctionMatchesItsTierAcrossAllIsolatedModes() {
        for (case in modeMatrix) {
            val mode = case.state
            assertEquals(
                "PhototoolsCompositionOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowPhototoolsCompositionOverlay(
                    activeTool = ActiveWorldTool.PHOTOTOOLS,
                    modeState = mode,
                ),
            )
            assertEquals(
                "WorldCenterReticle mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowWorldCenterReticle(
                    modeState = mode,
                    isMouselook = true,
                    hardwareActive = false,
                ),
            )
            assertEquals(
                "DofTapFocusReticleOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowDofTapFocusReticleOverlay(
                    activeTool = ActiveWorldTool.PHOTOTOOLS,
                    dofEnabled = true,
                    modeState = mode,
                ),
            )
            assertEquals(
                "BuildMarqueeOverlay mismatch for ${case.name}",
                case.allowsCaptureChrome,
                shouldShowBuildMarqueeOverlay(
                    activeTool = ActiveWorldTool.BUILD_STUDIO,
                    buildBoxSelectMode = true,
                    buildCopySelectionMode = false,
                    hasBuildMarqueeRect = false,
                    modeState = mode,
                ),
            )
            assertEquals(
                "ProjectedWorldLabelOverlay mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                shouldShowProjectedWorldLabelOverlay(
                    modeState = mode,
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
                    modeState = mode,
                    showLookAtCrosshairs = true,
                ),
            )
            assertEquals(
                "ProjectedPointAtBeamOverlay mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                shouldShowProjectedPointAtBeamOverlay(
                    modeState = mode,
                    privacyShieldActive = false,
                    showSelectionBeam = true,
                ),
            )
            assertEquals(
                "ProjectedScriptErrorOverlay mismatch for ${case.name}",
                case.allowsProjectedWorldUi,
                shouldShowProjectedScriptErrorOverlay(modeState = mode),
            )
            assertEquals(
                "ViewportLookCompareOverlay mismatch for ${case.name}",
                case.allowsLookCompare,
                shouldShowViewportLookCompareOverlay(
                    liveSplitAvailable = true,
                    splitWipeEnabled = true,
                    bypassActive = false,
                    modeState = mode,
                ),
            )
        }
    }

    @Test
    fun uiWindowSnapshotHidesCaptureChromeWhileKeepingProjectedWorldUiEligible() {
        val snapshotWithUiState = ViewportOverlayModeState(
            capturingPhoto = true,
            isHidingCaptureOverlaysForSnapshot = true,
        )

        assertFalse(
            shouldShowPhototoolsCompositionOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                modeState = snapshotWithUiState,
            ),
        )
        assertFalse(
            shouldShowWorldCenterReticle(
                modeState = snapshotWithUiState,
                isMouselook = true,
                hardwareActive = true,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                modeState = snapshotWithUiState,
            ),
        )
        assertFalse(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                buildBoxSelectMode = true,
                buildCopySelectionMode = false,
                hasBuildMarqueeRect = true,
                modeState = snapshotWithUiState,
            ),
        )
        assertFalse(
            shouldShowViewportLookCompareOverlay(
                liveSplitAvailable = true,
                splitWipeEnabled = true,
                bypassActive = false,
                modeState = snapshotWithUiState,
            ),
        )

        assertTrue(
            shouldShowProjectedWorldLabelOverlay(
                modeState = snapshotWithUiState,
                showHoverText = false,
                showAvatarNameplates = true,
                showChatBubbles = false,
                showVoiceCaptionBubbles = false,
                complexityXRayEnabled = false,
                objectBudgetXRayEnabled = false,
                privacyShieldActive = false,
                showRegionSpatialPins = false,
            ),
        )
        assertTrue(
            shouldShowProjectedLookAtCrosshairOverlay(
                modeState = snapshotWithUiState,
                showLookAtCrosshairs = true,
            ),
        )
        assertTrue(
            shouldShowProjectedPointAtBeamOverlay(
                modeState = snapshotWithUiState,
                privacyShieldActive = false,
                showSelectionBeam = true,
            ),
        )
        assertTrue(
            shouldShowProjectedScriptErrorOverlay(modeState = snapshotWithUiState),
        )
    }

    @Test
    fun featurePreconditionsArePreservedWhenNoIsolatedModeIsActive() {
        val clear = ViewportOverlayModeState()

        assertFalse(shouldShowPhototoolsCompositionOverlay(ActiveWorldTool.NONE, clear))
        assertTrue(shouldShowPhototoolsCompositionOverlay(ActiveWorldTool.PHOTOTOOLS, clear))

        assertFalse(shouldShowWorldCenterReticle(clear, isMouselook = false, hardwareActive = false))
        assertTrue(shouldShowWorldCenterReticle(clear, isMouselook = true, hardwareActive = false))
        assertTrue(shouldShowWorldCenterReticle(clear, isMouselook = false, hardwareActive = true))

        assertFalse(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.NONE,
                buildBoxSelectMode = true,
                buildCopySelectionMode = true,
                hasBuildMarqueeRect = true,
                modeState = clear,
            ),
        )
        assertFalse(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                buildBoxSelectMode = false,
                buildCopySelectionMode = false,
                hasBuildMarqueeRect = false,
                modeState = clear,
            ),
        )
        assertTrue(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                buildBoxSelectMode = false,
                buildCopySelectionMode = true,
                hasBuildMarqueeRect = false,
                modeState = clear,
            ),
        )
        assertTrue(
            shouldShowBuildMarqueeOverlay(
                activeTool = ActiveWorldTool.BUILD_STUDIO,
                buildBoxSelectMode = false,
                buildCopySelectionMode = false,
                hasBuildMarqueeRect = true,
                modeState = clear,
            ),
        )

        assertFalse(
            shouldShowProjectedWorldLabelOverlay(
                modeState = clear,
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
            shouldShowProjectedWorldLabelOverlay(
                modeState = clear,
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
        assertTrue(
            shouldShowProjectedWorldLabelOverlay(
                modeState = clear,
                showHoverText = false,
                showAvatarNameplates = false,
                showChatBubbles = false,
                showVoiceCaptionBubbles = false,
                complexityXRayEnabled = false,
                objectBudgetXRayEnabled = false,
                privacyShieldActive = true,
                showRegionSpatialPins = true,
            ),
        )

        assertFalse(
            shouldShowProjectedLookAtCrosshairOverlay(
                modeState = clear,
                showLookAtCrosshairs = false,
            ),
        )
        assertFalse(
            shouldShowProjectedPointAtBeamOverlay(
                modeState = clear,
                privacyShieldActive = true,
                showSelectionBeam = true,
            ),
        )
        assertFalse(
            shouldShowProjectedPointAtBeamOverlay(
                modeState = clear,
                privacyShieldActive = false,
                showSelectionBeam = false,
            ),
        )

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
        assertFalse(
            shouldShowViewportLookCompareOverlay(
                liveSplitAvailable = true,
                splitWipeEnabled = true,
                bypassActive = false,
                capturingPhoto = false,
                capturing360 = false,
                showSnapshotPreview = false,
                isInPip = false,
                zenMode = false,
                hud2dEditLayoutMode = false,
                hudEditLayoutMode = false,
                cameraPassthroughActive = false,
                isHidingCaptureOverlaysForSnapshot = true,
            ),
        )
    }
}

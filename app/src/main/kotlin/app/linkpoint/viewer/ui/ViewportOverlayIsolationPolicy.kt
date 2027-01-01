package app.linkpoint.viewer.ui

internal data class ViewportOverlayIsolationState(
    val zenMode: Boolean = false,
    val capturingPhoto: Boolean = false,
    val capturing360: Boolean = false,
    val isHidingCaptureOverlaysForSnapshot: Boolean = false,
    val showSnapshotPreview: Boolean = false,
    val hud2dEditLayoutMode: Boolean = false,
    val hudEditLayoutMode: Boolean = false,
    val cameraPassthroughActive: Boolean = false,
    val isInPip: Boolean = false,
) {
    fun allows(tier: ViewportOverlayTier): Boolean = when (tier) {
        ViewportOverlayTier.CAPTURE_CHROME ->
            !zenMode &&
                !hud2dEditLayoutMode &&
                !cameraPassthroughActive &&
                !showSnapshotPreview &&
                !capturingPhoto &&
                !capturing360 &&
                !isHidingCaptureOverlaysForSnapshot

        ViewportOverlayTier.PROJECTED_WORLD_UI ->
            !zenMode &&
                !hud2dEditLayoutMode &&
                !cameraPassthroughActive &&
                !showSnapshotPreview &&
                !capturing360

        ViewportOverlayTier.VIEWPORT_LOOK_COMPARE ->
            !zenMode &&
                !capturingPhoto &&
                !capturing360 &&
                !isHidingCaptureOverlaysForSnapshot &&
                !showSnapshotPreview &&
                !hud2dEditLayoutMode &&
                !hudEditLayoutMode &&
                !cameraPassthroughActive &&
                !isInPip
    }
}

internal enum class ViewportOverlayTier {
    CAPTURE_CHROME,
    PROJECTED_WORLD_UI,
    VIEWPORT_LOOK_COMPARE,
}

internal fun shouldShowProjectedWorldLabels(
    isolationState: ViewportOverlayIsolationState,
    showHoverText: Boolean,
    showAvatarNameplates: Boolean,
    showChatBubbles: Boolean,
    showVoiceCaptionBubbles: Boolean,
    complexityXRayEnabled: Boolean,
    objectBudgetXRayEnabled: Boolean,
    privacyShieldActive: Boolean,
    showRegionSpatialPins: Boolean,
): Boolean = isolationState.allows(ViewportOverlayTier.PROJECTED_WORLD_UI) && (
    showHoverText ||
        showAvatarNameplates ||
        showChatBubbles ||
        showVoiceCaptionBubbles ||
        complexityXRayEnabled ||
        (objectBudgetXRayEnabled && !privacyShieldActive) ||
        showRegionSpatialPins
    )

internal fun shouldShowProjectedLookAtCrosshairOverlay(
    isolationState: ViewportOverlayIsolationState,
    showLookAtCrosshairs: Boolean,
): Boolean = isolationState.allows(ViewportOverlayTier.PROJECTED_WORLD_UI) && showLookAtCrosshairs

internal fun shouldShowProjectedPointAtBeamOverlay(
    isolationState: ViewportOverlayIsolationState,
    privacyShieldActive: Boolean,
    showSelectionBeam: Boolean,
): Boolean = isolationState.allows(ViewportOverlayTier.PROJECTED_WORLD_UI) &&
    !privacyShieldActive &&
    showSelectionBeam

internal fun shouldShowProjectedScriptErrorOverlay(
    isolationState: ViewportOverlayIsolationState,
): Boolean = isolationState.allows(ViewportOverlayTier.PROJECTED_WORLD_UI)

internal fun shouldShowPhototoolsCompositionOverlay(
    activeTool: ActiveWorldTool,
    isolationState: ViewportOverlayIsolationState,
): Boolean = activeTool == ActiveWorldTool.PHOTOTOOLS &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowViewportCenterReticle(
    isMouselook: Boolean,
    hardwareActive: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = (isMouselook || hardwareActive) &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowBuildMarqueeOverlay(
    activeTool: ActiveWorldTool,
    buildBoxSelectMode: Boolean,
    buildCopySelectionMode: Boolean,
    hasBuildMarqueeRect: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = activeTool == ActiveWorldTool.BUILD_STUDIO &&
    (buildBoxSelectMode || buildCopySelectionMode || hasBuildMarqueeRect) &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowHudPrecisionLoupeOverlay(
    hudLoupeActive: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = hudLoupeActive &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME) &&
    !isolationState.hudEditLayoutMode &&
    !isolationState.isInPip

internal fun shouldShowViewportHoverTooltipOverlay(
    anyOverlayOpen: Boolean,
    pointerCaptured: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = !anyOverlayOpen &&
    !pointerCaptured &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowStylusHoverReticleOverlay(
    anyOverlayOpen: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = !anyOverlayOpen &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowViewportGizmoOverlay(
    activeTool: ActiveWorldTool,
    anyOverlayOpen: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = !anyOverlayOpen &&
    (
        activeTool == ActiveWorldTool.BUILD_STUDIO ||
            activeTool == ActiveWorldTool.POSER ||
            activeTool == ActiveWorldTool.TERRAIN_SCULPT
        ) &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowTerrainSculptTopStatusPill(
    activeTool: ActiveWorldTool,
    anyOverlayOpen: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = activeTool == ActiveWorldTool.TERRAIN_SCULPT &&
    !anyOverlayOpen &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowMouselookRecaptureHint(
    anyOverlayOpen: Boolean,
    mouselookRecapturePromptVisible: Boolean,
    pointerCaptured: Boolean,
    isMouselook: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = !anyOverlayOpen &&
    mouselookRecapturePromptVisible &&
    !pointerCaptured &&
    isMouselook &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

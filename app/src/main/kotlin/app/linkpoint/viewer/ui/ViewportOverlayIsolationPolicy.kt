package app.linkpoint.viewer.ui

/**
 * Immutable snapshot of isolated viewer modes that control viewport overlay visibility.
 *
 * Evaluated synchronously during composition so viewport overlays suppress on the first frame of
 * mode entry without waiting for post-composition effects to clear `activeTool`.
 */
internal data class ViewportOverlayModeState(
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
    /**
     * Returns whether overlays in [tier] are allowed to render under this isolated mode state.
     */
    fun isOverlayTierVisible(tier: ViewportOverlayVisibilityTier): Boolean = when (tier) {
        ViewportOverlayVisibilityTier.CAPTURE_CHROME ->
            !zenMode &&
                !hud2dEditLayoutMode &&
                !cameraPassthroughActive &&
                !showSnapshotPreview &&
                !capturingPhoto &&
                !capturing360 &&
                !isHidingCaptureOverlaysForSnapshot

        ViewportOverlayVisibilityTier.PROJECTED_WORLD_UI ->
            !zenMode &&
                !hud2dEditLayoutMode &&
                !cameraPassthroughActive &&
                !showSnapshotPreview &&
                !capturing360

        ViewportOverlayVisibilityTier.LOOK_COMPARE ->
            isOverlayTierVisible(ViewportOverlayVisibilityTier.CAPTURE_CHROME) &&
                !hudEditLayoutMode &&
                !isInPip
    }
}

/**
 * Visibility tiers for viewport overlays with shared mode-isolation suppression rules.
 */
internal enum class ViewportOverlayVisibilityTier {
    /**
     * Framing, aim, focus, and build-selection chrome (`PhototoolsCompositionOverlay`,
     * `WorldCenterReticle`, `DofTapFocusReticleOverlay`, `BuildMarqueeOverlay`) that must stay
     * hidden in isolated viewer modes and must never burn into 2D or 360 snapshots.
     */
    CAPTURE_CHROME,

    /**
     * Projected world-space viewer UI (`ProjectedWorldLabelOverlay`,
     * `ProjectedLookAtCrosshairOverlay`, `ProjectedPointAtBeamOverlay`,
     * `ProjectedScriptErrorOverlay`) that hides in Zen, 2D HUD edit, AR passthrough, snapshot
     * preview, and 360 capture, while remaining eligible during 2D UI window snapshots.
     */
    PROJECTED_WORLD_UI,

    /**
     * Live split-wipe look comparison overlay (`ViewportLookCompareOverlay`), which shares all
     * capture-chrome suppression rules and additionally hides during 3D HUD layout editing and
     * picture-in-picture.
     */
    LOOK_COMPARE,
}

internal fun shouldShowProjectedWorldLabelOverlay(
    modeState: ViewportOverlayModeState,
    showHoverText: Boolean,
    showAvatarNameplates: Boolean,
    showChatBubbles: Boolean,
    showVoiceCaptionBubbles: Boolean,
    complexityXRayEnabled: Boolean,
    objectBudgetXRayEnabled: Boolean,
    privacyShieldActive: Boolean,
    showRegionSpatialPins: Boolean,
): Boolean = modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.PROJECTED_WORLD_UI) &&
    (
        showHoverText ||
            showAvatarNameplates ||
            showChatBubbles ||
            showVoiceCaptionBubbles ||
            complexityXRayEnabled ||
            (objectBudgetXRayEnabled && !privacyShieldActive) ||
            showRegionSpatialPins
        )

internal fun shouldShowProjectedLookAtCrosshairOverlay(
    modeState: ViewportOverlayModeState,
    showLookAtCrosshairs: Boolean,
): Boolean = modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.PROJECTED_WORLD_UI) &&
    showLookAtCrosshairs

internal fun shouldShowProjectedPointAtBeamOverlay(
    modeState: ViewportOverlayModeState,
    privacyShieldActive: Boolean,
    showSelectionBeam: Boolean,
): Boolean = modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.PROJECTED_WORLD_UI) &&
    !privacyShieldActive &&
    showSelectionBeam

internal fun shouldShowProjectedScriptErrorOverlay(
    modeState: ViewportOverlayModeState,
): Boolean = modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.PROJECTED_WORLD_UI)

internal fun shouldShowPhototoolsCompositionOverlay(
    activeTool: ActiveWorldTool,
    modeState: ViewportOverlayModeState,
): Boolean = activeTool == ActiveWorldTool.PHOTOTOOLS &&
    modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.CAPTURE_CHROME)

internal fun shouldShowWorldCenterReticle(
    modeState: ViewportOverlayModeState,
    isMouselook: Boolean,
    hardwareActive: Boolean,
): Boolean = modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.CAPTURE_CHROME) &&
    (isMouselook || hardwareActive)

internal fun shouldShowBuildMarqueeOverlay(
    activeTool: ActiveWorldTool,
    buildBoxSelectMode: Boolean,
    buildCopySelectionMode: Boolean,
    hasBuildMarqueeRect: Boolean,
    modeState: ViewportOverlayModeState,
): Boolean = activeTool == ActiveWorldTool.BUILD_STUDIO &&
    (buildBoxSelectMode || buildCopySelectionMode || hasBuildMarqueeRect) &&
    modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.CAPTURE_CHROME)

internal fun shouldShowDofTapFocusReticleOverlay(
    activeTool: ActiveWorldTool,
    dofEnabled: Boolean,
    modeState: ViewportOverlayModeState,
): Boolean = activeTool == ActiveWorldTool.PHOTOTOOLS &&
    dofEnabled &&
    modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.CAPTURE_CHROME)

internal fun shouldShowViewportLookCompareOverlay(
    liveSplitAvailable: Boolean,
    splitWipeEnabled: Boolean,
    bypassActive: Boolean,
    modeState: ViewportOverlayModeState,
): Boolean = liveSplitAvailable &&
    splitWipeEnabled &&
    !bypassActive &&
    modeState.isOverlayTierVisible(ViewportOverlayVisibilityTier.LOOK_COMPARE)

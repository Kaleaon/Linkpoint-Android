package app.linkpoint.viewer.ui

import java.util.UUID

internal val WorldScreenState.viewportModalSheetState: ViewportModalSheetState
    get() = ViewportModalSheetState(
        hasSharedMediaTarget = sharedMediaTarget != null,
        hasVisualLensTarget = visualLensTarget != null,
        hasInspectAvatarAttachmentsTarget = inspectAvatarAttachmentsTarget != null,
        hasArSpatialInspectorSubject = arSpatialInspectorSubject != null,
        hasInspectedSpatialPin = inspectedSpatialPinId != null,
        hasEditorSpatialPinDraft = editorSpatialPinDraft != null,
        hasQuickBuyTarget = quickBuyTarget != null,
        hasToolbarButtonsPickerEdge = toolbarButtonsPickerEdge != null,
        showTextureConsoleSheet = showTextureConsoleSheet,
        hasPendingLeasePrompt = pendingLeasePrompt != null,
    )

internal val WorldScreenState.hasVisibleViewportModalSheet: Boolean
    get() = hasVisibleViewportModalSheet(
        isolationState = viewportOverlayIsolationState,
        modalSheetState = viewportModalSheetState,
    )

internal fun WorldScreenState.dismissTransientViewportModalSheets() {
    if (sharedMediaTarget != null) {
        sharedMediaTarget = null
        host.session.clearObjectMediaFocus()
    }
    visualLensTarget = null
    inspectAvatarAttachmentsTarget = null
    arSpatialInspectorSubject = null
    inspectedSpatialPinId = null
    editorSpatialPinDraft = null
    quickBuyTarget = null
    toolbarButtonsPickerEdge = null
    showTextureConsoleSheet = false
}

internal fun WorldScreenState.openInspectSpatialPin(pinId: UUID) {
    selectedPick = null
    editorSpatialPinDraft = null
    inspectedSpatialPinId = pinId
}

internal fun WorldScreenState.openDropSpatialPinAt(x: Float, y: Float, z: Float) {
    val regionName = host.session.region.value?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return
    selectedPick = null
    inspectedSpatialPinId = null
    activeTool = ActiveWorldTool.NONE
    editorSpatialPinDraft = SpatialPinEditorDraft(
        existingPin = null,
        regionName = regionName,
        x = x,
        y = y,
        z = z,
        gridKey = host.activeSpatialPinGridKey(),
    )
}

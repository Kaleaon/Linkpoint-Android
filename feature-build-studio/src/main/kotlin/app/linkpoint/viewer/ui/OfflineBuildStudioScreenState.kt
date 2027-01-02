package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SoundRadiusPreviewOverride
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ViewportGizmoProjector
import java.util.UUID

internal enum class PendingPfsOverwriteAction {
    OPEN,
    RECOVER,
}

@Stable
internal class OfflineBuildStudioScreenState(
    fallbackRetainedPbrMaterialsState: MutableState<Map<UUID, GltfMaterial>>,
    fallbackRetainedBundledAssetsState: MutableState<Map<UUID, PfsBundledAsset>>,
    fallbackRetainedAssetsVersionState: MutableIntState,
    activeAssetPickerState: MutableState<OfflineAssetPickerRequest?>,
    activeTabState: MutableState<BuildStudioTab>,
    val sectionState: BuildStudioSectionState,
    arrayGhostPreviewState: MutableState<ProceduralArrayGhostPreview?>,
    sitTargetGhostPreviewState: MutableState<SitTargetGhostPreview?>,
    particlePreviewOverrideState: MutableState<ParticlePreviewOverride?>,
    soundRadiusPreviewOverrideState: MutableState<SoundRadiusPreviewOverride?>,
    createPresetState: MutableState<OfflinePrimShapePreset>,
    showWeightBreakdownState: MutableState<Boolean>,
    showBudgetControlsState: MutableState<Boolean>,
    customBudgetInputState: MutableState<String>,
    showLinearArrayState: MutableState<Boolean>,
    showFloorplanEditorState: MutableState<Boolean>,
    showColladaExportDialogState: MutableState<Boolean>,
    editingOfflineScriptTargetState: MutableState<OfflineTaskContentTarget?>,
    viewingOfflineNotecardTargetState: MutableState<OfflineTaskContentTarget?>,
    editingOfflineNotecardTargetState: MutableState<OfflineTaskContentTarget?>,
    arInspectorSubjectState: MutableState<ArSpatialInspectorSubject?>,
    statusBannerState: MutableState<BuildStudioStatus?>,
    copiedFaceState: MutableState<CopiedFaceParameters?>,
    faceDropperActiveState: MutableState<Boolean>,
    copiedShapeState: MutableState<BuildShapeClipboard>,
    copiedTransformState: MutableState<BuildTransformClipboard>,
    pendingPfsOverwriteActionState: MutableState<PendingPfsOverwriteAction?>,
    showOutboxQueueDialogState: MutableState<Boolean>,
    pendingOutboxProjectState: MutableState<PrimforgeProject?>,
    isQueueingToOutboxState: MutableState<Boolean>,
    importedFromExternalPfsState: MutableState<Boolean>,
    gizmoModeState: MutableState<GizmoMode>,
    measurePointAState: MutableState<Vec3?>,
    measurePointBState: MutableState<Vec3?>,
    measureShowAvatarSilhouetteState: MutableState<Boolean>,
    measureAvatarHeightMetersState: MutableFloatState,
    lightingPresetState: MutableState<DressingRoomLightingPreset>,
    force2DFallbackState: MutableState<Boolean>,
    cameraStateHolder: MutableState<BuildStudioCameraState>,
) {
    var fallbackRetainedPbrMaterials by fallbackRetainedPbrMaterialsState
    var fallbackRetainedBundledAssets by fallbackRetainedBundledAssetsState
    var fallbackRetainedAssetsVersion by fallbackRetainedAssetsVersionState
    var activeAssetPicker by activeAssetPickerState
    var activeTab by activeTabState
    var arrayGhostPreview by arrayGhostPreviewState
    var sitTargetGhostPreview by sitTargetGhostPreviewState
    var particlePreviewOverride by particlePreviewOverrideState
    var soundRadiusPreviewOverride by soundRadiusPreviewOverrideState
    var createPreset by createPresetState
    var showWeightBreakdown by showWeightBreakdownState
    var showBudgetControls by showBudgetControlsState
    var customBudgetInput by customBudgetInputState
    var showLinearArray by showLinearArrayState
    var showFloorplanEditor by showFloorplanEditorState
    var showColladaExportDialog by showColladaExportDialogState
    var editingOfflineScriptTarget by editingOfflineScriptTargetState
    var viewingOfflineNotecardTarget by viewingOfflineNotecardTargetState
    var editingOfflineNotecardTarget by editingOfflineNotecardTargetState
    var arInspectorSubject by arInspectorSubjectState
    var statusBanner by statusBannerState
    var copiedFace by copiedFaceState
    var faceDropperActive by faceDropperActiveState
    var copiedShape by copiedShapeState
    var copiedTransform by copiedTransformState
    var pendingPfsOverwriteAction by pendingPfsOverwriteActionState
    var showOutboxQueueDialog by showOutboxQueueDialogState
    var pendingOutboxProject by pendingOutboxProjectState
    var isQueueingToOutbox by isQueueingToOutboxState
    var importedFromExternalPfs by importedFromExternalPfsState
    var gizmoMode by gizmoModeState
    var measurePointA by measurePointAState
    var measurePointB by measurePointBState
    var measureShowAvatarSilhouette by measureShowAvatarSilhouetteState
    var measureAvatarHeightMeters by measureAvatarHeightMetersState
    var lightingPreset by lightingPresetState
    var force2DFallback by force2DFallbackState
    var cameraState by cameraStateHolder

    fun setStatus(msg: String, isError: Boolean) {
        statusBanner = BuildStudioStatus(message = msg, isError = isError)
    }

    fun resetExternalImportState() {
        importedFromExternalPfs = false
    }

    fun pinMeasurePoint(point: Vec3) {
        when {
            measurePointA == null -> measurePointA = point

            measurePointB == null -> measurePointB = point

            else -> {
                measurePointA = point
                measurePointB = null
            }
        }
    }
}

@Composable
internal fun rememberOfflineBuildStudioScreenState(
    state: OfflineBuildStudioState,
    accountScope: String?,
    gridKey: String,
): OfflineBuildStudioScreenState {
    val fallbackRetainedPbrMaterialsState = remember { mutableStateOf<Map<UUID, GltfMaterial>>(emptyMap()) }
    val fallbackRetainedBundledAssetsState = remember { mutableStateOf<Map<UUID, PfsBundledAsset>>(emptyMap()) }
    val fallbackRetainedAssetsVersionState = remember { mutableIntStateOf(0) }
    val activeAssetPickerState = rememberSaveable(stateSaver = OfflineAssetPickerRequestSaver) {
        mutableStateOf<OfflineAssetPickerRequest?>(null)
    }
    val activeTabState = rememberSaveable { mutableStateOf(BuildStudioTab.OBJECT) }
    val sectionState = rememberBuildStudioSectionState()
    val arrayGhostPreviewState = remember { mutableStateOf<ProceduralArrayGhostPreview?>(null) }
    val sitTargetGhostPreviewState = remember { mutableStateOf<SitTargetGhostPreview?>(null) }
    val particlePreviewOverrideState = remember { mutableStateOf<ParticlePreviewOverride?>(null) }
    val soundRadiusPreviewOverrideState = remember { mutableStateOf<SoundRadiusPreviewOverride?>(null) }
    val createPresetState = rememberSaveable { mutableStateOf(OfflinePrimShapePreset.BOX) }
    val showWeightBreakdownState = rememberSaveable { mutableStateOf(false) }
    val showBudgetControlsState = rememberSaveable { mutableStateOf(false) }
    val customBudgetInputState = rememberSaveable { mutableStateOf("") }
    val showLinearArrayState = rememberSaveable { mutableStateOf(false) }
    val showFloorplanEditorState = rememberSaveable { mutableStateOf(false) }
    val showColladaExportDialogState = rememberSaveable { mutableStateOf(false) }
    val editingOfflineScriptTargetState = remember { mutableStateOf<OfflineTaskContentTarget?>(null) }
    val viewingOfflineNotecardTargetState = remember { mutableStateOf<OfflineTaskContentTarget?>(null) }
    val editingOfflineNotecardTargetState = remember { mutableStateOf<OfflineTaskContentTarget?>(null) }
    val arInspectorSubjectState = remember { mutableStateOf<ArSpatialInspectorSubject?>(null) }
    val statusBannerState = remember { mutableStateOf<BuildStudioStatus?>(null) }
    val copiedFaceState = remember { mutableStateOf<CopiedFaceParameters?>(null) }
    val faceDropperActiveState = remember(state, accountScope, gridKey) { mutableStateOf(false) }
    val copiedShapeState = remember { mutableStateOf(BuildShapeClipboard()) }
    val copiedTransformState = remember { mutableStateOf(BuildTransformClipboard()) }
    val pendingPfsOverwriteActionState = rememberSaveable { mutableStateOf<PendingPfsOverwriteAction?>(null) }
    val showOutboxQueueDialogState = rememberSaveable { mutableStateOf(false) }
    val pendingOutboxProjectState = remember { mutableStateOf<PrimforgeProject?>(null) }
    val isQueueingToOutboxState = remember { mutableStateOf(false) }
    val importedFromExternalPfsState = rememberSaveable(state) { mutableStateOf(false) }
    val gizmoModeState = rememberSaveable { mutableStateOf(GizmoMode.TRANSLATE) }
    val measurePointAState = remember(state) { mutableStateOf<Vec3?>(null) }
    val measurePointBState = remember(state) { mutableStateOf<Vec3?>(null) }
    val measureShowAvatarSilhouetteState = rememberSaveable { mutableStateOf(false) }
    val measureAvatarHeightMetersState = rememberSaveable {
        mutableFloatStateOf(ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS)
    }
    val lightingPresetState = rememberSaveable { mutableStateOf(DressingRoomLightingPreset.SOFT_STUDIO) }
    val force2DFallbackState = rememberSaveable { mutableStateOf(false) }
    val cameraStateHolder = remember(state) {
        val (initialCenter, initialRadius) = state.computeFocusTargetAndRadius(useSelectionOnly = true)
        mutableStateOf(
            BuildStudioCameraState.reset().focusOn(initialCenter, initialRadius),
        )
    }

    return remember(
        state,
        accountScope,
        gridKey,
        faceDropperActiveState,
        importedFromExternalPfsState,
        measurePointAState,
        measurePointBState,
        cameraStateHolder,
        sectionState,
    ) {
        OfflineBuildStudioScreenState(
            fallbackRetainedPbrMaterialsState = fallbackRetainedPbrMaterialsState,
            fallbackRetainedBundledAssetsState = fallbackRetainedBundledAssetsState,
            fallbackRetainedAssetsVersionState = fallbackRetainedAssetsVersionState,
            activeAssetPickerState = activeAssetPickerState,
            activeTabState = activeTabState,
            sectionState = sectionState,
            arrayGhostPreviewState = arrayGhostPreviewState,
            sitTargetGhostPreviewState = sitTargetGhostPreviewState,
            particlePreviewOverrideState = particlePreviewOverrideState,
            soundRadiusPreviewOverrideState = soundRadiusPreviewOverrideState,
            createPresetState = createPresetState,
            showWeightBreakdownState = showWeightBreakdownState,
            showBudgetControlsState = showBudgetControlsState,
            customBudgetInputState = customBudgetInputState,
            showLinearArrayState = showLinearArrayState,
            showFloorplanEditorState = showFloorplanEditorState,
            showColladaExportDialogState = showColladaExportDialogState,
            editingOfflineScriptTargetState = editingOfflineScriptTargetState,
            viewingOfflineNotecardTargetState = viewingOfflineNotecardTargetState,
            editingOfflineNotecardTargetState = editingOfflineNotecardTargetState,
            arInspectorSubjectState = arInspectorSubjectState,
            statusBannerState = statusBannerState,
            copiedFaceState = copiedFaceState,
            faceDropperActiveState = faceDropperActiveState,
            copiedShapeState = copiedShapeState,
            copiedTransformState = copiedTransformState,
            pendingPfsOverwriteActionState = pendingPfsOverwriteActionState,
            showOutboxQueueDialogState = showOutboxQueueDialogState,
            pendingOutboxProjectState = pendingOutboxProjectState,
            isQueueingToOutboxState = isQueueingToOutboxState,
            importedFromExternalPfsState = importedFromExternalPfsState,
            gizmoModeState = gizmoModeState,
            measurePointAState = measurePointAState,
            measurePointBState = measurePointBState,
            measureShowAvatarSilhouetteState = measureShowAvatarSilhouetteState,
            measureAvatarHeightMetersState = measureAvatarHeightMetersState,
            lightingPresetState = lightingPresetState,
            force2DFallbackState = force2DFallbackState,
            cameraStateHolder = cameraStateHolder,
        )
    }
}

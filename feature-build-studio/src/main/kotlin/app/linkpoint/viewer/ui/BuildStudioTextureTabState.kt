package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.util.UUID

@Stable
internal class BuildStudioTextureTabState(
    val canMutate: Boolean,
    val canEditTexture: Boolean,
    val showMissingRenderMaterialsBanner: Boolean,
    val canEditLegacyMaterial: Boolean,
    val resolvedTextureStore: LocalTextureStore?,
    val localTextureEntries: List<LocalTextureEntry>,
    val liveObject: SimObject,
    val faceCount: Int,
    val te: TextureEntry,
    val curFace: FaceAppearance,
    val curLegacyMaterial: LegacyMaterial?,
    val activeFaceAxes: FaceScaleAxes,
    val activeFaceDimensions: Pair<Float, Float>,
    private val showLocalTexturePickerState: MutableState<Boolean>,
    private val sceneVersionState: MutableLongState,
    private val faceIdxState: MutableIntState,
    private val textureModeState: MutableState<TextureEditMode>,
    private val legacyChannelState: MutableState<LegacyMaterialChannel>,
    private val syncMaterialsState: MutableState<Boolean>,
    private val legacyMaterialInFlightState: MutableState<Boolean>,
    private val texUuidStrState: MutableState<String>,
    private val pickedLegacyTexNameState: MutableState<String?>,
    private val showLegacyManualUuidState: MutableState<Boolean>,
    private val legacyTexUuidErrorState: MutableState<String?>,
    private val repUState: MutableState<String>,
    private val repVState: MutableState<String>,
    private val repUErrorState: MutableState<String?>,
    private val repVErrorState: MutableState<String?>,
    private val diffuseRpmInputState: MutableState<String>,
    private val diffuseRpmErrorState: MutableState<String?>,
    private val offUState: MutableFloatState,
    private val offVState: MutableFloatState,
    private val rotationDegState: MutableFloatState,
    private val livePreviewEnabledState: MutableState<Boolean>,
    private val diffuseNumericExpandedState: MutableState<Boolean>,
    private val isDiffuseUvGestureActiveState: MutableState<Boolean>,
    private val livePreviewRevisionState: MutableIntState,
    private val livePreviewBaselineSnapshotState: MutableState<BuildTextureSnapshot?>,
    private val livePreviewCommittedDuringGestureState: MutableState<Boolean>,
    private val glowState: MutableFloatState,
    private val fullbrightState: MutableState<Boolean>,
    private val texGenState: MutableIntState,
    private val shininessState: MutableIntState,
    private val bumpinessState: MutableIntState,
    private val tintRState: MutableFloatState,
    private val tintGState: MutableFloatState,
    private val tintBState: MutableFloatState,
    private val alphaState: MutableFloatState,
    private val diffuseAlphaModeState: MutableState<LegacyAlphaMode>,
    private val alphaMaskCutoffState: MutableIntState,
    private val normMapUuidStrState: MutableState<String>,
    private val pickedNormMapNameState: MutableState<String?>,
    private val showNormManualUuidState: MutableState<Boolean>,
    private val normMapUuidErrorState: MutableState<String?>,
    private val normRepUState: MutableState<String>,
    private val normRepVState: MutableState<String>,
    private val normRepUErrorState: MutableState<String?>,
    private val normRepVErrorState: MutableState<String?>,
    private val normOffUState: MutableFloatState,
    private val normOffVState: MutableFloatState,
    private val normRotDegState: MutableFloatState,
    private val specMapUuidStrState: MutableState<String>,
    private val pickedSpecMapNameState: MutableState<String?>,
    private val showSpecManualUuidState: MutableState<Boolean>,
    private val specMapUuidErrorState: MutableState<String?>,
    private val specRepUState: MutableState<String>,
    private val specRepVState: MutableState<String>,
    private val specRepUErrorState: MutableState<String?>,
    private val specRepVErrorState: MutableState<String?>,
    private val specOffUState: MutableFloatState,
    private val specOffVState: MutableFloatState,
    private val specRotDegState: MutableFloatState,
    private val glossinessState: MutableIntState,
    private val envIntensityState: MutableIntState,
    private val specRState: MutableFloatState,
    private val specGState: MutableFloatState,
    private val specBState: MutableFloatState,
    private val hasBufferedMediaEditsState: MutableState<Boolean>,
    private val selectedSwatchIdState: MutableState<UUID?>,
    private val swatchChannelsState: MutableState<MaterialSwatchApplyChannels>,
    private val swatchApplyInFlightState: MutableState<Boolean>,
    private val showClearUnpinnedConfirmState: MutableState<Boolean>,
    private val swatchInlineUndoState: MutableState<Pair<String, () -> Unit>?>,
    private val swatchUndoJobState: MutableState<Job?>,
) {
    var showLocalTexturePicker by showLocalTexturePickerState
    var sceneVersion by sceneVersionState
    var faceIdx by faceIdxState
    var textureMode by textureModeState
    var legacyChannel by legacyChannelState
    var syncMaterials by syncMaterialsState
    var legacyMaterialInFlight by legacyMaterialInFlightState

    val isMaterialUvSyncActive: Boolean
        get() = syncMaterials && canEditTexture && canEditLegacyMaterial
    var texUuidStr by texUuidStrState
    var pickedLegacyTexName by pickedLegacyTexNameState
    var showLegacyManualUuid by showLegacyManualUuidState
    var legacyTexUuidError by legacyTexUuidErrorState
    var repU by repUState
    var repV by repVState
    var repUError by repUErrorState
    var repVError by repVErrorState
    var diffuseRpmInput by diffuseRpmInputState
    var diffuseRpmError by diffuseRpmErrorState
    var offU by offUState
    var offV by offVState
    var rotationDeg by rotationDegState
    var livePreviewEnabled by livePreviewEnabledState
    var diffuseNumericExpanded by diffuseNumericExpandedState
    var isDiffuseUvGestureActive by isDiffuseUvGestureActiveState
    var livePreviewRevision by livePreviewRevisionState
    var livePreviewBaselineSnapshot by livePreviewBaselineSnapshotState
    var livePreviewCommittedDuringGesture by livePreviewCommittedDuringGestureState
    var glow by glowState
    var fullbright by fullbrightState
    var texGen by texGenState
    var shininess by shininessState
    var bumpiness by bumpinessState
    var tintR by tintRState
    var tintG by tintGState
    var tintB by tintBState
    var alpha by alphaState
    var diffuseAlphaMode by diffuseAlphaModeState
    var alphaMaskCutoff by alphaMaskCutoffState
    var normMapUuidStr by normMapUuidStrState
    var pickedNormMapName by pickedNormMapNameState
    var showNormManualUuid by showNormManualUuidState
    var normMapUuidError by normMapUuidErrorState
    var normRepU by normRepUState
    var normRepV by normRepVState
    var normRepUError by normRepUErrorState
    var normRepVError by normRepVErrorState
    var normOffU by normOffUState
    var normOffV by normOffVState
    var normRotDeg by normRotDegState
    var specMapUuidStr by specMapUuidStrState
    var pickedSpecMapName by pickedSpecMapNameState
    var showSpecManualUuid by showSpecManualUuidState
    var specMapUuidError by specMapUuidErrorState
    var specRepU by specRepUState
    var specRepV by specRepVState
    var specRepUError by specRepUErrorState
    var specRepVError by specRepVErrorState
    var specOffU by specOffUState
    var specOffV by specOffVState
    var specRotDeg by specRotDegState
    var glossiness by glossinessState
    var envIntensity by envIntensityState
    var specR by specRState
    var specG by specGState
    var specB by specBState
    var hasBufferedMediaEdits by hasBufferedMediaEditsState
    var selectedSwatchId by selectedSwatchIdState
    var swatchChannels by swatchChannelsState
    var swatchApplyInFlight by swatchApplyInFlightState
    var showClearUnpinnedConfirm by showClearUnpinnedConfirmState
    var swatchInlineUndo by swatchInlineUndoState
    var swatchUndoJob by swatchUndoJobState

    fun applyPastedFace(pasted: FaceAppearance) {
        texUuidStr = pasted.textureId.toString()
        pickedLegacyTexName = null
        legacyTexUuidError = null
        repU = LocaleFormatters.formatDecimal(pasted.repeatU, decimals = 2)
        repV = LocaleFormatters.formatDecimal(pasted.repeatV, decimals = 2)
        repUError = null
        repVError = null
        offU = pasted.offsetU
        offV = pasted.offsetV
        rotationDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(pasted.rotation)
        glow = pasted.glow
        fullbright = pasted.fullbright
        tintR = pasted.color.getOrNull(0) ?: 1f
        tintG = pasted.color.getOrNull(1) ?: 1f
        tintB = pasted.color.getOrNull(2) ?: 1f
        alpha = pasted.color.getOrNull(3) ?: 1f
        texGen = pasted.texGen
        shininess = pasted.shininess
        bumpiness = pasted.bumpiness
        if (isMaterialUvSyncActive) {
            syncNormalUvWithDiffuse()
            syncSpecularUvWithDiffuse()
        }
    }

    fun setSyncMaterialsEnabled(enabled: Boolean) {
        val next = enabled && canEditTexture && canEditLegacyMaterial
        syncMaterials = next
        if (next) {
            syncNormalUvWithDiffuse()
            syncSpecularUvWithDiffuse()
        }
    }

    fun updateDiffuseRepU(value: String) {
        repU = value
        repUError = null
        if (isMaterialUvSyncActive) {
            normRepU = value
            normRepUError = null
            specRepU = value
            specRepUError = null
        }
    }

    fun updateDiffuseRepV(value: String) {
        repV = value
        repVError = null
        if (isMaterialUvSyncActive) {
            normRepV = value
            normRepVError = null
            specRepV = value
            specRepVError = null
        }
    }

    fun updateDiffuseRepeats(repeatU: String, repeatV: String) {
        repU = repeatU
        repV = repeatV
        repUError = null
        repVError = null
        if (isMaterialUvSyncActive) {
            normRepU = repeatU
            normRepV = repeatV
            normRepUError = null
            normRepVError = null
            specRepU = repeatU
            specRepV = repeatV
            specRepUError = null
            specRepVError = null
        }
    }

    fun updateDiffuseOffU(value: Float) {
        offU = value
        if (isMaterialUvSyncActive) {
            normOffU = value
            specOffU = value
        }
    }

    fun updateDiffuseOffV(value: Float) {
        offV = value
        if (isMaterialUvSyncActive) {
            normOffV = value
            specOffV = value
        }
    }

    fun updateDiffuseRotationDeg(value: Float) {
        rotationDeg = value
        if (isMaterialUvSyncActive) {
            normRotDeg = value
            specRotDeg = value
        }
    }

    fun updateDiffuseUvTransform(
        repeatU: String,
        repeatV: String,
        offsetU: Float,
        offsetV: Float,
        rotationDeg: Float,
    ) {
        repU = repeatU
        repV = repeatV
        repUError = null
        repVError = null
        offU = offsetU
        offV = offsetV
        this.rotationDeg = rotationDeg
        if (isMaterialUvSyncActive) {
            syncNormalUvWithDiffuse()
            syncSpecularUvWithDiffuse()
        }
    }

    fun updateNormalRepU(value: String) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRepU(value)
        } else {
            normRepU = value
            normRepUError = null
        }
    }

    fun updateNormalRepV(value: String) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRepV(value)
        } else {
            normRepV = value
            normRepVError = null
        }
    }

    fun updateNormalRepeats(repeatU: String, repeatV: String) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRepeats(repeatU, repeatV)
        } else {
            normRepU = repeatU
            normRepV = repeatV
            normRepUError = null
            normRepVError = null
        }
    }

    fun updateNormalOffU(value: Float) {
        if (isMaterialUvSyncActive) {
            updateDiffuseOffU(value)
        } else {
            normOffU = value
        }
    }

    fun updateNormalOffV(value: Float) {
        if (isMaterialUvSyncActive) {
            updateDiffuseOffV(value)
        } else {
            normOffV = value
        }
    }

    fun updateNormalRotationDeg(value: Float) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRotationDeg(value)
        } else {
            normRotDeg = value
        }
    }

    fun updateSpecularRepU(value: String) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRepU(value)
        } else {
            specRepU = value
            specRepUError = null
        }
    }

    fun updateSpecularRepV(value: String) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRepV(value)
        } else {
            specRepV = value
            specRepVError = null
        }
    }

    fun updateSpecularRepeats(repeatU: String, repeatV: String) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRepeats(repeatU, repeatV)
        } else {
            specRepU = repeatU
            specRepV = repeatV
            specRepUError = null
            specRepVError = null
        }
    }

    fun updateSpecularOffU(value: Float) {
        if (isMaterialUvSyncActive) {
            updateDiffuseOffU(value)
        } else {
            specOffU = value
        }
    }

    fun updateSpecularOffV(value: Float) {
        if (isMaterialUvSyncActive) {
            updateDiffuseOffV(value)
        } else {
            specOffV = value
        }
    }

    fun updateSpecularRotationDeg(value: Float) {
        if (isMaterialUvSyncActive) {
            updateDiffuseRotationDeg(value)
        } else {
            specRotDeg = value
        }
    }

    fun syncNormalUvWithDiffuse() {
        normRepU = repU
        normRepV = repV
        normRepUError = null
        normRepVError = null
        normOffU = offU
        normOffV = offV
        normRotDeg = rotationDeg
    }

    fun syncSpecularUvWithDiffuse() {
        specRepU = repU
        specRepV = repV
        specRepUError = null
        specRepVError = null
        specOffU = offU
        specOffV = offV
        specRotDeg = rotationDeg
    }

    fun clearLivePreviewPending() {
        livePreviewRevision = 0
        livePreviewBaselineSnapshot = null
        livePreviewCommittedDuringGesture = false
    }
}

@Composable
internal fun rememberBuildStudioTextureTabState(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    isTextureTabActive: Boolean,
    initialFaceIndex: Int,
    extendedFields: BuildStudioExtendedFields,
    historyRevision: Int,
    capabilities: Map<String, String>,
    canModifyObject: Boolean,
    materialEnv: BuildMaterialEnvironment,
    localTextureEntriesOverride: List<LocalTextureEntry>,
    swatchSession: BuildStudioMaterialSwatchSession,
    onFaceIndexChange: (Int) -> Unit,
    onBufferedEditsDirtyChange: (Boolean) -> Unit,
    onBufferedMediaDirtyChange: ((Boolean) -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: (() -> Unit)?,
    resetRevision: Int,
): BuildStudioTextureTabState {
    val canMutate = backend.canMutate
    val canEditTexture = canMutate && canModifyObject
    val hasRenderMaterialsCap = remember(capabilities) {
        BuildStudioTextureLogic.hasRenderMaterialsCapability(capabilities)
    }
    val showMissingRenderMaterialsBanner = backend.isLiveSession && !hasRenderMaterialsCap
    val canEditLegacyMaterial = canEditTexture && (!backend.isLiveSession || hasRenderMaterialsCap)
    val resolvedTextureStore = materialEnv.localTextureStore
    val studioLocalEntries = if (resolvedTextureStore != null) {
        resolvedTextureStore.activeEntries.collectAsStateWithLifecycle().value
    } else {
        emptyList()
    }
    LaunchedEffect(resolvedTextureStore) {
        (resolvedTextureStore as? StudioLocalAssetStore)?.ensureLoadedAsync()
    }
    val sessionEntriesFlow = materialEnv.sessionLocalTextureEntries
    val sessionLocalEntries = if (sessionEntriesFlow != null) {
        sessionEntriesFlow.collectAsStateWithLifecycle().value
    } else {
        emptyList()
    }
    val localTextureEntries = remember(studioLocalEntries, sessionLocalEntries, localTextureEntriesOverride) {
        val merged = LinkedHashMap<UUID, LocalTextureEntry>(
            studioLocalEntries.size + sessionLocalEntries.size + localTextureEntriesOverride.size,
        )
        for (entry in studioLocalEntries) merged[entry.id] = entry
        for (entry in sessionLocalEntries) merged.putIfAbsent(entry.id, entry)
        for (entry in localTextureEntriesOverride) merged.putIfAbsent(entry.id, entry)
        merged.values.toList()
    }
    val showLocalTexturePickerState = rememberSaveable { mutableStateOf(false) }
    val sceneVersionState = remember(selectedObject.localId) { mutableLongStateOf(backend.sceneVersion) }
    LaunchedEffect(selectedObject.localId, isTextureTabActive) {
        while (isTextureTabActive) {
            val currentVersion = backend.sceneVersion
            if (currentVersion != sceneVersionState.longValue) {
                sceneVersionState.longValue = currentVersion
            }
            delay(250L)
        }
    }
    val liveObject =
        remember(selectedObject, sceneVersionState.longValue) {
            backend.getObject(selectedObject.localId) ?: selectedObject
        }
    val faceCount =
        remember(
            liveObject.localId,
            liveObject.params,
            liveObject.sculpt,
            liveObject.materialIds,
            liveObject.textures,
            sceneVersionState.longValue,
            materialEnv,
        ) {
            val meshFaces =
                liveObject.sculpt
                    ?.takeIf { it.kind == SculptKind.MESH }
                    ?.let { materialEnv.peekMeshFaceCount(it.assetId) }
            liveObject.resolvedFaceCount(meshFaces)
        }
    val te = remember(extendedFields.textureSnapshot) {
        extendedFields.textureSnapshot.toTextureEntry()
    }
    val currentOnFaceIndexChange by rememberUpdatedState(onFaceIndexChange)
    val faceIdxState = rememberSaveable(
        liveObject.localId,
        initialFaceIndex,
    ) { mutableIntStateOf(initialFaceIndex) }
    LaunchedEffect(liveObject.localId, faceCount) {
        if (faceIdxState.intValue >= faceCount) {
            faceIdxState.intValue = -1
            currentOnFaceIndexChange(-1)
        }
    }
    val textureModeState = remember(liveObject.localId) { mutableStateOf(TextureEditMode.LEGACY) }
    val legacyChannelState = remember(liveObject.localId) { mutableStateOf(LegacyMaterialChannel.DIFFUSE) }
    val syncMaterialsState = rememberSaveable(liveObject.localId) { mutableStateOf(false) }
    val legacyMaterialInFlightState = remember(liveObject.localId) { mutableStateOf(false) }
    val curFace =
        remember(liveObject.localId, faceIdxState.intValue, te) {
            if (faceIdxState.intValue < 0) te.default else te.face(faceIdxState.intValue)
        }
    val curLegacyMaterial =
        remember(
            liveObject.localId,
            faceIdxState.intValue,
            te,
            sceneVersionState.longValue,
            extendedFields.legacyMaterialSnapshot,
            materialEnv,
        ) {
            BuildStudioTextureLogic.resolveInspectionLegacyMaterial(
                localMaterials = backend.scene.localLegacyMaterialsFor(liveObject.localId),
                snapshotFaces = extendedFields.legacyMaterialSnapshot.faces,
                te = te,
                faceIdx = faceIdxState.intValue,
                legacyMaterialLookup = materialEnv::peekLegacyMaterial,
            )
        }
    LaunchedEffect(curFace.materialId, materialEnv) {
        val matId = curFace.materialId.takeUnless { it == FaceAppearance.NULL_ID } ?: return@LaunchedEffect
        materialEnv.requestLegacyMaterial(matId)
    }

    val faceIdx = faceIdxState.intValue
    val texUuidStrState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf(curFace.textureId.toString())
    }
    val pickedLegacyTexNameState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val showLegacyManualUuidState = remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    val legacyTexUuidErrorState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val repUState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curFace.repeatU, decimals = 2))
    }
    val repVState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curFace.repeatV, decimals = 2))
    }
    val repUErrorState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf<String?>(null) }
    val repVErrorState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf<String?>(null) }
    val activeFaceIdx = if (faceIdx < 0) 0 else faceIdx
    val activeFaceAxes = remember(liveObject.params, activeFaceIdx, liveObject.sculpt, liveObject.isFoliage) {
        BuildStudioTextureLogic.resolveFaceScaleAxes(
            params = liveObject.params,
            faceIndex = activeFaceIdx,
            sculpt = liveObject.sculpt,
            isFoliage = liveObject.isFoliage,
        )
    }
    val activeFaceDimensions = remember(liveObject.scale, activeFaceAxes) {
        activeFaceAxes.dimensions(liveObject.scale)
    }
    val diffuseRpmInputState = remember(
        faceIdx,
        liveObject.localId,
        liveObject.scale,
        liveObject.params,
        historyRevision,
        resetRevision,
    ) {
        mutableStateOf(
            LocaleFormatters.formatDecimal(
                BuildStudioTextureLogic.estimateRepeatsPerMeter(
                    repeatU = curFace.repeatU,
                    scale = liveObject.scale,
                    axes = activeFaceAxes,
                ),
                decimals = 2,
            ),
        )
    }
    val diffuseRpmErrorState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val offUState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableFloatStateOf(curFace.offsetU) }
    val offVState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableFloatStateOf(curFace.offsetV) }
    val rotationDegState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(BuildStudioTextureLogic.radiansToNormalizedDegrees(curFace.rotation))
    }
    val livePreviewEnabledState = remember(faceIdx, liveObject.localId) { mutableStateOf(true) }
    val diffuseNumericExpandedState = remember(faceIdx, liveObject.localId) { mutableStateOf(true) }
    val isDiffuseUvGestureActiveState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf(false) }
    val livePreviewRevisionState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(0) }
    val livePreviewBaselineSnapshotState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf<BuildTextureSnapshot?>(null)
    }
    val livePreviewCommittedDuringGestureState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf(false)
    }
    val glowState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableFloatStateOf(curFace.glow) }
    val fullbrightState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf(curFace.fullbright) }
    val texGenState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(curFace.texGen) }
    val shininessState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(curFace.shininess) }
    val bumpinessState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(curFace.bumpiness) }
    val tintRState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(0) ?: 1f)
    }
    val tintGState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(1) ?: 1f)
    }
    val tintBState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(2) ?: 1f)
    }
    val alphaState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(3) ?: 1f)
    }

    val diffuseAlphaModeState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(curLegacyMaterial?.diffuseAlphaMode ?: LegacyAlphaMode.BLEND)
    }
    val alphaMaskCutoffState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableIntStateOf(curLegacyMaterial?.alphaMaskCutoff ?: 0)
    }
    val normMapUuidStrState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(curLegacyMaterial?.normMap?.toString().orEmpty())
    }
    val pickedNormMapNameState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val showNormManualUuidState = remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    val normMapUuidErrorState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val normRepUState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.normTransform?.scaleU ?: 1f, decimals = 2))
    }
    val normRepVState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.normTransform?.scaleV ?: 1f, decimals = 2))
    }
    val normRepUErrorState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val normRepVErrorState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val normOffUState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.normTransform?.offsetU ?: 0f)
    }
    val normOffVState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.normTransform?.offsetV ?: 0f)
    }
    val normRotDegState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(
            BuildStudioTextureLogic.radiansToNormalizedDegrees(curLegacyMaterial?.normTransform?.rotation ?: 0f),
        )
    }
    val specMapUuidStrState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(curLegacyMaterial?.specMap?.toString().orEmpty())
    }
    val pickedSpecMapNameState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val showSpecManualUuidState = remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    val specMapUuidErrorState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val specRepUState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.specTransform?.scaleU ?: 1f, decimals = 2))
    }
    val specRepVState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.specTransform?.scaleV ?: 1f, decimals = 2))
    }
    val specRepUErrorState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val specRepVErrorState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    val specOffUState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specTransform?.offsetU ?: 0f)
    }
    val specOffVState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specTransform?.offsetV ?: 0f)
    }
    val specRotDegState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(
            BuildStudioTextureLogic.radiansToNormalizedDegrees(curLegacyMaterial?.specTransform?.rotation ?: 0f),
        )
    }
    val glossinessState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableIntStateOf(curLegacyMaterial?.specExp ?: LegacyMaterial.DEFAULT_SPEC_EXP)
    }
    val envIntensityState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableIntStateOf(curLegacyMaterial?.envIntensity ?: LegacyMaterial.DEFAULT_ENV_INTENSITY)
    }
    val specRState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specColorR ?: 1f)
    }
    val specGState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specColorG ?: 1f)
    }
    val specBState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specColorB ?: 1f)
    }
    val hasBufferedMediaEditsState = remember(liveObject.localId) { mutableStateOf(false) }
    val selectedSwatchIdState = remember(swatchSession) { mutableStateOf<UUID?>(null) }
    val swatchChannelsState = remember { mutableStateOf(MaterialSwatchApplyChannels()) }
    val swatchApplyInFlightState = remember(liveObject.localId) { mutableStateOf(false) }
    val showClearUnpinnedConfirmState = remember(swatchSession) { mutableStateOf(false) }
    val swatchInlineUndoState = remember(swatchSession) { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val swatchUndoJobState = remember(swatchSession) { mutableStateOf<Job?>(null) }

    val state = remember(
        canMutate,
        canEditTexture,
        showMissingRenderMaterialsBanner,
        canEditLegacyMaterial,
        resolvedTextureStore,
        localTextureEntries,
        liveObject,
        faceCount,
        te,
        curFace,
        curLegacyMaterial,
        activeFaceAxes,
        activeFaceDimensions,
        showLocalTexturePickerState,
        sceneVersionState,
        faceIdxState,
        textureModeState,
        legacyChannelState,
        syncMaterialsState,
        legacyMaterialInFlightState,
        texUuidStrState,
        pickedLegacyTexNameState,
        showLegacyManualUuidState,
        legacyTexUuidErrorState,
        repUState,
        repVState,
        repUErrorState,
        repVErrorState,
        diffuseRpmInputState,
        diffuseRpmErrorState,
        offUState,
        offVState,
        rotationDegState,
        livePreviewEnabledState,
        diffuseNumericExpandedState,
        isDiffuseUvGestureActiveState,
        livePreviewRevisionState,
        livePreviewBaselineSnapshotState,
        livePreviewCommittedDuringGestureState,
        glowState,
        fullbrightState,
        texGenState,
        shininessState,
        bumpinessState,
        tintRState,
        tintGState,
        tintBState,
        alphaState,
        diffuseAlphaModeState,
        alphaMaskCutoffState,
        normMapUuidStrState,
        pickedNormMapNameState,
        showNormManualUuidState,
        normMapUuidErrorState,
        normRepUState,
        normRepVState,
        normRepUErrorState,
        normRepVErrorState,
        normOffUState,
        normOffVState,
        normRotDegState,
        specMapUuidStrState,
        pickedSpecMapNameState,
        showSpecManualUuidState,
        specMapUuidErrorState,
        specRepUState,
        specRepVState,
        specRepUErrorState,
        specRepVErrorState,
        specOffUState,
        specOffVState,
        specRotDegState,
        glossinessState,
        envIntensityState,
        specRState,
        specGState,
        specBState,
        hasBufferedMediaEditsState,
        selectedSwatchIdState,
        swatchChannelsState,
        swatchApplyInFlightState,
        showClearUnpinnedConfirmState,
        swatchInlineUndoState,
        swatchUndoJobState,
    ) {
        BuildStudioTextureTabState(
            canMutate = canMutate,
            canEditTexture = canEditTexture,
            showMissingRenderMaterialsBanner = showMissingRenderMaterialsBanner,
            canEditLegacyMaterial = canEditLegacyMaterial,
            resolvedTextureStore = resolvedTextureStore,
            localTextureEntries = localTextureEntries,
            liveObject = liveObject,
            faceCount = faceCount,
            te = te,
            curFace = curFace,
            curLegacyMaterial = curLegacyMaterial,
            activeFaceAxes = activeFaceAxes,
            activeFaceDimensions = activeFaceDimensions,
            showLocalTexturePickerState = showLocalTexturePickerState,
            sceneVersionState = sceneVersionState,
            faceIdxState = faceIdxState,
            textureModeState = textureModeState,
            legacyChannelState = legacyChannelState,
            syncMaterialsState = syncMaterialsState,
            legacyMaterialInFlightState = legacyMaterialInFlightState,
            texUuidStrState = texUuidStrState,
            pickedLegacyTexNameState = pickedLegacyTexNameState,
            showLegacyManualUuidState = showLegacyManualUuidState,
            legacyTexUuidErrorState = legacyTexUuidErrorState,
            repUState = repUState,
            repVState = repVState,
            repUErrorState = repUErrorState,
            repVErrorState = repVErrorState,
            diffuseRpmInputState = diffuseRpmInputState,
            diffuseRpmErrorState = diffuseRpmErrorState,
            offUState = offUState,
            offVState = offVState,
            rotationDegState = rotationDegState,
            livePreviewEnabledState = livePreviewEnabledState,
            diffuseNumericExpandedState = diffuseNumericExpandedState,
            isDiffuseUvGestureActiveState = isDiffuseUvGestureActiveState,
            livePreviewRevisionState = livePreviewRevisionState,
            livePreviewBaselineSnapshotState = livePreviewBaselineSnapshotState,
            livePreviewCommittedDuringGestureState = livePreviewCommittedDuringGestureState,
            glowState = glowState,
            fullbrightState = fullbrightState,
            texGenState = texGenState,
            shininessState = shininessState,
            bumpinessState = bumpinessState,
            tintRState = tintRState,
            tintGState = tintGState,
            tintBState = tintBState,
            alphaState = alphaState,
            diffuseAlphaModeState = diffuseAlphaModeState,
            alphaMaskCutoffState = alphaMaskCutoffState,
            normMapUuidStrState = normMapUuidStrState,
            pickedNormMapNameState = pickedNormMapNameState,
            showNormManualUuidState = showNormManualUuidState,
            normMapUuidErrorState = normMapUuidErrorState,
            normRepUState = normRepUState,
            normRepVState = normRepVState,
            normRepUErrorState = normRepUErrorState,
            normRepVErrorState = normRepVErrorState,
            normOffUState = normOffUState,
            normOffVState = normOffVState,
            normRotDegState = normRotDegState,
            specMapUuidStrState = specMapUuidStrState,
            pickedSpecMapNameState = pickedSpecMapNameState,
            showSpecManualUuidState = showSpecManualUuidState,
            specMapUuidErrorState = specMapUuidErrorState,
            specRepUState = specRepUState,
            specRepVState = specRepVState,
            specRepUErrorState = specRepUErrorState,
            specRepVErrorState = specRepVErrorState,
            specOffUState = specOffUState,
            specOffVState = specOffVState,
            specRotDegState = specRotDegState,
            glossinessState = glossinessState,
            envIntensityState = envIntensityState,
            specRState = specRState,
            specGState = specGState,
            specBState = specBState,
            hasBufferedMediaEditsState = hasBufferedMediaEditsState,
            selectedSwatchIdState = selectedSwatchIdState,
            swatchChannelsState = swatchChannelsState,
            swatchApplyInFlightState = swatchApplyInFlightState,
            showClearUnpinnedConfirmState = showClearUnpinnedConfirmState,
            swatchInlineUndoState = swatchInlineUndoState,
            swatchUndoJobState = swatchUndoJobState,
        )
    }

    BuildStudioTextureTabEffects(
        state = state,
        backend = backend,
        extendedFields = extendedFields,
        historyRevision = historyRevision,
        resetRevision = resetRevision,
        onBufferedEditsDirtyChange = onBufferedEditsDirtyChange,
        onBufferedMediaDirtyChange = onBufferedMediaDirtyChange,
        onRecordTextureEdit = onRecordTextureEdit,
        onStatus = onStatus,
        onSceneVersionRefresh = onSceneVersionRefresh,
    )

    return state
}

@Composable
private fun BuildStudioTextureTabEffects(
    state: BuildStudioTextureTabState,
    backend: BuildMutationBackend,
    extendedFields: BuildStudioExtendedFields,
    historyRevision: Int,
    resetRevision: Int,
    onBufferedEditsDirtyChange: (Boolean) -> Unit,
    onBufferedMediaDirtyChange: ((Boolean) -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: (() -> Unit)?,
) {
    val hasBufferedLegacyEdits = hasBufferedLegacyTextureOrMaterialEdits(
        baselineFace = state.curFace,
        baselineMaterial = state.curLegacyMaterial,
        texUuidStr = state.texUuidStr,
        repU = state.repU,
        repV = state.repV,
        offU = state.offU,
        offV = state.offV,
        rotationDeg = state.rotationDeg,
        glow = state.glow,
        fullbright = state.fullbright,
        texGen = state.texGen,
        shininess = state.shininess,
        bumpiness = state.bumpiness,
        tintR = state.tintR,
        tintG = state.tintG,
        tintB = state.tintB,
        alpha = state.alpha,
        diffuseAlphaMode = state.diffuseAlphaMode,
        alphaMaskCutoff = state.alphaMaskCutoff,
        normMapUuidStr = state.normMapUuidStr,
        normRepU = state.normRepU,
        normRepV = state.normRepV,
        normOffU = state.normOffU,
        normOffV = state.normOffV,
        normRotDeg = state.normRotDeg,
        specMapUuidStr = state.specMapUuidStr,
        specRepU = state.specRepU,
        specRepV = state.specRepV,
        specOffU = state.specOffU,
        specOffV = state.specOffV,
        specRotDeg = state.specRotDeg,
        glossiness = state.glossiness,
        envIntensity = state.envIntensity,
        specR = state.specR,
        specG = state.specG,
        specB = state.specB,
    )
    val reportedTextureDirty = if (onBufferedMediaDirtyChange == null) {
        hasBufferedLegacyEdits || state.hasBufferedMediaEdits
    } else {
        hasBufferedLegacyEdits
    }
    LaunchedEffect(reportedTextureDirty) {
        onBufferedEditsDirtyChange(reportedTextureDirty)
    }
    DisposableEffect(state.liveObject.localId) {
        onDispose {
            onBufferedEditsDirtyChange(false)
            onBufferedMediaDirtyChange?.invoke(false)
        }
    }
    val currentOnRecordTextureEdit by rememberUpdatedState(onRecordTextureEdit)
    LaunchedEffect(
        state.livePreviewRevision,
        state.livePreviewEnabled,
        state.canEditTexture,
        state.faceIdx,
        state.liveObject.localId,
        historyRevision,
        resetRevision,
    ) {
        if (state.livePreviewRevision == 0 || !state.livePreviewEnabled || !state.canEditTexture) return@LaunchedEffect
        delay(BuildStudioTextureLogic.UV_LIVE_PREVIEW_DEBOUNCE_MS)
        val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr) ?: return@LaunchedEffect
        val parsedRepU = LocaleFormatters.parseDecimalFloat(state.repU) ?: return@LaunchedEffect
        val parsedRepV = LocaleFormatters.parseDecimalFloat(state.repV) ?: return@LaunchedEffect
        val updatedTe = buildUpdatedLegacyTextureEntry(
            te = state.te,
            faceIdx = state.faceIdx,
            curFace = state.curFace,
            textureId = parsedTex,
            color = floatArrayOf(state.tintR, state.tintG, state.tintB, state.alpha),
            repeatU = parsedRepU,
            repeatV = parsedRepV,
            glow = state.glow,
            offsetU = state.offU,
            offsetV = state.offV,
            rotationDeg = state.rotationDeg,
            fullbright = state.fullbright,
            bumpiness = state.bumpiness,
            shininess = state.shininess,
            texGen = state.texGen,
        )
        if (updatedTe != state.te) {
            val ok = backend.updateObjectTextureEntry(state.liveObject.localId, updatedTe) { onStatus(it, true) }
            if (ok) {
                val nextSnap = BuildTextureSnapshot.from(updatedTe)
                extendedFields.textureSnapshot = nextSnap
                state.sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
                if (!state.isDiffuseUvGestureActive) {
                    val baseline = state.livePreviewBaselineSnapshot
                    state.livePreviewBaselineSnapshot = null
                    state.livePreviewCommittedDuringGesture = false
                    if (baseline != null && baseline != nextSnap) {
                        currentOnRecordTextureEdit(baseline, nextSnap)
                    }
                } else {
                    state.livePreviewCommittedDuringGesture = true
                }
            }
        }
    }
    LaunchedEffect(state.isDiffuseUvGestureActive) {
        if (!state.isDiffuseUvGestureActive && state.livePreviewCommittedDuringGesture) {
            val baseline = state.livePreviewBaselineSnapshot
            val currentSnap = extendedFields.textureSnapshot
            state.livePreviewBaselineSnapshot = null
            state.livePreviewCommittedDuringGesture = false
            if (baseline != null && baseline != currentSnap) {
                currentOnRecordTextureEdit(baseline, currentSnap)
            }
        }
    }
    DisposableEffect(state.liveObject.localId, state.faceIdx, historyRevision, resetRevision) {
        onDispose {
            if (state.livePreviewCommittedDuringGesture) {
                val baseline = state.livePreviewBaselineSnapshot
                val currentSnap = extendedFields.textureSnapshot
                state.livePreviewBaselineSnapshot = null
                state.livePreviewCommittedDuringGesture = false
                if (baseline != null && baseline != currentSnap) {
                    currentOnRecordTextureEdit(baseline, currentSnap)
                }
            }
        }
    }
}

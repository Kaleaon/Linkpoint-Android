package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalInsideModalWindow
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun BuildStudioTextureTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    effectiveSelectedIds: List<Long>,
    isTextureTabActive: Boolean,
    initialFaceIndex: Int,
    extendedFields: BuildStudioExtendedFields,
    historyRevision: Int,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    capabilities: Map<String, String>,
    assetDisplayNames: Map<UUID, String>,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        prevTex: BuildTextureSnapshot,
        nextTex: BuildTextureSnapshot,
        prevMat: BuildLegacyMaterialSnapshot,
        nextMat: BuildLegacyMaterialSnapshot,
    ) -> Unit = { _, _, _, _ -> },
    onRecordPbrMaterialEdit: (
        prevTex: BuildTextureSnapshot,
        nextTex: BuildTextureSnapshot,
        prevLegacy: BuildLegacyMaterialSnapshot,
        nextLegacy: BuildLegacyMaterialSnapshot,
        prevPbr: BuildPbrMaterialSnapshot,
        nextPbr: BuildPbrMaterialSnapshot,
    ) -> Unit = { _, _, _, _, _, _ -> },
    onStartFaceDropper: (() -> Unit)? = null,
    onStatus: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    materialEnv: BuildMaterialEnvironment = BuildMaterialEnvironment.Offline(),
    colorSampler: BuildStudioColorSamplerState? = null,
    localTextureEntriesOverride: List<app.linkpoint.core.image.LocalTextureEntry> = emptyList(),
    onSceneVersionRefresh: (() -> Unit)? = null,
    swatchSession: BuildStudioMaterialSwatchSession = remember(backend) { BuildStudioMaterialSwatchSession() },
    onFaceIndexChange: (Int) -> Unit = {},
    onBufferedEditsDirtyChange: (Boolean) -> Unit = {},
    onBufferedMediaDirtyChange: ((Boolean) -> Unit)? = null,
    onGuardAction: ((() -> Unit) -> Unit) = { it() },
    resetRevision: Int = 0,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    val scope = rememberCoroutineScope()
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
        val merged = LinkedHashMap<UUID, app.linkpoint.core.image.LocalTextureEntry>(
            studioLocalEntries.size + sessionLocalEntries.size + localTextureEntriesOverride.size,
        )
        for (entry in studioLocalEntries) merged[entry.id] = entry
        for (entry in sessionLocalEntries) merged.putIfAbsent(entry.id, entry)
        for (entry in localTextureEntriesOverride) merged.putIfAbsent(entry.id, entry)
        merged.values.toList()
    }
    var showLocalTexturePicker by rememberSaveable { mutableStateOf(false) }
    var sceneVersion by remember(selectedObject.localId) { mutableLongStateOf(backend.sceneVersion) }
    LaunchedEffect(selectedObject.localId, isTextureTabActive) {
        while (isTextureTabActive) {
            val currentVersion = backend.sceneVersion
            if (currentVersion != sceneVersion) {
                sceneVersion = currentVersion
            }
            delay(250L)
        }
    }
    val liveObject =
        remember(selectedObject, sceneVersion) {
            backend.getObject(selectedObject.localId) ?: selectedObject
        }
    val faceCount =
        remember(
            liveObject.localId,
            liveObject.params,
            liveObject.sculpt,
            liveObject.materialIds,
            liveObject.textures,
            sceneVersion,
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
    var faceIdx by rememberSaveable(
        liveObject.localId,
        initialFaceIndex,
    ) { mutableIntStateOf(initialFaceIndex) }
    LaunchedEffect(liveObject.localId, faceCount) {
        if (faceIdx >= faceCount) {
            faceIdx = -1
            currentOnFaceIndexChange(-1)
        }
    }
    var textureMode by remember(liveObject.localId) { mutableStateOf(TextureEditMode.LEGACY) }
    var legacyChannel by remember(liveObject.localId) { mutableStateOf(LegacyMaterialChannel.DIFFUSE) }
    var legacyMaterialInFlight by remember(liveObject.localId) { mutableStateOf(false) }
    val curFace =
        remember(liveObject.localId, faceIdx, te) {
            if (faceIdx < 0) te.default else te.face(faceIdx)
        }
    val curLegacyMaterial =
        remember(
            liveObject.localId,
            faceIdx,
            te,
            sceneVersion,
            extendedFields.legacyMaterialSnapshot,
            materialEnv,
        ) {
            BuildStudioTextureLogic.resolveInspectionLegacyMaterial(
                localMaterials = backend.scene.localLegacyMaterialsFor(liveObject.localId),
                snapshotFaces = extendedFields.legacyMaterialSnapshot.faces,
                te = te,
                faceIdx = faceIdx,
                legacyMaterialLookup = materialEnv::peekLegacyMaterial,
            )
        }
    LaunchedEffect(curFace.materialId, materialEnv) {
        val matId = curFace.materialId.takeUnless { it == FaceAppearance.NULL_ID } ?: return@LaunchedEffect
        materialEnv.requestLegacyMaterial(matId)
    }
    var texUuidStr by remember(
        faceIdx,
        liveObject.localId,
        historyRevision,
        resetRevision,
    ) { mutableStateOf(curFace.textureId.toString()) }
    var pickedLegacyTexName by remember(
        faceIdx,
        liveObject.localId,
        historyRevision,
        resetRevision,
    ) { mutableStateOf<String?>(null) }
    var showLegacyManualUuid by remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    var legacyTexUuidError by remember(
        faceIdx,
        liveObject.localId,
        historyRevision,
        resetRevision,
    ) { mutableStateOf<String?>(null) }
    var repU by remember(
        faceIdx,
        liveObject.localId,
        historyRevision,
        resetRevision,
    ) { mutableStateOf(LocaleFormatters.formatDecimal(curFace.repeatU, decimals = 2)) }
    var repV by remember(
        faceIdx,
        liveObject.localId,
        historyRevision,
        resetRevision,
    ) { mutableStateOf(LocaleFormatters.formatDecimal(curFace.repeatV, decimals = 2)) }
    var repUError by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf<String?>(null) }
    var repVError by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf<String?>(null) }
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
    var diffuseRpmInput by remember(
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
    var diffuseRpmError by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var offU by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableFloatStateOf(curFace.offsetU) }
    var offV by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableFloatStateOf(curFace.offsetV) }
    var rotationDeg by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(BuildStudioTextureLogic.radiansToNormalizedDegrees(curFace.rotation))
    }
    var livePreviewEnabled by remember(faceIdx, liveObject.localId) { mutableStateOf(true) }
    var diffuseNumericExpanded by remember(faceIdx, liveObject.localId) { mutableStateOf(true) }
    var isDiffuseUvGestureActive by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf(false) }
    var livePreviewRevision by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(0) }
    var livePreviewBaselineSnapshot by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf<BuildTextureSnapshot?>(null)
    }
    var livePreviewCommittedDuringGesture by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableStateOf(false)
    }
    var glow by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableFloatStateOf(curFace.glow) }
    var fullbright by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableStateOf(curFace.fullbright) }
    var texGen by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(curFace.texGen) }
    var shininess by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(curFace.shininess) }
    var bumpiness by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) { mutableIntStateOf(curFace.bumpiness) }
    var tintR by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(0) ?: 1f)
    }
    var tintG by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(1) ?: 1f)
    }
    var tintB by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(2) ?: 1f)
    }
    var alpha by remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        mutableFloatStateOf(curFace.color.getOrNull(3) ?: 1f)
    }

    // ---- Legacy Blinn-Phong material state (RenderMaterials) ----
    var diffuseAlphaMode by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(curLegacyMaterial?.diffuseAlphaMode ?: LegacyAlphaMode.BLEND)
    }
    var alphaMaskCutoff by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableIntStateOf(curLegacyMaterial?.alphaMaskCutoff ?: 0)
    }
    var normMapUuidStr by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(curLegacyMaterial?.normMap?.toString().orEmpty())
    }
    var pickedNormMapName by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var showNormManualUuid by remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    var normMapUuidError by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var normRepU by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.normTransform?.scaleU ?: 1f, decimals = 2))
    }
    var normRepV by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.normTransform?.scaleV ?: 1f, decimals = 2))
    }
    var normRepUError by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var normRepVError by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var normOffU by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.normTransform?.offsetU ?: 0f)
    }
    var normOffV by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.normTransform?.offsetV ?: 0f)
    }
    var normRotDeg by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(
            BuildStudioTextureLogic.radiansToNormalizedDegrees(curLegacyMaterial?.normTransform?.rotation ?: 0f),
        )
    }
    var specMapUuidStr by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(curLegacyMaterial?.specMap?.toString().orEmpty())
    }
    var pickedSpecMapName by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var showSpecManualUuid by remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    var specMapUuidError by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var specRepU by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.specTransform?.scaleU ?: 1f, decimals = 2))
    }
    var specRepV by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf(LocaleFormatters.formatDecimal(curLegacyMaterial?.specTransform?.scaleV ?: 1f, decimals = 2))
    }
    var specRepUError by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var specRepVError by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var specOffU by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specTransform?.offsetU ?: 0f)
    }
    var specOffV by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specTransform?.offsetV ?: 0f)
    }
    var specRotDeg by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(
            BuildStudioTextureLogic.radiansToNormalizedDegrees(curLegacyMaterial?.specTransform?.rotation ?: 0f),
        )
    }
    var glossiness by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableIntStateOf(curLegacyMaterial?.specExp ?: LegacyMaterial.DEFAULT_SPEC_EXP)
    }
    var envIntensity by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableIntStateOf(curLegacyMaterial?.envIntensity ?: LegacyMaterial.DEFAULT_ENV_INTENSITY)
    }
    var specR by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specColorR ?: 1f)
    }
    var specG by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specColorG ?: 1f)
    }
    var specB by remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        mutableFloatStateOf(curLegacyMaterial?.specColorB ?: 1f)
    }
    var hasBufferedMediaEdits by remember(liveObject.localId) { mutableStateOf(false) }
    val hasBufferedLegacyEdits = hasBufferedLegacyTextureOrMaterialEdits(
        baselineFace = curFace,
        baselineMaterial = curLegacyMaterial,
        texUuidStr = texUuidStr,
        repU = repU,
        repV = repV,
        offU = offU,
        offV = offV,
        rotationDeg = rotationDeg,
        glow = glow,
        fullbright = fullbright,
        texGen = texGen,
        shininess = shininess,
        bumpiness = bumpiness,
        tintR = tintR,
        tintG = tintG,
        tintB = tintB,
        alpha = alpha,
        diffuseAlphaMode = diffuseAlphaMode,
        alphaMaskCutoff = alphaMaskCutoff,
        normMapUuidStr = normMapUuidStr,
        normRepU = normRepU,
        normRepV = normRepV,
        normOffU = normOffU,
        normOffV = normOffV,
        normRotDeg = normRotDeg,
        specMapUuidStr = specMapUuidStr,
        specRepU = specRepU,
        specRepV = specRepV,
        specOffU = specOffU,
        specOffV = specOffV,
        specRotDeg = specRotDeg,
        glossiness = glossiness,
        envIntensity = envIntensity,
        specR = specR,
        specG = specG,
        specB = specB,
    )
    val reportedTextureDirty = if (onBufferedMediaDirtyChange == null) {
        hasBufferedLegacyEdits || hasBufferedMediaEdits
    } else {
        hasBufferedLegacyEdits
    }
    LaunchedEffect(reportedTextureDirty) {
        onBufferedEditsDirtyChange(reportedTextureDirty)
    }
    DisposableEffect(liveObject.localId) {
        onDispose {
            onBufferedEditsDirtyChange(false)
            onBufferedMediaDirtyChange?.invoke(false)
        }
    }
    val currentOnRecordTextureEdit by rememberUpdatedState(onRecordTextureEdit)
    LaunchedEffect(
        livePreviewRevision,
        livePreviewEnabled,
        canEditTexture,
        faceIdx,
        liveObject.localId,
        historyRevision,
        resetRevision,
    ) {
        if (livePreviewRevision == 0 || !livePreviewEnabled || !canEditTexture) return@LaunchedEffect
        delay(BuildStudioTextureLogic.UV_LIVE_PREVIEW_DEBOUNCE_MS)
        val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(texUuidStr) ?: return@LaunchedEffect
        val parsedRepU = LocaleFormatters.parseDecimalFloat(repU) ?: return@LaunchedEffect
        val parsedRepV = LocaleFormatters.parseDecimalFloat(repV) ?: return@LaunchedEffect
        val updatedTe = buildUpdatedLegacyTextureEntry(
            te = te,
            faceIdx = faceIdx,
            curFace = curFace,
            textureId = parsedTex,
            color = floatArrayOf(tintR, tintG, tintB, alpha),
            repeatU = parsedRepU,
            repeatV = parsedRepV,
            glow = glow,
            offsetU = offU,
            offsetV = offV,
            rotationDeg = rotationDeg,
            fullbright = fullbright,
            bumpiness = bumpiness,
            shininess = shininess,
            texGen = texGen,
        )
        if (updatedTe != te) {
            val ok = backend.updateObjectTextureEntry(liveObject.localId, updatedTe) { onStatus(it, true) }
            if (ok) {
                val nextSnap = BuildTextureSnapshot.from(updatedTe)
                extendedFields.textureSnapshot = nextSnap
                sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
                if (!isDiffuseUvGestureActive) {
                    val baseline = livePreviewBaselineSnapshot
                    livePreviewBaselineSnapshot = null
                    livePreviewCommittedDuringGesture = false
                    if (baseline != null && baseline != nextSnap) {
                        currentOnRecordTextureEdit(baseline, nextSnap)
                    }
                } else {
                    livePreviewCommittedDuringGesture = true
                }
            }
        }
    }
    LaunchedEffect(isDiffuseUvGestureActive) {
        if (!isDiffuseUvGestureActive && livePreviewCommittedDuringGesture) {
            val baseline = livePreviewBaselineSnapshot
            val currentSnap = extendedFields.textureSnapshot
            livePreviewBaselineSnapshot = null
            livePreviewCommittedDuringGesture = false
            if (baseline != null && baseline != currentSnap) {
                currentOnRecordTextureEdit(baseline, currentSnap)
            }
        }
    }
    DisposableEffect(liveObject.localId, faceIdx, historyRevision, resetRevision) {
        onDispose {
            if (livePreviewCommittedDuringGesture) {
                val baseline = livePreviewBaselineSnapshot
                val currentSnap = extendedFields.textureSnapshot
                livePreviewBaselineSnapshot = null
                livePreviewCommittedDuringGesture = false
                if (baseline != null && baseline != currentSnap) {
                    currentOnRecordTextureEdit(baseline, currentSnap)
                }
            }
        }
    }

    val pickTextureTitle = viewerStringResource("world_build_studio_picker_title_texture", "Pick Texture")
    val pickNormalMapTitle = viewerStringResource("world_build_studio_normal_map", "Normal Map")
    val pickSpecularMapTitle = viewerStringResource("world_build_studio_specular_map", "Specular Map")
    val invalidUuidMsg = viewerStringResource("world_build_studio_invalid_uuid_error", "Enter a valid 36-character UUID or pick from Inventory.")
    val localTexMaterialErrorMsg = viewerStringResource("world_build_studio_legacy_material_local_texture_error", "Local preview textures cannot be saved to simulator materials. Upload the texture first.")
    val invalidNumberMsg = viewerStringResource("world_build_studio_invalid_number_error", "Invalid number")
    val fixInvalidNumbersStatus =
        viewerStringResource("world_build_studio_fix_invalid_numbers_status", "Fix invalid number fields before applying")
    val faceCopiedStatus = viewerStringResource("world_build_studio_face_copied_status", "Copied face appearance parameters")
    val facePastedStatus = viewerStringResource("world_build_studio_face_pasted_status", "Pasted face parameters — tap Apply to send")
    val materialSwatches by swatchSession.swatches.collectAsStateWithLifecycle()
    var selectedSwatchId by remember(swatchSession) { mutableStateOf<UUID?>(null) }
    var swatchChannels by remember { mutableStateOf(MaterialSwatchApplyChannels()) }
    var swatchApplyInFlight by remember(liveObject.localId) { mutableStateOf(false) }
    var showClearUnpinnedConfirm by remember(swatchSession) { mutableStateOf(false) }
    var swatchInlineUndo by remember(swatchSession) { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var swatchUndoJob by remember(swatchSession) { mutableStateOf<Job?>(null) }
    val snackbarHostState = LocalSnackbarHostState.current
    val insideModalWindow = LocalInsideModalWindow.current
    val undoActionLabel = viewerStringResource("action_undo", "Undo")

    if (!canModifyObject) {
        ThemedInlineStatusBanner(
            message = readOnlyMsg,
            tone = StatusBadgeTone.NEUTRAL,
            icon = null,
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("build_texture_readonly_notice"),
        )
    }

    BuildStudioTargetFaceSelector(
        faceIdx = faceIdx,
        faceCount = faceCount,
        onFaceSelect = { nextFace ->
            if (nextFace != faceIdx) {
                onGuardAction {
                    faceIdx = nextFace
                    onFaceIndexChange(nextFace)
                }
            }
        },
    )

    TextureModeToggle(
        mode = textureMode,
        onModeChange = { nextMode ->
            if (nextMode != textureMode) {
                onGuardAction { textureMode = nextMode }
            }
        },
    )

    if (textureMode == TextureEditMode.LEGACY || textureMode == TextureEditMode.PBR) {
        BuildStudioMaterialSwatchTray(
            swatches = materialSwatches,
            selectedSwatchId = selectedSwatchId,
            channels = swatchChannels,
            canPickFace = onStartFaceDropper != null,
            applyEnabled = canMutate && canModifyObject && !swatchApplyInFlight,
            onPickFace = { onStartFaceDropper?.invoke() },
            onSaveCurrentFace = {
                if (backend.isLiveSession &&
                    (
                        !materialEnv.isActiveSwatchSession(swatchSession) ||
                            BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(backend.scene, liveObject) == null
                        )
                ) {
                    onStatus(resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), true)
                    return@BuildStudioMaterialSwatchTray
                }
                val sampleFaceIdx = faceIdx.coerceAtLeast(0)
                val basePbrId = BuildStudioTextureLogic.resolveFaceMaterialId(liveObject.materialIds, sampleFaceIdx)
                val label = basePbrId?.let { assetDisplayNames[it] }?.takeIf { it.isNotBlank() }
                    ?: assetDisplayNames[curFace.textureId]?.takeIf { it.isNotBlank() }
                    ?: resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL), sampleFaceIdx)
                val sampled = BuildStudioMaterialSwatchLogic.sampleFaceToSwatch(
                    obj = liveObject,
                    faceIndex = sampleFaceIdx,
                    scene = backend.scene,
                    label = label,
                    baseMaterialLookup = materialEnv::peekBaseMaterial,
                    legacyMaterialLookup = materialEnv::peekLegacyMaterial,
                )
                when (val result = swatchSession.add(sampled)) {
                    is SwatchAddResult.Added -> {
                        selectedSwatchId = result.added.id
                        val addedLabel = result.added.label.ifBlank {
                            resources.getString(
                                ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL),
                                (result.added.sourceFaceIndex ?: sampleFaceIdx).coerceAtLeast(0),
                            )
                        }
                        onStatus(
                            resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_swatch_saved_status", "Saved swatch %1\$s"), addedLabel),
                            false,
                        )
                    }

                    is SwatchAddResult.TrayFullAllPinned -> {
                        onStatus(
                            resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_TRAY_FULL_PINNED)),
                            true,
                        )
                    }
                }
            },
            onApplySwatch = { swatch ->
                if (backend.isLiveSession &&
                    (
                        !materialEnv.isActiveSwatchSession(swatchSession) ||
                            BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(backend.scene, liveObject) == null
                        )
                ) {
                    onStatus(resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), true)
                    return@BuildStudioMaterialSwatchTray
                }
                selectedSwatchId = swatch.id
                if (!canModifyObject) {
                    onStatus(readOnlyMsg, true)
                    return@BuildStudioMaterialSwatchTray
                }
                val prevTexSnap = extendedFields.textureSnapshot
                val prevLegacySnap = extendedFields.legacyMaterialSnapshot
                val prevPbrSnap = BuildPbrMaterialSnapshot.from(
                    obj = liveObject,
                    faceOverrides = backend.scene.overridesFor(liveObject.localId),
                    baseMaterialLookup = materialEnv::peekBaseMaterial,
                )
                swatchApplyInFlight = true
                scope.launch {
                    try {
                        val outcome = BuildStudioMaterialSwatchLogic.applySwatchToTarget(
                            backend = backend,
                            targetObject = liveObject,
                            currentTextureSnapshot = prevTexSnap,
                            currentLegacyMaterialSnapshot = prevLegacySnap,
                            currentPbrMaterialSnapshot = prevPbrSnap,
                            faceIdx = faceIdx,
                            faceCount = faceCount,
                            swatch = swatch,
                            channels = swatchChannels,
                            capabilities = capabilities,
                        )
                        when (outcome) {
                            is SwatchApplyOutcome.Blocked -> {
                                val msg = when {
                                    outcome.missingCapabilities.isNotEmpty() -> resources.getString(
                                        ViewerResourceBridge.stringResByName("world_build_studio_swatch_missing_caps_status", "Region does not support required capabilities: %1\$s"),
                                        outcome.missingCapabilities.joinToString(", "),
                                    )

                                    outcome.reason == SwatchApplyBlockReason.NO_CHANNELS_SELECTED -> resources.getString(
                                        ViewerResourceBridge.stringResByName("world_build_studio_swatch_no_channels_selected", "Select at least one material channel to apply"),
                                    )

                                    outcome.reason == SwatchApplyBlockReason.OBJECT_UUID_UNAVAILABLE -> resources.getString(
                                        ViewerResourceBridge.stringResByName("world_build_studio_swatch_object_uuid_unavailable", "Object UUID unavailable"),
                                    )

                                    !outcome.errorMessage.isNullOrBlank() -> outcome.errorMessage.orEmpty()

                                    else -> resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_swatch_apply_failed", "Failed to apply material swatch"))
                                }
                                onStatus(msg, true)
                            }

                            is SwatchApplyOutcome.Applied -> {
                                extendedFields.textureSnapshot = outcome.nextTextureSnapshot
                                extendedFields.legacyMaterialSnapshot = outcome.nextLegacyMaterialSnapshot
                                extendedFields.pbrMaterialSnapshot = outcome.nextPbrMaterialSnapshot
                                if (outcome.appliedPbr) {
                                    onRecordPbrMaterialEdit(
                                        prevTexSnap,
                                        outcome.nextTextureSnapshot,
                                        prevLegacySnap,
                                        outcome.nextLegacyMaterialSnapshot,
                                        prevPbrSnap,
                                        outcome.nextPbrMaterialSnapshot,
                                    )
                                } else if (outcome.appliedLegacyMaterial) {
                                    onRecordLegacyMaterialEdit(
                                        prevTexSnap,
                                        outcome.nextTextureSnapshot,
                                        prevLegacySnap,
                                        outcome.nextLegacyMaterialSnapshot,
                                    )
                                } else if (outcome.appliedTexture) {
                                    onRecordTextureEdit(prevTexSnap, outcome.nextTextureSnapshot)
                                }
                                sceneVersion = backend.sceneVersion
                                onSceneVersionRefresh?.invoke()
                                if (outcome.partialFailure) {
                                    onStatus(
                                        outcome.errorMessage?.takeIf { it.isNotBlank() }
                                            ?: resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_swatch_apply_failed", "Failed to apply material swatch")),
                                        true,
                                    )
                                } else {
                                    val appliedLabel = swatch.label.ifBlank {
                                        resources.getString(
                                            ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL),
                                            (swatch.sourceFaceIndex ?: 0).coerceAtLeast(0),
                                        )
                                    }
                                    onStatus(
                                        resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_swatch_applied_status", "Applied material swatch %1\$s"), appliedLabel),
                                        false,
                                    )
                                }
                            }
                        }
                    } finally {
                        swatchApplyInFlight = false
                    }
                }
            },
            onTogglePin = { id -> swatchSession.togglePin(id) },
            onRemoveSwatch = { id ->
                val wasSelected = selectedSwatchId == id
                val removedSnapshot = swatchSession.removeWithSnapshot(id)
                if (removedSnapshot != null) {
                    if (wasSelected) selectedSwatchId = null
                    val swatchLabel = removedSnapshot.swatch.label.ifBlank {
                        resources.getString(
                            ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL),
                            (removedSnapshot.swatch.sourceFaceIndex ?: 0).coerceAtLeast(0),
                        )
                    }
                    val removedMessage = resources.getString(
                        ViewerResourceBridge.stringResByName("world_build_studio_swatch_removed_notice", "Removed swatch “%1\$s”"),
                        swatchLabel,
                    )
                    val restoreRemovedSwatch: () -> Unit = {
                        val restored = swatchSession.restore(removedSnapshot)
                        if (restored && wasSelected) {
                            selectedSwatchId = removedSnapshot.swatch.id
                        }
                    }
                    val hostSnack = snackbarHostState
                    if (hostSnack != null && !insideModalWindow) {
                        swatchInlineUndo = null
                        swatchUndoJob?.cancel()
                        swatchUndoJob = scope.launch {
                            try {
                                val _ = showUndoSnackbar(
                                    hostState = hostSnack,
                                    message = removedMessage,
                                    undoLabel = undoActionLabel,
                                    onUndo = restoreRemovedSwatch,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            }
                        }
                    } else {
                        swatchInlineUndo = removedMessage to {
                            swatchInlineUndo = null
                            restoreRemovedSwatch()
                        }
                    }
                }
            },
            onClearUnpinned = {
                if (materialSwatches.any { !it.pinned }) {
                    showClearUnpinnedConfirm = true
                }
            },
            onChannelsChange = { swatchChannels = it },
        )
        swatchInlineUndo?.let { (message, onUndo) ->
            ThemedInlineStatusBanner(
                message = message,
                tone = StatusBadgeTone.PRIMARY,
                icon = LinkpointIcons.Status.Info,
                liveRegionMode = LiveRegionMode.Polite,
                trailingAction = {
                    ThemedButton(
                        onClick = onUndo,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("build_swatch_undo_action"),
                    ) {
                        Text(undoActionLabel)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("build_swatch_undo_banner"),
            )
        }
    }

    if (showClearUnpinnedConfirm) {
        val unpinnedCount = materialSwatches.count { !it.pinned }
        if (unpinnedCount > 0) {
            ConfirmDestructiveDialog(
                title = viewerStringResource("world_build_studio_swatch_clear_confirm_title", "Clear Unpinned Swatches?"),
                message = viewerPluralStringResource(
                    "world_build_studio_swatch_clear_confirm_message",
                    "Remove %1\$d unpinned swatch from the tray? Pinned swatches will remain saved.",
                    "Remove %1\$d unpinned swatches from the tray? Pinned swatches will remain saved.",
                    unpinnedCount,
                    unpinnedCount,
                ),
                confirmLabel = viewerStringResource("world_build_studio_swatch_clear_confirm_action", "Clear Unpinned"),
                onConfirm = {
                    showClearUnpinnedConfirm = false
                    swatchInlineUndo = null
                    swatchUndoJob?.cancel()
                    swatchSession.clearUnpinned()
                    if (selectedSwatchId != null && swatchSession.swatches.value.none { it.id == selectedSwatchId }) {
                        selectedSwatchId = null
                    }
                },
                onDismiss = { showClearUnpinnedConfirm = false },
                confirmTestTag = "build_swatch_clear_confirm",
                dismissTestTag = "build_swatch_clear_dismiss",
            )
        } else {
            showClearUnpinnedConfirm = false
        }
    }

    when (textureMode) {
        TextureEditMode.LEGACY -> {
            AdaptiveActionButtonGroup(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { buttonModifier ->
                ThemedButton(
                    onClick = {
                        val sourceFace = curFace.copy(
                            textureId = BuildStudioTextureLogic.parseRequiredUuid(texUuidStr) ?: curFace.textureId,
                            color = floatArrayOf(tintR, tintG, tintB, alpha),
                            repeatU = LocaleFormatters.parseDecimalFloat(repU) ?: curFace.repeatU,
                            repeatV = LocaleFormatters.parseDecimalFloat(repV) ?: curFace.repeatV,
                            glow = glow,
                            offsetU = offU,
                            offsetV = offV,
                            rotation = BuildStudioTextureLogic.degreesToRadians(rotationDeg),
                            fullbright = fullbright,
                            bumpiness = bumpiness,
                            shininess = shininess,
                            texGen = texGen,
                        )
                        onCopiedFaceChange(BuildStudioTextureLogic.copyFaceParameters(sourceFace))
                        onStatus(faceCopiedStatus, false)
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_copy_face"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Copy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = viewerStringResource("world_build_studio_copy_face", "Copy Face"),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                ThemedButton(
                    enabled = copiedFace != null && canEditTexture,
                    onClick = {
                        val clipboard = copiedFace ?: return@ThemedButton
                        val pasted = BuildStudioTextureLogic.pasteFaceParameters(curFace, clipboard)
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
                        onStatus(facePastedStatus, false)
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_paste_face"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Paste,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = viewerStringResource("world_build_studio_paste_face", "Paste Face"),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            LegacyMaterialChannelSelector(
                selectedChannel = legacyChannel,
                onSelectChannel = { legacyChannel = it },
            )
            if (showMissingRenderMaterialsBanner) {
                BuildStudioLegacyMaterialCapabilityBanner()
            }
            when (legacyChannel) {
                LegacyMaterialChannel.DIFFUSE -> {
                    BuildStudioLegacyTextureCard(
                        worldInput = materialEnv.worldInput,
                        supportsUploadPromotion = materialEnv.supportsUploadPromotion,
                        enabled = canEditTexture,
                        supportsInventoryBrowse = backend.supportsServerInventory,
                        canOpenLocalTexturePicker = resolvedTextureStore != null && materialEnv.canApplyLocalTexture,
                        canRevertLocalTexture = materialEnv.canRevertLocalTexture,
                        texUuidStr = texUuidStr,
                        pickedLegacyTexName = pickedLegacyTexName,
                        assetDisplayNames = assetDisplayNames,
                        localTextureEntries = localTextureEntries,
                        showLegacyManualUuid = showLegacyManualUuid,
                        legacyTexUuidError = legacyTexUuidError,
                        onToggleManualUuid = { showLegacyManualUuid = !showLegacyManualUuid },
                        onManualUuidChange = {
                            texUuidStr = it.trim()
                            pickedLegacyTexName = null
                            legacyTexUuidError = null
                        },
                        onBrowseInventory = {
                            val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                                texUuidStr = assetId.toString()
                                pickedLegacyTexName = itemName
                                legacyTexUuidError = null
                            }
                            onOpenSlottedAssetPicker?.invoke(
                                InventoryActionLogic.ASSET_TEXTURE,
                                pickTextureTitle,
                                OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                                onPicked,
                            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onPicked)
                        },
                        onOpenLocalTexturePicker = { showLocalTexturePicker = true },
                        onPromoteLocalTexture = { localId ->
                            materialEnv.promoteLocalTextureToUpload(localId)
                            onClose()
                        },
                        onRevertLocalTexture = {
                            materialEnv.clearLocalTextureOverride(liveObject.localId, faceIdx)
                            val restoredUuid = backend.getObject(liveObject.localId)
                                ?.textures
                                ?.let { entry ->
                                    if (faceIdx < 0) entry.default.textureId else entry.face(faceIdx).textureId
                                }
                            if (restoredUuid != null) {
                                texUuidStr = restoredUuid.toString()
                            }
                            pickedLegacyTexName = null
                            sceneVersion = backend.sceneVersion
                            onSceneVersionRefresh?.invoke()
                            onStatus(
                                resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_local_texture_reverted_status", "Reverted Local Texture preview back to server texture.")),
                                false,
                            )
                        },
                    )
                    val diffuseParsedTexId = remember(texUuidStr) {
                        BuildStudioTextureLogic.parseRequiredUuid(texUuidStr)
                    }
                    val diffuseUvState = remember(repU, repV, offU, offV, rotationDeg, curFace.repeatU, curFace.repeatV) {
                        UvTransformState(
                            repeatU = BuildStudioTextureLogic.clampUvRepeat(
                                LocaleFormatters.parseDecimalFloat(repU) ?: curFace.repeatU,
                            ),
                            repeatV = BuildStudioTextureLogic.clampUvRepeat(
                                LocaleFormatters.parseDecimalFloat(repV) ?: curFace.repeatV,
                            ),
                            offsetU = BuildStudioTextureLogic.clampUvOffset(offU),
                            offsetV = BuildStudioTextureLogic.clampUvOffset(offV),
                            rotationDeg = BuildStudioTextureLogic.normalizeUvRotationDeg(rotationDeg),
                        )
                    }
                    BuildStudioUvCanvasCard(
                        tagPrefix = "build_diffuse",
                        textureId = diffuseParsedTexId,
                        uvTransform = diffuseUvState,
                        enabled = canEditTexture,
                        materialEnv = materialEnv,
                        showLivePreviewToggle = true,
                        livePreviewEnabled = livePreviewEnabled,
                        onLivePreviewToggle = { livePreviewEnabled = it },
                        onGestureActiveChange = { active ->
                            isDiffuseUvGestureActive = active
                        },
                        onTransformChange = { next ->
                            repU = LocaleFormatters.formatDecimal(next.repeatU, decimals = 2)
                            repV = LocaleFormatters.formatDecimal(next.repeatV, decimals = 2)
                            repUError = null
                            repVError = null
                            offU = next.offsetU
                            offV = next.offsetV
                            rotationDeg = next.rotationDeg
                            if (canEditTexture && livePreviewEnabled) {
                                if (livePreviewBaselineSnapshot == null) {
                                    livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                                }
                                livePreviewRevision += 1
                            }
                        },
                    )
                    BuildStudioPreciseNumericControlsSection(
                        tagPrefix = "build_diffuse",
                        expanded = diffuseNumericExpanded || repUError != null || repVError != null || diffuseRpmError != null,
                        onToggleExpanded = { diffuseNumericExpanded = !diffuseNumericExpanded },
                    ) {
                        val repeatSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                        AdaptiveContentActionRow(
                            horizontalSpacing = repeatSpacing,
                            content = {
                                ThemedTextField(
                                    repU,
                                    {
                                        repU = it
                                        repUError = null
                                    },
                                    label = {
                                        Text(viewerStringResource("world_build_studio_repeat_u", "Repeat U"))
                                    },
                                    enabled = canEditTexture,
                                    isError = repUError != null,
                                    errorMessage = repUError,
                                    singleLine = true,
                                    keyboardOptions =
                                    KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                    ),
                                    modifier =
                                    Modifier
                                        .weight(1f)
                                        .preserveBuildStudioFocus(focusKey = "build_repeat_u")
                                        .then(materialEnv.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                                        .testTag("build_repeat_u"),
                                )
                                Spacer(Modifier.width(repeatSpacing))
                                ThemedTextField(
                                    repV,
                                    {
                                        repV = it
                                        repVError = null
                                    },
                                    label = {
                                        Text(viewerStringResource("world_build_studio_repeat_v", "Repeat V"))
                                    },
                                    enabled = canEditTexture,
                                    isError = repVError != null,
                                    errorMessage = repVError,
                                    singleLine = true,
                                    keyboardOptions =
                                    KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                    ),
                                    modifier =
                                    Modifier
                                        .weight(1f)
                                        .preserveBuildStudioFocus(focusKey = "build_repeat_v")
                                        .then(materialEnv.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                                        .testTag("build_repeat_v"),
                                )
                            },
                            actions = {
                                ThemedButton(
                                    enabled = canEditTexture,
                                    onClick = {
                                        texUuidStr = FaceAppearance.BLANK_ID.toString()
                                        pickedLegacyTexName =
                                            resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_blank_texture_name", "Blank Texture"))
                                        legacyTexUuidError = null
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) { Text(viewerStringResource("world_build_studio_blank", "Blank")) }
                            },
                        )
                        val parsedDiffuseRepU = LocaleFormatters.parseDecimalFloat(repU)
                        val parsedDiffuseRepV = LocaleFormatters.parseDecimalFloat(repV)
                        BuildStudioUvFlipRow(
                            flipHSelected = (parsedDiffuseRepU ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT) < 0f,
                            flipVSelected = (parsedDiffuseRepV ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT) < 0f,
                            enabled = canEditTexture,
                            onFlipH = {
                                val nextRepU = BuildStudioTextureLogic.flipUvRepeat(
                                    parsedDiffuseRepU ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT,
                                )
                                repU = LocaleFormatters.formatDecimal(nextRepU, decimals = 2)
                                repUError = null
                                if (canEditTexture && livePreviewEnabled) {
                                    if (livePreviewBaselineSnapshot == null) {
                                        livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                                    }
                                    livePreviewRevision += 1
                                }
                            },
                            onFlipV = {
                                val nextRepV = BuildStudioTextureLogic.flipUvRepeat(
                                    parsedDiffuseRepV ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT,
                                )
                                repV = LocaleFormatters.formatDecimal(nextRepV, decimals = 2)
                                repVError = null
                                if (canEditTexture && livePreviewEnabled) {
                                    if (livePreviewBaselineSnapshot == null) {
                                        livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                                    }
                                    livePreviewRevision += 1
                                }
                            },
                            flipHTag = "build_repeat_flip_h",
                            flipVTag = "build_repeat_flip_v",
                        )
                        val invalidRpmMsg = viewerStringResource(
                            "world_build_studio_repeats_per_meter_invalid_error",
                            "Enter a value between 0.01 and 100",
                        )
                        val diffuseRpmHelperText = if (faceIdx < 0) {
                            viewerStringResource(
                                "world_build_studio_repeats_per_meter_all_faces_hint",
                                "All faces · per-face dimensions",
                            )
                        } else {
                            val (dimU, dimV) = activeFaceDimensions
                            if (dimU.isFinite() && dimU > 0f && dimV.isFinite() && dimV > 0f) {
                                viewerStringResource(
                                    "world_build_studio_repeats_per_meter_face_dimensions",
                                    "%1\$sm × %2\$sm face",
                                    LocaleFormatters.formatDecimal(dimU, decimals = 2),
                                    LocaleFormatters.formatDecimal(dimV, decimals = 2),
                                )
                            } else {
                                null
                            }
                        }
                        BuildStudioRepeatsPerMeterRow(
                            tagPrefix = "build_diffuse",
                            value = diffuseRpmInput,
                            onValueChange = {
                                diffuseRpmInput = it
                                diffuseRpmError = null
                            },
                            errorMessage = diffuseRpmError,
                            enabled = canEditTexture,
                            helperText = diffuseRpmHelperText,
                            worldInput = materialEnv.worldInput,
                            focusKey = "build_diffuse_repeats_per_meter",
                            onApply = {
                                val parsedRpm = BuildStudioTextureLogic.parseRepeatsPerMeter(diffuseRpmInput)
                                if (parsedRpm == null) {
                                    diffuseRpmError = invalidRpmMsg
                                    return@BuildStudioRepeatsPerMeterRow
                                }
                                diffuseRpmError = null
                                repUError = null
                                repVError = null
                                if (faceIdx >= 0) {
                                    val (nextU, nextV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                                        scale = liveObject.scale,
                                        axes = activeFaceAxes,
                                        repeatsPerMeter = parsedRpm,
                                    )
                                    repU = LocaleFormatters.formatDecimal(nextU, decimals = 2)
                                    repV = LocaleFormatters.formatDecimal(nextV, decimals = 2)
                                    if (canEditTexture && livePreviewEnabled) {
                                        if (livePreviewBaselineSnapshot == null) {
                                            livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                                        }
                                        livePreviewRevision += 1
                                    }
                                } else {
                                    val updatedTe = BuildStudioTextureLogic.applyRepeatsPerMeterToTextureEntry(
                                        entry = te,
                                        faceIdx = faceIdx,
                                        faceCount = faceCount,
                                        scale = liveObject.scale,
                                        params = liveObject.params,
                                        repeatsPerMeter = parsedRpm,
                                        sculpt = liveObject.sculpt,
                                        isFoliage = liveObject.isFoliage,
                                    )
                                    applyLegacyTextureEntryUpdate(
                                        backend = backend,
                                        localId = liveObject.localId,
                                        updatedTe = updatedTe,
                                        extendedFields = extendedFields,
                                        updatedStatusMsg = resources.getString(
                                            ViewerResourceBridge.stringResByName(
                                                "world_build_studio_status_updated_texture",
                                                "Updated texture & appearance",
                                            ),
                                        ),
                                        onRecordTextureEdit = onRecordTextureEdit,
                                        onStatus = onStatus,
                                        onApplied = {
                                            sceneVersion = backend.sceneVersion
                                            onSceneVersionRefresh?.invoke()
                                            val face0 = updatedTe.face(0)
                                            repU = LocaleFormatters.formatDecimal(face0.repeatU, decimals = 2)
                                            repV = LocaleFormatters.formatDecimal(face0.repeatV, decimals = 2)
                                        },
                                    )
                                }
                            },
                        )
                        ShapeSlider(viewerStringResource("world_build_studio_offset_u", "Offset U"), offU, -1f..1f, enabled = canEditTexture) { offU = it }
                        ShapeSlider(viewerStringResource("world_build_studio_offset_v", "Offset V"), offV, -1f..1f, enabled = canEditTexture) { offV = it }
                        ThemedLabeledSlider(
                            label = viewerStringResource("world_build_studio_rotation", "Rotation"),
                            value = rotationDeg.coerceIn(-180f, 180f),
                            onValueChange = { rotationDeg = it },
                            valueRange = -180f..180f,
                            enabled = canEditTexture,
                            unit = SliderValueUnit.DEGREES,
                            modifier = Modifier.testTag("build_legacy_rotation"),
                        )
                    }
                    ShapeSlider(viewerStringResource("world_build_studio_glow", "Glow"), glow, 0f..1f, enabled = canEditTexture) { glow = it }
                    PbrColorCard(
                        title = viewerStringResource("world_build_studio_legacy_tint_color", "Tint Color"),
                        r = tintR,
                        g = tintG,
                        b = tintB,
                        enabled = canEditTexture,
                        onRChange = { tintR = it },
                        onGChange = { tintG = it },
                        onBChange = { tintB = it },
                        onCommit = {},
                        testTagPrefix = "build_legacy_tint_color",
                        colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
                        colorSampler = colorSampler,
                        onApplySampledColor = { rgb ->
                            tintR = rgb[0]
                            tintG = rgb[1]
                            tintB = rgb[2]
                            val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(texUuidStr)
                            val parsedRepU = LocaleFormatters.parseDecimalFloat(repU)
                            val parsedRepV = LocaleFormatters.parseDecimalFloat(repV)
                            if (canEditTexture && parsedTex != null && parsedRepU != null && parsedRepV != null) {
                                val updatedTe = buildUpdatedLegacyTextureEntry(
                                    te = te,
                                    faceIdx = faceIdx,
                                    curFace = curFace,
                                    textureId = parsedTex,
                                    color = floatArrayOf(rgb[0], rgb[1], rgb[2], alpha),
                                    repeatU = parsedRepU,
                                    repeatV = parsedRepV,
                                    glow = glow,
                                    offsetU = offU,
                                    offsetV = offV,
                                    rotationDeg = rotationDeg,
                                    fullbright = fullbright,
                                    bumpiness = bumpiness,
                                    shininess = shininess,
                                    texGen = texGen,
                                )
                                applyLegacyTextureEntryUpdate(
                                    backend = backend,
                                    localId = liveObject.localId,
                                    updatedTe = updatedTe,
                                    extendedFields = extendedFields,
                                    updatedStatusMsg = resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_updated_texture", "Updated texture & appearance")),
                                    onRecordTextureEdit = onRecordTextureEdit,
                                    onStatus = onStatus,
                                )
                            }
                        },
                    )
                    ShapeSlider(viewerStringResource("world_build_studio_opacity", "Opacity"), alpha, 0f..1f, enabled = canEditTexture) { alpha = it }
                    BuildStudioLegacyDiffuseAlphaSection(
                        alphaMode = diffuseAlphaMode,
                        alphaMaskCutoff = alphaMaskCutoff,
                        enabled = canEditLegacyMaterial,
                        onAlphaModeChange = { diffuseAlphaMode = it },
                        onAlphaMaskCutoffChange = { alphaMaskCutoff = it },
                    )
                    FlagToggle(viewerStringResource("world_build_studio_fullbright", "Fullbright"), fullbright, enabled = canEditTexture) { fullbright = it }
                    ThemedSectionTitle(viewerStringResource("world_build_studio_mapping", "Mapping"))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        for (option in LegacyMappingOption.entries) {
                            ThemedChip(
                                selected = (texGen and FaceAppearance.TEM_TEX_GEN_MASK) == option.wireValue,
                                enabled = canEditTexture,
                                onClick = { texGen = option.wireValue },
                                label = { Text(stringResource(option.labelRes)) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("build_legacy_mapping_${option.testTagSuffix}"),
                            )
                        }
                    }
                    BuildStudioPlanarAlignButton(
                        backend = backend,
                        liveObject = liveObject,
                        effectiveSelectedIds = effectiveSelectedIds,
                        faceIdx = faceIdx,
                        texGen = texGen,
                        isConnected = canEditTexture,
                        extendedFields = extendedFields,
                        onRecordTextureEdit = onRecordTextureEdit,
                        onApplyAlignedFace = { updatedFace ->
                            repU = LocaleFormatters.formatDecimal(updatedFace.repeatU, decimals = 2)
                            repV = LocaleFormatters.formatDecimal(updatedFace.repeatV, decimals = 2)
                            offU = updatedFace.offsetU
                            offV = updatedFace.offsetV
                            rotationDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(updatedFace.rotation)
                        },
                        onStatus = onStatus,
                    )
                }

                LegacyMaterialChannel.BUMPINESS -> {
                    BuildStudioLegacyMapCard(
                        title = viewerStringResource("world_build_studio_normal_map", "Normal Map"),
                        tagPrefix = "build_legacy_normal",
                        worldInput = materialEnv.worldInput,
                        enabled = canEditLegacyMaterial,
                        supportsInventoryBrowse = backend.supportsServerInventory,
                        uuidStr = normMapUuidStr,
                        pickedAssetName = pickedNormMapName,
                        assetDisplayNames = assetDisplayNames,
                        showManualUuid = showNormManualUuid,
                        uuidError = normMapUuidError,
                        onToggleManualUuid = { showNormManualUuid = !showNormManualUuid },
                        onManualUuidChange = {
                            normMapUuidStr = it.trim()
                            pickedNormMapName = null
                            normMapUuidError = null
                        },
                        onBrowseInventory = {
                            val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                                normMapUuidStr = assetId.toString()
                                pickedNormMapName = itemName
                                normMapUuidError = null
                            }
                            onOpenSlottedAssetPicker?.invoke(
                                InventoryActionLogic.ASSET_TEXTURE,
                                pickNormalMapTitle,
                                OfflineAssetPickerSlot.LEGACY_NORMAL,
                                onPicked,
                            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickNormalMapTitle, onPicked)
                        },
                        onClear = {
                            normMapUuidStr = ""
                            pickedNormMapName = null
                            normMapUuidError = null
                        },
                    )
                    BuildStudioLegacyUvCard(
                        title = viewerStringResource("world_build_studio_normal_uv", "Normal UV"),
                        tagPrefix = "build_legacy_normal",
                        worldInput = materialEnv.worldInput,
                        enabled = canEditLegacyMaterial,
                        repU = normRepU,
                        repV = normRepV,
                        repUError = normRepUError,
                        repVError = normRepVError,
                        offU = normOffU,
                        offV = normOffV,
                        rotDeg = normRotDeg,
                        onRepUChange = {
                            normRepU = it
                            normRepUError = null
                        },
                        onRepVChange = {
                            normRepV = it
                            normRepVError = null
                        },
                        onOffUChange = { normOffU = it },
                        onOffVChange = { normOffV = it },
                        onRotDegChange = { normRotDeg = it },
                        onSyncWithDiffuse = {
                            normRepU = repU
                            normRepV = repV
                            normRepUError = null
                            normRepVError = null
                            normOffU = offU
                            normOffV = offV
                            normRotDeg = rotationDeg
                        },
                        textureId = remember(normMapUuidStr) {
                            BuildStudioTextureLogic.parseRequiredUuid(normMapUuidStr)
                        },
                        materialEnv = materialEnv,
                        initialRepeatsPerMeter = remember(curLegacyMaterial, liveObject.scale, activeFaceAxes) {
                            BuildStudioTextureLogic.estimateRepeatsPerMeter(
                                repeatU = curLegacyMaterial?.normTransform?.scaleU ?: 1f,
                                scale = liveObject.scale,
                                axes = activeFaceAxes,
                            )
                        },
                        faceDimensions = activeFaceDimensions,
                        onApplyRepeatsPerMeter = { rpm ->
                            val (nextU, nextV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                                scale = liveObject.scale,
                                axes = activeFaceAxes,
                                repeatsPerMeter = rpm,
                            )
                            normRepU = LocaleFormatters.formatDecimal(nextU, decimals = 2)
                            normRepV = LocaleFormatters.formatDecimal(nextV, decimals = 2)
                            normRepUError = null
                            normRepVError = null
                        },
                    )
                    if (normMapUuidStr.isBlank()) {
                        BuildStudioLegacyBumpinessDropdown(
                            faceIdx = faceIdx,
                            objectLocalId = liveObject.localId,
                            historyRevision = historyRevision,
                            bumpiness = bumpiness,
                            enabled = canEditTexture,
                            onBumpinessChange = { bumpiness = it },
                        )
                    }
                }

                LegacyMaterialChannel.SHININESS -> {
                    BuildStudioLegacyMapCard(
                        title = viewerStringResource("world_build_studio_specular_map", "Specular Map"),
                        tagPrefix = "build_legacy_specular",
                        worldInput = materialEnv.worldInput,
                        enabled = canEditLegacyMaterial,
                        supportsInventoryBrowse = backend.supportsServerInventory,
                        uuidStr = specMapUuidStr,
                        pickedAssetName = pickedSpecMapName,
                        assetDisplayNames = assetDisplayNames,
                        showManualUuid = showSpecManualUuid,
                        uuidError = specMapUuidError,
                        onToggleManualUuid = { showSpecManualUuid = !showSpecManualUuid },
                        onManualUuidChange = {
                            specMapUuidStr = it.trim()
                            pickedSpecMapName = null
                            specMapUuidError = null
                        },
                        onBrowseInventory = {
                            val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                                specMapUuidStr = assetId.toString()
                                pickedSpecMapName = itemName
                                specMapUuidError = null
                            }
                            onOpenSlottedAssetPicker?.invoke(
                                InventoryActionLogic.ASSET_TEXTURE,
                                pickSpecularMapTitle,
                                OfflineAssetPickerSlot.LEGACY_SPECULAR,
                                onPicked,
                            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickSpecularMapTitle, onPicked)
                        },
                        onClear = {
                            specMapUuidStr = ""
                            pickedSpecMapName = null
                            specMapUuidError = null
                        },
                    )
                    BuildStudioLegacyUvCard(
                        title = viewerStringResource("world_build_studio_specular_uv", "Specular UV"),
                        tagPrefix = "build_legacy_specular",
                        worldInput = materialEnv.worldInput,
                        enabled = canEditLegacyMaterial,
                        repU = specRepU,
                        repV = specRepV,
                        repUError = specRepUError,
                        repVError = specRepVError,
                        offU = specOffU,
                        offV = specOffV,
                        rotDeg = specRotDeg,
                        onRepUChange = {
                            specRepU = it
                            specRepUError = null
                        },
                        onRepVChange = {
                            specRepV = it
                            specRepVError = null
                        },
                        onOffUChange = { specOffU = it },
                        onOffVChange = { specOffV = it },
                        onRotDegChange = { specRotDeg = it },
                        onSyncWithDiffuse = {
                            specRepU = repU
                            specRepV = repV
                            specRepUError = null
                            specRepVError = null
                            specOffU = offU
                            specOffV = offV
                            specRotDeg = rotationDeg
                        },
                        textureId = remember(specMapUuidStr) {
                            BuildStudioTextureLogic.parseRequiredUuid(specMapUuidStr)
                        },
                        materialEnv = materialEnv,
                        initialRepeatsPerMeter = remember(curLegacyMaterial, liveObject.scale, activeFaceAxes) {
                            BuildStudioTextureLogic.estimateRepeatsPerMeter(
                                repeatU = curLegacyMaterial?.specTransform?.scaleU ?: 1f,
                                scale = liveObject.scale,
                                axes = activeFaceAxes,
                            )
                        },
                        faceDimensions = activeFaceDimensions,
                        onApplyRepeatsPerMeter = { rpm ->
                            val (nextU, nextV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                                scale = liveObject.scale,
                                axes = activeFaceAxes,
                                repeatsPerMeter = rpm,
                            )
                            specRepU = LocaleFormatters.formatDecimal(nextU, decimals = 2)
                            specRepV = LocaleFormatters.formatDecimal(nextV, decimals = 2)
                            specRepUError = null
                            specRepVError = null
                        },
                    )
                    BuildStudioLegacyReflectanceCard(
                        glossiness = glossiness,
                        environmentIntensity = envIntensity,
                        specR = specR,
                        specG = specG,
                        specB = specB,
                        enabled = canEditLegacyMaterial,
                        colorSampler = colorSampler,
                        onGlossinessChange = { glossiness = it },
                        onEnvironmentChange = { envIntensity = it },
                        onSpecRChange = { specR = it },
                        onSpecGChange = { specG = it },
                        onSpecBChange = { specB = it },
                    )
                    if (specMapUuidStr.isBlank()) {
                        BuildStudioLegacyShininessChips(
                            shininess = shininess,
                            enabled = canEditTexture,
                            onShininessChange = { shininess = it },
                        )
                    }
                }
            }
            ThemedButton(
                enabled = canEditTexture && !legacyMaterialInFlight,
                onClick = {
                    livePreviewRevision = 0
                    livePreviewBaselineSnapshot = null
                    livePreviewCommittedDuringGesture = false
                    val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(texUuidStr)
                    val parsedRepU = LocaleFormatters.parseDecimalFloat(repU)
                    val parsedRepV = LocaleFormatters.parseDecimalFloat(repV)
                    repUError = if (parsedRepU == null) invalidNumberMsg else null
                    repVError = if (parsedRepV == null) invalidNumberMsg else null
                    if (parsedTex == null) {
                        legacyTexUuidError = invalidUuidMsg
                        showLegacyManualUuid = true
                        legacyChannel = LegacyMaterialChannel.DIFFUSE
                        onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_invalid_texture_uuid", "Invalid Texture UUID. %1\$s"), invalidUuidMsg), true)
                        return@ThemedButton
                    }
                    legacyTexUuidError = null
                    if (parsedRepU == null || parsedRepV == null) {
                        legacyChannel = LegacyMaterialChannel.DIFFUSE
                        onStatus(fixInvalidNumbersStatus, true)
                        return@ThemedButton
                    }
                    val updatedTe =
                        buildUpdatedLegacyTextureEntry(
                            te = te,
                            faceIdx = faceIdx,
                            curFace = curFace,
                            textureId = parsedTex,
                            color = floatArrayOf(tintR, tintG, tintB, alpha),
                            repeatU = parsedRepU,
                            repeatV = parsedRepV,
                            glow = glow,
                            offsetU = offU,
                            offsetV = offV,
                            rotationDeg = rotationDeg,
                            fullbright = fullbright,
                            bumpiness = bumpiness,
                            shininess = shininess,
                            texGen = texGen,
                        )
                    if (!canEditLegacyMaterial) {
                        applyLegacyTextureEntryUpdate(
                            backend = backend,
                            localId = liveObject.localId,
                            updatedTe = updatedTe,
                            extendedFields = extendedFields,
                            updatedStatusMsg = resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_updated_texture", "Updated texture & appearance")),
                            onRecordTextureEdit = onRecordTextureEdit,
                            onStatus = onStatus,
                            onApplied = { onBufferedEditsDirtyChange(false) },
                        )
                        return@ThemedButton
                    }

                    val parsedNormRes = BuildStudioTextureLogic.parseOptionalUuid(normMapUuidStr)
                    if (parsedNormRes.isFailure) {
                        normMapUuidError = invalidUuidMsg
                        showNormManualUuid = true
                        legacyChannel = LegacyMaterialChannel.BUMPINESS
                        onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_invalid_texture_uuid", "Invalid Texture UUID. %1\$s"), invalidUuidMsg), true)
                        return@ThemedButton
                    }
                    val parsedNormId = parsedNormRes.getOrNull()
                    if (parsedNormId != null && LocalTextureRegistry.isLocalTextureId(parsedNormId)) {
                        normMapUuidError = localTexMaterialErrorMsg
                        showNormManualUuid = true
                        legacyChannel = LegacyMaterialChannel.BUMPINESS
                        onStatus(localTexMaterialErrorMsg, true)
                        return@ThemedButton
                    }
                    normMapUuidError = null

                    val parsedSpecRes = BuildStudioTextureLogic.parseOptionalUuid(specMapUuidStr)
                    if (parsedSpecRes.isFailure) {
                        specMapUuidError = invalidUuidMsg
                        showSpecManualUuid = true
                        legacyChannel = LegacyMaterialChannel.SHININESS
                        onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_invalid_texture_uuid", "Invalid Texture UUID. %1\$s"), invalidUuidMsg), true)
                        return@ThemedButton
                    }
                    val parsedSpecId = parsedSpecRes.getOrNull()
                    if (parsedSpecId != null && LocalTextureRegistry.isLocalTextureId(parsedSpecId)) {
                        specMapUuidError = localTexMaterialErrorMsg
                        showSpecManualUuid = true
                        legacyChannel = LegacyMaterialChannel.SHININESS
                        onStatus(localTexMaterialErrorMsg, true)
                        return@ThemedButton
                    }
                    specMapUuidError = null

                    val parsedNormRepU = LocaleFormatters.parseDecimalFloat(normRepU)
                    val parsedNormRepV = LocaleFormatters.parseDecimalFloat(normRepV)
                    normRepUError = if (parsedNormRepU == null) invalidNumberMsg else null
                    normRepVError = if (parsedNormRepV == null) invalidNumberMsg else null
                    if (parsedNormRepU == null || parsedNormRepV == null) {
                        legacyChannel = LegacyMaterialChannel.BUMPINESS
                        onStatus(fixInvalidNumbersStatus, true)
                        return@ThemedButton
                    }
                    val parsedSpecRepU = LocaleFormatters.parseDecimalFloat(specRepU)
                    val parsedSpecRepV = LocaleFormatters.parseDecimalFloat(specRepV)
                    specRepUError = if (parsedSpecRepU == null) invalidNumberMsg else null
                    specRepVError = if (parsedSpecRepV == null) invalidNumberMsg else null
                    if (parsedSpecRepU == null || parsedSpecRepV == null) {
                        legacyChannel = LegacyMaterialChannel.SHININESS
                        onStatus(fixInvalidNumbersStatus, true)
                        return@ThemedButton
                    }

                    val draftLegacyMaterial = LegacyMaterial(
                        diffuseAlphaMode = diffuseAlphaMode,
                        alphaMaskCutoff = alphaMaskCutoff.coerceIn(0, 255),
                        normMap = parsedNormId,
                        normTransform = TextureTransform(
                            offsetU = normOffU,
                            offsetV = normOffV,
                            scaleU = parsedNormRepU,
                            scaleV = parsedNormRepV,
                            rotation = BuildStudioTextureLogic.degreesToRadians(normRotDeg),
                        ),
                        specMap = parsedSpecId,
                        specTransform = TextureTransform(
                            offsetU = specOffU,
                            offsetV = specOffV,
                            scaleU = parsedSpecRepU,
                            scaleV = parsedSpecRepV,
                            rotation = BuildStudioTextureLogic.degreesToRadians(specRotDeg),
                        ),
                        specColorR = specR.coerceIn(0f, 1f),
                        specColorG = specG.coerceIn(0f, 1f),
                        specColorB = specB.coerceIn(0f, 1f),
                        specColorA = 1f,
                        specExp = glossiness.coerceIn(0, 255),
                        envIntensity = envIntensity.coerceIn(0, 255),
                    )
                    val shouldCommitLegacy = BuildStudioTextureLogic.shouldCommitLegacyMaterial(
                        baseline = curLegacyMaterial,
                        draft = draftLegacyMaterial,
                    )
                    if (!shouldCommitLegacy) {
                        applyLegacyTextureEntryUpdate(
                            backend = backend,
                            localId = liveObject.localId,
                            updatedTe = updatedTe,
                            extendedFields = extendedFields,
                            updatedStatusMsg = resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_updated_texture", "Updated texture & appearance")),
                            onRecordTextureEdit = onRecordTextureEdit,
                            onStatus = onStatus,
                            onApplied = { onBufferedEditsDirtyChange(false) },
                        )
                        return@ThemedButton
                    }

                    val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(faceIdx, faceCount)
                    val materialToCommit = if (BuildStudioTextureLogic.isDefaultLegacyMaterial(draftLegacyMaterial)) {
                        null
                    } else {
                        draftLegacyMaterial
                    }
                    val prevTexSnap = extendedFields.textureSnapshot
                    val nextTexSnap = BuildTextureSnapshot.from(updatedTe)
                    val prevMatMap = extendedFields.legacyMaterialSnapshot.faces.toMutableMap()
                    if (curLegacyMaterial != null) {
                        for (f in targetFaces) {
                            prevMatMap.putIfAbsent(f, curLegacyMaterial)
                        }
                    }
                    val prevMatSnap = BuildLegacyMaterialSnapshot(faces = prevMatMap)
                    val nextMatMap = prevMatMap.toMutableMap()
                    for (f in targetFaces) {
                        if (materialToCommit == null) {
                            val _ = nextMatMap.remove(f)
                        } else {
                            nextMatMap[f] = materialToCommit
                        }
                    }
                    val nextMatSnap = BuildLegacyMaterialSnapshot(faces = nextMatMap)

                    legacyMaterialInFlight = true
                    scope.launch {
                        try {
                            val teOk = if (updatedTe != te) {
                                backend.updateObjectTextureEntry(liveObject.localId, updatedTe) {
                                    onStatus(it, true)
                                }
                            } else {
                                true
                            }
                            if (!teOk) return@launch
                            val matOk = backend.commitLegacyMaterialEdit(
                                localId = liveObject.localId,
                                faceIndices = targetFaces,
                                material = materialToCommit,
                                onError = { onStatus(it, true) },
                            )
                            if (matOk) {
                                extendedFields.textureSnapshot = nextTexSnap
                                extendedFields.legacyMaterialSnapshot = nextMatSnap
                                onBufferedEditsDirtyChange(false)
                                onRecordLegacyMaterialEdit(prevTexSnap, nextTexSnap, prevMatSnap, nextMatSnap)
                                sceneVersion = backend.sceneVersion
                                onSceneVersionRefresh?.invoke()
                                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_updated_texture", "Updated texture & appearance")), false)
                            }
                        } finally {
                            legacyMaterialInFlight = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_apply_texture"),
            ) { Text(viewerStringResource("world_build_studio_apply_texture_material", "Apply Texture & Material")) }
        }

        TextureEditMode.PBR -> {
            BuildStudioPbrSection(
                backend = backend,
                liveObject = liveObject,
                faceIdx = faceIdx,
                faceCount = faceCount,
                sceneVersion = sceneVersion,
                capabilities = capabilities,
                assetDisplayNames = assetDisplayNames,
                isConnected = canEditTexture,
                onOpenAssetPicker = onOpenAssetPicker,
                onOpenSlottedAssetPicker = onOpenSlottedAssetPicker,
                onRecordPbrMaterialEdit = { prevPbr, nextPbr ->
                    extendedFields.pbrMaterialSnapshot = nextPbr
                    onRecordPbrMaterialEdit(
                        extendedFields.textureSnapshot,
                        extendedFields.textureSnapshot,
                        extendedFields.legacyMaterialSnapshot,
                        extendedFields.legacyMaterialSnapshot,
                        prevPbr,
                        nextPbr,
                    )
                },
                onStatus = onStatus,
                onSceneVersionRefresh = {
                    sceneVersion = backend.sceneVersion
                    onSceneVersionRefresh?.invoke()
                },
                materialEnv = materialEnv,
                colorSampler = colorSampler,
                onClose = onClose,
            )
        }

        TextureEditMode.MEDIA -> {
            BuildStudioMediaSection(
                backend = backend,
                liveObject = liveObject,
                faceIdx = faceIdx,
                faceCount = faceCount,
                textureEntry = te,
                capabilities = capabilities,
                canModifyObject = canModifyObject,
                readOnlyMsg = readOnlyMsg,
                onTextureEntryUpdated = { prevTe, nextTe ->
                    val prevSnap = BuildTextureSnapshot.from(prevTe)
                    val nextSnap = BuildTextureSnapshot.from(nextTe)
                    extendedFields.textureSnapshot = nextSnap
                    onRecordTextureEdit(prevSnap, nextSnap)
                },
                onStatus = onStatus,
                onSceneVersionRefresh = {
                    sceneVersion = backend.sceneVersion
                    onSceneVersionRefresh?.invoke()
                },
                materialEnv = materialEnv,
                onBufferedEditsDirtyChange = { dirty ->
                    hasBufferedMediaEdits = dirty
                    onBufferedMediaDirtyChange?.invoke(dirty)
                },
                resetRevision = resetRevision,
            )
        }
    }

    if (showLocalTexturePicker && resolvedTextureStore != null && materialEnv.canApplyLocalTexture) {
        BuildStudioLocalTexturePickerHost(
            dependencies = materialEnv.localTexturePickerDependencies,
            textureStore = resolvedTextureStore,
            liveObjectLocalId = liveObject.localId,
            faceIdx = faceIdx,
            onApplyLocalTextureOverride = materialEnv::applyLocalTextureOverride,
            onApplied = { entry ->
                texUuidStr = entry.id.toString()
                pickedLegacyTexName = entry.displayName
                legacyTexUuidError = null
                sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
                showLocalTexturePicker = false
            },
            onStatus = onStatus,
            onPromoteToUpload = if (materialEnv.supportsUploadPromotion) {
                { localId ->
                    showLocalTexturePicker = false
                    materialEnv.promoteLocalTextureToUpload(localId)
                    onClose()
                }
            } else {
                null
            },
            onDismiss = { showLocalTexturePicker = false },
        )
    }
}

private fun buildUpdatedLegacyTextureEntry(
    te: TextureEntry,
    faceIdx: Int,
    curFace: FaceAppearance,
    textureId: UUID,
    color: FloatArray,
    repeatU: Float,
    repeatV: Float,
    glow: Float,
    offsetU: Float,
    offsetV: Float,
    rotationDeg: Float,
    fullbright: Boolean,
    bumpiness: Int,
    shininess: Int,
    texGen: Int,
): TextureEntry {
    val updatedFace =
        curFace.copy(
            textureId = textureId,
            color = color,
            repeatU = repeatU,
            repeatV = repeatV,
            glow = glow,
            offsetU = offsetU,
            offsetV = offsetV,
            rotation = BuildStudioTextureLogic.degreesToRadians(rotationDeg),
            fullbright = fullbright,
            bumpiness = bumpiness,
            shininess = shininess,
            texGen = texGen,
        )
    return BuildStudioTextureLogic.applyLegacyFaceToEntry(
        entry = te,
        faceIdx = faceIdx,
        updatedFace = updatedFace,
    )
}

private fun applyLegacyTextureEntryUpdate(
    backend: BuildMutationBackend,
    localId: Long,
    updatedTe: TextureEntry,
    extendedFields: BuildStudioExtendedFields,
    updatedStatusMsg: String,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onApplied: () -> Unit = {},
) {
    val ok = backend.updateObjectTextureEntry(localId, updatedTe) { onStatus(it, true) }
    if (ok) {
        val prevTex = extendedFields.textureSnapshot
        val nextTex = BuildTextureSnapshot.from(updatedTe)
        extendedFields.textureSnapshot = nextTex
        onApplied()
        onRecordTextureEdit(prevTex, nextTex)
        onStatus(updatedStatusMsg, false)
    }
}

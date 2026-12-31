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
import androidx.compose.runtime.Stable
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
    val diffuseState = remember(faceIdx, liveObject.localId, historyRevision, resetRevision) {
        BuildStudioDiffuseDraftState(curFace)
    }
    var showLegacyManualUuid by remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    var livePreviewEnabled by remember(faceIdx, liveObject.localId) { mutableStateOf(true) }
    var diffuseNumericExpanded by remember(faceIdx, liveObject.localId) { mutableStateOf(true) }

    // ---- Legacy Blinn-Phong material state (RenderMaterials) ----
    val legacyMatState = remember(faceIdx, liveObject.localId, historyRevision, curLegacyMaterial, resetRevision) {
        BuildStudioLegacyMaterialDraftState(curLegacyMaterial)
    }
    var showNormManualUuid by remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    var showSpecManualUuid by remember(faceIdx, liveObject.localId) { mutableStateOf(false) }
    var hasBufferedMediaEdits by remember(liveObject.localId) { mutableStateOf(false) }
    val hasBufferedLegacyEdits = hasBufferedLegacyTextureOrMaterialEdits(
        baselineFace = curFace,
        baselineMaterial = curLegacyMaterial,
        texUuidStr = diffuseState.texUuidStr,
        repU = diffuseState.repU,
        repV = diffuseState.repV,
        offU = diffuseState.offU,
        offV = diffuseState.offV,
        rotationDeg = diffuseState.rotationDeg,
        glow = diffuseState.glow,
        fullbright = diffuseState.fullbright,
        texGen = diffuseState.texGen,
        shininess = diffuseState.shininess,
        bumpiness = diffuseState.bumpiness,
        tintR = diffuseState.tintR,
        tintG = diffuseState.tintG,
        tintB = diffuseState.tintB,
        alpha = diffuseState.alpha,
        diffuseAlphaMode = legacyMatState.diffuseAlphaMode,
        alphaMaskCutoff = legacyMatState.alphaMaskCutoff,
        normMapUuidStr = legacyMatState.normMapUuidStr,
        normRepU = legacyMatState.normRepU,
        normRepV = legacyMatState.normRepV,
        normOffU = legacyMatState.normOffU,
        normOffV = legacyMatState.normOffV,
        normRotDeg = legacyMatState.normRotDeg,
        specMapUuidStr = legacyMatState.specMapUuidStr,
        specRepU = legacyMatState.specRepU,
        specRepV = legacyMatState.specRepV,
        specOffU = legacyMatState.specOffU,
        specOffV = legacyMatState.specOffV,
        specRotDeg = legacyMatState.specRotDeg,
        glossiness = legacyMatState.glossiness,
        envIntensity = legacyMatState.envIntensity,
        specR = legacyMatState.specR,
        specG = legacyMatState.specG,
        specB = legacyMatState.specB,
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
        diffuseState.livePreviewRevision,
        livePreviewEnabled,
        canEditTexture,
        faceIdx,
        liveObject.localId,
        historyRevision,
        resetRevision,
    ) {
        if (diffuseState.livePreviewRevision == 0 || !livePreviewEnabled || !canEditTexture) return@LaunchedEffect
        delay(BuildStudioTextureLogic.UV_LIVE_PREVIEW_DEBOUNCE_MS)
        val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(diffuseState.texUuidStr) ?: return@LaunchedEffect
        val parsedRepU = LocaleFormatters.parseDecimalFloat(diffuseState.repU) ?: return@LaunchedEffect
        val parsedRepV = LocaleFormatters.parseDecimalFloat(diffuseState.repV) ?: return@LaunchedEffect
        val updatedTe = buildUpdatedLegacyTextureEntry(
            te = te,
            faceIdx = faceIdx,
            curFace = curFace,
            textureId = parsedTex,
            color = floatArrayOf(diffuseState.tintR, diffuseState.tintG, diffuseState.tintB, diffuseState.alpha),
            repeatU = parsedRepU,
            repeatV = parsedRepV,
            glow = diffuseState.glow,
            offsetU = diffuseState.offU,
            offsetV = diffuseState.offV,
            rotationDeg = diffuseState.rotationDeg,
            fullbright = diffuseState.fullbright,
            bumpiness = diffuseState.bumpiness,
            shininess = diffuseState.shininess,
            texGen = diffuseState.texGen,
        )
        if (updatedTe != te) {
            val ok = backend.updateObjectTextureEntry(liveObject.localId, updatedTe) { onStatus(it, true) }
            if (ok) {
                val nextSnap = BuildTextureSnapshot.from(updatedTe)
                extendedFields.textureSnapshot = nextSnap
                sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
                if (!diffuseState.isDiffuseUvGestureActive) {
                    val baseline = diffuseState.livePreviewBaselineSnapshot
                    diffuseState.livePreviewBaselineSnapshot = null
                    diffuseState.livePreviewCommittedDuringGesture = false
                    if (baseline != null && baseline != nextSnap) {
                        currentOnRecordTextureEdit(baseline, nextSnap)
                    }
                } else {
                    diffuseState.livePreviewCommittedDuringGesture = true
                }
            }
        }
    }
    LaunchedEffect(diffuseState.isDiffuseUvGestureActive) {
        if (!diffuseState.isDiffuseUvGestureActive && diffuseState.livePreviewCommittedDuringGesture) {
            val baseline = diffuseState.livePreviewBaselineSnapshot
            val currentSnap = extendedFields.textureSnapshot
            diffuseState.livePreviewBaselineSnapshot = null
            diffuseState.livePreviewCommittedDuringGesture = false
            if (baseline != null && baseline != currentSnap) {
                currentOnRecordTextureEdit(baseline, currentSnap)
            }
        }
    }
    DisposableEffect(liveObject.localId, faceIdx, historyRevision, resetRevision) {
        onDispose {
            if (diffuseState.livePreviewCommittedDuringGesture) {
                val baseline = diffuseState.livePreviewBaselineSnapshot
                val currentSnap = extendedFields.textureSnapshot
                diffuseState.livePreviewBaselineSnapshot = null
                diffuseState.livePreviewCommittedDuringGesture = false
                if (baseline != null && baseline != currentSnap) {
                    currentOnRecordTextureEdit(baseline, currentSnap)
                }
            }
        }
    }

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
        BuildStudioTextureSwatchSection(
            backend = backend,
            liveObject = liveObject,
            curFace = curFace,
            faceIdx = faceIdx,
            faceCount = faceCount,
            extendedFields = extendedFields,
            capabilities = capabilities,
            assetDisplayNames = assetDisplayNames,
            canMutate = canMutate,
            canModifyObject = canModifyObject,
            readOnlyMsg = readOnlyMsg,
            onStartFaceDropper = onStartFaceDropper,
            onRecordTextureEdit = onRecordTextureEdit,
            onRecordLegacyMaterialEdit = onRecordLegacyMaterialEdit,
            onRecordPbrMaterialEdit = onRecordPbrMaterialEdit,
            onStatus = onStatus,
            onSceneVersionRefresh = {
                sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
            },
            materialEnv = materialEnv,
            swatchSession = swatchSession,
        )
    }

    when (textureMode) {
        TextureEditMode.LEGACY -> {
            BuildStudioLegacyTextureSection(
                backend = backend,
                liveObject = liveObject,
                effectiveSelectedIds = effectiveSelectedIds,
                te = te,
                curFace = curFace,
                curLegacyMaterial = curLegacyMaterial,
                faceIdx = faceIdx,
                faceCount = faceCount,
                extendedFields = extendedFields,
                historyRevision = historyRevision,
                copiedFace = copiedFace,
                onCopiedFaceChange = onCopiedFaceChange,
                assetDisplayNames = assetDisplayNames,
                localTextureEntries = localTextureEntries,
                resolvedTextureStore = resolvedTextureStore,
                canEditTexture = canEditTexture,
                canEditLegacyMaterial = canEditLegacyMaterial,
                showMissingRenderMaterialsBanner = showMissingRenderMaterialsBanner,
                legacyChannel = legacyChannel,
                onLegacyChannelChange = { legacyChannel = it },
                legacyMaterialInFlight = legacyMaterialInFlight,
                onLegacyMaterialInFlightChange = { legacyMaterialInFlight = it },
                diffuseState = diffuseState,
                legacyMatState = legacyMatState,
                showLegacyManualUuid = showLegacyManualUuid,
                onToggleLegacyManualUuid = { showLegacyManualUuid = !showLegacyManualUuid },
                onForceShowLegacyManualUuid = { showLegacyManualUuid = true },
                showNormManualUuid = showNormManualUuid,
                onToggleNormManualUuid = { showNormManualUuid = !showNormManualUuid },
                onForceShowNormManualUuid = { showNormManualUuid = true },
                showSpecManualUuid = showSpecManualUuid,
                onToggleSpecManualUuid = { showSpecManualUuid = !showSpecManualUuid },
                onForceShowSpecManualUuid = { showSpecManualUuid = true },
                livePreviewEnabled = livePreviewEnabled,
                onLivePreviewEnabledChange = { livePreviewEnabled = it },
                diffuseNumericExpanded = diffuseNumericExpanded,
                onToggleDiffuseNumericExpanded = { diffuseNumericExpanded = !diffuseNumericExpanded },
                onOpenLocalTexturePicker = { showLocalTexturePicker = true },
                onOpenAssetPicker = onOpenAssetPicker,
                onOpenSlottedAssetPicker = onOpenSlottedAssetPicker,
                onRecordTextureEdit = onRecordTextureEdit,
                onRecordLegacyMaterialEdit = onRecordLegacyMaterialEdit,
                onBufferedEditsDirtyChange = onBufferedEditsDirtyChange,
                onStatus = onStatus,
                onClose = onClose,
                onSceneVersionRefresh = {
                    sceneVersion = backend.sceneVersion
                    onSceneVersionRefresh?.invoke()
                },
                materialEnv = materialEnv,
                colorSampler = colorSampler,
            )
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
                diffuseState.texUuidStr = entry.id.toString()
                diffuseState.pickedLegacyTexName = entry.displayName
                diffuseState.legacyTexUuidError = null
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

@Stable
private class BuildStudioDiffuseDraftState(initialFace: FaceAppearance) {
    var texUuidStr by mutableStateOf(initialFace.textureId.toString())
    var pickedLegacyTexName by mutableStateOf<String?>(null)
    var legacyTexUuidError by mutableStateOf<String?>(null)
    var repU by mutableStateOf(LocaleFormatters.formatDecimal(initialFace.repeatU, decimals = 2))
    var repV by mutableStateOf(LocaleFormatters.formatDecimal(initialFace.repeatV, decimals = 2))
    var repUError by mutableStateOf<String?>(null)
    var repVError by mutableStateOf<String?>(null)
    var offU by mutableFloatStateOf(initialFace.offsetU)
    var offV by mutableFloatStateOf(initialFace.offsetV)
    var rotationDeg by mutableFloatStateOf(BuildStudioTextureLogic.radiansToNormalizedDegrees(initialFace.rotation))
    var isDiffuseUvGestureActive by mutableStateOf(false)
    var livePreviewRevision by mutableIntStateOf(0)
    var livePreviewBaselineSnapshot by mutableStateOf<BuildTextureSnapshot?>(null)
    var livePreviewCommittedDuringGesture by mutableStateOf(false)
    var glow by mutableFloatStateOf(initialFace.glow)
    var fullbright by mutableStateOf(initialFace.fullbright)
    var texGen by mutableIntStateOf(initialFace.texGen)
    var shininess by mutableIntStateOf(initialFace.shininess)
    var bumpiness by mutableIntStateOf(initialFace.bumpiness)
    var tintR by mutableFloatStateOf(initialFace.color.getOrNull(0) ?: 1f)
    var tintG by mutableFloatStateOf(initialFace.color.getOrNull(1) ?: 1f)
    var tintB by mutableFloatStateOf(initialFace.color.getOrNull(2) ?: 1f)
    var alpha by mutableFloatStateOf(initialFace.color.getOrNull(3) ?: 1f)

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
    }
}

@Stable
private class BuildStudioLegacyMaterialDraftState(initialMaterial: LegacyMaterial?) {
    var diffuseAlphaMode by mutableStateOf(initialMaterial?.diffuseAlphaMode ?: LegacyAlphaMode.BLEND)
    var alphaMaskCutoff by mutableIntStateOf(initialMaterial?.alphaMaskCutoff ?: 0)
    var normMapUuidStr by mutableStateOf(initialMaterial?.normMap?.toString().orEmpty())
    var pickedNormMapName by mutableStateOf<String?>(null)
    var normMapUuidError by mutableStateOf<String?>(null)
    var normRepU by mutableStateOf(LocaleFormatters.formatDecimal(initialMaterial?.normTransform?.scaleU ?: 1f, decimals = 2))
    var normRepV by mutableStateOf(LocaleFormatters.formatDecimal(initialMaterial?.normTransform?.scaleV ?: 1f, decimals = 2))
    var normRepUError by mutableStateOf<String?>(null)
    var normRepVError by mutableStateOf<String?>(null)
    var normOffU by mutableFloatStateOf(initialMaterial?.normTransform?.offsetU ?: 0f)
    var normOffV by mutableFloatStateOf(initialMaterial?.normTransform?.offsetV ?: 0f)
    var normRotDeg by mutableFloatStateOf(
        BuildStudioTextureLogic.radiansToNormalizedDegrees(initialMaterial?.normTransform?.rotation ?: 0f),
    )
    var specMapUuidStr by mutableStateOf(initialMaterial?.specMap?.toString().orEmpty())
    var pickedSpecMapName by mutableStateOf<String?>(null)
    var specMapUuidError by mutableStateOf<String?>(null)
    var specRepU by mutableStateOf(LocaleFormatters.formatDecimal(initialMaterial?.specTransform?.scaleU ?: 1f, decimals = 2))
    var specRepV by mutableStateOf(LocaleFormatters.formatDecimal(initialMaterial?.specTransform?.scaleV ?: 1f, decimals = 2))
    var specRepUError by mutableStateOf<String?>(null)
    var specRepVError by mutableStateOf<String?>(null)
    var specOffU by mutableFloatStateOf(initialMaterial?.specTransform?.offsetU ?: 0f)
    var specOffV by mutableFloatStateOf(initialMaterial?.specTransform?.offsetV ?: 0f)
    var specRotDeg by mutableFloatStateOf(
        BuildStudioTextureLogic.radiansToNormalizedDegrees(initialMaterial?.specTransform?.rotation ?: 0f),
    )
    var glossiness by mutableIntStateOf(initialMaterial?.specExp ?: LegacyMaterial.DEFAULT_SPEC_EXP)
    var envIntensity by mutableIntStateOf(initialMaterial?.envIntensity ?: LegacyMaterial.DEFAULT_ENV_INTENSITY)
    var specR by mutableFloatStateOf(initialMaterial?.specColorR ?: 1f)
    var specG by mutableFloatStateOf(initialMaterial?.specColorG ?: 1f)
    var specB by mutableFloatStateOf(initialMaterial?.specColorB ?: 1f)
}

@Composable
private fun BuildStudioTextureSwatchSection(
    backend: BuildMutationBackend,
    liveObject: SimObject,
    curFace: FaceAppearance,
    faceIdx: Int,
    faceCount: Int,
    extendedFields: BuildStudioExtendedFields,
    capabilities: Map<String, String>,
    assetDisplayNames: Map<UUID, String>,
    canMutate: Boolean,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    onStartFaceDropper: (() -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        prevTex: BuildTextureSnapshot,
        nextTex: BuildTextureSnapshot,
        prevMat: BuildLegacyMaterialSnapshot,
        nextMat: BuildLegacyMaterialSnapshot,
    ) -> Unit,
    onRecordPbrMaterialEdit: (
        prevTex: BuildTextureSnapshot,
        nextTex: BuildTextureSnapshot,
        prevLegacy: BuildLegacyMaterialSnapshot,
        nextLegacy: BuildLegacyMaterialSnapshot,
        prevPbr: BuildPbrMaterialSnapshot,
        nextPbr: BuildPbrMaterialSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: () -> Unit,
    materialEnv: BuildMaterialEnvironment,
    swatchSession: BuildStudioMaterialSwatchSession,
) {
    val resources = LocalContext.current.resources
    val scope = rememberCoroutineScope()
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
                            onSceneVersionRefresh()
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
}

@Composable
private fun BuildStudioLegacyTextureSection(
    backend: BuildMutationBackend,
    liveObject: SimObject,
    effectiveSelectedIds: List<Long>,
    te: TextureEntry,
    curFace: FaceAppearance,
    curLegacyMaterial: LegacyMaterial?,
    faceIdx: Int,
    faceCount: Int,
    extendedFields: BuildStudioExtendedFields,
    historyRevision: Int,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    assetDisplayNames: Map<UUID, String>,
    localTextureEntries: List<app.linkpoint.core.image.LocalTextureEntry>,
    resolvedTextureStore: app.linkpoint.core.image.LocalTextureStore?,
    canEditTexture: Boolean,
    canEditLegacyMaterial: Boolean,
    showMissingRenderMaterialsBanner: Boolean,
    legacyChannel: LegacyMaterialChannel,
    onLegacyChannelChange: (LegacyMaterialChannel) -> Unit,
    legacyMaterialInFlight: Boolean,
    onLegacyMaterialInFlightChange: (Boolean) -> Unit,
    diffuseState: BuildStudioDiffuseDraftState,
    legacyMatState: BuildStudioLegacyMaterialDraftState,
    showLegacyManualUuid: Boolean,
    onToggleLegacyManualUuid: () -> Unit,
    onForceShowLegacyManualUuid: () -> Unit,
    showNormManualUuid: Boolean,
    onToggleNormManualUuid: () -> Unit,
    onForceShowNormManualUuid: () -> Unit,
    showSpecManualUuid: Boolean,
    onToggleSpecManualUuid: () -> Unit,
    onForceShowSpecManualUuid: () -> Unit,
    livePreviewEnabled: Boolean,
    onLivePreviewEnabledChange: (Boolean) -> Unit,
    diffuseNumericExpanded: Boolean,
    onToggleDiffuseNumericExpanded: () -> Unit,
    onOpenLocalTexturePicker: () -> Unit,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        prevTex: BuildTextureSnapshot,
        nextTex: BuildTextureSnapshot,
        prevMat: BuildLegacyMaterialSnapshot,
        nextMat: BuildLegacyMaterialSnapshot,
    ) -> Unit,
    onBufferedEditsDirtyChange: (Boolean) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    onSceneVersionRefresh: () -> Unit,
    materialEnv: BuildMaterialEnvironment,
    colorSampler: BuildStudioColorSamplerState?,
) {
    val pickTextureTitle = viewerStringResource("world_build_studio_picker_title_texture", "Pick Texture")
    val pickNormalMapTitle = viewerStringResource("world_build_studio_normal_map", "Normal Map")
    val pickSpecularMapTitle = viewerStringResource("world_build_studio_specular_map", "Specular Map")
    val faceCopiedStatus = viewerStringResource("world_build_studio_face_copied_status", "Copied face appearance parameters")
    val facePastedStatus = viewerStringResource("world_build_studio_face_pasted_status", "Pasted face parameters — tap Apply to send")

    AdaptiveActionButtonGroup(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { buttonModifier ->
        ThemedButton(
            onClick = {
                val sourceFace = curFace.copy(
                    textureId = BuildStudioTextureLogic.parseRequiredUuid(diffuseState.texUuidStr) ?: curFace.textureId,
                    color = floatArrayOf(diffuseState.tintR, diffuseState.tintG, diffuseState.tintB, diffuseState.alpha),
                    repeatU = LocaleFormatters.parseDecimalFloat(diffuseState.repU) ?: curFace.repeatU,
                    repeatV = LocaleFormatters.parseDecimalFloat(diffuseState.repV) ?: curFace.repeatV,
                    glow = diffuseState.glow,
                    offsetU = diffuseState.offU,
                    offsetV = diffuseState.offV,
                    rotation = BuildStudioTextureLogic.degreesToRadians(diffuseState.rotationDeg),
                    fullbright = diffuseState.fullbright,
                    bumpiness = diffuseState.bumpiness,
                    shininess = diffuseState.shininess,
                    texGen = diffuseState.texGen,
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
                diffuseState.applyPastedFace(pasted)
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
        onSelectChannel = onLegacyChannelChange,
    )
    if (showMissingRenderMaterialsBanner) {
        BuildStudioLegacyMaterialCapabilityBanner()
    }
    when (legacyChannel) {
        LegacyMaterialChannel.DIFFUSE -> {
            BuildStudioLegacyDiffuseChannelSection(
                backend = backend,
                liveObject = liveObject,
                effectiveSelectedIds = effectiveSelectedIds,
                te = te,
                curFace = curFace,
                faceIdx = faceIdx,
                extendedFields = extendedFields,
                assetDisplayNames = assetDisplayNames,
                localTextureEntries = localTextureEntries,
                resolvedTextureStore = resolvedTextureStore,
                canEditTexture = canEditTexture,
                canEditLegacyMaterial = canEditLegacyMaterial,
                diffuseState = diffuseState,
                legacyMatState = legacyMatState,
                showLegacyManualUuid = showLegacyManualUuid,
                onToggleLegacyManualUuid = onToggleLegacyManualUuid,
                livePreviewEnabled = livePreviewEnabled,
                onLivePreviewEnabledChange = onLivePreviewEnabledChange,
                diffuseNumericExpanded = diffuseNumericExpanded,
                onToggleDiffuseNumericExpanded = onToggleDiffuseNumericExpanded,
                pickTextureTitle = pickTextureTitle,
                onOpenLocalTexturePicker = onOpenLocalTexturePicker,
                onOpenAssetPicker = onOpenAssetPicker,
                onOpenSlottedAssetPicker = onOpenSlottedAssetPicker,
                onRecordTextureEdit = onRecordTextureEdit,
                onStatus = onStatus,
                onClose = onClose,
                onSceneVersionRefresh = onSceneVersionRefresh,
                materialEnv = materialEnv,
                colorSampler = colorSampler,
            )
        }

        LegacyMaterialChannel.BUMPINESS -> {
            BuildStudioLegacyMapCard(
                title = viewerStringResource("world_build_studio_normal_map", "Normal Map"),
                tagPrefix = "build_legacy_normal",
                worldInput = materialEnv.worldInput,
                enabled = canEditLegacyMaterial,
                supportsInventoryBrowse = backend.supportsServerInventory,
                uuidStr = legacyMatState.normMapUuidStr,
                pickedAssetName = legacyMatState.pickedNormMapName,
                assetDisplayNames = assetDisplayNames,
                showManualUuid = showNormManualUuid,
                uuidError = legacyMatState.normMapUuidError,
                onToggleManualUuid = onToggleNormManualUuid,
                onManualUuidChange = {
                    legacyMatState.normMapUuidStr = it.trim()
                    legacyMatState.pickedNormMapName = null
                    legacyMatState.normMapUuidError = null
                },
                onBrowseInventory = {
                    val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                        legacyMatState.normMapUuidStr = assetId.toString()
                        legacyMatState.pickedNormMapName = itemName
                        legacyMatState.normMapUuidError = null
                    }
                    onOpenSlottedAssetPicker?.invoke(
                        InventoryActionLogic.ASSET_TEXTURE,
                        pickNormalMapTitle,
                        OfflineAssetPickerSlot.LEGACY_NORMAL,
                        onPicked,
                    ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickNormalMapTitle, onPicked)
                },
                onClear = {
                    legacyMatState.normMapUuidStr = ""
                    legacyMatState.pickedNormMapName = null
                    legacyMatState.normMapUuidError = null
                },
            )
            BuildStudioLegacyUvCard(
                title = viewerStringResource("world_build_studio_normal_uv", "Normal UV"),
                tagPrefix = "build_legacy_normal",
                worldInput = materialEnv.worldInput,
                enabled = canEditLegacyMaterial,
                repU = legacyMatState.normRepU,
                repV = legacyMatState.normRepV,
                repUError = legacyMatState.normRepUError,
                repVError = legacyMatState.normRepVError,
                offU = legacyMatState.normOffU,
                offV = legacyMatState.normOffV,
                rotDeg = legacyMatState.normRotDeg,
                onRepUChange = {
                    legacyMatState.normRepU = it
                    legacyMatState.normRepUError = null
                },
                onRepVChange = {
                    legacyMatState.normRepV = it
                    legacyMatState.normRepVError = null
                },
                onOffUChange = { legacyMatState.normOffU = it },
                onOffVChange = { legacyMatState.normOffV = it },
                onRotDegChange = { legacyMatState.normRotDeg = it },
                onSyncWithDiffuse = {
                    legacyMatState.normRepU = diffuseState.repU
                    legacyMatState.normRepV = diffuseState.repV
                    legacyMatState.normRepUError = null
                    legacyMatState.normRepVError = null
                    legacyMatState.normOffU = diffuseState.offU
                    legacyMatState.normOffV = diffuseState.offV
                    legacyMatState.normRotDeg = diffuseState.rotationDeg
                },
                textureId = remember(legacyMatState.normMapUuidStr) {
                    BuildStudioTextureLogic.parseRequiredUuid(legacyMatState.normMapUuidStr)
                },
                materialEnv = materialEnv,
            )
            if (legacyMatState.normMapUuidStr.isBlank()) {
                BuildStudioLegacyBumpinessDropdown(
                    faceIdx = faceIdx,
                    objectLocalId = liveObject.localId,
                    historyRevision = historyRevision,
                    bumpiness = diffuseState.bumpiness,
                    enabled = canEditTexture,
                    onBumpinessChange = { diffuseState.bumpiness = it },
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
                uuidStr = legacyMatState.specMapUuidStr,
                pickedAssetName = legacyMatState.pickedSpecMapName,
                assetDisplayNames = assetDisplayNames,
                showManualUuid = showSpecManualUuid,
                uuidError = legacyMatState.specMapUuidError,
                onToggleManualUuid = onToggleSpecManualUuid,
                onManualUuidChange = {
                    legacyMatState.specMapUuidStr = it.trim()
                    legacyMatState.pickedSpecMapName = null
                    legacyMatState.specMapUuidError = null
                },
                onBrowseInventory = {
                    val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                        legacyMatState.specMapUuidStr = assetId.toString()
                        legacyMatState.pickedSpecMapName = itemName
                        legacyMatState.specMapUuidError = null
                    }
                    onOpenSlottedAssetPicker?.invoke(
                        InventoryActionLogic.ASSET_TEXTURE,
                        pickSpecularMapTitle,
                        OfflineAssetPickerSlot.LEGACY_SPECULAR,
                        onPicked,
                    ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickSpecularMapTitle, onPicked)
                },
                onClear = {
                    legacyMatState.specMapUuidStr = ""
                    legacyMatState.pickedSpecMapName = null
                    legacyMatState.specMapUuidError = null
                },
            )
            BuildStudioLegacyUvCard(
                title = viewerStringResource("world_build_studio_specular_uv", "Specular UV"),
                tagPrefix = "build_legacy_specular",
                worldInput = materialEnv.worldInput,
                enabled = canEditLegacyMaterial,
                repU = legacyMatState.specRepU,
                repV = legacyMatState.specRepV,
                repUError = legacyMatState.specRepUError,
                repVError = legacyMatState.specRepVError,
                offU = legacyMatState.specOffU,
                offV = legacyMatState.specOffV,
                rotDeg = legacyMatState.specRotDeg,
                onRepUChange = {
                    legacyMatState.specRepU = it
                    legacyMatState.specRepUError = null
                },
                onRepVChange = {
                    legacyMatState.specRepV = it
                    legacyMatState.specRepVError = null
                },
                onOffUChange = { legacyMatState.specOffU = it },
                onOffVChange = { legacyMatState.specOffV = it },
                onRotDegChange = { legacyMatState.specRotDeg = it },
                onSyncWithDiffuse = {
                    legacyMatState.specRepU = diffuseState.repU
                    legacyMatState.specRepV = diffuseState.repV
                    legacyMatState.specRepUError = null
                    legacyMatState.specRepVError = null
                    legacyMatState.specOffU = diffuseState.offU
                    legacyMatState.specOffV = diffuseState.offV
                    legacyMatState.specRotDeg = diffuseState.rotationDeg
                },
                textureId = remember(legacyMatState.specMapUuidStr) {
                    BuildStudioTextureLogic.parseRequiredUuid(legacyMatState.specMapUuidStr)
                },
                materialEnv = materialEnv,
            )
            BuildStudioLegacyReflectanceCard(
                glossiness = legacyMatState.glossiness,
                environmentIntensity = legacyMatState.envIntensity,
                specR = legacyMatState.specR,
                specG = legacyMatState.specG,
                specB = legacyMatState.specB,
                enabled = canEditLegacyMaterial,
                colorSampler = colorSampler,
                onGlossinessChange = { legacyMatState.glossiness = it },
                onEnvironmentChange = { legacyMatState.envIntensity = it },
                onSpecRChange = { legacyMatState.specR = it },
                onSpecGChange = { legacyMatState.specG = it },
                onSpecBChange = { legacyMatState.specB = it },
            )
            if (legacyMatState.specMapUuidStr.isBlank()) {
                BuildStudioLegacyShininessChips(
                    shininess = diffuseState.shininess,
                    enabled = canEditTexture,
                    onShininessChange = { diffuseState.shininess = it },
                )
            }
        }
    }
    BuildStudioLegacyApplyButton(
        backend = backend,
        liveObject = liveObject,
        te = te,
        curFace = curFace,
        curLegacyMaterial = curLegacyMaterial,
        faceIdx = faceIdx,
        faceCount = faceCount,
        extendedFields = extendedFields,
        canEditTexture = canEditTexture,
        canEditLegacyMaterial = canEditLegacyMaterial,
        legacyMaterialInFlight = legacyMaterialInFlight,
        onLegacyMaterialInFlightChange = onLegacyMaterialInFlightChange,
        diffuseState = diffuseState,
        legacyMatState = legacyMatState,
        onLegacyChannelChange = onLegacyChannelChange,
        onForceShowLegacyManualUuid = onForceShowLegacyManualUuid,
        onForceShowNormManualUuid = onForceShowNormManualUuid,
        onForceShowSpecManualUuid = onForceShowSpecManualUuid,
        onRecordTextureEdit = onRecordTextureEdit,
        onRecordLegacyMaterialEdit = onRecordLegacyMaterialEdit,
        onBufferedEditsDirtyChange = onBufferedEditsDirtyChange,
        onStatus = onStatus,
        onSceneVersionRefresh = onSceneVersionRefresh,
    )
}

@Composable
private fun BuildStudioLegacyDiffuseChannelSection(
    backend: BuildMutationBackend,
    liveObject: SimObject,
    effectiveSelectedIds: List<Long>,
    te: TextureEntry,
    curFace: FaceAppearance,
    faceIdx: Int,
    extendedFields: BuildStudioExtendedFields,
    assetDisplayNames: Map<UUID, String>,
    localTextureEntries: List<app.linkpoint.core.image.LocalTextureEntry>,
    resolvedTextureStore: app.linkpoint.core.image.LocalTextureStore?,
    canEditTexture: Boolean,
    canEditLegacyMaterial: Boolean,
    diffuseState: BuildStudioDiffuseDraftState,
    legacyMatState: BuildStudioLegacyMaterialDraftState,
    showLegacyManualUuid: Boolean,
    onToggleLegacyManualUuid: () -> Unit,
    livePreviewEnabled: Boolean,
    onLivePreviewEnabledChange: (Boolean) -> Unit,
    diffuseNumericExpanded: Boolean,
    onToggleDiffuseNumericExpanded: () -> Unit,
    pickTextureTitle: String,
    onOpenLocalTexturePicker: () -> Unit,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    onSceneVersionRefresh: () -> Unit,
    materialEnv: BuildMaterialEnvironment,
    colorSampler: BuildStudioColorSamplerState?,
) {
    val resources = LocalContext.current.resources
    BuildStudioLegacyTextureCard(
        worldInput = materialEnv.worldInput,
        supportsUploadPromotion = materialEnv.supportsUploadPromotion,
        enabled = canEditTexture,
        supportsInventoryBrowse = backend.supportsServerInventory,
        canOpenLocalTexturePicker = resolvedTextureStore != null && materialEnv.canApplyLocalTexture,
        canRevertLocalTexture = materialEnv.canRevertLocalTexture,
        texUuidStr = diffuseState.texUuidStr,
        pickedLegacyTexName = diffuseState.pickedLegacyTexName,
        assetDisplayNames = assetDisplayNames,
        localTextureEntries = localTextureEntries,
        showLegacyManualUuid = showLegacyManualUuid,
        legacyTexUuidError = diffuseState.legacyTexUuidError,
        onToggleManualUuid = onToggleLegacyManualUuid,
        onManualUuidChange = {
            diffuseState.texUuidStr = it.trim()
            diffuseState.pickedLegacyTexName = null
            diffuseState.legacyTexUuidError = null
        },
        onBrowseInventory = {
            val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                diffuseState.texUuidStr = assetId.toString()
                diffuseState.pickedLegacyTexName = itemName
                diffuseState.legacyTexUuidError = null
            }
            onOpenSlottedAssetPicker?.invoke(
                InventoryActionLogic.ASSET_TEXTURE,
                pickTextureTitle,
                OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                onPicked,
            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onPicked)
        },
        onOpenLocalTexturePicker = onOpenLocalTexturePicker,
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
                diffuseState.texUuidStr = restoredUuid.toString()
            }
            diffuseState.pickedLegacyTexName = null
            onSceneVersionRefresh()
            onStatus(
                resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_local_texture_reverted_status", "Reverted Local Texture preview back to server texture.")),
                false,
            )
        },
    )
    val diffuseParsedTexId = remember(diffuseState.texUuidStr) {
        BuildStudioTextureLogic.parseRequiredUuid(diffuseState.texUuidStr)
    }
    val diffuseUvState = remember(
        diffuseState.repU,
        diffuseState.repV,
        diffuseState.offU,
        diffuseState.offV,
        diffuseState.rotationDeg,
        curFace.repeatU,
        curFace.repeatV,
    ) {
        UvTransformState(
            repeatU = BuildStudioTextureLogic.clampUvRepeat(
                LocaleFormatters.parseDecimalFloat(diffuseState.repU) ?: curFace.repeatU,
            ),
            repeatV = BuildStudioTextureLogic.clampUvRepeat(
                LocaleFormatters.parseDecimalFloat(diffuseState.repV) ?: curFace.repeatV,
            ),
            offsetU = BuildStudioTextureLogic.clampUvOffset(diffuseState.offU),
            offsetV = BuildStudioTextureLogic.clampUvOffset(diffuseState.offV),
            rotationDeg = BuildStudioTextureLogic.normalizeUvRotationDeg(diffuseState.rotationDeg),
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
        onLivePreviewToggle = onLivePreviewEnabledChange,
        onGestureActiveChange = { active ->
            diffuseState.isDiffuseUvGestureActive = active
        },
        onTransformChange = { next ->
            diffuseState.repU = LocaleFormatters.formatDecimal(next.repeatU, decimals = 2)
            diffuseState.repV = LocaleFormatters.formatDecimal(next.repeatV, decimals = 2)
            diffuseState.repUError = null
            diffuseState.repVError = null
            diffuseState.offU = next.offsetU
            diffuseState.offV = next.offsetV
            diffuseState.rotationDeg = next.rotationDeg
            if (canEditTexture && livePreviewEnabled) {
                if (diffuseState.livePreviewBaselineSnapshot == null) {
                    diffuseState.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                }
                diffuseState.livePreviewRevision += 1
            }
        },
    )
    BuildStudioPreciseNumericControlsSection(
        tagPrefix = "build_diffuse",
        expanded = diffuseNumericExpanded || diffuseState.repUError != null || diffuseState.repVError != null,
        onToggleExpanded = onToggleDiffuseNumericExpanded,
    ) {
        val repeatSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        AdaptiveContentActionRow(
            horizontalSpacing = repeatSpacing,
            content = {
                ThemedTextField(
                    diffuseState.repU,
                    {
                        diffuseState.repU = it
                        diffuseState.repUError = null
                    },
                    label = {
                        Text(viewerStringResource("world_build_studio_repeat_u", "Repeat U"))
                    },
                    enabled = canEditTexture,
                    isError = diffuseState.repUError != null,
                    errorMessage = diffuseState.repUError,
                    singleLine = true,
                    keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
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
                    diffuseState.repV,
                    {
                        diffuseState.repV = it
                        diffuseState.repVError = null
                    },
                    label = {
                        Text(viewerStringResource("world_build_studio_repeat_v", "Repeat V"))
                    },
                    enabled = canEditTexture,
                    isError = diffuseState.repVError != null,
                    errorMessage = diffuseState.repVError,
                    singleLine = true,
                    keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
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
                        diffuseState.texUuidStr = FaceAppearance.BLANK_ID.toString()
                        diffuseState.pickedLegacyTexName =
                            resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_blank_texture_name", "Blank Texture"))
                        diffuseState.legacyTexUuidError = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(viewerStringResource("world_build_studio_blank", "Blank")) }
            },
        )
        ShapeSlider(viewerStringResource("world_build_studio_offset_u", "Offset U"), diffuseState.offU, -1f..1f, enabled = canEditTexture) { diffuseState.offU = it }
        ShapeSlider(viewerStringResource("world_build_studio_offset_v", "Offset V"), diffuseState.offV, -1f..1f, enabled = canEditTexture) { diffuseState.offV = it }
        ThemedLabeledSlider(
            label = viewerStringResource("world_build_studio_rotation", "Rotation"),
            value = diffuseState.rotationDeg.coerceIn(-180f, 180f),
            onValueChange = { diffuseState.rotationDeg = it },
            valueRange = -180f..180f,
            enabled = canEditTexture,
            unit = SliderValueUnit.DEGREES,
            modifier = Modifier.testTag("build_legacy_rotation"),
        )
    }
    ShapeSlider(viewerStringResource("world_build_studio_glow", "Glow"), diffuseState.glow, 0f..1f, enabled = canEditTexture) { diffuseState.glow = it }
    PbrColorCard(
        title = viewerStringResource("world_build_studio_legacy_tint_color", "Tint Color"),
        r = diffuseState.tintR,
        g = diffuseState.tintG,
        b = diffuseState.tintB,
        enabled = canEditTexture,
        onRChange = { diffuseState.tintR = it },
        onGChange = { diffuseState.tintG = it },
        onBChange = { diffuseState.tintB = it },
        onCommit = {},
        testTagPrefix = "build_legacy_tint_color",
        colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
        colorSampler = colorSampler,
        onApplySampledColor = { rgb ->
            diffuseState.tintR = rgb[0]
            diffuseState.tintG = rgb[1]
            diffuseState.tintB = rgb[2]
            val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(diffuseState.texUuidStr)
            val parsedRepU = LocaleFormatters.parseDecimalFloat(diffuseState.repU)
            val parsedRepV = LocaleFormatters.parseDecimalFloat(diffuseState.repV)
            if (canEditTexture && parsedTex != null && parsedRepU != null && parsedRepV != null) {
                val updatedTe = buildUpdatedLegacyTextureEntry(
                    te = te,
                    faceIdx = faceIdx,
                    curFace = curFace,
                    textureId = parsedTex,
                    color = floatArrayOf(rgb[0], rgb[1], rgb[2], diffuseState.alpha),
                    repeatU = parsedRepU,
                    repeatV = parsedRepV,
                    glow = diffuseState.glow,
                    offsetU = diffuseState.offU,
                    offsetV = diffuseState.offV,
                    rotationDeg = diffuseState.rotationDeg,
                    fullbright = diffuseState.fullbright,
                    bumpiness = diffuseState.bumpiness,
                    shininess = diffuseState.shininess,
                    texGen = diffuseState.texGen,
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
    ShapeSlider(viewerStringResource("world_build_studio_opacity", "Opacity"), diffuseState.alpha, 0f..1f, enabled = canEditTexture) { diffuseState.alpha = it }
    BuildStudioLegacyDiffuseAlphaSection(
        alphaMode = legacyMatState.diffuseAlphaMode,
        alphaMaskCutoff = legacyMatState.alphaMaskCutoff,
        enabled = canEditLegacyMaterial,
        onAlphaModeChange = { legacyMatState.diffuseAlphaMode = it },
        onAlphaMaskCutoffChange = { legacyMatState.alphaMaskCutoff = it },
    )
    FlagToggle(viewerStringResource("world_build_studio_fullbright", "Fullbright"), diffuseState.fullbright, enabled = canEditTexture) { diffuseState.fullbright = it }
    ThemedSectionTitle(viewerStringResource("world_build_studio_mapping", "Mapping"))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        for (option in LegacyMappingOption.entries) {
            ThemedChip(
                selected = (diffuseState.texGen and FaceAppearance.TEM_TEX_GEN_MASK) == option.wireValue,
                enabled = canEditTexture,
                onClick = { diffuseState.texGen = option.wireValue },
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
        texGen = diffuseState.texGen,
        isConnected = canEditTexture,
        extendedFields = extendedFields,
        onRecordTextureEdit = onRecordTextureEdit,
        onApplyAlignedFace = { updatedFace ->
            diffuseState.repU = LocaleFormatters.formatDecimal(updatedFace.repeatU, decimals = 2)
            diffuseState.repV = LocaleFormatters.formatDecimal(updatedFace.repeatV, decimals = 2)
            diffuseState.offU = updatedFace.offsetU
            diffuseState.offV = updatedFace.offsetV
            diffuseState.rotationDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(updatedFace.rotation)
        },
        onStatus = onStatus,
    )
}

@Composable
private fun BuildStudioLegacyApplyButton(
    backend: BuildMutationBackend,
    liveObject: SimObject,
    te: TextureEntry,
    curFace: FaceAppearance,
    curLegacyMaterial: LegacyMaterial?,
    faceIdx: Int,
    faceCount: Int,
    extendedFields: BuildStudioExtendedFields,
    canEditTexture: Boolean,
    canEditLegacyMaterial: Boolean,
    legacyMaterialInFlight: Boolean,
    onLegacyMaterialInFlightChange: (Boolean) -> Unit,
    diffuseState: BuildStudioDiffuseDraftState,
    legacyMatState: BuildStudioLegacyMaterialDraftState,
    onLegacyChannelChange: (LegacyMaterialChannel) -> Unit,
    onForceShowLegacyManualUuid: () -> Unit,
    onForceShowNormManualUuid: () -> Unit,
    onForceShowSpecManualUuid: () -> Unit,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        prevTex: BuildTextureSnapshot,
        nextTex: BuildTextureSnapshot,
        prevMat: BuildLegacyMaterialSnapshot,
        nextMat: BuildLegacyMaterialSnapshot,
    ) -> Unit,
    onBufferedEditsDirtyChange: (Boolean) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: () -> Unit,
) {
    val resources = LocalContext.current.resources
    val scope = rememberCoroutineScope()
    val invalidUuidMsg = viewerStringResource("world_build_studio_invalid_uuid_error", "Enter a valid 36-character UUID or pick from Inventory.")
    val localTexMaterialErrorMsg = viewerStringResource("world_build_studio_legacy_material_local_texture_error", "Local preview textures cannot be saved to simulator materials. Upload the texture first.")
    val invalidNumberMsg = viewerStringResource("world_build_studio_invalid_number_error", "Invalid number")
    val fixInvalidNumbersStatus =
        viewerStringResource("world_build_studio_fix_invalid_numbers_status", "Fix invalid number fields before applying")

    ThemedButton(
        enabled = canEditTexture && !legacyMaterialInFlight,
        onClick = {
            diffuseState.livePreviewRevision = 0
            diffuseState.livePreviewBaselineSnapshot = null
            diffuseState.livePreviewCommittedDuringGesture = false
            val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(diffuseState.texUuidStr)
            val parsedRepU = LocaleFormatters.parseDecimalFloat(diffuseState.repU)
            val parsedRepV = LocaleFormatters.parseDecimalFloat(diffuseState.repV)
            diffuseState.repUError = if (parsedRepU == null) invalidNumberMsg else null
            diffuseState.repVError = if (parsedRepV == null) invalidNumberMsg else null
            if (parsedTex == null) {
                diffuseState.legacyTexUuidError = invalidUuidMsg
                onForceShowLegacyManualUuid()
                onLegacyChannelChange(LegacyMaterialChannel.DIFFUSE)
                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_invalid_texture_uuid", "Invalid Texture UUID. %1\$s"), invalidUuidMsg), true)
                return@ThemedButton
            }
            diffuseState.legacyTexUuidError = null
            if (parsedRepU == null || parsedRepV == null) {
                onLegacyChannelChange(LegacyMaterialChannel.DIFFUSE)
                onStatus(fixInvalidNumbersStatus, true)
                return@ThemedButton
            }
            val updatedTe =
                buildUpdatedLegacyTextureEntry(
                    te = te,
                    faceIdx = faceIdx,
                    curFace = curFace,
                    textureId = parsedTex,
                    color = floatArrayOf(diffuseState.tintR, diffuseState.tintG, diffuseState.tintB, diffuseState.alpha),
                    repeatU = parsedRepU,
                    repeatV = parsedRepV,
                    glow = diffuseState.glow,
                    offsetU = diffuseState.offU,
                    offsetV = diffuseState.offV,
                    rotationDeg = diffuseState.rotationDeg,
                    fullbright = diffuseState.fullbright,
                    bumpiness = diffuseState.bumpiness,
                    shininess = diffuseState.shininess,
                    texGen = diffuseState.texGen,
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

            val parsedNormRes = BuildStudioTextureLogic.parseOptionalUuid(legacyMatState.normMapUuidStr)
            if (parsedNormRes.isFailure) {
                legacyMatState.normMapUuidError = invalidUuidMsg
                onForceShowNormManualUuid()
                onLegacyChannelChange(LegacyMaterialChannel.BUMPINESS)
                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_invalid_texture_uuid", "Invalid Texture UUID. %1\$s"), invalidUuidMsg), true)
                return@ThemedButton
            }
            val parsedNormId = parsedNormRes.getOrNull()
            if (parsedNormId != null && LocalTextureRegistry.isLocalTextureId(parsedNormId)) {
                legacyMatState.normMapUuidError = localTexMaterialErrorMsg
                onForceShowNormManualUuid()
                onLegacyChannelChange(LegacyMaterialChannel.BUMPINESS)
                onStatus(localTexMaterialErrorMsg, true)
                return@ThemedButton
            }
            legacyMatState.normMapUuidError = null

            val parsedSpecRes = BuildStudioTextureLogic.parseOptionalUuid(legacyMatState.specMapUuidStr)
            if (parsedSpecRes.isFailure) {
                legacyMatState.specMapUuidError = invalidUuidMsg
                onForceShowSpecManualUuid()
                onLegacyChannelChange(LegacyMaterialChannel.SHININESS)
                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_invalid_texture_uuid", "Invalid Texture UUID. %1\$s"), invalidUuidMsg), true)
                return@ThemedButton
            }
            val parsedSpecId = parsedSpecRes.getOrNull()
            if (parsedSpecId != null && LocalTextureRegistry.isLocalTextureId(parsedSpecId)) {
                legacyMatState.specMapUuidError = localTexMaterialErrorMsg
                onForceShowSpecManualUuid()
                onLegacyChannelChange(LegacyMaterialChannel.SHININESS)
                onStatus(localTexMaterialErrorMsg, true)
                return@ThemedButton
            }
            legacyMatState.specMapUuidError = null

            val parsedNormRepU = LocaleFormatters.parseDecimalFloat(legacyMatState.normRepU)
            val parsedNormRepV = LocaleFormatters.parseDecimalFloat(legacyMatState.normRepV)
            legacyMatState.normRepUError = if (parsedNormRepU == null) invalidNumberMsg else null
            legacyMatState.normRepVError = if (parsedNormRepV == null) invalidNumberMsg else null
            if (parsedNormRepU == null || parsedNormRepV == null) {
                onLegacyChannelChange(LegacyMaterialChannel.BUMPINESS)
                onStatus(fixInvalidNumbersStatus, true)
                return@ThemedButton
            }
            val parsedSpecRepU = LocaleFormatters.parseDecimalFloat(legacyMatState.specRepU)
            val parsedSpecRepV = LocaleFormatters.parseDecimalFloat(legacyMatState.specRepV)
            legacyMatState.specRepUError = if (parsedSpecRepU == null) invalidNumberMsg else null
            legacyMatState.specRepVError = if (parsedSpecRepV == null) invalidNumberMsg else null
            if (parsedSpecRepU == null || parsedSpecRepV == null) {
                onLegacyChannelChange(LegacyMaterialChannel.SHININESS)
                onStatus(fixInvalidNumbersStatus, true)
                return@ThemedButton
            }

            val draftLegacyMaterial = LegacyMaterial(
                diffuseAlphaMode = legacyMatState.diffuseAlphaMode,
                alphaMaskCutoff = legacyMatState.alphaMaskCutoff.coerceIn(0, 255),
                normMap = parsedNormId,
                normTransform = TextureTransform(
                    offsetU = legacyMatState.normOffU,
                    offsetV = legacyMatState.normOffV,
                    scaleU = parsedNormRepU,
                    scaleV = parsedNormRepV,
                    rotation = BuildStudioTextureLogic.degreesToRadians(legacyMatState.normRotDeg),
                ),
                specMap = parsedSpecId,
                specTransform = TextureTransform(
                    offsetU = legacyMatState.specOffU,
                    offsetV = legacyMatState.specOffV,
                    scaleU = parsedSpecRepU,
                    scaleV = parsedSpecRepV,
                    rotation = BuildStudioTextureLogic.degreesToRadians(legacyMatState.specRotDeg),
                ),
                specColorR = legacyMatState.specR.coerceIn(0f, 1f),
                specColorG = legacyMatState.specG.coerceIn(0f, 1f),
                specColorB = legacyMatState.specB.coerceIn(0f, 1f),
                specColorA = 1f,
                specExp = legacyMatState.glossiness.coerceIn(0, 255),
                envIntensity = legacyMatState.envIntensity.coerceIn(0, 255),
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

            onLegacyMaterialInFlightChange(true)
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
                        onSceneVersionRefresh()
                        onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_updated_texture", "Updated texture & appearance")), false)
                    }
                } finally {
                    onLegacyMaterialInFlightChange(false)
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("build_apply_texture"),
    ) { Text(viewerStringResource("world_build_studio_apply_texture_material", "Apply Texture & Material")) }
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

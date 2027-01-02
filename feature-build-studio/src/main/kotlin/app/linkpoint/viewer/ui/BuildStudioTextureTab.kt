package app.linkpoint.viewer.ui

import android.content.res.Resources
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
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
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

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
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val resources = LocalContext.current.resources
    val scope = rememberCoroutineScope()
    val state = rememberBuildStudioTextureTabState(
        backend = backend,
        selectedObject = selectedObject,
        isTextureTabActive = isTextureTabActive,
        initialFaceIndex = initialFaceIndex,
        extendedFields = extendedFields,
        historyRevision = historyRevision,
        capabilities = capabilities,
        canModifyObject = canModifyObject,
        materialEnv = materialEnv,
        localTextureEntriesOverride = localTextureEntriesOverride,
        swatchSession = swatchSession,
        onFaceIndexChange = onFaceIndexChange,
        onBufferedEditsDirtyChange = onBufferedEditsDirtyChange,
        onBufferedMediaDirtyChange = onBufferedMediaDirtyChange,
        onRecordTextureEdit = onRecordTextureEdit,
        onStatus = onStatus,
        onSceneVersionRefresh = onSceneVersionRefresh,
        resetRevision = resetRevision,
    )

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
        faceIdx = state.faceIdx,
        faceCount = state.faceCount,
        onFaceSelect = { nextFace ->
            if (nextFace != state.faceIdx) {
                onGuardAction {
                    state.faceIdx = nextFace
                    onFaceIndexChange(nextFace)
                }
            }
        },
    )

    TextureModeToggle(
        mode = state.textureMode,
        onModeChange = { nextMode ->
            if (nextMode != state.textureMode) {
                onGuardAction { state.textureMode = nextMode }
            }
        },
    )

    BuildStudioTextureSwatchSection(
        state = state,
        backend = backend,
        extendedFields = extendedFields,
        capabilities = capabilities,
        assetDisplayNames = assetDisplayNames,
        canModifyObject = canModifyObject,
        readOnlyMsg = readOnlyMsg,
        onStartFaceDropper = onStartFaceDropper,
        onRecordTextureEdit = onRecordTextureEdit,
        onRecordLegacyMaterialEdit = onRecordLegacyMaterialEdit,
        onRecordPbrMaterialEdit = onRecordPbrMaterialEdit,
        onStatus = onStatus,
        materialEnv = materialEnv,
        onSceneVersionRefresh = onSceneVersionRefresh,
        swatchSession = swatchSession,
        resources = resources,
        scope = scope,
    )

    when (state.textureMode) {
        TextureEditMode.LEGACY -> {
            BuildStudioLegacyCopyPasteRow(
                state = state,
                copiedFace = copiedFace,
                onCopiedFaceChange = onCopiedFaceChange,
                onStatus = onStatus,
            )
            LegacyMaterialChannelSelector(
                selectedChannel = state.legacyChannel,
                onSelectChannel = { state.legacyChannel = it },
            )
            if (state.showMissingRenderMaterialsBanner) {
                BuildStudioLegacyMaterialCapabilityBanner()
            }
            when (state.legacyChannel) {
                LegacyMaterialChannel.DIFFUSE -> {
                    BuildStudioLegacyDiffuseChannelSection(
                        state = state,
                        backend = backend,
                        effectiveSelectedIds = effectiveSelectedIds,
                        extendedFields = extendedFields,
                        assetDisplayNames = assetDisplayNames,
                        onOpenAssetPicker = onOpenAssetPicker,
                        onOpenSlottedAssetPicker = onOpenSlottedAssetPicker,
                        onRecordTextureEdit = onRecordTextureEdit,
                        onStatus = onStatus,
                        onClose = onClose,
                        materialEnv = materialEnv,
                        colorSampler = colorSampler,
                        onSceneVersionRefresh = onSceneVersionRefresh,
                        resources = resources,
                        sectionState = sectionState,
                    )
                }

                LegacyMaterialChannel.BUMPINESS -> {
                    val legacyMatExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL)
                    val legacyMatActiveCount = BuildStudioSectionBadges.nonDefaultLegacyMaterialCount(
                        normMapUuidStr = state.normMapUuidStr,
                        specMapUuidStr = state.specMapUuidStr,
                        bumpiness = state.bumpiness,
                        shininess = state.shininess,
                        glossiness = state.glossiness,
                        environment = state.envIntensity,
                    )
                    ThemedAccordionSection(
                        title = stringResource(BuildStudioR.string.world_build_section_texture_legacy_material),
                        expanded = legacyMatExpanded,
                        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL) },
                        activeCount = if (!legacyMatExpanded) legacyMatActiveCount else 0,
                        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL),
                        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL)),
                    ) {
                        BuildStudioLegacyBumpChannelSection(
                            state = state,
                            backend = backend,
                            historyRevision = historyRevision,
                            assetDisplayNames = assetDisplayNames,
                            onOpenAssetPicker = onOpenAssetPicker,
                            onOpenSlottedAssetPicker = onOpenSlottedAssetPicker,
                            materialEnv = materialEnv,
                        )
                    }
                }

                LegacyMaterialChannel.SHININESS -> {
                    val legacyMatExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL)
                    val legacyMatActiveCount = BuildStudioSectionBadges.nonDefaultLegacyMaterialCount(
                        normMapUuidStr = state.normMapUuidStr,
                        specMapUuidStr = state.specMapUuidStr,
                        bumpiness = state.bumpiness,
                        shininess = state.shininess,
                        glossiness = state.glossiness,
                        environment = state.envIntensity,
                    )
                    ThemedAccordionSection(
                        title = stringResource(BuildStudioR.string.world_build_section_texture_legacy_material),
                        expanded = legacyMatExpanded,
                        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL) },
                        activeCount = if (!legacyMatExpanded) legacyMatActiveCount else 0,
                        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL),
                        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL)),
                    ) {
                        BuildStudioLegacySpecularChannelSection(
                            state = state,
                            backend = backend,
                            assetDisplayNames = assetDisplayNames,
                            onOpenAssetPicker = onOpenAssetPicker,
                            onOpenSlottedAssetPicker = onOpenSlottedAssetPicker,
                            materialEnv = materialEnv,
                            colorSampler = colorSampler,
                        )
                    }
                }
            }
            BuildStudioLegacyApplyButton(
                state = state,
                backend = backend,
                extendedFields = extendedFields,
                onRecordTextureEdit = onRecordTextureEdit,
                onRecordLegacyMaterialEdit = onRecordLegacyMaterialEdit,
                onStatus = onStatus,
                onBufferedEditsDirtyChange = onBufferedEditsDirtyChange,
                onSceneVersionRefresh = onSceneVersionRefresh,
                resources = resources,
                scope = scope,
            )
        }

        TextureEditMode.PBR -> {
            BuildStudioPbrSection(
                backend = backend,
                liveObject = state.liveObject,
                faceIdx = state.faceIdx,
                faceCount = state.faceCount,
                sceneVersion = state.sceneVersion,
                capabilities = capabilities,
                assetDisplayNames = assetDisplayNames,
                isConnected = state.canEditTexture,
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
                    state.sceneVersion = backend.sceneVersion
                    onSceneVersionRefresh?.invoke()
                },
                materialEnv = materialEnv,
                colorSampler = colorSampler,
                onClose = onClose,
                sectionState = sectionState,
            )
        }

        TextureEditMode.MEDIA -> {
            BuildStudioMediaSection(
                backend = backend,
                liveObject = state.liveObject,
                faceIdx = state.faceIdx,
                faceCount = state.faceCount,
                textureEntry = state.te,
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
                    state.sceneVersion = backend.sceneVersion
                    onSceneVersionRefresh?.invoke()
                },
                materialEnv = materialEnv,
                onBufferedEditsDirtyChange = { dirty ->
                    state.hasBufferedMediaEdits = dirty
                    onBufferedMediaDirtyChange?.invoke(dirty)
                },
                resetRevision = resetRevision,
            )
        }
    }

    val resolvedTextureStore = state.resolvedTextureStore
    if (state.showLocalTexturePicker && resolvedTextureStore != null && materialEnv.canApplyLocalTexture) {
        BuildStudioLocalTexturePickerHost(
            dependencies = materialEnv.localTexturePickerDependencies,
            textureStore = resolvedTextureStore,
            liveObjectLocalId = state.liveObject.localId,
            faceIdx = state.faceIdx,
            onApplyLocalTextureOverride = materialEnv::applyLocalTextureOverride,
            onApplied = { entry ->
                state.texUuidStr = entry.id.toString()
                state.pickedLegacyTexName = entry.displayName
                state.legacyTexUuidError = null
                state.sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
                state.showLocalTexturePicker = false
            },
            onStatus = onStatus,
            onPromoteToUpload = if (materialEnv.supportsUploadPromotion) {
                { localId ->
                    state.showLocalTexturePicker = false
                    materialEnv.promoteLocalTextureToUpload(localId)
                    onClose()
                }
            } else {
                null
            },
            onDismiss = { state.showLocalTexturePicker = false },
        )
    }
}

@Composable
private fun BuildStudioTextureSwatchSection(
    state: BuildStudioTextureTabState,
    backend: BuildMutationBackend,
    extendedFields: BuildStudioExtendedFields,
    capabilities: Map<String, String>,
    assetDisplayNames: Map<UUID, String>,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    onStartFaceDropper: (() -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        BuildTextureSnapshot,
        BuildTextureSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildLegacyMaterialSnapshot,
    ) -> Unit,
    onRecordPbrMaterialEdit: (
        BuildTextureSnapshot,
        BuildTextureSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildPbrMaterialSnapshot,
        BuildPbrMaterialSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    materialEnv: BuildMaterialEnvironment,
    onSceneVersionRefresh: (() -> Unit)?,
    swatchSession: BuildStudioMaterialSwatchSession,
    resources: Resources,
    scope: CoroutineScope,
) {
    val materialSwatches by swatchSession.swatches.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val insideModalWindow = LocalInsideModalWindow.current
    val undoActionLabel = viewerStringResource("action_undo", "Undo")

    if (state.textureMode == TextureEditMode.LEGACY || state.textureMode == TextureEditMode.PBR) {
        BuildStudioMaterialSwatchTray(
            swatches = materialSwatches,
            selectedSwatchId = state.selectedSwatchId,
            channels = state.swatchChannels,
            canPickFace = onStartFaceDropper != null,
            applyEnabled = state.canMutate && canModifyObject && !state.swatchApplyInFlight,
            onPickFace = { onStartFaceDropper?.invoke() },
            onSaveCurrentFace = {
                if (backend.isLiveSession &&
                    (
                        !materialEnv.isActiveSwatchSession(swatchSession) ||
                            BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(backend.scene, state.liveObject) == null
                        )
                ) {
                    onStatus(resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), true)
                    return@BuildStudioMaterialSwatchTray
                }
                val sampleFaceIdx = state.faceIdx.coerceAtLeast(0)
                val basePbrId = BuildStudioTextureLogic.resolveFaceMaterialId(state.liveObject.materialIds, sampleFaceIdx)
                val label = basePbrId?.let { assetDisplayNames[it] }?.takeIf { it.isNotBlank() }
                    ?: assetDisplayNames[state.curFace.textureId]?.takeIf { it.isNotBlank() }
                    ?: resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL), sampleFaceIdx)
                val sampled = BuildStudioMaterialSwatchLogic.sampleFaceToSwatch(
                    obj = state.liveObject,
                    faceIndex = sampleFaceIdx,
                    scene = backend.scene,
                    label = label,
                    baseMaterialLookup = materialEnv::peekBaseMaterial,
                    legacyMaterialLookup = materialEnv::peekLegacyMaterial,
                )
                when (val result = swatchSession.add(sampled)) {
                    is SwatchAddResult.Added -> {
                        state.selectedSwatchId = result.added.id
                        val addedLabel = result.added.label.ifBlank {
                            resources.getString(
                                ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL),
                                (result.added.sourceFaceIndex ?: sampleFaceIdx).coerceAtLeast(0),
                            )
                        }
                        onStatus(
                            resources.getString(BuildStudioR.string.world_build_studio_swatch_saved_status, addedLabel),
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
                            BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(backend.scene, state.liveObject) == null
                        )
                ) {
                    onStatus(resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), true)
                    return@BuildStudioMaterialSwatchTray
                }
                state.selectedSwatchId = swatch.id
                if (!canModifyObject) {
                    onStatus(readOnlyMsg, true)
                    return@BuildStudioMaterialSwatchTray
                }
                val prevTexSnap = extendedFields.textureSnapshot
                val prevLegacySnap = extendedFields.legacyMaterialSnapshot
                val prevPbrSnap = BuildPbrMaterialSnapshot.from(
                    obj = state.liveObject,
                    faceOverrides = backend.scene.overridesFor(state.liveObject.localId),
                    baseMaterialLookup = materialEnv::peekBaseMaterial,
                )
                state.swatchApplyInFlight = true
                scope.launch {
                    try {
                        val outcome = BuildStudioMaterialSwatchLogic.applySwatchToTarget(
                            backend = backend,
                            targetObject = state.liveObject,
                            currentTextureSnapshot = prevTexSnap,
                            currentLegacyMaterialSnapshot = prevLegacySnap,
                            currentPbrMaterialSnapshot = prevPbrSnap,
                            faceIdx = state.faceIdx,
                            faceCount = state.faceCount,
                            swatch = swatch,
                            channels = state.swatchChannels,
                            capabilities = capabilities,
                        )
                        when (outcome) {
                            is SwatchApplyOutcome.Blocked -> {
                                val msg = when {
                                    outcome.missingCapabilities.isNotEmpty() -> {
                                        val featureLabels = outcome.missingCapabilities
                                            .map { cap ->
                                                when (cap) {
                                                    BuildStudioTextureContracts.MODIFY_MATERIAL_PARAMS_CAP ->
                                                        resources.getString(BuildStudioR.string.world_build_studio_swatch_feature_pbr)

                                                    BuildStudioTextureContracts.RENDER_MATERIALS_CAP ->
                                                        resources.getString(BuildStudioR.string.world_build_studio_swatch_feature_legacy)

                                                    else -> resources.getString(BuildStudioR.string.world_build_studio_swatch_feature_pbr)
                                                }
                                            }
                                            .distinct()
                                            .joinToString(", ")
                                        resources.getString(
                                            BuildStudioR.string.world_build_studio_swatch_missing_caps_status,
                                            featureLabels,
                                        )
                                    }

                                    outcome.reason == SwatchApplyBlockReason.NO_CHANNELS_SELECTED -> resources.getString(
                                        BuildStudioR.string.world_build_studio_swatch_no_channels_selected,
                                    )

                                    outcome.reason == SwatchApplyBlockReason.OBJECT_UUID_UNAVAILABLE -> resources.getString(
                                        BuildStudioR.string.world_build_studio_swatch_object_uuid_unavailable,
                                    )

                                    !outcome.errorMessage.isNullOrBlank() -> outcome.errorMessage.orEmpty()

                                    else -> resources.getString(BuildStudioR.string.world_build_studio_swatch_apply_failed)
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
                                state.sceneVersion = backend.sceneVersion
                                onSceneVersionRefresh?.invoke()
                                if (outcome.partialFailure) {
                                    onStatus(
                                        outcome.errorMessage?.takeIf { it.isNotBlank() }
                                            ?: resources.getString(BuildStudioR.string.world_build_studio_swatch_apply_failed),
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
                                        resources.getString(BuildStudioR.string.world_build_studio_swatch_applied_status, appliedLabel),
                                        false,
                                    )
                                }
                            }
                        }
                    } finally {
                        state.swatchApplyInFlight = false
                    }
                }
            },
            onTogglePin = { id -> swatchSession.togglePin(id) },
            onRemoveSwatch = { id ->
                val wasSelected = state.selectedSwatchId == id
                val removedSnapshot = swatchSession.removeWithSnapshot(id)
                if (removedSnapshot != null) {
                    if (wasSelected) state.selectedSwatchId = null
                    val swatchLabel = removedSnapshot.swatch.label.ifBlank {
                        resources.getString(
                            ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL),
                            (removedSnapshot.swatch.sourceFaceIndex ?: 0).coerceAtLeast(0),
                        )
                    }
                    val removedMessage = resources.getString(
                        BuildStudioR.string.world_build_studio_swatch_removed_notice,
                        swatchLabel,
                    )
                    val restoreRemovedSwatch: () -> Unit = {
                        val restored = swatchSession.restore(removedSnapshot)
                        if (restored && wasSelected) {
                            state.selectedSwatchId = removedSnapshot.swatch.id
                        }
                    }
                    val hostSnack = snackbarHostState
                    if (hostSnack != null && !insideModalWindow) {
                        state.swatchInlineUndo = null
                        state.swatchUndoJob?.cancel()
                        state.swatchUndoJob = scope.launch {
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
                        state.swatchInlineUndo = removedMessage to {
                            state.swatchInlineUndo = null
                            restoreRemovedSwatch()
                        }
                    }
                }
            },
            onClearUnpinned = {
                if (materialSwatches.any { !it.pinned }) {
                    state.showClearUnpinnedConfirm = true
                }
            },
            onChannelsChange = { state.swatchChannels = it },
        )
        state.swatchInlineUndo?.let { (message, onUndo) ->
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

    if (state.showClearUnpinnedConfirm) {
        val unpinnedCount = materialSwatches.count { !it.pinned }
        if (unpinnedCount > 0) {
            ConfirmDestructiveDialog(
                title = stringResource(BuildStudioR.string.world_build_studio_swatch_clear_confirm_title),
                message = viewerPluralStringResource(
                    "world_build_studio_swatch_clear_confirm_message",
                    "Remove %1\$d unpinned swatch from the tray? Pinned swatches will remain saved.",
                    "Remove %1\$d unpinned swatches from the tray? Pinned swatches will remain saved.",
                    unpinnedCount,
                    unpinnedCount,
                ),
                confirmLabel = stringResource(BuildStudioR.string.world_build_studio_swatch_clear_confirm_action),
                onConfirm = {
                    state.showClearUnpinnedConfirm = false
                    state.swatchInlineUndo = null
                    state.swatchUndoJob?.cancel()
                    swatchSession.clearUnpinned()
                    if (state.selectedSwatchId != null && swatchSession.swatches.value.none { it.id == state.selectedSwatchId }) {
                        state.selectedSwatchId = null
                    }
                },
                onDismiss = { state.showClearUnpinnedConfirm = false },
                confirmTestTag = "build_swatch_clear_confirm",
                dismissTestTag = "build_swatch_clear_dismiss",
            )
        } else {
            state.showClearUnpinnedConfirm = false
        }
    }
}

@Composable
private fun BuildStudioLegacyCopyPasteRow(
    state: BuildStudioTextureTabState,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val faceCopiedStatus = stringResource(BuildStudioR.string.world_build_studio_face_copied_status)
    val facePastedStatus = stringResource(BuildStudioR.string.world_build_studio_face_pasted_status)
    AdaptiveActionButtonGroup(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { buttonModifier ->
        ThemedButton(
            onClick = {
                val sourceFace = state.curFace.copy(
                    textureId = BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr) ?: state.curFace.textureId,
                    color = floatArrayOf(state.tintR, state.tintG, state.tintB, state.alpha),
                    repeatU = LocaleFormatters.parseDecimalFloat(state.repU) ?: state.curFace.repeatU,
                    repeatV = LocaleFormatters.parseDecimalFloat(state.repV) ?: state.curFace.repeatV,
                    glow = state.glow,
                    offsetU = state.offU,
                    offsetV = state.offV,
                    rotation = BuildStudioTextureLogic.degreesToRadians(state.rotationDeg),
                    fullbright = state.fullbright,
                    bumpiness = state.bumpiness,
                    shininess = state.shininess,
                    texGen = state.texGen,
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
                text = stringResource(BuildStudioR.string.world_build_studio_copy_face),
                modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.compactSpacing),
            )
        }
        ThemedButton(
            enabled = copiedFace != null && state.canEditTexture,
            onClick = {
                val clipboard = copiedFace ?: return@ThemedButton
                val pasted = BuildStudioTextureLogic.pasteFaceParameters(state.curFace, clipboard)
                state.applyPastedFace(pasted)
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
                text = stringResource(BuildStudioR.string.world_build_studio_paste_face),
                modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.compactSpacing),
            )
        }
    }
}

@Composable
private fun BuildStudioLegacyDiffuseChannelSection(
    state: BuildStudioTextureTabState,
    backend: BuildMutationBackend,
    effectiveSelectedIds: List<Long>,
    extendedFields: BuildStudioExtendedFields,
    assetDisplayNames: Map<UUID, String>,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    materialEnv: BuildMaterialEnvironment,
    colorSampler: BuildStudioColorSamplerState?,
    onSceneVersionRefresh: (() -> Unit)?,
    resources: Resources,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val pickTextureTitle = stringResource(BuildStudioR.string.world_build_studio_picker_title_texture)
    val diffuseParsedTexId = remember(state.texUuidStr) {
        BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr)
    }
    val diffuseUvState = remember(state.repU, state.repV, state.offU, state.offV, state.rotationDeg, state.curFace.repeatU, state.curFace.repeatV) {
        UvTransformState(
            repeatU = BuildStudioTextureLogic.clampUvRepeat(
                LocaleFormatters.parseDecimalFloat(state.repU) ?: state.curFace.repeatU,
            ),
            repeatV = BuildStudioTextureLogic.clampUvRepeat(
                LocaleFormatters.parseDecimalFloat(state.repV) ?: state.curFace.repeatV,
            ),
            offsetU = BuildStudioTextureLogic.clampUvOffset(state.offU),
            offsetV = BuildStudioTextureLogic.clampUvOffset(state.offV),
            rotationDeg = BuildStudioTextureLogic.normalizeUvRotationDeg(state.rotationDeg),
        )
    }

    val baseExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_BASE)
    val hasCustomTexture = BuildStudioSectionBadges.hasCustomLegacyTexture(diffuseParsedTexId)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_texture_base),
        expanded = baseExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_BASE) },
        hasActiveOverride = !baseExpanded && hasCustomTexture,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_BASE),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_BASE)),
    ) {
        BuildStudioLegacyTextureCard(
            worldInput = materialEnv.worldInput,
            supportsUploadPromotion = materialEnv.supportsUploadPromotion,
            enabled = state.canEditTexture,
            supportsInventoryBrowse = backend.supportsServerInventory,
            canOpenLocalTexturePicker = state.resolvedTextureStore != null && materialEnv.canApplyLocalTexture,
            canRevertLocalTexture = materialEnv.canRevertLocalTexture,
            texUuidStr = state.texUuidStr,
            pickedLegacyTexName = state.pickedLegacyTexName,
            assetDisplayNames = assetDisplayNames,
            localTextureEntries = state.localTextureEntries,
            showLegacyManualUuid = state.showLegacyManualUuid,
            legacyTexUuidError = state.legacyTexUuidError,
            onToggleManualUuid = { state.showLegacyManualUuid = !state.showLegacyManualUuid },
            onManualUuidChange = {
                state.texUuidStr = it.trim()
                state.pickedLegacyTexName = null
                state.legacyTexUuidError = null
            },
            onBrowseInventory = {
                val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                    state.texUuidStr = assetId.toString()
                    state.pickedLegacyTexName = itemName
                    state.legacyTexUuidError = null
                }
                onOpenSlottedAssetPicker?.invoke(
                    InventoryActionLogic.ASSET_TEXTURE,
                    pickTextureTitle,
                    OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                    onPicked,
                ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onPicked)
            },
            onOpenLocalTexturePicker = { state.showLocalTexturePicker = true },
            onPromoteLocalTexture = { localId ->
                materialEnv.promoteLocalTextureToUpload(localId)
                onClose()
            },
            onRevertLocalTexture = {
                materialEnv.clearLocalTextureOverride(state.liveObject.localId, state.faceIdx)
                val restoredUuid = backend.getObject(state.liveObject.localId)
                    ?.textures
                    ?.let { entry ->
                        if (state.faceIdx < 0) entry.default.textureId else entry.face(state.faceIdx).textureId
                    }
                if (restoredUuid != null) {
                    state.texUuidStr = restoredUuid.toString()
                }
                state.pickedLegacyTexName = null
                state.sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
                onStatus(
                    resources.getString(BuildStudioR.string.world_build_studio_local_texture_reverted_status),
                    false,
                )
            },
        )
    }

    val uvExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_UV_OFFSETS)
    val uvActiveCount = BuildStudioSectionBadges.nonDefaultUvTransformCount(
        repeatU = diffuseUvState.repeatU,
        repeatV = diffuseUvState.repeatV,
        offsetU = diffuseUvState.offsetU,
        offsetV = diffuseUvState.offsetV,
        rotationDeg = diffuseUvState.rotationDeg,
        texGen = state.texGen,
    )
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_texture_uv_offsets),
        expanded = uvExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_UV_OFFSETS) },
        activeCount = if (!uvExpanded) uvActiveCount else 0,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_UV_OFFSETS),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS)),
    ) {
        BuildStudioUvCanvasCard(
            tagPrefix = "build_diffuse",
            textureId = diffuseParsedTexId,
            uvTransform = diffuseUvState,
            enabled = state.canEditTexture,
            materialEnv = materialEnv,
            showLivePreviewToggle = true,
            livePreviewEnabled = state.livePreviewEnabled,
            onLivePreviewToggle = { state.livePreviewEnabled = it },
            embeddedInAccordion = true,
            onGestureActiveChange = { active ->
                state.isDiffuseUvGestureActive = active
            },
            onTransformChange = { next ->
                state.repU = LocaleFormatters.formatDecimal(next.repeatU, decimals = 2)
                state.repV = LocaleFormatters.formatDecimal(next.repeatV, decimals = 2)
                state.repUError = null
                state.repVError = null
                state.offU = next.offsetU
                state.offV = next.offsetV
                state.rotationDeg = next.rotationDeg
                if (state.canEditTexture && state.livePreviewEnabled) {
                    if (state.livePreviewBaselineSnapshot == null) {
                        state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                    }
                    state.livePreviewRevision += 1
                }
            },
        )
        BuildStudioPreciseNumericControlsSection(
            tagPrefix = "build_diffuse",
            expanded = state.diffuseNumericExpanded || state.repUError != null || state.repVError != null || state.diffuseRpmError != null,
            onToggleExpanded = { state.diffuseNumericExpanded = !state.diffuseNumericExpanded },
            embeddedInAccordion = true,
        ) {
            val repeatSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveContentActionRow(
                horizontalSpacing = repeatSpacing,
                content = {
                    ThemedTextField(
                        state.repU,
                        {
                            state.repU = it
                            state.repUError = null
                        },
                        label = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_repeat_u))
                        },
                        enabled = state.canEditTexture,
                        isError = state.repUError != null,
                        errorMessage = state.repUError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus(focusKey = "build_repeat_u")
                            .then(materialEnv.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                            .testTag("build_repeat_u"),
                    )
                    Spacer(Modifier.width(repeatSpacing))
                    ThemedTextField(
                        state.repV,
                        {
                            state.repV = it
                            state.repVError = null
                        },
                        label = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_repeat_v))
                        },
                        enabled = state.canEditTexture,
                        isError = state.repVError != null,
                        errorMessage = state.repVError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus(focusKey = "build_repeat_v")
                            .then(materialEnv.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                            .testTag("build_repeat_v"),
                    )
                },
                actions = {
                    ThemedButton(
                        enabled = state.canEditTexture,
                        onClick = {
                            state.texUuidStr = FaceAppearance.BLANK_ID.toString()
                            state.pickedLegacyTexName =
                                resources.getString(BuildStudioR.string.world_build_studio_blank_texture_name)
                            state.legacyTexUuidError = null
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(BuildStudioR.string.world_build_studio_blank)) }
                },
            )
            BuildStudioUvFlipToggleRow(
                tagPrefix = "build_diffuse",
                isFlippedH = diffuseUvState.repeatU < 0f,
                isFlippedV = diffuseUvState.repeatV < 0f,
                enabled = state.canEditTexture,
                onFlipH = {
                    val current = LocaleFormatters.parseDecimalFloat(state.repU) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                    val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                    state.repU = LocaleFormatters.formatDecimal(flipped, decimals = 2)
                    state.repUError = null
                    if (state.canEditTexture && state.livePreviewEnabled) {
                        if (state.livePreviewBaselineSnapshot == null) {
                            state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                        }
                        state.livePreviewRevision += 1
                    }
                },
                onFlipV = {
                    val current = LocaleFormatters.parseDecimalFloat(state.repV) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                    val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                    state.repV = LocaleFormatters.formatDecimal(flipped, decimals = 2)
                    state.repVError = null
                    if (state.canEditTexture && state.livePreviewEnabled) {
                        if (state.livePreviewBaselineSnapshot == null) {
                            state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                        }
                        state.livePreviewRevision += 1
                    }
                },
            )
            val invalidRpmMsg = viewerStringResource(
                "world_build_studio_repeats_per_meter_invalid_error",
                "Enter a value between 0.01 and 100",
            )
            val diffuseRpmHelperText = if (state.faceIdx < 0) {
                viewerStringResource(
                    "world_build_studio_repeats_per_meter_all_faces_hint",
                    "All faces · per-face dimensions",
                )
            } else {
                val (dimU, dimV) = state.activeFaceDimensions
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
                value = state.diffuseRpmInput,
                onValueChange = {
                    state.diffuseRpmInput = it
                    state.diffuseRpmError = null
                },
                errorMessage = state.diffuseRpmError,
                enabled = state.canEditTexture,
                helperText = diffuseRpmHelperText,
                worldInput = materialEnv.worldInput,
                focusKey = "build_diffuse_repeats_per_meter",
                embeddedInAccordion = true,
                onApply = {
                    val parsedRpm = BuildStudioTextureLogic.parseRepeatsPerMeter(state.diffuseRpmInput)
                    if (parsedRpm == null) {
                        state.diffuseRpmError = invalidRpmMsg
                        return@BuildStudioRepeatsPerMeterRow
                    }
                    state.diffuseRpmError = null
                    state.repUError = null
                    state.repVError = null
                    if (state.faceIdx >= 0) {
                        val (nextU, nextV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                            scale = state.liveObject.scale,
                            axes = state.activeFaceAxes,
                            repeatsPerMeter = parsedRpm,
                        )
                        state.repU = LocaleFormatters.formatDecimal(nextU, decimals = 2)
                        state.repV = LocaleFormatters.formatDecimal(nextV, decimals = 2)
                        if (state.canEditTexture && state.livePreviewEnabled) {
                            if (state.livePreviewBaselineSnapshot == null) {
                                state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                            }
                            state.livePreviewRevision += 1
                        }
                    } else {
                        val updatedTe = BuildStudioTextureLogic.applyRepeatsPerMeterToTextureEntry(
                            entry = state.te,
                            faceIdx = state.faceIdx,
                            faceCount = state.faceCount,
                            scale = state.liveObject.scale,
                            params = state.liveObject.params,
                            repeatsPerMeter = parsedRpm,
                            sculpt = state.liveObject.sculpt,
                            isFoliage = state.liveObject.isFoliage,
                        )
                        applyLegacyTextureEntryUpdate(
                            backend = backend,
                            localId = state.liveObject.localId,
                            updatedTe = updatedTe,
                            extendedFields = extendedFields,
                            updatedStatusMsg = resources.getString(
                                BuildStudioR.string.world_build_studio_status_updated_texture,
                            ),
                            onRecordTextureEdit = onRecordTextureEdit,
                            onStatus = onStatus,
                            onApplied = {
                                state.sceneVersion = backend.sceneVersion
                                onSceneVersionRefresh?.invoke()
                                val face0 = updatedTe.face(0)
                                state.repU = LocaleFormatters.formatDecimal(face0.repeatU, decimals = 2)
                                state.repV = LocaleFormatters.formatDecimal(face0.repeatV, decimals = 2)
                            },
                        )
                    }
                },
            )
            ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_offset_u), state.offU, -1f..1f, enabled = state.canEditTexture) { state.offU = it }
            ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_offset_v), state.offV, -1f..1f, enabled = state.canEditTexture) { state.offV = it }
            ThemedLabeledSlider(
                label = viewerStringResource("world_build_studio_rotation", "Rotation"),
                value = state.rotationDeg.coerceIn(-180f, 180f),
                onValueChange = { state.rotationDeg = it },
                valueRange = -180f..180f,
                enabled = state.canEditTexture,
                unit = SliderValueUnit.DEGREES,
                modifier = Modifier.testTag("build_legacy_rotation"),
            )
        }
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_mapping))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (option in LegacyMappingOption.entries) {
                ThemedChip(
                    selected = (state.texGen and FaceAppearance.TEM_TEX_GEN_MASK) == option.wireValue,
                    enabled = state.canEditTexture,
                    onClick = { state.texGen = option.wireValue },
                    label = { Text(stringResource(option.labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_legacy_mapping_${option.testTagSuffix}"),
                )
            }
        }
        BuildStudioPlanarAlignButton(
            backend = backend,
            liveObject = state.liveObject,
            effectiveSelectedIds = effectiveSelectedIds,
            faceIdx = state.faceIdx,
            texGen = state.texGen,
            isConnected = state.canEditTexture,
            extendedFields = extendedFields,
            onRecordTextureEdit = onRecordTextureEdit,
            onApplyAlignedFace = { updatedFace ->
                state.repU = LocaleFormatters.formatDecimal(updatedFace.repeatU, decimals = 2)
                state.repV = LocaleFormatters.formatDecimal(updatedFace.repeatV, decimals = 2)
                state.offU = updatedFace.offsetU
                state.offV = updatedFace.offsetV
                state.rotationDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(updatedFace.rotation)
            },
            onStatus = onStatus,
        )
    }

    val glowExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY)
    val glowActiveCount = BuildStudioSectionBadges.nonDefaultGlowOpacityCount(
        glow = state.glow,
        tintR = state.tintR,
        tintG = state.tintG,
        tintB = state.tintB,
        alpha = state.alpha,
        alphaMode = state.diffuseAlphaMode,
        fullbright = state.fullbright,
    )
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_texture_glow_opacity),
        expanded = glowExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY) },
        activeCount = if (!glowExpanded) glowActiveCount else 0,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY)),
    ) {
        ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_glow), state.glow, 0f..1f, enabled = state.canEditTexture) { state.glow = it }
        PbrColorCard(
            title = stringResource(BuildStudioR.string.world_build_studio_legacy_tint_color),
            r = state.tintR,
            g = state.tintG,
            b = state.tintB,
            enabled = state.canEditTexture,
            onRChange = { state.tintR = it },
            onGChange = { state.tintG = it },
            onBChange = { state.tintB = it },
            onCommit = {},
            testTagPrefix = "build_legacy_tint_color",
            colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
            colorSampler = colorSampler,
            embeddedInAccordion = true,
            onApplySampledColor = { rgb ->
                state.tintR = rgb[0]
                state.tintG = rgb[1]
                state.tintB = rgb[2]
                val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr)
                val parsedRepU = LocaleFormatters.parseDecimalFloat(state.repU)
                val parsedRepV = LocaleFormatters.parseDecimalFloat(state.repV)
                if (state.canEditTexture && parsedTex != null && parsedRepU != null && parsedRepV != null) {
                    val updatedTe = buildUpdatedLegacyTextureEntry(
                        te = state.te,
                        faceIdx = state.faceIdx,
                        curFace = state.curFace,
                        textureId = parsedTex,
                        color = floatArrayOf(rgb[0], rgb[1], rgb[2], state.alpha),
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
                    applyLegacyTextureEntryUpdate(
                        backend = backend,
                        localId = state.liveObject.localId,
                        updatedTe = updatedTe,
                        extendedFields = extendedFields,
                        updatedStatusMsg = resources.getString(BuildStudioR.string.world_build_studio_status_updated_texture),
                        onRecordTextureEdit = onRecordTextureEdit,
                        onStatus = onStatus,
                    )
                }
            },
        )
        ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_opacity), state.alpha, 0f..1f, enabled = state.canEditTexture) { state.alpha = it }
        BuildStudioLegacyDiffuseAlphaSection(
            alphaMode = state.diffuseAlphaMode,
            alphaMaskCutoff = state.alphaMaskCutoff,
            enabled = state.canEditLegacyMaterial,
            onAlphaModeChange = { state.diffuseAlphaMode = it },
            onAlphaMaskCutoffChange = { state.alphaMaskCutoff = it },
        )
        FlagToggle(stringResource(BuildStudioR.string.world_build_studio_fullbright), state.fullbright, enabled = state.canEditTexture) { state.fullbright = it }
    }
}

@Composable
private fun BuildStudioLegacyBumpChannelSection(
    state: BuildStudioTextureTabState,
    backend: BuildMutationBackend,
    historyRevision: Int,
    assetDisplayNames: Map<UUID, String>,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)?,
    materialEnv: BuildMaterialEnvironment,
) {
    val pickNormalMapTitle = stringResource(BuildStudioR.string.world_build_studio_normal_map)
    BuildStudioLegacyMapCard(
        title = pickNormalMapTitle,
        tagPrefix = "build_legacy_normal",
        worldInput = materialEnv.worldInput,
        enabled = state.canEditLegacyMaterial,
        supportsInventoryBrowse = backend.supportsServerInventory,
        uuidStr = state.normMapUuidStr,
        pickedAssetName = state.pickedNormMapName,
        assetDisplayNames = assetDisplayNames,
        showManualUuid = state.showNormManualUuid,
        uuidError = state.normMapUuidError,
        onToggleManualUuid = { state.showNormManualUuid = !state.showNormManualUuid },
        onManualUuidChange = {
            state.normMapUuidStr = it.trim()
            state.pickedNormMapName = null
            state.normMapUuidError = null
        },
        onBrowseInventory = {
            val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                state.normMapUuidStr = assetId.toString()
                state.pickedNormMapName = itemName
                state.normMapUuidError = null
            }
            onOpenSlottedAssetPicker?.invoke(
                InventoryActionLogic.ASSET_TEXTURE,
                pickNormalMapTitle,
                OfflineAssetPickerSlot.LEGACY_NORMAL,
                onPicked,
            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickNormalMapTitle, onPicked)
        },
        onClear = {
            state.normMapUuidStr = ""
            state.pickedNormMapName = null
            state.normMapUuidError = null
        },
    )
    BuildStudioLegacyUvCard(
        title = stringResource(BuildStudioR.string.world_build_studio_normal_uv),
        tagPrefix = "build_legacy_normal",
        worldInput = materialEnv.worldInput,
        enabled = state.canEditLegacyMaterial,
        repU = state.normRepU,
        repV = state.normRepV,
        repUError = state.normRepUError,
        repVError = state.normRepVError,
        offU = state.normOffU,
        offV = state.normOffV,
        rotDeg = state.normRotDeg,
        onRepUChange = {
            state.normRepU = it
            state.normRepUError = null
        },
        onRepVChange = {
            state.normRepV = it
            state.normRepVError = null
        },
        onOffUChange = { state.normOffU = it },
        onOffVChange = { state.normOffV = it },
        onRotDegChange = { state.normRotDeg = it },
        onSyncWithDiffuse = state::syncNormalUvWithDiffuse,
        textureId = remember(state.normMapUuidStr) {
            BuildStudioTextureLogic.parseRequiredUuid(state.normMapUuidStr)
        },
        materialEnv = materialEnv,
        initialRepeatsPerMeter = remember(state.curLegacyMaterial, state.liveObject.scale, state.activeFaceAxes) {
            BuildStudioTextureLogic.estimateRepeatsPerMeter(
                repeatU = state.curLegacyMaterial?.normTransform?.scaleU ?: 1f,
                scale = state.liveObject.scale,
                axes = state.activeFaceAxes,
            )
        },
        faceDimensions = state.activeFaceDimensions,
        onApplyRepeatsPerMeter = { rpm ->
            val (nextU, nextV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                scale = state.liveObject.scale,
                axes = state.activeFaceAxes,
                repeatsPerMeter = rpm,
            )
            state.normRepU = LocaleFormatters.formatDecimal(nextU, decimals = 2)
            state.normRepV = LocaleFormatters.formatDecimal(nextV, decimals = 2)
            state.normRepUError = null
            state.normRepVError = null
        },
    )
    if (state.normMapUuidStr.isBlank()) {
        BuildStudioLegacyBumpinessDropdown(
            faceIdx = state.faceIdx,
            objectLocalId = state.liveObject.localId,
            historyRevision = historyRevision,
            bumpiness = state.bumpiness,
            enabled = state.canEditTexture,
            onBumpinessChange = { state.bumpiness = it },
        )
    }
}

@Composable
private fun BuildStudioLegacySpecularChannelSection(
    state: BuildStudioTextureTabState,
    backend: BuildMutationBackend,
    assetDisplayNames: Map<UUID, String>,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)?,
    materialEnv: BuildMaterialEnvironment,
    colorSampler: BuildStudioColorSamplerState?,
) {
    val pickSpecularMapTitle = stringResource(BuildStudioR.string.world_build_studio_specular_map)
    BuildStudioLegacyMapCard(
        title = pickSpecularMapTitle,
        tagPrefix = "build_legacy_specular",
        worldInput = materialEnv.worldInput,
        enabled = state.canEditLegacyMaterial,
        supportsInventoryBrowse = backend.supportsServerInventory,
        uuidStr = state.specMapUuidStr,
        pickedAssetName = state.pickedSpecMapName,
        assetDisplayNames = assetDisplayNames,
        showManualUuid = state.showSpecManualUuid,
        uuidError = state.specMapUuidError,
        onToggleManualUuid = { state.showSpecManualUuid = !state.showSpecManualUuid },
        onManualUuidChange = {
            state.specMapUuidStr = it.trim()
            state.pickedSpecMapName = null
            state.specMapUuidError = null
        },
        onBrowseInventory = {
            val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                state.specMapUuidStr = assetId.toString()
                state.pickedSpecMapName = itemName
                state.specMapUuidError = null
            }
            onOpenSlottedAssetPicker?.invoke(
                InventoryActionLogic.ASSET_TEXTURE,
                pickSpecularMapTitle,
                OfflineAssetPickerSlot.LEGACY_SPECULAR,
                onPicked,
            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickSpecularMapTitle, onPicked)
        },
        onClear = {
            state.specMapUuidStr = ""
            state.pickedSpecMapName = null
            state.specMapUuidError = null
        },
    )
    BuildStudioLegacyUvCard(
        title = stringResource(BuildStudioR.string.world_build_studio_specular_uv),
        tagPrefix = "build_legacy_specular",
        worldInput = materialEnv.worldInput,
        enabled = state.canEditLegacyMaterial,
        repU = state.specRepU,
        repV = state.specRepV,
        repUError = state.specRepUError,
        repVError = state.specRepVError,
        offU = state.specOffU,
        offV = state.specOffV,
        rotDeg = state.specRotDeg,
        onRepUChange = {
            state.specRepU = it
            state.specRepUError = null
        },
        onRepVChange = {
            state.specRepV = it
            state.specRepVError = null
        },
        onOffUChange = { state.specOffU = it },
        onOffVChange = { state.specOffV = it },
        onRotDegChange = { state.specRotDeg = it },
        onSyncWithDiffuse = state::syncSpecularUvWithDiffuse,
        textureId = remember(state.specMapUuidStr) {
            BuildStudioTextureLogic.parseRequiredUuid(state.specMapUuidStr)
        },
        materialEnv = materialEnv,
        initialRepeatsPerMeter = remember(state.curLegacyMaterial, state.liveObject.scale, state.activeFaceAxes) {
            BuildStudioTextureLogic.estimateRepeatsPerMeter(
                repeatU = state.curLegacyMaterial?.specTransform?.scaleU ?: 1f,
                scale = state.liveObject.scale,
                axes = state.activeFaceAxes,
            )
        },
        faceDimensions = state.activeFaceDimensions,
        onApplyRepeatsPerMeter = { rpm ->
            val (nextU, nextV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                scale = state.liveObject.scale,
                axes = state.activeFaceAxes,
                repeatsPerMeter = rpm,
            )
            state.specRepU = LocaleFormatters.formatDecimal(nextU, decimals = 2)
            state.specRepV = LocaleFormatters.formatDecimal(nextV, decimals = 2)
            state.specRepUError = null
            state.specRepVError = null
        },
    )
    BuildStudioLegacyReflectanceCard(
        glossiness = state.glossiness,
        environmentIntensity = state.envIntensity,
        specR = state.specR,
        specG = state.specG,
        specB = state.specB,
        enabled = state.canEditLegacyMaterial,
        colorSampler = colorSampler,
        onGlossinessChange = { state.glossiness = it },
        onEnvironmentChange = { state.envIntensity = it },
        onSpecRChange = { state.specR = it },
        onSpecGChange = { state.specG = it },
        onSpecBChange = { state.specB = it },
    )
    if (state.specMapUuidStr.isBlank()) {
        BuildStudioLegacyShininessChips(
            shininess = state.shininess,
            enabled = state.canEditTexture,
            onShininessChange = { state.shininess = it },
        )
    }
}

@Composable
private fun BuildStudioLegacyApplyButton(
    state: BuildStudioTextureTabState,
    backend: BuildMutationBackend,
    extendedFields: BuildStudioExtendedFields,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        BuildTextureSnapshot,
        BuildTextureSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildLegacyMaterialSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onBufferedEditsDirtyChange: (Boolean) -> Unit,
    onSceneVersionRefresh: (() -> Unit)?,
    resources: Resources,
    scope: CoroutineScope,
) {
    val invalidUuidMsg = stringResource(BuildStudioR.string.world_build_studio_invalid_uuid_error)
    val localTexMaterialErrorMsg = stringResource(BuildStudioR.string.world_build_studio_legacy_material_local_texture_error)
    val invalidNumberMsg = stringResource(BuildStudioR.string.world_build_studio_invalid_number_error)
    val fixInvalidNumbersStatus =
        stringResource(BuildStudioR.string.world_build_studio_fix_invalid_numbers_status)

    ThemedButton(
        enabled = state.canEditTexture && !state.legacyMaterialInFlight,
        onClick = {
            state.clearLivePreviewPending()
            val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr)
            val parsedRepU = LocaleFormatters.parseDecimalFloat(state.repU)
            val parsedRepV = LocaleFormatters.parseDecimalFloat(state.repV)
            state.repUError = if (parsedRepU == null) invalidNumberMsg else null
            state.repVError = if (parsedRepV == null) invalidNumberMsg else null
            if (parsedTex == null) {
                state.legacyTexUuidError = invalidUuidMsg
                state.showLegacyManualUuid = true
                state.legacyChannel = LegacyMaterialChannel.DIFFUSE
                onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_invalid_texture_uuid, invalidUuidMsg), true)
                return@ThemedButton
            }
            state.legacyTexUuidError = null
            if (parsedRepU == null || parsedRepV == null) {
                state.legacyChannel = LegacyMaterialChannel.DIFFUSE
                onStatus(fixInvalidNumbersStatus, true)
                return@ThemedButton
            }
            val updatedTe =
                buildUpdatedLegacyTextureEntry(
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
            if (!state.canEditLegacyMaterial) {
                applyLegacyTextureEntryUpdate(
                    backend = backend,
                    localId = state.liveObject.localId,
                    updatedTe = updatedTe,
                    extendedFields = extendedFields,
                    updatedStatusMsg = resources.getString(BuildStudioR.string.world_build_studio_status_updated_texture),
                    onRecordTextureEdit = onRecordTextureEdit,
                    onStatus = onStatus,
                    onApplied = { onBufferedEditsDirtyChange(false) },
                )
                return@ThemedButton
            }

            val parsedNormRes = BuildStudioTextureLogic.parseOptionalUuid(state.normMapUuidStr)
            if (parsedNormRes.isFailure) {
                state.normMapUuidError = invalidUuidMsg
                state.showNormManualUuid = true
                state.legacyChannel = LegacyMaterialChannel.BUMPINESS
                onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_invalid_texture_uuid, invalidUuidMsg), true)
                return@ThemedButton
            }
            val parsedNormId = parsedNormRes.getOrNull()
            if (parsedNormId != null && LocalTextureRegistry.isLocalTextureId(parsedNormId)) {
                state.normMapUuidError = localTexMaterialErrorMsg
                state.showNormManualUuid = true
                state.legacyChannel = LegacyMaterialChannel.BUMPINESS
                onStatus(localTexMaterialErrorMsg, true)
                return@ThemedButton
            }
            state.normMapUuidError = null

            val parsedSpecRes = BuildStudioTextureLogic.parseOptionalUuid(state.specMapUuidStr)
            if (parsedSpecRes.isFailure) {
                state.specMapUuidError = invalidUuidMsg
                state.showSpecManualUuid = true
                state.legacyChannel = LegacyMaterialChannel.SHININESS
                onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_invalid_texture_uuid, invalidUuidMsg), true)
                return@ThemedButton
            }
            val parsedSpecId = parsedSpecRes.getOrNull()
            if (parsedSpecId != null && LocalTextureRegistry.isLocalTextureId(parsedSpecId)) {
                state.specMapUuidError = localTexMaterialErrorMsg
                state.showSpecManualUuid = true
                state.legacyChannel = LegacyMaterialChannel.SHININESS
                onStatus(localTexMaterialErrorMsg, true)
                return@ThemedButton
            }
            state.specMapUuidError = null

            val parsedNormRepU = LocaleFormatters.parseDecimalFloat(state.normRepU)
            val parsedNormRepV = LocaleFormatters.parseDecimalFloat(state.normRepV)
            state.normRepUError = if (parsedNormRepU == null) invalidNumberMsg else null
            state.normRepVError = if (parsedNormRepV == null) invalidNumberMsg else null
            if (parsedNormRepU == null || parsedNormRepV == null) {
                state.legacyChannel = LegacyMaterialChannel.BUMPINESS
                onStatus(fixInvalidNumbersStatus, true)
                return@ThemedButton
            }
            val parsedSpecRepU = LocaleFormatters.parseDecimalFloat(state.specRepU)
            val parsedSpecRepV = LocaleFormatters.parseDecimalFloat(state.specRepV)
            state.specRepUError = if (parsedSpecRepU == null) invalidNumberMsg else null
            state.specRepVError = if (parsedSpecRepV == null) invalidNumberMsg else null
            if (parsedSpecRepU == null || parsedSpecRepV == null) {
                state.legacyChannel = LegacyMaterialChannel.SHININESS
                onStatus(fixInvalidNumbersStatus, true)
                return@ThemedButton
            }

            val draftLegacyMaterial = LegacyMaterial(
                diffuseAlphaMode = state.diffuseAlphaMode,
                alphaMaskCutoff = state.alphaMaskCutoff.coerceIn(0, 255),
                normMap = parsedNormId,
                normTransform = TextureTransform(
                    offsetU = state.normOffU,
                    offsetV = state.normOffV,
                    scaleU = parsedNormRepU,
                    scaleV = parsedNormRepV,
                    rotation = BuildStudioTextureLogic.degreesToRadians(state.normRotDeg),
                ),
                specMap = parsedSpecId,
                specTransform = TextureTransform(
                    offsetU = state.specOffU,
                    offsetV = state.specOffV,
                    scaleU = parsedSpecRepU,
                    scaleV = parsedSpecRepV,
                    rotation = BuildStudioTextureLogic.degreesToRadians(state.specRotDeg),
                ),
                specColorR = state.specR.coerceIn(0f, 1f),
                specColorG = state.specG.coerceIn(0f, 1f),
                specColorB = state.specB.coerceIn(0f, 1f),
                specColorA = 1f,
                specExp = state.glossiness.coerceIn(0, 255),
                envIntensity = state.envIntensity.coerceIn(0, 255),
            )
            val shouldCommitLegacy = BuildStudioTextureLogic.shouldCommitLegacyMaterial(
                baseline = state.curLegacyMaterial,
                draft = draftLegacyMaterial,
            )
            if (!shouldCommitLegacy) {
                applyLegacyTextureEntryUpdate(
                    backend = backend,
                    localId = state.liveObject.localId,
                    updatedTe = updatedTe,
                    extendedFields = extendedFields,
                    updatedStatusMsg = resources.getString(BuildStudioR.string.world_build_studio_status_updated_texture),
                    onRecordTextureEdit = onRecordTextureEdit,
                    onStatus = onStatus,
                    onApplied = { onBufferedEditsDirtyChange(false) },
                )
                return@ThemedButton
            }

            val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(state.faceIdx, state.faceCount)
            val materialToCommit = if (BuildStudioTextureLogic.isDefaultLegacyMaterial(draftLegacyMaterial)) {
                null
            } else {
                draftLegacyMaterial
            }
            val prevTexSnap = extendedFields.textureSnapshot
            val nextTexSnap = BuildTextureSnapshot.from(updatedTe)
            val prevMatMap = extendedFields.legacyMaterialSnapshot.faces.toMutableMap()
            if (state.curLegacyMaterial != null) {
                for (f in targetFaces) {
                    prevMatMap.putIfAbsent(f, state.curLegacyMaterial)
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

            state.legacyMaterialInFlight = true
            scope.launch {
                try {
                    val teOk = if (updatedTe != state.te) {
                        backend.updateObjectTextureEntry(state.liveObject.localId, updatedTe) {
                            onStatus(it, true)
                        }
                    } else {
                        true
                    }
                    if (!teOk) return@launch
                    val matOk = backend.commitLegacyMaterialEdit(
                        localId = state.liveObject.localId,
                        faceIndices = targetFaces,
                        material = materialToCommit,
                        onError = { onStatus(it, true) },
                    )
                    if (matOk) {
                        extendedFields.textureSnapshot = nextTexSnap
                        extendedFields.legacyMaterialSnapshot = nextMatSnap
                        onBufferedEditsDirtyChange(false)
                        onRecordLegacyMaterialEdit(prevTexSnap, nextTexSnap, prevMatSnap, nextMatSnap)
                        state.sceneVersion = backend.sceneVersion
                        onSceneVersionRefresh?.invoke()
                        onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_updated_texture), false)
                    }
                } finally {
                    state.legacyMaterialInFlight = false
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("build_apply_texture"),
    ) { Text(stringResource(BuildStudioR.string.world_build_studio_apply_texture_material)) }
}

internal fun buildUpdatedLegacyTextureEntry(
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

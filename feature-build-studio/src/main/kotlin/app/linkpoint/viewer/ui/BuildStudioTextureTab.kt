package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalInsideModalWindow
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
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
            val syncMaterialsEnabled = state.canEditTexture && state.canEditLegacyMaterial
            val syncCardLook = LocalLinkpointLook.current
            val syncCardColors = MaterialTheme.colorScheme
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = syncCardColors.surfaceContainer,
                borderColor = if (state.isMaterialUvSyncActive) {
                    syncCardColors.themedBorderTint(syncCardColors.primaryContainer, alpha = 0.4f)
                } else {
                    null
                },
                enabled = syncMaterialsEnabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_sync_materials),
                    summary = stringResource(BuildStudioR.string.world_build_studio_sync_materials_summary),
                    checked = state.syncMaterials,
                    enabled = syncMaterialsEnabled,
                    onCheckedChange = state::setSyncMaterialsEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = syncCardLook,
                                defaultHorizontal = syncCardLook.densityTokens.cardPadding,
                            ),
                        )
                        .testTag("build_legacy_sync_materials"),
                )
            }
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

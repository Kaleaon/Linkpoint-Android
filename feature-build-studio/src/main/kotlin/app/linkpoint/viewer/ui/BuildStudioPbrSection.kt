package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialEdit
import app.linkpoint.core.scene.MaterialFaceState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.resolveEditorState
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSingleSelectChipGroup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
private fun BuildStudioPbrCapabilityBanner(message: String) {
    ThemedInlineStatusBanner(
        message = message,
        tone = StatusBadgeTone.ERROR,
        icon = null,
        textStyle = MaterialTheme.typography.labelMedium,
        bottomAction = {
            CapabilityTechnicalDetailsDisclosure(
                missingCapability = "ModifyMaterialParams",
                testTagPrefix = "build_pbr_capability_details",
            )
        },
        modifier = Modifier.testTag("build_pbr_cap_unavailable"),
    )
}

@Composable
fun BuildStudioPbrSection(
    backend: BuildMutationBackend,
    liveObject: SimObject,
    faceIdx: Int,
    faceCount: Int,
    sceneVersion: Long,
    capabilities: Map<String, String>,
    assetDisplayNames: Map<UUID, String>,
    isConnected: Boolean = backend.canMutate,
    materialEnv: BuildMaterialEnvironment = BuildMaterialEnvironment.Offline(),
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit = { _, _, _ -> },
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)? = null,
    onRecordPbrMaterialEdit: (
        prevPbr: BuildPbrMaterialSnapshot,
        nextPbr: BuildPbrMaterialSnapshot,
    ) -> Unit = { _, _ -> },
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: () -> Unit,
    colorSampler: BuildStudioColorSamplerState? = null,
    onClose: () -> Unit = {},
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val hasModifyCap = remember(capabilities, backend.isLiveSession) {
        !backend.isLiveSession || BuildStudioTextureLogic.hasModifyMaterialCapability(capabilities)
    }
    val capabilityUnavailableMsg = stringResource(BuildStudioR.string.world_build_studio_pbr_capability_unavailable)
    val pickMaterialTitle = stringResource(BuildStudioR.string.world_build_studio_picker_title_material)
    val pickTextureTitle = stringResource(BuildStudioR.string.world_build_studio_picker_title_texture)
    val blankMaterialLabel = viewerStringResource("world_build_studio_pbr_blank_material", "Blank Material")
    val invalidUuidMsg = stringResource(BuildStudioR.string.world_build_studio_invalid_uuid_error)
    val inspectionFaceIdx =
        remember(faceIdx, liveObject.materialIds, faceCount) {
            BuildStudioTextureLogic.resolveInspectionFaceIndex(faceIdx, liveObject.materialIds, faceCount)
        }
    val sceneFaceMaterialId =
        remember(liveObject.materialIds, inspectionFaceIdx) {
            BuildStudioTextureLogic.resolveFaceMaterialId(liveObject.materialIds, inspectionFaceIdx)
        }
    var appliedBaseMaterialOverride by remember(liveObject.localId, faceIdx, sceneFaceMaterialId) {
        mutableStateOf<UUID?>(null)
    }
    val faceMaterialId = sceneFaceMaterialId ?: appliedBaseMaterialOverride
    val faceOverride =
        remember(liveObject.localId, inspectionFaceIdx, sceneVersion) {
            backend.scene.overridesFor(liveObject.localId)?.get(inspectionFaceIdx)
        }

    var fetchedBaseMaterial by remember(faceMaterialId, materialEnv) {
        mutableStateOf<GltfMaterial?>(faceMaterialId?.let { materialEnv.peekBaseMaterial(it) })
    }
    var loadingBaseMaterial by remember(faceMaterialId, materialEnv) { mutableStateOf(false) }
    val pbrContext = LocalContext.current
    val baseMaterialLoadFailedMsg = stringResource(BuildStudioR.string.world_build_studio_base_material_load_failed)
    LaunchedEffect(faceMaterialId, materialEnv) {
        val matId = faceMaterialId
        if (matId == null || matId == Llsd.NIL_UUID || matId == BLANK_MATERIAL_ASSET_ID) {
            fetchedBaseMaterial = null
            loadingBaseMaterial = false
            return@LaunchedEffect
        }
        val cached = materialEnv.peekBaseMaterial(matId)
        if (cached != null) {
            fetchedBaseMaterial = cached
            loadingBaseMaterial = false
            return@LaunchedEffect
        }
        loadingBaseMaterial = true
        val result = materialEnv.loadBaseMaterial(matId)
        loadingBaseMaterial = false
        result
            .onSuccess { fetchedBaseMaterial = it }
            .onFailure { err ->
                fetchedBaseMaterial = null
                onStatus(
                    err.toUserFacingError(
                        pbrContext,
                        fallbackMessage = baseMaterialLoadFailedMsg,
                        logTag = "BuildStudioPbrSection",
                    ),
                    true,
                )
            }
    }

    val resolvedState =
        remember(fetchedBaseMaterial, faceOverride, faceMaterialId) {
            resolveEditorState(fetchedBaseMaterial, faceOverride, faceMaterialId)
        }
    var editorState by remember(liveObject.localId, faceIdx, resolvedState) {
        mutableStateOf(resolvedState)
    }
    var pbrCommitInFlight by remember(liveObject.localId) { mutableStateOf(false) }

    var baseMatUuidStr by remember(liveObject.localId, faceIdx, faceMaterialId) {
        mutableStateOf(faceMaterialId?.toString().orEmpty())
    }
    var pickedBaseMatName by remember(liveObject.localId, faceIdx, faceMaterialId) {
        mutableStateOf<String?>(null)
    }
    var showBaseManualUuid by remember(liveObject.localId, faceIdx) { mutableStateOf(false) }
    var baseMatUuidError by remember(liveObject.localId, faceIdx) { mutableStateOf<String?>(null) }

    var metallic by remember(editorState) { mutableFloatStateOf(editorState.material.metallicFactor) }
    var roughness by remember(editorState) { mutableFloatStateOf(editorState.material.roughnessFactor) }
    var transparency by remember(editorState) { mutableFloatStateOf(editorState.transparency) }
    var baseR by remember(editorState) { mutableFloatStateOf(editorState.material.baseColor.getOrElse(0) { 1f }) }
    var baseG by remember(editorState) { mutableFloatStateOf(editorState.material.baseColor.getOrElse(1) { 1f }) }
    var baseB by remember(editorState) { mutableFloatStateOf(editorState.material.baseColor.getOrElse(2) { 1f }) }
    var emissiveR by remember(editorState) { mutableFloatStateOf(editorState.material.emissive.getOrElse(0) { 0f }) }
    var emissiveG by remember(editorState) { mutableFloatStateOf(editorState.material.emissive.getOrElse(1) { 0f }) }
    var emissiveB by remember(editorState) { mutableFloatStateOf(editorState.material.emissive.getOrElse(2) { 0f }) }
    var alphaCutoff by remember(editorState) { mutableFloatStateOf(editorState.material.alphaCutoff) }

    var texBaseColorStr by remember(editorState) {
        mutableStateOf(
            editorState.material.textures[TextureSlot.BASE_COLOR]
                ?.toString()
                .orEmpty(),
        )
    }
    var texMetallicRoughnessStr by remember(editorState) {
        mutableStateOf(
            editorState.material.textures[TextureSlot.METALLIC_ROUGHNESS]
                ?.toString()
                .orEmpty(),
        )
    }
    var texNormalStr by remember(editorState) {
        mutableStateOf(
            editorState.material.textures[TextureSlot.NORMAL]
                ?.toString()
                .orEmpty(),
        )
    }
    var texEmissiveStr by remember(editorState) {
        mutableStateOf(
            editorState.material.textures[TextureSlot.EMISSIVE]
                ?.toString()
                .orEmpty(),
        )
    }

    val controlsEnabled = isConnected && BuildStudioTextureLogic.canCommitPbrEdit(editorState, hasModifyCap, pbrCommitInFlight)

    fun applyBaseMaterial(parsed: UUID) {
        if (!hasModifyCap) {
            onStatus(capabilityUnavailableMsg, true)
            return
        }
        val objectId = liveObject.fullId
        if (objectId == null) {
            onStatus(pbrContext.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), true)
            return
        }
        val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(faceIdx, faceCount)
        val targetLabel = BuildStudioTextureLogic.formatTargetFaceLabel(faceIdx, faceCount).asString(pbrContext)
        val prevPbrSnap = BuildPbrMaterialSnapshot.from(
            obj = liveObject,
            faceOverrides = backend.scene.overridesFor(liveObject.localId),
            baseMaterialLookup = materialEnv::peekBaseMaterial,
        )
        scope.launch {
            pbrCommitInFlight = true
            try {
                var errorReported = false
                val flushed =
                    try {
                        backend.applyBaseMaterial(
                            localId = liveObject.localId,
                            objectId = objectId,
                            faceIndices = targetFaces,
                            materialId = parsed,
                            onError = { msg ->
                                errorReported = true
                                onStatus(msg, true)
                            },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                if (flushed) {
                    appliedBaseMaterialOverride = parsed
                    materialEnv.prefetchBaseMaterial(parsed)
                    val nextBaseIds = prevPbrSnap.baseMaterialIds.toMutableMap()
                    val nextOverrides = prevPbrSnap.overrides.toMutableMap()
                    for (face in targetFaces) {
                        if (parsed == Llsd.NIL_UUID) {
                            val _ = nextBaseIds.remove(face)
                        } else {
                            nextBaseIds[face] = parsed
                        }
                        val _ = nextOverrides.remove(face)
                    }
                    onRecordPbrMaterialEdit(
                        prevPbrSnap,
                        BuildPbrMaterialSnapshot(baseMaterialIds = nextBaseIds, overrides = nextOverrides),
                    )
                    onSceneVersionRefresh()
                    onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_applied_base_material, targetLabel), false)
                } else if (!errorReported) {
                    onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_failed_base_material, targetLabel), true)
                }
            } finally {
                pbrCommitInFlight = false
            }
        }
    }

    fun commitPbrEdit(edit: MaterialEdit) {
        when (val plan = BuildStudioTextureLogic.preparePbrCommit(editorState, edit, hasModifyCap, pbrCommitInFlight)) {
            is PbrCommitPlan.Blocked -> {
                if (plan.reason == PbrBlockReason.MISSING_CAPABILITY) {
                    onStatus(capabilityUnavailableMsg, true)
                }
                return
            }

            is PbrCommitPlan.Ready -> {
                val objectId = liveObject.fullId
                if (objectId == null) {
                    onStatus(pbrContext.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), true)
                    return
                }
                val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(faceIdx, faceCount)
                val targetLabel = BuildStudioTextureLogic.formatTargetFaceLabel(faceIdx, faceCount).asString(pbrContext)
                val prevPbrSnap = BuildPbrMaterialSnapshot.from(
                    obj = liveObject,
                    faceOverrides = backend.scene.overridesFor(liveObject.localId),
                    baseMaterialLookup = materialEnv::peekBaseMaterial,
                )
                val previousState = editorState
                editorState = plan.nextState
                scope.launch {
                    pbrCommitInFlight = true
                    try {
                        var errorReported = false
                        val succeeded =
                            try {
                                backend.commitFacesMaterialEdit(
                                    localId = liveObject.localId,
                                    objectId = objectId,
                                    faceIndices = targetFaces,
                                    material = plan.document,
                                    onError = { msg ->
                                        errorReported = true
                                        onStatus(msg, true)
                                    },
                                )
                            } catch (e: CancellationException) {
                                editorState = previousState
                                throw e
                            } catch (_: Exception) {
                                false
                            }
                        editorState =
                            BuildStudioTextureLogic.resolvePbrCommitOutcome(
                                previousState = previousState,
                                nextState = plan.nextState,
                                succeeded = succeeded,
                            )
                        if (succeeded) {
                            val nextOverrides = prevPbrSnap.overrides.toMutableMap()
                            for (face in targetFaces) {
                                nextOverrides[face] = plan.document
                            }
                            onRecordPbrMaterialEdit(
                                prevPbrSnap,
                                prevPbrSnap.copy(overrides = nextOverrides),
                            )
                            onSceneVersionRefresh()
                            onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_committed_pbr_override, targetLabel), false)
                        } else if (!errorReported) {
                            onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_commit_pbr_failed, targetLabel), true)
                        }
                    } finally {
                        pbrCommitInFlight = false
                    }
                }
            }
        }
    }

    if (!hasModifyCap) BuildStudioPbrCapabilityBanner(capabilityUnavailableMsg)

    // On-Device PBR Scanner & Local Preview Card (zero L$, client-only, live session only)
    if (materialEnv is BuildMaterialEnvironment.Live) {
        FeatureBuildStudioHostBridge.modals.PbrScannerCard(
            host = materialEnv.host,
            liveObject = liveObject,
            faceIdx = faceIdx,
            inspectionFaceIdx = inspectionFaceIdx,
            onStatus = onStatus,
            onSceneVersionRefresh = onSceneVersionRefresh,
            onClose = onClose,
        )
    }

    // Base Material Card
    val baseExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_BASE)
    val hasCustomPbr = BuildStudioSectionBadges.hasCustomPbrMaterial(faceMaterialId)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_pbr_base_material),
        expanded = baseExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_BASE) },
        hasActiveOverride = !baseExpanded && hasCustomPbr,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_BASE),
        containerModifier = Modifier.fillMaxWidth().testTag("build_pbr_base_card"),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_BASE)),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            AdaptiveCompactEntityHeader(
                title = {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_pbr_base_material),
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                    )
                },
                trailing = {
                    val isActiveBadge =
                        editorState.faceState == MaterialFaceState.OVERRIDE ||
                            editorState.faceState == MaterialFaceState.BASE_ONLY
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = if (isActiveBadge) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f) else contentCs.surfaceContainerHighest,
                        borderColor = if (isActiveBadge) {
                            contentCs.themedBorderTint(contentCs.primaryContainer, alpha = 0.5f)
                        } else {
                            null
                        },
                        modifier = Modifier.testTag("build_pbr_face_state"),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.listSpacing,
                                vertical = LocalLinkpointDensity.current.microSpacing,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Box(
                                modifier =
                                Modifier
                                    .size(6.dp)
                                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                    .background(if (isActiveBadge) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
                            )
                            Text(
                                text = stringResource(BuildStudioTextureLogic.faceStateLabelRes(editorState.faceState)),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isActiveBadge) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )

            if (loadingBaseMaterial) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_pbr_loading_base),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            val resolvedBaseName =
                remember(assetDisplayNames, baseMatUuidStr, pickedBaseMatName, blankMaterialLabel) {
                    val parsedBaseId = BuildStudioTextureLogic.parseRequiredUuid(baseMatUuidStr)
                    pickedBaseMatName
                        ?: if (parsedBaseId == BLANK_MATERIAL_ASSET_ID) {
                            blankMaterialLabel
                        } else {
                            BuildStudioTextureLogic.resolveAssetDisplayName(
                                assetDisplayNames,
                                parsedBaseId,
                            )
                        }
                }
            AdaptiveCompactEntityHeader(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                leading = {
                    Icon(
                        imageVector = LinkpointIcons.Layout.Layers,
                        contentDescription = null,
                        tint = contentCs.primary,
                    )
                },
                title = {
                    Text(
                        text =
                        resolvedBaseName
                            ?: if (baseMatUuidStr.isBlank()) {
                                stringResource(BuildStudioR.string.world_build_studio_no_asset_selected)
                            } else {
                                stringResource(BuildStudioR.string.world_build_studio_custom_uuid)
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("build_pbr_base_name"),
                    )
                    ThemedButton(
                        onClick = { showBaseManualUuid = !showBaseManualUuid },
                        variant = ThemedButtonVariant.TEXT,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_pbr_base_manual_toggle"),
                    ) {
                        Text(
                            stringResource(
                                if (showBaseManualUuid) {
                                    BuildStudioR.string.world_build_studio_hide_uuid
                                } else {
                                    BuildStudioR.string.world_build_studio_manual_uuid
                                },
                            ),
                        )
                    }
                },
                trailing = {
                    ThemedButton(
                        enabled = isConnected && backend.supportsServerInventory && !pbrCommitInFlight,
                        variant = ThemedButtonVariant.OUTLINED,
                        onClick = {
                            onOpenAssetPicker(InventoryActionLogic.ASSET_MATERIAL, pickMaterialTitle) { assetId, itemName ->
                                baseMatUuidStr = assetId.toString()
                                pickedBaseMatName = itemName
                                baseMatUuidError = null
                                applyBaseMaterial(assetId)
                            }
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_pbr_base_browse"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_studio_browse))
                    }
                },
            )

            if (showBaseManualUuid || baseMatUuidError != null) {
                ThemedTextField(
                    value = baseMatUuidStr,
                    onValueChange = {
                        baseMatUuidStr = it.trim()
                        pickedBaseMatName = null
                        baseMatUuidError = null
                    },
                    label = { Text(stringResource(BuildStudioR.string.world_build_studio_pbr_base_material_uuid)) },
                    isError = baseMatUuidError != null,
                    errorMessage = baseMatUuidError,
                    singleLine = true,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(materialEnv.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                        .testTag("build_pbr_base_uuid"),
                )
            }

            AdaptiveActionButtonGroup(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { buttonModifier ->
                ThemedButton(
                    enabled = isConnected && !pbrCommitInFlight,
                    onClick = {
                        val parsed = BuildStudioTextureLogic.parseRequiredUuid(baseMatUuidStr)
                        if (parsed == null) {
                            baseMatUuidError = invalidUuidMsg
                            showBaseManualUuid = true
                            onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_enter_valid_base_material_uuid), true)
                            return@ThemedButton
                        }
                        baseMatUuidError = null
                        applyBaseMaterial(parsed)
                    },
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_pbr_apply_material"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_pbr_apply_material))
                }

                ThemedButton(
                    enabled = isConnected && !pbrCommitInFlight,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = {
                        if (!hasModifyCap) {
                            onStatus(capabilityUnavailableMsg, true)
                            return@ThemedButton
                        }
                        val objectId = liveObject.fullId
                        if (objectId == null) {
                            onStatus(pbrContext.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), true)
                            return@ThemedButton
                        }
                        val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(faceIdx, faceCount)
                        val targetLabel = BuildStudioTextureLogic.formatTargetFaceLabel(faceIdx, faceCount).asString(pbrContext)
                        scope.launch {
                            pbrCommitInFlight = true
                            try {
                                var errorReported = false
                                val flushed =
                                    try {
                                        backend.applyBaseMaterial(
                                            localId = liveObject.localId,
                                            objectId = objectId,
                                            faceIndices = targetFaces,
                                            materialId = Llsd.NIL_UUID,
                                            onError = { msg ->
                                                errorReported = true
                                                onStatus(msg, true)
                                            },
                                        )
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        false
                                    }
                                if (flushed) {
                                    appliedBaseMaterialOverride = null
                                    onSceneVersionRefresh()
                                    onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_cleared_pbr_override, targetLabel), false)
                                } else if (!errorReported) {
                                    onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_failed_clear_pbr_override, targetLabel), true)
                                }
                            } finally {
                                pbrCommitInFlight = false
                            }
                        }
                    },
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_pbr_clear_override"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_pbr_clear_override))
                }
            }

            if (!backend.supportsServerInventory) {
                ThemedButton(
                    enabled = isConnected && !pbrCommitInFlight,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = {
                        baseMatUuidStr = BLANK_MATERIAL_ASSET_ID.toString()
                        pickedBaseMatName = blankMaterialLabel
                        baseMatUuidError = null
                        applyBaseMaterial(BLANK_MATERIAL_ASSET_ID)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_pbr_apply_blank_material"),
                ) {
                    Text(blankMaterialLabel)
                }
            }
        }
    }

    if (!editorState.editable) {
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = cs.surfaceContainerLow,
            shape = LocalLinkpointLook.current.cardShape,
            modifier = Modifier.fillMaxWidth().testTag("build_pbr_disabled_prompt"),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_pbr_apply_base_prompt),
                style = MaterialTheme.typography.bodySmall,
                color = frostedCs.onSurfaceVariant,
                modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
            )
        }
    }

    val pbrParamsExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_PBR_PARAMETERS)
    val assignedPbrTextureCount = listOf(texBaseColorStr, texMetallicRoughnessStr, texNormalStr, texEmissiveStr)
        .count { it.isNotBlank() }
    val pbrParamsActiveCount = BuildStudioSectionBadges.nonDefaultPbrParameterCount(
        metallic = metallic,
        roughness = roughness,
        transparency = transparency,
        baseR = baseR,
        baseG = baseG,
        baseB = baseB,
        emissiveR = emissiveR,
        emissiveG = emissiveG,
        emissiveB = emissiveB,
        alphaMode = editorState.material.alphaMode,
        alphaCutoff = alphaCutoff,
        doubleSided = editorState.material.doubleSided,
        assignedTextureCount = assignedPbrTextureCount,
    )
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_texture_pbr_parameters),
        expanded = pbrParamsExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_PBR_PARAMETERS) },
        activeCount = if (!pbrParamsExpanded) pbrParamsActiveCount else 0,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_PBR_PARAMETERS),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_PBR_PARAMETERS)),
    ) {
        // Surface Overrides
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_pbr_surface_overrides))
        ThemedLabeledSlider(
            label = stringResource(BuildStudioR.string.world_build_studio_pbr_metallic),
            value = metallic.coerceIn(0f, 1f),
            onValueChange = { metallic = it },
            valueRange = 0f..1f,
            enabled = controlsEnabled,
            valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
            onValueChangeFinished = { commitPbrEdit(MaterialEdit.MetallicFactor(metallic)) },
            modifier = Modifier.testTag("build_pbr_metallic"),
        )
        ThemedLabeledSlider(
            label = stringResource(BuildStudioR.string.world_build_studio_pbr_roughness),
            value = roughness.coerceIn(0f, 1f),
            onValueChange = { roughness = it },
            valueRange = 0f..1f,
            enabled = controlsEnabled,
            valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
            onValueChangeFinished = { commitPbrEdit(MaterialEdit.RoughnessFactor(roughness)) },
            modifier = Modifier.testTag("build_pbr_roughness"),
        )
        ThemedLabeledSlider(
            label = stringResource(BuildStudioR.string.world_build_studio_pbr_transparency),
            value = transparency.coerceIn(0f, 100f),
            onValueChange = { transparency = it },
            valueRange = 0f..100f,
            enabled = controlsEnabled,
            valueFormatter = { "${it.roundToInt()}%" },
            onValueChangeFinished = { commitPbrEdit(MaterialEdit.Transparency(transparency)) },
            modifier = Modifier.testTag("build_pbr_transparency"),
        )

        BuildStudioPbrColorCards(
            baseR = baseR,
            baseG = baseG,
            baseB = baseB,
            emissiveR = emissiveR,
            emissiveG = emissiveG,
            emissiveB = emissiveB,
            controlsEnabled = controlsEnabled,
            colorSampler = colorSampler,
            onBaseChange = { r, g, b ->
                baseR = r
                baseG = g
                baseB = b
            },
            onEmissiveChange = { r, g, b ->
                emissiveR = r
                emissiveG = g
                emissiveB = b
            },
            onCommitBase = { rgb -> commitPbrEdit(MaterialEdit.BaseColor(rgb)) },
            onCommitEmissive = { rgb -> commitPbrEdit(MaterialEdit.EmissiveColor(rgb)) },
        )

        // Alpha & Rendering
        ThemedSectionTitle(viewerStringResource("world_build_studio_pbr_alpha_rendering", "Alpha & Rendering"))
        val alphaModes = listOf(
            AlphaMode.OPAQUE to ViewerResourceBridge.stringResByName("world_build_studio_pbr_alpha_opaque", "Opaque"),
            AlphaMode.MASK to BuildStudioR.string.world_build_studio_pbr_alpha_mask,
            AlphaMode.BLEND to BuildStudioR.string.world_build_studio_pbr_alpha_blend,
        )
        ThemedSingleSelectChipGroup(
            options = alphaModes,
            isSelected = { (mode, _) -> editorState.material.alphaMode == mode },
            onSelect = { (mode, _) -> commitPbrEdit(MaterialEdit.AlphaMode(mode)) },
            optionLabel = { (_, labelRes) -> Text(stringResource(labelRes)) },
            enabled = controlsEnabled,
            optionModifier = { (mode, _) ->
                Modifier.testTag("build_pbr_alpha_${mode.name.lowercase()}")
            },
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        )
        ThemedLabeledSlider(
            label = stringResource(BuildStudioR.string.world_build_studio_pbr_alpha_cutoff),
            value = alphaCutoff.coerceIn(0f, 1f),
            onValueChange = { alphaCutoff = it },
            valueRange = 0f..1f,
            enabled = controlsEnabled,
            valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
            onValueChangeFinished = { commitPbrEdit(MaterialEdit.AlphaCutoff(alphaCutoff)) },
            modifier = Modifier.testTag("build_pbr_alpha_cutoff"),
        )
        ThemedSwitchRow(
            title = stringResource(BuildStudioR.string.world_build_studio_pbr_double_sided),
            checked = editorState.material.doubleSided,
            enabled = controlsEnabled,
            onCheckedChange = { commitPbrEdit(MaterialEdit.DoubleSided(it)) },
            modifier = Modifier.testTag("build_pbr_double_sided"),
        )

        // PBR Textures
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_pbr_textures))
        if (editorState.editable) {
            val pbrFaceAxes = remember(liveObject.params, inspectionFaceIdx, liveObject.sculpt, liveObject.isFoliage) {
                BuildStudioTextureLogic.resolveFaceScaleAxes(
                    params = liveObject.params,
                    faceIndex = inspectionFaceIdx,
                    sculpt = liveObject.sculpt,
                    isFoliage = liveObject.isFoliage,
                )
            }
            val pbrFaceDimensions = remember(liveObject.scale, pbrFaceAxes) {
                pbrFaceAxes.dimensions(liveObject.scale)
            }
            val currentPbrScaleU = editorState.material.transforms[TextureSlot.BASE_COLOR]?.scaleU
                ?: editorState.material.transforms.values.firstOrNull()?.scaleU
                ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
            var pbrRpmInput by remember(liveObject.localId, inspectionFaceIdx, liveObject.scale, editorState.material.transforms) {
                mutableStateOf(
                    LocaleFormatters.formatDecimal(
                        BuildStudioTextureLogic.estimateRepeatsPerMeter(
                            repeatU = currentPbrScaleU,
                            scale = liveObject.scale,
                            axes = pbrFaceAxes,
                        ),
                        decimals = 2,
                    ),
                )
            }
            var pbrRpmError by remember(liveObject.localId, inspectionFaceIdx, editorState.material.transforms) {
                mutableStateOf<String?>(null)
            }
            val invalidPbrRpmMsg = viewerStringResource(
                "world_build_studio_repeats_per_meter_invalid_error",
                "Enter a value between 0.01 and 100",
            )
            val pbrDimensionsText = pbrFaceDimensions.let { (dimU, dimV) ->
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
                tagPrefix = "build_pbr",
                value = pbrRpmInput,
                onValueChange = {
                    pbrRpmInput = it
                    pbrRpmError = null
                },
                errorMessage = pbrRpmError,
                enabled = controlsEnabled,
                helperText = pbrDimensionsText,
                worldInput = materialEnv.worldInput, embeddedInAccordion = true,
                onApply = {
                    val parsedRpm = BuildStudioTextureLogic.parseRepeatsPerMeter(pbrRpmInput)
                    if (parsedRpm == null) {
                        pbrRpmError = invalidPbrRpmMsg
                        return@BuildStudioRepeatsPerMeterRow
                    }
                    pbrRpmError = null
                    val (repeatU, repeatV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                        scale = liveObject.scale,
                        axes = pbrFaceAxes,
                        repeatsPerMeter = parsedRpm,
                    )
                    commitPbrEdit(MaterialEdit.TextureScale(scaleU = repeatU, scaleV = repeatV))
                },
            )
        }
        BuildStudioPbrTextureSlotsSection(
            texBaseColorStr = texBaseColorStr,
            onTexBaseColorChange = { texBaseColorStr = it },
            texMetallicRoughnessStr = texMetallicRoughnessStr,
            onTexMetallicRoughnessChange = { texMetallicRoughnessStr = it },
            texNormalStr = texNormalStr,
            onTexNormalChange = { texNormalStr = it },
            texEmissiveStr = texEmissiveStr,
            onTexEmissiveChange = { texEmissiveStr = it },
            controlsEnabled = controlsEnabled,
            materialEnv = materialEnv,
            assetDisplayNames = assetDisplayNames,
            pickTextureTitle = pickTextureTitle,
            onOpenAssetPicker = onOpenAssetPicker,
            onOpenSlottedAssetPicker = onOpenSlottedAssetPicker,
            onCommitPbrEdit = { commitPbrEdit(it) },
            onStatus = onStatus,
        )
    }
}

@Composable
private fun BuildStudioPbrTextureSlotsSection(
    texBaseColorStr: String,
    onTexBaseColorChange: (String) -> Unit,
    texMetallicRoughnessStr: String,
    onTexMetallicRoughnessChange: (String) -> Unit,
    texNormalStr: String,
    onTexNormalChange: (String) -> Unit,
    texEmissiveStr: String,
    onTexEmissiveChange: (String) -> Unit,
    controlsEnabled: Boolean,
    materialEnv: BuildMaterialEnvironment,
    assetDisplayNames: Map<UUID, String>,
    pickTextureTitle: String,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)?,
    onCommitPbrEdit: (MaterialEdit) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val pbrContext = LocalContext.current
    PbrTextureSlotRow(
        slotName = stringResource(BuildStudioR.string.world_build_studio_pbr_tex_base_color_short),
        label = stringResource(BuildStudioR.string.world_build_studio_pbr_tex_base_color),
        value = texBaseColorStr,
        onValueChange = { onTexBaseColorChange(it.trim()) },
        enabled = controlsEnabled,
        worldInput = materialEnv.worldInput,
        assetDisplayNames = assetDisplayNames,
        onBrowse = { onPicked ->
            val onSelected: (UUID, String) -> Unit = { assetId, itemName ->
                onTexBaseColorChange(assetId.toString())
                onPicked(itemName)
                onCommitPbrEdit(MaterialEdit.BaseColorTexture(assetId))
            }
            onOpenSlottedAssetPicker?.invoke(
                InventoryActionLogic.ASSET_TEXTURE,
                pickTextureTitle,
                OfflineAssetPickerSlot.PBR_BASE_COLOR,
                onSelected,
            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onSelected)
        },
        onApply = {
            BuildStudioTextureLogic
                .parseOptionalUuid(texBaseColorStr)
                .onSuccess { onCommitPbrEdit(MaterialEdit.BaseColorTexture(it)) }
                .onFailure { onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_invalid_base_color_uuid), true) }
        },
        onClear = {
            onTexBaseColorChange("")
            onCommitPbrEdit(MaterialEdit.BaseColorTexture(null))
        },
        testTagPrefix = "build_pbr_tex_base",
    )
    PbrTextureSlotRow(
        slotName = stringResource(BuildStudioR.string.world_build_studio_pbr_tex_metallic_roughness_short),
        label = stringResource(BuildStudioR.string.world_build_studio_pbr_tex_metallic_roughness),
        value = texMetallicRoughnessStr,
        onValueChange = { onTexMetallicRoughnessChange(it.trim()) },
        enabled = controlsEnabled,
        worldInput = materialEnv.worldInput,
        assetDisplayNames = assetDisplayNames,
        onBrowse = { onPicked ->
            val onSelected: (UUID, String) -> Unit = { assetId, itemName ->
                onTexMetallicRoughnessChange(assetId.toString())
                onPicked(itemName)
                onCommitPbrEdit(MaterialEdit.MetallicRoughnessTexture(assetId))
            }
            onOpenSlottedAssetPicker?.invoke(
                InventoryActionLogic.ASSET_TEXTURE,
                pickTextureTitle,
                OfflineAssetPickerSlot.PBR_METALLIC_ROUGHNESS,
                onSelected,
            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onSelected)
        },
        onApply = {
            BuildStudioTextureLogic
                .parseOptionalUuid(texMetallicRoughnessStr)
                .onSuccess { onCommitPbrEdit(MaterialEdit.MetallicRoughnessTexture(it)) }
                .onFailure { onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_invalid_mr_uuid), true) }
        },
        onClear = {
            onTexMetallicRoughnessChange("")
            onCommitPbrEdit(MaterialEdit.MetallicRoughnessTexture(null))
        },
        testTagPrefix = "build_pbr_tex_mr",
    )
    PbrTextureSlotRow(
        slotName = viewerStringResource("world_build_studio_pbr_tex_normal_short", "Normal"),
        label = stringResource(BuildStudioR.string.world_build_studio_pbr_tex_normal),
        value = texNormalStr,
        onValueChange = { onTexNormalChange(it.trim()) },
        enabled = controlsEnabled,
        worldInput = materialEnv.worldInput,
        assetDisplayNames = assetDisplayNames,
        onBrowse = { onPicked ->
            val onSelected: (UUID, String) -> Unit = { assetId, itemName ->
                onTexNormalChange(assetId.toString())
                onPicked(itemName)
                onCommitPbrEdit(MaterialEdit.NormalTexture(assetId))
            }
            onOpenSlottedAssetPicker?.invoke(
                InventoryActionLogic.ASSET_TEXTURE,
                pickTextureTitle,
                OfflineAssetPickerSlot.PBR_NORMAL,
                onSelected,
            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onSelected)
        },
        onApply = {
            BuildStudioTextureLogic
                .parseOptionalUuid(texNormalStr)
                .onSuccess { onCommitPbrEdit(MaterialEdit.NormalTexture(it)) }
                .onFailure { onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_invalid_normal_uuid), true) }
        },
        onClear = {
            onTexNormalChange("")
            onCommitPbrEdit(MaterialEdit.NormalTexture(null))
        },
        testTagPrefix = "build_pbr_tex_normal",
    )
    PbrTextureSlotRow(
        slotName = stringResource(BuildStudioR.string.world_build_studio_pbr_tex_emissive_short),
        label = stringResource(BuildStudioR.string.world_build_studio_pbr_tex_emissive),
        value = texEmissiveStr,
        onValueChange = { onTexEmissiveChange(it.trim()) },
        enabled = controlsEnabled,
        worldInput = materialEnv.worldInput,
        assetDisplayNames = assetDisplayNames,
        onBrowse = { onPicked ->
            val onSelected: (UUID, String) -> Unit = { assetId, itemName ->
                onTexEmissiveChange(assetId.toString())
                onPicked(itemName)
                onCommitPbrEdit(MaterialEdit.EmissiveTexture(assetId))
            }
            onOpenSlottedAssetPicker?.invoke(
                InventoryActionLogic.ASSET_TEXTURE,
                pickTextureTitle,
                OfflineAssetPickerSlot.PBR_EMISSIVE,
                onSelected,
            ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onSelected)
        },
        onApply = {
            BuildStudioTextureLogic
                .parseOptionalUuid(texEmissiveStr)
                .onSuccess { onCommitPbrEdit(MaterialEdit.EmissiveTexture(it)) }
                .onFailure { onStatus(pbrContext.getString(BuildStudioR.string.world_build_studio_status_invalid_emissive_uuid), true) }
        },
        onClear = {
            onTexEmissiveChange("")
            onCommitPbrEdit(MaterialEdit.EmissiveTexture(null))
        },
        testTagPrefix = "build_pbr_tex_emissive",
    )
}

@Composable
internal fun PbrTextureSlotRow(
    slotName: String,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    worldInput: WorldInputController?,
    assetDisplayNames: Map<UUID, String>,
    onBrowse: (onPickedName: (String) -> Unit) -> Unit,
    onApply: () -> Unit,
    onClear: () -> Unit,
    testTagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    var showManualUuid by remember(testTagPrefix) { mutableStateOf(false) }
    var pickedName by remember(testTagPrefix, value) { mutableStateOf<String?>(null) }
    var uuidError by remember(testTagPrefix, value) { mutableStateOf<String?>(null) }
    val invalidUuidMsg = stringResource(BuildStudioR.string.world_build_studio_invalid_uuid_error)

    val displayName =
        remember(assetDisplayNames, value, pickedName) {
            pickedName
                ?: BuildStudioTextureLogic.resolveAssetDisplayName(
                    assetDisplayNames,
                    BuildStudioTextureLogic.parseRequiredUuid(value),
                )
        }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag(testTagPrefix),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = LocalLinkpointLook.current.densityTokens.cardPadding,
                ),
                vertical = LocalLinkpointLook.current.densityTokens.cardPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val stateTokens = rememberThemedControlStateTokens()
            AdaptiveCompactEntityHeader(
                title = {
                    Text(
                        text = slotName,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (enabled) contentCs.onSurfaceVariant else stateTokens.listRowDisabledTitleColor,
                    )
                },
                trailing = {
                    ThemedButton(
                        enabled = enabled,
                        onClick = { showManualUuid = !showManualUuid },
                        variant = ThemedButtonVariant.TEXT,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${testTagPrefix}_manual_toggle"),
                    ) {
                        Text(
                            stringResource(
                                if (showManualUuid) {
                                    BuildStudioR.string.world_build_studio_hide_uuid
                                } else {
                                    BuildStudioR.string.world_build_studio_manual_uuid
                                },
                            ),
                        )
                    }
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Texture,
                    contentDescription = null,
                    tint = if (enabled) contentCs.primary else contentCs.onSurfaceVariant,
                )
                Text(
                    text =
                    displayName
                        ?: if (value.isBlank()) {
                            stringResource(BuildStudioR.string.world_build_studio_no_asset_selected)
                        } else {
                            stringResource(BuildStudioR.string.world_build_studio_custom_uuid)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) contentCs.onSurface else contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag("${testTagPrefix}_name"),
                )
                ThemedButton(
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = {
                        onBrowse { name ->
                            pickedName = name
                            uuidError = null
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("${testTagPrefix}_browse"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_browse))
                }
                ThemedIconButton(
                    enabled = enabled,
                    onClick = {
                        pickedName = null
                        uuidError = null
                        onClear()
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${testTagPrefix}_clear"),
                ) {
                    val stateTokens = rememberThemedControlStateTokens()
                    Icon(
                        imageVector = LinkpointIcons.Action.DeleteOutline,
                        contentDescription = stringResource(BuildStudioR.string.world_build_studio_pbr_clear),
                        tint = if (enabled) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
            }

            if (showManualUuid || uuidError != null) {
                ThemedTextField(
                    value = value,
                    onValueChange = {
                        pickedName = null
                        uuidError = null
                        onValueChange(it)
                    },
                    label = { Text(label) },
                    enabled = enabled,
                    isError = uuidError != null,
                    errorMessage = uuidError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                    ),
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                        .testTag("${testTagPrefix}_input"),
                )
                ThemedButton(
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = {
                        if (BuildStudioTextureLogic.parseOptionalUuid(value).isFailure) {
                            uuidError = invalidUuidMsg
                        } else {
                            uuidError = null
                        }
                        onApply()
                    },
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_apply"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_pbr_apply))
                }
            }
        }
    }
}

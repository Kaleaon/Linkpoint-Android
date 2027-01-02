package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun BuildStudioLegacyBumpChannelSection(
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
internal fun BuildStudioLegacySpecularChannelSection(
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
internal fun BuildStudioLegacyApplyButton(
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

internal fun applyLegacyTextureEntryUpdate(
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

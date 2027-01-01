package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.Saver
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.MaterialEdit
import app.linkpoint.core.scene.ParticlePreset
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.applyEdit
import app.linkpoint.core.scene.resolveEditorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

enum class OfflineAssetPickerSlot {
    LEGACY_DIFFUSE,
    LEGACY_NORMAL,
    LEGACY_SPECULAR,
    PBR_BASE_COLOR,
    PBR_METALLIC_ROUGHNESS,
    PBR_NORMAL,
    PBR_EMISSIVE,
    SCULPT_MAP,
    LIGHT_PROJECTOR,
    PARTICLE_TEXTURE,
}

data class OfflineAssetPickerRequest(
    val assetType: Int,
    val title: String,
    val primLocalId: Long,
    val faceIndex: Int,
    val slot: OfflineAssetPickerSlot,
)

val OfflineAssetPickerRequestSaver: Saver<OfflineAssetPickerRequest?, Any> = Saver(
    save = { req ->
        if (req == null) {
            emptyList<Any>()
        } else {
            listOf(
                req.assetType,
                req.title,
                req.primLocalId,
                req.faceIndex,
                req.slot.name,
            )
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        if (list.size < 5) return@Saver null
        val assetType = (list[0] as? Number)?.toInt() ?: return@Saver null
        val title = list[1] as? String ?: return@Saver null
        val primLocalId = (list[2] as? Number)?.toLong() ?: return@Saver null
        val faceIndex = (list[3] as? Number)?.toInt() ?: return@Saver null
        val slotName = list[4] as? String ?: return@Saver null
        val slot = runCatching { OfflineAssetPickerSlot.valueOf(slotName) }.getOrNull() ?: return@Saver null
        OfflineAssetPickerRequest(
            assetType = assetType,
            title = title,
            primLocalId = primLocalId,
            faceIndex = faceIndex,
            slot = slot,
        )
    },
)

fun isOfflineAssetPickerSupported(assetType: Int): Boolean = assetType == InventoryActionLogic.ASSET_TEXTURE

fun applyOfflineAssetPickerSelection(
    state: OfflineBuildStudioState,
    backend: OfflineSceneBuildBackend,
    request: OfflineAssetPickerRequest,
    assetId: UUID,
    scope: CoroutineScope,
    peekBaseMaterial: (UUID) -> GltfMaterial?,
    onSceneVersionChanged: () -> Unit,
    onError: (String) -> Unit,
): Boolean {
    val prim = state.scene.get(request.primLocalId) ?: return false
    val faceCount = prim.resolvedFaceCount(null)
    val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(request.faceIndex, faceCount)
    val primaryFace = targetFaces.firstOrNull() ?: 0
    return when (request.slot) {
        OfflineAssetPickerSlot.LEGACY_DIFFUSE -> {
            val updated = state.updateFaceAppearance(request.primLocalId, request.faceIndex) {
                it.copy(textureId = assetId)
            } != null
            if (updated) onSceneVersionChanged()
            updated
        }

        OfflineAssetPickerSlot.LEGACY_NORMAL,
        OfflineAssetPickerSlot.LEGACY_SPECULAR,
        -> {
            val currentMat = state.scene.localLegacyMaterialsFor(request.primLocalId)?.get(primaryFace)
                ?: LegacyMaterial()
            val nextMat = if (request.slot == OfflineAssetPickerSlot.LEGACY_NORMAL) {
                currentMat.copy(normMap = assetId)
            } else {
                currentMat.copy(specMap = assetId)
            }
            scope.launch {
                val applied = backend.commitLegacyMaterialEdit(
                    localId = request.primLocalId,
                    faceIndices = targetFaces,
                    material = nextMat,
                    onError = onError,
                )
                if (applied) onSceneVersionChanged()
            }
            true
        }

        OfflineAssetPickerSlot.PBR_BASE_COLOR,
        OfflineAssetPickerSlot.PBR_METALLIC_ROUGHNESS,
        OfflineAssetPickerSlot.PBR_NORMAL,
        OfflineAssetPickerSlot.PBR_EMISSIVE,
        -> {
            val objectId = prim.fullId ?: return false
            val baseMatId = prim.materialIds.getOrNull(primaryFace)
            val baseMat = baseMatId?.let(peekBaseMaterial)
            val faceOverride = state.scene.overridesFor(request.primLocalId)?.get(primaryFace)
            val editorState = resolveEditorState(baseMat, faceOverride, baseMatId)
            val edit = when (request.slot) {
                OfflineAssetPickerSlot.PBR_BASE_COLOR -> MaterialEdit.BaseColorTexture(assetId)
                OfflineAssetPickerSlot.PBR_METALLIC_ROUGHNESS -> MaterialEdit.MetallicRoughnessTexture(assetId)
                OfflineAssetPickerSlot.PBR_NORMAL -> MaterialEdit.NormalTexture(assetId)
                OfflineAssetPickerSlot.PBR_EMISSIVE -> MaterialEdit.EmissiveTexture(assetId)
            }
            val nextMaterial = applyEdit(editorState, edit).material
            scope.launch {
                val applied = backend.commitFacesMaterialEdit(
                    localId = request.primLocalId,
                    objectId = objectId,
                    faceIndices = targetFaces,
                    material = nextMaterial,
                    onError = onError,
                )
                if (applied) onSceneVersionChanged()
            }
            true
        }

        OfflineAssetPickerSlot.SCULPT_MAP -> {
            val nextSculpt = (prim.sculpt ?: SculptInfo(assetId = assetId, type = 1))
                .copy(assetId = assetId)
            val applied = backend.updateObjectSculpt(request.primLocalId, nextSculpt, onError)
            if (applied) onSceneVersionChanged()
            applied
        }

        OfflineAssetPickerSlot.LIGHT_PROJECTOR -> {
            val nextLight = (
                prim.lightImage ?: LightImageParams(
                    texture = assetId,
                    fov = (Math.PI / 2.0).toFloat(),
                    focus = 0f,
                    ambiance = 0f,
                )
                ).copy(texture = assetId)
            val applied = backend.updateObjectLightImage(request.primLocalId, nextLight, onError)
            if (applied) onSceneVersionChanged()
            applied
        }

        OfflineAssetPickerSlot.PARTICLE_TEXTURE -> {
            val nextParticles = (prim.particles ?: ParticlePreset.FIRE.toParticleParams())
                .copy(textureId = assetId)
            val applied = backend.updateObjectParticles(request.primLocalId, nextParticles, onError)
            if (applied) onSceneVersionChanged()
            applied
        }
    }
}

@Composable
fun OfflineAssetPickerSheetHost(
    request: OfflineAssetPickerRequest?,
    textureStore: LocalTextureStore,
    unsupportedAssetTypeMessage: String,
    dependencies: LocalTexturePickerDependencies,
    primExists: (Long) -> Boolean = { true },
    onApplyPickedAsset: (OfflineAssetPickerRequest, LocalTextureEntry) -> Boolean,
    onSceneVersionChanged: () -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    request?.let { pickerReq ->
        when {
            !isOfflineAssetPickerSupported(pickerReq.assetType) -> {
                LaunchedEffect(pickerReq) {
                    onDismiss()
                    onError(unsupportedAssetTypeMessage)
                }
            }

            !primExists(pickerReq.primLocalId) -> {
                LaunchedEffect(pickerReq) {
                    onDismiss()
                }
            }

            else -> {
                LocalTexturePickerSheet(
                    textureStore = textureStore,
                    onApplyLocalTexture = { entry ->
                        val applied = onApplyPickedAsset(pickerReq, entry)
                        if (applied) {
                            onSceneVersionChanged()
                        }
                        applied
                    },
                    onPromoteToUpload = null,
                    onDismiss = onDismiss,
                    dependencies = dependencies,
                )
            }
        }
    }
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.ViewerHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.WeakHashMap

/**
 * Selective channel mask controlling which material layers from a [MaterialSwatch] are written
 * when a builder taps a swatch tile in Build Studio.
 */
data class MaterialSwatchApplyChannels(
    val diffuse: Boolean = true,
    val blinnPhong: Boolean = true,
    val pbrMaterial: Boolean = true,
    val uvScale: Boolean = true,
) {
    val hasAnyEnabled: Boolean
        get() = diffuse || blinnPhong || pbrMaterial || uvScale
}

/**
 * Unified Build Studio material swatch capturing legacy diffuse/UV appearance (never Shared Media),
 * optional Blinn-Phong [LegacyMaterial] maps/specular properties, and optional glTF PBR base
 * material UUID + face override [GltfMaterial].
 */
data class MaterialSwatch(
    val id: UUID = UUID.randomUUID(),
    val label: String,
    val pinned: Boolean = false,
    val faceAppearance: CopiedFaceParameters,
    val legacyMaterial: LegacyMaterial? = null,
    val pbrBaseMaterialId: UUID? = null,
    val pbrOverride: GltfMaterial? = null,
    val sourceObjectName: String? = null,
    val sourceFaceIndex: Int? = null,
) {
    val hasPbr: Boolean
        get() = (
            pbrBaseMaterialId != null &&
                pbrBaseMaterialId != Llsd.NIL_UUID &&
                pbrBaseMaterialId != BLANK_MATERIAL_ASSET_ID
            ) || pbrOverride != null

    val hasLegacyMaterial: Boolean
        get() = legacyMaterial != null && !BuildStudioTextureLogic.isDefaultLegacyMaterial(legacyMaterial)

    /** Primary preview RGBA color used to render the swatch preview sphere. */
    fun previewRgba(): FloatArray {
        val pbrColor = pbrOverride?.baseColor
        if (hasPbr && pbrColor != null && pbrColor.size >= 3) {
            return floatArrayOf(
                pbrColor[0].coerceIn(0f, 1f),
                pbrColor[1].coerceIn(0f, 1f),
                pbrColor[2].coerceIn(0f, 1f),
                pbrColor.getOrElse(3) { 1f }.coerceIn(0f, 1f),
            )
        }
        val legacyColor = faceAppearance.color
        return floatArrayOf(
            legacyColor.getOrElse(0) { 1f }.coerceIn(0f, 1f),
            legacyColor.getOrElse(1) { 1f }.coerceIn(0f, 1f),
            legacyColor.getOrElse(2) { 1f }.coerceIn(0f, 1f),
            legacyColor.getOrElse(3) { 1f }.coerceIn(0f, 1f),
        )
    }

    /** Normalized metallic hint `[0, 1]` for preview sphere shading. */
    fun previewMetallic(): Float = if (hasPbr) {
        (pbrOverride?.metallicFactor ?: 0.25f).coerceIn(0f, 1f)
    } else {
        when (faceAppearance.shininess) {
            3 -> 0.7f
            2 -> 0.4f
            1 -> 0.2f
            else -> 0.05f
        }
    }

    /** Normalized roughness hint `[0, 1]` for preview sphere shading. */
    fun previewRoughness(): Float = if (hasPbr) {
        (pbrOverride?.roughnessFactor ?: 0.5f).coerceIn(0f, 1f)
    } else {
        when (faceAppearance.shininess) {
            3 -> 0.2f
            2 -> 0.45f
            1 -> 0.65f
            else -> 0.8f
        }
    }
}

/** Snapshot of a removed [MaterialSwatch] and its previous index for single-step undo restore. */
data class RemovedMaterialSwatchSnapshot(
    val swatch: MaterialSwatch,
    val index: Int,
)

sealed interface SwatchAddResult {
    data class Added(
        val swatches: List<MaterialSwatch>,
        val added: MaterialSwatch,
    ) : SwatchAddResult

    data class TrayFullAllPinned(
        val swatches: List<MaterialSwatch>,
    ) : SwatchAddResult
}

sealed interface SwatchCapabilityCheck {
    data object Allowed : SwatchCapabilityCheck

    data class MissingCapabilities(val missing: List<String>) : SwatchCapabilityCheck
}

enum class SwatchApplyBlockReason {
    NO_CHANNELS_SELECTED,
    OBJECT_UUID_UNAVAILABLE,
}

sealed interface SwatchApplyOutcome {
    data class Applied(
        val nextTextureSnapshot: BuildTextureSnapshot,
        val nextLegacyMaterialSnapshot: BuildLegacyMaterialSnapshot,
        val nextPbrMaterialSnapshot: BuildPbrMaterialSnapshot,
        val appliedPbr: Boolean,
        val appliedLegacyMaterial: Boolean,
        val appliedTexture: Boolean,
        val partialFailure: Boolean = false,
        val errorMessage: String? = null,
    ) : SwatchApplyOutcome

    data class Blocked(
        val missingCapabilities: List<String> = emptyList(),
        val reason: SwatchApplyBlockReason? = null,
        val errorMessage: String? = null,
    ) : SwatchApplyOutcome
}

/**
 * Session-scoped store for Build Studio material swatches (up to [MAX_SWATCHES] entries).
 * Owned by one live account/session or one offline screen.
 */
class BuildStudioMaterialSwatchSession {
    companion object {
        const val MAX_SWATCHES = 12
    }

    private val _swatches = MutableStateFlow<List<MaterialSwatch>>(emptyList())
    val swatches: StateFlow<List<MaterialSwatch>> = _swatches.asStateFlow()

    fun add(swatch: MaterialSwatch): SwatchAddResult {
        var outcome: SwatchAddResult = SwatchAddResult.TrayFullAllPinned(_swatches.value)
        _swatches.update { current ->
            val res = BuildStudioMaterialSwatchLogic.addSwatch(
                existing = current,
                added = swatch,
                maxCount = MAX_SWATCHES,
            )
            outcome = res
            when (res) {
                is SwatchAddResult.Added -> res.swatches
                is SwatchAddResult.TrayFullAllPinned -> res.swatches
            }
        }
        return outcome
    }

    fun togglePin(swatchId: UUID) {
        _swatches.update { current ->
            BuildStudioMaterialSwatchLogic.togglePin(current, swatchId)
        }
    }

    fun remove(swatchId: UUID) {
        _swatches.update { current ->
            BuildStudioMaterialSwatchLogic.removeSwatch(current, swatchId)
        }
    }

    fun removeWithSnapshot(swatchId: UUID): RemovedMaterialSwatchSnapshot? {
        var removed: RemovedMaterialSwatchSnapshot? = null
        _swatches.update { current ->
            val idx = current.indexOfFirst { it.id == swatchId }
            if (idx < 0) {
                removed = null
                current
            } else {
                removed = RemovedMaterialSwatchSnapshot(swatch = current[idx], index = idx)
                BuildStudioMaterialSwatchLogic.removeSwatch(current, swatchId)
            }
        }
        return removed
    }

    fun restore(snapshot: RemovedMaterialSwatchSnapshot): Boolean {
        var restored = false
        _swatches.update { current ->
            val next = BuildStudioMaterialSwatchLogic.restoreSwatch(
                existing = current,
                snapshot = snapshot,
                maxCount = MAX_SWATCHES,
            )
            restored = next.any { it.id == snapshot.swatch.id }
            next
        }
        return restored
    }

    fun clearUnpinned() {
        _swatches.update { current ->
            BuildStudioMaterialSwatchLogic.clearUnpinned(current)
        }
    }

    fun clearAll() {
        _swatches.value = emptyList()
    }
}

/**
 * Pure, JVM-testable logic for Build Studio's Material Swatch Tray:
 * sampling 3D faces, bounded LRU eviction with pin protection, selective channel merging
 * (preserving Shared Media flags), capability gating, JSON serialization, and unified backend commit.
 */
class BuildStudioSwatchSessionRegistry {
    private var scope: ChatSessionScope? = null
    private var tray = BuildStudioMaterialSwatchSession()

    @Synchronized
    fun bind(nextScope: ChatSessionScope?): BuildStudioMaterialSwatchSession {
        if (nextScope == null || scope != nextScope) {
            tray.clearAll()
            tray = BuildStudioMaterialSwatchSession()
            scope = nextScope
        }
        return tray
    }
}

private val liveBuildStudioSwatchRegistries = WeakHashMap<ViewerHost, BuildStudioSwatchSessionRegistry>()

fun ViewerHost.liveBuildStudioSwatches(): BuildStudioMaterialSwatchSession {
    val registry = synchronized(liveBuildStudioSwatchRegistries) {
        liveBuildStudioSwatchRegistries.getOrPut(this) { BuildStudioSwatchSessionRegistry() }
    }
    return registry.bind(
        activeDirectReplySessionScope().takeIf {
            session.state.value == ConnectionState.CONNECTED && session.selfId != null
        },
    )
}

object BuildStudioMaterialSwatchLogic {
    const val MAX_SWATCHES = BuildStudioMaterialSwatchSession.MAX_SWATCHES

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /**
     * Samples the complete material state of [obj] at [faceIndex] from `SimObject.textures`,
     * `SimObject.materialIds`, `SceneStore.localLegacyMaterialsFor`, and `SceneStore.overridesFor`.
     */
    fun resolveCurrentSwatchPick(scene: SceneStore, picked: SimObject): SimObject? {
        val id = picked.fullId ?: return null
        return scene.get(picked.localId)?.takeIf { it.fullId == id }
    }

    fun sampleFaceToSwatch(
        obj: SimObject,
        faceIndex: Int,
        scene: SceneStore,
        label: String,
        sourceObjectName: String? = null,
        baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
        legacyMaterialLookup: (UUID) -> LegacyMaterial? = { null },
    ): MaterialSwatch {
        val safeFace = faceIndex.coerceAtLeast(0)
        val te = obj.textures ?: TextureEntry(
            FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        )
        val face = te.face(safeFace)
        val copiedFace = BuildStudioTextureLogic.copyFaceParameters(face)

        val localLegacy = scene.localLegacyMaterialsFor(obj.localId)?.get(safeFace)
        val fetchedLegacy = if (localLegacy == null && face.materialId != FaceAppearance.NULL_ID) {
            legacyMaterialLookup(face.materialId)
        } else {
            null
        }
        val resolvedLegacy = (localLegacy ?: fetchedLegacy)
            ?.takeUnless { BuildStudioTextureLogic.isDefaultLegacyMaterial(it) }

        val rawPbrBaseId = BuildStudioTextureLogic.resolveFaceMaterialId(obj.materialIds, safeFace)
        val pbrBaseId = rawPbrBaseId?.takeUnless { it == Llsd.NIL_UUID || it == BLANK_MATERIAL_ASSET_ID }
        val faceOverride = scene.overridesFor(obj.localId)?.get(safeFace)
        val resolvedPbrOverride = faceOverride?.let { override ->
            val baseMat = pbrBaseId?.let(baseMaterialLookup)
            ResolvedPbr.resolve(baseMat, override).toGltfMaterial()
        }

        return MaterialSwatch(
            label = label.trim(),
            pinned = false,
            faceAppearance = copiedFace,
            legacyMaterial = resolvedLegacy,
            pbrBaseMaterialId = pbrBaseId,
            pbrOverride = resolvedPbrOverride,
            sourceObjectName = sourceObjectName,
            sourceFaceIndex = safeFace,
        )
    }

    /**
     * Adds [added] to the front of [existing], capping the tray at [maxCount].
     * Pinned entries are never evicted; when [existing] is at capacity, the oldest unpinned entry
     * (closest to the end) is evicted. If all [maxCount] entries are pinned, returns
     * [SwatchAddResult.TrayFullAllPinned].
     */
    fun addSwatch(
        existing: List<MaterialSwatch>,
        added: MaterialSwatch,
        maxCount: Int = MAX_SWATCHES,
    ): SwatchAddResult {
        require(maxCount >= 1) { "maxCount must be >= 1, was $maxCount" }
        val withoutSameId = existing.filterNot { it.id == added.id }
        if (withoutSameId.size < maxCount) {
            return SwatchAddResult.Added(
                swatches = listOf(added) + withoutSameId,
                added = added,
            )
        }
        val evictIndex = withoutSameId.indexOfLast { !it.pinned }
        if (evictIndex < 0) {
            return SwatchAddResult.TrayFullAllPinned(existing)
        }
        val mutable = withoutSameId.toMutableList()
        val _ = mutable.removeAt(evictIndex)
        mutable.add(0, added)
        return SwatchAddResult.Added(
            swatches = mutable,
            added = added,
        )
    }

    fun togglePin(
        existing: List<MaterialSwatch>,
        swatchId: UUID,
    ): List<MaterialSwatch> = existing.map { swatch ->
        if (swatch.id == swatchId) swatch.copy(pinned = !swatch.pinned) else swatch
    }

    fun removeSwatch(
        existing: List<MaterialSwatch>,
        swatchId: UUID,
    ): List<MaterialSwatch> = existing.filterNot { it.id == swatchId }

    fun restoreSwatch(
        existing: List<MaterialSwatch>,
        snapshot: RemovedMaterialSwatchSnapshot,
        maxCount: Int = MAX_SWATCHES,
    ): List<MaterialSwatch> {
        require(maxCount >= 1) { "maxCount must be >= 1, was $maxCount" }
        val withoutSameId = existing.filterNot { it.id == snapshot.swatch.id }.toMutableList()
        val targetIndex = snapshot.index.coerceIn(0, withoutSameId.size)
        if (withoutSameId.size < maxCount) {
            withoutSameId.add(targetIndex, snapshot.swatch)
            return withoutSameId
        }
        val evictIndex = withoutSameId.indexOfLast { !it.pinned }
        if (evictIndex < 0) {
            return existing
        }
        val _ = withoutSameId.removeAt(evictIndex)
        val adjustedIndex = targetIndex.coerceIn(0, withoutSameId.size)
        withoutSameId.add(adjustedIndex, snapshot.swatch)
        return withoutSameId
    }

    fun clearUnpinned(existing: List<MaterialSwatch>): List<MaterialSwatch> = existing.filter { it.pinned }

    /**
     * Merges enabled legacy diffuse and/or UV/Scale channels from [swatch] onto [target],
     * strictly preserving [FaceAppearance.hasMedia], [FaceAppearance.mediaReservedFlags], and
     * [FaceAppearance.materialId].
     */
    fun mergeFaceAppearance(
        target: FaceAppearance,
        swatch: MaterialSwatch,
        channels: MaterialSwatchApplyChannels,
    ): FaceAppearance {
        val src = swatch.faceAppearance
        return target.copy(
            textureId = if (channels.diffuse) src.textureId else target.textureId,
            color = if (channels.diffuse) src.color.copyOf() else target.color.copyOf(),
            glow = if (channels.diffuse) src.glow else target.glow,
            fullbright = if (channels.diffuse) src.fullbright else target.fullbright,
            bumpiness = if (channels.diffuse) src.bumpiness else target.bumpiness,
            shininess = if (channels.diffuse) src.shininess else target.shininess,
            repeatU = if (channels.uvScale) src.repeatU else target.repeatU,
            repeatV = if (channels.uvScale) src.repeatV else target.repeatV,
            offsetU = if (channels.uvScale) src.offsetU else target.offsetU,
            offsetV = if (channels.uvScale) src.offsetV else target.offsetV,
            rotation = if (channels.uvScale) src.rotation else target.rotation,
            texGen = if (channels.uvScale) src.texGen else target.texGen,
            // Explicitly preserve Shared Media flags and Blinn-Phong materialId
            materialId = target.materialId,
            hasMedia = target.hasMedia,
            mediaReservedFlags = target.mediaReservedFlags,
        )
    }

    /**
     * Applies enabled legacy diffuse / UV channels from [swatch] to [currentTe] for either a single
     * face (`faceIdx >= 0`) or all faces (`faceIdx < 0`), preserving per-face Shared Media flags.
     */
    fun applySwatchToTextureEntry(
        currentTe: TextureEntry,
        swatch: MaterialSwatch,
        faceIdx: Int,
        faceCount: Int,
        channels: MaterialSwatchApplyChannels,
    ): TextureEntry {
        if (!channels.diffuse && !channels.uvScale) return currentTe
        if (faceIdx < 0) {
            val nextDefault = mergeFaceAppearance(currentTe.default, swatch, channels)
            val preservedExplicit = LinkedHashMap<Int, FaceAppearance>()
            val existingFaces = (currentTe.explicitFaces + (0 until faceCount)).distinct()
            for (face in existingFaces) {
                val existingFace = currentTe.face(face)
                if (existingFace.hasMedia ||
                    existingFace.mediaReservedFlags != 0 ||
                    existingFace.materialId != FaceAppearance.NULL_ID ||
                    face in currentTe.explicitFaces
                ) {
                    val merged = mergeFaceAppearance(existingFace, swatch, channels)
                    if (merged != nextDefault) {
                        preservedExplicit[face] = merged
                    }
                }
            }
            return TextureEntry(nextDefault, preservedExplicit)
        }
        val targetFace = currentTe.face(faceIdx)
        val mergedFace = mergeFaceAppearance(targetFace, swatch, channels)
        val explicitMap = currentTe.explicitFaces.associateWith { currentTe.face(it) }.toMutableMap()
        explicitMap[faceIdx] = mergedFace
        return TextureEntry(currentTe.default, explicitMap)
    }

    /**
     * Verifies required region capabilities (`ModifyMaterialParams`, `RenderMaterials`) before
     * sending live simulator writes. Offline sessions always return [SwatchCapabilityCheck.Allowed].
     */
    fun checkCapabilities(
        isLiveSession: Boolean,
        capabilities: Map<String, String>,
        swatch: MaterialSwatch,
        channels: MaterialSwatchApplyChannels,
    ): SwatchCapabilityCheck {
        if (!isLiveSession) return SwatchCapabilityCheck.Allowed
        val missing = ArrayList<String>(2)
        val needsPbr = channels.pbrMaterial && swatch.hasPbr
        if (needsPbr && !BuildStudioTextureLogic.hasModifyMaterialCapability(capabilities)) {
            val _ = missing.add(BuildStudioTextureLogic.MODIFY_MATERIAL_PARAMS_CAP)
        }
        val needsRenderMaterials = channels.blinnPhong && swatch.hasLegacyMaterial
        if (needsRenderMaterials && !BuildStudioTextureLogic.hasRenderMaterialsCapability(capabilities)) {
            val _ = missing.add(BuildStudioTextureLogic.RENDER_MATERIALS_CAP)
        }
        return if (missing.isEmpty()) {
            SwatchCapabilityCheck.Allowed
        } else {
            SwatchCapabilityCheck.MissingCapabilities(missing)
        }
    }

    /**
     * Applies enabled channels of [swatch] to [targetObject] at [faceIdx] (or all faces when
     * `faceIdx < 0`) through [backend], checking live region capabilities first and returning
     * updated snapshots for undo recording.
     */
    suspend fun applySwatchToTarget(
        backend: BuildMutationBackend,
        targetObject: SimObject,
        currentTextureSnapshot: BuildTextureSnapshot,
        currentLegacyMaterialSnapshot: BuildLegacyMaterialSnapshot,
        currentPbrMaterialSnapshot: BuildPbrMaterialSnapshot,
        faceIdx: Int,
        faceCount: Int,
        swatch: MaterialSwatch,
        channels: MaterialSwatchApplyChannels,
        capabilities: Map<String, String>,
    ): SwatchApplyOutcome {
        if (!channels.hasAnyEnabled) {
            return SwatchApplyOutcome.Blocked(reason = SwatchApplyBlockReason.NO_CHANNELS_SELECTED)
        }
        if (!backend.canMutate) {
            return SwatchApplyOutcome.Blocked(errorMessage = backend.disconnectedMessage)
        }
        when (val capCheck = checkCapabilities(backend.isLiveSession, capabilities, swatch, channels)) {
            is SwatchCapabilityCheck.MissingCapabilities -> {
                return SwatchApplyOutcome.Blocked(missingCapabilities = capCheck.missing)
            }

            SwatchCapabilityCheck.Allowed -> Unit
        }

        val pbrObjectId = targetObject.fullId
        if (channels.pbrMaterial && swatch.hasPbr && pbrObjectId == null) {
            return SwatchApplyOutcome.Blocked(errorMessage = "Object UUID unavailable")
        }
        val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(faceIdx, faceCount)
        val currentTe = currentTextureSnapshot.toTextureEntry()
        var nextTexSnap = currentTextureSnapshot
        var nextLegacySnap = currentLegacyMaterialSnapshot
        var nextPbrSnap = currentPbrMaterialSnapshot
        var appliedTexture = false
        var appliedLegacy = false
        var appliedPbr = false
        var lastError: String? = null

        fun failed(): SwatchApplyOutcome = if (appliedTexture || appliedLegacy || appliedPbr) {
            SwatchApplyOutcome.Applied(
                nextTextureSnapshot = nextTexSnap,
                nextLegacyMaterialSnapshot = nextLegacySnap,
                nextPbrMaterialSnapshot = nextPbrSnap,
                appliedPbr = appliedPbr,
                appliedLegacyMaterial = appliedLegacy,
                appliedTexture = appliedTexture,
                partialFailure = true,
                errorMessage = lastError,
            )
        } else {
            SwatchApplyOutcome.Blocked(errorMessage = lastError)
        }

        // 1. Legacy diffuse / UV channels (ObjectImage UDP / offline scene)
        if (channels.diffuse || channels.uvScale) {
            val updatedTe = applySwatchToTextureEntry(
                currentTe = currentTe,
                swatch = swatch,
                faceIdx = faceIdx,
                faceCount = faceCount,
                channels = channels,
            )
            if (updatedTe != currentTe) {
                val ok = backend.updateObjectTextureEntry(
                    localId = targetObject.localId,
                    textureEntry = updatedTe,
                    onError = { lastError = it },
                )
                if (!ok) {
                    return failed()
                }
                nextTexSnap = BuildTextureSnapshot.from(updatedTe)
                appliedTexture = true
            }
        }

        // 2. Blinn-Phong LegacyMaterial (RenderMaterials PUT / offline scene)
        if (channels.blinnPhong && swatch.hasLegacyMaterial) {
            val legacyMat = swatch.legacyMaterial
            val ok = backend.commitLegacyMaterialEdit(
                localId = targetObject.localId,
                faceIndices = targetFaces,
                material = legacyMat,
                onError = { lastError = it },
            )
            if (!ok) {
                return failed()
            }
            val nextFaces = currentLegacyMaterialSnapshot.faces.toMutableMap()
            for (f in targetFaces) {
                if (legacyMat == null) {
                    val _ = nextFaces.remove(f)
                } else {
                    nextFaces[f] = legacyMat
                }
            }
            nextLegacySnap = BuildLegacyMaterialSnapshot(faces = nextFaces)
            appliedLegacy = true
        }

        // 3. glTF PBR base material & overrides (ModifyMaterialParams POST / offline scene)
        if (channels.pbrMaterial && swatch.hasPbr) {
            val objectId = requireNotNull(pbrObjectId)
            val nextBaseIds = currentPbrMaterialSnapshot.baseMaterialIds.toMutableMap()
            val nextOverrides = currentPbrMaterialSnapshot.overrides.toMutableMap()

            val baseId = swatch.pbrBaseMaterialId
            if (baseId != null && baseId != Llsd.NIL_UUID) {
                val baseOk = backend.applyBaseMaterial(
                    localId = targetObject.localId,
                    objectId = objectId,
                    faceIndices = targetFaces,
                    materialId = baseId,
                    onError = { lastError = it },
                )
                if (!baseOk) {
                    return failed()
                }
                for (f in targetFaces) {
                    nextBaseIds[f] = baseId
                    if (backend.isLiveSession || swatch.pbrOverride == null) {
                        val _ = nextOverrides.remove(f)
                        if (!backend.isLiveSession) {
                            backend.scene.setLocalFaceOverride(targetObject.localId, f, null)
                        }
                    }
                }
                nextPbrSnap = BuildPbrMaterialSnapshot(
                    baseMaterialIds = nextBaseIds.toMap(),
                    overrides = nextOverrides.toMap(),
                )
                appliedPbr = true
            }

            val overrideMat = swatch.pbrOverride
            if (overrideMat != null) {
                val overrideOk = backend.commitFacesMaterialEdit(
                    localId = targetObject.localId,
                    objectId = objectId,
                    faceIndices = targetFaces,
                    material = overrideMat,
                    onError = { lastError = it },
                )
                if (!overrideOk) {
                    return failed()
                }
                for (f in targetFaces) {
                    nextOverrides[f] = overrideMat
                }
                appliedPbr = true
            }

            nextPbrSnap = BuildPbrMaterialSnapshot(
                baseMaterialIds = nextBaseIds,
                overrides = nextOverrides,
            )
        }

        return SwatchApplyOutcome.Applied(
            nextTextureSnapshot = nextTexSnap,
            nextLegacyMaterialSnapshot = nextLegacySnap,
            nextPbrMaterialSnapshot = nextPbrSnap,
            appliedPbr = appliedPbr,
            appliedLegacyMaterial = appliedLegacy,
            appliedTexture = appliedTexture,
        )
    }

    /** Serializes a list of [MaterialSwatch] entries to JSON. */
    fun encodeSwatchesJson(swatches: List<MaterialSwatch>): String = json.encodeToString(swatches.map(::swatchToDto))

    /** Deserializes a list of [MaterialSwatch] entries from JSON, skipping malformed entries. */
    fun decodeSwatchesJson(rawJson: String): List<MaterialSwatch> = runCatching {
        json.decodeFromString<List<MaterialSwatchDto>>(rawJson).mapNotNull(::dtoToSwatch)
    }.getOrDefault(emptyList())

    private fun swatchToDto(s: MaterialSwatch): MaterialSwatchDto = MaterialSwatchDto(
        id = s.id.toString(),
        label = s.label,
        pinned = s.pinned,
        face = SwatchFaceDto(
            textureId = s.faceAppearance.textureId.toString(),
            color = s.faceAppearance.color.toList(),
            repeatU = s.faceAppearance.repeatU,
            repeatV = s.faceAppearance.repeatV,
            offsetU = s.faceAppearance.offsetU,
            offsetV = s.faceAppearance.offsetV,
            rotation = s.faceAppearance.rotation,
            glow = s.faceAppearance.glow,
            fullbright = s.faceAppearance.fullbright,
            bumpiness = s.faceAppearance.bumpiness,
            shininess = s.faceAppearance.shininess,
            texGen = s.faceAppearance.texGen,
        ),
        legacyMaterial = s.legacyMaterial?.let { m ->
            SwatchLegacyMaterialDto(
                normalMapId = m.normMap?.toString(),
                normalTransform = SwatchTextureTransformDto(
                    repeatU = m.normTransform.scaleU,
                    repeatV = m.normTransform.scaleV,
                    offsetU = m.normTransform.offsetU,
                    offsetV = m.normTransform.offsetV,
                    rotation = m.normTransform.rotation,
                ),
                specularMapId = m.specMap?.toString(),
                specularTransform = SwatchTextureTransformDto(
                    repeatU = m.specTransform.scaleU,
                    repeatV = m.specTransform.scaleV,
                    offsetU = m.specTransform.offsetU,
                    offsetV = m.specTransform.offsetV,
                    rotation = m.specTransform.rotation,
                ),
                specularColor = listOf(m.specColorR, m.specColorG, m.specColorB, m.specColorA),
                specularExponent = m.specExp,
                environmentIntensity = m.envIntensity,
                diffuseAlphaMode = m.diffuseAlphaMode.wireValue,
                alphaMaskCutoff = m.alphaMaskCutoff,
            )
        },
        pbrBaseMaterialId = s.pbrBaseMaterialId?.toString(),
        pbrOverrideGltfJson = s.pbrOverride?.toGltfJson(),
        sourceObjectName = s.sourceObjectName,
        sourceFaceIndex = s.sourceFaceIndex,
    )

    private fun dtoToSwatch(dto: MaterialSwatchDto): MaterialSwatch? = runCatching {
        val id = UUID.fromString(dto.id)
        val texId = UUID.fromString(dto.face.textureId)
        val face = CopiedFaceParameters(
            textureId = texId,
            color = FloatArray(4) { i -> dto.face.color.getOrNull(i) ?: 1f },
            repeatU = dto.face.repeatU,
            repeatV = dto.face.repeatV,
            offsetU = dto.face.offsetU,
            offsetV = dto.face.offsetV,
            rotation = dto.face.rotation,
            glow = dto.face.glow,
            fullbright = dto.face.fullbright,
            bumpiness = dto.face.bumpiness,
            shininess = dto.face.shininess,
            texGen = dto.face.texGen,
        )
        val legacyMat = dto.legacyMaterial?.let { m ->
            LegacyMaterial(
                diffuseAlphaMode = LegacyAlphaMode.fromWire(m.diffuseAlphaMode),
                alphaMaskCutoff = m.alphaMaskCutoff,
                normMap = m.normalMapId?.let { runCatching { UUID.fromString(it) }.getOrNull() },
                normTransform = TextureTransform(
                    offsetU = m.normalTransform.offsetU,
                    offsetV = m.normalTransform.offsetV,
                    scaleU = m.normalTransform.repeatU,
                    scaleV = m.normalTransform.repeatV,
                    rotation = m.normalTransform.rotation,
                ),
                specMap = m.specularMapId?.let { runCatching { UUID.fromString(it) }.getOrNull() },
                specTransform = TextureTransform(
                    offsetU = m.specularTransform.offsetU,
                    offsetV = m.specularTransform.offsetV,
                    scaleU = m.specularTransform.repeatU,
                    scaleV = m.specularTransform.repeatV,
                    rotation = m.specularTransform.rotation,
                ),
                specColorR = m.specularColor.getOrNull(0) ?: 1f,
                specColorG = m.specularColor.getOrNull(1) ?: 1f,
                specColorB = m.specularColor.getOrNull(2) ?: 1f,
                specColorA = m.specularColor.getOrNull(3) ?: 1f,
                specExp = m.specularExponent,
                envIntensity = m.environmentIntensity,
            )
        }
        val pbrBaseId = dto.pbrBaseMaterialId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val pbrOverride = dto.pbrOverrideGltfJson?.let { runCatching { GltfMaterial.parseGltf(it) }.getOrNull() }
        MaterialSwatch(
            id = id,
            label = dto.label,
            pinned = dto.pinned,
            faceAppearance = face,
            legacyMaterial = legacyMat,
            pbrBaseMaterialId = pbrBaseId,
            pbrOverride = pbrOverride,
            sourceObjectName = dto.sourceObjectName,
            sourceFaceIndex = dto.sourceFaceIndex,
        )
    }.getOrNull()
}

@Serializable
private data class SwatchFaceDto(
    val textureId: String = FaceAppearance.BLANK_ID.toString(),
    val color: List<Float> = listOf(1f, 1f, 1f, 1f),
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
    val glow: Float = 0f,
    val fullbright: Boolean = false,
    val bumpiness: Int = 0,
    val shininess: Int = 0,
    val texGen: Int = FaceAppearance.TEX_GEN_DEFAULT,
)

@Serializable
private data class SwatchTextureTransformDto(
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
)

@Serializable
private data class SwatchLegacyMaterialDto(
    val normalMapId: String? = null,
    val normalTransform: SwatchTextureTransformDto = SwatchTextureTransformDto(),
    val specularMapId: String? = null,
    val specularTransform: SwatchTextureTransformDto = SwatchTextureTransformDto(),
    val specularColor: List<Float> = listOf(1f, 1f, 1f, 1f),
    val specularExponent: Int = 51,
    val environmentIntensity: Int = 0,
    val diffuseAlphaMode: Int = LegacyAlphaMode.BLEND.wireValue,
    val alphaMaskCutoff: Int = 0,
)

@Serializable
private data class MaterialSwatchDto(
    val id: String,
    val label: String,
    val pinned: Boolean = false,
    val face: SwatchFaceDto,
    val legacyMaterial: SwatchLegacyMaterialDto? = null,
    val pbrBaseMaterialId: String? = null,
    val pbrOverrideGltfJson: String? = null,
    val sourceObjectName: String? = null,
    val sourceFaceIndex: Int? = null,
)

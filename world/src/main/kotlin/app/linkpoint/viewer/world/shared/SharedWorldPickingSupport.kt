package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.Heightmap
import java.util.UUID
import kotlin.math.abs

/** Shared ray-picking geometry, rigged-mesh detection, attachment transform, and mesh LOD radius helpers. */
class SharedWorldPickingSupport(
    private val scene: SceneStore,
    private val sharedPool: SharedRenderResourcePool,
    private val lodFactorProvider: () -> Float,
    private val peekMesh: (UUID, String?) -> LlMesh.Decoded?,
    private val requestMesh: (UUID) -> Unit,
    private val requestSculpt: (UUID) -> Boolean,
    private val peekSculpt: (UUID) -> J2kImage?,
    sculptFaceCacheMaxEntries: Int = 64,
    private val animeshPoseProvider: (Long) -> AvatarPose? = { null },
    private val avatarPoseProvider: (Long) -> AvatarPose? = { null },
    private val heightmapProvider: () -> Heightmap? = { null },
    private val peekMeshCached: (UUID, String?) -> LlMesh.Decoded? = peekMesh,
    private val requestMeshForLod: (UUID, String) -> Unit = { id, _ -> requestMesh(id) },
    private val editableMeshProvider: (Long) -> EditableStudioMesh? = { null },
    private val fovDegreesProvider: () -> Float = { CameraRig.DEFAULT_FOV_DEGREES },
    private val maxFovZoomMultiplierProvider: () -> Float = { MeshLod.MAX_FOV_ZOOM_MULTIPLIER },
) {
    constructor(
        scene: SceneStore,
        meshes: MeshFetcher,
        sculpts: SculptFetcher,
        sharedPool: SharedRenderResourcePool,
        lodFactorProvider: () -> Float,
        animeshPoseProvider: (Long) -> AvatarPose? = { null },
        avatarPoseProvider: (Long) -> AvatarPose? = { null },
        heightmapProvider: () -> Heightmap? = { null },
        fovDegreesProvider: () -> Float = { CameraRig.DEFAULT_FOV_DEGREES },
        maxFovZoomMultiplierProvider: () -> Float = { MeshLod.MAX_FOV_ZOOM_MULTIPLIER },
    ) : this(
        scene,
        sharedPool,
        lodFactorProvider,
        peekMesh = { id, lod -> meshes.peekNonBlocking(id, lod) },
        requestMesh = { id -> val _ = meshes.request(id) },
        requestSculpt = sculpts::request,
        peekSculpt = sculpts::peek,
        animeshPoseProvider = animeshPoseProvider,
        avatarPoseProvider = avatarPoseProvider,
        heightmapProvider = heightmapProvider,
        fovDegreesProvider = fovDegreesProvider,
        maxFovZoomMultiplierProvider = maxFovZoomMultiplierProvider,
        peekMeshCached = { id, lod -> meshes.peekCached(id, lod) },
        requestMeshForLod = { id, lod -> val _ = meshes.request(id, preferredLod = lod) },
    )

    private class EditableMeshPickCacheEntry(
        val mesh: EditableStudioMesh,
        val rawFaces: List<MeshFace>,
        val unitHalfExtents: Vec3,
        val normalizedMirrorMask: Int = 0,
        val normalizedFlexible: FlexibleParams? = null,
        val normalizedWorldRot: Quat = Quat.IDENTITY,
        val normalizedFaces: List<MeshFace> = rawFaces,
    )

    private val sculptFaceCache = object : LinkedHashMap<String, List<MeshFace>>(sculptFaceCacheMaxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MeshFace>>?) = size > sculptFaceCacheMaxEntries
    }

    private val editableMeshCache = object : LinkedHashMap<Long, EditableMeshPickCacheEntry>(EDITABLE_MESH_CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, EditableMeshPickCacheEntry>?) = size > EDITABLE_MESH_CACHE_MAX_ENTRIES
    }

    fun clearSculptFaceCache() = synchronized(sculptFaceCache) { sculptFaceCache.clear() }

    fun clearEditableMeshCache() = synchronized(editableMeshCache) { editableMeshCache.clear() }

    private fun resolveEditableMeshEntry(localId: Long, mesh: EditableStudioMesh): EditableMeshPickCacheEntry {
        synchronized(editableMeshCache) {
            val existing = editableMeshCache[localId]
            if (existing != null && existing.mesh === mesh) {
                return existing
            }
        }
        val rawFaces = if (mesh.triangleCount == 0) {
            emptyList()
        } else {
            val built = mesh.toPrimMesh().faces
            if (built.any { it.indices.size >= 3 }) built else emptyList()
        }
        val unitHalfExtents = if (rawFaces.isEmpty()) Vec3.ZERO else computeUnitHalfExtents(rawFaces)
        val entry = EditableMeshPickCacheEntry(
            mesh = mesh,
            rawFaces = rawFaces,
            unitHalfExtents = unitHalfExtents,
        )
        synchronized(editableMeshCache) {
            editableMeshCache[localId] = entry
        }
        return entry
    }

    private fun editableFacesForPick(o: SimObject, mesh: EditableStudioMesh): List<MeshFace> {
        val entry = resolveEditableMeshEntry(o.localId, mesh)
        if (entry.rawFaces.isEmpty()) return emptyList()
        val mirrorMask = PrimGeometryNormalizer.mirrorMask(o.scale)
        val flex = o.flexible
        if (mirrorMask == 0 && flex == null) {
            return entry.rawFaces
        }
        val worldRot = if (flex != null) pickTransformForObject(o)?.second ?: o.rotation else Quat.IDENTITY
        if (entry.normalizedMirrorMask == mirrorMask &&
            entry.normalizedFlexible == flex &&
            entry.normalizedWorldRot == worldRot
        ) {
            return entry.normalizedFaces
        }
        val normalized = PrimGeometryNormalizer.prepareUnprojectedUnitSpaceFaces(
            faces = entry.rawFaces,
            scale = o.scale,
            flexible = flex,
            worldRot = worldRot,
        )
        val updated = EditableMeshPickCacheEntry(
            mesh = mesh,
            rawFaces = entry.rawFaces,
            unitHalfExtents = entry.unitHalfExtents,
            normalizedMirrorMask = mirrorMask,
            normalizedFlexible = flex,
            normalizedWorldRot = worldRot,
            normalizedFaces = normalized,
        )
        synchronized(editableMeshCache) {
            editableMeshCache[o.localId] = updated
        }
        return normalized
    }

    /**
     * Compute local-space half-extents (in meters) for an object with an active [EditableStudioMesh]
     * override, including flexible bend padding when applicable, or `null` when no editable mesh
     * override exists for [o].
     */
    fun editableLocalHalfExtentsForObject(o: SimObject): Vec3? {
        if (o.isAvatar || o.pcode != PCode.PRIM) return null
        val mesh = editableMeshProvider(o.localId) ?: return null
        val entry = resolveEditableMeshEntry(o.localId, mesh)
        val unit = entry.unitHalfExtents
        val flexPad = o.flexible?.let { flex ->
            val worldRot = pickTransformForObject(o)?.second ?: o.rotation
            PrimGeometryNormalizer.flexibleLocalBendPadding(
                flexible = flex,
                scale = o.scale,
                worldRot = worldRot,
                includeWindEnvelope = true,
            )
        }
        return Vec3(
            abs(o.scale.x) * unit.x + (flexPad?.x ?: 0f),
            abs(o.scale.y) * unit.y + (flexPad?.y ?: 0f),
            abs(o.scale.z) * unit.z + (flexPad?.z ?: 0f),
        )
    }

    /**
     * Returns `true` when [cpuFacesForPick] returns unit-space faces already normalized via
     * [PrimGeometryNormalizer.prepareUnprojectedUnitSpaceFaces] (negative-scale mirroring baked in),
     * so [WorldPicker.pick] must scale rays by [PrimGeometryNormalizer.positiveScale].
     */
    fun usesNormalizedUnitSpaceForPick(o: SimObject): Boolean {
        if (o.isAvatar || o.pcode != PCode.PRIM) return false
        if (editableMeshProvider(o.localId) != null) return true
        return o.sculpt == null && o.flexible != null
    }

    fun isRiggedMeshObject(o: SimObject): Boolean {
        if (o.isAvatar || o.pcode != PCode.PRIM) return false
        val s = o.sculpt ?: return false
        if (s.kind != SculptKind.MESH) return false
        val attachRoot = scene.attachmentRoot(o)
        val isBodyAttach = attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)
        val isAnimesh = scene.animeshRoot(o) != null
        if (!isBodyAttach && !isAnimesh) return false
        val decoded = peekMeshCached(s.assetId, null) ?: return false
        return decoded.skin != null && decoded.faces.any { it.isRigged }
    }

    fun pickTransformForObject(o: SimObject): Pair<Vec3, Quat>? {
        val animeshRoot = scene.animeshRoot(o)
        val attachRoot = scene.attachmentRoot(o)
        if (attachRoot == null) {
            if (animeshRoot != null && isRiggedMeshObject(o)) {
                return scene.worldTransform(animeshRoot)
            }
            return scene.worldTransform(o)
        }
        if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) return null
        val ownerAv = scene.get(attachRoot.parentId)?.takeIf { it.isAvatar } ?: return scene.worldTransform(o)
        val (avPos, avRot) = scene.worldTransform(ownerAv) ?: return null
        val isRigged = isRiggedMeshObject(o)
        if (isRigged && animeshRoot == null) return avPos to avRot
        val ownerPose = avatarPoseProvider(ownerAv.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
        val (bonePos, boneRot) = ownerPose.attachmentTransform(attachRoot.attachmentPoint)
        val (relPos, relRot) = if ((animeshRoot != null && isRigged) || o.localId == attachRoot.localId) {
            attachRoot.position to attachRoot.rotation
        } else {
            scene.relativeTransform(o, attachRoot) ?: return null
        }
        return (avPos + avRot.rotate(bonePos + boneRot.rotate(relPos))) to (avRot * (boneRot * relRot))
    }

    /**
     * Compute posed local half-extents for a rigged Animesh or non-HUD rigged avatar attachment
     * from its active [AvatarPose] joint extents plus a limb margin, or `null` when no active
     * pose is available yet (allowing [WorldPicker] to use its scale-aware fallback envelope).
     */
    fun riggedHalfExtentsForObject(o: SimObject): Vec3? {
        if (!isRiggedMeshObject(o)) return null
        val animeshRoot = scene.animeshRoot(o)
        if (animeshRoot != null) {
            val pose = animeshPoseProvider(animeshRoot.localId) ?: return null
            return pose.jointHalfExtents(RIGGED_PICK_LIMB_MARGIN_METERS)
        }
        val attachRoot = scene.attachmentRoot(o) ?: return null
        if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) return null
        val ownerAv = scene.get(attachRoot.parentId)?.takeIf { it.isAvatar } ?: return null
        val pose = avatarPoseProvider(ownerAv.localId) ?: return null
        return pose.jointHalfExtents(RIGGED_PICK_LIMB_MARGIN_METERS)
    }

    fun cpuFacesForPick(o: SimObject, distance: Float): List<MeshFace>? {
        if (o.isAvatar) return null
        if (PCode.isFoliage(o.pcode)) {
            val detailTier = MeshLod.selectDetail(
                distance = distance,
                radius = meshRadius(o),
                lodFactor = lodFactorProvider(),
                fovDegrees = fovDegreesProvider(),
                maxFovZoomMultiplier = maxFovZoomMultiplierProvider(),
            )
            val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
            val heightmap = heightmapProvider()
            val terrainKey = FoliageMeshGenerator.terrainConformanceKey(o, heightmap)
            val key = SharedGeometryKey.Foliage(o.pcode, species, detailTier, mirrorMask = 0, terrainKey = terrainKey)
            sharedPool.getGeometry(key)?.faces?.let { return it }
            val built = FoliageMeshGenerator.build(o, detailTier = detailTier, heightmap = heightmap)
            if (built.isEmpty()) return null
            val _ = sharedPool.putGeometry(key, built)
            return built
        }
        if (o.pcode != PCode.PRIM) return null
        editableMeshProvider(o.localId)?.let { editableMesh ->
            return editableFacesForPick(o, editableMesh)
        }
        val s = o.sculpt ?: return o.flexible?.let { flex ->
            val worldRot = pickTransformForObject(o)?.second ?: o.rotation
            PrimGeometryNormalizer.prepareUnprojectedUnitSpaceFaces(
                faces = WorldPicker.primFaces(o.params),
                scale = o.scale,
                flexible = flex,
                worldRot = worldRot,
            )
        } ?: WorldPicker.primFaces(o.params)
        if (s.kind != SculptKind.MESH) {
            val key = "${s.assetId}:${s.type}"
            synchronized(sculptFaceCache) { sculptFaceCache[key]?.let { return it } }
            sharedPool.getGeometry(SharedGeometryKey.Sculpt(s.assetId, s.type, 0))?.faces?.let { cached ->
                synchronized(sculptFaceCache) { sculptFaceCache[key] = cached }
                return cached
            }
            if (!requestSculpt(s.assetId)) return null
            val image = peekSculpt(s.assetId) ?: return null
            val built = listOf(Sculpt.build(image, s.type))
            sharedPool.putGeometry(SharedGeometryKey.Sculpt(s.assetId, s.type, 0), built)
            synchronized(sculptFaceCache) { sculptFaceCache[key] = built }
            return built
        }
        val lod = MeshLod.selectLodName(
            distance = distance,
            radius = meshRadius(o),
            lodFactor = lodFactorProvider(),
            fovDegrees = fovDegreesProvider(),
            maxFovZoomMultiplier = maxFovZoomMultiplierProvider(),
        )
        val decoded = peekMesh(s.assetId, lod)
        requestMeshForLod(s.assetId, lod)
        if (decoded == null) return null
        val skin = decoded.skin
        if (skin != null && decoded.faces.any { it.isRigged }) {
            val animeshRoot = scene.animeshRoot(o)
            val attachRoot = scene.attachmentRoot(o)
            val ownerAv = if (attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)) {
                scene.get(attachRoot.parentId)?.takeIf { it.isAvatar }
            } else {
                null
            }
            if (animeshRoot != null) {
                val pose = animeshPoseProvider(animeshRoot.localId) ?: AvatarRig.computeAnimeshPose()
                val pal = MeshSkinner.palette(skin, pose)
                return decoded.faces.map { MeshSkinner.skinFace(it, skin, pose, pal) }
            }
            if (ownerAv != null) {
                val pose = avatarPoseProvider(ownerAv.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
                val pal = MeshSkinner.palette(skin, pose)
                return decoded.faces.map { MeshSkinner.skinFace(it, skin, pose, pal) }
            }
        }
        return decoded.faces
    }

    companion object {
        const val RIGGED_PICK_LIMB_MARGIN_METERS: Float = 0.6f
        private const val EDITABLE_MESH_CACHE_MAX_ENTRIES: Int = 64

        fun meshRadius(o: SimObject): Float = 0.5f * o.scale.length()

        private fun computeUnitHalfExtents(faces: List<MeshFace>): Vec3 {
            var maxX = 0f
            var maxY = 0f
            var maxZ = 0f
            for (face in faces) {
                val positions = face.positions
                val indices = face.indices
                if (indices.size < 3) continue
                for (index in indices) {
                    val base = index * 3
                    if (base + 2 >= positions.size) continue
                    val ax = abs(positions[base])
                    val ay = abs(positions[base + 1])
                    val az = abs(positions[base + 2])
                    if (ax.isFinite() && ax > maxX) maxX = ax
                    if (ay.isFinite() && ay > maxY) maxY = ay
                    if (az.isFinite() && az > maxZ) maxZ = az
                }
            }
            return Vec3(maxX, maxY, maxZ)
        }
    }
}

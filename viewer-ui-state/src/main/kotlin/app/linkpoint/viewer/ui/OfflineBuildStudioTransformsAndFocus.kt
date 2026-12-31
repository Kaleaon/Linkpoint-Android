package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import kotlin.math.max
import kotlin.math.sqrt

internal fun clampOfflinePositionForPrim(prim: SimObject, position: Vec3): Vec3 {
    val safeX = sanitizeCoordinate(position.x, prim.position.x)
    val safeY = sanitizeCoordinate(position.y, prim.position.y)
    val safeZ = sanitizeCoordinate(position.z, prim.position.z)
    return if (prim.parentId != 0L) {
        val maxOffset = LinksetRules.MAX_LINK_DISTANCE_METERS
        Vec3(
            x = safeX.coerceIn(-maxOffset, maxOffset),
            y = safeY.coerceIn(-maxOffset, maxOffset),
            z = safeZ.coerceIn(-maxOffset, maxOffset),
        )
    } else {
        Vec3(
            x = safeX.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
            y = safeY.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_Y),
            z = safeZ.coerceIn(0f, PrimAlignSolver.DEFAULT_MAX_REGION_Z),
        )
    }
}

private fun sanitizeCoordinate(value: Float, fallback: Float): Float = when {
    value.isFinite() -> value
    fallback.isFinite() -> fallback
    else -> 0f
}

internal fun OfflineBuildStudioState.updateFaceAppearanceImpl(
    localId: Long,
    faceIndex: Int,
    transform: (FaceAppearance) -> FaceAppearance,
): SimObject? {
    if (isPrimLocked(localId)) return null
    val current = scene.get(localId) ?: return null
    val baseEntry = current.textures ?: TextureEntry(OfflineBuildStudioState.defaultFaceAppearance(), emptyMap())
    val faceCount = current.resolvedFaceCount()
    val nextEntry = if (faceIndex < 0) {
        val newDefault = transform(baseEntry.default)
        val updatedExplicit = LinkedHashMap<Int, FaceAppearance>()
        val targetIndices = BuildStudioTextureContracts.resolveTargetFaces(faceIndex, faceCount).toSet() +
            baseEntry.explicitFaces
        for (idx in targetIndices) {
            val updated = transform(baseEntry.face(idx))
            if (updated != newDefault) {
                updatedExplicit[idx] = updated
            }
        }
        TextureEntry(newDefault, updatedExplicit)
    } else {
        val clampedIdx = faceIndex.coerceIn(0, (faceCount - 1).coerceAtLeast(0))
        baseEntry.withFace(clampedIdx, transform(baseEntry.face(clampedIdx)))
    }
    scene.updateObjectLocal(localId) { it.copy(textures = nextEntry) }
    val updated = scene.get(localId)
    if (updated != null && updated != current) {
        committedSnapshots[localId] = updated
        recordSingleObjectEdit(OfflineSceneEditKind.TEXTURE, current, updated)
    }
    sceneGeometryVersion++
    markSceneMutated()
    return updated
}

internal fun OfflineBuildStudioState.applyGizmoTransformUpdatesImpl(
    updates: List<GizmoBuildTransformUpdate>,
    isFinal: Boolean,
    beforePositions: Map<Long, Vec3>,
) {
    if (updates.isEmpty()) return
    val beforeMap = LinkedHashMap<Long, SimObject>(updates.size)
    val afterMap = LinkedHashMap<Long, SimObject>(updates.size)
    var rotationChanged = false
    var scaleChanged = false
    var appliedAny = false

    for (update in updates) {
        val existing = scene.get(update.localId) ?: continue
        if (isPrimLocked(existing.localId)) continue
        val baseline = committedSnapshots[update.localId]
            ?: beforePositions[update.localId]?.let { existing.copy(position = it) }
            ?: existing
        val nextPosition = update.position?.let { pos ->
            clampPositionForPrim(existing, pos)
        } ?: existing.position
        val nextRotation = update.rotation ?: existing.rotation
        val nextScale = update.scale ?: existing.scale
        scene.updateObjectLocal(update.localId) {
            it.copy(
                position = nextPosition,
                rotation = nextRotation,
                scale = nextScale,
            )
        }
        appliedAny = true
        val updated = scene.get(update.localId) ?: continue
        if (isFinal) {
            beforeMap[update.localId] = baseline
            afterMap[update.localId] = updated
            if (updated.rotation != baseline.rotation) {
                rotationChanged = true
            }
            if (updated.scale != baseline.scale) {
                scaleChanged = true
            }
        }
    }

    if (!appliedAny) return

    if (isFinal) {
        if (beforeMap != afterMap) {
            for ((id, obj) in afterMap) {
                committedSnapshots[id] = obj
            }
            val kind = when {
                rotationChanged -> OfflineSceneEditKind.ROTATION
                scaleChanged -> OfflineSceneEditKind.SCALE
                else -> OfflineSceneEditKind.POSITION
            }
            recordHistoryEntry(
                kind = kind,
                beforeObjects = beforeMap,
                afterObjects = afterMap,
                beforeSelectedLocalIds = selectedLocalIds,
                afterSelectedLocalIds = selectedLocalIds,
                beforeReferenceLocalId = referenceLocalId,
                afterReferenceLocalId = referenceLocalId,
                beforeSelectedFaceIndex = selectedFaceIndex,
                afterSelectedFaceIndex = selectedFaceIndex,
            )
        }
        sceneTransformVersion++
        liveTransformVersion++
        if (beforeMap != afterMap) {
            markSceneMutated()
        } else {
            revision++
        }
    } else {
        liveTransformVersion++
    }
}

internal fun OfflineBuildStudioState.onGizmoTransformCancelledImpl() {
    for ((localId, baseline) in committedSnapshots) {
        val current = scene.get(localId) ?: continue
        if (
            current.position != baseline.position ||
            current.rotation != baseline.rotation ||
            current.scale != baseline.scale
        ) {
            scene.updateObjectLocal(localId) {
                it.copy(
                    position = baseline.position,
                    rotation = baseline.rotation,
                    scale = baseline.scale,
                )
            }
        }
    }
    liveTransformVersion++
}

internal fun OfflineBuildStudioState.computeFocusTargetAndRadiusImpl(useSelectionOnly: Boolean): Pair<Vec3, Float> {
    val targets = if (useSelectionOnly && selectedLocalIds.isNotEmpty()) {
        selectedLocalIds.mapNotNull { scene.get(it) }
    } else {
        emptyList()
    }.ifEmpty {
        primsSnapshot()
    }
    return computeFocusBoundsFor(targets)
}

internal fun OfflineBuildStudioState.computeFocusTargetAndRadiusForImpl(localId: Long): Pair<Vec3, Float> {
    val prim = scene.get(localId) ?: return computeFocusTargetAndRadius(useSelectionOnly = true)
    return computeFocusBoundsFor(listOf(prim))
}

private fun OfflineBuildStudioState.computeFocusBoundsFor(targets: List<SimObject>): Pair<Vec3, Float> {
    if (targets.isEmpty()) {
        return OfflineBuildStudioState.DEFAULT_SPAWN_ORIGIN to OfflineBuildStudioState.DEFAULT_EMPTY_FOCUS_RADIUS
    }
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var minZ = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    var maxZ = Float.NEGATIVE_INFINITY
    for (prim in targets) {
        val worldPos = scene.worldTransform(prim)?.first ?: prim.position
        val hx = max(prim.scale.x * 0.5f, 0.1f)
        val hy = max(prim.scale.y * 0.5f, 0.1f)
        val hz = max(prim.scale.z * 0.5f, 0.1f)
        minX = minOf(minX, worldPos.x - hx)
        minY = minOf(minY, worldPos.y - hy)
        minZ = minOf(minZ, worldPos.z - hz)
        maxX = maxOf(maxX, worldPos.x + hx)
        maxY = maxOf(maxY, worldPos.y + hy)
        maxZ = maxOf(maxZ, worldPos.z + hz)
    }
    val center = Vec3(
        x = (minX + maxX) * 0.5f,
        y = (minY + maxY) * 0.5f,
        z = (minZ + maxZ) * 0.5f,
    )
    val dx = (maxX - minX) * 0.5f
    val dy = (maxY - minY) * 0.5f
    val dz = (maxZ - minZ) * 0.5f
    val radius = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(OfflineBuildStudioState.MIN_PRIM_FOCUS_RADIUS)
    return center to radius
}

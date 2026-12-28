package app.linkpoint.core.diagnostics

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.max
import kotlin.math.sqrt

object SceneDiagnosticsAnalyzer {
    private const val DIAGNOSTIC_MIN_PICK_DIST = 0.01f

    fun estimateScreenCoverage(
        eye: Vec3,
        forward: Vec3,
        fovYDegrees: Float,
        center: Vec3,
        radius: Float,
        halfExtents: Vec3? = null,
        worldRot: Quat? = null,
    ): ScreenCoverageMetrics {
        val toCenter = center - eye
        val dist = toCenter.length()
        val fwdDist = toCenter.dot(forward)
        val safeRadius = radius.coerceAtLeast(0.02f)

        val insideBox = if (halfExtents != null && worldRot != null) {
            val invRot = worldRot.inverse()
            val local = invRot.rotate(eye - center)
            abs(local.x) <= halfExtents.x + 0.05f &&
                abs(local.y) <= halfExtents.y + 0.05f &&
                abs(local.z) <= halfExtents.z + 0.05f
        } else {
            dist <= safeRadius
        }

        if (insideBox || dist <= safeRadius * 0.92f) {
            return ScreenCoverageMetrics(
                distanceMeters = dist,
                inFront = true,
                cameraInsideBounds = true,
                screenFillPercent = 100f,
            )
        }

        val inFront = fwdDist + safeRadius > 0.05f
        if (!inFront) {
            return ScreenCoverageMetrics(
                distanceMeters = dist,
                inFront = false,
                cameraInsideBounds = false,
                screenFillPercent = 0f,
            )
        }

        val sinHalf = (safeRadius / dist.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        val objHalfAngle = asin(sinHalf)
        val halfFovRad = Math.toRadians((fovYDegrees * 0.5).coerceIn(5.0, 85.0)).toFloat()
        val angularFraction = (objHalfAngle / halfFovRad).coerceIn(0f, 1f)
        val alignmentPenalty = if (fwdDist > 0f) {
            (fwdDist / dist.coerceAtLeast(1e-4f)).coerceIn(0.25f, 1f)
        } else {
            0.35f
        }
        val fillPct = (angularFraction * angularFraction * 100f * alignmentPenalty).coerceIn(0f, 100f)
        return ScreenCoverageMetrics(
            distanceMeters = dist,
            inFront = true,
            cameraInsideBounds = false,
            screenFillPercent = fillPct,
        )
    }

    fun buildAutoDisplayName(
        localId: Long,
        rawSimName: String?,
        hoverText: String?,
        category: SceneObjectCategory,
        attachmentPointName: String?,
        ownerName: String?,
        geometryKind: String,
        params: PrimParams?,
    ): String {
        val cleanName = rawSimName?.trim()?.takeIf { it.isNotEmpty() }
        val cleanHover = hoverText?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }?.take(36)
        val labelCore = cleanName ?: cleanHover
        return when (category) {
            SceneObjectCategory.SELF_AVATAR ->
                "You (${labelCore ?: "Avatar #$localId"})"

            SceneObjectCategory.OTHER_AVATAR ->
                "Avatar: ${labelCore ?: "#$localId"}"

            SceneObjectCategory.SELF_ATTACHMENT -> {
                val pt = attachmentPointName ?: "Body"
                if (labelCore != null) "Worn [$pt]: $labelCore" else "Worn [$pt] #$localId"
            }

            SceneObjectCategory.OTHER_ATTACHMENT -> {
                val pt = attachmentPointName ?: "Body"
                val owner = ownerName?.let { "$it · " } ?: ""
                if (labelCore != null) "$owner[$pt]: $labelCore" else "${owner}Att [$pt] #$localId"
            }

            SceneObjectCategory.PARTICLE_EMITTER ->
                if (labelCore != null) "Particles: $labelCore" else "Particle Emitter #$localId"

            SceneObjectCategory.WATER_PRIM ->
                if (labelCore != null) "Water Prim: $labelCore" else "Water Prim #$localId"

            SceneObjectCategory.WORLD_SCULPT ->
                if (labelCore != null) "Sculpt: $labelCore" else "Sculpt Prim #$localId"

            SceneObjectCategory.WORLD_MESH ->
                if (labelCore != null) "Mesh: $labelCore" else "Mesh Obj #$localId"

            SceneObjectCategory.WORLD_PRIM -> {
                val shapeHint = if (labelCore == null && params != null) {
                    " (c=${params.pathCurve}/p=${params.profileCurve})"
                } else {
                    ""
                }
                if (labelCore != null) labelCore else "$geometryKind #$localId$shapeHint"
            }
        }
    }

    fun classifyLabels(
        category: SceneObjectCategory,
        renderState: String,
        scale: Vec3,
        boundingRadius: Float,
        coverage: ScreenCoverageMetrics,
        rawSimName: String?,
        skinningMode: String,
        geometryKind: String,
        meshAnomalySummary: String?,
        faces: List<DrawnFaceDiagnostics>,
        pcode: Int = PCode.PRIM,
    ): Pair<List<SceneDiagnosticLabel>, Int> {
        val labels = LinkedHashSet<SceneDiagnosticLabel>()

        if (coverage.cameraInsideBounds) {
            labels += SceneDiagnosticLabel.CAMERA_INSIDE_BOUNDS
        }
        if (coverage.screenFillPercent >= 40f) {
            labels += SceneDiagnosticLabel.SCREEN_FILL_DOMINANT
        } else if (coverage.distanceMeters <= 2.5f && boundingRadius >= 0.45f) {
            labels += SceneDiagnosticLabel.CAMERA_PROXIMATE_BLOCKER
        }

        if (scale.x <= 0f || scale.y <= 0f || scale.z <= 0f) {
            labels += SceneDiagnosticLabel.NEGATIVE_SCALE
        }
        if (pcode != PCode.AVATAR && (maxOf(abs(scale.x), abs(scale.y), abs(scale.z)) >= 15f || boundingRadius >= 12f)) {
            labels += SceneDiagnosticLabel.LARGE_WORLD_SCALE
        }
        if (!meshAnomalySummary.isNullOrBlank()) {
            labels += SceneDiagnosticLabel.MESH_ANOMALY
        }

        when (category) {
            SceneObjectCategory.SELF_AVATAR -> labels += SceneDiagnosticLabel.SELF_AVATAR_OR_ATTACHMENT

            SceneObjectCategory.SELF_ATTACHMENT -> {
                labels += SceneDiagnosticLabel.SELF_AVATAR_OR_ATTACHMENT
                labels += if (skinningMode == "GPU" || skinningMode == "CPU") {
                    SceneDiagnosticLabel.RIGGED_ATTACHMENT
                } else {
                    SceneDiagnosticLabel.STATIC_ATTACHMENT
                }
            }

            SceneObjectCategory.OTHER_AVATAR -> labels += SceneDiagnosticLabel.OTHER_AVATAR_OR_ATTACHMENT

            SceneObjectCategory.OTHER_ATTACHMENT -> {
                labels += SceneDiagnosticLabel.OTHER_AVATAR_OR_ATTACHMENT
                labels += if (skinningMode == "GPU" || skinningMode == "CPU") {
                    SceneDiagnosticLabel.RIGGED_ATTACHMENT
                } else {
                    SceneDiagnosticLabel.STATIC_ATTACHMENT
                }
            }

            SceneObjectCategory.PARTICLE_EMITTER -> labels += SceneDiagnosticLabel.PARTICLE_EMITTER

            SceneObjectCategory.WATER_PRIM -> labels += SceneDiagnosticLabel.WATER_PRIM_SURFACE

            SceneObjectCategory.WORLD_SCULPT -> labels += SceneDiagnosticLabel.SCULPT_PRIM

            SceneObjectCategory.WORLD_MESH -> labels += SceneDiagnosticLabel.MESH_ASSET

            SceneObjectCategory.WORLD_PRIM -> labels += SceneDiagnosticLabel.PROCEDURAL_PRIM
        }

        when (geometryKind) {
            "Sculpt" -> labels += SceneDiagnosticLabel.SCULPT_PRIM
            "LLMesh" -> labels += SceneDiagnosticLabel.MESH_ASSET
            "Prim" -> labels += SceneDiagnosticLabel.PROCEDURAL_PRIM
        }

        when (skinningMode) {
            "GPU" -> labels += SceneDiagnosticLabel.GPU_SKINNED
            "CPU" -> labels += SceneDiagnosticLabel.CPU_SKINNED
            "JellyDoll" -> labels += SceneDiagnosticLabel.JELLY_DOLL
        }

        if (renderState.startsWith("PENDING")) labels += SceneDiagnosticLabel.PENDING_ASSET
        if (renderState.startsWith("FAILED")) labels += SceneDiagnosticLabel.FAILED_ASSET
        if (renderState == "FRUSTUM_CULLED" || renderState == "HIDDEN_BY_FILTER") {
            labels += SceneDiagnosticLabel.FRUSTUM_CULLED_OR_FILTERED
        }
        if (rawSimName.isNullOrBlank()) labels += SceneDiagnosticLabel.UNRESOLVED_NAME

        for (f in faces) {
            val isDrawnFace = !f.hidden && f.shaderPath != "not_drawn"
            if (isDrawnFace && (f.shaderPath == "prim_blend" || f.shaderPath == "prim_blend_2pass")) {
                labels += SceneDiagnosticLabel.UNLIT_ALPHA_BLEND
            }
            if (isDrawnFace && f.alpha <= 0.01f && f.pbrAlphaMode != "OPAQUE") {
                labels += SceneDiagnosticLabel.ZERO_ALPHA_NOT_HIDDEN
            }
            if (f.pbrAlphaMode != null) labels += SceneDiagnosticLabel.PBR_MATERIAL
            if (f.isInvisibleTexUuid) labels += SceneDiagnosticLabel.INVISIBLE_TEX_UUID
            if (isDrawnFace &&
                (
                    f.shaderPath == "prim" ||
                        f.shaderPath == "prim_blend" ||
                        f.shaderPath == "prim_blend_2pass" ||
                        f.shaderPath == "prim_lit" ||
                        f.shaderPath == "prim_lit_blend" ||
                        f.shaderPath == "prim_lit_blend_2pass"
                    ) &&
                f.textureId == null &&
                f.colorR > 0.90f && f.colorG > 0.90f && f.colorB > 0.90f && f.alpha > 0.25f
            ) {
                labels += SceneDiagnosticLabel.UNLIT_WHITE_UNTEXTURED
            }
            if (f.textureState == "pending") {
                labels += SceneDiagnosticLabel.PENDING_ASSET
            }
        }

        val ordered = labels.sortedWith(compareByDescending<SceneDiagnosticLabel> { it.isSuspect }.thenByDescending { it.weight })
        val maxAxisScale = maxOf(abs(scale.x), abs(scale.y), abs(scale.z))
        val isDistantMegaShell = pcode != PCode.AVATAR && coverage.distanceMeters > 50f && maxAxisScale >= 100f
        val rawScore = ordered.sumOf { it.weight } + coverage.screenFillPercent.toInt()
        val nearBonus = when {
            coverage.distanceMeters <= 25f && (coverage.inFront || coverage.cameraInsideBounds) -> 250
            coverage.distanceMeters <= 25f -> 100
            else -> 0
        }
        val score = if (isDistantMegaShell) maxOf(50, rawScore - 1650) else rawScore + nearBonus
        return ordered to score
    }

    /**
     * Cast a multi-hit diagnostic ray against all rendered entities (including self avatar and worn
     * attachments) returning hits sorted front-to-back. Also matches entities whose bounds enclose
     * the ray origin so an inside-the-camera shell is always surfaced as Hit #1.
     */
    fun intersectDiagnosticEntities(
        ray: Ray3,
        entities: List<RayTestableEntity>,
        maxDistance: Float = 256f,
    ): List<DiagnosticPickHit> {
        val hits = ArrayList<DiagnosticPickHit>()
        for (entity in entities) {
            val half = entity.boundingHalfExtents
            val radiusSq = half.x * half.x + half.y * half.y + half.z * half.z
            val radius = sqrt(radiusSq)
            val toCenter = entity.worldCenter - ray.origin
            val proj = toCenter.dot(ray.dir)
            if (proj + radius < 0f || proj - radius > maxDistance) continue
            val perpSq = toCenter.dot(toCenter) - proj * proj
            if (perpSq > radiusSq * 1.15f + 0.01f) continue

            val invRot = entity.worldRot.inverse()
            val localOrigin = invRot.rotate(ray.origin - entity.worldCenter)
            val localDir = invRot.rotate(ray.dir)

            val boxRange = intersectBoxRange(localOrigin, localDir, half)
            val diag = entity.diagnostics
            if (boxRange == null && !diag.cameraInsideBounds) continue

            val faces = entity.faces
            if (!faces.isNullOrEmpty()) {
                val triHit = WorldPicker.intersectMeshFaces(
                    localOrigin = localOrigin,
                    localDir = localDir,
                    scale = entity.scale,
                    faces = faces,
                    maxT = maxDistance,
                    minDist = DIAGNOSTIC_MIN_PICK_DIST,
                )
                if (triHit != null) {
                    hits += DiagnosticPickHit(
                        obj = diag,
                        hitDistanceMeters = triHit.t,
                        hitPoint = ray.pointAt(triHit.t),
                        faceIndex = triHit.faceIndex,
                        hitSource = if (diag.cameraInsideBounds) "Triangle (Inside Bounds)" else "Triangle",
                    )
                    continue
                }
            }

            if (boxRange != null) {
                val hitDist = if (boxRange.first >= 0.02f) boxRange.first else max(0f, boxRange.second)
                hits += DiagnosticPickHit(
                    obj = diag,
                    hitDistanceMeters = hitDist,
                    hitPoint = ray.pointAt(hitDist),
                    faceIndex = 0,
                    hitSource = if (diag.cameraInsideBounds) "Bounds-Enclosing" else "OBB",
                )
            } else if (diag.cameraInsideBounds) {
                hits += DiagnosticPickHit(
                    obj = diag,
                    hitDistanceMeters = 0f,
                    hitPoint = ray.origin,
                    faceIndex = 0,
                    hitSource = "Camera-Inside Sphere",
                )
            }
        }
        hits.sortWith(compareBy<DiagnosticPickHit> { !it.obj.cameraInsideBounds }.thenBy { it.hitDistanceMeters })
        return hits
    }

    private fun intersectBoxRange(origin: Vec3, dir: Vec3, half: Vec3): Pair<Float, Float>? {
        var tMin = -Float.MAX_VALUE
        var tMax = Float.MAX_VALUE
        fun slab(o: Float, d: Float, h: Float): Boolean {
            if (abs(d) < 1e-7f) return o >= -h && o <= h
            val invD = 1f / d
            var t1 = (-h - o) * invD
            var t2 = (h - o) * invD
            if (t1 > t2) {
                val tmp = t1
                t1 = t2
                t2 = tmp
            }
            if (t1 > tMin) tMin = t1
            if (t2 < tMax) tMax = t2
            return tMin <= tMax
        }
        if (!slab(origin.x, dir.x, half.x)) return null
        if (!slab(origin.y, dir.y, half.y)) return null
        if (!slab(origin.z, dir.z, half.z)) return null
        if (tMax < 0f) return null
        return tMin to tMax
    }
}

package app.linkpoint.viewer.world.shared

import android.graphics.Rect
import android.opengl.Matrix
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldSurfaceView
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Backend-agnostic view of a texture's GPU residency state for scene diagnostics. */
data class DiagnosticTextureInfo(
    val isPreviewMip: Boolean,
    val isFullyTransparent: Boolean,
)

/** Backend-agnostic view of one drawn face for scene diagnostics. */
data class DiagnosticFaceSnapshot(
    val faceIndex: Int,
    val appearance: FaceAppearance?,
    val shaderPath: String,
    val hidden: Boolean,
    val alpha: Float,
    val textureId: UUID?,
    val isBom: Boolean,
    val pbrAlphaMode: String? = null,
)

/** Backend-agnostic adapter over a rendered object record (`WorldRenderer.Drawn` or `GlesDrawnObject`). */
data class DiagnosticDrawnRecord(
    val localId: Long,
    val worldCenterPos: Vec3,
    val worldCenterRot: Quat,
    val appliedScale: Vec3,
    val worldHalfExtents: Vec3,
    val attachmentPointName: String?,
    val geometryKind: String,
    val meshAssetId: String?,
    val meshLod: String?,
    val skinningMode: String,
    val faces: List<DiagnosticFaceSnapshot>,
)

/** Pending ray target returned by [SharedSceneDiagnostics.buildDiagnosticRayTargets] before CPU face hydration. */
data class SharedPendingRayTarget(
    val entity: RayTestableEntity,
    val simObject: SimObject?,
    val distanceMeters: Float,
)

/**
 * Unified, backend-agnostic Scene Diagnostics snapshot builder, diagnostic ray-target collector,
 * and TalkBack virtual-node projector shared identically by Filament (`WorldRenderer`) and
 * OpenGL ES (`GlesWorldRenderer`).
 */
object SharedSceneDiagnostics {

    fun buildSnapshot(
        session: ViewerSession,
        drawn: Map<Long, DiagnosticDrawnRecord>,
        pose: CameraPose,
        fov: Float,
        cameraModeLabel: String,
        drawDist: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        lodFactor: Float,
        particlesCount: Int,
        lightsCount: Int,
        skyEnabled: Boolean,
        cloudsActive: Boolean,
        starsActive: Boolean,
        terrainActive: Boolean,
        waterActive: Boolean,
        materialStatuses: List<MaterialCompileRecord>,
        waterHiddenLocalIds: Set<Long>,
        isJellyDolled: (Long) -> Boolean,
        peekResidentTexture: (UUID) -> DiagnosticTextureInfo?,
        textureFetcher: TextureFetcher,
        meshes: MeshFetcher,
        sculpts: SculptFetcher,
        includeMeshIntegrityCheck: Boolean,
        includeAllRegionObjects: Boolean,
        extraFaceBuilder: ((SimObject, DiagnosticDrawnRecord?, Boolean) -> List<DrawnFaceDiagnostics>)? = null,
        pipelineTelemetry: RenderPipelineTelemetry? = null,
    ): SceneDiagnosticsSnapshot {
        val all = session.scene.snapshot()
        val byId = HashMap<Long, SimObject>(all.size)
        for (o in all) byId[o.localId] = o
        val region = session.region.value
        val fwd = (pose.center - pose.eye).normalized(1e-5f, Vec3(1f, 0f, 0f))
        val maxDistSq = drawDist * drawDist
        val isMouselook = cameraModeLabel.equals("Mouselook", ignoreCase = true)

        val results = ArrayList<SceneObjectDiagnostics>(drawn.size + 32)
        val seenIds = HashSet<Long>(drawn.size + 32)
        var avatarsCount = 0
        var attachmentsCount = 0

        for ((localId, d) in drawn) {
            val o = byId[localId] ?: continue
            seenIds += localId
            val attachRoot = if (o.isAvatar) null else session.scene.attachmentRoot(o)
            val ownerAv = attachRoot?.let { byId[it.parentId]?.takeIf { av -> av.isAvatar } }
            if (o.isAvatar) avatarsCount++
            if (attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)) attachmentsCount++

            results += buildObjectDiagnostics(
                session = session,
                o = o,
                d = d,
                pose = pose,
                fwd = fwd,
                fov = fov,
                culler = culler,
                selfLocalId = selfLocalId,
                attachRoot = attachRoot,
                ownerAvatar = ownerAv,
                renderState = "DRAWN",
                worldCenter = d.worldCenterPos,
                worldRot = d.worldCenterRot,
                scale = d.appliedScale,
                halfExtents = d.worldHalfExtents,
                lodFactor = lodFactor,
                waterHiddenLocalIds = waterHiddenLocalIds,
                peekResidentTexture = peekResidentTexture,
                textureFetcher = textureFetcher,
                meshes = meshes,
                sculpts = sculpts,
                includeMeshCheck = includeMeshIntegrityCheck,
                includeAllFaces = includeAllRegionObjects,
                extraFaceBuilder = extraFaceBuilder,
            )
        }

        for (o in all) {
            if (o.localId in seenIds) continue
            val attachRoot = if (o.isAvatar) null else session.scene.attachmentRoot(o)
            if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint) && !includeAllRegionObjects) continue
            val ownerAv = attachRoot?.let { byId[it.parentId]?.takeIf { av -> av.isAvatar } }
            if (o.isAvatar) avatarsCount++
            if (attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)) attachmentsCount++

            val wt = if (ownerAv != null) session.scene.worldTransform(ownerAv) else session.scene.worldTransform(o)
            val center = wt?.first ?: o.position
            val rot = wt?.second ?: o.rotation
            val scale = Vec3(abs(o.scale.x).coerceAtLeast(0.05f), abs(o.scale.y).coerceAtLeast(0.05f), abs(o.scale.z).coerceAtLeast(0.05f))
            val halfExtents = if (o.isAvatar) Vec3(0.45f, 0.45f, (scale.z * 0.55f).coerceAtLeast(0.85f)) else Vec3(scale.x * 0.5f, scale.y * 0.5f, scale.z * 0.5f)
            val dx = center.x - pose.eye.x
            val dy = center.y - pose.eye.y
            val dz = center.z - pose.eye.z
            val d2 = dx * dx + dy * dy + dz * dz
            val radius = halfExtents.length().coerceAtLeast(0.5f)
            val inFrustum = d2 <= 64f || (culler?.intersectsSphere(center, radius) != false)
            if (!includeAllRegionObjects && d2 > maxDistSq && !inFrustum) continue

            val isMeshObj = o.sculpt?.kind == SculptKind.MESH
            val isSculptObj = o.sculpt?.kind == SculptKind.SCULPT
            val isSelfAv = o.isAvatar && o.localId == selfLocalId
            val isSelfAtt = ownerAv?.localId == selfLocalId
            val filterAllows = filter.shouldDrawObject(
                localId = o.localId,
                isAvatar = o.isAvatar,
                isSelfAvatar = isSelfAv,
                isAttachment = attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint),
                isSelfAttachment = isSelfAtt,
                isMesh = isMeshObj,
                isSculpt = isSculptObj,
                isPrim = !o.isAvatar && !isMeshObj && !isSculptObj,
                isMouselook = isMouselook,
            )
            val renderState = when {
                attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint) -> "HUD_ATTACHMENT"
                o.localId in waterHiddenLocalIds -> "WATER_PRIM"
                o.localId in filter.hiddenLocalIds -> "HIDDEN_BY_DIAG"
                filter.isolatedLocalId != null && filter.isolatedLocalId != o.localId -> "ISOLATED_OTHER"
                !filterAllows -> "FILTERED_LAYER"
                ownerAv != null && isJellyDolled(ownerAv.localId) -> "JELLYDOLL_SKIPPED"
                isMeshObj && meshes.failure(o.sculpt!!.assetId) != null -> "MESH_FAILED"
                isMeshObj && meshes.peek(o.sculpt!!.assetId, MeshLod.selectLodName(sqrt(d2), radius, lodFactor)) == null -> "MESH_PENDING"
                isSculptObj && sculpts.failure(o.sculpt!!.assetId) != null -> "SCULPT_FAILED"
                isSculptObj && sculpts.peek(o.sculpt!!.assetId) == null -> "SCULPT_PENDING"
                o.particles != null -> "PARTICLE_EMITTER"
                !inFrustum -> "FRUSTUM_CULLED"
                d2 > maxDistSq -> "BEYOND_DRAW_DISTANCE"
                else -> "NOT_DRAWN_BUDGET"
            }

            results += buildObjectDiagnostics(
                session = session,
                o = o,
                d = null,
                pose = pose,
                fwd = fwd,
                fov = fov,
                culler = culler,
                selfLocalId = selfLocalId,
                attachRoot = attachRoot,
                ownerAvatar = ownerAv,
                renderState = renderState,
                worldCenter = center,
                worldRot = rot,
                scale = scale,
                halfExtents = halfExtents,
                lodFactor = lodFactor,
                waterHiddenLocalIds = waterHiddenLocalIds,
                peekResidentTexture = peekResidentTexture,
                textureFetcher = textureFetcher,
                meshes = meshes,
                sculpts = sculpts,
                includeMeshCheck = includeMeshIntegrityCheck,
                includeAllFaces = includeAllRegionObjects,
                extraFaceBuilder = extraFaceBuilder,
            )
        }

        results.sortWith(
            compareByDescending<SceneObjectDiagnostics> { it.suspectScore }
                .thenByDescending { it.screenFillPercent }
                .thenBy { it.distanceMeters },
        )

        val missingNameCap = if (includeAllRegionObjects) 500 else 100
        val missingNameRequests = results
            .asSequence()
            .filter { it.rawSimName == null }
            .mapNotNull { diag ->
                val obj = byId[diag.localId] ?: return@mapNotNull null
                if (obj.isAvatar && obj.fullId == null) null else (diag.localId to obj.fullId)
            }
            .distinctBy { it.first }
            .take(missingNameCap)
            .toList()

        return SceneDiagnosticsSnapshot(
            timestampMs = System.currentTimeMillis(),
            regionName = region?.name ?: "Unknown Region",
            cameraEye = pose.eye,
            cameraLookAt = pose.center,
            cameraMode = cameraModeLabel,
            fovDegrees = fov,
            drawDistanceMeters = drawDist,
            waterHeight = region?.waterHeight ?: 20f,
            filter = filter,
            drawnCount = drawn.size,
            inSightTotalCount = results.size,
            regionObjectCount = all.size,
            avatarsCount = avatarsCount,
            attachmentsCount = attachmentsCount,
            particlesCount = particlesCount,
            lightsCount = lightsCount,
            skyEnabled = skyEnabled,
            cloudsActive = cloudsActive,
            starsActive = starsActive,
            terrainActive = terrainActive,
            waterActive = waterActive,
            materialStatuses = materialStatuses,
            objects = results,
            missingNameRequests = missingNameRequests,
            pipelineTelemetry = pipelineTelemetry,
        )
    }

    fun buildDiagnosticRayTargets(
        session: ViewerSession,
        drawn: Map<Long, DiagnosticDrawnRecord>,
        pose: CameraPose,
        fov: Float,
        culler: FrustumCuller?,
        selfLocalId: Long?,
        lodFactor: Float,
        waterHiddenLocalIds: Set<Long>,
        peekResidentTexture: (UUID) -> DiagnosticTextureInfo?,
        textureFetcher: TextureFetcher,
        meshes: MeshFetcher,
        sculpts: SculptFetcher,
        extraFaceBuilder: ((SimObject, DiagnosticDrawnRecord?, Boolean) -> List<DrawnFaceDiagnostics>)? = null,
    ): List<SharedPendingRayTarget> {
        val all = session.scene.snapshot()
        val byId = HashMap<Long, SimObject>(all.size)
        for (o in all) byId[o.localId] = o
        val fwd = (pose.center - pose.eye).normalized(1e-5f, Vec3(1f, 0f, 0f))
        val targets = ArrayList<SharedPendingRayTarget>(drawn.size)
        for ((localId, d) in drawn) {
            val o = byId[localId] ?: continue
            val attachRoot = if (o.isAvatar) null else session.scene.attachmentRoot(o)
            val ownerAv = attachRoot?.let { byId[it.parentId]?.takeIf { av -> av.isAvatar } }
            val diag = buildObjectDiagnostics(
                session = session,
                o = o,
                d = d,
                pose = pose,
                fwd = fwd,
                fov = fov,
                culler = culler,
                selfLocalId = selfLocalId,
                attachRoot = attachRoot,
                ownerAvatar = ownerAv,
                renderState = "DRAWN",
                worldCenter = d.worldCenterPos,
                worldRot = d.worldCenterRot,
                scale = d.appliedScale,
                halfExtents = d.worldHalfExtents,
                lodFactor = lodFactor,
                waterHiddenLocalIds = waterHiddenLocalIds,
                peekResidentTexture = peekResidentTexture,
                textureFetcher = textureFetcher,
                meshes = meshes,
                sculpts = sculpts,
                includeMeshCheck = true,
                includeAllFaces = false,
                extraFaceBuilder = extraFaceBuilder,
            )
            val dist = (d.worldCenterPos - pose.eye).length()
            val canHydrate = !o.isAvatar && d.skinningMode != "GPU" && d.skinningMode != "GLES_GPU" &&
                d.skinningMode != "CPU" && d.skinningMode != "GLES_CPU"
            targets += SharedPendingRayTarget(
                entity = RayTestableEntity(
                    diagnostics = diag,
                    worldCenter = d.worldCenterPos,
                    worldRot = d.worldCenterRot,
                    scale = d.appliedScale,
                    boundingHalfExtents = d.worldHalfExtents,
                    faces = null,
                ),
                simObject = if (canHydrate) o else null,
                distanceMeters = dist,
            )
        }
        return targets
    }

    /** Project nearby avatars and interactive world prims to screen-space TalkBack virtual nodes. */
    fun buildVirtualAccessibilityNodes(
        session: ViewerSession,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        selfLocalId: Long?,
        width: Int,
        height: Int,
        maxNodes: Int = 24,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
    ): List<VirtualWorldNode> {
        val vpWidth = viewportWidth.coerceAtMost(width - viewportOffsetX).coerceAtLeast(0)
        if (width <= 0 || height <= 0 || vpWidth <= 0) return emptyList()
        val aspect = vpWidth.toFloat() / height.coerceAtLeast(1).toFloat()
        val viewM = FloatArray(16)
        val projM = FloatArray(16)
        val vpM = FloatArray(16)
        Matrix.setLookAtM(
            viewM, 0,
            pose.eye.x, pose.eye.y, pose.eye.z,
            pose.center.x, pose.center.y, pose.center.z,
            pose.up.x, pose.up.y, pose.up.z,
        )
        Matrix.perspectiveM(projM, 0, fovDegrees, aspect, nearPlane, farPlane)
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)

        val nodes = ArrayList<Pair<Float, VirtualWorldNode>>()
        val pt = FloatArray(4)
        val out = FloatArray(4)
        val minBoundX = viewportOffsetX.coerceIn(0, width - 1)
        val maxBoundX = (viewportOffsetX + vpWidth).coerceIn(minBoundX + 1, width)
        for (o in session.scene.snapshot()) {
            if (o.localId == selfLocalId) continue
            val attachRoot = if (o.isAvatar) null else session.scene.attachmentRoot(o)
            if (attachRoot != null) continue
            val wt = session.scene.worldTransform(o) ?: continue
            val dx = wt.first.x - pose.eye.x
            val dy = wt.first.y - pose.eye.y
            val dz = wt.first.z - pose.eye.z
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq > 40f * 40f) continue

            val label = if (o.isAvatar) {
                o.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() } ?: "Resident"
            } else {
                val props = session.objectPropertiesFor(o.localId, o.fullId)
                val name = props?.name?.takeIf { it.isNotBlank() } ?: o.text?.trim()?.takeIf { it.isNotBlank() }
                val interactive = (o.updateFlags and 0x00000084L) != 0L // FLAG_SCRIPTED | FLAG_HANDLE_TOUCH
                if (name == null && !interactive) continue
                name ?: "Interactive object"
            }

            pt[0] = wt.first.x
            pt[1] = wt.first.y
            pt[2] = wt.first.z + if (o.isAvatar) 0.5f else 0f
            pt[3] = 1f
            Matrix.multiplyMV(out, 0, vpM, 0, pt, 0)
            if (out[3] <= 0.1f) continue
            val ndcX = out[0] / out[3]
            val ndcY = out[1] / out[3]
            if (ndcX < -1.05f || ndcX > 1.05f || ndcY < -1.05f || ndcY > 1.05f) continue

            val sx = viewportOffsetX + (ndcX + 1f) * 0.5f * vpWidth
            val sy = (1f - ndcY) * 0.5f * height
            val half = ((if (o.isAvatar) 44 else 36) / sqrt(distSq).coerceAtLeast(2f) * 3f).roundToInt().coerceIn(24, 72)
            val rect = Rect(
                (sx.roundToInt() - half).coerceIn(minBoundX, maxBoundX - 1),
                (sy.roundToInt() - half).coerceIn(0, height - 1),
                (sx.roundToInt() + half).coerceIn(minBoundX + 1, maxBoundX),
                (sy.roundToInt() + half).coerceIn(1, height),
            )
            if (rect.width() < 8 || rect.height() < 8) continue
            nodes += distSq to VirtualWorldNode(
                virtualId = WorldSurfaceView.sceneVirtualId(o.localId),
                boundsInParent = rect,
                label = label,
                roleDescription = if (o.isAvatar) "Avatar" else "3D Object",
                isHudPrim = false,
                localId = o.localId,
                centerXPx = sx,
                centerYPx = sy,
                hitPriority = -sqrt(distSq),
            )
        }
        return nodes.sortedBy { it.first }.take(maxNodes).map { it.second }
    }

    private fun buildObjectDiagnostics(
        session: ViewerSession,
        o: SimObject,
        d: DiagnosticDrawnRecord?,
        pose: CameraPose,
        fwd: Vec3,
        fov: Float,
        culler: FrustumCuller?,
        selfLocalId: Long?,
        attachRoot: SimObject?,
        ownerAvatar: SimObject?,
        renderState: String,
        worldCenter: Vec3,
        worldRot: Quat,
        scale: Vec3,
        halfExtents: Vec3,
        lodFactor: Float,
        waterHiddenLocalIds: Set<Long>,
        peekResidentTexture: (UUID) -> DiagnosticTextureInfo?,
        textureFetcher: TextureFetcher,
        meshes: MeshFetcher,
        sculpts: SculptFetcher,
        includeMeshCheck: Boolean,
        includeAllFaces: Boolean,
        extraFaceBuilder: ((SimObject, DiagnosticDrawnRecord?, Boolean) -> List<DrawnFaceDiagnostics>)?,
    ): SceneObjectDiagnostics {
        val radius = halfExtents.length().coerceAtLeast(0.05f)
        val coverage = SceneDiagnosticsAnalyzer.estimateScreenCoverage(pose.eye, fwd, fov, worldCenter, radius, halfExtents, worldRot)
        val inFrustum = coverage.cameraInsideBounds || (culler?.intersectsSphere(worldCenter, radius.coerceAtLeast(1f)) != false)
        val isSelfAv = o.isAvatar && o.localId == selfLocalId
        val isBodyAtt = attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)
        val isSelfAtt = isBodyAtt && ownerAvatar?.localId == selfLocalId
        val category = when {
            o.isAvatar -> if (isSelfAv) SceneObjectCategory.SELF_AVATAR else SceneObjectCategory.OTHER_AVATAR
            o.localId in waterHiddenLocalIds -> SceneObjectCategory.WATER_PRIM
            attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint) -> SceneObjectCategory.SELF_ATTACHMENT
            isBodyAtt -> if (isSelfAtt) SceneObjectCategory.SELF_ATTACHMENT else SceneObjectCategory.OTHER_ATTACHMENT
            d == null && o.particles != null && o.sculpt == null -> SceneObjectCategory.PARTICLE_EMITTER
            o.sculpt?.kind == SculptKind.SCULPT -> SceneObjectCategory.WORLD_SCULPT
            o.sculpt?.kind == SculptKind.MESH -> SceneObjectCategory.WORLD_MESH
            else -> SceneObjectCategory.WORLD_PRIM
        }
        val attName = d?.attachmentPointName ?: attachRoot?.let { AttachmentPoint.of(it.attachmentPoint)?.name }
        val geomKind = d?.geometryKind ?: when {
            o.isAvatar -> "AvatarBody"
            o.sculpt?.kind == SculptKind.MESH -> "LLMesh"
            o.sculpt != null -> "Sculpt"
            else -> "Prim"
        }
        val assetStr = d?.meshAssetId ?: o.sculpt?.assetId?.toString()
        val lodStr = d?.meshLod ?: if (o.sculpt?.kind == SculptKind.MESH) {
            MeshLod.selectLodName(coverage.distanceMeters, (0.5f * o.scale.length()).coerceAtLeast(0.05f), lodFactor)
        } else null
        val skinningMode = d?.skinningMode ?: if (o.isAvatar) "AvatarCPU" else "Static"

        val props = session.objectPropertiesFor(o.localId, o.fullId)
        val known = o.fullId?.let { session.knownName(it) }?.trim()?.takeIf { it.isNotEmpty() }
        val rawSimName = props?.name?.trim()?.takeIf { it.isNotEmpty() } ?: known
        val ownerName = ownerAvatar?.fullId?.let { session.knownName(it) }?.trim()?.takeIf { it.isNotEmpty() }
            ?: o.ownerId?.let { session.knownName(it) }?.trim()?.takeIf { it.isNotEmpty() }
        val displayName = SceneDiagnosticsAnalyzer.buildAutoDisplayName(
            localId = o.localId,
            rawSimName = rawSimName,
            hoverText = o.text,
            category = category,
            attachmentPointName = attName,
            ownerName = ownerName,
            geometryKind = geomKind,
            params = o.params,
        )

        var meshAnomalySummary: String? = null
        if (includeMeshCheck && (includeAllFaces || coverage.cameraInsideBounds || coverage.screenFillPercent >= 5f || coverage.distanceMeters <= 25f || isSelfAv || isSelfAtt)) {
            val s = o.sculpt
            if (s != null && s.kind == SculptKind.MESH) {
                meshes.peek(s.assetId, lodStr ?: "high_lod")?.let { decoded ->
                    val report = MeshAssetDiagnostics.analyzeDecodedMesh(s.assetId.toString(), displayName, decoded, o.localId, o.scale, o.textures)
                    if (!report.isHealthy) meshAnomalySummary = report.summaryMessage
                }
            } else if (s != null && s.kind == SculptKind.SCULPT) {
                sculpts.peek(s.assetId)?.let { img ->
                    val face = Sculpt.build(img, s.type)
                    val report = MeshAssetDiagnostics.analyzeAsset(
                        assetId = s.assetId.toString(),
                        name = displayName,
                        sourceKind = MeshAssetSourceKind.SCULPT,
                        lod = "${img.width}x${img.height}",
                        faces = listOf(face),
                        localId = o.localId,
                        objectScale = o.scale,
                        textures = o.textures,
                        sculptType = s.type,
                    )
                    if (!report.isHealthy) meshAnomalySummary = report.summaryMessage
                }
            }
        }

        val facesDiag = if (extraFaceBuilder != null) {
            extraFaceBuilder(o, d, includeAllFaces)
        } else {
            buildDefaultFacesDiag(o, d, peekResidentTexture, textureFetcher)
        }

        val (classifiedLabels, classifiedScore) = SceneDiagnosticsAnalyzer.classifyLabels(
            category = category,
            renderState = renderState,
            scale = scale,
            boundingRadius = radius,
            coverage = coverage,
            rawSimName = rawSimName,
            skinningMode = skinningMode,
            geometryKind = geomKind,
            meshAnomalySummary = meshAnomalySummary,
            faces = facesDiag,
            pcode = o.pcode,
        )
        val finalLabels = if (o.particles != null && SceneDiagnosticLabel.PARTICLE_EMITTER !in classifiedLabels) {
            (classifiedLabels + SceneDiagnosticLabel.PARTICLE_EMITTER)
                .sortedWith(compareByDescending<SceneDiagnosticLabel> { it.isSuspect }.thenByDescending { it.weight })
        } else {
            classifiedLabels
        }
        val finalScore = if (finalLabels.size > classifiedLabels.size) {
            classifiedScore + SceneDiagnosticLabel.PARTICLE_EMITTER.weight
        } else {
            classifiedScore
        }

        return SceneObjectDiagnostics(
            localId = o.localId,
            fullId = o.fullId?.toString(),
            displayName = displayName,
            rawSimName = rawSimName,
            hoverText = o.text,
            category = category,
            renderState = renderState,
            ownerAvatarId = ownerAvatar?.localId ?: o.parentId.takeIf { it != 0L },
            ownerName = ownerName,
            attachmentPointName = attName,
            worldPos = worldCenter,
            worldRot = worldRot,
            scale = scale,
            boundingRadius = radius,
            distanceMeters = coverage.distanceMeters,
            screenFillPercent = coverage.screenFillPercent,
            inFrustum = inFrustum,
            cameraInsideBounds = coverage.cameraInsideBounds,
            geometryKind = geomKind,
            assetId = assetStr,
            lod = lodStr,
            skinningMode = skinningMode,
            meshAnomalySummary = meshAnomalySummary,
            labels = finalLabels,
            suspectScore = finalScore,
            faces = facesDiag,
        )
    }

    private fun buildDefaultFacesDiag(
        o: SimObject,
        d: DiagnosticDrawnRecord?,
        peekResidentTexture: (UUID) -> DiagnosticTextureInfo?,
        textureFetcher: TextureFetcher,
    ): List<DrawnFaceDiagnostics> {
        if (d == null) return emptyList()
        val out = ArrayList<DrawnFaceDiagnostics>(d.faces.size)
        for (f in d.faces) {
            val app = f.appearance ?: o.textures?.face(f.faceIndex)
            val texId = f.textureId ?: (if (app?.hasTexture == true) app.textureId else null)
            val resident = texId?.let(peekResidentTexture)
            val isInv = AvatarTextureSlots.isInvisibleTexture(texId)
            val texState = when {
                texId == null -> "none"
                isInv -> "invisible_uuid"
                resident == null -> if (textureFetcher.failure(texId) != null) "failed" else "pending"
                resident.isPreviewMip -> "preview_mip"
                resident.isFullyTransparent -> "loaded_fully_transparent"
                else -> "resident"
            }
            val rgba = app?.color ?: floatArrayOf(1f, 1f, 1f, 1f)
            out += DrawnFaceDiagnostics(
                faceIndex = f.faceIndex,
                shaderPath = f.shaderPath,
                hidden = f.hidden,
                colorR = rgba.getOrElse(0) { 1f },
                colorG = rgba.getOrElse(1) { 1f },
                colorB = rgba.getOrElse(2) { 1f },
                alpha = f.alpha,
                fullbright = app?.fullbright == true,
                glow = app?.glow ?: 0f,
                repeatU = app?.repeatU ?: 1f,
                repeatV = app?.repeatV ?: 1f,
                textureId = texId?.toString(),
                textureState = texState,
                isBom = f.isBom,
                pbrAlphaMode = f.pbrAlphaMode,
                isInvisibleTexUuid = isInv,
            )
        }
        return out
    }
}

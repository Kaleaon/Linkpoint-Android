package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.RenderableManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.sqrt

/**
 * Manages live skeletal poses (with `.anim` keyframe blending + VisualParams shape morphs),
 * BoM classic-slot auto-hiding, attachment bone placement, Animesh rigged objects,
 * Avatar Complexity (ARC) JellyDoll evaluation, and in-place CPU vertex skinning.
 */
internal class AvatarRenderer(
    private val engine: Engine,
    private val animFetcher: AnimFetcher? = null,
) {
    internal class AvatarState(
        val localId: Long,
        var fullId: UUID?,
        var lastPos: Vec3,
        var speedMps: Float = 0f,
        var phaseSeconds: Float = 0f,
        var motion: AvatarMotionPose = AvatarMotionPose.STAND,
        var pose: AvatarPose,
        var hiddenClassicSlots: Set<Int> = emptySet(),
        var poseRevision: Long = 0L,
        var lastSkinNanos: Long = 0L,
        val animPlayer: AnimationPlayer = AnimationPlayer(),
        var cachedParamsHash: Int = 0,
        var shapeMorph: AvatarShapeMorph = AvatarShapeMorph.IDENTITY,
        var complexity: AvatarComplexityReport? = null,
        var jellyDolled: Boolean = false,
    )

    internal class AnimeshState(
        val localId: Long,
        var phaseSeconds: Float = 0f,
        var pose: AvatarPose,
        var poseRevision: Long = 0L,
        var lastSkinNanos: Long = 0L,
    )

    private val states = HashMap<Long, AvatarState>()
    private val animeshStates = HashMap<Long, AnimeshState>()

    @Volatile var maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY
    @Volatile var avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap()

    /** Update skeletal poses, `.anim` clips, shape morphs, ARC JellyDoll state, and BoM visibility. */
    fun updatePoses(
        all: List<SimObject>,
        scene: SceneStore,
        dt: Float,
        nowNanos: Long,
        ownAvatarId: UUID? = null,
        cameraPos: Vec3? = null,
        readyAttachmentIds: Set<Long>? = null,
    ) {
        val seen = HashSet<Long>()
        val seenAnimesh = HashSet<Long>()
        val bodyAttachments = HashMap<Long, ArrayList<SimObject>>()
        for (o in all) {
            if (o.isAvatar) continue
            val attachRoot = scene.attachmentRoot(o)
            if (attachRoot != null) {
                if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
                val avatar = scene.get(attachRoot.parentId) ?: continue
                if (!avatar.isAvatar) continue
                bodyAttachments.getOrPut(avatar.localId) { ArrayList() }.add(o)
            } else if (o.isAnimesh && o.sculpt?.kind == SculptKind.MESH) {
                seenAnimesh += o.localId
                val st = animeshStates[o.localId]
                if (st == null) {
                    animeshStates[o.localId] = AnimeshState(
                        localId = o.localId,
                        pose = AvatarRig.computePose(avatarScaleZ = o.scale.z.coerceIn(0.5f, 3.0f), motion = AvatarMotionPose.STAND),
                        poseRevision = 1L,
                        lastSkinNanos = nowNanos,
                    )
                } else {
                    st.phaseSeconds += dt
                    if (nowNanos - st.lastSkinNanos >= IDLE_SKIN_INTERVAL_NS) {
                        st.pose = AvatarRig.computePose(
                            avatarScaleZ = o.scale.z.coerceIn(0.5f, 3.0f),
                            motion = AvatarMotionPose.STAND,
                            phaseSeconds = st.phaseSeconds,
                        )
                        st.poseRevision++
                        st.lastSkinNanos = nowNanos
                    }
                }
            }
        }

        for (o in all) {
            if (!o.isAvatar) continue
            seen += o.localId
            val wt = scene.worldTransform(o) ?: continue
            val pos = wt.first
            val appState = scene.avatarAppearance(o.fullId)
            val attachments = bodyAttachments[o.localId].orEmpty()
            val hidden = AvatarAppearanceResolver.hiddenClassicSlots(attachments, readyAttachmentIds = readyAttachmentIds)

            // Evaluate ARC complexity and JellyDoll state (never JellyDoll our own avatar).
            val isSelf = ownAvatarId != null && o.fullId == ownAvatarId
            val override = o.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
            val report = AvatarComplexity.evaluate(
                avatar = o,
                bodyAttachments = attachments,
                maxComplexity = maxAvatarComplexity,
                isSelf = isSelf,
                override = override,
            )

            val existing = states[o.localId]
            if (existing == null) {
                val rawMotion = AvatarAnimations.classify(appState?.animations.orEmpty(), 0f)
                val motion = resolveSeatedMotion(o, rawMotion)
                val vpBytes = appState?.visualParams ?: ByteArray(0)
                val morph = VisualParams.decode(vpBytes)
                val player = AnimationPlayer()
                val blended = stepAnimations(
                    player,
                    appState?.animations.orEmpty(),
                    0f,
                    baseRotations = AvatarRig.proceduralLocalRotations(motion, 0f),
                )
                val pose = AvatarRig.computePose(
                    avatarScaleZ = o.scale.z,
                    hoverZ = appState?.hoverHeight?.z ?: 0f,
                    motion = motion,
                    phaseSeconds = 0f,
                    blendedPose = blended,
                    shapeMorph = morph,
                )
                states[o.localId] = AvatarState(
                    localId = o.localId,
                    fullId = o.fullId,
                    lastPos = pos,
                    motion = motion,
                    pose = pose,
                    hiddenClassicSlots = hidden,
                    poseRevision = 1L,
                    lastSkinNanos = nowNanos,
                    animPlayer = player,
                    cachedParamsHash = vpBytes.contentHashCode(),
                    shapeMorph = morph,
                    complexity = report,
                    jellyDolled = report.isJellyDoll,
                )
            } else {
                existing.fullId = o.fullId
                existing.complexity = report
                existing.jellyDolled = report.isJellyDoll
                val dx = pos.x - existing.lastPos.x
                val dy = pos.y - existing.lastPos.y
                val instantSpeed = if (dt > 1e-4f) sqrt(dx * dx + dy * dy) / dt else 0f
                existing.speedMps = existing.speedMps * 0.78f + instantSpeed.coerceAtMost(12f) * 0.22f
                existing.lastPos = pos
                existing.hiddenClassicSlots = hidden

                // Refresh VisualParams shape morph only when visualParams bytes change.
                val vpBytes = appState?.visualParams ?: ByteArray(0)
                val vpHash = vpBytes.contentHashCode()
                var morphChanged = false
                if (vpHash != existing.cachedParamsHash) {
                    existing.cachedParamsHash = vpHash
                    existing.shapeMorph = VisualParams.decode(vpBytes)
                    morphChanged = true
                }

                val rawMotion = AvatarAnimations.classify(appState?.animations.orEmpty(), existing.speedMps)
                val motion = resolveSeatedMotion(o, rawMotion)
                val motionChanged = motion != existing.motion
                existing.motion = motion
                existing.phaseSeconds += dt

                // Distance-adaptive skinning cadence to keep mobile thermals smooth in crowded sims.
                val camDistSq = if (cameraPos != null) {
                    val cx = pos.x - cameraPos.x; val cy = pos.y - cameraPos.y; val cz = pos.z - cameraPos.z
                    cx * cx + cy * cy + cz * cz
                } else 0f
                val baseCadence = if (motion == AvatarMotionPose.STAND) IDLE_SKIN_INTERVAL_NS else ACTIVE_SKIN_INTERVAL_NS
                val cadence = when {
                    camDistSq > 32f * 32f -> baseCadence * 3L
                    camDistSq > 16f * 16f -> baseCadence * 2L
                    else -> baseCadence
                }

                if (motionChanged || morphChanged || nowNanos - existing.lastSkinNanos >= cadence) {
                    val blended = stepAnimations(
                        existing.animPlayer,
                        appState?.animations.orEmpty(),
                        existing.phaseSeconds,
                        baseRotations = AvatarRig.proceduralLocalRotations(motion, existing.phaseSeconds),
                    )
                    existing.pose = AvatarRig.computePose(
                        avatarScaleZ = o.scale.z,
                        hoverZ = appState?.hoverHeight?.z ?: 0f,
                        motion = motion,
                        phaseSeconds = existing.phaseSeconds,
                        blendedPose = blended,
                        shapeMorph = existing.shapeMorph,
                    )
                    existing.poseRevision++
                    existing.lastSkinNanos = nowNanos
                }
            }
        }

        states.keys.retainAll(seen)
        animeshStates.keys.retainAll(seenAnimesh)
    }

    private fun stepAnimations(
        player: AnimationPlayer,
        animIds: List<UUID>,
        nowSec: Float,
        baseRotations: Map<String, Quat> = emptyMap(),
    ): BlendedPose? {
        val fetcher = animFetcher ?: return null
        player.syncActive(animIds, nowSec)
        if (player.trackIds().isEmpty()) return null
        val clips = HashMap<UUID, KeyframeAnim>(animIds.size)
        for (id in player.trackIds()) {
            fetcher.request(id)
            fetcher.peek(id)?.let { clips[id] = it }
        }
        if (clips.isEmpty()) return null
        val pose = player.evaluate(nowSec, baseRotations = baseRotations) { clips[it] }
        return if (pose.rotations.isEmpty() && pose.positions.isEmpty()) null else pose
    }

    fun stateFor(avatarLocalId: Long): AvatarState? = states[avatarLocalId]
    fun poseFor(avatarLocalId: Long): AvatarPose? = states[avatarLocalId]?.pose
    fun isJellyDolled(avatarLocalId: Long): Boolean = states[avatarLocalId]?.jellyDolled == true
    fun jellyDollCount(): Int = states.values.count { it.jellyDolled }
    fun complexityReportFor(avatarFullId: UUID): AvatarComplexityReport? =
        states.values.firstOrNull { it.fullId == avatarFullId }?.complexity

    fun isClassicSlotHidden(avatarLocalId: Long, bakedSlot: Int): Boolean {
        val st = states[avatarLocalId] ?: return false
        // JellyDoll impostor always shows the full solid silhouette body regardless of alpha layers.
        if (st.jellyDolled) return false
        return st.hiddenClassicSlots.contains(bakedSlot)
    }

    /**
     * Recompute BoM hidden classic body slots against the currently drawn attachments and
     * return the localIds of avatars whose hidden-slot mask changed.
     */
    fun refreshHiddenClassicSlots(
        all: List<SimObject>,
        scene: SceneStore,
        readyAttachmentIds: Set<Long>,
    ): Set<Long> {
        val bodyAttachments = HashMap<Long, ArrayList<SimObject>>()
        for (o in all) {
            if (o.isAvatar) continue
            val attachRoot = scene.attachmentRoot(o) ?: continue
            if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
            val avatar = scene.get(attachRoot.parentId) ?: continue
            if (!avatar.isAvatar) continue
            bodyAttachments.getOrPut(avatar.localId) { ArrayList() }.add(o)
        }
        val changed = HashSet<Long>()
        for ((avatarLocalId, st) in states) {
            val next = AvatarAppearanceResolver.hiddenClassicSlots(
                bodyAttachments[avatarLocalId].orEmpty(),
                readyAttachmentIds = readyAttachmentIds,
            )
            if (next != st.hiddenClassicSlots) {
                st.hiddenClassicSlots = next
                changed += avatarLocalId
            }
        }
        return changed
    }

    /** Upload a freshly skinned system avatar body for [avatarLocalId]. Caller owns the returned [GpuFace]s. */
    fun buildAvatarBodyFaces(avatarLocalId: Long, fallbackScaleZ: Float): List<GpuFace> {
        val pose = states[avatarLocalId]?.pose ?: AvatarRig.computePose(fallbackScaleZ)
        return AvatarBodyMesh.skinFor(pose).map { Geometry.upload(engine, it) }
    }

    /** Upload a freshly skinned rigged mesh attachment for [avatarLocalId]. Caller owns the returned [GpuFace]s. */
    fun buildRiggedAttachmentFaces(avatarLocalId: Long, decoded: LlMesh.Decoded, fallbackScaleZ: Float): List<GpuFace>? {
        val skin = decoded.skin ?: return null
        val pose = states[avatarLocalId]?.pose ?: AvatarRig.computePose(fallbackScaleZ)
        val pal = MeshSkinner.palette(skin, pose)
        return decoded.faces.map { face ->
            Geometry.upload(engine, MeshSkinner.skinFace(face, skin, pose, pal))
        }
    }

    /** Upload static bind-pose rigged faces with GPU bone indices + weights for hardware vertex skinning. */
    fun buildGpuSkinnedFaces(decoded: LlMesh.Decoded): List<GpuFace>? {
        val skin = decoded.skin ?: return null
        val boneCount = skin.jointNames.size
        if (boneCount !in 1..255) return null
        val maxIdx = boneCount - 1
        return decoded.faces.map { face -> Geometry.uploadRigged(engine, face, maxIdx) }
    }

    /** Push initial GPU bone palette onto a freshly built GPU-skinned entity so frame 0 renders posed. */
    fun uploadInitialBones(
        ownerAvatarLocalId: Long?,
        objectLocalId: Long,
        isAnimesh: Boolean,
        fallbackScaleZ: Float,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val skin = drawn.riggedDecoded?.skin ?: return
        val pose = when {
            isAnimesh -> animeshStates[objectLocalId]?.pose ?: AvatarRig.computePose(fallbackScaleZ.coerceIn(0.5f, 3f))
            ownerAvatarLocalId != null -> states[ownerAvatarLocalId]?.pose ?: AvatarRig.computePose(fallbackScaleZ)
            else -> AvatarRig.computePose(fallbackScaleZ)
        }
        uploadBonePalette(skin, pose, drawn, rm)
    }

    private fun uploadBonePalette(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val boneCount = drawn.boneCount
        if (boneCount <= 0) return
        val ri = rm.getInstance(drawn.entity)
        if (ri == 0) return
        val pal = MeshSkinner.palette(skin, pose)
        val scratch = drawn.boneScratch?.takeIf { it.size >= boneCount * 16 }
            ?: FloatArray(boneCount * 16).also { drawn.boneScratch = it }
        MeshSkinner.flattenPalette(pal, scratch)
        val buf = drawn.boneBuffer?.takeIf { it.capacity() >= boneCount * 64 }
            ?: ByteBuffer.allocateDirect(boneCount * 64).order(ByteOrder.nativeOrder()).also { drawn.boneBuffer = it }
        buf.clear()
        buf.asFloatBuffer().put(scratch, 0, boneCount * 16)
        buf.limit(boneCount * 64)
        rm.setBonesAsMatrices(ri, buf, boneCount, 0)
    }

    /** Upload a freshly skinned Animesh non-avatar rigged object (CPU fallback path). */
    fun buildAnimeshFaces(objectLocalId: Long, decoded: LlMesh.Decoded, fallbackScaleZ: Float): List<GpuFace>? {
        val skin = decoded.skin ?: return null
        val pose = animeshStates[objectLocalId]?.pose ?: AvatarRig.computePose(fallbackScaleZ.coerceIn(0.5f, 3f))
        val pal = MeshSkinner.palette(skin, pose)
        return decoded.faces.map { face ->
            Geometry.upload(engine, MeshSkinner.skinFace(face, skin, pose, pal))
        }
    }

    fun animeshPoseRevision(objectLocalId: Long): Long = animeshStates[objectLocalId]?.poseRevision ?: -1L

    fun reskinAnimeshIfNeeded(
        objectLocalId: Long,
        decoded: LlMesh.Decoded,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val skin = decoded.skin ?: return
        val st = animeshStates[objectLocalId] ?: return
        if (drawn.appliedPoseRevision == st.poseRevision) return
        if (drawn.isGpuSkinned) {
            uploadBonePalette(skin, st.pose, drawn, rm)
            drawn.appliedPoseRevision = st.poseRevision
            return
        }
        if (decoded.faces.size != drawn.faces.size) return
        val pal = MeshSkinner.palette(skin, st.pose)
        val skinned = decoded.faces.map { MeshSkinner.skinFace(it, skin, st.pose, pal) }
        updateFacesAndBounds(drawn, skinned, rm)
        drawn.appliedPoseRevision = st.poseRevision
    }

    /** Update an existing system avatar body's vertex buffers in-place if its pose moved. */
    fun reskinAvatarBodyIfNeeded(
        avatarLocalId: Long,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val st = states[avatarLocalId] ?: return
        if (drawn.appliedPoseRevision == st.poseRevision) return
        val skinned = AvatarBodyMesh.skinFor(st.pose)
        if (skinned.size != drawn.faces.size) return
        updateFacesAndBounds(drawn, skinned, rm)
        drawn.appliedPoseRevision = st.poseRevision
    }

    /** Update an existing rigged attachment's bone palette (GPU) or vertex buffers (CPU) if its owning avatar's pose moved. */
    fun reskinAttachmentIfNeeded(
        avatarLocalId: Long,
        decoded: LlMesh.Decoded,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val skin = decoded.skin ?: return
        val st = states[avatarLocalId] ?: return
        if (st.jellyDolled) return
        if (drawn.appliedPoseRevision == st.poseRevision) return
        if (drawn.isGpuSkinned) {
            uploadBonePalette(skin, st.pose, drawn, rm)
            drawn.appliedPoseRevision = st.poseRevision
            return
        }
        if (decoded.faces.size != drawn.faces.size) return
        val pal = MeshSkinner.palette(skin, st.pose)
        val skinned = decoded.faces.map { MeshSkinner.skinFace(it, skin, st.pose, pal) }
        updateFacesAndBounds(drawn, skinned, rm)
        drawn.appliedPoseRevision = st.poseRevision
    }

    private fun updateFacesAndBounds(drawn: WorldRenderer.Drawn, skinned: List<MeshFace>, rm: RenderableManager) {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var any = false
        for (i in drawn.faces.indices) {
            val box = Geometry.updateVertices(engine, drawn.faces[i], skinned[i]) ?: continue
            val ctr = box.center; val h = box.halfExtent
            minX = minOf(minX, ctr[0] - h[0]); minY = minOf(minY, ctr[1] - h[1]); minZ = minOf(minZ, ctr[2] - h[2])
            maxX = maxOf(maxX, ctr[0] + h[0]); maxY = maxOf(maxY, ctr[1] + h[1]); maxZ = maxOf(maxZ, ctr[2] + h[2])
            any = true
        }
        if (any) {
            val ri = rm.getInstance(drawn.entity)
            if (ri != 0) {
                rm.setAxisAlignedBoundingBox(
                    ri,
                    Box(
                        (minX + maxX) / 2f, (minY + maxY) / 2f, (minZ + maxZ) / 2f,
                        ((maxX - minX) / 2f).coerceAtLeast(1e-3f),
                        ((maxY - minY) / 2f).coerceAtLeast(1e-3f),
                        ((maxZ - minZ) / 2f).coerceAtLeast(1e-3f),
                    ),
                )
            }
        }
    }

    fun attachmentWorldTransform(
        avatar: SimObject,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        attachRoot: SimObject,
        member: SimObject,
        scene: SceneStore,
        isRigged: Boolean,
    ): Triple<Vec3, Quat, Vec3>? {
        if (isRigged) {
            return Triple(avatarWorldPos, avatarWorldRot, UNIT_SCALE)
        }
        val pose = states[avatar.localId]?.pose ?: AvatarRig.computePose(avatar.scale.z)
        val (bonePos, boneRot) = pose.attachmentTransform(attachRoot.attachmentPoint)
        val (relPos, relRot) = if (member.localId == attachRoot.localId) {
            attachRoot.position to attachRoot.rotation
        } else {
            scene.relativeTransform(member, attachRoot) ?: return null
        }
        val finalLocalPos = bonePos + boneRot.rotate(relPos)
        val finalLocalRot = boneRot * relRot
        val worldPos = avatarWorldPos + avatarWorldRot.rotate(finalLocalPos)
        val worldRot = avatarWorldRot * finalLocalRot
        return Triple(
            worldPos,
            worldRot,
            Vec3(
                kotlin.math.abs(member.scale.x),
                kotlin.math.abs(member.scale.y),
                kotlin.math.abs(member.scale.z),
            ),
        )
    }

    private fun resolveSeatedMotion(avatar: SimObject, raw: AvatarMotionPose): AvatarMotionPose {
        if (avatar.parentId == 0L) return raw
        return when (raw) {
            AvatarMotionPose.STAND, AvatarMotionPose.WALK, AvatarMotionPose.RUN -> AvatarMotionPose.SIT
            else -> raw
        }
    }

    fun clear() {
        states.clear()
        animeshStates.clear()
    }

    private companion object {
        val UNIT_SCALE = Vec3(1f, 1f, 1f)
        const val ACTIVE_SKIN_INTERVAL_NS = 42_000_000L
        const val IDLE_SKIN_INTERVAL_NS = 100_000_000L
    }
}

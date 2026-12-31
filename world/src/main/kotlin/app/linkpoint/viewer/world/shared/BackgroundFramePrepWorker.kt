package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.PredictivePreloadPolicy
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.PredictiveTextureRequest
import app.linkpoint.core.scene.PredictiveTextureUsage
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Single-thread background scene preparation worker shared by both OpenGL ES and Filament.
 *
 * Offloads spatial octree frustum culling and candidate sorting from the frame loop so dense
 * regions keep smooth frame pacing while the latest prepared snapshot swaps lock-free via
 * `@Volatile` onto the render thread.
 */
class BackgroundFramePrepWorker(
    threadName: String = "linkpoint-frame-prep",
    private val tidProvider: () -> Int = { 0 },
    private val onWorkerThreadStarted: ((Int) -> Unit)? = null,
) {
    data class PreparedScene(
        val sceneVersion: Long,
        val camPos: Vec3,
        val camForward: Vec3 = DEFAULT_CAM_FORWARD,
        val drawDistanceMeters: Float,
        val isMouselook: Boolean,
        val filter: RenderDebugFilter,
        val selfLocalId: Long?,
        val blacklistVersion: Long = 0L,
        val culling: SceneCullingResult,
        val minScreenSizePx: Float = 0f,
        val viewportHeightPx: Int = 0,
        val fovYDegrees: Float = SharedSceneCuller.DEFAULT_FOV_Y_DEGREES,
        val exemptLocalIds: Set<Long> = emptySet(),
        val meshDecodeVersion: Long = 0L,
        val jellyDollStateVersion: Long = 0L,
        val cullWorldAnimeshByScreenSize: Boolean = false,
        val maxDrawnObjects: Int = 0,
        val minWorldGeometryShare: Float = 0f,
        val reflectionEnabled: Boolean = false,
        val waterHeight: Float = Float.NaN,
        val localProbeLocalId: Long? = null,
        val planarMirrorLocalId: Long? = null,
        val friendIdsVersion: Long = 0L,
        val maxAvatarDistanceMeters: Float? = null,
        val maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        val alwaysShowFriends: Boolean = false,
        val retainMouselookSelfForReflections: Boolean = false,
        val avatarOverridesVersion: Long = 0L,
        val occlusionEnabled: Boolean = false,
        val sunShadowVolume: SunShadowCullingVolume? = null,
        val projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ) {
        fun matches(
            sceneVersion: Long,
            camPos: Vec3,
            drawDistanceMeters: Float,
            isMouselook: Boolean,
            filter: RenderDebugFilter,
            selfLocalId: Long?,
            blacklistVersion: Long = 0L,
            toleranceMetersSq: Float = 2.25f,
            camForward: Vec3 = DEFAULT_CAM_FORWARD,
            minForwardDot: Float = DEFAULT_FORWARD_DOT_THRESHOLD,
            minScreenSizePx: Float = 0f,
            viewportHeightPx: Int = 0,
            fovYDegrees: Float = SharedSceneCuller.DEFAULT_FOV_Y_DEGREES,
            exemptLocalIds: Set<Long> = emptySet(),
            meshDecodeVersion: Long = 0L,
            jellyDollStateVersion: Long = 0L,
            cullWorldAnimeshByScreenSize: Boolean = false,
            maxDrawnObjects: Int = 0,
            minWorldGeometryShare: Float = 0f,
            reflectionEnabled: Boolean = false,
            waterHeight: Float = Float.NaN,
            localProbeLocalId: Long? = null,
            planarMirrorLocalId: Long? = null,
            friendIdsVersion: Long = 0L,
            maxAvatarDistanceMeters: Float? = null,
            maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
            alwaysShowFriends: Boolean = false,
            retainMouselookSelfForReflections: Boolean = false,
            avatarOverridesVersion: Long = 0L,
            occlusionEnabled: Boolean = false,
            sunShadowVolume: SunShadowCullingVolume? = null,
            projectorShadowFrustums: List<FrustumCuller> = emptyList(),
        ): Boolean = matchesCullingKey(
            cachedSceneVersion = this.sceneVersion,
            cachedCamPos = this.camPos,
            cachedCamForward = this.camForward,
            cachedDrawDistanceMeters = this.drawDistanceMeters,
            cachedIsMouselook = this.isMouselook,
            cachedFilter = this.filter,
            cachedSelfLocalId = this.selfLocalId,
            cachedBlacklistVersion = this.blacklistVersion,
            cachedMinScreenSizePx = this.minScreenSizePx,
            cachedViewportHeightPx = this.viewportHeightPx,
            cachedFovYDegrees = this.fovYDegrees,
            cachedExemptLocalIds = this.exemptLocalIds,
            cachedMeshDecodeVersion = this.meshDecodeVersion,
            cachedJellyDollStateVersion = this.jellyDollStateVersion,
            cachedCullWorldAnimeshByScreenSize = this.cullWorldAnimeshByScreenSize,
            cachedMaxDrawnObjects = this.maxDrawnObjects,
            cachedMinWorldGeometryShare = this.minWorldGeometryShare,
            cachedReflectionEnabled = this.reflectionEnabled,
            cachedWaterHeight = this.waterHeight,
            cachedLocalProbeLocalId = this.localProbeLocalId,
            cachedPlanarMirrorLocalId = this.planarMirrorLocalId,
            cachedFriendIdsVersion = this.friendIdsVersion,
            cachedMaxAvatarDistanceMeters = this.maxAvatarDistanceMeters,
            cachedMaxAttachmentsPerAvatar = this.maxAttachmentsPerAvatar,
            cachedAlwaysShowFriends = this.alwaysShowFriends,
            cachedRetainMouselookSelfForReflections = this.retainMouselookSelfForReflections,
            cachedAvatarOverridesVersion = this.avatarOverridesVersion,
            cachedOcclusionEnabled = this.occlusionEnabled,
            cachedSunShadowVolume = this.sunShadowVolume,
            cachedProjectorShadowFrustums = this.projectorShadowFrustums,
            sceneVersion = sceneVersion,
            camPos = camPos,
            drawDistanceMeters = drawDistanceMeters,
            isMouselook = isMouselook,
            filter = filter,
            selfLocalId = selfLocalId,
            blacklistVersion = blacklistVersion,
            toleranceMetersSq = toleranceMetersSq,
            camForward = camForward,
            minForwardDot = minForwardDot,
            minScreenSizePx = minScreenSizePx,
            viewportHeightPx = viewportHeightPx,
            fovYDegrees = fovYDegrees,
            exemptLocalIds = exemptLocalIds,
            meshDecodeVersion = meshDecodeVersion,
            jellyDollStateVersion = jellyDollStateVersion,
            cullWorldAnimeshByScreenSize = cullWorldAnimeshByScreenSize,
            maxDrawnObjects = maxDrawnObjects,
            minWorldGeometryShare = minWorldGeometryShare,
            reflectionEnabled = reflectionEnabled,
            waterHeight = waterHeight,
            localProbeLocalId = localProbeLocalId,
            planarMirrorLocalId = planarMirrorLocalId,
            friendIdsVersion = friendIdsVersion,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            alwaysShowFriends = alwaysShowFriends,
            retainMouselookSelfForReflections = retainMouselookSelfForReflections,
            avatarOverridesVersion = avatarOverridesVersion,
            occlusionEnabled = occlusionEnabled,
            sunShadowVolume = sunShadowVolume,
            projectorShadowFrustums = projectorShadowFrustums,
        )
    }

    private class CullingKey(
        val sceneVersion: Long,
        val camPos: Vec3,
        val camForward: Vec3,
        val drawDistanceMeters: Float,
        val isMouselook: Boolean,
        val filter: RenderDebugFilter,
        val selfLocalId: Long?,
        val blacklistVersion: Long,
        val minScreenSizePx: Float,
        val viewportHeightPx: Int,
        val fovYDegrees: Float,
        val exemptLocalIds: Set<Long>,
        val meshDecodeVersion: Long,
        val jellyDollStateVersion: Long,
        val cullWorldAnimeshByScreenSize: Boolean,
        val maxDrawnObjects: Int,
        val minWorldGeometryShare: Float,
        val reflectionEnabled: Boolean = false,
        val waterHeight: Float = Float.NaN,
        val localProbeLocalId: Long? = null,
        val planarMirrorLocalId: Long? = null,
        val friendIdsVersion: Long = 0L,
        val maxAvatarDistanceMeters: Float? = null,
        val maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        val alwaysShowFriends: Boolean = false,
        val retainMouselookSelfForReflections: Boolean = false,
        val avatarOverridesVersion: Long = 0L,
        val occlusionEnabled: Boolean = false,
        val sunShadowVolume: SunShadowCullingVolume? = null,
        val projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ) {
        fun matches(
            sceneVersion: Long,
            camPos: Vec3,
            drawDistanceMeters: Float,
            isMouselook: Boolean,
            filter: RenderDebugFilter,
            selfLocalId: Long?,
            blacklistVersion: Long,
            camForward: Vec3,
            minScreenSizePx: Float,
            viewportHeightPx: Int,
            fovYDegrees: Float,
            exemptLocalIds: Set<Long>,
            meshDecodeVersion: Long,
            jellyDollStateVersion: Long,
            cullWorldAnimeshByScreenSize: Boolean,
            maxDrawnObjects: Int,
            minWorldGeometryShare: Float,
            reflectionEnabled: Boolean = false,
            waterHeight: Float = Float.NaN,
            localProbeLocalId: Long? = null,
            planarMirrorLocalId: Long? = null,
            friendIdsVersion: Long = 0L,
            maxAvatarDistanceMeters: Float? = null,
            maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
            alwaysShowFriends: Boolean = false,
            retainMouselookSelfForReflections: Boolean = false,
            avatarOverridesVersion: Long = 0L,
            occlusionEnabled: Boolean = false,
            sunShadowVolume: SunShadowCullingVolume? = null,
            projectorShadowFrustums: List<FrustumCuller> = emptyList(),
        ): Boolean = matchesCullingKey(
            cachedSceneVersion = this.sceneVersion,
            cachedCamPos = this.camPos,
            cachedCamForward = this.camForward,
            cachedDrawDistanceMeters = this.drawDistanceMeters,
            cachedIsMouselook = this.isMouselook,
            cachedFilter = this.filter,
            cachedSelfLocalId = this.selfLocalId,
            cachedBlacklistVersion = this.blacklistVersion,
            cachedMinScreenSizePx = this.minScreenSizePx,
            cachedViewportHeightPx = this.viewportHeightPx,
            cachedFovYDegrees = this.fovYDegrees,
            cachedExemptLocalIds = this.exemptLocalIds,
            cachedMeshDecodeVersion = this.meshDecodeVersion,
            cachedJellyDollStateVersion = this.jellyDollStateVersion,
            cachedCullWorldAnimeshByScreenSize = this.cullWorldAnimeshByScreenSize,
            cachedMaxDrawnObjects = this.maxDrawnObjects,
            cachedMinWorldGeometryShare = this.minWorldGeometryShare,
            cachedReflectionEnabled = this.reflectionEnabled,
            cachedWaterHeight = this.waterHeight,
            cachedLocalProbeLocalId = this.localProbeLocalId,
            cachedPlanarMirrorLocalId = this.planarMirrorLocalId,
            cachedFriendIdsVersion = this.friendIdsVersion,
            cachedMaxAvatarDistanceMeters = this.maxAvatarDistanceMeters,
            cachedMaxAttachmentsPerAvatar = this.maxAttachmentsPerAvatar,
            cachedAlwaysShowFriends = this.alwaysShowFriends,
            cachedRetainMouselookSelfForReflections = this.retainMouselookSelfForReflections,
            cachedAvatarOverridesVersion = this.avatarOverridesVersion,
            cachedOcclusionEnabled = this.occlusionEnabled,
            cachedSunShadowVolume = this.sunShadowVolume,
            cachedProjectorShadowFrustums = this.projectorShadowFrustums,
            sceneVersion = sceneVersion,
            camPos = camPos,
            drawDistanceMeters = drawDistanceMeters,
            isMouselook = isMouselook,
            filter = filter,
            selfLocalId = selfLocalId,
            blacklistVersion = blacklistVersion,
            toleranceMetersSq = DEFAULT_TOLERANCE_METERS_SQ,
            camForward = camForward,
            minForwardDot = DEFAULT_FORWARD_DOT_THRESHOLD,
            minScreenSizePx = minScreenSizePx,
            viewportHeightPx = viewportHeightPx,
            fovYDegrees = fovYDegrees,
            exemptLocalIds = exemptLocalIds,
            meshDecodeVersion = meshDecodeVersion,
            jellyDollStateVersion = jellyDollStateVersion,
            cullWorldAnimeshByScreenSize = cullWorldAnimeshByScreenSize,
            maxDrawnObjects = maxDrawnObjects,
            minWorldGeometryShare = minWorldGeometryShare,
            reflectionEnabled = reflectionEnabled,
            waterHeight = waterHeight,
            localProbeLocalId = localProbeLocalId,
            planarMirrorLocalId = planarMirrorLocalId,
            friendIdsVersion = friendIdsVersion,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            alwaysShowFriends = alwaysShowFriends,
            retainMouselookSelfForReflections = retainMouselookSelfForReflections,
            avatarOverridesVersion = avatarOverridesVersion,
            occlusionEnabled = occlusionEnabled,
            sunShadowVolume = sunShadowVolume,
            projectorShadowFrustums = projectorShadowFrustums,
        )
    }

    private class PendingCullRequest(
        val key: CullingKey,
        val scene: SceneStore,
        val culler: FrustumCuller?,
        val waterHiddenLocalIds: Set<Long>,
        val isJellyDolledSnapshot: Set<Long>,
        val derenderedIds: Set<UUID>,
        val selfAvatarId: UUID?,
        val priorVisibleLocalIds: Set<Long>,
        val isHeadRiggedMesh: (UUID) -> Boolean,
        val isRiggedMesh: (UUID) -> Boolean = { false },
        val reflectionCuller: FrustumCuller? = null,
        val localProbeVolume: LocalProbeCullingVolume? = null,
        val planarMirrorCuller: FrustumCuller? = null,
        val occlusionConfig: OcclusionCullingConfig? = null,
        val friendAvatarIds: Set<UUID> = emptySet(),
        val avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
    )

    /** One queued predictive preload texture ID paired with its merged [PredictiveTextureUsageHint]. */
    data class QueuedPreloadRequest(
        val textureId: UUID,
        val usageHint: PredictiveTextureUsageHint = PredictiveTextureUsageHint.SRGB_COLOR,
    )

    /** One queued predictive preload entry carrying texture ID, semantic color usage, and merged usage hint. */
    data class QueuedPreload(
        val textureId: UUID,
        val usage: PredictiveTextureUsage = PredictiveTextureUsage.SRGB_COLOR,
        val usageHint: PredictiveTextureUsageHint = PredictiveTextureUsageHint.fromUsage(usage),
    )

    private val executor: ExecutorService =
        Executors.newSingleThreadExecutor { r ->
            Thread(
                {
                    onWorkerThreadStarted?.let { callback ->
                        val _ = runCatching {
                            val tid = tidProvider()
                            if (tid > 0) {
                                callback(tid)
                            }
                        }
                    }
                    r.run()
                },
                threadName,
            ).apply { isDaemon = true }
        }
    private val cullLock = Any()
    private val sceneCullerScratch = SharedSceneCuller.Scratch()
    private var cullRunning = false
    private var cullGeneration = 0L
    private var activeCullKey: CullingKey? = null
    private var pendingCullRequest: PendingCullRequest? = null
    private val preloadBusy = AtomicBoolean(false)
    private val preloadQueueLock = Any()
    private val queuedPreloads = ArrayDeque<QueuedPreload>()

    @Volatile private var closed = false

    @Volatile private var latest: PreparedScene? = null

    /**
     * Lightweight freshness check that returns `true` when the latest completed snapshot, the
     * currently executing job, or the single-slot coalesced pending job already matches the
     * supplied scene/camera/culling parameters. Performs no collection copies so render-thread
     * callers can skip scheduling work when already up to date.
     */
    fun hasFreshOrInFlight(
        sceneVersion: Long,
        camPos: Vec3,
        drawDistanceMeters: Float,
        isMouselook: Boolean,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        blacklistVersion: Long = 0L,
        camForward: Vec3 = DEFAULT_CAM_FORWARD,
        minScreenSizePx: Float = 0f,
        viewportHeightPx: Int = 0,
        fovYDegrees: Float = SharedSceneCuller.DEFAULT_FOV_Y_DEGREES,
        exemptLocalIds: Set<Long> = emptySet(),
        meshDecodeVersion: Long = 0L,
        jellyDollStateVersion: Long = 0L,
        cullWorldAnimeshByScreenSize: Boolean = false,
        maxDrawnObjects: Int = 0,
        minWorldGeometryShare: Float = 0f,
        reflectionEnabled: Boolean = false,
        waterHeight: Float = Float.NaN,
        localProbeLocalId: Long? = null,
        planarMirrorLocalId: Long? = null,
        friendIdsVersion: Long = 0L,
        maxAvatarDistanceMeters: Float? = null,
        maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        alwaysShowFriends: Boolean = false,
        retainMouselookSelfForReflections: Boolean = false,
        avatarOverridesVersion: Long = 0L,
        occlusionEnabled: Boolean = false,
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ): Boolean {
        if (closed) return false
        val targetKey: CullingKey? =
            synchronized(cullLock) {
                pendingCullRequest?.key ?: activeCullKey
            }
        if (targetKey != null) {
            return targetKey.matches(
                sceneVersion = sceneVersion,
                camPos = camPos,
                drawDistanceMeters = drawDistanceMeters,
                isMouselook = isMouselook,
                filter = filter,
                selfLocalId = selfLocalId,
                blacklistVersion = blacklistVersion,
                camForward = camForward,
                minScreenSizePx = minScreenSizePx,
                viewportHeightPx = viewportHeightPx,
                fovYDegrees = fovYDegrees,
                exemptLocalIds = exemptLocalIds,
                meshDecodeVersion = meshDecodeVersion,
                jellyDollStateVersion = jellyDollStateVersion,
                cullWorldAnimeshByScreenSize = cullWorldAnimeshByScreenSize,
                maxDrawnObjects = maxDrawnObjects,
                minWorldGeometryShare = minWorldGeometryShare,
                reflectionEnabled = reflectionEnabled,
                waterHeight = waterHeight,
                localProbeLocalId = localProbeLocalId,
                planarMirrorLocalId = planarMirrorLocalId,
                friendIdsVersion = friendIdsVersion,
                maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                alwaysShowFriends = alwaysShowFriends,
                retainMouselookSelfForReflections = retainMouselookSelfForReflections,
                avatarOverridesVersion = avatarOverridesVersion,
                occlusionEnabled = occlusionEnabled,
                sunShadowVolume = sunShadowVolume,
                projectorShadowFrustums = projectorShadowFrustums,
            )
        }
        val snap = latest ?: return false
        if (snap.culling.pendingOcclusionCount > 0) return false
        return snap.matches(
            sceneVersion = sceneVersion,
            camPos = camPos,
            drawDistanceMeters = drawDistanceMeters,
            isMouselook = isMouselook,
            filter = filter,
            selfLocalId = selfLocalId,
            blacklistVersion = blacklistVersion,
            camForward = camForward,
            minScreenSizePx = minScreenSizePx,
            viewportHeightPx = viewportHeightPx,
            fovYDegrees = fovYDegrees,
            exemptLocalIds = exemptLocalIds,
            meshDecodeVersion = meshDecodeVersion,
            jellyDollStateVersion = jellyDollStateVersion,
            cullWorldAnimeshByScreenSize = cullWorldAnimeshByScreenSize,
            maxDrawnObjects = maxDrawnObjects,
            minWorldGeometryShare = minWorldGeometryShare,
            reflectionEnabled = reflectionEnabled,
            waterHeight = waterHeight,
            localProbeLocalId = localProbeLocalId,
            planarMirrorLocalId = planarMirrorLocalId,
            friendIdsVersion = friendIdsVersion,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            alwaysShowFriends = alwaysShowFriends,
            retainMouselookSelfForReflections = retainMouselookSelfForReflections,
            avatarOverridesVersion = avatarOverridesVersion,
            occlusionEnabled = occlusionEnabled,
            sunShadowVolume = sunShadowVolume,
            projectorShadowFrustums = projectorShadowFrustums,
        )
    }

    /**
     * Checks whether the latest snapshot or in-flight/pending job is already fresh for
     * [cullingParams] and schedules a new background culling pass when stale.
     */
    fun scheduleIfStale(
        cullingParams: CubemapCullingParams,
        scene: SceneStore,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        isMouselook: Boolean,
        waterHiddenLocalIds: Set<Long>,
        isAvatarJellyDolled: (Long) -> Boolean,
        derenderedIds: Set<UUID> = emptySet(),
        selfAvatarId: UUID? = null,
        blacklistVersion: Long = 0L,
        minScreenSizePx: Float = 0f,
        exemptLocalIds: Set<Long> = emptySet(),
        priorVisibleLocalIds: Set<Long> = emptySet(),
        meshDecodeVersion: Long = 0L,
        isHeadRiggedMesh: (UUID) -> Boolean = { false },
        isRiggedMesh: (UUID) -> Boolean = { false },
        jellyDollStateVersion: Long = 0L,
        crowdBudget: CrowdBudgetResolution,
        maxDrawnObjects: Int = 0,
        reflectionCuller: FrustumCuller? = null,
        waterHeight: Float = Float.NaN,
        localProbeVolume: LocalProbeCullingVolume? = null,
        planarMirrorCuller: FrustumCuller? = null,
        planarMirrorLocalId: Long? = null,
        occlusionConfig: OcclusionCullingConfig? = null,
        friendAvatarIds: Set<UUID> = emptySet(),
        friendIdsVersion: Long = 0L,
        maxAvatarDistanceMeters: Float? = null,
        maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        alwaysShowFriends: Boolean = false,
        retainMouselookSelfForReflections: Boolean = false,
        avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
        avatarOverridesVersion: Long = 0L,
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ) {
        if (closed || cullingParams.bypassBackgroundPrepCache) return
        if (hasFreshOrInFlight(
                sceneVersion = scene.structuralVersion,
                camPos = cullingParams.camPos,
                drawDistanceMeters = drawDistanceMeters,
                isMouselook = isMouselook,
                filter = filter,
                selfLocalId = selfLocalId,
                blacklistVersion = blacklistVersion,
                camForward = cullingParams.camForward,
                minScreenSizePx = minScreenSizePx,
                viewportHeightPx = cullingParams.viewportHeightPx,
                fovYDegrees = cullingParams.fovYDegrees,
                exemptLocalIds = exemptLocalIds,
                meshDecodeVersion = meshDecodeVersion,
                jellyDollStateVersion = jellyDollStateVersion,
                cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
                maxDrawnObjects = maxDrawnObjects,
                minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
                reflectionEnabled = reflectionCuller != null,
                waterHeight = waterHeight,
                localProbeLocalId = localProbeVolume?.probeLocalId,
                planarMirrorLocalId = if (planarMirrorCuller != null) planarMirrorLocalId else null,
                friendIdsVersion = friendIdsVersion,
                maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                alwaysShowFriends = alwaysShowFriends,
                retainMouselookSelfForReflections = retainMouselookSelfForReflections,
                avatarOverridesVersion = avatarOverridesVersion,
                occlusionEnabled = occlusionConfig?.enabled == true,
                sunShadowVolume = sunShadowVolume,
                projectorShadowFrustums = projectorShadowFrustums,
            )
        ) {
            return
        }
        val jellySnapshot = HashSet<Long>()
        for (av in scene.avatars()) {
            if (isAvatarJellyDolled(av.localId)) jellySnapshot += av.localId
        }
        schedule(
            scene = scene,
            camPos = cullingParams.camPos,
            drawDistanceMeters = drawDistanceMeters,
            culler = culler,
            filter = filter,
            selfLocalId = selfLocalId,
            isMouselook = isMouselook,
            waterHiddenLocalIds = waterHiddenLocalIds,
            isJellyDolledSnapshot = jellySnapshot,
            derenderedIds = derenderedIds,
            selfAvatarId = selfAvatarId,
            blacklistVersion = blacklistVersion,
            camForward = cullingParams.camForward,
            minScreenSizePx = minScreenSizePx,
            viewportHeightPx = cullingParams.viewportHeightPx,
            fovYDegrees = cullingParams.fovYDegrees,
            exemptLocalIds = exemptLocalIds,
            priorVisibleLocalIds = priorVisibleLocalIds,
            meshDecodeVersion = meshDecodeVersion,
            isHeadRiggedMesh = isHeadRiggedMesh,
            isRiggedMesh = isRiggedMesh,
            jellyDollStateVersion = jellyDollStateVersion,
            cullWorldAnimeshByScreenSize = crowdBudget.cullWorldAnimeshByScreenSize,
            maxDrawnObjects = maxDrawnObjects,
            minWorldGeometryShare = crowdBudget.minWorldGeometryShare,
            reflectionCuller = reflectionCuller,
            waterHeight = waterHeight,
            localProbeVolume = localProbeVolume,
            planarMirrorCuller = planarMirrorCuller,
            planarMirrorLocalId = if (planarMirrorCuller != null) planarMirrorLocalId else null,
            occlusionConfig = occlusionConfig,
            friendAvatarIds = friendAvatarIds,
            friendIdsVersion = friendIdsVersion,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            alwaysShowFriends = alwaysShowFriends,
            retainMouselookSelfForReflections = retainMouselookSelfForReflections,
            avatarOverrides = avatarOverrides,
            avatarOverridesVersion = avatarOverridesVersion,
            sunShadowVolume = sunShadowVolume,
            projectorShadowFrustums = projectorShadowFrustums,
        )
    }

    /**
     * Submit an async octree culling job. When a job is already running, stores the newest request
     * in a single pending slot and executes it after the active job completes so at most one
     * culling task is queued on the shared executor at a time.
     */
    fun schedule(
        scene: SceneStore,
        camPos: Vec3,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        isMouselook: Boolean,
        waterHiddenLocalIds: Set<Long>,
        isJellyDolledSnapshot: Set<Long>,
        derenderedIds: Set<UUID> = emptySet(),
        selfAvatarId: UUID? = null,
        blacklistVersion: Long = 0L,
        camForward: Vec3 = DEFAULT_CAM_FORWARD,
        minScreenSizePx: Float = 0f,
        viewportHeightPx: Int = 0,
        fovYDegrees: Float = SharedSceneCuller.DEFAULT_FOV_Y_DEGREES,
        exemptLocalIds: Set<Long> = emptySet(),
        priorVisibleLocalIds: Set<Long> = emptySet(),
        meshDecodeVersion: Long = 0L,
        isHeadRiggedMesh: (UUID) -> Boolean = { false },
        isRiggedMesh: (UUID) -> Boolean = { false },
        jellyDollStateVersion: Long = 0L,
        cullWorldAnimeshByScreenSize: Boolean = false,
        maxDrawnObjects: Int = 0,
        minWorldGeometryShare: Float = 0f,
        reflectionCuller: FrustumCuller? = null,
        waterHeight: Float = Float.NaN,
        localProbeVolume: LocalProbeCullingVolume? = null,
        planarMirrorCuller: FrustumCuller? = null,
        planarMirrorLocalId: Long? = null,
        occlusionConfig: OcclusionCullingConfig? = null,
        friendAvatarIds: Set<UUID> = emptySet(),
        friendIdsVersion: Long = 0L,
        maxAvatarDistanceMeters: Float? = null,
        maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        alwaysShowFriends: Boolean = false,
        retainMouselookSelfForReflections: Boolean = false,
        avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
        avatarOverridesVersion: Long = 0L,
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ) {
        if (closed) return
        val versionAtSchedule = scene.structuralVersion
        val normalizedForward = normalizeForward(camForward)
        val hiddenCopy = if (waterHiddenLocalIds.isEmpty()) emptySet() else HashSet(waterHiddenLocalIds)
        val derenderedCopy = if (derenderedIds.isEmpty()) emptySet() else HashSet(derenderedIds)
        val friendCopy = if (friendAvatarIds.isEmpty()) emptySet() else HashSet(friendAvatarIds)
        val overridesCopy = if (avatarOverrides.isEmpty()) emptyMap() else HashMap(avatarOverrides)
        val exemptCopy = if (exemptLocalIds.isEmpty()) emptySet() else HashSet(exemptLocalIds)
        val priorVisibleCopy = if (priorVisibleLocalIds.isEmpty()) emptySet() else HashSet(priorVisibleLocalIds)
        val projectorFrustumsCopy = if (projectorShadowFrustums.isEmpty()) emptyList() else ArrayList(projectorShadowFrustums)
        val occlusionConfigCopy = occlusionConfig?.let { cfg ->
            cfg.copy(viewProj = cfg.viewProj?.copyOf())
        }
        val reflectionEnabled = reflectionCuller != null
        val effectiveMirrorId = if (planarMirrorCuller != null) planarMirrorLocalId else null
        val request =
            PendingCullRequest(
                key =
                CullingKey(
                    sceneVersion = versionAtSchedule,
                    camPos = camPos,
                    camForward = normalizedForward,
                    drawDistanceMeters = drawDistanceMeters,
                    isMouselook = isMouselook,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = blacklistVersion,
                    minScreenSizePx = minScreenSizePx,
                    viewportHeightPx = viewportHeightPx,
                    fovYDegrees = fovYDegrees,
                    exemptLocalIds = exemptCopy,
                    meshDecodeVersion = meshDecodeVersion,
                    jellyDollStateVersion = jellyDollStateVersion,
                    cullWorldAnimeshByScreenSize = cullWorldAnimeshByScreenSize,
                    maxDrawnObjects = maxDrawnObjects,
                    minWorldGeometryShare = minWorldGeometryShare,
                    reflectionEnabled = reflectionEnabled,
                    waterHeight = waterHeight,
                    localProbeLocalId = localProbeVolume?.probeLocalId,
                    planarMirrorLocalId = effectiveMirrorId,
                    friendIdsVersion = friendIdsVersion,
                    maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                    maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                    alwaysShowFriends = alwaysShowFriends,
                    retainMouselookSelfForReflections = retainMouselookSelfForReflections,
                    avatarOverridesVersion = avatarOverridesVersion,
                    occlusionEnabled = occlusionConfigCopy?.enabled == true,
                    sunShadowVolume = sunShadowVolume,
                    projectorShadowFrustums = projectorFrustumsCopy,
                ),
                scene = scene,
                culler = culler,
                waterHiddenLocalIds = hiddenCopy,
                isJellyDolledSnapshot = isJellyDolledSnapshot,
                derenderedIds = derenderedCopy,
                selfAvatarId = selfAvatarId,
                priorVisibleLocalIds = priorVisibleCopy,
                isHeadRiggedMesh = isHeadRiggedMesh,
                isRiggedMesh = isRiggedMesh,
                reflectionCuller = reflectionCuller,
                localProbeVolume = localProbeVolume,
                planarMirrorCuller = planarMirrorCuller,
                occlusionConfig = occlusionConfigCopy,
                friendAvatarIds = friendCopy,
                avatarOverrides = overridesCopy,
            )
        val taskToSubmit: Pair<PendingCullRequest, Long>? =
            synchronized(cullLock) {
                if (closed) return
                if (cullRunning) {
                    pendingCullRequest = request
                    null
                } else {
                    cullRunning = true
                    activeCullKey = request.key
                    request to cullGeneration
                }
            }
        if (taskToSubmit != null) {
            submitCullTask(taskToSubmit.first, taskToSubmit.second)
        }
    }

    private fun submitCullTask(request: PendingCullRequest, generation: Long) {
        runCatching {
            executor.execute {
                executeCull(request, generation)
            }
        }.onFailure {
            synchronized(cullLock) {
                cullRunning = false
                activeCullKey = null
                pendingCullRequest = null
            }
        }
    }

    private fun executeCull(request: PendingCullRequest, generation: Long) {
        try {
            if (closed) return
            val staleBeforeStart = synchronized(cullLock) { generation != cullGeneration }
            if (staleBeforeStart) return
            val versionAtStart = request.scene.structuralVersion
            val key = request.key
            val result =
                SharedSceneCuller.collectCandidates(
                    scene = request.scene,
                    camX = key.camPos.x,
                    camY = key.camPos.y,
                    camZ = key.camPos.z,
                    drawDistanceMeters = key.drawDistanceMeters,
                    culler = request.culler,
                    filter = key.filter,
                    selfLocalId = key.selfLocalId,
                    isMouselook = key.isMouselook,
                    waterHiddenLocalIds = request.waterHiddenLocalIds,
                    isJellyDolled = { id -> id in request.isJellyDolledSnapshot },
                    derenderedIds = request.derenderedIds,
                    selfAvatarId = request.selfAvatarId,
                    minScreenSizePx = key.minScreenSizePx,
                    viewportHeightPx = key.viewportHeightPx,
                    fovYDegrees = key.fovYDegrees,
                    exemptLocalIds = key.exemptLocalIds,
                    priorVisibleLocalIds = request.priorVisibleLocalIds,
                    isHeadRiggedMesh = request.isHeadRiggedMesh,
                    cullWorldAnimeshByScreenSize = key.cullWorldAnimeshByScreenSize,
                    reflectionCuller = request.reflectionCuller,
                    localProbeVolume = request.localProbeVolume,
                    planarMirrorCuller = request.planarMirrorCuller,
                    scratch = sceneCullerScratch,
                    occlusionConfig = request.occlusionConfig,
                    friendAvatarIds = request.friendAvatarIds,
                    maxAvatarDistanceMeters = key.maxAvatarDistanceMeters,
                    maxAttachmentsPerAvatar = key.maxAttachmentsPerAvatar,
                    isRiggedMesh = request.isRiggedMesh,
                    alwaysShowFriends = key.alwaysShowFriends,
                    retainMouselookSelfForReflections = key.retainMouselookSelfForReflections,
                    avatarOverrides = request.avatarOverrides,
                    sunShadowVolume = key.sunShadowVolume,
                    projectorShadowFrustums = key.projectorShadowFrustums,
                )
            val prepared =
                PreparedScene(
                    sceneVersion = versionAtStart,
                    camPos = key.camPos,
                    camForward = key.camForward,
                    drawDistanceMeters = key.drawDistanceMeters,
                    isMouselook = key.isMouselook,
                    filter = key.filter,
                    selfLocalId = key.selfLocalId,
                    blacklistVersion = key.blacklistVersion,
                    culling = result,
                    minScreenSizePx = key.minScreenSizePx,
                    viewportHeightPx = key.viewportHeightPx,
                    fovYDegrees = key.fovYDegrees,
                    exemptLocalIds = key.exemptLocalIds,
                    meshDecodeVersion = key.meshDecodeVersion,
                    jellyDollStateVersion = key.jellyDollStateVersion,
                    cullWorldAnimeshByScreenSize = key.cullWorldAnimeshByScreenSize,
                    maxDrawnObjects = key.maxDrawnObjects,
                    minWorldGeometryShare = key.minWorldGeometryShare,
                    reflectionEnabled = key.reflectionEnabled,
                    waterHeight = key.waterHeight,
                    localProbeLocalId = key.localProbeLocalId,
                    planarMirrorLocalId = key.planarMirrorLocalId,
                    friendIdsVersion = key.friendIdsVersion,
                    maxAvatarDistanceMeters = key.maxAvatarDistanceMeters,
                    maxAttachmentsPerAvatar = key.maxAttachmentsPerAvatar,
                    alwaysShowFriends = key.alwaysShowFriends,
                    retainMouselookSelfForReflections = key.retainMouselookSelfForReflections,
                    avatarOverridesVersion = key.avatarOverridesVersion,
                    occlusionEnabled = key.occlusionEnabled,
                    sunShadowVolume = key.sunShadowVolume,
                    projectorShadowFrustums = key.projectorShadowFrustums,
                )
            synchronized(cullLock) {
                if (!closed && generation == cullGeneration) {
                    latest = prepared
                }
            }
        } finally {
            val nextTask: Pair<PendingCullRequest, Long>? =
                synchronized(cullLock) {
                    val next = pendingCullRequest
                    pendingCullRequest = null
                    if (next != null && !closed) {
                        activeCullKey = next.key
                        next to cullGeneration
                    } else {
                        cullRunning = false
                        activeCullKey = null
                        null
                    }
                }
            if (nextTask != null) {
                submitCullTask(nextTask.first, nextTask.second)
            }
        }
    }

    /** Return the latest prepared result if it matches current scene & camera cell without clearing it. */
    fun peekIfFresh(
        sceneVersion: Long,
        camPos: Vec3,
        drawDistanceMeters: Float,
        isMouselook: Boolean,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        blacklistVersion: Long = 0L,
        camForward: Vec3 = DEFAULT_CAM_FORWARD,
        minScreenSizePx: Float = 0f,
        viewportHeightPx: Int = 0,
        fovYDegrees: Float = SharedSceneCuller.DEFAULT_FOV_Y_DEGREES,
        exemptLocalIds: Set<Long> = emptySet(),
        meshDecodeVersion: Long = 0L,
        jellyDollStateVersion: Long = 0L,
        cullWorldAnimeshByScreenSize: Boolean = false,
        maxDrawnObjects: Int = 0,
        minWorldGeometryShare: Float = 0f,
        reflectionEnabled: Boolean = false,
        waterHeight: Float = Float.NaN,
        localProbeLocalId: Long? = null,
        planarMirrorLocalId: Long? = null,
        friendIdsVersion: Long = 0L,
        maxAvatarDistanceMeters: Float? = null,
        maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        alwaysShowFriends: Boolean = false,
        retainMouselookSelfForReflections: Boolean = false,
        avatarOverridesVersion: Long = 0L,
        occlusionEnabled: Boolean = false,
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ): SceneCullingResult? {
        val snap = latest ?: return null
        if (!snap.matches(
                sceneVersion = sceneVersion,
                camPos = camPos,
                drawDistanceMeters = drawDistanceMeters,
                isMouselook = isMouselook,
                filter = filter,
                selfLocalId = selfLocalId,
                blacklistVersion = blacklistVersion,
                camForward = camForward,
                minScreenSizePx = minScreenSizePx,
                viewportHeightPx = viewportHeightPx,
                fovYDegrees = fovYDegrees,
                exemptLocalIds = exemptLocalIds,
                meshDecodeVersion = meshDecodeVersion,
                jellyDollStateVersion = jellyDollStateVersion,
                cullWorldAnimeshByScreenSize = cullWorldAnimeshByScreenSize,
                maxDrawnObjects = maxDrawnObjects,
                minWorldGeometryShare = minWorldGeometryShare,
                reflectionEnabled = reflectionEnabled,
                waterHeight = waterHeight,
                localProbeLocalId = localProbeLocalId,
                planarMirrorLocalId = planarMirrorLocalId,
                friendIdsVersion = friendIdsVersion,
                maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                alwaysShowFriends = alwaysShowFriends,
                retainMouselookSelfForReflections = retainMouselookSelfForReflections,
                avatarOverridesVersion = avatarOverridesVersion,
                occlusionEnabled = occlusionEnabled,
                sunShadowVolume = sunShadowVolume,
                projectorShadowFrustums = projectorShadowFrustums,
            )
        ) {
            return null
        }
        return snap.culling
    }

    /** Consume and clear the latest prepared result if it matches current scene & camera cell. */
    fun consumeIfFresh(
        sceneVersion: Long,
        camPos: Vec3,
        drawDistanceMeters: Float,
        isMouselook: Boolean,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        blacklistVersion: Long = 0L,
        camForward: Vec3 = DEFAULT_CAM_FORWARD,
        minScreenSizePx: Float = 0f,
        viewportHeightPx: Int = 0,
        fovYDegrees: Float = SharedSceneCuller.DEFAULT_FOV_Y_DEGREES,
        exemptLocalIds: Set<Long> = emptySet(),
        meshDecodeVersion: Long = 0L,
        jellyDollStateVersion: Long = 0L,
        cullWorldAnimeshByScreenSize: Boolean = false,
        maxDrawnObjects: Int = 0,
        minWorldGeometryShare: Float = 0f,
        reflectionEnabled: Boolean = false,
        waterHeight: Float = Float.NaN,
        localProbeLocalId: Long? = null,
        planarMirrorLocalId: Long? = null,
        friendIdsVersion: Long = 0L,
        maxAvatarDistanceMeters: Float? = null,
        maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        alwaysShowFriends: Boolean = false,
        retainMouselookSelfForReflections: Boolean = false,
        avatarOverridesVersion: Long = 0L,
        occlusionEnabled: Boolean = false,
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ): SceneCullingResult? {
        val culling =
            peekIfFresh(
                sceneVersion = sceneVersion,
                camPos = camPos,
                drawDistanceMeters = drawDistanceMeters,
                isMouselook = isMouselook,
                filter = filter,
                selfLocalId = selfLocalId,
                blacklistVersion = blacklistVersion,
                camForward = camForward,
                minScreenSizePx = minScreenSizePx,
                viewportHeightPx = viewportHeightPx,
                fovYDegrees = fovYDegrees,
                exemptLocalIds = exemptLocalIds,
                meshDecodeVersion = meshDecodeVersion,
                jellyDollStateVersion = jellyDollStateVersion,
                cullWorldAnimeshByScreenSize = cullWorldAnimeshByScreenSize,
                maxDrawnObjects = maxDrawnObjects,
                minWorldGeometryShare = minWorldGeometryShare,
                reflectionEnabled = reflectionEnabled,
                waterHeight = waterHeight,
                localProbeLocalId = localProbeLocalId,
                planarMirrorLocalId = planarMirrorLocalId,
                friendIdsVersion = friendIdsVersion,
                maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                alwaysShowFriends = alwaysShowFriends,
                retainMouselookSelfForReflections = retainMouselookSelfForReflections,
                avatarOverridesVersion = avatarOverridesVersion,
                occlusionEnabled = occlusionEnabled,
                sunShadowVolume = sunShadowVolume,
                projectorShadowFrustums = projectorShadowFrustums,
            ) ?: return null
        latest = null
        return culling
    }

    /**
     * Submit an async predictive texture preload pass (indexed [PredictiveTexturePreloader.tick] +
     * [SharedRenderResourcePool.pumpAsyncStreams]) if idle; drops overlapping submissions while a
     * prior preload pass is still running so work never backs up.
     *
     * Returns `true` if the task was scheduled, `false` if dropped or already shut down.
     */
    fun schedulePredictivePreload(
        preloader: PredictiveTexturePreloader,
        pose: CameraPose,
        aspect: Float,
        viewportFovDegrees: Float,
        drawDistanceMeters: Float,
        scene: SceneStore,
        selfId: UUID?,
        nowMs: Long,
        sharedPool: SharedRenderResourcePool? = null,
        textureFetcher: TextureFetcher? = null,
        peekMaterial: (UUID) -> GltfMaterial? = { null },
        isTextureAlreadyReadyOrQueued: (UUID) -> Boolean = { false },
        isTextureAlreadyReadyOrQueuedForUsage: ((UUID, PredictiveTextureUsage) -> Boolean)? = null,
        requestMip: ((UUID, Int) -> Boolean)? = null,
        requestMipWithHint: ((PredictiveTextureRequest) -> Boolean)? = null,
        decodedMipsCount: () -> Long = { textureFetcher?.preloadedMipCount ?: 0L },
        upgradedMipsCount: () -> Long = { textureFetcher?.upgradedToFullCount ?: 0L },
        batterySaver: Boolean = false,
        policy: PredictivePreloadPolicy = PredictivePreloadPolicy(),
    ): Boolean {
        if (closed || !preloadBusy.compareAndSet(false, true)) return false
        val policySnapshot =
            if (policy.friendAvatarIds.isEmpty() && policy.jellyDolledAvatarLocalIds.isEmpty()) {
                policy
            } else {
                policy.copy(
                    friendAvatarIds = if (policy.friendAvatarIds.isEmpty()) emptySet() else HashSet(policy.friendAvatarIds),
                    jellyDolledAvatarLocalIds =
                    if (policy.jellyDolledAvatarLocalIds.isEmpty()) {
                        emptySet()
                    } else {
                        HashSet(policy.jellyDolledAvatarLocalIds)
                    },
                )
            }
        val effectiveRequestMipWithHint: (PredictiveTextureRequest) -> Boolean =
            when {
                requestMipWithHint != null -> requestMipWithHint

                requestMip != null -> { req -> requestMip(req.textureId, req.targetMaxDimension) }

                sharedPool != null && textureFetcher != null -> { req ->
                    sharedPool.prefetchTextureMipAsync(
                        fetcher = textureFetcher,
                        id = req.textureId,
                        targetMaxDimension = req.targetMaxDimension,
                        priorityScore = req.priorityScore,
                        usageHint = req.usageHint,
                    )
                }

                else -> { _ -> false }
            }
        var submitted = false
        runCatching {
            executor.execute {
                try {
                    if (closed) return@execute
                    val queued =
                        preloader.tick(
                            pose = pose,
                            aspect = aspect,
                            viewportFovDegrees = viewportFovDegrees,
                            drawDistanceMeters = drawDistanceMeters,
                            scene = scene,
                            selfId = selfId,
                            nowMs = nowMs,
                            peekMaterial = peekMaterial,
                            isTextureAlreadyReadyOrQueued = isTextureAlreadyReadyOrQueued,
                            isTextureAlreadyReadyOrQueuedForUsage = isTextureAlreadyReadyOrQueuedForUsage,
                            requestMipWithHint = effectiveRequestMipWithHint,
                            decodedMipsCount = decodedMipsCount,
                            upgradedMipsCount = upgradedMipsCount,
                            batterySaver = batterySaver,
                            policy = policySnapshot,
                        )
                    if (closed) return@execute
                    if (sharedPool != null && textureFetcher != null) {
                        val _ = sharedPool.pumpAsyncStreams(textureFetcher)
                    }
                    if (queued.isNotEmpty() && !closed && preloader.enabled) {
                        synchronized(preloadQueueLock) {
                            if (!closed && preloader.enabled) {
                                for (req in queued) {
                                    if (queuedPreloads.size >= MAX_QUEUED_PRELOAD_IDS) {
                                        val _ = queuedPreloads.removeFirst()
                                    }
                                    queuedPreloads.addLast(QueuedPreload(req.textureId, req.usage, req.usageHint))
                                }
                            }
                        }
                    }
                } finally {
                    preloadBusy.set(false)
                }
            }
            submitted = true
        }.onFailure {
            preloadBusy.set(false)
        }
        return submitted
    }

    /** Drain up to [maxCount] queued predictive preload requests (ID + usage hint) from off-thread passes. */
    fun drainQueuedPreloadRequests(maxCount: Int = MAX_QUEUED_PRELOAD_IDS): List<QueuedPreloadRequest> = drainQueuedPreloads(maxCount).map { QueuedPreloadRequest(it.textureId, it.usageHint) }

    /** Drain up to [maxCount] texture IDs newly queued by off-thread predictive preload passes. */
    fun drainQueuedPreloadIds(maxCount: Int = MAX_QUEUED_PRELOAD_IDS): List<UUID> = drainQueuedPreloads(maxCount).map { it.textureId }

    /** Drain up to [maxCount] queued preload entries with their color-usage hints into [out]. */
    fun drainQueuedPreloadIds(
        out: MutableCollection<QueuedPreload>,
        maxCount: Int = MAX_QUEUED_PRELOAD_IDS,
    ): Int {
        if (maxCount <= 0) return 0
        synchronized(preloadQueueLock) {
            if (queuedPreloads.isEmpty()) return 0
            val count = minOf(maxCount, queuedPreloads.size)
            repeat(count) {
                val _ = out.add(queuedPreloads.removeFirst())
            }
            return count
        }
    }

    /** Drain up to [maxCount] queued preload entries carrying texture IDs and color-usage hints. */
    fun drainQueuedPreloads(maxCount: Int = MAX_QUEUED_PRELOAD_IDS): List<QueuedPreload> {
        if (maxCount <= 0) return emptyList()
        val out = ArrayList<QueuedPreload>(minOf(maxCount, MAX_QUEUED_PRELOAD_IDS))
        val _ = drainQueuedPreloadIds(out, maxCount)
        return out
    }

    /** Discard any buffered preload texture IDs (e.g. when preloading is toggled off). */
    fun clearQueuedPreloadIds() {
        synchronized(preloadQueueLock) {
            queuedPreloads.clear()
        }
    }

    fun invalidate() {
        synchronized(cullLock) {
            cullGeneration++
            pendingCullRequest = null
            activeCullKey = null
            latest = null
        }
        clearQueuedPreloadIds()
    }

    fun shutdown() {
        closed = true
        synchronized(cullLock) {
            cullGeneration++
            pendingCullRequest = null
            activeCullKey = null
            latest = null
        }
        clearQueuedPreloadIds()
        executor.shutdownNow()
    }

    internal fun awaitIdleForTest(timeoutMs: Long): Boolean {
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(0L))
        while (true) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()).coerceAtLeast(1L)
            val barrierOk =
                runCatching {
                    executor.submit {}.get(remainingMs, TimeUnit.MILLISECONDS)
                    true
                }.getOrDefault(false)
            if (!barrierOk) return false
            val idle =
                synchronized(cullLock) {
                    closed || (!cullRunning && pendingCullRequest == null)
                }
            if (idle) return true
            if (System.nanoTime() >= deadlineNanos) return false
        }
    }

    fun awaitPredictivePreloadIdleForTest(timeoutMs: Long): Boolean = awaitIdleForTest(timeoutMs)

    internal fun awaitTerminationForTest(timeoutMs: Long): Boolean = executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)

    companion object {
        const val MAX_QUEUED_PRELOAD_IDS: Int = 128

        /** Default squared camera position tolerance (1.5m)^2 before cache invalidation. */
        const val DEFAULT_TOLERANCE_METERS_SQ: Float = 2.25f

        /** Minimum cosine similarity between cached and current camera forward (~4.05°). */
        const val DEFAULT_FORWARD_DOT_THRESHOLD: Float = 0.9975f

        /** Maximum tolerated drift in resolved screen-size pixel threshold before cache invalidation. */
        const val MIN_SCREEN_SIZE_PX_TOLERANCE: Float = 0.05f

        /** Maximum tolerated viewport height change (in pixels) before cache invalidation. */
        const val VIEWPORT_HEIGHT_TOLERANCE_PX: Int = 16

        /** Maximum tolerated vertical FOV change (in degrees) before cache invalidation. */
        const val FOV_TOLERANCE_DEGREES: Float = 1.0f

        /** Maximum tolerated drift in reserved world-geometry quota share before cache invalidation. */
        const val MIN_WORLD_GEOMETRY_SHARE_TOLERANCE: Float = 1e-4f

        /** Maximum tolerated water-height change (in meters) before reflection culling cache invalidation. */
        const val WATER_HEIGHT_TOLERANCE_METERS: Float = 0.05f

        /** Maximum tolerated sun-shadow culling radius change (in meters) before cache invalidation. */
        const val SUN_SHADOW_RADIUS_TOLERANCE_METERS: Float = 0.5f

        /** Maximum tolerated sun-shadow tiny-object cutoff change (in meters) before cache invalidation. */
        const val SUN_SHADOW_TINY_RADIUS_TOLERANCE_METERS: Float = 0.05f

        val DEFAULT_CAM_FORWARD: Vec3 = Vec3(0f, 1f, 0f)

        private fun matchesCullingKey(
            cachedSceneVersion: Long,
            cachedCamPos: Vec3,
            cachedCamForward: Vec3,
            cachedDrawDistanceMeters: Float,
            cachedIsMouselook: Boolean,
            cachedFilter: RenderDebugFilter,
            cachedSelfLocalId: Long?,
            cachedBlacklistVersion: Long,
            cachedMinScreenSizePx: Float,
            cachedViewportHeightPx: Int,
            cachedFovYDegrees: Float,
            cachedExemptLocalIds: Set<Long>,
            cachedMeshDecodeVersion: Long,
            cachedJellyDollStateVersion: Long,
            cachedCullWorldAnimeshByScreenSize: Boolean,
            cachedMaxDrawnObjects: Int,
            cachedMinWorldGeometryShare: Float,
            cachedReflectionEnabled: Boolean,
            cachedWaterHeight: Float,
            cachedLocalProbeLocalId: Long?,
            cachedPlanarMirrorLocalId: Long?,
            cachedFriendIdsVersion: Long,
            cachedMaxAvatarDistanceMeters: Float?,
            cachedMaxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
            cachedAlwaysShowFriends: Boolean = false,
            cachedRetainMouselookSelfForReflections: Boolean = false,
            cachedAvatarOverridesVersion: Long = 0L,
            cachedOcclusionEnabled: Boolean = false,
            cachedSunShadowVolume: SunShadowCullingVolume? = null,
            cachedProjectorShadowFrustums: List<FrustumCuller> = emptyList(),
            sceneVersion: Long,
            camPos: Vec3,
            drawDistanceMeters: Float,
            isMouselook: Boolean,
            filter: RenderDebugFilter,
            selfLocalId: Long?,
            blacklistVersion: Long,
            toleranceMetersSq: Float,
            camForward: Vec3,
            minForwardDot: Float,
            minScreenSizePx: Float,
            viewportHeightPx: Int,
            fovYDegrees: Float,
            exemptLocalIds: Set<Long>,
            meshDecodeVersion: Long,
            jellyDollStateVersion: Long,
            cullWorldAnimeshByScreenSize: Boolean,
            maxDrawnObjects: Int,
            minWorldGeometryShare: Float,
            reflectionEnabled: Boolean,
            waterHeight: Float,
            localProbeLocalId: Long?,
            planarMirrorLocalId: Long?,
            friendIdsVersion: Long,
            maxAvatarDistanceMeters: Float?,
            maxAttachmentsPerAvatar: Int = app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
            alwaysShowFriends: Boolean = false,
            retainMouselookSelfForReflections: Boolean = false,
            avatarOverridesVersion: Long = 0L,
            occlusionEnabled: Boolean = false,
            sunShadowVolume: SunShadowCullingVolume? = null,
            projectorShadowFrustums: List<FrustumCuller> = emptyList(),
        ): Boolean {
            if (cachedSceneVersion != sceneVersion) return false
            if (cachedBlacklistVersion != blacklistVersion) return false
            if (cachedFriendIdsVersion != friendIdsVersion) return false
            if (cachedMaxAvatarDistanceMeters != maxAvatarDistanceMeters) return false
            if (cachedMaxAttachmentsPerAvatar != maxAttachmentsPerAvatar) return false
            if (cachedAlwaysShowFriends != alwaysShowFriends) return false
            if (cachedRetainMouselookSelfForReflections != retainMouselookSelfForReflections) return false
            if (cachedAvatarOverridesVersion != avatarOverridesVersion) return false
            if (cachedOcclusionEnabled != occlusionEnabled) return false
            if ((cachedSunShadowVolume != null) != (sunShadowVolume != null)) return false
            if (cachedSunShadowVolume != null && sunShadowVolume != null) {
                if (!(abs(cachedSunShadowVolume.radiusMeters - sunShadowVolume.radiusMeters) <= SUN_SHADOW_RADIUS_TOLERANCE_METERS)) {
                    return false
                }
                if (!(abs(cachedSunShadowVolume.tinyObjectRadiusMeters - sunShadowVolume.tinyObjectRadiusMeters) <= SUN_SHADOW_TINY_RADIUS_TOLERANCE_METERS)) {
                    return false
                }
                val sdx = cachedSunShadowVolume.center.x - sunShadowVolume.center.x
                val sdy = cachedSunShadowVolume.center.y - sunShadowVolume.center.y
                val sdz = cachedSunShadowVolume.center.z - sunShadowVolume.center.z
                if (sdx * sdx + sdy * sdy + sdz * sdz > toleranceMetersSq) return false
            }
            if (cachedProjectorShadowFrustums.size != projectorShadowFrustums.size) return false
            for (i in cachedProjectorShadowFrustums.indices) {
                if (!cachedProjectorShadowFrustums[i].approximatelyEquals(projectorShadowFrustums[i])) return false
            }
            if (cachedMeshDecodeVersion != meshDecodeVersion) return false
            if (cachedJellyDollStateVersion != jellyDollStateVersion) return false
            if (cachedCullWorldAnimeshByScreenSize != cullWorldAnimeshByScreenSize) return false
            if (cachedMaxDrawnObjects != maxDrawnObjects) return false
            if (cachedReflectionEnabled != reflectionEnabled) return false
            if (reflectionEnabled && !(abs(cachedWaterHeight - waterHeight) <= WATER_HEIGHT_TOLERANCE_METERS)) return false
            if (cachedLocalProbeLocalId != localProbeLocalId) return false
            if (cachedPlanarMirrorLocalId != planarMirrorLocalId) return false
            if (!(abs(cachedMinWorldGeometryShare - minWorldGeometryShare) <= MIN_WORLD_GEOMETRY_SHARE_TOLERANCE)) return false
            if (cachedDrawDistanceMeters != drawDistanceMeters) return false
            if (cachedIsMouselook != isMouselook) return false
            if (cachedFilter != filter) return false
            if (cachedSelfLocalId != selfLocalId) return false
            if (!(abs(cachedMinScreenSizePx - minScreenSizePx) <= MIN_SCREEN_SIZE_PX_TOLERANCE)) return false
            if (abs(cachedViewportHeightPx - viewportHeightPx) > VIEWPORT_HEIGHT_TOLERANCE_PX) return false
            if (!(abs(cachedFovYDegrees - fovYDegrees) <= FOV_TOLERANCE_DEGREES)) return false
            if (cachedExemptLocalIds != exemptLocalIds) return false
            val normalizedForward = normalizeForward(camForward)
            if (cachedCamForward.dot(normalizedForward) < minForwardDot) return false
            val dx = cachedCamPos.x - camPos.x
            val dy = cachedCamPos.y - camPos.y
            val dz = cachedCamPos.z - camPos.z
            return (dx * dx + dy * dy + dz * dz) <= toleranceMetersSq
        }

        /** Safely normalize a forward direction vector, falling back to [DEFAULT_CAM_FORWARD] when degenerate. */
        fun normalizeForward(forward: Vec3): Vec3 {
            val lenSq = forward.x * forward.x + forward.y * forward.y + forward.z * forward.z
            if (!lenSq.isFinite() || lenSq <= 1e-12f) return DEFAULT_CAM_FORWARD
            val invLen = 1f / sqrt(lenSq)
            return Vec3(forward.x * invLen, forward.y * invLen, forward.z * invLen)
        }

        /** Derive normalized camera forward direction from [pose], guarding against `pose.center == pose.eye`. */
        fun cameraForwardFromPose(pose: CameraPose): Vec3 = normalizeForward(
            Vec3(
                pose.center.x - pose.eye.x,
                pose.center.y - pose.eye.y,
                pose.center.z - pose.eye.z,
            ),
        )
    }
}

package app.linkpoint.viewer.world

import android.content.Context
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.Amblit
import app.linkpoint.core.scene.*
import com.google.android.filament.*
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** What the 3D view reports about itself, for the overlay and diagnostics. */
data class WorldStats(
    val objectsInRegion: Int = 0,
    val drawn: Int = 0,
    val meshesPending: Int = 0,
    val meshesFailed: Int = 0,
    val sculptsSkipped: Int = 0,
    val texturesPending: Int = 0,
    val avatars: Int = 0,
    val particles: Int = 0,
    val fps: Int = 0,
    /** IndirectLight rebuilds since the renderer started (IndirectLightManager). */
    val iblRebuilds: Int = 0,
    /** Reflections cubemap rebuilds since the renderer started (ReflectionsManager). */
    val reflectionsRebuilds: Int = 0,
    /** The dynamic-sky IBL flag as the renderer last applied it (design §6). */
    val dynamicSkyIbl: Boolean = true,
    /** Punctual light entities currently synced (design §6, E-3). */
    val lights: Int = 0,
)

/**
 * Draws the region with Filament: prims and meshes from the scene store, avatar placeholders,
 * particles and a water plane. Everything runs on the main thread (Choreographer).
 *
 * NOT YET RUN ON A DEVICE. It compiles and follows Filament's documented API, but nothing here has
 * been seen on a screen; the unit-tested parts are the geometry and decoding in :core.
 */
class WorldRenderer(
    private val context: Context,
    private val session: ViewerSession,
    private val meshes: MeshFetcher,
    textureFetcher: app.linkpoint.core.image.TextureFetcher,
    private val sculpts: SculptFetcher,
    private val materialFetcher: MaterialFetcher,
) :
    SurfaceHolder.Callback, Choreographer.FrameCallback {

    private val engine: Engine = Engine.create(Engine.Backend.OPENGL)
    private val renderer: Renderer = engine.createRenderer()
    private val scene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private var swapChain: SwapChain? = null
    private val materials = Materials(engine, context)
    private val gpuTextures = GpuTextures(engine, textureFetcher)
    private val textureFetcherRef = textureFetcher
    val lighting = Lighting()
    private var skybox: Skybox = Skybox.Builder().color(lighting.sky[0], lighting.sky[1], lighting.sky[2], 1f).build(engine)
    // The flat-colour skybox above is the background until the first cubemap skybox
    // installs; ReflectionsManager owns its destruction from here on (WorldRenderer
    // only keeps calling setColor on it while reflections.installed is false). The
    // var (not val): turning the dynamic-sky flag off replaces it with the fresh
    // flat skybox ReflectionsManager.uninstall returns.

    internal class Drawn(val entity: Int, val signature: Int, val faces: List<GpuFace>, val apps: List<FaceAppearance?>, val owner: Scene) {
        var tx = FloatArray(16)
        val applied = arrayOfNulls<UUID>(faces.size)
        /** Resolved-PBR fingerprint per face (design §6, step 4): refreshTextures
         * re-applies the instance when this moves, so a material asset that arrives
         * after the face was built still lands its factors/texture/transform.
         * MIN_VALUE is the never-applied sentinel — a real fingerprint can be any
         * Int, but the first refresh always applies anyway (buildDrawn's instance
         * already carries the same resolve), so a collision costs nothing. */
        val pbrFp = IntArray(faces.size) { Int.MIN_VALUE }
        /** The effective texture id per face for the other three PBR channels
         * (design §6, step 5), tracked separately from [applied] (base colour):
         * a channel whose texture is still downloading must not block the face's
         * other channels, and its id stays unrecorded until its texture binds, so
         * the next sync re-applies the face with it. A null entry means the slot
         * has no texture (or it has not bound yet). */
        val appliedNormal = arrayOfNulls<UUID>(faces.size)
        val appliedMr = arrayOfNulls<UUID>(faces.size)
        val appliedEmissive = arrayOfNulls<UUID>(faces.size)
    }

    private val drawn = HashMap<Long, Drawn>()
    /**
     * Punctual light entities (design §6, E-3 renderer remainder): localId →
     * Filament entity, with the last applied spec per localId so a sync only
     * re-issues what moved (same applied-spec pattern as [Drawn.applied]).
     * A point↔spot flip has no `LightManager.setType`, so it destroys and
     * recreates the entity. The same rebuild applies to a shadow-slot flip:
     * Filament 1.53.4 `LightManager` has no `setCastShadows` (only
     * `Builder.castShadows`, `LightManager.h:465`), so winning or losing one
     * of the 2 spot shadow slots rebuilds the entity — tracked in
     * [appliedLightShadow] beside the spec.
     */
    private val lightEntities = HashMap<Long, Int>()
    private val appliedLightSpecs = HashMap<Long, FilamentLightSpec>()
    private val appliedLightShadow = HashMap<Long, Boolean>()
    /**
     * Light fade state (design §6, E-3 fade): the [NearbyLightFader] holds
     * the viewer's per-light fade times; [appliedLightVisibility] is the
     * last visibility uploaded per entity, so a sync only re-issues the
     * intensity when the fade moved. [lastLightRegionHandle] resets the
     * fader on region change — localIds are per-region, and a reused id
     * must not inherit the old region's fade state.
     */
    private val lightFader = NearbyLightFader()
    private val appliedLightVisibility = HashMap<Long, Float>()
    private var lastLightRegionHandle = 0L
    private val primCache = HashMap<PrimParams, List<GpuFace>>()
    private val meshCache = HashMap<Pair<UUID, String>, List<GpuFace>>()
    private val sculptCache = HashMap<String, List<GpuFace>>()
    private val emitters = HashMap<Long, Pair<Int, ParticleEmitter>>()
    private val tm get() = engine.transformManager
    private val rm get() = engine.renderableManager

    private val environmentRenderer = EnvironmentRenderer(engine, scene, materials, gpuTextures)
    private val ibl = IndirectLightManager()
    private val reflections = ReflectionsManager(skybox)
    /**
     * The directional sun light for the lit material (design §6, Lumiya P3 s31 splice,
     * step 5). A lit material with no light in the scene is black, and with the
     * dynamic-sky toggle off the IndirectLight is gone — so the sun must be a real
     * scene light, not a shader parameter. Direction and colour follow [lighting],
     * which EnvironmentRenderer updates from the same sample each sync; the intensity
     * is a normalized (non-physical) 3.0, in the same family as the noon IBL
     * intensity (~1.5) — see the design note, not Filament physical lux.
     */
    private val sunEntity = EntityManager.get().create()
    private val lm get() = engine.lightManager
    /**
     * Applied sun shadow state (design §6, E-7): the last shadow options
     * the sun entity was given, and the last `setShadowCaster` value.
     * Both start null so the first [syncEnvironment] applies the options
     * and the toggle once; afterwards the options are re-applied only
     * when they moved past [SUN_SPLIT_APPLY_EPSILON] and the toggle is
     * re-issued only when the enabled state flipped.
     */
    private var appliedSunShadowOptions: SunShadowOptions? = null
    private var appliedSunShadowCaster: Boolean? = null
    private var appliedGlowBloom: GlowBloomOptions? = null
    private var viewportWidth = 1
    private var viewportHeight = 1
    private val terrain = TerrainRenderer(engine, scene, materials, gpuTextures)
    private val particleBatches = HashMap<Pair<UUID, Boolean>, Pair<ParticleBatch, MaterialInstance>>()
    private val particleTextureApplied = HashSet<Pair<UUID, Boolean>>()

    // Orbit camera around our avatar.
    @Volatile var yaw = 0f          // direction the camera looks, radians, 0 = +X
    @Volatile var pitch = 0.35f     // radians above the horizon the camera sits
    @Volatile var distance = 8f
    /**
     * Dynamic-sky IBL flag (design §6; Settings → Graphics, default on). Written from
     * the UI thread (WorldScreen collects ViewerHost.dynamicSkyIbl); read on the render
     * thread in [syncEnvironment], which performs the transition itself — off tears the
     * IndirectLight and the cubemap skybox down, on rebuilds them on the next sync —
     * so no cross-thread teardown ever happens.
     */
    @Volatile var dynamicSkyIbl: Boolean = true
    /**
     * Shadow detail (design §6, E-7 sun shadows + E-3 spot shadows;
     * Settings → Graphics): the viewer's `RenderShadowDetail` — 0 None,
     * 1 Sun/Moon, 2 Sun/Moon + Projectors. Default 2 (viewer default);
     * sun shadows run iff ≥ 1 (the Filament CSM, [syncSunShadows]),
     * spot shadows run iff ≥ 2. Written from the UI thread (WorldScreen
     * collects ViewerHost.shadowDetail); read on the render thread in
     * [syncLights] (spots) and [syncEnvironment] (sun).
     */
    @Volatile var shadowDetail: Int = SHADOW_DETAIL_DEFAULT

    /**
     * Glow / bloom (design §6, E-5; Settings → Graphics): the viewer's
     * `RenderGlow`. Default on (viewer default); off restores the
     * post-processing-off view. Written from the UI thread (WorldScreen
     * collects ViewerHost.glowOn); read on the render thread in
     * [syncEnvironment] via [syncGlow].
     */
    @Volatile var glowOn: Boolean = GLOW_DEFAULT

    // ---- HUD state (Lumiya parity; rendered by [hudRenderer]) -------------------------------
    /**
     * The worn HUD currently displayed, or null. Written by [selectHud] (UI thread
     * and the sync below); read on the render thread. Lumiya displays ONE HUD.
     */
    @Volatile var displayedHudId: Long? = null; private set
    /** The user's HUD scale factor (Lumiya's hudScaleFactor; 1 = Lumiya's default fit). */
    @Volatile var hudScaleFactor: Float = 1f
    /** The user's HUD pan, in view units: X is screen-horizontal (feeds HUD y), Y screen-vertical (feeds HUD z). */
    @Volatile var hudOffsetX: Float = 0f
    @Volatile var hudOffsetY: Float = 0f
    /** The worn HUDs the picker offers, refreshed on the object sync cadence. */
    @Volatile var wornHuds: List<HudOption> = emptyList(); private set
    private var lastWornHudIds: Set<Long> = emptySet()
    private val hudRenderer = HudRenderer(engine, session, meshes, sculpts, this)

    /**
     * Display [id] (null hides the HUD). Switching HUDs resets the scale and
     * offsets, exactly as Lumiya's displayHUD does.
     */
    fun selectHud(id: Long?) {
        if (id == displayedHudId) return
        displayedHudId = id
        hudScaleFactor = 1f
        hudOffsetX = 0f
        hudOffsetY = 0f
    }

    /**
     * Lumiya's worn-HUD discovery (selectHUDtoDisplay's list): our own avatar's
     * children whose attachment point is a HUD point, minus the ones whose name
     * starts with '#' (the worn-but-hidden convention). When the worn set goes
     * from empty to exactly one, that HUD displays itself — Lumiya's one-HUD
     * convenience, applied at wear time. A displayed HUD that is detached (or
     * whose set otherwise stops containing it) is hidden.
     */
    private fun updateWornHuds(all: List<SimObject>) {
        val me = ownLocalId
        if (me == null) { wornHuds = emptyList(); lastWornHudIds = emptySet(); return }
        val list = all.filter { it.parentId == me && AttachmentPoint.isHud(it.attachmentPoint) }
            .mapNotNull { o ->
                val point = AttachmentPoint.of(o.attachmentPoint) ?: return@mapNotNull null
                val name = o.fullId?.let { session.knownName(it) }
                if (name != null && name.startsWith("#")) return@mapNotNull null
                HudOption(o.localId, o.attachmentPoint, name ?: "HUD · ${point.name}", point.name)
            }
        wornHuds = list
        val ids = list.map { it.localId }.toSet()
        val current = displayedHudId
        if (current != null && current !in ids) selectHud(null)
        else if (current == null && lastWornHudIds.isEmpty() && ids.size == 1) selectHud(ids.first())
        lastWornHudIds = ids
    }

    private var lastVersion = -1L
    private var lastSync = 0L
    private var lastFrame = 0L
    private var frames = 0
    private var fpsClock = 0L
    @Volatile var stats = WorldStats(); private set
    private var started = false
    private var aspect = 1.0

    init {
        view.scene = scene
        view.camera = camera
        view.isPostProcessingEnabled = false // materials already output display-ready colour; syncGlow turns it on (with LINEAR tone mapping) iff glow is on, so bloom can run
        scene.skybox = skybox
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(lighting.lightColor[0], lighting.lightColor[1], lighting.lightColor[2])
            .intensity(SUN_INTENSITY)
            .direction(-lighting.lightDir[0], -lighting.lightDir[1], -lighting.lightDir[2])
            // Shadowless at build: the first syncEnvironment applies the
            // Filament CSM options (design §6, E-7, [syncSunShadows]) once
            // the viewport is known, and toggles the caster with
            // setShadowCaster whenever the detail level flips.
            .castShadows(false)
            .build(engine, sunEntity)
        scene.addEntity(sunEntity)
    }

    // ---- surface and frame loop ---------------------------------------------------------------

    fun attach(sv: SurfaceView) {
        sv.holder.addCallback(this)
        sv.setOnTouchListener(Touch())
    }

    fun start() { if (!started) { started = true; Choreographer.getInstance().postFrameCallback(this) } }
    fun stop() { started = false; Choreographer.getInstance().removeFrameCallback(this) }

    @Volatile private var destroyed = false

    override fun surfaceCreated(holder: SurfaceHolder) { if (!destroyed) swapChain = engine.createSwapChain(holder.surface) }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (destroyed) return
        view.viewport = Viewport(0, 0, width, height)
        viewportWidth = width
        viewportHeight = height
        aspect = width.toDouble() / height.coerceAtLeast(1)
        camera.setProjection(60.0, aspect, CAMERA_NEAR.toDouble(), CAMERA_FAR.toDouble(), Camera.Fov.VERTICAL)
        hudRenderer.setViewport(width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (destroyed) return
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = null
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!started) return
        Choreographer.getInstance().postFrameCallback(this)
        val sc = swapChain ?: return
        val dt = if (lastFrame == 0L) 0.016f else ((frameTimeNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        lastFrame = frameTimeNanos
        update(dt, frameTimeNanos)
        if (renderer.beginFrame(sc, frameTimeNanos)) {
            renderer.render(view)
            hudRenderer.render(renderer) // the HUD view composites over the world in the same frame
            renderer.endFrame()
        }
        frames++
        if (frameTimeNanos - fpsClock > 1_000_000_000L) { stats = stats.copy(fps = frames); frames = 0; fpsClock = frameTimeNanos }
    }

    // ---- per-frame update ---------------------------------------------------------------------

    private var targetX = 128f; private var targetY = 128f; private var targetZ = 30f
    private val camPos = FloatArray(3)

    private fun update(dt: Float, now: Long) {
        // Follow our own avatar object when the simulator is streaming it, else the handshake position.
        val own = ownLocalId?.let { session.scene.get(it) }
        val ownPos = own?.let { session.scene.worldTransform(it)?.first }
        val rp = session.region.value?.position
        if (ownPos != null) { targetX = ownPos.x; targetY = ownPos.y; targetZ = ownPos.z }
        else if (rp != null) { targetX = rp[0]; targetY = rp[1]; targetZ = rp[2] }

        val cp = cos(pitch); val sp = sin(pitch)
        val cy = cos(yaw); val sy = sin(yaw)
        val tz = targetZ + 1f
        camPos[0] = targetX - distance * cp * cy; camPos[1] = targetY - distance * cp * sy; camPos[2] = tz + distance * sp
        camera.lookAt(camPos[0].toDouble(), camPos[1].toDouble(), camPos[2].toDouble(), targetX.toDouble(), targetY.toDouble(), tz.toDouble(), 0.0, 0.0, 1.0)

        gpuTextures.beginFrame()
        // Object-media frames (design §6, Phase 5 playback): drain the
        // session's decoded frames and upload each dirty rect into its media
        // texture; prune textures idle past the viewer's 30 s rule. A face
        // shows its diffuse texture until its first frame lands, because
        // gpuTextures.get(mediaId) returns null until the texture is
        // registered — the viewer's setPlaying gate.
        gpuTextures.pruneMediaTextures(System.currentTimeMillis())
        for (event in session.drainMediaFrames()) {
            val impl = session.mediaImplFor(event.objectId, event.faceIndex) ?: continue
            if (gpuTextures.updateMediaFrame(impl.mediaTextureId, event.frame, impl.backgroundColorArgb, impl.needsNewTexture)) {
                session.markMediaTextureCreated(event.objectId, event.faceIndex)
            }
        }
        val v = session.scene.version
        if (v != lastVersion || now - lastSync > 500_000_000L) {
            lastVersion = v; lastSync = now
            syncObjects()
        }
        hudRenderer.sync()
        // Lights tick every frame, not on the 500 ms object cadence: the
        // fade (LIGHT_FADE_TIME = 0.2 s) advances by the frame interval,
        // so a cadence-gated tick would jump 0 -> 1 in a single sync.
        syncLights(dt)
        val region = session.region.value
        if (region != null && region.handle != 0L) {
            terrain.setLight(lighting, targetX, targetY, targetZ)
            terrain.update(session.heightmap, region.terrain, region.gridX, region.gridY, now)
            terrain.updateDetail(region.terrain)
        }
        syncEnvironment(now)
        stepParticles(dt)
    }

    private var ownLocalId: Long? = null
    private var particleObjects: List<Long> = emptyList()

    private fun syncObjects() {
        val all = session.scene.snapshot()
        val me = session.selfId
        ownLocalId = if (me == null) null else all.firstOrNull { it.isAvatar && it.fullId == me }?.localId
        updateWornHuds(all)
        particleObjects = all.filter { it.particles != null }.map { it.localId }
        val keep = HashSet<Long>()
        var avatars = 0; var pending = 0; var failed = 0; var skippedSculpts = 0
        val candidates = ArrayList<Pair<SimObject, Triple<Vec3, Quat, Float>>>()
        for (o in all) {
            if (o.isAvatar) avatars++
            val root = session.scene.root(o) ?: continue
            // Attachments (anything parented to an avatar) need the avatar skeleton; not drawn
            // in the world. HUD attachments are the exception: they never enter this pass —
            // the displayed one is drawn screen-space by HudRenderer instead (Lumiya's split).
            if (root.isAvatar && root.localId != o.localId) continue
            val wt = session.scene.worldTransform(o) ?: continue
            val dx = wt.first.x - camPos[0]; val dy = wt.first.y - camPos[1]; val dz = wt.first.z - camPos[2]
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 > MAX_DISTANCE * MAX_DISTANCE) continue
            candidates += o to Triple(wt.first, wt.second, d2)
        }
        candidates.sortBy { it.second.third }
        var created = 0
        var drawnCount = 0
        for ((o, t) in candidates) {
            if (drawnCount >= MAX_OBJECTS) break
            // Mesh LOD (design §6, session 235): the distance-appropriate LOD is part of
            // the signature, so approaching an object rebuilds it at a higher LOD and
            // retreating drops it again — the viewer has no hysteresis either.
            val dist = sqrt(t.third)
            val meshLod = if (o.sculpt?.kind == SculptKind.MESH) MeshLod.selectLodName(dist, meshRadius(o), lodFactor) else null
            val sig = signature(o, meshLod)
            var d = drawn[o.localId]
            if (d != null && d.signature != sig) { destroyDrawn(d); drawn.remove(o.localId); d = null }
            if (d == null) {
                if (created >= MAX_CREATE_PER_SYNC) { keep += o.localId; continue }
                val faces = facesFor(o, dist)
                if (faces == null) {
                    when {
                        o.sculpt?.kind == SculptKind.MESH -> if (meshes.failure(o.sculpt!!.assetId) != null) failed++ else pending++
                        o.sculpt != null -> if (sculpts.failure(o.sculpt!!.assetId) != null) skippedSculpts++ else pending++
                    }
                    continue
                }
                d = buildDrawn(o, sig, faces) ?: continue
                drawn[o.localId] = d
                created++
            }
            keep += o.localId
            drawnCount++
            refreshTextures(d, o)
            val scale = if (o.isAvatar) Vec3(AVATAR_WIDTH, AVATAR_WIDTH, AVATAR_HEIGHT) else o.scale
            val m = Geometry.transform(t.first.x, t.first.y, t.first.z, t.second.x, t.second.y, t.second.z, t.second.w, scale.x, scale.y, scale.z)
            if (!m.contentEquals(d.tx)) { tm.setTransform(tm.getInstance(d.entity), m); d.tx = m }
        }
        val it = drawn.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in keep) { destroyDrawn(e.value); it.remove() }
        }
        stats = stats.copy(objectsInRegion = all.size, drawn = drawn.size, meshesPending = pending, meshesFailed = failed, sculptsSkipped = skippedSculpts, avatars = avatars, texturesPending = textureFetcherRef.pending)
    }

    /**
     * Punctual lights (design §6, E-3 renderer remainder + fade): the nearby
     * lights become Filament point/spot entities, ticked EVERY frame (the
     * fade advances by the frame interval — see the cadence note in
     * [update]). Selection is the deferred-mode `selectNearbyLights` (farClip
     * 256f, cap 256 — the trunk's batching; Filament forward+ clusters all
     * scene lights, so there is no 16-per-pass batching to do), wrapped in
     * the [NearbyLightFader]'s UPDATE/FIND/INSERT/TICK so a light fades in
     * over LIGHT_FADE_TIME instead of popping, and a light that leaves
     * range keeps fading out rather than vanishing. The trunk is a forward
     * renderer, so the fade scales entity intensity per frame (the
     * `setupHWLights` forward-path behaviour) — it does not gate
     * membership the way the viewer's deferred path does. Attached lights
     * are included via their world transform (the viewer renders attached
     * lights when `sRenderAttachedLights`); HUD attachments are now
     * distinguishable (the attach-point decode landed with the HUD work),
     * but their lights still illuminate from the avatar's position here —
     * excluding them is a follow-up, not part of the HUD presentation.
     * Movement/selection are not tracked by the trunk, so `isMoving`/
     * `isSelected` stay false.
     *
     * Per-frame cost is one scene snapshot (a reference copy) plus a
     * world transform per light-bearing object — light-bearing objects are
     * rare, and the entity reconcile only re-issues what moved (spec
     * change) or what faded (intensity change).
     */
    private fun syncLights(dt: Float) {
        val regionHandle = session.region.value?.handle ?: 0L
        if (regionHandle != lastLightRegionHandle) {
            lastLightRegionHandle = regionHandle
            lightFader.reset()
        }
        val cam = Vec3(camPos[0], camPos[1], camPos[2])
        val candidates = ArrayList<LightCandidate>()
        // Projector inputs (design §6, E-3 material pass): rotation + scale +
        // image block per light, for the bound-projector resolve below.
        // worldTransform composes position/rotation only — the projector uses
        // the object's own scale, the viewer's setupSpotLight reading.
        val projectorInputs = HashMap<Long, Triple<Quat, Vec3, LightImageParams>>()
        for (o in session.scene.snapshot()) {
            val light = o.light ?: continue
            val wt = session.scene.worldTransform(o) ?: continue
            candidates += LightCandidate(o.localId, wt.first, light, rotation = wt.second, lightImage = o.lightImage)
            o.lightImage?.let { projectorInputs[o.localId] = Triple(wt.second, o.scale, it) }
        }
        val faded = lightFader.update(candidates, cam, LIGHT_FAR_CLIP, deferred = true, frameIntervalSeconds = dt)
        val specs = resolveFilamentLights(faded.map {
            NearbyLight(it.localId, it.position, it.params, it.distance, it.rotation, it.lightImage)
        })
        // Projector pass (design §6, E-3 material pass): prefetch each textured
        // spot's projection texture so the material-side `postLighting` term can
        // bind it when resident. `get` returns null while downloading /
        // decoding / failed and retries on the next sync — the same
        // no-back-off policy as the other binds; a resident texture is a
        // HashMap hit that marks it used-this-frame (eviction protection).
        // Residency is remembered here so the bound-projector resolve below
        // (and the width it needs for PROJECTOR_LOD) costs no second fetch.
        val residentProjectorTextures = HashMap<UUID, GpuTexture>()
        for (spec in specs) {
            val tex = spec.projectionTexture ?: continue
            gpuTextures.get(tex)?.let { residentProjectorTextures[tex] = it }
        }
        // The bound projector is the FIRST textured spot in selection order
        // (closest-first) whose texture is resident. Its Filament entity is
        // suppressed below — the light IS the material term — and it is
        // excluded from the spot shadow slots: no shadow map exists for a
        // suppressed entity, and the next spots still win shadows.
        val projectorCandidates = specs.mapNotNull { spec ->
            val (rotation, scale, image) = projectorInputs[spec.localId] ?: return@mapNotNull null
            if (!spec.isSpot || spec.projectionTexture == null) null
            else ProjectorCandidate(spec, image, rotation, scale)
        }
        val projector = selectBoundProjector(projectorCandidates) { residentProjectorTextures[it]?.width }
        val projectorTexture = projector?.let { residentProjectorTextures[it.texture]?.texture }
        // Spot shadow slots (design §6, E-3 spot shadows): the ≤ 2 winning
        // spots by projected pixel area, gated on shadowDetail ≥ 2. The
        // camera forward axis is the lookAt direction (target − camPos).
        val camAt = (Vec3(targetX, targetY, targetZ + 1f) - cam).normalized()
        val shadowWinners = selectSpotShadowLights(
            specs.filter { it.localId != projector?.localId }, cam, camAt, shadowDetail)
        val visibilityById = faded.associate { it.localId to it.visibility }
        val keep = HashSet<Long>()
        for (spec in specs) {
            // Suppressed: the bound projector's light is the material-side
            // `postLighting` term, not a Filament entity — keeping the entity
            // would double-count it, and dropping the term would leave the
            // spot dark. Skipping it here also leaves it out of `keep`, so
            // the stale sweep below destroys any entity it had.
            if (spec.localId == projector?.localId) continue
            keep += spec.localId
            val visibility = visibilityById.getValue(spec.localId)
            val castsShadow = spec.localId in shadowWinners
            val existing = lightEntities[spec.localId]
            if (existing == null) {
                lightEntities[spec.localId] = createLightEntity(spec, visibility, castsShadow)
                appliedLightSpecs[spec.localId] = spec
                appliedLightVisibility[spec.localId] = visibility
                appliedLightShadow[spec.localId] = castsShadow
            } else if (appliedLightSpecs[spec.localId] != spec || appliedLightShadow[spec.localId] != castsShadow) {
                val applied = appliedLightSpecs[spec.localId]
                if (applied == null || applied.isSpot != spec.isSpot || appliedLightShadow[spec.localId] != castsShadow) {
                    // No LightManager.setType / setCastShadows: a point↔spot
                    // flip or a shadow-slot flip rebuilds the entity.
                    destroyLightEntity(spec.localId)
                    lightEntities[spec.localId] = createLightEntity(spec, visibility, castsShadow)
                } else {
                    val li = lm.getInstance(existing)
                    if (li != 0) {
                        lm.setPosition(li, spec.position.x, spec.position.y, spec.position.z)
                        lm.setColor(li, spec.colorR, spec.colorG, spec.colorB)
                        lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                        lm.setFalloff(li, spec.falloff)
                        if (spec.isSpot) {
                            val d = spec.direction!!
                            lm.setDirection(li, d.x, d.y, d.z)
                            lm.setSpotLightCone(li, spec.spotInner, spec.spotOuter)
                        }
                    }
                }
                appliedLightSpecs[spec.localId] = spec
                appliedLightVisibility[spec.localId] = visibility
                appliedLightShadow[spec.localId] = castsShadow
            } else if (appliedLightVisibility[spec.localId] != visibility) {
                // Fade tick only: the spec is unchanged, only the visibility moved.
                val li = lm.getInstance(existing)
                if (li != 0) lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                appliedLightVisibility[spec.localId] = visibility
            }
        }
        // Collect first: destroyLightEntity removes from lightEntities, which
        // must not happen while iterating its entries.
        val stale = lightEntities.keys.filter { it !in keep }
        for (localId in stale) destroyLightEntity(localId)
        // Bind (or unbind) the projector into every lit material instance —
        // null when no textured spot is resident, which clears the term.
        materials.reproject(projector, projectorTexture)
        // Water fog (design §6, underwater bullet; session 247, E-4): push
        // the per-sync fog parameters + the live eye position into every
        // blend / masked-lit instance, every frame — the fog's eye terms
        // (e0, the ray–plane entry) move with the camera, so the ~1/s
        // environment cadence would lag them.
        materials.refog(lighting, camPos)
        stats = stats.copy(lights = lightEntities.size)
    }

    private fun createLightEntity(spec: FilamentLightSpec, visibility: Float, castsShadow: Boolean): Int {
        val entity = EntityManager.get().create()
        val b = if (spec.isSpot) LightManager.Builder(LightManager.Type.SPOT)
            else LightManager.Builder(LightManager.Type.POINT)
        b.position(spec.position.x, spec.position.y, spec.position.z)
            .color(spec.colorR, spec.colorG, spec.colorB)
            .intensityCandela(spec.intensityCandela * visibility)
            .falloff(spec.falloff)
            .castShadows(castsShadow)
        if (spec.isSpot) {
            val d = spec.direction!!
            b.direction(d.x, d.y, d.z).spotLightCone(spec.spotInner, spec.spotOuter)
        }
        b.build(engine, entity)
        scene.addEntity(entity)
        return entity
    }

    private fun destroyLightEntity(localId: Long) {
        val entity = lightEntities.remove(localId) ?: return
        appliedLightSpecs.remove(localId)
        appliedLightVisibility.remove(localId)
        appliedLightShadow.remove(localId)
        scene.remove(entity)
        lm.destroy(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
    }

    internal fun signature(o: SimObject, meshLod: String? = null): Int {
        var h = if (o.isAvatar) 1 else o.params.hashCode()
        h = h * 31 + (o.sculpt?.assetId?.hashCode() ?: 0)
        h = h * 31 + (meshLod?.hashCode() ?: 0)
        val te = o.textures
        if (te != null) {
            h = h * 31 + te.default.hashCode()
            for (f in te.explicitFaces.sorted()) h = h * 31 + f * 7 + te.face(f).hashCode()
        }
        // Per-face PBR overrides (design §6, step 3a): a 0x4175 message bumps the scene
        // version, and the changed override map must rebuild the cached Drawn.
        h = h * 31 + (session.scene.overridesFor(o.localId)?.hashCode() ?: 0)
        // Per-face base material ids (design §6, step 3b): a Full update replaces the
        // object with new ids, so the cached Drawn must rebuild to re-resolve them.
        h = h * 31 + o.materialIds.hashCode()
        return h
    }

    /** Geometry for an object, or null if it cannot be drawn (yet). */
    internal fun facesFor(o: SimObject, distance: Float): List<GpuFace>? {
        if (o.isAvatar) return primCache.getOrPut(AVATAR_SHAPE) { PrimVolume.build(AVATAR_SHAPE).faces.map { Geometry.upload(engine, it) } }
        if (o.pcode != PCode.PRIM) return null
        val s = o.sculpt
        if (s != null) {
            if (s.kind != SculptKind.MESH) {
                val key = "${s.assetId}:${s.type}"
                sculptCache[key]?.let { return it }
                if (!sculpts.request(s.assetId)) return null
                val image = sculpts.peek(s.assetId) ?: return null
                val up = listOf(Geometry.upload(engine, Sculpt.build(image, s.type)))
                sculptCache[key] = up
                return up
            }
            val lod = MeshLod.selectLodName(distance, meshRadius(o), lodFactor)
            val key = s.assetId to lod
            meshCache[key]?.let { return it }
            meshes.request(s.assetId)
            val decoded = meshes.peek(s.assetId, lod) ?: return null
            val up = decoded.faces.map { Geometry.upload(engine, it) }
            meshCache[key] = up
            return up
        }
        return primCache.getOrPut(o.params) { PrimVolume.build(o.params).faces.map { Geometry.upload(engine, it) } }
    }

    /**
     * Bounding-sphere radius of an object for LOD selection: half the length of its scale vector.
     * Trunk choice (design §6, session 235) — the viewer's radius is
     * `getVolume()->mLODScaleBias.scaledVec(getScale()).length()` (`llvovolume.cpp:calcLOD`),
     * whose `mLODScaleBias` the trunk does not model; 0.5·|scale| is the bounding sphere of
     * the scaled unit prim. Avatars never reach here (they draw as prims).
     */
    internal fun meshRadius(o: SimObject): Float = 0.5f * o.scale.length()

    /** `RenderVolumeLODFactor` (viewer default 1.0); Prefs wiring is a follow-up, not this chunk. */
    var lodFactor: Float = MeshLod.DEFAULT_LOD_FACTOR

    private fun faceApp(o: SimObject, f: GpuFace): FaceAppearance? = if (o.isAvatar) null else o.textures?.face(f.faceIndex)

    private fun instanceFor(
        o: SimObject, f: GpuFace, tex: GpuTexture?, pbr: ResolvedPbr? = null,
        normalTex: GpuTexture? = null, mrTex: GpuTexture? = null, emissiveTex: GpuTexture? = null,
        hud: Boolean = false,
    ): MaterialInstance {
        val app = faceApp(o, f) ?: (if (o.isAvatar) AVATAR_APPEARANCE else WHITE_APPEARANCE)
        val blend = app.color[3] < 0.99f || (tex?.hasAlpha == true)
        // Avatar placeholders stay on the unlit path (design §6). Every other face
        // is routed by the lit-variant rule (design §6, step 6): MASK takes the
        // masked lit variant regardless of TE alpha, OPAQUE takes the opaque lit
        // material when actually opaque, BLEND/fullbright/glow stay unlit.
        // The resolve runs for every non-avatar face now (it used to run only
        // inside the lit branch): the variant decision needs the alpha mode, and
        // resolvePbr is cheap once started (request + peek).
        // HUD faces skip the lit routing entirely: Lumiya draws HUD prims with
        // its flat (unlit) prim program, and the HUD scene carries no lights.
        if (!o.isAvatar && !hud) {
            val resolved = pbr ?: resolvePbr(o, f)
            // The material's KHR transform is honoured only when the material texture
            // is the sampled one (design §6, step 4); a face texture never picks up a
            // stray material transform. The same rule holds per channel for the other
            // three slots (design §6, step 5): each slot's transform is passed only
            // when that slot's material texture was bound.
            val khr = resolved?.textures?.get(TextureSlot.BASE_COLOR)
                ?.let { resolved.transforms[TextureSlot.BASE_COLOR] }
            val normalKhr = normalTex?.let { resolved?.transforms?.get(TextureSlot.NORMAL) }
            val mrKhr = mrTex?.let { resolved?.transforms?.get(TextureSlot.METALLIC_ROUGHNESS) }
            val emissiveKhr = emissiveTex?.let { resolved?.transforms?.get(TextureSlot.EMISSIVE) }
            when (LitMaterial.litVariant(app, blend, resolved?.alphaMode ?: AlphaMode.OPAQUE)) {
                LitMaterial.LitVariant.MASKED -> return materials.faceLitMasked(
                    app, tex?.texture, resolved, khr,
                    normalTex?.texture, normalKhr,
                    mrTex?.texture, mrKhr,
                    emissiveTex?.texture, emissiveKhr,
                    resolved?.alphaCutoff ?: 0.5f,
                )
                LitMaterial.LitVariant.OPAQUE -> return materials.faceLit(
                    app, tex?.texture, resolved, khr,
                    normalTex?.texture, normalKhr,
                    mrTex?.texture, mrKhr,
                    emissiveTex?.texture, emissiveKhr,
                )
                LitMaterial.LitVariant.UNLIT -> { /* falls through to the unlit path below */ }
            }
        }
        return materials.face(app, tex?.texture, blend, lighting)
    }

    /**
     * The resolved PBR values for one face (design §6, steps 3a–3b): the base material
     * asset for the face's id from the ObjectUpdate ExtraParams PARAMS_RENDER_MATERIAL
     * (0x80) block, resolved against the 0x4175 override from the scene store —
     * override → fetched base asset → sDefault, per the step-2 rule. A null UUID id
     * (or a face past the ids list) means no material: the resolve falls back to
     * sDefault under the override. Visible faces' assets are requested every frame;
     * MaterialFetcher.request is cheap once started. A face with neither id nor
     * override returns null and faceLit applies sDefault itself.
     */
    private fun resolvePbr(o: SimObject, f: GpuFace): ResolvedPbr? {
        val id = o.materialIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val override = session.scene.overridesFor(o.localId)?.get(f.faceIndex)
        if (id == null && override == null) return null
        if (id != null) materialFetcher.request(id)
        return ResolvedPbr.resolve(id?.let { materialFetcher.peek(it) }, override)
    }

    internal fun buildDrawn(o: SimObject, sig: Int, faces: List<GpuFace>, target: Scene = scene, hud: Boolean = false): Drawn? {
        if (faces.isEmpty()) return null
        val entity = EntityManager.get().create()
        tm.create(entity) // object transforms are set per frame
        val b = RenderableManager.Builder(faces.size)
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        val apps = ArrayList<FaceAppearance?>()
        for ((i, f) in faces.withIndex()) {
            apps += faceApp(o, f)
            b.geometry(i, RenderableManager.PrimitiveType.TRIANGLES, f.vb, f.ib, 0, f.indexCount)
            b.material(i, instanceFor(o, f, null, resolvePbr(o, f), hud = hud))
            val bx = f.bounds
            val ctr = bx.center; val h = bx.halfExtent
            minX = minOf(minX, ctr[0] - h[0]); minY = minOf(minY, ctr[1] - h[1]); minZ = minOf(minZ, ctr[2] - h[2])
            maxX = maxOf(maxX, ctr[0] + h[0]); maxY = maxOf(maxY, ctr[1] + h[1]); maxZ = maxOf(maxZ, ctr[2] + h[2])
        }
        b.boundingBox(Box((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2, (maxX - minX) / 2, (maxY - minY) / 2, (maxZ - minZ) / 2))
        // Spot shadows (design §6, E-3): prims cast into the ≤ 2 spot shadow
        // maps and receive them — the viewer renders prims via renderShadow
        // and every lit surface receives via the light map. The environment
        // dome keeps castShadows/receiveShadows false (EnvironmentRenderer).
        // HUD prims neither cast nor receive: the HUD scene has no lights.
        b.culling(true).castShadows(!hud).receiveShadows(!hud)
        b.build(engine, entity)
        target.addEntity(entity)
        return Drawn(entity, sig, faces, apps, target)
    }

    /**
     * Swap in textured material instances as textures finish downloading — and
     * re-apply the instance when a late-arriving material asset changes what a
     * face resolves to (design §6, step 4). The sampled texture is the effective
     * base-colour texture: the resolved material's BASE_COLOR texture when it
     * supplies one, else the face (TE) texture. A face is re-applied when the
     * effective texture id moves, or when the resolved fingerprint moves (the
     * material asset arrived after the face was built — its factors/texture/
     * transform must land too); a face whose texture is still downloading keeps
     * its old instance and retries next sync. Faces with no texture at all are
     * covered too — they re-apply on a fingerprint move, so a material asset
     * arriving on a texture-less face still updates its factors.
     *
     * The other three PBR channels (design §6, step 5) ride the same refresh: each
     * slot's effective texture is fetched through [GpuTextures] and passed to
     * [instanceFor] with its own KHR transform. A channel whose texture is still
     * downloading does NOT hold the face up — the face applies now with the
     * channels that have bound, and that channel's id stays unrecorded, so the
     * next sync re-applies the face with it. (The base-colour texture keeps the
     * stricter rule: while it is still downloading the whole face waits, as
     * before.) A failed channel texture retries every sync, like a failed base
     * texture — [GpuTextures.get] returns null for both; a failure back-off is
     * not built. A media texture on the face (design §6, media rule) rides the
     * same fetch: it is the effective base-colour / emissive id when present, so
     * it waits and retries exactly like the texture it replaces.
     */
    internal fun refreshTextures(d: Drawn, o: SimObject, hud: Boolean = false) {
        val inst = rm.getInstance(d.entity)
        for ((i, app) in d.apps.withIndex()) {
            val f = d.faces[i]
            val pbr = resolvePbr(o, f)
            val faceTexId = if (app?.hasTexture == true) app.textureId else null
            // Media override (design §6, media rule; pinned official viewer cf58687,
            // bind :84–86): a media texture on this face wins over the material's
            // base-colour and emissive textures. It is read fresh from the object
            // every sync, like the resolve — a media texture starting, changing or
            // stopping moves the effective id, and the applied-id comparison below
            // re-applies the face. The KHR transforms stay the material's own
            // (instanceFor keys them on the material texture existing, not on which
            // texture was sampled), matching the viewer's unchanged transform
            // uniforms. A face past the media list, or a null id, has no media.
            val mediaId = o.mediaTextureIds.getOrNull(i)?.takeUnless { it == FaceAppearance.NULL_ID }
            val effectiveId = effectiveBaseColorTexture(pbr, faceTexId, mediaId)
            val normalId = effectiveSlotTexture(pbr, TextureSlot.NORMAL, mediaId)
            val mrId = effectiveSlotTexture(pbr, TextureSlot.METALLIC_ROUGHNESS, mediaId)
            val emissiveId = effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, mediaId)
            val fp = pbr?.fingerprint() ?: 0
            if (d.applied[i] == effectiveId && d.appliedNormal[i] == normalId && d.appliedMr[i] == mrId &&
                d.appliedEmissive[i] == emissiveId && d.pbrFp[i] == fp) continue
            val tex = effectiveId?.let { gpuTextures.get(it) }
            if (effectiveId != null && tex == null) continue // still downloading; retry next sync
            val normalTex = normalId?.let { gpuTextures.get(it) }
            val mrTex = mrId?.let { gpuTextures.get(it) }
            val emissiveTex = emissiveId?.let { gpuTextures.get(it) }
            rm.setMaterialInstanceAt(inst, i, instanceFor(o, f, tex, pbr, normalTex, mrTex, emissiveTex, hud))
            d.applied[i] = effectiveId
            if (normalId == null || normalTex != null) d.appliedNormal[i] = normalId
            if (mrId == null || mrTex != null) d.appliedMr[i] = mrId
            if (emissiveId == null || emissiveTex != null) d.appliedEmissive[i] = emissiveId
            d.pbrFp[i] = fp
        }
    }

    internal fun destroyDrawn(d: Drawn) {
        d.owner.remove(d.entity)
        engine.destroyEntity(d.entity)
        EntityManager.get().destroy(d.entity)
    }

    // ---- environment (sky, water, light) ------------------------------------------------------

    private var lastEnv = 0L
    private val envStart = System.nanoTime()

    private fun syncEnvironment(now: Long) {
        if (now - lastEnv < 1_000_000_000L && lastEnv != 0L) return
        lastEnv = now
        val sample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
        val water = session.region.value?.waterHeight ?: 20f
        val pixelAngle = (Math.toRadians(60.0) / viewportHeight.coerceAtLeast(1)).toFloat()
        environmentRenderer.update(sample, water, camPos, ((now - envStart) / 1e9).toFloat(), pixelAngle, lighting)
        // Dynamic-sky IBL flag (design §6; Lumiya P3 s31 splice, step 4): the whole IBL
        // path — reflections cubemap + skybox, IndirectLight — follows one switch.
        // Off tears the IBL down (IndirectLight removed, cubemap skybox replaced by a
        // fresh flat-colour one) and the legacy ambient/directional lighting stands
        // alone; on rebuilds on the next sync, because both managers reset their
        // fingerprints on teardown. The transition runs here, on the render thread.
        if (!dynamicSkyIbl) {
            if (ibl.installed || reflections.installed) {
                ibl.destroy(engine, scene)
                skybox = reflections.uninstall(engine, scene, lighting.sky)
            }
            // Water reflection env (design §6, W-3): the cubemap is gone with the
            // teardown, so the water falls back to the analytic atmosphereColor.
            environmentRenderer.bindEnvironmentMap(null)
        } else {
            // Dynamic-sky IBL (Lumiya P3 s31 splice, step 3): regenerate the reflections
            // cubemap + skybox from the same sample first — the IndirectLight takes the new
            // texture in the same sync, so SH, reflections and background all change together.
            // Both rebuilds are fingerprint-gated on the same sample, so a still sky costs
            // nothing here; the flat-colour skybox keeps its setColor only until the first
            // cubemap skybox installs.
            if (reflections.update(engine, scene, sample, lighting.ambient)) stats = stats.copy(reflectionsRebuilds = reflections.rebuilds)
            // Water reflection env (design §6, W-3): the same cubemap feeds
            // water.mat's uEnvironmentMap, bound after the rebuild — null
            // while the format is unsupported or the first build failed, so
            // the water keeps the analytic path. Runs after
            // environmentRenderer.update() in this sync, so the water uses
            // the previous sync's cubemap for one sync; the same sky either
            // way, no pop (see bindEnvironmentMap).
            environmentRenderer.bindEnvironmentMap(reflections.reflections)
            // Dynamic-sky IBL (Lumiya P3 s31 splice, step 2): rebuild the scene's IndirectLight
            // from the sample's SH only when the fingerprint moved; the intensity comes from the
            // Lighting.ambient the EnvironmentRenderer just updated from the same sample, times
            // the sample sky's probe weight (design §6, E-6 remainder, session 262 — s² in
            // the normal range, 0 at s = 0, so the diffuse is pure amblit there).
            if (ibl.update(engine, scene, sample.shIrradiance, lighting.ambient, reflections.reflections, sample.sky.reflectionProbeAmbiance)) stats = stats.copy(iblRebuilds = ibl.rebuilds)
            reflections.destroyRetired(engine)
        }
        stats = stats.copy(dynamicSkyIbl = dynamicSkyIbl)
        materials.relight(lighting)
        // Analytic amblit term (design §6, E-6 remainder, session 262): the
        // per-frame bind for the lit materials, resolved from the same sample
        // the EnvironmentRenderer just consumed — so the additive and the
        // IndirectLight intensity (the s² probe weight, above) share one mix
        // and can never disagree. Unconditional on the dynamic-sky IBL flag:
        // amblit is the analytic ambient the viewer always applies
        // (softenLightF); at the default probe scale the weight is 0 and the
        // additive vanishes. Runs on the ~1/s environment cadence, so a lit
        // instance created between syncs starts with the material defaults
        // (weight 0 — no additive) until the next sync.
        val amblitBind = Amblit.resolveBind(sample.ambientColor, sample.sky.cloudShadow, sample.sky.reflectionProbeAmbiance)
        val amblitLightDir = sample.state.lightDirection
        materials.reamblit(
            amblitBind.grey.toFloat(),
            floatArrayOf(amblitLightDir[0].toFloat(), amblitLightDir[1].toFloat(), amblitLightDir[2].toFloat()),
            amblitBind.amblitWeight.toFloat(),
        )
        // Sun shadows (design §6, E-7): the CSM options for this sync, then
        // the direction/colour the entity needs in the same sync.
        syncSunShadows()
        // Glow / bloom (design §6, E-5): the Filament bloom options for
        // this sync — post-processing on iff glow is on.
        syncGlow()
        // The sun follows the same Lighting the environment just updated: Filament
        // takes the direction the light travels, which is the negative of
        // Lighting.lightDir ("direction towards the light").
        val sunInst = lm.getInstance(sunEntity)
        if (sunInst != 0) {
            lm.setDirection(sunInst, -lighting.lightDir[0], -lighting.lightDir[1], -lighting.lightDir[2])
            lm.setColor(sunInst, lighting.lightColor[0], lighting.lightColor[1], lighting.lightColor[2])
        }
        if (!reflections.installed) skybox.setColor(lighting.sky[0], lighting.sky[1], lighting.sky[2], 1f)
    }

    /**
     * Sun shadow-map sync (design §6, E-7): one Filament directional light
     * carries the viewer's 4-split CSM. The split fractions come from the
     * viewer formula ([resolveSunShadowOptions], camera planes as the
     * near/far inputs) and the map size from `BlurHappySize(viewport)`; the
     * moon needs nothing extra — the entity direction already follows
     * `Lighting.lightDir` (sun/moon/black, E-1), so the same CSM serves
     * the moon at night. Runs on the ~1/s environment cadence, not per
     * frame: Filament 1.81 exposes `setShadowOptions` on the Java API, so
     * the options are applied in place on the light instance (the 1.53.4
     * chunk rebuilt the sun entity because that API was C++-only there);
     * the apply is hysteresis-gated ([SUN_SPLIT_APPLY_EPSILON]) so
     * orbiting the camera does not churn the shadow maps, and the on/off
     * gate is the runtime `setShadowCaster` toggle. Both calls take the
     * light INSTANCE from `getInstance` — passing the entity int is the
     * entity-vs-instance bug Joe's crash fix removed (design §6).
     */
    private fun syncSunShadows() {
        val enabled = sunShadowsEnabled(shadowDetail)
        val l = FloatArray(3); val u = FloatArray(3)
        camera.getLeftVector(l); camera.getUpVector(u)
        val options = resolveSunShadowOptions(
            viewportWidth, viewportHeight, CAMERA_NEAR, LIGHT_FAR_CLIP, CAMERA_FAR,
            SHADOW_SPLIT_EXPONENT_DEFAULT,
            Vec3(-lighting.lightDir[0], -lighting.lightDir[1], -lighting.lightDir[2]),
            Vec3(u[0], u[1], u[2]), Vec3(l[0], l[1], l[2]),
        )
        val sunInst = lm.getInstance(sunEntity)
        if (sunInst == 0) return
        val applied = appliedSunShadowOptions
        val needsOptions = applied == null || applied.mapSize != options.mapSize ||
            applied.splitFractions.indices.any {
                abs(applied.splitFractions[it] - options.splitFractions[it]) > SUN_SPLIT_APPLY_EPSILON
            }
        if (needsOptions) {
            val shadowOptions = LightManager.ShadowOptions()
            shadowOptions.mapSize = options.mapSize
            shadowOptions.shadowCascades = SUN_CASCADES
            shadowOptions.setCascadeSplitPositions(options.splitFractions)
            lm.setShadowOptions(sunInst, shadowOptions)
            appliedSunShadowOptions = options
        }
        if (appliedSunShadowCaster != enabled) {
            lm.setShadowCaster(sunInst, enabled)
            appliedSunShadowCaster = enabled
        }
    }

    /**
     * Glow / bloom sync (design §6, E-5): Filament 1.81's built-in bloom
     * (`View.setBloomOptions`, `Options.h:271–383` at v1.81.0), NOT a custom
     * extract/blur/combine chain. The options come from the viewer
     * `RenderGlow*` defaults ([resolveGlowBloom]): strength 0.325,
     * resolution 512, 4 blur levels, ADD blend, threshold on — the 1.0
     * threshold is the mechanism that selects glowing faces, because the
     * trunk's unlit materials already add `uGlow` to the fragment colour
     * (`prim.mat:54`), pushing glowing faces over 1.0. Runs on the ~1/s
     * environment cadence, not per frame: the options only move when the
     * glow flag flips, so the apply is gated on the last applied options.
     * Post-processing is on iff glow is on (bloom only runs inside the
     * post chain — the viewer's `sRenderGlow` gate, `pipeline.cpp:7370`),
     * and the tone mapping is LINEAR when it is on, because the trunk's
     * materials already output display-ready colour and the post chain
     * must not tone-map twice. Off restores the post-processing-off view.
     */
    private fun syncGlow() {
        val options = resolveGlowBloom(glowOn)
        if (appliedGlowBloom == options) return
        appliedGlowBloom = options
        if (options.enabled) {
            view.setToneMapping(View.ToneMapping.LINEAR)
            val bloom = View.BloomOptions()
            bloom.enabled = true
            bloom.strength = options.strength
            bloom.resolution = options.resolution
            bloom.levels = options.levels
            bloom.threshold = options.threshold
            bloom.blendMode = if (options.blendAdditive) View.BloomOptions.BlendMode.ADD
                else View.BloomOptions.BlendMode.INTERPOLATE
            view.setBloomOptions(bloom)
            view.isPostProcessingEnabled = true
        } else {
            val bloom = View.BloomOptions()
            bloom.enabled = false
            view.setBloomOptions(bloom)
            view.isPostProcessingEnabled = false
        }
    }

    // ---- particles -----------------------------------------------------------------------------

    private fun stepParticles(dt: Float) {
        val seen = HashSet<Long>()
        val groups = HashMap<Pair<UUID, Boolean>, ArrayList<ParticleSprite>>()
        for (id in particleObjects) {
            val o = session.scene.get(id) ?: continue
            val p = o.particles ?: continue
            val wt = session.scene.worldTransform(o) ?: continue
            val dx = wt.first.x - camPos[0]; val dy = wt.first.y - camPos[1]
            if (dx * dx + dy * dy > PARTICLE_DISTANCE * PARTICLE_DISTANCE) continue
            seen += o.localId
            val key = p.hashCode() * 31 + p.startColor.contentHashCode() + p.endColor.contentHashCode()
            var e = emitters[o.localId]
            if (e == null || e.first != key) { e = key to ParticleEmitter(p); emitters[o.localId] = e }
            e.second.step(dt, wt.first, wt.second)
            val sprites = e.second.sprites()
            if (sprites.isNotEmpty()) groups.getOrPut(p.textureId to p.emissive) { ArrayList() } += sprites
        }
        emitters.keys.retainAll(seen)
        val l = FloatArray(3); val u = FloatArray(3)
        camera.getLeftVector(l); camera.getUpVector(u)
        var total = 0
        // One batch per (texture, additive) pair; a batch with no live particles is emptied, not destroyed.
        for (key in groups.keys) if (key !in particleBatches && particleBatches.size < MAX_PARTICLE_BATCHES) {
            val mi = (if (key.second) materials.particleAdd else materials.particle).createInstance()
            mi.setParameter("uUseTexture", 0f); mi.setParameter("uTexture", materials.white, materials.sampler)
            particleBatches[key] = ParticleBatch(engine, scene, mi) to mi
        }
        for ((key, pair) in particleBatches) {
            val sprites = groups[key].orEmpty()
            // Use the particle's texture once it is available.
            if (key !in particleTextureApplied && key.first != FaceAppearance.NULL_ID && key.first != FaceAppearance.BLANK_ID) {
                val tex = gpuTextures.get(key.first)
                if (tex != null) { pair.second.setParameter("uUseTexture", 1f); pair.second.setParameter("uTexture", tex.texture, materials.sampler); particleTextureApplied += key }
            }
            pair.first.update(sprites, -l[0], -l[1], -l[2], u[0], u[1], u[2])
            total += sprites.size
        }
        stats = stats.copy(particles = total)
    }

    // ---- input ---------------------------------------------------------------------------------

    private inner class Touch : android.view.View.OnTouchListener {
        private var lastX = 0f; private var lastY = 0f; private var lastDist = 0f
        private var downX = 0f; private var downY = 0f; private var downTime = 0L; private var dragged = false
        override fun onTouch(v: android.view.View, e: MotionEvent): Boolean {
            val hudShown = displayedHudId != null
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.x; lastY = e.y
                    downX = e.x; downY = e.y; downTime = e.eventTime; dragged = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> lastDist = spread(e)
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.x - downX) + abs(e.y - downY) > TAP_SLOP_PX) dragged = true
                    if (e.pointerCount >= 2) {
                        val d = spread(e)
                        if (lastDist > 0f) {
                            if (hudShown) hudScaleFactor = (hudScaleFactor * d / lastDist).coerceIn(HUD_SCALE_MIN, HUD_SCALE_MAX)
                            else distance = (distance * lastDist / d).coerceIn(1.5f, 80f)
                        }
                        lastDist = d
                    } else if (hudShown) {
                        // Dragging pans the displayed HUD (Lumiya's hud offsets);
                        // the camera stays where it is while a HUD is up.
                        val unit = (v.height.coerceAtLeast(1) / 2f) // pixels per view unit (half-height = 1)
                        hudOffsetX = (hudOffsetX - (e.x - lastX) / unit).coerceIn(-HUD_OFFSET_MAX, HUD_OFFSET_MAX)
                        hudOffsetY = (hudOffsetY - (e.y - lastY) / unit).coerceIn(-HUD_OFFSET_MAX, HUD_OFFSET_MAX)
                        lastX = e.x; lastY = e.y
                    } else {
                        yaw -= (e.x - lastX) * 0.006f
                        pitch = (pitch + (e.y - lastY) * 0.004f).coerceIn(-0.2f, 1.45f)
                        lastX = e.x; lastY = e.y
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> { lastX = e.x; lastY = e.y }
                MotionEvent.ACTION_UP -> {
                    // A tap (not a drag) on a displayed HUD touches the object
                    // under it — Lumiya's TouchHUDEvent. Taps elsewhere do nothing:
                    // world-object picking does not exist in the trunk yet.
                    if (hudShown && !dragged && e.eventTime - downTime < TAP_MAX_MS) {
                        hudRenderer.onTap(e.x, e.y, v.width, v.height)
                    }
                }
            }
            return true
        }
        private fun spread(e: MotionEvent): Float { val dx = e.getX(0) - e.getX(1); val dy = e.getY(0) - e.getY(1); return sqrt(dx * dx + dy * dy).coerceAtLeast(1f) }
    }

    // ---- teardown ------------------------------------------------------------------------------

    fun destroy() {
        if (destroyed) return
        stop()
        engine.flushAndWait() // let in-flight frames finish before resources go away
        for (d in drawn.values) destroyDrawn(d)
        drawn.clear()
        hudRenderer.destroy()
        for (localId in lightEntities.keys.toList()) destroyLightEntity(localId)
        lightFader.reset()
        for (f in primCache.values.flatten() + meshCache.values.flatten() + sculptCache.values.flatten()) f.destroy(engine)
        primCache.clear(); meshCache.clear(); sculptCache.clear()
        for ((batch, mi) in particleBatches.values) { batch.destroy(); engine.destroyMaterialInstance(mi) }
        particleBatches.clear()
        gpuTextures.destroy()
        terrain.destroy()
        environmentRenderer.destroy()
        ibl.destroy(engine, scene)
        reflections.destroy(engine, scene) // destroys the skybox (flat or cubemap), then its texture
        scene.remove(sunEntity)
        engine.destroyEntity(sunEntity)
        EntityManager.get().destroy(sunEntity)
        materials.destroy()
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = null
        destroyed = true
        engine.destroyView(view); engine.destroyScene(scene); engine.destroyRenderer(renderer)
        engine.destroyCameraComponent(cameraEntity); EntityManager.get().destroy(cameraEntity)
        engine.destroy()
    }

    private companion object {
        const val MAX_DISTANCE = 192f
        const val PARTICLE_DISTANCE = 96f
        const val MAX_OBJECTS = 1500
        const val MAX_CREATE_PER_SYNC = 40
        const val MAX_PARTICLE_BATCHES = 12
        /** Tap detection for HUD touches: under this travel and duration, an up event is a tap. */
        const val TAP_SLOP_PX = 24f
        const val TAP_MAX_MS = 500L
        /** HUD scale bounds (React-Linkpoint's HUD_SIZE range, cross-checked against Lumiya's model). */
        const val HUD_SCALE_MIN = 0.4f
        const val HUD_SCALE_MAX = 1.9f
        /** HUD pan clamp, in view units — generous, but keeps the HUD recoverable. */
        const val HUD_OFFSET_MAX = 1.5f
        /** Normalized (non-physical) sun intensity for the directional light (design §6). */
        const val SUN_INTENSITY = 3.0f
        /** Camera near/far planes (design §6, E-7: the near plane is also the sun-split near input). */
        const val CAMERA_NEAR = 0.1f
        const val CAMERA_FAR = 1100f
        const val AVATAR_WIDTH = 0.55f
        const val AVATAR_HEIGHT = 1.8f
        val AVATAR_SHAPE = PrimParams(profileCurve = 0)
        val WHITE_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
        val AVATAR_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.85f, 0.65f, 0.45f, 1f), 1f, 1f, 0f)
    }
}

package app.linkpoint.viewer.world

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.HudExtents
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.HudPickPrim
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.HudPrimPlacement
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.View
import com.google.android.filament.Viewport

/** A worn HUD the user can display: one entry of Lumiya's selectHUDtoDisplay list. */
data class HudOption(
    val localId: Long,
    val pointId: Int,
    /** The object's name when the session knows it, else a point-based label. */
    val label: String,
    val pointName: String,
)

/**
 * The HUD presentation, Lumiya's DrawableHUD + WorldViewRenderer HUD pass
 * modernized to Filament: the displayed HUD's linkset is built into its OWN
 * Scene and drawn through its own View AFTER the world view in the same
 * frame. The view is TRANSLUCENT, so it composites over the world without
 * clearing colour — the modern equivalent of Lumiya's depth-only clear —
 * and its camera is the orthographic projection Lumiya used
 * (x ∈ [-aspect, aspect], y ∈ [-1, 1]). Member entities hang under one root
 * entity whose transform is [HudLayout.fitMatrix]: the SL→screen axis map,
 * the y/z-only fit scale and the centre translation, so what is on screen
 * is exactly Lumiya's layout. Faces route through the unlit material path,
 * as Lumiya draws HUD prims with its flat prim program.
 *
 * NOT YET RUN ON A DEVICE — like the rest of `world/`, this is
 * compile-verified only (see the repo AGENTS.md rule).
 */
class HudRenderer(
    private val engine: Engine,
    private val session: ViewerSession,
    private val meshes: MeshFetcher,
    private val sculpts: SculptFetcher,
    private val host: WorldRenderer,
) {
    private val hudScene: Scene = engine.createScene()
    private val hudView: View = engine.createView()
    private val hudCameraEntity = EntityManager.get().create()
    private val hudCamera: Camera = engine.createCamera(hudCameraEntity)
    private val rootEntity = EntityManager.get().create()
    private val members = HashMap<Long, WorldRenderer.Drawn>()
    private var placements: List<HudPrimPlacement> = emptyList()
    private var extents: HudExtents? = null
    private var builtForId: Long? = null
    private var builtFingerprint = 0
    private var incomplete = false
    private var aspect = 1f
    private var destroyed = false

    private val tm get() = engine.transformManager

    init {
        hudView.scene = hudScene
        hudView.camera = hudCamera
        hudView.isPostProcessingEnabled = false // materials already output display-ready colour
        hudView.blendMode = View.BlendMode.TRANSLUCENT // composite over the world pass; never clear it away
        tm.create(rootEntity)
        hudScene.addEntity(rootEntity)
        hudCamera.lookAt(0.0, 0.0, 2.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)
    }

    fun setViewport(width: Int, height: Int) {
        if (destroyed) return
        hudView.viewport = Viewport(0, 0, width, height)
        aspect = width.toFloat() / height.coerceAtLeast(1)
        hudCamera.setProjection(Camera.Projection.ORTHO, -aspect.toDouble(), aspect.toDouble(), -1.0, 1.0, 0.1, 10.0)
    }

    /** Reconcile the HUD scene with the session state. Called every frame from the render thread. */
    fun sync() {
        if (destroyed) return
        val id = host.displayedHudId
        val rootObj = id?.let { session.scene.get(it) }
        if (id == null || rootObj == null) {
            if (builtForId != null) clearMembers()
            return
        }
        val ms = session.scene.members(rootObj)
        val fp = fingerprint(rootObj, ms)
        if (id != builtForId || fp != builtFingerprint || incomplete) rebuild(rootObj, ms, fp)
        val ext = extents ?: return
        val m = HudLayout.fitMatrix(ext, host.hudScaleFactor, host.hudOffsetX, host.hudOffsetY)
        tm.setTransform(tm.getInstance(rootEntity), m)
        for ((localId, d) in members) session.scene.get(localId)?.let { host.refreshTextures(d, it, hud = true) }
    }

    /** Draw the HUD over the world, inside the host's beginFrame/endFrame. */
    fun render(renderer: Renderer) {
        if (destroyed || builtForId == null || members.isEmpty()) return
        renderer.render(hudView)
    }

    /**
     * A tap on the displayed HUD: pick the face under it (HUD-local ray pick,
     * [HudLayout.pick]) and send the grab/degrab pair with Lumiya's SurfaceInfo
     * (position from the attach anchor + tap, [HudLayout.touchPosition]).
     */
    fun onTap(x: Float, y: Float, viewWidth: Int, viewHeight: Int) {
        if (destroyed) return
        val id = host.displayedHudId ?: return
        val rootObj = session.scene.get(id) ?: return
        val ext = extents ?: return
        val ndcX = 2f * x / viewWidth.coerceAtLeast(1) - 1f
        val ndcY = 1f - 2f * y / viewHeight.coerceAtLeast(1)
        val (origin, dir) = HudLayout.pickRay(ndcX, ndcY, aspect, ext, host.hudScaleFactor, host.hudOffsetX, host.hudOffsetY)
        val prims = placements.mapNotNull { p ->
            val faces = cpuFacesFor(p.obj) ?: return@mapNotNull null
            HudPickPrim(p.obj.localId, p, p.obj.scale, faces, appearancesFor(p.obj, faces))
        }
        val hit = HudLayout.pick(origin, dir, prims) ?: return
        val point = AttachmentPoint.of(rootObj.attachmentPoint) ?: return
        val position = HudLayout.touchPosition(point, x, y, viewWidth.toFloat())
        session.touchObject(hit.localId, hit.faceIndex, position, hit.uv, hit.st)
    }

    fun destroy() {
        if (destroyed) return
        clearMembers()
        hudScene.remove(rootEntity)
        engine.destroyEntity(rootEntity)
        EntityManager.get().destroy(rootEntity)
        destroyed = true
        engine.destroyView(hudView)
        engine.destroyScene(hudScene)
        engine.destroyCameraComponent(hudCameraEntity)
        EntityManager.get().destroy(hudCameraEntity)
    }

    // ---- internals -------------------------------------------------------------------------

    private fun fingerprint(rootObj: SimObject, ms: List<SimObject>): Int {
        var h = rootObj.localId.hashCode()
        for (o in ms) {
            h = h * 31 + o.localId.hashCode()
            h = h * 31 + host.signature(o)
            h = h * 31 + o.position.hashCode()
            h = h * 31 + o.rotation.hashCode()
            h = h * 31 + o.scale.hashCode()
        }
        return h
    }

    private fun rebuild(rootObj: SimObject, ms: List<SimObject>, fp: Int) {
        clearMembers()
        placements = ms.mapNotNull { o ->
            session.scene.relativeTransform(o, rootObj)?.let { (p, r) -> HudPrimPlacement(o, p, r) }
        }
        extents = HudLayout.extents(placements)
        incomplete = false
        for (p in placements) {
            val faces = host.facesFor(p.obj, 0f) // distance 0: the closest (highest) mesh LOD
            if (faces == null) { incomplete = true; continue } // mesh/sculpt still arriving; retried next sync
            val d = host.buildDrawn(p.obj, host.signature(p.obj), faces, hudScene, hud = true) ?: continue
            members[p.obj.localId] = d
            val m = Geometry.transform(
                p.position.x, p.position.y, p.position.z,
                p.rotation.x, p.rotation.y, p.rotation.z, p.rotation.w,
                p.obj.scale.x, p.obj.scale.y, p.obj.scale.z,
            )
            val inst = tm.getInstance(d.entity)
            tm.setTransform(inst, m)
            tm.setParent(inst, tm.getInstance(rootEntity))
        }
        builtForId = rootObj.localId
        builtFingerprint = fp
    }

    private fun clearMembers() {
        for (d in members.values) host.destroyDrawn(d)
        members.clear()
        placements = emptyList()
        extents = null
        builtForId = null
        incomplete = false
    }

    /** Per-face appearances indexed by face index (for the pick's ST transform). */
    private fun appearancesFor(o: SimObject, faces: List<MeshFace>): List<FaceAppearance?> {
        if (faces.isEmpty()) return emptyList()
        val apps = arrayOfNulls<FaceAppearance>(faces.maxOf { it.faceIndex } + 1)
        for (f in faces) apps[f.faceIndex] = o.textures?.face(f.faceIndex)
        return apps.toList()
    }

    /** The CPU twin of [WorldRenderer.facesFor], for picking: the same geometry, unuploaded. */
    private fun cpuFacesFor(o: SimObject): List<MeshFace>? {
        if (o.isAvatar || o.pcode != PCode.PRIM) return null
        val s = o.sculpt
        if (s != null) {
            if (s.kind != SculptKind.MESH) {
                if (!sculpts.request(s.assetId)) return null
                val image = sculpts.peek(s.assetId) ?: return null
                return listOf(Sculpt.build(image, s.type))
            }
            meshes.request(s.assetId)
            return meshes.peek(s.assetId, MeshLod.selectLodName(0f, host.meshRadius(o), host.lodFactor))?.faces
        }
        return PrimVolume.build(o.params).faces
    }
}

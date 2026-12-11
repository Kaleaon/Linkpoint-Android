package app.linkpoint.viewer.world

import android.graphics.Rect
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
import app.linkpoint.core.scene.Vec3
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlin.math.roundToInt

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
    private data class HudAccessibilitySnapshot(
        val rootObj: SimObject,
        val placements: List<HudPrimPlacement>,
        val extents: HudExtents,
    )

    private val hudScene: Scene = engine.createScene()
    private val hudView: View = engine.createView()
    private val hudCameraEntity = EntityManager.get().create()
    private val hudCamera: Camera = engine.createCamera(hudCameraEntity)
    private val rootEntity = EntityManager.get().create()
    private val members = HashMap<Long, WorldRenderer.Drawn>()
    private var placements: List<HudPrimPlacement> = emptyList()
    private var extents: HudExtents? = null
    @Volatile private var a11ySnapshot: HudAccessibilitySnapshot? = null
    private var builtForId: Long? = null
    private var builtFingerprint = 0
    private var incomplete = false
    private var aspect = 1f
    @Volatile private var destroyed = false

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

    /** Record all live [GpuFace] buffers currently referenced by displayed HUD prims. */
    fun collectActiveFaces(out: MutableSet<GpuFace>) {
        if (destroyed) return
        for (d in members.values) {
            out.addAll(d.faces)
        }
    }

    /** Record all live [MaterialInstance] native handles held by displayed HUD prims. */
    fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
        if (destroyed) return
        for (d in members.values) {
            val ri = rm.getInstance(d.entity)
            if (ri == 0) continue
            val primCount = rm.getPrimitiveCount(ri)
            for (i in 0 until primCount) {
                val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, i))
                if (handle != 0L) out.add(handle)
            }
        }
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

    /** Clear cached applied-texture slots referencing [textureId] so HUD prims re-fetch evicted textures. */
    fun invalidateAppliedTexture(textureId: java.util.UUID) {
        for (d in members.values) {
            for (i in d.applied.indices) {
                if (d.applied[i] == textureId) d.applied[i] = null
                if (d.appliedNormal[i] == textureId) d.appliedNormal[i] = null
                if (d.appliedMr[i] == textureId) d.appliedMr[i] = null
                if (d.appliedEmissive[i] == textureId) d.appliedEmissive[i] = null
            }
        }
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
    fun onTap(x: Float, y: Float, viewWidth: Int, viewHeight: Int): Boolean {
        if (destroyed) return false
        val id = host.displayedHudId ?: return false
        val rootObj = session.scene.get(id) ?: return false
        val ext = extents ?: return false
        val ndcX = 2f * x / viewWidth.coerceAtLeast(1) - 1f
        val ndcY = 1f - 2f * y / viewHeight.coerceAtLeast(1)
        val (origin, dir) = HudLayout.pickRay(ndcX, ndcY, aspect, ext, host.hudScaleFactor, host.hudOffsetX, host.hudOffsetY)
        val prims = placements.mapNotNull { p ->
            val faces = cpuFacesFor(p.obj) ?: return@mapNotNull null
            HudPickPrim(p.obj.localId, p, p.obj.scale, faces, appearancesFor(p.obj, faces))
        }
        val hit = HudLayout.pick(origin, dir, prims) ?: return false
        val point = AttachmentPoint.of(rootObj.attachmentPoint) ?: return false
        val position = HudLayout.touchPosition(point, x, y, viewWidth.toFloat())
        session.touchObject(hit.localId, hit.faceIndex, position, hit.uv, hit.st)
        return true
    }

    /**
     * Project visible worn HUD linkset prim bounds into 2D screen [VirtualWorldNode]s for
     * TalkBack / Switch Access exploration, labeled from `SimObject` name, hoverText, and link number.
     */
    fun virtualNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode> {
        if (destroyed || viewWidth <= 0 || viewHeight <= 0) return emptyList()
        val displayedId = host.displayedHudId ?: return emptyList()
        val snap = a11ySnapshot ?: run {
            val root = session.scene.get(displayedId) ?: return emptyList()
            val ms = session.scene.members(root)
            val pls = ms.mapNotNull { o ->
                session.scene.relativeTransform(o, root)?.let { (p, r) -> HudPrimPlacement(o, p, r) }
            }
            val ext = HudLayout.extents(pls) ?: return emptyList()
            HudAccessibilitySnapshot(root, pls, ext)
        }
        if (snap.rootObj.localId != displayedId) return emptyList()

        val safeAspect = (viewWidth.toFloat() / viewHeight.coerceAtLeast(1)).coerceAtLeast(0.1f)
        val fit = HudLayout.fitMatrix(snap.extents, host.hudScaleFactor, host.hudOffsetX, host.hudOffsetY)
        val rootLabel = snap.rootObj.fullId?.let { session.knownName(it) }?.trim()?.takeIf { it.isNotEmpty() }
            ?: AttachmentPoint.of(snap.rootObj.attachmentPoint)?.let { "HUD ${it.name}" }
            ?: "HUD"

        val out = ArrayList<VirtualWorldNode>(snap.placements.size)
        val cornerOffsets = floatArrayOf(-0.5f, 0.5f)
        val minTargetPx = minOf(36, viewWidth, viewHeight).coerceAtLeast(1)

        for ((idx, p) in snap.placements.withIndex()) {
            val liveObj = session.scene.get(p.obj.localId) ?: p.obj
            val s = liveObj.scale
            var minPx = Float.MAX_VALUE
            var maxPx = -Float.MAX_VALUE
            var minPy = Float.MAX_VALUE
            var maxPy = -Float.MAX_VALUE
            var frontViewZ = -Float.MAX_VALUE

            for (sx in cornerOffsets) for (sy in cornerOffsets) for (sz in cornerOffsets) {
                val hudPt = p.position + p.rotation.rotate(Vec3(sx * s.x, sy * s.y, sz * s.z))
                val viewPt = HudLayout.applyMatrix(fit, hudPt)
                val px = ((viewPt.x / safeAspect) + 1f) * 0.5f * viewWidth
                val py = (1f - viewPt.y) * 0.5f * viewHeight
                if (px < minPx) minPx = px
                if (px > maxPx) maxPx = px
                if (py < minPy) minPy = py
                if (py > maxPy) maxPy = py
                if (viewPt.z > frontViewZ) frontViewZ = viewPt.z
            }

            if (maxPx < 0f || minPx > viewWidth.toFloat() || maxPy < 0f || minPy > viewHeight.toFloat()) {
                continue
            }

            val cx = ((minPx + maxPx) * 0.5f).coerceIn(0f, viewWidth.toFloat())
            val cy = ((minPy + maxPy) * 0.5f).coerceIn(0f, viewHeight.toFloat())
            var left = minPx.roundToInt().coerceIn(0, viewWidth - 1)
            var right = maxPx.roundToInt().coerceIn(left + 1, viewWidth)
            var top = minPy.roundToInt().coerceIn(0, viewHeight - 1)
            var bottom = maxPy.roundToInt().coerceIn(top + 1, viewHeight)

            if (right - left < minTargetPx) {
                val half = minTargetPx / 2
                left = (cx.roundToInt() - half).coerceIn(0, (viewWidth - minTargetPx).coerceAtLeast(0))
                right = (left + minTargetPx).coerceAtMost(viewWidth)
            }
            if (bottom - top < minTargetPx) {
                val half = minTargetPx / 2
                top = (cy.roundToInt() - half).coerceIn(0, (viewHeight - minTargetPx).coerceAtLeast(0))
                bottom = (top + minTargetPx).coerceAtMost(viewHeight)
            }

            val linkNumber = idx + 1
            val knownName = liveObj.fullId?.let { session.knownName(it) }?.trim()?.takeIf { it.isNotEmpty() }
            val hoverText = liveObj.text
                ?.lineSequence()
                ?.map { it.trim() }
                ?.firstOrNull { it.isNotEmpty() }
                ?.take(64)

            val label = buildString {
                when {
                    knownName != null && hoverText != null && !knownName.equals(hoverText, ignoreCase = true) -> {
                        append(knownName).append(": ").append(hoverText)
                    }
                    hoverText != null -> append(hoverText)
                    knownName != null -> append(knownName)
                    else -> append(rootLabel).append(" Button")
                }
                if (snap.placements.size > 1) {
                    append(" (").append(rootLabel).append(", Link ").append(linkNumber).append(')')
                } else if (knownName == null && hoverText == null) {
                    append(" (Link 1)")
                } else {
                    append(" (HUD)")
                }
            }

            val priority = (if (idx > 0) 10f else 0f) + frontViewZ
            out += VirtualWorldNode(
                virtualId = WorldSurfaceView.hudVirtualId(liveObj.localId),
                boundsInParent = Rect(left, top, right, bottom),
                label = label,
                roleDescription = "HUD button",
                isHudPrim = true,
                localId = liveObj.localId,
                centerXPx = cx,
                centerYPx = cy,
                hitPriority = priority,
            )
        }

        out.sortWith(compareBy({ it.boundsInParent.top / 24 }, { it.boundsInParent.left }, { -it.hitPriority }))
        return out
    }

    /**
     * Trigger a HUD touch on [localId] from an accessibility `ACTION_CLICK`, preferring exact
     * ray-picked face/UV/ST coordinates at `(centerX, centerY)` and falling back to center UV
     * if mesh geometry is still streaming or hollow at center.
     */
    fun activateVirtualPrim(localId: Long, centerX: Float, centerY: Float, viewWidth: Int, viewHeight: Int): Boolean {
        if (destroyed) return false
        val displayedId = host.displayedHudId ?: return false
        val rootObj = session.scene.get(displayedId) ?: return false
        val point = AttachmentPoint.of(rootObj.attachmentPoint) ?: return false
        val snap = a11ySnapshot
        val targetPlacement = snap?.placements?.firstOrNull { it.obj.localId == localId }
            ?: placements.firstOrNull { it.obj.localId == localId }
            ?: session.scene.get(localId)?.let { o ->
                session.scene.relativeTransform(o, rootObj)?.let { (p, r) -> HudPrimPlacement(o, p, r) }
            }
            ?: return false

        val liveObj = session.scene.get(localId) ?: targetPlacement.obj
        val position = HudLayout.touchPosition(point, centerX, centerY, viewWidth.coerceAtLeast(1).toFloat())
        val ext = snap?.extents ?: extents
        val safeAspect = (viewWidth.toFloat() / viewHeight.coerceAtLeast(1)).coerceAtLeast(0.1f)
        if (ext != null) {
            val faces = cpuFacesFor(liveObj)
            if (faces != null) {
                val ndcX = 2f * centerX / viewWidth.coerceAtLeast(1) - 1f
                val ndcY = 1f - 2f * centerY / viewHeight.coerceAtLeast(1)
                val (origin, dir) = HudLayout.pickRay(
                    ndcX, ndcY, safeAspect, ext,
                    host.hudScaleFactor, host.hudOffsetX, host.hudOffsetY,
                )
                val pickPrim = HudPickPrim(localId, targetPlacement, liveObj.scale, faces, appearancesFor(liveObj, faces))
                val hit = HudLayout.pick(origin, dir, listOf(pickPrim))
                if (hit != null) {
                    session.touchObject(hit.localId, hit.faceIndex, position, hit.uv, hit.st)
                    return true
                }
            }
        }

        val defaultUv = Vec3(0.5f, 0.5f, 0f)
        val defaultSt = HudLayout.stCoords(0.5f, 0.5f, liveObj.textures?.face(0))
        session.touchObject(localId, 0, position, defaultUv, defaultSt)
        return true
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
        a11ySnapshot = extents?.let { HudAccessibilitySnapshot(rootObj, placements, it) }
        incomplete = false
        for (p in placements) {
            val faces = host.facesFor(p.obj, 0f) // distance 0: the closest (highest) mesh LOD
            if (faces == null) {
                val s = p.obj.sculpt
                val failed = s != null && (if (s.kind == SculptKind.MESH) meshes.failure(s.assetId) != null else sculpts.failure(s.assetId) != null)
                if (!failed) incomplete = true
                continue
            }
            val d = host.buildDrawn(p.obj, host.signature(p.obj), faces, hudScene, hud = true) ?: continue
            members[p.obj.localId] = d
            val m = Geometry.transform(
                p.position.x, p.position.y, p.position.z,
                p.rotation.x, p.rotation.y, p.rotation.z, p.rotation.w,
                kotlin.math.abs(p.obj.scale.x), kotlin.math.abs(p.obj.scale.y), kotlin.math.abs(p.obj.scale.z),
            )
            val inst = tm.getInstance(d.entity)
            tm.setTransform(inst, m)
            tm.setParent(inst, tm.getInstance(rootEntity))
        }
        builtForId = rootObj.localId
        builtFingerprint = fp
        host.notifyHudVirtualNodesChanged()
    }

    private fun clearMembers() {
        val hadMembers = builtForId != null || members.isNotEmpty()
        for (d in members.values) host.destroyDrawn(d)
        members.clear()
        placements = emptyList()
        extents = null
        a11ySnapshot = null
        builtForId = null
        incomplete = false
        if (hadMembers) host.notifyHudVirtualNodesChanged()
    }

    /** Per-face appearances indexed by face index (for the pick's ST transform). */
    private fun appearancesFor(o: SimObject, faces: List<MeshFace>): List<FaceAppearance?> {
        if (faces.isEmpty()) return emptyList()
        val maxIdx = faces.maxOf { it.faceIndex }.coerceAtLeast(0)
        val apps = arrayOfNulls<FaceAppearance>(maxIdx + 1)
        for (f in faces) {
            if (f.faceIndex in apps.indices) {
                apps[f.faceIndex] = o.textures?.face(f.faceIndex)
            }
        }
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

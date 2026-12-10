package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.EnvironmentMapBind
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.env.WaterGlint
import app.linkpoint.core.env.resolveEnvironmentMapBind
import app.linkpoint.core.scene.DisplacerCut
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.WaterAabb
import app.linkpoint.core.scene.WaterPrimRefraction
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.core.scene.WaterPrimWind
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Killer Frost water prims, app renderer (studio-plan/water-prims-format.md
 * §4; Phase 5 track, steps (c)+(d)): the [WaterPrimRender.Plan.Water]
 * half of the render decision, drawn.
 *
 * Each marked prim gets one water entity: its surface footprint (world XY
 * at z = 0 — water.mat's vertex stage lifts every vertex to uWaterHeight,
 * exactly like the region water quad) with its own water material instance,
 * driven by the plan's resolved parameters — face-0 colour as the fog
 * colour, clarity-derived fog density, description-over-EEP fresnel /
 * wave directions / normal scale / blur, and the description's normal map
 * when it has landed (analytic four-wave fallback until then, same as the
 * region water). The prim's own faces are hidden by [WorldRenderer]
 * (the INVISIBLE_APPEARANCE path in refreshTextures); the prim entity
 * itself stays in the scene graph, so picking still hits it — touch, edit
 * and right-click keep working.
 *
 * The underwater variant (spec §4 "camera inside"): while the eye is
 * inside a prim's water volume — ray parity against the mesh plus below
 * the level, decided in :core ([WaterPrimRender.isEyeInsideVolume]) and
 * carried on the [Entry] — the surface entity swaps to the underwater
 * material instance (underwater.mat with the prim's own fog: face-0
 * colour, clarity density modified by the `u` fog modifier), exactly the
 * region water's swap in [EnvironmentRenderer], per prim. The
 * description's `U0` disables the effect for that prim; an absent `U`
 * leaves it on. The finite-box walls keep drawing while underwater and
 * take the same modified fog density. Displacer cuts of this prim's
 * water (spec §3 `d`/`x`/`k`) ARE done here: the caller passes the
 * region's displacers and each prim water instance takes the ones whose
 * Z range straddles its own level. The reflections cubemap bind IS done
 * here too: [bindEnvironmentMap] (same policy as the region water's,
 * design §6 W-3) puts the reflections texture on every live prim-water
 * instance, and a prim created after the cubemap landed starts in the
 * bound state. The renderer-specific keys S/W/O/T/Y (spec §3) ARE done here
 * too, via [WaterPrimWind]: the time scale S scales uTime, the wind
 * rotation O turns the wave directions in world frame, and the wind
 * speed W scales their scroll rate; T rides as uTurbulence, the
 * small-wave boost in water.mat (see the .mat comment for the trunk
 * choice), and Y rides as uDynamicWaves, the wave-time gate that
 * freezes the wave field at Y = 0 (the displacer wake keeps animating
 * — it reads raw uTime). C rides as uCaustics, the surface-caustic
 * shimmer on the refracted colour (see the .mat comment for the trunk
 * choice). V rides as uVolumetric, the sun-direction brightening of the
 * underwater fog in underwater.mat (see the .mat comment for the trunk
 * choice) — the surface itself does not consume V. R/D/P ride as the
 * screen-space refraction in water.mat (see the .mat comment for the
 * trunk choice): [bindRefractionMap] puts the RefractionPass texture on
 * every live prim-water instance, and updateUniforms resolves the plan
 * per sync (the eye side picks the active a/b scale, IOR inverts its
 * eta under the surface) — so a prim's water shows the scene behind
 * it, offset by the wave normal (or the Snell-refracted ray).
 *
 * Unverified until a device/CI run proves it: no Filament entity for a
 * water prim has ever rendered on screen.
 */
class WaterPrimRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: Materials,
    private val gpuTextures: GpuTextures,
) {
    /** One drawn water prim: the plan, its footprint, and the prim's world rotation. */
    data class Entry(
        val plan: WaterPrimRender.Plan.Water,
        val geometry: WaterPrimRender.SurfaceGeometry,
        /**
         * The prim's world rotation: the description's wave directions are
         * prim-local (spec §3, "rotates with prim yaw") and must be rotated
         * into world frame before they reach the shader's world-XY scroll.
         */
        val rotation: Quat,
        /** The finite-box side walls (empty unless the plan is a finite box). */
        val walls: WaterPrimRender.WallGeometry,
        /**
         * Whether the eye is inside this prim's water volume — ray parity
         * against the mesh plus below the water level, decided in :core
         * ([WaterPrimRender.isEyeInsideVolume]) at plan time in
         * [WorldRenderer.syncWaterPrims]. The renderer swaps this prim's
         * surface to the underwater variant while this is true, unless
         * the description sets `U0`.
         */
        val underwater: Boolean,
    )

    private class PrimWater(
        val objectId: UUID,
        val entity: Int,
        var vb: VertexBuffer?,
        var ib: IndexBuffer?,
        val mi: MaterialInstance,
        /** The underwater variant (underwater.mat, the prim's own fog) — swapped in while the eye is inside this prim's water. */
        val underwaterMi: MaterialInstance,
        var positions: FloatArray,
        var appliedNormalMap: UUID?,
        var appliedNormalMapTex: Texture?,
        var normalMapEnabled: Boolean,
        var wall: WallWater?,
        /** Whether the entity currently shows the underwater variant. */
        var underwater: Boolean,
        /** Cached world-space AABB for frustum visibility culling of the refraction pass. */
        var worldBounds: WaterAabb,
        /** Raw ray-parity eye-inside-volume flag (independent of `U0` underwaterEffect). */
        var eyeInsideVolume: Boolean,
    )

    /**
     * One drawn finite-box wall set: a `prim_blend` entity over the wall
     * geometry. The walls reuse the plain-prim material, not water.mat —
     * water.mat's vertex stage flattens z to uWaterHeight, so it cannot
     * draw vertical faces — with the prim's face-0 colour and alpha as
     * uColor: the walls look like the prim's own side faces, which is what
     * other viewers show for the same prim (spec §2: the plain prim stays
     * a fair stand-in). The water-fog term on those faces runs on the
     * prim's own fog colour/density/level, not the region's — the eye sees
     * the walls through this prim's water.
     */
    private class WallWater(
        val entity: Int,
        var gpuFace: GpuFace,
        val mi: MaterialInstance,
        var positions: FloatArray,
    )

    private val prims = HashMap<UUID, PrimWater>()
    private var cachedWaterPrimBounds: List<WaterAabb> = emptyList()
    private var cachedEyeInsideAnyWaterPrim: Boolean = false

    /** True while at least one custom water prim surface is live in the scene. */
    val hasActiveWaterPrims: Boolean get() = prims.isNotEmpty()

    /** Lightweight world-space AABBs for all currently synced water prims (zero per-frame allocation). */
    val activeWaterPrimBounds: List<WaterAabb> get() = cachedWaterPrimBounds

    /** True when the camera eye was inside any active water prim volume on the latest sync. */
    val isEyeInsideAnyWaterPrim: Boolean get() = cachedEyeInsideAnyWaterPrim

    /**
     * Reflections cubemap currently bound to prim water's
     * `uEnvironmentMap` (design §6, W-3; same applied-id pattern as
     * [EnvironmentRenderer.bindEnvironmentMap]): the cubemap is rebuilt
     * as a fresh Texture object when the SH fingerprint moves, so an
     * identity check is the rebind trigger. Null while the analytic
     * atmosphereColor path is in use. No separate enabled flag: the
     * identity gate in [resolveEnvironmentMapBind] subsumes it — a null
     * bind after a null bind is a no-change, never a re-set.
     */
    private var appliedEnvironmentMap: Texture? = null

    /**
     * Refraction texture currently bound to prim water's
     * `uRefractionMap` (Killer Frost water prims, spec §3 R/D/P; Phase 5
     * track, step (c)+(d)): the RefractionPass colour texture (the scene
     * behind the water, water entities excluded). Same applied-id pattern
     * as [bindEnvironmentMap]: the pass rebuilds its target as a fresh
     * Texture object on resize, so an identity check is the rebind
     * trigger. Null until the first resize — the water keeps the analytic
     * refracted colour until then.
     */
    private var appliedRefractionMap: Texture? = null

    /**
     * Bind the refraction texture into every live prim-water instance
     * (Killer Frost water prims, spec §3 R/D/P; Phase 5 track, step
     * (c)+(d)). The caller is [WorldRenderer.syncEnvironment], beside
     * the cubemap bind, so both water kinds always see the same texture:
     * [texture] is `RefractionPass.texture`, or null before the first
     * resize. A null bind leaves the analytic path in place (the flag
     * stays 0, so the texture is never read). Rebinds only when the
     * texture identity moves; a prim created after a bind starts in the
     * bound state — see [create].
     */
    fun bindRefractionMap(texture: Texture?) {
        if (texture === appliedRefractionMap) return
        for (pw in prims.values) applyRefractionMapBind(pw.mi, texture)
        appliedRefractionMap = texture
    }

    /** Apply one refraction bind to a single water material instance. */
    private fun applyRefractionMapBind(mi: MaterialInstance, texture: Texture?) {
        if (texture != null) mi.setParameter("uRefractionMap", texture, materials.clampLinearSampler)
        else mi.setParameter("uRefractionMap", materials.white, materials.clampLinearSampler)
        mi.setParameter("uUseRefraction", if (texture != null) 1f else 0f)
    }

    /**
     * Bind the reflections cubemap into every live prim-water instance
     * (design §6, W-3; Killer Frost water prims, spec §3, Phase 5 track,
     * step (c)+(d)). The caller is [WorldRenderer.syncEnvironment],
     * beside the region water's bind, so both water kinds always see
     * the same cubemap: [texture] is `ReflectionsManager.reflections`,
     * or null when the cubemap was torn down (dynamic-sky IBL flag off)
     * or never built (format unsupported). A null bind restores the
     * white placeholder and flips the flag back to 0, so the analytic
     * path resumes. Rebinds only when the texture identity moves; a
     * prim created after a bind starts in the bound state — see [create].
     */
    fun bindEnvironmentMap(texture: Texture?) {
        val bind = resolveEnvironmentMapBind(texture, appliedEnvironmentMap)
        if (bind.changed) {
            for (pw in prims.values) applyEnvironmentMapBind(pw.mi, bind)
        }
        appliedEnvironmentMap = texture
    }

    /** Apply one resolved cubemap bind to a single water material instance. */
    private fun applyEnvironmentMapBind(mi: MaterialInstance, bind: EnvironmentMapBind<Texture>) {
        if (bind.texture != null) mi.setParameter("uEnvironmentMap", bind.texture, materials.sampler)
        else mi.setParameter("uEnvironmentMap", materials.whiteCubemap, materials.sampler)
        mi.setParameter("uUseEnvironmentMap", if (bind.useEnvironmentMap) 1f else 0f)
    }

    /**
     * The effective underwater state for one entry: the eye is inside
     * the prim's water volume, unless the description sets `U0` (spec
     * §3, underwater effect off for this prim). An absent `U` leaves
     * the effect on — the region/parcel EEP water has no such toggle to
     * fall back to.
     */
    private fun isUnderwaterEffect(entry: Entry): Boolean =
        entry.underwater && entry.plan.params.underwaterEffect != false

    /**
     * Reconcile the drawn water prims with the current plans and push the
     * per-sync uniforms. Runs on the object-sync cadence (scene version
     * change or 500 ms), like the region water's ~1/s cadence — the time
     * and camera uniforms ride every sync, so the waves keep moving.
     * Uniform sets are unconditional per sync (the region water does the
     * same); only the normal-map bind is applied-id gated.
     * [displacers] is the region's full displacer list (world space);
     * each prim water instance takes the ones whose Z range straddles its
     * own level and whose `x` cuts prims — the region water takes its own
     * selection in [EnvironmentRenderer].
     */
    fun sync(
        entries: List<Entry>,
        displacers: List<WaterPrimRender.DisplacerCutGeometry>,
        sample: EnvSample,
        camera: FloatArray,
        timeSeconds: Float,
        pixelAngle: Float,
        light: Lighting,
    ) {
        val keep = HashSet<UUID>()
        for (entry in entries) {
            val id = entry.plan.objectId ?: continue
            if (entry.geometry.indexCount == 0 || entry.geometry.indexCount > 65535) continue
            keep += id
            var pw = prims[id]
            if (pw == null) {
                pw = create(id, entry)
                prims[id] = pw
            } else {
                if (!entry.geometry.positions.contentEquals(pw.positions)) {
                    rebuildGeometry(pw, entry.geometry)
                }
                pw.worldBounds = computeWorldAabb(entry.geometry.positions, entry.plan.waterLevel, entry.walls.positions)
                pw.eyeInsideVolume = entry.underwater
            }
            updateUniforms(pw, entry, displacers, sample, camera, timeSeconds, pixelAngle)
            syncWall(pw, entry, camera, light)
        }
        val stale = prims.keys.filter { it !in keep }
        for (id in stale) destroyPrim(prims.remove(id)!!)
        if (prims.isEmpty()) {
            cachedWaterPrimBounds = emptyList()
            cachedEyeInsideAnyWaterPrim = false
        } else {
            val boundsList = ArrayList<WaterAabb>(prims.size)
            var eyeInside = false
            for (pw in prims.values) {
                boundsList.add(pw.worldBounds)
                if (pw.eyeInsideVolume) eyeInside = true
            }
            cachedWaterPrimBounds = boundsList
            cachedEyeInsideAnyWaterPrim = eyeInside
        }
    }

    /**
     * Reconcile the finite-box walls for one prim: create the wall entity
     * on the first sync that carries walls, rebuild it when the wall
     * geometry moves, and destroy it when the plan stops being a finite
     * box (or the geometry empties). A wall entity is never created for a
     * plan without walls.
     */
    private fun syncWall(pw: PrimWater, entry: Entry, camera: FloatArray, light: Lighting) {
        val walls = entry.walls
        if (walls.indexCount == 0 || walls.indexCount > 65535) {
            pw.wall?.let { destroyWall(it); pw.wall = null }
            return
        }
        var wall = pw.wall
        if (wall == null) {
            wall = createWall(entry, camera, light)
            pw.wall = wall
        } else if (!walls.positions.contentEquals(wall.positions)) {
            wall.gpuFace.destroy(engine)
            wall.gpuFace = uploadWalls(walls)
            val inst = engine.renderableManager.getInstance(wall.entity)
            if (inst != 0) {
                engine.renderableManager.setGeometryAt(
                    inst, 0, RenderableManager.PrimitiveType.TRIANGLES,
                    wall.gpuFace.vb, wall.gpuFace.ib, 0, walls.indexCount,
                )
            }
            wall.positions = walls.positions
        }
        updateWallUniforms(wall, entry, camera, light)
    }

    private fun createWall(entry: Entry, camera: FloatArray, light: Lighting): WallWater {
        val p = entry.plan.params
        val mi = materials.primBlend.createInstance()
        val c = p.colour
        mi.setParameter("uColor", c.r, c.g, c.b, p.wallAlpha)
        mi.setParameter("uGlow", 0f)
        mi.setParameter("uFullbright", 0f)
        mi.setParameter("uUseTexture", 0f)
        mi.setParameter("uUvXform", 1f, 1f, 0f, 0f)
        mi.setParameter("uRotation", 0f)
        mi.setParameter("uTexture", materials.white, materials.sampler)
        materials.applyLight(mi, light)
        val gpuFace = uploadWalls(entry.walls)
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1).boundingBox(gpuFace.bounds)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, 0, entry.walls.indexCount).material(0, mi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_WATER).castShadows(false).receiveShadows(false)
            // Water layer only: the refraction pass deselects this bit, so the
            // walls never appear in the behind-water target (see WaterRenderLayers).
            .layerMask(WaterRenderLayers.WATER_LAYER_SELECT, WaterRenderLayers.WATER_LAYER_VALUES)
            .build(engine, entity)
        scene.addEntity(entity)
        val wall = WallWater(entity, gpuFace, mi, entry.walls.positions)
        updateWallUniforms(wall, entry, camera, light)
        return wall
    }

    /** Pack the wall triangle soup into the prim vertex layout (position + tangent frame + UV), world space, identity transform. */
    private fun uploadWalls(walls: WaterPrimRender.WallGeometry): GpuFace {
        val face = MeshFace(0, walls.positions, walls.normals, walls.uvs, IntArray(walls.indexCount) { it })
        return Geometry.upload(engine, face)
    }

    /** Per-sync wall uniforms: the live lighting plus the prim's own water-fog parameters (face-0 colour, clarity density, water level). The density is modified by the `u` fog modifier while the eye is inside this prim's water (WaterFog.getModifiedWaterFogDensity) — above water the raw density is returned unchanged, so the above-water look is identical. */
    private fun updateWallUniforms(wall: WallWater, entry: Entry, camera: FloatArray, light: Lighting) {
        val p = entry.plan.params
        materials.applyLight(wall.mi, light)
        materials.applyPrimWaterFog(
            wall.mi,
            floatArrayOf(p.colour.r, p.colour.g, p.colour.b),
            WaterFog.modifiedWaterFogDensity(p.fogDensity.toDouble(), p.fogModifier.toDouble(), isUnderwaterEffect(entry)).toFloat(),
            1f / maxOf(light.lightDir[2], 0.3f),
            entry.plan.waterLevel,
            camera,
        )
    }

    private fun destroyWall(wall: WallWater) {
        scene.remove(wall.entity)
        engine.destroyEntity(wall.entity)
        EntityManager.get().destroy(wall.entity)
        wall.gpuFace.destroy(engine)
        engine.destroyMaterialInstance(wall.mi)
    }

    private fun create(id: UUID, entry: Entry): PrimWater {
        val mi = materials.water.createInstance()
        val underwaterMi = materials.underwater.createInstance()
        // Wave tables from the web renderer (WATER_WAVES in sky.ts) — the
        // same constants EnvironmentRenderer sets on the region water
        // instance; the analytic fallback path needs them.
        mi.setParameter("uFrequency", 17.951958f, 12.566371f, 8.975979f, 15.707963f)
        mi.setParameter("uPhase", 1.73f, 0.64f, 1.27f, 0.9f)
        mi.setParameter("uAmplitude", 0.5f, 0.5f, 0.3f, 0.4f)
        mi.setParameter("uDirection01", 1f, 0.3f, 0.4f, 0.75f)
        mi.setParameter("uDirection23", -0.5f, 0.7f, 0.63f, -0.3f)
        mi.setParameter("uNormalScale", 0.06f)
        // Normal-map path: bound white until the fetch lands; uUseNormalMap
        // flips to 1 in updateUniforms() once the resolved map has uploaded.
        mi.setParameter("uNormalMap", materials.white, materials.sampler)
        mi.setParameter("uNormalMap2", materials.white, materials.sampler)
        mi.setParameter("uUseNormalMap", 0f)
        mi.setParameter("uWaterBlend", 0f)
        // Reflection env: white placeholder + analytic atmosphereColor
        // until the cubemap binds — unless it already has: a prim created
        // after the cubemap landed resolves against the current applied
        // state and starts in the bound state, so it never shows the
        // analytic path until a rebind that may never come. See
        // bindEnvironmentMap() for the bind policy.
        mi.setParameter("uEnvironmentMap", materials.whiteCubemap, materials.sampler)
        mi.setParameter("uUseEnvironmentMap", 0f)
        val initialEnvBind = resolveEnvironmentMapBind(appliedEnvironmentMap, null)
        if (initialEnvBind.changed) applyEnvironmentMapBind(mi, initialEnvBind)
        mi.setParameter("uDynamicWaves", 1f)
        mi.setParameter("uTurbulence", 0f)
        mi.setParameter("uCaustics", 0f)
        mi.setParameter("uDisplacerCount", 0f)
        mi.setParameter("uRefractionOffset", 0f)
        mi.setParameter("uRefractionEta", 0f)
        mi.setParameter("uRefractionDispersion", 0f)
        mi.setParameter("uRefractionDepth", 1f)
        underwaterMi.setParameter("uLightDir", 0f, 0f, 1f)
        underwaterMi.setParameter("uVolumetric", 0f)
        // Refraction texture: a prim created after the pass produced its
        // first texture starts in the bound state; before that the white
        // placeholder + flag 0 keep the analytic path. See
        // bindRefractionMap() for the bind policy.
        applyRefractionMapBind(mi, appliedRefractionMap)
        val (vb, ib) = buildBuffers(entry.geometry)
        val entity = EntityManager.get().create()
        val bounds = footprintBounds(entry.geometry.positions, entry.plan.waterLevel)
        RenderableManager.Builder(1).boundingBox(bounds)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, entry.geometry.indexCount).material(0, mi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_WATER).castShadows(false).receiveShadows(false)
            // Water layer only: the refraction pass deselects this bit, so the
            // surface never appears in the behind-water target (see WaterRenderLayers).
            .layerMask(WaterRenderLayers.WATER_LAYER_SELECT, WaterRenderLayers.WATER_LAYER_VALUES)
            .build(engine, entity)
        scene.addEntity(entity)
        val worldBounds = computeWorldAabb(entry.geometry.positions, entry.plan.waterLevel, entry.walls.positions)
        return PrimWater(
            id, entity, vb, ib, mi, underwaterMi, entry.geometry.positions,
            null, null, false, null, false, worldBounds, entry.underwater,
        )
    }

    private fun rebuildGeometry(pw: PrimWater, geometry: WaterPrimRender.SurfaceGeometry) {
        val inst = engine.renderableManager.getInstance(pw.entity)
        if (inst != 0) {
            pw.vb?.let { engine.destroyVertexBuffer(it) }
            pw.ib?.let { engine.destroyIndexBuffer(it) }
            val (vb, ib) = buildBuffers(geometry)
            pw.vb = vb; pw.ib = ib
            engine.renderableManager.setGeometryAt(inst, 0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, geometry.indexCount)
            // No setBoundingBox on RenderableManager: the entity is built
            // with culling(false), so the stale box is never consulted.
        }
        pw.positions = geometry.positions
    }

    private fun buildBuffers(geometry: WaterPrimRender.SurfaceGeometry): Pair<VertexBuffer, IndexBuffer> {
        val vb = VertexBuffer.Builder().bufferCount(1).vertexCount(geometry.indexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12).build(engine)
        val vd = ByteBuffer.allocateDirect(geometry.positions.size * 4).order(ByteOrder.nativeOrder())
            .also { b -> geometry.positions.forEach { b.putFloat(it) }; b.flip() }
        vb.setBufferAt(engine, 0, vd)
        val ib = IndexBuffer.Builder().indexCount(geometry.indexCount).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        val id = ByteBuffer.allocateDirect(geometry.indexCount * 2).order(ByteOrder.nativeOrder())
            .also { b -> for (i in 0 until geometry.indexCount) b.putShort(i.toShort()); b.flip() }
        ib.setBuffer(engine, id)
        return vb to ib
    }

    private fun footprintBounds(positions: FloatArray, waterLevel: Float): Box {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in positions.indices step 3) {
            if (positions[i] < minX) minX = positions[i]
            if (positions[i] > maxX) maxX = positions[i]
            if (positions[i + 1] < minY) minY = positions[i + 1]
            if (positions[i + 1] > maxY) maxY = positions[i + 1]
        }
        return Box((minX + maxX) / 2, (minY + maxY) / 2, waterLevel, (maxX - minX) / 2, (maxY - minY) / 2, 1f)
    }

    private fun computeWorldAabb(positions: FloatArray, waterLevel: Float, wallPositions: FloatArray): WaterAabb {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = waterLevel - FilamentRenderPolicy.REGION_WATER_SLAB_HALF_Z_METERS
        var maxZ = waterLevel + FilamentRenderPolicy.REGION_WATER_SLAB_HALF_Z_METERS
        var i = 0
        while (i + 2 < positions.size) {
            val x = positions[i]; val y = positions[i + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            i += 3
        }
        var w = 0
        while (w + 2 < wallPositions.size) {
            val x = wallPositions[w]; val y = wallPositions[w + 1]; val z = wallPositions[w + 2]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
            w += 3
        }
        if (minX > maxX || minY > maxY) {
            return WaterAabb(0f, 0f, minZ, 0f, 0f, maxZ)
        }
        return WaterAabb(minX, minY, minZ, maxX, maxY, maxZ)
    }

    private fun updateUniforms(
        pw: PrimWater,
        entry: Entry,
        displacers: List<WaterPrimRender.DisplacerCutGeometry>,
        sample: EnvSample,
        camera: FloatArray,
        timeSeconds: Float,
        pixelAngle: Float,
    ) {
        val mi = pw.mi
        val p = entry.plan.params
        val sky = sample.sky; val st = sample.state
        setAtmosphereUniforms(mi, sample)
        // Face-0 colour is the water's fog tint (spec §2); the fog density
        // is the clarity-derived one — the same uFogColor/uFogDensity pair
        // the region water takes from its EEP water.
        val c = p.colour
        mi.setParameter("uFogColor", c.r, c.g, c.b)
        mi.setParameter("uFogDensity", p.fogDensity)
        mi.setParameter("uFresnelScale", p.fresnelScale)
        mi.setParameter("uFresnelOffset", p.fresnelOffset)
        mi.setParameter("uLightDir", st.lightDirection[0].toFloat(), st.lightDirection[1].toFloat(), st.lightDirection[2].toFloat())
        mi.setParameter("uLightColor", st.lightDiffuse[0].toFloat(), st.lightDiffuse[1].toFloat(), st.lightDiffuse[2].toFloat())
        // Water ambient (design §6, E-6, session 259): the RAISED sunAmbient —
        // the trunk's flat analogue of the viewer's raised amblit for water.
        val am = if (st.sunUp) st.sunAmbient else st.moonAmbient
        mi.setParameter("uSurfaceAmbient", am[0].toFloat(), am[1].toFloat(), am[2].toFloat())
        mi.setParameter("uCameraPos", camera[0], camera[1], camera[2])
        // Wind + time scale (spec §3 S/W/O, :core WaterPrimWind): the
        // description's wave directions are prim-local (rotate with prim
        // yaw); the resolver turns them into world frame, rotates them by
        // the wind rotation O, and scales their scroll rate by the wind
        // speed W. The time scale S scales uTime, so it moves every
        // time-driven term in water.mat at once (normal-map scroll,
        // analytic phase, displacer wake). With no keys the resolved
        // values are today's values.
        val wind = WaterPrimWind.resolve(
            p.largeWaveDirection, p.smallWaveDirection, entry.rotation,
            p.windSpeed, p.windRotation, p.timeScale,
        )
        mi.setParameter("uTime", WaterPrimWind.scaledTime(timeSeconds, p.timeScale))
        mi.setParameter("uPixelAngle", pixelAngle)
        mi.setParameter("uWaterHeight", entry.plan.waterLevel)
        mi.setParameter("uWaveDir1", wind.largeDirection[0], wind.largeDirection[1])
        mi.setParameter("uWaveDir2", wind.smallDirection[0], wind.smallDirection[1])
        val ns = p.waveletNormalScale
        mi.setParameter("uNormalScaleMap", ns[0], ns[1], ns[2])
        // Turbulence (spec §3 `T`, 0-1): the small-wave boost, applied in
        // water.mat in both the normal-mapped and the analytic paths (see
        // the .mat comment). Absent = 0 = today's surface exactly; the
        // region water never sets it and stays at the .mat default 0.
        mi.setParameter("uTurbulence", p.turbulence ?: 0f)
        // Dynamic waves (spec §3 `Y`, 0/1): the wave-time gate, applied
        // in water.mat in both paths (see the .mat comment). Y = 0 freezes
        // the wave field at its t = 0 shape; absent = 1 = today's
        // animated surface. The region water never sets it and stays at
        // the .mat default 1; underwater.mat has no wave terms and does
        // not consume Y.
        mi.setParameter("uDynamicWaves", if (p.dynamicWaves == false) 0f else 1f)
        // Caustics (spec §3 `C`, 0-10): the surface-caustic shimmer on
        // the refracted colour, applied in water.mat from the wave-field
        // normal (see the .mat comment). Absent = 0 = today's colour
        // exactly; the region water never sets it and stays at the .mat
        // default 0. Underwater.mat and the finite-box walls have no wave
        // terms and do not consume C.
        mi.setParameter("uCaustics", p.caustics ?: 0f)
        // Screen-space refraction (spec §3 R/D/P): the resolved plan for
        // this prim — the eye side (camera below the prim's level) picks
        // the active a/b scale and inverts the IOR eta under the surface.
        // Set unconditionally every sync like the other water uniforms;
        // the shader only reads them while uUseRefraction is 1 (see
        // bindRefractionMap). The underwater variant (underwater.mat) has
        // no surface to refract through and does not consume R/D/P.
        val refraction = WaterPrimRefraction.resolve(
            p.refractionAbove, p.refractionBelow, p.refractionMode,
            p.refractionDepth, p.dispersion, camera[2] < entry.plan.waterLevel,
        )
        mi.setParameter("uRefractionOffset", refraction.offsetScale)
        mi.setParameter("uRefractionEta", refraction.eta ?: 0f)
        mi.setParameter("uRefractionDispersion", refraction.dispersion)
        mi.setParameter("uRefractionDepth", refraction.depthMeters)
        mi.setParameter("uWaterBlend", 0f)
        // Normal-map path (design §6, water normal maps): the description's
        // single normal map in both slots — no cross-fade, so the blend
        // stays 0. A map that has not landed yet keeps the analytic waves.
        val tex = gpuTextures.get(p.normalMapId)
        if (tex != null) {
            if (pw.appliedNormalMap != p.normalMapId || pw.appliedNormalMapTex !== tex.texture) {
                mi.setParameter("uNormalMap", tex.texture, materials.sampler)
                mi.setParameter("uNormalMap2", tex.texture, materials.sampler)
                pw.appliedNormalMap = p.normalMapId
                pw.appliedNormalMapTex = tex.texture
            }
            if (!pw.normalMapEnabled) { mi.setParameter("uUseNormalMap", 1f); pw.normalMapEnabled = true }
        } else if (pw.normalMapEnabled) {
            mi.setParameter("uNormalMap", materials.white, materials.sampler)
            mi.setParameter("uNormalMap2", materials.white, materials.sampler)
            mi.setParameter("uUseNormalMap", 0f)
            pw.normalMapEnabled = false; pw.appliedNormalMap = null; pw.appliedNormalMapTex = null
        }
        // PBR glint (design §6, water bullet; session 249, E-4): the
        // effective roughness (2x the blurMultiplier setting), the probe mip
        // level and the WATER_SPECULAR colour — see WaterGlint.kt.
        val rough = WaterGlint.glintRoughness(p.blurMultiplier.toDouble())
        mi.setParameter("uRoughness", rough.toFloat())
        mi.setParameter("uReflectionLod", WaterGlint.probeLod(rough, DynamicCubemap.levelsFor()).toFloat())
        val spec = WaterGlint.waterSpecular(st.lightDiffuse, st.lightDirection)
        mi.setParameter("uSpecular", spec[0].toFloat(), spec[1].toFloat(), spec[2].toFloat())
        // Displacer cuts (spec §3 d/x/k): the displacers whose Z range
        // straddles this prim's own water level and whose `x` cuts prims —
        // set unconditionally every sync like the other water uniforms, so
        // a displacer that moves or leaves takes effect on the next sync.
        materials.applyDisplacers(mi, WaterPrimRender.cutsForLevel(displacers, entry.plan.waterLevel, DisplacerCut.PRIMS))
        // Underwater variant (spec §4 "camera inside", `U` key): the
        // prim's own underwater material instance rides every sync with
        // the prim's fog — face-0 colour, clarity density modified by
        // the `u` fog modifier (WaterFog.getModifiedWaterFogDensity,
        // always the underwater branch: this instance is only bound
        // while the eye is inside) — at the prim's level, so the swap
        // never shows stale values. The entity swaps material instances
        // when the eye crosses into/out of the prim's water — the region
        // water's swap in EnvironmentRenderer, per prim.
        val uwMi = pw.underwaterMi
        uwMi.setParameter("uFogColor", c.r, c.g, c.b)
        uwMi.setParameter("uFogDensity", WaterFog.modifiedWaterFogDensity(p.fogDensity.toDouble(), p.fogModifier.toDouble(), true).toFloat())
        uwMi.setParameter("uFogKS", WaterFog.waterFogKS(st.lightDirection[2]).toFloat())
        uwMi.setParameter("uWaterHeight", entry.plan.waterLevel)
        uwMi.setParameter("uCameraPos", camera[0], camera[1], camera[2])
        uwMi.setParameter("uSurfaceAmbient", am[0].toFloat(), am[1].toFloat(), am[2].toFloat())
        uwMi.setParameter("uLightColor", st.lightDiffuse[0].toFloat(), st.lightDiffuse[1].toFloat(), st.lightDiffuse[2].toFloat())
        // Volumetric lighting (spec §3 `V`, 0/1): the sun-direction
        // brightening of the underwater fog, applied in underwater.mat
        // (see the .mat comment for the trunk choice). V = 1 brightens
        // the fog where the eye looks toward the sun; absent = 0 =
        // today's fog exactly. The sun direction rides beside it every
        // sync, so the shader's normalize only ever runs on a real
        // direction. The region water never sets either and stays at the
        // .mat defaults. water.mat (the surface) and the finite-box
        // walls have no fog term of their own and do not consume V.
        uwMi.setParameter("uLightDir", st.lightDirection[0].toFloat(), st.lightDirection[1].toFloat(), st.lightDirection[2].toFloat())
        uwMi.setParameter("uVolumetric", if (p.volumetricLighting == true) 1f else 0f)
        val wantUnderwater = isUnderwaterEffect(entry)
        if (wantUnderwater != pw.underwater) {
            val inst = engine.renderableManager.getInstance(pw.entity)
            if (inst != 0) {
                engine.renderableManager.setMaterialInstanceAt(inst, 0, if (wantUnderwater) uwMi else mi)
            }
            pw.underwater = wantUnderwater
        }
    }

    private fun destroyPrim(pw: PrimWater) {
        pw.wall?.let { destroyWall(it); pw.wall = null }
        scene.remove(pw.entity)
        engine.destroyEntity(pw.entity)
        EntityManager.get().destroy(pw.entity)
        pw.vb?.let { engine.destroyVertexBuffer(it) }
        pw.ib?.let { engine.destroyIndexBuffer(it) }
        engine.destroyMaterialInstance(pw.mi)
        engine.destroyMaterialInstance(pw.underwaterMi)
    }

    /** Rebind or unbind any prim-water normal-map sampler referencing [oldTexture] before destruction. */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) {
        val target = replacement ?: materials.white
        for (pw in prims.values) {
            if (pw.appliedNormalMapTex === oldTexture) {
                pw.mi.setParameter("uNormalMap", target, materials.sampler)
                pw.mi.setParameter("uNormalMap2", target, materials.sampler)
                pw.appliedNormalMapTex = replacement
                if (replacement == null) {
                    pw.appliedNormalMap = null
                    if (pw.normalMapEnabled) {
                        pw.mi.setParameter("uUseNormalMap", 0f)
                        pw.normalMapEnabled = false
                    }
                }
            }
        }
    }

    fun destroy() {
        for (pw in prims.values) destroyPrim(pw)
        prims.clear()
        cachedWaterPrimBounds = emptyList()
        cachedEyeInsideAnyWaterPrim = false
    }
}

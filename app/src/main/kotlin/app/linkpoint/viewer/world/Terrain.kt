package app.linkpoint.viewer.world

import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * The region's ground: a 256 x 256 height grid coloured by the viewer's height-and-noise
 * composition. Detail textures are not decoded yet, so each layer shows its fallback colour.
 */
class TerrainRenderer(private val engine: Engine, private val scene: Scene, private val materials: Materials, private val textures: GpuTextures) {
    private val detailApplied = BooleanArray(4)
    private val detailTex = arrayOfNulls<Texture>(4)
    private var entity = 0
    private var face: GpuFace? = null
    private var composition: Texture? = null
    private val instance: MaterialInstance = materials.terrain.createInstance()
    private val clampSampler = TextureSampler(TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE)
    private var shownVersion = -1
    private var lastBuild = 0L
    private var visible = true
    private var inScene = false

    val isVisibleInScene: Boolean get() = inScene

    fun setVisible(show: Boolean) {
        visible = show
        if (entity != 0) {
            if (show && !inScene) {
                scene.addEntity(entity)
                inScene = true
            } else if (!show && inScene) {
                scene.remove(entity)
                inScene = false
            }
        }
    }

    init {
        instance.setParameter("uComposition", materials.white, clampSampler)
        for (i in 0..3) {
            instance.setParameter("uDetail$i", materials.white, materials.sampler)
            val c = TerrainComposition.FALLBACK_COLORS[i]
            instance.setParameter("uFallback$i", c[0], c[1], c[2])
        }
        instance.setParameter("uDetailUse", 0f, 0f, 0f, 0f)
        instance.setParameter("uTileScale", 256f / TerrainComposition.DETAIL_TILE_METRES)
    }

    private var terrainLightApplied = false
    private var lastLightPosX = 0f
    private var lastLightPosY = 0f
    private var lastLightPosZ = 0f
    private var lastLightColR = 0f
    private var lastLightColG = 0f
    private var lastLightColB = 0f
    private var lastAmbR = 0f
    private var lastAmbG = 0f
    private var lastAmbB = 0f

    fun setLight(l: Lighting, centerX: Float, centerY: Float, centerZ: Float) {
        // The material lights from a point; put it far away along the sun direction.
        val lx = centerX + l.lightDir[0] * 5000f
        val ly = centerY + l.lightDir[1] * 5000f
        val lz = centerZ + l.lightDir[2] * 5000f
        val cr = l.lightColor[0]; val cg = l.lightColor[1]; val cb = l.lightColor[2]
        val ar = l.ambient[0]; val ag = l.ambient[1]; val ab = l.ambient[2]
        if (terrainLightApplied &&
            kotlin.math.abs(lx - lastLightPosX) < 1f &&
            kotlin.math.abs(ly - lastLightPosY) < 1f &&
            kotlin.math.abs(lz - lastLightPosZ) < 1f &&
            kotlin.math.abs(cr - lastLightColR) < 1e-4f &&
            kotlin.math.abs(cg - lastLightColG) < 1e-4f &&
            kotlin.math.abs(cb - lastLightColB) < 1e-4f &&
            kotlin.math.abs(ar - lastAmbR) < 1e-4f &&
            kotlin.math.abs(ag - lastAmbG) < 1e-4f &&
            kotlin.math.abs(ab - lastAmbB) < 1e-4f
        ) {
            return
        }
        terrainLightApplied = true
        lastLightPosX = lx; lastLightPosY = ly; lastLightPosZ = lz
        lastLightColR = cr; lastLightColG = cg; lastLightColB = cb
        lastAmbR = ar; lastAmbG = ag; lastAmbB = ab
        instance.setParameter("uLightPos", lx, ly, lz)
        instance.setParameter("uLightColor", cr, cg, cb)
        instance.setParameter("uAmbientColor", ar, ag, ab)
    }

    /** Bind the four detail textures as they finish downloading; until then each layer shows its fallback colour. */
    fun updateDetail(info: TerrainInfo?) {
        if (info == null) return
        for (i in 0..3) {
            if (detailApplied[i]) continue
            val id = info.detailTextureIds[i]
            if (id == app.linkpoint.core.scene.FaceAppearance.NULL_ID) continue
            val tex = textures.get(id) ?: continue
            instance.setParameter("uDetail$i", tex.texture, materials.sampler)
            detailTex[i] = tex.texture
            detailApplied[i] = true
            instance.setParameter("uDetailUse", if (detailApplied[0]) 1f else 0f, if (detailApplied[1]) 1f else 0f, if (detailApplied[2]) 1f else 0f, if (detailApplied[3]) 1f else 0f)
        }
    }

    /** Rebind or unbind any terrain detail sampler referencing [oldTexture] before Filament destroys it. */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) {
        var changed = false
        val target = replacement ?: materials.white
        for (i in 0..3) {
            if (detailTex[i] === oldTexture) {
                instance.setParameter("uDetail$i", target, materials.sampler)
                detailTex[i] = replacement
                if (replacement == null) {
                    detailApplied[i] = false
                    changed = true
                }
            }
        }
        if (changed) {
            instance.setParameter("uDetailUse", if (detailApplied[0]) 1f else 0f, if (detailApplied[1]) 1f else 0f, if (detailApplied[2]) 1f else 0f, if (detailApplied[3]) 1f else 0f)
        }
    }

    /** Rebuild the mesh and colour texture when new patches have arrived (at most about once a second). */
    fun update(h: Heightmap, info: TerrainInfo?, gridX: Int, gridY: Int, nowNanos: Long) {
        if (h.version == shownVersion || h.patchCount == 0) return
        if (nowNanos - lastBuild < 1_000_000_000L && !h.isComplete) return
        shownVersion = h.version; lastBuild = nowNanos

        val n = Heightmap.SIZE
        val heights = h.heights.copyOf()
        // Composition colours.
        val values = if (info != null) {
            TerrainComposition.compose(heights, n, TerrainComposition.Params(info.startHeights, info.heightRanges, gridX * 256.0, gridY * 256.0))
        } else FloatArray(n * n) { 1.5f }
        val bytes = TerrainComposition.toBytes(values)
        val oldComposition = composition
        val tex = Texture.Builder().width(n).height(n).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.R8).build(engine)
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        for (j in n - 1 downTo 0) {
            buf.put(bytes, j * n, n)
        }
        buf.flip()
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.R, Texture.Type.UBYTE))
        composition = tex
        instance.setParameter("uComposition", tex, clampSampler)
        oldComposition?.let { engine.destroyTexture(it) }

        // Mesh: one vertex per sample, normals from central differences, v = row / 255 matching the texture rows.
        val pos = FloatArray(n * n * 3); val nrm = FloatArray(n * n * 3); val uv = FloatArray(n * n * 2)
        for (j in 0 until n) for (i in 0 until n) {
            val k = j * n + i
            pos[k * 3] = i.toFloat(); pos[k * 3 + 1] = j.toFloat(); pos[k * 3 + 2] = heights[k]
            val hl = heights[j * n + maxOf(i - 1, 0)]; val hr = heights[j * n + minOf(i + 1, n - 1)]
            val hd = heights[maxOf(j - 1, 0) * n + i]; val hu = heights[minOf(j + 1, n - 1) * n + i]
            val dx = (hr - hl) / (minOf(i + 1, n - 1) - maxOf(i - 1, 0)); val dy = (hu - hd) / (minOf(j + 1, n - 1) - maxOf(j - 1, 0))
            val len = sqrt(dx * dx + dy * dy + 1f)
            nrm[k * 3] = -dx / len; nrm[k * 3 + 1] = -dy / len; nrm[k * 3 + 2] = 1f / len
            uv[k * 2] = i / (n - 1f); uv[k * 2 + 1] = j / (n - 1f)
        }
        val idx = IntArray((n - 1) * (n - 1) * 6)
        var t = 0
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val a = j * n + i; val b = a + 1; val c = a + n; val d = c + 1
            idx[t++] = a; idx[t++] = b; idx[t++] = d; idx[t++] = a; idx[t++] = d; idx[t++] = c // counter-clockwise seen from above
        }
        val newFace = Geometry.upload(engine, MeshFace(0, pos, nrm, uv, idx))
        val old = face; val oldEntity = entity
        val e = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(newFace.bounds)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, newFace.vb, newFace.ib, 0, newFace.indexCount)
            .material(0, instance).culling(false)
            // Spot shadows (design §6, E-3): terrain casts into the spot
            // shadow maps, like the viewer terrain pool's renderShadow.
            // receiveShadows stays the Filament default (true).
            .castShadows(true).build(engine, e)
        val wasInScene = inScene
        if (visible) {
            scene.addEntity(e)
            inScene = true
        } else {
            inScene = false
        }
        entity = e; face = newFace
        if (oldEntity != 0) {
            if (wasInScene) scene.remove(oldEntity)
            engine.destroyEntity(oldEntity)
            EntityManager.get().destroy(oldEntity)
        }
        old?.destroy(engine)
    }

    fun destroy() {
        if (entity != 0) {
            if (inScene) scene.remove(entity)
            inScene = false
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        face?.destroy(engine)
        engine.destroyMaterialInstance(instance)
        composition?.let { engine.destroyTexture(it) }
        composition = null
        for (i in 0..3) { detailTex[i] = null; detailApplied[i] = false }
    }
}

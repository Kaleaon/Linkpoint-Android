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
import java.util.UUID
import kotlin.math.sqrt

/**
 * The region's ground: a 256 x 256 height grid coloured by the viewer's height-and-noise
 * composition and lit by Filament's scene lighting and shadow maps.
 */
class TerrainRenderer(private val engine: Engine, private val scene: Scene, private val materials: Materials, private val textures: GpuTextures) {
    private val detailApplied = BooleanArray(4)
    private val detailTex = arrayOfNulls<Texture>(4)
    private val detailIds = arrayOfNulls<UUID>(4)
    private val detailIsPreview = BooleanArray(4)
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

    /** Bind the four detail textures as they finish downloading; until then each layer shows its fallback colour. */
    fun updateDetail(info: TerrainInfo?) {
        if (info == null) return
        reconcileTerrainDetailSlots(
            detailTextureIds = info.detailTextureIds,
            detailApplied = detailApplied,
            detailTex = detailTex,
            detailIds = detailIds,
            detailIsPreview = detailIsPreview,
            fallbackTexture = materials.white,
            resolveTexture = { id -> textures.get(id)?.let { it.texture to it.isPreviewMip } },
            bindSlot = { slot, texture -> instance.setParameter("uDetail$slot", texture, materials.sampler) },
            updateDetailUse = { applied ->
                instance.setParameter(
                    "uDetailUse",
                    if (applied[0]) 1f else 0f,
                    if (applied[1]) 1f else 0f,
                    if (applied[2]) 1f else 0f,
                    if (applied[3]) 1f else 0f,
                )
            },
        )
    }

    /** Rebind or unbind any terrain detail sampler referencing [oldTexture] before Filament destroys it. */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) {
        handleTerrainDetailTextureDestroy(
            oldTexture = oldTexture,
            replacement = replacement,
            detailApplied = detailApplied,
            detailTex = detailTex,
            detailIds = detailIds,
            detailIsPreview = detailIsPreview,
            fallbackTexture = materials.white,
            bindSlot = { slot, texture -> instance.setParameter("uDetail$slot", texture, materials.sampler) },
            updateDetailUse = { applied ->
                instance.setParameter(
                    "uDetailUse",
                    if (applied[0]) 1f else 0f,
                    if (applied[1]) 1f else 0f,
                    if (applied[2]) 1f else 0f,
                    if (applied[3]) 1f else 0f,
                )
            },
        )
    }

    /** Rebuild the mesh and colour texture when new patches have arrived (at most about once a second). */
    fun update(h: Heightmap, info: TerrainInfo?, gridX: Int, gridY: Int, nowNanos: Long) {
        if (h.version == shownVersion || h.patchCount == 0) return
        if (nowNanos - lastBuild < 1_000_000_000L && !h.isComplete) return
        shownVersion = h.version
        lastBuild = nowNanos

        val n = Heightmap.SIZE
        val heights = h.heights.copyOf()
        // Composition colours.
        val values = if (info != null) {
            TerrainComposition.compose(heights, n, TerrainComposition.Params(info.startHeights, info.heightRanges, gridX * 256.0, gridY * 256.0))
        } else {
            FloatArray(n * n) { 1.5f }
        }
        val bytes = TerrainComposition.toBytes(values)
        val oldComposition = composition
        val tex = Texture.Builder().width(n).height(n).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.R8).build(engine)
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        for (j in n - 1 downTo 0) {
            buf.put(bytes, j * n, n)
        }
        buf.flip()
        tex.uploadImage(engine, 0, buf, Texture.Format.R, Texture.Type.UBYTE)
        composition = tex
        instance.setParameter("uComposition", tex, clampSampler)
        oldComposition?.let { engine.destroyTexture(it) }

        // Mesh: one vertex per sample, normals from central differences, v = row / 255 matching the texture rows.
        val pos = FloatArray(n * n * 3)
        val nrm = FloatArray(n * n * 3)
        val uv = FloatArray(n * n * 2)
        for (j in 0 until n) {
            for (i in 0 until n) {
                val k = j * n + i
                pos[k * 3] = i.toFloat()
                pos[k * 3 + 1] = j.toFloat()
                pos[k * 3 + 2] = heights[k]
                val hl = heights[j * n + maxOf(i - 1, 0)]
                val hr = heights[j * n + minOf(i + 1, n - 1)]
                val hd = heights[maxOf(j - 1, 0) * n + i]
                val hu = heights[minOf(j + 1, n - 1) * n + i]
                val dx = (hr - hl) / (minOf(i + 1, n - 1) - maxOf(i - 1, 0))
                val dy = (hu - hd) / (minOf(j + 1, n - 1) - maxOf(j - 1, 0))
                val len = sqrt(dx * dx + dy * dy + 1f)
                nrm[k * 3] = -dx / len
                nrm[k * 3 + 1] = -dy / len
                nrm[k * 3 + 2] = 1f / len
                uv[k * 2] = i / (n - 1f)
                uv[k * 2 + 1] = j / (n - 1f)
            }
        }
        val idx = IntArray((n - 1) * (n - 1) * 6)
        var t = 0
        for (j in 0 until n - 1) {
            for (i in 0 until n - 1) {
                val a = j * n + i
                val b = a + 1
                val c = a + n
                val d = c + 1
                idx[t++] = a
                idx[t++] = b
                idx[t++] = d
                idx[t++] = a
                idx[t++] = d
                idx[t++] = c // counter-clockwise seen from above
            }
        }
        val newFace = Geometry.upload(engine, MeshFace(0, pos, nrm, uv, idx))
        val old = face
        val oldEntity = entity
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
        entity = e
        face = newFace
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
        for (i in 0..3) {
            detailTex[i] = null
            detailApplied[i] = false
            detailIds[i] = null
            detailIsPreview[i] = false
        }
    }
}

internal fun <T : Any> reconcileTerrainDetailSlots(
    detailTextureIds: List<UUID>,
    detailApplied: BooleanArray,
    detailTex: Array<T?>,
    detailIds: Array<UUID?>,
    detailIsPreview: BooleanArray,
    fallbackTexture: T,
    resolveTexture: (UUID) -> Pair<T, Boolean>?,
    bindSlot: (slot: Int, texture: T) -> Unit,
    updateDetailUse: (BooleanArray) -> Unit,
) {
    var detailUseChanged = false
    for (i in 0..3) {
        val id = detailTextureIds.getOrNull(i) ?: app.linkpoint.core.scene.FaceAppearance.NULL_ID
        if (id == app.linkpoint.core.scene.FaceAppearance.NULL_ID) {
            if (detailTex[i] != null) {
                bindSlot(i, fallbackTexture)
                detailTex[i] = null
            }
            if (detailApplied[i]) {
                detailApplied[i] = false
                detailUseChanged = true
            }
            detailIds[i] = null
            detailIsPreview[i] = false
            continue
        }
        if (detailIds[i] != id) {
            if (detailTex[i] != null) {
                bindSlot(i, fallbackTexture)
                detailTex[i] = null
            }
            if (detailApplied[i]) {
                detailApplied[i] = false
                detailUseChanged = true
            }
            detailIds[i] = id
            detailIsPreview[i] = false
        }
        if (detailApplied[i] && !detailIsPreview[i]) continue
        val resolved = resolveTexture(id)
        if (resolved == null) {
            if (detailTex[i] != null) {
                bindSlot(i, fallbackTexture)
                detailTex[i] = null
            }
            if (detailApplied[i]) {
                detailApplied[i] = false
                detailUseChanged = true
            }
            detailIsPreview[i] = false
            continue
        }
        val (texture, isPreview) = resolved
        if (detailTex[i] !== texture || !detailApplied[i] || detailIsPreview[i] != isPreview) {
            bindSlot(i, texture)
            detailTex[i] = texture
            detailIds[i] = id
            detailIsPreview[i] = isPreview
            if (!detailApplied[i]) {
                detailApplied[i] = true
                detailUseChanged = true
            }
        }
    }
    if (detailUseChanged) {
        updateDetailUse(detailApplied)
    }
}

internal fun <T : Any> handleTerrainDetailTextureDestroy(
    oldTexture: T,
    replacement: T?,
    detailApplied: BooleanArray,
    detailTex: Array<T?>,
    detailIds: Array<UUID?>,
    detailIsPreview: BooleanArray,
    fallbackTexture: T,
    bindSlot: (slot: Int, texture: T) -> Unit,
    updateDetailUse: (BooleanArray) -> Unit,
) {
    var changed = false
    val target = replacement ?: fallbackTexture
    for (i in 0..3) {
        if (detailTex[i] === oldTexture) {
            bindSlot(i, target)
            detailTex[i] = replacement
            if (replacement == null) {
                detailApplied[i] = false
                detailIds[i] = null
                detailIsPreview[i] = false
                changed = true
            } else {
                detailIsPreview[i] = false
            }
        }
    }
    if (changed) {
        updateDetailUse(detailApplied)
    }
}

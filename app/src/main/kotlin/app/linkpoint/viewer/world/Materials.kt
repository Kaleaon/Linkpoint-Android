package app.linkpoint.viewer.world

import android.content.Context
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** How the world is lit. Replaced by the region's environment when one is known. */
class Lighting(
    /** Direction towards the light, world space (Z up). */
    var lightDir: FloatArray = floatArrayOf(0.4f, 0.3f, 0.85f),
    var lightColor: FloatArray = floatArrayOf(0.8f, 0.78f, 0.72f),
    var ambient: FloatArray = floatArrayOf(0.35f, 0.38f, 0.45f),
    var sky: FloatArray = floatArrayOf(0.36f, 0.56f, 0.86f),
)

/**
 * The lit-material selection rule (design §6, Lumiya P3 s31 splice step 5): which faces
 * the Filament `lit` material serves and which stay on the hand-rolled unlit model.
 * Pure Kotlin over [FaceAppearance], so it is unit-tested on the JVM (LitMaterialTest).
 *
 * A face takes the lit path only when the unlit model has nothing it needs: not
 * fullbright (lighting must not touch it), no glow (glow is not yet an emissive term),
 * and opaque (there is no lit blend variant yet). Avatar placeholders are routed to
 * the unlit path by the caller, not by this rule.
 */
object LitMaterial {
    /**
     * Roughness until a PBR material asset or override supplies a real value.
     * Pinned by spec-capture (session 182): the official viewer's LLGLTFMaterial
     * constructor sets mMetallicFactor = mRoughnessFactor = 1.f (indra/llprimitive/
     * llgltfmaterial.cpp, pinned commit cf5868712b8a6cad93f7bdca550206a318f6c7fa;
     * the getDefault* accessors "MUST match the GLTF specification"). Base colour
     * (1,1,1,1), emissive (0,0,0), alpha cutoff 0.5, alpha mode OPAQUE,
     * double-sided false, texture transform identity — same source.
     */
    const val ROUGHNESS_DEFAULT = 1.0f
    /** Metallic until a PBR material asset or override supplies a real value (same pinned source as [ROUGHNESS_DEFAULT]). */
    const val METALLIC_DEFAULT = 1.0f

    fun shouldUseLit(app: FaceAppearance, blend: Boolean): Boolean =
        !app.fullbright && app.glow <= 0f && !blend && app.color[3] >= 0.99f
}

/** Loads the precompiled materials from assets (built from the .mat files in android-kotlin/materials with matc). */
class Materials(private val engine: Engine, private val context: Context) {
    private fun load(name: String): Material {
        val bytes = context.assets.open("materials/$name.filamat").use { it.readBytes() }
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.flip() }
        return Material.Builder().payload(buf, buf.remaining()).build(engine)
    }

    val prim = load("prim")
    val primBlend = load("prim_blend")
    /** First lit material (design §6): Filament `lit`, metallic-roughness, compiled from materials/prim_lit.mat with matc 1.53.4 (same flags as prim). */
    val primLit = load("prim_lit")
    val particle = load("particle")
    val particleAdd = load("particle_add")
    val flat = load("flat")
    /** Compiled from materials/terrain.mat (shared with the web renderer, same matc version and flags). */
    val terrain = load("terrain")
    /** Atmospheric sky dome and animated water, compiled from materials/sky.mat and water.mat (shared with the web renderer). */
    val sky = load("sky")
    val water = load("water")

    /** A 1x1 white texture bound to every sampler that has no real texture, so shaders can always sample. */
    val white: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D)
        .format(Texture.InternalFormat.RGBA8).build(engine).also {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
            it.setImage(engine, 0, Texture.PixelBufferDescriptor(px, Texture.Format.RGBA, Texture.Type.UBYTE))
        }
    val sampler = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT)

    private val instances = HashMap<String, MaterialInstance>()
    /** Lit instances are cached separately from unlit ones: [relight] must never push the
     * hand-rolled light parameters into a lit instance (it has no such parameters). */
    private val litInstances = HashMap<String, MaterialInstance>()

    /** A shared material instance for one face appearance (colour, glow, texture and its transform). */
    fun face(app: FaceAppearance, texture: Texture?, blend: Boolean, light: Lighting): MaterialInstance {
        val key = "$blend|${app.color.joinToString(",")}|${app.glow}|${app.fullbright}|${texture?.nativeObject}|${app.repeatU}|${app.repeatV}|${app.offsetU}|${app.offsetV}|${app.rotation}"
        return instances.getOrPut(key) {
            (if (blend) primBlend else prim).createInstance().also { mi ->
                mi.setParameter("uColor", app.color[0], app.color[1], app.color[2], app.color[3])
                mi.setParameter("uGlow", app.glow)
                mi.setParameter("uFullbright", if (app.fullbright) 1f else 0f)
                mi.setParameter("uUseTexture", if (texture != null) 1f else 0f)
                mi.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
                mi.setParameter("uRotation", app.rotation)
                mi.setParameter("uTexture", texture ?: white, sampler)
                applyLight(mi, light)
            }
        }
    }

    /**
     * A shared lit material instance for one face appearance. Lit faces need no
     * hand-rolled light parameters — the scene's IndirectLight and the directional sun
     * light them — so [applyLight] is never called on these.
     *
     * With no resolved PBR values the pinned sDefault factors apply (roughness/
     * metallic 1.0, base colour white — design §6, session 182). With [pbr], the
     * resolved asset + override values drive the instance (Phase 4 end-to-end,
     * step 2): roughness/metallic from the resolve, and the material base colour
     * multiplies the face colour.
     *
     * [texture] is the texture the face actually samples — the caller passes the
     * effective base-colour texture (design §6, step 4): the resolved material's
     * BASE_COLOR texture when it supplies one, else the face (TE) texture.
     * [khr] is that material texture's KHR_texture_transform, applied in the shader
     * after the TE transform (pinned textureUtilV.glsl order); null means identity.
     * The transform is only honoured when the material supplies the texture — the
     * caller passes null otherwise, so a face texture never picks up a stray
     * material transform.
     */
    fun faceLit(app: FaceAppearance, texture: Texture?, pbr: ResolvedPbr? = null, khr: TextureTransform? = null): MaterialInstance {
        val resolved = pbr ?: ResolvedPbr.resolve(null, null)
        val k = khr ?: TextureTransform()
        val key = "lit|${app.color.joinToString(",")}|${texture?.nativeObject}|${app.repeatU}|${app.repeatV}|${app.offsetU}|${app.offsetV}|${app.rotation}|${resolved.roughness}|${resolved.metallic}|${resolved.baseColor.joinToString(",")}|${k.offsetU}|${k.offsetV}|${k.scaleU}|${k.scaleV}|${k.rotation}"
        return litInstances.getOrPut(key) {
            primLit.createInstance().also { mi ->
                mi.setParameter("uColor", app.color[0] * resolved.baseColor[0], app.color[1] * resolved.baseColor[1], app.color[2] * resolved.baseColor[2], app.color[3])
                mi.setParameter("uRoughness", resolved.roughness)
                mi.setParameter("uMetallic", resolved.metallic)
                mi.setParameter("uUseTexture", if (texture != null) 1f else 0f)
                mi.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
                mi.setParameter("uRotation", app.rotation)
                mi.setParameter("uKhrXform", k.offsetU, k.offsetV, k.scaleU, k.scaleV)
                mi.setParameter("uKhrRotation", k.rotation)
                mi.setParameter("uTexture", texture ?: white, sampler)
            }
        }
    }

    fun applyLight(mi: MaterialInstance, l: Lighting) {
        mi.setParameter("uLightDir", l.lightDir[0], l.lightDir[1], l.lightDir[2])
        mi.setParameter("uLightColor", l.lightColor[0], l.lightColor[1], l.lightColor[2])
        mi.setParameter("uAmbientColor", l.ambient[0], l.ambient[1], l.ambient[2])
    }

    /** Re-apply the lighting to every cached face instance (when the environment changes). */
    fun relight(l: Lighting) { for (mi in instances.values) applyLight(mi, l) }

    fun destroy() {
        for (mi in instances.values) engine.destroyMaterialInstance(mi)
        instances.clear()
        for (mi in litInstances.values) engine.destroyMaterialInstance(mi)
        litInstances.clear()
        engine.destroyTexture(white)
        for (m in listOf(prim, primBlend, primLit, particle, particleAdd, flat, terrain, sky, water)) engine.destroyMaterial(m)
    }
}

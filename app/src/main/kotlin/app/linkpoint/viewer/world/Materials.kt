package app.linkpoint.viewer.world

import android.content.Context
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.WaterPrimRender
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.IdentityHashMap

/** How the world is lit. Replaced by the region's environment when one is known. */
class Lighting(
    /** Direction towards the light, world space (Z up). */
    var lightDir: FloatArray = floatArrayOf(0.4f, 0.3f, 0.85f),
    var lightColor: FloatArray = floatArrayOf(0.8f, 0.78f, 0.72f),
    var ambient: FloatArray = floatArrayOf(0.35f, 0.38f, 0.45f),
    var sky: FloatArray = floatArrayOf(0.36f, 0.56f, 0.86f),
    /**
     * Water-fog colour, sRGB as parsed from the water settings (design §6,
     * underwater bullet; session 247, E-4) — the shaders linearise it, as the
     * viewer does (`srgb_to_linear(kc.rgb)`, `waterFogF.glsl:73`). Default is
     * `Env.DEFAULT_WATER.fogColor`.
     */
    var fogColor: FloatArray = floatArrayOf(0.0156f, 0.149f, 0.2509f),
    /**
     * Water-fog density, already modified for the underwater state
     * (`WaterFog.modifiedWaterFogDensity` — the viewer's
     * `getModifiedWaterFogDensity`, `llsettingswater.cpp:378-401`). Default is
     * `Env.DEFAULT_WATER.fogDensity` (2.0; the default fogMod 0.25 only
     * changes it underwater).
     */
    var fogDensity: Float = 2.0f,
    /** `waterFogKS = 1 / max(lightDir.z, 0.3)` (`llsettingsvo.cpp:1123`). */
    var fogKS: Float = 1.0f / 0.85f,
    /** Region water height (RegionHandshake, default 20). */
    var waterHeight: Float = 20.0f,
)

/**
 * The lit-material selection rule (design §6, Lumiya P3 s31 splice step 5, step 6):
 * which faces the Filament `lit` material serves and which stay on the hand-rolled
 * unlit model. Pure Kotlin over [FaceAppearance] + the resolved alpha mode, so it is
 * unit-tested on the JVM (LitMaterialTest).
 *
 * A face takes the lit path only when the unlit model has nothing it needs: not
 * fullbright (lighting must not touch it). Glow is an emissive term now, not an
 * exclusion (design §6, E-5 emissive-alpha + PASS_GLOW, session 258): a glowing
 * opaque face stays lit — the viewer's both-passes shape, normal pool plus
 * `PASS_GLOW`/`PASS_GLTF_GLOW` (`llvovolume.cpp:6940–6950`) — with the TE glow
 * as an emissive additive in `prim_lit.mat` (`uGlow`), so the fragment exceeds
 * 1.0 and the Filament bloom threshold fires. A glowing MASK face cannot take
 * the masked variant (`canRenderAsMask` fails on glow, `llface.cpp:1192–1194` —
 * "glowing masks are hard to implement - don't mask"): the viewer routes it to
 * the alpha list, and the trunk routes it UNLIT, where `prim_blend` already
 * carries `uGlow` — the trunk analogue of the alpha pool's second draw.
 * The alpha mode then picks the variant (design §6, step 6; pinned official viewer
 * cf58687, llvovolume.cpp:5932–5935 forces OPAQUE and MASK into the opaque PBR pool,
 * BLEND keeps the alpha pool): MASK takes the masked lit variant regardless of the
 * TE alpha (the viewer's pool forcing); BLEND stays unlit (no lit blend variant —
 * the viewer's own BLEND shader, pbralphaF.glsl, is a magenta debug stub at this
 * commit); OPAQUE takes the opaque lit variant only when the face is actually opaque
 * (the old rule). Avatar placeholders are routed to the unlit path by the caller,
 * not by this rule.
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

    /** Which material serves a face: the unlit hand-rolled model, the opaque lit material, or the masked lit variant. */
    enum class LitVariant { UNLIT, OPAQUE, MASKED }

    fun litVariant(app: FaceAppearance, blend: Boolean, alphaMode: AlphaMode = AlphaMode.OPAQUE): LitVariant {
        if (app.fullbright) return LitVariant.UNLIT
        return when (alphaMode) {
            // Glowing masks are hard to implement — don't mask (llface.cpp:1192–1194).
            // The viewer routes them to the alpha list (llvovolume.cpp:5972–5994);
            // the trunk routes them UNLIT, where prim_blend already carries uGlow.
            AlphaMode.MASK -> if (app.glow > 0f) LitVariant.UNLIT else LitVariant.MASKED
            AlphaMode.BLEND -> LitVariant.UNLIT
            AlphaMode.OPAQUE -> if (!blend && app.color[3] >= 0.99f) LitVariant.OPAQUE else LitVariant.UNLIT
        }
    }

    /**
     * The viewer's `minimum_alpha` uniform for a resolved material (design §6,
     * step 6; pinned llfetchedgltfmaterial.cpp bind, :88–94): the cutoff, but
     * ONLY for MASK — OPAQUE and BLEND get −1.0, which can never discard (alpha
     * ≥ 0). The trunk's masked variant does the discard with Filament's own
     * masked blending instead of a uniform, so this is the documented mapping
     * (and the JVM-tested pin of it), not a shader input.
     */
    fun minimumAlpha(alphaMode: AlphaMode, alphaCutoff: Float): Float =
        if (alphaMode == AlphaMode.MASK) alphaCutoff else -1.0f

    fun shouldUseLit(app: FaceAppearance, blend: Boolean): Boolean =
        litVariant(app, blend) != LitVariant.UNLIT
}

/** Loads the precompiled materials from assets (built from the .mat files in android-kotlin/materials with matc). */
class Materials(private val engine: Engine, private val context: Context) {
    private fun load(name: String): Material {
        val startNs = System.nanoTime()
        val bytes = context.assets.open("materials/$name.filamat").use { it.readBytes() }
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.flip() }
        return Material.Builder().payload(buf, buf.remaining()).build(engine).also {
            MobileMaterialCompiler.recordAssetLoad(name, bytes.size, (System.nanoTime() - startNs) / 1_000_000L)
        }
    }

    val prim = load("prim")
    val primBlend = MobileMaterialCompiler.loadOrCompile(engine, context, "prim_blend", preferSourceOverAsset = true) ?: load("prim_blend")
    /** First lit material (design §6): Filament `lit`, metallic-roughness, compiled from materials/prim_lit.mat with matc 1.81.0 (same flags as prim). */
    val primLit = load("prim_lit")
    /**
     * Masked lit variant (design §6, step 6): the same shader as [primLit] with
     * `blending : masked`, compiled from materials/prim_lit_mask.mat — the MASK
     * alpha-mode faces. The discard threshold is set per instance
     * ([faceLitMasked]) from the resolved cutoff; the viewer's `minimum_alpha`
     * for OPAQUE/BLEND is −1.0 (never discards), which is the opaque [primLit]
     * having no discard at all.
     */
    val primLitMask = load("prim_lit_mask")
    val particle = MobileMaterialCompiler.loadOrCompile(engine, context, "particle", preferSourceOverAsset = true) ?: load("particle")
    val particleAdd = MobileMaterialCompiler.loadOrCompile(engine, context, "particle_add", preferSourceOverAsset = true) ?: load("particle_add")
    val flat = load("flat")
    /** Compiled from materials/terrain.mat (shared with the web renderer, same matc version and flags). */
    val terrain = load("terrain")
    /** Atmospheric sky dome and animated water, compiled from materials/sky.mat and water.mat (shared with the web renderer). */
    val sky = load("sky")
    val water = load("water")
    /** The water surface seen from below, compiled from materials/underwater.mat (design §6, water bullet; session 249, E-4). */
    val underwater = load("underwater")
    /** Procedural cloud layer on the sky dome, compiled from materials/clouds.mat (design §6, clouds). */
    val clouds = load("clouds")
    /** Star field on the sky dome, compiled from materials/stars.mat (design §6, stars — W-1, session 211). */
    val stars = load("stars")
    /** Additive pulsing 3D beacon shader compiled natively on mobile via filamat-android (cached as .filamat). */
    val beacon: Material? = MobileMaterialCompiler.loadOrCompile(engine, context, "beacon")
    /** GPU-skinned PBR lit material compiled natively on mobile via filamat-android (cached as .filamat). */
    val primLitSkinned: Material? = MobileMaterialCompiler.loadOrCompile(engine, context, "prim_lit_skinned")

    /** A 1x1 white texture bound to every sampler that has no real texture, so shaders can always sample. */
    val white: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D)
        .format(Texture.InternalFormat.RGBA8).build(engine).also {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
            it.setImage(engine, 0, Texture.PixelBufferDescriptor(px, Texture.Format.RGBA, Texture.Type.UBYTE))
        }
    /**
     * The cubemap twin of [white] (design §6, W-3, session 209): a 1x1 white
     * cubemap bound to `uEnvironmentMap` until the reflections texture lands,
     * so the sampler is never unbound — a 2D texture cannot stand in for a
     * samplerCubemap. Never sampled while the flag is 0; the flag, not the
     * placeholder, decides the reflection source.
     */
    val whiteCubemap: Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_CUBEMAP)
        .format(Texture.InternalFormat.RGBA8).build(engine).also { tex ->
            for (face in 0 until 6) {
                val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
                tex.setImage(engine, 0, 0, 0, face, 1, 1, 1, Texture.PixelBufferDescriptor(px, Texture.Format.RGBA, Texture.Type.UBYTE))
            }
        }
    val sampler = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT)
    /**
     * Screen-space clamp sampler for single-level offscreen targets such as
     * [RefractionPass] (`uRefractionMap`): `CLAMP_TO_EDGE` prevents refracted
     * UVs near viewport edges from wrapping to the opposite side of the screen,
     * and `LINEAR` matches a 1-level target with no mipmap chain.
     */
    val clampLinearSampler = TextureSampler(TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE)

    private enum class CacheKind { UNLIT, LIT, LIT_MASKED, LIT_SKINNED }

    private data class BoundTextureSlot(
        val instance: MaterialInstance,
        val cacheKind: CacheKind,
        val cacheKey: String,
        val textureParam: String,
        val useFlagParam: String?,
    )

    private val instances = HashMap<String, MaterialInstance>()
    /** Lit instances are cached separately from unlit ones: [relight] must never push the
     * hand-rolled light parameters into a lit instance (it has no such parameters). */
    private val litInstances = HashMap<String, MaterialInstance>()
    /** Masked lit instances are cached separately from opaque lit ones: a masked
     * instance carries its own threshold and must never be shared with an opaque face. */
    private val litMaskedInstances = HashMap<String, MaterialInstance>()
    /** GPU hardware-skinned lit instances backed by mobile-compiled `prim_lit_skinned.filamat`. */
    private val litSkinnedInstances = HashMap<String, MaterialInstance>()

    /** Reverse index from each bound non-placeholder [Texture] to the [MaterialInstance] slots referencing it. */
    private val textureBindings = IdentityHashMap<Texture, ArrayList<BoundTextureSlot>>()
    /** Instances removed from lookup maps after a bound texture changed/evicted, still kept alive until [destroy]. */
    private val retiredInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredLitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredLitMaskedInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredUnlitInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private val retiredUnlitBlendInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
    private var currentProjectorTexture: Texture? = null

    private fun trackTextureBinding(
        texture: Texture?,
        mi: MaterialInstance,
        cacheKind: CacheKind,
        cacheKey: String,
        textureParam: String,
        useFlagParam: String?,
    ) {
        if (texture == null || texture === white || texture === whiteCubemap) return
        textureBindings.getOrPut(texture) { ArrayList(4) }
            .add(BoundTextureSlot(mi, cacheKind, cacheKey, textureParam, useFlagParam))
    }

    private fun retireFromCache(kind: CacheKind, key: String, mi: MaterialInstance) {
        val removed = when (kind) {
            CacheKind.UNLIT -> if (instances[key] === mi) { instances.remove(key); true } else false
            CacheKind.LIT -> if (litInstances[key] === mi) { litInstances.remove(key); true } else false
            CacheKind.LIT_MASKED -> if (litMaskedInstances[key] === mi) { litMaskedInstances.remove(key); true } else false
            CacheKind.LIT_SKINNED -> if (litSkinnedInstances[key] === mi) { litSkinnedInstances.remove(key); true } else false
        }
        if (removed) {
            retiredInstances.add(mi)
            when (kind) {
                CacheKind.UNLIT -> {
                    retiredUnlitInstances.add(mi)
                    if (key.startsWith("true|")) retiredUnlitBlendInstances.add(mi)
                }
                CacheKind.LIT -> retiredLitInstances.add(mi)
                CacheKind.LIT_MASKED -> retiredLitMaskedInstances.add(mi)
                CacheKind.LIT_SKINNED -> Unit
            }
        }
    }

    /**
     * Rebind every cached/retired [MaterialInstance] sampler that currently references [oldTexture]
     * to [replacement] (or [white] when evicted) BEFORE `engine.destroyTexture(oldTexture)` runs.
     *
     * Filament 1.81's `FMaterialInstance::commit()` validates every bound sampler on dirty/rendered
     * instances and aborts with `SIGABRT` if any sampler holds a destroyed texture handle.
     */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) {
        val slots = textureBindings.remove(oldTexture)
        if (slots != null) {
            val target = replacement ?: white
            for (slot in slots) {
                slot.instance.setParameter(slot.textureParam, target, sampler)
                if (replacement == null && slot.useFlagParam != null) {
                    slot.instance.setParameter(slot.useFlagParam, 0f)
                }
                if (replacement != null && replacement !== white && replacement !== whiteCubemap) {
                    trackTextureBinding(replacement, slot.instance, slot.cacheKind, slot.cacheKey, slot.textureParam, slot.useFlagParam)
                }
                // Evict stale key embedding oldTexture.nativeObject to prevent ABA collisions on address reuse.
                retireFromCache(slot.cacheKind, slot.cacheKey, slot.instance)
            }
        }
        if (currentProjectorTexture === oldTexture) {
            val target = replacement ?: white
            forEachLitAndMaskedInstance { mi ->
                mi.setParameter("uProjMap", target, sampler)
                if (replacement == null) mi.setParameter("uUseProjector", 0f)
            }
            currentProjectorTexture = replacement
        }
    }

    private inline fun forEachLitAndMaskedInstance(action: (MaterialInstance) -> Unit) {
        for (mi in litInstances.values) action(mi)
        for (mi in litMaskedInstances.values) action(mi)
        for (mi in retiredLitInstances) action(mi)
        for (mi in retiredLitMaskedInstances) action(mi)
    }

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
                trackTextureBinding(texture, mi, CacheKind.UNLIT, key, "uTexture", "uUseTexture")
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
     *
     * The other three PBR channels (design §6, step 5; pinned official viewer
     * cf58687, llfetchedgltfmaterial.cpp bind): [normalTexture] /
     * [mrTexture] / [emissiveTexture] are the resolved material's textures for
     * those slots, or null — there is no face-texture fallback for them. Each has
     * its own KHR transform ([normalKhr] / [mrKhr] / [emissiveKhr]), honoured only
     * when that slot's material texture is the sampled one, matching the viewer's
     * four separate transform uniforms (pbropaqueV.glsl: one varying per channel).
     * The resolved emissive factor multiplies the sampled emissive texture
     * (pbropaqueF.glsl:103–104); the MR texture's G channel multiplies roughness
     * and its B channel multiplies metallic (pbropaqueF.glsl:99–101), and its R
     * (occlusion) channel feeds Filament's `material.ambientOcclusion` in both lit
     * materials (design §6, occlusion bullet; the viewer carries R
     * unmultiplied into the G-buffer and has no occlusion factor at all).
     * A missing channel texture binds [white] and its use-flag stays
     * 0, which is the viewer's always-bound fallback (flat normal / white)
     * reduced to the factors alone: no normal map leaves material.normal at the
     * geometric normal, no MR/emissive map leaves the resolved factors.
     */
    fun faceLit(
        app: FaceAppearance, texture: Texture?, pbr: ResolvedPbr? = null, khr: TextureTransform? = null,
        normalTexture: Texture? = null, normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null, mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null, emissiveKhr: TextureTransform? = null,
    ): MaterialInstance {
        val resolved = pbr ?: ResolvedPbr.resolve(null, null)
        val k = khr ?: TextureTransform()
        val kn = normalKhr ?: TextureTransform()
        val km = mrKhr ?: TextureTransform()
        val ke = emissiveKhr ?: TextureTransform()
        // The TE glow is part of the key (design §6, E-5; the MAP_EMISSIVE
        // batching analogue — llvovolume.cpp:6127–6137 carries the emissive
        // attribute on every vertex buffer when any face glows, so glowing
        // and non-glowing faces stay in one batch): a glowing face must never
        // share a lit instance with a non-glowing one, or the glow would leak.
        val key = "lit|${app.glow}|${app.color.joinToString(",")}|${texture?.nativeObject}|${app.repeatU}|${app.repeatV}|${app.offsetU}|${app.offsetV}|${app.rotation}|${resolved.roughness}|${resolved.metallic}|${resolved.baseColor.joinToString(",")}|${k.offsetU}|${k.offsetV}|${k.scaleU}|${k.scaleV}|${k.rotation}|${resolved.emissive.joinToString(",")}|${normalTexture?.nativeObject}|${kn.offsetU}|${kn.offsetV}|${kn.scaleU}|${kn.scaleV}|${kn.rotation}|${mrTexture?.nativeObject}|${km.offsetU}|${km.offsetV}|${km.scaleU}|${km.scaleV}|${km.rotation}|${emissiveTexture?.nativeObject}|${ke.offsetU}|${ke.offsetV}|${ke.scaleU}|${ke.scaleV}|${ke.rotation}|${resolved.doubleSided}"
        return litInstances.getOrPut(key) {
            primLit.createInstance().also { mi ->
                applyLitParams(mi, CacheKind.LIT, key, app, texture, resolved, k, kn, km, ke, normalTexture, mrTexture, emissiveTexture)
                // TE glow as the emissive additive (design §6, E-5; the
                // viewer's both-passes shape — the face stays lit and the
                // glow only adds, llvovolume.cpp:6940–6950). Set here, not in
                // applyLitParams: the masked sibling declares no uGlow
                // (glowing masks never reach it — litVariant routes them UNLIT).
                mi.setParameter("uGlow", app.glow)
            }
        }
    }

    /**
     * A shared MASKED lit material instance (design §6, step 6): the same
     * parameters as [faceLit] on the `blending : masked` material, with the
     * discard threshold set from the resolved alpha cutoff ([cutoff], the
     * viewer's `minimum_alpha` for MASK — pinned llfetchedgltfmaterial.cpp
     * bind; Filament discards fragments below the threshold, matching the
     * viewer's strict `<` in pbropaqueF.glsl). The caller passes the resolved
     * cutoff; the value is clamped to [0,1] by the resolve, like the viewer's
     * `setAlphaCutoff`. The threshold is part of the cache key, so faces with
     * different cutoffs never share an instance.
     */
    fun faceLitMasked(
        app: FaceAppearance, texture: Texture?, pbr: ResolvedPbr? = null, khr: TextureTransform? = null,
        normalTexture: Texture? = null, normalKhr: TextureTransform? = null,
        mrTexture: Texture? = null, mrKhr: TextureTransform? = null,
        emissiveTexture: Texture? = null, emissiveKhr: TextureTransform? = null,
        cutoff: Float = 0.5f,
    ): MaterialInstance {
        val resolved = pbr ?: ResolvedPbr.resolve(null, null)
        val k = khr ?: TextureTransform()
        val kn = normalKhr ?: TextureTransform()
        val km = mrKhr ?: TextureTransform()
        val ke = emissiveKhr ?: TextureTransform()
        val key = "litMasked|$cutoff|${app.color.joinToString(",")}|${texture?.nativeObject}|${app.repeatU}|${app.repeatV}|${app.offsetU}|${app.offsetV}|${app.rotation}|${resolved.roughness}|${resolved.metallic}|${resolved.baseColor.joinToString(",")}|${k.offsetU}|${k.offsetV}|${k.scaleU}|${k.scaleV}|${k.rotation}|${resolved.emissive.joinToString(",")}|${normalTexture?.nativeObject}|${kn.offsetU}|${kn.offsetV}|${kn.scaleU}|${kn.scaleV}|${kn.rotation}|${mrTexture?.nativeObject}|${km.offsetU}|${km.offsetV}|${km.scaleU}|${km.scaleV}|${km.rotation}|${emissiveTexture?.nativeObject}|${ke.offsetU}|${ke.offsetV}|${ke.scaleU}|${ke.scaleV}|${ke.rotation}|${resolved.doubleSided}"
        return litMaskedInstances.getOrPut(key) {
            primLitMask.createInstance().also { mi ->
                applyLitParams(mi, CacheKind.LIT_MASKED, key, app, texture, resolved, k, kn, km, ke, normalTexture, mrTexture, emissiveTexture)
                mi.setMaskThreshold(cutoff)
            }
        }
    }

    /**
     * The shared lit-instance parameters (design §6, steps 2–6): the resolved
     * factors/textures/transforms, applied identically by [faceLit] and
     * [faceLitMasked]. Double-sided is per instance here (design §6, step 6;
     * pinned official viewer cf58687 — the viewer's pools disable GL_CULL_FACE
     * per batch when the material's `mDoubleSided` field is set, and Filament's
     * `setDoubleSided` is the same per-instance cull switch; Filament flips
     * back-face normals internally when it is on). The caller must fold
     * `resolved.doubleSided` into the cache key — a single-sided and a
     * double-sided face with otherwise identical parameters must not share an
     * instance.
     */
    private fun applyLitParams(
        mi: MaterialInstance, cacheKind: CacheKind, cacheKey: String,
        app: FaceAppearance, texture: Texture?, resolved: ResolvedPbr,
        khr: TextureTransform, kn: TextureTransform, km: TextureTransform, ke: TextureTransform,
        normalTexture: Texture?, mrTexture: Texture?, emissiveTexture: Texture?,
    ) {
        mi.setParameter("uColor", app.color[0] * resolved.baseColor[0], app.color[1] * resolved.baseColor[1], app.color[2] * resolved.baseColor[2], app.color[3])
        mi.setParameter("uRoughness", resolved.roughness)
        mi.setParameter("uMetallic", resolved.metallic)
        mi.setParameter("uEmissive", resolved.emissive[0], resolved.emissive[1], resolved.emissive[2])
        mi.setParameter("uUseTexture", if (texture != null) 1f else 0f)
        mi.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
        mi.setParameter("uRotation", app.rotation)
        mi.setParameter("uKhrXform", khr.offsetU, khr.offsetV, khr.scaleU, khr.scaleV)
        mi.setParameter("uKhrRotation", khr.rotation)
        mi.setParameter("uTexture", texture ?: white, sampler)
        trackTextureBinding(texture, mi, cacheKind, cacheKey, "uTexture", "uUseTexture")
        mi.setParameter("uUseNormalMap", if (normalTexture != null) 1f else 0f)
        mi.setParameter("uKhrNormalXform", kn.offsetU, kn.offsetV, kn.scaleU, kn.scaleV)
        mi.setParameter("uKhrNormalRotation", kn.rotation)
        mi.setParameter("uNormalMap", normalTexture ?: white, sampler)
        trackTextureBinding(normalTexture, mi, cacheKind, cacheKey, "uNormalMap", "uUseNormalMap")
        mi.setParameter("uUseMetallicRoughnessMap", if (mrTexture != null) 1f else 0f)
        mi.setParameter("uKhrMrXform", km.offsetU, km.offsetV, km.scaleU, km.scaleV)
        mi.setParameter("uKhrMrRotation", km.rotation)
        mi.setParameter("uMetallicRoughnessMap", mrTexture ?: white, sampler)
        trackTextureBinding(mrTexture, mi, cacheKind, cacheKey, "uMetallicRoughnessMap", "uUseMetallicRoughnessMap")
        mi.setParameter("uUseEmissiveMap", if (emissiveTexture != null) 1f else 0f)
        mi.setParameter("uKhrEmissiveXform", ke.offsetU, ke.offsetV, ke.scaleU, ke.scaleV)
        mi.setParameter("uKhrEmissiveRotation", ke.rotation)
        mi.setParameter("uEmissiveMap", emissiveTexture ?: white, sampler)
        trackTextureBinding(emissiveTexture, mi, cacheKind, cacheKey, "uEmissiveMap", "uUseEmissiveMap")
        mi.setParameter("uUseProjector", 0f)
        mi.setParameter("uProjMap", white, sampler)
        mi.setDoubleSided(resolved.doubleSided)
    }

    fun applyLight(mi: MaterialInstance, l: Lighting) {
        mi.setParameter("uLightDir", l.lightDir[0], l.lightDir[1], l.lightDir[2])
        mi.setParameter("uLightColor", l.lightColor[0], l.lightColor[1], l.lightColor[2])
        mi.setParameter("uAmbientColor", l.ambient[0], l.ambient[1], l.ambient[2])
    }

    /** Re-apply the lighting to every cached face instance (when the environment changes). */
    fun relight(l: Lighting) {
        for (mi in instances.values) applyLight(mi, l)
        for (mi in retiredUnlitInstances) applyLight(mi, l)
    }

    /**
     * The water-fog uniforms (design §6, underwater bullet; session 247,
     * E-4): pushes the per-sync fog parameters + the live eye position into
     * every cached blend (unlit transparent) and masked-lit instance — the
     * two materials that carry the fog term (`prim_blend.mat`,
     * `prim_lit_mask.mat`). Instances created after this call start with the
     * material defaults until the next frame's call; `WorldRenderer.syncLights`
     * calls this every frame, so the lag is at most one frame (the same
     * contract as [reproject]). The `instances` map mixes opaque (`prim`) and
     * blend (`primBlend`) instances; the cache key starts with the blend flag
     * (`"true|..."`), so only blend instances take the fog uniforms — setting
     * a parameter a material does not declare would spam Filament's log every
     * frame. The opaque lit instances take none: the viewer fogs no opaque
     * object directly (`materialF` non-BLEND never calls
     * `applySkyAndWaterFog`).
     */
    fun refog(l: Lighting, eye: FloatArray) {
        for ((key, mi) in instances) {
            if (key.startsWith("true|")) applyFogParams(mi, l, eye)
        }
        for (mi in retiredUnlitBlendInstances) applyFogParams(mi, l, eye)
        for (mi in litMaskedInstances.values) applyFogParams(mi, l, eye)
        for (mi in retiredLitMaskedInstances) applyFogParams(mi, l, eye)
    }

    private fun applyFogParams(mi: MaterialInstance, l: Lighting, eye: FloatArray) {
        applyPrimWaterFog(
            mi,
            floatArrayOf(l.fogColor[0], l.fogColor[1], l.fogColor[2]),
            l.fogDensity, l.fogKS, l.waterHeight, eye,
        )
    }

    /**
     * The water-fog uniforms for one water prim's walls (studio-plan
     * water prims, Phase 5 track): unlike [applyFogParams], which takes the
     * region's [Lighting] fog, a prim's walls are fogged by the prim's OWN
     * water — its face-0 colour, its clarity-derived density, its water
     * level — because the eye→fragment ray passes through that prim's water.
     * `fogKS` is `1 / max(lightDir.z, 0.3)` (`llsettingsvo.cpp:1123`), the
     * same formula [Lighting.fogKS] uses; the caller passes the live light
     * direction's value.
     */
    fun applyPrimWaterFog(mi: MaterialInstance, fogColor: FloatArray, fogDensity: Float, fogKS: Float, waterHeight: Float, eye: FloatArray) {
        mi.setParameter("uWaterFogColor", fogColor[0], fogColor[1], fogColor[2])
        mi.setParameter("uWaterFogDensity", fogDensity)
        mi.setParameter("uWaterFogKS", fogKS)
        mi.setParameter("uWaterHeight", waterHeight)
        mi.setParameter("uEyePos", eye[0], eye[1], eye[2])
    }

    /**
     * The displacer-cut uniforms for one water.mat instance (Killer Frost
     * water prims, spec §3 `d`/`x`/`k`; Phase 5 track, step (c)+(d)): the
     * caller passes the cuts already selected for this water's level
     * ([WaterPrimRender.cutsForLevel]) — the Z-range straddle test is
     * CPU-side, so the shader tests XY only. The list is packed into the
     * [WaterPrimRender.MAX_DISPLACERS] slots in order; missing slots are
     * zeroed, and `uDisplacerCount` gates every slot in the shader, so a
     * stale slot is never read. Set unconditionally per sync, like the
     * other water uniforms — the same contract as [applyPrimWaterFog].
     */
    fun applyDisplacers(mi: MaterialInstance, cuts: List<WaterPrimRender.DisplacerCutGeometry>) {
        val n = minOf(cuts.size, WaterPrimRender.MAX_DISPLACERS)
        mi.setParameter("uDisplacerCount", n.toFloat())
        val rects = arrayOf("uDisplacerRect0", "uDisplacerRect1", "uDisplacerRect2", "uDisplacerRect3")
        val wakes = arrayOf("uDisplacerWake0", "uDisplacerWake1", "uDisplacerWake2", "uDisplacerWake3")
        for (i in 0 until WaterPrimRender.MAX_DISPLACERS) {
            val c = cuts.getOrNull(i)
            if (c != null && i < n) {
                mi.setParameter(rects[i], c.rect[0], c.rect[1], c.rect[2], c.rect[3])
                mi.setParameter(wakes[i], c.wakeStrength)
            } else {
                mi.setParameter(rects[i], 0f, 0f, 0f, 0f)
                mi.setParameter(wakes[i], 0f)
            }
        }
    }

    /**
     * The bound spot-light projector (design §6, E-3 material pass; session
     * 246): pushes one projector's frustum + texture into every cached lit
     * and lit-masked instance, for the `postLighting` term in prim_lit.mat /
     * prim_lit_mask.mat. [projector] null (or [texture] null) unbinds —
     * `uUseProjector` 0, and the term adds nothing. Instances created after
     * this call start unbound (the material default) until the next frame's
     * call; `WorldRenderer.syncLights` calls this every frame, so the lag is
     * at most one frame. Only the bound projector's light is suppressed in
     * syncLights; every other textured spot keeps its Filament entity.
     * `uProjShadow` is always 1.0 in this chunk: the bound projector is
     * excluded from the spot shadow slots, so no shadow map exists for it yet.
     */
    fun reproject(projector: SpotProjector?, texture: Texture?) {
        val active = projector != null && texture != null
        val use = if (active) 1f else 0f
        currentProjectorTexture = if (active) texture else null
        forEachLitAndMaskedInstance { mi ->
            mi.setParameter("uUseProjector", use)
            if (projector == null || texture == null) {
                mi.setParameter("uProjMap", white, sampler)
                return@forEachLitAndMaskedInstance
            }
            mi.setParameter("uProjOrigin", projector.origin.x, projector.origin.y, projector.origin.z)
            mi.setParameter("uProjAxis", projector.axis.x, projector.axis.y, projector.axis.z)
            mi.setParameter("uProjRight", projector.right.x, projector.right.y, projector.right.z)
            mi.setParameter("uProjUp", projector.up.x, projector.up.y, projector.up.z)
            mi.setParameter("uProjTanHalfFov", projector.tanHalfFov)
            mi.setParameter("uProjAspect", projector.aspect)
            mi.setParameter("uProjNear", projector.near)
            mi.setParameter("uProjRange", projector.range)
            mi.setParameter("uProjFocus", projector.focus)
            mi.setParameter("uProjAmbiance", projector.ambiance)
            mi.setParameter("uProjLod", projector.projLod)
            mi.setParameter("uProjColor", projector.colorR, projector.colorG, projector.colorB)
            mi.setParameter("uProjFalloff", projector.falloff)
            mi.setParameter("uProjSize", projector.size)
            mi.setParameter("uProjCenter", projector.center.x, projector.center.y, projector.center.z)
            mi.setParameter("uProjShadow", 1f)
            mi.setParameter("uProjMap", texture, sampler)
        }
    }

    /**
     * The analytic amblit term (design §6, E-6 remainder; session 262): pushes the
     * per-frame amblit uniforms into every cached lit and lit-masked instance, for
     * the `postLightingColor` additive in prim_lit.mat / prim_lit_mask.mat.
     * [grey] is the frame's non-classic amblit grey (`Amblit.amblitGreyPerFrame`),
     * [lightDir] the sample's light direction (unit, Z up) for the per-fragment
     * normal factor, [weight] the mix weight (1 − s, 0 at the default probe
     * scale — the additive vanishes and the material is pure probe). The
     * IndirectLight intensity carries the other half of the mix (the `s²`
     * probe weight), so the two are resolved from one [Amblit.resolveBind]
     * and can never disagree. Instances created after this call start with
     * the material defaults (grey 0, weight 0 — the additive vanishes) until
     * the next sync; `WorldRenderer.syncEnvironment` calls this on the ~1/s
     * environment cadence, so the lag is at most one sync (the same contract
     * as [reproject]). The bind is unconditional on the dynamic-sky IBL flag:
     * amblit is the analytic ambient the viewer always applies (softenLightF),
     * independent of whether a probe exists — with the IBL off and s < 1 the
     * faces keep the amblit half and lose only the probe half.
     */
    fun reamblit(grey: Float, lightDir: FloatArray, weight: Float) {
        forEachLitAndMaskedInstance { mi ->
            mi.setParameter("uAmblitGrey", grey)
            mi.setParameter("uAmblitLightDir", lightDir[0], lightDir[1], lightDir[2])
            mi.setParameter("uAmblitWeight", weight)
        }
    }

    /**
     * A shared GPU-skinned lit material instance backed by the mobile-compiled `prim_lit_skinned`
     * shader. Returns null if `prim_lit_skinned` failed to compile so callers seamlessly fall back
     * to CPU skinning.
     */
    fun faceLitSkinned(
        app: FaceAppearance,
        texture: Texture?,
        pbr: ResolvedPbr? = null,
        normalTexture: Texture? = null,
        mrTexture: Texture? = null,
        emissiveTexture: Texture? = null,
    ): MaterialInstance? {
        val mat = primLitSkinned ?: return null
        val resolved = pbr ?: ResolvedPbr.resolve(null, null)
        val key = "skinned|${app.glow}|${app.color.joinToString(",")}|${texture?.nativeObject}|${app.repeatU}|${app.repeatV}|${app.offsetU}|${app.offsetV}|${app.rotation}|${resolved.roughness}|${resolved.metallic}|${resolved.baseColor.joinToString(",")}|${resolved.emissive.joinToString(",")}|${normalTexture?.nativeObject}|${mrTexture?.nativeObject}|${emissiveTexture?.nativeObject}|${resolved.doubleSided}"
        return litSkinnedInstances.getOrPut(key) {
            mat.createInstance().also { mi ->
                mi.setParameter("baseColorMap", texture ?: white, sampler)
                mi.setParameter("useBaseColorMap", if (texture != null) 1f else 0f)
                trackTextureBinding(texture, mi, CacheKind.LIT_SKINNED, key, "baseColorMap", "useBaseColorMap")
                mi.setParameter(
                    "baseColorFactor",
                    app.color[0] * resolved.baseColor[0],
                    app.color[1] * resolved.baseColor[1],
                    app.color[2] * resolved.baseColor[2],
                    app.color[3],
                )
                mi.setParameter("metallicFactor", resolved.metallic)
                mi.setParameter("roughnessFactor", resolved.roughness)
                mi.setParameter("emissiveFactor", resolved.emissive[0], resolved.emissive[1], resolved.emissive[2])
                mi.setParameter("glowStrength", app.glow)
                mi.setParameter("uvTransform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
                mi.setParameter("uvRotation", app.rotation)
                mi.setParameter("useNormalMap", if (normalTexture != null) 1f else 0f)
                mi.setParameter("normalMap", normalTexture ?: white, sampler)
                trackTextureBinding(normalTexture, mi, CacheKind.LIT_SKINNED, key, "normalMap", "useNormalMap")
                mi.setParameter("useMrMap", if (mrTexture != null) 1f else 0f)
                mi.setParameter("mrMap", mrTexture ?: white, sampler)
                trackTextureBinding(mrTexture, mi, CacheKind.LIT_SKINNED, key, "mrMap", "useMrMap")
                mi.setParameter("useEmissiveMap", if (emissiveTexture != null) 1f else 0f)
                mi.setParameter("emissiveMap", emissiveTexture ?: white, sampler)
                trackTextureBinding(emissiveTexture, mi, CacheKind.LIT_SKINNED, key, "emissiveMap", "useEmissiveMap")
                mi.setDoubleSided(resolved.doubleSided)
            }
        }
    }

    /** Create an animated sky-beam instance backed by the mobile-compiled `beacon.filamat` shader. */
    fun createBeaconInstance(r: Float = 0.15f, g: Float = 0.92f, b: Float = 1.0f, a: Float = 0.75f): MaterialInstance? {
        val mat = beacon ?: return null
        return mat.createInstance().apply {
            setParameter("beamColor", r, g, b, a)
            setParameter("timeSeconds", 0f)
        }
    }

    fun destroy() {
        textureBindings.clear()
        currentProjectorTexture = null
        val allInstances = Collections.newSetFromMap(IdentityHashMap<MaterialInstance, Boolean>())
        allInstances.addAll(instances.values)
        allInstances.addAll(litInstances.values)
        allInstances.addAll(litMaskedInstances.values)
        allInstances.addAll(litSkinnedInstances.values)
        allInstances.addAll(retiredInstances)
        for (mi in allInstances) engine.destroyMaterialInstance(mi)
        instances.clear()
        litInstances.clear()
        litMaskedInstances.clear()
        litSkinnedInstances.clear()
        retiredInstances.clear()
        retiredLitInstances.clear()
        retiredLitMaskedInstances.clear()
        retiredUnlitInstances.clear()
        retiredUnlitBlendInstances.clear()
        engine.destroyTexture(white)
        engine.destroyTexture(whiteCubemap)
        for (m in listOf(prim, primBlend, primLit, primLitMask, particle, particleAdd, flat, terrain, sky, water, underwater, clouds, stars)) engine.destroyMaterial(m)
        beacon?.let { engine.destroyMaterial(it) }
        primLitSkinned?.let { engine.destroyMaterial(it) }
    }
}

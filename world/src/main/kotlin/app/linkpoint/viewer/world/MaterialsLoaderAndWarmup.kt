package app.linkpoint.viewer.world

import android.os.Handler
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT_LOW
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT_MASK
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT_MASK_LOW
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_TERRAIN
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_TERRAIN_LOW
import app.linkpoint.viewer.world.Materials.Companion.usesLowTierLitMaterials
import com.google.android.filament.Material
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun Materials.load(name: String): Material {
    val preloaded = preloadedCorePayloads?.get(name)
    val preloadedBytes = preloaded?.bytes
    val preloadedCompatible = preloaded != null && (
        preloaded.source == MobileMaterialCompiler.SOURCE_ASSET ||
            preloaded.targetApiName.equals(targetApi.name, ignoreCase = true)
        )
    if (preloadedCompatible && preloadedBytes != null && preloadedBytes.isNotEmpty()) {
        val startNs = System.nanoTime()
        return MobileMaterialCompiler.buildMaterialFromBytes(engine, preloadedBytes).also {
            val buildMs = (System.nanoTime() - startNs) / 1_000_000L
            MobileMaterialCompiler.recordAssetLoad(name, preloadedBytes.size, preloaded.elapsedMs + buildMs)
        }
    }
    val startNs = System.nanoTime()
    val bytes = context.assets.open("materials/$name.filamat").use { it.readBytes() }
    return MobileMaterialCompiler.buildMaterialFromBytes(engine, bytes).also {
        MobileMaterialCompiler.recordAssetLoad(name, bytes.size, (System.nanoTime() - startNs) / 1_000_000L)
    }
}

internal fun Materials.loadCoreIfEnabled(name: String): Material? = if (initialTierPolicy.isMaterialEnabled(name)) {
    load(name)
} else {
    null
}

internal fun Materials.loadOptionalIfEnabled(name: String, deferOptionalMaterials: Boolean): Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled(name)) {
    null
} else {
    MobileMaterialCompiler.loadOrCompile(engine, context, name, targetApi = targetApi)
}

internal fun Materials.loadWeatherPrecipIfEnabled(deferOptionalMaterials: Boolean): Material? = if (deferOptionalMaterials || !initialTierPolicy.isMaterialEnabled("weather_precip")) {
    null
} else {
    MobileMaterialCompiler.loadOrCompile(engine, context, "weather_precip", targetApi = targetApi)
}

internal fun Materials.createWhiteTexture(): Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D)
    .format(Texture.InternalFormat.RGBA8).build(engine).also {
        val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
        it.uploadImage(engine, 0, px, Texture.Format.RGBA, Texture.Type.UBYTE)
    }

internal fun Materials.createWhiteCubemapTexture(): Texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_CUBEMAP)
    .format(Texture.InternalFormat.RGBA8).build(engine).also { tex ->
        for (face in 0 until 6) {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1)).also { b -> b.flip() }
            tex.uploadImage(engine, 0, 0, 0, face, 1, 1, 1, px, Texture.Format.RGBA, Texture.Type.UBYTE)
        }
    }

internal fun createDefaultLinearSampler(): TextureSampler = TextureSampler(
    TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
    TextureSampler.MagFilter.LINEAR,
    TextureSampler.WrapMode.REPEAT,
)

internal fun createShadowMapSampler(): TextureSampler = TextureSampler(
    TextureSampler.MinFilter.NEAREST,
    TextureSampler.MagFilter.NEAREST,
    TextureSampler.WrapMode.CLAMP_TO_EDGE,
)

internal fun createCubemapClampSampler(): TextureSampler = TextureSampler(
    TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
    TextureSampler.MagFilter.LINEAR,
    TextureSampler.WrapMode.CLAMP_TO_EDGE,
)

internal val CORE_MATERIAL_NAMES_LIST: List<String> = listOf(
    "prim",
    "prim_mask",
    "prim_blend",
    "prim_blend_2pass",
    "prim_lit",
    "prim_lit_mask",
    "prim_lit_blend",
    "prim_lit_blend_2pass",
    "particle",
    "particle_add",
    "particle_multiply",
    "particle_screen",
    "flat",
    "terrain",
    "sky",
    "water",
    "underwater",
    "clouds",
    "stars",
)

internal val OPTIONAL_MATERIAL_NAMES_LIST: List<String> = listOf(
    "beacon",
    "aurora_sky",
    "god_rays",
    "weather_precip",
    "probe_ggx_prefilter",
    "avatar_silhouette",
    RenderTierPolicy.MATERIAL_PRIM_MIRROR,
    RenderTierPolicy.MATERIAL_WATER_LIT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
)

internal val TIER_DISABLEABLE_MATERIAL_NAMES_LIST: List<String> = listOf(
    RenderTierPolicy.MATERIAL_AURORA_SKY,
    RenderTierPolicy.MATERIAL_GOD_RAYS,
    RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
    RenderTierPolicy.MATERIAL_PRIM_MIRROR,
    RenderTierPolicy.MATERIAL_WATER_LIT,
    RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
)

internal fun resolvePrimLitMaterialNameImpl(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
    MATERIAL_PRIM_LIT_LOW
} else {
    MATERIAL_PRIM_LIT
}

internal fun resolvePrimLitMaskMaterialNameImpl(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
    MATERIAL_PRIM_LIT_MASK_LOW
} else {
    MATERIAL_PRIM_LIT_MASK
}

internal fun resolveTerrainMaterialNameImpl(deviceTier: DeviceTier): String = if (usesLowTierLitMaterials(deviceTier)) {
    MATERIAL_TERRAIN_LOW
} else {
    MATERIAL_TERRAIN
}

internal fun resolveCoreMaterialAssetNameImpl(canonicalName: String, deviceTier: DeviceTier): String = when (canonicalName) {
    MATERIAL_PRIM_LIT -> resolvePrimLitMaterialNameImpl(deviceTier)
    MATERIAL_PRIM_LIT_MASK -> resolvePrimLitMaskMaterialNameImpl(deviceTier)
    MATERIAL_TERRAIN -> resolveTerrainMaterialNameImpl(deviceTier)
    else -> canonicalName
}

internal fun selectUnlitMaterialNameImpl(
    blend: Boolean,
    masked: Boolean,
    doubleSided: Boolean,
    allowTwoPassBlend: Boolean,
    hud: Boolean,
): String = when {
    masked -> "prim_mask"
    blend && !hud && doubleSided && allowTwoPassBlend -> WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS
    blend -> WorldRenderOptimization.SHADER_PATH_PRIM_BLEND
    else -> "prim"
}

internal fun selectLitBlendMaterialNameImpl(
    doubleSided: Boolean,
    allowTwoPassBlend: Boolean,
): String = if (doubleSided && allowTwoPassBlend) {
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS
} else {
    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND
}

internal fun Materials.coreWarmupMaterialForName(name: String): Material? = when (name) {
    MATERIAL_PRIM_LIT,
    MATERIAL_PRIM_LIT_LOW,
    -> primLit

    MATERIAL_PRIM_LIT_MASK,
    MATERIAL_PRIM_LIT_MASK_LOW,
    -> primLitMask

    "prim_lit_blend" -> primLitBlend

    RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass

    "prim" -> prim

    "prim_mask" -> primMask

    "prim_blend" -> primBlend

    RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass

    MATERIAL_TERRAIN,
    MATERIAL_TERRAIN_LOW,
    -> worldCoreMaterials?.terrain

    "sky" -> worldCoreMaterials?.sky

    "water" -> worldCoreMaterials?.water

    RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit

    "underwater" -> worldCoreMaterials?.underwater

    "clouds" -> worldCoreMaterials?.clouds

    RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays

    RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS -> primLitExtBlend2Pass

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS -> primLitExtProbeBlend2Pass

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ]

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK]

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND]

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS]

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2 -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2]

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK]

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND]

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS]

    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract

    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN -> primLitRefractThin

    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2 -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2]

    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2 -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2]

    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss

    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask

    else -> null
}

internal fun Materials.warmOptionalVariantImpl(
    name: String,
    handler: Handler?,
    ssrEnabled: Boolean,
    vsmEnabled: Boolean,
    allowShadows: Boolean,
    allowSkinning: Boolean,
    onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
    compileMaterial: ((Material, Material.CompilerPriorityQueue, Int, Handler?, Runnable) -> Unit)? = null,
): Boolean {
    if (destroyed) return false
    activeWarmupSettings = Materials.WarmupSettings(
        handler = handler,
        ssrEnabled = ssrEnabled,
        vsmEnabled = vsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
        onVariantWarmed = onVariantWarmed,
    )
    val material = when (name) {
        "beacon" -> beacon
        RenderTierPolicy.MATERIAL_AURORA_SKY -> auroraSky
        RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays
        "weather_precip" -> weatherPrecip
        RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER -> probeGgxPrefilter
        "avatar_silhouette" -> avatarSilhouette
        RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror
        RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit
        RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> primLitBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS -> primLitExtBlend2Pass
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS -> primLitExtProbeBlend2Pass
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ]
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK]
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND]
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS]
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2 -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2]
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK]
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND]
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS]
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN -> primLitRefractThin
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2 -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2]
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2 -> lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2]
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask
        else -> null
    } ?: return false
    return scheduleMaterialWarmup(
        name = name,
        material = material,
        ssrEnabled = ssrEnabled,
        vsmEnabled = vsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
        priorityQueue = MaterialVariantWarmupCoordinator.priorityQueueFor(name),
        handler = handler,
        onVariantWarmed = onVariantWarmed,
        compileMaterial = compileMaterial,
    )
}

internal fun Materials.scheduleMaterialWarmup(
    name: String,
    material: Material,
    ssrEnabled: Boolean,
    vsmEnabled: Boolean = false,
    allowShadows: Boolean = true,
    allowSkinning: Boolean = true,
    priorityQueue: Material.CompilerPriorityQueue = Material.CompilerPriorityQueue.HIGH,
    handler: Handler?,
    onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
    compileMaterial: ((Material, Material.CompilerPriorityQueue, Int, Handler?, Runnable) -> Unit)? = null,
): Boolean {
    if (destroyed) return false
    val variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(
        name = name,
        ssrEnabled = ssrEnabled,
        vsmEnabled = vsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
    )
    return warmupCoordinator.schedule(
        name = name,
        variantMask = variantMask,
        phase = MaterialVariantWarmupCoordinator.WarmupPhase.forPriorityQueue(priorityQueue),
        cancelAction = { runnable -> handler?.removeCallbacks(runnable) },
        enqueueCompile = { mask, callback ->
            if (compileMaterial != null) {
                compileMaterial(material, priorityQueue, mask, handler, callback)
            } else {
                material.compile(priorityQueue, mask, handler, callback)
            }
        },
        onCompleted = onVariantWarmed,
        onError = { matName, err ->
            android.util.Log.w("LinkpointMaterials", "Skipping shader variant warmup for $matName: material unavailable", err)
        },
    )
}

internal fun Materials.enqueueSecondaryMaterialWarmup(
    name: String,
    material: Material,
    ssrEnabled: Boolean,
    vsmEnabled: Boolean = false,
    allowShadows: Boolean = true,
    allowSkinning: Boolean = true,
    handler: Handler?,
    onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
): Boolean {
    if (destroyed) return false
    val variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(
        name = name,
        ssrEnabled = ssrEnabled,
        vsmEnabled = vsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
    )
    return warmupCoordinator.enqueuePhase2(
        name = name,
        variantMask = variantMask,
        cancelAction = { runnable -> handler?.removeCallbacks(runnable) },
        enqueueCompile = { mask, callback ->
            material.compile(Material.CompilerPriorityQueue.LOW, mask, handler, callback)
        },
        onCompleted = onVariantWarmed,
        onError = { matName, err ->
            android.util.Log.w("LinkpointMaterials", "Skipping secondary shader variant warmup for $matName: material unavailable", err)
        },
    )
}

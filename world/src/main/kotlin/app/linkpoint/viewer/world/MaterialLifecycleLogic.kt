package app.linkpoint.viewer.world

import android.os.Handler
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Controls which core `.filamat` shader bundles [Materials] loads eagerly during construction
 * and swaps across [DeviceTier] boundaries.
 */
enum class MaterialLoadProfile(
    /** Whether world, environment, and particle shaders (`particle*`, `terrain*`, `sky`, `water`, `underwater`, `clouds`, `stars`) are loaded. */
    val loadsWorldMaterials: Boolean,
) {
    /** Full live-world shader set used by `WorldRenderer`. */
    WORLD(loadsWorldMaterials = true),

    /** Minimal prim and flat shader set used by secondary studio and spatial-inspector renderers. */
    STUDIO(loadsWorldMaterials = false),
}

/** Core shader names that are only needed for full live-world rendering and omitted under [MaterialLoadProfile.STUDIO]. */
internal val WORLD_ONLY_CORE_MATERIAL_NAMES: Set<String> = setOf(
    "particle",
    "particle_add",
    "particle_multiply",
    "particle_screen",
    Materials.MATERIAL_TERRAIN,
    "sky",
    "water",
    "underwater",
    "clouds",
    "stars",
)

/** Holds the 4 particle [Material] bundles when loaded lazily under [MaterialLoadProfile.STUDIO]. */
internal class ParticleCoreMaterials<T>(
    val particle: T,
    val particleAdd: T,
    val particleMultiply: T,
    val particleScreen: T,
) {
    fun all(): List<T> = listOf(
        particle,
        particleAdd,
        particleMultiply,
        particleScreen,
    )
}

internal val PARTICLE_CORE_MATERIAL_NAMES: List<String> = listOf(
    "particle",
    "particle_add",
    "particle_multiply",
    "particle_screen",
)

internal fun <T> loadParticleCoreMaterialsGuarded(
    loadMaterial: (String) -> T,
    destroyMaterial: (T) -> Unit,
): ParticleCoreMaterials<T>? {
    val loaded = ArrayList<T>(4)
    return try {
        val particle = loadMaterial("particle").also { loaded.add(it) }
        val particleAdd = loadMaterial("particle_add").also { loaded.add(it) }
        val particleMultiply = loadMaterial("particle_multiply").also { loaded.add(it) }
        val particleScreen = loadMaterial("particle_screen").also { loaded.add(it) }
        ParticleCoreMaterials(
            particle = particle,
            particleAdd = particleAdd,
            particleMultiply = particleMultiply,
            particleScreen = particleScreen,
        )
    } catch (_: Throwable) {
        for (i in loaded.lastIndex downTo 0) {
            val _ = runCatching { destroyMaterial(loaded[i]) }
        }
        null
    }
}

/** Holds the 10 world, environment, and particle [Material] bundles when [MaterialLoadProfile.WORLD] is active. */
internal class WorldCoreMaterials(
    val particle: Material,
    val particleAdd: Material,
    val particleMultiply: Material,
    val particleScreen: Material,
    var terrain: Material,
    val sky: Material,
    val water: Material,
    val underwater: Material,
    val clouds: Material,
    val stars: Material,
) {
    fun all(): List<Material> = listOf(
        particle,
        particleAdd,
        particleMultiply,
        particleScreen,
        terrain,
        sky,
        water,
        underwater,
        clouds,
        stars,
    )
}

internal fun Materials.loadWorldCoreMaterials(): WorldCoreMaterials = WorldCoreMaterials(
    particle = load("particle"),
    particleAdd = load("particle_add"),
    particleMultiply = load("particle_multiply"),
    particleScreen = load("particle_screen"),
    terrain = load(Materials.resolveTerrainMaterialName(activeDeviceTier)),
    sky = load("sky"),
    water = load("water"),
    underwater = load("underwater"),
    clouds = load("clouds"),
    stars = load("stars"),
)

internal fun <T> requireWorldCoreMaterials(
    worldMaterials: T?,
    loadProfile: MaterialLoadProfile,
    materialName: String,
): T = checkNotNull(worldMaterials) {
    "World material '$materialName' is not loaded under loadProfile=$loadProfile"
}

internal fun Materials.requireWorldCoreMaterials(materialName: String): WorldCoreMaterials = requireWorldCoreMaterials(worldCoreMaterials, loadProfile, materialName)

internal fun selectCoreStartupMaterialNamesForProfile(
    deviceTier: DeviceTier,
    loadProfile: MaterialLoadProfile,
): List<String> {
    val policy = RenderTierPolicy.forTier(deviceTier)
    return Materials.CORE_MATERIAL_NAMES
        .filter { name ->
            (loadProfile.loadsWorldMaterials || name !in WORLD_ONLY_CORE_MATERIAL_NAMES) &&
                policy.isMaterialEnabled(name)
        }
        .map { Materials.resolveCoreMaterialAssetName(it, deviceTier) }
}

internal fun <M> collectLoadedCoreMaterialsForDestroy(
    prim: M,
    primMask: M,
    primBlend: M,
    primLit: M,
    primLitMask: M,
    flat: M,
    worldMaterials: List<M>?,
): List<M> = buildList {
    val _ = add(prim)
    val _ = add(primMask)
    val _ = add(primBlend)
    val _ = add(primLit)
    val _ = add(primLitMask)
    val _ = add(flat)
    if (worldMaterials != null) {
        val _ = addAll(worldMaterials)
    }
}

/**
 * Pure-Kotlin reclamation policy for retired [MaterialInstance]s, matching against active
 * renderable bindings by native handle (`Long`) rather than Java wrapper reference identity.
 */
internal object MaterialRetirementLogic {
    /**
     * Destroy every retired item whose native handle is not in [activeNativeObjects].
     *
     * [onDestroy] returns true when the native destroy succeeded. A failed destroy
     * (Filament precondition: instance still bound to a renderable the active-set
     * scan missed — issue #71) keeps the item retired for the next pass instead of
     * crashing the frame: leaking one instance until it detaches beats dying.
     * [onRemoveRetired] runs only for items actually leaving retirement, so
     * texture-binding tracking stays intact for failed destroys.
     */
    fun <T> reclaimUnused(
        retired: MutableCollection<T>,
        activeNativeObjects: Set<Long>,
        nativeObjectOf: (T) -> Long,
        onRemoveRetired: (T) -> Unit = {},
        onDestroy: (T) -> Boolean,
    ): Int {
        if (retired.isEmpty()) return 0
        var reclaimed = 0
        val it = retired.iterator()
        while (it.hasNext()) {
            val item = it.next()
            val handle = nativeObjectOf(item)
            when {
                handle == 0L -> {
                    // Already destroyed natively: purge from tracking without double-destroying.
                    it.remove()
                    onRemoveRetired(item)
                }

                handle !in activeNativeObjects -> {
                    if (onDestroy(item)) {
                        it.remove()
                        onRemoveRetired(item)
                        reclaimed++
                    }
                    // Destroy refused (still in use somewhere the scan missed):
                    // keep retired and retry on a later pass.
                }
                // Still bound to at least one live renderable primitive: keep retired until detached.
            }
        }
        return reclaimed
    }

    /**
     * Destroy every retired [M] whose native handle is non-zero, whose `defaultInstance` handle is
     * absent from [activeNativeObjects], and which is referenced by zero live or retired [MI]
     * instances.
     */
    fun <M, MI> reclaimUnusedMaterials(
        retiredMaterials: MutableCollection<M>,
        activeNativeObjects: Set<Long>,
        liveAndRetiredInstances: Iterable<MI>,
        materialNativeObjectOf: (M) -> Long,
        defaultInstanceNativeObjectOf: (M) -> Long,
        instanceNativeObjectOf: (MI) -> Long,
        materialOfInstance: (MI) -> M?,
        onRemoveRetired: (M) -> Unit = {},
        onDestroy: (M) -> Boolean,
    ): Int {
        if (retiredMaterials.isEmpty()) return 0
        val referencedMaterials: MutableSet<M> = Collections.newSetFromMap(IdentityHashMap())
        for (mi in liveAndRetiredInstances) {
            if (instanceNativeObjectOf(mi) == 0L) continue
            materialOfInstance(mi)?.let { referencedMaterials.add(it) }
        }
        var reclaimed = 0
        val it = retiredMaterials.iterator()
        while (it.hasNext()) {
            val mat = it.next()
            val handle = materialNativeObjectOf(mat)
            if (handle == 0L) {
                it.remove()
                onRemoveRetired(mat)
                continue
            }
            if (mat in referencedMaterials) continue
            val defaultInstanceHandle = defaultInstanceNativeObjectOf(mat)
            if (defaultInstanceHandle != 0L && defaultInstanceHandle in activeNativeObjects) {
                continue
            }
            if (onDestroy(mat)) {
                it.remove()
                onRemoveRetired(mat)
                reclaimed++
            }
        }
        return reclaimed
    }
}

/**
 * Pure-Kotlin coordinator for swapping core lit [Material] bundles (`primLit`, `primLitMask`,
 * `terrain`) in place when a runtime [DeviceTier] transition crosses the
 * `usesLowTierLitMaterials` boundary (`STANDARD`/`HIGH_END` <-> `CONSTRAINED`).
 */
internal object CoreLitMaterialSwapLogic {
    data class SwapPlan(
        val nextUsesLowTier: Boolean,
        val outgoingMaterialNames: Set<String>,
        val targetPrimLitName: String,
        val targetPrimLitMaskName: String,
        val targetTerrainName: String?,
    )

    /**
     * Returns a [SwapPlan] when [targetTier] crosses the [currentUsesLowTier] boundary, or `null`
     * when the active core lit bundles already match [targetTier].
     */
    fun planSwap(
        currentUsesLowTier: Boolean,
        targetTier: DeviceTier,
        includeTerrain: Boolean = true,
    ): SwapPlan? {
        val nextUsesLowTier = Materials.usesLowTierLitMaterials(targetTier)
        if (nextUsesLowTier == currentUsesLowTier) return null
        val outgoingNames = buildSet {
            if (currentUsesLowTier) {
                val _ = add(Materials.MATERIAL_PRIM_LIT_LOW)
                val _ = add(Materials.MATERIAL_PRIM_LIT_MASK_LOW)
                if (includeTerrain) {
                    val _ = add(Materials.MATERIAL_TERRAIN_LOW)
                }
            } else {
                val _ = add(Materials.MATERIAL_PRIM_LIT)
                val _ = add(Materials.MATERIAL_PRIM_LIT_MASK)
                if (includeTerrain) {
                    val _ = add(Materials.MATERIAL_TERRAIN)
                }
            }
        }
        return SwapPlan(
            nextUsesLowTier = nextUsesLowTier,
            outgoingMaterialNames = outgoingNames,
            targetPrimLitName = Materials.resolvePrimLitMaterialName(targetTier),
            targetPrimLitMaskName = Materials.resolvePrimLitMaskMaterialName(targetTier),
            targetTerrainName = if (includeTerrain) Materials.resolveTerrainMaterialName(targetTier) else null,
        )
    }

    /**
     * Execute an in-place core lit material swap if [targetTier] crosses [currentUsesLowTier].
     * Loads the replacement bundles before mutating state, cancels pending warmups for outgoing
     * bundles, evicts cached lit/lit-masked instances into deferred retirement, retires outgoing
     * core material handles, and invokes [onSwapped] with the new bundles and incremented
     * generation counter.
     *
     * Returns `true` when a swap occurred, `false` when no boundary was crossed.
     */
    inline fun <M> swapIfNeeded(
        currentUsesLowTier: Boolean,
        currentGeneration: Int,
        targetTier: DeviceTier,
        currentPrimLit: M,
        currentPrimLitMask: M,
        currentTerrain: M?,
        includeTerrain: Boolean = currentTerrain != null,
        cancelWarmups: (Set<String>) -> Unit,
        loadMaterial: (String) -> M,
        evictLitCaches: () -> Unit,
        retireMaterial: (M) -> Unit,
        onSwapped: (
            nextUsesLowTier: Boolean,
            nextGeneration: Int,
            nextPrimLit: M,
            nextPrimLitMask: M,
            nextTerrain: M?,
        ) -> Unit,
    ): Boolean {
        val swapTerrain = includeTerrain && currentTerrain != null
        val plan = planSwap(
            currentUsesLowTier = currentUsesLowTier,
            targetTier = targetTier,
            includeTerrain = swapTerrain,
        ) ?: return false
        cancelWarmups(plan.outgoingMaterialNames)
        val nextPrimLit = loadMaterial(plan.targetPrimLitName)
        val nextPrimLitMask = loadMaterial(plan.targetPrimLitMaskName)
        val nextTerrain = plan.targetTerrainName?.let(loadMaterial)
        evictLitCaches()
        retireMaterial(currentPrimLit)
        retireMaterial(currentPrimLitMask)
        if (swapTerrain) {
            retireMaterial(currentTerrain)
        }
        onSwapped(
            plan.nextUsesLowTier,
            currentGeneration + 1,
            nextPrimLit,
            nextPrimLitMask,
            nextTerrain,
        )
        return true
    }
}

/**
 * Pure-Kotlin anisotropic filtering update helper for [Materials.setAnisotropy].
 * Clamps the requested anisotropy level to `[MIN_ANISOTROPY, MAX_ANISOTROPY]`, skips work when
 * unchanged, and rebinds every alive `(texture, slot)` pair in `textureBindings`.
 */
internal object SamplerAnisotropyLogic {
    const val MIN_ANISOTROPY = 0f
    const val MAX_ANISOTROPY = 8f

    fun clamp(level: Float): Float = if (level.isNaN()) MIN_ANISOTROPY else level.coerceIn(MIN_ANISOTROPY, MAX_ANISOTROPY)

    inline fun <TEX, MI, SLOT> applyAnisotropy(
        currentLevel: Float,
        requestedLevel: Float,
        textureBindings: Map<TEX, List<SLOT>>,
        isTextureAlive: (TEX) -> Boolean,
        instanceOf: (SLOT) -> MI,
        isInstanceAlive: (MI) -> Boolean,
        onAnisotropyChanged: (Float) -> Unit,
        rebindSlot: (TEX, SLOT) -> Unit,
    ): Float? {
        val clamped = clamp(requestedLevel)
        if (clamped == currentLevel) return null
        onAnisotropyChanged(clamped)
        for ((texture, slots) in textureBindings) {
            if (!isTextureAlive(texture)) continue
            for (i in 0 until slots.size) {
                val slot = slots[i]
                if (!isInstanceAlive(instanceOf(slot))) continue
                rebindSlot(texture, slot)
            }
        }
        return clamped
    }

    /**
     * Rebinds `uProjMap` with the repeating anisotropic sampler across lit instances when a direct
     * (non-atlas) projector texture is active.
     *
     * Skips rebinding when [atlasPlan] uses the clamped 2-slot [ProjectorGoboAtlas]
     * (`usesAtlas == true`) or when [ProjectorGoboAtlas.BindingPlan.boundTexture] is null or
     * destroyed. For direct bindings, skips destroyed instances and materials without `uProjMap`.
     */
    inline fun <TEX : Any, MI> rebindProjectorMapForAnisotropy(
        atlasPlan: ProjectorGoboAtlas.BindingPlan<TEX>,
        isTextureAlive: (TEX) -> Boolean,
        forEachLitInstance: ((MI) -> Unit) -> Unit,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline hasProjMap: (MI) -> Boolean,
        crossinline rebindProjMap: (MI, TEX) -> Unit,
    ) {
        if (atlasPlan.usesAtlas) return
        val boundTex = atlasPlan.boundTexture ?: return
        if (!isTextureAlive(boundTex)) return
        forEachLitInstance { instance ->
            if (isInstanceAlive(instance) && hasProjMap(instance)) {
                rebindProjMap(instance, boundTex)
            }
        }
    }
}

/**
 * Pure-Kotlin texture-rebind policy executed before `engine.destroyTexture(oldTexture)` so no live
 * or retired [MaterialInstance] ever retains a destroyed texture handle at `commit()` time.
 */
object TextureRebindLogic {
    fun resolveLitColorUseFlag(
        hasTexture: Boolean,
        requiresShaderSrgbDecode: Boolean,
    ): Float = when {
        !hasTexture -> 0f
        requiresShaderSrgbDecode -> 2f
        else -> 1f
    }

    /** True when [format] stores two-channel RG tangent normals (`RG8` or `EAC_RG11`) needing shader Z reconstruction. */
    fun isTwoChannelNormalFormat(format: TexturePixelFormat?): Boolean = format?.isTwoChannel == true

    /**
     * Resolve `uUseNormalMap` / `uUseClearcoatNormalMap` uniform flag:
     * `0f` = no normal map, `1f` = 3/4-channel RGBA8 normal map, `2f` = two-channel (`RG8` or `EAC_RG11`) normal map.
     */
    fun resolveNormalMapUseFlag(
        hasTexture: Boolean,
        isTwoChannelNormal: Boolean,
    ): Float = when {
        !hasTexture -> 0f
        isTwoChannelNormal -> 2f
        else -> 1f
    }

    fun resolveRebindUseFlag(
        hasReplacement: Boolean,
        isLitMaterial: Boolean,
        useFlagParam: String?,
        replacementRequiresShaderSrgbDecode: Boolean,
        replacementIsRg8: Boolean = false,
    ): Float? {
        if (useFlagParam == null) return null
        if (!hasReplacement) return 0f
        if (useFlagParam == "uUseTexture" ||
            useFlagParam == "uUseEmissiveMap" ||
            useFlagParam == "uUseSpecularMap" ||
            useFlagParam == "uUseSheenMap"
        ) {
            return if (replacementRequiresShaderSrgbDecode) 2f else 1f
        }
        if (useFlagParam == "uUseNormalMap" || useFlagParam == "uUseClearcoatNormalMap") {
            return if (replacementIsRg8) 2f else 1f
        }
        if (useFlagParam == "uUseTransmissionThicknessMap") {
            return 1f
        }
        return null
    }

    fun <MI, SLOT> rebindSlots(
        slots: List<SLOT>?,
        hasReplacement: Boolean,
        instanceOf: (SLOT) -> MI,
        isInstanceAlive: (MI) -> Boolean,
        rebindSlot: (SLOT) -> Unit,
        trackReplacement: (SLOT) -> Unit,
        retireSlot: (SLOT) -> Unit,
    ): Int {
        if (slots.isNullOrEmpty()) return 0
        var rebound = 0
        for (slot in slots) {
            val mi = instanceOf(slot)
            if (!isInstanceAlive(mi)) continue
            rebindSlot(slot)
            if (hasReplacement) {
                trackReplacement(slot)
            }
            retireSlot(slot)
            rebound++
        }
        return rebound
    }
}

/**
 * Pure-Kotlin bidirectional index maintenance between bound textures (`textureBindings`) and
 * material instances (`instanceTextures`), eliminating quadratic full-map scans when reclaiming
 * retired [MaterialInstance]s.
 */
internal object TextureBindingIndexLogic {
    fun <TEX, MI, SLOT> addBinding(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        texture: TEX,
        instance: MI,
        slot: SLOT,
    ) {
        textureBindings.getOrPut(texture) { ArrayList(4) }.add(slot)
        val boundTextures = instanceTextures.getOrPut(instance) { ArrayList(4) }
        if (!containsIdentity(boundTextures, texture)) {
            boundTextures.add(texture)
        }
    }

    fun <TEX, MI, SLOT> copyInstanceBindings(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        sourceInstance: MI,
        targetInstance: MI,
        instanceOf: (SLOT) -> MI,
        cloneSlot: (SLOT, MI) -> SLOT,
    ): Int {
        if (sourceInstance === targetInstance) return 0
        val sourceTextures = instanceTextures[sourceInstance] ?: return 0
        if (sourceTextures.isEmpty()) return 0
        var copied = 0
        for (i in 0 until sourceTextures.size) {
            val tex = sourceTextures[i]
            val slots = textureBindings[tex] ?: continue
            val existingCount = slots.size
            for (j in 0 until existingCount) {
                val slot = slots[j]
                if (instanceOf(slot) === sourceInstance) {
                    addBinding(
                        textureBindings = textureBindings,
                        instanceTextures = instanceTextures,
                        texture = tex,
                        instance = targetInstance,
                        slot = cloneSlot(slot, targetInstance),
                    )
                    copied++
                }
            }
        }
        return copied
    }

    fun <TEX, MI, SLOT> removeInstance(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        removedInstance: MI,
        instanceOf: (SLOT) -> MI,
    ) {
        val boundTextures = instanceTextures.remove(removedInstance) ?: return
        for (i in 0 until boundTextures.size) {
            val tex = boundTextures[i]
            val slots = textureBindings[tex] ?: continue
            val _ = slots.removeAll { instanceOf(it) === removedInstance }
            if (slots.isEmpty()) {
                val _ = textureBindings.remove(tex)
            }
        }
    }

    fun <TEX, MI, SLOT> removeInstances(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        removedInstances: Set<MI>,
        instanceOf: (SLOT) -> MI,
    ) {
        if (removedInstances.isEmpty()) return
        val affectedTextures: MutableSet<TEX> = Collections.newSetFromMap(IdentityHashMap())
        for (mi in removedInstances) {
            val boundTextures = instanceTextures.remove(mi) ?: continue
            for (i in 0 until boundTextures.size) {
                affectedTextures.add(boundTextures[i])
            }
        }
        for (tex in affectedTextures) {
            val slots = textureBindings[tex] ?: continue
            slots.removeAll { instanceOf(it) in removedInstances }
            if (slots.isEmpty()) {
                textureBindings.remove(tex)
            }
        }
    }

    fun <TEX, MI, SLOT> removeTexture(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        texture: TEX,
        instanceOf: (SLOT) -> MI,
    ): ArrayList<SLOT>? {
        val slots = textureBindings.remove(texture) ?: return null
        for (i in 0 until slots.size) {
            val mi = instanceOf(slots[i])
            val boundTextures = instanceTextures[mi] ?: continue
            removeIdentity(boundTextures, texture)
            if (boundTextures.isEmpty()) {
                instanceTextures.remove(mi)
            }
        }
        return slots
    }

    fun <TEX, MI, SLOT> clear(
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
    ) {
        textureBindings.clear()
        instanceTextures.clear()
    }

    private fun <T> containsIdentity(list: ArrayList<T>, target: T): Boolean {
        for (i in 0 until list.size) {
            if (list[i] === target) return true
        }
        return false
    }

    private fun <T> removeIdentity(list: ArrayList<T>, target: T) {
        for (i in list.size - 1 downTo 0) {
            if (list[i] === target) {
                list.removeAt(i)
            }
        }
    }
}

/**
 * Pure-Kotlin pool scoping helpers for [Materials] environment broadcasts.
 *
 * Environment uniform broadcasts (`relight`, `refog`, `reaerialFog`, `reprojectInternal`,
 * `reamblit`, `rebindIblDiffuseSh`) only iterate active caches and live static-batch instances,
 * skipping retired eviction pools that await frame-gated reclamation. Texture-safety and teardown
 * sweeps continue to visit both active and retired pools so no live GPU draw ever references a
 * destroyed texture handle.
 */
internal object MaterialBroadcastScopeLogic {
    inline fun <K, MI> forEachRelightTarget(
        activeUnlitEntries: Iterable<Map.Entry<K, MI>>,
        isHud: (K) -> Boolean,
        staticBatchUnlit: Iterable<MI>,
        unlitTerrain: Iterable<MI>,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        for ((key, mi) in activeUnlitEntries) {
            if (!isHud(key)) {
                action(mi)
            }
        }
        for (mi in staticBatchUnlit) {
            if (isAlive(mi)) {
                action(mi)
            }
        }
        for (mi in unlitTerrain) {
            if (isAlive(mi)) {
                action(mi)
            }
        }
    }

    inline fun <K, MI> forEachRefogUnlitTarget(
        activeUnlitEntries: Iterable<Map.Entry<K, MI>>,
        isWorldBlend: (K) -> Boolean,
        staticBatchUnlitBlend: Iterable<MI>,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        for ((key, mi) in activeUnlitEntries) {
            if (isWorldBlend(key)) {
                action(mi)
            }
        }
        for (mi in staticBatchUnlitBlend) {
            if (isAlive(mi)) {
                action(mi)
            }
        }
    }

    inline fun <MI> forEachActiveLitPrimTarget(
        lit: Iterable<MI>,
        litMasked: Iterable<MI>,
        litBlend: Iterable<MI>,
        litRefract: Iterable<MI>,
        litRefractThin: Iterable<MI> = emptyList(),
        avatarSkinSss: Iterable<MI>,
        avatarSkinSssMask: Iterable<MI>,
        staticBatchLit: Iterable<MI>,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        for (mi in lit) action(mi)
        for (mi in litMasked) action(mi)
        for (mi in litBlend) action(mi)
        for (mi in litRefract) action(mi)
        for (mi in litRefractThin) action(mi)
        for (mi in avatarSkinSss) action(mi)
        for (mi in avatarSkinSssMask) action(mi)
        for (mi in staticBatchLit) {
            if (isAlive(mi)) action(mi)
        }
    }

    inline fun <MI> forEachActiveLitAndMaskedTarget(
        lit: Iterable<MI>,
        litMasked: Iterable<MI>,
        litBlend: Iterable<MI>,
        litRefract: Iterable<MI>,
        litRefractThin: Iterable<MI> = emptyList(),
        avatarSkinSss: Iterable<MI>,
        avatarSkinSssMask: Iterable<MI>,
        staticBatchLit: Iterable<MI>,
        terrain: Iterable<MI>,
        isAlive: (MI) -> Boolean,
        action: (MI) -> Unit,
    ) {
        forEachActiveLitPrimTarget(
            lit = lit,
            litMasked = litMasked,
            litBlend = litBlend,
            litRefract = litRefract,
            litRefractThin = litRefractThin,
            avatarSkinSss = avatarSkinSss,
            avatarSkinSssMask = avatarSkinSssMask,
            staticBatchLit = staticBatchLit,
            isAlive = isAlive,
            action = action,
        )
        for (mi in terrain) {
            if (isAlive(mi)) {
                action(mi)
            }
        }
    }
}

internal fun resolveInstancedTintMaterialNameImpl(baseName: String, deviceTier: DeviceTier): String? = when (baseName) {
    "prim" -> Materials.MATERIAL_PRIM_INSTANCED

    "prim_mask" -> Materials.MATERIAL_PRIM_MASK_INSTANCED

    Materials.MATERIAL_PRIM_LIT -> if (Materials.usesLowTierLitMaterials(deviceTier)) {
        Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED
    } else {
        Materials.MATERIAL_PRIM_LIT_INSTANCED
    }

    Materials.MATERIAL_PRIM_LIT_LOW -> Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED

    Materials.MATERIAL_PRIM_LIT_MASK -> if (Materials.usesLowTierLitMaterials(deviceTier)) {
        Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED
    } else {
        Materials.MATERIAL_PRIM_LIT_MASK_INSTANCED
    }

    Materials.MATERIAL_PRIM_LIT_MASK_LOW -> Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ -> Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK -> Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2 -> MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK -> MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3 -> MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK -> MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED

    else -> null
}

internal fun resolveDisabledInstancedTintMaterialNames(disabledNames: Set<String>): Set<String> = buildSet {
    for (name in disabledNames) {
        when (name) {
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> {
                this += Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED
                this += Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED
                this += MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED
                this += MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> {
                this += Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED
                this += Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED
                this += MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED
                this += MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> {
                this += Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> {
                this += Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ -> {
                this += Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK -> {
                this += Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2 -> {
                this += MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK -> {
                this += MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3 -> {
                this += MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED
            }

            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK -> {
                this += MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED
            }
        }
    }
}

internal fun resolveLitInstancedTintBaseName(
    cacheKind: Materials.CacheKind,
    useExtendedPbr: Boolean,
    useExtendedPbrProbe: Boolean,
    useExtendedPbrProj: Boolean,
    defaultBaseName: String?,
    useExtendedPbrFl2: Boolean = false,
    useExtendedPbrFl3: Boolean = false,
): String? {
    if (!useExtendedPbr) return defaultBaseName
    return when (cacheKind) {
        Materials.CacheKind.LIT -> when {
            useExtendedPbrFl3 -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3
            useExtendedPbrFl2 -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2
            useExtendedPbrProj -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ
            useExtendedPbrProbe -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE
            else -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT
        }

        Materials.CacheKind.LIT_MASKED -> when {
            useExtendedPbrFl3 -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK
            useExtendedPbrFl2 -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK
            useExtendedPbrProj -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK
            useExtendedPbrProbe -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK
            else -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK
        }

        else -> null
    }
}

internal data class LitInstancedTintSelection<T>(
    val instancedTintMaterial: T?,
    val useInstancedTint: Boolean,
    val effectiveStripTint: Boolean,
)

internal inline fun <T> resolveLitInstancedTintSelection(
    cacheKind: Materials.CacheKind,
    useExtendedPbr: Boolean,
    useExtendedPbrProbe: Boolean,
    useExtendedPbrProj: Boolean,
    defaultBaseName: String?,
    stripTint: Boolean,
    deviceTier: DeviceTier,
    useExtendedPbrFl2: Boolean = false,
    useExtendedPbrFl3: Boolean = false,
    loadInstancedTintMaterial: (String) -> T?,
): LitInstancedTintSelection<T> {
    val effectiveBaseName = resolveLitInstancedTintBaseName(
        cacheKind = cacheKind,
        useExtendedPbr = useExtendedPbr,
        useExtendedPbrProbe = useExtendedPbrProbe,
        useExtendedPbrProj = useExtendedPbrProj,
        defaultBaseName = defaultBaseName,
        useExtendedPbrFl2 = useExtendedPbrFl2,
        useExtendedPbrFl3 = useExtendedPbrFl3,
    )
    val loaded = if (stripTint && effectiveBaseName != null) {
        Materials.resolveInstancedTintMaterialName(effectiveBaseName, deviceTier)?.let(loadInstancedTintMaterial)
    } else {
        null
    }
    val useInstanced = loaded != null
    return LitInstancedTintSelection(
        instancedTintMaterial = loaded,
        useInstancedTint = useInstanced,
        effectiveStripTint = stripTint && useInstanced,
    )
}

/**
 * Pure-Kotlin lifecycle coordinator for duplicated static-batch [MaterialInstance] clones.
 *
 * Ensures every static batch clone is duplicated, enabled for per-instance tinting, indexed in
 * `textureBindings`/`instanceTextures`, enrolled in `localBoxProbeBuckets` (when lit and cloned
 * from a bucketed template), and registered in the static batch sets in one atomic step — and
 * cleanly removed from every registry before batch destruction.
 */
internal object StaticBatchMaterialLifecycleLogic {
    fun <TEX : Any, MI : Any, SLOT> duplicateAndRegister(
        template: MI,
        isLit: Boolean,
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        localBoxProbeBuckets: LocalBoxProbeBucketCoordinator<MI, TEX>,
        staticBatchLitInstances: MutableSet<MI>,
        staticBatchUnlitInstances: MutableSet<MI>,
        duplicate: (MI) -> MI,
        enableInstanceColors: (MI) -> Unit,
        instanceOf: (SLOT) -> MI,
        cloneSlot: (SLOT, MI) -> SLOT,
        onRegisteredLit: (MI, Long) -> Unit,
        onRegisteredUnlit: (MI) -> Unit,
    ): MI {
        val dup = duplicate(template)
        enableInstanceColors(dup)
        val _ = TextureBindingIndexLogic.copyInstanceBindings(
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            sourceInstance = template,
            targetInstance = dup,
            instanceOf = instanceOf,
            cloneSlot = cloneSlot,
        )
        if (isLit) {
            val templateProbeId = localBoxProbeBuckets.probeIdFor(template) ?: 0L
            if (templateProbeId != 0L) {
                localBoxProbeBuckets.register(templateProbeId, dup)
            }
            val _ = staticBatchLitInstances.add(dup)
            onRegisteredLit(dup, templateProbeId)
        } else {
            val _ = staticBatchUnlitInstances.add(dup)
            onRegisteredUnlit(dup)
        }
        return dup
    }

    fun <TEX : Any, MI : Any, SLOT> unregister(
        instance: MI,
        textureBindings: MutableMap<TEX, ArrayList<SLOT>>,
        instanceTextures: MutableMap<MI, ArrayList<TEX>>,
        localBoxProbeBuckets: LocalBoxProbeBucketCoordinator<MI, TEX>,
        staticBatchLitInstances: MutableSet<MI>,
        staticBatchUnlitInstances: MutableSet<MI>,
        instanceOf: (SLOT) -> MI,
        onUnregistered: (MI) -> Unit = {},
    ) {
        TextureBindingIndexLogic.removeInstance(
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            removedInstance = instance,
            instanceOf = instanceOf,
        )
        val _ = localBoxProbeBuckets.onInstanceRetired(instance)
        val _ = staticBatchLitInstances.remove(instance)
        val _ = staticBatchUnlitInstances.remove(instance)
        onUnregistered(instance)
    }
}

/**
 * Pure-Kotlin coordinator for background Filament `Material.compile(...)` shader variant warmups.
 *
 * Supports two-phase scheduling:
 * - Phase 1 ([WarmupPhase.PHASE_1_CORE], [Material.CompilerPriorityQueue.HIGH]): active-tier core
 *   materials dispatched immediately on startup or tier swap.
 * - Phase 2 ([WarmupPhase.PHASE_2_SECONDARY], [Material.CompilerPriorityQueue.LOW]): secondary
 *   materials queued and drained rate-limited during idle frames after Phase 1 completes, or
 *   triggered directly when deferred optional materials finish attaching.
 *
 * Tracks scheduled and completed warmup counts thread-safely, targets only active scene variant
 * bits (directional lighting, dynamic lighting, shadow receiver, fog, plus skinning for
 * `prim_lit_skinned*` / `prim_unlit_skinned`), and guarantees that pending callbacks and queued
 * Phase 2 entries are removed and late-firing native callbacks become no-ops once cancelled or
 * disposed.
 */
internal class MaterialVariantWarmupCoordinator {
    enum class WarmupPhase(
        val priorityQueue: Material.CompilerPriorityQueue,
    ) {
        PHASE_1_CORE(Material.CompilerPriorityQueue.HIGH),
        PHASE_2_SECONDARY(Material.CompilerPriorityQueue.LOW),
        ;

        companion object {
            fun forPriorityQueue(priorityQueue: Material.CompilerPriorityQueue): WarmupPhase = when (priorityQueue) {
                Material.CompilerPriorityQueue.CRITICAL,
                Material.CompilerPriorityQueue.HIGH,
                -> PHASE_1_CORE

                Material.CompilerPriorityQueue.LOW -> PHASE_2_SECONDARY
            }
        }
    }

    private data class PendingEntry(
        val name: String,
        val phase: WarmupPhase,
        val runnable: Runnable,
        val cancelAction: (Runnable) -> Unit,
    )

    private data class QueuedPhase2Entry(
        val name: String,
        val variantMask: Int,
        val cancelAction: (Runnable) -> Unit,
        val enqueueCompile: (variantMask: Int, callback: Runnable) -> Unit,
        val onCompleted: ((completed: Int, scheduled: Int) -> Unit)?,
        val onError: ((name: String, error: Throwable) -> Unit)?,
    )

    private val lock = Any()
    private val cancelled = AtomicBoolean(false)
    private val scheduledCounter = AtomicInteger(0)
    private val completedCounter = AtomicInteger(0)
    private val phase1PendingEntries = ArrayList<PendingEntry>()
    private val phase2PendingEntries = ArrayList<PendingEntry>()
    private val phase2QueuedEntries = ArrayDeque<QueuedPhase2Entry>()

    val scheduledCount: Int get() = scheduledCounter.get()
    val completedCount: Int get() = completedCounter.get()
    val isCancelled: Boolean get() = cancelled.get()
    val phase1PendingCount: Int get() = synchronized(lock) { phase1PendingEntries.size }
    val phase2PendingCount: Int get() = synchronized(lock) { phase2PendingEntries.size }
    val phase2QueuedCount: Int get() = synchronized(lock) { phase2QueuedEntries.size }
    val isPhase1Complete: Boolean get() = synchronized(lock) { phase1PendingEntries.isEmpty() }
    val hasPendingPhase2Work: Boolean get() = !cancelled.get() && synchronized(lock) { phase2QueuedEntries.isNotEmpty() }

    /**
     * Schedule an immediate background variant compile for [name] with [variantMask] in [phase].
     *
     * Returns `true` when [enqueueCompile] succeeded, or `false` if the coordinator is already
     * cancelled or [enqueueCompile] threw (e.g., material already destroyed). Any queued Phase 2
     * entry for the same [name] is deduplicated before dispatching.
     */
    fun schedule(
        name: String,
        variantMask: Int,
        phase: WarmupPhase = WarmupPhase.PHASE_1_CORE,
        cancelAction: (Runnable) -> Unit = {},
        enqueueCompile: (variantMask: Int, callback: Runnable) -> Unit,
        onCompleted: ((completed: Int, scheduled: Int) -> Unit)? = null,
        onError: ((name: String, error: Throwable) -> Unit)? = null,
    ): Boolean {
        if (cancelled.get()) return false
        val entryRef = arrayOfNulls<PendingEntry>(1)
        val callback = Runnable {
            val removed = synchronized(lock) {
                val entry = entryRef[0]
                if (entry != null) {
                    pendingListFor(entry.phase).remove(entry)
                } else {
                    false
                }
            }
            if (!removed || cancelled.get()) return@Runnable
            val completed = completedCounter.incrementAndGet()
            onCompleted?.invoke(completed, scheduledCounter.get())
        }
        val entry = PendingEntry(name, phase, callback, cancelAction)
        entryRef[0] = entry
        synchronized(lock) {
            if (cancelled.get()) return false
            removeQueuedPhase2Locked(name)
            val _ = pendingListFor(phase).add(entry)
        }
        val _ = scheduledCounter.incrementAndGet()
        return try {
            enqueueCompile(variantMask, callback)
            true
        } catch (e: IllegalStateException) {
            val _ = scheduledCounter.decrementAndGet()
            synchronized(lock) {
                val _ = pendingListFor(phase).remove(entry)
            }
            onError?.invoke(name, e)
            false
        }
    }

    /**
     * Queue a Phase 2 ([WarmupPhase.PHASE_2_SECONDARY]) background variant compile for [name]
     * to be drained rate-limited during idle frames after Phase 1 completes.
     *
     * Replaces any previously queued Phase 2 entry with the same [name]. Returns `false` if the
     * coordinator is already cancelled.
     */
    fun enqueuePhase2(
        name: String,
        variantMask: Int,
        cancelAction: (Runnable) -> Unit = {},
        enqueueCompile: (variantMask: Int, callback: Runnable) -> Unit,
        onCompleted: ((completed: Int, scheduled: Int) -> Unit)? = null,
        onError: ((name: String, error: Throwable) -> Unit)? = null,
    ): Boolean {
        if (cancelled.get()) return false
        val queued = QueuedPhase2Entry(
            name = name,
            variantMask = variantMask,
            cancelAction = cancelAction,
            enqueueCompile = enqueueCompile,
            onCompleted = onCompleted,
            onError = onError,
        )
        synchronized(lock) {
            if (cancelled.get()) return false
            removeQueuedPhase2Locked(name)
            phase2QueuedEntries.addLast(queued)
        }
        return true
    }

    /**
     * Drain up to [maxDispatches] queued Phase 2 warmup entries on an idle frame once Phase 1
     * has no remaining in-flight compiles.
     *
     * Returns the number of Phase 2 compiles dispatched in this call.
     */
    fun drainPhase2(maxDispatches: Int = DEFAULT_PHASE2_DISPATCHES_PER_IDLE_FRAME): Int {
        if (cancelled.get() || maxDispatches <= 0) return 0
        val batch = synchronized(lock) {
            if (cancelled.get() || phase1PendingEntries.isNotEmpty() || phase2QueuedEntries.isEmpty()) {
                emptyList()
            } else {
                val popped = ArrayList<QueuedPhase2Entry>(minOf(maxDispatches, phase2QueuedEntries.size))
                while (popped.size < maxDispatches && phase2QueuedEntries.isNotEmpty()) {
                    val _ = popped.add(phase2QueuedEntries.removeFirst())
                }
                popped
            }
        }
        var dispatched = 0
        for (item in batch) {
            if (
                schedule(
                    name = item.name,
                    variantMask = item.variantMask,
                    phase = WarmupPhase.PHASE_2_SECONDARY,
                    cancelAction = item.cancelAction,
                    enqueueCompile = item.enqueueCompile,
                    onCompleted = item.onCompleted,
                    onError = item.onError,
                )
            ) {
                dispatched++
            }
        }
        return dispatched
    }

    /**
     * Cancel pending Phase 1 and Phase 2 warmup callbacks and remove queued Phase 2 entries
     * matching [names] without permanently disabling future warmups on this coordinator
     * (used when unloading disabled materials on tier downgrade).
     */
    fun cancelMaterials(names: Set<String>): Int {
        if (names.isEmpty()) return 0
        var removedQueued = 0
        val matched = synchronized(lock) {
            val removed = ArrayList<PendingEntry>()
            removeMatchingPendingLocked(phase1PendingEntries, names, removed)
            removeMatchingPendingLocked(phase2PendingEntries, names, removed)
            if (phase2QueuedEntries.isNotEmpty()) {
                val it = phase2QueuedEntries.iterator()
                while (it.hasNext()) {
                    if (it.next().name in names) {
                        it.remove()
                        removedQueued++
                    }
                }
            }
            removed
        }
        for (entry in matched) {
            entry.cancelAction(entry.runnable)
        }
        return matched.size + removedQueued
    }

    /**
     * Cancel all pending Phase 1 and Phase 2 warmup callbacks, clear queued Phase 2 entries, and
     * mark the coordinator disposed so any late native callback is ignored.
     */
    fun cancelAll() {
        cancelled.set(true)
        val snapshot = synchronized(lock) {
            phase2QueuedEntries.clear()
            if (phase1PendingEntries.isEmpty() && phase2PendingEntries.isEmpty()) {
                emptyList()
            } else {
                ArrayList<PendingEntry>(phase1PendingEntries.size + phase2PendingEntries.size).apply {
                    val _ = addAll(phase1PendingEntries)
                    val _ = addAll(phase2PendingEntries)
                    phase1PendingEntries.clear()
                    phase2PendingEntries.clear()
                }
            }
        }
        for (entry in snapshot) {
            entry.cancelAction(entry.runnable)
        }
    }

    private fun pendingListFor(phase: WarmupPhase): ArrayList<PendingEntry> = when (phase) {
        WarmupPhase.PHASE_1_CORE -> phase1PendingEntries
        WarmupPhase.PHASE_2_SECONDARY -> phase2PendingEntries
    }

    private fun removeQueuedPhase2Locked(name: String) {
        if (phase2QueuedEntries.isEmpty()) return
        val it = phase2QueuedEntries.iterator()
        while (it.hasNext()) {
            if (it.next().name == name) {
                it.remove()
            }
        }
    }

    private fun removeMatchingPendingLocked(
        entries: ArrayList<PendingEntry>,
        names: Set<String>,
        outRemoved: ArrayList<PendingEntry>,
    ) {
        if (entries.isEmpty()) return
        val it = entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.name in names) {
                val _ = outRemoved.add(entry)
                it.remove()
            }
        }
    }

    companion object {
        /** Default maximum Phase 2 secondary shader warmups dispatched per idle frame. */
        const val DEFAULT_PHASE2_DISPATCHES_PER_IDLE_FRAME: Int = 1

        /** Idle-frame secondary work cannot compete with the first backend-completed presentation. */
        fun canDrainSecondaryOnIdleFrame(
            destroyed: Boolean,
            shaderVariantWarmupSupported: Boolean,
            firstFrameCompleted: Boolean,
            gpuFallenBehind: Boolean,
        ): Boolean = !destroyed && shaderVariantWarmupSupported && firstFrameCompleted && !gpuFallenBehind

        /** Active non-skinned lit scene variant mask (directional + dynamic lighting, shadow receiver; built-in Filament fog is filtered out). */
        val SCENE_VARIANT_MASK: Int =
            Material.UserVariantFilterBit.DIRECTIONAL_LIGHTING or
                Material.UserVariantFilterBit.DYNAMIC_LIGHTING or
                Material.UserVariantFilterBit.SHADOW_RECEIVER

        /** Active GPU-skinned lit scene variant mask (adds `SKINNING` to [SCENE_VARIANT_MASK]). */
        val SKINNED_SCENE_VARIANT_MASK: Int =
            SCENE_VARIANT_MASK or Material.UserVariantFilterBit.SKINNING

        /** Unlit non-skinned material variant mask (base variant only: no lighting, shadow receiver, skinning, or built-in fog). */
        const val UNLIT_BASE_VARIANT_MASK: Int = 0

        /** Unlit GPU-skinned prim variant mask (GPU skinning only; built-in Filament fog is filtered out). */
        val UNLIT_SKINNED_VARIANT_MASK: Int = Material.UserVariantFilterBit.SKINNING

        /** Phase 1 core materials warmed immediately on [Material.CompilerPriorityQueue.HIGH]. */
        val CORE_WARMUP_MATERIAL_NAMES: List<String> = listOf(
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            "prim",
            "prim_mask",
            "prim_blend",
            "prim_blend_2pass",
            "terrain",
            "sky",
            "water",
            RenderTierPolicy.MATERIAL_WATER_LIT,
            "clouds",
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
        )

        /** Phase 2 secondary materials drained rate-limited on [Material.CompilerPriorityQueue.LOW] during idle frames. */
        val SECONDARY_WARMUP_MATERIAL_NAMES: List<String> = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
            "underwater",
            RenderTierPolicy.MATERIAL_GOD_RAYS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
        )

        private val PHASE_1_MATERIAL_NAME_SET: Set<String> = buildSet {
            addAll(CORE_WARMUP_MATERIAL_NAMES)
            add(Materials.MATERIAL_PRIM_LIT_LOW)
            add(Materials.MATERIAL_PRIM_LIT_MASK_LOW)
            add(Materials.MATERIAL_TERRAIN_LOW)
        }

        /** Resolve the [WarmupPhase] for [name]. */
        fun phaseFor(name: String): WarmupPhase = if (name in PHASE_1_MATERIAL_NAME_SET) {
            WarmupPhase.PHASE_1_CORE
        } else {
            WarmupPhase.PHASE_2_SECONDARY
        }

        /** Resolve the [Material.CompilerPriorityQueue] for [name]. */
        fun priorityQueueFor(name: String): Material.CompilerPriorityQueue = phaseFor(name).priorityQueue

        /**
         * Return the targeted Filament variant mask for [name], matching its `shadingModel`,
         * skinning support, and active [ssrEnabled] / [vsmEnabled] settings. Built-in Filament
         * fog is permanently disabled in favor of Z-up shader fog, so `FOG` is never requested.
         *
         * When [allowShadows] is `false`, `SHADOW_RECEIVER` and `VSM` bits are masked out; when
         * [allowSkinning] is `false`, `SKINNING` is masked out. This ensures warmup masks never
         * request variants that the active backend/driver has gated off.
         */
        fun variantMaskFor(
            name: String,
            ssrEnabled: Boolean = false,
            vsmEnabled: Boolean = false,
            allowShadows: Boolean = true,
            allowSkinning: Boolean = true,
        ): Int {
            val ssrBit = if (ssrEnabled) Material.UserVariantFilterBit.SSR else 0
            val vsmBit = if (vsmEnabled && allowShadows) Material.UserVariantFilterBit.VSM else 0
            val baseMask = when (name) {
                "prim_lit",
                "prim_lit_mask",
                "prim_lit_blend",
                "prim_lit_blend_2pass",
                "prim_lit_ext",
                "prim_lit_ext_mask",
                "prim_lit_ext_blend",
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
                -> SKINNED_SCENE_VARIANT_MASK or ssrBit or vsmBit

                "prim_lit_low",
                "prim_lit_mask_low",
                -> SKINNED_SCENE_VARIANT_MASK

                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS,
                -> SKINNED_SCENE_VARIANT_MASK or vsmBit

                "terrain",
                "prim_mirror",
                "water_lit",
                Materials.MATERIAL_PRIM_LIT_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_MASK_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED,
                MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED,
                MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED,
                -> SCENE_VARIANT_MASK or ssrBit or vsmBit

                "terrain_low",
                Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED,
                -> SCENE_VARIANT_MASK

                MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
                MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
                -> SCENE_VARIANT_MASK or vsmBit

                "prim",
                "prim_mask",
                "prim_blend",
                "prim_blend_2pass",
                "avatar_silhouette",
                // Unlit mesh paths may cast shadows even though they do not receive lighting.
                // VSM includes the moments-depth permutation needed by Filament's shadow pass.
                -> UNLIT_SKINNED_VARIANT_MASK or vsmBit

                Materials.MATERIAL_PRIM_INSTANCED,
                Materials.MATERIAL_PRIM_MASK_INSTANCED,
                -> UNLIT_BASE_VARIANT_MASK or vsmBit

                "sky",
                "clouds",
                "stars",
                "aurora_sky",
                "god_rays",
                "underwater",
                "probe_ggx_prefilter",
                "water",
                "weather_precip",
                "beacon",
                "particle",
                "particle_add",
                "particle_multiply",
                "particle_screen",
                "flat",
                -> UNLIT_BASE_VARIANT_MASK

                else -> SCENE_VARIANT_MASK or ssrBit or vsmBit
            }
            var filteredMask = baseMask
            if (!allowShadows) {
                filteredMask = filteredMask and (
                    Material.UserVariantFilterBit.SHADOW_RECEIVER or
                        Material.UserVariantFilterBit.VSM
                    ).inv()
            }
            if (!allowSkinning) {
                filteredMask = filteredMask and Material.UserVariantFilterBit.SKINNING.inv()
            }
            return filteredMask
        }
    }
}

internal fun Materials.warmCoreVariantsImpl(
    handler: Handler?,
    ssrEnabled: Boolean,
    vsmEnabled: Boolean,
    allowTwoPassBlend: Boolean,
    allowShadows: Boolean,
    allowSkinning: Boolean,
    onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
): Int {
    if (destroyed) return 0
    val targetNames = Materials.selectCoreWarmupMaterialNames(
        deviceTier = activeDeviceTier,
        allowTwoPassBlend = allowTwoPassBlend,
        hasPrimMirror = primMirror != null,
        hasWaterLit = waterLit != null,
        hasAvatarSkinSss = avatarSkinSss != null,
        hasAvatarSkinSssMask = avatarSkinSssMask != null,
        hasPrimLitExt = primLitExt != null,
        hasPrimLitExtMask = primLitExtMask != null,
        hasPrimLitExtBlend = primLitExtBlend != null,
        hasPrimLitExtBlend2Pass = primLitExtBlend2Pass != null,
    )
    val effectiveSsrEnabled = ssrEnabled && !usesLowTierLitMaterials
    val effectiveVsmEnabled = vsmEnabled && !usesLowTierLitMaterials
    activeWarmupSettings = Materials.WarmupSettings(
        handler = handler,
        ssrEnabled = effectiveSsrEnabled,
        vsmEnabled = effectiveVsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
        onVariantWarmed = onVariantWarmed,
    )
    var scheduled = 0
    for (name in targetNames) {
        val material = coreWarmupMaterialForName(name) ?: continue
        if (
            scheduleMaterialWarmup(
                name = name,
                material = material,
                ssrEnabled = effectiveSsrEnabled,
                vsmEnabled = effectiveVsmEnabled,
                allowShadows = allowShadows,
                allowSkinning = allowSkinning,
                priorityQueue = Material.CompilerPriorityQueue.HIGH,
                handler = handler,
                onVariantWarmed = onVariantWarmed,
            )
        ) {
            scheduled++
        }
    }
    val secondaryNames = Materials.selectSecondaryWarmupMaterialNames(
        deviceTier = activeDeviceTier,
        allowTwoPassBlend = allowTwoPassBlend,
        hasPrimLitRefract = primLitRefract != null,
        hasPrimLitRefractThin = primLitRefractThin != null,
        hasUnderwater = worldCoreMaterials != null,
        hasGodRays = godRays != null,
        hasPrimLitExtProbe = primLitExtProbe != null,
        hasPrimLitExtProbeMask = primLitExtProbeMask != null,
        hasPrimLitExtProbeBlend = primLitExtProbeBlend != null,
        hasPrimLitExtProbeBlend2Pass = primLitExtProbeBlend2Pass != null,
    )
    for (name in secondaryNames) {
        val material = coreWarmupMaterialForName(name) ?: continue
        val _ = enqueueSecondaryMaterialWarmup(
            name = name,
            material = material,
            ssrEnabled = effectiveSsrEnabled,
            vsmEnabled = effectiveVsmEnabled,
            allowShadows = allowShadows,
            allowSkinning = allowSkinning,
            handler = handler,
            onVariantWarmed = onVariantWarmed,
        )
    }
    return scheduled
}

internal fun Materials.duplicateStaticBatchInstanceImpl(
    template: MaterialInstance,
    isLit: Boolean,
): MaterialInstance {
    val cloneCacheKind = if (isLit) Materials.CacheKind.STATIC_BATCH_LIT else Materials.CacheKind.STATIC_BATCH_UNLIT
    return StaticBatchMaterialLifecycleLogic.duplicateAndRegister(
        template = template,
        isLit = isLit,
        textureBindings = textureBindings,
        instanceTextures = instanceTextures,
        localBoxProbeBuckets = localBoxProbeBuckets,
        staticBatchLitInstances = staticBatchLitInstances,
        staticBatchUnlitInstances = staticBatchUnlitInstances,
        duplicate = { MaterialInstance.duplicate(it) },
        enableInstanceColors = { it.setParameter("uUseInstanceColors", 1f) },
        instanceOf = { it.instance },
        cloneSlot = { slot, target ->
            Materials.BoundTextureSlot(
                instance = target,
                cacheKind = cloneCacheKind,
                cacheKey = null,
                textureParam = slot.textureParam,
                useFlagParam = slot.useFlagParam,
            )
        },
        onRegisteredLit = { mi, localProbeId ->
            applyCachedLitGlobals(mi, includeFog = true, localProbeId = localProbeId)
        },
        onRegisteredUnlit = { mi ->
            applyLight(mi, lastLighting)
            applyCachedWorldFog(mi)
        },
    )
}

internal fun Materials.unregisterStaticBatchInstanceImpl(mi: MaterialInstance) {
    StaticBatchMaterialLifecycleLogic.unregister(
        instance = mi,
        textureBindings = textureBindings,
        instanceTextures = instanceTextures,
        localBoxProbeBuckets = localBoxProbeBuckets,
        staticBatchLitInstances = staticBatchLitInstances,
        staticBatchUnlitInstances = staticBatchUnlitInstances,
        instanceOf = { it.instance },
        onUnregistered = { projectorShadowScope.onInstanceRetired(it) },
    )
}

internal fun Materials.attachOptionalMaterialImpl(name: String, payload: PreparedMaterialPayload): Boolean {
    if (destroyed) return false
    if (!RenderTierPolicy.forTier(activeDeviceTier).isMaterialEnabled(name)) return false
    val alreadyLoaded = when (name) {
        "beacon" -> beacon != null
        RenderTierPolicy.MATERIAL_AURORA_SKY -> auroraSky != null
        RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays != null
        "weather_precip" -> weatherPrecip != null
        RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER -> probeGgxPrefilter != null
        "avatar_silhouette" -> avatarSilhouette != null
        RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror != null
        RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit != null
        RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> primLitBlend != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS -> primLitExtBlend2Pass != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS -> primLitExtProbeBlend2Pass != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract != null
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN -> primLitRefractThin != null
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss != null
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask != null
        else -> return false
    }
    if (alreadyLoaded) return false
    val mat = MobileMaterialCompiler.buildPreparedMaterial(engine, payload) ?: return false
    when (name) {
        "beacon" -> beacon = mat
        RenderTierPolicy.MATERIAL_AURORA_SKY -> auroraSky = mat
        RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays = mat
        "weather_precip" -> weatherPrecip = mat
        RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER -> probeGgxPrefilter = mat
        "avatar_silhouette" -> avatarSilhouette = mat
        RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror = mat
        RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit = mat
        RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> primLitBlend = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS -> primLitExtBlend2Pass = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS -> primLitExtProbeBlend2Pass = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract = mat
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN -> primLitRefractThin = mat
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss = mat
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask = mat
    }
    return true
}

internal fun Materials.missingMaterialsForTierImpl(tier: DeviceTier): List<String> {
    if (destroyed) return emptyList()
    val loaded = buildSet {
        if (beacon != null) add("beacon")
        if (auroraSky != null) add(RenderTierPolicy.MATERIAL_AURORA_SKY)
        if (godRays != null) add(RenderTierPolicy.MATERIAL_GOD_RAYS)
        if (weatherPrecip != null) add("weather_precip")
        if (probeGgxPrefilter != null) add(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER)
        if (avatarSilhouette != null) add("avatar_silhouette")
        if (primMirror != null) add(RenderTierPolicy.MATERIAL_PRIM_MIRROR)
        if (waterLit != null) add(RenderTierPolicy.MATERIAL_WATER_LIT)
        if (primBlend2Pass != null) add(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)
        if (primLitBlend != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND)
        if (primLitBlend2Pass != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS)
        if (primLitExt != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)
        if (primLitExtMask != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK)
        if (primLitExtBlend != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND)
        if (primLitExtBlend2Pass != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS)
        if (primLitExtProbe != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE)
        if (primLitExtProbeMask != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK)
        if (primLitExtProbeBlend != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND)
        if (primLitExtProbeBlend2Pass != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS)
        if (primLitRefract != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT)
        if (primLitRefractThin != null) add(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN)
        if (avatarSkinSss != null) add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)
        if (avatarSkinSssMask != null) add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK)
    }
    return RenderTierPolicy.forTier(tier).missingEnabledMaterials(
        candidateNames = Materials.TIER_STAGEABLE_MATERIAL_NAMES,
        loadedNames = loaded,
    )
}

internal fun selectCoreWarmupMaterialNamesImpl(
    deviceTier: DeviceTier,
    allowTwoPassBlend: Boolean,
    hasPrimMirror: Boolean,
    hasWaterLit: Boolean,
    hasAvatarSkinSss: Boolean,
    hasAvatarSkinSssMask: Boolean,
    hasPrimLitExt: Boolean,
    hasPrimLitExtMask: Boolean,
    hasPrimLitExtBlend: Boolean,
    hasPrimLitExtBlend2Pass: Boolean,
): List<String> = RenderTierPolicy.forTier(deviceTier).filterWarmupMaterialNames(
    materialNames = MaterialVariantWarmupCoordinator.CORE_WARMUP_MATERIAL_NAMES,
    allowTwoPassBlend = allowTwoPassBlend,
).filter { name ->
    when (name) {
        RenderTierPolicy.MATERIAL_PRIM_MIRROR -> hasPrimMirror
        RenderTierPolicy.MATERIAL_WATER_LIT -> hasWaterLit
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> hasAvatarSkinSss
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> hasAvatarSkinSssMask
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> hasPrimLitExt
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> hasPrimLitExtMask
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> hasPrimLitExtBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS -> hasPrimLitExtBlend2Pass
        else -> true
    }
}.map { Materials.resolveCoreMaterialAssetName(it, deviceTier) }

internal fun selectSecondaryWarmupMaterialNamesImpl(
    deviceTier: DeviceTier,
    allowTwoPassBlend: Boolean,
    hasPrimLitRefract: Boolean,
    hasPrimLitRefractThin: Boolean,
    hasUnderwater: Boolean,
    hasGodRays: Boolean,
    hasPrimLitExtProbe: Boolean,
    hasPrimLitExtProbeMask: Boolean,
    hasPrimLitExtProbeBlend: Boolean,
    hasPrimLitExtProbeBlend2Pass: Boolean,
): List<String> = RenderTierPolicy.forTier(deviceTier).filterWarmupMaterialNames(
    materialNames = MaterialVariantWarmupCoordinator.SECONDARY_WARMUP_MATERIAL_NAMES,
    allowTwoPassBlend = allowTwoPassBlend,
).filter { name ->
    when (name) {
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> hasPrimLitRefract
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN -> hasPrimLitRefractThin
        "underwater" -> hasUnderwater
        RenderTierPolicy.MATERIAL_GOD_RAYS -> hasGodRays
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> hasPrimLitExtProbe
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> hasPrimLitExtProbeMask
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> hasPrimLitExtProbeBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS -> hasPrimLitExtProbeBlend2Pass
        else -> true
    }
}

internal fun Materials.retireDisabledOptionalMaterials(disabledNames: Set<String>) {
    if (RenderTierPolicy.MATERIAL_AURORA_SKY in disabledNames) {
        auroraSky?.let { retiredMaterials.add(it) }
        auroraSky = null
    }
    if (RenderTierPolicy.MATERIAL_GOD_RAYS in disabledNames) {
        godRays?.let { retiredMaterials.add(it) }
        godRays = null
    }
    if (RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER in disabledNames) {
        probeGgxPrefilter?.let { retiredMaterials.add(it) }
        probeGgxPrefilter = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_MIRROR in disabledNames) {
        primMirror?.let { retiredMaterials.add(it) }
        primMirror = null
    }
    if (RenderTierPolicy.MATERIAL_WATER_LIT in disabledNames) {
        waterLit?.let { retiredMaterials.add(it) }
        waterLit = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in disabledNames) {
        primBlend2Pass?.let { retiredMaterials.add(it) }
        primBlend2Pass = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in disabledNames) {
        primLitBlend?.let { retiredMaterials.add(it) }
        primLitBlend = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in disabledNames) {
        primLitBlend2Pass?.let { retiredMaterials.add(it) }
        primLitBlend2Pass = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT in disabledNames) {
        val _ = litInstances.evictWhere { it.useExtendedPbr }
        primLitExt?.let { retiredMaterials.add(it) }
        primLitExt = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK in disabledNames) {
        val _ = litMaskedInstances.evictWhere { it.useExtendedPbr }
        primLitExtMask?.let { retiredMaterials.add(it) }
        primLitExtMask = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND in disabledNames) {
        val _ = litBlendInstances.evictWhere { it.useExtendedPbr }
        primLitExtBlend?.let { retiredMaterials.add(it) }
        primLitExtBlend = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS in disabledNames) {
        val _ = litBlendInstances.evictWhere { it.useExtendedPbr && it.twoPassBlend }
        primLitExtBlend2Pass?.let { retiredMaterials.add(it) }
        primLitExtBlend2Pass = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS)
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE in disabledNames) {
        val _ = litInstances.evictWhere { it.useExtendedPbrProbe }
        primLitExtProbe?.let { retiredMaterials.add(it) }
        primLitExtProbe = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK in disabledNames) {
        val _ = litMaskedInstances.evictWhere { it.useExtendedPbrProbe }
        primLitExtProbeMask?.let { retiredMaterials.add(it) }
        primLitExtProbeMask = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND in disabledNames) {
        val _ = litBlendInstances.evictWhere { it.useExtendedPbrProbe }
        primLitExtProbeBlend?.let { retiredMaterials.add(it) }
        primLitExtProbeBlend = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS in disabledNames) {
        val _ = litBlendInstances.evictWhere { it.useExtendedPbrProbe && it.twoPassBlend }
        primLitExtProbeBlend2Pass?.let { retiredMaterials.add(it) }
        primLitExtProbeBlend2Pass = null
    }
    for (instancedName in resolveDisabledInstancedTintMaterialNames(disabledNames)) {
        retireInstancedTintMaterial(instancedName)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT in disabledNames) {
        primLitRefract?.let { retiredMaterials.add(it) }
        primLitRefract = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2)
    } else if (RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2 in disabledNames) {
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN in disabledNames) {
        primLitRefractThin?.let { retiredMaterials.add(it) }
        primLitRefractThin = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2)
    } else if (RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2 in disabledNames) {
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2)
    }
    if (RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS in disabledNames) {
        avatarSkinSss?.let { retiredMaterials.add(it) }
        avatarSkinSss = null
    }
    if (RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK in disabledNames) {
        avatarSkinSssMask?.let { retiredMaterials.add(it) }
        avatarSkinSssMask = null
    }
}

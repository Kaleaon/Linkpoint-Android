package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
        val targetTerrainName: String,
    )

    /**
     * Returns a [SwapPlan] when [targetTier] crosses the [currentUsesLowTier] boundary, or `null`
     * when the active core lit bundles already match [targetTier].
     */
    fun planSwap(
        currentUsesLowTier: Boolean,
        targetTier: DeviceTier,
    ): SwapPlan? {
        val nextUsesLowTier = Materials.usesLowTierLitMaterials(targetTier)
        if (nextUsesLowTier == currentUsesLowTier) return null
        val outgoingNames = if (currentUsesLowTier) {
            setOf(
                Materials.MATERIAL_PRIM_LIT_LOW,
                Materials.MATERIAL_PRIM_LIT_MASK_LOW,
                Materials.MATERIAL_TERRAIN_LOW,
            )
        } else {
            setOf(
                Materials.MATERIAL_PRIM_LIT,
                Materials.MATERIAL_PRIM_LIT_MASK,
                Materials.MATERIAL_TERRAIN,
            )
        }
        return SwapPlan(
            nextUsesLowTier = nextUsesLowTier,
            outgoingMaterialNames = outgoingNames,
            targetPrimLitName = Materials.resolvePrimLitMaterialName(targetTier),
            targetPrimLitMaskName = Materials.resolvePrimLitMaskMaterialName(targetTier),
            targetTerrainName = Materials.resolveTerrainMaterialName(targetTier),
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
        currentTerrain: M,
        cancelWarmups: (Set<String>) -> Unit,
        loadMaterial: (String) -> M,
        evictLitCaches: () -> Unit,
        retireMaterial: (M) -> Unit,
        onSwapped: (
            nextUsesLowTier: Boolean,
            nextGeneration: Int,
            nextPrimLit: M,
            nextPrimLitMask: M,
            nextTerrain: M,
        ) -> Unit,
    ): Boolean {
        val plan = planSwap(currentUsesLowTier = currentUsesLowTier, targetTier = targetTier) ?: return false
        cancelWarmups(plan.outgoingMaterialNames)
        val nextPrimLit = loadMaterial(plan.targetPrimLitName)
        val nextPrimLitMask = loadMaterial(plan.targetPrimLitMaskName)
        val nextTerrain = loadMaterial(plan.targetTerrainName)
        evictLitCaches()
        retireMaterial(currentPrimLit)
        retireMaterial(currentPrimLitMask)
        retireMaterial(currentTerrain)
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
 * Pure-Kotlin coordinator for background Filament `Material.compile(...)` shader variant warmups.
 *
 * Tracks scheduled and completed warmup counts thread-safely, targets only active scene variant
 * bits (directional lighting, dynamic lighting, shadow receiver, fog, plus skinning for
 * `prim_lit_skinned*` / `prim_unlit_skinned`), and guarantees that pending callbacks are removed
 * and late-firing native callbacks become no-ops once cancelled or disposed.
 */
internal class MaterialVariantWarmupCoordinator {
    private data class PendingEntry(
        val name: String,
        val runnable: Runnable,
        val cancelAction: (Runnable) -> Unit,
    )

    private val lock = Any()
    private val cancelled = AtomicBoolean(false)
    private val scheduledCounter = AtomicInteger(0)
    private val completedCounter = AtomicInteger(0)
    private val pendingEntries = ArrayList<PendingEntry>()

    val scheduledCount: Int get() = scheduledCounter.get()
    val completedCount: Int get() = completedCounter.get()
    val isCancelled: Boolean get() = cancelled.get()

    /**
     * Schedule a background variant compile for [name] with [variantMask].
     *
     * Returns `true` when [enqueueCompile] succeeded, or `false` if the coordinator is already
     * cancelled or [enqueueCompile] threw (e.g., material already destroyed).
     */
    fun schedule(
        name: String,
        variantMask: Int,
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
                    pendingEntries.remove(entry)
                } else {
                    false
                }
            }
            if (!removed || cancelled.get()) return@Runnable
            val completed = completedCounter.incrementAndGet()
            onCompleted?.invoke(completed, scheduledCounter.get())
        }
        val entry = PendingEntry(name, callback, cancelAction)
        entryRef[0] = entry
        synchronized(lock) {
            if (cancelled.get()) return false
            pendingEntries.add(entry)
        }
        val _ = scheduledCounter.incrementAndGet()
        return try {
            enqueueCompile(variantMask, callback)
            true
        } catch (e: IllegalStateException) {
            val _ = scheduledCounter.decrementAndGet()
            synchronized(lock) {
                val _ = pendingEntries.remove(entry)
            }
            onError?.invoke(name, e)
            false
        }
    }

    /**
     * Cancel pending warmup callbacks matching [names] without permanently disabling future
     * warmups on this coordinator (used when unloading disabled materials on tier downgrade).
     */
    fun cancelMaterials(names: Set<String>): Int {
        if (names.isEmpty()) return 0
        val matched = synchronized(lock) {
            if (pendingEntries.isEmpty()) {
                emptyList()
            } else {
                val removed = ArrayList<PendingEntry>()
                val it = pendingEntries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    if (entry.name in names) {
                        removed.add(entry)
                        it.remove()
                    }
                }
                removed
            }
        }
        for (entry in matched) {
            entry.cancelAction(entry.runnable)
        }
        return matched.size
    }

    /**
     * Cancel all pending warmup callbacks and mark the coordinator disposed so any late native
     * callback is ignored.
     */
    fun cancelAll() {
        cancelled.set(true)
        val snapshot = synchronized(lock) {
            if (pendingEntries.isEmpty()) {
                emptyList()
            } else {
                ArrayList(pendingEntries).also { pendingEntries.clear() }
            }
        }
        for (entry in snapshot) {
            entry.cancelAction(entry.runnable)
        }
    }

    companion object {
        /** Active non-skinned lit scene variant mask (directional + dynamic lighting, shadow receiver, fog). */
        val SCENE_VARIANT_MASK: Int =
            Material.UserVariantFilterBit.DIRECTIONAL_LIGHTING or
                Material.UserVariantFilterBit.DYNAMIC_LIGHTING or
                Material.UserVariantFilterBit.SHADOW_RECEIVER or
                Material.UserVariantFilterBit.FOG

        /** Active GPU-skinned lit scene variant mask (adds `SKINNING` to [SCENE_VARIANT_MASK]). */
        val SKINNED_SCENE_VARIANT_MASK: Int =
            SCENE_VARIANT_MASK or Material.UserVariantFilterBit.SKINNING

        /** Unlit sky-dome / self-scattering material variant mask (base variant only: no lighting, shadow, or fog). */
        const val UNLIT_BASE_VARIANT_MASK: Int = 0

        /** Unlit non-skinned world material variant mask (opt-in Filament fog only). */
        val UNLIT_FOG_VARIANT_MASK: Int = Material.UserVariantFilterBit.FOG

        /** Unlit GPU-skinned prim variant mask (opt-in Filament fog + GPU skinning). */
        val UNLIT_SKINNED_VARIANT_MASK: Int =
            Material.UserVariantFilterBit.FOG or Material.UserVariantFilterBit.SKINNING

        /** Core materials warmed immediately after `Materials` builds their `.filamat` payloads. */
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
            "prim_mirror",
        )

        /**
         * Return the targeted Filament variant mask for [name], matching its `shadingModel`,
         * skinning support, fog participation, and active [ssrEnabled] / [vsmEnabled] settings.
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
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
                RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
                -> SKINNED_SCENE_VARIANT_MASK or ssrBit or vsmBit

                "prim_lit_low",
                "prim_lit_mask_low",
                -> SKINNED_SCENE_VARIANT_MASK or vsmBit

                "terrain",
                "prim_mirror",
                "water_lit",
                -> SCENE_VARIANT_MASK or ssrBit or vsmBit

                "terrain_low",
                -> SCENE_VARIANT_MASK or vsmBit

                "prim",
                "prim_mask",
                "prim_blend",
                "prim_blend_2pass",
                "avatar_silhouette",
                // Unlit mesh paths may cast shadows even though they do not receive lighting.
                // VSM includes the moments-depth permutation needed by Filament's shadow pass.
                -> UNLIT_SKINNED_VARIANT_MASK or vsmBit

                "sky",
                "clouds",
                "stars",
                "aurora_sky",
                "god_rays",
                "underwater",
                "probe_ggx_prefilter",
                -> UNLIT_BASE_VARIANT_MASK

                "water",
                "weather_precip",
                "beacon",
                "particle",
                "particle_add",
                "particle_multiply",
                "particle_screen",
                "flat",
                -> UNLIT_FOG_VARIANT_MASK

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

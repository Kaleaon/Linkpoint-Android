package app.linkpoint.viewer.world

import android.os.Handler
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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

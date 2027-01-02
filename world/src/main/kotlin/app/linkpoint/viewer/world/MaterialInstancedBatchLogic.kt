package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.MaterialInstance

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

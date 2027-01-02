package app.linkpoint.viewer.world

import app.linkpoint.core.scene.SpotProjector
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import java.util.Collections
import java.util.IdentityHashMap

internal fun Materials.localBoxProbeCapsFor(mat: Material): LocalBoxProbeBindingLogic.BoxProbeParamCaps = localBoxProbeCapsCache.getOrPut(mat) {
    LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { name -> mat.hasParameter(name) }
}

/**
 * Bind or unbind the active oriented box reflection probe cubemap and volume parameters.
 * Active bindings update only active cached lit prim [MaterialInstance]s (skipping retired
 * pools), while passing `probeTexture = null`, `uniforms = null`, or `weight <= 0` resets
 * `uLocalProbeWeight` to `0f` and rebinds `uLocalProbeMap` back to [whiteCubemap] across both
 * active and retired pools so deferred destruction never leaves dangling sampler handles.
 */
internal fun Materials.bindLocalBoxProbe(
    probeTexture: Texture?,
    uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
) = bindLocalBoxProbeImpl(probeTexture, uniforms)

/**
 * Zero-allocation scalar-input per-probe bucket binding that checks transform,
 * scale, mip level, intensity, weight, texture identity, and optional 12-float 2-band diffuse
 * SH before building [LocalBoxProbeBindingLogic.BoxProbeUniforms] or [Vec3] axis objects.
 */
internal fun Materials.bindLocalBoxProbeBucketFromTransform(
    probeLocalId: Long,
    probeTexture: Texture?,
    centerX: Float,
    centerY: Float,
    centerZ: Float,
    rotX: Float,
    rotY: Float,
    rotZ: Float,
    rotW: Float,
    halfExtentX: Float,
    halfExtentY: Float,
    halfExtentZ: Float,
    maxMipLevel: Float,
    iblIntensity: Float,
    weight: Float,
    isSphere: Boolean = false,
    useNativeIbl: Boolean = false,
    diffuseSh12: FloatArray? = null,
) = bindLocalBoxProbeBucketFromTransformImpl(
    probeLocalId,
    probeTexture,
    centerX,
    centerY,
    centerZ,
    rotX,
    rotY,
    rotZ,
    rotW,
    halfExtentX,
    halfExtentY,
    halfExtentZ,
    maxMipLevel,
    iblIntensity,
    weight,
    isSphere,
    useNativeIbl,
    diffuseSh12,
)

/**
 * Unbind any previously bound per-probe buckets whose `localId` is no longer in
 * [activeProbeIds], resetting only those stale buckets back to [whiteCubemap] and weight `0f`.
 */
internal fun Materials.unbindInactiveLocalBoxProbes(activeProbeIds: Set<Long>) {
    val _ = localBoxProbeBuckets.unbindInactiveProbes(
        activeProbeIds = activeProbeIds,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
    )
}

internal fun Materials.unbindLocalBoxProbeIfBoundImpl() {
    if (!localBoxProbeState.hasBoundProbe && !localBoxProbeBuckets.hasAnyBoundProbe()) return
    unbindLocalBoxProbeToWhiteCubemap()
}

internal fun Materials.shadowParamCapsFor(mat: Material): ProjectorShadowBindingLogic.ShadowParamCaps = shadowParamCapsCache.getOrPut(mat) {
    ProjectorShadowBindingLogic.ShadowParamCaps.resolve { name -> mat.hasParameter(name) }
}

internal fun Materials.mirrorParamCapsFor(mat: Material): MirrorBindingLogic.MirrorParamCaps = mirrorParamCapsCache.getOrPut(mat) {
    MirrorBindingLogic.MirrorParamCaps.resolve { name -> mat.hasParameter(name) }
}

internal fun Materials.iblDiffuseShCapsFor(mat: Material): IblDiffuseShBindingLogic.IblDiffuseShParamCaps = iblDiffuseShCapsCache.getOrPut(mat) {
    IblDiffuseShBindingLogic.IblDiffuseShParamCaps.resolve { name -> mat.hasParameter(name) }
}

internal fun Materials.applyIblDiffuseShToInstance(
    mi: MaterialInstance,
    coeffs: FloatArray = iblDiffuseShState.coeffs,
) {
    val caps = iblDiffuseShCapsFor(mi.material)
    IblDiffuseShBindingLogic.applyIblDiffuseShParams(
        coeffs = coeffs,
        caps = caps,
        setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
    )
}

internal fun Materials.reprojectImpl(
    projectors: List<SpotProjector>,
    textures: List<Texture?>,
    requiresShaderSrgbDecode: List<Boolean>,
) {
    reprojectInternal(
        projector0 = projectors.getOrNull(0),
        texture0 = textures.getOrNull(0),
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode.getOrNull(0) ?: false,
        projector1 = projectors.getOrNull(1),
        texture1 = textures.getOrNull(1),
        requiresShaderSrgbDecode1 = requiresShaderSrgbDecode.getOrNull(1) ?: false,
        updateShadow = false,
        shadowTexture = null,
        lightSpaceMatrix0 = null,
        lightSpaceMatrix1 = null,
        activeSlotCount = 0,
        atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
    )
}

internal fun Materials.reprojectImpl2(
    projector: SpotProjector?,
    texture: Texture?,
    requiresShaderSrgbDecode: Boolean,
) {
    reprojectInternal(
        projector0 = projector,
        texture0 = texture,
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode,
        projector1 = null,
        texture1 = null,
        requiresShaderSrgbDecode1 = false,
        updateShadow = false,
        shadowTexture = null,
        lightSpaceMatrix0 = null,
        lightSpaceMatrix1 = null,
        activeSlotCount = 0,
        atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
    )
}

internal fun Materials.reprojectImpl3(
    projector: SpotProjector?,
    texture: Texture?,
    shadowTexture: Texture?,
    lightSpaceMatrix: FloatArray?,
    requiresShaderSrgbDecode: Boolean,
) {
    reprojectInternal(
        projector0 = projector,
        texture0 = texture,
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode,
        projector1 = null,
        texture1 = null,
        requiresShaderSrgbDecode1 = false,
        updateShadow = true,
        shadowTexture = shadowTexture,
        lightSpaceMatrix0 = lightSpaceMatrix,
        lightSpaceMatrix1 = null,
        activeSlotCount = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
        atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
    )
}

internal fun Materials.reprojectInternal(
    projector0: SpotProjector?,
    texture0: Texture?,
    requiresShaderSrgbDecode0: Boolean = false,
    projector1: SpotProjector? = null,
    texture1: Texture? = null,
    requiresShaderSrgbDecode1: Boolean = false,
    updateShadow: Boolean,
    shadowTexture: Texture?,
    lightSpaceMatrix0: FloatArray?,
    lightSpaceMatrix1: FloatArray? = null,
    activeSlotCount: Int = 0,
    atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
) {
    val validTexture0 = validBindableTexture(texture0)
    val validTexture1 = validBindableTexture(texture1)
    val validShadow = if (updateShadow) {
        validBindableTexture(shadowTexture)
    } else {
        null
    }
    val action = projectorState.updateProjectors(
        projector0 = projector0,
        validTexture0 = validTexture0,
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode0,
        projector1 = projector1,
        validTexture1 = validTexture1,
        requiresShaderSrgbDecode1 = requiresShaderSrgbDecode1,
        updateShadow = updateShadow,
        validShadowTexture = validShadow,
        lightSpaceMatrix0 = lightSpaceMatrix0,
        lightSpaceMatrix1 = lightSpaceMatrix1,
        activeSlotCount = activeSlotCount,
        atlasSlotSize = atlasSlotSize,
        isTextureValid = { tex -> validBindableTexture(tex) != null },
    )
    when (action) {
        ProjectorUniformState.ReprojectAction.NONE -> return

        ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY -> {
            val boundProjector0 = projectorState.lastAppliedProjector
            val boundTexture0 = projectorState.currentProjectorTexture
            val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
            val boundProjector1 = projectorState.lastAppliedProjector1
            val boundTexture1 = projectorState.currentProjectorTexture1
            val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
            forEachActiveLitAndMaskedInstance { mi ->
                applyProjectorToInstance(
                    mi = mi,
                    projector = boundProjector0,
                    texture = boundTexture0,
                    projector1 = boundProjector1,
                    texture1 = boundTexture1,
                    applyShadow = false,
                    requiresShaderSrgbDecode = boundSrgb0,
                    requiresShaderSrgbDecode1 = boundSrgb1,
                )
            }
        }

        ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_AND_SHADOW -> {
            val boundProjector0 = projectorState.lastAppliedProjector
            val boundTexture0 = projectorState.currentProjectorTexture
            val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
            val boundProjector1 = projectorState.lastAppliedProjector1
            val boundTexture1 = projectorState.currentProjectorTexture1
            val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
            val boundShadow = projectorState.currentProjectorShadowTexture
            val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
            val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
            val boundSlots = projectorState.currentShadowActiveSlotCount
            val boundSlotSize = projectorState.currentShadowAtlasSlotSize
            val shadowDelta = projectorState.lastShadowDelta
            val disableShadowInline = boundShadow == null && shadowDelta.hasChanges
            if (disableShadowInline) {
                projectorShadowScope.clear()
            }
            forEachActiveLitAndMaskedInstance { mi ->
                applyProjectorToInstance(
                    mi = mi,
                    projector = boundProjector0,
                    texture = boundTexture0,
                    projector1 = boundProjector1,
                    texture1 = boundTexture1,
                    shadowTexture = null,
                    lightSpaceMatrix = null,
                    applyShadow = disableShadowInline,
                    shadowDelta = shadowDelta,
                    requiresShaderSrgbDecode = boundSrgb0,
                    requiresShaderSrgbDecode1 = boundSrgb1,
                )
            }
            if (disableShadowInline) {
                forEachRetiredLitPrimInstance { mi ->
                    if (safeMaterialNativeObject(mi) != 0L) {
                        applyProjectorShadowToInstance(
                            mi = mi,
                            shadowTexture = null,
                            lightSpaceMatrix = null,
                            delta = ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE,
                        )
                    }
                }
            }
            if (boundShadow != null && shadowDelta.hasChanges) {
                val _ = projectorShadowScope.onActiveShadowUpdated(
                    scopedActiveInstances = activeLitAndMaskedIterable(),
                    delta = shadowDelta,
                    isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                    isActivePoolInstance = ::isActiveLitPoolInstance,
                    applyShadow = { mi, instDelta ->
                        applyProjectorShadowToInstance(
                            mi = mi,
                            shadowTexture = boundShadow,
                            lightSpaceMatrix = boundMatrix0,
                            delta = instDelta,
                            lightSpaceMatrix1 = boundMatrix1,
                            activeSlotCount = boundSlots,
                            atlasSlotSize = boundSlotSize,
                        )
                    },
                    applyDisable = { mi ->
                        applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
                    },
                )
            }
        }

        ProjectorUniformState.ReprojectAction.APPLY_SHADOW_ONLY -> {
            val boundShadow = projectorState.currentProjectorShadowTexture
            val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
            val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
            val boundSlots = projectorState.currentShadowActiveSlotCount
            val boundSlotSize = projectorState.currentShadowAtlasSlotSize
            val shadowDelta = projectorState.lastShadowDelta
            if (!shadowDelta.hasChanges) return
            if (boundShadow == null) {
                val _ = projectorShadowScope.unbindAllIncludingRetired(
                    activeInstances = activeLitAndMaskedIterable(),
                    retiredInstances = retiredLitIterable(),
                    isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                    applyDisable = { mi ->
                        applyProjectorShadowToInstance(mi, null, null, shadowDelta)
                    },
                )
            } else {
                val _ = projectorShadowScope.onActiveShadowUpdated(
                    scopedActiveInstances = activeLitAndMaskedIterable(),
                    delta = shadowDelta,
                    isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                    isActivePoolInstance = ::isActiveLitPoolInstance,
                    applyShadow = { mi, instDelta ->
                        applyProjectorShadowToInstance(
                            mi = mi,
                            shadowTexture = boundShadow,
                            lightSpaceMatrix = boundMatrix0,
                            delta = instDelta,
                            lightSpaceMatrix1 = boundMatrix1,
                            activeSlotCount = boundSlots,
                            atlasSlotSize = boundSlotSize,
                        )
                    },
                    applyDisable = { mi ->
                        applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
                    },
                )
            }
        }
    }
}

internal fun Materials.bindProjectorShadowMapImpl(
    shadowTexture: Texture?,
    lightSpaceMatrix: FloatArray?,
    lightSpaceMatrix1: FloatArray?,
    activeSlotCount: Int,
    atlasSlotSize: Int,
    scopedNativeHandles: Set<Long>?,
) {
    val validShadow = validBindableTexture(shadowTexture)
    val delta = projectorState.updateShadowMapDelta(
        validShadowTexture = validShadow,
        lightSpaceMatrix = lightSpaceMatrix,
        lightSpaceMatrix1 = lightSpaceMatrix1,
        activeSlotCount = activeSlotCount,
        atlasSlotSize = atlasSlotSize,
    )
    if (!delta.hasChanges) return
    val boundShadow = projectorState.currentProjectorShadowTexture
    val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
    val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
    val boundSlots = projectorState.currentShadowActiveSlotCount
    val boundSlotSize = projectorState.currentShadowAtlasSlotSize
    if (boundShadow == null) {
        val _ = projectorShadowScope.unbindAllIncludingRetired(
            activeInstances = activeLitAndMaskedIterable(),
            retiredInstances = retiredLitIterable(),
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyDisable = { mi ->
                applyProjectorShadowToInstance(mi, null, null, delta)
            },
        )
    } else {
        val _ = projectorShadowScope.onActiveShadowUpdated(
            scopedActiveInstances = activeLitAndMaskedIterable(),
            delta = delta,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            isActivePoolInstance = ::isActiveLitPoolInstance,
            isInScope = { mi -> scopedNativeHandles == null || safeMaterialNativeObject(mi) in scopedNativeHandles },
            applyShadow = { mi, instDelta ->
                applyProjectorShadowToInstance(
                    mi = mi,
                    shadowTexture = boundShadow,
                    lightSpaceMatrix = boundMatrix0,
                    delta = instDelta,
                    lightSpaceMatrix1 = boundMatrix1,
                    activeSlotCount = boundSlots,
                    atlasSlotSize = boundSlotSize,
                )
            },
            applyDisable = { mi ->
                applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
            },
        )
    }
}

internal fun Materials.syncScopedProjectorShadowInstancesImpl(scopedNativeHandles: Set<Long>) {
    if (!projectorState.hasBoundShadow || scopedNativeHandles.isEmpty()) return
    val boundShadow = projectorState.currentProjectorShadowTexture ?: return
    val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull() ?: return
    val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
    val boundSlots = projectorState.currentShadowActiveSlotCount
    val boundSlotSize = projectorState.currentShadowAtlasSlotSize
    val _ = projectorShadowScope.syncNewlyEntered(
        scopedActiveInstances = activeLitAndMaskedIterable(),
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        isActivePoolInstance = ::isActiveLitPoolInstance,
        isInScope = { mi -> safeMaterialNativeObject(mi) in scopedNativeHandles },
        applyFullSync = { mi ->
            applyProjectorShadowToInstance(
                mi = mi,
                shadowTexture = boundShadow,
                lightSpaceMatrix = boundMatrix0,
                delta = ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC,
                lightSpaceMatrix1 = boundMatrix1,
                activeSlotCount = boundSlots,
                atlasSlotSize = boundSlotSize,
            )
        },
    )
}

internal fun Materials.applyLocalBoxProbeToInstance(
    mi: MaterialInstance,
    probeTexture: Texture?,
    uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    delta: LocalBoxProbeBindingLogic.BoxProbeUpdateDelta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
    diffuseSh12: FloatArray? = null,
) {
    val caps = localBoxProbeCapsFor(mi.material)
    LocalBoxProbeBindingLogic.applyBoxProbeParams(
        probeTexture = probeTexture,
        fallbackCubemap = whiteCubemap,
        uniforms = uniforms,
        caps = caps,
        delta = delta,
        setFloat = { name, value -> mi.setParameter(name, value) },
        setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
        setCubemap = { name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
    )
    if (delta.writeDiffuseSh) {
        val coeffs = diffuseSh12 ?: if (iblDiffuseShState.ready) iblDiffuseShState.coeffs else null
        if (coeffs != null) {
            applyIblDiffuseShToInstance(mi, coeffs)
        }
    }
}

internal fun Materials.bindLocalBoxProbeImpl(
    probeTexture: Texture?,
    uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
) {
    if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
        val _ = localBoxProbeState.clear()
        return
    }
    val validTex = validBindableTexture(probeTexture)
    val delta = localBoxProbeState.update(validTex, uniforms)
    if (!delta.hasChanges) return
    val boundTex = localBoxProbeState.currentTexture
    val boundUniforms = localBoxProbeState.currentUniforms
    val _ = LocalBoxProbeBindingLogic.dispatchBoxProbeUpdate(
        delta = delta,
        forEachActive = { action -> forEachActiveLitPrimInstance(action) },
        forEachRetired = { action -> forEachRetiredLitPrimInstance(action) },
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        applyToInstance = { mi -> applyLocalBoxProbeToInstance(mi, boundTex, boundUniforms, delta) },
    )
}

internal fun Materials.bindLocalBoxProbeBucketFromTransformImpl(
    probeLocalId: Long,
    probeTexture: Texture?,
    centerX: Float,
    centerY: Float,
    centerZ: Float,
    rotX: Float,
    rotY: Float,
    rotZ: Float,
    rotW: Float,
    halfExtentX: Float,
    halfExtentY: Float,
    halfExtentZ: Float,
    maxMipLevel: Float,
    iblIntensity: Float,
    weight: Float,
    isSphere: Boolean = false,
    useNativeIbl: Boolean = false,
    diffuseSh12: FloatArray? = null,
) {
    if (probeLocalId == 0L) return
    if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
        val _ = localBoxProbeBuckets.updateProbe(
            probeLocalId = probeLocalId,
            texture = null,
            uniforms = null,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
        )
        return
    }
    val validTex = validBindableTexture(probeTexture)
    val _ = localBoxProbeBuckets.updateProbeFromTransform(
        probeLocalId = probeLocalId,
        texture = validTex,
        centerX = centerX,
        centerY = centerY,
        centerZ = centerZ,
        rotX = rotX,
        rotY = rotY,
        rotZ = rotZ,
        rotW = rotW,
        halfExtentX = halfExtentX,
        halfExtentY = halfExtentY,
        halfExtentZ = halfExtentZ,
        maxMipLevel = maxMipLevel,
        iblIntensity = iblIntensity,
        weight = weight,
        isSphere = isSphere,
        useNativeIbl = useNativeIbl,
        diffuseSh12 = diffuseSh12,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        applyToInstance = { mi, tex, uni, delta ->
            applyLocalBoxProbeToInstance(
                mi = mi,
                probeTexture = tex,
                uniforms = uni,
                delta = delta,
                diffuseSh12 = localBoxProbeBuckets.currentDiffuseSh(probeLocalId),
            )
        },
    )
}

internal fun Materials.unbindLocalBoxProbeToWhiteCubemapImpl() {
    val hadDiffuseSh = localBoxProbeState.hasBoundDiffuseSh || localBoxProbeBuckets.hasAnyBoundDiffuseSh()
    val _ = localBoxProbeState.clear()
    localBoxProbeBuckets.clearStates()
    val _ = LocalBoxProbeBindingLogic.unbindAllInstancesToFallback(
        activeInstances = sequence {
            yieldAll(litInstances.values)
            yieldAll(litMaskedInstances.values)
            yieldAll(litBlendInstances.values)
            yieldAll(litRefractInstances.values)
            yieldAll(litRefractThinInstances.values)
            yieldAll(avatarSkinSssInstances.values)
            yieldAll(avatarSkinSssMaskInstances.values)
            yieldAll(staticBatchLitInstances)
        }.asIterable(),
        retiredInstances = sequence {
            yieldAll(retiredLitInstances)
            yieldAll(retiredLitMaskedInstances)
            yieldAll(retiredLitBlendInstances)
            yieldAll(retiredLitRefractInstances)
            yieldAll(retiredLitRefractThinInstances)
            yieldAll(retiredAvatarSkinSssInstances)
            yieldAll(retiredAvatarSkinSssMaskInstances)
        }.asIterable(),
        fallbackCubemap = whiteCubemap,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        capsFor = { localBoxProbeCapsFor(it.material) },
        setFloat = { mi, name, value -> mi.setParameter(name, value) },
        setCubemap = { mi, name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
        onRestoreDiffuseSh = { mi ->
            if (hadDiffuseSh && iblDiffuseShState.ready) {
                applyIblDiffuseShToInstance(mi)
            }
        },
    )
}

internal fun Materials.unbindLocalBoxProbeIfRetiringImpl(retiringTextures: Collection<Texture>) {
    if (retiringTextures.isEmpty()) return
    if (localBoxProbeState.referencesAny(retiringTextures)) {
        unbindLocalBoxProbeToWhiteCubemap()
        return
    }
    val _ = LocalBoxProbeBindingLogic.unbindRetiringProbeInstances(
        retiringTextures = retiringTextures,
        bucketCoordinator = localBoxProbeBuckets,
        forEachRetired = { action ->
            forEachRetiredLitPrimInstance(action)
            for (mi in staticBatchLitInstances) {
                action(mi)
            }
        },
        fallbackCubemap = whiteCubemap,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        capsFor = { localBoxProbeCapsFor(it.material) },
        setFloat = { mi, name, value -> mi.setParameter(name, value) },
        setCubemap = { mi, name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
        onRestoreDiffuseSh = { mi ->
            if (iblDiffuseShState.ready) {
                applyIblDiffuseShToInstance(mi)
            }
        },
    )
}

internal fun Materials.applyProjectorShadowToInstance(
    mi: MaterialInstance,
    shadowTexture: Texture?,
    lightSpaceMatrix: FloatArray?,
    delta: ProjectorShadowBindingLogic.ShadowUpdateDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.INITIALIZE,
    lightSpaceMatrix1: FloatArray? = null,
    activeSlotCount: Int = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
    atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
) {
    if (!delta.hasChanges) return
    val caps = shadowParamCapsFor(mi.material)
    ProjectorShadowBindingLogic.applyShadowParams(
        shadowTexture = shadowTexture,
        fallbackTexture = white,
        lightSpaceMatrix = lightSpaceMatrix,
        caps = caps,
        delta = delta,
        lightSpaceMatrix1 = lightSpaceMatrix1,
        activeSlotCount = activeSlotCount,
        atlasSlotSize = atlasSlotSize,
        setFloat = { name, value -> mi.setParameter(name, value) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
        setMat4 = { name, matrix -> mi.setParameter(name, MaterialInstance.FloatElement.MAT4, matrix, 0, 1) },
        setTexture = { name, tex -> mi.setParameter(name, tex, shadowMapSampler) },
    )
}

internal fun Materials.applyMirrorToInstance(
    mi: MaterialInstance,
    mirrorTexture: Texture?,
    mirrorMatrix: FloatArray?,
    strength: Float,
    maxLod: Float = 0f,
) {
    val caps = mirrorParamCapsFor(mi.material)
    val mirrorSampler = if (mirrorTexture != null && maxLod > 0f) {
        cubemapClampSampler
    } else {
        clampLinearSampler
    }
    MirrorBindingLogic.applyMirrorParams(
        mirrorTexture = mirrorTexture,
        fallbackTexture = white,
        mirrorMatrix = mirrorMatrix,
        strength = strength,
        caps = caps,
        setFloat = { name, value -> mi.setParameter(name, value) },
        setMat4 = { name, matrix -> mi.setParameter(name, MaterialInstance.FloatElement.MAT4, matrix, 0, 1) },
        setTexture = { name, tex -> mi.setParameter(name, tex, mirrorSampler) },
        maxLod = maxLod,
    )
}

internal fun Materials.applyProjectorToInstance(
    mi: MaterialInstance,
    projector: SpotProjector?,
    texture: Texture?,
    projector1: SpotProjector? = null,
    texture1: Texture? = null,
    shadowTexture: Texture? = null,
    lightSpaceMatrix: FloatArray? = null,
    lightSpaceMatrix1: FloatArray? = null,
    activeShadowSlotCount: Int = 0,
    atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
    applyShadow: Boolean = true,
    shadowDelta: ProjectorShadowBindingLogic.ShadowUpdateDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC,
    requiresShaderSrgbDecode: Boolean = false,
    requiresShaderSrgbDecode1: Boolean = false,
) {
    val mat = mi.material
    val caps = projectorParamCapsFor(mat)
    if (!caps.hasProjector) return
    if (projector == null || texture == null) {
        mi.setParameter("uUseProjector", 0f)
        if (caps.hasProjMap) {
            mi.setParameter("uProjMap", white, sampler)
        }
        if (caps.hasProjUvRect) {
            mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
            mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
        }
        mi.setParameter("uUseProjector1", 0f)
        if (applyShadow) {
            applyProjectorShadowToInstance(mi, null, null, shadowDelta)
        }
        return
    }
    val atlasPlan = projectorGoboAtlas.resolvePlan(
        hasProjector0 = true,
        tex0 = texture,
        srgb0 = requiresShaderSrgbDecode,
        hasProjector1 = projector1 != null && texture1 != null,
        tex1 = texture1,
        srgb1 = requiresShaderSrgbDecode1,
    )
    mi.setParameter("uUseProjector", if (caps.hasProjMap) atlasPlan.useFlag0 else 3f)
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
    mi.setParameter("uProjLod", ProjectorGoboAtlas.effectiveProjLod(projector.projLod, atlasPlan.maxLodCap0))
    mi.setParameter("uProjColor", projector.colorR, projector.colorG, projector.colorB)
    mi.setParameter("uProjFalloff", projector.falloff)
    mi.setParameter("uProjSize", projector.size)
    mi.setParameter("uProjCenter", projector.center.x, projector.center.y, projector.center.z)
    if (caps.hasProjMap) {
        val projTex = atlasPlan.boundTexture ?: white
        val projSampler = if (atlasPlan.usesAtlas) cubemapClampSampler else sampler
        mi.setParameter("uProjMap", projTex, projSampler)
    }
    if (caps.hasProjUvRect) {
        val r0 = atlasPlan.uvRect0
        val r1 = atlasPlan.uvRect1
        mi.setParameter("uProjUvRect0", r0.uMin, r0.vMin, r0.uMax, r0.vMax)
        mi.setParameter("uProjUvRect1", r1.uMin, r1.vMin, r1.uMax, r1.vMax)
    }

    if (projector1 == null || texture1 == null) {
        mi.setParameter("uUseProjector1", 0f)
    } else {
        mi.setParameter("uUseProjector1", if (caps.hasProjMap) atlasPlan.useFlag1 else 3f)
        mi.setParameter("uProjOrigin1", projector1.origin.x, projector1.origin.y, projector1.origin.z)
        mi.setParameter("uProjAxis1", projector1.axis.x, projector1.axis.y, projector1.axis.z)
        mi.setParameter("uProjRight1", projector1.right.x, projector1.right.y, projector1.right.z)
        mi.setParameter("uProjUp1", projector1.up.x, projector1.up.y, projector1.up.z)
        mi.setParameter("uProjTanHalfFov1", projector1.tanHalfFov)
        mi.setParameter("uProjAspect1", projector1.aspect)
        mi.setParameter("uProjNear1", projector1.near)
        mi.setParameter("uProjRange1", projector1.range)
        mi.setParameter("uProjFocus1", projector1.focus)
        mi.setParameter("uProjAmbiance1", projector1.ambiance)
        mi.setParameter("uProjLod1", ProjectorGoboAtlas.effectiveProjLod(projector1.projLod, atlasPlan.maxLodCap1))
        mi.setParameter("uProjColor1", projector1.colorR, projector1.colorG, projector1.colorB)
        mi.setParameter("uProjFalloff1", projector1.falloff)
        mi.setParameter("uProjSize1", projector1.size)
        mi.setParameter("uProjCenter1", projector1.center.x, projector1.center.y, projector1.center.z)
    }
    if (applyShadow) {
        applyProjectorShadowToInstance(
            mi = mi,
            shadowTexture = shadowTexture,
            lightSpaceMatrix = lightSpaceMatrix,
            delta = shadowDelta,
            lightSpaceMatrix1 = lightSpaceMatrix1,
            activeSlotCount = activeShadowSlotCount,
            atlasSlotSize = atlasSlotSize,
        )
    }
}

internal fun Materials.reamblitImpl(grey: Float, lightDir: FloatArray, weight: Float) {
    if (lastAmblitReady &&
        kotlin.math.abs(lastAmblitGrey - grey) < 1e-4f &&
        kotlin.math.abs(lastAmblitDir[0] - lightDir[0]) < 1e-4f &&
        kotlin.math.abs(lastAmblitDir[1] - lightDir[1]) < 1e-4f &&
        kotlin.math.abs(lastAmblitDir[2] - lightDir[2]) < 1e-4f &&
        kotlin.math.abs(lastAmblitWeight - weight) < 1e-4f
    ) {
        return
    }
    lastAmblitReady = true
    lastAmblitGrey = grey
    lastAmblitDir[0] = lightDir[0]
    lastAmblitDir[1] = lightDir[1]
    lastAmblitDir[2] = lightDir[2]
    lastAmblitWeight = weight
    forEachActiveLitAndMaskedInstance { mi ->
        mi.setParameter("uAmblitGrey", grey)
        mi.setParameter("uAmblitLightDir", lightDir[0], lightDir[1], lightDir[2])
        mi.setParameter("uAmblitWeight", weight)
    }
}

internal fun Materials.rebindIblDiffuseShImpl(sh12: FloatArray) {
    val _ = IblDiffuseShBindingLogic.broadcastGlobalDiffuseSh(
        sh12 = sh12,
        globalState = iblDiffuseShState,
        forEachActiveLitPrim = { action -> forEachActiveLitPrimInstance(action) },
        forEachMirror = { action ->
            for (mi in mirrorInstances.values) {
                action(mi)
            }
        },
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        hasPerProbeDiffuseSh = { mi -> localBoxProbeBuckets.hasBoundDiffuseShForInstance(mi) },
        applyGlobalToInstance = { mi -> applyIblDiffuseShToInstance(mi) },
    )
}

internal fun Materials.createAvatarSilhouetteInstanceImpl(
    revealHeight: Float,
    lightweightMode: Boolean,
    normalOffset: Float,
    pulsePhase: Float,
): MaterialInstance? {
    val mat = avatarSilhouette ?: return null
    val mi = mat.createInstance()
    updateAvatarSilhouetteInstance(
        mi = mi,
        revealHeight = revealHeight,
        lightweightMode = lightweightMode,
        normalOffset = normalOffset,
        pulsePhase = pulsePhase,
    )
    return mi
}

internal fun Materials.updateAvatarSilhouetteInstanceImpl(
    mi: MaterialInstance,
    revealHeight: Float,
    lightweightMode: Boolean,
    normalOffset: Float,
    pulsePhase: Float,
) {
    if (destroyed || safeMaterialNativeObject(mi) == 0L) return
    val mat = mi.material
    val caps = silhouetteParamCapsCache.getOrPut(mat) {
        AvatarSilhouetteBindingLogic.SilhouetteParamCaps.resolve { name -> mat.hasParameter(name) }
    }
    AvatarSilhouetteBindingLogic.applySilhouetteParams(
        caps = caps,
        revealHeight = revealHeight,
        lightweightMode = lightweightMode,
        normalOffset = normalOffset,
        pulsePhase = pulsePhase,
        setFloat = { name, v -> mi.setParameter(name, v) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
    )
}

internal fun Materials.destroyImpl() {
    destroyed = true
    activeWarmupSettings = null
    cancelPendingWarmups()
    terrainInstances.clear()
    unlitTerrainInstances.clear()
    TextureBindingIndexLogic.clear(textureBindings, instanceTextures)
    projectorState.clear()
    projectorGoboAtlas.clear()
    projectorShadowScope.clear()
    projectorParamCapsCache.clear()
    shadowParamCapsCache.clear()
    val allInstances = Collections.newSetFromMap(IdentityHashMap<MaterialInstance, Boolean>())
    allInstances.addAll(instances.values)
    allInstances.addAll(litInstances.values)
    allInstances.addAll(litMaskedInstances.values)
    allInstances.addAll(litBlendInstances.values)
    allInstances.addAll(litRefractInstances.values)
    allInstances.addAll(litRefractThinInstances.values)
    allInstances.addAll(avatarSkinSssInstances.values)
    allInstances.addAll(avatarSkinSssMaskInstances.values)
    allInstances.addAll(mirrorInstances.values)
    allInstances.addAll(retiredInstances)
    for (mi in allInstances) {
        if (safeMaterialNativeObject(mi) != 0L) {
            engine.destroyMaterialInstance(mi)
        }
    }
    instances.clear()
    litInstances.clear()
    litMaskedInstances.clear()
    litBlendInstances.clear()
    litRefractInstances.clear()
    litRefractThinInstances.clear()
    avatarSkinSssInstances.clear()
    avatarSkinSssMaskInstances.clear()
    mirrorInstances.clear()
    retiredInstances.clear()
    retiredLitInstances.clear()
    retiredLitMaskedInstances.clear()
    retiredLitBlendInstances.clear()
    retiredLitRefractInstances.clear()
    retiredLitRefractThinInstances.clear()
    retiredAvatarSkinSssInstances.clear()
    retiredAvatarSkinSssMaskInstances.clear()
    retiredUnlitInstances.clear()
    retiredMirrorInstances.clear()
    retiredTerrainInstances.clear()
    staticBatchLitInstances.clear()
    staticBatchUnlitInstances.clear()
    particleInstances.clear()
    aerialFogOnlyInstances.clear()
    localBoxProbeBuckets.clearAll()
    mirrorParamCapsCache.clear()
    underwaterCausticsCapsCache.clear()
    mirrorBindingState.clear()
    silhouetteParamCapsCache.clear()
    engine.destroyTexture(white)
    engine.destroyTexture(whiteCubemap)
    for (m in collectLoadedCoreMaterialsForDestroy(prim, primMask, primBlend, primLit, primLitMask, flat, worldCoreMaterials?.all())) {
        engine.destroyMaterial(m)
    }
    val optionalAndRetired: MutableSet<Material> = Collections.newSetFromMap(IdentityHashMap())
    primBlend2Pass?.let { optionalAndRetired.add(it) }
    primLitBlend?.let { optionalAndRetired.add(it) }
    primLitBlend2Pass?.let { optionalAndRetired.add(it) }
    primLitExt?.let { optionalAndRetired.add(it) }
    primLitExtMask?.let { optionalAndRetired.add(it) }
    primLitExtBlend?.let { optionalAndRetired.add(it) }
    primLitExtBlend2Pass?.let { optionalAndRetired.add(it) }
    primLitExtProbe?.let { optionalAndRetired.add(it) }
    primLitExtProbeMask?.let { optionalAndRetired.add(it) }
    primLitExtProbeBlend?.let { optionalAndRetired.add(it) }
    primLitExtProbeBlend2Pass?.let { optionalAndRetired.add(it) }
    beacon?.let { optionalAndRetired.add(it) }
    auroraSky?.let { optionalAndRetired.add(it) }
    godRays?.let { optionalAndRetired.add(it) }
    weatherPrecip?.let { optionalAndRetired.add(it) }
    primMirror?.let { optionalAndRetired.add(it) }
    waterLit?.let { optionalAndRetired.add(it) }
    probeGgxPrefilter?.let { optionalAndRetired.add(it) }
    avatarSilhouette?.let { optionalAndRetired.add(it) }
    primLitRefract?.let { optionalAndRetired.add(it) }
    primLitRefractThin?.let { optionalAndRetired.add(it) }
    avatarSkinSss?.let { optionalAndRetired.add(it) }
    avatarSkinSssMask?.let { optionalAndRetired.add(it) }
    depthOnlyMaterial?.let { optionalAndRetired.add(it) }
    lazyParticleMaterials?.all()?.let { optionalAndRetired.addAll(it) }
    optionalAndRetired.addAll(instancedTintMaterials.values)
    optionalAndRetired.addAll(lazyProjectorMaterials.values)
    optionalAndRetired.addAll(retiredMaterials)
    for (mat in optionalAndRetired) {
        if (safeMaterialObjectNativeHandle(mat) != 0L) {
            engine.destroyMaterial(mat)
        }
    }
    instancedTintMaterials.clear()
    failedInstancedTintMaterials.clear()
    lazyProjectorMaterials.clear()
    failedLazyProjectorMaterials.clear()
    retiredMaterials.clear()
    primBlend2Pass = null
    primLitBlend = null
    primLitBlend2Pass = null
    primLitExt = null
    primLitExtMask = null
    primLitExtBlend = null
    primLitExtBlend2Pass = null
    primLitExtProbe = null
    primLitExtProbeMask = null
    primLitExtProbeBlend = null
    primLitExtProbeBlend2Pass = null
    beacon = null
    auroraSky = null
    godRays = null
    weatherPrecip = null
    primMirror = null
    waterLit = null
    probeGgxPrefilter = null
    avatarSilhouette = null
    primLitRefract = null
    primLitRefractThin = null
    avatarSkinSss = null
    avatarSkinSssMask = null
    depthOnlyMaterial = null
    depthOnlyLoadFailed = false
    lazyParticleMaterials = null
    lazyParticleLoadFailed = false
}

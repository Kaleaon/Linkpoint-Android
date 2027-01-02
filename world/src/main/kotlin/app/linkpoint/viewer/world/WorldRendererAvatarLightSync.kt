package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.EntityManager
import com.google.android.filament.LightManager

/**
 * Punctual lights (design §6, E-3 renderer remainder + fade): the nearby
 * lights become Filament point/spot entities, ticked EVERY frame (the
 * fade advances by the frame interval — see the cadence note in
 * [update]). Selection is the deferred-mode `selectNearbyLights` (farClip
 * 256f, cap 256 — the trunk's batching; Filament forward+ clusters all
 * scene lights, so there is no 16-per-pass batching to do), wrapped in
 * the [NearbyLightFader]'s UPDATE/FIND/INSERT/TICK so a light fades in
 * over LIGHT_FADE_TIME instead of popping, and a light that leaves
 * range keeps fading out rather than vanishing. The trunk is a forward
 * renderer, so the fade scales entity intensity per frame (the
 * `setupHWLights` forward-path behaviour) — it does not gate
 * membership the way the viewer's deferred path does. Attached lights
 * are included via their world transform (the viewer renders attached
 * lights when `sRenderAttachedLights`); HUD attachments are now
 * distinguishable (the attach-point decode landed with the HUD work),
 * but their lights still illuminate from the avatar's position here —
 * excluding them is a follow-up, not part of the HUD presentation.
 * Movement/selection are not tracked by the trunk, so `isMoving`/
 * `isSelected` stay false.
 *
 * Per-frame cost is one scene snapshot (a reference copy) plus a
 * world transform per light-bearing object — light-bearing objects are
 * rare, and the entity reconcile only re-issues what moved (spec
 * change) or what faded (intensity change).
 */
internal fun WorldRendererAvatarEffectsDelegate.syncLights(
    dt: Float,
    shouldSyncNow: Boolean,
    regionHandle: Long = host.session.region.value?.handle ?: 0L,
    nowNanos: Long = host.session.scene.currentTimeNanos(),
    effectsBudget: ResolvedEffectsBudget = host.resolveEffectsBudget(),
    maxWorldLocalLights: Int = effectsBudget.maxFilamentLocalLights,
    powerLoadPolicy: FilamentPowerLoadPolicy = host.currentPowerLoadPolicy(),
    reconcileEntities: Boolean = true,
) {
    with(host) {
        if (regionHandle != lastLightRegionHandle) {
            val previousRegion = lastLightRegionHandle
            lastLightRegionHandle = regionHandle
            lightFader.reset()
            lightSyncGate.invalidate()
            lastBudgetedLightCount = 0
            lightSpecsScratch.clear()
            lastSyncedLightSpecs.clear()
            if (previousRegion != 0L) {
                freezeFrameEnabled = false
                if (reconcileEntities) {
                    evictInactiveCachesOnRegionChange()
                }
            }
        }
        if (!session.scene.hasLights &&
            lightEntities.isEmpty() &&
            !lightFader.hasActiveFades &&
            activeBoundProjectors.isEmpty() &&
            !projectorShadowEnabledThisFrame
        ) {
            lightSyncGate.invalidate()
            lastBudgetedLightCount = 0
            lightSpecsScratch.clear()
            lastSyncedLightSpecs.clear()
            if (stats.lights != 0) {
                stats = stats.copy(lights = 0)
            }
            return
        }
        val effectiveMaxWorldLocalLights = maxWorldLocalLights.coerceIn(0, effectsBudget.maxFilamentLocalLights)
        val gpuOverloaded = framePacing.isGpuOverloaded
        val effectiveSpotShadowDetail = if (!currentBudget.allowSpotShadows || gpuOverloaded || effectiveBatterySaver) {
            0
        } else {
            effectiveShadowDetail
        }
        val spotShadowMapSize = resolveSpotShadowMapSize(
            deviceTier = deviceTier,
            shadowDetail = effectiveSpotShadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = effectiveBatterySaver,
        )
        val spotContactShadows = resolveSpotShadowContactShadows(
            shadowDetail = effectiveSpotShadowDetail,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = effectiveBatterySaver,
            deviceTier = deviceTier,
        )
        val maxPointShadows = resolveMaxPointShadowLights(
            deviceTier = deviceTier,
            shadowDetail = effectiveShadowDetail,
            allowSpotShadows = currentBudget.allowSpotShadows,
            powerPolicy = powerLoadPolicy,
        )
        val pointShadowMapSize = resolvePointShadowMapSize(
            deviceTier = deviceTier,
            shadowDetail = effectiveShadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = powerLoadPolicy.thermalThrottling,
        )
        val pointContactShadows = resolvePointShadowContactShadows(
            shadowDetail = effectiveShadowDetail,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = powerLoadPolicy.thermalThrottling,
            deviceTier = deviceTier,
        )
        val sceneVersion = session.scene.lightVersion
        val attachedLightsEnabled = renderAttachedLights
        val dynamicLightRevision = app.linkpoint.viewer.world.shared.SharedWorldLightResolver.computeDynamicLightRevision(
            scene = session.scene,
            poseCoordinator = avatarRenderer.poseCoordinator,
            nowNanos = nowNanos,
            renderAttachedLights = attachedLightsEnabled,
        )
        val activeCubemapPose = activeFrameCubemapToken.pose
        val stereoActive = activeCubemapPose == null && activeFrameEffectiveStereoActive
        val activePose = activeCubemapPose ?: lastCameraPose
        val cam = activePose.eye
        val lookAt = activePose.center
        val camX = cam.x
        val camY = cam.y
        val camZ = cam.z
        val lookX = lookAt.x
        val lookY = lookAt.y
        val lookZ = lookAt.z
        val effectiveFovDegrees = if (activeCubemapPose != null) {
            CubemapCaptureCoordinator.CUBEMAP_FOV_Y_DEGREES
        } else {
            fovDegrees
        }
        val effectiveAspect = if (activeCubemapPose != null) {
            CubemapCaptureCoordinator.CUBEMAP_ASPECT
        } else {
            aspect.toFloat()
        }
        if (!lightSyncGate.shouldSync(
                sceneVersion = sceneVersion,
                camX = camX,
                camY = camY,
                camZ = camZ,
                targetX = lookX,
                targetY = lookY,
                targetZ = lookZ,
                maxLocalLights = effectiveMaxWorldLocalLights,
                maxLightRangeMeters = effectsBudget.maxLightRangeMeters,
                allowProjectorPrefetch = effectsBudget.allowProjectorPrefetch,
                effectiveSpotShadowDetail = effectiveSpotShadowDetail,
                effectiveBatterySaver = effectiveBatterySaver,
                gpuOverloaded = gpuOverloaded,
                hasActiveFades = lightFader.hasActiveFades,
                allowPendingProjectorRetry = shouldSyncNow,
                spotShadowMapSize = spotShadowMapSize,
                maxPointShadows = maxPointShadows,
                pointShadowMapSize = pointShadowMapSize,
                thermalThrottling = powerLoadPolicy.thermalThrottling,
                dynamicLightRevision = dynamicLightRevision,
                fovYDegrees = effectiveFovDegrees,
                aspect = effectiveAspect,
                stereoPreviewActive = stereoActive,
                cubemapCaptureActive = activeCubemapPose != null,
                renderAttachedLights = attachedLightsEnabled,
            )
        ) {
            for (i in activeBoundProjectors.indices) {
                gpuTextures.touch(activeBoundProjectors[i].texture)
            }
            return
        }
        val camAt = (lookAt - cam).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val candidates = lightCandidatesScratch
        candidates.clear()
        // Projector inputs (design §6, E-3 material pass): rotation + scale +
        // image block per light, for the bound-projector resolve below.
        // SharedWorldLightResolver excludes HUD lights, composes body-attached
        // root/child bone transforms, and interpolates unattached world lights.
        val projectorInputs = projectorInputsScratch
        projectorInputs.clear()
        app.linkpoint.viewer.world.shared.SharedWorldLightResolver.forEachResolvedWorldLight(
            scene = session.scene,
            poseCoordinator = avatarRenderer.poseCoordinator,
            ownerTransformCache = ownerTransformCache,
            attachmentScratch = attachmentTransformScratch,
            nowNanos = nowNanos,
            renderAttachedLights = attachedLightsEnabled,
        ) { o, light, position, rotation ->
            candidates += LightCandidate(o.localId, position, light, rotation = rotation, lightImage = o.lightImage)
            o.lightImage?.let { projectorInputs[o.localId] = Triple(rotation, o.scale, it) }
        }
        val budgetedCandidates = budgetedLightCandidatesScratch
        LocalLightBudgeter.selectTopLightsInto(
            candidates = candidates,
            cameraPos = cam,
            maxLights = effectiveMaxWorldLocalLights,
            maxRangeMeters = effectsBudget.maxLightRangeMeters,
            out = budgetedCandidates,
            scratch = lightBudgetScratch,
            idOf = { it.localId },
            posOf = { it.position },
            radiusOf = { it.params.radius },
            intensityOf = { it.params.intensity },
            frustumCuller = frustumCuller,
            cameraForward = camAt,
            previousActiveIds = lastBudgetedLightIds,
            previousActiveCount = lastBudgetedLightCount,
        )
        if (budgetedCandidates.size > lastBudgetedLightIds.size) {
            lastBudgetedLightIds = LongArray(budgetedCandidates.size)
        }
        for (i in 0 until budgetedCandidates.size) {
            lastBudgetedLightIds[i] = budgetedCandidates[i].localId
        }
        lastBudgetedLightCount = budgetedCandidates.size
        val faded = fadedLightsScratch
        lightFader.updateInto(
            out = faded,
            candidates = budgetedCandidates,
            cameraPos = cam,
            farClip = effectsBudget.maxLightRangeMeters,
            deferred = true,
            frameIntervalSeconds = dt,
            localLightCount = effectiveMaxWorldLocalLights,
        )
        val nearby = nearbyLightsScratch
        nearby.clear()
        for (i in 0 until faded.size) {
            val f = faded[i]
            nearby += NearbyLight(f.localId, f.position, f.params, f.distance, f.rotation, f.lightImage)
        }
        val specs = lightSpecsScratch
        resolveFilamentLightsInto(nearby, specs)
        lastSyncedLightSpecs.clear()
        for (i in 0 until specs.size) {
            lastSyncedLightSpecs += specs[i]
        }
        // Projector pass (design §6, E-3 material pass): prefetch each textured
        // spot's projection texture so the material-side `postLighting` term can
        // bind it when resident. `get` returns null while downloading /
        // decoding / failed and retries on the next sync — the same
        // no-back-off policy as the other binds; a resident texture is a
        // HashMap hit that marks it used-this-frame (eviction protection).
        // Residency is remembered here so the bound-projector resolve below
        // (and the width it needs for PROJECTOR_LOD) costs no second fetch.
        val residentProjectorTextures = residentProjectorTexturesScratch
        residentProjectorTextures.clear()
        var pendingProjectorTextures = false
        if (effectsBudget.allowProjectorPrefetch) {
            for (i in 0 until specs.size) {
                val tex = resolveFilamentSpotProjectorTextureId(
                    specs[i].projectionTexture,
                    rlvaCameraTextureOverride,
                ) ?: continue
                val resident = gpuTextures.get(tex, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                if (resident != null) {
                    residentProjectorTextures[tex] = resident
                } else if (!gpuTextures.failed(tex)) {
                    pendingProjectorTextures = true
                }
            }
        }
        // The bound projector is the FIRST textured spot in selection order
        // (closest-first) whose texture is resident. Its Filament entity is
        // suppressed below — the light IS the material term — and it is
        // excluded from the spot shadow slots: no shadow map exists for a
        // suppressed entity, and the next spots still win shadows.
        val projectorCandidates = projectorCandidatesScratch
        projectorCandidates.clear()
        for (i in 0 until specs.size) {
            val spec = specs[i]
            if (!spec.isSpot) continue
            val effectiveProjectionTexture = resolveFilamentSpotProjectorTextureId(
                spec.projectionTexture,
                rlvaCameraTextureOverride,
            ) ?: continue
            val (rotation, scale, image) = projectorInputs[spec.localId] ?: continue
            val effectiveSpec = if (effectiveProjectionTexture == spec.projectionTexture) {
                spec
            } else {
                spec.copy(projectionTexture = effectiveProjectionTexture)
            }
            projectorCandidates += ProjectorCandidate(effectiveSpec, image, rotation, scale)
        }
        val maxBoundProjectors = resolveMaxBoundProjectors(
            deviceTier = deviceTier,
            gpuOverloaded = gpuOverloaded,
            batterySaverEnabled = effectiveBatterySaver,
        )
        val selectedProjectors = selectBoundProjectors(
            candidates = projectorCandidates,
            maxProjectors = maxBoundProjectors,
            textureWidth = { residentProjectorTextures[it]?.width },
        )
        val boundProjectorIds = boundProjectorIdsScratch
        boundProjectorIds.clear()
        val boundProjectorTextures = boundProjectorTexturesScratch
        boundProjectorTextures.clear()
        val boundProjectorSrgb = boundProjectorSrgbScratch
        boundProjectorSrgb.clear()
        val activeProjectorsList = ArrayList<SpotProjector>(selectedProjectors.size)
        for (i in selectedProjectors.indices) {
            val proj = selectedProjectors[i]
            val gpuTex = gpuTextures.peekResident(proj.texture, TextureColorSpace.SRGB, allowCompactRgb565 = false)
            val tex = gpuTex?.texture ?: continue
            activeProjectorsList += proj
            boundProjectorIds += proj.localId
            boundProjectorTextures += tex
            boundProjectorSrgb += gpuTex.requiresShaderSrgbDecode
        }
        // Spot shadow slots (design §6, E-3 spot shadows): the ≤ 2 winning
        // spots by projected pixel area, gated on shadowDetail ≥ 2.
        val shadowCandidateSpecs = shadowCandidateSpecsScratch
        shadowCandidateSpecs.clear()
        for (i in 0 until specs.size) {
            val spec = specs[i]
            if (spec.localId !in boundProjectorIds) {
                shadowCandidateSpecs += spec
            }
        }
        val previousShadowWinners = previousShadowWinnersScratch
        previousShadowWinners.clear()
        for ((localId, casts) in appliedLightShadow) {
            if (casts) previousShadowWinners += localId
        }
        val shadowWinners = selectSpotShadowLights(shadowCandidateSpecs, cam, camAt, effectiveSpotShadowDetail, previousWinners = previousShadowWinners)
        val pointShadowWinners = selectPointShadowLights(
            specs = shadowCandidateSpecs,
            camera = cam,
            cameraAt = camAt,
            maxPointShadows = maxPointShadows,
            previousWinners = previousShadowWinners,
        )
        val visibilityById = lightVisibilityByIdScratch
        visibilityById.clear()
        for (i in 0 until faded.size) {
            val f = faded[i]
            visibilityById[f.localId] = f.visibility
        }
        val keep = keepLightsScratch
        keep.clear()
        if (reconcileEntities) {
            for (i in 0 until specs.size) {
                val spec = specs[i]
                // Suppressed: each bound projector's light is the material-side
                // `postLighting` term, not a Filament entity — keeping the entity
                // would double-count it, and dropping the term would leave the
                // spot dark. Skipping it here also leaves it out of `keep`, so
                // the stale sweep below destroys any entity it had.
                if (spec.localId in boundProjectorIds) continue
                keep += spec.localId
                val visibility = visibilityById.getValue(spec.localId)
                val castsShadow = if (spec.isSpot) {
                    spec.localId in shadowWinners
                } else {
                    spec.localId in pointShadowWinners
                }
                val existing = lightEntities[spec.localId]
                val targetShadowMapSize = when {
                    !castsShadow -> 0
                    spec.isSpot -> spotShadowMapSize
                    else -> pointShadowMapSize
                }
                val targetContactShadows = castsShadow && if (spec.isSpot) spotContactShadows else pointContactShadows
                if (existing == null) {
                    lightEntities[spec.localId] = createLightEntity(
                        spec,
                        visibility,
                        castsShadow,
                        targetShadowMapSize,
                        targetContactShadows,
                    )
                    appliedLightSpecs[spec.localId] = spec
                    appliedLightVisibility[spec.localId] = visibility
                    appliedLightShadow[spec.localId] = castsShadow
                    appliedLightShadowMapSize[spec.localId] = targetShadowMapSize
                    appliedLightShadowContactShadows[spec.localId] = targetContactShadows
                } else {
                    val applied = appliedLightSpecs[spec.localId]
                    val specChanged = applied != spec
                    val shadowCasterChanged = appliedLightShadow[spec.localId] != castsShadow
                    val shadowOptionsChanged = castsShadow && (
                        shadowCasterChanged ||
                            appliedLightShadowMapSize[spec.localId] != targetShadowMapSize ||
                            appliedLightShadowContactShadows[spec.localId] != targetContactShadows ||
                            applied?.falloff != spec.falloff
                        )
                    if (specChanged || shadowCasterChanged) {
                        if (shouldRebuildLightEntity(applied?.isSpot, spec.isSpot)) {
                            // No LightManager.setType: a point↔spot flip rebuilds the entity.
                            destroyLightEntity(spec.localId)
                            lightEntities[spec.localId] = createLightEntity(
                                spec,
                                visibility,
                                castsShadow,
                                targetShadowMapSize,
                                targetContactShadows,
                            )
                        } else {
                            val li = lm.getInstance(existing)
                            if (li != 0) {
                                lm.setPosition(li, spec.position.x, spec.position.y, spec.position.z)
                                lm.setColor(li, spec.colorR, spec.colorG, spec.colorB)
                                lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                                lm.setFalloff(li, spec.falloff)
                                if (spec.isSpot) {
                                    val d = spec.direction!!
                                    lm.setDirection(li, d.x, d.y, d.z)
                                    lm.setSpotLightCone(li, spec.spotInner, spec.spotOuter)
                                }
                                if (shadowOptionsChanged) {
                                    val shadowOptions = if (spec.isSpot) {
                                        buildSpotShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                                    } else {
                                        buildPointShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                                    }
                                    lm.setShadowOptions(li, shadowOptions)
                                }
                                if (shadowCasterChanged) {
                                    lm.setShadowCaster(li, castsShadow)
                                }
                            }
                        }
                        appliedLightSpecs[spec.localId] = spec
                        appliedLightVisibility[spec.localId] = visibility
                        appliedLightShadow[spec.localId] = castsShadow
                        appliedLightShadowMapSize[spec.localId] = targetShadowMapSize
                        appliedLightShadowContactShadows[spec.localId] = targetContactShadows
                    } else if (shadowOptionsChanged) {
                        // Shadow budget, scale, or contact-shadow tier changed: update ShadowOptions in place.
                        val li = lm.getInstance(existing)
                        if (li != 0) {
                            val shadowOptions = if (spec.isSpot) {
                                buildSpotShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                            } else {
                                buildPointShadowOptions(targetShadowMapSize, spec.falloff, targetContactShadows)
                            }
                            lm.setShadowOptions(li, shadowOptions)
                            if (appliedLightVisibility[spec.localId] != visibility) {
                                lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                                appliedLightVisibility[spec.localId] = visibility
                            }
                        }
                        appliedLightShadowMapSize[spec.localId] = targetShadowMapSize
                        appliedLightShadowContactShadows[spec.localId] = targetContactShadows
                    } else if (appliedLightVisibility[spec.localId] != visibility) {
                        // Fade tick only: the spec is unchanged, only the visibility moved.
                        val li = lm.getInstance(existing)
                        if (li != 0) lm.setIntensityCandela(li, spec.intensityCandela * visibility)
                        appliedLightVisibility[spec.localId] = visibility
                    }
                }
            }
            // Collect first: destroyLightEntity removes from lightEntities, which
            // must not happen while iterating its entries.
            val stale = staleLightsScratch
            stale.clear()
            for (localId in lightEntities.keys) {
                if (localId !in keep) stale += localId
            }
            for (i in 0 until stale.size) destroyLightEntity(stale[i])
            // Bind (or unbind) up to two projectors into every lit material instance —
            // empty list when no textured spot is resident, which clears both terms.
            activeProjectorShadowSlotSize = spotShadowMapSize
            if (activeProjectorsList != activeBoundProjectors) {
                activeBoundProjectors = activeProjectorsList
                activeProjectorFrustums = activeProjectorsList.map { FrustumCuller.fromSpotProjector(it) }
            }
            projectorShadowEnabledThisFrame = ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = activeProjectorsList.isNotEmpty(),
                effectiveSpotShadowDetail = effectiveSpotShadowDetail,
                batterySaverEnabled = effectiveBatterySaver,
                gpuOverloaded = gpuOverloaded,
            )
            val hadActiveProjector = materials.hasActiveProjector
            materials.reproject(
                projectors = activeProjectorsList,
                textures = boundProjectorTextures,
                requiresShaderSrgbDecode = boundProjectorSrgb,
            )
            if (hadActiveProjector != materials.hasActiveProjector) {
                forceSync = true
            }
            if (stats.lights != lightEntities.size) {
                stats = stats.copy(lights = lightEntities.size)
            }
        }
        lightSyncGate.recordSynced(
            sceneVersion = sceneVersion,
            camX = camX,
            camY = camY,
            camZ = camZ,
            targetX = lookX,
            targetY = lookY,
            targetZ = lookZ,
            maxLocalLights = effectiveMaxWorldLocalLights,
            maxLightRangeMeters = effectsBudget.maxLightRangeMeters,
            allowProjectorPrefetch = effectsBudget.allowProjectorPrefetch,
            effectiveSpotShadowDetail = effectiveSpotShadowDetail,
            effectiveBatterySaver = effectiveBatterySaver,
            gpuOverloaded = gpuOverloaded,
            hasPendingProjectorTextures = pendingProjectorTextures,
            spotShadowMapSize = spotShadowMapSize,
            maxPointShadows = maxPointShadows,
            pointShadowMapSize = pointShadowMapSize,
            thermalThrottling = powerLoadPolicy.thermalThrottling,
            dynamicLightRevision = dynamicLightRevision,
            fovYDegrees = effectiveFovDegrees,
            aspect = effectiveAspect,
            stereoPreviewActive = stereoActive,
            cubemapCaptureActive = activeCubemapPose != null,
            renderAttachedLights = attachedLightsEnabled,
        )
        clearLightSyncScratch()
    }
}

internal fun WorldRendererAvatarEffectsDelegate.clearLightSyncScratch() {
    with(host) {
        lightCandidatesScratch.clear()
        budgetedLightCandidatesScratch.clear()
        fadedLightsScratch.clear()
        nearbyLightsScratch.clear()
        lightSpecsScratch.clear()
        projectorInputsScratch.clear()
        residentProjectorTexturesScratch.clear()
        projectorCandidatesScratch.clear()
        shadowCandidateSpecsScratch.clear()
        previousShadowWinnersScratch.clear()
        lightVisibilityByIdScratch.clear()
        keepLightsScratch.clear()
        staleLightsScratch.clear()
    }
}

private fun WorldRendererAvatarEffectsDelegate.createLightEntity(
    spec: FilamentLightSpec,
    visibility: Float,
    castsShadow: Boolean,
    shadowMapSize: Int = SPOT_SHADOW_MAP_SIZE_DEFAULT,
    contactShadows: Boolean = false,
): Int {
    with(host) {
        val entity = EntityManager.get().create()
        val b = if (spec.isSpot) {
            LightManager.Builder(LightManager.Type.SPOT)
        } else {
            LightManager.Builder(LightManager.Type.POINT)
        }
        b.position(spec.position.x, spec.position.y, spec.position.z)
            .color(spec.colorR, spec.colorG, spec.colorB)
            .intensityCandela(spec.intensityCandela * visibility)
            .falloff(spec.falloff)
            .castShadows(castsShadow)
        if (spec.isSpot) {
            val d = spec.direction!!
            b.direction(d.x, d.y, d.z).spotLightCone(spec.spotInner, spec.spotOuter)
            if (castsShadow) {
                b.shadowOptions(buildSpotShadowOptions(shadowMapSize, spec.falloff, contactShadows))
            }
        } else if (castsShadow) {
            b.shadowOptions(buildPointShadowOptions(shadowMapSize, spec.falloff, contactShadows))
        }
        b.build(engine, entity)
        scene.addEntity(entity)
        return entity
    }
}

internal fun WorldRendererAvatarEffectsDelegate.destroyLightEntity(localId: Long) {
    with(host) {
        val entity = lightEntities.remove(localId) ?: return
        appliedLightSpecs.remove(localId)
        appliedLightVisibility.remove(localId)
        appliedLightShadow.remove(localId)
        appliedLightShadowMapSize.remove(localId)
        appliedLightShadowContactShadows.remove(localId)
        scene.remove(entity)
        lm.destroy(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
    }
}

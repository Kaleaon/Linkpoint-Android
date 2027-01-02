package app.linkpoint.viewer.world

import android.view.Surface
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.env.Amblit
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.SUN_INTENSITY
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import com.google.android.filament.*
import kotlinx.coroutines.flow.update

internal fun resolveFilamentAdaptiveExposureEnabled(
    requestedEnabled: Boolean,
    deviceTier: DeviceTier,
    powerPolicy: FilamentPowerLoadPolicy,
): Boolean = FilamentRenderPolicy.resolveAdaptiveExposureEnabled(
    requestedEnabled = requestedEnabled,
    es3Supported = true,
    batterySaverEnabled = powerPolicy.batterySaverEnabled,
    thermalThrottling = powerPolicy.thermalThrottling,
    capOptionalPostFx = RenderTierPolicy.forTier(deviceTier).capOptionalPostFx,
    allowOptionalPostFx = powerPolicy.allowOptionalPostFx,
)

internal class WorldRendererEnvironmentDelegate(
    private val host: WorldRenderer,
) {
    /**
     * Bind one reflections cubemap to both the region water and every
     * prim-water instance. Both renderers identity-gate through
     * [WaterMaterialDriver.bindEnvironmentMap], so passing the same texture
     * is a no-op and null restores the white cubemap placeholder.
     */
    private fun bindWaterEnvironmentMap(texture: Texture?) {
        with(host) {
            environmentRenderer.bindEnvironmentMap(texture)
            waterPrimRenderer.bindEnvironmentMap(texture)
        }
    }

    /**
     * Bind one refraction texture to the region water and every
     * prim-water instance (the same two binds [syncEnvironment] applies
     * for the mono pass). The per-eye binds in [doFrame] use this so a
     * single call site owns the pair; both renderers identity-gate, so
     * re-binding the texture already applied is a no-op, and binding
     * the left eye then the right eye in one frame applies each in turn.
     * A null texture binds the white placeholder with uUseRefraction 0
     * (the renderers' policy) — the stereo branch never passes null,
     * but the mono-restore bind may, before the first resize.
     */
    fun bindWaterRefractionMap(texture: Texture?, depthTexture: Texture? = null) {
        with(host) {
            environmentRenderer.bindRefractionMap(texture, depthTexture)
            waterPrimRenderer.bindRefractionMap(texture, depthTexture)
        }
    }

    fun resolveEffectiveParticleDepthTexture(candidate: Texture?): Texture? {
        with(host) {
            val powerPolicy = currentPowerLoadPolicy()
            val allowDepthFade = shouldEnableParticleSoftDepthFade(
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver || powerPolicy.batterySaverEnabled,
                conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE || powerPolicy.conserveMode,
                hasSceneDepthTexture = candidate != null,
                gpuOverloaded = powerPolicy.gpuOverloaded,
                thermalThrottling = powerPolicy.thermalThrottling,
                allowOptionalPostFx = currentBudget.allowOptionalPostFx && powerPolicy.allowOptionalPostFx,
            )
            return if (allowDepthFade) candidate else null
        }
    }

    fun applyParticleDepthBinding(
        slot: FilamentParticleBatchSlot,
        depthTexture: Texture?,
        force: Boolean = false,
    ) {
        with(host) {
            if (!force && slot.depthBound && slot.boundDepthTexture === depthTexture) {
                return
            }
            val mi = slot.materialInstance
            if (depthTexture != null) {
                mi.setParameter("uSceneDepthMap", depthTexture, materials.shadowMapSampler)
                mi.setParameter("uUseSceneDepth", 1f)
            } else {
                mi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
                mi.setParameter("uUseSceneDepth", 0f)
            }
            slot.depthBound = true
            slot.boundDepthTexture = depthTexture
        }
    }

    fun bindParticleSceneDepthMap(depthTexture: Texture?) {
        with(host) {
            activeParticleSceneDepthTexture = depthTexture
            val effective = resolveEffectiveParticleDepthTexture(depthTexture)
            for (i in 0 until particleBatches.size) {
                applyParticleDepthBinding(particleBatches[i], effective)
            }
            if (depthTexture == null) {
                environmentRenderer.bindGodRaysSceneDepthMap(null)
                godRaysPass.unbindSceneDepth()
                visionSphereOverlay.bindSceneDepthMap(null)
            }
        }
    }

    fun bindGodRaysSceneDepthMap(depthTexture: Texture?) {
        with(host) {
            val effective = resolveEffectiveParticleDepthTexture(depthTexture)
            environmentRenderer.bindGodRaysSceneDepthMap(
                depthTexture = effective,
                near = CAMERA_NEAR,
                far = CAMERA_FAR,
            )
        }
    }

    /**
     * Unbind the mono planar mirror reflection map and reset frame-tracking state before
     * non-mono renders (360° panorama cubemap captures and stereoscopic dual-eye previews) so
     * mirror prims fall back to glossy metallic IBL instead of projecting a frozen mono frame.
     * Preserves the allocated [planarMirrorPass] render target so returning to mono mode
     * redraws immediately without reallocating GPU textures.
     */
    fun unbindPlanarMirrorForNonMonoPass() {
        with(host) {
            materials.bindPlanarMirrorMap(null, null)
            planarMirrorWasActive = false
            planarMirrorLastLocalId = null
            planarMirrorFramesSinceRedraw = 0
        }
    }

    /**
     * Unbind the mono planar water reflection map and reset frame-tracking state before non-mono
     * renders (360° panorama cubemap captures and stereoscopic dual-eye previews) so region water
     * falls back smoothly to sky cubemap reflections instead of projecting a frozen mono frame.
     */
    fun unbindWaterPlanarReflectionForNonMonoPass() {
        with(host) {
            environmentRenderer.bindPlanarReflectionMap(null, null)
            waterPlanarReflectionWasActive = false
            waterPlanarReflectionFramesSinceRedraw = 0
        }
    }

    fun applyReadyReflections(renderer: Renderer?) {
        with(host) {
            if (!effectiveDynamicSkyIbl || !currentPowerLoadPolicy().allowDynamicIblRebuilds) return
            val installed = reflections.pollAndInstall(
                engine,
                scene,
                attachToScene = !appliedStudioBackdrop.overridesWorldSky,
                renderer = renderer,
            ) ?: return
            bindWaterEnvironmentMap(reflections.reflections)
            val bounceSh = DynamicSH.injectBounceTint(
                installed.sample.shIrradiance,
                bounceLight.currentTint(),
            )
            val iblRebuilt = ibl.update(
                engine,
                scene,
                bounceSh,
                installed.ambient,
                activeLocalProbeTexture ?: reflections.reflections,
                installed.sample.sky.reflectionProbeAmbiance,
                localProbeAmbiance = localProbeAmbiance.currentAmbiance,
            )
            reflections.destroyRetired(engine)
            stats = stats.copy(
                reflectionsRebuilds = reflections.rebuilds,
                iblRebuilds = if (iblRebuilt) ibl.rebuilds else stats.iblRebuilds,
            )
        }
    }

    fun syncEnvironment(now: Long) {
        syncEnvironment(now, host.viewportWidth, host.viewportHeight)
    }

    fun syncEnvironment(now: Long, activeWidth: Int, activeHeight: Int) {
        with(host) {
            val currentDynamicSkyIbl = effectiveDynamicSkyIbl
            if (shouldThrottleEnvironmentSync(
                    nowNanos = now,
                    lastEnvNanos = lastEnv,
                    lastSyncedDynamicSkyIbl = lastSyncedDynamicSkyIbl,
                    dynamicSkyIbl = currentDynamicSkyIbl,
                )
            ) {
                return
            }
            lastEnv = now
            lastSyncedDynamicSkyIbl = currentDynamicSkyIbl
            val sample = session.environment.value.sample(System.currentTimeMillis() / 1000.0)
            latestEnvSample = sample
            val water = session.region.value?.waterHeight ?: 20f
            val pixelAngle = resolveSkyPixelAngleRadians(activeHeight)
            environmentRenderer.update(
                s = sample,
                waterHeight = water,
                camera = camPos,
                timeSeconds = envTimeSeconds,
                pixelAngle = pixelAngle,
                lighting = lighting,
                cloudsPaused = auroraSettings.cloudsPaused,
            )
            // Interior bounce tint (Afterlight study, core/scene/InteriorLight.kt): advance
            // the bounce smoother BEFORE the IBL update below so its isolated RGB delta can
            // be injected into the L0 SH band for all lit PBR surfaces, terrain, and avatars.
            // Keep lighting.ambient at the raw EnvSample.ambientColor until after reflections
            // and IBL update so ReflectionsManager stays keyed on raw sky ambient (no cubemap
            // churn from smoothing) and IndirectLight intensity stays unchanged.
            val interiorDt = if (lastInteriorSyncNanos == 0L) {
                1f
            } else {
                ((now - lastInteriorSyncNanos) / 1e9).toFloat()
            }
            lastInteriorSyncNanos = now
            val tintedAmbient = bounceLight.update(
                level = bounceLightLevel,
                ambient = lighting.ambient,
                lightColor = lighting.lightColor,
                skyColor = lighting.sky,
                dtSeconds = interiorDt,
            )
            // Dynamic-sky IBL flag (design §6; Lumiya P3 s31 splice, step 4): the whole IBL
            // path — reflections cubemap + skybox, IndirectLight — follows one switch.
            // Off tears the IBL down (IndirectLight removed, cubemap skybox replaced by a
            // fresh flat-colour one) and the legacy ambient/directional lighting stands
            // alone; on rebuilds on the next sync, because both managers reset their
            // fingerprints on teardown. The transition runs here, on the render thread.
            val envPowerPolicy = currentPowerLoadPolicy()
            if (!currentDynamicSkyIbl) {
                // Water reflection env (design §6, W-3): unbind the cubemap from both water
                // renderers BEFORE ReflectionsManager.uninstall destroys the old cubemap texture.
                bindWaterEnvironmentMap(null)
                activeLocalProbeTexture = null
                activeLocalProbeSh = null
                if (ibl.installed || reflections.installed) {
                    ibl.destroy(engine, scene)
                    reflections.uninstall(
                        engine,
                        scene,
                        lighting.sky,
                        attachToScene = !appliedStudioBackdrop.overridesWorldSky,
                    )
                }
                if (localProbeCapturePass.hasAllocatedTargets) {
                    materials.unbindLocalBoxProbeToWhiteCubemap()
                    localProbeCapturePass.releaseTargets(
                        onBeforeRetire = { materials.unbindLocalBoxProbeToWhiteCubemap() },
                    )
                }
            } else {
                // Dynamic-sky IBL (Lumiya P3 s31 splice, step 3): regenerate the reflections
                // cubemap + skybox from the same sample first — the IndirectLight takes the new
                // texture in the same sync, so SH, reflections and background all change together.
                // Both rebuilds are fingerprint-gated on the same sample, so a still sky costs
                // nothing here; the flat-colour skybox keeps its setColor only until the first
                // cubemap skybox installs. Pause new background cubemap rebuilds and 7-mip uploads
                // under Battery Saver, GPU overload, thermal throttling, or CONSERVE mode while
                // keeping the last installed cubemap and skybox bound.
                if (envPowerPolicy.allowDynamicIblRebuilds &&
                    reflections.update(
                        engine,
                        scene,
                        sample,
                        lighting.ambient,
                        attachToScene = !appliedStudioBackdrop.overridesWorldSky,
                    )
                ) {
                    stats = stats.copy(reflectionsRebuilds = reflections.rebuilds)
                }
                // Water reflection env (design §6, W-3): the same cubemap feeds
                // water.mat's uEnvironmentMap — the region water and every
                // prim-water instance, in the same sync — bound after the
                // rebuild; null while the format is unsupported or the first
                // build failed, so the water keeps the analytic path. Runs after
                // environmentRenderer.update() in this sync, so the water uses
                // the previous sync's cubemap for one sync; the same sky either
                // way, no pop (see bindEnvironmentMap).
                bindWaterEnvironmentMap(reflections.reflections)
                // Dynamic-sky IBL (Lumiya P3 s31 splice, step 2): rebuild the scene's IndirectLight
                // from the bounce-adjusted SH only when the fingerprint moved; the intensity comes
                // from the raw Lighting.ambient the EnvironmentRenderer just updated from the same
                // sample, times the sample sky's probe weight (design §6, E-6 remainder, session
                // 262 — s² in the normal range, 0 at s = 0, so the diffuse is pure amblit there).
                val bounceSh = DynamicSH.injectBounceTint(sample.shIrradiance, bounceLight.currentTint())
                if (ibl.update(engine, scene, bounceSh, lighting.ambient, activeLocalProbeTexture ?: reflections.reflections, sample.sky.reflectionProbeAmbiance, localProbeAmbiance.currentAmbiance)) {
                    stats = stats.copy(iblRebuilds = ibl.rebuilds)
                }
                reflections.destroyRetired(engine)
            }
            // Screen-space refraction (Killer Frost water prims, spec §3 R/D/P;
            // Phase 5 track, step (c)+(d)): the behind-water texture the
            // RefractionPass renders — bound to the region water and every
            // prim-water instance in the same sync, beside the cubemap bind
            // above. Independent of the IBL flag (the pass renders regardless),
            // so it rides outside the if/else; null until the first resize, so
            // the water keeps the analytic refracted colour until then. This
            // is the MONO bind: the stereoscopic preview re-binds per eye in
            // doFrame (the left/right pass textures, before each eye's main
            // render), and the mono branch restores this bind when leaving
            // stereo — so this sync only ever (re)asserts the mono texture.
            val activeMonoRefraction = if (refractionPassActiveNow) refractionPass.texture else null
            val activeMonoRefractionDepth = if (refractionPassActiveNow) refractionPass.depthTexture else null
            bindWaterRefractionMap(activeMonoRefraction, activeMonoRefractionDepth)
            stats = stats.copy(dynamicSkyIbl = effectiveDynamicSkyIbl)
            // Apply tinted ambient for unlit materials (uAmbientColor). Adaptive exposure
            // runs every frame in syncAdaptiveExposure(dt, pose) so local probe SH and
            // nearby local lights smooth at frame cadence without rebuilding ColorGrading.
            lighting.ambient = tintedAmbient
            materials.relight(lighting)
            materials.refog(lighting)
            // Analytic amblit term (design §6, E-6 remainder, session 262): the
            // per-frame bind for the lit materials, resolved from the same sample
            // the EnvironmentRenderer just consumed — so the additive and the
            // IndirectLight intensity (the s² probe weight, above) share one mix
            // and can never disagree. Unconditional on the dynamic-sky IBL flag:
            // amblit is the analytic ambient the viewer always applies
            // (softenLightF); at the default probe scale the weight is 0 and the
            // additive vanishes. Runs on the ~1/s environment cadence, so a lit
            // instance created between syncs starts with the material defaults
            // (weight 0 — no additive) until the next sync.
            val amblitBind = Amblit.resolveBind(sample.ambientColor, sample.sky.cloudShadow, sample.sky.reflectionProbeAmbiance)
            val amblitLightDir = sample.state.lightDirection
            materials.reamblit(
                amblitBind.grey.toFloat(),
                floatArrayOf(amblitLightDir[0].toFloat(), amblitLightDir[1].toFloat(), amblitLightDir[2].toFloat()),
                amblitBind.amblitWeight.toFloat(),
            )
            // Sun shadows (design §6, E-7): the CSM options for this sync, then
            // the direction/colour the entity needs in the same sync.
            syncSunShadows(activeWidth, activeHeight)
            // Glow / bloom (design §6, E-5): the Filament bloom options for
            // this sync — post-processing on iff glow, grading, TAA, or SSR is active.
            syncGlow()
            syncQualityPostOptions()
            // Sync directional sun light direction, color, and EEP v2 intensity, fading smoothly
            // toward zero across sunDir[2] == 0.0 so the single CSM light swaps between sun and moon invisibly.
            appliedSunIntensity = applyDirectionalSunLight(
                lm = lm,
                sunEntity = sunEntity,
                sky = sample.sky,
                baseSunIntensity = SUN_INTENSITY,
                lightningBoost = appliedLightningBoost,
                previousIntensity = appliedSunIntensity,
                lighting = lighting,
                visualComfort = effectiveVisualComfortSettings(),
                dtSeconds = 1f,
                horizonIntensityFactor = sample.state.horizonLightIntensityFactor.toFloat(),
            )
            if (!reflections.installed) {
                reflections.activeSkybox?.setColor(lighting.sky[0], lighting.sky[1], lighting.sky[2], 1f)
            }
        }
    }

    /**
     * Sun shadow-map sync (design §6, E-7): one Filament directional light
     * carries the viewer's 4-split CSM. The split fractions come from the
     * viewer formula ([resolveSunShadowOptions], camera planes as the
     * near/far inputs) and the map size from `BlurHappySize(viewport)`; the
     * moon needs nothing extra — the entity direction already follows
     * `Lighting.lightDir` (sun/moon/black, E-1), so the same CSM serves
     * the moon at night. Runs on the ~1/s environment cadence, not per
     * frame: Filament 1.81 exposes `setShadowOptions` on the Java API, so
     * the options are applied in place on the light instance (the 1.53.4
     * chunk rebuilt the sun entity because that API was C++-only there);
     * the apply is hysteresis-gated ([SUN_SPLIT_APPLY_EPSILON]) so
     * orbiting the camera does not churn the shadow maps, and the on/off
     * gate is the runtime `setShadowCaster` toggle. Both calls take the
     * light INSTANCE from `getInstance` — passing the entity int is the
     * entity-vs-instance bug Joe's crash fix removed (design §6).
     */
    fun syncSunShadows() {
        syncSunShadows(host.viewportWidth, host.viewportHeight)
    }

    fun syncSunShadows(activeWidth: Int, activeHeight: Int) {
        with(host) {
            sunShadowsDirty = false
            val budget = currentBudget
            val gpuOverloaded = framePacing.isGpuOverloaded || budget.sunCascadeReduction > 0
            val cascades = FilamentRenderPolicy.resolveSunCascadeCount(
                shadowDetail = effectiveShadowDetail,
                gpuOverloaded = framePacing.isGpuOverloaded,
                batterySaver = effectiveBatterySaver,
                cascadeReduction = budget.sunCascadeReduction,
                deviceTier = deviceTier,
            )
            val enabled = resolveSunShadowCastingEnabled(
                shadowDetail = effectiveShadowDetail,
                gpuOverloaded = framePacing.isGpuOverloaded,
                batterySaver = effectiveBatterySaver,
                cascadeReduction = budget.sunCascadeReduction,
                deviceTier = deviceTier,
                cascades = cascades,
            )
            view.isShadowingEnabled = enabled
            secondaryViews.forEachActive { _, secondaryView ->
                secondaryView.isShadowingEnabled = enabled
            }
            val powerPolicy = currentPowerLoadPolicy()
            val effectiveSecondaryShadowPolicy = powerPolicy.copy(
                gpuOverloaded = powerPolicy.gpuOverloaded || gpuOverloaded,
            )
            val waterShadows = FilamentRenderPolicy.shouldUseLitWaterShadows(
                sunShadowsActive = enabled,
                deviceTier = deviceTier,
                batterySaver = effectiveBatterySaver,
                powerPolicy = effectiveSecondaryShadowPolicy,
            )
            environmentRenderer.setWaterReceiveShadows(waterShadows)
            waterPrimRenderer.setWaterReceiveShadows(waterShadows)
            val probeShadows = FilamentRenderPolicy.shouldUseLocalProbeShadows(
                sunShadowsActive = enabled,
                deviceTier = deviceTier,
                batterySaver = effectiveBatterySaver,
                powerPolicy = effectiveSecondaryShadowPolicy,
            )
            val _ = localProbeCapturePass.setShadowingEnabled(
                enabled = probeShadows,
                onBeforeInvalidate = {
                    materials.unbindLocalBoxProbeToWhiteCubemap()
                    detachLocalProbeFromIbl()
                },
            )
            val mirrorShadows = FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                sunShadowsActive = enabled,
                deviceTier = deviceTier,
                batterySaver = effectiveBatterySaver,
                powerPolicy = effectiveSecondaryShadowPolicy,
            )
            if (planarMirrorPass.setShadowingEnabled(mirrorShadows)) {
                planarMirrorTargetValid = false
            }
            val waterPlanarReflectionShadows = FilamentRenderPolicy.shouldUseWaterPlanarReflectionShadows(
                sunShadowsActive = enabled,
                deviceTier = deviceTier,
                batterySaver = effectiveBatterySaver,
                powerPolicy = effectiveSecondaryShadowPolicy,
            )
            if (waterPlanarReflectionPass.setShadowingEnabled(waterPlanarReflectionShadows)) {
                waterPlanarReflectionTargetValid = false
            }
            val l = FloatArray(3)
            val u = FloatArray(3)
            camera.getLeftVector(l)
            camera.getUpVector(u)
            val shadowFar = WorldRenderOptimization.resolveFilamentSunShadowFar(
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                deviceTier = deviceTier,
                budgetTier = budget.tier,
                batterySaverEnabled = effectiveBatterySaver,
                cameraFar = CAMERA_FAR,
            )
            val options = resolveSunShadowOptions(
                activeWidth, activeHeight, CAMERA_NEAR, shadowFar, CAMERA_FAR,
                SHADOW_SPLIT_EXPONENT_DEFAULT,
                Vec3(-lighting.lightDir[0], -lighting.lightDir[1], -lighting.lightDir[2]),
                Vec3(u[0], u[1], u[2]), Vec3(l[0], l[1], l[2]),
                resolutionScale = shadowResolutionScale,
            )
            val sunInst = lm.getInstance(sunEntity)
            if (sunInst == 0) return
            val maxMapSize = FilamentRenderPolicy.resolveShadowMapMaxSize(
                shadowDetail = effectiveShadowDetail,
                gpuOverloaded = gpuOverloaded,
                batterySaver = effectiveBatterySaver,
                deviceTier = deviceTier,
            )
            val quantizedMapSize = quantizeSunShadowMapSize(options.mapSize, maxMapSize)
            val contactShadows = FilamentRenderPolicy.resolveSunContactShadowsEnabled(
                shadowDetail = effectiveShadowDetail,
                sunShadowsActive = enabled,
                gpuOverloaded = gpuOverloaded,
                batterySaver = effectiveBatterySaver,
                deviceTier = deviceTier,
            )
            val applied = appliedSunShadowOptions
            val needsOptions = shouldApplySunShadowOptions(
                enabled = enabled,
                applied = applied,
                quantizedMapSize = quantizedMapSize,
                appliedCascades = appliedSunCascades,
                cascades = cascades,
                appliedContactShadows = appliedSunContactShadows,
                contactShadows = contactShadows,
                appliedShadowFar = appliedSunShadowFar,
                shadowFar = shadowFar,
                splitFractions = options.splitFractions,
            )
            if (needsOptions) {
                val clampedCascades = cascades.coerceIn(1, 4)
                val cascadeSplitPositions =
                    FilamentRenderPolicy.selectCascadeSplitPositions(options.splitFractions, clampedCascades)
                val shadowOptions = buildSunShadowOptions(
                    requestedMapSize = options.mapSize,
                    maxMapSize = maxMapSize,
                    cascades = clampedCascades,
                    splitFractions = options.splitFractions,
                    cascadeSplitPositions = cascadeSplitPositions,
                    shadowFar = shadowFar,
                    contactShadows = contactShadows,
                )
                lm.setShadowOptions(sunInst, shadowOptions)
                appliedSunShadowOptions = options.copy(mapSize = quantizedMapSize)
                appliedSunCascades = cascades
                appliedSunMaxMapSize = maxMapSize
                appliedSunContactShadows = contactShadows
                appliedSunShadowFar = shadowFar
            }
            if (appliedSunShadowCaster != enabled) {
                lm.setShadowCaster(sunInst, enabled)
                appliedSunShadowCaster = enabled
            }
            stats = stats.copy(sunShadowsActive = enabled)
        }
    }

    /**
     * Glow / bloom sync (design §6, E-5): Filament 1.81's built-in bloom
     * (`View.setBloomOptions`, `Options.h:271–383` at v1.81.0), NOT a custom
     * extract/blur/combine chain. The options come from the viewer
     * `RenderGlow*` defaults ([resolveGlowBloom]): strength 0.325,
     * resolution 512, 4 blur levels, ADD blend, threshold on — the 1.0
     * threshold is the mechanism that selects glowing faces, because the
     * trunk's unlit materials already add `uGlow` to the fragment colour
     * (`prim.mat:54`), pushing glowing faces over 1.0. Runs on the ~1/s
     * environment cadence, not per frame: the options only move when the
     * glow flag flips, so the apply is gated on the last applied options.
     * World materials bind `uOutputLinear = 1f` and emit linear HDR radiance,
     * so the main 3D view keeps post-processing enabled under all tone mapper
     * and quality combinations — Filament's `ColorGrading` stage always
     * performs linear-to-sRGB encoding (even under `ToneMapperCurve.LINEAR`
     * with optional bloom, DoF, TAA/SSR, FXAA, dynamic resolution, and
     * temporal dithering disabled).
     */
    fun isArCoreAllowedOnRenderThread(): Boolean = with(host) {
        CameraPassthroughPolicy.isArCoreAllowedForPerformanceBudget(
            deviceTier = deviceTier,
            isSevereAdaptiveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
    }

    fun desiredWindowSwapChainFlags(): Long {
        with(host) {
            val backend = when {
                !cinematicLook.studioBackdrop.isTransparentPassthrough -> CameraPassthroughBackend.NONE
                shouldUseArCoreBackdrop -> CameraPassthroughBackend.ARCORE_6DOF
                else -> CameraPassthroughBackend.CAMERAX_2D
            }
            return CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = backend,
                translucentBlendSupported = postProcessingSupported,
            )
        }
    }

    fun syncStudioBackdrop(mode: StudioBackdropMode) {
        with(host) {
            val arCoreBackdropActive = mode.isTransparentPassthrough && shouldUseArCoreBackdrop
            val transparentActive = mode.isTransparentPassthrough && !arCoreBackdropActive && postProcessingSupported
            val desiredFlags = desiredWindowSwapChainFlags()
            val swapChainFlagsChanged = appliedWindowSwapChainFlags != desiredFlags
            val backdropVisualsChanged =
                appliedStudioBackdrop != mode ||
                    appliedTransparentPassthrough != transparentActive ||
                    appliedArCoreBackdrop != arCoreBackdropActive
            if (!backdropVisualsChanged && !swapChainFlagsChanged && !swapChainCoordinator.hasPendingWindowCreate) {
                return
            }
            if (backdropVisualsChanged) {
                appliedStudioBackdrop = mode
                appliedTransparentPassthrough = transparentActive
                appliedArCoreBackdrop = arCoreBackdropActive

                if (transparentActive) {
                    val prev = studioSkybox
                    studioSkybox = null
                    scene.skybox = null
                    if (prev != null) engine.destroySkybox(prev)
                    view.blendMode = View.BlendMode.TRANSLUCENT
                    renderer.clearOptions = Renderer.ClearOptions().apply {
                        clear = true
                        clearColor = doubleArrayOf(0.0, 0.0, 0.0, 0.0)
                        discard = true
                    }
                } else if (arCoreBackdropActive) {
                    val prev = studioSkybox
                    studioSkybox = null
                    scene.skybox = null
                    if (prev != null) engine.destroySkybox(prev)
                    // Dual-view ARCore HDR passthrough: Pass 1 renders the opaque un-post-processed
                    // camera background View; Pass 2 composites this HDR post-processed View with
                    // TRANSLUCENT blendMode and clear = false so 3D geometry and shadow catchers
                    // alpha-composite over un-shifted camera pixels.
                    view.blendMode = View.BlendMode.TRANSLUCENT
                    renderer.clearOptions = Renderer.ClearOptions().apply {
                        clear = false
                        clearColor = doubleArrayOf(0.0, 0.0, 0.0, 0.0)
                        discard = true
                    }
                } else {
                    view.blendMode = View.BlendMode.OPAQUE
                    renderer.clearOptions = Renderer.ClearOptions().apply {
                        clear = false
                        clearColor = doubleArrayOf(0.0, 0.0, 0.0, 1.0)
                        discard = true
                    }
                    if (mode.overridesWorldSky && !mode.isTransparentPassthrough) {
                        val prev = studioSkybox
                        val linearRgb = resolveStudioBackdropLinearColor(mode)
                        val next = Skybox.Builder()
                            .color(linearRgb[0], linearRgb[1], linearRgb[2], 1f)
                            .build(engine)
                        scene.skybox = next
                        studioSkybox = next
                        if (prev != null) engine.destroySkybox(prev)
                    } else {
                        val prev = studioSkybox
                        studioSkybox = null
                        scene.skybox = reflections.activeSkybox
                        if (prev != null) engine.destroySkybox(prev)
                    }
                }
                syncActiveSecondaryViews()
            }

            if (swapChainFlagsChanged || swapChainCoordinator.hasPendingWindowCreate) {
                val holder = attachedSurface?.holder
                if (holder != null &&
                    holder.surface.isValid &&
                    (swapChainCoordinator.windowSwapChain != null || swapChainCoordinator.hasPendingWindowCreate)
                ) {
                    val _ = swapChainCoordinator.onSurfaceCreated {
                        createSwapChainGuarded(
                            isDestroyed = destroyed || attachedSurface?.holder !== holder,
                            isSurfaceValid = holder.surface?.isValid == true,
                            create = { engine.createSwapChain(holder.surface, desiredFlags) },
                            onFailure = { t ->
                                android.util.Log.w("WorldRenderer", "Failed to recreate window Filament SwapChain for studio backdrop", t)
                            },
                        )?.also {
                            appliedWindowSwapChainFlags = desiredFlags
                        }
                    }
                }
            }
        }
    }

    /**
     * Step optional ARCore 6DoF session, Filament camera alignment, ground shadow-catcher plane,
     * placement ring, and Environmental HDR light estimation on the Filament render thread.
     */
    fun syncArCorePassthroughFrame(
        dt: Float,
        avatarFootPos: Vec3,
    ) {
        with(host) {
            val shouldRunArCore =
                cinematicLook.studioBackdrop.isTransparentPassthrough &&
                    shouldUseArCoreBackdrop

            if (!shouldRunArCore) {
                teardownArCorePassthroughResources()
                return
            }

            val bridge = arCoreEglBridge ?: ArCoreEglFrameBridge(context).also { arCoreEglBridge = it }
            if (!bridge.isReady) {
                val startResult = bridge.ensureStartedBounded(
                    initialWidth = viewportWidth,
                    initialHeight = viewportHeight,
                    lightEstimationEnabled = arCoreLiveLightMatchRequested,
                )
                if (startResult is ArCoreBridgeStepResult.Failed) {
                    teardownArCorePassthroughResources()
                    arCorePassthroughRequested = false
                    onArCoreSessionError?.invoke(startResult.message)
                    return
                }
                if (!bridge.isReady) {
                    return
                }
            }

            val layer = arCoreSceneLayer ?: ArCoreFilamentSceneLayer(
                context = context,
                engine = engine,
                scene = scene,
                flatMaterialProvider = { materials.flat },
            ).also { arCoreSceneLayer = it }

            if (!layer.ensureInitialized(
                    cameraTextureId = bridge.cameraTextureId,
                    initialWidth = bridge.activeStreamWidth,
                    initialHeight = bridge.activeStreamHeight,
                )
            ) {
                teardownArCorePassthroughResources()
                arCorePassthroughRequested = false
                onArCoreSessionError?.invoke("ARCore Filament materials or camera texture unavailable")
                return
            }

            if (!arCoreSessionActive) {
                layer.setVisible(true)
                arCoreSessionActive = true
                arCoreConsecutiveTransferErrors = 0
            }

            val displayRotation = attachedSurface?.display?.rotation ?: android.view.Surface.ROTATION_0
            val resetRequested = arCoreResetAnchorRequested
            if (resetRequested) {
                arCoreResetAnchorRequested = false
            }
            val tapX = pendingArCoreTapX
            val tapY = pendingArCoreTapY
            if (tapX.isFinite() && tapY.isFinite()) {
                pendingArCoreTapX = Float.NaN
                pendingArCoreTapY = Float.NaN
            }

            val stepResult = bridge.stepFrameBounded(
                displayRotation = displayRotation,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                near = CAMERA_NEAR,
                far = CAMERA_FAR,
                dtSeconds = dt,
                extractLightEstimate = arCoreLiveLightMatchRequested,
                resetAnchor = resetRequested,
                tapX = tapX,
                tapY = tapY,
            )

            val payload = ArCorePassthroughSession.handleBridgeStepResult(
                result = stepResult,
                onTeardownAndDisable = {
                    teardownArCorePassthroughResources()
                    arCorePassthroughRequested = false
                },
                onSessionError = { message ->
                    onArCoreSessionError?.invoke(message)
                },
            ) ?: return

            payload.acquiredBuffer?.let { acquired ->
                val submitted = layer.submitCameraHardwareBuffer(
                    hardwareBuffer = acquired.hardwareBuffer,
                    width = acquired.width,
                    height = acquired.height,
                    releaseExecutor = bridge.bufferReleaseExecutor,
                    onReleased = Runnable { acquired.release() },
                )
                var transferFailedOver = false
                arCoreConsecutiveTransferErrors = ArCorePassthroughSession.recordCameraTransferOutcome(
                    submitted = submitted,
                    consecutiveErrors = arCoreConsecutiveTransferErrors,
                    onFailover = { message ->
                        teardownArCorePassthroughResources()
                        arCorePassthroughRequested = false
                        onArCoreSessionError?.invoke(message)
                        transferFailedOver = true
                    },
                )
                if (transferFailedOver) return
            }

            val snapshot = payload.snapshot
            if (snapshot.trackingStatus != lastReportedArCoreTracking) {
                lastReportedArCoreTracking = snapshot.trackingStatus
                onArCoreTrackingStatusChanged?.invoke(snapshot.trackingStatus)
            }

            layer.updateCameraBackgroundUvs(snapshot.transformedUvCoords)
            layer.updateGroundAnchorVisuals(
                avatarFootPos = avatarFootPos,
                avatarScale = snapshot.avatarScale,
                isAnchored = snapshot.isAnchored,
                hasDetectedPlane = snapshot.hasDetectedPlane,
            )

            val modelMatrix = ArCoreCoordinateBridge.computeFilamentCameraModelMatrix(
                cameraMatrixAr = snapshot.cameraPoseMatrixAr,
                anchorMatrixAr = snapshot.anchorMatrixAr,
                avatarFootPos = avatarFootPos,
                yawOffsetRad = snapshot.anchorYawOffsetRad,
                avatarScale = snapshot.avatarScale,
            )
            val projMatrix = ArCoreCoordinateBridge.floatMatrixToDouble(snapshot.projectionMatrixAr)
            arCoreCustomProjection = projMatrix
            camera.setModelMatrix(modelMatrix)
            camera.setCustomProjection(projMatrix, CAMERA_NEAR.toDouble(), CAMERA_FAR.toDouble())
            camPos[0] = modelMatrix[12].toFloat()
            camPos[1] = modelMatrix[13].toFloat()
            camPos[2] = modelMatrix[14].toFloat()

            if (arCoreLiveLightMatchRequested) {
                val estimate = snapshot.lightEstimate
                if (estimate != null) {
                    applyArCoreHdrLightEstimate(estimate, dt)
                }
            } else if (arCoreLightingOverrideActive) {
                bridge.resetLightSmoother()
                restoreLightingAfterArCore()
            }
        }
    }

    fun teardownArCorePassthroughResources() {
        with(host) {
            teardownArCorePassthroughLifecycle(
                hasActiveSession = arCoreSessionActive ||
                    arCoreEglBridge != null ||
                    arCoreCustomProjection != null ||
                    lastReportedArCoreTracking != ArCoreTrackingStatus.INACTIVE,
                hasSceneLayer = arCoreSceneLayer != null,
                hasLightingOverride = arCoreLightingOverrideActive,
                pauseAndCloseSession = {
                    arCoreEglBridge?.release()
                    arCoreEglBridge = null
                    arCoreSessionActive = false
                    arCoreConsecutiveTransferErrors = 0
                    arCoreCustomProjection = null
                    lastAppliedFov = -1.0
                },
                destroySceneLayer = {
                    arCoreSceneLayer?.setVisible(false)
                    val _ = arCoreSceneLayer?.destroy()
                    arCoreSceneLayer = null
                },
                resetTrackingStatus = {
                    if (lastReportedArCoreTracking != ArCoreTrackingStatus.INACTIVE) {
                        lastReportedArCoreTracking = ArCoreTrackingStatus.INACTIVE
                        onArCoreTrackingStatusChanged?.invoke(ArCoreTrackingStatus.INACTIVE)
                    }
                },
                restoreLighting = ::restoreLightingAfterArCore,
            )
        }
    }

    private fun applyArCoreHdrLightEstimate(
        estimate: ArCoreHdrLightEstimate,
        dtSeconds: Float,
    ) {
        with(host) {
            val sunInst = lm.getInstance(sunEntity)
            if (sunInst != 0) {
                val nextShadowCaster = applyArCoreSunLightEstimate(
                    estimate = estimate,
                    shadowDetail = effectiveShadowDetail,
                    gpuOverloaded = framePacing.isGpuOverloaded,
                    batterySaver = effectiveBatterySaver,
                    cascadeReduction = currentBudget.sunCascadeReduction,
                    deviceTier = deviceTier,
                    appliedSunShadowCaster = appliedSunShadowCaster,
                    setDirection = { dx, dy, dz -> lm.setDirection(sunInst, dx, dy, dz) },
                    setColor = { r, g, b -> lm.setColor(sunInst, r, g, b) },
                    setIntensity = { lux -> lm.setIntensity(sunInst, lux) },
                    setShadowCaster = { enabled -> lm.setShadowCaster(sunInst, enabled) },
                )
                appliedSunShadowCaster = nextShadowCaster
                appliedSunIntensity = estimate.intensityLux
            }
            if (effectiveDynamicSkyIbl && currentPowerLoadPolicy().allowDynamicIblRebuilds) {
                if (ibl.updateThrottledShOverride(
                        engine = engine,
                        scene = scene,
                        reflections = activeLocalProbeTexture ?: reflections.reflections,
                        shOverride = estimate.shCoefficients,
                        dtSeconds = dtSeconds,
                    )
                ) {
                    stats = stats.copy(iblRebuilds = ibl.rebuilds)
                }
            }
            arCoreLightingOverrideActive = true
        }
    }

    private fun restoreLightingAfterArCore() {
        with(host) {
            arCoreLightingOverrideActive = false
            val _ = ibl.updateReflections(
                engine = engine,
                scene = scene,
                reflections = activeLocalProbeTexture ?: reflections.reflections,
                shOverride = activeLocalProbeSh,
                transitionSeconds = 0f,
            )
            lastEnv = 0L
        }
    }

    /**
     * Synchronize the client-only 3-point studio portrait lighting rig: up to three
     * non-shadow-casting Filament point lights (Key, Fill, Rim) positioned in spherical
     * coordinates around the subject focus, resolved by [StudioLight] with RGB gel
     * mixing and thermal intensity capping. Entities are local render state only — never
     * sent to the grid — and inactive or budget-trimmed slots are destroyed cleanly.
     *
     * Returns the remaining local-light budget (`maxFilamentLocalLights - activeStudioLightCount`,
     * clamped to `>= 0`) for world prim local lights on this frame.
     */
    fun syncStudioLight(
        state: StudioLightState,
        pose: CameraPose,
        maxFilamentLocalLights: Int,
        powerPolicy: FilamentPowerLoadPolicy,
    ): Int {
        with(host) {
            val maxAllowedLights = allowedFilamentStudioLightCount(
                maxFilamentLocalLights = maxFilamentLocalLights,
                powerPolicy = powerPolicy,
                deviceTier = deviceTier,
            )
            val resolved = if (maxAllowedLights > 0) {
                StudioLight.resolveAll(
                    state = state,
                    eye = pose.eye,
                    target = pose.center,
                    up = pose.up,
                    thermalThrottling = powerPolicy.thermalThrottling,
                )
            } else {
                emptyList()
            }
            val partition = partitionFilamentStudioLights(
                resolvedStudioLights = resolved,
                maxFilamentLocalLights = maxFilamentLocalLights,
                powerPolicy = powerPolicy,
                deviceTier = deviceTier,
            )
            _studioLightThermalCapActive.value = syncStudioLightPool(
                pool = studioLightEntities,
                resolvedLights = partition.keptStudioLights,
                createLight = { light ->
                    val entity = EntityManager.get().create()
                    LightManager.Builder(LightManager.Type.POINT)
                        .position(light.position.x, light.position.y, light.position.z)
                        .color(light.colorR, light.colorG, light.colorB)
                        .intensityCandela(light.intensityCandela)
                        .falloff(light.falloffMeters)
                        .castShadows(false)
                        .build(engine, entity)
                    scene.addEntity(entity)
                    entity
                },
                updateLight = { entity, light ->
                    val instance = lm.getInstance(entity)
                    if (instance != 0) {
                        lm.setPosition(instance, light.position.x, light.position.y, light.position.z)
                        lm.setColor(instance, light.colorR, light.colorG, light.colorB)
                        lm.setIntensityCandela(instance, light.intensityCandela)
                        lm.setFalloff(instance, light.falloffMeters)
                    }
                },
                destroyLight = { entity ->
                    scene.remove(entity)
                    lm.destroy(entity)
                    engine.destroyEntity(entity)
                    EntityManager.get().destroy(entity)
                },
            )
            return partition.remainingWorldLocalLights
        }
    }

    internal fun resolveEffectiveAdaptiveExposure(
        powerPolicy: FilamentPowerLoadPolicy = host.currentPowerLoadPolicy(),
    ): Boolean = resolveFilamentAdaptiveExposureEnabled(
        requestedEnabled = host.adaptiveExposureEnabled,
        deviceTier = host.deviceTier,
        powerPolicy = powerPolicy,
    )

    /**
     * Advance [AdaptiveExposure] every frame from camera-enclosing local reflection probe SH
     * irradiance, budgeted nearby local lights, and the global EEP sky baseline, then push
     * `Camera.setExposure` only when the quantized exposure plan moves.
     */
    fun syncAdaptiveExposure(
        dt: Float,
        pose: CameraPose,
        powerPolicy: FilamentPowerLoadPolicy = host.currentPowerLoadPolicy(),
    ) {
        with(host) {
            val effectiveAdaptiveExposure = resolveEffectiveAdaptiveExposure(powerPolicy)
            val luminanceProxy = if (effectiveAdaptiveExposure) {
                val eye = pose.eye
                val center = pose.center
                val localLightLum = localLightsExposureLuminance(
                    lights = lightSpecsScratch,
                    camX = eye.x,
                    camY = eye.y,
                    camZ = eye.z,
                    fwdX = center.x - eye.x,
                    fwdY = center.y - eye.y,
                    fwdZ = center.z - eye.z,
                )
                localExposureLuminanceProxy(
                    ambient = lighting.ambient,
                    lightColor = lighting.lightColor,
                    probeSh = activeLocalProbeSh,
                    localProbeAmbiance = localProbeAmbiance.currentAmbiance,
                    localLightLuminance = localLightLum,
                )
            } else {
                null
            }
            adaptiveExposureEv = updateAdaptiveExposureForSky(
                adaptiveExposure = adaptiveExposure,
                enabled = effectiveAdaptiveExposure,
                lighting = lighting,
                dtSeconds = dt,
                sky = latestEnvSample.sky,
                look = cinematicLook,
                luminanceProxyOverride = luminanceProxy,
            )
            syncCameraExposure(powerPolicy)
        }
    }

    /** Synchronize Filament camera exposure via [applyCameraExposureForSky]. */
    fun syncCameraExposure(
        powerPolicy: FilamentPowerLoadPolicy = host.currentPowerLoadPolicy(),
    ) {
        with(host) {
            val effectiveAdaptiveExposure = resolveEffectiveAdaptiveExposure(powerPolicy)
            if (!effectiveAdaptiveExposure) {
                adaptiveExposure.reset()
                adaptiveExposureEv = 0f
            }
            appliedCameraExposurePlan = applyCameraExposureForSky(
                camera,
                appliedCameraExposurePlan,
                effectiveAdaptiveExposure,
                adaptiveExposureEv,
                appliedDofEnabled,
                cinematicLook,
                latestEnvSample.sky,
            )
        }
    }

    /**
     * Push live Depth of Field focal distance updates directly to Filament's [Camera] when the
     * distance changes beyond [CinematicLook.DOF_FOCUS_UPDATE_THRESHOLD_METERS], decoupled from
     * [ColorGrading] LUT rebuild checks so continuous zoom/orbit stays interactive.
     */
    private fun syncLiveDofFocusDistance(targetFocusDistanceMeters: Float) {
        with(host) {
            if (!appliedDofEnabled) return
            if (!CinematicLook.shouldUpdateLiveDofFocusDistance(appliedDofFocusDistanceMeters, targetFocusDistanceMeters)) {
                return
            }
            appliedDofFocusDistanceMeters = targetFocusDistanceMeters
            _liveDofFocusDistanceMeters.value = targetFocusDistanceMeters
            camera.setFocusDistance(targetFocusDistanceMeters)
        }
    }

    private fun buildColorGrading(
        grade: ResolvedCinematicGrade,
        requestedLutQuality: ColorGradingLutQuality,
    ): ColorGrading {
        with(host) {
            val toneMapper: ToneMapper = when (grade.toneMapper) {
                ToneMapperCurve.LINEAR -> ToneMapper.Linear()
                ToneMapperCurve.ACES -> ToneMapper.ACES()
                ToneMapperCurve.FILMIC -> ToneMapper.Filmic()
                ToneMapperCurve.AGX -> ToneMapper.Agx(ToneMapper.Agx.AgxLook.NONE)
                ToneMapperCurve.AGX_PUNCHY -> ToneMapper.Agx(ToneMapper.Agx.AgxLook.PUNCHY)
                ToneMapperCurve.AGX_GOLDEN -> ToneMapper.Agx(ToneMapper.Agx.AgxLook.GOLDEN)
                ToneMapperCurve.PBR_NEUTRAL -> ToneMapper.PBRNeutral()
                ToneMapperCurve.NEUTRAL -> ToneMapper.Generic()
            }
            val threeWay = CinematicLook.threeWayWeights(grade)
            val lutQuality = when (requestedLutQuality) {
                ColorGradingLutQuality.MEDIUM -> ColorGrading.QualityLevel.MEDIUM
                ColorGradingLutQuality.HIGH -> ColorGrading.QualityLevel.HIGH
                ColorGradingLutQuality.ULTRA -> ColorGrading.QualityLevel.ULTRA
            }
            return ColorGrading.Builder()
                .quality(lutQuality)
                .gamutMapping(true)
                .toneMapper(toneMapper)
                .exposure(grade.exposureEv)
                .contrast(grade.contrast)
                .saturation(grade.saturation)
                .whiteBalance(grade.temperature, grade.tint)
                .shadowsMidtonesHighlights(
                    threeWay.shadows,
                    threeWay.midtones,
                    threeWay.highlights,
                    threeWay.ranges,
                )
                .build(engine)
        }
    }

    /**
     * Synchronize Filament bloom, Depth of Field, and unified HDR [ColorGrading] on the main
     * [View]. All presets run through the same [ColorGrading.Builder] path with LUT quality,
     * gamut mapping, and temporal dithering resolved from [WorldRenderOptimization.resolveColorGradingOutputProfile],
     * while dynamic adaptive exposure is applied on the Filament [Camera] via [syncCameraExposure].
     */
    fun syncGlow() {
        with(host) {
            val powerPolicy = currentPowerLoadPolicy()
            syncCameraExposure(powerPolicy)
            val cubemapCaptureActive = cubemapPoseOverride != null
            val tierPolicy = RenderTierPolicy.forTier(deviceTier)
            val capOptionalPostFx = !powerPolicy.allowOptionalPostFx || tierPolicy.capOptionalPostFx
            val grade = CinematicLook.resolveForSky(cinematicLook, latestEnvSample.sky)
            val comparison = cinematicLookComparison.sanitized()
            val referenceLook = comparison.referenceLook
            val referenceGrade = referenceLook?.let { CinematicLook.resolveForSky(it, latestEnvSample.sky) }
            val effectiveFocusDistance = if (grade.dofEnabled && !capOptionalPostFx && !cubemapCaptureActive) {
                resolveLiveDofFocusDistanceForFrame(
                    grade = grade,
                    nowNanos = System.nanoTime(),
                )
            } else {
                grade.dofFocusDistanceMeters
            }
            val plan = FilamentRenderPolicy.resolvePostProcess(
                glowOn = glowOn && !capOptionalPostFx && !cubemapCaptureActive,
                auroraSettings = auroraSettings,
                auroraFrame = latestAuroraFrame,
                filter = renderDebugFilter,
                powerPolicy = powerPolicy,
                toneMapper = grade.toneMapper,
                bloomAnamorphism = grade.bloomAnamorphism,
                bloomLensFlare = grade.bloomLensFlare,
                visualComfort = effectiveVisualComfortSettings(),
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                dynamicResolutionActive = appliedDynamicResolutionEnabled,
                dynamicResolutionMinScale = appliedDynamicResolutionMinScale,
            )
            val telemetry = displayPowerMonitor.telemetry.value
            val powerState = telemetry.powerState
            val colorGradingProfile = WorldRenderOptimization.resolveColorGradingOutputProfile(
                phototoolsGradingActive = grade.colorGradingActive,
                displayWideColorGamut = telemetry.isWideColorGamut,
                batterySaverEnabled = powerPolicy.batterySaverEnabled,
                osPowerSaveMode = powerState.osPowerSaveMode,
                thermalThrottling = powerPolicy.thermalThrottling,
                thermalTier = appliedThermalTier,
                deviceTier = deviceTier,
            )
            val sharedViewDithering = FilamentRenderPolicy.resolveViewBufferAndDithering(
                deviceTier = deviceTier,
                postProcessingSupported = postProcessingSupported,
                reducedQuality = !powerPolicy.allowHighViewQuality,
            ).dithering
            val resolvedDithering = WorldRenderOptimization.resolveViewDithering(
                viewQualityDithering = tierPolicy.dithering,
                colorGradingTemporalDitheringEnabled = colorGradingProfile.temporalDitheringEnabled,
                cubemapCaptureActive = cubemapCaptureActive,
                sharedViewDithering = sharedViewDithering,
                spatialUpscalingActive = appliedDynamicResolutionFsrActive,
            )
            val qualityRequiresPost = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = antiAliasingMode,
                ssaoQuality = ssaoQuality,
                ssrEnabled = ssrEnabled,
                dynamicSkyIbl = effectiveDynamicSkyIbl,
                postProcessingActive = postProcessingSupported,
                batterySaverEnabled = powerPolicy.batterySaverEnabled,
                thermalThrottling = powerPolicy.thermalThrottling || powerPolicy.conserveMode,
                dynamicResolutionActive = appliedDynamicResolutionEnabled,
                fsrUpscalingActive = appliedDynamicResolutionFsrActive,
                deviceTier = deviceTier,
                gpuOverloaded = powerPolicy.gpuOverloaded,
                fxaaSupported = postProcessingSupported,
                postProcessingSupported = postProcessingSupported,
                cubemapCaptureActive = cubemapCaptureActive,
                terrainTriplanarRequested = terrainTriplanarEnabled,
                volumetricCloudsRequested = volumetricCloudsEnabled,
            ).requiresPostProcessing
            val vignettePlan = FilamentRenderPolicy.resolveVignette(
                enabled = grade.vignetteEnabled && !cubemapCaptureActive,
                midPoint = grade.vignetteMidPoint,
                roundness = grade.vignetteRoundness,
                feather = grade.vignetteFeather,
                deviceTier = deviceTier,
                capOptionalPostFx = capOptionalPostFx || cubemapCaptureActive,
                powerPolicy = powerPolicy,
            )
            val gradeRequiresPost =
                grade.colorGradingActive ||
                    (grade.dofEnabled && !capOptionalPostFx && !cubemapCaptureActive) ||
                    vignettePlan.enabled
            val postRequiredByPasses = (plan.bloomEnabled && plan.postProcessingEnabled) || gradeRequiresPost || qualityRequiresPost
            val dofPlan = FilamentRenderPolicy.resolveDepthOfField(
                requestedEnabled = grade.dofEnabled && postRequiredByPasses && !cubemapCaptureActive,
                deviceTier = deviceTier,
                thermalThrottling = appliedThermalTier != ThermalHeadroomTier.NORMAL,
                capOptionalPostFx = capOptionalPostFx || cubemapCaptureActive,
                powerPolicy = powerPolicy,
                cocScale = grade.dofCocScale,
            )
            val pendingUltraPromotion =
                appliedColorGradingKey != null &&
                    appliedColorGradingKey?.lutQuality != colorGradingProfile.lutQuality
            val candidateReferenceKey = referenceGrade?.let {
                WorldRenderOptimization.buildColorGradingKey(
                    grade = it,
                    lutQuality = colorGradingProfile.lutQuality,
                    wideColorGamutEnabled = colorGradingProfile.wideColorGamutEnabled,
                )
            }
            if (
                !pendingUltraPromotion &&
                !lookCompareDelegate.isComparisonDirty(comparison, candidateReferenceKey) &&
                appliedPostProcessPlan == plan &&
                appliedCinematicGrade == grade &&
                appliedColorGradingProfile == colorGradingProfile &&
                appliedViewDithering == resolvedDithering &&
                appliedQualityPostRequiresPost == qualityRequiresPost &&
                appliedPostFxCapped == capOptionalPostFx &&
                appliedCubemapCaptureActive == cubemapCaptureActive &&
                appliedDofPlan == dofPlan &&
                appliedVignettePlan == vignettePlan
            ) {
                if (!capOptionalPostFx && !cubemapCaptureActive) {
                    syncLiveDofFocusDistance(effectiveFocusDistance)
                }
                return
            }
            val prevColorGradingProfile = appliedColorGradingProfile
            val prevQualityRequiresPost = appliedQualityPostRequiresPost
            val prevBloomEnabled = appliedBloomEnabled
            val prevViewDithering = appliedViewDithering

            val bloomDirty = appliedPostProcessPlan != plan
            if (bloomDirty) {
                appliedPostProcessPlan = plan
                val bloom = View.BloomOptions()
                if (plan.bloomEnabled && plan.postProcessingEnabled) {
                    bloom.enabled = true
                    bloom.strength = plan.bloomStrength
                    bloom.resolution = plan.bloomResolution
                    bloom.levels = plan.bloomLevels
                    bloom.threshold = plan.bloomThreshold
                    bloom.highlight = plan.bloomHighlightClamp
                    // Filament 1.82.0 Android Java View.BloomOptions does not yet bridge C++ BloomOptions::anamorphism;
                    // plan.bloomAnamorphism remains resolved and clamped in FilamentPostProcessPlan for future JNI exposure.
                    bloom.lensFlare = plan.bloomLensFlare
                    bloom.blendMode = if (plan.bloomAdditive) {
                        View.BloomOptions.BlendMode.ADD
                    } else {
                        View.BloomOptions.BlendMode.INTERPOLATE
                    }
                } else {
                    bloom.enabled = false
                }
                view.setBloomOptions(bloom)
                appliedBloomEnabled = bloom.enabled
            }

            val dofEnabled = dofPlan.enabled
            val dofOptionsDirty = !appliedDofInitialized || appliedDofPlan != dofPlan
            if (dofOptionsDirty) {
                val dof = View.DepthOfFieldOptions()
                dof.enabled = dofPlan.enabled
                dof.cocScale = dofPlan.cocScale
                dof.filter = when (dofPlan.filter) {
                    FilamentDofFilter.NONE -> View.DepthOfFieldOptions.Filter.NONE
                    FilamentDofFilter.MEDIAN -> View.DepthOfFieldOptions.Filter.MEDIAN
                }
                dof.nativeResolution = dofPlan.nativeResolution
                dof.foregroundRingCount = dofPlan.foregroundRingCount
                dof.backgroundRingCount = dofPlan.backgroundRingCount
                dof.fastGatherRingCount = dofPlan.fastGatherRingCount
                dof.maxForegroundCOC = dofPlan.maxForegroundCoc
                dof.maxBackgroundCOC = dofPlan.maxBackgroundCoc
                appliedDofEnabled = dof.enabled
                appliedDofPlan = dofPlan
                appliedDofInitialized = true
                syncCameraExposure(powerPolicy)
                if (dof.enabled) {
                    appliedDofFocusDistanceMeters = effectiveFocusDistance
                    _liveDofFocusDistanceMeters.value = effectiveFocusDistance
                    camera.setFocusDistance(effectiveFocusDistance)
                }
                view.setDepthOfFieldOptions(dof)
            } else if (dofEnabled) {
                syncLiveDofFocusDistance(effectiveFocusDistance)
            }

            if (appliedVignettePlan != vignettePlan) {
                val vignette = View.VignetteOptions()
                vignette.enabled = vignettePlan.enabled
                vignette.midPoint = vignettePlan.midPoint
                vignette.roundness = vignettePlan.roundness
                vignette.feather = vignettePlan.feather
                vignette.color = floatArrayOf(
                    vignettePlan.colorR,
                    vignettePlan.colorG,
                    vignettePlan.colorB,
                    vignettePlan.colorA,
                )
                view.setVignetteOptions(vignette)
                appliedVignettePlan = vignettePlan
            }

            val nowNanos = System.nanoTime()
            val previousColorGradingKey = appliedColorGradingKey
            val candidateColorGradingKey = WorldRenderOptimization.buildColorGradingKey(
                grade = grade,
                lutQuality = colorGradingProfile.lutQuality,
                wideColorGamutEnabled = colorGradingProfile.wideColorGamutEnabled,
            )
            if (previousColorGradingKey != null && !previousColorGradingKey.hasSameGradingInputs(candidateColorGradingKey)) {
                lastColorGradingInputChangeNanos = nowNanos
            }
            val effectiveLutQuality = WorldRenderOptimization.resolveInteractiveColorGradingLutQuality(
                requestedLutQuality = colorGradingProfile.lutQuality,
                hasAppliedColorGrading = previousColorGradingKey != null,
                nowNanos = nowNanos,
                lastGradingInputChangeNanos = lastColorGradingInputChangeNanos,
            )
            val targetColorGradingKey = candidateColorGradingKey.copy(lutQuality = effectiveLutQuality)
            val effectiveColorGradingProfile = if (effectiveLutQuality == colorGradingProfile.lutQuality) {
                colorGradingProfile
            } else {
                colorGradingProfile.copy(lutQuality = effectiveLutQuality)
            }
            if (previousColorGradingKey != targetColorGradingKey) {
                val oldGrading = appliedColorGrading
                val newGrading = buildColorGrading(grade, effectiveLutQuality)
                lookCompareDelegate.onActiveColorGradingReplaced(view, oldGrading, newGrading, comparison.bypassActive)
                secondaryViews.forEachActive { role, secondaryView ->
                    if (role != SecondaryViewRole.SPLIT_WIPE_LEFT && secondaryView.colorGrading === oldGrading) {
                        secondaryView.colorGrading = view.colorGrading
                    }
                }
                appliedColorGrading = newGrading
                appliedColorGradingKey = targetColorGradingKey
                if (effectiveLutQuality == colorGradingProfile.lutQuality) {
                    lastColorGradingInputChangeNanos = null
                }
                if (oldGrading != null) {
                    engine.destroyColorGrading(oldGrading)
                }
            }
            lookCompareDelegate.syncReferenceAndActiveBinding(
                engine = engine,
                view = view,
                comparison = comparison,
                referenceGrade = referenceGrade,
                candidateReferenceKey = candidateReferenceKey,
                colorGradingProfile = colorGradingProfile,
                appliedColorGrading = appliedColorGrading,
                nowNanos = nowNanos,
                buildColorGrading = ::buildColorGrading,
                splitLeftView = secondaryViews.getOrNull(SecondaryViewRole.SPLIT_WIPE_LEFT),
            )

            if (appliedViewDithering != resolvedDithering) {
                view.dithering = when (resolvedDithering) {
                    FilamentDithering.TEMPORAL -> View.Dithering.TEMPORAL
                    FilamentDithering.NONE -> View.Dithering.NONE
                }
                appliedViewDithering = resolvedDithering
            }

            appliedCinematicGrade = grade
            appliedColorGradingProfile = effectiveColorGradingProfile
            appliedQualityPostRequiresPost = qualityRequiresPost
            appliedPostFxCapped = capOptionalPostFx
            appliedCubemapCaptureActive = cubemapCaptureActive

            val filamentViewRequiresPost =
                view.dynamicResolutionOptions.enabled ||
                    antiAliasingMode != AntiAliasingMode.NONE ||
                    resolvedDithering == FilamentDithering.TEMPORAL
            val targetPostProcessingEnabled = WorldRenderOptimization.resolveMainViewPostProcessingEnabled(
                bloomEnabled = plan.bloomEnabled && plan.postProcessingEnabled,
                colorGradingActive = grade.colorGradingActive || grade.toneMapper != ToneMapperCurve.LINEAR,
                dofEnabled = dofEnabled,
                taaOrSsrRequired = qualityRequiresPost,
                filamentViewRequiresPostProcessing = filamentViewRequiresPost,
                linearOutputRequiresSrgbEncode = true,
                postProcessingSupported = postProcessingSupported,
                vignetteEnabled = vignettePlan.enabled,
            )
            if (appliedPostProcessingEnabled != targetPostProcessingEnabled) {
                view.isPostProcessingEnabled = targetPostProcessingEnabled
                appliedPostProcessingEnabled = targetPostProcessingEnabled
            }
            syncActiveSecondaryViews()
            if (
                WorldRenderOptimization.shouldMarkQualityPostDirtyAfterGlowSync(
                    previousColorGradingProfile = prevColorGradingProfile,
                    nextColorGradingProfile = effectiveColorGradingProfile,
                    previousBloomEnabled = prevBloomEnabled,
                    nextBloomEnabled = appliedBloomEnabled,
                    previousViewDithering = prevViewDithering,
                    nextViewDithering = resolvedDithering,
                    previousQualityRequiresPost = prevQualityRequiresPost,
                    nextQualityRequiresPost = qualityRequiresPost,
                )
            ) {
                qualityPostDirty = true
            }
        }
    }

    /**
     * Synchronize Filament texture-sampler hardware anisotropic filtering (`0f..8f`) from the
     * active [GraphicsPreset], [deviceTier], Battery Saver toggle, conserve/GPU-overload load
     * policy, and thermal headroom tier, rebinding terrain detail slots and water normal maps
     * whenever the anisotropy level changes.
     */
    private fun syncAnisotropy() {
        with(host) {
            val powerPolicy = currentPowerLoadPolicy()
            val targetAnisotropy = WorldRenderOptimization.resolveAnisotropyLevel(
                requestedAnisotropyLevel = anisotropyLevel,
                batterySaverEnabled = powerPolicy.batterySaverEnabled,
                thermalTier = appliedThermalTier,
                thermalThrottling = powerPolicy.thermalThrottling,
                deviceTier = deviceTier,
                conserveMode = powerPolicy.conserveMode,
                gpuOverloaded = powerPolicy.gpuOverloaded,
            )
            // Publish #651: anisotropic sampling is per-fragment software work
            // on SwiftShader/llvmpipe; the preset's 4-8x taps over terrain/water
            // at grazing angles are a frame-time multiplier there. Off where
            // post-processing cannot run; real GPUs keep the preset level.
            val effectiveAnisotropy = if (postProcessingSupported) {
                targetAnisotropy
            } else {
                WorldRenderOptimization.MIN_ANISOTROPY_LEVEL
            }
            if (materials.setAnisotropy(effectiveAnisotropy)) {
                terrainCoordinator.rebindDetailSamplers()
                environmentRenderer.rebindWaterSamplers()
                waterPrimRenderer.rebindWaterSamplers()
            }
        }
    }

    /**
     * Dirty-tracked synchronization of Filament 1.81.1 anti-aliasing (`FXAA`/`TAA`/`MSAA`),
     * temporal dithering, shadow filtering (`PCF`/`PCSS` + `SoftShadowOptions`), Screen-Space
     * Ambient Occlusion (`AmbientOcclusionOptions`), and Screen-Space Reflections
     * (`ScreenSpaceReflectionsOptions`), respecting Battery Saver, GPU load step-down, and
     * thermal throttling.
     */
    fun syncQualityPostOptions() {
        with(host) {
            syncAnisotropy()
            val powerPolicy = currentPowerLoadPolicy()
            val motionVectorsSupported = engine.activeFeatureLevel >= Engine.FeatureLevel.FEATURE_LEVEL_1
            val sunBudget = currentBudget
            val sunGpuOverloaded = powerPolicy.gpuOverloaded || sunBudget.sunCascadeReduction > 0
            val sunCascades = FilamentRenderPolicy.resolveSunCascadeCount(
                shadowDetail = effectiveShadowDetail,
                gpuOverloaded = framePacing.isGpuOverloaded,
                batterySaver = powerPolicy.batterySaverEnabled,
                cascadeReduction = sunBudget.sunCascadeReduction,
                deviceTier = deviceTier,
            )
            val directionalContactShadowsActive = FilamentRenderPolicy.resolveSunContactShadowsEnabled(
                shadowDetail = effectiveShadowDetail,
                sunShadowsActive = sunShadowsEnabled(effectiveShadowDetail) && sunCascades > 0,
                gpuOverloaded = sunGpuOverloaded,
                batterySaver = powerPolicy.batterySaverEnabled,
                deviceTier = deviceTier,
            )
            val viewQuality = FilamentRenderPolicy.resolveViewQuality(
                dynamicSkyIbl = effectiveDynamicSkyIbl,
                deviceTier = deviceTier,
                powerPolicy = powerPolicy,
                dynamicResolutionActive = appliedDynamicResolutionEnabled,
                fsrUpscalingActive = appliedDynamicResolutionFsrActive,
                motionVectorsSupported = motionVectorsSupported,
                directionalContactShadowsActive = directionalContactShadowsActive,
                softShadowPcssRequested = softShadowPcssEnabled,
            )
            val cubemapCaptureActive = cubemapPoseOverride != null
            val profile = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = antiAliasingMode,
                ssaoQuality = ssaoQuality,
                ssrEnabled = ssrEnabled,
                dynamicSkyIbl = effectiveDynamicSkyIbl,
                postProcessingActive = postProcessingSupported,
                batterySaverEnabled = powerPolicy.batterySaverEnabled,
                thermalThrottling = powerPolicy.thermalThrottling || powerPolicy.conserveMode,
                dynamicResolutionActive = appliedDynamicResolutionEnabled,
                fsrUpscalingActive = appliedDynamicResolutionFsrActive,
                bloomEnabled = appliedBloomEnabled,
                deviceTier = deviceTier,
                gpuOverloaded = powerPolicy.gpuOverloaded,
                motionVectorsSupported = motionVectorsSupported,
                stereoActive = activeFrameEffectiveStereoActive,
                fxaaSupported = postProcessingSupported,
                postProcessingSupported = postProcessingSupported,
                directionalContactShadowsActive = directionalContactShadowsActive,
                conserveMode = powerPolicy.conserveMode,
                cubemapCaptureActive = cubemapCaptureActive,
                terrainTriplanarRequested = terrainTriplanarEnabled,
                volumetricCloudsRequested = volumetricCloudsEnabled,
            )
            val viewBufferDitheringBaseline = FilamentRenderPolicy.resolveViewBufferAndDithering(
                deviceTier = deviceTier,
                postProcessingSupported = postProcessingSupported,
                reducedQuality = !powerPolicy.allowHighViewQuality,
            )
            val resolvedDithering = WorldRenderOptimization.resolveViewDithering(
                viewQualityDithering = viewQuality.dithering,
                colorGradingTemporalDitheringEnabled = appliedColorGradingProfile?.temporalDitheringEnabled ?: true,
                cubemapCaptureActive = cubemapCaptureActive,
                sharedViewDithering = viewBufferDitheringBaseline.dithering,
                spatialUpscalingActive = appliedDynamicResolutionFsrActive,
            )
            val splitWipeTemporalSuspended = lookCompareDelegate.isSplitWipeTemporalSuspended
            if (
                !qualityPostDirty &&
                appliedViewQualityPlan == viewQuality &&
                appliedQualityPostOptions == profile &&
                appliedViewDithering == resolvedDithering &&
                appliedUsesLowTierLitMaterials == materials.usesLowTierLitMaterials &&
                appliedSplitWipeTemporalSuspended == splitWipeTemporalSuspended
            ) {
                val appliedSsao = appliedResolvedSsaoOptions
                if (appliedSsao != null && appliedSsao.enabled && appliedSsao.ssctEnabled) {
                    val candidateDirection = resolveSsctLightDirection(lighting.lightDir)
                    if (shouldUpdateSsctLightDirection(appliedSsctLightDirection, candidateDirection)) {
                        applyAmbientOcclusionOptions(appliedSsao, candidateDirection)
                        syncActiveSecondaryViews()
                    }
                }
                return
            }
            val previousQualityPostOptions = appliedQualityPostOptions
            qualityPostDirty = false
            appliedViewQualityPlan = viewQuality
            appliedQualityPostOptions = profile
            appliedViewDithering = resolvedDithering
            appliedUsesLowTierLitMaterials = materials.usesLowTierLitMaterials
            appliedSplitWipeTemporalSuspended = splitWipeTemporalSuspended

            view.isScreenSpaceRefractionEnabled = profile.screenSpaceRefractionEnabled
            if (
                previousQualityPostOptions != null &&
                previousQualityPostOptions.screenSpaceRefractionEnabled != profile.screenSpaceRefractionEnabled
            ) {
                forceSync = true
            }

            // Publish #651: with post-processing off there is no HDR chain to
            // feed, and a float color buffer is per-pixel software conversion
            // work on SwiftShader/llvmpipe. LOW there; real GPUs unchanged.
            val resolvedHdrColorBufferQuality = resolveWorldViewHdrColorBufferQuality(
                viewQuality = viewQuality,
                profile = profile,
                powerPolicy = powerPolicy,
                deviceTier = deviceTier,
                postProcessingSupported = postProcessingSupported,
            )
            val effectiveDithering = if (postProcessingSupported && !cubemapCaptureActive) {
                resolvedDithering
            } else {
                FilamentDithering.NONE
            }
            applyFilamentViewBufferAndDithering(
                view = view,
                hdrColorBufferQuality = resolvedHdrColorBufferQuality,
                dithering = effectiveDithering,
            )
            val effectiveShadowType = WorldRenderOptimization.resolveEffectiveViewShadowType(
                planShadowType = viewQuality.shadowType,
                shadowsSupported = shadowsSupported,
                usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
            )
            view.shadowType = when (effectiveShadowType) {
                FilamentShadowType.PCSS -> View.ShadowType.PCSS
                else -> View.ShadowType.PCF
            }
            viewQuality.softShadowOptions?.let { soft ->
                val softOptions = View.SoftShadowOptions()
                softOptions.penumbraScale = soft.penumbraScale
                softOptions.penumbraRatioScale = soft.penumbraRatioScale
                softOptions.maxPenumbraRatio = soft.maxPenumbraRatio
                softOptions.maxSearchRadius = soft.maxSearchRadius
                view.softShadowOptions = softOptions
            }

            val resolvedAa = resolveWorldViewAntiAliasing(
                profile = profile,
                powerPolicy = powerPolicy,
                deviceTier = deviceTier,
                postProcessingSupported = postProcessingSupported && view.isPostProcessingEnabled,
            )
            view.antiAliasing = if (resolvedAa.fxaaEnabled) View.AntiAliasing.FXAA else View.AntiAliasing.NONE

            val effectiveTaaPlan = if (splitWipeTemporalSuspended) {
                resolvedAa.taaPlan.copy(enabled = false)
            } else {
                resolvedAa.taaPlan
            }
            if (FilamentRenderPolicy.shouldUpdateTaaOptions(appliedResolvedTaaOptions, effectiveTaaPlan)) {
                appliedResolvedTaaOptions = effectiveTaaPlan
                applyTemporalAntiAliasingOptions(effectiveTaaPlan)
            }

            val motionVectors = View.MotionVectorsOptions()
            motionVectors.enabled = WorldRenderOptimization.resolveEffectiveViewMotionVectorsEnabled(
                taaMotionVectorsEnabled = resolvedAa.taaMotionVectorsEnabled,
                usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
                temporalSuspended = splitWipeTemporalSuspended,
            )
            view.motionVectorsOptions = motionVectors

            val msaa = View.MultiSampleAntiAliasingOptions()
            msaa.enabled = resolvedAa.msaaEnabled
            msaa.sampleCount = resolvedAa.msaaSampleCount
            msaa.customResolve = resolvedAa.msaaCustomResolve
            view.multiSampleAntiAliasingOptions = msaa

            val resolvedSsao = resolveWorldViewSsaoOptions(
                viewQuality = viewQuality,
                profile = profile,
                powerPolicy = powerPolicy,
                deviceTier = deviceTier,
                directionalContactShadowsActive = directionalContactShadowsActive,
            )
            appliedResolvedSsaoOptions = resolvedSsao
            applyAmbientOcclusionOptions(resolvedSsao)

            val ssr = View.ScreenSpaceReflectionsOptions()
            val effectiveSsrEnabled = !splitWipeTemporalSuspended && WorldRenderOptimization.resolveEffectiveViewSsrEnabled(
                profileSsrEnabled = profile.ssrEnabled,
                usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
            )
            ssr.enabled = effectiveSsrEnabled
            if (effectiveSsrEnabled) {
                ssr.thickness = profile.ssrThickness
                ssr.bias = profile.ssrBias
                ssr.maxDistance = profile.ssrMaxDistance
                ssr.stride = profile.ssrStride
            }
            view.screenSpaceReflectionsOptions = ssr

            val guardBand = View.GuardBandOptions()
            guardBand.enabled = profile.guardBandEnabled
            view.guardBandOptions = guardBand
            syncRefractionGuardBand(profile.guardBandEnabled)
            syncActiveSecondaryViews()

            terrainCoordinator.setTriplanarEnabled(
                enabled = profile.terrainTriplanarEnabled,
                fadeStartMeters = profile.terrainTriplanarFadeStartMeters,
                fadeEndMeters = profile.terrainTriplanarFadeEndMeters,
            )
            environmentRenderer.setCloudShadingTier(profile.cloudShadingTier)
        }
    }

    private fun applyTemporalAntiAliasingOptions(plan: FilamentTaaQualityPlan) {
        with(host) {
            val taa = View.TemporalAntiAliasingOptions()
            taa.enabled = plan.enabled
            taa.feedback = plan.feedback
            // Filament 1.81.1 exposes TemporalAntiAliasingOptions.upscaling as a float factor
            // (1.0f = off, > 1.0f = active TAA upscaling).
            taa.upscaling = plan.upscaling
            taa.preventFlickering = plan.preventFlickering
            taa.boxType = plan.boxType.toFilamentBoxType()
            taa.varianceGamma = plan.varianceGamma
            taa.depthDisocclusion = plan.depthDisocclusion
            taa.sharpness = plan.sharpness
            view.temporalAntiAliasingOptions = taa
        }
    }

    private fun applyAmbientOcclusionOptions(
        resolvedSsao: ResolvedWorldViewSsaoOptions,
        ssctLightDirection: FloatArray? = null,
    ) {
        with(host) {
            val ao = View.AmbientOcclusionOptions()
            ao.enabled = resolvedSsao.enabled
            if (resolvedSsao.enabled) {
                ao.resolution = resolvedSsao.resolution
                ao.radius = resolvedSsao.radius
                ao.intensity = resolvedSsao.intensity
                ao.bilateralThreshold = resolvedSsao.bilateralThreshold
                ao.quality = resolvedSsao.quality.toFilamentViewQualityLevel()
                ao.upsampling = resolvedSsao.upsampling.toFilamentViewQualityLevel()
                ao.bentNormals = resolvedSsao.bentNormals
                ao.ssctEnabled = resolvedSsao.ssctEnabled
                if (resolvedSsao.ssctEnabled) {
                    val resolvedDirection = ssctLightDirection ?: resolveSsctLightDirection(lighting.lightDir)
                    ao.ssctLightConeRad = resolvedSsao.ssctLightConeRad
                    ao.ssctShadowDistance = resolvedSsao.ssctShadowDistance
                    ao.ssctContactDistanceMax = resolvedSsao.ssctContactDistanceMax
                    ao.ssctIntensity = resolvedSsao.ssctIntensity
                    ao.ssctDepthBias = resolvedSsao.ssctDepthBias
                    ao.ssctDepthSlopeBias = resolvedSsao.ssctDepthSlopeBias
                    ao.ssctSampleCount = resolvedSsao.ssctSampleCount
                    ao.ssctRayCount = resolvedSsao.ssctRayCount
                    ao.ssctLightDirection = resolvedDirection
                    appliedSsctLightDirection = resolvedDirection
                } else {
                    appliedSsctLightDirection = null
                }
            } else {
                ao.upsampling = View.QualityLevel.LOW
                ao.bentNormals = false
                ao.ssctEnabled = false
                appliedSsctLightDirection = null
            }
            view.ambientOcclusionOptions = ao
        }
    }

    fun syncAuroraFog(aurora: AuroraAtmosphereFrame) {
        with(host) {
            val effectiveDrawDistance = effectiveDrawDistanceMeters()
            val plan = FilamentRenderPolicy.resolveViewFog(
                auroraFrame = aurora,
                drawDistanceMeters = effectiveDrawDistance,
                cameraFar = CAMERA_FAR,
                filter = renderDebugFilter,
            )
            if (appliedViewFogPlan != plan) {
                appliedViewFogPlan = plan
                val fog = View.FogOptions()
                fog.enabled = plan.enabled
                if (plan.enabled) {
                    fog.distance = plan.distance
                    fog.cutOffDistance = plan.cutOffDistance
                    fog.maximumOpacity = plan.maximumOpacity
                    fog.density = plan.density
                    fog.height = plan.height
                    fog.heightFalloff = plan.heightFalloff
                    fog.inScatteringStart = plan.inScatteringStart
                    fog.inScatteringSize = plan.inScatteringSize
                    fog.fogColorFromIbl = plan.fogColorFromIbl
                    fog.color = floatArrayOf(plan.colorR, plan.colorG, plan.colorB)
                }
                view.setFogOptions(fog)
                syncActiveSecondaryViews()
            }
            val aerialPlan = FilamentRenderPolicy.resolveAerialFog(
                auroraFrame = aurora,
                drawDistanceMeters = effectiveDrawDistance,
                filter = renderDebugFilter,
            )
            materials.reaerialFog(aerialPlan, lighting.lightDir)
        }
    }

    private var appliedSplitWipeTemporalSuspended: Boolean = false

    fun syncActiveSecondaryViews() {
        with(host) {
            secondaryViews.forEachActive { role, secondaryView ->
                syncSecondaryViewFromPrimary(role, secondaryView)
            }
        }
    }

    fun syncSecondaryViewFromPrimary(
        role: SecondaryViewRole,
        target: View,
    ) {
        with(host) {
            target.scene = scene
            target.camera = camera
            target.setLayerEnabled(WaterRenderLayers.WATER_LAYER, true)
            target.setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, true)
            target.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
            target.setLayerEnabled(
                WaterRenderLayers.SCREEN_OVERLAY_LAYER,
                role != SecondaryViewRole.STEREO_RIGHT_EYE && screenOverlayLayerEnabled,
            )
            target.setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, false)
            target.isPostProcessingEnabled = view.isPostProcessingEnabled
            target.isShadowingEnabled = view.isShadowingEnabled
            target.shadowType = view.shadowType
            target.softShadowOptions = view.softShadowOptions
            target.fogOptions = view.fogOptions
            target.bloomOptions = view.bloomOptions
            target.depthOfFieldOptions = view.depthOfFieldOptions
            target.vignetteOptions = view.vignetteOptions
            target.colorGrading = if (role == SecondaryViewRole.SPLIT_WIPE_LEFT) {
                lookCompareDelegate.beforeColorGradingForSync(cinematicLookComparison)
            } else {
                view.colorGrading
            }
            target.dithering = view.dithering
            target.blendMode = view.blendMode
            target.renderQuality = view.renderQuality
            target.isScreenSpaceRefractionEnabled = view.isScreenSpaceRefractionEnabled
            target.antiAliasing = view.antiAliasing
            target.temporalAntiAliasingOptions = view.temporalAntiAliasingOptions
            target.motionVectorsOptions = view.motionVectorsOptions
            target.multiSampleAntiAliasingOptions = view.multiSampleAntiAliasingOptions
            target.ambientOcclusionOptions = view.ambientOcclusionOptions
            target.screenSpaceReflectionsOptions = view.screenSpaceReflectionsOptions
            target.guardBandOptions = view.guardBandOptions
            target.dynamicResolutionOptions = view.dynamicResolutionOptions
        }
    }
}

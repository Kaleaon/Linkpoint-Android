package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.SavedGraphicsPresetCodec
import app.linkpoint.viewer.world.ThermalPressure
import app.linkpoint.viewer.world.WeatherRenderer
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.gles.resolveActiveWeatherDropCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedEffectsBudgetResolverTest {

    private fun loadPackage(moduleDir: String, packageName: String, symbolName: String? = null): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName, symbolName = symbolName)

    private fun governorSnapshotFor(tier: AdaptiveFrameGovernor.BudgetTier): AdaptiveFrameGovernor.BudgetSnapshot {
        val gov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 4)
        return when (tier) {
            AdaptiveFrameGovernor.BudgetTier.FULL -> gov.currentSnapshot

            AdaptiveFrameGovernor.BudgetTier.BALANCED -> gov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )

            AdaptiveFrameGovernor.BudgetTier.CONSERVE -> gov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = true,
            )
        }
    }

    @Test
    fun `resolver maps every GraphicsPreset DeviceTier and BudgetTier combination deterministically`() {
        for (preset in GraphicsPreset.entries) {
            for (deviceTier in DeviceTier.entries) {
                val fullBudget = SharedEffectsBudgetResolver.resolve(
                    preset = preset,
                    deviceTier = deviceTier,
                    drawDistanceMeters = preset.drawDistanceMeters,
                    governorBudget = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL),
                )
                val balancedBudget = SharedEffectsBudgetResolver.resolve(
                    preset = preset,
                    deviceTier = deviceTier,
                    drawDistanceMeters = preset.drawDistanceMeters,
                    governorBudget = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.BALANCED),
                )
                val conserveBudget = SharedEffectsBudgetResolver.resolve(
                    preset = preset,
                    deviceTier = deviceTier,
                    drawDistanceMeters = preset.drawDistanceMeters,
                    governorBudget = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.CONSERVE),
                )

                // Determinism: identical inputs produce identical budgets.
                assertEquals(
                    fullBudget,
                    SharedEffectsBudgetResolver.resolve(
                        preset = preset,
                        deviceTier = deviceTier,
                        drawDistanceMeters = preset.drawDistanceMeters,
                        governorBudget = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL),
                    ),
                )

                // Monotonic step-down across governor tiers FULL >= BALANCED >= CONSERVE.
                assertTrue(fullBudget.maxFilamentLocalLights >= balancedBudget.maxFilamentLocalLights)
                assertTrue(balancedBudget.maxFilamentLocalLights >= conserveBudget.maxFilamentLocalLights)
                assertTrue(fullBudget.maxGlesLocalLights >= balancedBudget.maxGlesLocalLights)
                assertTrue(balancedBudget.maxGlesLocalLights >= conserveBudget.maxGlesLocalLights)
                assertTrue(fullBudget.maxParticles >= balancedBudget.maxParticles)
                assertTrue(balancedBudget.maxParticles >= conserveBudget.maxParticles)
                assertTrue(fullBudget.maxWeatherDrops >= balancedBudget.maxWeatherDrops)
                assertTrue(balancedBudget.maxWeatherDrops >= conserveBudget.maxWeatherDrops)
                assertTrue(fullBudget.weatherShelterCheckIntervalNs <= balancedBudget.weatherShelterCheckIntervalNs)
                assertTrue(balancedBudget.weatherShelterCheckIntervalNs <= conserveBudget.weatherShelterCheckIntervalNs)
                assertTrue(fullBudget.worldLabelUpdateIntervalNs <= balancedBudget.worldLabelUpdateIntervalNs)
                assertTrue(balancedBudget.worldLabelUpdateIntervalNs <= conserveBudget.worldLabelUpdateIntervalNs)
                assertTrue(fullBudget.maxVisibleWorldLabels >= balancedBudget.maxVisibleWorldLabels)
                assertTrue(balancedBudget.maxVisibleWorldLabels >= conserveBudget.maxVisibleWorldLabels)
                assertTrue(conserveBudget.maxVisibleWorldLabels >= SharedEffectsBudgetResolver.MIN_VISIBLE_WORLD_LABELS)
                assertTrue(fullBudget.maxVisibleScriptErrorBadges >= balancedBudget.maxVisibleScriptErrorBadges)
                assertTrue(balancedBudget.maxVisibleScriptErrorBadges >= conserveBudget.maxVisibleScriptErrorBadges)
                assertTrue(
                    conserveBudget.maxVisibleScriptErrorBadges >=
                        SharedEffectsBudgetResolver.MIN_VISIBLE_SCRIPT_ERROR_BADGES,
                )
                assertTrue(fullBudget.maxWorldLabelDistanceMeters >= balancedBudget.maxWorldLabelDistanceMeters)
                assertTrue(balancedBudget.maxWorldLabelDistanceMeters >= conserveBudget.maxWorldLabelDistanceMeters)
                assertTrue(fullBudget.worldLabelPositionThresholdPx <= balancedBudget.worldLabelPositionThresholdPx)
                assertTrue(balancedBudget.worldLabelPositionThresholdPx <= conserveBudget.worldLabelPositionThresholdPx)
                assertTrue(fullBudget.flexiStepDivisor <= balancedBudget.flexiStepDivisor)
                assertTrue(balancedBudget.flexiStepDivisor <= conserveBudget.flexiStepDivisor)
                assertTrue(fullBudget.maxFlexiDistanceMeters >= balancedBudget.maxFlexiDistanceMeters)
                assertTrue(balancedBudget.maxFlexiDistanceMeters >= conserveBudget.maxFlexiDistanceMeters)
                assertTrue(fullBudget.maxFlexiUpdatesPerFrame >= balancedBudget.maxFlexiUpdatesPerFrame)
                assertTrue(balancedBudget.maxFlexiUpdatesPerFrame >= conserveBudget.maxFlexiUpdatesPerFrame)
                assertTrue(fullBudget.textureAnimStepDivisor <= balancedBudget.textureAnimStepDivisor)
                assertTrue(balancedBudget.textureAnimStepDivisor <= conserveBudget.textureAnimStepDivisor)
                assertTrue(fullBudget.hudTextureAnimStepDivisor <= balancedBudget.hudTextureAnimStepDivisor)
                assertTrue(balancedBudget.hudTextureAnimStepDivisor <= conserveBudget.hudTextureAnimStepDivisor)
                assertTrue(fullBudget.maxTextureAnimDistanceMeters >= balancedBudget.maxTextureAnimDistanceMeters)
                assertTrue(balancedBudget.maxTextureAnimDistanceMeters >= conserveBudget.maxTextureAnimDistanceMeters)

                // Light range is always clamped to drawDistanceMeters and LIGHT_FAR_CLIP (256m).
                assertTrue(fullBudget.maxLightRangeMeters <= preset.drawDistanceMeters)
                assertTrue(fullBudget.maxLightRangeMeters <= SharedEffectsBudgetResolver.DEFAULT_LIGHT_FAR_CLIP_METERS)
                assertTrue(conserveBudget.maxLightRangeMeters <= fullBudget.maxLightRangeMeters)

                // CONSERVE always disables projector prefetching, weather draws, and shelter queries.
                assertFalse(conserveBudget.allowProjectorPrefetch)
                assertFalse(conserveBudget.allowWeather)
                assertFalse(conserveBudget.allowWeatherShelterQuery)
                assertEquals(0, conserveBudget.maxWeatherDrops)
            }
        }
    }

    @Test
    fun `LOW preset and CONSTRAINED tier cap lights particles and weather from frame one`() {
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)

        val lowOnStandard = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.LOW,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.LOW.drawDistanceMeters,
            governorBudget = fullGov,
        )
        assertEquals(6, lowOnStandard.maxFilamentLocalLights)
        assertEquals(4, lowOnStandard.maxGlesLocalLights)
        assertEquals(64f, lowOnStandard.maxLightRangeMeters, 0.001f)
        assertEquals(256, lowOnStandard.maxParticles)
        assertEquals(256, lowOnStandard.maxWeatherDrops)
        assertTrue(lowOnStandard.allowWeather)

        // Even if preset is ULTRA, DeviceTier.CONSTRAINED enforces constrained hardware ceilings on frame one.
        val ultraOnConstrained = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
        )
        assertEquals(DeviceTierDefaults.CONSTRAINED.maxFilamentLocalLights, ultraOnConstrained.maxFilamentLocalLights)
        assertEquals(DeviceTierDefaults.CONSTRAINED.maxGlesLocalLights, ultraOnConstrained.maxGlesLocalLights)
        assertEquals(DeviceTierDefaults.CONSTRAINED.maxParticles, ultraOnConstrained.maxParticles)
        assertEquals(DeviceTierDefaults.CONSTRAINED.maxWeatherDrops, ultraOnConstrained.maxWeatherDrops)
    }

    @Test
    fun `HIGH HIGH_ULTRA and ULTRA preserve full visual fidelity without throttling`() {
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (preset in listOf(GraphicsPreset.HIGH, GraphicsPreset.HIGH_ULTRA, GraphicsPreset.ULTRA)) {
                val resolved = SharedEffectsBudgetResolver.resolve(
                    preset = preset,
                    deviceTier = tier,
                    drawDistanceMeters = preset.drawDistanceMeters,
                    governorBudget = fullGov,
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                )
                assertEquals(24, resolved.maxFilamentLocalLights)
                assertEquals(24, resolved.maxGlesLocalLights)
                assertEquals(1536, resolved.maxParticles)
                assertEquals(1024, resolved.maxWeatherDrops)
                assertTrue(resolved.allowProjectorPrefetch)
                assertTrue(resolved.allowWeather)
                assertTrue(resolved.allowWeatherShelterQuery)
                assertEquals(
                    SharedEffectsBudgetResolver.DEFAULT_WEATHER_SHELTER_CHECK_INTERVAL_NS,
                    resolved.weatherShelterCheckIntervalNs,
                )
                assertEquals(WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS, resolved.worldLabelUpdateIntervalNs)
                assertEquals(WorldLabelProjector.MAX_VISIBLE_LABELS, resolved.maxVisibleWorldLabels)
                assertEquals(
                    WorldLabelProjector.MAX_VISIBLE_SCRIPT_ERROR_BADGES,
                    resolved.maxVisibleScriptErrorBadges,
                )
                assertEquals(WorldLabelProjector.MAX_DISTANCE_METERS, resolved.maxWorldLabelDistanceMeters, 0.001f)
                assertEquals(
                    WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX,
                    resolved.worldLabelPositionThresholdPx,
                    0.001f,
                )
                assertEquals(SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR, resolved.flexiStepDivisor)
                assertEquals(SharedFlexiblePrimPolicy.MAX_FLEXI_DISTANCE_METERS, resolved.maxFlexiDistanceMeters, 0.001f)
                assertEquals(
                    SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME,
                    resolved.maxFlexiUpdatesPerFrame,
                )
                assertEquals(SharedTextureAnimPolicy.FULL_STEP_DIVISOR, resolved.textureAnimStepDivisor)
                assertEquals(SharedTextureAnimPolicy.HUD_FULL_STEP_DIVISOR, resolved.hudTextureAnimStepDivisor)
                assertEquals(
                    WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
                        userDrawDistanceMeters = WorldRenderOptimization.clampDrawDistance(preset.drawDistanceMeters),
                        drawDistanceScale = fullGov.drawDistanceScale,
                    ),
                    resolved.maxTextureAnimDistanceMeters,
                    0.001f,
                )
            }
        }
    }

    @Test
    fun `battery saver and thermal throttling immediately disable projector prefetch weather and shelter queries`() {
        // Even if governor is still at FULL on frame 1, immediate batterySaverEnabled or THROTTLING takes effect.
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)

        val batterySaver = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.NONE,
        )
        assertFalse(batterySaver.allowProjectorPrefetch)
        assertFalse(batterySaver.allowWeather)
        assertFalse(batterySaver.allowWeatherShelterQuery)
        assertEquals(0, batterySaver.maxWeatherDrops)
        assertEquals(6, batterySaver.maxFilamentLocalLights)
        assertEquals(6, batterySaver.maxGlesLocalLights)
        assertEquals(384, batterySaver.maxParticles)
        assertEquals(3, batterySaver.particleStepDivisor)

        val throttling = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = fullGov,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertFalse(throttling.allowProjectorPrefetch)
        assertFalse(throttling.allowWeather)
        assertFalse(throttling.allowWeatherShelterQuery)
        assertEquals(0, throttling.maxWeatherDrops)
        assertEquals(6, throttling.maxFilamentLocalLights)
        assertEquals(6, throttling.maxGlesLocalLights)
        assertEquals(384, throttling.maxParticles)
        assertEquals(3, throttling.particleStepDivisor)
    }

    @Test
    fun `weather drop clamping and zero-reallocation renderer contracts hold`() {
        assertEquals(0, WeatherRenderer.resolveActiveDropCount(-10))
        assertEquals(0, WeatherRenderer.resolveActiveDropCount(0))
        assertEquals(256, WeatherRenderer.resolveActiveDropCount(256))
        assertEquals(1024, WeatherRenderer.resolveActiveDropCount(1024))
        assertEquals(1024, WeatherRenderer.resolveActiveDropCount(4096))

        assertEquals(0, resolveActiveWeatherDropCount(-5, 1024))
        assertEquals(512, resolveActiveWeatherDropCount(512, 1024))
        assertEquals(1024, resolveActiveWeatherDropCount(2048, 1024))

        // Verify WeatherRenderer adjusts geometry index count via setGeometryAt without reallocating buffers.
        val weatherRendererSrc = loadPackage("world", "app.linkpoint.viewer.world", "WeatherRenderer")
        assertTrue(weatherRendererSrc.contains("rm.setGeometryAt("))
        assertTrue(weatherRendererSrc.contains("effectiveDropCount * 6"))
        assertEquals(1, Regex("""VertexBuffer\.Builder\(""").findAll(weatherRendererSrc).count())
        assertEquals(1, Regex("""IndexBuffer\.Builder\(""").findAll(weatherRendererSrc).count())

        // Verify GlesEnvironmentPasses scales glDrawElements index count without reallocating buffers.
        val glesEnvSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(glesEnvSrc.contains("GLES20.glDrawElements(GLES20.GL_TRIANGLES, activeDropCount * 6"))

        // Verify both renderers wire SharedEffectsBudgetResolver for lights, particles, projector prefetch, and weather.
        val filamentSrc = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue(filamentSrc.contains("SharedEffectsBudgetResolver.resolve("))
        assertTrue(filamentSrc.contains("effectsBudget.maxFilamentLocalLights"))
        assertTrue(filamentSrc.contains("effectsBudget.allowProjectorPrefetch"))
        assertTrue(filamentSrc.contains("effectsBudget.allowWeatherShelterQuery"))
        assertTrue(filamentSrc.contains("effectsBudget.weatherShelterCheckIntervalNs"))
        assertTrue(filamentSrc.contains("maxDropCount = effectsBudget.maxWeatherDrops"))

        val glesSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(glesSrc.contains("SharedEffectsBudgetResolver.resolve("))
        assertTrue(glesSrc.contains("effectsBudget.maxGlesLocalLights"))
        assertTrue(glesSrc.contains("effectsBudget.allowWeatherShelterQuery"))
        assertTrue(glesSrc.contains("effectsBudget.weatherShelterCheckIntervalNs"))
        assertTrue(glesSrc.contains("maxDropCount = effectsBudget.maxWeatherDrops"))
    }

    @Test
    fun `SavedGraphicsPresetCodec remains backward-compatible with legacy JSON omitting budget fields`() {
        val legacyJson = """
            [
              {
                "name": "Legacy Low",
                "draw": 64.0,
                "objs": 350,
                "lod": 0.75,
                "dynRes": true,
                "shadows": 0,
                "shadowScale": 0.5,
                "glow": false,
                "bounce": 0,
                "adaptExp": false,
                "skyIbl": false,
                "gpuSkin": true,
                "vram": 64,
                "arc": 35000,
                "aa": "none",
                "ssao": "off",
                "ssr": false,
                "maxTexDim": 256,
                "bgScene": false,
                "preloadTex": false,
                "auroraGodRays": false,
                "auroraSky": false
              }
            ]
        """.trimIndent()
        val decoded = SavedGraphicsPresetCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        assertEquals("Legacy Low", decoded[0].name)
        assertEquals(GraphicsPreset.LOW, WorldRenderOptimization.matchingPreset(decoded[0].snapshot))
    }

    @Test
    fun `world label budgets step down monotonically for constrained tier governor battery saver and thermal throttling`() {
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)
        val balancedGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.BALANCED)
        val conserveGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.CONSERVE)

        val standardFull = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = fullGov,
        )
        val standardBalanced = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = balancedGov,
        )
        val standardConserve = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = conserveGov,
        )
        val constrainedFull = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = fullGov,
        )
        val constrainedConserve = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.LOW,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.LOW.drawDistanceMeters,
            governorBudget = conserveGov,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        val batterySaver = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            batterySaverEnabled = true,
        )
        val thermalThrottling = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            thermalPressure = ThermalPressure.THROTTLING,
        )

        // Standard at FULL preserves defaults.
        assertEquals(WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS, standardFull.worldLabelUpdateIntervalNs)
        assertEquals(WorldLabelProjector.MAX_VISIBLE_LABELS, standardFull.maxVisibleWorldLabels)
        assertEquals(WorldLabelProjector.MAX_VISIBLE_SCRIPT_ERROR_BADGES, standardFull.maxVisibleScriptErrorBadges)
        assertEquals(WorldLabelProjector.MAX_DISTANCE_METERS, standardFull.maxWorldLabelDistanceMeters, 0.001f)
        assertEquals(WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX, standardFull.worldLabelPositionThresholdPx, 0.001f)

        // Constrained tier applies hardware step-down even at FULL governor budget.
        assertTrue(constrainedFull.worldLabelUpdateIntervalNs > standardFull.worldLabelUpdateIntervalNs)
        assertTrue(constrainedFull.maxVisibleWorldLabels < standardFull.maxVisibleWorldLabels)
        assertTrue(constrainedFull.maxVisibleScriptErrorBadges < standardFull.maxVisibleScriptErrorBadges)
        assertTrue(constrainedFull.maxWorldLabelDistanceMeters < standardFull.maxWorldLabelDistanceMeters)
        assertTrue(constrainedFull.worldLabelPositionThresholdPx > standardFull.worldLabelPositionThresholdPx)

        // Strict monotonic step-down FULL -> BALANCED -> CONSERVE.
        assertTrue(standardFull.worldLabelUpdateIntervalNs < standardBalanced.worldLabelUpdateIntervalNs)
        assertTrue(standardBalanced.worldLabelUpdateIntervalNs < standardConserve.worldLabelUpdateIntervalNs)
        assertTrue(standardFull.maxVisibleWorldLabels > standardBalanced.maxVisibleWorldLabels)
        assertTrue(standardBalanced.maxVisibleWorldLabels > standardConserve.maxVisibleWorldLabels)
        assertTrue(standardFull.maxVisibleScriptErrorBadges > standardBalanced.maxVisibleScriptErrorBadges)
        assertTrue(standardBalanced.maxVisibleScriptErrorBadges > standardConserve.maxVisibleScriptErrorBadges)
        assertTrue(standardFull.maxWorldLabelDistanceMeters > standardBalanced.maxWorldLabelDistanceMeters)
        assertTrue(standardBalanced.maxWorldLabelDistanceMeters > standardConserve.maxWorldLabelDistanceMeters)
        assertTrue(standardFull.worldLabelPositionThresholdPx < standardBalanced.worldLabelPositionThresholdPx)
        assertTrue(standardBalanced.worldLabelPositionThresholdPx < standardConserve.worldLabelPositionThresholdPx)

        // Battery Saver and ThermalPressure.THROTTLING immediately step down to CONSERVE-level budgets.
        for (throttled in listOf(batterySaver, thermalThrottling)) {
            assertEquals(standardConserve.worldLabelUpdateIntervalNs, throttled.worldLabelUpdateIntervalNs)
            assertEquals(standardConserve.maxVisibleWorldLabels, throttled.maxVisibleWorldLabels)
            assertEquals(standardConserve.maxVisibleScriptErrorBadges, throttled.maxVisibleScriptErrorBadges)
            assertEquals(
                standardConserve.maxWorldLabelDistanceMeters,
                throttled.maxWorldLabelDistanceMeters,
                0.001f,
            )
            assertEquals(
                standardConserve.worldLabelPositionThresholdPx,
                throttled.worldLabelPositionThresholdPx,
                0.001f,
            )
        }

        // Minimum floors keep nearby hover text and script errors visible even under worst-case throttling.
        assertTrue(constrainedConserve.maxVisibleWorldLabels >= SharedEffectsBudgetResolver.MIN_VISIBLE_WORLD_LABELS)
        assertTrue(
            constrainedConserve.maxVisibleScriptErrorBadges >=
                SharedEffectsBudgetResolver.MIN_VISIBLE_SCRIPT_ERROR_BADGES,
        )
        assertTrue(
            constrainedConserve.maxWorldLabelDistanceMeters >=
                SharedEffectsBudgetResolver.MIN_WORLD_LABEL_DISTANCE_METERS,
        )
    }

    @Test
    fun `flexi budgets step down monotonically for constrained tier governor battery saver thermal throttling and draw distance`() {
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)
        val balancedGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.BALANCED)
        val conserveGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.CONSERVE)

        val standardFull = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = fullGov,
        )
        val standardBalanced = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = balancedGov,
        )
        val standardConserve = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = conserveGov,
        )
        val standardBatterySaver = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            batterySaverEnabled = true,
        )
        val standardThrottling = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        val constrainedFull = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = fullGov,
        )
        val constrainedBalanced = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = balancedGov,
        )
        val constrainedConserve = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.HIGH.drawDistanceMeters,
            governorBudget = conserveGov,
        )
        val constrainedHardThrottle = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.LOW,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.LOW.drawDistanceMeters,
            governorBudget = conserveGov,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.THROTTLING,
        )

        // Unconstrained FULL retains full 48m range, divisor 1, and unrestricted count cap.
        assertEquals(1, standardFull.flexiStepDivisor)
        assertEquals(48f, standardFull.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME, standardFull.maxFlexiUpdatesPerFrame)

        // Standard/High-End monotonic step-down across FULL -> BALANCED -> CONSERVE -> hardThrottle.
        assertEquals(2, standardBalanced.flexiStepDivisor)
        assertEquals(36f, standardBalanced.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.STANDARD_BALANCED_MAX_FLEXI_UPDATES, standardBalanced.maxFlexiUpdatesPerFrame)

        assertEquals(3, standardConserve.flexiStepDivisor)
        assertEquals(24f, standardConserve.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.STANDARD_CONSERVE_MAX_FLEXI_UPDATES, standardConserve.maxFlexiUpdatesPerFrame)

        assertEquals(4, standardBatterySaver.flexiStepDivisor)
        assertEquals(24f, standardBatterySaver.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.STANDARD_HARD_THROTTLE_MAX_FLEXI_UPDATES, standardBatterySaver.maxFlexiUpdatesPerFrame)

        assertEquals(3, standardThrottling.flexiStepDivisor)
        assertEquals(24f, standardThrottling.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.STANDARD_HARD_THROTTLE_MAX_FLEXI_UPDATES, standardThrottling.maxFlexiUpdatesPerFrame)

        // CONSTRAINED applies stricter floors from frame 1 and steps down monotonically.
        assertEquals(2, constrainedFull.flexiStepDivisor)
        assertEquals(32f, constrainedFull.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.CONSTRAINED_FULL_MAX_FLEXI_UPDATES, constrainedFull.maxFlexiUpdatesPerFrame)

        assertEquals(3, constrainedBalanced.flexiStepDivisor)
        assertEquals(24f, constrainedBalanced.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.CONSTRAINED_BALANCED_MAX_FLEXI_UPDATES, constrainedBalanced.maxFlexiUpdatesPerFrame)

        assertEquals(4, constrainedConserve.flexiStepDivisor)
        assertEquals(16f, constrainedConserve.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.CONSTRAINED_CONSERVE_MAX_FLEXI_UPDATES, constrainedConserve.maxFlexiUpdatesPerFrame)

        assertEquals(4, constrainedHardThrottle.flexiStepDivisor)
        assertEquals(16f, constrainedHardThrottle.maxFlexiDistanceMeters, 0.001f)
        assertEquals(SharedEffectsBudgetResolver.CONSTRAINED_HARD_THROTTLE_MAX_FLEXI_UPDATES, constrainedHardThrottle.maxFlexiUpdatesPerFrame)

        // Flexi distance clamps to effectiveDrawDistance when draw distance is lower than the flexi range.
        val shortDraw = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = 32f,
            governorBudget = fullGov,
        )
        assertEquals(32f, shortDraw.maxFlexiDistanceMeters, 0.001f)
    }

    @Test
    fun `texture animation policy preserves unconstrained FULL fidelity and tightens under all throttle conditions`() {
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)
        val balancedGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.BALANCED)
        val conserveGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.CONSERVE)
        val drawDist = 128f

        val standardFull = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = drawDist,
            governorBudget = fullGov,
        )
        val highEndFull = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = drawDist,
            governorBudget = fullGov,
        )
        assertEquals(1, standardFull.textureAnimStepDivisor)
        assertEquals(1, standardFull.hudTextureAnimStepDivisor)
        assertEquals(drawDist, standardFull.maxTextureAnimDistanceMeters, 0.001f)
        assertEquals(1, highEndFull.textureAnimStepDivisor)
        assertEquals(1, highEndFull.hudTextureAnimStepDivisor)
        assertEquals(drawDist, highEndFull.maxTextureAnimDistanceMeters, 0.001f)

        val constrainedFull = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = drawDist,
            governorBudget = fullGov,
        )
        val standardBalanced = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = drawDist,
            governorBudget = balancedGov,
        )
        val standardConserve = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = drawDist,
            governorBudget = conserveGov,
        )
        val batterySaver = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = drawDist,
            governorBudget = fullGov,
            batterySaverEnabled = true,
        )
        val thermalThrottling = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.HIGH,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = drawDist,
            governorBudget = fullGov,
            thermalPressure = ThermalPressure.THROTTLING,
        )

        for (throttled in listOf(constrainedFull, standardBalanced, standardConserve, batterySaver, thermalThrottling)) {
            assertTrue(throttled.textureAnimStepDivisor > 1)
            assertTrue(throttled.hudTextureAnimStepDivisor > 1)
            assertTrue(throttled.maxTextureAnimDistanceMeters < drawDist)
            assertTrue(throttled.maxTextureAnimDistanceMeters >= SharedTextureAnimPolicy.MIN_TEXTURE_ANIM_DISTANCE_METERS)
        }
        assertTrue(batterySaver.textureAnimStepDivisor >= standardConserve.textureAnimStepDivisor)
        assertTrue(batterySaver.hudTextureAnimStepDivisor >= standardConserve.hudTextureAnimStepDivisor)
    }

    @Test
    fun `CONSTRAINED caps maxLightRangeMeters at 64m for ULTRA and CLUB_ARRIVAL without altering STANDARD or HIGH_END`() {
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)

        val constrainedUltra = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
        )
        assertEquals(DeviceTierDefaults.CONSTRAINED.drawDistanceMeters, constrainedUltra.maxLightRangeMeters, 1e-4f)

        val constrainedClubArrival = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.MID,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = 96f,
            governorBudget = fullGov,
        )
        assertEquals(DeviceTierDefaults.CONSTRAINED.drawDistanceMeters, constrainedClubArrival.maxLightRangeMeters, 1e-4f)

        val standardUltra = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.STANDARD,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
        )
        val highEndUltra = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
        )
        assertEquals(SharedEffectsBudgetResolver.DEFAULT_LIGHT_FAR_CLIP_METERS, standardUltra.maxLightRangeMeters, 1e-4f)
        assertEquals(SharedEffectsBudgetResolver.DEFAULT_LIGHT_FAR_CLIP_METERS, highEndUltra.maxLightRangeMeters, 1e-4f)
    }

    @Test
    fun `userMaxLocalLights supports off zero, explicit cap clamped to hardware ceiling, and auto scaling`() {
        val fullGov = governorSnapshotFor(AdaptiveFrameGovernor.BudgetTier.FULL)

        val autoBudget = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            userMaxLocalLights = app.linkpoint.viewer.world.RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
        )
        assertEquals(GraphicsPreset.ULTRA.maxFilamentLocalLights, autoBudget.maxFilamentLocalLights)
        assertEquals(GraphicsPreset.ULTRA.maxGlesLocalLights, autoBudget.maxGlesLocalLights)
        assertEquals(autoBudget.maxFilamentLocalLights, autoBudget.maxFilamentStudioLocalLights)
        assertEquals(autoBudget.maxGlesLocalLights, autoBudget.maxGlesStudioLocalLights)

        // Setting 0 disables all world local lights (no MIN_LOCAL_LIGHTS clamp) while keeping studio light hardware budget.
        val offBudget = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            userMaxLocalLights = app.linkpoint.viewer.world.RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF,
        )
        assertEquals(0, offBudget.maxFilamentLocalLights)
        assertEquals(0, offBudget.maxGlesLocalLights)
        assertEquals(autoBudget.maxFilamentLocalLights, offBudget.maxFilamentStudioLocalLights)
        assertEquals(autoBudget.maxGlesLocalLights, offBudget.maxGlesStudioLocalLights)

        // Explicit user cap below hardware ceiling clamps both Filament and GLES.
        val cappedBudget = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = GraphicsPreset.ULTRA.drawDistanceMeters,
            governorBudget = fullGov,
            userMaxLocalLights = 3,
        )
        assertEquals(3, cappedBudget.maxFilamentLocalLights)
        assertEquals(3, cappedBudget.maxGlesLocalLights)

        // Explicit user cap above constrained/thermal ceiling never exceeds hardware/thermal budget.
        val throttledHighCap = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.MID,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.MID.drawDistanceMeters,
            governorBudget = fullGov,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.THROTTLING,
            userMaxLocalLights = 24,
        )
        val throttledAuto = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.MID,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = GraphicsPreset.MID.drawDistanceMeters,
            governorBudget = fullGov,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.THROTTLING,
            userMaxLocalLights = app.linkpoint.viewer.world.RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
        )
        assertEquals(throttledAuto.maxFilamentLocalLights, throttledHighCap.maxFilamentLocalLights)
        assertEquals(throttledAuto.maxGlesLocalLights, throttledHighCap.maxGlesLocalLights)
    }
}

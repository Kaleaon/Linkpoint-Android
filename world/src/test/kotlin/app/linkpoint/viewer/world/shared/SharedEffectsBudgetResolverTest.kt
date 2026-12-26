package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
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
import java.io.File

class SharedEffectsBudgetResolverTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        val files = when (file.name) {
            "WorldRenderer.kt" -> listOf(
                file,
                File(file.parentFile, "WorldRendererPolicies.kt"),
                File(file.parentFile, "WorldRendererHelpers.kt"),
                File(file.parentFile, "WorldRendererHudDelegate.kt"),
                File(file.parentFile, "WorldRendererFrameLoopDelegate.kt"),
                File(file.parentFile, "WorldRendererSceneSyncDelegate.kt"),
                File(file.parentFile, "WorldRendererAvatarEffectsDelegate.kt"),
                File(file.parentFile, "WorldRendererMaterialTextureDelegate.kt"),
                File(file.parentFile, "WorldRendererEnvironmentDelegate.kt"),
                File(file.parentFile, "WorldRendererParticleDelegate.kt"),
                File(file.parentFile, "WorldRendererDiagnosticsDelegate.kt"),
            )

            "GlesWorldRenderer.kt" -> listOf(
                file,
                File(file.parentFile, "GlesWorldRendererLifecycle.kt"),
                File(file.parentFile, "GlesWorldRendererSceneSync.kt"),
                File(file.parentFile, "GlesWorldRendererGeometry.kt"),
                File(file.parentFile, "GlesWorldRendererFramePass.kt"),
                File(file.parentFile, "GlesWorldRendererDrawItems.kt"),
                File(file.parentFile, "GlesWorldRendererDrawBuckets.kt"),
                File(file.parentFile, "GlesRendererColorAndLightingHelpers.kt"),
                File(file.parentFile, "GlesRendererSkinningAndScalingHelpers.kt"),
            )

            else -> listOf(file)
        }
        return files.joinToString("\n") { it.readText() }
    }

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
        val weatherRendererSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/WeatherRenderer.kt")
        assertTrue(weatherRendererSrc.contains("rm.setGeometryAt("))
        assertTrue(weatherRendererSrc.contains("effectiveDropCount * 6"))
        assertEquals(1, Regex("""VertexBuffer\.Builder\(""").findAll(weatherRendererSrc).count())
        assertEquals(1, Regex("""IndexBuffer\.Builder\(""").findAll(weatherRendererSrc).count())

        // Verify GlesEnvironmentPasses scales glDrawElements index count without reallocating buffers.
        val glesEnvSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesTerrainAndWeatherPasses.kt")
        assertTrue(glesEnvSrc.contains("GLES20.glDrawElements(GLES20.GL_TRIANGLES, activeDropCount * 6"))

        // Verify both renderers wire SharedEffectsBudgetResolver for lights, particles, projector prefetch, and weather.
        val filamentSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt")
        assertTrue(filamentSrc.contains("SharedEffectsBudgetResolver.resolve("))
        assertTrue(filamentSrc.contains("effectsBudget.maxFilamentLocalLights"))
        assertTrue(filamentSrc.contains("effectsBudget.allowProjectorPrefetch"))
        assertTrue(filamentSrc.contains("effectsBudget.allowWeatherShelterQuery"))
        assertTrue(filamentSrc.contains("effectsBudget.weatherShelterCheckIntervalNs"))
        assertTrue(filamentSrc.contains("maxDropCount = effectsBudget.maxWeatherDrops"))

        val glesSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")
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
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.PlanetRenderSettings
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.evaluatePlanetPreFlight
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class RenderBackendCapabilitiesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun resolveAppSource(relativePath: String): String {
        val normalized = "src/main/kotlin/app/linkpoint/viewer/$relativePath"
        if (File(normalized).name == "WorldScreen.kt") {
            return KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        }
        return KotlinPackageSourceLookup.readAppSource(normalized)
    }

    @Test
    fun filamentEnablesAllCapabilitiesWithoutBadgesOrGlesNotice() {
        val cap = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
        )

        assertFalse(cap.isGlesActive)
        assertFalse(cap.isGles2Only)
        assertTrue(cap.sunMoonEnabled)
        assertTrue(cap.projectorsEnabled)
        assertTrue(cap.dynamicResolutionEnabled)
        assertTrue(cap.dynamicSkyIblEnabled)
        assertTrue(cap.cinematicLookEnabled)

        assertNull(cap.sunMoonBadge)
        assertNull(cap.projectorsBadge)
        assertNull(cap.dynamicResolutionBadge)
        assertNull(cap.dynamicResolutionUnsupportedSummary)
        assertNull(cap.dynamicSkyIblBadge)
        assertNull(cap.dynamicSkyIblUnsupportedSummary)
        assertNull(cap.cinematicLookBadge)
        assertNull(cap.phototoolsGlesNotice)
        assertNull(cap.statusLine)
        assertEquals(2, cap.effectiveSelectedDetail(2))
    }

    @Test
    fun openGlEs3DisablesFilamentOnlyControlsWithBadgesAndNotice() {
        val cap = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
        )

        assertTrue(cap.isGlesActive)
        assertFalse(cap.isGles2Only)
        assertTrue(cap.sunMoonEnabled)
        assertTrue(cap.projectorsEnabled)
        assertTrue(cap.dynamicResolutionEnabled)
        assertTrue(cap.dynamicSkyIblEnabled)
        assertTrue(cap.cinematicLookEnabled)

        assertNull(cap.sunMoonBadge)
        assertNull(cap.projectorsBadge)
        assertNull(cap.dynamicResolutionBadge)
        assertNull(cap.dynamicSkyIblBadge)
        assertNull(cap.cinematicLookBadge)
        assertNull(cap.dynamicResolutionUnsupportedSummary)
        assertNull(cap.dynamicSkyIblUnsupportedSummary)
        assertEquals(
            "OpenGL ES active · FXAA and 4x MSAA available; TAA requires Filament PBR",
            cap.phototoolsGlesNotice,
        )
        assertEquals(2, cap.effectiveSelectedDetail(2))
    }

    @Test
    fun openGlEs2AlsoDisablesSunMoonShadows() {
        val cap = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 2,
                detectedGlesMinor = 0,
            ),
        )

        assertTrue(cap.isGlesActive)
        assertTrue(cap.isGles2Only)
        assertFalse(cap.sunMoonEnabled)
        assertFalse(cap.projectorsEnabled)
        assertFalse(cap.dynamicResolutionEnabled)
        assertFalse(cap.dynamicSkyIblEnabled)
        assertFalse(cap.cinematicLookEnabled)
        assertEquals("ES 3.0+", cap.sunMoonBadge)
        assertEquals("ES 3.0+", cap.projectorsBadge)
        assertEquals("ES 3.0+", cap.dynamicResolutionBadge)
        assertNotNull(cap.dynamicResolutionUnsupportedSummary)
        assertEquals("ES 3.0+", cap.dynamicSkyIblBadge)
        assertNotNull(cap.dynamicSkyIblUnsupportedSummary)
        assertEquals("ES 3.0+", cap.cinematicLookBadge)
        assertEquals(
            "OpenGL ES 2.0 active · Dynamic resolution, spot projectors, Sky IBL, FXAA, and post-FX require ES 3.0+; 4x MSAA remains available",
            cap.phototoolsGlesNotice,
        )
        assertEquals(0, cap.effectiveSelectedDetail(2))
    }

    @Test
    fun gpuSkinningCapabilitiesResolveAcrossFilamentAndOpenGlEsStates() {
        val labels = RenderBackendLabels()

        // 1. Filament hardware GPU: enabled, no badge, Filament copy.
        val filamentHardware = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                activeFilamentApi = FilamentBackendApi.VULKAN,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                gpuSkinningSupported = true,
            ),
            labels = labels,
        )
        assertTrue(filamentHardware.gpuSkinningEnabled)
        assertNull(filamentHardware.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryFilament, filamentHardware.gpuSkinningActiveSummary)
        assertNull(filamentHardware.gpuSkinningUnsupportedSummary)

        // 2. Filament software GLES: disabled, CPU fallback badge, driver/software unsupported summary.
        val filamentSoftwareGles = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                gpuSkinningSupported = false,
            ),
            labels = labels,
        )
        assertFalse(filamentSoftwareGles.gpuSkinningEnabled)
        assertEquals(labels.gpuSkinningCpuFallbackBadge, filamentSoftwareGles.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryFilament, filamentSoftwareGles.gpuSkinningActiveSummary)
        assertEquals(labels.gpuSkinningUnsupportedDriver, filamentSoftwareGles.gpuSkinningUnsupportedSummary)

        // 3. OpenGL ES 3.0+ supported: enabled, no badge, OpenGL ES 3.0+ active copy distinct from Filament.
        val gles3Supported = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                gpuSkinningSupported = true,
            ),
            labels = labels,
        )
        assertTrue(gles3Supported.gpuSkinningEnabled)
        assertNull(gles3Supported.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryGles, gles3Supported.gpuSkinningActiveSummary)
        assertTrue(
            "OpenGL ES active copy must be distinct from Filament copy",
            gles3Supported.gpuSkinningActiveSummary != filamentHardware.gpuSkinningActiveSummary,
        )
        assertNull(gles3Supported.gpuSkinningUnsupportedSummary)

        // 4. OpenGL ES 3.0+ unsupported driver: disabled, CPU fallback badge, driver unsupported summary.
        val gles3UnsupportedDriver = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 0,
                gpuSkinningSupported = false,
            ),
            labels = labels,
        )
        assertFalse(gles3UnsupportedDriver.gpuSkinningEnabled)
        assertEquals(labels.gpuSkinningCpuFallbackBadge, gles3UnsupportedDriver.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryGles, gles3UnsupportedDriver.gpuSkinningActiveSummary)
        assertEquals(labels.gpuSkinningUnsupportedDriver, gles3UnsupportedDriver.gpuSkinningUnsupportedSummary)

        // 5. OpenGL ES 2.0: disabled, ES 3.0+ badge, ES 2.0 unsupported summary (even if flag defaults true).
        for (rawSupported in listOf(false, true)) {
            val gles2 = resolveRenderBackendCapabilities(
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 2,
                    detectedGlesMinor = 0,
                    gpuSkinningSupported = rawSupported,
                ),
                labels = labels,
            )
            assertFalse(gles2.gpuSkinningEnabled)
            assertEquals("ES 3.0+", gles2.gpuSkinningBadge)
            assertEquals(labels.gpuSkinningActiveSummaryGles, gles2.gpuSkinningActiveSummary)
            assertEquals(labels.gpuSkinningUnsupportedEs2, gles2.gpuSkinningUnsupportedSummary)
        }
    }

    @Test
    fun renderBackendProbePropagatesGpuSkinningSupportOnPreFlightAndFallbackMerge() {
        val swiftShaderStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            vulkanCapability = VulkanCapabilityInfo(gpuRenderer = "Android Emulator OpenGL ES Translator (SwiftShader)"),
            filamentInitError = null,
        )
        assertFalse(swiftShaderStatus.gpuSkinningSupported)

        val hardwareGlesStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            vulkanCapability = VulkanCapabilityInfo(gpuRenderer = "Adreno (TM) 740"),
            filamentInitError = null,
        )
        assertTrue(hardwareGlesStatus.gpuSkinningSupported)

        val fallbackCurrent = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 0,
            fallbackOccurred = true,
            gpuSkinningSupported = true,
        )
        val runtimeUnsupported = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 0,
            fallbackOccurred = false,
            gpuSkinningSupported = false,
        )
        val merged = RenderBackendProbe.mergeRenderBackendStatus(
            current = fallbackCurrent,
            incoming = runtimeUnsupported,
        )
        assertTrue(merged.fallbackOccurred)
        assertFalse(merged.gpuSkinningSupported)
    }

    @Test
    fun glesControlsAndPhototoolsCallbacksStayWired() {
        val accessibleControls = resolveAppSource("ui/components/AccessibleToggleAndMenuControls.kt")
        assertTrue(
            "ThemedSwitchRow must accept titleAccessory slot",
            accessibleControls.contains("fun ThemedSwitchRow(") &&
                accessibleControls.contains("titleAccessory: (@Composable () -> Unit)? = null"),
        )

        val graphicsSettings = resolveAppSource("ui/GraphicsSettingsSection.kt")
        assertTrue(
            "GraphicsSettingsSection must gate dynamic resolution on backendCap.dynamicResolutionEnabled",
            graphicsSettings.contains("backendCap.dynamicResolutionEnabled") &&
                graphicsSettings.contains("backendCap.dynamicResolutionBadge"),
        )
        assertTrue(
            "GraphicsSettingsSection must gate dynamic sky IBL on backendCap.dynamicSkyIblEnabled",
            graphicsSettings.contains("backendCap.dynamicSkyIblEnabled") &&
                graphicsSettings.contains("backendCap.dynamicSkyIblBadge"),
        )

        val phototools = resolveAppSource("ui/PhototoolsDrawer.kt") + "\n" +
            resolveAppSource("ui/PhototoolsCaptureTab.kt") + "\n" +
            resolveAppSource("ui/PhototoolsEnvironmentTab.kt") + "\n" +
            resolveAppSource("ui/PhototoolsLookTab.kt")
        assertTrue("PhototoolsDrawer must observe host.renderBackendStatus", phototools.contains("host.renderBackendStatus"))
        assertTrue("PhototoolsDrawer must render phototools_gles_notice", phototools.contains("phototools_gles_notice"))
        assertTrue("PhototoolsDrawer must render capability chip", phototools.contains("phototools_backend_capability_chip"))
        assertTrue("PhototoolsDrawer must gate offscreen grading/DoF on offscreenPostEnabled", phototools.contains("enabled = offscreenPostEnabled"))
        assertTrue("PhototoolsDrawer must share host.phototoolsSkyState", phototools.contains("host.phototoolsSkyState"))
        assertTrue("PhototoolsDrawer must write via host.auroraWeather.setPhototoolsSkyPreset", phototools.contains("host.auroraWeather.setPhototoolsSkyPreset("))

        val worldScreen = resolveAppSource("ui/WorldScreen.kt")
        assertTrue("WorldScreen must pass selectedFormat to PhototoolsDrawer", worldScreen.contains("selectedFormat = selectedSnapshotFormat"))
        assertTrue("WorldScreen must pass selectedResolution to PhototoolsDrawer", worldScreen.contains("selectedResolution = selectedSnapshotResolution"))
        assertTrue("WorldScreen must pass onSelectFormat to PhototoolsDrawer", worldScreen.contains("onSelectFormat = { selectedSnapshotFormat = it }"))
        assertTrue("WorldScreen must pass onSelectResolution to PhototoolsDrawer", worldScreen.contains("onSelectResolution = { selectedSnapshotResolution = it }"))
        assertTrue(
            "WorldScreen must pass onOpenEepEditor to PhototoolsDrawer",
            worldScreen.contains("onOpenEepEditor = {") && worldScreen.contains("activeTool = ActiveWorldTool.EEP_EDITOR"),
        )
        assertTrue(
            "WorldScreen must capture 2D snapshots with SnapshotCapture.save2dSnapshot and SnapshotCapture.captureSurfaceBitmap",
            worldScreen.contains("SnapshotCapture.save2dSnapshot(") &&
                worldScreen.contains("SnapshotCapture.captureSurfaceBitmap("),
        )
        assertTrue("WorldScreen must mount EepEditorDialog", worldScreen.contains("EepEditorDialog("))

        val quickPrefs = resolveAppSource("ui/QuickPrefsDrawer.kt")
        assertTrue("QuickPrefsDrawer must include Golden Hour preset for sky state sync", quickPrefs.contains("\"Golden Hour\""))
    }

    @Test
    fun graphicsControlCapabilitiesFilamentStandardEnablesAllControlsWithoutCapBadges() {
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val cap = resolveGraphicsControlCapabilities(
            status = status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
        )

        assertTrue(cap.dynamicResolutionEnabled)
        assertFalse(cap.dynamicResolutionLockedOn)
        assertNull(cap.dynamicResolutionBadgeKey)
        assertTrue(cap.effectiveDynamicResolutionChecked(true))
        assertFalse(cap.effectiveDynamicResolutionChecked(false))
        assertEquals(DynamicResolutionSummaryKey.ENABLED, cap.dynamicResolutionSummaryKey(true))
        assertEquals(DynamicResolutionSummaryKey.DISABLED, cap.dynamicResolutionSummaryKey(false))

        assertTrue(cap.optionalPostFxEnabled)
        assertNull(cap.optionalPostFxBadgeKey)
        assertTrue(cap.glowBloomEnabled)
        assertTrue(cap.effectiveGlowBloomChecked(true))
        assertFalse(cap.effectiveGlowBloomChecked(false))
        assertEquals(GlowBloomSummaryKey.ENABLED, cap.glowBloomSummaryKey(true))
        assertEquals(GlowBloomSummaryKey.DISABLED, cap.glowBloomSummaryKey(false))
        assertTrue(cap.isBloomStrengthEnabled(rawGlowOn = true))
        assertFalse(cap.isBloomStrengthEnabled(rawGlowOn = false))
        assertEquals(BloomStrengthSummaryKey.ENABLED, cap.bloomStrengthSummaryKey(true))
        assertEquals(BloomStrengthSummaryKey.NEEDS_GLOW, cap.bloomStrengthSummaryKey(false))

        assertTrue(cap.godRaysEnabled)
        assertTrue(cap.effectiveGodRaysChecked(true))
        assertEquals(OptionalPostFxSummaryKey.AVAILABLE, cap.godRaysSummaryKey)
        assertTrue(cap.skyAuroraEnabled)
        assertTrue(cap.effectiveSkyAuroraChecked(true))
        assertEquals(OptionalPostFxSummaryKey.AVAILABLE, cap.skyAuroraSummaryKey)
        assertNull(cap.phototoolsPostFxNoticeKey)

        assertTrue(cap.heavyPostAndAaEnabled)
        for (mode in AntiAliasingMode.entries) {
            assertTrue(cap.isAntiAliasingModeEnabled(mode))
            assertEquals(mode, cap.effectiveAntiAliasingMode(mode))
        }
        assertNull(cap.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.AVAILABLE, cap.antiAliasingSummaryKey)

        assertTrue(cap.ssaoEnabled)
        assertNull(cap.ssaoBadgeKey)
        assertEquals(SsaoSummaryKey.AVAILABLE, cap.ssaoSummaryKey)
        assertEquals(SsaoQuality.HIGH, cap.effectiveSsaoQuality(SsaoQuality.HIGH))

        assertTrue(cap.isSsrEnabled(dynamicSkyIbl = true))
        assertFalse(cap.isSsrEnabled(dynamicSkyIbl = false))
        assertTrue(cap.effectiveSsrChecked(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertFalse(cap.effectiveSsrChecked(rawSsrEnabled = true, dynamicSkyIbl = false))
        assertEquals(SsrSummaryKey.ENABLED, cap.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertEquals(SsrSummaryKey.NEEDS_IBL, cap.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = false))
        assertNull(cap.phototoolsQualityNoteKey)
    }

    @Test
    fun graphicsControlCapabilitiesFilamentConstrainedGatesTierCappedControlsAndKeepsNoneAndFxaa() {
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val cap = resolveGraphicsControlCapabilities(
            status = status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
        )

        assertFalse(cap.dynamicResolutionEnabled)
        assertTrue(cap.dynamicResolutionLockedOn)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, cap.dynamicResolutionBadgeKey)
        assertEquals(55, cap.dynamicResolutionMinScalePercent)
        assertEquals(80, cap.dynamicResolutionMaxScalePercent)
        assertTrue(cap.effectiveDynamicResolutionChecked(false))
        assertEquals(DynamicResolutionSummaryKey.CONSTRAINED_TIER, cap.dynamicResolutionSummaryKey(false))

        assertFalse(cap.optionalPostFxEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, cap.optionalPostFxBadgeKey)
        assertFalse(cap.glowBloomEnabled)
        assertFalse(cap.effectiveGlowBloomChecked(true))
        assertEquals(GlowBloomSummaryKey.CONSTRAINED_TIER, cap.glowBloomSummaryKey(true))
        assertFalse(cap.isBloomStrengthEnabled(rawGlowOn = true))
        assertEquals(BloomStrengthSummaryKey.CONSTRAINED_TIER, cap.bloomStrengthSummaryKey(true))

        assertFalse(cap.godRaysEnabled)
        assertFalse(cap.effectiveGodRaysChecked(true))
        assertEquals(OptionalPostFxSummaryKey.CONSTRAINED_TIER, cap.godRaysSummaryKey)
        assertFalse(cap.skyAuroraEnabled)
        assertFalse(cap.effectiveSkyAuroraChecked(true))
        assertEquals(OptionalPostFxSummaryKey.CONSTRAINED_TIER, cap.skyAuroraSummaryKey)
        assertEquals(PhototoolsPostFxNoticeKey.CONSTRAINED_TIER, cap.phototoolsPostFxNoticeKey)

        assertFalse(cap.heavyPostAndAaEnabled)
        assertTrue(cap.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertTrue(cap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, cap.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.NONE, cap.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.FXAA, cap.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, cap.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.CONSTRAINED_TIER, cap.antiAliasingSummaryKey)

        assertFalse(cap.ssaoEnabled)
        assertEquals(SsaoQuality.OFF, cap.effectiveSsaoQuality(SsaoQuality.HIGH))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, cap.ssaoBadgeKey)
        assertEquals(SsaoSummaryKey.CONSTRAINED_TIER, cap.ssaoSummaryKey)

        assertFalse(cap.isSsrEnabled(dynamicSkyIbl = true))
        assertFalse(cap.effectiveSsrChecked(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, cap.ssrBadgeKey)
        assertEquals(SsrSummaryKey.CONSTRAINED_TIER, cap.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertEquals(PhototoolsQualityNoteKey.CONSTRAINED_TIER, cap.phototoolsQualityNoteKey)
    }

    @Test
    fun graphicsControlCapabilitiesPrecedenceRespectsEs2AndBatterySaverOverConstrainedTier() {
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )
        val gles2Cap = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
        )
        assertFalse(gles2Cap.dynamicResolutionEnabled)
        assertFalse(gles2Cap.dynamicResolutionLockedOn)
        assertFalse(gles2Cap.effectiveDynamicResolutionChecked(true))
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Cap.dynamicResolutionBadgeKey)
        assertEquals(DynamicResolutionSummaryKey.UNSUPPORTED_ES2, gles2Cap.dynamicResolutionSummaryKey(true))
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, gles2Cap.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.BATTERY_SAVER, gles2Cap.antiAliasingSummaryKey)
        assertTrue(gles2Cap.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles2Cap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(gles2Cap.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(gles2Cap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles2Cap.volumetricCloudsBadgeKey)
        assertFalse(gles2Cap.postProcessingQualityEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Cap.filamentBloomOptionsBadgeKey)
        assertFalse(gles2Cap.isFilamentBloomOptionsEnabled(rawGlowOn = true))
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Cap.ssaoBadgeKey)
        assertEquals(SsaoSummaryKey.UNSUPPORTED_ES2, gles2Cap.ssaoSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Cap.ssrBadgeKey)
        assertEquals(SsrSummaryKey.UNSUPPORTED_ES2, gles2Cap.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertEquals(PhototoolsQualityNoteKey.UNSUPPORTED_ES2, gles2Cap.phototoolsQualityNoteKey)
        assertFalse(gles2Cap.glowBloomEnabled)
        assertFalse(gles2Cap.effectiveGlowBloomChecked(true))
        assertFalse(gles2Cap.isBloomStrengthEnabled(true))
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Cap.glowBloomBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Cap.bloomStrengthBadgeKey)
        assertEquals(GlowBloomSummaryKey.UNSUPPORTED_ES2, gles2Cap.glowBloomSummaryKey(true))
        assertEquals(BloomStrengthSummaryKey.UNSUPPORTED_ES2, gles2Cap.bloomStrengthSummaryKey(true))

        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val batteryCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
        )
        assertFalse(batteryCap.dynamicResolutionEnabled)
        assertTrue(batteryCap.effectiveDynamicResolutionChecked(false))
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryCap.dynamicResolutionBadgeKey)
        assertEquals(DynamicResolutionSummaryKey.BATTERY_SAVER, batteryCap.dynamicResolutionSummaryKey(false))
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryCap.glowBloomBadgeKey)
        assertEquals(GlowBloomSummaryKey.BATTERY_SAVER, batteryCap.glowBloomSummaryKey(true))
        assertEquals(BloomStrengthSummaryKey.BATTERY_SAVER, batteryCap.bloomStrengthSummaryKey(true))
        assertEquals(OptionalPostFxSummaryKey.BATTERY_SAVER, batteryCap.godRaysSummaryKey)
        assertEquals(OptionalPostFxSummaryKey.BATTERY_SAVER, batteryCap.skyAuroraSummaryKey)
        assertEquals(PhototoolsPostFxNoticeKey.BATTERY_SAVER, batteryCap.phototoolsPostFxNoticeKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryCap.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.BATTERY_SAVER, batteryCap.antiAliasingSummaryKey)
        assertEquals(SsaoSummaryKey.BATTERY_SAVER, batteryCap.ssaoSummaryKey)
        assertEquals(SsrSummaryKey.BATTERY_SAVER, batteryCap.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertEquals(PhototoolsQualityNoteKey.BATTERY_SAVER, batteryCap.phototoolsQualityNoteKey)
        assertTrue(batteryCap.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertTrue(batteryCap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(batteryCap.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(batteryCap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
    }

    @Test
    fun graphicsControlCapabilitiesAutoDisablesPbrOnVulkanBelow12AndAllowsToggleOnVulkan12Plus() {
        val vk112Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            activeFilamentApi = FilamentBackendApi.VULKAN,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            vulkanCapability = VulkanCapabilityInfo(
                supported = true,
                major = 1,
                minor = 1,
                patch = 2,
                hardwareLevel = 1,
                sdkInt = 33,
            ),
        )
        val vk112Cap = resolveGraphicsControlCapabilities(status = vk112Status)
        assertTrue(vk112Cap.pbrAutoDisabledForVulkan)
        assertFalse(vk112Cap.pbrMaterialsControlEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2, vk112Cap.pbrMaterialsBadgeKey)
        assertFalse(vk112Cap.effectivePbrMaterialsChecked(rawEnabled = true))
        assertEquals(PbrMaterialsSummaryKey.VULKAN_BELOW_1_2, vk112Cap.pbrMaterialsSummaryKey(rawEnabled = true))

        val vk112FilamentGlesCap = resolveGraphicsControlCapabilities(
            status = vk112Status.copy(activeFilamentApi = FilamentBackendApi.OPENGL_ES),
        )
        assertFalse(vk112FilamentGlesCap.pbrAutoDisabledForVulkan)
        assertTrue(vk112FilamentGlesCap.pbrMaterialsControlEnabled)
        assertNull(vk112FilamentGlesCap.pbrMaterialsBadgeKey)
        assertTrue(vk112FilamentGlesCap.effectivePbrMaterialsChecked(rawEnabled = true))

        val vk112StandaloneGlesCap = resolveGraphicsControlCapabilities(
            status = vk112Status.copy(
                activeBackend = RenderEngineBackend.OPENGL_ES,
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
            ),
        )
        assertFalse(vk112StandaloneGlesCap.pbrAutoDisabledForVulkan)
        assertTrue(vk112StandaloneGlesCap.pbrMaterialsControlEnabled)
        assertNull(vk112StandaloneGlesCap.pbrMaterialsBadgeKey)
        assertTrue(vk112StandaloneGlesCap.effectivePbrMaterialsChecked(rawEnabled = true))

        val vk12Status = vk112Status.copy(
            vulkanCapability = vk112Status.vulkanCapability.copy(major = 1, minor = 2, patch = 0),
        )
        val vk12Cap = resolveGraphicsControlCapabilities(status = vk12Status)
        assertFalse(vk12Cap.pbrAutoDisabledForVulkan)
        assertTrue(vk12Cap.pbrMaterialsControlEnabled)
        assertNull(vk12Cap.pbrMaterialsBadgeKey)
        assertTrue(vk12Cap.effectivePbrMaterialsChecked(rawEnabled = true))
        assertFalse(vk12Cap.effectivePbrMaterialsChecked(rawEnabled = false))
        assertEquals(PbrMaterialsSummaryKey.ENABLED, vk12Cap.pbrMaterialsSummaryKey(rawEnabled = true))
        assertEquals(PbrMaterialsSummaryKey.DISABLED, vk12Cap.pbrMaterialsSummaryKey(rawEnabled = false))
    }

    @Test
    fun graphicsControlCapabilitiesGatesPredictivePreloadAndShadowDetailAcrossBackendsAndTiers() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )

        // Filament STANDARD and HIGH_END without Battery Saver: all preload and shadow controls enabled.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val cap = resolveGraphicsControlCapabilities(
                status = filamentStatus,
                deviceTier = tier,
                batterySaverEnabled = false,
            )
            assertTrue(cap.predictivePreloadEnabled)
            assertNull(cap.predictivePreloadBadgeKey)
            assertTrue(cap.effectivePredictivePreloadChecked(true))
            assertFalse(cap.effectivePredictivePreloadChecked(false))
            assertEquals(PredictivePreloadSummaryKey.ENABLED, cap.predictivePreloadSummaryKey(true))
            assertEquals(PredictivePreloadSummaryKey.DISABLED, cap.predictivePreloadSummaryKey(false))

            assertTrue(cap.sunMoonShadowEnabled)
            assertNull(cap.sunMoonShadowBadgeKey)
            assertEquals(SunMoonShadowSummaryKey.AVAILABLE, cap.sunMoonShadowSummaryKey)
            assertTrue(cap.projectorsShadowEnabled)
            assertNull(cap.projectorsShadowBadgeKey)
            assertEquals(ProjectorsShadowSummaryKey.AVAILABLE, cap.projectorsShadowSummaryKey)
            assertEquals(2, cap.effectiveShadowDetail(2))
            assertEquals(1, cap.effectiveShadowDetail(1))
            assertEquals(0, cap.effectiveShadowDetail(0))
        }

        // Filament CONSTRAINED (no Battery Saver): preload and projectors gated; Sun / Moon stays enabled (1 cascade) with CONSTRAINED_TIER badge.
        val filamentConstrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
        )
        assertFalse(filamentConstrained.predictivePreloadEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, filamentConstrained.predictivePreloadBadgeKey)
        assertFalse(filamentConstrained.effectivePredictivePreloadChecked(true))
        assertEquals(PredictivePreloadSummaryKey.CONSTRAINED_TIER, filamentConstrained.predictivePreloadSummaryKey(true))
        assertTrue(filamentConstrained.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, filamentConstrained.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.CONSTRAINED_TIER, filamentConstrained.sunMoonShadowSummaryKey)
        assertFalse(filamentConstrained.projectorsShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, filamentConstrained.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.CONSTRAINED_TIER, filamentConstrained.projectorsShadowSummaryKey)
        assertEquals(1, filamentConstrained.effectiveShadowDetail(2))
        assertEquals(1, filamentConstrained.effectiveShadowDetail(1))
        assertEquals(0, filamentConstrained.effectiveShadowDetail(0))

        // Filament CONSTRAINED + Battery Saver: Battery Saver takes precedence over CONSTRAINED_TIER and pauses Sun / Moon shadows.
        val filamentBatteryConstrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
        )
        assertFalse(filamentBatteryConstrained.predictivePreloadEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, filamentBatteryConstrained.predictivePreloadBadgeKey)
        assertFalse(filamentBatteryConstrained.effectivePredictivePreloadChecked(true))
        assertEquals(PredictivePreloadSummaryKey.BATTERY_SAVER, filamentBatteryConstrained.predictivePreloadSummaryKey(true))
        assertFalse(filamentBatteryConstrained.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, filamentBatteryConstrained.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.BATTERY_SAVER, filamentBatteryConstrained.sunMoonShadowSummaryKey)
        assertFalse(filamentBatteryConstrained.projectorsShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, filamentBatteryConstrained.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.BATTERY_SAVER, filamentBatteryConstrained.projectorsShadowSummaryKey)
        assertEquals(0, filamentBatteryConstrained.effectiveShadowDetail(2))

        // OpenGL ES 3.0 STANDARD without Battery Saver: preload, Sun / Moon, Projectors, bloom options, SSAO, SSR, and FXAA/MSAA 4x enabled; TAA falls back to FXAA and Volumetric Clouds stays Filament-only.
        val gles3Standard = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
        )
        assertTrue(gles3Standard.predictivePreloadEnabled)
        assertNull(gles3Standard.predictivePreloadBadgeKey)
        assertTrue(gles3Standard.sunMoonShadowEnabled)
        assertNull(gles3Standard.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.AVAILABLE, gles3Standard.sunMoonShadowSummaryKey)
        assertTrue(gles3Standard.projectorsShadowEnabled)
        assertNull(gles3Standard.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.AVAILABLE, gles3Standard.projectorsShadowSummaryKey)
        assertEquals(2, gles3Standard.effectiveShadowDetail(2))
        assertFalse(gles3Standard.filamentQualityEnabled)
        assertTrue(gles3Standard.postProcessingQualityEnabled)
        assertTrue(gles3Standard.heavyPostAndAaEnabled)
        assertTrue(gles3Standard.isFilamentBloomOptionsEnabled(rawGlowOn = true))
        assertNull(gles3Standard.filamentBloomOptionsBadgeKey)
        assertTrue(gles3Standard.effectiveBloomLensFlareChecked(rawGlowOn = true, rawLensFlare = true))
        assertTrue(gles3Standard.ssaoEnabled)
        assertNull(gles3Standard.ssaoBadgeKey)
        assertEquals(SsaoSummaryKey.AVAILABLE, gles3Standard.ssaoSummaryKey)
        assertEquals(SsaoQuality.HIGH, gles3Standard.effectiveSsaoQuality(SsaoQuality.HIGH))
        assertTrue(gles3Standard.isSsrEnabled(dynamicSkyIbl = true))
        assertFalse(gles3Standard.isSsrEnabled(dynamicSkyIbl = false))
        assertNull(gles3Standard.ssrBadgeKey)
        assertEquals(SsrSummaryKey.ENABLED, gles3Standard.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertEquals(SsrSummaryKey.NEEDS_IBL, gles3Standard.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = false))
        assertEquals(PhototoolsQualityNoteKey.GLES, gles3Standard.phototoolsQualityNoteKey)
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertFalse(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.NONE, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.NONE))
        assertEquals(AntiAliasingMode.FXAA, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(AntiAliasingMode.MSAA_4X, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.FXAA, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertNull(gles3Standard.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.GLES, gles3Standard.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Standard.volumetricCloudsBadgeKey)

        // OpenGL ES 2.0 STANDARD without Battery Saver: NONE and MSAA_4X enabled; FXAA and TAA disabled -> NONE.
        val gles2Standard = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
        )
        assertTrue(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertTrue(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(AntiAliasingMode.NONE, gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.MSAA_4X, gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertNull(gles2Standard.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.GLES, gles2Standard.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles2Standard.volumetricCloudsBadgeKey)

        // OpenGL ES 3.0 CONSTRAINED without Battery Saver: preload and Projectors gated; Sun / Moon stays enabled (1 cascade) with CONSTRAINED_TIER badge.
        val gles3Constrained = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
        )
        assertFalse(gles3Constrained.predictivePreloadEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, gles3Constrained.predictivePreloadBadgeKey)
        assertTrue(gles3Constrained.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, gles3Constrained.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.CONSTRAINED_TIER, gles3Constrained.sunMoonShadowSummaryKey)
        assertFalse(gles3Constrained.projectorsShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, gles3Constrained.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.CONSTRAINED_TIER, gles3Constrained.projectorsShadowSummaryKey)
        assertEquals(1, gles3Constrained.effectiveShadowDetail(2))
        assertEquals(1, gles3Constrained.effectiveShadowDetail(1))
        assertEquals(0, gles3Constrained.effectiveShadowDetail(0))

        // OpenGL ES 3.0 CONSTRAINED + Battery Saver: BATTERY_SAVER > CONSTRAINED_TIER on both Sun / Moon and Projectors.
        val gles3BatteryConstrained = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
        )
        assertFalse(gles3BatteryConstrained.predictivePreloadEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, gles3BatteryConstrained.predictivePreloadBadgeKey)
        assertFalse(gles3BatteryConstrained.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, gles3BatteryConstrained.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.BATTERY_SAVER, gles3BatteryConstrained.sunMoonShadowSummaryKey)
        assertFalse(gles3BatteryConstrained.projectorsShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, gles3BatteryConstrained.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.BATTERY_SAVER, gles3BatteryConstrained.projectorsShadowSummaryKey)
        assertEquals(0, gles3BatteryConstrained.effectiveShadowDetail(2))

        // OpenGL ES 2.0 CONSTRAINED + Battery Saver: ES_3_0_PLUS > BATTERY_SAVER on both Sun / Moon and Projectors.
        val gles2BatteryConstrained = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
        )
        assertFalse(gles2BatteryConstrained.predictivePreloadEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, gles2BatteryConstrained.predictivePreloadBadgeKey)
        assertFalse(gles2BatteryConstrained.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2BatteryConstrained.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.UNSUPPORTED_ES2, gles2BatteryConstrained.sunMoonShadowSummaryKey)
        assertFalse(gles2BatteryConstrained.projectorsShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2BatteryConstrained.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.UNSUPPORTED_ES2, gles2BatteryConstrained.projectorsShadowSummaryKey)
        assertEquals(0, gles2BatteryConstrained.effectiveShadowDetail(2))
        assertEquals(0, gles2BatteryConstrained.effectiveShadowDetail(1))
    }

    @Test
    fun autoVulkanPreFlightFailsClosedWhenGpuRendererIsBlankOrWhitespace() {
        val baseCapability = VulkanCapabilityInfo(
            supported = true,
            versionRaw = RenderBackendProbe.VULKAN_1_1_VERSION,
            major = 1,
            minor = 1,
            patch = 0,
            hardwareLevel = 0,
            sdkInt = 30,
            gpuRenderer = "",
            deviceModel = "RMX2189",
            board = "mt6765",
        )

        for (blankRenderer in listOf("", "   ", "\t\n")) {
            val status = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.FILAMENT,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.AUTO,
                vulkanCapability = baseCapability.copy(gpuRenderer = blankRenderer),
                filamentInitError = null,
            )
            assertEquals(RenderEngineBackend.FILAMENT, status.activeBackend)
            assertEquals(FilamentBackendApi.OPENGL_ES, status.activeFilamentApi)
            assertFalse(status.fallbackOccurred)
            assertNull(status.fallbackReason)
            assertFalse(status.showFallbackBanner)
        }

        val verifiedStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = baseCapability.copy(gpuRenderer = "Adreno (TM) 740"),
            filamentInitError = null,
        )
        assertEquals(RenderEngineBackend.FILAMENT, verifiedStatus.activeBackend)
        assertEquals(FilamentBackendApi.VULKAN, verifiedStatus.activeFilamentApi)
        assertFalse(verifiedStatus.fallbackOccurred)
        assertNull(verifiedStatus.fallbackReason)

        val explicitVulkanBlankStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            vulkanCapability = baseCapability.copy(gpuRenderer = ""),
            filamentInitError = null,
        )
        assertEquals(RenderEngineBackend.FILAMENT, explicitVulkanBlankStatus.activeBackend)
        assertEquals(FilamentBackendApi.VULKAN, explicitVulkanBlankStatus.activeFilamentApi)
        assertFalse(explicitVulkanBlankStatus.fallbackOccurred)
        assertNull(explicitVulkanBlankStatus.fallbackReason)
    }

    @Test
    fun planetPreFlightAndFactoryUseSharedCapabilityAndFailClosedOnBlankRenderer() = runBlocking {
        val coldStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            requestedFilamentApi = FilamentGraphicsApi.AUTO,
            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
            vulkanCapability = VulkanCapabilityInfo(
                supported = true,
                versionRaw = RenderBackendProbe.VULKAN_1_1_VERSION,
                major = 1,
                minor = 1,
                patch = 0,
                hardwareLevel = 1,
                sdkInt = 30,
                gpuRenderer = "",
                deviceModel = "RMX2189",
                board = "mt6765",
            ),
        )

        // When the shared probe times out with a blank gpuRenderer, planet pre-flight and factory fail closed to OpenGL ES.
        val blocker = CompletableDeferred<Unit>()
        val slowProbeJob = launch(liveIoTestDispatcher()) { blocker.await() }
        try {
            val (timeoutMajor, timeoutMinor, timeoutCap) = awaitSharedRenderBackendProbe(
                probeJob = slowProbeJob,
                statusProvider = { coldStatus },
                timeoutMs = 20L,
            )
            val coldDecision = evaluatePlanetPreFlight(
                vulkanCapability = timeoutCap,
                glesMajor = timeoutMajor,
                glesMinor = timeoutMinor,
                requestedBackend = RenderEngineBackend.FILAMENT,
                filamentApiPreference = FilamentGraphicsApi.AUTO,
                filamentInitError = null,
            )
            assertEquals(RenderEngineBackend.FILAMENT, coldDecision.activeBackend)
            assertEquals(FilamentBackendApi.OPENGL_ES, coldDecision.activeFilamentApi)
            assertTrue(coldDecision.isFilamentSupported)
            assertNull(coldDecision.fallbackReason)

            var factoryApi: FilamentBackendApi? = null
            val (_, factoryStatus) = RenderBackendProbe.createPlanetRendererWithFallbackInternal(
                settings = PlanetRenderSettings(
                    renderEngineBackend = RenderEngineBackend.FILAMENT,
                    filamentGraphicsApi = FilamentGraphicsApi.AUTO,
                ),
                glesMajor = timeoutMajor,
                glesMinor = timeoutMinor,
                vulkanCapability = timeoutCap,
                filamentInitError = null,
                createFilament = { api ->
                    factoryApi = api
                    Triple("filament-$api", api, null)
                },
                createGles = { "gles" },
            )
            assertEquals(FilamentBackendApi.OPENGL_ES, factoryApi)
            assertEquals(FilamentBackendApi.OPENGL_ES, factoryStatus.activeFilamentApi)
            assertFalse(factoryStatus.fallbackOccurred)
            assertNull(factoryStatus.fallbackReason)
        } finally {
            blocker.cancel()
            slowProbeJob.cancel()
        }

        // When the shared probe completes with a verified non-denylisted GPU, planet pre-flight selects Vulkan.
        var sharedStatus = coldStatus
        val probeStarted = CompletableDeferred<Unit>()
        val probeGate = CompletableDeferred<Unit>()
        val completingProbeJob = launch(liveIoTestDispatcher()) {
            probeStarted.complete(Unit)
            probeGate.await()
            sharedStatus = coldStatus.copy(
                vulkanCapability = coldStatus.vulkanCapability.copy(gpuRenderer = "Adreno (TM) 740"),
            )
        }
        var waiter: Deferred<Triple<Int, Int, VulkanCapabilityInfo>>? = null
        try {
            probeStarted.await()
            val activeWaiter = async(start = CoroutineStart.UNDISPATCHED) {
                awaitSharedRenderBackendProbe(
                    probeJob = completingProbeJob,
                    statusProvider = { sharedStatus },
                    timeoutMs = SHARED_RENDER_PROBE_TIMEOUT_MS,
                )
            }
            waiter = activeWaiter
            assertTrue("Waiter should remain active while probe job is gated", activeWaiter.isActive)
            assertFalse("Waiter should not complete before probe job finishes", activeWaiter.isCompleted)
            probeGate.complete(Unit)
            val (readyMajor, readyMinor, readyCap) = activeWaiter.await()
            val readyDecision = evaluatePlanetPreFlight(
                vulkanCapability = readyCap,
                glesMajor = readyMajor,
                glesMinor = readyMinor,
                requestedBackend = RenderEngineBackend.FILAMENT,
                filamentApiPreference = FilamentGraphicsApi.AUTO,
                filamentInitError = null,
            )
            assertEquals(RenderEngineBackend.FILAMENT, readyDecision.activeBackend)
            assertEquals(FilamentBackendApi.VULKAN, readyDecision.activeFilamentApi)
            assertTrue(readyDecision.isFilamentSupported)
            assertNull(readyDecision.fallbackReason)
        } finally {
            probeGate.complete(Unit)
            completingProbeJob.cancel()
            waiter?.cancel()
        }
    }

    @Test
    fun sharedEffectiveBatterySaverCombinesInAppOsAppMirrorAndGameModeBattery() {
        val nominal = DevicePowerState()
        assertFalse(SharedFramePacingCoordinator.resolveEffectiveBatterySaver(false, nominal))
        assertFalse(SharedFramePacingCoordinator.resolveEffectiveBatterySaver(false, null as DevicePowerState?))
        assertFalse(SharedFramePacingCoordinator.resolveEffectiveBatterySaver(false, null as DisplayPowerTelemetry?))

        assertTrue(SharedFramePacingCoordinator.resolveEffectiveBatterySaver(true, nominal))
        assertTrue(
            SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
                false,
                nominal.copy(osPowerSaveMode = true),
            ),
        )
        assertTrue(
            SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
                false,
                nominal.copy(appBatterySaver = true),
            ),
        )
        assertTrue(
            SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
                false,
                DisplayPowerTelemetry(powerState = nominal.copy(gameMode = AndroidGameMode.BATTERY)),
            ),
        )
        assertFalse(
            SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
                false,
                DisplayPowerTelemetry(powerState = nominal.copy(gameMode = AndroidGameMode.PERFORMANCE)),
            ),
        )
    }

    @Test
    fun graphicsControlCapabilitiesGatesControlsUnderThermalProtectionAndRespectsPrecedence() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )

        // Filament STANDARD + thermalProtectionActive: locks dynamic res on, disables preload,
        // Sun/Moon and projector shadows, optional post-FX, and heavy AA/SSAO/SSR while keeping FXAA.
        val filamentThermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
        )
        assertTrue(filamentThermal.thermalProtectionActive)
        assertFalse(filamentThermal.dynamicResolutionEnabled)
        assertTrue(filamentThermal.dynamicResolutionLockedOn)
        assertTrue(filamentThermal.effectiveDynamicResolutionChecked(false))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.dynamicResolutionBadgeKey)
        assertEquals(DynamicResolutionSummaryKey.THERMAL_THROTTLING, filamentThermal.dynamicResolutionSummaryKey(false))

        assertFalse(filamentThermal.predictivePreloadEnabled)
        assertFalse(filamentThermal.effectivePredictivePreloadChecked(true))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.predictivePreloadBadgeKey)
        assertEquals(PredictivePreloadSummaryKey.THERMAL_THROTTLING, filamentThermal.predictivePreloadSummaryKey(true))

        assertFalse(filamentThermal.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.THERMAL_THROTTLING, filamentThermal.sunMoonShadowSummaryKey)
        assertFalse(filamentThermal.projectorsShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.THERMAL_THROTTLING, filamentThermal.projectorsShadowSummaryKey)
        assertEquals(0, filamentThermal.effectiveShadowDetail(2))

        assertFalse(filamentThermal.optionalPostFxEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.optionalPostFxBadgeKey)
        assertFalse(filamentThermal.glowBloomEnabled)
        assertFalse(filamentThermal.effectiveGlowBloomChecked(true))
        assertEquals(GlowBloomSummaryKey.THERMAL_THROTTLING, filamentThermal.glowBloomSummaryKey(true))
        assertFalse(filamentThermal.isBloomStrengthEnabled(true))
        assertEquals(BloomStrengthSummaryKey.THERMAL_THROTTLING, filamentThermal.bloomStrengthSummaryKey(true))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.filamentBloomOptionsBadgeKey)
        assertFalse(filamentThermal.godRaysEnabled)
        assertEquals(OptionalPostFxSummaryKey.THERMAL_THROTTLING, filamentThermal.godRaysSummaryKey)
        assertFalse(filamentThermal.skyAuroraEnabled)
        assertEquals(OptionalPostFxSummaryKey.THERMAL_THROTTLING, filamentThermal.skyAuroraSummaryKey)
        assertEquals(PhototoolsPostFxNoticeKey.THERMAL_THROTTLING, filamentThermal.phototoolsPostFxNoticeKey)

        assertFalse(filamentThermal.heavyPostAndAaEnabled)
        assertTrue(filamentThermal.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertTrue(filamentThermal.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(filamentThermal.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(filamentThermal.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.THERMAL_THROTTLING, filamentThermal.antiAliasingSummaryKey)
        assertFalse(filamentThermal.ssaoEnabled)
        assertEquals(SsaoQuality.OFF, filamentThermal.effectiveSsaoQuality(SsaoQuality.HIGH))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.ssaoBadgeKey)
        assertEquals(SsaoSummaryKey.THERMAL_THROTTLING, filamentThermal.ssaoSummaryKey)
        assertFalse(filamentThermal.isSsrEnabled(dynamicSkyIbl = true))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, filamentThermal.ssrBadgeKey)
        assertEquals(SsrSummaryKey.THERMAL_THROTTLING, filamentThermal.ssrSummaryKey(true, dynamicSkyIbl = true))
        assertEquals(PhototoolsQualityNoteKey.THERMAL_THROTTLING, filamentThermal.phototoolsQualityNoteKey)

        // THERMAL_THROTTLING takes precedence over CONSTRAINED_TIER; BATTERY_SAVER takes precedence over THERMAL_THROTTLING.
        val constrainedThermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, constrainedThermal.dynamicResolutionBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, constrainedThermal.glowBloomBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, constrainedThermal.antiAliasingBadgeKey)

        val batteryAndThermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndThermal.dynamicResolutionBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndThermal.glowBloomBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndThermal.antiAliasingBadgeKey)

        // GLES 3.0 + thermalProtectionActive: Sun/Moon and Projectors shadows disabled with THERMAL_THROTTLING.
        val gles3Thermal = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
        )
        assertFalse(gles3Thermal.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles3Thermal.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.THERMAL_THROTTLING, gles3Thermal.sunMoonShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles3Thermal.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.THERMAL_THROTTLING, gles3Thermal.projectorsShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles3Thermal.ssaoBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles3Thermal.ssrBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles3Thermal.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.THERMAL_THROTTLING, gles3Thermal.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Thermal.volumetricCloudsBadgeKey)
        assertEquals(PhototoolsQualityNoteKey.THERMAL_THROTTLING, gles3Thermal.phototoolsQualityNoteKey)
        assertEquals(0, gles3Thermal.effectiveShadowDetail(2))

        // GLES 2.0 + thermalProtectionActive: ES_3_0_PLUS > THERMAL_THROTTLING on dynamic res, shadows, and post-processing; AA uses THERMAL_THROTTLING and Volumetric Clouds stays FILAMENT_ONLY.
        val gles2Thermal = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Thermal.dynamicResolutionBadgeKey)
        assertEquals(DynamicResolutionSummaryKey.UNSUPPORTED_ES2, gles2Thermal.dynamicResolutionSummaryKey(true))
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Thermal.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.UNSUPPORTED_ES2, gles2Thermal.sunMoonShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Thermal.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.UNSUPPORTED_ES2, gles2Thermal.projectorsShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Thermal.ssaoBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Thermal.ssrBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles2Thermal.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.THERMAL_THROTTLING, gles2Thermal.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles2Thermal.volumetricCloudsBadgeKey)
    }

    @Test
    fun graphicsControlCapabilitiesGatesStereoPreviewAcrossTiersPowerAndThermalPrecedence() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 0,
        )

        // STANDARD and HIGH_END with normal power/thermal: stereo preview enabled.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (status in listOf(filamentStatus, gles3Status)) {
                val cap = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = tier,
                    batterySaverEnabled = false,
                    thermalProtectionActive = false,
                )
                assertTrue(cap.stereoPreviewEnabled)
                assertNull(cap.stereoPreviewBadgeKey)
                assertTrue(cap.effectiveStereoPreviewChecked(true))
                assertFalse(cap.effectiveStereoPreviewChecked(false))
                assertEquals(StereoPreviewSummaryKey.ENABLED, cap.stereoPreviewSummaryKey(true))
                assertEquals(StereoPreviewSummaryKey.DISABLED, cap.stereoPreviewSummaryKey(false))
            }
        }

        // CONSTRAINED tier: disabled with CONSTRAINED_TIER badge; stored rawEnabled=true still yields effective false.
        val constrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
        )
        assertFalse(constrained.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrained.stereoPreviewBadgeKey)
        assertFalse(constrained.effectiveStereoPreviewChecked(true))
        assertEquals(StereoPreviewSummaryKey.CONSTRAINED_TIER, constrained.stereoPreviewSummaryKey(true))
        assertEquals(StereoPreviewSummaryKey.CONSTRAINED_TIER, constrained.stereoPreviewSummaryKey(false))

        // Thermal throttling on STANDARD: disabled with THERMAL_THROTTLING badge.
        val thermal = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
        )
        assertFalse(thermal.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.stereoPreviewBadgeKey)
        assertFalse(thermal.effectiveStereoPreviewChecked(true))
        assertEquals(StereoPreviewSummaryKey.THERMAL_THROTTLING, thermal.stereoPreviewSummaryKey(true))

        // Battery Saver on HIGH_END: disabled with BATTERY_SAVER badge.
        val battery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = true,
            thermalProtectionActive = false,
        )
        assertFalse(battery.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, battery.stereoPreviewBadgeKey)
        assertFalse(battery.effectiveStereoPreviewChecked(true))
        assertEquals(StereoPreviewSummaryKey.BATTERY_SAVER, battery.stereoPreviewSummaryKey(true))

        // Precedence: THERMAL_THROTTLING overrides CONSTRAINED_TIER; BATTERY_SAVER overrides both.
        val constrainedThermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
        )
        assertFalse(constrainedThermal.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, constrainedThermal.stereoPreviewBadgeKey)
        assertEquals(StereoPreviewSummaryKey.THERMAL_THROTTLING, constrainedThermal.stereoPreviewSummaryKey(true))

        val allThree = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
        )
        assertFalse(allThree.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, allThree.stereoPreviewBadgeKey)
        assertEquals(StereoPreviewSummaryKey.BATTERY_SAVER, allThree.stereoPreviewSummaryKey(true))

        // Governor CONSERVE on STANDARD and HIGH_END across Filament and GLES3:
        // disabled, unchecked, GOVERNOR_CONSERVE badge and summary regardless of raw preference.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (status in listOf(filamentStatus, gles3Status)) {
                val conserve = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = tier,
                    batterySaverEnabled = false,
                    thermalProtectionActive = false,
                    governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                )
                assertFalse(conserve.stereoPreviewEnabled)
                assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, conserve.stereoPreviewBadgeKey)
                assertFalse(conserve.effectiveStereoPreviewChecked(true))
                assertFalse(conserve.effectiveStereoPreviewChecked(false))
                assertEquals(StereoPreviewSummaryKey.GOVERNOR_CONSERVE, conserve.stereoPreviewSummaryKey(true))
                assertEquals(StereoPreviewSummaryKey.GOVERNOR_CONSERVE, conserve.stereoPreviewSummaryKey(false))
            }
        }

        // Governor BALANCED and FULL passthrough: stereo preview restores from stored preference.
        for (budgetTier in listOf(AdaptiveFrameGovernor.BudgetTier.BALANCED, AdaptiveFrameGovernor.BudgetTier.FULL)) {
            val passthrough = resolveGraphicsControlCapabilities(
                status = filamentStatus,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                governorBudgetTier = budgetTier,
            )
            assertTrue(passthrough.stereoPreviewEnabled)
            assertNull(passthrough.stereoPreviewBadgeKey)
            assertTrue(passthrough.effectiveStereoPreviewChecked(true))
            assertFalse(passthrough.effectiveStereoPreviewChecked(false))
            assertEquals(StereoPreviewSummaryKey.ENABLED, passthrough.stereoPreviewSummaryKey(true))
            assertEquals(StereoPreviewSummaryKey.DISABLED, passthrough.stereoPreviewSummaryKey(false))
        }

        // Precedence with CONSERVE: BATTERY_SAVER > THERMAL_THROTTLING > CONSTRAINED_TIER > GOVERNOR_CONSERVE.
        val constrainedConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertFalse(constrainedConserve.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedConserve.stereoPreviewBadgeKey)
        assertEquals(StereoPreviewSummaryKey.CONSTRAINED_TIER, constrainedConserve.stereoPreviewSummaryKey(true))

        val thermalConserve = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertFalse(thermalConserve.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalConserve.stereoPreviewBadgeKey)
        assertEquals(StereoPreviewSummaryKey.THERMAL_THROTTLING, thermalConserve.stereoPreviewSummaryKey(true))

        val batteryConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertFalse(batteryConserve.stereoPreviewEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryConserve.stereoPreviewBadgeKey)
        assertEquals(StereoPreviewSummaryKey.BATTERY_SAVER, batteryConserve.stereoPreviewSummaryKey(true))
    }

    @Test
    fun graphicsControlCapabilitiesResolvesGovernorBudgetTierAndSliderBadgePrecedence() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        fun statsWithTier(tier: String) = WorldStats(
            thermalGovernor = ThermalGovernorTelemetry(
                budgetTier = tier,
                emaFrameTimeMs = 16.0f,
                targetFrameTimeMs = 16.67f,
                thermalPressure = "NONE",
                thermalHeadroom = null,
                thermalHeadroomTier = "NORMAL",
                effectiveBatterySaver = false,
                androidGameMode = "STANDARD",
                preferPowerEfficiency = false,
                gpuOverloaded = false,
            ),
        )

        assertNull(resolveActiveGovernorBudgetTier(WorldStats(thermalGovernor = null)))
        assertNull(resolveActiveGovernorBudgetTier(statsWithTier("")))
        assertEquals(
            AdaptiveFrameGovernor.BudgetTier.FULL,
            resolveActiveGovernorBudgetTier(statsWithTier("FULL")),
        )
        assertEquals(
            AdaptiveFrameGovernor.BudgetTier.BALANCED,
            resolveActiveGovernorBudgetTier(statsWithTier("BALANCED")),
        )
        assertEquals(
            AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            resolveActiveGovernorBudgetTier(statsWithTier("CONSERVE")),
        )
        assertEquals(
            AdaptiveFrameGovernor.BudgetTier.BALANCED,
            parseGovernorBudgetTier("balanced"),
        )
        assertNull(parseGovernorBudgetTier("invalid_tier"))

        // FULL tier produces no governor badge even if a slider were marked scaled down.
        val fullCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.FULL, fullCap.governorBudgetTier)
        assertNull(fullCap.governorBadgeKey)
        assertNull(fullCap.sliderGovernorBadgeKey(isScaledDown = true))

        // BALANCED tier exposes GOVERNOR_BALANCED when scaled down, null when not scaled down.
        val balancedCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedCap.sliderGovernorBadgeKey(isScaledDown = true))
        assertNull(balancedCap.sliderGovernorBadgeKey(isScaledDown = false))

        // CONSERVE tier exposes GOVERNOR_CONSERVE when scaled down.
        val conserveCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, conserveCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, conserveCap.sliderGovernorBadgeKey(isScaledDown = true))

        // Thermal protection forces effective CONSERVE tier with THERMAL_THROTTLING badge precedence.
        val thermalCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, thermalCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalCap.sliderGovernorBadgeKey(isScaledDown = true))

        // Battery Saver forces effective CONSERVE tier with BATTERY_SAVER badge precedence over thermal.
        val batteryCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, batteryCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryCap.sliderGovernorBadgeKey(isScaledDown = true))
    }

    @Test
    fun shadowResolutionStateMatchesFilamentAndGlesCeilingsAndClampDetection() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val glesStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        val filamentStandard = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        val glesStandard = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.STANDARD,
        )

        // Detail 1 (Sun & Moon) caps at 1024px on a 1080x1920 viewport.
        val filamentDetail1Half = filamentStandard.resolveShadowResolution(
            shadowDetail = 1,
            shadowScale = 0.5f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(1024, filamentDetail1Half.maxShadowMapSize)
        assertEquals(1024, filamentDetail1Half.effectiveShadowMapSize)
        assertFalse(filamentDetail1Half.isCapped)
        assertEquals(ShadowResolutionCapReason.DETAIL_LEVEL_CAP, filamentDetail1Half.capReason)

        val filamentDetail1One = filamentStandard.resolveShadowResolution(
            shadowDetail = 1,
            shadowScale = 1.0f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(1024, filamentDetail1One.maxShadowMapSize)
        assertEquals(1024, filamentDetail1One.effectiveShadowMapSize)
        assertTrue(filamentDetail1One.isCapped)

        val filamentDetail1Max = filamentStandard.resolveShadowResolution(
            shadowDetail = 1,
            shadowScale = 1.5f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(1024, filamentDetail1Max.maxShadowMapSize)
        assertEquals(1024, filamentDetail1Max.effectiveShadowMapSize)
        assertTrue(filamentDetail1Max.isCapped)

        // Detail 2 (Sun/Moon + Projectors) caps at 2048px on a 1080x1920 viewport.
        val filamentDetail2Half = filamentStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 0.5f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(2048, filamentDetail2Half.maxShadowMapSize)
        assertEquals(1024, filamentDetail2Half.effectiveShadowMapSize)
        assertFalse(filamentDetail2Half.isCapped)

        val filamentDetail2One = filamentStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.0f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(2048, filamentDetail2One.maxShadowMapSize)
        assertEquals(2048, filamentDetail2One.effectiveShadowMapSize)
        assertFalse(filamentDetail2One.isCapped)

        val filamentDetail2Max = filamentStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.5f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(2048, filamentDetail2Max.maxShadowMapSize)
        assertEquals(2048, filamentDetail2Max.effectiveShadowMapSize)
        assertTrue(filamentDetail2Max.isCapped)

        // OpenGL ES clamps baseDim to maxSize before scaling: 0.5x of 1920 -> 976, 1.0x -> 1936, 1.5x -> 2048 capped.
        val glesDetail2Half = glesStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 0.5f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(2048, glesDetail2Half.maxShadowMapSize)
        assertEquals(976, glesDetail2Half.effectiveShadowMapSize)
        assertFalse(glesDetail2Half.isCapped)

        val glesDetail2One = glesStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.0f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(2048, glesDetail2One.maxShadowMapSize)
        assertEquals(1936, glesDetail2One.effectiveShadowMapSize)
        assertFalse(glesDetail2One.isCapped)

        val glesDetail2Max = glesStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.5f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(2048, glesDetail2Max.maxShadowMapSize)
        assertEquals(2048, glesDetail2Max.effectiveShadowMapSize)
        assertTrue(glesDetail2Max.isCapped)

        // Smaller 720p viewport quantizes to 1024 at 1.0x and 2048 at 1.5x on Detail 2.
        val filament720One = filamentStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.0f,
            viewportWidth = 720,
            viewportHeight = 1280,
        )
        assertEquals(1024, filament720One.effectiveShadowMapSize)
        assertFalse(filament720One.isCapped)

        val filament720Max = filamentStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.5f,
            viewportWidth = 720,
            viewportHeight = 1280,
        )
        assertEquals(2048, filament720Max.effectiveShadowMapSize)
        assertFalse(filament720Max.isCapped)

        // DeviceTier.CONSTRAINED enforces 1024px ceiling even for Detail 2.
        val constrainedCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val constrainedRes = constrainedCap.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.5f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(1024, constrainedRes.maxShadowMapSize)
        assertEquals(1024, constrainedRes.effectiveShadowMapSize)
        assertTrue(constrainedRes.isCapped)
        assertEquals(ShadowResolutionCapReason.CONSTRAINED_TIER, constrainedRes.capReason)

        // Battery Saver enforces 1024px ceiling even for Detail 2.
        val batteryCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = true,
        )
        val batteryRes = batteryCap.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.0f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(1024, batteryRes.maxShadowMapSize)
        assertEquals(1024, batteryRes.effectiveShadowMapSize)
        assertTrue(batteryRes.isCapped)
        assertEquals(ShadowResolutionCapReason.BATTERY_SAVER, batteryRes.capReason)

        // Thermal protection or GPU overload enforces 1024px ceiling even for Detail 2.
        val thermalCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            thermalProtectionActive = true,
        )
        val thermalRes = thermalCap.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.0f,
            viewportWidth = 1080,
            viewportHeight = 1920,
        )
        assertEquals(1024, thermalRes.maxShadowMapSize)
        assertEquals(1024, thermalRes.effectiveShadowMapSize)
        assertTrue(thermalRes.isCapped)
        assertEquals(ShadowResolutionCapReason.THERMAL_OR_GPU_LIMIT, thermalRes.capReason)

        val gpuOverloadRes = filamentStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.0f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            gpuOverloaded = true,
        )
        assertEquals(1024, gpuOverloadRes.maxShadowMapSize)
        assertEquals(1024, gpuOverloadRes.effectiveShadowMapSize)
        assertTrue(gpuOverloadRes.isCapped)
        assertEquals(ShadowResolutionCapReason.THERMAL_OR_GPU_LIMIT, gpuOverloadRes.capReason)

        // Zero/unavailable viewport dimensions fall back to ceiling readout without claiming clamp.
        val unavailableViewport = filamentStandard.resolveShadowResolution(
            shadowDetail = 2,
            shadowScale = 1.5f,
            viewportWidth = 0,
            viewportHeight = 0,
        )
        assertEquals(2048, unavailableViewport.maxShadowMapSize)
        assertNull(unavailableViewport.effectiveShadowMapSize)
        assertFalse(unavailableViewport.isCapped)
    }

    @Test
    fun gles2StandardWithoutBatterySaverGatesGlowAndBloomWhileKeepingGodRaysAndSkyAuroraUnlocked() {
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )
        val cap = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
        )

        assertFalse(cap.postProcessingQualityEnabled)
        assertFalse(cap.glowBloomEnabled)
        assertFalse(cap.effectiveGlowBloomChecked(true))
        assertFalse(cap.effectiveGlowBloomChecked(false))
        assertFalse(cap.isBloomStrengthEnabled(true))
        assertFalse(cap.isBloomStrengthEnabled(false))
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, cap.glowBloomBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, cap.bloomStrengthBadgeKey)
        assertEquals(GlowBloomSummaryKey.UNSUPPORTED_ES2, cap.glowBloomSummaryKey(true))
        assertEquals(GlowBloomSummaryKey.UNSUPPORTED_ES2, cap.glowBloomSummaryKey(false))
        assertEquals(BloomStrengthSummaryKey.UNSUPPORTED_ES2, cap.bloomStrengthSummaryKey(true))
        assertEquals(BloomStrengthSummaryKey.UNSUPPORTED_ES2, cap.bloomStrengthSummaryKey(false))

        assertTrue(cap.optionalPostFxEnabled)
        assertNull(cap.optionalPostFxBadgeKey)
        assertTrue(cap.godRaysEnabled)
        assertTrue(cap.effectiveGodRaysChecked(true))
        assertNull(cap.godRaysBadgeKey)
        assertEquals(OptionalPostFxSummaryKey.AVAILABLE, cap.godRaysSummaryKey)
        assertTrue(cap.skyAuroraEnabled)
        assertTrue(cap.effectiveSkyAuroraChecked(true))
        assertNull(cap.skyAuroraBadgeKey)
        assertEquals(OptionalPostFxSummaryKey.AVAILABLE, cap.skyAuroraSummaryKey)
    }

    @Test
    fun openGlEs3DepthPostFxFallbackDisablesMsaaAndMapsDedicatedSummaryResource() {
        val gles3Cap = resolveGraphicsControlCapabilities(
            status = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
            deviceTier = DeviceTier.STANDARD,
        )
        val filamentCap = resolveGraphicsControlCapabilities(
            status = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
            deviceTier = DeviceTier.STANDARD,
        )
        val gles2Cap = resolveGraphicsControlCapabilities(
            status = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 2,
                detectedGlesMinor = 0,
            ),
            deviceTier = DeviceTier.STANDARD,
        )

        // SSAO, SSR (with dynamicSkyIbl), and DoF activate the ES 3.0 fallback; SSR without IBL does not.
        assertTrue(gles3Cap.isGles3DepthPostFxActive(SsaoQuality.MEDIUM, ssrEnabled = false, dynamicSkyIbl = false, dofEnabled = false))
        assertTrue(gles3Cap.isGles3DepthPostFxActive(SsaoQuality.OFF, ssrEnabled = true, dynamicSkyIbl = true, dofEnabled = false))
        assertFalse(gles3Cap.isGles3DepthPostFxActive(SsaoQuality.OFF, ssrEnabled = true, dynamicSkyIbl = false, dofEnabled = false))
        assertTrue(gles3Cap.isGles3DepthPostFxActive(SsaoQuality.OFF, ssrEnabled = false, dynamicSkyIbl = false, dofEnabled = true))

        assertFalse(gles3Cap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X, depthPostFxActive = true))
        assertTrue(gles3Cap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA, depthPostFxActive = true))
        assertEquals(
            AntiAliasingMode.FXAA,
            gles3Cap.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = true),
        )
        assertEquals(
            AntiAliasingSummaryKey.GLES3_DEPTH_POSTFX_FALLBACK,
            gles3Cap.antiAliasingSummaryKey(depthPostFxActive = true),
        )
        assertEquals(
            app.linkpoint.viewer.uicomponents.R.string.settings_graphics_aa_summary_gles3_depth_fallback,
            antiAliasingSummaryRes(AntiAliasingSummaryKey.GLES3_DEPTH_POSTFX_FALLBACK),
        )

        // Filament and ES 2.0 remain unaffected.
        assertFalse(filamentCap.isGles3DepthPostFxActive(SsaoQuality.HIGH, ssrEnabled = true, dynamicSkyIbl = true, dofEnabled = true))
        assertEquals(
            AntiAliasingMode.MSAA_4X,
            filamentCap.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = true),
        )
        assertEquals(AntiAliasingSummaryKey.AVAILABLE, filamentCap.antiAliasingSummaryKey(depthPostFxActive = true))

        assertFalse(gles2Cap.isGles3DepthPostFxActive(SsaoQuality.HIGH, ssrEnabled = true, dynamicSkyIbl = true, dofEnabled = true))
        assertEquals(
            AntiAliasingMode.MSAA_4X,
            gles2Cap.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = true),
        )
        assertEquals(AntiAliasingSummaryKey.GLES, gles2Cap.antiAliasingSummaryKey(depthPostFxActive = true))
    }
}

package app.linkpoint.viewer.theme

import android.content.SharedPreferences
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshots.Snapshot
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.components.WinampEqMath
import app.linkpoint.viewer.ui.components.XmbSilkWaveMath
import app.linkpoint.viewer.ui.components.fromLiveTelemetry
import app.linkpoint.viewer.ui.shouldAnimateDesktopSilkWaveBackdrop
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.DevicePowerState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

/**
 * Exhaustive JVM unit and contract tests for [UiEffectsPolicy], startup hardware-tier defaults
 * in [Prefs], and zero-allocation / power-gating contracts for UI effects.
 */
class UiEffectsPolicyTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun classifyHardwareTierHandlesLowRamAndMemoryClassThresholds() {
        assertEquals(
            DeviceHardwareTier.CONSTRAINED,
            UiEffectsPolicy.classifyHardwareTier(isLowRamDevice = true, memoryClassMb = 512),
        )
        assertEquals(
            DeviceHardwareTier.CONSTRAINED,
            UiEffectsPolicy.classifyHardwareTier(isLowRamDevice = false, memoryClassMb = 64),
        )
        assertEquals(
            DeviceHardwareTier.CONSTRAINED,
            UiEffectsPolicy.classifyHardwareTier(
                isLowRamDevice = false,
                memoryClassMb = UiEffectsPolicy.LOW_MEMORY_CLASS_MB,
            ),
        )
        assertEquals(
            DeviceHardwareTier.STANDARD,
            UiEffectsPolicy.classifyHardwareTier(
                isLowRamDevice = false,
                memoryClassMb = UiEffectsPolicy.LOW_MEMORY_CLASS_MB + 1,
            ),
        )
        assertEquals(
            DeviceHardwareTier.STANDARD,
            UiEffectsPolicy.classifyHardwareTier(isLowRamDevice = false, memoryClassMb = 256),
        )
        assertEquals(
            DeviceHardwareTier.STANDARD,
            UiEffectsPolicy.classifyHardwareTier(isLowRamDevice = false, memoryClassMb = 0),
        )
    }

    @Test
    fun resolveCoversEveryCombinationOfPreferencesHardwarePowerThermalAndReducedMotion() {
        val prefOptions = listOf<Boolean?>(null, false, true)
        val tiers = DeviceHardwareTier.entries
        val bools = listOf(false, true)
        var testedCases = 0

        for (crtPref in prefOptions) {
            for (glassPref in prefOptions) {
                for (tier in tiers) {
                    for (appBatterySaver in bools) {
                        for (osPowerSaveMode in bools) {
                            for (thermalThrottling in bools) {
                                for (reducedMotion in bools) {
                                    testedCases++
                                    val state = UiEffectsPolicy.resolve(
                                        crtPreference = crtPref,
                                        glassPreference = glassPref,
                                        hardwareTier = tier,
                                        appBatterySaver = appBatterySaver,
                                        osPowerSaveMode = osPowerSaveMode,
                                        thermalThrottling = thermalThrottling,
                                        reducedMotion = reducedMotion,
                                    )
                                    val defaultOn = tier != DeviceHardwareTier.CONSTRAINED
                                    val desiredCrt = crtPref ?: defaultOn
                                    val desiredGlass = glassPref ?: defaultOn
                                    val suspended = appBatterySaver || osPowerSaveMode || thermalThrottling

                                    assertEquals(
                                        "powerOrThermalSuspended mismatch",
                                        suspended,
                                        state.powerOrThermalSuspended,
                                    )
                                    assertEquals(
                                        "crtEffectsEnabled mismatch",
                                        desiredCrt && !suspended && !reducedMotion,
                                        state.crtEffectsEnabled,
                                    )
                                    assertEquals(
                                        "glassEffectsEnabled mismatch",
                                        desiredGlass && !suspended,
                                        state.glassEffectsEnabled,
                                    )
                                    assertEquals(
                                        "decorativeAnimationsEnabled mismatch",
                                        tier != DeviceHardwareTier.CONSTRAINED && !suspended && !reducedMotion,
                                        state.decorativeAnimationsEnabled,
                                    )
                                    assertEquals(
                                        "crtPausedByPowerPolicy mismatch",
                                        desiredCrt && suspended,
                                        state.crtPausedByPowerPolicy,
                                    )
                                    assertEquals(
                                        "glassPausedByPowerPolicy mismatch",
                                        desiredGlass && suspended,
                                        state.glassPausedByPowerPolicy,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        assertEquals(288, testedCases)
    }

    @Test
    fun resolveFromDevicePowerStateSuspendsOnBatterySaverOsPowerSaveAndThermalProtection() {
        val normal = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            powerState = DevicePowerState(),
        )
        assertTrue(normal.crtEffectsEnabled)
        assertTrue(normal.glassEffectsEnabled)
        assertTrue(normal.decorativeAnimationsEnabled)
        assertFalse(normal.powerOrThermalSuspended)
        assertFalse(normal.crtPausedByPowerPolicy)
        assertFalse(normal.glassPausedByPowerPolicy)

        val appSaver = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            powerState = DevicePowerState(appBatterySaver = true),
        )
        assertFalse(appSaver.crtEffectsEnabled)
        assertFalse(appSaver.glassEffectsEnabled)
        assertFalse(appSaver.decorativeAnimationsEnabled)
        assertTrue(appSaver.powerOrThermalSuspended)
        assertTrue(appSaver.crtPausedByPowerPolicy)
        assertTrue(appSaver.glassPausedByPowerPolicy)

        val osSaver = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            powerState = DevicePowerState(osPowerSaveMode = true),
        )
        assertFalse(osSaver.crtEffectsEnabled)
        assertFalse(osSaver.glassEffectsEnabled)
        assertFalse(osSaver.decorativeAnimationsEnabled)
        assertTrue(osSaver.powerOrThermalSuspended)

        val thermalHeadroomCritical = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            powerState = DevicePowerState(thermalHeadroom = DevicePowerState.THERMAL_HEADROOM_CRITICAL_THRESHOLD),
        )
        assertFalse(thermalHeadroomCritical.crtEffectsEnabled)
        assertFalse(thermalHeadroomCritical.glassEffectsEnabled)
        assertFalse(thermalHeadroomCritical.decorativeAnimationsEnabled)
        assertTrue(thermalHeadroomCritical.powerOrThermalSuspended)

        val preThrottleOnly = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            powerState = DevicePowerState(thermalHeadroom = DevicePowerState.THERMAL_HEADROOM_WARN_THRESHOLD),
        )
        assertTrue(preThrottleOnly.crtEffectsEnabled)
        assertTrue(preThrottleOnly.glassEffectsEnabled)
        assertTrue(preThrottleOnly.decorativeAnimationsEnabled)
        assertFalse(preThrottleOnly.powerOrThermalSuspended)

        val gameModeBattery = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            powerState = DevicePowerState(gameMode = AndroidGameMode.BATTERY),
        )
        assertFalse(gameModeBattery.crtEffectsEnabled)
        assertFalse(gameModeBattery.glassEffectsEnabled)
        assertFalse(gameModeBattery.decorativeAnimationsEnabled)
        assertTrue(gameModeBattery.powerOrThermalSuspended)
        assertTrue(gameModeBattery.crtPausedByPowerPolicy)
        assertTrue(gameModeBattery.glassPausedByPowerPolicy)
        assertTrue(UiEffectsPolicy.isPowerOrThermalSuspended(DevicePowerState(gameMode = AndroidGameMode.BATTERY)))
        assertTrue(
            UiEffectsPolicy.isPowerOrThermalSuspended(
                appBatterySaver = false,
                osPowerSaveMode = false,
                thermalThrottling = false,
                gameModeBattery = true,
            ),
        )

        val primitiveGameModeBattery = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            gameModeBattery = true,
        )
        assertTrue(primitiveGameModeBattery.powerOrThermalSuspended)
        assertFalse(primitiveGameModeBattery.crtEffectsEnabled)
        assertFalse(primitiveGameModeBattery.glassEffectsEnabled)

        for (mode in listOf(AndroidGameMode.STANDARD, AndroidGameMode.PERFORMANCE, AndroidGameMode.CUSTOM, AndroidGameMode.UNSUPPORTED)) {
            val state = UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                hardwareTier = DeviceHardwareTier.STANDARD,
                powerState = DevicePowerState(gameMode = mode),
            )
            assertFalse("powerOrThermalSuspended must be false for $mode", state.powerOrThermalSuspended)
            assertTrue("crtEffectsEnabled must remain true for $mode", state.crtEffectsEnabled)
            assertTrue("glassEffectsEnabled must remain true for $mode", state.glassEffectsEnabled)
        }
    }

    @Test
    fun prefsUsesHardwareTierOnlyWhenKeysAreUnsetAndBatterySaverNeverMutatesPrefs() {
        val constrainedStore = InMemorySharedPreferences()
        val constrainedPrefs = Prefs(constrainedStore, DeviceHardwareTier.CONSTRAINED)
        assertFalse(constrainedPrefs.crtEffectsEnabled)
        assertFalse(constrainedPrefs.glassEffectsEnabled)
        assertFalse("Reading unset defaults must not mutate SharedPreferences", constrainedStore.contains("crt_effects_enabled"))
        assertFalse("Reading unset defaults must not mutate SharedPreferences", constrainedStore.contains("glass_effects_enabled"))

        // Explicit user opt-in overrides constrained tier default
        constrainedPrefs.crtEffectsEnabled = true
        constrainedPrefs.glassEffectsEnabled = true
        assertTrue(constrainedPrefs.crtEffectsEnabled)
        assertTrue(constrainedPrefs.glassEffectsEnabled)

        val standardStore = InMemorySharedPreferences()
        val standardPrefs = Prefs(standardStore, DeviceHardwareTier.STANDARD)
        assertTrue(standardPrefs.crtEffectsEnabled)
        assertTrue(standardPrefs.glassEffectsEnabled)
        assertFalse(standardStore.contains("crt_effects_enabled"))
        assertFalse(standardStore.contains("glass_effects_enabled"))

        // Toggling Battery Saver on and off suspends and restores effective effects without mutating SharedPreferences
        val duringSaver = UiEffectsPolicy.resolve(
            crtPreference = standardPrefs.crtEffectsEnabled,
            glassPreference = standardPrefs.glassEffectsEnabled,
            hardwareTier = standardPrefs.hardwareTier,
            appBatterySaver = true,
        )
        assertFalse(duringSaver.crtEffectsEnabled)
        assertFalse(duringSaver.glassEffectsEnabled)
        assertTrue(duringSaver.crtPausedByPowerPolicy)
        assertTrue(duringSaver.glassPausedByPowerPolicy)
        assertFalse(standardStore.contains("crt_effects_enabled"))
        assertFalse(standardStore.contains("glass_effects_enabled"))

        val afterSaver = UiEffectsPolicy.resolve(
            crtPreference = standardPrefs.crtEffectsEnabled,
            glassPreference = standardPrefs.glassEffectsEnabled,
            hardwareTier = standardPrefs.hardwareTier,
            appBatterySaver = false,
        )
        assertTrue(afterSaver.crtEffectsEnabled)
        assertTrue(afterSaver.glassEffectsEnabled)
        assertFalse(afterSaver.crtPausedByPowerPolicy)
        assertFalse(afterSaver.glassPausedByPowerPolicy)
    }

    @Test
    fun prefsAlignsDeviceTierDefaultsAndHardwareTierFallbacks() {
        val constrainedFromDefaults = Prefs(InMemorySharedPreferences(), DeviceTierDefaults.CONSTRAINED)
        assertEquals(DeviceHardwareTier.CONSTRAINED, constrainedFromDefaults.hardwareTier)
        assertFalse(constrainedFromDefaults.crtEffectsEnabled)
        assertFalse(constrainedFromDefaults.glassEffectsEnabled)

        val highEndFromDefaults = Prefs(InMemorySharedPreferences(), DeviceTierDefaults.HIGH_END)
        assertEquals(DeviceHardwareTier.STANDARD, highEndFromDefaults.hardwareTier)
        assertTrue(highEndFromDefaults.crtEffectsEnabled)
        assertTrue(highEndFromDefaults.glassEffectsEnabled)

        val constrainedFromHardware = Prefs(InMemorySharedPreferences(), DeviceHardwareTier.CONSTRAINED)
        assertEquals(DeviceTierDefaults.CONSTRAINED, constrainedFromHardware.deviceTierDefaults)
        assertFalse(constrainedFromHardware.crtEffectsEnabled)
        assertFalse(constrainedFromHardware.glassEffectsEnabled)
    }

    @Test
    fun xmbSilkWaveBackdropPreallocatesPathsAndAvoidsPerFramePathAllocation() {
        val shaders = loadPackage("viewer-ui-components", "app.linkpoint.viewer.ui.components")
        val fnStart = shaders.indexOf("fun XmbSilkWaveBackdrop(")
        val fnEnd = shaders.indexOf("fun WinampEqVisualizer(")
        assertTrue("Expected XmbSilkWaveBackdrop before WinampEqVisualizer", fnStart in 0 until fnEnd)
        val xmbBody = shaders.substring(fnStart, fnEnd)

        assertTrue("XmbSilkWaveBackdrop must check LocalDecorativeMotionAllowed", xmbBody.contains("LocalDecorativeMotionAllowed.current"))
        assertTrue("XmbSilkWaveBackdrop must rewind reused Path objects", xmbBody.contains(".rewind()"))
        val canvasStart = xmbBody.indexOf("Canvas(")
        assertTrue("XmbSilkWaveBackdrop must contain a Canvas", canvasStart > 0)
        val canvasBody = xmbBody.substring(canvasStart)
        assertFalse(
            "XmbSilkWaveBackdrop Canvas draw block must not allocate Path() per frame",
            canvasBody.contains("Path()"),
        )
        assertFalse(
            "XmbSilkWaveBackdrop must not read animated phase delegate in composition scope",
            "by transition.animateFloat(" in xmbBody,
        )
        assertTrue(
            "XmbSilkWaveBackdrop must read phaseState.value inside Canvas draw block",
            "phaseState.value" in canvasBody,
        )
        assertFalse(
            "XmbSilkWaveBackdrop Canvas draw block must not allocate Stroke() per frame",
            "Stroke(" in canvasBody,
        )
    }

    @Test
    fun pspXmbShellPausesSilkWaveBackdropOn3dWorldDestination() {
        val classicShells = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "PspXmbShell must pause XmbSilkWaveBackdrop when NavDestination.WORLD is selected",
            "XmbSilkWaveBackdrop(animate = glassEnabled && state.selectedDestination != NavDestination.WORLD)" in classicShells,
        )
    }

    @Test
    fun desktopWorkspaceShellPausesSilkWaveBackdropOn3dWorldDestination() {
        assertFalse(
            "DesktopWorkspaceShell must pause XmbSilkWaveBackdrop when NavDestination.WORLD is selected",
            shouldAnimateDesktopSilkWaveBackdrop(
                glassEffectsEnabled = true,
                selectedDestination = NavDestination.WORLD,
            ),
        )
        assertTrue(
            "DesktopWorkspaceShell should animate XmbSilkWaveBackdrop on non-world destinations when glass effects are enabled",
            shouldAnimateDesktopSilkWaveBackdrop(
                glassEffectsEnabled = true,
                selectedDestination = NavDestination.INVENTORY,
            ),
        )
        assertFalse(
            "DesktopWorkspaceShell must respect disabled glass effects on non-world destinations",
            shouldAnimateDesktopSilkWaveBackdrop(
                glassEffectsEnabled = false,
                selectedDestination = NavDestination.INVENTORY,
            ),
        )
    }

    @Test
    fun xmbSilkWaveTopAndBottomEdgesMatchAtZeroAndTwoPiWithoutLoopSeam() {
        val twoPi = (2.0 * PI).toFloat()
        val height = 800f
        for (idx in 0 until XmbSilkWaveMath.RIBBON_COUNT) {
            val yCenterFrac = XmbSilkWaveMath.RIBBON_Y_CENTER_FRACS[idx]
            val freq = XmbSilkWaveMath.RIBBON_FREQS[idx]
            for (step in 0..XmbSilkWaveMath.STEPS) {
                val t = step.toFloat() / XmbSilkWaveMath.STEPS

                val topAtStart = XmbSilkWaveMath.topEdgeY(t, height, yCenterFrac, freq, 0f, idx)
                val topAtWrap = XmbSilkWaveMath.topEdgeY(t, height, yCenterFrac, freq, twoPi, idx)
                assertEquals(
                    "Top edge for ribbon $idx step $step must match across 0 and 2*PI",
                    topAtStart,
                    topAtWrap,
                    1e-3f,
                )

                val bottomAtStart = XmbSilkWaveMath.bottomEdgeY(t, height, yCenterFrac, freq, 0f, idx)
                val bottomAtWrap = XmbSilkWaveMath.bottomEdgeY(t, height, yCenterFrac, freq, twoPi, idx)
                assertEquals(
                    "Bottom edge for ribbon $idx step $step must match across 0 and 2*PI",
                    bottomAtStart,
                    bottomAtWrap,
                    1e-3f,
                )

                val bottomJustBeforeWrap = XmbSilkWaveMath.bottomEdgeY(t, height, yCenterFrac, freq, twoPi - 0.001f, idx)
                assertTrue(
                    "Bottom edge for ribbon $idx step $step must transition smoothly across 2*PI wrap",
                    abs(bottomJustBeforeWrap - bottomAtStart) < 0.1f,
                )
            }
        }
    }

    @Test
    fun xmbSilkWaveSinglePassTopEdgeCacheReusesBufferAndMatchesFormula() {
        val twoPi = (2.0 * PI).toFloat()
        val height = 960f
        val cachedTopYs = FloatArray(XmbSilkWaveMath.SAMPLE_COUNT)
        val wrapTopYs = FloatArray(XmbSilkWaveMath.SAMPLE_COUNT)

        for (idx in 0 until XmbSilkWaveMath.RIBBON_COUNT) {
            val yCenterFrac = XmbSilkWaveMath.RIBBON_Y_CENTER_FRACS[idx]
            val freq = XmbSilkWaveMath.RIBBON_FREQS[idx]

            XmbSilkWaveMath.sampleTopEdgeYs(height, yCenterFrac, freq, 0f, idx, cachedTopYs)
            XmbSilkWaveMath.sampleTopEdgeYs(height, yCenterFrac, freq, twoPi, idx, wrapTopYs)

            for (step in 0..XmbSilkWaveMath.STEPS) {
                val t = step.toFloat() / XmbSilkWaveMath.STEPS
                val direct = XmbSilkWaveMath.topEdgeY(t, height, yCenterFrac, freq, 0f, idx)
                assertEquals(
                    "Cached top-edge Y for ribbon $idx step $step must match direct topEdgeY",
                    direct,
                    cachedTopYs[step],
                    1e-5f,
                )
                assertEquals(
                    "Cached top-edge Y for ribbon $idx step $step must be 2*PI periodic",
                    cachedTopYs[step],
                    wrapTopYs[step],
                    1e-3f,
                )
            }
        }
    }

    @Test
    fun decorativeAnimationsAndOverlaysRespectPowerGatingContracts() {
        val shaders = loadPackage("viewer-ui-components", "app.linkpoint.viewer.ui.components")
        val themeShaders = loadPackage("viewer-theme", "app.linkpoint.viewer.ui.components")
        val winampStart = shaders.indexOf("fun WinampEqVisualizer(")
        val winampEnd = shaders.indexOf("fun MacAquaTrafficLights(")
        assertTrue("Expected WinampEqVisualizer before MacAquaTrafficLights", winampStart in 0 until winampEnd)
        val winampBody = shaders.substring(winampStart, winampEnd)
        assertTrue("WinampEqVisualizer must check LocalDecorativeMotionAllowed", winampBody.contains("LocalDecorativeMotionAllowed.current"))
        assertTrue("WinampEqVisualizer must check LocalHighContrastEnabled", winampBody.contains("LocalHighContrastEnabled.current"))
        assertTrue(
            "WinampEqVisualizer must gate decorative animation on !highContrast",
            winampBody.contains("requested = active && !highContrast"),
        )
        val liquidGlassBody = themeShaders.substringAfter("fun Modifier.liquidGlassSurface(")
        assertTrue(
            "liquidGlassSurface must guard RuntimeShader behind glassEnabled",
            liquidGlassBody.indexOf("if (!glassEnabled)") in
                0 until liquidGlassBody.indexOf("RuntimeShader(LiquidGlassShaderSources.REFRACTIVE_GLASS_AGSL)"),
        )

        val statePrimitives = loadPackage("viewer-ui-components", "app.linkpoint.viewer.ui.components")
        val shimmerStart = statePrimitives.indexOf("fun rememberSkeletonShimmerAlpha(")
        val shimmerEnd = statePrimitives.indexOf("fun SkeletonBar(")
        assertTrue("Expected rememberSkeletonShimmerAlpha before SkeletonBar", shimmerStart in 0 until shimmerEnd)
        val shimmerBody = statePrimitives.substring(shimmerStart, shimmerEnd)
        assertTrue("rememberSkeletonShimmerAlpha must check LocalDecorativeMotionAllowed", shimmerBody.contains("LocalDecorativeMotionAllowed.current"))
        assertTrue("rememberSkeletonShimmerAlpha must use shouldRunDecorativeAnimation", shimmerBody.contains("AccessibleControlsDefaults.shouldRunDecorativeAnimation("))

        val sharedPrimitives = loadPackage("viewer-ui-components", "app.linkpoint.viewer.ui")
        val crtStart = sharedPrimitives.indexOf("fun CrtScanlineOverlay(")
        assertTrue("Expected CrtScanlineOverlay in viewer-ui-components", crtStart >= 0)
        val crtEnd = sharedPrimitives.indexOf("\n@Composable", startIndex = crtStart + 1)
            .let { if (it > crtStart) it else sharedPrimitives.length }
        val crtBody = sharedPrimitives.substring(crtStart, crtEnd)
        assertTrue("CrtScanlineOverlay must return early when disabled", crtBody.contains("if (!enabled) return"))
        assertTrue("CrtScanlineOverlay must cache scanlines via drawWithCache", "drawWithCache" in crtBody)
        assertFalse("CrtScanlineOverlay must not use uncached drawLine loop", "drawLine(" in crtBody)
        val shells = loadPackage("app", "app.linkpoint.viewer.ui")
        val pipBoyBody = shells.split("internal fun PipBoyConsoleShell(")[1]
            .split("internal fun formatPipBoyBalanceValue(")[0]
        assertTrue(
            "PipBoyConsoleShell must resolve viewport-suppressed CrtStatus and skip full-screen CrtScanlineOverlay over the 3D World viewport",
            "resolvePipBoyShellCrtStatus(" in pipBoyBody &&
                "CrtScanlineOverlay(enabled = shellCrtStatus == CrtStatus.ON)" in pipBoyBody,
        )

        val picker = loadPackage("feature-settings", "app.linkpoint.viewer.ui")
        assertTrue("AppearancePicker must display CRT paused note", picker.contains("appearance_crt_paused_note"))
        assertTrue("AppearancePicker must display Glass paused note", picker.contains("appearance_glass_paused_note"))
    }

    @Test
    fun winampEqSyntheticPhaseMatchesAtZeroAndTwoPiWithoutLoopSeam() {
        val twoPi = (2.0 * PI).toFloat()
        for (band in 0 until WinampEqMath.MAX_BANDS) {
            val harmonic = WinampEqMath.harmonicMultiplier(band)
            assertTrue("Expected positive integer harmonic for band $band", harmonic in 1..3)

            val atStart = WinampEqMath.syntheticBandLevel(band, 0f)
            val atWrap = WinampEqMath.syntheticBandLevel(band, twoPi)
            assertEquals(
                "Band $band must match across 0 and 2*PI loop boundary",
                atStart,
                atWrap,
                1e-4f,
            )

            val justBeforeWrap = WinampEqMath.syntheticBandLevel(band, twoPi - 0.001f)
            assertTrue(
                "Band $band must transition continuously into 0 without a jump (delta=${abs(justBeforeWrap - atStart)})",
                abs(justBeforeWrap - atStart) < 0.01f,
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun winampEqDeferringPhaseReadToDrawLambdaAvoidsRecomposition() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val frameClock = object : MonotonicFrameClock {
            private var frameTimeNanos = 0L

            override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
                frameTimeNanos += 16_000_000L
                return onFrame(frameTimeNanos)
            }
        }
        val emptyApplier = object : AbstractApplier<Unit>(Unit) {
            override fun insertTopDown(index: Int, instance: Unit) = Unit
            override fun insertBottomUp(index: Int, instance: Unit) = Unit
            override fun remove(index: Int, count: Int) = Unit
            override fun move(from: Int, to: Int, count: Int) = Unit
            override fun onClear() = Unit
        }
        val frameContext = dispatcher + frameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(emptyApplier, recomposer)

        val tickState = mutableFloatStateOf(0f)
        var compositionCount = 0
        var drawPhaseReader: (() -> Float)? = null

        try {
            composition.setContent {
                compositionCount++
                val deferredState: State<Float> = tickState
                drawPhaseReader = {
                    WinampEqMath.resolveBandLevel(
                        bandIndex = 0,
                        tick = deferredState.value,
                        levels = null,
                    )
                }
            }
            Snapshot.sendApplyNotifications()
            advanceUntilIdle()
            val baselineCompositions = compositionCount
            assertTrue("Expected at least one initial composition", baselineCompositions >= 1)

            val reader = requireNotNull(drawPhaseReader)
            val initialLevel = reader()
            assertTrue(initialLevel in 0.16f..1f)

            for (step in 1..20) {
                tickState.floatValue = (2.0 * PI * step / 20.0).toFloat()
                Snapshot.sendApplyNotifications()
                advanceUntilIdle()
                val sampled = reader()
                assertTrue("Draw-phase level must stay bounded", sampled in 0.16f..1f)
            }
            assertEquals(
                "Deferred State<Float> read inside draw scope must cause 0 recompositions across phase updates",
                baselineCompositions,
                compositionCount,
            )
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
        }
    }

    @Test
    fun winampEqResolveBandLevelClampsTelemetryAndHandlesEdgeCases() {
        val syntheticFallback = WinampEqMath.syntheticBandLevel(bandIndex = 2, tick = 1.2f)
        assertEquals(
            syntheticFallback,
            WinampEqMath.resolveBandLevel(bandIndex = 2, tick = 1.2f, levels = null),
            1e-6f,
        )
        assertEquals(
            syntheticFallback,
            WinampEqMath.resolveBandLevel(bandIndex = 2, tick = 1.2f, levels = FloatArray(0)),
            1e-6f,
        )

        val telemetry = floatArrayOf(
            0.42f,
            -0.5f,
            1.75f,
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
        )
        assertEquals(0.42f, WinampEqMath.resolveBandLevel(0, 0f, telemetry), 1e-6f)
        assertEquals(0f, WinampEqMath.resolveBandLevel(1, 0f, telemetry), 1e-6f)
        assertEquals(1f, WinampEqMath.resolveBandLevel(2, 0f, telemetry), 1e-6f)
        assertEquals(0f, WinampEqMath.resolveBandLevel(3, 0f, telemetry), 1e-6f)
        assertEquals(1f, WinampEqMath.resolveBandLevel(4, 0f, telemetry), 1e-6f)
        assertEquals(0f, WinampEqMath.resolveBandLevel(5, 0f, telemetry), 1e-6f)
        // Bands beyond a shorter telemetry array fall back cleanly to 0f without throwing
        assertEquals(0f, WinampEqMath.resolveBandLevel(6, 0f, telemetry), 1e-6f)
        assertEquals(0f, WinampEqMath.resolveBandLevel(13, 0f, telemetry), 1e-6f)

        assertEquals(0, WinampEqMath.litSegmentCount(0f))
        assertEquals(0, WinampEqMath.litSegmentCount(Float.NaN))
        assertEquals(3, WinampEqMath.litSegmentCount(0.5f))
        assertEquals(WinampEqMath.SEGMENTS, WinampEqMath.litSegmentCount(1.5f))
    }

    @Test
    fun winampEqPeakHoldDecaysGraduallyAndFreezesWhenAnimationDisabled() {
        val peaks = FloatArray(4)

        val rising = WinampEqMath.updatePeakHold(peaks, bandIndex = 0, currentLevel = 0.85f, animate = true)
        assertEquals(0.85f, rising, 1e-6f)
        assertEquals(0.85f, peaks[0], 1e-6f)

        val decayStep = 0.05f
        val afterOneDrop = WinampEqMath.updatePeakHold(
            peaks = peaks,
            bandIndex = 0,
            currentLevel = 0.25f,
            animate = true,
            decayStep = decayStep,
        )
        assertEquals(0.80f, afterOneDrop, 1e-6f)

        val afterSecondDrop = WinampEqMath.updatePeakHold(
            peaks = peaks,
            bandIndex = 0,
            currentLevel = 0.25f,
            animate = true,
            decayStep = decayStep,
        )
        assertEquals(0.75f, afterSecondDrop, 1e-6f)

        // Peak never decays below current level
        val clampedToFloor = WinampEqMath.updatePeakHold(
            peaks = peaks,
            bandIndex = 0,
            currentLevel = 0.72f,
            animate = true,
            decayStep = decayStep,
        )
        assertEquals(0.72f, clampedToFloor, 1e-6f)

        // Reduced motion / decorative motion disabled freezes peak directly on static level
        val frozen = WinampEqMath.updatePeakHold(
            peaks = peaks,
            bandIndex = 0,
            currentLevel = 0.30f,
            animate = false,
            decayStep = decayStep,
        )
        assertEquals(0.30f, frozen, 1e-6f)
        assertEquals(0.30f, peaks[0], 1e-6f)
    }

    @Test
    fun winampEqResolveBandLevelModulatesLiveTelemetryWhenAnimatedAndPreservesStaticAndZeros() {
        val telemetry = floatArrayOf(
            0.80f,
            0f,
            -0.5f,
            Float.NaN,
            Float.NEGATIVE_INFINITY,
            1.75f,
            Float.POSITIVE_INFINITY,
        )
        val ticks = listOf(0f, 0.4f, 1.1f, 2.3f, 3.7f, 5.1f)

        // Static mode (animate = false and 3-arg default) must stay constant across all ticks
        for (tick in ticks) {
            assertEquals(0.80f, WinampEqMath.resolveBandLevel(0, tick, telemetry), 1e-6f)
            assertEquals(0.80f, WinampEqMath.resolveBandLevel(0, tick, telemetry, animate = false), 1e-6f)
            assertEquals(1f, WinampEqMath.resolveBandLevel(5, tick, telemetry, animate = false), 1e-6f)
        }

        // Animated mode modulates positive levels within [base * 0.22f, base]
        val band0Samples = (0 until 24).map { step ->
            val tick = (2.0 * PI * step / 24.0).toFloat()
            WinampEqMath.resolveBandLevel(bandIndex = 0, tick = tick, levels = telemetry, animate = true)
        }
        val minSample = band0Samples.min()
        val maxSample = band0Samples.max()
        assertTrue(
            "Animated live band must stay bounded in [0.80 * 0.22, 0.80], got [$minSample, $maxSample]",
            minSample >= 0.80f * 0.22f - 1e-5f && maxSample <= 0.80f + 1e-5f,
        )
        assertTrue(
            "Animated live band must vary across animation phase (range=${maxSample - minSample})",
            maxSample - minSample > 0.40f,
        )

        // Values above 1f clamp to 1f before modulation so animated output stays in [0.22f, 1f]
        val unityBand = floatArrayOf(1f)
        val highBand = floatArrayOf(1.75f)
        val infBand = floatArrayOf(Float.POSITIVE_INFINITY)
        for (tick in ticks) {
            val expectedUnity = WinampEqMath.resolveBandLevel(0, tick, unityBand, animate = true)
            val clampedHigh = WinampEqMath.resolveBandLevel(0, tick, highBand, animate = true)
            val clampedInf = WinampEqMath.resolveBandLevel(0, tick, infBand, animate = true)
            assertTrue("Clamped >1f level must stay in [0.22f, 1f], got $clampedHigh", clampedHigh in 0.22f..1f)
            assertEquals(expectedUnity, clampedHigh, 1e-6f)
            assertEquals(expectedUnity, clampedInf, 1e-6f)
        }

        // Zero, negative, NaN, -Infinity, and out-of-range bands must remain 0f even when animated
        for (tick in ticks) {
            assertEquals(0f, WinampEqMath.resolveBandLevel(1, tick, telemetry, animate = true), 1e-6f)
            assertEquals(0f, WinampEqMath.resolveBandLevel(2, tick, telemetry, animate = true), 1e-6f)
            assertEquals(0f, WinampEqMath.resolveBandLevel(3, tick, telemetry, animate = true), 1e-6f)
            assertEquals(0f, WinampEqMath.resolveBandLevel(4, tick, telemetry, animate = true), 1e-6f)
            assertEquals(0f, WinampEqMath.resolveBandLevel(7, tick, telemetry, animate = true), 1e-6f)
            assertEquals(0f, WinampEqMath.resolveBandLevel(-1, tick, telemetry, animate = true), 1e-6f)
        }
    }

    @Test
    fun winampEqAnimatedLiveTelemetryWrapsSeamlesslyAndDrivesPeakHoldDecay() {
        val twoPi = (2.0 * PI).toFloat()
        val liveLevels = FloatArray(WinampEqMath.MAX_BANDS) { band -> 0.5f + 0.03f * band }

        for (band in 0 until WinampEqMath.MAX_BANDS) {
            val atStart = WinampEqMath.resolveBandLevel(band, 0f, liveLevels, animate = true)
            val atWrap = WinampEqMath.resolveBandLevel(band, twoPi, liveLevels, animate = true)
            assertEquals(
                "Animated live band $band must match across 0 and 2*PI loop boundary",
                atStart,
                atWrap,
                1e-4f,
            )

            val justBeforeWrap = WinampEqMath.resolveBandLevel(band, twoPi - 0.001f, liveLevels, animate = true)
            assertTrue(
                "Animated live band $band must transition continuously into 0 without a jump",
                abs(justBeforeWrap - atStart) < 0.01f,
            )
        }

        // Stepping through a full cycle with animated live telemetry must drive peak hold above the falling bar and decay it
        val peaks = FloatArray(liveLevels.size)
        var sawPeakAboveBar = false
        var sawPeakDecay = false
        var previousPeak = 0f
        for (step in 0 until 60) {
            val tick = (2.0 * PI * step / 60.0).toFloat()
            val level = WinampEqMath.resolveBandLevel(bandIndex = 0, tick = tick, levels = liveLevels, animate = true)
            val peak = WinampEqMath.updatePeakHold(
                peaks = peaks,
                bandIndex = 0,
                currentLevel = level,
                animate = true,
            )
            if (peak > level + 1e-3f) {
                sawPeakAboveBar = true
            }
            if (step > 0 && peak < previousPeak - 1e-4f) {
                sawPeakDecay = true
            }
            previousPeak = peak
        }
        assertTrue("Animated live telemetry must let peak hold linger above falling bars", sawPeakAboveBar)
        assertTrue("Animated live telemetry must cause peak hold to decay across frames", sawPeakDecay)
    }

    @Test
    fun winampEqClampBandCountRetainsFourteenAndBoundsThreeToSixteen() {
        assertEquals(3, WinampEqMath.clampBandCount(0))
        assertEquals(3, WinampEqMath.clampBandCount(2))
        assertEquals(8, WinampEqMath.clampBandCount(8))
        assertEquals(12, WinampEqMath.clampBandCount(12))
        assertEquals(14, WinampEqMath.clampBandCount(14))
        assertEquals(16, WinampEqMath.clampBandCount(16))
        assertEquals(16, WinampEqMath.clampBandCount(24))
    }

    @Test
    fun winampEqVerticalGeometryPreserves26DpBricksAndPreventsOverflowOnCompactMdpiCanvases() {
        // 26.dp at mdpi (1dp = 1px): 5 * 1.5px gaps = 7.5px, leaving 18.5px / 6 = 3.0833px per brick.
        val deck26 = WinampEqMath.resolveVerticalGeometry(canvasHeightPx = 26f, preferredGapYPx = 1.5f)
        assertEquals(1.5f, deck26.gapYPx, 1e-5f)
        assertEquals(18.5f / 6f, deck26.segmentHeightPx, 1e-4f)
        assertEquals(26f, deck26.totalHeightPx(), 1e-4f)
        assertTrue(
            "Expected 26dp peak cap to stay bounded within canvas height",
            deck26.peakCapHeightPx in 1.5f..deck26.segmentHeightPx,
        )

        // 16.dp at mdpi: previously overflowed by 0.5px (6 * 1.5 + 5 * 1.5 = 16.5px); must fit cleanly.
        val compact16 = WinampEqMath.resolveVerticalGeometry(canvasHeightPx = 16f, preferredGapYPx = 1.5f)
        assertEquals(1.5f, compact16.segmentHeightPx, 1e-5f)
        assertEquals(1.4f, compact16.gapYPx, 1e-5f)
        assertTrue(
            "16px mdpi canvas must never overflow (total=${compact16.totalHeightPx()})",
            compact16.totalHeightPx() <= 16f + 1e-4f,
        )

        // 14.dp at mdpi (AppearancePicker preview): must shrink vertical gap to fit without overflow.
        val preview14 = WinampEqMath.resolveVerticalGeometry(canvasHeightPx = 14f, preferredGapYPx = 1.5f)
        assertEquals(1.5f, preview14.segmentHeightPx, 1e-5f)
        assertEquals(1.0f, preview14.gapYPx, 1e-5f)
        assertTrue(
            "14px mdpi canvas must never overflow (total=${preview14.totalHeightPx()})",
            preview14.totalHeightPx() <= 14f + 1e-4f,
        )

        // Ultra-compact canvas where even 0px gap cannot fit 6 * 1.5px: gap drops to 0 and segment height caps.
        val tiny8 = WinampEqMath.resolveVerticalGeometry(canvasHeightPx = 8f, preferredGapYPx = 1.5f)
        assertEquals(0f, tiny8.gapYPx, 1e-5f)
        assertEquals(8f / 6f, tiny8.segmentHeightPx, 1e-4f)
        assertTrue(tiny8.totalHeightPx() <= 8f + 1e-4f)
        assertTrue(tiny8.peakCapHeightPx in 0f..8f)

        // Non-positive and non-finite heights return zero geometry safely.
        listOf(0f, -4f, Float.NaN, Float.POSITIVE_INFINITY).forEach { invalidHeight ->
            val zero = WinampEqMath.resolveVerticalGeometry(canvasHeightPx = invalidHeight, preferredGapYPx = 1.5f)
            assertEquals(0f, zero.segmentHeightPx, 1e-5f)
            assertEquals(0f, zero.gapYPx, 1e-5f)
            assertEquals(0f, zero.peakCapHeightPx, 1e-5f)
        }
    }

    @Test
    fun winampEqLiveTelemetrySettlesToUnlitWhenOfflineIdleOrMuted() {
        val playingMusic = ParcelAudioState(music = StreamStatus.PLAYING)
        val unmuted = AudioSettings(masterMuted = false, masterVolume = 1f, musicOn = true, musicVolume = 0.8f)

        listOf(
            ConnectionState.DISCONNECTED,
            ConnectionState.LOGGING_OUT,
            ConnectionState.CONNECTING,
            ConnectionState.RECONNECTING,
        ).forEach { state ->
            val telemetry = WinampEqMath.fromLiveTelemetry(
                parcelAudio = playingMusic,
                audioSettings = unmuted,
                connectionState = state,
                fps = 60,
                bars = 8,
            )
            assertFalse("Expected inactive EQ when connectionState=$state", telemetry.active)
            assertEquals(8, telemetry.levels.size)
            assertTrue("Expected all-zero levels when connectionState=$state", telemetry.levels.all { it == 0f })
        }

        // Connected but idle, paused, or errored stream -> inactive and all zeros
        listOf(StreamStatus.IDLE, StreamStatus.PAUSED, StreamStatus.ERROR).forEach { status ->
            val idleTelemetry = WinampEqMath.fromLiveTelemetry(
                parcelAudio = ParcelAudioState(music = status, mediaStatus = status),
                audioSettings = unmuted,
                connectionState = ConnectionState.CONNECTED,
                fps = 60,
                bars = 8,
            )
            assertFalse("Expected inactive EQ when stream status=$status", idleTelemetry.active)
            assertTrue("Expected all-zero levels when stream status=$status", idleTelemetry.levels.all { it == 0f })
        }

        // Connected with active stream but muted -> inactive and all zeros
        val mutedMaster = WinampEqMath.fromLiveTelemetry(
            parcelAudio = playingMusic,
            audioSettings = unmuted.copy(masterMuted = true),
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 8,
        )
        assertFalse(mutedMaster.active)
        assertTrue(mutedMaster.levels.all { it == 0f })

        val mutedMusicChannel = WinampEqMath.fromLiveTelemetry(
            parcelAudio = playingMusic,
            audioSettings = unmuted.copy(musicOn = false),
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 8,
        )
        assertFalse(mutedMusicChannel.active)
        assertTrue(mutedMusicChannel.levels.all { it == 0f })
    }

    @Test
    fun winampEqLiveTelemetryScalesWithStreamStateMediaFpsAndClampsBandCount() {
        val settings = AudioSettings(
            masterMuted = false,
            masterVolume = 1f,
            musicOn = true,
            musicVolume = 0.7f,
            mediaOn = true,
            mediaVolume = 0.75f,
        )

        val preparing = WinampEqMath.fromLiveTelemetry(
            parcelAudio = ParcelAudioState(music = StreamStatus.PREPARING),
            audioSettings = settings,
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 8,
        )
        val playing = WinampEqMath.fromLiveTelemetry(
            parcelAudio = ParcelAudioState(music = StreamStatus.PLAYING),
            audioSettings = settings,
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 8,
        )
        assertTrue(preparing.active)
        assertTrue(playing.active)
        assertTrue(preparing.levels.all { it in 0f..1f && it > 0f })
        assertTrue(playing.levels.all { it in 0f..1f && it > 0f })
        for (i in playing.levels.indices) {
            assertTrue(
                "Expected PLAYING level > PREPARING level on band $i",
                playing.levels[i] > preparing.levels[i],
            )
        }

        // Media-only playback activates EQ even when music is idle
        val mediaPlaying = WinampEqMath.fromLiveTelemetry(
            parcelAudio = ParcelAudioState(music = StreamStatus.IDLE, mediaStatus = StreamStatus.PLAYING),
            audioSettings = settings,
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 8,
        )
        assertTrue(mediaPlaying.active)
        assertTrue(mediaPlaying.levels.all { it in 0f..1f && it > 0f })

        // FPS scaling: higher FPS produces higher band levels, capped at 60 FPS; null FPS stays active
        val lowFps = WinampEqMath.fromLiveTelemetry(
            parcelAudio = ParcelAudioState(music = StreamStatus.PLAYING),
            audioSettings = settings,
            connectionState = ConnectionState.CONNECTED,
            fps = 15,
            bars = 8,
        )
        val highFps = WinampEqMath.fromLiveTelemetry(
            parcelAudio = ParcelAudioState(music = StreamStatus.PLAYING),
            audioSettings = settings,
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 8,
        )
        val uncappedFps = WinampEqMath.fromLiveTelemetry(
            parcelAudio = ParcelAudioState(music = StreamStatus.PLAYING),
            audioSettings = settings,
            connectionState = ConnectionState.CONNECTED,
            fps = 120,
            bars = 8,
        )
        val nullFps = WinampEqMath.fromLiveTelemetry(
            parcelAudio = ParcelAudioState(music = StreamStatus.PLAYING),
            audioSettings = settings,
            connectionState = ConnectionState.CONNECTED,
            fps = null,
            bars = 8,
        )
        assertTrue(lowFps.active && highFps.active && uncappedFps.active && nullFps.active)
        for (i in highFps.levels.indices) {
            assertTrue("Expected 60fps > 15fps on band $i", highFps.levels[i] > lowFps.levels[i])
            assertEquals(highFps.levels[i], uncappedFps.levels[i], 1e-6f)
            assertTrue("Expected null fps to produce positive bounded level on band $i", nullFps.levels[i] in 0f..1f && nullFps.levels[i] > 0f)
        }

        // Band-count clamping
        assertEquals(
            WinampEqMath.MIN_BANDS,
            WinampEqMath.fromLiveTelemetry(
                parcelAudio = ParcelAudioState(music = StreamStatus.PLAYING),
                audioSettings = settings,
                connectionState = ConnectionState.CONNECTED,
                fps = 60,
                bars = 1,
            ).levels.size,
        )
        assertEquals(
            WinampEqMath.MAX_BANDS,
            WinampEqMath.fromLiveTelemetry(
                parcelAudio = ParcelAudioState(music = StreamStatus.PLAYING),
                audioSettings = settings,
                connectionState = ConnectionState.CONNECTED,
                fps = 60,
                bars = 32,
            ).levels.size,
        )
    }

    @Test
    fun reducedMotionSetsCrtPausedByReducedMotionUnlessPowerSuspendedOrDisabled() {
        val pausedByMotion = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            reducedMotion = true,
        )
        assertFalse(pausedByMotion.crtEffectsEnabled)
        assertFalse(pausedByMotion.crtPausedByPowerPolicy)
        assertTrue(pausedByMotion.crtPausedByReducedMotion)

        val pausedByPowerAndMotion = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = true,
            reducedMotion = true,
        )
        assertFalse(pausedByPowerAndMotion.crtEffectsEnabled)
        assertTrue(pausedByPowerAndMotion.crtPausedByPowerPolicy)
        assertFalse(pausedByPowerAndMotion.crtPausedByReducedMotion)

        val userDisabledWithMotion = UiEffectsPolicy.resolve(
            crtPreference = false,
            glassPreference = true,
            reducedMotion = true,
        )
        assertFalse(userDisabledWithMotion.crtEffectsEnabled)
        assertFalse(userDisabledWithMotion.crtPausedByPowerPolicy)
        assertFalse(userDisabledWithMotion.crtPausedByReducedMotion)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            @Suppress("UNCHECKED_CAST")
            return (data[key] as? MutableSet<String>) ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}

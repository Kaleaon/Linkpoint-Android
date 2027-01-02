package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Behavioral unit tests for:
 * - [WaterRefractionPassScope.renderMonoPasses] gated unbinding on throttled vs redrawing mono frames.
 * - [resolveParticleSceneDepthPlan] and [selectParticleSceneDepthTexture] depth source selection.
 * - [SceneDepthTargetState] lazy half-res allocation, depth-only + `R8` fallback, resize invalidation,
 *   and deferred target release.
 * - [LocalProbeCaptureScheduler.willCaptureFace] read-only face-capture prediction.
 */
class SceneDepthPassAndMonoScopingTest {

    @Test
    fun renderMonoPassesSkipsUnbindOnThrottledFrameWithNoOffscreenRedraws() {
        val events = mutableListOf<String>()
        val colorTex = Any()
        val depthTex = Any()
        var appliedColor: Any? = colorTex
        var appliedDepth: Any? = depthTex
        var waterUniformWrites = 0

        WaterRefractionPassScope.renderMonoPasses(
            runRefraction = true,
            redrawRefraction = false,
            redrawLocalProbe = false,
            redrawPlanarMirror = false,
            unbindRefraction = {
                events += "unbindRefraction"
                appliedColor = null
                appliedDepth = null
                waterUniformWrites++
            },
            renderRefractionPass = { events += "renderRefractionPass" },
            renderLocalProbePass = { events += "renderLocalProbePass" },
            renderPlanarMirrorPass = { events += "renderPlanarMirrorPass" },
            bindMonoRefraction = {
                events += "bindMonoRefraction"
                val bind = resolveRefractionTextureBind(
                    requestedColor = colorTex,
                    appliedColor = appliedColor,
                    requestedDepth = depthTex,
                    appliedDepth = appliedDepth,
                )
                if (bind.colorChanged || bind.depthChanged) {
                    waterUniformWrites++
                }
            },
            renderMainView = { events += "renderMainView" },
        )

        assertEquals(
            listOf(
                "renderRefractionPass",
                "renderLocalProbePass",
                "renderPlanarMirrorPass",
                "bindMonoRefraction",
                "renderMainView",
            ),
            events,
        )
        assertEquals(
            "Throttled mono frame with no offscreen redraw must issue zero water refraction uniform writes",
            0,
            waterUniformWrites,
        )
    }

    @Test
    fun renderMonoPassesUnbindsBeforeAnyRedrawingRefractionProbeOrMirrorPass() {
        val scenarios = listOf(
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(false, false, true),
            Triple(true, true, true),
        )
        for ((redrawRefraction, redrawProbe, redrawMirror) in scenarios) {
            val events = mutableListOf<String>()
            WaterRefractionPassScope.renderMonoPasses(
                runRefraction = true,
                redrawRefraction = redrawRefraction,
                redrawLocalProbe = redrawProbe,
                redrawPlanarMirror = redrawMirror,
                unbindRefraction = { events += "unbindRefraction" },
                renderRefractionPass = { events += "renderRefractionPass" },
                renderLocalProbePass = { events += "renderLocalProbePass" },
                renderPlanarMirrorPass = { events += "renderPlanarMirrorPass" },
                bindMonoRefraction = { events += "bindMonoRefraction" },
                renderMainView = { events += "renderMainView" },
            )
            assertEquals(
                "Expected unbind before redrawing offscreen passes for ($redrawRefraction, $redrawProbe, $redrawMirror)",
                listOf(
                    "unbindRefraction",
                    "renderRefractionPass",
                    "renderLocalProbePass",
                    "renderPlanarMirrorPass",
                    "bindMonoRefraction",
                    "renderMainView",
                ),
                events,
            )
        }
    }

    @Test
    fun renderMonoPassesAlwaysUnbindsAndSkipsRebindWhenRefractionDisabled() {
        for (redrawProbe in listOf(false, true)) {
            val events = mutableListOf<String>()
            WaterRefractionPassScope.renderMonoPasses(
                runRefraction = false,
                redrawRefraction = false,
                redrawLocalProbe = redrawProbe,
                redrawPlanarMirror = false,
                unbindRefraction = { events += "unbindRefraction" },
                renderRefractionPass = { events += "renderRefractionPass" },
                renderLocalProbePass = { events += "renderLocalProbePass" },
                renderPlanarMirrorPass = { events += "renderPlanarMirrorPass" },
                bindMonoRefraction = { events += "bindMonoRefraction" },
                renderMainView = { events += "renderMainView" },
            )
            assertEquals(
                listOf(
                    "unbindRefraction",
                    "renderRefractionPass",
                    "renderLocalProbePass",
                    "renderPlanarMirrorPass",
                    "renderMainView",
                ),
                events,
            )
        }
    }

    @Test
    fun particleSceneDepthPolicyReusesActiveValidRefractionDepthAndReleasesDuplicateSceneDepthTarget() {
        val refractionDepth = "refraction_depth"
        val sceneDepth = "scene_depth"

        // Active & valid RefractionPass (fresh or throttled) reuses RefractionPass.depthTexture
        // and releases any already-allocated SceneDepthPass target so both are never resident together.
        val withAllocatedSceneDepth = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = true,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = true,
        )

        assertEquals(ParticleSceneDepthSource.REFRACTION_DEPTH, withAllocatedSceneDepth.source)
        assertFalse("Must not run SceneDepthPass when RefractionPass has valid depth", withAllocatedSceneDepth.shouldRunSceneDepthPass)
        assertTrue(
            "Must release duplicate SceneDepthPass target when reusing RefractionPass depth",
            withAllocatedSceneDepth.shouldReleaseSceneDepthTarget,
        )
        assertSame(
            refractionDepth,
            selectParticleSceneDepthTexture(withAllocatedSceneDepth, refractionDepth, sceneDepth),
        )

        // When SceneDepthPass target is not allocated, shouldReleaseSceneDepthTarget is false.
        val withoutAllocatedSceneDepth = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = true,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = false,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = false,
        )
        assertEquals(ParticleSceneDepthSource.REFRACTION_DEPTH, withoutAllocatedSceneDepth.source)
        assertFalse(withoutAllocatedSceneDepth.shouldRunSceneDepthPass)
        assertFalse(withoutAllocatedSceneDepth.shouldReleaseSceneDepthTarget)
    }

    @Test
    fun particleSceneDepthPolicyRunsOrReusesSceneDepthPassWhenRefractionUnavailableAndHandlesDeferral() {
        val refractionDepth = "refraction_depth"
        val sceneDepth = "scene_depth"

        // Case 1: Dry region (refractionActiveAndValid = false) with budget granted -> run SceneDepthPass.
        val grantedDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = false,
            redrawSceneDepthThisFrame = true,
            hasValidSceneDepthTexture = false,
        )
        assertEquals(ParticleSceneDepthSource.SCENE_DEPTH_PASS, grantedDecision.source)
        assertTrue(grantedDecision.shouldRunSceneDepthPass)
        assertFalse(grantedDecision.shouldReleaseSceneDepthTarget)
        assertSame(
            sceneDepth,
            selectParticleSceneDepthTexture(grantedDecision, refractionDepth, sceneDepth),
        )

        // Case 2: Throttled or deferred by arbiter, with a valid cached SceneDepthPass target -> reuse cached target.
        val cachedReuseDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = true,
        )
        assertEquals(ParticleSceneDepthSource.SCENE_DEPTH_PASS, cachedReuseDecision.source)
        assertFalse("Throttled/deferred frame must not run SceneDepthPass", cachedReuseDecision.shouldRunSceneDepthPass)
        assertFalse("Cached SceneDepthPass target must remain resident for reuse", cachedReuseDecision.shouldReleaseSceneDepthTarget)
        assertSame(
            sceneDepth,
            selectParticleSceneDepthTexture(cachedReuseDecision, refractionDepth, sceneDepth),
        )

        // Case 3: Deferred by arbiter / gpuBackpressure with no valid cached target yet -> bind null (NONE).
        val deferredNoTargetDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = false,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = false,
        )
        assertEquals(ParticleSceneDepthSource.NONE, deferredNoTargetDecision.source)
        assertFalse(deferredNoTargetDecision.shouldRunSceneDepthPass)
        assertFalse(deferredNoTargetDecision.shouldReleaseSceneDepthTarget)
        assertNull(selectParticleSceneDepthTexture(deferredNoTargetDecision, refractionDepth, sceneDepth))

        // Case 4: Refraction active, but GPU fell back to non-sampleable refraction depth.
        val nonSampleableRefractionDecision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = true,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = false,
            redrawSceneDepthThisFrame = true,
            hasValidSceneDepthTexture = false,
        )
        assertEquals(ParticleSceneDepthSource.SCENE_DEPTH_PASS, nonSampleableRefractionDecision.source)
        assertTrue(nonSampleableRefractionDecision.shouldRunSceneDepthPass)
        assertSame(
            sceneDepth,
            selectParticleSceneDepthTexture(nonSampleableRefractionDecision, null, sceneDepth),
        )
    }

    @Test
    fun deferredDepthPassDoesNotSampleAllocatedDepthFromIncompatibleProjection() {
        val old = CameraPose(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f))
        val new = old.copy(fovYDegrees = 45f)
        val compatible = FilamentRenderPolicy.isParticleDepthPoseCompatible(old, new)
        assertFalse(compatible)
        val decision = resolveParticleSceneDepthPlan(
            hasActiveParticles = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = compatible,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = compatible,
        )
        assertEquals(ParticleSceneDepthSource.NONE, decision.source)
        assertFalse(decision.shouldRunSceneDepthPass)
        assertFalse(decision.shouldReleaseSceneDepthTarget)
        assertNull(selectParticleSceneDepthTexture(decision, "stale-refraction-depth", "stale-scene-depth"))
    }

    @Test
    fun particleSceneDepthPolicyDisablesAndReleasesTargetWhenInactiveOrConstrained() {
        val refractionDepth = "refraction_depth"
        val sceneDepth = "scene_depth"

        val disabledCases = listOf(
            // No active particles.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = false,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = true,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
            ),
            // Constrained tier.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = true,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
            ),
            // Battery Saver active.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = true,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = true,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
            ),
            // Adaptive governor CONSERVE budget active.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                conserveBudget = true,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = true,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
            ),
            // GPU overload active.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = true,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
                gpuOverloaded = true,
            ),
            // Thermal throttling (including PRE_THROTTLE) active.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = true,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
                thermalThrottling = true,
            ),
            // Optional post-FX disallowed by policy.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = true,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
                allowOptionalPostFx = false,
            ),
            // BALANCED budget sheds water refraction and disallows dedicated SceneDepthPass.
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = false,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
                allowDedicatedSceneDepthPass = false,
            ),
        )

        for (decision in disabledCases) {
            assertEquals(ParticleSceneDepthSource.NONE, decision.source)
            assertFalse(decision.shouldRunSceneDepthPass)
            assertTrue("Allocated SceneDepthPass target must be released when disabled", decision.shouldReleaseSceneDepthTarget)
            assertNull(selectParticleSceneDepthTexture(decision, refractionDepth, sceneDepth))
        }

        // Once released (sceneDepthPassReady = false), subsequent frames under BALANCED/thermal/GPU
        // overload must not request another release or allocate SceneDepthPass.
        val unallocatedBlockedCases = listOf(
            resolveParticleSceneDepthPlan(
                hasActiveParticles = false,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = false,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = false,
            ),
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = false,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = false,
                gpuOverloaded = true,
            ),
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = false,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = false,
                thermalThrottling = true,
            ),
            resolveParticleSceneDepthPlan(
                hasActiveParticles = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = false,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = false,
                allowDedicatedSceneDepthPass = false,
            ),
        )
        for (decision in unallocatedBlockedCases) {
            assertEquals(ParticleSceneDepthSource.NONE, decision.source)
            assertFalse(decision.shouldRunSceneDepthPass)
            assertFalse(decision.shouldReleaseSceneDepthTarget)
        }
    }

    @Test
    fun sceneDepthTargetStateLazilyAllocatesDepthOnlyAndReleasesWithDeferredRetirement() {
        val state = SceneDepthTargetState<String, String, String>()
        val destroyedTargets = mutableListOf<String>()
        val retiredTextures = mutableListOf<String>()
        val deferredQueue = DeferredTextureDestroyQueue<String>(
            frameDelay = 2,
            isAlive = { true },
            destroy = { retiredTextures += it },
        )
        var depthCounter = 0
        var targetCounter = 0
        var readyDimensions: Pair<Int, Int>? = null

        assertFalse("Target must not be allocated before resize", state.isAllocated)
        assertFalse(state.hasViewportSize)
        assertNull(state.depthTexture)

        // Resize records half-resolution dimensions lazily without allocating GPU resources.
        state.setRequestedViewportSize(
            viewportWidth = 1080,
            viewportHeight = 1920,
            destroyRenderTarget = { destroyedTargets += it },
            destroyDepthTexture = { val _ = deferredQueue.enqueue(it) },
            destroyColorTexture = { val _ = deferredQueue.enqueue(it) },
        )
        assertTrue(state.hasViewportSize)
        assertFalse("Resize alone must not allocate GPU target", state.isAllocated)
        assertEquals(540, state.requestedTargetWidth)
        assertEquals(960, state.requestedTargetHeight)

        fun allocateDepthOnly(): Boolean = state.ensureAllocated(
            createDepthTexture = { w, h -> "depth_${depthCounter++}_${w}x$h" },
            createFallbackColorTexture = { _, _ -> throw AssertionError("R8 fallback must not allocate when depth-only succeeds") },
            buildDepthOnlyTarget = { depth -> "rt_${targetCounter++}_$depth" },
            buildColorDepthTarget = { _, _ -> throw AssertionError("Color+depth target must not build when depth-only succeeds") },
            destroyDepthTexture = { retiredTextures += it },
            destroyColorTexture = { retiredTextures += it },
            destroyRenderTarget = { destroyedTargets += it },
            onTargetReady = { _, w, h -> readyDimensions = w to h },
        )

        assertTrue(allocateDepthOnly())
        assertTrue(state.isAllocated)
        assertFalse(state.usesColorFallback)
        assertNull(state.fallbackColorTexture)
        assertEquals("depth_0_540x960", state.depthTexture)
        assertEquals(540 to 960, readyDimensions)

        // Subsequent ensureAllocated at the same size is a no-op.
        assertTrue(allocateDepthOnly())
        assertEquals(1, depthCounter)
        assertEquals(1, targetCounter)

        // Release target preserves viewport size and defers depth texture destruction.
        state.releaseTarget(
            destroyRenderTarget = { destroyedTargets += it },
            destroyDepthTexture = { val _ = deferredQueue.enqueue(it) },
            destroyColorTexture = { val _ = deferredQueue.enqueue(it) },
        )
        assertFalse(state.isAllocated)
        assertNull(state.depthTexture)
        assertTrue("releaseTarget must preserve recorded viewport dimensions", state.hasViewportSize)
        assertEquals(1, destroyedTargets.size)
        assertEquals(1, deferredQueue.pendingCount)
        assertTrue(retiredTextures.isEmpty())

        // Lazily reallocate on next permitted render.
        assertTrue(allocateDepthOnly())
        assertTrue(state.isAllocated)
        assertNotEquals("depth_0_540x960", state.depthTexture)
        assertEquals("depth_1_540x960", state.depthTexture)

        repeat(2) { val _ = deferredQueue.onFrameCompleted() }
        assertEquals(listOf("depth_0_540x960"), retiredTextures)
    }

    @Test
    fun sceneDepthTargetStateFallsBackToR8ColorAttachmentAndCleansUpOnTotalFailure() {
        val state = SceneDepthTargetState<String, String, String>()
        val destroyedTargets = mutableListOf<String>()
        val destroyedDepths = mutableListOf<String>()
        val destroyedColors = mutableListOf<String>()

        state.setRequestedViewportSize(
            viewportWidth = 1280,
            viewportHeight = 720,
            destroyRenderTarget = { destroyedTargets += it },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
        )

        val fallbackOk = state.ensureAllocated(
            createDepthTexture = { w, h -> "depth_${w}x$h" },
            createFallbackColorTexture = { w, h -> "r8_${w}x$h" },
            buildDepthOnlyTarget = { throw IllegalStateException("Backend rejects depth-only RenderTarget") },
            buildColorDepthTarget = { color, depth -> "rt_${color}_$depth" },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
            destroyRenderTarget = { destroyedTargets += it },
            onTargetReady = { _, _, _ -> },
        )
        assertTrue(fallbackOk)
        assertTrue(state.isAllocated)
        assertTrue(state.usesColorFallback)
        assertEquals("depth_640x360", state.depthTexture)
        assertEquals("r8_640x360", state.fallbackColorTexture)
        assertTrue(destroyedDepths.isEmpty())
        assertTrue(destroyedColors.isEmpty())

        // Resize to new dimensions releases both depth and R8 fallback color texture.
        state.setRequestedViewportSize(
            viewportWidth = 800,
            viewportHeight = 600,
            destroyRenderTarget = { destroyedTargets += it },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
        )
        assertFalse(state.isAllocated)
        assertEquals(listOf("rt_r8_640x360_depth_640x360"), destroyedTargets)
        assertEquals(listOf("depth_640x360"), destroyedDepths)
        assertEquals(listOf("r8_640x360"), destroyedColors)

        // When both depth-only and color+depth RenderTarget creation fail, clean up partial textures.
        val totalFail = state.ensureAllocated(
            createDepthTexture = { w, h -> "fail_depth_${w}x$h" },
            createFallbackColorTexture = { w, h -> "fail_r8_${w}x$h" },
            buildDepthOnlyTarget = { throw IllegalStateException("Depth-only failed") },
            buildColorDepthTarget = { _, _ -> throw IllegalStateException("Color+depth failed") },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
            destroyRenderTarget = { destroyedTargets += it },
            onTargetReady = { _, _, _ -> throw AssertionError("onTargetReady must not run on failure") },
        )
        assertFalse(totalFail)
        assertFalse(state.isAllocated)
        assertNull(state.depthTexture)
        assertNull(state.fallbackColorTexture)
        assertEquals(listOf("depth_640x360", "fail_depth_400x300"), destroyedDepths)
        assertEquals(listOf("r8_640x360", "fail_r8_400x300"), destroyedColors)
    }

    @Test
    fun localProbeSchedulerWillCaptureFaceMatchesStepWithoutMutatingState() {
        val scheduler = LocalProbeCaptureScheduler<String>(prefilterMipLevels = 2)

        // Initial probe capture: willCaptureFace is true for all 6 faces.
        for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
            assertTrue(
                "Face $face should report willCaptureFace = true",
                scheduler.willCaptureFace(
                    probeLocalId = 10L,
                    isDynamic = false,
                    structuralVersion = 1L,
                    moderateLoad = false,
                    allowCapture = true,
                    allowDynamicRecapture = true,
                ),
            )
            val action = scheduler.step(
                probeLocalId = 10L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            )
            assertTrue(action is LocalProbeCaptureScheduler.StepAction.CaptureFace)
            val _ = scheduler.onFaceRendered(probeLocalId = 10L, faceIndex = face, promotedTexture = null)
        }

        // Prefilter phase: willCaptureFace is false because prefilter does not render the 3D scene.
        for (mip in 0 until 2) {
            assertFalse(
                "Prefilter mip $mip must report willCaptureFace = false",
                scheduler.willCaptureFace(
                    probeLocalId = 10L,
                    isDynamic = false,
                    structuralVersion = 1L,
                    moderateLoad = false,
                    allowCapture = true,
                    allowDynamicRecapture = true,
                ),
            )
            val action = scheduler.step(
                probeLocalId = 10L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            )
            assertTrue(action is LocalProbeCaptureScheduler.StepAction.PrefilterMip)
            val promoted = if (mip == 1) "probe_10" else null
            val _ = scheduler.onPrefilterMipRendered(probeLocalId = 10L, mipLevel = mip, promotedTexture = promoted)
        }

        // Static cached probe: Idle -> willCaptureFace is false.
        assertFalse(
            scheduler.willCaptureFace(
                probeLocalId = 10L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ),
        )
        assertTrue(
            scheduler.step(
                probeLocalId = 10L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            ) is LocalProbeCaptureScheduler.StepAction.Idle,
        )
    }

    @Test
    fun monoOffscreenTargetSizeCoordinatorSyncsSceneDepthPassOnViewportChange() {
        val coordinator = MonoOffscreenTargetSizeCoordinator()
        val sceneDepthState = SceneDepthTargetState<String, String, String>()
        var resizeCalls = 0

        val synced = coordinator.syncIfNeeded(
            targetWidth = 1920,
            targetHeight = 1080,
            targetsHaveViewportSize = sceneDepthState.hasViewportSize,
        ) { w, h ->
            resizeCalls++
            sceneDepthState.setRequestedViewportSize(
                viewportWidth = w,
                viewportHeight = h,
                destroyRenderTarget = {},
                destroyDepthTexture = {},
                destroyColorTexture = {},
            )
        }
        assertTrue(synced)
        assertEquals(1, resizeCalls)
        assertEquals(960, sceneDepthState.requestedTargetWidth)
        assertEquals(540, sceneDepthState.requestedTargetHeight)

        // Same size with viewport recorded -> no-op.
        val redundant = coordinator.syncIfNeeded(
            targetWidth = 1920,
            targetHeight = 1080,
            targetsHaveViewportSize = sceneDepthState.hasViewportSize,
        ) { _, _ -> resizeCalls++ }
        assertFalse(redundant)
        assertEquals(1, resizeCalls)
    }

    @Test
    fun sharedSceneDepthPolicyActivatesOrReusesDepthForGodRaysWithoutParticles() {
        val refractionDepth = "refraction_depth"
        val sceneDepth = "scene_depth"

        // God rays active alone with valid RefractionPass -> reuse RefractionPass depth and release duplicate SceneDepthPass.
        val reuseRefraction = resolveParticleSceneDepthPlan(
            hasActiveParticles = false,
            hasActiveGodRays = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = true,
            hasRefractionDepthTexture = true,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = true,
            redrawSceneDepthThisFrame = false,
            hasValidSceneDepthTexture = true,
        )
        assertEquals(ParticleSceneDepthSource.REFRACTION_DEPTH, reuseRefraction.source)
        assertFalse(reuseRefraction.shouldRunSceneDepthPass)
        assertTrue(reuseRefraction.shouldReleaseSceneDepthTarget)
        assertSame(refractionDepth, selectParticleSceneDepthTexture(reuseRefraction, refractionDepth, sceneDepth))

        // God rays active alone in dry region (refraction inactive) -> run SceneDepthPass.
        val runSceneDepth = resolveParticleSceneDepthPlan(
            hasActiveParticles = false,
            hasActiveGodRays = true,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            conserveBudget = false,
            refractionActiveAndValid = false,
            hasRefractionDepthTexture = false,
            sceneDepthPassHasViewportSize = true,
            sceneDepthPassReady = false,
            redrawSceneDepthThisFrame = true,
            hasValidSceneDepthTexture = false,
        )
        assertEquals(ParticleSceneDepthSource.SCENE_DEPTH_PASS, runSceneDepth.source)
        assertTrue(runSceneDepth.shouldRunSceneDepthPass)
        assertFalse(runSceneDepth.shouldReleaseSceneDepthTarget)
        assertSame(sceneDepth, selectParticleSceneDepthTexture(runSceneDepth, refractionDepth, sceneDepth))

        // Constrained tier, Battery Saver, and CONSERVE budget keep god rays depth pass disabled and release targets.
        for ((tier, battery, conserve) in listOf(
            Triple(DeviceTier.CONSTRAINED, false, false),
            Triple(DeviceTier.HIGH_END, true, false),
            Triple(DeviceTier.HIGH_END, false, true),
        )) {
            val blocked = resolveParticleSceneDepthPlan(
                hasActiveParticles = false,
                hasActiveGodRays = true,
                deviceTier = tier,
                batterySaverEnabled = battery,
                conserveBudget = conserve,
                refractionActiveAndValid = false,
                hasRefractionDepthTexture = false,
                sceneDepthPassHasViewportSize = true,
                sceneDepthPassReady = true,
                redrawSceneDepthThisFrame = true,
                hasValidSceneDepthTexture = true,
            )
            assertEquals(ParticleSceneDepthSource.NONE, blocked.source)
            assertFalse(blocked.shouldRunSceneDepthPass)
            assertTrue(blocked.shouldReleaseSceneDepthTarget)
            assertNull(selectParticleSceneDepthTexture(blocked, refractionDepth, sceneDepth))
        }
    }

    @Test
    fun sharedSceneDepthUnbindOrderingCoversGodRaysBeforeRefractionAndSecondaryPasses() {
        // Refraction redraw always forces unbind even when only god rays hold a bound depth texture.
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = true,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
                hasBoundGodRaysSceneDepthTexture = true,
                hasActiveGodRays = true,
            ),
        )

        // Secondary pass redraw with bound god rays depth unbinds cleanly.
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = true,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
                hasBoundGodRaysSceneDepthTexture = true,
                hasActiveGodRays = true,
            ),
        )

        // Throttled frame with no offscreen redraws skips redundant unbind.
        assertFalse(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
                hasBoundGodRaysSceneDepthTexture = true,
                hasActiveGodRays = true,
            ),
        )
    }

    @Test
    fun depthOnlyShaderPathClassifierSwapsOpaqueAndSkipsAlphaMaskedAndBlended() {
        val swappableOpaque = listOf(
            "prim",
            Materials.MATERIAL_PRIM_INSTANCED,
            Materials.MATERIAL_PRIM_LIT,
            Materials.MATERIAL_PRIM_LIT_LOW,
            Materials.MATERIAL_PRIM_LIT_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2,
            MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3,
            MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            Materials.MATERIAL_TERRAIN,
            Materials.MATERIAL_TERRAIN_LOW,
        )
        for (path in swappableOpaque) {
            assertTrue("Expected opaque shader '$path' to be swappable", isDepthOnlySwappableShaderPath(path))
        }

        val skippedAlphaMaskedAndNonOpaque = listOf(
            null,
            "",
            "uninitialized",
            "hidden",
            "prim_mask",
            Materials.MATERIAL_PRIM_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_MASK,
            Materials.MATERIAL_PRIM_LIT_MASK_LOW,
            Materials.MATERIAL_PRIM_LIT_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK,
            MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK,
            MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            "prim_blend",
            "prim_blend_2pass",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
            "avatar_silhouette",
        )
        for (path in skippedAlphaMaskedAndNonOpaque) {
            assertFalse("Expected non-opaque/masked shader '$path' to be skipped", isDepthOnlySwappableShaderPath(path))
        }
    }

    @Test
    fun depthOnlyMaterialSwapScopeSwapsOpaqueSkipsMaskedAndRestoresOriginals() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        val depthOnly = "depth_only_mi"
        val bound = linkedMapOf(
            (10 to 0) to "prim_lit_mi",
            (10 to 1) to "prim_lit_mask_mi",
            (20 to 0) to "terrain_mi",
            (30 to 0) to "prim_lit_instanced_mi",
            (30 to 1) to "avatar_skin_sss_mask_mi",
        )
        val shaderPaths = mapOf(
            (10 to 0) to Materials.MATERIAL_PRIM_LIT,
            (10 to 1) to Materials.MATERIAL_PRIM_LIT_MASK,
            (20 to 0) to Materials.MATERIAL_TERRAIN,
            (30 to 0) to Materials.MATERIAL_PRIM_LIT_INSTANCED,
            (30 to 1) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        )
        val snapshotDuringRender = mutableMapOf<Pair<Int, Int>, String>()

        val swappedCount = scope.withDepthOnlyOverride(
            depthOnlyMaterial = depthOnly,
            setMaterial = { ri, primIdx, mi -> bound[ri to primIdx] = mi },
            swapPrimitives = {
                for ((key, shaderPath) in shaderPaths) {
                    val (ri, primIdx) = key
                    trySwap(
                        renderableInstance = ri,
                        primitiveIndex = primIdx,
                        currentMaterial = bound[key],
                        isOpaqueSwappable = isDepthOnlySwappableShaderPath(shaderPath),
                        setMaterial = { r, p, mi -> bound[r to p] = mi },
                    )
                }
            },
            render = {
                snapshotDuringRender.putAll(bound)
            },
        )

        assertEquals(3, swappedCount)
        assertEquals(0, scope.activeSwapCount)
        // During SceneDepthPass render: opaque primitives use depth_only, masked keep originals.
        assertEquals(depthOnly, snapshotDuringRender[10 to 0])
        assertEquals("prim_lit_mask_mi", snapshotDuringRender[10 to 1])
        assertEquals(depthOnly, snapshotDuringRender[20 to 0])
        assertEquals(depthOnly, snapshotDuringRender[30 to 0])
        assertEquals("avatar_skin_sss_mask_mi", snapshotDuringRender[30 to 1])
        // After SceneDepthPass render: all original materials are restored.
        assertEquals("prim_lit_mi", bound[10 to 0])
        assertEquals("prim_lit_mask_mi", bound[10 to 1])
        assertEquals("terrain_mi", bound[20 to 0])
        assertEquals("prim_lit_instanced_mi", bound[30 to 0])
        assertEquals("avatar_skin_sss_mask_mi", bound[30 to 1])
    }

    @Test
    fun depthOnlyMaterialSwapScopeRestoresAllOriginalsWhenRenderThrows() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        val depthOnly = "depth_only_mi"
        val bound = linkedMapOf(
            (1 to 0) to "opaque_a",
            (2 to 0) to "opaque_b",
            (3 to 0) to "masked_c",
        )
        var caught: IllegalStateException? = null

        try {
            val _ = scope.withDepthOnlyOverride(
                depthOnlyMaterial = depthOnly,
                setMaterial = { ri, primIdx, mi -> bound[ri to primIdx] = mi },
                swapPrimitives = {
                    trySwap(1, 0, bound[1 to 0], isOpaqueSwappable = true) { r, p, mi -> bound[r to p] = mi }
                    trySwap(2, 0, bound[2 to 0], isOpaqueSwappable = true) { r, p, mi -> bound[r to p] = mi }
                    trySwap(3, 0, bound[3 to 0], isOpaqueSwappable = false) { r, p, mi -> bound[r to p] = mi }
                },
                render = {
                    assertEquals(depthOnly, bound[1 to 0])
                    assertEquals(depthOnly, bound[2 to 0])
                    assertEquals("masked_c", bound[3 to 0])
                    throw IllegalStateException("Simulated Filament render failure")
                },
            )
        } catch (e: IllegalStateException) {
            caught = e
        }

        assertEquals("Simulated Filament render failure", caught?.message)
        assertEquals(0, scope.activeSwapCount)
        assertEquals("opaque_a", bound[1 to 0])
        assertEquals("opaque_b", bound[2 to 0])
        assertEquals("masked_c", bound[3 to 0])
    }

    @Test
    fun depthOnlyMaterialSwapScopeFallsBackCleanlyWhenDepthOnlyMaterialAbsent() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        var setCalls = 0
        var renderCalls = 0

        val swapped = scope.withDepthOnlyOverride(
            depthOnlyMaterial = null,
            setMaterial = { _, _, _ -> setCalls++ },
            swapPrimitives = {
                trySwap(1, 0, "opaque_a", isOpaqueSwappable = true) { _, _, _ -> setCalls++ }
            },
            render = { renderCalls++ },
        )

        assertEquals(0, swapped)
        assertEquals(0, setCalls)
        assertEquals(1, renderCalls)
        assertEquals(0, scope.activeSwapCount)
    }

    @Test
    fun depthOnlyMaterialSwapScopeGrowsAndReusesScratchBuffersAcrossFrames() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        val depthOnly = "depth_only_mi"
        val bound = (1..24).associate { it to "mat_$it" }.toMutableMap()

        val swappedFrame1 = scope.withDepthOnlyOverride(
            depthOnlyMaterial = depthOnly,
            setMaterial = { ri, _, mi -> bound[ri] = mi },
            swapPrimitives = {
                for (ri in 1..24) {
                    trySwap(ri, 0, bound[ri], isOpaqueSwappable = true) { r, _, mi -> bound[r] = mi }
                }
            },
            render = {
                for (ri in 1..24) {
                    assertEquals(depthOnly, bound[ri])
                }
            },
        )
        assertEquals(24, swappedFrame1)
        val grownCapacity = scope.capacity
        assertTrue("Expected scratch capacity to grow to at least 24, was $grownCapacity", grownCapacity >= 24)
        for (ri in 1..24) {
            assertEquals("mat_$ri", bound[ri])
        }

        // Second frame with fewer items reuses the already-grown arrays without stale restores.
        val writesFrame2 = mutableListOf<Pair<Int, String>>()
        val swappedFrame2 = scope.withDepthOnlyOverride(
            depthOnlyMaterial = depthOnly,
            setMaterial = { ri, _, mi ->
                bound[ri] = mi
                writesFrame2 += ri to mi
            },
            swapPrimitives = {
                for (ri in 1..3) {
                    trySwap(ri, 0, bound[ri], isOpaqueSwappable = true) { r, _, mi ->
                        bound[r] = mi
                        writesFrame2 += r to mi
                    }
                }
            },
            render = {},
        )
        assertEquals(3, swappedFrame2)
        assertEquals(grownCapacity, scope.capacity)
        assertEquals(6, writesFrame2.size)
        for (ri in 1..24) {
            assertEquals("mat_$ri", bound[ri])
        }
    }

    @Test
    fun depthOnlyMaterialSourceSatisfiesFilamentGuardrails() {
        val candidates = listOf(
            System.getProperty("linkpoint.materials.dir")?.let { File(it, "depth_only.mat") },
            File("materials/depth_only.mat"),
            File("../materials/depth_only.mat"),
        )
        val matFile = candidates.firstOrNull { it != null && it.isFile }
            ?: throw AssertionError("depth_only.mat not found; tried: ${candidates.joinToString()}")
        val src = matFile.readText()
        assertTrue("depth_only.mat must be unlit", src.contains("shadingModel : unlit"))
        assertTrue("depth_only.mat must be opaque", src.contains("blending : opaque"))
        assertTrue("depth_only.mat must disable colorWrite", src.contains("colorWrite : false"))
        assertTrue("depth_only.mat must enable depthWrite", src.contains("depthWrite : true"))
        assertTrue("depth_only.mat must enable depthCulling", src.contains("depthCulling : true"))
        assertTrue("depth_only.mat must enable instanced", src.contains("instanced : true"))
        val variantFilterLine = src.lineSequence().firstOrNull { it.trimStart().startsWith("variantFilter") }
            ?: throw AssertionError("depth_only.mat must declare variantFilter")
        assertFalse("depth_only.mat must keep skinning enabled", variantFilterLine.contains("skinning"))
        assertFalse("depth_only.mat must not filter ssr per Filament 1.82.0 guardrails", variantFilterLine.contains("ssr"))
    }

    @Test
    fun depthOnlyOverrideSwapsAndRestoresSplitAvatarHeadNeighborDrawnAndNeighborTerrain() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        val depthOnly = "depth_only_mi"

        // Map Filament entity IDs to renderable instances (0 = destroyed/absent).
        val instancesByEntity = mapOf(
            101 to 1001, // root classic avatar body
            102 to 1002, // root classic avatar split headEntity
            201 to 2001, // neighborDrawn opaque prim
            202 to 0, // neighborDrawn unloaded/destroyed entity
            301 to 3001, // root terrain chunk 0
            401 to 4001, // neighbor terrain chunk 0 (active)
            402 to 4002, // neighbor terrain chunk 1 (not in scene)
            403 to 0, // neighbor terrain chunk 2 (destroyed entity)
            501 to 5001, // static instanced extended PBR batch
        )
        val primCountsByRi = mapOf(
            1001 to 2,
            1002 to 2,
            2001 to 1,
            3001 to 1,
            4001 to 1,
            4002 to 1,
            5001 to 2,
        )
        val bound = linkedMapOf(
            (1001 to 0) to "avatar_body_skin_mi",
            (1001 to 1) to "avatar_body_mask_mi",
            (1002 to 0) to "avatar_head_skin_mi",
            (1002 to 1) to "avatar_head_eyes_mask_mi",
            (2001 to 0) to "neighbor_prim_ext_mi",
            (3001 to 0) to "root_terrain_mi",
            (4001 to 0) to "neighbor_terrain_mi",
            (4002 to 0) to "neighbor_terrain_hidden_mi",
            (5001 to 0) to "instanced_ext_fl3_mi",
            (5001 to 1) to "instanced_ext_fl3_mask_mi",
        )
        val original = bound.toMap()
        val snapshotDuringRender = mutableMapOf<Pair<Int, Int>, String>()

        val avatarShaderPaths = arrayOf(
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        )
        val neighborShaderPaths = arrayOf(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)
        val instancedShaderPaths = arrayOf(
            MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED,
        )

        val rootTerrainEntities = intArrayOf(301, 0)
        val rootTerrainInScene = booleanArrayOf(true, false)
        val neighborTerrainEntities = intArrayOf(401, 402, 403, 0)
        val neighborTerrainInScene = booleanArrayOf(true, false, true, true)

        val swapped = scope.withDepthOnlyOverride(
            depthOnlyMaterial = depthOnly,
            setMaterial = { ri, primIdx, mi -> bound[ri to primIdx] = mi },
            swapPrimitives = {
                // Root split classic avatar (body + headEntity).
                swapDrawnObject(
                    isHiddenInScene = false,
                    isInTargetScene = true,
                    entity = 101,
                    primaryFaceIndices = intArrayOf(0, 1),
                    headEntity = 102,
                    headFaceIndices = intArrayOf(2, 3),
                    shaderPaths = avatarShaderPaths,
                    getInstance = { entity -> instancesByEntity[entity] ?: 0 },
                    getPrimitiveCount = { ri -> primCountsByRi[ri] ?: 0 },
                    getMaterial = { ri, primIdx -> bound[ri to primIdx] },
                    isMaterialLive = { true },
                    isDoubleSided = { false },
                    setMaterial = { r, p, mi -> bound[r to p] = mi },
                )
                // Active neighbor prim + destroyed neighbor prim.
                swapDrawnObject(
                    isHiddenInScene = false,
                    isInTargetScene = true,
                    entity = 201,
                    primaryFaceIndices = intArrayOf(0),
                    headEntity = 0,
                    headFaceIndices = IntArray(0),
                    shaderPaths = neighborShaderPaths,
                    getInstance = { entity -> instancesByEntity[entity] ?: 0 },
                    getPrimitiveCount = { ri -> primCountsByRi[ri] ?: 0 },
                    getMaterial = { ri, primIdx -> bound[ri to primIdx] },
                    isMaterialLive = { true },
                    isDoubleSided = { false },
                    setMaterial = { r, p, mi -> bound[r to p] = mi },
                )
                swapDrawnObject(
                    isHiddenInScene = false,
                    isInTargetScene = true,
                    entity = 202,
                    primaryFaceIndices = intArrayOf(0),
                    headEntity = 0,
                    headFaceIndices = IntArray(0),
                    shaderPaths = neighborShaderPaths,
                    getInstance = { entity -> instancesByEntity[entity] ?: 0 },
                    getPrimitiveCount = { ri -> primCountsByRi[ri] ?: 0 },
                    getMaterial = { ri, primIdx -> bound[ri to primIdx] },
                    isMaterialLive = { true },
                    isDoubleSided = { false },
                    setMaterial = { r, p, mi -> bound[r to p] = mi },
                )
                // Root + neighbor terrain chunks.
                swapTerrainChunks(
                    chunkEntities = rootTerrainEntities,
                    chunkInScene = rootTerrainInScene,
                    getInstance = { entity -> instancesByEntity[entity] ?: 0 },
                    getMaterial = { ri, primIdx -> bound[ri to primIdx] },
                    isMaterialLive = { true },
                    isDoubleSided = { false },
                    setMaterial = { r, p, mi -> bound[r to p] = mi },
                )
                swapTerrainChunks(
                    chunkEntities = neighborTerrainEntities,
                    chunkInScene = neighborTerrainInScene,
                    getInstance = { entity -> instancesByEntity[entity] ?: 0 },
                    getMaterial = { ri, primIdx -> bound[ri to primIdx] },
                    isMaterialLive = { true },
                    isDoubleSided = { false },
                    setMaterial = { r, p, mi -> bound[r to p] = mi },
                )
                // Static instanced extended PBR batch (opaque swapped, mask preserved).
                swapRenderablePrimitives(
                    entity = 501,
                    faceIndices = intArrayOf(0, 1),
                    shaderPaths = instancedShaderPaths,
                    getInstance = { entity -> instancesByEntity[entity] ?: 0 },
                    getPrimitiveCount = { ri -> primCountsByRi[ri] ?: 0 },
                    getMaterial = { ri, primIdx -> bound[ri to primIdx] },
                    isMaterialLive = { true },
                    isDoubleSided = { false },
                    setMaterial = { r, p, mi -> bound[r to p] = mi },
                )
            },
            render = { snapshotDuringRender.putAll(bound) },
        )

        // Swapped: avatar body opaque, avatar head opaque, neighbor prim, root terrain, neighbor terrain, instanced FL3 opaque.
        assertEquals(6, swapped)
        assertEquals(0, scope.activeSwapCount)
        assertEquals(depthOnly, snapshotDuringRender[1001 to 0])
        assertEquals("avatar_body_mask_mi", snapshotDuringRender[1001 to 1])
        assertEquals(depthOnly, snapshotDuringRender[1002 to 0])
        assertEquals("avatar_head_eyes_mask_mi", snapshotDuringRender[1002 to 1])
        assertEquals(depthOnly, snapshotDuringRender[2001 to 0])
        assertEquals(depthOnly, snapshotDuringRender[3001 to 0])
        assertEquals(depthOnly, snapshotDuringRender[4001 to 0])
        assertEquals("neighbor_terrain_hidden_mi", snapshotDuringRender[4002 to 0])
        assertEquals(depthOnly, snapshotDuringRender[5001 to 0])
        assertEquals("instanced_ext_fl3_mask_mi", snapshotDuringRender[5001 to 1])

        // Every swapped primitive is unconditionally restored after the pass.
        assertEquals(original, bound)
    }

    @Test
    fun shouldUnbindParticleSceneDepthBeforeSnapshotOffscreenPassesCoversAllDepthConsumers() {
        // Snapshot refraction redraw always requires unbinding scene depth to prevent feedback loops.
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = true,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
            ),
        )
        // Snapshot planar mirror or water planar reflection redraw unbinds when god rays or vision sphere hold depth.
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = false,
                redrawPlanarMirror = true,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
                hasBoundGodRaysSceneDepthTexture = true,
                hasActiveGodRays = true,
            ),
        )
        assertTrue(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = true,
                hasBoundParticleSceneDepthTexture = false,
                hasActiveParticles = false,
                hasBoundVisionSphereSceneDepthTexture = true,
                hasActiveVisionSphere = true,
            ),
        )
        // No offscreen pass redraws -> no redundant unbind needed.
        assertFalse(
            shouldUnbindParticleSceneDepthBeforeOffscreenPasses(
                redrawRefraction = false,
                redrawLocalProbe = false,
                redrawPlanarMirror = false,
                redrawWaterPlanarReflection = false,
                hasBoundParticleSceneDepthTexture = true,
                hasActiveParticles = true,
                hasBoundGodRaysSceneDepthTexture = true,
                hasActiveGodRays = true,
                hasBoundVisionSphereSceneDepthTexture = true,
                hasActiveVisionSphere = true,
            ),
        )
    }
}

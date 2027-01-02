package app.linkpoint.viewer.world

import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.SkyState
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesEglErrorPolicy
import app.linkpoint.viewer.world.gles.GlesEglStatus
import app.linkpoint.viewer.world.gles.GlesLegacyBumpCache
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesOffscreenFormatPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkyColorPolicy
import app.linkpoint.viewer.world.gles.GlesSkyIblGlOps
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesSwapIntervalState
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.MAX_GL_ERROR_DRAIN_ITERATIONS
import app.linkpoint.viewer.world.gles.allocateShadowDepthTextureWithFallback
import app.linkpoint.viewer.world.gles.bindBucketItemMaterial
import app.linkpoint.viewer.world.gles.syncVSyncAndDisplayInfo
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/**
 * Pure-Kotlin JVM unit tests for targeted GLES 3.0 pipeline fixes and state hygiene:
 * - Offscreen 24-bit depth and HDR floating-point color target selection with ES 2.0 / fallback
 * - EGL_CONTEXT_LOST classification vs surface errors
 * - Fullbright PBR / emissive shader routing and ES 3.0 fragment emissive ordering
 * - Linear vs tone-mapped sky color selection and sunDiffuse vs lightDiffuse separation
 * - Sky disc horizon gating on raw d.z > 0.0 and GL state restoration contracts
 */
class GlesPipelineHygieneTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun baseDrawItem(
        fullbright: Boolean = false,
        isRigged: Boolean = false,
        boneMatrices: FloatArray? = null,
        isPbr: Boolean = false,
        emissiveR: Float = 0f,
        emissiveG: Float = 0f,
        emissiveB: Float = 0f,
        hasEmissiveMap: Boolean = false,
        baseKhr: TextureTransform? = null,
        emissiveKhr: TextureTransform? = null,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = 1L,
        mesh = "mesh",
        modelMatrix = FloatArray(16),
        textureGlId = 1,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        fullbright = fullbright,
        isRigged = isRigged,
        boneMatrices = boneMatrices,
        isPbr = isPbr,
        emissiveR = emissiveR,
        emissiveG = emissiveG,
        emissiveB = emissiveB,
        hasEmissiveMap = hasEmissiveMap,
        baseKhr = baseKhr,
        emissiveKhr = emissiveKhr,
    )

    @Test
    fun offscreenDepthFormatPolicyPrefers24BitOnEs3AndFallsBackTo16Bit() {
        assertEquals(
            listOf(
                GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT24,
                GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16,
            ),
            GlesOffscreenFormatPolicy.depthRenderbufferFormats(isEs3 = true),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16),
            GlesOffscreenFormatPolicy.depthRenderbufferFormats(isEs3 = false),
        )

        // ES 3.0 picks 24-bit when supported.
        assertEquals(
            GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT24,
            GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = true) { true },
        )

        // ES 3.0 falls back to 16-bit when 24-bit completeness fails.
        assertEquals(
            GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16,
            GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = true) {
                it == GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16
            },
        )

        // ES 2.0 never probes 24-bit.
        val probedEs2 = mutableListOf<Int>()
        assertEquals(
            GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16,
            GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = false) { fmt ->
                probedEs2 += fmt
                true
            },
        )
        assertEquals(listOf(GlesOffscreenFormatPolicy.GL_DEPTH_COMPONENT16), probedEs2)

        // All rejected returns null.
        assertNull(GlesOffscreenFormatPolicy.selectDepthRenderbufferFormat(isEs3 = true) { false })
    }

    @Test
    fun offscreenColorFormatPolicyProbesHdrFloatTargetsWithRgba8Fallback() {
        assertEquals(
            listOf(
                GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F,
                GlesOffscreenFormatPolicy.SPEC_RGBA16F,
                GlesOffscreenFormatPolicy.SPEC_RGBA8,
            ),
            GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = true),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA_ES2),
            GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = false),
        )

        // Prefers 32-bit R11F_G11F_B10F when supported.
        val r11g11b10 = GlesOffscreenFormatPolicy.selectColorTarget(isEs3 = true) { true }
        assertEquals(GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F, r11g11b10)
        assertTrue(r11g11b10!!.isHdrFloat)

        // Falls back to RGBA16F when R11F_G11F_B10F is rejected.
        val rgba16f =
            GlesOffscreenFormatPolicy.selectColorTarget(isEs3 = true) {
                it != GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F
            }
        assertEquals(GlesOffscreenFormatPolicy.SPEC_RGBA16F, rgba16f)
        assertTrue(rgba16f!!.isHdrFloat)

        // Falls back to RGBA8 when all floating-point targets are rejected.
        val rgba8 = GlesOffscreenFormatPolicy.selectColorTarget(isEs3 = true) { !it.isHdrFloat }
        assertEquals(GlesOffscreenFormatPolicy.SPEC_RGBA8, rgba8)
        assertFalse(rgba8!!.isHdrFloat)

        // ES 2.0 only selects 8-bit GL_RGBA.
        val es2 = GlesOffscreenFormatPolicy.selectColorTarget(isEs3 = false) { true }
        assertEquals(GlesOffscreenFormatPolicy.SPEC_RGBA_ES2, es2)
        assertFalse(es2!!.isHdrFloat)

        // 4-channel RGBA HDR targets (e.g. SSR) probe RGBA16F then RGBA8 on ES 3.0.
        assertEquals(
            listOf(
                GlesOffscreenFormatPolicy.SPEC_RGBA16F,
                GlesOffscreenFormatPolicy.SPEC_RGBA8,
            ),
            GlesOffscreenFormatPolicy.rgbaColorTargetCandidates(isEs3 = true, requireHdr = true),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA8),
            GlesOffscreenFormatPolicy.rgbaColorTargetCandidates(isEs3 = true, requireHdr = false),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA_ES2),
            GlesOffscreenFormatPolicy.rgbaColorTargetCandidates(isEs3 = false, requireHdr = true),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA_ES2),
            GlesOffscreenFormatPolicy.rgbaColorTargetCandidates(isEs3 = false, requireHdr = false),
        )
    }

    @Test
    fun offscreenColorFormatPolicySelectsRgba8WhenHdrIsNotRequired() {
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA8),
            GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = true, requireHdr = false),
        )
        assertEquals(
            listOf(GlesOffscreenFormatPolicy.SPEC_RGBA_ES2),
            GlesOffscreenFormatPolicy.colorTargetCandidates(isEs3 = false, requireHdr = false),
        )

        val probedEs3Sdr = mutableListOf<String>()
        val sdrTarget =
            GlesOffscreenFormatPolicy.selectColorTarget(isEs3 = true, requireHdr = false) { spec ->
                probedEs3Sdr += spec.label
                true
            }
        assertEquals(GlesOffscreenFormatPolicy.SPEC_RGBA8, sdrTarget)
        assertFalse(sdrTarget!!.isHdrFloat)
        assertEquals(listOf(GlesOffscreenFormatPolicy.SPEC_RGBA8.label), probedEs3Sdr)

        val hdrTarget = GlesOffscreenFormatPolicy.selectColorTarget(isEs3 = true, requireHdr = true) { true }
        assertEquals(GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F, hdrTarget)
        assertTrue(hdrTarget!!.isHdrFloat)
    }

    @Test
    fun eglErrorPolicyDistinguishesContextLostFromSurfaceErrors() {
        assertEquals(
            GlesEglStatus.OK,
            GlesEglErrorPolicy.classify(succeeded = true, eglError = GlesEglErrorPolicy.EGL_SUCCESS),
        )
        assertEquals(
            GlesEglStatus.OK,
            GlesEglErrorPolicy.classify(succeeded = true, eglError = GlesEglErrorPolicy.EGL_CONTEXT_LOST),
        )
        assertEquals(
            GlesEglStatus.CONTEXT_LOST,
            GlesEglErrorPolicy.classify(succeeded = false, eglError = GlesEglErrorPolicy.EGL_CONTEXT_LOST),
        )
        assertEquals(
            GlesEglStatus.SURFACE_ERROR,
            GlesEglErrorPolicy.classify(succeeded = false, eglError = 0x300D), // EGL_BAD_SURFACE
        )
        assertEquals(
            GlesEglStatus.SURFACE_ERROR,
            GlesEglErrorPolicy.classify(succeeded = false, eglError = 0x300B), // EGL_BAD_NATIVE_WINDOW
        )
    }

    @Test
    fun windowSurfaceAttachmentPropagatesCreateAndMakeCurrentStatuses() {
        // Not ready when initialization or config fails.
        var detachCalls = 0
        var createCalls = 0
        var makeCurrentCalls = 0
        var attachedCalls = 0
        assertEquals(
            GlesEglStatus.NOT_READY,
            GlesEglErrorPolicy.attachWindowSurface(
                ensureReady = { false },
                detachCurrent = { detachCalls++ },
                createWindowSurface = {
                    createCalls++
                    GlesEglStatus.OK
                },
                makeCurrentWindow = {
                    makeCurrentCalls++
                    GlesEglStatus.OK
                },
                onAttached = { attachedCalls++ },
            ),
        )
        assertEquals(0, detachCalls)
        assertEquals(0, createCalls)
        assertEquals(0, makeCurrentCalls)
        assertEquals(0, attachedCalls)

        // Healthy attach succeeds and invokes onAttached once after detaching any prior surface.
        detachCalls = 0
        attachedCalls = 0
        assertEquals(
            GlesEglStatus.OK,
            GlesEglErrorPolicy.attachWindowSurface(
                ensureReady = { true },
                detachCurrent = { detachCalls++ },
                createWindowSurface = { GlesEglStatus.OK },
                makeCurrentWindow = { GlesEglStatus.OK },
                onAttached = { attachedCalls++ },
            ),
        )
        assertEquals(1, detachCalls)
        assertEquals(1, attachedCalls)

        // Window surface creation failures propagate CONTEXT_LOST and SURFACE_ERROR without calling makeCurrentWindow.
        for ((eglError, expected) in listOf(
            GlesEglErrorPolicy.EGL_CONTEXT_LOST to GlesEglStatus.CONTEXT_LOST,
            0x300D to GlesEglStatus.SURFACE_ERROR,
        )) {
            detachCalls = 0
            makeCurrentCalls = 0
            attachedCalls = 0
            val status =
                GlesEglErrorPolicy.attachWindowSurface(
                    ensureReady = { true },
                    detachCurrent = { detachCalls++ },
                    createWindowSurface = { GlesEglErrorPolicy.classify(succeeded = false, eglError = eglError) },
                    makeCurrentWindow = {
                        makeCurrentCalls++
                        GlesEglStatus.OK
                    },
                    onAttached = { attachedCalls++ },
                )
            assertEquals(expected, status)
            assertEquals(1, detachCalls)
            assertEquals(0, makeCurrentCalls)
            assertEquals(0, attachedCalls)
        }

        // makeCurrentWindow failures detach the newly created window surface and propagate CONTEXT_LOST / SURFACE_ERROR.
        for (failureStatus in listOf(GlesEglStatus.CONTEXT_LOST, GlesEglStatus.SURFACE_ERROR)) {
            detachCalls = 0
            attachedCalls = 0
            val status =
                GlesEglErrorPolicy.attachWindowSurface(
                    ensureReady = { true },
                    detachCurrent = { detachCalls++ },
                    createWindowSurface = { GlesEglStatus.OK },
                    makeCurrentWindow = { failureStatus },
                    onAttached = { attachedCalls++ },
                )
            assertEquals(failureStatus, status)
            assertEquals(2, detachCalls)
            assertEquals(0, attachedCalls)
        }
    }

    @Test
    fun windowSurfaceErrorRecoveryDetachesReattachesEscalatesAndAvoidsRetryLoops() {
        // 1. Destroyed renderer skips pacing reset, detach, and re-attach.
        val destroyedEvents = mutableListOf<String>()
        assertEquals(
            GlesEglStatus.NOT_READY,
            GlesEglErrorPolicy.recoverWindowSurface(
                destroyed = true,
                hasValidSurface = true,
                resetPacing = { destroyedEvents += "resetPacing" },
                detachWindowSurface = { destroyedEvents += "detach" },
                attachWindowSurface = {
                    destroyedEvents += "attach"
                    GlesEglStatus.OK
                },
                onRecovered = { destroyedEvents += "recovered" },
                onContextLost = { destroyedEvents += "contextLost" },
                onAttachFailed = { destroyedEvents += "failed:$it" },
            ),
        )
        assertTrue("destroyed renderer must perform no recovery actions", destroyedEvents.isEmpty())

        // 2. Valid surface + OK re-attach resets pacing, detaches, re-attaches, and invokes onRecovered.
        val okEvents = mutableListOf<String>()
        assertEquals(
            GlesEglStatus.OK,
            GlesEglErrorPolicy.recoverWindowSurface(
                destroyed = false,
                hasValidSurface = true,
                resetPacing = { okEvents += "resetPacing" },
                detachWindowSurface = { okEvents += "detach" },
                attachWindowSurface = {
                    okEvents += "attach"
                    GlesEglStatus.OK
                },
                onRecovered = { okEvents += "recovered" },
                onContextLost = { okEvents += "contextLost" },
                onAttachFailed = { okEvents += "failed:$it" },
            ),
        )
        assertEquals(listOf("resetPacing", "detach", "attach", "recovered"), okEvents)

        // 3. Valid surface + CONTEXT_LOST escalates to onContextLost without invoking onRecovered.
        val lostEvents = mutableListOf<String>()
        assertEquals(
            GlesEglStatus.CONTEXT_LOST,
            GlesEglErrorPolicy.recoverWindowSurface(
                destroyed = false,
                hasValidSurface = true,
                resetPacing = { lostEvents += "resetPacing" },
                detachWindowSurface = { lostEvents += "detach" },
                attachWindowSurface = {
                    lostEvents += "attach"
                    GlesEglStatus.CONTEXT_LOST
                },
                onRecovered = { lostEvents += "recovered" },
                onContextLost = { lostEvents += "contextLost" },
                onAttachFailed = { lostEvents += "failed:$it" },
            ),
        )
        assertEquals(listOf("resetPacing", "detach", "attach", "contextLost"), lostEvents)

        // 4. Valid surface + SURFACE_ERROR or NOT_READY invokes onAttachFailed and stops after one attempt.
        for (failureStatus in listOf(GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY)) {
            val failEvents = mutableListOf<String>()
            assertEquals(
                failureStatus,
                GlesEglErrorPolicy.recoverWindowSurface(
                    destroyed = false,
                    hasValidSurface = true,
                    resetPacing = { failEvents += "resetPacing" },
                    detachWindowSurface = { failEvents += "detach" },
                    attachWindowSurface = {
                        failEvents += "attach"
                        failureStatus
                    },
                    onRecovered = { failEvents += "recovered" },
                    onContextLost = { failEvents += "contextLost" },
                    onAttachFailed = { failEvents += "failed:$it" },
                ),
            )
            assertEquals(listOf("resetPacing", "detach", "attach", "failed:$failureStatus"), failEvents)
        }

        // 5. Invalid surface resets pacing and detaches without attempting re-attach.
        val invalidEvents = mutableListOf<String>()
        assertEquals(
            GlesEglStatus.NOT_READY,
            GlesEglErrorPolicy.recoverWindowSurface(
                destroyed = false,
                hasValidSurface = false,
                resetPacing = { invalidEvents += "resetPacing" },
                detachWindowSurface = { invalidEvents += "detach" },
                attachWindowSurface = {
                    invalidEvents += "attach"
                    GlesEglStatus.OK
                },
                onRecovered = { invalidEvents += "recovered" },
                onContextLost = { invalidEvents += "contextLost" },
                onAttachFailed = { invalidEvents += "failed:$it" },
            ),
        )
        assertEquals(listOf("resetPacing", "detach"), invalidEvents)
    }

    @Test
    fun swapIntervalStateRequiresCurrentWindowSurfaceDeduplicatesRetriesAndResets() {
        val state = GlesSwapIntervalState()
        val appliedIntervals = mutableListOf<Int>()
        var nextEglResult = true

        fun applySwap(
            interval: Int,
            isInitialized: Boolean = true,
            hasWindowSurface: Boolean = true,
        ): Boolean = state.setSwapInterval(
            interval = interval,
            isInitialized = isInitialized,
            hasWindowSurface = hasWindowSurface,
        ) { clamped ->
            appliedIntervals += clamped
            nextEglResult
        }

        // Before windowSurface is bound as current, setSwapInterval is rejected without calling EGL.
        assertFalse(state.windowSurfaceCurrent)
        assertEquals(0, state.appliedSwapInterval)
        assertFalse(applySwap(1))
        assertTrue(appliedIntervals.isEmpty())
        assertEquals(0, state.appliedSwapInterval)

        // Binding windowSurface allows applying and clamps values < 1 to 1.
        state.onMakeCurrentWindow(GlesEglStatus.OK)
        assertTrue(state.windowSurfaceCurrent)
        assertTrue(applySwap(0))
        assertEquals(listOf(1), appliedIntervals)
        assertEquals(1, state.appliedSwapInterval)

        // Steady frames deduplicate identical swap intervals without calling EGL again.
        assertTrue(applySwap(1))
        assertEquals(listOf(1), appliedIntervals)

        // Binding pbufferSurface clears windowSurfaceCurrent while preserving appliedSwapInterval.
        state.onMakeCurrentOffscreen()
        assertFalse(state.windowSurfaceCurrent)
        assertEquals(1, state.appliedSwapInterval)
        assertFalse(applySwap(2))
        assertFalse(applySwap(1))
        assertEquals(listOf(1), appliedIntervals)
        assertEquals(1, state.appliedSwapInterval)

        // Rebinding windowSurface preserves cached interval 1 and retries interval 2 cleanly.
        state.onMakeCurrentWindow(GlesEglStatus.OK)
        assertTrue(applySwap(1))
        assertEquals(listOf(1), appliedIntervals)
        assertTrue(applySwap(2))
        assertEquals(listOf(1, 2), appliedIntervals)
        assertEquals(2, state.appliedSwapInterval)

        // EGL failure does not mutate cached appliedSwapInterval and allows a subsequent retry.
        nextEglResult = false
        assertFalse(applySwap(3))
        assertEquals(listOf(1, 2, 3), appliedIntervals)
        assertEquals(2, state.appliedSwapInterval)
        nextEglResult = true
        assertTrue(applySwap(3))
        assertEquals(listOf(1, 2, 3, 3), appliedIntervals)
        assertEquals(3, state.appliedSwapInterval)

        // Failed makeCurrentWindow statuses clear windowSurfaceCurrent and block setSwapInterval.
        for (failureStatus in listOf(
            GlesEglStatus.SURFACE_ERROR,
            GlesEglStatus.CONTEXT_LOST,
            GlesEglStatus.NOT_READY,
        )) {
            state.onMakeCurrentWindow(GlesEglStatus.OK)
            assertTrue(state.windowSurfaceCurrent)
            state.onMakeCurrentWindow(failureStatus)
            assertFalse(state.windowSurfaceCurrent)
            assertFalse(applySwap(4))
        }
        assertEquals(listOf(1, 2, 3, 3), appliedIntervals)
        assertEquals(3, state.appliedSwapInterval)

        // Detach resets both windowSurfaceCurrent and appliedSwapInterval so re-attach reapplies interval 1.
        state.onMakeCurrentWindow(GlesEglStatus.OK)
        state.onWindowSurfaceDetached()
        assertFalse(state.windowSurfaceCurrent)
        assertEquals(0, state.appliedSwapInterval)
        assertFalse(applySwap(1, hasWindowSurface = false))

        state.onMakeCurrentWindow(GlesEglStatus.OK)
        state.onWindowSurfaceAttached()
        assertEquals(0, state.appliedSwapInterval)
        assertTrue(applySwap(1))
        assertEquals(listOf(1, 2, 3, 3, 1), appliedIntervals)
        assertEquals(1, state.appliedSwapInterval)

        // Destroy resets both windowSurfaceCurrent and appliedSwapInterval.
        state.onDestroyed()
        assertFalse(state.windowSurfaceCurrent)
        assertEquals(0, state.appliedSwapInterval)
        assertFalse(applySwap(1, isInitialized = false, hasWindowSurface = false))
    }

    @Test
    fun fullbrightShaderRoutingPreservesPbrAndEmissiveFacesWhileKeepingUnlitFastPath() {
        // Non-PBR, non-emissive fullbright keeps existing PRIM_UNLIT fast path.
        val plainFullbright = baseDrawItem(fullbright = true)
        assertFalse(GlesDrawListPlanner.requiresLitFullbright(plainFullbright))
        assertEquals(GlesShaderProgramId.PRIM_UNLIT, GlesDrawListPlanner.resolveProgramId(plainFullbright))

        // Fullbright PBR face routes to PRIM_LIT so KHR UV transforms and PBR parameters stay active.
        val pbrFullbright = baseDrawItem(fullbright = true, isPbr = true)
        assertTrue(GlesDrawListPlanner.requiresLitFullbright(pbrFullbright))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(pbrFullbright))

        // Fullbright face with emissive map or emissive factor routes to PRIM_LIT.
        val emissiveMapFullbright = baseDrawItem(fullbright = true, hasEmissiveMap = true)
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(emissiveMapFullbright))

        val emissiveFactorFullbright = baseDrawItem(fullbright = true, emissiveG = 0.75f)
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(emissiveFactorFullbright))

        // Fullbright face with KHR base UV transform routes to PRIM_LIT.
        val khrFullbright = baseDrawItem(fullbright = true, baseKhr = TextureTransform(0.1f, 0.2f, 2.0f, 2.0f, 0.5f))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(khrFullbright))

        // Rigged fullbright face always stays on RIGGED_MESH.
        val riggedFullbright = baseDrawItem(fullbright = true, isRigged = true, boneMatrices = FloatArray(16), isPbr = true)
        assertEquals(GlesShaderProgramId.RIGGED_MESH, GlesDrawListPlanner.resolveProgramId(riggedFullbright))

        // Standard lit face stays on PRIM_LIT.
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(baseDrawItem(fullbright = false)))
    }

    @Test
    fun shadowProgramRoutingSeparatesMaskedCastersAndFallsBackCleanlyDuringWarmup() {
        val solidStatic = baseDrawItem()
        val maskedStatic = baseDrawItem().copy(alphaCutoff = 0.5f)
        val solidRigged = baseDrawItem(isRigged = true, boneMatrices = FloatArray(16)).copy(boneCount = 1)
        val maskedRigged = baseDrawItem(isRigged = true, boneMatrices = FloatArray(16)).copy(boneCount = 1, alphaCutoff = 0.5f)

        assertEquals(GlesShaderProgramId.SHADOW_DEPTH, GlesDrawListPlanner.resolveShadowProgramId(solidStatic))
        assertEquals(GlesShaderProgramId.SHADOW_DEPTH_MASKED, GlesDrawListPlanner.resolveShadowProgramId(maskedStatic))
        assertEquals(GlesShaderProgramId.SHADOW_RIGGED, GlesDrawListPlanner.resolveShadowProgramId(solidRigged))
        assertEquals(GlesShaderProgramId.SHADOW_RIGGED_MASKED, GlesDrawListPlanner.resolveShadowProgramId(maskedRigged))

        // Early warmup fallback: missing masked shaders fall back cleanly to unmasked shadow shaders.
        assertEquals(
            GlesShaderProgramId.SHADOW_DEPTH,
            GlesDrawListPlanner.resolveShadowProgramId(maskedStatic, maskedStaticAvailable = false),
        )
        assertEquals(
            GlesShaderProgramId.SHADOW_RIGGED,
            GlesDrawListPlanner.resolveShadowProgramId(maskedRigged, maskedRiggedAvailable = false),
        )
        assertEquals(
            GlesShaderProgramId.SHADOW_DEPTH,
            GlesDrawListPlanner.resolveShadowProgramId(
                maskedRigged,
                riggedAvailable = false,
                maskedStaticAvailable = false,
                maskedRiggedAvailable = false,
            ),
        )
    }

    @Test
    fun skyColorPolicyUsesLinearRadianceOffscreenToneMapDirectAndSunDiffuseForSunColor() {
        val baseSample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0)
        // Construct a night-like state where lightDiffuse is cool moonlight while sunDiffuse is warm sunlight.
        val nightState =
            SkyState(
                sunDirection = doubleArrayOf(0.0, 0.0, -0.5),
                moonDirection = doubleArrayOf(0.0, 0.3, 0.95),
                sunUp = false,
                moonUp = true,
                lightDirection = doubleArrayOf(0.0, 0.3, 0.95),
                lightDiffuse = doubleArrayOf(0.15, 0.20, 0.38),
                sunMoonGlowFactor = 0.0,
                sunDiffuse = doubleArrayOf(1.0, 0.88, 0.65),
                sunAmbient = baseSample.state.sunAmbient,
                moonDiffuse = doubleArrayOf(0.15, 0.20, 0.38),
                moonAmbient = baseSample.state.moonAmbient,
            )
        val nightSample = EnvSample(baseSample.sky, baseSample.water, nightState, estimated = false)

        val offscreen = GlesSkyColorPolicy.resolve(nightSample, directToneMap = false)
        val direct = GlesSkyColorPolicy.resolve(nightSample, directToneMap = true)

        val expectedRawHorizon = Env.atmosphereColor(nightSample.sky, nightState, doubleArrayOf(1.0, 0.0, 0.05))
        val expectedMappedHorizon = Env.toneMapSky(expectedRawHorizon)
        val expectedRawZenith = Env.atmosphereColor(nightSample.sky, nightState, doubleArrayOf(0.0, 0.0, 1.0))
        val expectedMappedZenith = Env.toneMapSky(expectedRawZenith)

        assertArrayEquals(
            floatArrayOf(
                expectedRawHorizon[0].toFloat(),
                expectedRawHorizon[1].toFloat(),
                expectedRawHorizon[2].toFloat(),
            ),
            offscreen.horizon,
            1e-5f,
        )
        assertArrayEquals(
            floatArrayOf(
                expectedRawZenith[0].toFloat(),
                expectedRawZenith[1].toFloat(),
                expectedRawZenith[2].toFloat(),
            ),
            offscreen.zenith,
            1e-5f,
        )
        assertArrayEquals(
            floatArrayOf(
                expectedMappedHorizon[0].toFloat(),
                expectedMappedHorizon[1].toFloat(),
                expectedMappedHorizon[2].toFloat(),
            ),
            direct.horizon,
            1e-5f,
        )
        assertArrayEquals(
            floatArrayOf(
                expectedMappedZenith[0].toFloat(),
                expectedMappedZenith[1].toFloat(),
                expectedMappedZenith[2].toFloat(),
            ),
            direct.zenith,
            1e-5f,
        )

        // sunColor must use st.sunDiffuse (warm sun), NOT st.lightDiffuse (cool moon),
        // keeping linear values offscreen and tone-mapped sRGB values on direct-to-screen passes.
        val expectedMappedSun = Env.toneMapSky(nightState.sunDiffuse)
        assertArrayEquals(floatArrayOf(1.0f, 0.88f, 0.65f), offscreen.sunColor, 1e-5f)
        assertArrayEquals(
            floatArrayOf(
                expectedMappedSun[0].toFloat(),
                expectedMappedSun[1].toFloat(),
                expectedMappedSun[2].toFloat(),
            ),
            direct.sunColor,
            1e-5f,
        )
        assertArrayEquals(floatArrayOf(0.15f, 0.20f, 0.38f), offscreen.sceneLightColor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.15f, 0.20f, 0.38f), direct.sceneLightColor, 1e-5f)

        // Negative sunDiffuse channels must clamp to 0.0 before Env.toneMapSky so pow(1 / 2.2) never yields NaN.
        val negativeSunState =
            SkyState(
                sunDirection = nightState.sunDirection,
                moonDirection = nightState.moonDirection,
                sunUp = nightState.sunUp,
                moonUp = nightState.moonUp,
                lightDirection = nightState.lightDirection,
                lightDiffuse = nightState.lightDiffuse,
                sunMoonGlowFactor = nightState.sunMoonGlowFactor,
                sunDiffuse = doubleArrayOf(-0.25, 0.5, 1.4),
                sunAmbient = nightState.sunAmbient,
                moonDiffuse = nightState.moonDiffuse,
                moonAmbient = nightState.moonAmbient,
            )
        val negativeSunSample = EnvSample(baseSample.sky, baseSample.water, negativeSunState, estimated = false)
        val directNegativeSun = GlesSkyColorPolicy.resolve(negativeSunSample, directToneMap = true)
        val offscreenNegativeSun = GlesSkyColorPolicy.resolve(negativeSunSample, directToneMap = false)
        val expectedClampedMappedSun = Env.toneMapSky(doubleArrayOf(0.0, 0.5, 1.4))
        assertTrue(directNegativeSun.sunColor.all { it.isFinite() })
        assertArrayEquals(
            floatArrayOf(
                expectedClampedMappedSun[0].toFloat(),
                expectedClampedMappedSun[1].toFloat(),
                expectedClampedMappedSun[2].toFloat(),
            ),
            directNegativeSun.sunColor,
            1e-5f,
        )
        assertArrayEquals(floatArrayOf(-0.25f, 0.5f, 1.4f), offscreenNegativeSun.sunColor, 1e-5f)

        // Selection helper picks linear vs tone-mapped without allocating.
        val lin = floatArrayOf(1.5f, 1.2f, 0.9f)
        val mapped = floatArrayOf(0.7f, 0.6f, 0.5f)
        assertSame(lin, GlesSkyColorPolicy.selectHorizonZenith(lin, mapped, directToneMap = false))
        assertSame(mapped, GlesSkyColorPolicy.selectHorizonZenith(lin, mapped, directToneMap = true))
    }

    @Test
    fun skyColorPolicyAttenuatesSceneLightAcrossHorizonTwilightHandoff() {
        val baseSample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0)
        val lightDiffuse = doubleArrayOf(0.40, 0.50, 0.80)
        val sunDiffuse = doubleArrayOf(1.0, 0.85, 0.60)

        fun stateAtSunZ(sunZ: Double): SkyState = SkyState(
            sunDirection = doubleArrayOf(1.0, 0.0, sunZ),
            moonDirection = doubleArrayOf(0.0, 0.3, 0.95),
            sunUp = sunZ >= 0.0,
            moonUp = true,
            lightDirection = if (sunZ >= 0.0) doubleArrayOf(1.0, 0.0, sunZ) else doubleArrayOf(0.0, 0.3, 0.95),
            lightDiffuse = lightDiffuse,
            sunMoonGlowFactor = 0.5,
            sunDiffuse = sunDiffuse,
            sunAmbient = baseSample.state.sunAmbient,
            moonDiffuse = lightDiffuse,
            moonAmbient = baseSample.state.moonAmbient,
        )

        // Exact horizon (sunDirection[2] == 0.0) fades directional sceneLightColor to zero
        // while keeping sunColor derived from unattenuated sunDiffuse.
        val horizonState = stateAtSunZ(0.0)
        val horizonSample = EnvSample(baseSample.sky, baseSample.water, horizonState, estimated = false)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), GlesSkyColorPolicy.resolveSceneLightColor(horizonState), 1e-6f)
        val horizonOffscreen = GlesSkyColorPolicy.resolve(horizonSample, directToneMap = false)
        val horizonDirect = GlesSkyColorPolicy.resolve(horizonSample, directToneMap = true)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), horizonOffscreen.sceneLightColor, 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), horizonDirect.sceneLightColor, 1e-6f)
        assertArrayEquals(floatArrayOf(1.0f, 0.85f, 0.60f), horizonOffscreen.sunColor, 1e-5f)
        val expectedMappedSun = Env.toneMapSky(sunDiffuse)
        assertArrayEquals(
            floatArrayOf(
                expectedMappedSun[0].toFloat(),
                expectedMappedSun[1].toFloat(),
                expectedMappedSun[2].toFloat(),
            ),
            horizonDirect.sunColor,
            1e-5f,
        )

        // Mid-twilight (|sunDirection[2]| == 0.04, half of HORIZON_TWILIGHT_BAND = 0.08) scales by 0.5f.
        for (midZ in listOf(0.04, -0.04)) {
            val midState = stateAtSunZ(midZ)
            val midSample = EnvSample(baseSample.sky, baseSample.water, midState, estimated = false)
            val expectedFactor = Env.horizonLightHandoffIntensityFactor(midZ).toFloat()
            assertEquals(0.5f, expectedFactor, 1e-6f)
            val expectedScaled = floatArrayOf(
                lightDiffuse[0].toFloat() * expectedFactor,
                lightDiffuse[1].toFloat() * expectedFactor,
                lightDiffuse[2].toFloat() * expectedFactor,
            )
            assertArrayEquals(expectedScaled, GlesSkyColorPolicy.resolveSceneLightColor(midState), 1e-6f)
            assertArrayEquals(expectedScaled, GlesSkyColorPolicy.resolve(midSample, directToneMap = false).sceneLightColor, 1e-6f)
            assertArrayEquals(expectedScaled, GlesSkyColorPolicy.resolve(midSample, directToneMap = true).sceneLightColor, 1e-6f)
        }

        // Full day and full night (|sunDirection[2]| >= 0.08) preserve lightDiffuse identically.
        val expectedIdentity = floatArrayOf(
            lightDiffuse[0].toFloat(),
            lightDiffuse[1].toFloat(),
            lightDiffuse[2].toFloat(),
        )
        for (outsideBandZ in listOf(0.08, 0.6, -0.08, -0.5)) {
            val state = stateAtSunZ(outsideBandZ)
            val sample = EnvSample(baseSample.sky, baseSample.water, state, estimated = false)
            assertArrayEquals(expectedIdentity, GlesSkyColorPolicy.resolveSceneLightColor(state), 1e-6f)
            assertArrayEquals(expectedIdentity, GlesSkyColorPolicy.resolve(sample, directToneMap = false).sceneLightColor, 1e-6f)
        }

        // Non-finite sunDirection[2] falls back to factor 1f (unattenuated finite lightDiffuse).
        for (nonFiniteZ in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val nonFiniteState = stateAtSunZ(nonFiniteZ)
            val resolved = GlesSkyColorPolicy.resolveSceneLightColor(nonFiniteState)
            assertTrue(resolved.all { it.isFinite() })
            assertArrayEquals(expectedIdentity, resolved, 1e-6f)
        }
    }

    @Test
    fun skyAndWaterSunColorSelectionAvoidsDoubleDecoding() {
        val baseSample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0)
        val sunDiffuse = doubleArrayOf(0.85, 0.65, 0.40)
        val sampleState =
            SkyState(
                sunDirection = baseSample.state.sunDirection,
                moonDirection = baseSample.state.moonDirection,
                sunUp = baseSample.state.sunUp,
                moonUp = baseSample.state.moonUp,
                lightDirection = baseSample.state.lightDirection,
                lightDiffuse = baseSample.state.lightDiffuse,
                sunMoonGlowFactor = baseSample.state.sunMoonGlowFactor,
                sunDiffuse = sunDiffuse,
                sunAmbient = baseSample.state.sunAmbient,
                moonDiffuse = baseSample.state.moonDiffuse,
                moonAmbient = baseSample.state.moonAmbient,
            )
        val sample = EnvSample(baseSample.sky, baseSample.water, sampleState, estimated = false)

        val offscreenLinear = GlesSkyColorPolicy.resolve(sample, directToneMap = false).sunColor
        val directSrgb = GlesSkyColorPolicy.resolve(sample, directToneMap = true).sunColor

        // drawSky (directToneMap = false) and drawWater (linearOutput = true) select linear sun color.
        assertSame(
            offscreenLinear,
            GlesSkyColorPolicy.selectHorizonZenith(offscreenLinear, directSrgb, directToneMap = false),
        )
        // drawSky (directToneMap = true) and drawWater (linearOutput = false) select tone-mapped sRGB sun color.
        assertSame(
            directSrgb,
            GlesSkyColorPolicy.selectHorizonZenith(offscreenLinear, directSrgb, directToneMap = true),
        )

        // In ES3 direct-to-screen water (uLinearOutput < 0.5), the shader applies srgbToLinear(uSunColor).
        // Uploading tone-mapped sRGB sunColor recovers the exact soft-clipped linear radiance
        // (1 - exp(-c * 1.2)) instead of double-decoding raw linear channels via pow(c, 2.2).
        for (i in 0..2) {
            val decodedFromSrgb = Math.pow(directSrgb[i].toDouble(), 2.2)
            val expectedLinearAfterToneMap = 1.0 - Math.exp(-sunDiffuse[i] * 1.2)
            assertEquals(expectedLinearAfterToneMap, decodedFromSrgb, 1e-4)
        }
    }

    @Test
    fun skyAndLitShadersEnforceHorizonMaskAndPostFullbrightEmissive() {
        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val skyFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY, useEs3 = useEs3).fragmentSource
            assertTrue("$label SKY must compute EEP atmosphereColor", skyFs.contains("vec3 col = atmosphereColor(d);"))
            assertTrue("$label SKY must gate sun disc on uUseSunTexture and uSunUp", skyFs.contains("if (uUseSunTexture > 0.5 && uSunUp > 0.5)"))
            assertTrue("$label SKY must gate moon disc on uUseMoonTexture and uMoonUp", skyFs.contains("if (uUseMoonTexture > 0.5 && uMoonUp > 0.5)"))
            assertTrue("$label SKY must apply moon horizon fade", skyFs.contains("fade = clamp(moonDir.z * moonDir.z * 4.0, 0.0, 1.0);"))
            val cloudsFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY_CLOUDS, useEs3 = useEs3).fragmentSource
            assertTrue("$label SKY_CLOUDS must discard below horizon", cloudsFs.contains("if (dir.z <= 0.02)"))
            assertTrue("$label SKY_CLOUDS must apply horizonFade", cloudsFs.contains("float horizonFade = smoothstep(0.02, 0.18, dir.z);"))
        }

        val litEs3Fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true).fragmentSource
        assertTrue(
            "ES3 PRIM_LIT must add emissive after the uFullbright mix",
            litEs3Fs.contains("mix(shaded, base.rgb, clamp(uFullbright, 0.0, 1.0)) + emissive"),
        )
        assertFalse(
            "ES3 PRIM_LIT must not bury emissive inside pbrLin before uFullbright mix",
            litEs3Fs.contains("envDiff + envSpec + direct + emissive"),
        )
    }

    @Test
    fun rendererContextRecoveryPerViewCameraAndStateHygieneContractsAreWired() {
        val rendererSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val envSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val postSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val texSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")

        // Guardrail: camera clip planes must remain unchanged.
        assertTrue(rendererSrc.contains("const val CAMERA_NEAR = 0.1f"))
        assertTrue(rendererSrc.contains("const val CAMERA_FAR = 1000f"))

        // Context-loss recovery and per-view camera scratch buffer.
        assertTrue(rendererSrc.contains("internal fun handleContextLost()"))
        assertTrue(rendererSrc.contains("GlesEglStatus.CONTEXT_LOST"))
        assertTrue(rendererSrc.contains("glContext.attachWindowSurfaceStatus(holder.surface,"))
        assertTrue(rendererSrc.contains("handleContextLost(holder.surface)"))
        assertTrue(rendererSrc.contains("uniformBuffers.resetAfterContextLoss()"))
        assertTrue(rendererSrc.contains("internal val viewCamPos = FloatArray(3)"))
        assertTrue(rendererSrc.contains("camPos = viewCamPos"))
        assertTrue(rendererSrc.contains("GlesDrawListPlanner.resolveProgramId(item"))

        // GL state restoration in weather, god rays, and texture uploads.
        assertTrue(envSrc.contains("GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)"))
        assertTrue(envSrc.contains("GLES20.glEnable(GLES20.GL_CULL_FACE)"))
        assertTrue(postSrc.contains("GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)"))
        assertTrue(postSrc.contains("GLES20.glEnable(GLES20.GL_CULL_FACE)"))
        assertTrue(texSrc.contains("GLES20.glActiveTexture(GLES20.GL_TEXTURE0)"))
        assertTrue(texSrc.contains("GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)"))
    }

    @Test
    fun godRaysUsesAdditiveOneBlendWithPremultipliedShaderAndRestoresState() {
        val postLines =
            loadPackage("world", "app.linkpoint.viewer.world.gles")
                .lines()
        val drawGodRaysLines =
            postLines
                .dropWhile { "fun drawGodRays(" !in it }
                .takeWhile { "fun finishAndComposite(" !in it }
        assertTrue("Expected drawGodRays method in GlesPostBloomPass.kt", drawGodRaysLines.isNotEmpty())

        val setBlendLine =
            drawGodRaysLines.indexOfFirst { "GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)" in it }
        val drawQuadLine =
            drawGodRaysLines.indexOfFirst { "drawQuad(program" in it }
        val restoreBlendLine =
            drawGodRaysLines.indexOfFirst {
                "GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)" in it
            }

        assertTrue(
            "drawGodRays must use GL_ONE, GL_ONE additive blending for premultiplied shader output",
            setBlendLine >= 0,
        )
        assertTrue(
            "drawGodRays must not multiply premultiplied RGB by GL_SRC_ALPHA a second time",
            drawGodRaysLines.none { "GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)" in it },
        )
        assertTrue(
            "drawGodRays must configure GL_ONE, GL_ONE before drawQuad(program)",
            drawQuadLine > setBlendLine,
        )
        assertTrue(
            "drawGodRays must restore GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA after drawQuad(program)",
            restoreBlendLine > drawQuadLine,
        )

        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val expectedAssign = if (useEs3) "fragColor" else "gl_FragColor"
            val godRaysFs =
                GlesShaderCatalog.shaderPair(GlesShaderProgramId.GOD_RAYS, useEs3 = useEs3).fragmentSource
            assertTrue(
                "$label GOD_RAYS must output premultiplied vec4(rayCol * intensity, intensity)",
                "$expectedAssign = vec4(rayCol * intensity, intensity);" in godRaysFs,
            )
        }
    }

    @Test
    fun thermalAndOsBatterySaverUpdatesAtConstantRefreshTriggerVsyncDownscaling() {
        val coordinator = SharedFramePacingCoordinator()
        val normalTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(
                isCharging = true,
                batteryPercent = 100,
                osPowerSaveMode = false,
                thermalThrottling = false,
            ),
        )

        // Initial sync establishes appliedDisplayTelemetry at 60 Hz.
        val first = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertTrue(first.telemetryChanged)
        assertTrue(first.vsyncDirty)
        assertEquals(60f, first.decision.targetFps, 0.01f)
        assertEquals(1, first.decision.vsyncInterval)
        assertEquals(normalTelemetry, coordinator.appliedDisplayTelemetry)

        // Unchanged telemetry with forceSync = false is a no-op fast path.
        val steady = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertFalse(steady.telemetryChanged)
        assertFalse(steady.vsyncDirty)
        assertFalse(steady.budgetTierChanged)

        // Thermal throttling at the exact same 60 Hz refresh rate with forceSync = false must downscale.
        val thermalTelemetry = normalTelemetry.copy(
            powerState = normalTelemetry.powerState.copy(thermalThrottling = true),
        )
        val thermalSync = coordinator.syncDisplayTelemetry(
            telemetry = thermalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(thermalSync.telemetryChanged)
        assertTrue(thermalSync.vsyncDirty)
        assertEquals(30f, thermalSync.decision.targetFps, 0.01f)
        assertEquals(2, thermalSync.decision.vsyncInterval)
        assertEquals(thermalTelemetry, coordinator.appliedDisplayTelemetry)

        // Returning to normal thermal state at constant 60 Hz restores full refresh rate.
        val recoveredSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(recoveredSync.telemetryChanged)
        assertTrue(recoveredSync.vsyncDirty)
        assertEquals(60f, recoveredSync.decision.targetFps, 0.01f)
        assertEquals(1, recoveredSync.decision.vsyncInterval)
        assertEquals(normalTelemetry, coordinator.appliedDisplayTelemetry)

        // OS Battery Saver at constant 60 Hz with forceSync = false must also downscale immediately.
        val batterySaverTelemetry = normalTelemetry.copy(
            powerState = normalTelemetry.powerState.copy(osPowerSaveMode = true),
        )
        val batterySaverSync = coordinator.syncDisplayTelemetry(
            telemetry = batterySaverTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(batterySaverSync.telemetryChanged)
        assertTrue(batterySaverSync.vsyncDirty)
        assertEquals(30f, batterySaverSync.decision.targetFps, 0.01f)
        assertEquals(2, batterySaverSync.decision.vsyncInterval)
        assertEquals(batterySaverTelemetry, coordinator.appliedDisplayTelemetry)

        // Explicit forceSync = true (e.g. reattaching an already-valid Surface) still re-applies frame rate.
        val dirtyReapply = coordinator.syncDisplayTelemetry(
            telemetry = batterySaverTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertFalse(dirtyReapply.telemetryChanged)
        assertTrue(dirtyReapply.vsyncDirty)
        assertEquals(30f, dirtyReapply.decision.targetFps, 0.01f)
        assertEquals(2, dirtyReapply.decision.vsyncInterval)
    }

    @Test
    fun surfaceReattachRemovesPriorCallbackDeduplicatesAndRejectsStaleCallbacks() {
        class FakeHolder(val name: String) {
            var callbackCount: Int = 0
        }
        class FakeSurfaceView(val holder: FakeHolder)

        val holderA = FakeHolder("A")
        val holderB = FakeHolder("B")
        val viewA = FakeSurfaceView(holderA)
        val viewB = FakeSurfaceView(holderB)

        var attached: FakeSurfaceView? = null
        var replaceCount = 0
        var activeEglSurfaceAttached = false
        val events = mutableListOf<String>()

        fun attachView(sv: FakeSurfaceView) {
            SurfaceCallbackPolicy.attach(
                previousSurface = attached,
                newSurface = sv,
                holderOf = { it.holder },
                removeCallback = { h ->
                    if (h.callbackCount > 0) h.callbackCount--
                    events += "remove:${h.name}"
                },
                addCallback = { h ->
                    h.callbackCount++
                    events += "add:${h.name}:attached=${attached?.holder?.name}"
                },
                onReplaceSurface = {
                    replaceCount++
                    activeEglSurfaceAttached = false
                    events += "replace"
                },
                onAttachSurface = { next ->
                    attached = next
                    events += "attach:${next.holder.name}"
                },
            )
        }

        // First attach registers callback once on viewA without running replacement cleanup.
        attachView(viewA)
        assertSame(viewA, attached)
        assertEquals(0, replaceCount)
        assertEquals(1, holderA.callbackCount)

        // Repeated attach with the same view does not trigger replacement or duplicate callbacks.
        attachView(viewA)
        assertEquals(0, replaceCount)
        assertEquals(1, holderA.callbackCount)

        // Active holder's surfaceCreated attaches EGL surface.
        assertTrue(SurfaceCallbackPolicy.shouldHandleCallback(destroyed = false, callbackHolder = holderA, attachedHolder = attached?.holder))
        activeEglSurfaceAttached = true

        // Reattaching to viewB removes callback from holderA, detaches prior surface, sets attached=viewB, then adds callback on holderB.
        events.clear()
        attachView(viewB)
        assertSame(viewB, attached)
        assertEquals(1, replaceCount)
        assertEquals(0, holderA.callbackCount)
        assertEquals(1, holderB.callbackCount)
        assertFalse(activeEglSurfaceAttached)
        assertEquals(
            listOf("remove:A", "replace", "attach:B", "remove:B", "add:B:attached=B"),
            events,
        )

        // New holderB creates its EGL surface.
        assertTrue(SurfaceCallbackPolicy.shouldHandleCallback(destroyed = false, callbackHolder = holderB, attachedHolder = attached?.holder))
        activeEglSurfaceAttached = true

        // Late surfaceCreated / surfaceChanged / surfaceDestroyed from stale holderA must be ignored, leaving holderB's surface attached.
        assertFalse(SurfaceCallbackPolicy.shouldHandleCallback(destroyed = false, callbackHolder = holderA, attachedHolder = attached?.holder))
        if (SurfaceCallbackPolicy.shouldHandleCallback(destroyed = false, callbackHolder = holderA, attachedHolder = attached?.holder)) {
            activeEglSurfaceAttached = false
        }
        assertTrue(activeEglSurfaceAttached)

        // After destroy(), even callbacks for the active holderB are rejected.
        assertFalse(SurfaceCallbackPolicy.shouldHandleCallback(destroyed = true, callbackHolder = holderB, attachedHolder = attached?.holder))
    }

    @Test
    fun shadowDepthProbeDrainsStaleGlErrorsBefore24BitAllocation() {
        val glNoError = 0
        val glInvalidEnum = 0x0500
        val glInvalidOperation = 0x0502
        val errorQueue = ArrayDeque(listOf(glInvalidEnum, glInvalidOperation))
        val events = mutableListOf<String>()

        val ok = allocateShadowDepthTextureWithFallback(
            glNoError = glNoError,
            getError = {
                val err = if (errorQueue.isEmpty()) glNoError else errorQueue.removeFirst()
                events += "getError:$err"
                err
            },
            allocate24Bit = {
                events += "alloc24"
            },
            allocate16Bit = {
                events += "alloc16"
            },
        )

        assertTrue(ok)
        assertEquals(
            listOf(
                "getError:$glInvalidEnum",
                "getError:$glInvalidOperation",
                "getError:$glNoError",
                "alloc24",
                "getError:$glNoError",
            ),
            events,
        )
    }

    @Test
    fun shadowDepthProbeFallsBackTo16BitWhen24BitAllocationFails() {
        val glNoError = 0
        val glInvalidEnum = 0x0500
        val errorQueue = ArrayDeque<Int>()
        val events = mutableListOf<String>()

        val ok = allocateShadowDepthTextureWithFallback(
            glNoError = glNoError,
            getError = {
                val err = if (errorQueue.isEmpty()) glNoError else errorQueue.removeFirst()
                events += "getError:$err"
                err
            },
            allocate24Bit = {
                events += "alloc24"
                errorQueue.addLast(glInvalidEnum)
            },
            allocate16Bit = {
                events += "alloc16"
            },
        )

        assertTrue(ok)
        assertEquals(
            listOf(
                "getError:$glNoError",
                "alloc24",
                "getError:$glInvalidEnum",
                "alloc16",
                "getError:$glNoError",
            ),
            events,
        )
    }

    @Test
    fun shadowDepthProbeReturnsFalseWhenBoth24BitAnd16BitFail() {
        val glNoError = 0
        val glOutOfMemory = 0x0505
        val errorQueue = ArrayDeque<Int>()
        var alloc24Calls = 0
        var alloc16Calls = 0

        val ok = allocateShadowDepthTextureWithFallback(
            glNoError = glNoError,
            getError = {
                if (errorQueue.isEmpty()) glNoError else errorQueue.removeFirst()
            },
            allocate24Bit = {
                alloc24Calls++
                errorQueue.addLast(glOutOfMemory)
            },
            allocate16Bit = {
                alloc16Calls++
                errorQueue.addLast(glOutOfMemory)
            },
        )

        assertFalse(ok)
        assertEquals(1, alloc24Calls)
        assertEquals(1, alloc16Calls)
    }

    @Test
    fun shadowDepthProbeBoundsDrainLoopWhenGlGetErrorStaysNonZero() {
        val glNoError = 0
        val glContextLost = 0x0507
        var getErrorCalls = 0
        var alloc24Calls = 0
        var alloc16Calls = 0

        val ok = allocateShadowDepthTextureWithFallback(
            glNoError = glNoError,
            getError = {
                getErrorCalls++
                glContextLost
            },
            allocate24Bit = { alloc24Calls++ },
            allocate16Bit = { alloc16Calls++ },
        )

        assertFalse(ok)
        assertEquals(MAX_GL_ERROR_DRAIN_ITERATIONS + 2, getErrorCalls)
        assertEquals(1, alloc24Calls)
        assertEquals(1, alloc16Calls)
    }

    @Test
    fun postBloomFinishAndCompositeResetsUDofBeforePass4AndUnbindsTextureUnitsOnExit() {
        val sceneColorTexId = 101
        val sceneDepthTexId = 102
        val bloomFboIds = intArrayOf(201, 203, 205, 207)
        val bloomTexIds = intArrayOf(202, 204, 206, 208)
        val bloomWidths = intArrayOf(320, 160, 80, 40)
        val bloomHeights = intArrayOf(180, 90, 45, 22)
        val dofFboAId = 301
        val dofTexAId = 302
        val dofFboBId = 303
        val dofTexBId = 304

        val fboColorAttachments =
            mapOf(
                bloomFboIds[0] to bloomTexIds[0],
                bloomFboIds[1] to bloomTexIds[1],
                bloomFboIds[2] to bloomTexIds[2],
                bloomFboIds[3] to bloomTexIds[3],
                dofFboAId to dofTexAId,
                dofFboBId to dofTexBId,
            )

        val locScene = 10
        val locBloom = 11
        val locDepth = 12
        val locDof = 13
        val locFlare = 14
        val locMode = 15
        val locToneMapper = 16

        val postProgram =
            GlesProgram(
                id = GlesShaderProgramId.POST_BLOOM,
                handle = 42,
                glslVersionLabel = "300 es",
                maxBones = 0,
            )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(postProgram)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        for ((name, loc) in mapOf(
            "uSceneTex" to locScene,
            "uBloomTex" to locBloom,
            "uDepthTex" to locDepth,
            "uDofTex" to locDof,
            "uFlareTex" to locFlare,
            "uPassMode" to locMode,
            "uToneMapper" to locToneMapper,
        )) {
            check(putMethod.invoke(uniformCache, name, loc) == null)
        }

        // Simulated GL state across frames (no ES 3.0 lit prims rebinding GL_TEXTURE3/4 between frames).
        var boundFbo = 0
        var activeTexture = GLES20.GL_TEXTURE0
        val boundTextures = IntArray(5)
        val uniformInts = HashMap<Int, Int>()
        val pass4Snapshots = mutableListOf<Pair<Int, Int>>()
        var drawCount = 0

        val pass =
            GlesPostBloomPass(
                isEs3 = true,
                glBindFramebuffer = { target, framebuffer ->
                    if (target == GLES20.GL_FRAMEBUFFER) {
                        boundFbo = framebuffer
                    }
                },
                glViewport = { _, _, _, _ -> },
                glActiveTexture = { texture ->
                    activeTexture = texture
                },
                glBindTexture = { target, texture ->
                    if (target == GLES20.GL_TEXTURE_2D) {
                        val unit = activeTexture - GLES20.GL_TEXTURE0
                        if (unit in boundTextures.indices) {
                            boundTextures[unit] = texture
                        }
                    }
                },
                glUniform1i = { location, value ->
                    uniformInts[location] = value
                },
                glDrawArrays = { _, _, _ ->
                    drawCount++
                    val attachedTex = fboColorAttachments[boundFbo]
                    if (attachedTex != null) {
                        for ((samplerName, loc) in listOf(
                            "uSceneTex" to locScene,
                            "uBloomTex" to locBloom,
                            "uDepthTex" to locDepth,
                            "uDofTex" to locDof,
                            "uFlareTex" to locFlare,
                        )) {
                            val unit = uniformInts[loc] ?: 0
                            val sampledTex = boundTextures.getOrElse(unit) { 0 }
                            assertFalse(
                                "Feedback loop on FBO $boundFbo (attachment $attachedTex): " +
                                    "$samplerName points to GL_TEXTURE$unit which binds $sampledTex",
                                sampledTex == attachedTex,
                            )
                        }
                    }
                    if (uniformInts[locMode] == 4) {
                        val dofUnit = uniformInts[locDof] ?: -1
                        pass4Snapshots += boundFbo to dofUnit
                    }
                },
            )

        fun setPassField(
            name: String,
            value: Any,
        ) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }

        setPassField("quadVbo", 7)
        setPassField("fboWidth", 640)
        setPassField("fboHeight", 360)
        setPassField("sceneFbo", 100)
        setPassField("sceneColorTex", sceneColorTexId)
        setPassField("sceneDepthTex", sceneDepthTexId)
        setPassField("depthTexAllocated", true)
        setPassField("bloomFbosAllocated", true)
        setPassField("bloomFbos", bloomFboIds)
        setPassField("bloomTextures", bloomTexIds)
        setPassField("bloomWidths", bloomWidths)
        setPassField("bloomHeights", bloomHeights)
        setPassField("bloomLevelCount", bloomFboIds.size)
        setPassField("dofFboA", dofFboAId)
        setPassField("dofTexA", dofTexAId)
        setPassField("dofFboB", dofFboBId)
        setPassField("dofTexB", dofTexBId)
        setPassField("activeColorTarget", GlesOffscreenFormatPolicy.SPEC_RGBA16F)

        val envSample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0)
        val cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f))
        val bloomFrame =
            AuroraAtmosphere.evaluate(
                sample = envSample,
                cameraPose = cameraPose,
                aspectRatio = 16f / 9f,
                waterHeight = 20f,
                timeSeconds = 1.0f,
                glowEnabled = true,
            )
        val noBloomFrame =
            AuroraAtmosphere.evaluate(
                sample = envSample,
                cameraPose = cameraPose,
                aspectRatio = 16f / 9f,
                waterHeight = 20f,
                timeSeconds = 1.0f,
                glowEnabled = false,
            )
        val dofGrade =
            CinematicLook.resolve(
                CinematicLookSettings.DEFAULT.copy(
                    dofEnabled = true,
                    dofApertureFStop = 2.8f,
                    bloomLensFlare = true,
                ),
            )
        val noDofGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT.copy(dofEnabled = false))

        // Frame 1: Pre-seed stale GL_TEXTURE3 = dofTexB, GL_TEXTURE4 = bloomTexIds[3] (lowest mip).
        // Pass 4 and Dual-Kawase pyramid must redirect uDof/uFlare away before drawing.
        boundTextures[3] = dofTexBId
        boundTextures[4] = bloomTexIds[3]
        uniformInts[locDof] = 3
        uniformInts[locFlare] = 4
        setPassField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = bloomFrame,
            grade = dofGrade,
        )
        assertEquals(listOf(dofFboBId to 0), pass4Snapshots)
        assertEquals(GLES20.GL_TEXTURE0, activeTexture)
        assertEquals(0, boundTextures[1])
        assertEquals(0, boundTextures[2])
        assertEquals(0, boundTextures[3])
        assertEquals(0, boundTextures[4])

        // Frame 2: runBloom = false, dofActive = true, with stale uDof = 3 and GL_TEXTURE3 = dofTexB.
        // Resetting uDof outside `if (runBloom)` must still prevent a feedback loop in Pass 4.
        pass4Snapshots.clear()
        boundTextures[3] = dofTexBId
        uniformInts[locDof] = 3
        setPassField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = noBloomFrame,
            grade = dofGrade,
        )
        assertEquals(listOf(dofFboBId to 0), pass4Snapshots)
        assertEquals(GLES20.GL_TEXTURE0, activeTexture)
        assertEquals(0, boundTextures[1])
        assertEquals(0, boundTextures[2])
        assertEquals(0, boundTextures[3])
        assertEquals(0, boundTextures[4])

        // Frame 3: dofActive = false. Pass 2 binds sceneColorTex to GL_TEXTURE1..4; exit cleanup unbinds them.
        setPassField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 1920,
            frame = noBloomFrame,
            grade = noDofGrade,
        )
        assertTrue("Expected draw calls across all frames", drawCount >= 14)
        assertEquals(GLES20.GL_TEXTURE0, activeTexture)
        assertEquals(0, boundTextures[1])
        assertEquals(0, boundTextures[2])
        assertEquals(0, boundTextures[3])
        assertEquals(0, boundTextures[4])
    }
}

@RunWith(RobolectricTestRunner::class)
class GlesWorldRendererTeardownHygieneTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun destroyRunsNoGlTeardownWhenMakeCurrentFails() {
        val stubHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val manualExecutor = object : AbstractExecutorService() {
            private val queue = ArrayDeque<Runnable>()
            private var terminated = false

            override fun execute(command: Runnable) {
                if (!terminated) queue.addLast(command)
            }

            override fun shutdown() {
                terminated = true
            }

            override fun shutdownNow(): MutableList<Runnable> {
                terminated = true
                val remaining = queue.toMutableList()
                queue.clear()
                return remaining
            }

            override fun isShutdown(): Boolean = terminated

            override fun isTerminated(): Boolean = terminated

            override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = terminated
        }
        val deletedSkyIblTextures = mutableListOf<Int>()
        val fakeSkyIblGlOps = object : GlesSkyIblGlOps {
            private var nextId = 1

            override fun genTexture(): Int = nextId++

            override fun deleteTextures(count: Int, ids: IntArray) {
                for (i in 0 until count) deletedSkyIblTextures += ids[i]
            }

            override fun activeTexture(texture: Int) = Unit

            override fun bindTexture(target: Int, texture: Int) = Unit

            override fun texParameteri(target: Int, pname: Int, param: Int) = Unit

            override fun pixelStorei(pname: Int, param: Int) = Unit

            override fun texImage2D(
                target: Int,
                level: Int,
                internalFormat: Int,
                width: Int,
                height: Int,
                border: Int,
                format: Int,
                type: Int,
                pixels: ByteBuffer?,
            ) = Unit

            override fun getError(): Int = GLES20.GL_NO_ERROR

            override fun uniform1i(location: Int, value: Int) = Unit

            override fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int) = Unit

            override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) = Unit
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val prevNoDisplay = EGL14.EGL_NO_DISPLAY
        val prevNoContext = EGL14.EGL_NO_CONTEXT
        val prevNoSurface = EGL14.EGL_NO_SURFACE
        try {
            if (EGL14.EGL_NO_DISPLAY == null) {
                val ctor = EGLDisplay::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_DISPLAY = ctor.newInstance(0L)
            }
            if (EGL14.EGL_NO_CONTEXT == null) {
                val ctor = EGLContext::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_CONTEXT = ctor.newInstance(0L)
            }
            if (EGL14.EGL_NO_SURFACE == null) {
                val ctor = EGLSurface::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_SURFACE = ctor.newInstance(0L)
            }
            val session = ViewerSession(stubHttp, scope)
            val meshes = MeshFetcher(stubHttp, scope, { null })
            val textureFetcher = TextureFetcher(stubHttp, scope, { null })
            val sculpts = SculptFetcher(stubHttp, scope, { null })
            val budgetProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * 1024L * 1024L,
                totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
                isLowRamDevice = false,
            )
            val renderer = GlesWorldRenderer(
                context = ApplicationProvider.getApplicationContext(),
                session = session,
                meshes = meshes,
                textureFetcher = textureFetcher,
                sculpts = sculpts,
                sharedPool = sharedPool,
                memoryBudgetProfile = budgetProfile,
            )

            fun rendererField(name: String) = GlesWorldRenderer::class.java.getDeclaredField(name).apply {
                isAccessible = true
            }

            val skyIblManager = GlesSkyIblManager(
                workerExecutor = null,
                cubemapSize = 16,
                glOps = fakeSkyIblGlOps,
                executorFactory = { manualExecutor },
            )
            skyIblManager.initGlResources()
            val envSample = EnvSample(
                sky = Env.DEFAULT_SKY,
                water = Env.DEFAULT_WATER,
                state = Env.skyState(Env.DEFAULT_SKY),
                estimated = false,
            )
            skyIblManager.syncEnvironment(
                sample = envSample,
                ambient = floatArrayOf(0.25f, 0.25f, 0.25f),
                dynamicEnabled = true,
                allowRebuild = true,
            )
            assertTrue("Sky IBL ownedExecutor should be active before destroy()", skyIblManager.hasActiveWorkerExecutor)
            assertFalse(manualExecutor.isShutdown)

            val deletedTextureCacheIds = mutableListOf<Int>()
            val textureCache = GlesTextureCache(
                fetcher = textureFetcher,
                isEs3 = true,
                sharedPool = sharedPool,
                uploadOverride = { _, data ->
                    GlesTexture(
                        glId = 1,
                        hasAlpha = data.hasAlpha,
                        width = data.width,
                        height = data.height,
                        isFullyTransparent = data.isFullyTransparent,
                        isPreviewMip = data.isPreviewMip,
                        targetMaxDimension = data.targetMaxDimension,
                    )
                },
                deleteOverride = { glId -> deletedTextureCacheIds += glId },
            )
            textureCache.collectActiveTextureIds = { setOf(UUID.randomUUID()) }
            textureCache.onBeforeDestroyTexture = { _, _, _ -> }

            val legacyBumpCache = rendererField("legacyBumpCache").get(renderer) as GlesLegacyBumpCache
            legacyBumpCache.onBeforeDestroyTexture = { _ -> }

            @Suppress("UNCHECKED_CAST")
            val pendingRiggedAttachmentOwners =
                rendererField("pendingRiggedAttachmentOwners").get(renderer) as MutableSet<Long>
            val _ = pendingRiggedAttachmentOwners.add(42L)

            rendererField("skyIblManager").set(renderer, skyIblManager)
            rendererField("textures").set(renderer, textureCache)
            rendererField("postBloomPass").set(renderer, GlesPostBloomPass(isEs3 = true))
            rendererField("glInitialized").set(renderer, true)

            assertNotNull(textureCache.collectActiveTextureIds)
            assertNotNull(textureCache.onBeforeDestroyTexture)
            assertNotNull(legacyBumpCache.onBeforeDestroyTexture)

            // glContext is uninitialized, so makeCurrentOffscreen() and makeCurrentWindow() both return false.
            renderer.destroy()

            assertTrue(
                "destroy() on context loss must shut down GlesSkyIblManager's ownedExecutor",
                manualExecutor.isShutdown,
            )
            assertFalse(skyIblManager.hasActiveWorkerExecutor)
            assertTrue(
                "destroy() on context loss must not call glDeleteTextures on skyIblManager",
                deletedSkyIblTextures.isEmpty(),
            )
            assertTrue(
                "destroy() on context loss must not call glDeleteTextures on textureCache",
                deletedTextureCacheIds.isEmpty(),
            )
            assertNull("skyIblManager reference must be cleared", rendererField("skyIblManager").get(renderer))
            assertNull("textures reference must be cleared", rendererField("textures").get(renderer))
            assertNull("postBloomPass reference must be cleared", rendererField("postBloomPass").get(renderer))
            assertNull("collectActiveTextureIds callback must be cleared", textureCache.collectActiveTextureIds)
            assertNull("onBeforeDestroyTexture callback must be cleared", textureCache.onBeforeDestroyTexture)
            assertNull("legacyBumpCache callback must be cleared", legacyBumpCache.onBeforeDestroyTexture)
            assertFalse("glInitialized must be reset to false", rendererField("glInitialized").getBoolean(renderer))
            assertTrue("pendingRiggedAttachmentOwners must be cleared", pendingRiggedAttachmentOwners.isEmpty())

            // Repeated destroy() must be an idempotent no-op.
            renderer.destroy()
            assertTrue(deletedSkyIblTextures.isEmpty())
            assertTrue(deletedTextureCacheIds.isEmpty())
        } finally {
            EGL14.EGL_NO_DISPLAY = prevNoDisplay
            EGL14.EGL_NO_CONTEXT = prevNoContext
            EGL14.EGL_NO_SURFACE = prevNoSurface
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun glesSyncVSyncAndDrainPendingDeviceTierPropagateWorkerConcurrencyToSharedPool() {
        val stubHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val prevNoDisplay = EGL14.EGL_NO_DISPLAY
        val prevNoContext = EGL14.EGL_NO_CONTEXT
        val prevNoSurface = EGL14.EGL_NO_SURFACE
        var renderer: GlesWorldRenderer? = null
        try {
            if (EGL14.EGL_NO_DISPLAY == null) {
                val ctor = EGLDisplay::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_DISPLAY = ctor.newInstance(0L)
            }
            if (EGL14.EGL_NO_CONTEXT == null) {
                val ctor = EGLContext::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_CONTEXT = ctor.newInstance(0L)
            }
            if (EGL14.EGL_NO_SURFACE == null) {
                val ctor = EGLSurface::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_SURFACE = ctor.newInstance(0L)
            }
            val session = ViewerSession(stubHttp, scope)
            val meshes = MeshFetcher(stubHttp, scope, { null })
            val textureFetcher = TextureFetcher(stubHttp, scope, { null })
            val sculpts = SculptFetcher(stubHttp, scope, { null })
            val highEndBudget = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * 1024L * 1024L,
                totalDeviceRamBytes = 12L * 1024L * 1024L * 1024L,
                isLowRamDevice = false,
                deviceTier = DeviceTier.HIGH_END,
            )
            val activeRenderer = GlesWorldRenderer(
                context = ApplicationProvider.getApplicationContext(),
                session = session,
                meshes = meshes,
                textureFetcher = textureFetcher,
                sculpts = sculpts,
                sharedPool = sharedPool,
                memoryBudgetProfile = highEndBudget,
                deviceTier = DeviceTier.HIGH_END,
            )
            renderer = activeRenderer
            val expectedHighEnd = SharedFramePacingCoordinator.workerCountForDeviceTier(DeviceTier.HIGH_END)
            activeRenderer.syncVSyncAndDisplayInfo()
            assertEquals(expectedHighEnd, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(expectedHighEnd, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // Enabling Battery Saver clamps sharedPool workers to 1 and survives applyBudgetProfile.
            activeRenderer.batterySaverEnabled = true
            activeRenderer.syncVSyncAndDisplayInfo()
            assertEquals(1, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(1, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            sharedPool.applyBudgetProfile(highEndBudget)
            assertEquals(1, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(1, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // Disabling Battery Saver restores HIGH_END worker concurrency.
            activeRenderer.batterySaverEnabled = false
            activeRenderer.syncVSyncAndDisplayInfo()
            assertEquals(expectedHighEnd, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(expectedHighEnd, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // Runtime DeviceTier downgrade via drainPendingDeviceTier shrinks sharedPool workers to 1.
            activeRenderer.updateDeviceTier(DeviceTier.CONSTRAINED)
            activeRenderer.drainPendingDeviceTier()
            assertEquals(1, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(1, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)
        } finally {
            renderer?.destroy()
            EGL14.EGL_NO_DISPLAY = prevNoDisplay
            EGL14.EGL_NO_CONTEXT = prevNoContext
            EGL14.EGL_NO_SURFACE = prevNoSurface
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun es2BindBucketItemMaterialUploadsBaseKhrForNullNonNullAndSkipsNegativeLocations() {
        val stubHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val prevNoDisplay = EGL14.EGL_NO_DISPLAY
        val prevNoContext = EGL14.EGL_NO_CONTEXT
        val prevNoSurface = EGL14.EGL_NO_SURFACE
        var renderer: GlesWorldRenderer? = null
        try {
            if (EGL14.EGL_NO_DISPLAY == null) {
                val ctor = EGLDisplay::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_DISPLAY = ctor.newInstance(0L)
            }
            if (EGL14.EGL_NO_CONTEXT == null) {
                val ctor = EGLContext::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_CONTEXT = ctor.newInstance(0L)
            }
            if (EGL14.EGL_NO_SURFACE == null) {
                val ctor = EGLSurface::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                EGL14.EGL_NO_SURFACE = ctor.newInstance(0L)
            }
            val session = ViewerSession(stubHttp, scope)
            val meshes = MeshFetcher(stubHttp, scope, { null })
            val textureFetcher = TextureFetcher(stubHttp, scope, { null })
            val sculpts = SculptFetcher(stubHttp, scope, { null })
            val activeRenderer = GlesWorldRenderer(
                context = ApplicationProvider.getApplicationContext(),
                session = session,
                meshes = meshes,
                textureFetcher = textureFetcher,
                sculpts = sculpts,
                sharedPool = sharedPool,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            renderer = activeRenderer
            val textureCache = GlesTextureCache(
                fetcher = textureFetcher,
                isEs3 = false,
                uploadOverride = { _, data ->
                    GlesTexture(
                        glId = 1,
                        width = data.width,
                        height = data.height,
                        hasAlpha = data.hasAlpha,
                        isFullyTransparent = data.isFullyTransparent,
                        isPreviewMip = data.isPreviewMip,
                        targetMaxDimension = data.targetMaxDimension,
                    )
                },
                deleteOverride = { _ -> },
            )
            val dummyMesh = GlesMeshBuffer(
                vbo = 1,
                ibo = 2,
                indexCount = 3,
                indexType = GLES20.GL_UNSIGNED_SHORT,
                vertexCount = 3,
                faceIndex = 0,
                isRigged = false,
                boundsCenter = Vec3(0f, 0f, 0f),
                boundsHalfExtents = Vec3(1f, 1f, 1f),
            )
            val es2LitProg = GlesProgram(
                id = GlesShaderProgramId.PRIM_LIT,
                handle = 0,
                glslVersionLabel = "glsl_100",
                maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2,
                usesFrameUbo = false,
                usesBoneUbo = false,
            ).apply {
                resolveDrawLocations(
                    uniformLookup = { name ->
                        when (name) {
                            "uKhrBaseXform" -> 11
                            "uKhrBaseRot" -> 12
                            "uKhrNormalXform" -> 21
                            "uKhrNormalRot" -> 22
                            else -> -1
                        }
                    },
                    attribLookup = { -1 },
                )
            }
            val es2UnlitProg = GlesProgram(
                id = GlesShaderProgramId.PRIM_UNLIT,
                handle = 0,
                glslVersionLabel = "glsl_100",
                maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2,
                usesFrameUbo = false,
                usesBoneUbo = false,
            ).apply {
                resolveDrawLocations(
                    uniformLookup = { -1 },
                    attribLookup = { -1 },
                )
            }

            // 1. ES 2.0 lit item with null baseKhr must upload identity KHR_SLOT_BASE (0, 0, 1, 1) / rot 0,
            //    while ES 3.0-only KHR_SLOT_NORMAL remains untouched.
            activeRenderer.drawShadowState.beginPass()
            val nullKhrItem = GlesDrawItem(
                localId = 1L,
                mesh = dummyMesh,
                modelMatrix = FloatArray(16),
                textureGlId = 1,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 1f,
                baseKhr = null,
            )
            activeRenderer.bindBucketItemMaterial(
                prog = es2LitProg,
                item = nullKhrItem,
                isEs3 = false,
                isLitProg = true,
                tex = textureCache,
                uploadModel = false,
            )
            assertFalse(
                "ES 2.0 bindBucketItemMaterial must upload identity uKhrBaseXform for null baseKhr",
                activeRenderer.drawShadowState.shouldUploadKhrXform(
                    GlesDrawShadowState.KHR_SLOT_BASE,
                    11,
                    0f,
                    0f,
                    1f,
                    1f,
                ),
            )
            assertFalse(
                "ES 2.0 bindBucketItemMaterial must upload identity uKhrBaseRot for null baseKhr",
                activeRenderer.drawShadowState.shouldUploadKhrRot(
                    GlesDrawShadowState.KHR_SLOT_BASE,
                    12,
                    0f,
                ),
            )
            assertTrue(
                "ES 2.0 bindBucketItemMaterial must not upload ES 3.0-only KHR_SLOT_NORMAL",
                activeRenderer.drawShadowState.shouldUploadKhrXform(
                    GlesDrawShadowState.KHR_SLOT_NORMAL,
                    21,
                    0f,
                    0f,
                    1f,
                    1f,
                ),
            )

            // 2. ES 2.0 lit item with non-null baseKhr must upload its transform & rotation.
            val customKhr = TextureTransform(
                offsetU = 0.25f,
                offsetV = -0.5f,
                scaleU = 2f,
                scaleV = 3f,
                rotation = 0.75f,
            )
            val customKhrItem = nullKhrItem.copy(localId = 2L, baseKhr = customKhr)
            activeRenderer.bindBucketItemMaterial(
                prog = es2LitProg,
                item = customKhrItem,
                isEs3 = false,
                isLitProg = true,
                tex = textureCache,
                uploadModel = false,
            )
            assertFalse(
                "ES 2.0 bindBucketItemMaterial must upload custom uKhrBaseXform",
                activeRenderer.drawShadowState.shouldUploadKhrXform(
                    GlesDrawShadowState.KHR_SLOT_BASE,
                    11,
                    0.25f,
                    -0.5f,
                    2f,
                    3f,
                ),
            )
            assertFalse(
                "ES 2.0 bindBucketItemMaterial must upload custom uKhrBaseRot",
                activeRenderer.drawShadowState.shouldUploadKhrRot(
                    GlesDrawShadowState.KHR_SLOT_BASE,
                    12,
                    0.75f,
                ),
            )

            // 3. Program switch resets cached KHR_SLOT_BASE, and unlit program with -1 locations
            //    skips GL calls without mutating shadow state.
            activeRenderer.drawShadowState.reset()
            activeRenderer.bindBucketItemMaterial(
                prog = es2UnlitProg,
                item = customKhrItem,
                isEs3 = false,
                isLitProg = false,
                tex = textureCache,
                uploadModel = false,
            )
            assertTrue(
                "Negative uKhrBaseXformLoc must skip upload without poisoning shadow state",
                activeRenderer.drawShadowState.shouldUploadKhrXform(
                    GlesDrawShadowState.KHR_SLOT_BASE,
                    11,
                    0.25f,
                    -0.5f,
                    2f,
                    3f,
                ),
            )
            assertTrue(
                "Negative uKhrBaseRotLoc must skip upload without poisoning shadow state",
                activeRenderer.drawShadowState.shouldUploadKhrRot(
                    GlesDrawShadowState.KHR_SLOT_BASE,
                    12,
                    0.75f,
                ),
            )
        } finally {
            renderer?.destroy()
            EGL14.EGL_NO_DISPLAY = prevNoDisplay
            EGL14.EGL_NO_CONTEXT = prevNoContext
            EGL14.EGL_NO_SURFACE = prevNoSurface
            sharedPool.shutdown()
            scope.cancel()
        }
    }
}

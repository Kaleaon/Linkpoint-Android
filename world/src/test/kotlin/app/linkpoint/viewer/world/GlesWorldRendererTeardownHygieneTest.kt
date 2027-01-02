package app.linkpoint.viewer.world

import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesLegacyBumpCache
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkyIblGlOps
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.bindBucketItemMaterial
import app.linkpoint.viewer.world.gles.syncVSyncAndDisplayInfo
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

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

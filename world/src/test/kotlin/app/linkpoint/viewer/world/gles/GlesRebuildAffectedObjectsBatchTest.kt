package app.linkpoint.viewer.world.gles

import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.AvatarLoadingSilhouetteMode
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Unit tests for [GlesWorldRenderer.rebuildAffectedObjects] batching behavior, including
 * `extraAttachments` collection on avatar reveal transitions and early abort when
 * `retainedDrawCache.isDirty` becomes true.
 */
@RunWith(RobolectricTestRunner::class)
class GlesRebuildAffectedObjectsBatchTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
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

    private fun ensureEglNoSurface() {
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
    }

    private fun createRenderer(
        scope: CoroutineScope,
        sharedPool: SharedRenderResourcePool,
    ): GlesWorldRenderer {
        ensureEglNoSurface()
        val session = ViewerSession(stubHttp, scope)
        val meshes = MeshFetcher(stubHttp, scope, { null })
        val textureFetcher = TextureFetcher(stubHttp, scope, { null })
        val sculpts = SculptFetcher(stubHttp, scope, { null })
        val materialFetcher = MaterialFetcher(stubHttp, scope, { null })
        val budgetProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
        )
        return GlesWorldRenderer(
            context = ApplicationProvider.getApplicationContext(),
            session = session,
            meshes = meshes,
            textureFetcher = textureFetcher,
            sculpts = sculpts,
            materialFetcher = materialFetcher,
            sharedPool = sharedPool,
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = budgetProfile,
        )
    }

    private fun fakeDrawnObject(
        localId: Long,
        isRiggedAttachment: Boolean = false,
        ownerAvatarLocalId: Long = 0L,
    ): GlesDrawnObject = GlesDrawnObject(
        localId = localId,
        signature = localId.toInt(),
        faces = listOf(
            GlesMeshBuffer(
                vbo = 1,
                ibo = 2,
                indexCount = 36,
                indexType = 0x1403,
                vertexCount = 24,
                faceIndex = 0,
                isRigged = isRiggedAttachment,
                boundsCenter = Vec3.ZERO,
                boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            ),
        ),
        apps = listOf(
            FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
        ),
        ownsFaces = false,
        isRiggedAttachment = isRiggedAttachment,
        ownerAvatarLocalId = ownerAvatarLocalId,
    )

    private fun primObj(
        localId: Long,
        pcode: Int = PCode.PRIM,
        parentId: Long = 0L,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        pcode = pcode,
        parentId = parentId,
        position = Vec3(128f, 128f, 25f),
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1.8f),
        params = PrimParams(),
        textures = null,
    )

    @Test
    fun rebuildAffectedObjectsCommitsOnceWithExtraAttachmentsAndOccludedRemovals() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool)
        val texCache = GlesTextureCache(
            fetcher = renderer.textureFetcher,
            isEs3 = true,
            sharedPool = sharedPool,
        )
        try {
            val avatarId = 500L
            val attachmentId = 501L
            val occludedId = 502L
            val avatarObj = primObj(localId = avatarId, pcode = PCode.AVATAR)
            val attachmentObj = primObj(localId = attachmentId, pcode = PCode.PRIM, parentId = avatarId)
            val occludedObj = primObj(localId = occludedId, pcode = PCode.PRIM)

            renderer.session.scene.putForTest(avatarObj)
            renderer.session.scene.putForTest(attachmentObj)
            renderer.session.scene.putForTest(occludedObj)

            val avatarDrawn = fakeDrawnObject(localId = avatarId)
            val attachmentDrawn = fakeDrawnObject(
                localId = attachmentId,
                isRiggedAttachment = true,
                ownerAvatarLocalId = avatarId,
            )
            val occludedDrawn = fakeDrawnObject(localId = occludedId).apply {
                hiddenByOcclusion = true
            }
            renderer.drawn[avatarId] = avatarDrawn
            renderer.drawn[attachmentId] = attachmentDrawn
            renderer.drawn[occludedId] = occludedDrawn
            val _ = renderer.dynamicDrawnIndex.animatedDrawnIds.add(attachmentId)

            // Put avatar in LOADING phase so buildDrawItemsForObject transitions it out of LOADING
            // (since no pending textures exist) and triggers extraAttachments collection.
            val _ = renderer.avatarRevealCoordinator.updateAvatar(
                avatarLocalId = avatarId,
                nowMs = 1_000L,
                worldPosZ = 25f,
                avatarScaleZ = 1.8f,
                hasPendingBodyTextures = true,
                hasPendingRiggedAttachments = false,
                isJellyDolled = false,
                mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            )
            assertEquals(AvatarLoadPhase.LOADING, renderer.avatarRevealCoordinator.snapshotFor(avatarId).phase)

            var commitCalls = 0
            var committedKeys: Set<RegionObjectKey> = emptySet()
            var committedLocalIds: Set<Long> = emptySet()
            renderer.rebuildAffectedObjects(
                tex = texCache,
                affectedKeys = setOf(RegionObjectKey(0L, avatarId), RegionObjectKey(0L, occludedId)),
                abortWhenCacheDirty = false,
            ) { keys, items ->
                commitCalls++
                committedKeys = keys.toSet()
                committedLocalIds = items.map { it.localId }.toSet()
            }

            assertEquals("Expected exactly one batch commit call", 1, commitCalls)
            assertEquals(
                setOf(
                    RegionObjectKey(0L, avatarId),
                    RegionObjectKey(0L, attachmentId),
                    RegionObjectKey(0L, occludedId),
                ),
                committedKeys,
            )
            assertTrue("Expected avatar items in batch", avatarId in committedLocalIds)
            assertTrue("Expected revealed extraAttachment items in batch", attachmentId in committedLocalIds)
            assertTrue("Expected occluded object to emit zero items", occludedId !in committedLocalIds)
        } finally {
            texCache.destroy()
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun rebuildAffectedObjectsAbortsWithoutCommittingWhenCacheBecomesDirty() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val renderer = createRenderer(scope, sharedPool)
        val texCache = GlesTextureCache(
            fetcher = renderer.textureFetcher,
            isEs3 = true,
            sharedPool = sharedPool,
        )
        try {
            val obj1 = primObj(localId = 601L)
            val obj2 = primObj(localId = 602L)
            renderer.session.scene.putForTest(obj1)
            renderer.session.scene.putForTest(obj2)
            renderer.drawn[601L] = fakeDrawnObject(localId = 601L)
            renderer.drawn[602L] = fakeDrawnObject(localId = 602L)

            // Mark cache dirty before rebuildAffectedObjects with abortWhenCacheDirty = true.
            renderer.retainedDrawCache.invalidate()
            assertTrue(renderer.retainedDrawCache.isDirty)

            var commitCalls = 0
            renderer.rebuildAffectedObjects(
                tex = texCache,
                affectedKeys = setOf(RegionObjectKey(0L, 601L), RegionObjectKey(0L, 602L)),
                abortWhenCacheDirty = true,
            ) { _, _ ->
                commitCalls++
            }

            assertEquals("Must abort early without committing partial batch when cache is dirty", 0, commitCalls)
        } finally {
            texCache.destroy()
            renderer.destroy()
            sharedPool.shutdown()
            scope.cancel()
        }
    }
}

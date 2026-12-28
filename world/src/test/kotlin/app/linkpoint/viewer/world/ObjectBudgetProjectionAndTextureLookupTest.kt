package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.ObjectBudgetBadgeData
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ObjectBudgetProjectionAndTextureLookupTest {

    private data class FakeHandle(
        val id: Int,
        val width: Int,
        val height: Int,
        val isPreview: Boolean,
        val targetMaxDimension: Int,
    )

    private class RecordingBackend : TextureCacheBackend<FakeHandle> {
        private val nextId = AtomicInteger(1)
        val evictedIds = mutableListOf<UUID>()

        override fun isPreviewMip(texture: FakeHandle): Boolean = texture.isPreview
        override fun targetMaxDimension(texture: FakeHandle): Int = texture.targetMaxDimension
        override fun supportsFormat(format: TexturePixelFormat): Boolean = format == TexturePixelFormat.RGBA8
        override fun isValid(texture: FakeHandle): Boolean = texture.id != 0
        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeHandle = FakeHandle(
            id = nextId.getAndIncrement(),
            width = data.width,
            height = data.height,
            isPreview = data.isPreviewMip,
            targetMaxDimension = data.targetMaxDimension,
        )

        override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeHandle = FakeHandle(nextId.getAndIncrement(), width, height, false, maxOf(width, height))

        override fun uploadMediaSubRect(texture: FakeHandle, frame: MediaFrame) {}
        override fun destroyPromotedPreview(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) {}
        override fun destroyReplacedMedia(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) {}
        override fun destroyPrunedMedia(id: UUID, oldTexture: FakeHandle) {}
        override fun destroyEvictedTexture(id: UUID, oldTexture: FakeHandle) {
            evictedIds += id
        }
        override fun destroyOnTeardown(texture: FakeHandle) {}
    }

    @Test
    fun sharedTextureCacheCoordinatorTracksResidentBytesAcrossUploadEvictAndDestroy() {
        val j2k64 = J2kEncoder.encodeCodestream(ByteArray(64 * 64 * 3), 64, 64, components = 3)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, j2k64)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher.forMemoryTier(
                tier = TextureMemoryTier.STANDARD,
                http = http,
                scope = scope,
                capability = { "http://sim.example:12046/cap/get-texture" },
                maxDimension = 64,
                generateCpuMipChain = false,
            )
            val backend = RecordingBackend()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = null,
                backend = backend,
                maxUploadsPerFrame = 8,
            )

            val texA = UUID.randomUUID()
            val texB = UUID.randomUUID()
            assertNull(coordinator.residentBytesForTexture(texA))

            fun decodeAndUpload(id: UUID): FakeHandle {
                val latch = CountDownLatch(1)
                assertTrue(
                    fetcher.observeFullAsync(
                        id = id,
                        targetMaxDimension = 64,
                        highPriority = true,
                        onReady = { latch.countDown() },
                        onFailed = { latch.countDown() },
                    ),
                )
                assertTrue("Timed out decoding texture $id", latch.await(5, TimeUnit.SECONDS))
                coordinator.beginFrameBudget()
                return requireNotNull(coordinator.get(id = id, highPriority = true, targetMaxDimension = 64))
            }

            assertNotNull(decodeAndUpload(texA))
            val bytesA = coordinator.residentBytesForTexture(texA)
            assertNotNull("Expected resident bytes tracked after upload", bytesA)
            assertTrue("Expected positive resident bytes, got $bytesA", bytesA!! > 0L)

            assertNotNull(decodeAndUpload(texB))
            val bytesB = coordinator.residentBytesForTexture(texB)
            assertNotNull("Expected texB resident bytes tracked", bytesB)
            assertTrue("Expected positive texB bytes, got $bytesB", bytesB!! > 0L)

            // Evicting texA clears its resident byte entry while keeping texB
            assertTrue(coordinator.evictTexture(texA))
            assertNull("Evicted texA must no longer report resident bytes", coordinator.residentBytesForTexture(texA))
            assertEquals(bytesB, coordinator.residentBytesForTexture(texB))
            assertTrue("Backend should have received eviction callback for texA", texA in backend.evictedIds)

            // Destroy clears all tracked resident bytes
            coordinator.destroy()
            assertNull(coordinator.residentBytesForTexture(texB))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun worldLabelProjectorProjectsObjectBudgetBadgesRespectingCapsAndClearsImmediatelyOnDisable() {
        val scene = SceneStore()
        val badges = LinkedHashMap<Long, ObjectBudgetBadgeData>()
        // Create 30 nearby objects along +X in SL Z-up coordinates + 1 far object beyond MAX_DISTANCE_METERS
        for (i in 1..30) {
            val localId = i.toLong()
            val fullId = UUID.randomUUID()
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.PRIM,
                    position = Vec3(10f + i * 0.5f, 0f, 1.5f),
                ),
            )
            badges[localId] = ObjectBudgetBadgeData(
                localId = localId,
                fullId = fullId,
                objectName = "Obj $i",
                metric = ParcelBudgetMetric.LAND_IMPACT,
                metricValueText = "${i * 5} LI",
                severity = if (i == 1) ParcelBudgetSeverity.CRITICAL else ParcelBudgetSeverity.HIGH,
            )
        }
        val farId = 999L
        val farFullId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = farId,
                fullId = farFullId,
                pcode = PCode.PRIM,
                position = Vec3(140f, 0f, 1.5f),
            ),
        )
        badges[farId] = ObjectBudgetBadgeData(
            localId = farId,
            fullId = farFullId,
            objectName = "Far Object",
            metric = ParcelBudgetMetric.LAND_IMPACT,
            metricValueText = "99 LI",
            severity = ParcelBudgetSeverity.CRITICAL,
        )

        val staleBadgeId = 1L
        val staleBadge = checkNotNull(badges[staleBadgeId])
        badges[staleBadgeId] = staleBadge.copy(fullId = UUID.randomUUID())

        val pose = CameraPose(
            eye = Vec3(0f, 0f, 1.5f),
            center = Vec3(20f, 0f, 1.5f),
            up = Vec3(0f, 0f, 1f),
        )

        val labels = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            selfLocalId = null,
            width = 1280,
            height = 720,
            showHoverText = false,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            showObjectBudgetXRay = true,
            objectBudgetBadges = badges,
        )

        assertTrue(
            "Projected badges must respect MAX_VISIBLE_LABELS (${WorldLabelProjector.MAX_VISIBLE_LABELS})",
            labels.size <= WorldLabelProjector.MAX_VISIBLE_LABELS,
        )
        assertTrue(labels.isNotEmpty())
        assertTrue(labels.all { it.kind == ProjectedWorldLabelKind.OBJECT_BUDGET })
        assertTrue("Reused local ID must never display a stale object badge", labels.none { it.localId == staleBadgeId })
        assertTrue("Far object beyond distance cap must be culled", labels.none { it.localId == farId })
        assertTrue(
            "Badges must carry both numeric metric text and severity",
            labels.all { !it.budgetMetricLabel.isNullOrBlank() && it.budgetSeverity != null },
        )

        // SharedProjectedWorldLabelCoordinator immediately removes OBJECT_BUDGET labels on disable
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showHoverTextLabels = false
        coordinator.showAvatarNameplateLabels = false
        coordinator.showObjectBudgetXRay = true
        coordinator.objectBudgetBadges = badges
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            selfLocalId = null,
            viewportWidth = 1280,
            viewportHeight = 720,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            nowMs = 1_000L,
        )
        assertTrue(
            "Coordinator must publish OBJECT_BUDGET labels when enabled",
            coordinator.projectedWorldLabels.value.any { it.kind == ProjectedWorldLabelKind.OBJECT_BUDGET },
        )

        coordinator.showObjectBudgetXRay = false
        assertTrue(
            "Disabling showObjectBudgetXRay must immediately remove OBJECT_BUDGET labels",
            coordinator.projectedWorldLabels.value.none { it.kind == ProjectedWorldLabelKind.OBJECT_BUDGET },
        )
    }
}

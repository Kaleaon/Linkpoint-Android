package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.applyLocalMeshOverride
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.reloadLocalMesh
import app.linkpoint.core.trimLocalMeshes
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LocalMeshBudgetTest {
    @Test
    fun oversizedLocalMeshAdmissionAndReloadPreserveExistingPreviewsAndBindings() {
        val restored = ArrayList<LocalMeshObjectRestore>()
        val registry = LocalMeshRegistry(maxEntries = 3, maxTotalBytes = 512L, onEvictedObjects = { restored += it })
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)

        fun register(name: String, bytes: ByteArray = ByteArray(32)): LocalMeshEntry = registry.register(
            displayName = name,
            sourceFileName = "$name.dae",
            sourceBytes = bytes,
            decodedLods = decoded,
            lodTriangleCounts = triangles,
        ).first

        val first = register("first")
        val second = register("second")
        assertTrue(registry.bindObject(11L, first.id, originalSculpt = null))
        assertTrue(registry.bindObject(12L, second.id, originalSculpt = null))
        val beforeEntries = registry.activeEntries.value
        val beforeBindings = registry.activeBindings.value
        val beforeBytes = registry.totalResidentBytes

        // Old admission protected the oversized new ID and evicted every existing preview.
        val registration = runCatching { register("oversized", ByteArray(1024)) }
        assertEquals("Rejected admission must not replace existing previews", beforeEntries, registry.activeEntries.value)
        assertEquals(beforeBindings, registry.activeBindings.value)
        assertEquals(beforeBytes, registry.totalResidentBytes)
        assertTrue(restored.isEmpty())
        assertTrue(registration.exceptionOrNull() is IllegalArgumentException)

        // Source may individually fit while source plus decoded payload exceeds the budget.
        assertThrows(IllegalArgumentException::class.java) {
            val _ = registry.updateInPlace(
                localMeshId = first.id,
                sourceBytes = ByteArray(500),
                decodedLods = decoded,
                lodTriangleCounts = triangles,
                isRigged = false,
                jointCount = 0,
                unknownJointCount = 0,
                boundsSize = floatArrayOf(1f, 1f, 1f),
            )
        }
        assertEquals(beforeEntries, registry.activeEntries.value)
        assertEquals(beforeBindings, registry.activeBindings.value)
        assertEquals(beforeBytes, registry.totalResidentBytes)
        assertTrue(restored.isEmpty())
        assertEquals(0L, registry.get(first.id)?.contentVersion)

        // A normal reload still keeps the same synthetic identity and binding.
        val updated = requireNotNull(
            registry.updateInPlace(
                localMeshId = first.id,
                sourceBytes = ByteArray(40),
                decodedLods = decoded,
                lodTriangleCounts = triangles,
                isRigged = false,
                jointCount = 0,
                unknownJointCount = 0,
                boundsSize = floatArrayOf(1f, 1f, 1f),
            ),
        ).first
        assertEquals(first.id, updated.id)
        assertEquals(1L, updated.contentVersion)
        assertEquals(beforeBindings, registry.activeBindings.value)
        assertNotNull(registry.get(second.id))
        assertTrue(registry.totalResidentBytes <= registry.maxTotalBytes)
    }

    @Test
    fun localMeshBudgetIncludesRetainedCustomLodGeometryAndRigSkinArrays() {
        val registry = LocalMeshRegistry(maxEntries = 2, maxTotalBytes = 2048L)
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)
        val original = registry.register("small", "small.dae", ByteArray(32), decoded, triangles).first
        val parsed = MeshUploadEncoder.ParsedModel(
            name = "custom",
            submeshes = listOf(
                MeshUploadEncoder.SubmeshInput(
                    name = "face",
                    positions = FloatArray(192),
                    normals = FloatArray(192),
                    uvs = FloatArray(128),
                    indices = intArrayOf(0, 1, 2),
                    skinJoints = IntArray(256),
                    skinWeights = FloatArray(256),
                ),
            ),
            skin = LlMesh.MeshSkin(listOf("mPelvis"), FloatArray(16), listOf(FloatArray(16)), null, null),
        )
        val options = MeshUploadOptions(
            mediumLod = MeshLodLevelOption(mode = MeshLodSourceMode.LOAD_FROM_FILE, customModel = parsed),
            skin = parsed.skin,
        )

        // The custom model alone retains over 4 KiB in arrays, even if its decoded LOD is tiny.
        val replacement = runCatching {
            registry.updateInPlace(
                localMeshId = original.id,
                decodedLods = decoded,
                lodTriangleCounts = triangles,
                uploadOptions = options,
                isRigged = true,
                jointCount = 1,
                unknownJointCount = 0,
                boundsSize = floatArrayOf(1f, 1f, 1f),
            )
        }
        assertEquals("Rejected custom LOD must not replace the prior entry", original, registry.get(original.id))
        assertTrue(registry.totalResidentBytes <= registry.maxTotalBytes)
        assertTrue(replacement.exceptionOrNull() is IllegalArgumentException)

        // A larger budget accounts for the retained model, even when reused by two LOD slots.
        val roomy = LocalMeshRegistry(maxTotalBytes = 8192L)
        val withCustom = roomy.register(
            "custom",
            "custom.dae",
            ByteArray(32),
            decoded,
            triangles,
            uploadOptions = options.withLodOption(MeshLodTier.LOW, options.mediumLod),
        ).first
        assertTrue(withCustom.residentBytes > 4000L)
        assertTrue(withCustom.residentBytes <= roomy.maxTotalBytes)
    }

    private fun noopHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0), emptyMap())

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0), emptyMap())
    }

    @Test
    fun applyDeviceTierDowngradeShrinksLocalMeshRegistryAndRestoresBoundSceneObjects() = runTest {
        val session = createTestViewerSession(http = noopHttp(), scope = backgroundScope, deviceTier = DeviceTier.STANDARD)
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)
        val originalSculpt = SculptInfo(UUID.randomUUID(), LocalMeshRegistry.SCULPT_TYPE_MESH)

        val entries = (1..6).map { i ->
            val entry = session.localMeshes.register(
                displayName = "Mesh$i",
                sourceFileName = "mesh$i.dae",
                sourceBytes = ByteArray(32),
                decodedLods = decoded,
                lodTriangleCounts = triangles,
            ).first
            session.scene.putObjectLocal(
                SimObject(
                    localId = 100L + i,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(1f, 2f, 3f),
                    scale = Vec3(1f, 1f, 1f),
                    sculpt = originalSculpt,
                ),
            )
            assertTrue(session.applyLocalMeshOverride(100L + i, entry.id))
            entry
        }
        assertEquals(6, session.localMeshes.size)

        session.applyDeviceTier(DeviceTier.CONSTRAINED)

        assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_ENTRIES, session.localMeshes.maxEntries)
        assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES, session.localMeshes.maxTotalBytes)
        assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_ENTRIES, session.localMeshes.size)
        // Oldest two entries (1 and 2) were evicted and their bound scene objects restored.
        assertNull(session.localMeshes.get(entries[0].id))
        assertNull(session.localMeshes.get(entries[1].id))
        assertEquals(originalSculpt, session.scene.get(101L)?.sculpt)
        assertEquals(originalSculpt, session.scene.get(102L)?.sculpt)
        // Newest four entries remain active.
        assertNotNull(session.localMeshes.get(entries[5].id))
        assertEquals(entries[5].id, session.scene.get(106L)?.sculpt?.assetId)
    }

    @Test
    fun trimLocalMeshesEvictsHalfOnNormalAndClearsAllOnAggressiveWithSceneRestore() = runTest {
        val session = createTestViewerSession(http = noopHttp(), scope = backgroundScope, deviceTier = DeviceTier.CONSTRAINED)
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)
        val originalSculpt = SculptInfo(UUID.randomUUID(), LocalMeshRegistry.SCULPT_TYPE_MESH)

        val entries = (1..4).map { i ->
            val entry = session.localMeshes.register(
                displayName = "Trim$i",
                sourceFileName = "trim$i.dae",
                sourceBytes = ByteArray(32),
                decodedLods = decoded,
                lodTriangleCounts = triangles,
            ).first
            session.scene.putObjectLocal(
                SimObject(
                    localId = 200L + i,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(1f, 2f, 3f),
                    scale = Vec3(1f, 1f, 1f),
                    sculpt = originalSculpt,
                ),
            )
            assertTrue(session.applyLocalMeshOverride(200L + i, entry.id))
            entry
        }

        val normalEvicted = session.trimLocalMeshes(aggressive = false)
        assertEquals(listOf(entries[0].id, entries[1].id), normalEvicted)
        assertEquals(2, session.localMeshes.size)
        assertEquals(originalSculpt, session.scene.get(201L)?.sculpt)
        assertEquals(originalSculpt, session.scene.get(202L)?.sculpt)

        val aggressiveEvicted = session.trimLocalMeshes(aggressive = true)
        assertEquals(listOf(entries[2].id, entries[3].id), aggressiveEvicted)
        assertEquals(0, session.localMeshes.size)
        assertEquals(originalSculpt, session.scene.get(203L)?.sculpt)
        assertEquals(originalSculpt, session.scene.get(204L)?.sculpt)
    }

    @Test
    fun reloadLocalMeshFailsFastWithBudgetExceededBeforeParsingOversizedBytes() = runTest {
        val session = createTestViewerSession(http = noopHttp(), scope = backgroundScope, deviceTier = DeviceTier.CONSTRAINED)
        val _ = session.localMeshes.updateBudget(maxEntries = 4, maxTotalBytes = 1024L)
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)
        val entry = session.localMeshes.register(
            displayName = "Small",
            sourceFileName = "small.dae",
            sourceBytes = ByteArray(32),
            decodedLods = decoded,
            lodTriangleCounts = triangles,
        ).first

        // Unparseable garbage bytes exceeding maxTotalBytes must fail with LocalMeshBudgetExceededException
        // before MeshUploadEncoder.parseModel() runs.
        val oversizedGarbage = ByteArray(2048) { 0x5A }
        val ex = assertThrows(LocalMeshBudgetExceededException::class.java) {
            val _ = session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = oversizedGarbage,
                sourceFileName = "huge.dae",
            )
        }
        assertEquals(1024L, ex.maxBytes)
        assertEquals(0L, session.localMeshes.get(entry.id)?.contentVersion)
    }

    @Test
    fun initialLocalMeshMaxTotalBytesClampsSessionRegistryWithoutExceedingTierCap() = runTest {
        val clampedCap = 2L * 1024L * 1024L
        val clampedSession = ViewerSession(
            http = noopHttp(),
            scope = backgroundScope,
            deviceTier = DeviceTier.STANDARD,
            initialLocalMeshMaxTotalBytes = clampedCap,
            logoutTimeoutMs = 150L,
        )
        assertEquals(LocalMeshRegistry.DEFAULT_MAX_ENTRIES, clampedSession.localMeshes.maxEntries)
        assertEquals(clampedCap, clampedSession.localMeshes.maxTotalBytes)

        // Passing a cap larger than the tier ceiling must still clamp to the tier ceiling.
        val constrainedSession = ViewerSession(
            http = noopHttp(),
            scope = backgroundScope,
            deviceTier = DeviceTier.CONSTRAINED,
            initialLocalMeshMaxTotalBytes = LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES,
            logoutTimeoutMs = 150L,
        )
        assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_ENTRIES, constrainedSession.localMeshes.maxEntries)
        assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES, constrainedSession.localMeshes.maxTotalBytes)

        // Omitting initialLocalMeshMaxTotalBytes preserves backward-compatible tier defaults.
        val defaultSession = createTestViewerSession(http = noopHttp(), scope = backgroundScope, deviceTier = DeviceTier.STANDARD)
        assertEquals(LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES, defaultSession.localMeshes.maxTotalBytes)

        // Oversized admission against the startup-clamped registry fails cleanly with LocalMeshBudgetExceededException.
        val tightSession = ViewerSession(
            http = noopHttp(),
            scope = backgroundScope,
            deviceTier = DeviceTier.CONSTRAINED,
            initialLocalMeshMaxTotalBytes = 512L,
            logoutTimeoutMs = 150L,
        )
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)
        val ex = assertThrows(LocalMeshBudgetExceededException::class.java) {
            val _ = tightSession.localMeshes.register(
                displayName = "TooBig",
                sourceFileName = "toobig.dae",
                sourceBytes = ByteArray(1024),
                decodedLods = decoded,
                lodTriangleCounts = triangles,
            )
        }
        assertEquals(512L, ex.maxBytes)
        assertEquals(0, tightSession.localMeshes.size)
    }
}

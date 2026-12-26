package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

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
}

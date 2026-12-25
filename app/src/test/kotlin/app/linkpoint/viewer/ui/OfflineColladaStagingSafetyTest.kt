package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

class OfflineColladaStagingSafetyTest {
    @Test
    fun stagingSpaceUsesNearestExistingParentAndDoesNotTreatZeroAsUnknown() {
        val root = Files.createTempDirectory("collada-space-query").toFile()
        try {
            val missing = File(root, "missing/child")
            var fallbackCalled = false
            val available = OfflineColladaExportHelper.queryAvailableStagingSpace(
                dir = missing,
                fileStoreSpace = {
                    assertEquals(root, it)
                    0L
                },
                statFsSpace = {
                    fallbackCalled = true
                    Long.MAX_VALUE
                },
            )
            assertEquals(0L, available)
            assertFalse(fallbackCalled)
            assertFalse(missing.exists())
        } finally {
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun stagingSpaceFallsBackOnlyOnQueryFailureAndFailsClosed() {
        val root = Files.createTempDirectory("collada-space-fallback").toFile()
        try {
            assertEquals(
                4096L,
                OfflineColladaExportHelper.queryAvailableStagingSpace(
                    dir = root,
                    fileStoreSpace = { throw IOException("unavailable") },
                    statFsSpace = {
                        assertEquals(root, it)
                        4096L
                    },
                ),
            )
            assertEquals(
                0L,
                OfflineColladaExportHelper.queryAvailableStagingSpace(
                    dir = root,
                    fileStoreSpace = { throw IOException("unavailable") },
                    statFsSpace = { throw IllegalArgumentException("unavailable") },
                ),
            )
            assertEquals(
                0L,
                OfflineColladaExportHelper.queryAvailableStagingSpace(
                    dir = root,
                    fileStoreSpace = { -1L },
                    statFsSpace = { Long.MAX_VALUE },
                ),
            )
        } finally {
            val _ = root.deleteRecursively()
        }
    }

    private fun prim(textureId: UUID = FaceAppearance.BLANK_ID): SimObject = SimObject(
        localId = 1L,
        fullId = UUID(0L, 1L),
        position = Vec3(128f, 128f, 25f),
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        params = PrimParams(),
        textures =
        TextureEntry(
            default =
            FaceAppearance(
                textureId = textureId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ),
    )

    @Test
    fun managedAndLegacyDirectorySymlinksNeverReclaimOutsideFiles() {
        val root = Files.createTempDirectory("collada-staging-containment").toFile()
        val cache = File(root, "cache").apply { val _ = mkdirs() }
        val outside = File(root, "outside").apply { val _ = mkdirs() }
        val protected = File(outside, "protected.bin").apply { writeBytes(ByteArray(16) { 1 }) }
        val stage = OfflineColladaExportHelper.stageDir(cache).apply { val _ = mkdirs() }
        val lod = File(stage, "collada_lod_owned").apply { val _ = mkdirs() }
        val stale = File(lod, "high_lod.dae").apply { writeBytes(ByteArray(8) { 2 }) }
        val nestedLink = File(lod, "outside_link")
        val legacyLink = File(cache, "collada_lod_external")
        try {
            val _ = Files.createSymbolicLink(nestedLink.toPath(), outside.toPath())
            val _ = Files.createSymbolicLink(legacyLink.toPath(), outside.toPath())
            val accounted = OfflineColladaExportHelper.stagedBytesUsed(cache)
            val reclaimed = OfflineColladaExportHelper.reclaimStaleBytes(cache, Long.MAX_VALUE)
            assertTrue("Reclaimer must not descend into symlinked directories", protected.isFile)
            assertEquals(8L, accounted)
            assertEquals(8L, reclaimed.bytesFreed)
            assertFalse(stale.exists())
            assertEquals(0, OfflineColladaExportHelper.cleanupStaleFiles(cache))
            assertTrue("Cleanup must not delete unrelated outside files", protected.isFile)
        } finally {
            val _ = Files.deleteIfExists(nestedLink.toPath())
            val _ = Files.deleteIfExists(legacyLink.toPath())
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun symlinkedStagingRootIsRejected() {
        val root = Files.createTempDirectory("collada-stage-root").toFile()
        val cache = File(root, "cache").apply { val _ = mkdirs() }
        val outside = File(root, "outside").apply { val _ = mkdirs() }
        val stage = OfflineColladaExportHelper.stageDir(cache)
        try {
            val _ = Files.createSymbolicLink(stage.toPath(), outside.toPath())
            try {
                val _ =
                    OfflineColladaExportHelper.stageExportToCacheFile(
                        prims = listOf(prim()),
                        format = OfflineColladaExportFormat.SINGLE_DAE,
                        cacheDir = cache,
                        availableSpaceBytesProvider = { Long.MAX_VALUE },
                    )
                fail("Expected staging through a symlinked directory to be rejected")
            } catch (_: IOException) {
                assertEquals(0, outside.listFiles().orEmpty().size)
            }
        } finally {
            val _ = Files.deleteIfExists(stage.toPath())
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun successfulStageStaysProtectedUntilExplicitDiscard() {
        val cache = Files.createTempDirectory("collada-stage-handoff").toFile()
        try {
            val staged =
                OfflineColladaExportHelper.stageExportToCacheFile(
                    prims = listOf(prim()),
                    format = OfflineColladaExportFormat.SINGLE_DAE,
                    cacheDir = cache,
                    availableSpaceBytesProvider = { Long.MAX_VALUE },
                )
            try {
                assertTrue(staged.file.isFile)
                assertEquals(0L, OfflineColladaExportHelper.reclaimStaleBytes(cache, Long.MAX_VALUE).bytesFreed)
                assertEquals(0, OfflineColladaExportHelper.cleanupStaleFiles(cache))
                assertTrue("Staging must remain intact until the picker completes", staged.file.isFile)
            } finally {
                OfflineColladaExportHelper.unregisterActiveStagedFile(staged.file)
                val _ = staged.file.delete()
            }
        } finally {
            val _ = cache.deleteRecursively()
        }
    }

    @Test
    fun restoredPathMustBeAnActualContainedStageFile() {
        val root = Files.createTempDirectory("collada-stage-restore").toFile()
        val cache = File(root, "cache").apply { val _ = mkdirs() }
        val outside = File(root, "collada_export_stage_outside.dae").apply { writeText("outside") }
        val stage = OfflineColladaExportHelper.stageDir(cache).apply { val _ = mkdirs() }
        val link = File(stage, "collada_export_stage_link.dae")
        try {
            val _ = Files.createSymbolicLink(link.toPath(), outside.toPath())
            assertNull(OfflineColladaExportHelper.resolveStagedFile(cache, outside.absolutePath))
            assertNull(OfflineColladaExportHelper.resolveStagedFile(cache, link.absolutePath))
            OfflineColladaExportHelper.discardStagedFile(cache, outside.absolutePath)
            OfflineColladaExportHelper.discardStagedFile(cache, link.absolutePath)
            assertTrue(outside.isFile)
        } finally {
            val _ = Files.deleteIfExists(link.toPath())
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun missingTextureAfterPreflightCannotProduceInvalidZip() {
        val cache = Files.createTempDirectory("collada-stage-missing-texture").toFile()
        val textureId = UUID.randomUUID()
        try {
            try {
                val _ =
                    OfflineColladaExportHelper.stageExportToCacheFile(
                        prims = listOf(prim(textureId)),
                        format = OfflineColladaExportFormat.LOD_ZIP_PACKAGE,
                        cacheDir = cache,
                        localTextureExists = { it == textureId },
                        localTexturePngStreamer = { _, _ -> false },
                        availableSpaceBytesProvider = { Long.MAX_VALUE },
                    )
                fail("A ZIP with a declared but omitted texture must fail rather than report success")
            } catch (_: IOException) {
                assertEquals(0L, OfflineColladaExportHelper.stagedBytesUsed(cache))
                assertEquals(
                    0,
                    OfflineColladaExportHelper
                        .stageDir(cache)
                        .listFiles()
                        .orEmpty()
                        .size,
                )
            }
        } finally {
            val _ = cache.deleteRecursively()
        }
    }
}

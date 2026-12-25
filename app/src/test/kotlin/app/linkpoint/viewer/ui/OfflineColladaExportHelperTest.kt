package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class OfflineColladaExportHelperTest {

    private fun makeNineFaceCutHollowPrim(localId: Long = 2001L): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        position = Vec3(128f, 128f, 25f),
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        params = PrimParams(
            pathCurve = 0x10,
            profileCurve = 1,
            profileBegin = 0.1f,
            profileEnd = 0.9f,
            profileHollow = 0.5f,
        ),
    )

    @Test
    fun resolveExportPrimsRespectsScopeAndFallsBackOnEmptySelection() {
        val state = OfflineBuildStudioState()
        val p1 = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val p2 = state.createPrim(preset = OfflinePrimShapePreset.CYLINDER)
        val allPrims = state.primsSnapshot()

        val selectedOnly = OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = listOf(p1.localId),
            scope = OfflineColladaExportScope.SELECTED,
        )
        assertEquals(listOf(p1.localId), selectedOnly.map { it.localId })

        val fallbackOnEmpty = OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = emptyList(),
            scope = OfflineColladaExportScope.SELECTED,
        )
        assertEquals(listOf(p1.localId, p2.localId), fallbackOnEmpty.map { it.localId })

        val allScope = OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = listOf(p2.localId),
            scope = OfflineColladaExportScope.ALL_SCENE,
        )
        assertEquals(listOf(p1.localId, p2.localId), allScope.map { it.localId })
    }

    @Test
    fun exportSingleDaeStreamsValidColladaForSinglePrimAndLinkset() {
        val state = OfflineBuildStudioState()
        val p1 = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val singleOut = ByteArrayOutputStream()

        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(p1),
            output = singleOut,
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        )

        val singleXml = singleOut.toString(Charsets.UTF_8.name())
        assertEquals(1, singleSummary.primCount)
        assertEquals(1, singleSummary.fileCount)
        assertEquals(1, singleSummary.geometryCount)
        assertTrue(singleSummary.triangleCount > 0)
        assertTrue(singleXml.contains("<COLLADA"))
        assertTrue(singleXml.contains("<library_geometries>"))
        assertTrue(singleXml.contains("<library_visual_scenes>"))

        val _ = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        val linksetOut = ByteArrayOutputStream()
        val linksetSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = state.primsSnapshot(),
            output = linksetOut,
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        )
        val linksetXml = linksetOut.toString(Charsets.UTF_8.name())
        assertEquals(2, linksetSummary.primCount)
        assertEquals(2, linksetSummary.geometryCount)
        assertTrue(linksetSummary.triangleCount > singleSummary.triangleCount)
        assertTrue(linksetXml.contains("Prim_${p1.localId}"))
    }

    @Test
    fun exportLodZipStreamsFiveColladaEntriesAndCleansUpTempDir() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val _ = state.createPrim(preset = OfflinePrimShapePreset.CYLINDER)
        val cacheDir = Files.createTempDirectory("offline_collada_test_cache_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val summary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = state.primsSnapshot(),
                output = zipOut,
                cacheDir = cacheDir,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
            )

            assertEquals(2, summary.primCount)
            assertEquals(5, summary.fileCount)
            assertEquals(2, summary.geometryCount)
            assertTrue(summary.triangleCount > 0)

            val entries = LinkedHashMap<String, String>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                    zis.closeEntry()
                }
            }

            assertEquals(
                setOf(
                    "high_lod.dae",
                    "medium_lod.dae",
                    "low_lod.dae",
                    "lowest_lod.dae",
                    "physics_convex.dae",
                ),
                entries.keys,
            )
            for ((name, xml) in entries) {
                assertTrue("Entry $name should contain COLLADA root", xml.contains("<COLLADA"))
            }

            // Temporary LOD working directory must be deleted in finally inside the managed stage dir.
            val stageDir = OfflineColladaExportHelper.stageDir(cacheDir)
            assertEquals("Expected temp LOD dir to be cleaned up", 0, stageDir.listFiles().orEmpty().size)
            assertEquals(0L, OfflineColladaExportHelper.stagedBytesUsed(cacheDir))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun nineFacePrimTriggersPreflightWarningFailPolicyAndCleansUpOnLodFailure() {
        val nineFacePrim = makeNineFaceCutHollowPrim()
        val warnings = OfflineColladaExportHelper.inspectFaceLimitWarnings(listOf(nineFacePrim))
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("9"))
        assertTrue(warnings[0].contains("8"))

        // Single .dae with FAIL policy throws FaceLimitExceededException
        try {
            val _ = OfflineColladaExportHelper.exportSingleDaeToStream(
                prims = listOf(nineFacePrim),
                output = ByteArrayOutputStream(),
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
            )
            fail("Expected FaceLimitExceededException under FAIL policy")
        } catch (e: PrimToColladaExporter.FaceLimitExceededException) {
            assertEquals(9, e.faceCount)
            assertEquals(8, e.maxFaces)
        }

        // SPLIT_MESHES and REMAP_EXCESS_FACES both succeed
        val splitSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(nineFacePrim),
            output = ByteArrayOutputStream(),
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
        )
        assertEquals(2, splitSummary.geometryCount)

        val remapSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(nineFacePrim),
            output = ByteArrayOutputStream(),
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
        )
        assertEquals(1, remapSummary.geometryCount)

        // LOD ZIP failure under FAIL policy still cleans up temporary directory
        val cacheDir = Files.createTempDirectory("offline_collada_fail_cache_").toFile()
        try {
            try {
                val _ = OfflineColladaExportHelper.exportLodZipToStream(
                    prims = listOf(nineFacePrim),
                    output = ByteArrayOutputStream(),
                    cacheDir = cacheDir,
                    faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
                )
                fail("Expected FaceLimitExceededException for LOD package under FAIL policy")
            } catch (_: PrimToColladaExporter.FaceLimitExceededException) {
                // expected
            }
            assertEquals(0, OfflineColladaExportHelper.stageDir(cacheDir).listFiles().orEmpty().size)
            assertEquals(0L, OfflineColladaExportHelper.stagedBytesUsed(cacheDir))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun exportLodZipClosesZipStreamWithoutClosingCallerStream() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val cacheDir = Files.createTempDirectory("offline_collada_zip_close_").toFile()
        try {
            val rawOut = ByteArrayOutputStream()
            var callerClosed = false
            var callerFlushed = false
            val trackingCallerStream = object : FilterOutputStream(rawOut) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                }

                override fun flush() {
                    callerFlushed = true
                    out.flush()
                }

                override fun close() {
                    callerClosed = true
                    out.close()
                }
            }

            var zipClosed = false
            val summary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = state.primsSnapshot(),
                output = trackingCallerStream,
                cacheDir = cacheDir,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
                zipStreamFactory = { wrapped ->
                    object : ZipOutputStream(wrapped) {
                        override fun close() {
                            zipClosed = true
                            super.close()
                        }
                    }
                },
            )

            assertEquals(5, summary.fileCount)
            assertTrue("Expected ZipOutputStream to be closed", zipClosed)
            assertTrue("Expected caller stream to be flushed", callerFlushed)
            assertFalse("Expected caller OutputStream to remain open", callerClosed)

            val entries = mutableSetOf<String>()
            ZipInputStream(ByteArrayInputStream(rawOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val _ = entries.add(entry.name)
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    assertTrue("Entry ${entry.name} should contain COLLADA root", xml.contains("<COLLADA"))
                    zis.closeEntry()
                }
            }
            assertEquals(
                setOf(
                    "high_lod.dae",
                    "medium_lod.dae",
                    "low_lod.dae",
                    "lowest_lod.dae",
                    "physics_convex.dae",
                ),
                entries,
            )
            assertEquals(0, OfflineColladaExportHelper.stageDir(cacheDir).listFiles().orEmpty().size)
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun exportLodZipClosesZipStreamAndLeavesCallerOpenOnWriteFailure() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val cacheDir = Files.createTempDirectory("offline_collada_zip_fail_").toFile()
        try {
            var callerClosed = false
            val failingOutput = object : OutputStream() {
                private var written = 0

                override fun write(b: Int) {
                    written += 1
                    if (written > 64) throw IOException("Simulated write failure")
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    written += len
                    if (written > 64) throw IOException("Simulated write failure")
                }

                override fun close() {
                    callerClosed = true
                }
            }

            var zipClosed = false
            try {
                val _ = OfflineColladaExportHelper.exportLodZipToStream(
                    prims = state.primsSnapshot(),
                    output = failingOutput,
                    cacheDir = cacheDir,
                    faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
                    zipStreamFactory = { wrapped ->
                        object : ZipOutputStream(wrapped) {
                            override fun close() {
                                zipClosed = true
                                super.close()
                            }
                        }
                    },
                )
                fail("Expected IOException when underlying stream fails")
            } catch (e: IOException) {
                assertTrue(
                    "Unexpected IOException message: ${e.message}",
                    e.message?.contains("Simulated write failure") == true,
                )
            }

            assertTrue("Expected ZipOutputStream to be closed on write failure", zipClosed)
            assertFalse("Expected caller OutputStream to remain open on write failure", callerClosed)
            assertEquals(0, OfflineColladaExportHelper.stageDir(cacheDir).listFiles().orEmpty().size)
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun exportLodZipBundlesResolvedLocalTexturePngsAndSingleDaeOmitsBrokenTexturePaths() {
        val texFound = UUID.fromString("11111111-aaaa-bbbb-cccc-222222222222")
        val texMissing = UUID.fromString("33333333-dddd-eeee-ffff-444444444444")
        val fakePng = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
            0x01,
            0x02,
            0x03,
            0x04,
        )
        val prim = SimObject(
            localId = 4001L,
            fullId = UUID(0L, 4001L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = mapOf(
                    0 to FaceAppearance(
                        textureId = texFound,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                    1 to FaceAppearance(
                        textureId = texMissing,
                        color = floatArrayOf(0.4f, 0.5f, 0.6f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                ),
            ),
        )
        val pngReader: (UUID) -> ByteArray? = { id ->
            if (id == texFound) fakePng else null
        }

        // Single .dae must omit relative texture paths even when localTexturePngReader is provided.
        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(prim),
            output = singleOut,
            localTexturePngReader = pngReader,
        )
        val singleXml = singleOut.toString(Charsets.UTF_8.name())
        assertEquals(1, singleSummary.fileCount)
        assertFalse(singleXml.contains("<library_images>"))
        assertFalse(singleXml.contains("textures/$texFound.png"))

        // LOD ZIP package bundles resolved PNGs and references textures/<uuid>.png in LOD .dae files.
        val cacheDir = Files.createTempDirectory("offline_collada_textures_cache_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val zipSummary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = listOf(prim),
                output = zipOut,
                cacheDir = cacheDir,
                localTexturePngReader = pngReader,
            )
            assertEquals(6, zipSummary.fileCount)

            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                }
            }

            val expectedTextureEntry = "textures/$texFound.png"
            assertEquals(
                setOf(
                    "high_lod.dae",
                    "medium_lod.dae",
                    "low_lod.dae",
                    "lowest_lod.dae",
                    "physics_convex.dae",
                    expectedTextureEntry,
                ),
                entries.keys,
            )
            assertArrayEquals(fakePng, entries[expectedTextureEntry])
            assertFalse("textures/$texMissing.png" in entries)

            val highXml = entries.getValue("high_lod.dae").toString(Charsets.UTF_8)
            assertTrue(highXml.contains("<library_images>"))
            assertTrue(highXml.contains("<init_from>$expectedTextureEntry</init_from>"))
            assertTrue(highXml.contains("<diffuse><texture "))
            assertTrue(highXml.contains("<diffuse><color "))

            val physXml = entries.getValue("physics_convex.dae").toString(Charsets.UTF_8)
            assertFalse(physXml.contains("<library_images>"))

            // Staging LOD_ZIP_PACKAGE forwards localTexturePngReader and reports bundled PNG in fileCount.
            val stagedZip = OfflineColladaExportHelper.stageExportToCacheFile(
                prims = listOf(prim),
                format = OfflineColladaExportFormat.LOD_ZIP_PACKAGE,
                cacheDir = cacheDir,
                localTexturePngReader = pngReader,
            )
            try {
                assertEquals(6, stagedZip.summary.fileCount)
                assertTrue(stagedZip.file.isFile && stagedZip.file.length() > 0L)
                assertEquals(
                    OfflineColladaExportHelper.stageDir(cacheDir).canonicalFile,
                    stagedZip.file.parentFile?.canonicalFile,
                )
            } finally {
                OfflineColladaExportHelper.discardStagedFile(cacheDir, stagedZip.file.absolutePath)
            }
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun stageExportRejectsLowFreeSpaceBeforeCreatingAnyFiles() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val cacheDir = Files.createTempDirectory("offline_collada_low_space_").toFile()
        try {
            val required = 64L * 1024L * 1024L
            val available = 4L * 1024L * 1024L

            for (format in OfflineColladaExportFormat.entries) {
                try {
                    val _ = OfflineColladaExportHelper.stageExportToCacheFile(
                        prims = listOf(prim),
                        format = format,
                        cacheDir = cacheDir,
                        minFreeSpaceBytes = required,
                        availableSpaceBytesProvider = { available },
                    )
                    fail("Expected InsufficientColladaStorageException for $format")
                } catch (e: InsufficientColladaStorageException) {
                    assertEquals(available, e.availableBytes)
                    assertEquals(required, e.requiredBytes)
                }
            }

            assertFalse(
                "Staging directory must not be created when free-space pre-flight fails",
                OfflineColladaExportHelper.stageDir(cacheDir).exists(),
            )
            assertEquals(0, cacheDir.listFiles().orEmpty().size)
            assertEquals(0L, OfflineColladaExportHelper.stagedBytesUsed(cacheDir))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun stagedBytesReclaimAndSweepCoverManagedAndLegacyWhileProtectingActiveFile() {
        val cacheDir = Files.createTempDirectory("offline_collada_reclaim_").toFile()
        val stageDir = OfflineColladaExportHelper.stageDir(cacheDir).apply { val _ = mkdirs() }
        val activeManaged = File(stageDir, "collada_export_stage_active.zip").apply {
            writeBytes(ByteArray(4096) { 1 })
            val _ = setLastModified(100L)
        }
        val activeRegistered = File(stageDir, "collada_export_stage_registered.dae").apply {
            writeBytes(ByteArray(2048) { 2 })
            val _ = setLastModified(150L)
        }
        val staleManagedOld = File(stageDir, "collada_export_stage_old.dae").apply {
            writeBytes(ByteArray(3072) { 3 })
            val _ = setLastModified(200L)
        }
        val staleManagedLodDir = File(stageDir, "collada_lod_orphan_managed").apply { val _ = mkdirs() }
        val staleManagedLodFile = File(staleManagedLodDir, "high_lod.dae").apply {
            writeBytes(ByteArray(1024) { 4 })
            val _ = setLastModified(300L)
        }
        val legacyRootStaged = File(cacheDir, "collada_export_stage_legacy.zip").apply {
            writeBytes(ByteArray(5120) { 5 })
            val _ = setLastModified(400L)
        }
        val legacyRootLodDir = File(cacheDir, "collada_lod_orphan_legacy").apply { val _ = mkdirs() }
        val legacyRootLodFile = File(legacyRootLodDir, "physics_convex.dae").apply {
            writeBytes(ByteArray(1536) { 6 })
            val _ = setLastModified(500L)
        }
        val unrelatedRootFile = File(cacheDir, "unrelated_cache_entry.bin").apply {
            writeBytes(ByteArray(9999) { 7 })
        }

        OfflineColladaExportHelper.registerActiveStagedFile(activeRegistered)
        try {
            val expectedTotal = 4096L + 2048L + 3072L + 1024L + 5120L + 1536L
            assertEquals(expectedTotal, OfflineColladaExportHelper.stagedBytesUsed(cacheDir))

            // Bounded reclaim frees oldest stale entries first without touching active or unrelated files.
            val firstReclaim = OfflineColladaExportHelper.reclaimStaleBytes(
                cacheDir = cacheDir,
                bytesToFree = 3500L,
                keepFilePath = activeManaged.absolutePath,
            )
            assertEquals(2, firstReclaim.filesRemoved)
            assertEquals(3072L + 1024L, firstReclaim.bytesFreed)
            assertFalse("Oldest stale managed file should be reclaimed", staleManagedOld.exists())
            assertFalse("Stale managed LOD file should be reclaimed", staleManagedLodFile.exists())
            assertFalse("Empty stale managed LOD dir should be pruned", staleManagedLodDir.exists())
            assertTrue("Explicitly kept active file must survive reclaim", activeManaged.isFile)
            assertTrue("Registered active file must survive reclaim", activeRegistered.isFile)
            assertTrue("Newer legacy file should remain after bounded reclaim", legacyRootStaged.isFile)
            assertTrue("Unrelated root cache file must never be touched", unrelatedRootFile.isFile)

            // Full orphan sweep removes remaining legacy files and dirs while preserving active files.
            val sweptCount = OfflineColladaExportHelper.cleanupStaleFiles(
                cacheDir = cacheDir,
                keepFilePath = activeManaged.absolutePath,
            )
            assertEquals(2, sweptCount)
            assertFalse("Legacy root staged file must be swept", legacyRootStaged.exists())
            assertFalse("Legacy root LOD file must be swept", legacyRootLodFile.exists())
            assertFalse("Legacy root LOD dir must be pruned", legacyRootLodDir.exists())
            assertTrue("Explicitly kept active file must survive sweep", activeManaged.isFile)
            assertTrue("Registered active file must survive sweep", activeRegistered.isFile)
            assertTrue("Unrelated root cache file must survive sweep", unrelatedRootFile.isFile)
            assertEquals(4096L + 2048L, OfflineColladaExportHelper.stagedBytesUsed(cacheDir))
        } finally {
            OfflineColladaExportHelper.unregisterActiveStagedFile(activeRegistered)
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun exportLodZipStreamsTexturesOneAtATimeFromStudioLocalAssetStoreAndEnforcesTierLimit() {
        val projectDir = Files.createTempDirectory("offline_collada_stream_project_").toFile()
        val cacheDir = Files.createTempDirectory("offline_collada_stream_cache_").toFile()
        try {
            val store = StudioLocalAssetStore.forDeviceTier(
                projectDir = projectDir,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            val rgba1 = ByteArray(2 * 2 * 4) { idx -> if (idx % 4 == 3) 0xFF.toByte() else 0x33.toByte() }
            val rgba2 = ByteArray(2 * 2 * 4) { idx -> if (idx % 4 == 3) 0xFF.toByte() else 0xAA.toByte() }
            val (entry1, _) = store.register(
                displayName = "tex_one.png",
                width = 2,
                height = 2,
                rgbaBottomUp = rgba1,
                hasAlpha = false,
            )
            val (entry2, _) = store.register(
                displayName = "tex_two.png",
                width = 2,
                height = 2,
                rgbaBottomUp = rgba2,
                hasAlpha = false,
            )
            val (oversizedEntry, _) = store.register(
                displayName = "tex_oversized.png",
                width = 2,
                height = 2,
                rgbaBottomUp = rgba1,
                hasAlpha = false,
            )
            // Corrupt oversizedEntry on disk past the CONSTRAINED 16 MiB limit.
            val oversizedPngFile = File(
                File(projectDir, StudioLocalAssetStore.ASSETS_SUBDIR),
                "${oversizedEntry.id}.png",
            )
            assertTrue("Expected stored PNG file for oversized test", oversizedPngFile.isFile)
            java.io.RandomAccessFile(oversizedPngFile, "rw").use { raf ->
                raf.setLength(StudioLocalAssetStore.CONSTRAINED_MAX_INPUT_BYTES + 1L)
            }
            assertFalse("Oversized PNG must be rejected by hasPng", store.hasPng(oversizedEntry.id))
            assertFalse(
                "Oversized PNG must be rejected by streamPngTo",
                store.streamPngTo(oversizedEntry.id, ByteArrayOutputStream()),
            )

            val prim = SimObject(
                localId = 5001L,
                fullId = UUID(0L, 5001L),
                position = Vec3(128f, 128f, 25f),
                scale = Vec3(1f, 1f, 1f),
                rotation = Quat.IDENTITY,
                params = PrimParams(),
                textures = TextureEntry(
                    default = FaceAppearance(
                        textureId = FaceAppearance.BLANK_ID,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                    faces = mapOf(
                        0 to FaceAppearance(
                            textureId = entry1.id,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        1 to FaceAppearance(
                            textureId = entry2.id,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        2 to FaceAppearance(
                            textureId = oversizedEntry.id,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                    ),
                ),
            )

            val existsChecks = ArrayList<UUID>()
            val streamedOrder = ArrayList<UUID>()
            var activeStreams = 0
            var maxConcurrentStreams = 0

            val zipOut = ByteArrayOutputStream()
            val summary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = listOf(prim),
                output = zipOut,
                cacheDir = cacheDir,
                localTextureExists = { id ->
                    val _ = existsChecks.add(id)
                    store.hasPng(id)
                },
                localTexturePngStreamer = { id, out ->
                    activeStreams++
                    if (activeStreams > maxConcurrentStreams) maxConcurrentStreams = activeStreams
                    try {
                        val _ = streamedOrder.add(id)
                        store.streamPngTo(id, out)
                    } finally {
                        activeStreams--
                    }
                },
            )

            assertEquals("Expected 5 LOD .dae files + 2 valid streamed PNGs", 7, summary.fileCount)
            assertEquals("Textures must be streamed one at a time", 1, maxConcurrentStreams)
            assertEquals(listOf(entry1.id, entry2.id), streamedOrder)
            assertTrue(oversizedEntry.id in existsChecks)
            assertFalse(oversizedEntry.id in streamedOrder)

            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                }
            }
            assertEquals(
                setOf(
                    "high_lod.dae",
                    "medium_lod.dae",
                    "low_lod.dae",
                    "lowest_lod.dae",
                    "physics_convex.dae",
                    "textures/${entry1.id}.png",
                    "textures/${entry2.id}.png",
                ),
                entries.keys,
            )
            assertArrayEquals(store.readPngBytes(entry1.id), entries["textures/${entry1.id}.png"])
            assertArrayEquals(store.readPngBytes(entry2.id), entries["textures/${entry2.id}.png"])
            assertFalse("textures/${oversizedEntry.id}.png" in entries)
        } finally {
            val _ = projectDir.deleteRecursively()
            val _ = cacheDir.deleteRecursively()
        }
    }
}

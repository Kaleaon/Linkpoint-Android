package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.ColladaToGltfConverter
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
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
import javax.xml.parsers.DocumentBuilderFactory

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

        // Single .dae must omit relative texture paths even when localTexturePngReader is provided,
        // and emit a clear warning explaining that local textures cannot be embedded in standalone .dae.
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
        assertTrue(
            "Expected standalone .dae local texture warning, got ${singleSummary.warnings}",
            singleSummary.warnings.any { it.contains("Standalone .dae") && it.contains("1 local texture") },
        )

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

    @Test
    fun customMeshResolvesViaLlMeshDecodeAcrossSingleDaeLodZipAndPreflight() {
        val sphereDae = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(pathCurve = 0x20, profileCurve = 5),
            name = "CustomSphere",
        )
        val uploadModel = MeshUploadEncoder.parseCollada(sphereDae.daeBytes, "CustomSphere.dae")
        val llMeshBytes = MeshUploadEncoder.encodeMultiLodPackage(uploadModel).llMeshBytes
        val expectedHighTris = LlMesh.decode(llMeshBytes, preferred = "high_lod").faces.sumOf { it.indices.size / 3 }
        val boxTris = PrimVolume.build(PrimParams()).faces.sumOf { it.indices.size / 3 }
        assertTrue(expectedHighTris > boxTris * 4)

        val meshAssetId = UUID.fromString("55555555-aaaa-bbbb-cccc-666666666666")
        val meshPrim = SimObject(
            localId = 5001L,
            fullId = UUID(0L, 5001L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            sculpt = SculptInfo(assetId = meshAssetId, type = 5),
        )
        val meshProvider: (UUID) -> ByteArray? = { id -> if (id == meshAssetId) llMeshBytes else null }

        // Single .dae uses decoded LLMesh geometry with no fallback warnings
        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(meshPrim),
            output = singleOut,
            meshBytesProvider = meshProvider,
        )
        assertEquals(expectedHighTris, singleSummary.triangleCount)
        assertTrue("Expected no fallback warnings, got ${singleSummary.warnings}", singleSummary.warnings.isEmpty())

        // LOD ZIP uses decoded LLMesh geometry across all 4 LODs + physics hull
        val cacheDir = Files.createTempDirectory("offline_collada_llmesh_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val zipSummary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = listOf(meshPrim),
                output = zipOut,
                cacheDir = cacheDir,
                meshBytesProvider = meshProvider,
            )
            assertEquals(5, zipSummary.fileCount)
            assertEquals(expectedHighTris, zipSummary.triangleCount)
            assertTrue("Expected no fallback warnings, got ${zipSummary.warnings}", zipSummary.warnings.isEmpty())

            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                }
            }
            assertEquals(
                setOf("high_lod.dae", "medium_lod.dae", "low_lod.dae", "lowest_lod.dae", "physics_convex.dae"),
                entries.keys,
            )
            val highModel = MeshUploadEncoder.parseCollada(entries.getValue("high_lod.dae"), "high_lod.dae")
            val lowModel = MeshUploadEncoder.parseCollada(entries.getValue("lowest_lod.dae"), "lowest_lod.dae")
            assertEquals(expectedHighTris, highModel.totalTriangles)
            assertTrue(lowModel.totalTriangles < highModel.totalTriangles)
        } finally {
            val _ = cacheDir.deleteRecursively()
        }

        // Pre-flight face-limit inspection uses decoded custom mesh (9 faces triggers warning)
        val nineFaces = List(9) { idx ->
            MeshFace(
                faceIndex = idx,
                positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                indices = intArrayOf(0, 1, 2),
            )
        }
        val preflightWarnings = OfflineColladaExportHelper.inspectFaceLimitWarnings(
            prims = listOf(meshPrim),
            decodedMeshProvider = { id, _ ->
                if (id == meshAssetId) LlMesh.Decoded("high_lod", nineFaces, hasSkin = false) else null
            },
        )
        assertTrue(preflightWarnings.any { it.contains("9") && it.contains("8") })
    }

    @Test
    fun sculptPrimResolvesViaJ2kDecoderAndSculptBuildAcrossSingleDaeAndLodZip() {
        val size = 32
        val rgb = ByteArray(size * size * 3)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val p = (y * size + x) * 3
                rgb[p] = ((x * 255) / (size - 1)).toByte()
                rgb[p + 1] = ((y * 255) / (size - 1)).toByte()
                rgb[p + 2] = 128.toByte()
            }
        }
        val sculptJ2k = J2kEncoder.encodeCodestream(rgb, size, size, components = 3, levels = 1)
        val decodedImage = J2kDecoder.decode(sculptJ2k)
        val expectedHighTris = Sculpt.build(decodedImage, sculptType = 3, maxGrid = 32).indices.size / 3

        val sculptAssetId = UUID.fromString("77777777-aaaa-bbbb-cccc-888888888888")
        val sculptPrim = SimObject(
            localId = 5002L,
            fullId = UUID(0L, 5002L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            sculpt = SculptInfo(assetId = sculptAssetId, type = 3),
        )
        val sculptProvider: (UUID) -> ByteArray? = { id -> if (id == sculptAssetId) sculptJ2k else null }

        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(sculptPrim),
            output = singleOut,
            sculptBytesProvider = sculptProvider,
        )
        assertEquals(expectedHighTris, singleSummary.triangleCount)
        assertTrue("Expected no fallback warnings, got ${singleSummary.warnings}", singleSummary.warnings.isEmpty())

        val cacheDir = Files.createTempDirectory("offline_collada_sculpt_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val zipSummary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = listOf(sculptPrim),
                output = zipOut,
                cacheDir = cacheDir,
                sculptBytesProvider = sculptProvider,
            )
            assertEquals(5, zipSummary.fileCount)
            assertEquals(expectedHighTris, zipSummary.triangleCount)
            assertTrue("Expected no fallback warnings, got ${zipSummary.warnings}", zipSummary.warnings.isEmpty())
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun missingOrCorruptMeshAndSculptAssetsFallBackWithClearWarnings() {
        val missingMeshId = UUID.fromString("10101010-aaaa-bbbb-cccc-202020202020")
        val corruptSculptId = UUID.fromString("30303030-aaaa-bbbb-cccc-404040404040")
        val missingMeshPrim = SimObject(
            localId = 6001L,
            fullId = UUID(0L, 6001L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            sculpt = SculptInfo(assetId = missingMeshId, type = 5),
        )
        val corruptSculptPrim = SimObject(
            localId = 6002L,
            fullId = UUID(0L, 6002L),
            position = Vec3(2f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            sculpt = SculptInfo(assetId = corruptSculptId, type = 1),
        )
        val corruptSculptProvider: (UUID) -> ByteArray? = { id ->
            if (id == corruptSculptId) byteArrayOf(1, 2, 3, 4) else null
        }

        val preflightWarnings = OfflineColladaExportHelper.inspectFaceLimitWarnings(
            prims = listOf(missingMeshPrim, corruptSculptPrim),
            sculptBytesProvider = corruptSculptProvider,
        )
        assertTrue(preflightWarnings.any { it.contains(missingMeshId.toString()) && it.contains("missing") })
        assertTrue(
            preflightWarnings.any { it.contains(corruptSculptId.toString()) && it.contains("could not be decoded") },
        )

        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(missingMeshPrim, corruptSculptPrim),
            output = singleOut,
            sculptBytesProvider = corruptSculptProvider,
        )
        val expectedFallbackTris = PrimVolume.build(PrimParams()).faces.sumOf { it.indices.size / 3 } * 2
        assertEquals(expectedFallbackTris, singleSummary.triangleCount)
        assertTrue(singleSummary.warnings.any { it.contains(missingMeshId.toString()) && it.contains("missing") })
        assertTrue(
            singleSummary.warnings.any {
                it.contains(corruptSculptId.toString()) && it.contains("could not be decoded")
            },
        )
    }

    @Test
    fun pbrMaterialsBundleBaseColorTexturesInLodZipAndSurfaceWarningsInSingleDaeAndPreflight() {
        val matId = UUID.fromString("99999999-aaaa-bbbb-cccc-000000000001")
        val pbrBaseTexId = UUID.fromString("99999999-aaaa-bbbb-cccc-000000000002")
        val fakePng = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
            0x09,
            0x08,
            0x07,
            0x06,
        )
        val baseMaterial = GltfMaterial(
            baseColor = floatArrayOf(0.25f, 0.5f, 0.75f, 1f),
            metallicFactor = 0.9f,
            roughnessFactor = 0.2f,
            emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
            alphaMode = AlphaMode.MASK,
            textures = mapOf(TextureSlot.BASE_COLOR to pbrBaseTexId),
        )
        val prim = SimObject(
            localId = 7001L,
            fullId = UUID(0L, 7001L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            materialIds = listOf(matId),
        )
        val baseMatProvider: (UUID) -> GltfMaterial? = { id -> if (id == matId) baseMaterial else null }
        val overrideProvider: (Long) -> Map<Int, MaterialOverride>? = { localId ->
            if (localId == 7001L) {
                mapOf(0 to MaterialOverride(emissive = floatArrayOf(0.4f, 0.2f, 0.1f)))
            } else {
                null
            }
        }
        val pngReader: (UUID) -> ByteArray? = { id -> if (id == pbrBaseTexId) fakePng else null }

        // Pre-flight surfaces lossy-PBR warning + standalone .dae local texture warning
        val preflightWarnings = OfflineColladaExportHelper.inspectFaceLimitWarnings(
            prims = listOf(prim),
            baseMaterialProvider = baseMatProvider,
            materialOverridesProvider = overrideProvider,
            format = OfflineColladaExportFormat.SINGLE_DAE,
            localTexturePngReader = pngReader,
        )
        assertTrue(preflightWarnings.any { it.contains("metallic/roughness") && it.contains("MASK alpha mode") })
        assertTrue(preflightWarnings.any { it.contains("Standalone .dae") && it.contains("1 local texture") })

        // Single .dae maps PBR emissive override, omits <library_images>, and surfaces both warnings
        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = listOf(prim),
            output = singleOut,
            localTexturePngReader = pngReader,
            baseMaterialProvider = baseMatProvider,
            materialOverridesProvider = overrideProvider,
        )
        val singleXml = singleOut.toString(Charsets.UTF_8.name())
        assertTrue(singleXml.contains("<emission><color sid=\"emission\">0.4 0.2 0.1 1</color></emission>"))
        assertFalse(singleXml.contains("<library_images>"))
        assertTrue(singleSummary.warnings.any { it.contains("metallic/roughness") })
        assertTrue(singleSummary.warnings.any { it.contains("Standalone .dae") })

        // LOD ZIP bundles PBR BASE_COLOR texture PNG and references it in high_lod.dae
        val cacheDir = Files.createTempDirectory("offline_collada_pbr_zip_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val zipSummary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = listOf(prim),
                output = zipOut,
                cacheDir = cacheDir,
                localTexturePngReader = pngReader,
                baseMaterialProvider = baseMatProvider,
                materialOverridesProvider = overrideProvider,
            )
            assertEquals(6, zipSummary.fileCount)
            assertTrue(zipSummary.warnings.any { it.contains("metallic/roughness") })
            assertFalse(zipSummary.warnings.any { it.contains("Standalone .dae") })

            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                }
            }
            val expectedTexEntry = "textures/$pbrBaseTexId.png"
            assertTrue(expectedTexEntry in entries)
            assertArrayEquals(fakePng, entries[expectedTexEntry])
            val highXml = entries.getValue("high_lod.dae").toString(Charsets.UTF_8)
            assertTrue(highXml.contains("<init_from>$expectedTexEntry</init_from>"))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun foliagePreflightSingleDaeAndLodZipExportProceduralTreeAndGrassMeshes() {
        val state = OfflineBuildStudioState()
        val tree = state.createFoliage(pcode = PCode.TREE, speciesId = 1)
        val grass = state.createFoliage(pcode = PCode.GRASS, speciesId = 0)
        val foliagePrims = listOf(tree, grass)

        // Preflight must inspect real foliage faces (2 for tree, 1 for grass), not fallback box/prim params.
        val nineFaceParams = makeNineFaceCutHollowPrim().params
        val treeWithNineFaceParams = tree.copy(params = nineFaceParams)
        val grassWithNineFaceParams = grass.copy(params = nineFaceParams)
        val preflight = OfflineColladaExportHelper.inspectPreflightWarnings(
            prims = listOf(treeWithNineFaceParams, grassWithNineFaceParams),
        )
        assertTrue(
            "Expected no face-limit warning for foliage objects, got ${preflight.baseWarnings}",
            preflight.baseWarnings.isEmpty(),
        )

        // Single .dae export writes procedural tree (2 faces) and grass (1 face) with species default tints.
        val expectedTreeHigh = FoliageMeshGenerator.build(tree, detailTier = 3, heightmap = null)
        val expectedGrassHigh = FoliageMeshGenerator.build(grass, detailTier = 3, heightmap = null)
        assertEquals(2, expectedTreeHigh.size)
        assertEquals(1, expectedGrassHigh.size)
        val expectedHighTris = (expectedTreeHigh + expectedGrassHigh).sumOf { it.indices.size / 3 }
        val plainBoxTris = PrimVolume.build(PrimParams()).faces.sumOf { it.indices.size / 3 } * 2
        assertTrue(expectedHighTris != plainBoxTris)

        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = foliagePrims,
            output = singleOut,
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        )
        val singleBytes = singleOut.toByteArray()
        assertEquals(2, singleSummary.primCount)
        assertEquals(2, singleSummary.geometryCount)
        assertEquals(expectedHighTris, singleSummary.triangleCount)
        val singleValidation = PrimToColladaExporter.validateCollada(singleBytes, assetName = "FoliageSingle")
        assertEquals(3, singleValidation.parsedPrimitiveCount) // 2 tree faces + 1 grass face (not 12 box faces)
        assertEquals(expectedHighTris, singleValidation.totalTriangles)
        assertTrue(singleValidation.diagnostics.isHealthy)

        val gltf = ColladaToGltfConverter.convert(singleBytes, "FoliageSingle.dae")
        val oakSpec = FoliageMeshGenerator.treeSpecies(1)
        val grassSpec = FoliageMeshGenerator.grassSpecies(0)
        assertEquals(3, gltf.materials.size)
        assertEquals(oakSpec.trunkColor[0], gltf.materials[0].baseColorFactor[0], 1e-3f)
        assertEquals(oakSpec.foliageColor[1], gltf.materials[1].baseColorFactor[1], 1e-3f)
        assertEquals(grassSpec.grassColor[1], gltf.materials[2].baseColorFactor[1], 1e-3f)

        // 4-LOD ZIP export uses native foliage detail tiers 3..0 and emits non-empty physics_convex.dae.
        val expectedTrisByTier = (0..3).associateWith { tier ->
            (
                FoliageMeshGenerator.build(tree, detailTier = tier, heightmap = null) +
                    FoliageMeshGenerator.build(grass, detailTier = tier, heightmap = null)
                ).sumOf { it.indices.size / 3 }
        }
        assertTrue(expectedTrisByTier.getValue(3) > expectedTrisByTier.getValue(2))
        assertTrue(expectedTrisByTier.getValue(2) > expectedTrisByTier.getValue(1))
        assertTrue(expectedTrisByTier.getValue(1) > expectedTrisByTier.getValue(0))

        val cacheDir = Files.createTempDirectory("offline_collada_foliage_zip_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val zipSummary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = foliagePrims,
                output = zipOut,
                cacheDir = cacheDir,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
            )
            assertEquals(5, zipSummary.fileCount)
            assertEquals(expectedTrisByTier.getValue(3), zipSummary.triangleCount)

            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                }
            }
            val tierEntries = listOf(
                3 to "high_lod.dae",
                2 to "medium_lod.dae",
                1 to "low_lod.dae",
                0 to "lowest_lod.dae",
            )
            for ((tier, entryName) in tierEntries) {
                val daeBytes = entries.getValue(entryName)
                val validation = PrimToColladaExporter.validateCollada(daeBytes, assetName = entryName)
                assertEquals("$entryName face count", 3, validation.parsedPrimitiveCount)
                assertEquals("$entryName triangle count", expectedTrisByTier.getValue(tier), validation.totalTriangles)
                assertTrue("$entryName diagnostics unhealthy", validation.diagnostics.isHealthy)
            }
            val physicsBytes = entries.getValue("physics_convex.dae")
            assertTrue(physicsBytes.isNotEmpty())
            val physicsValidation = PrimToColladaExporter.validateCollada(physicsBytes, assetName = "physics_convex.dae")
            assertTrue(physicsValidation.totalTriangles > 0)
            assertTrue(physicsValidation.diagnostics.isHealthy)
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun partialSelectionWithUnselectedRotatedRootPreservesWorldTransformsAcrossExportModes() {
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val root = SimObject(
            localId = 100L,
            parentId = 0L,
            fullId = UUID(0L, 100L),
            position = Vec3(10f, 20f, 30f),
            rotation = rot90Z,
            scale = Vec3(2f, 2f, 0.5f),
            params = PrimParams(),
        )
        val childA = SimObject(
            localId = 101L,
            parentId = 100L,
            fullId = UUID(0L, 101L),
            position = Vec3(2f, 0f, 1f), // rotated +90 deg Z -> world (10, 22, 31)
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val childB = SimObject(
            localId = 102L,
            parentId = 100L,
            fullId = UUID(0L, 102L),
            position = Vec3(0f, 3f, 0f), // rotated +90 deg Z -> world (7, 20, 30)
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 0),
        )
        val allPrims = listOf(root, childA, childB)
        val selectedPrims = OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = listOf(101L, 102L),
            scope = OfflineColladaExportScope.SELECTED,
        )
        assertEquals(listOf(101L, 102L), selectedPrims.map { it.localId })

        fun childElements(parent: Element, tag: String): List<Element> {
            val out = ArrayList<Element>()
            var child = parent.firstChild
            while (child != null) {
                if (child is Element && child.tagName == tag) {
                    val _ = out.add(child)
                }
                child = child.nextSibling
            }
            return out
        }

        fun parseMatrix(nodeEl: Element): FloatArray {
            val matEl = childElements(nodeEl, "matrix").first()
            return matEl.textContent.trim().split(Regex("\\s+")).map { it.toFloat() }.toFloatArray()
        }

        fun assertPartialDaePreservesRootFrame(daeBytes: ByteArray, label: String) {
            val xml = daeBytes.toString(Charsets.UTF_8)
            assertFalse("$label must not export unselected root geometry", xml.contains("prim_100"))
            val factory = DocumentBuilderFactory.newInstance()
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(daeBytes))
            val scene = doc.getElementsByTagName("visual_scene").item(0) as Element
            val topNodes = childElements(scene, "node")
            assertEquals("$label top node count", 1, topNodes.size)
            assertEquals("$label root id", "linkset_root", topNodes[0].getAttribute("id"))
            val rootMat = parseMatrix(topNodes[0])
            assertEquals("$label root X", 10f, rootMat[3], 1e-3f)
            assertEquals("$label root Y", 20f, rootMat[7], 1e-3f)
            assertEquals("$label root Z", 30f, rootMat[11], 1e-3f)
            val childNodes = childElements(topNodes[0], "node")
            assertEquals("$label child count", 2, childNodes.size)
            val childAMat = parseMatrix(childNodes[0])
            val worldX = rootMat[0] * childAMat[3] + rootMat[1] * childAMat[7] + rootMat[2] * childAMat[11] + rootMat[3]
            val worldY = rootMat[4] * childAMat[3] + rootMat[5] * childAMat[7] + rootMat[6] * childAMat[11] + rootMat[7]
            val worldZ = rootMat[8] * childAMat[3] + rootMat[9] * childAMat[7] + rootMat[10] * childAMat[11] + rootMat[11]
            assertEquals("$label child A world X", 10f, worldX, 1e-3f)
            assertEquals("$label child A world Y", 22f, worldY, 1e-3f)
            assertEquals("$label child A world Z", 31f, worldZ, 1e-3f)
        }

        // 1. Single DAE stream
        val singleOut = ByteArrayOutputStream()
        val singleSummary = OfflineColladaExportHelper.exportSingleDaeToStream(
            prims = selectedPrims,
            output = singleOut,
            allScenePrims = allPrims,
        )
        assertEquals(2, singleSummary.primCount)
        assertEquals(2, singleSummary.geometryCount)
        assertPartialDaePreservesRootFrame(singleOut.toByteArray(), "single.dae")

        // 2. LOD ZIP stream and staged cache file
        val cacheDir = Files.createTempDirectory("offline_collada_partial_root_").toFile()
        try {
            val zipOut = ByteArrayOutputStream()
            val zipSummary = OfflineColladaExportHelper.exportLodZipToStream(
                prims = selectedPrims,
                output = zipOut,
                cacheDir = cacheDir,
                allScenePrims = allPrims,
            )
            assertEquals(2, zipSummary.primCount)
            assertEquals(5, zipSummary.fileCount)
            val zipEntries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zipOut.toByteArray())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    zipEntries[entry.name] = zis.readBytes()
                    zis.closeEntry()
                }
            }
            assertPartialDaePreservesRootFrame(zipEntries.getValue("high_lod.dae"), "zip high_lod.dae")
            assertPartialDaePreservesRootFrame(zipEntries.getValue("physics_convex.dae"), "zip physics_convex.dae")

            val staged = OfflineColladaExportHelper.stageExportToCacheFile(
                prims = selectedPrims,
                format = OfflineColladaExportFormat.SINGLE_DAE,
                cacheDir = cacheDir,
                allScenePrims = allPrims,
            )
            assertPartialDaePreservesRootFrame(staged.file.readBytes(), "staged single.dae")
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }
}

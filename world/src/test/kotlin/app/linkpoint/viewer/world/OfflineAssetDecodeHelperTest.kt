package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.J2kNativeDecoder
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotQuat
import app.linkpoint.viewer.data.SnapshotVec3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.UUID
import java.util.zip.Deflater

class OfflineAssetDecodeHelperTest {

    @Test
    fun policyDerivesBudgetsFromAssetStreamingTierAcrossAllDeviceTiers() {
        val constrained = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.CONSTRAINED)
        assertEquals(64, constrained.sculptMaxDimension)
        assertEquals(AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels, constrained.sculptMaxSourcePixels)
        assertEquals("medium_lod", constrained.preferredMeshLod)
        assertEquals(LlMesh.CONSTRAINED_MAX_INFLATED_BYTES, constrained.meshMaxInflatedBytes)

        val standard = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.STANDARD)
        assertEquals(64, standard.sculptMaxDimension)
        assertEquals(AssetStreamingTier.STANDARD.sculptMaxSourcePixels, standard.sculptMaxSourcePixels)
        assertEquals("high_lod", standard.preferredMeshLod)
        assertEquals(LlMesh.DEFAULT_MAX_INFLATED_BYTES, standard.meshMaxInflatedBytes)

        val highEnd = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.HIGH_END)
        assertEquals(64, highEnd.sculptMaxDimension)
        assertEquals(AssetStreamingTier.STANDARD.sculptMaxSourcePixels, highEnd.sculptMaxSourcePixels)
        assertEquals("high_lod", highEnd.preferredMeshLod)
        assertEquals(LlMesh.DEFAULT_MAX_INFLATED_BYTES, highEnd.meshMaxInflatedBytes)
    }

    @Test
    fun decodeSculptUsesDiscardLevelsAndDownsamplesLinearDataTo64x64() {
        val j2k1024 = minimalJ2kCodestreamHeader(width = 1024, height = 1024)
        assertEquals(4, J2kHeader.discardLevelsFor(j2k1024, 64))

        val recordedDiscards = ArrayList<Int>()
        val recordedMaxPixels = ArrayList<Long>()
        val prevNative = J2kDecoder.currentNativeDecoder()
        try {
            // Case 1: Native decoder honors discardLevels = 4 -> 64x64 directly.
            J2kDecoder.installNativeDecoder(
                J2kNativeDecoder { bytes, discardLevels, maxSourcePixels ->
                    val _ = recordedDiscards.add(discardLevels)
                    val _ = recordedMaxPixels.add(maxSourcePixels)
                    val (w, h) = J2kHeader.size(bytes) ?: error("Invalid J2K header")
                    val outW = (w shr discardLevels).coerceAtLeast(1)
                    val outH = (h shr discardLevels).coerceAtLeast(1)
                    J2kImage(
                        width = outW,
                        height = outH,
                        components = 3,
                        data = ByteArray(outW * outH * 3) { 0x60.toByte() },
                    )
                },
            )

            val constrainedPolicy = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.CONSTRAINED)
            val decoded = OfflineAssetDecoder.decodeSculpt(j2k1024, constrainedPolicy)
            assertNotNull(decoded)
            assertEquals(64, decoded!!.width)
            assertEquals(64, decoded.height)
            assertEquals(listOf(4), recordedDiscards)
            assertEquals(listOf(AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels), recordedMaxPixels)

            // Case 2: Decoder returns 128x128 (e.g. fewer wavelet levels than requested) ->
            // post-decode downsampleToMaxDimension caps it at 64x64 with linear RGB averaging.
            J2kDecoder.installNativeDecoder(
                J2kNativeDecoder { _, _, _ ->
                    val data = ByteArray(128 * 128 * 3)
                    for (i in 0 until 128 * 128) {
                        data[i * 3] = 200.toByte()
                        data[i * 3 + 1] = 100.toByte()
                        data[i * 3 + 2] = 50.toByte()
                    }
                    J2kImage(width = 128, height = 128, components = 3, data = data)
                },
            )
            val downsampled = OfflineAssetDecoder.decodeSculpt(j2k1024, constrainedPolicy)
            assertNotNull(downsampled)
            assertEquals(64, downsampled!!.width)
            assertEquals(64, downsampled.height)
            // Linear box filter on constant (200, 100, 50) preserves exact linear XYZ coordinates
            // without tangent-normal renormalization or sRGB gamma conversion.
            assertEquals(200, downsampled.data[0].toInt() and 0xFF)
            assertEquals(100, downsampled.data[1].toInt() and 0xFF)
            assertEquals(50, downsampled.data[2].toInt() and 0xFF)
        } finally {
            J2kDecoder.installNativeDecoder(prevNative)
        }
    }

    @Test
    fun decodeSculptAndMeshPropagateCancellationException() {
        val j2k64 = minimalJ2kCodestreamHeader(width = 64, height = 64)
        val policy = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.STANDARD)
        try {
            val _ = OfflineAssetDecoder.decodeSculpt(
                bytes = j2k64,
                maxSourcePixels = policy.sculptMaxSourcePixels,
                maxDimension = policy.sculptMaxDimension,
                j2kDecode = { _, _, _ -> throw CancellationException("cancelled during sculpt decode") },
            )
            fail("Expected CancellationException to propagate from decodeSculpt")
        } catch (_: CancellationException) {
            // Expected.
        }

        try {
            val _ = OfflineAssetDecoder.decodeMesh(
                bytes = byteArrayOf(1, 2, 3),
                preferredLod = policy.preferredMeshLod,
                maxInflatedBytes = policy.meshMaxInflatedBytes,
                meshDecode = { _, _, _ -> throw CancellationException("cancelled during mesh decode") },
            )
            fail("Expected CancellationException to propagate from decodeMesh")
        } catch (_: CancellationException) {
            // Expected.
        }
    }

    @Test
    fun decodeMeshSelectsTierLodEnforcesInflationCapAndPreservesFallbackOrder() {
        val multiLodMesh = buildMultiLodMeshAsset(lods = listOf("high_lod", "medium_lod"))
        val highOnlyMesh = buildMultiLodMeshAsset(lods = listOf("high_lod"))
        val over16MiBMesh = buildOversizedMeshAsset(
            lod = "high_lod",
            extraPaddingBytes = LlMesh.CONSTRAINED_MAX_INFLATED_BYTES + 4096,
        )

        val constrainedPolicy = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.CONSTRAINED)
        val standardPolicy = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.STANDARD)
        val highEndPolicy = OfflineAssetDecodePolicy.forDeviceTier(DeviceTier.HIGH_END)

        assertEquals("medium_lod", OfflineAssetDecoder.decodeMesh(multiLodMesh, constrainedPolicy)?.lod)
        assertEquals("high_lod", OfflineAssetDecoder.decodeMesh(multiLodMesh, standardPolicy)?.lod)
        assertEquals("high_lod", OfflineAssetDecoder.decodeMesh(multiLodMesh, highEndPolicy)?.lod)

        // When medium_lod is absent, LlMesh.decode fallback order still falls back to high_lod.
        assertEquals("high_lod", OfflineAssetDecoder.decodeMesh(highOnlyMesh, constrainedPolicy)?.lod)

        // Inflated block > 16 MiB is rejected on CONSTRAINED but accepted on STANDARD and HIGH_END.
        assertNull(OfflineAssetDecoder.decodeMesh(over16MiBMesh, constrainedPolicy))
        assertEquals("high_lod", OfflineAssetDecoder.decodeMesh(over16MiBMesh, standardPolicy)?.lod)
        assertEquals("high_lod", OfflineAssetDecoder.decodeMesh(over16MiBMesh, highEndPolicy)?.lod)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun buildStudioAsyncAssetResolverPassesSharedPolicyBudgetsAcrossAllTiers() = runTest {
        val expectedPerTier = listOf(
            Triple(
                DeviceTier.CONSTRAINED,
                "medium_lod",
                Pair(LlMesh.CONSTRAINED_MAX_INFLATED_BYTES, AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels),
            ),
            Triple(
                DeviceTier.STANDARD,
                "high_lod",
                Pair(LlMesh.DEFAULT_MAX_INFLATED_BYTES, AssetStreamingTier.STANDARD.sculptMaxSourcePixels),
            ),
            Triple(
                DeviceTier.HIGH_END,
                "high_lod",
                Pair(LlMesh.DEFAULT_MAX_INFLATED_BYTES, AssetStreamingTier.STANDARD.sculptMaxSourcePixels),
            ),
        )

        val validMesh = LlMesh.decode(buildMultiLodMeshAsset(lods = listOf("high_lod")))
        val validSculpt = J2kImage(width = 32, height = 32, components = 3, data = ByteArray(32 * 32 * 3))

        for ((tier, expectedLod, expectedCaps) in expectedPerTier) {
            val (expectedMaxInflated, expectedMaxSourcePixels) = expectedCaps
            val meshId = UUID.randomUUID()
            val sculptId = UUID.randomUUID()
            var observedLod: String? = null
            var observedMaxInflated: Int? = null
            var observedSculptMaxPixels: Long? = null

            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolver = BuildStudioAsyncAssetResolver(
                projectMeshBytesProvider = { id -> if (id == meshId) byteArrayOf(1, 2, 3) else null },
                projectSculptBytesProvider = { id -> if (id == sculptId) byteArrayOf(4, 5, 6) else null },
                deviceTierProvider = { tier },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                meshDecoder = { _, lod, maxInflated ->
                    observedLod = lod
                    observedMaxInflated = maxInflated
                    validMesh
                },
                sculptDecoder = { _, maxSourcePixels ->
                    observedSculptMaxPixels = maxSourcePixels
                    validSculpt
                },
            )

            val objects = listOf(
                SimObject(localId = 1L, pcode = PCode.PRIM, sculpt = SculptInfo(assetId = meshId, type = 5)),
                SimObject(localId = 2L, pcode = PCode.PRIM, sculpt = SculptInfo(assetId = sculptId, type = 1)),
            )

            var summary: BuildStudioResolvedAssetsSummary? = null
            val job = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { summary = it },
            )
            assertNotNull(job)
            advanceUntilIdle()

            assertEquals(BuildStudioResolvedAssetsSummary(meshesResolved = 1, sculptsResolved = 1), summary)
            assertEquals("Wrong preferred mesh LOD for $tier", expectedLod, observedLod)
            assertEquals("Wrong mesh maxInflatedBytes for $tier", expectedMaxInflated, observedMaxInflated)
            assertEquals("Wrong sculpt maxSourcePixels for $tier", expectedMaxSourcePixels, observedSculptMaxPixels)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun buildStudioAsyncAssetResolverDefaultDecodersCapSculptTo64x64AndSelectTierLod() = runTest {
        val j2k1024 = minimalJ2kCodestreamHeader(width = 1024, height = 1024)
        val multiLodMesh = buildMultiLodMeshAsset(lods = listOf("high_lod", "medium_lod"))
        val recordedDiscards = ArrayList<Int>()
        val recordedMaxPixels = ArrayList<Long>()
        val prevNative = J2kDecoder.currentNativeDecoder()
        try {
            J2kDecoder.installNativeDecoder(
                J2kNativeDecoder { bytes, discardLevels, maxSourcePixels ->
                    val _ = recordedDiscards.add(discardLevels)
                    val _ = recordedMaxPixels.add(maxSourcePixels)
                    val (w, h) = J2kHeader.size(bytes) ?: error("Invalid J2K header")
                    val outW = (w shr discardLevels).coerceAtLeast(1)
                    val outH = (h shr discardLevels).coerceAtLeast(1)
                    J2kImage(width = outW, height = outH, components = 3, data = ByteArray(outW * outH * 3))
                },
            )

            val tiers = listOf(
                DeviceTier.CONSTRAINED to "medium_lod",
                DeviceTier.STANDARD to "high_lod",
                DeviceTier.HIGH_END to "high_lod",
            )

            for ((tier, expectedLod) in tiers) {
                val meshId = UUID.randomUUID()
                val sculptId = UUID.randomUUID()
                val dispatcher = StandardTestDispatcher(testScheduler)
                val resolver = BuildStudioAsyncAssetResolver(
                    projectMeshBytesProvider = { id -> if (id == meshId) multiLodMesh else null },
                    projectSculptBytesProvider = { id -> if (id == sculptId) j2k1024 else null },
                    deviceTierProvider = { tier },
                    ioDispatcher = dispatcher,
                    mainDispatcher = dispatcher,
                )
                val objects = listOf(
                    SimObject(localId = 1L, pcode = PCode.PRIM, sculpt = SculptInfo(assetId = meshId, type = 5)),
                    SimObject(localId = 2L, pcode = PCode.PRIM, sculpt = SculptInfo(assetId = sculptId, type = 1)),
                )
                val job = resolver.scheduleResolution(scope = this, objects = objects, onResolved = {})
                assertNotNull(job)
                advanceUntilIdle()

                val decodedMesh = resolver.peekMesh(meshId)
                assertNotNull("Expected decoded mesh for $tier", decodedMesh)
                assertEquals(expectedLod, decodedMesh!!.lod)

                val decodedSculpt = resolver.peekSculpt(sculptId)
                assertNotNull("Expected decoded sculpt for $tier", decodedSculpt)
                assertTrue("Sculpt width must be <= 64 for $tier", decodedSculpt!!.width <= 64)
                assertTrue("Sculpt height must be <= 64 for $tier", decodedSculpt.height <= 64)
                assertEquals(64, decodedSculpt.width)
                assertEquals(64, decodedSculpt.height)
            }

            assertEquals(listOf(4, 4, 4), recordedDiscards)
            assertEquals(
                listOf(
                    AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels,
                    AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
                    AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
                ),
                recordedMaxPixels,
            )
        } finally {
            J2kDecoder.installNativeDecoder(prevNative)
        }
    }

    @Test
    fun offlineDressingRoomAssetLoaderAppliesSharedPolicyAndDefaultsToStandard() {
        val cacheDir: File = Files.createTempDirectory("offline_decode_helper_test").toFile()
        val prevNative = J2kDecoder.currentNativeDecoder()
        try {
            val cache = AssetCacheManager(cacheDir, initialGridKey = "agni")
            val multiLodMeshId = UUID.randomUUID()
            val oversizedMeshId = UUID.randomUUID()
            val sculptId = UUID.randomUUID()

            val multiLodMesh = buildMultiLodMeshAsset(lods = listOf("high_lod", "medium_lod"))
            val oversizedMesh = buildOversizedMeshAsset(
                lod = "high_lod",
                extraPaddingBytes = LlMesh.CONSTRAINED_MAX_INFLATED_BYTES + 4096,
            )
            val j2k1024 = minimalJ2kCodestreamHeader(width = 1024, height = 1024)

            cache.meshesAssets.put("mesh_$multiLodMeshId", multiLodMesh)
            cache.meshesAssets.put("mesh_$oversizedMeshId", oversizedMesh)
            cache.textures.put("tex_$sculptId", j2k1024)

            val snapshot = OutfitAppearanceSnapshot(
                folderId = UUID.randomUUID(),
                gridKey = "agni",
                capturedAtMs = 1_700_000_000_000L,
                avatarId = UUID.randomUUID(),
                attachments = listOf(
                    SnapshotAttachment(
                        localId = 10L,
                        parentId = 0L,
                        fullId = UUID.randomUUID(),
                        attachmentPoint = 1,
                        position = SnapshotVec3(0f, 0f, 0f),
                        rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                        scale = SnapshotVec3(1f, 1f, 1f),
                        sculptAssetId = multiLodMeshId,
                        sculptType = 5,
                        textureEntryBytes = ByteArray(0),
                        materialIds = emptyList(),
                        primParams = PrimParams(),
                    ),
                    SnapshotAttachment(
                        localId = 11L,
                        parentId = 0L,
                        fullId = UUID.randomUUID(),
                        attachmentPoint = 2,
                        position = SnapshotVec3(0f, 0f, 0f),
                        rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                        scale = SnapshotVec3(1f, 1f, 1f),
                        sculptAssetId = oversizedMeshId,
                        sculptType = 5,
                        textureEntryBytes = ByteArray(0),
                        materialIds = emptyList(),
                        primParams = PrimParams(),
                    ),
                    SnapshotAttachment(
                        localId = 12L,
                        parentId = 0L,
                        fullId = UUID.randomUUID(),
                        attachmentPoint = 3,
                        position = SnapshotVec3(0f, 0f, 0f),
                        rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                        scale = SnapshotVec3(1f, 1f, 1f),
                        sculptAssetId = sculptId,
                        sculptType = 1,
                        textureEntryBytes = ByteArray(0),
                        materialIds = emptyList(),
                        primParams = PrimParams(),
                    ),
                ),
            )

            val recordedDiscards = ArrayList<Int>()
            val recordedMaxPixels = ArrayList<Long>()
            J2kDecoder.installNativeDecoder(
                J2kNativeDecoder { bytes, discardLevels, maxSourcePixels ->
                    val _ = recordedDiscards.add(discardLevels)
                    val _ = recordedMaxPixels.add(maxSourcePixels)
                    val (w, h) = J2kHeader.size(bytes) ?: error("Invalid J2K header")
                    val outW = (w shr discardLevels).coerceAtLeast(1)
                    val outH = (h shr discardLevels).coerceAtLeast(1)
                    J2kImage(width = outW, height = outH, components = 3, data = ByteArray(outW * outH * 3))
                },
            )

            // Backward-compatible default argument (deviceTier omitted -> DeviceTier.STANDARD).
            val defaultLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = "agni",
                assetCacheManager = cache,
            )
            assertEquals("high_lod", defaultLoaded.meshes[multiLodMeshId]?.lod)
            assertEquals("high_lod", defaultLoaded.meshes[oversizedMeshId]?.lod)
            val defaultSculpt = defaultLoaded.sculpts[sculptId]
            assertNotNull(defaultSculpt)
            assertEquals(64, defaultSculpt!!.width)
            assertEquals(64, defaultSculpt.height)
            // withoutTextureBuffers() retains the capped sculpt image.
            assertEquals(64, defaultLoaded.withoutTextureBuffers().sculpts[sculptId]?.width)

            // CONSTRAINED tier: medium_lod, 16 MiB cap rejects oversizedMeshId, sculpt capped at 64x64 with 4 MP limit.
            val constrainedLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = "agni",
                assetCacheManager = cache,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertEquals("medium_lod", constrainedLoaded.meshes[multiLodMeshId]?.lod)
            assertNull(
                "Mesh block exceeding 16 MiB must be rejected on DeviceTier.CONSTRAINED",
                constrainedLoaded.meshes[oversizedMeshId],
            )
            val constrainedSculpt = constrainedLoaded.sculpts[sculptId]
            assertNotNull(constrainedSculpt)
            assertEquals(64, constrainedSculpt!!.width)
            assertEquals(64, constrainedSculpt.height)

            // HIGH_END tier: high_lod, 32 MiB cap, sculpt capped at 64x64 with 16 MP limit.
            val highEndLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = "agni",
                assetCacheManager = cache,
                deviceTier = DeviceTier.HIGH_END,
            )
            assertEquals("high_lod", highEndLoaded.meshes[multiLodMeshId]?.lod)
            assertEquals("high_lod", highEndLoaded.meshes[oversizedMeshId]?.lod)
            val highEndSculpt = highEndLoaded.sculpts[sculptId]
            assertNotNull(highEndSculpt)
            assertEquals(64, highEndSculpt!!.width)
            assertEquals(64, highEndSculpt.height)

            assertEquals(listOf(4, 4, 4), recordedDiscards)
            assertEquals(
                listOf(
                    AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
                    AssetStreamingTier.CONSTRAINED.sculptMaxSourcePixels,
                    AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
                ),
                recordedMaxPixels,
            )
        } finally {
            J2kDecoder.installNativeDecoder(prevNative)
            val _ = cacheDir.deleteRecursively()
        }
    }

    /** Minimal valid J2K SOC + SIZ codestream header readable by [J2kHeader.size] and [J2kHeader.discardLevelsFor]. */
    private fun minimalJ2kCodestreamHeader(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        // SOC marker (0xFF4F)
        out.write(0xFF)
        out.write(0x4F)
        // SIZ marker (0xFF51)
        out.write(0xFF)
        out.write(0x51)
        // Lsiz = 38 + 3 * Csiz (Csiz = 3 -> 47)
        val lsiz = 38 + 3 * 3
        out.write((lsiz ushr 8) and 0xFF)
        out.write(lsiz and 0xFF)
        // Rsiz (2 bytes)
        out.write(0)
        out.write(0)
        // Xsiz, Ysiz, XOsiz, YOsiz, XTsiz, YTsiz, XTOsiz, YTOsiz
        val ints = intArrayOf(width, height, 0, 0, width, height, 0, 0)
        for (v in ints) {
            out.write(ByteBuffer.allocate(4).putInt(v).array())
        }
        // Csiz = 3
        out.write(0)
        out.write(3)
        // 3 components: Ssiz=7 (8-bit unsigned), XRsiz=1, YRsiz=1
        repeat(3) {
            out.write(7)
            out.write(1)
            out.write(1)
        }
        return out.toByteArray()
    }

    private class BinaryLlsdWriter {
        private val out = ByteArrayOutputStream()
        fun raw(vararg bytes: Int) = apply { bytes.forEach(out::write) }
        fun i32(v: Int) = apply { out.write(ByteBuffer.allocate(4).putInt(v).array()) }
        fun key(k: String) = apply {
            val _ = raw('k'.code).i32(k.length)
            out.write(k.toByteArray())
        }
        fun int(v: Int) = apply { val _ = raw('i'.code).i32(v) }
        fun real(v: Double) = apply {
            val _ = raw('r'.code)
            out.write(ByteBuffer.allocate(8).putDouble(v).array())
        }
        fun bin(b: ByteArray) = apply {
            val _ = raw('b'.code).i32(b.size)
            out.write(b)
        }
        fun map(n: Int) = raw('{'.code).i32(n)
        fun endMap() = raw('}'.code)
        fun arr(n: Int) = raw('['.code).i32(n)
        fun endArr() = raw(']'.code)
        fun bytes(): ByteArray = out.toByteArray()
    }

    private fun u16s(vararg values: Int): ByteArray {
        val out = ByteArrayOutputStream()
        for (v in values) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        return out.toByteArray()
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            out.write(buf, 0, deflater.deflate(buf))
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun buildSubmeshLlsd(extraPaddingBytes: Int = 0): ByteArray {
        val mapFields = if (extraPaddingBytes > 0) 6 else 5
        val writer = BinaryLlsdWriter().arr(1).map(mapFields)
            .key("Position").bin(u16s(0, 0, 0, 65535, 0, 0, 0, 65535, 0))
            .key("Normal").bin(u16s(32768, 32768, 65535, 32768, 32768, 65535, 32768, 32768, 65535))
            .key("TexCoord0").bin(u16s(0, 0, 65535, 0, 0, 65535))
            .key("TriangleList").bin(u16s(0, 1, 2))
            .key("PositionDomain").map(2)
            .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
            .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
            .endMap()
        if (extraPaddingBytes > 0) {
            val _ = writer.key("ExtraPadding").bin(ByteArray(extraPaddingBytes))
        }
        return writer.endMap().endArr().bytes()
    }

    private fun buildMultiLodMeshAsset(lods: List<String>): ByteArray {
        val blocks = lods.map { it to deflate(buildSubmeshLlsd()) }
        val header = BinaryLlsdWriter().map(blocks.size)
        var offset = 0
        for ((lod, block) in blocks) {
            val _ = header.key(lod).map(2).key("offset").int(offset).key("size").int(block.size).endMap()
            offset += block.size
        }
        val _ = header.endMap()
        val out = ByteArrayOutputStream()
        out.write(header.bytes())
        for ((_, block) in blocks) {
            out.write(block)
        }
        return out.toByteArray()
    }

    private fun buildOversizedMeshAsset(lod: String, extraPaddingBytes: Int): ByteArray {
        val block = deflate(buildSubmeshLlsd(extraPaddingBytes = extraPaddingBytes))
        val header = BinaryLlsdWriter().map(1)
            .key(lod).map(2).key("offset").int(0).key("size").int(block.size).endMap()
            .endMap()
            .bytes()
        return header + block
    }
}

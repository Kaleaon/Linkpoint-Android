package app.linkpoint.core.sim

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.TextureTransformOverride
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.util.XmlSupport
import app.linkpoint.core.viewerAssetUrl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.Locale
import java.util.Random
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class LocalGridOarCodecTest {

    @Test
    fun exportOarStreamsBoundedChunksAndPreservesArchiveAndCallerOwnership() {
        val texId = UUID.fromString("11111111-2222-4333-8444-555555555551")
        val meshId = UUID.fromString("11111111-2222-4333-8444-555555555552")
        val random = Random(71)
        val texture = ByteArray(1024 * 1024).also { random.nextBytes(it) }
        val mesh = ByteArray(513).also { random.nextBytes(it) }
        val output = object : OutputStream() {
            val payload = ByteArrayOutputStream()
            var maxWrite = 0
            var flushCount = 0
            var closed = false
            override fun write(value: Int) {
                maxWrite = maxOf(maxWrite, 1)
                payload.write(value)
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                maxWrite = maxOf(maxWrite, length)
                payload.write(bytes, offset, length)
            }
            override fun flush() {
                flushCount++
            }
            override fun close() {
                closed = true
            }
        }
        val result = LocalGridOarCodec.exportOar(
            regionName = "Streaming & region",
            prims = listOf(LocalScenePrim(1L, "Streaming box", 128f, 128f, 25f, 2f, 2f, 2f)),
            output = output,
            assets = linkedMapOf(
                texId to OarArchiveAsset(texId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${texId}_texture.jp2", texture),
                meshId to OarArchiveAsset(meshId, LocalGridOarCodec.ASSET_TYPE_MESH, "mesh.llmesh", "assets/${meshId}_mesh.llmesh", mesh),
            ),
        )
        val bytes = output.payload.toByteArray()
        assertTrue("Export must not issue a full archive-sized write; got ${output.maxWrite}", output.maxWrite <= 8192)
        assertEquals(bytes.size.toLong(), result.bytesWritten)
        assertEquals(1, result.primCount)
        assertEquals(2, result.assetCount)
        assertEquals(1, output.flushCount)
        assertTrue("Caller must retain stream ownership", !output.closed)
        assertArrayEquals(texture, readTarEntryBytes(bytes, "assets/${texId}_texture.jp2"))
        assertArrayEquals(mesh, readTarEntryBytes(bytes, "assets/${meshId}_mesh.llmesh"))
        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(bytes))
        assertEquals("Streaming & region", imported.regionName)
        assertEquals("Streaming box", imported.prims.single().name)
        assertArrayEquals(texture, imported.assets[texId]?.data)
        assertArrayEquals(mesh, imported.assets[meshId]?.data)
        // Verify the compressed archive has a complete footer and both TAR end records.
        val tar = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        assertTrue(tar.takeLast(1024).all { it.toInt() == 0 })
    }

    @Test
    fun oarExportImportRoundTripsPhysicalMaterialMasksHighBitsAndDefaultsMissingToWood() {
        val out = ByteArrayOutputStream()
        LocalGridOarCodec.exportOar(
            regionName = "Material Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Rubber Pad",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    physicalMaterial = 0xD0 or PhysicalMaterial.RUBBER,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Stone Pillar",
                    x = 130f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 2f,
                    physicalMaterial = PhysicalMaterial.STONE,
                ),
            ),
            output = out,
        )
        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(out.toByteArray()))
        val byName = imported.prims.associateBy { it.name }
        assertEquals(PhysicalMaterial.RUBBER, byName.getValue("Rubber Pad").physicalMaterial)
        assertEquals(PhysicalMaterial.STONE, byName.getValue("Stone Pillar").physicalMaterial)

        val missingMaterialXml = """
            <SceneObjectGroup>
              <RootPart>
                <SceneObjectPart>
                  <Name>Legacy Part</Name>
                  <GroupPosition><X>128</X><Y>128</Y><Z>25</Z></GroupPosition>
                  <Scale><X>1</X><Y>1</Y><Z>1</Z></Scale>
                </SceneObjectPart>
              </RootPart>
            </SceneObjectGroup>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val legacyOar = buildGzipTar { tar ->
            writeTarEntry(tar, "objects/legacy_part.xml", missingMaterialXml)
        }
        val importedLegacy = LocalGridOarCodec.importOar(ByteArrayInputStream(legacyOar))
        assertEquals(PhysicalMaterial.WOOD, importedLegacy.prims.single().physicalMaterial)
    }

    @Test
    fun exportOarPropagatesWriteFailureWithoutFinishingOrClosingCaller() {
        val failure = IOException("synthetic output write failure")
        val output = object : OutputStream() {
            var written = 0
            var attemptsAfterFailure = 0
            var failed = false
            var flushCount = 0
            var closed = false
            override fun write(value: Int) {
                write(byteArrayOf(value.toByte()), 0, 1)
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (failed) attemptsAfterFailure++
                if (written + length > 32) {
                    failed = true
                    throw failure
                }
                written += length
            }
            override fun flush() {
                flushCount++
            }
            override fun close() {
                closed = true
            }
        }
        val assetId = UUID.randomUUID()
        val data = ByteArray(1024 * 1024).also { Random(91).nextBytes(it) }
        val assets = mapOf(assetId to OarArchiveAsset(assetId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${assetId}_texture.jp2", data))
        val thrown = assertThrows(IOException::class.java) {
            val _ = LocalGridOarCodec.exportOar("Write failure", emptyList(), output, assets)
        }
        assertSame(failure, thrown)
        assertEquals(0, output.attemptsAfterFailure)
        assertEquals(0, output.flushCount)
        assertTrue(!output.closed)
    }

    @Test
    fun exportOarFlushFailureLeavesCompleteArchiveAndCallerOpen() {
        val failure = IOException("synthetic output flush failure")
        val output = object : ByteArrayOutputStream() {
            var flushCount = 0
            var closed = false
            override fun flush() {
                flushCount++
                throw failure
            }
            override fun close() {
                closed = true
            }
        }
        val thrown = assertThrows(IOException::class.java) {
            val _ = LocalGridOarCodec.exportOar("Flush failure", emptyList(), output)
        }
        assertSame(failure, thrown)
        assertEquals(1, output.flushCount)
        assertTrue(!output.closed)
        val bytes = output.toByteArray()
        val tar = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        assertTrue(tar.takeLast(1024).all { it.toInt() == 0 })
        assertEquals("Flush failure", LocalGridOarCodec.importOar(ByteArrayInputStream(bytes)).regionName)
    }

    @Test
    fun exportAndImportOarUseAsciiOctalTarHeadersUnderNonEnglishLocales() {
        val prims = listOf(
            LocalScenePrim(1L, "Plaza Arch", 128.25f, 130.5f, 25.75f, 4.5f, 1.25f, 3.5f),
            LocalScenePrim(2L, "Beacon", 132.5f, 128.0f, 26.5f, 1.5f, 1.5f, 5.25f),
        )
        val locales = listOf(
            Locale.GERMANY,
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ar-EG"),
        )
        val previous = Locale.getDefault()
        try {
            for (locale in locales) {
                Locale.setDefault(locale)
                val out = ByteArrayOutputStream()
                val exported = LocalGridOarCodec.exportOar("Locale Sandbox", prims, out)
                assertEquals(prims.size, exported.primCount)
                assertTrue(exported.bytesWritten > 0L)

                val oarBytes = out.toByteArray()
                assertAsciiOctalTarHeaders(oarBytes, locale)

                val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes))
                assertEquals("Locale Sandbox", imported.regionName)
                assertEquals(prims.size, imported.prims.size)
                assertEquals("Plaza Arch", imported.prims[0].name)
                assertEquals(128.25f, imported.prims[0].x, 0.001f)
                assertEquals(130.5f, imported.prims[0].y, 0.001f)
                assertEquals(25.75f, imported.prims[0].z, 0.001f)
                assertEquals(4.5f, imported.prims[0].sx, 0.001f)
                assertEquals(1.25f, imported.prims[0].sy, 0.001f)
                assertEquals(3.5f, imported.prims[0].sz, 0.001f)
                assertEquals("Beacon", imported.prims[1].name)
                assertEquals(5.25f, imported.prims[1].sz, 0.001f)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun assertAsciiOctalTarHeaders(oarBytes: ByteArray, locale: Locale) {
        val tarBytes = GZIPInputStream(ByteArrayInputStream(oarBytes)).use { it.readBytes() }
        var offset = 0
        var headerCount = 0
        while (offset + 512 <= tarBytes.size) {
            val header = tarBytes.copyOfRange(offset, offset + 512)
            offset += 512
            if (header.all { it.toInt() == 0 }) break
            headerCount++

            val sizeField = header.copyOfRange(124, 136)
            assertEquals("size field must be NUL-terminated for ${locale.toLanguageTag()}", 0, sizeField[11].toInt())
            val sizeOctal = String(sizeField, 0, 11, Charsets.US_ASCII)
            assertTrue(
                "size field must be 11 ASCII octal digits for ${locale.toLanguageTag()}, got '$sizeOctal'",
                sizeOctal.all { it in '0'..'7' },
            )

            val mtimeField = header.copyOfRange(136, 148)
            assertEquals("mtime field must be NUL-terminated for ${locale.toLanguageTag()}", 0, mtimeField[11].toInt())
            val mtimeOctal = String(mtimeField, 0, 11, Charsets.US_ASCII)
            assertTrue(
                "mtime field must be 11 ASCII octal digits for ${locale.toLanguageTag()}, got '$mtimeOctal'",
                mtimeOctal.all { it in '0'..'7' },
            )

            val checksumField = header.copyOfRange(148, 156)
            assertEquals("checksum field byte 6 must be NUL for ${locale.toLanguageTag()}", 0, checksumField[6].toInt())
            assertEquals("checksum field byte 7 must be space for ${locale.toLanguageTag()}", ' '.code, checksumField[7].toInt())
            val checksumOctal = String(checksumField, 0, 6, Charsets.US_ASCII)
            assertTrue(
                "checksum field must be 6 ASCII octal digits for ${locale.toLanguageTag()}, got '$checksumOctal'",
                checksumOctal.all { it in '0'..'7' },
            )

            val headerForSum = header.copyOf()
            for (i in 148 until 156) headerForSum[i] = ' '.code.toByte()
            val expectedChecksum = headerForSum.sumOf { it.toInt() and 0xFF }
            assertEquals(
                "TAR header checksum mismatch for ${locale.toLanguageTag()}",
                expectedChecksum,
                checksumOctal.toInt(8),
            )

            val dataSize = sizeOctal.toInt(8)
            val paddedSize = ((dataSize + 511) / 512) * 512
            offset += paddedSize
        }
        assertTrue("Expected at least 4 TAR entries (archive, settings, 2 prims)", headerCount >= 4)
    }

    @Test
    fun importOarSkipsAssetsAndUnrecognizedEntriesDirectlyOnStreamWithoutEntryByteLimitFailure() {
        val settingsXml = "<RegionSettings><RegionName>Trimmed Region</RegionName></RegionSettings>"
            .toByteArray(Charsets.UTF_8)
        val primXml = """
            <SceneObjectGroup><RootPart><SceneObjectPart>
                <Name>Bench</Name>
                <GroupPosition><X>128</X><Y>128</Y><Z>25</Z></GroupPosition>
                <Scale><X>2</X><Y>1</Y><Z>1</Z></Scale>
            </SceneObjectPart></RootPart></SceneObjectGroup>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val oarBytes = buildGzipTar { tar ->
            // Both entries are far larger than the 4 KiB maxEntryBytes limit; they must be skipped
            // directly on the stream without allocating entry byte arrays or failing maxEntryBytes.
            writeTarEntry(tar, "assets/huge_texture.jp2", ByteArray(256 * 1024))
            writeTarEntry(tar, "terrains/heightmap.r32", ByteArray(128 * 1024))
            writeTarEntry(tar, "settings/region.xml", settingsXml)
            writeTarEntry(tar, "objects/bench.xml", primXml)
        }

        val strictLimits = OarReadLimits(
            maxEntries = 10,
            maxEntryBytes = 4L * 1024L,
            maxTotalDecompressedBytes = 1024L * 1024L,
            maxPrims = 10,
        )
        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes), strictLimits)

        assertEquals("Trimmed Region", imported.regionName)
        assertEquals(1, imported.assetEntryCount)
        assertEquals(1, imported.prims.size)
        assertEquals("Bench", imported.prims.single().name)
    }

    @Test
    fun importOarEnforcesCustomOarReadLimitsForEntriesEntryBytesTotalBytesAndPrims() {
        val primXml = "<SceneObjectGroup><RootPart><SceneObjectPart><Name>Box</Name></SceneObjectPart></RootPart></SceneObjectGroup>"
            .toByteArray(Charsets.UTF_8)

        // 1. maxEntries
        val tooManyEntriesOar = buildGzipTar { tar ->
            writeTarEntry(tar, "assets/a.bin", ByteArray(0))
            writeTarEntry(tar, "assets/b.bin", ByteArray(0))
            writeTarEntry(tar, "assets/c.bin", ByteArray(0))
        }
        val entriesEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(tooManyEntriesOar),
                OarReadLimits(maxEntries = 2, maxEntryBytes = 4096L, maxTotalDecompressedBytes = 64 * 1024L, maxPrims = 10),
            )
        }
        assertEquals(OarLimitType.MAX_ENTRIES, entriesEx.limitType)
        assertEquals(2L, entriesEx.limitValue)

        // 2. maxEntryBytes (on a parsed XML entry)
        val largeXml = ("<SceneObjectGroup><RootPart><SceneObjectPart><Name>Big</Name>" + "x".repeat(4096) + "</SceneObjectPart></RootPart></SceneObjectGroup>")
            .toByteArray(Charsets.UTF_8)
        val largeEntryOar = buildGzipTar { tar ->
            writeTarEntry(tar, "objects/big.xml", largeXml)
        }
        val entryBytesEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(largeEntryOar),
                OarReadLimits(maxEntries = 10, maxEntryBytes = 1024L, maxTotalDecompressedBytes = 64 * 1024L, maxPrims = 10),
            )
        }
        assertEquals(OarLimitType.MAX_ENTRY_BYTES, entryBytesEx.limitType)
        assertEquals(1024L, entryBytesEx.limitValue)

        // 3. maxTotalDecompressedBytes
        val largeTotalOar = buildGzipTar { tar ->
            writeTarEntry(tar, "assets/payload.bin", ByteArray(16 * 1024))
        }
        val totalBytesEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(largeTotalOar),
                OarReadLimits(maxEntries = 10, maxEntryBytes = 32 * 1024L, maxTotalDecompressedBytes = 8 * 1024L, maxPrims = 10),
            )
        }
        assertEquals(OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES, totalBytesEx.limitType)
        assertEquals(8 * 1024L, totalBytesEx.limitValue)

        // 4. maxPrims
        val tooManyPrimsOar = buildGzipTar { tar ->
            repeat(3) { idx ->
                writeTarEntry(tar, "objects/prim_$idx.xml", primXml)
            }
        }
        val primsEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(tooManyPrimsOar),
                OarReadLimits(maxEntries = 10, maxEntryBytes = 4096L, maxTotalDecompressedBytes = 64 * 1024L, maxPrims = 2),
            )
        }
        assertEquals(OarLimitType.MAX_PRIMS, primsEx.limitType)
        assertEquals(2L, primsEx.limitValue)
    }

    @Test
    fun exportAndImportRoundTripPreservesLinksetsRotationsShapesTexturesExtraParamsAndAssets() {
        val texDefaultId = UUID.fromString("11111111-2222-4333-8444-555555555551")
        val texFace1Id = UUID.fromString("11111111-2222-4333-8444-555555555552")
        val sculptMeshId = UUID.fromString("11111111-2222-4333-8444-555555555553")
        val lightProjId = UUID.fromString("11111111-2222-4333-8444-555555555554")
        val pbrMatId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val rootFullId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee0001")
        val childAFullId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee0002")
        val childBFullId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee0003")

        val angle = (PI / 3.0).toFloat()
        val rotRoot = Quat(0f, 0f, sin(angle / 2f), cos(angle / 2f)).normalized()
        val rotChild = Quat(0.25f, -0.5f, 0.25f, 0.7905694f).normalized()

        val te = TextureEntry(
            default = FaceAppearance(
                textureId = texDefaultId,
                color = floatArrayOf(0.8f, 0.6f, 0.4f, 0.9f),
                repeatU = 2.5f,
                repeatV = 1.5f,
                glow = 0.2f,
                offsetU = 0.1f,
                offsetV = -0.25f,
                rotation = 0.5f,
                fullbright = true,
            ),
            faces = mapOf(
                1 to FaceAppearance(
                    textureId = texFace1Id,
                    color = floatArrayOf(0.2f, 0.9f, 0.3f, 1.0f),
                    repeatU = 1f,
                    repeatV = 3f,
                    glow = 0.0f,
                ),
            ),
        )
        val shapeParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0x10,
            pathBegin = 0.10f,
            pathEnd = 0.85f,
            pathScaleX = 0.75f,
            pathScaleY = 1.25f,
            shearX = 0.15f,
            shearY = -0.20f,
            twist = 0.45f,
            twistBegin = -0.30f,
            radiusOffset = 0.12f,
            taperX = 0.25f,
            taperY = -0.15f,
            revolutions = 2.5f,
            skew = 0.10f,
            profileBegin = 0.05f,
            profileEnd = 0.90f,
            profileHollow = 0.50f,
        )
        val light = LightParams(0.9f, 0.8f, 0.5f, 0.75f, 12.5f, 1.25f, 45f)
        val lightImage = LightImageParams(lightProjId, 1.2f, 0.4f, 0.15f)
        val flexible = FlexibleParams(
            softness = 3,
            gravity = 0.5f,
            drag = 2.5f,
            wind = 1.5f,
            tension = 2.0f,
            force = Vec3(0.2f, -0.3f, 0.4f),
        )
        val probe = ReflectionProbeParams(
            ambiance = 0.65f,
            clipDistance = 0.25f,
            isBox = true,
            isDynamic = true,
            isMirror = false,
        )

        val root = LocalScenePrim(
            localId = 10L,
            name = "Complex Root",
            x = 128.5f,
            y = 140.25f,
            z = 32.75f,
            sx = 3.0f,
            sy = 2.0f,
            sz = 1.5f,
            fullId = rootFullId,
            parentId = 0L,
            linkOrder = 0,
            rotation = rotRoot,
            params = shapeParams,
            textures = te,
            materialIds = listOf(pbrMatId),
            light = light,
            lightImage = lightImage,
            flexible = flexible,
            sculpt = SculptInfo(sculptMeshId, 5),
            reflectionProbe = probe,
            isAnimesh = true,
            pcode = PCode.PRIM,
            clickAction = ClickAction.SIT,
            updateFlags = 0x00800401L, // Physics | Phantom | CastShadows
            text = "Hello <OAR> & Friends",
            textColor = 0xCCDDEE88.toInt(),
        )
        val childA = LocalScenePrim(
            localId = 11L,
            name = "Child A",
            x = -1.25f,
            y = 0.5f,
            z = 2.0f,
            sx = 0.75f,
            sy = 0.75f,
            sz = 1.25f,
            fullId = childAFullId,
            parentId = 10L,
            linkOrder = 2,
            rotation = rotChild,
            params = PrimParams(pathCurve = 0x10, profileCurve = 0, profileHollow = 0.35f),
            textures = te,
            clickAction = ClickAction.TOUCH,
            updateFlags = 0x00000400L, // Phantom
        )
        val childB = LocalScenePrim(
            localId = 12L,
            name = "Child B",
            x = 2.0f,
            y = -0.75f,
            z = 0.25f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            fullId = childBFullId,
            parentId = 10L,
            linkOrder = 3,
        )

        val texBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20)
        val meshBytes = ByteArray(48) { (it * 5 + 3).toByte() }
        val matBytes = """{"asset":{"version":"2.0"}}""".toByteArray(Charsets.UTF_8)
        val assets = linkedMapOf(
            texDefaultId to OarArchiveAsset(texDefaultId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${texDefaultId}_texture.jp2", texBytes),
            sculptMeshId to OarArchiveAsset(sculptMeshId, LocalGridOarCodec.ASSET_TYPE_MESH, "mesh.llmesh", "assets/${sculptMeshId}_mesh.llmesh", meshBytes),
            pbrMatId to OarArchiveAsset(pbrMatId, LocalGridOarCodec.ASSET_TYPE_MATERIAL, "prmat.dat", "assets/${pbrMatId}_prmat.dat", matBytes),
        )

        val out = ByteArrayOutputStream()
        val exported = LocalGridOarCodec.exportOar(
            regionName = "RoundTrip Region",
            prims = listOf(root, childA, childB),
            output = out,
            assets = assets,
        )
        assertEquals(3, exported.primCount)
        assertEquals(3, exported.assetCount)

        // Verify archive.xml is valid UTF-8 and sets <assets_included>true</assets_included>
        val oarBytes = out.toByteArray()
        val archiveXmlBytes = readTarEntryBytes(oarBytes, "archive.xml")
        assertNotNull("archive.xml must be present", archiveXmlBytes)
        val archiveXmlText = String(archiveXmlBytes!!, Charsets.UTF_8)
        assertTrue(archiveXmlText.contains("""encoding="utf-8""""))
        val archiveDoc = XmlSupport.parseDocument(archiveXmlBytes)
        val assetsIncluded = XmlSupport.firstChildByTag(archiveDoc.documentElement, "assets_included")?.textContent
        assertEquals("true", assetsIncluded)

        // Import and verify full fidelity
        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes))
        assertEquals("RoundTrip Region", imported.regionName)
        assertEquals(3, imported.prims.size)
        assertEquals(3, imported.assetEntryCount)
        assertEquals(3, imported.loadedAssetCount)
        assertEquals(0, imported.skippedAssetCount)

        val impRoot = imported.prims[0]
        assertEquals(rootFullId, impRoot.fullId)
        assertEquals("Complex Root", impRoot.name)
        assertEquals(0L, impRoot.parentId)
        assertEquals(0, impRoot.linkOrder)
        assertEquals(128.5f, impRoot.x, 0.001f)
        assertEquals(140.25f, impRoot.y, 0.001f)
        assertEquals(32.75f, impRoot.z, 0.001f)
        assertEquals(3.0f, impRoot.sx, 0.001f)
        assertEquals(2.0f, impRoot.sy, 0.001f)
        assertEquals(1.5f, impRoot.sz, 0.001f)
        assertQuatApproxEquals(rotRoot, impRoot.rotation)
        assertEquals(shapeParams.pathCurve, impRoot.params.pathCurve)
        assertEquals(shapeParams.profileCurve, impRoot.params.profileCurve)
        assertEquals(shapeParams.pathBegin, impRoot.params.pathBegin, 0.001f)
        assertEquals(shapeParams.pathEnd, impRoot.params.pathEnd, 0.001f)
        assertEquals(shapeParams.pathScaleX, impRoot.params.pathScaleX, 0.01f)
        assertEquals(shapeParams.pathScaleY, impRoot.params.pathScaleY, 0.01f)
        assertEquals(shapeParams.shearX, impRoot.params.shearX, 0.01f)
        assertEquals(shapeParams.shearY, impRoot.params.shearY, 0.01f)
        assertEquals(shapeParams.twist, impRoot.params.twist, 0.01f)
        assertEquals(shapeParams.twistBegin, impRoot.params.twistBegin, 0.01f)
        assertEquals(shapeParams.radiusOffset, impRoot.params.radiusOffset, 0.01f)
        assertEquals(shapeParams.taperX, impRoot.params.taperX, 0.01f)
        assertEquals(shapeParams.taperY, impRoot.params.taperY, 0.01f)
        assertEquals(shapeParams.revolutions, impRoot.params.revolutions, 0.02f)
        assertEquals(shapeParams.skew, impRoot.params.skew, 0.01f)
        assertEquals(shapeParams.profileBegin, impRoot.params.profileBegin, 0.001f)
        assertEquals(shapeParams.profileEnd, impRoot.params.profileEnd, 0.001f)
        assertEquals(shapeParams.profileHollow, impRoot.params.profileHollow, 0.001f)

        assertNotNull(impRoot.textures)
        assertEquals(texDefaultId, impRoot.textures!!.default.textureId)
        assertEquals(texFace1Id, impRoot.textures.face(1).textureId)
        assertTrue(impRoot.textures.default.fullbright)

        assertEquals(SculptInfo(sculptMeshId, 5), impRoot.sculpt)
        assertTrue(impRoot.isAnimesh)
        assertEquals(listOf(pbrMatId), impRoot.materialIds)
        assertNotNull(impRoot.light)
        assertEquals(12.5f, impRoot.light!!.radius, 0.01f)
        assertEquals(lightProjId, impRoot.lightImage?.texture)
        assertNotNull(impRoot.flexible)
        assertEquals(3, impRoot.flexible!!.softness)
        assertNotNull(impRoot.reflectionProbe)
        assertTrue(impRoot.reflectionProbe!!.isBox)
        assertTrue(impRoot.reflectionProbe.isDynamic)
        assertEquals(ClickAction.SIT, impRoot.clickAction)
        assertEquals(0x00800401L, impRoot.updateFlags)
        assertEquals("Hello <OAR> & Friends", impRoot.text)
        assertEquals(0xCCDDEE88.toInt(), impRoot.textColor)

        val impChildA = imported.prims[1]
        assertEquals(childAFullId, impChildA.fullId)
        assertEquals(impRoot.localId, impChildA.parentId)
        assertEquals(2, impChildA.linkOrder)
        assertEquals(-1.25f, impChildA.x, 0.001f)
        assertEquals(0.5f, impChildA.y, 0.001f)
        assertEquals(2.0f, impChildA.z, 0.001f)
        assertQuatApproxEquals(rotChild, impChildA.rotation)
        assertEquals(0.35f, impChildA.params.profileHollow, 0.001f)
        assertEquals(0x00000400L, impChildA.updateFlags)

        val impChildB = imported.prims[2]
        assertEquals(childBFullId, impChildB.fullId)
        assertEquals(impRoot.localId, impChildB.parentId)
        assertEquals(3, impChildB.linkOrder)
        assertEquals(2.0f, impChildB.x, 0.001f)
        assertEquals(-0.75f, impChildB.y, 0.001f)
        assertEquals(0.25f, impChildB.z, 0.001f)

        assertArrayEquals(texBytes, imported.assets[texDefaultId]?.data)
        assertArrayEquals(meshBytes, imported.assets[sculptMeshId]?.data)
        assertArrayEquals(matBytes, imported.assets[pbrMatId]?.data)
    }

    @Test
    fun exportOarSetsAssetsIncludedFalseWhenNoAssetsProvided() {
        val out = ByteArrayOutputStream()
        val exported = LocalGridOarCodec.exportOar(
            regionName = "No Assets",
            prims = listOf(LocalScenePrim(1L, "Cube", 128f, 128f, 25f, 1f, 1f, 1f)),
            output = out,
        )
        assertEquals(0, exported.assetCount)
        val archiveXmlBytes = readTarEntryBytes(out.toByteArray(), "archive.xml")!!
        val archiveDoc = XmlSupport.parseDocument(archiveXmlBytes)
        assertEquals("false", XmlSupport.firstChildByTag(archiveDoc.documentElement, "assets_included")?.textContent)
    }

    @Test
    fun importOarSupportsUtf16XmlAndUstarLongPathPrefixes() {
        val utf16Settings = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "<RegionSettings><RegionName>UTF16 Region</RegionName></RegionSettings>".toByteArray(Charsets.UTF_16LE)
        val utf16Prim = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            "<SceneObjectGroup><RootPart><SceneObjectPart><Name>LongPathPrim</Name></SceneObjectPart></RootPart></SceneObjectGroup>"
                .toByteArray(Charsets.UTF_16BE)
        val longPrefix = "objects/" + "subdir_".repeat(12) + "leaf"
        val longName = "prim_with_long_ustar_prefix_name.xml"

        val oarBytes = buildGzipTar { tar ->
            writeTarEntry(tar, "settings/utf16.xml", utf16Settings)
            writeTarEntryWithPrefix(tar, prefix = longPrefix, name = longName, data = utf16Prim)
        }

        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes))
        assertEquals("UTF16 Region", imported.regionName)
        assertEquals(1, imported.prims.size)
        assertEquals("LongPathPrim", imported.prims.single().name)
    }

    @Test
    fun importOarRejectsXxeDoctypePathTraversalAndTarLinks() {
        val xxeXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <SceneObjectGroup><RootPart><SceneObjectPart><Name>&xxe;</Name></SceneObjectPart></RootPart></SceneObjectGroup>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val xxeOar = buildGzipTar { tar ->
            writeTarEntry(tar, "objects/xxe.xml", xxeXml)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val _ = LocalGridOarCodec.importOar(ByteArrayInputStream(xxeOar))
        }

        val traversalOar = buildGzipTar { tar ->
            writeTarEntry(tar, "objects/../../etc/passwd.xml", ByteArray(0))
        }
        assertThrows(OarMalformedPathException::class.java) {
            val _ = LocalGridOarCodec.importOar(ByteArrayInputStream(traversalOar))
        }

        val absPathOar = buildGzipTar { tar ->
            writeTarEntry(tar, "/objects/abs.xml", ByteArray(0))
        }
        assertThrows(OarMalformedPathException::class.java) {
            val _ = LocalGridOarCodec.importOar(ByteArrayInputStream(absPathOar))
        }

        val symlinkOar = buildGzipTar { tar ->
            writeTarEntryWithType(tar, "assets/link.jp2", ByteArray(0), typeFlag = '2')
        }
        assertThrows(OarMalformedPathException::class.java) {
            val _ = LocalGridOarCodec.importOar(ByteArrayInputStream(symlinkOar))
        }
    }

    @Test
    fun importOarEnforcesAssetBudgetsAndReportsLoadedAndSkippedCounts() {
        val idA = UUID.fromString("22222222-2222-4222-8222-222222222201")
        val idB = UUID.fromString("22222222-2222-4222-8222-222222222202")
        val idC = UUID.fromString("22222222-2222-4222-8222-222222222203")
        val oarBytes = buildGzipTar { tar ->
            writeTarEntry(tar, "assets/${idA}_texture.jp2", ByteArray(100) { 1 })
            writeTarEntry(tar, "assets/${idB}_texture.jp2", ByteArray(150) { 2 })
            writeTarEntry(tar, "assets/${idC}_texture.jp2", ByteArray(100) { 3 })
        }

        val imported = LocalGridOarCodec.importOar(
            ByteArrayInputStream(oarBytes),
            OarReadLimits(
                maxEntries = 10,
                maxEntryBytes = 200L,
                maxTotalDecompressedBytes = 64L * 1024L,
                maxPrims = 10,
                maxAssetBytes = 200L,
                maxAssetCount = 10,
            ),
        )
        assertEquals(3, imported.assetEntryCount)
        assertEquals(2, imported.loadedAssetCount)
        assertEquals(1, imported.skippedAssetCount)
        assertNotNull(imported.assets[idA])
        assertNull(imported.assets[idB])
        assertNotNull(imported.assets[idC])
    }

    @Test
    fun localGridServerImportAndExportOarCommitsAssetsAndServesViaViewerAsset(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("local-grid-oar-server-").toFile()
        val residentsFile = File(tempDir, "residents.properties")
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        try {
            val texId = UUID.fromString("33333333-3333-4333-8333-333333333301")
            val meshId = UUID.fromString("33333333-3333-4333-8333-333333333302")
            val skippedId = UUID.fromString("33333333-3333-4333-8333-333333333303")
            val texBytes = ByteArray(128) { (it + 1).toByte() }
            val meshBytes = ByteArray(128) { (it * 2 + 5).toByte() }
            val oversizedBytes = ByteArray(512) { 9 }

            val prim = LocalScenePrim(
                localId = 1L,
                name = "Textured Mesh",
                x = 128f,
                y = 128f,
                z = 26f,
                sx = 2f,
                sy = 2f,
                sz = 2f,
                textures = TextureEntry(
                    default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
                sculpt = SculptInfo(meshId, 5),
            )
            val oarOut = ByteArrayOutputStream()
            val _ = LocalGridOarCodec.exportOar(
                regionName = "Asset Test",
                prims = listOf(prim),
                output = oarOut,
                assets = linkedMapOf(
                    texId to OarArchiveAsset(texId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${texId}_texture.jp2", texBytes),
                    meshId to OarArchiveAsset(meshId, LocalGridOarCodec.ASSET_TYPE_MESH, "mesh.llmesh", "assets/${meshId}_mesh.llmesh", meshBytes),
                    skippedId to OarArchiveAsset(skippedId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${skippedId}_texture.jp2", oversizedBytes),
                ),
            )

            // Configure server with tight 300-byte asset cap so texBytes + meshBytes (256 B) fit and oversizedBytes (512 B) is skipped
            LocalGridServer(
                storageFile = residentsFile,
                advertisedHost = "127.0.0.1",
                httpPort = 0,
                udpPort = 0,
                bindAddress = "127.0.0.1",
                config = LocalGridServerConfig(maxImportedAssetBytes = 300L, maxImportedAssetCount = 10),
            ).use { server ->
                val _ = server.start()
                val imported = server.importOar(ByteArrayInputStream(oarOut.toByteArray()))
                assertEquals(1, imported.prims.size)
                assertEquals(3, imported.assetEntryCount)
                assertEquals(2, imported.loadedAssetCount)
                assertEquals(1, imported.skippedAssetCount)
                assertArrayEquals(texBytes, server.importedAssetBytes(texId))
                assertArrayEquals(meshBytes, server.importedAssetBytes(meshId))
                assertNull(server.importedAssetBytes(skippedId))

                // Query ViewerAsset HTTP capability
                val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Oar Tester", "local", deviceId = "oar-http-test"))
                val seedResp = http.post(
                    login.seedCapability,
                    Llsd.toXml(listOf("ViewerAsset")).toByteArray(Charsets.UTF_8),
                    "application/llsd+xml",
                )
                assertEquals(200, seedResp.status)
                val viewerAssetUrl = Llsd.parseXml(seedResp.body).asLlsdMap()!!["ViewerAsset"] as String

                val texResp = http.get("$viewerAssetUrl?texture_id=$texId")
                assertEquals(200, texResp.status)
                assertArrayEquals(texBytes, texResp.body)

                val meshResp = http.get("$viewerAssetUrl?mesh_id=$meshId")
                assertEquals(200, meshResp.status)
                assertArrayEquals(meshBytes, meshResp.body)

                // Re-export from server and verify referenced assets are bundled
                val reExport = ByteArrayOutputStream()
                val exportRes = server.exportOar(reExport)
                assertEquals(1, exportRes.primCount)
                assertEquals(2, exportRes.assetCount)

                val reImported = LocalGridOarCodec.importOar(ByteArrayInputStream(reExport.toByteArray()))
                assertEquals(2, reImported.loadedAssetCount)
                assertArrayEquals(texBytes, reImported.assets[texId]?.data)
                assertArrayEquals(meshBytes, reImported.assets[meshId]?.data)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun importRejectsTruncatedTarRecordsEvenWhenGzipIsComplete() {
        val first = ByteArrayOutputStream().apply {
            writeTarEntry(this, "objects/first.xml", oarPrimXml("Candidate"))
        }.toByteArray()
        val unknown = ByteArrayOutputStream().apply {
            writeTarEntry(this, "terrain/heightmap.r32", ByteArray(100) { 7 })
        }.toByteArray()
        val skippedAsset = ByteArrayOutputStream().apply {
            writeTarEntry(this, "assets/invalid_uuid.jp2", ByteArray(100) { 7 })
        }.toByteArray()
        val objectEntry = ByteArrayOutputStream().apply {
            writeTarEntry(this, "objects/next.xml", oarPrimXml("Next"))
        }.toByteArray()
        val settingsEntry = ByteArrayOutputStream().apply {
            writeTarEntry(this, "settings/region.xml", "<RegionSettings><RegionName>Next</RegionName></RegionSettings>".toByteArray())
        }.toByteArray()
        val assetEntry = ByteArrayOutputStream().apply {
            writeTarEntry(this, "assets/${UUID.randomUUID()}_texture.jp2", ByteArray(100) { 7 })
        }.toByteArray()
        val cases = mapOf(
            "missing terminator" to first,
            "partial header" to (first + unknown.copyOf(200)),
            "truncated ignored payload" to (first + unknown.copyOf(512 + 10)),
            "truncated skipped asset payload" to (first + skippedAsset.copyOf(512 + 10)),
            "truncated admitted asset payload" to (first + assetEntry.copyOf(512 + 10)),
            "truncated object XML payload" to (first + objectEntry.copyOf(512 + 10)),
            "truncated settings XML payload" to (first + settingsEntry.copyOf(512 + 10)),
            "truncated entry padding" to (first + unknown.copyOf(512 + 100 + 1)),
            "partial terminator" to (first + ByteArray(511)),
        )
        val wrongOutcomes = cases.mapNotNull { (description, bytes) ->
            val failure = runCatching { LocalGridOarCodec.importOar(ByteArrayInputStream(gzipTar(bytes))) }.exceptionOrNull()
            if (failure is EOFException) null else "$description: ${failure?.javaClass?.simpleName ?: "accepted"}"
        }
        assertTrue("Expected EOFException for every truncated entry: $wrongOutcomes", wrongOutcomes.isEmpty())
    }

    @Test
    fun importDrainsGzipFooterAndCountsTarRecordPadding() {
        val entries = ByteArrayOutputStream().apply {
            writeTarEntry(this, "objects/first.xml", oarPrimXml("Candidate"))
        }.toByteArray()
        // A single end marker is accepted for compatibility; full POSIX end markers and extra zero
        // record padding are also accepted. No nonzero entry or garbage may follow the end marker.
        for (padding in listOf(512, 1024, 4096)) {
            val complete = entries + ByteArray(padding)
            val parsed = LocalGridOarCodec.importOar(ByteArrayInputStream(gzipTar(complete)))
            assertEquals("Candidate", parsed.prims.single().name)
        }
        val complete = entries + ByteArray(1024)
        val goodGzip = gzipTar(complete)
        val badCrc = goodGzip.copyOf().apply { this[size - 8] = (this[size - 8].toInt() xor 1).toByte() }
        assertThrows(IOException::class.java) {
            val _ = LocalGridOarCodec.importOar(ByteArrayInputStream(badCrc))
        }
        assertThrows(IOException::class.java) {
            val _ = LocalGridOarCodec.importOar(ByteArrayInputStream(goodGzip.copyOf(goodGzip.size - 4)))
        }
        assertThrows(IOException::class.java) {
            val _ = LocalGridOarCodec.importOar(ByteArrayInputStream(gzipTar(complete + byteArrayOf(1))))
        }
        val limit = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridOarCodec.importOar(
                ByteArrayInputStream(goodGzip),
                OarReadLimits(maxTotalDecompressedBytes = (entries.size + 512).toLong()),
            )
        }
        assertEquals(OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES, limit.limitType)
    }

    @Test
    fun importClosesInputAfterValidOrTruncatedTar() {
        val entries = ByteArrayOutputStream().apply {
            writeTarEntry(this, "objects/first.xml", oarPrimXml("Candidate"))
        }.toByteArray()
        for (valid in listOf(true, false)) {
            val archive = gzipTar(if (valid) entries + ByteArray(512) else entries)
            val input = object : ByteArrayInputStream(archive) {
                var wasClosed = false
                override fun close() {
                    wasClosed = true
                    super.close()
                }
            }
            if (valid) {
                val _ = LocalGridOarCodec.importOar(input)
            } else {
                assertThrows(EOFException::class.java) { val _ = LocalGridOarCodec.importOar(input) }
            }
            assertTrue("OAR decoder must close its input (valid=$valid)", input.wasClosed)
        }
    }

    @Test
    fun localGridServerMalformedOarPreservesExistingSceneAndAssets() {
        val oldAssetId = UUID.randomUUID()
        val newAssetId = UUID.randomUUID()
        val oldBytes = byteArrayOf(1, 2, 3)
        val newBytes = byteArrayOf(4, 5, 6)
        val existing = buildGzipTar { tar ->
            writeTarEntry(tar, "objects/original.xml", oarPrimXml("Original"))
            writeTarEntry(tar, "assets/${oldAssetId}_texture.jp2", oldBytes)
        }
        val candidate = ByteArrayOutputStream().apply {
            writeTarEntry(this, "objects/candidate.xml", oarPrimXml("Candidate"))
            writeTarEntry(this, "assets/${newAssetId}_texture.jp2", newBytes)
        }.toByteArray()
        val incomplete = ByteArrayOutputStream().apply {
            writeTarEntry(this, "terrains/later.r32", ByteArray(100) { 7 })
        }.toByteArray().copyOf(512 + 10)
        val temp = Files.createTempDirectory("oar-truncated-server").toFile()
        try {
            LocalGridServer(File(temp, "residents.json"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                val _ = server.importOar(ByteArrayInputStream(existing))
                val before = server.sceneObjectsSnapshot().map { it.fullId to it.name }
                assertEquals(listOf("Original"), before.map { it.second })
                val failure = runCatching {
                    server.importOar(ByteArrayInputStream(gzipTar(candidate + incomplete)))
                }.exceptionOrNull()
                assertEquals("Malformed archive must not replace the hosted scene", before, server.sceneObjectsSnapshot().map { it.fullId to it.name })
                assertArrayEquals(oldBytes, server.importedAssetBytes(oldAssetId))
                assertNull(server.importedAssetBytes(newAssetId))
                assertTrue("Expected truncation failure, got $failure", failure is EOFException)
            }
        } finally {
            val _ = temp.deleteRecursively()
        }
    }

    @Test
    fun exportAndImportRoundTripPreservesParticlesTextureAnimPhysicsInspectInventoryMediaAndDynAttrs() {
        val partFullId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeee1001")
        val particleTexId = UUID.fromString("11111111-2222-4333-8444-555555551001")
        val particleTargetId = UUID.fromString("11111111-2222-4333-8444-555555551002")
        val creatorId = UUID.fromString("22222222-3333-4444-8555-666666661001")
        val ownerId = UUID.fromString("22222222-3333-4444-8555-666666661002")
        val groupId = UUID.fromString("22222222-3333-4444-8555-666666661003")
        val lastOwnerId = UUID.fromString("22222222-3333-4444-8555-666666661004")
        val scriptItemId = UUID.fromString("33333333-4444-4555-8666-777777771001")
        val scriptAssetId = UUID.fromString("33333333-4444-4555-8666-777777771002")
        val noteItemId = UUID.fromString("33333333-4444-4555-8666-777777771003")
        val noteAssetId = UUID.fromString("33333333-4444-4555-8666-777777771004")
        val pbrBaseTexId = UUID.fromString("44444444-5555-4666-8777-888888881001")
        val pbrNormTexId = UUID.fromString("44444444-5555-4666-8777-888888881002")
        val legacyNormId = UUID.fromString("55555555-6666-4777-8888-999999991001")
        val legacySpecId = UUID.fromString("55555555-6666-4777-8888-999999991002")

        val particles = ParticleParams(
            partFlags = 0x01L,
            pattern = ParticleParams.PATTERN_ANGLE_CONE,
            maxAge = 12.5f,
            startAge = 1.25f,
            innerAngle = 0.5f,
            outerAngle = 1.5f,
            burstRate = 0.25f,
            burstRadius = 1.5f,
            burstSpeedMin = 0.5f,
            burstSpeedMax = 2.5f,
            burstPartCount = 8,
            angularVelocity = Vec3(0.5f, -0.25f, 1.0f),
            partAcceleration = Vec3(0f, 0f, -0.5f),
            textureId = particleTexId,
            targetId = particleTargetId,
            dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                ParticleParams.FLAG_INTERP_SCALE or
                ParticleParams.FLAG_EMISSIVE or
                ParticleParams.FLAG_GLOW_EXT or
                ParticleParams.FLAG_BLEND_EXT,
            partMaxAge = 4.5f,
            startColor = floatArrayOf(1f, 0.5f, 0.25f, 1f),
            endColor = floatArrayOf(0.2f, 0.4f, 0.8f, 0f),
            startScaleX = 0.5f,
            startScaleY = 0.75f,
            endScaleX = 1.5f,
            endScaleY = 2.0f,
            startGlow = 0.4f,
            endGlow = 0.8f,
            blendFuncSource = ParticleParams.BF_ONE,
            blendFuncDest = ParticleParams.BF_ONE_MINUS_SOURCE_COLOR,
        )
        val textureAnim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
            face = 2,
            sizeX = 4,
            sizeY = 2,
            start = 0.5f,
            length = 8.0f,
            rate = 1.75f,
        )
        val physicsData = ObjectPhysicsData(
            physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
            density = 1250f,
            friction = 0.75f,
            restitution = 0.35f,
            gravityMultiplier = 1.5f,
        )
        val inspectInfo = ObjectInspectInfo(
            objectId = partFullId,
            creatorId = creatorId,
            ownerId = ownerId,
            groupId = groupId,
            lastOwnerId = lastOwnerId,
            baseMask = 0x7FFFFFFFL,
            ownerMask = 0x000E0000L,
            groupMask = 0x00020000L,
            everyoneMask = 0x00008000L,
            nextOwnerMask = 0x00082000L,
            saleType = 2,
            salePrice = 250,
            name = "Rich Studio Prim",
            description = "Scripted <PBR> & Media Prim",
            touchName = "Activate",
            sitName = "Perch",
            creationDate = 1_700_000_123L,
        )
        val taskInventory = listOf(
            TaskInventoryItem(
                itemId = scriptItemId,
                parentId = partFullId,
                assetId = scriptAssetId,
                name = "Main Script",
                description = "Handles touch & particles",
                assetType = LocalGridOarCodec.ASSET_TYPE_LSL,
                invType = 10,
                flags = 0x10L,
                ownerMask = 0x7FFFFFFFL,
                nextOwnerMask = 0x00082000L,
                ownerId = ownerId,
                baseMask = 0x7FFFFFFFL,
                groupMask = 0x00020000L,
                everyoneMask = 0L,
                groupId = groupId,
                creatorId = creatorId,
                lastOwnerId = lastOwnerId,
                saleType = 0,
                salePrice = 0,
                creationDate = 1_700_000_200,
                groupOwned = true,
            ),
            TaskInventoryItem(
                itemId = noteItemId,
                parentId = partFullId,
                assetId = noteAssetId,
                name = "Readme",
                description = "Builder notes",
                assetType = LocalGridOarCodec.ASSET_TYPE_NOTECARD,
                invType = 7,
                ownerMask = 0x00082000L,
                nextOwnerMask = 0x00082000L,
                ownerId = ownerId,
                creatorId = creatorId,
                creationDate = 1_700_000_250,
            ),
        )
        val mediaEntries = listOf(
            null,
            MediaEntry(
                homeUrl = "https://example.org/home?a=1&b=2",
                currentUrl = "https://example.org/live",
                autoLoop = true,
                autoPlay = true,
                autoScale = true,
                autoZoom = false,
                controls = 1,
                widthPx = 1024,
                heightPx = 512,
                altImageEnable = true,
                firstClickInteract = true,
                whitelistEnable = true,
                whitelist = listOf("https://example.org/*"),
                permsInteract = 0x03,
                permsControl = 0x01,
            ),
            null,
        )
        val faceOverrides = mapOf(
            0 to MaterialOverride(
                baseColor = floatArrayOf(0.9f, 0.4f, 0.2f, 0.85f),
                emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
                metallicFactor = 0.75f,
                roughnessFactor = 0.25f,
                alphaMode = AlphaMode.MASK,
                alphaCutoff = 0.45f,
                doubleSided = true,
                textures = listOf(pbrBaseTexId, pbrNormTexId, null, null, null),
                transforms = mapOf(
                    TextureSlot.BASE_COLOR to TextureTransformOverride(
                        offsetU = 0.125f,
                        offsetV = -0.25f,
                        scaleU = 2.0f,
                        scaleV = 3.0f,
                        rotation = 0.5f,
                    ),
                ),
                ior = 1.45f,
                specularFactor = 0.6f,
                specularColorFactor = floatArrayOf(0.8f, 0.7f, 0.6f),
            ),
        )
        val faceLegacy = mapOf(
            1 to LegacyMaterial(
                diffuseAlphaMode = LegacyAlphaMode.MASK,
                alphaMaskCutoff = 128,
                normMap = legacyNormId,
                normTransform = TextureTransform(0.1f, -0.2f, 2f, 3f, 0.25f),
                specMap = legacySpecId,
                specTransform = TextureTransform(-0.05f, 0.15f, 1.5f, 1.5f, 0.75f),
                specColorR = 0.9f,
                specColorG = 0.8f,
                specColorB = 0.7f,
                specColorA = 1.0f,
                specExp = 96,
                envIntensity = 42,
            ),
        )

        val prim = LocalScenePrim(
            localId = 42L,
            name = "Rich Studio Prim",
            x = 128f,
            y = 132f,
            z = 28f,
            sx = 2f,
            sy = 2f,
            sz = 2f,
            fullId = partFullId,
            physicsData = physicsData,
            textureAnim = textureAnim,
            particles = particles,
            mediaEntries = mediaEntries,
            inspectInfo = inspectInfo,
            taskInventory = taskInventory,
            faceMaterialOverrides = faceOverrides,
            faceLegacyMaterials = faceLegacy,
        )

        val out = ByteArrayOutputStream()
        val exported = LocalGridOarCodec.exportOar("Rich Region", listOf(prim), out)
        assertEquals(1, exported.primCount)
        assertEquals(0, exported.flattenedPrimCount)
        assertEquals(0, exported.brokenCycleCount)
        assertTrue(!exported.hasNormalizationWarnings)

        val oarBytes = out.toByteArray()
        val entryNames = listTarEntryNames(oarBytes)
        assertTrue(
            "OAR must not contain unknown top-level tar entries; got $entryNames",
            entryNames.all { name ->
                name == "archive.xml" ||
                    name.startsWith("settings/") ||
                    name.startsWith("objects/") ||
                    name.startsWith("assets/")
            },
        )
        val objectEntryName = entryNames.single { it.startsWith("objects/") }
        val objectXmlBytes = readTarEntryBytes(oarBytes, objectEntryName)!!
        val objectDoc = XmlSupport.parseDocument(objectXmlBytes)
        assertEquals("SceneObjectGroup", objectDoc.documentElement.tagName)
        val objectXmlText = String(objectXmlBytes, Charsets.UTF_8)
        assertTrue("Expected <DynAttrs> Linkpoint store", objectXmlText.contains("<DynAttrs><RStore><Name>Linkpoint</Name>"))

        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes))
        assertEquals(1, imported.prims.size)
        val restored = imported.prims.single()

        // Particles
        val impParticles = restored.particles
        assertNotNull("particles must round-trip", impParticles)
        assertEquals(particles.partFlags, impParticles!!.partFlags)
        assertEquals(particles.pattern, impParticles.pattern)
        assertEquals(particles.maxAge, impParticles.maxAge, 0.01f)
        assertEquals(particles.startAge, impParticles.startAge, 0.01f)
        assertEquals(particles.innerAngle, impParticles.innerAngle, 0.04f)
        assertEquals(particles.outerAngle, impParticles.outerAngle, 0.04f)
        assertEquals(particles.burstRate, impParticles.burstRate, 0.01f)
        assertEquals(particles.burstRadius, impParticles.burstRadius, 0.01f)
        assertEquals(particles.burstSpeedMin, impParticles.burstSpeedMin, 0.01f)
        assertEquals(particles.burstSpeedMax, impParticles.burstSpeedMax, 0.01f)
        assertEquals(particles.burstPartCount, impParticles.burstPartCount)
        assertEquals(particles.angularVelocity.x, impParticles.angularVelocity.x, 0.02f)
        assertEquals(particles.angularVelocity.y, impParticles.angularVelocity.y, 0.02f)
        assertEquals(particles.angularVelocity.z, impParticles.angularVelocity.z, 0.02f)
        assertEquals(particles.partAcceleration.z, impParticles.partAcceleration.z, 0.02f)
        assertEquals(particleTexId, impParticles.textureId)
        assertEquals(particleTargetId, impParticles.targetId)
        assertEquals(particles.dataFlags, impParticles.dataFlags)
        assertEquals(particles.partMaxAge, impParticles.partMaxAge, 0.01f)
        assertEquals(particles.startGlow, impParticles.startGlow, 0.01f)
        assertEquals(particles.endGlow, impParticles.endGlow, 0.01f)
        assertEquals(ParticleParams.BF_ONE, impParticles.blendFuncSource)
        assertEquals(ParticleParams.BF_ONE_MINUS_SOURCE_COLOR, impParticles.blendFuncDest)

        // Texture animation
        assertEquals(textureAnim, restored.textureAnim)

        // Physics
        assertEquals(physicsData, restored.physicsData)

        // Inspect info
        assertEquals(inspectInfo, restored.inspectInfo)

        // Task inventory
        assertEquals(taskInventory, restored.taskInventory)

        // Media entries
        assertEquals(mediaEntries, restored.mediaEntries)

        // DynAttrs: PBR overrides & legacy materials
        val impOverride = restored.faceMaterialOverrides[0]
        assertNotNull("faceMaterialOverrides[0] must round-trip", impOverride)
        assertArrayEquals(faceOverrides[0]!!.baseColor, impOverride!!.baseColor, 0.001f)
        assertArrayEquals(faceOverrides[0]!!.emissive, impOverride.emissive, 0.001f)
        assertEquals(0.75f, impOverride.metallicFactor!!, 0.001f)
        assertEquals(0.25f, impOverride.roughnessFactor!!, 0.001f)
        assertEquals(AlphaMode.MASK, impOverride.alphaMode)
        assertEquals(0.45f, impOverride.alphaCutoff!!, 0.001f)
        assertEquals(true, impOverride.doubleSided)
        assertEquals(faceOverrides[0]!!.textures, impOverride.textures)
        assertEquals(faceOverrides[0]!!.transforms, impOverride.transforms)
        assertEquals(1.45f, impOverride.ior!!, 0.001f)
        assertEquals(0.6f, impOverride.specularFactor!!, 0.001f)
        assertArrayEquals(faceOverrides[0]!!.specularColorFactor, impOverride.specularColorFactor, 0.001f)

        val impLegacy = restored.faceLegacyMaterials[1]
        assertNotNull("faceLegacyMaterials[1] must round-trip", impLegacy)
        assertEquals(faceLegacy[1], impLegacy)
    }

    @Test
    fun exportOarFlattensThreeLevelHierarchyAndBreaksParentCyclesDeterministically() {
        val rot90Z = Quat(0f, 0f, sin((PI / 4.0).toFloat()), cos((PI / 4.0).toFloat())).normalized()
        val rot180Z = Quat(0f, 0f, 1f, 0f)

        // 3-level nested hierarchy: root -> child -> grandchild
        val root = LocalScenePrim(
            localId = 10L,
            name = "Root",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 2f,
            sy = 2f,
            sz = 2f,
            fullId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000010"),
        )
        val child = LocalScenePrim(
            localId = 11L,
            name = "Child",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            fullId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000011"),
            parentId = 10L,
            linkOrder = 2,
            rotation = rot90Z,
        )
        val grandchild = LocalScenePrim(
            localId = 12L,
            name = "Grandchild",
            x = 0f,
            y = 3f,
            z = 1f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            fullId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000012"),
            parentId = 11L,
            linkOrder = 3,
            rotation = rot90Z,
        )

        val nestedOut = ByteArrayOutputStream()
        val nestedExport = LocalGridOarCodec.exportOar("Nested Region", listOf(root, child, grandchild), nestedOut)
        assertEquals(3, nestedExport.primCount)
        assertEquals(1, nestedExport.flattenedPrimCount)
        assertEquals(0, nestedExport.brokenCycleCount)
        assertTrue(nestedExport.hasNormalizationWarnings)

        val nestedImport = LocalGridOarCodec.importOar(ByteArrayInputStream(nestedOut.toByteArray()))
        assertEquals(3, nestedImport.prims.size)
        val byNameNested = nestedImport.prims.associateBy { it.name }
        val impRoot = byNameNested.getValue("Root")
        val impChild = byNameNested.getValue("Child")
        val impGrandchild = byNameNested.getValue("Grandchild")
        assertEquals(0L, impRoot.parentId)
        assertEquals(impRoot.localId, impChild.parentId)
        assertEquals(impRoot.localId, impGrandchild.parentId)
        // rot90Z rotates (0, 3, 1) -> (-3, 0, 1); adding child offset (2, 0, 0) yields (-1, 0, 1)
        assertEquals(-1f, impGrandchild.x, 0.001f)
        assertEquals(0f, impGrandchild.y, 0.001f)
        assertEquals(1f, impGrandchild.z, 0.001f)
        assertQuatApproxEquals(rot180Z, impGrandchild.rotation)

        // 2-node parent cycle: nodeB (20 -> 10) and nodeA (10 -> 20); lowest localId (10) promoted to root
        val nodeB = LocalScenePrim(
            localId = 20L,
            name = "CycleHigh",
            x = 1.5f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            fullId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000020"),
            parentId = 10L,
            linkOrder = 2,
        )
        val nodeA = LocalScenePrim(
            localId = 10L,
            name = "CycleLow",
            x = 128f,
            y = 128f,
            z = 26f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            fullId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000010"),
            parentId = 20L,
        )

        val cycleOut = ByteArrayOutputStream()
        val cycleExport = LocalGridOarCodec.exportOar("Cycle Region", listOf(nodeB, nodeA), cycleOut)
        assertEquals(2, cycleExport.primCount)
        assertEquals(0, cycleExport.flattenedPrimCount)
        assertEquals(1, cycleExport.brokenCycleCount)
        assertTrue(cycleExport.hasNormalizationWarnings)

        val cycleImport = LocalGridOarCodec.importOar(ByteArrayInputStream(cycleOut.toByteArray()))
        assertEquals(2, cycleImport.prims.size)
        val byNameCycle = cycleImport.prims.associateBy { it.name }
        val impLow = byNameCycle.getValue("CycleLow")
        val impHigh = byNameCycle.getValue("CycleHigh")
        assertEquals(0L, impLow.parentId)
        assertEquals(impLow.localId, impHigh.parentId)
        assertEquals(1.5f, impHigh.x, 0.001f)
    }

    @Test
    fun collectReferencedAssetTypesIncludesTextureEntryMaterialIdsAndTaskInventoryAssets() {
        val defaultTexId = UUID.fromString("66666666-0000-4000-8000-000000000001")
        val defaultMatId = UUID.fromString("66666666-0000-4000-8000-000000000002")
        val face2MatId = UUID.fromString("66666666-0000-4000-8000-000000000003")
        val scriptAssetId = UUID.fromString("66666666-0000-4000-8000-000000000004")
        val soundAssetId = UUID.fromString("66666666-0000-4000-8000-000000000005")
        val overrideTexId = UUID.fromString("66666666-0000-4000-8000-000000000006")
        val legacyNormId = UUID.fromString("66666666-0000-4000-8000-000000000007")

        val prim = LocalScenePrim(
            localId = 1L,
            name = "Asset Host",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = defaultTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                    materialId = defaultMatId,
                ),
                faces = mapOf(
                    2 to FaceAppearance(
                        textureId = FaceAppearance.BLANK_ID,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = face2MatId,
                    ),
                ),
            ),
            taskInventory = listOf(
                TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    assetId = scriptAssetId,
                    name = "Script",
                    description = "",
                    assetType = LocalGridOarCodec.ASSET_TYPE_LSL,
                    invType = 10,
                ),
                TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    assetId = soundAssetId,
                    name = "Chime",
                    description = "",
                    assetType = LocalGridOarCodec.ASSET_TYPE_SOUND,
                    invType = 1,
                ),
            ),
            faceMaterialOverrides = mapOf(0 to MaterialOverride(textures = listOf(overrideTexId))),
            faceLegacyMaterials = mapOf(0 to LegacyMaterial(normMap = legacyNormId)),
        )

        val refs = LocalGridOarCodec.collectReferencedAssetTypes(listOf(prim))
        assertEquals(LocalGridOarCodec.ASSET_TYPE_TEXTURE, refs[defaultTexId])
        assertEquals(LocalGridOarCodec.ASSET_TYPE_MATERIAL, refs[defaultMatId])
        assertEquals(LocalGridOarCodec.ASSET_TYPE_MATERIAL, refs[face2MatId])
        assertEquals(LocalGridOarCodec.ASSET_TYPE_LSL, refs[scriptAssetId])
        assertEquals(LocalGridOarCodec.ASSET_TYPE_SOUND, refs[soundAssetId])
        assertEquals(LocalGridOarCodec.ASSET_TYPE_TEXTURE, refs[overrideTexId])
        assertEquals(LocalGridOarCodec.ASSET_TYPE_TEXTURE, refs[legacyNormId])
    }

    @Test
    fun importOarHandlesMalformedNewFieldsAndLegacyArchivesGracefully() {
        val malformedXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <SceneObjectGroup>
              <RootPart>
                <SceneObjectPart>
                  <Name>Resilient Prim</Name>
                  <GroupPosition><X>128</X><Y>128</Y><Z>25</Z></GroupPosition>
                  <Scale><X>1</X><Y>1</Y><Z>1</Z></Scale>
                  <Shape>
                    <Media>not valid llsd xml</Media>
                  </Shape>
                  <TextureAnimation>!!!not-base64!!!</TextureAnimation>
                  <ParticleSystem>AQID</ParticleSystem>
                  <PhysicsShapeType>NaN</PhysicsShapeType>
                  <Density>not-a-float</Density>
                  <Friction>Infinity</Friction>
                  <Restitution>-5</Restitution>
                  <GravityModifier>999</GravityModifier>
                  <CreatorID><Guid>not-a-uuid</Guid></CreatorID>
                  <SalePrice>bad-int</SalePrice>
                  <TaskInventory>
                    <TaskInventoryItem>
                      <ItemID><Guid>broken-uuid</Guid></ItemID>
                      <AssetID><Guid>also-broken</Guid></AssetID>
                      <Name>Bad Item</Name>
                      <Type>not-an-int</Type>
                    </TaskInventoryItem>
                  </TaskInventory>
                  <DynAttrs>
                    <RStore>
                      <Name>Linkpoint</Name>
                      <Store>broken-llsd</Store>
                    </RStore>
                  </DynAttrs>
                </SceneObjectPart>
              </RootPart>
            </SceneObjectGroup>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val oarBytes = buildGzipTar { tar ->
            writeTarEntry(tar, "objects/malformed.xml", malformedXml)
        }
        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(oarBytes))
        assertEquals(1, imported.prims.size)
        val prim = imported.prims.single()
        assertEquals("Resilient Prim", prim.name)
        assertNull(prim.textureAnim)
        assertNull(prim.particles)
        assertNotNull(prim.physicsData)
        assertEquals(ObjectPhysicsData.PHYSICS_SHAPE_PRIM, prim.physicsData!!.physicsShapeType)
        assertEquals(ObjectPhysicsData.DEFAULT_DENSITY, prim.physicsData.density, 0.001f)
        assertEquals(ObjectPhysicsData.DEFAULT_FRICTION, prim.physicsData.friction, 0.001f)
        assertEquals(ObjectPhysicsData.MIN_RESTITUTION, prim.physicsData.restitution, 0.001f)
        assertEquals(ObjectPhysicsData.MAX_GRAVITY_MULTIPLIER, prim.physicsData.gravityMultiplier, 0.001f)
        assertNotNull(prim.inspectInfo)
        assertNull(prim.inspectInfo!!.creatorId)
        assertEquals(0, prim.inspectInfo.salePrice)
        assertEquals(1, prim.taskInventory.size)
        assertNull(prim.taskInventory.single().assetId)
        assertTrue(prim.mediaEntries.isEmpty())
        assertTrue(prim.faceMaterialOverrides.isEmpty())
        assertTrue(prim.faceLegacyMaterials.isEmpty())
    }

    private fun listTarEntryNames(oarBytes: ByteArray): List<String> {
        val tarBytes = GZIPInputStream(ByteArrayInputStream(oarBytes)).use { it.readBytes() }
        val names = ArrayList<String>()
        var offset = 0
        while (offset + 512 <= tarBytes.size) {
            val header = tarBytes.copyOfRange(offset, offset + 512)
            offset += 512
            if (header.all { it.toInt() == 0 }) break
            val end = header.indexOfFirst { it.toInt() == 0 }.let { if (it < 0 || it > 100) 100 else it }
            val name = String(header, 0, end, Charsets.UTF_8)
            val sizeOctal = String(header, 124, 11, Charsets.US_ASCII).trim()
            val size = sizeOctal.toInt(8)
            names.add(name)
            offset += ((size + 511) / 512) * 512
        }
        return names
    }

    private fun oarPrimXml(name: String): ByteArray = "<SceneObjectGroup><RootPart><SceneObjectPart><Name>$name</Name></SceneObjectPart></RootPart></SceneObjectGroup>".toByteArray()

    private fun gzipTar(bytes: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        GZIPOutputStream(this).use { it.write(bytes) }
    }.toByteArray()

    private fun assertQuatApproxEquals(expected: Quat, actual: Quat, eps: Float = 0.001f) {
        val dot = abs(expected.x * actual.x + expected.y * actual.y + expected.z * actual.z + expected.w * actual.w)
        assertTrue("Expected quaternion $expected, got $actual (|dot|=$dot)", abs(1f - dot) < eps)
    }

    private fun readTarEntryBytes(oarBytes: ByteArray, targetName: String): ByteArray? {
        val tarBytes = GZIPInputStream(ByteArrayInputStream(oarBytes)).use { it.readBytes() }
        var offset = 0
        while (offset + 512 <= tarBytes.size) {
            val header = tarBytes.copyOfRange(offset, offset + 512)
            offset += 512
            if (header.all { it.toInt() == 0 }) break
            val end = header.indexOfFirst { it.toInt() == 0 }.let { if (it < 0 || it > 100) 100 else it }
            val name = String(header, 0, end, Charsets.UTF_8)
            val sizeOctal = String(header, 124, 11, Charsets.US_ASCII).trim()
            val size = sizeOctal.toInt(8)
            if (name == targetName) {
                return tarBytes.copyOfRange(offset, offset + size)
            }
            offset += ((size + 511) / 512) * 512
        }
        return null
    }

    private fun writeTarEntryWithPrefix(tar: ByteArrayOutputStream, prefix: String, name: String, data: ByteArray) {
        val header = ByteArray(512)
        fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(header, off)
        put(0, name.take(99))
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
        put(136, String.format(Locale.ROOT, "%011o\u0000", 0L))
        put(156, "0")
        put(257, "ustar\u000000")
        put(345, prefix.take(154))
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        put(148, String.format(Locale.ROOT, "%06o\u0000 ", header.sumOf { it.toInt() and 0xFF }))
        tar.write(header)
        tar.write(data)
        val pad = (512 - (data.size % 512)) % 512
        if (pad > 0) tar.write(ByteArray(pad))
    }

    private fun writeTarEntryWithType(tar: ByteArrayOutputStream, name: String, data: ByteArray, typeFlag: Char) {
        val header = ByteArray(512)
        fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(header, off)
        put(0, name.take(99))
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
        put(136, String.format(Locale.ROOT, "%011o\u0000", 0L))
        put(156, typeFlag.toString())
        put(257, "ustar\u000000")
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        put(148, String.format(Locale.ROOT, "%06o\u0000 ", header.sumOf { it.toInt() and 0xFF }))
        tar.write(header)
        tar.write(data)
        val pad = (512 - (data.size % 512)) % 512
        if (pad > 0) tar.write(ByteArray(pad))
    }

    private fun buildGzipTar(writer: (ByteArrayOutputStream) -> Unit): ByteArray {
        val tar = ByteArrayOutputStream()
        writer(tar)
        tar.write(ByteArray(1024))
        val gzipped = ByteArrayOutputStream()
        GZIPOutputStream(gzipped).use { it.write(tar.toByteArray()) }
        return gzipped.toByteArray()
    }

    private fun writeTarEntry(tar: ByteArrayOutputStream, name: String, data: ByteArray) {
        val header = ByteArray(512)
        fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(header, off)
        put(0, name.take(99))
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
        put(136, String.format(Locale.ROOT, "%011o\u0000", 0L))
        put(156, "0")
        put(257, "ustar\u000000")
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        put(148, String.format(Locale.ROOT, "%06o\u0000 ", header.sumOf { it.toInt() and 0xFF }))
        tar.write(header)
        tar.write(data)
        val pad = (512 - (data.size % 512)) % 512
        if (pad > 0) tar.write(ByteArray(pad))
    }
}

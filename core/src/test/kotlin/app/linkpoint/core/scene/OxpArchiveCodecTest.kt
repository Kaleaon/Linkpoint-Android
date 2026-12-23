package app.linkpoint.core.scene

import app.linkpoint.core.model.ObjectPermissionsLogic
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OxpArchiveCodecTest {
    @Test
    fun `round trips multi-prim linkset with textures materials features permissions and contents`() {
        val creatorId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val texId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val matId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
        val scriptAssetId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
        val notecardAssetId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee")
        val soundAssetId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff")

        val te = TextureEntry(
            default = FaceAppearance(
                textureId = texId,
                color = floatArrayOf(0.8f, 0.9f, 1.0f, 1.0f),
                repeatU = 2f,
                repeatV = 3f,
                glow = 0.25f,
                fullbright = true,
                bumpiness = 4,
                shininess = 2,
            ),
            faces = mapOf(
                1 to FaceAppearance(
                    textureId = texId,
                    color = floatArrayOf(1f, 0.5f, 0.25f, 0.75f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
            ),
        )

        val rootPrim = OxpPrim(
            linkNumber = 1,
            isRoot = true,
            name = "Skybridge Pavilion",
            description = "Root arch",
            position = Vec3(128f, 128f, 40f),
            rotation = Quat(0f, 0f, 0.70710677f, 0.70710677f),
            scale = Vec3(4f, 4f, 0.5f),
            params = PrimParams(pathCurve = 16, profileCurve = 1, profileHollow = 0.5f),
            flags = StudioPlanFlags(usePhysics = false, isTemporary = false, isPhantom = true, castShadows = true),
            light = LightParams(1f, 0.9f, 0.8f, 0.9f, 12f, 0.75f, 0.1f),
            lightImage = LightImageParams(texture = texId, fov = 1.2f, focus = 0.5f, ambiance = 0.2f),
            flexible = FlexibleParams(softness = 3, gravity = 0.4f, drag = 1.5f, wind = 0.2f, tension = 1.1f, force = Vec3(0f, 0.1f, 0f)),
            physics = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL, density = 500f, friction = 0.5f, restitution = 0.3f, gravityMultiplier = 1f),
            textures = te,
            pbrMaterialIds = listOf(matId),
            permissions = OxpPermissionsMetadata(
                creatorId = creatorId,
                ownerId = creatorId,
                baseMask = ObjectPermissionsLogic.PERM_ALL,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
            ),
            contents = listOf(
                OxpInventoryItem(
                    itemId = UUID.randomUUID(),
                    assetId = scriptAssetId,
                    name = "DoorController.lsl",
                    description = "Main script",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                ),
                OxpInventoryItem(
                    itemId = UUID.randomUUID(),
                    assetId = notecardAssetId,
                    name = "README",
                    description = "Instructions",
                    assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                    invType = 7,
                ),
                OxpInventoryItem(
                    itemId = UUID.randomUUID(),
                    assetId = soundAssetId,
                    name = "Chime",
                    description = "Door chime",
                    assetType = OxpArchiveCodec.ASSET_TYPE_SOUND,
                    invType = 1,
                ),
            ),
            hoverText = "Welcome",
            hoverTextColor = 0xFF00FFAA.toInt(),
        )

        val childPrim = OxpPrim(
            linkNumber = 2,
            isRoot = false,
            name = "Pillar",
            position = Vec3(130f, 128f, 41f),
            scale = Vec3(0.5f, 0.5f, 3f),
            params = PrimParams(pathCurve = 16, profileCurve = 0),
        )

        val archive = OxpArchive(
            formatVersion = OxpArchiveCodec.OXP_FORMAT_VERSION,
            name = "Skybridge Pavilion",
            description = "Full backup",
            author = creatorId.toString(),
            gridName = "Second Life",
            creationDateIso = "2026-12-22T12:00:00Z",
            linkset = listOf(rootPrim, childPrim),
            assets = mapOf(
                texId to OxpBundledAsset(texId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Marble", "j2c", byteArrayOf(1, 2, 3, 4)),
                matId to OxpBundledAsset(matId, OxpArchiveCodec.ASSET_TYPE_MATERIAL, "BrushedSteel", "gltf", """{"asset":{"version":"2.0"}}""".toByteArray()),
                scriptAssetId to OxpBundledAsset(scriptAssetId, OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, "DoorController.lsl", "lsl", "default { state_entry() {} }".toByteArray()),
                notecardAssetId to OxpBundledAsset(notecardAssetId, OxpArchiveCodec.ASSET_TYPE_NOTECARD, "README", "notecard", "Hello creator".toByteArray()),
                soundAssetId to OxpBundledAsset(soundAssetId, OxpArchiveCodec.ASSET_TYPE_SOUND, "Chime", "ogg", byteArrayOf(0x4F, 0x67, 0x67, 0x53)),
            ),
        )

        val bytes = OxpArchiveCodec.writeToBytes(archive)
        assertTrue(OxpArchiveCodec.looksLikeZipArchive(bytes))

        val decoded = OxpArchiveCodec.readBytes(bytes)
        assertEquals(OxpArchiveCodec.OXP_FORMAT_VERSION, decoded.formatVersion)
        assertEquals("Skybridge Pavilion", decoded.name)
        assertEquals("Second Life", decoded.gridName)
        assertEquals(2, decoded.linkset.size)
        assertEquals(0, decoded.rootIndex)

        val decodedRoot = decoded.linkset[0]
        assertEquals("Skybridge Pavilion", decodedRoot.name)
        assertEquals(true, decodedRoot.flags.isPhantom)
        assertEquals(0.5f, decodedRoot.params.profileHollow, 0.001f)
        assertEquals(listOf(matId), decodedRoot.pbrMaterialIds)
        assertEquals(3, decodedRoot.contents.size)
        assertEquals("Welcome", decodedRoot.hoverText)
        assertEquals(0xFF00FFAA.toInt(), decodedRoot.hoverTextColor)
        assertEquals(texId, decodedRoot.textures?.default?.textureId)
        assertEquals(true, decodedRoot.textures?.default?.fullbright)

        val summary = decoded.summarize()
        assertEquals(2, summary.primCount)
        assertEquals(1, summary.textureCount)
        assertEquals(1, summary.pbrMaterialCount)
        assertEquals(1, summary.scriptCount)
        assertEquals(1, summary.notecardCount)
        assertEquals(1, summary.soundCount)

        assertArrayEquals(byteArrayOf(1, 2, 3, 4), decoded.assets[texId]?.bytes)
        assertEquals("default { state_entry() {} }", String(decoded.assets[scriptAssetId]!!.bytes))
    }

    @Test
    fun `rejects zip path traversal entry`() {
        val raw = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("../evil.xml"))
                zos.write("<llsd><map /></llsd>".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

        try {
            val _ = OxpArchiveCodec.readBytes(raw)
            fail("Expected OxpCodecException for path traversal")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.UnsafeEntryPath)
        }
    }

    @Test
    fun `enforces max entry bytes and max total bytes safety bounds`() {
        val texId = UUID.randomUUID()
        val archive = OxpArchive(
            name = "Oversized",
            linkset = listOf(OxpPrim(name = "Box")),
            assets = mapOf(
                texId to OxpBundledAsset(texId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Big", "j2c", ByteArray(2048) { 7 }),
            ),
        )
        val zipBytes = OxpArchiveCodec.writeToBytes(archive)

        try {
            val _ = OxpArchiveCodec.readBytes(
                zipBytes,
                limits = OxpReadLimits(maxEntryBytes = 512L),
            )
            fail("Expected EntrySizeLimitExceeded")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.EntrySizeLimitExceeded)
        }

        try {
            val _ = OxpArchiveCodec.readBytes(
                zipBytes,
                limits = OxpReadLimits(maxTotalUncompressedBytes = 1024L),
            )
            fail("Expected TotalSizeLimitExceeded")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.TotalSizeLimitExceeded)
        }
    }

    @Test
    fun `enforces max prim count limit`() {
        val archive = OxpArchive(
            name = "Many Prims",
            linkset = List(5) { idx -> OxpPrim(linkNumber = idx + 1, isRoot = idx == 0, name = "Prim $idx") },
        )
        val zipBytes = OxpArchiveCodec.writeToBytes(archive)
        try {
            val _ = OxpArchiveCodec.readBytes(zipBytes, limits = OxpReadLimits(maxPrims = 3))
            fail("Expected PrimLimitExceeded")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.PrimLimitExceeded)
        }
    }

    @Test
    fun `write enforces maxPrims maxEntries maxEntryBytes and maxTotalUncompressedBytes before writing`() {
        val tex1 = UUID.randomUUID()
        val tex2 = UUID.randomUUID()

        // 1. maxPrims exceeded
        val manyPrims = OxpArchive(
            name = "Too Many Prims",
            linkset = List(4) { idx -> OxpPrim(linkNumber = idx + 1, isRoot = idx == 0, name = "Prim $idx") },
        )
        val primOut = ByteArrayOutputStream()
        try {
            val _ = OxpArchiveCodec.write(manyPrims, primOut, limits = OxpReadLimits(maxPrims = 3))
            fail("Expected PrimLimitExceeded")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.PrimLimitExceeded)
            assertEquals(0, primOut.size())
        }

        // 2. maxEntries exceeded (manifest.xml + 2 assets = 3 entries > maxEntries = 2)
        val multiAssetArchive = OxpArchive(
            name = "Too Many Entries",
            linkset = listOf(OxpPrim(name = "Box")),
            assets = mapOf(
                tex1 to OxpBundledAsset(tex1, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "A", "j2c", ByteArray(128) { 1 }),
                tex2 to OxpBundledAsset(tex2, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "B", "j2c", ByteArray(128) { 2 }),
            ),
        )
        val entryCountOut = ByteArrayOutputStream()
        try {
            val _ = OxpArchiveCodec.write(multiAssetArchive, entryCountOut, limits = OxpReadLimits(maxEntries = 2))
            fail("Expected ZipEntryLimitExceeded")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.ZipEntryLimitExceeded)
            assertEquals(0, entryCountOut.size())
        }

        // 3. maxEntryBytes exceeded on asset
        val assetSizeOut = ByteArrayOutputStream()
        val bigAssetArchive = OxpArchive(
            name = "Big Asset",
            linkset = listOf(OxpPrim(name = "Box")),
            assets = mapOf(
                tex1 to OxpBundledAsset(tex1, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Huge", "j2c", ByteArray(4096) { 3 }),
            ),
        )
        try {
            val _ = OxpArchiveCodec.write(bigAssetArchive, assetSizeOut, limits = OxpReadLimits(maxEntryBytes = 2048L))
            fail("Expected EntrySizeLimitExceeded for asset")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.EntrySizeLimitExceeded)
            assertEquals(0, assetSizeOut.size())
        }

        // 4. maxEntryBytes exceeded on manifest.xml
        val manifestSizeOut = ByteArrayOutputStream()
        try {
            val _ = OxpArchiveCodec.write(manyPrims, manifestSizeOut, limits = OxpReadLimits(maxEntryBytes = 64L))
            fail("Expected EntrySizeLimitExceeded for manifest")
        } catch (e: OxpCodecException) {
            val failure = e.failure
            assertTrue(failure is OxpParseFailure.EntrySizeLimitExceeded)
            assertEquals(OxpArchiveCodec.MANIFEST_ENTRY, (failure as OxpParseFailure.EntrySizeLimitExceeded).entryName)
            assertEquals(0, manifestSizeOut.size())
        }

        // 5. maxTotalUncompressedBytes exceeded
        val totalSizeOut = ByteArrayOutputStream()
        try {
            val _ = OxpArchiveCodec.write(
                multiAssetArchive,
                totalSizeOut,
                limits = OxpReadLimits(maxEntryBytes = 64L * 1024L, maxTotalUncompressedBytes = 512L),
            )
            fail("Expected TotalSizeLimitExceeded")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.TotalSizeLimitExceeded)
            assertEquals(0, totalSizeOut.size())
        }
    }

    @Test
    fun `round trips legacy Blinn-Phong materials in archive manifest`() {
        val matId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        val normId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val specId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val legacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = normId,
            normTransform = TextureTransform(offsetU = 0.25f, offsetV = -0.5f, scaleU = 2f, scaleV = 3f, rotation = 0.5f),
            specMap = specId,
            specTransform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 1.5f, scaleV = 1.5f, rotation = 0.25f),
            specColorR = 0.8f,
            specColorG = 0.6f,
            specColorB = 0.4f,
            specColorA = 1f,
            specExp = 90,
            envIntensity = 42,
        )
        val archive = OxpArchive(
            name = "Legacy Mat Prim",
            linkset = listOf(
                OxpPrim(
                    name = "BlinnPhongBox",
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = FaceAppearance.BLANK_ID,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = matId,
                        ),
                        faces = emptyMap(),
                    ),
                ),
            ),
            legacyMaterials = mapOf(matId to legacyMat),
        )

        val decoded = OxpArchiveCodec.readBytes(OxpArchiveCodec.writeToBytes(archive))
        val roundTripped = decoded.legacyMaterials[matId]
        assertEquals(legacyMat, roundTripped)
        assertEquals(matId, decoded.linkset.first().textures?.default?.materialId)
    }

    @Test
    fun `round trips coordinate_space marker and preserves missing client on third-party archives`() {
        val markedArchive = OxpArchive(
            name = "Marked Region Build",
            linkset = listOf(OxpPrim(linkNumber = 1, isRoot = true, name = "Root")),
            coordinateSpace = OxpArchiveCodec.COORDINATE_SPACE_REGION,
        )
        val markedDecoded = OxpArchiveCodec.readBytes(OxpArchiveCodec.writeToBytes(markedArchive))
        assertEquals(OxpArchiveCodec.COORDINATE_SPACE_REGION, markedDecoded.coordinateSpace)
        assertTrue(markedDecoded.hasRegionCoordinateSpace)
        assertEquals(OxpArchiveCodec.DEFAULT_CLIENT_NAME, markedDecoded.client)

        val unmarkedArchive = OxpArchive(
            name = "Unmarked Legacy Build",
            linkset = listOf(OxpPrim(linkNumber = 1, isRoot = true, name = "Root")),
        )
        val unmarkedDecoded = OxpArchiveCodec.readBytes(OxpArchiveCodec.writeToBytes(unmarkedArchive))
        assertEquals(null, unmarkedDecoded.coordinateSpace)
        assertEquals(false, unmarkedDecoded.hasRegionCoordinateSpace)

        // Third-party manifest omitting `client` must not be mislabeled as Linkpoint-Android.
        val rawThirdParty = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry(OxpArchiveCodec.MANIFEST_ENTRY))
                val xml = """
                    <llsd>
                      <map>
                        <key>format_version</key><integer>2</integer>
                        <key>name</key><string>Firestorm House</string>
                        <key>linkset</key>
                        <array>
                          <map>
                            <key>link_number</key><integer>1</integer>
                            <key>is_root</key><boolean>true</boolean>
                            <key>name</key><string>Root</string>
                          </map>
                        </array>
                      </map>
                    </llsd>
                """.trimIndent()
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }.toByteArray()
        val thirdPartyDecoded = OxpArchiveCodec.readBytes(rawThirdParty)
        assertEquals("", thirdPartyDecoded.client)
        assertEquals(null, thirdPartyDecoded.coordinateSpace)
    }

    @Test
    fun `accepts valid archive with standard empty directory entries`() {
        val archive = OxpArchive(
            name = "WithDirs",
            linkset = listOf(OxpPrim(name = "Root")),
        )
        val baseZipBytes = OxpArchiveCodec.writeToBytes(archive)
        val manifestBytes = ByteArrayOutputStream().apply {
            java.util.zip.ZipInputStream(baseZipBytes.inputStream()).use { zis ->
                val entry = zis.nextEntry
                requireNotNull(entry)
                val _ = zis.copyTo(this)
            }
        }.toByteArray()

        val withDirs = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("assets/"))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry(OxpArchiveCodec.MANIFEST_ENTRY))
                zos.write(manifestBytes)
                zos.closeEntry()
            }
        }.toByteArray()

        val decoded = OxpArchiveCodec.readBytes(withDirs)
        assertEquals("WithDirs", decoded.name)
        assertEquals(1, decoded.linkset.size)
    }

    @Test
    fun `rejects archive exceeding maxEntries with directory entries`() {
        val raw = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                for (i in 0 until 5) {
                    zos.putNextEntry(ZipEntry("dir_$i/"))
                    zos.closeEntry()
                }
            }
        }.toByteArray()

        try {
            val _ = OxpArchiveCodec.readBytes(raw, limits = OxpReadLimits(maxEntries = 3))
            fail("Expected ZipEntryLimitExceeded for excessive directory entries")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.ZipEntryLimitExceeded)
        }
    }

    @Test
    fun `rejects directory entry with oversized payload`() {
        val raw = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("assets/"))
                zos.write(ByteArray(1024) { 0x41 })
                zos.closeEntry()
            }
        }.toByteArray()

        try {
            val _ = OxpArchiveCodec.readBytes(raw, limits = OxpReadLimits(maxEntryBytes = 256L))
            fail("Expected EntrySizeLimitExceeded for oversized directory payload")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.EntrySizeLimitExceeded)
        }

        try {
            val _ = OxpArchiveCodec.readBytes(raw, limits = OxpReadLimits(maxTotalUncompressedBytes = 512L))
            fail("Expected TotalSizeLimitExceeded for oversized directory payload")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.TotalSizeLimitExceeded)
        }
    }

    @Test
    fun `rejects directory entry with unsafe path traversal`() {
        val raw = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("../evil/"))
                zos.closeEntry()
            }
        }.toByteArray()

        try {
            val _ = OxpArchiveCodec.readBytes(raw)
            fail("Expected UnsafeEntryPath for directory path traversal")
        } catch (e: OxpCodecException) {
            assertTrue(e.failure is OxpParseFailure.UnsafeEntryPath)
        }
    }
}

package app.linkpoint.core.scene

import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PrimforgeProjectCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64

class StudioPlanLegacyTextureCodecTest {
    private val textureId = UUID.fromString("00000000-0000-4000-8000-000000000101")

    private fun legacyPlan(encoded: String): String = """{"version":1,"name":"Texture plan","prims":[],"localTextures":[{"localTextureId":"$textureId","name":"Pixel","imageBytesBase64":"$encoded"}]}"""

    private fun pngWithPaddedEncoding(): ByteArray = (1..5).asSequence().map { width ->
        MinimalRgbaPngCodec.encodePng(ByteArray(width * 4) { 64 }, width, 1)
    }.first { it.size % 3 != 0 }

    @Test
    fun legacyPaddedTextureStillRoundTripsThroughProjectImport() {
        val png = pngWithPaddedEncoding()
        val padded = Base64.Default.encode(png)
        assertTrue(padded.endsWith("="))
        val json = legacyPlan(padded)
        val texture = StudioPlanCodec.parse(json).localTextures.single()
        assertEquals(textureId, texture.localTextureId)
        assertEquals("Pixel", texture.name)
        assertArrayEquals(png, texture.imageBytes)
        val project = StudioPlanCodec.readProject(json.byteInputStream())
        assertArrayEquals(png, requireNotNull(project.assets[textureId]).bytes)
    }

    @Test
    fun legacyUnpaddedTextureStillRoundTripsThroughProjectImport() {
        val png = pngWithPaddedEncoding()
        val padded = Base64.Default.encode(png)
        val unpadded = padded.trimEnd('=')
        assertTrue(unpadded.length < padded.length)
        val json = legacyPlan(unpadded)
        val texture = StudioPlanCodec.parse(json).localTextures.single()
        assertEquals(textureId, texture.localTextureId)
        assertArrayEquals(png, texture.imageBytes)
        val project = StudioPlanCodec.readProject(json.byteInputStream())
        assertArrayEquals(png, requireNotNull(project.assets[textureId]).bytes)
    }

    @Test
    fun legacyEmptyTextureRemainsEmpty() {
        assertArrayEquals(ByteArray(0), StudioPlanCodec.parse(legacyPlan("")).localTextures.single().imageBytes)
    }

    @Test
    fun parseRestoresSculptPhysicsDataAndMaterialIdsAndComputesMissingAssets() {
        val sculptAssetId = UUID.fromString("11111111-1111-4000-8000-000000000001")
        val matIdA = UUID.fromString("11111111-1111-4000-8000-000000000002")
        val matIdB = UUID.fromString("11111111-1111-4000-8000-000000000003")
        val json = """
            {
              "version": 1,
              "name": "Legacy Full Fields",
              "prims": [
                {
                  "name": "Sculpted Wall",
                  "sculpt": {"assetId": "$sculptAssetId", "type": 5},
                  "physicsData": {
                    "physicsShapeType": 2,
                    "density": 900.0,
                    "friction": 0.45,
                    "restitution": 0.35,
                    "gravityMultiplier": 0.8
                  },
                  "materialIds": ["$matIdA", "$matIdB"]
                }
              ]
            }
        """.trimIndent()

        val parsed = StudioPlanCodec.parse(json)
        val prim = parsed.prims.single()
        assertEquals(SculptInfo(assetId = sculptAssetId, type = 5), prim.sculpt)
        assertEquals(
            ObjectPhysicsData(
                physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
                density = 900f,
                friction = 0.45f,
                restitution = 0.35f,
                gravityMultiplier = 0.8f,
            ),
            prim.physicsData,
        )
        assertEquals(listOf(matIdA, matIdB), prim.materialIds)

        val result = StudioPlanCodec.readProjectResult(json.byteInputStream())
        assertTrue(result.appliedMigrations.isEmpty())
        assertEquals(setOf(sculptAssetId, matIdA, matIdB), result.missingAssetIds)
        val converted = result.project.prims.single()
        assertEquals(prim.sculpt, converted.sculpt)
        assertEquals(prim.physicsData, converted.physicsData)
        assertEquals(prim.materialIds, converted.materialIds)
    }

    @Test
    fun parseWrapsMalformedJsonTypesAndInvalidBase64InTypedInvalidJsonException() {
        val malformedInputs = listOf(
            """{"version":1,"name":"Bad Prims","prims":"not-an-array"}""",
            """{"version":1,"name":"Bad Prim Item","prims":[123]}""",
            """{"version":1,"name":"Bad Faces","prims":[{"name":"P","textures":{"faces":{"0":"not-an-object"}}}]}""",
            """{"version":1,"name":"Bad MaterialIds","prims":[{"name":"P","materialIds":[{}]}]}""",
            """{"version":1,"name":"Bad LocalTextures","prims":[],"localTextures":"oops"}""",
            legacyPlan("!!!not-valid-base64!!!"),
        )
        for (input in malformedInputs) {
            val err = runCatching { StudioPlanCodec.parse(input) }.exceptionOrNull() as? StudioPlanParseException
            assertNotNull("Expected StudioPlanParseException for input: $input", err)
            assertEquals(StudioPlanParseFailure.InvalidJson, err!!.failure)
        }
    }

    @Test
    fun readProjectResultAppliesMigrationsForZipAndEnforcesLimitsForLegacyJson() {
        val v1Manifest = """{"schemaVersion":1,"projectId":"mig-1","projectName":"Migrated Zip","assetIndex":{}}"""
        val v1Scene = """{"regionName":"Migrated Zip","prims":[{"localId":1,"name":"Block"}]}"""
        val zipBytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry(PrimforgeProjectCodec.MANIFEST_ENTRY))
                zip.write(v1Manifest.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(PrimforgeProjectCodec.SCENE_ENTRY))
                zip.write(v1Scene.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()

        val zipResult = StudioPlanCodec.readProjectResult(ByteArrayInputStream(zipBytes))
        assertEquals("Migrated Zip", zipResult.project.manifest.projectName)
        assertTrue(zipResult.appliedMigrations.isNotEmpty())
        assertTrue(zipResult.missingAssetIds.isEmpty())

        val oversizedLegacy = """{"version":1,"name":"Oversized","prims":[{"name":"A"}]}"""
        val limitErr = runCatching {
            StudioPlanCodec.readProjectResult(
                input = oversizedLegacy.byteInputStream(),
                limits = PfsReadLimits(maxEntryBytes = 10L),
            )
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.InvalidArchive, limitErr?.failure)
    }

    @Test
    fun localGridServerImportPfsAcceptsLegacyJsonAndReportsMissingAssets() {
        val sculptId = UUID.fromString("22222222-1111-4000-8000-000000000001")
        val legacyJson = """
            {
              "version": 1,
              "name": "Server Legacy Import",
              "prims": [
                {
                  "name": "Server Relic",
                  "sculpt": {"assetId": "$sculptId", "type": 1}
                }
              ]
            }
        """.trimIndent()
        val dir = Files.createTempDirectory("local-grid-server-legacy-pfs").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        )
        try {
            val result = server.importPfs(legacyJson.byteInputStream())
            assertEquals("Server Legacy Import", result.project.manifest.projectName)
            assertEquals(setOf(sculptId), result.missingAssetIds)
            assertEquals("Server Relic", server.sceneObjectsSnapshot().single().name)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }
}

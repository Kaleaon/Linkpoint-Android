import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.sim.LocalGridServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class OarBuilderLocalGridImportTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun importingOarBuilderDefaultArchiveRestoresLinksetsShapesAndServesBundledAssetsOverViewerAsset(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("oar-builder-local-grid-").toFile()
        val oarFile = File(tempDir, "default-test.oar")
        val residentsFile = File(tempDir, "residents.properties")
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        try {
            val buildResult = buildWorkloadOar(
                OarBuildConfig(
                    out = oarFile,
                    profile = OarWorkloadProfile.DEFAULT,
                    seed = DEFAULT_OAR_SEED,
                ),
            )
            assertTrue("Expected non-empty generated OAR", oarFile.length() > 0L)
            assertEquals(15, buildResult.rootObjectCount)
            assertEquals(17, buildResult.totalPrimCount)
            assertEquals(6, buildResult.assetCount)

            LocalGridServer(
                storageFile = residentsFile,
                advertisedHost = "127.0.0.1",
                httpPort = 0,
                udpPort = 0,
                bindAddress = "127.0.0.1",
            ).use { server ->
                val _ = server.start()
                val imported = oarFile.inputStream().use { input ->
                    server.importOar(input)
                }

                assertEquals(buildResult.totalPrimCount, imported.prims.size)
                assertEquals(buildResult.assetCount, imported.loadedAssetCount)
                assertEquals(0, imported.skippedAssetCount)

                val scene = server.sceneObjectsSnapshot()
                assertEquals(buildResult.totalPrimCount, scene.size)

                // Verify linkset root + children hierarchy
                val linkRoot = scene.firstOrNull { it.name == "Linkset root" }
                assertNotNull("Linkset root must be imported", linkRoot)
                assertEquals(0L, linkRoot!!.parentId)
                val childA = scene.firstOrNull { it.name == "Linkset child A" }
                val childB = scene.firstOrNull { it.name == "Linkset child B" }
                assertNotNull("Linkset child A must be imported", childA)
                assertNotNull("Linkset child B must be imported", childB)
                assertEquals(linkRoot.localId, childA!!.parentId)
                assertEquals(linkRoot.localId, childB!!.parentId)
                assertEquals(2, childA.linkOrder)
                assertEquals(3, childB.linkOrder)
                assertEquals(1.5f, childA.z, 0.001f)
                assertEquals(1.5f, childB.x, 0.001f)

                // Verify shape parameters (hollow twisted box & sphere)
                val hollowBox = scene.first { it.name == "Hollow twisted box" }
                assertEquals(1.0f, hollowBox.params.profileHollow, 0.001f)
                assertEquals(0.90f, hollowBox.params.twist, 0.01f)
                assertEquals(-0.90f, hollowBox.params.twistBegin, 0.01f)
                assertEquals(0.40f, hollowBox.params.taperX, 0.01f)

                val sphere = scene.first { it.name == "Sphere" }
                assertEquals(5, sphere.params.profileCurve)
                assertEquals(32, sphere.params.pathCurve)

                // Verify sculpt, mesh, hover text, and textures
                val sculptSphere = scene.first { it.name == "Sculpt sphere" }
                assertNotNull(sculptSphere.sculpt)
                assertEquals(SculptKind.SCULPT, sculptSphere.sculpt!!.kind)

                val meshPyramid = scene.first { it.name == "LLMesh pyramid" }
                val meshSculpt = checkNotNull(meshPyramid.sculpt) { "LLMesh pyramid must retain its sculpt metadata" }
                assertEquals(SculptKind.MESH, meshSculpt.kind)
                val meshId = meshSculpt.assetId

                val sign = scene.first { it.name == "Sign" }
                assertEquals("Linkpoint test", sign.text)

                val box = scene.first { it.name == "Box" }
                assertNotNull(box.textures)
                val checkerTexId = box.textures!!.default.textureId

                // Verify importedAssetBytes holds bundled texture and mesh bytes
                val expectedTexBytes = server.importedAssetBytes(checkerTexId)
                val expectedMeshBytes = server.importedAssetBytes(meshId)
                assertNotNull("Checker texture must be stored in LocalGridServer.importedAssets", expectedTexBytes)
                assertNotNull("Pyramid mesh must be stored in LocalGridServer.importedAssets", expectedMeshBytes)
                assertTrue(expectedTexBytes!!.isNotEmpty())
                assertTrue(expectedMeshBytes!!.isNotEmpty())

                // Verify ViewerAsset HTTP capability serves bundled texture & mesh bytes
                val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Oar Builder", "local", deviceId = "oar-builder-test"))
                val seedResp = http.post(
                    login.seedCapability,
                    Llsd.toXml(listOf("ViewerAsset", "GetTexture", "GetMesh2")).toByteArray(Charsets.UTF_8),
                    "application/llsd+xml",
                )
                assertEquals(200, seedResp.status)
                val caps = Llsd.parseXml(seedResp.body).asLlsdMap()!!
                val viewerAssetUrl = caps["ViewerAsset"] as String

                val texResp = http.get("$viewerAssetUrl?texture_id=$checkerTexId")
                assertEquals(200, texResp.status)
                assertArrayEquals(expectedTexBytes, texResp.body)

                val meshResp = http.get("$viewerAssetUrl?mesh_id=$meshId")
                assertEquals(200, meshResp.status)
                assertArrayEquals(expectedMeshBytes, meshResp.body)

                // Re-export from LocalGridServer and verify assets are preserved
                val reExported = ByteArrayOutputStream()
                val exportSummary = server.exportOar(reExported)
                assertEquals(buildResult.totalPrimCount, exportSummary.primCount)
                assertTrue("Re-exported OAR should include referenced assets", exportSummary.assetCount >= 5)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}

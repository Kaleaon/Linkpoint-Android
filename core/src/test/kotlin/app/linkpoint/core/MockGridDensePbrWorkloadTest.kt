package app.linkpoint.core

import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.FaceSpec
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.mock.Wire
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.UUID

/**
 * Companion glTF 2.0 PBR workload test backed by [MockGrid].
 *
 * Stock OpenSim 0.9.3.0 does not echo `PARAMS_RENDER_MATERIAL (0x80)` extra parameters on wire
 * `ObjectUpdate` packets, so this deterministic [MockGrid] companion test exercises the full
 * client glTF PBR pipeline end-to-end:
 *   1. `ObjectUpdate` extra params containing `PARAMS_RENDER_MATERIAL (0x80)` material UUIDs.
 *   2. `ViewerAsset` HTTP capability serving `/?material_id=<uuid>` LLSD-wrapped glTF 2.0 assets.
 *   3. [MaterialFetcher] decoding and timing all PBR materials with zero failures.
 *   4. [TextureFetcher] decoding all referenced 256x256 and 512x512 J2K PBR slot textures.
 */
class MockGridDensePbrWorkloadTest {
    private fun deterministicUuid(key: String): UUID = UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8))

    private fun proceduralJ2kTexture(
        seed: Long,
        tag: String,
        size: Int,
        components: Int = 3,
    ): ByteArray {
        val rng = Random(seed xor (tag.hashCode().toLong() * 0x9E3779B97F4A7C15UL.toLong()))
        val rBase = rng.nextInt(180) + 40
        val gBase = rng.nextInt(180) + 40
        val bBase = rng.nextInt(180) + 40
        val pixels = ByteArray(size * size * components)
        var idx = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val checker = (((x / 16) + (y / 16)) and 1) == 0
                pixels[idx++] = (if (checker) rBase else 255 - rBase).toByte()
                pixels[idx++] = (if (checker) gBase else 255 - gBase).toByte()
                pixels[idx++] = (if (checker) bBase else 255 - bBase).toByte()
                if (components == 4) {
                    pixels[idx++] = (if (checker) 255 else 190).toByte()
                }
            }
        }
        return J2kEncoder.encode(
            width = size,
            height = size,
            components = components,
            pixels = pixels,
            options = J2kEncodeOptions(maxDimension = size, resizeToPowerOfTwo = true),
        ).bytes
    }

    private fun encodeGltfMaterialAsset(material: GltfMaterial): ByteArray = LlsdBinary.encode(
        mapOf(
            "version" to "1.1",
            "type" to GltfMaterial.ASSET_TYPE,
            "data" to material.toGltfJson(),
        ),
    )

    private suspend fun <T> eventually(
        timeoutMs: Long = 15_000,
        what: String,
        f: () -> T?,
    ): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun mockGridDensePbrWorkloadDecodesRenderMaterialsAndRealisticSlotTextures() = runBlocking {
        val seed = 1337L
        val grid = MockGrid()

        // 18 procedural J2K PBR slot textures (512x512 baseColor, 256x256 normal & metallicRoughness)
        val texIds =
            List(18) { i ->
                val id = deterministicUuid("mock-dense-pbr-tex-$i")
                val size = if (i % 3 == 0) 512 else 256
                val comps = if (i % 6 == 5) 4 else 3
                grid.extraTextures[id] = proceduralJ2kTexture(seed, "pbr-tex-$i", size = size, components = comps)
                id
            }

        // 6 glTF 2.0 PBR materials referencing embedded slot textures
        val materialIds =
            List(6) { m ->
                val id = deterministicUuid("mock-dense-pbr-mat-$m")
                val baseTex = texIds[m * 3]
                val normalTex = texIds[m * 3 + 1]
                val mrTex = texIds[m * 3 + 2]
                val mat =
                    GltfMaterial(
                        baseColor = floatArrayOf(0.85f, 0.7f + (m % 3) * 0.08f, 0.6f + (m % 2) * 0.2f, 1f),
                        metallicFactor = if (m % 2 == 0) 0.85f else 0.15f,
                        roughnessFactor = 0.2f + (m % 4) * 0.2f,
                        alphaMode = if (m == 5) AlphaMode.BLEND else AlphaMode.OPAQUE,
                        textures =
                        mapOf(
                            TextureSlot.BASE_COLOR to baseTex,
                            TextureSlot.NORMAL to normalTex,
                            TextureSlot.METALLIC_ROUGHNESS to mrTex,
                        ),
                    )
                grid.extraMaterials[id] = encodeGltfMaterialAsset(mat)
                id
            }

        // 12 scene prims carrying PARAMS_RENDER_MATERIAL (0x80) extra params
        for (i in 0 until 12) {
            val matId = materialIds[i % materialIds.size]
            val texId = texIds[i % texIds.size]
            grid.extraWorldObjects +=
                ObjectSpec(
                    localId = 200L + i,
                    fullId = deterministicUuid("mock-dense-pbr-obj-$i"),
                    position = Vec3(120f + (i % 4) * 3f, 120f + (i / 4) * 3f, 30f),
                    scale = Vec3(1.5f, 1.5f, 1.5f),
                    textureEntry = Wire.textureEntry(FaceSpec(texId)),
                    materialIds = listOf(matId),
                )
        }

        val _ = grid.start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)

        try {
            val login =
                LoginClient.login(
                    http,
                    LoginRequest(
                        grid = Grid("mock", "Mock Grid", grid.loginUrl),
                        username = "Test User",
                        password = "secret",
                        deviceId = "mock-dense-pbr-test",
                    ),
                )
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val _ =
                eventually(what = "ViewerAsset and GetTexture capabilities") {
                    session.capabilities.value.takeIf { "ViewerAsset" in it && "GetTexture" in it }
                }

            val pbrObjects =
                eventually(what = "all 12 PBR objects with PARAMS_RENDER_MATERIAL (0x80)") {
                    val found = session.scene.snapshot().filter { it.materialIds.isNotEmpty() }
                    found.takeIf { it.size >= 12 }
                }
            val discoveredMaterialIds = pbrObjects.flatMap { it.materialIds }.distinct()
            assertEquals("Expected all 6 distinct PBR material UUIDs parsed from 0x80 extra params", materialIds.toSet(), discoveredMaterialIds.toSet())

            val materials = MaterialFetcher(http, scope, { session.capabilities.value["ViewerAsset"] })
            val matStartNs = System.nanoTime()
            discoveredMaterialIds.forEach { val _ = materials.request(it) }
            eventually(what = "all 6 glTF PBR materials decoded via MaterialFetcher") {
                Unit.takeIf { discoveredMaterialIds.all { materials.peek(it) != null || materials.failure(it) != null } }
            }
            val matDecodeMs = (System.nanoTime() - matStartNs) / 1_000_000L

            val decodedMaterials = discoveredMaterialIds.mapNotNull { materials.peek(it) }
            val failedMaterials = discoveredMaterialIds.count { materials.failure(it) != null }
            assertEquals("Expected 6 glTF PBR materials decoded", 6, decodedMaterials.size)
            assertEquals("Expected zero material decode failures", 0, failedMaterials)
            assertTrue("Expected MockGrid ViewerAsset material_id requests", grid.materialRequests.size >= 6)

            val slotTexIds = decodedMaterials.flatMap { it.textures.values }.distinct()
            assertEquals("Expected all 18 PBR slot texture UUIDs referenced", 18, slotTexIds.size)

            val textures = TextureFetcher(http, scope, { session.capabilities.value["GetTexture"] })
            val texStartNs = System.nanoTime()
            slotTexIds.forEach { val _ = textures.request(it) }
            eventually(timeoutMs = 30_000, what = "all 18 PBR slot textures decoded via TextureFetcher") {
                Unit.takeIf { slotTexIds.all { textures.peek(it) != null || textures.failure(it) != null } }
            }
            val texDecodeMs = (System.nanoTime() - texStartNs) / 1_000_000L

            var count512 = 0
            for (texId in slotTexIds) {
                val img = textures.peek(texId)
                assertNotNull("Expected PBR slot texture $texId to decode without error", img)
                assertTrue("Expected texture >= 256x256, got ${img!!.width}x${img.height}", img.width >= 256 && img.height >= 256)
                if (img.width >= 512 && img.height >= 512) count512++
            }
            assertEquals("Expected 6 baseColor 512x512 textures decoded", 6, count512)

            println(
                "MOCK_PBR_WORKLOAD pbrObjects=${pbrObjects.size} materialsDecoded=${decodedMaterials.size} " +
                    "materialsFailed=$failedMaterials materialDecodeMs=$matDecodeMs " +
                    "slotTexturesDecoded=${slotTexIds.size} slotTextureDecodeMs=$texDecodeMs",
            )
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            grid.close()
        }
    }
}

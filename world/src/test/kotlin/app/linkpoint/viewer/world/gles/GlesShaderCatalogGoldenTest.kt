package app.linkpoint.viewer.world.gles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.MessageDigest

/**
 * Byte-for-byte golden digest regression test for [GlesShaderCatalog].
 *
 * Digests were captured pre-split from the monolithic `GlesShaderLibrary.kt` across
 * every `(GlesShaderProgramId, useEs3, GlesShaderProfile)` combination and every
 * `instancedShaderPair` combination.
 */
class GlesShaderCatalogGoldenTest {
    @Test
    fun `every standard shaderPair matches pre-split GLSL output byte-for-byte`() {
        var checked = 0
        val mismatches = mutableListOf<String>()
        for (id in GlesShaderProgramId.entries) {
            for (useEs3 in listOf(false, true)) {
                for (profile in GlesShaderProfile.entries) {
                    val key = Triple(id, useEs3, profile)
                    val expected = EXPECTED_STANDARD_DIGESTS[key]
                        ?: error("Missing golden digest for $key")
                    val pair = GlesShaderCatalog.shaderPair(id, useEs3 = useEs3, profile = profile)
                    val actual = sha256(pair)
                    if (actual != expected) {
                        mismatches += "GLSL mismatch for $key expected=$expected actual=$actual"
                    }
                    checked++
                }
            }
        }
        assertEquals(EXPECTED_STANDARD_DIGESTS.size, checked)
        assertEquals(emptyList<String>(), mismatches)
    }

    @Test
    fun `every instancedShaderPair matches pre-split GLSL output byte-for-byte`() {
        var nonNullCount = 0
        val mismatches = mutableListOf<String>()
        for (id in GlesShaderProgramId.entries) {
            for (profile in GlesShaderProfile.entries) {
                val key = id to profile
                val pair = GlesShaderCatalog.instancedShaderPair(id, profile = profile)
                val expected = EXPECTED_INSTANCED_DIGESTS[key]
                if (expected == null) {
                    assertNull("Expected null instanced shader for $key", pair)
                } else {
                    val actual = requireNotNull(pair) { "Expected non-null instanced shader for $key" }
                    val digest = sha256(actual)
                    if (digest != expected) {
                        mismatches += "Instanced GLSL mismatch for $key expected=$expected actual=$digest"
                    }
                    nonNullCount++
                }
            }
        }
        assertEquals(EXPECTED_INSTANCED_DIGESTS.size, nonNullCount)
        assertEquals(emptyList<String>(), mismatches)
    }

    private fun sha256(pair: GlesShaderPair): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(pair.glslVersionLabel.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(pair.vertexSource.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(pair.fragmentSource.toByteArray(Charsets.UTF_8))
        return md.digest().toHexString()
    }

    private companion object {
        val EXPECTED_STANDARD_DIGESTS: Map<Triple<GlesShaderProgramId, Boolean, GlesShaderProfile>, String> =
            mapOf(
                Triple(GlesShaderProgramId.SKY, false, GlesShaderProfile.STANDARD) to
                    "72add4c14754da29c8283394162cc7a1199429e3c3ae2e3d9259a0066a0eec74",
                Triple(GlesShaderProgramId.SKY, false, GlesShaderProfile.CONSTRAINED) to
                    "72add4c14754da29c8283394162cc7a1199429e3c3ae2e3d9259a0066a0eec74",
                Triple(GlesShaderProgramId.SKY, true, GlesShaderProfile.STANDARD) to
                    "8dabb6e52574864db089df4bd3b2df86aa63b3e7ce42c4e9364d8618c8432bd7",
                Triple(GlesShaderProgramId.SKY, true, GlesShaderProfile.CONSTRAINED) to
                    "8dabb6e52574864db089df4bd3b2df86aa63b3e7ce42c4e9364d8618c8432bd7",
                Triple(GlesShaderProgramId.SKY_CLOUDS, false, GlesShaderProfile.STANDARD) to
                    "8937051799fc4054f3442d362445d7df4e731b4feed2283ca9ed3ca9ccdfc3ae",
                Triple(GlesShaderProgramId.SKY_CLOUDS, false, GlesShaderProfile.CONSTRAINED) to
                    "8937051799fc4054f3442d362445d7df4e731b4feed2283ca9ed3ca9ccdfc3ae",
                Triple(GlesShaderProgramId.SKY_CLOUDS, true, GlesShaderProfile.STANDARD) to
                    "6c767a7e8518f79f7997c44b7c40a5f261d81eb3a6ebdacbb37caa6c1f2014cc",
                Triple(GlesShaderProgramId.SKY_CLOUDS, true, GlesShaderProfile.CONSTRAINED) to
                    "6c767a7e8518f79f7997c44b7c40a5f261d81eb3a6ebdacbb37caa6c1f2014cc",
                Triple(GlesShaderProgramId.TERRAIN, false, GlesShaderProfile.STANDARD) to
                    "0968f8d0bf40c62820adc343493cc2169b18f8fba8666c35182c9dc8822092b6",
                Triple(GlesShaderProgramId.TERRAIN, false, GlesShaderProfile.CONSTRAINED) to
                    "0968f8d0bf40c62820adc343493cc2169b18f8fba8666c35182c9dc8822092b6",
                Triple(GlesShaderProgramId.TERRAIN, true, GlesShaderProfile.STANDARD) to
                    "3bca6f6b4106b51bc63aa335def07e94cb045fc470794442ff9f880bca48ec73",
                Triple(GlesShaderProgramId.TERRAIN, true, GlesShaderProfile.CONSTRAINED) to
                    "3bca6f6b4106b51bc63aa335def07e94cb045fc470794442ff9f880bca48ec73",
                Triple(GlesShaderProgramId.PRIM_LIT, false, GlesShaderProfile.STANDARD) to
                    "54019d0437d16c58937bd801e15983bbfbcde8833dd92dec4635bbd20aed3496",
                Triple(GlesShaderProgramId.PRIM_LIT, false, GlesShaderProfile.CONSTRAINED) to
                    "54019d0437d16c58937bd801e15983bbfbcde8833dd92dec4635bbd20aed3496",
                Triple(GlesShaderProgramId.PRIM_LIT, true, GlesShaderProfile.STANDARD) to
                    "8fb5ea798f4e06e35d0df0bc2ea17eb3ea2558fa8aa842ba64d9f6926c1258d1",
                Triple(GlesShaderProgramId.PRIM_LIT, true, GlesShaderProfile.CONSTRAINED) to
                    "a042be9d4e3fff5b7beac9677986fb0f889baa617f34fbd9b9f0828a9aabc281",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, false, GlesShaderProfile.STANDARD) to
                    "54019d0437d16c58937bd801e15983bbfbcde8833dd92dec4635bbd20aed3496",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, false, GlesShaderProfile.CONSTRAINED) to
                    "54019d0437d16c58937bd801e15983bbfbcde8833dd92dec4635bbd20aed3496",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, true, GlesShaderProfile.STANDARD) to
                    "5455d5b643d90cd0e7e96ed35b275424c8967bb92cbcb86d8c8e421f7c59b3b9",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, true, GlesShaderProfile.CONSTRAINED) to
                    "a042be9d4e3fff5b7beac9677986fb0f889baa617f34fbd9b9f0828a9aabc281",
                Triple(GlesShaderProgramId.PRIM_UNLIT, false, GlesShaderProfile.STANDARD) to
                    "cb8aacec3585cfd91d04b3c79462be8dcb987562829aff17de75e8b3fa364f97",
                Triple(GlesShaderProgramId.PRIM_UNLIT, false, GlesShaderProfile.CONSTRAINED) to
                    "cb8aacec3585cfd91d04b3c79462be8dcb987562829aff17de75e8b3fa364f97",
                Triple(GlesShaderProgramId.PRIM_UNLIT, true, GlesShaderProfile.STANDARD) to
                    "71fc64bcc5d9efd12a4c2bd6191a3657ddbdaab882bedae587f51900c252d2ad",
                Triple(GlesShaderProgramId.PRIM_UNLIT, true, GlesShaderProfile.CONSTRAINED) to
                    "3aaa809614530f9be1d465ec5573ef95224067c0414d2251147bae4131122eeb",
                Triple(GlesShaderProgramId.RIGGED_MESH, false, GlesShaderProfile.STANDARD) to
                    "9332844a3b35d6fe65565e99ddfffd76a15f1820bdcab684936f3f15178bf532",
                Triple(GlesShaderProgramId.RIGGED_MESH, false, GlesShaderProfile.CONSTRAINED) to
                    "9332844a3b35d6fe65565e99ddfffd76a15f1820bdcab684936f3f15178bf532",
                Triple(GlesShaderProgramId.RIGGED_MESH, true, GlesShaderProfile.STANDARD) to
                    "da7e4b1b9b64aeb1a9d25d392953341774c037101411498d7689783591507a9b",
                Triple(GlesShaderProgramId.RIGGED_MESH, true, GlesShaderProfile.CONSTRAINED) to
                    "a439ca80cf906edc45efb6af8ae9c8937490236deb6a78aea167d4f6856154bd",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, false, GlesShaderProfile.STANDARD) to
                    "9332844a3b35d6fe65565e99ddfffd76a15f1820bdcab684936f3f15178bf532",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, false, GlesShaderProfile.CONSTRAINED) to
                    "9332844a3b35d6fe65565e99ddfffd76a15f1820bdcab684936f3f15178bf532",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, true, GlesShaderProfile.STANDARD) to
                    "48bee0cb7adb1eb030199e2a2ef336ae72deac5b20c4afe27f09353bf9d55435",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, true, GlesShaderProfile.CONSTRAINED) to
                    "a439ca80cf906edc45efb6af8ae9c8937490236deb6a78aea167d4f6856154bd",
                Triple(GlesShaderProgramId.WATER, false, GlesShaderProfile.STANDARD) to
                    "c646217c197c082a25767acc0e868c07aa6e7ac635f552f8ee5fde966c709a12",
                Triple(GlesShaderProgramId.WATER, false, GlesShaderProfile.CONSTRAINED) to
                    "c646217c197c082a25767acc0e868c07aa6e7ac635f552f8ee5fde966c709a12",
                Triple(GlesShaderProgramId.WATER, true, GlesShaderProfile.STANDARD) to
                    "2111bf306c377ee3e42f86c66eb869eeb15b190273ec76644a302799e496ec9a",
                Triple(GlesShaderProgramId.WATER, true, GlesShaderProfile.CONSTRAINED) to
                    "2111bf306c377ee3e42f86c66eb869eeb15b190273ec76644a302799e496ec9a",
                Triple(GlesShaderProgramId.PARTICLE, false, GlesShaderProfile.STANDARD) to
                    "8c81662232a4fc9cec3e7635c725cae8c15860b18661e98c4be114e1d4797977",
                Triple(GlesShaderProgramId.PARTICLE, false, GlesShaderProfile.CONSTRAINED) to
                    "8c81662232a4fc9cec3e7635c725cae8c15860b18661e98c4be114e1d4797977",
                Triple(GlesShaderProgramId.PARTICLE, true, GlesShaderProfile.STANDARD) to
                    "d2ed155ff74126bc5313218a70ea48024f7f79c8e4b5733815f064b9b1974c72",
                Triple(GlesShaderProgramId.PARTICLE, true, GlesShaderProfile.CONSTRAINED) to
                    "159e20e79b5b23b246b789fbab5815402689e1f0d25e0bd62ca125479451c819",
                Triple(GlesShaderProgramId.HUD, false, GlesShaderProfile.STANDARD) to
                    "91a4567ee77200934ca706c069ecd6447ab4c9c8882bd31b9e530e38df252875",
                Triple(GlesShaderProgramId.HUD, false, GlesShaderProfile.CONSTRAINED) to
                    "91a4567ee77200934ca706c069ecd6447ab4c9c8882bd31b9e530e38df252875",
                Triple(GlesShaderProgramId.HUD, true, GlesShaderProfile.STANDARD) to
                    "38fe494948de62df9f4883c296c923eefed71aa91de2b125e3e6e28580439c4f",
                Triple(GlesShaderProgramId.HUD, true, GlesShaderProfile.CONSTRAINED) to
                    "38fe494948de62df9f4883c296c923eefed71aa91de2b125e3e6e28580439c4f",
                Triple(GlesShaderProgramId.GOD_RAYS, false, GlesShaderProfile.STANDARD) to
                    "b422411125397bdb633d9d30ddf287e56fcfd12a709ebe57530ee10559d8bf23",
                Triple(GlesShaderProgramId.GOD_RAYS, false, GlesShaderProfile.CONSTRAINED) to
                    "b422411125397bdb633d9d30ddf287e56fcfd12a709ebe57530ee10559d8bf23",
                Triple(GlesShaderProgramId.GOD_RAYS, true, GlesShaderProfile.STANDARD) to
                    "ed21d03651ec60d0d391b5abcaaae8679bc63ff47b47d3aa651f3e03cffc5011",
                Triple(GlesShaderProgramId.GOD_RAYS, true, GlesShaderProfile.CONSTRAINED) to
                    "ed21d03651ec60d0d391b5abcaaae8679bc63ff47b47d3aa651f3e03cffc5011",
                Triple(GlesShaderProgramId.POST_BLOOM, false, GlesShaderProfile.STANDARD) to
                    "0359386f18547f72518251e191fdc6f1e0e2a205dc8276c96468a4f95d33be7e",
                Triple(GlesShaderProgramId.POST_BLOOM, false, GlesShaderProfile.CONSTRAINED) to
                    "0359386f18547f72518251e191fdc6f1e0e2a205dc8276c96468a4f95d33be7e",
                Triple(GlesShaderProgramId.POST_BLOOM, true, GlesShaderProfile.STANDARD) to
                    "4ea35c893a58b18e4e42282df93237198ccc3609059e0889ac4cdfac668ecc52",
                Triple(GlesShaderProgramId.POST_BLOOM, true, GlesShaderProfile.CONSTRAINED) to
                    "4ea35c893a58b18e4e42282df93237198ccc3609059e0889ac4cdfac668ecc52",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, false, GlesShaderProfile.STANDARD) to
                    "950aa375901fb3904e825db84763847a3ed93988d31ec87cf275f032beb257b1",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, false, GlesShaderProfile.CONSTRAINED) to
                    "950aa375901fb3904e825db84763847a3ed93988d31ec87cf275f032beb257b1",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, true, GlesShaderProfile.STANDARD) to
                    "64e003e31bfeb2b35f056de1208fa9aae1e8470c65b10b932a6192b98dc90031",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, true, GlesShaderProfile.CONSTRAINED) to
                    "64e003e31bfeb2b35f056de1208fa9aae1e8470c65b10b932a6192b98dc90031",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, false, GlesShaderProfile.STANDARD) to
                    "8ca1a1572757239fbba02566a8419d946e3c08f7e52b2c7f9c3a291435262f26",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, false, GlesShaderProfile.CONSTRAINED) to
                    "8ca1a1572757239fbba02566a8419d946e3c08f7e52b2c7f9c3a291435262f26",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, true, GlesShaderProfile.STANDARD) to
                    "fcfe27ac8ba73f794c746b187837e30a456c120415af1f8360f38ac068afbce1",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, true, GlesShaderProfile.CONSTRAINED) to
                    "fcfe27ac8ba73f794c746b187837e30a456c120415af1f8360f38ac068afbce1",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, false, GlesShaderProfile.STANDARD) to
                    "333fc9fbd29b294a7985d9b200ff6553afe5e2940dcc6d357cb413fef4626a78",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, false, GlesShaderProfile.CONSTRAINED) to
                    "333fc9fbd29b294a7985d9b200ff6553afe5e2940dcc6d357cb413fef4626a78",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, true, GlesShaderProfile.STANDARD) to
                    "3409493e8973aab1a244221cc4b6ddc8c1584a5003573de1ef609bd42c4d028b",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, true, GlesShaderProfile.CONSTRAINED) to
                    "3409493e8973aab1a244221cc4b6ddc8c1584a5003573de1ef609bd42c4d028b",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, false, GlesShaderProfile.STANDARD) to
                    "73995cd635e9077adc940c944a5cc66d8ff2fdc542fa401232cd9fd34d77e546",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, false, GlesShaderProfile.CONSTRAINED) to
                    "73995cd635e9077adc940c944a5cc66d8ff2fdc542fa401232cd9fd34d77e546",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, true, GlesShaderProfile.STANDARD) to
                    "f71cdeb28124f731b35ec2551f6bbbe1fc9471ff571bc5b5efc791af18c9b367",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, true, GlesShaderProfile.CONSTRAINED) to
                    "f71cdeb28124f731b35ec2551f6bbbe1fc9471ff571bc5b5efc791af18c9b367",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, false, GlesShaderProfile.STANDARD) to
                    "f1af7669ea9b2b70099da1578968211d5d033532acb348ca2709fa037b0a90ef",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, false, GlesShaderProfile.CONSTRAINED) to
                    "f1af7669ea9b2b70099da1578968211d5d033532acb348ca2709fa037b0a90ef",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, true, GlesShaderProfile.STANDARD) to
                    "0975161a235a2dd73b4b8b22e58504ddafdfe926ba4d25def8acf30b9eeee7f0",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, true, GlesShaderProfile.CONSTRAINED) to
                    "0975161a235a2dd73b4b8b22e58504ddafdfe926ba4d25def8acf30b9eeee7f0",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, false, GlesShaderProfile.STANDARD) to
                    "f23e8a4062447c68c3f94c5b5f250fe550faecb400ab8c3167a571f05f3a5d3c",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, false, GlesShaderProfile.CONSTRAINED) to
                    "f23e8a4062447c68c3f94c5b5f250fe550faecb400ab8c3167a571f05f3a5d3c",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, true, GlesShaderProfile.STANDARD) to
                    "a96a269440b31fd11bbc30137d5caee2183a04e344267275008bc51161ad4d3e",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, true, GlesShaderProfile.CONSTRAINED) to
                    "a96a269440b31fd11bbc30137d5caee2183a04e344267275008bc51161ad4d3e",
            )

        val EXPECTED_INSTANCED_DIGESTS: Map<Pair<GlesShaderProgramId, GlesShaderProfile>, String> =
            mapOf(
                (GlesShaderProgramId.PRIM_LIT to GlesShaderProfile.STANDARD) to
                    "f4cc7e10aae4740bc5ffb6a562b78af943dbd200c23075aedfc29381c6e1a8ff",
                (GlesShaderProgramId.PRIM_LIT to GlesShaderProfile.CONSTRAINED) to
                    "5f80da9767ef08d1465976a57ccff082abb3b2f1fc790e731defc0bd999347f8",
                (GlesShaderProgramId.PRIM_LIT_EXT to GlesShaderProfile.STANDARD) to
                    "d48ddf9fcc6bdec62757d7d8fc01dfb0800aedfd026d5b3ef228e5624781a4fa",
                (GlesShaderProgramId.PRIM_LIT_EXT to GlesShaderProfile.CONSTRAINED) to
                    "5f80da9767ef08d1465976a57ccff082abb3b2f1fc790e731defc0bd999347f8",
                (GlesShaderProgramId.PRIM_UNLIT to GlesShaderProfile.STANDARD) to
                    "5efada62b78b295c3c291e82c701efe367b7aaf365bb9d7de7dcdf1c4fea298c",
                (GlesShaderProgramId.PRIM_UNLIT to GlesShaderProfile.CONSTRAINED) to
                    "16688a5e3590197bf070614ba4542a435cc2148a0e4aa86cf7c64e26dd8f5192",
                (GlesShaderProgramId.SHADOW_DEPTH to GlesShaderProfile.STANDARD) to
                    "e376c87e842c60ee77a328dddd6824c68b87e2f9703be771f9616fcdb473a0e3",
                (GlesShaderProgramId.SHADOW_DEPTH to GlesShaderProfile.CONSTRAINED) to
                    "e376c87e842c60ee77a328dddd6824c68b87e2f9703be771f9616fcdb473a0e3",
                (GlesShaderProgramId.SHADOW_DEPTH_MASKED to GlesShaderProfile.STANDARD) to
                    "4941906b4edc268a60d06485de55efca3d41eb94c6f84e0f02447145e368c17e",
                (GlesShaderProgramId.SHADOW_DEPTH_MASKED to GlesShaderProfile.CONSTRAINED) to
                    "4941906b4edc268a60d06485de55efca3d41eb94c6f84e0f02447145e368c17e",
            )
    }
}

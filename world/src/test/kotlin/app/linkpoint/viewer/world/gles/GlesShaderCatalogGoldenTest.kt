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
        for (id in GlesShaderProgramId.entries) {
            for (useEs3 in listOf(false, true)) {
                for (profile in GlesShaderProfile.entries) {
                    val key = Triple(id, useEs3, profile)
                    val expected = EXPECTED_STANDARD_DIGESTS[key]
                        ?: error("Missing golden digest for $key")
                    val pair = GlesShaderCatalog.shaderPair(id, useEs3 = useEs3, profile = profile)
                    assertEquals(
                        "GLSL mismatch for $key",
                        expected,
                        sha256(pair),
                    )
                    checked++
                }
            }
        }
        assertEquals(EXPECTED_STANDARD_DIGESTS.size, checked)
    }

    @Test
    fun `every instancedShaderPair matches pre-split GLSL output byte-for-byte`() {
        var nonNullCount = 0
        for (id in GlesShaderProgramId.entries) {
            for (profile in GlesShaderProfile.entries) {
                val key = id to profile
                val pair = GlesShaderCatalog.instancedShaderPair(id, profile = profile)
                val expected = EXPECTED_INSTANCED_DIGESTS[key]
                if (expected == null) {
                    assertNull("Expected null instanced shader for $key", pair)
                } else {
                    val actual = requireNotNull(pair) { "Expected non-null instanced shader for $key" }
                    assertEquals("Instanced GLSL mismatch for $key", expected, sha256(actual))
                    nonNullCount++
                }
            }
        }
        assertEquals(EXPECTED_INSTANCED_DIGESTS.size, nonNullCount)
    }

    private fun sha256(pair: GlesShaderPair): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(pair.glslVersionLabel.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(pair.vertexSource.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(pair.fragmentSource.toByteArray(Charsets.UTF_8))
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        val EXPECTED_STANDARD_DIGESTS: Map<Triple<GlesShaderProgramId, Boolean, GlesShaderProfile>, String> =
            mapOf(
                Triple(GlesShaderProgramId.SKY, false, GlesShaderProfile.STANDARD) to
                    "7641fed01eee4644788752d2eca265aad67babedb857f3b3e1c66ae2ff4868de",
                Triple(GlesShaderProgramId.SKY, false, GlesShaderProfile.CONSTRAINED) to
                    "7641fed01eee4644788752d2eca265aad67babedb857f3b3e1c66ae2ff4868de",
                Triple(GlesShaderProgramId.SKY, true, GlesShaderProfile.STANDARD) to
                    "2c2fec329fc1df8a5e840037b5ac74c3cb169b2f34edff8dd0654831eb13ada3",
                Triple(GlesShaderProgramId.SKY, true, GlesShaderProfile.CONSTRAINED) to
                    "2c2fec329fc1df8a5e840037b5ac74c3cb169b2f34edff8dd0654831eb13ada3",
                Triple(GlesShaderProgramId.TERRAIN, false, GlesShaderProfile.STANDARD) to
                    "9770ed8395e880b8f1073f88c220c7f5f936c44ee1f5cd2cb5a70d9ab96e59ea",
                Triple(GlesShaderProgramId.TERRAIN, false, GlesShaderProfile.CONSTRAINED) to
                    "9770ed8395e880b8f1073f88c220c7f5f936c44ee1f5cd2cb5a70d9ab96e59ea",
                Triple(GlesShaderProgramId.TERRAIN, true, GlesShaderProfile.STANDARD) to
                    "bfd91c2bcbe7313940a82cc576c09af3f8a94f5882211cffd8d64cf37b610199",
                Triple(GlesShaderProgramId.TERRAIN, true, GlesShaderProfile.CONSTRAINED) to
                    "bfd91c2bcbe7313940a82cc576c09af3f8a94f5882211cffd8d64cf37b610199",
                Triple(GlesShaderProgramId.PRIM_LIT, false, GlesShaderProfile.STANDARD) to
                    "d13ac1b7693849fcb4c87986cc3a576e33eb23d629af49465e0686596b8b32c5",
                Triple(GlesShaderProgramId.PRIM_LIT, false, GlesShaderProfile.CONSTRAINED) to
                    "d13ac1b7693849fcb4c87986cc3a576e33eb23d629af49465e0686596b8b32c5",
                Triple(GlesShaderProgramId.PRIM_LIT, true, GlesShaderProfile.STANDARD) to
                    "8b739eccbdcc9d5998e25562afe086d245e97b662dc6f9477a39237ff8b74235",
                Triple(GlesShaderProgramId.PRIM_LIT, true, GlesShaderProfile.CONSTRAINED) to
                    "ce8849bcbc7ec84ac76dac782e833caea0264d5270c1294ca505affbd35e1401",
                Triple(GlesShaderProgramId.PRIM_UNLIT, false, GlesShaderProfile.STANDARD) to
                    "63bd01072eb46cb8745aefa3e7d5fc533e7a839b283109956a7e93bf4eb863a9",
                Triple(GlesShaderProgramId.PRIM_UNLIT, false, GlesShaderProfile.CONSTRAINED) to
                    "63bd01072eb46cb8745aefa3e7d5fc533e7a839b283109956a7e93bf4eb863a9",
                Triple(GlesShaderProgramId.PRIM_UNLIT, true, GlesShaderProfile.STANDARD) to
                    "b060d1d658da693d7f07014e949625fc1e3dc7c93d621e1d6fcd66b425651e57",
                Triple(GlesShaderProgramId.PRIM_UNLIT, true, GlesShaderProfile.CONSTRAINED) to
                    "fb9bd3d85382b28b0d65169d4e60a50e5066fa14d0152ea5b6b78a671b354206",
                Triple(GlesShaderProgramId.RIGGED_MESH, false, GlesShaderProfile.STANDARD) to
                    "09a2baf6119d531100d893fd53c2c7f0ddd8f16e2f47e18716ec5927b12f7dc4",
                Triple(GlesShaderProgramId.RIGGED_MESH, false, GlesShaderProfile.CONSTRAINED) to
                    "09a2baf6119d531100d893fd53c2c7f0ddd8f16e2f47e18716ec5927b12f7dc4",
                Triple(GlesShaderProgramId.RIGGED_MESH, true, GlesShaderProfile.STANDARD) to
                    "5d600743008abd4fc0422e2e42978b0b501d54808f9382e640a476d377f24208",
                Triple(GlesShaderProgramId.RIGGED_MESH, true, GlesShaderProfile.CONSTRAINED) to
                    "1244cdece150f0e339762bc899853839061246eda453c67e1ff9dc8abb926e41",
                Triple(GlesShaderProgramId.WATER, false, GlesShaderProfile.STANDARD) to
                    "c646217c197c082a25767acc0e868c07aa6e7ac635f552f8ee5fde966c709a12",
                Triple(GlesShaderProgramId.WATER, false, GlesShaderProfile.CONSTRAINED) to
                    "c646217c197c082a25767acc0e868c07aa6e7ac635f552f8ee5fde966c709a12",
                Triple(GlesShaderProgramId.WATER, true, GlesShaderProfile.STANDARD) to
                    "c68741addec8ac1ad2bd38bbfb8c2c064c04fc7c73438533f3d46479161b5f32",
                Triple(GlesShaderProgramId.WATER, true, GlesShaderProfile.CONSTRAINED) to
                    "c68741addec8ac1ad2bd38bbfb8c2c064c04fc7c73438533f3d46479161b5f32",
                Triple(GlesShaderProgramId.PARTICLE, false, GlesShaderProfile.STANDARD) to
                    "8c81662232a4fc9cec3e7635c725cae8c15860b18661e98c4be114e1d4797977",
                Triple(GlesShaderProgramId.PARTICLE, false, GlesShaderProfile.CONSTRAINED) to
                    "8c81662232a4fc9cec3e7635c725cae8c15860b18661e98c4be114e1d4797977",
                Triple(GlesShaderProgramId.PARTICLE, true, GlesShaderProfile.STANDARD) to
                    "9b9e352249eaf1df4877bf422e6237019aedbdb73cffe69615d519b6771a41de",
                Triple(GlesShaderProgramId.PARTICLE, true, GlesShaderProfile.CONSTRAINED) to
                    "422d3bc484760bb6a28fa0912f3c2676fdb3624afc626ac22dea85045b9e2541",
                Triple(GlesShaderProgramId.HUD, false, GlesShaderProfile.STANDARD) to
                    "3ffe2f7a50948bfa59c7235d5c69da17e8f9ddff6d22a36267517c60b4bb3170",
                Triple(GlesShaderProgramId.HUD, false, GlesShaderProfile.CONSTRAINED) to
                    "3ffe2f7a50948bfa59c7235d5c69da17e8f9ddff6d22a36267517c60b4bb3170",
                Triple(GlesShaderProgramId.HUD, true, GlesShaderProfile.STANDARD) to
                    "0112b198a731886b0399b1a6b7439bf65e23b29750c93b925e9d4992967144a5",
                Triple(GlesShaderProgramId.HUD, true, GlesShaderProfile.CONSTRAINED) to
                    "0112b198a731886b0399b1a6b7439bf65e23b29750c93b925e9d4992967144a5",
                Triple(GlesShaderProgramId.GOD_RAYS, false, GlesShaderProfile.STANDARD) to
                    "de84aab6b70d324972edc59e8d8b9b37adc09d1fcaf57d15e2b36ce0661359e4",
                Triple(GlesShaderProgramId.GOD_RAYS, false, GlesShaderProfile.CONSTRAINED) to
                    "de84aab6b70d324972edc59e8d8b9b37adc09d1fcaf57d15e2b36ce0661359e4",
                Triple(GlesShaderProgramId.GOD_RAYS, true, GlesShaderProfile.STANDARD) to
                    "d5ca00215fd11d1a8d26c53f0814a3ba188faac5522e923e99411455d5dc260a",
                Triple(GlesShaderProgramId.GOD_RAYS, true, GlesShaderProfile.CONSTRAINED) to
                    "d5ca00215fd11d1a8d26c53f0814a3ba188faac5522e923e99411455d5dc260a",
                Triple(GlesShaderProgramId.POST_BLOOM, false, GlesShaderProfile.STANDARD) to
                    "253082a5411a20358fd16cc657050fac9db63abf8518beba4bbba669cf082339",
                Triple(GlesShaderProgramId.POST_BLOOM, false, GlesShaderProfile.CONSTRAINED) to
                    "253082a5411a20358fd16cc657050fac9db63abf8518beba4bbba669cf082339",
                Triple(GlesShaderProgramId.POST_BLOOM, true, GlesShaderProfile.STANDARD) to
                    "7888687d67bfcaf8b510c4e3d8106dd601345b3e009f6c2ac3c828d722d7f0b9",
                Triple(GlesShaderProgramId.POST_BLOOM, true, GlesShaderProfile.CONSTRAINED) to
                    "7888687d67bfcaf8b510c4e3d8106dd601345b3e009f6c2ac3c828d722d7f0b9",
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
                    "f6b77c584a62126062f022e19501b7e0a086212a7de2b0ee1596f6c512e11eed",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, false, GlesShaderProfile.CONSTRAINED) to
                    "f6b77c584a62126062f022e19501b7e0a086212a7de2b0ee1596f6c512e11eed",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, true, GlesShaderProfile.STANDARD) to
                    "24a0ae1fd6b99c5f925a5b33268f4a5110726afe440a1f2ac9cb3da693342294",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, true, GlesShaderProfile.CONSTRAINED) to
                    "24a0ae1fd6b99c5f925a5b33268f4a5110726afe440a1f2ac9cb3da693342294",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, false, GlesShaderProfile.STANDARD) to
                    "f23e8a4062447c68c3f94c5b5f250fe550faecb400ab8c3167a571f05f3a5d3c",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, false, GlesShaderProfile.CONSTRAINED) to
                    "f23e8a4062447c68c3f94c5b5f250fe550faecb400ab8c3167a571f05f3a5d3c",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, true, GlesShaderProfile.STANDARD) to
                    "e43284f89d8487e736596569e476fcb8f826b3dcc3c2fb926267595a5fd0653d",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, true, GlesShaderProfile.CONSTRAINED) to
                    "e43284f89d8487e736596569e476fcb8f826b3dcc3c2fb926267595a5fd0653d",
            )

        val EXPECTED_INSTANCED_DIGESTS: Map<Pair<GlesShaderProgramId, GlesShaderProfile>, String> =
            mapOf(
                (GlesShaderProgramId.PRIM_LIT to GlesShaderProfile.STANDARD) to
                    "0cbb7275972c78997b6db159338b3399daa6e17735337e523d48f300be4574e0",
                (GlesShaderProgramId.PRIM_LIT to GlesShaderProfile.CONSTRAINED) to
                    "bda71898c7052af5cda5ba398871837e52d388985272c960e8471b3ada5ff151",
                (GlesShaderProgramId.PRIM_UNLIT to GlesShaderProfile.STANDARD) to
                    "e72df21f69690c4b55cda4f75ba97747079e6b2e277ead88ac636099c493fffe",
                (GlesShaderProgramId.PRIM_UNLIT to GlesShaderProfile.CONSTRAINED) to
                    "a02c5160d6921f92853b576ef0f32d29f17b7698372a9f192037c3620c1894bc",
                (GlesShaderProgramId.SHADOW_DEPTH to GlesShaderProfile.STANDARD) to
                    "5f691ec60e081c8e126e79c56d7838e7e48c9782f8b25355114a2e3e3e13c327",
                (GlesShaderProgramId.SHADOW_DEPTH to GlesShaderProfile.CONSTRAINED) to
                    "5f691ec60e081c8e126e79c56d7838e7e48c9782f8b25355114a2e3e3e13c327",
                (GlesShaderProgramId.SHADOW_DEPTH_MASKED to GlesShaderProfile.STANDARD) to
                    "6154e39a3483675cc2fd32a06fe1c79993428711ca395646d3df8865466d9d27",
                (GlesShaderProgramId.SHADOW_DEPTH_MASKED to GlesShaderProfile.CONSTRAINED) to
                    "6154e39a3483675cc2fd32a06fe1c79993428711ca395646d3df8865466d9d27",
            )
    }
}

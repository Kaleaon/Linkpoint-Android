package app.linkpoint.core.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalWorkloadsTest {
    @Test
    fun manifestLoadsAllFiveCanonicalTiersWithConsistentBudgets() {
        assertEquals(CanonicalWorkloads.SCHEMA_VERSION, CanonicalWorkloads.manifest.schemaVersion)
        assertEquals(
            listOf(
                CanonicalWorkloads.SPARSE_BASELINE_ID,
                CanonicalWorkloads.DENSE_PBR_ID,
                CanonicalWorkloads.CROWDED_AVATARS_ID,
                CanonicalWorkloads.TELEPORT_CHURN_ID,
                CanonicalWorkloads.HEAVY_COMBINED_ID,
            ),
            CanonicalWorkloads.tierIds,
        )

        val sparse = CanonicalWorkloads.tierById("sparse-baseline")
        assertEquals(1, sparse.regionCount)
        assertEquals(12, sparse.rootPrimCount)
        assertEquals(14, sparse.totalPrimCount)
        assertEquals(1, sparse.linksetCount)
        assertEquals(0, sparse.meshCount)
        assertEquals(0, sparse.sculptCount)
        assertEquals(0, sparse.pbrMaterialCount)
        assertEquals(3, sparse.textureBudgetPerRegion)
        assertEquals(0, sparse.particleEmitterCount)
        assertFalse(sparse.usesPbrMaterials)

        val dense = CanonicalWorkloads.tierById("dense-pbr")
        assertEquals(1, dense.regionCount)
        assertEquals(120, dense.rootPrimCount)
        assertEquals(160, dense.totalPrimCount)
        assertEquals(20, dense.linksetCount)
        assertEquals(40, dense.meshCount)
        assertEquals(20, dense.rootMeshCount)
        assertEquals(20, dense.sculptCount)
        assertEquals(6, dense.pbrMaterialCount)
        assertEquals(18, dense.textureBudgetPerRegion)
        assertEquals(8, dense.particleEmitterCount)
        assertTrue(dense.usesPbrMaterials)

        val crowded = CanonicalWorkloads.tierById("crowded-avatars")
        assertEquals(1, crowded.regionCount)
        assertEquals(23, crowded.rootPrimCount)
        assertEquals(25, crowded.totalPrimCount)
        assertEquals(1, crowded.linksetCount)
        assertEquals(16, crowded.meshCount)
        assertEquals(8, crowded.animeshCount)
        assertEquals(5, crowded.remoteAvatarCount)
        assertEquals(6, crowded.opensimAccountCount)
        assertEquals(4, crowded.bomWearableCount)
        assertEquals(10, crowded.textureBudgetPerRegion)
        assertEquals(4, crowded.particleEmitterCount)
        assertTrue(crowded.usesWearableBakedVisualParams)

        val churn = CanonicalWorkloads.tierById("teleport-churn")
        assertEquals(3, churn.regionCount)
        assertEquals(29, churn.rootPrimCount)
        assertEquals(29, churn.totalPrimCount)
        assertEquals(0, churn.linksetCount)
        assertEquals(4, churn.meshCount)
        assertEquals(28, churn.textureBudgetPerRegion)
        assertEquals(4, churn.particleEmitterCount)

        val heavy = CanonicalWorkloads.tierById("heavy-combined")
        assertEquals(1, heavy.regionCount)
        assertEquals(120, heavy.rootPrimCount)
        assertEquals(144, heavy.totalPrimCount)
        assertEquals(12, heavy.linksetCount)
        assertEquals(40, heavy.meshCount)
        assertEquals(28, heavy.rootMeshCount)
        assertEquals(12, heavy.sculptCount)
        assertEquals(8, heavy.pbrMaterialCount)
        assertEquals(24, heavy.textureBudgetPerRegion)
        assertEquals(8, heavy.animeshCount)
        assertEquals(8, heavy.particleEmitterCount)
        assertEquals(10, heavy.remoteAvatarCount)
        assertEquals(11, heavy.opensimAccountCount)
        assertEquals(4, heavy.bomWearableCount)
        assertTrue(heavy.usesPbrMaterials)
        assertTrue(heavy.usesWearableBakedVisualParams)

        for (tier in CanonicalWorkloads.tiers) {
            val expectedDims = if (tier.id == CanonicalWorkloads.HEAVY_COMBINED_ID) {
                listOf(256, 512, 1024)
            } else {
                listOf(256, 512)
            }
            assertEquals("Expected canonical textureDimensions for ${tier.id}", expectedDims, tier.textureDimensions)
            assertEquals(256, tier.baseTextureDimension)
            assertEquals(expectedDims.last(), tier.highResTextureDimension)
        }
        assertEquals("headless-jvm-protocol", CanonicalWorkloads.EXECUTION_MODE_HEADLESS_JVM_PROTOCOL)
        assertEquals("android-device-frame-timing", CanonicalWorkloads.EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING)
    }

    @Test
    fun tierFingerprintsAreDeterministicSha256HexDigests() {
        val fingerprintsA = CanonicalWorkloads.tierFingerprints()
        val fingerprintsB = CanonicalWorkloads.tierFingerprints()
        assertEquals(fingerprintsA, fingerprintsB)
        assertEquals(5, fingerprintsA.size)
        val sha256Pattern = Regex("^[0-9a-f]{64}$")
        for ((tierId, digest) in fingerprintsA) {
            assertTrue("Expected 64-char hex SHA-256 for $tierId, got $digest", sha256Pattern.matches(digest))
        }
        assertEquals(5, fingerprintsA.values.toSet().size)
        assertTrue(sha256Pattern.matches(CanonicalWorkloads.manifestSha256()))
    }
}

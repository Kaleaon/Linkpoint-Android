package app.linkpoint.core.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalWorkloadsTest {
    @Test
    fun manifestLoadsAllSixCanonicalTiersWithConsistentBudgets() {
        assertEquals(CanonicalWorkloads.SCHEMA_VERSION, CanonicalWorkloads.manifest.schemaVersion)
        assertEquals(
            listOf(
                CanonicalWorkloads.SPARSE_BASELINE_ID,
                CanonicalWorkloads.DENSE_PBR_ID,
                CanonicalWorkloads.CROWDED_AVATARS_ID,
                CanonicalWorkloads.TELEPORT_CHURN_ID,
                CanonicalWorkloads.HEAVY_COMBINED_ID,
                CanonicalWorkloads.REGION_CROSSING_ID,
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
        assertFalse(sparse.usesMultiAvatarSession)
        assertFalse(sparse.usesMultiLodMeshes)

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
        assertFalse(dense.usesMultiAvatarSession)
        assertTrue(dense.usesMultiLodMeshes)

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
        assertTrue(crowded.usesMultiAvatarSession)
        assertFalse(crowded.usesMultiLodMeshes)
        assertTrue(crowded.usesWearableBakedVisualParams)

        val churn = CanonicalWorkloads.tierById("teleport-churn")
        assertEquals(3, churn.regionCount)
        assertEquals(29, churn.rootPrimCount)
        assertEquals(29, churn.totalPrimCount)
        assertEquals(0, churn.linksetCount)
        assertEquals(4, churn.meshCount)
        assertEquals(28, churn.textureBudgetPerRegion)
        assertEquals(4, churn.particleEmitterCount)
        assertFalse(churn.usesMultiAvatarSession)
        assertTrue(churn.usesMultiLodMeshes)
        assertFalse(churn.usesBorderCrossing)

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
        assertTrue(heavy.usesMultiAvatarSession)
        assertTrue(heavy.usesMultiLodMeshes)
        assertTrue(heavy.usesWearableBakedVisualParams)

        val crossing = CanonicalWorkloads.tierById("region-crossing")
        assertEquals(3, crossing.regionCount)
        assertEquals(29, crossing.rootPrimCount)
        assertEquals(31, crossing.totalPrimCount)
        assertEquals(1, crossing.linksetCount)
        assertEquals(3, crossing.primsPerLinkset)
        assertEquals(4, crossing.meshCount)
        assertEquals(4, crossing.rootMeshCount)
        assertEquals(2, crossing.staticMeshVariantCount)
        assertEquals(28, crossing.textureBudgetPerRegion)
        assertEquals(4, crossing.particleEmitterCount)
        assertEquals(CanonicalWorkloadTier.TRANSITION_MODE_BORDER_CROSSING, crossing.transitionMode)
        assertEquals(2, crossing.crossingCycles)
        assertEquals(12_000L, crossing.crossingBudgetMs)
        assertFalse(crossing.usesMultiAvatarSession)
        assertTrue(crossing.usesMultiLodMeshes)
        assertTrue(crossing.usesBorderCrossing)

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
    fun tierFingerprintsAreDeterministicAndPreserveExistingTierDigests() {
        val fingerprintsA = CanonicalWorkloads.tierFingerprints()
        val fingerprintsB = CanonicalWorkloads.tierFingerprints()
        assertEquals(fingerprintsA, fingerprintsB)
        assertEquals(6, fingerprintsA.size)
        val sha256Pattern = Regex("^[0-9a-f]{64}$")
        for ((tierId, digest) in fingerprintsA) {
            assertTrue("Expected 64-char hex SHA-256 for $tierId, got $digest", sha256Pattern.matches(digest))
        }
        assertEquals(6, fingerprintsA.values.toSet().size)
        assertTrue(sha256Pattern.matches(CanonicalWorkloads.manifestSha256()))

        // Existing tier digests must remain unchanged when adding region-crossing.
        assertEquals(
            "1de1b8a346df691c902201b2fcb26cbb94c32a5cb1073ded8b1781fc519999f1",
            fingerprintsA[CanonicalWorkloads.SPARSE_BASELINE_ID],
        )
        assertEquals(
            "e7adb288ab33fd8094fc9a23bc3adfee577d6f0779d628d9d33a3c9596ca66fa",
            fingerprintsA[CanonicalWorkloads.DENSE_PBR_ID],
        )
        assertEquals(
            "85221f43f6eeb266af8437086a0c9317864e37a0008f2308da09e0af74d1746b",
            fingerprintsA[CanonicalWorkloads.CROWDED_AVATARS_ID],
        )
        assertEquals(
            "db31f8a32662df86d3e3fa4bf8c23dbd4bf5027ac94f23e94e314b237d51696c",
            fingerprintsA[CanonicalWorkloads.TELEPORT_CHURN_ID],
        )
        assertEquals(
            "8b21dd0d5581e13d717bf130c279fe7cf71bddffe7037ac207d2b83d0f523919",
            fingerprintsA[CanonicalWorkloads.HEAVY_COMBINED_ID],
        )
    }

    @Test
    fun validateOpenSimWorkloadReportPassesForAllSixCanonicalTiers() {
        val validReports =
            mapOf(
                CanonicalWorkloads.SPARSE_BASELINE_ID to
                    OpenSimWorkloadReportSnapshot(
                        accountsConnected = 1,
                        avatarObjectsCount = 1,
                        nonAvatarObjectsCount = 14,
                        texturesDecoded = 3,
                    ),
                CanonicalWorkloads.DENSE_PBR_ID to
                    OpenSimWorkloadReportSnapshot(
                        accountsConnected = 1,
                        avatarObjectsCount = 1,
                        nonAvatarObjectsCount = 160,
                        texturesDecoded = 18,
                        multiLodVerifiedCount = 4,
                        sculptsDecoded = 20,
                        materialsRequested = 6,
                        materialsDecoded = 6,
                    ),
                CanonicalWorkloads.CROWDED_AVATARS_ID to
                    OpenSimWorkloadReportSnapshot(
                        accountsConnected = 6,
                        avatarObjectsCount = 6,
                        nonAvatarObjectsCount = 25,
                        animeshObjectsCount = 8,
                        texturesDecoded = 10,
                        riggedMeshesDecoded = 4,
                        bomWearablesBakedCount = 24,
                    ),
                CanonicalWorkloads.TELEPORT_CHURN_ID to
                    OpenSimWorkloadReportSnapshot(
                        accountsConnected = 1,
                        avatarObjectsCount = 1,
                        nonAvatarObjectsCount = 29,
                        texturesDecoded = 28,
                        multiLodVerifiedCount = 2,
                        teleportCyclesCompleted = 2,
                        teleportDistinctTexturesSeen = 84,
                        teleportCacheEvictions = 20,
                    ),
                CanonicalWorkloads.HEAVY_COMBINED_ID to
                    OpenSimWorkloadReportSnapshot(
                        accountsConnected = 11,
                        avatarObjectsCount = 11,
                        nonAvatarObjectsCount = 144,
                        animeshObjectsCount = 8,
                        texturesDecoded = 24,
                        riggedMeshesDecoded = 4,
                        multiLodVerifiedCount = 4,
                        sculptsDecoded = 12,
                        materialsRequested = 8,
                        materialsDecoded = 8,
                        bomWearablesBakedCount = 44,
                    ),
                CanonicalWorkloads.REGION_CROSSING_ID to
                    OpenSimWorkloadReportSnapshot(
                        accountsConnected = 1,
                        avatarObjectsCount = 1,
                        nonAvatarObjectsCount = 31,
                        texturesDecoded = 28,
                        multiLodVerifiedCount = 2,
                        borderCrossingCyclesCompleted = 2,
                        borderCrossingCount = 8,
                        borderCrossingDistinctTexturesSeen = 84,
                        borderCrossingCacheEvictions = 32,
                    ),
            )

        for (tier in CanonicalWorkloads.tiers) {
            val report = requireNotNull(validReports[tier.id]) { "Missing valid report fixture for ${tier.id}" }
            val violations = CanonicalWorkloads.validateOpenSimWorkloadReport(tier, report)
            assertTrue("Expected zero violations for '${tier.id}', got $violations", violations.isEmpty())
        }
    }

    @Test
    fun validateOpenSimWorkloadReportEnforcesHeavyCombinedCompositeCapabilities() {
        val heavy = CanonicalWorkloads.tierById(CanonicalWorkloads.HEAVY_COMBINED_ID)
        val baselineValid =
            OpenSimWorkloadReportSnapshot(
                accountsConnected = 11,
                avatarObjectsCount = 11,
                nonAvatarObjectsCount = 144,
                animeshObjectsCount = 8,
                texturesDecoded = 24,
                riggedMeshesDecoded = 4,
                multiLodVerifiedCount = 4,
                sculptsDecoded = 12,
                materialsRequested = 8,
                materialsDecoded = 8,
                bomWearablesBakedCount = 44,
            )

        assertTrue(CanonicalWorkloads.validateOpenSimWorkloadReport(heavy, baselineValid).isEmpty())

        // Simulating the pre-fix regression: 1 account, 0 multi-LOD, 0 BoM bakes.
        val regressed =
            baselineValid.copy(
                accountsConnected = 1,
                avatarObjectsCount = 1,
                multiLodVerifiedCount = 0,
                bomWearablesBakedCount = 0,
            )
        val regressedViolations = CanonicalWorkloads.validateOpenSimWorkloadReport(heavy, regressed)
        assertTrue(
            "Expected connected-accounts violation in $regressedViolations",
            regressedViolations.any { "11 active accounts connected" in it },
        )
        assertTrue(
            "Expected scene-avatars violation in $regressedViolations",
            regressedViolations.any { "11 avatar objects" in it },
        )
        assertTrue(
            "Expected multi-LOD violation in $regressedViolations",
            regressedViolations.any { "4 multi-LOD meshes" in it },
        )
        assertTrue(
            "Expected BoM baking violation in $regressedViolations",
            regressedViolations.any { "BoM wearable baking" in it },
        )

        // Missing PBR materials, sculpts, Animesh, rigged meshes, and scene density are also caught.
        val missingSceneAssets =
            baselineValid.copy(
                nonAvatarObjectsCount = 20,
                sculptsDecoded = 0,
                materialsRequested = 6,
                materialsDecoded = 5,
                materialsFailed = 1,
                material404Count = 1,
                animeshObjectsCount = 4,
                riggedMeshesDecoded = 0,
                bomWearablesBakedCount = 43,
            )
        val assetViolations = CanonicalWorkloads.validateOpenSimWorkloadReport(heavy, missingSceneAssets)
        assertTrue(assetViolations.any { "high-density scene (>= 120 prims)" in it })
        assertTrue(assetViolations.any { "sculpt decoded" in it })
        assertTrue(assetViolations.any { "zero PBR material 404s" in it })
        assertTrue(assetViolations.any { "zero PBR material decode failures" in it })
        assertTrue(assetViolations.any { ">= 8 PBR materials requested" in it })
        assertTrue(assetViolations.any { "requested PBR materials to decode cleanly" in it })
        assertTrue(assetViolations.any { ">= 8 Animesh objects" in it })
        assertTrue(assetViolations.any { "rigged mesh decoded" in it })
        assertTrue(assetViolations.any { ">= 44" in it })
    }

    @Test
    fun validateOpenSimWorkloadReportEnforcesTransitionAndSparseGuards() {
        val sparse = CanonicalWorkloads.tierById(CanonicalWorkloads.SPARSE_BASELINE_ID)
        val sparseViolations =
            CanonicalWorkloads.validateOpenSimWorkloadReport(
                sparse,
                OpenSimWorkloadReportSnapshot(nonAvatarObjectsCount = 120, texturesDecoded = 1),
            )
        assertTrue(sparseViolations.any { "low-object baseline scene" in it })
        assertTrue(sparseViolations.any { "baseline textures decoded" in it })

        val churn = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val churnViolations =
            CanonicalWorkloads.validateOpenSimWorkloadReport(
                churn,
                OpenSimWorkloadReportSnapshot(
                    texturesDecoded = 28,
                    multiLodVerifiedCount = 1,
                    teleportCyclesCompleted = 1,
                    teleportDistinctTexturesSeen = 20,
                    teleportCacheEvictions = 0,
                ),
            )
        assertTrue(churnViolations.any { "2 multi-LOD meshes" in it })
        assertTrue(churnViolations.any { "2 teleport cycles" in it })
        assertTrue(churnViolations.any { "distinct textures across multiple regions" in it })
        assertTrue(churnViolations.any { "cache turnover/evictions" in it })

        val crossing = CanonicalWorkloads.tierById(CanonicalWorkloads.REGION_CROSSING_ID)
        val crossingViolations =
            CanonicalWorkloads.validateOpenSimWorkloadReport(
                crossing,
                OpenSimWorkloadReportSnapshot(
                    texturesDecoded = 28,
                    multiLodVerifiedCount = 0,
                    borderCrossingCyclesCompleted = 1,
                    borderCrossingCount = 0,
                    borderCrossingDistinctTexturesSeen = 10,
                    borderCrossingCacheEvictions = 0,
                ),
            )
        assertTrue(crossingViolations.any { "2 multi-LOD meshes" in it })
        assertTrue(crossingViolations.any { "2 border-crossing cycles" in it })
        assertTrue(crossingViolations.any { "borderCrossingCount > 0" in it })
        assertTrue(crossingViolations.any { "distinct textures across adjacent regions" in it })
        assertTrue(crossingViolations.any { "during region crossings" in it })
    }
}

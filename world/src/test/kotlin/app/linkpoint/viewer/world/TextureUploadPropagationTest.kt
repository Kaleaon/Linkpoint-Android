package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TextureUploadPropagationTest {

    private fun sampleFingerprint(sig: Int = 1): StaticCandidateInputFingerprint = StaticCandidateInputFingerprint(
        sig = sig,
        meshLod = "HIGH",
        castShadows = true,
        targetDim = 512,
        allowSecondaryMaps = true,
        secondaryTargetMaxDimension = 256,
        allowLitBlend = true,
        allowTwoPassBlend = false,
        localProbeId = 0L,
        pbrMaterialVersion = 1L,
        legacyMaterialVersion = 1L,
    )

    @Test
    fun `frame update upload forces sync when static batch references uploaded texture even without candidate invalidation`() {
        val batchTexture = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val unrelatedTexture = UUID.fromString("00000000-0000-0000-0000-000000000102")
        val activeBatchTextures = setOf(batchTexture)

        var batchLookupCount = 0
        val forceForBatchHit = TextureUploadPropagationPolicy.shouldForceSyncAfterFrameUpdateUpload(
            invalidatedStaticCandidates = 0,
            hasStaticBatchTexture = {
                batchLookupCount++
                StaticInstancingPolicy.hasAnyReferencedTexture(activeBatchTextures, setOf(batchTexture))
            },
        )
        assertTrue("Active static batch referencing uploaded texture must trigger forceSync", forceForBatchHit)
        assertEquals(1, batchLookupCount)

        // When candidate invalidation already occurred, batch lookup is short-circuited.
        val forceForCandidateHit = TextureUploadPropagationPolicy.shouldForceSyncAfterFrameUpdateUpload(
            invalidatedStaticCandidates = 1,
            hasStaticBatchTexture = {
                batchLookupCount++
                false
            },
        )
        assertTrue("Invalidated static candidate must trigger forceSync", forceForCandidateHit)
        assertEquals(1, batchLookupCount)

        // Drawn-only texture uploads matching neither cached static candidates nor active batches
        // must not force a full syncObjects pass on non-sync frames.
        val forceForDrawnOnly = TextureUploadPropagationPolicy.shouldForceSyncAfterFrameUpdateUpload(
            invalidatedStaticCandidates = 0,
            hasStaticBatchTexture = {
                batchLookupCount++
                StaticInstancingPolicy.hasAnyReferencedTexture(activeBatchTextures, setOf(unrelatedTexture))
            },
        )
        assertFalse("Drawn-only upload must skip full syncObjects on non-sync frame", forceForDrawnOnly)
        assertEquals(2, batchLookupCount)
    }

    @Test
    fun `non-sync drawn refresh matches uploaded texture across base and secondary material slots`() {
        val appliedBase = UUID.fromString("00000000-0000-0000-0000-000000000201")
        val pendingBase = UUID.fromString("00000000-0000-0000-0000-000000000202")
        val pendingNormal = UUID.fromString("00000000-0000-0000-0000-000000000203")
        val unrelated = UUID.fromString("00000000-0000-0000-0000-000000000299")

        assertFalse(
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(appliedBase),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(pendingBase),
                desiredNormal = arrayOf(pendingNormal),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(false),
                appliedPbrPreview = booleanArrayOf(false),
                uploaded = setOf(unrelated),
            ),
        )

        assertTrue(
            "Uploaded desired base texture must trigger non-sync drawn rebind",
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(appliedBase),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(pendingBase),
                desiredNormal = arrayOf(pendingNormal),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(false),
                appliedPbrPreview = booleanArrayOf(false),
                uploaded = setOf(pendingBase),
            ),
        )

        assertTrue(
            "Uploaded desired normal texture must trigger non-sync drawn rebind",
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(appliedBase),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(appliedBase),
                desiredNormal = arrayOf(pendingNormal),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(false),
                appliedPbrPreview = booleanArrayOf(false),
                uploaded = setOf(pendingNormal),
            ),
        )
    }

    @Test
    fun `sync-entry static candidate invalidation enables static singleton texture refresh`() {
        val texId = UUID.fromString("00000000-0000-0000-0000-000000000301")
        val localId = 42L
        val fp = sampleFingerprint()
        val cache = PreparedStaticCandidateCache<String>()
        cache.put(
            localId = localId,
            value = "prepared-candidate",
            fingerprint = fp,
            referencedTextures = setOf(texId),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        // Before sync-entry invalidation, cached candidate is reused and singleton refresh is skipped.
        val reusedBefore = cache.getIfValid(localId, fp)
        assertNotNull(reusedBefore)
        assertFalse(
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = true,
                reusedPreparedCandidate = reusedBefore != null,
                singletonSyncedOnce = true,
                hasPendingPreviewMip = false,
                highlightTransparentChanged = false,
            ),
        )

        // Marking dirty from uploadedAtSyncEntry invalidates the cached candidate before preparation.
        val invalidated = cache.markDirtyForTextures(setOf(texId))
        assertEquals(1, invalidated)
        val reusedAfter = cache.getIfValid(localId, fp)
        assertNull(reusedAfter)
        assertTrue(
            "Invalidated static candidate must allow static singleton texture refresh on the same sync",
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = true,
                reusedPreparedCandidate = reusedAfter != null,
                singletonSyncedOnce = true,
                hasPendingPreviewMip = false,
                highlightTransparentChanged = false,
            ),
        )
    }

    @Test
    fun `mergeUploadedTextureSets avoids allocation for zero or one non-empty set and merges multiple drains`() {
        val texUpdate = UUID.fromString("00000000-0000-0000-0000-000000000401")
        val texSyncEntry = UUID.fromString("00000000-0000-0000-0000-000000000402")
        val texPostSync = UUID.fromString("00000000-0000-0000-0000-000000000403")

        val emptyMerged = TextureUploadPropagationPolicy.mergeUploadedTextureSets(emptySet(), emptySet(), emptySet())
        assertTrue(emptyMerged.isEmpty())

        val onlyFirst = setOf(texUpdate)
        assertSame(
            onlyFirst,
            TextureUploadPropagationPolicy.mergeUploadedTextureSets(onlyFirst, emptySet(), emptySet()),
        )

        val onlySecond = setOf(texSyncEntry)
        assertSame(
            onlySecond,
            TextureUploadPropagationPolicy.mergeUploadedTextureSets(emptySet(), onlySecond, emptySet()),
        )

        val onlyThird = setOf(texPostSync)
        assertSame(
            onlyThird,
            TextureUploadPropagationPolicy.mergeUploadedTextureSets(emptySet(), emptySet(), onlyThird),
        )

        val twoMerged = TextureUploadPropagationPolicy.mergeUploadedTextureSets(onlyFirst, onlySecond, emptySet())
        assertEquals(setOf(texUpdate, texSyncEntry), twoMerged)

        val allMerged = TextureUploadPropagationPolicy.mergeUploadedTextureSets(onlyFirst, onlySecond, onlyThird)
        assertEquals(setOf(texUpdate, texSyncEntry, texPostSync), allMerged)
    }

    @Test
    fun `post-sync forceSync check uses only newlyUploaded and avoids redundant loop for rebuilt batch textures`() {
        val texUpdate = UUID.fromString("00000000-0000-0000-0000-000000000501")
        val texSyncEntry = UUID.fromString("00000000-0000-0000-0000-000000000502")
        val texPostSync = UUID.fromString("00000000-0000-0000-0000-000000000503")
        val rebuiltBatchTextures = setOf(texUpdate, texSyncEntry)

        val cache = PreparedStaticCandidateCache<String>()
        cache.put(
            localId = 10L,
            value = "rebuilt-candidate",
            fingerprint = sampleFingerprint(),
            referencedTextures = rebuiltBatchTextures,
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        // Merged set still refreshes drawn entities with earlier drains, while post-sync forceSync
        // receives empty newlyUploaded and must NOT dirty rebuilt candidates or loop forceSync.
        val mergedForDrawn = TextureUploadPropagationPolicy.mergeUploadedTextureSets(
            setOf(texUpdate),
            setOf(texSyncEntry),
            emptySet(),
        )
        assertEquals(setOf(texUpdate, texSyncEntry), mergedForDrawn)

        var batchChecked = false
        val forceSyncWhenNoPostSyncUpload = TextureUploadPropagationPolicy.shouldForceSyncAfterPostSyncUpload(
            newlyUploaded = emptySet(),
            markStaticCandidatesDirty = cache::markDirtyForTextures,
            hasStaticBatchTexture = { uploaded ->
                batchChecked = true
                StaticInstancingPolicy.hasAnyReferencedTexture(rebuiltBatchTextures, uploaded)
            },
        )
        assertFalse(forceSyncWhenNoPostSyncUpload)
        assertFalse("Empty newlyUploaded must skip batch texture scan", batchChecked)
        assertFalse("Rebuilt static candidate must remain clean", cache.isDirty(10L))

        // When a texture genuinely finishes in newlyUploaded after syncBatches, forceSync IS set.
        val activeBatchWithPostSync = rebuiltBatchTextures + texPostSync
        val forceSyncForPostSyncBatch = TextureUploadPropagationPolicy.shouldForceSyncAfterPostSyncUpload(
            newlyUploaded = setOf(texPostSync),
            markStaticCandidatesDirty = cache::markDirtyForTextures,
            hasStaticBatchTexture = { uploaded ->
                StaticInstancingPolicy.hasAnyReferencedTexture(activeBatchWithPostSync, uploaded)
            },
        )
        assertTrue(forceSyncForPostSyncBatch)
    }

    @Test
    fun `drawn refresh matches pending extended, refractive, and specular color PBR uploads`() {
        val appliedBase = UUID.fromString("00000000-0000-0000-0000-000000000601")
        val specularColor = UUID.fromString("00000000-0000-0000-0000-000000000602")
        val clearcoat = UUID.fromString("00000000-0000-0000-0000-000000000603")
        val clearcoatNormal = UUID.fromString("00000000-0000-0000-0000-000000000604")
        val sheen = UUID.fromString("00000000-0000-0000-0000-000000000605")
        val anisotropy = UUID.fromString("00000000-0000-0000-0000-000000000606")
        val transmission = UUID.fromString("00000000-0000-0000-0000-000000000607")
        val thickness = UUID.fromString("00000000-0000-0000-0000-000000000608")
        val unrelated = UUID.fromString("00000000-0000-0000-0000-000000000699")

        val allPending = setOf(
            specularColor,
            clearcoat,
            clearcoatNormal,
            sheen,
            anisotropy,
            transmission,
            thickness,
        )

        fun check(pending: Set<UUID>?, uploaded: Set<UUID>): Boolean = drawnFacesNeedTextureRefresh(
            faceCount = 1,
            applied = arrayOf(appliedBase),
            appliedNormal = arrayOf(null),
            appliedMr = arrayOf(null),
            appliedEmissive = arrayOf(null),
            desiredBase = arrayOf(null),
            desiredNormal = arrayOf(null),
            desiredMr = arrayOf(null),
            desiredEmissive = arrayOf(null),
            appliedHidden = booleanArrayOf(false),
            appliedPreview = booleanArrayOf(false),
            appliedPbrPreview = booleanArrayOf(false),
            uploaded = uploaded,
            pendingExtendedTextures = pending,
        )

        for (id in allPending) {
            assertTrue(
                "Pending extended/refractive texture $id must trigger drawn refresh on upload",
                check(pending = setOf(id), uploaded = setOf(id)),
            )
            assertTrue(
                "Pending extended/refractive texture $id inside combined set must trigger drawn refresh",
                check(pending = allPending, uploaded = setOf(id)),
            )
        }

        assertFalse(
            "Unrelated upload must not trigger refresh when pending extended set does not match",
            check(pending = allPending, uploaded = setOf(unrelated)),
        )
        assertFalse(
            "Null pending extended set must not trigger refresh on unrelated upload",
            check(pending = null, uploaded = setOf(unrelated)),
        )
        assertFalse(
            "Empty pending extended set must not trigger refresh on unrelated upload",
            check(pending = emptySet(), uploaded = setOf(unrelated)),
        )
    }

    @Test
    fun `drawn refresh matches applied extended, refractive, and specular color channels for mipmap upgrades`() {
        val appliedBase = UUID.fromString("00000000-0000-0000-0000-000000000701")
        val specularColor = UUID.fromString("00000000-0000-0000-0000-000000000702")
        val clearcoat = UUID.fromString("00000000-0000-0000-0000-000000000703")
        val clearcoatNormal = UUID.fromString("00000000-0000-0000-0000-000000000704")
        val sheen = UUID.fromString("00000000-0000-0000-0000-000000000705")
        val anisotropy = UUID.fromString("00000000-0000-0000-0000-000000000706")
        val transmission = UUID.fromString("00000000-0000-0000-0000-000000000707")
        val thickness = UUID.fromString("00000000-0000-0000-0000-000000000708")
        val unrelated = UUID.fromString("00000000-0000-0000-0000-000000000799")

        fun check(uploaded: Set<UUID>): Boolean = drawnFacesNeedTextureRefresh(
            faceCount = 1,
            applied = arrayOf(appliedBase),
            appliedNormal = arrayOf(null),
            appliedMr = arrayOf(null),
            appliedEmissive = arrayOf(null),
            desiredBase = arrayOf(null),
            desiredNormal = arrayOf(null),
            desiredMr = arrayOf(null),
            desiredEmissive = arrayOf(null),
            appliedHidden = booleanArrayOf(false),
            appliedPreview = booleanArrayOf(false),
            appliedPbrPreview = booleanArrayOf(false),
            uploaded = uploaded,
            appliedSpecularColor = arrayOf(specularColor),
            appliedClearcoat = arrayOf(clearcoat),
            appliedClearcoatNormal = arrayOf(clearcoatNormal),
            appliedSheen = arrayOf(sheen),
            appliedAnisotropy = arrayOf(anisotropy),
            appliedTransmission = arrayOf(transmission),
            appliedThickness = arrayOf(thickness),
        )

        for (id in listOf(specularColor, clearcoat, clearcoatNormal, sheen, anisotropy, transmission, thickness)) {
            assertTrue(
                "Applied extended/refractive texture $id must trigger drawn refresh on mipmap re-upload",
                check(setOf(id)),
            )
        }
        assertFalse(
            "Unrelated upload must not trigger refresh for applied extended/refractive channels",
            check(setOf(unrelated)),
        )
    }
}

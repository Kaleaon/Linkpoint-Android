package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import sun.misc.Unsafe
import java.util.UUID

class ResolveExtendedPbrTexturesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun dummyTexture(): Texture {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = unsafeField.get(null) as Unsafe
        return unsafe.allocateInstance(Texture::class.java) as Texture
    }

    private fun dummyGpuTexture(
        width: Int = 256,
        height: Int = 256,
        hasAlpha: Boolean = false,
        requiresShaderSrgbDecode: Boolean = false,
    ): GpuTexture = GpuTexture(
        texture = dummyTexture(),
        hasAlpha = hasAlpha,
        width = width,
        height = height,
        requiresShaderSrgbDecode = requiresShaderSrgbDecode,
    )

    @Test
    fun `empty plan returns default ResolvedExtendedPbrTextures without invoking callbacks`() {
        var linearCalls = 0
        var srgbCalls = 0
        var packCalls = 0

        val result = resolveExtendedPbrTextures(
            plan = ExtendedPbrPlan(),
            targetDim = 512,
            lookupLinear = { _, _ ->
                linearCalls++
                null
            },
            lookupSrgb = {
                srgbCalls++
                null
            },
            lookupPackedClearcoat = {
                packCalls++
                null
            },
            lookupPackedSheen = {
                packCalls++
                null
            },
            lookupPackedClearcoatIridescence = {
                packCalls++
                null
            },
            lookupPackedDiffuseTransmission = {
                packCalls++
                null
            },
        )

        assertEquals(ResolvedExtendedPbrTextures(), result)
        assertEquals(0, linearCalls)
        assertEquals(0, srgbCalls)
        assertEquals(0, packCalls)
    }

    @Test
    fun `routes sheen sRGB vs linear and clearcoat normal with TANGENT_NORMAL usage`() {
        val ccId = UUID.randomUUID()
        val ccNormalId = UUID.randomUUID()
        val sheenId = UUID.randomUUID()
        val anisoId = UUID.randomUUID()

        val ccGpu = dummyGpuTexture()
        val ccNormalGpu = dummyGpuTexture()
        val sheenGpu = dummyGpuTexture()
        val anisoGpu = dummyGpuTexture()

        val linearCalls = mutableListOf<Pair<UUID, TextureUsage>>()
        val srgbCalls = mutableListOf<UUID>()

        val srgbSheenPlan = ExtendedPbrPlan(
            clearcoatId = ccId,
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT,
            clearcoatNormalId = ccNormalId,
            sheenId = sheenId,
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR,
            sheenUsesSrgb = true,
            anisotropyId = anisoId,
        )

        val srgbResult = resolveExtendedPbrTextures(
            plan = srgbSheenPlan,
            targetDim = 512,
            lookupLinear = { id, usage ->
                linearCalls += id to usage
                when (id) {
                    ccId -> ccGpu
                    ccNormalId -> ccNormalGpu
                    anisoId -> anisoGpu
                    else -> null
                }
            },
            lookupSrgb = { id ->
                srgbCalls += id
                if (id == sheenId) sheenGpu else null
            },
        )

        assertSame(ccGpu, srgbResult.clearcoatTex)
        assertSame(ccNormalGpu, srgbResult.clearcoatNormalTex)
        assertSame(sheenGpu, srgbResult.sheenTex)
        assertSame(anisoGpu, srgbResult.anisotropyTex)
        assertTrue(srgbResult.sheenUsesSrgb)
        assertEquals(
            listOf(
                ccId to TextureUsage.LINEAR_DATA,
                ccNormalId to TextureUsage.TANGENT_NORMAL,
                anisoId to TextureUsage.LINEAR_DATA,
            ),
            linearCalls,
        )
        assertEquals(listOf(sheenId), srgbCalls)

        linearCalls.clear()
        srgbCalls.clear()

        val linearSheenPlan = ExtendedPbrPlan(
            sheenId = sheenId,
            sheenChannelMask = SheenChannelMask.SHEEN_ROUGHNESS,
            sheenUsesSrgb = false,
        )

        val linearResult = resolveExtendedPbrTextures(
            plan = linearSheenPlan,
            targetDim = 512,
            lookupLinear = { id, usage ->
                linearCalls += id to usage
                if (id == sheenId) sheenGpu else null
            },
            lookupSrgb = { id ->
                srgbCalls += id
                null
            },
        )

        assertSame(sheenGpu, linearResult.sheenTex)
        assertFalse(linearResult.sheenUsesSrgb)
        assertEquals(listOf(sheenId to TextureUsage.LINEAR_DATA), linearCalls)
        assertTrue(srgbCalls.isEmpty())
    }

    @Test
    fun `deduplicates identical clearcoat and iridescence texture IDs without redundant lookups`() {
        val sharedId = UUID.randomUUID()
        val sharedGpu = dummyGpuTexture()
        val linearCalls = mutableListOf<Pair<UUID, TextureUsage>>()

        val plan = ExtendedPbrPlan(
            clearcoatId = sharedId,
            clearcoatKhr = TextureTransform(scaleU = 1f, scaleV = 1f),
            clearcoatRoughnessId = sharedId,
            clearcoatRoughnessKhr = TextureTransform(scaleU = 2f, scaleV = 2f),
            clearcoatNeedsPacked = true,
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS,
            iridescenceId = sharedId,
            iridescenceThicknessId = sharedId,
        )

        val result = resolveExtendedPbrTextures(
            plan = plan,
            targetDim = 256,
            lookupLinear = { id, usage ->
                linearCalls += id to usage
                if (id == sharedId) sharedGpu else null
            },
            lookupSrgb = { null },
        )

        assertEquals(listOf(sharedId to TextureUsage.LINEAR_DATA), linearCalls)
        assertSame(sharedGpu, result.iridescenceRawTex)
        assertSame(sharedGpu, result.iridescenceThicknessRawTex)
        assertTrue(result.clearcoatRoughnessResident)

        linearCalls.clear()
        val thicknessReusesClearcoatPlan = ExtendedPbrPlan(
            clearcoatId = sharedId,
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT,
            iridescenceThicknessId = sharedId,
        )
        val thicknessResult = resolveExtendedPbrTextures(
            plan = thicknessReusesClearcoatPlan,
            targetDim = 256,
            lookupLinear = { id, usage ->
                linearCalls += id to usage
                if (id == sharedId) sharedGpu else null
            },
            lookupSrgb = { null },
        )
        assertEquals(listOf(sharedId to TextureUsage.LINEAR_DATA), linearCalls)
        assertNull(thicknessResult.iridescenceRawTex)
        assertSame(sharedGpu, thicknessResult.iridescenceThicknessRawTex)
    }

    @Test
    fun `sheenOwnsSlot gates off diffuse transmission lookups and pack-cache invocation`() {
        val sheenId = UUID.randomUUID()
        val dtId = UUID.randomUUID()
        val dtColorId = UUID.randomUUID()
        val sheenGpu = dummyGpuTexture()
        val dtGpu = dummyGpuTexture()
        val dtColorGpu = dummyGpuTexture()

        val linearCalls = mutableListOf<UUID>()
        val srgbCalls = mutableListOf<UUID>()
        val dtPackKeys = mutableListOf<DiffuseTransmissionPackKey>()

        val sheenOwnedPlan = ExtendedPbrPlan(
            sheenId = sheenId,
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR,
            sheenUsesSrgb = true,
            diffuseTransmissionId = dtId,
            diffuseTransmissionColorId = dtColorId,
        )

        val sheenOwnedResult = resolveExtendedPbrTextures(
            plan = sheenOwnedPlan,
            targetDim = 512,
            lookupLinear = { id, _ ->
                linearCalls += id
                if (id == dtId) dtGpu else null
            },
            lookupSrgb = { id ->
                srgbCalls += id
                when (id) {
                    sheenId -> sheenGpu
                    dtColorId -> dtColorGpu
                    else -> null
                }
            },
            lookupPackedDiffuseTransmission = { key ->
                dtPackKeys += key
                null
            },
        )

        assertSame(sheenGpu, sheenOwnedResult.sheenTex)
        assertNull(sheenOwnedResult.diffuseTransmissionRawTex)
        assertNull(sheenOwnedResult.diffuseTransmissionColorRawTex)
        assertEquals(0f, sheenOwnedResult.diffuseTransmissionChannelMask, 1e-6f)
        assertTrue(linearCalls.isEmpty())
        assertEquals(listOf(sheenId), srgbCalls)
        assertTrue(dtPackKeys.isEmpty())

        linearCalls.clear()
        srgbCalls.clear()
        dtPackKeys.clear()

        val dtOwnedPlan = ExtendedPbrPlan(
            diffuseTransmissionId = dtId,
            diffuseTransmissionColorId = dtColorId,
        )
        val packedDtTex = dummyTexture()
        val packedDtXform = TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 2f)

        val dtOwnedResult = resolveExtendedPbrTextures(
            plan = dtOwnedPlan,
            targetDim = 512,
            lookupLinear = { id, _ ->
                linearCalls += id
                if (id == dtId) dtGpu else null
            },
            lookupSrgb = { id ->
                srgbCalls += id
                if (id == dtColorId) dtColorGpu else null
            },
            lookupPackedDiffuseTransmission = { key ->
                dtPackKeys += key
                FilamentDiffuseTransmissionCacheBase.Entry(
                    texture = packedDtTex,
                    requiresShaderSrgbDecode = true,
                    outputTransform = packedDtXform,
                    gpuBytes = 1024L,
                    width = 128,
                    height = 64,
                )
            },
        )

        assertEquals(listOf(dtId), linearCalls)
        assertEquals(listOf(dtColorId), srgbCalls)
        assertEquals(1, dtPackKeys.size)
        assertEquals(dtColorId, dtPackKeys[0].diffuseTransmissionColorTextureId)
        assertEquals(dtId, dtPackKeys[0].diffuseTransmissionTextureId)
        assertEquals(512, dtPackKeys[0].targetMaxDimension)
        assertSame(dtGpu, dtOwnedResult.diffuseTransmissionRawTex)
        assertSame(dtColorGpu, dtOwnedResult.diffuseTransmissionColorRawTex)
        assertTrue(dtOwnedResult.diffuseTransmissionPacked)
        assertSame(packedDtTex, dtOwnedResult.sheenTex?.texture)
        assertTrue(dtOwnedResult.sheenTex?.requiresShaderSrgbDecode == true)
        assertEquals(128, dtOwnedResult.sheenTex?.width)
        assertEquals(64, dtOwnedResult.sheenTex?.height)
        assertEquals(packedDtXform, dtOwnedResult.diffuseTransmissionKhr)
    }

    @Test
    fun `invokes split clearcoat, split sheen, and clearcoat-iridescence pack caches with built keys`() {
        val ccId = UUID.randomUUID()
        val ccRoughId = UUID.randomUUID()
        val sheenColorId = UUID.randomUUID()
        val sheenRoughId = UUID.randomUUID()
        val iridId = UUID.randomUUID()
        val iridThickId = UUID.randomUUID()
        val xformA = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 2f)
        val xformB = TextureTransform(offsetU = 0.2f, scaleU = 3f, scaleV = 3f)

        val splitCcKeys = mutableListOf<SplitClearcoatKey>()
        val splitSheenKeys = mutableListOf<SplitSheenKey>()
        val ccIridKeys = mutableListOf<ClearcoatIridescencePackKey>()

        val packedCcTex = dummyTexture()
        val packedSheenTex = dummyTexture()
        val packedCcIridTex = dummyTexture()

        val splitPlan = ExtendedPbrPlan(
            clearcoatId = ccId,
            clearcoatKhr = xformA,
            clearcoatRoughnessId = ccRoughId,
            clearcoatRoughnessKhr = xformA,
            clearcoatNeedsPacked = true,
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS,
            sheenId = sheenColorId,
            sheenKhr = xformB,
            sheenRoughnessId = sheenRoughId,
            sheenRoughnessKhr = xformB,
            sheenNeedsPacked = true,
            sheenChannelMask = SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS,
            sheenUsesSrgb = true,
        )

        val splitResult = resolveExtendedPbrTextures(
            plan = splitPlan,
            targetDim = 1024,
            lookupLinear = { _, _ -> null },
            lookupSrgb = { null },
            lookupPackedClearcoat = { key ->
                splitCcKeys += key
                FilamentSplitClearcoatCacheBase.Entry(
                    texture = packedCcTex,
                    outputTransform = xformA,
                    gpuBytes = 2048L,
                )
            },
            lookupPackedSheen = { key ->
                splitSheenKeys += key
                FilamentSplitSheenCacheBase.Entry(
                    texture = packedSheenTex,
                    requiresShaderSrgbDecode = true,
                    outputTransform = xformB,
                    gpuBytes = 4096L,
                )
            },
        )

        assertEquals(1, splitCcKeys.size)
        assertEquals(ccId, splitCcKeys[0].clearcoatTextureId)
        assertEquals(ccRoughId, splitCcKeys[0].clearcoatRoughnessTextureId)
        assertEquals(1024, splitCcKeys[0].targetMaxDimension)
        assertTrue(splitResult.clearcoatUsingPackedRg)
        assertSame(packedCcTex, splitResult.clearcoatTextureOverride)
        assertNull(splitResult.clearcoatTex)
        assertTrue(splitResult.clearcoatRoughnessResident)

        assertEquals(1, splitSheenKeys.size)
        assertEquals(sheenColorId, splitSheenKeys[0].sheenColorTextureId)
        assertEquals(sheenRoughId, splitSheenKeys[0].sheenRoughnessTextureId)
        assertEquals(1024, splitSheenKeys[0].targetMaxDimension)
        assertTrue(splitResult.sheenUsingPackedRgba)
        assertSame(packedSheenTex, splitResult.sheenTextureOverride)
        assertEquals(true, splitResult.sheenRequiresShaderSrgbDecodeOverride)
        assertNull(splitResult.sheenTex)
        assertTrue(splitResult.sheenRoughnessResident)

        val ccIridPlan = ExtendedPbrPlan(
            clearcoatId = ccId,
            clearcoatKhr = xformA,
            clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT,
            iridescenceId = iridId,
            iridescenceKhr = xformA,
            iridescenceThicknessId = iridThickId,
            iridescenceThicknessKhr = xformA,
        )

        val ccIridResult = resolveExtendedPbrTextures(
            plan = ccIridPlan,
            targetDim = 512,
            lookupLinear = { _, _ -> null },
            lookupSrgb = { null },
            lookupPackedClearcoatIridescence = { key ->
                ccIridKeys += key
                FilamentClearcoatIridescenceCacheBase.Entry(
                    texture = packedCcIridTex,
                    outputTransform = xformA,
                    gpuBytes = 4096L,
                    width = 256,
                    height = 128,
                )
            },
        )

        assertEquals(1, ccIridKeys.size)
        assertEquals(ccId, ccIridKeys[0].clearcoatTextureId)
        assertEquals(iridId, ccIridKeys[0].iridescenceTextureId)
        assertEquals(iridThickId, ccIridKeys[0].iridescenceThicknessTextureId)
        assertEquals(512, ccIridKeys[0].targetMaxDimension)
        assertTrue(ccIridResult.clearcoatIridescencePacked)
        assertSame(packedCcIridTex, ccIridResult.clearcoatTex?.texture)
        assertTrue(ccIridResult.clearcoatTex?.hasAlpha == true)
        assertEquals(256, ccIridResult.clearcoatTex?.width)
        assertEquals(128, ccIridResult.clearcoatTex?.height)
    }
}

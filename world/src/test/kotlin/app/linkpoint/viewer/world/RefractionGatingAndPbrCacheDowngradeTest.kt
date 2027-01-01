package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDiffuseTransmissionCache
import app.linkpoint.viewer.world.gles.GlesRefractionMapTransition
import app.linkpoint.viewer.world.gles.GlesSplitClearcoatCache
import app.linkpoint.viewer.world.gles.GlesSplitSheenCache
import app.linkpoint.viewer.world.gles.GlesSplitSpecularCache
import app.linkpoint.viewer.world.gles.GlesSplitTransmissionThicknessCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.gles.evaluateGlesRefractionMapTransition
import app.linkpoint.viewer.world.gles.flushGlesDisabledPbrCachesForTier
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.isGlesRefractionMapsAllowed
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.OrmRepackResult
import app.linkpoint.viewer.world.shared.PackedClearcoatIridescenceResult
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedDiffuseTransmissionResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class RefractionGatingAndPbrCacheDowngradeTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingGlOps(
        private var nextHandle: Int = 900,
    ) : GlesTextureGlOps {
        val deletedIds = ArrayList<Int>()

        override fun glGenTexture(): Int = nextHandle++

        override fun glDeleteTexture(glId: Int) {
            val _ = deletedIds.add(glId)
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) = Unit

        override fun glTexParameteri(target: Int, pname: Int, param: Int) = Unit

        override fun glTexParameterf(target: Int, pname: Int, param: Float) = Unit

        override fun glPixelStorei(pname: Int, param: Int) = Unit

        override fun glTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer,
        ) = Unit

        override fun glCompressedTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            imageSize: Int,
            data: ByteBuffer,
        ) = Unit

        override fun glGenerateMipmap(target: Int) = Unit

        override fun glGetError(): Int = GLES20.GL_NO_ERROR
    }

    private fun testTextureData(
        format: TexturePixelFormat = TexturePixelFormat.RGBA8,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        bytesPerPixel: Int = 4,
    ): TextureData = TextureData(
        width = 4,
        height = 4,
        hasAlpha = bytesPerPixel == 4,
        levels = listOf(
            ByteArray(4 * 4 * bytesPerPixel) { 0x7F },
            ByteArray(2 * 2 * bytesPerPixel) { 0x7F },
            ByteArray(1 * 1 * bytesPerPixel) { 0x7F },
        ),
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = 4,
        pixelFormat = format,
        usage = usage,
        isTopDown = false,
    )

    private fun transmissivePbr(
        transmissionFactor: Float = 0.8f,
        thicknessFactor: Float = 0.4f,
        unlit: Boolean = false,
    ): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0f,
        roughness = 0.1f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
        unlit = unlit,
        transmissionFactor = transmissionFactor,
        transmissionTextureId = UUID.randomUUID(),
        thicknessFactor = thicknessFactor,
        thicknessTextureId = UUID.randomUUID(),
    )

    @Test
    fun `filament refraction gating skips transmissionId, thicknessId, and pack enqueue when isLitRefractionAllowed is false`() {
        val pbr = transmissivePbr()
        val rawTrans = pbr.transmissionTextureId!!
        val rawThick = pbr.thicknessTextureId!!
        val standardPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)

        val disabledConditions = listOf(
            "CONSERVE" to WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                tierPolicy = standardPolicy,
                primLitRefractReady = true,
                thermalThrottling = false,
            ),
            "BatterySaver" to WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = standardPolicy,
                primLitRefractReady = true,
                thermalThrottling = false,
            ),
            "ThermalThrottling" to WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = standardPolicy,
                primLitRefractReady = true,
                thermalThrottling = true,
            ),
            "CONSTRAINED" to WorldRenderOptimization.isLitRefractionAllowed(
                postProcessingSupported = true,
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.CONSTRAINED,
                primLitRefractReady = true,
                thermalThrottling = false,
            ),
        )

        val scope = CoroutineScope(SupervisorJob())
        try {
            val packCache = SplitTransmissionThicknessPackCache(workerScope = scope, ownsScope = false)
            val fetchCalls = AtomicInteger(0)

            for ((label, allowLitRefraction) in disabledConditions) {
                assertFalse("$label must disallow lit refraction", allowLitRefraction)
                val resolverCalls = AtomicInteger(0)
                val (transId, thickId) = resolveRefractionTextureIds(
                    allowSecondaryMaps = true,
                    tierPolicy = standardPolicy,
                    rawTransmissionId = rawTrans,
                    rawThicknessId = rawThick,
                    allowLitRefraction = allowLitRefraction,
                    allowExtendedPbrPasses = true,
                ) { id ->
                    resolverCalls.incrementAndGet()
                    id
                }
                assertNull("$label must skip transmissionId", transId)
                assertNull("$label must skip thicknessId", thickId)
                assertEquals("$label must not invoke secondary resolver", 0, resolverCalls.get())

                val refractPlan = resolveRefractPackingPlan(
                    transmissionTransform = pbr.transmissionTextureTransform,
                    thicknessTransform = pbr.thicknessTextureTransform,
                    transmissionId = transId,
                    thicknessId = thickId,
                )
                assertFalse("$label must not request split transmission-thickness packing", refractPlan.needsPacked)

                if (refractPlan.needsPacked && transId != null && thickId != null) {
                    val _ = packCache.getOrEnqueue(
                        key = SplitTransmissionThicknessKey(
                            transmissionTextureId = transId,
                            transmissionTransform = pbr.transmissionTextureTransform,
                            thicknessTextureId = thickId,
                            thicknessTransform = pbr.thicknessTextureTransform,
                            targetMaxDimension = 512,
                        ),
                        fetchUncompressed = { _, _ ->
                            fetchCalls.incrementAndGet()
                            null
                        },
                    )
                }
            }
            assertEquals("Disabled refraction must enqueue zero pack fetches", 0, fetchCalls.get())
            assertEquals("Disabled refraction must retain zero pack cache entries", 0, packCache.size)

            // Also verify allowExtendedPbrPasses = false gates out refraction IDs even when lit refraction is allowed.
            val (noExtTrans, noExtThick) = resolveRefractionTextureIds(
                allowSecondaryMaps = true,
                tierPolicy = standardPolicy,
                rawTransmissionId = rawTrans,
                rawThicknessId = rawThick,
                allowLitRefraction = true,
                allowExtendedPbrPasses = false,
            ) { id -> id }
            assertNull(noExtTrans)
            assertNull(noExtThick)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `filament static candidate fingerprint invalidates when allowLitRefraction toggles on STANDARD`() {
        val budget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot
        val disabledPlan = computeStaticCandidateFingerprintPlan(
            scale = Vec3(1f, 1f, 1f),
            localHalfExtents = Vec3(1f, 1f, 1f),
            distMeters = 10f,
            maxTextureDimension = 1024,
            sig = 7,
            meshLod = "HIGH",
            castShadows = true,
            tierPolicy = RenderTierPolicy.STANDARD,
            budget = budget,
            allowLitBlend = true,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
            allowLitRefraction = false,
        )
        val enabledPlan = computeStaticCandidateFingerprintPlan(
            scale = Vec3(1f, 1f, 1f),
            localHalfExtents = Vec3(1f, 1f, 1f),
            distMeters = 10f,
            maxTextureDimension = 1024,
            sig = 7,
            meshLod = "HIGH",
            castShadows = true,
            tierPolicy = RenderTierPolicy.STANDARD,
            budget = budget,
            allowLitBlend = true,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
            allowLitRefraction = true,
        )

        assertFalse(disabledPlan.fingerprint.allowScreenSpaceRefraction)
        assertTrue(enabledPlan.fingerprint.allowScreenSpaceRefraction)
        assertNotEquals(
            "Static candidate fingerprint must change when refraction transitions from disabled to enabled",
            disabledPlan.fingerprint,
            enabledPlan.fingerprint,
        )
    }

    @Test
    fun `gles refraction gate skips maps when transmissionFactor is non-positive or refraction is disabled`() {
        val transmissive = transmissivePbr(transmissionFactor = 0.6f)
        val zeroTransmission = transmissivePbr(transmissionFactor = 0f)
        val unlitTransmissive = transmissivePbr(transmissionFactor = 0.6f, unlit = true)

        assertTrue(
            "STANDARD with optional post and ready refraction target must allow refraction maps",
            isGlesRefractionMapsAllowed(
                pbr = transmissive,
                deviceTier = DeviceTier.STANDARD,
                optionalPostAllowed = isGlesOptionalPostAllowed(
                    batterySaverEnabled = false,
                    deviceTier = DeviceTier.STANDARD,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                ),
                waterRefractionReady = true,
            ),
        )
        assertFalse(
            "transmissionFactor <= 0f must skip refraction maps",
            isGlesRefractionMapsAllowed(
                pbr = zeroTransmission,
                deviceTier = DeviceTier.STANDARD,
                optionalPostAllowed = true,
                waterRefractionReady = true,
            ),
        )
        assertFalse(
            "unlit PBR face must skip refraction maps",
            isGlesRefractionMapsAllowed(
                pbr = unlitTransmissive,
                deviceTier = DeviceTier.STANDARD,
                optionalPostAllowed = true,
                waterRefractionReady = true,
            ),
        )
        assertFalse(
            "CONSTRAINED tier must skip refraction maps",
            isGlesRefractionMapsAllowed(
                pbr = transmissive,
                deviceTier = DeviceTier.CONSTRAINED,
                optionalPostAllowed = true,
                waterRefractionReady = true,
            ),
        )
        assertFalse(
            "Battery saver (optionalPostAllowed = false) must skip refraction maps",
            isGlesRefractionMapsAllowed(
                pbr = transmissive,
                deviceTier = DeviceTier.STANDARD,
                optionalPostAllowed = isGlesOptionalPostAllowed(
                    batterySaverEnabled = true,
                    deviceTier = DeviceTier.STANDARD,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                ),
                waterRefractionReady = true,
            ),
        )
        assertFalse(
            "Thermal throttling (optionalPostAllowed = false) must skip refraction maps",
            isGlesRefractionMapsAllowed(
                pbr = transmissive,
                deviceTier = DeviceTier.STANDARD,
                optionalPostAllowed = isGlesOptionalPostAllowed(
                    batterySaverEnabled = false,
                    deviceTier = DeviceTier.STANDARD,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = true,
                ),
                waterRefractionReady = true,
            ),
        )
        assertFalse(
            "Unready postBloomPass water refraction target must skip refraction maps",
            isGlesRefractionMapsAllowed(
                pbr = transmissive,
                deviceTier = DeviceTier.STANDARD,
                optionalPostAllowed = true,
                waterRefractionReady = false,
            ),
        )
    }

    @Test
    fun `downgrading to CONSTRAINED clears all 7 Filament packed PBR GPU caches to zero entries and zero bytes`() {
        val events = ArrayList<String>()
        val texData = testTextureData()

        val splitSpecular = FilamentSplitSpecularCacheBase<String>(
            uploadTexture = { FilamentSplitSpecularCacheBase.Entry("spec", false, TextureTransform(), 4096L) },
            destroyTextureFn = { tex, _ -> events += "destroy:$tex" },
        ).apply { onBeforeDestroyTexture = { events += "unbind:$it" } }

        val splitTransThick = FilamentSplitTransmissionThicknessCacheBase<String>(
            uploadTexture = { FilamentSplitTransmissionThicknessCacheBase.Entry("refract", TextureTransform(), 4096L) },
            destroyTextureFn = { tex, _ -> events += "destroy:$tex" },
        ).apply { onBeforeDestroyTexture = { events += "unbind:$it" } }

        val ormRepack = FilamentOrmRepackCacheBase<String>(
            uploadTexture = { FilamentOrmRepackCacheBase.Entry("orm", TextureTransform(), 4096L) },
            destroyTextureFn = { tex, _ -> events += "destroy:$tex" },
        ).apply { onBeforeDestroyTexture = { events += "unbind:$it" } }

        val splitClearcoat = FilamentSplitClearcoatCacheBase<String>(
            uploadTexture = { FilamentSplitClearcoatCacheBase.Entry("clearcoat", TextureTransform(), 4096L) },
            destroyTextureFn = { tex, _ -> events += "destroy:$tex" },
        ).apply { onBeforeDestroyTexture = { events += "unbind:$it" } }

        val splitSheen = FilamentSplitSheenCacheBase<String>(
            uploadTexture = { FilamentSplitSheenCacheBase.Entry("sheen", false, TextureTransform(), 4096L) },
            destroyTextureFn = { tex, _ -> events += "destroy:$tex" },
        ).apply { onBeforeDestroyTexture = { events += "unbind:$it" } }

        val clearcoatIrid = FilamentClearcoatIridescenceCacheBase<String>(
            uploadTexture = { FilamentClearcoatIridescenceCacheBase.Entry("irid", TextureTransform(), 4096L) },
            destroyTextureFn = { tex, _ -> events += "destroy:$tex" },
        ).apply { onBeforeDestroyTexture = { events += "unbind:$it" } }

        val diffuseTrans = FilamentDiffuseTransmissionCacheBase<String>(
            uploadTexture = { FilamentDiffuseTransmissionCacheBase.Entry("dt", false, TextureTransform(), 4096L) },
            destroyTextureFn = { tex, _ -> events += "destroy:$tex" },
        ).apply { onBeforeDestroyTexture = { events += "unbind:$it" } }

        assertNotNull(
            splitSpecular.getOrUpload(
                SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
                PackedSpecularResult(texData, false, TextureTransform(), 4096L),
            ),
        )
        assertNotNull(
            splitTransThick.getOrUpload(
                SplitTransmissionThicknessKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
                PackedTransmissionThicknessResult(texData, false, TextureTransform(), 4096L),
            ),
        )
        assertNotNull(
            ormRepack.getOrUpload(
                OrmRepackKey(UUID.randomUUID(), UUID.randomUUID(), 256),
                OrmRepackResult(texData, TextureTransform(), 4096L),
            ),
        )
        assertNotNull(
            splitClearcoat.getOrUpload(
                SplitClearcoatKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
                PackedClearcoatResult(texData, false, TextureTransform(), 4096L),
            ),
        )
        assertNotNull(
            splitSheen.getOrUpload(
                SplitSheenKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
                PackedSheenResult(texData, false, TextureTransform(), 4096L),
            ),
        )
        assertNotNull(
            clearcoatIrid.getOrUpload(
                ClearcoatIridescencePackKey(
                    clearcoatTextureId = UUID.randomUUID(),
                    iridescenceTextureId = UUID.randomUUID(),
                    iridescenceThicknessTextureId = UUID.randomUUID(),
                    targetMaxDimension = 256,
                ),
                PackedClearcoatIridescenceResult(texData, false, TextureTransform(), 4096L),
            ),
        )
        assertNotNull(
            diffuseTrans.getOrUpload(
                DiffuseTransmissionPackKey(
                    diffuseTransmissionColorTextureId = UUID.randomUUID(),
                    diffuseTransmissionTextureId = UUID.randomUUID(),
                    targetMaxDimension = 256,
                ),
                PackedDiffuseTransmissionResult(texData, false, TextureTransform(), 4096L),
            ),
        )

        // Staying on STANDARD must not flush any packed PBR GPU cache.
        flushDisabledPbrRepackCachesForTierPolicy(
            tierPolicy = RenderTierPolicy.STANDARD,
            flushOrmRepackCaches = {
                ormRepack.clear()
                splitClearcoat.clear()
                splitSheen.clear()
                clearcoatIrid.clear()
                diffuseTrans.clear()
            },
            flushRefractionRepackCaches = { splitTransThick.clear() },
            flushSpecularRepackCaches = { splitSpecular.clear() },
        )
        assertEquals(1, splitSpecular.size)
        assertEquals(1, splitTransThick.size)
        assertEquals(1, ormRepack.size)
        assertEquals(1, splitClearcoat.size)
        assertEquals(1, splitSheen.size)
        assertEquals(1, clearcoatIrid.size)
        assertEquals(1, diffuseTrans.size)

        // Downgrading to CONSTRAINED must clear all 7 packed PBR GPU caches to 0 entries and 0 bytes.
        flushDisabledPbrRepackCachesForTierPolicy(
            tierPolicy = RenderTierPolicy.CONSTRAINED,
            flushOrmRepackCaches = {
                ormRepack.clear()
                splitClearcoat.clear()
                splitSheen.clear()
                clearcoatIrid.clear()
                diffuseTrans.clear()
            },
            flushRefractionRepackCaches = { splitTransThick.clear() },
            flushSpecularRepackCaches = { splitSpecular.clear() },
        )

        assertEquals(0, splitSpecular.size)
        assertEquals(0L, splitSpecular.estimatedGpuBytes)
        assertEquals(0, splitTransThick.size)
        assertEquals(0L, splitTransThick.estimatedGpuBytes)
        assertEquals(0, ormRepack.size)
        assertEquals(0L, ormRepack.estimatedGpuBytes)
        assertEquals(0, splitClearcoat.size)
        assertEquals(0L, splitClearcoat.estimatedGpuBytes)
        assertEquals(0, splitSheen.size)
        assertEquals(0L, splitSheen.estimatedGpuBytes)
        assertEquals(0, clearcoatIrid.size)
        assertEquals(0L, clearcoatIrid.estimatedGpuBytes)
        assertEquals(0, diffuseTrans.size)
        assertEquals(0L, diffuseTrans.estimatedGpuBytes)

        // Every cache must invoke onBeforeDestroyTexture before native destroy.
        for (name in listOf("spec", "refract", "orm", "clearcoat", "sheen", "irid", "dt")) {
            val unbindIdx = events.indexOf("unbind:$name")
            val destroyIdx = events.indexOf("destroy:$name")
            assertTrue("$name must unbind before destroy", unbindIdx in 0 until destroyIdx)
        }
    }

    @Test
    fun `downgrading to CONSTRAINED clears all GLES packed PBR GPU caches to zero entries and zero bytes`() {
        val glOps = RecordingGlOps()
        val unboundIds = ArrayList<Int>()
        val rgbaData = testTextureData(TexturePixelFormat.RGBA8, TextureUsage.SRGB_COLOR, 4)
        val rgData = testTextureData(TexturePixelFormat.RG8, TextureUsage.LINEAR_DATA, 2)

        val splitSpecular = GlesSplitSpecularCache(glOps = glOps, isEs3 = true).apply {
            onBeforeDestroyTexture = { unboundIds += it }
        }
        val splitTransThick = GlesSplitTransmissionThicknessCache(glOps = glOps, isEs3 = true).apply {
            onBeforeDestroyTexture = { unboundIds += it }
        }
        val splitClearcoat = GlesSplitClearcoatCache(glOps = glOps, isEs3 = true).apply {
            onBeforeDestroyTexture = { unboundIds += it }
        }
        val splitSheen = GlesSplitSheenCache(glOps = glOps, isEs3 = true).apply {
            onBeforeDestroyTexture = { unboundIds += it }
        }
        val diffuseTrans = GlesDiffuseTransmissionCache(glOps = glOps, isEs3 = true).apply {
            onBeforeDestroyTexture = { unboundIds += it }
        }

        val specEntry = splitSpecular.getOrUpload(
            SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
            PackedSpecularResult(rgbaData, false, TextureTransform(), 4096L),
            useSrgbInternalFormat = true,
        )
        val refractEntry = splitTransThick.getOrUpload(
            SplitTransmissionThicknessKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
            PackedTransmissionThicknessResult(rgData, false, TextureTransform(), 4096L),
        )
        val clearcoatEntry = splitClearcoat.getOrUpload(
            SplitClearcoatKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
            PackedClearcoatResult(rgData, false, TextureTransform(), 4096L),
        )
        val sheenEntry = splitSheen.getOrUpload(
            SplitSheenKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
            PackedSheenResult(rgbaData, false, TextureTransform(), 4096L),
            useSrgbInternalFormat = true,
        )
        val dtEntry = diffuseTrans.getOrUpload(
            DiffuseTransmissionPackKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 256),
            PackedDiffuseTransmissionResult(rgbaData, false, TextureTransform(), 4096L),
            useSrgbInternalFormat = true,
        )
        assertNotNull(specEntry)
        assertNotNull(refractEntry)
        assertNotNull(clearcoatEntry)
        assertNotNull(sheenEntry)
        assertNotNull(dtEntry)

        // Staying on STANDARD must retain all GLES packed PBR GPU caches.
        flushGlesDisabledPbrCachesForTier(DeviceTier.STANDARD) {
            splitSpecular.clear()
            splitTransThick.clear()
            splitClearcoat.clear()
            splitSheen.clear()
            diffuseTrans.clear()
        }
        assertEquals(1, splitSpecular.size)
        assertEquals(1, splitTransThick.size)
        assertEquals(1, splitClearcoat.size)
        assertEquals(1, splitSheen.size)
        assertEquals(1, diffuseTrans.size)

        // Downgrading to CONSTRAINED must clear all GLES packed PBR GPU caches to 0 entries and 0 bytes.
        flushGlesDisabledPbrCachesForTier(DeviceTier.CONSTRAINED) {
            splitSpecular.clear()
            splitTransThick.clear()
            splitClearcoat.clear()
            splitSheen.clear()
            diffuseTrans.clear()
        }
        assertEquals(0, splitSpecular.size)
        assertEquals(0L, splitSpecular.estimatedGpuBytes)
        assertEquals(0, splitTransThick.size)
        assertEquals(0L, splitTransThick.estimatedGpuBytes)
        assertEquals(0, splitClearcoat.size)
        assertEquals(0L, splitClearcoat.estimatedGpuBytes)
        assertEquals(0, splitSheen.size)
        assertEquals(0L, splitSheen.estimatedGpuBytes)
        assertEquals(0, diffuseTrans.size)
        assertEquals(0L, diffuseTrans.estimatedGpuBytes)

        assertEquals(5, unboundIds.size)
        assertEquals(unboundIds.toSet(), glOps.deletedIds.toSet())
    }

    @Test
    fun `re-enabling refraction triggers Filament face refresh rebind and GLES retained draw invalidation`() {
        // Filament dynamic face: was bound to non-refractive prim_lit while refraction was disabled.
        assertFalse(
            "While refraction remains disabled, non-refractive prim_lit should not rebind",
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = "prim_lit",
                allowLitRefraction = false,
                thicknessFactor = 0.3f,
            ),
        )
        assertTrue(
            "Transitioning refraction from disabled to enabled must trigger face rebind",
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = "prim_lit",
                allowLitRefraction = true,
                thicknessFactor = 0.3f,
            ),
        )
        assertTrue(
            "Transitioning refraction from enabled to disabled must rebind off prim_lit_refract",
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                allowLitRefraction = false,
                thicknessFactor = 0.3f,
            ),
        )

        // GLES refraction state transitions:
        assertEquals(
            GlesRefractionMapTransition.UNCHANGED,
            evaluateGlesRefractionMapTransition(previousAllowed = false, currentAllowed = false),
        )
        assertEquals(
            GlesRefractionMapTransition.ENABLED,
            evaluateGlesRefractionMapTransition(previousAllowed = false, currentAllowed = true),
        )
        assertEquals(
            GlesRefractionMapTransition.UNCHANGED,
            evaluateGlesRefractionMapTransition(previousAllowed = true, currentAllowed = true),
        )
        assertEquals(
            GlesRefractionMapTransition.DISABLED,
            evaluateGlesRefractionMapTransition(previousAllowed = true, currentAllowed = false),
        )
    }
}

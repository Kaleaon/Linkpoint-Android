package app.linkpoint.viewer.world.gles

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedDiffuseTransmissionResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoat
import app.linkpoint.viewer.world.shared.resolveProgressiveSheen
import app.linkpoint.viewer.world.shared.resolveProgressiveSheenOrDiffuseTransmission
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class GlesDrawItemTextureEpochRePeekTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class StubGlOps : GlesTextureGlOps {
        private val nextTexId = AtomicInteger(100)
        private val nextBufId = AtomicInteger(500)

        override val supportsEs3StorageAndPbo: Boolean = true

        override fun glGenTexture(): Int = nextTexId.getAndIncrement()

        override fun glDeleteTexture(glId: Int) = Unit

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) = Unit

        override fun glTexParameteri(target: Int, pname: Int, param: Int) = Unit

        override fun glPixelStorei(pname: Int, param: Int) = Unit

        override fun glTexStorage2D(
            target: Int,
            levels: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
        ) = Unit

        override fun glTexSubImage2D(
            target: Int,
            level: Int,
            xoffset: Int,
            yoffset: Int,
            width: Int,
            height: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer,
        ) = Unit

        override fun glTexSubImage2DOffset(
            target: Int,
            level: Int,
            xoffset: Int,
            yoffset: Int,
            width: Int,
            height: Int,
            format: Int,
            type: Int,
            offset: Int,
        ) = Unit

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

        override fun glGenBuffer(): Int = nextBufId.getAndIncrement()

        override fun glDeleteBuffer(bufferId: Int) = Unit

        override fun glMapBufferRange(
            target: Int,
            offset: Int,
            length: Int,
            access: Int,
        ): ByteBuffer = ByteBuffer.allocateDirect(length)

        override fun glUnmapBuffer(target: Int): Boolean = true

        override fun glGenerateMipmap(target: Int) = Unit

        override fun glGetError(): Int = 0
    }

    private fun stubHttp(): Http {
        val j2kBytes = J2kEncoder.encodeCodestream(
            ByteArray(8 * 8 * 3) { 0x60 },
            8,
            8,
            components = 3,
            levels = 1,
        )
        return object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, j2kBytes)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
    }

    private data class SlotSpec(
        val name: String,
        val colorSpace: TextureColorSpace,
        val usage: TextureUsage,
        val allowCompactRgb565: Boolean,
        val setId: GlesFaceTextureScratch.(UUID?) -> Unit,
        val setTex: GlesFaceTextureScratch.(GlesTexture?) -> Unit,
        val getTex: GlesFaceTextureScratch.() -> GlesTexture?,
    )

    private val allSeventeenSlots = listOf(
        SlotSpec(
            name = "diffuse",
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            allowCompactRgb565 = true,
            setId = { effectiveTexId = it },
            setTex = { glesTex = it },
            getTex = { glesTex },
        ),
        SlotSpec(
            name = "normal",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.TANGENT_NORMAL,
            allowCompactRgb565 = false,
            setId = { normalId = it },
            setTex = { normalTex = it },
            getTex = { normalTex },
        ),
        SlotSpec(
            name = "mr",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { mrId = it },
            setTex = { mrTex = it },
            getTex = { mrTex },
        ),
        SlotSpec(
            name = "occlusion",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { occlusionId = it },
            setTex = { occlusionTex = it },
            getTex = { occlusionTex },
        ),
        SlotSpec(
            name = "emissive",
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            allowCompactRgb565 = true,
            setId = { emissiveId = it },
            setTex = { emissiveTex = it },
            getTex = { emissiveTex },
        ),
        SlotSpec(
            name = "specular",
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            allowCompactRgb565 = false,
            setId = { specularId = it },
            setTex = { specularTex = it },
            getTex = { specularTex },
        ),
        SlotSpec(
            name = "specularColor",
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            allowCompactRgb565 = false,
            setId = { specularColorId = it },
            setTex = { specularColorTex = it },
            getTex = { specularColorTex },
        ),
        SlotSpec(
            name = "transmission",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { transmissionId = it },
            setTex = { transmissionTex = it },
            getTex = { transmissionTex },
        ),
        SlotSpec(
            name = "thickness",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { thicknessId = it },
            setTex = { thicknessTex = it },
            getTex = { thicknessTex },
        ),
        SlotSpec(
            name = "clearcoat",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { clearcoatId = it },
            setTex = { clearcoatTex = it },
            getTex = { clearcoatTex },
        ),
        SlotSpec(
            name = "clearcoatRoughness",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { clearcoatRoughnessId = it },
            setTex = { clearcoatRoughnessTex = it },
            getTex = { clearcoatRoughnessTex },
        ),
        SlotSpec(
            name = "clearcoatNormal",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.TANGENT_NORMAL,
            allowCompactRgb565 = false,
            setId = { clearcoatNormalId = it },
            setTex = { clearcoatNormalTex = it },
            getTex = { clearcoatNormalTex },
        ),
        SlotSpec(
            name = "sheenColor",
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            allowCompactRgb565 = false,
            setId = { sheenColorId = it },
            setTex = { sheenColorTex = it },
            getTex = { sheenColorTex },
        ),
        SlotSpec(
            name = "sheenRoughness",
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            allowCompactRgb565 = false,
            setId = { sheenRoughnessId = it },
            setTex = { sheenRoughnessTex = it },
            getTex = { sheenRoughnessTex },
        ),
        SlotSpec(
            name = "anisotropy",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { anisotropyId = it },
            setTex = { anisotropyTex = it },
            getTex = { anisotropyTex },
        ),
        SlotSpec(
            name = "diffuseTransmission",
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.LINEAR_DATA,
            allowCompactRgb565 = false,
            setId = { diffuseTransmissionId = it },
            setTex = { diffuseTransmissionTex = it },
            getTex = { diffuseTransmissionTex },
        ),
        SlotSpec(
            name = "diffuseTransmissionColor",
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            allowCompactRgb565 = false,
            setId = { diffuseTransmissionColorId = it },
            setTex = { diffuseTransmissionColorTex = it },
            getTex = { diffuseTransmissionColorTex },
        ),
    )

    private suspend fun uploadSlotTexture(
        scope: CoroutineScope,
        fetcher: TextureFetcher,
        cache: GlesTextureCache,
        spec: SlotSpec,
    ): Pair<UUID, GlesTexture> {
        val id = UUID.randomUUID()
        assertTrue("Expected texture fetch request for ${spec.name}", fetcher.request(id, usage = spec.usage))
        scope.awaitIdle(timeoutMs = 10_000L, what = "decode ${spec.name}")
        cache.beginFrame()
        val tex = cache.get(
            id = id,
            colorSpace = spec.colorSpace,
            allowCompactRgb565 = spec.allowCompactRgb565,
            usage = spec.usage,
        )
        assertNotNull("Expected uploaded GLES texture for ${spec.name}", tex)
        return id to checkNotNull(tex)
    }

    @Test
    fun `rePeekResidentFaceTexturesOnEpochChange is a no-op when epoch has not changed`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val fetcher = TextureFetcher(http = stubHttp(), scope = scope, capability = { "https://sim.example/GetTexture" })
            val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = null, glOps = StubGlOps())
            val (_, uploaded) = uploadSlotTexture(scope, fetcher, cache, allSeventeenSlots.first())

            val state = GlesFaceTextureScratch().apply {
                effectiveTexId = UUID.randomUUID() // not resident in cache
                glesTex = uploaded
            }
            var invalidated = 0
            val needsRebuild = rePeekResidentFaceTexturesOnEpochChange(
                currentEpoch = 7L,
                destroyEpochBeforeFace = 7L,
                tex = cache,
                state = state,
                onInvalidated = { invalidated++ },
            )
            assertFalse(needsRebuild)
            assertEquals(0, invalidated)
            assertSame(uploaded, state.glesTex)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `rePeekResidentFaceTexturesOnEpochChange invalidates whenever any of the 17 resident slots becomes null`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val fetcher = TextureFetcher(http = stubHttp(), scope = scope, capability = { "https://sim.example/GetTexture" })
            val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = null, glOps = StubGlOps())
            val residentBySlot = allSeventeenSlots.map { spec ->
                spec to uploadSlotTexture(scope, fetcher, cache, spec)
            }

            // First confirm that when all 17 slots remain resident across an epoch change, no invalidation occurs.
            val allResidentState = GlesFaceTextureScratch()
            for ((spec, pair) in residentBySlot) {
                spec.setId(allResidentState, pair.first)
                spec.setTex(allResidentState, pair.second)
            }
            var invalidated = 0
            val allPresentResult = rePeekResidentFaceTexturesOnEpochChange(
                currentEpoch = 2L,
                destroyEpochBeforeFace = 1L,
                tex = cache,
                state = allResidentState,
                onInvalidated = { invalidated++ },
            )
            assertFalse("Expected no invalidation when all 17 textures remain resident", allPresentResult)
            assertEquals(0, invalidated)
            for ((spec, pair) in residentBySlot) {
                assertSame("Expected ${spec.name} to remain resident", pair.second, spec.getTex(allResidentState))
            }

            // Next verify each of the 17 slots individually: if its previously resident texture disappears
            // across an epoch change, the helper clears that slot, invokes onInvalidated, and returns true.
            for ((evictedSpec, _) in residentBySlot) {
                val state = GlesFaceTextureScratch()
                for ((spec, pair) in residentBySlot) {
                    val id = if (spec === evictedSpec) UUID.randomUUID() else pair.first
                    spec.setId(state, id)
                    spec.setTex(state, pair.second)
                }
                var slotInvalidations = 0
                val result = rePeekResidentFaceTexturesOnEpochChange(
                    currentEpoch = 3L,
                    destroyEpochBeforeFace = 2L,
                    tex = cache,
                    state = state,
                    onInvalidated = { slotInvalidations++ },
                )
                assertTrue("Expected cache invalidation when ${evictedSpec.name} became null", result)
                assertEquals("Expected single invalidation callback for ${evictedSpec.name}", 1, slotInvalidations)
                assertNull("Expected evicted slot ${evictedSpec.name} to be cleared to null", evictedSpec.getTex(state))
                for ((spec, pair) in residentBySlot) {
                    if (spec !== evictedSpec) {
                        assertSame(
                            "Expected non-evicted slot ${spec.name} to remain resident while testing ${evictedSpec.name}",
                            pair.second,
                            spec.getTex(state),
                        )
                    }
                }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `rePeekResidentFaceTexturesOnEpochChange preserves aliased texture sharing and invisible diffuse handling`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val fetcher = TextureFetcher(http = stubHttp(), scope = scope, capability = { "https://sim.example/GetTexture" })
            val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = null, glOps = StubGlOps())
            val (specId, specTex) = uploadSlotTexture(scope, fetcher, cache, allSeventeenSlots.first { it.name == "specular" })
            val (transId, transTex) = uploadSlotTexture(scope, fetcher, cache, allSeventeenSlots.first { it.name == "transmission" })
            val (ccId, ccTex) = uploadSlotTexture(scope, fetcher, cache, allSeventeenSlots.first { it.name == "clearcoat" })
            val (sheenId, sheenTex) = uploadSlotTexture(scope, fetcher, cache, allSeventeenSlots.first { it.name == "sheenColor" })
            val (dtColorId, dtColorTex) =
                uploadSlotTexture(scope, fetcher, cache, allSeventeenSlots.first { it.name == "diffuseTransmissionColor" })

            val state = GlesFaceTextureScratch().apply {
                isInvisibleTex = true
                effectiveTexId = UUID.randomUUID()
                glesTex = null
                specularId = specId
                specularColorId = specId
                specularTex = specTex
                specularColorTex = specTex
                transmissionId = transId
                thicknessId = transId
                transmissionTex = transTex
                thicknessTex = transTex
                clearcoatId = ccId
                clearcoatRoughnessId = ccId
                clearcoatTex = ccTex
                clearcoatRoughnessTex = ccTex
                sheenColorId = sheenId
                sheenRoughnessId = sheenId
                sheenColorTex = sheenTex
                sheenRoughnessTex = sheenTex
                diffuseTransmissionColorId = dtColorId
                diffuseTransmissionId = dtColorId
                diffuseTransmissionColorTex = dtColorTex
                diffuseTransmissionTex = dtColorTex
            }

            var invalidated = 0
            val result = rePeekResidentFaceTexturesOnEpochChange(
                currentEpoch = 10L,
                destroyEpochBeforeFace = 9L,
                tex = cache,
                state = state,
                onInvalidated = { invalidated++ },
            )
            assertFalse(result)
            assertEquals(0, invalidated)
            assertNull(state.glesTex)
            assertSame(specTex, state.specularColorTex)
            assertSame(transTex, state.thicknessTex)
            assertSame(ccTex, state.clearcoatRoughnessTex)
            assertSame(sheenTex, state.sheenRoughnessTex)
            assertSame(dtColorTex, state.diffuseTransmissionTex)
        } finally {
            scope.cancel()
        }
    }

    private fun dummyTextureData(): TextureData = TextureData(
        width = 2,
        height = 2,
        hasAlpha = true,
        levels = listOf(ByteArray(2 * 2 * 4)),
    )

    private fun createSplitSpecularFixture(): Triple<GlesSplitSpecularCache, SplitSpecularKey, GlesSplitSpecularCache.Entry> {
        val nextGlId = AtomicInteger(900)
        val cache = GlesSplitSpecularCache(
            uploadTexture = { packed, useSrgb ->
                GlesSplitSpecularCache.Entry(
                    glId = nextGlId.getAndIncrement(),
                    isTopDown = false,
                    isSrgb = useSrgb,
                    outputTransform = packed.outputTransform,
                    gpuBytes = 64L,
                )
            },
            deleteGlTexture = {},
        )
        val key = SplitSpecularKey(
            specularTextureId = UUID.randomUUID(),
            specularTextureTransform = TextureTransform(),
            specularColorTextureId = UUID.randomUUID(),
            specularColorTextureTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val entry = checkNotNull(
            cache.getOrUpload(
                key = key,
                packed = PackedSpecularResult(dummyTextureData(), false, TextureTransform(), 64L),
                useSrgbInternalFormat = true,
            ),
        )
        return Triple(cache, key, entry)
    }

    private fun createSplitTransThickFixture(): Triple<
        GlesSplitTransmissionThicknessCache,
        SplitTransmissionThicknessKey,
        GlesSplitTransmissionThicknessCache.Entry,
        > {
        val nextGlId = AtomicInteger(920)
        val cache = GlesSplitTransmissionThicknessCache(
            uploadTexture = { packed ->
                GlesSplitTransmissionThicknessCache.Entry(
                    glId = nextGlId.getAndIncrement(),
                    isTopDown = false,
                    outputTransform = packed.outputTransform,
                    gpuBytes = 64L,
                )
            },
            deleteGlTexture = {},
        )
        val key = SplitTransmissionThicknessKey(
            transmissionTextureId = UUID.randomUUID(),
            transmissionTransform = TextureTransform(),
            thicknessTextureId = UUID.randomUUID(),
            thicknessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val entry = checkNotNull(
            cache.getOrUpload(
                key = key,
                packed = PackedTransmissionThicknessResult(dummyTextureData(), false, TextureTransform(), 64L),
            ),
        )
        return Triple(cache, key, entry)
    }

    private fun createSplitClearcoatFixture(): Triple<
        GlesSplitClearcoatCache,
        SplitClearcoatKey,
        GlesSplitClearcoatCache.Entry,
        > {
        val nextGlId = AtomicInteger(940)
        val cache = GlesSplitClearcoatCache(
            uploadTexture = { packed ->
                GlesSplitClearcoatCache.Entry(
                    glId = nextGlId.getAndIncrement(),
                    isTopDown = false,
                    outputTransform = packed.outputTransform,
                    gpuBytes = 64L,
                )
            },
            deleteGlTexture = {},
        )
        val key = SplitClearcoatKey(
            clearcoatTextureId = UUID.randomUUID(),
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = UUID.randomUUID(),
            clearcoatRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val entry = checkNotNull(
            cache.getOrUpload(
                key = key,
                packed = PackedClearcoatResult(dummyTextureData(), false, TextureTransform(), 64L),
            ),
        )
        return Triple(cache, key, entry)
    }

    private fun createSplitSheenFixture(): Triple<GlesSplitSheenCache, SplitSheenKey, GlesSplitSheenCache.Entry> {
        val nextGlId = AtomicInteger(960)
        val cache = GlesSplitSheenCache(
            uploadTexture = { packed, useSrgb ->
                GlesSplitSheenCache.Entry(
                    glId = nextGlId.getAndIncrement(),
                    isTopDown = false,
                    isSrgb = useSrgb,
                    outputTransform = packed.outputTransform,
                    gpuBytes = 64L,
                )
            },
            deleteGlTexture = {},
        )
        val key = SplitSheenKey(
            sheenColorTextureId = UUID.randomUUID(),
            sheenColorTransform = TextureTransform(),
            sheenRoughnessTextureId = UUID.randomUUID(),
            sheenRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val entry = checkNotNull(
            cache.getOrUpload(
                key = key,
                packed = PackedSheenResult(dummyTextureData(), false, TextureTransform(), 64L),
                useSrgbInternalFormat = true,
            ),
        )
        return Triple(cache, key, entry)
    }

    private fun createDiffuseTransmissionFixture(): Triple<
        GlesDiffuseTransmissionCache,
        DiffuseTransmissionPackKey,
        GlesDiffuseTransmissionCache.Entry,
        > {
        val nextGlId = AtomicInteger(980)
        val cache = GlesDiffuseTransmissionCache(
            uploadTexture = { packed, useSrgb ->
                GlesDiffuseTransmissionCache.Entry(
                    glId = nextGlId.getAndIncrement(),
                    isTopDown = false,
                    isSrgb = useSrgb,
                    outputTransform = packed.outputTransform,
                    gpuBytes = 64L,
                )
            },
            deleteGlTexture = {},
        )
        val key = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = UUID.randomUUID(),
            diffuseTransmissionColorTransform = TextureTransform(),
            diffuseTransmissionTextureId = UUID.randomUUID(),
            diffuseTransmissionTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val entry = checkNotNull(
            cache.getOrUpload(
                key = key,
                packed = PackedDiffuseTransmissionResult(dummyTextureData(), false, TextureTransform(), 64L),
                useSrgbInternalFormat = true,
            ),
        )
        return Triple(cache, key, entry)
    }

    @Test
    fun `rePeekResidentFaceTexturesOnEpochChange invalidates whenever any of the 5 split PBR entries is evicted`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val fetcher = TextureFetcher(http = stubHttp(), scope = scope, capability = { "https://sim.example/GetTexture" })
            val texCache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = null, glOps = StubGlOps())
            val (specCache, specKey, specEntry) = createSplitSpecularFixture()
            val (transCache, transKey, transEntry) = createSplitTransThickFixture()
            val (ccCache, ccKey, ccEntry) = createSplitClearcoatFixture()
            val (sheenCache, sheenKey, sheenEntry) = createSplitSheenFixture()
            val (dtCache, dtKey, dtEntry) = createDiffuseTransmissionFixture()

            fun populatedState(): GlesFaceTextureScratch = GlesFaceTextureScratch().apply {
                splitSpecKey = specKey
                splitSpecEntry = specEntry
                splitTransThickKey = transKey
                splitTransThickEntry = transEntry
                splitClearcoatKey = ccKey
                splitClearcoatEntry = ccEntry
                splitSheenKey = sheenKey
                splitSheenEntry = sheenEntry
                diffuseTransmissionPackKey = dtKey
                diffuseTransmissionPackEntry = dtEntry
            }

            // When all 5 split PBR entries remain resident across an epoch change, no invalidation occurs.
            val residentState = populatedState()
            var residentInvalidations = 0
            val residentNeedsRebuild = rePeekResidentFaceTexturesOnEpochChange(
                currentEpoch = 2L,
                destroyEpochBeforeFace = 1L,
                tex = texCache,
                state = residentState,
                splitSpecularGpuCache = specCache,
                splitTransmissionThicknessGpuCache = transCache,
                splitClearcoatGpuCache = ccCache,
                splitSheenGpuCache = sheenCache,
                diffuseTransmissionGpuCache = dtCache,
                onInvalidated = { residentInvalidations++ },
            )
            assertFalse(residentNeedsRebuild)
            assertEquals(0, residentInvalidations)
            assertSame(specEntry, residentState.splitSpecEntry)
            assertSame(transEntry, residentState.splitTransThickEntry)
            assertSame(ccEntry, residentState.splitClearcoatEntry)
            assertSame(sheenEntry, residentState.splitSheenEntry)
            assertSame(dtEntry, residentState.diffuseTransmissionPackEntry)

            // Evict each split PBR cache individually and confirm epoch re-peek clears only that entry,
            // invokes onInvalidated, and returns true.
            val evictChecks = listOf<Pair<String, () -> Unit>>(
                "splitSpecular" to {
                    val (evictSpecCache, evictSpecKey, evictSpecEntry) = createSplitSpecularFixture()
                    val state = populatedState().apply {
                        splitSpecKey = evictSpecKey
                        splitSpecEntry = evictSpecEntry
                    }
                    assertEquals(1, evictSpecCache.evictBySourceTextureId(evictSpecKey.specularTextureId))
                    var invalidations = 0
                    val result = rePeekResidentFaceTexturesOnEpochChange(
                        currentEpoch = 3L,
                        destroyEpochBeforeFace = 2L,
                        tex = texCache,
                        state = state,
                        splitSpecularGpuCache = evictSpecCache,
                        splitTransmissionThicknessGpuCache = transCache,
                        splitClearcoatGpuCache = ccCache,
                        splitSheenGpuCache = sheenCache,
                        diffuseTransmissionGpuCache = dtCache,
                        onInvalidated = { invalidations++ },
                    )
                    assertTrue(result)
                    assertEquals(1, invalidations)
                    assertNull(state.splitSpecEntry)
                    assertSame(transEntry, state.splitTransThickEntry)
                },
                "splitTransmissionThickness" to {
                    val (evictTransCache, evictTransKey, evictTransEntry) = createSplitTransThickFixture()
                    val state = populatedState().apply {
                        splitTransThickKey = evictTransKey
                        splitTransThickEntry = evictTransEntry
                    }
                    assertEquals(1, evictTransCache.evictBySourceTextureId(evictTransKey.transmissionTextureId))
                    var invalidations = 0
                    val result = rePeekResidentFaceTexturesOnEpochChange(
                        currentEpoch = 3L,
                        destroyEpochBeforeFace = 2L,
                        tex = texCache,
                        state = state,
                        splitSpecularGpuCache = specCache,
                        splitTransmissionThicknessGpuCache = evictTransCache,
                        splitClearcoatGpuCache = ccCache,
                        splitSheenGpuCache = sheenCache,
                        diffuseTransmissionGpuCache = dtCache,
                        onInvalidated = { invalidations++ },
                    )
                    assertTrue(result)
                    assertEquals(1, invalidations)
                    assertNull(state.splitTransThickEntry)
                    assertSame(specEntry, state.splitSpecEntry)
                },
                "splitClearcoat" to {
                    val (evictCcCache, evictCcKey, evictCcEntry) = createSplitClearcoatFixture()
                    val state = populatedState().apply {
                        splitClearcoatKey = evictCcKey
                        splitClearcoatEntry = evictCcEntry
                    }
                    assertEquals(1, evictCcCache.evictBySourceTextureId(evictCcKey.clearcoatTextureId))
                    var invalidations = 0
                    val result = rePeekResidentFaceTexturesOnEpochChange(
                        currentEpoch = 3L,
                        destroyEpochBeforeFace = 2L,
                        tex = texCache,
                        state = state,
                        splitSpecularGpuCache = specCache,
                        splitTransmissionThicknessGpuCache = transCache,
                        splitClearcoatGpuCache = evictCcCache,
                        splitSheenGpuCache = sheenCache,
                        diffuseTransmissionGpuCache = dtCache,
                        onInvalidated = { invalidations++ },
                    )
                    assertTrue(result)
                    assertEquals(1, invalidations)
                    assertNull(state.splitClearcoatEntry)
                    assertSame(specEntry, state.splitSpecEntry)
                },
                "splitSheen" to {
                    val (evictSheenCache, evictSheenKey, evictSheenEntry) = createSplitSheenFixture()
                    val state = populatedState().apply {
                        splitSheenKey = evictSheenKey
                        splitSheenEntry = evictSheenEntry
                    }
                    assertEquals(1, evictSheenCache.evictBySourceTextureId(evictSheenKey.sheenColorTextureId))
                    var invalidations = 0
                    val result = rePeekResidentFaceTexturesOnEpochChange(
                        currentEpoch = 3L,
                        destroyEpochBeforeFace = 2L,
                        tex = texCache,
                        state = state,
                        splitSpecularGpuCache = specCache,
                        splitTransmissionThicknessGpuCache = transCache,
                        splitClearcoatGpuCache = ccCache,
                        splitSheenGpuCache = evictSheenCache,
                        diffuseTransmissionGpuCache = dtCache,
                        onInvalidated = { invalidations++ },
                    )
                    assertTrue(result)
                    assertEquals(1, invalidations)
                    assertNull(state.splitSheenEntry)
                    assertSame(specEntry, state.splitSpecEntry)
                },
                "diffuseTransmission" to {
                    val (evictDtCache, evictDtKey, evictDtEntry) = createDiffuseTransmissionFixture()
                    val state = populatedState().apply {
                        diffuseTransmissionPackKey = evictDtKey
                        diffuseTransmissionPackEntry = evictDtEntry
                    }
                    assertEquals(1, evictDtCache.evictBySourceTextureId(evictDtKey.diffuseTransmissionColorTextureId))
                    var invalidations = 0
                    val result = rePeekResidentFaceTexturesOnEpochChange(
                        currentEpoch = 3L,
                        destroyEpochBeforeFace = 2L,
                        tex = texCache,
                        state = state,
                        splitSpecularGpuCache = specCache,
                        splitTransmissionThicknessGpuCache = transCache,
                        splitClearcoatGpuCache = ccCache,
                        splitSheenGpuCache = sheenCache,
                        diffuseTransmissionGpuCache = evictDtCache,
                        onInvalidated = { invalidations++ },
                    )
                    assertTrue(result)
                    assertEquals(1, invalidations)
                    assertNull(state.diffuseTransmissionPackEntry)
                    assertSame(specEntry, state.splitSpecEntry)
                },
            )
            for ((_, check) in evictChecks) {
                check()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `auxiliary texture eviction increments textureDestroyEpoch and triggers split PBR epoch re-peek`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val fetcher = TextureFetcher(http = stubHttp(), scope = scope, capability = { "https://sim.example/GetTexture" })
            val texCache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = null, glOps = StubGlOps())
            val retainedCache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
            var textureDestroyEpoch = 4L

            val (specCache, specKey, specEntry) = createSplitSpecularFixture()
            specCache.onBeforeDestroyTexture = { oldGlId ->
                handleGlesAuxiliaryTextureBeforeDestroy(
                    oldGlId = oldGlId,
                    whiteTextureId = 1,
                    retainedDrawCache = retainedCache,
                    isBuildingDrawItems = false,
                    scratchDrawItems = mutableListOf(),
                    isRebuildingObjectDrawItems = false,
                    scratchObjectDrawItems = mutableListOf(),
                    onIncrementDestroyEpoch = { textureDestroyEpoch++ },
                )
            }

            val destroyEpochBeforeFace = textureDestroyEpoch
            val state = GlesFaceTextureScratch().apply {
                splitSpecKey = specKey
                splitSpecEntry = specEntry
            }

            assertEquals(1, specCache.evictBySourceTextureId(specKey.specularTextureId))
            assertEquals(destroyEpochBeforeFace + 1L, textureDestroyEpoch)

            var invalidations = 0
            val needsRebuild = rePeekResidentFaceTexturesOnEpochChange(
                currentEpoch = textureDestroyEpoch,
                destroyEpochBeforeFace = destroyEpochBeforeFace,
                tex = texCache,
                state = state,
                splitSpecularGpuCache = specCache,
                onInvalidated = { invalidations++ },
            )
            assertTrue("Expected epoch bump from auxiliary eviction to trigger rebuild", needsRebuild)
            assertEquals(1, invalidations)
            assertNull("Expected evicted split specular entry to be cleared", state.splitSpecEntry)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `live split PBR resolution drops evicted handles instead of falling back to stale scratch entries`() {
        val (specCache, specKey, specEntry) = createSplitSpecularFixture()
        val (transCache, transKey, transEntry) = createSplitTransThickFixture()
        val (ccCache, ccKey, ccEntry) = createSplitClearcoatFixture()
        val (sheenCache, sheenKey, sheenEntry) = createSplitSheenFixture()
        val (dtCache, dtKey, dtEntry) = createDiffuseTransmissionFixture()

        val state = GlesFaceTextureScratch().apply {
            splitSpecKey = specKey
            splitSpecEntry = specEntry
            splitTransThickKey = transKey
            splitTransThickEntry = transEntry
            splitClearcoatKey = ccKey
            splitClearcoatEntry = ccEntry
            splitSheenKey = sheenKey
            splitSheenEntry = sheenEntry
            diffuseTransmissionPackKey = dtKey
            diffuseTransmissionPackEntry = dtEntry
        }

        // While resident, live resolvers return the cached entries.
        assertSame(specEntry, resolveLiveSplitSpecularEntry(state, specCache))
        assertSame(transEntry, resolveLiveSplitTransmissionThicknessEntry(state, transCache))
        assertSame(ccEntry, resolveLiveSplitClearcoatEntry(state, ccCache))
        assertSame(sheenEntry, resolveLiveSplitSheenEntry(state, sheenCache))
        assertSame(dtEntry, resolveLiveDiffuseTransmissionEntry(state, dtCache))

        // Evict all five entries while leaving stale state.split*Entry references intact.
        assertEquals(1, specCache.evictBySourceTextureId(specKey.specularTextureId))
        assertEquals(1, transCache.evictBySourceTextureId(transKey.transmissionTextureId))
        assertEquals(1, ccCache.evictBySourceTextureId(ccKey.clearcoatTextureId))
        assertEquals(1, sheenCache.evictBySourceTextureId(sheenKey.sheenColorTextureId))
        assertEquals(1, dtCache.evictBySourceTextureId(dtKey.diffuseTransmissionColorTextureId))

        val liveSpec = resolveLiveSplitSpecularEntry(state, specCache)
        val liveTrans = resolveLiveSplitTransmissionThicknessEntry(state, transCache)
        val liveCc = resolveLiveSplitClearcoatEntry(state, ccCache)
        val liveSheen = resolveLiveSplitSheenEntry(state, sheenCache)
        val liveDt = resolveLiveDiffuseTransmissionEntry(state, dtCache)

        assertNull("Evicted split specular entry must not resurrect stale handle", liveSpec)
        assertNull("Evicted split transmission/thickness entry must not resurrect stale handle", liveTrans)
        assertNull("Evicted split clearcoat entry must not resurrect stale handle", liveCc)
        assertNull("Evicted split sheen entry must not resurrect stale handle", liveSheen)
        assertNull("Evicted diffuse transmission entry must not resurrect stale handle", liveDt)

        // Progressive resolvers safely fall back to null (glId = 0) or resident individual maps.
        val specSel = resolveProgressiveSpecular(
            mode = SpecularChannelMode.SPLIT,
            specularTexture = null,
            specularTransform = TextureTransform(),
            specularColorTexture = null,
            specularColorTransform = TextureTransform(),
            packedTexture = liveSpec?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
            packedTransform = liveSpec?.outputTransform,
        )
        assertNull(specSel.texture)

        val transSel = resolveProgressiveTransmissionThickness(
            transmissionTextureId = transKey.transmissionTextureId,
            transmissionTransform = TextureTransform(),
            thicknessTextureId = transKey.thicknessTextureId,
            thicknessTransform = TextureTransform(),
            transmissionTexture = null,
            thicknessTexture = null,
            packedTexture = liveTrans?.let { GlesTransmissionThicknessBinding(it.glId, it.isTopDown) },
            packedTransform = liveTrans?.outputTransform,
        )
        assertNull(transSel.texture)

        val ccSel = resolveProgressiveClearcoat(
            clearcoatTextureId = ccKey.clearcoatTextureId,
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = ccKey.clearcoatRoughnessTextureId,
            clearcoatRoughnessTransform = TextureTransform(),
            clearcoatTexture = null,
            clearcoatRoughnessTexture = null,
            packedTexture = liveCc?.let { GlesSpecularBinding(it.glId, it.isTopDown, false) },
            packedTransform = liveCc?.outputTransform,
        )
        assertNull(ccSel.texture)

        val sheenSel = resolveProgressiveSheen(
            sheenColorTextureId = sheenKey.sheenColorTextureId,
            sheenColorTransform = TextureTransform(),
            sheenRoughnessTextureId = sheenKey.sheenRoughnessTextureId,
            sheenRoughnessTransform = TextureTransform(),
            sheenColorTexture = null,
            sheenRoughnessTexture = null,
            packedTexture = liveSheen?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
            packedTransform = liveSheen?.outputTransform,
        )
        assertNull(sheenSel.texture)

        val dtSel = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = dtKey.diffuseTransmissionTextureId,
            diffuseTransmissionTransform = TextureTransform(),
            diffuseTransmissionTexture = null,
            diffuseTransmissionColorId = dtKey.diffuseTransmissionColorTextureId,
            diffuseTransmissionColorTransform = TextureTransform(),
            diffuseTransmissionColorTexture = null,
            packedTexture = liveDt?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
            packedTransform = liveDt?.outputTransform,
        )
        assertNull(dtSel.texture)
    }
}

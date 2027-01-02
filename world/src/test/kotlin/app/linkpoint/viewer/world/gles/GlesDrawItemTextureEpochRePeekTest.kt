package app.linkpoint.viewer.world.gles

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.world.shared.TextureColorSpace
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
}

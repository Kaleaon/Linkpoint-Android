package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.ResolvedAlphaKind
import app.linkpoint.core.scene.TextureEntry
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyMaterialAndAlphaResolverTest {

    // ---- TextureEntry trailing 16-byte legacy materialId round-trip ----

    @Test
    fun `TextureEntry parse and serialize round-trip default and per-face legacy materialId hashes`() {
        val defaultMat = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val face1Mat = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val face3Mat = UUID.fromString("99999999-8888-7777-6666-555555555555")
        val texId = UUID.fromString("12345678-1234-5678-9abc-def012345678")

        val defFace = FaceAppearance(
            textureId = texId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0.1f,
            materialId = defaultMat,
        )
        val face1 = defFace.copy(materialId = face1Mat)
        val face3 = defFace.copy(materialId = face3Mat)
        val face5 = defFace.copy(materialId = face1Mat) // shares bitfield bucket with face 1

        val original = TextureEntry(defFace, mapOf(1 to face1, 3 to face3, 5 to face5))
        val encoded = original.serialize()
        val parsed = TextureEntry.parse(encoded)!!

        assertEquals(defaultMat, parsed.default.materialId)
        assertEquals(defaultMat, parsed.face(0).materialId)
        assertEquals(face1Mat, parsed.face(1).materialId)
        assertEquals(face3Mat, parsed.face(3).materialId)
        assertEquals(face1Mat, parsed.face(5).materialId)
        assertEquals(defaultMat, parsed.face(7).materialId)
    }

    @Test
    fun `TextureEntry parse stays backward compatible when trailing materialId section is omitted`() {
        val texId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val defFace = FaceAppearance(
            textureId = texId,
            color = floatArrayOf(0.8f, 0.6f, 0.4f, 1f),
            repeatU = 2f,
            repeatV = 3f,
            glow = 0f,
            materialId = FaceAppearance.NULL_ID,
        )
        val te = TextureEntry(defFace, emptyMap())
        val bytesWithoutMaterialSection = te.serialize()
        val parsed = TextureEntry.parse(bytesWithoutMaterialSection)!!

        assertEquals(texId, parsed.default.textureId)
        assertEquals(FaceAppearance.NULL_ID, parsed.default.materialId)
        assertEquals(FaceAppearance.NULL_ID, parsed.face(0).materialId)
    }

    // ---- LegacyMaterialCodec ----

    private fun buildZippedRenderMaterialsXml(entries: List<Pair<UUID, Map<String, Any>>>): ByteArray {
        val llsdEntries = entries.map { (id, mat) ->
            mapOf("ID" to LegacyMaterialCodec.uuidToBytes(id), "Material" to mat)
        }
        val zipped = LegacyMaterialCodec.zlibCompress(LlsdBinary.encode(llsdEntries))
        return Llsd.toXml(mapOf("Zipped" to zipped)).toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `LegacyMaterialCodec decodes all DiffuseAlphaMode values and AlphaMaskCutoff from Zipped LLSD XML`() {
        val idNone = UUID.fromString("00000001-0000-0000-0000-000000000001")
        val idBlend = UUID.fromString("00000002-0000-0000-0000-000000000002")
        val idMask = UUID.fromString("00000003-0000-0000-0000-000000000003")
        val idEmissive = UUID.fromString("00000004-0000-0000-0000-000000000004")

        val payload = buildZippedRenderMaterialsXml(
            listOf(
                idNone to mapOf("DiffuseAlphaMode" to 0, "AlphaMaskCutoff" to 0),
                idBlend to mapOf("DiffuseAlphaMode" to 1, "AlphaMaskCutoff" to 128),
                idMask to mapOf("DiffuseAlphaMode" to 2, "AlphaMaskCutoff" to 102),
                idEmissive to mapOf("DiffuseAlphaMode" to 3, "AlphaMaskCutoff" to 255),
            ),
        )
        val decoded = LegacyMaterialCodec.decodeResponse(payload)
        assertEquals(4, decoded.size)

        assertEquals(LegacyAlphaMode.NONE, decoded[idNone]!!.diffuseAlphaMode)
        assertEquals(0, decoded[idNone]!!.alphaMaskCutoff)
        assertEquals(0f, decoded[idNone]!!.normalizedAlphaCutoff, 1e-6f)

        assertEquals(LegacyAlphaMode.BLEND, decoded[idBlend]!!.diffuseAlphaMode)
        assertEquals(128, decoded[idBlend]!!.alphaMaskCutoff)

        assertEquals(LegacyAlphaMode.MASK, decoded[idMask]!!.diffuseAlphaMode)
        assertEquals(102, decoded[idMask]!!.alphaMaskCutoff)
        assertEquals(102f / 255f, decoded[idMask]!!.normalizedAlphaCutoff, 1e-6f)

        assertEquals(LegacyAlphaMode.EMISSIVE, decoded[idEmissive]!!.diffuseAlphaMode)
        assertEquals(255, decoded[idEmissive]!!.alphaMaskCutoff)
        assertEquals(1f, decoded[idEmissive]!!.normalizedAlphaCutoff, 1e-6f)
    }

    @Test
    fun `LegacyMaterialCodec encodes RenderMaterials POST request with Zipped binary UUIDs`() {
        val id1 = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val id2 = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val body = LegacyMaterialCodec.encodeRequest(listOf(id1, id2))
        val parsedRoot = Llsd.parseXml(body) as Map<*, *>
        val zipped = parsedRoot["Zipped"] as ByteArray
        val unzipped = LlsdBinary.parse(LegacyMaterialCodec.zlibDecompress(zipped)).value as List<*>
        assertEquals(2, unzipped.size)
        assertEquals(id1, LegacyMaterialCodec.bytesToUuid(unzipped[0] as ByteArray))
        assertEquals(id2, LegacyMaterialCodec.bytesToUuid(unzipped[1] as ByteArray))
    }

    // ---- LegacyMaterialFetcher ----

    @Test
    fun `LegacyMaterialFetcher deduplicates in-flight requests, batches, and bounds cache size`() = runBlocking {
        val id1 = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val id2 = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val id3 = UUID.fromString("10000000-0000-0000-0000-000000000003")
        val postCalls = AtomicInteger(0)

        val http = FakeHttp { _, reqBody ->
            postCalls.incrementAndGet()
            val root = Llsd.parseXml(reqBody) as Map<*, *>
            val zipped = root["Zipped"] as ByteArray
            val ids = (LlsdBinary.parse(LegacyMaterialCodec.zlibDecompress(zipped)).value as List<*>)
                .mapNotNull { LegacyMaterialCodec.bytesToUuid(it as ByteArray) }
            val respEntries = ids.map { id ->
                id to mapOf("DiffuseAlphaMode" to 2, "AlphaMaskCutoff" to 64)
            }
            HttpResponse(200, buildZippedRenderMaterialsXml(respEntries))
        }

        val fetcher = LegacyMaterialFetcher(
            http = http,
            scope = CoroutineScope(Dispatchers.Default),
            capability = { "https://sim.example/cap/render_materials" },
            maxEntries = 2,
            batchDelayMs = 15L,
        )

        // Request id1 twice and id2 once within the same batch window -> single deduplicated POST.
        fetcher.request(id1)
        fetcher.request(id1)
        fetcher.request(id2)

        repeat(40) {
            if (fetcher.peek(id1) != null && fetcher.peek(id2) != null) return@repeat
            delay(10L)
        }
        assertEquals(1, postCalls.get())
        assertEquals(LegacyMaterial(LegacyAlphaMode.MASK, 64), fetcher.peek(id1))
        assertEquals(LegacyMaterial(LegacyAlphaMode.MASK, 64), fetcher.peek(id2))
        assertEquals(2, fetcher.cachedCount)

        // Requesting a 3rd entry evicts the least-recently-used entry to honor maxEntries = 2.
        fetcher.request(id3)
        repeat(40) {
            if (fetcher.peek(id3) != null) return@repeat
            delay(10L)
        }
        assertNotNull(fetcher.peek(id3))
        assertEquals(2, fetcher.cachedCount)
    }

    @Test
    fun `LegacyMaterialFetcher ignores requests when capability is null`() {
        val calls = AtomicInteger(0)
        val http = FakeHttp { _, _ ->
            calls.incrementAndGet()
            HttpResponse(200, ByteArray(0))
        }
        val fetcher = LegacyMaterialFetcher(http, CoroutineScope(Dispatchers.Default), { null })
        val id = UUID.randomUUID()
        fetcher.request(id)
        assertNull(fetcher.peek(id))
        assertFalse(fetcher.isPending(id))
        assertEquals(0, calls.get())
    }

    // ---- AlphaResolver ----

    @Test
    fun `AlphaResolver enforces strict precedence PBR over Legacy over BoM fallback`() {
        // PBR OPAQUE wins over legacy MASK and BoM alpha texture.
        val pbrOpaqueOverLegacyMask = AlphaResolver.resolve(
            isBom = true,
            faceAlpha = 0.5f,
            textureHasAlpha = true,
            textureFullyTransparent = true,
            pbrAlphaMode = AlphaMode.OPAQUE,
            pbrAlphaCutoff = 0.5f,
            legacyAlphaMode = LegacyAlphaMode.MASK,
            legacyAlphaCutoff = 0.7f,
        )
        assertEquals(ResolvedAlphaKind.OPAQUE, pbrOpaqueOverLegacyMask.kind)
        assertEquals(0f, pbrOpaqueOverLegacyMask.alphaCutoff, 1e-6f)

        // PBR MASK wins over legacy BLEND with exact pbrAlphaCutoff.
        val pbrMaskOverLegacyBlend = AlphaResolver.resolve(
            isBom = true,
            textureHasAlpha = true,
            pbrAlphaMode = AlphaMode.MASK,
            pbrAlphaCutoff = 0.33f,
            legacyAlphaMode = LegacyAlphaMode.BLEND,
            legacyAlphaCutoff = 0.8f,
        )
        assertEquals(ResolvedAlphaKind.MASK, pbrMaskOverLegacyBlend.kind)
        assertEquals(0.33f, pbrMaskOverLegacyBlend.alphaCutoff, 1e-6f)

        // PBR BLEND wins over legacy NONE.
        val pbrBlendOverLegacyNone = AlphaResolver.resolve(
            isBom = true,
            textureHasAlpha = true,
            pbrAlphaMode = AlphaMode.BLEND,
            legacyAlphaMode = LegacyAlphaMode.NONE,
        )
        assertEquals(ResolvedAlphaKind.BLEND, pbrBlendOverLegacyNone.kind)

        // Legacy MASK wins over BoM fallback with exact decoded cutoff / 255.
        val legacyMaskOnBom = AlphaResolver.resolve(
            isBom = true,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            pbrAlphaMode = null,
            legacyAlphaMode = LegacyAlphaMode.MASK,
            legacyAlphaCutoff = 128f / 255f,
        )
        assertEquals(ResolvedAlphaKind.MASK, legacyMaskOnBom.kind)
        assertEquals(128f / 255f, legacyMaskOnBom.alphaCutoff, 1e-6f)

        // Legacy NONE and EMISSIVE ignore texture alpha on both BoM and non-BoM faces.
        for (mode in listOf(LegacyAlphaMode.NONE, LegacyAlphaMode.EMISSIVE)) {
            for (isBom in listOf(false, true)) {
                val r = AlphaResolver.resolve(
                    isBom = isBom,
                    faceAlpha = 1f,
                    textureHasAlpha = true,
                    textureFullyTransparent = true,
                    pbrAlphaMode = null,
                    legacyAlphaMode = mode,
                )
                assertEquals("Expected OPAQUE for $mode (isBom=$isBom)", ResolvedAlphaKind.OPAQUE, r.kind)
            }
        }
    }

    @Test
    fun `AlphaResolver preserves clear-alpha BoM skin rule and blends partial-alpha BoM without forced mask`() {
        // Classic alpha wearable clears alpha to 0 while RGB still holds skin -> OPAQUE on BoM.
        for (legacyMode in listOf(null, LegacyAlphaMode.BLEND)) {
            val clearBom = AlphaResolver.resolve(
                isBom = true,
                faceAlpha = 1f,
                textureHasAlpha = true,
                textureFullyTransparent = true,
                pbrAlphaMode = null,
                legacyAlphaMode = legacyMode,
            )
            assertEquals("Clear-alpha BoM skin must stay OPAQUE for legacy=$legacyMode", ResolvedAlphaKind.OPAQUE, clearBom.kind)
        }

        // Feathered BoM eyelashes / sheer makeup (partial alpha, not fully transparent) -> BLEND, not MASK.
        for (legacyMode in listOf(null, LegacyAlphaMode.BLEND)) {
            val featheredBom = AlphaResolver.resolve(
                isBom = true,
                faceAlpha = 1f,
                textureHasAlpha = true,
                textureFullyTransparent = false,
                pbrAlphaMode = null,
                legacyAlphaMode = legacyMode,
            )
            assertEquals("Partial-alpha BoM must BLEND for legacy=$legacyMode", ResolvedAlphaKind.BLEND, featheredBom.kind)
            assertEquals(0f, featheredBom.alphaCutoff, 1e-6f)
        }

        // Non-BoM fully transparent texture still hides when no PBR OPAQUE or Legacy NONE/EMISSIVE overrides it.
        val hiddenPrim = AlphaResolver.resolve(
            isBom = false,
            faceAlpha = 1f,
            textureHasAlpha = true,
            textureFullyTransparent = true,
            pbrAlphaMode = null,
            legacyAlphaMode = null,
        )
        assertTrue(hiddenPrim.isHidden)
    }
}

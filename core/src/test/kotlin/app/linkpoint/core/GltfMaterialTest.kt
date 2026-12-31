package app.linkpoint.core

import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.PredictiveTextureUsage
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.WIRE_OVERRIDE_TEXTURE_SLOTS
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class GltfMaterialTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val baseUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val mrUuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    private fun gltf(materialsJson: String) = """{"asset":{"version":"2.0"},"materials":[$materialsJson],"textures":[{"source":0},{"source":1}],"images":[{"uri":"$baseUuid"},{"uri":"$mrUuid"}]}"""

    private fun envelope(dataJson: String, version: String = "1.1", type: String = "GLTF 2.0") = "{'version':'$version','type':'$type','data':'${dataJson.replace("'", "\\'")}'}".toByteArray(Charsets.UTF_8)

    @Test fun fullMaterialParses() {
        val json = gltf(
            """{"pbrMetallicRoughness":{"baseColorFactor":[0.5,0.25,0.125,1.0],"metallicFactor":0.2,"roughnessFactor":0.8,
            |"baseColorTexture":{"index":0,"extensions":{"KHR_texture_transform":{"offset":[0.1,0.2],"scale":[2.0,3.0],"rotation":0.5}}},
            |"metallicRoughnessTexture":{"index":1}},
            |"emissiveFactor":[0.1,0.2,0.3],"alphaMode":"MASK","alphaCutoff":0.25,"doubleSided":true}
            """.trimMargin(),
        )
        val m = GltfMaterial.parseGltf(json)
        assertArrayEquals(floatArrayOf(0.5f, 0.25f, 0.125f, 1f), m.baseColor, 0.001f)
        assertEquals(0.2f, m.metallicFactor, 0.001f)
        assertEquals(0.8f, m.roughnessFactor, 0.001f)
        assertArrayEquals(floatArrayOf(0.1f, 0.2f, 0.3f), m.emissive, 0.001f)
        assertEquals(AlphaMode.MASK, m.alphaMode)
        assertEquals(0.25f, m.alphaCutoff, 0.001f)
        assertTrue(m.doubleSided)
        assertEquals(baseUuid, m.textures[TextureSlot.BASE_COLOR])
        assertEquals(mrUuid, m.textures[TextureSlot.METALLIC_ROUGHNESS])
        val xf = m.transforms[TextureSlot.BASE_COLOR]!!
        assertEquals(0.1f, xf.offsetU, 0.001f)
        assertEquals(0.2f, xf.offsetV, 0.001f)
        assertEquals(2f, xf.scaleU, 0.001f)
        assertEquals(3f, xf.scaleV, 0.001f)
        assertEquals(0.5f, xf.rotation, 0.001f)
    }

    @Test fun emptyMaterialIsThePinnedDefault() {
        val m = GltfMaterial.parseGltf(gltf("{}"))
        assertArrayEquals(floatArrayOf(1f, 1f, 1f, 1f), m.baseColor, 0f)
        assertEquals(1f, m.metallicFactor, 0f)
        assertEquals(1f, m.roughnessFactor, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), m.emissive, 0f)
        assertEquals(AlphaMode.OPAQUE, m.alphaMode)
        assertEquals(0.5f, m.alphaCutoff, 0f)
        assertFalse(m.doubleSided)
        assertTrue(m.textures.isEmpty())
        assertEquals(0f, m.transforms[TextureSlot.BASE_COLOR]!!.offsetU, 0f)
        assertEquals(1f, m.transforms[TextureSlot.BASE_COLOR]!!.scaleU, 0f)
        assertEquals(1f, m.normalScale, 0f)
        assertEquals(0f, m.occlusionStrength, 0f)
        assertEquals(1f, m.emissiveStrength, 0f)
    }

    @Test fun materialScalarsParseAndClampWithDefaults() {
        val parsed = GltfMaterial.parseGltf(
            gltf(
                """{
                |"normalTexture":{"index":0,"scale":0.35},
                |"occlusionTexture":{"index":1,"strength":0.6},
                |"emissiveFactor":[0.5,0.25,0.1],
                |"extensions":{"KHR_materials_emissive_strength":{"emissiveStrength":4.5}}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(0.35f, parsed.normalScale, 0.001f)
        assertEquals(0.6f, parsed.occlusionStrength, 0.001f)
        assertEquals(4.5f, parsed.emissiveStrength, 0.001f)

        val resolved = ResolvedPbr.resolve(parsed, null)
        assertEquals(0.35f, resolved.normalScale, 0.001f)
        assertEquals(0.6f, resolved.occlusionStrength, 0.001f)
        assertEquals(4.5f, resolved.emissiveStrength, 0.001f)

        // Clamping: occlusionStrength clamps to [0, 1], emissiveStrength clamps to >= 0,
        // normalScale allows arbitrary finite values (including > 1 and 0).
        val clampedHigh = GltfMaterial.parseGltf(
            gltf(
                """{
                |"normalTexture":{"index":0,"scale":2.5},
                |"occlusionTexture":{"index":1,"strength":1.8},
                |"extensions":{"KHR_materials_emissive_strength":{"emissiveStrength":12.0}}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(2.5f, clampedHigh.normalScale, 0.001f)
        assertEquals(1f, clampedHigh.occlusionStrength, 0f)
        assertEquals(12f, clampedHigh.emissiveStrength, 0.001f)

        val clampedLow = GltfMaterial.parseGltf(
            gltf(
                """{
                |"normalTexture":{"index":0,"scale":0.0},
                |"occlusionTexture":{"index":1,"strength":-0.5},
                |"extensions":{"KHR_materials_emissive_strength":{"emissiveStrength":-3.0}}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(0f, clampedLow.normalScale, 0f)
        assertEquals(0f, clampedLow.occlusionStrength, 0f)
        assertEquals(0f, clampedLow.emissiveStrength, 0f)

        // Missing scalar sub-fields fall back to glTF 2.0 spec defaults (1f when the texture block is present).
        val missingScalars = GltfMaterial.parseGltf(
            gltf(
                """{
                |"normalTexture":{"index":0},
                |"occlusionTexture":{"index":1},
                |"extensions":{"KHR_materials_emissive_strength":{}}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(1f, missingScalars.normalScale, 0f)
        assertEquals(1f, missingScalars.occlusionStrength, 0f)
        assertEquals(1f, missingScalars.emissiveStrength, 0f)

        // Omitting occlusionTexture disables occlusion (0f) even when metallicRoughnessTexture is present.
        val mrWithoutOcclusion = GltfMaterial.parseGltf(
            gltf("""{"pbrMetallicRoughness":{"metallicRoughnessTexture":{"index":1}}}"""),
        )
        assertEquals(0f, mrWithoutOcclusion.occlusionStrength, 0f)

        // ResolvedPbr.resolve(null, null) defaults normalScale and emissiveStrength to 1f,
        // and occlusionStrength to 0f when no occlusionTexture is present.
        val defaultResolved = ResolvedPbr.resolve(null, null)
        assertEquals(1f, defaultResolved.normalScale, 0f)
        assertEquals(0f, defaultResolved.occlusionStrength, 0f)
        assertEquals(1f, defaultResolved.emissiveStrength, 0f)

        // Fingerprint changes whenever any of the three scalars changes.
        assertNotEquals(
            defaultResolved.fingerprint(),
            ResolvedPbr.resolve(GltfMaterial(normalScale = 0.5f), null).fingerprint(),
        )
        val occBase = ResolvedPbr.resolve(
            GltfMaterial(textures = mapOf(TextureSlot.OCCLUSION to mrUuid), occlusionStrength = 1.0f),
            null,
        )
        assertNotEquals(
            occBase.fingerprint(),
            ResolvedPbr.resolve(
                GltfMaterial(textures = mapOf(TextureSlot.OCCLUSION to mrUuid), occlusionStrength = 0.5f),
                null,
            ).fingerprint(),
        )
        assertNotEquals(
            defaultResolved.fingerprint(),
            ResolvedPbr.resolve(GltfMaterial(emissiveStrength = 2.0f), null).fingerprint(),
        )
    }

    @Test fun textureSlotOrdinalsPreserveWireCompatibility() {
        assertEquals(0, TextureSlot.BASE_COLOR.ordinal)
        assertEquals(1, TextureSlot.NORMAL.ordinal)
        assertEquals(2, TextureSlot.METALLIC_ROUGHNESS.ordinal)
        assertEquals(3, TextureSlot.EMISSIVE.ordinal)
        assertEquals(4, TextureSlot.OCCLUSION.ordinal)
    }

    @Test fun occlusionTextureNonOrmPackedSeparateStandaloneAndInvalid() {
        val occUuid = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")

        // 1. Non-ORM MR-only material (no occlusionTexture): slot is absent and strength is 0f.
        val nonOrm = GltfMaterial.parseGltf(
            gltf("""{"pbrMetallicRoughness":{"metallicRoughnessTexture":{"index":1}}}"""),
        )
        assertEquals(mrUuid, nonOrm.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertNull(nonOrm.textures[TextureSlot.OCCLUSION])
        assertEquals(0f, nonOrm.occlusionStrength, 0f)
        assertEquals(0f, ResolvedPbr.resolve(nonOrm, null).occlusionStrength, 0f)

        // 2. Packed ORM (occlusionTexture shares MR texture index): slot binds mrUuid, strength defaults to 1f.
        val packedOrm = GltfMaterial.parseGltf(
            gltf(
                """{
                |"pbrMetallicRoughness":{"metallicRoughnessTexture":{"index":1}},
                |"occlusionTexture":{"index":1}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(mrUuid, packedOrm.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(mrUuid, packedOrm.textures[TextureSlot.OCCLUSION])
        assertEquals(1f, packedOrm.occlusionStrength, 0f)

        // 3. Separate occlusionTexture with independent KHR_texture_transform.
        val separateJson = """{"asset":{"version":"2.0"},"materials":[{
            |"pbrMetallicRoughness":{"metallicRoughnessTexture":{"index":1}},
            |"occlusionTexture":{"index":2,"strength":0.75,"extensions":{"KHR_texture_transform":{"offset":[0.25,0.5],"scale":[2.0,4.0],"rotation":0.3}}}
            |}],"textures":[{"source":0},{"source":1},{"source":2}],"images":[{"uri":"$baseUuid"},{"uri":"$mrUuid"},{"uri":"$occUuid"}]}
        """.trimMargin()
        val separate = GltfMaterial.parseGltf(separateJson)
        assertEquals(mrUuid, separate.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(occUuid, separate.textures[TextureSlot.OCCLUSION])
        assertEquals(0.75f, separate.occlusionStrength, 0.001f)
        val occXf = separate.transforms[TextureSlot.OCCLUSION]!!
        assertEquals(0.25f, occXf.offsetU, 0.001f)
        assertEquals(0.5f, occXf.offsetV, 0.001f)
        assertEquals(2f, occXf.scaleU, 0.001f)
        assertEquals(4f, occXf.scaleV, 0.001f)
        assertEquals(0.3f, occXf.rotation, 0.001f)

        // 4. Standalone occlusionTexture without metallicRoughnessTexture.
        val standalone = GltfMaterial.parseGltf(
            gltf("""{"occlusionTexture":{"index":1,"strength":0.6}}"""),
        )
        assertNull(standalone.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(mrUuid, standalone.textures[TextureSlot.OCCLUSION])
        assertEquals(0.6f, standalone.occlusionStrength, 0.001f)

        // 5. Invalid non-UUID occlusionTexture URI leaves slot absent and strength 0f.
        val invalidUri = GltfMaterial.parseGltf(
            """{"materials":[{"occlusionTexture":{"index":0,"strength":0.9}}],"textures":[{"source":0}],"images":[{"uri":"not-a-uuid"}]}""",
        )
        assertNull(invalidUri.textures[TextureSlot.OCCLUSION])
        assertEquals(0f, invalidUri.occlusionStrength, 0f)
    }

    @Test fun resolvedPbrOverrideKeepsPackedOrmBoundButPreservesSeparateOcclusion() {
        val occUuid = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")
        val overrideMrUuid = UUID.fromString("cccccccc-dddd-eeee-ffff-111111111111")
        val overrideXf = app.linkpoint.core.scene.TextureTransform(0.1f, 0.2f, 3f, 4f, 0.25f)
        val overrideXfPatch = app.linkpoint.core.scene.TextureTransformOverride(
            offsetU = 0.1f,
            offsetV = 0.2f,
            scaleU = 3f,
            scaleV = 4f,
            rotation = 0.25f,
        )

        // Packed ORM base + MR-only 0x4175 override -> occlusion tracks overridden MR texture & transform.
        val packedBase = GltfMaterial(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrUuid,
                TextureSlot.OCCLUSION to mrUuid,
            ),
            occlusionStrength = 0.8f,
        )
        val mrOverride = app.linkpoint.core.scene.MaterialOverride(
            textures = listOf(null, null, overrideMrUuid),
            transforms = mapOf(TextureSlot.METALLIC_ROUGHNESS to overrideXfPatch),
        )
        val resolvedPacked = ResolvedPbr.resolve(packedBase, mrOverride)
        assertEquals(overrideMrUuid, resolvedPacked.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(overrideMrUuid, resolvedPacked.textures[TextureSlot.OCCLUSION])
        assertEquals(overrideXf, resolvedPacked.transforms[TextureSlot.OCCLUSION])
        assertEquals(0.8f, resolvedPacked.occlusionStrength, 0.001f)

        // Separate occlusion base + MR-only 0x4175 override -> separate occlusion texture & transform stay intact.
        val separateOccXf = app.linkpoint.core.scene.TextureTransform(0.5f, 0.5f, 2f, 2f, 0f)
        val separateBase = GltfMaterial(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrUuid,
                TextureSlot.OCCLUSION to occUuid,
            ),
            transforms = mapOf(TextureSlot.OCCLUSION to separateOccXf),
            occlusionStrength = 0.65f,
        )
        val resolvedSeparate = ResolvedPbr.resolve(separateBase, mrOverride)
        assertEquals(overrideMrUuid, resolvedSeparate.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(occUuid, resolvedSeparate.textures[TextureSlot.OCCLUSION])
        assertEquals(separateOccXf, resolvedSeparate.transforms[TextureSlot.OCCLUSION])
        assertEquals(0.65f, resolvedSeparate.occlusionStrength, 0.001f)
    }

    @Test fun factorsClampToUnitRange() {
        val m = GltfMaterial.parseGltf(gltf("""{"pbrMetallicRoughness":{"metallicFactor":1.5,"roughnessFactor":-0.2},"alphaCutoff":2.0}"""))
        assertEquals(1f, m.metallicFactor, 0f)
        assertEquals(0f, m.roughnessFactor, 0f)
        assertEquals(1f, m.alphaCutoff, 0f)
    }

    @Test fun onlyModelZeroIsRead() {
        // Two materials in the glTF JSON: only index 0 is ever read (setFromModel(model, 0)).
        val two = """{"materials":[{"pbrMetallicRoughness":{"metallicFactor":0.1}},{"pbrMetallicRoughness":{"metallicFactor":0.9}}]}"""
        assertEquals(0.1f, GltfMaterial.parseGltf(two).metallicFactor, 0.001f)
    }

    @Test fun nonUuidImageUriLeavesSlotEmpty() {
        val json = """{"materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],"textures":[{"source":0}],"images":[{"uri":"not-a-uuid"}]}"""
        assertTrue(GltfMaterial.parseGltf(json).textures.isEmpty())
    }

    @Test fun unknownAlphaModeIsOpaque() {
        assertEquals(AlphaMode.OPAQUE, GltfMaterial.parseGltf(gltf("""{"alphaMode":"OPAQUE"}""")).alphaMode)
        assertEquals(AlphaMode.BLEND, GltfMaterial.parseGltf(gltf("""{"alphaMode":"BLEND"}""")).alphaMode)
    }

    @Test fun missingMaterialsArrayThrows() {
        assertThrows(IllegalArgumentException::class.java) { GltfMaterial.parseGltf("""{"asset":{"version":"2.0"}}""") }
    }

    @Test fun envelopeAcceptsVersions10And11() {
        val json = gltf("""{"pbrMetallicRoughness":{"metallicFactor":0.3}}""")
        assertEquals(0.3f, GltfMaterial.parseAsset(envelope(json, version = "1.0")).metallicFactor, 0.001f)
        assertEquals(0.3f, GltfMaterial.parseAsset(envelope(json, version = "1.1")).metallicFactor, 0.001f)
    }

    @Test fun envelopeRejectsBadVersionTypeAndMissingData() {
        val json = gltf("{}")
        assertThrows(IllegalArgumentException::class.java) { GltfMaterial.parseAsset(envelope(json, version = "2.0")) }
        // "material" is only the URL query type name, never the envelope type.
        assertThrows(IllegalArgumentException::class.java) { GltfMaterial.parseAsset(envelope(json, type = "material")) }
        assertThrows(IllegalArgumentException::class.java) {
            GltfMaterial.parseAsset("{'version':'1.1','type':'GLTF 2.0'}".toByteArray(Charsets.UTF_8))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GltfMaterial.parseAsset("[i1,i2]".toByteArray(Charsets.UTF_8))
        }
    }

    @Test fun fetcherUsesViewerAssetMaterialIdAndCaches() = runBlocking {
        val id = UUID.randomUUID()
        val json = gltf("""{"pbrMetallicRoughness":{"metallicFactor":0.4}}""")
        var calls = 0
        val http = FakeHttp { url, _ ->
            calls++
            assertTrue(url.startsWith("https://cap.example/asset/?material_id=$id"))
            HttpResponse(200, envelope(json))
        }
        val scope = liveIoTestScope()
        try {
            val fetcher = MaterialFetcher(http, scope, { "https://cap.example/asset/" })
            val first = fetcher.request(id)!!
            assertEquals(0.4f, first.await().getOrThrow().metallicFactor, 0.001f)
            assertEquals(0.4f, fetcher.peek(id)!!.metallicFactor, 0.001f)
            assertSame(first, fetcher.request(id))
            assertEquals(1, calls)
        } finally {
            scope.cancel()
        }
    }

    @Test fun fetcherRecordsHttpFailure() = runBlocking {
        val id = UUID.randomUUID()
        val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
        val scope = liveIoTestScope()
        try {
            val fetcher = MaterialFetcher(http, scope, { "https://cap.example/asset/" })
            val result = fetcher.request(id)!!.await()
            assertTrue(result.isFailure)
            assertNotNull(fetcher.failure(id))
            assertNull(fetcher.peek(id))
        } finally {
            scope.cancel()
        }
    }

    @Test fun fetcherReturnsNullWithoutCapability() {
        val scope = liveIoTestScope()
        try {
            val fetcher = MaterialFetcher(FakeHttp { _, _ -> HttpResponse(200, ByteArray(0)) }, scope, { null })
            assertNull(fetcher.request(UUID.randomUUID()))
        } finally {
            scope.cancel()
        }
    }

    @Test fun khrMaterialsIorAndSpecularParseClampAndRoundTripJson() {
        val specUuid = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val specColorUuid = UUID.fromString("77777777-8888-9999-aaaa-bbbbbbbbbbbb")

        // Packed specular + specularColor pointing to the same image + IOR + emissiveStrength
        val packedJson = """
            {
              "asset": {"version": "2.0"},
              "materials": [{
                "pbrMetallicRoughness": {"metallicFactor": 0.0, "roughnessFactor": 0.4},
                "emissiveFactor": [0.2, 0.4, 0.6],
                "extensions": {
                  "KHR_materials_emissive_strength": {"emissiveStrength": 2.5},
                  "KHR_materials_ior": {"ior": 1.8},
                  "KHR_materials_specular": {
                    "specularFactor": 0.75,
                    "specularColorFactor": [0.9, 0.6, 0.3],
                    "specularTexture": {
                      "index": 0,
                      "extensions": {"KHR_texture_transform": {"offset": [0.1, 0.2], "scale": [2.0, 3.0], "rotation": 0.5}}
                    },
                    "specularColorTexture": {
                      "index": 0,
                      "extensions": {"KHR_texture_transform": {"offset": [0.1, 0.2], "scale": [2.0, 3.0], "rotation": 0.5}}
                    }
                  }
                }
              }],
              "textures": [{"source": 0}],
              "images": [{"uri": "$specUuid"}]
            }
        """.trimIndent()
        val parsed = GltfMaterial.parseGltf(packedJson)
        assertEquals(2.5f, parsed.emissiveStrength, 1e-5f)
        assertEquals(1.8f, parsed.ior, 1e-5f)
        assertEquals(0.75f, parsed.specularFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.9f, 0.6f, 0.3f), parsed.specularColorFactor, 1e-5f)
        assertEquals(specUuid, parsed.textures[TextureSlot.SPECULAR])
        assertEquals(specUuid, parsed.specularTextureId)
        assertEquals(specUuid, parsed.specularColorTextureId)
        val specXf = parsed.transforms[TextureSlot.SPECULAR]!!
        assertEquals(0.1f, specXf.offsetU, 1e-5f)
        assertEquals(0.2f, specXf.offsetV, 1e-5f)
        assertEquals(2.0f, specXf.scaleU, 1e-5f)
        assertEquals(3.0f, specXf.scaleV, 1e-5f)
        assertEquals(0.5f, specXf.rotation, 1e-5f)

        // Merged extensions round-trip via toGltfJson() -> parseGltf()
        val roundTripped = GltfMaterial.parseGltf(parsed.toGltfJson())
        assertEquals(parsed.emissiveStrength, roundTripped.emissiveStrength, 1e-5f)
        assertEquals(parsed.ior, roundTripped.ior, 1e-5f)
        assertEquals(parsed.specularFactor, roundTripped.specularFactor, 1e-5f)
        assertArrayEquals(parsed.specularColorFactor, roundTripped.specularColorFactor, 1e-5f)
        assertEquals(specUuid, roundTripped.textures[TextureSlot.SPECULAR])
        assertEquals(specUuid, roundTripped.specularTextureId)
        assertEquals(specUuid, roundTripped.specularColorTextureId)
        assertEquals(specXf, roundTripped.transforms[TextureSlot.SPECULAR])

        // Split specularTexture + specularColorTexture preserves both UUIDs on round-trip
        val splitJson = """
            {
              "asset": {"version": "2.0"},
              "materials": [{
                "extensions": {
                  "KHR_materials_specular": {
                    "specularTexture": {"index": 0},
                    "specularColorTexture": {"index": 1}
                  }
                }
              }],
              "textures": [{"source": 0}, {"source": 1}],
              "images": [{"uri": "$specUuid"}, {"uri": "$specColorUuid"}]
            }
        """.trimIndent()
        val splitParsed = GltfMaterial.parseGltf(splitJson)
        assertEquals(specColorUuid, splitParsed.textures[TextureSlot.SPECULAR])
        assertEquals(specUuid, splitParsed.specularTextureId)
        assertEquals(specColorUuid, splitParsed.specularColorTextureId)
        val splitRoundTrip = GltfMaterial.parseGltf(splitParsed.toGltfJson())
        assertEquals(specUuid, splitRoundTrip.specularTextureId)
        assertEquals(specColorUuid, splitRoundTrip.specularColorTextureId)

        // Clamping: ior < 1.0 clamps to 1.0; specularFactor clamps to [0, 1]; negative specularColorFactor clamps to >= 0
        val clampedJson = gltf(
            """{"extensions":{"KHR_materials_ior":{"ior":0.5},"KHR_materials_specular":{"specularFactor":2.5,"specularColorFactor":[-0.2,1.5,0.4]}}}""",
        )
        val clamped = GltfMaterial.parseGltf(clampedJson)
        assertEquals(1.0f, clamped.ior, 1e-5f)
        assertEquals(1.0f, clamped.specularFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0f, 1.5f, 0.4f), clamped.specularColorFactor, 1e-5f)
    }

    @Test fun wireOverrideMapsIndexFourToSpecularAndPreservesPackedOrm() {
        assertEquals(5, TextureSlot.SPECULAR.ordinal)
        assertEquals(TextureSlot.BASE_COLOR, app.linkpoint.core.scene.wireOverrideSlot(0))
        assertEquals(TextureSlot.NORMAL, app.linkpoint.core.scene.wireOverrideSlot(1))
        assertEquals(TextureSlot.METALLIC_ROUGHNESS, app.linkpoint.core.scene.wireOverrideSlot(2))
        assertEquals(TextureSlot.EMISSIVE, app.linkpoint.core.scene.wireOverrideSlot(3))
        assertEquals(TextureSlot.SPECULAR, app.linkpoint.core.scene.wireOverrideSlot(4))
        assertNull(app.linkpoint.core.scene.wireOverrideSlot(5))

        val specOverrideUuid = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val llsdMap = mapOf(
            "ior" to 2.1,
            "sf" to 0.65,
            "sc" to listOf(0.8, 0.5, 0.2),
            "tex" to listOf(
                null,
                null,
                null,
                null,
                specOverrideUuid,
            ),
            "ti" to listOf(
                emptyMap<String, Any>(),
                emptyMap<String, Any>(),
                emptyMap<String, Any>(),
                emptyMap<String, Any>(),
                mapOf(
                    "o" to listOf(0.25, 0.5),
                    "s" to listOf(2.0, 2.0),
                ),
            ),
        )
        val override = app.linkpoint.core.scene.MaterialOverride.parse(llsdMap)
        assertEquals(2.1f, override.ior!!, 1e-5f)
        assertEquals(0.65f, override.specularFactor!!, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.5f, 0.2f), override.specularColorFactor!!, 1e-5f)
        assertEquals(specOverrideUuid, override.textures[4])

        // Base material has packed ORM (OCCLUSION == METALLIC_ROUGHNESS); wire index 4 must override SPECULAR, not OCCLUSION.
        val base = GltfMaterial(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrUuid,
                TextureSlot.OCCLUSION to mrUuid,
            ),
            occlusionStrength = 0.85f,
        )
        val resolved = ResolvedPbr.resolve(base, override)
        assertEquals(2.1f, resolved.ior, 1e-5f)
        assertEquals(0.65f, resolved.specularFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.5f, 0.2f), resolved.specularColorFactor, 1e-5f)
        assertEquals(specOverrideUuid, resolved.textures[TextureSlot.SPECULAR])
        assertEquals(mrUuid, resolved.textures[TextureSlot.OCCLUSION])
        assertEquals(0.25f, resolved.transforms[TextureSlot.SPECULAR]!!.offsetU, 1e-5f)
        assertEquals(2.0f, resolved.transforms[TextureSlot.SPECULAR]!!.scaleU, 1e-5f)

        // Fingerprint changes when ior, specularFactor, specularColorFactor, or SPECULAR slot changes.
        val defaultResolved = ResolvedPbr.resolve(base, null)
        assertNotEquals(defaultResolved.fingerprint(), resolved.fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(ior = 1.9f).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(specularFactor = 0.3f).fingerprint())
        assertNotEquals(
            defaultResolved.fingerprint(),
            defaultResolved.copy(specularColorFactor = floatArrayOf(0.5f, 0.5f, 0.5f)).fingerprint(),
        )
    }

    @Test fun resolvedPbrPreservesSplitSpecularModeTransformsAndWireOverride() {
        val alphaId = UUID.fromString("10101010-2020-3030-4040-505050505050")
        val colorId = UUID.fromString("60606060-7070-8080-9090-a0a0a0a0a0a0")
        val wireId = UUID.fromString("b0b0b0b0-c0c0-d0d0-e0e0-f0f0f0f0f0f0")
        val xfA = app.linkpoint.core.scene.TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 2f, rotation = 0.25f)
        val xfB = app.linkpoint.core.scene.TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 1f, scaleV = 3f, rotation = -0.5f)

        // NONE
        val none = ResolvedPbr.resolve(GltfMaterial(), null)
        assertEquals(app.linkpoint.core.scene.SpecularChannelMode.NONE, none.specularChannelMode)
        assertNull(none.specularTextureId)
        assertNull(none.specularColorTextureId)

        // ALPHA_ONLY
        val alphaOnlyMat = GltfMaterial(
            textures = mapOf(TextureSlot.SPECULAR to alphaId),
            transforms = mapOf(TextureSlot.SPECULAR to xfA),
            specularTextureId = alphaId,
            specularTextureTransform = xfA,
            specularColorTextureId = null,
        )
        val alphaOnly = ResolvedPbr.resolve(alphaOnlyMat, null)
        assertEquals(app.linkpoint.core.scene.SpecularChannelMode.ALPHA_ONLY, alphaOnly.specularChannelMode)
        assertEquals(alphaId, alphaOnly.specularTextureId)
        assertNull(alphaOnly.specularColorTextureId)
        assertEquals(xfA, alphaOnly.specularTextureTransform)

        // RGB_ONLY
        val rgbOnlyMat = GltfMaterial(
            textures = mapOf(TextureSlot.SPECULAR to colorId),
            transforms = mapOf(TextureSlot.SPECULAR to xfB),
            specularTextureId = null,
            specularColorTextureId = colorId,
            specularColorTextureTransform = xfB,
        )
        val rgbOnly = ResolvedPbr.resolve(rgbOnlyMat, null)
        assertEquals(app.linkpoint.core.scene.SpecularChannelMode.RGB_ONLY, rgbOnly.specularChannelMode)
        assertNull(rgbOnly.specularTextureId)
        assertEquals(colorId, rgbOnly.specularColorTextureId)
        assertEquals(xfB, rgbOnly.specularColorTextureTransform)

        // PACKED_RGBA (same UUID and same transform)
        val packedMat = GltfMaterial(
            textures = mapOf(TextureSlot.SPECULAR to colorId),
            transforms = mapOf(TextureSlot.SPECULAR to xfA),
            specularTextureId = colorId,
            specularTextureTransform = xfA,
            specularColorTextureId = colorId,
            specularColorTextureTransform = xfA,
        )
        val packed = ResolvedPbr.resolve(packedMat, null)
        assertEquals(app.linkpoint.core.scene.SpecularChannelMode.PACKED_RGBA, packed.specularChannelMode)
        assertEquals(colorId, packed.specularTextureId)
        assertEquals(colorId, packed.specularColorTextureId)

        // SPLIT (distinct UUIDs)
        val splitMat = GltfMaterial(
            textures = mapOf(TextureSlot.SPECULAR to colorId),
            transforms = mapOf(TextureSlot.SPECULAR to xfB),
            specularTextureId = alphaId,
            specularTextureTransform = xfA,
            specularColorTextureId = colorId,
            specularColorTextureTransform = xfB,
        )
        val split = ResolvedPbr.resolve(splitMat, null)
        assertEquals(app.linkpoint.core.scene.SpecularChannelMode.SPLIT, split.specularChannelMode)
        assertEquals(alphaId, split.specularTextureId)
        assertEquals(colorId, split.specularColorTextureId)
        assertEquals(xfA, split.specularTextureTransform)
        assertEquals(xfB, split.specularColorTextureTransform)

        // SPLIT (same UUID, distinct transforms)
        val splitXfMat = GltfMaterial(
            textures = mapOf(TextureSlot.SPECULAR to colorId),
            transforms = mapOf(TextureSlot.SPECULAR to xfB),
            specularTextureId = colorId,
            specularTextureTransform = xfA,
            specularColorTextureId = colorId,
            specularColorTextureTransform = xfB,
        )
        val splitXf = ResolvedPbr.resolve(splitXfMat, null)
        assertEquals(app.linkpoint.core.scene.SpecularChannelMode.SPLIT, splitXf.specularChannelMode)

        // 0x4175 wire override on index 4 resolves to PACKED_RGBA over a SPLIT base
        val wireOverride = app.linkpoint.core.scene.MaterialOverride.parse(
            mapOf(
                "tex" to listOf(null, null, null, null, wireId),
                "ti" to listOf(
                    emptyMap<String, Any>(),
                    emptyMap<String, Any>(),
                    emptyMap<String, Any>(),
                    emptyMap<String, Any>(),
                    mapOf(
                        "o" to listOf(0.1, 0.2),
                        "s" to listOf(2.0, 2.0),
                        "r" to 0.25,
                    ),
                ),
            ),
        )
        val overridden = ResolvedPbr.resolve(splitMat, wireOverride)
        assertEquals(app.linkpoint.core.scene.SpecularChannelMode.PACKED_RGBA, overridden.specularChannelMode)
        assertEquals(wireId, overridden.specularTextureId)
        assertEquals(wireId, overridden.specularColorTextureId)
        assertEquals(xfA, overridden.specularTextureTransform)
        assertEquals(xfA, overridden.specularColorTextureTransform)

        // Fingerprints distinguish all modes and split specular parameters
        assertNotEquals(alphaOnly.fingerprint(), rgbOnly.fingerprint())
        assertNotEquals(rgbOnly.fingerprint(), packed.fingerprint())
        assertNotEquals(packed.fingerprint(), split.fingerprint())
        assertNotEquals(packed.fingerprint(), splitXf.fingerprint())
        assertNotEquals(split.fingerprint(), overridden.fingerprint())
    }

    @Test fun clearcoatSheenAndUnlitParseClampResolveFingerprintAndRoundTrip() {
        // Default empty material has zero clearcoat/sheen and unlit = false, and emits no extensions block.
        val empty = GltfMaterial.parseGltf(gltf("{}"))
        assertEquals(0f, empty.clearcoatFactor, 0f)
        assertEquals(0f, empty.clearcoatRoughnessFactor, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), empty.sheenColorFactor, 0f)
        assertEquals(0f, empty.sheenRoughnessFactor, 0f)
        assertFalse(empty.unlit)
        assertFalse(empty.toGltfJson().contains("KHR_materials_clearcoat"))
        assertFalse(empty.toGltfJson().contains("KHR_materials_sheen"))
        assertFalse(empty.toGltfJson().contains("KHR_materials_unlit"))

        // Full extensions parse, resolve, and round-trip losslessly.
        val extJson = gltf(
            """{
            |"extensions":{
            |  "KHR_materials_clearcoat":{"clearcoatFactor":0.85,"clearcoatRoughnessFactor":0.15},
            |  "KHR_materials_sheen":{"sheenColorFactor":[0.9,0.6,0.3],"sheenRoughnessFactor":0.4},
            |  "KHR_materials_unlit":{}
            |}
            |}
            """.trimMargin(),
        )
        val parsed = GltfMaterial.parseGltf(extJson)
        assertEquals(0.85f, parsed.clearcoatFactor, 1e-5f)
        assertEquals(0.15f, parsed.clearcoatRoughnessFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.9f, 0.6f, 0.3f), parsed.sheenColorFactor, 1e-5f)
        assertEquals(0.4f, parsed.sheenRoughnessFactor, 1e-5f)
        assertTrue(parsed.unlit)

        val roundTripped = GltfMaterial.parseGltf(parsed.toGltfJson())
        assertEquals(0.85f, roundTripped.clearcoatFactor, 1e-5f)
        assertEquals(0.15f, roundTripped.clearcoatRoughnessFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.9f, 0.6f, 0.3f), roundTripped.sheenColorFactor, 1e-5f)
        assertEquals(0.4f, roundTripped.sheenRoughnessFactor, 1e-5f)
        assertTrue(roundTripped.unlit)

        val resolved = ResolvedPbr.resolve(parsed, null)
        assertEquals(0.85f, resolved.clearcoatFactor, 1e-5f)
        assertEquals(0.15f, resolved.clearcoatRoughnessFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.9f, 0.6f, 0.3f), resolved.sheenColorFactor, 1e-5f)
        assertEquals(0.4f, resolved.sheenRoughnessFactor, 1e-5f)
        assertTrue(resolved.unlit)

        // Clamping out-of-range JSON values into [0, 1].
        val clamped = GltfMaterial.parseGltf(
            gltf(
                """{
                |"extensions":{
                |  "KHR_materials_clearcoat":{"clearcoatFactor":2.5,"clearcoatRoughnessFactor":-0.4},
                |  "KHR_materials_sheen":{"sheenColorFactor":[-0.2,1.5,0.5],"sheenRoughnessFactor":3.0}
                |}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(1f, clamped.clearcoatFactor, 0f)
        assertEquals(0f, clamped.clearcoatRoughnessFactor, 0f)
        assertArrayEquals(floatArrayOf(0f, 1f, 0.5f), clamped.sheenColorFactor, 1e-5f)
        assertEquals(1f, clamped.sheenRoughnessFactor, 0f)
        assertFalse(clamped.unlit)

        // Non-finite and out-of-range direct constructor inputs sanitize safely in ResolvedPbr.resolve and toGltfJson().
        val nonFinite = GltfMaterial(
            clearcoatFactor = Float.NaN,
            clearcoatRoughnessFactor = Float.POSITIVE_INFINITY,
            sheenColorFactor = floatArrayOf(Float.NaN, 1.5f, -0.25f),
            sheenRoughnessFactor = Float.NEGATIVE_INFINITY,
        )
        val sanitizedResolved = ResolvedPbr.resolve(nonFinite, null)
        assertEquals(0f, sanitizedResolved.clearcoatFactor, 0f)
        assertEquals(0f, sanitizedResolved.clearcoatRoughnessFactor, 0f)
        assertArrayEquals(floatArrayOf(0f, 1f, 0f), sanitizedResolved.sheenColorFactor, 0f)
        assertEquals(0f, sanitizedResolved.sheenRoughnessFactor, 0f)

        val sanitizedRoundTrip = GltfMaterial.parseGltf(nonFinite.toGltfJson())
        assertEquals(0f, sanitizedRoundTrip.clearcoatFactor, 0f)
        assertEquals(0f, sanitizedRoundTrip.clearcoatRoughnessFactor, 0f)
        assertArrayEquals(floatArrayOf(0f, 1f, 0f), sanitizedRoundTrip.sheenColorFactor, 0f)
        assertEquals(0f, sanitizedRoundTrip.sheenRoughnessFactor, 0f)

        // Fingerprint changes whenever any clearcoat, sheen, or unlit property changes.
        val defaultResolved = ResolvedPbr.resolve(null, null)
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(clearcoatFactor = 0.5f).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(clearcoatRoughnessFactor = 0.25f).fingerprint())
        assertNotEquals(
            defaultResolved.fingerprint(),
            defaultResolved.copy(sheenColorFactor = floatArrayOf(0.4f, 0.2f, 0.1f)).fingerprint(),
        )
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(sheenRoughnessFactor = 0.6f).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(unlit = true).fingerprint())
    }

    @Test fun anisotropyAndExtendedClearcoatSheenMapsParseClampResolveFingerprintAndRoundTrip() {
        val ccUuid = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val ccRoughUuid = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val ccNormalUuid = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val shColorUuid = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val shRoughUuid = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val anisoUuid = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val json = """{
            |"asset":{"version":"2.0"},
            |"materials":[{
            |  "extensions":{
            |    "KHR_materials_clearcoat":{
            |      "clearcoatFactor":0.9,
            |      "clearcoatRoughnessFactor":0.2,
            |      "clearcoatTexture":{"index":0,"extensions":{"KHR_texture_transform":{"offset":[0.1,0.2],"scale":[2.0,2.0],"rotation":0.3}}},
            |      "clearcoatRoughnessTexture":{"index":1,"extensions":{"KHR_texture_transform":{"offset":[0.2,0.3],"scale":[1.5,1.5],"rotation":0.4}}},
            |      "clearcoatNormalTexture":{"index":2,"scale":0.75,"extensions":{"KHR_texture_transform":{"offset":[0.3,0.4],"scale":[3.0,3.0],"rotation":0.5}}}
            |    },
            |    "KHR_materials_sheen":{
            |      "sheenColorFactor":[0.8,0.5,0.2],
            |      "sheenRoughnessFactor":0.35,
            |      "sheenColorTexture":{"index":3,"extensions":{"KHR_texture_transform":{"offset":[0.4,0.5],"scale":[2.5,2.5],"rotation":0.6}}},
            |      "sheenRoughnessTexture":{"index":4,"extensions":{"KHR_texture_transform":{"offset":[0.5,0.6],"scale":[1.25,1.25],"rotation":0.7}}}
            |    },
            |    "KHR_materials_anisotropy":{
            |      "anisotropyStrength":0.85,
            |      "anisotropyRotation":1.25,
            |      "anisotropyTexture":{"index":5,"extensions":{"KHR_texture_transform":{"offset":[0.6,0.7],"scale":[4.0,4.0],"rotation":0.8}}}
            |    }
            |  }
            |}],
            |"textures":[{"source":0},{"source":1},{"source":2},{"source":3},{"source":4},{"source":5}],
            |"images":[
            |  {"uri":"$ccUuid"},{"uri":"$ccRoughUuid"},{"uri":"$ccNormalUuid"},
            |  {"uri":"$shColorUuid"},{"uri":"$shRoughUuid"},{"uri":"$anisoUuid"}
            |]
            |}
        """.trimMargin()

        val parsed = GltfMaterial.parseGltf(json)
        assertEquals(0.75f, parsed.clearcoatNormalScale, 1e-5f)
        assertEquals(0.85f, parsed.anisotropyStrength, 1e-5f)
        assertEquals(1.25f, parsed.anisotropyRotation, 1e-5f)
        assertEquals(ccUuid, parsed.textures[TextureSlot.CLEARCOAT])
        assertEquals(ccRoughUuid, parsed.textures[TextureSlot.CLEARCOAT_ROUGHNESS])
        assertEquals(ccNormalUuid, parsed.textures[TextureSlot.CLEARCOAT_NORMAL])
        assertEquals(shColorUuid, parsed.textures[TextureSlot.SHEEN_COLOR])
        assertEquals(shRoughUuid, parsed.textures[TextureSlot.SHEEN_ROUGHNESS])
        assertEquals(anisoUuid, parsed.textures[TextureSlot.ANISOTROPY])
        assertEquals(TextureTransform(0.1f, 0.2f, 2f, 2f, 0.3f), parsed.transforms[TextureSlot.CLEARCOAT])
        assertEquals(TextureTransform(0.2f, 0.3f, 1.5f, 1.5f, 0.4f), parsed.transforms[TextureSlot.CLEARCOAT_ROUGHNESS])
        assertEquals(TextureTransform(0.3f, 0.4f, 3f, 3f, 0.5f), parsed.transforms[TextureSlot.CLEARCOAT_NORMAL])
        assertEquals(TextureTransform(0.4f, 0.5f, 2.5f, 2.5f, 0.6f), parsed.transforms[TextureSlot.SHEEN_COLOR])
        assertEquals(TextureTransform(0.5f, 0.6f, 1.25f, 1.25f, 0.7f), parsed.transforms[TextureSlot.SHEEN_ROUGHNESS])
        assertEquals(TextureTransform(0.6f, 0.7f, 4f, 4f, 0.8f), parsed.transforms[TextureSlot.ANISOTROPY])

        // Round-trip through toGltfJson()
        val roundTripped = GltfMaterial.parseGltf(parsed.toGltfJson())
        assertEquals(0.75f, roundTripped.clearcoatNormalScale, 1e-5f)
        assertEquals(0.85f, roundTripped.anisotropyStrength, 1e-5f)
        assertEquals(1.25f, roundTripped.anisotropyRotation, 1e-5f)
        assertEquals(ccUuid, roundTripped.textures[TextureSlot.CLEARCOAT])
        assertEquals(ccRoughUuid, roundTripped.textures[TextureSlot.CLEARCOAT_ROUGHNESS])
        assertEquals(ccNormalUuid, roundTripped.textures[TextureSlot.CLEARCOAT_NORMAL])
        assertEquals(shColorUuid, roundTripped.textures[TextureSlot.SHEEN_COLOR])
        assertEquals(shRoughUuid, roundTripped.textures[TextureSlot.SHEEN_ROUGHNESS])
        assertEquals(anisoUuid, roundTripped.textures[TextureSlot.ANISOTROPY])
        assertEquals(parsed.transforms[TextureSlot.CLEARCOAT_NORMAL], roundTripped.transforms[TextureSlot.CLEARCOAT_NORMAL])
        assertEquals(parsed.transforms[TextureSlot.SHEEN_COLOR], roundTripped.transforms[TextureSlot.SHEEN_COLOR])
        assertEquals(parsed.transforms[TextureSlot.ANISOTROPY], roundTripped.transforms[TextureSlot.ANISOTROPY])

        val resolved = ResolvedPbr.resolve(parsed, null)
        assertTrue(resolved.hasExtendedPbrTextures)
        assertEquals(0.75f, resolved.clearcoatNormalScale, 1e-5f)
        assertEquals(0.85f, resolved.anisotropyStrength, 1e-5f)
        assertEquals(1.25f, resolved.anisotropyRotation, 1e-5f)

        val defaultResolved = ResolvedPbr.resolve(null, null)
        assertFalse(defaultResolved.hasExtendedPbrTextures)
        assertEquals(1f, defaultResolved.clearcoatNormalScale, 0f)
        assertEquals(0f, defaultResolved.anisotropyStrength, 0f)
        assertEquals(0f, defaultResolved.anisotropyRotation, 0f)
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(clearcoatNormalScale = 0.5f).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(anisotropyStrength = 0.6f).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(anisotropyRotation = 0.9f).fingerprint())

        // Clamping & non-finite sanitization
        val clamped = GltfMaterial.parseGltf(
            gltf(
                """{"extensions":{
                |"KHR_materials_anisotropy":{"anisotropyStrength":4.0,"anisotropyRotation":-1.5},
                |"KHR_materials_clearcoat":{"clearcoatNormalTexture":{"index":0,"scale":-2.0}}
                |}}
                """.trimMargin(),
            ),
        )
        assertEquals(1f, clamped.anisotropyStrength, 0f)
        assertEquals(-1.5f, clamped.anisotropyRotation, 1e-5f)
        assertEquals(-2f, clamped.clearcoatNormalScale, 1e-5f)

        // WIRE_OVERRIDE_TEXTURE_SLOTS indices 0..4 remain unchanged
        assertEquals(
            listOf(
                TextureSlot.BASE_COLOR,
                TextureSlot.NORMAL,
                TextureSlot.METALLIC_ROUGHNESS,
                TextureSlot.EMISSIVE,
                TextureSlot.SPECULAR,
            ),
            WIRE_OVERRIDE_TEXTURE_SLOTS,
        )

        // PredictiveTexturePreloader usage hints: SHEEN_COLOR is sRGB, all other extended maps are linear
        assertEquals(
            PredictiveTextureUsage.SRGB_COLOR,
            PredictiveTexturePreloader.usageForSlot(TextureSlot.SHEEN_COLOR),
        )
        for (linearSlot in listOf(
            TextureSlot.CLEARCOAT,
            TextureSlot.CLEARCOAT_ROUGHNESS,
            TextureSlot.CLEARCOAT_NORMAL,
            TextureSlot.SHEEN_ROUGHNESS,
            TextureSlot.ANISOTROPY,
        )) {
            assertEquals(
                "$linearSlot must preload as LINEAR_DATA",
                PredictiveTextureUsage.LINEAR_DATA,
                PredictiveTexturePreloader.usageForSlot(linearSlot),
            )
        }
    }

    @Test fun transmissionAndVolumeExtensionsParseClampResolveAbsorbAndRoundTrip() {
        val transTexUuid = UUID.fromString("12345678-1111-2222-3333-444444444444")
        val thickTexUuid = UUID.fromString("87654321-4444-3333-2222-111111111111")

        // Defaults when extensions are absent.
        val empty = GltfMaterial.parseGltf(gltf("{}"))
        assertEquals(0f, empty.transmissionFactor, 0f)
        assertNull(empty.transmissionTextureId)
        assertEquals(app.linkpoint.core.scene.TextureTransform(), empty.transmissionTextureTransform)
        assertEquals(0f, empty.thicknessFactor, 0f)
        assertNull(empty.thicknessTextureId)
        assertEquals(app.linkpoint.core.scene.TextureTransform(), empty.thicknessTextureTransform)
        assertTrue(empty.attenuationDistance.isInfinite() && empty.attenuationDistance > 0f)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), empty.attenuationColor, 0f)

        // Full KHR_materials_transmission + KHR_materials_volume with texture transforms.
        val fullJson = """{
            |"asset":{"version":"2.0"},
            |"materials":[{
            |  "pbrMetallicRoughness":{"baseColorFactor":[0.95,0.98,1.0,1.0],"metallicFactor":0.0,"roughnessFactor":0.08},
            |  "extensions":{
            |    "KHR_materials_ior":{"ior":1.52},
            |    "KHR_materials_transmission":{
            |      "transmissionFactor":0.85,
            |      "transmissionTexture":{"index":0,"extensions":{"KHR_texture_transform":{"offset":[0.1,0.2],"scale":[2.0,3.0],"rotation":0.25}}}
            |    },
            |    "KHR_materials_volume":{
            |      "thicknessFactor":0.4,
            |      "thicknessTexture":{"index":1,"extensions":{"KHR_texture_transform":{"offset":[0.3,0.4],"scale":[1.5,2.5],"rotation":0.5}}},
            |      "attenuationDistance":2.0,
            |      "attenuationColor":[0.8,0.9,0.6]
            |    }
            |  }
            |}],
            |"textures":[{"source":0},{"source":1}],
            |"images":[{"uri":"$transTexUuid"},{"uri":"$thickTexUuid"}]
            |}
        """.trimMargin()
        val parsed = GltfMaterial.parseGltf(fullJson)
        assertEquals(1.52f, parsed.ior, 1e-5f)
        assertEquals(0.85f, parsed.transmissionFactor, 1e-5f)
        assertEquals(transTexUuid, parsed.transmissionTextureId)
        assertEquals(0.1f, parsed.transmissionTextureTransform.offsetU, 1e-5f)
        assertEquals(0.2f, parsed.transmissionTextureTransform.offsetV, 1e-5f)
        assertEquals(2f, parsed.transmissionTextureTransform.scaleU, 1e-5f)
        assertEquals(3f, parsed.transmissionTextureTransform.scaleV, 1e-5f)
        assertEquals(0.25f, parsed.transmissionTextureTransform.rotation, 1e-5f)
        assertEquals(0.4f, parsed.thicknessFactor, 1e-5f)
        assertEquals(thickTexUuid, parsed.thicknessTextureId)
        assertEquals(0.3f, parsed.thicknessTextureTransform.offsetU, 1e-5f)
        assertEquals(0.4f, parsed.thicknessTextureTransform.offsetV, 1e-5f)
        assertEquals(1.5f, parsed.thicknessTextureTransform.scaleU, 1e-5f)
        assertEquals(2.5f, parsed.thicknessTextureTransform.scaleV, 1e-5f)
        assertEquals(0.5f, parsed.thicknessTextureTransform.rotation, 1e-5f)
        assertEquals(2f, parsed.attenuationDistance, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.9f, 0.6f), parsed.attenuationColor, 1e-5f)

        // Lossless JSON round-trip preserves scalar factors, texture UUIDs, and transforms.
        val roundTripped = GltfMaterial.parseGltf(parsed.toGltfJson())
        assertEquals(0.85f, roundTripped.transmissionFactor, 1e-5f)
        assertEquals(transTexUuid, roundTripped.transmissionTextureId)
        assertEquals(parsed.transmissionTextureTransform, roundTripped.transmissionTextureTransform)
        assertEquals(0.4f, roundTripped.thicknessFactor, 1e-5f)
        assertEquals(thickTexUuid, roundTripped.thicknessTextureId)
        assertEquals(parsed.thicknessTextureTransform, roundTripped.thicknessTextureTransform)
        assertEquals(2f, roundTripped.attenuationDistance, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.9f, 0.6f), roundTripped.attenuationColor, 1e-5f)

        // ResolvedPbr resolution & Beer-Lambert absorption: -ln(clamp(c, 1e-5, 1)) / d.
        val resolved = ResolvedPbr.resolve(parsed, null)
        assertEquals(0.85f, resolved.transmissionFactor, 1e-5f)
        assertEquals(0.4f, resolved.thicknessFactor, 1e-5f)
        assertEquals(2f, resolved.attenuationDistance, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.9f, 0.6f), resolved.attenuationColor, 1e-5f)
        val absorption = resolved.computeAbsorption()
        assertEquals((-kotlin.math.ln(0.8) / 2.0).toFloat(), absorption[0], 1e-5f)
        assertEquals((-kotlin.math.ln(0.9) / 2.0).toFloat(), absorption[1], 1e-5f)
        assertEquals((-kotlin.math.ln(0.6) / 2.0).toFloat(), absorption[2], 1e-5f)

        // Non-positive or non-finite attenuationDistance produces zero absorption; color 0 clamps to 1e-5.
        val infiniteAbs = resolved.copy(attenuationDistance = Float.POSITIVE_INFINITY).computeAbsorption()
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), infiniteAbs, 0f)
        val zeroDistAbs = resolved.copy(attenuationDistance = 0f).computeAbsorption()
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), zeroDistAbs, 0f)
        val nanDistAbs = resolved.copy(attenuationDistance = Float.NaN).computeAbsorption()
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), nanDistAbs, 0f)
        val clampedColorAbs = resolved.copy(
            attenuationDistance = 1f,
            attenuationColor = floatArrayOf(0f, 0.5f, 1f),
        ).computeAbsorption()
        assertEquals((-kotlin.math.ln(1e-5)).toFloat(), clampedColorAbs[0], 1e-3f)
        assertEquals((-kotlin.math.ln(0.5)).toFloat(), clampedColorAbs[1], 1e-5f)
        assertEquals(0f, clampedColorAbs[2], 1e-5f)

        // Clamping out-of-range JSON values & omitting non-finite attenuationDistance in toGltfJson().
        val clamped = GltfMaterial.parseGltf(
            gltf(
                """{
                |"extensions":{
                |  "KHR_materials_transmission":{"transmissionFactor":1.8},
                |  "KHR_materials_volume":{"thicknessFactor":-0.5,"attenuationDistance":0.0,"attenuationColor":[-0.2,1.5,0.5]}
                |}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(1f, clamped.transmissionFactor, 0f)
        assertEquals(0f, clamped.thicknessFactor, 0f)
        assertTrue(clamped.attenuationDistance.isInfinite() && clamped.attenuationDistance > 0f)
        assertArrayEquals(floatArrayOf(0f, 1f, 0.5f), clamped.attenuationColor, 1e-5f)
        val clampedJson = clamped.toGltfJson()
        assertFalse("Infinite attenuationDistance must be omitted from JSON", clampedJson.contains("attenuationDistance"))
        val clampedRoundTrip = GltfMaterial.parseGltf(clampedJson)
        assertEquals(1f, clampedRoundTrip.transmissionFactor, 0f)
        assertTrue(clampedRoundTrip.attenuationDistance.isInfinite())

        // Fingerprint changes whenever transmission or volume parameters change.
        val defaultResolved = ResolvedPbr.resolve(null, null)
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(transmissionFactor = 0.5f).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(thicknessFactor = 0.25f).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), defaultResolved.copy(attenuationDistance = 1.5f).fingerprint())
        assertNotEquals(
            defaultResolved.fingerprint(),
            defaultResolved.copy(attenuationColor = floatArrayOf(0.5f, 0.8f, 1f)).fingerprint(),
        )
    }

    @Test
    fun referencedTextureIdsIncludesAllSlotsAndDeduplicates() {
        val baseTex = UUID.fromString("aaaaaaaa-0001-4000-8000-000000000001")
        val normalTex = UUID.fromString("aaaaaaaa-0002-4000-8000-000000000002")
        val specTex = UUID.fromString("aaaaaaaa-0003-4000-8000-000000000003")
        val specColorTex = UUID.fromString("aaaaaaaa-0004-4000-8000-000000000004")
        val transmissionTex = UUID.fromString("aaaaaaaa-0005-4000-8000-000000000005")
        val thicknessTex = UUID.fromString("aaaaaaaa-0006-4000-8000-000000000006")

        val material = GltfMaterial(
            textures = linkedMapOf(
                TextureSlot.BASE_COLOR to baseTex,
                TextureSlot.NORMAL to normalTex,
                TextureSlot.SPECULAR to specTex,
            ),
            specularTextureId = specTex,
            specularColorTextureId = specColorTex,
            transmissionTextureId = transmissionTex,
            thicknessTextureId = thicknessTex,
        )

        assertEquals(
            listOf(baseTex, normalTex, specTex, specColorTex, transmissionTex, thicknessTex),
            material.referencedTextureIds(),
        )
    }

    @Test
    fun resolvedPbrToGltfMaterialPreservesAllExtendedFieldsThroughGltfJson() {
        val baseTex = UUID.fromString("bbbbbbbb-0001-4000-8000-000000000001")
        val clearcoatTex = UUID.fromString("bbbbbbbb-0002-4000-8000-000000000002")
        val clearcoatNormalTex = UUID.fromString("bbbbbbbb-0005-4000-8000-000000000005")
        val transmissionTex = UUID.fromString("bbbbbbbb-0003-4000-8000-000000000003")
        val thicknessTex = UUID.fromString("bbbbbbbb-0004-4000-8000-000000000004")
        val transXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.25f)
        val thickXform = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 1.5f, scaleV = 0.5f, rotation = 0.5f)

        val base = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
            metallicFactor = 0.25f,
            roughnessFactor = 0.4f,
            textures = linkedMapOf(
                TextureSlot.BASE_COLOR to baseTex,
                TextureSlot.CLEARCOAT to clearcoatTex,
                TextureSlot.CLEARCOAT_NORMAL to clearcoatNormalTex,
            ),
            clearcoatFactor = 0.9f,
            clearcoatRoughnessFactor = 0.15f,
            clearcoatNormalScale = 0.75f,
            sheenColorFactor = floatArrayOf(0.9f, 0.5f, 0.2f),
            sheenRoughnessFactor = 0.35f,
            anisotropyStrength = 0.65f,
            anisotropyRotation = 1.1f,
            unlit = true,
            transmissionFactor = 0.8f,
            transmissionTextureId = transmissionTex,
            transmissionTextureTransform = transXform,
            thicknessFactor = 0.45f,
            thicknessTextureId = thicknessTex,
            thicknessTextureTransform = thickXform,
            attenuationDistance = 2.5f,
            attenuationColor = floatArrayOf(0.3f, 0.6f, 0.9f),
        )

        val projected = ResolvedPbr.resolve(base, MaterialOverride(roughnessFactor = 0.2f)).toGltfMaterial()
        val roundTripped = GltfMaterial.parseGltf(projected.toGltfJson())

        assertEquals(0.2f, roundTripped.roughnessFactor, 1e-5f)
        assertEquals(0.9f, roundTripped.clearcoatFactor, 1e-5f)
        assertEquals(0.15f, roundTripped.clearcoatRoughnessFactor, 1e-5f)
        assertEquals(0.75f, roundTripped.clearcoatNormalScale, 1e-5f)
        assertArrayEquals(floatArrayOf(0.9f, 0.5f, 0.2f), roundTripped.sheenColorFactor, 1e-5f)
        assertEquals(0.35f, roundTripped.sheenRoughnessFactor, 1e-5f)
        assertEquals(0.65f, roundTripped.anisotropyStrength, 1e-5f)
        assertEquals(1.1f, roundTripped.anisotropyRotation, 1e-5f)
        assertTrue(roundTripped.unlit)
        assertEquals(0.8f, roundTripped.transmissionFactor, 1e-5f)
        assertEquals(transmissionTex, roundTripped.transmissionTextureId)
        assertEquals(transXform, roundTripped.transmissionTextureTransform)
        assertEquals(0.45f, roundTripped.thicknessFactor, 1e-5f)
        assertEquals(thicknessTex, roundTripped.thicknessTextureId)
        assertEquals(thickXform, roundTripped.thicknessTextureTransform)
        assertEquals(2.5f, roundTripped.attenuationDistance, 1e-5f)
        assertArrayEquals(floatArrayOf(0.3f, 0.6f, 0.9f), roundTripped.attenuationColor, 1e-5f)
    }

    @Test
    fun iridescenceDiffuseTransmissionAndDispersionRoundTripLosslessly() {
        val iridTex = UUID.fromString("cccccccc-0001-4000-8000-000000000001")
        val iridThickTex = UUID.fromString("cccccccc-0002-4000-8000-000000000002")
        val dtTex = UUID.fromString("cccccccc-0003-4000-8000-000000000003")
        val dtColorTex = UUID.fromString("cccccccc-0004-4000-8000-000000000004")
        val iridXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.25f)
        val iridThickXform = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 1.5f, scaleV = 0.5f, rotation = 0.5f)
        val dtXform = TextureTransform(offsetU = 0.05f, offsetV = 0.15f, scaleU = 4f, scaleV = 2f, rotation = 0.75f)
        val dtColorXform = TextureTransform(offsetU = 0.2f, offsetV = 0.35f, scaleU = 0.5f, scaleV = 1.25f, rotation = 1.0f)

        val original = GltfMaterial(
            baseColor = floatArrayOf(0.9f, 0.85f, 0.8f, 1f),
            metallicFactor = 0.1f,
            roughnessFactor = 0.2f,
            textures = linkedMapOf(
                TextureSlot.BASE_COLOR to baseUuid,
                TextureSlot.IRIDESCENCE to iridTex,
                TextureSlot.IRIDESCENCE_THICKNESS to iridThickTex,
                TextureSlot.DIFFUSE_TRANSMISSION to dtTex,
                TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorTex,
            ),
            transforms = mapOf(
                TextureSlot.IRIDESCENCE to iridXform,
                TextureSlot.IRIDESCENCE_THICKNESS to iridThickXform,
                TextureSlot.DIFFUSE_TRANSMISSION to dtXform,
                TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorXform,
            ),
            iridescenceFactor = 0.85f,
            iridescenceIor = 1.45f,
            iridescenceThicknessMinimum = 150f,
            iridescenceThicknessMaximum = 550f,
            diffuseTransmissionFactor = 0.65f,
            diffuseTransmissionColorFactor = floatArrayOf(0.35f, 0.8f, 0.25f),
            dispersion = 0.75f,
        )

        assertEquals(
            listOf(baseUuid, iridTex, iridThickTex, dtTex, dtColorTex),
            original.referencedTextureIds(),
        )

        // JSON round-trip.
        val json = original.toGltfJson()
        assertTrue(json.contains("KHR_materials_iridescence"))
        assertTrue(json.contains("KHR_materials_diffuse_transmission"))
        assertTrue(json.contains("KHR_materials_dispersion"))
        val parsed = GltfMaterial.parseGltf(json)
        assertEquals(0.85f, parsed.iridescenceFactor, 1e-5f)
        assertEquals(1.45f, parsed.iridescenceIor, 1e-5f)
        assertEquals(150f, parsed.iridescenceThicknessMinimum, 1e-5f)
        assertEquals(550f, parsed.iridescenceThicknessMaximum, 1e-5f)
        assertEquals(iridTex, parsed.textures[TextureSlot.IRIDESCENCE])
        assertEquals(iridXform, parsed.transforms[TextureSlot.IRIDESCENCE])
        assertEquals(iridThickTex, parsed.textures[TextureSlot.IRIDESCENCE_THICKNESS])
        assertEquals(iridThickXform, parsed.transforms[TextureSlot.IRIDESCENCE_THICKNESS])
        assertEquals(0.65f, parsed.diffuseTransmissionFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.35f, 0.8f, 0.25f), parsed.diffuseTransmissionColorFactor, 1e-5f)
        assertEquals(dtTex, parsed.textures[TextureSlot.DIFFUSE_TRANSMISSION])
        assertEquals(dtXform, parsed.transforms[TextureSlot.DIFFUSE_TRANSMISSION])
        assertEquals(dtColorTex, parsed.textures[TextureSlot.DIFFUSE_TRANSMISSION_COLOR])
        assertEquals(dtColorXform, parsed.transforms[TextureSlot.DIFFUSE_TRANSMISSION_COLOR])
        assertEquals(0.75f, parsed.dispersion, 1e-5f)

        // Binary LLSD asset envelope round-trip (encodeAsset -> parseAsset).
        val assetRoundTripped = GltfMaterial.parseAsset(original.encodeAsset())
        assertEquals(0.85f, assetRoundTripped.iridescenceFactor, 1e-5f)
        assertEquals(1.45f, assetRoundTripped.iridescenceIor, 1e-5f)
        assertEquals(150f, assetRoundTripped.iridescenceThicknessMinimum, 1e-5f)
        assertEquals(550f, assetRoundTripped.iridescenceThicknessMaximum, 1e-5f)
        assertEquals(iridTex, assetRoundTripped.textures[TextureSlot.IRIDESCENCE])
        assertEquals(iridThickTex, assetRoundTripped.textures[TextureSlot.IRIDESCENCE_THICKNESS])
        assertEquals(0.65f, assetRoundTripped.diffuseTransmissionFactor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.35f, 0.8f, 0.25f), assetRoundTripped.diffuseTransmissionColorFactor, 1e-5f)
        assertEquals(dtTex, assetRoundTripped.textures[TextureSlot.DIFFUSE_TRANSMISSION])
        assertEquals(dtColorTex, assetRoundTripped.textures[TextureSlot.DIFFUSE_TRANSMISSION_COLOR])
        assertEquals(0.75f, assetRoundTripped.dispersion, 1e-5f)

        // ResolvedPbr projection + fingerprint sensitivity + extended-PBR flag (true for iridescence
        // textures per native Filament iridescence packing; false for diffuse-transmission-only).
        val resolved = ResolvedPbr.resolve(original, null)
        assertTrue(resolved.hasExtendedPbrTextures)
        val diffuseTransmissionOnly = ResolvedPbr.resolve(
            GltfMaterial(
                textures = mapOf(
                    TextureSlot.DIFFUSE_TRANSMISSION to dtTex,
                    TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorTex,
                ),
                diffuseTransmissionFactor = 0.65f,
            ),
            null,
        )
        assertFalse(diffuseTransmissionOnly.hasExtendedPbrTextures)
        val projected = resolved.toGltfMaterial()
        assertEquals(0.85f, projected.iridescenceFactor, 1e-5f)
        assertEquals(0.65f, projected.diffuseTransmissionFactor, 1e-5f)
        assertEquals(0.75f, projected.dispersion, 1e-5f)

        val defaultResolved = ResolvedPbr.resolve(GltfMaterial(), null)
        assertNotEquals(defaultResolved.fingerprint(), ResolvedPbr.resolve(GltfMaterial(iridescenceFactor = 0.5f), null).fingerprint())
        assertNotEquals(defaultResolved.fingerprint(), ResolvedPbr.resolve(GltfMaterial(iridescenceIor = 1.6f), null).fingerprint())
        assertNotEquals(
            defaultResolved.fingerprint(),
            ResolvedPbr.resolve(GltfMaterial(iridescenceThicknessMinimum = 200f), null).fingerprint(),
        )
        assertNotEquals(
            defaultResolved.fingerprint(),
            ResolvedPbr.resolve(GltfMaterial(iridescenceThicknessMaximum = 600f), null).fingerprint(),
        )
        assertNotEquals(
            defaultResolved.fingerprint(),
            ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0.4f), null).fingerprint(),
        )
        assertNotEquals(
            defaultResolved.fingerprint(),
            ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionColorFactor = floatArrayOf(0.2f, 0.8f, 0.4f)), null).fingerprint(),
        )
        assertNotEquals(defaultResolved.fingerprint(), ResolvedPbr.resolve(GltfMaterial(dispersion = 0.5f), null).fingerprint())
    }

    @Test
    fun iridescenceDiffuseTransmissionAndDispersionClampAndOmitDefaults() {
        val defaultJson = GltfMaterial().toGltfJson()
        assertFalse(defaultJson.contains("KHR_materials_iridescence"))
        assertFalse(defaultJson.contains("KHR_materials_diffuse_transmission"))
        assertFalse(defaultJson.contains("KHR_materials_dispersion"))

        val clamped = GltfMaterial.parseGltf(
            gltf(
                """{
                |"extensions":{
                |  "KHR_materials_iridescence":{
                |    "iridescenceFactor":2.5,
                |    "iridescenceIor":0.5,
                |    "iridescenceThicknessMinimum":-50.0,
                |    "iridescenceThicknessMaximum":-10.0
                |  },
                |  "KHR_materials_diffuse_transmission":{
                |    "diffuseTransmissionFactor":1.8,
                |    "diffuseTransmissionColorFactor":[-0.2,0.5,1.7]
                |  },
                |  "KHR_materials_dispersion":{
                |    "dispersion":-0.4
                |  }
                |}
                |}
                """.trimMargin(),
            ),
        )
        assertEquals(1f, clamped.iridescenceFactor, 0f)
        assertEquals(1f, clamped.iridescenceIor, 0f)
        assertEquals(0f, clamped.iridescenceThicknessMinimum, 0f)
        assertEquals(0f, clamped.iridescenceThicknessMaximum, 0f)
        assertEquals(1f, clamped.diffuseTransmissionFactor, 0f)
        assertArrayEquals(floatArrayOf(0f, 0.5f, 1f), clamped.diffuseTransmissionColorFactor, 1e-5f)
        assertEquals(0f, clamped.dispersion, 0f)
    }

    @Test
    fun equalsAndHashCodeCoverAllPbrExtensionFieldsAndFloatArrays() {
        val texA = UUID.fromString("cccccccc-0001-4000-8000-000000000001")
        val texB = UUID.fromString("cccccccc-0002-4000-8000-000000000002")
        val texC = UUID.fromString("cccccccc-0003-4000-8000-000000000003")
        val texD = UUID.fromString("cccccccc-0004-4000-8000-000000000004")
        val altTex = UUID.fromString("cccccccc-0005-4000-8000-000000000005")
        val xform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.25f)
        val altXform = TextureTransform(offsetU = 0.5f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.25f)

        val a = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
            emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
            ior = 1.6f,
            specularFactor = 0.75f,
            specularColorFactor = floatArrayOf(0.9f, 0.8f, 0.7f),
            specularTextureId = texA,
            specularTextureTransform = xform,
            specularColorTextureId = texB,
            specularColorTextureTransform = xform,
            clearcoatFactor = 0.5f,
            clearcoatRoughnessFactor = 0.2f,
            clearcoatNormalScale = 0.8f,
            sheenColorFactor = floatArrayOf(0.4f, 0.5f, 0.6f),
            sheenRoughnessFactor = 0.3f,
            anisotropyStrength = 0.6f,
            anisotropyRotation = 0.9f,
            unlit = true,
            transmissionFactor = 0.7f,
            transmissionTextureId = texC,
            transmissionTextureTransform = xform,
            thicknessFactor = 0.4f,
            thicknessTextureId = texD,
            thicknessTextureTransform = xform,
            attenuationDistance = 2.0f,
            attenuationColor = floatArrayOf(0.2f, 0.4f, 0.8f),
        )
        val b = a.copy(
            baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
            emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
            specularColorFactor = floatArrayOf(0.9f, 0.8f, 0.7f),
            sheenColorFactor = floatArrayOf(0.4f, 0.5f, 0.6f),
            attenuationColor = floatArrayOf(0.2f, 0.4f, 0.8f),
        )

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())

        val mutatedVariants = listOf(
            a.copy(ior = 1.33f),
            a.copy(specularFactor = 0.2f),
            a.copy(specularColorFactor = floatArrayOf(0.1f, 0.8f, 0.7f)),
            a.copy(specularTextureId = altTex),
            a.copy(specularTextureTransform = altXform),
            a.copy(specularColorTextureId = altTex),
            a.copy(specularColorTextureTransform = altXform),
            a.copy(clearcoatFactor = 0.1f),
            a.copy(clearcoatRoughnessFactor = 0.9f),
            a.copy(clearcoatNormalScale = 0.2f),
            a.copy(sheenColorFactor = floatArrayOf(0.9f, 0.5f, 0.6f)),
            a.copy(sheenRoughnessFactor = 0.8f),
            a.copy(anisotropyStrength = 0.1f),
            a.copy(anisotropyRotation = 0.1f),
            a.copy(unlit = false),
            a.copy(transmissionFactor = 0.1f),
            a.copy(transmissionTextureId = altTex),
            a.copy(transmissionTextureTransform = altXform),
            a.copy(thicknessFactor = 0.9f),
            a.copy(thicknessTextureId = altTex),
            a.copy(thicknessTextureTransform = altXform),
            a.copy(attenuationDistance = 5.0f),
            a.copy(attenuationColor = floatArrayOf(0.9f, 0.4f, 0.8f)),
        )
        for (variant in mutatedVariants) {
            assertNotEquals(a, variant)
        }
    }
}

package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.LlsdBinary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM benchmark for glTF 2.0 PBR material asset parsing ([GltfMaterial.parseAsset]),
 * 0x4175 override payload decoding ([parseOverridePayload]), render-material extra params
 * ([parseRenderMaterialParams]), and [ResolvedPbr.resolve] + [ResolvedPbr.fingerprint].
 */
class GltfMaterialBenchmarkTest {

    private fun buildMaterialAssetBytes(variant: Int): ByteArray {
        val ormUuid = UUID(0x2000L + variant, 0x3000L + variant)
        val material = GltfMaterial(
            baseColor = floatArrayOf(0.85f, 0.75f, 0.65f, 1.0f),
            metallicFactor = 0.25f + (variant % 4) * 0.15f,
            roughnessFactor = 0.4f + (variant % 3) * 0.15f,
            emissive = floatArrayOf(0.05f, 0.08f, 0.12f),
            alphaMode = if (variant % 3 == 0) AlphaMode.MASK else AlphaMode.OPAQUE,
            alphaCutoff = 0.45f,
            doubleSided = variant % 2 == 0,
            textures = mapOf(
                TextureSlot.BASE_COLOR to UUID(0x1000L + variant, 0x1111L + variant),
                TextureSlot.NORMAL to UUID(0x1200L + variant, 0x1333L + variant),
                TextureSlot.METALLIC_ROUGHNESS to ormUuid,
                TextureSlot.OCCLUSION to ormUuid,
                TextureSlot.EMISSIVE to UUID(0x1400L + variant, 0x1555L + variant),
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransform(
                    offsetU = 0.1f * (variant % 5),
                    offsetV = 0.05f * (variant % 5),
                    scaleU = 2.0f,
                    scaleV = 2.0f,
                    rotation = 0.25f,
                ),
                TextureSlot.METALLIC_ROUGHNESS to TextureTransform(scaleU = 2.0f, scaleV = 2.0f),
                TextureSlot.OCCLUSION to TextureTransform(scaleU = 2.0f, scaleV = 2.0f),
            ),
            normalScale = 1.2f,
            occlusionStrength = 0.85f,
            emissiveStrength = 1.5f,
        )
        val envelope = mapOf(
            "version" to "1.1",
            "type" to GltfMaterial.ASSET_TYPE,
            "data" to material.toGltfJson(),
        )
        return LlsdBinary.encode(envelope, includeSentinel = true)
    }

    private fun buildOverridePayloadBytes(localId: Int): ByteArray {
        val sb = StringBuilder(512)
        sb.append("{'id':i").append(localId).append(",'te':[i0,i1,i2,i3],'od':[")
        for (face in 0 until 4) {
            if (face > 0) sb.append(',')
            sb.append("{'bc':[r0.9,r0.8,r0.7,r1.0],'mf':r0.5,'rf':r0.35,'am':i2,'ac':r0.4,'ds':true,")
            sb.append("'tex':[u00000000-0000-0000-0000-00000000010").append(face)
            sb.append(",!,u00000000-0000-0000-0000-00000000020").append(face).append(",!],")
            sb.append("'ti':[{'o':[r0.1,r0.2],'s':[r1.5,r1.5],'r':r0.15},!,{'s':[r2.0,r2.0]},!]}")
        }
        sb.append("]}")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    @Test
    fun benchmarkGltfMaterialDecodeAndOverrideResolution() {
        val assets = List(10) { idx -> buildMaterialAssetBytes(idx) }
        val overridePayloads = List(10) { idx -> buildOverridePayloadBytes(1000 + idx) }
        val renderMaterialBytes = renderMaterialPayload(
            List(8) { face -> UUID(0x4000L + face, 0x5000L + face) },
        )

        val baseMaterials = assets.map { GltfMaterial.parseAsset(it) }
        val parsedOverrides = overridePayloads.map { parseOverridePayload(it) }
        val faceIds = parseRenderMaterialParams(renderMaterialBytes)
        assertEquals(8, faceIds.size)
        assertEquals(4, parsedOverrides[0].faces.size)
        val initialResolved = ResolvedPbr.resolve(baseMaterials[0], parsedOverrides[0].faces[0].second)
        assertNotEquals(0, initialResolved.fingerprint())

        val warmupRounds = 12
        val sampleCount = 30

        repeat(warmupRounds) {
            for (i in assets.indices) {
                val m = GltfMaterial.parseAsset(assets[i])
                val o = parseOverridePayload(overridePayloads[i])
                for ((_, ov) in o.faces) {
                    assertNotEquals(0, ResolvedPbr.resolve(m, ov).fingerprint())
                }
            }
        }

        val decodeSamplesNs = LongArray(sampleCount)
        val resolveSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0L

        for (s in 0 until sampleCount) {
            val tDecode0 = System.nanoTime()
            repeat(5) {
                for (i in assets.indices) {
                    val mat = GltfMaterial.parseAsset(assets[i])
                    val ov = parseOverridePayload(overridePayloads[i])
                    val ids = parseRenderMaterialParams(renderMaterialBytes)
                    val sample = mat.textures.size + ov.faces.size + ids.size
                    blackhole.consume(sample)
                    checksum += sample
                }
            }
            decodeSamplesNs[s] = System.nanoTime() - tDecode0

            val tResolve0 = System.nanoTime()
            repeat(125) { iter ->
                val base = baseMaterials[iter % baseMaterials.size]
                val faces = parsedOverrides[iter % parsedOverrides.size].faces
                for ((_, ov) in faces) {
                    val resolved = ResolvedPbr.resolve(base, ov)
                    val fp = resolved.fingerprint().toLong() and 0xFFFFL
                    blackhole.consume(fp)
                    checksum += fp
                }
            }
            resolveSamplesNs[s] = System.nanoTime() - tResolve0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected non-zero checksum", checksum != 0L)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "GltfMaterialBenchmarkTest",
            metric = "parse_gltf_material_50ops",
            samplesNanos = decodeSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "GltfMaterialBenchmarkTest",
            metric = "resolve_pbr_override_500ops",
            samplesNanos = resolveSamplesNs,
            unit = "ms",
        )
    }
}

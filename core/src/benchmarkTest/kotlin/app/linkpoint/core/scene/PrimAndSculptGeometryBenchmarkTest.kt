package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.J2kDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM benchmark for procedural prim tessellation ([PrimVolume.build]), triangle splitting
 * ([PrimMesh.triangulated]), and sculpt map mesh generation ([Sculpt.build]).
 */
class PrimAndSculptGeometryBenchmarkTest {

    private fun buildDeterministicPrimShapes(): List<PrimParams> = listOf(
        PrimParams(), // Default unit box
        PrimParams(profileCurve = 0), // Cylinder
        PrimParams(profileCurve = 0, profileHollow = 0.5f, profileBegin = 0.2f), // Cut hollow cylinder
        PrimParams(pathCurve = 0x20, profileCurve = 5), // Full sphere
        PrimParams(pathCurve = 0x20, profileCurve = 5, profileEnd = 0.5f), // Bottom hemisphere
        PrimParams(pathCurve = 0x20, profileCurve = 5, profileBegin = 0.5f), // Top hemisphere
        PrimParams(
            pathCurve = 0x20,
            profileCurve = 5,
            profileBegin = 0.2f,
            profileEnd = 0.8f,
            profileHollow = 0.4f,
        ), // Hollow dimpled sphere
        PrimParams(
            pathCurve = 0x20,
            profileCurve = 5,
            pathBegin = 0.25f,
            pathEnd = 0.75f,
            profileHollow = 0.4f,
        ), // Hollow path-cut sphere
        PrimParams(pathCurve = 0x20, profileCurve = 0, pathScaleX = 1f, pathScaleY = 0.25f), // Torus
        PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            pathScaleX = 1f,
            pathScaleY = 0.25f,
            pathBegin = 0.25f,
            pathEnd = 0.75f,
            profileHollow = 0.4f,
        ), // Cut hollow torus
        PrimParams(
            profileCurve = 3,
            twistBegin = -0.35f,
            twist = 0.75f,
            pathScaleX = 0.6f,
            pathScaleY = 0.8f,
        ), // Twisted tapered triangular prism
        PrimParams(
            pathCurve = 0x20,
            profileCurve = 1,
            pathScaleX = 1f,
            pathScaleY = 0.35f,
            revolutions = 1.5f,
            profileHollow = 0.3f,
        ), // Multi-revolution hollow square tube
    )

    @Test
    fun benchmarkPrimVolumeBuildAndTriangulate() {
        val shapes = buildDeterministicPrimShapes()
        val prebuiltMeshes = shapes.map { params -> PrimVolume.build(params, detail = 16) }
        assertEquals(12, prebuiltMeshes.size)
        assertTrue(prebuiltMeshes.all { mesh -> mesh.faces.isNotEmpty() && mesh.bounds() != null })

        val sanityTri = prebuiltMeshes.first().triangulated()
        assertTrue(sanityTri.faces.size >= 16)

        // Warmup JIT thoroughly so C2 compilation completes before timed sampling.
        repeat(45) {
            for (params in shapes) {
                val mesh = PrimVolume.build(params, detail = 24)
                assertTrue(mesh.faces.isNotEmpty())
            }
            for (mesh in prebuiltMeshes) {
                val tri = mesh.triangulated()
                assertTrue(tri.faces.isNotEmpty())
            }
        }

        val sampleCount = 40
        val buildSamplesNs = LongArray(sampleCount)
        val triangulateSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var buildChecksum = 0.0
        var triChecksum = 0.0

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            for (params in shapes) {
                val mesh = PrimVolume.build(params, detail = 24)
                val firstFace = mesh.faces[0]
                val sample = firstFace.positions[0] + firstFace.vertexCount
                blackhole.consume(sample)
                buildChecksum += sample
            }
            buildSamplesNs[s] = System.nanoTime() - t0
        }

        for (s in 0 until sampleCount) {
            val t1 = System.nanoTime()
            for (mesh in prebuiltMeshes) {
                val tri = mesh.triangulated()
                val sample = tri.faces.size + tri.faces[0].positions[0]
                blackhole.consume(sample)
                triChecksum += sample
            }
            triangulateSamplesNs[s] = System.nanoTime() - t1
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite prim build checksum", buildChecksum.isFinite() && buildChecksum > 0.0)
        assertTrue("Expected finite prim triangulate checksum", triChecksum.isFinite() && triChecksum > 0.0)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "prim_volume_build_12_shapes",
            samplesNanos = buildSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "prim_mesh_triangulated_12_shapes",
            samplesNanos = triangulateSamplesNs,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkSculptBuildFromMockAsset() {
        val stream = javaClass.classLoader.getResourceAsStream("mock/sculpt_sphere.j2k")
        assertNotNull("Expected mock/sculpt_sphere.j2k fixture on benchmarkTest classpath", stream)
        val codestream = stream!!.use { it.readBytes() }
        assertTrue("Expected non-empty sculpt_sphere.j2k fixture", codestream.isNotEmpty())

        val sculptImage = J2kDecoder.decode(codestream, discardLevels = 0)
        assertTrue(sculptImage.width >= 2 && sculptImage.height >= 2)

        // Cover all four Second Life sculpt topologies (sphere, torus, plane, cylinder) plus
        // mirrored (0x80) and inverted (0x40) flag combinations.
        val sculptTypes = intArrayOf(1, 2, 3, 4, 1 or 0x80, 2 or 0x40)
        val batchesPerSample = 4

        val sanityFace = Sculpt.build(sculptImage, sculptType = 1)
        assertTrue(sanityFace.vertexCount > 64)
        assertTrue(sanityFace.normals.all { it.isFinite() })

        // Warmup JIT thoroughly so C2 compilation completes before timed sampling.
        repeat(60) {
            for (type in sculptTypes) {
                val face = Sculpt.build(sculptImage, sculptType = type)
                assertTrue(face.indices.isNotEmpty())
            }
        }

        val sampleCount = 40
        val sculptSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0.0

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            repeat(batchesPerSample) {
                for (type in sculptTypes) {
                    val face = Sculpt.build(sculptImage, sculptType = type)
                    val sample = face.vertexCount + face.normals[0] + face.positions[0]
                    blackhole.consume(sample)
                    checksum += sample
                }
            }
            sculptSamplesNs[s] = System.nanoTime() - t0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite sculpt checksum", checksum.isFinite() && checksum > 0.0)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "sculpt_build_4_topologies",
            samplesNanos = sculptSamplesNs,
            unit = "ms",
        )
    }

    private companion object {
        const val SUITE = "PrimAndSculptGeometryBenchmarkTest"
    }
}

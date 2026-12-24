package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.DisplacerCut
import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.math.abs

class WaterLodGridAndWaveDisplacementTest {

    private fun materialsDir(): File {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it) },
            File("materials"),
            File("../materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun rawMat(name: String): String {
        val f = File(materialsDir(), name)
        assertTrue("$name missing under ${materialsDir()}", f.isFile)
        return f.readText()
    }

    private fun expandedMat(name: String): String {
        val dir = materialsDir()
        return MatFileParser.expandIncludes(rawMat(name)) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test
    fun lodGridFitsUshortCoversFullRegionAndHasDenseInnerSpacing() {
        val mesh = WaterLodGrid.build()

        assertTrue("vertexCount must be positive", mesh.vertexCount > 0)
        assertTrue(
            "vertexCount (${mesh.vertexCount}) must be < 65,535 for USHORT indices",
            mesh.vertexCount < WaterLodGrid.MAX_USHORT_VERTICES,
        )
        assertEquals(mesh.vertexCount * 3, mesh.positions.size)
        assertEquals(mesh.indexCount, mesh.indices.size)
        assertEquals("indexCount must be a multiple of 3", 0, mesh.indexCount % 3)

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until mesh.vertexCount) {
            val x = mesh.positions[i * 3]
            val y = mesh.positions[i * 3 + 1]
            val z = mesh.positions[i * 3 + 2]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            assertEquals("all local vertices must lie at z = 0", 0f, z, 0f)
        }
        assertEquals(-WaterLodGrid.MAX_RADIUS_METERS, minX, 0f)
        assertEquals(WaterLodGrid.MAX_RADIUS_METERS, maxX, 0f)
        assertEquals(-WaterLodGrid.MAX_RADIUS_METERS, minY, 0f)
        assertEquals(WaterLodGrid.MAX_RADIUS_METERS, maxY, 0f)

        // Verify 0.5m spacing in the inner core and <= 1.0m spacing within 32m.
        assertEquals(0.5f, WaterLodGrid.RINGS[0].stepMeters, 1e-6f)
        assertEquals(16, WaterLodGrid.RINGS[0].outerRadiusMeters)
        assertEquals(1.0f, WaterLodGrid.RINGS[1].stepMeters, 1e-6f)
        assertEquals(32, WaterLodGrid.RINGS[1].outerRadiusMeters)
        assertEquals(WaterLodGrid.MAX_RADIUS_METERS, WaterLodGrid.RINGS.last().outerRadiusMeters.toFloat(), 1e-6f)

        // Quantized snap step must be an exact integer multiple of every active displaced ring step (<= 256m).
        for (ring in WaterLodGrid.RINGS) {
            if (ring.outerRadiusMeters <= 256) {
                val ratio = WaterLodGrid.SNAP_STEP_METERS / ring.stepMeters
                assertEquals(
                    "SNAP_STEP_METERS must be an integer multiple of ring step ${ring.stepMeters}m",
                    kotlin.math.round(ratio),
                    ratio,
                    1e-6f,
                )
            }
        }
    }

    @Test
    fun lodGridIsWatertightWithZeroTJunctionsAndPositiveCcwWinding() {
        val mesh = WaterLodGrid.build()
        val triCount = mesh.indexCount / 3
        val halfEdges = HashSet<Long>(triCount * 3)
        var totalArea = 0.0

        fun packHalfEdge(u: Int, v: Int): Long = (u.toLong() shl 32) or (v.toLong() and 0xFFFF_FFFFL)

        for (t in 0 until triCount) {
            val a = mesh.indices[t * 3].toInt() and 0xFFFF
            val b = mesh.indices[t * 3 + 1].toInt() and 0xFFFF
            val c = mesh.indices[t * 3 + 2].toInt() and 0xFFFF
            assertTrue("index a in range", a in 0 until mesh.vertexCount)
            assertTrue("index b in range", b in 0 until mesh.vertexCount)
            assertTrue("index c in range", c in 0 until mesh.vertexCount)

            val ax = mesh.positions[a * 3].toDouble()
            val ay = mesh.positions[a * 3 + 1].toDouble()
            val bx = mesh.positions[b * 3].toDouble()
            val by = mesh.positions[b * 3 + 1].toDouble()
            val cx = mesh.positions[c * 3].toDouble()
            val cy = mesh.positions[c * 3 + 1].toDouble()

            val cross = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            assertTrue("triangle $t must have positive CCW area, got $cross", cross > 0.0)
            totalArea += cross * 0.5

            assertTrue("duplicate half-edge $a->$b", halfEdges.add(packHalfEdge(a, b)))
            assertTrue("duplicate half-edge $b->$c", halfEdges.add(packHalfEdge(b, c)))
            assertTrue("duplicate half-edge $c->$a", halfEdges.add(packHalfEdge(c, a)))
        }

        val expectedArea = (2.0 * WaterLodGrid.MAX_RADIUS_METERS) * (2.0 * WaterLodGrid.MAX_RADIUS_METERS)
        assertEquals("total triangulated area must cover the full square exactly", expectedArea, totalArea, 1e-3)

        // Every half-edge without a matching twin must lie on the outer perimeter (|x| == 1536 or |y| == 1536).
        // Any T-junction or crack along an interior ring seam produces unmatched interior half-edges.
        var boundaryEdgeCount = 0
        for (he in halfEdges) {
            val u = (he ushr 32).toInt()
            val v = (he and 0xFFFF_FFFFL).toInt()
            if (packHalfEdge(v, u) !in halfEdges) {
                boundaryEdgeCount++
                val ux = mesh.positions[u * 3]
                val uy = mesh.positions[u * 3 + 1]
                val vx = mesh.positions[v * 3]
                val vy = mesh.positions[v * 3 + 1]
                val onOuterPerimeter =
                    (abs(ux) == WaterLodGrid.MAX_RADIUS_METERS && abs(vx) == WaterLodGrid.MAX_RADIUS_METERS && ux == vx) ||
                        (abs(uy) == WaterLodGrid.MAX_RADIUS_METERS && abs(vy) == WaterLodGrid.MAX_RADIUS_METERS && uy == vy)
                assertTrue(
                    "unmatched interior edge ($ux,$uy)->($vx,$vy) indicates a T-junction or seam crack",
                    onOuterPerimeter,
                )
            }
        }
        // Outermost ring has step 64m -> 48 segments per side -> 4 * 48 = 192 outer boundary edges.
        assertEquals(192, boundaryEdgeCount)
    }

    @Test
    fun boundingBoxEnclosesPeakWaveDisplacement() {
        val sumWaveAmplitude = 0.5f + 0.5f + 0.3f + 0.4f
        val peakHighEndDisplacement = sumWaveAmplitude * WaterMaterialDriver.HIGH_END_WAVE_DISPLACEMENT_SCALE
        assertTrue(
            "bounding box half-height (${WaterLodGrid.BOUNDING_BOX_HALF_HEIGHT}m) must exceed peak displacement ($peakHighEndDisplacement m)",
            WaterLodGrid.BOUNDING_BOX_HALF_HEIGHT > peakHighEndDisplacement,
        )
        assertTrue(
            "bounding box half-height must be expanded beyond legacy 1.0m quad height",
            WaterLodGrid.BOUNDING_BOX_HALF_HEIGHT > 1.0f,
        )
    }

    @Test
    fun waveDisplacementDefaultsAreZeroAndTierGatingScalesMonotonically() {
        assertEquals(0f, WaterMaterialDriver.DEFAULT_WAVE_DISPLACEMENT_SCALE, 0f)

        val defaultParams = WaterSurfaceParams(
            fogColorR = 0.2f,
            fogColorG = 0.4f,
            fogColorB = 0.5f,
            fogDensity = 0.1f,
            fogModifier = 1.0,
            fresnelScale = 0.4f,
            fresnelOffset = 0.5f,
            timeSeconds = 0f,
            pixelAngle = 0.001f,
            waterHeight = 20f,
            waveDir1X = 1f,
            waveDir1Y = 0f,
            waveDir2X = 0f,
            waveDir2Y = 1f,
            normalScaleMapX = 1f,
            normalScaleMapY = 1f,
            normalScaleMapZ = 1f,
            normalMapCurrent = UUID(0L, 0L),
            blurMultiplier = 0.04,
            refractionAbove = 0.03f,
            refractionBelow = 0.02f,
            displacerTarget = DisplacerCut.PRIMS,
        )
        assertEquals("WaterSurfaceParams must default waveDisplacementScale to 0.0 for water prims", 0f, defaultParams.waveDisplacementScale, 0f)
        assertFalse("WaterSurfaceParams must default waterCameraFollow to false for water prims", defaultParams.waterCameraFollow)

        val constrained = WaterMaterialDriver.waveDisplacementScaleForTier(DeviceTier.CONSTRAINED)
        val standard = WaterMaterialDriver.waveDisplacementScaleForTier(DeviceTier.STANDARD)
        val highEnd = WaterMaterialDriver.waveDisplacementScaleForTier(DeviceTier.HIGH_END)
        assertEquals("CONSTRAINED tier must disable vertex wave displacement", 0f, constrained, 0f)
        assertTrue("STANDARD tier must enable moderate wave displacement", standard > 0f)
        assertTrue("HIGH_END tier must exceed STANDARD wave displacement", highEnd > standard)
    }

    @Test
    fun allThreeWaterMaterialsShareVertexWaveContractAndPreserveGuardrails() {
        val samplerRegex = Regex("""\{\s*type\s*:\s*sampler""")
        val texFetchRegex = Regex("""\btexture(?:Lod)?\s*\(""")

        for (name in listOf("water.mat", "water_lit.mat", "underwater.mat")) {
            val raw = rawMat(name)
            val expanded = expandedMat(name)
            val parsed = MatFileParser.parse(expanded)

            assertTrue("$name must declare uWaveDisplacementScale with default 0.0", raw.contains("{ type : float,  name : uWaveDisplacementScale, default : 0.0 }"))
            assertTrue("$name must declare uWaterCameraFollow with default 0.0", raw.contains("{ type : float,  name : uWaterCameraFollow, default : 0.0 }"))
            assertTrue("$name must include shared water_vertex_waves.glsl", raw.contains("//!include water_vertex_waves.glsl"))
            assertFalse("$name must keep ssr out of variantFilter", "ssr" in parsed.variantFilter)

            val vertexCode = parsed.vertexCode
            assertNotNull("$name must define vertex block", vertexCode)
            assertTrue("$name vertex stage must call computeWaterVertexWorldPosition", vertexCode!!.contains("computeWaterVertexWorldPosition(getPosition().xy)"))
            assertTrue("$name vertex stage must snap using getWorldCameraPosition().xy", vertexCode.contains("getWorldCameraPosition().xy"))
            assertTrue("$name vertex stage must clamp to region water bounds", vertexCode.contains("clamp(localPos + snappedOrigin, vec2(WATER_BOUNDS_MIN), vec2(WATER_BOUNDS_MAX))"))
            assertTrue("$name vertex stage must gate displacement by uWaveDisplacementScale", vertexCode.contains("materialParams.uWaveDisplacementScale"))
            assertTrue("$name vertex stage must attenuate displacement across outer rings", vertexCode.contains("1.0 - smoothstep(WATER_ATTEN_START, WATER_ATTEN_END, distFromCam)"))
            assertFalse("$name vertex stage must use zero texture fetches", texFetchRegex.containsMatchIn(vertexCode))

            val samplerCount = samplerRegex.findAll(expanded).count()
            if (name == "underwater.mat") {
                assertEquals("underwater.mat must remain texture-free (0 samplers)", 0, samplerCount)
                assertTrue("underwater.mat must declare uTime", raw.contains("{ type : float,  name : uTime, default : 0.0 }"))
                assertTrue("underwater.mat must declare uDynamicWaves", raw.contains("{ type : float,  name : uDynamicWaves, default : 1.0 }"))
                assertTrue("underwater.mat must declare uFrequency", raw.contains("{ type : float4, name : uFrequency }"))
                assertTrue("underwater.mat must declare uPhase", raw.contains("{ type : float4, name : uPhase }"))
                assertTrue("underwater.mat must declare uAmplitude", raw.contains("{ type : float4, name : uAmplitude }"))
                assertTrue("underwater.mat must declare uDirection01", raw.contains("{ type : float4, name : uDirection01 }"))
                assertTrue("underwater.mat must declare uDirection23", raw.contains("{ type : float4, name : uDirection23 }"))
            } else {
                assertTrue("$name must preserve the 7-sampler ceiling, found $samplerCount", samplerCount <= 7)
            }
        }
    }
}

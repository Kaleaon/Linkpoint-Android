package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier
import app.linkpoint.core.env.RegionWaterMeshConfig
import app.linkpoint.core.env.RegionWaterMeshPolicy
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
    fun cameraFollowPreservesFixedPerimeterAndPositiveAreaAtRegionEdges() {
        val mesh = WaterLodGrid.build()
        val radius = WaterLodGrid.MAX_RADIUS_METERS.toDouble()
        val step = WaterLodGrid.SNAP_STEP_METERS.toDouble()
        val inner = 256.0
        val min = 128.0 - radius
        val max = 128.0 + radius
        val expectedArea = (max - min) * (max - min)

        // CPU reference for the shared shader's per-axis piecewise-linear map.
        // The shader-source contract below pins the identical branch equations.
        fun snap(camera: Double): Double = (kotlin.math.floor(camera / step + 0.5) * step)
            .coerceIn(min + inner + step, max - inner - step)

        fun mapAxis(local: Double, origin: Double): Double = when {
            local < -inner -> min + (origin - inner - min) * ((local + radius) / (radius - inner))
            local > inner -> origin + inner + (max - origin - inner) * ((local - inner) / (radius - inner))
            else -> local + origin
        }

        val cameraCenters = listOf(
            0.0 to 256.0,
            256.0 to 0.0,
            128.0 to 128.0,
            4.0 to 252.0,
            min to min,
            max to max,
            -4096.0 to 4096.0,
            4096.0 to -4096.0,
        )
        val localCoordinates = mesh.positions.asSequence().chunked(3).map { it[0].toDouble() }.distinct().sorted().toList()
        for ((cameraX, cameraY) in cameraCenters) {
            val ox = snap(cameraX)
            val oy = snap(cameraY)
            for (origin in listOf(ox, oy)) {
                val mapped = localCoordinates.map { mapAxis(it, origin) }
                assertEquals("negative perimeter at camera $cameraX,$cameraY", min, mapped.first(), 1e-6)
                assertEquals("positive perimeter at camera $cameraX,$cameraY", max, mapped.last(), 1e-6)
                assertTrue("axis mapping must be strictly increasing", mapped.zipWithNext().all { (a, b) -> a < b })
                assertEquals("inner lattice origin", origin, mapAxis(0.0, origin), 0.0)
                assertEquals("inner lattice negative edge", origin - inner, mapAxis(-inner, origin), 0.0)
                assertEquals("inner lattice positive edge", origin + inner, mapAxis(inner, origin), 0.0)
            }

            // Every triangle shares the same monotone coordinate mapping, including seam midpoints.
            val xs = DoubleArray(mesh.vertexCount) { i -> mapAxis(mesh.positions[i * 3].toDouble(), ox) }
            val ys = DoubleArray(mesh.vertexCount) { i -> mapAxis(mesh.positions[i * 3 + 1].toDouble(), oy) }
            var area = 0.0
            for (i in mesh.indices.indices step 3) {
                val a = mesh.indices[i].toInt() and 0xFFFF
                val b = mesh.indices[i + 1].toInt() and 0xFFFF
                val c = mesh.indices[i + 2].toInt() and 0xFFFF
                val twiceArea = (xs[b] - xs[a]) * (ys[c] - ys[a]) - (ys[b] - ys[a]) * (xs[c] - xs[a])
                assertTrue("camera $cameraX,$cameraY triangle ${i / 3} collapsed or inverted", twiceArea > 0.0)
                area += twiceArea * 0.5
            }
            assertEquals("camera $cameraX,$cameraY must cover exactly the old water square", expectedArea, area, 1e-3)
        }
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
    fun flatQuadHasFourVerticesTwoCcwTrianglesZeroZAndRegionBounds() {
        val quad = WaterLodGrid.buildFlatQuad()
        val lo = 128f - 1536f
        val hi = 128f + 1536f

        assertEquals(4, quad.vertexCount)
        assertEquals(6, quad.indexCount)
        assertEquals(4 * 3, quad.positions.size)
        assertEquals(6, quad.indices.size)
        assertEquals(lo, WaterLodGrid.REGION_BOUNDS_MIN_METERS, 0f)
        assertEquals(hi, WaterLodGrid.REGION_BOUNDS_MAX_METERS, 0f)

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until quad.vertexCount) {
            val x = quad.positions[i * 3]
            val y = quad.positions[i * 3 + 1]
            val z = quad.positions[i * 3 + 2]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            assertEquals("flat quad vertices must lie at z = 0", 0f, z, 0f)
        }
        assertEquals(lo, minX, 0f)
        assertEquals(hi, maxX, 0f)
        assertEquals(lo, minY, 0f)
        assertEquals(hi, maxY, 0f)

        var totalArea = 0.0
        for (t in 0 until quad.indexCount / 3) {
            val a = quad.indices[t * 3].toInt() and 0xFFFF
            val b = quad.indices[t * 3 + 1].toInt() and 0xFFFF
            val c = quad.indices[t * 3 + 2].toInt() and 0xFFFF
            assertTrue("index a in range", a in 0 until quad.vertexCount)
            assertTrue("index b in range", b in 0 until quad.vertexCount)
            assertTrue("index c in range", c in 0 until quad.vertexCount)

            val ax = quad.positions[a * 3].toDouble()
            val ay = quad.positions[a * 3 + 1].toDouble()
            val bx = quad.positions[b * 3].toDouble()
            val by = quad.positions[b * 3 + 1].toDouble()
            val cx = quad.positions[c * 3].toDouble()
            val cy = quad.positions[c * 3 + 1].toDouble()
            val cross = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            assertTrue("flat quad triangle $t must have positive CCW winding, got $cross", cross > 0.0)
            totalArea += cross * 0.5
        }

        val expectedArea = (hi - lo).toDouble() * (hi - lo).toDouble()
        assertEquals("flat quad must cover exact region water square", expectedArea, totalArea, 1e-3)
    }

    @Test
    fun regionWaterTierTransitionsSwapBuffersOnlyAcrossFlatAndLodBoundary() {
        data class FakeBuffers(val id: Int, val vertexCount: Int, val indexCount: Int)

        var nextId = 1
        val uploaded = mutableListOf<FakeBuffers>()
        val bound = mutableListOf<Pair<FakeBuffers, Int>>()
        val destroyed = mutableListOf<FakeBuffers>()

        fun upload(mesh: WaterLodGrid.Mesh): FakeBuffers = FakeBuffers(nextId++, mesh.vertexCount, mesh.indexCount).also { uploaded.add(it) }

        val state = RegionWaterMeshTierState<FakeBuffers>(DeviceTier.CONSTRAINED)
        val initial = state.initialize(::upload)

        assertFalse("CONSTRAINED must use flat quad, not LOD grid", state.usesLodGrid)
        assertFalse("CONSTRAINED must disable uWaterCameraFollow", state.waterCameraFollow)
        assertEquals(0f, state.waveDisplacementScale, 0f)
        assertEquals(4, initial.vertexCount)
        assertEquals(6, state.indexCount)
        assertEquals(1, uploaded.size)
        assertTrue(destroyed.isEmpty())

        // Same-tier update is a no-op.
        assertFalse(
            state.updateDeviceTier(
                tier = DeviceTier.CONSTRAINED,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertEquals(1, uploaded.size)
        assertTrue(bound.isEmpty())

        // CONSTRAINED -> STANDARD swaps flat quad to 8-ring LOD grid and destroys flat quad buffers.
        assertTrue(
            state.updateDeviceTier(
                tier = DeviceTier.STANDARD,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertTrue("STANDARD must use LOD grid", state.usesLodGrid)
        assertTrue("STANDARD must enable uWaterCameraFollow", state.waterCameraFollow)
        assertEquals(WaterMaterialDriver.STANDARD_WAVE_DISPLACEMENT_SCALE, state.waveDisplacementScale, 0f)
        val lodBuffers = state.buffers!!
        assertTrue("LOD grid must have many more vertices than flat quad", lodBuffers.vertexCount > 4)
        assertEquals(lodBuffers.indexCount, state.indexCount)
        assertEquals(listOf(lodBuffers to lodBuffers.indexCount), bound)
        assertEquals(listOf(initial), destroyed)

        // STANDARD -> HIGH_END updates displacement scale without swapping buffers.
        assertTrue(
            state.updateDeviceTier(
                tier = DeviceTier.HIGH_END,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertTrue(state.usesLodGrid)
        assertTrue(state.waterCameraFollow)
        assertEquals(WaterMaterialDriver.HIGH_END_WAVE_DISPLACEMENT_SCALE, state.waveDisplacementScale, 0f)
        assertEquals("STANDARD -> HIGH_END must keep the same LOD buffers", lodBuffers, state.buffers)
        assertEquals(2, uploaded.size)
        assertEquals(1, bound.size)
        assertEquals(1, destroyed.size)

        // HIGH_END -> CONSTRAINED swaps back to flat quad and destroys LOD buffers.
        assertTrue(
            state.updateDeviceTier(
                tier = DeviceTier.CONSTRAINED,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertFalse(state.usesLodGrid)
        assertFalse(state.waterCameraFollow)
        assertEquals(0f, state.waveDisplacementScale, 0f)
        val flatAgain = state.buffers!!
        assertEquals(4, flatAgain.vertexCount)
        assertEquals(6, state.indexCount)
        assertEquals(listOf(initial, lodBuffers), destroyed)
    }

    @Test
    fun regionWaterTierSwapDestroysNewBuffersAndPreservesStateIfBindThrows() {
        data class FakeBuffers(val id: Int, val vertexCount: Int, val indexCount: Int)

        var nextId = 1
        val destroyed = mutableListOf<FakeBuffers>()
        fun upload(mesh: WaterLodGrid.Mesh): FakeBuffers = FakeBuffers(nextId++, mesh.vertexCount, mesh.indexCount)

        val state = RegionWaterMeshTierState<FakeBuffers>(DeviceTier.STANDARD)
        val initialLod = state.initialize(::upload)
        val initialIndexCount = state.indexCount

        var caught: IllegalStateException? = null
        try {
            val _ = state.updateDeviceTier(
                tier = DeviceTier.CONSTRAINED,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { _, _ -> throw IllegalStateException("setGeometryAt failed") },
                destroy = { destroyed.add(it) },
            )
        } catch (e: IllegalStateException) {
            caught = e
        }

        assertNotNull("bind failure must propagate", caught)
        assertEquals("newly uploaded flat quad buffers must be destroyed on bind failure", 1, destroyed.size)
        assertEquals(4, destroyed.single().vertexCount)
        assertEquals("previous LOD buffers must remain active", initialLod, state.buffers)
        assertEquals(initialIndexCount, state.indexCount)
        assertEquals(DeviceTier.STANDARD, state.currentDeviceTier)
        assertTrue("usesLodGrid must remain true when swap fails", state.usesLodGrid)
        assertTrue("waterCameraFollow must remain true when swap fails", state.waterCameraFollow)
    }

    @Test
    fun regionWaterPolicyDowngradesImmediatelyAndDebouncesUpgradeAcrossLoadSpikes() {
        data class FakeBuffers(val id: Int, val vertexCount: Int, val indexCount: Int)

        var nextId = 1
        val uploaded = mutableListOf<FakeBuffers>()
        val bound = mutableListOf<Pair<FakeBuffers, Int>>()
        val destroyed = mutableListOf<FakeBuffers>()
        fun upload(mesh: WaterLodGrid.Mesh): FakeBuffers = FakeBuffers(nextId++, mesh.vertexCount, mesh.indexCount).also { uploaded.add(it) }

        val state = RegionWaterMeshTierState<FakeBuffers>(
            initialTier = DeviceTier.HIGH_END,
            upgradeHysteresisFrames = 3,
        )
        val initialLod = state.initialize(::upload)
        assertTrue(state.usesLodGrid)
        assertTrue(state.waterCameraFollow)
        assertEquals(0.22f, state.waveDisplacementScale, 1e-6f)

        // Unconstrained HIGH_END -> no-op.
        val unconstrainedHigh = RegionWaterMeshPolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            effectsBudgetTier = EffectsQualityTier.HIGH,
        )
        assertFalse(
            state.updatePolicy(
                config = unconstrainedHigh,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertEquals(1, uploaded.size)

        // Runtime GPU overload downgrades immediately to flat quad and frees LOD buffers.
        val overloaded = RegionWaterMeshPolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            effectsBudgetTier = EffectsQualityTier.HIGH,
            gpuOverloaded = true,
        )
        assertTrue(
            state.updatePolicy(
                config = overloaded,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertFalse(state.usesLodGrid)
        assertFalse(state.waterCameraFollow)
        assertEquals(0f, state.waveDisplacementScale, 0f)
        val flatBuffers = state.buffers!!
        assertEquals(4, flatBuffers.vertexCount)
        assertEquals(6, state.indexCount)
        assertEquals(listOf(initialLod), destroyed)

        // Two unconstrained frames (< hysteresis=3) followed by a transient conserve spike must NOT upload.
        repeat(2) {
            assertFalse(
                state.updatePolicy(
                    config = unconstrainedHigh,
                    canSwapGeometry = true,
                    upload = ::upload,
                    bindGeometry = { buf, idx -> bound.add(buf to idx) },
                    destroy = { destroyed.add(it) },
                ),
            )
            assertFalse(state.usesLodGrid)
            assertFalse(state.waterCameraFollow)
            assertEquals(0f, state.waveDisplacementScale, 0f)
        }
        assertFalse(
            state.updatePolicy(
                config = RegionWaterMeshConfig.FLAT_QUAD,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertEquals("Transient recovery must not allocate LOD buffers", 2, uploaded.size)

        // After spike reset, 2 more unconstrained frames still wait; 3rd consecutive frame upgrades.
        repeat(2) {
            assertFalse(
                state.updatePolicy(
                    config = unconstrainedHigh,
                    canSwapGeometry = true,
                    upload = ::upload,
                    bindGeometry = { buf, idx -> bound.add(buf to idx) },
                    destroy = { destroyed.add(it) },
                ),
            )
        }
        assertTrue(
            state.updatePolicy(
                config = unconstrainedHigh,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertTrue(state.usesLodGrid)
        assertTrue(state.waterCameraFollow)
        assertEquals(0.22f, state.waveDisplacementScale, 1e-6f)
        assertEquals(3, uploaded.size)
        assertEquals(listOf(initialLod, flatBuffers), destroyed)

        // Scale-only change while on LOD_GRID updates waveDisplacementScale without swapping buffers.
        assertTrue(
            state.updatePolicy(
                config = RegionWaterMeshConfig.STANDARD_LOD,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { buf, idx -> bound.add(buf to idx) },
                destroy = { destroyed.add(it) },
            ),
        )
        assertTrue(state.usesLodGrid)
        assertEquals(0.14f, state.waveDisplacementScale, 1e-6f)
        assertEquals(3, uploaded.size)
    }

    @Test
    fun regionWaterPolicyUpgradeBindFailureDestroysNewBuffersAndResetsHysteresis() {
        data class FakeBuffers(val id: Int, val vertexCount: Int, val indexCount: Int)

        var nextId = 1
        val destroyed = mutableListOf<FakeBuffers>()
        fun upload(mesh: WaterLodGrid.Mesh): FakeBuffers = FakeBuffers(nextId++, mesh.vertexCount, mesh.indexCount)

        val state = RegionWaterMeshTierState<FakeBuffers>(
            initialTier = DeviceTier.CONSTRAINED,
            upgradeHysteresisFrames = 2,
        )
        val initialFlat = state.initialize(::upload)

        // Frame 1: debounced.
        assertFalse(
            state.updatePolicy(
                config = RegionWaterMeshConfig.STANDARD_LOD,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { _, _ -> },
                destroy = { destroyed.add(it) },
            ),
        )

        // Frame 2: swap attempted and fails during bind.
        var caught: IllegalStateException? = null
        try {
            val _ = state.updatePolicy(
                config = RegionWaterMeshConfig.STANDARD_LOD,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { _, _ -> throw IllegalStateException("upgrade bind failed") },
                destroy = { destroyed.add(it) },
            )
        } catch (e: IllegalStateException) {
            caught = e
        }

        assertNotNull(caught)
        assertEquals(1, destroyed.size)
        assertTrue("Newly uploaded LOD buffers must be destroyed on bind failure", destroyed.single().vertexCount > 4)
        assertEquals(initialFlat, state.buffers)
        assertFalse(state.usesLodGrid)
        assertFalse(state.waterCameraFollow)
        assertEquals(0f, state.waveDisplacementScale, 0f)

        // Cooldown reset: next unconstrained frame must wait again before retrying.
        assertFalse(
            state.updatePolicy(
                config = RegionWaterMeshConfig.STANDARD_LOD,
                canSwapGeometry = true,
                upload = ::upload,
                bindGeometry = { _, _ -> },
                destroy = { destroyed.add(it) },
            ),
        )
        assertFalse(state.usesLodGrid)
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
            assertTrue("$name must preserve translated inner lattice", vertexCode.contains("return localCoord + origin;"))
            assertTrue("$name must anchor negative outer rings", vertexCode.contains("mix(WATER_BOUNDS_MIN, origin - WATER_ATTEN_END, t)"))
            assertTrue("$name must anchor positive outer rings", vertexCode.contains("mix(origin + WATER_ATTEN_END, WATER_BOUNDS_MAX, t)"))
            assertTrue("$name must preserve positive exterior span", vertexCode.contains("float outerMargin = WATER_ATTEN_END + WATER_GRID_SNAP_STEP;"))
            assertTrue("$name must map both axes identically", vertexCode.contains("vec2(mapWaterGridAxis(localPos.x, snappedOrigin.x), mapWaterGridAxis(localPos.y, snappedOrigin.y))"))
            assertTrue("$name vertex stage must gate displacement by uWaveDisplacementScale", vertexCode.contains("materialParams.uWaveDisplacementScale"))
            assertTrue("$name vertex stage must attenuate displacement across outer rings", vertexCode.contains("1.0 - smoothstep(WATER_ATTEN_START, WATER_ATTEN_END, distFromCam)"))
            assertFalse("$name vertex stage must use zero texture fetches", texFetchRegex.containsMatchIn(vertexCode))

            val samplerCount = samplerRegex.findAll(expanded).count()
            if (name == "underwater.mat") {
                assertEquals("underwater.mat must declare exactly 3 samplers (uNormalMap, uNormalMap2, uRefractionMap)", 3, samplerCount)
                assertTrue("underwater.mat must stay within Filament FL1 9-sampler budget", samplerCount <= 9)
                assertTrue("underwater.mat must declare uTime in highp", raw.contains("{ type : float,  name : uTime, default : 0.0, precision : high }"))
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

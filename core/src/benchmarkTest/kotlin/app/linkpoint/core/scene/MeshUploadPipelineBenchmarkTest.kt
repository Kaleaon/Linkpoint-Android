package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmarks for the 3D mesh upload pipeline:
 * - [ColladaDomParser.parseDocument] and [ColladaDomParser.parseScenePrimitives] (XML DOM + transform baking)
 * - [ColladaToGltfConverter.convert] (COLLADA `.dae` -> glTF 2.0 `.glb` + pre-flight diagnostics)
 * - [MeshUploadEncoder.decimateSubmesh] (spatial vertex-clustering LOD decimation)
 * - [MeshUploadEncoder.computePhysicsConvexHull] and multi-hull physics decomposition
 * - [MeshUploadEncoder.encodeMultiLodPackage] (4-LOD + physics `LLMesh` binary package encoding)
 */
class MeshUploadPipelineBenchmarkTest {
    @Test
    fun benchmarkMeshUploadPipeline() {
        val daeBytes = buildSyntheticColladaDae(rings = 10, segments = 16)

        val refDoc = ColladaDomParser.parseDocument(daeBytes)
        val refPrimitives = ColladaDomParser.parseScenePrimitives(refDoc)
        assertEquals("Expected two instanced submeshes in synthetic COLLADA scene", 2, refPrimitives.size)
        assertTrue("Expected non-trivial triangle count", refPrimitives.sumOf { it.indices.size / 3 } >= 500)

        val refConverted = ColladaToGltfConverter.convert(daeBytes, fileName = "synthetic_bench.dae")
        assertTrue("Expected valid GLB output", refConverted.glbBytes.size > 128)
        assertEquals(2, refConverted.submeshCount)

        val parsedModel = refConverted.parsedModel
        val primarySubmesh = parsedModel.submeshes.first()
        val refDecimated = MeshUploadEncoder.decimateSubmesh(
            sm = primarySubmesh,
            targetRatio = 0.50f,
            gridCells = 16,
        )
        assertTrue("Decimated submesh should retain triangles", refDecimated.indices.size >= 3)

        val refHull = MeshUploadEncoder.computePhysicsConvexHull(parsedModel.submeshes)
        assertTrue("Convex hull should have vertices", refHull.vertices.isNotEmpty())

        val singleHullOptions = MeshUploadOptions(
            physicsDecompositionMode = MeshPhysicsDecompositionMode.SINGLE_HULL,
        )
        val multiHullOptions = MeshUploadOptions(
            physicsDecompositionMode = MeshPhysicsDecompositionMode.MULTI_HULL,
        )
        val refEncodedSingle = MeshUploadEncoder.encodeMultiLodPackage(parsedModel, singleHullOptions)
        assertTrue("Encoded LLMesh should be non-empty", refEncodedSingle.llMeshBytes.isNotEmpty())
        assertTrue("High LOD should have triangles", refEncodedSingle.highTriangles > 0)

        val refEncodedMulti = MeshUploadEncoder.encodeMultiLodPackage(parsedModel, multiHullOptions)
        assertEquals(2, refEncodedMulti.physicsHullCount)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT
        repeat(8) {
            val doc = ColladaDomParser.parseDocument(daeBytes)
            val prims = ColladaDomParser.parseScenePrimitives(doc)
            val converted = ColladaToGltfConverter.convert(daeBytes, fileName = "synthetic_bench.dae")
            val dec = MeshUploadEncoder.decimateSubmesh(primarySubmesh, targetRatio = 0.50f, gridCells = 16)
            val hull = MeshUploadEncoder.computePhysicsConvexHull(parsedModel.submeshes)
            val pkg = MeshUploadEncoder.encodeMultiLodPackage(parsedModel, singleHullOptions)
            val multiPkg = MeshUploadEncoder.encodeMultiLodPackage(parsedModel, multiHullOptions)
            blackhole.consume(
                prims.size.toLong() + converted.glbBytes.size.toLong() +
                    dec.indices.size.toLong() + hull.vertices.size.toLong() +
                    pkg.llMeshBytes.size.toLong() + multiPkg.llMeshBytes.size.toLong(),
            )
        }

        val samples = 35
        val domParseNs = LongArray(samples)
        val gltfConvertNs = LongArray(samples)
        val decimateNs = LongArray(samples)
        val convexHullNs = LongArray(samples)
        val multiLodEncodeNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val doc = ColladaDomParser.parseDocument(daeBytes)
            val prims = ColladaDomParser.parseScenePrimitives(doc)
            domParseNs[s] = System.nanoTime() - t0
            blackhole.consume(prims.sumOf { it.indices.size }.toLong())

            val t1 = System.nanoTime()
            val converted = ColladaToGltfConverter.convert(daeBytes, fileName = "synthetic_bench.dae")
            gltfConvertNs[s] = System.nanoTime() - t1
            blackhole.consume(converted.glbBytes.size.toLong() + converted.totalTriangles.toLong())

            val t2 = System.nanoTime()
            var decAcc = 0L
            repeat(5) {
                val decMed = MeshUploadEncoder.decimateSubmesh(primarySubmesh, targetRatio = 0.50f, gridCells = 24)
                val decLow = MeshUploadEncoder.decimateSubmesh(decMed, targetRatio = 0.50f, gridCells = 12)
                decAcc += decMed.indices.size.toLong() + decLow.indices.size.toLong()
            }
            decimateNs[s] = System.nanoTime() - t2
            blackhole.consume(decAcc)

            val t3 = System.nanoTime()
            val hull = MeshUploadEncoder.computePhysicsConvexHull(parsedModel.submeshes)
            val multiPkg = MeshUploadEncoder.encodeMultiLodPackage(parsedModel, multiHullOptions)
            convexHullNs[s] = System.nanoTime() - t3
            blackhole.consume(
                hull.vertices.size.toLong() + multiPkg.physicsHullVertices.toLong() +
                    multiPkg.physicsHullCount.toLong(),
            )

            val t4 = System.nanoTime()
            val pkg = MeshUploadEncoder.encodeMultiLodPackage(parsedModel, singleHullOptions)
            multiLodEncodeNs[s] = System.nanoTime() - t4
            blackhole.consume(
                pkg.llMeshBytes.size.toLong() + pkg.highTriangles.toLong() +
                    pkg.mediumTriangles.toLong() + pkg.lowTriangles.toLong() + pkg.lowestTriangles.toLong(),
            )
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 5L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "MeshUploadPipelineBenchmarkTest",
            metric = "collada_dom_parse_and_scene_bake",
            samplesNanos = domParseNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "MeshUploadPipelineBenchmarkTest",
            metric = "collada_to_gltf_glb_convert",
            samplesNanos = gltfConvertNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "MeshUploadPipelineBenchmarkTest",
            metric = "mesh_upload_decimate_submesh_5x",
            samplesNanos = decimateNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "MeshUploadPipelineBenchmarkTest",
            metric = "mesh_upload_convex_hull_multi_decomp",
            samplesNanos = convexHullNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "MeshUploadPipelineBenchmarkTest",
            metric = "mesh_upload_encode_multi_lod_package",
            samplesNanos = multiLodEncodeNs,
        )
    }

    /**
     * Generates a deterministic Collada 1.4.1 `.dae` document containing a procedural UV-sphere
     * geometry instanced twice under nested transformed scene nodes with `<bind_material>`.
     */
    private fun buildSyntheticColladaDae(rings: Int, segments: Int): ByteArray {
        val positions = ArrayList<Float>()
        val normals = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val indices = ArrayList<Int>()

        for (r in 0..rings) {
            val v = r.toFloat() / rings.toFloat()
            val phi = v * PI.toFloat()
            val sinPhi = sin(phi)
            val cosPhi = cos(phi)
            for (s in 0..segments) {
                val u = s.toFloat() / segments.toFloat()
                val theta = u * (2.0 * PI).toFloat()
                val nx = sinPhi * cos(theta)
                val ny = sinPhi * sin(theta)
                val nz = cosPhi
                positions += nx * 0.75f
                positions += ny * 0.75f
                positions += nz * 0.75f
                normals += nx
                normals += ny
                normals += nz
                uvs += u
                uvs += v
            }
        }

        val stride = segments + 1
        for (r in 0 until rings) {
            for (s in 0 until segments) {
                val a = r * stride + s
                val b = a + stride
                val c = b + 1
                val d = a + 1
                indices += a
                indices += b
                indices += c
                indices += a
                indices += c
                indices += d
            }
        }

        val posStr = positions.joinToString(" ") { String.format(Locale.US, "%.4f", it) }
        val normStr = normals.joinToString(" ") { String.format(Locale.US, "%.4f", it) }
        val uvStr = uvs.joinToString(" ") { String.format(Locale.US, "%.4f", it) }
        val triCount = indices.size / 3
        val pStr = buildString(indices.size * 8) {
            for (i in indices.indices) {
                if (i > 0) append(' ')
                val idx = indices[i]
                append(idx).append(' ').append(idx).append(' ').append(idx)
            }
        }

        val xml = """<?xml version="1.0" encoding="utf-8"?>
<COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
  <asset>
    <contributor><authoring_tool>LinkpointBenchmark</authoring_tool></contributor>
    <unit name="meter" meter="1.0"/>
    <up_axis>Z_UP</up_axis>
  </asset>
  <library_effects>
    <effect id="MatA-effect">
      <profile_COMMON>
        <technique sid="common">
          <phong>
            <diffuse><color>0.8 0.4 0.2 1.0</color></diffuse>
          </phong>
        </technique>
      </profile_COMMON>
    </effect>
    <effect id="MatB-effect">
      <profile_COMMON>
        <technique sid="common">
          <lambert>
            <diffuse><color>0.2 0.6 0.9 1.0</color></diffuse>
          </lambert>
        </technique>
      </profile_COMMON>
    </effect>
  </library_effects>
  <library_materials>
    <material id="MatA" name="MatA"><instance_effect url="#MatA-effect"/></material>
    <material id="MatB" name="MatB"><instance_effect url="#MatB-effect"/></material>
  </library_materials>
  <library_geometries>
    <geometry id="BenchSphere-mesh" name="BenchSphere">
      <mesh>
        <source id="BenchSphere-pos">
          <float_array id="BenchSphere-pos-array" count="${positions.size}">$posStr</float_array>
          <technique_common>
            <accessor source="#BenchSphere-pos-array" count="${positions.size / 3}" stride="3">
              <param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/>
            </accessor>
          </technique_common>
        </source>
        <source id="BenchSphere-norm">
          <float_array id="BenchSphere-norm-array" count="${normals.size}">$normStr</float_array>
          <technique_common>
            <accessor source="#BenchSphere-norm-array" count="${normals.size / 3}" stride="3">
              <param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/>
            </accessor>
          </technique_common>
        </source>
        <source id="BenchSphere-uv">
          <float_array id="BenchSphere-uv-array" count="${uvs.size}">$uvStr</float_array>
          <technique_common>
            <accessor source="#BenchSphere-uv-array" count="${uvs.size / 2}" stride="2">
              <param name="S" type="float"/><param name="T" type="float"/>
            </accessor>
          </technique_common>
        </source>
        <vertices id="BenchSphere-verts">
          <input semantic="POSITION" source="#BenchSphere-pos"/>
        </vertices>
        <triangles material="SurfaceMat" count="$triCount">
          <input semantic="VERTEX" source="#BenchSphere-verts" offset="0"/>
          <input semantic="NORMAL" source="#BenchSphere-norm" offset="1"/>
          <input semantic="TEXCOORD" source="#BenchSphere-uv" offset="2" set="0"/>
          <p>$pStr</p>
        </triangles>
      </mesh>
    </geometry>
  </library_geometries>
  <library_visual_scenes>
    <visual_scene id="Scene" name="Scene">
      <node id="RootNode" name="RootNode">
        <translate>0.5 -0.25 1.0</translate>
        <rotate>0 0 1 30</rotate>
        <scale>1.1 1.0 0.95</scale>
        <node id="ChildA" name="ChildA">
          <translate>-1.25 0 0</translate>
          <instance_geometry url="#BenchSphere-mesh">
            <bind_material><technique_common>
              <instance_material symbol="SurfaceMat" target="#MatA"/>
            </technique_common></bind_material>
          </instance_geometry>
        </node>
        <node id="ChildB" name="ChildB">
          <translate>1.25 0 0.5</translate>
          <rotate>1 0 0 45</rotate>
          <instance_geometry url="#BenchSphere-mesh">
            <bind_material><technique_common>
              <instance_material symbol="SurfaceMat" target="#MatB"/>
            </technique_common></bind_material>
          </instance_geometry>
        </node>
      </node>
    </visual_scene>
  </library_visual_scenes>
  <scene><instance_visual_scene url="#Scene"/></scene>
</COLLADA>"""
        return xml.toByteArray(Charsets.UTF_8)
    }
}

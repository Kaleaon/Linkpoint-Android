package app.linkpoint.core.scene

import app.linkpoint.core.applyLocalMeshOverride
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.reloadLocalMesh
import app.linkpoint.core.rezLocalMeshPlaceholder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LocalMeshPlaceholderSizingTest {
    private fun previewMesh(x: Float, y: Float, z: Float): ByteArray = """
        <?xml version="1.0" encoding="utf-8"?>
        <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
          <asset><up_axis>Z_UP</up_axis></asset>
          <library_geometries>
            <geometry id="preview" name="Preview">
              <mesh>
                <source id="pos">
                  <float_array id="pos-arr" count="12">0 0 0 $x 0 0 0 $y 0 0 0 $z</float_array>
                  <technique_common><accessor source="#pos-arr" count="4" stride="3">
                    <param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/>
                  </accessor></technique_common>
                </source>
                <vertices id="verts"><input semantic="POSITION" source="#pos"/></vertices>
                <triangles count="4">
                  <input semantic="VERTEX" source="#verts" offset="0"/>
                  <p>0 1 2 0 2 3 0 3 1 1 3 2</p>
                </triangles>
              </mesh>
            </geometry>
          </library_geometries>
          <library_visual_scenes><visual_scene id="Scene"><node id="PreviewNode">
            <instance_geometry url="#preview"/>
          </node></visual_scene></library_visual_scenes>
          <scene><instance_visual_scene url="#Scene"/></scene>
        </COLLADA>
    """.trimIndent().encodeToByteArray()

    @Test
    fun naturalPlaceholderFollowsReloadedBoundsWithoutResizingOtherBindings() = runTest {
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = error("local preview must not request network")
            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = error("local preview must not request network")
        }
        val session = createTestViewerSession(http, backgroundScope)
        val originalBytes = previewMesh(1f, 2f, 3f)
        val parsed = MeshUploadEncoder.parseModel(originalBytes, "preview.dae")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(parsed)
        val (entry, _) = session.localMeshes.register(
            displayName = "Preview",
            sourceFileName = "preview.dae",
            sourceBytes = originalBytes,
            decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes),
            lodTriangleCounts = mapOf(MeshLodTier.HIGH to encoded.highTriangles),
            boundsSize = encoded.boundsSize,
        )
        val natural = requireNotNull(session.rezLocalMeshPlaceholder(entry.id))
        val manual = requireNotNull(session.rezLocalMeshPlaceholder(entry.id))
        val naturalScale = Vec3(1f, 2f, 3f)
        assertEquals(naturalScale, session.scene.get(natural)?.scale)
        val manualScale = Vec3(7f, 6f, 5f)
        session.scene.updateObjectLocal(manual) { it.copy(scale = manualScale) }

        val liveScale = Vec3(8f, 7f, 6f)
        val liveId = 42L
        session.scene.putObjectLocal(
            SimObject(localId = liveId, fullId = UUID.randomUUID(), pcode = PCode.PRIM, scale = liveScale),
        )
        assertTrue(session.applyLocalMeshOverride(liveId, entry.id))

        val larger = requireNotNull(session.reloadLocalMesh(entry.id, sourceBytes = previewMesh(4f, 2f, 3f))).first
        assertEquals(entry.id, larger.id)
        assertEquals(1L, larger.contentVersion)
        assertEquals(Vec3(4f, 2f, 3f), session.scene.get(natural)?.scale)
        assertEquals(manualScale, session.scene.get(manual)?.scale)
        assertEquals(liveScale, session.scene.get(liveId)?.scale)

        val clamped = requireNotNull(session.reloadLocalMesh(entry.id, sourceBytes = previewMesh(0.01f, 20f, 3f))).first
        assertEquals(2L, clamped.contentVersion)
        assertEquals(Vec3(0.05f, 10f, 3f), session.scene.get(natural)?.scale)
        assertEquals(manualScale, session.scene.get(manual)?.scale)
        assertEquals(liveScale, session.scene.get(liveId)?.scale)
        assertEquals(entry.id, session.scene.get(natural)?.sculpt?.assetId)
    }
}

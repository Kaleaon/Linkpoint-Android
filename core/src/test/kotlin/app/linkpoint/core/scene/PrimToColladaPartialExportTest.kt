package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.util.XmlSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.w3c.dom.Element
import kotlin.math.abs

class PrimToColladaPartialExportTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun partialExportWithOmittedRotatedRootPreservesWorldTransformsAndLinksetRoot() {
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val rot45Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 4.0).toFloat())
        val omittedRoot = PrimToColladaExporter.AncestorTransform(
            localId = 100L,
            parentId = 0L,
            position = Vec3(10f, 20f, 30f),
            rotation = rot90Z,
        )
        val childA = SimObject(
            localId = 101L,
            parentId = 100L,
            position = Vec3(2f, 0f, 1f), // Rotated +90 deg Z -> (0, 2, 1) -> world (10, 22, 31)
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val childB = SimObject(
            localId = 102L,
            parentId = 100L,
            position = Vec3(0f, 3f, -1f), // Rotated +90 deg Z -> (-3, 0, -1) -> world (7, 20, 29)
            rotation = rot45Z,
            scale = Vec3(1f, 0.5f, 2f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 0),
        )
        val ancestors = mapOf(omittedRoot.localId to omittedRoot)

        // 1. LOCAL_HIERARCHY, uncentered: shared linkset_root carries omitted root world transform.
        val localUncentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = ancestors,
            ),
        )
        assertEquals(2, localUncentered.summary.geometryCount)
        val uncenteredXml = localUncentered.daeBytes.toString(Charsets.UTF_8)
        assertFalse("Omitted root geometry must not be exported", uncenteredXml.contains("prim_100"))
        val uncenteredDoc = ColladaDomParser.parseDocument(localUncentered.daeBytes)
        val uncenteredScene = uncenteredDoc.getElementsByTagName("visual_scene").item(0) as Element
        val uncenteredTop = XmlSupport.childElementsByTag(uncenteredScene, "node")
        assertEquals(1, uncenteredTop.size)
        val rootFrame = uncenteredTop[0]
        assertEquals("linkset_root", rootFrame.getAttribute("id"))
        assertEquals("LinksetRoot", rootFrame.getAttribute("name"))
        val rootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(rootFrame, "matrix")!!.textContent)
        assertEquals(10f, rootMat[3], 1e-3f)
        assertEquals(20f, rootMat[7], 1e-3f)
        assertEquals(30f, rootMat[11], 1e-3f)

        val uncenteredChildren = XmlSupport.childElementsByTag(rootFrame, "node")
        assertEquals(2, uncenteredChildren.size)
        val childAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(uncenteredChildren[0], "matrix")!!.textContent)
        val childBMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(uncenteredChildren[1], "matrix")!!.textContent)
        val composedA = multiplyRowMajor4x4(rootMat, childAMat)
        assertEquals(10f, composedA[3], 1e-3f)
        assertEquals(22f, composedA[7], 1e-3f)
        assertEquals(31f, composedA[11], 1e-3f)
        val composedB = multiplyRowMajor4x4(rootMat, childBMat)
        assertEquals(7f, composedB[3], 1e-3f)
        assertEquals(20f, composedB[7], 1e-3f)
        assertEquals(29f, composedB[11], 1e-3f)

        // 2. LOCAL_HIERARCHY, centerLinksetAtRoot = true: centers on omitted root, not first child.
        val localCentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = true,
                ancestorTransforms = ancestors,
            ),
        )
        val centeredDoc = ColladaDomParser.parseDocument(localCentered.daeBytes)
        val centeredScene = centeredDoc.getElementsByTagName("visual_scene").item(0) as Element
        val centeredTop = XmlSupport.childElementsByTag(centeredScene, "node")
        assertEquals(1, centeredTop.size)
        assertEquals("linkset_root", centeredTop[0].getAttribute("id"))
        val centeredRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredTop[0], "matrix")!!.textContent)
        assertEquals(0f, centeredRootMat[3], 1e-4f)
        assertEquals(0f, centeredRootMat[7], 1e-4f)
        assertEquals(0f, centeredRootMat[11], 1e-4f)
        val centeredChildren = XmlSupport.childElementsByTag(centeredTop[0], "node")
        assertEquals(2, centeredChildren.size)
        val centeredAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredChildren[0], "matrix")!!.textContent)
        assertEquals(2f, centeredAMat[3], 1e-3f)
        assertEquals(0f, centeredAMat[7], 1e-3f)
        assertEquals(1f, centeredAMat[11], 1e-3f)
        val centeredBMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredChildren[1], "matrix")!!.textContent)
        assertEquals(0f, centeredBMat[3], 1e-3f)
        assertEquals(3f, centeredBMat[7], 1e-3f)
        assertEquals(-1f, centeredBMat[11], 1e-3f)

        // 3. WORLD_FLAT, uncentered & centered.
        val flatUncentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.WORLD_FLAT,
                centerLinksetAtRoot = false,
                ancestorTransforms = ancestors,
            ),
        )
        val flatUncenteredDoc = ColladaDomParser.parseDocument(flatUncentered.daeBytes)
        val flatUncenteredNodes = XmlSupport.childElementsByTag(
            flatUncenteredDoc.getElementsByTagName("visual_scene").item(0) as Element,
            "node",
        )
        assertEquals(2, flatUncenteredNodes.size)
        val flatAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(flatUncenteredNodes[0], "matrix")!!.textContent)
        assertEquals(10f, flatAMat[3], 1e-3f)
        assertEquals(22f, flatAMat[7], 1e-3f)
        assertEquals(31f, flatAMat[11], 1e-3f)

        val flatCentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.WORLD_FLAT,
                centerLinksetAtRoot = true,
                ancestorTransforms = ancestors,
            ),
        )
        val flatCenteredDoc = ColladaDomParser.parseDocument(flatCentered.daeBytes)
        val flatCenteredNodes = XmlSupport.childElementsByTag(
            flatCenteredDoc.getElementsByTagName("visual_scene").item(0) as Element,
            "node",
        )
        assertEquals(2, flatCenteredNodes.size)
        val flatCenteredAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(flatCenteredNodes[0], "matrix")!!.textContent)
        assertEquals(2f, flatCenteredAMat[3], 1e-3f)
        assertEquals(0f, flatCenteredAMat[7], 1e-3f)
        assertEquals(1f, flatCenteredAMat[11], 1e-3f)
    }

    @Test
    fun partialExportEdgeCasesSingleChildMultiLevelChainMultipleLinksetsCyclesAndLodPhysics() {
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())

        // 1. Single-child export with omitted rotated root keeps linkset_root frame and exact world transform.
        val singleRoot = PrimToColladaExporter.AncestorTransform(
            localId = 200L,
            parentId = 0L,
            position = Vec3(10f, 20f, 30f),
            rotation = rot90Z,
        )
        val soloChild = SimObject(
            localId = 201L,
            parentId = 200L,
            position = Vec3(2f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val singleRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(soloChild),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = mapOf(singleRoot.localId to singleRoot),
            ),
        )
        val singleScene = ColladaDomParser.parseDocument(singleRes.daeBytes)
            .getElementsByTagName("visual_scene").item(0) as Element
        val singleTop = XmlSupport.childElementsByTag(singleScene, "node")
        assertEquals(1, singleTop.size)
        assertEquals("linkset_root", singleTop[0].getAttribute("id"))
        val singleRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(singleTop[0], "matrix")!!.textContent)
        val singleChildren = XmlSupport.childElementsByTag(singleTop[0], "node")
        assertEquals(1, singleChildren.size)
        val singleChildMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(singleChildren[0], "matrix")!!.textContent)
        val singleComposed = multiplyRowMajor4x4(singleRootMat, singleChildMat)
        assertEquals(10f, singleComposed[3], 1e-3f)
        assertEquals(22f, singleComposed[7], 1e-3f)
        assertEquals(31f, singleComposed[11], 1e-3f)

        // 2. Multi-level omitted chain (grandparent 300 -> omitted parent 301 -> exported child 302).
        val grandparent = PrimToColladaExporter.AncestorTransform(
            localId = 300L,
            parentId = 0L,
            position = Vec3(10f, 0f, 0f),
            rotation = rot90Z,
        )
        val omittedParent = PrimToColladaExporter.AncestorTransform(
            localId = 301L,
            parentId = 300L,
            position = Vec3(2f, 0f, 0f), // in grandparent frame -> world (10, 2, 0), rot = 180 deg Z
            rotation = rot90Z,
        )
        val grandchild = SimObject(
            localId = 302L,
            parentId = 301L,
            position = Vec3(1f, 0f, 0f), // rotated 180 deg Z -> (-1, 0, 0) -> world (9, 2, 0)
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val chainRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(grandchild),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = mapOf(
                    grandparent.localId to grandparent,
                    omittedParent.localId to omittedParent,
                ),
            ),
        )
        val chainScene = ColladaDomParser.parseDocument(chainRes.daeBytes)
            .getElementsByTagName("visual_scene").item(0) as Element
        val chainTop = XmlSupport.childElementsByTag(chainScene, "node")
        assertEquals(1, chainTop.size)
        val chainRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(chainTop[0], "matrix")!!.textContent)
        val chainChildMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(XmlSupport.childElementsByTag(chainTop[0], "node")[0], "matrix")!!.textContent,
        )
        val chainComposed = multiplyRowMajor4x4(chainRootMat, chainChildMat)
        assertEquals(9f, chainComposed[3], 1e-3f)
        assertEquals(2f, chainComposed[7], 1e-3f)
        assertEquals(0f, chainComposed[11], 1e-3f)

        // 3. Multiple partial linksets in one scene generate distinct linkset_root XML IDs.
        val rootA = PrimToColladaExporter.AncestorTransform(localId = 400L, position = Vec3(1f, 0f, 0f))
        val rootB = PrimToColladaExporter.AncestorTransform(localId = 500L, position = Vec3(5f, 0f, 0f))
        val partialA = SimObject(localId = 401L, parentId = 400L, position = Vec3(0f, 1f, 0f), params = PrimParams())
        val partialB = SimObject(localId = 501L, parentId = 500L, position = Vec3(0f, 2f, 0f), params = PrimParams())
        val multiPartialRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(partialA, partialB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                ancestorTransforms = mapOf(rootA.localId to rootA, rootB.localId to rootB),
            ),
        )
        val multiPartialScene = ColladaDomParser.parseDocument(multiPartialRes.daeBytes)
            .getElementsByTagName("visual_scene").item(0) as Element
        val multiPartialTop = XmlSupport.childElementsByTag(multiPartialScene, "node")
        assertEquals(2, multiPartialTop.size)
        val idA = multiPartialTop[0].getAttribute("id")
        val idB = multiPartialTop[1].getAttribute("id")
        assertTrue("Expected distinct linkset_root IDs, got $idA and $idB", idA != idB)
        assertTrue(idA.startsWith("linkset_root_"))
        assertTrue(idB.startsWith("linkset_root_"))

        // 4. Parent cycle spanning exported node and ancestorTransforms terminates cleanly.
        val cyclicNode = SimObject(localId = 600L, parentId = 601L, position = Vec3(1f, 0f, 0f), params = PrimParams())
        val cyclicAncestor = PrimToColladaExporter.AncestorTransform(localId = 601L, parentId = 600L, position = Vec3(0f, 2f, 0f))
        val cyclicRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(cyclicNode),
            options = PrimToColladaExporter.ColladaExportOptions(
                ancestorTransforms = mapOf(cyclicAncestor.localId to cyclicAncestor),
            ),
        )
        assertEquals(1, cyclicRes.summary.geometryCount)
        assertTrue(requireNotNull(cyclicRes.summary.validation).diagnostics.isHealthy)

        // 5. LOD package + physics_convex.dae preserve omitted root transform.
        val lodPkg = PrimToColladaExporter.exportLinksetLodPackage(
            objects = listOf(soloChild),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = mapOf(singleRoot.localId to singleRoot),
            ),
        )
        for ((tierName, tierRes) in listOf("high_lod" to lodPkg.highLod, "physics_convex" to lodPkg.physicsConvex)) {
            val tierScene = ColladaDomParser.parseDocument(tierRes.daeBytes)
                .getElementsByTagName("visual_scene").item(0) as Element
            val tierTop = XmlSupport.childElementsByTag(tierScene, "node")
            assertEquals("$tierName top node count", 1, tierTop.size)
            assertEquals("$tierName root id", "linkset_root", tierTop[0].getAttribute("id"))
            val tierRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(tierTop[0], "matrix")!!.textContent)
            val tierChildMat = ColladaDomParser.parseFloatList(
                XmlSupport.firstChildByTag(XmlSupport.childElementsByTag(tierTop[0], "node")[0], "matrix")!!.textContent,
            )
            val tierComposed = multiplyRowMajor4x4(tierRootMat, tierChildMat)
            assertEquals("$tierName world X", 10f, tierComposed[3], 1e-3f)
            assertEquals("$tierName world Y", 22f, tierComposed[7], 1e-3f)
            assertEquals("$tierName world Z", 31f, tierComposed[11], 1e-3f)
        }
    }

    private fun multiplyRowMajor4x4(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (r in 0 until 4) {
            for (c in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[r * 4 + k] * b[k * 4 + c]
                }
                out[r * 4 + c] = if (abs(sum) < 1e-7f) 0f else sum
            }
        }
        return out
    }
}

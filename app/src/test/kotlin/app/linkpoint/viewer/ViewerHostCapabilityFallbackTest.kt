package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ViewerHostCapabilityFallbackTest {

    @Test
    fun textureAndSculptCapabilityPrefersGetTextureAndFallsBackToViewerAsset() {
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/get-texture",
            resolveTextureCapability(
                mapOf(
                    "GetTexture" to "http://asset-cdn.glb.agni.lindenlab.com/get-texture",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
            resolveTextureCapability(
                mapOf("ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset"),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
            resolveTextureCapability(
                mapOf(
                    "GetTexture" to "   ",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertNull(resolveTextureCapability(emptyMap()))
    }

    @Test
    fun meshCapabilityPrefersGetMesh2ThenGetMeshThenViewerAsset() {
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/get-mesh2",
            resolveMeshCapability(
                mapOf(
                    "GetMesh2" to "http://asset-cdn.glb.agni.lindenlab.com/get-mesh2",
                    "GetMesh" to "http://asset-cdn.glb.agni.lindenlab.com/get-mesh",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/get-mesh",
            resolveMeshCapability(
                mapOf(
                    "GetMesh" to "http://asset-cdn.glb.agni.lindenlab.com/get-mesh",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
            resolveMeshCapability(
                mapOf("ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset"),
            ),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
            resolveMeshCapability(
                mapOf(
                    "GetMesh2" to "",
                    "GetMesh" to " ",
                    "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/viewer-asset",
                ),
            ),
        )
        assertNull(resolveMeshCapability(emptyMap()))
    }
}

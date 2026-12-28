package app.linkpoint.core.sim

import app.linkpoint.core.net.Msg
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectChange
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LocalGridPrimitiveUpdateTest {

    @Test
    fun primitiveUpdateRoundTripsNonDefaultPrimParamsRotationParentIdAndExtraParams() {
        val fullId = UUID.fromString("aaaaaaaa-1111-4000-8000-000000000042")
        val faceTexId = UUID.fromString("bbbbbbbb-2222-4000-8000-000000000001")
        val pbrMatId = UUID.fromString("cccccccc-3333-4000-8000-000000000002")
        val lightTexId = UUID.fromString("dddddddd-4444-4000-8000-000000000003")
        val sculptId = UUID.fromString("eeeeeeee-5555-4000-8000-000000000004")

        val rotation = Quat(0.15f, -0.25f, 0.35f, 0.8902247f).normalized()
        val prim = LocalScenePrim(
            localId = 42L,
            name = "Twisted Torus Child",
            x = 131.5f,
            y = 124.25f,
            z = 28.75f,
            sx = 3.25f,
            sy = 2.5f,
            sz = 1.75f,
            fullId = fullId,
            parentId = 10L,
            linkOrder = 2,
            rotation = rotation,
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0x10,
                pathBegin = 0.1f,
                pathEnd = 0.9f,
                pathScaleX = 0.8f,
                pathScaleY = 0.6f,
                shearX = 0.15f,
                shearY = -0.1f,
                twist = 0.35f,
                twistBegin = -0.2f,
                radiusOffset = 0.25f,
                taperX = 0.2f,
                taperY = -0.15f,
                revolutions = 2.5f,
                skew = 0.1f,
                profileBegin = 0.05f,
                profileEnd = 0.95f,
                profileHollow = 0.4f,
            ),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = faceTexId,
                    color = floatArrayOf(0.5f, 0.75f, 1f, 1f),
                    repeatU = 2f,
                    repeatV = 3f,
                    glow = 0.2f,
                    fullbright = true,
                ),
                faces = emptyMap(),
            ),
            materialIds = listOf(pbrMatId),
            light = LightParams(
                colorR = 1f,
                colorG = 0.8f,
                colorB = 0.4f,
                intensity = 0.8f,
                radius = 8f,
                falloff = 0.5f,
                cutoff = 0.1f,
            ),
            lightImage = LightImageParams(
                texture = lightTexId,
                fov = 1.2f,
                focus = 0.25f,
                ambiance = 0.15f,
            ),
            flexible = FlexibleParams(
                softness = 2,
                gravity = 0.3f,
                drag = 2.0f,
                wind = 0.5f,
                tension = 1.0f,
                force = Vec3(0.1f, 0.2f, 0.3f),
            ),
            sculpt = SculptInfo(assetId = sculptId, type = 5),
            reflectionProbe = ReflectionProbeParams(
                ambiance = 0.6f,
                clipDistance = 0.25f,
                isBox = true,
                isDynamic = false,
                isMirror = true,
            ),
            textureAnim = TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP,
                face = 0,
                sizeX = 2,
                sizeY = 2,
                start = 0f,
                length = 4f,
                rate = 2f,
            ),
            isAnimesh = true,
            text = "Child Prim",
            textColor = 0xFF112233.toInt(),
        )

        val outgoing = LocalGridServer.encodePrimitiveUpdate(prim)
        assertEquals(Msg.ObjectUpdate, outgoing.id)

        val changes = ObjectDecoder.decode(Msg.ObjectUpdate, outgoing.body)
        assertEquals(1, changes.size)
        val decoded = (changes.single() as ObjectChange.Full).obj

        assertEquals(42L, decoded.localId)
        assertEquals(fullId, decoded.fullId)
        assertEquals(10L, decoded.parentId)
        assertEquals(131.5f, decoded.position.x, 0.001f)
        assertEquals(124.25f, decoded.position.y, 0.001f)
        assertEquals(28.75f, decoded.position.z, 0.001f)
        assertEquals(3.25f, decoded.scale.x, 0.001f)
        assertEquals(2.5f, decoded.scale.y, 0.001f)
        assertEquals(1.75f, decoded.scale.z, 0.001f)

        // Rotation quaternion dot product near 1.0 (handles q == -q equivalence).
        val dot = kotlin.math.abs(rotation.dot(decoded.rotation))
        assertTrue("Expected rotation to round-trip accurately, dot=$dot", dot > 0.9999f)

        // PrimParams fields.
        assertEquals(0x20, decoded.params.pathCurve)
        assertEquals(0x10, decoded.params.profileCurve)
        assertEquals(0.1f, decoded.params.pathBegin, 0.001f)
        assertEquals(0.9f, decoded.params.pathEnd, 0.001f)
        assertEquals(0.8f, decoded.params.pathScaleX, 0.01f)
        assertEquals(0.6f, decoded.params.pathScaleY, 0.01f)
        assertEquals(0.15f, decoded.params.shearX, 0.01f)
        assertEquals(-0.1f, decoded.params.shearY, 0.01f)
        assertEquals(0.35f, decoded.params.twist, 0.01f)
        assertEquals(-0.2f, decoded.params.twistBegin, 0.01f)
        assertEquals(0.25f, decoded.params.radiusOffset, 0.01f)
        assertEquals(0.2f, decoded.params.taperX, 0.01f)
        assertEquals(-0.15f, decoded.params.taperY, 0.01f)
        assertEquals(2.5f, decoded.params.revolutions, 0.02f)
        assertEquals(0.1f, decoded.params.skew, 0.01f)
        assertEquals(0.05f, decoded.params.profileBegin, 0.001f)
        assertEquals(0.95f, decoded.params.profileEnd, 0.001f)
        assertEquals(0.4f, decoded.params.profileHollow, 0.001f)

        // TextureEntry, TextureAnim, Text, and ExtraParams.
        val textures = decoded.textures
        assertNotNull(textures)
        assertEquals(faceTexId, textures!!.default.textureId)
        assertTrue(textures.default.fullbright)
        assertEquals(listOf(pbrMatId), decoded.materialIds)
        assertNotNull(decoded.light)
        assertEquals(8f, decoded.light!!.radius, 0.01f)
        assertNotNull(decoded.lightImage)
        assertEquals(lightTexId, decoded.lightImage!!.texture)
        assertNotNull(decoded.flexible)
        assertEquals(2, decoded.flexible!!.softness)
        assertEquals(sculptId, decoded.sculpt!!.assetId)
        assertTrue(decoded.isAnimesh)
        val probe = decoded.reflectionProbe
        assertNotNull(probe)
        assertTrue(probe!!.isBox)
        assertTrue(probe.isMirror)
        assertNotNull(decoded.textureAnim)
        assertEquals(2f, decoded.textureAnim!!.rate, 0.001f)
        assertEquals("Child Prim", decoded.text)
        assertEquals(0xFF112233.toInt(), decoded.textColor)
        assertEquals(PhysicalMaterial.WOOD, decoded.physicalMaterial)
    }

    @Test
    fun primitiveUpdateEncodesMaskedPhysicalMaterialByte() {
        val prim = LocalScenePrim(
            localId = 77L,
            name = "Metal Crate",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            physicalMaterial = 0xB0 or PhysicalMaterial.METAL,
        )
        val outgoing = LocalGridServer.encodePrimitiveUpdate(prim)
        val decoded = (ObjectDecoder.decode(Msg.ObjectUpdate, outgoing.body).single() as ObjectChange.Full).obj
        assertEquals(PhysicalMaterial.METAL, decoded.physicalMaterial)
    }
}

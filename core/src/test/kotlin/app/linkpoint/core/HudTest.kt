package app.linkpoint.core

import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.HudExtents
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.HudPickPrim
import app.linkpoint.core.scene.HudPrimPlacement
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HUD support (Lumiya parity): the attachment-point decode of the ObjectUpdate
 * State byte, the linkset extents + screen fit, the touch conversion, the ray
 * pick, and the ObjectGrab/ObjectDeGrab wire layout.
 */
class HudTest {
    private val agent = UUID.fromString("0a0a0a0a-0000-4000-8000-000000000001")
    private val session = UUID.fromString("0b0b0b0b-0000-4000-8000-000000000002")

    // --- Attachment points -------------------------------------------------

    @Test fun stateByteDecodesByNibbleSwap() {
        // Point 35 (Center, 0x23) travels as 0x32; point 32 (0x20) as 0x02.
        assertEquals(35, AttachmentPoint.fromState(0x32))
        assertEquals(32, AttachmentPoint.fromState(0x02))
        assertEquals(38, AttachmentPoint.fromState(0x62))
        assertEquals(0, AttachmentPoint.fromState(0x00))
        assertEquals(1, AttachmentPoint.fromState(0x10))
    }

    @Test fun hudPointsAreExactly31To38() {
        val hud = AttachmentPoint.ALL.filter { it.isHud }.map { it.id }.toSet()
        assertEquals((31..38).toSet(), hud)
        assertTrue(AttachmentPoint.isHud(AttachmentPoint.HUD_CENTER))
        assertTrue(!AttachmentPoint.isHud(30))
        assertTrue(!AttachmentPoint.isHud(0))
        assertNull(AttachmentPoint.of(0))
        assertEquals("Top Left", AttachmentPoint.of(34)?.name)
        assertEquals(0.5f, AttachmentPoint.of(34)!!.anchorY, 1e-6f)
        assertEquals(0.5f, AttachmentPoint.of(34)!!.anchorZ, 1e-6f)
        assertEquals(-0.5f, AttachmentPoint.of(38)!!.anchorY, 1e-6f)
    }

    // --- Extents + fit ------------------------------------------------------

    private fun prim(localId: Long, pos: Vec3, scale: Vec3, rot: Quat = Quat.IDENTITY) =
        HudPrimPlacement(SimObject(localId = localId, scale = scale, position = pos, rotation = rot), pos, rot)

    @Test fun extentsAccumulateOverTheLinkset() {
        // A 0.4 x 0.2 panel at the origin plus a 0.1 cube offset +0.3 in y (left).
        val e = HudLayout.extents(listOf(
            prim(1, Vec3.ZERO, Vec3(0.05f, 0.4f, 0.2f)),
            prim(2, Vec3(0f, 0.3f, 0f), Vec3(0.1f, 0.1f, 0.1f)),
        ))!!
        assertEquals(-0.2f, e.min.y, 1e-6f)
        assertEquals(0.35f, e.max.y, 1e-6f)
        assertEquals(-0.1f, e.min.z, 1e-6f)
        assertEquals(0.1f, e.max.z, 1e-6f)
        assertEquals(0.55f, e.largest, 1e-6f)
        assertNull(HudLayout.extents(emptyList()))
    }

    @Test fun fitCentresTheHudAndScalesYAndZOnly() {
        val e = HudExtents(Vec3(0.02f, -0.2f, -0.1f), Vec3(0.06f, 0.35f, 0.1f))
        val m = HudLayout.fitMatrix(e, userScale = 1f, offsetH = 0f, offsetV = 0f)
        // The bounds centre lands at the view origin, the nearest face at depth 0.
        val centre = HudLayout.applyMatrix(m, Vec3(0.04f, e.centreY, e.centreZ))
        assertEquals(0f, centre.x, 1e-6f)
        assertEquals(0f, centre.y, 1e-6f)
        val nearest = HudLayout.applyMatrix(m, Vec3(e.min.x, e.centreY, e.centreZ))
        assertEquals(0f, nearest.z, 1e-6f)
        // The largest dimension (y, 0.55) spans exactly 1.0 view units at scale 1:
        // its far edge sits at +0.5, and min y (the SL-right edge) maps to +x.
        val top = HudLayout.applyMatrix(m, Vec3(0.04f, e.centreY, e.max.z))
        assertEquals((0.1f / 0.55f), top.y, 1e-5f)
        val left = HudLayout.applyMatrix(m, Vec3(0.04f, e.min.y, e.centreZ))
        assertEquals(0.5f, left.x, 1e-5f)
    }

    @Test fun fitMapsSlAxesToScreenAxes() {
        // Unit extents already centred: pure axis map at scale 1.
        val e = HudExtents(Vec3(0f, -0.5f, -0.5f), Vec3(0f, 0.5f, 0.5f))
        val m = HudLayout.fitMatrix(e, 1f, 0f, 0f)
        // SL +y is LEFT, so a point at +y appears at negative screen x; +z is up.
        val p = HudLayout.applyMatrix(m, Vec3(0f, 0.5f, 0.5f))
        assertEquals(-0.5f, p.x, 1e-6f)
        assertEquals(0.5f, p.y, 1e-6f)
        assertEquals(0f, p.z, 1e-6f)
        // User offsets move the HUD: offsetH feeds screen x through -y, offsetV feeds screen y through z.
        val m2 = HudLayout.fitMatrix(e, 1f, offsetH = 0.25f, offsetV = -0.5f)
        val q = HudLayout.applyMatrix(m2, Vec3(0f, e.centreY, e.centreZ))
        assertEquals(-0.25f, q.x, 1e-6f)
        assertEquals(-0.5f, q.y, 1e-6f)
    }

    @Test fun tinyHudIsLeftUnscaled() {
        val e = HudExtents(Vec3(0f, -0.0002f, -0.0002f), Vec3(0f, 0.0002f, 0.0002f))
        assertEquals(1f, HudLayout.fitScale(e, userScale = 2f), 0f)
        val big = HudExtents(Vec3(0f, -1f, -1f), Vec3(0f, 1f, 1f))
        assertEquals(0.75f, HudLayout.fitScale(big, userScale = 1.5f), 1e-6f)
    }

    // --- Touch conversion ---------------------------------------------------

    @Test fun touchPositionUsesTheAttachAnchorAndViewportWidthForBothAxes() {
        val topLeft = AttachmentPoint.of(AttachmentPoint.HUD_TOP_LEFT)!!
        // A tap at (W/2, W/2) reports the anchor itself — the y axis is also
        // referenced to the WIDTH (the Lumiya quirk this test pins).
        val c = HudLayout.touchPosition(topLeft, 400f, 400f, 800f)
        assertEquals(0f, c.x, 1e-6f)
        assertEquals(0.5f, c.y, 1e-6f)
        assertEquals(0.5f, c.z, 1e-6f)
        // Top-left corner of the screen: +0.5 in x-units for both axes (width quirk).
        val tl = HudLayout.touchPosition(topLeft, 0f, 0f, 800f)
        assertEquals(1.0f, tl.y, 1e-6f)
        assertEquals(1.0f, tl.z, 1e-6f)
    }

    // --- Picking --------------------------------------------------------------

    /** A unit box face on the +z... the front face (x = -0.5 in unit space faces the viewer after the axis map). */
    private fun frontFace(): MeshFace {
        // Two triangles covering the x=-0.5 plane, u along y, v along z.
        val positions = floatArrayOf(
            -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f,
            -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f,
        )
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 0f, 1f, 1f, 0f, 1f)
        val normals = FloatArray(18) { if (it % 3 == 0) -1f else 0f }
        return MeshFace(0, positions, normals, uvs, intArrayOf(0, 1, 2, 3, 4, 5))
    }

    @Test fun pickRayInvertsTheFit() {
        // Panel 0.4 wide (y), 0.2 high (z) at the origin: NDC (0,0) is its centre.
        val e = HudExtents(Vec3(-0.025f, -0.2f, -0.1f), Vec3(0.025f, 0.2f, 0.1f))
        val (origin, dir) = HudLayout.pickRay(0f, 0f, aspect = 2f, e, 1f, 0f, 0f)
        assertEquals(1f, dir.x, 0f)
        assertEquals(e.min.x - 1f, origin.x, 1e-6f)
        assertEquals(0f, origin.y, 1e-5f)
        assertEquals(0f, origin.z, 1e-5f)
        // NDC x = +0.5 at aspect 2 is view x = 1.0; inverting the fit gives SL y = -1.0 / 2.5.
        val (o2, _) = HudLayout.pickRay(0.5f, 0f, 2f, e, 1f, 0f, 0f)
        assertEquals(-0.4f, o2.y, 1e-5f)
    }

    @Test fun pickHitsTheFrontFaceWithInterpolatedUv() {
        val placement = HudPrimPlacement(
            SimObject(localId = 7, scale = Vec3(0.05f, 0.4f, 0.2f)),
            Vec3.ZERO, Quat.IDENTITY,
        )
        val prim = HudPickPrim(7, placement, Vec3(0.05f, 0.4f, 0.2f), listOf(frontFace()))
        val e = HudExtents(Vec3(-0.025f, -0.2f, -0.1f), Vec3(0.025f, 0.2f, 0.1f))
        val (origin, dir) = HudLayout.pickRay(0f, 0f, 2f, e, 1f, 0f, 0f)
        val hit = HudLayout.pick(origin, dir, listOf(prim))
        assertNotNull(hit)
        assertEquals(7L, hit!!.localId)
        assertEquals(0, hit.faceIndex)
        assertEquals(-0.025f, hit.position.x, 1e-5f)
        assertEquals(0.5f, hit.uv.x, 1e-5f)
        assertEquals(0.5f, hit.uv.y, 1e-5f)
        // A tap off the panel (above it) misses.
        val (o2, d2) = HudLayout.pickRay(0f, 0.9f, 2f, e, 1f, 0f, 0f)
        assertNull(HudLayout.pick(o2, d2, listOf(prim)))
    }

    // --- Wire -----------------------------------------------------------------

    @Test fun objectGrabCarriesOneSurfaceInfoBlock() {
        val out = Messages.objectGrab(agent, session, 4242, 3, Vec3(0f, 0.25f, -0.5f), Vec3(0.1f, 0.2f, 0f), Vec3(0.3f, 0.4f, 0f))
        assertEquals(Msg.ObjectGrab, out.id)
        assertTrue(out.reliable)
        val r = WireReader(out.body)
        assertEquals(agent, r.uuid()); assertEquals(session, r.uuid())
        assertEquals(4242L, r.u32())
        r.vec3() // grab offset
        assertEquals(1, r.u8())
        assertEquals(3, r.s32())
        val pos = r.vec3(); assertEquals(0.25f, pos[1], 1e-6f); assertEquals(-0.5f, pos[2], 1e-6f)
        val uv = r.vec3(); assertEquals(0.1f, uv[0], 1e-6f); assertEquals(0.2f, uv[1], 1e-6f)
        val st = r.vec3(); assertEquals(0.3f, st[0], 1e-6f); assertEquals(0.4f, st[1], 1e-6f)
        r.vec3(); r.vec3() // normal, binormal
    }

    @Test fun objectDeGrabMirrorsTheGrabWithoutTheOffset() {
        val out = Messages.objectDeGrab(agent, session, 99, 0, Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0f))
        assertEquals(Msg.ObjectDeGrab, out.id)
        val r = WireReader(out.body)
        r.uuid(); r.uuid()
        assertEquals(99L, r.u32())
        assertEquals(1, r.u8()) // SurfaceInfo count follows the local id directly
    }
}

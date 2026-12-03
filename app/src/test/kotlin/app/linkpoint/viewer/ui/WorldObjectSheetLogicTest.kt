package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class WorldObjectSheetLogicTest {

    @Test
    fun resolveObjectOwnerNameShowsEmDashWhenUnknownOrZeroUuid() {
        val objNoOwner = SimObject(localId = 12L, fullId = UUID(1, 12), ownerId = null)
        assertEquals("—", resolveObjectOwnerName(objNoOwner, props = null, knownNames = emptyMap()))

        val zeroOwner = UUID(0L, 0L)
        val propsZero = ObjectPropertiesInfo(objectId = UUID(1, 12), ownerId = zeroOwner)
        assertEquals("—", resolveObjectOwnerName(objNoOwner, props = propsZero, knownNames = mapOf(zeroOwner to "Ignored")))

        val realOwner = UUID(0xCAFE, 0xBABE)
        val propsKnown = ObjectPropertiesInfo(objectId = UUID(1, 12), ownerId = realOwner)
        // Before UUIDNameReply arrives, still "—" (never fabricated)
        assertEquals("—", resolveObjectOwnerName(objNoOwner, props = propsKnown, knownNames = emptyMap()))
        // Once UUIDNameReply arrives, shows resolved resident name
        assertEquals("Ada Lovelace", resolveObjectOwnerName(objNoOwner, props = propsKnown, knownNames = mapOf(realOwner to "Ada Lovelace")))
    }

    @Test
    fun resolveObjectDisplayNamePrioritizesSimulatorPropertiesThenKnownNamesThenHoverText() {
        val fullId = UUID(0x1111, 2222L)
        val obj = SimObject(localId = 77L, fullId = fullId, text = "Click to open door\nSecond line")

        assertEquals("Click to open door", resolveObjectDisplayName(obj, props = null, knownNames = emptyMap()))
        assertEquals("Cached Door", resolveObjectDisplayName(obj, props = null, knownNames = mapOf(fullId to "Cached Door")))

        val props = ObjectPropertiesInfo(objectId = fullId, name = "Sci-Fi Airlock")
        assertEquals("Sci-Fi Airlock", resolveObjectDisplayName(obj, props = props, knownNames = mapOf(fullId to "Cached Door")))

        val bare = SimObject(localId = 88L)
        assertEquals("Object #88", resolveObjectDisplayName(bare, props = null, knownNames = emptyMap()))
    }

    @Test
    fun geometryKindLabelDistinguishesPrimMeshAndSculpt() {
        assertEquals("Prim", objectGeometryKindLabel(SimObject(localId = 1L, pcode = PCode.PRIM)))
        assertEquals(
            "Mesh",
            objectGeometryKindLabel(SimObject(localId = 2L, pcode = PCode.PRIM, sculpt = SculptInfo(UUID(1, 1), type = 5))),
        )
        assertEquals(
            "Sculpt",
            objectGeometryKindLabel(SimObject(localId = 3L, pcode = PCode.PRIM, sculpt = SculptInfo(UUID(1, 2), type = 1))),
        )
    }
}

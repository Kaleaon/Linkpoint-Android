package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR

class WorldObjectSheetLogicTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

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
        assertEquals("Unnamed object", resolveObjectDisplayName(bare, props = null, knownNames = emptyMap()))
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
        assertEquals("Object", objectGeometryKindLabel(SimObject(localId = 4L, pcode = 250)))
    }

    @Test
    fun standUpFeedbackChecksBooleanResultAndShowsRlvaBlockedMessage() {
        val actionSheetSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val standBlockedCountInSheet = Regex("""R\.string\.world_action_stand_blocked_rlva""").findAll(actionSheetSrc).count()
        assertTrue(
            "Both WorldActionSheet and ObjectDetailsDialog must show localized 'Stand blocked by RLVa' when standUp() or seated sitOn() is blocked",
            standBlockedCountInSheet >= 2,
        )
        assertTrue(
            "WorldActionSheet and ObjectDetailsDialog must pass local sit offset derived from hit",
            Regex("""WorldPicker\.localSitOffset\(hit,\s*session\.scene\)""").findAll(actionSheetSrc).count() >= 2,
        )

        val areaSearchSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "AreaSearchPanel Stand action must show localized 'Stand blocked by RLVa' resource when standUp() returns false",
            areaSearchSrc.contains("WorldToolsR.string.world_action_stand_blocked_rlva"),
        )

        // SIT_OR_STAND handling was extracted from WorldScreen into
        // WorldInputHandlerEffects; the local sit offset contract is unchanged.
        val inputEffectsSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "WorldInputHandlerEffects SIT_OR_STAND must pass local sit offset derived from hit",
            Regex("""WorldAction\.SIT_OR_STAND\s*->[\s\S]*?WorldPicker\.localSitOffset\(hit,\s*host\.session\.scene\)""")
                .find(inputEffectsSrc) != null,
        )
    }
}

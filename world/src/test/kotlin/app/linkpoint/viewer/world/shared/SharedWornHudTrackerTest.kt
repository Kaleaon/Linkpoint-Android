package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class SharedWornHudTrackerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `discoverWornHuds copies isTemporaryOnRez from SimObject`() {
        val scene = SceneStore()
        val selfLocalId = 1L
        val selfFullId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val persistentFullId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val persistentItemId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val tempFullId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val tempItemId = UUID.fromString("30000000-0000-4000-8000-000000000002")

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfFullId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = persistentFullId,
                parentId = selfLocalId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = persistentItemId,
                updateFlags = 0L,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.1f, 0.2f, 0.1f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = tempFullId,
                parentId = selfLocalId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = tempItemId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.1f, 0.2f, 0.1f),
            ),
        )

        val names = mapOf(
            persistentFullId to "Persistent HUD",
            tempFullId to "Temp Experience HUD",
        )
        val tracker = SharedWornHudTracker(scene = scene, knownName = names::get)

        val discovered = tracker.discoverWornHuds(selfLocalId).associateBy { it.localId }
        assertEquals(2, discovered.size)

        val persistent = discovered.getValue(101L)
        assertEquals("Persistent HUD", persistent.label)
        assertEquals(persistentItemId, persistent.attachItemId)
        assertFalse(persistent.isTemporaryOnRez)

        val temporary = discovered.getValue(102L)
        assertEquals("Temp Experience HUD", temporary.label)
        assertEquals(tempItemId, temporary.attachItemId)
        assertTrue(temporary.isTemporaryOnRez)
    }
}

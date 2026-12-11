package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.selectRezzedBoxCandidate
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskInventoryUnpackTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
            File("../app/src/main/kotlin/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun selectRezzedBoxCandidateRejectsObjectsOwnedByOtherResidents() {
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val otherObjId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val rezTarget = Vec3(128f, 128f, 30f)

        val strangerBox = SimObject(
            localId = 100L,
            fullId = otherObjId,
            ownerId = otherId,
            position = rezTarget,
        )
        val props = mapOf(
            otherObjId to ObjectPropertiesInfo(
                objectId = otherObjId,
                name = "Cyberpunk Jacket Box",
                ownerId = otherId,
            ),
        )

        val selected = selectRezzedBoxCandidate(
            candidates = listOf(strangerBox),
            selfId = selfId,
            boxName = "Cyberpunk Jacket Box",
            objectProperties = props,
            rezTarget = rezTarget,
        )
        assertNull("Must never select an object owned by another resident", selected)
    }

    @Test
    fun selectRezzedBoxCandidateReturnsNullWhenSelfIdIsUnknownOrOwnedObjectIsFarAndUnnamed() {
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val rezTarget = Vec3(128f, 128f, 30f)
        val farOwned = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            ownerId = selfId,
            position = Vec3(200f, 200f, 30f),
        )

        assertNull(
            selectRezzedBoxCandidate(
                candidates = listOf(farOwned),
                selfId = null,
                boxName = "Starter Box",
                objectProperties = emptyMap(),
                rezTarget = rezTarget,
            ),
        )
        assertNull(
            selectRezzedBoxCandidate(
                candidates = listOf(farOwned),
                selfId = selfId,
                boxName = "Starter Box",
                objectProperties = emptyMap(),
                rezTarget = rezTarget,
            ),
        )
    }

    @Test
    fun selectRezzedBoxCandidateMatchesOwnedObjectByNameOrProximity() {
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val rezTarget = Vec3(128f, 128f, 30f)

        val strangerNear = SimObject(localId = 1L, fullId = UUID.randomUUID(), ownerId = otherId, position = rezTarget)
        val ownedNear = SimObject(localId = 2L, fullId = UUID.randomUUID(), ownerId = selfId, position = Vec3(129f, 128f, 30f))
        val ownedNamedFarId = UUID.randomUUID()
        val ownedNamedFar = SimObject(localId = 3L, fullId = ownedNamedFarId, ownerId = selfId, position = Vec3(150f, 150f, 30f))

        // Proximity match when properties have not arrived yet.
        val byProximity = selectRezzedBoxCandidate(
            candidates = listOf(strangerNear, ownedNear),
            selfId = selfId,
            boxName = "My Dress Box",
            objectProperties = emptyMap(),
            rezTarget = rezTarget,
        )
        assertEquals(2L, byProximity?.localId)

        // Exact name match takes precedence among owned objects.
        val props = mapOf(
            ownedNamedFarId to ObjectPropertiesInfo(
                objectId = ownedNamedFarId,
                name = "my dress box",
                ownerId = selfId,
            ),
        )
        val byName = selectRezzedBoxCandidate(
            candidates = listOf(strangerNear, ownedNear, ownedNamedFar),
            selfId = selfId,
            boxName = "My Dress Box",
            objectProperties = props,
            rezTarget = rezTarget,
        )
        assertEquals(3L, byName?.localId)
    }

    @Test
    fun unpackBoxItemNeverCallsDeleteObjectAndSheetsExposeInWorldUnpackActions() {
        val hostSrc = readAppSource("app/linkpoint/viewer/ViewerHost.kt")
        val unpackBody = hostSrc.substringAfter("fun unpackBoxItem(").substringBefore("fun unpackRezzedObject(")
        assertFalse("unpackBoxItem must never call deleteObject", unpackBody.contains("deleteObject"))
        assertTrue("unpackBoxItem must return boxes via takeObject", unpackBody.contains("session.takeObject("))
        assertTrue("unpackBoxItem must verify folder via fetchInventoryFolder", unpackBody.contains("fetchInventoryFolder"))
        assertTrue("unpackBoxItem must use selectRezzedBoxCandidate", unpackBody.contains("selectRezzedBoxCandidate"))

        val buildSrc = readAppSource("app/linkpoint/viewer/ui/BuildStudioSheet.kt")
        assertTrue(buildSrc.contains("world_build_studio_copy_all_to_inventory"))
        assertTrue(buildSrc.contains("contents_copy_to_inventory"))
        assertTrue(buildSrc.contains("contents_copy_item"))
        assertTrue(buildSrc.contains("contents_error_banner"))
        assertTrue(buildSrc.contains("contents_retry"))
        assertTrue(buildSrc.contains("TaskInventoryLoadState.Failed"))

        val worldActionSrc = readAppSource("app/linkpoint/viewer/ui/WorldActionSheet.kt")
        assertTrue(worldActionSrc.contains("world_action_unpack"))
        assertTrue(worldActionSrc.contains("host.unpackRezzedObject("))
    }
}

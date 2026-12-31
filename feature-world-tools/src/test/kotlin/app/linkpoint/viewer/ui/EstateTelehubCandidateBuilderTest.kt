package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.util.LocaleCollation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID

class EstateTelehubCandidateBuilderTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun quantizeTelehubAgentPositionPreservesNullAndQuantizes1mCells() {
        assertNull(quantizeTelehubAgentPosition1m(null))
        assertEquals(
            Vec3(128f, 128f, 24f),
            quantizeTelehubAgentPosition1m(Vec3(128.1f, 128.9f, 24.99f)),
        )
        assertEquals(
            Vec3(0f, 0f, 0f),
            quantizeTelehubAgentPosition1m(Vec3(-0.0f, 0.2f, 0.9f)),
        )
        assertEquals(
            Vec3(-2f, 10f, 0f),
            quantizeTelehubAgentPosition1m(Vec3(-1.2f, 10.7f, 0.1f)),
        )
    }

    @Test
    fun buildNearbyTelehubObjectsFiltersNonRootAndSortsByDistanceOrLocaleName() {
        val scene = SceneStore()
        val idA = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val idB = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val idAvatar = UUID.fromString("00000000-0000-0000-0000-000000000003")
        val idAttached = UUID.fromString("00000000-0000-0000-0000-000000000004")
        val idChild = UUID.fromString("00000000-0000-0000-0000-000000000005")

        scene.putForTest(SimObject(localId = 1L, fullId = idA, position = Vec3(140f, 128f, 24f)))
        scene.putForTest(SimObject(localId = 2L, fullId = idB, position = Vec3(130f, 128f, 24f)))
        scene.putForTest(SimObject(localId = 3L, fullId = idAvatar, pcode = PCode.AVATAR, position = Vec3(128f, 128f, 24f)))
        scene.putForTest(SimObject(localId = 4L, fullId = idAttached, attachmentPoint = 2, position = Vec3(128f, 128f, 24f)))
        scene.putForTest(SimObject(localId = 5L, fullId = idChild, parentId = 1L, position = Vec3(128f, 128f, 24f)))
        scene.putForTest(SimObject(localId = 6L, fullId = Messages.NULL_UUID, position = Vec3(128f, 128f, 24f)))

        val props = mapOf(
            idA to ObjectPropertiesInfo(objectId = idA, name = "Alpha Tower"),
            idB to ObjectPropertiesInfo(objectId = idB, name = "Zulu Pad"),
        )
        val collator = LocaleCollation.stringComparator(Locale.US)

        val withPos = buildNearbyTelehubObjects(
            scene = scene,
            objectProperties = props,
            agentPosition = Vec3(128f, 128f, 24f),
            collator = collator,
        )
        assertEquals(listOf("Zulu Pad", "Alpha Tower"), withPos.map { it.name })

        val withoutPos = buildNearbyTelehubObjects(
            scene = scene,
            objectProperties = props,
            agentPosition = null,
            collator = collator,
        )
        assertEquals(listOf("Alpha Tower", "Zulu Pad"), withoutPos.map { it.name })
        assertTrue(withoutPos.all { it.distanceMeters == null })
    }

    @Test
    fun buildNearbyTelehubObjectsHandlesTwoThousandObjectScene() {
        val scene = SceneStore()
        val props = HashMap<UUID, ObjectPropertiesInfo>(2_000)
        for (i in 0 until 2_000) {
            val id = UUID(0x2000L, i.toLong() + 1L)
            scene.putForTest(
                SimObject(
                    localId = 10_000L + i,
                    fullId = id,
                    position = Vec3((i % 256).toFloat(), ((i * 7) % 256).toFloat(), 24.5f),
                ),
            )
            props[id] = ObjectPropertiesInfo(objectId = id, name = "Object %04d".format(Locale.US, i))
        }
        val collator = LocaleCollation.stringComparator(Locale.US)
        val agentPos = Vec3(128f, 128f, 24.5f)

        val result = buildNearbyTelehubObjects(
            scene = scene,
            objectProperties = props,
            agentPosition = agentPos,
            collator = collator,
        )
        assertEquals(2_000, result.size)
        for (i in 1 until result.size) {
            val prev = result[i - 1].distanceMeters ?: Float.MAX_VALUE
            val curr = result[i].distanceMeters ?: Float.MAX_VALUE
            assertTrue("Expected non-decreasing distance order at index $i", prev <= curr)
        }
    }
}

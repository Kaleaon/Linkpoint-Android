package app.linkpoint.viewer.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LinkManagerLayoutTest {
    @Test
    fun twoColumnStudioSpecRendersTwoLinkColumns() {
        assertEquals(2, linkManagerColumnCount(twoColumn = true))
    }

    @Test
    fun singleColumnSpecKeepsOneLinkColumn() {
        assertEquals(1, linkManagerColumnCount(twoColumn = false))
    }

    @Test
    fun uuidSetSaverBounds15000SelectionsUnder32KiBAndRestoresWithinCap() {
        val largeSelection = LinkedHashSet<UUID>(15_000)
        for (i in 0 until 15_000) {
            val _ = largeSelection.add(UUID(0x1000L, i.toLong()))
        }
        val scope = SaverScope { true }
        val savedFind = with(LinkManagerUuidSetSaver) { scope.save(largeSelection) }
        val savedReplaceExcluded = with(LinkManagerUuidSetSaver) { scope.save(largeSelection) }
        val savedBroken = with(LinkManagerUuidSetSaver) { scope.save(largeSelection) }

        assertNotNull(savedFind)
        assertNotNull(savedReplaceExcluded)
        assertNotNull(savedBroken)

        val totalLongs = savedFind!!.size + savedReplaceExcluded!!.size + savedBroken!!.size
        val totalPayloadBytes = totalLongs * Long.SIZE_BYTES
        assertEquals(LINK_MANAGER_SAVED_UUID_CAP * 2, savedFind.size)
        assertTrue(
            "Total saved payload ($totalPayloadBytes bytes) must remain well under 32 KiB",
            totalPayloadBytes < 32 * 1024,
        )

        val restored = LinkManagerUuidSetSaver.restore(savedFind)
        assertNotNull(restored)
        assertEquals(LINK_MANAGER_SAVED_UUID_CAP, restored!!.size)
        assertEquals(largeSelection.take(LINK_MANAGER_SAVED_UUID_CAP).toSet(), restored)
    }
}

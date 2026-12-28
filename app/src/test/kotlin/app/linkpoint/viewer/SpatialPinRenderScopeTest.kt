package app.linkpoint.viewer

import app.linkpoint.core.model.RegionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class SpatialPinRenderScopeTest {
    @Test
    fun scopeRejectsDisconnectedOrMismatchedLoginAndGridAndChangesOnSameNameRegionHandoff() {
        val resident = UUID.randomUUID()
        val otherResident = UUID.randomUUID()
        val region = RegionInfo(name = "Ahern", access = null, handle = 1L)
        fun scope(
            connected: Boolean = true,
            expectedId: UUID = resident,
            currentId: UUID = resident,
            grid: String = "agni",
            currentRegion: RegionInfo = region,
            epoch: Long = 1L,
        ) = resolveSpatialPinRenderScope(
            connected = connected,
            expectedResidentId = expectedId,
            residentId = currentId,
            accountScope = "agni::resident",
            sessionGrid = "agni",
            activeGrid = grid,
            region = currentRegion,
            accountEpoch = epoch,
        )

        val initial = requireNotNull(scope())
        assertEquals("Ahern", initial.regionName)
        assertNull(scope(connected = false))
        assertNull(scope(expectedId = otherResident))
        assertNull(scope(currentId = otherResident))
        assertNull(scope(grid = "aditi"))
        assertNotEquals(initial, scope(currentRegion = region.copy(handle = 2L)))
        assertNotEquals(initial, scope(currentRegion = region.copy(regionId = UUID.randomUUID())))
        assertNotEquals(initial, scope(epoch = 2L))
    }
}

package app.linkpoint.viewer.ui

import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StargateChevronSectorTest {

    @Test
    fun forDestinationMapsAllThirteenDestinationsToExpectedSectors() {
        val expected = mapOf(
            NavDestination.CHAT to StargateChevronSector.COMMS,
            NavDestination.FRIENDS to StargateChevronSector.CONTACTS,
            NavDestination.RADAR to StargateChevronSector.CONTACTS,
            NavDestination.GROUPS to StargateChevronSector.CONTACTS,
            NavDestination.MAP to StargateChevronSector.CARTOGRAPHY,
            NavDestination.PARCEL to StargateChevronSector.CARTOGRAPHY,
            NavDestination.WORLD to StargateChevronSector.GATE_ROOM,
            NavDestination.INVENTORY to StargateChevronSector.ARMORY,
            NavDestination.OUTFITS to StargateChevronSector.ARMORY,
            NavDestination.OBJECTS to StargateChevronSector.OPERATIONS,
            NavDestination.TRANSACTIONS to StargateChevronSector.OPERATIONS,
            NavDestination.MUTE_LIST to StargateChevronSector.COMMAND,
            NavDestination.MORE to StargateChevronSector.COMMAND,
        )

        assertEquals(
            "Expected exhaustive mapping for all 13 NavDestination entries",
            NavDestination.entries.size,
            expected.size,
        )

        for (destination in NavDestination.entries) {
            val sector = StargateChevronSector.forDestination(destination)
            assertEquals("Unexpected sector for $destination", expected[destination], sector)
            assertTrue(
                "Chevron index for $destination must be in 0..6",
                sector.chevronIndex in 0 until StargateChevronSector.CHEVRON_COUNT,
            )
            assertEquals(sector.chevronIndex + 1, sector.chevronNumber)
            assertNotEquals(0, sector.labelRes)
        }
    }

    @Test
    fun secondaryDestinationsLockSemanticSectorsWithoutModuloSevenCollisions() {
        assertEquals(5, StargateChevronSector.forDestination(NavDestination.OBJECTS).chevronIndex)
        assertEquals(6, StargateChevronSector.forDestination(NavDestination.OBJECTS).chevronNumber)
        assertEquals(R.string.shell_stargate_sector_operations, StargateChevronSector.forDestination(NavDestination.OBJECTS).labelRes)

        assertEquals(2, StargateChevronSector.forDestination(NavDestination.PARCEL).chevronIndex)
        assertEquals(3, StargateChevronSector.forDestination(NavDestination.PARCEL).chevronNumber)
        assertEquals(R.string.shell_stargate_sector_cartography, StargateChevronSector.forDestination(NavDestination.PARCEL).labelRes)

        assertEquals(5, StargateChevronSector.forDestination(NavDestination.TRANSACTIONS).chevronIndex)
        assertEquals(6, StargateChevronSector.forDestination(NavDestination.TRANSACTIONS).chevronNumber)

        assertEquals(6, StargateChevronSector.forDestination(NavDestination.MUTE_LIST).chevronIndex)
        assertEquals(7, StargateChevronSector.forDestination(NavDestination.MUTE_LIST).chevronNumber)
        assertEquals(R.string.shell_stargate_sector_command, StargateChevronSector.forDestination(NavDestination.MUTE_LIST).labelRes)

        assertEquals(6, StargateChevronSector.forDestination(NavDestination.MORE).chevronIndex)
        assertEquals(7, StargateChevronSector.forDestination(NavDestination.MORE).chevronNumber)
    }

    @Test
    fun allSevenChevronIndicesAreCoveredByDistinctSectors() {
        assertEquals(StargateChevronSector.CHEVRON_COUNT, StargateChevronSector.entries.size)
        assertEquals(
            (0 until StargateChevronSector.CHEVRON_COUNT).toList(),
            StargateChevronSector.entries.map { it.chevronIndex },
        )
        val coveredIndices = NavDestination.entries
            .map { StargateChevronSector.forDestination(it).chevronIndex }
            .toSet()
        assertEquals((0 until StargateChevronSector.CHEVRON_COUNT).toSet(), coveredIndices)
    }
}

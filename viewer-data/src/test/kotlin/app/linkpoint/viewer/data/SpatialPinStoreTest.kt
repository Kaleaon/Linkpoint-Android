package app.linkpoint.viewer.data

import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class SpatialPinStoreTest {
    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun crudPersistsAcrossStoreRestartWithMultilineNotesAndEscapedPipes() {
        val root = tempFolder.newFolder("spatial_pins")
        val store1 = SpatialPinStore(root)
        val scope = "agni::alice_resident"
        val pinId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")

        val initialRev = store1.revision.value
        store1.upsertPin(
            accountScope = scope,
            pin = SpatialPin(
                id = pinId,
                gridScope = "agni",
                regionName = "Nautilus City",
                x = 142f,
                y = 112f,
                z = 26f,
                title = "Sunset | Pier",
                note = "Line 1 | pipe\nLine 2 \\ slash",
                category = SpatialPinCategory.PHOTO_SPOT,
                color = SpatialPinColor.AMBER,
                createdAtEpochMs = 1_000L,
                updatedAtEpochMs = 1_000L,
            ),
        )
        assertTrue(store1.revision.value > initialRev)
        assertTrue(store1.hasAnyPins(scope))

        // Re-open store from disk to verify persistence across process restarts.
        val store2 = SpatialPinStore(root)
        val loaded = store2.loadPins(scope)
        assertEquals(1, loaded.size)
        val restored = loaded.single()
        assertEquals(pinId, restored.id)
        assertEquals("Sunset | Pier", restored.title)
        assertEquals("Line 1 | pipe\nLine 2 \\ slash", restored.note)
        assertEquals(SpatialPinCategory.PHOTO_SPOT, restored.category)
        assertEquals(SpatialPinColor.AMBER, restored.color)

        // Update existing pin
        store2.upsertPin(
            accountScope = scope,
            pin = restored.copy(title = "Updated Pier", updatedAtEpochMs = 2_000L),
        )
        assertEquals("Updated Pier", store2.loadPins(scope).single().title)

        // Delete pin
        assertTrue(store2.deletePin(scope, pinId))
        assertFalse(store2.hasAnyPins(scope))
        assertTrue(store2.loadPins(scope).isEmpty())
    }

    @Test
    fun regionReadRejectsWrongGridEvenIfPinWasStoredInSameAccountScope() {
        val store = SpatialPinStore(tempFolder.newFolder("spatial_pin_grid_guard"))
        val scope = "agni::alice"
        val local = SpatialPin(
            gridScope = "agni",
            regionName = "Ahern",
            x = 100f,
            y = 100f,
            z = 25f,
            title = "Correct grid",
        )
        val foreign = local.copy(
            id = UUID.randomUUID(),
            gridScope = "aditi",
            title = "Wrong grid",
        )
        store.upsertPin(scope, local)
        store.upsertPin(scope, foreign)
        store.upsertPin("agni::bob", local.copy(id = UUID.randomUUID(), title = "Other account"))

        assertEquals(listOf(local.id), store.loadPinsForRegion(scope, "ahern", gridScope = "agni").map { it.id })
        assertEquals(listOf(foreign.id), store.loadPinsForRegion(scope, "ahern", gridScope = "aditi").map { it.id })
        assertTrue(store.loadPinsForRegion(scope, "ahern", gridScope = "unknown").isEmpty())
    }

    @Test
    fun accountAndGridIsolationAndRegionFiltering() {
        val root = tempFolder.newFolder("spatial_pins_isolation")
        val store = SpatialPinStore(root)

        store.upsertPin(
            accountScope = "agni::alice",
            pin = SpatialPin(
                gridScope = "agni",
                regionName = "Ahern",
                x = 100f,
                y = 100f,
                z = 25f,
                title = "Alice Ahern",
            ),
        )
        store.upsertPin(
            accountScope = "agni::alice",
            pin = SpatialPin(
                gridScope = "agni",
                regionName = "Nautilus City",
                x = 50f,
                y = 60f,
                z = 30f,
                title = "Alice Nautilus",
            ),
        )
        store.upsertPin(
            accountScope = "aditi::bob",
            pin = SpatialPin(
                gridScope = "aditi",
                regionName = "Ahern",
                x = 120f,
                y = 120f,
                z = 25f,
                title = "Bob Beta",
            ),
        )

        val aliceAhern = store.loadPinsForRegion("agni::alice", "ahern")
        assertEquals(1, aliceAhern.size)
        assertEquals("Alice Ahern", aliceAhern.single().title)

        val bobPins = store.loadPins("aditi::bob")
        assertEquals(1, bobPins.size)
        assertEquals("Bob Beta", bobPins.single().title)

        store.clearGrid("aditi")
        assertTrue(store.loadPins("aditi::bob").isEmpty())
        assertEquals(2, store.loadPins("agni::alice").size)

        store.clearAccount("agni::alice")
        assertTrue(store.loadPins("agni::alice").isEmpty())
    }

    @Test
    fun importPinsEnforcesPerAccountCapKeepingNewest() {
        val root = tempFolder.newFolder("spatial_pins_cap")
        val store = SpatialPinStore(root, maxPinsPerAccount = 3)
        val scope = "agni::alice"

        val entries = (1..5).map { idx ->
            SharedSpatialPinEntry(
                regionName = "Sandbox",
                x = idx * 10f,
                y = idx * 10f,
                z = 25f,
                title = "Pin $idx",
                note = "Note $idx",
                category = SpatialPinCategory.LANDMARK,
                color = SpatialPinColor.VIOLET,
            )
        }
        val imported = store.importPins(
            accountScope = scope,
            entries = entries,
            gridScope = "agni",
            nowMs = 10_000L,
        )
        assertEquals(5, imported.size)

        val stored = store.loadPins(scope)
        assertEquals(3, stored.size)
        assertEquals(listOf("Pin 5", "Pin 4", "Pin 3"), stored.map { it.title })
    }
}

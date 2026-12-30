package app.linkpoint.viewer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenSubViewRegistryTest {

    @Test
    fun activeSubViewFlowEmitsInitialAndIgnoresUnrelatedScreenChanges() = runTest {
        val registry = ScreenSubViewRegistry()
        val emissions = mutableListOf<String>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            registry.activeSubViewFlow(ScreenSubViewRegistry.SCREEN_INVENTORY).collect { emissions.add(it) }
        }

        assertEquals(listOf("all"), emissions)

        // Switching sub-views on unrelated screens must not emit to the inventory collector.
        registry.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        registry.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "online")
        registry.select(ScreenSubViewRegistry.SCREEN_MAP, "mini")
        // Re-selecting the current inventory sub-view is also a no-op.
        registry.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        assertEquals(listOf("all"), emissions)

        // Changing the inventory sub-view emits once.
        registry.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "recent")
        assertEquals(listOf("all", "recent"), emissions)

        // Subsequent unrelated screen switches remain suppressed.
        registry.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        assertEquals(listOf("all", "recent"), emissions)

        // Resetting restores default and emits once; a second reset emits nothing.
        registry.reset()
        assertEquals(listOf("all", "recent", "all"), emissions)
        registry.reset()
        assertEquals(listOf("all", "recent", "all"), emissions)

        job.cancel()
    }

    @Test
    fun activeSubViewFlowNormalizesScreenKeyCaseAndIgnoresInvalidSubViews() = runTest {
        val registry = ScreenSubViewRegistry()
        val emissions = mutableListOf<String>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            registry.activeSubViewFlow("inventory").collect { emissions.add(it) }
        }

        assertEquals(listOf("all"), emissions)

        registry.select("inventory", "not_a_real_tab")
        assertEquals(listOf("all"), emissions)

        registry.select("inventory", "worn")
        assertEquals(listOf("all", "worn"), emissions)

        job.cancel()
    }

    @Test
    fun widthPolicyModeStateTracksParcelBoundsAndOutfitsGridModesAndResets() {
        val registry = ScreenSubViewRegistry()

        assertFalse(registry.parcelTerraformBoundsActive.value)
        assertTrue(registry.isOutfitsGridMode("saved"))
        assertTrue(registry.isOutfitsGridMode("starters"))

        registry.setParcelTerraformBoundsActive(true)
        registry.setOutfitsGridMode("saved", false)
        assertTrue(registry.parcelTerraformBoundsActive.value)
        assertFalse(registry.isOutfitsGridMode("saved"))
        assertTrue(registry.isOutfitsGridMode("starters"))

        registry.setOutfitsGridMode("starters", false)
        assertFalse(registry.isOutfitsGridMode("starters"))

        registry.reset()
        assertFalse(registry.parcelTerraformBoundsActive.value)
        assertTrue(registry.isOutfitsGridMode("saved"))
        assertTrue(registry.isOutfitsGridMode("starters"))
    }
}

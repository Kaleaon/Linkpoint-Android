package app.linkpoint.viewer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
    fun widthPolicySubViewModesTrackParcelBoundsAndOutfitsGridAndReset() {
        val registry = ScreenSubViewRegistry()

        assertEquals(false, registry.parcelTerraformBoundsActive.value)
        assertEquals(emptyMap<String, Boolean>(), registry.outfitsGridModes.value)
        assertEquals(false, registry.radarTwoPaneActive.value)
        assertEquals(false, registry.friendsTwoPaneActive.value)

        registry.setParcelTerraformBoundsActive(true)
        registry.setOutfitsGridMode("saved", false)
        registry.setOutfitsGridMode("starters", true)
        registry.setRadarTwoPaneActive(true)
        registry.setFriendsTwoPaneActive(true)

        assertEquals(true, registry.parcelTerraformBoundsActive.value)
        assertEquals(mapOf("saved" to false, "starters" to true), registry.outfitsGridModes.value)
        assertEquals(true, registry.radarTwoPaneActive.value)
        assertEquals(true, registry.friendsTwoPaneActive.value)

        registry.reset()

        assertEquals(false, registry.parcelTerraformBoundsActive.value)
        assertEquals(emptyMap<String, Boolean>(), registry.outfitsGridModes.value)
        assertEquals(false, registry.radarTwoPaneActive.value)
        assertEquals(false, registry.friendsTwoPaneActive.value)
    }

    @Test
    fun activeWidthPoliciesTrackOverridesCaseInsensitivelyAndClearOnClearOrReset() = runTest {
        val registry = ScreenSubViewRegistry()
        val chatEmissions = mutableListOf<SubViewBarWidthPolicy?>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            registry.activeWidthPolicyFlow("chat").collect { chatEmissions.add(it) }
        }

        assertEquals(listOf<SubViewBarWidthPolicy?>(null), chatEmissions)
        assertEquals(null, registry.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT))
        assertEquals(emptyMap<String, SubViewBarWidthPolicy>(), registry.activeWidthPolicies.value)

        // Setting an unrelated screen must not emit to the CHAT collector.
        registry.setActiveWidthPolicy("outfits", SubViewBarWidthPolicy.WIDE_GRID)
        assertEquals(SubViewBarWidthPolicy.WIDE_GRID, registry.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals(listOf<SubViewBarWidthPolicy?>(null), chatEmissions)

        // Setting CHAT emits once and deduplicates identical updates.
        registry.setActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT, SubViewBarWidthPolicy.FULL_WORKSPACE)
        registry.setActiveWidthPolicy("chat", SubViewBarWidthPolicy.FULL_WORKSPACE)
        assertEquals(SubViewBarWidthPolicy.FULL_WORKSPACE, registry.activeWidthPolicy("chat"))
        assertEquals(
            listOf(null, SubViewBarWidthPolicy.FULL_WORKSPACE),
            chatEmissions,
        )

        // Clearing CHAT removes only CHAT and deduplicates repeat clears.
        registry.clearActiveWidthPolicy("chat")
        registry.clearActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT)
        assertEquals(null, registry.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT))
        assertEquals(SubViewBarWidthPolicy.WIDE_GRID, registry.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals(
            listOf(null, SubViewBarWidthPolicy.FULL_WORKSPACE, null),
            chatEmissions,
        )

        // Reset clears all remaining screen overrides.
        registry.setActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT, SubViewBarWidthPolicy.READING)
        registry.reset()
        assertEquals(emptyMap<String, SubViewBarWidthPolicy>(), registry.activeWidthPolicies.value)
        assertEquals(null, registry.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS))
        assertEquals(null, registry.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT))
        assertEquals(
            listOf(null, SubViewBarWidthPolicy.FULL_WORKSPACE, null, SubViewBarWidthPolicy.READING, null),
            chatEmissions,
        )

        job.cancel()
    }

    @Test
    fun soundScreenRegistersMixerUiSoundsAndAlertsAsLiveShellConsumer() {
        val registry = ScreenSubViewRegistry()

        assertEquals(
            listOf("mixer", "ui_sounds", "alerts"),
            registry.entriesFor(ScreenSubViewRegistry.SCREEN_SOUND).map { it.id },
        )
        assertEquals("mixer", registry.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
        assertEquals(true, ScreenSubViewRegistry.hasLiveShellConsumer(ScreenSubViewRegistry.SCREEN_SOUND))

        registry.select(ScreenSubViewRegistry.SCREEN_SOUND, "ui_sounds")
        assertEquals("ui_sounds", registry.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))

        registry.select(ScreenSubViewRegistry.SCREEN_SOUND, "alerts")
        assertEquals("alerts", registry.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))

        registry.reset()
        assertEquals("mixer", registry.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
    }

    @Test
    fun gesturesScreenRegistersListAndEditorAsLiveShellConsumer() {
        val registry = ScreenSubViewRegistry()

        val entries = registry.entriesFor(ScreenSubViewRegistry.SCREEN_GESTURES)
        assertEquals(listOf("list", "editor"), entries.map { it.id })
        assertEquals(listOf("01", "02"), entries.map { it.code })
        assertEquals("list", registry.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
        assertEquals(true, ScreenSubViewRegistry.hasLiveShellConsumer(ScreenSubViewRegistry.SCREEN_GESTURES))

        registry.select(ScreenSubViewRegistry.SCREEN_GESTURES, "editor")
        assertEquals("editor", registry.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))

        registry.reset()
        assertEquals("list", registry.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
    }
}

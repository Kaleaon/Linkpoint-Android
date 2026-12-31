package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.KEY_COMPACT_GROUPS_SLOT
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.compactGroupsSlot
import app.linkpoint.viewer.data.navigationLayoutSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostNavigationLayoutSettingsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): Triple<ViewerHost, Prefs, SharedPreferences> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("nav_layout_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs).also { createdHosts += it }
        return Triple(host, prefs, sp)
    }

    @Test
    fun updateNavigationLayoutSettingsClearsCompactGroupsSlotInMemoryAndPrefs() {
        val (host, prefs, sp) = createHost("update_clears_slot")
        host.setCompactGroupsSlot("MAP")
        assertEquals("MAP", host.compactGroupsSlot.value)
        assertEquals("MAP", prefs.compactGroupsSlot)

        val expected = NavigationLayoutPreset.EXPLORER.toSettings()
        host.updateNavigationLayoutSettings { expected }

        assertEquals(expected, host.navigationLayoutSettings.value)
        assertEquals(expected, prefs.navigationLayoutSettings)
        assertEquals("", host.compactGroupsSlot.value)
        assertEquals("", prefs.compactGroupsSlot)
        assertFalse(sp.contains(KEY_COMPACT_GROUPS_SLOT))

        host.resetNavigationLayoutSettings()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        assertEquals("", host.compactGroupsSlot.value)
        assertEquals("", prefs.compactGroupsSlot)
        assertFalse(sp.contains(KEY_COMPACT_GROUPS_SLOT))
    }

    @Test
    fun resetNavigationLayoutSettingsClearsCompactGroupsSlotEvenWhenAlreadyDefault() {
        val (host, prefs, sp) = createHost("reset_noop_clears_slot")
        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        host.setCompactGroupsSlot("FRIENDS")
        assertEquals("FRIENDS", host.compactGroupsSlot.value)
        assertEquals("FRIENDS", prefs.compactGroupsSlot)

        host.resetNavigationLayoutSettings()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        assertEquals(NavigationLayoutSettings.DEFAULT, prefs.navigationLayoutSettings)
        assertEquals("", host.compactGroupsSlot.value)
        assertEquals("", prefs.compactGroupsSlot)
        assertFalse(sp.contains(KEY_COMPACT_GROUPS_SLOT))
    }

    @Test
    fun resetNavigationLayoutSettingsClearsStalePrefsCompactGroupsSlotWhenMemoryIsEmpty() {
        val (host, prefs, sp) = createHost("reset_stale_prefs_slot")
        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        assertEquals("", host.compactGroupsSlot.value)
        val _ = sp.edit().putString(KEY_COMPACT_GROUPS_SLOT, "INVENTORY").commit()
        assertEquals("INVENTORY", prefs.compactGroupsSlot)

        host.resetNavigationLayoutSettings()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        assertEquals("", host.compactGroupsSlot.value)
        assertEquals("", prefs.compactGroupsSlot)
        assertFalse(sp.contains(KEY_COMPACT_GROUPS_SLOT))
    }

    @Test
    fun upgradeLaunchMigratesLegacyCompactGroupsSlotBeforeInitializingHostCompactGroupsSlot() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(
            "nav_layout_upgrade_launch_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().putString(KEY_COMPACT_GROUPS_SLOT, "INVENTORY").commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)

        val host = ViewerHost(app, prefs).also { createdHosts += it }

        val expectedMigrated = NavigationLayoutSettings.DEFAULT.swap(
            NavigationLayoutSettings.KEY_INVENTORY,
            NavigationLayoutSettings.KEY_GROUPS,
        )
        assertEquals(expectedMigrated, host.navigationLayoutSettings.value)
        assertEquals(expectedMigrated, prefs.navigationLayoutSettings)
        assertEquals(
            "ViewerHost must initialize compactGroupsSlot empty after one-shot migration",
            "",
            host.compactGroupsSlot.value,
        )
        assertEquals("", prefs.compactGroupsSlot)
        assertFalse(sp.contains(KEY_COMPACT_GROUPS_SLOT))
    }

    @Test
    fun unrelatedLayoutEditsPreserveActiveLegacyCompactGroupsSlotAndClearLegacyKey() {
        val expectedSwapped = NavigationLayoutSettings.DEFAULT.swap(
            NavigationLayoutSettings.KEY_INVENTORY,
            NavigationLayoutSettings.KEY_GROUPS,
        )

        val (hideHost, hidePrefs, hideSp) = createHost("preserve_on_hide")
        hideHost.setCompactGroupsSlot("INVENTORY")
        hideHost.updateNavigationLayoutSettings { it.toggleHidden(NavigationLayoutSettings.KEY_PARCEL) }
        assertEquals(
            expectedSwapped.withHidden(NavigationLayoutSettings.KEY_PARCEL, true),
            hideHost.navigationLayoutSettings.value,
        )
        assertEquals("", hideHost.compactGroupsSlot.value)
        assertEquals("", hidePrefs.compactGroupsSlot)
        assertFalse(hideSp.contains(KEY_COMPACT_GROUPS_SLOT))

        val (moveHost, movePrefs, moveSp) = createHost("preserve_on_move")
        moveHost.setCompactGroupsSlot("INVENTORY")
        moveHost.updateNavigationLayoutSettings { it.moveUp(NavigationLayoutSettings.KEY_MAP) }
        assertEquals(
            expectedSwapped.moveUp(NavigationLayoutSettings.KEY_MAP),
            moveHost.navigationLayoutSettings.value,
        )
        assertEquals("", moveHost.compactGroupsSlot.value)
        assertEquals("", movePrefs.compactGroupsSlot)
        assertFalse(moveSp.contains(KEY_COMPACT_GROUPS_SLOT))

        val (swapHost, swapPrefs, swapSp) = createHost("preserve_on_swap")
        swapHost.setCompactGroupsSlot("INVENTORY")
        swapHost.updateNavigationLayoutSettings {
            it.swap(NavigationLayoutSettings.KEY_CHAT, NavigationLayoutSettings.KEY_FRIENDS)
        }
        assertEquals(
            expectedSwapped.swap(NavigationLayoutSettings.KEY_CHAT, NavigationLayoutSettings.KEY_FRIENDS),
            swapHost.navigationLayoutSettings.value,
        )
        assertEquals("", swapHost.compactGroupsSlot.value)
        assertEquals("", swapPrefs.compactGroupsSlot)
        assertFalse(swapSp.contains(KEY_COMPACT_GROUPS_SLOT))

        val (slotsHost, slotsPrefs, slotsSp) = createHost("preserve_on_slots")
        slotsHost.setCompactGroupsSlot("INVENTORY")
        slotsHost.updateNavigationLayoutSettings { it.withCompactPrimarySlots(5) }
        assertEquals(
            expectedSwapped.withCompactPrimarySlots(5),
            slotsHost.navigationLayoutSettings.value,
        )
        assertEquals("", slotsHost.compactGroupsSlot.value)
        assertEquals("", slotsPrefs.compactGroupsSlot)
        assertFalse(slotsSp.contains(KEY_COMPACT_GROUPS_SLOT))
    }
}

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
}

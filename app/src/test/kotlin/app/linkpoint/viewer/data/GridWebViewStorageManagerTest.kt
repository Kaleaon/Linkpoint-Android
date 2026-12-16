package app.linkpoint.viewer.data

import android.webkit.WebView
import app.linkpoint.core.TestSignal
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

internal class FakeWebViewProfileBackend(
    var multiProfileSupported: Boolean = true,
) : WebViewProfileBackend {
    // Mutations may arrive on the Android main thread while a test awaits them on its own
    // thread (see GridWebViewStorageRobolectricTest), so collections are thread-safe and
    // every mutation signals [changed] for event-driven awaiting instead of polling.
    val profiles: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    val boundProfiles = CopyOnWriteArrayList<Pair<WebView, String>>()
    val clearedProfiles = CopyOnWriteArrayList<String>()
    val deletedProfiles = CopyOnWriteArrayList<String>()
    val clearedHttpCacheViews = CopyOnWriteArrayList<WebView>()

    @Volatile
    var defaultProfileClearCount: Int = 0
    val changed = TestSignal()

    override fun isMultiProfileSupported(): Boolean = multiProfileSupported

    override fun setProfile(webView: WebView, profileName: String) {
        val _ = profiles.add(profileName)
        val _ = boundProfiles.add(webView to profileName)
        changed.signal()
    }

    override fun getAllProfileNames(): List<String> = profiles.toList()

    override fun clearProfileData(profileName: String) {
        val _ = clearedProfiles.add(profileName)
        changed.signal()
    }

    override fun deleteProfile(profileName: String): Boolean {
        val _ = deletedProfiles.add(profileName)
        val removed = profiles.remove(profileName)
        changed.signal()
        return removed
    }

    override fun clearDefaultProfileData() {
        defaultProfileClearCount++
        changed.signal()
    }

    override fun clearWebViewHttpCache(webView: WebView) {
        val _ = clearedHttpCacheViews.add(webView)
        changed.signal()
    }
}

class GridWebViewStorageManagerTest {

    @Test
    fun profileNamingIsDeterministicAndSanitized() {
        assertEquals("grid_agni", GridWebViewStorageManager.profileNameForGrid(Grid.AGNI))
        assertEquals("grid_aditi", GridWebViewStorageManager.profileNameForGrid(Grid.ADITI))
        assertEquals("grid_osgrid", GridWebViewStorageManager.profileNameForGrid(Grid.OSGRID))
        assertEquals("grid_kitely", GridWebViewStorageManager.profileNameForGrid(Grid.KITELY))
        assertEquals("grid_local", GridWebViewStorageManager.profileNameForGrid(Grid.LOCAL))
        assertEquals("grid_local", GridWebViewStorageManager.profileNameForGridKey("mock"))
        assertEquals("grid_default", GridWebViewStorageManager.profileNameForGridKey(""))

        val customA = Grid(
            key = "custom-alpha",
            label = "Alpha Grid",
            loginUrl = "https://alpha.example.org:8002/",
        )
        val customB = Grid(
            key = "custom-beta",
            label = "Beta Grid",
            loginUrl = "https://beta.example.org:8002/",
        )
        val profileA = GridWebViewStorageManager.profileNameForGrid(customA)
        val profileB = GridWebViewStorageManager.profileNameForGrid(customB)
        assertTrue(GridWebViewStorageManager.isGridProfileName(profileA))
        assertTrue(GridWebViewStorageManager.isGridProfileName(profileB))
        assertNotEquals(profileA, profileB)
        assertEquals(profileA, GridWebViewStorageManager.profileNameForGridKey(GridCacheKey.fromGrid(customA)))

        assertFalse(GridWebViewStorageManager.isGridProfileName("Default"))
        assertFalse(GridWebViewStorageManager.isGridProfileName("grid_"))
        assertFalse(GridWebViewStorageManager.isGridProfileName("other_profile"))
    }

    @Test
    fun clearGridStoragePurgesOnlyTargetGridProfile() {
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        backend.profiles.addAll(listOf("grid_agni", "grid_osgrid", "Default"))
        val dispatched = mutableListOf<Boolean>()
        val manager = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = backend,
            mainThreadExecutor = { r ->
                val _ = dispatched.add(true)
                r.run()
            },
        )

        manager.clearGridStorage(Grid.AGNI.key)

        assertEquals(1, dispatched.size)
        assertEquals(listOf("grid_agni"), backend.clearedProfiles)
        assertEquals(listOf("grid_agni"), backend.deletedProfiles)
        assertTrue("Inactive grid profile must remain intact", "grid_osgrid" in backend.profiles)
        assertTrue("Default profile must remain intact", "Default" in backend.profiles)
        assertEquals(0, backend.defaultProfileClearCount)
    }

    @Test
    fun clearAllGridsStorageDeletesAllGridProfilesAndClearsDefault() {
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        backend.profiles.addAll(listOf("grid_agni", "grid_osgrid", "grid_custom_1234", "Default", "unrelated"))
        val manager = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = backend,
            mainThreadExecutor = { it.run() },
        )

        manager.clearAllGridsStorage()

        assertEquals(setOf("grid_agni", "grid_osgrid", "grid_custom_1234"), backend.clearedProfiles.toSet())
        assertEquals(setOf("grid_agni", "grid_osgrid", "grid_custom_1234"), backend.deletedProfiles.toSet())
        assertEquals(setOf("Default", "unrelated"), backend.profiles)
        assertEquals(1, backend.defaultProfileClearCount)
    }

    @Test
    fun gridSwitchPreservesProfilesWhenMultiProfileSupportedAndPurgesDefaultInFallback() {
        val supportedBackend = FakeWebViewProfileBackend(multiProfileSupported = true)
        supportedBackend.profiles.addAll(listOf("grid_agni", "grid_osgrid"))
        val supportedManager = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = supportedBackend,
            mainThreadExecutor = { it.run() },
        )

        supportedManager.onGridSwitched(Grid.OSGRID.key)
        assertEquals(0, supportedBackend.defaultProfileClearCount)
        assertTrue(supportedBackend.clearedProfiles.isEmpty())
        assertTrue(supportedBackend.deletedProfiles.isEmpty())

        val fallbackBackend = FakeWebViewProfileBackend(multiProfileSupported = false)
        val fallbackManager = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = fallbackBackend,
            mainThreadExecutor = { it.run() },
        )

        // Same grid does not spuriously purge.
        fallbackManager.onGridSwitched(Grid.AGNI.key)
        assertEquals(0, fallbackBackend.defaultProfileClearCount)

        // Switching to a different grid purges default WebView storage.
        fallbackManager.onGridSwitched(Grid.OSGRID.key)
        assertEquals(1, fallbackBackend.defaultProfileClearCount)

        // Clearing current grid, all grids, and deleting a grid all purge default storage cleanly.
        fallbackManager.clearGridStorage(Grid.OSGRID.key)
        assertEquals(2, fallbackBackend.defaultProfileClearCount)

        fallbackManager.clearAllGridsStorage()
        assertEquals(3, fallbackBackend.defaultProfileClearCount)

        fallbackManager.deleteGridStorage("custom_grid")
        assertEquals(4, fallbackBackend.defaultProfileClearCount)
    }

    @Test
    fun clearGridStorageInFallbackModeSkipsInactiveGridAndClearsActiveGrid() {
        val backend = FakeWebViewProfileBackend(multiProfileSupported = false)
        val manager = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = backend,
            mainThreadExecutor = { it.run() },
        )

        // Inactive grid must not wipe the active grid's shared default WebView storage.
        manager.clearGridStorage(Grid.OSGRID.key)
        assertEquals(0, backend.defaultProfileClearCount)

        // Active grid clears default WebView storage.
        manager.clearGridStorage(Grid.AGNI.key)
        assertEquals(1, backend.defaultProfileClearCount)

        // After switching to local, inactive agni is skipped while legacy alias "mock" (sanitized to "local") clears.
        manager.onGridSwitched(Grid.LOCAL.key)
        assertEquals(2, backend.defaultProfileClearCount)

        manager.clearGridStorage(Grid.AGNI.key)
        assertEquals(2, backend.defaultProfileClearCount)

        manager.clearGridStorage("mock")
        assertEquals(3, backend.defaultProfileClearCount)
    }
}

package app.linkpoint.viewer.data

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GridWebViewStorageDeferredClearRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun clearAndDeleteGridStorageRemovePerGridEntryWhileWebViewRemainsAttached() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val manager = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = backend,
            mainThreadExecutor = { it.run() },
        )

        val wvAgni = WebView(context)
        val wvOsgrid = WebView(context)
        val _ = manager.attachWebView(wvAgni, Grid.AGNI.key)
        val _ = manager.attachWebView(wvOsgrid, Grid.OSGRID.key)

        manager.setCachedStorageSnapshotForTest(
            WebViewStorageSnapshot(
                sharedBytes = 512L,
                perGridBytes = mapOf(
                    Grid.AGNI.key to 1024L,
                    Grid.OSGRID.key to 2048L,
                ),
            ),
        )

        // Clearing while attached removes the 0L entry from perGridBytes without deleting the profile.
        manager.clearGridStorage(Grid.AGNI.key)
        val afterClear = manager.cachedStorageSnapshot()
        assertFalse(Grid.AGNI.key in afterClear.perGridBytes)
        assertEquals(mapOf(Grid.OSGRID.key to 2048L), afterClear.perGridBytes)
        assertEquals(512L + 2048L, afterClear.totalBytes)
        assertTrue("grid_agni" in backend.clearedProfiles)
        assertFalse("grid_agni" in backend.deletedProfiles)

        // Deleting while attached removes the 0L entry from perGridBytes while keeping deferred deletion pending.
        manager.deleteGridStorage(Grid.OSGRID.key)
        val afterDelete = manager.cachedStorageSnapshot()
        assertTrue(afterDelete.perGridBytes.isEmpty())
        assertEquals(512L, afterDelete.totalBytes)
        assertTrue("grid_osgrid" in backend.clearedProfiles)
        assertFalse("grid_osgrid" in backend.deletedProfiles)
        assertTrue(manager.isProfilePendingDeletion(Grid.OSGRID.key))

        // Detaching the WebView executes the deferred profile deletion.
        manager.detachWebView(wvOsgrid, Grid.OSGRID.key)
        assertFalse(manager.isProfilePendingDeletion(Grid.OSGRID.key))
        assertTrue("grid_osgrid" in backend.deletedProfiles)

        manager.detachWebView(wvAgni, Grid.AGNI.key)
    }
}

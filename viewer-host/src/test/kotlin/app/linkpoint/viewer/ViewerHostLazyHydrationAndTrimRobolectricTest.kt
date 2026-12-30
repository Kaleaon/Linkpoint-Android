package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.saveRecentPeople
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID
import javax.crypto.KeyGenerator

/**
 * Robolectric behavioral tests for [ViewerHost] on-demand hydration and tiered memory trim.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostLazyHydrationAndTrimRobolectricTest {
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

    @Test
    fun viewerHostStartupSkipsEagerRecentPeopleHydrationAndTrimsCleanly() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sp = app.getSharedPreferences("lazy_recent_host_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_lazy_recent") { key }
        val prefs = Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets)
        prefs.rememberedName = "Aria Tester"
        val accountScope = prefs.canonicalAccountScope(prefs.gridKey.ifBlank { "agni" }, "Aria Tester")
        val persistedPerson = RecentPerson(
            id = UUID.randomUUID(),
            name = "Saved Friend",
            source = RecentInteractionSource.NEARBY,
            lastSeenAtMs = 1_700_000_000_000L,
            lastRegionName = "Sandbox",
        )
        prefs.saveRecentPeople(accountScope, listOf(persistedPerson))

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            persistenceIoDispatcher = dispatcher,
        )
        createdHosts.add(host)
        advanceUntilIdle()

        // Startup must NOT eagerly hydrate persisted recent people from disk.
        assertTrue(host.session.recentPeople.value.isEmpty())

        // Opening RecentPeopleScreen hydrates asynchronously.
        host.onRecentPeoplePanelOpened()
        advanceUntilIdle()
        assertEquals(1, host.session.recentPeople.value.size)
        assertEquals("Saved Friend", host.session.recentPeople.value.first().name)

        // MODERATE trim drops redundant persistence snapshot without clearing active list.
        host.trimMemory(MemoryTrimTier.MODERATE)
        assertNull(host.lastPersistedRecentPeople)
        assertEquals(1, host.session.recentPeople.value.size)

        // AGGRESSIVE trim while panel is open preserves recent people.
        host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, host.session.recentPeople.value.size)

        // Closing panel + AGGRESSIVE trim dehydrates recent people without deleting disk storage.
        host.onRecentPeoplePanelClosed()
        host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(host.session.recentPeople.value.isEmpty())

        // Re-opening panel re-hydrates persisted recent people cleanly.
        host.onRecentPeoplePanelOpened()
        advanceUntilIdle()
        assertEquals(1, host.session.recentPeople.value.size)
        assertEquals("Saved Friend", host.session.recentPeople.value.first().name)
        assertNotNull(host.lindenLedger)
        assertFalse(host.lindenLedger.ledgerEntries.value.isNotEmpty())
    }
}

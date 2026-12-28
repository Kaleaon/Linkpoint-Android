package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsLastLogoffTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun lastLogoffEpochSecPersistsIsolatesPerAccountAndClearsOnNonPositive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("prefs_last_logoff_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)

        val scopeAlice = prefs.canonicalAccountScope("agni", "Alice Resident")
        val scopeBob = prefs.canonicalAccountScope("agni", "Bob Resident")

        assertNull(prefs.getLastLogoffEpochSec(scopeAlice))
        assertNull(prefs.getLastLogoffEpochSec(scopeBob))

        prefs.setLastLogoffEpochSec(scopeAlice, 1_700_000_123L)
        prefs.setLastLogoffEpochSec(scopeBob, 1_700_005_456L)

        assertEquals(1_700_000_123L, prefs.getLastLogoffEpochSec(scopeAlice))
        assertEquals(1_700_005_456L, prefs.getLastLogoffEpochSec(scopeBob))

        prefs.setLastLogoffEpochSec(scopeAlice, 0L)
        assertNull(prefs.getLastLogoffEpochSec(scopeAlice))
        assertEquals(1_700_005_456L, prefs.getLastLogoffEpochSec(scopeBob))
    }
}

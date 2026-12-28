package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.mfaHash
import app.linkpoint.viewer.data.upsertSavedAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerHostSaveAccountProfileRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun saveAccountProfilePersistsNewProfileWithZeroLastLoginMsAndNoSecrets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val saved = host.saveAccountProfile(
            grid = Grid.OSGRID,
            residentName = "  Alice Resident  ",
            startLocation = "uri:Wright Plaza&128&128&25",
        )

        assertNotNull(saved)
        assertEquals(Grid.OSGRID.key, saved!!.gridKey)
        assertEquals(Grid.OSGRID.label, saved.gridLabel)
        assertEquals("Alice Resident", saved.residentName)
        assertEquals("uri:Wright Plaza&128&128&25", saved.startLocation)
        assertEquals(0L, saved.lastLoginMs)

        assertEquals(listOf(saved), host.savedAccounts.value)
        assertEquals(listOf(saved), host.prefs.loadSavedAccounts())
        assertFalse(host.prefs.hasSavedPassword(Grid.OSGRID.key, "Alice Resident"))
        assertEquals("", host.prefs.mfaHash(Grid.OSGRID.key, "Alice Resident"))
        assertEquals(LoginUi.Idle, host.loginUi.value)
    }

    @Test
    fun saveAccountProfilePreservesExistingLastLoginMsWhenUpdatingProfile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val priorLoginMs = 1_700_123_456_000L

        val initial = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Ruth Resident",
            startLocation = "last",
            lastLoginMs = priorLoginMs,
        )
        host.savedAccounts.value = host.prefs.upsertSavedAccount(initial)

        val updated = host.saveAccountProfile(
            grid = Grid.AGNI,
            residentName = "ruth resident",
            startLocation = "home",
        )

        assertNotNull(updated)
        assertEquals(priorLoginMs, updated!!.lastLoginMs)
        assertEquals("home", updated.startLocation)
        assertEquals(1, host.savedAccounts.value.size)
        assertEquals(priorLoginMs, host.savedAccounts.value.single().lastLoginMs)
        assertEquals("home", host.savedAccounts.value.single().startLocation)
    }

    @Test
    fun saveAccountProfileRejectsBlankResidentNameWithoutMutatingSavedAccounts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        assertNull(host.saveAccountProfile(Grid.AGNI, "", "home"))
        assertNull(host.saveAccountProfile(Grid.AGNI, "   \t  ", "last"))
        assertTrue(host.savedAccounts.value.isEmpty())
        assertTrue(host.prefs.loadSavedAccounts().isEmpty())
    }

    @Test
    fun saveAccountProfileNormalizesBlankStartLocationToLast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val saved = host.saveAccountProfile(
            grid = Grid.ADITI,
            residentName = "Bob Builder",
            startLocation = "   ",
        )

        assertNotNull(saved)
        assertEquals("last", saved!!.startLocation)
        assertEquals(0L, saved.lastLoginMs)
    }
}

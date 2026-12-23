package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PrefsProtectedFoldersTest {

    private val folderA = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val folderB = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val folderC = UUID.fromString("33333333-3333-4333-8333-333333333333")

    @Test
    fun saveAndLoadProtectedFolderIds_persistsAndIsolatesPerAccount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        val scopeAlice = prefs.canonicalAccountScope("agni", "Alice Resident")
        val scopeBob = prefs.canonicalAccountScope("agni", "Bob Resident")

        prefs.clearProtectedFolderIds(scopeAlice)
        prefs.clearProtectedFolderIds(scopeBob)

        assertTrue(prefs.loadProtectedFolderIds(scopeAlice).isEmpty())
        assertTrue(prefs.loadProtectedFolderIds(scopeBob).isEmpty())

        prefs.saveProtectedFolderIds(scopeAlice, setOf(folderA, folderB))
        prefs.saveProtectedFolderIds(scopeBob, setOf(folderC))

        assertEquals(setOf(folderA, folderB), prefs.loadProtectedFolderIds(scopeAlice))
        assertEquals(setOf(folderC), prefs.loadProtectedFolderIds(scopeBob))

        // Saving an empty set removes the key cleanly
        prefs.saveProtectedFolderIds(scopeAlice, emptySet())
        assertTrue(prefs.loadProtectedFolderIds(scopeAlice).isEmpty())
        assertEquals(setOf(folderC), prefs.loadProtectedFolderIds(scopeBob))
    }

    @Test
    fun loadProtectedFolderIds_ignoresMalformedTokens() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        val scope = prefs.canonicalAccountScope("agni", "Corrupt Test")
        val safeScope = ChatLogStore.sanitizeKey(scope)
        val sp = context.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit().putString("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}$safeScope", "$folderA,not-a-uuid, ,$folderB").commit()

        assertEquals(setOf(folderA, folderB), prefs.loadProtectedFolderIds(scope))
    }
}

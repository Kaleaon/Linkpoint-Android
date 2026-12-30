package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PrefsProtectedFoldersTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val folderA = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val folderB = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val folderC = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val friendA = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val friendB = UUID.fromString("55555555-5555-4555-8555-555555555555")
    private val friendC = UUID.fromString("66666666-6666-4666-8666-666666666666")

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

    @Test
    fun nilUuidIsNoIdentityForPinnedProtectedAndFavoriteIds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("prefs_nil_uuid_ids", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val nil = UUID(0L, 0L)
        val partialZero = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val scope = prefs.canonicalAccountScope("agni", "Nil Test")

        prefs.saveProtectedFolderIds(scope, setOf(nil, folderA, partialZero))
        assertEquals(setOf(folderA, partialZero), prefs.loadProtectedFolderIds(scope))
        prefs.savePinnedOutfitIds(scope, setOf(nil, folderB))
        assertEquals(setOf(folderB), prefs.loadPinnedOutfitIds(scope))
        prefs.saveFavoriteLandmarkOrder("agni", "Nil Test", listOf(nil, folderC, partialZero))
        assertEquals(
            listOf(folderC, partialZero),
            prefs.loadFavoriteLandmarkOrder("agni", "Nil Test"),
        )

        // A nil token already persisted by an older build is dropped on load.
        val safeScope = ChatLogStore.sanitizeKey(scope)
        sp.edit()
            .putString("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}$safeScope", "$nil,$folderA")
            .commit()
        assertEquals(setOf(folderA), prefs.loadProtectedFolderIds(scope))
    }

    @Test
    fun removeSavedAccount_purgesVipFriendsAndProtectedFoldersOnlyForTargetAccount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("prefs_protected_folders_remove_account", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)

        val customGrid = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(customGrid)
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident"))
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident"))
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(customGrid.key, customGrid.label, "Alice Resident"))

        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val agniBobScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")
        val customAliceScope = prefs.canonicalAccountScope(customGrid.key, "Alice Resident")

        prefs.saveProtectedFolderIds(agniAliceScope, setOf(folderA))
        prefs.saveProtectedFolderIds(agniBobScope, setOf(folderB))
        prefs.saveProtectedFolderIds(customAliceScope, setOf(folderC))

        prefs.saveVipFriendIds(agniAliceScope, setOf(friendA))
        prefs.saveVipFriendIds(agniBobScope, setOf(friendB))
        prefs.saveVipFriendIds(customAliceScope, setOf(friendC))

        // Blank gridKey or residentName is a safe no-op and does not delete unrelated keys.
        val _ = prefs.removeSavedAccount("   ", "Alice Resident")
        val _ = prefs.removeSavedAccount(Grid.AGNI.key, "   ")
        assertEquals(setOf(folderA), prefs.loadProtectedFolderIds(agniAliceScope))
        assertEquals(setOf(friendA), prefs.loadVipFriendIds(agniAliceScope))

        // Removing Alice on Agni purges only Alice on Agni.
        val _ = prefs.removeSavedAccount(Grid.AGNI.key, "Alice Resident")

        assertFalse(sp.contains("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}${ChatLogStore.sanitizeKey(agniAliceScope)}"))
        assertFalse(sp.contains("${Prefs.KEY_VIP_FRIENDS_V1_PREFIX}${ChatLogStore.sanitizeKey(agniAliceScope)}"))
        assertTrue(prefs.loadProtectedFolderIds(agniAliceScope).isEmpty())
        assertTrue(prefs.loadVipFriendIds(agniAliceScope).isEmpty())

        // Other resident on same grid and same resident on custom grid remain intact.
        assertEquals(setOf(folderB), prefs.loadProtectedFolderIds(agniBobScope))
        assertEquals(setOf(friendB), prefs.loadVipFriendIds(agniBobScope))
        assertEquals(setOf(folderC), prefs.loadProtectedFolderIds(customAliceScope))
        assertEquals(setOf(friendC), prefs.loadVipFriendIds(customAliceScope))
    }

    @Test
    fun prefsKeyRegistry_resolvesVipFriendsAndProtectedFoldersPrefixes() {
        val vipResolved = PrefsKeyRegistry.resolve("${Prefs.KEY_VIP_FRIENDS_V1_PREFIX}agni_alice_resident")
        assertNotNull(vipResolved)
        assertEquals(SettingsCategory.SOCIAL_AO, vipResolved?.category)
        assertEquals(PrefValueType.STRING, vipResolved?.valueType)

        val protectedResolved = PrefsKeyRegistry.resolve("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}agni_alice_resident")
        assertNotNull(protectedResolved)
        assertEquals(SettingsCategory.SOCIAL_AO, protectedResolved?.category)
        assertEquals(PrefValueType.STRING, protectedResolved?.valueType)
    }
}

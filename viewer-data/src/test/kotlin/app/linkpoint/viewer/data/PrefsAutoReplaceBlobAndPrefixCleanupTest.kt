package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.AutoReplaceLlsdCodec
import app.linkpoint.core.chat.DefaultAutoReplaceLists
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private class AutoReplaceCleanupTestSharedPreferences : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()
    var editApplyCount = 0

    override fun getAll(): MutableMap<String, *> = synchronized(this) { LinkedHashMap(data) }
    override fun getString(key: String?, defValue: String?): String? = synchronized(this) { (data[key] as? String) ?: defValue }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = synchronized(this) { (data[key] as? Set<String>)?.toMutableSet() ?: defValues }

    override fun getInt(key: String?, defValue: Int): Int = synchronized(this) { (data[key] as? Int) ?: defValue }
    override fun getLong(key: String?, defValue: Long): Long = synchronized(this) { (data[key] as? Long) ?: defValue }
    override fun getFloat(key: String?, defValue: Float): Float = synchronized(this) { (data[key] as? Float) ?: defValue }
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(this) { (data[key] as? Boolean) ?: defValue }
    override fun contains(key: String?): Boolean = synchronized(this) { data.containsKey(key) }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = value
            }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = values.toSet()
            }
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            staged.remove(key)
            removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            staged.clear()
            removals.clear()
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            synchronized(this@AutoReplaceCleanupTestSharedPreferences) {
                editApplyCount++
                if (clearAll) data.clear()
                for (k in removals) data.remove(k)
                data.putAll(staged)
            }
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class PrefsAutoReplaceBlobAndPrefixCleanupTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val pr8041PerAccountPrefixes: List<String> = listOf(
        Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED_V1_PREFIX,
        Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX,
        Prefs.KEY_RLVA_ENABLED_V1_PREFIX,
        Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX,
        Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_ENABLED_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_LIST_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP_V1_PREFIX,
        Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE_V1_PREFIX,
        Prefs.KEY_PRESENCE_AWAY_MESSAGE_V1_PREFIX,
        Prefs.KEY_PRESENCE_BUSY_MESSAGE_V1_PREFIX,
        Prefs.KEY_PRESENCE_BUSY_AUTO_DECLINE_TP_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_ACCEPT_FRIEND_TP_V1_PREFIX,
        Prefs.KEY_PRESENCE_BUSY_EXEMPT_FRIENDS_TP_DECLINE_V1_PREFIX,
        Prefs.KEY_PRESENCE_BUSY_AUTO_DECLINE_INVENTORY_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_AWAY_TIMEOUT_SECONDS_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_AWAY_ON_BACKGROUND_V1_PREFIX,
        Prefs.KEY_PRESENCE_SYNC_ANDROID_DND_TO_BUSY_V1_PREFIX,
        Prefs.KEY_PRESENCE_VIP_FRIENDS_SKIP_AUTO_REPLY_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_RESPONSE_ENABLED_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_RESPONSE_MESSAGE_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_RESPONSE_NON_FRIENDS_ENABLED_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_RESPONSE_NON_FRIENDS_MESSAGE_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_RESPONSE_MUTED_ENABLED_V1_PREFIX,
        Prefs.KEY_PRESENCE_AUTO_RESPONSE_MUTED_MESSAGE_V1_PREFIX,
    )

    private fun newFileBackedPrefs(
        sp: AutoReplaceCleanupTestSharedPreferences = AutoReplaceCleanupTestSharedPreferences(),
        rootDir: File = tempFolder.newFolder("prefs_blobs"),
    ): Pair<Prefs, FileBackedPrefsBlobStore> {
        val blobStore = FileBackedPrefsBlobStore(rootDir)
        return Prefs(sp = sp, blobStore = blobStore) to blobStore
    }

    @Test
    fun autoReplaceListsPersistToBlobStoreWithoutTouchingSharedPreferences() {
        val sp = AutoReplaceCleanupTestSharedPreferences()
        val rootDir = tempFolder.newFolder("auto_replace_steady")
        val (prefs, blobStore) = newFileBackedPrefs(sp, rootDir)
        val accountA = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val accountB = prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")

        val listsA = listOf(AutoReplaceList("Alice", linkedMapOf("brb" to "be right back")))
        val listsB = listOf(AutoReplaceList("Bob", linkedMapOf("ty" to "thank you")))

        val editsBefore = sp.editApplyCount
        prefs.saveChatAutoReplaceLists(listsA, accountA)
        prefs.saveChatAutoReplaceLists(listsB, accountB)

        assertEquals("Steady-state auto-replace writes must not edit SharedPreferences", editsBefore, sp.editApplyCount)
        assertTrue("SharedPreferences must not contain auto-replace XML keys", sp.data.isEmpty())
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, accountA))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, accountB))

        val reloaded = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(rootDir))
        assertEquals(listsA, reloaded.loadChatAutoReplaceLists(accountA))
        assertEquals(listsB, reloaded.loadChatAutoReplaceLists(accountB))

        // Resetting Account A deletes its blob file without affecting Account B.
        reloaded.resetChatAutoReplaceSettingsForAccount(accountA)
        assertFalse(reloaded.blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, accountA))
        assertFalse(FileBackedPrefsBlobStore(rootDir).hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, accountA))
        assertEquals(DefaultAutoReplaceLists.defaults(), reloaded.loadChatAutoReplaceLists(accountA))
        assertEquals(listsB, reloaded.loadChatAutoReplaceLists(accountB))
    }

    @Test
    fun lazyReadMigrationMovesScopedAndLegacyAutoReplaceXmlOnlyAfterWriteSucceeds() {
        val sp = AutoReplaceCleanupTestSharedPreferences()
        val rootDir = tempFolder.newFolder("auto_replace_lazy")
        val setupPrefs = Prefs(sp)
        val scopedAccount = setupPrefs.canonicalAccountScope(Grid.AGNI.key, "Scoped User")
        val legacyAccount = setupPrefs.canonicalAccountScope(Grid.AGNI.key, "Legacy User")

        val scopedLists = listOf(AutoReplaceList("Scoped", linkedMapOf("omw" to "on my way")))
        val legacyLists = listOf(AutoReplaceList("Legacy", linkedMapOf("np" to "no problem")))
        val scopedKey = "${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}${ChatLogStore.sanitizeKey(scopedAccount)}"
        sp.data[scopedKey] = AutoReplaceLlsdCodec.exportToXml(scopedLists)
        sp.data[Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML] = AutoReplaceLlsdCodec.exportToXml(legacyLists)

        // Failing blob store must still return data and preserve both SP keys.
        val failingStore = object : PrefsBlobStore by FileBackedPrefsBlobStore(rootDir) {
            override fun write(
                namespace: PrefsBlobNamespace,
                scopeKey: String,
                payload: String,
                populateCache: Boolean,
            ): Boolean = false
        }
        val failingPrefs = Prefs(sp = sp, blobStore = failingStore)
        assertEquals(scopedLists, failingPrefs.loadChatAutoReplaceLists(scopedAccount))
        assertEquals(legacyLists, failingPrefs.loadChatAutoReplaceLists(legacyAccount))
        assertTrue(sp.contains(scopedKey))
        assertTrue(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))

        // Working blob store migrates both keys on first read and deletes them from SP.
        val blobStore = FileBackedPrefsBlobStore(rootDir)
        val workingPrefs = Prefs(sp = sp, blobStore = blobStore)
        assertEquals(scopedLists, workingPrefs.loadChatAutoReplaceLists(scopedAccount))
        assertEquals(legacyLists, workingPrefs.loadChatAutoReplaceLists(legacyAccount))
        assertFalse(sp.contains(scopedKey))
        assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, scopedAccount))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, legacyAccount))
    }

    @Test
    fun migrateLegacyBlobsToFilesMovesAutoReplaceXmlKeysOutOfSharedPreferences() {
        val sp = AutoReplaceCleanupTestSharedPreferences()
        val (prefs, blobStore) = newFileBackedPrefs(sp)
        val accountA = prefs.canonicalAccountScope(Grid.AGNI.key, "Migrated One")
        val accountB = prefs.canonicalAccountScope(Grid.AGNI.key, "Migrated Two")

        val listsA = listOf(AutoReplaceList("One", linkedMapOf("a" to "alpha")))
        val listsB = listOf(AutoReplaceList("Two", linkedMapOf("b" to "bravo")))
        val keyA = "${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}${ChatLogStore.sanitizeKey(accountA)}"
        val keyB = "${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}${ChatLogStore.sanitizeKey(accountB)}"
        sp.data[keyA] = AutoReplaceLlsdCodec.exportToXml(listsA)
        sp.data[keyB] = AutoReplaceLlsdCodec.exportToXml(listsB)

        val migratedCount = prefs.migrateLegacyBlobsToFiles()
        assertEquals(2, migratedCount)
        assertFalse(sp.contains(keyA))
        assertFalse(sp.contains(keyB))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, accountA))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, accountB))
        assertEquals(listsA, prefs.loadChatAutoReplaceLists(accountA))
        assertEquals(listsB, prefs.loadChatAutoReplaceLists(accountB))
    }

    @Test
    fun defaultUserBlobCapRetainsMultipleLargeAutoReplaceFilesAcrossAccounts() {
        val sp = AutoReplaceCleanupTestSharedPreferences()
        val (prefs, blobStore) = newFileBackedPrefs(sp)
        val padding = "x".repeat(1_800_000)

        val accounts = (1..3).map { idx ->
            prefs.canonicalAccountScope(Grid.AGNI.key, "Heavy Account $idx")
        }
        for ((idx, scope) in accounts.withIndex()) {
            prefs.setChatAutoReplaceListsXmlForAccount(scope, "<llsd><string>acct-$idx-$padding</string></llsd>")
        }

        for ((idx, scope) in accounts.withIndex()) {
            val loaded = prefs.chatAutoReplaceListsXmlForAccount(scope)
            assertTrue(
                "Account $idx auto-replace XML must not be evicted under default user blob cap",
                loaded != null && loaded.startsWith("<llsd><string>acct-$idx-"),
            )
            assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, scope))
        }
        assertTrue("No auto-replace XML keys may leak into SharedPreferences", sp.data.isEmpty())
    }

    @Test
    fun settingsBackupImportResetAndRollbackKeepAutoReplaceListsFileBacked() {
        val srcSp = AutoReplaceCleanupTestSharedPreferences()
        val dstSp = AutoReplaceCleanupTestSharedPreferences()
        val (srcPrefs, _) = newFileBackedPrefs(srcSp, tempFolder.newFolder("backup_src"))
        val (dstPrefs, dstBlobStore) = newFileBackedPrefs(dstSp, tempFolder.newFolder("backup_dst"))
        val scope = srcPrefs.canonicalAccountScope(Grid.AGNI.key, "Backup Resident")
        val lists = listOf(AutoReplaceList("Backed Up", linkedMapOf("gg" to "good game")))

        srcPrefs.saveChatAutoReplaceLists(lists, scope)
        val backup = srcPrefs.exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.CONTROLS_AUDIO),
        )
        val encoded = SettingsBackupCodec.encode(backup)
        val decoded = SettingsBackupCodec.decode(encoded) as SettingsBackupParseResult.Success

        val _ = dstPrefs.importSettingsBackup(
            document = decoded.document,
            selectedCategories = setOf(SettingsCategory.CONTROLS_AUDIO),
        )
        assertEquals(lists, dstPrefs.loadChatAutoReplaceLists(scope))
        assertTrue(dstBlobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, scope))
        assertFalse(dstSp.contains("${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"))

        val rollback = dstPrefs.resetSettingsCategories(setOf(SettingsCategory.CONTROLS_AUDIO))
        assertFalse(dstBlobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, scope))
        assertEquals(DefaultAutoReplaceLists.defaults(), dstPrefs.loadChatAutoReplaceLists(scope))

        dstPrefs.restoreSettingsRollback(rollback)
        assertEquals(lists, dstPrefs.loadChatAutoReplaceLists(scope))
        assertTrue(dstBlobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, scope))
        assertFalse(dstSp.contains("${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"))
    }

    @Test
    fun everyAccountScopedPrefixInRegistryIsCoveredByGridAndAccountCleanup() {
        assertEquals(30, pr8041PerAccountPrefixes.size)
        for (prefix in pr8041PerAccountPrefixes) {
            assertTrue(
                "Expected PR #8041 prefix '$prefix' in PrefsKeyRegistry.ACCOUNT_SCOPED_PREFIXES",
                prefix in PrefsKeyRegistry.ACCOUNT_SCOPED_PREFIXES,
            )
        }

        // Security-critical RLVa prefixes must stay strictly excluded from export/import/reset.
        val rlvaPrefixes = listOf(
            Prefs.KEY_RLVA_ENABLED_V1_PREFIX,
            Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX,
            Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX,
        )
        for (prefix in rlvaPrefixes) {
            assertTrue("RLVa prefix '$prefix' must stay in EXCLUDED_PREFIXES", prefix in PrefsKeyRegistry.EXCLUDED_PREFIXES)
            assertNull("RLVa prefix '$prefix' must resolve to null", PrefsKeyRegistry.resolve("${prefix}agni_abc"))
        }

        val sp = AutoReplaceCleanupTestSharedPreferences()
        val (prefs, blobStore) = newFileBackedPrefs(sp)
        val targetProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Removed Resident")
        val keptProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Kept Resident")
        val _ = prefs.upsertSavedAccount(targetProfile)
        val _ = prefs.upsertSavedAccount(keptProfile)

        val targetScope = ChatLogStore.sanitizeKey(prefs.canonicalAccountScope(targetProfile.gridKey, targetProfile.residentName))
        val keptScope = ChatLogStore.sanitizeKey(prefs.canonicalAccountScope(keptProfile.gridKey, keptProfile.residentName))
        val agniGridScope = GridCacheKey.fromGrid(Grid.AGNI)
        val otherGridScope = GridCacheKey.fromGrid(Grid.OSGRID)

        val targetLists = listOf(AutoReplaceList("Target", linkedMapOf("t" to "target")))
        val keptLists = listOf(AutoReplaceList("Kept", linkedMapOf("k" to "kept")))
        prefs.saveChatAutoReplaceLists(targetLists, targetScope)
        prefs.saveChatAutoReplaceLists(keptLists, keptScope)

        for (prefix in PrefsKeyRegistry.ACCOUNT_SCOPED_PREFIXES) {
            val targetKey = "$prefix$targetScope"
            val keptKey = "$prefix$keptScope"
            assertTrue(
                "matchesScopedGridPrefKey must match account-scoped prefix '$prefix'",
                prefs.matchesScopedGridPrefKey(targetKey, setOf(agniGridScope)),
            )
            assertFalse(
                "matchesScopedGridPrefKey must not match unrelated grid for '$prefix'",
                prefs.matchesScopedGridPrefKey(targetKey, setOf(otherGridScope)),
            )
            sp.data[targetKey] = "target_val"
            sp.data[keptKey] = "kept_val"
        }

        val _ = prefs.removeSavedAccount(targetProfile.gridKey, targetProfile.residentName)

        for (prefix in PrefsKeyRegistry.ACCOUNT_SCOPED_PREFIXES) {
            assertFalse(
                "removeSavedAccount must remove '$prefix$targetScope'",
                sp.contains("$prefix$targetScope"),
            )
            assertTrue(
                "removeSavedAccount must preserve other account key '$prefix$keptScope'",
                sp.contains("$prefix$keptScope"),
            )
        }
        assertFalse(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, targetScope))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, keptScope))
        assertEquals(keptLists, prefs.loadChatAutoReplaceLists(keptScope))
    }

    @Test
    fun updateAndRemoveCustomGridPurgeAllPr8041KeysAndAutoReplaceBlobs() {
        val sp = AutoReplaceCleanupTestSharedPreferences()
        val (prefs, blobStore) = newFileBackedPrefs(sp)
        val initialGrid = Grid(
            key = LoginClient.customGridKey("http://grid-one.example.org:8002/", "grid_one"),
            label = "Grid One",
            loginUrl = "http://grid-one.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(initialGrid)

        val initialAccountScope = ChatLogStore.sanitizeKey(prefs.canonicalAccountScope(initialGrid.key, "Custom Resident"))
        val agniAccountScope = ChatLogStore.sanitizeKey(prefs.canonicalAccountScope(Grid.AGNI.key, "Agni Resident"))

        prefs.saveChatAutoReplaceLists(
            listOf(AutoReplaceList("Custom", linkedMapOf("c" to "custom"))),
            initialAccountScope,
        )
        prefs.saveChatAutoReplaceLists(
            listOf(AutoReplaceList("Agni", linkedMapOf("a" to "agni"))),
            agniAccountScope,
        )
        for (prefix in pr8041PerAccountPrefixes) {
            sp.data["$prefix$initialAccountScope"] = "custom_v1"
            sp.data["$prefix$agniAccountScope"] = "agni_v1"
        }

        // 1. Updating login URI changes grid scope and must purge all 30 PR #8041 keys + auto-replace blob for the old scope.
        val updatedGrid = initialGrid.copy(loginUrl = "http://grid-two.example.org:8002/")
        val _ = prefs.updateCustomGrid(initialGrid.key, updatedGrid)

        for (prefix in pr8041PerAccountPrefixes) {
            assertFalse(
                "updateCustomGrid must purge old scope key '$prefix$initialAccountScope'",
                sp.contains("$prefix$initialAccountScope"),
            )
            assertTrue(
                "updateCustomGrid must preserve Agni key '$prefix$agniAccountScope'",
                sp.contains("$prefix$agniAccountScope"),
            )
        }
        assertFalse(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, initialAccountScope))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, agniAccountScope))

        // 2. Re-seed under the updated custom grid scope and verify removeCustomGrid purges all 30 keys + auto-replace blob.
        val updatedAccountScope = ChatLogStore.sanitizeKey(prefs.canonicalAccountScope(updatedGrid.key, "Custom Resident"))
        prefs.saveChatAutoReplaceLists(
            listOf(AutoReplaceList("Custom2", linkedMapOf("c2" to "custom2"))),
            updatedAccountScope,
        )
        for (prefix in pr8041PerAccountPrefixes) {
            sp.data["$prefix$updatedAccountScope"] = "custom_v2"
        }

        val _ = prefs.removeCustomGrid(updatedGrid.key)

        for (prefix in pr8041PerAccountPrefixes) {
            assertFalse(
                "removeCustomGrid must purge '$prefix$updatedAccountScope'",
                sp.contains("$prefix$updatedAccountScope"),
            )
            assertTrue(
                "removeCustomGrid must preserve Agni key '$prefix$agniAccountScope'",
                sp.contains("$prefix$agniAccountScope"),
            )
        }
        assertFalse(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, updatedAccountScope))
        assertTrue(blobStore.hasEntry(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, agniAccountScope))
    }
}

package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.scene.AssetBlacklistCodec
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.Contacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private class BlobStoreTestSharedPreferences : SharedPreferences {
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
            synchronized(this@BlobStoreTestSharedPreferences) {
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

class PrefsFileBackedBlobStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newFileBackedPrefs(
        sp: BlobStoreTestSharedPreferences = BlobStoreTestSharedPreferences(),
        rootDir: File = tempFolder.newFolder("prefs_blobs"),
    ): Pair<Prefs, File> = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(rootDir)) to rootDir

    @Test
    fun allFiveBlobFamiliesPersistToScopedFilesWithoutTouchingSharedPreferences() {
        val sp = BlobStoreTestSharedPreferences()
        val (prefs, rootDir) = newFileBackedPrefs(sp)
        val agentId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val targetId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val accountScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")

        val muteRaw = "1 $targetId Spammer|0\n"
        val muteCrc = MuteListCodec.crc32(muteRaw)
        val blacklist = listOf(
            AssetBlacklistEntry(targetId, "Bad Prim", AssetBlacklistType.OBJECT, "Sandbox", 1_700_000_000L),
        )
        val contactSets = ContactSets.createSet(
            state = ContactSetState.EMPTY,
            name = "Friends",
            colorArgb = 0xFF2E7D32L,
            notifyPresence = true,
            memberIds = listOf(targetId),
            id = "friends",
            now = 100L,
        )
        val contacts = listOf(
            Contact(id = targetId.toString(), name = "Bob Resident", note = "Builder", savedAt = 10L, updatedAt = 20L),
        )
        val venueStore = ParcelVenueProfileStore(prefs)
        val venueProfile = ParcelVenueProfile(
            key = ParcelVenueKey(gridScope = agniScope, parcelId = targetId.toString()),
            parcelName = "Quiet Club",
            snapshot = ParcelVenueSnapshot(drawDistanceMeters = 96f, musicVolume = 0.4f),
        )

        val editsBefore = sp.editApplyCount
        prefs.saveCachedMuteList(agentId, muteRaw, muteCrc, agniScope)
        prefs.saveAssetBlacklist(accountScope, blacklist)
        prefs.saveContactSets(accountScope, contactSets)
        prefs.saveContacts(contacts, agniScope)
        val _ = venueStore.upsert(venueProfile)

        assertEquals("Steady-state blob writes must not trigger SharedPreferences edits", editsBefore, sp.editApplyCount)
        assertTrue("linkpoint SharedPreferences must not contain heavy blob keys", sp.data.isEmpty())

        // Fresh Prefs instance over the same directory reloads every family cleanly from disk.
        val reloadedPrefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(rootDir))
        assertEquals(muteRaw, reloadedPrefs.loadCachedMuteList(agentId, agniScope)?.rawText)
        assertEquals(muteCrc, reloadedPrefs.loadCachedMuteList(agentId, agniScope)?.crc)
        assertEquals(blacklist, reloadedPrefs.loadAssetBlacklist(accountScope))
        assertEquals(contactSets, reloadedPrefs.loadContactSets(accountScope))
        assertEquals(contacts, reloadedPrefs.loadContacts(agniScope))
        assertEquals(
            "Quiet Club",
            ParcelVenueProfileStore(reloadedPrefs).findMatch(agniScope, parcelId = targetId)?.parcelName,
        )
    }

    @Test
    fun lazyMigrationMovesLegacySpKeysToFilesAndPreservesSpWhenWriteFails() {
        val sp = BlobStoreTestSharedPreferences()
        val rootDir = tempFolder.newFolder("lazy_migrate")
        val agentId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val peerId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)

        val setupPrefs = Prefs(sp)
        val accountScope = setupPrefs.canonicalAccountScope(Grid.AGNI.key, "Jane Resident")
        val muteRaw = "1 $peerId LegacyMute|0\n"
        val muteCrc = MuteListCodec.crc32(muteRaw)
        val blacklist = listOf(AssetBlacklistEntry(peerId, "Legacy Prim", AssetBlacklistType.OBJECT, "Reg", 10L))
        val contactSets = ContactSets.setAlias(ContactSetState.EMPTY, peerId, "Legacy Alias")
        val contacts = listOf(Contact(id = peerId.toString(), name = "Legacy Contact", note = "Hi", savedAt = 1L, updatedAt = 2L))
        val venueProfile = ParcelVenueProfile(
            key = ParcelVenueKey(gridScope = agniScope, parcelId = peerId.toString()),
            parcelName = "Legacy Venue",
            snapshot = ParcelVenueSnapshot(drawDistanceMeters = 128f),
        )

        // Seed legacy SharedPreferences keys directly.
        sp.data["mute_raw_${agniScope}_$agentId"] = muteRaw
        sp.data["mute_crc_${agniScope}_$agentId"] = muteCrc
        sp.data["last_mute_crc"] = muteCrc
        sp.data["asset_blacklist_v1_$accountScope"] = AssetBlacklistCodec.encode(blacklist)
        sp.data["${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"] = ContactSets.encode(contactSets)
        sp.data["${Prefs.KEY_CONTACTS_V2_PREFIX}$agniScope"] = Contacts.encode(contacts)
        sp.data["${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$agniScope"] =
            ParcelVenueProfileCodec.encode(listOf(venueProfile), agniScope)

        // 1. Failing blob store must NOT delete legacy SharedPreferences keys.
        val failingStore = object : PrefsBlobStore by FileBackedPrefsBlobStore(rootDir) {
            override fun write(
                namespace: PrefsBlobNamespace,
                scopeKey: String,
                payload: String,
                populateCache: Boolean,
            ): Boolean = false
        }
        val failingPrefs = Prefs(sp = sp, blobStore = failingStore)
        assertEquals(muteRaw, failingPrefs.loadCachedMuteList(agentId, agniScope)?.rawText)
        assertEquals(blacklist, failingPrefs.loadAssetBlacklist(accountScope))
        assertEquals(contactSets, failingPrefs.loadContactSets(accountScope))
        assertEquals(contacts, failingPrefs.loadContacts(agniScope))
        assertEquals("Legacy Venue", ParcelVenueProfileStore(failingPrefs).findMatch(agniScope, parcelId = peerId)?.parcelName)
        assertTrue(sp.contains("mute_raw_${agniScope}_$agentId"))
        assertTrue(sp.contains("asset_blacklist_v1_$accountScope"))
        assertTrue(sp.contains("${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"))
        assertTrue(sp.contains("${Prefs.KEY_CONTACTS_V2_PREFIX}$agniScope"))
        assertTrue(sp.contains("${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$agniScope"))

        // 2. Working file-backed store migrates each key on first read and deletes the legacy sp key.
        val prefs = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(rootDir))
        assertEquals(muteRaw, prefs.loadCachedMuteList(agentId, agniScope)?.rawText)
        assertEquals(blacklist, prefs.loadAssetBlacklist(accountScope))
        assertEquals(contactSets, prefs.loadContactSets(accountScope))
        assertEquals(contacts, prefs.loadContacts(agniScope))
        assertEquals("Legacy Venue", ParcelVenueProfileStore(prefs).findMatch(agniScope, parcelId = peerId)?.parcelName)

        assertFalse(sp.contains("mute_raw_${agniScope}_$agentId"))
        assertFalse(sp.contains("mute_crc_${agniScope}_$agentId"))
        assertFalse(sp.contains("last_mute_crc"))
        assertFalse(sp.contains("asset_blacklist_v1_$accountScope"))
        assertFalse(sp.contains("${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"))
        assertFalse(sp.contains("${Prefs.KEY_CONTACTS_V2_PREFIX}$agniScope"))
        assertFalse(sp.contains("${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$agniScope"))
    }

    @Test
    fun backgroundCompactionMigratesAllLegacyBlobsWithoutPopulatingMemoryCache() {
        val sp = BlobStoreTestSharedPreferences()
        val (prefs, rootDir) = newFileBackedPrefs(sp)
        val agentId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val peerId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val accountScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Compaction User")

        sp.data["draw_distance"] = 128f
        sp.data["pwd:secret_key"] = "ENC_SECRET"
        sp.data["mute_raw_${agniScope}_$agentId"] = "1 $peerId Compact|0\n"
        sp.data["mute_crc_${agniScope}_$agentId"] = 42L
        sp.data["asset_blacklist_v1_$accountScope"] = AssetBlacklistCodec.encode(
            listOf(AssetBlacklistEntry(peerId, "Compact Prim", AssetBlacklistType.OBJECT, "Reg", 1L)),
        )
        sp.data["${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"] = ContactSets.encode(
            ContactSets.setAlias(ContactSetState.EMPTY, peerId, "Compact Alias"),
        )
        sp.data["${Prefs.KEY_CONTACTS_V2_PREFIX}$agniScope"] = Contacts.encode(
            listOf(Contact(id = peerId.toString(), name = "Compact Contact", note = "", savedAt = 1L, updatedAt = 1L)),
        )
        sp.data["${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$agniScope"] = ParcelVenueProfileCodec.encode(
            listOf(
                ParcelVenueProfile(
                    key = ParcelVenueKey(gridScope = agniScope, parcelId = peerId.toString()),
                    parcelName = "Compact Venue",
                    snapshot = ParcelVenueSnapshot(),
                ),
            ),
            agniScope,
        )

        val migrated = prefs.migrateLegacyBlobsToFiles()
        assertEquals(5, migrated)
        assertEquals(
            "Background compaction must leave zero inactive blobs in JVM memory cache",
            0,
            prefs.cachedBlobEntryCountForTesting(),
        )
        // Scalar settings and secrets remain untouched in SharedPreferences while all legacy blob keys are gone.
        assertEquals(128f, sp.data["draw_distance"])
        assertEquals("ENC_SECRET", sp.data["pwd:secret_key"])
        val remainingBlobKeys = sp.data.keys.filter { key ->
            key.startsWith("mute_raw_") ||
                key.startsWith("mute_crc_") ||
                key.startsWith("asset_blacklist_v1_") ||
                key.startsWith(Prefs.KEY_CONTACT_SETS_V1_PREFIX) ||
                key.startsWith(Prefs.KEY_CONTACTS_V2_PREFIX) ||
                key.startsWith(Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX)
        }
        assertTrue("Expected zero legacy blob keys in SharedPreferences, got $remainingBlobKeys", remainingBlobKeys.isEmpty())

        // Data is readable from disk on demand.
        val reader = Prefs(sp = sp, blobStore = FileBackedPrefsBlobStore(rootDir))
        assertEquals(42L, reader.loadCachedMuteList(agentId, agniScope)?.crc)
        assertEquals(1, reader.loadAssetBlacklist(accountScope).size)
        assertEquals("Compact Alias", reader.loadContactSets(accountScope).aliases[peerId.toString()])
        assertEquals(1, reader.loadContacts(agniScope).size)
        assertEquals("Compact Venue", ParcelVenueProfileStore(reader).findMatch(agniScope, parcelId = peerId)?.parcelName)
    }

    @Test
    fun saveCachedMuteListRejectsOversizedPayloadAndClearsStaleEntry() {
        val sp = BlobStoreTestSharedPreferences()
        val (prefs, _) = newFileBackedPrefs(sp)
        val agentId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)

        val smallRaw = "1 $agentId Small|0\n"
        prefs.saveCachedMuteList(agentId, smallRaw, 123L, agniScope)
        assertEquals(123L, prefs.loadCachedMuteList(agentId, agniScope)?.crc)

        // Payload exceeding MAX_CACHED_MUTE_LIST_BYTES is rejected and clears the stale cache.
        val oversized = "x".repeat(Prefs.MAX_CACHED_MUTE_LIST_BYTES + 1)
        prefs.saveCachedMuteList(agentId, oversized, 999L, agniScope)
        assertNull("Oversized mute list must be rejected and stale entry cleared", prefs.loadCachedMuteList(agentId, agniScope))
    }

    @Test
    fun evictMemoryCacheAndGridSwitchDropAllCachedPayloadsFromHeap() {
        val sp = BlobStoreTestSharedPreferences()
        val (prefs, _) = newFileBackedPrefs(sp)
        val agentId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val accountScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Memory User")

        prefs.saveCachedMuteList(agentId, "1 $agentId Muted|0\n", 55L, agniScope)
        prefs.saveAssetBlacklist(
            accountScope,
            listOf(AssetBlacklistEntry(agentId, "Item", AssetBlacklistType.OBJECT, "Reg", 1L)),
        )
        assertTrue(prefs.cachedBlobEntryCountForTesting() >= 2)

        // Explicit memory trim / logout eviction clears all cached blobs.
        prefs.evictBlobMemoryCache()
        assertEquals(0, prefs.cachedBlobEntryCountForTesting())

        // Reading lazily reloads into cache, and switching activeGridCacheKey evicts again.
        assertNotNull(prefs.loadCachedMuteList(agentId, agniScope))
        assertEquals(1, prefs.cachedBlobEntryCountForTesting())

        prefs.activeGridCacheKey = osgridScope
        assertEquals(0, prefs.cachedBlobEntryCountForTesting())
    }

    @Test
    fun purgeHelpersDeleteMatchingBlobFilesPruneEmptyDirsAndAvoidPrefixCollisions() {
        val sp = BlobStoreTestSharedPreferences()
        val (prefs, rootDir) = newFileBackedPrefs(sp)
        val agentId = UUID.fromString("99999999-9999-9999-9999-999999999999")

        val doomedGrid = Grid(key = "foo", label = "Foo Grid", loginUrl = "http://alpha.example:8002/")
        val innocentGrid = Grid(key = "custom-foo-opensim", label = "Foo OpenSim", loginUrl = "http://foo.opensim.example:8002/")
        val _ = prefs.addCustomGrid(doomedGrid)
        val _ = prefs.addCustomGrid(innocentGrid)

        val doomedScope = GridCacheKey.fromGrid(doomedGrid)
        val innocentScope = GridCacheKey.fromGrid(innocentGrid)
        assertTrue(innocentScope.startsWith("foo_"))

        val doomedAcct = prefs.canonicalAccountScope(doomedGrid.key, "Alice Resident")
        val innocentAcct = prefs.canonicalAccountScope(innocentGrid.key, "Alice Resident")

        prefs.saveCachedMuteList(agentId, "1 $agentId Doomed|0\n", 1L, doomedScope)
        prefs.saveCachedMuteList(agentId, "1 $agentId Innocent|0\n", 2L, innocentScope)
        prefs.saveAssetBlacklist(doomedAcct, listOf(AssetBlacklistEntry(agentId, "D", AssetBlacklistType.OBJECT, "R", 1L)))
        prefs.saveAssetBlacklist(innocentAcct, listOf(AssetBlacklistEntry(agentId, "I", AssetBlacklistType.OBJECT, "R", 2L)))
        prefs.saveContactSets(doomedAcct, ContactSets.setAlias(ContactSetState.EMPTY, agentId, "D"))
        prefs.saveContactSets(innocentAcct, ContactSets.setAlias(ContactSetState.EMPTY, agentId, "I"))
        prefs.saveContacts(listOf(Contact(id = agentId.toString(), name = "D", note = "", savedAt = 1L, updatedAt = 1L)), doomedScope)
        prefs.saveContacts(listOf(Contact(id = agentId.toString(), name = "I", note = "", savedAt = 1L, updatedAt = 1L)), innocentScope)
        val venueStore = ParcelVenueProfileStore(prefs)
        val _ = venueStore.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = doomedScope, parcelId = agentId.toString()),
                parcelName = "D",
                snapshot = ParcelVenueSnapshot(),
            ),
        )
        val _ = venueStore.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = innocentScope, parcelId = agentId.toString()),
                parcelName = "I",
                snapshot = ParcelVenueSnapshot(),
            ),
        )

        // 1. clearGridSessionCaches removes only doomed mute list and preserves innocent mute list + social blobs.
        prefs.clearGridSessionCaches(doomedScope)
        assertNull(prefs.loadCachedMuteList(agentId, doomedScope))
        assertEquals(2L, prefs.loadCachedMuteList(agentId, innocentScope)?.crc)
        assertEquals(1, prefs.loadAssetBlacklist(doomedAcct).size)

        // 2. removeCustomGrid removes all doomed blob files while preserving innocent grid starting with "foo_".
        val _ = prefs.removeCustomGrid(doomedGrid.key)
        assertTrue(prefs.loadAssetBlacklist(doomedAcct).isEmpty())
        assertEquals(ContactSetState.EMPTY, prefs.loadContactSets(doomedAcct))
        assertTrue(prefs.loadContacts(doomedScope).isEmpty())
        assertTrue(venueStore.loadAll(doomedScope).isEmpty())

        assertEquals(2L, prefs.loadCachedMuteList(agentId, innocentScope)?.crc)
        assertEquals(1, prefs.loadAssetBlacklist(innocentAcct).size)
        assertEquals("I", prefs.loadContactSets(innocentAcct).aliases[agentId.toString()])
        assertEquals(1, prefs.loadContacts(innocentScope).size)
        assertEquals(1, venueStore.loadAll(innocentScope).size)

        // 3. removeSavedAccount removes innocent account's blacklist & contact sets and prunes empty account dir.
        val _ = prefs.removeSavedAccount(innocentGrid.key, "Alice Resident")
        assertTrue(prefs.loadAssetBlacklist(innocentAcct).isEmpty())
        assertEquals(ContactSetState.EMPTY, prefs.loadContactSets(innocentAcct))
        assertFalse("Empty accounts directory should be pruned", File(rootDir, "accounts").exists())

        // 4. clearAllGridSessionCaches removes remaining mute lists and prunes mutes dir.
        prefs.clearAllGridSessionCaches()
        assertNull(prefs.loadCachedMuteList(agentId, innocentScope))
        assertFalse("Empty mutes directory should be pruned", File(rootDir, "mutes").exists())
        assertTrue("Root directory itself must remain intact", rootDir.isDirectory)
    }

    @Test
    fun backupExportImportResetAndRollbackRoundTripThroughFileBackedStore() {
        val sourceSp = BlobStoreTestSharedPreferences()
        val (sourcePrefs, _) = newFileBackedPrefs(sourceSp, tempFolder.newFolder("backup_source"))
        val targetSp = BlobStoreTestSharedPreferences()
        val (targetPrefs, _) = newFileBackedPrefs(targetSp, tempFolder.newFolder("backup_target"))

        val agentId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val peerId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val accountScope = sourcePrefs.canonicalAccountScope(Grid.AGNI.key, "Backup User")

        val blacklist = listOf(AssetBlacklistEntry(peerId, "Backed Up Prim", AssetBlacklistType.OBJECT, "Reg", 100L))
        val contactSets = ContactSets.setAlias(ContactSetState.EMPTY, peerId, "Backed Up Alias")
        val contacts = listOf(Contact(id = peerId.toString(), name = "Backed Up Friend", note = "Note", savedAt = 1L, updatedAt = 2L))
        val venueProfile = ParcelVenueProfile(
            key = ParcelVenueKey(gridScope = agniScope, parcelId = peerId.toString()),
            parcelName = "Backed Up Club",
            snapshot = ParcelVenueSnapshot(drawDistanceMeters = 144f, miniMapVisible = true),
        )

        sourcePrefs.saveCachedMuteList(agentId, "1 $peerId Excluded|0\n", 77L, agniScope)
        sourcePrefs.saveAssetBlacklist(accountScope, blacklist)
        sourcePrefs.saveContactSets(accountScope, contactSets)
        sourcePrefs.saveContacts(contacts, agniScope)
        val _ = ParcelVenueProfileStore(sourcePrefs).upsert(venueProfile)

        // Export -> encode -> decode.
        val exported = sourcePrefs.exportSettingsBackup(appVersion = "2.9.0")
        val encodedJson = SettingsBackupCodec.encode(exported)
        val parsed = SettingsBackupCodec.decode(encodedJson)
        assertTrue(parsed is SettingsBackupParseResult.Success)
        val decoded = (parsed as SettingsBackupParseResult.Success).document

        // Mute lists must remain excluded from backup export.
        val allExportedKeys = decoded.categories.values.flatMap { it.keys }.toSet()
        assertFalse(allExportedKeys.any { it.startsWith("mute_raw_") || it.startsWith("mute_crc_") })

        // Import into fresh file-backed target writes blobs to files, not SharedPreferences.
        val importResult = targetPrefs.importSettingsBackup(
            document = decoded,
            selectedCategories = setOf(SettingsCategory.SOCIAL_AO, SettingsCategory.GRIDS_NAVIGATION),
        )
        assertTrue(importResult.appliedEntryCount >= 4)
        assertFalse(targetSp.contains("asset_blacklist_v1_$accountScope"))
        assertFalse(targetSp.contains("${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"))
        assertFalse(targetSp.contains("${Prefs.KEY_CONTACTS_V2_PREFIX}$agniScope"))
        assertFalse(targetSp.contains("${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$agniScope"))

        assertEquals(blacklist, targetPrefs.loadAssetBlacklist(accountScope))
        assertEquals(contactSets, targetPrefs.loadContactSets(accountScope))
        assertEquals(contacts, targetPrefs.loadContacts(agniScope))
        assertEquals("Backed Up Club", ParcelVenueProfileStore(targetPrefs).findMatch(agniScope, parcelId = peerId)?.parcelName)

        // Reset categories clears file-backed blobs; rollback restores them cleanly to files.
        val rollback = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO, SettingsCategory.GRIDS_NAVIGATION))
        assertTrue(targetPrefs.loadAssetBlacklist(accountScope).isEmpty())
        assertEquals(ContactSetState.EMPTY, targetPrefs.loadContactSets(accountScope))
        assertTrue(targetPrefs.loadContacts(agniScope).isEmpty())
        assertTrue(ParcelVenueProfileStore(targetPrefs).loadAll(agniScope).isEmpty())

        targetPrefs.restoreSettingsRollback(rollback)
        assertEquals(blacklist, targetPrefs.loadAssetBlacklist(accountScope))
        assertEquals(contactSets, targetPrefs.loadContactSets(accountScope))
        assertEquals(contacts, targetPrefs.loadContacts(agniScope))
        assertEquals("Backed Up Club", ParcelVenueProfileStore(targetPrefs).findMatch(agniScope, parcelId = peerId)?.parcelName)
        assertFalse(targetSp.contains("asset_blacklist_v1_$accountScope"))
    }

    @Test
    fun diskUsageAccountingAndOldestFirstMuteReclamationPreserveUserBlobs() {
        val sp = BlobStoreTestSharedPreferences()
        val rootDir = tempFolder.newFolder("accounting_blobs")
        val blobStore = FileBackedPrefsBlobStore(rootDir)
        val prefs = Prefs(sp = sp, blobStore = blobStore)

        val agent1 = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val agent2 = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val peerId = UUID.fromString("20000000-0000-0000-0000-000000000002")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val agniAccount = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val osgridAccount = prefs.canonicalAccountScope(Grid.OSGRID.key, "Bob Resident")

        val oldMuteRaw = "1 $peerId OldMute ${"a".repeat(200)}|0\n"
        val newMuteRaw = "1 $peerId NewMute ${"b".repeat(200)}|0\n"
        prefs.saveCachedMuteList(agent1, oldMuteRaw, MuteListCodec.crc32(oldMuteRaw), osgridScope)
        prefs.saveCachedMuteList(agent2, newMuteRaw, MuteListCodec.crc32(newMuteRaw), agniScope)

        val oldMuteFile = File(File(File(rootDir, "mutes"), osgridScope), "$agent1.json")
        val newMuteFile = File(File(File(rootDir, "mutes"), agniScope), "$agent2.json")
        assertTrue(oldMuteFile.isFile)
        assertTrue(newMuteFile.isFile)
        assertTrue(oldMuteFile.setLastModified(1_000_000L))
        assertTrue(newMuteFile.setLastModified(2_000_000L))

        // Write user-authored blobs across grids/, accounts/, and legacy_accounts/.
        prefs.saveContacts(
            listOf(Contact(id = peerId.toString(), name = "Agni Friend", note = "Note", savedAt = 1L, updatedAt = 2L)),
            agniScope,
        )
        prefs.saveAssetBlacklist(
            agniAccount,
            listOf(AssetBlacklistEntry(peerId, "Bad Prim", AssetBlacklistType.OBJECT, "Reg", 1L)),
        )
        prefs.saveContactSets(
            osgridAccount,
            ContactSets.setAlias(ContactSetState.EMPTY, peerId, "OSGrid Alias"),
        )
        val _ = ParcelVenueProfileStore(prefs).upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = osgridScope, parcelId = peerId.toString()),
                parcelName = "OSGrid Club",
                snapshot = ParcelVenueSnapshot(),
            ),
        )
        assertTrue(blobStore.write(PrefsBlobNamespace.ASSET_BLACKLIST, "legacy_unscoped_acct", """[{"id":"1"}]"""))

        val oldMuteBytes = oldMuteFile.length()
        val muteMap = blobStore.perGridMuteListBytesOnDisk()
        assertEquals(oldMuteBytes, muteMap[osgridScope])
        assertEquals(newMuteFile.length(), muteMap[agniScope])

        val userMap = blobStore.perGridUserBlobBytesOnDisk()
        val expectedAgniUserBytes =
            AccountGridStorageHelper.directoryBytes(File(File(rootDir, "grids"), agniScope)) +
                AccountGridStorageHelper.directoryBytes(File(File(rootDir, "accounts"), agniScope))
        val expectedOsgridUserBytes =
            AccountGridStorageHelper.directoryBytes(File(File(rootDir, "grids"), osgridScope)) +
                AccountGridStorageHelper.directoryBytes(File(File(rootDir, "accounts"), osgridScope))
        assertEquals(expectedAgniUserBytes, userMap[agniScope])
        assertEquals(expectedOsgridUserBytes, userMap[osgridScope])

        val expectedLegacyBytes = AccountGridStorageHelper.directoryBytes(File(rootDir, "legacy_accounts"))
        assertTrue(expectedLegacyBytes > 0L)
        assertEquals(expectedLegacyBytes, blobStore.sharedLegacyUserBlobBytesOnDisk())

        // Reclaiming 1 byte should evict only the oldest mute file (osgrid) and prune its empty dir.
        val firstPurge = blobStore.reclaimMuteListBytes(1L)
        assertEquals(1, firstPurge.filesRemoved)
        assertEquals(oldMuteBytes, firstPurge.bytesFreed)
        assertFalse(oldMuteFile.exists())
        assertFalse("Empty osgrid mute dir should be pruned", File(File(rootDir, "mutes"), osgridScope).exists())
        assertNull("Reclaimed mute list must be evicted from memory cache too", prefs.loadCachedMuteList(agent1, osgridScope))
        assertTrue("Newer mute list must remain intact", newMuteFile.isFile)

        // Reclaiming remaining bytes evicts the newer mute file and prunes mutes/ root while preserving all user blobs.
        val secondPurge = blobStore.reclaimMuteListBytes(10_000_000L)
        assertEquals(1, secondPurge.filesRemoved)
        assertFalse(File(rootDir, "mutes").exists())
        assertTrue(blobStore.perGridMuteListBytesOnDisk().isEmpty())
        assertEquals(expectedAgniUserBytes, blobStore.perGridUserBlobBytesOnDisk()[agniScope])
        assertEquals(expectedOsgridUserBytes, blobStore.perGridUserBlobBytesOnDisk()[osgridScope])
        assertEquals(expectedLegacyBytes, blobStore.sharedLegacyUserBlobBytesOnDisk())

        // SharedPreferencesPrefsBlobStore pure-JVM fallback returns empty/zero accounting defaults.
        val spFallback = SharedPreferencesPrefsBlobStore(sp)
        assertTrue(spFallback.perGridMuteListBytesOnDisk().isEmpty())
        assertTrue(spFallback.perGridUserBlobBytesOnDisk().isEmpty())
        assertEquals(0L, spFallback.sharedLegacyUserBlobBytesOnDisk())
        assertEquals(PurgeResult(), spFallback.reclaimMuteListBytes(1024L))
    }

    @Test
    fun assetCacheManagerOverviewAndTier2aEvictionSplitMuteAndUserPrefsBlobs() {
        val sp = BlobStoreTestSharedPreferences()
        val blobRoot = tempFolder.newFolder("cache_mgr_blobs")
        val cacheRoot = tempFolder.newFolder("cache_mgr_root")
        val blobStore = FileBackedPrefsBlobStore(blobRoot)
        val prefs = Prefs(sp = sp, blobStore = blobStore)

        val agentId = UUID.fromString("30000000-0000-0000-0000-000000000003")
        val peerId = UUID.fromString("40000000-0000-0000-0000-000000000004")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val osgridAccount = prefs.canonicalAccountScope(Grid.OSGRID.key, "Inactive Resident")

        // Seed only preference blobs on inactive OSGrid (no asset cache files at all).
        val muteRaw = "1 $peerId InactiveMute ${"m".repeat(512)}|0\n"
        prefs.saveCachedMuteList(agentId, muteRaw, MuteListCodec.crc32(muteRaw), osgridScope)
        prefs.saveAssetBlacklist(
            osgridAccount,
            listOf(AssetBlacklistEntry(peerId, "Preserved Prim", AssetBlacklistType.OBJECT, "Reg", 1L)),
        )
        assertTrue(blobStore.write(PrefsBlobNamespace.CONTACT_SETS, "legacy_scope_only", """{"aliases":{}}"""))

        val expectedMuteBytes = blobStore.perGridMuteListBytesOnDisk()[osgridScope] ?: 0L
        val expectedUserBytes = blobStore.perGridUserBlobBytesOnDisk()[osgridScope] ?: 0L
        val expectedLegacyBytes = blobStore.sharedLegacyUserBlobBytesOnDisk()
        assertTrue(expectedMuteBytes > 0L)
        assertTrue(expectedUserBytes > 0L)
        assertTrue(expectedLegacyBytes > 0L)

        val manager = AssetCacheManager(
            initialRootDir = cacheRoot,
            initialTotalLimitBytes = 64L * 1024L * 1024L,
            initialPolicy = DiskSpacePolicy(minFreeDiskBytes = 1L, autoPurgeEnabled = true),
            initialGridKey = agniScope,
            eagerScan = false,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE,
                    purgePriority = 23,
                    perGridBytesProvider = { blobStore.perGridMuteListBytesOnDisk() },
                    reclaimer = { bytesToFree -> blobStore.reclaimMuteListBytes(bytesToFree) },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS,
                    purgePriority = 24,
                    bytesUsedProvider = { blobStore.sharedLegacyUserBlobBytesOnDisk() },
                    perGridBytesProvider = { blobStore.perGridUserBlobBytesOnDisk() },
                    reclaimer = { bytesToFree -> blobStore.reclaimUserBlobBytes(bytesToFree) },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )

        val overview = manager.overview()
        val osgridEntry = overview.gridEntries.firstOrNull { it.gridKey == osgridScope }
        assertNotNull("Blob-only inactive grid must surface in CacheOverview.gridEntries", osgridEntry)
        assertEquals(expectedMuteBytes, osgridEntry!!.reclaimableBytes)
        assertEquals(expectedUserBytes, osgridEntry.preservedBytes)
        assertEquals(expectedMuteBytes + expectedUserBytes, osgridEntry.bytesUsed)
        assertEquals(expectedLegacyBytes, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS])
        assertEquals(expectedLegacyBytes, overview.sharedPreservedExternalBytes)
        assertEquals(0L, overview.sharedReclaimableExternalBytes)

        // Tier 2a reclamation reclaims MUTE_LIST and never touches user-authored blobs.
        val reclaimed = manager.reclaimBytes(expectedMuteBytes + expectedUserBytes + expectedLegacyBytes)
        assertEquals(1, reclaimed.filesRemoved)
        assertEquals(expectedMuteBytes, reclaimed.bytesFreed)
        assertTrue(blobStore.perGridMuteListBytesOnDisk().isEmpty())
        assertEquals(expectedUserBytes, blobStore.perGridUserBlobBytesOnDisk()[osgridScope])
        assertEquals(expectedLegacyBytes, blobStore.sharedLegacyUserBlobBytesOnDisk())
        assertEquals(1, prefs.loadAssetBlacklist(osgridAccount).size)

        // Tier 4 LOW_DISK_SPACE reclamation reclaims preserved user blobs and invalidates in-memory cache.
        manager.setDiskSpacePolicy(
            DiskSpacePolicy(
                minFreeDiskBytes = Long.MAX_VALUE / 2L,
                autoPurgeEnabled = true,
            ),
        )
        val emergencySummary = manager.autoPurgeIfNeeded(nowMs = 1_000_000L)
        assertEquals(app.linkpoint.core.cache.PurgeReason.LOW_DISK_SPACE, emergencySummary.reason)
        assertTrue(emergencySummary.bytesFreed >= expectedUserBytes + expectedLegacyBytes)
        assertTrue(blobStore.perGridUserBlobBytesOnDisk().isEmpty())
        assertEquals(0L, blobStore.sharedLegacyUserBlobBytesOnDisk())
        assertTrue(prefs.loadAssetBlacklist(osgridAccount).isEmpty())
    }

    @Test
    fun migrateLegacyBlobsSkipsKeysRemovedBeforeWrite() {
        val sp = BlobStoreTestSharedPreferences()
        val rootDir = tempFolder.newFolder("recheck_migrate")
        val realStore = FileBackedPrefsBlobStore(rootDir)
        val agentId = UUID.fromString("50000000-0000-0000-0000-000000000005")
        val peerId = UUID.fromString("60000000-0000-0000-0000-000000000006")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val contactsKey = "${Prefs.KEY_CONTACTS_V2_PREFIX}$osgridScope"

        // Hook write of the first entry to remove a subsequent key from SharedPreferences directly,
        // verifying migrateLegacyBlobsToFiles() re-checks live sp.contains(key) before writing.
        val hookedStore = object : PrefsBlobStore by realStore {
            override fun write(
                namespace: PrefsBlobNamespace,
                scopeKey: String,
                payload: String,
                populateCache: Boolean,
            ): Boolean {
                if (namespace == PrefsBlobNamespace.MUTE_LIST) {
                    sp.edit().remove(contactsKey).apply()
                }
                return realStore.write(namespace, scopeKey, payload, populateCache)
            }
        }
        val prefs = Prefs(sp = sp, blobStore = hookedStore)
        sp.data["mute_raw_${agniScope}_$agentId"] = "1 $peerId Hooked|0\n"
        sp.data["mute_crc_${agniScope}_$agentId"] = 77L
        sp.data[contactsKey] = Contacts.encode(
            listOf(Contact(id = peerId.toString(), name = "Deleted Mid-Migration", note = "", savedAt = 1L, updatedAt = 1L)),
        )

        val migrated = prefs.migrateLegacyBlobsToFiles()
        assertEquals(1, migrated)
        assertTrue(realStore.hasEntry(PrefsBlobNamespace.MUTE_LIST, "${agniScope}_$agentId"))
        assertFalse(
            "Key removed before write must not be resurrected on disk",
            realStore.hasEntry(PrefsBlobNamespace.CONTACTS, osgridScope),
        )
    }

    @Test
    fun concurrentMigrationAndDeletionMethodsNeverResurrectDeletedBlobs() {
        val executor = Executors.newFixedThreadPool(2)
        try {
            val agentId = UUID.fromString("70000000-0000-0000-0000-000000000007")
            val peerId = UUID.fromString("80000000-0000-0000-0000-000000000008")
            val customGrid = Grid(
                key = "race_grid",
                label = "Race Grid",
                loginUrl = "http://race.example:8002/",
            )
            val customScope = GridCacheKey.fromGrid(customGrid)
            val agniScope = GridCacheKey.fromGrid(Grid.AGNI)

            // Exercise all four deletion methods racing against migrateLegacyBlobsToFiles().
            repeat(12) { iteration ->
                val sp = BlobStoreTestSharedPreferences()
                val rootDir = tempFolder.newFolder("race_$iteration")
                val blobStore = FileBackedPrefsBlobStore(rootDir)
                val prefs = Prefs(sp = sp, blobStore = blobStore)
                val _ = prefs.addCustomGrid(customGrid)
                val accountScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Race Resident")
                val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Race Resident"))

                sp.data["mute_raw_${customScope}_$agentId"] = "1 $peerId CustomMute|0\n"
                sp.data["mute_crc_${customScope}_$agentId"] = 11L
                sp.data["mute_raw_${agniScope}_$agentId"] = "1 $peerId AgniMute|0\n"
                sp.data["mute_crc_${agniScope}_$agentId"] = 22L
                sp.data["${Prefs.KEY_CONTACTS_V2_PREFIX}$customScope"] = Contacts.encode(
                    listOf(Contact(id = peerId.toString(), name = "Custom Contact", note = "", savedAt = 1L, updatedAt = 1L)),
                )
                sp.data["asset_blacklist_v1_$accountScope"] = AssetBlacklistCodec.encode(
                    listOf(AssetBlacklistEntry(peerId, "Race Prim", AssetBlacklistType.OBJECT, "Reg", 1L)),
                )
                sp.data["${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"] = ContactSets.encode(
                    ContactSets.setAlias(ContactSetState.EMPTY, peerId, "Race Alias"),
                )

                val ready = CountDownLatch(2)
                val start = CountDownLatch(1)
                val migrationFuture = executor.submit {
                    ready.countDown()
                    assertTrue(start.await(5_000L, TimeUnit.MILLISECONDS))
                    val _ = prefs.migrateLegacyBlobsToFiles()
                }
                val deleteFuture = executor.submit {
                    ready.countDown()
                    assertTrue(start.await(5_000L, TimeUnit.MILLISECONDS))
                    when (iteration % 4) {
                        0 -> prefs.clearGridSessionCaches(customScope)

                        1 -> prefs.clearAllGridSessionCaches()

                        2 -> {
                            val _ = prefs.removeCustomGrid(customGrid.key)
                        }

                        else -> {
                            val _ = prefs.removeSavedAccount(Grid.AGNI.key, "Race Resident")
                        }
                    }
                }
                assertTrue(ready.await(5_000L, TimeUnit.MILLISECONDS))
                start.countDown()
                migrationFuture.get(10_000L, TimeUnit.MILLISECONDS)
                deleteFuture.get(10_000L, TimeUnit.MILLISECONDS)

                when (iteration % 4) {
                    0 -> {
                        assertFalse(
                            "clearGridSessionCaches must not have custom mute resurrected",
                            blobStore.hasEntry(PrefsBlobNamespace.MUTE_LIST, "${customScope}_$agentId"),
                        )
                        assertNull(prefs.loadCachedMuteList(agentId, customScope))
                    }

                    1 -> {
                        assertTrue(
                            "clearAllGridSessionCaches must leave zero mute files on disk",
                            blobStore.perGridMuteListBytesOnDisk().isEmpty(),
                        )
                    }

                    2 -> {
                        assertFalse(
                            "removeCustomGrid must not resurrect custom mute list",
                            blobStore.hasEntry(PrefsBlobNamespace.MUTE_LIST, "${customScope}_$agentId"),
                        )
                        assertFalse(
                            "removeCustomGrid must not resurrect custom contacts",
                            blobStore.hasEntry(PrefsBlobNamespace.CONTACTS, customScope),
                        )
                    }

                    else -> {
                        assertFalse(
                            "removeSavedAccount must not resurrect account blacklist",
                            blobStore.hasEntry(PrefsBlobNamespace.ASSET_BLACKLIST, accountScope),
                        )
                        assertFalse(
                            "removeSavedAccount must not resurrect account contact sets",
                            blobStore.hasEntry(PrefsBlobNamespace.CONTACT_SETS, accountScope),
                        )
                    }
                }
            }
        } finally {
            val _ = executor.shutdownNow()
        }
    }
}

package app.linkpoint.viewer.data

import android.app.backup.FullBackupDataOutput
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

private class TestableLinkpointBackupAgent(
    private val baseContext: Context,
) : LinkpointBackupAgent() {
    var capturedStagedBytes: ByteArray? = null

    init {
        attachBaseContext(baseContext)
    }

    override fun performSuperFullBackup(data: FullBackupDataOutput) {
        val staged = stagedBackupFile(baseContext)
        if (staged.isFile) {
            capturedStagedBytes = staged.readBytes()
        }
    }

    override fun reconcileRestoredNotificationChannels(prefs: Prefs) = Unit
}

@RunWith(RobolectricTestRunner::class)
class PrefsContextBlobStoreAndBackupRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val _ = Prefs.defaultBlobStorageRoot(context).deleteRecursively()
        val _ = LinkpointBackupAgent.stagedBackupFile(context).delete()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val _ = Prefs.defaultBlobStorageRoot(context).deleteRecursively()
        val _ = LinkpointBackupAgent.stagedBackupFile(context).delete()
    }

    @Test
    fun contextConstructorUsesFileBackedBlobStoreAndLinkpointBackupAgentRoundTripsBlobs() {
        val prefs = Prefs(context)
        assertTrue("Prefs(context) must use FileBackedPrefsBlobStore", prefs.blobStore.isFileBacked)
        val blobRoot = Prefs.defaultBlobStorageRoot(context)

        val agentId = UUID.fromString("12121212-1212-1212-1212-121212121212")
        val peerId = UUID.fromString("34343434-3434-3434-3434-343434343434")
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val accountScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Robolectric User")

        val muteRaw = "1 $peerId MuteSpam|0\n"
        val muteCrc = MuteListCodec.crc32(muteRaw)
        val blacklist = listOf(AssetBlacklistEntry(peerId, "Spam Object", AssetBlacklistType.OBJECT, "Reg", 10L))
        val contactSets = ContactSets.setAlias(ContactSetState.EMPTY, peerId, "Robo Alias")
        val contacts = listOf(Contact(id = peerId.toString(), name = "Robo Friend", note = "Notes", savedAt = 1L, updatedAt = 2L))
        val venueProfile = ParcelVenueProfile(
            key = ParcelVenueKey(gridScope = agniScope, parcelId = peerId.toString()),
            parcelName = "Robo Venue",
            snapshot = ParcelVenueSnapshot(drawDistanceMeters = 112f),
        )

        prefs.autoBackupSettingsEnabled = true
        prefs.saveCachedMuteList(agentId, muteRaw, muteCrc, agniScope)
        prefs.saveAssetBlacklist(accountScope, blacklist)
        prefs.saveContactSets(accountScope, contactSets)
        prefs.saveContacts(contacts, agniScope)
        val _ = ParcelVenueProfileStore(prefs).upsert(venueProfile)

        // Blobs live under filesDir/prefs_blobs and not in linkpoint SharedPreferences.
        assertTrue("Expected prefs_blobs directory to exist", blobRoot.isDirectory)
        assertFalse(prefs.sp.contains("mute_raw_${agniScope}_$agentId"))
        assertFalse(prefs.sp.contains("asset_blacklist_v1_$accountScope"))
        assertFalse(prefs.sp.contains("${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"))
        assertFalse(prefs.sp.contains("${Prefs.KEY_CONTACTS_V2_PREFIX}$agniScope"))
        assertFalse(prefs.sp.contains("${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$agniScope"))

        // Run LinkpointBackupAgent.onFullBackup to stage allowlisted settings + file-backed blobs.
        val agent = TestableLinkpointBackupAgent(context)
        val dummyOutput = FullBackupDataOutput::class.java
            .getDeclaredConstructor(Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .newInstance(LinkpointBackupAgent.MAX_BACKUP_BYTES)
        agent.onFullBackup(dummyOutput)

        val stagedBytes = agent.capturedStagedBytes
        assertNotNull("Expected LinkpointBackupAgent to stage backup JSON", stagedBytes)
        assertTrue("Staged backup must stay within MAX_BACKUP_BYTES", stagedBytes!!.size.toLong() <= LinkpointBackupAgent.MAX_BACKUP_BYTES)
        val stagedJson = stagedBytes.toString(Charsets.UTF_8)
        assertFalse("Mute list must remain excluded from Auto Backup", stagedJson.contains("mute_raw_"))

        // Wipe local prefs and blob directory to simulate clean device restore.
        context.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val _ = blobRoot.deleteRecursively()
        val stagedFile = LinkpointBackupAgent.stagedBackupFile(context)
        stagedFile.parentFile?.mkdirs()
        stagedFile.writeBytes(stagedBytes)

        agent.onRestoreFinished()

        assertFalse("Staged backup file must be deleted after restore", stagedFile.exists())
        val restoredPrefs = Prefs(context)
        assertEquals(blacklist, restoredPrefs.loadAssetBlacklist(accountScope))
        assertEquals(contactSets, restoredPrefs.loadContactSets(accountScope))
        assertEquals(contacts, restoredPrefs.loadContacts(agniScope))
        assertEquals("Robo Venue", ParcelVenueProfileStore(restoredPrefs).findMatch(agniScope, parcelId = peerId)?.parcelName)
        // Restored blobs must live in files, not linkpoint.xml.
        assertFalse(restoredPrefs.sp.contains("asset_blacklist_v1_$accountScope"))
        assertFalse(restoredPrefs.sp.contains("${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$accountScope"))
        assertFalse(restoredPrefs.sp.contains("${Prefs.KEY_CONTACTS_V2_PREFIX}$agniScope"))
        assertFalse(restoredPrefs.sp.contains("${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$agniScope"))
    }
}

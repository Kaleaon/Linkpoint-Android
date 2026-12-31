package app.linkpoint.viewer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadMediaFilterRules
import app.linkpoint.viewer.data.loadProtectedFolderIds
import app.linkpoint.viewer.data.loadVipFriendIds
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.saveMediaFilterRules
import app.linkpoint.viewer.data.saveProtectedFolderIds
import app.linkpoint.viewer.data.saveVipFriendIds
import app.linkpoint.viewer.data.upsertSavedAccount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerHostRemoveSavedAccountRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun removeSavedAccountClearsMfaHashAndCanonicalAndLegacyChatLogsOnlyForTargetAccount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val sp = app.getSharedPreferences("linkpoint", Context.MODE_PRIVATE)

        val aliceAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val aliceAditi = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Alice Resident")

        val _ = host.prefs.upsertSavedAccount(aliceAgni)
        val _ = host.prefs.upsertSavedAccount(bobAgni)
        val _ = host.prefs.upsertSavedAccount(aliceAditi)

        // Seed MFA hashes in SharedPreferences for all three accounts.
        val aliceAgniMfaKey = AccountKey.mfaStorageKey(aliceAgni.gridKey, aliceAgni.residentName)
        val bobAgniMfaKey = AccountKey.mfaStorageKey(bobAgni.gridKey, bobAgni.residentName)
        val aliceAditiMfaKey = AccountKey.mfaStorageKey(aliceAditi.gridKey, aliceAditi.residentName)
        sp.edit()
            .putString(aliceAgniMfaKey, "encrypted-alice-agni-mfa")
            .putString(bobAgniMfaKey, "encrypted-bob-agni-mfa")
            .putString(aliceAditiMfaKey, "encrypted-alice-aditi-mfa")
            .apply()

        // Seed canonical and legacy chat logs for all three accounts.
        val aliceAgniScope = host.prefs.canonicalAccountScope(aliceAgni.gridKey, aliceAgni.residentName)
        val bobAgniScope = host.prefs.canonicalAccountScope(bobAgni.gridKey, bobAgni.residentName)
        val aliceAditiScope = host.prefs.canonicalAccountScope(aliceAditi.gridKey, aliceAditi.residentName)

        val chatLogsRoot = File(app.filesDir, "chat_logs")
        val aliceAgniLegacyDir = File(chatLogsRoot, ChatLogStore.sanitizeKey("${aliceAgni.gridKey}_${aliceAgni.residentName}"))
        val bobAgniLegacyDir = File(chatLogsRoot, ChatLogStore.sanitizeKey("${bobAgni.gridKey}_${bobAgni.residentName}"))
        val aliceAditiLegacyDir = File(chatLogsRoot, ChatLogStore.sanitizeKey("${aliceAditi.gridKey}_${aliceAditi.residentName}"))

        val aliceRecord = ChatLogRecord(
            timestampMs = 1_700_000_000_000L,
            channelKey = "local",
            channelLabel = "Nearby",
            senderName = "Alice",
            message = "Hello Agni",
            outgoing = true,
        )
        val bobRecord = ChatLogRecord(
            timestampMs = 1_700_000_001_000L,
            channelKey = "local",
            channelLabel = "Nearby",
            senderName = "Bob",
            message = "Hello Bob",
            outgoing = true,
        )
        val aditiRecord = ChatLogRecord(
            timestampMs = 1_700_000_002_000L,
            channelKey = "local",
            channelLabel = "Nearby",
            senderName = "Alice",
            message = "Hello Aditi",
            outgoing = true,
        )

        host.chatLogStore.append(aliceAgniScope, aliceRecord)
        host.chatLogStore.append(bobAgniScope, bobRecord)
        host.chatLogStore.append(aliceAditiScope, aditiRecord)

        val _ = aliceAgniLegacyDir.mkdirs()
        File(aliceAgniLegacyDir, ChatLogStore.LEGACY_FILENAME).writeText("${ChatLogStore.encodeRecord(aliceRecord)}\n")
        val _ = bobAgniLegacyDir.mkdirs()
        File(bobAgniLegacyDir, ChatLogStore.LEGACY_FILENAME).writeText("${ChatLogStore.encodeRecord(bobRecord)}\n")
        val _ = aliceAditiLegacyDir.mkdirs()
        File(aliceAditiLegacyDir, ChatLogStore.LEGACY_FILENAME).writeText("${ChatLogStore.encodeRecord(aditiRecord)}\n")

        // Seed notecard drafts for all three accounts.
        val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
        val aliceAgniDraft = NotecardDraft(draftKey, "Alice Agni", "agni draft", 1L)
        val bobAgniDraft = NotecardDraft(draftKey, "Bob Agni", "bob draft", 2L)
        val aliceAditiDraft = NotecardDraft(draftKey, "Alice Aditi", "aditi draft", 3L)
        assertTrue(host.notecardDraftStore.save(aliceAgniScope, draftKey, aliceAgniDraft))
        assertTrue(host.notecardDraftStore.save(bobAgniScope, draftKey, bobAgniDraft))
        assertTrue(host.notecardDraftStore.save(aliceAditiScope, draftKey, aliceAditiDraft))

        // Remove Alice on Agni (with alsoClearPassword = false to verify MFA is still purged).
        host.removeSavedAccount(aliceAgni, alsoClearPassword = false)

        // MFA hash for Alice on Agni must be cleared immediately; other accounts remain intact.
        assertFalse("Removed account MFA hash must be purged", sp.contains(aliceAgniMfaKey))
        assertTrue("Other resident MFA hash on same grid must remain", sp.contains(bobAgniMfaKey))
        assertTrue("Same resident MFA hash on other grid must remain", sp.contains(aliceAditiMfaKey))

        // Wait for asynchronous Dispatchers.IO chat log deletion to complete.
        runBlocking {
            withTimeout(5_000L) {
                host.lastAccountCleanupJob?.join()
            }
        }

        assertTrue("Canonical chat logs for removed account must be empty", host.chatLogStore.loadAll(aliceAgniScope).isEmpty())
        assertFalse("Legacy chat log directory for removed account must be deleted", aliceAgniLegacyDir.exists())

        // Other accounts' canonical and legacy chat logs remain untouched.
        assertEquals(listOf(bobRecord), host.chatLogStore.loadAll(bobAgniScope))
        assertTrue("Other resident legacy chat log dir must remain", bobAgniLegacyDir.exists())
        assertEquals(listOf(aditiRecord), host.chatLogStore.loadAll(aliceAditiScope))
        assertTrue("Other grid legacy chat log dir must remain", aliceAditiLegacyDir.exists())

        // Notecard drafts for Alice on Agni must be purged while other accounts remain intact.
        assertFalse("Removed account notecard draft must be purged", host.notecardDraftStore.exists(aliceAgniScope, draftKey))
        assertEquals(bobAgniDraft, host.notecardDraftStore.load(bobAgniScope, draftKey))
        assertEquals(aliceAditiDraft, host.notecardDraftStore.load(aliceAditiScope, draftKey))
    }

    @Test
    fun removeSavedAccountResetsActiveInMemoryStateWhenRemovingActiveAccount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val activeProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val _ = host.prefs.upsertSavedAccount(activeProfile)

        val populatedContacts = ContactSetState(
            sets = listOf(ContactSet(id = "vip", name = "VIP", memberIds = listOf(UUID.randomUUID().toString()))),
            aliases = mapOf(UUID.randomUUID().toString() to "Bestie"),
        )
        val populatedAo = AoProfile(
            enabled = true,
            activeSetId = "walk_set",
            sets = listOf(AoSet(id = "walk_set", name = "Walk Set")),
        )
        val populatedRuntime = AoRuntimeState(
            enabled = true,
            activeSetId = "walk_set",
            activeSetName = "Walk Set",
            detectedSlot = AoSlot.WALK,
            playingAssetId = UUID.randomUUID(),
            playingName = "Walk Anim",
        )
        val permanentEntry = AssetBlacklistEntry(
            id = UUID.randomUUID(),
            name = "Permanent Spammer",
            type = AssetBlacklistType.OBJECT,
            regionName = "Sandbox",
            timestampMs = 1_700_000_000_000L,
        )
        val temporaryEntry = AssetBlacklistEntry(
            id = UUID.randomUUID(),
            name = "Temp Derender",
            type = AssetBlacklistType.OBJECT,
            regionName = "Sandbox",
            timestampMs = 1_700_000_001_000L,
        )

        val activeScope = host.prefs.canonicalAccountScope(activeProfile.gridKey, activeProfile.residentName)
        val permanentMediaRules = MediaFilterRules(
            allowedDomains = listOf("stream.somafm.com"),
            blockedDomains = listOf("ads.example.net"),
        )
        host.prefs.saveMediaFilterRules(activeScope, permanentMediaRules)

        host.contactSetState.value = populatedContacts
        host.aoProfile.value = populatedAo
        host.aoRuntime.value = populatedRuntime
        val _ = host.assetBlacklistStore.addPermanent(permanentEntry)
        val _ = host.assetBlacklistStore.addTemporary(temporaryEntry)
        host.mediaDomainFilterStore.loadPermanent(permanentMediaRules)
        val _ = host.mediaDomainFilterStore.resolvePrompt("session-allow.example.org", MediaDomainDecision.ALLOW_ONCE)

        host.removeSavedAccount(activeProfile)

        assertEquals(ContactSetState.EMPTY, host.contactSetState.value)
        assertEquals(AoProfile(), host.aoProfile.value)
        assertEquals(AoRuntimeState(), host.aoRuntime.value)
        assertTrue(
            "Permanent asset blacklist entries must be cleared when active account is removed",
            host.assetBlacklistStore.state.value.permanentEntries.isEmpty(),
        )
        assertEquals(
            "Session-only temporary derenders should be preserved without forcing a disconnect",
            listOf(temporaryEntry),
            host.assetBlacklistStore.state.value.temporaryEntries,
        )
        assertTrue(
            "Persistent media domain allowlist must be cleared when active account is removed",
            host.mediaDomainFilterStore.state.value.allowedDomains.isEmpty(),
        )
        assertTrue(
            "Persistent media domain blocklist must be cleared when active account is removed",
            host.mediaDomainFilterStore.state.value.blockedDomains.isEmpty(),
        )
        assertEquals(
            "Session-only media decisions should be preserved without forcing a disconnect",
            setOf("session-allow.example.org"),
            host.mediaDomainFilterStore.state.value.sessionAllowedDomains,
        )
        assertEquals(
            "Persisted media filter rules must be removed from SharedPreferences",
            MediaFilterRules.EMPTY,
            host.prefs.loadMediaFilterRules(activeScope),
        )
    }

    @Test
    fun removeSavedAccountLeavesActiveInMemoryStateUnchangedWhenRemovingInactiveAccount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val aliceAditi = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Alice Resident")
        val _ = host.prefs.upsertSavedAccount(aliceAgni)
        val _ = host.prefs.upsertSavedAccount(bobAgni)
        val _ = host.prefs.upsertSavedAccount(aliceAditi)

        val populatedContacts = ContactSetState(
            sets = listOf(ContactSet(id = "friends", name = "Close Friends")),
        )
        val populatedAo = AoProfile(
            enabled = true,
            activeSetId = "alice_set",
            sets = listOf(AoSet(id = "alice_set", name = "Alice AO")),
        )
        val populatedRuntime = AoRuntimeState(
            enabled = true,
            activeSetId = "alice_set",
            activeSetName = "Alice AO",
            detectedSlot = AoSlot.STAND,
        )
        val permanentEntry = AssetBlacklistEntry(
            id = UUID.randomUUID(),
            name = "Active Account Blacklist",
            type = AssetBlacklistType.AVATAR,
            regionName = "Welcome Hub",
            timestampMs = 1_700_000_005_000L,
        )

        val activeMediaRules = MediaFilterRules(
            allowedDomains = listOf("stream.somafm.com"),
            blockedDomains = listOf("ads.example.net"),
        )
        host.contactSetState.value = populatedContacts
        host.aoProfile.value = populatedAo
        host.aoRuntime.value = populatedRuntime
        val _ = host.assetBlacklistStore.addPermanent(permanentEntry)
        host.mediaDomainFilterStore.loadPermanent(activeMediaRules)

        // Remove another resident on the same grid, and the same resident on a different grid.
        host.removeSavedAccount(bobAgni)
        host.removeSavedAccount(aliceAditi)

        assertEquals(populatedContacts, host.contactSetState.value)
        assertEquals(populatedAo, host.aoProfile.value)
        assertEquals(populatedRuntime, host.aoRuntime.value)
        assertEquals(listOf(permanentEntry), host.assetBlacklistStore.state.value.permanentEntries)
        assertEquals(activeMediaRules, host.mediaDomainFilterStore.state.value.toPersistentRules())
    }

    @Test
    fun removeSavedAccountRefreshesCacheOverviewAfterCleanupCompletes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val aliceAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val _ = host.prefs.upsertSavedAccount(aliceAgni)
        val _ = host.prefs.upsertSavedAccount(bobAgni)

        val aliceScope = host.prefs.canonicalAccountScope(aliceAgni.gridKey, aliceAgni.residentName)
        val bobScope = host.prefs.canonicalAccountScope(bobAgni.gridKey, bobAgni.residentName)
        val agniCacheKey = GridCacheKey.fromGrid(Grid.AGNI)

        // Seed externalStorageContributors (lookbook, chat logs, notecard drafts) for Alice and Bob.
        assertTrue(host.outfitLookbookStore.saveThumbnailBytes(aliceScope, UUID.randomUUID(), ByteArray(4096) { 0x5A }))
        assertTrue(host.outfitLookbookStore.saveThumbnailBytes(bobScope, UUID.randomUUID(), ByteArray(1024) { 0x3C }))
        host.chatLogStore.append(
            aliceScope,
            ChatLogRecord(
                timestampMs = 1_700_000_000_000L,
                channelKey = "local",
                channelLabel = "Nearby",
                senderName = "Alice",
                message = "Alice chat history payload ".repeat(32),
                outgoing = true,
            ),
        )
        val draftKey = NotecardDraftKey.Edit(UUID.randomUUID())
        assertTrue(host.notecardDraftStore.save(aliceScope, draftKey, NotecardDraft(draftKey, "Alice", "Body ".repeat(64), 1L)))

        val beforeOverview = host.caches.overview()
        host.cacheOverview.value = beforeOverview
        val agniBytesBefore = beforeOverview.gridEntries.first { it.gridKey == agniCacheKey }.bytesUsed
        assertTrue("Expected seeded AGNI bytes before account removal", agniBytesBefore > 0L)

        host.removeSavedAccount(aliceAgni)
        runBlocking {
            withTimeout(5_000L) {
                host.lastAccountCleanupJob?.join()
            }
        }

        val afterOverview = host.cacheOverview.value
        val agniBytesAfter = afterOverview.gridEntries.first { it.gridKey == agniCacheKey }.bytesUsed
        assertTrue(
            "cacheOverview AGNI bytes must decrease after removeSavedAccount ($agniBytesBefore -> $agniBytesAfter)",
            agniBytesAfter < agniBytesBefore,
        )
        assertEquals(
            "cacheOverview must match live caches.overview() after lastAccountCleanupJob",
            host.caches.overview().gridEntries.first { it.gridKey == agniCacheKey }.bytesUsed,
            agniBytesAfter,
        )
    }

    @Test
    fun removeSavedAccountPurgesHopItinerariesAndResetsActiveController() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val aliceAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val aliceAditi = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Alice Resident")
        val _ = host.prefs.upsertSavedAccount(aliceAgni)
        val _ = host.prefs.upsertSavedAccount(bobAgni)
        val _ = host.prefs.upsertSavedAccount(aliceAditi)

        val aliceAgniScope = host.prefs.canonicalAccountScope(aliceAgni.gridKey, aliceAgni.residentName)
        val bobAgniScope = host.prefs.canonicalAccountScope(bobAgni.gridKey, bobAgni.residentName)
        val aliceAditiScope = host.prefs.canonicalAccountScope(aliceAditi.gridKey, aliceAditi.residentName)

        val aliceTour = HopItinerary(
            id = "alice-agni",
            name = "Alice Agni Tour",
            stops = listOf(HopItineraryStop(id = "s1", title = "Hub", regionName = "Welcome Hub")),
            createdAtMs = 1L,
            updatedAtMs = 1L,
        )
        val bobTour = HopItinerary(
            id = "bob-agni",
            name = "Bob Agni Tour",
            stops = listOf(HopItineraryStop(id = "s2", title = "Plaza", regionName = "Main Plaza")),
            createdAtMs = 2L,
            updatedAtMs = 2L,
        )
        val aditiTour = HopItinerary(
            id = "alice-aditi",
            name = "Alice Aditi Tour",
            stops = listOf(HopItineraryStop(id = "s3", title = "Sandbox", regionName = "Morris")),
            createdAtMs = 3L,
            updatedAtMs = 3L,
        )

        host.hopItineraryStore.save(aliceAgniScope, HopItinerarySnapshot(itineraries = listOf(aliceTour)))
        host.hopItineraryStore.save(bobAgniScope, HopItinerarySnapshot(itineraries = listOf(bobTour)))
        host.hopItineraryStore.save(aliceAditiScope, HopItinerarySnapshot(itineraries = listOf(aditiTour)))
        host.hopItineraryController.bindAccount(aliceAgniScope)
        host.hopItineraryController.ensureHydrated()
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.hopItineraryController.state.first { it.itineraries.size == 1 }
            }
        }
        assertEquals(1, host.hopItineraryController.state.value.itineraries.size)

        host.removeSavedAccount(aliceAgni)
        runBlocking {
            withTimeout(5_000L) {
                host.lastAccountCleanupJob?.join()
            }
        }

        assertFalse(host.hopItineraryController.isAccountBound)
        assertTrue(host.hopItineraryController.state.value.itineraries.isEmpty())
        assertTrue(host.hopItineraryStore.load(aliceAgniScope).itineraries.isEmpty())
        assertEquals(listOf("Bob Agni Tour"), host.hopItineraryStore.load(bobAgniScope).itineraries.map { it.name })
        assertEquals(listOf("Alice Aditi Tour"), host.hopItineraryStore.load(aliceAditiScope).itineraries.map { it.name })
    }

    @Test
    fun removeSavedAccountClearsVipFriendsAndProtectedFoldersForActiveAccount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val activeProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val _ = host.prefs.upsertSavedAccount(activeProfile)
        val activeScope = host.prefs.canonicalAccountScope(activeProfile.gridKey, activeProfile.residentName)

        val vipIds = setOf(UUID.randomUUID(), UUID.randomUUID())
        val protectedIds = setOf(UUID.randomUUID())
        host.prefs.saveVipFriendIds(activeScope, vipIds)
        host.prefs.saveProtectedFolderIds(activeScope, protectedIds)
        host.vipFriendIds.value = vipIds
        host.session.setVipFriendIds(vipIds)
        host.session.setUserProtectedFolderIds(protectedIds)

        host.removeSavedAccount(activeProfile)

        assertTrue("Active vipFriendIds must be cleared", host.vipFriendIds.value.isEmpty())
        assertTrue("Active session vipFriendIds must be cleared", host.session.vipFriendIds.value.isEmpty())
        assertTrue(
            "Active session userProtectedFolderIds must be cleared",
            host.session.inventory.value.userProtectedFolderIds.isEmpty(),
        )
        assertTrue("Persisted VIP friends must be cleared", host.prefs.loadVipFriendIds(activeScope).isEmpty())
        assertTrue("Persisted protected folders must be cleared", host.prefs.loadProtectedFolderIds(activeScope).isEmpty())
    }

    @Test
    fun removeSavedAccountPreservesActiveVipFriendsAndProtectedFoldersWhenRemovingInactiveAccount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val aliceAditi = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Alice Resident")
        val _ = host.prefs.upsertSavedAccount(aliceAgni)
        val _ = host.prefs.upsertSavedAccount(bobAgni)
        val _ = host.prefs.upsertSavedAccount(aliceAditi)

        val aliceAgniScope = host.prefs.canonicalAccountScope(aliceAgni.gridKey, aliceAgni.residentName)
        val bobAgniScope = host.prefs.canonicalAccountScope(bobAgni.gridKey, bobAgni.residentName)
        val aliceAditiScope = host.prefs.canonicalAccountScope(aliceAditi.gridKey, aliceAditi.residentName)

        val activeVipIds = setOf(UUID.randomUUID())
        val activeProtectedIds = setOf(UUID.randomUUID())
        val bobVipIds = setOf(UUID.randomUUID())
        val bobProtectedIds = setOf(UUID.randomUUID())
        val aditiVipIds = setOf(UUID.randomUUID())
        val aditiProtectedIds = setOf(UUID.randomUUID())

        host.prefs.saveVipFriendIds(aliceAgniScope, activeVipIds)
        host.prefs.saveProtectedFolderIds(aliceAgniScope, activeProtectedIds)
        host.prefs.saveVipFriendIds(bobAgniScope, bobVipIds)
        host.prefs.saveProtectedFolderIds(bobAgniScope, bobProtectedIds)
        host.prefs.saveVipFriendIds(aliceAditiScope, aditiVipIds)
        host.prefs.saveProtectedFolderIds(aliceAditiScope, aditiProtectedIds)

        host.vipFriendIds.value = activeVipIds
        host.session.setVipFriendIds(activeVipIds)
        host.session.setUserProtectedFolderIds(activeProtectedIds)

        host.removeSavedAccount(bobAgni)
        host.removeSavedAccount(aliceAditi)

        // Active account in-memory and persisted state remain intact.
        assertEquals(activeVipIds, host.vipFriendIds.value)
        assertEquals(activeVipIds, host.session.vipFriendIds.value)
        assertEquals(activeProtectedIds, host.session.inventory.value.userProtectedFolderIds)
        assertEquals(activeVipIds, host.prefs.loadVipFriendIds(aliceAgniScope))
        assertEquals(activeProtectedIds, host.prefs.loadProtectedFolderIds(aliceAgniScope))

        // Removed inactive accounts' persisted keys are purged.
        assertTrue(host.prefs.loadVipFriendIds(bobAgniScope).isEmpty())
        assertTrue(host.prefs.loadProtectedFolderIds(bobAgniScope).isEmpty())
        assertTrue(host.prefs.loadVipFriendIds(aliceAditiScope).isEmpty())
        assertTrue(host.prefs.loadProtectedFolderIds(aliceAditiScope).isEmpty())
    }
}

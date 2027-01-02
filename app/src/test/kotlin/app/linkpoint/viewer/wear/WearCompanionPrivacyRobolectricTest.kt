package app.linkpoint.viewer.wear

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearCompanionKeys
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOpaquePeerToken
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.registerWearCompanionSnapshotProviders
import com.google.android.gms.wearable.MessageEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class WearCompanionPrivacyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val app: TestLinkpointApp
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.setRlvaEnabled(false)
        host.session.rlva.clearAll()
        setSessionFlow(host.session, "_rlvaRestrictions", emptyList<RlvaRestriction>())
        setSessionFlow(host.session, "_chat", emptyList<ChatEntry>())
        setSessionFlow(host.session, "_unreadImCounts", emptyMap<UUID, Int>())
        setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        setSessionFlow(host.session, "_offers", emptyList<PendingOffer>())
        setSessionFlow(host.session, "_outfitsInventorySnapshot", OutfitsInventorySnapshot())
        setSessionFlow(host.session, "_region", null)
        setSessionFlow(host.session, "_parcel", null)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        SessionPresenceStore.resetForTesting()
        ViewerService.isRunning = false
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val (owner, field) = try {
            session to session.javaClass.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            // Decomposed session state lives on *State delegates.
            session.javaClass.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun togglingPrivacyShieldAndRlvaImmediatelyRepublishesRedactedCompanionSnapshotsAndReplaysRedacted() {
        val host = app.host
        val publishedIms = MutableStateFlow<List<WearImUnreadSnapshot>>(emptyList())
        val publishedRadar = MutableStateFlow<List<WearRadarSnapshot>>(emptyList())
        val publishedRoutines = MutableStateFlow<List<WearRoutinesSnapshot>>(emptyList())
        val publishedOffers = MutableStateFlow<List<WearOffersSnapshot>>(emptyList())
        val publishedOutfits = MutableStateFlow<List<WearOutfitsSnapshot>>(emptyList())
        var now = 900_000L
        var freezeClockForThrottleWindow = false

        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        WearPresencePublisher.clockMs = {
            if (!freezeClockForThrottleWindow) {
                now += 60_000L
            }
            now
        }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            val rawJson = map.getString(WearCompanionKeys.PAYLOAD_JSON)
            when (path) {
                WearDataLayerPaths.IM_UNREAD_DATA_PATH -> {
                    publishedIms.value = publishedIms.value + WearImUnreadSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.RADAR_NEARBY_DATA_PATH -> {
                    publishedRadar.value = publishedRadar.value + WearRadarSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.ROUTINES_STATE_DATA_PATH -> {
                    publishedRoutines.value = publishedRoutines.value + WearRoutinesSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.OFFERS_PENDING_DATA_PATH -> {
                    publishedOffers.value = publishedOffers.value + WearOffersSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH -> {
                    publishedOutfits.value = publishedOutfits.value + WearOutfitsSnapshot.fromJsonString(rawJson)
                }
            }
        }

        val peerId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val sessionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val lureId = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")
        val outfitFolderId = UUID.fromString("cccccccc-dddd-eeee-ffff-111111111111")
        val outfitsParentId = UUID.fromString("dddddddd-eeee-ffff-1111-222222222222")

        // Populate session state while DISCONNECTED so transitioning to CONNECTED emits
        // plaintext IM, radar, routines, offers, and outfits snapshots in a single deterministic step.
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Alice",
                    text = "Meet me at Ahern",
                    sessionId = sessionId,
                    outgoing = false,
                    timestampMs = 5_000L,
                    peerName = "Alice",
                ),
            ),
        )
        setSessionFlow(host.session, "_unreadImCounts", mapOf(sessionId to 2))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(NearbyAvatar(peerId, "Alice", 10, 10, 20, 6.0)),
        )
        setSessionFlow(
            host.session,
            "_offers",
            listOf(PendingOffer.Lure(id = lureId, fromName = "Alice", text = "Teleport to Secret Island")),
        )
        setSessionFlow(
            host.session,
            "_outfitsInventorySnapshot",
            OutfitsInventorySnapshot(
                activeBaseOutfitId = outfitFolderId,
                activeOutfitTitle = "Private Gala Gown",
                savedOutfitFolders = listOf(
                    InventoryFolder(
                        id = outfitFolderId,
                        parentId = outfitsParentId,
                        name = "Private Gala Gown",
                        typeDefault = 47,
                        version = 1,
                    ),
                ),
            ),
        )

        // Advance past all throttle intervals before transitioning to CONNECTED.
        now += 60_000L
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        runBlocking {
            publishedIms.awaitState(timeoutMs = 2_000L, what = "initial plaintext IM snapshot") { list ->
                list.lastOrNull()?.threads?.firstOrNull()?.peerName == "Alice"
            }
            publishedRadar.awaitState(timeoutMs = 2_000L, what = "initial plaintext radar snapshot") { list ->
                list.lastOrNull()?.avatars?.firstOrNull()?.displayName == "Alice"
            }
            publishedRoutines.awaitState(timeoutMs = 2_000L, what = "initial plaintext routines snapshot") { list ->
                list.lastOrNull()?.let { it.connected && it.routines.isNotEmpty() } == true
            }
            publishedOffers.awaitState(timeoutMs = 2_000L, what = "initial plaintext offers snapshot") { list ->
                list.lastOrNull()?.offers?.firstOrNull()?.fromName == "Alice"
            }
            publishedOutfits.awaitState(timeoutMs = 2_000L, what = "initial plaintext outfits snapshot") { list ->
                list.lastOrNull()?.activeOutfitTitle == "Private Gala Gown"
            }
        }

        // Freeze the clock once initial plaintext snapshots settle, then toggle Privacy Shield ON
        // within all throttle windows (+100ms): watch must receive empty lists immediately.
        freezeClockForThrottleWindow = true
        now += 100L
        host.setPrivacyShieldManualEnabled(true)

        runBlocking {
            publishedIms.awaitState(timeoutMs = 2_000L, what = "redacted IM snapshot under Privacy Shield") { list ->
                list.lastOrNull()?.let { it.connected && it.threads.isEmpty() } == true
            }
            publishedRadar.awaitState(timeoutMs = 2_000L, what = "redacted radar snapshot under Privacy Shield") { list ->
                list.lastOrNull()?.let { it.connected && it.avatars.isEmpty() && it.totalCount == 0 } == true
            }
            publishedRoutines.awaitState(timeoutMs = 2_000L, what = "redacted routines snapshot under Privacy Shield") { list ->
                list.lastOrNull()?.let {
                    it.connected && it.routines.isEmpty() && it.runState == WearRoutineRunState.IDLE
                } == true
            }
            publishedOffers.awaitState(timeoutMs = 2_000L, what = "redacted offers snapshot under Privacy Shield") { list ->
                list.lastOrNull()?.let { it.connected && it.offers.isEmpty() && it.totalCount == 0 } == true
            }
            publishedOutfits.awaitState(timeoutMs = 2_000L, what = "redacted outfits snapshot under Privacy Shield") { list ->
                list.lastOrNull()?.let {
                    it.connected && it.activeOutfitId == null && it.activeOutfitTitle == null && it.outfits.isEmpty()
                } == true
            }
        }

        // publishAllLatest must replay only the redacted snapshots while Privacy Shield is active.
        val imsBeforeReplay = publishedIms.value.size
        val radarBeforeReplay = publishedRadar.value.size
        val routinesBeforeReplay = publishedRoutines.value.size
        val offersBeforeReplay = publishedOffers.value.size
        val outfitsBeforeReplay = publishedOutfits.value.size
        now += 100L
        WearCompanionPublisher.publishAllLatest(app, forceImmediate = true)
        assertEquals(imsBeforeReplay + 1, publishedIms.value.size)
        assertEquals(radarBeforeReplay + 1, publishedRadar.value.size)
        assertEquals(routinesBeforeReplay + 1, publishedRoutines.value.size)
        assertEquals(offersBeforeReplay + 1, publishedOffers.value.size)
        assertEquals(outfitsBeforeReplay + 1, publishedOutfits.value.size)
        assertTrue(publishedIms.value.last().threads.isEmpty())
        assertTrue(publishedRadar.value.last().avatars.isEmpty())
        assertTrue(publishedRoutines.value.last().routines.isEmpty())
        assertTrue(publishedOffers.value.last().offers.isEmpty())
        assertTrue(publishedOutfits.value.last().outfits.isEmpty())
        assertEquals(null, publishedOutfits.value.last().activeOutfitTitle)

        // Turn Privacy Shield OFF and activate RLVa @shownames=n and @showloc=n within throttle window.
        now += 100L
        val objectId = UUID.fromString("99999999-8888-7777-6666-555555555555")
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(objectId, "Test Relay", "@shownames=n,showloc=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        host.setPrivacyShieldManualEnabled(false)

        runBlocking {
            publishedIms.awaitState(timeoutMs = 2_000L, what = "RLVa redacted IM snapshot") { list ->
                list.lastOrNull()?.threads?.firstOrNull()?.peerName == WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL
            }
            publishedRadar.awaitState(timeoutMs = 2_000L, what = "RLVa redacted radar snapshot") { list ->
                list.lastOrNull()?.avatars?.firstOrNull()?.displayName == WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL
            }
            publishedRoutines.awaitState(timeoutMs = 2_000L, what = "restored routines snapshot after Privacy Shield off") { list ->
                list.lastOrNull()?.let { it.connected && it.routines.isNotEmpty() } == true
            }
            publishedOffers.awaitState(timeoutMs = 2_000L, what = "RLVa redacted offers snapshot") { list ->
                val offer = list.lastOrNull()?.offers?.firstOrNull()
                offer?.fromName == WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL &&
                    offer.messagePreview.isEmpty()
            }
            publishedOutfits.awaitState(timeoutMs = 2_000L, what = "restored outfits snapshot after Privacy Shield off") { list ->
                list.lastOrNull()?.activeOutfitTitle == "Private Gala Gown" &&
                    list.lastOrNull()?.outfits?.singleOrNull()?.name == "Private Gala Gown"
            }
        }
    }

    @Test
    fun wearListenerBlocksHiddenRepliesAndOffersAndRepublishesRedactedOffers() {
        val host = app.host
        val restrictedPeer = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val exemptedPeer = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val rlvObjectId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val sentReplies = mutableListOf<Triple<UUID, String, String?>>()

        // 1. Privacy Shield blocks SendImReply.
        host.setPrivacyShieldManualEnabled(true)
        assertFalse(
            handleWearImReply(
                host = host,
                peerId = restrictedPeer.toString(),
                message = "Hello",
                peerName = "Alice",
                sendIm = { id, text, name -> sentReplies += Triple(id, text, name) },
            ),
        )
        assertTrue(sentReplies.isEmpty())

        // Verify LinkpointWearableListenerService.onMessageReceived also rejects SendImReply under Privacy Shield.
        ViewerService.isRunning = true
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val _ = SessionPresenceStore.publish(
            app,
            SessionPresenceSnapshot(connected = true, regionName = null, onlineFriendsCount = 1),
            forceImmediate = true,
        )
        val service = Robolectric.buildService(LinkpointWearableListenerService::class.java).create().get()
        val replyCommand = WearCommand.SendImReply(
            peerId = restrictedPeer.toString(),
            message = "Blocked under Privacy Shield",
            peerName = "Alice",
        )
        val (replyPath, replyPayload) = replyCommand.toPathAndPayload()
        service.onMessageReceived(
            object : MessageEvent {
                override fun getRequestId(): Int = 1
                override fun getPath(): String = replyPath
                override fun getData(): ByteArray = replyPayload
                override fun getSourceNodeId(): String = "watch-node-1"
            },
        )
        assertTrue(host.session.chat.value.isEmpty())

        // 2. Privacy Shield off + RLVa @sendim=n blocks restrictedPeer, allows exemptedPeer.
        host.setPrivacyShieldManualEnabled(false)
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@sendim=n,sendim:$exemptedPeer=add")

        assertFalse(
            handleWearImReply(
                host = host,
                peerId = restrictedPeer.toString(),
                message = "Blocked by RLVa",
                peerName = "Alice",
                sendIm = { id, text, name -> sentReplies += Triple(id, text, name) },
            ),
        )
        assertTrue(sentReplies.isEmpty())

        assertTrue(
            handleWearImReply(
                host = host,
                peerId = exemptedPeer.toString(),
                message = "Allowed by exception",
                peerName = "Bob",
                sendIm = { id, text, name -> sentReplies += Triple(id, text, name) },
            ),
        )
        assertEquals(1, sentReplies.size)
        assertEquals(exemptedPeer, sentReplies.single().first)

        // 3. RespondToOffer republishes remaining offers under RLVa; Shield forbids hidden offer actions.
        val publishedOffers = mutableListOf<WearOffersSnapshot>()
        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        WearPresencePublisher.clockMs = { 500_000L }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            if (path == WearDataLayerPaths.OFFERS_PENDING_DATA_PATH) {
                publishedOffers += WearOffersSnapshot.fromJsonString(map.getString(WearCompanionKeys.PAYLOAD_JSON))
            }
        }

        val offer1 = PendingOffer.Friend(
            id = UUID.fromString("44444444-4444-4444-4444-444444444444"),
            fromName = "Alice",
            text = "Add friend?",
        )
        val offer2 = PendingOffer.Lure(
            id = UUID.fromString("55555555-5555-5555-5555-555555555555"),
            fromName = "Bob",
            text = "Come to Secret Island",
        )
        setSessionFlow(host.session, "_offers", listOf(offer1, offer2))
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n,showloc=n")

        assertTrue(
            handleWearRespondToOffer(
                context = app,
                host = host,
                offerId = offer1.id.toString(),
                accept = false,
                respondAction = { answered, _ ->
                    setSessionFlow(host.session, "_offers", host.session.offers.value.filterNot { it.id == answered.id })
                },
            ),
        )
        assertTrue(publishedOffers.isNotEmpty())
        val rlvaRepublished = publishedOffers.last()
        assertEquals(1, rlvaRepublished.offers.size)
        assertEquals(WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL, rlvaRepublished.offers.single().fromName)
        assertEquals("", rlvaRepublished.offers.single().messagePreview)

        // Under Privacy Shield, stale watch actions must not accept/decline a hidden offer.
        host.setPrivacyShieldManualEnabled(true)
        val countBeforeShieldRespond = publishedOffers.size
        assertFalse(
            handleWearRespondToOffer(
                context = app,
                host = host,
                offerId = offer2.id.toString(),
                accept = false,
                respondAction = { answered, _ ->
                    setSessionFlow(host.session, "_offers", host.session.offers.value.filterNot { it.id == answered.id })
                },
            ),
        )
        assertTrue(publishedOffers.size > countBeforeShieldRespond)
        assertTrue(publishedOffers.last().connected)
        assertTrue(publishedOffers.last().offers.isEmpty())
        assertEquals(0, publishedOffers.last().totalCount)
        assertEquals(listOf(offer2), host.session.offers.value)

        host.setPrivacyShieldManualEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        assertFalse(
            handleWearRespondToOffer(
                context = app,
                host = host,
                offerId = offer2.id.toString(),
                accept = true,
                respondAction = { _, _ -> error("Disconnected stale offer must not execute") },
            ),
        )
        assertFalse(publishedOffers.last().connected)
    }

    @Test
    fun wearListenerBlocksQuickRoutinesAndSavedOutfitsUnderPrivacyShieldAndRepublishesRedacted() {
        val host = app.host
        val publishedRoutines = mutableListOf<WearRoutinesSnapshot>()
        val publishedOutfits = mutableListOf<WearOutfitsSnapshot>()
        val outfitFolderId = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
        val parentId = UUID.fromString("77777777-8888-9999-aaaa-bbbbbbbbbbbb")

        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        WearPresencePublisher.clockMs = { 600_000L }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            val rawJson = map.getString(WearCompanionKeys.PAYLOAD_JSON)
            when (path) {
                WearDataLayerPaths.ROUTINES_STATE_DATA_PATH -> {
                    publishedRoutines += WearRoutinesSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH -> {
                    publishedOutfits += WearOutfitsSnapshot.fromJsonString(rawJson)
                }
            }
        }

        ViewerService.isRunning = true
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_outfitsInventorySnapshot",
            OutfitsInventorySnapshot(
                activeBaseOutfitId = outfitFolderId,
                activeOutfitTitle = "Private Gala Gown",
                savedOutfitFolders = listOf(
                    InventoryFolder(
                        id = outfitFolderId,
                        parentId = parentId,
                        name = "Private Gala Gown",
                        typeDefault = 47,
                        version = 1,
                    ),
                ),
            ),
        )
        val _ = SessionPresenceStore.publish(
            app,
            SessionPresenceSnapshot(connected = true, regionName = null, onlineFriendsCount = 1),
            forceImmediate = true,
        )
        host.setPrivacyShieldManualEnabled(true)

        // Direct handler checks fail closed and force-publish redacted connected snapshots.
        var routineStarted = false
        val routineId = BuiltInRoutines.ALL.first().id
        assertFalse(
            handleWearRunQuickRoutine(
                context = app,
                host = host,
                routineId = routineId,
                startRoutine = {
                    routineStarted = true
                    true
                },
            ),
        )
        assertFalse(routineStarted)
        assertTrue(publishedRoutines.isNotEmpty())
        assertTrue(publishedRoutines.last().connected)
        assertTrue(publishedRoutines.last().routines.isEmpty())
        assertEquals(WearRoutineRunState.IDLE, publishedRoutines.last().runState)

        var outfitTriggered = false
        assertFalse(
            handleWearSavedOutfit(
                context = app,
                host = host,
                folderId = outfitFolderId.toString(),
                replace = true,
                onTriggerWearOutfit = { _, _ -> outfitTriggered = true },
            ),
        )
        assertFalse(outfitTriggered)
        assertTrue(publishedOutfits.isNotEmpty())
        assertTrue(publishedOutfits.last().connected)
        assertEquals(null, publishedOutfits.last().activeOutfitTitle)
        assertTrue(publishedOutfits.last().outfits.isEmpty())

        // Verify LinkpointWearableListenerService.onMessageReceived rejects RunQuickRoutine and WearSavedOutfit.
        val routinesCountBeforeMsg = publishedRoutines.size
        val outfitsCountBeforeMsg = publishedOutfits.size
        val service = Robolectric.buildService(LinkpointWearableListenerService::class.java).create().get()
        val (runRoutinePath, runRoutinePayload) = WearCommand.RunQuickRoutine(routineId).toPathAndPayload()
        service.onMessageReceived(
            object : MessageEvent {
                override fun getRequestId(): Int = 10
                override fun getPath(): String = runRoutinePath
                override fun getData(): ByteArray = runRoutinePayload
                override fun getSourceNodeId(): String = "watch-node-1"
            },
        )
        assertTrue(publishedRoutines.size > routinesCountBeforeMsg)
        assertTrue(publishedRoutines.last().connected && publishedRoutines.last().routines.isEmpty())

        val (wearOutfitPath, wearOutfitPayload) = WearCommand.WearSavedOutfit(
            folderId = outfitFolderId.toString(),
            replace = true,
        ).toPathAndPayload()
        service.onMessageReceived(
            object : MessageEvent {
                override fun getRequestId(): Int = 11
                override fun getPath(): String = wearOutfitPath
                override fun getData(): ByteArray = wearOutfitPayload
                override fun getSourceNodeId(): String = "watch-node-1"
            },
        )
        assertTrue(publishedOutfits.size > outfitsCountBeforeMsg)
        assertTrue(publishedOutfits.last().connected && publishedOutfits.last().outfits.isEmpty())

        // Disconnected stale commands also fail closed and publish disconnected EMPTY snapshots.
        host.setPrivacyShieldManualEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        assertFalse(
            handleWearRunQuickRoutine(
                context = app,
                host = host,
                routineId = routineId,
                startRoutine = { error("Disconnected stale routine must not start") },
            ),
        )
        assertFalse(publishedRoutines.last().connected)
        assertFalse(
            handleWearSavedOutfit(
                context = app,
                host = host,
                folderId = outfitFolderId.toString(),
                replace = true,
                onTriggerWearOutfit = { _, _ -> error("Disconnected stale outfit must not wear") },
            ),
        )
        assertFalse(publishedOutfits.last().connected)
    }

    @Test
    fun disconnectedWatchSkipsCompanionPublishingAndReconnectProbeAndRequestSyncDeliverFreshPrivacyCompliantPayloads() {
        val host = app.host
        val publishedIms = MutableStateFlow<List<WearImUnreadSnapshot>>(emptyList())
        val publishedRadar = MutableStateFlow<List<WearRadarSnapshot>>(emptyList())
        val publishedRoutines = MutableStateFlow<List<WearRoutinesSnapshot>>(emptyList())
        val publishedOutfits = MutableStateFlow<List<WearOutfitsSnapshot>>(emptyList())
        var now = 1_200_000L
        var pendingProbeCallback: ((Boolean) -> Unit)? = null

        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        host.registerWearCompanionSnapshotProviders()
        WearPresencePublisher.clockMs = {
            now += 60_000L
            now
        }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
            pendingProbeCallback = onResult
        }
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            val rawJson = map.getString(WearCompanionKeys.PAYLOAD_JSON)
            when (path) {
                WearDataLayerPaths.IM_UNREAD_DATA_PATH -> {
                    publishedIms.value = publishedIms.value + WearImUnreadSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.RADAR_NEARBY_DATA_PATH -> {
                    publishedRadar.value = publishedRadar.value + WearRadarSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.ROUTINES_STATE_DATA_PATH -> {
                    publishedRoutines.value = publishedRoutines.value + WearRoutinesSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH -> {
                    publishedOutfits.value = publishedOutfits.value + WearOutfitsSnapshot.fromJsonString(rawJson)
                }
            }
        }

        val peerId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val sessionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val objectId = UUID.fromString("99999999-8888-7777-6666-555555555555")
        val outfitFolderId = UUID.fromString("12121212-3434-5656-7878-909090909090")
        val outfitsParentId = UUID.fromString("21212121-4343-6565-8787-090909090909")

        // While watchConnected is false, session chat, nearby, and outfit updates must not publish companion snapshots.
        assertFalse(WearPresencePublisher.watchConnected.value)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 10L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Alice",
                    text = "Secret message",
                    sessionId = sessionId,
                    outgoing = false,
                    timestampMs = 5_000L,
                    peerName = "Alice",
                ),
            ),
        )
        setSessionFlow(host.session, "_unreadImCounts", mapOf(sessionId to 1))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(NearbyAvatar(peerId, "Alice", 10, 10, 20, 4.0)),
        )
        setSessionFlow(
            host.session,
            "_outfitsInventorySnapshot",
            OutfitsInventorySnapshot(
                activeBaseOutfitId = outfitFolderId,
                activeOutfitTitle = "Private Gala Gown",
                savedOutfitFolders = listOf(
                    InventoryFolder(
                        id = outfitFolderId,
                        parentId = outfitsParentId,
                        name = "Private Gala Gown",
                        typeDefault = 47,
                        version = 1,
                    ),
                ),
            ),
        )
        // Enable RLVa @shownames=n while watch is still disconnected.
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(objectId, "Test Relay", "@shownames=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())

        runBlocking {
            kotlinx.coroutines.delay(100L)
        }
        assertTrue("No IM snapshots should publish while watch is disconnected", publishedIms.value.isEmpty())
        assertTrue("No radar snapshots should publish while watch is disconnected", publishedRadar.value.isEmpty())

        // Positive node probe marks watch connected and immediately pushes fresh RLVa-redacted snapshots.
        val probeCallback = pendingProbeCallback
        if (probeCallback != null) {
            probeCallback.invoke(true)
        } else {
            WearPresencePublisher.markWatchConnected(app, forceSync = true)
        }
        assertTrue(WearPresencePublisher.watchConnected.value)
        assertTrue(publishedIms.value.isNotEmpty())
        assertTrue(publishedRadar.value.isNotEmpty())
        assertEquals(
            WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL,
            publishedIms.value.last().threads.single().peerName,
        )
        assertEquals(
            WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL,
            publishedRadar.value.last().avatars.single().displayName,
        )

        // Disconnect watch, toggle Privacy Shield ON while disconnected, then send RequestSync:
        // watch must immediately receive empty (Privacy Shield redacted) snapshots.
        WearPresencePublisher.markWatchDisconnected()
        assertFalse(WearPresencePublisher.watchConnected.value)
        host.setPrivacyShieldManualEnabled(true)

        val imsBeforeSync = publishedIms.value.size
        val radarBeforeSync = publishedRadar.value.size
        val routinesBeforeSync = publishedRoutines.value.size
        val outfitsBeforeSync = publishedOutfits.value.size
        val result = WearCommandCoordinator.execute(
            context = app,
            command = WearCommand.RequestSync,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
        )
        assertTrue(result.executed)
        assertTrue(WearPresencePublisher.watchConnected.value)
        assertTrue(publishedIms.value.size > imsBeforeSync)
        assertTrue(publishedRadar.value.size > radarBeforeSync)
        assertTrue(publishedRoutines.value.size > routinesBeforeSync)
        assertTrue(publishedOutfits.value.size > outfitsBeforeSync)
        assertTrue(publishedIms.value.last().connected && publishedIms.value.last().threads.isEmpty())
        assertTrue(publishedRadar.value.last().connected && publishedRadar.value.last().avatars.isEmpty())
        assertTrue(
            publishedRoutines.value.last().connected &&
                publishedRoutines.value.last().routines.isEmpty() &&
                publishedRoutines.value.last().runState == WearRoutineRunState.IDLE,
        )
        assertTrue(
            publishedOutfits.value.last().connected &&
                publishedOutfits.value.last().outfits.isEmpty() &&
                publishedOutfits.value.last().activeOutfitTitle == null,
        )
    }

    @Test
    fun rlvaShownamesAndShowlocRedactRadarIdsDistancesImPreviewsOffersAndRouteOpaqueRepliesSafely() {
        val host = app.host
        val publishedIms = MutableStateFlow<List<WearImUnreadSnapshot>>(emptyList())
        val publishedRadar = MutableStateFlow<List<WearRadarSnapshot>>(emptyList())
        val publishedOffers = MutableStateFlow<List<WearOffersSnapshot>>(emptyList())
        var now = 2_000_000L

        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        WearPresencePublisher.clockMs = {
            now += 60_000L
            now
        }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            val rawJson = map.getString(WearCompanionKeys.PAYLOAD_JSON)
            when (path) {
                WearDataLayerPaths.IM_UNREAD_DATA_PATH -> {
                    publishedIms.value = publishedIms.value + WearImUnreadSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.RADAR_NEARBY_DATA_PATH -> {
                    publishedRadar.value = publishedRadar.value + WearRadarSnapshot.fromJsonString(rawJson)
                }

                WearDataLayerPaths.OFFERS_PENDING_DATA_PATH -> {
                    publishedOffers.value = publishedOffers.value + WearOffersSnapshot.fromJsonString(rawJson)
                }
            }
        }

        val peer1 = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val peer2 = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val sessionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val friendOfferId = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")
        val callingCardOfferId = UUID.fromString("cccccccc-dddd-eeee-ffff-111111111111")
        val rlvObjectId = UUID.fromString("99999999-8888-7777-6666-555555555555")

        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "SecretRegion", access = 13, handle = 123456L),
        )
        setSessionFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 7,
                name = "HiddenGarden",
                description = "",
                areaSqm = 512,
                ownerId = null,
                maxPrims = 100,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 101L,
                    kind = ChatKind.IM,
                    fromId = peer1,
                    fromName = "Alice",
                    text = "Meet at SecretRegion / HiddenGarden secondlife://SecretRegion/128/128/25",
                    sessionId = sessionId,
                    outgoing = false,
                    timestampMs = 9_000L,
                    peerName = "Alice",
                ),
            ),
        )
        setSessionFlow(host.session, "_unreadImCounts", mapOf(sessionId to 1))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(peer1, "Alice", 10, 10, 20, 4.2),
                NearbyAvatar(peer2, "Bob", 14, 14, 20, 12.8),
            ),
        )
        setSessionFlow(
            host.session,
            "_offers",
            listOf(
                PendingOffer.Friend(id = friendOfferId, fromName = "Alice", text = "Add me from SecretRegion"),
                PendingOffer.CallingCard(id = callingCardOfferId, fromName = "Bob", text = "Card from HiddenGarden", fromId = peer2),
            ),
        )
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n,showloc=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        runBlocking {
            publishedIms.awaitState(timeoutMs = 2_000L, what = "RLVa redacted IM snapshot with opaque peerId") { list ->
                val thread = list.lastOrNull()?.threads?.singleOrNull()
                thread != null && WearOpaquePeerToken.isValidToken(thread.peerId)
            }
            publishedRadar.awaitState(timeoutMs = 2_000L, what = "RLVa redacted radar snapshot") { list ->
                val avatars = list.lastOrNull()?.avatars.orEmpty()
                avatars.size == 2 && avatars.all { it.distanceMeters == null }
            }
            publishedOffers.awaitState(timeoutMs = 2_000L, what = "RLVa redacted non-lure offers") { list ->
                val offers = list.lastOrNull()?.offers.orEmpty()
                offers.size == 2 && offers.all { it.messagePreview.isEmpty() }
            }
        }

        val redactedIm = publishedIms.value.last().threads.single()
        assertEquals(WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL, redactedIm.peerName)
        assertTrue(WearOpaquePeerToken.isValidToken(redactedIm.peerId))
        assertFalse(publishedIms.value.last().toJsonString().contains(peer1.toString()))
        assertFalse(redactedIm.lastMessagePreview.contains("SecretRegion"))
        assertFalse(redactedIm.lastMessagePreview.contains("HiddenGarden"))
        assertFalse(redactedIm.lastMessagePreview.contains("secondlife://"))

        val redactedRadar = publishedRadar.value.last()
        assertEquals(2, redactedRadar.avatars.size)
        assertEquals(2, redactedRadar.avatars.map { it.id }.toSet().size)
        assertTrue(redactedRadar.avatars.all { it.distanceMeters == null })
        assertFalse(redactedRadar.toJsonString().contains(peer1.toString()))
        assertFalse(redactedRadar.toJsonString().contains(peer2.toString()))

        // Valid opaque token routes reply to the real peer UUID on the phone.
        val sentReplies = mutableListOf<Triple<UUID, String, String?>>()
        assertTrue(
            handleWearImReply(
                host = host,
                peerId = redactedIm.peerId,
                message = "On my way",
                peerName = redactedIm.peerName,
                sendIm = { id, text, name -> sentReplies += Triple(id, text, name) },
            ),
        )
        assertEquals(1, sentReplies.size)
        assertEquals(peer1, sentReplies.single().first)

        // Toggling @shownames=y invalidates the opaque token so stale replies fail closed.
        val staleToken = redactedIm.peerId
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=y")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        assertFalse(
            handleWearImReply(
                host = host,
                peerId = staleToken,
                message = "Stale after privacy toggle",
                peerName = "Resident",
                sendIm = { id, text, name -> sentReplies += Triple(id, text, name) },
            ),
        )
        assertEquals(1, sentReplies.size)

        // Re-enabling @shownames=n mints a fresh token; the old token must still fail closed.
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        runBlocking {
            publishedIms.awaitState(timeoutMs = 2_000L, what = "fresh opaque token after re-enabling shownames") { list ->
                val thread = list.lastOrNull()?.threads?.singleOrNull()
                thread != null && WearOpaquePeerToken.isValidToken(thread.peerId) && thread.peerId != staleToken
            }
        }
        val freshToken = publishedIms.value.last().threads.single().peerId
        assertFalse(
            handleWearImReply(
                host = host,
                peerId = staleToken,
                message = "Old token must remain invalid",
                peerName = "Resident",
                sendIm = { id, text, name -> sentReplies += Triple(id, text, name) },
            ),
        )
        assertEquals(1, sentReplies.size)

        // Disconnecting and reconnecting invalidates freshToken so stale tokens fail closed.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        assertFalse(
            handleWearImReply(
                host = host,
                peerId = freshToken,
                message = "Stale after reconnect",
                peerName = "Resident",
                sendIm = { id, text, name -> sentReplies += Triple(id, text, name) },
            ),
        )
        assertEquals(1, sentReplies.size)
    }

    @Test
    fun rlvaShownamesAndShowlocRedactPushedAndPulledLocalChatSnapshots() {
        val host = app.host
        val publishedLocalChat = MutableStateFlow<List<WearLocalChatSnapshot>>(emptyList())
        var now = 3_000_000L

        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        host.registerWearCompanionSnapshotProviders()
        WearPresencePublisher.clockMs = {
            now += 60_000L
            now
        }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            val rawJson = map.getString(WearCompanionKeys.PAYLOAD_JSON)
            if (path == WearDataLayerPaths.LOCAL_CHAT_DATA_PATH) {
                publishedLocalChat.value = publishedLocalChat.value + WearLocalChatSnapshot.fromJsonString(rawJson)
            }
        }

        val senderId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val rlvObjectId = UUID.fromString("99999999-8888-7777-6666-555555555555")

        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "SecretRegion", access = 13, handle = 123456L),
        )
        setSessionFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 7,
                name = "HiddenGarden",
                description = "",
                areaSqm = 512,
                ownerId = null,
                maxPrims = 100,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 201L,
                    kind = ChatKind.LOCAL,
                    fromId = senderId,
                    fromName = "Alice",
                    text = "Meet at SecretRegion / HiddenGarden secondlife://SecretRegion/128/128/25 http://maps.secondlife.com/secondlife/SecretRegion/64/64/22",
                    outgoing = false,
                    timestampMs = 9_500L,
                    chatType = 1,
                ),
            ),
        )
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n,showloc=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        runBlocking {
            publishedLocalChat.awaitState(timeoutMs = 2_000L, what = "RLVa redacted local chat snapshot") { list ->
                val msg = list.lastOrNull()?.messages?.singleOrNull()
                msg != null &&
                    msg.senderName == WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL &&
                    msg.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION) &&
                    !msg.text.contains("SecretRegion", ignoreCase = true) &&
                    !msg.text.contains("HiddenGarden", ignoreCase = true) &&
                    !msg.text.contains("secondlife://", ignoreCase = true) &&
                    !msg.text.contains("maps.secondlife.com", ignoreCase = true)
            }
        }

        val pushedLocalMsg = publishedLocalChat.value.last().messages.single()
        assertEquals(WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL, pushedLocalMsg.senderName)
        assertTrue(pushedLocalMsg.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
        assertFalse(pushedLocalMsg.text.contains("SecretRegion", ignoreCase = true))
        assertFalse(pushedLocalMsg.text.contains("HiddenGarden", ignoreCase = true))
        assertFalse(pushedLocalMsg.text.contains("secondlife://", ignoreCase = true))
        assertFalse(pushedLocalMsg.text.contains("maps.secondlife.com", ignoreCase = true))

        // Pull-on-demand localChatProvider and publishAllLatest must also redact sender names and location details.
        val pulledLocalChat = WearCompanionPublisher.localChatProvider?.invoke(app)
        assertTrue(pulledLocalChat != null && pulledLocalChat.connected)
        val pulledLocalMsg = pulledLocalChat!!.messages.single()
        assertEquals(WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL, pulledLocalMsg.senderName)
        assertTrue(pulledLocalMsg.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
        assertFalse(pulledLocalMsg.text.contains("SecretRegion", ignoreCase = true))
        assertFalse(pulledLocalMsg.text.contains("HiddenGarden", ignoreCase = true))
        assertFalse(pulledLocalMsg.text.contains("secondlife://", ignoreCase = true))
        assertFalse(pulledLocalMsg.text.contains("maps.secondlife.com", ignoreCase = true))

        val countBeforeReplay = publishedLocalChat.value.size
        WearCompanionPublisher.publishAllLatest(app, forceImmediate = true)
        assertEquals(countBeforeReplay + 1, publishedLocalChat.value.size)
        val replayedLocalMsg = publishedLocalChat.value.last().messages.single()
        assertEquals(WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL, replayedLocalMsg.senderName)
        assertTrue(replayedLocalMsg.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
        assertFalse(replayedLocalMsg.text.contains("SecretRegion", ignoreCase = true))
        assertFalse(replayedLocalMsg.text.contains("HiddenGarden", ignoreCase = true))
        assertFalse(replayedLocalMsg.text.contains("secondlife://", ignoreCase = true))
        assertFalse(replayedLocalMsg.text.contains("maps.secondlife.com", ignoreCase = true))
    }
}

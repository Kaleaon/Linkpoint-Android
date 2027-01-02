package app.linkpoint.wear

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.text.BidiFormatter
import androidx.test.core.app.ApplicationProvider
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearColorVisionMode
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearCompanionKeys
import app.linkpoint.core.wear.WearGestureItem
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatMessage
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearNearbyAvatar
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearQuickRoutineItem
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import app.linkpoint.wear.complication.buildComplicationTapIntent
import app.linkpoint.wear.complication.buildLinkpointComplicationData
import app.linkpoint.wear.complication.resolveComplicationIconRes
import app.linkpoint.wear.complication.resolveComplicationRoute
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearPresenceDataMapCodec
import app.linkpoint.wear.data.WearPresenceStore
import app.linkpoint.wear.tile.ACTION_CAPTURE_SNAPSHOT
import app.linkpoint.wear.tile.ACTION_OPEN_COMPANION
import app.linkpoint.wear.tile.ACTION_REQUEST_SYNC
import app.linkpoint.wear.tile.ACTION_TOGGLE_AWAY
import app.linkpoint.wear.tile.ACTION_TOGGLE_VOICE_MUTE
import app.linkpoint.wear.tile.LinkpointTileService
import app.linkpoint.wear.tile.TILE_ICON_AWAY_ID
import app.linkpoint.wear.tile.TILE_ICON_CAMERA_ID
import app.linkpoint.wear.tile.TILE_ICON_SYNC_ID
import app.linkpoint.wear.tile.TILE_ICON_VOICE_ID
import app.linkpoint.wear.tile.TILE_RESOURCES_VERSION
import app.linkpoint.wear.tile.buildLinkpointTileLayout
import app.linkpoint.wear.tile.buildLinkpointTileResources
import app.linkpoint.wear.tile.handleLinkpointTileRequest
import app.linkpoint.wear.tile.mapWearTileModel
import app.linkpoint.wear.tile.resolveTileCommand
import app.linkpoint.wear.ui.WEAR_LAYOUT_PACK_LCARS
import app.linkpoint.wear.ui.WEAR_LAYOUT_PACK_SWEEP_ALIAS
import app.linkpoint.wear.ui.WearDestination
import app.linkpoint.wear.ui.WearMainActivity
import app.linkpoint.wear.ui.WearSnapshotFreshnessTier
import app.linkpoint.wear.ui.WearSpacingTokens
import app.linkpoint.wear.ui.WearStatusPalette
import app.linkpoint.wear.ui.isolateWearDynamicName
import com.google.android.gms.wearable.DataMap
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
class WearTileAndComplicationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WearPresenceStore.resetForTesting()
        WearCommandSender.resetForTesting()
    }

    @After
    fun tearDown() {
        WearPresenceStore.resetForTesting()
        WearCommandSender.resetForTesting()
    }

    @Test
    fun `wear DataMap codec round-trips presence snapshot`() {
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 8,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.AWAY,
            updatedAtMs = 123_456L,
        )

        val decoded = WearPresenceDataMapCodec.fromDataMap(toTestDataMap(snapshot))
        assertEquals(snapshot, decoded)
    }

    @Test
    fun `store persists snapshot and dispatches tile and complication refreshes on change`() {
        var tileRefreshes = 0
        var complicationRefreshes = 0
        WearPresenceStore.tileUpdateDispatcher = { tileRefreshes++ }
        WearPresenceStore.complicationUpdateDispatcher = { complicationRefreshes++ }

        val connected = WearPresenceSnapshot(
            connected = true,
            regionName = "Morris",
            onlineFriendsCount = 4,
            unreadImCount = 1,
        )
        WearPresenceStore.update(context, connected)
        assertEquals(1, tileRefreshes)
        assertEquals(1, complicationRefreshes)
        assertEquals(connected, WearPresenceStore.read(context))

        // Duplicate update does not trigger redundant refreshes.
        WearPresenceStore.update(context, connected)
        assertEquals(1, tileRefreshes)
        assertEquals(1, complicationRefreshes)
    }

    @Test
    fun `cold-process offline update hydrates persisted connected state and dispatches refreshes`() {
        // Persist a connected snapshot before simulated process death.
        val connected = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 2,
        )
        WearPresenceStore.tileUpdateDispatcher = {}
        WearPresenceStore.complicationUpdateDispatcher = {}
        WearPresenceStore.update(context, connected)

        // Simulate cold process restart (in-memory state reset, SharedPreferences retained).
        WearPresenceStore.resetForTesting()
        var tileRefreshes = 0
        var complicationRefreshes = 0
        WearPresenceStore.tileUpdateDispatcher = { tileRefreshes++ }
        WearPresenceStore.complicationUpdateDispatcher = { complicationRefreshes++ }

        // Incoming DataEvent.TYPE_DELETED -> WearPresenceSnapshot.OFFLINE must hydrate before diffing
        // and still refresh Tile and Complication to clear stale connected state.
        WearPresenceStore.update(context, WearPresenceSnapshot.OFFLINE)
        assertEquals(1, tileRefreshes)
        assertEquals(1, complicationRefreshes)
        assertEquals(WearPresenceSnapshot.OFFLINE, WearPresenceStore.read(context))

        // Subsequent duplicate OFFLINE update should not trigger redundant refreshes.
        WearPresenceStore.update(context, WearPresenceSnapshot.OFFLINE)
        assertEquals(1, tileRefreshes)
        assertEquals(1, complicationRefreshes)
    }

    @Test
    fun `tile model and layout build cleanly for connected, disconnected, and muted states on round and square viewports`() {
        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()
        val squareParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(210)
            .setScreenHeightDp(210)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_RECT)
            .build()

        val states = listOf(
            WearPresenceSnapshot.OFFLINE,
            WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 6,
                unreadImCount = 0,
                voiceActive = true,
                voiceMuted = false,
                presenceStatus = PresenceStatus.ONLINE,
            ),
            WearPresenceSnapshot(
                connected = true,
                regionName = "Sandboxes",
                onlineFriendsCount = 2,
                unreadImCount = 3,
                voiceActive = true,
                voiceMuted = true,
                presenceStatus = PresenceStatus.AWAY,
            ),
        )

        for (snapshot in states) {
            val model = mapWearTileModel(snapshot)
            assertNotNull(buildLinkpointTileLayout(context, model, roundParams))
            assertNotNull(buildLinkpointTileLayout(context, model, squareParams))
        }

        val mutedModel = mapWearTileModel(states[2])
        assertTrue(mutedModel.connected)
        assertTrue(mutedModel.voiceMuted)
        assertTrue(mutedModel.isAway)
        assertEquals(R.string.wear_voice_muted, mutedModel.voiceActionLabelRes)
        assertEquals(R.string.wear_action_online, mutedModel.awayActionLabelRes)

        assertEquals(WearCommand.ToggleVoiceMute, resolveTileCommand(ACTION_TOGGLE_VOICE_MUTE))
        assertEquals(WearCommand.ToggleAway, resolveTileCommand(ACTION_TOGGLE_AWAY))
        assertEquals(WearCommand.RequestSync, resolveTileCommand(ACTION_REQUEST_SYNC))
        assertNull(resolveTileCommand("unknown"))
    }

    @Test
    fun `complication exposes unread IMs, online friends, and offline fallback across supported types`() {
        val now = Instant.ofEpochSecond(1_700_000_000L)

        // Disconnected -> offline fallback
        val offlineShort = buildLinkpointComplicationData(
            context,
            ComplicationType.SHORT_TEXT,
            WearPresenceSnapshot.OFFLINE,
        ) as ShortTextComplicationData
        assertEquals("Off", offlineShort.text.getTextAt(context.resources, now).toString())

        // Connected with 0 unread IMs -> online friends count
        val friendsSnapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 7,
            unreadImCount = 0,
        )
        val friendsShort = buildLinkpointComplicationData(
            context,
            ComplicationType.SHORT_TEXT,
            friendsSnapshot,
        ) as ShortTextComplicationData
        assertEquals("7", friendsShort.text.getTextAt(context.resources, now).toString())

        val friendsLong = buildLinkpointComplicationData(
            context,
            ComplicationType.LONG_TEXT,
            friendsSnapshot,
        ) as LongTextComplicationData
        assertEquals("7 friends online", friendsLong.text.getTextAt(context.resources, now).toString())

        // Connected with unread IMs -> unread IM count takes priority
        val unreadSingleShort = buildLinkpointComplicationData(
            context,
            ComplicationType.SHORT_TEXT,
            friendsSnapshot.copy(unreadImCount = 1),
        ) as ShortTextComplicationData
        assertEquals("1 IM", unreadSingleShort.text.getTextAt(context.resources, now).toString())

        val unreadSnapshot = friendsSnapshot.copy(unreadImCount = 4)
        val unreadShort = buildLinkpointComplicationData(
            context,
            ComplicationType.SHORT_TEXT,
            unreadSnapshot,
        ) as ShortTextComplicationData
        assertEquals("4 IMs", unreadShort.text.getTextAt(context.resources, now).toString())

        val unreadRanged = buildLinkpointComplicationData(
            context,
            ComplicationType.RANGED_VALUE,
            unreadSnapshot,
        ) as RangedValueComplicationData
        assertEquals(4f, unreadRanged.value, 0.01f)

        // Unsupported complication type returns null cleanly
        assertNull(buildLinkpointComplicationData(context, ComplicationType.PHOTO_IMAGE, unreadSnapshot))
        assertFalse(WearPresenceSnapshot.OFFLINE.connected)
    }

    @Test
    fun `disabled voice tile chip omits ACTION_TOGGLE_VOICE_MUTE while active voice chip binds it`() {
        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()

        val inactiveVoiceSnapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            voiceActive = false,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
        val inactiveLayout = buildLinkpointTileLayout(context, mapWearTileModel(inactiveVoiceSnapshot), roundParams)
        val inactiveClickables = collectClickableIds(inactiveLayout)
        assertFalse(
            "Disabled voice chip must not bind ACTION_TOGGLE_VOICE_MUTE, got $inactiveClickables",
            ACTION_TOGGLE_VOICE_MUTE in inactiveClickables,
        )
        assertTrue(
            "Away chip must remain clickable when voice is inactive, got $inactiveClickables",
            ACTION_TOGGLE_AWAY in inactiveClickables,
        )

        val activeVoiceSnapshot = inactiveVoiceSnapshot.copy(voiceActive = true, voiceMuted = false)
        val activeLayout = buildLinkpointTileLayout(context, mapWearTileModel(activeVoiceSnapshot), roundParams)
        val activeClickables = collectClickableIds(activeLayout)
        assertTrue(
            "Active voice chip must bind ACTION_TOGGLE_VOICE_MUTE, got $activeClickables",
            ACTION_TOGGLE_VOICE_MUTE in activeClickables,
        )
        assertTrue(ACTION_TOGGLE_AWAY in activeClickables)
    }

    @Test
    fun `onTileRequest surfaces failure and sent feedback for tile command taps`() {
        WearPresenceStore.tileUpdateDispatcher = {}
        WearPresenceStore.complicationUpdateDispatcher = {}
        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 4,
                voiceActive = true,
                voiceMuted = false,
                presenceStatus = PresenceStatus.ONLINE,
            ),
        )

        val deviceConfig = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()

        WearCommandSender.dispatcher = { _, _, onResult ->
            onResult(WearCommandResult.NoConnectedPhone)
        }
        val noPhoneTile = handleLinkpointTileRequest(context, ACTION_TOGGLE_AWAY, deviceConfig)
            .get(5, TimeUnit.SECONDS)
        val noPhoneTexts = collectTexts(noPhoneTile.tileTimeline!!.timelineEntries.first().layout!!.root!!)
        assertTrue(
            "Expected 'No phone connected' in tile texts, got $noPhoneTexts",
            noPhoneTexts.contains("No phone connected"),
        )

        WearCommandSender.dispatcher = { _, _, onResult ->
            onResult(WearCommandResult.Failed())
        }
        val failedTile = handleLinkpointTileRequest(context, ACTION_TOGGLE_AWAY, deviceConfig)
            .get(5, TimeUnit.SECONDS)
        val failedTexts = collectTexts(failedTile.tileTimeline!!.timelineEntries.first().layout!!.root!!)
        assertTrue(
            "Expected 'Command failed' in tile texts, got $failedTexts",
            failedTexts.contains("Command failed"),
        )

        WearCommandSender.dispatcher = { _, _, onResult ->
            onResult(WearCommandResult.Sent)
        }
        val sentTile = handleLinkpointTileRequest(context, ACTION_TOGGLE_AWAY, deviceConfig)
            .get(5, TimeUnit.SECONDS)
        val sentTexts = collectTexts(sentTile.tileTimeline!!.timelineEntries.first().layout!!.root!!)
        assertTrue(
            "Expected 'Sent to phone' in tile texts, got $sentTexts",
            sentTexts.contains("Sent to phone"),
        )
    }

    @Test
    fun `wear DataMap codec and store persist multi-path companion snapshots`() {
        val imSnapshot = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice",
                    lastMessagePreview = "Hi from SL!",
                    unreadCount = 2,
                    timestampMs = 1_000L,
                ),
            ),
            updatedAtMs = 2_000L,
        )
        val radarSnapshot = WearRadarSnapshot(
            connected = true,
            avatars = listOf(
                WearNearbyAvatar(id = "a1", displayName = "Alice", distanceMeters = 5.5),
            ),
            totalCount = 1,
            updatedAtMs = 3_000L,
        )
        val routinesSnapshot = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(
                WearQuickRoutineItem(id = "r1", name = "Arrive Home", summary = "2 steps"),
            ),
            runState = WearRoutineRunState.RUNNING,
            activeRoutineId = "r1",
            activeRoutineName = "Arrive Home",
            stepIndex = 1,
            totalSteps = 2,
            statusMessage = "Running",
            updatedAtMs = 4_000L,
        )
        val cameraSnapshot = WearCameraStatusSnapshot(
            state = WearCameraCaptureState.SAVED,
            fileName = "Linkpoint_01.jpg",
            updatedAtMs = 5_000L,
        )

        assertEquals(imSnapshot, WearPresenceDataMapCodec.unreadImsFromDataMap(toTestDataMap(imSnapshot)))
        assertEquals(radarSnapshot, WearPresenceDataMapCodec.radarFromDataMap(toTestDataMap(radarSnapshot)))
        assertEquals(routinesSnapshot, WearPresenceDataMapCodec.routinesFromDataMap(toTestDataMap(routinesSnapshot)))
        assertEquals(cameraSnapshot, WearPresenceDataMapCodec.cameraStatusFromDataMap(toTestDataMap(cameraSnapshot)))

        WearPresenceStore.updateUnreadIms(context, imSnapshot)
        WearPresenceStore.updateNearbyRadar(context, radarSnapshot)
        WearPresenceStore.updateRoutines(context, routinesSnapshot)
        WearPresenceStore.updateCameraStatus(context, cameraSnapshot)

        // Simulate cold process restart and verify hydration from SharedPreferences.
        WearPresenceStore.resetForTesting()
        val _ = WearPresenceStore.read(context)
        assertEquals(imSnapshot, WearPresenceStore.unreadIms.value)
        assertEquals(radarSnapshot, WearPresenceStore.nearbyRadar.value)
        assertEquals(routinesSnapshot, WearPresenceStore.routines.value)
        assertEquals(cameraSnapshot, WearPresenceStore.cameraStatus.value)
    }

    @Test
    fun `connected tile exposes shutter action and open-companion launch action`() {
        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()

        val connected = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
        val layout = buildLinkpointTileLayout(context, mapWearTileModel(connected), roundParams)
        val clickables = collectClickableIds(layout)
        assertTrue(ACTION_CAPTURE_SNAPSHOT in clickables)
        assertTrue(ACTION_OPEN_COMPANION in clickables)
        assertEquals(WearCommand.CaptureSnapshot(countdownSeconds = 0), resolveTileCommand(ACTION_CAPTURE_SNAPSHOT))

        val dispatched = mutableListOf<WearCommand>()
        WearCommandSender.dispatcher = { _, command, onResult ->
            dispatched += command
            onResult(WearCommandResult.Sent)
        }
        val tile = handleLinkpointTileRequest(context, ACTION_CAPTURE_SNAPSHOT, roundParams)
            .get(5, TimeUnit.SECONDS)
        assertNotNull(tile)
        assertEquals(listOf<WearCommand>(WearCommand.CaptureSnapshot(countdownSeconds = 0)), dispatched)
    }

    @Test
    fun `tile and complication isolate dynamic region and avatar names with BidiFormatter in Arabic while preserving LTR`() {
        val enUs = Locale.US
        val ar = Locale.forLanguageTag("ar")

        // LTR English leaves Latin region and avatar names untouched
        assertEquals("Ahern", isolateWearDynamicName("Ahern", enUs))
        assertEquals("Alice Resident", isolateWearDynamicName("Alice Resident", enUs))
        assertEquals("", isolateWearDynamicName("", ar))

        // Arabic RTL wraps Latin/mixed-script names with BidiFormatter directional isolation
        val expectedRegionAr = BidiFormatter.getInstance(ar).unicodeWrap("Ahern")
        val expectedAvatarAr = BidiFormatter.getInstance(ar).unicodeWrap("Alice Resident")
        assertEquals(expectedRegionAr, isolateWearDynamicName("Ahern", ar))
        assertEquals(expectedAvatarAr, isolateWearDynamicName("Alice Resident", ar))
        assertTrue(
            "Expected BidiFormatter to wrap Latin region name in Arabic RTL, got '$expectedRegionAr'",
            expectedRegionAr != "Ahern" && expectedRegionAr.contains("Ahern"),
        )

        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
        )
        val now = Instant.ofEpochSecond(1_700_000_000L)

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(enUs)
            val enTileTexts = collectTexts(buildLinkpointTileLayout(context, mapWearTileModel(snapshot), roundParams))
            assertTrue("Expected plain 'Ahern' in English tile, got $enTileTexts", enTileTexts.contains("Ahern"))
            val enLong = buildLinkpointComplicationData(
                context,
                ComplicationType.LONG_TEXT,
                snapshot,
            ) as LongTextComplicationData
            assertEquals("Ahern", enLong.title!!.getTextAt(context.resources, now).toString())

            Locale.setDefault(ar)
            val arTileTexts = collectTexts(buildLinkpointTileLayout(context, mapWearTileModel(snapshot), roundParams))
            assertTrue(
                "Expected BidiFormatter-isolated '$expectedRegionAr' in Arabic tile, got $arTileTexts",
                arTileTexts.contains(expectedRegionAr),
            )
            val arLong = buildLinkpointComplicationData(
                context,
                ComplicationType.LONG_TEXT,
                snapshot,
            ) as LongTextComplicationData
            assertEquals(expectedRegionAr, arLong.title!!.getTextAt(context.resources, now).toString())
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `store persists and hydrates offers and outfits snapshots and refreshes tile on offer count change`() {
        var tileRefreshes = 0
        WearPresenceStore.tileUpdateDispatcher = { tileRefreshes++ }
        WearPresenceStore.complicationUpdateDispatcher = {}

        val offerId = "11111111-1111-1111-1111-111111111111"
        val folderId = "22222222-2222-2222-2222-222222222222"
        val offersSnapshot = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = offerId,
                    kind = WearOfferKind.LURE,
                    fromName = "Alice",
                    messagePreview = "Join me!",
                ),
            ),
            totalCount = 1,
            updatedAtMs = 5_000L,
        )
        val outfitsSnapshot = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = folderId,
            activeOutfitTitle = "Casual Denim",
            outfits = listOf(WearSavedOutfitItem(folderId = folderId, name = "Casual Denim")),
            updatedAtMs = 6_000L,
        )

        val roundTrippedOffers = WearPresenceDataMapCodec.offersFromDataMap(toTestDataMap(offersSnapshot))
        assertEquals(offersSnapshot, roundTrippedOffers)
        val roundTrippedOutfits = WearPresenceDataMapCodec.outfitsFromDataMap(toTestDataMap(outfitsSnapshot))
        assertEquals(outfitsSnapshot, roundTrippedOutfits)

        WearPresenceStore.updatePendingOffers(context, offersSnapshot)
        WearPresenceStore.updateSavedOutfits(context, outfitsSnapshot)
        assertEquals(1, tileRefreshes)

        // Simulate cold process restart and verify hydration from SharedPreferences.
        WearPresenceStore.resetForTesting()
        assertEquals(offersSnapshot, WearPresenceStore.readPendingOffers(context))
        assertEquals(outfitsSnapshot, WearPresenceStore.savedOutfits.value)
    }

    @Test
    fun `tile layout surfaces pending offer count when connected and omits when offline`() {
        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()

        val connected = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 1,
        )
        val modelWithOffers = mapWearTileModel(connected, pendingOffersCount = 2)
        assertEquals(2, modelWithOffers.pendingOffersCount)
        val texts = collectTexts(buildLinkpointTileLayout(context, modelWithOffers, roundParams))
        assertTrue("Expected '2 offers' in tile texts, got $texts", texts.any { it.contains("2 offers") })

        val offlineModel = mapWearTileModel(WearPresenceSnapshot.OFFLINE, pendingOffersCount = 2)
        assertEquals(0, offlineModel.pendingOffersCount)
    }

    private fun collectClickableIds(root: LayoutElementBuilders.LayoutElement): Set<String> {
        val ids = linkedSetOf<String>()
        walkLayout(root) { element ->
            val id = when (element) {
                is LayoutElementBuilders.Box -> element.modifiers?.clickable?.id
                is LayoutElementBuilders.Column -> element.modifiers?.clickable?.id
                is LayoutElementBuilders.Row -> element.modifiers?.clickable?.id
                is LayoutElementBuilders.Text -> element.modifiers?.clickable?.id
                is LayoutElementBuilders.Spannable -> element.modifiers?.clickable?.id
                is LayoutElementBuilders.Image -> element.modifiers?.clickable?.id
                is LayoutElementBuilders.Spacer -> element.modifiers?.clickable?.id
                else -> null
            }
            if (!id.isNullOrEmpty()) {
                ids += id
            }
        }
        return ids
    }

    private fun collectTexts(root: LayoutElementBuilders.LayoutElement): List<String> {
        val texts = mutableListOf<String>()
        walkLayout(root) { element ->
            when (element) {
                is LayoutElementBuilders.Text -> element.text?.value?.let { texts.add(it) }

                is LayoutElementBuilders.Spannable -> {
                    for (span in element.spans) {
                        if (span is LayoutElementBuilders.SpanText) {
                            span.text?.value?.let { texts.add(it) }
                        }
                    }
                }
            }
        }
        return texts
    }

    private fun walkLayout(
        element: LayoutElementBuilders.LayoutElement,
        visitor: (LayoutElementBuilders.LayoutElement) -> Unit,
    ) {
        visitor(element)
        val children: List<LayoutElementBuilders.LayoutElement> = when (element) {
            is LayoutElementBuilders.Box -> element.contents
            is LayoutElementBuilders.Column -> element.contents
            is LayoutElementBuilders.Row -> element.contents
            else -> emptyList()
        }
        for (child in children) {
            walkLayout(child, visitor)
        }
    }

    private fun toTestDataMap(snapshot: WearPresenceSnapshot): DataMap {
        val norm = snapshot.normalized()
        return DataMap().apply {
            putBoolean(WearPresenceKeys.CONNECTED, norm.connected)
            norm.regionName?.let { region ->
                putString(WearPresenceKeys.REGION_NAME, region)
            }
            putInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, norm.onlineFriendsCount)
            putInt(WearPresenceKeys.UNREAD_IM_COUNT, norm.unreadImCount)
            putBoolean(WearPresenceKeys.VOICE_ACTIVE, norm.voiceActive)
            putBoolean(WearPresenceKeys.VOICE_MUTED, norm.voiceMuted)
            putString(WearPresenceKeys.PRESENCE_STATUS, norm.presenceStatus.name)
            putLong(WearPresenceKeys.UPDATED_AT_MS, norm.updatedAtMs)
            putString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG, norm.appLanguageTag)
            putBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, norm.uiSoundsEnabled)
            putBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, norm.hapticFeedbackEnabled)
            putString(WearPresenceKeys.KEY_PALETTE_KEY, norm.paletteKey)
            putString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY, norm.layoutPackKey)
            putBoolean(WearPresenceKeys.KEY_HIGH_CONTRAST, norm.highContrast)
            putString(WearPresenceKeys.KEY_COLOR_VISION_MODE, norm.colorVisionMode.storageKey)
        }
    }

    @Test
    fun `highContrast and colorVisionMode decode, persist across restart, default for legacy DataMap, and propagate to tile`() {
        var tileRefreshes = 0
        WearPresenceStore.tileUpdateDispatcher = { tileRefreshes++ }
        WearPresenceStore.complicationUpdateDispatcher = {}

        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            paletteKey = "cobalt",
            highContrast = true,
            colorVisionMode = WearColorVisionMode.DEUTERANOPIA,
            updatedAtMs = 44_000L,
        )
        val decoded = WearPresenceDataMapCodec.fromDataMap(toTestDataMap(snapshot))
        assertTrue(decoded.highContrast)
        assertEquals(WearColorVisionMode.DEUTERANOPIA, decoded.colorVisionMode)

        WearPresenceStore.update(context, decoded)
        assertEquals(1, tileRefreshes)

        // Simulate cold restart and verify SharedPreferences persistence.
        WearPresenceStore.resetForTesting()
        val persisted = WearPresenceStore.read(context)
        assertTrue(persisted.highContrast)
        assertEquals(WearColorVisionMode.DEUTERANOPIA, persisted.colorVisionMode)

        val tileModel = mapWearTileModel(persisted)
        assertTrue(tileModel.highContrast)
        assertEquals(WearColorVisionMode.DEUTERANOPIA, tileModel.colorVisionMode)

        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()
        assertNotNull(buildLinkpointTileLayout(context, tileModel, roundParams))

        // Legacy DataMap without highContrast / colorVisionMode keys defaults safely.
        val legacyMap = DataMap().apply {
            putBoolean(WearPresenceKeys.CONNECTED, true)
            putString(WearPresenceKeys.REGION_NAME, "Morris")
            putString(WearPresenceKeys.KEY_PALETTE_KEY, "cobalt")
        }
        val decodedLegacy = WearPresenceDataMapCodec.fromDataMap(legacyMap)
        assertFalse(decodedLegacy.highContrast)
        assertEquals(WearColorVisionMode.OFF, decodedLegacy.colorVisionMode)
    }

    @Test
    fun `layoutPackKey rule_rail persists in WearPresenceStore and renders sharper corners and hairline divider in tile`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val decoRuleRail = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            presenceStatus = PresenceStatus.ONLINE,
            voiceActive = false,
            updatedAtMs = 1_000L,
            paletteKey = "deco",
            layoutPackKey = "rule_rail",
        )
        WearPresenceStore.update(context, decoRuleRail)
        assertEquals("rule_rail", WearPresenceStore.read(context).layoutPackKey)

        val decoded = WearPresenceDataMapCodec.fromDataMap(toTestDataMap(decoRuleRail))
        assertEquals("rule_rail", decoded.layoutPackKey)

        val legacyDataMap = toTestDataMap(decoRuleRail).apply {
            val _ = remove(WearPresenceKeys.KEY_LAYOUT_PACK_KEY)
        }
        assertEquals("", WearPresenceDataMapCodec.fromDataMap(legacyDataMap).layoutPackKey)

        val deviceParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(225)
            .setScreenHeightDp(225)
            .setScreenDensity(2f)
            .build()

        val ruleRailModel = mapWearTileModel(decoRuleRail, nowMs = 1_000L + 20 * 60_000L)
        assertEquals("rule_rail", ruleRailModel.layoutPackKey)
        val ruleRailLayout = buildLinkpointTileLayout(context, ruleRailModel, deviceParams)
        val ruleRailCornerRadii = mutableListOf<Float>()
        var hasRuleRailHairline = false
        var hasRuleRailBorder = false
        walkLayout(ruleRailLayout) { element ->
            if (element is LayoutElementBuilders.Box) {
                val radius = element.modifiers?.background?.corner?.radius?.value
                if (radius != null) {
                    ruleRailCornerRadii += radius
                }
                val height = (element.height as? androidx.wear.protolayout.DimensionBuilders.DpProp)?.value
                val width = (element.width as? androidx.wear.protolayout.DimensionBuilders.DpProp)?.value
                if (height == 1f && width == 72f) {
                    hasRuleRailHairline = true
                }
                if (element.modifiers?.border?.width?.value == 1f) {
                    hasRuleRailBorder = true
                }
            }
        }
        assertTrue(
            "Expected 4dp rule_rail tile corners on body containers and buttons, found $ruleRailCornerRadii",
            ruleRailCornerRadii.count { it == 4f } >= 3,
        )
        assertTrue("rule_rail tile must render a 1dp hairline divider", hasRuleRailHairline)
        assertTrue("rule_rail tile containers must render 1dp hairline borders", hasRuleRailBorder)

        val defaultModel = mapWearTileModel(decoRuleRail.copy(layoutPackKey = ""), nowMs = 1_000L + 20 * 60_000L)
        val defaultLayout = buildLinkpointTileLayout(context, defaultModel, deviceParams)
        val defaultCornerRadii = mutableListOf<Float>()
        walkLayout(defaultLayout) { element ->
            if (element is LayoutElementBuilders.Box) {
                val radius = element.modifiers?.background?.corner?.radius?.value
                if (radius != null) {
                    defaultCornerRadii += radius
                }
            }
        }
        assertTrue("Default tile must retain 20dp pill corners, found $defaultCornerRadii", defaultCornerRadii.contains(20f))
        assertFalse("Default tile must not use 4dp rule_rail corners, found $defaultCornerRadii", defaultCornerRadii.contains(4f))
    }

    @Test
    fun `layoutPackKey lcars and sweep persist and render uppercase status, pill corners, and LCARS accent bar without rule_rail borders`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val deviceParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(225)
            .setScreenHeightDp(225)
            .setScreenDensity(2f)
            .build()

        listOf(
            WEAR_LAYOUT_PACK_LCARS to "lcars",
            WEAR_LAYOUT_PACK_SWEEP_ALIAS to "lcars_picard",
        ).forEach { (layoutPackKey, paletteKey) ->
            val snapshot = WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                presenceStatus = PresenceStatus.ONLINE,
                voiceActive = false,
                updatedAtMs = 1_000L,
                paletteKey = paletteKey,
                layoutPackKey = layoutPackKey,
            )
            WearPresenceStore.update(context, snapshot)
            assertEquals(layoutPackKey, WearPresenceStore.read(context).layoutPackKey)

            val decoded = WearPresenceDataMapCodec.fromDataMap(toTestDataMap(snapshot))
            assertEquals(layoutPackKey, decoded.layoutPackKey)

            val model = mapWearTileModel(snapshot, nowMs = 1_000L + 20 * 60_000L)
            assertEquals(layoutPackKey, model.layoutPackKey)

            val layout = buildLinkpointTileLayout(context, model, deviceParams)
            val expectedPalette = WearStatusPalette.resolve(paletteKey)
            val texts = collectTexts(layout)
            val expectedUppercaseStatus = context.getString(R.string.wear_presence_online)
                .uppercase(java.util.Locale.getDefault())
            assertTrue(
                "[$layoutPackKey] Expected uppercase status '$expectedUppercaseStatus' in tile texts $texts",
                texts.contains(expectedUppercaseStatus),
            )

            val cornerRadii = mutableListOf<Float>()
            var hasLcarsAccentBar = false
            var hasRuleRailHairline = false
            var hasRuleRailBorder = false
            walkLayout(layout) { element ->
                if (element is LayoutElementBuilders.Box) {
                    val radius = element.modifiers?.background?.corner?.radius?.value
                    if (radius != null) {
                        cornerRadii += radius
                    }
                    val height = (element.height as? androidx.wear.protolayout.DimensionBuilders.DpProp)?.value
                    val width = (element.width as? androidx.wear.protolayout.DimensionBuilders.DpProp)?.value
                    val colorArgb = element.modifiers?.background?.color?.argb
                    if (
                        height == WearSpacingTokens.TileLcarsAccentBarHeight.value &&
                        width == WearSpacingTokens.TileLcarsAccentBarWidth.value &&
                        radius == WearSpacingTokens.TileLcarsAccentBarCornerRadius.value &&
                        colorArgb == expectedPalette.primaryArgb
                    ) {
                        hasLcarsAccentBar = true
                    }
                    if (
                        height == WearSpacingTokens.TileRuleRailHairlineThickness.value &&
                        width == WearSpacingTokens.TileRuleRailHairlineWidth.value
                    ) {
                        hasRuleRailHairline = true
                    }
                    if (element.modifiers?.border?.width?.value == WearSpacingTokens.TileRuleRailHairlineThickness.value) {
                        hasRuleRailBorder = true
                    }
                }
            }

            assertTrue(
                "[$layoutPackKey] Expected pill-capped LCARS accent bar in tile layout",
                hasLcarsAccentBar,
            )
            assertFalse(
                "[$layoutPackKey] LCARS tile must not render a 1dp rule_rail hairline",
                hasRuleRailHairline,
            )
            assertFalse(
                "[$layoutPackKey] LCARS tile must not render 1dp rule_rail container borders",
                hasRuleRailBorder,
            )
            assertTrue(
                "[$layoutPackKey] LCARS tile must retain 20dp pill corners, found $cornerRadii",
                cornerRadii.contains(WearSpacingTokens.TilePillCornerRadius.value),
            )
            assertFalse(
                "[$layoutPackKey] LCARS tile must not use 4dp rule_rail corners, found $cornerRadii",
                cornerRadii.contains(WearSpacingTokens.TileRuleRailCornerRadius.value),
            )
        }
    }

    @Test
    fun `paletteKey change persists in WearPresenceStore, propagates to tile model, and triggers tile refresh`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var tileRefreshCount = 0
        WearPresenceStore.tileUpdateDispatcher = { tileRefreshCount++ }
        WearPresenceStore.complicationUpdateDispatcher = {}

        val first = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            presenceStatus = PresenceStatus.BUSY,
            updatedAtMs = 1_000L,
            paletteKey = "cobalt",
        )
        WearPresenceStore.update(context, first)
        assertEquals(1, tileRefreshCount)
        assertEquals("cobalt", WearPresenceStore.read(context).paletteKey)

        val second = first.copy(paletteKey = "dracula")
        WearPresenceStore.update(context, second)
        assertEquals(2, tileRefreshCount)
        assertEquals("dracula", WearPresenceStore.read(context).paletteKey)

        val tileModel = mapWearTileModel(second)
        assertEquals("dracula", tileModel.paletteKey)
        assertEquals(
            app.linkpoint.wear.ui.WearStatusPalette.resolve("dracula")
                .statusArgb(connected = true, presenceStatus = PresenceStatus.BUSY),
            tileModel.statusColorArgb,
        )

        val decoded = WearPresenceDataMapCodec.fromDataMap(toTestDataMap(second))
        assertEquals("dracula", decoded.paletteKey)
    }

    @Test
    fun `complication attaches state-specific monochrome icons across SHORT_TEXT, LONG_TEXT, and RANGED_VALUE`() {
        val offlineSnapshot = WearPresenceSnapshot.OFFLINE
        val friendsSnapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 0,
        )
        val unreadImSnapshot = friendsSnapshot.copy(unreadImCount = 2)

        val cases = listOf(
            offlineSnapshot to R.drawable.ic_wear_complication_offline,
            friendsSnapshot to R.drawable.ic_wear_complication_presence,
            unreadImSnapshot to R.drawable.ic_wear_complication_im,
        )
        val supportedTypes = listOf(
            ComplicationType.SHORT_TEXT,
            ComplicationType.LONG_TEXT,
            ComplicationType.RANGED_VALUE,
        )

        for ((snapshot, expectedDrawable) in cases) {
            assertEquals(expectedDrawable, resolveComplicationIconRes(snapshot))
            for (type in supportedTypes) {
                val data = buildLinkpointComplicationData(context, type, snapshot)
                val monoImage = when (data) {
                    is ShortTextComplicationData -> data.monochromaticImage
                    is LongTextComplicationData -> data.monochromaticImage
                    is RangedValueComplicationData -> data.monochromaticImage
                    else -> null
                }
                assertNotNull("Expected MonochromaticImage for $type and $snapshot", monoImage)
                assertEquals(expectedDrawable, monoImage!!.image.resId)
            }
        }
    }

    @Test
    fun `complication tap intent routes unread IMs to IM and friends or offline to OVERVIEW`() {
        val offlineSnapshot = WearPresenceSnapshot.OFFLINE
        val friendsSnapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 0,
        )
        val unreadImSnapshot = friendsSnapshot.copy(unreadImCount = 3)

        assertEquals(WearDestination.IM.name, resolveComplicationRoute(unreadImSnapshot))
        assertEquals(WearDestination.OVERVIEW.name, resolveComplicationRoute(friendsSnapshot))
        assertEquals(WearDestination.OVERVIEW.name, resolveComplicationRoute(offlineSnapshot))

        val imIntent = buildComplicationTapIntent(context, unreadImSnapshot)
        assertEquals(WearDestination.IM.name, imIntent.getStringExtra(WearMainActivity.EXTRA_WEAR_ROUTE))
        assertTrue(imIntent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertEquals(0, imIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)

        val friendsIntent = buildComplicationTapIntent(context, friendsSnapshot)
        assertEquals(WearDestination.OVERVIEW.name, friendsIntent.getStringExtra(WearMainActivity.EXTRA_WEAR_ROUTE))

        val offlineIntent = buildComplicationTapIntent(context, offlineSnapshot)
        assertEquals(WearDestination.OVERVIEW.name, offlineIntent.getStringExtra(WearMainActivity.EXTRA_WEAR_ROUTE))
    }

    @Test
    fun `WearMainActivity resolves linkpoint_wear_route with fallback to EXTRA_DESTINATION on cold start and onNewIntent`() {
        val fallbackIntent = Intent(context, WearMainActivity::class.java).apply {
            putExtra(WearMainActivity.EXTRA_DESTINATION, WearDestination.RADAR.name)
        }
        assertEquals(WearDestination.RADAR, WearMainActivity.resolveWearDestination(fallbackIntent))

        val precedenceIntent = Intent(context, WearMainActivity::class.java).apply {
            putExtra(WearMainActivity.EXTRA_WEAR_ROUTE, WearDestination.IM.name)
            putExtra(WearMainActivity.EXTRA_DESTINATION, WearDestination.RADAR.name)
        }
        assertEquals(WearDestination.IM, WearMainActivity.resolveWearDestination(precedenceIntent))

        val invalidIntent = Intent(context, WearMainActivity::class.java).apply {
            putExtra(WearMainActivity.EXTRA_WEAR_ROUTE, "INVALID_ROUTE")
        }
        assertEquals(WearDestination.OVERVIEW, WearMainActivity.resolveWearDestination(invalidIntent))

        // Cold start directly into IM via linkpoint_wear_route
        val coldImIntent = Intent(context, WearMainActivity::class.java).apply {
            putExtra(WearMainActivity.EXTRA_WEAR_ROUTE, WearDestination.IM.name)
        }
        val coldController = Robolectric.buildActivity(WearMainActivity::class.java, coldImIntent).create()
        assertEquals(WearDestination.IM, coldController.get().currentRouteDestination)
        val _ = coldController.destroy()

        // Cold start on OVERVIEW, then warm relaunch via onNewIntent into IM and back to OVERVIEW
        val warmController = Robolectric.buildActivity(WearMainActivity::class.java).create()
        assertEquals(WearDestination.OVERVIEW, warmController.get().currentRouteDestination)

        val _ = warmController.newIntent(coldImIntent)
        assertEquals(WearDestination.IM, warmController.get().currentRouteDestination)

        val overviewIntent = Intent(context, WearMainActivity::class.java).apply {
            putExtra(WearMainActivity.EXTRA_WEAR_ROUTE, WearDestination.OVERVIEW.name)
        }
        val _ = warmController.newIntent(overviewIntent)
        assertEquals(WearDestination.OVERVIEW, warmController.get().currentRouteDestination)
        val _ = warmController.destroy()
    }

    @Test
    fun `tile registers 20dp action icon resources, renders icons in layouts, and binds dedicated preview drawable`() {
        val resources = buildLinkpointTileResources()
        assertEquals(TILE_RESOURCES_VERSION, resources.version)
        assertNotEquals("1", TILE_RESOURCES_VERSION)
        val mapping = resources.idToImageMapping
        assertEquals(
            R.drawable.ic_wear_tile_action_voice,
            mapping[TILE_ICON_VOICE_ID]?.androidResourceByResId?.resourceId,
        )
        assertEquals(
            R.drawable.ic_wear_tile_action_away,
            mapping[TILE_ICON_AWAY_ID]?.androidResourceByResId?.resourceId,
        )
        assertEquals(
            R.drawable.ic_wear_tile_action_camera,
            mapping[TILE_ICON_CAMERA_ID]?.androidResourceByResId?.resourceId,
        )
        assertEquals(
            R.drawable.ic_wear_tile_action_sync,
            mapping[TILE_ICON_SYNC_ID]?.androidResourceByResId?.resourceId,
        )

        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()

        val connectedActive = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
        val activeIcons = collectImageResourceIds(
            buildLinkpointTileLayout(context, mapWearTileModel(connectedActive), roundParams),
        )
        assertTrue("Expected voice icon in active tile, got $activeIcons", TILE_ICON_VOICE_ID in activeIcons)
        assertTrue("Expected away icon in active tile, got $activeIcons", TILE_ICON_AWAY_ID in activeIcons)
        assertTrue("Expected camera icon in active tile, got $activeIcons", TILE_ICON_CAMERA_ID in activeIcons)

        val connectedInactiveVoice = connectedActive.copy(voiceActive = false)
        val inactiveIcons = collectImageResourceIds(
            buildLinkpointTileLayout(context, mapWearTileModel(connectedInactiveVoice), roundParams),
        )
        assertTrue("Expected voice icon in inactive-voice tile, got $inactiveIcons", TILE_ICON_VOICE_ID in inactiveIcons)
        assertTrue("Expected away icon in inactive-voice tile, got $inactiveIcons", TILE_ICON_AWAY_ID in inactiveIcons)
        assertTrue("Expected camera icon in inactive-voice tile, got $inactiveIcons", TILE_ICON_CAMERA_ID in inactiveIcons)

        val offlineIcons = collectImageResourceIds(
            buildLinkpointTileLayout(context, mapWearTileModel(WearPresenceSnapshot.OFFLINE), roundParams),
        )
        assertTrue("Expected sync icon in offline tile, got $offlineIcons", TILE_ICON_SYNC_ID in offlineIcons)

        val serviceInfo = context.packageManager.getServiceInfo(
            ComponentName(context, LinkpointTileService::class.java),
            PackageManager.GET_META_DATA,
        )
        val previewResId = serviceInfo.metaData?.getInt("androidx.wear.tiles.PREVIEW", 0) ?: 0
        assertEquals(R.drawable.ic_wear_tile_preview, previewResId)
        assertNotEquals(R.drawable.ic_wear_linkpoint, previewResId)
    }

    @Test
    fun `icon-registry defines wearable defaults and all six Wear OS drawables exist in wear res`() {
        val repoRoot = resolveRepoRoot()
        val registryFile = File(repoRoot, "app/src/main/design-tokens/icon-registry.v1.json")
        assertTrue("Missing icon-registry.v1.json at ${registryFile.absolutePath}", registryFile.isFile)

        val registry = JSONObject(registryFile.readText(Charsets.UTF_8))
        val wearableDefaults = registry.getJSONObject("defaults").getJSONObject("wearable")
        assertEquals(16, wearableDefaults.getInt("complicationSizeDp"))
        assertEquals(20, wearableDefaults.getInt("tileIconSizeDp"))
        assertEquals(1.75, wearableDefaults.getDouble("monochromeStrokeWidth"), 0.001)
        assertEquals(48, wearableDefaults.getInt("minTouchTargetDp"))

        val drawablesArray = registry.getJSONArray("androidSystemDrawables")
        assertEquals(42, drawablesArray.length())

        val expectedWearDrawables = setOf(
            "ic_wear_complication_presence",
            "ic_wear_complication_im",
            "ic_wear_complication_offline",
            "ic_wear_tile_preview",
            "ic_wear_tile_action_voice",
            "ic_wear_tile_action_camera",
        )
        val registryDrawables = mutableMapOf<String, String>()
        for (i in 0 until drawablesArray.length()) {
            val entry = drawablesArray.getJSONObject(i)
            registryDrawables[entry.getString("resourceName")] = entry.getString("fileName")
        }

        val wearDrawableDir = File(repoRoot, "wear/src/main/res/drawable")
        for (resourceName in expectedWearDrawables) {
            val fileName = registryDrawables[resourceName]
            assertNotNull("Missing $resourceName in icon-registry.v1.json androidSystemDrawables", fileName)
            val drawableFile = File(wearDrawableDir, fileName!!)
            assertTrue("Missing Wear drawable XML ${drawableFile.absolutePath}", drawableFile.isFile)
            val resId = context.resources.getIdentifier(resourceName, "drawable", context.packageName)
            assertTrue("Expected compiled Android drawable resource for $resourceName", resId != 0)
        }
    }

    @Test
    fun `all wear and non-launcher app vector drawables are registered and mirror in RTL when required`() {
        val repoRoot = resolveRepoRoot()
        val registryFile = File(repoRoot, "app/src/main/design-tokens/icon-registry.v1.json")
        assertTrue("Missing icon-registry.v1.json at ${registryFile.absolutePath}", registryFile.isFile)

        val registry = JSONObject(registryFile.readText(Charsets.UTF_8))
        val iconsArray = registry.getJSONArray("icons")
        val mirrorInRtlByKey = mutableMapOf<String, Boolean>()
        for (i in 0 until iconsArray.length()) {
            val icon = iconsArray.getJSONObject(i)
            val mirrorInRtl = icon.optJSONObject("strokeGuidance")?.optBoolean("mirrorInRtl", false) ?: false
            mirrorInRtlByKey[icon.getString("key")] = mirrorInRtl
        }

        val drawablesArray = registry.getJSONArray("androidSystemDrawables")
        val registryByResource = mutableMapOf<String, JSONObject>()
        for (i in 0 until drawablesArray.length()) {
            val entry = drawablesArray.getJSONObject(i)
            registryByResource[entry.getString("resourceName")] = entry
        }

        val wearDrawableDir = File(repoRoot, "wear/src/main/res/drawable")
        val appDrawableDir = File(repoRoot, "app/src/main/res/drawable")
        val wearXmlFiles = wearDrawableDir
            .listFiles { file -> file.isFile && file.name.startsWith("ic_wear_") && file.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            .orEmpty()
        val appXmlFiles = appDrawableDir
            .listFiles { file ->
                file.isFile &&
                    file.name.startsWith("ic_") &&
                    !file.name.startsWith("ic_launcher") &&
                    file.name.endsWith(".xml")
            }
            ?.sortedBy { it.name }
            .orEmpty()

        assertTrue("Expected Wear ic_wear_*.xml drawables in ${wearDrawableDir.absolutePath}", wearXmlFiles.isNotEmpty())
        assertTrue("Expected non-launcher app ic_*.xml drawables in ${appDrawableDir.absolutePath}", appXmlFiles.isNotEmpty())

        // Wear drawables added after upstream linkpoint-design#378 (PR #8827); remove each entry once registered upstream.
        val pendingUpstreamWearDrawables = setOf(
            "ic_wear_local_chat",
            "ic_wear_reply",
            "ic_wear_stop",
            "ic_wear_timer",
        )
        val wearResourceNames = wearXmlFiles.map { it.nameWithoutExtension }.toSet()
        for (pending in pendingUpstreamWearDrawables) {
            assertTrue(
                "Pending upstream drawable $pending no longer exists on disk; remove from pendingUpstreamWearDrawables",
                pending in wearResourceNames,
            )
            assertFalse(
                "Pending upstream drawable $pending is now registered in icon-registry.v1.json; remove from pendingUpstreamWearDrawables",
                pending in registryByResource,
            )
        }

        val scannedFiles = wearXmlFiles + appXmlFiles
        val unregistered = mutableListOf<String>()
        val missingAutoMirrored = mutableListOf<String>()
        val verifiedRtlMirrored = mutableSetOf<String>()
        val documentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val androidNs = "http://schemas.android.com/apk/res/android"

        for (file in scannedFiles) {
            val resourceName = file.nameWithoutExtension
            val entry = registryByResource[resourceName]
            if (entry == null) {
                if (resourceName !in pendingUpstreamWearDrawables) {
                    unregistered += resourceName
                }
                continue
            }

            assertEquals(
                "Registry fileName mismatch for $resourceName",
                file.name,
                entry.getString("fileName"),
            )

            val specRef = entry.optString("specReference", "")
            val iconKey = specRef.substringAfter("icon-registry.v1.json#", missingDelimiterValue = "")
            if (iconKey.isNotEmpty() && mirrorInRtlByKey[iconKey] == true) {
                val document = documentBuilderFactory.newDocumentBuilder().parse(file)
                val root = document.documentElement
                val autoMirrored = root.getAttributeNS(androidNs, "autoMirrored")
                if (root.tagName != "vector" || autoMirrored != "true") {
                    missingAutoMirrored += "$resourceName ($iconKey)"
                } else {
                    verifiedRtlMirrored += resourceName
                }
            }
        }

        assertTrue(
            "Unregistered Wear/app XML drawables missing from icon-registry.v1.json androidSystemDrawables: $unregistered",
            unregistered.isEmpty(),
        )
        assertTrue(
            "XML drawables mapped to mirrorInRtl=true icons missing android:autoMirrored=\"true\": $missingAutoMirrored",
            missingAutoMirrored.isEmpty(),
        )
        val requiredWearRtlDrawables = setOf(
            "ic_wear_volume_on",
            "ic_wear_volume_off",
            "ic_wear_chat",
            "ic_wear_complication_im",
        )
        assertTrue(
            "Expected directional Wear drawables $requiredWearRtlDrawables to be verified as RTL-mirrored, verified=$verifiedRtlMirrored",
            verifiedRtlMirrored.containsAll(requiredWearRtlDrawables),
        )
    }

    private fun collectImageResourceIds(root: LayoutElementBuilders.LayoutElement): Set<String> {
        val resourceIds = linkedSetOf<String>()
        walkLayout(root) { element ->
            if (element is LayoutElementBuilders.Image) {
                element.resourceId?.value?.takeIf { it.isNotEmpty() }?.let { resourceIds += it }
            }
        }
        return resourceIds
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "app/src/main/design-tokens/icon-registry.v1.json").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root from user.dir=${System.getProperty("user.dir")}")
    }

    @Test
    fun `tile surfaces EMPTY, FRESH, AGING, and STALE freshness tiers and empty-state CTA`() {
        val roundParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()
        val nowMs = 1_000_000L

        // EMPTY state: disconnected with updatedAtMs == 0L
        val emptyModel = mapWearTileModel(WearPresenceSnapshot.OFFLINE, nowMs = nowMs)
        assertEquals(WearSnapshotFreshnessTier.EMPTY, emptyModel.freshness.tier)
        val emptyLayout = buildLinkpointTileLayout(context, emptyModel, roundParams)
        val emptyTexts = collectTexts(emptyLayout)
        val emptyClickables = collectClickableIds(emptyLayout)
        assertTrue("Expected 'Sync pending' in empty tile, got $emptyTexts", emptyTexts.contains("Sync pending"))
        assertTrue(
            "Expected 'Open Linkpoint on phone' in empty tile, got $emptyTexts",
            emptyTexts.contains("Open Linkpoint on phone"),
        )
        assertTrue("Expected 'Open companion' CTA in empty tile, got $emptyTexts", emptyTexts.contains("Open companion"))
        assertTrue("Expected ACTION_OPEN_COMPANION in empty tile, got $emptyClickables", ACTION_OPEN_COMPANION in emptyClickables)

        // FRESH state: 30s ago
        val freshSnapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            updatedAtMs = nowMs - 30_000L,
        )
        val freshModel = mapWearTileModel(freshSnapshot, nowMs = nowMs)
        assertEquals(WearSnapshotFreshnessTier.FRESH, freshModel.freshness.tier)
        val freshTexts = collectTexts(buildLinkpointTileLayout(context, freshModel, roundParams))
        assertTrue("Expected 'Updated just now' in fresh tile, got $freshTexts", freshTexts.contains("Updated just now"))

        // AGING state: 2m ago
        val agingSnapshot = freshSnapshot.copy(updatedAtMs = nowMs - 120_000L)
        val agingModel = mapWearTileModel(agingSnapshot, nowMs = nowMs)
        assertEquals(WearSnapshotFreshnessTier.AGING, agingModel.freshness.tier)
        val agingTexts = collectTexts(buildLinkpointTileLayout(context, agingModel, roundParams))
        assertTrue("Expected 'Updated 2m ago' in aging tile, got $agingTexts", agingTexts.contains("Updated 2m ago"))

        // STALE state: 12m ago
        val staleSnapshot = freshSnapshot.copy(updatedAtMs = nowMs - 720_000L)
        val staleModel = mapWearTileModel(staleSnapshot, nowMs = nowMs)
        assertEquals(WearSnapshotFreshnessTier.STALE, staleModel.freshness.tier)
        val staleTexts = collectTexts(buildLinkpointTileLayout(context, staleModel, roundParams))
        assertTrue(
            "Expected 'Stale · Updated 12m ago' in stale tile, got $staleTexts",
            staleTexts.contains("Stale · Updated 12m ago"),
        )
    }

    @Test
    fun `disconnect presence update clears all seven session-scoped companion caches and preserves watch-local settings`() {
        WearPresenceStore.tileUpdateDispatcher = {}
        WearPresenceStore.complicationUpdateDispatcher = {}

        WearPresenceStore.update(
            context,
            WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 4,
                unreadImCount = 2,
                updatedAtMs = 10_000L,
            ),
        )
        WearPresenceStore.setLocalUiAudioMuted(context, true)
        WearPresenceStore.setOffWristAwayEnabled(context, true)

        WearPresenceStore.updateUnreadIms(
            context,
            WearImUnreadSnapshot(
                connected = true,
                threads = listOf(WearImPreview("11111111-1111-1111-1111-111111111111", "Alice", "Hello", 2, 10_000L)),
                updatedAtMs = 10_000L,
            ),
        )
        WearPresenceStore.updateNearbyRadar(
            context,
            WearRadarSnapshot(
                connected = true,
                avatars = listOf(WearNearbyAvatar("av-1", "Bob", 6.0)),
                totalCount = 1,
                updatedAtMs = 10_000L,
            ),
        )
        WearPresenceStore.updatePendingOffers(
            context,
            WearOffersSnapshot(
                connected = true,
                offers = listOf(WearPendingOfferItem("offer-1", WearOfferKind.LURE, "Alice", "Join me")),
                totalCount = 1,
                updatedAtMs = 10_000L,
            ),
        )
        WearPresenceStore.updateRoutines(
            context,
            WearRoutinesSnapshot(
                connected = true,
                routines = listOf(WearQuickRoutineItem(id = "r1", name = "Arrive Home", summary = "2 steps")),
                runState = WearRoutineRunState.RUNNING,
                updatedAtMs = 10_000L,
            ),
        )
        WearPresenceStore.updateSavedOutfits(
            context,
            WearOutfitsSnapshot(
                connected = true,
                activeOutfitId = "o1",
                activeOutfitTitle = "Casual",
                outfits = listOf(WearSavedOutfitItem("o1", "Casual")),
                updatedAtMs = 10_000L,
            ),
        )
        WearPresenceStore.updateLocalChat(
            context,
            WearLocalChatSnapshot(
                connected = true,
                messages = listOf(WearLocalChatMessage(1L, "Alice", "Hi there", 10_000L)),
                updatedAtMs = 10_000L,
            ),
        )
        WearPresenceStore.updateActiveGestures(
            context,
            WearGesturesSnapshot(
                connected = true,
                gestures = listOf(WearGestureItem("g1", "Wave", "/wave")),
                updatedAtMs = 10_000L,
            ),
        )

        // Receiving a disconnected presence snapshot clears all seven session-scoped companion caches in memory.
        WearPresenceStore.update(context, WearPresenceSnapshot.OFFLINE.copy(updatedAtMs = 11_000L))
        assertEquals(WearImUnreadSnapshot.EMPTY, WearPresenceStore.unreadIms.value)
        assertEquals(WearRadarSnapshot.EMPTY, WearPresenceStore.nearbyRadar.value)
        assertEquals(WearOffersSnapshot.EMPTY, WearPresenceStore.pendingOffers.value)
        assertEquals(WearRoutinesSnapshot.EMPTY, WearPresenceStore.routines.value)
        assertEquals(WearOutfitsSnapshot.EMPTY, WearPresenceStore.savedOutfits.value)
        assertEquals(WearLocalChatSnapshot.EMPTY, WearPresenceStore.localChat.value)
        assertEquals(WearGesturesSnapshot.EMPTY, WearPresenceStore.activeGestures.value)
        assertTrue(WearPresenceStore.localUiAudioMuted.value)
        assertTrue(WearPresenceStore.offWristAwayEnabled.value)

        // Simulate cold process restart and verify all seven cleared caches persisted to SharedPreferences
        // while watch-local settings stayed intact.
        WearPresenceStore.resetForTesting()
        val _ = WearPresenceStore.read(context)
        assertEquals(WearImUnreadSnapshot.EMPTY, WearPresenceStore.unreadIms.value)
        assertEquals(WearRadarSnapshot.EMPTY, WearPresenceStore.nearbyRadar.value)
        assertEquals(WearOffersSnapshot.EMPTY, WearPresenceStore.pendingOffers.value)
        assertEquals(WearRoutinesSnapshot.EMPTY, WearPresenceStore.routines.value)
        assertEquals(WearOutfitsSnapshot.EMPTY, WearPresenceStore.savedOutfits.value)
        assertEquals(WearLocalChatSnapshot.EMPTY, WearPresenceStore.localChat.value)
        assertEquals(WearGesturesSnapshot.EMPTY, WearPresenceStore.activeGestures.value)
        assertTrue(WearPresenceStore.localUiAudioMuted.value)
        assertTrue(WearPresenceStore.offWristAwayEnabled.value)
    }

    private fun toTestDataMap(snapshot: WearImUnreadSnapshot): DataMap = snapshot.normalized().let { toCompanionDataMap(it.toJsonString(), it.updatedAtMs) }

    private fun toTestDataMap(snapshot: WearRadarSnapshot): DataMap = snapshot.normalized().let { toCompanionDataMap(it.toJsonString(), it.updatedAtMs) }

    private fun toTestDataMap(snapshot: WearRoutinesSnapshot): DataMap = snapshot.normalized().let { toCompanionDataMap(it.toJsonString(), it.updatedAtMs) }

    private fun toTestDataMap(snapshot: WearCameraStatusSnapshot): DataMap = snapshot.normalized().let { toCompanionDataMap(it.toJsonString(), it.updatedAtMs) }

    private fun toTestDataMap(snapshot: WearOffersSnapshot): DataMap = snapshot.normalized().let { toCompanionDataMap(it.toJsonString(), it.updatedAtMs) }

    private fun toTestDataMap(snapshot: WearOutfitsSnapshot): DataMap = snapshot.normalized().let { toCompanionDataMap(it.toJsonString(), it.updatedAtMs) }

    private fun toCompanionDataMap(payloadJson: String, updatedAtMs: Long): DataMap = DataMap().apply {
        putString(WearCompanionKeys.PAYLOAD_JSON, payloadJson)
        putLong(WearCompanionKeys.UPDATED_AT_MS, updatedAtMs)
    }
}

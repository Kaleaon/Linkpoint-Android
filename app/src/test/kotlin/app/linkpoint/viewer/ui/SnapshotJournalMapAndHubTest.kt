package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class SnapshotJournalMapAndHubTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun groupByRegionCombinesMultiplePhotosAndSkipsRedactedEntries() {
        val e1 = SnapshotJournalEntry(
            id = UUID.randomUUID(),
            contentUri = "content://media/1",
            fileName = "a.jpg",
            format = "JPEG",
            is360Panorama = false,
            capturedAtEpochMs = 1_000L,
            regionName = "Ahern",
            x = 100,
            y = 110,
            z = 25,
            gridX = 1000,
            gridY = 1000,
            slurl = "https://maps.secondlife.com/secondlife/Ahern/100/110/25",
        )
        val e2 = SnapshotJournalEntry(
            id = UUID.randomUUID(),
            contentUri = "content://media/2",
            fileName = "b.jpg",
            format = "JPEG",
            is360Panorama = true,
            capturedAtEpochMs = 2_000L,
            regionName = "Ahern",
            x = 200,
            y = 210,
            z = 30,
            gridX = 1000,
            gridY = 1000,
            slurl = "https://maps.secondlife.com/secondlife/Ahern/200/210/30",
        )
        val redacted = SnapshotJournalEntry(
            id = UUID.randomUUID(),
            contentUri = "content://media/3",
            fileName = "private.jpg",
            format = "JPEG",
            is360Panorama = false,
            capturedAtEpochMs = 3_000L,
        )

        val pins = WorldMapPhotoMemoryLogic.groupByRegion(listOf(e1, e2, redacted))
        assertEquals(1, pins.size)
        val pin = pins.single()
        assertEquals("Ahern", pin.regionName)
        assertEquals(2, pin.entries.size)
        // Newest entry supplies representative coordinates
        assertEquals(e2.id, pin.entries.first().id)
        assertEquals(200, pin.representativeX)
        assertEquals(210, pin.representativeY)

        val viewport = WorldMapViewport(centerGridX = 1000.5f, centerGridY = 1000.5f, tileSizePx = 128f)
        val expectedPt = viewport.gridToScreen(1000f + 200f / 256f, 1000f + 210f / 256f, 400f, 400f)
        val hit = WorldMapPhotoMemoryLogic.hitTestPin(
            tapX = expectedPt.x + 4f,
            tapY = expectedPt.y - 3f,
            widthPx = 400f,
            heightPx = 400f,
            viewport = viewport,
            pins = pins,
            hitRadiusPx = 28f,
        )
        assertEquals(pin, hit)

        val miss = WorldMapPhotoMemoryLogic.hitTestPin(
            tapX = expectedPt.x + 100f,
            tapY = expectedPt.y + 100f,
            widthPx = 400f,
            heightPx = 400f,
            viewport = viewport,
            pins = pins,
            hitRadiusPx = 28f,
        )
        assertNull(miss)
    }

    @Test
    fun offlineHubJournalLogicConvertsGeoTaggedEntryAndFiltersAndGroups() {
        val geo = SnapshotJournalEntry(
            id = UUID.randomUUID(),
            contentUri = "content://media/10",
            fileName = "geo.jpg",
            format = "JPEG",
            is360Panorama = false,
            capturedAtEpochMs = 5_000L,
            regionName = "Da Boom",
            parcelName = "Central Park",
            x = 128,
            y = 64,
            z = 24,
            gridX = 1000,
            gridY = 1000,
            slurl = "https://maps.secondlife.com/secondlife/Da%20Boom/128/64/24",
        )
        val redacted = SnapshotJournalEntry(
            id = UUID.randomUUID(),
            contentUri = "content://media/11",
            fileName = "secret.jpg",
            format = "PNG",
            is360Panorama = false,
            capturedAtEpochMs = 6_000L,
        )

        val item = OfflineCompanionHubLogic.journalEntryToOfflineLandmarkItem(geo)
        assertNotNull(item)
        assertEquals("Da Boom", item?.regionName)
        assertEquals("Central Park", item?.title)
        assertEquals(128, item?.x)
        assertEquals(64, item?.y)
        assertEquals(24, item?.z)
        assertTrue(item?.startLocationUri?.startsWith("uri:") == true)
        assertNull(OfflineCompanionHubLogic.journalEntryToOfflineLandmarkItem(redacted))

        val filtered = OfflineCompanionHubLogic.filterJournalEntries(listOf(geo, redacted), "boom")
        assertEquals(listOf(geo), filtered)

        val groups = OfflineCompanionHubLogic.groupJournalEntriesByRegion(listOf(geo, redacted))
        assertEquals(2, groups.size)
        assertNull(groups[0].regionName)
        assertEquals("Da Boom", groups[1].regionName)
    }

    @Test
    fun offlineHubJournalTabIsolatesAccountsAndTriggersConnectAndTeleport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.snapshotJournalStore.clearAllGrids()

        val aliceScope = host.prefs.canonicalAccountScope("agni", "Alice Resident")
        val bobScope = host.prefs.canonicalAccountScope("agni", "Bob Resident")
        host.savedAccounts.value = listOf(
            SavedAccountProfile(gridKey = "agni", residentName = "Alice Resident", gridLabel = "Second Life"),
            SavedAccountProfile(gridKey = "agni", residentName = "Bob Resident", gridLabel = "Second Life"),
        )

        val aliceEntry = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
            accountScope = aliceScope,
            saved = SavedMediaStoreSnapshot("alice_pic.jpg", Uri.parse("content://media/external/images/media/101")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                parcelName = "Alice Spot",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val _ = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
            accountScope = bobScope,
            saved = SavedMediaStoreSnapshot("bob_pic.jpg", Uri.parse("content://media/external/images/media/102")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Morris",
                x = 50,
                y = 60,
                z = 22,
                gridX = 1001,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )

        var handedOffAccount: OfflineHubAccountOption? = null
        var handedOffItem: OfflineLandmarkItem? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = "agni",
                    currentResidentName = "Alice Resident",
                    onConnectAndTeleport = { account, item ->
                        handedOffAccount = account
                        handedOffItem = item
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_hub_tab_journal")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_hub_journal_card_${aliceEntry.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_hub_journal_connect_teleport_${aliceEntry.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals("Alice Resident", handedOffAccount?.residentName)
        assertEquals("Ahern", handedOffItem?.regionName)
        assertEquals(128, handedOffItem?.x)
        assertEquals(128, handedOffItem?.y)
        assertEquals(25, handedOffItem?.z)

        val _ = host.snapshotJournalStore.clearAllGrids()
    }

    @Test
    fun worldMapPhotoMemorySheetDisplaysRegionAndInvokesTeleport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val store = SnapshotJournalStore(app.filesDir.resolve("test_map_pin_sheet"))
        val _ = store.clearAllGrids()
        val scope = "agni_map_test"
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("map_snap.jpg", Uri.parse("content://media/external/images/media/201")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 140,
                y = 90,
                z = 26,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry)).single()
        var teleportedEntry: SnapshotJournalEntry? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapPhotoMemorySheet(
                    pin = pin,
                    accountScope = scope,
                    journalStore = store,
                    onTeleport = { teleportedEntry = it },
                    onCopySlurl = {},
                    onRemoveEntry = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_map_photo_memory_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_region").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_teleport")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(entry.id, teleportedEntry?.id)
        val _ = store.clearAllGrids()
    }

    @Test
    fun worldMapPhotoMemorySheetRemoveRequiresConfirmationCancelAndAccept() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val store = SnapshotJournalStore(app.filesDir.resolve("test_map_pin_confirm"))
        val _ = store.clearAllGrids()
        val scope = "agni_map_confirm"
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("map_snap.jpg", Uri.parse("content://media/external/images/media/202")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry)).single()
        val removedEntries = mutableListOf<SnapshotJournalEntry>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapPhotoMemorySheet(
                    pin = pin,
                    accountScope = scope,
                    journalStore = store,
                    onTeleport = {},
                    onCopySlurl = {},
                    onRemoveEntry = { removedEntries += it },
                    onDismiss = {},
                )
            }
        }

        // First tap opens confirmation dialog without removing.
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_remove")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(removedEntries.isEmpty())
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_remove_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_remove_cancel")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(removedEntries.isEmpty())
        composeRule.onNodeWithTag("world_map_photo_memory_remove_confirm").assertDoesNotExist()

        // Second tap followed by confirmation invokes onRemoveEntry.
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_remove")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_remove_confirm")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(listOf(entry.id), removedEntries.map { it.id })
        val _ = store.clearAllGrids()
    }

    @Test
    fun worldMapPhotoMemoryTeleportWhileDisconnectedKeepsSheetOpenAndShowsSnackbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val store = SnapshotJournalStore(app.filesDir.resolve("test_map_pin_teleport_disconnected"))
        val _ = store.clearAllGrids()
        val scope = "agni_map_tp_disconnected"
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("map_snap_disc.jpg", Uri.parse("content://media/external/images/media/203")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry)).single()
        val disconnectedMsg = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)
        val rejectedMsg = app.getString(FeatureWorldToolsR.string.world_map_photo_memory_teleport_rejected)

        setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val snack = remember { SnackbarHostState() }
                    val coroutineScope = rememberCoroutineScope()
                    var activePin by remember { mutableStateOf<WorldMapPhotoMemoryPin?>(pin) }
                    Scaffold(snackbarHost = { SnackbarHost(snack) }) { _ ->
                        activePin?.let { currentPin ->
                            WorldMapPhotoMemorySheet(
                                pin = currentPin,
                                accountScope = scope,
                                journalStore = store,
                                onTeleport = { selected ->
                                    dispatchPhotoMemoryTeleport(
                                        session = host.session,
                                        pin = currentPin,
                                        entry = selected,
                                        disconnectedMessage = disconnectedMsg,
                                        rejectedMessage = rejectedMsg,
                                        scope = coroutineScope,
                                        snack = snack,
                                        onTeleportStarted = { activePin = null },
                                    )
                                },
                                onCopySlurl = {},
                                onRemoveEntry = {},
                                onDismiss = { activePin = null },
                            )
                        }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("world_map_photo_memory_teleport")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_map_photo_memory_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(disconnectedMsg).assertIsDisplayed()
        } finally {
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
            val _ = store.clearAllGrids()
        }
    }

    @Test
    fun worldMapPhotoMemoryTeleportRejectionKeepsSheetOpenAndShowsSnackbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val store = SnapshotJournalStore(app.filesDir.resolve("test_map_pin_teleport_rejected"))
        val _ = store.clearAllGrids()
        val scope = "agni_map_tp_rejected"
        // gridX=0, gridY=0 yields regionHandle == 0L, which ViewerSession.teleportByRegionHandle rejects with false.
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("map_snap_zero.jpg", Uri.parse("content://media/external/images/media/209")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                gridX = 0,
                gridY = 0,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry)).single()
        assertEquals(0L, pin.regionHandle)
        val disconnectedMsg = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)
        val rejectedMsg = app.getString(FeatureWorldToolsR.string.world_map_photo_memory_teleport_rejected)

        lateinit var snackRef: SnackbarHostState
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val snack = remember { SnackbarHostState() }
                    snackRef = snack
                    val coroutineScope = rememberCoroutineScope()
                    var activePin by remember { mutableStateOf<WorldMapPhotoMemoryPin?>(pin) }
                    Scaffold(snackbarHost = { SnackbarHost(snack) }) { _ ->
                        activePin?.let { currentPin ->
                            WorldMapPhotoMemorySheet(
                                pin = currentPin,
                                accountScope = scope,
                                journalStore = store,
                                onTeleport = { selected ->
                                    dispatchPhotoMemoryTeleport(
                                        session = host.session,
                                        pin = currentPin,
                                        entry = selected,
                                        disconnectedMessage = disconnectedMsg,
                                        rejectedMessage = rejectedMsg,
                                        scope = coroutineScope,
                                        snack = snack,
                                        onTeleportStarted = { activePin = null },
                                    )
                                },
                                onCopySlurl = {},
                                onRemoveEntry = {},
                                onDismiss = { activePin = null },
                            )
                        }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("world_map_photo_memory_teleport")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_map_photo_memory_sheet").assertIsDisplayed()
            assertEquals(rejectedMsg, snackRef.currentSnackbarData?.visuals?.message)
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(rejectedMsg).assertIsDisplayed()
        } finally {
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
            val _ = store.clearAllGrids()
        }
    }

    @Test
    fun worldMapPhotoMemoryCopySlurlShowsConfirmationSnackbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val store = SnapshotJournalStore(app.filesDir.resolve("test_map_pin_copy"))
        val _ = store.clearAllGrids()
        val scope = "agni_map_copy"
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("map_snap_copy.jpg", Uri.parse("content://media/external/images/media/204")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 140,
                y = 90,
                z = 26,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry)).single()
        val expectedSlurl = requireNotNull(entry.slurl)
        val expectedSnack = app.getString(FeatureWorldToolsR.string.world_map_copied_slurl, expectedSlurl)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val coroutineScope = rememberCoroutineScope()
                val clipboard = LocalClipboard.current
                Scaffold(snackbarHost = { SnackbarHost(snack) }) { _ ->
                    WorldMapPhotoMemorySheet(
                        pin = pin,
                        accountScope = scope,
                        journalStore = store,
                        onTeleport = {},
                        onCopySlurl = { slurl ->
                            copyPhotoMemorySlurl(
                                slurl = slurl,
                                clipLabel = app.getString(FeatureWorldToolsR.string.world_map_photo_memory_slurl_label),
                                copiedMessage = app.getString(FeatureWorldToolsR.string.world_map_copied_slurl, slurl),
                                clipboard = clipboard,
                                scope = coroutineScope,
                                snack = snack,
                            )
                        },
                        onRemoveEntry = {},
                        onDismiss = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_map_photo_memory_copy_slurl")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(expectedSnack).assertIsDisplayed()

        val _ = store.clearAllGrids()
    }

    @Test
    fun worldMapPhotoMemorySheetShowsDatedSelectorChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val store = SnapshotJournalStore(app.filesDir.resolve("test_map_pin_chips"))
        val _ = store.clearAllGrids()
        val scope = "agni_map_chips"
        val dayOneMs = 1_700_000_000_000L
        val dayTwoMs = dayOneMs + 5 * 24 * 60 * 60 * 1_000L
        val e1 = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("snap1.jpg", Uri.parse("content://media/external/images/media/205")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 100,
                y = 100,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(dayOneMs),
            ),
            thumbnailWebpBytes = null,
        )
        val e2 = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("snap2.jpg", Uri.parse("content://media/external/images/media/206")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 120,
                y = 120,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(dayTwoMs),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(e1, e2)).single()
        val allTimes = pin.entries.map { it.capturedAtEpochMs }
        val expectedTsNewer = WorldMapPhotoMemoryLogic.formatChipTimestamp(e2.capturedAtEpochMs, allTimes)
        val expectedTsOlder = WorldMapPhotoMemoryLogic.formatChipTimestamp(e1.capturedAtEpochMs, allTimes)
        assertNotEquals(expectedTsNewer, expectedTsOlder)

        // Same-day entries include time so timestamps stay distinct.
        val sameDayLaterMs = dayOneMs + 3 * 60 * 60 * 1_000L
        val sameDayFirst = WorldMapPhotoMemoryLogic.formatChipTimestamp(dayOneMs, listOf(dayOneMs, sameDayLaterMs))
        val sameDaySecond = WorldMapPhotoMemoryLogic.formatChipTimestamp(sameDayLaterMs, listOf(dayOneMs, sameDayLaterMs))
        assertNotEquals(sameDayFirst, sameDaySecond)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapPhotoMemorySheet(
                    pin = pin,
                    accountScope = scope,
                    journalStore = store,
                    onTeleport = {},
                    onCopySlurl = {},
                    onRemoveEntry = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_map_photo_memory_chip_${e2.id}")
            .assertIsDisplayed()
            .assertTextContains(expectedTsNewer, substring = true)
        val _ = composeRule.onNodeWithTag("world_map_photo_memory_chip_${e1.id}")
            .assertIsDisplayed()
            .assertTextContains(expectedTsOlder, substring = true)

        val _ = store.clearAllGrids()
    }

    @Test
    fun formatChipTimestampRespectsExplicitLocalesForDistinctAndSameDayEntries() {
        val zoneId = ZoneId.systemDefault()
        val morningMs = ZonedDateTime.of(2024, 6, 15, 9, 15, 0, 0, zoneId).toInstant().toEpochMilli()
        val afternoonMs = ZonedDateTime.of(2024, 6, 15, 14, 45, 0, 0, zoneId).toInstant().toEpochMilli()
        val nextDayMs = ZonedDateTime.of(2024, 6, 17, 9, 15, 0, 0, zoneId).toInstant().toEpochMilli()

        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.JAPAN)) {
            val expectedDistinct = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(zoneId)
                .format(Instant.ofEpochMilli(morningMs))
            assertEquals(
                expectedDistinct,
                WorldMapPhotoMemoryLogic.formatChipTimestamp(
                    capturedAtEpochMs = morningMs,
                    allCapturedAtEpochMs = listOf(morningMs, nextDayMs),
                    locale = locale,
                ),
            )

            val expectedSameDayFirst = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(zoneId)
                .format(Instant.ofEpochMilli(morningMs))
            val expectedSameDaySecond = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(zoneId)
                .format(Instant.ofEpochMilli(afternoonMs))

            val actualSameDayFirst = WorldMapPhotoMemoryLogic.formatChipTimestamp(
                capturedAtEpochMs = morningMs,
                allCapturedAtEpochMs = listOf(morningMs, afternoonMs),
                locale = locale,
            )
            val actualSameDaySecond = WorldMapPhotoMemoryLogic.formatChipTimestamp(
                capturedAtEpochMs = afternoonMs,
                allCapturedAtEpochMs = listOf(morningMs, afternoonMs),
                locale = locale,
            )

            assertEquals(expectedSameDayFirst, actualSameDayFirst)
            assertEquals(expectedSameDaySecond, actualSameDaySecond)
            assertNotEquals(actualSameDayFirst, actualSameDaySecond)
        }
    }

    @Test
    fun formatChipTimestampDetectsSameLocalDayAcrossUtcDateBoundary() {
        val previousTimeZone = TimeZone.getDefault()
        try {
            val laZone = ZoneId.of("America/Los_Angeles")
            TimeZone.setDefault(TimeZone.getTimeZone(laZone))

            // 2024-06-15 16:00 PDT and 2024-06-15 20:00 PDT fall on different UTC dates (June 15 vs June 16),
            // but share the same local calendar date in America/Los_Angeles.
            val firstMs = Instant.parse("2024-06-15T23:00:00Z").toEpochMilli()
            val secondMs = Instant.parse("2024-06-16T03:00:00Z").toEpochMilli()
            val allTimes = listOf(firstMs, secondMs)

            val expectedFirst = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
                .withLocale(Locale.GERMANY)
                .withZone(laZone)
                .format(Instant.ofEpochMilli(firstMs))
            val expectedSecond = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
                .withLocale(Locale.GERMANY)
                .withZone(laZone)
                .format(Instant.ofEpochMilli(secondMs))

            val actualFirst = WorldMapPhotoMemoryLogic.formatChipTimestamp(firstMs, allTimes, Locale.GERMANY)
            val actualSecond = WorldMapPhotoMemoryLogic.formatChipTimestamp(secondMs, allTimes, Locale.GERMANY)

            assertEquals(expectedFirst, actualFirst)
            assertEquals(expectedSecond, actualSecond)
            assertNotEquals(actualFirst, actualSecond)
        } finally {
            TimeZone.setDefault(previousTimeZone)
        }
    }

    @Test
    fun offlineTravelJournalRemoveRequiresConfirmationAndShareFailureShowsErrorStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.snapshotJournalStore.clearAllGrids()

        val aliceScope = host.prefs.canonicalAccountScope("agni", "Alice Resident")
        val bobScope = host.prefs.canonicalAccountScope("agni", "Bob Resident")
        val aliceAccount = OfflineHubAccountOption(
            canonicalScope = aliceScope,
            legacyAccountKey = aliceScope,
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Alice Resident",
        )
        val aliceEntry = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
            accountScope = aliceScope,
            saved = SavedMediaStoreSnapshot("alice_confirm.jpg", Uri.parse("content://media/external/images/media/207")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                parcelName = "Alice Plaza",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val bobEntry = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
            accountScope = bobScope,
            saved = SavedMediaStoreSnapshot("bob_keep.jpg", Uri.parse("content://media/external/images/media/208")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Morris",
                x = 64,
                y = 64,
                z = 24,
                gridX = 1001,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineTravelJournalTab(
                    host = host,
                    account = aliceAccount,
                    onConnectAndTeleport = {},
                    launchShareIntent = { throw ActivityNotFoundException("No share target") },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("offline_hub_journal_card_${aliceEntry.id}").assertIsDisplayed()
            }.isSuccess
        }

        // Trigger share failure and verify error status message is shown.
        val _ = composeRule.onNodeWithTag("offline_hub_journal_share_slurl_${aliceEntry.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_hub_journal_status")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.offline_hub_journal_share_failed))

        // Tap Remove -> dialog opens, store is still unchanged.
        val _ = composeRule.onNodeWithTag("offline_hub_journal_remove_${aliceEntry.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, host.snapshotJournalStore.loadEntries(aliceScope).size)
        val _ = composeRule.onNodeWithTag("offline_hub_journal_remove_confirm").assertIsDisplayed()

        // Cancel leaves entry intact.
        val _ = composeRule.onNodeWithTag("offline_hub_journal_remove_cancel")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, host.snapshotJournalStore.loadEntries(aliceScope).size)
        composeRule.onNodeWithTag("offline_hub_journal_remove_confirm").assertDoesNotExist()

        // Confirm removes Alice's entry while preserving Bob's entry.
        val _ = composeRule.onNodeWithTag("offline_hub_journal_remove_${aliceEntry.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_hub_journal_remove_confirm")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.snapshotJournalStore.loadEntries(aliceScope).isEmpty()
        }
        assertFalse(host.snapshotJournalStore.hasAnyEntries(aliceScope))
        assertEquals(listOf(bobEntry.id), host.snapshotJournalStore.loadEntries(bobScope).map { it.id })
        val _ = composeRule.onNodeWithTag("offline_hub_journal_status")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.offline_hub_journal_entry_removed))

        val _ = host.snapshotJournalStore.clearAllGrids()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = state
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, if (state == ConnectionState.CONNECTED) UUID.randomUUID() else null)
    }
}

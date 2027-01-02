package app.linkpoint.viewer.wear

import android.content.Context
import android.content.ContextWrapper
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearOutfitSwitchState
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import com.google.android.gms.wearable.DataMap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID

class WearOutfitSwitchBridgeTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private class StubContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private lateinit var context: StubContext

    @Before
    fun setUp() {
        context = StubContext()
        WearPresencePublisher.resetForTesting()
    }

    @After
    fun tearDown() {
        WearPresencePublisher.resetForTesting()
    }

    @Test
    fun `publishSavedOutfits bypasses throttle and sets urgent on switchState transitions`() {
        var now = 20_000L
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()
        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
        }

        val outfit1 = WearSavedOutfitItem("33333333-3333-3333-3333-333333333333", "Casual")
        val outfit2 = WearSavedOutfitItem("44444444-4444-4444-4444-444444444444", "Formal")

        assertTrue(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(
                    connected = true,
                    activeOutfitId = outfit2.folderId,
                    activeOutfitTitle = "Formal",
                    outfits = listOf(outfit1, outfit2),
                ),
            ),
        )
        assertEquals(1, dispatched.size)
        assertEquals(WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH, dispatched.last().first)
        assertFalse(dispatched.last().third)

        // Transitioning switchState (IDLE -> SWITCHING -> FAILED) bypasses throttling and sets urgent.
        now += 100L
        assertTrue(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(
                    connected = true,
                    activeOutfitId = outfit2.folderId,
                    activeOutfitTitle = "Formal",
                    outfits = listOf(outfit1, outfit2),
                    switchState = WearOutfitSwitchState.SWITCHING,
                    pendingOutfitId = outfit1.folderId,
                ),
            ),
        )
        assertEquals(2, dispatched.size)
        assertTrue(dispatched.last().third)
        assertEquals(
            WearOutfitSwitchState.SWITCHING,
            WearCompanionDataMapCodec.outfitsFromDataMap(dispatched.last().second).switchState,
        )

        now += 100L
        assertTrue(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(
                    connected = true,
                    activeOutfitId = outfit2.folderId,
                    activeOutfitTitle = "Formal",
                    outfits = listOf(outfit1, outfit2),
                    switchState = WearOutfitSwitchState.FAILED,
                    pendingOutfitId = outfit1.folderId,
                    statusMessage = "Blocked by RLVa",
                ),
            ),
        )
        assertEquals(3, dispatched.size)
        assertTrue(dispatched.last().third)
        val failedDecoded = WearCompanionDataMapCodec.outfitsFromDataMap(dispatched.last().second)
        assertEquals(WearOutfitSwitchState.FAILED, failedDecoded.switchState)
        assertEquals("Blocked by RLVa", failedDecoded.statusMessage)
    }

    @Test
    fun `mapSavedOutfits embeds switching and error states and clears them under privacy shield or disconnect`() {
        val outfitId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val pendingId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val inventorySnapshot = OutfitsInventorySnapshot(
            activeBaseOutfitId = outfitId,
            activeOutfitTitle = "Casual",
            savedOutfitFolders = listOf(
                InventoryFolder(id = outfitId, parentId = UUID.randomUUID(), name = "Casual", typeDefault = 47, version = 1),
                InventoryFolder(id = pendingId, parentId = UUID.randomUUID(), name = "Formal", typeDefault = 47, version = 1),
            ),
        )

        val busyMapped = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = inventorySnapshot,
            isOutfitMutationBusy = true,
            activeOutfitOperationFolderId = pendingId,
            switchStatus = WearOutfitSwitchStatus(
                switchState = WearOutfitSwitchState.FAILED,
                pendingOutfitId = outfitId.toString(),
                statusMessage = "Stale error",
            ),
        )
        assertEquals(WearOutfitSwitchState.SWITCHING, busyMapped.switchState)
        assertEquals(pendingId.toString(), busyMapped.pendingOutfitId)
        assertNull(busyMapped.statusMessage)

        val failedStatus = WearOutfitSwitchStatus(
            switchState = WearOutfitSwitchState.FAILED,
            pendingOutfitId = pendingId.toString(),
            statusMessage = "RLVa blocked",
        )
        val failedMapped = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = inventorySnapshot,
            switchStatus = failedStatus,
        )
        assertEquals(WearOutfitSwitchState.FAILED, failedMapped.switchState)
        assertEquals(pendingId.toString(), failedMapped.pendingOutfitId)
        assertEquals("RLVa blocked", failedMapped.statusMessage)

        val shielded = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = inventorySnapshot,
            privacyPolicy = WearCompanionPrivacyPolicy(privacyShieldActive = true),
            isOutfitMutationBusy = true,
            activeOutfitOperationFolderId = pendingId,
            switchStatus = failedStatus,
        )
        assertEquals(WearOutfitSwitchState.IDLE, shielded.switchState)
        assertNull(shielded.pendingOutfitId)
        assertNull(shielded.statusMessage)
        assertTrue(shielded.outfits.isEmpty())

        val disconnected = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.DISCONNECTED,
            snapshot = inventorySnapshot,
            isOutfitMutationBusy = true,
            activeOutfitOperationFolderId = pendingId,
            switchStatus = failedStatus,
        )
        assertEquals(WearOutfitsSnapshot.EMPTY, disconnected)
    }
}

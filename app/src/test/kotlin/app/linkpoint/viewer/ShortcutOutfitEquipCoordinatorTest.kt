package app.linkpoint.viewer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import app.linkpoint.viewer.ui.InventoryActionLogic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.viewer.host.R as ViewerHostR

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShortcutOutfitEquipCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun formatWithAppContext(result: OutfitActionResult): FormattedOutfitActionOutcome {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val localized = LocalizedContextProvider.wrap(app)
        return InventoryActionLogic.formatOutfitActionOutcome(
            context = localized,
            result = result,
            fallbackErrorMessage = localized.getString(ViewerHostR.string.outfits_action_failed),
        ) { ok -> ok.toUserMessage() }
    }

    @Test
    fun postLoginEquipWaitsForWearablesSyncAndSucceedsWithoutErrorNotice() = runTest {
        val syncGate = CompletableDeferred<Boolean>()
        val equippedFolders = Collections.synchronizedList(mutableListOf<UUID>())
        val postedNotices = Collections.synchronizedList(mutableListOf<String>())
        val targetFolderId = UUID.randomUUID()

        val coordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { true },
            awaitWearablesSynced = { syncGate.await() },
            wearOutfitFolder = { folderId, replace ->
                assertTrue("Shortcut equip must pass replace = true", replace)
                equippedFolders += folderId
                OutfitActionResult.Success(itemCount = 3, detail = "Applied outfit")
            },
            formatOutcome = ::formatWithAppContext,
            postErrorNotice = { postedNotices += it },
            syncTimeoutMs = 5_000L,
        )

        val job = coordinator.launchEquip(folderId = targetFolderId, awaitWearablesSync = true)
        runCurrent()
        assertTrue("Equip must wait for wearables sync before calling wearOutfitFolder", equippedFolders.isEmpty())

        val _ = syncGate.complete(true)
        job.join()

        assertEquals(listOf(targetFolderId), equippedFolders)
        assertTrue("Successful equip must not emit an error notice", postedNotices.isEmpty())
    }

    @Test
    fun postLoginSyncTimeoutSurfacesLocalizedErrorNoticeInsteadOfDroppingSilently() = runTest {
        val postedNotices = Collections.synchronizedList(mutableListOf<String>())
        val targetFolderId = UUID.randomUUID()

        val coordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { true },
            awaitWearablesSynced = { false },
            wearOutfitFolder = { _, _ ->
                OutfitActionResult.Failed("Syncing current wearables from server; try again in a moment")
            },
            formatOutcome = ::formatWithAppContext,
            postErrorNotice = { postedNotices += it },
            syncTimeoutMs = 50L,
        )

        val job = coordinator.launchEquip(folderId = targetFolderId, awaitWearablesSync = true)
        job.join()

        assertEquals(
            listOf("Syncing current wearables from server; try again in a moment"),
            postedNotices,
        )
    }

    @Test
    fun connectedShortcutSurfacesUnnotifiedFailureErrorsAndSkipsAlreadyNotifiedErrors() = runTest {
        val postedNotices = Collections.synchronizedList(mutableListOf<String>())
        val awaitCalls = AtomicInteger(0)
        var nextResult: OutfitActionResult = OutfitActionResult.Failed("Outfit folder is empty")

        val coordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { true },
            awaitWearablesSynced = {
                awaitCalls.incrementAndGet()
                true
            },
            wearOutfitFolder = { _, _ -> nextResult },
            formatOutcome = ::formatWithAppContext,
            postErrorNotice = { postedNotices += it },
        )

        // 1. Empty folder -> surfaces error notice without waiting for wearables sync.
        coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = false).join()
        assertEquals(0, awaitCalls.get())
        assertEquals(listOf("Outfit folder is empty"), postedNotices)

        // 2. Non-wearable folder -> surfaces error notice.
        nextResult = OutfitActionResult.Failed("Outfit folder contains no wearable items")
        coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = false).join()
        assertEquals(
            listOf("Outfit folder is empty", "Outfit folder contains no wearable items"),
            postedNotices,
        )

        // 3. Blank Failed reason -> falls back to localized outfits_action_failed string.
        nextResult = OutfitActionResult.Failed("")
        coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = false).join()
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertEquals(app.getString(ViewerHostR.string.outfits_action_failed), postedNotices.last())

        // 4. NotConnected already emits a ViewerNotice.Error in ViewerSession -> no duplicate notice.
        val beforeCount = postedNotices.size
        nextResult = OutfitActionResult.NotConnected
        coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = false).join()
        assertEquals("NotConnected must not post a duplicate error notice", beforeCount, postedNotices.size)
    }

    @Test
    fun disconnectCancelsPendingPostLoginWaitWithoutEquippingOrPostingNotice() = runTest {
        val connected = AtomicBoolean(true)
        val syncStarted = CompletableDeferred<Unit>()
        val syncGate = CompletableDeferred<Boolean>()
        val wearCalls = AtomicInteger(0)
        val postedNotices = Collections.synchronizedList(mutableListOf<String>())

        val coordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { connected.get() },
            awaitWearablesSynced = {
                val _ = syncStarted.complete(Unit)
                syncGate.await()
            },
            wearOutfitFolder = { _, _ ->
                wearCalls.incrementAndGet()
                OutfitActionResult.Success()
            },
            formatOutcome = ::formatWithAppContext,
            postErrorNotice = { postedNotices += it },
        )

        val job = coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = true)
        syncStarted.await()
        assertTrue(coordinator.isActive)

        connected.set(false)
        coordinator.cancelPending()
        job.join()

        assertTrue("Pending post-login equip job must be cancelled on disconnect", job.isCancelled)
        assertFalse(coordinator.isActive)
        assertEquals(0, wearCalls.get())
        assertTrue(postedNotices.isEmpty())
    }

    @Test
    fun newerEquipOutfitShortcutCancelsPreviousPendingPostLoginWait() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val firstGate = CompletableDeferred<Boolean>()
        val firstFolderId = UUID.randomUUID()
        val secondFolderId = UUID.randomUUID()
        val equippedFolders = Collections.synchronizedList(mutableListOf<UUID>())
        val awaitCount = AtomicInteger(0)

        val coordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { true },
            awaitWearablesSynced = {
                if (awaitCount.incrementAndGet() == 1) {
                    val _ = firstStarted.complete(Unit)
                    firstGate.await()
                } else {
                    true
                }
            },
            wearOutfitFolder = { folderId, _ ->
                equippedFolders += folderId
                OutfitActionResult.Success()
            },
            formatOutcome = ::formatWithAppContext,
            postErrorNotice = {},
        )

        val firstJob = coordinator.launchEquip(firstFolderId, awaitWearablesSync = true)
        firstStarted.await()

        val secondJob = coordinator.launchEquip(secondFolderId, awaitWearablesSync = false)
        firstJob.join()
        secondJob.join()

        assertTrue("Earlier shortcut wait job must be cancelled when superseded", firstJob.isCancelled)
        assertEquals(listOf(secondFolderId), equippedFolders)
    }

    @Test
    fun viewerHostCoordinatorSurfacesErrorOntoSessionNoticesStream() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissPendingInboundActions()

        val received = async(start = CoroutineStart.UNDISPATCHED) {
            host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
        }
        host.session.postErrorNotice("Outfit folder is empty")
        val notice = received.await()
        assertEquals("Outfit folder is empty", notice.text)
        assertTrue(notice.expectedUserError)
    }

    @Test
    fun blocksConnectedEquipAndEmitsNoticeWhenCanOpenInventoryIsFalse() = runTest {
        val wearCalls = AtomicInteger(0)
        val postedNotices = Collections.synchronizedList(mutableListOf<String>())
        val lockedMessage = "Inventory access is currently restricted by an active RLVa session."

        val coordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { true },
            awaitWearablesSynced = { true },
            wearOutfitFolder = { _, _ ->
                wearCalls.incrementAndGet()
                OutfitActionResult.Success()
            },
            formatOutcome = ::formatWithAppContext,
            postErrorNotice = { postedNotices += it },
            canOpenInventory = { false },
            formatInventoryLockedNotice = { lockedMessage },
        )

        coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = false).join()

        assertEquals("wearOutfitFolder must never be called when canOpenInventory is false", 0, wearCalls.get())
        assertEquals(listOf(lockedMessage), postedNotices)
    }

    @Test
    fun postLoginEquipReChecksCanOpenInventoryAfterWearablesSyncCompletes() = runTest {
        val syncGate = CompletableDeferred<Boolean>()
        val inventoryAllowed = AtomicBoolean(true)
        val wearCalls = AtomicInteger(0)
        val postedNotices = Collections.synchronizedList(mutableListOf<String>())
        val lockedMessage = "Inventory access is currently restricted by an active RLVa session."

        val coordinator = ShortcutOutfitEquipCoordinator(
            scope = this,
            isConnected = { true },
            awaitWearablesSynced = { syncGate.await() },
            wearOutfitFolder = { _, _ ->
                wearCalls.incrementAndGet()
                OutfitActionResult.Success()
            },
            formatOutcome = ::formatWithAppContext,
            postErrorNotice = { postedNotices += it },
            canOpenInventory = { inventoryAllowed.get() },
            formatInventoryLockedNotice = { lockedMessage },
        )

        val job = coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = true)
        runCurrent()
        assertEquals(0, wearCalls.get())
        assertTrue(postedNotices.isEmpty())

        // Simulate RLVa attachment applying @showinv=n while wearables sync is in flight.
        inventoryAllowed.set(false)
        val _ = syncGate.complete(true)
        job.join()

        assertEquals("wearOutfitFolder must not run when @showinv=n activates during sync", 0, wearCalls.get())
        assertEquals(listOf(lockedMessage), postedNotices)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun createIsolatedHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun viewerHostBlocksConnectedLauncherEquipOutfitShortcutUnderRlvaShowInvAndAllowsWhenRlvaDisabled() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedLockedNotice = LocalizedContextProvider.wrap(app).getString(ViewerHostR.string.world_rlva_inventory_locked_message)
        val host = createIsolatedHost("shortcut_rlva_showinv_test")
        try {
            val folderId = UUID.randomUUID()
            setConnectionState(host, ConnectionState.CONNECTED)
            host.setRlvaEnabled(true)
            val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000011")
            val _ = host.session.rlva.processCommand(controllerId, "Collar", "@showinv=n")

            // 1. Connected LauncherShortcutAction.EquipOutfit -> blocked with localized notice, no outfit wear recorded.
            val shortcutNoticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
            }
            host.handleLauncherShortcut(
                LauncherShortcutAction.EquipOutfit(
                    folderId = folderId,
                    outfitName = "Evening Wear",
                ),
            )
            val shortcutNotice = shortcutNoticeDeferred.await()
            assertEquals(expectedLockedNotice, shortcutNotice.text)
            assertTrue(shortcutNotice.expectedUserError)
            assertFalse(host.shortcutOutfitEquipCoordinator.isActive)
            assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())

            // 2. Direct coordinator equip (used by EventReadyKitCoordinator) -> also blocked with localized notice.
            val coordinatorNoticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
            }
            host.shortcutOutfitEquipCoordinator.launchEquip(folderId = folderId, awaitWearablesSync = false).join()
            val coordinatorNotice = coordinatorNoticeDeferred.await()
            assertEquals(expectedLockedNotice, coordinatorNotice.text)
            assertTrue(coordinatorNotice.expectedUserError)
            assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())

            // 3. PendingShortcutAction.EquipOutfit flushed on connect while @showinv=n is active -> blocked cleanly.
            setConnectionState(host, ConnectionState.DISCONNECTED)
            host.handleLauncherShortcut(
                LauncherShortcutAction.EquipOutfit(
                    folderId = folderId,
                    outfitName = "Evening Wear",
                ),
            )
            assertEquals(
                PendingShortcutAction.EquipOutfit(folderId = folderId, outfitName = "Evening Wear"),
                host.pendingShortcutAction.value,
            )
            val pendingNoticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
            }
            setConnectionState(host, ConnectionState.CONNECTED)
            val pendingNotice = pendingNoticeDeferred.await()
            assertEquals(expectedLockedNotice, pendingNotice.text)
            assertTrue(pendingNotice.expectedUserError)
            assertFalse(host.shortcutOutfitEquipCoordinator.isActive)
            assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())

            // 4. Disabling RLVa lifts the @showinv=n guard even if the restriction remains recorded in session.rlva.
            host.setRlvaEnabled(false)
            val disabledRlvaNoticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
            }
            host.shortcutOutfitEquipCoordinator.launchEquip(folderId = folderId, awaitWearablesSync = false).join()
            val disabledRlvaNotice = disabledRlvaNoticeDeferred.await()
            assertNotEquals(
                "Disabling RLVa must not emit the RLVa inventory-locked notice",
                expectedLockedNotice,
                disabledRlvaNotice.text,
            )
        } finally {
            host.logoutJob?.cancel()
            host.close()
        }
    }
}

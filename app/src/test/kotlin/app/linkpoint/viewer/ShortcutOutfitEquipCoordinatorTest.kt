package app.linkpoint.viewer

import app.linkpoint.viewer.host.R as ViewerHostR
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import app.linkpoint.viewer.ui.InventoryActionLogic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
}

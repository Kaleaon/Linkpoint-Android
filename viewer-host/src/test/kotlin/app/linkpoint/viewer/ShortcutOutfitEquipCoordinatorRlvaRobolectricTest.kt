package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ShortcutOutfitEquipCoordinatorRlvaRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { key ->
                if (key == ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE) {
                    android.R.string.cancel
                } else {
                    android.R.string.ok
                }
            },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        Dispatchers.resetMain()
    }

    private fun createHost(prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app = app, prefs = Prefs(sp)).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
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
            formatOutcome = { FormattedOutfitActionOutcome(message = "failed", isError = true) },
            postErrorNotice = { postedNotices += it },
            canOpenInventory = { false },
            formatInventoryLockedNotice = { lockedMessage },
        )

        coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = false).join()

        assertEquals(0, wearCalls.get())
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
            formatOutcome = { FormattedOutfitActionOutcome(message = "failed", isError = true) },
            postErrorNotice = { postedNotices += it },
            canOpenInventory = { inventoryAllowed.get() },
            formatInventoryLockedNotice = { lockedMessage },
        )

        val job = coordinator.launchEquip(UUID.randomUUID(), awaitWearablesSync = true)
        runCurrent()
        assertEquals(0, wearCalls.get())
        assertTrue(postedNotices.isEmpty())

        inventoryAllowed.set(false)
        val _ = syncGate.complete(true)
        job.join()

        assertEquals(0, wearCalls.get())
        assertEquals(listOf(lockedMessage), postedNotices)
    }

    @Test
    fun viewerHostBlocksLauncherAndPendingOutfitShortcutsUnderShowInvAndAllowsWhenRlvaDisabled() = runTest {
        val expectedLockedNotice = LocalizedContextProvider.wrap(app).getString(android.R.string.cancel)
        val host = createHost("viewer_host_shortcut_rlva_showinv")
        val folderId = UUID.randomUUID()
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000022")

        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(controllerId, "Collar", "@showinv=n")

        // 1. Connected LauncherShortcutAction.EquipOutfit -> blocked with localized notice, no outfit wear recorded.
        val launcherNoticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
        }
        host.handleLauncherShortcut(
            LauncherShortcutAction.EquipOutfit(
                folderId = folderId,
                outfitName = "Evening Wear",
            ),
        )
        val launcherNotice = launcherNoticeDeferred.await()
        assertEquals(expectedLockedNotice, launcherNotice.text)
        assertTrue(launcherNotice.expectedUserError)
        assertFalse(host.shortcutOutfitEquipCoordinator.isActive)
        assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())

        // 2. Direct shortcutOutfitEquipCoordinator (used by EventReadyKitCoordinator) -> blocked with localized notice.
        val coordinatorNoticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
        }
        host.shortcutOutfitEquipCoordinator.launchEquip(folderId = folderId, awaitWearablesSync = false).join()
        val coordinatorNotice = coordinatorNoticeDeferred.await()
        assertEquals(expectedLockedNotice, coordinatorNotice.text)
        assertTrue(coordinatorNotice.expectedUserError)
        assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())

        // 3. PendingShortcutAction.EquipOutfit flushed on connect while @showinv=n is active -> blocked cleanly.
        host.pendingShortcutAction.value = PendingShortcutAction.EquipOutfit(
            folderId = folderId,
            outfitName = "Evening Wear",
        )
        val pendingNoticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            host.session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
        }
        host.flushPendingInboundActionsOnConnect()
        val pendingNotice = pendingNoticeDeferred.await()
        assertEquals(expectedLockedNotice, pendingNotice.text)
        assertTrue(pendingNotice.expectedUserError)
        assertFalse(host.shortcutOutfitEquipCoordinator.isActive)
        assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())

        // 4. Disabling RLVa lifts the @showinv=n guard even when the restriction remains recorded in session.rlva.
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
    }
}

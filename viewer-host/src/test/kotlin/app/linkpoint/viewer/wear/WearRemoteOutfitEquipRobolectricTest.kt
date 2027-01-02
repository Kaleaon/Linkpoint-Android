package app.linkpoint.viewer.wear

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearOutfitSwitchState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import com.google.android.gms.wearable.DataMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WearRemoteOutfitEquipRobolectricTest {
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
                if (key == ViewerHostStringKey.OUTFITS_ACTION_FAILED) {
                    android.R.string.untitled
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
        WearPresencePublisher.resetForTesting()
        WearCompanionPublisher.resetForTesting()
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        Dispatchers.resetMain()
    }

    private fun createHost(prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences("${prefsName}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app = app, prefs = Prefs(sp)).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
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

    private fun installRecordingGateway(): Pair<MutableList<Pair<String, DataMap>>, MutableStateFlow<Int>> {
        val dispatched = Collections.synchronizedList(mutableListOf<Pair<String, DataMap>>())
        val dispatchedVersion = MutableStateFlow(0)
        WearPresencePublisher.resetForTesting()
        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, _ ->
            val _ = dispatched.add(path to dataMap)
            dispatchedVersion.update { it + 1 }
        }
        WearPresencePublisher.markWatchConnected()
        return dispatched to dispatchedVersion
    }

    @Test
    fun successRecordsWearHistoryEmitsNoErrorNoticeRepublishesAndReturnsTrue() = runTest {
        val (dispatched, dispatchedVersion) = installRecordingGateway()
        val host = createHost("wear_outfit_success")
        val folderId = UUID.randomUUID()
        val parentId = UUID.randomUUID()

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_inventory",
            InventoryState(
                folders = mapOf(
                    folderId to InventoryFolder(
                        id = folderId,
                        parentId = parentId,
                        name = "Cyberpunk Jacket",
                        typeDefault = 47,
                        version = 1,
                    ),
                ),
            ),
        )

        val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            host.session.notices.collect { notices += it }
        }
        val beforePublish = synchronized(dispatched) { dispatched.size }

        val result = executeRemoteWearOutfit(
            context = app,
            host = host,
            folderId = folderId,
            replace = true,
            wearOutfit = { id, shouldReplace ->
                assertEquals(folderId, id)
                assertTrue(shouldReplace)
                OutfitActionResult.Success(itemCount = 4, detail = "Applied outfit")
            },
        )

        assertTrue(result)
        val history = host.outfitWearHistoryByFolder.value[folderId]
        assertNotNull("Successful Wear OS equip must record wear history", history)
        assertEquals(1, history?.wearCount)
        assertEquals(
            "Cyberpunk Jacket",
            host.outfitLookbookStore.loadOutfitMetadata(host.activeAccountKey())
                .firstOrNull { it.folderId == folderId }
                ?.name,
        )
        assertTrue("Successful Wear OS equip must not emit error notices", notices.filterIsInstance<ViewerNotice.Error>().isEmpty())

        val _ = dispatchedVersion.awaitState(timeoutMs = 3_000L, what = "republish saved outfits on success") {
            synchronized(dispatched) {
                dispatched.drop(beforePublish).count { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH } >= 2
            }
        }
        val publishedSnapshots = synchronized(dispatched) {
            dispatched.drop(beforePublish)
                .filter { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
                .map { WearCompanionDataMapCodec.outfitsFromDataMap(it.second) }
        }
        assertEquals(WearOutfitSwitchState.SWITCHING, publishedSnapshots.first().switchState)
        assertEquals(folderId.toString(), publishedSnapshots.first().pendingOutfitId)
        assertEquals(WearOutfitSwitchState.APPLIED, publishedSnapshots.last().switchState)
        assertEquals(folderId.toString(), publishedSnapshots.last().pendingOutfitId)
        collectJob.cancel()
    }

    @Test
    fun unnotifiedFailuresPostOneLocalizedErrorNoticeSkipHistoryRepublishAndReturnFalse() = runTest {
        val (dispatched, dispatchedVersion) = installRecordingGateway()
        val host = createHost("wear_outfit_unnotified_failure")
        val folderId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        val errorNotices = Collections.synchronizedList(mutableListOf<ViewerNotice.Error>())
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            host.session.notices.collect { notice ->
                if (notice is ViewerNotice.Error) errorNotices += notice
            }
        }

        // 1. Explicit unnotified failure reason (e.g. empty, non-wearable, unsynced, or duplicate library copy).
        val beforeFirst = synchronized(dispatched) { dispatched.size }
        val emptyResult = executeRemoteWearOutfit(
            context = app,
            host = host,
            folderId = folderId,
            replace = true,
            wearOutfit = { _, _ -> OutfitActionResult.Failed("Outfit folder is empty") },
        )

        assertFalse(emptyResult)
        assertTrue("Failed Wear OS equip must not record wear history", host.outfitWearHistoryByFolder.value.isEmpty())
        assertEquals(1, errorNotices.size)
        assertEquals("Outfit folder is empty", errorNotices.single().text)
        assertTrue(errorNotices.single().expectedUserError)
        val _ = dispatchedVersion.awaitState(timeoutMs = 3_000L, what = "republish saved outfits on failure") {
            synchronized(dispatched) {
                dispatched.drop(beforeFirst).count { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH } >= 2
            }
        }
        val firstFailureSnapshot = synchronized(dispatched) {
            dispatched.drop(beforeFirst)
                .last { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
                .let { WearCompanionDataMapCodec.outfitsFromDataMap(it.second) }
        }
        assertEquals(WearOutfitSwitchState.FAILED, firstFailureSnapshot.switchState)
        assertEquals("Outfit folder is empty", firstFailureSnapshot.statusMessage)

        // 2. Blank unnotified failure reason falls back to localized OUTFITS_ACTION_FAILED string.
        val beforeSecond = synchronized(dispatched) { dispatched.size }
        val blankResult = executeRemoteWearOutfit(
            context = app,
            host = host,
            folderId = folderId,
            replace = false,
            wearOutfit = { _, _ -> OutfitActionResult.Failed("") },
        )

        assertFalse(blankResult)
        assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())
        assertEquals(2, errorNotices.size)
        assertEquals(app.getString(android.R.string.untitled), errorNotices.last().text)
        assertTrue(errorNotices.last().expectedUserError)
        val _ = dispatchedVersion.awaitState(timeoutMs = 3_000L, what = "republish saved outfits on blank failure") {
            synchronized(dispatched) {
                dispatched.drop(beforeSecond).any { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
        }
        collectJob.cancel()
    }

    @Test
    fun preNotifiedFailureSkipsDuplicateNoticeSkipsHistoryRepublishesAndReturnsFalse() = runTest {
        val (dispatched, dispatchedVersion) = installRecordingGateway()
        val host = createHost("wear_outfit_prenotified_failure")
        val folderId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        val errorNotices = Collections.synchronizedList(mutableListOf<ViewerNotice.Error>())
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            host.session.notices.collect { notice ->
                if (notice is ViewerNotice.Error) errorNotices += notice
            }
        }
        val beforePublish = synchronized(dispatched) { dispatched.size }

        val result = executeRemoteWearOutfit(
            context = app,
            host = host,
            folderId = folderId,
            replace = true,
            wearOutfit = { _, _ -> OutfitActionResult.NotConnected },
        )

        assertFalse(result)
        assertTrue("Pre-notified failure must not record wear history", host.outfitWearHistoryByFolder.value.isEmpty())
        assertTrue("Pre-notified failure must not post a duplicate error notice", errorNotices.isEmpty())
        val _ = dispatchedVersion.awaitState(timeoutMs = 3_000L, what = "republish saved outfits on pre-notified failure") {
            synchronized(dispatched) {
                dispatched.drop(beforePublish).any { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
        }
        collectJob.cancel()
    }

    @Test
    fun privacyShieldBlocksWearOutfitSkipsHistoryAndRepublishesEmptyOutfits() = runTest {
        val (dispatched, dispatchedVersion) = installRecordingGateway()
        val host = createHost("wear_outfit_privacy_shield")
        val folderId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.setPrivacyShieldManualEnabled(true)

        val errorNotices = Collections.synchronizedList(mutableListOf<ViewerNotice.Error>())
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            host.session.notices.collect { notice ->
                if (notice is ViewerNotice.Error) errorNotices += notice
            }
        }
        val beforePublish = synchronized(dispatched) { dispatched.size }
        var wearCalled = false

        val result = executeRemoteWearOutfit(
            context = app,
            host = host,
            folderId = folderId,
            replace = true,
            wearOutfit = { _, _ ->
                wearCalled = true
                OutfitActionResult.Success()
            },
        )

        assertFalse(result)
        assertFalse(wearCalled)
        assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())
        assertTrue(errorNotices.isEmpty())
        val _ = dispatchedVersion.awaitState(timeoutMs = 3_000L, what = "republish redacted outfits under privacy shield") {
            synchronized(dispatched) {
                dispatched.drop(beforePublish).any { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
        }
        val latestPublish = synchronized(dispatched) {
            dispatched.drop(beforePublish).last { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
        }
        val publishedSnapshot = WearCompanionDataMapCodec.outfitsFromDataMap(latestPublish.second)
        assertNull(publishedSnapshot.activeOutfitId)
        assertTrue(publishedSnapshot.outfits.isEmpty())
        assertEquals(WearOutfitSwitchState.IDLE, publishedSnapshot.switchState)
        assertNull(publishedSnapshot.pendingOutfitId)
        assertNull(publishedSnapshot.statusMessage)
        collectJob.cancel()
    }

    @Test
    fun handleWearSavedOutfitRejectsWhenOutfitMutationBusy() {
        val host = createHost("wear_outfit_busy_guard")
        val folderId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_isOutfitMutationBusy", true)

        var triggered = false
        val accepted = handleWearSavedOutfit(
            context = app,
            host = host,
            folderId = folderId.toString(),
            replace = true,
            onTriggerWearOutfit = { _, _ -> triggered = true },
        )

        assertFalse(accepted)
        assertFalse(triggered)
    }

    @Test
    fun rlvaBusyAndExceptionFailuresPublishFailedStateWithNonEmptyMessage() = runTest {
        val (dispatched, dispatchedVersion) = installRecordingGateway()
        val host = createHost("wear_outfit_rlva_busy_exception")
        val folderId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        val cases: List<suspend (UUID, Boolean) -> OutfitActionResult> = listOf(
            { _, _ -> OutfitActionResult.BlockedByRlva("Outfit changes locked by RLVa") },
            { _, _ -> OutfitActionResult.Failed("Outfit swap already in progress") },
            { _, _ -> throw IllegalStateException("COF write failed") },
        )

        for (wearAction in cases) {
            val before = synchronized(dispatched) { dispatched.size }
            val result = executeRemoteWearOutfit(
                context = app,
                host = host,
                folderId = folderId,
                replace = true,
                wearOutfit = wearAction,
            )
            assertFalse(result)
            val _ = dispatchedVersion.awaitState(timeoutMs = 3_000L, what = "publish switching and failed snapshots") {
                synchronized(dispatched) {
                    dispatched.drop(before).count { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH } >= 2
                }
            }
            val latest = synchronized(dispatched) {
                dispatched.drop(before)
                    .last { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
                    .let { WearCompanionDataMapCodec.outfitsFromDataMap(it.second) }
            }
            assertEquals(WearOutfitSwitchState.FAILED, latest.switchState)
            assertEquals(folderId.toString(), latest.pendingOutfitId)
            assertTrue("Expected non-empty statusMessage on FAILED", !latest.statusMessage.isNullOrBlank())
        }
    }

    @Test
    fun cancellationExceptionRethrowsSkipsHistoryAndStillRepublishesSavedOutfits() = runTest {
        val (dispatched, dispatchedVersion) = installRecordingGateway()
        val host = createHost("wear_outfit_cancellation")
        val folderId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val beforePublish = synchronized(dispatched) { dispatched.size }

        try {
            val _ = executeRemoteWearOutfit(
                context = app,
                host = host,
                folderId = folderId,
                replace = true,
                wearOutfit = { _, _ -> throw CancellationException("cancelled") },
            )
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected.
        }

        assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())
        val _ = dispatchedVersion.awaitState(timeoutMs = 3_000L, what = "republish saved outfits in finally on cancellation") {
            synchronized(dispatched) {
                dispatched.drop(beforePublish).any { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
            }
        }
    }
}

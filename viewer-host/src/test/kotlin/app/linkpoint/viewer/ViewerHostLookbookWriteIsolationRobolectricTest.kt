package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.upsertSavedAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostLookbookWriteIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("lookbook_isolation_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { host ->
            host.webViewStorage.backend = FakeWebViewProfileBackend(multiProfileSupported = true)
            createdHosts += host
        }
    }

    private fun setSessionConnected(host: ViewerHost, selfId: UUID) {
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking")
        selfIdField.isAccessible = true
        selfIdField.set(host.session, selfId)

        val stateField = host.session.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED

        host.session.scene.putObject(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.45f, 0.6f, 1.8f),
            ),
        )
    }

    private fun setActiveSessionGrid(host: ViewerHost, gridKey: String, residentName: String) {
        val gridField = ViewerHost::class.java.getDeclaredField("activeSessionGridKey")
        gridField.isAccessible = true
        gridField.set(host, gridKey)

        val residentField = ViewerHost::class.java.getDeclaredField("activeSessionResidentName")
        residentField.isAccessible = true
        residentField.set(host, residentName)
    }

    @Test
    fun gridSwitchDuringSnapshotDelayDoesNotWriteIntoNewGridNamespace() = runBlocking {
        val host = createHost("grid_switch_delay")
        val selfId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val residentName = "Alice Resident"

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = residentName
        setActiveSessionGrid(host, Grid.AGNI.key, residentName)
        setSessionConnected(host, selfId)

        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, residentName)
        val aditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, residentName)
        val agniGridKey = host.prefs.canonicalGridCacheKey(Grid.AGNI.key)

        val snapshotJob = host.scheduleOutfitAppearanceSnapshotCapture(
            folderId = folderId,
            accountScope = agniScope,
            canonicalGridKey = agniGridKey,
            delayMs = 200L,
        )

        // Simulate switching grids before the debounce delay finishes.
        delay(40L)
        host.prefs.gridKey = Grid.ADITI.key
        setActiveSessionGrid(host, Grid.ADITI.key, residentName)

        withTimeout(5_000L) {
            snapshotJob.join()
        }

        assertFalse(
            "Delayed snapshot from Agni must never write into Aditi namespace",
            host.outfitLookbookStore.hasAppearanceSnapshot(aditiScope, folderId),
        )
        assertFalse(
            "Delayed snapshot must be dropped once active grid switched away from Agni",
            host.outfitLookbookStore.hasAppearanceSnapshot(agniScope, folderId),
        )
    }

    @Test
    fun clearActiveGridCachesCancelsPendingLookbookJobsForActiveGrid() = runBlocking {
        val host = createHost("clear_active_grid")
        val activeGridKey = host.activeGridCacheKey.value
        val activeScope = host.prefs.canonicalAccountScope(activeGridKey, "Alice Resident")
        val otherScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Alice Resident")

        val activeStarted = CompletableDeferred<Unit>()
        val otherStarted = CompletableDeferred<Unit>()
        val activeJob = host.trackLookbookWriteJob(activeScope) {
            val _ = activeStarted.complete(Unit)
            awaitCancellation()
        }
        val otherJob = host.trackLookbookWriteJob(otherScope) {
            val _ = otherStarted.complete(Unit)
            awaitCancellation()
        }

        withTimeout(5_000L) {
            activeStarted.await()
            otherStarted.await()
        }

        host.clearAllCaches()
        val _ = withTimeout(5_000L) {
            host.cacheOperationState.first { it !is CacheOperationState.Idle && it !is CacheOperationState.Running }
        }

        assertTrue("Active grid lookbook write job must be cancelled", activeJob.isCancelled)
        assertTrue("Unrelated grid lookbook write job must remain active", otherJob.isActive)
        otherJob.cancel()
    }

    @Test
    fun clearAllGridCachesCancelsAllPendingLookbookJobs() = runBlocking {
        val host = createHost("clear_all_grids")
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val aditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Bob Resident")

        val agniStarted = CompletableDeferred<Unit>()
        val aditiStarted = CompletableDeferred<Unit>()
        val agniJob = host.trackLookbookWriteJob(agniScope) {
            val _ = agniStarted.complete(Unit)
            awaitCancellation()
        }
        val aditiJob = host.trackLookbookWriteJob(aditiScope) {
            val _ = aditiStarted.complete(Unit)
            awaitCancellation()
        }

        withTimeout(5_000L) {
            agniStarted.await()
            aditiStarted.await()
        }

        host.clearAllGridCaches()
        val _ = withTimeout(5_000L) {
            host.cacheOperationState.first { it !is CacheOperationState.Idle && it !is CacheOperationState.Running }
        }

        assertTrue("Agni lookbook write job must be cancelled by clearAllGridCaches", agniJob.isCancelled)
        assertTrue("Aditi lookbook write job must be cancelled by clearAllGridCaches", aditiJob.isCancelled)
    }

    @Test
    fun clearGridCacheForInactiveGridCancelsOnlyTargetGridLookbookJobs() = runBlocking {
        val host = createHost("clear_inactive_grid")
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val aditiScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Alice Resident")

        val agniStarted = CompletableDeferred<Unit>()
        val aditiStarted = CompletableDeferred<Unit>()
        val agniJob = host.trackLookbookWriteJob(agniScope) {
            val _ = agniStarted.complete(Unit)
            awaitCancellation()
        }
        val aditiJob = host.trackLookbookWriteJob(aditiScope) {
            val _ = aditiStarted.complete(Unit)
            awaitCancellation()
        }

        withTimeout(5_000L) {
            agniStarted.await()
            aditiStarted.await()
        }

        host.clearGridCache(Grid.ADITI.key)
        val _ = withTimeout(5_000L) {
            host.cacheOperationState.first { it !is CacheOperationState.Idle && it !is CacheOperationState.Running }
        }

        assertTrue("Inactive target grid lookbook write job must be cancelled", aditiJob.isCancelled)
        assertTrue("Active grid lookbook write job must remain active", agniJob.isActive)
        agniJob.cancel()
    }

    @Test
    fun deleteCustomGridCancelsPendingLookbookJobsBeforeClearing() = runBlocking {
        val host = createHost("delete_custom_grid")
        val customGrid = Grid(
            key = "custom_cancel_grid",
            label = "Cancel Grid",
            loginUrl = "https://cancel-grid.example.test/login",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()

        val customScope = host.prefs.canonicalAccountScope(customGrid.key, "Custom Alice")
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Agni Alice")

        val customStarted = CompletableDeferred<Unit>()
        val agniStarted = CompletableDeferred<Unit>()
        val customJob = host.trackLookbookWriteJob(customScope) {
            val _ = customStarted.complete(Unit)
            awaitCancellation()
        }
        val agniJob = host.trackLookbookWriteJob(agniScope) {
            val _ = agniStarted.complete(Unit)
            awaitCancellation()
        }

        withTimeout(5_000L) {
            customStarted.await()
            agniStarted.await()
        }

        host.deleteCustomGrid(customGrid.key)
        val _ = withTimeout(5_000L) {
            host.cacheOperationState.first { it !is CacheOperationState.Idle && it !is CacheOperationState.Running }
        }

        assertTrue(
            "Custom grid lookbook write job must be cancelled by deleteCustomGrid",
            customJob.isCancelled,
        )
        assertTrue(
            "Unrelated Agni lookbook write job must remain active",
            agniJob.isActive,
        )
        assertEquals(GridCacheKey.fromGrid(customGrid), GridCacheKey.fromGrid(customGrid))
        agniJob.cancel()
    }

    @Test
    fun removeSavedAccountCancelsPendingLookbookJobsForRemovedAccountOnly() = runBlocking {
        val host = createHost("remove_saved_account")
        val aliceProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobProfile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val _ = host.prefs.upsertSavedAccount(aliceProfile)
        val _ = host.prefs.upsertSavedAccount(bobProfile)

        val aliceScope = host.prefs.canonicalAccountScope(aliceProfile.gridKey, aliceProfile.residentName)
        val bobScope = host.prefs.canonicalAccountScope(bobProfile.gridKey, bobProfile.residentName)

        val aliceStarted = CompletableDeferred<Unit>()
        val bobStarted = CompletableDeferred<Unit>()
        val aliceJob = host.trackLookbookWriteJob(aliceScope) {
            val _ = aliceStarted.complete(Unit)
            awaitCancellation()
        }
        val bobJob = host.trackLookbookWriteJob(bobScope) {
            val _ = bobStarted.complete(Unit)
            awaitCancellation()
        }

        withTimeout(5_000L) {
            aliceStarted.await()
            bobStarted.await()
        }

        host.removeSavedAccount(aliceProfile, alsoClearPassword = false)

        assertTrue("Removed account lookbook write job must be cancelled", aliceJob.isCancelled)
        assertTrue("Other account lookbook write job must remain active", bobJob.isActive)
        bobJob.cancel()
    }

    @Test
    fun staleMetadataSyncDoesNotUpdateUiStateWhenEpochInvalidated() = runBlocking {
        val host = createHost("stale_metadata_ui")
        val scope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Stale Meta Alice")
        val folderId = UUID.randomUUID()
        val entries = listOf(
            CachedOutfitMetadata(
                folderId = folderId,
                name = "Should Not Persist",
                itemCount = 5,
                tags = listOf(OutfitTag(OutfitTagFacet.STYLE, "Gothic")),
            ),
        )

        host.outfitTagsByFolder.value = emptyMap()
        val revisionBefore = host.outfitThumbnailRevision.value

        val gate = CompletableDeferred<Unit>()
        val capturedEpoch = host.outfitLookbookStore.currentWriteEpoch(scope)
        val staleJob = host.trackLookbookWriteJob(scope) {
            gate.await()
            val merged = host.outfitLookbookStore.syncOutfitMetadataPreservingTagsOrNull(
                accountScope = scope,
                entries = entries,
                expectedEpoch = capturedEpoch,
            )
            if (merged != null) {
                host.outfitTagsByFolder.value = merged.associate { it.folderId to it.tags }
                host.outfitThumbnailRevision.value += 1L
            }
        }

        // Clear account directly (simulating epoch invalidation before write commits).
        val _ = host.outfitLookbookStore.clearAccount(scope)
        val _ = gate.complete(Unit)
        withTimeout(5_000L) {
            staleJob.join()
        }

        assertTrue("Stale metadata sync must not populate outfitTagsByFolder", host.outfitTagsByFolder.value.isEmpty())
        assertEquals("Stale metadata sync must not bump outfitThumbnailRevision", revisionBefore, host.outfitThumbnailRevision.value)
        assertTrue("Stale metadata sync must not persist metadata to prefs", host.outfitLookbookStore.loadOutfitMetadata(scope).isEmpty())
    }
}

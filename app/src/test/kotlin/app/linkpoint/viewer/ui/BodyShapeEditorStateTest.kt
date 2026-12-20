package app.linkpoint.viewer.ui

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BodyShapeEditorStateTest {

    @Test
    fun applyShapePreviewToSceneStoreSeedsZeroVersionsAndAllowsAuthoritativeCofVersionZero() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val previewParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 190.toByte()
        }

        // Before any server AvatarAppearance arrives, local shape preview seeds cofVersion = 0 and appearanceVersion = 0.
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = previewParams,
        )

        val previewState = scene.avatarAppearance(selfId)
        assertNotNull(previewState)
        assertEquals(0, previewState!!.cofVersion)
        assertEquals(0, previewState.appearanceVersion)
        assertFalse(previewState.authoritativeAppearanceReceived)

        // Subsequent authoritative server AvatarAppearance with cofVersion = 0 and monotonic check enabled must apply.
        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 145.toByte()
        }
        val applied = scene.applyAvatarAppearance(
            avatarId = selfId,
            textureEntryBytes = ByteArray(0),
            visualParams = serverParams,
            appearanceVersion = 0,
            cofVersion = 0,
            hoverHeight = Vec3(0f, 0f, 0.10f),
            authoritative = true,
            enforceMonotonicCofVersion = true,
        )
        assertTrue(applied)

        val serverState = scene.avatarAppearance(selfId)!!
        assertTrue(serverState.authoritativeAppearanceReceived)
        assertEquals(0, serverState.cofVersion)
        assertEquals(145.toByte(), serverState.visualParams[VisualParams.IDX_HEIGHT])
        assertEquals(0.10f, serverState.hoverHeight.z, 1e-5f)
    }

    @Test
    fun applyShapePreviewToSceneStorePreservesExistingAuthoritativeVersions() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val serverParams = VisualParams.defaultParams()

        assertTrue(
            scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = serverParams,
                appearanceVersion = 3,
                cofVersion = 7,
                hoverHeight = Vec3.ZERO,
                authoritative = true,
                enforceMonotonicCofVersion = true,
            ),
        )

        val previewParams = serverParams.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 200.toByte()
        }
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = previewParams,
        )

        val afterPreview = scene.avatarAppearance(selfId)!!
        assertTrue(afterPreview.authoritativeAppearanceReceived)
        assertEquals(3, afterPreview.appearanceVersion)
        assertEquals(7, afterPreview.cofVersion)
        assertEquals(200.toByte(), afterPreview.visualParams[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun applyShapePreviewToSceneStoreKeepsGridHoverSeparateFromShapeHoverSliderEdits() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val baseParams = VisualParams.defaultParams()

        assertTrue(
            scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = baseParams,
                appearanceVersion = 2,
                cofVersion = 4,
                hoverHeight = Vec3(0f, 0f, 0.30f),
                authoritative = true,
            ),
        )

        val raisedParams = VisualParams.writeSlider(baseParams, hoverSpec, 0.75f)
        val expectedShapeHover = VisualParams.hoverHeightZ(raisedParams)
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = raisedParams,
            activeGridHoverZ = 0.30f,
            editedSpec = hoverSpec,
        )

        val previewState = scene.avatarAppearance(selfId)!!
        assertEquals(
            "Live Shape Hover preview must preserve Grid Hover in SceneStore.hoverHeight",
            0.30f,
            previewState.hoverHeight.z,
            1e-5f,
        )
        assertEquals(
            "Live Shape Hover preview must write IDX_HOVER into visualParams",
            expectedShapeHover,
            VisualParams.decode(previewState.visualParams).shapeHoverZ,
            1e-5f,
        )
        assertEquals(
            "Effective hover must combine Grid Hover and previewed Shape Hover",
            0.30f + expectedShapeHover,
            VisualParams.effectiveHoverHeightZ(previewState),
            1e-5f,
        )
    }

    @Test
    fun bodyShapeEditorStateRetainsSyncPendingAndDirtyWhenBackgroundBakeCancelsDuringActiveShapeSave(): Unit = runBlocking {
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 33 }
        val baseParams = VisualParams.defaultParams()
        val initial = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = UUID.randomUUID(),
                visualParams = baseParams,
                revision = 1L,
            ),
        )
        val edited = initial.onSliderChanged(heightSpec, 0.85f)
        assertTrue("Edited shape draft must be dirty", edited.dirty)

        var state = edited
        val bgBakeStarted = CompletableDeferred<Unit>()
        val bgBakeCancelled = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = AppearanceBakeCoordinator(
                http = object : Http {
                    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        val _ = bgBakeStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            val _ = bgBakeCancelled.complete(Unit)
                        }
                    }
                },
                scope = scope,
                cofVersionProvider = { 1 },
                refreshCof = { 1 },
                sendLegacyAppearance = {},
                isConnected = { true },
                debounceMs = 0L,
                retryBaseDelayMs = 0L,
                onBakeState = { syncState ->
                    state = state.onSyncStateChanged(syncState)
                },
            )
            val _ = coordinator.configureRegion("http://sim.test/caps/update-appearance")

            // Start an in-flight background SSA bake, then begin an explicit shape save.
            coordinator.requestSync(immediate = true)
            bgBakeStarted.await()

            state = state.onSyncStarted(saveAsNew = false)
            coordinator.cancelPendingBackgroundBake()
            bgBakeCancelled.await()

            // Cancelled background bake must not emit Idle or Succeeded into BodyShapeEditorState.
            state = state.onSyncStateChanged(AppearanceSyncState.Uploading())
            assertTrue("Uploading must retain syncPending after background bake cancellation", state.syncPending)
            assertTrue("Uploading must retain dirty after background bake cancellation", state.dirty)

            state = state.onSyncStateChanged(AppearanceSyncState.Baking())
            assertTrue("Baking must retain syncPending", state.syncPending)
            assertTrue("Baking must retain dirty", state.dirty)

            // Pre-upload failure clears syncPending so the user can retry while preserving unsaved dirty edits.
            val afterUploadFailure = state.onSyncStateChanged(
                AppearanceSyncState.Failed(
                    failureReason = app.linkpoint.core.model.AppearanceSyncFailureReason.SaveShapeFailed(
                        isNewShape = false,
                        detail = "Upload failed",
                    ),
                    retryable = true,
                    persisted = false,
                ),
            )
            assertFalse("Pre-upload failure clears syncPending for retry", afterUploadFailure.syncPending)
            assertTrue("Pre-upload failure must preserve dirty unsaved edits", afterUploadFailure.dirty)

            // Only Succeeded for the active save reconciles dirty edits.
            val afterSucceeded = state.onSyncStateChanged(
                AppearanceSyncState.Succeeded(app.linkpoint.core.model.AppearanceSyncSuccessReason.SavedAndSyncedShape),
            )
            assertFalse("Succeeded reconciles syncPending", afterSucceeded.syncPending)
            assertFalse("Succeeded reconciles dirty state", afterSucceeded.dirty)
        } finally {
            scope.cancel()
        }
    }
}

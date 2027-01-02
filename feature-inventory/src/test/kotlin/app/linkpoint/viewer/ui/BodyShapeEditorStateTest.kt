package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BodyShapeEditorStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val scope = liveIoTestScope()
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

    @Test
    fun saveAsNewRetryRequestIsRetainedOnPrePersistenceFailureAndReplacedByInPlaceSave() {
        val avatarId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 33 }
        val edited = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        ).onSliderChanged(heightSpec, 0.85f)

        val startedSaveAsNew = edited.onSyncStarted(saveAsNew = true, newShapeName = "Custom Shape")
        assertTrue(startedSaveAsNew.syncPending)
        assertTrue(startedSaveAsNew.syncSaveAsNewPending)
        assertEquals(
            ShapeSyncRetryRequest(saveAsNew = true, newShapeName = "Custom Shape"),
            startedSaveAsNew.shapeSyncRetryRequest,
        )

        // Pre-persistence Failed clears syncPending/syncSaveAsNewPending while preserving retry intent.
        val afterPrePersistenceFailed = startedSaveAsNew.onSyncStateChanged(
            AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.SaveShapeFailed(
                    isNewShape = true,
                    detail = "Upload timed out",
                ),
                retryable = true,
                persisted = false,
            ),
        )
        assertFalse(afterPrePersistenceFailed.syncPending)
        assertFalse(afterPrePersistenceFailed.syncSaveAsNewPending)
        assertTrue(afterPrePersistenceFailed.dirty)
        assertEquals(
            ShapeSyncRetryRequest(saveAsNew = true, newShapeName = "Custom Shape"),
            afterPrePersistenceFailed.shapeSyncRetryRequest,
        )

        // onSyncFinishedWithError also clears pending flags while preserving retry intent.
        val afterSyncFinishedWithError = startedSaveAsNew.onSyncFinishedWithError()
        assertFalse(afterSyncFinishedWithError.syncPending)
        assertFalse(afterSyncFinishedWithError.syncSaveAsNewPending)
        assertEquals(
            ShapeSyncRetryRequest(saveAsNew = true, newShapeName = "Custom Shape"),
            afterSyncFinishedWithError.shapeSyncRetryRequest,
        )

        // equals and hashCode must distinguish states with different retry intents.
        val withoutRetryIntent = afterPrePersistenceFailed.copy(shapeSyncRetryRequest = null)
        assertNotEquals(afterPrePersistenceFailed, withoutRetryIntent)
        assertNotEquals(afterPrePersistenceFailed.hashCode(), withoutRetryIntent.hashCode())

        // Starting an in-place save after a failed Save as New replaces the stored retry intent.
        val startedInPlace = afterPrePersistenceFailed.onSyncStarted(saveAsNew = false)
        assertTrue(startedInPlace.syncPending)
        assertFalse(startedInPlace.syncSaveAsNewPending)
        assertEquals(
            ShapeSyncRetryRequest(saveAsNew = false, newShapeName = null),
            startedInPlace.shapeSyncRetryRequest,
        )
    }

    @Test
    fun saveAsNewRetryRequestClearsOnTerminalCancelRevertDiscardSaveResetAndAvatarSwitch() {
        val avatarA = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val avatarB = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        val shapeId = UUID.fromString("cccccccc-3333-4333-8333-333333333333")
        val skinId = UUID.fromString("dddddddd-4444-4444-8444-444444444444")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 33 }
        val appearanceA = AvatarAppearanceState(
            avatarId = avatarA,
            visualParams = VisualParams.defaultParams(),
            revision = 1L,
        )
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Base Shape")
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin")

        val baseStarted = BodyShapeEditorState.initial(appearanceA)
            .onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, baseSkin, skinId)
            .onSliderChanged(heightSpec, 0.80f, shapeId)
            .onSyncStarted(saveAsNew = true, newShapeName = "Hero Shape")
        val failedRetryable = baseStarted.onSyncFinishedWithError()
        assertEquals(
            ShapeSyncRetryRequest(saveAsNew = true, newShapeName = "Hero Shape"),
            failedRetryable.shapeSyncRetryRequest,
        )

        // Succeeded clears retry intent (both when syncPending is true and when already cleared).
        assertNull(baseStarted.onSyncStateChanged(AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape)).shapeSyncRetryRequest)
        assertNull(failedRetryable.onSyncStateChanged(AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape)).shapeSyncRetryRequest)

        // Post-persistence Failed(persisted = true) clears retry intent.
        val persistedFailure = AppearanceSyncState.Failed(
            failureReason = AppearanceSyncFailureReason.ShapeUploadedBakeFailed,
            retryable = true,
            persisted = true,
        )
        assertNull(baseStarted.onSyncStateChanged(persistedFailure).shapeSyncRetryRequest)
        assertNull(failedRetryable.onSyncStateChanged(persistedFailure).shapeSyncRetryRequest)

        // Idle cancellation clears syncPending, syncSaveAsNewPending, and retry intent.
        val cancelled = baseStarted.onSyncStateChanged(AppearanceSyncState.Idle)
        assertFalse(cancelled.syncPending)
        assertFalse(cancelled.syncSaveAsNewPending)
        assertNull(cancelled.shapeSyncRetryRequest)

        // Saving a non-shape wearable preserves shape retry intent; saving SHAPE clears it.
        val afterSkinSaved = failedRetryable.onWearableSaved(WearableType.SKIN, baseSkin, skinId)
        assertEquals(failedRetryable.shapeSyncRetryRequest, afterSkinSaved.shapeSyncRetryRequest)
        val afterShapeSaved = failedRetryable.onWearableSaved(WearableType.SHAPE, baseShape, shapeId)
        assertNull(afterShapeSaved.shapeSyncRetryRequest)

        // Discarding a non-shape wearable preserves shape retry intent; discarding SHAPE clears it.
        val afterSkinDiscarded = failedRetryable.onWearableDiscarded(WearableType.SKIN, skinId)
        assertEquals(failedRetryable.shapeSyncRetryRequest, afterSkinDiscarded.shapeSyncRetryRequest)
        val afterShapeDiscarded = failedRetryable.onWearableDiscarded(WearableType.SHAPE, shapeId)
        assertNull(afterShapeDiscarded.shapeSyncRetryRequest)

        // Revert and Discard All clear retry intent.
        assertNull(failedRetryable.onRevert().shapeSyncRetryRequest)
        assertNull(failedRetryable.onDiscardAll().shapeSyncRetryRequest)

        // AppearanceDraftController reset and avatar switch via bindSelfId clear retry intent.
        val controller = AppearanceDraftController()
        controller.bindSelfId(avatarA, appearanceA)
        val _ = controller.onSliderChanged(heightSpec, 0.90f, shapeId)
        controller.onSyncStarted(saveAsNew = true, newShapeName = "Controller Shape")
        controller.onSyncFinishedWithError()
        assertEquals(
            ShapeSyncRetryRequest(saveAsNew = true, newShapeName = "Controller Shape"),
            controller.state.value.shapeSyncRetryRequest,
        )

        controller.reset(avatarA, appearanceA)
        assertNull(controller.state.value.shapeSyncRetryRequest)

        val _ = controller.onSliderChanged(heightSpec, 0.90f, shapeId)
        controller.onSyncStarted(saveAsNew = true, newShapeName = "Avatar A Shape")
        controller.onSyncFinishedWithError()
        assertNotNull(controller.state.value.shapeSyncRetryRequest)

        controller.bindSelfId(avatarB, appearanceA.copy(avatarId = avatarB))
        assertNull(controller.state.value.shapeSyncRetryRequest)
    }

    @Test
    fun onAppearanceUpdateEvictsChangedCleanSlotsPreservesUnchangedAndDirtySlotsAndKeepsSliderParity() {
        val avatarId = UUID.fromString("11111111-aaaa-4aaa-8aaa-111111111111")
        val shapeId = UUID.fromString("22222222-bbbb-4bbb-8bbb-222222222222")
        val skinId = UUID.fromString("33333333-cccc-4ccc-8ccc-333333333333")
        val shirtId = UUID.fromString("44444444-dddd-4ddd-8ddd-444444444444")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        var baseParams = VisualParams.defaultParams()
        baseParams = VisualParams.writeSlider(baseParams, heightSpec, 0.50f)
        baseParams = VisualParams.writeSlider(baseParams, torsoSpec, 0.50f)
        baseParams = VisualParams.writeSlider(baseParams, skinSpec, 0.40f)
        baseParams = VisualParams.writeSlider(baseParams, shirtSpec, 0.30f)

        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v1")
            .withSliderNormalized(heightSpec, 0.50f)
            .withSliderNormalized(torsoSpec, 0.50f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Server Skin v1")
            .withSliderNormalized(skinSpec, 0.40f)
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Server Shirt v1")
            .withSliderNormalized(shirtSpec, 0.30f)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
            .onWearableLoaded(WearableType.SKIN, baseSkin, skinId)
            .onWearableLoaded(WearableType.SHIRT, baseShirt, shirtId)

        assertEquals(0L, state.wearableInvalidationRevision)

        // Server save echo with new revision and identical slot bytes must NOT evict or bump revision.
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams.copyOf(), revision = 2L),
        )
        assertEquals(0L, state.wearableInvalidationRevision)
        assertEquals(WearableLoadState.Loaded(baseShape), state.loadStateFor(WearableType.SHAPE, shapeId))
        assertEquals(WearableLoadState.Loaded(baseSkin), state.loadStateFor(WearableType.SKIN, skinId))
        assertEquals(WearableLoadState.Loaded(baseShirt), state.loadStateFor(WearableType.SHIRT, shirtId))

        // External server update changes SHAPE (clean) while SKIN and SHIRT bytes stay identical.
        val serverUpdatedShapeParams = VisualParams.writeSlider(
            VisualParams.writeSlider(baseParams, heightSpec, 0.80f),
            torsoSpec,
            0.20f,
        )
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = serverUpdatedShapeParams, revision = 3L),
        )
        assertEquals(1L, state.wearableInvalidationRevision)
        assertNull("Changed clean SHAPE load state must be evicted", state.loadStateFor(WearableType.SHAPE, shapeId))
        assertNull("Changed clean SHAPE active wearable must be evicted", state.activeWearableFor(WearableType.SHAPE, shapeId))
        assertFalse(state.savedWearables.containsKey(WearableType.SHAPE to shapeId))
        assertFalse(state.draftWearables.containsKey(WearableType.SHAPE to shapeId))

        // Unchanged clean slots stay cached.
        assertEquals(WearableLoadState.Loaded(baseSkin), state.loadStateFor(WearableType.SKIN, skinId))
        assertEquals(baseSkin, state.activeWearableFor(WearableType.SKIN, skinId))
        assertEquals(WearableLoadState.Loaded(baseShirt), state.loadStateFor(WearableType.SHIRT, shirtId))

        // Immediately after eviction, AppearanceEditorTab's resolveSliderNormalized matches BodyShapeStudio's VisualParams.readSlider.
        assertEquals(
            VisualParams.readSlider(state.params, heightSpec),
            BodyShapeEditorLogic.resolveSliderNormalized(
                activeWearable = state.activeWearableFor(WearableType.SHAPE, shapeId),
                params = state.params,
                spec = heightSpec,
            ),
            1e-5f,
        )
        assertEquals(
            VisualParams.readSlider(state.params, torsoSpec),
            BodyShapeEditorLogic.resolveSliderNormalized(
                activeWearable = state.activeWearableFor(WearableType.SHAPE, shapeId),
                params = state.params,
                spec = torsoSpec,
            ),
            1e-5f,
        )

        // Reload SHAPE v2, make SHAPE dirty, then receive an update changing both SHAPE and SHIRT while SKIN stays unchanged.
        val shapeV2 = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v2")
            .withSliderNormalized(heightSpec, 0.80f)
            .withSliderNormalized(torsoSpec, 0.20f)
        state = state
            .onWearableLoaded(WearableType.SHAPE, shapeV2, shapeId)
            .onSliderCommitted(heightSpec, 0.92f, shapeId)
        val dirtyShapeDraft = state.activeWearableFor(WearableType.SHAPE, shapeId)
        assertNotNull(dirtyShapeDraft)
        assertTrue(state.isSlotDirty(WearableType.SHAPE, shapeId))

        val incomingBothChanged = VisualParams.writeSlider(
            VisualParams.writeSlider(serverUpdatedShapeParams, heightSpec, 0.15f),
            shirtSpec,
            0.85f,
        )
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = incomingBothChanged, revision = 4L),
        )
        assertEquals(2L, state.wearableInvalidationRevision)
        // Dirty SHAPE slot is preserved intact.
        assertTrue(state.isSlotDirty(WearableType.SHAPE, shapeId))
        assertEquals(WearableLoadState.Loaded(shapeV2), state.loadStateFor(WearableType.SHAPE, shapeId))
        assertEquals(dirtyShapeDraft, state.activeWearableFor(WearableType.SHAPE, shapeId))
        // Clean changed SHIRT slot is evicted.
        assertNull("Changed clean SHIRT load state must be evicted", state.loadStateFor(WearableType.SHIRT, shirtId))
        assertNull("Changed clean SHIRT active wearable must be evicted", state.activeWearableFor(WearableType.SHIRT, shirtId))
        // Clean unchanged SKIN slot stays cached.
        assertEquals(WearableLoadState.Loaded(baseSkin), state.loadStateFor(WearableType.SKIN, skinId))
    }

    @Test
    fun onAppearanceUpdatePreservesInFlightLoadingEvictsWhenBaselineNullAndUpdatesEqualsHashCode() {
        val avatarId = UUID.fromString("55555555-eeee-4eee-8eee-555555555555")
        val shapeId = UUID.fromString("66666666-ffff-4fff-8fff-666666666666")
        val skinId = UUID.fromString("77777777-0000-4000-8000-777777777777")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }

        // Pre-hydration (baselineParams == null): Loading entry is preserved, LoadFailed entry is evicted.
        val unhydrated = BodyShapeEditorState.initial(null)
            .onWearableLoading(WearableType.SHAPE, shapeId)
            .onWearableLoadFailed(WearableType.SKIN, "Offline", skinId)

        val hydrated = unhydrated.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )
        assertTrue(hydrated.hydrated)
        assertEquals(WearableLoadState.Loading, hydrated.loadStateFor(WearableType.SHAPE, shapeId))
        assertNull("Pre-hydration LoadFailed must be evicted when baselineParams was null", hydrated.loadStateFor(WearableType.SKIN, skinId))
        assertEquals(1L, hydrated.wearableInvalidationRevision)

        // Hydrated state with an in-flight Loading entry on SHAPE must keep Loading even when SHAPE bytes change.
        val changedShapeParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.90f)
        val afterUpdateWhileLoading = hydrated.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = changedShapeParams,
                revision = 2L,
            ),
        )
        assertEquals(
            "In-flight Loading state must not be evicted by onAppearanceUpdate",
            WearableLoadState.Loading,
            afterUpdateWhileLoading.loadStateFor(WearableType.SHAPE, shapeId),
        )
        assertEquals(1L, afterUpdateWhileLoading.wearableInvalidationRevision)

        // equals and hashCode must distinguish states with different wearableInvalidationRevision values.
        val differentRevision = afterUpdateWhileLoading.copy(wearableInvalidationRevision = 2L)
        assertNotEquals(afterUpdateWhileLoading, differentRevision)
        assertNotEquals(afterUpdateWhileLoading.hashCode(), differentRevision.hashCode())
    }

    @Test
    fun loadingSiblingStackedLayerWhileLayer1IsDirtyPreservesLayer1DraftAndPerLayerBaseline() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111101")
        val layer1Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111101")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111102")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]

        val baseLayer1 = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt")
            .withSliderNormalized(sleeveSpec, 0.25f)
            .withSliderNormalized(bottomSpec, 0.35f)
        val baseLayer2 = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
            .withSliderNormalized(sleeveSpec, 0.80f)
            .withSliderNormalized(bottomSpec, 0.70f)
        val initialParams = baseLayer2.applyToVisualParams(baseLayer1.applyToVisualParams(VisualParams.defaultParams()))

        // Canonical worn order puts Layer 2 underneath Layer 1: [layer2Id, layer1Id].
        val wornOrder = listOf<UUID?>(layer2Id, layer1Id)
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        ).onWearableLoaded(WearableType.SHIRT, baseLayer1, layer1Id, wornOrder)

        val editedLayer1 = baseLayer1.withSliderNormalized(sleeveSpec, 0.92f)
        val editedParams = VisualParams.writeSlider(state.params, sleeveSpec, 0.92f)
        state = state.onWearableEdited(WearableType.SHIRT, editedLayer1, editedParams, layer1Id)
        val dirtySleeveByte = state.params[sleeveSpec.paramIndex]
        val layer1SavedSleeveByte = baseLayer1.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]

        // Load sibling Layer 2 while Layer 1 is dirty.
        state = state.onWearableLoaded(WearableType.SHIRT, baseLayer2, layer2Id, wornOrder)

        assertEquals(editedLayer1, state.draftWearables[WearableType.SHIRT to layer1Id])
        assertEquals(baseLayer1, state.savedWearables[WearableType.SHIRT to layer1Id])
        assertEquals(baseLayer2, state.savedWearables[WearableType.SHIRT to layer2Id])
        assertEquals(setOf(WearableType.SHIRT to layer1Id), state.dirtySlots)
        assertEquals(
            "Loading Layer 2 must keep Layer 1's dirty preview bytes in params",
            dirtySleeveByte,
            state.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            "baselineParams must project strictly in worn order [layer2, layer1] so Layer 2 never overwrites Layer 1's baseline",
            layer1SavedSleeveByte,
            state.baselineParams!![sleeveSpec.paramIndex],
        )
        assertTrue(
            "Layer 1 edited slider must report modified against Layer 1's own saved baseline",
            state.isSliderModifiedFromBaseline(sleeveSpec, layer1Id),
        )
        assertFalse(
            "Layer 1 unedited slider must not report modified even though Layer 2 has a different saved value",
            state.isSliderModifiedFromBaseline(bottomSpec, layer1Id),
        )
        assertFalse(
            "Clean Layer 2 must not report modified against its own saved baseline",
            state.isSliderModifiedFromBaseline(sleeveSpec, layer2Id),
        )

        // Resetting Layer 1's sleeve slider restores Layer 1's own saved value and clears Layer 1's dirty flag.
        val afterReset = state.onResetSliderToBaseline(sleeveSpec, layer1Id)
        assertFalse(afterReset.isSliderModifiedFromBaseline(sleeveSpec, layer1Id))
        assertFalse(afterReset.isSlotDirty(WearableType.SHIRT, layer1Id))
        assertEquals(layer1SavedSleeveByte, afterReset.params[sleeveSpec.paramIndex])
    }

    @Test
    fun savingLayer2ThenDiscardingLayer1PreservesLayer2SavedBytesInParamsBaselineAndPreview() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111102")
        val layer1Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111103")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111104")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val wornOrder = listOf<UUID?>(layer1Id, layer2Id)

        val baseLayer1 = LLWearable.createDefault(WearableType.SHIRT, "Shirt 1")
            .withSliderNormalized(sleeveSpec, 0.20f)
            .withSliderNormalized(bottomSpec, 0.25f)
        val baseLayer2 = LLWearable.createDefault(WearableType.SHIRT, "Shirt 2")
            .withSliderNormalized(sleeveSpec, 0.40f)
            .withSliderNormalized(bottomSpec, 0.45f)
        val initialParams = baseLayer2.applyToVisualParams(baseLayer1.applyToVisualParams(VisualParams.defaultParams()))

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHIRT, baseLayer1, layer1Id, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, baseLayer2, layer2Id, wornOrder)

        // Edit both Layer 1 and Layer 2.
        val editedLayer1 = baseLayer1.withSliderNormalized(sleeveSpec, 0.90f)
        state = state.onWearableEdited(
            WearableType.SHIRT,
            editedLayer1,
            VisualParams.writeSlider(state.params, sleeveSpec, 0.90f),
            layer1Id,
        )
        val editedLayer2 = baseLayer2
            .withSliderNormalized(sleeveSpec, 0.65f)
            .withSliderNormalized(bottomSpec, 0.85f)
        val paramsWithLayer2 = VisualParams.writeSlider(
            VisualParams.writeSlider(state.params, sleeveSpec, 0.65f),
            bottomSpec,
            0.85f,
        )
        state = state.onWearableEdited(WearableType.SHIRT, editedLayer2, paramsWithLayer2, layer2Id)

        // Save Layer 2 -> Layer 2 becomes clean saved sibling while Layer 1 stays dirty.
        state = state.onWearableSaved(WearableType.SHIRT, editedLayer2, itemId = layer2Id)
        assertFalse(state.isSlotDirty(WearableType.SHIRT, layer2Id))
        assertTrue(state.isSlotDirty(WearableType.SHIRT, layer1Id))

        // Discard Layer 1 -> Layer 1 reverts to its saved wearable; Layer 2 keeps its newly saved bytes.
        val afterDiscard = state.onWearableDiscarded(WearableType.SHIRT, layer1Id)
        val expectedSavedLayer2Params = editedLayer2.applyToVisualParams(VisualParams.defaultParams())
        assertFalse(afterDiscard.hasAnyDirty)
        assertEquals(baseLayer1, afterDiscard.draftWearables[WearableType.SHIRT to layer1Id])
        assertEquals(editedLayer2, afterDiscard.savedWearables[WearableType.SHIRT to layer2Id])
        assertEquals(editedLayer2, afterDiscard.draftWearables[WearableType.SHIRT to layer2Id])
        assertEquals(
            expectedSavedLayer2Params[sleeveSpec.paramIndex],
            afterDiscard.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedSavedLayer2Params[bottomSpec.paramIndex],
            afterDiscard.params[bottomSpec.paramIndex],
        )
        assertEquals(
            expectedSavedLayer2Params[sleeveSpec.paramIndex],
            afterDiscard.baselineParams!![sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedSavedLayer2Params[bottomSpec.paramIndex],
            afterDiscard.baselineParams!![bottomSpec.paramIndex],
        )
        assertEquals(
            expectedSavedLayer2Params[sleeveSpec.paramIndex],
            afterDiscard.previewParams[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedSavedLayer2Params[bottomSpec.paramIndex],
            afterDiscard.previewParams[bottomSpec.paramIndex],
        )
    }

    @Test
    fun savingInnerLayerWithDirtyOuterSiblingPreservesOuterSavedBaselineAcrossDiscardAndReset() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111112")
        val innerLayerId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111113")
        val outerLayerId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111114")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val wornOrder = listOf<UUID?>(innerLayerId, outerLayerId)

        val baseInner = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt")
            .withSliderNormalized(sleeveSpec, 0.20f)
            .withSliderNormalized(bottomSpec, 0.25f)
        val baseOuter = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
            .withSliderNormalized(sleeveSpec, 0.40f)
            .withSliderNormalized(bottomSpec, 0.45f)
        val expectedOuterBaseline = baseOuter.applyToVisualParams(
            baseInner.applyToVisualParams(VisualParams.defaultParams()),
        )

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = expectedOuterBaseline, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHIRT, baseInner, innerLayerId, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, baseOuter, outerLayerId, wornOrder)

        val editedInner = baseInner.withSliderNormalized(sleeveSpec, 0.90f)
        state = state.onWearableEdited(
            WearableType.SHIRT,
            editedInner,
            VisualParams.writeSlider(state.params, sleeveSpec, 0.90f),
            innerLayerId,
        )
        val editedOuter = baseOuter.withSliderNormalized(bottomSpec, 0.85f)
        state = state.onWearableEdited(
            WearableType.SHIRT,
            editedOuter,
            VisualParams.writeSlider(state.params, bottomSpec, 0.85f),
            outerLayerId,
        )

        val afterInnerSave = state.onWearableSaved(WearableType.SHIRT, editedInner, itemId = innerLayerId)
        val savedBaseline = requireNotNull(afterInnerSave.baselineParams)
        val expectedDirtyOuterBottom = editedOuter.applyToVisualParams(VisualParams.defaultParams())[bottomSpec.paramIndex]
        assertFalse(afterInnerSave.isSlotDirty(WearableType.SHIRT, innerLayerId))
        assertTrue(afterInnerSave.isSlotDirty(WearableType.SHIRT, outerLayerId))
        assertEquals(editedInner, afterInnerSave.savedWearables[WearableType.SHIRT to innerLayerId])
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            savedBaseline[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[bottomSpec.paramIndex],
            savedBaseline[bottomSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterInnerSave.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedDirtyOuterBottom,
            afterInnerSave.params[bottomSpec.paramIndex],
        )

        val afterSliderReset = afterInnerSave.onResetSliderToBaseline(bottomSpec, itemId = outerLayerId)
        assertFalse(afterSliderReset.hasAnyDirty)
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterSliderReset.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[bottomSpec.paramIndex],
            afterSliderReset.params[bottomSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterSliderReset.baselineParams!![sleeveSpec.paramIndex],
        )

        val afterOuterDiscard = afterInnerSave.onWearableDiscarded(WearableType.SHIRT, outerLayerId)
        assertFalse(afterOuterDiscard.hasAnyDirty)
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterOuterDiscard.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[bottomSpec.paramIndex],
            afterOuterDiscard.params[bottomSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterOuterDiscard.baselineParams!![sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterOuterDiscard.previewParams[sleeveSpec.paramIndex],
        )
    }

    @Test
    fun savingInnerLayerAsNewWithDirtyOuterSiblingPreservesOrderAndOuterSavedBaseline() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111115")
        val innerLayerId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111116")
        val newInnerLayerId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111117")
        val outerLayerId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111118")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val wornOrder = listOf<UUID?>(innerLayerId, outerLayerId)

        val baseInner = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt")
            .withSliderNormalized(sleeveSpec, 0.20f)
            .withSliderNormalized(bottomSpec, 0.25f)
        val baseOuter = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
            .withSliderNormalized(sleeveSpec, 0.40f)
            .withSliderNormalized(bottomSpec, 0.45f)
        val expectedOuterBaseline = baseOuter.applyToVisualParams(
            baseInner.applyToVisualParams(VisualParams.defaultParams()),
        )

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = expectedOuterBaseline, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHIRT, baseInner, innerLayerId, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, baseOuter, outerLayerId, wornOrder)

        val editedInner = baseInner.withSliderNormalized(sleeveSpec, 0.88f)
        state = state.onWearableEdited(
            WearableType.SHIRT,
            editedInner,
            VisualParams.writeSlider(state.params, sleeveSpec, 0.88f),
            innerLayerId,
        )
        val editedOuter = baseOuter.withSliderNormalized(bottomSpec, 0.82f)
        state = state.onWearableEdited(
            WearableType.SHIRT,
            editedOuter,
            VisualParams.writeSlider(state.params, bottomSpec, 0.82f),
            outerLayerId,
        )

        val afterSaveAsNew = state.onWearableSaved(
            WearableType.SHIRT,
            editedInner,
            itemId = innerLayerId,
            newItemId = newInnerLayerId,
        )
        val savedBaseline = requireNotNull(afterSaveAsNew.baselineParams)
        assertEquals(listOf<UUID?>(newInnerLayerId, outerLayerId), afterSaveAsNew.wornLayerOrder[WearableType.SHIRT])
        assertNull(afterSaveAsNew.savedWearables[WearableType.SHIRT to innerLayerId])
        assertEquals(editedInner, afterSaveAsNew.savedWearables[WearableType.SHIRT to newInnerLayerId])
        assertFalse(afterSaveAsNew.isSlotDirty(WearableType.SHIRT, newInnerLayerId))
        assertTrue(afterSaveAsNew.isSlotDirty(WearableType.SHIRT, outerLayerId))
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            savedBaseline[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[bottomSpec.paramIndex],
            savedBaseline[bottomSpec.paramIndex],
        )

        val afterOuterDiscard = afterSaveAsNew.onWearableDiscarded(WearableType.SHIRT, outerLayerId)
        assertFalse(afterOuterDiscard.hasAnyDirty)
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterOuterDiscard.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[bottomSpec.paramIndex],
            afterOuterDiscard.params[bottomSpec.paramIndex],
        )
        assertEquals(
            expectedOuterBaseline[sleeveSpec.paramIndex],
            afterOuterDiscard.baselineParams!![sleeveSpec.paramIndex],
        )
    }

    @Test
    fun onSlotsInvalidatedForOneStackedLayerPreservesCleanSavedSiblingInParams() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111103")
        val layer1Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111105")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111106")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val wornOrder = listOf<UUID?>(layer1Id, layer2Id)

        val initialParams = VisualParams.defaultParams().also {
            it[sleeveSpec.paramIndex] = 30.toByte()
            it[bottomSpec.paramIndex] = 40.toByte()
        }
        val cleanSavedLayer1 = LLWearable.createDefault(WearableType.SHIRT, "Clean Saved Shirt")
            .withSliderNormalized(sleeveSpec, 0.72f)
            .withSliderNormalized(bottomSpec, 0.30f)
        val dirtyLayer2Base = LLWearable.createDefault(WearableType.SHIRT, "Removed Shirt")
            .withSliderNormalized(sleeveSpec, 0.15f)
            .withSliderNormalized(bottomSpec, 0.90f)

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHIRT, cleanSavedLayer1, layer1Id, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, dirtyLayer2Base, layer2Id, wornOrder)

        val editedLayer2 = dirtyLayer2Base.withSliderNormalized(bottomSpec, 0.95f)
        state = state.onWearableEdited(
            WearableType.SHIRT,
            editedLayer2,
            VisualParams.writeSlider(state.params, bottomSpec, 0.95f),
            layer2Id,
        )

        // Invalidate only Layer 2 -> clean saved Layer 1 must remain projected in params and baselineParams.
        val afterInvalidation = state.onSlotsInvalidated(
            slots = setOf(WearableType.SHIRT),
            itemIds = setOf(layer2Id),
        )
        val expectedLayer1Params = cleanSavedLayer1.applyToVisualParams(initialParams)
        assertNull(afterInvalidation.loadStateFor(WearableType.SHIRT, layer2Id))
        assertEquals(cleanSavedLayer1, afterInvalidation.savedWearables[WearableType.SHIRT to layer1Id])
        assertFalse(afterInvalidation.hasAnyDirty)
        assertEquals(
            expectedLayer1Params[sleeveSpec.paramIndex],
            afterInvalidation.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            expectedLayer1Params[bottomSpec.paramIndex],
            afterInvalidation.params[bottomSpec.paramIndex],
        )
        assertEquals(
            expectedLayer1Params[sleeveSpec.paramIndex],
            afterInvalidation.baselineParams!![sleeveSpec.paramIndex],
        )
        assertEquals(listOf<UUID?>(layer1Id), afterInvalidation.wornLayerOrder[WearableType.SHIRT])
    }

    @Test
    fun onActiveLayerSelectedRefreshesParamsImmediatelyForCachedLayersAndUpdatesEquality() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111104")
        val layer1Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111107")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111108")
        val sleeveSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }
        val wornOrder = listOf<UUID?>(layer1Id, layer2Id)

        val shirt1 = LLWearable.createDefault(WearableType.SHIRT, "Short Sleeve")
            .withSliderNormalized(sleeveSpec, 0.15f)
        val shirt2 = LLWearable.createDefault(WearableType.SHIRT, "Long Sleeve")
            .withSliderNormalized(sleeveSpec, 0.85f)
        val shirt1Byte = shirt1.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]
        val shirt2Byte = shirt2.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]

        val controller = AppearanceDraftController()
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHIRT, shirt1, layer1Id, wornOrder)
        controller.onWearableLoaded(WearableType.SHIRT, shirt2, layer2Id, wornOrder)

        val selectedLayer1 = controller.onActiveLayerSelected(WearableType.SHIRT, layer1Id, wornOrder)
        assertEquals(layer1Id, selectedLayer1.activeLayerIds[WearableType.SHIRT])
        assertEquals(shirt1Byte, selectedLayer1.params[sleeveSpec.paramIndex])
        assertEquals(shirt1Byte, selectedLayer1.previewParams[sleeveSpec.paramIndex])

        val selectedLayer2 = controller.onActiveLayerSelected(WearableType.SHIRT, layer2Id, wornOrder)
        assertEquals(layer2Id, selectedLayer2.activeLayerIds[WearableType.SHIRT])
        assertEquals(shirt2Byte, selectedLayer2.params[sleeveSpec.paramIndex])
        assertEquals(shirt2Byte, selectedLayer2.previewParams[sleeveSpec.paramIndex])

        assertNotEquals(selectedLayer1, selectedLayer2)
        assertNotEquals(selectedLayer1.hashCode(), selectedLayer2.hashCode())
    }

    @Test
    fun sparseWearableLoadSaveAndDiscardClearStaleSlotBytesForSingleAndStackableSlots() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111105")
        val hairId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111109")
        val innerShirtId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111110")
        val outerShirtId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111111")
        val defaults = VisualParams.defaultParams()

        val hairSliders = VisualParams.slidersFor(WearableType.HAIR).filter { it.paramIndex >= 0 }
        assertTrue("HAIR must expose at least two curated sliders", hairSliders.size >= 2)
        val hairKeptSpec = hairSliders[0]
        val hairOmittedSpec = hairSliders[1]

        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        assertTrue("SHIRT must expose at least three curated sliders", shirtSliders.size >= 3)
        val shirtInnerSpec = shirtSliders[0]
        val shirtOuterSpec = shirtSliders[1]
        val shirtStaleSpec = shirtSliders[2]

        // Seed stale bytes for HAIR and SHIRT plus a custom SHAPE height.
        val staleInitial = defaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 205.toByte()
            it[hairOmittedSpec.paramIndex] = 240.toByte()
            it[shirtStaleSpec.paramIndex] = 235.toByte()
        }
        val sparseHair = LLWearable(
            name = "Sparse Hair",
            typeCode = WearableType.HAIR.code,
            parameters = mapOf(
                hairKeptSpec.wearableParamId to VisualParams.normalizedToWearableFloat(hairKeptSpec, 0.70f),
            ),
        )

        // 1. Single-layer onWearableLoaded clears stale omitted HAIR byte in baselineParams and params.
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = staleInitial, revision = 1L),
        ).onWearableLoaded(WearableType.HAIR, sparseHair, hairId)
        assertEquals(defaults[hairOmittedSpec.paramIndex], state.baselineParams!![hairOmittedSpec.paramIndex])
        assertEquals(defaults[hairOmittedSpec.paramIndex], state.params[hairOmittedSpec.paramIndex])
        assertEquals(205.toByte(), state.params[VisualParams.IDX_HEIGHT])

        // 2. Dirty unrelated SHAPE edit survives single-layer sparse HAIR save & discard while stale HAIR byte clears.
        val heightSpec = VisualParams.slidersFor(WearableType.SHAPE).first { it.paramIndex == VisualParams.IDX_HEIGHT }
        state = state.onSliderChanged(heightSpec, 0.90f)
        val dirtyHeightByte = state.params[VisualParams.IDX_HEIGHT]
        val editedHairParams = VisualParams.writeSlider(state.params, hairOmittedSpec, 0.95f)
        val editedHair = sparseHair.withSliderNormalized(hairOmittedSpec, 0.95f)
        state = state.onWearableEdited(WearableType.HAIR, editedHair, editedHairParams, hairId)
        assertNotEquals(defaults[hairOmittedSpec.paramIndex], state.params[hairOmittedSpec.paramIndex])

        val afterSingleDiscard = state.onWearableDiscarded(WearableType.HAIR, hairId)
        assertEquals(defaults[hairOmittedSpec.paramIndex], afterSingleDiscard.params[hairOmittedSpec.paramIndex])
        assertEquals(dirtyHeightByte, afterSingleDiscard.params[VisualParams.IDX_HEIGHT])
        assertTrue(afterSingleDiscard.isSlotDirty(WearableType.SHAPE))

        val afterSingleSave = state.onWearableSaved(WearableType.HAIR, sparseHair, hairId)
        assertEquals(defaults[hairOmittedSpec.paramIndex], afterSingleSave.baselineParams!![hairOmittedSpec.paramIndex])
        assertEquals(defaults[hairOmittedSpec.paramIndex], afterSingleSave.params[hairOmittedSpec.paramIndex])
        assertEquals(dirtyHeightByte, afterSingleSave.params[VisualParams.IDX_HEIGHT])

        // 3. Stackable SHIRT load, save, and discard clear stale omitted outer bytes while preserving inner layer.
        val innerShirt = LLWearable(
            name = "Inner Shirt",
            typeCode = WearableType.SHIRT.code,
            parameters = mapOf(
                shirtInnerSpec.wearableParamId to VisualParams.normalizedToWearableFloat(shirtInnerSpec, 0.80f),
            ),
        )
        val outerSparseShirt = LLWearable(
            name = "Outer Sparse Shirt",
            typeCode = WearableType.SHIRT.code,
            parameters = mapOf(
                shirtOuterSpec.wearableParamId to VisualParams.normalizedToWearableFloat(shirtOuterSpec, 0.30f),
            ),
        )
        val wornOrder = listOf<UUID?>(innerShirtId, outerShirtId)
        var stacked = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = staleInitial, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHIRT, innerShirt, innerShirtId, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, outerSparseShirt, outerShirtId, wornOrder)

        val expectedInnerByte = innerShirt.applyToVisualParams(defaults)[shirtInnerSpec.paramIndex]
        assertEquals(defaults[shirtStaleSpec.paramIndex], stacked.baselineParams!![shirtStaleSpec.paramIndex])
        assertEquals(defaults[shirtStaleSpec.paramIndex], stacked.params[shirtStaleSpec.paramIndex])
        assertEquals(expectedInnerByte, stacked.baselineParams!![shirtInnerSpec.paramIndex])
        assertEquals(expectedInnerByte, stacked.params[shirtInnerSpec.paramIndex])

        val dirtyOuter = outerSparseShirt.withSliderNormalized(shirtStaleSpec, 0.92f)
        stacked = stacked.onWearableEdited(
            WearableType.SHIRT,
            dirtyOuter,
            VisualParams.writeSlider(stacked.params, shirtStaleSpec, 0.92f),
            outerShirtId,
        )
        assertNotEquals(defaults[shirtStaleSpec.paramIndex], stacked.params[shirtStaleSpec.paramIndex])

        val afterStackedDiscard = stacked.onWearableDiscarded(WearableType.SHIRT, outerShirtId)
        assertEquals(defaults[shirtStaleSpec.paramIndex], afterStackedDiscard.params[shirtStaleSpec.paramIndex])
        assertEquals(expectedInnerByte, afterStackedDiscard.params[shirtInnerSpec.paramIndex])

        val afterStackedSave = stacked.onWearableSaved(WearableType.SHIRT, outerSparseShirt, outerShirtId)
        assertEquals(defaults[shirtStaleSpec.paramIndex], afterStackedSave.baselineParams!![shirtStaleSpec.paramIndex])
        assertEquals(defaults[shirtStaleSpec.paramIndex], afterStackedSave.params[shirtStaleSpec.paramIndex])
        assertEquals(expectedInnerByte, afterStackedSave.baselineParams!![shirtInnerSpec.paramIndex])
        assertEquals(expectedInnerByte, afterStackedSave.params[shirtInnerSpec.paramIndex])
    }

    @Test
    fun onWornLayerOrdersChangedReprojectsBaselineAndPreviewParamsWhilePreservingDirtyDrafts() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111105")
        val layer1Id = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111109")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-4222-8222-11111111110a")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val initialOrder = listOf<UUID?>(layer1Id, layer2Id)
        val reordered = listOf<UUID?>(layer2Id, layer1Id)

        val savedLayer1 = LLWearable.createDefault(WearableType.SHIRT, "Shirt 1")
            .withSliderNormalized(sleeveSpec, 0.20f)
            .withSliderNormalized(bottomSpec, 0.30f)
        val savedLayer2 = LLWearable.createDefault(WearableType.SHIRT, "Shirt 2")
            .withSliderNormalized(sleeveSpec, 0.80f)
            .withSliderNormalized(bottomSpec, 0.70f)
        val editedLayer1 = savedLayer1.withSliderNormalized(bottomSpec, 0.10f)
        val editedLayer2 = savedLayer2.withSliderNormalized(bottomSpec, 0.90f)

        val controller = AppearanceDraftController()
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHIRT, savedLayer1, layer1Id, initialOrder)
        controller.onWearableLoaded(WearableType.SHIRT, savedLayer2, layer2Id, initialOrder)
        val _ = controller.onWearableEdited(
            WearableType.SHIRT,
            editedLayer1,
            VisualParams.writeSlider(controller.state.value.params, bottomSpec, 0.10f),
            layer1Id,
        )
        val _ = controller.onWearableEdited(
            WearableType.SHIRT,
            editedLayer2,
            VisualParams.writeSlider(controller.state.value.params, bottomSpec, 0.90f),
            layer2Id,
        )
        val _ = controller.onActiveLayerSelected(WearableType.SHIRT, layer1Id, initialOrder)

        val expectedSavedLayer1 = savedLayer1.applyToVisualParams(VisualParams.defaultParams())
        val expectedSavedLayer2 = savedLayer2.applyToVisualParams(VisualParams.defaultParams())
        val expectedEditedLayer1 = editedLayer1.applyToVisualParams(VisualParams.defaultParams())
        val expectedEditedLayer2 = editedLayer2.applyToVisualParams(VisualParams.defaultParams())

        // Reorder [layer1, layer2] -> [layer2, layer1]: layer1 is now on top.
        val afterReorder = controller.onWornLayerOrdersChanged(mapOf(WearableType.SHIRT to reordered))
        assertEquals(reordered, afterReorder.wornLayerOrder[WearableType.SHIRT])
        assertEquals(
            setOf(WearableType.SHIRT to layer1Id, WearableType.SHIRT to layer2Id),
            afterReorder.dirtySlots,
        )
        assertEquals(editedLayer1, afterReorder.draftWearables[WearableType.SHIRT to layer1Id])
        assertEquals(editedLayer2, afterReorder.draftWearables[WearableType.SHIRT to layer2Id])
        assertEquals(layer1Id, afterReorder.activeLayerIds[WearableType.SHIRT])
        assertEquals(expectedSavedLayer1[sleeveSpec.paramIndex], afterReorder.baselineParams!![sleeveSpec.paramIndex])
        assertEquals(expectedSavedLayer1[bottomSpec.paramIndex], afterReorder.baselineParams!![bottomSpec.paramIndex])
        assertEquals(expectedEditedLayer1[sleeveSpec.paramIndex], afterReorder.params[sleeveSpec.paramIndex])
        assertEquals(expectedEditedLayer1[bottomSpec.paramIndex], afterReorder.params[bottomSpec.paramIndex])
        assertEquals(expectedEditedLayer1[bottomSpec.paramIndex], afterReorder.previewParams[bottomSpec.paramIndex])

        // Reorder back [layer2, layer1] -> [layer1, layer2]: layer2 is now on top.
        val afterRestore = controller.onWornLayerOrdersChanged(mapOf(WearableType.SHIRT to initialOrder))
        assertEquals(initialOrder, afterRestore.wornLayerOrder[WearableType.SHIRT])
        assertEquals(expectedSavedLayer2[sleeveSpec.paramIndex], afterRestore.baselineParams!![sleeveSpec.paramIndex])
        assertEquals(expectedSavedLayer2[bottomSpec.paramIndex], afterRestore.baselineParams!![bottomSpec.paramIndex])
        assertEquals(expectedEditedLayer2[sleeveSpec.paramIndex], afterRestore.params[sleeveSpec.paramIndex])
        assertEquals(expectedEditedLayer2[bottomSpec.paramIndex], afterRestore.params[bottomSpec.paramIndex])
        assertEquals(expectedEditedLayer2[bottomSpec.paramIndex], afterRestore.previewParams[bottomSpec.paramIndex])

        // Non-stackable slots and unchanged orders are no-ops.
        val afterNoOp = afterRestore.onWornLayerOrdersChanged(
            mapOf(
                WearableType.SKIN to listOf(layer1Id),
                WearableType.SHIRT to initialOrder,
            ),
        )
        assertEquals(afterRestore, afterNoOp)
    }

    @Test
    fun stackableSliderChangedAndCommittedProjectThroughProjectStackableParams() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111106")
        val layer1Id = UUID.fromString("bbbbbbbb-2222-4222-8222-11111111110b")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-4222-8222-11111111110c")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        assertTrue("SHIRT must expose at least three curated sliders", shirtSliders.size >= 3)
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val staleSpec = shirtSliders[2]
        val wornOrder = listOf<UUID?>(layer1Id, layer2Id)
        val defaults = VisualParams.defaultParams()

        val savedLayer1 = LLWearable(
            name = "Inner Shirt",
            typeCode = WearableType.SHIRT.code,
            parameters = mapOf(
                sleeveSpec.wearableParamId to VisualParams.normalizedToWearableFloat(sleeveSpec, 0.20f),
                bottomSpec.wearableParamId to VisualParams.normalizedToWearableFloat(bottomSpec, 0.30f),
            ),
        )
        val savedLayer2 = LLWearable(
            name = "Outer Shirt",
            typeCode = WearableType.SHIRT.code,
            parameters = mapOf(
                sleeveSpec.wearableParamId to VisualParams.normalizedToWearableFloat(sleeveSpec, 0.80f),
                bottomSpec.wearableParamId to VisualParams.normalizedToWearableFloat(bottomSpec, 0.70f),
            ),
        )

        val initialParams = defaults.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 200.toByte()
        }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHIRT, savedLayer1, layer1Id, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, savedLayer2, layer2Id, wornOrder)
            .let { loaded ->
                // Inject a stale unowned SHIRT slider byte into params to prove projection resets it.
                loaded.copy(params = loaded.params.copyOf().also { it[staleSpec.paramIndex] = 240.toByte() })
            }

        // 1. onSliderChanged on layer1 projects layer1 on top, resets stale byte, preserves height and layer2.
        val afterDrag = state.onSliderChanged(sleeveSpec, 0.45f, layer1Id)
        val expectedLayer1AfterDrag = savedLayer1.withSliderNormalized(sleeveSpec, 0.45f)
            .applyToVisualParams(defaults)
        assertEquals(layer1Id, afterDrag.activeLayerIds[WearableType.SHIRT])
        assertEquals(expectedLayer1AfterDrag[sleeveSpec.paramIndex], afterDrag.params[sleeveSpec.paramIndex])
        assertEquals(expectedLayer1AfterDrag[bottomSpec.paramIndex], afterDrag.params[bottomSpec.paramIndex])
        assertEquals(defaults[staleSpec.paramIndex], afterDrag.params[staleSpec.paramIndex])
        assertEquals(200.toByte(), afterDrag.params[VisualParams.IDX_HEIGHT])
        assertEquals(savedLayer2, afterDrag.savedWearables[WearableType.SHIRT to layer2Id])

        // 2. onSliderCommitted on layer2 projects layer2 on top while preserving layer1's dirty draft.
        val afterCommit = afterDrag.onSliderCommitted(sleeveSpec, 0.65f, layer2Id)
        val expectedLayer2AfterCommit = savedLayer2.withSliderNormalized(sleeveSpec, 0.65f)
            .applyToVisualParams(defaults)
        assertEquals(layer2Id, afterCommit.activeLayerIds[WearableType.SHIRT])
        assertEquals(expectedLayer2AfterCommit[sleeveSpec.paramIndex], afterCommit.params[sleeveSpec.paramIndex])
        assertEquals(expectedLayer2AfterCommit[bottomSpec.paramIndex], afterCommit.params[bottomSpec.paramIndex])
        assertEquals(defaults[staleSpec.paramIndex], afterCommit.params[staleSpec.paramIndex])
        assertEquals(
            savedLayer1.withSliderNormalized(sleeveSpec, 0.45f),
            afterCommit.draftWearables[WearableType.SHIRT to layer1Id],
        )
        assertEquals(
            setOf(WearableType.SHIRT to layer1Id, WearableType.SHIRT to layer2Id),
            afterCommit.dirtySlots,
        )
    }

    @Test
    fun stackableOnWearableEditedProjectsThroughProjectStackableParamsAndControllerReturnsProjectedState() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111107")
        val layer1Id = UUID.fromString("bbbbbbbb-2222-4222-8222-11111111110d")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-4222-8222-11111111110e")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        assertTrue("SHIRT must expose at least three curated sliders", shirtSliders.size >= 3)
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val staleSpec = shirtSliders[2]
        val wornOrder = listOf<UUID?>(layer1Id, layer2Id)
        val defaults = VisualParams.defaultParams()

        val savedLayer1 = LLWearable(
            name = "Inner Shirt",
            typeCode = WearableType.SHIRT.code,
            parameters = mapOf(
                sleeveSpec.wearableParamId to VisualParams.normalizedToWearableFloat(sleeveSpec, 0.20f),
                bottomSpec.wearableParamId to VisualParams.normalizedToWearableFloat(bottomSpec, 0.30f),
            ),
        )
        val savedLayer2 = LLWearable(
            name = "Outer Shirt",
            typeCode = WearableType.SHIRT.code,
            parameters = mapOf(
                sleeveSpec.wearableParamId to VisualParams.normalizedToWearableFloat(sleeveSpec, 0.80f),
                bottomSpec.wearableParamId to VisualParams.normalizedToWearableFloat(bottomSpec, 0.70f),
            ),
        )

        val controller = AppearanceDraftController()
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = defaults, revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHIRT, savedLayer1, layer1Id, wornOrder)
        controller.onWearableLoaded(WearableType.SHIRT, savedLayer2, layer2Id, wornOrder)

        // Pass raw unprojected nextParams containing layer2's bottom byte and a stale 3rd shirt byte.
        val editedLayer1 = savedLayer1.withSliderNormalized(sleeveSpec, 0.40f)
        val rawUnprojectedParams = VisualParams.writeSlider(controller.state.value.params, sleeveSpec, 0.40f)
            .also { it[staleSpec.paramIndex] = 245.toByte() }

        val updatedState = controller.onWearableEdited(
            slot = WearableType.SHIRT,
            nextWearable = editedLayer1,
            nextParams = rawUnprojectedParams,
            itemId = layer1Id,
        )
        assertEquals(controller.state.value, updatedState)

        val expectedLayer1 = editedLayer1.applyToVisualParams(defaults)
        assertEquals(expectedLayer1[sleeveSpec.paramIndex], updatedState.params[sleeveSpec.paramIndex])
        assertEquals(expectedLayer1[bottomSpec.paramIndex], updatedState.params[bottomSpec.paramIndex])
        assertEquals(expectedLayer1[bottomSpec.paramIndex], updatedState.previewParams[bottomSpec.paramIndex])
        assertEquals(defaults[staleSpec.paramIndex], updatedState.params[staleSpec.paramIndex])
        assertEquals(savedLayer2, updatedState.savedWearables[WearableType.SHIRT to layer2Id])
    }

    @Test
    fun restoreSlotSnapshotPreservesSiblingEditsAndHonorsActiveLayerOnResetTintAndDiscardUndo() {
        val avatarId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111108")
        val layerAId = UUID.fromString("bbbbbbbb-2222-4222-8222-11111111110f")
        val layerBId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111110")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val tintSpec = VisualParams.tintSpecFor(WearableType.SHIRT)!!
        val wornOrder = listOf<UUID?>(layerAId, layerBId)
        val defaults = VisualParams.defaultParams()

        val savedLayerA = LLWearable.createDefault(WearableType.SHIRT, "Shirt A")
            .withSliderNormalized(sleeveSpec, 0.25f)
            .withSliderNormalized(bottomSpec, 0.35f)
        val savedLayerB = LLWearable.createDefault(WearableType.SHIRT, "Shirt B")
            .withSliderNormalized(sleeveSpec, 0.60f)
            .withSliderNormalized(bottomSpec, 0.50f)

        val controller = AppearanceDraftController()
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = defaults, revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHIRT, savedLayerA, layerAId, wornOrder)
        controller.onWearableLoaded(WearableType.SHIRT, savedLayerB, layerBId, wornOrder)

        // 1. Reset Tint Undo after switching to sibling Layer B and editing Layer B.
        val tintedLayerAState = controller.onWearableTintChanged(WearableType.SHIRT, 1.0f, 0.15f, 0.15f, layerAId)
        val prevTintWearableA = tintedLayerAState.activeWearableFor(WearableType.SHIRT, layerAId)
        val staleTintParams = tintedLayerAState.params.copyOf()
        val wasLayerADirty = tintedLayerAState.isSlotDirty(WearableType.SHIRT, layerAId)

        val _ = controller.onResetWearableTint(WearableType.SHIRT, layerAId)
        val _ = controller.onActiveLayerSelected(WearableType.SHIRT, layerBId, wornOrder)
        val _ = controller.onSliderCommitted(sleeveSpec, 0.90f, layerBId)
        val editedLayerBState = controller.onWearableTintChanged(WearableType.SHIRT, 0.10f, 0.20f, 0.95f, layerBId)
        val expectedLayerBParams = editedLayerBState.params.copyOf()

        val afterResetTintUndo = controller.restoreSlotSnapshot(
            slot = WearableType.SHIRT,
            previousWearable = prevTintWearableA,
            previousParams = staleTintParams,
            wasSlotDirty = wasLayerADirty,
            itemId = layerAId,
        )
        assertEquals(prevTintWearableA, afterResetTintUndo.draftWearables[WearableType.SHIRT to layerAId])
        assertTrue(afterResetTintUndo.isSlotDirty(WearableType.SHIRT, layerAId))
        assertTrue(afterResetTintUndo.isSlotDirty(WearableType.SHIRT, layerBId))
        assertEquals(layerBId, afterResetTintUndo.activeLayerIds[WearableType.SHIRT])
        // Layer B stays projected on top because activeLayerIds[SHIRT] is layerBId.
        assertEquals(expectedLayerBParams[sleeveSpec.paramIndex], afterResetTintUndo.params[sleeveSpec.paramIndex])
        assertEquals(expectedLayerBParams[tintSpec.redWireIndex], afterResetTintUndo.params[tintSpec.redWireIndex])
        assertEquals(expectedLayerBParams[tintSpec.blueWireIndex], afterResetTintUndo.params[tintSpec.blueWireIndex])
        assertEquals(expectedLayerBParams[tintSpec.blueWireIndex], afterResetTintUndo.previewParams[tintSpec.blueWireIndex])

        // 2. Discard Wearable Undo after editing sibling Layer B.
        val editedLayerAForDiscard = controller.onSliderCommitted(sleeveSpec, 0.10f, layerAId)
        val prevDiscardWearableA = editedLayerAForDiscard.activeWearableFor(WearableType.SHIRT, layerAId)
        val staleDiscardParams = editedLayerAForDiscard.params.copyOf()
        val _ = controller.onWearableDiscarded(WearableType.SHIRT, layerAId)
        val _ = controller.onActiveLayerSelected(WearableType.SHIRT, layerBId, wornOrder)
        val editedLayerBAgain = controller.onSliderCommitted(bottomSpec, 0.95f, layerBId)
        val expectedLayerBAgainParams = editedLayerBAgain.params.copyOf()

        val afterDiscardUndo = controller.restoreSlotSnapshot(
            slot = WearableType.SHIRT,
            previousWearable = prevDiscardWearableA,
            previousParams = staleDiscardParams,
            wasSlotDirty = true,
            itemId = layerAId,
        )
        assertEquals(prevDiscardWearableA, afterDiscardUndo.draftWearables[WearableType.SHIRT to layerAId])
        assertTrue(afterDiscardUndo.isSlotDirty(WearableType.SHIRT, layerAId))
        assertTrue(afterDiscardUndo.isSlotDirty(WearableType.SHIRT, layerBId))
        assertEquals(expectedLayerBAgainParams[bottomSpec.paramIndex], afterDiscardUndo.params[bottomSpec.paramIndex])
        assertEquals(expectedLayerBAgainParams[sleeveSpec.paramIndex], afterDiscardUndo.params[sleeveSpec.paramIndex])

        // 3. When activeLayerIds[slot] is absent, restoreSlotSnapshot falls back to key as preferredActiveKey.
        val withoutActiveLayer = afterDiscardUndo.copy(activeLayerIds = afterDiscardUndo.activeLayerIds - WearableType.SHIRT)
        val restoredFallback = withoutActiveLayer.restoreSlotSnapshot(
            slot = WearableType.SHIRT,
            previousWearable = prevDiscardWearableA,
            previousParams = staleDiscardParams,
            wasSlotDirty = true,
            itemId = layerAId,
        )
        val expectedLayerAParams = prevDiscardWearableA!!.applyToVisualParams(defaults)
        assertEquals(expectedLayerAParams[sleeveSpec.paramIndex], restoredFallback.params[sleeveSpec.paramIndex])
    }

    @Test
    fun interleavedNonShapeSliderEditsAndConcurrentUpdatesDoNotOverwriteEachOther() {
        val avatarId = UUID.fromString("aaaaaaaa-3333-4333-8333-111111111101")
        val skinId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111101")
        val hairId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111102")
        val physicsId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111103")
        val skinSliders = VisualParams.slidersFor(WearableType.SKIN).filter { it.paramIndex >= 0 }
        val skinSpecA = skinSliders[0]
        val skinSpecB = skinSliders[1]
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }
        val physicsSpec = VisualParams.slidersFor(WearableType.PHYSICS).first { it.paramIndex >= 0 }

        val savedSkin = LLWearable.createDefault(WearableType.SKIN, "Test Skin")
            .withSliderNormalized(skinSpecA, 0.20f)
            .withSliderNormalized(skinSpecB, 0.30f)
        val savedHair = LLWearable.createDefault(WearableType.HAIR, "Test Hair")
            .withSliderNormalized(hairSpec, 0.40f)
        val savedPhysics = LLWearable.createDefault(WearableType.PHYSICS, "Test Physics")
            .withSliderNormalized(physicsSpec, 0.15f)
        val initialParams = savedPhysics.applyToVisualParams(
            savedHair.applyToVisualParams(savedSkin.applyToVisualParams(VisualParams.defaultParams())),
        )

        val controller = AppearanceDraftController()
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SKIN, savedSkin, skinId)

        // Rapid slider drag on SKIN spec A, interleaved with concurrent HAIR load and PHYSICS load + commit.
        val afterSkinDrag1 = controller.onSliderChanged(skinSpecA, 0.55f, skinId)
        controller.onWearableLoaded(WearableType.HAIR, savedHair, hairId)
        val afterSkinDrag2 = controller.onSliderChanged(skinSpecA, 0.80f, skinId)
        controller.onSliderDragFinished()
        controller.onWearableLoaded(WearableType.PHYSICS, savedPhysics, physicsId)
        val afterPhysicsCommit = controller.onSliderCommitted(physicsSpec, 0.72f, physicsId)
        val afterHairCommit = controller.onSliderCommitted(hairSpec, 0.90f, hairId)
        val afterSkinCommitB = controller.onSliderCommitted(skinSpecB, 0.65f, skinId)

        val expectedSkinA = VisualParams.writeSlider(VisualParams.defaultParams(), skinSpecA, 0.80f)[skinSpecA.paramIndex]
        val expectedSkinB = VisualParams.writeSlider(VisualParams.defaultParams(), skinSpecB, 0.65f)[skinSpecB.paramIndex]
        val expectedHair = VisualParams.writeSlider(VisualParams.defaultParams(), hairSpec, 0.90f)[hairSpec.paramIndex]
        val expectedPhysics = VisualParams.writeSlider(VisualParams.defaultParams(), physicsSpec, 0.72f)[physicsSpec.paramIndex]

        assertNotEquals(afterSkinDrag1.previewParams[skinSpecA.paramIndex], afterSkinDrag2.previewParams[skinSpecA.paramIndex])
        assertEquals(expectedSkinA, afterPhysicsCommit.previewParams[skinSpecA.paramIndex])
        assertEquals(expectedPhysics, afterHairCommit.previewParams[physicsSpec.paramIndex])
        assertEquals(expectedSkinA, afterSkinCommitB.previewParams[skinSpecA.paramIndex])
        assertEquals(expectedSkinB, afterSkinCommitB.previewParams[skinSpecB.paramIndex])
        assertEquals(expectedHair, afterSkinCommitB.previewParams[hairSpec.paramIndex])
        assertEquals(expectedPhysics, afterSkinCommitB.previewParams[physicsSpec.paramIndex])

        val finalSkinDraft = requireNotNull(afterSkinCommitB.activeWearableFor(WearableType.SKIN, skinId))
        assertEquals(0.80f, requireNotNull(finalSkinDraft.readSliderNormalizedOrNull(skinSpecA)), 0.01f)
        assertEquals(0.65f, requireNotNull(finalSkinDraft.readSliderNormalizedOrNull(skinSpecB)), 0.01f)
        assertEquals(
            setOf(WearableType.SKIN to skinId, WearableType.HAIR to hairId, WearableType.PHYSICS to physicsId),
            afterSkinCommitB.dirtySlots,
        )
        assertFalse("Non-shape edits must not push onto the Shape undo stack", afterSkinCommitB.canUndo)

        // Resetting SKIN spec A preserves SKIN spec B, HAIR, and PHYSICS edits.
        val afterResetSkinA = controller.onResetSliderToBaseline(skinSpecA, skinId)
        assertFalse(afterResetSkinA.isSliderModifiedFromBaseline(skinSpecA, skinId))
        assertTrue(afterResetSkinA.isSliderModifiedFromBaseline(skinSpecB, skinId))
        assertEquals(initialParams[skinSpecA.paramIndex], afterResetSkinA.previewParams[skinSpecA.paramIndex])
        assertEquals(expectedSkinB, afterResetSkinA.previewParams[skinSpecB.paramIndex])
        assertEquals(expectedHair, afterResetSkinA.previewParams[hairSpec.paramIndex])
        assertEquals(expectedPhysics, afterResetSkinA.previewParams[physicsSpec.paramIndex])
    }

    @Test
    fun stackableClothingSliderChangedAndCommittedProjectThroughStackableLayerOrder() {
        val avatarId = UUID.fromString("aaaaaaaa-3333-4333-8333-111111111102")
        val innerLayerId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111111")
        val outerLayerId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111112")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val wornOrder = listOf<UUID?>(innerLayerId, outerLayerId)

        val savedInner = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt")
            .withSliderNormalized(sleeveSpec, 0.20f)
            .withSliderNormalized(bottomSpec, 0.25f)
        val savedOuter = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
            .withSliderNormalized(sleeveSpec, 0.45f)
            .withSliderNormalized(bottomSpec, 0.75f)
        val initialParams = savedOuter.applyToVisualParams(
            savedInner.applyToVisualParams(VisualParams.defaultParams()),
        )

        val controller = AppearanceDraftController()
        controller.bindSelfId(
            avatarId,
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        controller.onWearableLoaded(WearableType.SHIRT, savedInner, innerLayerId, wornOrder)
        controller.onWearableLoaded(WearableType.SHIRT, savedOuter, outerLayerId, wornOrder)

        // Dragging innerLayerId's sleeve slider projects innerLayerId cleanly (including innerLayerId's bottomSpec).
        val afterInnerDrag = controller.onSliderChanged(sleeveSpec, 0.90f, innerLayerId)
        val expectedInnerAfterDrag = savedInner.withSliderNormalized(sleeveSpec, 0.90f)
            .applyToVisualParams(VisualParams.defaultParams())
        assertEquals(expectedInnerAfterDrag[sleeveSpec.paramIndex], afterInnerDrag.previewParams[sleeveSpec.paramIndex])
        assertEquals(expectedInnerAfterDrag[bottomSpec.paramIndex], afterInnerDrag.previewParams[bottomSpec.paramIndex])
        assertTrue(afterInnerDrag.isSlotDirty(WearableType.SHIRT, innerLayerId))
        assertFalse(afterInnerDrag.isSlotDirty(WearableType.SHIRT, outerLayerId))

        // Concurrent tint update on outerLayerId does not overwrite innerLayerId's draft.
        val afterOuterTint = controller.onWearableTintChanged(WearableType.SHIRT, 0.2f, 0.4f, 0.8f, outerLayerId)
        assertTrue(afterOuterTint.isSlotDirty(WearableType.SHIRT, innerLayerId))
        assertTrue(afterOuterTint.isSlotDirty(WearableType.SHIRT, outerLayerId))
        assertEquals(
            0.90f,
            requireNotNull(afterOuterTint.activeWearableFor(WearableType.SHIRT, innerLayerId)?.readSliderNormalizedOrNull(sleeveSpec)),
            0.01f,
        )

        // Numeric commit on outerLayerId's bottom slider projects outerLayerId on top while keeping innerLayerId's draft.
        val afterOuterCommit = controller.onSliderCommitted(bottomSpec, 0.15f, outerLayerId)
        val expectedOuterAfterCommit = savedOuter
            .withTint(0.2f, 0.4f, 0.8f)
            .withSliderNormalized(bottomSpec, 0.15f)
            .applyToVisualParams(VisualParams.defaultParams())
        assertEquals(expectedOuterAfterCommit[sleeveSpec.paramIndex], afterOuterCommit.previewParams[sleeveSpec.paramIndex])
        assertEquals(expectedOuterAfterCommit[bottomSpec.paramIndex], afterOuterCommit.previewParams[bottomSpec.paramIndex])
        assertEquals(
            0.90f,
            requireNotNull(afterOuterCommit.activeWearableFor(WearableType.SHIRT, innerLayerId)?.readSliderNormalizedOrNull(sleeveSpec)),
            0.01f,
        )
        assertEquals(
            0.15f,
            requireNotNull(afterOuterCommit.activeWearableFor(WearableType.SHIRT, outerLayerId)?.readSliderNormalizedOrNull(bottomSpec)),
            0.01f,
        )
    }

    @Test
    fun stackableSliderResetRemovesOmittedKeyAndClearsDirtyFlag() {
        val avatarId = UUID.fromString("aaaaaaaa-3333-4333-8333-111111111101")
        val shirtItemId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111101")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val defaultParams = VisualParams.defaultParams()

        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Omitted Key Shirt")
        val savedWithoutSleeve = baseShirt.copy(parameters = baseShirt.parameters - sleeveSpec.wearableParamId)
        assertFalse(sleeveSpec.wearableParamId in savedWithoutSleeve.parameters)

        val initialState = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = defaultParams, revision = 1L),
        ).onWearableLoaded(WearableType.SHIRT, savedWithoutSleeve, shirtItemId)

        // Case 1: Edit omitted slider, then reset to baseline -> key is stripped and dirty clears.
        val editedState = initialState.onSliderChanged(sleeveSpec, 0.90f, shirtItemId)
        assertTrue(editedState.isSlotDirty(WearableType.SHIRT, shirtItemId))
        assertTrue(sleeveSpec.wearableParamId in editedState.draftWearables[WearableType.SHIRT to shirtItemId]!!.parameters)

        val afterReset = editedState.onResetSliderToBaseline(sleeveSpec, shirtItemId)
        assertFalse("Resetting omitted stackable slider must clear slot dirty flag", afterReset.isSlotDirty(WearableType.SHIRT, shirtItemId))
        assertFalse("Resetting omitted stackable slider must clear overall dirty flag", afterReset.dirty)
        assertFalse("Resetting omitted stackable slider must clear hasAnyDirty", afterReset.hasAnyDirty)
        assertEquals(emptySet<Pair<WearableType, UUID?>>(), afterReset.dirtySlots)
        assertEquals(savedWithoutSleeve, afterReset.draftWearables[WearableType.SHIRT to shirtItemId])
        assertFalse(
            "Omitted parameter key must be removed on reset",
            sleeveSpec.wearableParamId in afterReset.draftWearables[WearableType.SHIRT to shirtItemId]!!.parameters,
        )
        assertEquals(defaultParams[sleeveSpec.paramIndex], afterReset.params[sleeveSpec.paramIndex])

        // Case 2: Drag slider away and back to its default byte -> extraneous key still exists; reset must strip it.
        val draggedBackState = editedState.onSliderChanged(sleeveSpec, sleeveSpec.defaultNormalized, shirtItemId)
        assertTrue(
            "Dragging back to default byte still leaves extraneous key in draft parameters",
            sleeveSpec.wearableParamId in draggedBackState.draftWearables[WearableType.SHIRT to shirtItemId]!!.parameters,
        )
        assertTrue(draggedBackState.isSlotDirty(WearableType.SHIRT, shirtItemId))

        val afterDraggedBackReset = draggedBackState.onResetSliderToBaseline(sleeveSpec, shirtItemId)
        assertFalse("Reset after dragging back to default byte must clear slot dirty flag", afterDraggedBackReset.isSlotDirty(WearableType.SHIRT, shirtItemId))
        assertFalse("Reset after dragging back to default byte must clear overall dirty flag", afterDraggedBackReset.dirty)
        assertEquals(savedWithoutSleeve, afterDraggedBackReset.draftWearables[WearableType.SHIRT to shirtItemId])
        assertFalse(
            "Extraneous key must be removed even when activeByte == baseByte",
            sleeveSpec.wearableParamId in afterDraggedBackReset.draftWearables[WearableType.SHIRT to shirtItemId]!!.parameters,
        )

        // Case 3: Another slider on the same layer remains edited -> layer stays dirty after resetting omitted key.
        val bothEditedState = editedState.onSliderChanged(bottomSpec, 0.85f, shirtItemId)
        val afterSingleReset = bothEditedState.onResetSliderToBaseline(sleeveSpec, shirtItemId)
        assertTrue(
            "Layer must stay dirty when another slider remains edited",
            afterSingleReset.isSlotDirty(WearableType.SHIRT, shirtItemId),
        )
        assertTrue(afterSingleReset.dirty)
        assertFalse(
            "Resetting sleeve slider must still remove its omitted key while preserving other edits",
            sleeveSpec.wearableParamId in afterSingleReset.draftWearables[WearableType.SHIRT to shirtItemId]!!.parameters,
        )
        assertEquals(defaultParams[sleeveSpec.paramIndex], afterSingleReset.params[sleeveSpec.paramIndex])
        assertEquals(bothEditedState.params[bottomSpec.paramIndex], afterSingleReset.params[bottomSpec.paramIndex])
    }

    @Test
    fun multiLayerStackableSliderResetRemovesOmittedKeyAndPreservesSiblingLayer() {
        val avatarId = UUID.fromString("aaaaaaaa-3333-4333-8333-111111111102")
        val innerLayerId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111102")
        val outerLayerId = UUID.fromString("bbbbbbbb-3333-4333-8333-111111111103")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]
        val wornOrder = listOf<UUID?>(innerLayerId, outerLayerId)

        val savedInner = LLWearable.createDefault(WearableType.SHIRT, "Inner Shirt")
            .withSliderNormalized(sleeveSpec, 0.25f)
            .withSliderNormalized(bottomSpec, 0.35f)
        val baseOuter = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
            .withSliderNormalized(bottomSpec, 0.70f)
        val savedOuterWithoutSleeve = baseOuter.copy(parameters = baseOuter.parameters - sleeveSpec.wearableParamId)
        assertFalse(sleeveSpec.wearableParamId in savedOuterWithoutSleeve.parameters)

        val initialParams = VisualParams.projectWearableSlot(
            base = VisualParams.defaultParams(),
            wearableType = WearableType.SHIRT,
            layers = listOf(savedInner, savedOuterWithoutSleeve),
        )
        val expectedInnerSleeveByte = savedInner.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]
        val expectedOuterBottomByte = savedOuterWithoutSleeve.applyToVisualParams(VisualParams.defaultParams())[bottomSpec.paramIndex]

        val state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHIRT, savedInner, innerLayerId, wornOrder)
            .onWearableLoaded(WearableType.SHIRT, savedOuterWithoutSleeve, outerLayerId, wornOrder)
            .onSliderChanged(sleeveSpec, 0.90f, outerLayerId)

        assertTrue(state.isSlotDirty(WearableType.SHIRT, outerLayerId))
        assertFalse(state.isSlotDirty(WearableType.SHIRT, innerLayerId))
        assertTrue(sleeveSpec.wearableParamId in state.draftWearables[WearableType.SHIRT to outerLayerId]!!.parameters)

        val afterReset = state.onResetSliderToBaseline(sleeveSpec, outerLayerId)
        assertFalse(afterReset.isSlotDirty(WearableType.SHIRT, outerLayerId))
        assertFalse(afterReset.dirty)
        assertFalse(afterReset.hasAnyDirty)
        assertEquals(savedOuterWithoutSleeve, afterReset.draftWearables[WearableType.SHIRT to outerLayerId])
        assertFalse(
            "Omitted key on outer layer must be stripped on reset",
            sleeveSpec.wearableParamId in afterReset.draftWearables[WearableType.SHIRT to outerLayerId]!!.parameters,
        )
        assertEquals(
            "Resetting outer layer's omitted key must replay inner layer's sleeve byte",
            expectedInnerSleeveByte,
            afterReset.params[sleeveSpec.paramIndex],
        )
        assertEquals(
            "Outer layer's explicit bottom slider must remain intact",
            expectedOuterBottomByte,
            afterReset.params[bottomSpec.paramIndex],
        )
    }

    @Test
    fun onAppearanceUpdateClearsHistoryAndMorphBlendWhenCleanShapeChangesAfterRevertOrUndo() {
        val avatarId = UUID.fromString("aaaaaaaa-4444-4444-8444-111111111101")
        val shapeId = UUID.fromString("bbbbbbbb-4444-4444-8444-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.40f)
        val newServerParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.85f)
        val morphTargetParams = VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.95f)
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Shape v1")
            .withSliderNormalized(heightSpec, 0.40f)
        val morphTarget = LLWearable.createDefault(WearableType.SHAPE, "Morph Target")
            .withSliderNormalized(heightSpec, 0.95f)

        // 1. Revert to clean leaves undoStack populated; activate morphBlend as well.
        val revertedWithHistory = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
            .onSliderCommitted(heightSpec, 0.70f, shapeId)
            .onRevert()
            .onMorphTargetLoaded(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Morph Target",
                wearable = morphTarget,
                targetParams = morphTargetParams,
                initialBlendFactor = 0.5f,
            )
        assertFalse(revertedWithHistory.hasAnyDirty)
        assertTrue(revertedWithHistory.undoStack.isNotEmpty())
        assertTrue(revertedWithHistory.morphBlend.active)

        // Unchanged SHAPE bytes with a new revision must preserve undoStack and morphBlend.
        val afterEcho = revertedWithHistory.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams.copyOf(), revision = 2L),
        )
        assertEquals(revertedWithHistory.undoStack, afterEcho.undoStack)
        assertEquals(revertedWithHistory.morphBlend, afterEcho.morphBlend)
        assertTrue(afterEcho.canUndo)

        // Changed SHAPE bytes must clear undoStack, redoStack, dragStartSnapshot, and morphBlend.
        val afterShapeReplaced = afterEcho.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = newServerParams, revision = 3L),
        )
        assertTrue(afterShapeReplaced.undoStack.isEmpty())
        assertTrue(afterShapeReplaced.redoStack.isEmpty())
        assertNull(afterShapeReplaced.dragStartSnapshot)
        assertFalse(afterShapeReplaced.comparingBaseline)
        assertEquals(BodyShapeMorphBlendState(), afterShapeReplaced.morphBlend)
        assertFalse(afterShapeReplaced.canUndo)
        assertArrayEquals(newServerParams, afterShapeReplaced.onUndo().params)

        // 2. Undo back to clean leaves redoStack populated; also seed a stale dragStartSnapshot.
        val undoneToClean = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
            .onSliderCommitted(heightSpec, 0.75f, shapeId)
            .onUndo()
            .copy(
                dragStartSnapshot = ShapeHistorySnapshot(
                    shapeParams = baseParams.copyOf(),
                    shapeDraftKey = WearableType.SHAPE to shapeId,
                    shapeDraft = baseShape,
                    shapeDirtyKey = null,
                ),
            )
            .onMorphTargetLoaded(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Morph Target",
                wearable = morphTarget,
                targetParams = morphTargetParams,
                initialBlendFactor = 0.6f,
            )
        assertFalse(undoneToClean.hasAnyDirty)
        assertTrue(undoneToClean.redoStack.isNotEmpty())
        assertNotNull(undoneToClean.dragStartSnapshot)
        assertTrue(undoneToClean.morphBlend.active)

        val afterUndoCleanEcho = undoneToClean.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams.copyOf(), revision = 2L),
        )
        assertEquals(undoneToClean.redoStack, afterUndoCleanEcho.redoStack)
        assertEquals(undoneToClean.dragStartSnapshot, afterUndoCleanEcho.dragStartSnapshot)
        assertEquals(undoneToClean.morphBlend, afterUndoCleanEcho.morphBlend)

        val afterUndoCleanReplaced = afterUndoCleanEcho.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = newServerParams, revision = 3L),
        )
        assertTrue(afterUndoCleanReplaced.undoStack.isEmpty())
        assertTrue(afterUndoCleanReplaced.redoStack.isEmpty())
        assertNull(afterUndoCleanReplaced.dragStartSnapshot)
        assertEquals(BodyShapeMorphBlendState(), afterUndoCleanReplaced.morphBlend)
        assertFalse(afterUndoCleanReplaced.canRedo)
        assertArrayEquals(newServerParams, afterUndoCleanReplaced.onRedo().params)
    }

    @Test
    fun onAppearanceUpdatePartialDirtyClearsCleanShapeHistoryWithoutDisturbingDirtyShirtAndPreservesDirtyShape() {
        val avatarId = UUID.fromString("aaaaaaaa-5555-4555-8555-111111111101")
        val shapeId = UUID.fromString("bbbbbbbb-5555-4555-8555-111111111101")
        val shirtId = UUID.fromString("cccccccc-5555-4555-8555-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }

        var baseParams = VisualParams.defaultParams()
        baseParams = VisualParams.writeSlider(baseParams, heightSpec, 0.45f)
        baseParams = VisualParams.writeSlider(baseParams, shirtSpec, 0.30f)
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Shape v1")
            .withSliderNormalized(heightSpec, 0.45f)
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Shirt v1")
            .withSliderNormalized(shirtSpec, 0.30f)
        val morphTargetParams = VisualParams.writeSlider(baseParams, heightSpec, 0.90f)
        val morphTarget = LLWearable.createDefault(WearableType.SHAPE, "Morph Target")
            .withSliderNormalized(heightSpec, 0.90f)

        // Make SHIRT dirty, edit SHAPE and revert SHAPE so SHAPE is clean with undo history + active morphBlend.
        val partialDirty = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
            .onWearableLoaded(WearableType.SHIRT, baseShirt, shirtId)
            .onSliderCommitted(shirtSpec, 0.80f, shirtId)
            .onSliderCommitted(heightSpec, 0.70f, shapeId)
            .onRevert()
            .onMorphTargetLoaded(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Morph Target",
                wearable = morphTarget,
                targetParams = morphTargetParams,
                initialBlendFactor = 0.5f,
            )
        val dirtyShirtByte = partialDirty.params[shirtSpec.paramIndex]
        val dirtyShirtDraft = partialDirty.activeWearableFor(WearableType.SHIRT, shirtId)
        assertTrue(partialDirty.isSlotDirty(WearableType.SHIRT, shirtId))
        assertFalse(partialDirty.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertTrue(partialDirty.undoStack.isNotEmpty())
        assertTrue(partialDirty.morphBlend.active)

        // Unchanged SHAPE bytes in partial-dirty mode preserve shape history and morphBlend.
        val afterUnchangedShape = partialDirty.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams.copyOf(), revision = 2L),
        )
        assertEquals(partialDirty.undoStack, afterUnchangedShape.undoStack)
        assertEquals(partialDirty.morphBlend, afterUnchangedShape.morphBlend)
        assertTrue(afterUnchangedShape.isSlotDirty(WearableType.SHIRT, shirtId))

        // Changed SHAPE bytes clear shape history and morphBlend while preserving dirty SHIRT.
        val changedShapeParams = VisualParams.writeSlider(baseParams, heightSpec, 0.15f)
        val afterChangedShape = afterUnchangedShape.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = changedShapeParams, revision = 3L),
        )
        assertTrue(afterChangedShape.undoStack.isEmpty())
        assertTrue(afterChangedShape.redoStack.isEmpty())
        assertNull(afterChangedShape.dragStartSnapshot)
        assertFalse(afterChangedShape.comparingBaseline)
        assertEquals(BodyShapeMorphBlendState(), afterChangedShape.morphBlend)
        assertTrue(afterChangedShape.isSlotDirty(WearableType.SHIRT, shirtId))
        assertEquals(dirtyShirtByte, afterChangedShape.params[shirtSpec.paramIndex])
        assertEquals(dirtyShirtDraft, afterChangedShape.activeWearableFor(WearableType.SHIRT, shirtId))
        assertEquals(changedShapeParams[heightSpec.paramIndex], afterChangedShape.params[heightSpec.paramIndex])

        // When SHAPE itself is dirty, an appearance update changing SHAPE keeps dirty SHAPE history and morphBlend.
        val dirtyShape = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = baseParams, revision = 1L),
        )
            .onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
            .onSliderCommitted(heightSpec, 0.72f, shapeId)
            .onMorphTargetLoaded(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Morph Target",
                wearable = morphTarget,
                targetParams = morphTargetParams,
                initialBlendFactor = 0.4f,
            )
        val afterExternalWhileShapeDirty = dirtyShape.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = changedShapeParams, revision = 2L),
        )
        assertTrue(afterExternalWhileShapeDirty.isSlotDirty(WearableType.SHAPE, shapeId))
        assertEquals(dirtyShape.undoStack, afterExternalWhileShapeDirty.undoStack)
        assertEquals(dirtyShape.morphBlend, afterExternalWhileShapeDirty.morphBlend)
        assertEquals(dirtyShape.params[heightSpec.paramIndex], afterExternalWhileShapeDirty.params[heightSpec.paramIndex])
    }

    @Test
    fun onAppearanceUpdateInitialHydrationResetsMorphBlend() {
        val avatarId = UUID.fromString("aaaaaaaa-6666-4666-8666-111111111101")
        val targetParams = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 220.toByte()
        }
        val unhydratedWithMorph = BodyShapeEditorState.initial(null).copy(
            morphBlend = BodyShapeMorphBlendState(
                active = true,
                targetName = "Pre-hydration Morph",
                targetParams = targetParams,
                blendFactor = 0.5f,
            ),
        )

        val hydrated = unhydratedWithMorph.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = VisualParams.defaultParams(), revision = 1L),
        )
        assertTrue(hydrated.hydrated)
        assertEquals(BodyShapeMorphBlendState(), hydrated.morphBlend)
        assertTrue(hydrated.undoStack.isEmpty())
        assertTrue(hydrated.redoStack.isEmpty())
        assertNull(hydrated.dragStartSnapshot)
    }
}

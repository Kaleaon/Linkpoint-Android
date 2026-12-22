package app.linkpoint.viewer.ui

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            afterDiscard.baselineParams[bottomSpec.paramIndex],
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
}
